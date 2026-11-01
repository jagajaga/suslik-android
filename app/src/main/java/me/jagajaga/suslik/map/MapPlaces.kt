/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.map

import kotlin.math.abs
import kotlin.math.cos

/** A meeting on the map: where and when. */
data class MapPoint(val id: String, val title: String, val label: String, val lat: Double, val lng: Double, val start: String?)

/** Meetings at one place (same address, or within a few tens of metres). */
data class MapPlace(val label: String, val lat: Double, val lng: Double, val meetings: List<MapPoint>) {
  /** "100 Example St" */
  val name: String get() = label.substringBefore(',').trim().ifEmpty { label }
  /** "Portland" (what follows the first part of the address). */
  val area: String get() = label.substringAfter(',', "").split(',').map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.any(Char::isDigit) }.orEmpty()
}

/** Map decisions, free of MapLibre and Android so they are unit-tested. */
object MapPlaces {
  /** ~30 m: recordings closer than this with the same address are one place. */
  private const val SAME_SPOT = 0.0003

  /** Places, newest meeting first inside each; places in order of their newest meeting. */
  fun group(points: List<MapPoint>): List<MapPlace> {
    val out = ArrayList<MutableList<MapPoint>>()
    for (p in points) {
      val home = out.firstOrNull { g ->
        val f = g[0]
        f.label.trim().equals(p.label.trim(), true) && abs(f.lat - p.lat) < SAME_SPOT * 10 && abs(f.lng - p.lng) < SAME_SPOT * 10 ||
          abs(f.lat - p.lat) < SAME_SPOT && abs(f.lng - p.lng) < SAME_SPOT
      }
      if (home != null) home.add(p) else out.add(arrayListOf(p))
    }
    return out.map { g ->
      val sorted = g.sortedByDescending { it.start ?: "" }
      MapPlace(sorted[0].label, g.map { it.lat }.average(), g.map { it.lng }.average(), sorted)
    }.sortedByDescending { it.meetings[0].start ?: "" }
  }

  /** The header line: "36 meetings in 9 places". */
  fun summary(places: List<MapPlace>, en: Boolean): String {
    val m = places.sumOf { it.meetings.size }
    val p = places.size
    return if (en) "$m ${if (m == 1) "meeting" else "meetings"} in $p ${if (p == 1) "place" else "places"}"
    else "${ru(m, "встреча", "встречи", "встреч")} в ${ru(p, "месте", "местах", "местах")}"
  }

  fun meetingsLabel(n: Int, en: Boolean): String = if (en) "$n ${if (n == 1) "meeting" else "meetings"}" else ru(n, "встреча", "встречи", "встреч")

  private fun ru(n: Int, one: String, few: String, many: String): String {
    val m10 = n % 10
    val m100 = n % 100
    return "$n " + when {
      m10 == 1 && m100 != 11 -> one
      m10 in 2..4 && m100 !in 12..14 -> few
      else -> many
    }
  }

  /** The place to show first: the one with [focus] (a meeting id), else the newest meeting's. */
  fun initial(places: List<MapPlace>, focus: String?): MapPlace? =
    places.firstOrNull { pl -> focus != null && pl.meetings.any { it.id == focus } } ?: places.firstOrNull()

  /** Places around [center] (within [km]) to fit the first view to: the city, not the whole world. */
  fun around(places: List<MapPlace>, center: MapPlace, km: Double = 40.0): List<MapPlace> = places.filter {
    val dLat = (it.lat - center.lat) * 111.0
    val dLng = (it.lng - center.lng) * 111.0 * cos(Math.toRadians(center.lat))
    dLat * dLat + dLng * dLng <= km * km
  }

  /** Search: meetings whose title or place matches. */
  fun filter(points: List<MapPoint>, query: String): List<MapPoint> {
    val q = query.trim()
    if (q.isEmpty()) return points
    return points.filter { it.title.contains(q, true) || it.label.contains(q, true) }
  }
}
