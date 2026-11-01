/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Drawables
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.Screen

/**
 * A row of action chips (design 11: "Person page", "Last meeting"): an accent icon and a label on Telegram X's
 * active filling, in theme colours. Taps call [onChip] with the chip's index.
 */
class SusChipsView(context: Context) : View(context) {
  data class Chip(val icon: Int, val label: String)

  var chips: List<Chip> = emptyList()
    set(value) {
      field = value
      icons = value.map { Drawables.get(resources, it.icon) }
      requestLayout()
      invalidate()
    }
  var onChip: ((Int) -> Unit)? = null

  private var icons: List<Drawable?> = emptyList()
  private var pressed = -1
  private val bounds = ArrayList<android.graphics.RectF>()

  init {
    layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, Screen.dp(CHIP_HEIGHT + 14f))
  }

  private fun textPaint() = Paints.getRegularTextPaint(15f, Theme.getColor(ColorId.text))

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), if (chips.isEmpty()) 0 else Screen.dp(CHIP_HEIGHT + 14f))
  }

  private fun layoutChips() {
    bounds.clear()
    var x = Screen.dp(16f).toFloat()
    val top = Screen.dp(4f).toFloat()
    val maxRight = measuredWidth - Screen.dp(16f).toFloat()
    for (c in chips) {
      val w = Screen.dp(12f + 18f + 8f + 14f) + textPaint().measureText(c.label)
      val right = (x + w).coerceAtMost(maxRight)
      bounds.add(android.graphics.RectF(x, top, right, top + Screen.dp(CHIP_HEIGHT)))
      x = right + Screen.dp(8f)
    }
  }

  override fun onDraw(c: Canvas) {
    layoutChips()
    val radius = Screen.dp(CHIP_HEIGHT / 2f).toFloat()
    val fill = Theme.getColor(ColorId.fillingActive)
    val iconPaint = Paints.getPorterDuffPaint(Theme.getColor(ColorId.iconActive))
    chips.forEachIndexed { i, chip ->
      val r = bounds.getOrNull(i) ?: return@forEachIndexed
      if (r.width() <= 0) return@forEachIndexed
      c.drawRoundRect(r, radius, radius, Paints.fillingPaint(fill))
      if (i == pressed) c.drawRoundRect(r, radius, radius, Paints.fillingPaint(fill))
      icons.getOrNull(i)?.let { d ->
        val size = Screen.dp(18f)
        c.save()
        c.translate(r.left + Screen.dp(12f), r.centerY() - size / 2f)
        c.scale(size.toFloat() / d.minimumWidth, size.toFloat() / d.minimumHeight)
        Drawables.draw(c, d, 0f, 0f, iconPaint)
        c.restore()
      }
      val paint = textPaint()
      val textLeft = r.left + Screen.dp(12f + 18f + 8f)
      val label = TextUtils.ellipsize(chip.label, paint, r.right - Screen.dp(14f) - textLeft, TextUtils.TruncateAt.END).toString()
      val fm = paint.fontMetrics
      c.drawText(label, textLeft, r.centerY() - (fm.ascent + fm.descent) / 2f, paint)
    }
  }

  @SuppressLint("ClickableViewAccessibility")
  override fun onTouchEvent(e: MotionEvent): Boolean {
    val hit = bounds.indexOfFirst { it.contains(e.x, e.y) }
    when (e.action) {
      MotionEvent.ACTION_DOWN -> {
        pressed = hit
        invalidate()
        return hit >= 0
      }
      MotionEvent.ACTION_UP -> {
        val was = pressed
        pressed = -1
        invalidate()
        if (was >= 0 && was == hit) {
          performClick()
          onChip?.invoke(was)
        }
      }
      MotionEvent.ACTION_CANCEL -> {
        pressed = -1
        invalidate()
      }
    }
    return true
  }

  override fun performClick(): Boolean = super.performClick()

  companion object {
    const val CHIP_HEIGHT = 34f
  }
}
