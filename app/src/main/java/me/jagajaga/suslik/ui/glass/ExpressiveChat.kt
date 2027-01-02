/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint

/**
 * The conversation's own parts of the look ([Expressive]): bubbles, connected buttons, the coloured card and the flower
 * that turns while the bot works. Sizes in dp, drawing in px.
 */
// feature: look.glass
object ExpressiveChat {
  /** Cards, buttons and bubbles from the screen's sides; plain text is 4 dp further in. */
  const val SIDE = 12f
  const val TEXT_SIDE = 16f
  /** Selecting messages: how far plain content moves to clear its check, and where the check's centre stands. */
  const val SELECT_SHIFT = 12f
  const val SELECT_CHECK = 12f
  /** A bubble's corners; the one at its sender's side, at the bottom, is the tail. */
  @JvmStatic val BUBBLE_RADIUS: Float get() = if (Expressive.oneUi()) 20f else 18f
  @JvmStatic val BUBBLE_TAIL: Float get() = if (Expressive.oneUi()) 5f else 6f
  const val BUBBLE_PAD = 13f
  const val BUBBLE_PAD_V = 8f
  /** An own message is at most this wide, or [BUBBLE_MAX_PART] of a wide screen. */
  const val BUBBLE_MAX = 300f
  const val BUBBLE_MAX_PART = .78f
  /** Where two buttons of a row meet; One UI's are separate full pills. */
  @JvmStatic val CONNECTED_RADIUS: Float get() = if (Expressive.oneUi()) Expressive.BUTTON_HEIGHT / 2f else 6f
  const val CONNECTED_GAP = 2f

  /** Which of the looks is on: 0 none (Telegram X's other themes), 1 Material, 2 One UI. What is measured once is measured again when it changes. */
  @JvmStatic fun look(): Int = if (!DeepGlass.on()) 0 else if (Expressive.oneUi()) 2 else 1

  /** What deletes or refuses: its button's colour and the text on it. */
  @JvmStatic fun danger(): Int = if (Expressive.oneUi()) 0xFFC6281C.toInt() else Expressive.Tone.ROSE.container()
  @JvmStatic fun onDanger(): Int = if (Expressive.oneUi()) Color.WHITE else Expressive.Tone.ROSE.on()

  private val path = Path()
  private val rect = RectF()
  private val radii = FloatArray(8)
  private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

  private fun corners(l: Float, t: Float, r: Float, b: Float, tl: Float, tr: Float, br: Float, bl: Float): Path {
    val max = Math.min(r - l, b - t) / 2f
    radii[0] = Math.min(tl, max); radii[1] = radii[0]
    radii[2] = Math.min(tr, max); radii[3] = radii[2]
    radii[4] = Math.min(br, max); radii[5] = radii[4]
    radii[6] = Math.min(bl, max); radii[7] = radii[6]
    rect.set(l, t, r, b)
    path.reset()
    path.addRoundRect(rect, radii, Path.Direction.CW)
    return path
  }

  @JvmStatic fun drawCorners(c: Canvas, l: Float, t: Float, r: Float, b: Float, tl: Float, tr: Float, br: Float, bl: Float, color: Int) {
    if (r <= l || b <= t || color ushr 24 == 0) return
    paint.color = color
    c.drawPath(corners(l, t, r, b, tl, tr, br, bl), paint)
  }

  @JvmStatic fun drawRound(c: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) =
    drawCorners(c, l, t, r, b, radius, radius, radius, radius, color)

  /** What is drawn next stays inside this rounded rectangle (until the canvas is restored). */
  @JvmStatic fun clipRound(c: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float) {
    c.clipPath(corners(l, t, r, b, radius, radius, radius, radius))
  }

  /** What lies under an incoming message that is not plain text (a file, a picture, a group's messages). */
  /** A card that floats over the chat (the mentions and commands over the composer): its fill and a soft shadow. */
  @JvmStatic fun drawFloatingCard(c: Canvas, l: Int, t: Int, r: Int, b: Int, radius: Float) =
    DeepGlass.drawPanel(c, l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat(), radius, Expressive.roles().surfaceContainer, 0, 0,
      if (Expressive.isDark()) 0x66000000 else 0x29000000, Expressive.dp(8f), Expressive.dp(2f))

  @JvmStatic fun bubbleIn(): Int = Expressive.roles().surfaceContainer

  /** One button of a connected row: round where the row starts and ends, [CONNECTED_RADIUS] where buttons meet; [chosen] is a full pill. */
  @JvmStatic fun drawConnected(c: Canvas, l: Float, t: Float, r: Float, b: Float, first: Boolean, last: Boolean, chosen: Boolean, color: Int) {
    val big = (b - t) / 2f; val small = Expressive.dp(CONNECTED_RADIUS)
    val left = if (first || chosen) big else small; val right = if (last || chosen) big else small
    drawCorners(c, l, t, r, b, left, right, right, left, color)
  }

  /** The coloured card: [tone]'s container and a big shape of its deeper colour running off a right corner. One UI: a plain card. */
  @JvmStatic @JvmOverloads fun drawToneCard(c: Canvas, l: Float, t: Float, r: Float, b: Float, tone: Expressive.Tone, shape: Expressive.Shape, atTop: Boolean = false) {
    val radius = Expressive.dp(Expressive.CARD_RADIUS)
    drawRound(c, l, t, r, b, radius, tone.card())
    if (Expressive.oneUi()) return
    val s = c.save()
    c.clipPath(corners(l, t, r, b, radius, radius, radius, radius))
    val big = Expressive.dp(if (atTop) 65f else 55f)
    Expressive.drawShape(c, shape, r - Expressive.dp(35f), if (atTop) t + Expressive.dp(25f) else b - Expressive.dp(15f), big, tone.deep(), .45f)
    c.restoreToCount(s)
  }

  /** What moves while the bot works: a turning flower, One UI's breathing sparkle; [now] in ms. */
  @JvmStatic @JvmOverloads fun drawWorking(c: Canvas, cx: Float, cy: Float, radius: Float, now: Long, color: Int, alpha: Float = 1f) {
    if (Expressive.oneUi()) {
      val breath = .5f + .5f * kotlin.math.cos(now % BREATH_MS * 2.0 * Math.PI / BREATH_MS).toFloat()
      Expressive.drawSymbol(c, Symbols.AUTO_AWESOME, cx, cy, radius * 2f * (.9f + .1f * breath), Expressive.fade(AI, alpha))
      return
    }
    val s = c.save()
    c.rotate((now % TURN_MS) * 360f / TURN_MS, cx, cy)
    Expressive.drawShape(c, Expressive.Shape.FLOWER, cx, cy, radius, color, alpha)
    c.restoreToCount(s)
  }
  private const val TURN_MS = 6000L
  private const val BREATH_MS = 1600L

  private const val AI = 0xFF7C5CF6.toInt()
  private val aiShader = LinearGradient(0f, 0f, 1f, 0f, intArrayOf(0xFF3B82F6.toInt(), 0xFF8B5CF6.toInt(), 0xFFE0569B.toInt()), floatArrayOf(0f, .6f, 1f), Shader.TileMode.CLAMP)
  private val aiMatrix = Matrix()

  /** One UI's words while the bot works: blue to violet to pink along [text]. */
  @JvmStatic fun drawAiText(c: Canvas, text: String, x: Float, y: Float, paint: TextPaint, alpha: Float) {
    aiMatrix.setScale(Math.max(1f, paint.measureText(text)), 1f)
    aiMatrix.postTranslate(x, 0f)
    aiShader.setLocalMatrix(aiMatrix)
    paint.shader = aiShader
    paint.color = Color.BLACK
    paint.alpha = (255 * alpha.coerceIn(0f, 1f)).toInt()
    c.drawText(text, x, y, paint)
    paint.shader = null
  }
}

/** A symbol ([Symbols]) where a view wants a drawable: [sizeDp], in [role]'s colour of the theme on screen. */
class SymbolDrawable @JvmOverloads constructor(private val symbol: Int, private val sizeDp: Float, private val filled: Boolean = false,
  private val role: (Expressive.Roles) -> Int = { it.onSurface }) : android.graphics.drawable.Drawable() {
  private var opacity = 1f
  override fun draw(c: Canvas) =
    Expressive.drawSymbol(c, symbol, bounds.exactCenterX(), bounds.exactCenterY(), Expressive.dp(sizeDp), Expressive.fade(role(Expressive.roles()), opacity), filled)
  override fun getIntrinsicWidth() = Expressive.dp(sizeDp).toInt()
  override fun getIntrinsicHeight() = Expressive.dp(sizeDp).toInt()
  override fun setAlpha(alpha: Int) { opacity = alpha / 255f; invalidateSelf() }
  override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
  @Deprecated("Deprecated in Java")
  override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}
