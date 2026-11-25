/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.live

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.thunderdog.challegram.telegram.TdlibManager
import java.util.concurrent.TimeUnit

/**
 * Finishes saving live meetings whose words are still on the phone (SusLive's journals) when nothing else is running:
 * after Stop while the server was away, after Android ended the app, after a reboot. Runs when there is a network,
 * hands the journals to [SusLive.resumePending] (the same sessions the screen shows) and waits up to [RUN_MS] for the
 * gateway to have them; still pending → tried again later with WorkManager's backoff (30 s doubling, up to 5 h).
 */
class SusLiveSaveWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
  override fun doWork(): Result {
    val app = applicationContext
    if (!SusLive.hasPending()) return Result.success()
    // A process the app never opened: start the engine so it loads the stored sign-in (as the uploads' worker does).
    runCatching { TdlibManager.instance().current() }
    Handler(Looper.getMainLooper()).post { SusLive.resumePending(app) }
    val until = SystemClock.elapsedRealtime() + RUN_MS
    while (SystemClock.elapsedRealtime() < until && !isStopped) {
      if (!SusLive.hasPending()) {
        Log.i("Suslik", "live: kept meetings saved")
        return Result.success()
      }
      runCatching { Thread.sleep(2000) }
    }
    return if (SusLive.hasPending()) Result.retry() else Result.success()
  }

  companion object {
    private const val NAME = "suslik-live-save"
    private const val RUN_MS = 8 * 60_000L

    fun schedule(ctx: Context) {
      runCatching {
        val req = OneTimeWorkRequest.Builder(SusLiveSaveWorker::class.java)
          .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
          .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
          .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, req)
      }.onFailure { Log.w("Suslik", "live: cannot schedule the save: ${it.javaClass.simpleName}") }
    }
  }
}
