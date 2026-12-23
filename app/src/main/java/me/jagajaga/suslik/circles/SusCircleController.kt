/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.circles.CircleLog
import me.jagajaga.suslik.core.circles.Circles
import me.jagajaga.suslik.core.circles.FactTicks
import me.jagajaga.suslik.core.circles.Save
import me.jagajaga.suslik.core.circles.Ticks
import me.jagajaga.suslik.memory.SusMemoryRows
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.ui.SusTextBlock
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * A circle (the owner's reset of 2026-12-23: each circle is its own selection of his facts and its people): its name,
 * what Suslik may answer from (each topic of his facts with a switch and its count; a topic opens its facts, each a
 * tick box: [SusCircleFactsController]), and its people, each also in another circle saying so. Nothing is signed while
 * he changes things: one Save signs them all ([Save.circleFacts]: the name, policy.set3 with its lists, the names of
 * the topics it ticks that were never signed, and the list, in one envelope). A circle not made yet ([circle] new,
 * [newName] its name) is made by that Save. A circle whose policy is an older form shares nothing until he saves it.
 */
// feature: circles.edit
class SusCircleController(context: Context, tdlib: Tdlib, private var circle: String, private val newName: String? = null) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikCircle

  init {
    // its Save signs the names of the topics it ticks that were never signed, with the list that adds them
    signsContours = true
  }
  override fun getName(): CharSequence = nameEdit ?: (if (isNew()) newName else circleName(circle)).orEmpty()

  /** What he changed and has not saved: each null while it is as the log has it. */
  private var nameEdit: String? = null
  private var urgentEdit: Boolean? = null
  /** The topics ticked, the facts of ticked topics unticked, the private facts ticked: null while as signed. */
  private var partsEdit: java.util.TreeSet<String>? = null
  private var offEdit: java.util.TreeSet<String>? = null
  private var onEdit: java.util.TreeSet<String>? = null
  private var peopleEdit: List<String>? = null
  /** The Blocked marker switched and not saved yet. */
  private var blockedEdit: Boolean? = null

  private fun isNew(): Boolean = SusCirclesStore.log(context())?.circles()?.contains(circle) != true

  private fun forget() {
    nameEdit = null
    urgentEdit = null
    partsEdit = null
    offEdit = null
    onEdit = null
    peopleEdit = null
    blockedEdit = null
  }

  /** The choice on screen: as signed with his edits over it; blocking as signed stays Blocked until he switches the marker off. */
  internal fun facts(log: CircleLog): FactTicks {
    val signed = if (isNew()) FactTicks.none() else FactTicks.of(log, circle)
    if (blockedEdit ?: signed.blocked) return FactTicks.blockedOnes()
    val base = if (signed.blocked) FactTicks.none() else signed
    return base.with(partsEdit ?: base.parts, offEdit ?: base.off, onEdit ?: base.on)
  }

  /** The Blocked marker as [Save.formUrgent] reads it. */
  private fun choice(log: CircleLog): Ticks.Choice = Ticks.Choice(null, null, facts(log).blocked)

  /** A topic's switch: on, every fact of it is in but those he unticks and the private ones he does not tick. */
  internal fun setTopic(log: CircleLog, topic: String, on: Boolean) {
    val f = facts(log)
    if (f.blocked) return
    // granted only under its signed name, or one this Save signs (the topic's name as Memory has it)
    if (on && !contourSigned(topic) && contourHint(answer, topic) == null) return UI.showToast(w("name.unsigned") ?: cw.get("card.unverified_name").orEmpty(), Toast.LENGTH_LONG)
    partsEdit = java.util.TreeSet(f.parts).also { if (on) it.add(topic) else it.remove(topic) }
    rebuild()
  }

  /** One fact ticked or unticked in a ticked topic: a private one goes on its own list, any other off the list of those left out. */
  internal fun setFact(log: CircleLog, ref: String, isPrivate: Boolean, on: Boolean) {
    val f = facts(log)
    if (isPrivate) onEdit = java.util.TreeSet(f.on).also { if (on) it.add(ref) else it.remove(ref) }
    else offEdit = java.util.TreeSet(f.off).also { if (on) it.remove(ref) else it.add(ref) }
    rebuild()
  }

  private fun people(log: CircleLog): List<String> = peopleEdit ?: if (isNew()) emptyList() else log.members(circle)
  /** "Tell me right away" as shown and saved ([Save.formUrgent]): off on Blocked, and off when a block ends unless he switches it on. */
  private fun urgent(log: CircleLog): Boolean = Save.formUrgent(log, circle, isNew(), urgentEdit, choice(log))
  private fun name(log: CircleLog): String? = nameEdit ?: if (isNew()) newName else log.circleName(circle)

  /** The one Save, or null when nothing would change. */
  private fun pending(log: CircleLog): Save? = runCatching {
    Save.circleFacts(log, circle, isNew(), nameEdit ?: if (isNew()) newName else null, urgent(log), facts(log), peopleEdit, contourNames(answer?.optJSONArray("contours")))
  }.getOrNull()

  private val lang: String get() = cw.lang

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val a = answer ?: return@buildList
    val log = SusCirclesStore.log(context())?.takeIf { it.verified() } ?: return@buildList
    banners()
    val facts = facts(log)
    val choice = choice(log)
    // marked Blocked: anyone on it gets nothing from any circle, their other circles too (sender.blocked_by). Said
    // plainly, first on the page. A circle with nothing ticked and no marker only shares nothing (said calmly below).
    // An old form that shares nothing was never marked: it blocks because it was saved so, and it says why, so he
    // chooses: keep it Blocked, or switch it off and it only shares nothing (PROTOCOL §4)
    val oldBlock = blockedEdit == null && !isNew() && log.policyOp(circle) == "policy.set" && log.blocks(circle)
    if (choice.blocked) said(if (oldBlock) "circle.blocks.old" else "circle.blocks")?.let {
      addCard(listOf(note(R.id.btn_suslikCircleBlocks, it, SusTextBlock.Tone.BAD, wide = true)))
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    }
    // saved before the registry: the levels below are its read-back, which a Save signs in the registry's form
    if (!isNew() && log.oldForm(circle) && !oldBlock) text(w("circle.oldForm"))
    // its name first, then what it shares, then its people, then how he hears of them (design: the form's order)
    addCard(listOfNotNull(w("name")?.let { row(R.id.btn_suslikCircleName, R.drawable.baseline_label_24, it, name(log), SusMemoryRows.BLUE) }))
    if (!choice.blocked) topics(a, log, facts)
    // the Blocked marker, the end of what it shares: on, it shares nothing and blocks everyone on it
    Ticks.word(lang, "circle.blocked")?.let { b ->
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOf(toggle(R.id.btn_suslikCircleBlocked, R.drawable.baseline_block_24, b, Toggle(choice.blocked, SusMemoryRows.RED))))
      if (!choice.blocked) text(said("circle.blocked.hint"))
    }
    // the people, each in other circles too saying so: they get what each of their circles shares
    w("members")?.let { addHeader(it) }
    val ppl = people(log)
    val also = Save.alsoIn(log, circle, ppl)
    addCard(ppl.map { p ->
      row(R.id.btn_suslikCircleMember, R.drawable.baseline_person_24, personName(p),
        // this circle Blocked: the note on top says what they get (nothing), never "gets what each circle shares";
        // on another circle marked Blocked: they get nothing from this circle either
        if (choice.blocked) null
        else log.blockedBy(p).filter { it != circle }.takeIf { it.isNotEmpty() }?.let { b -> said("person.blocked", "circles" to b.joinToString(", ") { circleName(it).orEmpty() }) }
          ?: also[p]?.let { cs -> said("circle.alsoIn", "circles" to cs.joinToString(", ") { circleName(it).orEmpty() }) }, SusMemoryRows.PURPLE, p)
    } + listOfNotNull(said("members.edit")?.let { button(R.id.btn_suslikCircleMembers, R.drawable.baseline_person_add_24, it) }))
    // a Blocked circle's people are never urgent (desk-core: none is, PROTOCOL §4): no switch that would do nothing;
    // marking it Blocked signs it off, and lifting the block leaves it off until he turns it on here
    if (!choice.blocked) w("urgent")?.let {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOf(toggle(R.id.btn_suslikCircleUrgent, R.drawable.baseline_notifications_24, it, Toggle(urgent(log), SusMemoryRows.AMBER))))
    }
    // one signed Save for all of it, there only while something would change. A Blocked circle signed with "Tell me
    // right away" on (by another app, or before rule S4) is saved with it off, and the switch is hidden here: the line
    // above Save says that is what it changes, or Save would stand there with nothing changed on screen (review of #81)
    if (mayApprove() && pending(log) != null) w("save")?.let {
      val urgentOff = Save.turnsUrgentOffUnseen(log, circle, isNew(), urgentEdit, choice)
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOfNotNull(if (urgentOff) said("circle.urgentOff", "switch" to w("urgent").orEmpty())?.let { note(R.id.btn_suslikCircleUrgentOff, it) } else null,
        button(R.id.btn_suslikCircleSave, R.drawable.baseline_check_24, it, SusMemoryRows.GREEN)))
    }
    if (!isNew()) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOfNotNull(
        // a Blocked circle answers nothing automatically (its people get nothing): no switch to offer, a switch still on
        // as signed says nothing here either
        if (choice.blocked) null else w("autoSwitch")?.let { button(R.id.btn_suslikCircleAuto, R.drawable.baseline_flash_auto_24, it, SusMemoryRows.PURPLE) },
        w("delete")?.let { button(R.id.btn_suslikCircleDelete, R.drawable.baseline_delete_24, it, SusMemoryRows.RED) },
      ))
    }
  }

  /**
   * What Suslik may answer from: how many facts and topics he has, then each topic with its switch and how many facts it
   * has (the server's `parts_count`), most first. A tap on its switch ticks it; a tap on the row opens its facts.
   */
  private fun MutableList<ListItem>.topics(a: JSONObject, log: CircleLog, f: FactTicks) {
    val counts = a.optJSONObject("parts_count")
    val ids = topicIds(a, log).sortedByDescending { counts?.optLong(it) ?: 0L }
    said("circle.facts.title")?.let { addHeader(it) }
    val total = ids.sumOf { counts?.optLong(it) ?: 0L }
    listOfNotNull(grouped("circle.facts.count", total), grouped("circle.topics.count", ids.size.toLong())).joinToString(" · ").ifEmpty { null }?.let { text(it) }
    // nothing ticked yet: the calm line
    if (!f.sharesAny()) said("circle.empty")?.let { text(it) }
    if (ids.isEmpty()) return
    addCard(ids.map { id ->
      topicRow(R.id.btn_suslikCircleTopic, R.drawable.baseline_label_24, contourName(id, contourHint(a, id)), grouped("circle.facts.count", counts?.optLong(id) ?: 0L),
        Toggle(id in f.parts, SusMemoryRows.GREEN, id))
    })
  }

  /** His topics: the parts the server lists and those his log signs, never a deleted or never-shared one. */
  private fun topicIds(a: JSONObject, log: CircleLog): List<String> {
    val out = LinkedHashSet<String>()
    val listed = a.optJSONArray("contours")
    for (i in 0 until (listed?.length() ?: 0)) listed?.optJSONObject(i)?.takeIf { !it.optBoolean("never_out") && !it.optBoolean("deleted") }?.optString("id")
      ?.takeIf { it.startsWith(Ticks.PART_PREFIX) }?.let { out += it }
    for ((id, c) in log.contours()) if (id.startsWith(Ticks.PART_PREFIX) && c["deleted"] != true && c["never_out"] != true) out += id
    // one signed as never shared is never offered, whatever the server lists
    return out.filter { log.contours()[it]?.get("never_out") != true && log.contours()[it]?.get("deleted") != true }
  }

  override fun toggled(item: ListItem) {
    val log = SusCirclesStore.log(context()) ?: return
    if (item.id == R.id.btn_suslikCircleTopic) (payload(item) as? String)?.let { setTopic(log, it, it !in facts(log).parts) }
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    val log = SusCirclesStore.log(context()) ?: return
    when (v.id) {
      R.id.btn_suslikCircleName -> ask(w("name") ?: return, name(log).orEmpty(), needed = true) { typed ->
        if (typed.isEmpty()) return@ask false
        nameEdit = typed
        retitle()
        rebuild()
        true
      }
      R.id.btn_suslikCircleUrgent -> { urgentEdit = !urgent(log); rebuild() }
      R.id.btn_suslikCircleBlocked -> { blockedEdit = !choice(log).blocked; rebuild() }
      R.id.btn_suslikCircleTopic -> (payload(item) as? String)?.let { t -> navigateTo(SusCircleFactsController(context(), tdlib, this, t)) }
      R.id.btn_suslikCircleMembers -> members()
      R.id.btn_suslikCircleMember -> (payload(item) as? String)?.let { navigateTo(SusAskerController(context(), tdlib, it)) }
      R.id.btn_suslikCircleSave -> saveForm(log)
      R.id.btn_suslikCircleAuto -> navigateTo(SusCircleAutoController(context(), tdlib, circle))
      R.id.btn_suslikCircleDelete -> confirm(circleName(circle).orEmpty(), w("delete") ?: return, R.drawable.baseline_delete_24) {
        save(w("delete") ?: "", Save.deleteCircle(log, circle)) { navigateBack() }
      }
    }
  }

  /**
   * Who is in this circle, ticked in Telegram X's own sheet; someone in other circles stays there too, and someone on
   * this list the sheet does not show stays on it ([Save.picked], rule S5).
   */
  internal fun members() {
    val log = SusCirclesStore.log(context()) ?: return
    val all = log.people()
    val ticked = people(log)
    pickMany(w("members") ?: return, all.map { personName(it) }, all.map { it in ticked }) { chosen ->
      peopleEdit = Save.picked(all, ticked, chosen)
      rebuild()
    }
  }

  /** The demo's capture of the fact list of this circle's first ticked topic, once the page has its answer. False until then. */
  internal fun demoOpenFacts(): Boolean {
    val log = SusCirclesStore.log(context())?.takeIf { it.verified() } ?: return false
    val t = facts(log).parts.firstOrNull() ?: return false
    if (answer == null) return false
    navigateTo(SusCircleFactsController(context(), tdlib, this, t))
    return true
  }

  /**
   * The demo's captures of the signing sheet: the Blocked switch set to [blocked] (null: as signed) and Save tapped,
   * once the page has its answer. False until then.
   */
  internal fun demoSign(blocked: Boolean?, people: List<String>? = null): Boolean {
    val log = SusCirclesStore.log(context())?.takeIf { it.verified() } ?: return false
    if (answer == null) return false
    if (blocked != null) blockedEdit = blocked
    if (people != null) peopleEdit = people
    rebuild()
    saveForm(log)
    return true
  }

  private fun saveForm(log: CircleLog) {
    val s = pending(log) ?: return rebuild()
    save(w("save") ?: "", s) {
      forget()
      load()
    }
  }

  override fun load() {
    loadWithLog(Circles.TRUST_CIRCLES) {}
    loadContours()
  }

  /** The topic's name for the fact list's title. */
  internal fun topicName(topic: String): String = contourName(topic, contourHint(answer, topic))
}

/**
 * Phase 3: "Answer automatically" for one circle (§7.2, §19): a switch per kind of question, off by default, only for
 * template intents (quote intents can never be switched on). Beside each, the server's line with the recommendation
 * ("≥ 20 unedited sends in a row", never a lock), and above them the server's explanation of what an automatic answer
 * tells the asker. Switching off also goes on the direct path.
 */
// feature: circles.edit
class SusCircleAutoController(context: Context, tdlib: Tdlib, private val circle: String) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikCircleAuto

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val a = answer ?: return@buildList
    banners()
    text(a.optString("explainer"))
    val rows = a.optJSONArray("rows") ?: return@buildList
    addCard((0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.flatMap { r ->
      val allowed = r.optBoolean("allowed")
      listOf(toggle(R.id.btn_suslikCircleAutoRow, R.drawable.baseline_flash_auto_24, cw.intent(r.optString("intent")).orEmpty(),
        Toggle(r.optBoolean("on"), if (!allowed) SusMemoryRows.GREY else if (r.optBoolean("recommended")) SusMemoryRows.GREEN else SusMemoryRows.AMBER, r)),
        textBlock(R.id.btn_suslikCircleAutoLine, null, line(r, "line").orEmpty(), if (r.optBoolean("recommended")) w("autoRecommended") else null))
    })
    text(line(a, "text"))
  }

  override fun onClick(v: View) {
    if (v.id != R.id.btn_suslikCircleAutoRow) return
    val r = payload(v.tag as? ListItem) as? JSONObject ?: return
    if (!r.optBoolean("allowed")) return
    val log = SusCirclesStore.log(context()) ?: return
    val on = !r.optBoolean("on")
    save(w("save") ?: "", Save.auto(log, circle, r.optString("intent"), on))
  }

  override fun load() = loadWithLog(Circles.TRUST_CIRCLES + "/" + circle + "/auto") {}
}

/**
 * One topic's facts in a circle (the owner's reset of 2026-12-23): the topic's own switch on top, then its facts, newest
 * first, each a tick box, a page at a time (GET /api/v1/circles/parts/:ct/facts, More for the next). Ticked topic: every
 * fact is in but those he unticks; a fact the labeller flagged private starts unticked and is in only once he ticks it.
 * A topic that is off has its facts unticked, and a tap on one does nothing. What he changes stays on the circle's page
 * ([editor]) for its one Save.
 */
// feature: circles.edit
class SusCircleFactsController(context: Context, tdlib: Tdlib, private val editor: SusCircleController, private val topic: String) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikCircleFacts
  override fun getName(): CharSequence = editor.topicName(topic)

  /** One fact as the server lists it. */
  private class Fact(val ref: String, val text: String, val isPrivate: Boolean)

  private val facts = ArrayList<Fact>()
  private var cursor: String? = null
  private var more = false
  private var loading = false

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val log = SusCirclesStore.log(context())?.takeIf { it.verified() } ?: return@buildList
    val f = editor.facts(log)
    val on = topic in f.parts
    addCard(listOf(toggle(R.id.btn_suslikCircleTopic, R.drawable.baseline_label_24, editor.topicName(topic), Toggle(on, SusMemoryRows.GREEN))))
    if (facts.isEmpty()) return@buildList
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(facts.map { x -> tick(R.id.btn_suslikCircleFact, x.text, f.has(topic, x.ref, x.isPrivate)).setData(x) } +
      listOfNotNull(if (more) (w("more") ?: said("more"))?.let { button(R.id.btn_suslikCircleFactsMore, R.drawable.baseline_keyboard_arrow_down_24, it) } else null))
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem ?: return
    val log = SusCirclesStore.log(context()) ?: return
    when (v.id) {
      R.id.btn_suslikCircleTopic -> editor.setTopic(log, topic, topic !in editor.facts(log).parts)
      R.id.btn_suslikCircleFact -> (item.data as? Fact)?.let { x ->
        val f = editor.facts(log)
        if (topic in f.parts) editor.setFact(log, x.ref, x.isPrivate, !f.has(topic, x.ref, x.isPrivate))
      }
      R.id.btn_suslikCircleFactsMore -> page()
    }
    rebuild()
  }

  /** The next page of the topic's facts. */
  private fun page() {
    if (loading) return
    loading = true
    val q = cursor?.let { "?cursor=" + java.net.URLEncoder.encode(it, "UTF-8") }.orEmpty()
    api("GET", Circles.PARTS + "/" + topic + "/facts" + q, cache = false) { o ->
      loading = false
      answer = answer ?: o
      val items = o.optJSONArray("items")
      for (i in 0 until (items?.length() ?: 0)) items?.optJSONObject(i)?.let { x ->
        val ref = x.optString("ref")
        if (ref.isNotEmpty() && facts.none { it.ref == ref }) facts += Fact(ref, me.jagajaga.suslik.core.circles.AskText.foreign((x.opt("text") as? String).orEmpty()), x.optBoolean("private"))
      }
      more = o.optBoolean("more") && o.opt("cursor") is String
      cursor = o.opt("cursor") as? String
      rebuild()
    }
  }

  override fun load() {
    if (facts.isEmpty()) page()
  }
}

/** The facts Suslik's answer was written from ("From N facts"), as desk-core gave them under the draft it signed. */
// feature: asks.list
class SusAskQuotesController(context: Context, tdlib: Tdlib, private val title: String, private val quotes: List<String>) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikAskQuotes
  override fun getName(): CharSequence = title
  override val pageLoads: Boolean get() = false

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(quotes.map { textBlock(R.id.btn_suslikAsksQuotes, null, me.jagajaga.suslik.core.circles.AskText.foreign(it)) })
  }

  override fun onClick(v: View) {}
  override fun load() {}
}
