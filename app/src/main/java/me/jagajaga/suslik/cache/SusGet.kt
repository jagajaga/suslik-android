/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.cache

import me.jagajaga.suslik.core.Freshness
import me.jagajaga.suslik.core.SusFunctions
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.telegram.TdlibManager
import org.thunderdog.challegram.tool.UI

/**
 * A screen's GET, cache first (the offline-first contract): what the phone saved for [path] is handed over at once,
 * then the server is asked with If-None-Match (its saved ETag) in the background. A 304 keeps the copy (only its age
 * moves); a new answer is saved and handed over again, only when it differs. A failure keeps the copy and goes to the
 * screen's [SusSync] ("Offline · updated 5 min ago" / "Couldn't update · Retry"); with nothing saved the screen gets
 * a [Problem] whose words are the contract's ("You're offline. This page hasn't been saved…", "The server didn't
 * answer in 15 s."). A server without ETags answers in full every time.
 */
// feature: cache.offline, offline.cache
object SusGet {
  /** A load that failed with nothing saved: [text] is what the page says. */
  class Problem(val failure: Freshness.Failure, val code: Int, val serverMessage: String) {
    val text: String get() = Freshness.nothingSaved(failure, serverMessage)
  }

  /**
   * Kept on the phone: the server's answers, except what carries secrets (the contract's secret-bearing routes:
   * Secrets, Secure, a connection's sign-in, anything about tokens) and the engine's local answers.
   */
  fun cacheable(path: String): Boolean = Freshness.keepable(path)

  /**
   * [onAnswer] gets the JSON text (and whether it is the phone's copy): at once from the copy, then from the server if
   * it changed. [onFailure] only when nothing was saved. Both on the main thread, never after [owner] is destroyed.
   */
  fun get(owner: ViewController<*>, sync: SusSync?, path: String, onAnswer: (String, Boolean) -> Unit, onFailure: (Problem) -> Unit) =
    get(owner, sync, path, true, onAnswer, onFailure)

  /** [fromCache] false: the server's answer only (a page that shows its saved copy its own way); still saved. */
  fun get(owner: ViewController<*>, sync: SusSync?, path: String, fromCache: Boolean, onAnswer: (String, Boolean) -> Unit, onFailure: (Problem) -> Unit) {
    SusCache.init(owner.context())
    val saved = if (cacheable(path)) SusCache.read(path) else null
    if (saved != null && fromCache) {
      onAnswer(saved.text, true)
      sync?.shown(true)
      sync?.begin(path, saved.savedAt, saved.stale)
    }
    fetch(owner, sync, path, if (fromCache) saved else null, onAnswer, onFailure) // not shown: the whole answer
  }

  /**
   * [get] for code written against the engine's answer ([SusFunctions.Api] GET): [done] gets TdApi.Text (the copy, then
   * the server's if it changed) or, with nothing saved, a TdApi.Error with its code and the contract's words for a
   * network failure (the server's own message for its refusals).
   */
  fun send(owner: ViewController<*>, sync: SusSync?, path: String, done: (TdApi.Object) -> Unit) =
    get(owner, sync, path, { text, _ -> done(TdApi.Text(text)) }) { p ->
      done(TdApi.Error(p.code, if (p.failure == Freshness.Failure.SERVER) p.serverMessage else p.text))
    }

  private fun fetch(owner: ViewController<*>, sync: SusSync?, path: String, saved: SusCache.Entry?, onAnswer: (String, Boolean) -> Unit, onFailure: (Problem) -> Unit) {
    val client = runCatching { TdlibManager.instance().current().client() }.getOrNull()
    if (client == null) {
      if (saved == null) onFailure(Problem(Freshness.Failure.SERVER, 0, Freshness.notSignedIn()))
      return
    }
    client.send(SusFunctions.ApiGet(path, saved?.etag)) { r ->
      UI.post {
        if (owner.isDestroyed) return@post
        val answer = (r as? TdApi.Text)?.let { runCatching { JSONObject(it.text) }.getOrNull() }
        if (answer != null) {
          val status = answer.optInt("status")
          val etag = if (answer.isNull("etag")) null else answer.optString("etag")
          if (status == 304 && saved != null) {
            SusCache.touch(path)
            sync?.done(path)
            return@post
          }
          val body = if (answer.isNull("body")) "{}" else answer.optString("body")
          val cacheControl = if (answer.isNull("cacheControl")) null else answer.optString("cacheControl")
          if (Freshness.keepable(path, cacheControl)) SusCache.write(path, body, etag) else SusCache.forget(path)
          sync?.done(path)
          if (saved == null || body != saved.text) {
            onAnswer(body, false)
            sync?.shown(false)
          }
          return@post
        }
        val error = r as? TdApi.Error
        val failure = SusNet.failure(error?.code ?: 0, error?.message)
        if (saved != null) {
          sync?.failed(path, failure, saved.savedAt) { fetch(owner, sync, path, SusCache.read(path) ?: saved, onAnswer, onFailure) }
        } else {
          onFailure(Problem(failure, error?.code ?: 0, error?.message ?: ""))
        }
      }
    }
  }
}
