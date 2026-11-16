/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.cache

import android.content.Context
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * What People and Meetings last showed, kept on the phone per signed-in account (owner, 2026-11-11: "not loading + we
 * need cache for meetings and people"): the lists, a person's page, a recording's detail (its summary and transcript).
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

  class Entry(val text: String, val savedAt: Long, val stale: Boolean)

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
  internal fun fileName(key: String): String = key.replace(Regex("[^A-Za-z0-9._-]"), "_").take(60) + "-" + hash(key).take(10) + ".json"

  private fun hash(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

  private fun staleBefore(): Long = app?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.getLong(KEY_STALE, 0L) ?: 0L

  /** The last saved [key] of this account, or null. Fast enough for the main thread (one file read). */
  @JvmStatic
  @Synchronized
  fun read(key: String): Entry? {
    val account = account() ?: return null
    val id = "$account/$key"
    val before = staleBefore()
    memory[id]?.let { return Entry(it.text, it.savedAt, it.savedAt < before) }
    val f = dir(account)?.let { File(it, fileName(key)) } ?: return null
    val text = runCatching { f.readText() }.getOrNull() ?: return null
    val at = f.lastModified()
    memory[id] = Entry(text, at, false)
    return Entry(text, at, at < before)
  }

  /** Saves [text] as [key] (on a background thread; [read] sees it at once). */
  @JvmStatic
  @Synchronized
  fun write(key: String, text: String) {
    val account = account() ?: return
    val now = System.currentTimeMillis()
    val cached = memory["$account/$key"]
    if (cached != null && cached.text == text && cached.savedAt >= staleBefore()) return // nothing new
    memory["$account/$key"] = Entry(text, now, false)
    val d = dir(account) ?: return
    writer.execute {
      runCatching {
        d.mkdirs()
        val f = File(d, fileName(key))
        val tmp = File(d, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        f.setLastModified(now)
        trim(d.parentFile)
      }.onFailure { android.util.Log.w("Suslik", "cache: write $key", it) }
    }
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
    val files = root?.listFiles()?.flatMap { it.listFiles()?.toList().orEmpty() }?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: return
    var total = 0L
    for (f in files) {
      total += f.length()
      if (total > MAX_BYTES) f.delete()
    }
    root.listFiles()?.filter { it.isDirectory && it.list()?.isEmpty() == true }?.forEach { it.delete() }
  }
}
