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
// feature: connect.list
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

    Overview (List<Connection> connections, String busyId, String busyMessage, More more, long cachedAt) {
      this.connections = connections;
      this.busyId = busyId;
      this.busyMessage = busyMessage;
      this.more = more;
      this.cachedAt = cachedAt;
    }

    /** Read from the phone's copy, not from the server just now: its states may be old. */
    public boolean isCached () {
      return cachedAt > 0;
    }

    public Connection get (String id) {
      for (Connection c : connections) if (c.id.equals(id)) return c;
      return null;
    }

    public boolean isBusy () {
      return busyId != null;
    }

    /** Something is moving (a switch, a sign-in): poll every 1–2 s rather than now and then. */
    public boolean isMoving () {
      if (isBusy()) return true;
      for (Connection c : connections) if ("switching".equals(c.state) || c.runningLogin() != null) return true;
      return false;
    }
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
    return new Login(str(j, "id"), state, str(j, "message"), j.optLong("at", 0), str(j, "url"), qr, j.optLong("expires", 0), str(j, "hint"),
      telegramLoginLink(link) ? link : "");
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
    return new Connection(id, str(j, "title"), str(j, "blurb"), str(j, "kind"), str(j, "state"), str(j, "detail"),
      strings(j.optJSONArray("needs")), needLabels(j.optJSONArray("needsKeys")), m == null ? null : str(m, "name"), m != null && m.optBoolean("on", false), accounts,
      login(j.optJSONObject("login")), history(j.optJSONObject("history")));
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
   * What of an answer is kept on the phone (the pages draw it at once next time, also offline): everything but the
   * sign-ins, which carry Telegram's login link and QR code (secrets) and are stale a minute later anyway.
   */
  public static String cacheable (JSONObject answer) {
    if (answer == null || answer.optJSONArray("connections") == null) return null;
    try {
      JSONObject copy = new JSONObject(answer.toString());
      JSONArray a = copy.getJSONArray("connections");
      for (int i = 0; i < a.length(); i++) {
        JSONObject c = a.optJSONObject(i);
        if (c != null) c.put("login", JSONObject.NULL);
      }
      copy.put("busy", JSONObject.NULL);
      return copy.toString();
    } catch (Exception e) { // org.json's JSONException is checked on Android
      return null;
    }
  }

  static Overview overview (JSONObject j, long cachedAt) {
    if (j == null) return null;
    JSONArray a = j.optJSONArray("connections");
    if (a == null) return null;
    List<Connection> list = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) {
      Connection c = connection(a.optJSONObject(i));
      if (c != null) list.add(c);
    }
    list.sort((x, y) -> Integer.compare(order(x.id), order(y.id)));
    JSONObject b = j.optJSONObject("busy");
    return new Overview(list, b == null ? null : str(b, "id"), b == null ? null : str(b, "message"), more(j.optJSONObject("more")), cachedAt);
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

  /** A connector beyond the built-in connections. Unknown ids are drawn the same way: everything comes from the server. */
  public static final class Connector {
    public final String id, title, blurb, reads, kind, state, detail;
    public final List<MoreAccount> accounts;
    public final boolean multiple;
    public final List<Field> fields;
    public final List<String> steps;
    public final Link link;
    /** kind keys: the keys still missing, key → what to call it; empty when connected. */
    public final java.util.Map<String, String> needsKeys;

    Connector (String id, String title, String blurb, String reads, String kind, String state, String detail, List<MoreAccount> accounts,
               boolean multiple, List<Field> fields, List<String> steps, Link link, java.util.Map<String, String> needsKeys) {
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
    }

    public boolean isKeys () {
      return "keys".equals(kind);
    }

    public boolean isConnected () {
      return "connected".equals(state);
    }

    /** The server said where it stands (a bundled entry has not yet). */
    public boolean isKnown () {
      return !UNKNOWN.equals(state);
    }

    /** Its form is offered: not connected yet, or connected and another account may be added (Slack workspaces). */
    public boolean offersForm () {
      return !isKeys() && !"unavailable".equals(state) && !fields.isEmpty() && (!isConnected() || multiple);
    }

    /** Settings ▸ Connections lists it under More Connectors: connected, or waiting on him, or failed. */
    public boolean isInUse () {
      return isConnected() || "waiting".equals(state) || "failed".equals(state) || !accounts.isEmpty();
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

    More (List<Connector> connectors, List<Custom> custom, boolean customAvailable, String customWhy) {
      this.connectors = connectors;
      this.custom = custom;
      this.customAvailable = customAvailable;
      this.customWhy = customWhy;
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
   * The catalog the app ships (resources connect/catalog.json: the contract's connectors, what each adds, its steps
   * and fields, no states), so the very first "Add a connector" draws at once, also offline. Every state is
   * [UNKNOWN] until the server answers; null if the file is missing or broken.
   */
  public static More bundledMore () {
    try (java.io.InputStream in = Connect.class.getResourceAsStream("/connect/catalog.json")) {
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
      return new More(list, new ArrayList<>(), false, "");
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
    return new Connector(str(j, "id"), str(j, "title").isEmpty() ? str(j, "id") : str(j, "title"), str(j, "blurb"), str(j, "reads"), kind, state,
      str(j, "detail"), accounts, j.optBoolean("multiple", false), fields(j.optJSONArray("fields")), strings(j.optJSONArray("steps")), link,
      needLabels(j.optJSONArray("needsKeys")));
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
    return new More(list, own, j.optBoolean("customAvailable", false), str(j, "customWhy"));
  }

  /** How a connector's row looks: green connected, blue waiting on him, red failed, plain otherwise. */
  public static Tone tone (Connector c) {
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

  /**
   * The WhatsApp backup's 64-digit key in what he pasted ("1234 5678 …", dashes, line breaks): its digits when there are
   * exactly 64 of them, else "". The server strips the same.
   */
  public static String whatsappKey (CharSequence pasted) {
    if (pasted == null) return "";
    String digits = pasted.toString().replaceAll("[^0-9]", "");
    return digits.length() == 64 ? digits : "";
  }

  /** How many digits a paste has (to say "the clipboard has 12 digits; the key has 64"). */
  public static int digitCount (CharSequence pasted) {
    return pasted == null ? 0 : pasted.toString().replaceAll("[^0-9]", "").length();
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
    if (cookies == null) return null;
    for (String c : cookies.split(";")) {
      String t = c.trim();
      if (t.startsWith("oauth_token=")) {
        String v = t.substring("oauth_token=".length());
        return v.isEmpty() ? null : v;
      }
    }
    return null;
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
