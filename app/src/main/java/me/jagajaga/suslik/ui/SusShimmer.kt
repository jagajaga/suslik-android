/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Shader
import android.text.TextPaint
import me.jagajaga.suslik.ui.glass.Expressive
import me.jagajaga.suslik.ui.glass.ExpressiveChat
import org.thunderdog.challegram.tool.Screen
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The "thinking" shimmer: a soft highlight sweeping across a line of text (ChatGPT's, in the theme's own two text
 * colours). The sweep is a bitmap made once per colour pair, with ±1-level triangular noise in every pixel, so the
 * gradient between two close colours never shows bands; it is drawn unfiltered (nearest pixel) to keep that noise.
 */
class SusShimmer {
  private var base = 0
  private var high = 0
  private var shader: BitmapShader? = null
  private val matrix = Matrix()

  private fun shaderFor(baseColor: Int, highColor: Int): BitmapShader {
    shader?.let { if (base == baseColor && high == highColor) return it }
    base = baseColor
    high = highColor
    val s = BitmapShader(sweep(baseColor, highColor), Shader.TileMode.CLAMP, Shader.TileMode.REPEAT)
    shader = s
    return s
  }

  /** Draws [text] at ([x], baseline [y]) in [baseColor] with the highlight in [highColor] passing over it (One UI: its own colours). */
  fun draw(c: Canvas, text: String, x: Float, y: Float, paint: TextPaint, baseColor: Int, highColor: Int, alpha: Float, now: Long) {
    if (Expressive.oneUi()) { ExpressiveChat.drawAiText(c, text, x, y, paint, alpha); return }
    val textW = paint.measureText(text)
    val band = max(Screen.dp(72f).toFloat(), textW * 0.45f)
    val t = (now % PERIOD_MS).toFloat() / SWEEP_MS
    val phase = if (t >= 1f) 1f else easeInOut(t)
    val left = x - band + phase * (textW + band * 2)
    matrix.setScale(band / WIDTH, 1f)
    matrix.postTranslate(left, 0f)
    val s = shaderFor(baseColor or 0xff000000.toInt(), highColor or 0xff000000.toInt())
    s.setLocalMatrix(matrix)
    paint.shader = s
    paint.isFilterBitmap = false
    paint.color = 0xff000000.toInt()
    paint.alpha = (255 * alpha.coerceIn(0f, 1f)).roundToInt()
    c.drawText(text, x, y, paint)
    paint.shader = null
  }

  companion object {
    const val WIDTH = 256
    private const val HEIGHT = 64
    const val SWEEP_MS = 1500f
    const val PERIOD_MS = 2000L

    private fun easeInOut(t: Float) = (0.5 - 0.5 * cos(PI * t)).toFloat()

    /**
     * The sweep: [base] at both ends, [high] in the middle (a raised-cosine bump), every pixel dithered with
     * triangular noise of ±1 level per channel (deterministic, so the same colours give the same bitmap).
     */
    fun sweep(base: Int, high: Int, seed: Long = 0x5eed): Bitmap {
      val px = IntArray(WIDTH * HEIGHT)
      val rnd = java.util.Random(seed)
      for (yy in 0 until HEIGHT) for (xx in 0 until WIDTH) {
        val u = xx / (WIDTH - 1f)
        val w = (0.5 - 0.5 * cos(2 * PI * u)).toFloat()
        fun ch(shift: Int): Int {
          val a = (base shr shift) and 0xff
          val b = (high shr shift) and 0xff
          val v = a + (b - a) * w + (rnd.nextFloat() - rnd.nextFloat())
          return v.roundToInt().coerceIn(0, 255)
        }
        px[yy * WIDTH + xx] = (0xff shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
      }
      return Bitmap.createBitmap(px, WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
    }
  }
}
