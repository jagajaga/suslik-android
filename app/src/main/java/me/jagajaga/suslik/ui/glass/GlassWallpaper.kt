/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.util.Log
import org.thunderdog.challegram.tool.Screen
import java.util.concurrent.FutureTask

/**
 * The Deep glass wallpaper behind every chat and list: one opaque bitmap at the screen's real pixels, rendered once on a
 * background thread ([WallpaperPixels], tens of ms) and from then on one textured quad a frame, like any other background;
 * nothing about it runs per frame. The first draw of a page waits for a render in progress, so a chat that is only
 * wallpaper never shows a blank frame. Drawn 1:1, so the dither stays exactly as computed on any GPU (no shader, no
 * F16 texture: a real phone showed a GPU-only artefact once that no CI emulator could reproduce, 0.29.1.47601).
 */
object GlassWallpaper {
  private const val TAG = "SusWallpaper"

  private class Render(val spec: WallpaperPixels.Spec, val w: Int, val h: Int) {
    val task = FutureTask<Bitmap?> { build(spec, w, h) }
    fun start(): Render { Thread(task, "SusWallpaper").also { it.priority = Thread.MAX_PRIORITY }.start(); return this }
  }

  // Touched from the main thread only. Two kept, so Night Mode's toggle back and forth redraws at once.
  private var current: Render? = null
  private var previous: Render? = null

  private fun build(spec: WallpaperPixels.Spec, w: Int, h: Int): Bitmap? {
    val started = android.os.SystemClock.uptimeMillis()
    return try {
      val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
      WallpaperPixels.render(spec, w, h) { y, row -> bmp.setPixels(row, 0, w, 0, y, w, 1) }
      bmp.setHasAlpha(false)
      bmp.prepareToDraw()
      Log.i(TAG, "rendered ${w}x$h in ${android.os.SystemClock.uptimeMillis() - started} ms")
      bmp
    } catch (e: OutOfMemoryError) {
      Log.w(TAG, "no memory for ${w}x$h: the theme's solid background instead")
      null
    }
  }

  private fun screenW() = Math.min(Screen.widestSide(), Screen.smallestSide()).coerceAtLeast(1)
  private fun screenH() = Math.max(Screen.widestSide(), Screen.smallestSide()).coerceAtLeast(1)

  private fun renderFor(spec: WallpaperPixels.Spec): Render {
    val w = screenW(); val h = screenH()
    current?.let { if (it.spec === spec && it.w == w && it.h == h) return it }
    previous?.let {
      if (it.spec === spec && it.w == w && it.h == h) {
        val c = current; current = it; previous = c
        return it
      }
    }
    return Render(spec, w, h).start().also { previous = current; current = it }
  }

  /** Starts the render for the current look before anything is drawn (activity start, a change of theme). */
  @JvmStatic fun prewarm() {
    val spec = DeepGlass.wallpaperSpec() ?: return
    renderFor(spec)
  }

  private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
  private val src = Rect()
  private val dst = Rect()

  /**
   * Draws the wallpaper over [bounds]. Exact pixels from the picture's top-left whenever the page is as wide as the
   * screen's short side (a keyboard or a header changes a page's height, never where the picture is); stretched to cover
   * otherwise (landscape, split screen). Returns false when it cannot be drawn: the caller paints the theme's colour.
   */
  @JvmStatic fun draw(c: Canvas, bounds: Rect): Boolean {
    val spec = DeepGlass.wallpaperSpec() ?: return false
    val bmp = try { renderFor(spec).task.get() } catch (e: Exception) { null } ?: return false
    val saved = c.save()
    c.clipRect(bounds)
    if (bounds.width() == bmp.width && bounds.height() <= bmp.height) {
      c.drawBitmap(bmp, bounds.left.toFloat(), bounds.top.toFloat(), null)
    } else {
      // Cover, centred: the lobes are so wide that this only moves the light a little.
      val scale = Math.max(bounds.width() / bmp.width.toFloat(), bounds.height() / bmp.height.toFloat())
      val sw = (bounds.width() / scale).toInt().coerceIn(1, bmp.width)
      val sh = (bounds.height() / scale).toInt().coerceIn(1, bmp.height)
      val sx = (bmp.width - sw) / 2; val sy = (bmp.height - sh) / 2
      src.set(sx, sy, sx + sw, sy + sh)
      dst.set(bounds)
      c.drawBitmap(bmp, src, dst, paint)
    }
    c.restoreToCount(saved)
    return true
  }
}
