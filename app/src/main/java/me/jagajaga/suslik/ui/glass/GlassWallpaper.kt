/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RenderNode
import android.view.View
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
    if (DeepGlass.on()) return
    val spec = DeepGlass.wallpaperSpec() ?: return
    renderFor(spec)
  }

  private val flat = Paint()
  private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
  private val src = Rect()
  private val dst = Rect()

  /**
   * Under the frosted bar (GlassLiveBlur), the bar draws this exact bitmap itself and blurs only what lies on it: the
   * blur's 8-bit output has no dither, so a blurred soft gradient falls through its levels in flat steps that show as
   * contours (the 2026-11-30 header-stretch). So each page that draws the wallpaper ([draw] with a host view) draws it
   * through its own RenderNode, and the bar clips that node out of the strip it covers ([clipUnder]): a property of the
   * node, applied in the same frame to both the page and the blur's recording of it, no re-recording. Only pages whose
   * wallpaper covers the bar from its top are clipped, and the bar draws the wallpaper as such a page does ([drawWindow]).
   *
   * In the strip the page also clears what lies under its wallpaper ([Host.clear]): an opaque wallpaper hides whatever its
   * parents painted before it (the chat list sits on a solid filling), and with the wallpaper left out that showed in the
   * blur instead of the bar's wallpaper (a flat grey with the filling's row dither, 2026-11-30). In the window the bar
   * covers the strip, so the cleared pixels are never seen there.
   */
  private class Host {
    val node = RenderNode("SusWallpaperHost")
    val picture = RenderNode("SusWallpaper") // the wallpaper, clipped below the strip
    val clear = RenderNode("SusWallpaperClear") // a cleared rectangle, the strip only (alpha 0: off)
    var top = 0      // the wallpaper's top-left in its host
    var width = 0
    var height = 0
    var clip = -1    // the strip's rows, as last set
  }
  private val clearPaint = Paint().also { it.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR) }
  private val hosts = java.util.WeakHashMap<View, Host>()
  private class Strip(val top: Int, val height: Int) // the bar's top in the window, and its height
  private val strips = java.util.WeakHashMap<View, Strip>() // a window's blurred content → its bar's strip
  private val hl = IntArray(2)
  private val vl = IntArray(2)
  private val clipRect = Rect()
  private val local = Rect()

  /** Draws the wallpaper over [bounds] of [host] (a page, a chat): clipped out of the frosted bar's strip, see [Host]. */
  @JvmStatic fun draw(c: Canvas, bounds: Rect, host: View?): Boolean {
    if (DeepGlass.on()) { // the page is one flat colour
      flat.color = Expressive.roles().surface
      c.drawRect(bounds, flat)
      return true
    }
    if (host == null || !c.isHardwareAccelerated) return draw(c, bounds)
    if (bounds.isEmpty || DeepGlass.wallpaperSpec() == null) return false
    val h = hosts.getOrPut(host) { Host() }
    h.top = bounds.top; h.width = bounds.width(); h.height = bounds.height()
    h.picture.setPosition(0, 0, h.width, h.height)
    val pc = h.picture.beginRecording(h.width, h.height)
    val drew = try { draw(pc, local.apply { set(0, 0, h.width, h.height) }) } finally { h.picture.endRecording() }
    if (!drew) return false
    h.clear.setPosition(0, 0, h.width, h.height)
    val cc = h.clear.beginRecording(h.width, h.height)
    try { cc.drawRect(0f, 0f, h.width.toFloat(), h.height.toFloat(), clearPaint) } finally { h.clear.endRecording() }
    h.node.setPosition(bounds)
    val rc = h.node.beginRecording(h.width, h.height)
    try { rc.drawRenderNode(h.clear); rc.drawRenderNode(h.picture) } finally { h.node.endRecording() }
    h.clip = -1
    clip(host, h)
    c.drawRenderNode(h.node)
    return true
  }

  /**
   * The frosted bar [bar] of [root]'s window covers its top [height] px and draws the wallpaper there itself (0: it does
   * not, every page draws all of its wallpaper). Called by the bar on each of its draws.
   */
  @JvmStatic fun clipUnder(root: View, bar: View, height: Int) {
    if (height > 0) {
      bar.getLocationInWindow(hl)
      strips[root] = Strip(hl[1], height)
    } else strips.remove(root)
    for ((v, h) in hosts) clip(v, h)
  }

  private fun clip(v: View, h: Host) {
    var rows = 0
    if (v.isAttachedToWindow) for ((root, strip) in strips) {
      if (!descends(v, root)) continue
      v.getLocationInWindow(hl)
      // Starts at or above the bar's top and reaches below it: the rows down to the bar's bottom are the bar's.
      // Anywhere else (a page below the bar), the page keeps its wallpaper.
      val top = hl[1] + h.top
      if (top <= strip.top && top + h.height > strip.top) rows = strip.top + strip.height - top
      break
    }
    if (rows == h.clip) return
    h.clip = rows
    if (rows <= 0) {
      h.picture.setClipRect(null)
      h.clear.alpha = 0f
    } else {
      val r = rows.coerceAtMost(h.height)
      clipRect.set(0, r, h.width, h.height); h.picture.setClipRect(clipRect)
      clipRect.set(0, 0, h.width, r); h.clear.setClipRect(clipRect)
      h.clear.alpha = 1f
    }
  }

  private fun descends(v: View, root: View): Boolean {
    var p: android.view.ViewParent? = v.parent
    while (p != null) { if (p === root) return true; p = p.parent }
    return false
  }

  /**
   * The bar's own wallpaper behind [view]'s top [height] px: drawn exactly as the page of [root] under it draws its own
   * (the same size and offset, so the same pixels, 1:1 or stretched). The page lines up with the bar on the left and
   * covers it, wherever both sit in the window: in landscape the window runs under the display cutout and both start
   * past its inset (2026-12-01). Of nested pages (the chat list on its screen) the innermost is the one on top. False when
   * no page draws the wallpaper there (a screen of another colour, a page sliding in): the pages keep theirs and the bar
   * blurs it as before.
   */
  @JvmStatic fun drawWindow(c: Canvas, view: View, root: View, width: Int, height: Int): Boolean {
    view.getLocationInWindow(vl)
    var page: Host? = null
    var pageTop = 0
    var depth = -1
    for ((v, h) in hosts) {
      if (!v.isAttachedToWindow || h.width != width) continue
      val d = depthIn(v, root)
      if (d <= depth) continue
      v.getLocationInWindow(hl)
      val top = hl[1] + h.top
      if (hl[0] == vl[0] && top <= vl[1] && top + h.height >= vl[1] + height) { page = h; pageTop = top; depth = d }
    }
    if (page == null) return false
    val s = c.save()
    c.clipRect(0, 0, width, height)
    c.translate(0f, (pageTop - vl[1]).toFloat())
    val drew = draw(c, local.apply { set(0, 0, page.width, page.height) })
    c.restoreToCount(s)
    return drew
  }

  /** How deep [v] lies under [root] (1: a child), or -1 when it is not under it. */
  private fun depthIn(v: View, root: View): Int {
    var d = 1
    var p: android.view.ViewParent? = v.parent
    while (p != null) { if (p === root) return d; d++; p = p.parent }
    return -1
  }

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
