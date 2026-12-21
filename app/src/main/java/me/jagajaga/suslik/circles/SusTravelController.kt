/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import android.view.View
import me.jagajaga.suslik.core.circles.Circles
import me.jagajaga.suslik.core.circles.Save
import me.jagajaga.suslik.core.circles.Signing
import me.jagajaga.suslik.memory.SusMemoryRows
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * Memory ▸ Travel (design: trips moved out of circle settings, audit 24 and 32): the trips the settings answer lists,
 * each with where and when. One Suslik found itself only ever says "Not right?"; one he added or confirmed opens confirm
 * (a candidate), edit and delete; "Add a trip" adds one. Each is one signed trip.confirm (POST /api/v1/circles/changes),
 * as before on Settings ▸ Circles. Reached from the Memory page once circles is set up on this phone.
 */
// feature: circles.trips
class SusTravelController(context: Context, tdlib: Tdlib, private var demoOpen: String? = null) : SusCirclesBase(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikTravel
  override fun getName(): CharSequence = title().orEmpty()

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val s = answer ?: return@buildList
    val log = SusCirclesStore.log(context()) ?: return@buildList
    banners()
    val rows = ArrayList<ListItem>()
    val trips = s.optJSONArray("trips")
    if (trips != null) for (i in 0 until trips.length()) {
      val t = trips.optJSONObject(i) ?: continue
      // a trip Suslik found (suslik#247): where and when, its line, and only "Not right?" behind it
      if (isFoundTrip(t)) {
        foundTripPlace(t)?.let { (place, days) ->
          said("found.trip", "place" to place, "dates" to days)?.let { rows += row(R.id.btn_suslikCirclesTrip, R.drawable.baseline_flight_24, it, line(t, "line"), SusMemoryRows.AMBER, t) }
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
      rows += row(R.id.btn_suslikCirclesTrip, R.drawable.baseline_flight_24, title, lines, if (candidate) SusMemoryRows.AMBER else SusMemoryRows.GREEN, t)
    }
    // trips come only from a contour whose name he signed: a server that takes no names yet offers no trip at all
    if (!takesNames()) return@buildList
    if (rows.isEmpty()) said("travel.none")?.let { rows += textBlock(R.id.btn_suslikCirclesTripsNone, null, it) }
    w("addTrip")?.let { rows += button(R.id.btn_suslikCirclesTripAdd, R.drawable.baseline_add_24, it) }
    addCard(rows)
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikCirclesTrip -> (payload(v.tag as? ListItem) as? JSONObject)?.let { trip(it) }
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

  private fun candidate(): JSONObject? = answer?.optJSONArray("trips")?.let { trips ->
    (0 until trips.length()).mapNotNull { trips.optJSONObject(it) }.firstOrNull { it.optString("state") == "candidate" && !isFoundTrip(it) }
  }

  /** The demo's captures (SusDemoLinks), once: the candidate trip's sheet ("trip"), a new trip's page with its first-day picker ("addTrip"), or the candidate's page ("editTrip"). */
  private fun demoSheet() {
    val open = demoOpen ?: return
    demoOpen = null
    UI.post({
      if (isDestroyed) return@post
      when (open) {
        "trip" -> candidate()?.let { trip(it) }
        "addTrip" -> navigateTo(SusTripController(context(), tdlib, Circles.newId("tr_"), null, answer))
        "editTrip" -> candidate()?.let { navigateTo(SusTripController(context(), tdlib, it.optString("id"), it.optString("sha"), answer)) }
      }
    }, 800)
  }

  override fun load() = loadWithLog(Circles.SETTINGS) { demoSheet() }

  companion object {
    private val cw get() = SusCirclesStore.words

    /** The page's name and what is on it, the app's own words: the Memory page's row and this page say the same. */
    @JvmStatic fun title(): String? = cw.said("travel.title")

    @JvmStatic fun rowLine(): String? = cw.said("travel.line")

    /** The Memory page's row opens Travel only where circles is set up on this phone: trips are circles' (trip.confirm). */
    @JvmStatic fun shown(c: Context): Boolean = SusCirclesStore.joined(c)
  }
}
