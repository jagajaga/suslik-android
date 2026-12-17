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
import me.jagajaga.suslik.core.When
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addCard
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * Memory ▸ Things people may know about me (statements, §5.6): short sentences in his own words, about himself only,
 * each with the contours it belongs to and when he last changed it. Add one (the sentence, then its contours), and a
 * tap on one offers edit, its contours and delete. Every change is queued (drawn at once, sent with its
 * Idempotency-Key now or when the server can be reached); the server refuses a sentence that names someone else
 * (400 `names_someone`), and its own sentence says so. In phase 1 statements have no receivers and release nothing;
 * with circles, "Who may be told" signs a statement.mark with the circles he ticks.
 */
// feature: statements.edit
class SusStatementsController(context: Context, tdlib: Tdlib) : SusContoursBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikStatements
  override fun getName(): CharSequence = answer?.title?.takeIf { it.isNotEmpty() } ?: SusContoursStore.keptPage(context())?.link("statements")?.title.orEmpty()

  private var raw: String? = null
  private var answer: Contours.Statements? = null
  override val words: Contours.Words get() = answer?.words ?: Contours.Words.NONE

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val s = answer ?: return@buildList
    if (SusDemo.isActive) android.util.Log.i("Suslik", "statements: ${s.statements.size} waiting=${s.statements.count { it.waiting }}")
    text(s.text)
    val rows = ArrayList<ListItem>()
    for (x in s.statements) {
      val lines = listOfNotNull(x.line.ifEmpty { null }, x.updated.takeIf { it > 0 }?.let { When.day(it) }).joinToString(" · ")
      rows += SusMemoryRows.row(R.id.btn_suslikStatement, R.drawable.baseline_chat_bubble_24,
        SusMemoryRows.Info(x.text, lines.ifEmpty { null }, if (x.waiting) SusMemoryRows.GREY else SusMemoryRows.BLUE, payload = x))
    }
    if (rows.isEmpty()) text(s.empty)
    if (s.contours.isNotEmpty()) w(Contours.W_ADD_STATEMENT)?.let { rows += button(R.id.btn_suslikStatementAdd, R.drawable.baseline_add_24, it) }
    addCard(rows)
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    val s = answer ?: return
    when (v.id) {
      R.id.btn_suslikStatementAdd -> ask(w(Contours.W_ADD_STATEMENT) ?: return, "") { text ->
        if (text.isEmpty()) return@ask false
        pickContours(w(Contours.W_CONTOURS) ?: text, s.contours, emptyList()) { ids -> if (ids.isNotEmpty()) send(Contours.addStatement(text, ids)) }
        true
      }
      R.id.btn_suslikStatement -> (payload(item) as? Contours.Statement)?.takeIf { !it.id.startsWith("waiting:") }?.let { x ->
        val options = listOfNotNull(
          w(Contours.W_EDIT)?.let { it to { edit(x) } },
          w(Contours.W_CONTOURS)?.let { it to { pickContours(it, s.contours, x.contours) { ids -> if (ids.isNotEmpty()) send(Contours.editStatement(x.id, null, ids)) } } },
          whoMayKnowLabel()?.let { it to { whoMayKnow(x) } },
          w(Contours.W_DELETE)?.let { it to { send(Contours.deleteStatement(x.id)) } },
        )
        choose(options.map { it.first }) { i -> options[i].second() }
      }
    }
  }

  /** statement.mark: its text as a salted content row, its contours, and the circles he ticks. */
  private fun whoMayKnow(x: Contours.Statement) {
    val row = me.jagajaga.suslik.core.circles.CircleLog.newContent(x.text)
    whoMayKnow("statement:" + x.id, x.text, { l, circles -> me.jagajaga.suslik.core.circles.Circles.statementMark(l, x.id, row.key, x.contours, circles, emptyList()) },
      mapOf("content" to mapOf(row.key to row.value)))
  }

  private fun edit(x: Contours.Statement) {
    ask(w(Contours.W_EDIT) ?: return, x.text) { text ->
      if (text.isEmpty()) return@ask false
      if (text != x.text) send(Contours.editStatement(x.id, text, null))
      true
    }
  }

  /** A sentence that names someone else: the server's own words (its `error`), and the list as the server has it. */
  override fun refused(r: Contours.Request, e: GatewayError, body: String) {
    if (isDestroyed) return
    if (SusDemo.isActive) android.util.Log.i("Suslik", "statement refused: ${e.code.ifEmpty { e.status.toString() }}")
    UI.showToast(PlainReason.of(e.status, e.message), Toast.LENGTH_LONG)
    load()
  }

  override fun onQueued() {
    raw?.let { show(it) } ?: rebuild()
  }

  private fun show(json: String) {
    raw = json
    answer = runCatching { queue.apply(Contours.parseStatements(json)) }.getOrNull()
    retitle()
    rebuild()
  }

  override fun load() {
    api("GET", Contours.STATEMENTS) { o -> show(o.toString()) }
  }
}
