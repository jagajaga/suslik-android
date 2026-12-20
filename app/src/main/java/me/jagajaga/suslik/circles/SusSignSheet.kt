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
    shown.recyclerView?.let { markScroll(it) }
  }

  /**
   * A list longer than the sheet keeps a thin bar at its edge, which does not fade: at some heights (720 px wide, a
   * long policy) its rows end exactly at Save and Cancel, and nothing else would say there is more below. A list that
   * fits draws none.
   */
  private fun markScroll(list: androidx.recyclerview.widget.RecyclerView) {
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return
    list.isVerticalScrollBarEnabled = true
    list.isScrollbarFadingEnabled = false
    list.scrollBarSize = org.thunderdog.challegram.tool.Screen.dp(3f)
    val r = org.thunderdog.challegram.tool.Screen.dp(1.5f).toFloat()
    list.verticalScrollbarThumbDrawable = android.graphics.drawable.ShapeDrawable(android.graphics.drawable.shapes.RoundRectShape(FloatArray(8) { r }, null, null)).apply {
      paint.color = org.thunderdog.challegram.theme.Theme.getColor(org.thunderdog.challegram.theme.ColorId.iconLight)
    }
  }
}
