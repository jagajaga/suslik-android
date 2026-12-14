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
 * Memory ▸ Contours ▸ the suggested contours (§5.5, first run step 6): the six to ten contours the model proposes from a
 * sample of his items, each with its description and its two switches (never leaves, may be quoted) with the model's
 * reason for each. He renames, rewrites a description, deletes, adds and flips switches here, on the phone, then saves
 * the list once (POST /api/v1/contours), which needs the server. "May be quoted" starts off whatever the model
 * suggested (its reason says what it thought). While the host is still reading, the page asks again every few seconds.
 */
// feature: contours.edit
class SusContourProposalController(context: Context, tdlib: Tdlib) : SusContoursBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikContourProposal
  override fun getName(): CharSequence = proposal?.title.orEmpty()

  private var proposal: Contours.Proposal? = null
  /** His edit of the proposal (made once from the first ready answer; the server's later answers do not undo it). */
  private var draft: MutableList<Contours.Proposed>? = null
  private var added = 0
  override val words: Contours.Words get() = proposal?.words ?: Contours.Words.NONE
  private val poll = Runnable { if (!isDestroyed && isFocused) load() }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val p = proposal ?: return@buildList
    if (SusDemo.isActive) android.util.Log.i("Suslik", "contour proposal: ${p.state} draft=${draft?.size}")
    text(p.text)
    p.error?.let { text(it, true) }
    val d = draft ?: return@buildList
    for (c in d) {
      val rows = ArrayList<ListItem>()
      rows += SusMemoryRows.row(R.id.btn_suslikProposalContour, R.drawable.baseline_label_24,
        SusMemoryRows.Info(c.name, c.description.ifEmpty { null }, if (c.neverOut) SusMemoryRows.PURPLE else SusMemoryRows.GREEN, payload = c))
      w(Contours.W_NEVER_OUT)?.let { rows += toggle(R.id.btn_suslikProposalFlag, R.drawable.baseline_lock_24, it, Toggle(c.neverOut, SusMemoryRows.PURPLE, payload = c to Contours.NEVER_OUT)) }
      w(Contours.W_QUOTABLE_OK)?.let { rows += toggle(R.id.btn_suslikProposalFlag, R.drawable.baseline_format_quote_close_24, it, Toggle(c.quotableOk, SusMemoryRows.BLUE, payload = c to Contours.QUOTABLE_OK)) }
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(rows)
      // the model's reason for each switch, in the switches' order
      c.neverOutReason?.let { text(it) }
      c.quotableOkReason?.let { text(it) }
    }
    val end = listOfNotNull(
      w(Contours.W_ADD_CONTOUR)?.let { button(R.id.btn_suslikProposalAdd, R.drawable.baseline_add_24, it) },
      w(Contours.W_SAVE)?.takeIf { d.isNotEmpty() }?.let { button(R.id.btn_suslikProposalSave, R.drawable.baseline_check_24, it, SusMemoryRows.GREEN) },
    )
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(end)
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    val d = draft ?: return
    when (v.id) {
      R.id.btn_suslikProposalFlag -> (payload(item) as? Pair<*, *>)?.let { (c, flag) ->
        val x = c as? Contours.Proposed ?: return@let
        if (flag == Contours.NEVER_OUT) x.neverOut = !x.neverOut else x.quotableOk = !x.quotableOk
        rebuild()
      }
      R.id.btn_suslikProposalContour -> (payload(item) as? Contours.Proposed)?.let { c ->
        val options = listOfNotNull(
          w(Contours.W_RENAME)?.let { it to { ask(w(Contours.W_NAME) ?: it, c.name) { n -> if (n.isEmpty()) false else { c.name = n; rebuild(); true } } } },
          w(Contours.W_DESCRIPTION)?.let { it to { ask(it, c.description) { t -> c.description = t; rebuild(); true } } },
          w(Contours.W_DELETE)?.let { it to { d.remove(c); rebuild() } },
        )
        choose(options.map { it.first }) { i -> options[i].second() }
      }
      R.id.btn_suslikProposalAdd -> SusContourFormController.addTo(this) { name, description ->
        d += Contours.Proposed.added("mine" + (++added), name, description)
        rebuild()
      }
      R.id.btn_suslikProposalSave -> sendNow(Contours.save(d)) { _ ->
        if (SusDemo.isActive) android.util.Log.i("Suslik", "contour proposal saved: ${d.size}")
        navigateBack()
      }
    }
  }

  private fun show(json: String) {
    val p = runCatching { Contours.parseProposal(json) }.getOrNull() ?: return
    proposal = p
    if (draft == null && p.isReady()) draft = p.contours.toMutableList()
    retitle()
    rebuild()
    UI.removePendingRunnable(poll)
    if (p.working() && isFocused) UI.post(poll, Contours.POLL_MS)
  }

  override fun load() {
    api("GET", Contours.PROPOSALS) { o -> show(o.toString()) }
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
