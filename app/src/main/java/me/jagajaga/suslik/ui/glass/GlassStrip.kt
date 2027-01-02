/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.graphics.Canvas
import android.graphics.Paint
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Screen

/**
 * The flat capsule strip under a page's tabs: a recording's player and a naming in progress. It stands as far from the
 * sides as the page's cards, without a shadow, and has a round-ended line of how far it is inside its lower edge.
 */
class GlassStrip {
  companion object {
    const val INSET_Y_DP = 5f
    private const val LINE_DP = 2.5f
    /** From the capsule's end to the line's: clear of the rounded corner. */
    private const val LINE_START_DP = 24f

    /** From the strip's edge to the capsule. */
    @JvmStatic val INSET_X: Float get() = Expressive.MARGIN
    /** From the strip's edge to the line. */
    @JvmStatic val LINE_INSET: Float get() = INSET_X + LINE_START_DP
  }

  private val capsule = GlassDrawable(GlassDrawable.SHAPE_CAPSULE, Glass.STYLE_DENSE, ColorId.filling)
  private val line = Paint(Paint.ANTI_ALIAS_FLAG).also { it.style = Paint.Style.STROKE; it.strokeCap = Paint.Cap.ROUND }

  /** [tall]: with several lines of text, round corners instead of half-circle ends. */
  fun draw(c: Canvas, width: Int, height: Int, tall: Boolean = false) {
    capsule.shape = if (tall) GlassDrawable.SHAPE_ROUND else GlassDrawable.SHAPE_CAPSULE
    capsule.radiusDp = 22f
    val x = Screen.dp(INSET_X); val y = Screen.dp(INSET_Y_DP)
    capsule.inset.set(x, y, x, y)
    capsule.setBounds(0, 0, width, height)
    capsule.draw(c)
  }

  /** How far it is, 0 to 1; [rtl]: from the right. */
  fun drawLine(c: Canvas, width: Int, height: Int, fraction: Float, rtl: Boolean = false) {
    val s = Screen.dp(LINE_DP).toFloat()
    val l = Screen.dp(LINE_INSET) + s / 2f; val r = width - l
    val y = height - Screen.dp(INSET_Y_DP + 3f) - s / 2f
    val color = Theme.getColor(ColorId.seekDone)
    line.strokeWidth = s
    line.color = Expressive.fade(color, .28f)
    c.drawLine(l, y, r, y, line)
    val f = fraction.coerceIn(0f, 1f)
    if (f <= 0f) return
    line.color = color
    if (rtl) c.drawLine(r - (r - l) * f, y, r, y, line) else c.drawLine(l, y, l + (r - l) * f, y, line)
  }
}
