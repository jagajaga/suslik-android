/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.memory

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.Contours
import me.jagajaga.suslik.core.GatewayError
import me.jagajaga.suslik.core.PlainReason
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addCard
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * Memory ▸ Contours ▸ one contour (§5.5, §5.6): its name, description, counts and badges; its two switches (never
 * leaves, may be quoted) with what each means; the items to check, and Find items to quote when it allows quoting;
 * then rename, the description, merge into another, split in two and delete. A rename and the switches are queued
 * and drawn at once; a description, merge, split and delete first show the server's preview (how many items are
 * checked again, how long, what it costs, what becomes stricter) and ask with its button, and need the server (offline:
 * `words.needsServer`). Each change carries the `version` it saw; a stale one gets the contour as it is now (409),
 * shown again with the server's sentence. Read from the page's answer (GET /api/v1/contours), so it opens at once.
 */
// feature: contours.edit, contours.review
class SusContourController(context: Context, tdlib: Tdlib, private val contourId: String) : SusContoursBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikContour
  override fun getName(): CharSequence = contour?.name.orEmpty()

  private var page: Contours.Page? = null
  private val contour: Contours.Contour? get() = page?.contour(contourId)
  override val words: Contours.Words get() = page?.words ?: Contours.Words.NONE

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val p = page ?: return@buildList
    val c = contour ?: return@buildList
    if (SusDemo.isActive) android.util.Log.i("Suslik", "contour page ${c.id}: v${c.version} flags=" + c.flags.joinToString(",") { it.id + "=" + it.on })
    addCard(listOf(SusMemoryRows.row(R.id.btn_suslikContourHeader, R.drawable.baseline_label_24,
      SusMemoryRows.Info(c.name, c.lines(), if (c.flag(Contours.NEVER_OUT)?.on == true) SusMemoryRows.PURPLE else SusMemoryRows.GREEN))))
    // who labelled its items: a source's floor, the model, him (the share of each, a whole percent)
    val shares = listOfNotNull(
      w(Contours.W_BY_FLOOR)?.let { valued(R.id.btn_suslikContourShare, R.drawable.baseline_layers_24, it, Value(Contours.percent(c.byFloor), SusMemoryRows.AMBER)) },
      w(Contours.W_BY_MODEL)?.let { valued(R.id.btn_suslikContourShare, R.drawable.baseline_psychology_24, it, Value(Contours.percent(c.byModel), SusMemoryRows.PURPLE)) },
      w(Contours.W_BY_OWNER)?.let { valued(R.id.btn_suslikContourShare, R.drawable.baseline_person_24, it, Value(Contours.percent(c.byOwner), SusMemoryRows.BLUE)) },
    )
    if (shares.isNotEmpty() && c.hasShares) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(shares)
    }
    // the switches, each with what it means
    if (c.flags.isNotEmpty()) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(c.flags.map { f ->
        toggle(R.id.btn_suslikContourFlag, if (f.id == Contours.NEVER_OUT) R.drawable.baseline_lock_24 else R.drawable.baseline_format_quote_close_24,
          f.label, Toggle(f.on, if (f.id == Contours.NEVER_OUT) SusMemoryRows.PURPLE else SusMemoryRows.BLUE, payload = f))
      })
      c.flags.forEach { f -> text(f.help) }
    }
    // what to check, and the facts to quote
    val look = ArrayList<ListItem>()
    w(Contours.W_REVIEW)?.let { look += SusMemoryRows.row(R.id.btn_suslikContourReview, R.drawable.baseline_done_all_24, SusMemoryRows.Info(it, c.line.ifEmpty { null }, SusMemoryRows.AMBER)) }
    if (c.quotable()) p.link("quote")?.let { l -> look += SusMemoryRows.row(R.id.btn_suslikContourQuote, R.drawable.baseline_format_quote_close_24, SusMemoryRows.Info(l.title, l.line.ifEmpty { null }, SusMemoryRows.PURPLE)) }
    if (look.isNotEmpty()) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(look)
    }
    // the changes
    val edits = ArrayList<ListItem>()
    w(Contours.W_RENAME)?.let { edits += button(R.id.btn_suslikContourRename, R.drawable.baseline_edit_24, it) }
    w(Contours.W_DESCRIPTION)?.let { edits += button(R.id.btn_suslikContourDescribe, R.drawable.baseline_description_24, it) }
    if (p.others(c.id).isNotEmpty()) w(Contours.W_MERGE)?.let { edits += button(R.id.btn_suslikContourMerge, R.drawable.baseline_group_24, it) }
    w(Contours.W_SPLIT)?.let { edits += button(R.id.btn_suslikContourSplit, R.drawable.baseline_content_cut_24, it) }
    w(Contours.W_DELETE)?.let { edits += button(R.id.btn_suslikContourDelete, R.drawable.baseline_delete_24, it, SusMemoryRows.RED).setTextColorId(org.thunderdog.challegram.theme.ColorId.textNegative) }
    if (edits.isNotEmpty()) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(edits)
    }
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    val p = page ?: return
    val c = contour ?: return
    when (v.id) {
      R.id.btn_suslikContourFlag -> (payload(item) as? Contours.Flag)?.let { f -> send(Contours.flag(c, f.id, !f.on)) }
      R.id.btn_suslikContourReview -> navigateTo(SusContourReviewController(context(), tdlib, c.id, false))
      R.id.btn_suslikContourQuote -> navigateTo(SusContourReviewController(context(), tdlib, c.id, true))
      R.id.btn_suslikContourRename -> ask(w(Contours.W_NAME) ?: return, c.name) { name ->
        if (name.isEmpty()) return@ask false
        if (name != c.name) send(Contours.rename(c, name))
        true
      }
      R.id.btn_suslikContourDescribe -> ask(w(Contours.W_DESCRIPTION) ?: return, c.description) { d ->
        if (d == c.description) return@ask true
        withPreview(Contours.preview(Contours.DESCRIBE, c.id, null), false) { change(Contours.describe(c, d)) }
        true
      }
      R.id.btn_suslikContourMerge -> pickContour(w(Contours.W_MERGE), p.others(c.id).map { it.id to it.name }) { into ->
        val target = p.contour(into) ?: return@pickContour
        withPreview(Contours.preview(Contours.MERGE_OP, c.id, into), false) { change(Contours.merge(c, target), gone = true) }
      }
      R.id.btn_suslikContourSplit -> SusContourFormController.split(this, c)
      R.id.btn_suslikContourDelete -> withPreview(Contours.preview(Contours.DELETE_OP, c.id, null), true) { change(Contours.delete(c), gone = true) }
    }
  }

  /** What needs the server: sent now; its answer is the page (kept), or this contour as it is now (409). */
  private fun change(r: Contours.Request, gone: Boolean = false) {
    sendNow(r) { json ->
      show(json)
      if (gone || contour == null) navigateBack()
    }
  }

  /** A stale version: the contour as it is now, shown again with the server's sentence. */
  override fun refused(r: Contours.Request, e: GatewayError, body: String) {
    if (isDestroyed) return
    val fresh = if (e.status == 409) Contours.conflict(body) else null
    if (fresh != null) {
      me.jagajaga.suslik.cache.SusCache.read(Contours.PATH)?.text?.let { kept ->
        runCatching { Contours.withContour(kept, fresh) }.getOrNull()?.let { me.jagajaga.suslik.cache.SusCache.write(Contours.PATH, it); show(it) }
      }
      if (SusDemo.isActive) android.util.Log.i("Suslik", "contour ${fresh.id}: stale, now v${fresh.version}")
      UI.showToast(PlainReason.of(e.status, e.message), Toast.LENGTH_LONG)
      return
    }
    super.refused(r, e, body)
  }

  /** The page the server answered with (or the kept one), with what waits drawn over it. */
  fun show(json: String) {
    val p = runCatching { queue.apply(Contours.parsePage(json)) }.getOrNull() ?: return
    page = p
    // merged away, split or deleted (here or on another device): back to the list
    if (p.contour(contourId) == null && isFocused) {
      navigateBack()
      return
    }
    retitle()
    rebuild()
  }

  override fun onQueued() {
    page = queue.apply(page)
    rebuild()
  }

  override fun load() {
    if (page == null) SusContoursStore.keptPage(context())?.let { page = it; retitle(); rebuild() }
    api("GET", Contours.PATH) { o -> show(o.toString()) }
  }
}
