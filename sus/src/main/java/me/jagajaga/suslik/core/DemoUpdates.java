/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The offline demo's GET /api/v1/updates, in one of three [Variant]s: a server on v1.2.0 with v1.3.0 out (two releases
 * of notes; suslik://settings/demo-updates), the same server already on v1.3.0 (demo-updates-current), or a development
 * build with its changes since v1.3.0 by day (demo-updates-dev). The app's published builds carry their notes.
 * Every variant keeps three local changes (applied, retired, blocked); while v1.3.0 is out, the blocked one holds it
 * back. Leaving it out ([act] "drop") marks it dropped and lets the update go; "rework" marks it asked (waiting.rework,
 * as the server keeps it), and [reworked] shows its result kept. The paired devices ([devices]) come with every variant.
 */
// feature: updates
public final class DemoUpdates {
  public enum Variant { BEHIND, CURRENT, DEV }

  public static volatile Variant variant = Variant.BEHIND;
  /** This app's versionName (the app sets it): the demo offers the next minor build while an update is out. */
  public static volatile String appVersion = "1.0.0";

  /** Local changes left out at the next update (POST .../local/<id> {"action":"drop"}). */
  private static final java.util.Set<String> dropped = java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
  static final String BLOCKED_ID = "02-calendar-quiet-hours";
  /** The rework asked for the blocked change: when (unix seconds; 0: none asked), and whether its result is kept. */
  public static volatile long reworkAt;
  public static volatile boolean reworked;
  /** The server's release channel ([Updates#STABLE] or [Updates#UPSTREAM]), changed by PUT /api/v1/updates/channel. */
  public static volatile String channel = Updates.STABLE;

  private DemoUpdates () { }

  /** Back to the demo's first state (a new demo sign-in). */
  public static void reset () {
    dropped.clear();
    reworkAt = 0;
    reworked = false;
    channel = Updates.STABLE;
  }

  /** PUT /api/v1/updates/channel with [body] {"channel": ...}: the answer's JSON, or 400 bad_channel as the server's. */
  public static Object setChannel (String body) {
    String c;
    try {
      c = new JSONObject(body == null ? "{}" : body).optString("channel", "");
    } catch (JSONException e) {
      c = "";
    }
    if (!Updates.STABLE.equals(c) && !Updates.UPSTREAM.equals(c)) {
      SusException e = new SusException(400, "Unknown channel");
      e.body = "{\"error\":\"Unknown channel\",\"code\":\"bad_channel\"}";
      return e;
    }
    channel = c;
    return "{\"channel\":\"" + c + "\"}";
  }

  /**
   * POST /api/v1/updates/local/&lt;id&gt; with [body] {"action":"drop"|"rework"}: the answer's JSON, or a
   * [SusException] as the server's (404 unknown id, 409 the action does not fit the change's state).
   */
  public static Object act (String id, String body) {
    String action;
    try {
      action = new JSONObject(body == null ? "{}" : body).optString("action", "");
    } catch (JSONException e) {
      return new SusException(400, "Bad request");
    }
    if (!LocalChanges.DROP.equals(action) && !LocalChanges.REWORK.equals(action)) return new SusException(400, "Unknown action");
    if (!"01-gmail-retry".equals(id) && !"03-voice-wake".equals(id) && !BLOCKED_ID.equals(id)) return new SusException(404, "Unknown local change");
    if (!BLOCKED_ID.equals(id) || dropped.contains(id) || reworked || variant != Variant.BEHIND) return new SusException(409, "Only a blocked change");
    if (LocalChanges.DROP.equals(action)) {
      dropped.add(id);
      return "{\"ok\":true}";
    }
    if (reworkAt == 0) reworkAt = System.currentTimeMillis() / 1000L;
    try {
      return new JSONObject().put("ok", true).put("rework", rework()).toString();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  public static String answer (long nowMillis) {
    try {
      return json(variant, appVersion, nowMillis).toString();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  static JSONObject json (Variant variant, String appVersion, long nowMillis) throws JSONException {
    boolean behind = variant == Variant.BEHIND;
    JSONObject v130 = release("v1.3.0", "2026-11-28",
      new String[] {"Settings ▸ Updates shows what's new on your server", "Search finds words inside PDFs and photos"},
      new String[] {"Voice notes no longer cut off the last second", "Reminders fire on time after the phone restarts"},
      new String[] {"Sign-in links expire after 10 minutes"});
    JSONObject v125 = release("v1.2.5", "2026-11-19",
      new String[] {"Pin up to 10 chats"},
      new String[] {"Long messages scroll smoothly on older phones"},
      new String[] {});
    JSONObject v120 = release("v1.2.0", "2026-11-10",
      new String[] {"Tidy up suggests folders for new chats", "Meetings show who spoke when"},
      new String[] {"Photos keep their orientation when shared"},
      new String[] {});
    String plain = Updates.plain(appVersion);
    String[] p = plain.split("\\.");
    String nextApp = p.length >= 2 ? p[0] + "." + (safeInt(p[1]) + 1) + ".0" : plain;
    JSONObject server = new JSONObject();
    if (variant == Variant.DEV) {
      server
        .put("running", "untagged")
        .put("commit", "fc726d72")
        .put("latest", JSONObject.NULL)
        .put("newer", false)
        .put("checkedAt", nowMillis / 1000L - 9 * 3600)
        .put("problem", JSONObject.NULL)
        .put("changes", new JSONArray())
        .put("current", JSONObject.NULL)
        .put("whatsNew", new JSONObject().put("since", "v1.3.0").put("days", new JSONArray()
          .put(day(nowMillis, 0,
            "Settings ▸ Updates shows what changed in your server's build, day by day",
            "Your assistant answers in the language you wrote in, also after a long pause"))
          .put(day(nowMillis, 1,
            "Meetings recorded on the Mac upload in the background and resume after a lost connection",
            "Search no longer misses messages with links"))
          .put(day(nowMillis, 4,
            "Backups of your server finish twice as fast"))));
    } else {
      server
        .put("running", behind ? "v1.2.0" : "v1.3.0")
        .put("commit", behind ? "6e67cf4" : "9c1d2ab")
        .put("latest", "v1.3.0")
        .put("newer", behind)
        .put("checkedAt", nowMillis / 1000L - 3 * 3600)
        .put("problem", JSONObject.NULL)
        .put("changes", behind ? new JSONArray().put(v130).put(v125) : new JSONArray())
        .put("current", behind ? v120 : v130)
        .put("whatsNew", new JSONObject().put("since", JSONObject.NULL).put("days", new JSONArray()));
    }
    server.put("updateNow", new JSONObject().put("available", false).put("detail", ""));   // as a real server: no placeholder
    server.put("local", local(behind));
    JSONArray releases = new JSONArray();
    if (behind) {
      releases.put(appRelease(nextApp, 0, ymd(nowMillis, 1),
        "Settings ▸ Updates shows what's new in the app and on your server",
        "Chats open faster after the phone has been asleep for a long time",
        "Fixed: photos sent from the gallery sometimes arrived rotated"));
    }
    releases.put(appRelease(plain, 0, ymd(nowMillis, behind ? 6 : 1),
      "Drafts stay in their chat when you switch phones",
      "Voice messages keep playing when the screen turns off"));
    return new JSONObject()
      .put("channel", channel)
      .put("server", server)
      .put("apps", new JSONObject()
        .put("android", new JSONObject().put("version", behind ? nextApp : plain).put("publishedAt", nowMillis / 1000L - 86400)
          .put("releases", releases))
        .put("mac", JSONObject.NULL))
      .put("devices", devices(behind, plain, nextApp, nowMillis / 1000L));
  }

  /**
   * The paired devices: this phone (several versions behind while an update is out, with its own check's problem),
   * a MacBook Pro 34 versions behind for 3 days, a Mac mini one release short, an iPhone (not tracked) and an old
   * tablet that never said its version.
   */
  static JSONArray devices (boolean behind, String plain, String nextApp, long now) throws JSONException {
    JSONObject phone = device(1, "Pixel 8", "android", true, plain, behind ? nextApp : plain, behind ? 3 : 0,
      behind ? now - 4 * 86400 : 0, behind ? "stuck" : "current")
      .put("update", new JSONObject().put("checkedAt", now - 20 * 60).put("pending", behind)
        .put("problem", behind ? UpdateCheckReport.CANT_INSTALL : JSONObject.NULL));
    return new JSONArray()
      .put(phone)
      .put(device(63, "MacBook Pro", "mac", false, "2.1.135", "2.1.172", 34, now - 3 * 86400 - 5 * 3600, "stuck")
        .put("update", new JSONObject().put("checkedAt", now - 2 * 3600).put("problem", JSONObject.NULL).put("pending", true)))
      .put(device(64, "Mac mini", "mac", false, "2.1.170", "2.1.172", 2, now - 6 * 3600, "behind"))
      .put(device(70, "iPhone", "ios", false, "1.4.0", null, 0, 0, "unknown"))
      .put(device(71, "Galaxy Tab", "android", false, null, nextApp, 0, 0, "unknown"));
  }

  private static JSONObject device (long id, String name, String platform, boolean self, String version, String latest,
                                    int behind, long behindSince, String state) throws JSONException {
    return new JSONObject().put("id", id).put("name", name).put("platform", platform).put("self", self)
      .put("version", version == null ? JSONObject.NULL : version).put("build", JSONObject.NULL)
      .put("reportedAt", version == null ? JSONObject.NULL : behindSince > 0 ? behindSince + 3600 : JSONObject.NULL)
      .put("latest", latest == null ? JSONObject.NULL : latest).put("behind", behind)
      .put("behindSince", behindSince > 0 ? behindSince : JSONObject.NULL).put("state", state)
      .put("update", JSONObject.NULL);
  }

  /** server.local: an applied change, one v1.3.0 now has itself, and one that conflicts with v1.3.0 (while it is out). */
  static JSONObject local (boolean behind) throws JSONException {
    boolean blocking = behind && !dropped.contains(BLOCKED_ID);
    String blockedState = dropped.contains(BLOCKED_ID) ? "dropped" : behind ? (reworked ? "reworked" : "blocked") : "applied";
    return new JSONObject()
      .put("changes", new JSONArray()
        .put(change("01-gmail-retry", "Retry Gmail sync after a timeout",
          "Gmail timed out on the slow office connection and stopped syncing until the next morning", "applied", null, "2026-11-12"))
        .put(change(BLOCKED_ID, "Quiet hours for calendar reminders",
          "No reminders between 22:00 and 07:00, asked for after a 6 a.m. ping", blockedState,
          blocking ? "v1.3.0 rewrote the reminder scheduler this change patches" : null, "2026-11-20"))
        .put(change("03-voice-wake", "Longer voice note limit",
          "Voice notes over 5 minutes were cut off; v1.3.0 raised the limit itself", "retired", null, "2026-11-25")))
      .put("waiting", blocking
        ? new JSONObject().put("release", "v1.3.0").put("patch", BLOCKED_ID).put("detail", "The reminder scheduler changed in v1.3.0")
          .put("rework", reworkAt > 0 ? rework() : JSONObject.NULL)
        : JSONObject.NULL)
      .put("drift", false);
  }

  private static JSONObject rework () throws JSONException {
    return new JSONObject().put("state", reworked ? "ready" : "asked").put("at", reworkAt);
  }

  private static JSONObject change (String id, String title, String reason, String state, String detail, String date) throws JSONException {
    return new JSONObject().put("id", id).put("title", title).put("reason", reason).put("state", state)
      .put("detail", detail == null ? JSONObject.NULL : detail).put("date", date == null ? JSONObject.NULL : date);
  }

  private static int safeInt (String s) {
    try {
      return Integer.parseInt(s);
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  /** "YYYY-MM-DD" [daysAgo] days before [nowMillis] (UTC). */
  private static String ymd (long nowMillis, int daysAgo) {
    SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
    f.setTimeZone(TimeZone.getTimeZone("UTC"));
    return f.format(new Date(nowMillis - daysAgo * 86_400_000L));
  }

  private static JSONObject day (long nowMillis, int daysAgo, String... items) throws JSONException {
    return new JSONObject().put("date", ymd(nowMillis, daysAgo)).put("items", new JSONArray(items));
  }

  private static JSONObject appRelease (String version, long build, String date, String... notes) throws JSONException {
    return new JSONObject().put("version", version).put("build", build == 0 ? JSONObject.NULL : build).put("date", date)
      .put("notes", new JSONArray(notes));
  }

  private static JSONObject release (String version, String date, String[] added, String[] fixed, String[] security) throws JSONException {
    return new JSONObject().put("version", version).put("date", date)
      .put("new", new JSONArray(added)).put("fixed", new JSONArray(fixed)).put("security", new JSONArray(security));
  }
}
