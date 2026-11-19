/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.graphs

import android.graphics.Canvas
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.Screen

/**
 * Active days per month as bars at the right of a chat row's subtitle (Graphs → Pulse, drawn by BetterChatView's
 * setSuslikBars): the last two months in the accent, older ones lighter, an empty month a thin tick so the year's
 * length stays visible. Each row is scaled to its own busiest month: the shape (rising, fading) is what it shows.
 */
// feature: graphs
object SusSparkline {
  private const val BAR = 4f
  private const val GAP = 2f
  const val HEIGHT = 16f

  @JvmStatic
  fun width(count: Int): Int = if (count <= 0) 0 else Screen.dp(count * BAR + (count - 1) * GAP)

  @JvmStatic
  fun draw(c: Canvas, values: IntArray, right: Float, bottom: Float) {
    if (values.isEmpty()) return
    val max = values.maxOrNull()!!.coerceAtLeast(1)
    val h = Screen.dp(HEIGHT).toFloat()
    val accent = Theme.getColor(ColorId.iconActive)
    val light = Theme.getColor(ColorId.textLight)
    var x = right - width(values.size)
    for ((i, v) in values.withIndex()) {
      val recent = i >= values.size - 2
      val top = if (v <= 0) bottom - Screen.dp(1.5f) else bottom - maxOf(Screen.dp(2f).toFloat(), h * v / max)
      val paint = Paints.fillingPaint(if (v <= 0) light else accent)
      paint.alpha = if (v <= 0) 120 else if (recent) 255 else 140
      c.drawRect(x, top, x + Screen.dp(BAR), bottom, paint)
      paint.alpha = 255
      x += Screen.dp(BAR + GAP)
    }
  }
}
