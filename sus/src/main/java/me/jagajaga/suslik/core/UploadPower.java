/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * Rules for this phone's recording uploads in the background (pure, JVM-tested): whether the background connection
 * service should run, and what the Settings → Meetings battery row says.
 *
 * <p>The service ({@code SusConnectionService}) runs for one of two reasons: replies need the live connection
 * (no Google push), or the owner chose "Upload instantly". The second keeps the process running and unfrozen, so
 * the MediaStore observer sees a new recording at once even in Doze. It is never started silently: only by that
 * explicit switch.
 */
public final class UploadPower {
  private UploadPower () { }

  public static boolean serviceWanted (boolean signedIn, boolean keepConnected, boolean pushActive,
                                       boolean uploadsOn, boolean instantUploads) {
    if (!signedIn) return false;
    return (keepConnected && !pushActive) || (uploadsOn && instantUploads);
  }

  /** What the battery row shows. */
  public enum Battery {
    /** Exempt from battery optimisation and not restricted: uploads start within about a minute. */
    UNRESTRICTED,
    /** Battery optimised (Android's default): the watcher's jobs can wait for Doze maintenance windows. */
    OPTIMIZED,
    /** Background use restricted (Android's "Restricted", Samsung's "Deep sleeping apps"): jobs may not run at all. */
    RESTRICTED,
  }

  /** Android's standby bucket for the restricted level (UsageStatsManager.STANDBY_BUCKET_RESTRICTED). */
  public static final int BUCKET_RESTRICTED = 45;

  public static Battery battery (boolean ignoringOptimizations, boolean backgroundRestricted, int standbyBucket) {
    if (backgroundRestricted || standbyBucket >= BUCKET_RESTRICTED) return Battery.RESTRICTED;
    return ignoringOptimizations ? Battery.UNRESTRICTED : Battery.OPTIMIZED;
  }

  /** Name of a standby bucket for diagnostics (UsageStatsManager values). */
  public static String bucketName (int bucket) {
    switch (bucket) {
      case 5: return "exempted";
      case 10: return "active";
      case 20: return "working_set";
      case 30: return "frequent";
      case 40: return "rare";
      case 45: return "restricted";
      case 50: return "never";
      default: return bucket <= 0 ? "unknown" : "other-" + bucket;
    }
  }

  /** Whether a tap should open Android's "allow to run in background" request (else: the app's settings page). */
  public static boolean askExemption (Battery state) {
    return state == Battery.OPTIMIZED;
  }

  /** Samsung's own sleeping lists sit on top of Android's: say where to take the app off them. */
  public static boolean samsungHint (String manufacturer) {
    return manufacturer != null && manufacturer.trim().equalsIgnoreCase("samsung");
  }
}
