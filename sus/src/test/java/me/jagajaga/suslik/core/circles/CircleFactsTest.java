/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Circles of ticked facts (the owner's reset of 2026-12-23, policy.set3): a circle's Save signs the topics it ticks,
 * the facts of ticked topics he unticked and the private facts he ticked (each list a content row of sorted refs), the
 * names of the topics it ticks that were never signed, and its people, under one fingerprint; the sheet says each topic
 * and how many facts are left out or let in; the Questions card shows the facts Suslik's answer came from, or that no
 * ticked fact answers.
 */
public class CircleFactsTest {
  static final String HOME = "ct_fa2lk6xe", TRAVEL = "ct_tr6vp4jc", TASTES = "ct_ts3gu7ko", TENNIS = "ct_tennisq2xab";
  CircleLog log;

  void world (String state) throws Exception {
    DemoCircles.setState(state);
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
  }

  @Before public void ready () throws Exception {
    world("ready");
  }

  Signing signing () {
    return new Signing(log, CircleWords.of("en"), TestLog.words()::get);
  }

  ContourNames names () throws Exception {
    return new ContourNames(log, AsksFlowTest.get(Circles.TRUST_CIRCLES).getJSONArray("contours"), null, java.util.Collections.emptySet());
  }

  long ctr = 900;

  Object post (Save s) throws Exception {
    Proto.Prepared p = Circles.prepare(log, s.op(), Proto.keyId(DemoCircles.devicePub()), ctr++, s.leaves);
    Object r = AsksFlowTest.post(s.method, s.path, Circles.body(p.signed(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), p.message))), s.extra()));
    log.merge(AsksFlowTest.get(Circles.LOGS + "?since=" + log.since()));
    return r;
  }

  static List<String> ops (Save s) {
    List<String> out = new ArrayList<>();
    for (Map<String, Object> l : s.leaves) out.add((String) l.get("op"));
    return out;
  }

  /** The body: its topics sorted, each list the hash of a row of sorted refs beside it, nothing else. */
  @Test public void aSaveSignsTheTopicsAndTheListsOfFacts () throws Exception {
    FactTicks f = new FactTicks(List.of(TRAVEL, HOME), List.of("edge:b", "edge:a"), List.of("edge:p"), false);
    Save s = Save.circleFacts(log, "tc_one1abc", true, "Everyone", false, f, null, null);
    assertEquals(List.of("circle.name", FactTicks.OP), ops(s));
    Map<String, Object> body = Dcbor.map(s.leaves.get(1).get("body"), "body");
    assertEquals(java.util.Set.of("circle", "parts", "facts_off", "facts_on"), body.keySet());
    assertEquals(List.of(HOME, TRAVEL), body.get("parts"));
    assertEquals("[\"edge:a\",\"edge:b\"]", s.texts.get(body.get("facts_off")));
    assertEquals("[\"edge:p\"]", s.texts.get(body.get("facts_on")));
    assertEquals("a row's refs are sorted, each once", "[\"edge:a\",\"edge:b\"]", FactTicks.text(List.of("edge:b", "edge:a", "edge:b")));
    assertNull("a row of refs out of order is no list", FactTicks.refs("[\"edge:b\",\"edge:a\"]"));
    Map<String, Object> rows = Dcbor.map(s.extra().get("content"), "content");
    assertTrue("each list rides beside it", rows.containsKey(body.get("facts_off")) && rows.containsKey(body.get("facts_on")));
    // nothing left out, no private fact ticked: no list at all
    Map<String, Object> plain = Dcbor.map(Save.circleFacts(log, "tc_one2abc", true, "Plain", false, new FactTicks(List.of(HOME), List.of(), List.of(), false), null, null)
      .leaves.get(1).get("body"), "body");
    assertNull(plain.get("facts_off"));
    assertNull(plain.get("facts_on"));
    assertTrue(plain.containsKey("facts_off") && plain.containsKey("facts_on"));
  }

  /** What is signed reads back as it was ticked, and a Save of what reads back signs nothing. */
  @Test public void whatIsSignedReadsBack () throws Exception {
    FactTicks f = new FactTicks(List.of(HOME), List.of("edge:x"), List.of(), false);
    assertTrue(post(Save.circleFacts(log, DemoCircles.CLOSE, false, null, true, f, null, null)) instanceof String);
    assertEquals(FactTicks.OP, log.policyOp(DemoCircles.CLOSE));
    FactTicks back = FactTicks.of(log, DemoCircles.CLOSE);
    assertEquals(f, back);
    assertTrue(back.has(HOME, "edge:y", false));
    assertFalse("left out", back.has(HOME, "edge:x", false));
    assertFalse("a private fact starts unticked", back.has(HOME, "edge:p", true));
    assertFalse("a topic not ticked", back.has(TRAVEL, "edge:y", false));
    assertNull("nothing changed: nothing to sign", Save.circleFacts(log, DemoCircles.CLOSE, false, null, true, back, null, null));
    assertEquals("the circles list reads its topics", java.util.Set.of(HOME), log.ticks(DemoCircles.CLOSE).parts.keySet());
  }

  /** A circle whose policy is an older form shares nothing until he saves it (the server reads only policy.set3). */
  @Test public void anOlderFormReadsAsNothingTicked () {
    assertEquals("policy.set2", log.policyOp(DemoCircles.WORK));
    assertEquals(FactTicks.none(), FactTicks.of(log, DemoCircles.WORK));
  }

  /**
   * A topic whose name was never signed is ticked under the name Memory has for it, signed in the same Save after the
   * policy (the envelope's op stays the policy's), so one fingerprint gives both; the sheet names the topic by it.
   */
  @Test public void anUnsignedTopicsNameIsSignedInTheSameSave () throws Exception {
    assertNull(log.contourName(TASTES));
    FactTicks f = new FactTicks(List.of(TASTES), List.of(), List.of(), false);
    Save s = Save.circleFacts(log, DemoCircles.CLOSE, false, null, true, f, null, names());
    assertEquals(List.of(FactTicks.OP, "contour.name"), ops(s));
    List<Signing.Line> lines = signing().change(s.op(), s.leaves, s.extra(), null).lines;
    assertTrue(lines.toString(), lines.stream().anyMatch(l -> l.title.equals("Tastes") && l.detail.equals("On")));
    // without its name the sheet refuses it: nothing is granted under a name he never signed
    Save bare = Save.circleFacts(log, DemoCircles.CLOSE, false, null, true, f, null, null);
    try {
      signing().change(bare.op(), bare.leaves, bare.extra(), null);
      fail("a topic granted under no signed name");
    } catch (Signing.Refused e) {
      assertEquals(Signing.UNSIGNED_NAME, e.code);
    }
    assertTrue(post(s) instanceof String);
    assertEquals("Tastes", log.contourName(TASTES));
    assertEquals(f, FactTicks.of(log, DemoCircles.CLOSE));
  }

  /** The sheet: each topic on, each one no longer ticked off, how many facts are left out and how many private ones let in. */
  @Test public void theSheetSaysEachTopicAndTheCounts () throws Exception {
    assertTrue(post(Save.circleFacts(log, DemoCircles.CLOSE, false, null, true, new FactTicks(List.of(HOME, TRAVEL), List.of(), List.of(), false), null, null)) instanceof String);
    Save s = Save.circleFacts(log, DemoCircles.CLOSE, false, null, true, new FactTicks(List.of(HOME), List.of("edge:a", "edge:b"), List.of("edge:p"), false), null, null);
    List<String> shown = new ArrayList<>();
    for (Signing.Line l : signing().change(s.op(), s.leaves, s.extra(), null).lines) shown.add(l.title + " | " + l.detail);
    assertEquals(List.of("Close friends | " + TestLog.words().get("policy"), "Home | On", "Travel | Off", "2 facts left out | ", "1 private fact shared | "), shown);
  }

  /** A body not of its shape is never signed: topics out of order, a list that is not sorted refs, Blocked beside a tick. */
  @Test public void aBodyNotOfItsShapeIsRefused () throws Exception {
    Save s = Save.circleFacts(log, DemoCircles.CLOSE, false, null, true, new FactTicks(List.of(HOME, TRAVEL), List.of(), List.of(), false), null, null);
    Map<String, Object> body = new LinkedHashMap<>(Dcbor.map(s.leaves.get(0).get("body"), "body"));
    body.put("parts", List.of(TRAVEL, HOME));
    refused(body, null);
    Map.Entry<String, Map<String, Object>> row = CircleLog.newContent("[\"edge:b\",\"edge:a\"]");
    body.put("parts", List.of(HOME));
    body.put("facts_off", row.getKey());
    refused(body, Circles.m("content", Circles.m(row.getKey(), row.getValue())));
    body.put("facts_off", null);
    body.put("blocked", true);
    refused(body, null);
  }

  void refused (Map<String, Object> body, Map<String, Object> extra) {
    Map<String, Object> leaf = Circles.change(log, "release", FactTicks.OP, "policy:" + DemoCircles.CLOSE, body);
    try {
      signing().change(FactTicks.OP, List.of(leaf), extra, null);
      fail("signed " + body);
    } catch (Signing.Refused expected) {
    }
  }

  /** Blocked: the marker alone, nothing ticked, said first on the sheet; it blocks its people from every circle. */
  @Test public void blockedIsTheMarkerAlone () throws Exception {
    Save s = Save.circleFacts(log, "tc_blk1abc", true, "Blocked", false, FactTicks.blockedOnes(), null, null);
    Map<String, Object> body = Dcbor.map(s.leaves.get(1).get("body"), "body");
    assertEquals(Boolean.TRUE, body.get("blocked"));
    assertEquals(List.of(), body.get("parts"));
    assertTrue(Ticks.blocks(FactTicks.OP, body));
    List<Signing.Line> lines = signing().change(s.op(), s.leaves, s.extra(), null).lines;
    // the name's two lines, the policy's, then the marker's own
    assertEquals(Ticks.word("en", "circle.blocked"), lines.get(3).title);
    assertEquals(Ticks.word("en", "circle.blocked.line"), lines.get(3).detail);
    assertTrue(post(s) instanceof String);
    assertTrue(log.blocks("tc_blk1abc"));
    assertTrue(FactTicks.of(log, "tc_blk1abc").blocked);
  }

  /**
   * The demo circle of ticked facts: Close friends ticks Home and Tennis with one fact of Home left out, the trust circles count
   * each topic's facts, the fact list pages newest first, and the Questions tab has Suslik's answer from three facts and
   * a card no ticked fact answers.
   */
  @Test public void theDemosCircleOfFacts () throws Exception {
    world("facts");
    FactTicks f = FactTicks.of(log, DemoCircles.CLOSE);
    assertEquals(java.util.Set.of(HOME, TENNIS), f.parts);
    assertEquals(java.util.Set.of(DemoCircles.factRef(HOME, 9)), f.off);
    JSONObject circles = AsksFlowTest.get(Circles.TRUST_CIRCLES);
    assertEquals(34528L, circles.getJSONObject("parts_count").getLong(HOME));
    JSONObject page = AsksFlowTest.get(Circles.PARTS + "/" + HOME + "/facts");
    JSONArray items = page.getJSONArray("items");
    assertEquals(8, items.length());
    assertTrue(page.getBoolean("more"));
    assertTrue(items.getJSONObject(2).getBoolean("private"));
    JSONObject next = AsksFlowTest.get(Circles.PARTS + "/" + HOME + "/facts?cursor=" + page.getString("cursor"));
    assertFalse(next.getBoolean("more"));
    assertEquals(DemoCircles.factRef(HOME, 8), next.getJSONArray("items").getJSONObject(0).getString("ref"));
    String today = new java.text.SimpleDateFormat("yyyy-MM-dd").format(new java.util.Date());
    AskCard answered = null, none = null;
    for (AskCard c : DemoCircles.verifiedCards(today)) {
      if (c.ask().equals("ak_DANATENNIS000006")) answered = c;
      if (c.ask().equals("ak_TOMASBUDGET00007")) none = c;
    }
    assertNotNull(answered);
    assertNotNull(none);
    assertTrue(answered.showsSuggestion(System.currentTimeMillis()));
    assertEquals(3, answered.suggestion().quotes.size());
    assertNotNull("Send sends Suslik's answer", answered.cardSend(System.currentTimeMillis()));
    assertEquals("failed", none.suggestion().state);
    assertEquals("no ticked fact answers it, said in the server's words", "no_facts", none.suggestion().why);
    assertNull("nothing to send", none.cardSend(System.currentTimeMillis()));
    assertEquals("From 3 facts", CircleWords.of("en").counted("suggestion.quotes", 3));
  }
}
