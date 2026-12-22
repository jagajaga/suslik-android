/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.When
import me.jagajaga.suslik.core.circles.CircleLog
import me.jagajaga.suslik.core.circles.Circles
import me.jagajaga.suslik.core.circles.OwnerHome
import me.jagajaga.suslik.core.circles.Proto
import me.jagajaga.suslik.core.circles.Save
import me.jagajaga.suslik.core.circles.SetUp
import me.jagajaga.suslik.core.circles.SettingsTimes
import me.jagajaga.suslik.core.circles.SignIns
import me.jagajaga.suslik.core.circles.Signing
import me.jagajaga.suslik.core.circles.Ticks
import me.jagajaga.suslik.memory.SusMemoryRows
import me.jagajaga.suslik.settings.SusDevicesController
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.ui.SusChipsView
import me.jagajaga.suslik.ui.SusTextBlock
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * Circles (docs/CIRCLES.md §15.1), in two parts ([Part]): before the genesis, either is the way to set circles up on
 * this device. Then [Part.CIRCLES], the Circles hub's Circles tab, is the circles (each with its members and its policy
 * in the app's own words) and New circle; [Part.SETTINGS], Circles settings behind the hub's gear (design 16), is how
 * people see him (his name and home time zone), the people who can ask and "Invite someone", when Suslik tells him (the
 * daily summary's times and the quiet hours, set with time pickers), his calendars, safety (the devices that approve
 * answers, the recovery code, made new on the devices' page) and Pause all answers, asked first. Trips are in Memory ▸ Travel
 * ([SusTravelController]). Each Save is one signed change (POST /api/v1/circles/changes).
 */
// feature: circles.edit, circles.settings, circles.calendars, circles.stop_all, askers.list, approvers.manage
class SusCirclesController(context: Context, tdlib: Tdlib, private var demoOpen: String? = null, private val part: Part = Part.SETTINGS) : SusOwnerPage(context, tdlib) {
  /** Which half of circles the page is: the hub's Circles tab, or Circles settings. */
  enum class Part { CIRCLES, SETTINGS }

  override fun getId(): Int = R.id.controller_suslikCircles

  /**
   * The set-up page standing on its own (not the hub's Circles tab): once this phone has joined circles (set-up done,
   * or added as a device) he lands on the hub, its tabs and gear, not on this page alone.
   */
  override fun onFocus() {
    super.onFocus()
    // after the navigation that focused it has finished: onFocus runs inside it, which clears its views after (a
    // navigation started from here crashed in its first frame, coming back from the set-up's last step)
    if (part == Part.CIRCLES && parentOrSelf === this && SusCirclesStore.joined(context())) UI.post {
      if (!isDestroyed && SusCirclesStore.joined(context())) SusCirclesHubController.replace(this)
    }
  }

  private var state: JSONObject? = null
  /** Before circles is set up: the genesis answer, which says whether the one tap is open ([oneTap]). */
  private var genesis: JSONObject? = null
  private var settings: JSONObject? = null
  private var circles: JSONObject? = null

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val st = state ?: return@buildList
    val log = SusCirclesStore.log(context())
    if (!setUp() || log == null) {
      if (oneTap()) start() else {
        text(line(st, "text"))
        w("enrol")?.let { addCard(listOf(button(R.id.btn_suslikCirclesEnrol, R.drawable.baseline_vpn_key_24, it, SusMemoryRows.GREEN))) }
      }
      return@buildList
    }
    banners()
    lostDevices(log)
    if (part == Part.CIRCLES) {
      addDevice()
      // the parts Suslik found, waiting for his one Confirm: on top, as the one thing to do before a circle can have them
      contourNames(circles?.optJSONArray("contours"))
      circlesList(log)
      proposalCards(log)
      partKinds(log)
      return@buildList
    }
    lateJobs(st.optJSONArray("jobs"))
    contourNames(circles?.optJSONArray("contours"))
    // no intro line (design 16): the server's text.settings names the old page's rows ("the words answers use"); the
    // group headers say what each part is
    addDevice()
    val s = settings
    // how people see you (design 16): the name and home zone every answer is written with; amber until he signed one
    val name = log.ownerName()
    val home = OwnerHome.zone(log)
    val seeYou = listOfNotNull(
      w("displayName")?.let { said("settings.name")?.let { label -> row(R.id.btn_suslikCirclesName, R.drawable.baseline_person_24, label, name ?: w("displayName.unset"), if (name == null) SusMemoryRows.AMBER else SusMemoryRows.BLUE) } },
      w("homeTimeZone")?.let { said("settings.zone")?.let { label -> row(R.id.btn_suslikCirclesHome, R.drawable.baseline_public_24, label, home?.let { z -> Zones.line(z, cw.lang) } ?: w("homeTimeZone.unset"), if (home == null) SusMemoryRows.AMBER else SusMemoryRows.BLUE) } },
    )
    if (seeYou.isNotEmpty()) {
      said("settings.seeYou")?.let { addHeader(it) }
      addCard(seeYou)
    }
    // who can ask you: every group of the page under its own heading (design 16)
    said("settings.people")?.let { addHeader(it) } ?: add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOfNotNull(
      w("people")?.let { row(R.id.btn_suslikCirclesPeople, R.drawable.baseline_group_24, it, peopleLine(log.people()), SusMemoryRows.PURPLE) },
      w("inviteNew")?.let { button(R.id.btn_suslikCirclesInvite, R.drawable.baseline_person_add_24, it, SusMemoryRows.GREEN) },
    ))
    if (s != null) {
      // when Suslik tells you: the daily summary's times and the quiet hours, set with the time pickers, in his home zone
      val tells = listOfNotNull(
        w("digestTimes")?.let { said("settings.summary")?.let { label -> row(R.id.btn_suslikCirclesDigest, R.drawable.baseline_access_time_24, label, summaryLine(s), SusMemoryRows.GREEN) } },
        w("quietHours")?.let { label -> row(R.id.btn_suslikCirclesQuiet, R.drawable.baseline_notifications_paused_24, label, quietLine(s), SusMemoryRows.GREEN) },
      )
      if (tells.isNotEmpty()) {
        said("settings.tells")?.let { addHeader(it) }
        addCard(tells)
        // the times are kept in his home zone (API.md): said only when the phone is elsewhere, where they would read wrong
        home?.takeIf { it != java.util.TimeZone.getDefault().id }?.let { z -> said("settings.timesZone", "zone" to Zones.line(z, cw.lang))?.let { text(it) } }
      }
      // the calendars he said are his; none read yet: said as text, nothing to tap
      val cals = s.optJSONArray("calendars")
      w("calendars")?.let { label ->
        val lines = (0 until (cals?.length() ?: 0)).mapNotNull { line(cals?.optJSONObject(it), "line") }.joinToString("\n")
        if (lines.isNotEmpty()) row(R.id.btn_suslikCirclesCalendars, R.drawable.baseline_today_24, label, lines, SusMemoryRows.GREEN)
        else w("empty.calendars")?.let { textBlock(R.id.btn_suslikCirclesCalendarsNone, label, it) }
      }?.let { calendars ->
        said("settings.calendars")?.let { addHeader(it) } ?: add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
        addCard(listOf(calendars))
      }
      // invite links can't be made: the only time the asker address is worth a word
      s.optJSONObject("asker_host")?.takeIf { it.isNull("name") }?.let { h -> text(hostLine(h), true) }
    }
    // safety: the devices that approve answers, and the recovery code (New recovery code is on the devices' page, the
    // set-up's own code page: one place makes a code)
    val safety = listOfNotNull(
      w("approvers")?.let { said("settings.devices")?.let { label -> row(R.id.btn_suslikCirclesApprovers, R.drawable.baseline_smartphone_24, label, log.state().validKeys().keys.mapNotNull { k -> log.approverName(k) }.joinToString(", "), SusMemoryRows.PURPLE) } },
      w("recoveryCode")?.let { label -> row(R.id.btn_suslikCirclesRecovery, R.drawable.baseline_vpn_key_24, label, said("settings.recovery.line"), SusMemoryRows.AMBER) },
    )
    if (safety.isNotEmpty()) {
      said("settings.safety")?.let { addHeader(it) }
      addCard(safety)
    }
    // the set-up number, his own pin's (API.md: Settings shows it, the server's status prints the same): on the app path
    // what the terminal's number was at set-up, to compare whenever he likes
    SusCirclesStore.pinned(context())?.let { Proto.shortFingerprint(it) }?.let { n ->
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOfNotNull(textBlock(R.id.btn_suslikCirclesSetUpNumber, said("setupNumber"), n, said("setupNumber.note"), wide = true, style = SusTextBlock.Style.CODE),
        copyRow(n, secret = false)))
    }
    // Pause all answers (stop.all): a narrowing, so it also goes straight to the asker page; asked first. While one
    // holds, Resume answers here, as on the card every page has on top
    val pause = if (!SusCirclesStore.stopHolds(context())) w("stopAll")?.let { t -> row(R.id.btn_suslikCirclesStopAll, R.drawable.baseline_pause_24, t, said("pause.line"), SusMemoryRows.RED) }
      else w("liftStop")?.takeIf { mayApprove() && SusCirclesStore.outbox(context())?.stopping() != true }
        ?.let { t -> row(R.id.btn_suslikCirclesResume, R.drawable.baseline_play_circle_filled_24_white, t, said("pause.resume.line"), SusMemoryRows.GREEN) }
    if (pause != null) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOf(pause))
    }
  }

  /**
   * Before circles is set up, on a server that takes the one-tap set-up (suslik#248: the genesis answer's `path` is
   * "app" and it waits, in the form this app makes): design 02. What circles are, as three paragraphs in one card, the
   * server's own line on what turning it on trusts (API.md: shown before anything else), and the one tap.
   */
  private fun MutableList<ListItem>.start() {
    val g = genesis ?: return
    said("start.title")?.let { addHeader(it) }
    text(said("start.text"))
    addCard(listOf("start.circles" to "start.circles.text", "start.levels" to "start.levels.text", "start.send" to "start.send.text").mapNotNull { (k, note) ->
      said(k)?.let { textBlock(R.id.btn_suslikCirclesStart, null, it, said(note), wide = true, style = SusTextBlock.Style.HEADING) }
    })
    text(said("start.oneTap"))
    text(line(g, "text"))
    said("start.turnOn")?.let { addCard(listOf(button(R.id.btn_suslikCirclesTurnOn, R.drawable.baseline_forum_24, it, SusMemoryRows.GREEN))) }
  }

  /** The genesis answer says the one tap is open now (the start page's own [start]); else the set-up goes by the terminal. */
  private fun oneTap(): Boolean = genesis?.let { g -> SetUp.oneTap(g) } == true
  /**
   * The daily summary's times as one line ("9:00 and 19:00"), in the phone's 12/24-hour clock. "{a} and {b}" is filled
   * here, so it is read as a template: said() gives nothing for a word whose holes it does not fill.
   */
  private fun summaryLine(s: JSONObject): String? =
    SettingsTimes.line(SettingsTimes.summary(s.optJSONObject("digest")), When.local(), template("list.and") ?: cw.template("list.and") ?: return null)

  /** "22:00–8:00: notifications wait until 8:00", or that there are none. */
  private fun quietLine(s: JSONObject): String? = SettingsTimes.quiet(s.optJSONObject("quiet"))?.let { (from, to) ->
    said("settings.quiet.line", "from" to SettingsTimes.shown(from, When.local()), "to" to SettingsTimes.shown(to, When.local()))
  } ?: said("settings.quiet.off")

  /**
   * The circles (design 09, as sets): each by its signed name, what it shares (its kinds of data and its parts that are
   * on, in the registry's words, or that it shares nothing) and how many people are in it, by name; one saved in the
   * old form says so. Then New circle.
   */
  private fun MutableList<ListItem>.circlesList(log: CircleLog) {
    text(line(circles, "text"))
    val lang = cw.lang
    val contours = log.contours()
    val rows = ArrayList<ListItem>()
    for (c in log.circles()) {
      val tk = log.ticks(c)
      val shares = Ticks.kinds("kind").filter { Ticks.on(tk.levels[it]) }.mapNotNull { Ticks.kindWord(lang, it) } +
        tk.parts.filter { (p, v) -> Ticks.on(v) && Ticks.shareable(p, contours) }.keys.map { contourName(it, null) }
      val members = log.members(c)
      val who = peopleLine(members)
      val old = if (log.oldForm(c)) w("circle.oldForm") else null
      // a circle marked Blocked (or an old-form one that shares nothing): its people get nothing from any circle, in red;
      // one that only shares nothing yet says that, calmly
      val blocks = log.blocks(c)
      val what = if (blocks) said("circle.blocks.line") else shares.joinToString(", ").ifEmpty { said("circle.empty.line") }
      // on a circle that shares: who of its people another circle blocks (they get none of it)
      val stopped = if (blocks) null else Save.blocked(log, members).takeIf { it.isNotEmpty() }
        ?.let { b -> said("circle.blockedPeople.line", "people" to names(b)) }
      rows += row(R.id.btn_suslikCirclesCircle, R.drawable.baseline_group_24, circleName(c).orEmpty(), listOfNotNull(what, who, stopped, old).joinToString("\n"),
        if (blocks) SusMemoryRows.RED else if (old != null) SusMemoryRows.AMBER else SusMemoryRows.BLUE, c)
    }
    if (rows.isEmpty()) text(line(circles, "empty"))
    w("newCircle")?.takeIf { mayApprove() }?.let { rows += button(R.id.btn_suslikCirclesNew, R.drawable.baseline_add_24, it) }
    addCard(rows)
  }

  /** [people]'s names, capped visibly ([CircleWords.names], rule U7: the first ones and "and N more"). */
  private fun names(people: List<String>): String = cw.names(people.map { personName(it) })

  /** How many [people], then their names capped visibly ("5 people: Dana Kirsch, Ines Ortega and 3 more"); none: "0 people". */
  private fun peopleLine(people: List<String>): String? =
    cw.counted("circle.count", people.size.toLong())?.let { n -> if (people.isEmpty()) n else n + ": " + names(people) }

  /** What GET …/trust-circles/proposals answered (suslik#273); null before it came, or from a server without it. */
  private var proposals: JSONObject? = null

  /**
   * The circles Suslik proposes from his data (one per job, hobby and family group it found), under the registry's
   * heading: each as a card with its name (his rename, else the part's), what it would share and why, in the registry's
   * words, the people his facts in that part name, and Add this circle, Rename, Delete. Nothing is shared until he adds
   * one, which signs exactly what the card says.
   */
  private fun MutableList<ListItem>.proposalCards(log: CircleLog) {
    val list = proposals?.optJSONArray("proposals") ?: return
    val lang = cw.lang
    val cards = (0 until list.length()).mapNotNull { list.optJSONObject(it) }.mapNotNull { p ->
      val part = p.optString("part")
      val partName = contourName(part, null)
      val name = proposalName(p, partName) ?: return@mapNotNull null
      val (people, left) = proposalPeople(log, p)
      // a row like the circles' own above it, what it shares under its name (a tap renames it, as a circle's Name row does)
      val rows = arrayListOf(row(R.id.btn_suslikCirclesProposal, R.drawable.baseline_group_add_24, name,
        (proposalLines(p, partName, people) + listOfNotNull(left.takeIf { it.isNotEmpty() }
          ?.let { b -> said("proposal.leftOut", "people" to names(b)) })).joinToString("\n").ifEmpty { null }, SusMemoryRows.GREEN, p))
      if (mayApprove()) {
        val chips = listOfNotNull(
          Ticks.word(lang, "proposal.accept")?.let { SusChipsView.Chip(R.drawable.baseline_check_24, it, primary = true) to { accept(p, name, people) } },
          Ticks.word(lang, "proposal.rename")?.let { SusChipsView.Chip(R.drawable.baseline_edit_24, it) to { renameProposal(p, name) } },
          Ticks.word(lang, "proposal.delete")?.let { SusChipsView.Chip(R.drawable.baseline_delete_24, it) to { deleteProposal(p, name) } },
        )
        rows += chipsRow(R.id.btn_suslikCirclesProposalChips, Chips(chips))
      }
      rows
    }
    if (cards.isEmpty()) return
    Ticks.word(lang, "proposal.title")?.let { addHeader(it) }
    for ((i, c) in cards.withIndex()) {
      if (i > 0) add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(c)
    }
  }

  /**
   * His parts and what each is (a job, a hobby, personal life, or not set), signed in his contours.set: Suslik proposes
   * a circle per job, hobby and family part, so a part that is not set gets none. A tap sets or changes it; the sheet
   * says it as its own line ("Rowing club: A hobby"). Never-shared and deleted parts are in no circle and are left out.
   */
  private fun MutableList<ListItem>.partKinds(log: CircleLog) {
    val contours = log.contours()
    val rows = contours.filter { (id, c) -> c["deleted"] != true && c["never_out"] != true && id.startsWith(Ticks.PART_PREFIX) }.map { (id, _) ->
      val kind = Ticks.partKind(id, contours)
      row(R.id.btn_suslikCirclesPart, R.drawable.baseline_label_24, contourName(id, contourHint(circles, id)),
        said(if (kind == null) "part.kind.none.line" else "part.kind.$kind"), if (kind == null) SusMemoryRows.GREY else SusMemoryRows.GREEN, id)
    }
    if (rows.isEmpty()) return
    Ticks.word(cw.lang, "parts.title")?.let { addHeader(it) } ?: add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(rows)
  }

  /** What a part is, picked from the registry's part kinds or Not set, and signed as contours.set ([Save.contourKind]). */
  private fun pickKind(log: CircleLog, part: String) {
    if (!contourSigned(part)) return UI.showToast(said("part.kind.unsigned").orEmpty(), android.widget.Toast.LENGTH_LONG)
    val kinds: List<String?> = Ticks.kinds("part") + listOf(null)
    val labels = kinds.map { said(if (it == null) "part.kind.none" else "part.kind.$it").orEmpty() }
    val now = kinds.indexOf(Ticks.partKind(part, log.contours()))
    pickOne(said("part.kind") ?: return, labels, now) { i ->
      val s = try { Save.contourKind(log, part, kinds[i]) } catch (e: IllegalArgumentException) { return@pickOne SusCirclesStore.sayRefused(context(), e) } ?: return@pickOne
      save(said("part.kind").orEmpty(), s) { load() }
    }
  }

  /**
   * A proposal in short lines, the registry's words filled from its ticks: what it shares (each kind that is on at its
   * level, then each part at its level: [Ticks.shares]), what it asks him first (each kind at Ask me), and the people it suggests. A registry
   * without those words (before suslik's proposal.shares) says it in its older sentence.
   */
  private fun proposalLines(p: JSONObject, partName: String, people: List<String>): List<String> {
    val lang = cw.lang
    val ticks = Ticks.choiceOf(p.optJSONObject("ticks"))
    val suggested = names(people)
    if (ticks != null && Ticks.word(lang, "proposal.shares", "what", "") != null) {
      // each part with its level, as the sheet that adds it says it ("Rowing club: What you marked, …")
      val shares = Ticks.shares(lang, ticks, SusCirclesStore.log(context())?.contours().orEmpty()) { contourName(it, contourHint(circles, it)) }
      val asks = Ticks.kinds("kind").filter { !Ticks.on(ticks.levels[it]) }.mapNotNull { Ticks.kindWord(lang, it) }
      return shares + listOfNotNull(
        asks.takeIf { it.isNotEmpty() }?.let { Ticks.word(lang, "proposal.asksFirst", "what", it.joinToString(", ")) },
        suggested.takeIf { it.isNotEmpty() }?.let { Ticks.word(lang, "proposal.people", "people", it) },
      )
    }
    val why = p.optJSONObject("why")?.optString("key")?.let { Ticks.word(lang, it, "part", partName) }
    val named = if (people.isEmpty()) null else Ticks.word(lang, "proposal.people.why", "part", partName)?.let { "$it: $suggested" }
    return listOfNotNull(why, named)
  }

  /**
   * The people a proposal names that he knows, and of them those a circle blocks: they are left out, and the card says
   * so (desk-core refuses them, 409 blocked_member).
   */
  private fun proposalPeople(log: CircleLog, p: JSONObject): Pair<List<String>, List<String>> {
    val named = p.optJSONArray("people")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("id") }.filter { it in log.people() } }.orEmpty()
    val left = Save.blocked(log, named)
    return (named - left.toSet()) to left
  }

  /** A proposal's name: his rename, else the registry's word for its kind with the part's name in it. */
  private fun proposalName(p: JSONObject, partName: String): String? {
    val n = p.optJSONObject("name") ?: return null
    return (n.opt("text") as? String)?.takeIf { it.isNotBlank() } ?: Ticks.word(cw.lang, n.optString("key"), "part", partName)
  }

  /** "Add this circle": a new circle under the shown name, exactly the proposal's ticks, and the people it named. */
  private fun accept(p: JSONObject, name: String, people: List<String>) {
    val log = SusCirclesStore.log(context()) ?: return
    val ticks = Ticks.choiceOf(p.optJSONObject("ticks")) ?: return
    val s = try { Save.acceptProposal(log, p.optString("id"), Circles.newId("tc_"), name, ticks, people) } catch (e: RuntimeException) {
      return SusCirclesStore.sayRefused(context(), e)
    }
    save(Ticks.word(cw.lang, "proposal.accept") ?: name, s, needsServer = true)
  }

  /** Rename and Delete sign nothing: nothing is shared by a proposal. */
  private fun renameProposal(p: JSONObject, name: String) {
    ask(Ticks.word(cw.lang, "proposal.rename") ?: return, name, needed = true) { typed ->
      if (typed.isEmpty()) return@ask false
      proposalPost(p, "rename", JSONObject().put("name", typed).toString())
      true
    }
  }

  private fun deleteProposal(p: JSONObject, name: String) {
    confirm(name, Ticks.word(cw.lang, "proposal.delete") ?: return, R.drawable.baseline_delete_24) { proposalPost(p, "delete", "{}") }
  }

  private fun proposalPost(p: JSONObject, what: String, body: String) {
    SusCirclesStore.send(tdlib, "POST", Circles.TRUST_CIRCLES + "/proposals/" + p.optString("id") + "/" + what, body, null) { _, e ->
      if (isDestroyed) return@send
      if (e != null) refusedWrite(e) else loadProposals()
    }
  }

  private fun loadProposals() {
    if (part != Part.CIRCLES) return
    SusCirclesStore.send(tdlib, "GET", Circles.TRUST_CIRCLES + "/proposals", null, null) { json, _ ->
      if (isDestroyed) return@send
      proposals = json?.let { runCatching { JSONObject(it) }.getOrNull() }
      rebuild()
    }
  }

  /** This phone is no approver (no key, the old one stopped working, or it was removed): it can be added from here. */
  private fun MutableList<ListItem>.addDevice() {
    if (SusCirclesStore.deviceState(context()) in setOf(CircleLog.DeviceState.NOT_APPROVER, CircleLog.DeviceState.REVOKED)) w("addDevice")?.let { addCard(listOf(button(R.id.btn_suslikCirclesEnrol, R.drawable.baseline_vpn_key_24, it, SusMemoryRows.GREEN))) }
  }

  /**
   * The server's scheduled jobs that have not finished for too long, each in the server's words: answers may wait for
   * one. Said as text in one card (nothing to tap: there is nothing he can do about a job here).
   */
  private fun MutableList<ListItem>.lateJobs(jobs: org.json.JSONArray?) {
    val late = (0 until (jobs?.length() ?: 0)).mapNotNull { jobs?.optJSONObject(it) }.filter { it.optString("state") == "late" }
    if (late.isEmpty()) return
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(late.map { textBlock(R.id.btn_suslikCirclesLate, null, it.optString("name"), line(it, "line"), noteTone = SusTextBlock.Tone.BAD) })
  }

  /** Another device than this one is signed in, by the server's list: asked for only when there is a lost device to ask about. */
  private var othersSignedIn = false

  /** A device his recovery code removed is the lost one, and may still be signed in: said until he goes to sign it out, or hides it. */
  private fun MutableList<ListItem>.lostDevices(log: CircleLog) {
    val lost = if (othersSignedIn && mayApprove()) SusCirclesStore.lostDevices(context()) else emptyList()
    if (lost.isEmpty()) return
    val answered = { SusCirclesStore.signOutAsked(context(), lost); rebuild() }
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOf(
      textBlock(R.id.btn_suslikCirclesLost, null, said("device.signOutRemoved").orEmpty(), lost.mapNotNull { log.approverName(it) }.joinToString(", ").ifEmpty { null }),
      chipsRow(R.id.btn_suslikCirclesLostChips, Chips(listOf(
        SusChipsView.Chip(R.drawable.baseline_devices_other_24, said("device.signOutChoose").orEmpty()) to { answered(); navigateTo(SusDevicesController(context(), tdlib)) },
        SusChipsView.Chip(R.drawable.baseline_close_24, said("device.signOutHide").orEmpty()) to { answered() },
      ))),
    ))
  }

  override fun logCame() {
    super.logCame()
    if (othersSignedIn || !mayApprove() || SusCirclesStore.lostDevices(context()).isEmpty()) return
    SusCirclesStore.send(tdlib, "GET", "/api/v1/devices", null, null) { json, _ ->
      othersSignedIn = SignIns.others(json)
      if (!isDestroyed && othersSignedIn) rebuild()
    }
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    val log = SusCirclesStore.log(context())
    when (v.id) {
      R.id.btn_suslikCirclesEnrol -> navigateTo(SusCirclesEnrolController(context(), tdlib))
      // the tap is his trust: the set-up starts on it, with the server's line about it on the page he tapped on
      R.id.btn_suslikCirclesTurnOn -> navigateTo(SusCirclesEnrolController(context(), tdlib, oneTap = true))
      R.id.btn_suslikCirclesCircle -> (payload(item) as? String)?.let { navigateTo(SusCircleController(context(), tdlib, it)) }
      R.id.btn_suslikCirclesPart -> (payload(item) as? String)?.let { p -> log?.let { pickKind(it, p) } }
      R.id.btn_suslikCirclesProposal -> (payload(item) as? JSONObject)?.takeIf { mayApprove() }?.let { p ->
        proposalName(p, contourName(p.optString("part"), null))?.let { renameProposal(p, it) }
      }
      // its name first; the form then makes it with its first Save
      R.id.btn_suslikCirclesNew -> ask(w("newCircle") ?: return, "", needed = true) { name ->
        if (name.isEmpty() || log == null) return@ask false
        navigateTo(SusCircleController(context(), tdlib, Circles.newId("tc_"), name))
        true
      }
      R.id.btn_suslikCirclesPeople -> navigateTo(SusAskersController(context(), tdlib))
      R.id.btn_suslikCirclesInvite -> SusAskersController.inviteNew(this, tdlib)
      R.id.btn_suslikCirclesApprovers, R.id.btn_suslikCirclesRecovery -> navigateTo(SusApproversController(context(), tdlib))
      R.id.btn_suslikCirclesName -> ask(w("displayName") ?: return, log?.ownerName().orEmpty(), needed = true) { name ->
        if (OwnerHome.name(name).isEmpty()) return@ask false
        saveOwner(name, null) { load() }
        true
      }
      R.id.btn_suslikCirclesHome -> navigateTo(SusTimeZoneController(context(), tdlib, answer, log?.let { OwnerHome.zone(it) }))
      R.id.btn_suslikCirclesDigest -> summary()
      R.id.btn_suslikCirclesQuiet -> quiet()
      R.id.btn_suslikCirclesCalendars -> calendars()
      R.id.btn_suslikCirclesStopAll -> pause()
      R.id.btn_suslikCirclesResume -> resumeAnswers()
    }
  }

  /**
   * Pause all answers, asked first (design 16): stop.all signed once he says so. It also goes straight to the asker page
   * (a narrowing), and every circles page then says so on top with Resume answers.
   */
  private fun pause() {
    val title = w("stopAll") ?: return
    val ask = said("pause.ask") ?: return
    confirm(ask, title, R.drawable.baseline_pause_24) {
      val log = SusCirclesStore.log(context()) ?: return@confirm
      save(title, Save.change(Circles.stopAll(log), "stop"))
    }
  }

  /**
   * The daily summary's times, each changed or removed (while another stays) with the time picker, or one more added;
   * each a signed settings.set of the whole list.
   */
  private fun summary() {
    val times = SettingsTimes.summary(settings?.optJSONObject("digest"))
    val title = said("settings.summary") ?: return
    val set = { list: List<String> -> if (list != times) setting("digest", mapOf("times" to list)) }
    val actions = ArrayList<Pair<String, () -> Unit>>()
    for (t in times) said("summary.change", "time" to SettingsTimes.shown(t, When.local()))?.let { actions += it to { pickTime(title, t) { now -> set(SettingsTimes.with(times, t, now)) } } }
    said("summary.add")?.let { actions += it to { pickTime(title, null) { now -> set(SettingsTimes.with(times, null, now)) } } }
    for (t in times) SettingsTimes.without(times, t)?.let { left -> said("summary.remove", "time" to SettingsTimes.shown(t, When.local()))?.let { actions += it to { set(left) } } }
    if (actions.isNotEmpty()) choose(actions.map { it.first }, title) { i -> actions[i].second() }
  }

  /** Quiet hours: their start, then their end, with the time picker (never the same time); or turned off. */
  private fun quiet() {
    val now = SettingsTimes.quiet(settings?.optJSONObject("quiet"))
    if (now == null) return pickQuiet(null)
    val actions = listOfNotNull(said("quiet.set")?.let { it to { pickQuiet(now) } }, said("quiet.turnOff")?.let { it to { setting("quiet", null) } })
    choose(actions.map { it.first }, w("quietHours")) { i -> actions[i].second() }
  }

  /** The quiet hours' start, then their end, from the time pickers, starting at the ones there are ([now]). */
  private fun pickQuiet(now: Array<String>?) {
    pickTime(said("quiet.from") ?: "", now?.get(0) ?: DEFAULT_QUIET_FROM) { from ->
      fun end() {
        pickTime(said("quiet.to") ?: "", now?.get(1) ?: DEFAULT_QUIET_TO) { to ->
          // the same start and end are no quiet hours at all to the server: asked again
          if (to == from) end() else setting("quiet", mapOf("from" to from, "to" to to))
        }
      }
      end()
    }
  }

  private fun setting(key: String, value: Any?) {
    val log = SusCirclesStore.log(context()) ?: return
    change(Circles.setting(log, key, value))
  }

  /**
   * Classify a calendar: mine, shared, not mine (the answer words them). A calendar is signed by its hash, so only one
   * a verified digest question named on this device is offered, under that name; the settings answer's own is not signed.
   */
  private fun calendars() {
    val cals = settings?.optJSONArray("calendars") ?: return
    val known = SusCirclesStore.digestMemory(context())
    val list = (0 until cals.length()).mapNotNull { cals.optJSONObject(it) }.mapNotNull { c -> known.calendar(c.optString("id"))?.takeIf { it.isNotEmpty() }?.let { c.optString("id") to it } }
    if (list.isEmpty()) return UI.showToast(w("grant.unnamed") ?: return, Toast.LENGTH_LONG)
    choose(list.map { it.second }) { i ->
      val (id, name) = list[i]
      val classes = listOf("mine", "shared", "notMine")
      val labels = classes.mapNotNull { w(it) }
      if (labels.size != 3) return@choose
      choose(labels) { k ->
        val l = SusCirclesStore.log(context()) ?: return@choose
        val cls = listOf("mine", "shared", "not_mine")[k]
        change(Circles.change(l, "changes", "calendar.classify", "calendar:" + id, mapOf("calendar" to id, "class" to cls)), Signing.Beside().calendar(id, name))
      }
    }
  }

  /**
   * The demo's captures (SusDemoLinks), once: this page down at his name and zone ("settingsHome"), at Pause all answers
   * ("settingsPause"), with Pause all answers asked ("pause"), the daily summary's sheet ("summary"), or the quiet hours'
   * sheet ("quiet") or its first time picker ("quietPicker"), or down at the set-up number ("setUpNumber"). Trips'
   * captures are Travel's.
   */
  private fun demoSheet() {
    val open = demoOpen ?: return
    demoOpen = null
    UI.post({
      if (isDestroyed) return@post
      when (open) {
        "settingsHome" -> showRow(R.id.btn_suslikCirclesName, 0)
        "settingsPause" -> showRow(if (SusCirclesStore.stopHolds(context())) R.id.btn_suslikCirclesResume else R.id.btn_suslikCirclesStopAll, 0)
        "setUpNumber" -> showRow(R.id.btn_suslikCirclesSetUpNumber, 0)
        "pause" -> pause()
        "summary" -> summary()
        "quiet" -> quiet()
        "quietPicker" -> pickQuiet(SettingsTimes.quiet(settings?.optJSONObject("quiet")))
        "acceptProposal" -> demoAccept(0)
      }
    }, 800)
  }

  /** The demo's capture of Add this circle's signing sheet, on the first proposal that leaves someone out. */
  private fun demoAccept(tries: Int) {
    if (isDestroyed) return
    val log = SusCirclesStore.log(context())
    val list = proposals?.optJSONArray("proposals")
    val p = if (log == null || list == null) null else (0 until list.length()).mapNotNull { list.optJSONObject(it) }.firstOrNull { proposalPeople(log, it).second.isNotEmpty() }
    if (log == null || p == null) {
      if (tries < 30) UI.post({ demoAccept(tries + 1) }, 300)
      return
    }
    val name = proposalName(p, contourName(p.optString("part"), null)) ?: return
    accept(p, name, proposalPeople(log, p).first)
  }

  /**
   * A row far down the page (his name and home time zone, the set-up number), brought to its top once it is there, with
   * its group's heading above it when it has one.
   */
  private fun showRow(id: Int, tries: Int) {
    if (isDestroyed) return
    val i = if (ready) adapter.indexOfViewById(id) else -1
    // the heading stands just above the card (the card's top edge between): a group's first row shows with it
    val top = if (i < 0) i else (i - 1 downTo maxOf(0, i - 2)).firstOrNull { adapter.items[it].viewType == ListItem.TYPE_HEADER } ?: i
    if (top >= 0) (getRecyclerView().layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)?.scrollToPositionWithOffset(top, org.thunderdog.challegram.tool.Screen.dp(12f))
    else if (tries < 20) UI.post({ showRow(id, tries + 1) }, 500)
  }

  private fun change(leaf: Map<String, Any?>, beside: Signing.Beside? = null) {
    save(w("save") ?: "", Save.change(leaf, leaf["obj"] as String), beside = beside)
  }

  /** Circles is set up here: the genesis done, its key pinned, the log verified (else the page is the state screen). */
  private fun setUp(): Boolean {
    val st = state ?: return false
    return st.optString("genesis") == "done" && SusCirclesStore.pinned(context()) != null && SusCirclesStore.log(context())?.verified() == true
  }

  /**
   * The app's own title: Circles for the hub's tab (and the set-up page the side menu opens before circles is set up);
   * Circles settings, or the state screen's (title.state) until circles is set up.
   */
  override fun getName(): CharSequence = (if (part == Part.CIRCLES) SusCirclesHubController.title()
    else (if (state != null && !setUp()) w("title.state") else null) ?: SusCirclesHubController.settingsTitle()).orEmpty()

  /** Before circles is set up only its state is on the page. The phone's copy may say it was set up on an earlier run. */
  override fun wanted(path: String): Boolean = path == Circles.STATE || path == Circles.GENESIS || state?.optString("genesis") == "done"

  override fun load() {
    var asked = false
    api("GET", Circles.STATE) { o ->
      state = o
      sync.dropUnwanted()
      if (settings == null) answer = o
      SusCirclesStore.keepPresent(context(), true)
      SusCirclesStore.keepHost(context(), o.optString("asker_host").takeIf { o.opt("asker_host") is String })
      retitle()
      rebuild()
      // before circles is set up the server refuses everything else, and that refusal would cover the button that sets it up
      if (!asked && o.optString("genesis") == "done") {
        asked = true
        loadSettings()
      } else if (o.optString("genesis") != "done") api("GET", Circles.GENESIS, cache = false) { g ->
        genesis = g
        rebuild()
      }
    }
    SusCirclesStore.refresh(context(), tdlib) { if (!isDestroyed) logCame() }
  }

  companion object {
    /** The time pickers' start when there are no quiet hours yet: a night (the server keeps none by default). */
    private const val DEFAULT_QUIET_FROM = "22:00"
    private const val DEFAULT_QUIET_TO = "07:00"
  }

  private fun loadSettings() {
    api("GET", Circles.SETTINGS) { o ->
      settings = o
      answer = o
      SusCirclesStore.keepOwnerName(context(), o.optJSONObject("owner_name")?.optString("value"))
      retitle()
      rebuild()
      demoSheet()
    }
    api("GET", Circles.TRUST_CIRCLES) { o ->
      circles = o
      rebuild()
    }
    loadProposals()
    loadContours()
  }
}


/** The asker address's row: the server's line ("Invite links open on {host}", filled), or the bare host without it. */
internal fun hostLine(h: JSONObject): String? =
  Circles.filled(h.opt("line") as? String) ?: h.optString("name").takeIf { it.isNotEmpty() && h.opt("name") is String }


/**
 * Add a trip, or edit one: its days from the date pickers (the first, then the last; a new trip asks for them at
 * once), the country and the city typed; Save signs one trip.confirm with the content row. Delete stays on the trip's
 * sheet in Memory ▸ Travel ([SusTravelController]).
 */
// feature: circles.trips
class SusTripController(context: Context, tdlib: Tdlib, private val trip: String, sha: String?, words: JSONObject?) : SusCirclesBase(context, tdlib) {
  init {
    answer = words
  }

  private val existing = sha != null
  private val start = sha?.let { SusCirclesStore.log(context)?.text(it) }?.let { runCatching { JSONObject(it) }.getOrNull() }
  private var from: String? = start?.optString("from")?.ifEmpty { null }
  private var to: String? = start?.optString("to")?.ifEmpty { null }
  private val country = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikTripCountry, 0, cw.get("precision.country").orEmpty())
    .setStringValue(start?.optString("country").orEmpty())
  private val city = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikTripCity, 0, cw.get("precision.city").orEmpty())
    .setStringValue((start?.opt("city") as? String).orEmpty())

  override fun getId(): Int = R.id.controller_suslikTrip
  override fun getName(): CharSequence = w(if (existing) "edit" else "addTrip").orEmpty()
  override val pageLoads: Boolean get() = false

  /** The days as he reads them ("4 Mar – 9 Mar"), or null before he picked them. */
  private fun days(): String? = Signing.days(from, to)

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOf(row(R.id.btn_suslikTripDays, R.drawable.baseline_date_range_24, days() ?: getName().toString(), null, SusMemoryRows.BLUE)))
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOf(country, city))
    w("save")?.let { save ->
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOf(button(R.id.btn_suslikTripSave, R.drawable.baseline_check_24, save, SusMemoryRows.GREEN)))
    }
  }

  private var asked = false

  override fun onFocus() {
    super.onFocus()
    // a new trip starts with its days
    if (!existing && !asked) {
      asked = true
      UI.post({ if (!isDestroyed && from == null) pickDays() }, 300)
    }
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikTripDays -> pickDays()
      R.id.btn_suslikTripSave -> save()
    }
  }

  /** The picker on screen: it goes when the page does (a page pushed over it must not sit under a calendar). */
  private var picker: android.app.Dialog? = null

  override fun onBlur() {
    super.onBlur()
    picker?.dismiss()
    picker = null
  }

  override fun destroy() {
    picker?.dismiss()
    picker = null
    super.destroy()
  }

  /** The first day, then the last (never before the first): the system's date pickers in the app's dialog theme. */
  private fun pickDays() {
    fun pick(day: String?, min: String?, then: (String) -> Unit) {
      val d = day?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() } ?: java.time.LocalDate.now()
      val dialog = android.app.DatePickerDialog(context(), org.thunderdog.challegram.theme.Theme.dialogTheme(), { _, y, m, dd ->
        then(java.time.LocalDate.of(y, m + 1, dd).toString())
      }, d.year, d.monthValue - 1, d.dayOfMonth)
      min?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }?.let {
        dialog.datePicker.minDate = it.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
      }
      dialog.setOnDismissListener { if (picker === dialog) picker = null }
      picker = dialog
      org.thunderdog.challegram.support.ViewSupport.showDatePicker(dialog)
      liquid(dialog)
    }
    pick(from, null) { f ->
      pick(to?.takeIf { it >= f } ?: f, f) { t ->
        from = f
        to = t
        rebuild()
      }
    }
  }

  /**
   * The system picker in the app's look: the cards' rounded corners on the page's filling, and its buttons in sentence
   * case ("Cancel", "OK") like every other button here, not Material 2's capitals.
   */
  private fun liquid(dialog: android.app.DatePickerDialog) {
    val card = me.jagajaga.suslik.ui.glass.GlassCards.card(me.jagajaga.suslik.ui.glass.GlassCards.RADIUS_DP + 10f)
    dialog.window?.setBackgroundDrawable(android.graphics.drawable.InsetDrawable(card, org.thunderdog.challegram.tool.Screen.dp(20f)))
    // the picker's coloured header is square: the window's rounded outline clips it
    dialog.window?.decorView?.clipToOutline = true
    for (b in intArrayOf(android.content.DialogInterface.BUTTON_POSITIVE, android.content.DialogInterface.BUTTON_NEGATIVE)) {
      dialog.getButton(b)?.apply {
        isAllCaps = false
        setTextColor(org.thunderdog.challegram.theme.Theme.getColor(org.thunderdog.challegram.theme.ColorId.textNeutral))
      }
    }
  }

  private fun save() {
    val log = SusCirclesStore.log(context()) ?: return
    // no days, no country, or the last day before the first: nothing is signed; without days the pickers ask again
    val content = Circles.tripContent(from, to, country.stringValue, city.stringValue)
    if (content == null) {
      if (from == null) pickDays()
      return
    }
    save(w("save") ?: "", Save.trip(log, trip, null, content, false)) { navigateBack() }
  }

  override fun load() {}
}
