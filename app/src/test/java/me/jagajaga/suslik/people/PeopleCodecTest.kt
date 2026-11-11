package me.jagajaga.suslik.people

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The phone's cache of People (cache/SusCache): a saved list or page comes back exactly as it was shown. */
class PeopleCodecTest {
  private fun fields(c: Class<*>) = c.declaredFields.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }.map { it.name }.sorted()

  @Test
  fun everyFieldOfAPageSurvives() {
    val page = PersonPage(
      id = "p_1", name = "Person A", company = "Компиляторы", lastMet = "2026-11-09T18:57:00", accent = 3, voiceId = "voice-0421",
      clips = 7, clipMeetings = 3, contacts = listOf(Contact("tg", "@person_a"), Contact("email", "a@example.com")),
      aliases = listOf("Персона А", "PA"),
      meetings = listOf(MeetingEntry("j1", "Брейншторм", "2026-11-09T18:57:00", 3712.5, "Москва", "Обсудили LLM", "🧠", 5),
        MeetingEntry("j2", "Sync", null, null, null)),
      registryId = "p_1",
      samples = listOf(VoiceSample("meeting:j1:9", "meeting", "j1", 9, "Брейншторм", "2026-11-09T18:57:00", 42.25, true, true, 0.91),
        VoiceSample("telegram:5", "voice_note", null, null, "Voice note", null, 8.0, false, false, null)),
      similar = listOf(VoiceChoice("voice-0007", "voice #7", false, false, 2, 0.64, 1), VoiceChoice("voice-0001", "Adrian", true, true, 40)),
      owner = true,
    )
    assertEquals(page, PeopleCodec.person(PeopleCodec.encode(page)))
    val bare = PersonPage("v", "voice #3", null, null, null, null, 0, 0, emptyList(), emptyList(), emptyList(), null)
    assertEquals(bare, PeopleCodec.person(PeopleCodec.encode(bare)))
  }

  @Test
  fun theDemoListAndPagesSurvive() {
    val list = PeopleDemo.list()
    assertEquals(list, PeopleCodec.list(PeopleCodec.encode(list)))
    for (p in list.people) assertEquals(PeopleDemo.person(p.id), PeopleCodec.person(PeopleCodec.encode(PeopleDemo.person(p.id))))
  }

  /** A new field on these classes must be saved too: this fails until PeopleCodec writes and reads it (and the lists above set it). */
  @Test
  fun theCodecKnowsEveryField() {
    assertEquals(listOf("accent", "aliases", "clipMeetings", "clips", "company", "contacts", "id", "lastMet", "meetings", "name", "owner",
      "registryId", "samples", "similar", "voiceId"), fields(PersonPage::class.java))
    assertEquals(listOf("accent", "aliases", "company", "id", "lastSeen", "meetings", "name"), fields(PersonEntry::class.java))
    assertEquals(listOf("id", "label", "lastSeen", "meetings", "suggestion"), fields(VoiceEntry::class.java))
    assertEquals(listOf("accent", "durationS", "emoji", "id", "place", "start", "summary", "title"), fields(MeetingEntry::class.java))
    assertEquals(listOf("confirmed", "date", "inVoiceprint", "job", "kind", "score", "seconds", "source", "speaker", "title"), fields(VoiceSample::class.java))
    assertEquals(listOf("accent", "id", "label", "meetings", "named", "owner", "similarity"), fields(VoiceChoice::class.java))
    assertEquals(listOf("kind", "value"), fields(Contact::class.java))
  }

  @Test
  fun anythingElseReadsAsNothingSaved() {
    assertNull(PeopleCodec.list("not json"))
    assertNull(PeopleCodec.list("""{"v":0,"people":[],"unknown":[]}"""))
    assertNull(PeopleCodec.person("""{"v":1,"id":"x"}"""))
  }
}
