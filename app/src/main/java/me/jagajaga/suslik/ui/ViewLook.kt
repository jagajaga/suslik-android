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
import androidx.core.graphics.PaintCompat
import me.jagajaga.suslik.ui.glass.DeepGlass
import me.jagajaga.suslik.ui.glass.Expressive
import me.jagajaga.suslik.ui.glass.Expressive.Tone
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.theme.ThemeManager
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.UI
import java.util.concurrent.ConcurrentHashMap

/**
 * What a drawing in an answer is made of. The bot says what is drawn and how it is laid out (core/Drawing); this one file
 * says what its words mean in the app's look ([Expressive]: Material or One UI): every colour, corner, icon and font.
 * [DrawingBlock] only paints what it is told here (scripts/check-native.sh), so a new look of the app is a new version of
 * this file and nothing else.
 */
// feature: chat.markdown
object ViewLook {
  // ---------------------------------------------------------------- colours

  /** A colour as the bot wrote it: a name ([token]) or [rgb], and how much of it. */
  class Word(@JvmField val token: String?, @JvmField val rgb: Int, @JvmField val alpha: Float) {
    /** "blue/15": a soft surface of a hue rather than the hue itself. */
    val tint: Boolean get() = alpha > 0f && alpha <= .3f && token != null && token in HUES
  }

  /**
   * What something lies on: its [color] (opaque, as far as it can be known), the [hue] it is a soft surface of, and whether it
   * is a hue in full ([solid]) or a colour the bot [wrote] in numbers.
   */
  class Ground(
    @JvmField val color: Int, @JvmField val hue: String? = null, @JvmField val bare: Boolean = false, @JvmField val tile: Boolean = false,
    @JvmField val solid: Boolean = false, @JvmField val wrote: Boolean = false,
  )

  /**
   * A bot's hue in the look's own colours: a soft surface ([container]), what is written on it in the same hue ([on]), the
   * same surface once more on top ([deep]), and the hue alone ([solid]): a line, a bar, a word.
   */
  private class Hue(val container: Int, val on: Int, val deep: Int, val solid: Int)

  private val PLAIN = setOf("text", "muted", "border", "surface", "card", "bg")
  private val HUES = setOf("red", "orange", "yellow", "green", "teal", "blue", "violet", "pink", "brown", "grey")

  private fun tone(token: String): Tone = when (token) {
    "orange" -> Tone.CLAY
    "yellow", "brown" -> Tone.AMBER
    "green" -> Tone.LEAF
    "teal" -> Tone.TEAL
    "blue" -> Tone.SKY
    "violet" -> Tone.VIOLET
    else -> Tone.ROSE
  }

  private var known: HashMap<String, Hue> = HashMap()
  private var knownFor: Expressive.Roles? = null

  @Synchronized private fun hue(token: String): Hue {
    val roles = Expressive.roles()
    if (knownFor !== roles) { known = HashMap(); knownFor = roles }
    return known.getOrPut(token) { mix(token, roles) }
  }

  private fun mix(token: String, x: Expressive.Roles): Hue {
    val dark = Expressive.isDark()
    val t = tone(token)
    // The look has seven tones and a bot ten hues: red stands between the rose and the clay, a brown is an amber without its glow.
    fun both(of: (Tone) -> Int): Int = if (token == "red") ColorUtils.blendARGB(of(Tone.ROSE), of(Tone.CLAY), .5f) else of(t)
    if (Expressive.oneUi()) {
      val solid = when (token) {
        "grey" -> x.onSurfaceVariant
        "brown" -> vivid(t.container(), 50f, 28f)
        else -> both { it.container() }
      }
      fun soft(k: Float) = ColorUtils.blendARGB(x.surfaceContainer, solid, k)
      return Hue(soft(if (dark) .22f else .12f), solid, soft(if (dark) .36f else .24f), solid)
    }
    if (token == "grey") return Hue(x.surfaceContainerHighest, x.onSurface, x.outlineVariant, x.onSurfaceVariant)
    val on = both { it.on() }
    val solid = vivid(on, if (dark) 80f else 46f, if (token == "brown") 26f else 52f)
    if (token == "brown") return Hue(ColorUtils.blendARGB(t.container(), x.surfaceContainerHighest, .5f), on, ColorUtils.blendARGB(t.deep(), x.surfaceContainerHighest, .4f), solid)
    return Hue(both { it.container() }, on, both { it.deep() }, solid)
  }

  /** The hue of [color] at a given lightness and strength. */
  private fun vivid(color: Int, lightness: Float, strength: Float): Int {
    val lab = DoubleArray(3)
    ColorUtils.colorToLAB(color, lab)
    val k = strength / Math.max(1.0, Math.hypot(lab[1], lab[2]))
    return ColorUtils.LABToColor(lightness.toDouble(), lab[1] * k, lab[2] * k)
  }

  /** Changes when any of the answers below would. */
  @JvmStatic fun key(textColor: Int): Int = (textColor * 31 + ThemeManager.instance().suslikTargetThemeId()) * 31 + Theme.getColor(ColorId.filling)

  /** The chat behind an answer: one flat colour. */
  fun chat(): Ground = Ground(if (DeepGlass.on()) Expressive.roles().surface else opaque(Theme.getColor(ColorId.chatBackground)), bare = true)

  /** The background of a drawing that is a picture of its own (the viewer, a copy, a file). */
  fun page(): Ground = chat()

  /** What is painted for a box or a shape filled with [w]; what then lies on it is told by [lying]. */
  fun fill(w: Word, on: Ground, textColor: Int): Int {
    if (w.tint) {
      val hue = hue(w.token!!)
      return when {
        on.tile -> if (Expressive.oneUi()) hue.solid else hue.container
        on.hue == w.token -> hue.deep
        else -> hue.container
      }
    }
    // One UI writes white on its colours; they are a shade deeper under letters, but an amber keeps its dark ones.
    val deeper = Expressive.oneUi() && w.alpha >= 1f && w.token in HUES && w.token != "yellow"
    val color = if (deeper) forWhite(hue(w.token!!).solid) else fade(named(w, textColor), w.alpha)
    // A card on a card of the same colour would not be seen.
    return if (color == on.color && (w.token == "card" || w.token == "surface")) Expressive.roles().surfaceContainerHighest else color
  }

  private fun forWhite(color: Int): Int {
    var k = 0f
    while (k < .5f && contrast(Color.WHITE, ColorUtils.blendARGB(color, Color.BLACK, k)) < 4.6) k += .02f
    return ColorUtils.blendARGB(color, Color.BLACK, k)
  }

  fun lying(w: Word, painted: Int, on: Ground, tile: Boolean): Ground =
    Ground(ColorUtils.compositeColors(painted, on.color), if (w.tint) w.token else null, tile = tile, solid = w.alpha > .5f && w.token in HUES, wrote = w.alpha > .5f && w.token == null)

  /** Lines and edges: as they are. */
  fun stroke(w: Word, textColor: Int): Int = fade(named(w, textColor), w.alpha)

  /** Letters ([letters]) and icons: the colour itself where it can be read on [on], else the nearest one that can. */
  fun ink(w: Word, on: Ground, textColor: Int, letters: Boolean): Int {
    if (w.alpha < .6f || (w.token == null && (!letters || on.wrote))) return fade(named(w, textColor), w.alpha)
    val color = when {
      on.tile && on.hue != null -> if (Expressive.oneUi()) Expressive.onBadge() else hue(on.hue).on
      w.token != null && on.hue == w.token -> hue(w.token).on
      else -> onSolid(w, on) ?: named(w, textColor)
    }
    if (on.tile) return fade(color, w.alpha) // the look's own pair
    return fade(readable(opaque(color), on.color, if (letters) 4.5 else 3.0), w.alpha)
  }

  /**
   * Plain letters on a hue in full. The bot cannot know how light the hue is here, so "text", "bg" and a white in numbers all
   * become what reads best on it; on a colour of its own in numbers the bot's letters stay as written.
   */
  private fun onSolid(w: Word, on: Ground): Int? {
    if (!on.solid || !(w.token == null || w.token in PLAIN) || w.token == "muted") return null
    return if (contrast(Color.WHITE, on.color) >= contrast(Color.BLACK, on.color)) Color.WHITE else ColorUtils.blendARGB(Color.BLACK, on.color, .08f)
  }

  private fun readable(color: Int, on: Int, least: Double): Int {
    if (contrast(color, on) >= least) return color
    val end = if (contrast(Color.WHITE, on) > contrast(Color.BLACK, on)) Color.WHITE else Color.BLACK
    var lo = 0f; var hi = 1f
    for (i in 0 until 7) {
      val mid = (lo + hi) / 2f
      if (contrast(ColorUtils.blendARGB(color, end, mid), on) >= least) hi = mid else lo = mid
    }
    return ColorUtils.blendARGB(color, end, hi)
  }

  private fun named(w: Word, text: Int): Int {
    if (w.token == null) return opaque(w.rgb)
    if (w.token in HUES) return hue(w.token).solid
    val x = Expressive.roles(); val deep = DeepGlass.on()
    return when (w.token) {
      "muted" -> if (deep) x.onSurfaceVariant else Theme.getColor(ColorId.textLight)
      // One UI has hardly any lines: in the light its own one is too faint for the axis or the track of a picture.
      "border" -> if (deep && Expressive.oneUi() && !Expressive.isDark()) ColorUtils.blendARGB(x.surface, x.onSurface, .16f) else if (deep) x.outlineVariant else Theme.getColor(ColorId.separator)
      "surface" -> if (deep) x.surfaceContainerHighest else Theme.getColor(ColorId.iv_textCodeBackground)
      "card" -> if (deep) x.surfaceContainer else Theme.getColor(ColorId.iv_preBlockBackground)
      "bg" -> if (deep) x.surface else Theme.getColor(ColorId.chatBackground)
      "accent" -> if (deep) x.primary else Theme.getColor(ColorId.iconActive)
      else -> text
    }
  }

  /** Behind code within a text. */
  fun code(): Int = Theme.getColor(ColorId.iv_textCodeBackground)

  /** The line that "---" draws between two paragraphs. */
  @JvmStatic fun hairline(textColor: Int): Int = if (DeepGlass.on()) Expressive.roles().outlineVariant else fade(textColor, if (Theme.isDark()) .20f else .15f)

  /** [on] is made opaque: a blend of two opaque colours may come out at 254, and with such a ground the sum throws. */
  private fun contrast(color: Int, on: Int): Double = ColorUtils.calculateContrast(color, opaque(on))

  private fun opaque(color: Int) = color or (0xFF shl 24)

  fun fade(color: Int, alpha: Float): Int =
    if (alpha >= 1f) color else ColorUtils.setAlphaComponent(color, Math.round(Color.alpha(color) * Math.max(0f, alpha)))

  // ---------------------------------------------------------------- shapes

  /** The corner of a card; [inset] deep in another one it follows that one's. */
  fun corner(inset: Float): Float = if (inset <= 0f) Expressive.CARD_RADIUS else Math.max(8f, Expressive.CARD_RADIUS - inset)

  /** The shape under an icon on a square of [size] at 0,0; [icon] is its name: the same icon always has the same shape. */
  fun tile(out: Path, icon: String, size: Float) {
    Expressive.shapeOf(icon.hashCode().toLong()).into(out, size / 2f, size / 2f, size / 2f)
  }

  // ---------------------------------------------------------------- icons

  /** Whether the look's own icons have every one of [names]; if not, all are Lucide's, so that two sets never mix. */
  fun hasIcons(names: Set<String>): Boolean = names.all { ViewSymbols.of(it) != 0 }

  /** Outlined and filled: what only drawings need, then the app's own. */
  private val symbols by lazy {
    arrayOf("Outlined", "Filled").map { kind -> arrayOf("Symbols-Views-$kind", "Symbols-$kind").map { Typeface.createFromAsset(UI.getContext().resources.assets, "fonts/$it.ttf") } }
  }
  private val inOwn = ConcurrentHashMap<Int, Boolean>()
  private val symbolPaint = object : ThreadLocal<Paint>() {
    override fun initialValue() = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).also { it.textAlign = Paint.Align.CENTER }
  }

  /** The look's own icon, [size] wide around [cx], [cy]: an outline, and filled on a tile as everywhere in the app. */
  fun drawIcon(c: Canvas, name: String, cx: Float, cy: Float, size: Float, color: Int, on: Ground) {
    val code = ViewSymbols.of(name)
    val p = symbolPaint.get()!!
    val fonts = symbols[if (on.tile) 1 else 0]
    val glyph = String(Character.toChars(code))
    p.typeface = fonts[0]
    if (!inOwn.getOrPut(code) { PaintCompat.hasGlyph(p, glyph) }) p.typeface = fonts[1]
    p.textSize = size
    p.color = color
    c.drawText(glyph, cx, cy + size / 2f, p) // the em box is the icon's own square, its bottom on the baseline
  }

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
