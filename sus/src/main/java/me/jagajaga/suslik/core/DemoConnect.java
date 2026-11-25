/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The offline demo's /api/v1/connect: the gateway's answers (docs/API.md "Connections") with sample states, kept in
 * memory, moving on with the clock as the connector would: Gmail and Calendar connected with one account, WhatsApp
 * waiting for its key (set it in the demo's Secrets and it is ready to connect), the Telegram account not signed in (a
 * sign-in shows a QR code, then the two-step password by a demo link), the bot waiting for its token, meeting notes
 * off and Tailscale being switched on. It checks what the connector checks (formats, the Google state once) and keeps
 * no token, password or code: only whether one came.
 */
// feature: connect.list
public final class DemoConnect implements SecretsClient.Transport {
  public static final DemoConnect INSTANCE = new DemoConnect();
  /** The demo bot's link once its token is in. */
  public static final String BOT_URL = "https://t.me/suslik_demo_bot";
  /** Tailscale's sign-in page in the demo (never opened: the demo has no network). */
  public static final String TAILSCALE_URL = "https://login.tailscale.com/a/1f2e3d4c5b6a";

  /** Tests move time. */
  static volatile LongSupplier clock = System::currentTimeMillis;

  private static final class Conn {
    final String id, title, blurb, kind, moduleName;
    String state, detail;
    boolean on;
    String[] needs = new String[0];
    JSONArray accounts = new JSONArray();
    /** The sign-in (Login JSON), and when its next step comes (0: waits for him). */
    JSONObject login;
    long loginNext;
    String loginNextState;
    /** A switch running: until when, and to where. */
    long switchUntil;
    boolean switchTo;
    /** telegram, whatsapp: the first history import once connected (null: none ran), and when it finishes. */
    String importState, importMessage;
    long importAt, importUntil;

    Conn (String id, String title, String blurb, String kind, String moduleName) {
      this.id = id;
      this.title = title;
      this.blurb = blurb;
      this.kind = kind;
      this.moduleName = moduleName;
    }
  }

  private final Map<String, Conn> conns = new LinkedHashMap<>();
  /** The demo's Telegram login link (a made-up token: Telegram knows nothing of it). */
  static final String TELEGRAM_LINK = "tg://login?token=AQDemoTokenNotRealX9q2LmZ8vT0w";
  /** The Google sign-in's state (good once). */
  private String googleState;
  private String googleLabel;
  private String whatsappEmail;

  private DemoConnect () { }

  private long now () {
    return clock.getAsLong();
  }

  public synchronized void reset () {
    conns.clear();
    googleState = null;
    googleLabel = null;
    whatsappEmail = null;
  }

  private void seed () throws JSONException {
    if (!conns.isEmpty()) return;
    Conn g = add(new Conn("google", "Gmail and Calendar", "Reads and writes your mail and calendar.", "signin", "google"));
    g.on = true;
    g.state = "connected";
    g.accounts.put(account("personal", "adrian@example.com"));
    g.detail = "Connected: adrian@example.com";

    // The two history sources: the owner's opt-in sentences, as the gateway says them.
    Conn w = add(new Conn("whatsapp", "WhatsApp", "Import your WhatsApp chats from your Google Drive backup into Suslik's memory. Needs your backup's 64-digit key and a Google sign-in; nothing is sent to WhatsApp.", "signin", "whatsapp-backup"));
    w.state = "off";

    Conn t = add(new Conn("telegram", "Telegram account", "Import your Telegram chats into Suslik's memory. Suslik signs in as one more device on your account; you can remove it anytime in Telegram ▸ Settings ▸ Devices.", "signin", "telegram-backup"));
    t.on = true;
    t.state = "ready";
    t.detail = "On, not signed in yet";

    Conn b = add(new Conn("bot", "Telegram bot", "Write to the assistant from Telegram.", "token", null));
    b.state = "ready";
    b.detail = "Paste the token @BotFather gave you";

    Conn m = add(new Conn("meetings", "Meeting notes", "Transcribes the recordings the app uploads and writes notes.", "toggle", "meetings"));
    m.state = "off";
    m.detail = "Off";

    Conn ts = add(new Conn("tailnet", "Tailscale", "Reach your server from your own devices without opening it to the internet.", "toggle", "tailscale"));
    ts.state = "switching";
    ts.detail = "Switching on Tailscale…";
    ts.switchUntil = now() + 25_000;
    ts.switchTo = true;
  }

  private Conn add (Conn c) {
    conns.put(c.id, c);
    return c;
  }

  private static JSONObject account (String label, String email) throws JSONException {
    return new JSONObject().put("label", label).put("email", email);
  }

  /** The time moved: switches end, sign-ins take their next step. Keys set in the demo's Secrets count here. */
  private void settle () throws JSONException {
    long t = now();
    Conn w = conns.get("whatsapp");
    boolean key = DemoSecrets.INSTANCE.isSet("WHATSAPP_DECRYPTION_KEY");
    if (!key && !"connected".equals(w.state)) {
      w.state = "needs_keys";
      w.needs = new String[] {"WHATSAPP_DECRYPTION_KEY"};
      w.detail = "Needs your backup's 64-digit key";
    } else if ("needs_keys".equals(w.state)) {
      w.state = "off";
      w.needs = new String[0];
      w.detail = "Ready to connect";
    }
    for (Conn c : conns.values()) {
      if (c.switchUntil > 0 && t >= c.switchUntil) {
        c.switchUntil = 0;
        c.on = c.switchTo;
        if ("tailnet".equals(c.id)) {
          c.state = c.on ? "ready" : "off";
          c.detail = c.on ? "On, not signed in yet" : "Off";
        } else if ("meetings".equals(c.id)) {
          c.state = c.on ? "connected" : "off";
          c.detail = c.on ? "On: recordings are transcribed" : "Off";
        } else {
          c.state = c.on ? "ready" : "off";
        }
      }
      if ("importing".equals(c.importState) && t >= c.importUntil) {
        c.importState = "done";
        c.importAt = t / 1000;
        c.importMessage = "Imported; new messages daily";
      }
      if (c.login != null && c.loginNext > 0 && t >= c.loginNext) {
        String next = c.loginNextState;
        c.loginNext = 0;
        c.loginNextState = null;
        step(c, next);
      }
    }
  }

  /** The sign-in of [c] goes to [state] (with what that state carries). */
  private void step (Conn c, String state) throws JSONException {
    JSONObject l = c.login;
    l.put("state", state).put("at", now() / 1000);
    l.remove("url");
    l.remove("qr");
    l.remove("link");
    l.remove("expires");
    l.remove("hint");
    switch (state) {
      case "qr":
        // Telegram's login link and the same as a QR code: a new pair every ~30 s.
        l.put("message", "Open the link in Telegram and confirm the new device, or scan the code from another device: Telegram ▸ Settings ▸ Devices ▸ Link Desktop Device")
          .put("qr", qrJson()).put("link", TELEGRAM_LINK).put("expires", now() / 1000 + 30);
        break;
      case "password":
        l.put("message", "Your Telegram account has a cloud password. Enter it here to finish signing in.").put("hint", "my usual one");
        break;
      case "open_url":
        if ("tailnet".equals(c.id)) {
          l.put("message", "Sign in to Tailscale in the browser").put("url", TAILSCALE_URL);
          c.loginNext = now() + 6000;
          c.loginNextState = "done";
        }
        break;
      case "done":
        done(c);
        break;
      default:
        break;
    }
  }

  private void done (Conn c) throws JSONException {
    JSONObject l = c.login;
    switch (c.id) {
      case "google": {
        String email = googleLabel + "@example.com";
        c.accounts.put(account(googleLabel, email));
        c.state = "connected";
        c.detail = "Connected: " + emails(c.accounts);
        l.put("message", "Google account «" + googleLabel + "» linked: " + email);
        break;
      }
      case "whatsapp":
        c.on = true;
        c.accounts = new JSONArray().put(account("backup", whatsappEmail));
        c.state = "connected";
        c.detail = "Connected: " + whatsappEmail;
        l.put("message", "Connected: " + whatsappEmail + ". Importing your chats now");
        startImport(c);
        break;
      case "telegram":
        c.accounts = new JSONArray().put(account("", "@adrian"));
        c.state = "connected";
        c.detail = "Connected: @adrian";
        l.put("message", "Connected: @adrian. Importing your chats now");
        startImport(c);
        break;
      case "bot":
        c.state = "connected";
        c.detail = "Connected: @suslik_demo_bot";
        c.accounts = new JSONArray().put(account("", "@suslik_demo_bot"));
        l.put("message", "The bot knows you now: write to it");
        break;
      case "tailnet":
        c.state = "connected";
        c.detail = "Connected: suslik.tail1234.ts.net";
        l.put("message", "This server is in your tailnet");
        break;
      default:
        break;
    }
  }

  /** Signing in is the opt-in: the first import starts at once (the demo's takes 6 s). */
  private void startImport (Conn c) {
    c.importState = "importing";
    c.importAt = now() / 1000;
    c.importUntil = now() + 6000;
    c.importMessage = "Importing";
  }

  /** What the gateway says of a source's history: the import, else connected (done), a sign-in running, or off. */
  private JSONObject history (Conn c) throws JSONException {
    if (!"telegram".equals(c.id) && !"whatsapp".equals(c.id)) return null;
    boolean running = c.login != null && !Connect.isFinal(c.login.optString("state"));
    String state, message;
    long at = 0;
    if (c.importState != null) { state = c.importState; message = c.importMessage; at = c.importAt; }
    else if ("connected".equals(c.state)) { state = "done"; message = "Imported; new messages daily"; }
    else if (running) { state = "connecting"; message = ""; }
    else { state = "off"; message = "Not imported"; }
    return new JSONObject().put("state", state).put("message", message).put("at", at);
  }

  private static String emails (JSONArray a) {
    StringBuilder b = new StringBuilder();
    for (int i = 0; i < a.length(); i++) {
      if (b.length() > 0) b.append(", ");
      b.append(a.optJSONObject(i).optString("email"));
    }
    return b.toString();
  }

  private JSONObject json (Conn c) throws JSONException {
    JSONArray needs = new JSONArray(), needsKeys = new JSONArray();
    for (String n : c.needs) {
      needs.put(n);
      needsKeys.put(new JSONObject().put("key", n).put("label", DemoSecrets.LABELS.containsKey(n) ? DemoSecrets.LABELS.get(n) : "key"));
    }
    return new JSONObject().put("id", c.id).put("title", c.title).put("blurb", c.blurb).put("kind", c.kind).put("state", c.state)
      .put("detail", c.detail == null ? "" : c.detail).put("needs", needs).put("needsKeys", needsKeys)
      .put("module", c.moduleName == null ? JSONObject.NULL : new JSONObject().put("name", c.moduleName).put("on", c.on))
      .put("accounts", new JSONArray(c.accounts.toString())).put("login", c.login == null ? JSONObject.NULL : new JSONObject(c.login.toString()))
      .put("history", history(c) == null ? JSONObject.NULL : history(c));
  }

  // ---------------------------------------------------------------- the demo's own controls (links for the captures)

  /**
   * He tapped Yes in Telegram ("Log in to a new device?") after the app opened the login link
   * (suslik://settings/demo-connect-telegram-yes): signed in, or the cloud password asked when [password].
   */
  public synchronized boolean telegramConfirmed (boolean password) {
    try {
      seed();
      Conn t = conns.get("telegram");
      if (t.login == null || !"qr".equals(t.login.optString("state"))) return false;
      t.loginNext = 0;
      if (password) step(t, "password");
      else {
        step(t, "waiting");
        t.login.put("message", "Signing in…");
        t.loginNext = now() + 800;
        t.loginNextState = "done";
      }
      return true;
    } catch (JSONException e) {
      return false;
    }
  }

  /**
   * The Memory page's attention demo (suslik://settings/demo-memory-attention): [id]'s account signed in and its
   * history imported, as after a finished sign-in and first import.
   */
  public synchronized void demoImported (String id) {
    try {
      seed();
      Conn c = conns.get(id);
      if (c == null) return;
      c.on = true;
      c.state = "connected";
      c.needs = new String[0];
      c.login = null;
      c.importState = null;
      if ("telegram".equals(id)) {
        c.accounts = new JSONArray().put(account("", "@adrian"));
        c.detail = "Connected: @adrian";
      }
    } catch (JSONException e) {
      // the seed is constant: nothing to report
    }
  }

  /** Whether [id]'s history import is on (anything but off), as GET /connect would say now. */
  public synchronized boolean historyOn (String id) {
    try {
      seed();
      settle();
      Conn c = conns.get(id);
      JSONObject h = c == null ? null : history(c);
      return h != null && !"off".equals(h.optString("state"));
    } catch (JSONException e) {
      return false;
    }
  }

  /** The Telegram sign-in asks for the cloud password now (suslik://settings/demo-connect-telegram-password). */
  public synchronized boolean askTelegramPassword () {
    try {
      seed();
      Conn t = conns.get("telegram");
      if (t.login == null || Connect.isFinal(t.login.optString("state"))) return false;
      t.loginNext = 0;
      step(t, "password");
      return true;
    } catch (JSONException e) {
      return false;
    }
  }

  /** He sent the bot its first message (suslik://settings/demo-connect-bot-message). */
  public synchronized boolean botMessaged () {
    try {
      seed();
      Conn b = conns.get("bot");
      if (b.login == null || !"waiting".equals(b.login.optString("state"))) return false;
      step(b, "done");
      return true;
    } catch (JSONException e) {
      return false;
    }
  }

  // ---------------------------------------------------------------- routes

  private static final Pattern MODULE = Pattern.compile("^/api/v1/connect/([a-z]+)/module$");
  private static final Pattern LOGIN = Pattern.compile("^/api/v1/connect/([a-z]+)/login$");

  @Override
  public synchronized SecretsClient.Reply send (String method, String path, String body) {
    try {
      seed();
      settle();
      if ("GET".equals(method) && Connect.BASE.equals(path)) return SecretsClient.Reply.json(200, overview().toString());
      Matcher m = MODULE.matcher(path);
      if (m.matches() && "PUT".equals(method)) return module(m.group(1), new JSONObject(body == null ? "{}" : body));
      m = LOGIN.matcher(path);
      if (m.matches()) {
        Conn c = conns.get(m.group(1));
        if (c == null) return error(404, "unknown", "No such connection");
        switch (method) {
          case "GET":
            if (c.login == null) return error(404, "no_login", "No sign-in ran");
            return SecretsClient.Reply.json(200, c.login.toString());
          case "DELETE":
            if (c.login == null) return error(404, "no_login", "No sign-in ran");
            if (!Connect.isFinal(c.login.optString("state"))) {
              c.login.put("state", "cancelled").put("message", "Cancelled").put("at", now() / 1000);
              c.login.remove("qr");
              c.login.remove("url");
              c.loginNext = 0;
              if ("google".equals(c.id)) googleState = null;
            }
            return SecretsClient.Reply.json(200, c.login.toString());
          case "POST":
            return login(c, new JSONObject(body == null ? "{}" : body));
          default:
            break;
        }
      }
      if ("POST".equals(method) && "/api/v1/connect/google/code".equals(path)) return googleCode(new JSONObject(body));
      if ("POST".equals(method) && "/api/v1/connect/whatsapp/token".equals(path)) return waiting("whatsapp", "token", new JSONObject(body), "open_url");
      if ("POST".equals(method) && "/api/v1/connect/telegram/password".equals(path)) return waiting("telegram", "password", new JSONObject(body), "password");
      return error(404, "unknown", "not found");
    } catch (JSONException e) {
      return error(400, "bad_request", "bad request");
    }
  }

  private JSONObject overview () throws JSONException {
    JSONArray a = new JSONArray();
    Conn busy = null;
    for (Conn c : conns.values()) {
      a.put(json(c));
      if (c.switchUntil > 0) busy = c;
    }
    return new JSONObject().put("connections", a).put("busy", busy == null ? JSONObject.NULL
      : new JSONObject().put("id", busy.id).put("message", busy.detail).put("at", now() / 1000));
  }

  private SecretsClient.Reply module (String id, JSONObject b) throws JSONException {
    Conn c = conns.get(id);
    if (c == null) return error(404, "unknown", "No such connection");
    if (c.moduleName == null) return error(400, "bad_request", "This connection has no module to switch");
    if (!b.has("on")) return error(400, "bad_request", "on: true or false");
    boolean on = b.optBoolean("on");
    if (c.switchUntil > 0 && c.switchTo == on || c.switchUntil == 0 && c.on == on) return SecretsClient.Reply.json(200, json(c).toString());
    if (on && c.needs.length > 0) return needs(c);
    for (Conn o : conns.values()) if (o != c && o.switchUntil > 0) return error(409, "busy", o.detail);
    c.switchUntil = now() + 4000;
    c.switchTo = on;
    c.state = "switching";
    c.detail = on ? "Switching on " + c.title.toLowerCase(Locale.ROOT).replace("tailscale", "Tailscale") + "…" : "Switching off…";
    return SecretsClient.Reply.json(200, json(c).toString());
  }

  private SecretsClient.Reply needs (Conn c) throws JSONException {
    JSONArray n = new JSONArray();
    for (String k : c.needs) n.put(k);
    // As the gateway says it: the connection's own sentence, never a variable name.
    JSONObject j = new JSONObject().put("error", c.detail).put("code", "needs_keys").put("needs", n);
    return new SecretsClient.Reply(400, "application/json", j.toString().getBytes(StandardCharsets.UTF_8), null);
  }

  private JSONObject newLogin (Conn c, String state, String message) throws JSONException {
    c.login = new JSONObject().put("id", c.id).put("state", state).put("message", message).put("at", now() / 1000);
    c.loginNext = 0;
    c.loginNextState = null;
    return c.login;
  }

  private SecretsClient.Reply login (Conn c, JSONObject b) throws JSONException {
    if (c.needs.length > 0) return needs(c);
    if (c.switchUntil > 0) return error(409, "busy", c.detail);
    switch (c.id) {
      case "google": {
        String label = b.optString("label"), redirect = b.optString("redirectUri");
        if (!Connect.labelOk(label)) return error(400, "bad_request", "The nickname is a-z, 0-9 and _, up to 16, starting with a letter");
        if (!redirect.matches("^http://(127\\.0\\.0\\.1|\\[::1\\]):\\d{1,5}/$")) return error(400, "bad_request", "redirectUri must be a loopback address");
        for (int i = 0; i < c.accounts.length(); i++) {
          if (label.equals(c.accounts.getJSONObject(i).optString("label"))) return error(400, "bad_request", "«" + label + "» is linked already");
        }
        googleState = "st" + Long.toHexString(now()) + "a9";
        googleLabel = label;
        String url = "https://accounts.google.com/o/oauth2/v2/auth?client_id=demo.apps.googleusercontent.com&response_type=code" +
          "&scope=openid%20email%20https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fgmail.modify%20https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fcalendar" +
          "&access_type=offline&prompt=consent&code_challenge=demo-challenge&code_challenge_method=S256" +
          "&redirect_uri=" + enc(redirect) + "&state=" + googleState;
        newLogin(c, "open_url", "Choose your Google account and allow access").put("url", url);
        break;
      }
      case "whatsapp": {
        String email = b.optString("email").trim(), numbers = b.optString("numbers");
        if (!Connect.emailOk(email)) return error(400, "bad_request", "That is not an email address");
        if (!Connect.numbersOk(numbers)) return error(400, "bad_request", "Numbers are digits with the country code, separated by spaces");
        whatsappEmail = email;
        newLogin(c, "open_url", "Sign in to " + email + " in the window that opens").put("url", "https://accounts.google.com/EmbeddedSetup");
        break;
      }
      case "telegram":
        newLogin(c, "starting", "Starting the Telegram sign-in…");
        c.loginNext = now() + 1500;
        c.loginNextState = "qr";
        break;
      case "bot": {
        String token = b.optString("token");
        if (!Connect.botTokenOk(token)) return error(400, "bad_request", "That does not look like a token from @BotFather");
        if (token.contains("BAD")) {
          newLogin(c, "failed", "Telegram does not know this token");
        } else {
          newLogin(c, "waiting", "Now send @suslik_demo_bot any message from your own Telegram account").put("url", BOT_URL);
          c.state = "ready";
          c.detail = "Waiting for your first message to the bot";
        }
        break;
      }
      case "tailnet":
        if (!c.on) return error(400, "bad_request", "Switch Tailscale on first");
        newLogin(c, "starting", "Starting Tailscale's sign-in…");
        c.loginNext = now() + 1200;
        c.loginNextState = "open_url";
        break;
      default:
        return error(400, "bad_request", "This connection has no sign-in: switch it");
    }
    return SecretsClient.Reply.json(200, c.login.toString());
  }

  private SecretsClient.Reply googleCode (JSONObject b) throws JSONException {
    Conn c = conns.get("google");
    if (c.login == null || !"open_url".equals(c.login.optString("state"))) return error(409, "wrong_state", "This sign-in is not waiting for a code");
    String state = b.optString("state");
    if (googleState == null || !googleState.equals(state) || b.optString("code").isEmpty()) {
      return error(409, "wrong_state", "This sign-in link is old or used: start again");
    }
    googleState = null;
    step(c, "waiting");
    c.login.put("message", "Linking your Google account…");
    c.loginNext = now() + 1500;
    c.loginNextState = "done";
    return SecretsClient.Reply.json(200, c.login.toString());
  }

  /** A value for a sign-in waiting in [from] state: the sign-in goes on (the value itself is not kept). */
  private SecretsClient.Reply waiting (String id, String field, JSONObject b, String from) throws JSONException {
    Conn c = conns.get(id);
    if (c.login == null || !from.equals(c.login.optString("state"))) return error(409, "wrong_state", "This sign-in is not waiting for that");
    if (b.optString(field).isEmpty()) return error(400, "bad_request", field + " is empty");
    step(c, "waiting");
    c.login.put("message", "telegram".equals(id) ? "Checking the password…" : "Connecting the backup…");
    c.loginNext = now() + 1500;
    c.loginNextState = "done";
    return SecretsClient.Reply.json(200, c.login.toString());
  }

  private static String enc (String s) {
    try {
      return java.net.URLEncoder.encode(s, "UTF-8");
    } catch (java.io.UnsupportedEncodingException e) {
      throw new IllegalStateException(e);
    }
  }

  private static SecretsClient.Reply error (int status, String code, String message) {
    try {
      JSONObject j = new JSONObject().put("error", message).put("code", code);
      return new SecretsClient.Reply(status, "application/json", j.toString().getBytes(StandardCharsets.UTF_8), null);
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  // ---------------------------------------------------------------- the demo's QR code

  /** A fixed 25 × 25 code with a QR's look: three finder squares, the timing lines, one alignment square, data. */
  static String[] qrRows () {
    int n = 25;
    boolean[][] m = new boolean[n][n];
    boolean[][] fixed = new boolean[n][n];
    int[][] finders = {{0, 0}, {0, n - 7}, {n - 7, 0}};
    for (int[] f : finders) {
      for (int y = -1; y <= 7; y++) for (int x = -1; x <= 7; x++) {
        int yy = f[0] + y, xx = f[1] + x;
        if (yy < 0 || xx < 0 || yy >= n || xx >= n) continue;
        fixed[yy][xx] = true;
        boolean ring = y == 0 || y == 6 || x == 0 || x == 6, core = y >= 2 && y <= 4 && x >= 2 && x <= 4;
        m[yy][xx] = y >= 0 && y <= 6 && x >= 0 && x <= 6 && (ring || core);
      }
    }
    for (int i = 8; i < n - 8; i++) {
      m[6][i] = m[i][6] = i % 2 == 0;
      fixed[6][i] = fixed[i][6] = true;
    }
    for (int y = 16; y <= 20; y++) for (int x = 16; x <= 20; x++) {
      fixed[y][x] = true;
      m[y][x] = y == 16 || y == 20 || x == 16 || x == 20 || (y == 18 && x == 18);
    }
    m[n - 8][8] = fixed[n - 8][8] = true; // the dark module
    long seed = 0x5A5C1EC0DEL;
    for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
      if (fixed[y][x]) continue;
      seed = seed * 6364136223846793005L + 1442695040888963407L;
      m[y][x] = ((seed >>> 33) & 1) == 1;
    }
    String[] rows = new String[n];
    for (int y = 0; y < n; y++) {
      StringBuilder b = new StringBuilder(n);
      for (int x = 0; x < n; x++) b.append(m[y][x] ? '1' : '0');
      rows[y] = b.toString();
    }
    return rows;
  }

  private static JSONObject qrJson () throws JSONException {
    JSONArray rows = new JSONArray();
    for (String r : qrRows()) rows.put(r);
    return new JSONObject().put("size", 25).put("rows", rows);
  }
}
