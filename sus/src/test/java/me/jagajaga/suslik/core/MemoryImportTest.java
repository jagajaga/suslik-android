package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.time.ZoneId;
import java.time.ZonedDateTime;

/** The memory import's answer (GET /api/v1/memory-import) and its words: parsing, plurals, money, times, pauses. */
public class MemoryImportTest {
  private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
  /** Wed 25 Nov 2026, 14:20 in Berlin. */
  private static final long NOW = ZonedDateTime.of(2026, 11, 25, 14, 20, 0, 0, BERLIN).toEpochSecond();
  private static final String NB = " ";

  private static long at (int month, int day, int hour, int minute) {
    return ZonedDateTime.of(2026, month, day, hour, minute, 0, 0, BERLIN).toEpochSecond();
  }

  private static MemoryImport demo (String state) throws Exception {
    return MemoryImport.parse(DemoMemoryImport.json(state, NOW, BERLIN));
  }

  // ---------------------------------------------------------------- parsing

  @Test
  public void parsesTheSpecExample () throws Exception {
    MemoryImport m = MemoryImport.parse("{\"state\":\"importing\",\"ai\":\"api-key\",\"cap\":{\"usd\":5,\"period\":\"day\"},"
      + "\"sources\":[{\"id\":\"telegram\",\"total\":12000,\"done\":3400}],\"episodes\":{\"total\":12000,\"done\":3400,\"left\":8600},"
      + "\"estimate\":{\"seconds\":5184000,\"usd\":172.4},\"spent\":{\"usd\":1.24,\"period\":\"day\"},"
      + "\"paused_until\":null,\"paused_reason\":null,\"updated\":1795620000}");
    assertEquals(MemoryImport.State.IMPORTING, m.state);
    assertEquals(MemoryImport.Ai.API_KEY, m.ai);
    assertEquals(5.0, m.cap.usd, 0);
    assertFalse(m.cap.isMonthly());
    assertEquals(1.24, m.spent.usd, 0);
    assertEquals(12000, m.total);
    assertEquals(3400, m.done);
    assertEquals(8600, m.left);
    assertEquals(Long.valueOf(5184000), m.estimateSeconds);
    assertEquals(172.4, m.estimateUsd, 0);
    assertEquals(0, m.pausedUntil);
    assertNull(m.pausedReason);
    assertEquals(1795620000L, m.updated);
    assertTrue(m.isShown());
  }

  @Test
  public void nullsMeanNotKnown () throws Exception {
    MemoryImport m = demo("subscription");
    assertEquals(MemoryImport.Ai.SUBSCRIPTION, m.ai);
    assertNull(m.estimateSeconds);
    assertNull(m.estimateUsd);
    assertEquals(0.2, m.cap.share, 1e-9);
    assertNull(m.cap.usd);
    assertNull(m.pausedReason);
    MemoryImport bare = MemoryImport.parse("{\"state\":\"waiting\",\"ai\":null,\"cap\":null,\"sources\":[],\"estimate\":null,\"spent\":null}");
    assertNull(bare.ai);
    assertNull(bare.cap);
    assertNull(bare.spent);
    assertEquals(0, bare.total);
    assertEquals(-1f, bare.fraction(), 0);
  }

  @Test
  public void shownOnlyWithSourcesOrPastWaiting () throws Exception {
    assertFalse(MemoryImport.parse("{\"state\":\"waiting\",\"sources\":[]}").isShown());
    assertTrue(MemoryImport.parse("{\"state\":\"waiting\",\"sources\":[{\"id\":\"telegram\",\"total\":0,\"done\":0}]}").isShown());
    assertTrue(MemoryImport.parse("{\"state\":\"done\",\"sources\":[]}").isShown());
    assertFalse(demo("off").isShown());
    // an unknown state from a newer server reads as waiting, not as a crash
    assertEquals(MemoryImport.State.WAITING, MemoryImport.parse("{\"state\":\"rebalancing\"}").state);
  }

  @Test
  public void badNumbersAreClamped () throws Exception {
    MemoryImport m = MemoryImport.parse("{\"state\":\"importing\",\"episodes\":{\"total\":100,\"done\":250},"
      + "\"cap\":{\"usd\":-3},\"spent\":{\"share\":7},\"estimate\":{\"seconds\":-5,\"usd\":-1}}");
    assertEquals(100, m.done);
    assertEquals(1f, m.fraction(), 0);
    assertNull(m.cap);
    assertEquals(1.0, m.spent.share, 0);
    assertEquals(Long.valueOf(0), m.estimateSeconds);
    assertNull(m.estimateUsd);
  }

  @Test
  public void totalsFromSourcesWhenEpisodesAreMissing () throws Exception {
    MemoryImport m = MemoryImport.parse("{\"state\":\"importing\",\"sources\":[{\"id\":\"telegram\",\"total\":10,\"done\":4},{\"id\":\"gmail\",\"total\":5,\"done\":5}]}");
    assertEquals(15, m.total);
    assertEquals(9, m.done);
    assertEquals(6, m.left);
  }

  // ---------------------------------------------------------------- words

  @Test
  public void aListedSourceIsCountedSoItsZeroIsNeverCounting () throws Exception {
    // 26 Nov: Telegram and Gmail, counted and caught up, read "Counting…" for hours (the server sent total 0).
    MemoryImport m = MemoryImport.parse("{\"state\":\"importing\",\"sources\":[{\"id\":\"telegram\",\"total\":0,\"done\":0},"
      + "{\"id\":\"whatsapp\",\"total\":12345,\"done\":12000},{\"id\":\"gmail\",\"total\":5000,\"done\":5000}]}");
    assertEquals("No history found to import", MemoryImportText.sourceValue(m.sources.get(0)));
    assertEquals("12,000 of 12,345 conversation-days", MemoryImportText.sourceValue(m.sources.get(1)));
    assertEquals("Done · 5,000 mail threads", MemoryImportText.sourceValue(m.sources.get(2)));
  }

  @Test
  public void progressLineAsSpecified () throws Exception {
    MemoryImport m = demo("importing");
    // a feeder sends now: the time left is the headline's
    assertEquals("Importing · about 2 months left", MemoryImportText.headline(m, NOW, BERLIN, true));
    assertEquals("42,127 of 106,240 conversation-days · about $172\u00a0more", MemoryImportText.detail(m, NOW, BERLIN, true));
    assertTrue(MemoryImportText.hasBar(m));
    assertEquals("39% · about 2 months left", MemoryImportText.summary(m, NOW, BERLIN, true));
  }

  @Test
  public void pluralsOfConversationDays () {
    assertEquals("0 of 1 conversation-day", MemoryImportText.progress(0, 1, false));
    assertEquals("1 of 2 conversation-days", MemoryImportText.progress(1, 2, false));
    assertEquals("1 conversation-day imported", MemoryImportText.imported(1, false));
    assertEquals("1,234,567 of 9,876,543 conversation-days", MemoryImportText.progress(1234567, 9876543, false));
  }

  @Test
  public void durations () {
    assertEquals("less than an hour", MemoryImportText.duration(1800));
    assertEquals("about 1 hour", MemoryImportText.duration(3600));
    assertEquals("about 5 hours", MemoryImportText.duration(5 * 3600));
    assertEquals("about 2 days", MemoryImportText.duration(2 * 86400));
    assertEquals("about 3 weeks", MemoryImportText.duration(21 * 86400));
    assertEquals("about 2 months", MemoryImportText.duration(5184000));
    assertEquals("about 3 years", MemoryImportText.duration(3 * 365 * 86400L));
  }

  @Test
  public void money () {
    assertEquals("$5", MemoryImportText.usd(5));
    assertEquals("$1.24", MemoryImportText.usd(1.24));
    assertEquals("$1,240.05", MemoryImportText.usd(1240.05));
    assertEquals("$172", MemoryImportText.aboutUsd(172.4));
    assertEquals("$4.50", MemoryImportText.aboutUsd(4.5));
    assertEquals("under $1", MemoryImportText.aboutUsd(0.3));
  }

  @Test
  public void capsAsSpecified () throws Exception {
    assertEquals("$5 a day", MemoryImportText.cap(demo("importing").cap));
    assertEquals("$40 a month", MemoryImportText.cap(demo("monthly").cap));
    assertEquals("20% of your weekly limit", MemoryImportText.cap(demo("subscription").cap));
    assertEquals("$1.24 of $5", MemoryImportText.spent(demo("importing").spent, demo("importing").cap));
    assertEquals("Used today", MemoryImportText.spentTitle(demo("importing").spent));
    assertEquals("1% of 20%", MemoryImportText.spent(demo("subscription").spent, demo("subscription").cap));
  }

  @Test
  public void subscriptionShowsNoTimeLeftUntilItHasARate () throws Exception {
    MemoryImport m = demo("subscription");
    // no placeholder sentence about a time it does not know (the owner)
    assertEquals("120 of 12,000 conversation-days", MemoryImportText.detail(m, NOW, BERLIN, true));
    assertNull(MemoryImportText.costLeft(m));
    // a subscription never shows a price, even if a server sent one
    m.estimateUsd = 50.0;
    assertNull(MemoryImportText.costLeft(m));
    assertEquals("1%", MemoryImportText.percent(m));
    assertEquals("1%", MemoryImportText.summary(m, NOW, BERLIN, true));
  }

  @Test
  public void pauseTimesInThePhonesZone () {
    assertEquals("19:00", MemoryImportText.when(at(11, 25, 19, 0), NOW, BERLIN, true));
    assertEquals("7:00\u00a0PM", MemoryImportText.when(at(11, 25, 19, 0), NOW, BERLIN, false));
    assertEquals("Mon 19:00", MemoryImportText.when(at(11, 30, 19, 0), NOW, BERLIN, true));
    // midnight is a day's start: the date alone, even within the week
    assertEquals("1 Dec", MemoryImportText.when(at(12, 1, 0, 0), NOW, BERLIN, true));
    assertEquals("Thu 0:30", MemoryImportText.when(at(11, 26, 0, 30), NOW, BERLIN, true));
    assertEquals("9 Dec, 19:00", MemoryImportText.when(at(12, 9, 19, 0), NOW, BERLIN, true));
    // the same instant reads differently in another zone
    assertEquals("13:00", MemoryImportText.when(at(11, 25, 19, 0), NOW, ZoneId.of("America/New_York"), true));
  }

  @Test
  public void weeklyImportPauseDoesNotImplyTheWholeAccountIsExhausted () throws Exception {
    MemoryImport m = MemoryImport.parse("{\"state\":\"paused\",\"ai\":\"subscription\",\"paused_reason\":\"subscription\","
      + "\"cap\":{\"share\":0.30},\"spent\":{\"share\":0.30},\"episodes\":{\"total\":10,\"done\":9,\"left\":1}}");
    assertEquals("Paused · Memory imports reached their weekly limit", MemoryImportText.headline(m, NOW, BERLIN, true));
    assertEquals("30% of 30%", MemoryImportText.spent(m.spent, m.cap));
  }

  @Test
  public void pausesAsSpecified () throws Exception {
    MemoryImport cap = demo("paused");
    assertEquals("Paused by your cap until 17:00", MemoryImportText.headline(cap, NOW, BERLIN, true));
    assertEquals("Paused until 17:00", MemoryImportText.summary(cap, NOW, BERLIN, true));
    assertTrue(MemoryImportText.hasBar(cap));

    MemoryImport monthly = demo("monthly");
    assertEquals("Paused: your monthly AI limit is reached until 1 Dec", MemoryImportText.headline(monthly, NOW, BERLIN, true));

    MemoryImport sub = demo("subscription");
    sub.state = MemoryImport.State.PAUSED;
    sub.pausedReason = MemoryImport.PauseReason.SUBSCRIPTION;
    sub.pausedUntil = at(11, 30, 19, 0);
    assertEquals("Paused until Mon 19:00 · Memory imports reached their weekly limit", MemoryImportText.headline(sub, NOW, BERLIN, true));
    sub.pausedUntil = 0;
    assertEquals("Paused · Memory imports reached their weekly limit", MemoryImportText.headline(sub, NOW, BERLIN, true));

    // a pause whose end has passed (the next refresh will say more) shows no stale time
    cap.pausedUntil = NOW - 60;
    assertEquals("Paused by your cap", MemoryImportText.headline(cap, NOW, BERLIN, true));
  }

  @Test
  public void monthlyLimitEndsOnTheFirst () {
    // a far date without a time reads as the day alone, as the spec's "until 1 Dec"
    long dec1 = ZonedDateTime.of(2026, 12, 1, 0, 0, 0, 0, BERLIN).toEpochSecond();
    long earlier = ZonedDateTime.of(2026, 11, 20, 12, 0, 0, 0, BERLIN).toEpochSecond();
    assertEquals("1 Dec", MemoryImportText.when(dec1, earlier, BERLIN, true));
    assertEquals("1 Jan 2027", MemoryImportText.when(ZonedDateTime.of(2027, 1, 1, 0, 0, 0, 0, BERLIN).toEpochSecond(), earlier, BERLIN, true));
  }

  @Test
  public void doneAndWaiting () throws Exception {
    MemoryImport done = demo("done");
    assertEquals("Your history is in memory", MemoryImportText.headline(done, NOW, BERLIN, true));
    assertEquals("12,000 conversation-days imported", MemoryImportText.detail(done, NOW, BERLIN, true));
    assertFalse(MemoryImportText.hasBar(done));
    assertEquals("Done", MemoryImportText.summary(done, NOW, BERLIN, true));
    assertNull(MemoryImportText.costLeft(done));

    MemoryImport waiting = demo("waiting");
    assertEquals("Counting what to import…", MemoryImportText.headline(waiting, NOW, BERLIN, true));
    assertEquals("From Telegram, WhatsApp and Gmail", MemoryImportText.detail(waiting, NOW, BERLIN, true));
    assertFalse(MemoryImportText.hasBar(waiting));
  }

  @Test
  public void percentNeverRoundsToTheEnds () {
    MemoryImport m = new MemoryImport();
    m.total = 1000;
    m.done = 1;
    assertEquals("<1%", MemoryImportText.percent(m));
    m.done = 999;
    assertEquals("99%", MemoryImportText.percent(m));
    m.done = 1000;
    assertEquals("100%", MemoryImportText.percent(m));
  }

  @Test
  public void everyDemoStateParses () throws Exception {
    for (String s : DemoMemoryImport.STATES) {
      MemoryImport m = demo(s);
      assertEquals(s, !"off".equals(s), m.isShown());
      assertTrue(s, MemoryImportText.headline(m, NOW, BERLIN, true).length() > 0);
    }
  }

  @Test
  public void aConnectorsSourceIsNamedByTheServer () throws Exception {
    MemoryImport m = MemoryImport.parse("{\"state\":\"waiting\",\"sources\":[{\"id\":\"telegram\",\"label\":\"Telegram chats\",\"total\":0,\"done\":0},"
      + "{\"id\":\"cx-oura\",\"label\":\"Oura\",\"total\":0,\"done\":0},{\"id\":\"cx-withings\",\"total\":0,\"done\":0}],"
      + "\"episodes\":{\"total\":0,\"done\":0,\"left\":0}}");
    assertEquals("a built-in source keeps the app's own name", "Telegram", MemoryImportText.sourceLabel(m.sources.get(0)));
    assertEquals("Oura", MemoryImportText.sourceLabel(m.sources.get(1)));
    assertEquals("no label: its connector's id", "Withings", MemoryImportText.sourceLabel(m.sources.get(2)));
    assertEquals("From Telegram, Oura and Withings", MemoryImportText.detail(m, NOW, BERLIN, true));
  }

  // ---------------------------------------------------------------- live, stalled (jagajaga/suslik #11)

  private static final String BASE = "\"ai\":\"api-key\",\"sources\":[{\"id\":\"telegram\",\"total\":12000,\"done\":3400}],"
    + "\"episodes\":{\"total\":12000,\"done\":3400,\"left\":8600},\"estimate\":{\"seconds\":5184000,\"usd\":null}";

  @Test
  public void parsesTheLivePart () throws Exception {
    MemoryImport m = MemoryImport.parse("{\"state\":\"importing\"," + BASE + ",\"stalled_since\":123,\"last_episode_at\":" + (NOW - 40)
      + ",\"next_run\":" + at(11, 25, 15, 0) + ",\"live\":{\"sending\":[{\"source\":\"telegram\",\"passes\":3,\"episodes\":41,\"day\":\"2026-11-26\"},"
      + "{\"source\":\"../x\"},{\"source\":\"gmail\",\"passes\":-2,\"episodes\":\"x\",\"day\":\"Somebody\",\"chat\":\"y\"}],"
      + "\"last_episode_at\":" + (NOW - 12) + ",\"per_hour\":{\"last_hour\":52,\"last_day\":12.5},\"updated\":" + NOW + "}}");
    assertEquals("stalled_since only counts when stalled", 0, m.stalledSince);
    assertEquals(at(11, 25, 15, 0), m.nextRun);
    assertEquals(2, m.live.sending.size());
    assertEquals("2026-11-26", m.live.sending.get(0).day);
    assertEquals(41, m.live.sending.get(0).episodes);
    assertNull("not a day: dropped", m.live.sending.get(1).day);
    assertEquals(0, m.live.sending.get(1).passes);
    assertEquals(52, m.live.lastHour);
    assertEquals(12.5, m.live.lastDay, 0);
    assertEquals("the newer of the two", NOW - 12, m.lastAddedAt());
    assertTrue(m.isMoving(NOW));
    assertEquals("Telegram, Gmail", MemoryImportText.now(m, NOW));
    assertEquals("12 s ago", MemoryImportText.lastAdded(m, NOW));
    assertEquals("52 in the last hour · 13 an hour on average", MemoryImportText.rate(m));
    assertEquals("15:00", MemoryImportText.nextRun(m, NOW, BERLIN, true));
    assertTrue(MemoryImportText.hasLive(m));
  }

  @Test
  public void aFeederGoingOnRoundAfterRoundSaysContinuous () throws Exception {
    MemoryImport m = MemoryImport.parse("{\"state\":\"importing\"," + BASE + ",\"next_run\":null,\"continuous\":true}");
    assertTrue(m.continuous);
    assertEquals("continuous", MemoryImportText.nextRun(m, NOW, BERLIN, true));
    MemoryImport done = MemoryImport.parse("{\"state\":\"done\"," + BASE + ",\"continuous\":true}");
    assertFalse(done.continuous);
    assertEquals("Not scheduled", MemoryImportText.nextRun(MemoryImport.parse("{\"state\":\"importing\"," + BASE + "}"), NOW, BERLIN, true));
  }

  @Test
  public void anOlderServerKeepsItsTimeLeftAndShowsNoLiveRows () throws Exception {
    MemoryImport m = MemoryImport.parse("{\"state\":\"importing\"," + BASE + "}");
    assertNull(m.live);
    assertFalse(m.knowsLive());
    assertTrue(m.isMoving(NOW));
    assertFalse(MemoryImportText.hasLive(m));
    assertEquals("Importing · about 2 months left", MemoryImportText.headline(m, NOW, BERLIN, true));
    // nothing known is said so, never a bare dash
    assertEquals("Not known yet", MemoryImportText.lastAdded(m, NOW));
    assertEquals("Not measured yet", MemoryImportText.rate(m));
    assertEquals("Not scheduled", MemoryImportText.nextRun(m, NOW, BERLIN, true));
    assertEquals("Nothing right now: between runs", MemoryImportText.now(m, NOW));
  }

  @Test
  public void importingWithNothingGoingInShowsTheNextRunNotATimeLeft () throws Exception {
    MemoryImport m = demo("between-runs");
    assertEquals(MemoryImport.State.IMPORTING, m.state);
    assertFalse(m.isMoving(NOW));
    assertEquals("Waiting for the next run at 15:00", MemoryImportText.headline(m, NOW, BERLIN, true));
    String detail = MemoryImportText.detail(m, NOW, BERLIN, true);
    assertFalse(detail, detail.contains("left"));
    assertEquals("39%", MemoryImportText.summary(m, NOW, BERLIN, true));
    assertEquals("2 h ago", MemoryImportText.lastAdded(m, NOW));
    assertEquals("Nothing until the next run", MemoryImportText.now(m, NOW));
    // something went in within the hour: moving again, the time left comes back
    m.lastEpisodeAt = NOW - 300;
    assertEquals("Importing · about 2 months left", MemoryImportText.headline(m, NOW, BERLIN, true));
  }

  @Test
  public void stalledSaysSinceWhenAndWhyNeverATimeLeft () throws Exception {
    MemoryImport m = demo("stalled");
    assertEquals(MemoryImport.State.STALLED, m.state);
    assertNull(m.estimateSeconds);
    assertFalse(m.isMoving(NOW));
    assertEquals("Stalled since 19 Nov", MemoryImportText.headline(m, NOW, BERLIN, true));
    assertEquals("Stalled since 19 Nov", MemoryImportText.summary(m, NOW, BERLIN, true));
    assertEquals("42,127 of 106,240 conversation-days · about $172\u00a0more\nNothing has gone into memory for 6 days; next try at 15:00",
      MemoryImportText.detail(m, NOW, BERLIN, true));
    assertTrue(MemoryImportText.hasBar(m));
    assertEquals("6 days ago", MemoryImportText.lastAdded(m, NOW));
    // an older file's estimate is never shown as a countdown
    MemoryImport old = MemoryImport.parse("{\"state\":\"stalled\"," + BASE + "}");
    assertNull(old.estimateSeconds);
    assertEquals("Stalled", MemoryImportText.headline(old, NOW, BERLIN, true));
    assertFalse(MemoryImportText.detail(old, NOW, BERLIN, true).contains("left"));
  }

  @Test
  public void theDemosLiveImportMovesWhileHeWatches () throws Exception {
    MemoryImport a = demo("importing");
    MemoryImport b = MemoryImport.parse(DemoMemoryImport.json("importing", NOW + 20, BERLIN));
    assertEquals("Telegram · 14 Mar 2024", MemoryImportText.now(a, NOW));
    assertTrue(a.isMoving(NOW));
    assertTrue(b.live.sending.get(0).episodes != a.live.sending.get(0).episodes || b.lastAddedAt() != a.lastAddedAt());
    assertEquals("Paused until Fri 21:00 · Memory imports reached their weekly limit",
      MemoryImportText.headline(demo("subscription-paused"), NOW, BERLIN, true));
  }
}
