/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.view.View
import android.view.ViewGroup
import me.jagajaga.suslik.core.FakeBackend
import me.jagajaga.suslik.core.Markdown
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.component.chat.MessageView
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MessagesController

/**
 * Demo only, smoke page "drawings" (.github/scripts/drawings.sh): the chats with drawn answers (core/DemoDrawings), one
 * being written, where the drawings on screen are (they are no views, so a tap needs to be told), and how long reading
 * and laying out takes on this device.
 */
// feature: chat.markdown
object SusDrawingDemo {
  private fun log(s: String) = android.util.Log.i("Suslik", s)

  /** [what] is the link's part after "demo-drawing-"; [open] shows the chat of a title. */
  fun run(activity: MainActivity, what: String, open: (String) -> Boolean): Boolean {
    when {
      what == "where" -> where(activity)
      what == "bench" -> Thread({ bench() }, "SusBench").start()
      what.startsWith("live-") -> {
        val (_, name, percent) = what.split("-")
        if (!open(FakeBackend.demoDrawingChat("live"))) return false
        UI.post({ FakeBackend.demoDrawingLive(name, percent.toInt()) }, 1500)
      }
      else -> return open(FakeBackend.demoDrawingChat(what))
    }
    return true
  }

  private fun messageViews(v: View?, out: MutableList<MessageView>) {
    if (v is MessageView) { out.add(v); return }
    if (v is ViewGroup) for (i in 0 until v.childCount) messageViews(v.getChildAt(i), out)
  }

  /** "drawing at <x> <y> <width> <height>: <title>" in screen px, for each drawing of the messages on screen. */
  private fun where(activity: MainActivity) {
    val views = ArrayList<MessageView>()
    messageViews((activity.navigation().currentStackItem as? MessagesController)?.messagesView, views)
    for (v in views) {
      val at = IntArray(2)
      v.getLocationOnScreen(at)
      for (d in v.message?.suslikSelectableText?.suslikDrawingsForDemo() ?: continue) log("drawing at ${at[0] + d[0]} ${at[1] + d[1]} ${d[2]} ${d[3]}")
    }
    log("drawing where done")
  }

  /** Reading and laying out every demo answer, each time as if it was never seen. */
  private fun bench() {
    for (name in listOf("borscht", "chord", "kant", "moon", "phen", "sort")) {
      val text = FakeBackend.demoDrawingText(name)
      val ms = (1..40).map { n ->
        val unseen = text.replace("```view\n", "```view\n" + " ".repeat(n))
        val started = System.nanoTime()
        Markdown.parse(unseen) // lays its drawings out as well (DrawingBlock.chatIs)
        (System.nanoTime() - started) / 1e6
      }
      val sorted = ms.sorted()
      log("drawing bench $name: %d drawings, first %.1f ms, median %.1f ms, 90%% %.1f ms, longest %.1f ms".format(java.util.Locale.ROOT, text.split("```view").size - 1, ms[0], sorted[20], sorted[36], sorted[39]))
    }
    log("drawing bench done")
  }
}
