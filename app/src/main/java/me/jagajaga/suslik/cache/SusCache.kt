/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.cache

import android.content.Context
import me.jagajaga.suslik.core.Freshness
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * What the screens last showed, kept on the phone per signed-in account (owner, 2026-11-11: "not loading + we need
 * cache for meetings and people"; 2026-11-26: "all apps must be fast and work offline with cache"): People and
 * Meetings (the lists, a person's page, a recording's detail), and every section's GET answers through [SusGet]
 * (Graphs, Memory, Notes, Inbox, Favourites, Files, Settings, Connections), each with the server's ETag.
 * A screen draws what is here at once and refreshes in the background ([SusSync]).
 *
 * Entries are the server's JSON (Meetings) or the page's own JSON ([PeopleCodec]), one file each under
 * files/sus-cache/<account>/, newest kept up to [MAX_BYTES]. A naming or confirm action marks everything stale
 * ([invalidate]): the next screen still draws its entry, and says it is updating at once.
 */
// feature: cache.offline
object SusCache {
  const val MAX_BYTES = 48L * 1024 * 1024
  private const val PREFS = "suslik_cache"
  private const val KEY_STALE = "stale_before"

  /** [etag]: the server's validator for [text] (sent as If-None-Match, [SusGet]), null without one. */
  class Entry(val text: String, val savedAt: Long, val stale: Boolean, val etag: String? = null)

  private var app: Context? = null

  /** The app, once a screen called [init]. */
  val context: Context? get() = app
  private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "sus-cache").apply { isDaemon = true } }
  private val memory = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > 24
  }

  /** Called by the screens before they read anything. */
  @JvmStatic
  fun init(context: Context) {
    if (app == null) app = context.applicationContext
  }

  /** The account entries belong to: the demo, or the signed-in gateway and session (another sign-in, another cache). */
  internal fun account(): String? {
    if (me.jagajaga.suslik.settings.SusDemo.isActive) return "demo"
    val server = me.jagajaga.suslik.core.SusEngine.sessionServer() ?: return null
    val token = me.jagajaga.suslik.core.SusEngine.sessionToken() ?: return null
    return hash("$server|$token").take(16)
  }

  private fun dir(account: String): File? = app?.let { File(File(it.filesDir, "sus-cache"), account) }

  /** "people", "meeting-<id>", or a request path: a readable, unique file name. */
  internal fun fileName(key: String): String = Freshness.cacheFileName(key)

  private fun hash(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

  private fun staleBefore(): Long = app?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.getLong(KEY_STALE, 0L) ?: 0L

  /** The last saved [key] of this account, or null. Fast enough for the main thread (one file read). */
  @JvmStatic
  @Synchronized
  fun read(key: String): Entry? {
    val account = account() ?: return null
    val id = "$account/$key"
    val before = staleBefore()
    memory[id]?.let { return Entry(it.text, it.savedAt, it.savedAt < before, it.etag) }
    val f = dir(account)?.let { File(it, fileName(key)) } ?: return null
    val text = runCatching { f.readText() }.getOrNull() ?: return null
    val at = f.lastModified()
    val etag = runCatching { File(f.path + ".etag").takeIf { it.isFile }?.readText() }.getOrNull()
    memory[id] = Entry(text, at, false, etag)
    return Entry(text, at, at < before, etag)
  }

  /** Saves [text] as [key] with the server's [etag] (on a background thread; [read] sees it at once). */
  @JvmStatic
  @JvmOverloads
  @Synchronized
  fun write(key: String, text: String, etag: String? = null) {
    val account = account() ?: return
    val now = System.currentTimeMillis()
    val cached = memory["$account/$key"]
    if (cached != null && cached.text == text && cached.etag == etag) { touch(key); return } // nothing new: only fresher
    memory["$account/$key"] = Entry(text, now, false, etag)
    val d = dir(account) ?: return
    writer.execute {
      runCatching {
        d.mkdirs()
        val f = File(d, fileName(key))
        val tmp = File(d, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        f.setLastModified(now)
        val tag = File(f.path + ".etag")
        if (etag != null) tag.writeText(etag) else tag.delete()
        trim(d.parentFile)
      }.onFailure { android.util.Log.w("Suslik", "cache: write $key", it) }
    }
  }

  /** The server said [key] is still what is saved (a 304): it counts as fresh from now. */
  @JvmStatic
  @Synchronized
  fun touch(key: String) {
    val account = account() ?: return
    val now = System.currentTimeMillis()
    val e = memory["$account/$key"] ?: read(key) ?: return
    memory["$account/$key"] = Entry(e.text, now, false, e.etag)
    val f = dir(account)?.let { File(it, fileName(key)) } ?: return
    writer.execute { f.setLastModified(now) }
  }

  /** [key] is not to be kept (the server said no-store, or an older version saved what it must not): gone from every account. */
  @JvmStatic
  @Synchronized
  fun forget(key: String) {
    memory.keys.removeAll { it.substringAfter('/') == key }
    val root = app?.let { File(it.filesDir, "sus-cache") } ?: return
    writer.execute { runCatching { Freshness.forget(root, key) }.onFailure { android.util.Log.w("Suslik", "cache: forget", it) } }
  }

  /** [forget] [key] once per install, the first time this runs with [flag] (a cleanup after a fix). */
  @JvmStatic
  @Synchronized
  fun dropOnce(flag: String, key: String) {
    val p = app?.getSharedPreferences(PREFS, Context.MODE_PRIVATE) ?: return
    if (p.getBoolean(flag, false)) return
    forget(key)
    p.edit().putBoolean(flag, true).apply()
  }

  /** Something was named, confirmed or merged: every entry is old news (still drawn, refreshed at once). */
  @JvmStatic
  @Synchronized
  fun invalidate() {
    val now = System.currentTimeMillis()
    app?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.putLong(KEY_STALE, now + 1)?.apply()
    android.util.Log.i("Suslik", "cache: invalidated")
  }

  /** Newest first within [MAX_BYTES], across accounts; an emptied account folder goes too. */
  private fun trim(root: File?) {
    val files = root?.listFiles()?.flatMap { it.listFiles()?.toList().orEmpty() }?.filter { it.isFile && !it.name.endsWith(".etag") }
      ?.sortedByDescending { it.lastModified() } ?: return
    var total = 0L
    for (f in files) {
      total += f.length()
      if (total > MAX_BYTES) { f.delete(); File(f.path + ".etag").delete() }
    }
    root.listFiles()?.filter { it.isDirectory && it.list()?.isEmpty() == true }?.forEach { it.delete() }
  }
}
