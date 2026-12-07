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
  /**
   * WhatsApp's phones (docs/API.md "WhatsApp phones"), by number in WHATSAPP_NUMBERS's order: each one's own account
   * ("" = the first phone's), Business switch and sign-in. The first is the main phone.
   */
  private final Map<String, JSONObject> phones = new LinkedHashMap<>();
  /** The phone (not the first) whose sign-in runs now; null: the main one's. */
  private String whatsappPhone;
  // The guided Google setup (GoogleSetup): how the client was set up, whether its redirect URI is on it, what each
  // account was linked for, and the last live check.
  /** The demo server's public callback (as the gateway computes it from its public name). */
  public static final String CALLBACK = "https://suslik.example.org/api/v1/connect/google/callback";
  private String googlePath = "";
  private String googleType = "";
  private String googleRedirect = "unknown";
  private JSONObject googleCheck;
  private JSONObject googleAsk;
  private final Map<String, JSONObject> googleNotes = new LinkedHashMap<>();

  private DemoConnect () { }

  private long now () {
    return clock.getAsLong();
  }

  public synchronized void reset () {
    DemoBackups.INSTANCE.reset();
    DemoCopies.INSTANCE.reset();
    conns.clear();
    hungRestartedAt = 0;
    googleState = null;
    googleLabel = null;
    whatsappEmail = null;
    phones.clear();
    whatsappPhone = null;
    slackAccounts = null;
    garminState = "off";
    garminEmail = null;
    custom.clear();
    resetFramework();
    googlePath = "";
    googleType = "";
    googleRedirect = "unknown";
    googleCheck = null;
    googleAsk = null;
    googleNotes.clear();
    calendarOff = false;
    extensions.reset();
  }

  private void seed () throws JSONException {
    if (!conns.isEmpty()) return;
    Conn g = add(new Conn("google", "Gmail and Calendar", "Reads and writes your mail and calendar.", "signin", "google"));
    g.on = true;
    g.state = "connected";
    g.accounts.put(account("personal", "adrian@example.com"));
    g.detail = "Connected: adrian@example.com";
    // What Google was asked for: Gmail and Calendar with drafts and events, and the older read-only Drive grant
    googleNotes.put("personal", new JSONObject().put("parts", new JSONArray().put("gmail").put("calendar")).put("actions", true)
      .put("triage", false).put("linkedAt", 0).put("expiresAt", 0).put("drive", GoogleSetup.DRIVE_READ));

    // The two history sources: the owner's opt-in sentences, as the gateway says them.
    Conn w = add(new Conn("whatsapp", "WhatsApp", "Import your WhatsApp chats from your Google Drive backup into Suslik's memory. Needs your backup's 64-character key and a Google sign-in; nothing is sent to WhatsApp.", "signin", "whatsapp-backup"));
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
      w.detail = "Needs your backup's 64-character key";
    } else if ("needs_keys".equals(w.state)) {
      w.state = "off";
      w.needs = new String[0];
      w.detail = "Ready to connect";
    }
    Conn g = conns.get("google");
    boolean client = DemoSecrets.INSTANCE.isSet("GOOGLE_OAUTH_CLIENT_ID") && DemoSecrets.INSTANCE.isSet("GOOGLE_OAUTH_CLIENT_SECRET");
    if (!client && g.accounts.length() == 0) {
      g.state = "needs_keys";
      g.needs = new String[] {"GOOGLE_OAUTH_CLIENT_ID", "GOOGLE_OAUTH_CLIENT_SECRET"};
      g.detail = "Needs your Google OAuth client (Settings ▸ Secrets)";
    } else if ("needs_keys".equals(g.state)) {
      g.state = "off";
      g.needs = new String[0];
      g.detail = "Off";
    }
    if (ouraSignInUntil > 0 && t >= ouraSignInUntil) {
      ouraSignInUntil = 0;
      ouraState = "connected";
      ouraRun = t / 1000;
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
        // linking a nickname again replaces what Google was asked for (an access added or removed); Drive stays
        JSONObject was = googleNotes.get(googleLabel);
        int at = accountIndex(c, googleLabel);
        if (at >= 0) email = c.accounts.getJSONObject(at).optString("email");
        else c.accounts.put(account(googleLabel, email));
        c.on = true;
        JSONObject ask = googleAsk != null ? googleAsk : new JSONObject().put("parts", new JSONArray().put("gmail").put("calendar").put("contacts"));
        googleNotes.put(googleLabel, new JSONObject().put("parts", ask.optJSONArray("parts")).put("actions", ask.optBoolean("actions"))
          .put("triage", ask.optBoolean("triage")).put("linkedAt", now() / 1000).put("expiresAt", 0)
          .put("drive", was == null || ask.has("drive") && !ask.optBoolean("drive") ? JSONObject.NULL : was.opt("drive")));
        googleAsk = null;
        c.state = "connected";
        c.detail = "Connected: " + emails(c.accounts);
        l.put("message", "Google account «" + googleLabel + "» linked: " + email);
        break;
      }
      case "whatsapp":
        if (whatsappPhone != null) {
          JSONObject p = phones.get(whatsappPhone);
          String last4 = whatsappPhone.substring(whatsappPhone.length() - 4);
          whatsappPhone = null;
          if (p != null) p.put("signedIn", true);
          l.put("message", "Phone ending in " + last4 + " signed in");
          break;
        }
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
      .put("history", history(c) == null ? JSONObject.NULL : history(c))
      .put("phones", "whatsapp".equals(c.id) ? phonesJson() : null);
  }

  /** The phones as GET /connect lists them: the account each backs up to, its sign-in, Business and backup key. */
  private JSONArray phonesJson () throws JSONException {
    JSONArray a = new JSONArray();
    boolean first = true;
    boolean connected = "connected".equals(conns.get("whatsapp").state);
    boolean shared = DemoSecrets.INSTANCE.isSet("WHATSAPP_DECRYPTION_KEY");
    for (Map.Entry<String, JSONObject> e : phones.entrySet()) {
      String n = e.getKey();
      JSONObject p = e.getValue();
      String own = first ? "" : p.optString("email");
      String key = first ? "WHATSAPP_DECRYPTION_KEY" : "WHATSAPP_DECRYPTION_KEY_" + n;
      boolean ownKey = DemoSecrets.INSTANCE.isSet(key);
      a.put(new JSONObject().put("number", n).put("last4", n.substring(n.length() - 4)).put("first", first)
        .put("email", own.isEmpty() ? (whatsappEmail == null ? "" : whatsappEmail) : own).put("ownEmail", !own.isEmpty())
        .put("signedIn", first ? connected : connected && (own.isEmpty() || p.optBoolean("signedIn")))
        .put("business", p.optBoolean("business")).put("key", key).put("keySet", ownKey || shared).put("ownKey", ownKey));
      first = false;
    }
    return a;
  }

  /** POST …/whatsapp/phone { number, email?, business? }: one phone's own account and Business switch. */
  private SecretsClient.Reply phone (JSONObject b) throws JSONException {
    String n = b.optString("number").replaceFirst("^\\+", "");
    if (!n.matches("^[0-9]{7,15}$")) return error(400, "bad_request", "number is the phone's digits");
    JSONObject p = phones.get(n);
    if (p == null) return error(404, "no_phone", "That phone is not one of your WhatsApp numbers");
    if (b.has("email")) {
      String email = b.optString("email").trim();
      if (!email.isEmpty() && !Connect.emailOk(email)) return error(400, "bad_request", "That is not an email address");
      if (!email.equals(p.optString("email"))) p.put("signedIn", false);
      p.put("email", email);
    }
    if (b.has("business")) p.put("business", b.optBoolean("business"));
    return SecretsClient.Reply.json(200, new JSONObject().put("phones", phonesJson()).toString());
  }

  private void numbers (String numbers) throws JSONException {
    for (String n : numbers.split(" ")) if (!n.isEmpty() && !phones.containsKey(n)) phones.put(n, new JSONObject().put("email", ""));
  }

  /**
   * WhatsApp connected with two phones (suslik://settings/demo-connect-whatsapp-phones): the main one, and a WhatsApp
   * Business phone backing up to its own account, not signed in yet, with no key of its own.
   */
  public synchronized void demoPhones () {
    try {
      seed();
      DemoSecrets.INSTANCE.markSet("WHATSAPP_DECRYPTION_KEY", "9e1f");
      whatsappEmail = "adrian.backup@example.com";
      phones.clear();
      numbers("447700900123 447700900042");
      phones.get("447700900042").put("email", "adrian.shop@example.com").put("business", true);
      Conn w = conns.get("whatsapp");
      w.on = true;
      w.state = "connected";
      w.needs = new String[0];
      w.login = null;
      w.accounts = new JSONArray().put(account("backup", whatsappEmail));
      w.detail = "Connected: " + whatsappEmail;
    } catch (JSONException e) {
      // the seed is constant: nothing to report
    }
  }

  // ---------------------------------------------------------------- the guided Google setup

  private boolean clientSet () {
    return DemoSecrets.INSTANCE.isSet("GOOGLE_OAUTH_CLIENT_ID") && DemoSecrets.INSTANCE.isSet("GOOGLE_OAUTH_CLIENT_SECRET");
  }

  /** The client was saved (the demo's Secrets took the signed change): its kind and the way it was made. */
  public synchronized void clientSaved (String type, String path, boolean redirectAdded) {
    googleType = "desktop".equals(type) ? "desktop" : "web".equals(type) ? "web" : "";
    googlePath = GoogleSetup.PERSONAL.equals(path) || GoogleSetup.EXTERNAL.equals(path) ? path : "";
    googleRedirect = redirectAdded ? "ok" : "missing";
    googleCheck = null;
  }

  /** suslik://settings/demo-google-fresh: a server where Google was never set up (no client, no account). */
  public synchronized void googleFresh () {
    try {
      seed();
      Conn g = conns.get("google");
      g.accounts = new JSONArray();
      g.login = null;
      g.on = false;
      g.state = "needs_keys";
      googlePath = "";
      googleType = "";
      googleRedirect = "unknown";
      googleCheck = null;
      googleNotes.clear();
      DemoSecrets.INSTANCE.markUnset("GOOGLE_OAUTH_CLIENT_ID");
      DemoSecrets.INSTANCE.markUnset("GOOGLE_OAUTH_CLIENT_SECRET");
    } catch (JSONException e) {
      // the seed is constant
    }
  }

  /** suslik://settings/demo-google-calendar-off: the next check finds the Calendar API off in the project. */
  private boolean calendarOff;

  public synchronized void googleCalendarOff (boolean off) {
    calendarOff = off;
  }

  private JSONObject check () throws JSONException {
    Conn g = conns.get("google");
    JSONArray out = new JSONArray();
    boolean ok = g.accounts.length() > 0;
    for (int i = 0; i < g.accounts.length(); i++) {
      JSONObject a = g.accounts.getJSONObject(i);
      JSONObject n = googleNotes.get(a.optString("label"));
      JSONArray parts = n == null ? null : n.optJSONArray("parts");
      JSONObject apis = new JSONObject();
      long[] counts = {48_210 - 9_000L * i, 3 + i, 812 - 300L * i};
      for (int k = 0; k < GoogleSetup.PARTS.size(); k++) {
        String part = GoogleSetup.PARTS.get(k);
        boolean asked = parts == null || parts.toString().contains("\"" + part + "\"");
        if (!asked) apis.put(part, new JSONObject().put("state", "skipped").put("count", 0));
        else if ("calendar".equals(part) && calendarOff) {
          ok = false;
          apis.put(part, new JSONObject().put("state", "disabled").put("count", 0)
            .put("message", "This API is off in your Google Cloud project: turn it on, wait a minute, check again")
            .put("fixUrl", "https://console.cloud.google.com/flows/enableapi?apiid=calendar-json.googleapis.com&project=123456789012"));
        } else apis.put(part, new JSONObject().put("state", "ok").put("count", counts[k]));
      }
      out.put(new JSONObject().put("label", a.optString("label")).put("email", a.optString("email"))
        .put("token", new JSONObject().put("ok", true).put("message", "")).put("apis", apis));
    }
    return new JSONObject().put("at", now() / 1000).put("ok", ok).put("accounts", out);
  }

  private static int accountIndex (Conn c, String label) {
    for (int i = 0; i < c.accounts.length(); i++) if (label.equals(c.accounts.optJSONObject(i).optString("label"))) return i;
    return -1;
  }

  /** Google Drive's sign-in: the demo plays Google's page, so the first account without full Drive has it at once. */
  private SecretsClient.Reply driveSignIn () throws JSONException {
    Conn g = conns.get("google");
    for (int i = 0; i < g.accounts.length(); i++) {
      JSONObject n = googleNotes.get(g.accounts.getJSONObject(i).optString("label"));
      if (n != null && !GoogleSetup.DRIVE_FULL.equals(n.optString("drive"))) { n.put("drive", GoogleSetup.DRIVE_FULL); break; }
    }
    return SecretsClient.Reply.json(200, driveExtension(new JSONObject().put("kind", "oauth2").put("state", "open_url")
      .put("url", "https://accounts.google.com/o/oauth2/v2/auth?client_id=demo.apps.googleusercontent.com&scope=https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fdrive")).toString());
  }

  private SecretsClient.Reply driveRemove (String label) throws JSONException {
    JSONObject n = googleNotes.get(label);
    if (n == null || n.isNull("drive")) return error(404, "unknown", "Google Drive is not linked for «" + label + "»");
    n.put("drive", JSONObject.NULL);
    return SecretsClient.Reply.json(200, driveExtension(null).toString());
  }

  private JSONObject driveExtension (JSONObject login) throws JSONException {
    JSONArray accounts = new JSONArray();
    for (Map.Entry<String, JSONObject> e : googleNotes.entrySet()) {
      if (!e.getValue().isNull("drive")) accounts.put(new JSONObject().put("label", e.getKey()).put("name", e.getKey()));
    }
    JSONObject signin = new JSONObject().put("ways", new JSONArray().put(new JSONObject().put("kind", "oauth2").put("label", "Sign in with Google")));
    if (login != null) signin.put("login", login);
    return new JSONObject().put("id", "google-drive").put("title", "Google Drive").put("state", accounts.length() > 0 ? "connected" : "off")
      .put("signin", signin).put("accounts", accounts);
  }

  private JSONObject googleSetup () throws JSONException {
    Conn g = conns.get("google");
    boolean set = clientSet();
    String project = set ? "123456789012" : "";
    boolean clientDone = set && !"missing".equals(googleRedirect);
    JSONArray accounts = new JSONArray();
    long linkedAt = 0;
    for (int i = 0; i < g.accounts.length(); i++) {
      JSONObject a = g.accounts.getJSONObject(i);
      JSONObject n = googleNotes.get(a.optString("label"));
      JSONObject out = new JSONObject().put("label", a.optString("label")).put("email", a.optString("email"))
        .put("parts", n == null ? JSONObject.NULL : n.optJSONArray("parts")).put("actions", n != null && n.optBoolean("actions"))
        .put("triage", n != null && n.optBoolean("triage")).put("linkedAt", n == null ? 0 : n.optLong("linkedAt")).put("expiresAt", 0)
        .put("drive", n == null || n.isNull("drive") ? JSONObject.NULL : n.opt("drive"));
      linkedAt = Math.max(linkedAt, out.optLong("linkedAt"));
      accounts.put(out);
    }
    boolean disabled = googleCheck != null && googleCheck.toString().contains("\"disabled\"");
    boolean checked = googleCheck != null && googleCheck.optBoolean("ok") && googleCheck.optLong("at") >= linkedAt && accounts.length() > 0;
    JSONObject done = new JSONObject().put("personal", clientDone).put("project", set).put("apis", set && !disabled && accounts.length() > 0).put("consent", set)
      .put("publish", set).put("client", clientDone).put("link", accounts.length() > 0).put("check", checked);
    JSONObject paths = new JSONObject()
      .put(GoogleSetup.PERSONAL, new JSONArray().put("personal").put("apis").put("link").put("check"))
      .put(GoogleSetup.EXTERNAL, new JSONArray().put("project").put("consent").put("publish").put("client").put("apis").put("link").put("check"));
    JSONObject next = new JSONObject();
    for (String way : new String[] {GoogleSetup.PERSONAL, GoogleSetup.EXTERNAL}) {
      JSONArray steps = paths.getJSONArray(way);
      String n = steps.getString(steps.length() - 1);
      for (int i = 0; i < steps.length(); i++) if (!done.optBoolean(steps.getString(i))) { n = steps.getString(i); break; }
      next.put(way, n);
    }
    String q = set ? "?project=" + project : "";
    String console = "https://console.cloud.google.com";
    JSONObject links = new JSONObject()
      .put("personal", console + "/auth/overview/personal?clientType=web")
      .put("project", console + "/projectcreate")
      .put("apis", console + "/flows/enableapi?apiid=gmail.googleapis.com,calendar-json.googleapis.com,people.googleapis.com" + (set ? "&project=" + project : ""))
      .put("consent", console + "/auth/overview" + q).put("publish", console + "/auth/audience" + q)
      .put("client", console + "/auth/clients/create" + q).put("clients", console + "/auth/clients" + q)
      .put("permissions", "https://myaccount.google.com/permissions");
    JSONArray redirects = new JSONArray()
      .put(new JSONObject().put("uri", CALLBACK).put("required", true).put("state", set ? googleRedirect : "unknown"))
      .put(new JSONObject().put("uri", "http://localhost:8765/").put("required", false).put("state", set ? "ok" : "unknown"));
    return new JSONObject().put("path", googlePath).put("paths", paths).put("done", done).put("next", next)
      .put("finished", clientDone && accounts.length() > 0 && checked)
      .put("via", "server").put("clientType", "web").put("redirectUris", redirects).put("links", links)
      .put("client", new JSONObject().put("set", set).put("project", project).put("type", googleType).put("path", googlePath).put("checkedAt", 0))
      .put("accounts", accounts).put("testing", false).put("check", googleCheck == null ? JSONObject.NULL : googleCheck)
      .put("login", g.login == null ? JSONObject.NULL : new JSONObject(g.login.toString())).put("labelPattern", Connect.LABEL.pattern());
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

  private static final Pattern MORE = Pattern.compile("^/api/v1/connect/more/([a-z0-9_-]+)(\\?.*)?$");
  private static final Pattern TOKEN = Pattern.compile("^/api/v1/connect/more/([a-z0-9_-]+)/token$");
  private static final Pattern OAUTH = Pattern.compile("^/api/v1/connect/more/([a-z0-9_-]+)/oauth$");
  private static final Pattern PROPOSAL = Pattern.compile("^/api/v1/connect/proposals/([A-Za-z0-9_-]+)$");
  private static final String PROPOSALS = "/api/v1/connect/proposals";
  private static final String CUSTOM_PATH = "/api/v1/connect/custom";
  private static final Pattern CUSTOM_ID = Pattern.compile("^/api/v1/connect/custom/([a-z0-9_-]+)$");
  private static final Pattern MODULE = Pattern.compile("^/api/v1/connect/([a-z]+)/module$");
  private static final Pattern LOGIN = Pattern.compile("^/api/v1/connect/([a-z]+)/login$");

  /** How long the demo "checks" his own MCP server before it answers (the gateway connects to it, up to ~45 s). Tests: 0. */
  static volatile long customCheckMs = 2500;

  /** The demo's server out of reach (suslik://settings/demo-connect-offline): every call fails as with no network. */
  public static volatile boolean offline = false;

  /**
   * One demo extension per sign-in kind is listed (DemoExtensions: "demo-<kind>", and the owner-client oauth2), so each
   * kind's block can be seen. Off: only the catalogue's, as the real server lists them.
   */
  public static volatile boolean everyKind = false;
  /**
   * Captures of how runs end (suslik://settings/demo-run-ends): the no-sign-in demo extension lists four runs, done
   * with a count, partly done, skipped and failed, each with the server's why; his own LinkedIn module's last run is
   * partly done. Off: the runs as before.
   */
  public static volatile boolean runEnds = false;
  /** The sign-in kinds the server has not built yet (501 not_enabled there) sign in too. Off: 501, as the server. */
  public static volatile boolean allBuilt = false;
  /**
   * extensions[] and /api/v1/connect/ext/…: one state machine per sign-in kind. A catalogue extension the old demo also
   * lists (more.connectors, the same service) starts where the old one stands, so both of the demo's answers agree.
   */
  private final DemoExtensions extensions = new DemoExtensions(new DemoExtensions.Legacy() {
    @Override public JSONArray connectors () throws JSONException {
      return more().getJSONArray("connectors");
    }

    @Override public void signedIn (String id) {
      // the old demo's browser sign-in, finished (its only one that the new sheet can finish too)
      if (OURA.equals(id)) {
        ouraState = "connected";
        ouraSignInUntil = 0;
        ouraRun = now() / 1000;
      }
    }
  });

  @Override
  public SecretsClient.Reply send (String method, String path, String body) {
    // Unchecked: SecretsClient reads any failure of the transport as no network.
    if (offline) throw new java.io.UncheckedIOException(new java.io.IOException("offline"));
    // His own server is checked outside the lock: the page keeps polling while it waits, as against the gateway.
    if ("POST".equals(method) && CUSTOM_PATH.equals(path) && customCheckMs > 0) {
      try {
        Thread.sleep(customCheckMs);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
    // The connector sheet's "Add to memory" goes to the memory sources' own route (as on the Memory page): the demo's
    // memory sources answer it, outside this lock (they read which of his connectors are installed without it).
    if (path != null && path.startsWith(MemorySources.PATH)) {
      Object a = DemoMemorySources.answer(method, path, body);
      if (a instanceof String) return SecretsClient.Reply.json(200, (String) a);
      SusException e = a instanceof SusException ? (SusException) a : new SusException(404, "Not found");
      return error(e.code, e.code == 404 ? "unknown" : "bad_request", e.getMessage());
    }
    // The connectors' memory opt-ins are read here, before this object's lock: the memory sources' own lock comes first
    // (its answers read this connector's state through the data health), so taking them in the other order deadlocks.
    Matcher put = path == null ? null : MORE.matcher(path);
    if ("PUT".equals(method) && put != null && put.matches() && body != null && body.contains("\"memory\"")) {
      // PUT …/more/:id {memory}: the connector's memory switch, which is the source's own (cx-<id>).
      try {
        JSONObject b = new JSONObject(body);
        if (b.has("memory")) {
          MemorySources.Request req = MemorySources.setMemory("cx-" + put.group(1), b.getBoolean("memory"));
          Object a = DemoMemorySources.answer(req.method, req.path, req.body);
          if (!(a instanceof String)) {
            SusException e = a instanceof SusException ? (SusException) a : new SusException(404, "Not found");
            return error(e.code, e.code == 404 ? "unknown" : "bad_request", e.getMessage());
          }
          return withMemory(() -> connectorAnswer(put.group(1)));
        }
      } catch (JSONException e) {
        return error(400, "bad_request", "memory: true or false");
      }
    }
    return withMemory(() -> answer(method, path, body));
  }

  private SecretsClient.Reply withMemory (java.util.function.Supplier<SecretsClient.Reply> then) {
    java.util.Map<String, JSONObject> mem = new java.util.HashMap<>();
    for (String id : new String[] {OURA, WEATHER}) mem.put(id, DemoMemorySources.memoryOf("cx-" + id));
    MEMORY_READ.set(mem);
    try {
      return then.get();
    } finally {
      MEMORY_READ.remove();
    }
  }

  private synchronized SecretsClient.Reply connectorAnswer (String id) {
    try {
      seed();
      settle();
      seedMore();
      return moreAnswer(id);
    } catch (JSONException e) {
      return error(500, "internal", "demo");
    }
  }

  private static final ThreadLocal<java.util.Map<String, JSONObject>> MEMORY_READ = new ThreadLocal<>();

  private synchronized SecretsClient.Reply answer (String method, String path, String body) {
    try {
      seed();
      settle();
      if ("GET".equals(method) && Connect.BASE.equals(path)) return SecretsClient.Reply.json(200, overview().toString());
      // Google Drive (an account's access on the Google page) before the catalogue's extensions
      if ("POST".equals(method) && GoogleSetup.DRIVE_SIGNIN.equals(path)) return driveSignIn();
      if ("DELETE".equals(method) && path != null && path.startsWith(GoogleSetup.driveAccount(""))) return driveRemove(path.substring(GoogleSetup.driveAccount("").length()));
      if (path != null && path.startsWith(DemoExtensions.PATH)) {
        SecretsClient.Reply x = extensions.answer(method, path, new JSONObject(body == null || body.isEmpty() ? "{}" : body));
        if (x != null) return x;
      }
      Matcher tm = TOKEN.matcher(path);
      if (tm.matches() && "POST".equals(method)) return token(tm.group(1), new JSONObject(body == null ? "{}" : body));
      Matcher rm = RESTART.matcher(path);
      if (rm.matches() && "POST".equals(method)) return restart(rm.group(1));
      Matcher om = OAUTH.matcher(path);
      if (om.matches() && "POST".equals(method)) return oauth(om.group(1));
      if (PROPOSALS.equals(path) && "POST".equals(method)) return propose(new JSONObject(body == null || body.isEmpty() ? "{}" : body));
      Matcher pm = PROPOSAL.matcher(path);
      if (pm.matches()) {
        seedProposals();
        JSONObject p = proposals.get(pm.group(1));
        if (p == null) return error(404, "unknown", "This proposal was approved, rejected or has expired");
        if ("GET".equals(method)) return SecretsClient.Reply.json(200, p.toString());
        if ("DELETE".equals(method)) {
          proposals.remove(pm.group(1));
          return SecretsClient.Reply.json(200, new JSONObject().put("ok", true).toString());
        }
      }
      Matcher mm = MORE.matcher(path);
      if (mm.matches() && "PUT".equals(method)) return turn(mm.group(1), new JSONObject(body == null ? "{}" : body));
      if (mm.matches() && ("POST".equals(method) || "DELETE".equals(method))) {
        return "POST".equals(method) ? moreConnect(mm.group(1), new JSONObject(body == null ? "{}" : body))
          : moreDisconnect(mm.group(1), Connect.query(path, "account"));
      }
      if ("POST".equals(method) && CUSTOM_PATH.equals(path)) return customAdd(new JSONObject(body == null ? "{}" : body));
      mm = CUSTOM_ID.matcher(path);
      if (mm.matches() && "DELETE".equals(method)) {
        if (custom.remove(mm.group(1)) == null) return error(404, "unknown", "No such server");
        return SecretsClient.Reply.json(200, new JSONObject().put("ok", true).toString());
      }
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
      if ("GET".equals(method) && GoogleSetup.PATH.equals(path)) return SecretsClient.Reply.json(200, googleSetup().toString());
      if ("POST".equals(method) && GoogleSetup.REDIRECTS.equals(path)) {
        if (clientSet()) googleRedirect = "ok";
        return SecretsClient.Reply.json(200, googleSetup().toString());
      }
      if ("POST".equals(method) && GoogleSetup.CHECK.equals(path)) {
        if (!clientSet()) return error(400, "needs_keys", "Add your Google OAuth client first");
        googleCheck = check();
        return SecretsClient.Reply.json(200, googleSetup().toString());
      }
      if ("POST".equals(method) && "/api/v1/connect/google/code".equals(path)) return googleCode(new JSONObject(body));
      if ("POST".equals(method) && BackupPage.BACK_UP_NOW_PATH.equals(path)) return DemoBackups.INSTANCE.backUpNow();   // feature: settings.backups
      SecretsClient.Reply copy = DemoCopies.INSTANCE.answer(method, path, new JSONObject(body == null || body.isEmpty() ? "{}" : body));
      if (copy != null) return copy;
      if ("POST".equals(method) && Connect.WHATSAPP_PHONE.equals(path)) return phone(new JSONObject(body));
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
    JSONObject o = new JSONObject().put("connections", a).put("busy", busy == null ? JSONObject.NULL
      : new JSONObject().put("id", busy.id).put("message", busy.detail).put("at", now() / 1000)).put("more", more());
    extensions.overview(o);
    return o;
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
        boolean server = "server".equals(b.optString("via"));
        if (server) redirect = CALLBACK;
        if (!Connect.labelOk(label)) return error(400, "bad_request", "The nickname is a-z, 0-9 and _, up to 16, starting with a letter");
        if (!server && !redirect.matches("^http://(127\\.0\\.0\\.1|\\[::1\\]):\\d{1,5}/$")) return error(400, "bad_request", "redirectUri must be a loopback address");
        JSONArray parts = b.optJSONArray("parts");
        if (parts != null && parts.length() == 0) return error(400, "bad_request", "parts are gmail, calendar and contacts");
        googleAsk = new JSONObject().put("parts", parts != null ? parts : new JSONArray().put("gmail").put("calendar").put("contacts"))
          .put("actions", b.optBoolean("actions")).put("triage", b.optBoolean("triage"));
        if (b.has("drive")) googleAsk.put("drive", b.optBoolean("drive"));
        // a nickname linked already is linked again: Google is asked for exactly what is sent
        googleState = "st" + Long.toHexString(now()) + "a9";
        googleLabel = label;
        String url = "https://accounts.google.com/o/oauth2/v2/auth?client_id=demo.apps.googleusercontent.com&response_type=code" +
          "&scope=openid%20email%20https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fgmail.modify%20https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fcalendar" +
          "&access_type=offline&prompt=consent&code_challenge=demo-challenge&code_challenge_method=S256" +
          "&redirect_uri=" + enc(redirect) + "&state=" + googleState;
        newLogin(c, "open_url", "Choose your Google account and allow access").put("url", url);
        if (server) {
          // the demo plays the browser: Google's answer reaches the server's callback after a few seconds
          c.loginNext = now() + 7000;
          c.loginNextState = "done";
          googleState = null;
        }
        break;
      }
      case "whatsapp": {
        // Another phone: its own account (the one given is saved first), the same web view, Login.phone its last digits.
        String number = b.optString("number").replaceFirst("^\\+", "");
        if (!number.isEmpty() && !number.equals(phones.isEmpty() ? "" : phones.keySet().iterator().next())) {
          JSONObject p = phones.get(number);
          if (p == null) return error(404, "no_phone", "That phone is not one of your WhatsApp numbers");
          String own = b.optString("email").trim();
          if (!own.isEmpty() && !Connect.emailOk(own)) return error(400, "bad_request", "That is not an email address");
          if (!own.isEmpty()) p.put("email", own);
          String to = p.optString("email").isEmpty() ? whatsappEmail : p.optString("email");
          whatsappPhone = number;
          newLogin(c, "open_url", "Sign in to " + to + " in the window that opens").put("url", "https://accounts.google.com/EmbeddedSetup")
            .put("phone", number.substring(number.length() - 4));
          break;
        }
        whatsappPhone = null;
        String email = b.optString("email").trim(), numbers = b.optString("numbers");
        if (!Connect.emailOk(email)) return error(400, "bad_request", "That is not an email address");
        if (!Connect.numbersOk(numbers)) return error(400, "bad_request", "Numbers are digits with the country code, separated by spaces");
        whatsappEmail = email;
        numbers(numbers);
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

  static SecretsClient.Reply error (int status, String code, String message) {
    try {
      JSONObject j = new JSONObject().put("error", message).put("code", code);
      return new SecretsClient.Reply(status, "application/json", j.toString().getBytes(StandardCharsets.UTF_8), null);
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  // ---------------------------------------------------------------- more connectors and his own MCP servers

  /**
   * The contract's demo data (docs/API.md "More connectors"): Slack connected with one workspace (more can be added),
   * Garmin off (its sign-in asks for the code Garmin emails: a second form), Fireflies waiting for its key in Secrets,
   * flight prices connected, and one own MCP server (Linear). No token, password or code is kept: only whether one came.
   */
  private JSONArray slackAccounts;
  private String garminState = "off";
  private String garminEmail;
  private final Map<String, JSONObject> custom = new LinkedHashMap<>();
  static final String FIREFLIES_KEY = "FIREFLIES_API_KEY";

  private static JSONObject field (String name, String label, boolean secret, String placeholder, String pattern, String hint) throws JSONException {
    return new JSONObject().put("name", name).put("label", label).put("secret", secret).put("placeholder", placeholder).put("pattern", pattern).put("hint", hint);
  }

  private void seedMore () throws JSONException {
    if (slackAccounts != null) return;
    slackAccounts = new JSONArray().put(new JSONObject().put("label", "work").put("name", "Acme (ann)"));
    custom.put("linear", new JSONObject().put("id", "linear").put("name", "Linear").put("url", "https://mcp.linear.app/mcp").put("host", "mcp.linear.app")
      .put("header", "Authorization").put("state", "connected").put("detail", "Connected: 23 tools").put("tools", 23).put("at", now() / 1000));
  }

  private static JSONObject connector (String id, String title, String blurb, String reads, String kind) throws JSONException {
    return new JSONObject().put("id", id).put("title", title).put("blurb", blurb).put("reads", reads).put("kind", kind)
      .put("accounts", new JSONArray()).put("multiple", false).put("fields", new JSONArray()).put("steps", new JSONArray())
      .put("link", JSONObject.NULL).put("needsKeys", new JSONArray());
  }

  private JSONObject slack () throws JSONException {
    boolean on = slackAccounts.length() > 0;
    StringBuilder names = new StringBuilder();
    for (int i = 0; i < slackAccounts.length(); i++) names.append(i > 0 ? ", " : "").append(slackAccounts.getJSONObject(i).optString("name"));
    return connector("slack", "Slack", "Search and read your Slack; writes only after you approve the text.",
      "Reads the channels and messages your Slack account can see.", "form")
      .put("state", on ? "connected" : "off").put("detail", on ? "Connected: " + names : "")
      .put("accounts", new JSONArray(slackAccounts.toString())).put("multiple", true)
      .put("fields", new JSONArray()
        .put(field("label", "Workspace nickname", false, "work", "^[a-z][a-z0-9_]{0,15}$", "a-z, 0-9, _; starts with a letter"))
        .put(field("token", "User OAuth Token", true, "xoxp-…", "^xoxp-[A-Za-z0-9-]{20,250}$", "starts with xoxp-")))
      .put("steps", new JSONArray()
        .put("Open the link: Slack creates a small app for your workspace from Suslik's manifest.")
        .put("Install it to your workspace.")
        .put("In OAuth & Permissions, copy the User OAuth Token (xoxp-…) and paste it here."))
      .put("link", new JSONObject().put("title", "Create the Slack app").put("url", "https://api.slack.com/apps?new_app=1"));
  }

  private JSONObject garmin () throws JSONException {
    JSONObject g = connector("garmin", "Garmin", "Your sleep, HRV, workouts and daily health report.",
      "Reads your Garmin Connect health data; changes nothing there.", "form")
      .put("steps", new JSONArray().put("Sign in with your Garmin Connect email and password.").put("If Garmin emails you a code, enter it on the next screen."));
    switch (garminState) {
      case "waiting":
        return g.put("state", "waiting").put("detail", "Garmin emailed you a code: enter it below.")
          .put("fields", new JSONArray().put(field("code", "Code from Garmin", false, "123456", "^\\d{6}$", "6 digits")));
      case "connected":
        return g.put("state", "connected").put("detail", "Connected: " + garminEmail)
          .put("accounts", new JSONArray().put(new JSONObject().put("label", "garmin").put("name", garminEmail)));
      default:
        return g.put("state", "off").put("detail", "")
          .put("fields", new JSONArray()
            .put(field("email", "Garmin email", false, "you@example.com", "^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", "the email you sign in to Garmin Connect with"))
            .put(field("password", "Garmin password", true, "", "", "")));
    }
  }

  private JSONObject fireflies () throws JSONException {
    boolean key = DemoSecrets.INSTANCE.isSet(FIREFLIES_KEY);
    JSONObject f = connector("fireflies", "Fireflies", "Meetings Fireflies recorded become notes.", "Reads your Fireflies transcripts.", "keys")
      .put("state", key ? "connected" : "off").put("detail", key ? "Connected" : "Needs the Fireflies API key");
    if (!key) f.put("needsKeys", new JSONArray().put(new JSONObject().put("key", FIREFLIES_KEY).put("label", "Fireflies API key")));
    return f;
  }

  private JSONObject more () throws JSONException {
    seedMore();
    seedProposals();
    JSONArray own = new JSONArray();
    for (JSONObject c : custom.values()) own.put(new JSONObject(c.toString()));
    JSONArray list = new JSONArray().put(slack()).put(garmin()).put(fireflies())
      .put(connector("flights", "Flight prices", "Live flight prices and the cheapest days to fly.", "Searches flights; books nothing.", "keys")
        .put("state", "connected").put("detail", "Connected"))
      .put(oura()).put(ownerModule()).put(ownerModuleOff()).put(ownerModuleHung());
    if (weatherOn != null) list.put(weather());
    if (slackBackupOn != null) list.put(slackBackup());
    if (bankMailOn != null) list.put(bankMail());
    for (JSONObject c : DemoCopies.INSTANCE.addons()) list.put(c);   // feature: settings.backups
    JSONArray waiting = new JSONArray();
    for (JSONObject p : proposals.values()) {
      JSONObject w = new JSONObject().put("id", p.getString("id")).put("title", p.getString("title")).put("state", p.getString("state")).put("at", p.getLong("at"));
      if (p.has("kind")) w.put("kind", p.getString("kind"));
      waiting.put(w);
    }
    return new JSONObject().put("connectors", list).put("custom", own).put("customAvailable", true).put("customWhy", "").put("proposals", waiting);
  }

  /**
   * A module he installed on his server himself (suslik docs/modules/owner-modules.md), as the server lists it in
   * more.connectors: kind form with no way in, fields or memory, read-only, its state the server's sentence. The
   * gateway passes its source on as catalog. Invented data; its reads names no setting (ConnectKeyNamesGuardTest).
   */
  private JSONObject ownerModule () throws JSONException {
    return connector(OWNER_MODULE, "LinkedIn", "The assistant reads and acts on your LinkedIn through its own connector, signed in as you.",
      "You installed this module yourself; Suslik doesn't ship it. You can restart it here, or ask the assistant to check it, update it or turn it off.", "form")
      .put("source", "catalog").put("on", true).put("state", "connected").put("detail", "Running · installed by you")
      .put("auth", new JSONArray()).put("memory", JSONObject.NULL).put("needsSignin", false)
      .put("lastRun", runEnds
        ? DemoExtensions.end(now() / 1000 - 25 * 60, true, "partial", "LinkedIn sent only the first page of messages; the rest comes with the next run.", 12, "message")
          .put("message", "did only part of its work")
        : new JSONObject().put("at", now() / 1000 - 25 * 60).put("ok", true).put("message", "keepalive job ok"))
      .put("restartable", true);
  }

  /** A second module of his, switched off on the server: Add a service lists it with the server's sentence. */
  private JSONObject ownerModuleOff () throws JSONException {
    return connector(OWNER_MODULE_OFF, "Paperless", "Your scanned letters and bills, searchable by the assistant.",
      "You installed this module yourself; Suslik doesn't ship it. You can restart it here, or ask the assistant to check it, update it or turn it off.", "form")
      .put("source", "catalog").put("on", false).put("state", "off").put("detail", "Off · installed by you")
      .put("auth", new JSONArray()).put("memory", JSONObject.NULL).put("needsSignin", false).put("lastRun", JSONObject.NULL);
  }

  /**
   * A third module of his that stopped answering: the server's liveness job restarted it three times in an hour and
   * gave up, so the row is failed and says to tap Restart (restartable). Restart brings it back after a moment.
   */
  private JSONObject ownerModuleHung () throws JSONException {
    boolean back = hungRestartedAt > 0 && now() - hungRestartedAt >= RESTART_MS;
    return connector(OWNER_MODULE_HUNG, "Home lab", "The sensors and switches of your home server, for the assistant.",
      "You installed this module yourself; Suslik doesn't ship it. You can restart it here, or ask the assistant to check it, update it or turn it off.", "form")
      .put("source", "catalog").put("on", true).put("state", back ? "connected" : "failed")
      .put("detail", back ? "Running · installed by you"
        : "It stopped answering, and restarting it by itself did not help. Tap Restart, or ask the assistant to restart it.")
      .put("auth", new JSONArray()).put("memory", JSONObject.NULL).put("needsSignin", false).put("lastRun", JSONObject.NULL)
      .put("restartable", true).put("care", hungCare(back));
  }

  /**
   * The hung module's care (module doctor): it leaks processes (498 of its 512, 12 at start) and is near its memory
   * limit; the liveness job restarted it, a settings change he approved before; the assistant asks to rebuild it.
   * After Restart it starts small again and the log says so.
   */
  private JSONObject hungCare (boolean back) throws JSONException {
    long s = now() / 1000, started = back ? hungRestartedAt / 1000 : s - 6 * 3600;
    JSONArray history = new JSONArray();
    if (back) history.put(new JSONObject().put("at", hungRestartedAt / 1000).put("container", "homelab-mcp").put("event", "Restarted").put("why", "").put("by", "you"));
    history.put(new JSONObject().put("at", s - 40 * 60).put("container", "homelab-mcp").put("event", "Restarted automatically: it stopped answering").put("why", "").put("by", ""))
      .put(new JSONObject().put("at", s - 2 * 86400).put("container", "homelab-mcp").put("event", "Settings changed").put("why", "Memory limit: 512 MB → 1024 MB").put("by", "assistant, approved by you"));
    return new JSONObject()
      .put("usage", new JSONArray().put(new JSONObject().put("container", "homelab-mcp").put("pids", back ? 14 : 498).put("pidsLimit", 512).put("pidsAtStart", 12)
        .put("memMb", back ? 186 : 900).put("memLimitMb", 1024).put("memMbAtStart", 180).put("cpuPct", back ? 1.5 : 37.2).put("startedAt", started).put("at", s - 30)))
      .put("history", history)
      .put("pending", new JSONArray().put(new JSONObject().put("id", DemoSecrets.MODULE_FIX).put("sentence", "rebuild homelab-mcp from its source")
        .put("tier", "low").put("expires", s + 40 * 60)));
  }

  /** POST …/:id/restart: one of his modules that is on; the demo's container is back RESTART_MS later. */
  private SecretsClient.Reply restart (String id) throws JSONException {
    if (OWNER_MODULE_HUNG.equals(id)) hungRestartedAt = now();
    else if (!OWNER_MODULE.equals(id)) return error(404, "unknown", "Nothing of that name runs on this server");
    String service = (OWNER_MODULE_HUNG.equals(id) ? "homelab" : id) + "-mcp";
    return SecretsClient.Reply.json(200, new JSONObject().put("ok", true).put("restarted", new JSONArray().put(service)).toString());
  }

  static final String OWNER_MODULE = "linkedin", OWNER_MODULE_OFF = "paperless", OWNER_MODULE_HUNG = "homelab";
  static final long RESTART_MS = 3000;
  private long hungRestartedAt = 0;
  private static final Pattern RESTART = Pattern.compile("^/api/v1/connect/([a-z0-9_-]+)/restart$");

  private SecretsClient.Reply moreAnswer (String id) throws JSONException {
    JSONObject c = "slack".equals(id) ? slack() : "garmin".equals(id) ? garmin() : OURA.equals(id) ? oura() : OWNER_MODULE.equals(id) ? ownerModule() : OWNER_MODULE_OFF.equals(id) ? ownerModuleOff() : OWNER_MODULE_HUNG.equals(id) ? ownerModuleHung() : WEATHER.equals(id) && weatherOn != null ? weather()
      : SLACK_BACKUP.equals(id) && slackBackupOn != null ? slackBackup() : BANK_MAIL.equals(id) && bankMailOn != null ? bankMail()
      : DemoCopies.INSTANCE.addon(id);
    return SecretsClient.Reply.json(200, c == null ? "{}" : c.toString());
  }

  /** A field's value against its pattern, as the gateway checks it: 400 bad_value naming the field and why. */
  private static SecretsClient.Reply badValue (JSONObject connector, JSONObject values) throws JSONException {
    JSONArray fields = connector.getJSONArray("fields");
    for (int i = 0; i < fields.length(); i++) {
      JSONObject f = fields.getJSONObject(i);
      String v = values.optString(f.getString("name")).trim();
      String pattern = f.optString("pattern");
      if (v.isEmpty()) return error(400, "bad_value", f.optString("label") + ": empty");
      if (!pattern.isEmpty() && !Pattern.compile(pattern).matcher(v).find()) return error(400, "bad_value", f.optString("label") + ": " + f.optString("hint"));
    }
    return null;
  }

  private SecretsClient.Reply moreConnect (String id, JSONObject b) throws JSONException {
    seedMore();
    if (OURA.equals(id)) return error(400, "bad_request", "A token goes to …/token: {token}");
    if ("fireflies".equals(id) || "flights".equals(id)) return error(400, "bad_request", "This connector takes a key: set it in Settings ▸ Secrets");
    if (!"slack".equals(id) && !"garmin".equals(id)) return error(404, "unknown", "No such connector");
    JSONObject values = b.optJSONObject("values");
    if (values == null) return error(400, "bad_request", "values: the form's fields");
    JSONObject now = "slack".equals(id) ? slack() : garmin();
    SecretsClient.Reply bad = badValue(now, values);
    if (bad != null) return bad;
    if ("slack".equals(id)) {
      String label = values.getString("label").trim();
      for (int i = 0; i < slackAccounts.length(); i++) {
        if (label.equals(slackAccounts.getJSONObject(i).optString("label"))) return error(400, "bad_value", "Workspace nickname: «" + label + "» is linked already");
      }
      if (values.getString("token").contains("BAD")) {
        return SecretsClient.Reply.json(200, slack().put("state", "failed").put("detail", "Slack refused the token (invalid_auth): copy it again from OAuth & Permissions").toString());
      }
      slackAccounts.put(new JSONObject().put("label", label).put("name", Character.toUpperCase(label.charAt(0)) + label.substring(1) + " (ann)"));
      return moreAnswer(id);
    }
    if ("waiting".equals(garminState)) {
      if ("000000".equals(values.getString("code").trim())) {
        return SecretsClient.Reply.json(200, garmin().put("state", "failed").put("detail", "Garmin did not take that code: sign in again for a new one").toString());
      }
      garminState = "connected";
    } else if (!"connected".equals(garminState)) {
      garminEmail = values.getString("email").trim();
      garminState = "waiting";
    }
    return moreAnswer(id);
  }

  private SecretsClient.Reply moreDisconnect (String id, String account) throws JSONException {
    seedMore();
    if ("slack".equals(id)) {
      JSONArray left = new JSONArray();
      boolean found = false;
      for (int i = 0; i < slackAccounts.length(); i++) {
        JSONObject a = slackAccounts.getJSONObject(i);
        if (a.optString("label").equals(account)) found = true;
        else left.put(a);
      }
      if (!found) return error(400, "bad_request", "account: which workspace to disconnect");
      slackAccounts = left;
      return moreAnswer(id);
    }
    if ("garmin".equals(id)) {
      garminState = "off";
      garminEmail = null;
      return moreAnswer(id);
    }
    if (OURA.equals(id)) {
      ouraState = "off";
      return moreAnswer(id);
    }
    return error(404, "unknown", "No such connector");
  }

  private SecretsClient.Reply customAdd (JSONObject b) throws JSONException {
    seedMore();
    String name = b.optString("name").trim(), url = b.optString("url").trim(), header = b.optString("header").trim();
    if (!Connect.customNameOk(name)) return error(400, "bad_value", "Name: up to 40 characters");
    if (!Connect.mcpUrlOk(url)) return error(400, "bad_value", "Server URL: an https:// address");
    if (!Connect.headerNameOk(header)) return error(400, "bad_value", "Header: letters, digits and dashes");
    if (header.isEmpty() && !b.optString("value").isEmpty()) return error(400, "bad_value", "Header: name the header the value goes in");
    String host = Connect.hostOf(url);
    if (host.endsWith(".invalid")) return error(422, "unreachable", "Nothing answered at " + host + ": the connection was refused.");
    for (JSONObject c : custom.values()) if (url.equals(c.optString("url"))) return error(400, "bad_value", "Server URL: this server is added already");
    String id = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    if (id.isEmpty() || custom.containsKey(id)) id = "mcp-" + Long.toHexString(now() % 0xFFFFF);
    JSONObject c = new JSONObject().put("id", id).put("name", name).put("url", url).put("host", host).put("header", header)
      .put("state", "connected").put("detail", "Connected: 12 tools").put("tools", 12).put("at", now() / 1000);
    custom.put(id, c);
    return SecretsClient.Reply.json(200, c.toString());
  }

  // ---------------------------------------------------------------- the connector framework (docs/API.md "Connector framework")

  /**
   * Oura from the catalog, connected with its memory on (its sign-in by the browser, or a personal token); one proposal
   * waiting for his approval: Weather, a keyless Open-Meteo connector the assistant drafted. Approving it (the signed
   * connector.approve, through the demo's Secrets) installs his own connector my-weather, on, memory off. Invented data:
   * the account, the counts and the times are made up.
   */
  static final String OURA = "oura", WEATHER = "my-weather";
  /** Oura's sign-in page in the demo (never opened: the demo has no network; its "callback" comes 3 s later). */
  public static final String OURA_AUTHORIZE = "https://cloud.ouraring.com/oauth/authorize?response_type=code&client_id=demo-client&state=demo-state";
  private String ouraState = "connected";
  private long ouraSignInUntil, ouraRun;
  /** my-weather, his own connector (approved long ago in the demo): null when deleted; else whether it is on. */
  private Boolean weatherOn = Boolean.TRUE;
  private long weatherRun;
  private final Map<String, JSONObject> proposals = new LinkedHashMap<>();
  /** His connectors installed (read by the demo's memory sources and data health without this object's lock). */
  private static final java.util.Set<String> INSTALLED = java.util.concurrent.ConcurrentHashMap.newKeySet();
  static { INSTALLED.add(WEATHER); }

  private void resetFramework () {
    ouraState = "connected";
    ouraSignInUntil = 0;
    ouraRun = 0;
    weatherOn = Boolean.TRUE;
    weatherRun = now() / 1000 - 90 * 60;
    proposals.clear();
    proposalsSeeded = false;
    INSTALLED.clear();
    INSTALLED.add(WEATHER);
    slackBackupOn = Boolean.TRUE;
    slackBackupRolledBack = false;
    bankMailOn = Boolean.TRUE;
  }

  // ---------------------------------------------------------------- his add-ons (docs/API.md "Addon"; invented data)

  /** The version of Slack text backup before its last change (the contract's invented digest). */
  static final String PREVIOUS_DIGEST = new String(new char[64]).replace('\0', 'a');
  static final String SLACK_BACKUP = "my-slack-backup", BANK_MAIL = "my-bank-mail", GARMIN_WEEK = "p00000000000000a1";
  /** null: removed; else whether it is on. */
  private Boolean slackBackupOn = Boolean.TRUE, bankMailOn = Boolean.TRUE;
  /** Slack text backup went back to the version before its last change (so there is none before it any more). */
  private boolean slackBackupRolledBack;

  /** The add-on's code as the demo installs it (its digest is what connector.on signs). */
  static final String SLACK_BACKUP_CODE = "def run(slack, vault):\n    for channel in slack.channels():\n        vault.write_day(channel)\n";
  static final String BANK_MAIL_CODE = "def run(vault, inbox):\n    for note in vault.read('Gmail/'):\n        inbox.maybe_send(note)\n";

  /** The most recent 3:00 on the phone's clock at or before now (epoch s): Slack text backup's last run. */
  private long lastThree () {
    java.time.ZonedDateTime t = java.time.Instant.ofEpochMilli(now()).atZone(java.time.ZoneId.systemDefault());
    java.time.ZonedDateTime three = t.toLocalDate().atTime(3, 0).atZone(t.getZone());
    if (three.isAfter(t)) three = three.minusDays(1);
    return three.toEpochSecond();
  }

  private static final String SEALED_REACH = "Nothing on the internet.", NO_KEYS = "No keys or passwords.";

  private JSONObject slackBackup () throws JSONException {
    boolean on = Boolean.TRUE.equals(slackBackupOn);
    long last = lastThree();
    String did = "Saved 1,240 Slack messages from 14 channels.";
    JSONObject addon = new JSONObject().put("schedule", "Every day at 03:00")
      .put("scheduleParts", new JSONObject().put("kind", "daily").put("at", last + 24 * 3600))
      .put("reads", lines("Your Slack messages in demo (workspace): every channel and conversation you're in, read only. The add-on never gets your Slack sign-in."))
      .put("writes", lines("Notes in your vault folder Add-ons/Slack/. Nothing you edited is replaced and nothing is deleted."))
      .put("reach", lines(SEALED_REACH)).put("gets", lines(NO_KEYS)).put("recipe", JSONObject.NULL)
      .put("lastRun", new JSONObject().put("at", last).put("ok", true).put("did", did).put("why", ""))
      .put("lastOk", last).put("nextRun", on ? last + 24 * 3600 : JSONObject.NULL)
      .put("previous", slackBackupRolledBack ? JSONObject.NULL : new JSONObject().put("digest", PREVIOUS_DIGEST))
      .put("folder", "Add-ons/Slack").put("tests", 5);
    return connector(SLACK_BACKUP, "Slack text backup", "Your Slack messages, saved as notes in your vault every night.",
      "Reads your Slack messages; changes nothing in Slack.", "form")
      .put("source", "custom").put("on", on).put("state", on ? "connected" : "off").put("detail", on ? did : "Paused.")
      .put("auth", new JSONArray().put(auth("none", "No sign-in needed"))).put("needsSignin", false)
      .put("digest", digest(SLACK_BACKUP_CODE)).put("addon", addon);
  }

  private JSONObject bankMail () throws JSONException {
    boolean on = Boolean.TRUE.equals(bankMailOn);
    long t = now() / 1000;
    String why = "Your vault's Gmail folder is larger than an add-on may read (2000 notes, 50 MB).";
    JSONObject addon = new JSONObject().put("schedule", "Every 6 hours")
      .put("scheduleParts", new JSONObject().put("kind", "every").put("minutes", 360))
      .put("reads", lines("A copy of your vault folder Gmail/, read only."))
      .put("writes", lines("Notes in your vault folder Add-ons/Bank/. Nothing you edited is replaced and nothing is deleted."))
      .put("reach", lines(SEALED_REACH)).put("gets", lines(NO_KEYS)).put("recipe", JSONObject.NULL)
      .put("lastRun", new JSONObject().put("at", t - 2 * 3600).put("ok", false).put("did", "").put("why", why))
      .put("lastOk", JSONObject.NULL).put("nextRun", on ? t + 4 * 3600 : JSONObject.NULL)
      .put("previous", JSONObject.NULL).put("folder", "Add-ons/Bank").put("tests", 3);
    return connector(BANK_MAIL, "Bank mail", "Your bank's emails, summed up as notes in your vault.",
      "Reads a copy of your Gmail notes; changes nothing.", "form")
      .put("source", "custom").put("on", on).put("state", on ? "failed" : "off").put("detail", on ? why : "Paused.")
      .put("auth", new JSONArray().put(auth("none", "No sign-in needed"))).put("needsSignin", false)
      .put("digest", digest(BANK_MAIL_CODE)).put("addon", addon);
  }

  /** The Garmin week proposal's code, as the assistant would write it (invented). */
  static final String GARMIN_WEEK_CODE = String.join("\n",
    "from datetime import date, timedelta",
    "",
    "",
    "def run(vault, inbox, today=None):",
    "    today = today or date.today()",
    "    start = today - timedelta(days=7)",
    "    runs = []",
    "    for note in vault.read(\"Garmin/\"):",
    "        day = note.meta.get(\"date\")",
    "        if not day or day < start.isoformat():",
    "            continue",
    "        if note.meta.get(\"kind\") == \"run\":",
    "            runs.append((day, float(note.meta.get(\"km\", 0))))",
    "    if not runs:",
    "        return",
    "    total = sum(km for _, km in runs)",
    "    day, longest = max(runs, key=lambda r: r[1])",
    "    weekday = date.fromisoformat(day).strftime(\"%A\")",
    "    inbox.send(f\"You ran {total:.1f} km in {len(runs)} runs this week; \"",
    "               f\"your longest was {longest:.1f} km on {weekday}.\")");

  static final String GARMIN_WEEK_SAMPLE = "[\n  {\"path\": \"Garmin/Run 2026-11-30.md\", \"date\": \"2026-11-30\", \"kind\": \"run\", \"km\": 5.1},\n"
    + "  {\"path\": \"Garmin/Run 2026-12-02.md\", \"date\": \"2026-12-02\", \"kind\": \"run\", \"km\": 6.1},\n"
    + "  {\"path\": \"Garmin/Run 2026-12-05.md\", \"date\": \"2026-12-05\", \"kind\": \"run\", \"km\": 10.2}\n]";

  private JSONObject garminWeek () throws JSONException {
    String message = "You ran 21.4 km in 3 runs this week; your longest was 10.2 km on Saturday.";
    java.time.ZonedDateTime monday = java.time.Instant.ofEpochMilli(now()).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
      .with(java.time.temporal.TemporalAdjusters.next(java.time.DayOfWeek.MONDAY)).atTime(8, 0).atZone(java.time.ZoneId.systemDefault());
    JSONObject sheet = new JSONObject().put("when", "Mondays at 08:00")
      .put("whenParts", new JSONObject().put("kind", "weekly").put("days", new JSONArray().put("mon")).put("at", monday.toEpochSecond()))
      .put("reads", lines("A copy of your vault folder Garmin/, read only."))
      .put("writes", lines("Short messages to you, in your Inbox (at most 3 a run)."))
      .put("reach", lines(SEALED_REACH)).put("gets", lines(NO_KEYS))
      .put("cant", "It runs sealed off: it can't see your other data, your other add-ons, the server's keys, or anyone else's data.")
      .put("params", new JSONArray()).put("changes", new JSONArray()).put("recipe", JSONObject.NULL)
      .put("proof", new JSONObject().put("state", "passed")
        .put("tests", new JSONObject().put("passed", 4).put("failed", 0).put("failure", ""))
        .put("dryRun", new JSONObject().put("ok", true).put("did", "Would send: You ran 21.4 km in 3 runs this week.")
          .put("files", new JSONArray()).put("count", 0).put("messages", 1).put("why", "").put("sample", "").put("message", message)))
      .put("code", GARMIN_WEEK_CODE).put("tests", JSONObject.NULL).put("previousCode", JSONObject.NULL)
      .put("samples", new JSONObject().put("vault.json", GARMIN_WEEK_SAMPLE));
    return new JSONObject().put("id", GARMIN_WEEK).put("title", "Garmin week").put("state", "new").put("kind", "addon")
      .put("at", now() / 1000 - 10 * 60).put("digest", digest(GARMIN_WEEK_CODE))
      .put("summary", new JSONObject()).put("definition", new JSONObject().put("id", "my-garmin-week").put("title", "Garmin week"))
      .put("transform", "").put("addon", sheet);
  }

  /**
   * POST /api/v1/connect/proposals: the demo takes one kind, a copy of the backup ("Add a copy" on the Backups page, the
   * backup-copy recipe's description), and makes its add-on proposal as the server would; anything else is refused.
   */
  // feature: settings.backups
  private SecretsClient.Reply propose (JSONObject b) throws JSONException {
    seedProposals();
    Object d = b.opt("definition");
    JSONObject def = d instanceof JSONObject ? (JSONObject) d : d instanceof String ? new JSONObject((String) d) : null;
    JSONObject addon = def == null ? null : def.optJSONObject("addon");
    JSONObject with = addon == null ? null : addon.optJSONObject("with");
    if (with == null || !BackupCopies.RECIPE.equals(addon.optString("recipe"))) {
      return error(400, "bad_request", "The demo takes no new proposals but a copy of your backup: ask the assistant on a real server");
    }
    String id = def.optString("id"), kind = with.optString("kind");
    if (!id.matches("^my-copy-[a-z]+(-[2-9])?$") || DemoCopies.INSTANCE.has(id) || !("dropbox".equals(kind) || "drive".equals(kind))) {
      return SecretsClient.Reply.json(422, new JSONObject().put("error", "Not accepted").put("code", "invalid")
        .put("reasons", new JSONArray().put("A copy with that name exists, or that place isn't offered.")).toString());
    }
    String pid = "p" + digest(def.toString() + now()).substring(0, 15);
    String title = def.optString("title");
    JSONObject sheet = new JSONObject().put("when", "After the nightly backup").put("whenParts", new JSONObject().put("kind", "after"))
      .put("reads", new JSONArray()).put("writes", lines("A copy of your encrypted backup, in the place you sign in to."))
      .put("reach", lines("The place you sign in to, through Suslik's backup copying tool.")).put("gets", lines(NO_KEYS))
      .put("cant", "It runs sealed off: it can't see your other data, your other add-ons and connections, the server's keys, or anyone else's data.")
      .put("params", new JSONArray()).put("changes", new JSONArray()).put("recipe", BackupCopies.RECIPE).put("proof", JSONObject.NULL)
      .put("code", JSONObject.NULL).put("tests", JSONObject.NULL).put("previousCode", JSONObject.NULL).put("samples", new JSONObject());
    proposals.put(pid, new JSONObject().put("id", pid).put("title", title).put("state", "new").put("kind", "addon").put("at", now() / 1000)
      .put("digest", digest(def.toString())).put("summary", new JSONObject()).put("definition", def).put("transform", "").put("addon", sheet));
    return SecretsClient.Reply.json(200, new JSONObject().put("id", pid).put("digest", digest(def.toString())).put("title", title).toString());
  }

  /** Whether his own connector [id] is installed (approved); lock-free. */
  public static boolean installed (String id) {
    return INSTALLED.contains(id);
  }

  /** The demo's Oura, signed out (the sign-in sheet's captures: suslik://settings/demo-connector-oura-off). */
  public synchronized void ouraSignedOut () {
    ouraState = "off";
    ouraSignInUntil = 0;
    extensions.follow(OURA);
  }

  private static JSONObject auth (String kind, String label, String... steps) throws JSONException {
    JSONArray a = new JSONArray();
    for (String x : steps) a.put(x);
    return new JSONObject().put("kind", kind).put("label", label).put("steps", a);
  }

  private static JSONArray lines (String... lines) {
    JSONArray a = new JSONArray();
    for (String x : lines) a.put(x);
    return a;
  }

  /** The memory opt-in as the memory sources keep it (cx-<id>): on, its episodes, and what is fetched and ready. */
  private static JSONObject memory (String id, long ready) throws JSONException {
    java.util.Map<String, JSONObject> read = MEMORY_READ.get();
    JSONObject s = read == null ? null : read.get(id);
    boolean on = s != null && s.optBoolean("on", false);
    return new JSONObject().put("on", on).put("episodes", s == null ? 0 : s.optLong("episodes", 0)).put("ready", ready);
  }

  private JSONObject oura () throws JSONException {
    long t = now() / 1000;
    boolean connected = "connected".equals(ouraState);
    JSONObject o = connector(OURA, "Oura", "Your sleep, readiness and activity, and how they trend.",
      "Reads your daily sleep, readiness and activity from Oura; changes nothing there.", "form")
      .put("source", "catalog").put("on", true)
      .put("state", ouraSignInUntil > 0 ? "waiting" : ouraState)
      .put("detail", ouraSignInUntil > 0 ? "Waiting for Oura's sign-in in the browser" : connected ? "Connected as alex@example.org" : "")
      .put("auth", new JSONArray()
        .put(auth("oauth2", "Sign in with Oura", "Your browser opens Oura's sign-in page.", "Allow Suslik to read your daily data; you come back here by yourself."))
        .put(auth("token", "Use a personal token", "On cloud.ouraring.com, open Personal Access Tokens and create one.", "Paste it here: it goes to your server once and is never shown again.")
          .put("field", new JSONObject().put("name", "token").put("label", "Personal access token").put("placeholder", "")
            .put("pattern", "^[A-Za-z0-9_-]{20,200}$").put("hint", "20 or more letters, digits, - and _"))))
      .put("memory", memory(OURA, connected ? 1240 : 0))
      .put("needsSignin", false)
      .put("lastRun", connected ? new JSONObject().put("at", ouraRun > 0 ? ouraRun : t - 42 * 60).put("ok", true).put("message", "3 requests to api.ouraring.com") : JSONObject.NULL)
      .put("summary", new JSONObject().put("fetches", lines("Reads from api.ouraring.com")).put("domains", lines("api.ouraring.com"))
        .put("every", "Every 6 hours").put("stores", lines("Each day goes into memory as one entry", "A weekly summary of sleep, readiness and steps"))
        .put("needs", new JSONArray().put(new JSONObject().put("kind", "oauth2").put("label", "Your Oura sign-in"))).put("script", JSONObject.NULL));
    if (connected) o.put("accounts", new JSONArray().put(new JSONObject().put("label", "oura").put("name", "alex@example.org")));
    return o;
  }

  private JSONObject airQualitySummary () throws JSONException {
    return new JSONObject().put("fetches", lines("Reads from air-quality-api.open-meteo.com"))
      .put("domains", lines("air-quality-api.open-meteo.com")).put("every", "Every 6 hours")
      .put("stores", lines("Each day's air quality goes into memory as one entry", "A weekly summary of fine particles and pollen"))
      .put("needs", new JSONArray().put(new JSONObject().put("kind", "none").put("label", "Nothing: Open-Meteo needs no key or sign-in")))
      .put("script", JSONObject.NULL);
  }

  /** The Air quality proposal's definition: Open-Meteo's air quality API, keyless; no script. */
  static final String AIR_QUALITY_DEFINITION = "{\"id\":\"air-quality\",\"version\":1,\"title\":\"Air quality\","
    + "\"blurb\":\"Daily air quality where you live, and how the week compares.\",\"domains\":[\"air-quality-api.open-meteo.com\"],"
    + "\"auth\":[{\"kind\":\"none\",\"label\":\"No sign-in needed\"}],"
    + "\"fetch\":[{\"id\":\"daily\",\"url\":\"https://air-quality-api.open-meteo.com/v1/air-quality\","
    + "\"query\":{\"latitude\":\"52.52\",\"longitude\":\"13.41\",\"hourly\":\"pm2_5,pm10,european_aqi\",\"past_days\":\"7\"},"
    + "\"items\":\"hourly\",\"key\":\"{time}\",\"every\":\"6h\",\"backfillDays\":30}],"
    + "\"episodes\":[{\"from\":\"daily\",\"name\":\"Air quality · {time}\",\"when\":\"{time}\","
    + "\"body\":\"Fine particles {pm2_5|round1} µg/m³, coarse {pm10|round1} µg/m³; European index {european_aqi|round}.\"}],"
    + "\"memory\":{\"group\":\"cx_air_quality\",\"kind\":\"air\"}}";

  private JSONObject weatherSummary () throws JSONException {
    return new JSONObject().put("fetches", lines("Reads from api.open-meteo.com"))
      .put("domains", lines("api.open-meteo.com")).put("every", "Every 6 hours")
      .put("stores", lines("Each day's weather goes into memory as one entry", "A weekly summary of temperature and rain"))
      .put("needs", new JSONArray().put(new JSONObject().put("kind", "none").put("label", "Nothing: Open-Meteo needs no key or sign-in")))
      .put("script", JSONObject.NULL);
  }

  private JSONObject weather () throws JSONException {
    boolean on = Boolean.TRUE.equals(weatherOn);
    return connector(WEATHER, "Weather", "Daily weather where you live, and how the week compares.", "Reads forecasts and past days from Open-Meteo; needs no account.", "form")
      .put("source", "custom").put("on", on).put("state", on ? "connected" : "off").put("detail", on ? "Running" : "Turned off")
      .put("auth", new JSONArray().put(auth("none", "No sign-in needed")))
      .put("digest", digest(WEATHER_DEFINITION))
      .put("memory", memory(WEATHER, 1240)).put("needsSignin", false)
      .put("lastRun", weatherRun > 0 ? new JSONObject().put("at", weatherRun).put("ok", true).put("message", "2 requests to api.open-meteo.com") : JSONObject.NULL)
      .put("summary", weatherSummary());
  }

  private JSONObject withingsSummary () throws JSONException {
    return new JSONObject().put("fetches", lines("Reads from wbsapi.withings.net"))
      .put("domains", lines("wbsapi.withings.net")).put("every", "Every 6 hours")
      .put("stores", lines("Each weigh-in goes into memory as one entry", "A weekly summary of weight"))
      .put("needs", new JSONArray().put(new JSONObject().put("kind", "token").put("label", "Your Withings token")))
      .put("script", JSONObject.NULL);
  }

  /** The Withings proposal's definition (a bearer token; no script). */
  static final String WITHINGS_DEFINITION = "{\"id\":\"my-withings\",\"version\":1,\"title\":\"Withings\","
    + "\"blurb\":\"Weight and body measurements from your Withings scale.\",\"domains\":[\"wbsapi.withings.net\"],"
    + "\"auth\":[{\"kind\":\"token\",\"label\":\"Your Withings token\"}],"
    + "\"fetch\":[{\"id\":\"weights\",\"url\":\"https://wbsapi.withings.net/measure\","
    + "\"query\":{\"action\":\"getmeas\",\"meastype\":\"1\"},\"items\":\"body.measuregrps\",\"key\":\"{grpid}\",\"every\":\"6h\",\"backfillDays\":90}],"
    + "\"episodes\":[{\"from\":\"weights\",\"name\":\"Weigh-in · {date}\",\"when\":\"{date}\","
    + "\"body\":\"Weight {kg|round1} kg.\"}],"
    + "\"facts\":[{\"from\":\"weights\",\"every\":\"week\",\"value\":\"kg\",\"name\":\"Weight · week of {week.start}\","
    + "\"body\":\"Weight averaged {mean|round1} kg over the week of {week.start}; {trend} than the week before.\"}],"
    + "\"memory\":{\"group\":\"cx_my_withings\",\"kind\":\"weight\"}}";

  /** The proposal's definition, as the assistant would draft it for Open-Meteo (keyless). */
  static final String WEATHER_DEFINITION = "{\"id\":\"my-weather\",\"version\":1,\"title\":\"Weather\","
    + "\"blurb\":\"Daily weather where you live, and how the week compares.\",\"domains\":[\"api.open-meteo.com\"],"
    + "\"auth\":[{\"kind\":\"none\",\"label\":\"No sign-in needed\"}],"
    + "\"fetch\":[{\"id\":\"daily\",\"url\":\"https://api.open-meteo.com/v1/forecast\","
    + "\"query\":{\"latitude\":\"52.52\",\"longitude\":\"13.41\",\"daily\":\"temperature_2m_max,temperature_2m_min,precipitation_sum,wind_speed_10m_max\",\"past_days\":\"7\"},"
    + "\"items\":\"daily\",\"key\":\"{time}\",\"every\":\"6h\",\"backfillDays\":30}],"
    + "\"episodes\":[{\"from\":\"daily\",\"name\":\"Weather · {time}\",\"when\":\"{time}\","
    + "\"body\":\"High {temperature_2m_max|round1} °C, low {temperature_2m_min|round1} °C; rain {precipitation_sum|round1} mm; wind up to {wind_speed_10m_max|round} km/h.\"}],"
    + "\"facts\":[{\"from\":\"daily\",\"every\":\"week\",\"value\":\"temperature_2m_max\",\"name\":\"Weather · highs · week of {week.start}\","
    + "\"body\":\"Highs averaged {mean|round1} °C over the week of {week.start}; {trend} than the week before.\"}],"
    + "\"memory\":{\"group\":\"cx_my_weather\",\"kind\":\"weather\"}}";

  static String digest (String definition) {
    try {
      byte[] h = java.security.MessageDigest.getInstance("SHA-256").digest(definition.getBytes(StandardCharsets.UTF_8));
      StringBuilder b = new StringBuilder();
      for (byte x : h) b.append(String.format(Locale.ROOT, "%02x", x));
      return b.toString();
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private void seedProposals () throws JSONException {
    if (!proposals.isEmpty() || proposalsSeeded) return;
    proposalsSeeded = true;
    proposals.put("air-quality", new JSONObject().put("id", "air-quality").put("title", "Air quality").put("state", "new").put("at", now() / 1000 - 25 * 60)
      .put("digest", digest(AIR_QUALITY_DEFINITION)).put("summary", airQualitySummary()).put("definition", new JSONObject(AIR_QUALITY_DEFINITION)).put("transform", ""));
    // One that needs a token: the sheet's secure field (approving it takes the token along; the demo keeps none).
    proposals.put("withings", new JSONObject().put("id", "withings").put("title", "Withings").put("state", "new").put("at", now() / 1000 - 3 * 3600)
      .put("digest", digest(WITHINGS_DEFINITION)).put("summary", withingsSummary()).put("definition", new JSONObject(WITHINGS_DEFINITION)).put("transform", ""));
    // An add-on the assistant wrote in chat, its tests passed: the add-on approval sheet.
    proposals.put(GARMIN_WEEK, garminWeek());
  }

  private boolean proposalsSeeded;

  /** POST …/more/:id/oauth: the page to open; the demo's "callback" connects it 3 s later. */
  private SecretsClient.Reply oauth (String id) throws JSONException {
    if (!OURA.equals(id)) return error(404, "unknown", "This connector has no browser sign-in");
    ouraSignInUntil = now() + 3000;
    return SecretsClient.Reply.json(200, new JSONObject().put("url", OURA_AUTHORIZE).toString());
  }

  /** POST …/more/:id/token {token}: only a connector whose auth has a token takes one. */
  private SecretsClient.Reply token (String id, JSONObject b) throws JSONException {
    seedMore();
    if (!OURA.equals(id)) return error(404, "unknown", "This connector takes no token");
    return ouraToken(b.optString("token", ""));
  }

  /** A personal token, checked as the gateway does (the field's pattern, then the provider). No token is kept. */
  private SecretsClient.Reply ouraToken (String given) throws JSONException {
    String token = given == null ? "" : given.trim();
    if (!token.matches("^[A-Za-z0-9_-]{20,200}$")) return error(400, "bad_value", "Personal access token: 20 or more letters, digits, - and _");
    if (token.contains("BAD")) return SecretsClient.Reply.json(200, oura().put("state", "failed").put("detail", "Oura refused the token (401): create a new one and paste it again").toString());
    ouraState = "connected";
    ouraSignInUntil = 0;
    ouraRun = now() / 1000;
    return moreAnswer(OURA);
  }

  /** PUT …/more/:id {on:false}: off, unsigned (it only takes power away); on again is the signed connector.on. */
  private SecretsClient.Reply turn (String id, JSONObject b) throws JSONException {
    SecretsClient.Reply copy = DemoCopies.INSTANCE.unsignedOff(id);
    if (copy != null) return copy;
    boolean addon = SLACK_BACKUP.equals(id) && slackBackupOn != null || BANK_MAIL.equals(id) && bankMailOn != null;
    if (!addon && (!WEATHER.equals(id) || weatherOn == null)) return error(404, "unknown", "No such connector of yours");
    if (!b.has("on")) return error(400, "bad_request", "on: false turns it off");
    if (b.optBoolean("on")) return error(400, "signed_required", "Turning it on again is a signed change (connector.on)");
    if (SLACK_BACKUP.equals(id)) slackBackupOn = false;
    else if (BANK_MAIL.equals(id)) bankMailOn = false;
    else weatherOn = false;
    return moreAnswer(id);
  }

  /**
   * The signed changes (DemoSecrets applies them after checking the signature): the message he reads, or an
   * IllegalArgumentException with the server's sentence when refused.
   */
  public synchronized String signed (String op, JSONObject a) {
    return signed(op, a, null);
  }

  /** A change the proposal read has outdated: the server's 409 stale (nothing is activated). */
  public static final class Stale extends IllegalArgumentException {
    Stale (String message) {
      super(message);
    }
  }

  /** As [signed(String, JSONObject)], with the token that came beside the signed payload (connector.approve), or null. */
  public synchronized String signed (String op, JSONObject a, String secret) {
    try {
      seed();
      seedMore();
      seedProposals();
      switch (op) {
        case "connector.approve": {
          JSONObject p = proposals.get(a.optString("id"));
          if (p == null) throw new IllegalArgumentException("Nothing like that is waiting: it was approved, rejected or has expired.");
          if (!p.optString("digest").equals(a.optString("digest"))) throw new Stale("Not approved: the proposal changed since you read it. Open it again.");
          JSONObject sheet = p.optJSONObject("addon");
          JSONObject proof = sheet == null ? null : sheet.optJSONObject("proof");
          if (proof != null && !"passed".equals(proof.optString("state"))) throw new IllegalArgumentException("Not yet: Suslik is still checking it, or its tests failed.");
          boolean needsToken = false;
          JSONArray needs = p.getJSONObject("summary").optJSONArray("needs");
          for (int i = 0; needs != null && i < needs.length(); i++) needsToken |= "token".equals(needs.getJSONObject(i).optString("kind"));
          if (needsToken && (secret == null || secret.trim().isEmpty())) throw new IllegalArgumentException(p.getString("title") + " needs its token: paste it on the approval sheet.");
          // The demo installs nothing more of his own (Weather is the one invented connector of his); the token is not kept.
          proposals.remove(p.getString("id"));
          JSONObject def = p.optJSONObject("definition");
          if (sheet != null && BackupCopies.RECIPE.equals(sheet.optString("recipe")) && def != null) {
            String kind = def.getJSONObject("addon").getJSONObject("with").optString("kind");
            String place = "dropbox".equals(kind) ? "Dropbox" : "Google Drive";
            DemoCopies.INSTANCE.add(def.optString("id"), kind, place);
            return p.getString("title") + " is approved. Finish setting it up: sign in to " + place + ".";
          }
          if (sheet != null) return p.getString("title") + " is on. It runs " + sheet.optString("when") + ".";
          return p.getString("title") + " is on. Its first run starts now; nothing goes into memory until you turn that on.";
        }
        case "connector.on":
          if (SLACK_BACKUP.equals(a.optString("id")) || BANK_MAIL.equals(a.optString("id"))) return addonOn(a);
          if (!WEATHER.equals(a.optString("id")) || weatherOn == null) throw new IllegalArgumentException("No such connector of yours.");
          if (!digest(WEATHER_DEFINITION).equals(a.optString("digest"))) throw new IllegalArgumentException("Not turned on: what is installed changed since you read it.");
          weatherOn = true;
          return "Weather is on again.";
        case "addon.rollback": {
          if (!SLACK_BACKUP.equals(a.optString("id")) || slackBackupOn == null) throw new IllegalArgumentException("No such add-on of yours.");
          if (slackBackupRolledBack) throw new IllegalArgumentException("There is no earlier version to go back to.");
          if (!PREVIOUS_DIGEST.equals(a.optString("digest"))) throw new Stale("Not rolled back: it changed since you read it. Open it again.");
          slackBackupRolledBack = true;
          return "Slack text backup is back to the version before its last change. The notes it wrote stay.";
        }
        case "backup.copy.on":
          return DemoCopies.INSTANCE.on(a);
        case "backup.copy.pause":
          return DemoCopies.INSTANCE.pause(a);
        case "connector.delete":
          if (DemoCopies.INSTANCE.has(a.optString("id"))) return DemoCopies.INSTANCE.remove(a.optString("id"));
          if (SLACK_BACKUP.equals(a.optString("id")) && slackBackupOn != null) {
            slackBackupOn = null;
            return "Slack text backup is removed. The notes it wrote stay in your vault.";
          }
          if (BANK_MAIL.equals(a.optString("id")) && bankMailOn != null) {
            bankMailOn = null;
            return "Bank mail is removed. The notes it wrote stay in your vault.";
          }
          if (!WEATHER.equals(a.optString("id")) || weatherOn == null) throw new IllegalArgumentException("No such connector of yours.");
          weatherOn = null;
          weatherRun = 0;
          INSTALLED.remove(WEATHER);
          return "forget".equals(a.optString("data")) ? "Weather is deleted, and what it put into memory is being removed." : "Weather is deleted; what it put into memory stays.";
        default:
          throw new IllegalArgumentException("unknown change");
      }
    } catch (JSONException e) {
      throw new IllegalArgumentException("bad request");
    }
  }

  /** connector.on for an add-on: on again, while the digest is the one installed. */
  private String addonOn (JSONObject a) throws JSONException {
    boolean slack = SLACK_BACKUP.equals(a.optString("id"));
    if ((slack ? slackBackupOn : bankMailOn) == null) throw new IllegalArgumentException("No such add-on of yours.");
    if (!digest(slack ? SLACK_BACKUP_CODE : BANK_MAIL_CODE).equals(a.optString("digest"))) throw new Stale("Not resumed: it changed since you read it.");
    if (slack) slackBackupOn = true;
    else bankMailOn = true;
    return (slack ? "Slack text backup" : "Bank mail") + " is on again.";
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

  static JSONObject qrJson () throws JSONException {
    JSONArray rows = new JSONArray();
    for (String r : qrRows()) rows.put(r);
    return new JSONObject().put("size", 25).put("rows", rows);
  }
}
