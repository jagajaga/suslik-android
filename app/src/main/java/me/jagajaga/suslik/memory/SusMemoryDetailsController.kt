/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.memory

import android.content.Context
import android.view.View
import me.jagajaga.suslik.core.GraphText
import me.jagajaga.suslik.core.Graphs
import me.jagajaga.suslik.core.MemoryHome
import me.jagajaga.suslik.core.MemoryImport
import me.jagajaga.suslik.core.MemoryImportText
import me.jagajaga.suslik.core.MemoryPage
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.settings.addNote
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * Memory ▸ Details: what the main page leaves out, in plain words. How memory is filled (the import's status row, bar
 * and live rows, and what it runs on), the AI limit (what pays, the cap he can change, what is spent), then the few
 * numbers worth knowing, each with one line saying what it means (core [MemoryHome.details]). The counters nobody can
 * act on are gone, not moved here.
 */
// feature: memory.page
class SusMemoryDetailsController(context: Context, tdlib: Tdlib, private var m: MemoryImport?, private val health: Graphs.Health?) :
  SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikMemoryDetails
  override fun getName(): CharSequence = MemoryHome.detailsTitle()

  private val capEditor by lazy { SusMemoryCap(this, { load() }, sync) }
  private val live = Runnable { load(); schedule() }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val m = m
    if (m != null && m.isShown) {
      addHeader(MemoryHome.howTitle())
      addCard(listOf(SusMemoryImport.statusRow(m)) + (if (MemoryImportText.hasLive(m)) SusMemoryImport.liveRows(m) else emptyList()))
      addNote(MemoryImportText.explain(m))
      if (MemoryPage.hasSpending(m)) {
        addHeader(MemoryHome.aiTitle())
        addCard(SusMemoryImport.spendingRows(m))
      }
    }
    for (g in MemoryHome.details(health)) {
      addHeader(g.title)
      addCard(g.counts.map { c -> SusMemoryRows.row(R.id.btn_suslikMemoryDetailCount, icon(c.key), SusMemoryRows.Info(c.title, c.about, SusMemoryRows.GREY)) })
    }
    // the server's warnings that say what to do (the source list's own is the page's)
    health?.warnings?.filter { it.source != "catalog" }?.forEach { addNote(GraphText.warning(it, health, me.jagajaga.suslik.core.When.today()), if (it.level == "warn") ColorId.textNegative else 0) }
  }

  private fun icon(key: String): Int = when (key) {
    "episodes" -> R.drawable.baseline_forum_24
    "entities" -> R.drawable.baseline_label_24
    "facts" -> R.drawable.baseline_psychology_24
    "active", "people" -> R.drawable.baseline_person_24
    "merged" -> R.drawable.baseline_group_24
    "ended", "pastPlans" -> R.drawable.baseline_history_24
    else -> R.drawable.baseline_bar_chart_24
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setSuslikIconTile(0)
    if (SusMemoryRows.bind(item, view)) return
    SusMemoryImport.bind(item, view)
  }

  override fun onClick(v: View) {
    if (v.id == R.id.btn_suslikMemoryCap) capEditor.edit()
  }

  override fun onReady() {
    getRecyclerView().itemAnimator = null
    if (m?.ai != null) capEditor.load()
  }

  /** The import asked again (its live rows move while he watches). */
  private fun load() {
    if (isDestroyed) return
    SusMemoryImport.load(tdlib) { a ->
      if (isDestroyed) return@load
      (a as? SusMemoryImport.Answer.Loaded)?.let { m = it.m; rebuild() }
    }
  }

  private fun schedule() {
    UI.removePendingRunnable(live)
    if (!isDestroyed && isFocused) UI.post(live, SusMemoryImport.LIVE_MS)
  }

  override fun onFocus() {
    super.onFocus()
    schedule()
  }

  override fun onBlur() {
    super.onBlur()
    UI.removePendingRunnable(live)
  }

  override fun destroy() {
    super.destroy()
    UI.removePendingRunnable(live)
  }
}
