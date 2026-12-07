/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The demo server's copies of the backup (BackupCopies), as scripts/copies_page.py and the backup-copy recipe answer
 * them: Dropbox on, copied this morning at 4:52; Google Drive made by the assistant, waiting for its sign-in. Each is
 * an add-on row of Connections too. The sign-in finishes from here with no network: the consent page's address is
 * invented, the app's demo browser calls the device's own catch, and the check passes three seconds later. Every
 * account, state and head is invented.
 */
// feature: settings.backups
public final class DemoCopies {
  public static final DemoCopies INSTANCE = new DemoCopies();

  static final String DROPBOX = "my-copy-dropbox", DRIVE = "my-copy-drive";
  static final String ACCOUNT = "jane.doe@example.org";
  static final long CHECK_MS = 3000, COPY_MS = 20_000;
  static final String[] ORDINALS = {"Second", "Third", "Fourth", "Fifth"};
  private static final Pattern ROUTE = Pattern.compile("^/api/v1/connect/backup/copies/(my-copy-[a-z]+(?:-[2-9])?)(/signin|/signin/input|/now)?$");

  /** One copy's record, as the server keeps it. */
  private static final class Rec {
    final String id, kind, title, madeBy;
    /** new, on, paused */
    String state;
    String account = "";
    /** Signed in: the demo's rclone section exists. */
    boolean signedIn;
    /** The sign-in under way: its state (the consent page's), or "" */
    String signin = "";
    /** When the check started (ms), 0: none; checked: it passed (ready). */
    long checkingSince;
    boolean checked;
    long lastRunAt;
    boolean lastRunOk;
    long runningUntil, nowAt;

    Rec (String id, String kind, String title, String madeBy) {
      this.id = id;
      this.kind = kind;
      this.title = title;
      this.madeBy = madeBy;
    }
  }

  private final Map<String, Rec> recs = new LinkedHashMap<>();
  private int signins;

  private DemoCopies () {
    reset();
  }

  private static long nowMs () {
    return DemoConnect.clock.getAsLong();
  }

  /** The most recent 4:52 on the phone's clock at or before now (epoch s): this morning's copy. */
  static long lastFourFiftyTwo () {
    ZonedDateTime t = Instant.ofEpochMilli(nowMs()).atZone(ZoneId.systemDefault());
    ZonedDateTime at = t.toLocalDate().atTime(4, 52).atZone(t.getZone());
    if (at.isAfter(t)) at = at.minusDays(1);
    return at.toEpochSecond();
  }

  public synchronized void reset () {
    recs.clear();
    Rec d = new Rec(DROPBOX, "dropbox", "Dropbox", "app");
    d.state = "on";
    d.account = ACCOUNT;
    d.signedIn = true;
    d.checked = true;
    d.lastRunAt = lastFourFiftyTwo();
    d.lastRunOk = true;
    recs.put(d.id, d);
    Rec g = new Rec(DRIVE, "drive", "Google Drive", "assistant");
    g.state = "new";
    recs.put(g.id, g);
    signins = 0;
  }

  public synchronized boolean has (String id) {
    return recs.containsKey(id);
  }

  public synchronized List<String> ids () {
    return new ArrayList<>(recs.keySet());
  }

  /** A copy the owner approved on the add-on sheet ("Add a copy"): new, waiting for its sign-in. */
  synchronized void add (String id, String kind, String title) {
    if (recs.containsKey(id) || recs.size() >= 4) return;
    Rec r = new Rec(id, kind, title, "app");
    r.state = "new";
    recs.put(id, r);
  }

  private void settle () {
    long t = nowMs();
    for (Rec r : recs.values()) {
      if (r.checkingSince > 0 && t - r.checkingSince >= CHECK_MS) {
        r.checkingSince = 0;
        r.checked = true;
        r.account = ACCOUNT;
      }
      if (r.runningUntil > 0 && t >= r.runningUntil) {
        r.runningUntil = 0;
        r.lastRunAt = t / 1000;
        r.lastRunOk = true;
      }
    }
  }

  private static final String GRANT_DROPBOX = "Dropbox will ask you to allow rclone, the copying tool Suslik uses. It gets access to your whole "
    + "Dropbox; Suslik only writes its copy into the folder below.";
  private static final String GRANT_DRIVE = "Google will ask you to allow rclone, the copying tool Suslik uses. It gets access only to the files "
    + "it makes in your Drive.";

  /** The demo's consent pages: invented addresses on the providers' own hosts and paths (never opened in the demo). */
  private static String consent (Rec r) {
    return "dropbox".equals(r.kind)
      ? "https://www.dropbox.com/oauth2/authorize?client_id=demo&response_type=code&redirect_uri=http%3A%2F%2Flocalhost%3A53682%2F&state=" + r.signin
      : "https://accounts.google.com/o/oauth2/auth?client_id=demo&response_type=code&redirect_uri=http%3A%2F%2Flocalhost%3A53682%2F&state=" + r.signin;
  }

  /** The head backup.copy.on signs while it is ready: invented, but it changes with every sign-in as the server's does. */
  private String head (Rec r) {
    return DemoConnect.digest(r.id + "|" + r.account + "|" + signins).substring(0, 12);
  }

  /** Copy, as GET …/copies/:id answers it. */
  private JSONObject view (Rec r, int index) throws JSONException {
    long now = nowMs() / 1000;
    String state, detail;
    JSONArray actions;
    JSONObject login = null;
    if ("on".equals(r.state)) {
      state = r.lastRunAt > 0 && !r.lastRunOk ? "failed" : "on";
      detail = r.lastRunAt > 0 ? "Copied every night after the backup." : "On: the first copy starts now.";
      actions = arr("now", "pause", "remove");
    } else if ("paused".equals(r.state)) {
      state = "paused";
      detail = "Paused: no copy is made until you resume it.";
      actions = arr("resume", "remove");
    } else if (!r.signin.isEmpty()) {
      state = "signing_in";
      detail = "Allow it in your browser, then come back to Suslik.";
      login = new JSONObject().put("kind", "oauth2").put("state", "open_url").put("detail", detail).put("url", consent(r))
        .put("catch", arr("http://localhost:53682/", "http://127.0.0.1:53682/"))
        .put("input", new JSONObject().put("name", "redirect").put("label", "The address your browser shows after you allow it").put("secret", true));
      actions = arr("signin", "remove");
    } else if (r.checkingSince > 0) {
      state = "checking";
      detail = "Checking " + r.title + ": the account and the folder.";
      actions = arr("remove");
    } else if (!r.signedIn) {
      state = "needs_signin";
      detail = "Not on yet: sign in to " + r.title + ", then turn it on.";
      actions = arr("signin", "remove");
    } else {
      state = "ready";
      detail = "The folder is empty: the first copy uploads the whole backup.";
      actions = arr("on", "signin", "remove");
    }
    JSONArray signed = new JSONArray();
    for (int i = 0; i < actions.length(); i++) if ("on".equals(actions.getString(i)) || "pause".equals(actions.getString(i))) signed.put(actions.getString(i));
    long nowAfter = r.nowAt > 0 && r.nowAt + 3600 > now ? r.nowAt + 3600 : 0;
    return new JSONObject().put("id", r.id).put("kind", r.kind).put("title", r.title)
      .put("label", ORDINALS[Math.min(index, ORDINALS.length - 1)] + " copy: " + r.title)
      .put("place", r.title + " ▸ Suslik backup copy").put("account", r.account.isEmpty() ? JSONObject.NULL : r.account)
      .put("madeBy", r.madeBy).put("state", state).put("detail", detail)
      .put("lastRun", r.lastRunAt > 0 ? new JSONObject().put("at", r.lastRunAt).put("ok", r.lastRunOk) : JSONObject.NULL)
      .put("lastOk", r.lastRunAt > 0 && r.lastRunOk ? r.lastRunAt : JSONObject.NULL)
      .put("running", r.runningUntil > 0 ? new JSONObject().put("since", r.nowAt) : JSONObject.NULL)
      .put("copyNowAfter", nowAfter > 0 ? nowAfter : JSONObject.NULL)
      .put("signin", new JSONObject().put("login", login == null ? JSONObject.NULL : login))
      .put("head", "ready".equals(state) ? head(r) : JSONObject.NULL)
      .put("grant", "dropbox".equals(r.kind) ? GRANT_DROPBOX : GRANT_DRIVE)
      .put("actions", actions).put("signed", signed);
  }

  /** backup.copies, canAddCopy, copyKinds: into the backup summary. */
  synchronized void summary (JSONObject b) throws JSONException {
    settle();
    JSONArray list = new JSONArray();
    int i = 0;
    for (Rec r : recs.values()) list.put(view(r, i++));
    b.put("copies", list).put("canAddCopy", recs.size() < 4)
      .put("copyKinds", new JSONArray().put(new JSONObject().put("kind", "dropbox").put("title", "Dropbox"))
        .put(new JSONObject().put("kind", "drive").put("title", "Google Drive")));
  }

  // ---------------------------------------------------------------- the add-on rows (more.connectors[])

  /** Each copy as his add-on (the backup-copy recipe), as GET /api/v1/connect lists it. */
  synchronized List<JSONObject> addons () throws JSONException {
    settle();
    List<JSONObject> out = new ArrayList<>();
    for (Rec r : recs.values()) out.add(addon(r));
    return out;
  }

  synchronized JSONObject addon (String id) throws JSONException {
    settle();
    Rec r = recs.get(id);
    return r == null ? null : addon(r);
  }

  private JSONObject addon (Rec r) throws JSONException {
    String setup = null, rowState, rowDetail;
    if ("new".equals(r.state)) {
      setup = !r.signedIn ? "Finish setting up: sign in to " + r.title + "." : r.checked ? "Finish setting up: turn the copy on." : "Checking " + r.title + ".";
      rowState = "waiting";
      rowDetail = setup;
    } else if ("paused".equals(r.state)) {
      rowState = "off";
      rowDetail = "Paused.";
    } else if (r.lastRunAt > 0 && !r.lastRunOk) {
      rowState = "failed";
      rowDetail = "The last copy didn't finish.";
    } else {
      rowState = "connected";
      rowDetail = r.lastRunAt > 0 ? "Copied the backup to " + r.title + "." : "On: the first copy starts now.";
    }
    JSONObject a = new JSONObject().put("schedule", "After the nightly backup").put("scheduleParts", new JSONObject().put("kind", "after"))
      .put("reads", new JSONArray())
      .put("writes", arr("A copy of your encrypted backup, in the place you sign in to."))
      .put("reach", arr("The place you sign in to, through Suslik's backup copying tool."))
      .put("gets", arr("No keys or passwords.")).put("recipe", BackupCopies.RECIPE)
      .put("lastRun", r.lastRunAt > 0 ? new JSONObject().put("at", r.lastRunAt).put("ok", r.lastRunOk)
        .put("did", r.lastRunOk ? "Copied the backup to " + r.title + "." : "").put("why", r.lastRunOk ? "" : "The copy didn't finish.") : JSONObject.NULL)
      .put("lastOk", r.lastRunAt > 0 && r.lastRunOk ? r.lastRunAt : JSONObject.NULL).put("nextRun", JSONObject.NULL)
      .put("previous", JSONObject.NULL).put("folder", JSONObject.NULL).put("tests", JSONObject.NULL);
    if (setup != null) a.put("setup", setup);
    boolean on = !"paused".equals(r.state);
    return new JSONObject().put("id", r.id).put("title", "Copy of my backups in " + r.title)
      .put("blurb", "Copies the encrypted backup to " + r.title + " after every nightly backup.")
      .put("reads", "Reads your encrypted backup; changes nothing in it.").put("kind", "form")
      .put("accounts", new JSONArray()).put("multiple", false).put("fields", new JSONArray()).put("steps", new JSONArray())
      .put("link", JSONObject.NULL).put("needsKeys", new JSONArray())
      .put("source", "custom").put("on", on).put("state", rowState).put("detail", rowDetail)
      .put("auth", new JSONArray().put(new JSONObject().put("kind", "none").put("label", "No sign-in needed").put("steps", new JSONArray())))
      .put("needsSignin", false).put("digest", DemoConnect.digest("copy:" + r.id)).put("addon", a);
  }

  // ---------------------------------------------------------------- routes

  /** A copy's own route (…/backup/copies/:id[/signin|/signin/input|/now]); null when [path] is not one. */
  synchronized SecretsClient.Reply answer (String method, String path, JSONObject body) throws JSONException {
    Matcher m = path == null ? null : ROUTE.matcher(path);
    if (m == null || !m.matches()) return null;
    settle();
    Rec r = recs.get(m.group(1));
    if (r == null) return DemoConnect.error(404, "unknown", "No such copy");
    String rest = m.group(2) == null ? "" : m.group(2);
    long t = nowMs();
    switch (method + " " + rest) {
      case "GET ":
        return copy(r);
      case "PUT ":
        if (!body.optBoolean("on", false)) return DemoConnect.error(400, "bad_request", "on: true resumes a paused copy");
        if (!"paused".equals(r.state)) return DemoConnect.error(400, "signed_required", "Turning a copy on is a signed change (backup.copy.on)");
        r.state = "on";
        return copy(r);
      case "POST /signin":
        if (!"new".equals(r.state)) return DemoConnect.error(409, "wrong_state", "A copy that is or was on can't be signed in again.");
        signins++;
        r.signin = "demo" + Long.toString(t, 36) + signins;
        r.checked = false;
        r.signedIn = false;
        return copy(r);
      case "DELETE /signin":
        r.signin = "";
        return copy(r);
      case "POST /signin/input": {
        if (r.signin.isEmpty()) return DemoConnect.error(409, "wrong_state", "No sign-in is waiting. Start it again.");
        JSONObject v = body.optJSONObject("values");
        String redirect = v == null ? "" : v.optString("redirect", "");
        boolean ours = redirect.startsWith("http://localhost:53682/?") || redirect.startsWith("http://127.0.0.1:53682/?");
        if (!ours || Connect.query(redirect, "code").isEmpty()) {
          return DemoConnect.error(400, "bad_redirect", "That isn't the address your browser showed after you allowed it.");
        }
        if (!r.signin.equals(Connect.query(redirect, "state"))) return DemoConnect.error(400, "stale", "That address belongs to another sign-in. Start the sign-in again.");
        r.signin = "";
        r.signedIn = true;
        r.checkingSince = t;
        return copy(r);
      }
      case "POST /now": {
        if (!"on".equals(r.state)) return DemoConnect.error(409, "off", "The copy is not on.");
        if (r.runningUntil > 0) return DemoConnect.error(409, "running", "A copy is running now.");
        long now = t / 1000;
        if (r.nowAt > 0 && r.nowAt + 3600 > now) {
          return new SecretsClient.Reply(429, "application/json", new JSONObject().put("error", "A copy was started less than an hour ago.")
            .put("code", "too_soon").toString().getBytes(StandardCharsets.UTF_8), String.valueOf(r.nowAt + 3600 - now));
        }
        r.nowAt = now;
        r.runningUntil = t + COPY_MS;
        return new SecretsClient.Reply(202, "application/json", new JSONObject().put("started", true).put("since", now).toString()
          .getBytes(StandardCharsets.UTF_8), null);
      }
      default:
        return DemoConnect.error(404, "unknown", "not found");
    }
  }

  private SecretsClient.Reply copy (Rec r) throws JSONException {
    int i = new ArrayList<>(recs.keySet()).indexOf(r.id);
    return SecretsClient.Reply.json(200, view(r, i).toString());
  }

  /** PUT …/more/:id {on:false} on a copy: refused, as the recipe refuses it (pausing a copy is signed). */
  synchronized SecretsClient.Reply unsignedOff (String id) {
    if (!recs.containsKey(id)) return null;
    return DemoConnect.error(400, "signed_required", "Pausing a copy of your backup is confirmed on your device: use Pause on the copy's page.");
  }

  // ---------------------------------------------------------------- the signed changes

  /** backup.copy.on {id, head}: on, while the head is the one he saw. */
  synchronized String on (JSONObject a) {
    settle();
    Rec r = recs.get(a.optString("id"));
    if (r == null) throw new IllegalArgumentException("No such copy.");
    if (!"new".equals(r.state) || !r.checked) throw new IllegalArgumentException("Not on: the copy isn't checked yet.");
    if (!head(r).equals(a.optString("head"))) throw new DemoConnect.Stale("Not on: the copy changed since you read it. Open it again.");
    r.state = "on";
    r.nowAt = nowMs() / 1000;
    r.runningUntil = nowMs() + COPY_MS;
    return "The copy in " + r.title + " is on. Its first copy starts now.";
  }

  /** backup.copy.pause {id}. */
  synchronized String pause (JSONObject a) {
    Rec r = recs.get(a.optString("id"));
    if (r == null) throw new IllegalArgumentException("No such copy.");
    if (!"on".equals(r.state)) throw new IllegalArgumentException("Only a copy that is on can be paused.");
    r.state = "paused";
    r.runningUntil = 0;
    return "The copy in " + r.title + " is paused. Resume it on its page.";
  }

  /** connector.delete of a copy's add-on: gone; what is in the place stays there. */
  synchronized String remove (String id) {
    Rec r = recs.remove(id);
    if (r == null) return null;
    return "The copy in " + r.title + " is removed. The copy already in " + r.title + " stays there.";
  }

  private static JSONArray arr (String... items) {
    JSONArray a = new JSONArray();
    for (String x : items) a.put(x);
    return a;
  }
}
