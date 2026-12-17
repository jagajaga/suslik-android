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
  final byte[] seed = Proto.unhex(DemoCircles.auditSeedHex());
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
    String sealed = Seal.seal(Seal.pub(Proto.unhex(DemoCircles.auditSeedHex())), "digest", Dcbor.encode(q)), id = "dq_" + kind + seq;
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
    o = open(new Digest.Memory(), question("day-signer", "event", 1, m("v", 1L)));
    assertEquals("a kind a newer server asks: nothing is wrong with it", "[] 0", shown(o) + " " + o.failed);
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
    assertEquals("without this device's audit key", 1, Digest.openAll(log, new JSONArray().put(good), Proto.random(32), new Digest.Memory()).failed);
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
}
