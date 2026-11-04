/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.meetings

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.app.ActivityManager
import android.app.usage.UsageStatsManager
import android.os.Build
import android.os.PowerManager
import androidx.work.WorkManager
import me.jagajaga.meetingsync.Monitor
import me.jagajaga.meetingsync.Wake
import me.jagajaga.meetingsync.WatchLog
import me.jagajaga.suslik.core.UploadPower
import me.jagajaga.suslik.ui.SusStrings
import org.json.JSONObject

/**
 * Meeting recordings from this phone: Meeting Sync's folder watcher and resumable uploader (meetingsync-core:
 * MediaStore trigger + daily sweep, one upload at a time, foreground worker, adaptive chunks, 409 resync, shrinking
 * only on slow links), sending through the gateway's /api/v1/meetings proxy with this device's Suslik session.
 *
 * Off until the owner turns it on in Settings. The separate Meeting Sync app may still be installed and watch the
 * same folder: the server identifies uploads by SHA-256 (the tus upload id), so a recording is stored once and an
 * upload one app started is continued, not repeated, by the other.
 */
object SusUploads {
  const val CHANNEL = "suslik_uploads"
  const val OTHER_APP = "me.jagajaga.meetingsync"
  private const val PREFS = "suslik_meetings"

  fun isEnabled(context: Context): Boolean =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("upload", false)

  /** Turns watching on or off; off also cancels queued uploads (a running one stops where it is and can resume later). */
  fun setEnabled(context: Context, on: Boolean) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("upload", on).apply()
    if (on) {
      Monitor.start(context)
    } else {
      Monitor.stop(context)
      WorkManager.getInstance(context).cancelAllWorkByTag(Monitor.UPLOAD_TAG)
    }
  }

  /** At app start: the uploads channel, and the watch re-armed across app updates (WorkManager survives reboots). */
  @JvmStatic
  fun install(context: Context) {
    context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
      NotificationChannel(CHANNEL, SusStrings.get(SusStrings.UPLOAD_CHANNEL), NotificationManager.IMPORTANCE_LOW))
    if (isEnabled(context)) runCatching {
      Monitor.start(context)
      Monitor.onForeground(context, Wake.START) // the process started: whatever is waiting goes out now
    }
  }

  /**
   * The app came to the foreground: the minimum guarantee that a recording goes out once the app is opened. Queued
   * and partial uploads are queued again without WorkManager's backoff, and every recording not yet sent is queued
   * as expedited work, at once (meetingsync-core `Monitor.onForeground`).
   */
  @JvmStatic
  fun onForeground(context: Context) {
    if (isEnabled(context)) runCatching { Monitor.onForeground(context.applicationContext) }
  }

  private fun standbyBucket(context: Context): Int =
    if (Build.VERSION.SDK_INT >= 28) runCatching { context.getSystemService(UsageStatsManager::class.java)?.appStandbyBucket ?: 0 }.getOrDefault(0) else 0

  /** For the device diagnostics: the watcher's timeline and the phone's power state. Counts and times only. */
  @JvmStatic
  fun diagnostics(context: Context): JSONObject {
    val app = context.applicationContext
    val j = WatchLog.read(app).json()
    j.put("enabled", isEnabled(app))
    val pm = app.getSystemService(PowerManager::class.java)
    val am = app.getSystemService(ActivityManager::class.java)
    val ignoring = pm?.isIgnoringBatteryOptimizations(app.packageName) == true
    val restricted = Build.VERSION.SDK_INT >= 28 && am?.isBackgroundRestricted == true
    val bucket = standbyBucket(app)
    j.put("batteryOptimized", !ignoring)
    j.put("battery", UploadPower.battery(ignoring, restricted, bucket).name.lowercase())
    j.put("standbyBucket", UploadPower.bucketName(bucket))
    j.put("backgroundRestricted", restricted)
    j.put("powerSave", pm?.isPowerSaveMode == true)
    j.put("deviceIdle", pm?.isDeviceIdleMode == true)
    j.put("otherApp", otherAppInstalled(app))
    return j
  }

  fun otherAppInstalled(context: Context): Boolean = try {
    context.packageManager.getPackageInfo(OTHER_APP, 0)
    true
  } catch (e: PackageManager.NameNotFoundException) {
    false
  }
}
