package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The Memory page (side menu) and its badge: what needs attention (a paused import, a key missing for a source that is
 * on, a stale source), the sections the page shows for the three answers, which source gets which row, and the demo's
 * calm and attention states.
 */
// feature: memory.page
public class MemoryPageTest {
  private static final ZoneId ZONE = ZoneId.of("Europe/Berlin");
  private static final long NOW = 1_795_620_000L;

  @After public void calmDown () {
    DemoGraphs.setHealthFresh(false);
  }

  private static MemoryImport importIn (String state) throws Exception {
    return MemoryImport.parse(DemoMemoryImport.json(state, NOW, ZONE));
  }

  /** A connection: [module] on or off (null: none), [history] state (null: none), the keys it still needs. */
  private static String conn (String id, Boolean module, String history, String... needs) {
    StringBuilder n = new StringBuilder();
    for (String k : needs) n.append(n.length() > 0 ? "," : "").append('"').append(k).append('"');
    return "{\"id\":\"" + id + "\",\"title\":\"" + id + "\",\"blurb\":\"\",\"kind\":\"signin\",\"state\":\"" + (needs.length > 0 ? "needs_keys" : "ready")
      + "\",\"detail\":\"\",\"needs\":[" + n + "],\"module\":" + (module == null ? "null" : "{\"name\":\"" + id + "\",\"on\":" + module + "}")
      + ",\"accounts\":[],\"login\":null,\"history\":" + (history == null ? "null" : "{\"state\":\"" + history + "\",\"message\":\"\",\"at\":0}") + "}";
  }

  private static Connect.Overview overview (String... conns) {
    return Connect.overview(new JSONObject("{\"connections\":[" + String.join(",", conns) + "]}"));
  }

  private static Graphs.Health health (boolean fresh) throws Exception {
    DemoGraphs.setHealthFresh(fresh);
    return Graphs.parseHealth(DemoGraphs.answer("GET", Graphs.HEALTH_PATH));
  }

  private static List<String> reasons (MemoryImport m, Connect.Overview o, Graphs.Health h) {
    List<String> out = new ArrayList<>();
    for (MemoryPage.Attention a : MemoryPage.attention(m, o, h, false)) out.add(a.toString());
    return out;
  }

  // ---------------------------------------------------------------- the badge

  @Test public void nothingKnownIsNoBadge () {
    assertFalse(MemoryPage.needsAttention(null, null, null));
    assertTrue(MemoryPage.attention(null, null, null, false).isEmpty());
  }

  @Test public void aPausedImportRaisesTheBadge () throws Exception {
    assertEquals(Collections.singletonList("paused"), reasons(importIn("paused"), null, null));
    // a monthly limit is a pause too
    assertEquals(Collections.singletonList("paused"), reasons(importIn("monthly"), null, null));
    for (String calm : new String[] {"importing", "subscription", "done", "waiting", "off"}) {
      assertFalse(calm, MemoryPage.needsAttention(importIn(calm), null, null));
    }
  }

  @Test public void aMissingKeyCountsOnlyForASourceThatIsOn () {
    // WhatsApp off, its key missing: nothing is asked of him until he turns it on (Connections says so in its row).
    assertFalse(MemoryPage.needsAttention(null, overview(conn("whatsapp", false, "off", "WHATSAPP_DECRYPTION_KEY")), null));
    // turned on by its history (the opt-in) or by its module: the missing key needs him
    assertEquals(Collections.singletonList("missing_key:whatsapp"),
      reasons(null, overview(conn("whatsapp", false, "connecting", "WHATSAPP_DECRYPTION_KEY")), null));
    assertEquals(Collections.singletonList("missing_key:google"),
      reasons(null, overview(conn("google", true, null, "GOOGLE_CLIENT_SECRET")), null));
    // on, nothing missing
    assertFalse(MemoryPage.needsAttention(null, overview(conn("telegram", true, "importing"), conn("google", true, null)), null));
  }

  @Test public void aStaleSourceRaisesTheBadgeOncePerSource () throws Exception {
    // The demo's stalled Telegram import: Telegram's catalog entry is stale, and so are its two graph sources (chats,
    // groups); he hears it once, by the catalog's name.
    MemoryPage.Attention a = MemoryPage.attention(null, null, health(false), false).get(0);
    assertEquals(Collections.singletonList("stale_source:telegram"), reasons(null, null, health(false)));
    assertEquals("Telegram", a.label);
    assertFalse(MemoryPage.needsAttention(null, null, health(true)));
  }

  @Test public void aStaleSourceOutsideTheCatalogCountsOnItsOwn () {
    Graphs.Health h = Graphs.parseHealth("{\"sources\":[{\"id\":\"location\",\"label\":\"Locations\",\"status\":\"stale\"},"
      + "{\"id\":\"notes\",\"label\":\"Notes\",\"status\":\"manual\"}],\"catalog\":[]}");
    assertEquals(Collections.singletonList("stale_source:location"), reasons(null, null, h));
    // "manual" and "outside" are not behind
    Graphs.Health calm = Graphs.parseHealth("{\"catalog\":[{\"id\":\"slack\",\"label\":\"Slack\",\"inGraph\":false,\"status\":\"outside\"}]}");
    assertFalse(MemoryPage.needsAttention(null, null, calm));
  }

  @Test public void allReasonsInThePagesOrderAndTheirWords () throws Exception {
    Connect.Overview o = overview(conn("whatsapp", true, "importing", "WHATSAPP_DECRYPTION_KEY"));
    List<MemoryPage.Attention> all = MemoryPage.attention(importIn("paused"), o, health(false), false);
    assertEquals(Arrays.asList("paused", "missing_key:whatsapp", "stale_source:telegram"), reasons(importIn("paused"), o, health(false)));
    assertEquals("Needs your attention: the import is paused · WhatsApp needs a key · Telegram is behind", MemoryPage.attentionText(all, false));
    assertEquals("Требует внимания: импорт на паузе · WhatsApp: нужен ключ · Telegram отстаёт",
      MemoryPage.attentionText(MemoryPage.attention(importIn("paused"), o, health(false), true), true));
  }

  // ---------------------------------------------------------------- the page

  @Test public void sectionsFollowTheAnswers () throws Exception {
    MemoryImport m = importIn("importing");
    Connect.Overview o = overview(conn("telegram", true, "importing"), conn("whatsapp", false, "off"), conn("google", true, null));
    assertEquals(Arrays.asList(MemoryPage.Section.IMPORT, MemoryPage.Section.SOURCES, MemoryPage.Section.CONNECTIONS, MemoryPage.Section.SPENDING,
      MemoryPage.Section.HEALTH), MemoryPage.sections(m, o, health(true), true));
    // attention first when there is any
    assertEquals(MemoryPage.Section.ATTENTION, MemoryPage.sections(importIn("paused"), o, health(true), true).get(0));
    // an older server (no import, no health, no Connections): nothing but the way to Connections when it has them
    assertEquals(Collections.emptyList(), MemoryPage.sections(null, null, null, false));
    assertEquals(Collections.singletonList(MemoryPage.Section.CONNECTIONS), MemoryPage.sections(null, null, null, true));
    // the import off: no status, no spending, but the opt-ins still show (he may turn a source on)
    assertEquals(Arrays.asList(MemoryPage.Section.SOURCES, MemoryPage.Section.CONNECTIONS), MemoryPage.sections(importIn("off"), o, null, true));
  }

  @Test public void historySourcesAreOptInRowsAndTheRestProgressRows () throws Exception {
    MemoryImport m = importIn("importing"); // telegram, whatsapp, gmail
    Connect.Overview o = overview(conn("google", true, null), conn("whatsapp", false, "off"), conn("telegram", true, "importing"));
    assertEquals(Arrays.asList("telegram", "whatsapp"), MemoryPage.historyRows(o));
    List<String> progress = new ArrayList<>();
    for (MemoryImport.Source s : MemoryPage.progressRows(m, o)) progress.add(s.id);
    assertEquals(Collections.singletonList("gmail"), progress);
    // Telegram is on: its row carries its progress in the import; WhatsApp is off: its opt-in, no progress
    assertEquals(2100, MemoryPage.progressOf(m, o.get("telegram")).done);
    assertNull(MemoryPage.progressOf(m, o.get("whatsapp")));
    // without Connections every source is a progress row
    assertEquals(3, MemoryPage.progressRows(m, null).size());
    assertTrue(MemoryPage.historyRows(null).isEmpty());
  }

  @Test public void spendingOnlyWhenTheImportSaysWhatItCosts () throws Exception {
    assertTrue(MemoryPage.hasSpending(importIn("importing")));
    assertTrue(MemoryPage.hasSpending(importIn("subscription")));
    assertFalse(MemoryPage.hasSpending(importIn("off")));
    assertFalse(MemoryPage.hasSpending(null));
  }

  // ---------------------------------------------------------------- the demo

  private static Connect.Overview demoConnect () {
    DemoConnect.INSTANCE.reset();
    SecretsClient.Reply r = DemoConnect.INSTANCE.send("GET", Connect.BASE, null);
    return Connect.overview(new JSONObject(new String(r.bytes, StandardCharsets.UTF_8)));
  }

  @Test public void theDemoHasACalmPageAndOneWithABadge () throws Exception {
    try {
      Connect.Overview o = demoConnect();
      // calm (suslik://settings/demo-memory-calm): importing, every source fresh, WhatsApp's missing key is for a source still off
      assertFalse(MemoryPage.needsAttention(importIn("importing"), o, health(true)));
      // attention (demo-memory-attention): paused by its cap, Telegram behind
      assertEquals(Arrays.asList("paused", "stale_source:telegram"), reasons(importIn("paused"), o, health(false)));
      assertEquals(Arrays.asList(MemoryPage.Section.ATTENTION, MemoryPage.Section.IMPORT, MemoryPage.Section.SOURCES, MemoryPage.Section.CONNECTIONS,
        MemoryPage.Section.SPENDING, MemoryPage.Section.HEALTH), MemoryPage.sections(importIn("paused"), o, health(false), true));
    } finally {
      DemoConnect.INSTANCE.reset();
    }
  }
}
