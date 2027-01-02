/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.TextPaint
import androidx.core.graphics.ColorUtils
import me.jagajaga.suslik.ui.glass.DeepGlass
import me.jagajaga.suslik.ui.glass.GlassCards
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts

/**
 * What a drawing in an answer is made of. The bot says what is drawn and how it is laid out (core/Drawing); this one file
 * says what its words mean in the app's look: every colour, corner, icon and font. [DrawingBlock] only paints what it is
 * told here (scripts/check-native.sh), so a new look of the app is a new version of this file and nothing else.
 */
// feature: chat.markdown
object ViewLook {
  // ---------------------------------------------------------------- colours

  /** A colour as the bot wrote it: a name ([token]) or [rgb], and how much of it. */
  class Word(@JvmField val token: String?, @JvmField val rgb: Int, @JvmField val alpha: Float) {
    /** "blue/15": a soft surface of a hue rather than the hue itself. */
    val tint: Boolean get() = alpha > 0f && alpha <= .5f && token != null && token !in PLAIN
  }

  /** What something lies on: its [color] (opaque, as far as it can be known) and the [hue] it is a soft surface of. */
  class Ground(@JvmField val color: Int, @JvmField val hue: String? = null, @JvmField val bare: Boolean = false, @JvmField val tile: Boolean = false)

  private val PLAIN = setOf("text", "muted", "border", "surface", "card", "bg")

  /** A light and a dark value: each reads as text and as a shape. */
  private val HUES = mapOf(
    "red" to intArrayOf(0xcf3a3a, 0xff7070), "orange" to intArrayOf(0xc2570c, 0xff9142), "yellow" to intArrayOf(0xa87400, 0xf2c037),
    "green" to intArrayOf(0x16884f, 0x3ecb83), "teal" to intArrayOf(0x0c8585, 0x35c9c3), "blue" to intArrayOf(0x1f74d8, 0x57adff),
    "violet" to intArrayOf(0x6552d9, 0xa093ff), "pink" to intArrayOf(0xc0398b, 0xf586c4), "brown" to intArrayOf(0x8a5a2b, 0xcf9d6c),
    "grey" to intArrayOf(0x66707d, 0x9aa4b2),
  )

  /** Changes when any of the answers below would. */
  @JvmStatic fun key(textColor: Int): Int = (textColor * 31 + Theme.getColor(ColorId.textLight)) * 31 + Theme.getColor(ColorId.filling)

  /** The chat behind an answer: a wallpaper, so a colour near its middle. */
  fun chat(): Ground {
    val family = DeepGlass.family() ?: return Ground(opaque(Theme.getColor(ColorId.chatBackground)), bare = true)
    return Ground(if (Theme.isDark()) ColorUtils.blendARGB(opaque(family.opaqueBar), Color.BLACK, .5f) else ColorUtils.blendARGB(Color.WHITE, opaque(family.accent), .2f), bare = true)
  }

  /** The background of a drawing that is a picture of its own (the viewer, a copy, a file). */
  fun page(): Ground = Ground(plainGround(), bare = true)

  private fun plainGround(): Int = if (Theme.isDark()) 0xFF0E1116.toInt() else Color.WHITE

  /** What is painted for a box or a shape filled with [w]; what then lies on it is told by [lying]. */
  fun fill(w: Word, on: Ground, textColor: Int): Int {
    val color = fade(named(w, textColor), w.alpha)
    if (!w.tint || !on.bare) return color
    // Over a coloured wallpaper a tint would be another colour, red over green a brown: the theme's plain ground goes under
    // it, and a little of the wallpaper still shows. In the dark that alone would be a hole in the glass, so there more of the
    // wallpaper shows and the tint is stronger.
    val dark = Theme.isDark()
    val own = if (dark) Math.min(w.alpha * 1.6f, w.alpha + .12f) else w.alpha
    val under = (if (dark) .6f else .88f) * (1f - own)
    val all = own + under
    return ColorUtils.setAlphaComponent(ColorUtils.blendARGB(opaque(color), plainGround(), under / all), Math.round(all * 255f))
  }

  fun lying(w: Word, painted: Int, on: Ground, tile: Boolean): Ground =
    Ground(ColorUtils.compositeColors(painted, on.color), if (w.tint) w.token else null, tile = tile)

  /** Lines and edges: as they are. */
  fun stroke(w: Word, textColor: Int): Int = fade(named(w, textColor), w.alpha)

  /** Letters ([letters]) and icons: the colour itself where it can be read on [on], else the nearest one that can. */
  fun ink(w: Word, on: Ground, textColor: Int, letters: Boolean): Int {
    val color = named(w, textColor)
    if (w.token == null || w.alpha < .6f) return fade(color, w.alpha)
    return fade(readable(opaque(color), on.color, if (letters) 4.5 else 3.0), w.alpha)
  }

  private fun readable(color: Int, on: Int, least: Double): Int {
    if (ColorUtils.calculateContrast(color, on) >= least) return color
    val end = if (ColorUtils.calculateContrast(Color.WHITE, on) > ColorUtils.calculateContrast(Color.BLACK, on)) Color.WHITE else Color.BLACK
    var lo = 0f; var hi = 1f
    for (i in 0 until 7) {
      val mid = (lo + hi) / 2f
      if (ColorUtils.calculateContrast(ColorUtils.blendARGB(color, end, mid), on) >= least) hi = mid else lo = mid
    }
    return ColorUtils.blendARGB(color, end, hi)
  }

  private fun named(w: Word, text: Int): Int {
    val family = DeepGlass.family(); val dark = Theme.isDark()
    return when (w.token) {
      null -> opaque(w.rgb)
      "muted" -> Theme.getColor(ColorId.textLight)
      "border" -> if (family != null) fade(text, if (dark) .22f else .16f) else Theme.getColor(ColorId.separator)
      "surface" -> family?.pill ?: Theme.getColor(ColorId.iv_textCodeBackground)
      "card" -> family?.card ?: Theme.getColor(ColorId.iv_preBlockBackground)
      "bg" -> family?.opaqueBar ?: Theme.getColor(ColorId.chatBackground)
      "accent" -> family?.accent ?: Theme.getColor(ColorId.iconActive)
      else -> HUES[w.token]?.let { opaque(it[if (dark) 1 else 0]) } ?: text
    }
  }

  /** Behind code within a text. */
  fun code(): Int = Theme.getColor(ColorId.iv_textCodeBackground)

  /** The line that "---" draws between two paragraphs. */
  @JvmStatic fun hairline(textColor: Int): Int = fade(textColor, if (Theme.isDark()) .20f else .15f)

  private fun opaque(color: Int) = color or (0xFF shl 24)

  fun fade(color: Int, alpha: Float): Int =
    if (alpha >= 1f) color else ColorUtils.setAlphaComponent(color, Math.round(Color.alpha(color) * Math.max(0f, alpha)))

  // ---------------------------------------------------------------- shapes

  /** The corner of a card; [inset] deep in another one it follows that one's. */
  fun corner(inset: Float): Float = if (inset <= 0f) GlassCards.RADIUS_DP else Math.max(8f, GlassCards.RADIUS_DP - inset)

  /** The shape under an icon on a square of [size] at 0,0; [icon] is its name. */
  fun tile(out: Path, icon: String, size: Float) {
    out.addRoundRect(0f, 0f, size, size, size * .3f, size * .3f, Path.Direction.CW)
  }

  // ---------------------------------------------------------------- icons

  /** Whether the look's own icons have every one of [names]; if not, all are Lucide's, so that two sets never mix. */
  fun hasIcons(names: Set<String>): Boolean = false

  /** The look's own icon, [size] wide around [cx], [cy]. */
  fun drawIcon(c: Canvas, name: String, cx: Float, cy: Float, size: Float, color: Int, on: Ground) { }

  /** How thick the lines of a Lucide icon of [size] are: like the letters beside it, and not thin when it is large. */
  fun iconStroke(size: Float, bold: Boolean): Float = Math.max(if (bold) 2f else 1.7f, size / 24f * 1.5f)

  // ---------------------------------------------------------------- type

  /** The app's nearest face: it has a regular, a medium and a bold, one italic and one mono. */
  fun face(p: TextPaint, weight: Int, italic: Boolean, mono: Boolean) {
    p.typeface = when {
      mono -> Fonts.getRobotoMono()
      weight >= 600 -> Fonts.getRobotoBold()
      weight >= 500 -> Fonts.getRobotoMedium()
      italic -> Fonts.getRobotoItalic()
      else -> Fonts.getRobotoRegular()
    } ?: Typeface.DEFAULT
    p.textSkewX = if (italic && (mono || weight >= 500)) Fonts.TEXT_SKEW_ITALIC else 0f
  }

  /** For a shader: only [p]'s opacity counts there. */
  fun opacity(p: Paint, alpha: Float) {
    p.color = Color.BLACK
    p.alpha = Math.round(Math.min(1f, Math.max(0f, alpha)) * 255f)
  }
}
