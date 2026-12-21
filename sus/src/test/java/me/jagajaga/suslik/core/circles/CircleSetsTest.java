/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The owner's circles model on the app's side (2026-12-19, the Blocked marker 2026-12-20): a circle is a set of his
 * parts and a set of people; only a circle he marked Blocked blocks its people from every circle (an old-form one that
 * shares nothing too, until saved again), one with nothing ticked just shares nothing; what a part is (a job, a hobby, personal life) is his to set,
 * signed in contours.set and shown as a line of its own; the circle form saves in the registry's form.
 */
public class CircleSetsTest {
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

  @Test public void aCircleMarkedBlockedBlocksItsPeopleFromEveryCircle () throws Exception {
    assertEquals(List.of(), log.blockedBy(DemoCircles.TOMAS));
    assertFalse(log.blocks(DemoCircles.WORK));
    world("blocking");
    assertTrue("Blocked, marked so, blocks", log.blocks(DemoCircles.BLOCKED));
    assertEquals(Boolean.TRUE, log.policy(DemoCircles.BLOCKED).get("blocked"));
    assertTrue("it reads back marked", log.ticks(DemoCircles.BLOCKED).blocked);
    assertEquals(List.of(DemoCircles.WORK, DemoCircles.BLOCKED), log.circlesOf(DemoCircles.TOMAS));
    assertEquals("Tomas gets nothing, Work or not", List.of(DemoCircles.BLOCKED), log.blockedBy(DemoCircles.TOMAS));
    assertEquals("Ines, in Work too, is not on it", List.of(), log.blockedBy(DemoCircles.INES));
  }

  long ctr = 700;

  Object post (String path, Save s) throws Exception {
    Proto.Prepared p = Circles.prepare(log, s.op(), Proto.keyId(DemoCircles.devicePub()), ctr++, s.leaves);
    Object r = AsksFlowTest.post("POST", path, Circles.body(p.signed(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), p.message))), s.extra()));
    log.merge(AsksFlowTest.get(Circles.LOGS + "?since=" + log.since()));
    return r;
  }

  /** Close friends answers Dana automatically; on a list that shares nothing too, nothing of hers goes by itself. */
  @Test public void aBlockedPersonsAnswerNeverGoesByItself () throws Exception {
    world("automatic");
    String today = new java.text.SimpleDateFormat("yyyy-MM-dd").format(new java.util.Date());
    org.json.JSONObject item = null;
    org.json.JSONArray a = AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("cards");
    for (int i = 0; i < a.length(); i++) if (a.getJSONObject(i).getJSONObject("card").getJSONObject("obj").getString("ask").equals("ak_DANAAVAIL00000001")) item = a.getJSONObject(i);
    AskCard c = AskCard.verify(item, log, new AsksFlowTest().keys(), System.currentTimeMillis(), today);
    assertTrue("Close friends answers availability automatically", c.mayGoAutomatically(log));
    // a circle with nothing ticked only shares nothing: Dana in it too still gets what Close friends shares
    assertTrue(post(Circles.TRUST_CIRCLES, Save.newCircle(log, "tc_neigh2te", "Neighbours")) instanceof String);
    assertTrue(post(Circles.CHANGES, Save.personCircles(log, DemoCircles.DANA, List.of(DemoCircles.CLOSE, "tc_neigh2te"))) instanceof String);
    assertEquals(List.of(), log.blockedBy(DemoCircles.DANA));
    assertTrue("in a circle that shares nothing: still automatic", c.mayGoAutomatically(log));
    Save made = Save.circleForm(log, "tc_block2te", true, "Blocked", false, new Ticks.Choice(null, null, true), null);
    assertTrue(post(Circles.TRUST_CIRCLES, made) instanceof String);
    assertTrue(post(Circles.CHANGES, Save.personCircles(log, DemoCircles.DANA, List.of(DemoCircles.CLOSE, "tc_neigh2te", "tc_block2te"))) instanceof String);
    assertEquals(List.of("tc_block2te"), log.blockedBy(DemoCircles.DANA));
    assertFalse("blocked: not by itself, whatever Close friends has on", c.mayGoAutomatically(log));
  }

  @Test public void aNewCircleSharesNothingAndBlocksNobody () {
    Save s = Save.newCircle(log, "tc_new1abc", "Neighbours");
    Map<String, Object> policy = s.leaves.get(1);
    assertEquals("policy.set2", policy.get("op"));
    assertTrue(Ticks.sharesNothing("policy.set2", policy.get("body")));
    assertFalse("no marker: it blocks nobody", Ticks.blocks("policy.set2", policy.get("body")));
    assertFalse(((Map<?, ?>) policy.get("body")).containsKey("blocked"));
  }

  /** The marker is signed as a line of its own, first; beside a tick it is refused, and only `true` is read. */
  @Test public void theBlockedMarkerIsSignedAndNeverBesideATick () throws Exception {
    Save s = Save.circleForm(log, "tc_block3te", true, "Blocked", false, new Ticks.Choice(null, null, true), null);
    Map<String, Object> policy = s.leaves.get(1);
    Map<String, Object> body = Dcbor.map(policy.get("body"), "body");
    assertEquals(Boolean.TRUE, body.get("blocked"));
    assertTrue(Ticks.blocks("policy.set2", body));
    Ticks.Choice read = Ticks.read(body, log.contours());
    assertTrue(read.blocked);
    assertFalse(read.sharesAny());
    List<Signing.Line> lines = signing().change(s.op(), s.leaves, s.extra(), null).lines;
    int i = 0;
    while (!"Blocked".equals(lines.get(i).title) || !lines.get(i).detail.startsWith("No circle shares anything")) i++;
    assertEquals("the marker's line comes before the kinds", Ticks.kindWord("en", "availability"), lines.get(i + 1).title);
    Map<String, Object> levels = new java.util.LinkedHashMap<>();
    levels.put("availability", 1L);
    try {
      Ticks.set2Body("tc_block3te", new Ticks.Choice(levels, null, true), log.contours());
      fail("a marker beside a tick");
    } catch (Ticks.TickError expected) {
    }
    Map<String, Object> ticked = new java.util.LinkedHashMap<>(Ticks.set2Body("tc_block3te", new Ticks.Choice(levels, null), log.contours()));
    ticked.put("blocked", true);
    assertNull("read: a marker beside a tick", Ticks.read(ticked, log.contours()));
    Map<String, Object> falseMarker = new java.util.LinkedHashMap<>(body);
    falseMarker.put("blocked", false);
    assertNull("only true is a marker", Ticks.read(falseMarker, log.contours()));
    assertTrue("any marker key blocks (fail closed), as ticks.blocks", Ticks.blocks("policy.set2", falseMarker));
  }

  /**
   * An old-form circle that shares nothing still blocks (signed before the marker) and reads back marked Blocked, as
   * the server's read-back does (suslik#296): signed back as read, it keeps blocking; only unticking Blocked ends it.
   * The marker never goes into an old-form body (desk-core refuses `blocked` in a policy.set).
   */
  @Test public void anOldFormCircleThatSharesNothingKeepsBlockingUntilUnticked () {
    Map<String, Object> intents = new java.util.LinkedHashMap<>();
    intents.put("availability", "none");
    Map<String, Object> old = new java.util.LinkedHashMap<>();
    old.put("circle", "tc_x");
    old.put("contours", new ArrayList<>());
    old.put("intents", intents);
    assertTrue(Ticks.blocks("policy.set", old));
    Ticks.Choice read = Ticks.ticksOf("policy.set", old, log.contours());
    assertTrue("an old-form block reads back marked", read.blocked);
    Map<String, Object> again = Ticks.set2Body("tc_x", read, log.contours());
    assertTrue("signed back as read: still Blocked", Ticks.blocks("policy.set2", again));
    assertEquals(Boolean.TRUE, again.get("blocked"));
    assertFalse("unticked: no block", Ticks.blocks("policy.set2", Ticks.set2Body("tc_x", new Ticks.Choice(read.levels, read.parts), log.contours())));
    intents.put("availability", "free_busy_day");
    assertFalse(Ticks.blocks("policy.set", old));
    assertFalse(Ticks.ticksOf("policy.set", old, log.contours()).blocked);
    Map<String, Object> body = Circles.policy(log, "tc_x", new ArrayList<>(), new java.util.LinkedHashMap<>(), 3, false);
    assertFalse("no marker in an old-form body", String.valueOf(body).contains("blocked"));
  }

  @Test public void whatAPartIsIsSignedAsALineOfItsOwn () throws Exception {
    String work = "ct_wb5tq2ny", tastes = "ct_ts3gu7ko", home = "ct_fa2lk6xe";
    assertNull("a job already", Save.contourKind(log, work, "work"));
    Save s = Save.contourKind(log, work, "interests");
    assertEquals("contours.set", s.op());
    List<Object> rows = Dcbor.list(Dcbor.map(s.leaves.get(0).get("body"), "body").get("contours"), "contours");
    for (Object o : rows) {
      Map<String, Object> c = Dcbor.map(o, "a contour"), was = log.contours().get(c.get("id"));
      if (work.equals(c.get("id"))) assertEquals("interests", c.get("kind"));
      else assertEquals("every other part as signed", was, c);
    }
    List<Signing.Line> lines = signing().change(s.leaves.get(0)).lines;
    assertTrue("Work: A hobby, said", lines.stream().anyMatch(l -> "Work".equals(l.title) && "A hobby".equals(l.detail)));
    // taken away: said too; set on a part that had none: said as what it is now
    assertTrue(signing().change(Save.contourKind(log, home, null).leaves.get(0)).lines.stream().anyMatch(l -> "Home".equals(l.title) && "Not set".equals(l.detail)));
    try {
      Save.contourKind(log, work, "money");
      fail("a kind the registry does not have");
    } catch (IllegalArgumentException expected) { }
    // a contours.set naming a kind the registry does not have is refused, never shown as something else
    Map<String, Object> leaf = s.leaves.get(0);
    Map<String, Object> body = new java.util.LinkedHashMap<>(Dcbor.map(leaf.get("body"), "body"));
    List<Object> bad = new ArrayList<>();
    for (Object o : rows) {
      Map<String, Object> c = new java.util.LinkedHashMap<>(Dcbor.map(o, "a contour"));
      if (work.equals(c.get("id"))) c.put("kind", "money");
      bad.add(c);
    }
    body.put("contours", bad);
    Map<String, Object> badLeaf = new java.util.LinkedHashMap<>(leaf);
    badLeaf.put("body", body);
    try {
      signing().change(badLeaf);
      fail("signed a kind the registry does not have");
    } catch (Signing.Refused expected) {
      assertEquals(Signing.WRONG_CHANGE, expected.code);
    }
    // Tastes has no signed name: its kind waits for it (the line needs the name he confirmed)
    try {
      signing().change(Save.contourKind(log, tastes, "interests").leaves.get(0));
      fail("a kind for a part with no signed name");
    } catch (Signing.Refused expected) { }
  }

  @Test public void theFormSavesTheOldFormOnceAndNothingWhenNothingChanged () throws Exception {
    assertTrue("Close friends was saved as policy.set", log.oldForm(DemoCircles.CLOSE));
    assertFalse(log.oldForm(DemoCircles.WORK));
    Save close = Save.circleForm(log, DemoCircles.CLOSE, false, null, log.circleUrgent(DemoCircles.CLOSE), log.ticks(DemoCircles.CLOSE), null);
    assertEquals("the old form is saved in the registry's", "policy.set2", close.leaves.get(0).get("op"));
    assertNull("Work as it is: no Save", Save.circleForm(log, DemoCircles.WORK, false, null, log.circleUrgent(DemoCircles.WORK), log.ticks(DemoCircles.WORK), null));
  }

  @Test public void aSwitchOnForWhatTheCircleNoLongerSharesIsTurnedOff () throws Exception {
    world("automatic");
    String on = null;
    for (String i : Ticks.automaticIntents()) if (log.autoOn(DemoCircles.CLOSE, i)) on = i;
    assertTrue("Close friends answers something by itself", on != null);
    Save s = Save.circleForm(log, DemoCircles.CLOSE, false, null, log.circleUrgent(DemoCircles.CLOSE), new Ticks.Choice(null, null), null);
    boolean off = false;
    for (Map<String, Object> l : s.leaves) if ("auto_switch.set".equals(l.get("op")) && on.equals(Dcbor.map(l.get("body"), "body").get("intent")))
      off = Boolean.FALSE.equals(Dcbor.map(l.get("body"), "body").get("on"));
    assertTrue("its switch goes off with the policy", off);
    signing().change(s.op(), s.leaves, s.extra(), null);
  }

  @Test public void someoneInNoCircleIsPlacedInEachCircleChosen () throws Exception {
    world("place");
    String nina = DemoCircles.NINA;
    assertEquals(List.of(), log.circlesOf(nina));
    Save s = Save.place(log, nina, List.of(DemoCircles.CLOSE, DemoCircles.WORK));
    assertEquals(Circles.PEOPLE + "/" + nina + "/place", s.path);
    assertEquals(2, s.leaves.size());
    for (Map<String, Object> l : s.leaves) {
      Map<String, Object> b = Dcbor.map(l.get("body"), "body");
      List<Object> want = new ArrayList<>(log.members((String) b.get("circle")));
      want.add(nina);
      assertEquals("as it is, and Nina", want, b.get("people"));
    }
    signing().change(s.op(), s.leaves, s.extra(), null);
  }

  // ------------------------------------------------------------------------------------------ lifting a block (review of #78)

  List<String> lines (Save s) {
    List<String> out = new ArrayList<>();
    for (Signing.Line l : signing().change(s.op(), s.leaves, s.extra(), null).lines) out.add(l.title + " | " + l.detail);
    return out;
  }

  static Map<String, Object> policyBody (Save s) {
    for (Map<String, Object> l : s.leaves) if ("policy.set2".equals(l.get("op"))) return Dcbor.map(l.get("body"), "body");
    return null;
  }

  static final Map<String, Object> NONE = new java.util.LinkedHashMap<>();

  /**
   * Blocked switched off signs a body like any empty circle's: the sheet says on a line of its own that the block ends
   * and who gets what their circles share again, under their signed names, and it counts as widening.
   */
  @Test public void switchingBlockedOffSaysTheBlockEnds () throws Exception {
    world("blocking");
    String b = DemoCircles.BLOCKED;
    Ticks.Choice off = Save.formChoice(log, b, false, false, NONE, NONE);
    assertFalse(off.blocked);
    Save s = Save.circleForm(log, b, false, null, log.circleUrgent(b), off, null);
    assertTrue("the marker alone going is a change to sign", s != null && policyBody(s) != null);
    assertFalse(policyBody(s).containsKey("blocked"));
    assertTrue(lines(s).toString(), lines(s).contains("No longer Blocked | 1\u00a0person gets what their circles share again: Tomas Vell"));
    assertTrue("lifting a block widens", signing().widens2(b, false, Ticks.derive(policyBody(s), log.contours())));
    assertFalse("kept Blocked: nothing widens", signing().widens2(b, true, Ticks.derive(policyBody(s), log.contours())));
    // as it is: nothing to save; marked again: no such line
    assertNull(Save.circleForm(log, b, false, null, log.circleUrgent(b), Save.formChoice(log, b, false, null, NONE, NONE), null));
    // an empty circle marked Blocked, and nothing else: the marker is signed
    assertTrue(post(Circles.TRUST_CIRCLES, Save.newCircle(log, "tc_neigh3te", "Neighbours")) instanceof String);
    Save mark = Save.circleForm(log, "tc_neigh3te", false, null, false, Save.formChoice(log, "tc_neigh3te", false, true, NONE, NONE), null);
    assertTrue(mark != null && Boolean.TRUE.equals(policyBody(mark).get("blocked")));
    for (String l : lines(mark)) assertFalse(l, l.startsWith("No longer Blocked"));
  }

  /**
   * An old-form circle that shares nothing reads back Blocked, so the form shows it Blocked and a Save as read keeps the
   * block; saved unmarked, the sheet says the block ends.
   */
  @Test public void anOldFormBlockSavedUnmarkedSaysTheBlockEnds () throws Exception {
    world("oldblock");
    String o = DemoCircles.OLD_BLOCK;
    assertEquals("policy.set", log.policyOp(o));
    assertTrue(log.blocks(o));
    assertEquals(List.of(o), log.blockedBy(DemoCircles.TOMAS));
    Ticks.Choice asRead = Save.formChoice(log, o, false, null, NONE, NONE);
    assertTrue("the form shows the block as signed", asRead.blocked);
    Save keep = Save.circleForm(log, o, false, null, log.circleUrgent(o), asRead, null);
    assertEquals("saved as read: still Blocked", Boolean.TRUE, policyBody(keep).get("blocked"));
    for (String l : lines(keep)) assertFalse(l, l.startsWith("No longer Blocked"));
    Save off = Save.circleForm(log, o, false, null, log.circleUrgent(o), Save.formChoice(log, o, false, false, NONE, NONE), null);
    assertFalse(policyBody(off).containsKey("blocked"));
    assertTrue(lines(off).toString(), lines(off).contains("No longer Blocked | 1\u00a0person gets what their circles share again: Tomas Vell"));
    assertTrue(signing().widens2(o, false, Ticks.derive(policyBody(off), log.contours())));
  }

  /** Marked Blocked, a circle answers nothing by itself: its switches on go off in the same Save. */
  @Test public void markingBlockedTurnsItsSwitchesOff () throws Exception {
    world("automatic");
    String c = DemoCircles.CLOSE;
    assertTrue(log.autoOn(c, "availability"));
    Save s = Save.circleForm(log, c, false, null, log.circleUrgent(c), Save.formChoice(log, c, false, true, NONE, NONE), null);
    boolean off = false;
    for (Map<String, Object> l : s.leaves) if ("auto_switch.set".equals(l.get("op"))) {
      Map<String, Object> b = Dcbor.map(l.get("body"), "body");
      off |= "availability".equals(b.get("intent")) && Boolean.FALSE.equals(b.get("on"));
    }
    assertTrue("availability's switch goes off", off);
  }

  /** A policy that grants from a part he has not confirmed the name of is refused (Tastes, unconfirmed in the demo). */
  @Test public void aWideningPolicyNeedsItsPartsSignedNames () throws Exception {
    String w = DemoCircles.WORK, tastes = "ct_ts3gu7ko";
    assertFalse(signing().contourSigned(tastes));
    Map<String, Object> on = new java.util.LinkedHashMap<>();
    on.put(tastes, Ticks.partOn(tastes, log.contours()));
    Save s = Save.circleForm(log, w, false, null, log.circleUrgent(w), Save.formChoice(log, w, false, null, NONE, on), null);
    try {
      signing().change(s.op(), s.leaves, s.extra(), null);
      fail("granted under no signed name");
    } catch (Signing.Refused e) {
      assertEquals(Signing.UNSIGNED_NAME, e.code);
    }
  }

  /** The sheet takes only a body it reads back exactly, of this registry. */
  @Test public void theSheetTakesOnlyABodyItReadsBackExactly () throws Exception {
    String w = DemoCircles.WORK;
    Save s = Save.circleForm(log, w, false, null, log.circleUrgent(w), Save.formChoice(log, w, false, true, NONE, NONE), null);
    for (String how : new String[] {"registry", "level"}) {
      Map<String, Object> leaf = new java.util.LinkedHashMap<>(s.leaves.get(0)), body = new java.util.LinkedHashMap<>(policyBody(s));
      body.remove("blocked");
      if (how.equals("registry")) body.put("registry", (long) Ticks.version() + 1);
      else {
        Map<String, Object> parts = new java.util.TreeMap<>();
        parts.put("ct_wb5tq2ny", 99L);
        body.put("parts", parts);
      }
      leaf.put("body", body);
      try {
        signing().change("policy.set2", List.of(leaf), null, null);
        fail(how);
      } catch (Signing.Refused e) {
        assertEquals(how, Signing.WRONG_CHANGE, e.code);
        // each refused for its own reason: another registry before anything is read
        assertEquals(how, how.equals("registry"), e.getMessage().contains("another registry"));
      }
    }
  }

  /** A marker beside another key reads as no body; a proposal's marker is kept; refused bodies block, as the server reads them. */
  @Test public void theMarkerIsReadExactlyAndFailsClosed () throws Exception {
    Map<String, Object> body = new java.util.LinkedHashMap<>(Ticks.set2Body("tc_x", new Ticks.Choice(null, null, true), log.contours()));
    assertTrue(Ticks.read(body, log.contours()).blocked);
    body.put("extra", 1L);
    assertNull("the marker with another key", Ticks.read(body, log.contours()));
    org.json.JSONObject o = new org.json.JSONObject().put("levels", new org.json.JSONObject()).put("parts", new org.json.JSONObject()).put("blocked", true);
    assertTrue("a proposal marked Blocked stays marked", Ticks.choiceOf(o).blocked);
    Map<String, Object> no = new java.util.LinkedHashMap<>(Ticks.set2Body("tc_x", new Ticks.Choice(null, null, true), log.contours()));
    no.put("blocked", false);
    assertTrue("a marker that is not true: blocks and reads back Blocked", Ticks.blocks("policy.set2", no) && Ticks.ticksOf("policy.set2", no, log.contours()).blocked);
    Map<String, Object> intents = new java.util.LinkedHashMap<>();
    intents.put("availability", "free_busy_day");
    Map<String, Object> old = new java.util.LinkedHashMap<>();
    old.put("circle", "tc_x");
    old.put("contours", new ArrayList<>());
    old.put("intents", intents);
    assertFalse(Ticks.blocks("policy.set", old));
    old.put("blocked", true);
    assertTrue("an old form with a marker blocks", Ticks.blocks("policy.set", old));
  }

  /** Someone a circle blocks is left out of a proposal's people (desk-core refuses them, 409 blocked_member). */
  @Test public void aProposalLeavesOutWhoACircleBlocks () throws Exception {
    world("blocking");
    List<String> named = List.of(DemoCircles.DANA, DemoCircles.TOMAS);
    assertEquals(List.of(DemoCircles.TOMAS), Save.blocked(log, named));
    Map<String, Object> pr = Ticks.proposals(log.contours(), new ArrayList<>(), new ArrayList<>()).get(0);
    Save s = Save.acceptProposal(log, (String) pr.get("id"), "tc_prop1te", "Travel", (Ticks.Choice) pr.get("ticks"), named);
    for (Map<String, Object> l : s.leaves) if ("circle.members".equals(l.get("op"))) assertEquals(List.of(DemoCircles.DANA), Dcbor.map(l.get("body"), "body").get("people"));
    assertEquals("a proposal makes a new circle: it frees nobody", List.of(), unblocks(s));
  }

  /** A proposal card says each part it shares at its level, as the sheet that adds it does (review of #78, low). */
  @Test public void aProposalSaysEachPartAtItsLevel () throws Exception {
    Map<String, Object> pr = Ticks.proposals(log.contours(), new ArrayList<>(), new ArrayList<>()).get(0);
    Ticks.Choice t = (Ticks.Choice) pr.get("ticks");
    String part = (String) pr.get("part"), name = log.contourName(part);
    String level = Ticks.levelWord("en", Ticks.partKind(part, log.contours()), t.parts.get(part));
    List<String> shares = Ticks.shares("en", t, log.contours(), log::contourName);
    assertEquals(shares.toString(), 2, shares.size());
    assertTrue(shares.toString(), shares.get(0).startsWith("Shares: ") && !shares.get(0).contains(name));
    assertEquals(name + ": " + level, shares.get(1));
    // the sheet that adds it says the same of the part
    Save s = Save.acceptProposal(log, (String) pr.get("id"), "tc_prop2te", name, t, List.of());
    assertTrue(lines(s).toString(), lines(s).contains(name + " | " + level));
    assertEquals(name + ": " + Ticks.levelWord("ru", Ticks.partKind(part, log.contours()), t.parts.get(part)), Ticks.shares("ru", t, log.contours(), log::contourName).get(1));
    // a proposal that shares no kind names its parts in its first line
    Map<String, Object> none = new java.util.LinkedHashMap<>();
    assertEquals(List.of("Shares: " + name, name + ": " + level), Ticks.shares("en", new Ticks.Choice(none, t.parts), log.contours(), log::contourName));
  }

  /** The lines that say a block ends, of any envelope. */
  List<String> unblocks (Save s) {
    List<String> out = new ArrayList<>();
    for (String l : lines(s)) if (l.startsWith("No longer Blocked")) out.add(l);
    return out;
  }

  static final String FREED = "No longer Blocked | 1\u00a0person gets what their circles share again: Tomas Vell";

  /**
   * Taking someone off a circle that blocks them ends the block for them as surely as switching Blocked off: the members
   * sheet's Save, the plain list, the person page moving them out, and the circle deleted each say so on a line of their
   * own. Taking someone off a circle that blocks nobody, or putting someone in, says nothing of the kind.
   */
  @Test public void takingSomeoneOutOfBlockedSaysTheBlockEnds () throws Exception {
    world("blocking");
    String b = DemoCircles.BLOCKED, t = DemoCircles.TOMAS;
    Save form = Save.circleForm(log, b, false, null, log.circleUrgent(b), Save.formChoice(log, b, false, null, NONE, NONE), List.of());
    assertEquals(lines(form).toString(), List.of(FREED), unblocks(form));
    assertEquals(List.of(FREED), unblocks(Save.members(log, b, List.of())));
    assertEquals("moved out on the person page", List.of(FREED), unblocks(Save.personCircles(log, t, List.of(DemoCircles.WORK))));
    assertEquals("Blocked deleted", List.of(FREED), unblocks(Save.deleteCircle(log, b)));
    // switched off and Tomas taken out in one Save: said once
    Save both = Save.circleForm(log, b, false, null, log.circleUrgent(b), Save.formChoice(log, b, false, false, NONE, NONE), List.of());
    assertEquals(lines(both).toString(), List.of(FREED), unblocks(both));
    // Ines out of Work, Dana into Blocked: no block ends
    assertEquals(List.of(), unblocks(Save.members(log, DemoCircles.WORK, List.of(t))));
    assertEquals(List.of(), unblocks(Save.members(log, b, List.of(t, DemoCircles.DANA))));
  }

  /** Out of Blocked and on no circle at all: the block ends, and the sheet says they wait and get nothing. */
  @Test public void takenOutOfEveryCircleTheyWait () throws Exception {
    world("blocking");
    assertEquals(List.of("No longer Blocked | 1\u00a0person in no circle gets nothing, and their questions wait until you choose a circle: Tomas Vell"),
      unblocks(Save.personCircles(log, DemoCircles.TOMAS, List.of())));
  }

  /** Still on another circle that blocks them: nothing ends for them, and no line names them. */
  @Test public void someoneAnotherCircleStillBlocksIsNotSaidFreed () throws Exception {
    world("blocking");
    String b = DemoCircles.BLOCKED, t = DemoCircles.TOMAS;
    Save made = Save.circleForm(log, "tc_block3te", true, "Blocked too", false, new Ticks.Choice(null, null, true), List.of(t));
    assertTrue(post(Circles.TRUST_CIRCLES, made) instanceof String);
    assertEquals(List.of(b, "tc_block3te"), log.blockedBy(t));
    assertEquals(List.of(), unblocks(Save.members(log, b, List.of())));
    assertEquals(List.of(), unblocks(Save.personCircles(log, t, List.of(DemoCircles.WORK, "tc_block3te"))));
    Save off = Save.circleForm(log, b, false, null, log.circleUrgent(b), Save.formChoice(log, b, false, false, NONE, NONE), null);
    assertEquals("the circle no longer blocks, Tomas still is", List.of("No longer Blocked | "), unblocks(off));
    // out of both at once: said once
    assertEquals(List.of(FREED), unblocks(Save.personCircles(log, t, List.of(DemoCircles.WORK))));
  }

  /** A block ending grants: whoever it frees is named under their signed name, or nothing is signed. */
  @Test public void endingABlockNeedsTheSignedNamesOfWhoItFrees () throws Exception {
    world("blocking");
    String b = DemoCircles.BLOCKED, ghost = "pe_ghost9no";
    // someone the server put on Blocked and Work whose name this phone has not signed
    assertTrue(post(Circles.CHANGES, Save.members(log, b, List.of(DemoCircles.TOMAS, ghost))) instanceof String);
    assertTrue(post(Circles.CHANGES, Save.members(log, DemoCircles.WORK, List.of(DemoCircles.TOMAS, DemoCircles.INES, ghost))) instanceof String);
    assertEquals(List.of(b), log.blockedBy(ghost));
    Save out = Save.members(log, b, List.of(DemoCircles.TOMAS));
    try {
      signing().change(out.op(), out.leaves, out.extra(), null);
      fail("freed under no signed name");
    } catch (Signing.Refused e) {
      assertEquals(Signing.UNSIGNED_NAME, e.code);
    }
    // taken out of every circle, they get nothing: no name is needed
    Save gone = Save.personCircles(log, ghost, List.of());
    assertEquals(1, unblocks(gone).size());
  }

  // ------------------------------------------------------------------------------------------ members the editor does not show (rule S5)

  /**
   * Rule S5: re-signing a list never drops someone the members sheet does not show. The sheet lists the people with a
   * signed name; someone on Blocked's list without one (the server's, or another app's) stays on Blocked, still
   * blocked, when Tomas is taken off and Dana put on it, and on Work when Ines is taken off Work.
   */
  @Test public void reSigningAListKeepsWhomTheSheetDoesNotShow () throws Exception {
    world("blocking");
    String b = DemoCircles.BLOCKED, w = DemoCircles.WORK, ghost = "pe_ghost9no", t = DemoCircles.TOMAS, d = DemoCircles.DANA, i = DemoCircles.INES;
    assertTrue(post(Circles.CHANGES, Save.members(log, b, List.of(t, ghost))) instanceof String);
    assertTrue(post(Circles.CHANGES, Save.members(log, w, List.of(t, i, ghost))) instanceof String);
    List<String> shown = log.people();
    assertFalse("the sheet does not list them", shown.contains(ghost));
    // Blocked's sheet: Tomas unticked, Dana ticked
    List<String> next = Save.picked(shown, log.members(b), List.of(shown.indexOf(d)));
    assertEquals(List.of(ghost, d), next);
    Save s = Save.circleForm(log, b, false, null, false, Save.formChoice(log, b, false, null, NONE, NONE), next);
    assertEquals(List.of(ghost, d), leaf(s, "circle.members", null).get("people"));
    assertTrue(post(Circles.CHANGES, s) instanceof String);
    assertEquals("still blocked", List.of(b), log.blockedBy(ghost));
    // Work's sheet: Ines unticked; as it was when nothing changes
    List<Integer> kept = List.of(shown.indexOf(t));
    assertEquals(List.of(t, ghost), Save.picked(shown, log.members(w), kept));
    List<Integer> all = new ArrayList<>();
    for (String p : log.members(w)) if (shown.contains(p)) all.add(shown.indexOf(p));
    assertEquals(log.members(w), Save.picked(shown, log.members(w), all));
    assertNull("nothing to save", Save.circleForm(log, w, false, null, log.circleUrgent(w), log.ticks(w), Save.picked(shown, log.members(w), all)));
  }

  // ------------------------------------------------------------------------------------------ a block starting (review of #78, low)

  /** The lines that say a block starts for someone, of any envelope. */
  List<String> blocksStart (Save s) {
    List<String> out = new ArrayList<>();
    for (String l : lines(s)) if (l.startsWith("Blocked | ") && l.contains(" will get nothing from any circle: ")) out.add(l);
    return out;
  }

  /** The line of a block starting for [names], counted as the line of a block ending is. */
  static String nothing (String... names) {
    return "Blocked | " + names.length + "\u00a0" + (names.length == 1 ? "person" : "people") + " will get nothing from any circle: " + String.join(", ", names);
  }

  /**
   * Putting someone on a circle that blocks says so as plainly as taking them off does: on the members sheet, from the
   * person page, and when a circle with people in it is marked Blocked, each under the name it has here. Someone a
   * circle blocks already, and someone put on a circle that blocks nobody, get no such line.
   */
  @Test public void puttingSomeoneOnBlockedSaysTheyWillGetNothing () throws Exception {
    world("blocking");
    String b = DemoCircles.BLOCKED, t = DemoCircles.TOMAS, i = DemoCircles.INES, d = DemoCircles.DANA;
    String ines = log.personName(i), dana = log.personName(d);
    assertEquals(List.of(nothing(dana)), blocksStart(Save.members(log, b, List.of(t, d))));
    assertEquals("from the person page", List.of(nothing(ines)),
      blocksStart(Save.personCircles(log, i, List.of(DemoCircles.WORK, b))));
    assertEquals("two at once: one line", List.of(nothing(dana, ines)),
      blocksStart(Save.members(log, b, List.of(t, i, d))));
    // Tomas is on Blocked already; Dana into Work blocks nobody
    assertEquals(List.of(), blocksStart(Save.members(log, DemoCircles.WORK, List.of(t, i, d))));
    assertEquals(List.of(), blocksStart(Save.personCircles(log, t, List.of(b))));
    // a circle of his own marked Blocked, with people in it: each of them, Tomas (blocked already) left out
    String w = DemoCircles.WORK;
    Save mark = Save.circleForm(log, w, false, null, log.circleUrgent(w), Save.formChoice(log, w, false, true, NONE, NONE), null);
    assertEquals(lines(mark).toString(), List.of(nothing(ines)), blocksStart(mark));
    // right under the marker's own line, not after the rest of a long policy
    List<String> marked = lines(mark);
    int at = marked.indexOf(nothing(ines));
    assertTrue(marked.toString(), at > 0 && marked.get(at - 1).equals("Blocked | " + Ticks.word("en", "circle.blocked.line")));
    // a new circle marked Blocked with someone in it
    Save made = Save.circleForm(log, "tc_block4te", true, "Not now", false, new Ticks.Choice(null, null, true), List.of(d));
    assertEquals(List.of(nothing(dana)), blocksStart(made));
    // taking someone off Blocked starts nothing
    assertEquals(List.of(), blocksStart(Save.members(log, b, List.of())));
    assertTrue(CircleWords.of("ru").counted("circle.blocking.line", 2).startsWith("2\u00a0человека ничего не будут"));
    assertTrue(CircleWords.of("ru").counted("circle.blocking.line", 5).startsWith("5\u00a0человек ничего не будут"));
    assertTrue(CircleWords.of("ru").counted("circle.blocking.line", 1).startsWith("1\u00a0человек ничего не будет"));
  }

  /** The leaf of [s] with [op] about [intent] (null: any), or null. */
  static Map<String, Object> leaf (Save s, String op, String intent) {
    for (Map<String, Object> l : s.leaves) if (op.equals(l.get("op")) && (intent == null || intent.equals(Dcbor.map(l.get("body"), "body").get("intent")))) return Dcbor.map(l.get("body"), "body");
    return null;
  }

  /**
   * Rule S4: marking a circle Blocked signs "Tell me right away" and every automatic-answer switch off in the same
   * envelope, and ending a block never turns either back on by itself, also for a block signed while they stayed on
   * (before this rule, or by another app). He may turn "Tell me right away" on in the Save that ends it; then it says so.
   */
  @Test public void blockingTurnsUrgentAndAutomaticAnswersOffAndUnblockingNeverBringsThemBack () throws Exception {
    world("automatic");
    String c = DemoCircles.CLOSE;
    final String on = "Tell me right away | On", off = "Tell me right away | Off";
    assertTrue(post(Circles.CHANGES, Save.urgent(log, c, true)) instanceof String);
    assertTrue(log.circleUrgent(c) && log.autoOn(c, "availability") && !log.blocks(c));
    Ticks.Choice was = log.ticks(c);
    // marked Blocked: both go off, whatever "urgent" the caller passes
    Ticks.Choice blocked = Save.formChoice(log, c, false, true, NONE, NONE);
    assertFalse("the form shows it off on Blocked", Save.formUrgent(log, c, false, null, blocked));
    assertFalse("even switched on before Blocked", Save.formUrgent(log, c, false, true, blocked));
    Save mark = Save.circleForm(log, c, false, null, true, blocked, null);
    assertEquals(Boolean.FALSE, leaf(mark, "circle.name", null).get("urgent"));
    assertEquals(Boolean.FALSE, leaf(mark, "auto_switch.set", "availability").get("on"));
    assertTrue(lines(mark).toString(), lines(mark).contains(off) && !lines(mark).contains(on));
    assertTrue(post(Circles.CHANGES, mark) instanceof String);
    assertTrue(log.blocks(c) && !log.circleUrgent(c) && !log.autoOn(c, "availability"));
    // ended, with what it shared before ticked again: both stay off
    Ticks.Choice lifted = Save.formChoice(log, c, false, false, new java.util.LinkedHashMap<>(was.levels), new java.util.LinkedHashMap<>(was.parts));
    assertFalse(Save.formUrgent(log, c, false, null, lifted));
    Save end = Save.circleForm(log, c, false, null, Save.formUrgent(log, c, false, null, lifted), lifted, null);
    assertNull("nothing to switch off", leaf(end, "auto_switch.set", null));
    assertNull(leaf(end, "circle.name", null));
    assertFalse(lines(end).toString(), lines(end).contains(on));

    // a block signed while both stayed on (another app's): ending it signs both off
    world("automatic");
    assertTrue(post(Circles.CHANGES, Save.urgent(log, c, true)) instanceof String);
    assertTrue(post(Circles.CHANGES, Save.policy(c, Circles.policy2(log, c, new Ticks.Choice(null, null, true)))) instanceof String);
    assertTrue(log.blocks(c) && log.circleUrgent(c) && log.autoOn(c, "availability"));
    // opened and nothing touched: Save is there, it only signs urgent off, and the form says so above it (review of #81)
    Ticks.Choice asSigned = Save.formChoice(log, c, false, null, NONE, NONE);
    Save untouched = Save.circleForm(log, c, false, null, Save.formUrgent(log, c, false, null, asSigned), asSigned, null);
    assertEquals(1, untouched.leaves.size());
    assertEquals(Boolean.FALSE, leaf(untouched, "circle.name", null).get("urgent"));
    assertTrue(Save.turnsUrgentOffUnseen(log, c, false, null, asSigned));
    assertFalse("a new circle has nothing signed", Save.turnsUrgentOffUnseen(log, c, true, null, asSigned));
    assertFalse("not Blocked on screen: the switch shows", Save.turnsUrgentOffUnseen(log, c, false, null,
      Save.formChoice(log, c, false, false, new java.util.LinkedHashMap<>(was.levels), new java.util.LinkedHashMap<>(was.parts))));
    for (String lang : new String[] {"en", "ru"}) {
      String said = CircleWords.of(lang).said("circle.urgentOff", "switch", CircleWords.of(lang).said("urgent"));
      assertTrue(lang + ": " + said, said != null && said.contains(CircleWords.of(lang).said("urgent")) && !said.contains("{"));
    }
    lifted = Save.formChoice(log, c, false, false, new java.util.LinkedHashMap<>(was.levels), new java.util.LinkedHashMap<>(was.parts));
    boolean lets = false;
    for (Map<String, Object> b : Ticks.autoBodies(c, lifted, true)) lets |= "availability".equals(b.get("intent")) && Boolean.TRUE.equals(b.get("on"));
    assertTrue("what it shares again lets availability go by itself", lets);
    assertFalse("shown off once the block is switched off", Save.formUrgent(log, c, false, null, lifted));
    end = Save.circleForm(log, c, false, null, Save.formUrgent(log, c, false, null, lifted), lifted, null);
    assertEquals(Boolean.FALSE, leaf(end, "circle.name", null).get("urgent"));
    assertEquals("its switch goes off although the policy lets it go", Boolean.FALSE, leaf(end, "auto_switch.set", "availability").get("on"));
    assertTrue(lines(end).toString(), lines(end).contains(off) && !lines(end).contains(on));
    assertTrue(post(Circles.CHANGES, end) instanceof String);
    assertTrue(!log.blocks(c) && !log.circleUrgent(c) && !log.autoOn(c, "availability"));

    // switched on by him in the Save that ends the block: kept, and the sheet says it is on
    world("automatic");
    assertTrue(post(Circles.CHANGES, Save.urgent(log, c, true)) instanceof String);
    assertTrue(post(Circles.CHANGES, Save.policy(c, Circles.policy2(log, c, new Ticks.Choice(null, null, true)))) instanceof String);
    Ticks.Choice open = Save.formChoice(log, c, false, false, NONE, NONE);
    assertTrue(Save.formUrgent(log, c, false, true, open));
    Save mine = Save.circleForm(log, c, false, null, Save.formUrgent(log, c, false, true, open), open, null);
    assertTrue(lines(mine).toString(), lines(mine).contains(on));
  }

  /** A counted word the server vendored (circle.count, with its {n}) is found as well as the app's own ones. */
  @Test public void countedWordsAreFoundInTheCoreWordsToo () {
    assertEquals("2\u00a0people", CircleWords.of("en").counted("circle.count", 2));
    assertEquals("1\u00a0человек", CircleWords.of("ru").counted("circle.count", 1));
    assertEquals("3\u00a0people get what their circles share again: {people}", CircleWords.of("en").counted("circle.unblocked.line", 3));
    assertEquals("2\u00a0человека снова получают от своих кругов то, чем они делятся: {people}", CircleWords.of("ru").counted("circle.unblocked.line", 2));
    // "ago" in each language's own form for its number (suslik#301 made them counted words)
    long min = 60_000, day = 24 * 60 * min;
    assertEquals("1\u00a0день назад", CircleWords.of("ru").ago(0, day));
    assertEquals("2\u00a0дня назад", CircleWords.of("ru").ago(0, 2 * day));
    assertEquals("5\u00a0дней назад", CircleWords.of("ru").ago(0, 5 * day));
    assertEquals("21\u00a0мин назад", CircleWords.of("ru").ago(0, 21 * min));
    assertEquals("3\u00a0h ago", CircleWords.of("en").ago(0, 3 * 60 * min));
    assertEquals("just now", CircleWords.of("en").ago(0, 1000));
  }

  /**
   * The demo's blocked person with "Share more" remembered (-in-blockwiden, rule U5): Tomas, whom Blocked blocks, has a
   * standing widening, which his page shows held; once no circle blocks him it is his again, as signed.
   */
  @Test public void aBlockedPersonKeepsHisWideningsHeld () throws Exception {
    world("blockwiden");
    String t = DemoCircles.TOMAS;
    assertEquals(List.of(DemoCircles.BLOCKED), log.blockedBy(t));
    assertEquals(1, log.widenings(t).size());
    assertEquals("availability", log.widenings(t).get(0).body().get("intent"));
    // taken off Blocked: still remembered, and no longer held (no circle blocks him)
    assertTrue(post(Circles.CHANGES, Save.members(log, DemoCircles.BLOCKED, List.of())) instanceof String);
    assertEquals(List.of(), log.blockedBy(t));
    assertEquals(1, log.widenings(t).size());
    world("blocking");
    assertEquals(List.of(), log.widenings(t));
  }

  // ------------------------------------------------------------------------------------------ long name lists (rule U7)

  /** A list of names is capped visibly: up to three in full, past that the first two and how many more, never cut silently. */
  @Test public void aLongListOfNamesSaysHowManyMore () {
    CircleWords en = CircleWords.of("en"), ru = CircleWords.of("ru");
    assertEquals("", en.names(List.of()));
    assertEquals("A, B, C", en.names(List.of("A", "B", "C")));
    assertEquals("A, B and 2\u00a0more", en.names(List.of("A", "B", "C", "D")));
    assertEquals("A, B and 5\u00a0more", en.names(List.of("A", "B", "C", "D", "E", "F", "G")));
    assertEquals("A, B и ещё\u00a02", ru.names(List.of("A", "B", "C", "D")));
    assertEquals("A, B и ещё\u00a019", ru.names(java.util.stream.IntStream.range(0, 21).mapToObj(i -> i < 2 ? String.valueOf((char) ('A' + i)) : "x" + i).collect(java.util.stream.Collectors.toList())));
    for (String lang : new String[] {"en", "ru"}) for (long n : new long[] {1, 2, 5, 21}) assertTrue(lang + " " + n, CircleWords.of(lang).counted("people.more", n).contains("{people}"));
  }

  /**
   * On the sheet he signs, everyone a line frees or blocks is named, however many (review of #81): he consents for each
   * of them, and the sheet scrolls. Lists on pages cap theirs (rule U7). Every one of them is on the list it signs.
   */
  @Test public void aSheetNamesEveryoneItFreesOrBlocks () throws Exception {
    world("blocking");
    String b = DemoCircles.BLOCKED;
    List<String> many = new ArrayList<>(), names = new ArrayList<>();
    for (int i = 0; i < 5; i++) {
      String id = "pe_many" + i + "abc";
      assertTrue(post(Circles.CHANGES, Save.newPerson(log, id, "Person " + i, null)) instanceof String);
      many.add(id);
      names.add("Person " + i);
    }
    List<String> all = new ArrayList<>(List.of(DemoCircles.TOMAS));
    all.addAll(many);
    Save on = Save.members(log, b, all);
    assertEquals(List.of(nothing(names.toArray(new String[0]))), blocksStart(on));
    assertEquals(all, Dcbor.map(on.leaves.get(0).get("body"), "body").get("people"));
    assertEquals(List.of(), unblocks(on));
    assertTrue(post(Circles.CHANGES, on) instanceof String);
    Save off = Save.members(log, b, List.of(DemoCircles.TOMAS));
    assertEquals(List.of("No longer Blocked | 5\u00a0people in no circle get nothing, and their questions wait until you choose a circle: " + String.join(", ", names)), unblocks(off));
    // and the circle itself unmarked: all six, Tomas with them
    Save open = Save.circleForm(log, b, false, null, false, Save.formChoice(log, b, false, false, NONE, NONE), null);
    List<String> six = new ArrayList<>(List.of(log.personName(DemoCircles.TOMAS)));
    six.addAll(names);
    String freed = String.join("\n", unblocks(open));
    for (String n : six) assertTrue(freed + " names " + n, freed.contains(n));
    assertTrue(lines(open).toString(), lines(open).stream().noneMatch(l -> l.contains("more")));
  }

}
