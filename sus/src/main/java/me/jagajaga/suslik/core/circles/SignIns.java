/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import me.jagajaga.suslik.core.When;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The signed-in devices (GET /api/v1/devices). Removing a device in circles takes its approval away and leaves it signed
 * in, and nothing says which sign-in is that device's: each one is shown with all that is known of it, so that he can
 * tell them apart.
 */
public final class SignIns {
  private SignIns () { }

  /** Whether a device other than this one is signed in by [answer]; true when there is no answer to say so. */
  public static boolean others (String answer) {
    if (answer == null) return true;
    try {
      JSONArray devices = new JSONObject(answer).getJSONArray("devices");
      for (int i = 0; i < devices.length(); i++) if (!devices.getJSONObject(i).optBoolean("current")) return true;
      return false;
    } catch (JSONException e) {
      return true;
    }
  }

  /** [device]'s name, or [unnamed] when it was given none. */
  public static String name (JSONObject device, String unnamed) {
    String name = device.isNull("name") ? "" : device.optString("name").trim();
    return name.isEmpty() ? unnamed : name;
  }

  /** "This device · added 3 Dec, 10:05 · last seen 18:26": what is known of [device], with the app's own words for it. */
  public static String line (JSONObject device, String current, String added, String lastSeen, long nowSeconds, When.Style style) {
    List<String> known = new ArrayList<>();
    if (device.optBoolean("current")) known.add(current);
    long from = device.optLong("created_at"), seen = device.optLong("last_seen_at");
    if (from > 0) known.add(added + When.when(from, nowSeconds, style));
    if (seen > 0) known.add(lastSeen + When.when(seen, nowSeconds, style));
    return String.join(" · ", known);
  }
}
