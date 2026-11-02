package me.jagajaga.suslik.people

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The naming progress sheet's state: the server's task parsed, its steps worded, the demo's timeline. */
class VoiceTaskTest {
  @Before fun english() { VoiceTasks.ru = { false } }

  private val running = """
    {"id":"vt-1","kind":"name","voice":"voice-3","name":"Blake Ito","status":"running",
     "steps":[{"key":"saving","state":"done","done":0,"total":0},{"key":"learning","state":"done","done":4,"total":4},
              {"key":"searching","state":"running","done":7,"total":24},{"key":"relabelling","state":"pending","done":0,"total":0}],
     "matches":[{"id":"voice-7","label":"voice #7","named":false,"owner":false,"score":0.62,"state":"suggested","meetings":2,
                 "recordings":[{"id":"job-1","title":"Board prep","date":"2026-10-27T10:00:00"}]},
                {"id":"voice-9","label":"voice #9","named":false,"owner":false,"score":null,"state":"merged","meetings":null,"recordings":[]}],
     "result":null,"error":null,"version":12}""".trimIndent()

  @Test
  fun parsesStepsMatchesAndResult() {
    val t = VoiceTasks.parse(JSONObject(running))
    assertEquals(VoiceTask.Status.RUNNING, t.status)
    assertEquals(listOf("saving", "learning", "searching", "relabelling"), t.steps.map { it.key })
    assertEquals(VoiceTask.Step("searching", VoiceTask.State.RUNNING, 7, 24), t.step("searching"))
    assertEquals(2, t.matches.size)
    val m = t.matches[0]
    assertEquals(0.62, m.score!!, 1e-9)
    assertFalse(m.merged)
    assertEquals("Board prep", m.recordings.single().title)
    assertTrue(t.matches[1].merged)
    assertNull(t.matches[1].score)
    assertNull(t.matches[1].meetings)
    assertEquals(listOf("voice-7"), t.suggested.map { it.id })
    assertNull(t.relabelled)

    val done = VoiceTasks.parse(JSONObject(running.replace("\"status\":\"running\"", "\"status\":\"done\"")
      .replace("\"result\":null", "\"result\":{\"person\":\"voice-3\",\"name\":\"Blake Ito\",\"relabelled\":3}")))
    assertEquals(VoiceTask.Status.DONE, done.status)
    assertEquals(3, done.relabelled)
    assertEquals("voice-3", done.resultVoice)
  }

  @Test
  fun missingAndUnknownStepsArePending() {
    val t = VoiceTasks.parse(JSONObject("""{"id":"vt-2","kind":"not","status":"running","steps":[{"key":"x","state":"done"}]}"""))
    assertTrue(t.steps.all { it.state == VoiceTask.State.PENDING })
    assertTrue(t.matches.isEmpty())
    assertNull(t.voice)
  }

  @Test
  fun stepsAreWordedAsTheyHappen() {
    val t = VoiceTasks.parse(JSONObject(running))
    val lines = VoiceTasks.lines(t, "Blake Ito")
    assertEquals(listOf("Name saved: Blake Ito", "Learning the voice from 4 samples", "Searching other recordings", "Updating transcripts"),
      lines.map { it.text })
    assertEquals("For similar voices · 7 of 24 compared", lines[2].detail)
    assertEquals(7f / 24, lines[2].fraction!!, 1e-6f)
    assertNull(lines[3].fraction)
    assertEquals("Naming Blake Ito", VoiceTasks.title(t, "Blake Ito"))
  }

  @Test
  fun finishedStepsSayWhatWasFound() {
    val json = running.replace("\"state\":\"running\",\"done\":7", "\"state\":\"done\",\"done\":24")
      .replace("{\"key\":\"relabelling\",\"state\":\"pending\",\"done\":0,\"total\":0}", "{\"key\":\"relabelling\",\"state\":\"done\",\"done\":3,\"total\":3}")
      .replace("\"status\":\"running\"", "\"status\":\"done\"")
      .replace("\"result\":null", "\"result\":{\"person\":\"voice-3\",\"name\":\"Blake Ito\",\"relabelled\":3}")
    val t = VoiceTasks.parse(JSONObject(json))
    val lines = VoiceTasks.lines(t, "Blake Ito")
    assertEquals("Found 2 matches", lines[2].text)
    assertEquals("24 voices compared", lines[2].detail)
    assertEquals("Updated 3 transcripts", lines[3].text)
    assertEquals("Named Blake Ito", VoiceTasks.title(t, "Blake Ito"))
    // Meeting Sync's snackbar wording, plus what is left to check
    assertEquals("Named Blake Ito — relabelled 3 recordings · 1 similar voice to check", VoiceTasks.summary(t, "Blake Ito"))
    assertEquals("Relabelled 3 recordings", VoiceTasks.summaryRow(t))
    assertEquals("No transcripts needed changes", VoiceTasks.summaryRow(t.copy(relabelled = 0)))
    val answered = VoiceTasks.answer(t, "voice-7", VoiceTask.Answer.NOT)
    assertEquals("Named Blake Ito — relabelled 3 recordings", VoiceTasks.summary(answered, "Blake Ito"))
  }

  @Test
  fun skippedStepsAreHiddenAndNothingFoundIsSaid() {
    val t = VoiceTasks.parse(JSONObject("""{"id":"vt-3","kind":"merge","status":"done",
      "steps":[{"key":"saving","state":"done"},{"key":"learning","state":"skipped"},{"key":"searching","state":"done","done":5,"total":5},
               {"key":"relabelling","state":"done","done":1,"total":1}],"matches":[],"result":{"person":"owner","name":"Adrian","relabelled":1}}"""))
    assertEquals(listOf("Voices joined", "No similar voices in other recordings", "Updated 1 transcript"), VoiceTasks.lines(t, "x").map { it.text })
    assertEquals("United with Adrian — relabelled 1 recording", VoiceTasks.summary(t, "x"))
  }

  @Test
  fun meIsMarkedAsYou() {
    val t = VoiceTasks.parse(JSONObject("""{"id":"vt-4","kind":"name","name":"me","status":"done","steps":[],"result":{"person":"owner","name":"Adrian","relabelled":0}}"""))
    assertEquals("Marked as you", VoiceTasks.summary(t, "Speaker 2"))
  }

  @Test
  fun failureAndLostCarryAReason() {
    val f = VoiceTasks.parse(JSONObject("""{"id":"vt-5","kind":"name","status":"failed","error":"unknown voice",
      "steps":[{"key":"saving","state":"failed"}]}"""))
    assertEquals(VoiceTask.Status.FAILED, f.status)
    assertTrue(f.finished)
    assertEquals("Didn't finish: unknown voice", VoiceTasks.summary(f, "x"))
    assertEquals(VoiceTask.State.FAILED, VoiceTasks.lines(f, "x")[0].state)
    val lost = VoiceTasks.lost(VoiceTasks.parse(JSONObject(running)))
    assertEquals(VoiceTask.Status.LOST, lost.status)
    assertTrue(lost.finished)
  }

  @Test
  fun answersSurviveTheNextPoll() {
    val first = VoiceTasks.answer(VoiceTasks.parse(JSONObject(running)), "voice-7", VoiceTask.Answer.SENDING_SAME)
    val next = VoiceTasks.update(first, VoiceTasks.parse(JSONObject(running.replace("\"version\":12", "\"version\":13"))))
    assertEquals(VoiceTask.Answer.SENDING_SAME, next.matches.first { it.id == "voice-7" }.answer)
    assertEquals(13, next.version)
    // another task's poll starts afresh
    val other = VoiceTasks.update(first, VoiceTasks.parse(JSONObject(running.replace("vt-1", "vt-9"))))
    assertNull(other.matches[0].answer)
  }

  @Test
  fun matchLines() {
    val m = VoiceTasks.parse(JSONObject(running)).matches
    assertEquals("62% similar · 2 meetings · Board prep", VoiceTasks.matchLine(m[0]))
    assertEquals("Same voice — joined automatically", VoiceTasks.matchLine(m[1]))
    assertEquals("Same person — joined", VoiceTasks.matchLine(m[0].copy(answer = VoiceTask.Answer.SAME)))
    assertEquals("Couldn't save — tap to try again · 62% similar", VoiceTasks.matchLine(m[0].copy(answer = VoiceTask.Answer.FAILED)))
  }

  @Test
  fun demoMovesThroughEveryStepAndFinishes() {
    fun at(ms: Long) = VoiceTasks.parse(VoiceTasks.demo("vt-d", "name", "v_x", "Blake Ito", ms))
    assertEquals(VoiceTask.State.RUNNING, at(100).step("saving")!!.state)
    assertEquals(VoiceTask.State.RUNNING, at(1000).step("learning")!!.state)
    val mid = at(3400)
    assertEquals(VoiceTask.State.RUNNING, mid.step("searching")!!.state)
    assertEquals(12, mid.step("searching")!!.done)
    assertEquals(1, mid.matches.size)
    assertEquals(VoiceTask.Status.RUNNING, at(6000).status)
    val end = at(7000)
    assertEquals(VoiceTask.Status.DONE, end.status)
    assertTrue(end.steps.all { it.state == VoiceTask.State.DONE })
    assertEquals(3, end.relabelled)
    assertEquals(2, end.matches.size)
    // versions only grow, so the sheet redraws on every change
    assertTrue((0L..7000L step 100).map { at(it).version }.zipWithNext().all { (a, b) -> b >= a })
    val failed = VoiceTasks.parse(VoiceTasks.demo("vt-d", "name", "v_x", "Blake Ito", 9000, failAt = 3000))
    assertEquals(VoiceTask.Status.FAILED, failed.status)
    assertEquals(VoiceTask.State.FAILED, failed.step("searching")!!.state)
  }

  @Test
  fun russianPlurals() {
    VoiceTasks.ru = { true }
    assertEquals("1 совпадение", VoiceTasks.matches(1))
    assertEquals("3 совпадения", VoiceTasks.matches(3))
    assertEquals("11 совпадений", VoiceTasks.matches(11))
    assertEquals("22 расшифровки", VoiceTasks.transcripts(22))
  }
}
