package me.jagajaga.suslik.meetings

import me.jagajaga.suslik.meetings.MeetingTime.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MeetingTimeTest {
  // 2026-11-24 21:58 UTC, when the list was looked at.
  private val now = 1_795_557_480_000L
  private val min = 60_000L
  private val hour = 60 * min

  @Test
  fun aTimeStillToComeIsNeverNow() {
    // A wall-clock "21:05" from a zone nine hours ahead, read as local time. It was "now" and topped the list.
    assertEquals(Kind.TIME, MeetingTime.kind(now, now + 7 * hour, today = true))
    assertEquals(Kind.DATE, MeetingTime.kind(now, now + 11 * hour, today = false))
    assertEquals(Kind.TIME, MeetingTime.kind(now, now + min, today = true))
  }

  @Test
  fun nowIsWithinAMinuteEitherWay() {
    assertEquals(Kind.NOW, MeetingTime.kind(now, now, today = true))
    assertEquals(Kind.NOW, MeetingTime.kind(now, now - 59_999, today = true))
    assertEquals(Kind.NOW, MeetingTime.kind(now, now + 59_999, today = true)) // a server clock a little ahead
    assertEquals(Kind.TIME, MeetingTime.kind(now, now - min, today = true))
    assertEquals(Kind.DATE, MeetingTime.kind(now, now - 30 * hour, today = false))
  }

  @Test
  fun aMeetingWithoutStartShowsTheDateItArrivedNeverNow() {
    val arrived = now - 30_000 // reached the server half a minute ago: still a date, not "now" nor a time
    assertEquals(Kind.DATE to arrived, MeetingTime.meetingKind(now, null, arrived) { true })
    assertEquals(Kind.TIME to now - 2 * hour, MeetingTime.meetingKind(now, now - 2 * hour, arrived) { true })
    assertEquals(Kind.DATE to now - 30 * hour, MeetingTime.meetingKind(now, now - 30 * hour, arrived) { false })
    assertNull(MeetingTime.meetingKind(now, null, null) { true })
  }

  @Test
  fun newestStartFirstAndUndatedByArrival() {
    data class R(val name: String, val start: Long?, val received: Long?)
    val rows = listOf(
      R("olya", now - 12 * hour, now - 11 * hour),
      R("library", now - 3 * hour, now - 2 * hour),
      R("queued", null, now - 90 * min), // not dated yet: where it arrived
      R("supplier", now - 56 * min, now - 5 * min),
      R("pitch", now - 2 * hour + 7 * min, now - 75 * min),
      R("nothing", null, null),
    )
    assertEquals(listOf("supplier", "queued", "pitch", "library", "olya", "nothing"),
      rows.sortedByDescending { MeetingTime.sortKey(it.start, it.received) }.map { it.name })
  }

  @Test
  fun receivedAtIsSecondsFromTheServer() {
    assertEquals(1_795_553_391_757L, MeetingTime.receivedMillis(1795553391.757412))
    assertNull(MeetingTime.receivedMillis(null))
    assertNull(MeetingTime.receivedMillis(Double.NaN))
    assertNull(MeetingTime.receivedMillis(Double.POSITIVE_INFINITY))
    assertNull(MeetingTime.receivedMillis(0.0))
  }
}
