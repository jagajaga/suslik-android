/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.people

import java.text.Collator
import java.util.Calendar
import java.util.Locale

/** One person in the People list (a named voice, or a registry person found by search). */
data class PersonEntry(
  val id: String,
  val name: String,
  val meetings: Int,
  /** ISO local time of the last meeting ("2026-10-29T15:15:00"), or null. */
  val lastSeen: String?,
  val company: String? = null,
  /** A built-in Telegram X accent (0 red … 6 pink); null picks one from the id. */
  val accent: Int? = null,
  val aliases: List<String> = emptyList(),
)

/** A voice nobody has named yet. */
data class VoiceEntry(val id: String, val label: String, val meetings: Int, val lastSeen: String?, val suggestion: String?)

data class PeopleList(val people: List<PersonEntry>, val unknown: List<VoiceEntry>)

/** One recording on a person's page. */
data class MeetingEntry(
  val id: String, val title: String, val start: String?, val durationS: Double?, val place: String?,
  val summary: String? = null, val emoji: String? = null, val accent: Int? = null,
)

/** A way to reach someone: kind is "phone", "email", or anything else the registry knows. */
data class Contact(val kind: String, val value: String)

data class NoteEntry(val path: String, val title: String, val snippet: String?, val own: Boolean)

/** Everything a person's page shows (its chats are found separately, by message search). */
data class PersonPage(
  val id: String,
  val name: String,
  val company: String?,
  val lastMet: String?,
  val accent: Int?,
  val voiceId: String?,
  /** The voice sample: clips and the meetings they come from. */
  val clips: Int,
  val clipMeetings: Int,
  val contacts: List<Contact>,
  val aliases: List<String>,
  val meetings: List<MeetingEntry>,
  /** The people-registry id (p_…), for notes; null when only the voice is known. */
  val registryId: String?,
  /** What the voice is built from (the voice section's list), newest first. */
  val samples: List<VoiceSample> = emptyList(),
  /** Voices that sound alike (for merging), from meeting-sync's similar[]. */
  val similar: List<VoiceChoice> = emptyList(),
  /** The voice is the owner's ("Not me" instead of "Not <name>"). */
  val owner: Boolean = false,
)

/** Pure helpers for the People screens (JVM-tested). */
object People {
  /** "Blake Ito" -> "BK", "Madonna" -> "M", "  " -> "?". */
  fun initials(name: String): String {
    val words = name.trim().split(Regex("\\s+")).filter { w -> w.any { it.isLetterOrDigit() } }
    if (words.isEmpty()) return "?"
    val first = words.first().first { it.isLetterOrDigit() }
    val last = if (words.size > 1) words.last().first { it.isLetterOrDigit() } else null
    return (first.toString() + (last?.toString() ?: "")).uppercase(Locale.getDefault())
  }

  /** The section letter a name is listed under: its first letter, "#" for anything else. */
  fun letter(name: String): String {
    val c = name.trim().firstOrNull() ?: return "#"
    return if (c.isLetter()) c.toString().uppercase(Locale.getDefault()) else "#"
  }

  /** Alphabetical sections ("#" last), names sorted within each the way the phone's language sorts them. */
  fun sections(people: List<PersonEntry>, locale: Locale = Locale.getDefault()): List<Pair<String, List<PersonEntry>>> {
    val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
    return people.groupBy { letter(it.name) }
      .toSortedMap { a, b -> if (a == "#") (if (b == "#") 0 else 1) else if (b == "#") -1 else collator.compare(a, b) }
      .map { (k, v) -> k to v.sortedWith { a, b -> collator.compare(a.name, b.name) } }
  }

  /** Local date parts of an ISO time, or null. */
  fun date(iso: String?): Triple<Int, Int, Int>? {
    if (iso == null || iso.length < 10) return null
    val y = iso.substring(0, 4).toIntOrNull() ?: return null
    val m = iso.substring(5, 7).toIntOrNull() ?: return null
    val d = iso.substring(8, 10).toIntOrNull() ?: return null
    if (m !in 1..12 || d !in 1..31) return null
    return Triple(y, m, d)
  }

  /** Milliseconds of an ISO local time (midnight when only the date is known), or null. */
  fun millis(iso: String?): Long? {
    val (y, m, d) = date(iso) ?: return null
    val cal = Calendar.getInstance()
    cal.clear()
    val time = iso!!.drop(11)
    cal.set(y, m - 1, d, time.take(2).toIntOrNull() ?: 0, time.drop(3).take(2).toIntOrNull() ?: 0)
    return cal.timeInMillis
  }

  /**
   * The row under a name: "4 meetings · last Oct 22 · Mapwise"; with one meeting just its date
   * ("1 meeting · Oct 29 · Company A"). [date] formats an ISO time.
   */
  fun subtitle(p: PersonEntry, date: (String) -> String, meetingWord: (Int) -> String, last: String): String = buildList {
    if (p.meetings > 0) add(meetingWord(p.meetings))
    p.lastSeen?.let(date)?.takeIf { it.isNotEmpty() }?.let { add(if (p.meetings > 1) "$last $it" else it) }
    p.company?.takeIf { it.isNotBlank() }?.let { add(it) }
  }.joinToString(" · ")

  /** "7 unknown voices · 3 with suggestions". */
  fun voicesSummary(unknown: List<VoiceEntry>, voices: (Int) -> String, suggested: (Int) -> String): String {
    val withSuggestion = unknown.count { it.suggestion != null }
    return listOfNotNull(voices(unknown.size), suggested(withSuggestion).takeIf { withSuggestion > 0 }).joinToString(" · ")
  }

  /** Whether a person matches a search: any word of the name or an alias starts with the query. */
  fun matches(p: PersonEntry, query: String): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    return (listOf(p.name) + p.aliases).any { s -> s.contains(q, ignoreCase = true) }
  }

  /** The names a person's chats are searched for: name and aliases, long enough to mean something, at most four. */
  fun searchNames(name: String, aliases: List<String>): List<String> =
    (listOf(name) + aliases).map { it.trim() }.filter { it.length >= 3 && it != "?" }.distinctBy { it.lowercase() }.take(4)

  /** "Sample · 9 clips from 2 meetings" pieces: (clips, meetings). */
  fun clipsLine(clips: Int, meetings: Int, clipWord: (Int) -> String, fromMeetings: (Int) -> String): String =
    if (meetings > 0) clipWord(clips) + " " + fromMeetings(meetings) else clipWord(clips)

  /** English plural: "1 meeting", "2 meetings". */
  fun en(n: Int, one: String, many: String) = "$n " + if (n == 1) one else many

  /** Russian plural: 1 встреча, 2 встречи, 5 встреч. */
  fun ru(n: Int, one: String, few: String, many: String): String {
    val m10 = n % 10
    val m100 = n % 100
    val w = when {
      m10 == 1 && m100 != 11 -> one
      m10 in 2..4 && m100 !in 12..14 -> few
      else -> many
    }
    return "$n $w"
  }

  /** A pseudo waveform for a voice (no waveform comes with the sample): 5-bit samples, stable per voice. */
  fun waveform(seed: String, count: Int = 128): ByteArray {
    var x = seed.hashCode().toLong() and 0xffffffffL
    if (x == 0L) x = 1
    return ByteArray(count) {
      x = (x * 1103515245L + 12345L) and 0x7fffffffL
      val base = 6 + (x % 26).toInt()
      // Speech-like: quieter at the start and end of the clip.
      val edge = minOf(it, count - 1 - it).coerceAtMost(4) // 0..4
      (base * (4 + edge) / 8).coerceIn(1, 31).toByte()
    }
  }
}
