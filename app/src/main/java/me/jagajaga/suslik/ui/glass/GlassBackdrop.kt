/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View

/**
 * What a glass surface shows through it, blurred. The only places in Suslik that blur: a [Snapshot] (the drawer: what
 * is under it does not move while it is open, so one downscaled copy of the window is blurred once on the CPU, with
 * dithering) and [GlassLiveBlur] (the frosted top bar: one at a time). [GlassDrawable] draws it inside its shape.
 */
abstract class GlassBackdrop {
  abstract fun draw(c: Canvas, rect: RectF, radius: Float, alpha: Float)

  /** How much of the backdrop is there (0 = not yet: the glass is then near-opaque, so nothing sharp shows through). */
  open fun coverage(): Float = 1f

  /**
   * A blurred copy of the window as it was when [capture] ran, drawn at its place on screen: the surface moves over it
   * (the drawer slides in) and the copy stays put.
   */
  class Snapshot(private val host: View) : GlassBackdrop() {
    private var bitmap: Bitmap? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val path = Path()
    private val loc = IntArray(2)
    private val dst = RectF()
    private var fade = 0f
    private var fadeStart = 0L
    private var capturing = false
    /** Where the copied window was on screen (a dialog's window draws the activity's copy at the right place). */
    private val origin = IntArray(2)
    private var capturedW = 0
    private var capturedH = 0
    /** "backdrop <id>: copying" was logged and "in" not yet (the capture harness waits for "in", see [logState]). */
    private var pending = false

    /** Copies the window now (asynchronously); [host] is redrawn when the blurred copy is ready. */
    fun capture(activity: Activity) {
      if (capturing || !Glass.blurs()) return
      val decor = activity.window?.decorView ?: return
      val w = decor.width; val h = decor.height
      if (w <= 0 || h <= 0) { android.util.Log.w("SusGlass", "snapshot: window not laid out"); return }
      decor.getLocationOnScreen(origin)
      val scale = SCALE
      val bw = Math.max(1, w / scale); val bh = Math.max(1, h / scale)
      val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
      capturedW = w; capturedH = h
      capturing = true
      logState("copying"); pending = true
      try {
        PixelCopy.request(activity.window, Rect(0, 0, w, h), bmp, { result ->
          capturing = false
          if (result != PixelCopy.SUCCESS) {
            android.util.Log.w("SusGlass", "snapshot: PixelCopy failed ($result)")
            if (pending) { pending = false; logState("none") }
            return@request
          }
          Thread {
            val t0 = android.os.SystemClock.uptimeMillis()
            blur(bmp, Math.max(2, (Glass.dp(22f) / scale).toInt()))
            android.util.Log.i("SusGlass", "snapshot ${bmp.width}x${bmp.height} blurred in ${android.os.SystemClock.uptimeMillis() - t0} ms")
            Handler(Looper.getMainLooper()).post {
              bitmap?.recycle()
              bitmap = bmp
              fade = 0f
              fadeStart = android.os.SystemClock.uptimeMillis()
              host.invalidate()
            }
          }.start()
        }, Handler(Looper.getMainLooper()))
      } catch (e: IllegalArgumentException) {
        capturing = false
        android.util.Log.w("SusGlass", "snapshot: PixelCopy refused", e)
        if (pending) { pending = false; logState("none") }
      }
    }

    fun clear() {
      bitmap?.recycle()
      bitmap = null
      if (pending) { pending = false; logState("dropped") }
    }

    /**
     * The capture harness's signal (.github/scripts/smoke.sh, `cap`): "copying" when the window is copied, "in" on the
     * frame after the blurred copy is drawn fully faded in, "none" when the copy failed (the plain dim stays) and
     * "dropped" when the surface went away first. A screenshot taken between "copying" and "in" shows the plain dim or
     * a half-faded blur, depending on when it lands.
     */
    private fun logState(state: String) =
      android.util.Log.i("SusGlass", "backdrop ${Integer.toHexString(System.identityHashCode(this))}: $state")

    val isReady: Boolean get() = bitmap != null

    override fun coverage(): Float {
      if (bitmap == null) return 0f
      return ((android.os.SystemClock.uptimeMillis() - fadeStart) / 180f).coerceIn(0f, 1f)
    }

    override fun draw(c: Canvas, rect: RectF, radius: Float, alpha: Float) {
      val b = bitmap ?: return
      if (b.isRecycled) return
      val t = ((android.os.SystemClock.uptimeMillis() - fadeStart) / 180f).coerceIn(0f, 1f)
      if (t < 1f) host.postInvalidateOnAnimation()
      else if (pending) { pending = false; host.postOnAnimation { logState("in") } } // the next frame: this one is drawn
      host.getLocationOnScreen(loc)
      path.reset()
      path.addRoundRect(rect, radius, radius, Path.Direction.CW)
      val s = c.save()
      c.clipPath(path)
      // Window coordinates → the host's: the copy stays where it was on screen.
      dst.set((origin[0] - loc[0]).toFloat(), (origin[1] - loc[1]).toFloat(), 0f, 0f)
      dst.right = dst.left + capturedW
      dst.bottom = dst.top + capturedH
      paint.alpha = (255 * alpha * t).toInt()
      c.drawBitmap(b, null, dst, paint)
      c.restoreToCount(s)
    }
  }

  /**
   * A known flat backdrop seen blurred: [top] above [edgeY] (px from the shape's top), [bottom] below, the edge
   * softened over ±[soft] px as a blur would. For a strip lying on the edge of a cover: what is under it is two flat
   * colours, so drawing them blurred costs nothing and looks the same as a real blur. [alpha] 0 = nothing (the strip is
   * then over the scrolling content).
   */
  class Edge : GlassBackdrop() {
    @JvmField var top = 0
    @JvmField var bottom = 0
    @JvmField var edgeY = 0f
    @JvmField var soft = Glass.dp(10f)
    @JvmField var alpha = 1f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val path = Path()
    private var key = 0L

    override fun draw(c: Canvas, rect: RectF, radius: Float, alpha: Float) {
      val a = this.alpha * alpha
      if (a <= 0f) return
      val y = rect.top + edgeY
      val k = (top.toLong() * 31 + bottom) * 31 + (y * 8).toLong() + rect.hashCode() * 7L + (soft * 4).toLong()
      if (k != key || paint.shader == null) {
        key = k
        paint.shader = android.graphics.LinearGradient(0f, y - soft, 0f, y + soft, top, bottom, android.graphics.Shader.TileMode.CLAMP)
      }
      paint.alpha = (255 * a).toInt()
      c.drawRoundRect(rect, radius, radius, paint)
    }
  }

  companion object {
    const val SCALE = 6

    /**
     * Three box-blur passes each way (≈ Gaussian) on a small copy, colours pushed like CSS `saturate(1.6)`, and a
     * ±1 level triangular dither when the floats go back to 8 bits, so the upscaled copy has no rings.
     */
    @JvmStatic fun blur(b: Bitmap, radius: Int) {
      val w = b.width; val h = b.height
      val px = IntArray(w * h)
      b.getPixels(px, 0, w, 0, 0, w, h)
      val ch = Array(3) { FloatArray(w * h) }
      for (i in px.indices) {
        val c = px[i]
        ch[0][i] = ((c shr 16) and 0xFF).toFloat(); ch[1][i] = ((c shr 8) and 0xFF).toFloat(); ch[2][i] = (c and 0xFF).toFloat()
      }
      val tmp = FloatArray(Math.max(w, h))
      for (k in 0 until 3) for (pass in 0 until 3) {
        boxH(ch[k], w, h, radius, tmp)
        boxV(ch[k], w, h, radius, tmp)
      }
      val rnd = java.util.Random(7)
      for (i in px.indices) {
        val r = ch[0][i]; val g = ch[1][i]; val bl = ch[2][i]
        val l = .2126f * r + .7152f * g + .0722f * bl
        val sat = 1.6f
        fun q(v: Float): Int = Math.round(l + (v - l) * sat + rnd.nextFloat() + rnd.nextFloat() - 1f).coerceIn(0, 255)
        px[i] = (0xFF shl 24) or (q(r) shl 16) or (q(g) shl 8) or q(bl)
      }
      b.setPixels(px, 0, w, 0, 0, w, h)
    }

    private fun boxH(a: FloatArray, w: Int, h: Int, r: Int, tmp: FloatArray) {
      val d = 2f * r + 1f
      for (y in 0 until h) {
        val o = y * w
        var sum = 0f
        for (i in -r..r) sum += a[o + i.coerceIn(0, w - 1)]
        for (x in 0 until w) {
          tmp[x] = sum / d
          sum += a[o + (x + r + 1).coerceAtMost(w - 1)] - a[o + (x - r).coerceAtLeast(0)]
        }
        System.arraycopy(tmp, 0, a, o, w)
      }
    }

    private fun boxV(a: FloatArray, w: Int, h: Int, r: Int, tmp: FloatArray) {
      val d = 2f * r + 1f
      for (x in 0 until w) {
        var sum = 0f
        for (i in -r..r) sum += a[i.coerceIn(0, h - 1) * w + x]
        for (y in 0 until h) {
          tmp[y] = sum / d
          sum += a[(y + r + 1).coerceAtMost(h - 1) * w + x] - a[(y - r).coerceAtLeast(0) * w + x]
        }
        for (y in 0 until h) a[y * w + x] = tmp[y]
      }
    }
  }
}
