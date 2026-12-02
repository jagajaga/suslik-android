package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * A module's care on its Connections row (module doctor): absent is nothing new, a full one is read as sent, and
 * garbage is skipped entry by entry without taking the row down.
 */
public class ConnectCareTest {
  private static JSONObject row (Object care) throws Exception {
    JSONObject j = new JSONObject().put("id", "homelab").put("title", "Home lab").put("source", "owner").put("state", "failed");
    if (care != null) j.put("care", care);
    return j;
  }

  @Test public void noCareIsNothingNew () throws Exception {
    assertNull(Connect.connector(row(null)).care);
    assertNull("null", Connect.connector(row(JSONObject.NULL)).care);
    assertNull("empty", Connect.connector(row(new JSONObject())).care);
    assertNull("empty lists", Connect.connector(row(new JSONObject().put("usage", new JSONArray()).put("history", new JSONArray()))).care);
  }

  @Test public void aLeakingModuleIsReadInFull () throws Exception {
    JSONObject care = new JSONObject()
      .put("usage", new JSONArray().put(new JSONObject().put("container", "homelab-mcp").put("pids", 498).put("pidsLimit", 512).put("pidsAtStart", 12)
        .put("memMb", 900).put("memLimitMb", 1024).put("memMbAtStart", 180).put("cpuPct", 37.2).put("startedAt", 1000).put("at", 2000)))
      .put("history", new JSONArray()
        .put(new JSONObject().put("at", 1900).put("container", "homelab-mcp").put("event", "Restarted automatically: it stopped answering").put("why", "").put("by", ""))
        .put(new JSONObject().put("at", 1500).put("event", "settings changed").put("why", "Memory limit: 512 MB → 1024 MB").put("by", "assistant, approved by you")))
      .put("pending", new JSONArray().put(new JSONObject().put("id", "r1").put("sentence", "rebuild homelab-mcp from its source").put("tier", "high").put("expires", 3000)));
    Connect.Care c = Connect.connector(row(care)).care;
    assertNotNull(c);
    Connect.Usage u = c.usage.get(0);
    assertEquals("homelab-mcp", u.container);
    assertEquals(498, u.pids);
    assertEquals(512, u.pidsLimit);
    assertTrue("498 of 512 is over 80%", u.pidsHigh());
    assertTrue("900 of 1024 MB is over 80%", u.memHigh());
    assertEquals("498 of 512 · was 12 at start", Connect.pidsLine(u));
    assertEquals("900 of 1024 MB · was 180 MB at start", Connect.memLine(u));
    assertEquals("37%", Connect.cpuLine(u));
    assertEquals(2, c.history.size());
    assertEquals("as sent, nothing added", "Restarted automatically: it stopped answering", Connect.eventLine(c.history.get(0)));
    assertEquals("the liveness job: no one", "", c.history.get(0).by);
    assertEquals("its case kept, its why under it", "settings changed\nMemory limit: 512 MB → 1024 MB", Connect.eventLine(c.history.get(1)));
    assertEquals(1, c.pending.size());
    assertEquals("r1", c.pending.get(0).id);
    assertTrue(c.pending.get(0).isHigh());
    assertEquals(3000, c.pending.get(0).expires);
  }

  @Test public void growthAloneIsALeakAndCalmIsNot () throws Exception {
    JSONObject grown = new JSONObject().put("pids", 40).put("pidsLimit", 512).put("pidsAtStart", 12);
    JSONObject calm = new JSONObject().put("pids", 14).put("pidsLimit", 512).put("pidsAtStart", 12).put("memMb", 186).put("memLimitMb", 1024).put("cpuPct", 1.5);
    Connect.Care c = Connect.connector(row(new JSONObject().put("usage", new JSONArray().put(grown).put(calm)))).care;
    assertTrue("more than 3x at start", c.usage.get(0).pidsHigh());
    assertFalse(c.usage.get(1).pidsHigh());
    assertFalse(c.usage.get(1).memHigh());
    assertEquals("1.5%", Connect.cpuLine(c.usage.get(1)));
    assertEquals("40 of 512 · was 12 at start", Connect.pidsLine(c.usage.get(0)));
    assertEquals("no memory figure: no line", "", Connect.memLine(c.usage.get(0)));
  }

  @Test public void garbageIsSkippedNotFatal () throws Exception {
    assertNull("a string", Connect.connector(row("leaking")).care);
    assertNull("an array", Connect.connector(row(new JSONArray().put(1))).care);
    JSONObject care = new JSONObject()
      .put("usage", new JSONArray().put("x").put(JSONObject.NULL).put(new JSONObject().put("pids", "lots").put("memMb", -5))
        .put(new JSONObject().put("pids", "77").put("pidsLimit", "nope").put("cpuPct", "3")))
      .put("history", "nope")
      .put("pending", new JSONArray().put(new JSONObject().put("sentence", "no id")).put(new JSONObject().put("id", "x"))
        .put(new JSONObject().put("id", "ok").put("sentence", "restart it").put("tier", "weird").put("expires", "soon")));
    Connect.Connector row = Connect.connector(row(care));
    assertNotNull("the row still reads", row);
    Connect.Care c = row.care;
    assertEquals("only the entry with a figure", 1, c.usage.size());
    assertEquals(77, c.usage.get(0).pids);
    assertEquals(-1, c.usage.get(0).pidsLimit);
    assertEquals("77", Connect.pidsLine(c.usage.get(0)));
    assertFalse(c.usage.get(0).pidsHigh());
    assertTrue(c.history.isEmpty());
    assertEquals(1, c.pending.size());
    assertEquals("an unknown tier reads as low", "low", c.pending.get(0).tier);
    assertEquals(0, c.pending.get(0).expires);
  }

  @Test public void historyStopsAtTwenty () throws Exception {
    JSONArray h = new JSONArray();
    for (int i = 0; i < 30; i++) h.put(new JSONObject().put("at", 100 - i).put("event", "restarted"));
    assertEquals(Connect.Care.HISTORY_MAX, Connect.connector(row(new JSONObject().put("history", h))).care.history.size());
  }
}
