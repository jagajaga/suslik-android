/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import android.view.View
import me.jagajaga.suslik.core.circles.Circles
import me.jagajaga.suslik.memory.SusMemoryRows
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.addHeader
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * Settings ▸ Circles (docs/CIRCLES.md §15.1): before the genesis, the way to set circles up on this device; then the
 * circles (each with its members and its policy in the app's own words), the people who can ask and "Invite someone
 * new", the approving devices and the recovery code, and the front desk's settings: the name askers see, digest
 * times, quiet hours, delivery, calendars, and the lines the server writes for segments, trips, wording and the asker
 * host; trips (confirm, edit, add) and Stop all release. Each Save is one signed change (POST /api/v1/circles/changes).
 */
// feature: circles.edit, circles.settings, circles.calendars, circles.trips, circles.stop_all, askers.list, approvers.manage
class SusCirclesController(context: Context, tdlib: Tdlib, private var demoOpen: String? = null) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikCircles

  private var state: JSONObject? = null
  private var settings: JSONObject? = null
  private var circles: JSONObject? = null

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val st = state ?: return@buildList
    val log = SusCirclesStore.log(context())
    if (!setUp() || log == null) {
      text(st.optString("text"))
      w("enrol")?.let { addCard(listOf(button(R.id.btn_suslikCirclesEnrol, R.drawable.baseline_vpn_key_24, it, SusMemoryRows.GREEN))) }
      return@buildList
    }
    banners()
    text(settings?.optString("text"))
    // the circles, from the verified log
    val rows = ArrayList<ListItem>()
    for (c in log.circles()) {
      val members = log.members(c).map { personName(it) }
      val policy = Circles.policyLines(log.policy(c), cw)
      rows += row(R.id.btn_suslikCirclesCircle, R.drawable.baseline_group_24, circleName(c).orEmpty(),
        (listOf(members.joinToString(", ")) + policy).filter { it.isNotEmpty() }.joinToString("\n"), if (log.circleUrgent(c)) SusMemoryRows.AMBER else SusMemoryRows.BLUE, c)
    }
    w("newCircle")?.let { rows += button(R.id.btn_suslikCirclesNew, R.drawable.baseline_add_24, it) }
    w("title.circles")?.let { addHeader(it) }
    addCard(rows)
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
    // Stop all release: a narrowing, so it also goes straight to the asker page; lifting it is an ordinary change
    val stop = log.state().latest("release", "stop")
    val stopRow = if (stop?.op() == "stop.all") w("liftStop")?.let { button(R.id.btn_suslikCirclesLiftStop, R.drawable.baseline_send_24, it, SusMemoryRows.GREEN, stop.hash) }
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
      val candidate = t.optString("state") == "candidate"
      // the dates as days ("21 Jan – 27 Jan"), the place and the server's line ("Confirmed trip") under them; the line
      // alone when the content is not here
      val trip = log.text(t.optString("sha"))?.let { tripParts(it) }
      val state = t.optString("line").ifEmpty { null } ?: w(if (candidate) "isThisATrip" else "line.trip.confirmed")
      val title = trip?.first ?: state ?: ""
      val lines = listOfNotNull(trip?.second, if (trip != null) state else null).joinToString("\n").ifEmpty { null }
      tripRows += row(R.id.btn_suslikCirclesTrip, R.drawable.baseline_flight_24, title, lines, if (candidate) SusMemoryRows.AMBER else SusMemoryRows.GREEN, t)
    }
    if (tripRows.isEmpty()) w("empty.trips")?.let { tripRows += row(R.id.btn_suslikCirclesTripsNone, R.drawable.baseline_flight_24, it, null, SusMemoryRows.GREY) }
    w("addTrip")?.let { tripRows += button(R.id.btn_suslikCirclesTripAdd, R.drawable.baseline_add_24, it) }
    if (tripRows.isNotEmpty()) {
      w("trips")?.let { addHeader(it) } ?: add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(tripRows)
    }
    val prefs = ArrayList<ListItem>()
    w("displayName")?.let { prefs += row(R.id.btn_suslikCirclesName, R.drawable.baseline_person_24, it, log.ownerName() ?: s.optJSONObject("owner_name")?.optString("value"), SusMemoryRows.BLUE) }
    w("digestTimes")?.let { prefs += row(R.id.btn_suslikCirclesDigest, R.drawable.baseline_access_time_24, it, s.optJSONObject("digest")?.optJSONArray("times")?.let { a -> (0 until a.length()).joinToString(", ") { i -> a.optString(i) } }, SusMemoryRows.BLUE) }
    w("quietHours")?.let { prefs += row(R.id.btn_suslikCirclesQuiet, R.drawable.baseline_notifications_off_24, it, s.optJSONObject("quiet")?.let { q -> q.optString("from") + "–" + q.optString("to") }, SusMemoryRows.BLUE) }
    w("delivery")?.let { prefs += row(R.id.btn_suslikCirclesDelivery, R.drawable.baseline_send_24, it, s.optString("send_now_line"), SusMemoryRows.BLUE) }
    val cals = s.optJSONArray("calendars")
    // none read yet: the row says so (empty.calendars) and opens nothing
    w("calendars")?.let { label ->
      val lines = (0 until (cals?.length() ?: 0)).mapNotNull { cals?.optJSONObject(it)?.optString("line") }.joinToString("\n")
      prefs += if (lines.isNotEmpty()) row(R.id.btn_suslikCirclesCalendars, R.drawable.baseline_access_time_24, label, lines, SusMemoryRows.BLUE)
        else row(R.id.btn_suslikCirclesCalendarsNone, R.drawable.baseline_access_time_24, label, w("empty.calendars"), SusMemoryRows.GREY)
    }
    s.optJSONObject("asker_host")?.let { h -> w("askerHost")?.let { prefs += row(R.id.btn_suslikCirclesHost, R.drawable.baseline_link_24, it, hostLine(h), SusMemoryRows.GREY) } }
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(prefs)
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    val log = SusCirclesStore.log(context())
    when (v.id) {
      R.id.btn_suslikCirclesEnrol -> navigateTo(SusCirclesEnrolController(context(), tdlib))
      R.id.btn_suslikCirclesCircle -> (payload(item) as? String)?.let { navigateTo(SusCircleController(context(), tdlib, it)) }
      R.id.btn_suslikCirclesNew -> ask(w("newCircle") ?: return, "") { name ->
        if (name.isEmpty() || log == null) return@ask false
        val id = Circles.newId("tc_")
        val n = Circles.circleName(log, id, name, false)
        signed(w("save") ?: name, "circle.name", listOf(n.leaf, Circles.policy(log, id, emptyList(), emptyMap(), 3, false)), "POST", Circles.TRUST_CIRCLES, id,
          extra = mapOf("content" to mapOf(n.hash to n.row)))
        log.putContent(n.hash, name)
        true
      }
      R.id.btn_suslikCirclesPeople -> navigateTo(SusAskersController(context(), tdlib))
      R.id.btn_suslikCirclesInvite -> SusAskersController.inviteNew(this, tdlib)
      R.id.btn_suslikCirclesApprovers, R.id.btn_suslikCirclesRecovery -> navigateTo(SusApproversController(context(), tdlib))
      R.id.btn_suslikCirclesName -> ask(w("displayName") ?: return, log?.ownerName().orEmpty()) { name ->
        if (name.isEmpty() || log == null) return@ask false
        change(Circles.ownerName(log, name, java.util.Locale.getDefault().language))
        true
      }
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
      R.id.btn_suslikCirclesDelivery -> {
        val s = settings ?: return
        val options = listOf("slots", "digest")
        pickOne(w("delivery") ?: return, options.map { it }, options.indexOf(s.optString("delivery"))) { i -> log?.let { change(Circles.setting(it, "delivery", options[i])) } }
      }
      R.id.btn_suslikCirclesCalendars -> calendars()
      R.id.btn_suslikCirclesStopAll -> if (log != null) {
        signed(w("stopAll") ?: return, "stop.all", listOf(Circles.stopAll(log)), "POST", Circles.CHANGES, "stop", direct = true)
      }
      R.id.btn_suslikCirclesLiftStop -> {
        val hash = payload(item) as? String ?: return
        if (log != null) change(Circles.liftStop(log, hash))
      }
      R.id.btn_suslikCirclesTrip -> (payload(item) as? JSONObject)?.let { trip(it) }
      R.id.btn_suslikCirclesTripAdd -> navigateTo(SusTripController(context(), tdlib, Circles.newId("tr_"), null, answer))
    }
  }

  /** A trip: confirm a candidate, edit it on its page (dates, country, city), or delete it; each a signed trip.confirm. */
  private fun trip(t: JSONObject) {
    val id = t.optString("id")
    val sha = t.optString("sha")
    val actions = ArrayList<Pair<String, () -> Unit>>()
    if (t.optString("state") == "candidate") w("confirm")?.let { actions += it to { confirmTrip(id, sha, null, false) } }
    w("edit")?.let { actions += it to { navigateTo(SusTripController(context(), tdlib, id, sha, answer)) } }
    w("delete")?.let { actions += it to { confirmTrip(id, sha, null, true) } }
    if (actions.isEmpty()) return
    choose(actions.map { it.first }) { i -> actions[i].second() }
  }

  /** trip.confirm with the contours its last record named (none for a new trip): who receives it follows the policies. */
  private fun confirmTrip(id: String, sha: String, row: Map<String, Any?>?, deleted: Boolean) {
    val log = SusCirclesStore.log(context()) ?: return
    val leaf = Circles.tripConfirm(log, id, sha, deleted)
    signed(w(if (deleted) "delete" else "save") ?: "", "trip.confirm", listOf(leaf), "POST", Circles.CHANGES, "trip:" + id,
      extra = row?.let { mapOf("content" to mapOf(sha to it)) })
  }

  /** Classify a calendar: mine, shared, not mine (the answer words them). */
  private fun calendars() {
    val cals = settings?.optJSONArray("calendars") ?: return
    val list = (0 until cals.length()).mapNotNull { cals.optJSONObject(it) }
    choose(list.map { it.optString("line") }) { i ->
      val cal = list[i]
      val classes = listOf("mine", "shared", "notMine")
      val labels = classes.mapNotNull { w(it) }
      if (labels.size != 3) return@choose
      choose(labels) { k ->
        val l = SusCirclesStore.log(context()) ?: return@choose
        val cls = listOf("mine", "shared", "not_mine")[k]
        change(Circles.change(l, "changes", "calendar.classify", "calendar:" + cal.optString("id"), mapOf("calendar" to cal.optString("id"), "class" to cls)))
      }
    }
  }

  private fun candidate(trips: org.json.JSONArray?): JSONObject? =
    (0 until (trips?.length() ?: 0)).mapNotNull { trips?.optJSONObject(it) }.firstOrNull { it.optString("state") == "candidate" }

  /** The demo's captures (SusDemoLinks), once: the candidate trip's sheet ("trip"), a new trip's page with its first-day
   *  picker ("addTrip"), the candidate's page ("editTrip"). */
  private fun demoSheet() {
    val open = demoOpen ?: return
    demoOpen = null
    UI.post({
      if (isDestroyed) return@post
      val trips = settings?.optJSONArray("trips")
      when (open) {
        "trip" -> candidate(trips)?.let { trip(it) }
        "addTrip" -> navigateTo(SusTripController(context(), tdlib, Circles.newId("tr_"), null, answer))
        "editTrip" -> candidate(trips)?.let { navigateTo(SusTripController(context(), tdlib, it.optString("id"), it.optString("sha"), answer)) }
      }
    }, 800)
  }

  private fun change(leaf: Map<String, Any?>) {
    signed(w("save") ?: "", leaf["op"] as String, listOf(leaf), "POST", Circles.CHANGES, leaf["obj"] as String)
  }

  /** Circles is set up here: the genesis done, its key pinned, the log verified (else the page is the state screen). */
  private fun setUp(): Boolean {
    val st = state ?: return false
    return st.optString("genesis") == "done" && SusCirclesStore.pinned(context()) != null && SusCirclesStore.log(context())?.verified() == true
  }

  /** The state screen's title (title.state) until circles is set up, then the settings answer's own. */
  override fun getName(): CharSequence = (if (state != null && !setUp()) w("title.state") else null) ?: super.getName()

  override fun load() {
    api("GET", Circles.STATE) { o ->
      state = o
      answer = answer ?: o
      SusCirclesStore.keepPresent(context(), true)
      SusCirclesStore.keepHost(context(), o.optString("asker_host").takeIf { o.opt("asker_host") is String })
      retitle()
      rebuild()
    }
    api("GET", Circles.SETTINGS) { o ->
      settings = o
      answer = o
      SusCirclesStore.keepOwnerName(context(), o.optJSONObject("owner_name")?.optString("value"))
      retitle()
      rebuild()
      demoSheet()
    }
    SusCirclesStore.refresh(context(), tdlib) { if (!isDestroyed) rebuild() }
  }
}


/** The asker address's row: the server's line ("Invite links open on {host}", filled), or the bare host without it. */
internal fun hostLine(h: JSONObject): String? =
  h.optString("line").ifEmpty { null } ?: h.optString("name").takeIf { it.isNotEmpty() && h.opt("name") is String }


/** A trip's dates as days and its place: ("21 Jan – 27 Jan 2027", "Marvelia, Port Ostrin"), or null for no trip. */
internal fun tripParts(content: String): Pair<String, String>? {
  val o = runCatching { JSONObject(content) }.getOrNull() ?: return null
  // each day kept on one line ("Jan 21, 2027"): a narrow screen breaks at the dash, never inside a day
  val from = me.jagajaga.suslik.core.When.day(o.optString("from"))?.let { me.jagajaga.suslik.core.When.unbreakable(it) } ?: return null
  val to = me.jagajaga.suslik.core.When.day(o.optString("to"))?.let { me.jagajaga.suslik.core.When.unbreakable(it) } ?: return null
  val place = listOfNotNull(o.optString("country").ifEmpty { null }, if (o.opt("city") is String) o.optString("city") else null).joinToString(", ")
  return (if (from == to) from else "$from \u2013 $to") to place
}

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
  private fun days(): String? = tripParts(JSONObject().put("from", from ?: "").put("to", to ?: "").put("country", "").toString())?.first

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
    val c = me.jagajaga.suslik.core.circles.CircleLog.newContent(content)
    log.putContent(c.key, content)
    signed(w("save") ?: "", "trip.confirm", listOf(Circles.tripConfirm(log, trip, c.key, false)), "POST", Circles.CHANGES, "trip:$trip",
      extra = mapOf("content" to mapOf(c.key to c.value))) { navigateBack() }
  }

  override fun load() {}
}
