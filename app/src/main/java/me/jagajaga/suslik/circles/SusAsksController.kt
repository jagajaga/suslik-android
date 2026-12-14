/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.When
import me.jagajaga.suslik.core.circles.AskCard
import me.jagajaga.suslik.core.circles.Canonical
import me.jagajaga.suslik.core.circles.Circles
import me.jagajaga.suslik.core.circles.Dcbor
import me.jagajaga.suslik.core.circles.Digest
import me.jagajaga.suslik.core.circles.DigestGroups
import me.jagajaga.suslik.core.circles.Proto
import me.jagajaga.suslik.memory.SusMemoryRows
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.ui.SusChipsView
import me.jagajaga.suslik.ui.SusSection
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/** The cards on screen, verified, shared with the batch sheet and the editor. */
internal object SusAsksCards {
  var cards: List<AskCard> = emptyList()
  var words: JSONObject? = null
}

/** Ready codes that hold a whole card, not a part: the card says why in a reason row (PROTOCOL.md 8.4). */
private val HELD_WHOLE = setOf("suspended", "no_approval")

/**
 * Asks (docs/CIRCLES.md §8.1, §8.3–§8.5, §15.1), a section next to Inbox; push kind `asks` and suslik://asks open it.
 * On top, the digest: "Send N ready" (a sheet listing every ready text and its recipient, above one Send and one
 * biometric), its lines, and the calendar and trip questions it carries sealed, opened with this device's audit key.
 * Below, one card per ask, each verified before it is shown ([AskCard]): the question in the fixed "someone else's
 * words" component (with a machine translation inside it, labelled), the person and circle from the verified log, the
 * outgoing body and the owner-language preview exactly as signed, the parts without a draft and why, risk lines and
 * the ready line in the app's own words (ready worked out here from signed inputs), the previous ask, and Send, Edit,
 * Deny, Remember and More. A card that fails verification says so (card.failed) and offers only Deny.
 */
// feature: asks.list, asks.decide, asks.dismiss, asks.digest, asks.undo, asks.release_hold
class SusAsksController(context: Context, tdlib: Tdlib) : SusCirclesBase(context, tdlib), SusSection {
  override fun getId(): Int = R.id.controller_suslikAsks
  override val sectionId: Int get() = R.id.btn_suslikAsks

  private var digest: JSONObject? = null
  private var cards: List<AskCard> = emptyList()
  /** Opened digest questions: id → (the question, its answers). */
  private val opened = LinkedHashMap<String, Map<String, Any>>()

  override fun getName(): CharSequence = answer?.optString("title")?.takeIf { it.isNotEmpty() } ?: SusCirclesStore.asksTitle(context()).orEmpty()

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    banners()
    SusCirclesStore.logFailure?.let { text(cw.get("card.failed"), true) }
    val a = answer ?: return@buildList
    a.optJSONObject("banner")?.let { text(it.optString("text"), it.optString("tone") == "warning") }
    digest?.let { d -> digestCard(d) }
    if (cards.isEmpty()) text(a.optString("empty"))
    for (c in cards) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(cardRows(c))
    }
    val collapsed = a.optJSONArray("collapsed")
    if (collapsed != null && collapsed.length() > 0) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard((0 until collapsed.length()).mapNotNull { collapsed.optJSONObject(it) }.map { o ->
        row(R.id.btn_suslikAsksCollapsed, R.drawable.baseline_group_24, o.optString("line"), null, SusMemoryRows.AMBER, o)
      })
    }
  }

  /** How many wait for him ("3 waiting for you"), none yet, or all answered: the side menu's badge, counted the same way. */
  private fun asksLine(): String? {
    val a = answer ?: return null
    return SusCirclesStore.keepAsksWaiting(context(), a, cards).line(answer?.optJSONObject("words"))
  }

  /**
   * The digest's lines, with its grouped ones (no_draft, review, held) counted from the cards this page verified, by
   * desk-core's own table ([DigestGroups]), so they agree with the cards below them and follow a send or a lift at
   * once. The digest's own lines stay as it words them; so do all of them while the page holds only some of the asks
   * (a collapsed peer, a next page), since the rest are counted where they are.
   */
  private fun digestLines(d: JSONObject): List<String> {
    val a = answer
    val whole = a != null && (a.optJSONArray("collapsed")?.length() ?: 0) == 0 && (a.isNull("cursor") || a.optString("cursor").isEmpty())
    val lines = d.optJSONArray("lines")
    val out = ArrayList<String>()
    if (lines != null) for (i in 0 until lines.length()) {
      val l = lines.optJSONObject(i) ?: continue
      if (whole && DigestGroups.grouped(l.optString("id"))) continue
      l.optString("text").takeIf { it.isNotEmpty() }?.let { out += it }
    }
    if (whole) {
      val queue = SusCirclesStore.queue(context())
      out += DigestGroups.lines(DigestGroups.count(cards) { queue.waiting(it) }, a?.optJSONObject("words"))
    }
    return out
  }

  private fun MutableList<ListItem>.digestCard(d: JSONObject) {
    val rows = ArrayList<ListItem>()
    val ready = cards.filter { it.ok() && it.ready }
    rows += row(R.id.btn_suslikAsksDigest, R.drawable.baseline_inbox_24, d.optString("title"),
      listOfNotNull(d.optString("text").ifEmpty { null }, asksLine()).joinToString("\n").ifEmpty { null }, SusMemoryRows.BLUE)
    if (ready.isNotEmpty()) wn("sendReady", ready.size)?.let { rows += button(R.id.btn_suslikAsksSendReady, R.drawable.baseline_send_24, it, SusMemoryRows.GREEN) }
    for (line in digestLines(d)) rows += row(R.id.btn_suslikAsksDigestLine, R.drawable.baseline_info_24, line, null, SusMemoryRows.GREY)
    for ((id, q) in opened) {
      rows += row(R.id.btn_suslikAsksQuestion, R.drawable.baseline_help_outline_24, q["text"] as? String ?: "", q["detail"] as? String, SusMemoryRows.AMBER)
      @Suppress("UNCHECKED_CAST")
      val answers = (q["answers"] as? List<Any>)?.mapNotNull { it as? Map<String, Any> }.orEmpty()
      rows += chipsRow(R.id.btn_suslikAsksQuestionChips, Chips(answers.map { ans ->
        SusChipsView.Chip(0, ans["label"] as? String ?: "") to { answerQuestion(id, ans) }
      }))
    }
    addCard(rows)
    // phase 3: what went out automatically today and what fell back to him, opened from the sealed parts (§6, digest),
    // a card of its own
    d.optJSONObject("summary")?.let { s -> addCard(summaryRows(s)) }
  }

  /**
   * Today's automatic answers, one row each so every entry reads on its own: the title with the count, each answer that
   * went (who · what: the answer), then the ones that came back to him under their own count, each with its reason.
   */
  private fun summaryRows(s: JSONObject): List<ListItem> {
    val title = w("dailySummary") ?: return emptyList()
    @Suppress("UNCHECKED_CAST")
    val map = me.jagajaga.suslik.core.circles.Dcbor.fromJson(s.toString()) as? Map<String, Any> ?: return emptyList()
    val sum = me.jagajaga.suslik.core.circles.AutoSummary.open(map, SusApproverKey.auditSeed(context()))
    val rows = ArrayList<ListItem>()
    rows += row(R.id.btn_suslikAsksSummary, R.drawable.baseline_bar_chart_24, title, wn("summary.line", sum.sentCount), SusMemoryRows.PURPLE)
    for (x in sum.sent) {
      val who = personName(x["person"] as String)
      val body = x["body"] as String
      rows += row(R.id.btn_suslikAsksSummaryLine, R.drawable.baseline_send_24, who + " · " + cw.intent(x["intent"] as String).orEmpty(),
        me.jagajaga.suslik.core.circles.AskText.foreign(body), SusMemoryRows.GREY)
      // the same answer in his own language (desk-core's preview), as on a card, when it differs from what went
      (x["preview"] as? String)?.takeIf { it.isNotBlank() && it != body }?.let {
        rows += row(R.id.btn_suslikAsksSummaryLine, R.drawable.baseline_translate_24, it, w("label.inYourLanguage"), SusMemoryRows.GREY)
      }
    }
    // the ones that came back to him are not automatic answers: their own count and label, or not listed at all
    if (sum.fellBack.isNotEmpty()) wn("summary.fell_back", sum.fellBackCount)?.let { label ->
      rows += row(R.id.btn_suslikAsksSummaryLine, R.drawable.baseline_info_24, label, null, SusMemoryRows.GREY)
      for (x in sum.fellBack) {
        val who = personName(x["person"] as String)
        rows += row(R.id.btn_suslikAsksSummaryLine, R.drawable.baseline_help_outline_24, who, cw.reason(x["reason"] as String, who), SusMemoryRows.AMBER)
      }
    }
    return rows
  }

  private fun cardRows(c: AskCard): List<ListItem> {
    val rows = ArrayList<ListItem>()
    val person = personName(c.person())
    if (!c.ok()) {
      val why = if (c.failure == AskCard.Failure.UPDATE) cw.get("card.update") else cw.get("card.failed")
      rows += row(R.id.btn_suslikAsksCard, R.drawable.baseline_error_24, why.orEmpty(), null, SusMemoryRows.RED, c, negative = true)
      w("deny")?.let { deny -> rows += chipsRow(R.id.btn_suslikAsksChips, Chips(listOf(SusChipsView.Chip(R.drawable.baseline_close_24, deny) to { dismiss(listOf(c)) }))) }
      return rows
    }
    val circle = circleName(SusCirclesStore.log(context())?.circleOf(c.person()))
    val queued = SusCirclesStore.queue(context()).waiting(c.ask())
    val decided = c.item["decided"] as? Map<*, *>
    val status = when {
      queued -> w("willSendOnline")
      decided != null -> decided["line"] as? String
      c.state() == "changed" -> w("askChanged")
      c.held() -> w("held") ?: cw.ready(c.readyCode, person)
      else -> cw.ready(c.readyCode, person)
    }
    val head = listOfNotNull(person, circle).joinToString(" · ")
    rows += row(R.id.btn_suslikAsksCard, R.drawable.baseline_person_24, head, status, if (c.ready) SusMemoryRows.GREEN else SusMemoryRows.AMBER, c)
    rows += foreign(R.id.btn_suslikAsksQuestionText, c.questionText(), c.translations().firstOrNull()?.get("text") as? String, c)
    if (c.noAi()) cw.get("card.no_ai", "person", person)?.let { rows += row(R.id.btn_suslikAsksPart, R.drawable.baseline_info_24, it, null, SusMemoryRows.GREY) }
    rows += answerRows(c, person, c)
    for (p in c.parts()) {
      if (p["status"] == "draft") continue
      rows += row(R.id.btn_suslikAsksPart, R.drawable.baseline_help_outline_24, cw.intent(p["intent"] as? String ?: "other").orEmpty(),
        cw.reason(p["reason"] as? String ?: "other", person), SusMemoryRows.GREY)
    }
    // a card held as a whole (suspended, no_approval) says why once, the way a hold is said, unless a part already
    // does or the status line above already reads the same
    if (c.readyCode in HELD_WHOLE && c.parts().none { it["status"] != "draft" && it["reason"] == c.readyCode }) {
      val why = cw.reason(c.readyCode, person)
      if (why != status) rows += row(R.id.btn_suslikAsksPart, R.drawable.baseline_help_outline_24, why, null, SusMemoryRows.GREY)
    }
    val risks = c.risks().mapNotNull { r ->
      @Suppress("UNCHECKED_CAST")
      val dates = (r["dates"] as? List<Any>)?.map { it.toString() }.orEmpty()
      cw.risk(r["code"] as? String ?: "", person, dates.firstOrNull().orEmpty(), dates.lastOrNull().orEmpty(), dates.size)
    }
    if (risks.isNotEmpty()) rows += row(R.id.btn_suslikAsksRisk, R.drawable.baseline_warning_24, risks.first(), risks.drop(1).joinToString("\n").ifEmpty { null }, SusMemoryRows.RED)
    c.widen()?.let { wd ->
      Circles.widenLine(wd, cw, person, null)?.let { rows += row(R.id.btn_suslikAsksWiden, R.drawable.baseline_add_24, it, null, SusMemoryRows.PURPLE) }
    }
    (c.item["learned"] as? Map<*, *>)?.let { l -> (l["line"] as? String)?.let { rows += row(R.id.btn_suslikAsksLearned, R.drawable.baseline_info_24, w("learnedFrom") ?: it, it, SusMemoryRows.PURPLE) } }
    (c.item["previous"] as? Map<*, *>)?.let { p ->
      val q = me.jagajaga.suslik.core.circles.AskText.foreign(p["question"] as? String ?: "")
      val when_ = (p["at"] as? Long)?.let { When.day(it / 1000) }
      rows += row(R.id.btn_suslikAsksPrevious, R.drawable.baseline_history_24, q, listOfNotNull(p["body"] as? String, when_).joinToString("\n").ifEmpty { null }, SusMemoryRows.GREY)
    }
    if (!queued && c.state() == "open" && decided == null) rows += chipsRow(R.id.btn_suslikAsksChips, Chips(actions(c)))
    if (decided != null && decided["state"] == "queued") w("undo")?.let { u -> rows += chipsRow(R.id.btn_suslikAsksChips, Chips(listOf(SusChipsView.Chip(R.drawable.baseline_undo_24, u) to { undo(c) }))) }
    return rows
  }

  /** Send, Edit, Deny, Remember (when offered), More; each only when the answer words it. */
  private fun actions(c: AskCard): List<Pair<SusChipsView.Chip, () -> Unit>> = buildList {
    // a held card is never sent in one tap: its draft check waits for Edit's second step
    if (c.sendableInOneTap()) w("send")?.let { add(SusChipsView.Chip(R.drawable.baseline_send_24, it) to { sendOne(c, null) }) }
    w("edit")?.let { add(SusChipsView.Chip(R.drawable.baseline_edit_24, it) to { navigateTo(SusAskEditController(context(), tdlib, c, answer)) }) }
    w("deny")?.let { add(SusChipsView.Chip(R.drawable.baseline_close_24, it) to { deny(c) }) }
    if (c.widen() != null) w("remember")?.let { add(SusChipsView.Chip(R.drawable.baseline_add_24, it) to { remember(c) }) }
    w("more")?.let { add(SusChipsView.Chip(R.drawable.baseline_more_horiz_24, it) to { more(c) }) }
  }

  private fun more(c: AskCard) {
    val options = buildList<Pair<String, () -> Unit>> {
      if (c.item["refusal"] is Map<*, *>) w("politeNo")?.let { add(it to { politeNo(c) }) }
      if (c.hasBody() && c.body()["kind"] == "template") w("addSentence")?.let { add(it to { navigateTo(SusAskEditController(context(), tdlib, c, answer, addSentence = true)) }) }
      w("later")?.let { add(it to { UI.showToast(it, Toast.LENGTH_SHORT) }) }
      val mixed = c.parts().any { it["status"] == "draft" } && c.parts().any { it["status"] != "draft" }
      if (mixed && c.item["partial"] is Map<*, *>) w("sendPartsICan")?.let { add(it to { sendParts(c) }) }
      if (c.widen()?.get("once_ok") == true) w("sendAtPrecisionOnce")?.let { add(it to { sendOnce(c) }) }
      if (c.parts().any { it["reason"] == "hold" }) w("releaseHold")?.let { add(it to { releaseHold(c) }) }
      // lifting the suspension the card says answers wait for
      if (c.readyCode == "suspended") w("liftSuspension")?.let { add(it to { liftSuspension(c) }) }
    }
    if (options.isNotEmpty()) choose(options.map { it.first }) { i -> options[i].second() }
  }

  /** The demo captures (suslik://settings/demo-scroll-held): the first card held as a whole at the top of the list. */
  fun demoScrollToHeld(): Boolean {
    if (!ready) return false
    val i = adapter.items.indexOfFirst { item ->
      val p = (item.data as? SusMemoryRows.Info)?.payload ?: (item.data as? Tile)?.payload
      p is AskCard && p.readyCode in HELD_WHOLE
    }
    if (i < 0) return false
    (getRecyclerView().layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)?.scrollToPositionWithOffset(i, org.thunderdog.challegram.tool.Screen.dp(12f))
    return true
  }

  /** asker.suspend {on: false}: desk-core drafts the person's open asks again (PROTOCOL.md 8.4). */
  private fun liftSuspension(c: AskCard) {
    val log = SusCirclesStore.log(context()) ?: return
    signed(w("liftSuspension").orEmpty(), "asker.suspend", listOf(Circles.suspend(log, c.asker(), false)), "POST", Circles.CHANGES, c.asker())
  }

  // ---------------------------------------------------------------- deciding

  private fun ha(): String? = SusCirclesStore.log(context())?.heads()?.get("approvers")

  private fun sendOne(c: AskCard, s: AskCard.Send?) {
    val heads = ha() ?: return refusedWrite(null)
    val send = s ?: AskCard.Send()
    // a Remember that is not this card's (or a second widening) is refused here, before anything is signed
    val leaves = try { c.leaves(send, heads) } catch (e: me.jagajaga.suslik.core.circles.ProtoException) { return refusedWrite(null) }
    signed(w("send") ?: "", Circles.decideOp(leaves), leaves, "POST", Circles.DECISIONS, c.ask()) { json -> decided(json) }
  }

  /**
   * Remember: what is remembered is read from the widen leaf about to be signed, not from the card, and he confirms it;
   * a leaf that is not this card's is refused before anything is signed (AskCard.checkWiden).
   */
  private fun remember(c: AskCard) {
    val l = SusCirclesStore.log(context()) ?: return
    val leaf = c.widenLeaf(l, false) ?: return
    try {
      c.checkWiden(leaf)
    } catch (e: me.jagajaga.suslik.core.circles.ProtoException) {
      return refusedWrite(null)
    }
    val shown = AskCard.widenShown(leaf, c.widen())
    val line = Circles.widenLine(shown, cw, personName(shown["person"] as? String), null) ?: return
    confirm(line, w("remember") ?: return, R.drawable.baseline_add_24) {
      sendOne(c, AskCard.Send().apply { widenLeaf = leaf })
    }
  }

  private fun sendOnce(c: AskCard) {
    val l = SusCirclesStore.log(context()) ?: return
    val heads = ha() ?: return
    val s = AskCard.Send().apply { widenLeaf = c.widenLeaf(l, true) }
    // "Send at this precision once" needs the server (a re-export follows): refused offline
    val leaves = try { c.leaves(s, heads) } catch (e: me.jagajaga.suslik.core.circles.ProtoException) { return refusedWrite(null) }
    signed(w("sendAtPrecisionOnce") ?: "", Circles.decideOp(leaves), leaves, "POST", Circles.DECISIONS, c.ask(), needsServer = true) { json -> decided(json) }
  }

  private fun sendParts(c: AskCard) {
    val partial = c.item["partial"] as? Map<*, *> ?: return
    val s = AskCard.Send().apply {
      parts = (partial["parts"] as? List<*>)?.map { mapOf("n" to it) } ?: return
      text = partial["text"] as? String ?: return
      preview = partial["preview"] as? String ?: text
    }
    sendOne(c, s)
  }

  private fun politeNo(c: AskCard) {
    val r = c.item["refusal"] as? Map<*, *> ?: return
    val s = AskCard.Send().apply {
      kind = "refusal"
      text = r["text"] as? String ?: return
      preview = r["preview"] as? String ?: text
    }
    val heads = ha() ?: return
    val leaves = c.leaves(s, heads)
    signed(w("politeNo") ?: "", Circles.decideOp(leaves), leaves, "POST", Circles.DECISIONS, c.ask()) { json -> decided(json) }
  }

  private fun deny(c: AskCard) {
    val line = w("answerSeenOn", "person" to personName(c.person()), "date" to ((c.card["expires_at"] as? Long)?.let { When.day(it / 1000) } ?: ""))
    if (line == null) return dismiss(listOf(c))
    confirm(line, w("deny") ?: return, R.drawable.baseline_close_24) { dismiss(listOf(c)) }
  }

  /** Deny is unsigned: it sends nothing and only dismisses; offline it waits in the queue like any narrowing. */
  private fun dismiss(cs: List<AskCard>) {
    val body = JSONObject().put("asks", org.json.JSONArray(cs.map { it.ask() })).toString()
    val w = Circles.Write("POST", Circles.DISMISS, body, cs.joinToString(",") { it.ask() }, false, false)
    SusCirclesStore.queue(context()).add(w)
    SusCirclesStore.flush(context(), tdlib)
    cards = cards.filter { it !in cs }
    rebuild()
  }

  private fun undo(c: AskCard) {
    val l = SusCirclesStore.log(context()) ?: return
    signed(w("undo") ?: "", "asks.undo", listOf(Circles.undo(l, c.ask())), "POST", Circles.ASKS + "/" + c.ask() + "/undo", c.ask(), direct = true)
  }

  private fun releaseHold(c: AskCard) {
    val l = SusCirclesStore.log(context()) ?: return
    signed(w("releaseHold") ?: "", "hold.lift", listOf(Circles.holdLift(l, c.person())), "POST", Circles.ASKS + "/" + c.ask() + "/release-hold", c.person())
  }

  private fun decided(json: String?) {
    if (json == null) {
      // queued: the card says "Will send when you are online" until it goes
      rebuild()
      return
    }
    load()
  }

  private fun answerQuestion(id: String, ans: Map<String, Any>) {
    val l = SusCirclesStore.log(context()) ?: return
    val leaf = runCatching { Digest.answerLeaf(l, ans) }.getOrNull() ?: return
    signed(ans["label"] as? String ?: "", leaf["op"] as String, listOf(leaf), "POST", Circles.CHANGES, id) {
      opened.remove(id)
      load()
    }
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikAsksSendReady -> navigateTo(SusAsksBatchController(context(), tdlib, cards.filter { it.ok() && it.ready }, answer))
      R.id.btn_suslikAsksCollapsed -> {}
    }
  }

  // ---------------------------------------------------------------- loading

  override fun load() {
    SusCirclesStore.refresh(context(), tdlib) { if (!isDestroyed) verify() }
    api("GET", Circles.ASKERS) { o -> SusCirclesStore.keepAskers(context(), o); verify() }
    api("GET", Circles.DIGEST) { o -> digest = o; openQuestions(o); rebuild() }
    api("GET", Circles.ASKS + "?state=open") { o ->
      answer = o
      SusCirclesStore.keepAsksTitle(context(), o.optString("title"))
      retitle()
      verify()
    }
  }

  /** Every card verified against the log and the askers' keys, its ready worked out here. */
  private fun verify() {
    val a = answer ?: return
    val log = SusCirclesStore.log(context())
    val keys = SusCirclesStore.keys(context())
    val arr = a.optJSONArray("cards") ?: org.json.JSONArray()
    val now = System.currentTimeMillis()
    cards = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { AskCard.verify(it, log, keys, now, SusCirclesStore.today()) }
    SusAsksCards.cards = cards
    SusAsksCards.words = a
    SusCirclesStore.keepAsksWaiting(context(), a, cards)
    if (SusDemo.isActive) android.util.Log.i("Suslik", "asks: " + cards.joinToString { "${it.ask()} ok=${it.ok()} ${it.failure} ready=${it.ready}/${it.readyCode}" })
    rebuild()
  }

  private fun openQuestions(d: JSONObject) {
    val qs = d.optJSONArray("questions") ?: return
    val log = SusCirclesStore.log(context()) ?: return
    val seed = SusApproverKey.auditSeed(context()) ?: return
    opened.clear()
    for (i in 0 until qs.length()) {
      val q = qs.optJSONObject(i) ?: continue
      runCatching {
        val item = Dcbor.map(Dcbor.fromJsonValue(q.getJSONObject("item")), "item")
        if (!Digest.verify(log, item, q.getString("sealed"), SusCirclesStore.lastDigestSeq(context(), item["by"] as String))) return@runCatching
        opened[q.getString("id")] = Digest.open(seed, q.getString("sealed"))
      }
    }
  }
}

/**
 * "Send N ready" (§8.5): every ready card's full outgoing text and its recipient, above one Send and one biometric.
 * Never a count alone. Cards whose blocking flag fired never come here (they sign alone).
 */
// feature: asks.decide, asks.digest
class SusAsksBatchController(context: Context, tdlib: Tdlib, private val batch: List<AskCard>, words: JSONObject?) : SusCirclesBase(context, tdlib) {
  init {
    answer = words
  }

  override fun getId(): Int = R.id.controller_suslikAsksBatch
  override fun getName(): CharSequence = wn("sendReady", batch.size).orEmpty()

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    for (c in batch) {
      addCard(listOf(row(R.id.btn_suslikAsksBody, R.drawable.baseline_send_24, c.bodyText(), w("askerWillSee", "person" to personName(c.person())), SusMemoryRows.BLUE, c)))
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    }
    w("send")?.let { addCard(listOf(button(R.id.btn_suslikAsksBatchSend, R.drawable.baseline_send_24, it, SusMemoryRows.GREEN))) }
  }

  override fun onClick(v: View) {
    if (v.id != R.id.btn_suslikAsksBatchSend) return
    val heads = SusCirclesStore.log(context())?.heads()?.get("approvers") ?: return refusedWrite(null)
    // a batch is plain sends of ready cards: never one signed alone, never a held one (asks.decide refuses the rest)
    val go = batch.filter { it.ready && !it.signsAlone() && !it.held() }
    if (go.isEmpty()) return
    val leaves = go.flatMap { it.leaves(AskCard.Send(), heads) }
    val op = try { Circles.decideOp(leaves) } catch (e: me.jagajaga.suslik.core.circles.ProtoException) { return refusedWrite(null) }
    signed(w("send") ?: "", op, leaves, "POST", Circles.DECISIONS, go.joinToString(",") { it.ask() }) { navigateBack() }
  }

  /** Names and heads come from the replayed log: bring it up to date. */
  override fun load() = SusCirclesStore.refresh(context(), tdlib) { if (!isDestroyed) rebuild() }
}

/**
 * Edit (§8.3): an empty editor with the draft above it for reference only, so nothing desk-core wrote slips into the
 * owner's body unseen. With [addSentence] it is "Add a sentence": the draft stays the body and his sentence follows
 * it. The text is put in its canonical form, signed as a text leaf (op draft.check) and checked by draft-check (needs
 * the server: "checking when online"); a held verdict opens its own screen (SusAskHeldController), whose button alone
 * confirms it; then the body is signed on its own, never in a batch.
 */
// feature: asks.decide
class SusAskEditController(context: Context, tdlib: Tdlib, private val card: AskCard, words: JSONObject?, private val addSentence: Boolean = false) : SusCirclesBase(context, tdlib) {
  init {
    answer = words
  }

  override fun getId(): Int = R.id.controller_suslikAskEdit
  override fun getName(): CharSequence = w(if (addSentence) "addSentence" else "edit").orEmpty()
  override val pageLoads: Boolean get() = false

  private val field = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikAskBody, 0, w("writeOwn").orEmpty()).setStringValue("")
    .setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(1000)))
  private var checking = false

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOf(foreign(R.id.btn_suslikAsksQuestionText, card.questionText(), null)))
    if (card.hasBody()) {
      if (!addSentence) w("draftAbove")?.let { text(it) }
      addCard(listOf(row(R.id.btn_suslikAsksBody, R.drawable.baseline_description_24, card.bodyText(), null, SusMemoryRows.GREY)))
    }
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOf(field))
    if (checking) w("checking")?.let { text(it) }
    w("send")?.let {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOf(button(R.id.btn_suslikAskEditSend, R.drawable.baseline_send_24, it, SusMemoryRows.GREEN)))
    }
  }

  override fun onClick(v: View) {
    if (v.id != R.id.btn_suslikAskEditSend || checking) return
    val text = Canonical.form(field.stringValue.orEmpty())
    if (text.isEmpty()) return
    val sha = AskCard.bodySha(text)
    val lang = card.askObj()["lang"] as? String ?: "en"
    checking = true
    rebuild()
    signed(w("send") ?: "", "draft.check", listOf(Circles.textLeaf(sha)), "POST", Circles.ASKS + "/" + card.ask() + "/check", card.ask(),
      extra = mapOf("text" to text, "lang" to lang), needsServer = true) { json ->
      val o = json?.let { runCatching { JSONObject(it) }.getOrNull() }
      // the server's canonical form must be the text this device signed
      if (o == null || o.optString("body") != text || o.optString("body_sha256") != sha) {
        checking = false
        UI.showToast(cw.get("card.failed").orEmpty(), Toast.LENGTH_LONG)
        rebuild()
        return@signed
      }
      poll(text, sha)
    }
  }

  private fun poll(text: String, sha: String) {
    SusCirclesStore.send(tdlib, "GET", Circles.ASKS + "/" + card.ask() + "/check", null, null) { json, _ ->
      if (isDestroyed) return@send
      val o = json?.let { runCatching { JSONObject(it) }.getOrNull() }
      when (o?.optString("state")) {
        "done" -> verdict(text, sha, o.optJSONObject("verdict"))
        "failed" -> { checking = false; UI.showToast(w("checkFailed") ?: cw.get("card.failed").orEmpty(), Toast.LENGTH_LONG); rebuild() }
        else -> UI.post({ if (!isDestroyed) poll(text, sha) }, 3000)
      }
    }
  }

  private fun verdict(text: String, sha: String, v: JSONObject?) {
    val log = SusCirclesStore.log(context()) ?: return
    val obj = v?.optJSONObject("obj")?.let { Dcbor.map(Dcbor.fromJsonValue(it), "verdict") }
    val pub = log.state()?.components?.get("draft-check")
    if (obj == null || pub == null || v.optString("by") != "draft-check" || obj["body_sha256"] != sha
      || !Proto.componentVerify(pub, "draft-check", "verdict", obj, v.optString("sig"))) {
      checking = false
      UI.showToast(cw.get("card.failed").orEmpty(), Toast.LENGTH_LONG)
      rebuild()
      return
    }
    // Edit: the owner's body alone; Add a sentence: the template body, a blank line, his checked sentence
    val s = AskCard.Send().apply {
      if (addSentence) sentence = text else {
        kind = "owner"
        ownerText = text
      }
      check = AskCard.checkSha(obj)
    }
    when (obj["class"]) {
      "proceed" -> {
        val heads = log.heads()["approvers"] ?: return
        val leaves = card.leaves(s, heads)
        signed(w("send") ?: "", Circles.decideOp(leaves), leaves, "POST", Circles.DECISIONS, card.ask()) { navigateBack() }
      }
      // held: its own screen shows why, and only its button confirms it (second: true)
      "held" -> {
        checking = false
        rebuild()
        navigateTo(SusAskHeldController(context(), tdlib, card, answer, text, s, AskCard.Held.open(obj, SusApproverKey.auditSeed(context()))))
      }
      else -> { checking = false; UI.showToast(w("checkFailed") ?: "", Toast.LENGTH_LONG); rebuild() }
    }
  }

  /** Names and heads come from the replayed log: bring it up to date. */
  override fun load() = SusCirclesStore.refresh(context(), tdlib) { if (!isDestroyed) rebuild() }
}

/**
 * A held draft check (PROTOCOL.md §10): the question, his body, and why it was held (the verdict's detail, opened with
 * the audit key: names someone else, the contours it touches). Only this screen's button confirms it, which signs the
 * body with `second: true` on its own; going back sends nothing.
 */
// feature: asks.decide
class SusAskHeldController(
  context: Context, tdlib: Tdlib, private val card: AskCard, words: JSONObject?, private val text: String,
  private val send: AskCard.Send, private val held: AskCard.Held,
) : SusCirclesBase(context, tdlib) {
  init {
    answer = words
  }

  override fun getId(): Int = R.id.controller_suslikAskHeld
  override fun getName(): CharSequence = w("held").orEmpty()
  override val pageLoads: Boolean get() = false

  /** Contour id → name (the trust circles answer), for "Touches: …". */
  private var contourNames: Map<String, String> = emptyMap()

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOf(foreign(R.id.btn_suslikAsksQuestionText, card.questionText(), null)))
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOf(row(R.id.btn_suslikAsksBody, R.drawable.baseline_description_24, text, w("askerWillSee", "person" to personName(card.person())), SusMemoryRows.GREY)))
    val reasons = ArrayList<ListItem>()
    val names = held.names()
    if (names.isNotEmpty()) w("namesSomeone")?.let { reasons += row(R.id.btn_suslikAskHeldReason, R.drawable.baseline_person_24, it, names.joinToString(", "), SusMemoryRows.AMBER) }
    val contours = held.contours().mapNotNull { contourNames[it] }
    if (contours.isNotEmpty()) w("touches", "contours" to contours.joinToString(", "))?.let { reasons += row(R.id.btn_suslikAskHeldReason, R.drawable.baseline_label_24, it, null, SusMemoryRows.AMBER) }
    if (held.hidden()) cw.get("reason.blocking", "person", personName(card.person()))?.let { reasons += row(R.id.btn_suslikAskHeldReason, R.drawable.baseline_block_24, it, null, SusMemoryRows.AMBER) }
    if (reasons.isEmpty()) w("held")?.let { reasons += row(R.id.btn_suslikAskHeldReason, R.drawable.baseline_info_24, it, null, SusMemoryRows.AMBER) }
    w("held")?.let { addHeader(it) } ?: add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(reasons)
    // the reason is on screen: from here on its button may confirm it
    held.shown()
    w("confirmHeld")?.let {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOf(button(R.id.btn_suslikAskHeldSend, R.drawable.baseline_send_24, it, SusMemoryRows.RED)))
    }
  }

  override fun onClick(v: View) {
    if (v.id != R.id.btn_suslikAskHeldSend) return
    val heads = SusCirclesStore.log(context())?.heads()?.get("approvers") ?: return refusedWrite(null)
    send.confirmHeld(held)
    val leaves = card.leaves(send, heads)
    signed(w("confirmHeld") ?: "", Circles.decideOp(leaves), leaves, "POST", Circles.DECISIONS, card.ask()) {
      destroyStackItemById(R.id.controller_suslikAskEdit)
      navigateBack()
    }
  }

  override fun load() {
    SusCirclesStore.refresh(context(), tdlib) { if (!isDestroyed) rebuild() }
    api("GET", Circles.TRUST_CIRCLES) { o ->
      val cs = o.optJSONArray("contours") ?: return@api
      // a contour without a name is left out: an id is never shown
      contourNames = (0 until cs.length()).mapNotNull { cs.optJSONObject(it) }.filter { it.optString("name").isNotEmpty() }.associate { it.optString("id") to it.optString("name") }
      rebuild()
    }
  }
}
