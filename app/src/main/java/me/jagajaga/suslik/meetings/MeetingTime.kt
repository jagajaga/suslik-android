/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.meetings

import kotlin.math.abs

/**
 * When a row happened, for the order of a list and the time it shows (pure: JVM-tested, MeetingTimeTest).
 *
 * The Meetings list once showed two imported meetings as "now", above newer ones: their start was a wall-clock time
 * from a zone nine hours ahead read as local time, nine hours in the future, and a future time counted as "now". Since then the
 * server sends the start with its offset; here a time that has not come yet is never "now", and a meeting with no
 * start goes by when it reached the server and shows that date, never the current time.
 */
// feature: meetings
object MeetingTime {
  enum class Kind { NOW, TIME, DATE }

  private const val MINUTE = 60_000L

  /** A list row's label: "now" within a minute of [now] either way, today's time, else the date. */
  fun kind(now: Long, millis: Long, today: Boolean): Kind = when {
    abs(now - millis) < MINUTE -> Kind.NOW
    today -> Kind.TIME
    else -> Kind.DATE
  }

  /** A meeting's row: its start as [kind] says; with no start, the date it reached the server; else nothing. */
  fun meetingKind(now: Long, start: Long?, received: Long?, today: (Long) -> Boolean): Pair<Kind, Long>? = when {
    start != null -> kind(now, start, today(start)) to start
    received != null -> Kind.DATE to received
    else -> null
  }

  /** Where a meeting sorts: its start, else when it reached the server (seconds from the API, here millis). */
  fun sortKey(start: Long?, received: Long?): Long = start ?: received ?: 0L

  /** `received_at` (epoch seconds, maybe fractional) as millis; null when absent or not a time. */
  fun receivedMillis(seconds: Double?): Long? = seconds?.takeIf { it.isFinite() && it > 0 }?.let { (it * 1000).toLong() }
}
