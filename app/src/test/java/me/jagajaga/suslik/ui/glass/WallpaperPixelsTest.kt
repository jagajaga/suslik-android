/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The wallpaper's promises: the mockup's colours, no rings (an average falls smoothly), no grain (one level at most). */
class WallpaperPixelsTest {
  // The wallpapers, and a page's coloured cover (a person's lilac, a recording's green): the same promises.
  private val specs = listOf(WallpaperPixels.GREEN_DARK, WallpaperPixels.GREEN_LIGHT, WallpaperPixels.BLUE_DARK, WallpaperPixels.BLUE_LIGHT,
    WallpaperPixels.cover(0x9B8CE8), WallpaperPixels.cover(0x7DBE6B))
  private val w = 360
  private val h = 800

  private fun picture(spec: WallpaperPixels.Spec): IntArray {
    val out = IntArray(w * h)
    WallpaperPixels.render(spec, w, h) { y, row -> System.arraycopy(row, 0, out, y * w, w) }
    return out
  }

  private fun channel(px: Int, shift: Int) = (px shr shift) and 255

  @Test fun everyPixelIsOpaqueAndWithinOneLevelOfTheExactColour() {
    val rgb = FloatArray(3)
    for (spec in specs) {
      val p = picture(spec)
      for (y in 0 until h step 7) for (x in 0 until w step 5) {
        assertEquals(0xFF, p[y * w + x] ushr 24)
        WallpaperPixels.color(spec, (x + .5f) / w, (y + .5f) / h, rgb)
        assertTrue("r $x,$y", Math.abs(channel(p[y * w + x], 16) - rgb[0]) <= 1.1f)
        assertTrue("g $x,$y", Math.abs(channel(p[y * w + x], 8) - rgb[1]) <= 1.1f)
        assertTrue("b $x,$y", Math.abs(channel(p[y * w + x], 0) - rgb[2]) <= 1.1f)
      }
    }
  }

  /** Neighbouring pixels differ by a dither step and never by a jump: 8× contrast shows noise at most, no contour. */
  @Test fun noNeighbourDiffersByMoreThanTwoLevels() {
    for (spec in specs) {
      val p = picture(spec)
      for (y in 0 until h) for (x in 1 until w) for (s in intArrayOf(16, 8, 0)) {
        assertTrue(Math.abs(channel(p[y * w + x], s) - channel(p[y * w + x - 1], s)) <= 2)
      }
    }
  }

  /**
   * Rings: an 8-bit gradient without dither is flat for many pixels, then jumps one level. Averaged over 32×32 px cells the
   * dithered picture follows the exact float colour to a fraction of a level, in every cell.
   */
  @Test fun cellAveragesFollowTheExactGradientSoThereAreNoRings() {
    val rgb = FloatArray(3)
    val n = 32
    for (spec in specs) {
      val p = picture(spec)
      for (cy in 0 until h / n) for (cx in 0 until w / n) {
        val sum = DoubleArray(3)
        val exact = DoubleArray(3)
        for (y in cy * n until (cy + 1) * n) for (x in cx * n until (cx + 1) * n) {
          sum[0] += channel(p[y * w + x], 16).toDouble(); sum[1] += channel(p[y * w + x], 8).toDouble(); sum[2] += channel(p[y * w + x], 0).toDouble()
          WallpaperPixels.color(spec, (x + .5f) / w, (y + .5f) / h, rgb)
          for (k in 0..2) exact[k] += rgb[k].toDouble()
        }
        for (k in 0..2) assertEquals("cell $cx,$cy channel $k", exact[k] / (n * n), sum[k] / (n * n), .15)
      }
    }
  }

  /** The dark greens stay pine and emerald: green leads, and nothing gets near neon. */
  @Test fun greenIsDeepAndNotNeon() {
    val rgb = FloatArray(3)
    for (j in 0 until 20) for (i in 0 until 20) {
      WallpaperPixels.color(WallpaperPixels.GREEN_DARK, i / 19f, j / 19f, rgb)
      assertTrue(rgb[1] >= rgb[0] && rgb[1] >= rgb[2] - 1f)
      assertTrue("g ${rgb[1]}", rgb[1] < 130f)
    }
  }

  private fun lin(c: Float): Double { val v = c / 255.0; return if (v <= .03928) v / 12.92 else Math.pow((v + .055) / 1.055, 2.4) }
  private fun luminance(r: Float, g: Float, b: Float) = .2126 * lin(r) + .7152 * lin(g) + .0722 * lin(b)
  private fun luminance(rgb: Int) = luminance(((rgb shr 16) and 255).toFloat(), ((rgb shr 8) and 255).toFloat(), (rgb and 255).toFloat())

  /** Bot text lies straight on the wallpaper: its text, quiet line and links hold 4.5:1 everywhere on the picture. */
  @Test fun botTextHoldsContrastOverTheWholePicture() {
    val cases = listOf(
      WallpaperPixels.GREEN_DARK to intArrayOf(0xF1F6F3, 0xBFD2C8, 0x8DE6BB),
      WallpaperPixels.GREEN_LIGHT to intArrayOf(0x0A1F16, 0x3D564A, 0x085A38),
      WallpaperPixels.BLUE_DARK to intArrayOf(0xF1F4F8, 0xBDCADB, 0x9AD0FF),
      WallpaperPixels.BLUE_LIGHT to intArrayOf(0x0D1B2A, 0x3F5064, 0x0A4C9E),
    )
    val rgb = FloatArray(3)
    for ((spec, colours) in cases) for (colour in colours) {
      var worst = 99.0
      for (j in 0..60) for (i in 0..30) {
        WallpaperPixels.color(spec, i / 30f, j / 60f, rgb)
        val a = luminance(rgb[0], rgb[1], rgb[2]); val b = luminance(colour)
        worst = Math.min(worst, (Math.max(a, b) + .05) / (Math.min(a, b) + .05))
      }
      assertTrue("0x${Integer.toHexString(colour)} is only $worst:1", worst >= 4.5)
      println("0x${Integer.toHexString(colour)} worst ${"%.2f".format(worst)}:1")
    }
  }

  /** A cover is its accent, lit from the top right and a little darker at the bottom: white text stays readable on it. */
  @Test fun aCoverIsLitFromTheTopRightAndDarkerAtTheBottom() {
    val rgb = FloatArray(3)
    val base = 0x9B8CE8
    val spec = WallpaperPixels.cover(base)
    WallpaperPixels.color(spec, .78f, 0f, rgb)
    assertEquals(0x9B + (255 - 0x9B) * .30f, rgb[0], 1.5f)
    WallpaperPixels.color(spec, .02f, .5f, rgb)
    assertEquals(0x9B.toFloat(), rgb[0], 4f) // far from the light and above the shade: the accent itself
    WallpaperPixels.color(spec, .3f, 1f, rgb)
    assertTrue("darker at the bottom: ${rgb[0]}", rgb[0] < 0x9B * .90f && rgb[0] > 0x9B * .82f)
  }
}
