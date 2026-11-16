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
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.work.WorkManager
import me.jagajaga.meetingsync.MediaWatch
import me.jagajaga.meetingsync.Monitor
import me.jagajaga.meetingsync.Wake
import me.jagajaga.meetingsync.WatchLog
import me.jagajaga.suslik.core.UploadPower
import me.jagajaga.suslik.notify.SusConnectionService
import me.jagajaga.suslik.ui.SusStrings
import org.json.JSONObject

/**
 * Meeting recordings from this phone: Meeting Sync's folder watcher and resumable uploader (meetingsync-core:
 * MediaStore trigger + daily sweep, one upload at a time, foreground worker, adaptive chunks, 409 resync, shrinking
 * only on slow links), sending through the gateway's /api/v1/meetings proxy with this device's Suslik session.
 *
 * New recordings are noticed by several independent paths (meetingsync-core [Monitor]): the MediaStore content
 * trigger, a MediaStore observer while this process runs ([MediaWatch]), the app coming to the foreground, a
 * 15-minute sweep; the scan and the upload are expedited work. On a battery-optimised phone the jobs can still wait
 * for Doze maintenance windows, so turning uploads on asks for the battery exemption, and "Upload instantly" keeps
 * the connection service (a small notification) running so the observer sees a recording at once.
 *
 * Off until the owner turns it on in Settings. The separate Meeting Sync app may still be installed and watch the
 * same folder: the server identifies uploads by SHA-256 (the tus upload id), so a recording is stored once and an
 * upload one app started is continued, not repeated, by the other.
 */
// feature: meetings.upload
object SusUploads {
  const val CHANNEL = "suslik_uploads"
  const val OTHER_APP = "me.jagajaga.meetingsync"
  private const val PREFS = "suslik_meetings"

  @JvmStatic
  fun isEnabled(context: Context): Boolean =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("upload", false)

  /** "Upload instantly — keeps a small notification": the connection service keeps this process watching. */
  @JvmStatic
  fun isInstant(context: Context): Boolean =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("instant", false)

  fun setInstant(context: Context, on: Boolean) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("instant", on).commit()
    SusConnectionService.refresh(context)
  }

  /** Turns watching on or off; off also cancels queued uploads (a running one stops where it is and can resume later). */
  fun setEnabled(context: Context, on: Boolean) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("upload", on).commit()
    if (on) {
      Monitor.start(context)
      MediaWatch.register(context)
    } else {
      MediaWatch.unregister(context)
      Monitor.stop(context)
      WorkManager.getInstance(context).cancelAllWorkByTag(Monitor.UPLOAD_TAG)
    }
    SusConnectionService.refresh(context)
  }

  /** At app start: the uploads channel, and the watch re-armed across app updates (WorkManager survives reboots). */
  @JvmStatic
  fun install(context: Context) {
    context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
      NotificationChannel(CHANNEL, SusStrings.get(SusStrings.UPLOAD_CHANNEL), NotificationManager.IMPORTANCE_LOW))
    if (isEnabled(context)) runCatching {
      Monitor.start(context)
      MediaWatch.register(context)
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

  // Battery

  fun battery(context: Context): UploadPower.Battery {
    val pm = context.getSystemService(PowerManager::class.java)
    val am = context.getSystemService(ActivityManager::class.java)
    return UploadPower.battery(pm?.isIgnoringBatteryOptimizations(context.packageName) == true,
      Build.VERSION.SDK_INT >= 28 && am?.isBackgroundRestricted == true, standbyBucket(context))
  }

  private fun standbyBucket(context: Context): Int =
    if (Build.VERSION.SDK_INT >= 28) runCatching { context.getSystemService(UsageStatsManager::class.java)?.appStandbyBucket ?: 0 }.getOrDefault(0) else 0

  val isSamsung: Boolean get() = UploadPower.samsungHint(Build.MANUFACTURER)

  /** Android's "let the app run in the background" dialog (REQUEST_IGNORE_BATTERY_OPTIMIZATIONS; self-distributed). */
  fun exemptionRequest(context: Context): Intent =
    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + context.packageName))

  /** The app's own system page (Battery → Unrestricted; Samsung: also its sleeping lists from Battery). */
  fun appSettings(context: Context): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))

  /** For the device diagnostics: the watcher's timeline and the phone's power state. Counts and times only. */
  @JvmStatic
  fun diagnostics(context: Context): JSONObject {
    val app = context.applicationContext
    val j = WatchLog.read(app).json()
    j.put("enabled", isEnabled(app))
    j.put("instant", isInstant(app))
    j.put("observer", MediaWatch.isRegistered)
    val pm = app.getSystemService(PowerManager::class.java)
    j.put("batteryOptimized", pm != null && !pm.isIgnoringBatteryOptimizations(app.packageName))
    j.put("battery", battery(app).name.lowercase())
    j.put("standbyBucket", UploadPower.bucketName(standbyBucket(app)))
    if (Build.VERSION.SDK_INT >= 28) j.put("backgroundRestricted", app.getSystemService(ActivityManager::class.java)?.isBackgroundRestricted == true)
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
