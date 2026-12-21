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
   * A list longer than the sheet never stops at a row's edge: at some heights (720 px wide, a long policy) its rows ended
   * exactly at Save and Cancel, and nothing said there was more below (review of #79). A row cut inside its top padding
   * says no more: only a divider and an empty strip show. So when less than [SHOWS] of the next row is in sight, the
   * sheet opens further on, until [SHOWS] of it is: its title and the top of its detail, cut. A list that fits, or one
   * already cut through a row's text, stays as it is.
   *
   * The sheet's height settles only after its first layout (the bottom inset comes later), so this looks again each
   * time the list's height changes, from the rows where they are then, until the person scrolls it himself.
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
    if (list.childCount == 0 || !list.canScrollVertically(1)) return
    val bottom = list.height - list.paddingBottom
    val children = (0 until list.childCount).map { list.getChildAt(it) }
    val next = children.filter { it.bottom > bottom }.minByOrNull { it.top }
    val inSight = if (next != null) bottom - next.top else bottom - children.maxOf { it.bottom }
    val shows = org.thunderdog.challegram.tool.Screen.dp(SHOWS)
    if (inSight < shows - org.thunderdog.challegram.tool.Screen.dp(6f)) list.scrollBy(0, shows - inSight)
  }

  /** How much of the next row a long sheet shows at first, in dp: its top padding, its title and a cut line of detail. */
  private const val SHOWS = 46f
}
