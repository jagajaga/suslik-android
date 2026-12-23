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
import static org.junit.Assert.fail;

/**
 * Which of a digest's questions are shown: each signer's own kinds, the newest about each thing, never one he answered
 * or an older one sent again, in this run or after a restart; and one that does not check out is counted, so the screen
 * says that it is missing. The day signer's calendar questions are gone with calendar answers: left out, and nothing
 * is said to be wrong. (What a question may sign is the vectors', {@link AppSigningVectorsTest}.)
 */
// feature: asks.digest
public class DigestKindsTest {
  final List<byte[]> seed = DemoCircles.auditSeeds();
  CircleLog log;

  @Before public void world () throws Exception {
    log = AppSigningVectorsTest.world();
  }

  static Map<String, Object> answer (String chain, String op, String obj, Map<String, Object> body) {
    return m("id", "a", "label", "Yes", "change", m("chain", chain, "op", op, "obj", obj, "body", body));
  }

  /** The day signer's "Seen all", as servers before calendar answers were gone asked it. */
  static Map<String, Object> seen () {
    return m("v", 1L, "kind", "seen", "text", "Changes: 0", "detail", "", "entries", Collections.emptyList(),
      "answers", Collections.singletonList(answer("changes", "calendar.seen", "seen", m("items", Collections.emptyList()))));
  }

  /** desk-export's lapsed quote of fact [key]. */
  static Map<String, Object> lapsed (String key) {
    return m("v", 1L, "kind", "lapsed", "text", "A quote stopped", "detail", "", "answers", Collections.singletonList(
      answer("release", "quote.mark", "quote:" + key, m("key", key, "sha256", null, "contours", Collections.emptyList(), "receivers", m("circles", Collections.emptyList(), "people", Collections.emptyList())))));
  }

  static Map<String, Object> lapsed () {
    return lapsed("edge:1");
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
    Digest.Opened o = open(new Digest.Memory(), question("desk-export", "lapsed", 1, lapsed()));
    assertEquals("[lapsed 1] 0", shown(o) + " " + o.failed);
    o = open(new Digest.Memory(), question("day-signer", "lapsed", 1, lapsed()), question("desk-gate", "lapsed", 3, lapsed()));
    assertEquals("another component's kind is not a question, and is said", "[] 2", shown(o) + " " + o.failed);
    Map<String, Object> lies = lapsed();
    lies.put("kind", "seen");
    o = open(new Digest.Memory(), question("desk-export", "lapsed", 1, lies));
    assertEquals("the sealed question calls itself another kind", "[] 1", shown(o) + " " + o.failed);
    o = open(new Digest.Memory(), question("desk-export", "event", 1, m("v", 1L)));
    assertEquals("a kind a newer server asks: nothing is wrong with it", "[] 0", shown(o) + " " + o.failed);
  }

  /** "Is this your calendar?" and "Seen all" from a server that still asks them: never shown, and nothing is wrong. */
  @Test public void calendarQuestionsAreLeftOut () throws Exception {
    Map<String, Object> calendar = m("v", 1L, "kind", "calendar", "text", "Is this your calendar? Rowing", "detail", "", "name", "Rowing",
      "answers", Collections.singletonList(answer("changes", "calendar.classify", "calendar:" + Proto.hx(Proto.ascii("cal_a")), m("calendar", Proto.hx(Proto.ascii("cal_a")), "class", "mine"))));
    Digest.Opened o = open(new Digest.Memory(), question("day-signer", "calendar", 1, calendar), question("day-signer", "seen", 2, seen()), question("desk-export", "lapsed", 1, lapsed()));
    assertEquals("[lapsed 1] 0", shown(o) + " " + o.failed);
    try {
      Digest.read(DemoCircles.m("by", "day-signer", "obj", DemoCircles.m("id", "dq_1", "kind", "seen", "seq", 2L)), seen());
      fail("a calendar question read");
    } catch (ProtoException expected) {
      // the day signer asks nothing any more
    }
    // the demo asks none
    DemoCircles.setState("ready");
    CircleLog demo = new CircleLog(DemoCircles.fingerprint());
    demo.merge(AsksFlowTest.get(Circles.LOGS));
    assertEquals(0, AsksFlowTest.get(Circles.DIGEST).getJSONArray("questions").length());
  }

  @Test public void anOldQuestionNeverComesBack () throws Exception {
    Digest.Memory memory = new Digest.Memory();
    JSONObject old = question("desk-export", "lapsed", 4, lapsed("edge:1")), now = question("desk-export", "lapsed", 6, lapsed("edge:1")),
      other = question("desk-export", "lapsed", 5, lapsed("edge:2"));
    assertEquals(Collections.singletonList("lapsed 4"), shown(open(memory, old)));
    assertEquals("shown again until it is answered", Collections.singletonList("lapsed 4"), shown(open(memory, old)));
    assertEquals("the newest about one mark", Arrays.asList("lapsed 5", "lapsed 6"), shown(open(memory, old, other, now)));
    assertEquals("sent alone later: older than one seen", "[] 0", shown(open(memory, old)) + " " + open(memory, old).failed);
    memory.answer("quote:edge:1", 6);
    assertEquals("answered", Collections.singletonList("lapsed 5"), shown(open(memory, old, now, other)));
    Digest.Memory kept = Digest.Memory.parse(memory.toJson());
    assertEquals("after a restart too", Collections.singletonList("lapsed 5"), shown(open(kept, old, now, other)));
    assertEquals("a newer one is a new question", Arrays.asList("lapsed 5", "lapsed 7"), shown(open(kept, now, other, question("desk-export", "lapsed", 7, lapsed("edge:1")))));
    assertTrue("a broken copy starts over", Digest.Memory.parse("{").fresh(open(new Digest.Memory(), old).questions.get(0)));
    assertTrue("a copy kept before calendar answers were gone still reads", Digest.Memory.parse("{\"seen\":{},\"answered\":{\"quote:edge:1\":6},\"calendars\":{\"ab\":\"Rowing\"}}")
      .fresh(open(new Digest.Memory(), other).questions.get(0)));
  }

  @Test public void aRefusedAnswerIsAskedAgain () throws Exception {
    Digest.Memory memory = new Digest.Memory();
    JSONObject q = question("desk-export", "lapsed", 4, lapsed());
    Digest.Question read = open(memory, q).questions.get(0);
    memory.answer(read.topic, read.seq);
    assertTrue(open(memory, q).questions.isEmpty());
    Digest.refused(memory, "pe_1");
    Digest.refused(memory, "digest:x:quote:edge:1");
    Digest.refused(memory, "digest:3:quote:edge:1");
    assertTrue("another write's refusal", open(memory, q).questions.isEmpty());
    Digest.refused(memory, Digest.about(read));
    assertEquals(1, open(memory, q).questions.size());
  }

  @Test public void oneThatDoesNotCheckOutIsCounted () throws Exception {
    JSONObject good = question("desk-export", "lapsed", 1, lapsed("edge:1")), next = question("desk-export", "lapsed", 2, lapsed("edge:2"));
    JSONObject swapped = new JSONObject(next.toString()).put("sealed", good.getString("sealed")), noItem = new JSONObject().put("id", "x");
    JSONObject forged = new JSONObject(next.toString());
    forged.getJSONObject("item").getJSONObject("obj").put("seq", 9);
    Digest.Memory memory = new Digest.Memory();
    Digest.Opened o = open(memory, good, swapped, forged, noItem);
    assertEquals(Collections.singletonList("lapsed 1"), shown(o));
    assertEquals(3, o.failed);
    assertTrue("a forged one leaves no trace that would hide the real one", shown(open(memory, next)).contains("lapsed 2"));
    assertEquals("without this device's audit key", 1, Digest.openAll(log, new JSONArray().put(good), Collections.singletonList(Proto.random(32)), new Digest.Memory()).failed);
    // the log not read yet: not known, so nothing is said to be wrong
    assertEquals(0, Digest.openAll(new CircleLog(log.pinned), new JSONArray().put(good), seed, new Digest.Memory()).failed);
  }

  /** A component's signature counts only as its own: another's valid one, under either name, is refused. */
  @Test public void aSignatureIsItsOwnComponentsOnly () throws Exception {
    JSONObject card = AsksFlowTest.get(Circles.ASKS).getJSONArray("cards").getJSONObject(0);
    assertEquals(AskCard.Failure.NONE, AskCard.verify(card, log, new AsksFlowTest().keys(), System.currentTimeMillis(), "2027-01-11").failure);
    Map<String, Object> obj = AskCard.map(Dcbor.map(Dcbor.fromJsonValue(card.getJSONObject("card")), "card").get("obj"));
    for (String other : new String[] {"desk-gate", "day-signer", "desk-export"}) for (String as : new String[] {other, "desk-core", "draft-check"}) {
      JSONObject c = new JSONObject(card.toString());
      Map<String, Object> signed = new java.util.LinkedHashMap<>(DemoCircles.signedObj(other, "card", obj));
      signed.put("by", as);
      c.put("card", Dcbor.toJson(signed));
      assertEquals(other + " as " + as, AskCard.Failure.CARD_SIGNATURE, AskCard.verify(c, log, new AsksFlowTest().keys(), System.currentTimeMillis(), "2027-01-11").failure);
    }
  }
}
