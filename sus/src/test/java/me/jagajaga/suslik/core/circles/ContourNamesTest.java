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
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import me.jagajaga.suslik.core.Contours;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The contours' names that wait for his signature: which are offered, what one save signs, and that its lines say it. */
// feature: circles.edit
public class ContourNamesTest {
  private static final String FAMILY = SigningTest.FAMILY, TASTES = SigningTest.TASTES, MONEY = "ct_mn7rw3pd";
  private static final Set<String> NONE = Collections.emptySet();
  private CircleLog log;

  @Before public void world () throws Exception {
    DemoCircles.setState("ready");
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
  }

  private static JSONArray listed () throws Exception {
    return AsksFlowTest.get(Circles.TRUST_CIRCLES).getJSONArray("contours");
  }

  private static JSONObject row (String id, String name) throws Exception {
    return new JSONObject().put("id", id).put("unsigned_name", name);
  }

  private static List<Contours.Contour> memory (String id, String name, boolean neverOut) throws Exception {
    return Contours.parsePage(new JSONObject().put("state", "ready").put("contours", new JSONArray().put(new JSONObject().put("id", id).put("name", name).put("version", 3)
      .put("flags", new JSONArray().put(new JSONObject().put("id", Contours.NEVER_OUT).put("label", "").put("on", neverOut))
        .put(new JSONObject().put("id", Contours.QUOTABLE_OK).put("label", "").put("on", false))))).toString()).contours;
  }

  private static List<String> ids (ContourNames n) {
    List<String> out = new ArrayList<>();
    for (ContourNames.Waiting w : n.waiting) out.add(w.id);
    return out;
  }

  @Test public void anUnsignedAndARenamedContourWait () throws Exception {
    ContourNames n = new ContourNames(log, listed(), null, NONE);
    assertEquals("those whose signed name is Memory's are not asked for", Arrays.asList(FAMILY, TASTES), ids(n));
    assertEquals("the name it has until he confirms the new one", log.contourName(FAMILY), n.waiting.get(0).signed);
    assertNull(n.waiting.get(1).signed);
    assertFalse(n.addsToList());
    assertEquals("one on its way is not asked for again", Collections.singletonList(TASTES), ids(new ContourNames(log, listed(), null, Collections.singleton(FAMILY))));
  }

  @Test public void aNameTheRowCannotShowIsNotOffered () throws Exception {
    JSONArray bad = new JSONArray().put(row(TASTES, "\u200b \u202e")).put(row(FAMILY, "")).put(new JSONObject().put("id", SigningTest.TRAVEL).put("unsigned_name", JSONObject.NULL));
    assertTrue(new ContourNames(log, bad, null, NONE).waiting.isEmpty());
    assertTrue("a contour in no list and not in Memory's answer", new ContourNames(log, new JSONArray().put(row(MONEY, "Money")), null, NONE).waiting.isEmpty());
    // what is hidden in a name is gone from the row, and from what is signed
    ContourNames n = new ContourNames(log, new JSONArray().put(row(TASTES, "Tas\u200btes")), null, NONE);
    assertEquals("Tastes", n.waiting.get(0).name);
    assertTrue(n.save(n.waiting).texts.containsValue("Tastes"));
  }

  @Test public void aSaveIsTakenAndItsNamesAreSigned () throws Exception {
    ContourNames n = new ContourNames(log, listed(), null, NONE);
    Save s = n.save(n.waiting);
    Signing.Approved a = signing().change(ContourNames.OP, s.leaves, s.extra(), null);
    List<String> lines = SigningTest.texts(a);
    assertTrue(lines.toString(), lines.get(0).contains(n.waiting.get(0).name) && lines.get(1).contains("Tastes"));
    assertTrue("and the name it takes the place of", lines.get(0).contains(n.waiting.get(0).signed));
    take(a, s);
    for (ContourNames.Waiting w : n.waiting) assertEquals(w.name, log.contourName(w.id));
    assertTrue("nothing waits now", new ContourNames(log, listed(), null, NONE).waiting.isEmpty());
  }

  @Test public void aNewContourBringsTheListWithIt () throws Exception {
    ContourNames n = new ContourNames(log, new JSONArray(), memory(MONEY, "Money", true), NONE);
    assertTrue(n.addsToList() && n.waiting.get(0).neverOut());
    int had = log.contours().size();
    Save s = n.save(n.waiting);
    assertEquals("the names first: desk-core takes the envelope's op from its first leaf", ContourNames.OP, s.leaves.get(0).get("op"));
    assertEquals("contours.set", s.leaves.get(s.leaves.size() - 1).get("op"));
    Map<String, Object> travel = log.contours().get(SigningTest.TRAVEL);
    Signing.Approved a = signing().change(ContourNames.OP, s.leaves, s.extra(), null);
    List<String> lines = SigningTest.texts(a);
    assertEquals("the list calls it by the name signed beside it " + lines, 2, lines.stream().filter(l -> l.startsWith("Money: ")).count());
    take(a, s);
    assertEquals("every contour he signed stays", had + 1, log.contours().size());
    assertEquals(travel, log.contours().get(SigningTest.TRAVEL));
    assertEquals(Boolean.TRUE, log.contours().get(MONEY).get("never_out"));
    assertEquals("Money", log.contourName(MONEY));
  }

  @Test public void aNameWithSomethingHiddenIsNeverSigned () {
    for (String name : new String[] {"Mo\u200bney", "Money\u202e", "Money\nTravel"}) {
      Circles.Named n = Circles.contourName(log, TASTES, name);
      SigningTest.refused(Signing.NO_LINE, name, () -> signing().change(ContourNames.OP, Collections.singletonList(n.leaf), Circles.m("content", Circles.m(n.hash, n.row)), null));
    }
  }

  private Signing signing () {
    Map<String, String> w = new java.util.HashMap<>(TestLog.words());
    w.putIfAbsent("contour.name.renamed", "{name}, until now {old}");
    return new Signing(log, CircleWords.of("en"), w::get);
  }

  private void take (Signing.Approved a, Save s) throws Exception {
    @SuppressWarnings("unchecked") Map<String, Object>[] leaves = s.leaves.toArray(new Map[0]);
    assertEquals(s.leaves, a.leaves);
    TestLog.appendWith(log, AskCard.map(s.extra().get("content")), leaves);
  }
}
