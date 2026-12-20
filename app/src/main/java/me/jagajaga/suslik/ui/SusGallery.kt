/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.Toast
import me.jagajaga.suslik.core.CardMedia
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.loader.ImageGalleryFile
import org.thunderdog.challegram.mediaview.MediaViewController
import org.thunderdog.challegram.mediaview.data.MediaItem
import org.thunderdog.challegram.mediaview.data.MediaStack
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.Screen
import java.io.File
import java.net.InetAddress
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Both surfaces use this strip and open the ordinary Telegram X media stack. */
internal class SusGallery(private val entries: List<CardMedia>) {
  private val requested = mutableSetOf<String>()
  private var opening = false
  val count = minOf(entries.size, 4)
  val height = Screen.dp(88f)
  private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

  fun draw(c: Canvas, width: Int, top: Int, cache: File, redraw: () -> Unit) {
    val gap = Screen.dp(4f).toFloat()
    val size = minOf((width - gap * (count + 1)) / count, height - 2 * gap)
    val left = (width - (size + gap) * count + gap) / 2f
    for (i in 0 until count) {
      val x = left + i * (size + gap)
      val y = top + (height - size) / 2f
      val box = RectF(x, y, x + size, y + size)
      drawTile(c, i, count, box, cache, redraw)
    }
  }

  fun drawTile(c: Canvas, i: Int, visible: Int, box: RectF, cache: File, redraw: () -> Unit) {
    if (box.isEmpty) return
    val e = entries[i]
    val src = e.preview.ifBlank { if (e.video) "" else e.url }
    val bitmap = thumbnails.get(src)
    if (bitmap == null && src.isNotEmpty() && requested.add(src)) workers.execute {
      val thumb = runCatching {
        val path = fetch(cache, src, false).absolutePath
        val options = dimensions(path)
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 400) options.inSampleSize *= 2
        options.inJustDecodeBounds = false
        BitmapFactory.decodeFile(path, options)
      }.getOrNull()
      if (thumb != null) {
        thumbnails.put(src, thumb)
        main.post { redraw() }
      }
    }
    paint.color = Color.DKGRAY
    c.drawRect(box, paint)
    if (bitmap != null) {
      val scale = minOf(bitmap.width / box.width(), bitmap.height / box.height())
      val cropWidth = (scale * box.width()).toInt().coerceIn(1, bitmap.width)
      val cropHeight = (scale * box.height()).toInt().coerceIn(1, bitmap.height)
      val dx = (bitmap.width - cropWidth) / 2
      val dy = (bitmap.height - cropHeight) / 2
      c.drawBitmap(bitmap, android.graphics.Rect(dx, dy, dx + cropWidth, dy + cropHeight), box, paint)
    }
    val hint = when {
      i == visible - 1 && entries.size > visible -> "+" + (entries.size - visible)
      e.video -> "▶"
      bitmap == null -> (i + 1).toString()
      else -> ""
    }
    if (hint.isNotEmpty()) {
      paint.color = 0x99000000.toInt()
      c.drawCircle(box.centerX(), box.centerY(), minOf(box.width(), box.height(), Screen.dp(80f).toFloat()) * .29f, paint)
      paint.color = Color.WHITE
      paint.textSize = Screen.dp(15f).toFloat()
      paint.textAlign = Paint.Align.CENTER
      c.drawText(hint, box.centerX(), box.centerY() - (paint.ascent() + paint.descent()) / 2, paint)
    }
  }

  fun targets(width: Int): List<RectF> {
    val gap = Screen.dp(4f).toFloat()
    val size = minOf((width - gap * (count + 1)) / count, height - 2 * gap)
    val left = (width - (size + gap) * count + gap) / 2f
    return List(count) { i ->
      val x = left + i * (size + gap)
      RectF(x, 0f, x + size, height.toFloat())
    }
  }

  fun open(host: ViewController<*>, index: Int) {
    if (opening || entries.isEmpty()) return
    opening = true
    val cache = host.context().cacheDir
    org.thunderdog.challegram.tool.UI.showToast("Loading media…", Toast.LENGTH_SHORT)
    workers.execute {
      val first = runCatching { read(cache, entries[index]) }.getOrNull()
      main.post {
        opening = false
        if (host.isDestroyed || !host.isFocused) return@post
        if (first == null) {
          org.thunderdog.challegram.tool.UI.showToast("Could not open this media", Toast.LENGTH_SHORT)
          return@post
        }
        val stack = MediaStack(host.context(), host.tdlib())
        stack.set(0, arrayListOf(first.item(host)))
        MediaViewController.openWithStack(host, stack, null, null, true)
        // Each side extends independently in order, preserving the selected item as earlier files arrive.
        fun extend(next: Int, direction: Int) {
          if (host.isDestroyed || next !in entries.indices) return
          workers.execute {
            val neighbour = runCatching { read(cache, entries[next]) }.getOrNull()
            main.post {
              if (!host.isDestroyed) {
                if (neighbour != null) stack.insertItems(arrayListOf(neighbour.item(host)), direction < 0)
                extend(next + direction, direction)
              }
            }
          }
        }
        extend(index - 1, -1)
        extend(index + 1, 1)
      }
    }
  }

  private data class Local(val file: File, val entry: CardMedia, val width: Int, val height: Int, val duration: Long) {
    fun item(host: ViewController<*>): MediaItem {
      val image = ImageGalleryFile(file.name.hashCode().toLong(), file.absolutePath, file.lastModified(), width, height, 0, false)
      if (entry.video) image.setIsVideo(duration, "video/mp4")
      val item = MediaItem(host.context(), host.tdlib(), image)
      if (entry.caption.isNotBlank()) item.setCaption(TdApi.FormattedText(entry.caption, emptyArray()))
      return item
    }
  }

  companion object {
    private val main = Handler(Looper.getMainLooper())
    private val workers = Executors.newFixedThreadPool(3)
    private val thumbnails = LruCache<String, Bitmap>(24)
    // An independent client, with no gateway cookies, token, interceptors or redirect forwarding.
    private val client = OkHttpClient.Builder().followRedirects(false).callTimeout(25, TimeUnit.SECONDS)
      .dns(object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
          val ips = Dns.SYSTEM.lookup(hostname)
          if (ips.any { it.isAnyLocalAddress || it.isLoopbackAddress || it.isLinkLocalAddress ||
              it.isSiteLocalAddress || it.isMulticastAddress || (it.address.size == 16 && (it.address[0].toInt() and 254) == 252) })
            throw UnknownHostException()
          return ips
        }
      }).build()

    private fun dimensions(path: String): BitmapFactory.Options {
      val o = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
      BitmapFactory.decodeFile(path, o)
      require(o.outWidth > 0 && o.outHeight > 0 && o.outWidth.toLong() * o.outHeight <= 64000000L)
      return o
    }

    private fun read(cache: File, entry: CardMedia): Local {
      val file = fetch(cache, entry.url, entry.video)
      if (!entry.video) {
        val info = dimensions(file.absolutePath)
        return Local(file, entry, info.outWidth, info.outHeight, 0)
      }
      val meta = MediaMetadataRetriever()
      try {
        meta.setDataSource(file.absolutePath)
        val w = meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt()
        val h = meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt()
        val ms = meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        return Local(file, entry, w, h, ms)
      } finally {
        meta.release()
      }
    }

    private fun fetch(cache: File, url: String, video: Boolean): File {
      val demo = me.jagajaga.suslik.settings.SusDemo.isActive
      val dir = File(cache, if (demo) "demo-gallery" else "public-gallery").apply { mkdirs() }
      val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
      val file = File(dir, digest + if (video) ".mp4" else ".jpg")
      if (file.exists() && file.lastModified() > System.currentTimeMillis() - 3600000L) return file
      dir.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 86400000L }?.forEach { it.delete() }
      val max = (if (video) 64 else 12) * 1024L * 1024L
      require(dir.usableSpace > 2 * max)
      val part = File.createTempFile("download", ".part", dir)
      try {
        if (demo) {
          val name = if (video) "sample.mp4" else "first.jpg"
          org.thunderdog.challegram.tool.UI.getContext().assets.open("agents-demo/$name").use { input ->
            part.outputStream().use { output -> input.copyTo(output) }
          }
        } else client.newCall(Request.Builder().url(url).build()).execute().use { response ->
          require(response.isSuccessful)
          val body = response.body
          require(body.contentLength() <= max)
          val stream = body.byteStream()
          part.outputStream().use { out ->
            val buffer = ByteArray(32768)
            var total = 0L
            while (true) {
              val n = stream.read(buffer)
              if (n < 0) break
              total += n
              require(total <= max)
              out.write(buffer, 0, n)
            }
          }
        }
        check(part.renameTo(file))
        return file
      } finally {
        part.delete()
      }
    }
  }
}
