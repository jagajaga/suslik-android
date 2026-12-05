/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.connect

import android.content.Context
import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.core.DemoConnect
import me.jagajaga.suslik.core.Secrets
import me.jagajaga.suslik.core.SecretsClient
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.settings.SusDemo
import org.json.JSONObject
import org.thunderdog.challegram.tool.UI
import java.util.concurrent.Executors

/**
 * Settings ▸ Connections: the gateway's /api/v1/connect (suslik docs/API.md "Connections"), on the Secrets screens' own
 * line to the server (SecretsClient: the error's code, no sign-out on a refusal), the offline demo's connector in the
 * demo. Keeps the last overview for the pages and whether the server has Connections at all (the Settings row).
 * Nothing here logs a value: a token, a password and a Google code are sent once and dropped.
 */
// feature: connect.list
object SusConnect {
  private const val PREFS = "suslik_connect"
  /** Older versions saved the raw answer (sign-ins and all) under Connect.BASE, and an unscrubbed copy as "cache:…". */
  private const val RAW_COPY_DROPPED = "connect_raw_copy_dropped"
  private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "sus-connect").apply { isDaemon = true } }

  /** The last overview (null before the first answer). */
  var overview: Connect.Overview? = null
    private set

  /** Bounded waits (owner, 2026-11-26: "all apps must be fast and work offline with cache"): no page waits longer. */
  const val READ_SECONDS = 20
  /** A connector's sign-in or his own MCP server: the server talks to the other side first (up to ~45–120 s). */
  const val SLOW_SECONDS = 130
  private const val CALL_SECONDS = 45

  fun offlineText() = "No connection to your server. Try again in a moment."

  private fun client(seconds: Int): SecretsClient? {
    val late = "Your server did not answer in time. Try again in a moment."
    if (SusDemo.isActive) return SecretsClient(SecretsClient.timeouts(demoNet() ?: DemoConnect.INSTANCE, late), offlineText())
    val server = SusEngine.sessionServer() ?: return null
    val token = SusEngine.sessionToken() ?: return null
    return SecretsClient(SecretsClient.timeouts(SecretsClient.http(server, token, seconds), late), offlineText())
  }

  /** The demo's network down (feature cache.offline): no answer at once, or after the read timeout; null when up. */
  private fun demoNet(): SecretsClient.Transport? = when (SusDemo.net(null)) {
    "offline" -> SecretsClient.Transport { _, _, _ -> throw java.io.IOException("Network error: Unable to resolve host") }
    "hang" -> SecretsClient.Transport { _, _, _ -> Thread.sleep(SusDemo.HANG_MS); throw java.net.SocketTimeoutException("timeout") }
    else -> null
  }

  /** The slow calls run on their own line: a page's polling is not held up behind a 2-minute check. */
  private val slowIo = Executors.newSingleThreadExecutor { r -> Thread(r, "sus-connect-slow").apply { isDaemon = true } }

  /** One call off the main thread, at most [seconds] (0: the usual 45 s); [then] runs on it with the outcome. */
  fun call(method: String, path: String, body: JSONObject?, seconds: Int = 0, then: (SecretsClient.Result) -> Unit) {
    val text = body?.toString()
    val limit = if (seconds > 0) seconds else CALL_SECONDS
    (if (limit > CALL_SECONDS) slowIo else io).execute {
      val r = client(limit)?.call(method, path, text)
        ?: SecretsClient(SecretsClient.Transport { _, _, _ -> throw java.io.IOException() }, "Not signed in.").get(path)
      UI.post { then(r) }
    }
  }

  // ---------------------------------------------------------------- the phone's copy (fast, and offline)

  private fun server(): String = SusEngine.sessionServer() ?: ""

  /**
   * The last answer kept on this phone for the server signed in to (no sign-ins in it: Connect.cacheable), marked as
   * not confirmed; null when there is none. Pages draw it at once and refresh behind it.
   */
  fun cached(c: Context): Connect.Overview? {
    val p = prefs(c)
    val key = server().ifEmpty { return null }
    return Connect.cached(p.getString("copy:$key", null), p.getLong("copyAt:$key", 0L))
  }

  /** What a page draws before its first answer: this run's last answer, else the phone's copy. */
  fun known(c: Context): Connect.Overview? = overview ?: cached(c)

  /** The catalog to draw: the server's, else the one the app ships (every state unknown); null when the server has none. */
  fun catalog(o: Connect.Overview?): Connect.More? = if (o == null) bundled else o.more

  private val bundled: Connect.More? by lazy { Connect.bundledMore() }

  /** The extensions catalogue the app ships (connect/catalog.json: every one off, nothing confirmed). */
  private val bundledExtensions: me.jagajaga.suslik.core.Extensions? by lazy { me.jagajaga.suslik.core.Extensions.bundled() }

  /** The extension [id] as last known: the server's answer this run, else the one the app ships; null when neither has it. */
  fun extension(id: String): me.jagajaga.suslik.core.Extensions.Extension? = overview?.extension(id) ?: bundledExtensions?.get(id)

  // ---------------------------------------------------------------- the setup step's local "skipped"

  fun skipped(c: Context, id: String): Boolean = prefs(c).getBoolean("skipped:${server()}:$id", false)

  fun setSkipped(c: Context, id: String, on: Boolean) {
    prefs(c).edit().putBoolean("skipped:${server()}:$id", on).apply()
  }

  private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  /** The server answered Connections before (the Settings row is there as soon as the page opens). */
  fun isAvailable(c: Context): Boolean = prefs(c).getBoolean("available", false)

  /**
   * GET /api/v1/connect. [then] gets the overview, or null with the problem; a server without the connector (501
   * not_enabled) or another account (403 owner_only) hides the row from then on. With a page's [sync] (feature
   * cache.offline): the phone's copy first ([then] at once), the server's after it; a failure keeps the copy and tells
   * [sync]; with nothing saved, a network failure says the contract's words. [reply] hears the server's own outcome
   * only, once per request, also the failure that keeps the copy (never the copy itself).
   */
  fun load(c: Context, sync: me.jagajaga.suslik.cache.SusSync? = null, reply: ((Connect.Overview?, Secrets.Problem?) -> Unit)? = null,
           then: (Connect.Overview?, Secrets.Problem?) -> Unit) {
    me.jagajaga.suslik.cache.SusCache.init(c)
    dropRawCopy(c)
    val saved = if (sync != null) me.jagajaga.suslik.cache.SusCache.read(Connect.PHONE_COPY) else null
    val shown = saved?.let { runCatching { Connect.overview(JSONObject(it.text)) }.getOrNull() }
    if (shown != null && saved != null) {
      overview = shown
      then(shown, null)
      sync?.shown(true)
      sync?.begin(Connect.BASE, saved.savedAt, saved.stale)
    }
    call("GET", Connect.BASE, null, READ_SECONDS) { r ->
      val o = if (r.ok()) Connect.overview(r.json()) else null
      if (o != null) {
        overview = o
        val key = server()
        val kept = Connect.cacheable(r.json())
        val e = prefs(c).edit().putBoolean("available", true)
        if (key.isNotEmpty() && kept != null) e.putString("copy:$key", kept).putLong("copyAt:$key", System.currentTimeMillis())
        e.apply()
        if (kept != null) me.jagajaga.suslik.cache.SusCache.write(Connect.PHONE_COPY, kept)
        sync?.done(Connect.BASE)
      } else if (r.problem?.action == Secrets.Action.HIDE) {
        overview = null
        val key = server()
        prefs(c).edit().putBoolean("available", false).remove("copy:$key").remove("copyAt:$key").apply()
        me.jagajaga.suslik.cache.SusCache.forget(Connect.PHONE_COPY)
      }
      reply?.invoke(o, r.problem)
      if (o == null && shown != null && r.problem?.action != Secrets.Action.HIDE) {
        val p = r.problem
        sync?.failed(Connect.BASE, me.jagajaga.suslik.cache.SusNet.failure(p?.status ?: 0, if ((p?.status ?: 0) == 0) "network error" else p?.message), saved?.savedAt ?: 0L) { load(c, sync, reply, then) }
        return@call
      }
      val problem = if (o != null) null else r.problem?.let { p ->
        if (p.status == 0 && sync != null) Secrets.problem(0, null, null, me.jagajaga.suslik.cache.SusGet.Problem(me.jagajaga.suslik.cache.SusNet.failure(0, "network error"), 0, "").text) else p
      } ?: Secrets.problem(500, null, null, "Not an answer about connections.")
      then(o, problem)
    }
  }

  /**
   * Once per install: what older versions kept with the sign-ins in it goes (the raw answer in files/sus-cache, the
   * prefs' "cache:<server>" copies saved before extensions and his own servers' paths were scrubbed).
   */
  private fun dropRawCopy(c: Context) {
    val p = prefs(c)
    if (p.getBoolean(RAW_COPY_DROPPED, false)) return
    me.jagajaga.suslik.cache.SusCache.dropOnce(RAW_COPY_DROPPED, Connect.BASE)
    val e = p.edit()
    p.all.keys.filter { it.startsWith("cache:") || it.startsWith("cacheAt:") }.forEach { e.remove(it) }
    e.putBoolean(RAW_COPY_DROPPED, true).apply()
  }

  /** "2 connected · 1 needs you", the Settings row's line. */
  fun summary(o: Connect.Overview?): String {
    // before the server answered: say so, never a list of names that reads like a state
    if (o == null) return "Loading…"
    val (ok, needs, _) = Connect.counts(o).let { Triple(it[0], it[1], it[2]) }
    val moving = o.connections.count { Connect.tone(it) == Connect.Tone.MOVING }
    return listOfNotNull(
      "$ok connected",
      needs.takeIf { it > 0 }?.let { if (it == 1) "1 needs you" else "$it need you" },
      moving.takeIf { it > 0 }?.let { "$it in progress" }
    ).joinToString(" · ")
  }

  /** The row's title in the phone's language (the server's title is English). */
  fun title(id: String, fallback: String): String = when (id) {
    "google" -> "Google"
    "whatsapp" -> "WhatsApp"
    "telegram" -> "Telegram account"
    "bot" -> "Telegram bot"
    "meetings" -> "Meeting notes"
    "tailnet" -> "Tailscale"
    else -> fallback
  }

  /** Forget everything (sign-out, another account, the demo's reset). */
  fun reset() {
    overview = null
  }
}
