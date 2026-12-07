package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Scanner;

/**
 * One state per source (`state` on GET /api/v1/memory/sources): parsed from the server's fixture, built from the old
 * fields on an older server, and the same words on every screen that shows it.
 */
public class SourceStateTest {
  private static final When.Style BERLIN = new When.Style(ZoneId.of("Europe/Berlin"), Locale.ENGLISH, true, "d MMM", "d MMM y");
  /** 2026-12-05 18:26 UTC. */
  private static final long NOW = 1796495160L;

  @After public void reset () {
    When.use(null);
  }

  static MemorySources.All fixture () throws Exception {
    try (InputStream in = SourceStateTest.class.getResourceAsStream("/memory-sources/state.json"); Scanner s = new Scanner(in, "UTF-8")) {
      return MemorySources.parseAll(s.useDelimiter("\\A").next());
    }
  }

  @Test public void theServersStateIsReadAsItIs () throws Exception {
    MemorySources.All all = fixture();
    MemorySources.State g = all.get("garmin").state;
    assertTrue(g.given);
    assertEquals(Boolean.TRUE, g.on);
    assertEquals("waiting", g.feed);
    assertEquals(0, g.count);
    assertEquals("day", g.unit);
    assertEquals(1800, g.every);
    assertEquals("feed-now", g.fix.action);
    // the old "manual" word never reaches a screen: on, nothing in memory yet
    assertEquals("Not in memory yet", MemorySources.feedWord(g.feed));
    assertEquals("Not in memory yet", MemorySources.headerLines(all.get("garmin"), "2026-12-05"));

    MemorySources.State t = all.get("telegram").state;
    assertEquals("behind", t.feed);
    assertTrue(t.needsAttention());
    assertEquals("Behind · 24,680 conversations in memory", MemorySources.stateLine(t));
    assertFalse(t.lastRunOk);
    assertEquals("It ran too long and was stopped.", t.lastRunReason);
    assertEquals(2, t.daily.length);

    MemorySources.State c = all.get("calendar").state;
    assertNull(c.on);
    assertEquals("Looked up when you ask", MemorySources.stateLine(c));
  }

  @Test public void anOlderServerGetsTheSameShapeFromTheOldFields () throws Exception {
    MemorySources.State w = fixture().get("whatsapp").state;
    assertFalse(w.given);
    assertEquals(Boolean.FALSE, w.on);
    assertEquals("off", w.feed);
    assertEquals(3456, w.count);
    assertEquals("conversation", w.unit);
    assertFalse("off is never behind", w.needsAttention());
  }

  @Test public void theScheduleIsShownInLocalTime () throws Exception {
    When.use(() -> BERLIN);
    MemorySources.Source t = fixture().get("telegram");
    // the server's next runs at 12:00 and 16:00 UTC: Berlin's 13:00 and 17:00, never its "daily at 13:00" text
    assertEquals("daily at 13:00 and 17:00", MemorySources.schedule(t));
    assertEquals("every 30 minutes", MemorySources.schedule(fixture().get("garmin")));
    // no schedule from the server: its text, without the server's clock
    assertEquals("daily", MemorySources.schedule(fixture().get("whatsapp")));
  }

  /**
   * The server an hour ahead of UTC, the phone in Los Angeles: its schedule and its last run are both shown in the phone's zone, so
   * a run at its scheduled time reads the same clock in both rows (never "daily at 13:00" beside "Last run 4:00 AM").
   */
  @Test public void scheduleAndLastRunLineUpWhateverTheServersZone () throws Exception {
    When.Style la = new When.Style(ZoneId.of("America/Los_Angeles"), Locale.ENGLISH, true, "d MMM", "d MMM y");
    When.use(() -> la);
    MemorySources.Source t = fixture().get("telegram");
    // its first daily run is 12:00 UTC (13:00 on the server's clock): 4:00 in Los Angeles
    assertEquals("daily at 4:00 and 8:00", MemorySources.schedule(t));
    // its last run was at 12:00 UTC on 5 Dec, the scheduled time: the same clock
    MemorySources.Run last = MemorySources.memoryLastRun(t);
    String shown = MemorySources.lastRun(last, NOW, la.zone, true);
    assertTrue(shown, shown.contains("4:00"));
    assertTrue("and its reason, plainly: " + shown, shown.endsWith("It ran too long and was stopped."));
    // the backup's schedule from its own epochs (backup.plan, 11:00 UTC): 3:00 in Los Angeles, not the server's "12:00"
    assertEquals("daily at 3:00", MemorySources.backupSwitchLine(t.backup, true));
    // a server without state: its clock text is dropped, never shown in another zone's numbers
    assertEquals("daily", MemorySources.schedule(fixture().get("whatsapp")));
  }

  /** A switch turned on here and not sent yet: the header follows it (the source page said "Off" beside a switch that was on). */
  @Test public void theHeaderFollowsAQueuedSwitch () throws Exception {
    MemorySourcesQueue q = MemorySourcesQueue.parse(null);
    q.add(MemorySources.setMemory("whatsapp", true), NOW * 1000);
    MemorySources.Source w = q.apply(fixture().get("whatsapp"));
    assertEquals(Boolean.TRUE, w.memory.on);
    assertEquals(Boolean.TRUE, w.state.on);
    assertFalse(MemorySources.headerLines(w, "2026-12-05"), MemorySources.headerLines(w, "2026-12-05").startsWith("Off"));
  }

  /** Every unit the server can send has its own words, singular and plural; none falls back to "items". */
  @Test public void everyUnitHasItsWords () {
    for (String u : MemorySources.UNITS) {
      String one = MemorySources.units(1, u), three = MemorySources.units(3, u);
      assertTrue(u + ": " + one, one.startsWith("1 ") && !one.endsWith("s"));
      assertTrue(u + ": " + three, three.startsWith("3 ") && three.endsWith("s"));
      if (!"item".equals(u)) assertFalse(u + " falls back: " + three, three.endsWith("items"));
    }
    assertEquals("1 trip", MemorySources.units(1, "trip"));
    assertEquals("3 trips", MemorySources.units(3, "trip"));
    assertEquals("2 changed days", MemorySources.units(2, "changed day"));
  }

  @Test public void everyScreenSaysTheSame () throws Exception {
    MemorySources.All all = fixture();
    for (MemorySources.Source s : all.sources) {
      String word = MemorySources.feedWord(s.state.feed);
      // the source page's header, the Memory page's row and Data health's row all start with the state's word
      assertTrue(s.id, MemorySources.headerLines(s, "2026-12-05").startsWith(word));
      String row = MemoryPage.connectorValue(s.state, null);
      assertTrue(s.id + ": " + row, row.startsWith(word) || row.startsWith("Off") || row.startsWith("Paused"));
    }
    // a feed this app does not know is never shown raw
    assertEquals("Not known yet", MemorySources.feedWord("sideways"));
  }

  @Test public void theBadgeCountsBehindAndFailedOnly () throws Exception {
    MemorySources.All all = fixture();
    java.util.List<MemoryPage.Attention> a = MemoryPage.attention(null, null, null, all);
    assertEquals(1, a.size());
    assertEquals("telegram", a.get(0).id);
  }

  /**
   * The demo is coherent, as real data must be: every source the memory import says is going in now is on in its
   * state, and every demo source's state agrees with its own switch.
   */
  @Test public void theDemoPassesTheSameChecks () throws Exception {
    DemoMemorySources.reset();
    MemorySources.All all = MemorySources.parseAll((String) DemoMemorySources.answer("GET", MemorySources.PATH, null));
    for (MemorySources.Source s : all.sources) {
      assertTrue(s.id + " has a state from the demo server", s.state.given);
      if (s.memory != null && s.memory.on != null) assertEquals(s.id, s.memory.on, s.state.on);
      if (Boolean.FALSE.equals(s.state.on)) assertEquals(s.id, "off", s.state.feed);
      if (s.state.count == 0 && s.state.on != null && s.state.on) assertFalse(s.id, "current".equals(s.state.feed));
    }
    MemoryImport m = MemoryImport.parse(DemoMemoryImport.json("importing", NOW, ZoneId.of("UTC")));
    assertNotNull(m.live);
    for (MemoryImport.Sending e : m.live.sending) {
      MemorySources.Source s = all.get(e.source);
      assertNotNull("going in now, but no such source: " + e.source, s);
      assertEquals("going in now, but its state is not on: " + e.source, Boolean.TRUE, s.state.on);
    }
  }
}
