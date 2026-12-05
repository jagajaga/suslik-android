/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * What "Check the folder now" found, from the watcher's own log (meetingsync WatchState: counts and times only): "3 new
 * recordings to send", "nothing new", or why it could not look (no folder chosen, no access, no permission).
 */
// feature: meetings.upload
public final class MeetingScan {
  private MeetingScan () { }

  /** [looked]: the scan listed the folder; [watch]: the watcher's state as JSON; [now] unix seconds. */
  public static ActionStatus outcome (boolean looked, String watch, long now) {
    JSONObject o;
    try {
      o = new JSONObject(watch == null || watch.isEmpty() ? "{}" : watch);
    } catch (JSONException e) {
      o = new JSONObject();
    }
    if (!looked) {
      JSONObject skipped = o.optJSONObject("scanSkipped");
      return ActionStatus.failed(now, why(skipped == null ? "" : skipped.optString("why")));
    }
    JSONObject scan = o.optJSONObject("scan");
    if (scan == null) return ActionStatus.done(now, "nothing new");
    long at = scan.optLong("at") / 1000;
    int ready = scan.optInt("ready"), settling = scan.optInt("settling");
    String found = ready == 0 ? "nothing new" : ready == 1 ? "1 new recording to send" : ready + " new recordings to send";
    if (settling > 0) found += settling == 1 ? "; 1 still being recorded" : "; " + settling + " still being recorded";
    return ActionStatus.done(at > 0 ? at : now, found);
  }

  /** Why the watcher could not look, in words he can act on. */
  static String why (String code) {
    switch (code == null ? "" : code) {
      case "not-configured": return "choose the folder your recorder saves to first";
      case "not-asked": return "first say whether to send the recordings already in the folder";
      case "access-lost": return "Suslik lost access to the folder; choose it again";
      case "no-permission": return "allow Suslik to read audio files first";
      default: return "it couldn't read the folder";
    }
  }
}
