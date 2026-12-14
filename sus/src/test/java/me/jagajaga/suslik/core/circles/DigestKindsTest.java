/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */

package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * From a server's digest the Asks screen shows only the question kinds desk-core builds (calendar, seen, lapsed):
 * a trip, a new event or an unknown kind, each signed and sealed as it should be, renders nothing. The demo's own trip
 * question shows only while the demo answers.
 */
// feature: asks.digest
public class DigestKindsTest {
  static Map<String, Object> m (Object... kv) {
    Map<String, Object> o = new LinkedHashMap<>();
    for (int i = 0; i + 1 < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]);
    return o;
  }

  /** One question as desk-core relays it: signed by the day signer, sealed to the audit key, of [kind]. */
  static JSONObject question (String id, String kind, long seq) throws Exception {
    Map<String, Object> q = m("v", 1L, "kind", kind, "text", "Question " + id, "detail", "",
      "answers", Collections.singletonList(m("id", "yes", "label", "Yes", "change", m("chain", "release", "op", "trip.confirm", "obj", "trip:tr_x", "body", m("trip", "tr_x")))));
    String sealed = Seal.seal(Seal.pub(Proto.unhex(DemoCircles.auditSeedHex())), "digest", Dcbor.encode(q));
    Map<String, Object> item = m("v", 1L, "k", "digest", "id", id, "kind", kind, "seq", seq, "sealed_sha256", Proto.hx(Proto.unb64u(sealed)));
    return new JSONObject().put("id", id).put("from", "day-signer").put("item", Dcbor.toJson(DemoCircles.signedObj("day-signer", "digest", item))).put("sealed", sealed);
  }

  static Map<String, Map<String, Object>> shown (List<String> kinds, boolean demo) throws Exception {
    assertTrue(DemoCircles.setState("ready"));
    CircleLog log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    JSONArray qs = new JSONArray();
    long seq = 100;
    for (String k : kinds) qs.put(question("dq_" + k, k, seq++));
    return Digest.openAll(log, qs, Proto.unhex(DemoCircles.auditSeedHex()), by -> 0L, demo);
  }

  @Test public void aServersTripEventOrUnknownQuestionRendersNothing () throws Exception {
    List<String> kinds = Arrays.asList("calendar", "trip", "seen", "event", "mystery", "lapsed");
    assertEquals(Arrays.asList("dq_calendar", "dq_seen", "dq_lapsed"), new java.util.ArrayList<>(shown(kinds, false).keySet()));
    // the demo's own trip question, only while the demo answers; event and unknown kinds never
    assertEquals(Arrays.asList("dq_calendar", "dq_trip", "dq_seen", "dq_lapsed"), new java.util.ArrayList<>(shown(kinds, true).keySet()));
  }

  @Test public void aSealedKindThatIsNotTheSignedOneRendersNothing () throws Exception {
    Map<String, Object> obj = m("kind", "calendar");
    assertTrue(Digest.shown(obj, m("kind", "calendar"), false));
    assertTrue(!Digest.shown(obj, m("kind", "trip"), true));
    assertTrue(!Digest.shown(m("kind", "trip"), m("kind", "calendar"), true));
    assertTrue(!Digest.shown(obj, m(), false));
  }

  // the Asks screen opens its questions only through Digest.openAll, with the demo flag, and renders only those
  @Test public void theAsksScreenOpensQuestionsThroughTheKindFilter () throws IOException {
    String asks = new String(Files.readAllBytes(Paths.get("../app/src/main/java/me/jagajaga/suslik/circles/SusAsksController.kt")), StandardCharsets.UTF_8);
    String open = asks.substring(asks.indexOf("private fun openQuestions("));
    open = open.substring(0, open.indexOf("\n  }\n"));
    assertTrue(open.contains("Digest.openAll(log, qs, seed, { by -> SusCirclesStore.lastDigestSeq(context(), by) }, SusDemo.isActive)"));
    assertTrue("nothing else opens a question", !open.contains("Digest.open(") && asks.split("Digest\\.open\\(", -1).length == 1);
    assertTrue("the digest card shows what was opened", asks.contains("for ((id, q) in opened)"));
  }
}
