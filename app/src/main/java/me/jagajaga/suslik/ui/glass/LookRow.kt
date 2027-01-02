/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.content.Context
import android.graphics.Canvas
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen

/** The row "Design": Material or One UI, one tap ([SusLook.set]). Settings → Interface and the More page show the same one. */
// feature: look.glass
class LookRow(context: Context, private val onPicked: () -> Unit = {}) : LinearLayout(context) {
  private val title = text("Design", Expressive.TITLE_SP)
  private val choices = listOf(choice("Material", false), choice("One UI", true))
  private var shown: Any? = null

  init {
    gravity = Gravity.CENTER_VERTICAL
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(Expressive.ROW_HEIGHT))
    setPadding(Screen.dp(ExpressiveRows.PLAIN_START), 0, Screen.dp(7f), 0)
    setWillNotDraw(false)
    addView(title, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
    choices.forEach { addView(it, LayoutParams(LayoutParams.WRAP_CONTENT, Screen.dp(HEIGHT))) }
  }

  private fun text(s: String, sp: Float) = TextView(context).apply {
    text = s
    typeface = Fonts.getRobotoMedium()
    setTextSize(TypedValue.COMPLEX_UNIT_DIP, sp)
    isSingleLine = true
  }

  private fun choice(s: String, oneUi: Boolean) = text(s, 14f).apply {
    gravity = Gravity.CENTER
    setPadding(Screen.dp(15f), 0, Screen.dp(15f), 0)
    setOnClickListener {
      SusLook.set(oneUi)
      onPicked()
      this@LookRow.invalidate()
    }
  }

  override fun onDraw(c: Canvas) {
    val x = Expressive.roles()
    val flat = DeepGlass.on() // one of Telegram X's own themes is neither of the two
    val one = SusLook.isOneUi()
    if (!flat) c.drawColor(Theme.fillingColor())
    if (shown != x to flat) {
      shown = x to flat
      title.setTextColor(x.onSurface)
      choices.forEachIndexed { i, v ->
        v.setTextColor(if (flat && (i == 1) == one) x.onPrimary else x.onSurfaceVariant)
        v.isSelected = flat && (i == 1) == one
      }
    }
    val a = choices.first(); val b = choices.last()
    pill(c, minOf(a.left, b.left), a.top, maxOf(a.right, b.right), a.bottom, x.surfaceContainerHighest)
    val on = if (one) b else a
    if (flat) pill(c, on.left, on.top, on.right, on.bottom, x.primary)
  }

  private fun pill(c: Canvas, l: Int, t: Int, r: Int, b: Int, color: Int) = ExpressiveRows.drawPill(c, l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat(), color)

  private companion object { const val HEIGHT = 34f }
}
