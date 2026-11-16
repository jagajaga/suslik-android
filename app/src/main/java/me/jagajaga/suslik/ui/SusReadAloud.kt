/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.widget.Toast
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import me.jagajaga.suslik.core.ReadAloud
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.tr
import org.json.JSONObject
import org.thunderdog.challegram.data.TGMessage
import org.thunderdog.challegram.tool.UI
import java.lang.ref.WeakReference

/**
 * Read aloud for the answer row ([SusAnswerRow]): ElevenLabs through the gateway (POST /api/v1/tts, mp3 streamed into
 * ExoPlayer, which takes audio focus and pauses for calls, other players and unplugged headphones), or the phone's
 * own voice, chosen in Settings → Read aloud. One answer at a time ([ReadAloud] decides). If ElevenLabs fails before a
 * sound — offline, the gateway, the key, a limit — the phone voice reads it and a toast says why. In the demo nothing
 * plays: the state runs on a timer, so captures show the playing row.
 */
// feature: chat.read_aloud
object SusReadAloud {
  private const val TAG = "SusReadAloud"
  private const val PREFS = "suslik_read_aloud"
  private const val ENGINE = "engine"
  private const val VOICE = "voice"
  private const val VOICE_NAME = "voice_name"

  private val state = ReadAloud()
  private val main = Handler(Looper.getMainLooper())
  private var row: WeakReference<TGMessage>? = null
  private var text: String = ""
  private var startedAt = 0L

  // --- settings ---

  fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  /** The chosen voice: ElevenLabs (default) or the phone's. */
  @JvmStatic fun useEleven(context: Context): Boolean = prefs(context).getString(ENGINE, "eleven") != "phone"
  fun setUseEleven(context: Context, on: Boolean) = prefs(context).edit().putString(ENGINE, if (on) "eleven" else "phone").apply()
  /** ElevenLabs voice id; null = the gateway's default. */
  fun voice(context: Context): String? = prefs(context).getString(VOICE, null)
  fun setVoice(context: Context, id: String, name: String) = prefs(context).edit().putString(VOICE, id).putString(VOICE_NAME, name).apply()
  fun voiceName(context: Context): String? = prefs(context).getString(VOICE_NAME, null)

  // --- the voice picker's sample ---

  private var previewPlayer: ExoPlayer? = null
  private var previewDone: (() -> Unit)? = null

  /** Plays [voiceId]'s short sample (POST /api/v1/tts/preview); [done] when it ends or fails. */
  fun preview(context: Context, voiceId: String, done: () -> Unit) {
    stopPreview()
    previewDone = done
    if (SusDemo.isActive) { main.postDelayed({ if (previewDone === done) stopPreview() }, 2500); return }
    val body = JSONObject().put("voice", voiceId).toString().toByteArray()
    val p = gatewayPlayer(context.applicationContext, "/api/v1/tts/preview", body) ?: run { stopPreview(); return }
    p.addListener(object : Player.Listener {
      override fun onPlaybackStateChanged(s: Int) { if (s == Player.STATE_ENDED && previewPlayer === p) stopPreview() }
      override fun onPlayerError(error: PlaybackException) {
        if (previewPlayer !== p) return
        UI.showToast(Eleven.reason(error), Toast.LENGTH_SHORT)
        stopPreview()
      }
    })
    previewPlayer = p
    // The sample takes the speaker from an answer being read.
    if (state.interrupted() == ReadAloud.Action.PAUSE) { pausePlayers(); changed() }
    p.prepare()
  }

  fun stopPreview() {
    previewPlayer?.release()
    previewPlayer = null
    val d = previewDone
    previewDone = null
    d?.let { main.post(it) }
  }

  /** ExoPlayer POSTing [body] to the gateway's [path] with this device's session; mp3 streamed as it comes. */
  private fun gatewayPlayer(ctx: Context, path: String, body: ByteArray): ExoPlayer? {
    val server = SusEngine.sessionServer()?.trimEnd('/') ?: return null
    val token = SusEngine.sessionToken() ?: return null
    val http = DefaultHttpDataSource.Factory()
      .setDefaultRequestProperties(mapOf("Authorization" to "Bearer $token"))
      .setConnectTimeoutMs(10_000).setReadTimeoutMs(30_000)
    val post = ResolvingDataSource.Factory(http) { spec: DataSpec ->
      spec.buildUpon().setHttpMethod(DataSpec.HTTP_METHOD_POST).setHttpBody(body)
        .setHttpRequestHeaders(spec.httpRequestHeaders + ("Content-Type" to "application/json")).build()
    }
    val p = ExoPlayer.Builder(ctx).build()
    p.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
    p.setHandleAudioBecomingNoisy(true)
    p.setMediaSource(ProgressiveMediaSource.Factory(post).createMediaSource(MediaItem.fromUri(server + path)))
    p.playWhenReady = true
    return p
  }

  // --- state for the row ---

  private fun keyOf(m: TGMessage): ReadAloud.Key {
    val last = SusAnswerRow.answerMessages(m).maxOf { it.id }
    return ReadAloud.Key(m.chatId, me.jagajaga.suslik.core.TdFactory.toGatewayMessageId(last))
  }

  @JvmStatic fun phase(m: TGMessage): ReadAloud.Phase = state.phaseOf(keyOf(m))
  @JvmStatic fun progress(m: TGMessage): Float = if (state.phaseOf(keyOf(m)) == ReadAloud.Phase.IDLE) 0f else state.progress()

  /** The read button: start, pause, resume (or cancel while it is still loading). */
  fun tap(m: TGMessage, answer: String) {
    val k = keyOf(m)
    val ctx = UI.getContext().applicationContext
    val preferred = when {
      SusDemo.isActive -> ReadAloud.Engine.DEMO
      useEleven(ctx) -> ReadAloud.Engine.ELEVEN
      else -> ReadAloud.Engine.PHONE
    }
    val before = row?.get()
    when (state.tap(k, preferred, online(ctx))) {
      ReadAloud.Action.START, ReadAloud.Action.STOP_AND_START -> {
        stopPlayers()
        before?.invalidate()
        row = WeakReference(m)
        text = answer
        start(ctx, k)
      }
      ReadAloud.Action.PAUSE -> pausePlayers()
      ReadAloud.Action.RESUME -> resumePlayers()
      ReadAloud.Action.STOP -> stopPlayers()
      else -> {}
    }
    m.invalidate()
  }

  /** Long press on the read button: stop. */
  fun stop(m: TGMessage): Boolean {
    if (state.stop(keyOf(m)) != ReadAloud.Action.STOP) return false
    stopPlayers()
    m.invalidate()
    return true
  }

  /** The row drawing [m]'s state: redrawn on progress (the chat may have rebuilt its messages since the tap). */
  fun attach(m: TGMessage) { if (row?.get() !== m) row = WeakReference(m) }

  /** Stops whatever is reading (sign-out, the demo's capture links). */
  fun stopAll() {
    if (state.stop(state.key()) == ReadAloud.Action.STOP) { stopPlayers(); changed() }
  }

  private fun changed() = main.post { row?.get()?.invalidate() }

  private fun online(ctx: Context): Boolean {
    val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return true
    val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
  }

  private fun start(ctx: Context, k: ReadAloud.Key) {
    startedAt = System.currentTimeMillis()
    when (state.engine()) {
      ReadAloud.Engine.ELEVEN -> Eleven.start(ctx, k)
      ReadAloud.Engine.PHONE -> Phone.start(ctx, k, text)
      ReadAloud.Engine.DEMO -> Demo.start(k, text)
      else -> {}
    }
  }

  private fun stopPlayers() { Eleven.stop(); Phone.stop(); Demo.stop() }
  private fun pausePlayers() { Eleven.pause(); Phone.pause(); Demo.pause() }
  private fun resumePlayers() { Eleven.resume(); Phone.resume(); Demo.resume() }

  private fun onPlaying(k: ReadAloud.Key, engine: ReadAloud.Engine) {
    if (state.phaseOf(k) == ReadAloud.Phase.LOADING) Log.i(TAG, "first audio after ${System.currentTimeMillis() - startedAt} ms ($engine)")
    state.playing(k)
    changed()
  }

  private fun onDone(k: ReadAloud.Key) {
    if (state.done(k)) { stopPlayers(); changed() }
  }

  /** [why]: for the toast; null = nothing worth saying. */
  private fun onFailed(k: ReadAloud.Key, engine: ReadAloud.Engine, why: String?) {
    Log.i(TAG, "failed ($engine): ${why ?: "-"}")
    when (state.failed(k, engine)) {
      ReadAloud.Action.FALLBACK -> {
        Eleven.stop()
        UI.showToast(tr("Phone voice: ", "Голос телефона: ") + (why ?: tr("ElevenLabs is unavailable", "ElevenLabs недоступен")), Toast.LENGTH_SHORT)
        Phone.start(UI.getContext().applicationContext, k, text)
      }
      ReadAloud.Action.STOP -> {
        stopPlayers()
        UI.showToast(tr("Read aloud stopped", "Чтение остановлено") + (why?.let { ": $it" } ?: ""), Toast.LENGTH_SHORT)
      }
      else -> {}
    }
    changed()
  }

  private fun onInterrupted() {
    if (state.interrupted() == ReadAloud.Action.PAUSE) { pausePlayers(); changed() }
  }

  /** Seconds a text takes read aloud, for the progress ring until the real length is known. */
  private fun estimateMs(t: String) = (t.length / 15.0 * 1000).toLong().coerceAtLeast(1500)

  // --- ElevenLabs through the gateway ---

  private object Eleven {
    private var player: ExoPlayer? = null
    private var key: ReadAloud.Key? = null
    private val tick = object : Runnable {
      override fun run() {
        val p = player ?: return
        val k = key ?: return
        val total = if (p.duration != C.TIME_UNSET && p.duration > 0) p.duration else estimateMs(text)
        state.progress(k, p.currentPosition.toFloat() / total)
        changed()
        main.postDelayed(this, 200)
      }
    }

    fun start(ctx: Context, k: ReadAloud.Key) {
      stop()
      val body = JSONObject().put("chatId", k.chatId).put("messageId", k.messageId)
      voice(ctx)?.let { body.put("voice", it) }
      stopPreview()
      val p = gatewayPlayer(ctx, "/api/v1/tts", body.toString().toByteArray())
        ?: run { onFailed(k, ReadAloud.Engine.ELEVEN, tr("not signed in", "нет входа")); return }
      p.addListener(object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
          if (isPlaying && key == k) { onPlaying(k, ReadAloud.Engine.ELEVEN); main.removeCallbacks(tick); main.post(tick) }
        }
        override fun onPlaybackStateChanged(s: Int) {
          if (s == Player.STATE_ENDED && key == k) onDone(k)
        }
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
          if (!playWhenReady && key == k && (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
              reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)) onInterrupted()
        }
        override fun onPlayerError(error: PlaybackException) {
          if (key == k) onFailed(k, ReadAloud.Engine.ELEVEN, reason(error))
        }
      })
      p.prepare()
      player = p
      key = k
    }

    /** The gateway's message for a refused request ({error, code}), else a short network reason. */
    fun reason(e: PlaybackException): String {
      var c: Throwable? = e
      while (c != null) {
        if (c is HttpDataSource.InvalidResponseCodeException) {
          val j = runCatching { JSONObject(String(c.responseBody)) }.getOrNull()
          return j?.optString("error")?.takeIf { it.isNotEmpty() } ?: "HTTP ${c.responseCode}"
        }
        if (c is HttpDataSource.HttpDataSourceException) return tr("no connection to the server", "нет связи с сервером")
        c = c.cause
      }
      return e.errorCodeName
    }

    fun pause() { player?.pause() }
    fun resume() { player?.play() }
    fun stop() {
      main.removeCallbacks(tick)
      key = null
      player?.release()
      player = null
    }
  }

  // --- the phone's own voice ---

  private object Phone {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var key: ReadAloud.Key? = null
    private var parts: List<String> = emptyList()
    private var at = 0
    private var pendingStart = false

    fun start(ctx: Context, k: ReadAloud.Key, text: String) {
      stop()
      key = k
      parts = split(text)
      at = 0
      val engine = tts ?: TextToSpeech(ctx) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (!ready) { key?.let { onFailed(it, ReadAloud.Engine.PHONE, tr("no speech engine on this phone", "на телефоне нет синтеза речи")) }; return@TextToSpeech }
        if (pendingStart) { pendingStart = false; speakFrom(at) }
      }.also { e ->
        tts = e
        e.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
          override fun onStart(id: String?) {
            val i = id?.toIntOrNull() ?: return
            main.post {
              val kk = key ?: return@post
              at = i
              state.progress(kk, i.toFloat() / parts.size.coerceAtLeast(1))
              onPlaying(kk, ReadAloud.Engine.PHONE)
            }
          }
          override fun onDone(id: String?) {
            if (id?.toIntOrNull() == parts.size - 1) main.post { key?.let { onDone(it) } }
          }
          @Deprecated("Deprecated in Java")
          override fun onError(id: String?) { main.post { key?.let { onFailed(it, ReadAloud.Engine.PHONE, null) } } }
        })
      }
      if (ready) speakFrom(0) else pendingStart = true
    }

    /** Sentences, each within the engine's input limit, so pause can resume at a sentence. */
    private fun split(text: String): List<String> {
      val max = TextToSpeech.getMaxSpeechInputLength().coerceAtMost(2000)
      val out = ArrayList<String>()
      for (s in text.split(Regex("(?<=[.!?…])\\s+|\\n+"))) {
        var t = s.trim()
        while (t.length > max) {
          val cut = t.lastIndexOf(' ', max).let { if (it > 0) it else max }
          out.add(t.substring(0, cut)); t = t.substring(cut).trim()
        }
        if (t.isNotEmpty()) out.add(t)
      }
      return out
    }

    private fun speakFrom(i: Int) {
      val e = tts ?: return
      if (parts.isEmpty()) { key?.let { onDone(it) }; return }
      val all = parts.joinToString(" ")
      val cyrillic = all.count { it in 'а'..'я' || it in 'А'..'Я' || it == 'ё' || it == 'Ё' }
      e.language = if (cyrillic * 3 > all.length) java.util.Locale("ru") else java.util.Locale.getDefault()
      for (j in i until parts.size) e.speak(parts[j], if (j == i) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, j.toString())
    }

    fun pause() { if (key != null) tts?.stop() }
    fun resume() { if (key != null) speakFrom(at) }
    fun stop() {
      key = null
      pendingStart = false
      tts?.stop()
    }
  }

  // --- the demo: no audio, the same states on a timer ---

  private object Demo {
    private var key: ReadAloud.Key? = null
    private var playedMs = 0L
    private var lengthMs = 0L
    private var last = 0L
    private var playing = false
    private val tick = object : Runnable {
      override fun run() {
        val k = key ?: return
        if (!playing) return
        val now = System.currentTimeMillis()
        playedMs += now - last; last = now
        state.progress(k, playedMs.toFloat() / lengthMs)
        if (playedMs >= lengthMs) { onDone(k); return }
        changed()
        main.postDelayed(this, 200)
      }
    }

    fun start(k: ReadAloud.Key, text: String) {
      stop()
      key = k
      playedMs = 0
      // Long enough for a capture to catch it mid-way.
      lengthMs = estimateMs(text).coerceAtLeast(60_000)
      main.postDelayed({
        if (key != k) return@postDelayed
        onPlaying(k, ReadAloud.Engine.DEMO)
        resume()
      }, 700)
    }

    fun pause() { playing = false; main.removeCallbacks(tick) }
    fun resume() {
      if (key == null || state.phase() == ReadAloud.Phase.LOADING) return
      playing = true; last = System.currentTimeMillis()
      main.removeCallbacks(tick); main.post(tick)
    }
    fun stop() { key = null; pause() }
  }
}
