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
    assertEquals("Nothing to import", MemoryImportText.sourceValue(m.sources.get(0), false));
    assertEquals("Нечего импортировать", MemoryImportText.sourceValue(m.sources.get(0), true));
    assertEquals("12,000 of 12,345", MemoryImportText.sourceValue(m.sources.get(1), false));
    assertEquals("Done · 5,000", MemoryImportText.sourceValue(m.sources.get(2), false));
  }

  @Test
  public void progressLineAsSpecified () throws Exception {
    MemoryImport m = demo("importing");
    assertEquals("Importing your history", MemoryImportText.headline(m, NOW, BERLIN, true, false));
    assertEquals("3,400 of 12,000 conversation-days · about 2 months left · about $172 more", MemoryImportText.detail(m, false));
    assertEquals("3" + NB + "400 из 12" + NB + "000 дней переписки · осталось примерно 2 месяца · ещё примерно $172", MemoryImportText.detail(m, true));
    assertTrue(MemoryImportText.hasBar(m));
    assertEquals("28% · about 2 months left", MemoryImportText.summary(m, NOW, BERLIN, true, false));
  }

  @Test
  public void pluralsOfConversationDays () {
    assertEquals("0 of 1 conversation-day", MemoryImportText.progress(0, 1, false, false));
    assertEquals("1 of 2 conversation-days", MemoryImportText.progress(1, 2, false, false));
    assertEquals("0 из 1 дня переписки", MemoryImportText.progress(0, 1, false, true));
    assertEquals("5 из 21 дня переписки", MemoryImportText.progress(5, 21, false, true));
    assertEquals("5 из 11 дней переписки", MemoryImportText.progress(5, 11, false, true));
    assertEquals("1 conversation-day imported", MemoryImportText.imported(1, false, false));
    assertEquals("Импортировано: 1 день переписки", MemoryImportText.imported(1, false, true));
    assertEquals("Импортировано: 3 дня переписки", MemoryImportText.imported(3, false, true));
    assertEquals("Импортировано: 12" + NB + "000 дней переписки", MemoryImportText.imported(12000, false, true));
    assertEquals("1,234,567 of 9,876,543 conversation-days", MemoryImportText.progress(1234567, 9876543, false, false));
  }

  @Test
  public void durations () {
    assertEquals("less than an hour", MemoryImportText.duration(1800, false));
    assertEquals("about 1 hour", MemoryImportText.duration(3600, false));
    assertEquals("about 5 hours", MemoryImportText.duration(5 * 3600, false));
    assertEquals("about 2 days", MemoryImportText.duration(2 * 86400, false));
    assertEquals("about 3 weeks", MemoryImportText.duration(21 * 86400, false));
    assertEquals("about 2 months", MemoryImportText.duration(5184000, false));
    assertEquals("about 3 years", MemoryImportText.duration(3 * 365 * 86400L, false));
    assertEquals("примерно 5 месяцев", MemoryImportText.duration(152 * 86400L, true));
    assertEquals("примерно 2 дня", MemoryImportText.duration(86400 * 3 / 2, true));
    assertEquals("примерно 21 час", MemoryImportText.duration(21 * 3600, true));
  }

  @Test
  public void money () {
    assertEquals("$5", MemoryImportText.usd(5, false));
    assertEquals("$1.24", MemoryImportText.usd(1.24, false));
    assertEquals("$1,24", MemoryImportText.usd(1.24, true));
    assertEquals("$1,240.05", MemoryImportText.usd(1240.05, false));
    assertEquals("$172", MemoryImportText.aboutUsd(172.4, false));
    assertEquals("$4.50", MemoryImportText.aboutUsd(4.5, false));
    assertEquals("under $1", MemoryImportText.aboutUsd(0.3, false));
  }

  @Test
  public void capsAsSpecified () throws Exception {
    assertEquals("$5 a day", MemoryImportText.cap(demo("importing").cap, false));
    assertEquals("$40 a month", MemoryImportText.cap(demo("monthly").cap, false));
    assertEquals("20% of your weekly limit", MemoryImportText.cap(demo("subscription").cap, false));
    assertEquals("$1.24 of $5", MemoryImportText.spent(demo("importing").spent, demo("importing").cap, false));
    assertEquals("Used today", MemoryImportText.spentTitle(demo("importing").spent, false));
    assertEquals("1% of 20%", MemoryImportText.spent(demo("subscription").spent, demo("subscription").cap, false));
  }

  @Test
  public void subscriptionSaysTimeLeftIsNotKnownYet () throws Exception {
    MemoryImport m = demo("subscription");
    assertEquals("120 of 12,000 conversation-days · time left is known after the first hour of importing", MemoryImportText.detail(m, false));
    assertNull(MemoryImportText.costLeft(m, false));
    // a subscription never shows a price, even if a server sent one
    m.estimateUsd = 50.0;
    assertNull(MemoryImportText.costLeft(m, false));
    assertEquals("1%", MemoryImportText.percent(m));
    assertEquals("1%", MemoryImportText.summary(m, NOW, BERLIN, true, false));
  }

  @Test
  public void pauseTimesInThePhonesZone () {
    assertEquals("19:00", MemoryImportText.when(at(11, 25, 19, 0), NOW, BERLIN, true, false));
    assertEquals("7:00 PM", MemoryImportText.when(at(11, 25, 19, 0), NOW, BERLIN, false, false));
    assertEquals("Mon 19:00", MemoryImportText.when(at(11, 30, 19, 0), NOW, BERLIN, true, false));
    assertEquals("пн 19:00", MemoryImportText.when(at(11, 30, 19, 0), NOW, BERLIN, true, true));
    // midnight is a day's start: the date alone, even within the week
    assertEquals("1 Dec", MemoryImportText.when(at(12, 1, 0, 0), NOW, BERLIN, true, false));
    assertEquals("Thu 0:30", MemoryImportText.when(at(11, 26, 0, 30), NOW, BERLIN, true, false));
    assertEquals("9 Dec, 19:00", MemoryImportText.when(at(12, 9, 19, 0), NOW, BERLIN, true, false));
    // the same instant reads differently in another zone
    assertEquals("13:00", MemoryImportText.when(at(11, 25, 19, 0), NOW, ZoneId.of("America/New_York"), true, false));
  }

  @Test
  public void pausesAsSpecified () throws Exception {
    MemoryImport cap = demo("paused");
    assertEquals("Paused by your cap until 17:00", MemoryImportText.headline(cap, NOW, BERLIN, true, false));
    assertEquals("Пауза по вашему лимиту до 17:00", MemoryImportText.headline(cap, NOW, BERLIN, true, true));
    assertEquals("Paused until 17:00", MemoryImportText.summary(cap, NOW, BERLIN, true, false));
    assertTrue(MemoryImportText.hasBar(cap));

    MemoryImport monthly = demo("monthly");
    assertEquals("Paused: your monthly AI limit is reached until 1 Dec", MemoryImportText.headline(monthly, NOW, BERLIN, true, false));

    MemoryImport sub = demo("subscription");
    sub.state = MemoryImport.State.PAUSED;
    sub.pausedReason = MemoryImport.PauseReason.SUBSCRIPTION;
    sub.pausedUntil = at(11, 30, 19, 0);
    assertEquals("Paused: the import used its 20% of this week until Mon 19:00", MemoryImportText.headline(sub, NOW, BERLIN, true, false));

    // a pause whose end has passed (the next refresh will say more) shows no stale time
    cap.pausedUntil = NOW - 60;
    assertEquals("Paused by your cap", MemoryImportText.headline(cap, NOW, BERLIN, true, false));
  }

  @Test
  public void monthlyLimitEndsOnTheFirst () {
    // a far date without a time reads as the day alone, as the spec's "until 1 Dec"
    long dec1 = ZonedDateTime.of(2026, 12, 1, 0, 0, 0, 0, BERLIN).toEpochSecond();
    long earlier = ZonedDateTime.of(2026, 11, 20, 12, 0, 0, 0, BERLIN).toEpochSecond();
    assertEquals("1 Dec", MemoryImportText.when(dec1, earlier, BERLIN, true, false));
    assertEquals("1 дек.", MemoryImportText.when(dec1, earlier, BERLIN, true, true));
    assertEquals("1 Jan 2027", MemoryImportText.when(ZonedDateTime.of(2027, 1, 1, 0, 0, 0, 0, BERLIN).toEpochSecond(), earlier, BERLIN, true, false));
  }

  @Test
  public void doneAndWaiting () throws Exception {
    MemoryImport done = demo("done");
    assertEquals("Your history is in memory", MemoryImportText.headline(done, NOW, BERLIN, true, false));
    assertEquals("12,000 conversation-days imported", MemoryImportText.detail(done, false));
    assertFalse(MemoryImportText.hasBar(done));
    assertEquals("Done", MemoryImportText.summary(done, NOW, BERLIN, true, false));
    assertNull(MemoryImportText.costLeft(done, false));

    MemoryImport waiting = demo("waiting");
    assertEquals("Counting what to import…", MemoryImportText.headline(waiting, NOW, BERLIN, true, false));
    assertEquals("From Telegram, WhatsApp and Gmail", MemoryImportText.detail(waiting, false));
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
      assertTrue(s, MemoryImportText.headline(m, NOW, BERLIN, true, false).length() > 0);
    }
  }

  @Test
  public void aConnectorsSourceIsNamedByTheServer () throws Exception {
    MemoryImport m = MemoryImport.parse("{\"state\":\"waiting\",\"sources\":[{\"id\":\"telegram\",\"label\":\"Telegram chats\",\"total\":0,\"done\":0},"
      + "{\"id\":\"cx-oura\",\"label\":\"Oura\",\"total\":0,\"done\":0},{\"id\":\"cx-withings\",\"total\":0,\"done\":0}],"
      + "\"episodes\":{\"total\":0,\"done\":0,\"left\":0}}");
    assertEquals("a built-in source keeps the app's own name", "Telegram", MemoryImportText.sourceLabel(m.sources.get(0), false));
    assertEquals("Oura", MemoryImportText.sourceLabel(m.sources.get(1), false));
    assertEquals("no label: its connector's id", "Withings", MemoryImportText.sourceLabel(m.sources.get(2), false));
    assertEquals("From Telegram, Oura and Withings", MemoryImportText.detail(m, false));
  }
}
