/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.live

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.util.ArrayDeque

/**
 * The phone's ears for an in-person meeting: Android's speech recognizer, on the device, listening without a break.
 *
 * Android's recognizer works in sessions that end now and then (after silence, on errors). Two ways to keep it going:
 *  - **Fed** (preferred, Android 13+ `EXTRA_AUDIO_SOURCE` + `EXTRA_SEGMENTED_SESSION`): the phone holds the microphone
 *    itself (AudioRecord) and feeds the recognizer through a pipe, so the sound that comes in while one session ends and
 *    the next starts waits in memory and goes to the next one: no gap. About a second already heard is replayed into
 *    the next session so a word cut at the switch is heard whole (LiveTranscript drops the repeated words).
 *  - **Own microphone** (fallback, when the recognizer does not take a fed source): the recognizer opens the microphone
 *    and is restarted at once each time a session ends; what is said during the restart (a fraction of a second) is lost,
 *    and counted.
 *
 * Sound only ever lives in memory: chunks of 16-bit PCM in a queue (at most [MAX_QUEUE_MS]) and the pipe to the
 * recognizer. Nothing here opens a file, and nothing sends sound to the network (LiveNoAudioGuardTest pins both).
 *
 * All recognizer calls run on the main thread (Android requires it).
 */
// feature: live.room
class SusLiveEars(private val ctx: Context, private val out: Out) {
  interface Out {
    fun partial(text: String, at: Double)
    fun heard(text: String, t0: Double, t1: Double, lang: String)
    /** A session ended and the next began; [gapS] seconds nobody heard. */
    fun restarted(gapS: Double)
    fun status(s: Status)
  }

  enum class Status { STARTING, LISTENING, PAUSED, NO_RECOGNIZER, NO_PERMISSION, LANGUAGE_MISSING, CLOUD, STOPPED }

  private val main = Handler(Looper.getMainLooper())
  private var startedAt = 0L
  /** BCP 47 tag the recognizer is on now (en-US / ru-RU). */
  var language: String = "en-US"
    private set
  /** auto: Android 14+ language detection may switch between English and Russian. */
  private var auto = false
  private var running = false
  private var paused = false

  /** Fed (pipe) or own microphone; switches once to the latter if the recognizer refuses a fed source. */
  var fed = true
    private set
  /** No on-device recognizer at all: the system's (may send the sound to its servers; Suslik keeps nothing). */
  var cloud = false
    private set
  private var optionalExtras = true // formatting + language detection; dropped if the recognizer refuses them

  private var recognizer: SpeechRecognizer? = null
  private var session = 0
  private var sessionStart = 0L
  private var heardAny = false
  private var earlyFailures = 0
  private var lastFinalAt = 0.0
  private var endedAt = 0L
  private var detectHits = 0
  private var detected: String? = null

  // Fed mode: the microphone, a queue in memory, and the pipe of the current session.
  private var capture: Thread? = null
  private var writer: Thread? = null
  private val queue = ArrayDeque<ByteArray>()
  private val recent = ArrayDeque<ByteArray>() // the last REPLAY_MS written, for the next session
  private var sink: ParcelFileDescriptor? = null // the write end of the current session's pipe (non-blocking)
  private var readEnd: ParcelFileDescriptor? = null
  @Volatile private var loud = 0L // ms of sound above the speech threshold since the session began

  fun clock(): Double = if (startedAt == 0L) 0.0 else (SystemClock.elapsedRealtime() - startedAt) / 1000.0

  /** [lang]: en | ru | auto (auto starts in [fallback]: the phone's language). */
  fun start(lang: String, fallback: String) {
    if (running) return
    running = true
    startedAt = SystemClock.elapsedRealtime()
    auto = lang == "auto"
    language = tag(if (auto) fallback else lang)
    if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) {
      if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
        out.status(Status.NO_RECOGNIZER)
        running = false
        return
      }
      cloud = true
      fed = false
      out.status(Status.CLOUD)
    }
    out.status(Status.STARTING)
    if (fed) startCapture()
    begin()
  }

  fun stop() {
    if (!running) return
    running = false
    paused = false
    endSession(finalize = true)
    stopCapture()
    out.status(Status.STOPPED)
  }

  /** Hold-to-ask: the transcript stops hearing while he asks (what he says goes into the question instead). */
  fun pause() {
    if (!running || paused) return
    paused = true
    endSession(finalize = true)
    stopCapture()
    out.status(Status.PAUSED)
  }

  fun resume() {
    if (!running || !paused) return
    paused = false
    if (fed) startCapture()
    begin()
  }

  /** The other language by hand (the screen's EN/RU). */
  fun switchTo(lang: String) {
    auto = lang == "auto"
    if (lang == "auto") return
    val t = tag(lang)
    if (t == language) return
    language = t
    if (running && !paused) restart(gapless = true)
  }

  // ---------------------------------------------------------------- recognizer sessions

  private fun begin() {
    if (!running || paused) return
    val r = recognizer ?: (if (cloud) SpeechRecognizer.createSpeechRecognizer(ctx) else SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)).also {
      recognizer = it
    }
    val my = ++session
    r.setRecognitionListener(listener(my))
    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
      putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
      putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
      putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
      putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, !cloud)
      putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
      if (optionalExtras) {
        putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)
        if (auto && Build.VERSION.SDK_INT >= 34) {
          putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
          putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, arrayListOf("en-US", "ru-RU"))
        }
      }
      if (fed) {
        val pipe = ParcelFileDescriptor.createPipe()
        readEnd = pipe[0]
        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, RATE)
        putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
        // Non-blocking: a recognizer that stops reading must never hang the feed (the chunk waits for the next session).
        Os.fcntlInt(pipe[1].fileDescriptor, OsConstants.F_SETFL, OsConstants.O_NONBLOCK)
        attach(pipe[1])
      } else {
        putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 30L * 60_000L)
      }
    }
    sessionStart = SystemClock.elapsedRealtime()
    heardAny = false
    loud = 0
    Log.i("Suslik", "live ears: session $my (${if (fed) "fed" else if (cloud) "system" else "own mic"}, $language${if (auto) ", auto" else ""}${if (optionalExtras) "" else ", plain"})")
    try {
      r.startListening(intent)
    } catch (e: RuntimeException) {
      Log.w("Suslik", "live ears: start failed: ${e.javaClass.simpleName}")
      failed(my, SpeechRecognizer.ERROR_CLIENT)
    }
  }

  private fun listener(my: Int) = object : RecognitionListener {
    override fun onReadyForSpeech(params: Bundle?) {
      if (my != session) return
      if (endedAt > 0 && !fed) out.restarted((SystemClock.elapsedRealtime() - endedAt) / 1000.0)
      endedAt = 0
      out.status(if (cloud) Status.CLOUD else Status.LISTENING)
    }
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {} // never kept: sound stays in the recognizer
    override fun onEndOfSpeech() {}
    override fun onError(error: Int) { if (my == session) failed(my, error) }
    override fun onPartialResults(partialResults: Bundle?) {
      if (my != session) return
      val text = first(partialResults) ?: return
      heardAny = true
      out.partial(text, clock())
    }
    override fun onResults(results: Bundle?) {
      if (my != session) return
      first(results)?.let { final(it) }
      // A one-shot session (no segments): the next one now.
      sessionEnded(my)
    }
    override fun onSegmentResults(segmentResults: Bundle) {
      if (my != session) return
      first(segmentResults)?.let { final(it) }
    }
    override fun onEndOfSegmentedSession() { if (my == session) sessionEnded(my) }
    override fun onLanguageDetection(results: Bundle) {
      if (my != session || !auto || Build.VERSION.SDK_INT < 34) return
      val lang = results.getString(SpeechRecognizer.DETECTED_LANGUAGE) ?: return
      val level = results.getInt(SpeechRecognizer.LANGUAGE_DETECTION_CONFIDENCE_LEVEL, 0)
      val t = if (lang.startsWith("ru", true)) "ru-RU" else if (lang.startsWith("en", true)) "en-US" else return
      if (t == language || level < SpeechRecognizer.LANGUAGE_DETECTION_CONFIDENCE_LEVEL_CONFIDENT) { detectHits = 0; return }
      detectHits = if (detected == t) detectHits + 1 else 1
      detected = t
      if (detectHits >= 2) {
        Log.i("Suslik", "live ears: switching to $t (detected)")
        detectHits = 0
        language = t
        restart(gapless = true)
      }
    }
    override fun onEvent(eventType: Int, params: Bundle?) {}
  }

  private fun first(b: Bundle?): String? =
    b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

  private fun final(text: String) {
    heardAny = true
    earlyFailures = 0
    val t1 = maxOf(lastFinalAt, clock() - LATENCY_S)
    val words = text.split(' ').count { it.isNotBlank() }
    val t0 = maxOf(lastFinalAt, t1 - words * SECONDS_PER_WORD)
    lastFinalAt = t1
    out.heard(text, t0, t1, language.substring(0, 2))
  }

  private fun sessionEnded(my: Int) {
    if (my != session || !running || paused) return
    restart(gapless = fed)
  }

  private fun failed(my: Int, error: Int) {
    if (my != session || !running || paused) return
    val quick = SystemClock.elapsedRealtime() - sessionStart < 4000
    Log.i("Suslik", "live ears: session $my error $error${if (quick) " (early)" else ""}${if (heardAny) "" else ", nothing heard"}")
    when (error) {
      SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> { out.status(Status.NO_PERMISSION); stop(); return }
      SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
        if (optionalExtras) { optionalExtras = false; restart(gapless = fed); return }
        out.status(Status.LANGUAGE_MISSING)
        SusLiveLanguages.download(ctx, language)
        stop()
        return
      }
      SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> { restart(gapless = fed); return }
    }
    if (quick && !heardAny) {
      earlyFailures++
      // Refusals right at the start: first drop formatting / detection, then the fed source.
      if (earlyFailures == 2 && optionalExtras) optionalExtras = false
      else if (earlyFailures >= 3 && fed) {
        Log.i("Suslik", "live ears: the recognizer does not take a fed source, it opens the microphone itself")
        fed = false
        stopCapture()
        earlyFailures = 0
      } else if (earlyFailures >= 6) {
        out.status(Status.NO_RECOGNIZER)
        stop()
        return
      }
    }
    val wait = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_TOO_MANY_REQUESTS) 600L else 150L
    restart(gapless = fed, delayMs = wait)
  }

  /**
   * The next session. Fed: nothing is lost (the sound waits in memory), reported now; own microphone: the gap is
   * reported when the next session is ready (onReadyForSpeech).
   */
  private fun restart(gapless: Boolean, delayMs: Long = 0) {
    endSession(finalize = false)
    if (gapless) out.restarted(0.0) else endedAt = SystemClock.elapsedRealtime()
    main.postDelayed({ if (running && !paused) begin() }, delayMs)
  }

  /** Ends the current session: [finalize] asks for its last results (stop), else drops it (cancel). */
  private fun endSession(finalize: Boolean) {
    val r = recognizer
    session++ // results of the old session after this are ignored...
    if (finalize && r != null) {
      // ...except a stop's last words: take them under the next session number.
      val my = session
      r.setRecognitionListener(object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onError(error: Int) {}
        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onResults(results: Bundle?) { first(results)?.let { final(it) } }
        override fun onSegmentResults(segmentResults: Bundle) { first(segmentResults)?.let { final(it) } }
        override fun onEndOfSegmentedSession() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
      })
      runCatching { r.stopListening() }
      detach()
      main.postDelayed({ if (session == my) { runCatching { r.destroy() }; if (recognizer === r) recognizer = null } }, 1500)
    } else {
      runCatching { r?.cancel() }
      detach()
    }
    if (finalize) recognizer = null
  }

  // ---------------------------------------------------------------- fed mode: microphone → memory → pipe

  @SuppressLint("MissingPermission") // checked by the screen before starting; a refusal ends in NO_PERMISSION
  private fun startCapture() {
    if (capture != null) return
    val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    val rec = try {
      AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 8))
    } catch (e: RuntimeException) {
      null
    }
    if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
      rec?.release()
      out.status(Status.NO_PERMISSION)
      return
    }
    rec.startRecording()
    capture = Thread({
      val buf = ByteArray(CHUNK)
      while (!Thread.currentThread().isInterrupted) {
        val n = rec.read(buf, 0, buf.size)
        if (n <= 0) { if (n < 0) break; continue }
        val chunk = buf.copyOf(n)
        if (level(chunk) > SPEECH_LEVEL) loud += CHUNK_MS
        synchronized(queue) {
          queue.addLast(chunk)
          while (queue.size > MAX_QUEUE_MS / CHUNK_MS) queue.removeFirst()
          (queue as Object).notifyAll()
        }
      }
      rec.stop()
      rec.release()
    }, "live-mic").apply { start() }
    writer = Thread({
      while (!Thread.currentThread().isInterrupted) {
        val chunk: ByteArray
        val to: ParcelFileDescriptor
        synchronized(queue) {
          while ((queue.isEmpty() || sink == null) && !Thread.currentThread().isInterrupted) {
            try { (queue as Object).wait(200) } catch (e: InterruptedException) { return@Thread }
          }
          if (Thread.currentThread().isInterrupted) return@Thread
          chunk = queue.removeFirst()
          to = sink!!
        }
        var off = 0
        while (off < chunk.size) {
          try {
            off += Os.write(to.fileDescriptor, chunk, off, chunk.size - off)
          } catch (e: ErrnoException) {
            if (e.errno == OsConstants.EAGAIN && synchronized(queue) { sink === to } && !Thread.currentThread().isInterrupted) {
              try { Thread.sleep(10) } catch (x: InterruptedException) { return@Thread }
              continue
            }
            break // the session ended (EPIPE / closed) or moved on: the rest goes to the next one
          }
        }
        synchronized(queue) {
          if (off < chunk.size) {
            queue.addFirst(chunk.copyOfRange(off, chunk.size))
            if (sink === to) sink = null
          } else {
            recent.addLast(chunk)
            while (recent.size > REPLAY_MS / CHUNK_MS) recent.removeFirst()
          }
        }
      }
    }, "live-feed").apply { start() }
    // A fed session that hears speech but recognizes nothing for long: the recognizer ignores the fed source.
    main.postDelayed(object : Runnable {
      override fun run() {
        if (!running || paused || !fed) return
        if (!heardAny && loud > 25_000) {
          Log.i("Suslik", "live ears: 25 s of sound, nothing recognized from the fed source: own microphone")
          fed = false
          stopCapture()
          restart(gapless = false)
          return
        }
        main.postDelayed(this, 5000)
      }
    }, 5000)
  }

  private fun stopCapture() {
    capture?.interrupt()
    writer?.interrupt()
    capture = null
    writer = null
    synchronized(queue) { queue.clear(); recent.clear() }
    detach()
  }

  /** The next session's pipe: the last second again first, then whatever waited. */
  private fun attach(stream: ParcelFileDescriptor) {
    synchronized(queue) {
      val replay = recent.toList()
      recent.clear()
      for (c in replay.asReversed()) queue.addFirst(c)
      sink = stream
      (queue as Object).notifyAll()
    }
  }

  private fun detach() {
    val s: ParcelFileDescriptor?
    synchronized(queue) { s = sink; sink = null }
    runCatching { s?.close() }
    runCatching { readEnd?.close() }
    readEnd = null
  }

  companion object {
    const val RATE = 16_000
    const val CHUNK_MS = 20
    const val CHUNK = RATE * 2 * CHUNK_MS / 1000 // 640 bytes
    /** Sound waiting for the next session (in memory), at most. */
    const val MAX_QUEUE_MS = 30_000
    const val REPLAY_MS = 1_000
    const val LATENCY_S = 0.6
    const val SECONDS_PER_WORD = 0.38
    private const val SPEECH_LEVEL = 900.0

    fun tag(lang: String): String = if (lang.startsWith("ru")) "ru-RU" else "en-US"

    /** Root mean square of 16-bit little-endian samples. */
    fun level(pcm: ByteArray): Double {
      var sum = 0.0
      var n = 0
      var i = 0
      while (i + 1 < pcm.size) {
        val v = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort().toDouble()
        sum += v * v
        n++
        i += 2
      }
      return if (n == 0) 0.0 else Math.sqrt(sum / n)
    }
  }
}
