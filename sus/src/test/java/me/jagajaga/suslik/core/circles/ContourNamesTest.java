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
  private static final String TENNIS = "ct_tennisaaaaaa", BUDGETS = "ct_budgetsaaaaa", KIN = "ct_kinaaaaaaaaa", MINE = "ct_gardenaaaaaa",
    ODD = "ct_weatheraaaaa";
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
    return Contours.parsePage(new JSONObject().put("state", "ready").put("contours", new JSONArray().put(part(id, name, neverOut, null))).toString()).contours;
  }

  private static JSONObject part (String id, String name, boolean neverOut, String kind) throws Exception {
    JSONObject o = new JSONObject().put("id", id).put("name", name).put("version", 3)
      .put("flags", new JSONArray().put(new JSONObject().put("id", Contours.NEVER_OUT).put("label", "").put("on", neverOut))
        .put(new JSONObject().put("id", Contours.QUOTABLE_OK).put("label", "").put("on", false)));
    return kind == null ? o : o.put("kind", kind);
  }

  /** The Memory page with the parts Suslik found (the parts job's, each with its kind) and one of his own. */
  private static List<Contours.Contour> found () throws Exception {
    return Contours.parsePage(new JSONObject().put("state", "ready").put("contours", new JSONArray()
      .put(part(TENNIS, "Tennis", false, "interests")).put(part(BUDGETS, "Company budgets", false, "work"))
      .put(part(KIN, "Family", false, "personal_life")).put(part(MINE, "Garden", false, null))
      .put(part(ODD, "Weather", false, "hobby"))).toString()).contours;
  }

  /**
   * Guard: every part Suslik found reaches a circle's editor with its kind, signed in the same envelope as its name
   * (the owner: "no-one will label anything, do that automatically"; one Confirm, one fingerprint). A part of his own
   * gets none it was not given, and a kind the registry does not have is never signed.
   */
  @Test public void theOneConfirmSignsEveryFoundPartWithItsKind () throws Exception {
    ContourNames n = new ContourNames(log, new JSONArray(), found(), NONE);
    assertTrue(n.addsToList());
    assertEquals(5, n.waiting.size());
    assertEquals("Suslik found three: his own Garden and the odd kind are not said to be found", 3, n.found());
    Save s = n.save(n.waiting);
    Signing.Approved a = signing().change(ContourNames.OP, s.leaves, s.extra(), null);
    List<String> lines = SigningTest.texts(a);
    for (String l : new String[] {"Tennis: A hobby", "Company budgets: A job", "Family: Personal life"}) assertTrue(l + " in " + lines, lines.contains(l));
    take(a, s);
    Map<String, Map<String, Object>> cs = log.contours();
    assertEquals("interests", Ticks.partKind(TENNIS, cs));
    assertEquals("work", Ticks.partKind(BUDGETS, cs));
    assertEquals("personal_life", Ticks.partKind(KIN, cs));
    assertNull("his own part: no kind invented", cs.get(MINE).get("kind"));
    assertNull("a kind the registry lacks is not signed", cs.get(ODD).get("kind"));
    assertTrue("nothing waits now", new ContourNames(log, new JSONArray(), found(), NONE).waiting.isEmpty());
  }

  /**
   * Guard: once confirmed, a part he ticks in a circle shares with no further step. Its name is signed (the editor
   * takes it), and ticking it puts it at its kind's own level, whose facts tier lets the drafter read its facts (a part
   * of no kind would read none). desk-export needs no floor for it either (suslik tests/test_frontdesk_export.py).
   */
  @Test public void aConfirmedFoundPartSharesOnceTicked () throws Exception {
    ContourNames n = new ContourNames(log, new JSONArray(), found(), NONE);
    Save s = n.save(n.waiting);
    take(signing().change(ContourNames.OP, s.leaves, s.extra(), null), s);
    Map<String, Map<String, Object>> cs = log.contours();
    for (String id : new String[] {TENNIS, BUDGETS, KIN}) {
      assertTrue(id + " is signed", signing().contourSigned(id));
      Object level = Ticks.partOn(id, cs);
      assertTrue(id + " ticks on", Ticks.on(level));
      JSONObject kind = null;
      JSONArray kinds = Ticks.table().getJSONArray("kinds");
      for (int i = 0; i < kinds.length(); i++) if (kinds.getJSONObject(i).getString("id").equals(Ticks.partKind(id, cs))) kind = kinds.getJSONObject(i);
      JSONArray levels = kind.getJSONArray("levels");
      int facts = 0;
      for (int i = 0; i < levels.length(); i++) if (levels.getJSONObject(i).getLong("n") == ((Number) level).longValue()) facts = levels.getJSONObject(i).optInt("facts");
      assertTrue(id + " at a level the drafter reads facts at", facts > 0);
    }
  }

  /**
   * A part whose name he signed keeps the kind he gave it, or none (he may have set Not set): a rename never brings the
   * job's kind back, and its save signs no kind.
   */
  @Test public void aRenameNeverSignsTheJobsKind () throws Exception {
    ContourNames first = new ContourNames(log, new JSONArray(), found(), NONE);
    Save s0 = first.save(first.waiting);
    take(signing().change(ContourNames.OP, s0.leaves, s0.extra(), null), s0);
    assertNull(log.contours().get(MINE).get("kind"));
    ContourNames n = new ContourNames(log, new JSONArray(), Contours.parsePage(new JSONObject().put("state", "ready")
      .put("contours", new JSONArray().put(part(MINE, "Vegetables", false, "work"))).toString()).contours, NONE);
    assertEquals(1, n.waiting.size());
    assertNull(n.waiting.get(0).kind);
    assertFalse(n.waiting.get(0).isNew());
    assertEquals(0, n.found());
    Save s = n.save(n.waiting);
    take(signing().change(ContourNames.OP, s.leaves, s.extra(), null), s);
    assertNull(log.contours().get(MINE).get("kind"));
  }

  /** A part already in his list that was never named (Memory's own) takes the job's kind with its first name. */
  @Test public void aListedPartNamedForTheFirstTimeTakesItsKind () throws Exception {
    assertTrue(log.contours().containsKey(TASTES) && log.contours().get(TASTES).get("kind") == null);
    ContourNames n = new ContourNames(log, new JSONArray(), Contours.parsePage(new JSONObject().put("state", "ready")
      .put("contours", new JSONArray().put(part(TASTES, "Tastes", false, "interests"))).toString()).contours, NONE);
    assertEquals("interests", n.waiting.get(0).kind);
    Save s = n.save(n.waiting);
    take(signing().change(ContourNames.OP, s.leaves, s.extra(), null), s);
    assertEquals("interests", Ticks.partKind(TASTES, log.contours()));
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

  /** The demo the captures show: five parts Suslik found wait alone for the one Confirm, and after it each has its kind. */
  @Test public void theDemoShowsTheFoundPartsBeforeAndAfterTheConfirm () throws Exception {
    for (String state : new String[] {"found", "foundDone"}) {
      DemoCircles.setState(state);
      CircleLog l = new CircleLog(DemoCircles.fingerprint());
      l.merge(AsksFlowTest.get(Circles.LOGS));
      List<Contours.Contour> mem = Contours.parsePage(String.valueOf(me.jagajaga.suslik.core.DemoContours.answer("GET", Contours.PATH, null))).contours;
      ContourNames n = new ContourNames(l, listed(), mem, NONE);
      if ("found".equals(state)) {
        assertEquals(me.jagajaga.suslik.core.DemoContours.FOUND.length, n.found());
        assertEquals("nothing else waits beside them", n.found(), n.waiting.size());
      } else {
        assertTrue(n.waiting.isEmpty());
        for (String[] f : me.jagajaga.suslik.core.DemoContours.FOUND) assertEquals(f[3], Ticks.partKind(f[0], l.contours()));
      }
    }
    DemoCircles.setState("ready");
    assertTrue("the other demo states have none of them", Contours.parsePage(String.valueOf(me.jagajaga.suslik.core.DemoContours.answer("GET", Contours.PATH, null)))
      .contours.stream().noneMatch(c -> c.kind != null));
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
