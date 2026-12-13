/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.meetings

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Sample meetings for the offline demo (server "demo"), as in design 03-07, answered in meeting-sync's own JSON
 * so the screens parse them like the real thing. Never used when signed in to a real server.
 */
object MeetingsDemo {
  const val PITCH = "demo-meeting-1"

  private class Rec(val id: String, val title: String, val start: String, val duration: Int, val summary: String, val emoji: String)

  private fun today(h: Int, m: Int): String {
    val c = Calendar.getInstance()
    c.set(Calendar.HOUR_OF_DAY, h); c.set(Calendar.MINUTE, m); c.set(Calendar.SECOND, 0)
    return SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(c.time)
  }

  private val recs by lazy {
    listOf(
      Rec("demo-startup", "Meeting 2", today(18, 57), 6130, "Summary 2.", "🚀"),
      Rec("demo-inkind", "Meeting 3", today(16, 8), 2271, "Summary 3.", "🤝"),
      Rec(PITCH, "Meeting 1", "2026-10-29T15:15:00", 1518, "Summary 1.", "🗓️"),
      Rec("demo-kestrel", "Kestrel growth: signups and B2B outreach", "2026-10-26T11:00:00", 7890, "Weekly call. Decided to test two signup pages and pause the paid ads.", "📈"),
      Rec("demo-greenhouse", "Greenhouse supplier showroom tour", "2026-10-25T16:30:00", 3972, "Walked through the seedling line.", "☀️"),
      Rec("demo-caterers", "Meeting 6", "2026-10-25T10:00:00", 3124, "Summary 6.", "🍽️"),
      Rec("demo-bookshops", "The future of small bookshops in the AI era", "2026-10-17T20:30:00", 1180, "Long evening talk about what keeps people reading.", "📚"),
    )
  }

  /** A demo recording for a chat started from it (the demo's /api/v1/discussions; the gateway does this for real). */
  fun contextMeeting(id: String): me.jagajaga.suslik.core.MeetingContextText.Meeting? = recs.firstOrNull { it.id == id }?.let { r ->
    val date = runCatching {
      SimpleDateFormat("MMM d", Locale.getDefault())
        .format(SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).parse(r.start)!!)
    }.getOrDefault("")
    me.jagajaga.suslik.core.MeetingContextText.Meeting(r.id, r.title, date, r.duration.toDouble())
  }

  /** The emoji a demo recording shows (the real ones get theirs from [MeetingLook]). */
  fun emoji(id: String): String? = recs.firstOrNull { it.id == id }?.emoji

  private const val YOU = 1
  private const val BLAKE = 2
  private const val UNKNOWN = 3
  /** The owner again: diarization split one of your lines off as a speaker of its own (the People tab shows one "You"). */
  private const val YOU_TOO = 4

  /** (start, speaker, text); each line lasts until the next. Totals: you 11:40, Blake 9:12, Speaker 3 4:26 (design 07). */
  private val lines = listOf(
    Triple(0, BLAKE, "Line 1."),
    Triple(38, YOU_TOO, "Line 2."),
    Triple(150, BLAKE, "Line 3."),
    Triple(205, YOU, "Line 4."),
    Triple(290, UNKNOWN, "Line 5."),
    Triple(352, YOU, "Line 6."),
    Triple(420, BLAKE, "Line 7."),
    Triple(470, UNKNOWN, "Line 8."),
    Triple(500, BLAKE, "Line 9."),
    Triple(542, BLAKE, "Line 10."),
    Triple(549, YOU, "Line 11."),
    Triple(561, BLAKE, "Line 12."),
    Triple(574, UNKNOWN, "Line 13."),
    Triple(588, YOU, "Line 14."),
    Triple(602, BLAKE, "Line 15."),
    Triple(615, YOU, "Line 16."),
    Triple(627, BLAKE, "Line 17."),
    Triple(640, YOU, "Line 18."),
    Triple(760, BLAKE, "Line 19."),
    Triple(905, UNKNOWN, "Line 20."),
    Triple(1065, YOU, "Line 21."),
    Triple(1150, BLAKE, "Line 22."),
    Triple(1266, YOU, "Line 23."),
    Triple(1400, BLAKE, "Line 24."),
    Triple(1460, YOU, "Line 25."),
  )

  /**
   * A day's list (settings/demo-meetings-day), times kept relative to now: two Fireflies imports dated in a zone
   * nine hours ahead of this phone (their offset is this phone's + 9 h), recordings in this phone's zone, one still
   * being transcribed with no start yet, and one from a server that sent no offset. Such imports once showed "now"
   * above the newest meeting; now newest start first, the undated one where it arrived, with its date.
   */
  @Volatile var day = false

  private fun dayList(): JSONObject {
    val now = System.currentTimeMillis()
    val here = java.util.TimeZone.getDefault().getOffset(now) / 60_000
    fun at(minutesAgo: Int, offset: Int): String {
      val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
      f.timeZone = java.util.TimeZone.getTimeZone("UTC")
      val wall = f.format(java.util.Date(now - minutesAgo * 60_000L + offset * 60_000L))
      return wall + (if (offset < 0) "-" else "+") + String.format(Locale.US, "%02d:%02d", Math.abs(offset) / 60, Math.abs(offset) % 60)
    }
    fun row(id: String, title: String?, start: String?, duration: Int?, summary: String?, source: String, receivedAgo: Int,
            status: String = "done", filename: String = "$id.m4a") = JSONObject().put("id", id).put("status", status).put("stage", if (status == "done") "done" else "transcribing")
      .put("filename", filename).put("meeting_start", start ?: JSONObject.NULL).put("duration_s", duration ?: JSONObject.NULL)
      .put("title", title ?: JSONObject.NULL).put("summary", summary ?: JSONObject.NULL).put("source", source)
      .put("received_at", (now - receivedAgo * 60_000L) / 1000.0).put("place", JSONObject.NULL)
    val yesterday = Calendar.getInstance().apply { add(Calendar.DATE, -1); set(Calendar.HOUR_OF_DAY, 10); set(Calendar.MINUTE, 23); set(Calendar.SECOND, 0) }
    return JSONObject().put("recordings", JSONArray()
      .put(row("day-pitch", "Bakery co-op plan rehearsal with the board", at(113, here + 540), 2421,
        "Adrian walked the board through the bakery co-op plan: Hannah, Theo and Mila asked questions.", "fireflies", 70))
      .put(row("day-library", "Library volunteers feedback from Northwind", at(178, here + 540), 2986,
        "Adrian, speaking on behalf of the library volunteers, met with Ann Lee of Northwind.", "fireflies", 125))
      .put(row("day-supplier", "Ответ поставщику и сравнение с другими пекарнями", at(57, here), 3328,
        "Адриан (сейчас в командировке) и Глеб обсуждали, как ответить поставщику.", "phone", 4))
      .put(row("day-queued", null, null, null, null, "phone", 2, status = "processing", filename = "Call with Глеб (2).m4a"))
      // one the server could not process: its plain reason is shown, its raw error never
      .put(row("day-failed", null, null, null, null, "phone", 30, status = "failed", filename = "Pocket recording.m4a")
        .put("reason", "No speech was heard in this recording.").put("error", "TranscriptionError: empty transcript (exit 3)"))
      .put(row("day-nina", "Дружеский созвон с Ниной после долгого перерыва", at(245, here), 2594,
        "Личный разговор Адриана с подругой Ниной (Speaker 1), с которой они давно не виделись.", "phone", 200))
      .put(row("day-kitchen", "Ремонт кухни: смета, сроки и выбор плитки", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(yesterday.time),
        623, "Дружеский созвон Адриана и Тимура Образцова.", "phone", 1500)))
  }

  private fun list(): JSONObject = if (day) dayList() else JSONObject().put("recordings", JSONArray().apply {
    recs.forEach { r ->
      put(JSONObject().put("id", r.id).put("status", "done").put("stage", "done").put("filename", "Voice ${r.id}.m4a")
        .put("meeting_start", r.start).put("duration_s", r.duration).put("title", r.title).put("summary", r.summary)
        .put("place", if (r.id == PITCH) JSONObject().put("label", "Google Meet") else JSONObject.NULL))
    }
  })

  private fun detail(id: String): JSONObject? {
    val r = recs.firstOrNull { it.id == id } ?: return null
    val o = JSONObject().put("id", r.id).put("title", r.title).put("meeting_start", r.start).put("duration_s", r.duration)
      .put("audio", "/v1/recordings/${r.id}/audio")
    if (id != PITCH) {
      return o.put("summary", JSONObject().put("description", r.summary).put("key_points", JSONArray()).put("action_items", JSONArray()))
        .put("speakers", JSONArray().put(JSONObject().put("speaker", YOU).put("label", "You").put("person", "owner").put("named", true).put("owner", true)))
        .put("turns", JSONArray().put(JSONObject().put("speaker", YOU).put("start", 0).put("end", r.duration).put("text", r.summary)))
    }
    return o
      .put("summary", JSONObject()
        .put("description", "Summary 1.")
        .put("key_points", JSONArray(listOf("Point 1.",
          "Point 2.", "Point 3.")))
        .put("action_items", JSONArray()
          .put(JSONObject().put("task", "Item 1").put("owner", "You").put("due", "by Friday"))
          .put(JSONObject().put("task", "Item 2").put("owner", "Blake").put("due", "next week"))))
      .put("speakers", JSONArray()
        .put(changed(YOU, JSONObject().put("speaker", YOU).put("label", "You").put("person", "owner").put("named", true).put("owner", true)))
        .put(changed(BLAKE, JSONObject().put("speaker", BLAKE).put("label", "Blake Ito").put("person", "v_blake").put("named", true).put("voice", "v_blake")))
        .put(named(PITCH, UNKNOWN)?.takeIf { it.first.isNotEmpty() }?.let { (name, person) ->
          JSONObject().put("speaker", UNKNOWN).put("label", name).put("person", person).put("named", true).put("voice", "v_u3")
        } ?: JSONObject().put("speaker", UNKNOWN).put("label", "Speaker 3").put("person", "v_u3").put("named", false).put("voice", "v_u3")
          .put("guess", GUESS))
        .put(changed(YOU_TOO, JSONObject().put("speaker", YOU_TOO).put("label", "You").put("person", "owner").put("named", true).put("owner", true))))
      .put("turns", JSONArray().apply {
        lines.forEachIndexed { i, (start, sp, text) ->
          val end = if (i + 1 < lines.size) lines[i + 1].first else r.duration
          put(JSONObject().put("speaker", sp).put("start", start).put("end", end).put("text", text))
        }
      })
      .put("place_detail", JSONObject().put("label", "Google Meet"))
      .put("calendar", JSONObject().put("title", "Adrian <> Blake").put("location", "Google Meet")
        .put("attendees", JSONArray(listOf("Blake Ito", "Lydia Haven"))))
  }

  /** What meeting-sync's transcript matching says Speaker 3 is (match.py). */
  private val GUESS get() = JSONObject().put("name", "Lydia Haven").put("invitee", true).put("confidence", 0.88).put("person_id", "demo-lydia")
    .put("evidence", "Blake: «Lydia, anything from your side?», then Speaker 3 answers")

  private fun voice(id: String): JSONObject = JSONObject().put("id", id).put("label", "Speaker 3").put("meetings", 2)
    .put("suggestions", JSONArray()
      .put(JSONObject().put("name", "Conrad Doyle").put("person_id", "demo-conrad").put("voice", 0.82).put("meetings", 2).put("evidence", JSONArray().put("Calendar: on this call")))
      .put(JSONObject().put("name", "Frederico Rios").put("person_id", "demo-frederico").put("voice", 0.41).put("meetings", 3).put("evidence", JSONArray().put("3 meetings"))))

  // ---------------------------------------------------------------- naming jobs (meeting-sync's voice tasks, ?async=true)

  private class Job(val id: String, val kind: String, val asked: JSONObject, val voice: String?, val name: String?, val start: Long,
                    val frozenAt: Long?, val failAt: Long) {
    fun json(): JSONObject = me.jagajaga.suslik.core.VoiceNaming.demoTask(id, kind, asked, voice, name,
      frozenAt ?: (System.currentTimeMillis() - start), failAt)
    fun done() = json().optString("status") == "done"
  }

  private val jobs = LinkedHashMap<String, Job>()
  private var jobSeq = 0

  /** The next naming stays at this point of the job (ms after its start) for captures; [failNext] fails it at 3 s. */
  @Volatile var freezeNext: Long? = null
  @Volatile var failNext = false

  /** Back to the sample data: no namings made. */
  fun resetNamings() {
    synchronized(jobs) { jobs.clear() }
    freezeNext = null
    failNext = false
  }

  private val SPEAKER_CHANGE = Regex("^/v1/recordings/([^/]+)/speakers/(\\d+)/(name|not)$")
  private val VOICE_CHANGE = Regex("^/v1/voices/([^/]+)/(name|not)$")

  /** A naming asked with ?async=true: a job, answered as meeting-sync's 202 task with the gateway's `asked`. */
  private fun startJob(p: String, body: String?): JSONObject? {
    val sm = SPEAKER_CHANGE.find(p)
    val vm = VOICE_CHANGE.find(p)
    if (sm == null && (vm == null || vm.groupValues[1] == "tasks")) return null
    val b = runCatching { JSONObject(body ?: "{}") }.getOrDefault(JSONObject())
    fun s(k: String) = b.optString(k).takeIf { it.isNotBlank() }
    val rec = sm?.groupValues?.get(1)
    val speaker = sm?.groupValues?.get(2)?.toInt()
    val kind = sm?.groupValues?.get(3) ?: vm!!.groupValues[2]
    val voice = if (sm != null) (if (rec == PITCH && speaker == UNKNOWN) "v_u3" else "v_${rec}_$speaker") else vm!!.groupValues[1]
    val asked = JSONObject().put("action", kind).put("recording", rec ?: JSONObject.NULL).put("speaker", speaker ?: JSONObject.NULL)
      .put("voice", if (sm != null) JSONObject.NULL else voice).put("person", s("person_id") ?: s("person") ?: JSONObject.NULL)
      .put("name", s("name") ?: JSONObject.NULL).put("at", System.currentTimeMillis() / 1000)
    val job = Job("vt-demo-" + (++jobSeq), kind, asked, voice, s("name"), System.currentTimeMillis(), freezeNext, if (failNext) 3000L else 0L)
    synchronized(jobs) { jobs[job.id] = job }
    android.util.Log.i("Suslik", "demo naming job ${job.id} $p $body" + (job.frozenAt?.let { " (frozen at $it ms)" } ?: ""))
    return job.json()
  }

  /** Speaker [speaker] of [rec] as the demo's namings left it: (name, person) once named, null when unnamed again. */
  private fun named(rec: String, speaker: Int): Pair<String, String>? {
    val last = synchronized(jobs) { jobs.values.toList() }.lastOrNull { j ->
      j.asked.optString("recording") == rec && j.asked.optInt("speaker", -1) == speaker && j.done()
    } ?: return null
    return if (last.kind == "not") Pair("", "") else Pair(last.name ?: "", last.asked.optString("person").ifBlank { last.voice ?: "" })
  }

  /**
   * A named speaker of the demo meeting as a speaker change left it (meetings.speaker_change): another name, you, or
   * back to an unnamed voice for "someone else / unknown" (an empty name), as Meeting Sync does; [was] when unchanged.
   */
  private fun changed(speaker: Int, was: JSONObject): JSONObject {
    val last = synchronized(jobs) { jobs.values.toList() }.lastOrNull { j ->
      j.kind == "name" && j.asked.optString("recording") == PITCH && j.asked.optInt("speaker", -1) == speaker && j.done()
    } ?: return was
    val name = last.name.orEmpty()
    val o = JSONObject().put("speaker", speaker).put("voice", "v_${PITCH}_$speaker")
    return when {
      name.isEmpty() -> o.put("label", "Speaker $speaker").put("person", "v_${PITCH}_$speaker").put("named", false)
      name.equals("me", ignoreCase = true) -> o.put("label", "You").put("person", "owner").put("named", true).put("owner", true)
      else -> o.put("label", name).put("person", last.asked.optString("person").ifBlank { "v_${PITCH}_$speaker" }).put("named", true)
    }
  }

  /** Voices named by the demo's namings (People → Voices to name drops them). */
  fun namedVoices(): Set<String> = synchronized(jobs) { jobs.values.toList() }.filter { it.kind == "name" && it.done() }.mapNotNull { it.voice }.toSet()

  /** The demo's answer, or null for paths it doesn't know. */
  fun answer(method: String, path: String, body: String?): JSONObject? {
    val p = path.substringBefore('?')
    val async = path.substringAfter('?', "").split('&').contains("async=true")
    if (method == "POST" && async) startJob(p, body)?.let { return it }
    if (method == "GET" && p == "/v1/voices/tasks") return JSONObject().put("tasks", org.json.JSONArray().apply {
      synchronized(jobs) { jobs.values.toList() }.reversed().forEach { put(it.json()) }
    })
    if (method == "GET" && p.startsWith("/v1/voices/tasks/")) return synchronized(jobs) { jobs[p.removePrefix("/v1/voices/tasks/")] }?.json()
    return when {
      method == "GET" && p == "/v1/recordings" -> list()
      method == "GET" && p.startsWith("/v1/recordings/") && p.endsWith("/detail") -> detail(p.removePrefix("/v1/recordings/").removeSuffix("/detail"))
      method == "GET" && p.startsWith("/v1/voices/") -> voice(p.removePrefix("/v1/voices/"))
      method == "POST" && p.endsWith("/speakers/match") -> JSONObject().put("matches", JSONObject().put(UNKNOWN.toString(), GUESS))
      method == "POST" -> JSONObject().put("ok", true).put("name", body?.let { runCatching { JSONObject(it).optString("name") }.getOrNull() } ?: "")
      else -> null
    }
  }
}
