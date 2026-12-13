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
import me.jagajaga.suslik.graphs.SusDataHealth
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.addNote
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.ui.ListItem

/**
 * One kind of data problem to answer, opened from a "Needs you" row of the Memory page: "same person?" questions,
 * contacts that may not be people, facts with dates that look wrong ([MemoryHome.REVIEW_KINDS]). A sentence saying what
 * this is, then one card per problem: what it is and why in plain words, and its answers as buttons (Fix date, Remove,
 * Keep as is; Same person, Different people; Not a person, Rename). A tap on the card offers the rest (open, ask
 * Suslik). An answer takes the card away at once and is sent through Data health's fix queue (kept on the phone and
 * sent again when offline), its outcome said in a line at the top.
 */
// feature: memory.page, memory.review
class SusMemoryReviewController(context: Context, tdlib: Tdlib, private val kind: String) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikMemoryReview
  override fun getName(): CharSequence = MemoryHome.reviewTitle(kind)

  private val health: SusDataHealth by lazy { SusDataHealth(this, ::rebuild, sync) }

  /** A button on a card: its problem and its answer. */
  private class Answer(val issue: Graphs.Issue, val action: Graphs.Action)

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    MemoryHome.reviewIntro(kind)?.let { addNote(it) }
    health.waitingNote(this)
    val issues = health.issues
    if (issues == null) {
      val failed = health.issuesFailure
      addNote(failed ?: "Loading…", if (failed != null) ColorId.textNegative else 0)
      return@buildList
    }
    val group = Graphs.group(issues, health.acted()).firstOrNull { it.kind == kind }
    val items = group?.items?.filter { MemoryHome.primary(it).isNotEmpty() || MemoryHome.more(it).isNotEmpty() }.orEmpty()
    if (items.isEmpty()) {
      addCard(listOf(SusMemoryRows.row(R.id.btn_suslikMemoryNothing, R.drawable.baseline_check_circle_24,
        SusMemoryRows.Info(MemoryHome.reviewDone(kind), null, SusMemoryRows.GREEN))))
      return@buildList
    }
    val style = me.jagajaga.suslik.core.When.local()
    val today = me.jagajaga.suslik.core.When.today()
    for (i in items) {
      val pending = health.pendingLine(i.id)
      val card = SusMemoryRows.row(R.id.btn_suslikMemoryReviewCard, SusMemoryRows.needIcon(kind),
        SusMemoryRows.Info(MemoryHome.cardTitle(i), pending ?: MemoryHome.cardDetail(i, today, style), SusMemoryRows.AMBER, payload = i))
      val buttons = if (pending != null) emptyList() else MemoryHome.primary(i).map { a ->
        SusMemoryRows.action(R.id.btn_suslikMemoryReviewAction, SusMemoryRows.actionIcon(a.kind), GraphText.action(i, a), Answer(i, a))
      }
      addCard(listOf(card) + buttons)
    }
    if (group != null && group.count > items.size) addNote("Showing " + GraphText.num(items.size.toLong()) + " of " + GraphText.num(group.count.toLong()) + ". Answer these and the next ones come.")
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setSuslikIconTile(0)
    if (SusMemoryRows.bind(item, view)) return
    if (item.id == R.id.btn_suslikMemoryReviewAction) {
      // what takes something away is red, as its confirmation is
      val kind = (item.data as? Answer)?.action?.kind
      view.setSuslikIconTile(if (kind == "remove" || kind == "not_person") SusMemoryRows.RED else SusMemoryRows.BLUE)
      view.contentDescription = item.string
    }
  }

  override fun onClick(v: View) {
    val data = (v.tag as? ListItem)?.data
    when (v.id) {
      R.id.btn_suslikMemoryReviewAction -> (data as? Answer)?.let {
        if (SusDemo.isActive) android.util.Log.i("Suslik", "memory review ${it.action.kind} ${it.issue.id}")
        health.run(it.issue, it.action)
      }
      // the card: the rest of its answers (open, ask Suslik) in the problem's sheet
      R.id.btn_suslikMemoryReviewCard -> ((data as? SusMemoryRows.Info)?.payload as? Graphs.Issue)?.let { health.issueSheet(it) }
    }
  }

  override fun onReady() {
    getRecyclerView().itemAnimator = null
    health.load()
  }

  override fun onFocus() {
    super.onFocus()
    health.load(force = true)
  }
}
