/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.people

/** Sample data for the offline demo, matching design 08 (People) and 09 (person). */
object PeopleDemo {
  private const val RED = 0
  private const val ORANGE = 1
  private const val VIOLET = 2
  private const val GREEN = 3
  private const val BLUE = 5
  private const val PINK = 6

  const val BLAKE = "v_blake"

  fun list() = PeopleList(
    listOf(
      PersonEntry("v_ari", "Ari Basso", 4, "2026-10-22T10:00:00", accent = RED),
      PersonEntry("v_anna", "Anna Kovacs", 1, "2026-09-30T12:00:00", accent = BLUE),
      PersonEntry(BLAKE, "Blake Ito", 2, "2026-10-29T15:15:00", "Company A", GREEN, listOf("Blake")),
      PersonEntry("v_conrad", "Conrad Doyle", 2, "2026-10-20T11:00:00", "Mapwise", VIOLET),
      PersonEntry("v_celeste", "Celeste Jarvis", 6, "2026-10-28T18:00:00", accent = PINK),
      PersonEntry("v_frederico", "Frederico Rios", 3, "2026-10-20T11:00:00", "Mapwise", ORANGE),
    ),
    listOf(
      VoiceEntry("v_u3", "Speaker 3", 2, "2026-10-29T15:15:00", "Probably Conrad Doyle — sounds 82% like Conrad Doyle"),
      VoiceEntry("v_u412", "Voice #412", 3, "2026-10-27T15:00:00", "Maybe Frederico Rios — named Frederico Rios in 1 meeting"),
      VoiceEntry("v_u415", "Voice #415", 1, "2026-10-26T10:00:00", "Possibly Lydia Haven — on the calendar invite"),
      VoiceEntry("v_u420", "Voice #420", 2, "2026-10-25T10:00:00", null),
      VoiceEntry("v_u421", "Voice #421", 1, "2026-10-25T10:00:00", null),
      VoiceEntry("v_u430", "Voice #430", 1, "2026-10-18T22:00:00", null),
      VoiceEntry("v_u433", "Voice #433", 1, "2026-10-16T13:00:00", null),
    ),
  )

  fun person(id: String): PersonPage {
    val p = list().people.firstOrNull { it.id == id } ?: list().people.first { it.id == BLAKE }
    val blake = p.id == BLAKE
    return PersonPage(
      id = p.id, name = p.name, company = p.company, lastMet = p.lastSeen, accent = p.accent, voiceId = p.id,
      clips = if (blake) 9 else p.meetings * 3, clipMeetings = p.meetings,
      contacts = if (blake) listOf(Contact("phone", "+1 310 555 0142"), Contact("email", "blake@company-a.example")) else emptyList(),
      aliases = p.aliases,
      meetings = if (blake) listOf(
        MeetingEntry(me.jagajaga.suslik.meetings.MeetingsDemo.PITCH, "Meeting 1", "2026-10-29T15:15:00", 1518.0, "Google Meet",
          "Summary 1.", "🗓️", VIOLET),
        MeetingEntry("r_coffee", "Event 1", "2026-10-16T13:00:00", 1260.0, "Place 1",
          "Summary 2.", "☕", ORANGE),
      ) else emptyList(),
      registryId = "p_" + p.id.removePrefix("v_"),
      samples = if (blake) VoiceSamples.ordered(listOf(
        VoiceSample("meeting:${me.jagajaga.suslik.meetings.MeetingsDemo.PITCH}:2", "meeting", me.jagajaga.suslik.meetings.MeetingsDemo.PITCH, 2,
          "Meeting 1", "2026-10-29T15:15:00", 552.0, true, true, 0.91),
        VoiceSample("meeting:r_coffee:1", "meeting", "r_coffee", 1, "Event 1", "2026-10-16T13:00:00", 431.0, true, false, 0.74),
        VoiceSample("telegram:blake-note", "voice note", null, null, "blake-note", null, 18.0, true, true, null),
        VoiceSample("meeting:r_demo_day:4", "meeting", "r_demo_day", 4, "Event 2", "2026-10-08T17:00:00", 96.0, false, false, 0.48),
      )) else emptyList(),
      similar = if (blake) listOf(VoiceChoice("v_u3", "Speaker 3", false, false, 0, 0.82), VoiceChoice("v_conrad", "Conrad Doyle", true, false, 0, 0.41))
        else emptyList(),
    )
  }

  /** The registry as the person picker sees it: everyone named in a meeting, plus people known only from elsewhere. */
  fun pickable(): List<PersonChoice> = list().people.map { p ->
    PersonChoice("p_" + p.id.removePrefix("v_"), p.name, p.aliases + (if (p.id == "v_ari") listOf("Ари Бассо") else emptyList()),
      "p_" + p.id.removePrefix("v_"), p.meetings, p.lastSeen, listOfNotNull(p.company), p.accent)
  } + listOf(
    PersonChoice("p_lydia", "Lydia Haven", listOf("Лидия Хейвен"), "p_lydia", hints = listOf("company-a.example", "calendar")),
    PersonChoice("p_mikhail", "Михаил Зорин", listOf("Миша"), "p_mikhail", hints = listOf("…0001", "Telegram")),
    PersonChoice("p_brianna", "Brianna Cole", emptyList(), "p_brianna", hints = listOf("company-b.example", "contacts")),
  )

  /** Every voice, for the merge picker. */
  fun choices(): List<VoiceChoice> = list().let { l ->
    listOf(VoiceChoice("owner", "You", true, true, 40)) +
      l.people.map { VoiceChoice(it.id, it.name, true, false, it.meetings, accent = it.accent) } +
      l.unknown.map { VoiceChoice(it.id, it.label, false, false, it.meetings) }
  }

  /** The demo's dossier (the person screen's Info tab): Blake Ito's, sourced; others have little on record. */
  fun dossier(id: String): String = if (id != BLAKE) "{\"status\":\"empty\",\"counts\":{\"meetings\":0}}" else """
    {"status":"ready","name":"Blake Ito","updatedAt":1794390000,
     "contacts":[{"kind":"phone","value":"+1 310 555 0142","label":null},{"kind":"email","value":"blake@company-a.example","label":null},
       {"kind":"telegram","value":"Blake Ito","label":"Telegram","ref":{"telegramChatId":5550142}}],
     "counts":{"meetings":2,"transcriptLines":184,"calendar":3,"notes":4,"emails":6,"telegram":23,"whatsapp":0,"memory":2,"chats":3,"googleContacts":1},
     "dossier":{"summary":"Blake Ito works at Company A. Summary text.","sourceCount":12,
       "facts":[{"text":"Works at Company A","sources":["S1","S5"]},{"text":"Fact 1","sources":["S1"]},
         {"text":"Fact 2","sources":["S2"]},{"text":"Fact 3","sources":["S2","S6"]},
         {"text":"Fact 4","sources":["S4"]}],
       "topics":[{"text":"Topic 1","sources":["S1"]},{"text":"Topic 2","sources":["S2"]},{"text":"Topic 3","sources":["S4"]}],
       "threads":[{"text":"Thread 1","who":"you","sources":["S1","S4"]},{"text":"Thread 2","who":"you","sources":["S6"]},
         {"text":"Thread 3","who":"them","sources":["S5"]}],
       "lastContact":{"date":"2026-10-29","kind":"meeting","about":"Meeting 1","sources":["S1"]}},
     "sources":[{"id":"S1","kind":"meeting","title":"Meeting 1","date":"2026-10-29","ref":{"meeting":"${me.jagajaga.suslik.meetings.MeetingsDemo.PITCH}"}},
       {"id":"S2","kind":"meeting","title":"Event 1","date":"2026-10-16","ref":{"meeting":"r_coffee"}},
       {"id":"S4","kind":"email","title":"Email 1","date":"2026-11-02","ref":{"note":"People/Blake Ito.md"}},
       {"id":"S5","kind":"telegram","title":"Telegram: Blake Ito","date":"2026-11-03","ref":{}},
       {"id":"S6","kind":"chat","title":"Week plan","date":"2026-11-01","ref":{"chat":0}}]}
  """.trimIndent()

  fun notes(id: String): List<NoteEntry> = if (id != BLAKE) emptyList() else listOf(
    NoteEntry("People/Blake Ito.md", "Blake Ito", "Works at Company A.", true),
    NoteEntry("Real Meetings/2026-10-29 Meeting 1.md", "Meeting 1", "Summary 1.", false),
    NoteEntry("Projects/Note 2.md", "Note 2", "A list.", false),
    NoteEntry("Daily/2026-10-29.md", "2026-10-29", "Meeting with Blake Ito.", false),
  )
}
