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
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * Memory ▸ Contours (circles phase 1, §5.6, §15.1): the owner's own sensitivity labels. The answer's `state` drives the
 * first run: `start` (the estimate of sorting everything, and "Suggest my contours"), `proposing` (asked again every
 * few seconds while shown), `proposal` (open the suggestions), `floors` (confirm where things come from), `labelling`
 * (the progress bar). Then his contours in his order (name, description, counts, badges), "Not sorted yet", the links to
 * his statements, the source floors and Find items to quote, Add a contour, and what sorting has cost. Every word is
 * the answer's. Opened from the Memory page's Contours row (shown only when the server has circles), or
 * suslik://memory/contours.
 */
// feature: contours.review, contours.edit
class SusContoursController(context: Context, tdlib: Tdlib, private var openPart: String? = null) : SusContoursBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikContours
  override fun getName(): CharSequence = page?.title?.takeIf { it.isNotEmpty() } ?: SusContoursStore.keptPage(context())?.title.orEmpty()

  private var page: Contours.Page? = null
  override val words: Contours.Words get() = page?.words ?: Contours.Words.NONE
  private val poll = Runnable { if (!isDestroyed && isFocused) load() }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val p = page ?: return@buildList
    if (SusDemo.isActive) android.util.Log.i("Suslik", "contours page: state=${p.state} contours=${p.contours.size} waiting=${queue.size()}")
    text(p.text)
    p.banner?.let { text(it.text, it.warning) }
    // the first run's step: what it is and its one button
    val step = ArrayList<ListItem>()
    when (p.state) {
      Contours.State.START -> p.estimate?.let { e ->
        step += SusMemoryRows.row(R.id.btn_suslikContoursStep, R.drawable.baseline_bar_chart_24, SusMemoryRows.Info(e.text, null, SusMemoryRows.BLUE))
      }
      Contours.State.LABELLING -> p.progress?.let { pr ->
        step += SusMemoryRows.row(R.id.btn_suslikContoursStep, R.drawable.baseline_sync_24, SusMemoryRows.Info(pr.text, null, SusMemoryRows.BLUE, pr.fraction()))
      }
      else -> {}
    }
    p.action?.let { a -> step += button(R.id.btn_suslikContoursAction, actionIcon(a.id), a.label, SusMemoryRows.BLUE, a) }
    addCard(step)
    // his contours, then what none holds yet
    val list = ArrayList<ListItem>()
    for (c in p.contours) {
      list += SusMemoryRows.row(R.id.btn_suslikContoursContour, R.drawable.baseline_label_24,
        SusMemoryRows.Info(c.name, c.lines(), if (c.flag(Contours.NEVER_OUT)?.on == true) SusMemoryRows.PURPLE else SusMemoryRows.GREEN, payload = c))
    }
    p.unsorted?.takeIf { p.contours.isNotEmpty() }?.let { u ->
      list += SusMemoryRows.row(R.id.btn_suslikContoursUnsorted, R.drawable.baseline_help_outline_24, SusMemoryRows.Info(u.name, u.line, SusMemoryRows.GREY))
    }
    if (p.contours.isNotEmpty()) w(Contours.W_ADD_CONTOUR)?.let { list += button(R.id.btn_suslikContoursAdd, R.drawable.baseline_add_24, it) }
    if (list.isNotEmpty()) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(list)
    }
    if (p.links.isNotEmpty()) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(p.links.map { l -> SusMemoryRows.row(R.id.btn_suslikContoursLink, linkIcon(l.id), SusMemoryRows.Info(l.title, l.line.ifEmpty { null }, linkTile(l.id), payload = l)) })
    }
    text(p.cost)
  }

  private fun actionIcon(id: String) = when (id) {
    "propose" -> R.drawable.baseline_playlist_add_24
    "floors" -> R.drawable.baseline_layers_24
    else -> R.drawable.baseline_check_24
  }

  private fun linkIcon(id: String) = when (id) {
    "statements" -> R.drawable.baseline_chat_bubble_24
    "floors" -> R.drawable.baseline_layers_24
    "quote" -> R.drawable.baseline_format_quote_close_24
    else -> R.drawable.baseline_info_24
  }

  private fun linkTile(id: String) = when (id) {
    "statements" -> SusMemoryRows.BLUE
    "floors" -> SusMemoryRows.AMBER
    else -> SusMemoryRows.PURPLE
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    val p = page ?: return
    when (v.id) {
      R.id.btn_suslikContoursAction -> (payload(item) as? Contours.Action)?.let { act(it) }
      R.id.btn_suslikContoursContour -> (payload(item) as? Contours.Contour)?.let { navigateTo(SusContourController(context(), tdlib, it.id)) }
      R.id.btn_suslikContoursUnsorted -> navigateTo(SusContourReviewController(context(), tdlib, Contours.UNSORTED, false))
      R.id.btn_suslikContoursAdd -> SusContourFormController.add(this)
      R.id.btn_suslikContoursLink -> (payload(item) as? Contours.Link)?.let { l ->
        when (l.id) {
          "statements" -> navigateTo(SusStatementsController(context(), tdlib))
          "floors" -> navigateTo(SusContourFloorsController(context(), tdlib))
          // Find items to quote searches one contour: the one that allows quoting, or he picks among them
          "quote" -> {
            val q = p.contours.filter { it.quotable() }
            when {
              q.size == 1 -> navigateTo(SusContourReviewController(context(), tdlib, q[0].id, true))
              q.isNotEmpty() -> pickContour(l.title, q.map { it.id to it.name }) { id -> navigateTo(SusContourReviewController(context(), tdlib, id, true)) }
              else -> UI.showToast(l.line.ifEmpty { l.title }, android.widget.Toast.LENGTH_SHORT)
            }
          }
        }
      }
    }
  }

  private fun act(a: Contours.Action) {
    when (a.id) {
      "propose" -> sendNow(Contours.propose()) { json -> show(json) }
      "proposal" -> navigateTo(SusContourProposalController(context(), tdlib))
      "floors" -> navigateTo(SusContourFloorsController(context(), tdlib))
    }
  }

  /** A page the server answered with (a change's answer, or the GET). */
  fun show(json: String) {
    val p = runCatching { queue.apply(Contours.parsePage(json)) }.getOrNull() ?: return
    page = p
    retitle()
    rebuild()
    schedulePoll()
  }

  override fun onQueued() {
    page = queue.apply(page)
    rebuild()
  }

  override fun load() {
    if (page == null) SusContoursStore.keptPage(context())?.let { page = it; retitle(); rebuild() }
    api("GET", Contours.PATH) { o -> show(o.toString()) }
  }

  private fun schedulePoll() {
    UI.removePendingRunnable(poll)
    if (page?.polls() == true && isFocused) UI.post(poll, Contours.POLL_MS)
  }

  override fun onFocus() {
    super.onFocus()
    schedulePoll()
    // a link that names a screen over the page (suslik://memory/contours/…), once the page is shown
    openPart?.let { p -> openPart = null; UI.post { if (!isDestroyed) openPart(p) } }
  }

  /** "proposal", "floors", "statements", "unsorted/review", "<id>", "<id>/review" or "<id>/quote". */
  private fun openPart(rest: String) {
    navigateTo(when {
      rest == "proposal" -> SusContourProposalController(context(), tdlib)
      rest == "floors" -> SusContourFloorsController(context(), tdlib)
      rest == "statements" -> SusStatementsController(context(), tdlib)
      rest.endsWith("/review") -> SusContourReviewController(context(), tdlib, rest.substringBefore('/'), false)
      rest.endsWith("/quote") -> SusContourReviewController(context(), tdlib, rest.substringBefore('/'), true)
      else -> SusContourController(context(), tdlib, rest)
    })
  }

  override fun onBlur() {
    super.onBlur()
    UI.removePendingRunnable(poll)
  }

  override fun destroy() {
    super.destroy()
    UI.removePendingRunnable(poll)
  }
}
