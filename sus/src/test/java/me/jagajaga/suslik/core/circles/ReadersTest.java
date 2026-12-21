/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** A part of the server that has not taken what this phone verified is said, by its signed mark and not by the server's word. */
// feature: circles.edit
public class ReadersTest {
  private static final long MIN = 60_000;
  private CircleLog log;
  private long now;

  @Before public void world () throws Exception {
    DemoCircles.setState("ready");
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    now = System.currentTimeMillis();
  }

  @After public void back () {
    DemoCircles.setState("ready");
  }

  private static JSONObject state () throws Exception {
    return AsksFlowTest.get(Circles.STATE);
  }

  private static JSONObject reader (JSONObject state, String name) {
    JSONArray a = state.optJSONArray("readers");
    for (int i = 0; i < a.length(); i++) if (name.equals(a.optJSONObject(i).optString("reader"))) return a.optJSONObject(i);
    throw new AssertionError(name);
  }

  private List<String> found (JSONObject state, long at) {
    List<String> out = new ArrayList<>();
    for (Readers.Problem p : Readers.problems(log, state, at)) out.add(p.reader + " " + p.kind);
    return out;
  }

  private static List<String> only (String s) {
    return java.util.Collections.singletonList(s);
  }

  @Test public void allWellSaysNothingHoweverOldTheMarks () throws Exception {
    assertEquals(new ArrayList<String>(), found(state(), now));
    assertEquals("a mark's age says nothing", new ArrayList<String>(), found(state(), now + 30L * 86400000));
  }

  @Test public void aChangeThatDidNotArriveIsSaidOnceItIsLate () throws Exception {
    JSONObject before = state();
    TestLog.append(log, Circles.stopAll(log));
    long at = System.currentTimeMillis();
    assertEquals("within the time it takes", new ArrayList<String>(), found(before, at + MIN - 5000));
    assertEquals("the asker page has 60 seconds", only("desk-gate LATE"), found(before, at + 2 * MIN));
    assertEquals("the calendar signer 5 minutes; a check that only looks at his own texts is never late",
      java.util.Arrays.asList("desk-gate LATE", "day-signer LATE"), found(before, at + 6 * MIN));
    assertEquals("their new marks clear it", new ArrayList<String>(), found(state(), at + 60 * MIN));
  }

  /** The asker page never sees the names: its mark does not name them, and a new name is nothing it misses. */
  @Test public void onlyTheChainsAMarkNamesAreCompared () throws Exception {
    JSONObject before = state();
    TestLog.name(log, "person", "pe_new4abcd", "Wren Halloway");
    assertEquals(only("day-signer LATE"), found(before, System.currentTimeMillis() + 6 * MIN));
  }

  @Test public void aMissingMarkOrReaderNeverLooksHealthy () throws Exception {
    JSONObject s = state();
    reader(s, "desk-gate").put("mark", JSONObject.NULL);
    assertEquals("the asker page signs one at its first look", only("desk-gate LATE"), found(s, now + 2 * MIN));
    s = state();
    reader(s, "day-signer").put("mark", JSONObject.NULL);
    assertEquals("one that has not finished a run yet", new ArrayList<String>(), found(s, now + 60 * MIN));
    s = state();
    s.put("readers", new JSONArray().put(reader(s, "desk-gate")).put(reader(s, "day-signer")).put(reader(s, "desk-export")));
    assertEquals("draft-check is gone: a server without it lists none", new ArrayList<String>(), found(s, now));
    s.put("readers", new JSONArray());
    assertEquals(3, found(s, now).size());
    s.remove("readers");
    assertEquals("a server from before this list", new ArrayList<String>(), found(s, now));
  }

  @Test public void theServersOwnWordStopsItAndSaysWhy () throws Exception {
    for (String word : new String[] {"waiting", "refused", "not_started", "unreachable", "something_new"}) {
      JSONObject s = state();
      reader(s, "day-signer").put("state", word).put("why", "Signs nothing until you look at it.");
      Readers.Problem p = Readers.problems(log, s, now).get(0);
      assertEquals(word, Readers.Kind.STOPPED, p.kind);
      assertEquals("Signs nothing until you look at it.", Readers.line(p, CircleWords.of("en")));
      assertNull("his answers still leave", Readers.holding(Readers.problems(log, s, now)));
    }
  }

  @Test public void aMarkOfOtherRecordsOrWithoutItsSignatureIsAnAlarm () throws Exception {
    JSONObject s = state();
    JSONObject mark = reader(s, "desk-gate").getJSONObject("mark");
    mark.getJSONObject("obj").put("at", 1);
    assertEquals("changed after it was signed", only("desk-gate ROLLED_BACK"), found(s, now));
    s = state();
    reader(s, "desk-gate").put("mark", reader(s, "desk-export").getJSONObject("mark"));
    assertEquals("another part's mark", only("desk-gate ROLLED_BACK"), found(s, now));
    s = state();
    java.util.Map<String, Object> seqs = DemoCircles.m("release", log.state().seq("release")), heads = DemoCircles.m("release", log.state().heads.get("askers"));
    reader(s, "desk-gate").put("mark", Dcbor.toJson(DemoCircles.signedObj("desk-gate", "mark", DemoCircles.m("v", 1L, "k", "mark", "reader", "desk-gate", "seqs", seqs, "heads", heads, "at", now))));
    List<Readers.Problem> p = Readers.problems(log, s, now);
    assertEquals(Readers.Kind.ROLLED_BACK, p.get(0).kind);
    assertTrue(Readers.line(p.get(0), CircleWords.of("en")).contains(CircleWords.of("en").component("desk-gate")));
  }

  @Test public void theDemosStateShowsBoth () throws Exception {
    DemoCircles.setState("behind");
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    JSONObject s = state();
    assertEquals(java.util.Arrays.asList("desk-gate LATE", "day-signer STOPPED"), found(s, System.currentTimeMillis() + 10));
    assertEquals("desk-gate", Readers.holding(Readers.problems(log, s, System.currentTimeMillis() + 10)).reader);
    for (Readers.Problem p : Readers.problems(log, s, System.currentTimeMillis() + 10)) assertTrue(Readers.line(p, CircleWords.of("ru")).length() > 10);
  }
}
