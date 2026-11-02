/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.people

import java.util.Locale

/** Someone a voice can be named as: a registry person (or, without the registry, a named voice). */
data class PersonChoice(
  /** Registry id (p_…) when known, else the voice id. */
  val id: String,
  val name: String,
  val aliases: List<String> = emptyList(),
  /** The registry person to link exactly (sent as person_id); null when only the voice is known. */
  val registryId: String? = null,
  val meetings: Int = 0,
  /** ISO local time of the last meeting, or null. */
  val lastSeen: String? = null,
  /** What else is known (email domain, "…0142", where from), for people without meetings. */
  val hints: List<String> = emptyList(),
  /** A built-in Telegram X accent; null picks one from the id. */
  val accent: Int? = null,
)

/**
 * Ranking for the person picker (pure, JVM-tested): a name or other name equal to the query first, then names where
 * the query starts the name or one of its words, then names containing it; anything else the server matched (another
 * script, an email or phone) keeps its server order after those. Case-insensitive, any script; "ё" counts as "е".
 */
object PersonSearch {
  enum class Tier { EXACT, PREFIX, CONTAINS, OTHER }

  data class Match(val choice: PersonChoice, val tier: Tier, /** The other name that matched, when the name didn't. */ val via: String?)

  fun norm(s: String): String = s.trim().lowercase(Locale.ROOT).replace('ё', 'е').split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

  private fun words(s: String) = s.split(' ', '-', '.', ',', '(', ')', '"', '«', '»').filter { it.isNotEmpty() }

  /** How [name] matches the normalised query [q]. */
  fun tierOf(name: String, q: String): Tier {
    val n = norm(name)
    if (n.isEmpty() || q.isEmpty()) return Tier.OTHER
    if (n == q) return Tier.EXACT
    if (n.startsWith(q)) return Tier.PREFIX
    // Every query word starts some word of the name ("bla it" → "Blake Ito", "ito" → "Blake Ito").
    val nw = words(n)
    val qw = q.split(' ')
    if (qw.all { w -> nw.any { it.startsWith(w) } }) return Tier.PREFIX
    if (n.contains(q)) return Tier.CONTAINS
    return Tier.OTHER
  }

  /** One person against the query: their best name (the main name wins a tie). */
  fun match(c: PersonChoice, query: String): Match {
    val q = norm(query)
    val main = tierOf(c.name, q)
    var best = Match(c, main, null)
    for (a in c.aliases) {
      val t = tierOf(a, q)
      if (t < best.tier) best = Match(c, t, a)
    }
    return best
  }

  /**
   * [people] (in the server's order) ranked for [query]. With [keepOthers], people none of whose names match locally
   * stay at the end (the server found them some other way); otherwise they are dropped.
   */
  fun rank(people: List<PersonChoice>, query: String, keepOthers: Boolean = true): List<Match> {
    if (norm(query).isEmpty()) return people.map { Match(it, Tier.OTHER, null) }
    return people.distinctBy { it.id }.mapIndexed { i, c -> Triple(match(c, query), i, c) }
      .filter { keepOthers || it.first.tier != Tier.OTHER }
      .sortedWith(compareBy<Triple<Match, Int, PersonChoice>> { it.first.tier }
        .thenBy { if (it.first.tier == Tier.OTHER) 0 else if (it.first.via == null) 0 else 1 }
        .thenBy { if (it.first.tier == Tier.OTHER) 0 else -it.third.meetings }
        .thenBy { it.second })
      .map { it.first }
  }

  /** The person whose name or other name is exactly [query], if any (the picker offers them first). */
  fun exact(people: List<PersonChoice>, query: String): PersonChoice? =
    rank(people, query, keepOthers = false).firstOrNull { it.tier == Tier.EXACT }?.choice

  /** The typed text as a new person's name: single spaces, nothing around; null when there's nothing. */
  fun newName(query: String): String? = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").takeIf { it.isNotEmpty() && it.length <= 80 }
}
