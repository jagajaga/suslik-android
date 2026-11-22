/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.view.View
import android.view.ViewGroup
import me.jagajaga.suslik.core.ThinkingSteps
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.component.chat.MessageView
import org.thunderdog.challegram.data.TGMessage
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MessagesController
import org.thunderdog.challegram.unsorted.Settings

/**
 * Demo only, smoke page "selection" (.github/scripts/selection.sh): text selection in the owner's long reply of
 * 2026-11-22 (sus DemoCards.SELECTION). The emulator script long-presses words for real; what it is told here is only
 * which line a word is on and the line's text, so that it can find the word's glyphs in the screenshot itself. Whether
 * the highlight and handles sit on them is measured from the pixels, not from this app's own arithmetic.
 */
object SusSelectionDemo {
  private const val TITLE = "Тим или Лена"
  private fun log(s: String) = android.util.Log.i("Suslik", s)

  /** The chat, its reply with a "Thought for 20 s" line above it. */
  fun open(activity: MainActivity, chatId: Long) {
    val run = ThinkingSteps.demo(chatId, "demo-selection", System.currentTimeMillis() - 120_000, 20_000, 4, false)
    run.thoughtMs = 20_000
    ThinkingSteps.update(run)
    activity.suslikOpenChat(chatId, 0)
  }

  fun title(): String = TITLE

  /** The chat text size as a pinch sets it (MessagesRecyclerView.pinchFont). */
  fun font(activity: MainActivity, size: Float): Boolean {
    val c = activity.navigation().currentStackItem as? MessagesController ?: return false
    if (Settings.instance().setChatFontSize(size)) {
      c.manager.onUpdateTextSize()
      c.manager.rebuildLayouts()
    }
    log("selection font ${Settings.instance().chatFontSize}")
    return true
  }

  private fun messageViews(v: View?, out: MutableList<MessageView>) {
    if (v is MessageView) { out.add(v); return }
    if (v is ViewGroup) for (i in 0 until v.childCount) messageViews(v.getChildAt(i), out)
  }

  /**
   * Where [word] is: "selection where <word>: line <top> <bottom> word <k> of <n> view <left> <right> text <x> shift <px>
   * visible <top> <bottom> | <line text>" (screen px; k counts the line's whitespace-separated tokens from 0; x = the
   * line's left edge, shift = how far right it moves while the message is selected). The list first scrolls the line to about 40%
   * of the visible list, with room under it for the handles and above it for the toolbar.
   */
  fun where(activity: MainActivity, word: String, attempt: Int = 0) {
    val c = activity.navigation().currentStackItem as? MessagesController ?: run { log("selection where $word: no chat on screen"); return }
    val rv = c.messagesView ?: return
    val views = ArrayList<MessageView>()
    messageViews(rv, views)
    var found: MessageView? = null
    var msg: TGMessage? = null
    for (v in views) {
      val m = v.message ?: continue
      if (m.isOutgoing) continue
      if (m.suslikSelectableText?.text?.contains(word) == true) { found = v; msg = m; break }
    }
    val rvAt = IntArray(2)
    rv.getLocationOnScreen(rvAt)
    val visTop = rvAt[1] + rv.paddingTop
    val visBottom = rvAt[1] + rv.height - rv.paddingBottom
    if (found == null || msg == null) {
      // the reply is above the screen: bring older messages down
      if (attempt < 6) { rv.scrollBy(0, -(visBottom - visTop) / 2); UI.post({ where(activity, word, attempt + 1) }, 500) }
      else log("selection where $word: not on screen")
      return
    }
    val text = msg.suslikSelectableText!!.text
    val off = text.indexOf(word)
    val l = msg.buildSuslikSelectionLayout()
    var ri = -1
    if (l != null) for (i in 0 until l.runCount()) { val q = l.run(i); if (q.start <= off && off < q.end) { ri = i; break } }
    if (l == null || ri < 0) { log("selection where $word: not laid out"); return }
    val r = l.run(ri)
    val at = IntArray(2)
    found.getLocationOnScreen(at)
    val top = at[1] + r.top.toInt()
    val bottom = at[1] + r.bottom.toInt()
    val want = visTop + (visBottom - visTop) * 2 / 5
    if (attempt < 6 && (top < visTop + (visBottom - visTop) / 5 || bottom > visBottom - (visBottom - visTop) * 2 / 5)) {
      rv.scrollBy(0, top - want)
      UI.post({ where(activity, word, attempt + 1) }, 500)
      return
    }
    var lineStart = Int.MAX_VALUE
    var lineEnd = 0
    var lineX = Float.MAX_VALUE
    for (i in 0 until l.runCount()) { val q = l.run(i); if (q.line == r.line) { lineStart = minOf(lineStart, q.start); lineEnd = maxOf(lineEnd, q.end); lineX = minOf(lineX, q.x) } }
    // the selection mode's room for the check circle: the text's left edge moves this far right while a message is selected
    val shift = msg.getSelectableContentOffset(1f)
    val line = text.substring(lineStart, lineEnd)
    val tokens = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val before = text.substring(lineStart, off).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.size
    log("selection where $word: line $top $bottom word $before of ${tokens.size} view ${at[0]} ${at[0] + found.width} text ${at[0] + lineX.toInt()} shift $shift visible $visTop $visBottom | $line")
  }

  /** After a selection settles (selection mode closed): what is selected and whether a message is still selected. */
  @JvmStatic
  fun report(msg: TGMessage?, selected: String) {
    if (!me.jagajaga.suslik.settings.SusDemo.isActive) return
    UI.post({
      val c = msg?.messagesController()
      log("selection shown: selectMode ${c?.inSelectMode() == true} selected ${c?.selectedMessageCount ?: 0} text " + selected.replace("\n", "\\n"))
    }, 1200)
  }

  @JvmStatic
  fun dismissed(msg: TGMessage?) {
    if (!me.jagajaga.suslik.settings.SusDemo.isActive) return
    UI.post({
      val c = msg?.messagesController()
      log("selection dismissed: selectMode ${c?.inSelectMode() == true} selected ${c?.selectedMessageCount ?: 0}")
    }, 800)
  }
}
