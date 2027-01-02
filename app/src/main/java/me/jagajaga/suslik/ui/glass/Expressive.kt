/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.graphics.ColorUtils
import org.thunderdog.challegram.theme.ThemeId
import org.thunderdog.challegram.theme.ThemeManager
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The look of the app. There are two, each with its light and dark themes: Material 3 Expressive, compact (the default),
 * and One UI ([oneUi]: Samsung's calm grey page, white cards with hairlines, one rounded square for every icon, a frosted
 * bottom bar). Picking One UI's theme switches the whole look. The one place for its colour roles, the seven tones of the icons
 * and cards, the shapes, the symbols and the sizes. Screens take everything from here; nothing else holds a colour
 * number, a corner or a row height of its own (scripts/check-native.sh).
 *
 * The colours are Google's tonal palettes of one seed (green #0B7A4B, blue #1C64CC); the theme files
 * (app/src/main/other/themes/Deep *.tgx-theme) hold the same roles for Telegram X's own views.
 */
// feature: look.glass
object Expressive {
  /** Material 3's colour roles, all opaque. */
  class Roles(
    @JvmField val surface: Int, @JvmField val surfaceContainerLow: Int, @JvmField val surfaceContainer: Int,
    @JvmField val surfaceContainerHigh: Int, @JvmField val surfaceContainerHighest: Int,
    @JvmField val onSurface: Int, @JvmField val onSurfaceVariant: Int, @JvmField val primary: Int, @JvmField val onPrimary: Int,
    @JvmField val secondaryContainer: Int, @JvmField val onSecondaryContainer: Int, @JvmField val outlineVariant: Int,
  )

  private val GREEN_DARK = Roles(0xFF0F1511.toInt(), 0xFF171D19.toInt(), 0xFF1B211D.toInt(), 0xFF262B27.toInt(), 0xFF313632.toInt(),
    0xFFDFE4DD.toInt(), 0xFFC0C9C0.toInt(), 0xFF93D5AA.toInt(), 0xFF003920.toInt(), 0xFF374B3E.toInt(), 0xFFD1E8D6.toInt(), 0xFF414942.toInt())
  private val GREEN_LIGHT = Roles(0xFFF6FBF4.toInt(), 0xFFF0F5EE.toInt(), 0xFFEAEFE8.toInt(), 0xFFE4EAE3.toInt(), 0xFFDFE4DD.toInt(),
    0xFF171D19.toInt(), 0xFF414942.toInt(), 0xFF296A47.toInt(), 0xFFFFFFFF.toInt(), 0xFFD1E8D6.toInt(), 0xFF374B3E.toInt(), 0xFFC0C9C0.toInt())
  private val BLUE_DARK = Roles(0xFF111318.toInt(), 0xFF1A1B20.toInt(), 0xFF1E1F25.toInt(), 0xFF282A2F.toInt(), 0xFF33353A.toInt(),
    0xFFE2E2E9.toInt(), 0xFFC5C6D0.toInt(), 0xFFAEC6FF.toInt(), 0xFF112F60.toInt(), 0xFF3F4759.toInt(), 0xFFDBE2F9.toInt(), 0xFF44474F.toInt())
  private val BLUE_LIGHT = Roles(0xFFF9F9FF.toInt(), 0xFFF3F3FA.toInt(), 0xFFEEEDF4.toInt(), 0xFFE8E7EF.toInt(), 0xFFE2E2E9.toInt(),
    0xFF1A1B20.toInt(), 0xFF44474F.toInt(), 0xFF445E91.toInt(), 0xFFFFFFFF.toInt(), 0xFFDBE2F9.toInt(), 0xFF3F4759.toInt(), 0xFFC5C6D0.toInt())

  private val ONE_DARK = Roles(0xFF000000.toInt(), 0xFF101114.toInt(), 0xFF1A1B1E.toInt(), 0xFF1F2024.toInt(), 0xFF303137.toInt(),
    0xFFFAFAFC.toInt(), 0xFF9B9CA3.toInt(), 0xFF3E87F5.toInt(), 0xFFFFFFFF.toInt(), 0xFF303137.toInt(), 0xFFFAFAFC.toInt(), 0xFF34353B.toInt())
  private val ONE_LIGHT = Roles(0xFFF1F2F6.toInt(), 0xFFF7F8FA.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0xFFE9EBF0.toInt(),
    0xFF0B0B0D.toInt(), 0xFF62636A.toInt(), 0xFF0A6CF5.toInt(), 0xFFFFFFFF.toInt(), 0xFFE9EBF0.toInt(), 0xFF0B0B0D.toInt(), 0xFFE2E4EA.toInt())

  /** Whether the look is One UI rather than Material. Screens ask only where the two differ in more than colours and sizes. */
  @JvmStatic fun oneUi(): Boolean = DeepGlass.isOne(themeId())

  /** What a section's header is written in, an unread badge's colour, and the user's own bubble. */
  @JvmStatic fun header(): Int = if (oneUi()) roles().onSurfaceVariant else roles().primary
  @JvmStatic fun badge(): Int = if (oneUi()) 0xFFE0451C.toInt() else roles().primary
  @JvmStatic fun onBadge(): Int = if (oneUi()) Color.WHITE else roles().onPrimary
  @JvmStatic fun bubbleOut(): Int = if (oneUi() && isDark()) 0xFF2569DC.toInt() else roles().primary

  /** One UI's frosted surfaces (the bottom bar and the button beside it): the tint over the blurred content, its edge. */
  @JvmStatic fun frost(): Int = if (isDark()) 0xB8303138.toInt() else 0xB8FCFCFF.toInt()
  @JvmStatic fun frostEdge(): Int = if (isDark()) 0x29FFFFFF else 0xF2FFFFFF.toInt()
  /** The part that is chosen on a frosted or plain surface (the open tab, the picked folder). */
  @JvmStatic fun highlight(): Int = if (isDark()) 0x26FFFFFF else 0x17141828

  private fun themeId(): Int = ThemeManager.instance().suslikTargetThemeId()

  @JvmStatic fun roles(): Roles = themeId().let { SusLook.roles(it) ?: ownRoles(it) }

  /** The roles theme [id] comes with (SusLook: the wallpaper's may take their place). */
  internal fun ownRoles(id: Int): Roles = when (id) {
    ThemeId.DEEP_GREEN -> GREEN_DARK
    ThemeId.DEEP_BLUE -> BLUE_DARK
    ThemeId.DEEP_BLUE_LIGHT -> BLUE_LIGHT
    ThemeId.DEEP_ONE -> ONE_DARK
    ThemeId.DEEP_ONE_LIGHT -> ONE_LIGHT
    else -> if (id == ThemeId.DEEP_GREEN_LIGHT || !org.thunderdog.challegram.theme.Theme.isDark()) GREEN_LIGHT else GREEN_DARK
  }

  @JvmStatic fun isDark(): Boolean = org.thunderdog.challegram.theme.Theme.isDarkTheme(themeId())

  // ---------------------------------------------------------------- tones

  /** A container colour, what is written on it, and the deeper shape drawn in it: in the light and in the dark theme. */
  enum class Tone(private val light: Int, private val onLight: Int, private val deepLight: Int, private val dark: Int, private val onDark: Int, private val deepDark: Int, private val one: Int) {
    ROSE(0xFFFFDDE3.toInt(), 0xFF653241.toInt(), 0xFFFFB9CA.toInt(), 0xFF6B2E41.toInt(), 0xFFFFD1DB.toInt(), 0xFF874558.toInt(), 0xFFE8436E.toInt()),
    CLAY(0xFFFFDFD2.toInt(), 0xFF66351F.toInt(), 0xFFFFBDA2.toInt(), 0xFF6B3217.toInt(), 0xFFFFD4C3.toInt(), 0xFF88482C.toInt(), 0xFFE85C31.toInt()),
    VIOLET(0xFFF2DEFF.toInt(), 0xFF4F3963.toInt(), 0xFFDEC1F5.toInt(), 0xFF51366B.toInt(), 0xFFEDD4FF.toInt(), 0xFF6A4D85.toInt(), 0xFF7D55EC.toInt()),
    LEAF(0xFFC9F0BD.toInt(), 0xFF294A25.toInt(), 0xFFB0D7A5.toInt(), 0xFF214B1E.toInt(), 0xFFB9EAAC.toInt(), 0xFF396333.toInt(), 0xFF2FA351.toInt()),
    TEAL(0xFFB0F1F0.toInt(), 0xFF004A4A.toInt(), 0xFF97D7D7.toInt(), 0xFF004A4A.toInt(), 0xFF96EBEB.toInt(), 0xFF006464.toInt(), 0xFF10989F.toInt()),
    SKY(0xFFDAE5FF.toInt(), 0xFF2B4268.toInt(), 0xFFB5CDFA.toInt(), 0xFF214272.toInt(), 0xFFCDDDFF.toInt(), 0xFF3B5A8B.toInt(), 0xFF2C7BF0.toInt()),
    AMBER(0xFFFFE0BD.toInt(), 0xFF5C3B07.toInt(), 0xFFF5C384.toInt(), 0xFF5D3B00.toInt(), 0xFFFFD6A4.toInt(), 0xFF7B510C.toInt(), 0xFFED9210.toInt());

    /** An icon's shape and the symbol on it. */
    fun container() = if (oneUi()) one else if (isDark()) dark else light
    fun on() = if (oneUi()) Color.WHITE else if (isDark()) onDark else onLight
    fun deep() = if (oneUi()) one else if (isDark()) deepDark else deepLight

    /** A whole card or strip of this tone: One UI's cards are plain, only their icons have colour. */
    fun card() = if (oneUi()) roles().surfaceContainer else container()
    fun onCard() = if (oneUi()) roles().onSurface else on()
    fun onCardSoft() = if (oneUi()) roles().onSurfaceVariant else on()
    /** A card's main button and its text, and the quieter one beside it. In One UI's night the blue that carries white text, as the user's own bubble. */
    fun button() = if (oneUi()) bubbleOut() else on()
    fun onButton() = if (oneUi()) roles().onPrimary else container()
    fun button2() = if (oneUi()) roles().secondaryContainer else deep()
    fun onButton2() = if (oneUi()) roles().onSecondaryContainer else on()
  }

  /** The tone of Telegram X's accent colour [id] (0 red, 1 orange, 2 violet, 3 green, 4 cyan, 5 blue, 6 pink; then by turns). */
  @JvmStatic fun toneOf(id: Int): Tone = when {
    id == 6 -> Tone.ROSE
    id == 0 -> Tone.AMBER
    else -> Tone.entries[Math.floorMod(id, Tone.entries.size)]
  }

  // ---------------------------------------------------------------- shapes

  /** Wavy circles: [lobes] waves of depth [depth] of the radius. In One UI every one of them is the same rounded square. */
  enum class Shape(private val lobes: Int, private val depth: Float, private val turn: Float = 0f) {
    COOKIE(12, .045f), SOFT(8, .07f), CLOVER(4, .13f, (PI / 4).toFloat()), FLOWER(8, .17f), SUN(10, .10f), SIX(6, .06f);

    /** Centred on 0,0, radius 1. */
    private val unit: Path by lazy {
      Path().also { p ->
        val steps = lobes * 20
        for (k in 0 until steps) {
          val t = 2.0 * PI * k / steps
          val r = 1.0 - depth + depth * cos(lobes * t)
          val x = (r * cos(t + turn)).toFloat(); val y = (r * sin(t + turn)).toFloat()
          if (k == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
      }
    }

    /** Puts the shape of [radius] px around [cx], [cy] into [out]. */
    fun into(out: Path, cx: Float, cy: Float, radius: Float) {
      matrix.setScale(radius, radius)
      matrix.postTranslate(cx, cy)
      (if (oneUi()) SQUARE else unit).transform(matrix, out)
    }
  }

  /** One UI's rounded square (a superellipse), centred on 0,0, half a side 1. */
  private val SQUARE: Path by lazy {
    Path().also { p ->
      for (k in 0 until 180) {
        val t = PI * k / 90; val x = cos(t); val y = sin(t)
        fun soft(v: Double) = (Math.signum(v) * Math.pow(Math.abs(v), .56)).toFloat()
        if (k == 0) p.moveTo(soft(x), soft(y)) else p.lineTo(soft(x), soft(y))
      }
      p.close()
    }
  }

  private val matrix = Matrix()
  private val path = Path()
  private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

  /** The shape a picture or an icon always has: the same [key] (a chat's id, an emoji) gives the same one. */
  @JvmStatic fun shapeOf(key: Long): Shape {
    val h = (key xor (key ushr 17)) * -7046029254386353131L
    return ICON_SHAPES[((h ushr 33) % ICON_SHAPES.size).toInt()]
  }
  private val ICON_SHAPES = arrayOf(Shape.COOKIE, Shape.CLOVER, Shape.SIX, Shape.SUN, Shape.SOFT)

  @JvmStatic @JvmOverloads fun drawShape(c: Canvas, shape: Shape, cx: Float, cy: Float, radius: Float, color: Int, alpha: Float = 1f) {
    if (alpha <= 0f || radius <= 0f) return
    shape.into(path, cx, cy, radius)
    paint.color = fade(color, alpha)
    c.drawPath(path, paint)
  }

  @JvmStatic fun fade(color: Int, alpha: Float): Int = if (alpha >= 1f) color else ColorUtils.setAlphaComponent(color, (Color.alpha(color) * alpha).toInt().coerceIn(0, 255))

  // ---------------------------------------------------------------- symbols and emoji

  private val filled by lazy { Typeface.createFromAsset(UI.getContext().resources.assets, "fonts/Symbols-Filled.ttf") }
  private val outlined by lazy { Typeface.createFromAsset(UI.getContext().resources.assets, "fonts/Symbols-Outlined.ttf") }
  private val symbolPaint = Paint(Paint.ANTI_ALIAS_FLAG).also { it.textAlign = Paint.Align.CENTER }
  private val emojiPaint = Paint(Paint.ANTI_ALIAS_FLAG).also { it.textAlign = Paint.Align.CENTER }

  /** A symbol ([Symbols]) of [size] px centred on [cx], [cy]. Anything that is not one (a drawable's id) draws nothing. */
  @JvmStatic @JvmOverloads fun drawSymbol(c: Canvas, symbol: Int, cx: Float, cy: Float, size: Float, color: Int, fill: Boolean = true) {
    if (symbol !in 0xE000..0xF8FF) return // the private area every symbol of the font is in
    symbolPaint.typeface = if (fill) filled else outlined
    symbolPaint.textSize = size
    symbolPaint.color = color
    // The symbols' em box is the icon's own 24 dp square, its bottom on the baseline.
    c.drawText(String(Character.toChars(symbol)), cx, cy + size / 2f, symbolPaint)
  }

  /** What an emoji looks like here: its symbol in [color], or the emoji itself when it has none. [radius] is the shape's. */
  @JvmStatic fun drawMark(c: Canvas, emoji: String, cx: Float, cy: Float, radius: Float, color: Int, alpha: Float) {
    val symbol = Symbols.of(emoji)
    if (symbol != 0) {
      drawSymbol(c, symbol, cx, cy, radius * 1.08f, fade(color, alpha))
      return
    }
    emojiPaint.textSize = radius * .95f
    emojiPaint.alpha = (255 * alpha).toInt()
    val fm = emojiPaint.fontMetrics
    c.drawText(emoji, cx, cy - (fm.ascent + fm.descent) / 2f, emojiPaint)
  }

  // ---------------------------------------------------------------- progress

  private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).also { it.style = Paint.Style.STROKE; it.strokeCap = Paint.Cap.ROUND }
  private val wave = Path()

  /** The wavy progress line from [l] to [r] around [cy]: a wave up to [progress], a straight track after it. One UI: a plain bar. */
  @JvmStatic fun drawWave(c: Canvas, l: Float, r: Float, cy: Float, progress: Float, color: Int, track: Int) {
    if (oneUi()) {
      val s = dp(5f); val p = progress.coerceIn(0f, 1f)
      wavePaint.strokeWidth = s
      wavePaint.color = track
      c.drawLine(l + s / 2, cy, r - s / 2, cy, wavePaint)
      wavePaint.color = color
      if (p > 0f) c.drawLine(l + s / 2, cy, l + s / 2 + (r - l - s) * p, cy, wavePaint)
      return
    }
    val stroke = dp(3.5f); val amp = dp(2.6f); val period = dp(30f)
    wavePaint.strokeWidth = stroke
    val from = l + stroke / 2; val end = r - stroke / 2
    val to = from + (end - from) * progress.coerceIn(0f, 1f)
    if (to + stroke * 2 < end) {
      wavePaint.color = track
      c.drawLine(if (progress <= 0f) from else to + stroke * 2, cy, end, cy, wavePaint)
    }
    if (progress <= 0f) return
    wave.reset(); wave.moveTo(from, cy)
    var x = from
    while (x < to) { x = Math.min(to, x + dp(2f)); wave.lineTo(x, cy + amp * sin((x - from) / period * 2 * PI).toFloat()) }
    wavePaint.color = color
    c.drawPath(wave, wavePaint)
  }

  // ---------------------------------------------------------------- grouped rows

  private val rect = RectF()
  private val radii = FloatArray(8)

  /** One row of a group: big corners where the group starts ([first]) and ends ([last]), small ones where rows meet. */
  @JvmStatic @JvmOverloads fun drawGroupRow(c: Canvas, l: Float, t: Float, r: Float, b: Float, first: Boolean, last: Boolean, color: Int, lineStart: Float = TEXT_START) {
    if (r <= l || b <= t) return
    val big = Math.min(dp(GROUP_RADIUS), (b - t) / 2f); val small = dp(ROW_RADIUS)
    val top = if (first) big else small; val bottom = if (last) big else small
    for (k in 0 until 4) { radii[k] = top; radii[k + 4] = bottom }
    rect.set(l, t, r, b)
    path.reset()
    path.addRoundRect(rect, radii, Path.Direction.CW)
    paint.color = color
    c.drawPath(path, paint)
    if (oneUi() && !first && lineStart != NO_LINE) drawHairline(c, l + dp(lineStart), r - dp(16f), t)
  }

  /** One UI's line between two rows of a card, along [y]. */
  @JvmStatic fun drawHairline(c: Canvas, l: Float, r: Float, y: Float) {
    paint.color = roles().outlineVariant
    c.drawRect(l, y, r, y + Math.max(1f, dp(.67f)), paint)
  }

  // ---------------------------------------------------------------- sizes, dp (those that differ between the looks are read when drawn)

  /** A group of rows: from the screen's sides, its outer corners, the corners between rows and the gap between them. */
  @JvmStatic val MARGIN: Float get() = if (oneUi()) 10f else 8f
  @JvmStatic val GROUP_RADIUS: Float get() = if (oneUi()) 24f else 18f
  @JvmStatic val ROW_RADIUS: Float get() = if (oneUi()) 0f else 4f
  @JvmStatic val ROW_GAP: Float get() = if (oneUi()) 0f else 2f
  /** A list row with a title and one line, its icon, and where its text starts (from the row's left edge). */
  const val ROW_HEIGHT = 48f
  const val ICON = 36f
  const val ROW_PAD = 10f
  const val TEXT_START = ROW_PAD + ICON + 10f
  /** [drawGroupRow]: no line above this row. */
  const val NO_LINE = -1f
  const val TITLE_SP = 15f
  const val LINE_SP = 13f
  @JvmStatic val CARD_RADIUS: Float get() = if (oneUi()) 24f else 20f
  const val BUTTON_HEIGHT = 38f
  /** Where a page's title starts beside the back button: the button's edge (38 dp in the middle of its 56) and 10 dp. */
  const val TITLE_START = 57f
  /** The bar that floats at the bottom and the button beside it. */
  @JvmStatic val BAR_HEIGHT: Float get() = if (oneUi()) 58f else 52f
  @JvmStatic val BAR_MARGIN: Float get() = if (oneUi()) 14f else 10f
  @JvmStatic val FAB_RADIUS: Float get() = if (oneUi()) 29f else 18f

  @JvmStatic fun dp(v: Float): Float = Screen.dp(v).toFloat()
}
