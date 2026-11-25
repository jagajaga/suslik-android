/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.view.View
import android.view.ViewGroup
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.component.chat.MessageView
import org.thunderdog.challegram.data.TGMessage
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MessagesController

/**
 * Demo only, smoke page "chipwrap" (.github/scripts/chipwrap.sh): inline chips that meet the end of a line (sus
 * DemoCards.CHIP_WRAP, sus ChipWrap). The app says only where the reply's lines are on screen, where its text's left
 * edge is and which lines each chip's text is on; whether a wrapped line starts at that edge, and how many pills are
 * drawn, is measured from the screenshot (chipwrap_check.py).
 */
// feature: chat.sources
object SusChipWrapDemo {
  private const val TITLE = "Chips at the line end"
  private const val MARK = "Weekly planning notes"
  private fun log(s: String) = android.util.Log.i("Suslik", s)

  fun title(): String = TITLE

  private fun messageViews(v: View?, out: MutableList<MessageView>) {
    if (v is MessageView) { out.add(v); return }
    if (v is ViewGroup) for (i in 0 until v.childCount) messageViews(v.getChildAt(i), out)
  }

  /**
   * "chipwrap where <end>: left <x> right <x> visible <top> <bottom> lines <shown> of <all> | <top> <bottom>;… |
   * <kind> <first line>-<last line> <starts its line 0|1> <x>;…" (screen px; lines counted from 0 over the whole reply,
   * only those wholly on screen listed, as "<index>:<top> <bottom>"). [end] "top": the reply's first line is brought near
   * the list's top; "bottom": its last line near the list's bottom.
   */
  fun where(activity: MainActivity, end: String, attempt: Int = 0) {
    val c = activity.navigation().currentStackItem as? MessagesController ?: run { log("chipwrap where $end: no chat on screen"); return }
    val rv = c.messagesView ?: return
    val views = ArrayList<MessageView>()
    messageViews(rv, views)
    var found: MessageView? = null
    var msg: TGMessage? = null
    for (v in views) {
      val m = v.message ?: continue
      if (m.isOutgoing) continue
      if (m.suslikSelectableText?.text?.contains(MARK) == true) { found = v; msg = m; break }
    }
    val rvAt = IntArray(2)
    rv.getLocationOnScreen(rvAt)
    val visTop = rvAt[1] + rv.paddingTop
    val visBottom = rvAt[1] + rv.height - rv.paddingBottom
    if (found == null || msg == null) {
      if (attempt < 8) { rv.scrollBy(0, -(visBottom - visTop) / 2); UI.post({ where(activity, end, attempt + 1) }, 500) }
      else log("chipwrap where $end: not on screen")
      return
    }
    val text = msg.suslikSelectableText!!
    val l = msg.buildSuslikSelectionLayout()
    if (l == null || l.runCount() == 0) { log("chipwrap where $end: not laid out"); return }
    val at = IntArray(2)
    found.getLocationOnScreen(at)
    // line index -> [top, bottom] in screen px
    val lines = java.util.TreeMap<Int, IntArray>()
    for (i in 0 until l.runCount()) {
      val r = l.run(i)
      val b = lines.getOrPut(r.line) { intArrayOf(Int.MAX_VALUE, Int.MIN_VALUE) }
      b[0] = minOf(b[0], at[1] + r.top.toInt())
      b[1] = maxOf(b[1], at[1] + r.bottom.toInt())
    }
    val first = lines.firstEntry()!!.value
    val last = lines.lastEntry()!!.value
    val margin = Screen.dp(24f)
    if (attempt < 8) {
      val dy = if (end == "top") first[0] - (visTop + margin) else last[1] - (visBottom - margin)
      if (Math.abs(dy) > Screen.dp(4f)) { rv.scrollBy(0, dy); UI.post({ where(activity, end, attempt + 1) }, 600); return }
    }
    val shown = lines.filter { it.value[0] >= visTop && it.value[1] <= visBottom }
    val chips = text.suslikChipsForDemo().map { s ->
      val (start, stop, kind) = s.split(" ")
      var lo = Int.MAX_VALUE; var hi = -1; var x = Float.MAX_VALUE; var firstLine = -1
      for (i in 0 until l.runCount()) {
        val r = l.run(i)
        if (r.end <= start.toInt() || r.start >= stop.toInt()) continue
        lo = minOf(lo, r.line); hi = maxOf(hi, r.line)
        if (r.start <= start.toInt()) { x = r.x; firstLine = r.line }
      }
      // whether the chip's text is the first thing on its first line
      var starts = 1
      for (i in 0 until l.runCount()) { val r = l.run(i); if (r.line == firstLine && r.x < x) starts = 0 }
      "$kind $lo-$hi $starts ${at[0] + x.toInt()}"
    }
    log("chipwrap where $end: left ${at[0] + text.suslikDrawnStartX()} right ${at[0] + found.width} visible $visTop $visBottom " +
      "lines ${shown.size} of ${lines.size} | " + shown.entries.joinToString(";") { "${it.key}:${it.value[0]} ${it.value[1]}" } +
      " | " + chips.joinToString(";"))
  }
}
