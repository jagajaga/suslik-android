/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.memory

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.Contours
import me.jagajaga.suslik.core.When
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.ui.SusChipsView
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * A contour's review queue (or "Not sorted yet"'s), §5.6: the items Suslik was unsure about and a few it was sure of,
 * each with its text, where it is from and when, its notes ("Names someone else"), its contours with the model's
 * confidence and why it is here; answered with Right, Move to… or Also…, and, for a fact the server says may be quoted,
 * May be quoted / Not quoted. With [search] it is "Find items to quote" (§5.6): a search over the contour's facts (two
 * characters at least), the same rows, the quote switch only.
 *
 * An answer is queued with its Idempotency-Key (the hash of the text as it was shown goes with it) and the item leaves
 * the list at once; a mark shows at once. The server's answer may say an item changed since (`stale`: the queue is
 * asked again) or refuse a mark (`refused`: its own sentence why).
 */
// feature: contours.review, contours.quote
class SusContourReviewController(context: Context, tdlib: Tdlib, private val contourId: String, private val search: Boolean) : SusContoursBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikContourReview
  override fun getName(): CharSequence = answer?.title?.takeIf { it.isNotEmpty() } ?: SusContoursStore.keptPage(context())?.let { p ->
    if (search) p.link("quote")?.title else p.contour(contourId)?.name ?: p.unsorted?.name
  }.orEmpty()

  private var raw: String? = null
  private var answer: Contours.Queue? = null
  private var query = ""
  override val words: Contours.Words get() = answer?.words ?: Contours.Words.NONE
  override val syncName: String get() = if (search) "contour-quote" else "contour-review"

  private fun path(): String? = if (search) Contours.searchPath(contourId, query) else Contours.reviewPath(contourId)

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    if (search) {
      val hint = w(Contours.W_SEARCH)
      if (hint != null || query.isNotEmpty()) {
        addCard(listOf(SusMemoryRows.row(R.id.btn_suslikContourSearch, R.drawable.baseline_search_24,
          SusMemoryRows.Info(query.ifEmpty { hint.orEmpty() }, if (query.isNotEmpty()) hint else null, SusMemoryRows.BLUE))))
      }
    }
    val q = answer ?: return@buildList
    if (SusDemo.isActive) android.util.Log.i("Suslik", "contour review ${q.contourId} search=$search items=${q.items.size}")
    text(q.text)
    if (q.items.isEmpty()) {
      if (!search || query.isNotEmpty()) addCard(listOf(SusMemoryRows.row(R.id.btn_suslikContourItem, R.drawable.baseline_check_circle_24,
        SusMemoryRows.Info(q.empty, null, SusMemoryRows.GREEN))))
      return@buildList
    }
    for (i in q.items) {
      val card = SusMemoryRows.row(R.id.btn_suslikContourItem, if (i.fact()) R.drawable.baseline_label_24 else R.drawable.baseline_chat_bubble_24,
        SusMemoryRows.Info(i.text, lines(i), tile(i), payload = i))
      // its answers and its mark on one row of chips under it (the Mac's and iPhone's compact row)
      val chips = ArrayList<Pair<SusChipsView.Chip, () -> Unit>>()
      if (!search) {
        w(Contours.W_RIGHT)?.let { chips += SusChipsView.Chip(R.drawable.baseline_check_24, it) to { answer(i, Contours.RIGHT, null) } }
        w(Contours.W_MOVE_TO)?.let { chips += SusChipsView.Chip(R.drawable.baseline_swap_horiz_24, it) to { pick(i, Contours.MOVE) } }
        w(Contours.W_ALSO)?.let { chips += SusChipsView.Chip(R.drawable.baseline_playlist_add_24, it) to { pick(i, Contours.ALSO) } }
      }
      var on = emptySet<Int>()
      if (i.quotable()) {
        val marked = i.quote?.on == true
        w(Contours.W_QUOTE)?.let { label ->
          if (marked) on = setOf(chips.size)
          chips += SusChipsView.Chip(R.drawable.baseline_format_quote_close_24, label) to { answer(i, if (marked) Contours.UNQUOTE else Contours.QUOTE, null) }
        }
        // quote.mark: who may be told a fact he marked (circles), bound to sha256 of its text
        if (marked) whoMayKnowLabel()?.let { label ->
          chips += SusChipsView.Chip(R.drawable.baseline_group_24, label) to {
            whoMayKnow("quote:" + i.ref, i.text, { l, circles -> me.jagajaga.suslik.core.circles.Circles.quoteMark(l, i.ref, i.text, i.contours.map { it.id }, circles, emptyList()) }, null)
          }
        }
      }
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOfNotNull(card, chips.takeIf { it.isNotEmpty() }?.let { chipsRow(R.id.btn_suslikContourAnswer, Chips(it, on)) }))
    }
  }

  /** Where it is from and when, its contours with the model's confidence, its notes, why it is here, why it can't be quoted. */
  private fun lines(i: Contours.Item): String = listOfNotNull(
    listOfNotNull(i.source.ifEmpty { null }, i.at.takeIf { it > 0 }?.let { When.day(it) }).joinToString(" · ").ifEmpty { null },
    i.contoursLine().ifEmpty { null },
    i.notes.joinToString(" · ").ifEmpty { null },
    i.whyText.takeIf { !search }?.ifEmpty { null },
    // why it can't be quoted, only where quoting is asked about (a contour that allows it, or Find items to quote)
    i.quote?.takeIf { !it.can && (search || answer?.contourQuotable == true) }?.why,
  ).joinToString("\n")

  private fun tile(i: Contours.Item): Int = when {
    i.notes.isNotEmpty() -> SusMemoryRows.AMBER
    i.contours.isEmpty() -> SusMemoryRows.GREY
    else -> SusMemoryRows.GREEN
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikContourSearch -> ask(w(Contours.W_SEARCH) ?: return, query) { typed ->
        if (Contours.searchPath(contourId, typed) == null) return@ask false
        query = typed
        answer = null
        raw = null
        rebuild()
        load()
        true
      }
    }
  }

  /** Move to… (any other contour) or Also… (one the item does not have yet): the contour picked, then the answer. */
  private fun pick(i: Contours.Item, what: String) {
    val page = SusContoursStore.keptPage(context())
    val others = page?.contours?.filter { c -> if (what == Contours.MOVE) c.id != contourId else i.contours.none { it.id == c.id } }
      ?.map { it.id to it.name }.orEmpty()
    pickContour(w(if (what == Contours.MOVE) Contours.W_MOVE_TO else Contours.W_ALSO), others) { id -> answer(i, what, id) }
  }

  private fun answer(i: Contours.Item, what: String, contour: String?) {
    if (SusDemo.isActive) android.util.Log.i("Suslik", "contour answer $what ${i.ref}" + (contour?.let { " → $it" } ?: ""))
    send(Contours.label(i, what, contour))
  }

  override fun onQueued() {
    raw?.let { show(it) } ?: rebuild()
  }

  /** The labels' answer: an item changed since it was shown (ask again), a mark refused (the server's sentence why). */
  override fun answered(r: Contours.Request, json: String) {
    if (isDestroyed) return
    if (r.path == Contours.LABELS) {
      val res = runCatching { Contours.parseLabels(json) }.getOrNull()
      if (res != null) {
        if (SusDemo.isActive) android.util.Log.i("Suslik", "contour labels: done=${res.done} stale=${res.stale.size} refused=${res.refused.size}")
        res.refused.values.firstOrNull { it.isNotBlank() }?.let { UI.showToast(it, Toast.LENGTH_LONG) }
      }
    }
    load()
  }

  private fun show(json: String) {
    raw = json
    answer = runCatching { queue.apply(Contours.parseQueue(json)) }.getOrNull()
    retitle()
    rebuild()
  }

  override fun load() {
    val p = path()
    if (p == null) {
      rebuild()
      return
    }
    api("GET", p) { o -> show(o.toString()) }
  }
}
