/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.live

import android.content.Context
import android.content.Intent
import android.os.Build
import android.speech.ModelDownloadListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import org.thunderdog.challegram.tool.UI

/**
 * Android's on-device speech packs for English and Russian (Android 13+ checkRecognitionSupport / triggerModelDownload):
 * whether each is on the phone, being downloaded, or can be. The recognizer itself downloads nothing; the system does,
 * once, after asking him if it needs to.
 */
object SusLiveLanguages {
  enum class Pack { INSTALLED, DOWNLOADING, AVAILABLE, MISSING, NO_RECOGNIZER, UNKNOWN }

  private val known = HashMap<String, Pack>()

  fun cached(tag: String): Pack = known[tag] ?: Pack.UNKNOWN

  /** [then] on the main thread. */
  fun check(ctx: Context, tag: String, then: (Pack) -> Unit) {
    UI.post {
      if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) {
        Log.i("Suslik", "live ears: no on-device recognizer (system recognizer: ${SpeechRecognizer.isRecognitionAvailable(ctx)})")
        known[tag] = Pack.NO_RECOGNIZER
        then(Pack.NO_RECOGNIZER)
        return@post
      }
      val r = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx) }.getOrNull() ?: run { then(Pack.NO_RECOGNIZER); return@post }
      val done = { p: Pack ->
        UI.post {
          known[tag] = p
          runCatching { r.destroy() }
          Log.i("Suslik", "live ears: $tag pack $p")
          then(p)
        }
      }
      try {
        r.checkRecognitionSupport(intent(tag), ctx.mainExecutor, object : RecognitionSupportCallback {
          override fun onSupportResult(s: RecognitionSupport) {
            done(when {
              s.installedOnDeviceLanguages.any { same(it, tag) } -> Pack.INSTALLED
              s.pendingOnDeviceLanguages.any { same(it, tag) } -> Pack.DOWNLOADING
              s.supportedOnDeviceLanguages.any { same(it, tag) } -> Pack.AVAILABLE
              else -> Pack.MISSING
            })
          }
          override fun onError(error: Int) = done(Pack.UNKNOWN)
        })
      } catch (e: RuntimeException) {
        done(Pack.UNKNOWN)
      }
    }
  }

  /** Asks the system to download the pack (it may ask him first). */
  fun download(ctx: Context, tag: String, then: ((Pack) -> Unit)? = null) {
    UI.post {
      if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) return@post
      val r = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx) }.getOrNull() ?: return@post
      known[tag] = Pack.DOWNLOADING
      try {
        if (Build.VERSION.SDK_INT >= 34) {
          r.triggerModelDownload(intent(tag), ctx.mainExecutor, object : ModelDownloadListener {
            override fun onProgress(completedPercent: Int) {}
            override fun onSuccess() { known[tag] = Pack.INSTALLED; then?.invoke(Pack.INSTALLED); runCatching { r.destroy() } }
            override fun onScheduled() { then?.invoke(Pack.DOWNLOADING); runCatching { r.destroy() } }
            override fun onError(error: Int) { known[tag] = Pack.UNKNOWN; then?.invoke(Pack.UNKNOWN); runCatching { r.destroy() } }
          })
        } else {
          r.triggerModelDownload(intent(tag))
          then?.invoke(Pack.DOWNLOADING)
          UI.post({ runCatching { r.destroy() } }, 3000)
        }
      } catch (e: RuntimeException) {
        Log.w("Suslik", "live ears: download $tag: ${e.javaClass.simpleName}")
        then?.invoke(Pack.UNKNOWN)
      }
    }
  }

  private fun same(a: String, tag: String) = a.equals(tag, true) || a.replace('_', '-').equals(tag, true) ||
    (a.length == 2 && tag.startsWith(a, true))

  private fun intent(tag: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
  }
}
