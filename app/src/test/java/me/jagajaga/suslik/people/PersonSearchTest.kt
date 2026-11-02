package me.jagajaga.suslik.people

import me.jagajaga.suslik.people.PersonSearch.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PersonSearchTest {
  private val blake = PersonChoice("p_1", "Blake Ito", listOf("Blake"), "p_1", meetings = 2)
  private val blakely = PersonChoice("p_2", "Blakely Lowe", meetings = 9)
  private val oblake = PersonChoice("p_3", "Seán O'Blake", meetings = 1)
  private val tkach = PersonChoice("p_4", "Олег Ткаченко", listOf("Ткач"), "p_4", meetings = 3)
  private val tkachuk = PersonChoice("p_5", "Ирина Ткачук", meetings = 7)
  private val artem = PersonChoice("p_6", "Артём Белов", meetings = 1)
  /** Found by the server by email, matching no name here. */
  private val byEmail = PersonChoice("p_7", "Lydia Haven", meetings = 0)

  private fun ids(query: String, list: List<PersonChoice>) = PersonSearch.rank(list, query).map { it.choice.id }

  @Test
  fun exactAliasBeatsPrefixAndMoreMeetings() {
    // "Ткач" is Oleg's other name: he comes first although Irina's name also starts with it and she has more meetings.
    assertEquals(listOf("p_4", "p_5"), ids("Ткач", listOf(tkachuk, tkach)))
    val m = PersonSearch.rank(listOf(tkachuk, tkach), "ткач").first()
    assertEquals(Tier.EXACT, m.tier)
    assertEquals("Ткач", m.via)
  }

  @Test
  fun exactThenPrefixThenContainsThenOthers() {
    assertEquals(listOf("p_1", "p_2", "p_3", "p_7"), ids("blake", listOf(byEmail, oblake, blakely, blake)))
    assertEquals(listOf(Tier.EXACT, Tier.PREFIX, Tier.CONTAINS, Tier.OTHER), PersonSearch.rank(listOf(byEmail, oblake, blakely, blake), "blake").map { it.tier })
  }

  @Test
  fun prefixOfAnyWordAndMultiWordQueries() {
    assertEquals(Tier.PREFIX, PersonSearch.tierOf("Blake Ito", "ito"))
    assertEquals(Tier.PREFIX, PersonSearch.tierOf("Blake Ito", "bla it"))
    assertEquals(Tier.PREFIX, PersonSearch.tierOf("Blake Ito", "ito blake"))
    assertEquals(Tier.CONTAINS, PersonSearch.tierOf("Blake Ito", "ake"))
    assertEquals(Tier.OTHER, PersonSearch.tierOf("Blake Ito", "zed"))
  }

  @Test
  fun caseInsensitiveLatinAndCyrillic() {
    assertEquals(listOf("p_1"), PersonSearch.rank(listOf(blake, tkach), "BLAKE ITO", keepOthers = false).map { it.choice.id })
    assertEquals(Tier.EXACT, PersonSearch.match(blake, "  blake   ITO ").tier)
    assertEquals(Tier.EXACT, PersonSearch.match(tkach, "ОЛЕГ ткаченко").tier)
    assertEquals(Tier.PREFIX, PersonSearch.match(tkach, "олег").tier)
    // ё and е are the same letter for search.
    assertEquals(Tier.PREFIX, PersonSearch.match(artem, "артем").tier)
  }

  @Test
  fun withinATierTheMainNameThenMoreMeetings() {
    val alsoBlake = PersonChoice("p_8", "Robert Smith", listOf("Blake I"), meetings = 50)
    // Both start with "bla": Blakely by name (9 meetings), Blake Ito by name (2), Robert by an alias only.
    assertEquals(listOf("p_2", "p_1", "p_8"), ids("bla", listOf(alsoBlake, blake, blakely)))
  }

  @Test
  fun othersDroppedOnRequestAndEmptyQueryKeepsOrder() {
    assertEquals(listOf("p_1"), PersonSearch.rank(listOf(byEmail, blake), "blake", keepOthers = false).map { it.choice.id })
    assertEquals(listOf("p_7", "p_1"), ids("  ", listOf(byEmail, blake)))
  }

  @Test
  fun exactAndNewName() {
    assertEquals("p_4", PersonSearch.exact(listOf(tkachuk, tkach), "ткач")?.id)
    assertNull(PersonSearch.exact(listOf(tkachuk, tkach), "ткаче"))
    assertEquals("Иван Петров", PersonSearch.newName("  Иван   Петров "))
    assertNull(PersonSearch.newName("   "))
  }
}
