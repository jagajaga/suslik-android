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
    if (st.optString("genesis") != "done" || SusCirclesStore.pinned(context()) == null || log?.verified() != true) {
      text(st.optString("text"))
      addCard(listOf(button(R.id.btn_suslikCirclesEnrol, R.drawable.baseline_vpn_key_24, w("enrol") ?: st.optString("title"), SusMemoryRows.GREEN)))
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
    w("circles")?.let { addHeader(it) }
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
      tripRows += row(R.id.btn_suslikCirclesTrip, R.drawable.baseline_flight_24, t.optString("line"), if (candidate) w("isThisATrip") else null,
        if (candidate) SusMemoryRows.AMBER else SusMemoryRows.GREEN, t)
    }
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
    if (cals != null && cals.length() > 0) w("calendars")?.let { label ->
      prefs += row(R.id.btn_suslikCirclesCalendars, R.drawable.baseline_access_time_24, label, (0 until cals.length()).mapNotNull { cals.optJSONObject(it)?.optString("line") }.joinToString("\n"), SusMemoryRows.BLUE)
    }
    s.optJSONObject("asker_host")?.let { h -> w("askerHost")?.let { prefs += row(R.id.btn_suslikCirclesHost, R.drawable.baseline_link_24, it, listOfNotNull(h.optString("name").takeIf { n -> n.isNotEmpty() && h.opt("name") is String }, h.optString("line")).joinToString("\n"), SusMemoryRows.GREY) } }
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
      R.id.btn_suslikCirclesTripAdd -> editTrip(Circles.newId("tr_"), "")
    }
  }

  /** A trip: confirm a candidate, edit it (dates, country, city, typed as one line), or delete it; each a signed trip.confirm. */
  private fun trip(t: JSONObject) {
    val id = t.optString("id")
    val sha = t.optString("sha")
    val actions = ArrayList<Pair<String, () -> Unit>>()
    if (t.optString("state") == "candidate") w("confirm")?.let { actions += it to { confirmTrip(id, sha, null, false) } }
    w("edit")?.let { actions += it to { editTrip(id, SusCirclesStore.log(context())?.text(sha)?.let { c -> Circles.tripLine(c) }.orEmpty()) } }
    w("delete")?.let { actions += it to { confirmTrip(id, sha, null, true) } }
    if (actions.isEmpty()) return
    choose(actions.map { it.first }) { i -> actions[i].second() }
  }

  private fun editTrip(id: String, value: String) {
    // the title says what this is; the typed line's example sits in the empty field
    val title = w(if (value.isEmpty()) "addTrip" else "edit") ?: return
    ask(title, value, w("tripFormat") ?: title) { line ->
      val content = Circles.tripContent(line) ?: return@ask false
      val c = me.jagajaga.suslik.core.circles.CircleLog.newContent(content)
      confirmTrip(id, c.key, c.value, false)
      SusCirclesStore.log(context())?.putContent(c.key, content)
      true
    }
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

  /** The demo's captures (SusDemoLinks): the candidate trip's sheet ("trip") or the typed trip line ("addTrip"), once. */
  private fun demoSheet() {
    val open = demoOpen ?: return
    demoOpen = null
    UI.post({
      if (isDestroyed) return@post
      val trips = settings?.optJSONArray("trips")
      when (open) {
        "trip" -> (0 until (trips?.length() ?: 0)).mapNotNull { trips?.optJSONObject(it) }.firstOrNull { it.optString("state") == "candidate" }?.let { trip(it) }
        "addTrip" -> editTrip(Circles.newId("tr_"), "")
      }
    }, 800)
  }

  private fun change(leaf: Map<String, Any?>) {
    signed(w("save") ?: "", leaf["op"] as String, listOf(leaf), "POST", Circles.CHANGES, leaf["obj"] as String)
  }

  override fun load() {
    api("GET", Circles.STATE) { o ->
      state = o
      answer = answer ?: o
      SusCirclesStore.keepPresent(context(), true)
      SusCirclesStore.keepHost(context(), o.optString("asker_host").takeIf { o.opt("asker_host") is String })
      retitle()
      rebuild()
    }
    api("GET", Circles.SETTINGS) { o -> settings = o; answer = o; retitle(); rebuild(); demoSheet() }
    SusCirclesStore.refresh(context(), tdlib) { if (!isDestroyed) rebuild() }
  }
}
