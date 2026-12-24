/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.memory

import me.jagajaga.suslik.core.MemoryHome
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.util.text.TextColorSets
import org.thunderdog.challegram.util.text.TextWrapper

/**
 * The one row the Memory page, its Details and its review screens are made of: Telegram X's multi-line info row with
 * the page's square icon tile, a title over its lines (wrapped, never cut), and a bar when there is one. Every row on
 * these screens is this row or a plain setting row; none draws its own (owner: "one-off styling" is a defect).
 */
// feature: memory.page
object SusMemoryRows {
  /**
   * What the row shows; [bar] 0..1 or -1, [negative] draws the title in red (a stalled import), [end] is a quiet word at
   * the title's end, [cut] the most lines [lines] may take (0: all): only for a row whose tap opens the whole of it.
   */
  class Info(val title: String, val lines: String?, val tile: Int, val bar: Float = -1f, val negative: Boolean = false, val payload: Any? = null,
    val end: String? = null, val cut: Int = 0)

  val GREEN = 0xFF4CAF50.toInt()
  val BLUE = 0xFF3390EC.toInt()
  val AMBER = 0xFFF5A33A.toInt()
  val RED = 0xFFE5484D.toInt()
  val GREY = 0xFF8E99A4.toInt()
  val PURPLE = 0xFF8B6CE0.toInt()

  fun row(id: Int, icon: Int, info: Info): ListItem = ListItem(ListItem.TYPE_INFO_MULTILINE, id, icon, "", false).setData(info)

  /** A plain row: an icon and its title (Ask, Details' way in, a review card's button). */
  fun action(id: Int, icon: Int, title: String, data: Any? = null): ListItem =
    ListItem(ListItem.TYPE_SETTING, id, icon, title, false).apply { if (data != null) setData(data) }

  /** Binds an [Info] row; false for any other row. */
  fun bind(item: ListItem, view: SettingView): Boolean {
    val d = item.data as? Info ?: return false
    view.setSuslikIconTile(d.tile)
    view.setSuslikEnd(d.end)
    view.setSuslikNameLines(d.cut)
    view.setText(TextWrapper(d.title, Paints.robotoStyleProvider(16f), TextColorSets.Regular.NORMAL))
    view.setTextColorId(if (d.negative) ColorId.textNegative else ColorId.text)
    view.setAllowMultiLineName(true)
    // its last word never alone on the last line (the notes' rule: "…counts / once")
    view.setName(d.lines?.let { me.jagajaga.suslik.core.MemorySources.note(it) } ?: "")
    view.setSuslikProgress(d.bar)
    // drawn on a canvas: its words for TalkBack and the emulator checks' UI dump
    view.contentDescription = listOfNotNull(d.title, d.end, d.lines).joinToString(". ")
    view.requestLayout()
    return true
  }

  fun toneTile(t: MemoryHome.Tone): Int = when (t) {
    MemoryHome.Tone.OK -> GREEN
    MemoryHome.Tone.WORKING -> BLUE
    MemoryHome.Tone.PAUSED -> AMBER
    MemoryHome.Tone.PROBLEM -> RED
    MemoryHome.Tone.OFF -> GREY
  }

  fun toneIcon(t: MemoryHome.Tone): Int = when (t) {
    MemoryHome.Tone.OK -> R.drawable.baseline_cloud_done_24
    MemoryHome.Tone.WORKING -> R.drawable.baseline_cloud_download_24
    MemoryHome.Tone.PAUSED -> R.drawable.baseline_cloud_pause_24
    MemoryHome.Tone.PROBLEM -> R.drawable.baseline_sync_problem_24
    MemoryHome.Tone.OFF -> R.drawable.baseline_cloud_download_24
  }

  fun needIcon(kind: String): Int = when (kind) {
    "duplicate" -> R.drawable.baseline_group_24
    "junk_person" -> R.drawable.baseline_block_24
    "bad_date" -> R.drawable.baseline_schedule_24
    else -> R.drawable.baseline_warning_24
  }

  fun actionIcon(kind: String): Int = when (kind) {
    "fix_date" -> R.drawable.baseline_edit_24
    "remove" -> R.drawable.baseline_delete_24
    "fine" -> R.drawable.baseline_check_24
    "merge" -> R.drawable.baseline_group_24
    "different" -> R.drawable.baseline_swap_horiz_24
    "not_person" -> R.drawable.baseline_block_24
    "rename" -> R.drawable.baseline_edit_24
    "open" -> R.drawable.baseline_person_24
    "ask" -> R.drawable.baseline_chat_bubble_24
    else -> R.drawable.baseline_info_24
  }
}
