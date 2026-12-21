/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** The Questions tab's own words (design 07, 07b): a found trip's short days, when a question came, and first names. */
// feature: asks.list
public class QuestionsWordsTest {
  private final CircleWords en = CircleWords.of("en"), ru = CircleWords.of("ru");

  private static String plain (String s) {
    return s == null ? null : s.replace(me.jagajaga.suslik.core.When.NBSP, ' ');
  }

  @Test public void aTripsDaysAreShortAndSayTheYearOnlyWhenItIsAnother () {
    assertEquals("21–27 Dec", plain(en.span("2026-12-21", "2026-12-27", "2026-12-19")));
    assertEquals("one day once", "21 Dec", plain(en.span("2026-12-21", "2026-12-21", "2026-12-19")));
    assertEquals("28 Dec–3 Jan 2027", plain(en.span("2026-12-28", "2027-01-03", "2026-12-19")));
    assertEquals("never \"Jan 8, 2027 – Jan 12, 2027\"", "8–12 Jan 2027", plain(en.span("2027-01-08", "2027-01-12", "2026-12-19")));
    assertEquals("30 Nov–2 Dec", plain(en.span("2026-11-30", "2026-12-02", "2026-12-19")));
    assertEquals("21 – 27 дек", plain(ru.span("2026-12-21", "2026-12-27", "2026-12-19")));
    assertNull("backwards", en.span("2026-12-27", "2026-12-21", "2026-12-19"));
    assertNull("no day", en.span("2026-12", "2026-12-21", "2026-12-19"));
    String kept = en.span("2026-12-21", "2026-12-27", "2026-12-19");
    assertEquals("a narrow screen never breaks inside it", -1, kept.indexOf(' '));
  }

  @Test public void whenAQuestionCameIsHowLongAgo () {
    long now = 1_800_000_000_000L;
    assertEquals("just now", en.ago(now - 20_000, now));
    assertEquals("12\u00a0min ago", en.ago(now - 12 * 60_000, now));
    assertEquals("1\u00a0h ago", en.ago(now - 61 * 60_000, now));
    assertEquals("23\u00a0h ago", en.ago(now - (23 * 60 + 59) * 60_000L, now));
    assertEquals("2\u00a0d ago", en.ago(now - 49 * 3_600_000L, now));
    assertEquals("a clock ahead reads as now", "just now", en.ago(now + 60_000, now));
    assertEquals("12\u00a0мин назад", ru.ago(now - 12 * 60_000, now));
  }

  @Test public void aCardSpeaksOfTheFirstName () {
    assertEquals("Dana", CircleWords.firstName("Dana Kirsch"));
    assertEquals("Dana", CircleWords.firstName("  Dana   Kirsch "));
    assertEquals("Mia", CircleWords.firstName("Mia"));
    assertEquals("Dana asks", en.said("card.asks", "person", CircleWords.firstName("Dana Kirsch")));
    assertEquals("Tell Ana no", en.said("tellNo", "person", CircleWords.firstName("Ana Ruiz")));
  }

  @Test public void theFoundTripAndTheIntroAreDesign07s () {
    assertEquals("You're in Varmond, 21–27 Dec (from your calendar).", plain(en.said("found.trip.from", "place", "Varmond", "dates", en.span("2026-12-21", "2026-12-27", "2026-12-19"), "from", en.said("found.from.calendar"))));
    assertEquals("You're in Varmond, 21–27 Dec (from your notes).", plain(en.said("found.trip.from", "place", "Varmond", "dates", en.span("2026-12-21", "2026-12-27", "2026-12-19"), "from", en.said("found.from.notes"))));
    assertEquals("a trip whose row does not say where it was found says nothing of it", "You're in Varmond, 21–27 Dec.", plain(en.said("found.trip", "place", "Varmond", "dates", en.span("2026-12-21", "2026-12-27", "2026-12-19"))));
    assertEquals("Circles that can learn your whereabouts are told “in Varmond”. The others aren't told where you are.", en.said("found.told", "place", "Varmond"));
    // suslik#301: true of automatic circles too
    assertEquals("Suslik wrote an answer to each question. Nothing goes out until you tap Send, except in circles you set to answer automatically: there it goes at the time shown unless you answer first.", en.said("asks.intro"));
    assertEquals("Suslik wrote this from your calendar", en.said("suggestion.from", "from", en.said("suggestion.from.calendar")));
    assertEquals("Suslik wrote this from your whereabouts", en.said("suggestion.from", "from", en.said("suggestion.from.travel")));
  }
}
