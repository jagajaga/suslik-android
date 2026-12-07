/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * The diagnostics' {@code updates} section: what this phone knows of its own update check, so the server can tell a
 * phone that stopped updating from one that was not seen. Flat: {checkedAt (epoch seconds of the last check of the
 * server's version.json), problem (plain words, absent when none), pending (an update downloaded and checked but
 * not installed), available (the newer versionName it knows of, absent when none)}. Only what the phone really
 * knows: a field it has nothing for is left out.
 */
// feature: updates
public final class UpdateCheckReport {
  private UpdateCheckReport () { }

  public static final String CHECKS_OFF = "Automatic update checks are off";
  public static final String CANT_INSTALL = "The update is downloaded, but Android doesn't allow Suslik to install apps";

  /** "Update check failed: <reason>" for the last check's failure. */
  public static String checkFailed (String reason) {
    return reason == null || reason.trim().isEmpty() ? "Update check failed" : "Update check failed: " + reason.trim();
  }

  /** "Update download stopped: <reason>". */
  public static String downloadFailed (String reason) {
    return reason == null || reason.trim().isEmpty() ? "Update download stopped" : "Update download stopped: " + reason.trim();
  }

  /**
   * The one problem worth saying, most direct first: the last check failed, the download stopped, the update waits
   * on Android's permission to install, automatic checks are off. Null when none.
   */
  public static String problem (String checkError, String downloadError, boolean readyButNotAllowed, boolean checksOff) {
    if (checkError != null) return checkFailed(checkError);
    if (downloadError != null) return downloadFailed(downloadError);
    if (readyButNotAllowed) return CANT_INSTALL;
    if (checksOff) return CHECKS_OFF;
    return null;
  }

  /**
   * The section. [checkedAtMillis] 0: never checked (left out); [availableCode] at or below [installedCode] is not
   * newer (an update already installed): left out.
   */
  public static JSONObject section (long checkedAtMillis, String problem, boolean pending, String availableName,
                                    long availableCode, long installedCode) {
    try {
      JSONObject j = new JSONObject();
      if (checkedAtMillis > 0) j.put("checkedAt", checkedAtMillis / 1000L);
      if (problem != null && !problem.trim().isEmpty()) j.put("problem", problem.trim());
      j.put("pending", pending);
      if (availableName != null && !availableName.trim().isEmpty() && availableCode > installedCode) {
        j.put("available", Updates.plain(availableName));
      }
      return j;
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }
}
