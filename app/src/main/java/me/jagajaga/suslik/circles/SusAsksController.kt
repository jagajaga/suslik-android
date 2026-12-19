/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import android.view.View
import me.jagajaga.suslik.core.When
import me.jagajaga.suslik.core.circles.AskCard
import me.jagajaga.suslik.core.circles.Canonical
import me.jagajaga.suslik.core.circles.Circles
import me.jagajaga.suslik.core.circles.Digest
import me.jagajaga.suslik.core.circles.DigestGroups
import me.jagajaga.suslik.core.circles.OwnTexts
import me.jagajaga.suslik.core.circles.Readers
import me.jagajaga.suslik.core.circles.Save
import me.jagajaga.suslik.core.circles.SignedAnswers
import me.jagajaga.suslik.core.circles.Signing
import me.jagajaga.suslik.memory.SusMemoryRows
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.ui.SusChipsView
import me.jagajaga.suslik.ui.SusTextBlock
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/** The cards on screen, verified, shared with the batch sheet and the editor. */
internal object SusAsksCards {
  var cards: List<AskCard> = emptyList()
  var words: JSONObject? = null
  /** The cards he declined (quietly: nothing is sent), shown as declined while the app runs; the server lists them no more. */
  val declined = LinkedHashMap<String, AskCard>()
}

/** Ready codes that hold a whole card, not a part: the card says why in a reason row (PROTOCOL.md 8.4). */
private val HELD_WHOLE = setOf("suspended", "no_approval")

/**
 * Asks (docs/CIRCLES.md §8.1, §8.3–§8.5, §15.1; design 07, 07b): the Questions tab of the Circles hub
 * ([SusCirclesHubController]); push kind `asks` and suslik://asks open the hub on it.
 * On top, what Suslik worked out (a trip it found, with "Not right?"), then the digest: "Send N ready" (a sheet listing
 * every ready text and its recipient, above one Send and one biometric), its counts, and the questions it carries sealed
 * (the kinds desk-core builds), opened with this device's audit key.
 * Below, one card per ask, each verified before it is shown ([AskCard]): the person and circle from the verified log
 * (their row opens their page), "Dana asks" over the question in the fixed "someone else's words" component (with a
 * machine translation inside it, labelled), then the answer Suslik wrote, verified as the drafter signed it for this
 * very ask, under where it came from (suslik#245), or the template's body and why there is none; the parts it leaves
 * out and why, warnings, and three chips: Send (primary), Edit, Decline (quiet: nothing is sent). A phone not confirmed
 * yet has "Confirm it's {person}" instead of Send; a held card has the release its hold needs. Every text on a card is a
 * text block; only the person's row and the chips act. A card that fails verification says so (card.failed) and
 * offers only Decline.
 */
// feature: asks.list, asks.decide, asks.dismiss, asks.digest, asks.undo, asks.release_hold
class SusAsksController(context: Context, tdlib: Tdlib) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikAsks

  private var digest: JSONObject? = null
  private var cards: List<AskCard> = emptyList()
  /** The settings answer, for the trips Suslik found (suslik#247). */
  private var settings: JSONObject? = null
  /** Asks whose Send is being checked by draft-check now: their chips wait. */
  private val checking = HashSet<String>()
  /** The digest's questions that checked out, and how many did not. */
  private var opened: Digest.Opened? = null

  /** The app's own name (the Circles hub's Questions tab), never the server's. */
  override fun getName(): CharSequence = SusCirclesHubController.questions().orEmpty()

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    banners()
    SusCirclesStore.logFailure?.let { text(cw.get("card.failed"), true) }
    val a = answer ?: return@buildList
    a.optJSONObject("banner")?.let { text(line(it, "text"), it.optString("tone") == "warning") }
    unset()
    found()
    digest?.let { d -> digestCard(d) }
    val declined = SusAsksCards.declined.values.filter { d -> cards.none { it.ask() == d.ask() } }
    if (cards.isEmpty() && declined.isEmpty()) text(line(a, "empty"))
    // cards not checked yet (the log still loading) say so once, with none of their words; only a real refusal says failed
    val unchecked = cards.filter { it.waitsForLog(SusCirclesStore.logFailure != null) }
    if (unchecked.isNotEmpty()) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOf(note(R.id.btn_suslikAsksCard, said("card.checking").orEmpty())))
    }
    for (c in cards) {
      if (c in unchecked) continue
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      // declined just now (suslik#250): the server keeps it a while, for "Tell {person} no"
      addCard(if (c.ok() && c.wasDeclined()) declinedRows(c, c.declined(now())) else cardRows(c))
    }
    for (c in declined) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(declinedRows(c, null))
    }
    val collapsed = a.optJSONArray("collapsed")
    if (collapsed != null && collapsed.length() > 0) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard((0 until collapsed.length()).mapNotNull { collapsed.optJSONObject(it) }.map { o ->
        row(R.id.btn_suslikAsksCollapsed, R.drawable.baseline_group_24, line(o, "line", "person" to personName(o.optString("person"))).orEmpty(), null, SusMemoryRows.AMBER, o)
      })
    }
  }

  /** His name or his home time zone is not signed: nothing is drafted until it is, so each is said here with the page that asks for it. */
  private fun MutableList<ListItem>.unset() {
    val ask = SusOwnerHomeController.missing(context()) ?: return
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOfNotNull(
      said("displayName")?.takeIf { ask != SusOwnerHomeController.Ask.ZONE }?.let { row(R.id.btn_suslikAsksUnset, R.drawable.baseline_person_24, it, said("displayName.unset"), SusMemoryRows.AMBER) },
      said("homeTimeZone")?.takeIf { ask != SusOwnerHomeController.Ask.NAME }?.let { row(R.id.btn_suslikAsksUnset, R.drawable.baseline_public_24, it, said("homeTimeZone.unset"), SusMemoryRows.AMBER) },
    ))
  }

  /**
   * What Suslik worked out, as information (design 07b): each trip it found in his calendar and notes, where and when,
   * the server's line under it, and "Not right?", his word on those days. It never asks "Is this a trip?".
   */
  private fun MutableList<ListItem>.found() {
    val trips = settings?.optJSONArray("trips") ?: return
    for (t in (0 until trips.length()).mapNotNull { trips.optJSONObject(it) }) {
      if (!isFoundTrip(t)) continue
      val (place, days) = foundTripPlace(t) ?: continue
      val text = said("found.trip", "place" to place, "dates" to days) ?: continue
      val rows = arrayListOf(textBlock(R.id.btn_suslikAsksFound, said("found.title"), text, line(t, "line"), payload = t))
      if (mayApprove()) said("found.notRight")?.let { rows += chipsRow(R.id.btn_suslikAsksFoundChips, Chips(listOf(SusChipsView.Chip(R.drawable.baseline_close_24, it) to { notRight(t) }))) }
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(rows)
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
      line(l, "text")?.let { out += it }
    }
    if (whole) {
      out += DigestGroups.lines(DigestGroups.count(cards) { SusCirclesStore.waiting(context(), it) }, a?.optJSONObject("words"))
    }
    return out
  }

  private fun MutableList<ListItem>.digestCard(d: JSONObject) {
    val rows = ArrayList<ListItem>()
    val ready = together()
    // the digest's counts: its title over its lines, plain text (design 07: nothing in it is a question to tap)
    rows += textBlock(R.id.btn_suslikAsksDigest, null, d.optString("title"), (listOfNotNull(line(d, "text"), asksLine()) + digestLines(d)).joinToString("\n").ifEmpty { null })
    // every draft has a warning, so none may go with another: why the button is not there
    val drafts = cards.filter { it.ok() && it.open() && it.hasBody() && !SusCirclesStore.waiting(context(), it.ask()) }
    if (mayApprove() && !SusCirclesStore.stopHolds(context()) && drafts.isNotEmpty() && drafts.all { it.signsAlone(now()) }) said("ready.none")?.let { rows += note(R.id.btn_suslikAsksDigestLine, it) }
    // a question that did not check out is never shown as one, and its absence is said
    opened?.takeIf { it.failed > 0 }?.let { rows += note(R.id.btn_suslikAsksQuestion, w("digest.unverified") ?: cw.get("card.failed").orEmpty(), SusTextBlock.Tone.BAD) }
    if (mayApprove() && ready.isNotEmpty()) wn("sendReady", ready.size)?.let { rows += button(R.id.btn_suslikAsksSendReady, R.drawable.baseline_send_24, it, SusMemoryRows.GREEN) }
    for (q in opened?.questions.orEmpty()) rows += questionRows(q)
    addCard(rows)
    // phase 3: what went out automatically today and what fell back to him, opened from the sealed parts (§6, digest),
    // a card of its own
    d.optJSONObject("summary")?.let { s -> addCard(summaryRows(s)) }
  }

  private fun now() = System.currentTimeMillis()

  /** What "Send N ready" sends: never one that already waits to be sent. */
  private fun together(): List<AskCard> = if (SusCirclesStore.stopHolds(context())) emptyList() else cards.filter { it.goesTogether(now()) && !SusCirclesStore.waiting(context(), it.ask()) }

  /**
   * One question: its text, then everything its answer would sign, a row each ("Seen all": every calendar change), and
   * its answers, each button worded by what it signs ([Signing.answerLabel]), never by the question.
   */
  private fun questionRows(q: Digest.Question): List<ListItem> {
    val rows = ArrayList<ListItem>()
    // a calendar's own name as the question has it, when its text does not already say it
    val lines = listOf(q.name, if (q.entries.isEmpty()) q.detail else "").filter { it.isNotEmpty() && it !in q.text }.joinToString("\n")
    rows += textBlock(R.id.btn_suslikAsksQuestion, null, q.text, lines.ifEmpty { null })
    val event = said("digest.removed_title") ?: return rows
    for (e in q.entries) Signing.entryLine(e, event).let { rows += textBlock(R.id.btn_suslikAsksQuestion, null, it.title, it.detail?.ifEmpty { null }) }
    if (mayApprove()) rows += chipsRow(R.id.btn_suslikAsksQuestionChips, Chips(q.answers.mapNotNull { a ->
      Signing.answerLabel(a) { key -> w(key) }?.let { SusChipsView.Chip(0, it) to { answerQuestion(q, a, it) } }
    }))
    return rows
  }

  /**
   * Today's automatic answers, one row each so every entry reads on its own: the title with the count, each answer that
   * went (who · what: the answer), then the ones that came back to him under their own count, each with its reason.
   */
  private fun summaryRows(s: JSONObject): List<ListItem> {
    val title = w("dailySummary") ?: return emptyList()
    @Suppress("UNCHECKED_CAST")
    val map = me.jagajaga.suslik.core.circles.Dcbor.fromJson(s.toString()) as? Map<String, Any> ?: return emptyList()
    val sum = me.jagajaga.suslik.core.circles.AutoSummary.open(map, SusCirclesStore.auditSeeds(context()))
    val rows = ArrayList<ListItem>()
    rows += textBlock(R.id.btn_suslikAsksSummary, null, title, wn("summary.line", sum.sentCount))
    for (x in sum.sent) {
      val who = personName(x["person"] as String)
      val body = x["body"] as String
      // who · what over the answer that went, and the same answer in his own language (desk-core's preview) when it differs
      val preview = (x["preview"] as? String)?.takeIf { it.isNotBlank() && it != body }?.let { p -> w("label.inYourLanguage")?.let { "$it: $p" } ?: p }
      rows += textBlock(R.id.btn_suslikAsksSummaryLine, who + " · " + cw.intents(x["intent"] as String), me.jagajaga.suslik.core.circles.AskText.foreign(body), preview)
    }
    // the ones that came back to him are not automatic answers: their own count and label, or not listed at all
    if (sum.fellBack.isNotEmpty()) wn("summary.fell_back", sum.fellBackCount)?.let { label ->
      rows += note(R.id.btn_suslikAsksSummaryLine, label)
      for (x in sum.fellBack) {
        val who = personName(x["person"] as String)
        rows += textBlock(R.id.btn_suslikAsksSummaryLine, who, cw.reason(x["reason"] as String, who).orEmpty())
      }
    }
    return rows
  }

  private fun cardRows(c: AskCard): List<ListItem> {
    val rows = ArrayList<ListItem>()
    val person = personName(c.person())
    if (!c.ok()) {
      val why = if (c.failure == AskCard.Failure.UPDATE) cw.get("card.update") else cw.get("card.failed")
      rows += note(R.id.btn_suslikAsksCard, why.orEmpty(), SusTextBlock.Tone.BAD, c)
      if (mayApprove()) decline()?.let { d -> rows += chipsRow(R.id.btn_suslikAsksChips, Chips(listOf(SusChipsView.Chip(R.drawable.baseline_close_24, d) to { decline(c) }))) }
      return rows
    }
    val circle = circleName(SusCirclesStore.log(context())?.circleOf(c.person()))
    val queued = SusCirclesStore.waiting(context(), c.ask())
    @Suppress("UNCHECKED_CAST")
    val decided = c.item["decided"] as? Map<String, Any?>
    val suggestion = c.suggestion()
    val status = when {
      queued -> w("willSendOnline")
      c.answered() -> Circles.decidedLine(decided!!)
      c.state() == "changed" -> w("askChanged")
      // what Suslik wrote says where it came from: the head row says only when the question came
      suggestion?.isReady() == true && c.readyCode == "ready" -> (c.card["received_at"] as? Long)?.let { When.`when`(it / 1000) }
      else -> cw.ready(c, person)
    }.let { line ->
      // an answer that came back unsent, or that he took back: what became of it, then what the card waits for now
      if (queued || c.answered() || decided == null) line else listOfNotNull(Circles.decidedLine(decided), line).joinToString("\n").ifEmpty { null }
    }
    // the person's row opens their page: their circle, their phones, what they asked before
    val head = listOfNotNull(person, circle).joinToString(" · ")
    rows += row(R.id.btn_suslikAsksCard, R.drawable.baseline_person_24, head, status, if (c.ready) SusMemoryRows.GREEN else SusMemoryRows.AMBER, c)
    rows += foreign(R.id.btn_suslikAsksQuestionText, person, c.questionText(), c.translations().firstOrNull()?.get("text") as? String, c)
    if (c.noAi()) cw.get("card.no_ai", "person", person)?.let { rows += note(R.id.btn_suslikAsksPart, it) }
    // once he answered, the card is about what he signed: the draft's text, reasons, warnings and proposals stay only when that is the draft
    val waiting = SusCirclesStore.outbox(context())?.items().orEmpty()
    val mine = SusCirclesStore.signedAnswers(context()).of(c, waiting, now())
    val answered = c.answered() || SignedAnswers.deciding(c, waiting)
    val drafted = if (answered) mine?.drafted == true else true
    if (!answered) rows += draftRows(c, person)
    else if (mine != null) rows += answerRows(mine, person, c)
    else cw.get("answer.notHere", "device", cw.get(if (UI.isTablet()) "answer.onTablet" else "answer.onPhone"))?.let { rows += note(R.id.btn_suslikAsksBody, it, payload = c) }
    // what Suslik wrote is the answer: the parts the template leaves out are said only under the template's text
    if (drafted && (answered || suggestion?.isReady() != true)) rows += leftOutRows(c, mine)
    if (c.open() && !queued && SusCirclesStore.ownTexts(context()).has(c.ask(), now())) said("own.notSent")?.let { rows += note(R.id.btn_suslikAsksOwn, it) }
    // a card held as a whole (suspended, no_approval) says why once, the way a hold is said, unless a part already
    // does or the status line above already reads the same
    if (drafted && c.readyCode in HELD_WHOLE && c.parts().none { it["status"] != "draft" && it["reason"] == c.readyCode }) {
      val why = cw.reason(c.readyCode, person)
      if (why != status) rows += note(R.id.btn_suslikAsksPart, why)
    }
    // only the day signer's own statement warns of his days; desk-core's word for it is not shown beside it
    if (drafted) warningRow(c, person)?.let { rows += it }
    val risks = c.risks().filter { drafted && it["code"] != "blocking_run" }.mapNotNull { r ->
      @Suppress("UNCHECKED_CAST")
      val dates = (r["dates"] as? List<Any>)?.map { it.toString() }.orEmpty()
      cw.risk(r["code"] as? String ?: "", person, dates.firstOrNull().orEmpty(), dates.lastOrNull().orEmpty(), dates.size)
    }
    if (risks.isNotEmpty()) rows += note(R.id.btn_suslikAsksRisk, risks.joinToString("\n"), SusTextBlock.Tone.BAD)
    if (drafted) c.widen()?.let { wd ->
      Circles.widenLine(wd, cw, person, null)?.let { rows += note(R.id.btn_suslikAsksWiden, it) }
    }
    if (drafted) (c.item["learned"] as? Map<*, *>)?.let { l -> Circles.filled(l["line"] as? String)?.let { rows += textBlock(R.id.btn_suslikAsksLearned, w("learnedFrom"), it) } }
    (c.item["previous"] as? Map<*, *>)?.let { p ->
      val q = me.jagajaga.suslik.core.circles.AskText.foreign(p["question"] as? String ?: "")
      val when_ = (p["at"] as? Long)?.let { When.day(it / 1000) }
      // desk-core keeps only the id of one that is over: without its question there is nothing to show
      if (q.isNotBlank()) rows += textBlock(R.id.btn_suslikAsksPrevious, when_, q, (p["body"] as? String)?.ifBlank { null })
    }
    if (mayApprove() && !queued && c.open()) actions(c).takeIf { it.isNotEmpty() }?.let { rows += chipsRow(R.id.btn_suslikAsksChips, Chips(it)) }
    // approved and not gone: the part of the server that sends it is behind, so this is why it waits
    if (decided != null && Circles.undoable(decided)) Readers.holding(SusCirclesStore.readers)?.let { Readers.line(it, cw) }?.let {
      rows += note(R.id.btn_suslikAsksPart, it, SusTextBlock.Tone.BAD)
    }
    if (mayApprove() && decided != null && Circles.undoable(decided)) (said("takeBack") ?: w("undo"))?.let { u -> rows += chipsRow(R.id.btn_suslikAsksChips, Chips(listOf(SusChipsView.Chip(R.drawable.baseline_undo_24, u) to { undo(c) }))) }
    return rows
  }

  /**
   * The answer an open card would send: what Suslik wrote, verified (suslik#245); else the template's text as signed,
   * with why there is nothing written (still being written, or why it failed) under it, or alone when there is no text.
   */
  private fun draftRows(c: AskCard, person: String): List<ListItem> {
    val s = c.suggestion()
    if (s?.isReady() == true) return suggestionRows(c, c)
    val rows = ArrayList<ListItem>(answerRows(c, person, c))
    suggestionState(s)?.let { rows += note(R.id.btn_suslikAsksBody, it, payload = c) }
    return rows
  }

  /**
   * A card he declined (design 07b): who, what they asked, and what they see now, in the server's words while it keeps
   * the card ([declined]: {title, line, tell_no}), else the app's. Its one action is "Tell {person} no" (the card's
   * polite no, one signed decision) while the server still takes it; nothing else acts but the person.
   */
  private fun declinedRows(c: AskCard, declined: Map<String, Any?>?): List<ListItem> {
    val person = personName(c.person())
    val circle = circleName(SusCirclesStore.log(context())?.circleOf(c.person()))
    val d = declined?.let { JSONObject(it) }
    val title = line(d, "title", "person" to person) ?: w("declined", "person" to person) ?: said("card.declined")
    val sees = line(d, "line", "person" to person) ?: w("declined.line", "person" to person) ?: said("card.declined.note", "person" to person)
    val rows = arrayListOf(
      row(R.id.btn_suslikAsksCard, R.drawable.baseline_person_24, listOfNotNull(person, circle).joinToString(" · "), title, SusMemoryRows.GREY, c),
      foreign(R.id.btn_suslikAsksQuestionText, person, c.questionText(), c.translations().firstOrNull()?.get("text") as? String, c),
    )
    sees?.let { rows += note(R.id.btn_suslikAsksPart, it) }
    val no = c.refusal()
    if (d != null && no != null && mayApprove() && !SusCirclesStore.waiting(context(), c.ask()))
      (line(d, "tell_no", "person" to person) ?: w("tellNo", "person" to person))?.let { label ->
        rows += chipsRow(R.id.btn_suslikAsksChips, Chips(listOf(SusChipsView.Chip(R.drawable.baseline_close_24, label) to { sendOther(c, label, no) })))
      }
    return rows
  }

  /**
   * Send, Edit, Decline (design 07): always these three, Send the card's one primary chip. Send is what Suslik wrote,
   * checked by draft-check first (his own words, suslik#245), or the template's text in one tap; a phone not confirmed yet
   * has "Confirm it's {person}" in its place. A hold, a suspension or the parts it can answer add their own chip, only
   * when the card needs one. Later, More and "Add a sentence" are gone.
   */
  private fun actions(c: AskCard): List<Pair<SusChipsView.Chip, () -> Unit>> = buildList {
    val off = SusCirclesStore.stopHolds(context()) || c.ask() in checking
    val s = c.suggestion()?.takeIf { it.isReady() }
    val person = personName(c.person())
    val send = said("suggestion.send") ?: w("send")
    when {
      c.readyCode == "unconfirmed" -> said("card.confirmPhone", "person" to person)?.let { add(SusChipsView.Chip(R.drawable.baseline_check_24, it, primary = true) to { openPerson(c) }) }
      // a held card is never sent in one tap: its draft check waits for Edit's second step
      s != null && c.open() && c.daysChecked(now()) && c.readyCode !in HELD_WHOLE && c.readyCode != "hold" ->
        send?.let { add(SusChipsView.Chip(R.drawable.baseline_send_24, it, off = off, primary = true) to { sendSuggestion(c) }) }
      c.sendableInOneTap(now()) -> send?.let { add(SusChipsView.Chip(R.drawable.baseline_send_24, it, off = off, primary = true) to { sendOne(c) }) }
    }
    (said("suggestion.edit") ?: w("edit"))?.let { add(SusChipsView.Chip(R.drawable.baseline_edit_24, it, off = off) to { navigateTo(SusAskEditController(context(), tdlib, c, answer)) }) }
    decline()?.let { add(SusChipsView.Chip(R.drawable.baseline_close_24, it, off = c.ask() in checking) to { decline(c) }) }
    val on = !SusCirclesStore.stopHolds(context())
    if (c.holdToRelease()) w("releaseHold")?.let { add(SusChipsView.Chip(R.drawable.baseline_undo_24, it) to { releaseHold(c) }) }
    if (c.readyCode == "suspended") w("liftSuspension")?.let { add(SusChipsView.Chip(R.drawable.baseline_undo_24, it) to { liftSuspension(c) }) }
    val mixed = c.parts().any { it["status"] == "draft" } && c.parts().any { it["status"] != "draft" }
    if (on && s == null && mixed && c.partial() != null && c.daysChecked(now())) w("sendPartsICan")?.let { add(SusChipsView.Chip(R.drawable.baseline_send_24, it) to { sendParts(c) }) }
  }

  private fun decline(): String? = said("suggestion.decline") ?: w("deny")

  private fun openPerson(c: AskCard) {
    navigateTo(SusAskerController(context(), tdlib, c.person()))
  }

  /** The demo captures (suslik://settings/demo-scroll-held): the first card held as a whole at the top of the list. */
  fun demoScrollToHeld(): Boolean {
    if (!ready) return false
    val i = adapter.items.indexOfFirst { item ->
      val p = payload(item)
      p is AskCard && p.readyCode in HELD_WHOLE
    }
    if (i < 0) return false
    (getRecyclerView().layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)?.scrollToPositionWithOffset(i, org.thunderdog.challegram.tool.Screen.dp(12f))
    return true
  }

  /** The demo captures (demo-circles-open-firstCard-in-reasons): the first card at the top of the list, under the digest. */
  fun demoScrollToFirstCard(): Boolean {
    if (!ready) return false
    val i = adapter.items.indexOfFirst { item -> payload(item) is AskCard }
    if (i < 0) return false
    (getRecyclerView().layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)?.scrollToPositionWithOffset(i, org.thunderdog.challegram.tool.Screen.dp(12f))
    return true
  }

  /** The demo captures (demo-circles-open-heldMore-in-hold): there is no More now, so the first card held with its person, at the top. */
  fun demoMoreHeld(): Boolean = demoScrollToHeld()

  /** The demo captures (demo-circles-open-partsSheet-in-parts): "Send the parts I can answer" of the first card that has it. */
  fun demoSendParts(): Boolean {
    if (!ready) return false
    sendParts(cards.firstOrNull { it.partial() != null } ?: return false)
    return true
  }

  /** asker.suspend {on: false}: desk-core drafts the person's open asks again (PROTOCOL.md 8.4). */
  private fun liftSuspension(c: AskCard) {
    val log = SusCirclesStore.log(context()) ?: return
    save(w("liftSuspension").orEmpty(), Save.change(Circles.suspend(log, c.asker(), false), c.asker()))
  }

  // ---------------------------------------------------------------- deciding

  /** Send, as the card shows it: the very text, its preview and the parts it leaves out are on the card above the button. */
  private fun sendOne(c: AskCard) =
    signed(w("send") ?: "", "POST", Circles.DECISIONS, c.ask(), read = SusCirclesStore.Read.ON_PAGE, done = { json -> decided(json, c, AskCard.Send()) }) { it.decision(c, AskCard.Send()) }

  /** "Send the parts I can answer" and "Polite no": no page shows their text, so it stands on a sheet before the fingerprint. */
  private fun sendOther(c: AskCard, title: String, send: AskCard.Send) =
    signed(title, "POST", Circles.DECISIONS, c.ask(), read = SusCirclesStore.Read.SHEET, done = { json -> decided(json, c, send) }) { it.decision(c, send) }

  private fun sendParts(c: AskCard) {
    sendOther(c, w("sendPartsICan") ?: return, c.partial() ?: return)
  }

  /**
   * Send what Suslik wrote: his own words (`kind: "owner"`, the draft's exact text), so draft-check reads them first and
   * its verdict goes with them (suslik#245); proceed signs the decision, held opens its screen. The text is on the card.
   */
  private fun sendSuggestion(c: AskCard) {
    val s = c.suggestion()?.takeIf { it.isReady() } ?: return
    if (!checking.add(c.ask())) return
    rebuild()
    val idle = { checking.remove(c.ask()); rebuild() }
    checkOwn(c, s.text, s.lang, SusCirclesStore.Read.ON_PAGE, live = { c.ask() in checking }, idle = idle) { obj ->
      val send = AskCard.Send().apply {
        kind = "owner"
        ownerText = s.text
        check = AskCard.checkSha(obj)
      }
      afterCheck(c, s.text, obj, send, SusCirclesStore.Read.ON_PAGE, idle) { checking.remove(c.ask()); decided(null, c, send); load() }
    }
  }

  /**
   * Decline is quiet (the owner's decision D1): unsigned, it sends nothing and only dismisses, so they see "No answer"
   * when the question expires; offline it waits in the queue like any narrowing. The card stays, declined, saying so.
   */
  private fun decline(c: AskCard) {
    // it has no signature to refuse it by: a confirmation that stood open while the device was removed ends here
    if (!mayApprove()) return refusedWrite(null)
    val body = JSONObject().put("asks", org.json.JSONArray(listOf(c.ask()))).toString()
    val w = Circles.Write("POST", Circles.DISMISS, body, c.ask(), "")
    SusCirclesStore.outbox(context())?.add(w) ?: return
    SusCirclesStore.dropOwnTexts(context(), c.ask())
    cards = cards.filter { it !== c }
    if (c.ok()) SusAsksCards.declined[c.ask()] = c
    rebuild()
  }

  private fun undo(c: AskCard) {
    val l = SusCirclesStore.log(context()) ?: return
    save(w("undo") ?: "", Save.undo(l, c.ask()),
      beside = Signing.Beside().ask(c.ask(), c.questionText()))
  }

  private fun releaseHold(c: AskCard) {
    val l = SusCirclesStore.log(context()) ?: return
    save(w("releaseHold") ?: "", Save.releaseHold(l, c.ask(), c.person()))
  }

  private fun decided(json: String?, c: AskCard, send: AskCard.Send) {
    SusCirclesStore.keepSigned(context(), listOf(c), listOf(send))
    if (json == null) {
      // queued: the card says "Will send when you are online" until it goes
      rebuild()
      return
    }
    load()
  }

  /** One tap on an answer: its change, whose every line is on the question's card; the question is answered from then on. */
  private fun answerQuestion(q: Digest.Question, a: Digest.Answer, label: String) =
    signed(label, "POST", Circles.CHANGES, Digest.about(q), read = SusCirclesStore.Read.ON_PAGE, done = {
      SusCirclesStore.digestMemory(context()).answer(q.topic, q.seq)
      SusCirclesStore.keepDigestMemory(context())
      digest?.let { openQuestions(it) }
      load()
    }) { it.answer(q, a) }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikAsksSendReady -> navigateTo(SusAsksBatchController(context(), tdlib, together(), answer))
      R.id.btn_suslikAsksCard -> (payload(v.tag as? ListItem) as? AskCard)?.let { openPerson(it) }
      R.id.btn_suslikAsksUnset -> SusOwnerHomeController.missing(context())?.let { navigateTo(SusOwnerHomeController(context(), tdlib, it)) }
      // the server sends no card for them; their history has each question as it came
      R.id.btn_suslikAsksCollapsed -> ((payload(v.tag as? ListItem) as? JSONObject)?.opt("person") as? String)?.let { navigateTo(SusAskerHistoryController(context(), tdlib, it)) }
    }
  }

  // ---------------------------------------------------------------- loading

  override fun load() {
    SusCirclesStore.refresh(context(), tdlib) {
      if (!isDestroyed) {
        digest?.let { openQuestions(it) }   // checked against the log as it is now
        verify()
      }
    }
    api("GET", Circles.ASKERS) { o -> SusCirclesStore.keepAskers(context(), o); verify() }
    api("GET", Circles.DIGEST) { o -> digest = o; openQuestions(o); rebuild() }
    // the trips Suslik found, shown as what it worked out
    api("GET", Circles.SETTINGS) { o -> settings = o; rebuild() }
    api("GET", Circles.ASKS + "?state=open") { o ->
      answer = o
      verify()
    }
  }

  /** A statement a draft stands on ran out while the page was open: its Send goes at once, and the server may have the next. */
  private val ranOut = Runnable { if (!isDestroyed) { verify(); load() } }

  override fun destroy() {
    super.destroy()
    UI.removePendingRunnable(ranOut)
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
    for (c in cards) if ((c.item["decided"] as? Map<*, *>)?.get("state") == "sent") SusCirclesStore.dropOwnTexts(context(), c.ask())
    SusAsksCards.words = a
    SusCirclesStore.keepAsksWaiting(context(), a, cards)
    UI.removePendingRunnable(ranOut)
    cards.map { it.daysUntil(now) }.filter { it > now }.minOrNull()?.let { UI.post(ranOut, it - now) }
    if (SusDemo.isActive) android.util.Log.i("Suslik", "asks: " + cards.joinToString { "${it.ask()} ok=${it.ok()} ${it.failure} ready=${it.ready}/${it.readyCode}" })
    rebuild()
  }

  private fun openQuestions(d: JSONObject) {
    // only the kinds each signer asks (calendar, seen, lapsed)
    opened = Digest.openAll(SusCirclesStore.log(context()), d.optJSONArray("questions"), SusCirclesStore.auditSeeds(context()),
      SusCirclesStore.digestMemory(context()))
    SusCirclesStore.keepDigestMemory(context())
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
  override fun getName(): CharSequence = wn("sendReady", sendable().size).orEmpty()

  /** What Send signs, and so what the page shows: no card here may be left out unsaid. */
  private fun sendable(): List<AskCard> = batch.filter { it.goesTogether(System.currentTimeMillis()) }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    for (c in sendable()) {
      addCard(answerRows(c, personName(c.person()), c) + leftOutRows(c))
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    }
    w("send")?.let { addCard(listOf(button(R.id.btn_suslikAsksBatchSend, R.drawable.baseline_send_24, it, SusMemoryRows.GREEN))) }
  }

  override fun onClick(v: View) {
    if (v.id != R.id.btn_suslikAsksBatchSend) return
    // a batch is plain sends of ready cards: never one signed alone, never a held one (asks.decide refuses the rest)
    val go = sendable()
    if (go.isEmpty()) return
    signed(w("send") ?: "", "POST", Circles.DECISIONS, go.joinToString(",") { it.ask() }, read = SusCirclesStore.Read.ON_PAGE, done = {
      SusCirclesStore.keepSigned(context(), go, go.map { AskCard.Send() })
      navigateBack()
    }) {
      it.decisions(go, go.map { AskCard.Send() })
    }
  }

  /** Names and heads come from the replayed log: bring it up to date. */
  override fun load() = SusCirclesStore.refresh(context(), tdlib) { if (!isDestroyed) rebuild() }
}

/**
 * Edit (§8.3): the answer as the card shows it, ready to change (what Suslik wrote, or the template's text), under the
 * question and above what it used; never an empty field to write from scratch. With [addSentence] it is "Add a
 * sentence": the draft stays the body and his sentence follows it. The text is put in its canonical form, signed as a
 * text leaf (op draft.check) and checked by draft-check (needs the server: "checking when online"); a held verdict opens
 * its own screen (SusAskHeldController), whose button alone confirms it; then the body is signed on its own, never in a
 * batch. What he types is kept ([OwnTexts]) until his answer is sent. The card can be drafted again meanwhile: one that
 * reads the same takes its place unseen, and after any other he is told, his check is void and his next tap sends
 * nothing ([cardNow]). There is no "Write again": desk-core drafts again by itself when the facts change (suslik#245).
 */
// feature: asks.decide
class SusAskEditController(context: Context, tdlib: Tdlib, private var card: AskCard, words: JSONObject?, private var addSentence: Boolean = false) : SusCirclesBase(context, tdlib) {
  init {
    answer = words
  }

  override fun getId(): Int = R.id.controller_suslikAskEdit
  override fun getName(): CharSequence = w(if (addSentence) "addSentence" else "edit").orEmpty()
  override val pageLoads: Boolean get() = false

  /** The word for what changed under his text, until he leaves the page. */
  private var changed: String? = null

  init {
    // a sentence kept for a draft that is gone is his whole answer now
    if (!addSentence && !card.hasBody()) SusCirclesStore.ownTexts(context).let {
      if (it.get(card.ask(), OwnTexts.Kind.SENTENCE, System.currentTimeMillis()) != null) {
        it.sentenceToWhole(card.ask(), System.currentTimeMillis())
        SusCirclesStore.keepOwnTexts(context)
        changed = "own.noDraft"
      }
    }
  }

  /** What the field starts with: his kept text, else the answer the card shows (Suslik's, else the template's). */
  private fun start(): String = SusCirclesStore.ownTexts(context()).get(card.ask(), kind(), System.currentTimeMillis())
    ?: if (addSentence) "" else card.suggestion()?.takeIf { it.isReady() }?.text ?: if (card.hasBody()) card.bodyText() else ""

  private val field = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikAskBody, 0, w("writeOwn").orEmpty())
    .setStringValue(start())
    .setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(AskCard.Suggestion.MAX_TEXT)))

  /** The whole answer in view, read from its first line: a one-line field scrolled to its end and cut the start off. */
  override fun editRow(item: ListItem, edit: org.thunderdog.challegram.widget.MaterialEditTextGroup) {
    super.editRow(item, edit)
    if (item.id != R.id.edit_suslikAskBody) return
    edit.editText.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
    edit.editText.maxLines = 12
    edit.editText.setHorizontallyScrolling(false)
    if (!edit.editText.hasFocus()) edit.editText.setSelection(0)
  }

  private var checking = false
  /** A check begun before the card changed is not the one he waits for. */
  private var round = 0
  /** He has not looked since the card changed: his next tap only shows that he has. */
  private var unread = false

  private fun kind() = if (addSentence) OwnTexts.Kind.SENTENCE else OwnTexts.Kind.WHOLE

  override fun onText(id: Int, item: ListItem, text: String) {
    if (id != R.id.edit_suslikAskBody) return super.onText(id, item, text)
    SusCirclesStore.ownTexts(context()).put(card.ask(), kind(), text, System.currentTimeMillis())
    SusCirclesStore.keepOwnTexts(context())
  }

  /**
   * The card as the server has it now, then [next] (true: what he read still stands). It is asked for when the page opens
   * or comes back, and once more right before his answer is signed.
   */
  private fun cardNow(next: (Boolean) -> Unit) {
    SusCirclesStore.send(tdlib, "GET", Circles.ASKS + "?state=open", null, null) { json, _ ->
      if (isDestroyed) return@send
      val arr = json?.let { runCatching { JSONObject(it) }.getOrNull() }?.optJSONArray("cards") ?: return@send next(true)
      val nowMs = System.currentTimeMillis()
      val new = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        .map { AskCard.verify(it, SusCirclesStore.log(context()), SusCirclesStore.keys(context()), nowMs, SusCirclesStore.today()) }.firstOrNull { it.ok() && it.ask() == card.ask() } ?: return@send next(true)
      val same = card.sameDraft(new, nowMs) && card.sameSuggestion(new)
      card = new
      if (same || field.stringValue.isNullOrBlank()) {
        if (!same) rebuild()
        return@send next(same)
      }
      changed = "own.changed"
      if (addSentence && !new.hasBody()) {
        SusCirclesStore.ownTexts(context()).sentenceToWhole(new.ask(), nowMs)
        SusCirclesStore.keepOwnTexts(context())
        addSentence = false
        changed = "own.noDraft"
        retitle()
      }
      unread = true
      checking = false
      round++
      rebuild()
      next(false)
    }
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    changed?.let { text(said(it), true) }
    val person = personName(card.person())
    addCard(listOf(foreign(R.id.btn_suslikAsksQuestionText, person, card.questionText(), null)))
    if (addSentence && card.hasBody()) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOfNotNull(textBlock(R.id.btn_suslikAsksBody, w("draftAbove"), card.bodyText()), warningRow(card, person)))
    }
    if (addSentence && !card.daysChecked(System.currentTimeMillis())) text(cw.ready(card.readyCode, person), true)
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOf(field))
    if (checking) w("checking")?.let { text(it) }
    // what Suslik wrote it from, and what this circle does not share (design 08: "What it used")
    card.suggestion()?.takeIf { it.isReady() && !addSentence }?.let { s ->
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOf(textBlock(R.id.btn_suslikAsksBody, said("suggestion.used"), suggestionSources(card).joinToString(", ").ifEmpty { said("suggestion.from.nothing").orEmpty() },
        suggestionMissing(s).joinToString("\n").ifEmpty { null })))
    }
    w("send")?.let {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOf(button(R.id.btn_suslikAskEditSend, R.drawable.baseline_send_24, it, SusMemoryRows.GREEN)))
    }
  }

  override fun onClick(v: View) {
    if (v.id != R.id.btn_suslikAskEditSend || checking) return
    if (unread) {
      unread = false
      return
    }
    val text = Canonical.form(field.stringValue.orEmpty())
    if (text.isEmpty() || addSentence && !card.daysChecked(System.currentTimeMillis())) return
    val mine = ++round
    // in the language of what Suslik wrote, which the field starts with, else the asker's
    val lang = card.suggestion()?.takeIf { it.isReady() && !addSentence }?.lang ?: card.askObj()["lang"] as? String ?: "en"
    checking = true
    rebuild()
    val idle = { checking = false; rebuild() }
    checkOwn(card, text, lang, SusCirclesStore.Read.ON_PAGE, live = { mine == round }, idle = idle, before = { go -> cardNow(go) }) { obj ->
      // Edit: the owner's body alone; Add a sentence: the template body, a blank line, his checked sentence
      val s = AskCard.Send().apply {
        if (addSentence) sentence = text else {
          kind = "owner"
          ownerText = text
        }
        check = AskCard.checkSha(obj)
      }
      // his own words are on this page; with "Add a sentence" the whole answer is not, so it is read first
      afterCheck(card, text, obj, s, if (addSentence) SusCirclesStore.Read.SHEET else SusCirclesStore.Read.FITS, idle) { navigateBack() }
    }
  }

  /** Names and heads come from the replayed log: bring it up to date, then the card. */
  override fun load() = SusCirclesStore.refresh(context(), tdlib) { if (!isDestroyed) { rebuild(); cardNow {} } }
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

  /** Contour id → the server's own name (the trust circles answer): shown marked unverified when there is no signed one. */
  private var contourHints: Map<String, String> = emptyMap()

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val person = personName(card.person())
    addCard(listOf(foreign(R.id.btn_suslikAsksQuestionText, person, card.questionText(), null)))
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    // the whole answer as it goes, "Add a sentence" included: the very text under the signature
    addCard(listOf(textBlock(R.id.btn_suslikAsksBody, w("askerWillSee", "person" to person), card.texts(send)[0])))
    val reasons = ArrayList<ListItem>()
    val names = held.names()
    if (names.isNotEmpty()) w("namesSomeone")?.let { reasons += textBlock(R.id.btn_suslikAskHeldReason, it, names.joinToString(", "), labelTone = SusTextBlock.Tone.BAD) }
    val contours = held.contours().map { contourName(it, contourHints[it]) }
    if (contours.isNotEmpty()) w("touches", "contours" to contours.joinToString(", "))?.let { reasons += textBlock(R.id.btn_suslikAskHeldReason, null, it) }
    if (held.hidden()) said("held.unlabelled")?.let { reasons += textBlock(R.id.btn_suslikAskHeldReason, null, it) }
    // why it was held cannot be read here: then nothing on this page sends it
    if (!held.readable()) said("held.unreadable")?.let { reasons += note(R.id.btn_suslikAskHeldReason, it, SusTextBlock.Tone.BAD) }
    w("held")?.let { addHeader(it) } ?: add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(reasons)
    // the reason is on screen: from here on its button may confirm it
    held.shown()
    if (held.readable()) w("confirmHeld")?.let {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOf(button(R.id.btn_suslikAskHeldSend, R.drawable.baseline_send_24, it, SusMemoryRows.RED)))
    }
  }

  override fun onClick(v: View) {
    if (v.id != R.id.btn_suslikAskHeldSend) return
    send.confirmHeld(held)
    signed(w("confirmHeld") ?: "", "POST", Circles.DECISIONS, card.ask(), read = SusCirclesStore.Read.FITS, done = {
      SusCirclesStore.keepSigned(context(), listOf(card), listOf(send))
      destroyStackItemById(R.id.controller_suslikAskEdit)
      navigateBack()
    }) { it.decision(card, send) }
  }

  override fun load() {
    SusCirclesStore.refresh(context(), tdlib) { if (!isDestroyed) rebuild() }
    api("GET", Circles.TRUST_CIRCLES) { o ->
      val cs = o.optJSONArray("contours") ?: return@api
      contourHints = (0 until cs.length()).mapNotNull { cs.optJSONObject(it) }.mapNotNull { c -> contourHint(c)?.let { c.optString("id") to it } }.toMap()
      rebuild()
    }
  }
}
