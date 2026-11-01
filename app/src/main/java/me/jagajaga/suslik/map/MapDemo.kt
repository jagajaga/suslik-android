/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.map

import me.jagajaga.meetingsync.PlaceInfo
import me.jagajaga.meetingsync.RemoteRecording

/** The meetings map (design 17) for the offline demo: 36 meetings in 9 places, most of them in Portland. */
object MapDemo {
  private class Place(val label: String, val lat: Double, val lng: Double, val count: Int)

  // Invented places (made-up street, generic labels, coordinates rounded to 3 decimals).
  private val places = listOf(
    Place("100 Example St, Portland", 45.523, -122.676, 5),
    Place("Book café, Pearl District", 45.531, -122.682, 7),
    Place("Rooftop bar, Pearl District", 45.527, -122.684, 5),
    Place("Hotel lobby, Old Town", 45.524, -122.671, 8),
    Place("City park, Portland", 45.510, -122.716, 3),
    Place("Corner brewery, Portland", 45.505, -122.655, 2),
    Place("Riverside café, Vancouver", 45.626, -122.673, 2),
    Place("Coffee bar, Seattle", 47.610, -122.334, 2),
    Place("Hotel lobby, Chicago", 41.882, -87.628, 2),
  )

  private val example = listOf(
    Triple("The future of small bookshops in the AI era", "📚", "Long evening talk about what keeps people reading."),
    Triple("Meeting 1", "🗓️", "Summary 1."),
    Triple("Bakery tour and the bread oven", "🥖", "Walked the kitchen, agreed on a tasting in December."),
    Triple("Meeting 4", "☕", "Summary 4."),
    Triple("Meeting 5", "📈", "Summary 5."),
  )

  /** Emoji and a one-line summary for the demo rows (the server's own summaries in real use). */
  val looks = HashMap<String, Pair<String, String>>()

  val recordings: List<RemoteRecording> by lazy {
    val out = ArrayList<RemoteRecording>()
    var n = 0
    places.forEachIndexed { p, place ->
      for (i in 0 until place.count) {
        val id = if (p == 0 && i == 1) me.jagajaga.suslik.meetings.MeetingsDemo.PITCH else "m$p-$i"
        val day = 30 - (n % 28)
        val (title, emoji, summary) = if (p == 0) example[i] else Triple("Meeting at " + place.label.substringBefore(','), "🎙", "Notes and the transcript are ready.")
        val date = if (p == 0) listOf("2026-10-17T20:00:00", "2026-10-29T17:00:00", "2026-10-12T11:00:00", "2026-10-06T10:30:00", "2026-09-27T14:00:00")[i]
          else "2026-10-%02dT1%d:00:00".format(day.coerceIn(1, 28), i % 10)
        looks[id] = emoji to summary
        // A few metres apart, as real recordings at one address are.
        out.add(RemoteRecording(id, "Voice $id.m4a", "done", "done", title, date, 1800.0 + i * 300, null,
          PlaceInfo(place.label, place.lat + i * 0.00002, place.lng - i * 0.00002)))
        n++
      }
    }
    out
  }
}
