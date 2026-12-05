/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.memory

import android.content.Context
import me.jagajaga.suslik.connect.SusConnect
import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.core.Graphs
import me.jagajaga.suslik.core.MemoryImport
import me.jagajaga.suslik.core.MemoryPage
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.settings.SusDemo
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI

/**
 * The side menu's badge on Memory: the last of the page's three answers (the import, the sources' opt-ins, data health)
 * and the core rule over them ([MemoryPage.attention]). The Memory page hands in what it loads; the side menu asks
 * again when it opens, at most once a minute. A missing answer (an older server, another account) counts as nothing to
 * say.
 */
// feature: memory.page
object SusMemoryBadge {
  private const val REFRESH_MS = 60_000L

  private var memoryImport: MemoryImport? = null
  private var overview: Connect.Overview? = null
  private var health: Graphs.Health? = null
  /** The sources' states (GET /api/v1/memory/sources): a behind or failed one is what the badge counts. */
  private var sources: me.jagajaga.suslik.core.MemorySources.All? = null
  private var fetched = 0L
  private val listeners = ArrayList<() -> Unit>()

  /** Whether the badge is on. */
  var isOn = false
    private set

  /** What needs him (empty: nothing), in the page's order. */
  fun reasons(): List<MemoryPage.Attention> = MemoryPage.attention(memoryImport, overview, health, sources)

  /** The page loaded something; null leaves that answer as it was. */
  fun update(m: MemoryImport? = null, o: Connect.Overview? = null, h: Graphs.Health? = null, s: me.jagajaga.suslik.core.MemorySources.All? = null) {
    if (m != null) memoryImport = m
    if (o != null) overview = o
    if (h != null) health = h
    if (s != null) sources = s
    recompute()
  }

  /** A demo state changed under it (suslik://settings/demo-memory-…): the next look asks again. */
  fun forget() {
    memoryImport = null
    overview = null
    health = null
    sources = null
    fetched = 0L
    recompute()
  }

  private fun recompute() {
    val on = MemoryPage.needsAttention(memoryImport, overview, health, sources)
    if (SusDemo.isActive) android.util.Log.i("Suslik", "memory badge: " + (if (on) "on " else "off ") + reasons().joinToString(",").ifEmpty { "-" })
    if (on != isOn) {
      isOn = on
      listeners.toList().forEach { it() }
    }
  }

  /** Runs when the badge comes or goes. */
  fun listen(l: () -> Unit) {
    listeners.add(l)
  }

  /** The side menu opens: ask the server again unless it was asked within a minute. */
  fun refresh(context: Context, tdlib: Tdlib) {
    val now = System.currentTimeMillis()
    if (now - fetched < REFRESH_MS) return
    fetched = now
    SusMemoryImport.load(tdlib) { a -> (a as? SusMemoryImport.Answer.Loaded)?.let { update(m = it.m) } }
    SusConnect.load(context) { o, _ -> if (o != null) update(o = o) }
    tdlib.client().send(SusFunctions.Api("GET", Graphs.HEALTH_PATH, null)) { r ->
      val h = (r as? TdApi.Text)?.let { runCatching { Graphs.parseHealth(it.text) }.getOrNull() } ?: return@send
      UI.post { update(h = h) }
    }
  }
}
