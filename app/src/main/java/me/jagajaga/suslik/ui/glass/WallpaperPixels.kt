/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

/**
 * The Deep glass wallpaper's pixels (design/depth.mjs, `WALLS`): a base colour and four soft lobes, computed in floats
 * and quantised to 8 bits with a ±½-level interleaved-gradient dither per channel (a different phase for each, so the
 * dither is no luminance pattern). A soft dark gradient has only a few dozen 8-bit levels to fall through: without the
 * dither it shows as rings; this dither moves a pixel by one level at most, invisible even at 3× (0.29.1.47433: the owner
 * rejected noisy glass, and every noise overlay is gone). Pure: no Android, tested on the JVM ([WallpaperPixelsTest]).
 */
internal object WallpaperPixels {
  /** One lobe: centre and radii as fractions of the screen, colour, strength; as in the mockup's generator. */
  class Lobe(val x: Float, val y: Float, val rx: Float, val ry: Float, val rgb: Int, val strength: Float)
  class Spec(val base: Int, val lobes: Array<Lobe>)

  private fun lobes4(c1: Int, c2: Int, c3: Int, c4: Int, s: FloatArray, ry3: Float) = arrayOf(
    Lobe(.92f, .02f, .85f, .34f, c1, s[0]),
    Lobe(.02f, .46f, .60f, .30f, c2, s[1]),
    Lobe(.08f, 1.02f, .85f, ry3, c3, s[2]),
    Lobe(1f, .74f, .60f, .30f, c4, s[3]),
  )

  // design/depth.mjs `F-*`: darker (paler in light) than direction A's, since bot text lies straight on them.
  @JvmField val GREEN_DARK = Spec(0x04100C, lobes4(0x155C42, 0x0B4640, 0x175A36, 0x0C4B3E, floatArrayOf(.90f, .74f, .84f, .74f), .30f))
  @JvmField val GREEN_LIGHT = Spec(0xE8F6EE, lobes4(0xA4E2C4, 0xC6EEDF, 0xC8ECBE, 0xB2E7D3, floatArrayOf(.95f, .85f, .95f, .85f), .34f))
  @JvmField val BLUE_DARK = Spec(0x060E1E, lobes4(0x1F4FA6, 0x0B4768, 0x0A5A62, 0x1F3483, floatArrayOf(.88f, .72f, .80f, .72f), .30f))
  @JvmField val BLUE_LIGHT = Spec(0xE6F0FC, lobes4(0xA9CBF8, 0xC7ECF0, 0xB2E6DE, 0xC6D0FA, floatArrayOf(.95f, .85f, .95f, .85f), .34f))

  /**
   * A coloured cover (a person's, a recording's, a chat's page): its accent [base] with the mockups' soft light from the
   * top right (`radial-gradient(120% 90% at 78% 0%, #fff4, 0 60%)`: 30 % white, a third of it left at 45 % of the way)
   * and a faint darkening towards the bottom so white text stays readable. As the wallpaper: floats, then the ±½-level
   * dither. A translucent gradient painted over the flat accent has some 70 levels to fall through and showed as rings
   * at 8× contrast on both pages (visual QA 2026-11-16); the paint's own dither did nothing on the GPU.
   */
  fun cover(base: Int) = Spec(base and 0xFFFFFF, arrayOf(
    Lobe(.78f, 0f, .52f, .41f, 0xFFFFFF, .30f),
    Lobe(.5f, 1f, 10f, .25f, 0x000000, .14f),
  ))

  private const val DITHER_SIZE = 64
  /** Interleaved gradient noise (Jimenez 2014) as 16-bit fractions: high-frequency, no visible pattern at ±½ level. */
  private val DITHER = IntArray(DITHER_SIZE * DITHER_SIZE) { i ->
    val x = i % DITHER_SIZE; val y = i / DITHER_SIZE
    val f = 52.9829189f * frac(.06711056f * x + .00583715f * y)
    (frac(f) * 65536f).toInt().coerceIn(0, 65535)
  }

  private fun frac(v: Float) = v - Math.floor(v.toDouble()).toFloat()

  /** The exact colour at (u, v), each channel in 0..255: sequential blends, as in the generator. */
  fun color(spec: Spec, u: Float, v: Float, out: FloatArray) {
    var r = ((spec.base shr 16) and 255).toFloat()
    var g = ((spec.base shr 8) and 255).toFloat()
    var b = (spec.base and 255).toFloat()
    for (l in spec.lobes) {
      val dx = (u - l.x) / l.rx; val dy = (v - l.y) / l.ry
      val a = l.strength * Math.exp(-(dx * dx + dy * dy).toDouble()).toFloat()
      r += (((l.rgb shr 16) and 255) - r) * a
      g += (((l.rgb shr 8) and 255) - g) * a
      b += ((l.rgb and 255) - b) * a
    }
    out[0] = r; out[1] = g; out[2] = b
  }

  /** Grid step, px: the lobes are hundreds of px wide, so a linear step between grid points is off by far under 0.05 level. */
  private const val GRID = 16

  /**
   * Fills the picture row by row: [sink] gets each row's opaque ARGB pixels (the same array every time). A grid in floats
   * and fixed-point steps between its points, so a whole phone screen costs tens of milliseconds, off the main thread.
   */
  inline fun render(spec: Spec, w: Int, h: Int, sink: (y: Int, row: IntArray) -> Unit) {
    val cols = w / gridStep() + 2
    var top = gridRow(spec, w, h, 0, cols)
    var bottom = gridRow(spec, w, h, 1, cols)
    var gy = 0
    val row = IntArray(w)
    for (y in 0 until h) {
      if (y / gridStep() != gy) {
        gy = y / gridStep()
        top = bottom
        bottom = gridRow(spec, w, h, gy + 1, cols)
      }
      fillRow(row, y, w, top, bottom, (y % gridStep()) / gridStep().toFloat())
      sink(y, row)
    }
  }

  @PublishedApi internal fun gridStep() = GRID

  /** Colours at the grid points of row [gy]: r, g, b per column, 16.16 fixed point. */
  @PublishedApi internal fun gridRow(spec: Spec, w: Int, h: Int, gy: Int, cols: Int): FloatArray {
    val out = FloatArray(cols * 3)
    val rgb = FloatArray(3)
    val v = (gy * GRID + .5f) / h
    for (c in 0 until cols) {
      color(spec, (c * GRID + .5f) / w, v, rgb)
      out[c * 3] = rgb[0]; out[c * 3 + 1] = rgb[1]; out[c * 3 + 2] = rgb[2]
    }
    return out
  }

  @PublishedApi internal fun fillRow(row: IntArray, y: Int, w: Int, top: FloatArray, bottom: FloatArray, f: Float) {
    val d = DITHER
    val rowR = (y and (DITHER_SIZE - 1)) * DITHER_SIZE
    val rowG = ((y + 29) and (DITHER_SIZE - 1)) * DITHER_SIZE
    val rowB = ((y + 7) and (DITHER_SIZE - 1)) * DITHER_SIZE
    var x = 0
    var c = 0
    while (x < w) {
      val r0 = (top[c] + (bottom[c] - top[c]) * f)
      val g0 = (top[c + 1] + (bottom[c + 1] - top[c + 1]) * f)
      val b0 = (top[c + 2] + (bottom[c + 2] - top[c + 2]) * f)
      val r1 = (top[c + 3] + (bottom[c + 3] - top[c + 3]) * f)
      val g1 = (top[c + 4] + (bottom[c + 4] - top[c + 4]) * f)
      val b1 = (top[c + 5] + (bottom[c + 5] - top[c + 5]) * f)
      var fr = (r0 * 65536f).toInt(); val dr = ((r1 - r0) * 65536f / GRID).toInt()
      var fg = (g0 * 65536f).toInt(); val dg = ((g1 - g0) * 65536f / GRID).toInt()
      var fb = (b0 * 65536f).toInt(); val db = ((b1 - b0) * 65536f / GRID).toInt()
      val end = Math.min(w, x + GRID)
      while (x < end) {
        val cx = x and (DITHER_SIZE - 1)
        val pr = (fr + d[rowR + cx]) shr 16
        val pg = (fg + d[rowG + ((x + 17) and (DITHER_SIZE - 1))]) shr 16
        val pb = (fb + d[rowB + ((x + 41) and (DITHER_SIZE - 1))]) shr 16
        row[x] = (0xFF shl 24) or (pr shl 16) or (pg shl 8) or pb
        fr += dr; fg += dg; fb += db
        x++
      }
      c += 3
    }
  }

  /** The mean colour of the picture (r, g, b), for what must match it without drawing it (an opaque bar with glass off). */
  fun mean(spec: Spec): FloatArray {
    val sum = FloatArray(3); val rgb = FloatArray(3)
    for (j in 0 until 16) for (i in 0 until 16) {
      color(spec, (i + .5f) / 16f, (j + .5f) / 16f, rgb)
      for (k in 0..2) sum[k] += rgb[k] / 256f
    }
    return sum
  }
}
