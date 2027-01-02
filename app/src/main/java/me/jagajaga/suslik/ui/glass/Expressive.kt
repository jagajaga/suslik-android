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
 * The look of the app: Material 3 Expressive, compact. The one place for its colour roles, the seven tones of the icons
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

  private fun themeId(): Int = ThemeManager.instance().suslikTargetThemeId()

  @JvmStatic fun roles(): Roles = when (themeId()) {
    ThemeId.DEEP_GREEN -> GREEN_DARK
    ThemeId.DEEP_BLUE -> BLUE_DARK
    ThemeId.DEEP_BLUE_LIGHT -> BLUE_LIGHT
    else -> if (themeId() == ThemeId.DEEP_GREEN_LIGHT || !org.thunderdog.challegram.theme.Theme.isDark()) GREEN_LIGHT else GREEN_DARK
  }

  @JvmStatic fun isDark(): Boolean = org.thunderdog.challegram.theme.Theme.isDarkTheme(themeId())

  // ---------------------------------------------------------------- tones

  /** A container colour, what is written on it, and the deeper shape drawn in it: in the light and in the dark theme. */
  enum class Tone(private val light: Int, private val onLight: Int, private val deepLight: Int, private val dark: Int, private val onDark: Int, private val deepDark: Int) {
    ROSE(0xFFFFDDE3.toInt(), 0xFF653241.toInt(), 0xFFFFB9CA.toInt(), 0xFF6B2E41.toInt(), 0xFFFFD1DB.toInt(), 0xFF874558.toInt()),
    CLAY(0xFFFFDFD2.toInt(), 0xFF66351F.toInt(), 0xFFFFBDA2.toInt(), 0xFF6B3217.toInt(), 0xFFFFD4C3.toInt(), 0xFF88482C.toInt()),
    VIOLET(0xFFF2DEFF.toInt(), 0xFF4F3963.toInt(), 0xFFDEC1F5.toInt(), 0xFF51366B.toInt(), 0xFFEDD4FF.toInt(), 0xFF6A4D85.toInt()),
    LEAF(0xFFC9F0BD.toInt(), 0xFF294A25.toInt(), 0xFFB0D7A5.toInt(), 0xFF214B1E.toInt(), 0xFFB9EAAC.toInt(), 0xFF396333.toInt()),
    TEAL(0xFFB0F1F0.toInt(), 0xFF004A4A.toInt(), 0xFF97D7D7.toInt(), 0xFF004A4A.toInt(), 0xFF96EBEB.toInt(), 0xFF006464.toInt()),
    SKY(0xFFDAE5FF.toInt(), 0xFF2B4268.toInt(), 0xFFB5CDFA.toInt(), 0xFF214272.toInt(), 0xFFCDDDFF.toInt(), 0xFF3B5A8B.toInt()),
    AMBER(0xFFFFE0BD.toInt(), 0xFF5C3B07.toInt(), 0xFFF5C384.toInt(), 0xFF5D3B00.toInt(), 0xFFFFD6A4.toInt(), 0xFF7B510C.toInt());

    fun container() = if (isDark()) dark else light
    fun on() = if (isDark()) onDark else onLight
    fun deep() = if (isDark()) deepDark else deepLight
  }

  /** The tone of Telegram X's accent colour [id] (0 red, 1 orange, 2 violet, 3 green, 4 cyan, 5 blue, 6 pink; then by turns). */
  @JvmStatic fun toneOf(id: Int): Tone = when {
    id == 6 -> Tone.ROSE
    id == 0 -> Tone.AMBER
    else -> Tone.entries[Math.floorMod(id, Tone.entries.size)]
  }

  // ---------------------------------------------------------------- shapes

  /** Wavy circles: [lobes] waves of depth [depth] of the radius. */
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
      unit.transform(matrix, out)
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

  /** A symbol ([Symbols]) of [size] px centred on [cx], [cy]. */
  @JvmStatic @JvmOverloads fun drawSymbol(c: Canvas, symbol: Int, cx: Float, cy: Float, size: Float, color: Int, fill: Boolean = true) {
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

  /** The wavy progress line from [l] to [r] around [cy]: a wave up to [progress], a straight track after it. */
  @JvmStatic fun drawWave(c: Canvas, l: Float, r: Float, cy: Float, progress: Float, color: Int, track: Int) {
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
  @JvmStatic fun drawGroupRow(c: Canvas, l: Float, t: Float, r: Float, b: Float, first: Boolean, last: Boolean, color: Int) {
    if (r <= l || b <= t) return
    val big = Math.min(dp(GROUP_RADIUS), (b - t) / 2f); val small = dp(ROW_RADIUS)
    val top = if (first) big else small; val bottom = if (last) big else small
    for (k in 0 until 4) { radii[k] = top; radii[k + 4] = bottom }
    rect.set(l, t, r, b)
    path.reset()
    path.addRoundRect(rect, radii, Path.Direction.CW)
    paint.color = color
    c.drawPath(path, paint)
  }

  // ---------------------------------------------------------------- sizes, dp

  /** A group of rows: from the screen's sides, its outer corners, the corners between rows and the gap between them. */
  const val MARGIN = 8f
  const val GROUP_RADIUS = 18f
  const val ROW_RADIUS = 4f
  const val ROW_GAP = 2f
  /** A list row with a title and one line, its icon, and where its text starts (from the row's left edge). */
  const val ROW_HEIGHT = 48f
  const val ICON = 36f
  const val ROW_PAD = 10f
  const val TEXT_START = ROW_PAD + ICON + 10f
  const val TITLE_SP = 15f
  const val LINE_SP = 13f
  const val CARD_RADIUS = 20f
  const val BUTTON_HEIGHT = 38f
  /** The bar that floats at the bottom and the button beside it. */
  const val BAR_HEIGHT = 52f
  const val BAR_MARGIN = 10f
  const val FAB_RADIUS = 18f

  @JvmStatic fun dp(v: Float): Float = Screen.dp(v).toFloat()
}
