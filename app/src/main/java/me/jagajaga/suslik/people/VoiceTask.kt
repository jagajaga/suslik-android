/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.people

import org.json.JSONArray
import org.json.JSONObject

/**
 * A voice change meeting-sync works through after a name is chosen (or two voices joined, a sample split off, a
 * "not them"): `POST …?async=true` answers with it, `GET /v1/voices/tasks/<id>` shows it as it is now. Pure: parsed
 * here, shown by [SusVoiceProgress]. Steps in order: saving → learning (N samples) → searching (k of N other voices)
 * → relabelling (k of K meetings). [matches] are voices that sound alike (never applied by the server; the owner says
 * "same person" or "not them"), or ones the server joined on its own ("merged").
 */
data class VoiceTask(
  val id: String,
  val kind: String,
  val voice: String?,
  val name: String?,
  val status: Status,
  val steps: List<Step>,
  val matches: List<Match>,
  /** Meetings whose notes were rewritten (the synchronous answer's "relabelled"), once done. */
  val relabelled: Int?,
  /** The name the voice ended up with (the server's answer), once done. */
  val resultName: String?,
  /** The voice that remains (after a merge, "me" → the owner's), once done. */
  val resultVoice: String?,
  val error: String?,
  val version: Int,
) {
  enum class Status { RUNNING, DONE, FAILED, LOST }
  enum class State { PENDING, RUNNING, DONE, SKIPPED, FAILED }

  data class Step(val key: String, val state: State, val done: Int, val total: Int)

  data class Recording(val id: String, val title: String?, val date: String?)

  /** What the owner said about a match on this phone (the server keeps it as a merge or a "not"). */
  enum class Answer { SENDING_SAME, SENDING_NOT, SAME, NOT, FAILED }

  data class Match(
    val id: String, val label: String, val named: Boolean, val owner: Boolean,
    /** 0..1, or null for one merged automatically. */
    val score: Double?,
    val merged: Boolean,
    val meetings: Int?,
    val recordings: List<Recording>,
    val answer: Answer? = null,
  )

  fun step(key: String): Step? = steps.firstOrNull { it.key == key }
  val finished: Boolean get() = status != Status.RUNNING
  val suggested: List<Match> get() = matches.filter { !it.merged }
}

object VoiceTasks {
  val STEPS = listOf("saving", "learning", "searching", "relabelling")

  private fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

  private fun state(s: String?) = when (s) {
    "running" -> VoiceTask.State.RUNNING
    "done" -> VoiceTask.State.DONE
    "skipped" -> VoiceTask.State.SKIPPED
    "failed" -> VoiceTask.State.FAILED
    else -> VoiceTask.State.PENDING
  }

  /** The server's task (see meeting-sync `voice_tasks.py`). Unknown steps are ignored, missing ones pending. */
  fun parse(o: JSONObject): VoiceTask {
    val raw = o.optJSONArray("steps") ?: JSONArray()
    val byKey = (0 until raw.length()).mapNotNull { raw.optJSONObject(it) }.associateBy { it.optString("key") }
    val steps = STEPS.map { k ->
      val s = byKey[k]
      VoiceTask.Step(k, state(s?.optString("state")), s?.optInt("done") ?: 0, s?.optInt("total") ?: 0)
    }
    val ms = o.optJSONArray("matches") ?: JSONArray()
    val matches = (0 until ms.length()).mapNotNull { ms.optJSONObject(it) }.map { m ->
      val rs = m.optJSONArray("recordings") ?: JSONArray()
      VoiceTask.Match(
        m.optString("id"), m.str("label") ?: m.optString("id"), m.optBoolean("named"), m.optBoolean("owner"),
        if (m.isNull("score") || !m.has("score")) null else m.optDouble("score"),
        m.optString("state") == "merged",
        if (m.isNull("meetings") || !m.has("meetings")) null else m.optInt("meetings"),
        (0 until rs.length()).mapNotNull { rs.optJSONObject(it) }.map { VoiceTask.Recording(it.optString("id"), it.str("title"), it.str("date")) },
      )
    }
    val result = o.optJSONObject("result")
    val status = when (o.optString("status")) {
      "done" -> VoiceTask.Status.DONE
      "failed" -> VoiceTask.Status.FAILED
      else -> VoiceTask.Status.RUNNING
    }
    return VoiceTask(
      o.optString("id"), o.optString("kind"), o.str("voice"), o.str("name"), status, steps, matches,
      result?.let { if (it.has("relabelled")) it.optInt("relabelled") else null },
      result?.let { it.str("name") ?: it.str("label") },
      result?.let { it.str("person") },
      o.str("error"), o.optInt("version"),
    )
  }

  /** A newer poll of the same task, keeping what the owner answered about its matches on this phone. */
  fun update(old: VoiceTask?, new: VoiceTask): VoiceTask {
    if (old == null || old.id != new.id) return new
    val answers = old.matches.associate { it.id to it.answer }
    return new.copy(matches = new.matches.map { m -> answers[m.id]?.let { m.copy(answer = it) } ?: m })
  }

  /** The server forgot the task (it restarted): the change may or may not have been made. */
  fun lost(old: VoiceTask): VoiceTask = old.copy(status = VoiceTask.Status.LOST)

  fun answer(t: VoiceTask, matchId: String, a: VoiceTask.Answer?): VoiceTask =
    t.copy(matches = t.matches.map { if (it.id == matchId) it.copy(answer = a) else it })

  /** Polling: quick while the sheet shows it (the steps take seconds), slower after a while. */
  fun pollDelayMs(attempt: Int): Long = when {
    attempt < 20 -> 600L
    attempt < 60 -> 1_500L
    else -> 5_000L
  }

  // ---------------------------------------------------------------- what the sheet says

  /** Text of a step row and its second line (counts), or null when the step is not shown (skipped / not started). */
  data class Line(val key: String, val state: VoiceTask.State, val text: String, val detail: String?, val fraction: Float?)

  fun lines(task: VoiceTask, who: String): List<Line> = task.steps.mapNotNull { s ->
    if (s.state == VoiceTask.State.SKIPPED) return@mapNotNull null
    val running = s.state == VoiceTask.State.RUNNING
    val done = s.state == VoiceTask.State.DONE
    val frac = if (running && s.total > 0) s.done.toFloat() / s.total else null
    when (s.key) {
      "saving" -> Line(s.key, s.state, when (task.kind) {
        "merge" -> if (done) "Voices joined" else "Joining the voices"
        "split" -> if (done) "Sample split off" else "Splitting off the sample"
        "not" -> if (done) "Answer saved" else "Saving your answer"
        else -> if (done) "Name saved: %s".format(who) else "Saving name"
      }, null, null)
      "learning" -> Line(s.key, s.state,
        if (s.total > 0) "Learning the voice from %s".format(samples(s.total)) else "Learning the voice",
        null, null)
      "searching" -> {
        val n = task.suggested.size
        val merged = task.matches.count { it.merged }
        val text = if (done) when {
          n == 0 && merged == 0 -> "No similar voices in other recordings"
          else -> "Found %s".format(matches(n + merged))
        } else "Searching other recordings"
        // The second line keeps the first short enough for 360 dp.
        val detail = when {
          done -> if (s.total > 0) "%d voices compared".format(s.total) else null
          running && s.total > 0 -> "For similar voices · %d of %d compared".format(s.done, s.total)
          else -> "For similar voices"
        }
        Line(s.key, s.state, text, detail, frac)
      }
      else -> Line(s.key, s.state,
        if (done) (if (s.total == 0) "Transcripts already up to date" else "Updated %s".format(transcripts(s.total)))
        else "Updating transcripts",
        if (running && s.total > 0) "%d of %d".format(s.done, s.total) else null, frac)
    }
  }

  /** The sheet's title. */
  fun title(task: VoiceTask, who: String): String = when (task.status) {
    VoiceTask.Status.RUNNING -> when (task.kind) {
      "merge" -> "Joining voices"
      "split" -> "Splitting off"
      "not" -> "Learning from your answer"
      else -> "Naming %s".format(who)
    }
    VoiceTask.Status.DONE -> done(task, who)
    VoiceTask.Status.FAILED -> "Didn't finish"
    VoiceTask.Status.LOST -> "Lost track of it"
  }

  private fun done(task: VoiceTask, who: String): String {
    val name = task.resultName ?: who
    return when (task.kind) {
      "merge" -> "United with %s".format(name)
      "split" -> "Split off"
      "not" -> "Noted"
      else -> if (task.name == "me") "Marked as you" else "Named %s".format(name)
    }
  }

  /**
   * One line when it is over (the collapsed sheet, or the toast after the sheet was closed), in Meeting Sync's words:
   * "Named Person A — relabelled 12 recordings · 2 similar voices to check".
   */
  fun summary(task: VoiceTask, who: String): String = when (task.status) {
    VoiceTask.Status.FAILED -> "Didn't finish: %s".format(task.error?.takeIf { !me.jagajaga.suslik.core.PlainReason.isRaw(it) } ?: "your server stopped without saying why. Try again.")
    VoiceTask.Status.LOST -> "The server restarted while saving. Check the person's page."
    VoiceTask.Status.RUNNING -> title(task, who)
    VoiceTask.Status.DONE -> buildString {
      append(done(task, who))
      val r = task.relabelled ?: 0
      if (r == 1) append(" — relabelled 1 recording")
      else if (r > 1) append(" — relabelled %d recordings".format(r))
      val open = task.suggested.count { it.answer == null }
      if (open > 0) append(" · ").append("%s to check".format(similar(open)))
    }
  }

  /** The collapsed sheet's row under the title (which already says "Named …"): what changed in the notes. */
  fun summaryRow(task: VoiceTask): String {
    val r = task.relabelled ?: 0
    return when {
      r == 1 -> "Relabelled 1 recording"
      r > 1 -> "Relabelled %d recordings".format(r)
      else -> "No transcripts needed changes"
    }
  }

  private fun plural(n: Int, one: String, other: String): String = "$n " + if (n == 1) one else other

  fun samples(n: Int) = plural(n, "sample", "samples")
  fun matches(n: Int) = plural(n, "match", "matches")
  fun transcripts(n: Int) = plural(n, "transcript", "transcripts")
  fun similar(n: Int) = plural(n, "similar voice", "similar voices")

  /** A match's second line: "62% similar · 3 meetings · Meeting 1", or that it was joined on its own / answered. */
  fun matchLine(m: VoiceTask.Match): String {
    val parts = ArrayList<String>()
    when (m.answer) {
      VoiceTask.Answer.SENDING_SAME, VoiceTask.Answer.SENDING_NOT -> parts.add("Saving…")
      VoiceTask.Answer.SAME -> parts.add("Same person — joined")
      VoiceTask.Answer.NOT -> parts.add("Not them — won't be suggested again")
      VoiceTask.Answer.FAILED -> parts.add("Couldn't save — tap to try again")
      null -> {}
    }
    if (m.merged) parts.add("Same voice — joined automatically")
    else if (m.answer == null || m.answer == VoiceTask.Answer.FAILED) m.score?.let { parts.add("%d%% similar".format(Math.round(it * 100))) }
    if (m.answer == null && m.meetings != null && m.meetings > 0) parts.add(plural(m.meetings, "meeting", "meetings"))
    if (m.answer == null) m.recordings.firstOrNull()?.title?.let { parts.add(it) }
    return parts.joinToString(" · ")
  }

  // ---------------------------------------------------------------- demo (offline, no server)

  /**
   * The offline demo's task, [ms] after it started: the same JSON the server sends, moving through the steps over
   * about seven seconds (saving 0.6 s, learning 1.2 s, searching 3.2 s over 24 voices, relabelling 2 s over 3 meetings),
   * finding two similar voices. [failAt] > 0 fails the searching step then (demo of the error).
   */
  fun demo(id: String, kind: String, voice: String?, name: String?, ms: Long, failAt: Long = 0): JSONObject {
    val bounds = listOf(600L, 1800L, 5000L, 7000L)
    val totals = listOf(0, 4, 24, 3)
    val failed = failAt > 0 && ms >= failAt
    val now = if (failed) failAt else ms
    val steps = JSONArray()
    var start = 0L
    STEPS.forEachIndexed { i, k ->
      val end = bounds[i]
      val (state, done) = when {
        now >= end -> "done" to totals[i]
        now >= start -> (if (failed) "failed" else "running") to (totals[i] * (now - start) / (end - start)).toInt()
        else -> "pending" to 0
      }
      steps.put(JSONObject().put("key", k).put("state", state).put("done", done).put("total", totals[i]))
      start = end
    }
    val matches = JSONArray()
    if (now >= 2800) matches.put(JSONObject().put("id", "v_demo_7").put("label", "voice #7").put("named", false).put("owner", false)
      .put("score", 0.62).put("state", "suggested").put("meetings", 2)
      .put("recordings", JSONArray().put(JSONObject().put("id", "demo-board").put("title", "Board prep").put("date", "2026-10-27T10:00:00"))))
    if (now >= 4200) matches.put(JSONObject().put("id", "v_demo_12").put("label", "voice #12").put("named", false).put("owner", false)
      .put("score", 0.47).put("state", "suggested").put("meetings", 1)
      .put("recordings", JSONArray().put(JSONObject().put("id", "demo-meeting-1").put("title", "Meeting 1").put("date", "2026-10-29T15:15:00"))))
    val over = !failed && ms >= bounds.last()
    return JSONObject().put("id", id).put("kind", kind).put("voice", voice ?: JSONObject.NULL).put("name", name ?: JSONObject.NULL)
      .put("status", if (failed) "failed" else if (over) "done" else "running").put("steps", steps).put("matches", matches)
      .put("result", if (over) JSONObject().put("person", voice ?: "v_demo").put("name", name ?: "").put("relabelled", 3) else JSONObject.NULL)
      .put("error", if (failed) "The server is busy, try again in a minute" else JSONObject.NULL)
      .put("version", (now / 100).toInt())
  }
}
