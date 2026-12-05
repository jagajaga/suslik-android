/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.memory

import android.content.Context
import me.jagajaga.suslik.cache.SusCache
import me.jagajaga.suslik.core.MemorySources
import me.jagajaga.suslik.core.MemorySourcesQueue
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.settings.SusDemo
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI

/**
 * The sources' setup on the phone (owner, 2026-11-26: "all apps must be fast and work offline with cache"): the last
 * GET /api/v1/memory/sources answer, kept with the app's page cache ([SusCache], per account), so Data health's rows
 * and a source's page show at once and offline; and the changes made while the server could not be reached
 * (core [MemorySourcesQueue], kept there too), sent in order by [flush] when it can be reached again. A change the
 * server refuses for good is dropped and said; one it takes updates the kept answer.
 */
// feature: memory.sources
object SusSourcesStore {
  private const val LIST_KEY = "memory-sources"
  private const val QUEUE_KEY = "memory-sources-queue"

  class Kept(val all: MemorySources.All, val savedAt: Long)

  private var queue: MemorySourcesQueue? = null
  private var flushing = false

  fun queue(context: Context): MemorySourcesQueue {
    SusCache.init(context)
    return queue ?: MemorySourcesQueue.parse(SusCache.read(QUEUE_KEY)?.text).also { queue = it }
  }

  private fun saveQueue() {
    queue?.let { SusCache.write(QUEUE_KEY, it.toJson()) }
  }

  private var lastKept: Kept? = null
  private var lastText: String? = null

  /** The kept list, or null (nothing yet, another account). */
  fun kept(context: Context): Kept? {
    SusCache.init(context)
    val e = SusCache.read(LIST_KEY) ?: return null
    // read once per answer kept: list rows ask for a source's state on every bind
    lastKept?.takeIf { it.savedAt == e.savedAt && lastText == e.text }?.let { return it }
    val all = runCatching { MemorySources.parseAll(e.text) }.getOrNull() ?: return null
    return Kept(all, e.savedAt).also { lastKept = it; lastText = e.text }
  }

  /** The server's list, kept. */
  fun keepList(context: Context, json: String) {
    SusCache.init(context)
    SusCache.write(LIST_KEY, json)
  }

  /** One source the server answered with, put into the kept list in its place. */
  fun keepSource(context: Context, s: MemorySources.Source) {
    SusCache.init(context)
    val text = SusCache.read(LIST_KEY)?.text ?: return
    runCatching {
      val o = JSONObject(text)
      val a = o.optJSONArray("sources") ?: JSONArray()
      for (i in 0 until a.length()) if (a.optJSONObject(i)?.optString("id") == s.id) a.put(i, JSONObject(s.json))
      SusCache.write(LIST_KEY, o.toString())
    }
  }

  /** Keeps [r] to send ([flush] tries at once); false for removing, which never waits. */
  /**
   * The memory state of source [id] as the sources list has it (the one every screen reads); a server without the list:
   * [fallback], the connector's or module's own copy built into the same shape ([me.jagajaga.suslik.core.MemorySources.State.of]).
   */
  fun stateOf(context: Context, id: String?, fallback: () -> me.jagajaga.suslik.core.MemorySources.State): me.jagajaga.suslik.core.MemorySources.State =
    id?.takeIf { it.isNotEmpty() }?.let { kept(context)?.all?.get(it)?.let { s -> marked(s).state } } ?: fallback()

  /**
   * [s] as every screen says it: while its connection is off in Settings ▸ Connections (as last loaded), "Not connected",
   * never the server's "Up to date" ([MemorySources.markConnection]).
   */
  fun marked(s: MemorySources.Source): MemorySources.Source = s.also { src ->
    MemorySources.markConnection(src, src.connection?.let { me.jagajaga.suslik.connect.SusConnect.overview?.isOff(it.id) } == true)
  }

  fun marked(all: MemorySources.All?): MemorySources.All? = all?.also { a -> a.sources.forEach { marked(it) } }

  /** The same where no screen is at hand (a list row): the app's context, once a screen opened the cache. */
  fun stateOf(id: String?, fallback: () -> me.jagajaga.suslik.core.MemorySources.State): me.jagajaga.suslik.core.MemorySources.State =
    SusCache.context?.let { stateOf(it, id, fallback) } ?: fallback()

  fun enqueue(context: Context, r: MemorySources.Request): Boolean {
    val ok = queue(context).add(r, System.currentTimeMillis())
    if (ok) saveQueue()
    if (SusDemo.isActive) android.util.Log.i("Suslik", "memory source queued $r ok=$ok")
    return ok
  }

  /**
   * Sends what waits, oldest first, one at a time. [answered] gets each source the server sent back; [finished] whether
   * the server could be reached (false: offline, the rest waits). A refusal (not a lost connection) drops that change
   * and is shown as [refused].
   */
  fun flush(context: Context, tdlib: Tdlib, answered: (MemorySources.Source) -> Unit, refused: (String) -> Unit, finished: (Boolean) -> Unit) {
    val q = queue(context)
    if (flushing) return
    val next = q.items().firstOrNull()
    if (next == null) {
      finished(true)
      return
    }
    flushing = true
    if (SusDemo.isActive) android.util.Log.i("Suslik", "memory source send ${next.method} ${next.path} ${next.body}")
    tdlib.client().send(SusFunctions.Api(next.method, next.path, next.body)) { r ->
      val s = (r as? TdApi.Text)?.let { runCatching { MemorySources.parseSource(it.text) }.getOrNull() }
      UI.post {
        flushing = false
        val error = r as? TdApi.Error
        if (s == null && error != null && MemorySourcesQueue.unreachable(error.code)) {
          if (SusDemo.isActive) android.util.Log.i("Suslik", "memory source offline: ${q.items().size} waiting")
          finished(false)
          return@post
        }
        q.done(next)
        saveQueue()
        if (s != null) {
          keepSource(context, s)
          answered(s)
        } else {
          refused(me.jagajaga.suslik.core.PlainReason.of(error, me.jagajaga.suslik.core.PlainReason.UNREADABLE))
        }
        flush(context, tdlib, answered, refused, finished)
      }
    }
  }
}
