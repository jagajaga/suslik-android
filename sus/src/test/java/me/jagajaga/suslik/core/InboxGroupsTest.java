/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.junit.Test;

/** feature: inbox */
public class InboxGroupsTest {
  private static final ZoneId ZONE = ZoneId.of("Europe/Lisbon");
  private static long at (int day, int hour) {
    return ZonedDateTime.of(2026, 12, day, hour, 30, 0, 0, ZONE).toEpochSecond();
  }

  @Test public void unreadWaitsHoweverOldAndReadGoesByThePhonesDay () {
    long now = at(20, 0); // half past midnight
    assertEquals(InboxGroups.Part.WAITING, InboxGroups.of(false, true, at(2, 9), now, ZONE));
    assertEquals("only news", InboxGroups.Part.NEW, InboxGroups.of(false, false, at(2, 9), now, ZONE));
    assertEquals("read, whatever it asked", InboxGroups.Part.TODAY, InboxGroups.of(true, true, now - 60, now, ZONE));
    assertEquals(InboxGroups.Part.TODAY, InboxGroups.of(true, false, now - 60, now, ZONE));
    assertEquals("an hour ago, but the day before", InboxGroups.Part.YESTERDAY, InboxGroups.of(true, false, now - 3600, now, ZONE));
    assertEquals(InboxGroups.Part.EARLIER, InboxGroups.of(true, false, at(18, 23), now, ZONE));
    assertEquals("a server clock a little ahead", InboxGroups.Part.TODAY, InboxGroups.of(true, false, at(21, 0), now, ZONE));
  }

  @Test public void readIsNotAnAnswer () {
    assertTrue(InboxGroups.settled(false, false));
    assertFalse(InboxGroups.settled(true, false));
    assertTrue(InboxGroups.settled(true, true));
  }

  @Test public void answersAreKeptOnceAndBounded () {
    String s = InboxGroups.remember(null, "a", 2);
    assertEquals("a\nb", InboxGroups.remember(s, "b", 2));
    assertEquals("b\na", InboxGroups.remember("a\nb", "a", 2));
    assertEquals("b\nc", InboxGroups.remember("a\nb", "c", 2));
  }

  @Test public void theNoteCounts () {
    assertEquals("Nothing waiting", InboxGroups.note(0));
    assertEquals("2 waiting", InboxGroups.note(2));
  }
}
