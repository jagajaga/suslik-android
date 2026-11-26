/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.meetings

import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.ui.SusApi
import org.json.JSONArray
import me.jagajaga.suslik.cache.SusCache
import me.jagajaga.suslik.settings.tr
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

/** Meeting Sync's API through the gateway proxy (`/api/v1/meetings` + meeting-sync's own path), parsed for the native screens. */
object MeetingData {
  const val PREFIX = "/api/v1/meetings"

  /** One recording in the list. [summary] when the server sends one (else filled from the detail, see [Previews]). */
  data class Recording(
    val id: String, val title: String?, val filename: String, val status: String, val stage: String?,
    val start: Long?, val duration: Double?, val place: String?, val event: String?, var summary: String?,
    /** When it reached the server (millis): its place in the list while it has no [start]. */
    val received: Long? = null,
    /** The picture the server's summary chose for it (meeting-sync's `emoji`); null until then, see [MeetingLook]. */
    val emoji: String? = null,
  ) {
    val done: Boolean get() = status == "done"
    val sortKey: Long get() = MeetingTime.sortKey(start, received)
  }

  data class Action(val task: String, val owner: String, val due: String)
  data class Speaker(val speaker: Int, val label: String, val person: String?, val named: Boolean, val voice: String?, val owner: Boolean,
                     val guess: Guess? = null)
  /** Who an unnamed speaker likely is, read from the transcript (meeting-sync match.py); the owner confirms it. */
  data class Guess(val name: String, val invitee: Boolean, val confidence: Double, val evidence: String, val personId: String? = null)
  data class Turn(val speaker: Int, val start: Double, val end: Double, val text: String)
  data class Event(val title: String, val location: String, val attendees: List<String>)

  data class Detail(
    val id: String, val title: String, val start: Long?, val duration: Double?, val description: String,
    val keyPoints: List<String>, val decisions: List<String>, val actions: List<Action>,
    val speakers: List<Speaker>, val turns: List<Turn>, val audio: String, val place: String?, val event: Event?,
    val matching: Boolean = false,
    val emoji: String? = null,
  ) {
    /** Seconds each speaker talked. */
    fun talk(): Map<Int, Double> = turns.groupBy { it.speaker }.mapValues { (_, l) -> l.sumOf { (it.end - it.start).coerceAtLeast(0.0) } }
    val length: Double get() = duration ?: turns.maxOfOrNull { it.end } ?: 0.0
  }

  data class Suggestion(val name: String, val personId: String?, val score: Double?, val why: String?, val meetings: Int)
  data class Voice(val id: String, val meetings: Int, val suggestions: List<Suggestion>)

  private fun JSONObject.str(k: String): String? = if (isNull(k) || !has(k)) null else optString(k).ifBlank { null }
  private fun JSONArray?.strings(): List<String> = (0 until (this?.length() ?: 0)).map { this!!.opt(it) }
    .map { if (it is JSONObject) it.optString("name") else it.toString() }.filter { it.isNotBlank() }

  /** meeting-sync's start: with its offset ("2026-11-24T12:05:00-08:00", servers since 2026-11-24), or a bare wall-clock
   *  time ("2026-10-29T15:15:00") read in this phone's zone. */
  fun parseTime(s: String?): Long? {
    if (s.isNullOrBlank()) return null
    for (p in listOf("yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd HH:mm:ss")) {
      runCatching { return SimpleDateFormat(p, Locale.US).parse(s)!!.time }
    }
    return null
  }

  fun parseList(o: JSONObject): List<Recording> {
    val a = o.optJSONArray("recordings") ?: return emptyList()
    return (0 until a.length()).map { i ->
      val x = a.getJSONObject(i)
      Recording(
        x.optString("id"), x.str("title"), x.optString("filename"), x.optString("status"), x.str("stage"),
        parseTime(x.str("meeting_start")), if (x.isNull("duration_s")) null else x.optDouble("duration_s").takeIf { !it.isNaN() },
        x.optJSONObject("place")?.str("label"), x.str("event"),
        x.str("summary") ?: x.str("description") ?: Previews.cached(x.optString("id")),
        MeetingTime.receivedMillis(if (x.isNull("received_at")) null else x.optDouble("received_at")),
        x.str("emoji"),
      )
    }
  }

  fun parseDetail(o: JSONObject): Detail {
    val summary = o.optJSONObject("summary") ?: JSONObject()
    val actions = summary.optJSONArray("action_items")?.let { a ->
      (0 until a.length()).map { i ->
        when (val x = a.get(i)) {
          is JSONObject -> Action(x.optString("task"), x.optString("owner"), x.optString("due"))
          else -> Action(x.toString(), "", "")
        }
      }
    } ?: emptyList()
    val sp = o.optJSONArray("speakers") ?: JSONArray()
    val tr = o.optJSONArray("turns") ?: JSONArray()
    val cal = o.optJSONObject("calendar")
    val place = (o.optJSONObject("place_detail") ?: o.optJSONObject("place"))?.str("label")
    return Detail(
      id = o.optString("id"),
      title = o.str("title") ?: summary.str("title") ?: "Meeting",
      start = parseTime(o.str("meeting_start")),
      duration = if (o.isNull("duration_s")) null else o.optDouble("duration_s").takeIf { !it.isNaN() },
      description = summary.optString("description"),
      keyPoints = summary.optJSONArray("key_points").strings(),
      decisions = summary.optJSONArray("decisions").strings(),
      actions = actions,
      speakers = (0 until sp.length()).map { i ->
        val x = sp.getJSONObject(i)
        val person = x.str("person")
        val g = x.optJSONObject("guess")?.takeIf { it.optString("name").isNotBlank() }
        Speaker(x.getInt("speaker"), x.optString("label"), person, x.optBoolean("named"), x.str("voice"), x.optBoolean("owner", person == "owner"),
          g?.let { Guess(it.optString("name"), it.optBoolean("invitee"), it.optDouble("confidence", 0.0), it.optString("evidence"),
            it.optString("person_id").takeIf { p -> p.isNotBlank() }) })
      },
      turns = (0 until tr.length()).map { i ->
        val x = tr.getJSONObject(i)
        Turn(x.getInt("speaker"), x.optDouble("start"), x.optDouble("end"), x.optString("text"))
      },
      audio = o.optString("audio"),
      place = place,
      event = cal?.let { Event(it.optString("title"), it.optString("location"), it.optJSONArray("attendees").strings()) },
      matching = o.optBoolean("matching"),
      emoji = o.str("emoji") ?: summary.str("emoji"),
    )
  }

  fun parseVoice(o: JSONObject): Voice {
    val s = o.optJSONArray("suggestions") ?: JSONArray()
    return Voice(o.optString("id"), o.optInt("meetings"), (0 until s.length()).map { i ->
      val x = s.getJSONObject(i)
      val ev = x.optJSONArray("evidence").strings()
      Suggestion(x.str("person_name") ?: x.optString("name"), x.str("person_id"),
        if (x.isNull("voice") || !x.has("voice")) null else x.optDouble("voice"), ev.firstOrNull(), x.optInt("meetings"))
    })
  }

  /**
   * GET through the gateway (or the demo's sample data). [done] runs on the main thread. Every answer is kept on the
   * phone ([cached]) for the screens to draw at once next time.
   */
  fun get(path: String, cache: Boolean = true, done: (JSONObject?, String?) -> Unit) = call("GET", path, null, done, cache)

  /** A change (naming, confirming, merging): once it worked, everything saved is old news ([SusCache.invalidate]). */
  fun post(path: String, body: JSONObject, done: (JSONObject?, String?) -> Unit) = call("POST", path, body.toString(), done)

  /** The last answer to GET [path] on this phone and whether it is known to be old; null when none was saved. */
  fun cached(path: String): Pair<JSONObject, Boolean>? {
    val e = SusCache.read(path) ?: return null
    return runCatching { JSONObject(e.text) }.getOrNull()?.let { it to e.stale }
  }

  /** [cache] false: a live answer nobody draws from the phone's copy (a naming task's progress). */
  private fun call(method: String, path: String, body: String?, done: (JSONObject?, String?) -> Unit, cache: Boolean = true) {
    if (SusDemo.isActive) {
      val demo = MeetingsDemo.answer(method, path, body)
      // the demo's network (SusDemo.setNet): reads slow or failing, for the cache captures; changes always go through
      val delay = if (method == "GET") SusDemo.readDelay(SusCache.context) else 0L
      val answer = Runnable {
        when {
          delay == null -> done(null, SusDemo.readFailure(SusCache.context))
          demo == null -> done(null, "Not in the demo")
          else -> {
            if (cache) settled(method, path, demo.toString())
            done(demo, null)
          }
        }
      }
      org.thunderdog.challegram.tool.UI.post(answer, delay ?: SusDemo.failDelay(SusCache.context))
      return
    }
    SusApi.call(method, PREFIX + path, body) { json, err ->
      val parsed = json?.let { runCatching { JSONObject(it) }.getOrNull() }
      if (parsed != null && json != null && cache) settled(method, path, json)
      org.thunderdog.challegram.tool.UI.post { done(parsed, if (parsed == null) err ?: "?" else null) }
    }
  }

  private fun settled(method: String, path: String, json: String) {
    if (method == "GET") SusCache.write(path, json) else SusCache.invalidate()
  }

  /** Streaming URL + auth for MediaPlayer (the gateway proxy with this device's session); null in the demo. */
  fun media(path: String): Pair<String, Map<String, String>>? {
    if (SusDemo.isActive || path.isBlank()) return null
    val server = SusEngine.sessionServer()?.trimEnd('/') ?: return null
    val token = SusEngine.sessionToken() ?: return null
    return "$server$PREFIX$path" to mapOf("Authorization" to "Bearer $token")
  }

  /** "25:18", "1:42:10". */
  fun length(seconds: Double?): String {
    val s = (seconds ?: 0.0).toLong()
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
  }
}

/**
 * Summary previews for list rows when the server's list has none: taken from each recording's detail once and kept
 * on the phone (a recording's summary does not change after processing).
 */
object Previews {
  private const val PREFS = "suslik_meeting_previews"
  private val memory = HashMap<String, String>()
  private val inFlight = HashSet<String>()

  private var app: android.content.Context? = null

  /** Called by the screens before they parse anything. */
  fun init(context: android.content.Context) {
    if (app == null) app = context.applicationContext
    SusCache.init(context)
  }

  private fun prefs(): android.content.SharedPreferences? = app?.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)

  fun cached(id: String): String? {
    memory[id]?.let { return it }
    val stored: String = prefs()?.getString(id, null) ?: return null
    memory[id] = stored
    return stored
  }

  fun put(id: String, text: String) {
    memory[id] = text
    prefs()?.edit()?.putString(id, text)?.apply()
  }

  /** Loads the preview of a done recording; [then] when it arrived. */
  fun fetch(r: MeetingData.Recording, then: () -> Unit) {
    if (!r.done || r.summary != null || !inFlight.add(r.id)) return
    MeetingData.get("/v1/recordings/${r.id}/detail") { o, _ ->
      inFlight.remove(r.id)
      val d = o?.let { runCatching { MeetingData.parseDetail(it) }.getOrNull() } ?: return@get
      val text = d.description.ifBlank { d.keyPoints.firstOrNull() ?: "" }
      if (text.isNotBlank()) {
        put(r.id, text)
        r.summary = text
        then()
      }
    }
  }
}
