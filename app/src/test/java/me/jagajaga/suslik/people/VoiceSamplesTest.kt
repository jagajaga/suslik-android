package me.jagajaga.suslik.people

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceSamplesTest {
  private fun meeting(n: Int, date: String?, inPrint: Boolean = true, title: String = "Pitch", job: String = "job-$n") =
    VoiceSample("meeting:$job:$n", "meeting", job, n, title, date, 266.0, inPrint, false, 0.82)

  private val note = VoiceSample("telegram:abc", "voice note", null, null, "abc", null, 12.0, true, true, null)

  @Test
  fun audioOnlyForMeetingSpeakers() {
    assertEquals("/v1/recordings/job%201/speakers/3/sample", VoiceSamples.audioPath(meeting(3, null, job = "job 1")))
    assertNull(VoiceSamples.audioPath(note))
  }

  @Test
  fun titleFallsBack() {
    assertEquals("Pitch", VoiceSamples.title(meeting(1, null), "Voice note", "Recording"))
    assertEquals("Recording", VoiceSamples.title(meeting(1, null, title = " "), "Voice note", "Recording"))
    assertEquals("Voice note", VoiceSamples.title(note, "Voice note", "Recording"))
  }

  @Test
  fun captionListsWhatIsKnown() {
    val c = VoiceSamples.caption(meeting(1, "2026-10-29T15:15:00", inPrint = false), { "Oct 29" }, { "4:26" }, { "match $it%" }, "confirmed", "linked only")
    assertEquals("Oct 29 · 4:26 · match 82% · linked only", c)
    assertEquals("0:12 · confirmed", VoiceSamples.caption(note, { "x" }, { "0:12" }, { "m" }, "confirmed", "linked only"))
  }

  @Test
  fun splitOnlyWhatTheVoiceprintHoldsAndNeverTheLastSample() {
    assertEquals(listOf(SampleAction.PLAY, SampleAction.OPEN_MEETING, SampleAction.NOT_THEM, SampleAction.SPLIT, SampleAction.MOVE),
      VoiceSamples.actions(meeting(1, null), 3))
    assertEquals(listOf(SampleAction.PLAY, SampleAction.OPEN_MEETING, SampleAction.NOT_THEM), VoiceSamples.actions(meeting(1, null, inPrint = false), 3))
    assertEquals(listOf(SampleAction.PLAY, SampleAction.OPEN_MEETING, SampleAction.NOT_THEM), VoiceSamples.actions(meeting(1, null), 1))
    assertEquals(listOf(SampleAction.NOT_THEM, SampleAction.SPLIT, SampleAction.MOVE), VoiceSamples.actions(note, 2))
  }

  @Test
  fun voiceprintFirstNewestFirst() {
    val a = meeting(1, "2026-10-01"); val b = meeting(2, "2026-10-20"); val c = meeting(3, "2026-10-29", inPrint = false)
    assertEquals(listOf(b, a, note, c), VoiceSamples.ordered(listOf(a, c, note, b)))
  }

  @Test
  fun choicesAlikeFirstThenYouThenNamed() {
    val voices = listOf(
      VoiceChoice("self", "Blake Ito", true, false, 2),
      VoiceChoice("v_zoe", "Zoe", true, false, 1),
      VoiceChoice("owner", "Ari Basso", true, true, 40),
      VoiceChoice("v_anna", "anna", true, false, 3),
      VoiceChoice("v_u9", "Voice #9", false, false, 1),
      VoiceChoice("v_u3", "Speaker 3", false, false, 2),
    )
    val similar = listOf(VoiceChoice("v_u3", "Speaker 3", false, false, 0, 0.6), VoiceChoice("v_zoe", "Zoe", true, false, 0, 0.9),
      VoiceChoice("self", "Blake", true, false, 0, 1.0))
    val out = VoiceSamples.choices("self", voices, similar)
    assertEquals(listOf("v_zoe", "v_u3", "owner", "v_anna"), out.map { it.id })
    assertEquals(0.9, out[0].similarity!!, 1e-9)
    assertEquals(1, out[0].meetings) // the voice list's counts win over the similar list's
  }

  @Test
  fun relabelledOnlyWhenSomethingChanged() {
    assertEquals("", VoiceSamples.relabelled(0) { "$it recordings" })
    assertEquals(" · 3 recordings", VoiceSamples.relabelled(3) { "$it recordings" })
  }
}
