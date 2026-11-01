/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.meetings

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.work.WorkManager
import me.jagajaga.meetingsync.Monitor
import me.jagajaga.suslik.ui.SusStrings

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
    if (isEnabled(context)) runCatching { Monitor.start(context) }
  }

  fun otherAppInstalled(context: Context): Boolean = try {
    context.packageManager.getPackageInfo(OTHER_APP, 0)
    true
  } catch (e: PackageManager.NameNotFoundException) {
    false
  }
}
