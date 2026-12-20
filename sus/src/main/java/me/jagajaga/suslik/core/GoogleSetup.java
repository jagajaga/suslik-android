/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The guided Google setup (Settings ▸ Connections ▸ Google; suslik docs/API.md "Google setup"): the server's
 * /api/v1/connect/google/setup read into plain objects, which steps the wizard shows for the way he chose, where it
 * opens, and the OAuth client read out of what he pastes or the JSON file Google gives. No Android here. The client's
 * secret passes through {@link Client} once, into the signed change; nothing here keeps or logs it.
 */
public final class GoogleSetup {
  private GoogleSetup () { }

  public static final String PATH = Connect.BASE + "/google/setup";
  public static final String CHECK = Connect.BASE + "/google/check";
  public static final String REDIRECTS = Connect.BASE + "/google/redirects";
  public static final String LOGIN = Connect.BASE + "/google/login";
  /** The signed change that saves the client (both halves, one confirmation). */
  public static final String OP_CLIENT = "google.client";
  /** Where the browser page after "Link account" sends him back. */
  public static final String RETURN_LINK = "suslik://settings/google-setup";

  /** The step before the server's: one account or several (only while no client is set and no way is chosen). */
  public static final String CHOOSE = "choose";
  public static final String PERSONAL = "personal";
  public static final String EXTERNAL = "external";

  /** What the wizard tells its caller when it closes. */
  public enum Result { DONE, SKIPPED }

  public static final class Redirect {
    public final String uri, state;
    public final boolean required;

    Redirect (String uri, boolean required, String state) {
      this.uri = uri;
      this.required = required;
      this.state = state;
    }
  }

  public static final class Account {
    public final String label, email;
    /** What Google granted; null when the account was linked before the server kept it. */
    public final List<String> parts;
    public final boolean actions, triage;
    public final long linkedAt, expiresAt;
    /** Google Drive: {@link #DRIVE_FULL}, {@link #DRIVE_READ} (an older read-only grant) or "" (none, or an older server). */
    public final String drive;

    Account (JSONObject j) {
      label = j.optString("label");
      email = j.optString("email");
      JSONArray p = j.optJSONArray("parts");
      parts = p == null ? null : strings(p);
      actions = j.optBoolean("actions");
      triage = j.optBoolean("triage");
      linkedAt = j.optLong("linkedAt");
      expiresAt = j.optLong("expiresAt");
      String d = j.isNull("drive") ? "" : j.optString("drive");
      drive = DRIVE_FULL.equals(d) || DRIVE_READ.equals(d) ? d : "";
    }

    public String name () {
      return email.isEmpty() ? label : email;
    }

    /** What Google was asked for is not known (linked before the server kept it): "Link again to see". */
    public boolean unknown () {
      return parts == null;
    }
  }

  /** One API's answer in the live check. */
  public static final class Api {
    public final String part, state, message, fixUrl;
    public final long count;

    Api (String part, JSONObject j) {
      this.part = part;
      state = j.optString("state", "failed");
      message = j.optString("message");
      fixUrl = j.optString("fixUrl");
      count = j.optLong("count");
    }

    public boolean ok () {
      return "ok".equals(state) || "skipped".equals(state);
    }
  }

  public static final class CheckedAccount {
    public final String label, email, tokenMessage;
    public final boolean tokenOk;
    public final List<Api> apis = new ArrayList<>();

    CheckedAccount (JSONObject j) {
      label = j.optString("label");
      email = j.optString("email");
      JSONObject t = j.optJSONObject("token");
      tokenOk = t != null && t.optBoolean("ok");
      tokenMessage = t == null ? "" : t.optString("message");
      JSONObject a = j.optJSONObject("apis");
      for (String part : PARTS) {
        JSONObject x = a == null ? null : a.optJSONObject(part);
        if (x != null) apis.add(new Api(part, x));
      }
    }

    public String name () {
      return email.isEmpty() ? label : email;
    }
  }

  public static final class Check {
    public final long at;
    public final boolean ok;
    public final List<CheckedAccount> accounts = new ArrayList<>();

    Check (JSONObject j) {
      at = j.optLong("at");
      ok = j.optBoolean("ok");
      for (JSONObject a : objects(j.optJSONArray("accounts"))) accounts.add(new CheckedAccount(a));
    }
  }

  /** The three parts Google is linked for, in the order the wizard shows them. */
  public static final List<String> PARTS = Collections.unmodifiableList(java.util.Arrays.asList("gmail", "calendar", "contacts"));

  public static final class State {
    /** How the client was set up ("" before). */
    public final String path;
    public final Map<String, List<String>> paths = new LinkedHashMap<>();
    public final Map<String, Boolean> done = new LinkedHashMap<>();
    public final Map<String, String> next = new LinkedHashMap<>();
    public final boolean finished, testing, clientSet;
    /** "server": Google's answer comes to the server; "app": to this phone's loopback address. */
    public final String via, clientType, project, labelPattern;
    public final List<Redirect> redirects = new ArrayList<>();
    public final Map<String, String> links = new LinkedHashMap<>();
    public final List<Account> accounts = new ArrayList<>();
    public final Check check;
    public final Connect.Login login;

    State (JSONObject j) {
      path = j.optString("path");
      JSONObject p = j.optJSONObject("paths");
      for (String way : new String[] {PERSONAL, EXTERNAL}) paths.put(way, p == null ? new ArrayList<>() : strings(p.optJSONArray(way)));
      JSONObject d = j.optJSONObject("done");
      if (d != null) for (java.util.Iterator<String> it = d.keys(); it.hasNext(); ) {
        String k = it.next();
        done.put(k, d.optBoolean(k));
      }
      JSONObject n = j.optJSONObject("next");
      if (n != null) for (String way : new String[] {PERSONAL, EXTERNAL}) next.put(way, n.optString(way));
      finished = j.optBoolean("finished");
      testing = j.optBoolean("testing");
      via = "server".equals(j.optString("via")) ? "server" : "app";
      clientType = "desktop".equals(j.optString("clientType")) ? "desktop" : "web";
      JSONObject c = j.optJSONObject("client");
      clientSet = c != null && c.optBoolean("set");
      project = c == null ? "" : c.optString("project");
      labelPattern = j.optString("labelPattern", Connect.LABEL.pattern());
      for (JSONObject r : objects(j.optJSONArray("redirectUris"))) {
        redirects.add(new Redirect(r.optString("uri"), r.optBoolean("required"), r.optString("state", "unknown")));
      }
      JSONObject l = j.optJSONObject("links");
      if (l != null) for (java.util.Iterator<String> it = l.keys(); it.hasNext(); ) {
        String k = it.next();
        String url = l.optString(k);
        if (Connect.openable(url)) links.put(k, url);
      }
      for (JSONObject a : objects(j.optJSONArray("accounts"))) accounts.add(new Account(a));
      JSONObject ch = j.optJSONObject("check");
      check = ch == null ? null : new Check(ch);
      JSONObject lo = j.optJSONObject("login");
      login = lo == null ? null : Connect.login(lo);
    }

    public boolean isDone (String step) {
      return Boolean.TRUE.equals(done.get(step));
    }

    /** The way he goes: the client's, else his choice ("" = not chosen yet: the wizard asks first). */
    public String way (String chosen) {
      if (PERSONAL.equals(path) || EXTERNAL.equals(path)) return path;
      if (PERSONAL.equals(chosen) || EXTERNAL.equals(chosen)) return chosen;
      // a client set elsewhere (Settings ▸ Secrets, the terminal): any number of accounts may be linked to it
      return clientSet ? EXTERNAL : "";
    }

    /** The steps the wizard shows for [way]; with no way yet, only the question. */
    public List<String> steps (String way) {
      List<String> s = paths.get(way);
      if (s == null || s.isEmpty()) return Collections.singletonList(CHOOSE);
      return s;
    }

    /** Where the wizard opens for [way]: the server's next step, or the question when there is no way yet. */
    public String start (String way) {
      List<String> s = steps(way);
      String n = next.get(way);
      return n != null && s.contains(n) ? n : s.get(0);
    }

    public Redirect requiredRedirect () {
      for (Redirect r : redirects) if (r.required) return r;
      return null;
    }

    /** The client is there but Google would refuse its answer: the required redirect URI is not on the client. */
    public boolean redirectMissing () {
      Redirect r = requiredRedirect();
      return clientSet && r != null && "missing".equals(r.state);
    }

    public String link (String key) {
      String u = links.get(key);
      return u == null ? "" : u;
    }
  }

  public static State state (JSONObject j) {
    return j == null ? null : new State(j);
  }

  // ---------------------------------------------------------------- the client he pastes or picks

  public static final Pattern CLIENT_ID = Pattern.compile("^[0-9]{4,20}-[a-z0-9]{6,64}\\.apps\\.googleusercontent\\.com$");

  /** An OAuth client: its ID, its secret, and its kind ("web", "desktop" or "" when unknown). */
  public static final class Client {
    public final String id, secret, type;

    public Client (String id, String secret, String type) {
      this.id = id == null ? "" : id.trim();
      this.secret = secret == null ? "" : secret.trim();
      this.type = type == null ? "" : type;
    }

    /** What is wrong with it in words, or null when it may be sent. */
    public String problem () {
      if (id.isEmpty()) return "no_id";
      if (!CLIENT_ID.matcher(id).matches()) return id.startsWith("1//") || id.startsWith("ya29.") ? "token" : "bad_id";
      if (secret.isEmpty()) return "no_secret";
      if (secret.endsWith(".apps.googleusercontent.com")) return "id_as_secret";
      if (secret.startsWith("1//") || secret.startsWith("ya29.")) return "token";
      if (!secret.matches("[\\x21-\\x7e]{8,200}")) return "bad_secret";
      return null;
    }

    /** The signed change's arguments. */
    public JSONObject args (String path) throws JSONException {
      JSONObject a = new JSONObject().put("clientId", id).put("clientSecret", secret);
      if (!type.isEmpty()) a.put("type", type);
      if (PERSONAL.equals(path) || EXTERNAL.equals(path)) a.put("path", path);
      return a;
    }
  }

  /**
   * The client out of the JSON file Google offers when a client is made ({"web": {...}} or {"installed": {...}} with
   * client_id and client_secret), or null when the text is not such a file.
   */
  public static Client fromJson (String text) {
    if (text == null || text.length() > 64_000) return null;
    try {
      JSONObject j = new JSONObject(text.trim());
      for (String kind : new String[] {"web", "installed"}) {
        JSONObject c = j.optJSONObject(kind);
        if (c != null && !c.optString("client_id").isEmpty()) {
          return new Client(c.optString("client_id"), c.optString("client_secret"), "web".equals(kind) ? "web" : "desktop");
        }
      }
    } catch (JSONException ignored) {
      // not the file
    }
    return null;
  }

  /** The client ID's project number (what the console's ?project= takes), or "". */
  public static String project (String clientId) {
    if (clientId == null || !CLIENT_ID.matcher(clientId.trim()).matches()) return "";
    return clientId.trim().substring(0, clientId.trim().indexOf('-'));
  }

  // ---------------------------------------------------------------- linking

  /** The body of "Link account": through the server (or this phone's loopback address), with what he ticked. */
  public static JSONObject linkBody (String label, String via, String redirectUri, List<String> parts, boolean actions, boolean triage) throws JSONException {
    JSONObject b = new JSONObject().put("label", label);
    if ("server".equals(via)) b.put("via", "server");
    else b.put("redirectUri", redirectUri);
    JSONArray p = new JSONArray();
    for (String part : PARTS) if (parts.contains(part)) p.put(part);
    b.put("parts", p).put("actions", actions).put("triage", triage && parts.contains("gmail"));
    return b;
  }

  /** A reused nickname follows its stored permissions. New-account defaults never change an existing grant. */
  public static JSONObject wizardBody (List<Account> accounts, String label, String via, String redirectUri,
                                       List<String> parts, boolean actions, boolean triage, boolean drive) throws JSONException {
    for (Account account : accounts) {
      if (account.label.equals(label)) return relinkBody(account, "again", true, via, redirectUri);
    }
    return linkBody(label, via, redirectUri, parts, actions, triage).put("drive", drive);
  }

  /** A nickname not taken yet: personal, then work, then account2, account3… */
  public static String freeLabel (List<Account> accounts) {
    List<String> taken = new ArrayList<>();
    for (Account a : accounts) taken.add(a.label);
    if (!taken.contains("personal")) return "personal";
    if (!taken.contains("work")) return "work";
    for (int i = 2; ; i++) if (!taken.contains("account" + i)) return "account" + i;
  }

  // ---------------------------------------------------------------- one account's accesses (add and remove)

  public static final String DRIVE_FULL = "full", DRIVE_READ = "read";
  /** Google Drive is its own extension: its sign-in and its accounts. */
  public static final String DRIVE_SIGNIN = Connect.BASE + "/ext/google-drive/signin";

  public static String driveAccount (String label) {
    return Connect.BASE + "/ext/google-drive/accounts/" + label;
  }

  /** The accesses one account shows, in this order. */
  public static final String CALENDAR = "calendar", CONTACTS = "contacts", GMAIL = "gmail", ACTIONS = "actions", TRIAGE = "triage", DRIVE = "drive";
  public static final List<String> ACCESSES = Collections.unmodifiableList(java.util.Arrays.asList(CALENDAR, CONTACTS, GMAIL, ACTIONS, TRIAGE, DRIVE));

  /** One access of one account: on, off or unknown, and whether it may be removed (and why not). */
  public static final class Access {
    public final String key;
    /** null: not known (the account was linked before the server kept what it asked for). */
    public final Boolean on;
    /** Drive with the older read-only grant: "Allow full access" adds the rest. */
    public final boolean readOnly;
    /** Why Remove is refused, or null when it may be removed. */
    public final String keep;

    Access (String key, Boolean on, boolean readOnly, String keep) {
      this.key = key;
      this.on = on;
      this.readOnly = readOnly;
      this.keep = keep;
    }
  }

  /** The words for an access (the bug where every unknown part read "Contacts" is gone: an unknown key is itself). */
  public static String accessName (String key) {
    switch (key) {
      case CALENDAR: return "Calendar";
      case CONTACTS: return "Contacts";
      case GMAIL: return "Gmail read";
      case ACTIONS: return "Gmail drafts and events";
      case TRIAGE: return "Archive and mark read";
      case DRIVE: return "Google Drive";
      default: return key;
    }
  }

  public static List<Access> accesses (Account a) {
    List<Access> out = new ArrayList<>();
    for (String key : ACCESSES) {
      if (DRIVE.equals(key)) {
        // Drive is known on its own (its extension's accounts), even for an account linked before parts were kept
        out.add(new Access(key, !a.drive.isEmpty(), DRIVE_READ.equals(a.drive), null));
      } else if (a.unknown()) {
        out.add(new Access(key, null, false, null));
      } else if (TRIAGE.equals(key)) {
        out.add(new Access(key, a.triage && a.parts.contains(GMAIL), false, null));
      } else if (ACTIONS.equals(key)) {
        out.add(new Access(key, a.actions, false, null));
      } else {
        boolean on = a.parts.contains(key);
        int left = 0;
        for (String p : PARTS) if (a.parts.contains(p)) left++;
        out.add(new Access(key, on, false, on && left <= 1
          ? "Google links an account for at least one of Gmail, Calendar and Contacts. To stop using this account, unlink it." : null));
      }
    }
    return out;
  }

  /**
   * The link body that asks Google again for [a] with [key] added or removed: linking again asks exactly what is sent,
   * so removing is linking again without it. Drive is not in it (the server keeps full Drive unless told otherwise).
   * Null for Drive (its own sign-in and removal) or a removal that is refused.
   */
  public static JSONObject relinkBody (Account a, String key, boolean add, String via, String redirectUri) throws JSONException {
    if (DRIVE.equals(key)) return null;
    List<String> parts = new ArrayList<>(a.unknown() ? PARTS : a.parts);
    boolean actions = a.actions, triage = a.triage;
    if (ACTIONS.equals(key)) actions = add;
    else if (TRIAGE.equals(key)) {
      triage = add;
      if (add && !parts.contains(GMAIL)) parts.add(GMAIL);
    } else if (PARTS.contains(key)) {
      if (add) { if (!parts.contains(key)) parts.add(key); }
      else {
        parts.remove(key);
        boolean any = false;
        for (String p : PARTS) any |= parts.contains(p);
        if (!any) return null;
      }
    } else if (!"again".equals(key)) return null;
    return linkBody(a.label, via, redirectUri, parts, actions, triage);
  }

  // ---------------------------------------------------------------- small helpers

  static List<String> strings (JSONArray a) {
    List<String> out = new ArrayList<>();
    if (a != null) for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
    return out;
  }

  static List<JSONObject> objects (JSONArray a) {
    List<JSONObject> out = new ArrayList<>();
    if (a != null) for (int i = 0; i < a.length(); i++) {
      JSONObject o = a.optJSONObject(i);
      if (o != null) out.add(o);
    }
    return out;
  }
}
