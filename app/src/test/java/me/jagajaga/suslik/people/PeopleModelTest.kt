package me.jagajaga.suslik.people

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** The People list's sections and row texts (design 08). */
class PeopleModelTest {
  private fun p(name: String, meetings: Int = 1, last: String? = null, company: String? = null) =
    PersonEntry(name.lowercase(), name, meetings, last, company)

  @Test
  fun initials() {
    assertEquals("BK", People.initials("Blake Ito"))
    assertEquals("AV", People.initials("Anna van Vliet"))
    assertEquals("M", People.initials("Madonna"))
    assertEquals("СК", People.initials("суслик кот"))
    assertEquals("?", People.initials("  "))
  }

  @Test
  fun sectionsByFirstLetterWithOthersLast() {
    val s = People.sections(listOf(p("conrad Doyle"), p("Blake Ito"), p("Ari Basso"), p("Anna Kovacs"), p("42 Club"), p("Celeste Jarvis")), Locale.ENGLISH)
    assertEquals(listOf("A", "B", "C", "#"), s.map { it.first })
    assertEquals(listOf("Anna Kovacs", "Ari Basso"), s[0].second.map { it.name })
    assertEquals(listOf("Celeste Jarvis", "conrad Doyle"), s[2].second.map { it.name })
  }

  @Test
  fun subtitleLikeTheMockup() {
    val date = { iso: String -> People.date(iso)!!.let { (_, m, d) -> listOf("", "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")[m] + " " + d } }
    val word = { n: Int -> People.en(n, "meeting", "meetings") }
    assertEquals("4 meetings · last Oct 22", People.subtitle(p("Ari Basso", 4, "2026-10-22T10:00:00"), date, word, "last"))
    assertEquals("1 meeting · Oct 29 · Company A", People.subtitle(p("Blake Ito", 1, "2026-10-29T15:15:00", "Company A"), date, word, "last"))
    assertEquals("Mapwise", People.subtitle(p("X", 0, null, "Mapwise"), date, word, "last"))
  }

  @Test
  fun voicesSummary() {
    val v = listOf(VoiceEntry("a", "Speaker 1", 1, null, "Conrad"), VoiceEntry("b", "Speaker 2", 1, null, null))
    assertEquals("2 unknown voices · 1 suggested", People.voicesSummary(v, { "$it unknown voices" }, { "$it suggested" }))
    assertEquals("1 unknown voices", People.voicesSummary(v.drop(1), { "$it unknown voices" }, { "$it suggested" }))
  }

  @Test
  fun russianPlurals() {
    assertEquals(listOf("1 встреча", "3 встречи", "5 встреч", "11 встреч", "22 встречи"),
      listOf(1, 3, 5, 11, 22).map { People.ru(it, "встреча", "встречи", "встреч") })
  }

  @Test
  fun searchNamesAndMatching() {
    assertEquals(listOf("Blake Ito", "blake"), People.searchNames("Blake Ito", listOf("BK", "blake", "Blake", "?")))
    assertTrue(People.matches(PersonEntry("1", "Blake Ito", 1, null, aliases = listOf("Блейк")), "блей"))
    assertTrue(!People.matches(p("Blake Ito"), "anna"))
  }

  @Test
  fun dates() {
    assertEquals(Triple(2026, 10, 29), People.date("2026-10-29T15:15:00"))
    assertEquals(null, People.date("garbage"))
    assertTrue(People.millis("2026-10-29T15:15:00")!! > People.millis("2026-10-29")!!)
  }

  @Test
  fun waveformIsStableAndInRange() {
    val a = People.waveform("v_blake")
    assertTrue(a.contentEquals(People.waveform("v_blake")))
    assertTrue(a.all { it in 1..31 })
    assertTrue(a.toSet().size > 5)
  }
}
