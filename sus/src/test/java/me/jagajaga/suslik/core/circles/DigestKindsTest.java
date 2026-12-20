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

import static me.jagajaga.suslik.core.circles.DemoCircles.m;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Which of a digest's questions are shown: each signer's own kinds, the newest about each thing, never one he answered
 * or an older one sent again, in this run or after a restart; and one that does not check out is counted, so the screen
 * says that it is missing. (What a question may sign is the vectors', {@link AppSigningVectorsTest}.)
 */
// feature: asks.digest
public class DigestKindsTest {
  static final String CAL = Proto.hx(Proto.ascii("cal_a")), CAL2 = Proto.hx(Proto.ascii("cal_b"));
  final List<byte[]> seed = DemoCircles.auditSeeds();
  CircleLog log;

  @Before public void world () throws Exception {
    log = AppSigningVectorsTest.world();
  }

  static Map<String, Object> answer (String chain, String op, String obj, Map<String, Object> body) {
    return m("id", "a", "label", "Yes", "change", m("chain", chain, "op", op, "obj", obj, "body", body));
  }

  static Map<String, Object> calendar (String hash, String name) {
    return m("v", 1L, "kind", "calendar", "text", "Is this your calendar? " + name, "detail", "", "name", name,
      "answers", Collections.singletonList(answer("changes", "calendar.classify", "calendar:" + hash, m("calendar", hash, "class", "mine"))));
  }

  static Map<String, Object> seen () {
    return m("v", 1L, "kind", "seen", "text", "Changes: 0", "detail", "", "entries", Collections.emptyList(),
      "answers", Collections.singletonList(answer("changes", "calendar.seen", "seen", m("items", Collections.emptyList()))));
  }

  static Map<String, Object> lapsed () {
    return m("v", 1L, "kind", "lapsed", "text", "A quote stopped", "detail", "", "answers", Collections.singletonList(
      answer("release", "quote.mark", "quote:edge:1", m("key", "edge:1", "sha256", null, "contours", Collections.emptyList(), "receivers", m("circles", Collections.emptyList(), "people", Collections.emptyList())))));
  }

  /** One question as desk-core relays it: signed by [by], sealed to the audit key. */
  static JSONObject question (String by, String kind, long seq, Map<String, Object> q) throws Exception {
    String sealed = Seal.seal(Seal.pub(DemoCircles.auditSeeds().get(0)), "digest", Dcbor.encode(q)), id = "dq_" + kind + seq;
    Map<String, Object> item = m("v", 1L, "k", "digest", "id", id, "kind", kind, "seq", seq, "sealed_sha256", Proto.hx(Proto.ascii(sealed)));
    return new JSONObject().put("id", id).put("item", Dcbor.toJson(DemoCircles.signedObj(by, "digest", item))).put("sealed", sealed);
  }

  Digest.Opened open (Digest.Memory memory, JSONObject... qs) {
    return Digest.openAll(log, new JSONArray(Arrays.asList(qs)), seed, memory);
  }

  static List<String> shown (Digest.Opened o) {
    List<String> out = new ArrayList<>();
    for (Digest.Question q : o.questions) out.add(q.kind + " " + q.seq);
    return out;
  }

  @Test public void eachSignerAsksItsOwnKinds () throws Exception {
    Digest.Opened o = open(new Digest.Memory(), question("day-signer", "calendar", 1, calendar(CAL, "Rowing")), question("day-signer", "seen", 2, seen()), question("desk-export", "lapsed", 1, lapsed()));
    assertEquals(Arrays.asList("calendar 1", "seen 2", "lapsed 1"), shown(o));
    assertEquals(0, o.failed);
    o = open(new Digest.Memory(), question("desk-export", "seen", 1, seen()), question("day-signer", "lapsed", 1, lapsed()), question("desk-gate", "seen", 3, seen()));
    assertEquals("another component's kind is not a question, and is said", "[] 3", shown(o) + " " + o.failed);
    o = open(new Digest.Memory(), question("day-signer", "calendar", 1, seen()));
    assertEquals("another kind sealed than signed", "[] 1", shown(o) + " " + o.failed);
    Map<String, Object> lies = calendar(CAL, "Rowing");
    lies.put("kind", "seen");
    o = open(new Digest.Memory(), question("day-signer", "calendar", 1, lies));
    assertEquals("the sealed question calls itself another kind", "[] 1", shown(o) + " " + o.failed);
    o = open(new Digest.Memory(), question("day-signer", "event", 1, m("v", 1L)));
    assertEquals("a kind a newer server asks: nothing is wrong with it", "[] 0", shown(o) + " " + o.failed);
  }

  /**
   * The Questions tab asks the digest's "Calendar changes since you last looked" (an automatic answer falls back while
   * any is unseen) and the lapsed quote, which no other screen shows; "Is this your calendar?" stays off it (design 07)
   * but is still opened, so Settings may sort that calendar under the name it was asked about (review of #65).
   */
  @Test public void theQuestionsTabAsksOfCalendarChangesAndLapsedQuotes () throws Exception {
    Digest.Memory memory = new Digest.Memory();
    Digest.Opened o = open(memory, question("day-signer", "calendar", 1, calendar(CAL, "Rowing")), question("day-signer", "seen", 2, seen()), question("desk-export", "lapsed", 1, lapsed()));
    List<String> tab = new ArrayList<>();
    for (Digest.Question q : Digest.onTheTab(o)) tab.add(q.kind + " " + q.seq);
    assertEquals(Arrays.asList("seen 2", "lapsed 1"), tab);
    assertEquals("the calendar's name is kept for Settings", "Rowing", memory.calendar(CAL));
    // the demo's own: its changes, each with its line, and the one answer, "Seen all"
    DemoCircles.setState("ready");
    CircleLog demo = new CircleLog(DemoCircles.fingerprint());
    demo.merge(AsksFlowTest.get(Circles.LOGS));
    List<Digest.Question> shown = Digest.onTheTab(Digest.openAll(demo, AsksFlowTest.get(Circles.DIGEST).getJSONArray("questions"), seed, new Digest.Memory()));
    assertEquals(1, shown.size());
    Digest.Question q = shown.get(0);
    assertEquals("seen", q.kind);
    assertEquals(3, q.entries.size());
    assertEquals("one answer, which signs that he saw them", 1, q.answers.size());
    assertEquals("calendar.seen", q.answers.get(0).op);
  }

  @Test public void anOldQuestionNeverComesBack () throws Exception {
    Digest.Memory memory = new Digest.Memory();
    JSONObject old = question("day-signer", "calendar", 4, calendar(CAL, "Rowing")), now = question("day-signer", "calendar", 6, calendar(CAL, "Rowing")),
      other = question("day-signer", "calendar", 5, calendar(CAL2, "Chess"));
    assertEquals(Collections.singletonList("calendar 4"), shown(open(memory, old)));
    assertEquals("shown again until it is answered", Collections.singletonList("calendar 4"), shown(open(memory, old)));
    assertEquals("the newest about one calendar", Arrays.asList("calendar 5", "calendar 6"), shown(open(memory, old, other, now)));
    assertEquals("sent alone later: older than one seen", "[] 0", shown(open(memory, old)) + " " + open(memory, old).failed);
    memory.answer("calendar:" + CAL, 6);
    assertEquals("answered", Collections.singletonList("calendar 5"), shown(open(memory, old, now, other)));
    Digest.Memory kept = Digest.Memory.parse(memory.toJson());
    assertEquals("after a restart too", Collections.singletonList("calendar 5"), shown(open(kept, old, now, other)));
    assertEquals("a newer one is a new question", Arrays.asList("calendar 5", "calendar 7"), shown(open(kept, now, other, question("day-signer", "calendar", 7, calendar(CAL, "Rowing")))));
    assertTrue("a broken copy starts over", Digest.Memory.parse("{").fresh(open(new Digest.Memory(), old).questions.get(0)));
  }

  @Test public void aRefusedAnswerIsAskedAgain () throws Exception {
    Digest.Memory memory = new Digest.Memory();
    JSONObject q = question("day-signer", "seen", 4, seen());
    Digest.Question read = open(memory, q).questions.get(0);
    memory.answer(read.topic, read.seq);
    assertTrue(open(memory, q).questions.isEmpty());
    Digest.refused(memory, "pe_1");
    Digest.refused(memory, "digest:x:seen");
    Digest.refused(memory, "digest:3:seen");
    assertTrue("another write's refusal", open(memory, q).questions.isEmpty());
    Digest.refused(memory, Digest.about(read));
    assertEquals(1, open(memory, q).questions.size());
  }

  @Test public void oneThatDoesNotCheckOutIsCounted () throws Exception {
    JSONObject good = question("day-signer", "calendar", 1, calendar(CAL, "Rowing")), seen = question("day-signer", "seen", 2, seen());
    JSONObject swapped = new JSONObject(seen.toString()).put("sealed", good.getString("sealed")), noItem = new JSONObject().put("id", "x");
    JSONObject forged = new JSONObject(seen.toString());
    forged.getJSONObject("item").getJSONObject("obj").put("seq", 9);
    Digest.Memory memory = new Digest.Memory();
    Digest.Opened o = open(memory, good, swapped, forged, noItem);
    assertEquals(Collections.singletonList("calendar 1"), shown(o));
    assertEquals(3, o.failed);
    assertTrue("a forged one leaves no trace that would hide the real one", shown(open(memory, seen)).contains("seen 2"));
    assertEquals("without this device's audit key", 1, Digest.openAll(log, new JSONArray().put(good), Collections.singletonList(Proto.random(32)), new Digest.Memory()).failed);
    // the log not read yet: not known, so nothing is said to be wrong
    assertEquals(0, Digest.openAll(new CircleLog(log.pinned), new JSONArray().put(good), seed, new Digest.Memory()).failed);
  }

  @Test public void aCalendarKeepsTheNameItWasAskedUnder () throws Exception {
    Digest.Memory memory = new Digest.Memory();
    open(memory, question("day-signer", "calendar", 1, calendar(CAL, "Rowing")));
    assertEquals("Rowing", Digest.Memory.parse(memory.toJson()).calendar(CAL));
    assertNull(memory.calendar(CAL2));
    assertFalse("not from one that failed", openedForged(memory));
  }

  private boolean openedForged (Digest.Memory memory) throws Exception {
    JSONObject q = question("desk-export", "calendar", 9, calendar(CAL2, "Chess"));
    open(memory, q);
    return memory.calendar(CAL2) != null;
  }

  /** The demo's forged world (the captures): one question fails, the other is still asked. */
  @Test public void theForgedWorldHasOneQuestionThatFails () throws Exception {
    assertEquals(true, DemoCircles.setState("forged"));
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    Digest.Opened o = Digest.openAll(log, AsksFlowTest.get(Circles.DIGEST).getJSONArray("questions"), seed, new Digest.Memory());
    DemoCircles.setState("ready");
    assertEquals("[seen 9] 1", shown(o) + " " + o.failed);
  }

  /** One new event under [title], as "Seen all" asks about it. */
  static Map<String, Object> seen (String title) {
    java.util.List<Object> item = Arrays.asList("ev_1", "2027-01-05T10:00:00Z", Proto.hx(Proto.ascii("ev_1")));
    return m("v", 1L, "kind", "seen", "text", "Changes: 1", "detail", "", "entries",
      Collections.singletonList(m("item", item, "kind", "new", "label", "New", "date", "11 Jan", "time", "10:00", "title", title)),
      "answers", Collections.singletonList(answer("changes", "calendar.seen", "seen", m("items", Collections.singletonList(item)))));
  }

  @Test public void aTitleIsCountedInCharactersNotInHalves () throws Exception {
    String rocket = new String(Character.toChars(0x1f680));
    Digest.Opened o = open(new Digest.Memory(), question("day-signer", "seen", 1, seen(rocket.repeat(200))));
    assertEquals("200 emoji fit", "[seen 1] 0", shown(o) + " " + o.failed);
    o = open(new Digest.Memory(), question("day-signer", "seen", 1, seen(rocket.repeat(201))));
    assertEquals("201 do not", "[] 1", shown(o) + " " + o.failed);
  }

  /** A component's signature counts only as its own: another's valid one, under either name, is refused. */
  @Test public void aSignatureIsItsOwnComponentsOnly () throws Exception {
    JSONObject card = AsksFlowTest.get(Circles.ASKS).getJSONArray("cards").getJSONObject(0);
    assertEquals(AskCard.Failure.NONE, AskCard.verify(card, log, new AsksFlowTest().keys(), System.currentTimeMillis(), "2027-01-11").failure);
    Map<String, Object> obj = AskCard.map(Dcbor.map(Dcbor.fromJsonValue(card.getJSONObject("card")), "card").get("obj"));
    Map<String, Object> verdict = DemoCircles.heldVerdict("Text");
    String sha = (String) verdict.get("body_sha256");
    assertEquals(verdict, AskCard.verdict(log, DemoCircles.signedObj("draft-check", "verdict", verdict), sha));
    Map<String, Object> renamed = new java.util.LinkedHashMap<>(DemoCircles.signedObj("draft-check", "verdict", verdict));
    renamed.put("by", "desk-gate");
    assertEquals("draft-check's own, called another's", null, AskCard.verdict(log, renamed, sha));
    for (String other : new String[] {"desk-gate", "day-signer", "desk-export"}) for (String as : new String[] {other, "desk-core", "draft-check"}) {
      JSONObject c = new JSONObject(card.toString());
      Map<String, Object> signed = new java.util.LinkedHashMap<>(DemoCircles.signedObj(other, "card", obj));
      signed.put("by", as);
      c.put("card", Dcbor.toJson(signed));
      assertEquals(other + " as " + as, AskCard.Failure.CARD_SIGNATURE, AskCard.verify(c, log, new AsksFlowTest().keys(), System.currentTimeMillis(), "2027-01-11").failure);
      signed = new java.util.LinkedHashMap<>(DemoCircles.signedObj(other, "verdict", verdict));
      signed.put("by", as);
      assertEquals(other + " as " + as, null, AskCard.verdict(log, signed, sha));
    }
  }
}
