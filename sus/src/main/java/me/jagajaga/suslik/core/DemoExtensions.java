/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The offline demo's extensions (suslik docs/API.md "Extensions"): GET /api/v1/connect's extensions[] built from the
 * catalogue the app ships (connect/catalog.json), and the /api/v1/connect/ext/:id routes, answered by one state
 * machine per sign-in kind ([Extensions.AuthKind]), never by id:
 *
 * - none: switched on, connecting, then connected; off at once.
 * - keys: off with its keys in needs; connected once one is set in the demo's Secrets (the rest stay in needs); never switched.
 * - token: connected once what is typed passes the fields' patterns.
 * - form: the same, then the service asks for one more thing (an emailed code: login input with its fields), then connected.
 * - oauth2: the browser's address (connecting), then connected (the demo plays the callback).
 * - device-link: a QR code and its link, then what the service asks (a password), then connected.
 * - embedded-web: the web view's address (connecting) and the cookie it waits for (login.input), then connected.
 *
 * As the real server: {on} is refused for the kinds whose on-state is their sign-in or keys (their actions omit off),
 * {backup} is 501 not_enabled, and a sign-in of a kind the server has not built ([UNBUILT]) is 501 not_enabled, a
 * state of that block only, as is an oauth2 way with the owner's own client (its guided setup); [DemoConnect#allBuilt]
 * builds them. [DemoConnect#everyKind] lists one demo extension per kind (ids "demo-<kind>", titled "Demo: …") and
 * the owner-client variant ("demo-oauth2-owner"), so every kind's block can be seen (with allBuilt off, the unbuilt
 * ones show their 501); turned off, they go again. It keeps no token, password or code. A catalogue extension the old
 * demo also lists (DemoConnect's more.connectors, by its id: the same service there) starts where that one stands
 * (signed in or not, its accounts, its memory switch), and [follow] takes its state again after the old one changed.
 * Called under DemoConnect's lock.
 */
// feature: connect.list
final class DemoExtensions {
  /** The kinds the server answers 501 not_enabled for (not built there yet). */
  static final Set<Extensions.AuthKind> UNBUILT = EnumSet.of(Extensions.AuthKind.DEVICE_LINK, Extensions.AuthKind.EMBEDDED_WEB);
  /** How long each step of a sign-in or a switch takes in the demo. */
  static final long STEP_MS = 3000;
  /**
   * The keys the demo's keys extension declares, either of which turns it on (as a service that works with either of
   * two keys): the demo Secrets' key for trying a change, and one more the demo's Secrets have unset.
   */
  static final String DEMO_KEY = "TEST_DUMMY_KEY", DEMO_KEY_2 = "ELEVENLABS_API_KEY";
  static final String PATH = Connect.BASE + "/ext/";
  /** The demo embedded-web way's page and the cookie it waits for. */
  static final String WEB_PAGE = "https://accounts.example.com/demo/web-sign-in", WEB_COOKIE = "session_token";
  private static final Pattern ROUTE = Pattern.compile("^/api/v1/connect/ext/([a-z][a-z0-9-]{1,23})(/[a-z0-9/_-]*)?$");

  /** Where one extension stands now. */
  private static final class St {
    final JSONObject base;
    final Extensions.AuthKind kind;
    boolean on, memoryOn;
    Extensions.State state = Extensions.State.OFF;
    String detail = "";
    JSONArray accounts = new JSONArray();
    /** signin.login while one runs; the kind it runs. */
    JSONObject login;
    /** A form's account, signed in once the emailed code is sent. */
    String pendingLabel;
    /** The next step of a switch or a sign-in, and when (0: it waits for him). */
    long nextAt;
    Extensions.LoginState next;
    final Map<String, String> settings = new HashMap<>();
    final Map<String, JSONObject> lastRuns = new HashMap<>();

    St (JSONObject base, Extensions.AuthKind kind) {
      this.base = base;
      this.kind = kind;
    }
  }

  /** A RunEnd (docs/API.md "Action outcomes"); count -1: no result. */
  static JSONObject end (long at, boolean ok, String state, String reason, long count, String unit) throws JSONException {
    return new JSONObject().put("at", at).put("ok", ok).put("state", state).put("reason", reason == null ? JSONObject.NULL : reason)
      .put("result", count < 0 ? JSONObject.NULL : new JSONObject().put("count", count).put("unit", unit));
  }

  private static JSONArray runEndsDemo () throws JSONException {
    long t = now() / 1000;
    return new JSONArray()
      .put(new JSONObject().put("id", "sync").put("role", "sync").put("lastRun", end(t - 20 * 60, true, "done", null, 12, "message")).put("next", t + 40 * 60))
      .put(new JSONObject().put("id", "import").put("role", "import")
        .put("lastRun", end(t - 3 * 3600, false, "partial", "One of the two calendars didn't answer; the other one is in.", 5, "meeting")).put("next", t + 3600))
      .put(new JSONObject().put("id", "copy").put("role", "copy")
        .put("lastRun", end(t - 9 * 3600, true, "skipped", "The backup is paused: resume it first.", -1, null)).put("next", JSONObject.NULL))
      .put(new JSONObject().put("id", "check").put("role", "check")
        .put("lastRun", end(t - 26 * 3600, false, "failed", "The demo service refused the saved sign-in. Sign in again.", -1, null)).put("next", JSONObject.NULL));
  }

  /** The catalogue the app ships, read once (each extension's entry is copied from it). */
  private static final JSONObject CATALOG = Extensions.read("/connect/catalog.json");

  private final Map<String, St> all = new LinkedHashMap<>();

  /** The old demo's connectors (more.connectors): where the catalogue's extensions start. */
  interface Legacy {
    JSONArray connectors () throws JSONException;

    /** A catalogue extension the old demo also lists signed in here: the old one follows (Memory reads it). */
    default void signedIn (String id) {}
  }

  private final Legacy legacy;
  /** Extensions to take the old demo's state again at the next answer. */
  private final java.util.Set<String> following = new java.util.HashSet<>();

  DemoExtensions (Legacy legacy) {
    this.legacy = legacy;
  }

  /** [id] takes the old demo's state again (it was changed there, e.g. signed out). */
  void follow (String id) {
    following.add(id);
  }
  /** Whether the demo kinds are listed now (follows DemoConnect.everyKind, both ways). */
  private boolean seededKinds;

  private static long now () {
    return DemoConnect.clock.getAsLong();
  }

  void reset () {
    all.clear();
    following.clear();
    seededKinds = false;
  }

  private void seed () throws JSONException {
    if (all.isEmpty()) {
      JSONArray list = CATALOG == null ? null : CATALOG.optJSONArray("extensions");
      for (int i = 0; list != null && i < list.length(); i++) add(new JSONObject(list.getJSONObject(i).toString()));
      for (St s : all.values()) takeLegacy(s);
    }
    for (String id : following) if (all.containsKey(id)) takeLegacy(all.get(id));
    following.clear();
    if (DemoConnect.everyKind != seededKinds) {
      seededKinds = DemoConnect.everyKind;
      for (JSONObject d : demos()) {
        if (seededKinds) add(d);
        else all.remove(d.getString("id"));
      }
    }
  }

  /**
   * Where the old demo has the same service: signed in (its accounts, its sentence) or not, and its memory switch. A
   * keys or keyless one is left to its machine (its keys decide, or its switch).
   */
  private void takeLegacy (St s) throws JSONException {
    if (legacy == null || s.kind == Extensions.AuthKind.KEYS || s.kind == Extensions.AuthKind.NONE) return;
    JSONArray list = legacy.connectors();
    for (int i = 0; list != null && i < list.length(); i++) {
      JSONObject o = list.getJSONObject(i);
      if (!o.optString("id").equals(s.base.optString("id"))) continue;
      s.login = null;
      s.nextAt = 0;
      s.next = null;
      s.accounts = new JSONArray();
      if ("connected".equals(o.optString("state"))) {
        JSONArray a = o.optJSONArray("accounts");
        for (int k = 0; a != null && k < a.length(); k++) {
          JSONObject x = a.getJSONObject(k);
          s.accounts.put(new JSONObject().put("label", x.optString("label")).put("name", x.optString("name")));
        }
        connected(s);
        if (!o.optString("detail").isEmpty()) s.detail = o.optString("detail");
      } else {
        s.on = false;
        s.state = Extensions.State.OFF;
        s.detail = "";
      }
      JSONObject m = o.optJSONObject("memory");
      if (m != null && !s.base.isNull("memory")) s.memoryOn = m.optBoolean("on", false);
      return;
    }
  }

  private void add (JSONObject base) {
    Extensions.Extension e = Extensions.extension(base);
    if (e != null && !all.containsKey(e.id)) all.put(e.id, new St(base, e.kind()));
  }

  /** The time moved: switches and sign-ins take their next step; keys set in the demo's Secrets count. */
  private void settle () throws JSONException {
    seed();
    long t = now();
    for (St s : all.values()) {
      if (s.kind == Extensions.AuthKind.KEYS) keys(s);
      if (s.nextAt > 0 && t >= s.nextAt) {
        s.nextAt = 0;
        Extensions.LoginState n = s.next;
        s.next = null;
        if (n == Extensions.LoginState.INPUT && s.login != null) {
          // device-link: the code was scanned; the service asks for what it needs
          s.login.put("state", "input").put("detail", "The account has a two-step password: enter it to finish linking.")
            .put("input", new JSONObject().put("name", "password").put("label", "Two-step password").put("secret", true));
          s.login.remove("qr");
          s.login.remove("link");
          s.login.remove("expires");
        } else {
          connected(s);
          tellLegacy(s);
        }
      }
    }
  }

  /**
   * keys, as the server's live view: on once any key its keys way names is set in the demo's Secrets (connected, the
   * keys still unset listed in needs); with none set, off with every key in needs. needs_keys is the server's state of
   * an extension switched on but missing a key, which a keys extension (never switched) does not reach.
   */
  private static void keys (St s) throws JSONException {
    JSONArray keys = keysOf(s);
    if (keys.length() == 0) return;
    boolean any = missing(s).length() < keys.length();
    s.on = any;
    s.state = any ? Extensions.State.CONNECTED : Extensions.State.OFF;
    s.detail = "";
  }

  /** The key names its keys way declares (the server's way.keys). */
  private static JSONArray keysOf (St s) throws JSONException {
    JSONArray ways = s.base.getJSONObject("signin").optJSONArray("ways");
    for (int i = 0; ways != null && i < ways.length(); i++) {
      JSONObject w = ways.getJSONObject(i);
      if (Extensions.AuthKind.of(w.optString("kind")) == Extensions.AuthKind.KEYS && w.optJSONArray("keys") != null) return w.getJSONArray("keys");
    }
    return new JSONArray();
  }

  /** needs[]: the keys not set yet, each with the label the catalogue gives it (else the demo Secrets'). */
  private static JSONArray missing (St s) throws JSONException {
    JSONArray out = new JSONArray(), keys = keysOf(s), labels = s.base.optJSONArray("needs");
    for (int i = 0; i < keys.length(); i++) {
      String key = keys.getString(i);
      if (DemoSecrets.INSTANCE.isSet(key)) continue;
      String label = DemoSecrets.LABELS.containsKey(key) ? DemoSecrets.LABELS.get(key) : "key";
      for (int k = 0; labels != null && k < labels.length(); k++) if (key.equals(labels.getJSONObject(k).optString("key"))) label = labels.getJSONObject(k).optString("label");
      out.put(new JSONObject().put("key", key).put("label", label));
    }
    return out;
  }

  private void connected (St s) throws JSONException {
    if (s.kind != Extensions.AuthKind.NONE && s.accounts.length() == 0) s.accounts.put(signed("account"));
    s.login = null;
    s.on = true;
    s.state = Extensions.State.CONNECTED;
    s.detail = s.kind == Extensions.AuthKind.NONE ? "On" : "Connected: " + s.accounts.getJSONObject(s.accounts.length() - 1).optString("name");
  }

  /** A sign-in here finished: the old demo's same service (if it lists one) is signed in too, so both answers agree. */
  private void tellLegacy (St s) {
    if (legacy != null) legacy.signedIn(s.base.optString("id"));
  }

  private static JSONObject signed (String label) throws JSONException {
    return new JSONObject().put("label", label).put("name", "Ann Example (" + label + ")");
  }

  /** As the server: signing in again takes the same account's place (the nickname's, or the only one's). */
  private static void signIn (St s, String label) throws JSONException {
    JSONArray next = new JSONArray();
    for (int i = 0; several(s) && i < s.accounts.length(); i++) {
      if (!label.equals(s.accounts.getJSONObject(i).optString("label"))) next.put(s.accounts.getJSONObject(i));
    }
    s.accounts = next.put(signed(label));
  }

  // ---------------------------------------------------------------- the answers

  /** GET /api/v1/connect's fields. */
  void overview (JSONObject into) throws JSONException {
    settle();
    JSONArray list = new JSONArray();
    for (St s : all.values()) list.put(view(s));
    into.put("extensions", list)
      .put("accounts", CATALOG == null ? new JSONArray() : new JSONArray(CATALOG.getJSONArray("accounts").toString()))
      .put("destinations", CATALOG == null ? new JSONArray() : new JSONArray(CATALOG.getJSONArray("destinations").toString()))
      .put("backup", new JSONObject().put("keyExported", false).put("offServer", false).put("last", JSONObject.NULL));
  }

  /** One extension as the server answers it. */
  private JSONObject view (St s) throws JSONException {
    JSONObject v = new JSONObject(s.base.toString());
    v.put("state", s.state.wire).put("detail", s.detail).put("on", s.on).put("needs", missing(s))
      .put("accounts", new JSONArray(s.accounts.toString()));
    v.getJSONObject("signin").put("login", s.login == null ? JSONObject.NULL : new JSONObject(s.login.toString()));
    JSONObject m = v.optJSONObject("memory");
    if (m != null) m.put("on", s.memoryOn);
    JSONArray settings = v.optJSONArray("settings");
    for (int i = 0; settings != null && i < settings.length(); i++) {
      JSONObject o = settings.getJSONObject(i);
      if (s.settings.containsKey(o.optString("key"))) o.put("value", s.settings.get(o.optString("key")));
    }
    JSONArray runs = v.optJSONArray("runs");
    for (int i = 0; runs != null && i < runs.length(); i++) {
      JSONObject r = runs.getJSONObject(i);
      if (s.lastRuns.containsKey(r.optString("id"))) r.put("lastRun", s.lastRuns.get(r.optString("id")));
    }
    if (DemoConnect.runEnds && "demo-none".equals(s.base.optString("id"))) v.put("runs", runEndsDemo());
    JSONArray actions = new JSONArray();
    JSONArray ways = v.getJSONObject("signin").optJSONArray("ways");
    // a keys way never offers a sign-in: its keys are set in Secrets
    boolean signsIn = false;
    for (int i = 0; ways != null && i < ways.length(); i++) signsIn |= Extensions.AuthKind.of(ways.getJSONObject(i).optString("kind")) != Extensions.AuthKind.KEYS;
    if (signsIn && (s.accounts.length() == 0 || several(s))) actions.put(Extensions.SIGNIN);
    if (s.kind == Extensions.AuthKind.NONE) actions.put(s.on ? Extensions.OFF : Extensions.ON);
    for (int i = 0; s.on && runs != null && i < runs.length(); i++) {
      String role = runs.getJSONObject(i).optString("role", "");
      if (!role.isEmpty() && Extensions.Role.of(role) != Extensions.Role.SIGNIN && Extensions.Role.of(role) != Extensions.Role.UNKNOWN) actions.put(role + Extensions.NOW);
    }
    return v.put("actions", actions);
  }

  /** It takes one sign-in for each of several accounts: its way asks for a nickname (the server's label field). */
  private static boolean several (St s) throws JSONException {
    JSONArray ways = s.base.getJSONObject("signin").optJSONArray("ways");
    for (int i = 0; ways != null && i < ways.length(); i++) {
      JSONArray f = ways.getJSONObject(i).optJSONArray("fields");
      for (int k = 0; f != null && k < f.length(); k++) if ("label".equals(f.getJSONObject(k).optString("name"))) return true;
    }
    return false;
  }

  /** An /api/v1/connect/ext/… request; null when [path] is not one. */
  SecretsClient.Reply answer (String method, String path, JSONObject b) throws JSONException {
    Matcher m = path == null ? null : ROUTE.matcher(path);
    if (m == null || !m.matches()) return null;
    settle();
    St s = all.get(m.group(1));
    if (s == null) return DemoConnect.error(404, "unknown", "No such extension");
    String rest = m.group(2) == null ? "" : m.group(2);
    switch (method + " " + (rest.startsWith("/accounts/") ? "/accounts/" : rest.startsWith("/run/") ? "/run/" : rest.startsWith("/signin/setup/") ? "/signin/setup/" : rest)) {
      case "GET ":
        return ok(view(s).put("summary", summary(s)));
      case "PUT ":
        return put(s, b);
      case "POST /signin":
        return signin(s, b);
      case "GET /signin":
        return ok(signinOf(s));
      case "DELETE /signin":
        s.login = null;
        s.nextAt = 0;
        s.pendingLabel = null;
        if (s.state == Extensions.State.CONNECTING) {
          s.state = s.accounts.length() > 0 ? Extensions.State.CONNECTED : Extensions.State.OFF;
          s.detail = "";
        }
        return ok(signinOf(s));
      case "POST /signin/input":
        return input(s, b);
      case "POST /signin/setup/":
        for (Extensions.Way w : Extensions.extension(s.base).ways) {
          if (!w.ownerClient) continue;
          if (!DemoConnect.allBuilt) return DemoConnect.error(501, "not_enabled", "The guided setup of your own client is not built yet");
          String check = rest.substring("/signin/setup/".length());
          if (!w.checkNames().contains(check)) return DemoConnect.error(404, "unknown", "No such check");
          return ok(view(s));
        }
        return DemoConnect.error(400, "bad_request", s.base.optString("title") + " has no setup.");
      case "DELETE /accounts/":
        return remove(s, rest.substring("/accounts/".length()));
      case "POST /run/":
        return run(s, rest.substring("/run/".length()));
      default:
        return DemoConnect.error(404, "unknown", "not found");
    }
  }

  private SecretsClient.Reply put (St s, JSONObject b) throws JSONException {
    if (b.length() != 1) return DemoConnect.error(400, "bad_request", "Send one of on, settings, memory or backup.");
    String title = s.base.optString("title");
    if (b.has("on")) {
      if (!(b.get("on") instanceof Boolean)) return DemoConnect.error(400, "bad_request", "on is true or false.");
      boolean on = b.getBoolean("on");
      switch (s.kind) {
        case NONE:
          if (on && !s.on && s.state != Extensions.State.CONNECTING) {
            s.state = Extensions.State.CONNECTING;
            s.detail = "Switching on…";
            s.nextAt = now() + STEP_MS;
            s.next = null;
          } else if (!on) {
            s.on = false;
            s.nextAt = 0;
            s.state = Extensions.State.OFF;
            s.detail = "";
          }
          return ok(view(s));
        case KEYS:
          return DemoConnect.error(400, "bad_request", title + " is on while its keys are set (Settings ▸ Secrets).");
        default:
          return DemoConnect.error(400, "bad_request", title + " is on while it is signed in: remove its accounts to turn it off.");
      }
    }
    if (b.has("memory")) {
      JSONObject mem = b.optJSONObject("memory");
      if (mem == null || mem.length() != 1 || !(mem.opt("on") instanceof Boolean)) return DemoConnect.error(400, "bad_request", "memory is {\"on\": true|false}.");
      if (s.base.isNull("memory")) return DemoConnect.error(400, "bad_request", title + " puts nothing into memory.");
      s.memoryOn = mem.getBoolean("on");
      return ok(view(s));
    }
    if (b.has("settings")) {
      JSONObject values = b.optJSONObject("settings");
      if (values == null || values.length() == 0) return DemoConnect.error(400, "bad_request", "settings is {KEY: text}.");
      Map<String, String> next = new HashMap<>();
      for (Iterator<String> it = values.keys(); it.hasNext(); ) {
        String key = it.next();
        if (!(values.get(key) instanceof String)) return DemoConnect.error(400, "bad_request", "settings is {KEY: text}.");
        if (!declares(s, key)) return DemoConnect.error(400, "not_its_setting", title + " has no setting " + key + ".");
        next.put(key, values.getString(key));
      }
      s.settings.putAll(next);
      return ok(view(s));
    }
    if (b.has("backup")) return DemoConnect.error(501, "not_enabled", "Changing a backup is not built yet");
    return DemoConnect.error(400, "bad_request", "Send one of on, settings, memory or backup.");
  }

  private static boolean declares (St s, String key) {
    JSONArray a = s.base.optJSONArray("settings");
    for (int i = 0; a != null && i < a.length(); i++) if (key.equals(a.optJSONObject(i).optString("key"))) return true;
    return false;
  }

  /** POST …/signin {way, values?, label?}: the way's kind's machine starts. */
  private SecretsClient.Reply signin (St s, JSONObject b) throws JSONException {
    String title = s.base.optString("title");
    Extensions.Extension e = Extensions.extension(s.base);
    Extensions.Way way = null;
    for (Extensions.Way w : e.ways) if (w.wire.equals(b.optString("way"))) way = w;
    if (way == null) return DemoConnect.error(400, "bad_request", e.ways.isEmpty() ? title + " needs no sign-in." : title + " has no such way in.");
    if (way.kind == Extensions.AuthKind.KEYS) return DemoConnect.error(400, "bad_request", "Set its key in Settings ▸ Secrets");
    if ((UNBUILT.contains(way.kind) || way.ownerClient) && !DemoConnect.allBuilt) {
      return DemoConnect.error(501, "not_enabled", "This way of signing in is not built yet");
    }
    JSONObject values = b.optJSONObject("values") == null ? new JSONObject() : b.optJSONObject("values");
    switch (way.kind) {
      case TOKEN:
      case FORM: {
        // as the server: a token's nickname is the body's own label, never one of the values
        JSONObject named = way.kind == Extensions.AuthKind.TOKEN ? b : values;
        for (Connect.Field f : way.fields) {
          String v = (f.name.equals("label") ? named : values).optString(f.name);
          if (!f.accepts(v)) return DemoConnect.error(400, "bad_value", f.label + ": " + (f.hint.isEmpty() ? "fill it in" : f.hint));
        }
        String label = named.optString("label");
        if (label.isEmpty()) label = "account";
        if (way.kind == Extensions.AuthKind.FORM) {
          // the service asks for one more thing before it lets the sign-in through (an emailed code)
          s.pendingLabel = label;
          s.login = new JSONObject().put("kind", way.wire).put("state", "input").put("detail", "Enter the code the service emailed you")
            .put("fields", new JSONArray().put(field("code", "Code from the email", false, "123456", "^[0-9]{6}$", "6 digits")));
          s.state = Extensions.State.CONNECTING;
          s.detail = "Waiting for the emailed code";
          return ok(view(s));
        }
        signIn(s, label);
        connected(s);
        tellLegacy(s);
        return ok(view(s));
      }
      case OAUTH2:
        return started(s, new JSONObject().put("kind", way.wire).put("state", "open_url").put("detail", "Choose your account and allow access")
          .put("fields", new JSONArray()).put("url", "https://auth.example.com/demo/authorize?state=demo" + Long.toHexString(now())), null);
      case EMBEDDED_WEB:
        // the page, and what the sign-in waits for from it: the cookie of that name, sent once with signin/input
        return started(s, new JSONObject().put("kind", way.wire).put("state", "open_url").put("detail", "Sign in in the page that opens")
          .put("fields", new JSONArray()).put("url", WEB_PAGE)
          .put("input", new JSONObject().put("name", WEB_COOKIE).put("label", "The page's sign-in").put("secret", true)), null);
      case DEVICE_LINK:
        return started(s, new JSONObject().put("kind", way.wire).put("state", "qr")
          .put("detail", "Scan the code with the app on your phone, or open the link there").put("fields", new JSONArray())
          .put("qr", DemoConnect.qrJson()).put("link", "chat://login?token=DemoLinkNotReal0042"), Extensions.LoginState.INPUT);
      default:
        return DemoConnect.error(400, "bad_request", title + " needs no sign-in.");
    }
  }

  private SecretsClient.Reply started (St s, JSONObject login, Extensions.LoginState next) throws JSONException {
    s.login = login;
    s.state = Extensions.State.CONNECTING;
    s.detail = "Signing in…";
    s.nextAt = now() + STEP_MS;
    s.next = next;
    return ok(view(s));
  }

  /** POST …/signin/input {values}: what a waiting sign-in asked for. */
  private SecretsClient.Reply input (St s, JSONObject b) throws JSONException {
    JSONObject values = b.optJSONObject("values");
    if (values == null) return DemoConnect.error(400, "bad_request", "values is {name: text}.");
    boolean asks = s.login != null && ("input".equals(s.login.optString("state")) || s.login.has("input") && "open_url".equals(s.login.optString("state"))
      && Extensions.AuthKind.of(s.login.optString("kind")) == Extensions.AuthKind.EMBEDDED_WEB);
    if (!asks) return DemoConnect.error(409, "wrong_state", "No sign-in is waiting for anything.");
    JSONArray fields = s.login.optJSONArray("fields");
    for (int i = 0; fields != null && i < fields.length(); i++) {
      Connect.Field f = Connect.field(fields.getJSONObject(i));
      if (f != null && !f.accepts(values.optString(f.name))) return DemoConnect.error(400, "bad_value", f.label + ": fill it in");
    }
    JSONObject asked = s.login.optJSONObject("input");
    if (asked != null && values.optString(asked.optString("name")).trim().isEmpty()) return DemoConnect.error(400, "bad_value", asked.optString("label") + ": fill it in");
    if (s.pendingLabel != null) {
      signIn(s, s.pendingLabel);
      s.pendingLabel = null;
    }
    connected(s);
    tellLegacy(s);
    return ok(view(s));
  }

  private SecretsClient.Reply remove (St s, String label) throws JSONException {
    int at = -1;
    for (int i = 0; i < s.accounts.length(); i++) if (s.accounts.getJSONObject(i).optString("label").equals(label)) at = i;
    if (at < 0) return DemoConnect.error(404, "unknown", "No such account");
    s.accounts.remove(at);
    if (s.accounts.length() == 0) {
      s.on = false;
      s.state = Extensions.State.OFF;
      s.detail = "";
    }
    return ok(view(s));
  }

  private SecretsClient.Reply run (St s, String id) throws JSONException {
    JSONArray runs = s.base.optJSONArray("runs");
    JSONObject run = null;
    for (int i = 0; runs != null && i < runs.length(); i++) if (id.equals(runs.getJSONObject(i).optString("id"))) run = runs.getJSONObject(i);
    if (run == null) return DemoConnect.error(404, "unknown", "No such run");
    if (Extensions.Role.of(run.optString("role")) == Extensions.Role.SIGNIN) return DemoConnect.error(400, "bad_request", "A sign-in run starts with the sign-in.");
    if (!s.on) return DemoConnect.error(409, "wrong_state", s.base.optString("title") + " is off: turn it on first.");
    s.lastRuns.put(id, new JSONObject().put("at", now() / 1000).put("ok", true));
    return ok(new JSONObject().put("ok", true).put("job", s.base.optString("id") + "-" + id));
  }

  private JSONObject signinOf (St s) throws JSONException {
    JSONObject v = view(s).getJSONObject("signin");
    return new JSONObject().put("ways", v.getJSONArray("ways")).put("login", v.opt("login"));
  }

  /** What the approval sheet shows of it, built from what it declares. */
  private static JSONObject summary (St s) throws JSONException {
    JSONArray stores = new JSONArray(), needs = new JSONArray();
    JSONArray st = s.base.optJSONArray("stores");
    for (int i = 0; st != null && i < st.length(); i++) stores.put(st.getJSONObject(i).optString("what"));
    JSONArray ways = s.base.getJSONObject("signin").optJSONArray("ways");
    for (int i = 0; ways != null && i < ways.length(); i++) {
      needs.put(new JSONObject().put("kind", ways.getJSONObject(i).optString("kind")).put("label", ways.getJSONObject(i).optString("label")));
    }
    return new JSONObject().put("fetches", new JSONArray()).put("domains", new JSONArray()).put("every", "").put("stores", stores)
      .put("needs", needs).put("script", JSONObject.NULL);
  }

  private static SecretsClient.Reply ok (JSONObject j) {
    return SecretsClient.Reply.json(200, j.toString());
  }

  private static JSONObject field (String name, String label, boolean secret, String placeholder, String pattern, String hint) throws JSONException {
    return new JSONObject().put("name", name).put("label", label).put("secret", secret).put("placeholder", placeholder).put("pattern", pattern).put("hint", hint);
  }

  // ---------------------------------------------------------------- one demo extension per kind (DemoConnect.everyKind)

  /** The demo's extension of sign-in kind [k]: what that kind's block needs, invented. */
  static JSONObject demoOf (Extensions.AuthKind k) throws JSONException {
    JSONArray ways = new JSONArray(), needs = new JSONArray(), actions = new JSONArray();
    String title, blurb;
    JSONArray steps = new JSONArray().put("This is the demo: nothing leaves the phone.");
    switch (k) {
      case NONE:
        title = "Demo: no sign-in";
        blurb = "Needs nothing: switch it on.";
        actions.put(Extensions.ON);
        break;
      case KEYS:
        title = "Demo: keys";
        blurb = "On once either of its keys is set in Settings ▸ Secrets.";
        needs.put(new JSONObject().put("key", DEMO_KEY).put("label", "Demo key"))
          .put(new JSONObject().put("key", DEMO_KEY_2).put("label", DemoSecrets.LABELS.get(DEMO_KEY_2)));
        ways.put(way(k, "Set its keys in Settings ▸ Secrets", steps, new JSONArray()).put("keys", new JSONArray().put(DEMO_KEY).put(DEMO_KEY_2)));
        break;
      case TOKEN:
        title = "Demo: a token";
        blurb = "Paste a token the service gave you.";
        ways.put(way(k, "Paste a token", steps, new JSONArray().put(field("token", "Token", true, "", "^[A-Za-z0-9_-]{20,200}$", "20 or more letters, digits, - and _"))));
        break;
      case FORM:
        title = "Demo: a sign-in form";
        blurb = "Sign in with an email and a password.";
        ways.put(way(k, "Sign in", steps, new JSONArray()
          .put(field("email", "Email", false, "you@example.com", "^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", "the email you sign in with"))
          .put(field("password", "Password", true, "", "", ""))));
        break;
      case OAUTH2:
        title = "Demo: sign in in the browser";
        blurb = "The browser opens the service's sign-in page.";
        ways.put(way(k, "Sign in with the demo service", steps, new JSONArray()));
        break;
      case DEVICE_LINK:
        title = "Demo: link as a device";
        blurb = "Scan a code with the app on your phone.";
        ways.put(way(k, "Link Suslik as a device", steps, new JSONArray()));
        break;
      default:
        title = "Demo: sign in in a web view";
        blurb = "Sign in in a page that keeps nothing afterwards.";
        // the page its web view opens and the cookie it waits for (as the server's embedded-web way)
        ways.put(way(k, "Sign in in a web view", steps, new JSONArray()).put("url", WEB_PAGE).put("cookie", WEB_COOKIE));
        break;
    }
    if (ways.length() > 0 && k != Extensions.AuthKind.KEYS) actions.put(Extensions.SIGNIN);
    return demo("demo-" + k.wire, title, blurb, k.ordinal(), needs, ways, actions);
  }

  /** The demo extensions: one per sign-in kind, and the oauth2 variant with the owner's own client (its guided setup). */
  static java.util.List<JSONObject> demos () throws JSONException {
    java.util.List<JSONObject> out = new java.util.ArrayList<>();
    for (Extensions.AuthKind k : Extensions.AuthKind.values()) if (k != Extensions.AuthKind.UNKNOWN) out.add(demoOf(k));
    JSONObject owner = way(Extensions.AuthKind.OAUTH2, "Set up your own client, then sign in", new JSONArray().put("Make your own client.").put("Give it to the server.").put("Sign in."), new JSONArray())
      .put("client", "owner").put("checks", new JSONArray().put(check("client", "Your client is saved on the server"))
        .put(check("redirects", "Its return address is on the client")).put(check("apis", "The service's APIs are turned on")));
    out.add(demo("demo-oauth2-owner", "Demo: your own client", "Guided: make your own client, then sign in.", Extensions.AuthKind.values().length,
      new JSONArray(), new JSONArray().put(owner), new JSONArray().put(Extensions.SIGNIN)));
    return out;
  }

  private static JSONObject demo (String id, String title, String blurb, int order, JSONArray needs, JSONArray ways, JSONArray actions) throws JSONException {
    // nothing signs in with no way in or with keys only, so there is no sign-in to keep
    JSONArray stores = new JSONArray();
    if (ways.length() > 0 && Extensions.AuthKind.of(ways.getJSONObject(0).getString("kind")) != Extensions.AuthKind.KEYS) {
      stores.put(new JSONObject().put("what", "The demo's sign-in").put("sealed", true));
    }
    return new JSONObject().put("id", id).put("title", title).put("blurb", blurb)
      .put("icon", new JSONObject().put("sf", "puzzlepiece").put("material", "extension")).put("source", "builtin").put("account", JSONObject.NULL)
      .put("order", 900 + order).put("facets", new JSONArray().put("runs").put("memory")).put("state", "off").put("detail", "").put("on", false)
      .put("needs", needs).put("signin", new JSONObject().put("ways", ways).put("login", JSONObject.NULL)).put("accounts", new JSONArray())
      .put("stores", stores)
      .put("runs", new JSONArray().put(new JSONObject().put("id", "sync").put("role", "sync").put("lastRun", JSONObject.NULL).put("next", JSONObject.NULL)))
      .put("memory", new JSONObject().put("source", id).put("on", false).put("episodes", 0).put("ready", 0))
      // as the server in step 1: backed up with everything else, no destination of its own
      .put("backup", new JSONObject().put("on", true).put("schedule", "daily").put("last", JSONObject.NULL).put("destinations", new JSONArray()))
      .put("reads", "Reads the demo service's sample data; changes nothing there.")
      .put("link", new JSONObject().put("title", "Open the demo service").put("url", "https://example.com/demo-service"))
      .put("settings", new JSONArray().put(new JSONObject().put("key", "DEMO_CITY").put("label", "City").put("type", "text").put("value", "")))
      .put("actions", actions);
  }

  private static JSONObject check (String name, String label) throws JSONException {
    return new JSONObject().put("name", name).put("label", label);
  }

  private static JSONObject way (Extensions.AuthKind k, String label, JSONArray steps, JSONArray fields) throws JSONException {
    return new JSONObject().put("kind", k.wire).put("label", label).put("steps", steps).put("fields", fields);
  }
}
