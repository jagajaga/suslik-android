/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The offline demo's GET /api/v1/updates: a server on v1.2.0 with v1.3.0 out (two releases of notes), or
 * ([upToDate], suslik://settings/demo-updates-current) the same server already on v1.3.0.
 */
// feature: updates
public final class DemoUpdates {
  public static volatile boolean upToDate;
  /** This app's versionName (the app sets it): the demo offers the next minor build while an update is out. */
  public static volatile String appVersion = "1.0.0";

  private DemoUpdates () { }

  public static String answer (long nowMillis) {
    try {
      return json(upToDate, appVersion, nowMillis).toString();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  static JSONObject json (boolean upToDate, String appVersion, long nowMillis) throws JSONException {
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
    JSONObject server = new JSONObject()
      .put("running", upToDate ? "v1.3.0" : "v1.2.0")
      .put("commit", upToDate ? "9c1d2ab" : "6e67cf4")
      .put("latest", "v1.3.0")
      .put("newer", !upToDate)
      .put("checkedAt", nowMillis / 1000L - 3 * 3600)
      .put("problem", JSONObject.NULL)
      .put("changes", upToDate ? new JSONArray() : new JSONArray().put(v130).put(v125))
      .put("current", upToDate ? v130 : v120)
      .put("updateNow", new JSONObject().put("available", false)
        .put("detail", "Updating from the app is coming soon. Until then, update the server where it is installed."));
    return new JSONObject()
      .put("server", server)
      .put("apps", new JSONObject()
        .put("android", new JSONObject().put("version", upToDate ? plain : nextApp).put("publishedAt", nowMillis / 1000L - 86400))
        .put("mac", JSONObject.NULL));
  }

  private static int safeInt (String s) {
    try {
      return Integer.parseInt(s);
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  private static JSONObject release (String version, String date, String[] added, String[] fixed, String[] security) throws JSONException {
    return new JSONObject().put("version", version).put("date", date)
      .put("new", new JSONArray(added)).put("fixed", new JSONArray(fixed)).put("security", new JSONArray(security));
  }
}
