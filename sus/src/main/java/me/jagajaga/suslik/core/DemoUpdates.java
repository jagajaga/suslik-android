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
 */
// feature: updates
public final class DemoUpdates {
  public enum Variant { BEHIND, CURRENT, DEV }

  public static volatile Variant variant = Variant.BEHIND;
  /** This app's versionName (the app sets it): the demo offers the next minor build while an update is out. */
  public static volatile String appVersion = "1.0.0";

  private DemoUpdates () { }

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
      .put("server", server)
      .put("apps", new JSONObject()
        .put("android", new JSONObject().put("version", behind ? nextApp : plain).put("publishedAt", nowMillis / 1000L - 86400)
          .put("releases", releases))
        .put("mac", JSONObject.NULL));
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
