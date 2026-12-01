/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notes

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** The notes vault (design 10 and 11), for the offline demo. */
object NotesDemo {
  private fun day(iso: String): Long = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { timeZone = TimeZone.getDefault() }.parse(iso)!!.time / 1000

  private val today: String get() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

  private class Demo(val path: String, val mtime: Long, val markdown: String, val personId: String? = null, val meetingId: String? = null)

  private val notes: List<Demo> by lazy {
    listOf(
      Demo("People/Blake Ito.md", day("2026-10-29 18:20"), """
        # Blake Ito
        Works at Company A. Met at [[Event 1]].

        ## Notes
        - Point 1
        - Point 2, see [[Note 3]]
        - Point 3, with [[Celeste Jarvis]]

        > “Quote 1.”

        ## Next steps
        - Item 1
        - Item 2, see [[Note 4]]
      """.trimIndent(), personId = "p_blake"),
      Demo("Real Meetings/Meeting 1.md", day("2026-10-29 17:40"), """
        # Meeting 1
        With [[Blake Ito]]. Summary 1, with **bold text**.

        ## Follow-ups
        - [ ] Item 1
        - [ ] Item 2
        - [x] Intro to [[Celeste Jarvis]]
      """.trimIndent(), meetingId = me.jagajaga.suslik.meetings.MeetingsDemo.PITCH),
      Demo("Projects/Note 2.md", day("2026-10-27 12:00"), """
        # Note 2
        A list.

        1. [[Blake Ito]] — Company A
        2. Company B
        3. Company C

        > [!note] Keep it short
        > Callout text.
      """.trimIndent()),
      Demo("Daily/2026-10-29.md", day("2026-10-27 09:00"), """
        # 2026-10-29
        - Meeting with [[Blake Ito]]
        - Draft [[Note 2]]
      """.trimIndent()),
      Demo("People/Celeste Jarvis.md", day("2026-10-20 10:00"), "# Celeste Jarvis\nPerson A.", personId = "p_celeste"),
      Demo("Projects/Event 1.md", day("2026-10-12 10:00"), "# Event 1\n- Met Blake Ito\n- Item 1"),
      Demo("Projects/Note 3.md", day("2026-10-15 10:00"), """
        # Note 3
        Plan for **Q1**, kept as a table.[^1]

        | Item | Owner | Status | Due | Budget | Notes |
        |:-----|:-----:|:------:|----:|-------:|:------|
        | Item 1 | [[Blake Ito]] | ✅ Done | Jan 12 | 1,200 | Signed, see [site](https://example.com) |
        | Item 2 | [[Celeste Jarvis\|Celeste]] | 🟡 Open | Feb 3 | 950 | Waiting for **feedback** on draft 2 |
        | Item 3 | Team | 🔴 Late | Mar 30 | 12,400 | Uses `a \| b` split; ~~old plan~~ |
        | Item 4 | | | | | |

        Prices are in \*thousands\*, not *units*.

        - [x] Draft the plan
        - [ ] Review with the team
          - [ ] Item 2 first
          continued under it

        [^1]: Made-up data for the demo.
      """.trimIndent()),
      Demo("Projects/Note 4.md", day("2026-10-25 10:00"), "# Note 4\nText."),
    )
  }

  private fun daily(): Demo = Demo("Daily/$today.md", System.currentTimeMillis() / 1000 - 3600, """
    # $today
    - 09:30 Call with Blake
    - Write to Celeste so she meets Victor more often
    - Read [[Note 4]]
  """.trimIndent())

  private fun all(): List<Demo> = notes + daily()

  /** Folder sizes as on the owner's vault. */
  private val folders = listOf("Daily" to 400, "Gmail" to 12000, "People" to 600, "Projects" to 90, "Real Meetings" to 1200, "Telegram" to 1500)

  /** Notes the demo has "opened lately" (Recent on the Notes page). */
  val recent: List<NoteRow> get() = listOf("Real Meetings/Meeting 1.md", "People/Blake Ito.md", "Projects/Note 2.md")
    .map { p -> notes.first { it.path == p }.let { row(it) } }

  private fun title(d: Demo) = NoteRow.titleOf(d.path)
  private fun row(d: Demo) = NoteRow(d.path, title(d), d.mtime, null)
  private fun rows(list: List<Demo>) = JSONArray(list.map { row(it).toJson() })

  private fun links(d: Demo): JSONObject {
    val o = JSONObject()
    Regex("\\[\\[([^\\]|#\\\\]+)").findAll(d.markdown).forEach { m ->
      val t = m.groupValues[1].trim()
      o.put(t, all().firstOrNull { title(it).equals(t, true) }?.path ?: JSONObject.NULL)
    }
    return o
  }

  private fun note(d: Demo): String {
    val back = all().filter { it !== d && it.markdown.contains("[[" + title(d)) }.sortedByDescending { it.mtime }
    return JSONObject().put("path", d.path).put("title", title(d)).put("markdown", d.markdown).put("links", links(d))
      .put("backlinks", rows(back)).put("personId", d.personId ?: JSONObject.NULL).put("meetingId", d.meetingId ?: JSONObject.NULL)
      .put("mtime", d.mtime).toString()
  }

  private fun query(path: String, key: String): String = Uri.parse("demo://x$path").getQueryParameter(key).orEmpty()

  /** Blake's two meetings (note 11: "2 meetings", "Last meeting"). */
  fun personMeetings(personId: String): List<me.jagajaga.meetingsync.RemoteRecording> = if (personId != "p_blake") emptyList() else listOf(
    me.jagajaga.meetingsync.RemoteRecording(me.jagajaga.suslik.meetings.MeetingsDemo.PITCH, "Voice 261029_170000.m4a", "done", "done", "Meeting 1", "2026-10-29T17:00:00", 1518.0, null),
    me.jagajaga.meetingsync.RemoteRecording("r-la", "Voice 261012_190000.m4a", "done", "done", "Event 1", "2026-10-12T19:00:00", 3600.0, null),
  )

  /** The gateway's /api/v1/notes answers for the demo; null for other paths. */
  fun answer(path: String): String? {
    if (!path.startsWith("/api/v1/notes")) return null
    val route = path.substringBefore('?')
    return when {
      route == "/api/v1/notes" -> {
        val dir = query(path, "dir").trim('/')
        if (dir.isEmpty()) JSONObject().put("dir", "").put("folders", JSONArray(folders.map { (n, c) -> JSONObject().put("name", n).put("path", n).put("count", c) }))
          .put("notes", JSONArray()).toString()
        else JSONObject().put("dir", dir).put("folders", JSONArray())
          .put("notes", rows(all().filter { it.path.substringBeforeLast('/') == dir }.sortedByDescending { it.mtime })).toString()
      }
      route == "/api/v1/notes/search" -> {
        val q = query(path, "q").trim()
        val hits = all().filter { q.isNotEmpty() && (title(it).contains(q, true) || it.markdown.contains(q, true)) }
        JSONObject().put("notes", JSONArray(hits.map { d ->
          val at = d.markdown.indexOf(q, ignoreCase = true).coerceAtLeast(0)
          row(d).toJson().put("snippet", d.markdown.substring((at - 30).coerceAtLeast(0), (at + 60).coerceAtMost(d.markdown.length)).replace(Regex("\\s+"), " "))
        })).toString()
      }
      // Other paths: the engine's demo answers them as the gateway does (sus DemoWorkspace: workspace documents, errors).
      route == "/api/v1/notes/note" -> all().firstOrNull { it.path == query(path, "path") }?.let(::note)
      route == "/api/v1/notes/daily" -> JSONObject().put("note", if (query(path, "date") == today) row(daily()).toJson() else JSONObject.NULL).toString()
      route.startsWith("/api/v1/notes/person/") -> {
        val own = notes.firstOrNull { it.personId == Uri.decode(route.substringAfterLast('/')) }
        JSONObject().put("note", own?.let { row(it).toJson() } ?: JSONObject.NULL)
          .put("mentions", rows(if (own == null) emptyList() else all().filter { it.markdown.contains("[[" + title(own)) })).toString()
      }
      route.startsWith("/api/v1/notes/meeting/") -> JSONObject().put("notes", rows(notes.filter { it.meetingId == Uri.decode(route.substringAfterLast('/')) })).toString()
      else -> null
    }
  }
}
