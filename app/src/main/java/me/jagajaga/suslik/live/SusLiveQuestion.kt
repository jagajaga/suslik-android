/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.live

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log

/**
 * Hold to ask: while he holds, Android's recognizer (on the device when it has one) hears a question; on release it
 * gives the words. The live transcript is paused meanwhile, so what he asks is not written into the meeting. Words only,
 * the sound stays in the recognizer.
 */
class SusLiveQuestion(private val ctx: Context, private val lang: String, private val onText: (String) -> Unit, private val onDone: (String?) -> Unit) {
  private var r: SpeechRecognizer? = null
  private var last = ""
  private var finished = false

  fun begin() {
    val onDevice = SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)
    if (!onDevice && !SpeechRecognizer.isRecognitionAvailable(ctx)) { finish(null); return }
    val rec = if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx) else SpeechRecognizer.createSpeechRecognizer(ctx)
    r = rec
    rec.setRecognitionListener(object : RecognitionListener {
      override fun onReadyForSpeech(params: Bundle?) {}
      override fun onBeginningOfSpeech() {}
      override fun onRmsChanged(rmsdB: Float) {}
      override fun onBufferReceived(buffer: ByteArray?) {}
      override fun onEndOfSpeech() {}
      override fun onError(error: Int) {
        Log.i("Suslik", "live question: error $error")
        finish(last.ifEmpty { null })
      }
      override fun onPartialResults(partialResults: Bundle?) {
        partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
          last = it
          onText(it)
        }
      }
      override fun onResults(results: Bundle?) {
        val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() } ?: last
        finish(t.ifEmpty { null })
      }
      override fun onEvent(eventType: Int, params: Bundle?) {}
    })
    rec.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
      putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
      putExtra(RecognizerIntent.EXTRA_LANGUAGE, SusLiveEars.tag(lang))
      putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
      putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, onDevice)
      // He decides when the question is over (release), not a pause.
      putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 10_000L)
      putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 10_000L)
    })
  }

  /** Released: the words come in onDone. */
  fun release() {
    runCatching { r?.stopListening() }
  }

  fun cancel() {
    finished = true
    runCatching { r?.cancel() }
    runCatching { r?.destroy() }
    r = null
  }

  private fun finish(text: String?) {
    if (finished) return
    finished = true
    runCatching { r?.destroy() }
    r = null
    onDone(text?.trim())
  }
}
