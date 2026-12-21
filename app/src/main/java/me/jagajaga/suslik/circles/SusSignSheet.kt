/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import me.jagajaga.suslik.core.circles.Signing
import me.jagajaga.suslik.memory.SusMemoryRows
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.SettingsWrapBuilder
import org.thunderdog.challegram.navigation.ViewController

/**
 * What a signature covers, read before the fingerprint (docs/CIRCLES.md §8.2, "the app signs only what it shows"): every
 * line of core [Signing], one under the other, in Telegram X's own sheet with the Memory page's rows; its button goes on
 * to the prompt, Cancel or a tap beside it signs nothing. A few short lines stand in the prompt itself ([fits]).
 */
// feature: asks.decide, circles.edit
internal object SusSignSheet {
  private const val PROMPT_LINES = 4
  private const val PROMPT_CHARS = 180

  /** Whether the system's prompt shows all of [a]: it cuts a longer text, or makes it scroll unseen. */
  fun fits(a: Signing.Approved): Boolean = a.text().let { it.length <= PROMPT_CHARS && it.count { c -> c == '\n' } < PROMPT_LINES }

  /** Cancel in his language, on this sheet and on the demo's stand-in for the prompt: Telegram X's own word is English only. */
  fun cancel(c: android.content.Context): String? = SusCirclesStore.word(c, "cancel") ?: SusCirclesStore.words.said("cancel")

  /** [a]'s lines under [title]; [go] on its button once the sheet is closed, [cancelled] on any other way out. */
  fun show(c: ViewController<*>, title: String, a: Signing.Approved, cancelled: () -> Unit, go: () -> Unit) {
    var ok = false
    val rows = a.lines.map { SusMemoryRows.row(R.id.btn_suslikSignLine, 0, SusMemoryRows.Info(it.title, it.detail.ifEmpty { null }, 0)) }
    val b = SettingsWrapBuilder(R.id.btn_suslikSignLine).addHeaderItem(title).setRawItems(rows).setDisableToggles(true).setSaveStr(title)
      .setSettingProcessor { item, view, _ -> SusMemoryRows.bind(item, view) }
      .setIntDelegate { _, _ -> ok = true }
      .setDismissListener { if (ok) go() else cancelled() }
    cancel(c.context())?.let { b.setCancelStr(it) }
    val shown = c.showSettings(b) ?: return cancelled()
    shown.recyclerView?.let { showMore(it) }
  }

  /**
   * Where a long sheet's list stops at first, above Save and Cancel (reviews of #79 and #81): never through a word, and
   * never at a row's edge, where nothing says there is more below. It stops between a row's title and its line below,
   * the title whole, the line hidden: the nearest such place at or below where it stands, so it only ever opens further
   * on. A row with no line below stops just under its title. A list that fits stays as it is.
   *
   * It looks again whenever the list's height changes (a page without the stack's bottom inset gets it later), from
   * the rows where they are then, until the person drags the list himself.
   */
  private fun showMore(list: androidx.recyclerview.widget.RecyclerView) {
    var height = -1
    val layout = android.view.View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
      if (list.childCount > 0 && list.height != height) { height = list.height; list.post { nudge(list) } }
    }
    list.addOnLayoutChangeListener(layout)
    list.addOnScrollListener(object : androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
      override fun onScrollStateChanged(rv: androidx.recyclerview.widget.RecyclerView, state: Int) {
        if (state != androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_DRAGGING) return
        list.removeOnLayoutChangeListener(layout)
        list.removeOnScrollListener(this)
      }
    })
  }

  private fun nudge(list: androidx.recyclerview.widget.RecyclerView) {
    val edge = list.height - list.paddingBottom
    var moved = 0 // how far it went looking: a stop at y now stood at y + moved
    repeat(LOOKS) {
      val kids = (0 until list.childCount).map { list.getChildAt(it) }
      val last = kids.maxByOrNull { it.bottom } ?: return
      val more = last.bottom > edge || list.getChildAdapterPosition(last) < (list.adapter?.itemCount ?: 0) - 1
      if (!more) return // all of it in sight: nothing cut
      val stop = kids.mapNotNull { stopIn(it) }.filter { it >= edge - moved }.minOrNull()
      if (stop != null) {
        if (stop != edge) list.scrollBy(0, stop - edge)
        return
      }
      // the next row is not laid out yet: go a little further and look again
      val before = last.top
      list.scrollBy(0, org.thunderdog.challegram.tool.Screen.dp(24f))
      val went = before - last.top
      if (went <= 0) return
      moved += went
    }
  }

  /** Where in [row] (list pixels) the list may stop: between its title and its line below, or just under a lone title. */
  private fun stopIn(row: android.view.View): Int? {
    val gap = (row as? org.thunderdog.challegram.component.base.SettingView)?.suslikTextGap() ?: return null
    if (gap[0] < 0) return null
    return row.top + if (gap[1] > gap[0]) (gap[0] + gap[1]) / 2 else minOf(gap[0] + org.thunderdog.challegram.tool.Screen.dp(4f), row.height)
  }

  /** How many times it looks further for a row not laid out yet, 24 dp each. */
  private const val LOOKS = 12
}
