/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.live

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.settings.tr
import me.jagajaga.suslik.ui.SusLinks
import org.thunderdog.challegram.R

/**
 * Keeps the phone listening to the room with the screen off or another app in front: a foreground service of type
 * microphone (Android lets an app hear the microphone in the background only so). Its notification says it is
 * listening, how long, and has Stop; tapping it opens the live screen. Holds a partial wake lock while listening
 * (at most 4 h). The service itself hears nothing: [SusLive] and [SusLiveEars] do.
 *
 * After Stop it stays while the meeting is being saved, saying so (and that the words are kept on the phone while the
 * server is away), for at most [HANDOFF_MS]: then it goes and [SusLiveSaveWorker] keeps trying until the server has it
 * (the words stay in the journal meanwhile, also if Android ends the app).
 */
class SusLiveService : Service() {
  private var wake: PowerManager.WakeLock? = null
  private val onChange: () -> Unit = { refresh() }

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      Log.i("Suslik", "live: Stop from the notification")
      SusLive.stop(this)
      refresh()
      return START_NOT_STICKY
    }
    channel(this)
    try {
      startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
    } catch (e: RuntimeException) {
      // Started from the background without the right to the microphone (Android 14+): nothing can be heard.
      Log.w("Suslik", "live: foreground service refused: ${e.javaClass.simpleName}")
      SusLive.stop(this, discard = false)
      stopSelf()
      return START_NOT_STICKY
    }
    if (wake == null) {
      wake = getSystemService(PowerManager::class.java)?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "suslik:live")?.apply {
        setReferenceCounted(false)
        acquire(4 * 3600_000L)
      }
    }
    SusLive.addListener(onChange)
    return START_NOT_STICKY
  }

  private var shown: String? = null

  private val handoff = Runnable { refresh() }

  private fun refresh() {
    val waited = SystemClock.elapsedRealtime() - SusLive.stoppedAt
    if (!SusLive.listening && !(SusLive.saving && waited < HANDOFF_MS)) {
      if (SusLive.saving) Log.i("Suslik", "live: still saving after ${waited / 1000} s: the worker takes over")
      stopSelf()
      return
    }
    if (SusLive.saving) {
      main.removeCallbacks(handoff)
      main.postDelayed(handoff, HANDOFF_MS - waited + 1000)
    }
    val key = "${SusLive.listening}/${SusLive.saving}/${SusLive.reconnecting}"
    if (key == shown) return
    shown = key
    getSystemService(NotificationManager::class.java)?.notify(ID, notification())
  }

  private fun notification(): Notification {
    val open = PendingIntent.getActivity(this, 0, SusLinks.intent(this, SusLink.live()), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    val b = Notification.Builder(this, CHANNEL)
      .setSmallIcon(R.drawable.baseline_mic_24)
      .setContentIntent(open)
      .setOngoing(true)
      .setCategory(Notification.CATEGORY_SERVICE)
      .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
    if (SusLive.saving && SusLive.reconnecting) {
      b.setContentTitle(tr("Saving…", "Сохраняю…"))
        .setContentText(tr("Kept on this phone until the server is back", "Хранится на телефоне, пока сервер не вернётся"))
    } else if (SusLive.saving) {
      b.setContentTitle(tr("Saving the meeting…", "Сохраняю встречу…"))
        .setContentText(tr("Summary, decisions and action items are being written", "Пишется итог, решения и задачи"))
    } else {
      b.setContentTitle(if (SusLive.reconnecting) tr("Listening · reconnecting…", "Слушаю · переподключаюсь…") else tr("Listening to the meeting", "Слушаю встречу"))
        .setContentText(if (SusLive.reconnecting) tr("No connection to your server: the words are kept on this phone meanwhile.", "Нет связи с сервером: слова пока хранятся на телефоне.")
          else tr("Tell the others you are transcribing. Only text is kept.", "Скажите остальным, что ведёте расшифровку. Сохраняется только текст."))
        .setUsesChronometer(true)
        .setWhen(System.currentTimeMillis() - (SystemClock.elapsedRealtime() - SusLive.roomStartedAt).coerceAtLeast(0))
        .setShowWhen(true)
        .addAction(Notification.Action.Builder(null, tr("Stop and save", "Стоп и сохранить"),
          PendingIntent.getService(this, 1, Intent(this, SusLiveService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)).build())
    }
    return b.build()
  }

  override fun onDestroy() {
    main.removeCallbacks(handoff)
    SusLive.removeListener(onChange)
    runCatching { wake?.release() }
    wake = null
    super.onDestroy()
  }

  private val main = android.os.Handler(android.os.Looper.getMainLooper())

  companion object {
    private const val ID = 0x5115
    /** How long after Stop the service waits for the save (then the worker does). */
    private const val HANDOFF_MS = 15 * 60_000L
    const val CHANNEL = "suslik_live"
    const val ACTION_STOP = "me.jagajaga.suslik.live.STOP"

    fun channel(ctx: Context) {
      ctx.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
        NotificationChannel(CHANNEL, tr("Live meeting", "Встреча вживую"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
    }

    fun start(ctx: Context) {
      runCatching { ctx.startForegroundService(Intent(ctx, SusLiveService::class.java)) }
        .onFailure { Log.w("Suslik", "live: cannot start the service: ${it.javaClass.simpleName}") }
    }

    fun stop(ctx: Context) {
      ctx.stopService(Intent(ctx, SusLiveService::class.java))
    }
  }
}
