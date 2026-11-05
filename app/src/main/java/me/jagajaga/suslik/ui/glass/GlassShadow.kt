/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.LruCache
import java.util.Random

/**
 * Soft drop shadows of glass shapes (CSS `box-shadow: 0 dy blur color`, painted outside the shape only), computed on
 * the CPU once per size into an ALPHA_8 bitmap with the final alpha baked in and dithered while quantising: the GPU's
 * own blurred shadows fall through only a few dozen 8-bit levels and show as rings on dark themes.
 */
internal object GlassShadow {
  private class Key(val w: Int, val h: Int, val r: Int, val blur: Int, val dy: Int, val a: Int) {
    override fun hashCode() = ((((w * 31 + h) * 31 + r) * 31 + blur) * 31 + dy) * 31 + a
    override fun equals(other: Any?) = other is Key && other.w == w && other.h == h && other.r == r && other.blur == blur && other.dy == dy && other.a == a
  }

  private class Entry(val bitmap: Bitmap, val margin: Int)

  private val cache = object : LruCache<Key, Entry>(4 * 1024 * 1024) {
    override fun sizeOf(key: Key, value: Entry) = value.bitmap.allocationByteCount
  }

  fun draw(c: Canvas, rect: RectF, radius: Float, blur: Float, dy: Float, color: Int, paint: Paint) {
    val a = Color.alpha(color)
    if (a == 0 || blur <= 0f) return
    val w = Math.round(rect.width()); val h = Math.round(rect.height())
    if (w <= 0 || h <= 0) return
    val key = Key(w, h, Math.round(radius), Math.round(blur), Math.round(dy), a)
    val e = cache.get(key) ?: build(w, h, radius, blur, dy, a).also { cache.put(key, it) }
    paint.color = color or (0xFF shl 24)
    c.drawBitmap(e.bitmap, rect.left - e.margin, rect.top - e.margin, paint)
  }

  private val nineCache = HashMap<Key, Entry>()
  private val nineSrc = android.graphics.Rect()
  private val nineDst = RectF()

  /**
   * The same shadow for shapes of any size that change often (cards, bubbles, panels): built once per radius and blur, drawn
   * in nine pieces, so a scrolling list builds nothing and a tall card costs no big bitmap. A one-level dither stretched
   * along an edge is below anything visible: the shadow's alpha steps are a fraction of a level once composited.
   */
  fun drawNine(c: Canvas, rect: RectF, radius: Float, blur: Float, dy: Float, color: Int, paint: Paint) {
    val a = Color.alpha(color)
    if (a == 0 || blur <= 0f) return
    val rr = Math.round(radius); val bb = Math.round(blur); val dd = Math.round(dy)
    // The smallest shape that has every corner and an edge beyond them: the corner and edge pieces come from it.
    val m = Math.ceil((bb / 2f * 3f + Math.abs(dd)).toDouble()).toInt()
    val core = 2 * Math.max(rr, m) + 8
    val key = Key(core, core, rr, bb, dd, a)
    val e = nineCache[key] ?: build(core, core, radius, blur, dy, a).also { nineCache[key] = it }
    paint.color = color or (0xFF shl 24)
    val bmp = e.bitmap
    val cut = e.margin + Math.max(rr, m) + 2 // from the bitmap's edge past the corner: everything further in is straight
    val bw = bmp.width; val bh = bmp.height
    // A shape smaller than two corners meets in its middle (no piece drawn twice over).
    val cutX = Math.min(cut, Math.floor((rect.width() + 2f * e.margin) / 2.0).toInt())
    val cutY = Math.min(cut, Math.floor((rect.height() + 2f * e.margin) / 2.0).toInt())
    val xs = floatArrayOf(rect.left - e.margin, rect.left - e.margin + cutX, rect.right + e.margin - cutX, rect.right + e.margin)
    val ys = floatArrayOf(rect.top - e.margin, rect.top - e.margin + cutY, rect.bottom + e.margin - cutY, rect.bottom + e.margin)
    val sx = intArrayOf(0, cutX, bw - cutX, bw)
    val sy = intArrayOf(0, cutY, bh - cutY, bh)
    for (j in 0..2) for (i in 0..2) {
      if (i == 1 && j == 1) continue // under the shape: nothing
      if (xs[i + 1] <= xs[i] || ys[j + 1] <= ys[j]) continue
      nineSrc.set(sx[i], sy[j], sx[i + 1], sy[j + 1])
      nineDst.set(xs[i], ys[j], xs[i + 1], ys[j + 1])
      c.drawBitmap(bmp, nineSrc, nineDst, paint)
    }
  }

  /** Alpha of a Gaussian-blurred rounded rectangle (half-plane approximation by signed distance), clipped outside it. */
  private fun build(w: Int, h: Int, radius: Float, blur: Float, dy: Float, alpha: Int): Entry {
    val sigma = blur / 2f
    val margin = Math.ceil((sigma * 3f + Math.abs(dy)).toDouble()).toInt()
    val bw = w + margin * 2; val bh = h + margin * 2
    val out = ByteArray(bw * bh)
    val rnd = Random(w * 7919L + h)
    val r = Math.min(radius, Math.min(w, h) / 2f)
    val k = (1.0 / (sigma * Math.sqrt(2.0))).toFloat()
    for (y in 0 until bh) {
      val py = y + .5f - margin
      for (x in 0 until bw) {
        val px = x + .5f - margin
        if (sdf(px, py, w.toFloat(), h.toFloat(), r) <= -.5f) continue // under the shape: no shadow (CSS clips it)
        val d = sdf(px, py - dy, w.toFloat(), h.toFloat(), r)
        val v = alpha * .5f * erfc(d * k)
        // Triangular dither of ±1 level before quantising.
        val q = (v + rnd.nextFloat() + rnd.nextFloat() - 1f).let { Math.round(it) }.coerceIn(0, 255)
        out[y * bw + x] = q.toByte()
      }
    }
    val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ALPHA_8)
    val stride = bmp.rowBytes
    val buf = if (stride == bw) out else ByteArray(stride * bh).also { for (y in 0 until bh) System.arraycopy(out, y * bw, it, y * stride, bw) }
    bmp.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(buf))
    bmp.prepareToDraw()
    return Entry(bmp, margin)
  }

  /** Signed distance from (x, y) to a w×h rounded rectangle at the origin (negative inside). */
  private fun sdf(x: Float, y: Float, w: Float, h: Float, r: Float): Float {
    val qx = Math.abs(x - w / 2f) - (w / 2f - r)
    val qy = Math.abs(y - h / 2f) - (h / 2f - r)
    val ox = Math.max(qx, 0f); val oy = Math.max(qy, 0f)
    return Math.sqrt((ox * ox + oy * oy).toDouble()).toFloat() + Math.min(Math.max(qx, qy), 0f) - r
  }

  /** Complementary error function (Abramowitz & Stegun 7.1.26), enough for a shadow. */
  private fun erfc(x: Float): Float {
    val z = Math.abs(x)
    val t = 1f / (1f + .3275911f * z)
    val y = t * (.254829592f + t * (-.284496736f + t * (1.421413741f + t * (-1.453152027f + t * 1.061405429f))))
    val e = y * Math.exp((-z * z).toDouble()).toFloat()
    return if (x >= 0) e else 2f - e
  }
}
