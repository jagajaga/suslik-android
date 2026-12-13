/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.memory

import android.content.Context
import android.view.View
import me.jagajaga.suslik.core.Contours
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addCard
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.ui.ListItem

/**
 * Memory ▸ Contours ▸ Where things come from (source floors, §5.4): each source with its items, whether its floor is
 * confirmed, and, until it is, the suggested floor and why. A floor is part of every label of every item from that
 * source; nothing a source of other people's text holds is sorted until he confirms its floor. A tap opens the
 * contours to tick (the suggestion ticked until he confirms), and its Save confirms it (PUT /api/v1/contours/floors;
 * nothing ticked confirms "no floor"): queued, drawn at once.
 */
// feature: contours.floors
class SusContourFloorsController(context: Context, tdlib: Tdlib) : SusContoursBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikContourFloors
  override fun getName(): CharSequence = floors?.title?.takeIf { it.isNotEmpty() } ?: SusContoursStore.keptPage(context())?.link("floors")?.title.orEmpty()

  private var raw: String? = null
  private var floors: Contours.Floors? = null
  override val words: Contours.Words get() = floors?.words ?: Contours.Words.NONE

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val f = floors ?: return@buildList
    if (SusDemo.isActive) android.util.Log.i("Suslik", "contour floors: " + f.sources.joinToString(",") { it.id + (if (it.confirmed) "=" + it.floor.joinToString("+") else "?") })
    text(f.text)
    addCard(f.sources.map { s ->
      // its line, the contours it has (or would have), and why that is suggested while it is not confirmed
      val names = f.names(s.picked())
      val lines = listOfNotNull(s.line.ifEmpty { null }, names.ifEmpty { null }, s.reason?.takeIf { !s.confirmed }).joinToString("\n")
      SusMemoryRows.row(R.id.btn_suslikContourFloor, if (s.others) R.drawable.baseline_forum_24 else R.drawable.baseline_layers_24,
        SusMemoryRows.Info(s.label, lines.ifEmpty { null }, if (s.confirmed) SusMemoryRows.GREEN else SusMemoryRows.AMBER, payload = s))
    })
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    val f = floors ?: return
    if (v.id == R.id.btn_suslikContourFloor) (payload(item) as? Contours.FloorSource)?.let { s ->
      pickContours(s.label, f.contours, s.picked()) { ids -> send(Contours.floor(s.id, ids)) }
    }
  }

  override fun onQueued() {
    raw?.let { show(it) } ?: rebuild()
  }

  private fun show(json: String) {
    raw = json
    floors = runCatching { queue.apply(Contours.parseFloors(json)) }.getOrNull()
    retitle()
    rebuild()
  }

  override fun load() {
    api("GET", Contours.FLOORS) { o -> show(o.toString()) }
  }
}
