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
 * One circle (design 10, the owner's model of 2026-12-18): a circle is a set of his data and a set of people, and
 * circles are independent. The form shows its name, each kind of data that has one level (availability, whereabouts,
 * contact details) and each of his own parts with a switch (and what an on one shares, in the registry's words), and
 * its people, each also in another circle saying so ("Also in Work: gets what each circle shares"). Nothing
 * is signed while he changes things: one Save signs them all ([Save.circleForm]: the name, policy.set2 and the list in
 * one envelope). A circle not made yet ([circle] new, [newName] its name) is made by that Save. A circle saved in the
 * old form (policy.set) reads back into the registry's levels and says so until it is saved again.
 */
// feature: circles.edit
class SusCircleController(context: Context, tdlib: Tdlib, private var circle: String, private val newName: String? = null) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikCircle
  override fun getName(): CharSequence = nameEdit ?: (if (isNew()) newName else circleName(circle)).orEmpty()

  /** What he changed and has not saved: each null while it is as the log has it. */
  private var nameEdit: String? = null
  private var urgentEdit: Boolean? = null
  private val levelEdits = LinkedHashMap<String, Any>()
  private val partEdits = LinkedHashMap<String, Any>()
  private var peopleEdit: List<String>? = null
  /** The Blocked marker switched and not saved yet. */
  private var blockedEdit: Boolean? = null

  private fun isNew(): Boolean = SusCirclesStore.log(context())?.circles()?.contains(circle) != true

  private fun forget() {
    nameEdit = null
    urgentEdit = null
    levelEdits.clear()
    partEdits.clear()
    peopleEdit = null
    blockedEdit = null
  }

  /** The choice on screen ([Save.formChoice]: blocking as signed stays Blocked until he switches the marker off). */
  private fun choice(log: CircleLog): Ticks.Choice = Save.formChoice(log, circle, isNew(), blockedEdit, levelEdits, partEdits)

  private fun people(log: CircleLog): List<String> = peopleEdit ?: if (isNew()) emptyList() else log.members(circle)
  /** "Tell me right away" as shown and saved ([Save.formUrgent]): off on Blocked, and off when a block ends unless he switches it on. */
  private fun urgent(log: CircleLog): Boolean = Save.formUrgent(log, circle, isNew(), urgentEdit, choice(log))
  private fun name(log: CircleLog): String? = nameEdit ?: if (isNew()) newName else log.circleName(circle)

  /** The one Save, or null when nothing would change. */
  private fun pending(log: CircleLog): Save? = runCatching {
    Save.circleForm(log, circle, isNew(), nameEdit ?: if (isNew()) newName else null, urgent(log), choice(log), peopleEdit)
  }.getOrNull()

  private val lang: String get() = cw.lang

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val a = answer ?: return@buildList
    val log = SusCirclesStore.log(context())?.takeIf { it.verified() } ?: return@buildList
    banners()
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
    if (!choice.blocked) shares(a, log, choice)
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
   * What it shares: each kind of data with one level for the whole circle, then his own parts, each a switch; an on one
   * says what of it is shared, in the registry's words. A kind switched on signs its most detailed level the server keeps
   * to ([Save.kindSwitched]); off it signs "ask", which shares none of it. A kind the server keeps no level of yet has no
   * switch (one would do nothing): it says so. No level is ever listed to pick. Nothing on yet: a calm line.
   */
  private fun MutableList<ListItem>.shares(a: JSONObject, log: CircleLog, choice: Ticks.Choice) {
    (w("yourData") ?: w("policy"))?.let { addHeader(it) }
    if (!choice.sharesAny()) said("circle.empty")?.let { text(it) }
    addCard(Ticks.kinds("kind").flatMap { k ->
      val title = Ticks.kindWord(lang, k) ?: return@flatMap emptyList<ListItem>()
      val icon = KIND_ICONS[k] ?: R.drawable.baseline_help_outline_24
      val v = choice.levels[k] ?: Ticks.ASK
      if (!Ticks.on(v) && !Ticks.on(Ticks.kindOn(k))) return@flatMap listOf(row(R.id.btn_suslikCircleKindNotYet, icon, title, Ticks.word(lang, "level.notYet"), SusMemoryRows.GREY, k))
      listOfNotNull(toggle(R.id.btn_suslikCircleKind, icon, title, Toggle(Ticks.on(v), SusMemoryRows.GREEN, k)),
        if (Ticks.on(v)) Ticks.levelWord(lang, k, v)?.let { note(R.id.btn_suslikCircleKindNote, it, payload = k) } else null)
    })
    val contours = log.contours()
    val parts = ArrayList<ListItem>()
    for ((id, c) in contours) {
      if (c["deleted"] == true) continue
      val label = contourName(id, contourHint(a, id))
      if (c["never_out"] == true) {
        parts += row(R.id.btn_suslikCircleNever, R.drawable.baseline_lock_24, label, Ticks.word(lang, "never.title"), SusMemoryRows.GREY, id)
        continue
      }
      val v = choice.parts[id]
      parts += toggle(R.id.btn_suslikCirclePart, R.drawable.baseline_label_24, label, Toggle(Ticks.on(v), SusMemoryRows.GREEN, id))
      if (Ticks.on(v)) Ticks.levelWord(lang, Ticks.partKind(id, contours), v)?.let { parts += note(R.id.btn_suslikCirclePartNote, it, payload = id) }
    }
    if (parts.isNotEmpty()) {
      Ticks.word(lang, "parts.title")?.let { addHeader(it) }
      addCard(parts)
      text(Ticks.word(lang, "part.new"))
    }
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
      R.id.btn_suslikCircleKind -> (payload(item) as? String)?.let { k ->
        levelEdits[k] = Save.kindSwitched(choice(log), k)
        rebuild()
      }
      R.id.btn_suslikCircleKindNotYet -> Ticks.word(lang, "level.notYet")?.let { UI.showToast(it, Toast.LENGTH_SHORT) }
      R.id.btn_suslikCirclePart -> (payload(item) as? String)?.let { p ->
        val on = Ticks.on(choice(log).parts[p])
        // granted only under its signed name; taken away whatever it is called
        if (!on && !contourSigned(p)) return UI.showToast(w("name.unsigned") ?: cw.get("card.unverified_name").orEmpty(), Toast.LENGTH_LONG)
        partEdits[p] = if (on) Ticks.OFF else (log.ticks(circle).parts[p]?.takeIf { Ticks.on(it) } ?: Ticks.partOn(p, log.contours()))
        rebuild()
      }
      R.id.btn_suslikCircleNever -> Ticks.word(lang, "never.title")?.let { UI.showToast(it, Toast.LENGTH_SHORT) }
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

  /** The demo's capture of a kind's switch tapped (Availability on a new circle), once the page has its answer. False until then. */
  internal fun demoSwitchKind(k: String): Boolean {
    val log = SusCirclesStore.log(context())?.takeIf { it.verified() } ?: return false
    if (answer == null) return false
    levelEdits[k] = Save.kindSwitched(choice(log), k)
    rebuild()
    return true
  }

  /**
   * The demo's capture of a found part ticked (its switch tapped on, as [onClick] does it: only under its signed name),
   * brought to the top of the page; false until the page has its answer and the part its row.
   */
  internal fun demoTickPart(p: String): Boolean {
    val log = SusCirclesStore.log(context())?.takeIf { it.verified() } ?: return false
    if (answer == null || !contourSigned(p)) return false
    partEdits[p] = Ticks.partOn(p, log.contours())
    rebuild()
    val i = adapter.items.indexOfFirst { it.id == R.id.btn_suslikCirclePart && payload(it) == p }
    if (i < 0) return false
    (getRecyclerView().layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)?.scrollToPositionWithOffset(i, org.thunderdog.challegram.tool.Screen.dp(96f))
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

  companion object {
    /** Each kind of data's icon, as Memory draws them. */
    private val KIND_ICONS = mapOf(
      "availability" to R.drawable.baseline_access_time_24,
      "whereabouts" to R.drawable.baseline_flight_24,
      "contact" to R.drawable.baseline_person_24,
    )
  }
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
