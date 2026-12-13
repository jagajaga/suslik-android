/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.memory

import android.content.Context
import me.jagajaga.suslik.cache.SusCache
import me.jagajaga.suslik.core.Contours
import me.jagajaga.suslik.core.ContoursQueue
import me.jagajaga.suslik.core.GatewayError
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.settings.SusDemo
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI

/**
 * Memory ▸ Contours on the phone (§15.4, the offline-first contract): the answers are ordinary cached reads (the
 * screens' GETs go through [me.jagajaga.suslik.cache.SusGet], so they draw the phone's copy at once); the changes go
 * through here. A change that can wait (his review answers and quotable marks, a contour's name and flags, a source's
 * floor, his statements) is kept in core [ContoursQueue] with its own Idempotency-Key, drawn at once by the screens
 * (the queue's overlays) and sent oldest first, now or when the server can be reached again. One that needs the server
 * first (a preview, asking for a proposal, a description, merge, split, delete or add: core [Contours.needsServer]) is
 * sent at once and, unreachable, refused with the answer's own `words.needsServer`.
 *
 * An answer that is "the page" (or the floors, or the statements) is kept as that page's copy, so every screen shows it
 * next. A refusal (not a lost connection) drops the change and reaches the screen that is open, with the gateway's
 * error answer (a 409's contour as it is now, a statement's `names_someone`).
 */
// feature: contours.review, contours.edit, contours.floors, contours.quote, statements.edit
object SusContoursStore {
  private const val QUEUE_KEY = "contours-queue"

  /** What an open screen hears about the changes it sent. */
  interface Listener {
    /** The server took [r]; [json] is its answer (already kept when it is a page). */
    fun answered(r: Contours.Request, json: String)

    /** The server refused [r] for good: its error answer. */
    fun refused(r: Contours.Request, e: GatewayError, body: String)
  }

  private var queue: ContoursQueue? = null
  private var flushing = false
  /** The screen on top, which hears what comes back (a screen that closes stops listening). */
  var listener: Listener? = null

  fun queue(context: Context): ContoursQueue {
    SusCache.init(context)
    return queue ?: ContoursQueue.parse(SusCache.read(QUEUE_KEY)?.text).also { queue = it }
  }

  private fun saveQueue() {
    queue?.let { SusCache.write(QUEUE_KEY, it.toJson()) }
  }

  /** The kept page (the last GET /api/v1/contours or a change's answer), or null. */
  fun keptPage(context: Context): Contours.Page? {
    SusCache.init(context)
    val text = SusCache.read(Contours.PATH)?.text ?: return null
    return runCatching { queue(context).apply(Contours.parsePage(text)) }.getOrNull()
  }

  /** The words of the last page kept (for a refusal when nothing else is at hand). */
  fun keptWords(context: Context): Contours.Words = keptPage(context)?.words ?: Contours.Words.NONE

  /** A server without circles (404): no copy is kept, so the Memory page shows no entry. */
  fun forget() {
    SusCache.forget(Contours.PATH)
  }

  /** Keeps an answer as the copy of the page it is, when it is one. */
  private fun keep(r: Contours.Request, json: String) {
    val o = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return
    when {
      r.method == "GET" -> {}
      r.path.startsWith(Contours.STATEMENTS) -> SusCache.write(Contours.STATEMENTS, json)
      r.path == Contours.FLOORS -> SusCache.write(Contours.FLOORS, json)
      o.has("state") && o.has("contours") && o.has("words") && o.has("links") -> SusCache.write(Contours.PATH, json)
    }
  }

  /** Keeps [r] to send and sends what waits; false when it needs the server first (send it with [now]). */
  fun enqueue(context: Context, tdlib: Tdlib, r: Contours.Request): Boolean {
    val ok = queue(context).add(r, System.currentTimeMillis())
    if (SusDemo.isActive) android.util.Log.i("Suslik", "contours queued $r ok=$ok")
    if (!ok) return false
    saveQueue()
    flush(context, tdlib)
    return true
  }

  /**
   * Sends [r] now (what needs the server first). [done] gets the answer, or the error answer and whether the server
   * could not be reached at all (then the screen says `words.needsServer`).
   */
  fun now(tdlib: Tdlib, r: Contours.Request, done: (json: String?, error: GatewayError?, body: String, unreachable: Boolean) -> Unit) {
    if (SusDemo.isActive) android.util.Log.i("Suslik", "contours send $r")
    val f = SusFunctions.Api(r.method, r.path, r.body, true)
    f.idempotencyKey = if (r.method == "GET") null else java.util.UUID.randomUUID().toString()
    tdlib.client().send(f) { res ->
      UI.post {
        val text = (res as? TdApi.Text)?.text
        if (text != null) {
          keep(r, text)
          done(text, null, "", false)
          return@post
        }
        val e = res as? TdApi.Error
        val body = e?.message.orEmpty()
        val g = GatewayError.of(e?.code ?: 0, body)
        done(null, g, body, ContoursQueue.unreachable(e?.code ?: 0, body))
      }
    }
  }

  /** Sends what waits, oldest first, one at a time; offline, the rest waits for the next try. */
  fun flush(context: Context, tdlib: Tdlib, finished: ((Boolean) -> Unit)? = null) {
    val q = queue(context)
    if (flushing) return
    val next = q.items().firstOrNull()
    if (next == null) {
      finished?.invoke(true)
      return
    }
    flushing = true
    val r = next.request()
    if (SusDemo.isActive) android.util.Log.i("Suslik", "contours send ${next.method} ${next.path} ${next.body} key=${next.idem}")
    val f = SusFunctions.Api(next.method, next.path, next.body, true)
    f.idempotencyKey = next.idem // the same key on every try of this change
    tdlib.client().send(f) { res ->
      UI.post {
        flushing = false
        val text = (res as? TdApi.Text)?.text
        val e = res as? TdApi.Error
        if (text == null && e != null && ContoursQueue.unreachable(e.code, e.message)) {
          if (SusDemo.isActive) android.util.Log.i("Suslik", "contours offline: ${q.size()} waiting")
          finished?.invoke(false)
          return@post
        }
        q.done(next)
        saveQueue()
        if (text != null) {
          keep(r, text)
          listener?.answered(r, text)
        } else {
          val body = e?.message.orEmpty()
          if (SusDemo.isActive) android.util.Log.i("Suslik", "contours refused ${e?.code} $body")
          listener?.refused(r, GatewayError.of(e?.code ?: 0, body), body)
        }
        flush(context, tdlib, finished)
      }
    }
  }
}
