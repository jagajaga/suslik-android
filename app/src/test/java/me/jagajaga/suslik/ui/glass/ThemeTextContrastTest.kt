/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The coloured text of the four Deep themes (red, green, action) holds WCAG AA (4.5:1) on every surface it is drawn on:
 * the page's wallpaper anywhere, a list card over the wallpaper, an option sheet and the solid glass-off filling. Each
 * colour is set in the theme file itself, never inherited from Blue (whose colours are made for white).
 */
class ThemeTextContrastTest {
  private val dir = listOf(File("src/main/other/themes"), File("app/src/main/other/themes")).first { it.isDirectory }

  private fun colour(theme: String, key: String): Int? {
    var inColours = false
    for (line in File(dir, "$theme.tgx-theme").readLines()) {
      if (line == "#") { inColours = true; continue }
      if (!inColours || !line.contains(':')) continue
      val (keys, value) = line.split(':', limit = 2)
      if (keys.split(',').any { it.trim() == key }) return value.trim().removePrefix("#").toLong(16).toInt()
    }
    return null
  }

  private fun lin(c: Double): Double { val v = c / 255.0; return if (v <= .04045) v / 12.92 else Math.pow((v + .055) / 1.055, 2.4) }
  private fun lum(r: Double, g: Double, b: Double) = .2126 * lin(r) + .7152 * lin(g) + .0722 * lin(b)
  private fun ratio(a: Double, b: Double) = (Math.max(a, b) + .05) / (Math.min(a, b) + .05)
  private fun over(bg: DoubleArray, argb: Int): DoubleArray {
    val a = (argb ushr 24) / 255.0
    return DoubleArray(3) { k -> val s = ((argb shr (16 - 8 * k)) and 255).toDouble(); bg[k] + (s - bg[k]) * a }
  }

  private class Case(val theme: String, val spec: WallpaperPixels.Spec, val sheet: Int, val dense: Int, val filling: String)

  private val cases = listOf(
    Case("Deep Green Light", WallpaperPixels.GREEN_LIGHT, 0x85FFFFFF.toInt(), 0xF2F3FBF7.toInt(), "filling"),
    Case("Deep Blue Light", WallpaperPixels.BLUE_LIGHT, 0x85FFFFFF.toInt(), 0xF2F3F8FE.toInt(), "filling"),
    Case("Deep Green", WallpaperPixels.GREEN_DARK, 0x7A03110D, 0xF21D6343.toInt(), "filling"),
    Case("Deep Blue", WallpaperPixels.BLUE_DARK, 0x75061022, 0xF21F5879.toInt(), "filling"),
  )

  @Test fun colouredTextHoldsAaOnEverySurface() {
    val rgb = FloatArray(3)
    for (c in cases) for (key in listOf("textNegative", "textSecure", "textNeutral", "textLink", "textLight")) {
      val fg = colour(c.theme, key)
      assertNotNull("${c.theme} sets its own $key", fg)
      val l = lum(((fg!! shr 16) and 255).toDouble(), ((fg shr 8) and 255).toDouble(), (fg and 255).toDouble())
      val fill = colour(c.theme, c.filling)!! or (0xFF shl 24)
      var worst = 99.0
      for (j in 0..60) for (i in 0..30) {
        WallpaperPixels.color(c.spec, i / 30f, j / 60f, rgb)
        val wall = doubleArrayOf(rgb[0].toDouble(), rgb[1].toDouble(), rgb[2].toDouble())
        for (bg in listOf(wall, over(wall, c.sheet), over(wall, c.dense), over(wall, fill))) {
          worst = Math.min(worst, ratio(l, lum(bg[0], bg[1], bg[2])))
        }
      }
      assertTrue("${c.theme} $key 0x${Integer.toHexString(fg)} is only ${"%.2f".format(worst)}:1", worst >= 4.5)
    }
  }
}
