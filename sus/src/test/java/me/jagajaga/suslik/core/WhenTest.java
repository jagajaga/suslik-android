package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

import org.junit.After;
import org.junit.Test;

import java.time.ZoneId;
import java.util.Locale;

/** The one local-time helper: the phone's zone, locale and 12/24 hours; never the server's zone or the UTC day. */
public class WhenTest {
  private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin"), LA = ZoneId.of("America/Los_Angeles");
  private static final When.Style H24 = new When.Style(BERLIN, Locale.ENGLISH, true, "d MMM", "d MMM y");
  private static final When.Style H12 = new When.Style(LA, Locale.ENGLISH, false, "d MMM", "d MMM y");
  /** The US order a phone in en_US hands over ("MMM d"). */
  private static final When.Style US = new When.Style(LA, Locale.US, false, "MMM d", "MMM d, y");
  /** 2026-12-05 18:26:00 UTC: 19:26 in Berlin, 10:26 AM in Los Angeles. */
  private static final long AT = 1796495160L;

  @After public void reset () {
    When.use(null);
  }

  @Test public void clockTimeFollowsTheZoneAndTheHourSetting () {
    assertEquals("19:26", When.time(AT, H24));
    assertEquals("10:26\u00a0AM", When.time(AT, H12));
    assertEquals("8:30\u00a0PM", When.clock(20, 30, H12));
    assertEquals("20:30", When.clock(20, 30, H24));
  }

  @Test public void aMomentIsAsShortAsItCanBe () {
    assertEquals("19:26", When.when(AT, AT + 60, H24));
    assertEquals("Mon 19:26", When.when(AT + 2 * 86400, AT, H24));           // within the coming week
    assertEquals("3 Dec, 19:26", When.when(AT - 2 * 86400, AT, H24));        // this year
    assertEquals("5 Dec 2025", When.when(AT - 365 * 86400, AT, H24));         // another year: the day alone
    assertEquals("Dec 3, 10:26\u00a0AM", When.when(AT - 2 * 86400, AT, US));      // the locale's own order
  }

  @Test public void anIsoTimeIsTheUsersDayNotTheUtcDay () {
    // 23:30 UTC on 5 Dec is already 6 Dec in Berlin, still 5 Dec in Los Angeles
    assertEquals("6 Dec", When.day("2026-12-05T23:30:00Z", "2026-12-06", H24));
    assertEquals("5 Dec", When.day("2026-12-05T23:30:00Z", "2026-12-05", H12));
    assertEquals("6 Dec", When.day("2026-12-05T15:30:00-08:00", "2026-12-06", H24));
    // a bare day is that day wherever the phone is
    assertEquals("5 Dec", When.day("2026-12-05", "2026-12-05", H12));
    assertEquals("5 Dec 2025", When.day("2025-12-05", "2026-12-05", H24));
    // no "today" that is a day: always with the year
    assertEquals("1 Jan 2015", When.day("2015-01-01", "0000", H24));
    assertNull(When.day("garbage", "2026-12-05", H24));
    assertNull(When.day(null, "2026-12-05", H24));
  }

  @Test public void parsingHonoursTheOffset () {
    assertEquals(AT, When.parse("2026-12-05T18:26:00Z", BERLIN));
    assertEquals(AT, When.parse("2026-12-05T10:26:00-08:00", BERLIN));
    assertEquals(AT, When.parse("2026-12-05T10:26:00.250-08:00", BERLIN));
    // a bare wall-clock time (servers before offsets) is the phone's
    assertEquals(AT, When.parse("2026-12-05T19:26:00", BERLIN));
    assertEquals(AT, When.parse("2026-12-05 19:26:00", BERLIN));
    assertEquals(-1, When.parse("nope", BERLIN));
  }

  @Test public void agoHasOneWording () {
    assertEquals("just now", When.ago(AT, AT + 30));
    assertEquals("5 min ago", When.ago(AT, AT + 300));
    assertEquals("3 h ago", When.ago(AT, AT + 3 * 3600));
    assertEquals("1 day ago", When.ago(AT, AT + 86400));
    assertEquals("12 days ago", When.ago(AT, AT + 12 * 86400));
    assertEquals("12 s ago", When.agoTicking(AT, AT + 12));
    // the old helpers say the same
    assertEquals("2 days ago", Updates.ago(2 * 86400_000L));
    assertEquals("2 days ago", Freshness.age(0, 2 * 86400_000L));
    assertEquals("2 days ago", MemorySourcesQueue.ago(2 * 86400_000L));
  }

  @Test public void scheduleIsShownInLocalTime () {
    assertEquals("every 30 minutes", When.schedule(1800, null, H24));
    assertEquals("every hour", When.schedule(3600, null, H24));
    assertEquals("daily", When.schedule(86400, null, H24));
    // the server's next runs at 12:00 and 16:00 UTC: 13:00 and 17:00 in Berlin, 4:00 AM and 8:00 AM in Los Angeles
    long noon = 1796472000L, four = noon + 4 * 3600;
    assertEquals("daily at 13:00 and 17:00", When.schedule(0, new long[] {four, noon}, H24));
    assertEquals("daily at 4:00\u00a0AM and 8:00\u00a0AM", When.schedule(0, new long[] {noon, four}, H12));
    assertNull(When.schedule(0, null, H24));
  }

  /**
   * Seven runs a day (Notes: 00:45, 06:45, … 21:45 UTC) are how many and the next one, never a wall of seven times; the
   * next is the earliest of the next runs, in this zone.
   */
  @Test public void manyRunsADayAreCountedWithTheNext () {
    long base = 1796472000L - 12 * 3600 + 45 * 60; // 2026-12-14 00:45 UTC
    long[] runs = new long[7];
    int[] hours = {0, 6, 9, 12, 15, 18, 21};
    for (int i = 0; i < 7; i++) runs[i] = base + hours[i] * 3600L + (hours[i] < 12 ? 86400 : 0); // as sent at 11:00 UTC
    assertEquals("7 times a day · next at 13:45", When.schedule(0, runs, H24));                 // 12:45 UTC in Berlin
    assertEquals("7 times a day · next at 4:45\u00a0AM", When.schedule(0, runs, H12));          // and in Los Angeles
    // two are still both said
    assertEquals("daily at 13:00 and 17:00", When.schedule(0, new long[] {1796472000L, 1796472000L + 4 * 3600}, H24));
  }

  /** Every time shown is one unit: no space a line may break at ("1:45 / PM" on a phone). */
  @Test public void timesNeverBreak () {
    for (String t : new String[] {When.time(AT, H12), When.clock(20, 30, H12), When.when(AT - 86400, AT, H12),
        When.schedule(0, new long[] {1796472000L, 1796472000L + 4 * 3600}, H12)}) {
      assertFalse("a breakable space before AM/PM: " + t, t.matches(".*\\d[ \u202f](AM|PM).*"));
    }
  }

  @Test public void theAppsStyleIsUsedEverywhere () {
    When.use(() -> H12);
    assertEquals("10:26\u00a0AM", When.time(AT));
    // Data health's dates: a stamp late on 5 Dec UTC is 5 Dec in Los Angeles ...
    assertEquals("5 Dec", GraphText.date("2026-12-05T23:30:00Z", "2026-12-05"));
    When.use(() -> H24);
    // ... and 6 Dec in Berlin (cutting the stamp to its first ten characters said 5 Dec)
    assertEquals("6 Dec", GraphText.date("2026-12-05T23:30:00Z", "2026-12-06"));
    When.use(() -> H12);
    assertEquals("10:26\u00a0AM", CardFold.when(AT, AT + 60, java.util.TimeZone.getTimeZone(LA)));
  }
}
