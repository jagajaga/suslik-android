/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View
import me.jagajaga.suslik.core.Markdown
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.util.text.Text
import org.thunderdog.challegram.util.text.TextColorSets
import org.thunderdog.challegram.util.text.TextStyleProvider

/** One table as an answer draws it (AnswerBox), but as wide as its columns want to be: the "Open table" page scrolls it. */
@SuppressLint("ViewConstructor")
class SusTableView(context: Context, private val tdlib: Tdlib, markdown: String, private val atLeast: Int) : View(context) {
  private val table: TdApi.FormattedText = Markdown.parse(markdown)
  private var text: Text? = null

  /** The letters' size; the columns follow it. */
  var sizeDp = 0f
    set(value) {
      if (field == value) return
      field = value
      text?.performDestroy()
      text = Text.Builder(tdlib, table, null, atLeast, TextStyleProvider(Fonts.newRobotoStorage()).setTextSize(value).setAllowSp(true), TextColorSets.Regular.NORMAL, null)
        .suslikWide(table).textFlags(Text.FLAG_SUSLIK_READING).view(this).build()
      requestLayout()
      invalidate()
    }

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(text?.width ?: 0, text?.height ?: 0)

  override fun onDraw(c: Canvas) {
    text?.draw(c, 0, 0)
  }

  @SuppressLint("ClickableViewAccessibility")
  override fun onTouchEvent(e: MotionEvent): Boolean = text?.onTouchEvent(this, e) == true
}
