/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.skills

/** The skill the demo chat's "💾 Learned" notice names (FakeBackend.DEMO_SKILL_NOTICE), for the offline demo. */
object SkillsDemo {
  private const val HOUR = 3_600_000L

  fun skill(name: String): Skill? {
    if (name != "community-people-scouting") return null
    val at = System.currentTimeMillis() - 2 * 24 * HOUR
    val diff = listOf(
      DiffLine(' ', "---"),
      DiffLine(' ', "name: community-people-scouting"),
      DiffLine('-', "description: Use when asked who in a community he should talk to."),
      DiffLine('+', "description: Use when asked who in a community he should talk to (a mentor, a peer, a hire), and to follow up on replies."),
      DiffLine(' ', "---"),
      DiffLine('…', "", 21),
      DiffLine(' ', "## Send and track replies"),
      DiffLine(' ', "- Send only after his go-ahead for these specific emails, as a `confirm` card."),
      DiffLine('+', "- Once sent, check the thread for replies before he asks, and tell him who answered."),
      DiffLine('+', "## Propose call times to repliers"),
      DiffLine('+', "- Offer two or three slots from his calendar, in the replier's time zone."),
    )
    return Skill(name, name, "Use when asked who in a community he should talk to (a mentor, a peer, a hire), and to follow up on replies.",
      """
      # Community people scouting

      Find the people in a community, field or organisation he should talk to, and help him reach them.

      ## Find them
      - Search his chats, meetings and notes first; then the community's public pages.
      - For each person: why them, how he knows them, the warmest way in.

      ## Draft the intro
      - One short email per person, in his voice; never send without his go-ahead.

      ## Send and track replies
      - Send only after his go-ahead for these specific emails, as a `confirm` card.
      - Once sent, check the thread for replies before he asks, and tell him who answered.

      ## Propose call times to repliers
      - Offer two or three slots from his calendar, in the replier's time zone.
      """.trimIndent(), false, at, 8, SkillChange(at, false, false, 4, 1, diff))
  }
}
