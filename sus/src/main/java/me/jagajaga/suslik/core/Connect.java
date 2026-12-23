/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Settings ▸ Connections (suslik docs/API.md "Connections"): the gateway's /api/v1/connect answers read into plain
 * objects, what each row shows, the checks of what he types (a nickname, numbers, the BotFather token), the QR code's
 * modules as pixels, and the Google sign-in's loopback redirect. No Android here: the app draws and sends, this decides.
 * Nothing here logs; a token, a password or a Google code passes through and is never kept.
 */
public final class Connect {
  private Connect () { }

  public static final String BASE = "/api/v1/connect";
  /** The six connections, in the contract's order. */
  public static final List<String> IDS = Collections.unmodifiableList(java.util.Arrays.asList("google", "whatsapp", "telegram", "bot", "meetings", "tailnet"));

  // ---------------------------------------------------------------- the answers

  /** One sign-in (Login): its state, the server's sentence, and what that state carries. */
  public static final class Login {
    public final String id, state, message, url, hint;
    /** state qr, telegram: Telegram's login link (tg://login?token=…), "" when none or malformed. A secret: never logged. */
    public final String link;
    public final long at, expires;
    /** state qr: the modules, row by row ("1" dark); null otherwise or when malformed. */
    public final boolean[][] qr;
    /** whatsapp: the last four digits of the phone that signs in, when it is not the first one; "" otherwise. */
    public String phone = "";

    Login (String id, String state, String message, long at, String url, boolean[][] qr, long expires, String hint, String link) {
      this.link = link;
      this.id = id;
      this.state = state;
      this.message = message;
      this.at = at;
      this.url = url;
      this.qr = qr;
      this.expires = expires;
      this.hint = hint;
    }

    /** done, failed and cancelled: nothing more comes. */
    public boolean isFinal () {
      return Connect.isFinal(state);
    }

    /** Running: worth polling every 1–2 s. */
    public boolean isRunning () {
      return !isFinal();
    }
  }

  public static boolean isFinal (String loginState) {
    return "done".equals(loginState) || "failed".equals(loginState) || "cancelled".equals(loginState);
  }

  /**
   * A source's history import: off (nothing is imported until he turns it on, by connecting it), connecting (the
   * sign-in runs), importing (the first import, started at once), done (new messages follow daily), failed.
   */
  public static final class History {
    public final String state, message;
    public final long at;

    History (String state, String message, long at) {
      this.state = state;
      this.message = message;
      this.at = at;
    }

    /** He opted in: anything but off. */
    public boolean isOn () {
      return !"off".equals(state);
    }
  }

  private static final java.util.Set<String> HISTORY_STATES = new java.util.HashSet<>(java.util.Arrays.asList("off", "connecting", "importing", "done", "failed"));

  /** A history answer; null when there is none or its state is not one of the contract's. */
  public static History history (JSONObject j) {
    if (j == null) return null;
    String state = str(j, "state");
    if (!HISTORY_STATES.contains(state)) return null;
    return new History(state, str(j, "message"), j.optLong("at", 0));
  }

  /** An account linked to a connection: Google's labelled accounts, WhatsApp's backup account, Telegram's "@name". */
  public static final class Account {
    public final String label, email;

    Account (String label, String email) {
      this.label = label;
      this.email = email;
    }
  }

  public static final class Connection {
    public final String id, title, blurb, kind, state, detail;
    public final List<String> needs;
    /** telegram, whatsapp: the history import (off until he opts in by connecting); null for the others. */
    public final History history;
    /** What to call each missing key ("WhatsApp backup key"), by key; "" when the server did not say (older servers). */
    public final java.util.Map<String, String> needLabels;
    /** The server module behind it (null: none). */
    public final String module;
    public final boolean moduleOn;
    public final List<Account> accounts;
    public final Login login;
    /** whatsapp: each phone, the first (main) one first; null from an older server, which does not send them. */
    public List<Phone> phones;

    Connection (String id, String title, String blurb, String kind, String state, String detail, List<String> needs,
                java.util.Map<String, String> needLabels, String module, boolean moduleOn, List<Account> accounts, Login login, History history) {
      this.history = history;
      this.needLabels = needLabels;
      this.id = id;
      this.title = title;
      this.blurb = blurb;
      this.kind = kind;
      this.state = state;
      this.detail = detail;
      this.needs = needs;
      this.module = module;
      this.moduleOn = moduleOn;
      this.accounts = accounts;
      this.login = login;
    }

    public boolean hasModule () {
      return module != null;
    }

    public boolean isToggle () {
      return "toggle".equals(kind);
    }

    /** A sign-in that is running now (not final). */
    public Login runningLogin () {
      return login != null && login.isRunning() ? login : null;
    }
  }

  /** The whole page: every connection, and the switch running now (one at a time; null when none). */
  public static final class Overview {
    public final List<Connection> connections;
    public final String busyId, busyMessage;
    /** More connectors (Slack, Garmin, …) and his own MCP servers; null from a server that has none (an older one). */
    public final More more;
    /** When this answer came, in ms, if it is the one kept on the phone (not confirmed by the server yet); 0: just now. */
    public final long cachedAt;
    /**
     * The one extension standard's fields (Extensions), in the server's order; each null from an older server, which
     * sends none of them (then the old [connections] and [more] are what there is).
     */
    public final List<Extensions.Extension> extensions;
    public final List<Extensions.Account> accounts;
    public final List<Extensions.Destination> destinations;
    /** null from an older server, or when it sent no backup summary. */
    public final Extensions.BackupSummary backup;

    Overview (List<Connection> connections, String busyId, String busyMessage, More more, long cachedAt, Extensions ext) {
      this.connections = connections;
      this.busyId = busyId;
      this.busyMessage = busyMessage;
      this.more = more;
      this.cachedAt = cachedAt;
      this.extensions = ext == null ? null : ext.extensions;
      this.accounts = ext == null ? null : ext.accounts;
      this.destinations = ext == null ? null : ext.destinations;
      this.backup = ext == null ? null : ext.backup;
    }

    /** The extension [id]; null when there is none (or the server is an older one). */
    public Extensions.Extension extension (String id) {
      if (extensions != null) for (Extensions.Extension e : extensions) if (e.id.equals(id)) return e;
      return null;
    }

    /** Read from the phone's copy, not from the server just now: its states may be old. */
    public boolean isCached () {
      return cachedAt > 0;
    }

    public Connection get (String id) {
      for (Connection c : connections) if (c.id.equals(id)) return c;
      return null;
    }

    /**
     * A source's connection ("google", "meetings", "more:garmin") is known here and not connected: its source gets nothing
     * new. False when it is connected, on its way, or not on this page.
     */
    public boolean isOff (String id) {
      String x = moreId(id);
      if (x == null) {
        Connection c = get(id);
        return c != null && c.runningLogin() == null && !"switching".equals(c.state) && tone(c) != Tone.CONNECTED;
      }
      Extensions.Extension e = extension(x);
      if (e != null) {
        switch (e.state) {
          case OFF: case NEEDS_KEYS: case NEEDS_SIGNIN: case FAILED: case UNAVAILABLE: return true;
          default: return false;
        }
      }
      Connector c = more == null ? null : more.get(x);
      return c != null && !"waiting".equals(c.state) && tone(c) != Tone.CONNECTED;
    }

    public boolean isBusy () {
      return busyId != null;
    }

    /** Something is moving (a switch, a sign-in): poll every 1–2 s rather than now and then. */
    public boolean isMoving () {
      if (isBusy()) return true;
      for (Connection c : connections) if ("switching".equals(c.state) || c.runningLogin() != null) return true;
      if (extensions != null) for (Extensions.Extension e : extensions) if (e.state == Extensions.State.CONNECTING || e.login != null) return true;
      return false;
    }
  }

  // ---------------------------------------------------------------- WhatsApp's phones

  /** POST: one WhatsApp phone's own Google account and Business switch; answers { phones }. */
  public static final String WHATSAPP_PHONE = BASE + "/whatsapp/phone";
  private static final Pattern PHONE_NUMBER = Pattern.compile("^[0-9]{7,15}$");
  private static final Pattern PHONE_KEY = Pattern.compile("^WHATSAPP_DECRYPTION_KEY(_[0-9]{7,15})?$");

  /**
   * One WhatsApp phone (docs/API.md "WhatsApp phones"): the Google account it backs up to and whether that is signed in,
   * whether it is a WhatsApp Business number, and its backup key's name in Settings ▸ Secrets. The number is only for
   * requests: the pages show its last four digits.
   */
  public static final class Phone {
    public final String number, last4, email, key;
    /** first: the main phone (the shared key and account); ownEmail: an account of its own, not the first phone's. */
    public final boolean first, ownEmail, signedIn, business, keySet, ownKey;

    Phone (String number, String email, String key, boolean first, boolean ownEmail, boolean signedIn, boolean business, boolean keySet, boolean ownKey) {
      this.number = number;
      this.last4 = number.substring(number.length() - 4);
      this.email = email;
      this.key = key;
      this.first = first;
      this.ownEmail = ownEmail;
      this.signedIn = signedIn;
      this.business = business;
      this.keySet = keySet;
      this.ownKey = ownKey;
    }

    /** "Phone ending in 0042". */
    public String title () {
      return "Phone ending in " + last4;
    }
  }

  /** The phones of an answer, malformed ones left out; null when there is no list (an older server). */
  public static List<Phone> phones (JSONArray a) {
    if (a == null) return null;
    List<Phone> out = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) {
      JSONObject p = a.optJSONObject(i);
      String number = str(p, "number");
      if (p == null || !PHONE_NUMBER.matcher(number).matches()) continue;
      String key = str(p, "key");
      out.add(new Phone(number, str(p, "email").trim(), PHONE_KEY.matcher(key).matches() ? key : "", p.optBoolean("first", false),
        p.optBoolean("ownEmail", false), p.optBoolean("signedIn", false), p.optBoolean("business", false),
        p.optBoolean("keySet", false), p.optBoolean("ownKey", false)));
    }
    return out;
  }

  /** The phone whose number ends in [last4] (or is [last4]); null when none. */
  public static Phone phone (List<Phone> phones, String last4) {
    if (phones != null && last4 != null) for (Phone p : phones) if (p.number.equals(last4) || p.last4.equals(last4)) return p;
    return null;
  }

  /** POST …/whatsapp/phone: its own account ([email]: "" = the first phone's; null: unchanged), Business ([business]: null: unchanged). */
  public static JSONObject phoneBody (String number, String email, Boolean business) throws org.json.JSONException {
    JSONObject b = new JSONObject().put("number", number);
    if (email != null) b.put("email", email.trim());
    if (business != null) b.put("business", business.booleanValue());
    return b;
  }

  /** POST …/whatsapp/login for one phone (not the first): signs in to its account ([email]: saved as its own first; null: the one it has). */
  public static JSONObject phoneLoginBody (String number, String email) throws org.json.JSONException {
    JSONObject b = new JSONObject().put("number", number);
    if (email != null && !email.trim().isEmpty()) b.put("email", email.trim());
    return b;
  }

  private static String str (JSONObject j, String key) {
    if (j == null || j.isNull(key)) return "";
    return j.optString(key, "");
  }

  private static List<String> strings (JSONArray a) {
    List<String> out = new ArrayList<>();
    if (a == null) return out;
    for (int i = 0; i < a.length(); i++) {
      String s = a.optString(i, "");
      if (!s.isEmpty()) out.add(s);
    }
    return out;
  }

  /** A Login answer; null when it is not one (no state). */
  public static Login login (JSONObject j) {
    if (j == null) return null;
    String state = str(j, "state");
    if (state.isEmpty()) return null;
    JSONObject q = j.optJSONObject("qr");
    boolean[][] qr = q == null ? null : qr(q.optInt("size", 0), q.optJSONArray("rows"));
    String link = str(j, "link");
    Login l = new Login(str(j, "id"), state, str(j, "message"), j.optLong("at", 0), str(j, "url"), qr, j.optLong("expires", 0), str(j, "hint"),
      telegramLoginLink(link) ? link : "");
    if (str(j, "phone").matches("^[0-9]{4}$")) l.phone = str(j, "phone");
    return l;
  }

  /** A Connection answer (also what PUT …/module returns); null without an id. */
  public static Connection connection (JSONObject j) {
    if (j == null) return null;
    String id = str(j, "id");
    if (id.isEmpty()) return null;
    JSONObject m = j.optJSONObject("module");
    List<Account> accounts = new ArrayList<>();
    JSONArray a = j.optJSONArray("accounts");
    if (a != null) for (int i = 0; i < a.length(); i++) {
      JSONObject o = a.optJSONObject(i);
      if (o != null) accounts.add(new Account(str(o, "label"), str(o, "email")));
    }
    Connection c = new Connection(id, str(j, "title"), str(j, "blurb"), str(j, "kind"), str(j, "state"), str(j, "detail"),
      strings(j.optJSONArray("needs")), needLabels(j.optJSONArray("needsKeys")), m == null ? null : str(m, "name"), m != null && m.optBoolean("on", false), accounts,
      login(j.optJSONObject("login")), history(j.optJSONObject("history")));
    if ("whatsapp".equals(id)) c.phones = phones(j.optJSONArray("phones"));
    return c;
  }

  private static java.util.Map<String, String> needLabels (JSONArray a) {
    java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
    if (a != null) for (int i = 0; i < a.length(); i++) {
      JSONObject o = a.optJSONObject(i);
      if (o != null && !str(o, "key").isEmpty()) out.put(str(o, "key"), str(o, "label"));
    }
    return out;
  }

  /**
   * What to call a key a connection still needs: the connection's own label for it, else the Secrets catalog's
   * ([secrets]: its overview, may be null), else the name in words. Never the variable name: that is only for the link.
   */
  public static String needLabel (Connection c, String key, JSONObject secrets) {
    String l = c == null ? null : c.needLabels.get(key);
    if (l != null && !l.trim().isEmpty()) return l.trim();
    return Secrets.labelOf(secrets, key);
  }

  /** GET /api/v1/connect: the connections in the contract's order (unknown ids after them); null when it is not one. */
  public static Overview overview (JSONObject j) {
    return overview(j, 0);
  }

  /** The answer kept on the phone ([cache]), from [at] ms; null when there is none or it is not one. */
  public static Overview cached (String cache, long at) {
    if (cache == null || cache.isEmpty()) return null;
    try {
      return overview(new JSONObject(cache), Math.max(1, at));
    } catch (Exception e) { // org.json's JSONException is checked on Android
      return null;
    }
  }

  /**
   * The phone's copy's key in the screens' cache (files/sus-cache, SusCache): its own, not the request path, under
   * which older versions saved the raw answer (dropped once by SusConnect).
   */
  public static final String PHONE_COPY = "connect-overview";

  /**
   * What of an answer is kept on the phone (the pages draw it at once next time, also offline): everything but the
   * sign-ins, which are secrets and stale a minute later anyway: connections[].login (Telegram's login link and QR
   * code), busy, every extensions[].signin.login (an OAuth url with its state, QR rows, a device-link token); and his
   * own servers by host only (more.custom[].url can carry a key in its path). Structural: fields this version does
   * not read are scrubbed too.
   */
  public static String cacheable (JSONObject answer) {
    // TODO(extensions): a server that sends only extensions[] (once the old connections/more aliases are gone) is not
    // kept here; keep its answer too when that server exists.
    if (answer == null || answer.optJSONArray("connections") == null) return null;
    try {
      JSONObject copy = new JSONObject(answer.toString());
      JSONArray a = copy.getJSONArray("connections");
      for (int i = 0; i < a.length(); i++) {
        JSONObject c = a.optJSONObject(i);
        if (c != null) c.put("login", JSONObject.NULL);
      }
      // an extension's sign-in too: its address carries the sign-in's state, its link a device link (secrets); kept as
      // null, the shape's "no sign-in running"
      JSONArray x = copy.optJSONArray("extensions");
      if (x != null) for (int i = 0; i < x.length(); i++) {
        JSONObject s = x.optJSONObject(i) == null ? null : x.optJSONObject(i).optJSONObject("signin");
        if (s != null) s.put("login", JSONObject.NULL);
      }
      // AI account links contain a one-time owner ticket in both catalogue shapes.
      scrubAccountLinks(x);
      copy.put("busy", JSONObject.NULL);
      JSONObject more = copy.optJSONObject("more");
      if (more != null) scrubAccountLinks(more.optJSONArray("connectors"));
      JSONArray custom = more == null ? null : more.optJSONArray("custom");
      if (custom != null) for (int i = 0; i < custom.length(); i++) {
        JSONObject c = custom.optJSONObject(i);
        if (c == null) continue;
        if (str(c, "host").isEmpty()) c.put("host", hostOf(str(c, "url")));
        c.remove("url");
      }
      return copy.toString();
    } catch (Exception e) { // org.json's JSONException is checked on Android
      return null;
    }
  }

  private static void scrubAccountLinks (JSONArray entries) {
    if (entries == null) return;
    for (int i = 0; i < entries.length(); i++) {
      JSONObject row = entries.optJSONObject(i);
      if (row != null && AiAccount.ID.equals(row.optString("id"))) row.remove("link");
    }
  }

  static Overview overview (JSONObject j, long cachedAt) {
    if (j == null) return null;
    JSONArray a = j.optJSONArray("connections");
    // TODO(extensions): an answer with extensions[] and no connections (a server past the aliases, spec section 6)
    // reads as no answer here; read it as an extensions-only Overview when such a server exists.
    if (a == null) return null;
    List<Connection> list = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) {
      Connection c = connection(a.optJSONObject(i));
      if (c != null) list.add(c);
    }
    list.sort((x, y) -> Integer.compare(order(x.id), order(y.id)));
    JSONObject b = j.optJSONObject("busy");
    return new Overview(list, b == null ? null : str(b, "id"), b == null ? null : str(b, "message"), more(j.optJSONObject("more")), cachedAt,
      Extensions.parse(j));
  }

  private static int order (String id) {
    int i = IDS.indexOf(id);
    return i < 0 ? IDS.size() : i;
  }

  // ---------------------------------------------------------------- more connectors (docs/API.md "More connectors")

  /** The built-in connections the setup step offers, in its order (the rest are in the catalog). */
  public static final List<String> SETUP_IDS = Collections.unmodifiableList(java.util.Arrays.asList("google", "telegram", "whatsapp"));

  /** The built-in connections the catalog lists first: every one the setup step does not offer, in the contract's order. */
  public static List<Connection> catalogBuiltIns (Overview o) {
    List<Connection> out = new ArrayList<>();
    if (o != null) for (Connection c : o.connections) if (!SETUP_IDS.contains(c.id)) out.add(c);
    return out;
  }

  /** What one input of a connector's form asks for. [pattern] "" takes anything but nothing. */
  public static final class Field {
    public final String name, label, placeholder, pattern, hint;
    public final boolean secret;

    Field (String name, String label, boolean secret, String placeholder, String pattern, String hint) {
      this.name = name;
      this.label = label;
      this.secret = secret;
      this.placeholder = placeholder;
      this.pattern = pattern;
      this.hint = hint;
    }

    /** What he typed is worth sending: something, and what the pattern asks (a pattern the phone cannot read is the server's to check). */
    public boolean accepts (String typed) {
      if (typed == null || typed.trim().isEmpty()) return false;
      if (pattern.isEmpty()) return true;
      try {
        return Pattern.compile(pattern).matcher(typed.trim()).find();
      } catch (RuntimeException e) {
        return true;
      }
    }
  }

  /** An account of a connector: a Slack workspace (label "work", name "Acme (ann)"), a Garmin account. */
  public static final class MoreAccount {
    public final String label, name;

    MoreAccount (String label, String name) {
      this.label = label;
      this.name = name;
    }
  }

  /** The page a connector's values come from ("Create the Slack app"); https only. */
  public static final class Link {
    public final String title, url;

    Link (String title, String url) {
      this.title = title;
      this.url = url;
    }
  }

  /**
   * One way to sign in to a connector (docs/API.md "Connector framework"), in the order the sheet shows them: `oauth2`
   * (a button that opens the browser; the server's callback finishes it), `token` (a pasted secret: [field]), `form`
   * (the connector's [Connector#fields], e.g. Garmin's email and password), `none` (keyless). An unknown kind is drawn
   * as nothing: the sheet dispatches on the kind the server sends, never on words.
   */
  public static final class Auth {
    public static final String OAUTH = "oauth2", TOKEN = "token", FORM = "form", NONE = "none";
    public final String kind, label;
    /** kind token: the field it asks for (always secret); null otherwise. */
    public final Field field;
    public final List<String> steps;

    Auth (String kind, String label, Field field, List<String> steps) {
      this.kind = kind;
      this.label = label;
      this.field = field;
      this.steps = steps;
    }

    /** A kind this app can draw. */
    public boolean isKnown () {
      return OAUTH.equals(kind) || TOKEN.equals(kind) || FORM.equals(kind) || NONE.equals(kind);
    }
  }

  /** A connector's memory opt-in (default off): whether it feeds memory, what is in it, and what is fetched and ready. */
  public static final class MemoryState {
    public final boolean on;
    /** Episodes in memory from it; days (records) fetched and ready to import. -1 when the server did not say. */
    public final long episodes, ready;

    MemoryState (boolean on, long episodes, long ready) {
      this.on = on;
      this.episodes = episodes;
      this.ready = ready;
    }
  }

  /** A connector's last run: when (unix seconds), whether it worked, the server's sentence ("3 requests to api.ouraring.com"). */
  public static final class Run {
    public final long at;
    public final boolean ok;
    public final String message;
    /** How it ended: done, partial, skipped or failed (from ok alone on an older server). */
    public final RunEnd end;

    Run (long at, boolean ok, String message, RunEnd end) {
      this.at = at;
      this.ok = ok;
      this.message = message;
      this.end = end;
    }

    /**
     * The "Last run" line: "Done 18:26 · 12 items", "Skipped 18:26: why". An older server's done run keeps its
     * sentence ("18:26 · 3 requests to api.ouraring.com"), as before.
     */
    public String line (String at) {
      boolean said = end.state == RunEnd.State.DONE ? end.what().isEmpty() : end.state == RunEnd.State.FAILED && end.reason.isEmpty();
      if (!said) return end.line(at);
      String m = at == null ? "" : at;
      return message.isEmpty() ? m : m.isEmpty() ? message : m + " · " + message;
    }
  }

  /** Something a connector needs to run: its kind ("token": a secret field on the approval sheet) and the server's words. */
  public static final class Need {
    public final String kind, label;

    Need (String kind, String label) {
      this.kind = kind;
      this.label = label;
    }

    public boolean isToken () {
      return Auth.TOKEN.equals(kind);
    }
  }

  /**
   * The plain-language summary the server builds from a definition (never text the assistant wrote): what it fetches,
   * from which domains, how often, what it stores, what it needs, and its script's size. Any part may be empty.
   */
  public static final class Summary {
    public final List<String> fetches, domains, stores;
    public final String every;
    public final List<Need> needs;
    /** The transform script's lines; -1: no script. */
    public final int scriptLines;

    Summary (List<String> fetches, List<String> domains, String every, List<String> stores, List<Need> needs, int scriptLines) {
      this.fetches = fetches;
      this.domains = domains;
      this.every = every;
      this.stores = stores;
      this.needs = needs;
      this.scriptLines = scriptLines;
    }

    public boolean isEmpty () {
      return fetches.isEmpty() && domains.isEmpty() && every.isEmpty() && stores.isEmpty() && needs.isEmpty() && scriptLines < 0;
    }

    /** The need of kind token (the approval sheet asks for it in a secure field); null when it needs none. */
    public Need token () {
      for (Need n : needs) if (n.isToken()) return n;
      return null;
    }
  }

  /** A connector beyond the built-in connections. Unknown ids are drawn the same way: everything comes from the server. */
  public static final class Connector {
    public static final String CATALOG = "catalog", CUSTOM = "custom";
    public final String id, title, blurb, reads, kind, state, detail;
    public final List<MoreAccount> accounts;
    public final boolean multiple;
    public final List<Field> fields;
    public final List<String> steps;
    public final Link link;
    /** kind keys: the keys still missing, key → what to call it; empty when connected. */
    public final java.util.Map<String, String> needsKeys;
    /** "catalog" or "custom" ("" from an older server: a catalog entry). */
    public final String source;
    /** The ways to sign in, in order; empty from an older server (its [fields] are the form). */
    public final List<Auth> auth;
    /** Turned on (false: he turned it off; it keeps its sign-in). An older server sends nothing: on. */
    public final boolean on;
    /** Its memory opt-in; null when the server says nothing (an older one, or a connector without memory). */
    public final MemoryState memory;
    public final Run lastRun;
    /** Its sign-in expired or was refused: "Sign in again". */
    public final boolean needsSignin;
    public final Summary summary;
    /** His own connector: the digest of what is installed (connector.on signs it); "" when the server sends none. */
    public final String digest;
    /** A module he installed on his server that is on: Restart is offered (POST [restartPath]). An older server: false. */
    public final boolean restartable;
    /** One of his own modules: what it uses, what happened to it, and the fixes waiting for him; null when the server sends none. */
    public final Care care;
    /** One of his add-ons (his own, made from chat): what it reads and writes, when it runs; null for anything else and from an older server. */
    public final Addons.Addon addon;

    Connector (String id, String title, String blurb, String reads, String kind, String state, String detail, List<MoreAccount> accounts,
               boolean multiple, List<Field> fields, List<String> steps, Link link, java.util.Map<String, String> needsKeys,
               String source, List<Auth> auth, boolean on, MemoryState memory, Run lastRun, boolean needsSignin, Summary summary, String digest,
               boolean restartable, Care care, Addons.Addon addon) {
      this.care = care;
      this.addon = addon;
      this.id = id;
      this.title = title;
      this.blurb = blurb;
      this.reads = reads;
      this.kind = kind;
      this.state = state;
      this.detail = detail;
      this.accounts = accounts;
      this.multiple = multiple;
      this.fields = fields;
      this.steps = steps;
      this.link = link;
      this.needsKeys = needsKeys;
      this.source = source;
      this.auth = auth;
      this.on = on;
      this.memory = memory;
      this.lastRun = lastRun;
      this.needsSignin = needsSignin;
      this.summary = summary;
      this.digest = digest;
      this.restartable = restartable;
    }

    public boolean isKeys () {
      return "keys".equals(kind);
    }

    public boolean isConnected () {
      return "connected".equals(state);
    }

    /** One of his own (approved from a proposal), not the catalog's. */
    public boolean isCustom () {
      return CUSTOM.equals(source);
    }

    /** The server said where it stands (a bundled entry has not yet). */
    public boolean isKnown () {
      return !UNKNOWN.equals(state);
    }

    /** Its form is offered: not connected yet, or connected and another account may be added (Slack workspaces). */
    public boolean offersForm () {
      return !isKeys() && !"unavailable".equals(state) && !fields.isEmpty() && (!isConnected() || multiple || needsSignin);
    }

    /** The sign-in blocks are offered: it has ways in, and is not connected yet (or must sign in again). */
    public boolean offersSignIn () {
      return !auth.isEmpty() && !isKeys() && !"unavailable".equals(state) && isKnown() && (!isConnected() || needsSignin);
    }

    /** Its ways in this app can draw, in the server's order; an older server's form is its one way. */
    public List<Auth> ways () {
      List<Auth> out = new ArrayList<>();
      for (Auth a : auth) if (a.isKnown() && (!Auth.FORM.equals(a.kind) || !fields.isEmpty()) && (!Auth.TOKEN.equals(a.kind) || a.field != null)) out.add(a);
      return out;
    }

    /** Settings ▸ Connections lists it under Your connectors: in use, waiting on him, failed, turned off, or his own. */
    public boolean isInUse () {
      return isConnected() || "waiting".equals(state) || "failed".equals(state) || !accounts.isEmpty() || needsSignin || isCustom()
        || (memory != null && memory.on);
    }
  }

  /** A connector the assistant proposed, waiting for his signed approval: a new one, or an update of an installed one. */
  public static final class Proposal {
    public static final String NEW = "new", UPDATE = "update", ADDON = "addon";
    public final String id, title, state, digest;
    /** "addon": an add-on's proposal; "" for a connector's (and from an older server). */
    public final String kind;
    /** GET …/proposals/:id of an add-on: its approval sheet's part (what it reads and writes, what was checked, its code); else null. */
    public final Addons.Sheet addon;
    public final long at;
    /** GET …/proposals/:id only (the list has none): the server's summary, the raw definition (JSON text) and script. */
    public final Summary summary;
    public final String definition, transform;

    Proposal (String id, String title, String state, long at, String digest, Summary summary, String definition, String transform,
              String kind, Addons.Sheet addon) {
      this.kind = kind;
      this.addon = addon;
      this.id = id;
      this.title = title;
      this.state = state;
      this.at = at;
      this.digest = digest;
      this.summary = summary;
      this.definition = definition;
      this.transform = transform;
    }

    public boolean isUpdate () {
      return UPDATE.equals(state);
    }

    /** An add-on's proposal: the list says so (kind), or the sheet carries `addon`. */
    public boolean isAddon () {
      return ADDON.equals(kind) || addon != null;
    }
  }

  /** One of his own MCP servers. [header] is the header's name only: its value never comes back. */
  public static final class Custom {
    public final String id, name, url, host, header, state, detail;
    public final int tools;
    public final long at;

    Custom (String id, String name, String url, String host, String header, String state, String detail, int tools, long at) {
      this.id = id;
      this.name = name;
      this.url = url;
      this.host = host;
      this.header = header;
      this.state = state;
      this.detail = detail;
      this.tools = tools;
      this.at = at;
    }

    public boolean isConnected () {
      return "connected".equals(state);
    }
  }

  public static final class More {
    public final List<Connector> connectors;
    public final List<Custom> custom;
    public final boolean customAvailable;
    /** Why he cannot add his own server here (when not [customAvailable]): the server's sentence. */
    public final String customWhy;
    /** Connectors waiting for his approval; empty from a server without the connector framework. */
    public final List<Proposal> proposals;

    More (List<Connector> connectors, List<Custom> custom, boolean customAvailable, String customWhy, List<Proposal> proposals) {
      this.connectors = connectors;
      this.custom = custom;
      this.customAvailable = customAvailable;
      this.customWhy = customWhy;
      this.proposals = proposals;
    }

    /** The catalog's connectors (the Services section): every one that is not his own. */
    public List<Connector> catalog () {
      List<Connector> out = new ArrayList<>();
      for (Connector c : connectors) if (!c.isCustom()) out.add(c);
      return out;
    }

    /** His own connectors (approved proposals). */
    public List<Connector> own () {
      List<Connector> out = new ArrayList<>();
      for (Connector c : connectors) if (c.isCustom()) out.add(c);
      return out;
    }

    public Proposal proposal (String id) {
      for (Proposal p : proposals) if (p.id.equals(id)) return p;
      return null;
    }

    public Connector get (String id) {
      for (Connector c : connectors) if (c.id.equals(id)) return c;
      return null;
    }

    public Custom custom (String id) {
      for (Custom c : custom) if (c.id.equals(id)) return c;
      return null;
    }
  }

  private static final java.util.Set<String> CONNECTOR_STATES = new java.util.HashSet<>(java.util.Arrays.asList("off", "connected", "waiting", "failed", "unavailable"));
  /** A bundled catalog entry's state: the server has not said yet. */
  public static final String UNKNOWN = "unknown";

  /**
   * The old-shape catalog the app ships for the old path (resources connect/more-legacy.json; the one extension
   * standard's catalogue is connect/catalog.json, read by Extensions.bundled): the contract's connectors, what each adds, its steps
   * and fields, no states), so the very first "Add a service" draws at once, also offline. Every state is
   * [UNKNOWN] until the server answers; null if the file is missing or broken.
   */
  public static More bundledMore () {
    try (java.io.InputStream in = Connect.class.getResourceAsStream("/connect/more-legacy.json")) {
      if (in == null) return null;
      java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
      JSONObject j = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
      List<Connector> list = new ArrayList<>();
      JSONArray a = j.optJSONArray("connectors");
      if (a != null) for (int i = 0; i < a.length(); i++) {
        Connector c = connector(a.optJSONObject(i), true);
        if (c != null) list.add(c);
      }
      return new More(list, new ArrayList<>(), false, "", new ArrayList<>());
    } catch (Exception e) { // a broken file; org.json's JSONException is checked on Android
      return null;
    }
  }

  /** A Field; null without a name. */
  public static Field field (JSONObject j) {
    if (j == null || str(j, "name").isEmpty()) return null;
    String name = str(j, "name");
    return new Field(name, str(j, "label").isEmpty() ? name : str(j, "label"), j.optBoolean("secret", false), str(j, "placeholder"), str(j, "pattern"), str(j, "hint"));
  }

  private static List<Field> fields (JSONArray a) {
    List<Field> out = new ArrayList<>();
    if (a != null) for (int i = 0; i < a.length(); i++) {
      Field f = field(a.optJSONObject(i));
      if (f != null) out.add(f);
    }
    return out;
  }

  /** A Connector answer (also what POST / DELETE …/more/:id return); null without an id. An unknown state reads as off. */
  public static Connector connector (JSONObject j) {
    return connector(j, false);
  }

  private static Connector connector (JSONObject j, boolean bundled) {
    if (j == null || str(j, "id").isEmpty()) return null;
    List<MoreAccount> accounts = new ArrayList<>();
    JSONArray a = j.optJSONArray("accounts");
    if (a != null) for (int i = 0; i < a.length(); i++) {
      JSONObject o = a.optJSONObject(i);
      if (o != null) accounts.add(new MoreAccount(str(o, "label"), str(o, "name")));
    }
    JSONObject l = j.optJSONObject("link");
    Link link = l != null && Secrets.openable(str(l, "url")) ? new Link(str(l, "title"), str(l, "url")) : null;
    String state = bundled ? UNKNOWN : CONNECTOR_STATES.contains(str(j, "state")) ? str(j, "state") : "off";
    String kind = "keys".equals(str(j, "kind")) ? "keys" : "form";
    JSONObject m = j.optJSONObject("memory");
    MemoryState memory = m == null ? null : new MemoryState(m.optBoolean("on", false), m.optLong("episodes", -1), m.optLong("ready", -1));
    return new Connector(str(j, "id"), str(j, "title").isEmpty() ? str(j, "id") : str(j, "title"), str(j, "blurb"), str(j, "reads"), kind, state,
      str(j, "detail"), accounts, j.optBoolean("multiple", false), fields(j.optJSONArray("fields")), strings(j.optJSONArray("steps")), link,
      needLabels(j.optJSONArray("needsKeys")), Connector.CUSTOM.equals(str(j, "source")) ? Connector.CUSTOM : Connector.CATALOG,
      auths(j.optJSONArray("auth")), j.optBoolean("on", true), memory, run(j.opt("lastRun")), j.optBoolean("needsSignin", false), summary(j.optJSONObject("summary")),
      str(j, "digest"), j.optBoolean("restartable", false), care(j.opt("care")),
      Connector.CUSTOM.equals(str(j, "source")) ? Addons.addon(j.opt("addon")) : null);
  }

  private static List<Auth> auths (JSONArray a) {
    List<Auth> out = new ArrayList<>();
    if (a != null) for (int i = 0; i < a.length(); i++) {
      JSONObject o = a.optJSONObject(i);
      if (o == null || str(o, "kind").isEmpty()) continue;
      Field field = null;
      if (Auth.TOKEN.equals(str(o, "kind"))) {
        JSONObject f = o.optJSONObject("field");
        String label = f == null || str(f, "label").isEmpty() ? str(o, "label") : str(f, "label");
        field = new Field(f == null || str(f, "name").isEmpty() ? "token" : str(f, "name"), label, true,
          f == null ? "" : str(f, "placeholder"), f == null ? "" : str(f, "pattern"), f == null ? "" : str(f, "hint"));
      }
      out.add(new Auth(str(o, "kind"), str(o, "label"), field, strings(o.optJSONArray("steps"))));
    }
    return out;
  }

  /** A last run: {at, ok, message}, or a bare time (unix seconds); null without a time. */
  static Run run (Object o) {
    if (o instanceof Number) return ((Number) o).longValue() > 0 ? new Run(((Number) o).longValue(), true, "", RunEnd.of(null, true)) : null;
    if (!(o instanceof JSONObject)) return null;
    JSONObject j = (JSONObject) o;
    long at = j.optLong("at", 0);
    boolean ok = j.optBoolean("ok", true);
    return at > 0 ? new Run(at, ok, str(j, "message"), RunEnd.of(j, ok)) : null;
  }

  /** The server's summary of a definition; an empty one when absent. A need is {kind, label} or plain words (no kind). */
  public static Summary summary (JSONObject j) {
    List<Need> needs = new ArrayList<>();
    JSONArray n = j == null ? null : j.optJSONArray("needs");
    if (n != null) for (int i = 0; i < n.length(); i++) {
      JSONObject o = n.optJSONObject(i);
      if (o != null && !str(o, "label").isEmpty()) needs.add(new Need(str(o, "kind"), str(o, "label")));
      else if (o == null && !n.optString(i, "").isEmpty()) needs.add(new Need("", n.optString(i, "")));
    }
    JSONObject script = j == null ? null : j.optJSONObject("script");
    return new Summary(strings(j == null ? null : j.optJSONArray("fetches")), strings(j == null ? null : j.optJSONArray("domains")),
      str(j, "every"), strings(j == null ? null : j.optJSONArray("stores")), needs, script == null ? -1 : Math.max(0, script.optInt("lines", 0)));
  }

  /** A proposal: an entry of `more.proposals` or GET …/proposals/:id; null without an id. An unknown state reads as new. */
  public static Proposal proposal (JSONObject j) {
    if (j == null || str(j, "id").isEmpty()) return null;
    Object d = j.opt("definition");
    String definition = d instanceof JSONObject ? ((JSONObject) d).toString() : d instanceof String ? (String) d : "";
    return new Proposal(str(j, "id"), str(j, "title").isEmpty() ? str(j, "id") : str(j, "title"),
      Proposal.UPDATE.equals(str(j, "state")) ? Proposal.UPDATE : Proposal.NEW, j.optLong("at", 0), str(j, "digest"),
      summary(j.optJSONObject("summary")), definition, str(j, "transform"), Proposal.ADDON.equals(str(j, "kind")) ? Proposal.ADDON : "",
      Addons.sheet(j.opt("addon")));
  }

  /** The raw definition as he reads it: indented JSON (as sent when it is not JSON). */
  public static String pretty (String definition) {
    if (definition == null || definition.isEmpty()) return "";
    try {
      return new JSONObject(definition).toString(2);
    } catch (Exception e) { // org.json's JSONException is checked on Android
      return definition;
    }
  }

  /** A memory source's connection "more:oura" names the connector oura; null for a built-in connection's id. */
  public static String moreId (String connectionId) {
    if (connectionId == null || !connectionId.startsWith("more:") || connectionId.length() <= 5) return null;
    return connectionId.substring(5);
  }

  /** The proposals' paths (docs/API.md "Connector framework"). */
  public static String proposalPath (String id) {
    return BASE + "/proposals/" + id;
  }

  private static final Pattern HOST = Pattern.compile("(?i)\\b[a-z0-9]+(?:[.-][a-z0-9]+)*\\.[a-z]{2,}\\b");

  /** A host longer than this does not share a line with the words before it. */
  static final int HOST_OWN_LINE = 18;

  /**
   * [text] with a long host name on a line of its own: "Reads from air-quality-api.open-meteo.com" becomes "Reads
   * from" and the host under it, so a line break never falls inside the host ("open-meteo." / "com"). The app's text
   * layout breaks after any '.' or '-' (a word joiner does not stop it), so the break is made here, before the host,
   * where it belongs. A short host stays in its sentence. Used wherever the apps show a connector's summary.
   */
  public static String keepHosts (String text) {
    if (text == null || text.indexOf('.') < 0) return text;
    java.util.regex.Matcher m = HOST.matcher(text);
    StringBuilder out = new StringBuilder();
    int at = 0;
    while (m.find()) {
      boolean own = m.group().length() > HOST_OWN_LINE && m.start() > 0 && text.charAt(m.start() - 1) == ' ';
      out.append(text, at, own ? m.start() - 1 : m.start());
      if (own) out.append('\n');
      out.append(m.group());
      at = m.end();
    }
    return out.append(text, at, text.length()).toString();
  }

  // ---------------------------------------------------------------- module care (module doctor)

  /**
   * One of his own modules, as the gateway's care object says (suslik sdd module-doctor): per container what it uses now,
   * at start and its limit; the care log, newest first; and the assistant's fixes waiting for his approval (each one a
   * self-admin request, approved on the existing signed card). Every part may be missing or empty.
   */
  public static final class Care {
    public static final int HISTORY_MAX = 20;
    public final List<Usage> usage;
    public final List<Event> history;
    public final List<Fix> pending;

    Care (List<Usage> usage, List<Event> history, List<Fix> pending) {
      this.usage = usage;
      this.history = history;
      this.pending = pending;
    }

    public boolean isEmpty () {
      return usage.isEmpty() && history.isEmpty() && pending.isEmpty();
    }
  }

  /** A container's processes, memory (MB) and CPU now, at start and its limits; -1 for what the server did not say. */
  public static final class Usage {
    public final String container;
    public final long pids, pidsLimit, pidsAtStart, memMb, memLimitMb, memMbAtStart, startedAt, at;
    public final double cpuPct;

    Usage (String container, long pids, long pidsLimit, long pidsAtStart, long memMb, long memLimitMb, long memMbAtStart, double cpuPct, long startedAt, long at) {
      this.container = container;
      this.pids = pids;
      this.pidsLimit = pidsLimit;
      this.pidsAtStart = pidsAtStart;
      this.memMb = memMb;
      this.memLimitMb = memLimitMb;
      this.memMbAtStart = memMbAtStart;
      this.cpuPct = cpuPct;
      this.startedAt = startedAt;
      this.at = at;
    }

    /** Processes over 80% of the limit, or more than 3x what it started with: a leak. */
    public boolean pidsHigh () {
      return (pids >= 0 && pidsLimit > 0 && pids * 5 > pidsLimit * 4) || (pids >= 0 && pidsAtStart > 0 && pids > pidsAtStart * 3);
    }

    /** Memory over 80% of the limit. */
    public boolean memHigh () {
      return memMb >= 0 && memLimitMb > 0 && memMb * 5 > memLimitMb * 4;
    }
  }

  /** A line of the care log: when (unix seconds), which container, what happened ("restarted"), why ("liveness"), by whom. */
  public static final class Event {
    public final long at;
    public final String container, event, why, by;

    Event (long at, String container, String event, String why, String by) {
      this.at = at;
      this.container = container;
      this.event = event;
      this.why = why;
      this.by = by;
    }
  }

  /** A fix waiting for him: the self-admin request's id, its sentence, its tier (low/high) and when it expires (unix seconds). */
  public static final class Fix {
    public final String id, sentence, tier;
    public final long expires;

    Fix (String id, String sentence, String tier, long expires) {
      this.id = id;
      this.sentence = sentence;
      this.tier = tier;
      this.expires = expires;
    }

    public boolean isHigh () {
      return "high".equals(tier);
    }
  }

  /** A row's care, leniently: null unless it is an object with something in it; malformed entries are skipped. */
  static Care care (Object o) {
    if (!(o instanceof JSONObject)) return null;
    JSONObject j = (JSONObject) o;
    List<Usage> usage = new ArrayList<>();
    JSONArray u = j.optJSONArray("usage");
    if (u != null) for (int i = 0; i < u.length(); i++) {
      JSONObject x = u.optJSONObject(i);
      if (x == null) continue;
      Usage one = new Usage(str(x, "container"), count(x, "pids"), count(x, "pidsLimit"), count(x, "pidsAtStart"), count(x, "memMb"),
        count(x, "memLimitMb"), count(x, "memMbAtStart"), percent(x, "cpuPct"), count(x, "startedAt"), count(x, "at"));
      if (one.pids >= 0 || one.memMb >= 0 || one.cpuPct >= 0) usage.add(one);
    }
    List<Event> history = new ArrayList<>();
    JSONArray h = j.optJSONArray("history");
    if (h != null) for (int i = 0; i < h.length() && history.size() < Care.HISTORY_MAX; i++) {
      JSONObject x = h.optJSONObject(i);
      if (x == null || str(x, "event").isEmpty()) continue;
      history.add(new Event(Math.max(0, count(x, "at")), str(x, "container"), str(x, "event"), str(x, "why"), str(x, "by")));
    }
    List<Fix> pending = new ArrayList<>();
    JSONArray p = j.optJSONArray("pending");
    if (p != null) for (int i = 0; i < p.length(); i++) {
      JSONObject x = p.optJSONObject(i);
      if (x == null || str(x, "id").isEmpty() || str(x, "sentence").isEmpty()) continue;
      pending.add(new Fix(str(x, "id"), str(x, "sentence"), "high".equals(str(x, "tier")) ? "high" : "low", Math.max(0, count(x, "expires"))));
    }
    Care c = new Care(Collections.unmodifiableList(usage), Collections.unmodifiableList(history), Collections.unmodifiableList(pending));
    return c.isEmpty() ? null : c;
  }

  /** A whole non-negative number (a number or a numeric string); -1 when missing or not one. */
  private static long count (JSONObject j, String key) {
    Object v = j.opt(key);
    double d;
    if (v instanceof Number) d = ((Number) v).doubleValue();
    else if (v instanceof String) {
      try { d = Double.parseDouble(((String) v).trim()); } catch (NumberFormatException e) { return -1; }
    } else return -1;
    return Double.isNaN(d) || Double.isInfinite(d) || d < 0 ? -1 : Math.round(d);
  }

  private static double percent (JSONObject j, String key) {
    Object v = j.opt(key);
    double d = v instanceof Number ? ((Number) v).doubleValue() : -1;
    if (v instanceof String) try { d = Double.parseDouble(((String) v).trim()); } catch (NumberFormatException e) { d = -1; }
    return Double.isNaN(d) || Double.isInfinite(d) || d < 0 ? -1 : d;
  }

  /** "498 of 512 · was 12 at start"; "" when it has no count. */
  public static String pidsLine (Usage u) {
    if (u.pids < 0) return "";
    StringBuilder b = new StringBuilder().append(u.pids);
    if (u.pidsLimit > 0) b.append(" of ").append(u.pidsLimit);
    if (u.pidsAtStart >= 0) b.append(" · was ").append(u.pidsAtStart).append(" at start");
    return b.toString();
  }

  /** "900 of 1024 MB · was 180 MB at start"; "" when it has no figure. */
  public static String memLine (Usage u) {
    if (u.memMb < 0) return "";
    StringBuilder b = new StringBuilder().append(u.memMb);
    if (u.memLimitMb > 0) b.append(" of ").append(u.memLimitMb);
    b.append(" MB");
    if (u.memMbAtStart >= 0) b.append(" · was ").append(u.memMbAtStart).append(" MB at start");
    return b.toString();
  }

  /** "37%" (one decimal under 10%); "" when unknown. */
  public static String cpuLine (Usage u) {
    if (u.cpuPct < 0) return "";
    return u.cpuPct < 10 && u.cpuPct != Math.floor(u.cpuPct) ? String.format(Locale.US, "%.1f%%", u.cpuPct) : Math.round(u.cpuPct) + "%";
  }

  /**
   * A part of a module that runs in several pieces, by name, without the module's own id or the runtime's punctuation:
   * "homelab-mcp-worker" of "homelab-mcp" → "worker"; the main piece (its name is the module's) → "main part".
   */
  public static String partName (String container, String moduleId) {
    String n = container == null ? "" : container;
    if (moduleId != null && !moduleId.isEmpty() && n.startsWith(moduleId)) n = n.substring(moduleId.length());
    n = n.replaceAll("[-_.]+", " ").trim();
    return n.isEmpty() ? "main part" : n;
  }

  /** The event as the server wrote it, and its why (when it sent one) on the next line: no case change, nothing added. */
  public static String eventLine (Event e) {
    return e.why.isEmpty() ? e.event : e.event + "\n" + e.why;
  }

  /** POST: restart one of his own modules (or an extension's service) that stopped answering: {ok, restarted}. */
  public static String restartPath (String id) {
    return BASE + "/" + id + "/restart";
  }

  /** POST {token}: a token-auth connector's sign-in (checked against its field's pattern, sealed by the server). */
  public static String tokenPath (String id) {
    return BASE + "/more/" + id + "/token";
  }

  public static String oauthPath (String id) {
    return BASE + "/more/" + id + "/oauth";
  }

  /** A proposal id as a link may carry it (suslik://connector-proposal/<id>): letters, digits, - and _. */
  public static boolean proposalIdOk (String id) {
    return id != null && id.matches("[A-Za-z0-9_-]{1,64}");
  }

  /** A Custom answer; null without an id. */
  public static Custom custom (JSONObject j) {
    if (j == null || str(j, "id").isEmpty()) return null;
    String url = str(j, "url");
    String host = str(j, "host").isEmpty() ? hostOf(url) : str(j, "host");
    return new Custom(str(j, "id"), str(j, "name").isEmpty() ? host : str(j, "name"), url, host, str(j, "header"),
      "connected".equals(str(j, "state")) ? "connected" : "failed", str(j, "detail"), Math.max(0, j.optInt("tools", 0)), j.optLong("at", 0));
  }

  /** `more`; null when absent (an older server: no catalog beyond the built-in connections, no own servers). */
  public static More more (JSONObject j) {
    if (j == null) return null;
    List<Connector> list = new ArrayList<>();
    JSONArray a = j.optJSONArray("connectors");
    if (a != null) for (int i = 0; i < a.length(); i++) {
      Connector c = connector(a.optJSONObject(i));
      if (c != null) list.add(c);
    }
    List<Custom> own = new ArrayList<>();
    JSONArray cu = j.optJSONArray("custom");
    if (cu != null) for (int i = 0; i < cu.length(); i++) {
      Custom c = custom(cu.optJSONObject(i));
      if (c != null) own.add(c);
    }
    List<Proposal> proposals = new ArrayList<>();
    JSONArray pr = j.optJSONArray("proposals");
    if (pr != null) for (int i = 0; i < pr.length(); i++) {
      Proposal p = proposal(pr.optJSONObject(i));
      if (p != null) proposals.add(p);
    }
    return new More(list, own, j.optBoolean("customAvailable", false), str(j, "customWhy"), proposals);
  }

  /** How a connector's row looks: red when it must sign in again, plain when turned off, green connected, blue waiting on him, red failed. */
  public static Tone tone (Connector c) {
    if (c.needsSignin) return Tone.FAILED;
    if (!c.on && c.isKnown()) return Tone.OFF;
    switch (c.state) {
      case "connected": return Tone.CONNECTED;
      case "waiting": return Tone.MOVING;
      case "failed": return Tone.FAILED;
      default: return Tone.OFF;
    }
  }

  /** The host of an http(s) URL ("mcp.linear.app"), "" when it has none. */
  public static String hostOf (String url) {
    if (url == null) return "";
    try {
      java.net.URI u = new java.net.URI(url.trim());
      return u.getHost() == null ? "" : u.getHost();
    } catch (Exception e) {
      return "";
    }
  }

  /** An MCP server's address as he may add it: https, with a host. The server checks the rest (that it answers as MCP). */
  public static boolean mcpUrlOk (String url) {
    if (url == null) return false;
    String t = url.trim();
    return t.regionMatches(true, 0, "https://", 0, 8) && !hostOf(t).isEmpty() && !t.contains(" ");
  }

  private static final Pattern HEADER_NAME = Pattern.compile("^[A-Za-z0-9!#$%&'*+.^_`|~-]{1,64}$");

  /** A header's name (an HTTP token: "Authorization", "X-Api-Key"); "" is fine: no header. */
  public static boolean headerNameOk (String name) {
    return name == null || name.trim().isEmpty() || HEADER_NAME.matcher(name.trim()).matches();
  }

  /** The name he gives his own server: something, up to 40 characters. */
  public static boolean customNameOk (String name) {
    return name != null && !name.trim().isEmpty() && name.trim().length() <= 40;
  }

  // ---------------------------------------------------------------- what a row shows

  /** How a connection's row looks: green when it works, blue while something moves, red for what needs him. */
  public enum Tone { CONNECTED, ON, MOVING, NEEDS_KEYS, FAILED, OFF }

  public static Tone tone (Connection c) {
    if (c.runningLogin() != null) return Tone.MOVING;
    switch (c.state) {
      case "connected": return Tone.CONNECTED;
      case "switching": return Tone.MOVING;
      case "needs_keys": return Tone.NEEDS_KEYS;
      case "failed": return Tone.FAILED;
      case "ready": return c.isToggle() && c.moduleOn && !"tailnet".equals(c.id) ? Tone.CONNECTED : Tone.ON;
      default: return Tone.OFF;
    }
  }

  /** Tailscale's "Sign in" below its switch: on, not signed in yet, or a sign-in running. */
  public static boolean offersTailnetSignIn (Connection c) {
    return "tailnet".equals(c.id) && c.moduleOn && ("ready".equals(c.state) || "failed".equals(c.state) || c.runningLogin() != null);
  }

  /** "2 of 6 connected", the Settings row's summary, as counts: connected, needing him (keys or failed), all. */
  public static int[] counts (Overview o) {
    int ok = 0, needs = 0;
    for (Connection c : o.connections) {
      Tone t = tone(c);
      if (t == Tone.CONNECTED) ok++;
      else if (t == Tone.NEEDS_KEYS || t == Tone.FAILED) needs++;
    }
    return new int[] {ok, needs, o.connections.size()};
  }

  // ---------------------------------------------------------------- what he types

  public static final Pattern LABEL = Pattern.compile("^[a-z][a-z0-9_]{0,15}$");
  public static final Pattern BOT_TOKEN = Pattern.compile("^\\d{5,12}:[A-Za-z0-9_-]{30,}$");
  public static final Pattern NUMBERS = Pattern.compile("^\\d{7,15}( \\d{7,15})*$");
  private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

  /** A nickname as typed: trimmed, lower case. */
  public static String label (String typed) {
    return typed == null ? "" : typed.trim().toLowerCase(Locale.ROOT);
  }

  public static boolean labelOk (String label) {
    return label != null && LABEL.matcher(label).matches();
  }

  /** The token as pasted: without spaces or line breaks round or inside it (a copy from a chat often has them). */
  public static String botToken (String typed) {
    return typed == null ? "" : typed.replaceAll("\\s+", "");
  }

  public static boolean botTokenOk (String token) {
    return token != null && BOT_TOKEN.matcher(token).matches();
  }

  /**
   * The WhatsApp numbers as typed ("+44 7700 900123, +7 912 000-00-00") in the contract's form ("447700900123
   * 79120000000"): numbers are split at commas, semicolons and line breaks (and at spaces between two full numbers);
   * "+", spaces, dashes, dots and brackets inside a number go. "" when nothing is left.
   */
  public static String numbers (String typed) {
    if (typed == null) return "";
    List<String> out = new ArrayList<>();
    for (String part : typed.split("[,;\\n]+")) {
      String digits = part.replaceAll("[\\s+\\-.()]", "");
      if (digits.isEmpty()) continue;
      // "447700900123 79120000000" typed with a space: two numbers when each side is a whole one.
      String[] words = part.trim().split("\\s+");
      boolean separate = words.length > 1;
      for (String w : words) if (!w.replaceAll("[+\\-.()]", "").matches("\\d{7,15}")) separate = false;
      if (separate) for (String w : words) out.add(w.replaceAll("[+\\-.()]", ""));
      else out.add(digits);
    }
    return String.join(" ", out);
  }

  public static boolean numbersOk (String normalized) {
    return normalized != null && NUMBERS.matcher(normalized).matches();
  }

  public static boolean emailOk (String email) {
    return email != null && EMAIL.matcher(email.trim()).matches();
  }

  // ---------------------------------------------------------------- Telegram's login link, WhatsApp's key

  private static final Pattern TG_LOGIN = Pattern.compile("^tg://login\\?token=[A-Za-z0-9_=-]{8,512}$");

  /** Telegram's login link as the gateway checks it: tg://login?token=…, nothing else opens from here. */
  public static boolean telegramLoginLink (String link) {
    return link != null && TG_LOGIN.matcher(link).matches();
  }

  /** 64 hex characters, maybe in WhatsApp's groups with spaces, dashes or line breaks between them, alone in a run. */
  private static final Pattern WA_KEY_RUN = Pattern.compile("(?<![0-9A-Fa-f])(?:[0-9A-Fa-f][\\s-]*){63}[0-9A-Fa-f](?![0-9A-Fa-f])");

  /**
   * The WhatsApp backup's 64-character key in what he pasted ("9e1f 04ab …", dashes, line breaks, words round it): its
   * 64 hex characters (0-9, a-f), lower-case, else "". The letters are part of the key. The server keeps the same.
   */
  public static String whatsappKey (CharSequence pasted) {
    if (pasted == null) return "";
    java.util.regex.Matcher m = WA_KEY_RUN.matcher(pasted);
    return m.find() ? m.group().replaceAll("[\\s-]", "").toLowerCase(Locale.ROOT) : "";
  }

  /** How many characters of a key (0-9, a-f) a paste has: 0 says nothing was copied that could be one. */
  public static int keyCharCount (CharSequence pasted) {
    return pasted == null ? 0 : pasted.toString().replaceAll("[^0-9A-Fa-f]", "").length();
  }

  /**
   * What a sign-in that ended in failure says, to show as is with "Start again" ("That cloud password is not right;
   * start again"): its message, "" when it has none (the app says it failed), null when it did not fail.
   */
  public static String failure (Login l) {
    if (l == null || !"failed".equals(l.state)) return null;
    return l.message == null ? "" : l.message.trim();
  }

  // ---------------------------------------------------------------- the QR code

  /** The QR's modules ([size] rows of [size] "0"/"1"); null when anything is off (then no code is drawn at all). */
  public static boolean[][] qr (int size, JSONArray rows) {
    if (rows == null || size < 21 || size > 177 || rows.length() != size) return null;
    boolean[][] m = new boolean[size][size];
    for (int y = 0; y < size; y++) {
      String r = rows.optString(y, "");
      if (r.length() != size) return null;
      for (int x = 0; x < size; x++) {
        char ch = r.charAt(x);
        if (ch != '0' && ch != '1') return null;
        m[y][x] = ch == '1';
      }
    }
    return m;
  }

  /** The white border round the code, in modules (the contract sends none; scanners want 4). */
  public static final int QUIET = 4;

  /** Pixels per module so that the code with its border fits in [maxPx]: a whole number, at least 1 (crisp, no smoothing). */
  public static int qrScale (int size, int maxPx) {
    return Math.max(1, maxPx / (size + 2 * QUIET));
  }

  /** The side of the drawn code in pixels. */
  public static int qrSide (int size, int scale) {
    return (size + 2 * QUIET) * scale;
  }

  /** The code as ARGB pixels, [qrSide] square: black modules on white, each [scale] × [scale], the border white. */
  public static int[] qrPixels (boolean[][] m, int scale) {
    int n = m.length;
    int side = qrSide(n, scale);
    int[] px = new int[side * side];
    java.util.Arrays.fill(px, 0xFFFFFFFF);
    for (int y = 0; y < n; y++) {
      for (int x = 0; x < n; x++) {
        if (!m[y][x]) continue;
        int top = (y + QUIET) * scale, left = (x + QUIET) * scale;
        for (int dy = 0; dy < scale; dy++) java.util.Arrays.fill(px, (top + dy) * side + left, (top + dy) * side + left + scale, 0xFF000000);
      }
    }
    return px;
  }

  // ---------------------------------------------------------------- Google's loopback redirect

  /** What came to the loopback address. */
  public static final class Redirect {
    public enum Kind { CODE, ERROR, WRONG_STATE, OTHER }
    public final Kind kind;
    /** CODE: Google's code. ERROR: Google's error ("access_denied"). */
    public final String value;
    public final String state;

    Redirect (Kind kind, String value, String state) {
      this.kind = kind;
      this.value = value;
      this.state = state;
    }
  }

  /**
   * The browser's request line ("GET /?code=…&state=… HTTP/1.1") read against the sign-in's [expected] state. Only
   * "/" counts (a browser also asks for /favicon.ico: OTHER, answer it and keep listening); a state that is not the
   * expected one is WRONG_STATE and its code is never used.
   */
  public static Redirect redirect (String requestLine, String expected) {
    if (requestLine == null) return new Redirect(Redirect.Kind.OTHER, "", "");
    String[] p = requestLine.trim().split(" ");
    if (p.length < 2 || !"GET".equals(p[0])) return new Redirect(Redirect.Kind.OTHER, "", "");
    String target = p[1];
    int q = target.indexOf('?');
    String path = q < 0 ? target : target.substring(0, q);
    if (!"/".equals(path)) return new Redirect(Redirect.Kind.OTHER, "", "");
    String code = query(target, "code"), state = query(target, "state"), error = query(target, "error");
    if (error.isEmpty() && code.isEmpty()) return new Redirect(Redirect.Kind.OTHER, "", state);
    // Google sends the state back with an error too: one without this sign-in's state ends nothing (another app on the
    // phone could otherwise cancel the sign-in by calling the port).
    if (expected == null || expected.isEmpty() || !expected.equals(state)) return new Redirect(Redirect.Kind.WRONG_STATE, "", state);
    if (!error.isEmpty()) return new Redirect(Redirect.Kind.ERROR, error, state);
    return new Redirect(Redirect.Kind.CODE, code, state);
  }

  /** A query parameter of a URL or a request target, decoded; "" when absent. */
  public static String query (String url, String name) {
    if (url == null) return "";
    int q = url.indexOf('?');
    if (q < 0) return "";
    String rest = url.substring(q + 1);
    int hash = rest.indexOf('#');
    if (hash >= 0) rest = rest.substring(0, hash);
    for (String kv : rest.split("&")) {
      int eq = kv.indexOf('=');
      String k = eq < 0 ? kv : kv.substring(0, eq);
      if (!k.equals(name)) continue;
      try {
        return URLDecoder.decode(eq < 0 ? "" : kv.substring(eq + 1), "UTF-8");
      } catch (Exception e) {
        return "";
      }
    }
    return "";
  }

  /** The loopback address to give Google for [port]. */
  public static String redirectUri (int port) {
    return "http://127.0.0.1:" + port + "/";
  }

  /** The page the browser shows after the redirect: a line and a way back to the app. [title], [line], [back] localised. */
  public static byte[] loopbackPage (String title, String line, String back) {
    String html = "<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
      "<title>" + esc(title) + "</title><style>body{font:17px/1.45 system-ui,sans-serif;margin:0;padding:48px 24px;text-align:center;" +
      "color:#1b1f23;background:#fff}@media(prefers-color-scheme:dark){body{color:#e8eaed;background:#16181c}}" +
      "h1{font-size:22px;margin:0 0 12px}a{display:inline-block;margin-top:20px;padding:12px 22px;border-radius:12px;" +
      "background:#3390ec;color:#fff;text-decoration:none}</style></head><body><h1>" + esc(title) + "</h1><p>" + esc(line) +
      "</p><a href=\"suslik://settings/connections\">" + esc(back) + "</a></body></html>";
    return html.getBytes(StandardCharsets.UTF_8);
  }

  private static String esc (String s) {
    return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
  }

  // ---------------------------------------------------------------- the WhatsApp sign-in's cookie

  /** The `oauth_token` cookie's value in a Cookie header ("a=1; oauth_token=…"); null when it is not there yet. */
  public static String oauthToken (String cookies) {
    return ExtensionSheet.cookie(cookies, "oauth_token");
  }

  /** Where the WhatsApp sign-in may go in the in-app view: Google's own https pages only. */
  public static boolean googlePage (String url) {
    if (url == null || !url.regionMatches(true, 0, "https://", 0, 8)) return false;
    String host = url.substring(8);
    int end = host.length();
    for (char ch : new char[] {'/', '?', '#', ':'}) {
      int i = host.indexOf(ch);
      if (i >= 0 && i < end) end = i;
    }
    host = host.substring(0, end).toLowerCase(Locale.ROOT);
    return host.equals("accounts.google.com") || host.endsWith(".google.com") || host.equals("google.com") || host.endsWith(".gstatic.com") ||
      host.endsWith(".googleusercontent.com");
  }

  /** Links he may open from this page: https only (t.me, Google's and Tailscale's sign-in pages). */
  public static boolean openable (String url) {
    return Secrets.openable(url);
  }
}
