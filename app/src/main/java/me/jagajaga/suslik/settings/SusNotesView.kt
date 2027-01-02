/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.settings

import android.content.Context
import android.graphics.Canvas
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import org.thunderdog.challegram.core.Lang
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.Screen

/**
 * Release notes on Settings ▸ Updates as a bulleted list under its title row (a SettingView with the icon tile and
 * "New", "Fixed" or a date): the bullets line up with the title's text and wrapped lines hang under the text, not
 * under the bullet. Telegram X's multi-line SettingView wraps "• long note" back to the bullet's edge, which reads as
 * a new item. The words are drawn as they come (any language, any script); colours follow the theme at each draw.
 */
// feature: updates
class SusNotesView(context: Context) : View(context) {
  private var items: List<String> = emptyList()
  private val itemPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.getRobotoRegular(); textSize = Screen.sp(15f).toFloat() }
  private var layouts: List<StaticLayout> = emptyList()
  private var laidOutWidth = -1

  fun setItems(list: List<String>) {
    if (list == items) return
    items = list
    contentDescription = list.joinToString(". ")
    laidOutWidth = -1
    requestLayout()
    invalidate()
  }

  /** The title row's text column (SettingView's, after an icon). */
  private fun textLeft() = Screen.dp(me.jagajaga.suslik.ui.glass.Expressive.TEXT_START)
  private fun textRight(width: Int) = width - Screen.dp(me.jagajaga.suslik.ui.glass.ExpressiveRows.PLAIN_START)
  private fun indent() = Screen.dp(14f)
  private val padTop get() = Screen.dp(2f)
  private val padBottom get() = Screen.dp(12f)
  private val itemGap get() = Screen.dp(6f)

  private fun layout(width: Int) {
    if (width == laidOutWidth) return
    laidOutWidth = width
    val textWidth = (textRight(width) - textLeft() - indent()).coerceAtLeast(Screen.dp(32f))
    layouts = items.map { text ->
      StaticLayout.Builder.obtain(text, 0, text.length, itemPaint, textWidth)
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setLineSpacing(0f, 1.12f)
        .setIncludePad(false)
        .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
        .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
        .build()
    }
  }

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val width = MeasureSpec.getSize(widthMeasureSpec)
    layout(width)
    var h = padTop + padBottom
    layouts.forEachIndexed { i, l -> h += l.height + if (i > 0) itemGap else 0 }
    setMeasuredDimension(width, h)
  }

  override fun onDraw(c: Canvas) {
    val width = measuredWidth
    layout(width)
    val rtl = Lang.rtl()
    val left = if (rtl) Screen.dp(me.jagajaga.suslik.ui.glass.ExpressiveRows.PLAIN_START).toFloat() else textLeft().toFloat()
    val right = if (rtl) (width - textLeft()).toFloat() else textRight(width).toFloat()
    itemPaint.color = Theme.getColor(ColorId.text)
    val bulletPaint = Paints.fillingPaint(Theme.getColor(ColorId.textLight))
    val r = Screen.dp(2.5f).toFloat()
    var y = padTop.toFloat()
    layouts.forEachIndexed { i, l ->
      if (i > 0) y += itemGap
      // the bullet at the middle of the first line's lower-case letters
      val cy = y + l.getLineBaseline(0) - itemPaint.textSize * 0.3f
      c.drawCircle(if (rtl) right - Screen.dp(2f) - r else left + Screen.dp(2f) + r, cy, r, bulletPaint)
      c.save()
      c.translate(if (rtl) right - indent() - l.width else left + indent(), y)
      l.draw(c)
      c.restore()
      y += l.height
    }
  }
}
