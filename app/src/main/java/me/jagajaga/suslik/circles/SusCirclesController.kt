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
import me.jagajaga.suslik.core.circles.OwnerHome
import me.jagajaga.suslik.core.circles.Proto
import me.jagajaga.suslik.core.circles.Save
import me.jagajaga.suslik.core.circles.SetUp
import me.jagajaga.suslik.core.circles.SignIns
import me.jagajaga.suslik.core.circles.Signing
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
 * in the app's own words) and New circle; [Part.SETTINGS], Circles settings behind the hub's gear, is the people who can
 * ask and "Invite someone new", the approving devices and the recovery code, and the front desk's settings: the name
 * askers see, digest times, quiet hours, delivery, calendars, and the lines the server writes for segments, trips,
 * wording and the asker host; trips (confirm, edit, add) and Stop all release. Each Save is one signed change
 * (POST /api/v1/circles/changes).
 */
// feature: circles.edit, circles.settings, circles.calendars, circles.trips, circles.stop_all, askers.list, approvers.manage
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
      // the circles, from the verified log
      val rows = ArrayList<ListItem>()
      for (c in log.circles()) {
        val members = log.members(c).map { personName(it) }
        val policy = Circles.policyLines(log.policy(c), cw)
        rows += row(R.id.btn_suslikCirclesCircle, R.drawable.baseline_group_24, circleName(c).orEmpty(),
          (listOf(members.joinToString(", ")) + policy).filter { it.isNotEmpty() }.joinToString("\n"), if (log.circleUrgent(c)) SusMemoryRows.AMBER else SusMemoryRows.BLUE, c)
      }
      w("newCircle")?.let { rows += button(R.id.btn_suslikCirclesNew, R.drawable.baseline_add_24, it) }
      addCard(rows)
      return@buildList
    }
    lateJobs(st.optJSONArray("jobs"))
    contourNames(circles?.optJSONArray("contours"))
    text(line(settings, "text"))
    addDevice()
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOfNotNull(
      w("people")?.let { row(R.id.btn_suslikCirclesPeople, R.drawable.baseline_group_24, it, log.people().joinToString(", ") { p -> personName(p) }, SusMemoryRows.PURPLE) },
      w("inviteNew")?.let { button(R.id.btn_suslikCirclesInvite, R.drawable.baseline_person_add_24, it, SusMemoryRows.GREEN) },
    ))
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOfNotNull(
      w("approvers")?.let { row(R.id.btn_suslikCirclesApprovers, R.drawable.baseline_fingerprint_24, it, log.state().validKeys().keys.mapNotNull { k -> log.approverName(k) }.joinToString(", "), SusMemoryRows.BLUE) },
      w("recoveryCode")?.let { button(R.id.btn_suslikCirclesRecovery, R.drawable.baseline_vpn_key_24, it, SusMemoryRows.AMBER) },
    ))
    // the set-up number, his own pin's (API.md: Settings shows it, the server's status prints the same): on the app path
    // what the terminal's number was at set-up, to compare whenever he likes
    SusCirclesStore.pinned(context())?.let { Proto.shortFingerprint(it) }?.let { n ->
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOfNotNull(textBlock(R.id.btn_suslikCirclesSetUpNumber, said("setupNumber"), n, said("setupNumber.note"), wide = true, style = SusTextBlock.Style.CODE),
        copyRow(n, secret = false)))
    }
    // Stop all release: a narrowing, so it also goes straight to the asker page; while one holds, the card on top lifts it
    val stopRow = if (SusCirclesStore.stopHolds(context())) null
      else w("stopAll")?.let { button(R.id.btn_suslikCirclesStopAll, R.drawable.baseline_block_24, it, SusMemoryRows.RED) }
    if (stopRow != null) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOf(stopRow))
    }
    val s = settings ?: return@buildList
    // trips: confirmed and candidate, each opening confirm / edit / delete; "Add a trip"
    val tripRows = ArrayList<ListItem>()
    val trips = s.optJSONArray("trips")
    if (trips != null) for (i in 0 until trips.length()) {
      val t = trips.optJSONObject(i) ?: continue
      // a trip Suslik found (suslik#247): where and when, its line, and only "Not right?" behind it
      if (isFoundTrip(t)) {
        foundTripPlace(t)?.let { (place, days) ->
          said("found.trip", "place" to place, "dates" to days)?.let { tripRows += row(R.id.btn_suslikCirclesTrip, R.drawable.baseline_flight_24, it, line(t, "line"), SusMemoryRows.AMBER, t) }
        }
        continue
      }
      val candidate = t.optString("state") == "candidate"
      // the dates as days ("21 Jan – 27 Jan"), the place and the server's line ("Confirmed trip") under them; the line
      // alone when the content is not here
      val trip = log.text(t.optString("sha"))?.let { Signing.tripParts(it) }
      val state = line(t, "line") ?: w(if (candidate) "isThisATrip" else "line.trip.confirmed")
      val title = trip?.get(0) ?: state ?: ""
      val lines = listOfNotNull(trip?.get(1), if (trip != null) state else null).joinToString("\n").ifEmpty { null }
      tripRows += row(R.id.btn_suslikCirclesTrip, R.drawable.baseline_flight_24, title, lines, if (candidate) SusMemoryRows.AMBER else SusMemoryRows.GREEN, t)
    }
    if (tripRows.isEmpty()) w("empty.trips")?.let { tripRows += row(R.id.btn_suslikCirclesTripsNone, R.drawable.baseline_flight_24, it, null, SusMemoryRows.GREY) }
    w("addTrip")?.let { tripRows += button(R.id.btn_suslikCirclesTripAdd, R.drawable.baseline_add_24, it) }
    if (takesNames() && tripRows.isNotEmpty()) {
      w("trips")?.let { addHeader(it) } ?: add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(tripRows)
    }
    val prefs = ArrayList<ListItem>()
    // no answer is drafted without these two: amber, and what waits for them, until he signed one
    val name = log.ownerName()
    w("displayName")?.let { prefs += row(R.id.btn_suslikCirclesName, R.drawable.baseline_person_24, it, name ?: w("displayName.unset"), if (name == null) SusMemoryRows.AMBER else SusMemoryRows.BLUE) }
    val home = OwnerHome.zone(log)
    w("homeTimeZone")?.let { prefs += row(R.id.btn_suslikCirclesHome, R.drawable.baseline_public_24, it, home?.let { z -> Zones.line(z, cw.lang) } ?: w("homeTimeZone.unset"), if (home == null) SusMemoryRows.AMBER else SusMemoryRows.BLUE) }
    w("digestTimes")?.let { prefs += row(R.id.btn_suslikCirclesDigest, R.drawable.baseline_access_time_24, it, s.optJSONObject("digest")?.optJSONArray("times")?.let { a -> (0 until a.length()).joinToString(", ") { i -> a.optString(i) } }, SusMemoryRows.BLUE) }
    w("quietHours")?.let { prefs += row(R.id.btn_suslikCirclesQuiet, R.drawable.baseline_notifications_off_24, it, s.optJSONObject("quiet")?.let { q -> q.optString("from") + "–" + q.optString("to") }, SusMemoryRows.BLUE) }
    w("delivery")?.let { prefs += row(R.id.btn_suslikCirclesDelivery, R.drawable.baseline_send_24, it, line(s, "send_now_line"), SusMemoryRows.BLUE) }
    val cals = s.optJSONArray("calendars")
    // none read yet: the row says so (empty.calendars) and opens nothing
    w("calendars")?.let { label ->
      val lines = (0 until (cals?.length() ?: 0)).mapNotNull { line(cals?.optJSONObject(it), "line") }.joinToString("\n")
      prefs += if (lines.isNotEmpty()) row(R.id.btn_suslikCirclesCalendars, R.drawable.baseline_access_time_24, label, lines, SusMemoryRows.BLUE)
        else row(R.id.btn_suslikCirclesCalendarsNone, R.drawable.baseline_access_time_24, label, w("empty.calendars"), SusMemoryRows.GREY)
    }
    s.optJSONObject("asker_host")?.let { h -> w("askerHost")?.let { prefs += row(R.id.btn_suslikCirclesHost, R.drawable.baseline_link_24, it, hostLine(h), SusMemoryRows.GREY) } }
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(prefs)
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

  /** This phone is no approver (no key, the old one stopped working, or it was removed): it can be added from here. */
  private fun MutableList<ListItem>.addDevice() {
    if (SusCirclesStore.deviceState(context()) in setOf(CircleLog.DeviceState.NOT_APPROVER, CircleLog.DeviceState.REVOKED)) w("addDevice")?.let { addCard(listOf(button(R.id.btn_suslikCirclesEnrol, R.drawable.baseline_vpn_key_24, it, SusMemoryRows.GREEN))) }
  }

  /** The server's scheduled jobs that have not finished for too long, each in the server's words: answers may wait for one. */
  private fun MutableList<ListItem>.lateJobs(jobs: org.json.JSONArray?) {
    val late = (0 until (jobs?.length() ?: 0)).mapNotNull { jobs?.optJSONObject(it) }.filter { it.optString("state") == "late" }
    if (late.isEmpty()) return
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(late.map { row(R.id.btn_suslikCirclesLate, R.drawable.baseline_access_time_24, it.optString("name"), line(it, "line"), SusMemoryRows.AMBER) })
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
      row(R.id.btn_suslikCirclesLost, R.drawable.baseline_logout_24, said("device.signOutRemoved").orEmpty(), lost.mapNotNull { log.approverName(it) }.joinToString(", ").ifEmpty { null }, SusMemoryRows.AMBER),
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
      R.id.btn_suslikCirclesNew -> ask(w("newCircle") ?: return, "", needed = true) { name ->
        if (name.isEmpty() || log == null) return@ask false
        val id = Circles.newId("tc_")
        save(w("save") ?: name, Save.newCircle(log, id, name))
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
      R.id.btn_suslikCirclesDigest -> ask(w("digestTimes") ?: return, "") { times ->
        val list = times.split(',', ' ').map { it.trim() }.filter { it.matches(Regex("\\d{2}:\\d{2}")) }
        if (list.isEmpty() || log == null) return@ask false
        change(Circles.setting(log, "digest", mapOf("times" to list)))
        true
      }
      R.id.btn_suslikCirclesQuiet -> ask(w("quietHours") ?: return, "") { span ->
        val p = span.split('-', '–').map { it.trim() }
        if (p.size != 2 || !p.all { it.matches(Regex("\\d{2}:\\d{2}")) } || log == null) return@ask false
        change(Circles.setting(log, "quiet", mapOf("from" to p[0], "to" to p[1])))
        true
      }
      R.id.btn_suslikCirclesCalendars -> calendars()
      R.id.btn_suslikCirclesStopAll -> if (log != null) {
        save(w("stopAll") ?: return, Save.change(Circles.stopAll(log), "stop"))
      }
      R.id.btn_suslikCirclesTrip -> (payload(item) as? JSONObject)?.let { trip(it) }
      R.id.btn_suslikCirclesTripAdd -> navigateTo(SusTripController(context(), tdlib, Circles.newId("tr_"), null, answer))
    }
  }

  /** A trip: confirm a candidate, edit it on its page (dates, country, city), or delete it; each a signed trip.confirm. */
  private fun trip(t: JSONObject) {
    if (isFoundTrip(t)) return said("found.notRight")?.let { n -> choose(listOf(n)) { notRight(t) } } ?: Unit
    val id = t.optString("id")
    val sha = t.optString("sha")
    val actions = ArrayList<Pair<String, () -> Unit>>()
    // a trip whose days and place are not here cannot be confirmed: nothing would say what he confirms
    if (t.optString("state") == "candidate" && SusCirclesStore.log(context())?.text(sha)?.let { Signing.trip(it) } != null) w("confirm")?.let { actions += it to { confirmTrip(id, sha, false) } }
    w("edit")?.let { actions += it to { navigateTo(SusTripController(context(), tdlib, id, sha, answer)) } }
    w("delete")?.let { actions += it to { confirmTrip(id, sha, true) } }
    if (actions.isEmpty()) return
    choose(actions.map { it.first }) { i -> actions[i].second() }
  }

  /** trip.confirm with the contours its last record named (none for a new trip): who receives it follows the policies. */
  private fun confirmTrip(id: String, sha: String, deleted: Boolean) {
    val log = SusCirclesStore.log(context()) ?: return
    save(w(if (deleted) "delete" else "save") ?: "", Save.trip(log, id, sha, null, deleted))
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

  private fun candidate(trips: org.json.JSONArray?): JSONObject? =
    (0 until (trips?.length() ?: 0)).mapNotNull { trips?.optJSONObject(it) }.firstOrNull { it.optString("state") == "candidate" && !isFoundTrip(it) }

  /** The demo's captures (SusDemoLinks), once: the candidate trip's sheet ("trip"), a new trip's page with its first-day
   *  picker ("addTrip"), the candidate's page ("editTrip"), or this page down at his name and zone ("settingsHome") or
   *  at the set-up number ("setUpNumber"). */
  private fun demoSheet() {
    val open = demoOpen ?: return
    demoOpen = null
    UI.post({
      if (isDestroyed) return@post
      val trips = settings?.optJSONArray("trips")
      when (open) {
        "trip" -> candidate(trips)?.let { trip(it) }
        "addTrip" -> navigateTo(SusTripController(context(), tdlib, Circles.newId("tr_"), null, answer))
        "settingsHome" -> showRow(R.id.btn_suslikCirclesName, 0)
        "setUpNumber" -> showRow(R.id.btn_suslikCirclesSetUpNumber, 0)
        "editTrip" -> candidate(trips)?.let { navigateTo(SusTripController(context(), tdlib, it.optString("id"), it.optString("sha"), answer)) }
      }
    }, 800)
  }

  /** A row far down the page (his name and home time zone, the set-up number), brought to its top once it is there. */
  private fun showRow(id: Int, tries: Int) {
    if (isDestroyed) return
    val i = if (ready) adapter.indexOfViewById(id) else -1
    if (i >= 0) (getRecyclerView().layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)?.scrollToPositionWithOffset(i, org.thunderdog.challegram.tool.Screen.dp(12f))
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
    loadContours()
  }
}


/** The asker address's row: the server's line ("Invite links open on {host}", filled), or the bare host without it. */
internal fun hostLine(h: JSONObject): String? =
  Circles.filled(h.opt("line") as? String) ?: h.optString("name").takeIf { it.isNotEmpty() && h.opt("name") is String }


/**
 * Add a trip, or edit one: its days from the date pickers (the first, then the last; a new trip asks for them at
 * once), the country and the city typed; Save signs one trip.confirm with the content row. Delete stays on the trip's
 * sheet in Settings ▸ Circles.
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
