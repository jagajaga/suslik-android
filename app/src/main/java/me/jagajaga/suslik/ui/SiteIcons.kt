/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import org.thunderdog.challegram.tool.UI
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

/**
 * The little icon of a web site, for the chips of an answer's sources ([SusSources]). Only the gateway is asked
 * (`GET /api/v1/site-icon?host=…`, signed in as ever): the site itself never learns that someone read about it. What came
 * is kept on disk for a month, a site without an icon is not asked about again for a day.
 */
// feature: chat.sources
object SiteIcons {
  private const val KEEP_MS = 30L * 86400000L
  private const val NONE_MS = 86400000L
  private const val RETRY_MS = 600000L
  private const val MAX_BYTES = 512 * 1024L

  private val main = Handler(Looper.getMainLooper())
  private val worker = Executors.newSingleThreadExecutor()
  private val icons = LruCache<String, Bitmap>(64)

  // Main thread only.
  private val askedAgainAt = HashMap<String, Long>()
  private val waiting = HashMap<String, MutableList<WeakReference<Runnable>>>()

  /** The host of [url] as the gateway wants it, or null: letters, digits, dots and dashes of a real domain. */
  internal fun hostOf(url: String): String? {
    val host = runCatching { java.net.IDN.toASCII(Uri.parse(url).host ?: return null) }.getOrNull()?.lowercase(java.util.Locale.ROOT) ?: return null
    return if (host.length <= 253 && host.contains('.') && HOST.matches(host)) host else null
  }

  private val HOST = Regex("[a-z0-9]([a-z0-9.-]*[a-z0-9])?")

  /** The icon if it is here; otherwise null, and [changed] runs on the main thread once it is. Called while drawing. */
  fun of(url: String, changed: Runnable?): Bitmap? {
    val host = hosts[url] ?: (hostOf(url) ?: "").also { if (hosts.size > 500) hosts.clear(); hosts[url] = it }
    if (host.isEmpty()) return null
    icons[host]?.let { return it }
    if (Looper.myLooper() !== Looper.getMainLooper()) return null
    val now = System.currentTimeMillis()
    val already = waiting[host]
    if (already != null) {
      if (changed != null && already.none { it.get() === changed }) already.add(WeakReference(changed))
      return null
    }
    if ((askedAgainAt[host] ?: 0L) > now) return null
    waiting[host] = if (changed == null) ArrayList() else arrayListOf(WeakReference(changed))
    worker.execute { load(host) }
    return null
  }

  private val hosts = HashMap<String, String>()

  private fun dir() = File(UI.getContext().applicationContext.cacheDir, "site-icons")

  private fun load(host: String) {
    val file = File(dir(), "$host.png")
    val none = File(dir(), "$host.none")
    val now = System.currentTimeMillis()
    if (file.lastModified() > now - KEEP_MS) decode(file)?.let { done(host, it, 0L); return }
    if (none.lastModified() > now - NONE_MS) { done(host, null, none.lastModified() + NONE_MS); return }
    dir().mkdirs()
    val part = File(dir(), "$host.part")
    SusApi.fetch("/api/v1/site-icon?host=" + SusApi.q(host), part) { saved, err ->
      worker.execute {
        val icon = saved?.let { decode(it) }
        if (icon != null) {
          part.renameTo(file)
          done(host, icon, 0L)
        } else {
          part.delete()
          val missing = saved != null || err?.status == 404
          if (missing) runCatching { none.delete(); none.createNewFile() }
          done(host, null, System.currentTimeMillis() + if (missing) NONE_MS else RETRY_MS)
        }
      }
    }
  }

  private fun decode(file: File): Bitmap? {
    if (!file.isFile || file.length() > MAX_BYTES) return null
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, size)
    val side = Math.max(size.outWidth, size.outHeight)
    if (side <= 0 || side > 4096) return null
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = Math.max(1, side / 96) })
  }

  private fun done(host: String, icon: Bitmap?, again: Long) {
    main.post {
      if (icon != null) icons.put(host, icon) else askedAgainAt[host] = again
      waiting.remove(host)?.let { if (icon != null) for (w in it) w.get()?.run() }
    }
  }
}
