/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Copies of the backup (suslik docs/API.md "Copy", "CopyLogin"): each one of his add-ons made by the `backup-copy`
 * recipe. GET /api/v1/connect lists a copy twice, as an add-on row (more.connectors[], `addon.recipe`) and in
 * `backup.copies[]` with what its setup needs; the two are joined by id. What the add-on sheet's setup block and the
 * Backups page's Copies section show, which buttons they offer in each state, what Pause sends (signed: pausing a copy
 * lowers protection), the device's catch of rclone's sign-in redirect ([Catch]), and the proposal "Add a copy" sends.
 * No Android here: the app draws and sends, this decides.
 */
// feature: settings.backups
public final class BackupCopies {
  private BackupCopies () { }

  public static final String RECIPE = "backup-copy";
  public static final String BASE = "/api/v1/connect/backup/copies/";
  public static final String PROPOSALS = "/api/v1/connect/proposals";
  /** rclone's redirect port: its own client's address is http://localhost:53682/, so the device listens exactly there. */
  public static final int PORT = 53682;
  /** How often the sheet asks again while a sign-in or a check runs (ms), and for how long at most. */
  public static final long POLL_MS = 3_000L, POLL_FOR_MS = 120_000L;
  /** Said instead of opening the browser when the port can't be held on both loopback addresses. */
  public static final String PORT_TAKEN = "Another app on this device is using the port the sign-in needs. Sign in from your other device.";
  /** The page the browser shows once the device caught the redirect. */
  public static final String DONE = "Done. Go back to Suslik.";
  /** The paste fallback's row. */
  public static final String PASTE = "Didn't come back? Paste the address your browser shows";

  public static String path (String id) {
    return BASE + id;
  }

  // ---------------------------------------------------------------- what the server sends

  /** CopyLogin: the provider's consent page, the addresses to listen on, the field to paste into. */
  public static final class Login {
    public final String url, detail, inputName, inputLabel;
    public final List<String> catches;

    Login (String url, String detail, List<String> catches, String inputName, String inputLabel) {
      this.url = url;
      this.detail = detail;
      this.catches = catches;
      this.inputName = inputName;
      this.inputLabel = inputLabel;
    }

    /** The sign-in's own state, from the consent page's address: the only one a caught redirect may carry. */
    public String state () {
      return Connect.query(url, "state");
    }
  }

  public static final class Copy {
    public final String id, kind, title, label, place, account, madeBy, state, detail, head, grant;
    /** The last copy: when (epoch s, 0: none) and whether it worked. */
    public final long lastRunAt;
    public final boolean lastRunOk;
    /** Epoch s; 0: none. runningSince: -1 when nothing runs, 0 when it runs since a time not said. */
    public final long lastOk, runningSince, copyNowAfter;
    /** null: no sign-in under way (or nothing to sign in to). */
    public final Login login;
    public final List<String> actions, signed;

    Copy (String id, String kind, String title, String label, String place, String account, String madeBy, String state, String detail,
          long lastRunAt, boolean lastRunOk, long lastOk, long runningSince, long copyNowAfter, Login login, String head, String grant,
          List<String> actions, List<String> signed) {
      this.id = id;
      this.kind = kind;
      this.title = title;
      this.label = label;
      this.place = place;
      this.account = account;
      this.madeBy = madeBy;
      this.state = state;
      this.detail = detail;
      this.lastRunAt = lastRunAt;
      this.lastRunOk = lastRunOk;
      this.lastOk = lastOk;
      this.runningSince = runningSince;
      this.copyNowAfter = copyNowAfter;
      this.login = login;
      this.head = head;
      this.grant = grant;
      this.actions = actions;
      this.signed = signed;
    }

    public boolean can (String action) {
      return actions.contains(action);
    }

    /** A sign-in or a check is under way: the sheet shows its progress and asks again every [POLL_MS]. */
    public boolean moving () {
      return "signing_in".equals(state) || "checking".equals(state);
    }
  }

  public static final class Kind {
    public final String kind, title;

    Kind (String kind, String title) {
      this.kind = kind;
      this.title = title;
    }
  }

  static final List<String> STATES = java.util.Arrays.asList("needs_signin", "signing_in", "checking", "ready", "refused", "on", "failed", "paused");

  /** One Copy; null when it is not one (no id of the copies' form, or a state this app does not know). */
  public static Copy copy (Object o) {
    if (!(o instanceof JSONObject)) return null;
    JSONObject j = (JSONObject) o;
    String id = str(j, "id");
    if (!id.matches("^my-copy-[a-z]+(-[2-9])?$") || !STATES.contains(str(j, "state"))) return null;
    JSONObject run = j.optJSONObject("lastRun");
    JSONObject running = j.optJSONObject("running");
    JSONObject signin = j.optJSONObject("signin");
    JSONObject l = signin == null ? null : signin.optJSONObject("login");
    Login login = null;
    if (l != null && Secrets.openable(str(l, "url"))) {
      JSONObject in = l.optJSONObject("input");
      login = new Login(str(l, "url"), str(l, "detail"), strings(l.optJSONArray("catch")), in == null ? "redirect" : str(in, "name"),
        in == null ? "" : str(in, "label"));
    }
    String title = str(j, "title").isEmpty() ? id : str(j, "title");
    return new Copy(id, str(j, "kind"), title, str(j, "label").isEmpty() ? title : str(j, "label"), str(j, "place"), str(j, "account"),
      str(j, "madeBy"), str(j, "state"), str(j, "detail"), run == null ? 0 : Math.max(0, run.optLong("at", 0)), run != null && run.optBoolean("ok", false),
      seconds(j, "lastOk"), running == null ? -1 : seconds(running, "since"), seconds(j, "copyNowAfter"), login, str(j, "head"), str(j, "grant"),
      Collections.unmodifiableList(strings(j.optJSONArray("actions"))), Collections.unmodifiableList(strings(j.optJSONArray("signed"))));
  }

  public static List<Copy> copies (JSONArray a) {
    List<Copy> out = new ArrayList<>();
    for (int i = 0; a != null && i < a.length(); i++) {
      Copy c = copy(a.opt(i));
      if (c != null) out.add(c);
    }
    return Collections.unmodifiableList(out);
  }

  public static List<Kind> kinds (JSONArray a) {
    List<Kind> out = new ArrayList<>();
    for (int i = 0; a != null && i < a.length(); i++) {
      JSONObject k = a.optJSONObject(i);
      if (k != null && str(k, "kind").matches("^[a-z]{1,20}$") && !str(k, "title").isEmpty()) out.add(new Kind(str(k, "kind"), str(k, "title")));
    }
    return Collections.unmodifiableList(out);
  }

  // ---------------------------------------------------------------- the add-on and its copy

  /** The add-on is a copy of the backup (the backup-copy recipe runs it). */
  public static boolean isCopy (Connect.Connector c) {
    return c != null && c.addon != null && RECIPE.equals(c.addon.recipe);
  }

  /** The copy of the add-on [id], from the backup summary; null when the server sends none. */
  public static Copy of (Extensions.BackupSummary b, String id) {
    if (b == null || id == null) return null;
    for (Copy c : b.copies) if (c.id.equals(id)) return c;
    return null;
  }

  /** The sheet's Status line for a copy: where it stands in a few words (its sentence comes in the setup block). */
  public static String status (Copy c) {
    switch (c.state) {
      case "needs_signin": return "Needs your sign-in";
      case "signing_in": return "Signing in";
      case "checking": return "Checking " + c.title;
      case "ready": return "Ready to turn on";
      case "refused": return "Can't copy there";
      case "on": return c.runningSince >= 0 ? "Copying now" : "On";
      case "failed": return "The last copy failed";
      default: return "Paused";
    }
  }

  /** The tone of a copy, as its row and Status icon show it. */
  public static Connect.Tone tone (Copy c) {
    switch (c.state) {
      case "on": return Connect.Tone.CONNECTED;
      case "refused":
      case "failed": return Connect.Tone.FAILED;
      case "signing_in":
      case "checking":
      case "needs_signin":
      case "ready": return Connect.Tone.MOVING;   // under way, or waiting for him (the row's "waiting", a clock)
      default: return Connect.Tone.OFF;
    }
  }

  /** It waits for him (sign in, turn it on): the Status row shows the clock Connections shows for "waiting", not a pause. */
  public static boolean waitsForYou (Copy c) {
    return "needs_signin".equals(c.state) || "ready".equals(c.state);
  }

  /** "Copied 4:52" today, "Copied 6 Dec, 4:52" before; "The last copy failed 4:52"; "" before the first. */
  public static String lastCopy (Copy c, long now, When.Style s) {
    if (c.lastRunAt <= 0) return "";
    return (c.lastRunOk ? "Copied " : "Failed ") + When.when(c.lastRunAt, now, s) + " · " + When.ago(c.lastRunAt, now);
  }

  /** The Backups page's line under a copy's label: its last copy when it is on and worked, else its sentence. */
  public static String line (Copy c, long now, When.Style s) {
    if (c.runningSince >= 0 && ("on".equals(c.state) || "failed".equals(c.state))) return "Copying now";
    if ("on".equals(c.state) && c.lastRunAt > 0 && c.lastRunOk) return "Copied " + When.when(c.lastRunAt, now, s);
    return c.detail.isEmpty() ? status(c) : c.detail;
  }

  /** The Backups page's colour of that line. */
  public static BackupPage.Tone pageTone (Copy c) {
    switch (tone(c)) {
      case CONNECTED: return BackupPage.Tone.GOOD;
      case FAILED: return BackupPage.Tone.BAD;
      default: return BackupPage.Tone.NEUTRAL;
    }
  }

  // ---------------------------------------------------------------- the setup block on the add-on sheet

  public enum Button { SIGN_IN, CANCEL_SIGN_IN, TURN_ON, COPY_NOW }

  /** One row of the block: a name small under its text, red when it reports a failure. */
  public static final class Row {
    public final String name, text;
    public final boolean red;

    Row (String name, String text, boolean red) {
      this.name = name;
      this.text = text;
      this.red = red;
    }
  }

  /** What the block shows for a copy in its state. */
  public static final class Block {
    /** Where it goes, the account (in full), the last copy. */
    public final List<Row> rows;
    /** The state's sentence, as the server wrote it; red for a refusal or a failed copy. */
    public final String detail;
    public final boolean detailRed;
    /** What the provider is about to grant rclone, said before the sign-in starts; "". */
    public final String grant;
    /** A sign-in or a check runs: its progress is shown and the sheet asks again. */
    public final boolean progress;
    public final List<Button> buttons;
    /** The paste fallback is offered (a sign-in waits for the browser). */
    public final boolean paste;
    /** Copy now may be tapped now ([buttons] has it); else when it may, "You can copy again after 5:52." */
    public final boolean copyNowEnabled;
    public final String copyNowNote;

    Block (List<Row> rows, String detail, boolean detailRed, String grant, boolean progress, List<Button> buttons, boolean paste,
           boolean copyNowEnabled, String copyNowNote) {
      this.rows = Collections.unmodifiableList(rows);
      this.detail = detail;
      this.detailRed = detailRed;
      this.grant = grant;
      this.progress = progress;
      this.buttons = Collections.unmodifiableList(buttons);
      this.paste = paste;
      this.copyNowEnabled = copyNowEnabled;
      this.copyNowNote = copyNowNote;
    }
  }

  public static Block block (Copy c, long now, When.Style s) {
    List<Row> rows = new ArrayList<>();
    if (!c.place.isEmpty()) rows.add(new Row("Where", c.place, false));
    if (!c.account.isEmpty()) rows.add(new Row("Account", c.account, false));
    String last = lastCopy(c, now, s);
    if (!last.isEmpty()) rows.add(new Row("Last copy", last, !c.lastRunOk));
    List<Button> buttons = new ArrayList<>();
    String grant = "";
    boolean paste = false, enabled = false;
    String note = "";
    switch (c.state) {
      case "needs_signin":
        grant = c.grant;
        if (c.can("signin")) buttons.add(Button.SIGN_IN);
        break;
      case "signing_in":
        buttons.add(Button.CANCEL_SIGN_IN);
        paste = c.login != null;
        break;
      case "ready":
        if (c.can("on")) buttons.add(Button.TURN_ON);
        break;
      case "refused":
        if (c.can("signin")) buttons.add(Button.SIGN_IN);
        break;
      case "on":
      case "failed":
        if (c.can("now")) {
          buttons.add(Button.COPY_NOW);
          boolean running = c.runningSince >= 0;
          enabled = !running && c.copyNowAfter <= now;
          if (running) note = "A copy is running now.";
          else if (c.copyNowAfter > now) note = "You can copy again after " + When.time(c.copyNowAfter, s) + ".";
        }
        break;
      default:
        break;
    }
    boolean red = "refused".equals(c.state) || "failed".equals(c.state);
    return new Block(rows, c.detail, red, grant, c.moving(), buttons, paste, enabled, note);
  }

  /** The sign-in button: "Sign in to Dropbox", or "Sign in again" after a refusal. */
  public static String signInLabel (Copy c) {
    return "refused".equals(c.state) ? "Sign in again" : "Sign in to " + c.title;
  }

  /** What the sheet says after Copy now: [status] 202 started; else the refusal's [code], with when it may start again. */
  public static String afterCopyNow (int status, String code, String message, Copy c, long retryAfterSec, long now, When.Style s) {
    if (status == 202) return "Copy started. The result shows here when it's done.";
    if ("running".equals(code)) return "A backup or another copy is running now. Try again when it's done.";
    if ("too_soon".equals(code)) {
      long after = c != null && c.copyNowAfter > now ? c.copyNowAfter : retryAfterSec > 0 ? now + retryAfterSec : 0;
      return after > 0 ? "Try again after " + When.time(after, s) + "." : "Try again later.";
    }
    if ("off".equals(code)) return "The copy is not on.";
    return message == null || message.isEmpty() ? "The copy didn't start. Try again later." : message;
  }

  // ---------------------------------------------------------------- Pause, Resume, Turn on, Remove

  /** A change the sheet sends: signed through Secrets' changes ([op] set), or a plain request ([method], [path]). */
  public static final class Request {
    public final String op, method, path;
    public final JSONObject body;

    Request (String op, String method, String path, JSONObject body) {
      this.op = op;
      this.method = method;
      this.path = path;
      this.body = body;
    }

    public boolean signed () {
      return op != null;
    }
  }

  /**
   * Pause on a copy's add-on sheet: the signed backup.copy.pause {id}. Never the add-on's unsigned PUT more/:id
   * {on:false}: pausing a copy lowers protection, and the server refuses that with 400 signed_required.
   */
  public static Request pause (String id) {
    return new Request("backup.copy.pause", null, null, obj("id", id));
  }

  /** Resume (only from paused): unsigned, PUT …/backup/copies/:id {on: true}. */
  public static Request resume (String id) {
    return new Request(null, "PUT", path(id), obj("on", true));
  }

  /** Turn on: the signed backup.copy.on {id, head}, the head as the sheet showed it (ready); null without one. */
  public static Request turnOn (Copy c) {
    if (c == null || !"ready".equals(c.state) || c.head.isEmpty()) return null;
    try {
      return new Request("backup.copy.on", null, null, new JSONObject().put("id", c.id).put("head", c.head));
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Remove's question: the add-on goes; what is already in the place stays there. */
  public static String removeNote (String title) {
    return "The copy already in " + title + " stays there; delete it there if you want it gone.";
  }

  // ---------------------------------------------------------------- the sign-in's redirect

  /** The body POST …/signin/input takes: {values: {redirect: <the address>}}. */
  public static JSONObject inputBody (String redirect) {
    try {
      return new JSONObject().put("values", new JSONObject().put("redirect", redirect));
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * The address rclone's listener would have got, rebuilt from what reached the device: its own redirect address with
   * the host the request came to (localhost or 127.0.0.1; [hostHeader] "localhost:53682"), and the query as it came.
   */
  public static String redirect (String hostHeader, String query) {
    String host = hostHeader == null ? "" : hostHeader.trim().toLowerCase(Locale.ROOT);
    String name = host.startsWith("127.0.0.1") ? "127.0.0.1" : "localhost";
    return "http://" + name + ":" + PORT + "/?" + query;
  }

  /**
   * The query of a request line ("GET /?state=…&code=… HTTP/1.1") when it is the sign-in's answer: a GET of "/" whose
   * state is [expected] and that carries a code or an error. null for anything else (a favicon, another state, no state
   * expected): it is answered and ignored, and never sent on.
   */
  public static String caught (String requestLine, String expected) {
    if (requestLine == null || expected == null || expected.isEmpty()) return null;
    String[] p = requestLine.trim().split(" ");
    if (p.length < 2 || !"GET".equals(p[0])) return null;
    String target = p[1];
    int q = target.indexOf('?');
    if (q < 0 || !"/".equals(target.substring(0, q))) return null;
    if (!expected.equals(Connect.query(target, "state"))) return null;
    if (Connect.query(target, "code").isEmpty() && Connect.query(target, "error").isEmpty()) return null;
    return target.substring(q + 1);
  }

  // ---------------------------------------------------------------- Add a copy

  /** The id of a new copy of [kind]: the first of my-copy-<kind>, -2 … -4 not taken by [taken]; null when all are. */
  public static String newId (String kind, Collection<String> taken) {
    String base = "my-copy-" + kind;
    if (!taken.contains(base)) return base;
    for (int n = 2; n <= 4; n++) if (!taken.contains(base + "-" + n)) return base + "-" + n;
    return null;
  }

  /** POST /api/v1/connect/proposals' body for a new copy: the backup-copy recipe's description (the definition as JSON). */
  public static JSONObject proposal (String id, Kind k) {
    try {
      JSONObject def = new JSONObject().put("id", id).put("version", 1).put("title", "Copy of my backups in " + k.title)
        .put("blurb", "Copies the encrypted backup to " + k.title + " after every nightly backup.")
        .put("addon", new JSONObject().put("recipe", RECIPE)
          .put("with", new JSONObject().put("kind", k.kind).put("folder", "Suslik backup copy"))
          .put("schedule", new JSONObject().put("after", "backup"))
          .put("outputs", new JSONArray().put(new JSONObject().put("backupCopy", new JSONObject()))));
      return new JSONObject().put("definition", def);
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  // ---------------------------------------------------------------- helpers

  private static JSONObject obj (String key, Object value) {
    try {
      return new JSONObject().put(key, value);
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  private static long seconds (JSONObject j, String key) {
    return j == null || j.isNull(key) ? 0 : Math.max(0, j.optLong(key, 0));
  }

  private static String str (JSONObject j, String key) {
    if (j == null || j.isNull(key)) return "";
    return j.optString(key, "");
  }

  private static List<String> strings (JSONArray a) {
    List<String> out = new ArrayList<>();
    for (int i = 0; a != null && i < a.length(); i++) {
      String s = a.optString(i, "");
      if (!s.isEmpty()) out.add(s);
    }
    return out;
  }
}
