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
 * Text in the app's own themes reads on every flat surface it can stand on, in Material and in One UI: 4.5:1 and more. The
 * surfaces are the roles of ui/glass/Expressive.kt, the text colours those of the theme files (each sets its own, never
 * inherited from Blue, whose colours are made for white); and the two agree on the page's and the cards' colour.
 */
class ThemeTextContrastTest {
  private fun find(vararg at: String) = at.map { File(it) }.first { it.exists() }
  private val dir = find("src/main/other/themes", "app/src/main/other/themes")
  private val expressive = find("src/main/java/me/jagajaga/suslik/ui/glass/Expressive.kt", "app/src/main/java/me/jagajaga/suslik/ui/glass/Expressive.kt").readText()

  private fun colour(theme: String, key: String): Int? {
    var inColours = false
    for (line in File(dir, "$theme.tgx-theme").readLines()) {
      if (line == "#") { inColours = true; continue }
      if (!inColours || !line.contains(':')) continue
      val (keys, value) = line.split(':', limit = 2)
      if (keys.split(',').any { it.trim() == key }) return argb(value.trim().removePrefix("#"))
    }
    return null
  }

  /** The themes write a colour's transparency last. */
  private fun argb(hex: String): Int = if (hex.length == 8) (hex.substring(6) + hex.substring(0, 6)).toLong(16).toInt() else hex.toLong(16).toInt() or (0xFF shl 24)

  /** The roles of one theme in the order of Expressive.Roles: 0..4 the page and the containers, 5 and 6 text, 7 primary, 8 on it, 9 and 10 the chosen container. */
  private fun roles(name: String): List<Int> {
    val body = Regex("private val $name = Roles\\(([^)]*(?:\\.toInt\\(\\)[^)]*)*)\\)\n").find(expressive)!!.groupValues[1]
    return Regex("0x([0-9A-Fa-f]{8})").findAll(body).map { it.groupValues[1].toLong(16).toInt() }.toList().also { assertTrue("$name has 12 roles", it.size == 12) }
  }

  private fun lin(c: Int): Double { val v = c / 255.0; return if (v <= .04045) v / 12.92 else Math.pow((v + .055) / 1.055, 2.4) }
  private fun lum(c: Int) = .2126 * lin((c shr 16) and 255) + .7152 * lin((c shr 8) and 255) + .0722 * lin(c and 255)
  private fun ratio(a: Int, b: Int): Double { val x = lum(a); val y = lum(b); return (Math.max(x, y) + .05) / (Math.min(x, y) + .05) }

  private val themes = mapOf("Deep Green" to "GREEN_DARK", "Deep Green Light" to "GREEN_LIGHT", "Deep Blue" to "BLUE_DARK", "Deep Blue Light" to "BLUE_LIGHT",
    "Deep One" to "ONE_DARK", "Deep One Light" to "ONE_LIGHT")

  private fun holds(what: String, text: Int, on: Int, least: Double = 4.5) {
    val r = ratio(text, on)
    assertTrue("$what 0x${Integer.toHexString(text)} on 0x${Integer.toHexString(on)} is only ${"%.2f".format(r)}:1", r >= least)
  }

  @Test fun colouredTextHoldsAaOnEverySurface() {
    for ((theme, name) in themes) for (key in listOf("textNegative", "textSecure", "textNeutral", "textLink", "textLight")) {
      val fg = colour(theme, key)
      assertNotNull("$theme sets its own $key", fg)
      // Page, card and raised surface (sheets, menus); the highest one is only under plain text.
      for (bg in roles(name).subList(0, 4)) holds("$theme $key", fg!!, bg)
    }
  }

  @Test fun tooltipsReadOnTheirOwnBox() {
    for (theme in themes.keys) {
      val box = colour(theme, "tooltip")
      assertNotNull("$theme sets its own tooltip", box)
      for (key in listOf("tooltip_text", "tooltip_textLink")) {
        val fg = colour(theme, key)
        assertNotNull("$theme sets its own $key", fg)
        holds("$theme $key", fg!!, box!!)
      }
    }
  }

  @Test fun rolesReadOnEachOther() {
    for ((theme, name) in themes) {
      val x = roles(name)
      for (bg in x.subList(0, 5)) { holds("$theme text", x[5], bg); holds("$theme second line", x[6], bg) }
      // One UI's night has a deeper blue under white text (Expressive.bubbleOut).
      holds("$theme button", x[8], if (name == "ONE_DARK") Regex("oneUi\\(\\) && isDark\\(\\)\\) 0x([0-9A-F]{8})").find(expressive)!!.groupValues[1].toLong(16).toInt() else x[7])
      holds("$theme chosen", x[10], x[9])
    }
  }

  @Test fun theThemeFilesUseTheSamePageAndCards() {
    for ((theme, name) in themes) {
      val x = roles(name)
      assertTrue("$theme background", colour(theme, "background") == x[0])
      assertTrue("$theme filling", colour(theme, "filling") == x[2])
    }
  }
}
