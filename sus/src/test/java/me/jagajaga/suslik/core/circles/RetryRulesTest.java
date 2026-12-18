/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import me.jagajaga.suslik.core.GatewayError;

import org.junit.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * #140's client rules (the circles API, "Refusals of a signed write" and the approvers chain): approver changes and
 * heads.accept are signed at send time and never queued; a refused change is signed again once, never twice: a 422
 * `clock` at the server's time (only a change sent at once), a 409 `heads` at the heads it returned (a queued decision
 * too); and desk-core's own words for clock, ts_order and person_has_asker are shown as they are.
 */
// feature: approvers.manage
public class RetryRulesTest {
  static final Map<String, String> HEADS = heads("a1", "b2", "c3", "d4");

  static Map<String, String> heads (String a, String b, String c, String d) {
    Map<String, String> h = new LinkedHashMap<>();
    h.put("approvers", a);
    h.put("askers", b);
    h.put("release", c);
    h.put("changes", d);
    return h;
  }

  static GatewayError clock () {
    return GatewayError.of(422, "{\"error\": \"Часы на этом устройстве идут неверно.\", \"code\": \"clock\", \"server_time\": 1795620000000}");
  }

  static GatewayError headsRefusal () {
    return GatewayError.of(409, "{\"error\": \"Signed against old heads.\", \"code\": \"heads\", \"heads\": {\"approvers\": \"a1\", \"askers\": \"b2\", "
      + "\"release\": \"c3\", \"changes\": \"d4\"}, \"seqs\": {\"approvers\": 1, \"askers\": 0, \"release\": 4, \"changes\": 2}}");
  }

  @Test public void theRefusalsCarryWhatTheRetryNeeds () {
    GatewayError c = clock();
    assertEquals(422, c.status);
    assertEquals("clock", c.code);
    assertEquals(1795620000000L, c.serverTime);
    GatewayError h = headsRefusal();
    assertEquals("heads", h.code);
    assertEquals(HEADS, h.heads);
    assertTrue("no heads without them", GatewayError.of(409, "{\"error\": \"x\", \"code\": \"heads\"}").heads.isEmpty());
  }

  @Test public void aChangeSentAtOnceIsSignedAgainOnceForItsClock () {
    assertEquals(Circles.Retry.CLOCK, Circles.retry(clock(), true, false, false));
    assertEquals("the second clock refusal is shown", Circles.Retry.NONE, Circles.retry(clock(), true, true, false));
    assertEquals("after a heads retry, still one clock retry", Circles.Retry.CLOCK, Circles.retry(clock(), true, false, true));
    assertEquals("never one from the queue", Circles.Retry.NONE, Circles.retry(clock(), false, false, false));
    assertEquals("not without the server's time", Circles.Retry.NONE,
      Circles.retry(GatewayError.of(422, "{\"error\": \"x\", \"code\": \"clock\"}"), true, false, false));
    assertEquals("ts_order is shown, never retried", Circles.Retry.NONE,
      Circles.retry(GatewayError.of(422, "{\"error\": \"x\", \"code\": \"ts_order\", \"server_time\": 5, \"last_ts\": 9}"), true, false, false));
    assertEquals("another code", Circles.Retry.NONE, Circles.retry(GatewayError.of(422, "{\"error\": \"x\", \"code\": \"bad_cancel\", \"server_time\": 5}"), true, false, false));
    assertEquals(Circles.Retry.NONE, Circles.retry(null, true, false, false));
  }

  @Test public void aChangeSignedAgainstOldHeadsIsSignedAgainOnceAtTheCurrentOnes () {
    assertEquals(Circles.Retry.HEADS, Circles.retry(headsRefusal(), true, false, false));
    assertEquals("a queued decision from before a restore too", Circles.Retry.HEADS, Circles.retry(headsRefusal(), false, false, false));
    assertEquals("once", Circles.Retry.NONE, Circles.retry(headsRefusal(), true, false, true));
    assertEquals("once from the queue", Circles.Retry.NONE, Circles.retry(headsRefusal(), false, false, true));
    assertEquals("a head that is not in its chain names none: shown", Circles.Retry.NONE,
      Circles.retry(GatewayError.of(409, "{\"error\": \"x\", \"code\": \"heads\"}"), true, false, false));
    assertEquals("stale is not heads", Circles.Retry.NONE, Circles.retry(GatewayError.of(409, "{\"error\": \"x\", \"code\": \"stale\", \"heads\": {\"approvers\": \"a\"}}"), true, false, false));
    assertTrue("signed only at heads this phone's replay has", Circles.headsAre(HEADS, heads("a1", "b2", "c3", "d4")));
    assertFalse(Circles.headsAre(HEADS, heads("a1", "b2", "c9", "d4")));
    assertFalse(Circles.headsAre(HEADS, null));
    assertFalse(Circles.headsAre(new LinkedHashMap<>(), new LinkedHashMap<>()));
  }

  @Test public void wrapsForOtherDevicesAreMadeAgainOnce () {
    GatewayError wraps = GatewayError.of(422, "{\"error\": \"The devices changed meanwhile.\", \"code\": \"bad_wraps\"}");
    assertEquals(Circles.Retry.WRAPS, Circles.retry(wraps, true, false, false, false));
    assertEquals("after the other retries too", Circles.Retry.WRAPS, Circles.retry(wraps, true, true, true, false));
    assertEquals("once", Circles.Retry.NONE, Circles.retry(wraps, true, false, false, true));
    assertEquals("only for a change that carries any", Circles.Retry.NONE, Circles.retry(wraps, true, false, false));
    assertEquals("never from the queue", Circles.Retry.NONE, Circles.retry(wraps, false, false, false, false));
    assertEquals("a clock refusal is still the clock's", Circles.Retry.CLOCK, Circles.retry(clock(), true, false, false, false));
    assertEquals("and old heads are still heads", Circles.Retry.HEADS, Circles.retry(headsRefusal(), true, false, false, false));
  }

  @Test public void theClockRetrySignsAtTheServersTime () {
    assertEquals("the server's time plus what passed here since its answer", 1795620000250L, Circles.retryTs(1795620000000L, 1000, 1250));
    assertEquals("never before it", 1795620000000L, Circles.retryTs(1795620000000L, 1000, 900));
  }

  @Test public void aQueuedWriteIsSignedAgainOnceAndKeepsWhatRidesBeside () throws Exception {
    Map<String, Object> leaf = Proto.changeLeaf("release", "asks.decide1", "ak_X", 0, new LinkedHashMap<>());
    Map<String, Object> item = new LinkedHashMap<>();
    item.put("leaf", leaf);
    item.put("index", 0L);
    item.put("path", Arrays.asList());
    Map<String, Object> env = new LinkedHashMap<>();
    env.put("op", "asks.decide1");
    Map<String, Object> signed = new LinkedHashMap<>();
    signed.put("env", env);
    signed.put("leaves", Arrays.asList(item));
    signed.put("sig", "c2ln");
    Map<String, Object> extra = new LinkedHashMap<>();
    extra.put("content", Arrays.asList("row"));
    String body = Circles.body(signed, extra);
    assertEquals(Arrays.asList(leaf), Circles.leavesOf(body));
    assertEquals("asks.decide1", Circles.opOf(body));
    assertEquals(extra, Circles.extraOf(body));

    Circles.Write w = new Circles.Write("POST", "/api/v1/circles/asks/decide", body, "ak_X", "Free on Tuesday.");
    Circles.Write kept = Circles.Write.of(w.needsResign(HEADS).json());
    assertTrue("it waits for its new signature, across a restart", kept.resign());
    assertEquals("with the heads the server named, and what he signed", HEADS, kept.resignAt);
    assertEquals("Free on Tuesday.", kept.shown);
    assertFalse(kept.resigned);
    Circles.Write k2 = Circles.Write.of(kept.resignedAs("{\"new\": 1}").json());
    assertFalse("sent again", k2.resign());
    assertTrue("its one retry is spent, across a restart", k2.resigned);
    assertNotEquals("a new envelope, a new Idempotency-Key", w.idem, k2.idem);
    assertEquals("{\"new\": 1}", k2.body);
    assertEquals("a second heads refusal is shown", Circles.Retry.NONE, Circles.retry(headsRefusal(), false, false, k2.resigned));

    Circles.Write s = Circles.Write.of(OutboxTest.write("stop.all", "stop").needsVersion().json());
    assertTrue("refused at an old version: the same, across a restart", s.stale && s.resign() && !s.staleTried);
    Circles.Write s2 = Circles.Write.of(s.resignedAs(s.body).json());
    assertTrue("and its one retry", s2.staleTried && !s2.stale && !s2.resign());
    assertFalse(s2.retriesStale(OutboxTest.STALE));
  }

  @Test public void headsAcceptIsSignedAtSendAndNeverQueued () {
    Map<String, Object> leaf = new LinkedHashMap<>();
    leaf.put("chain", "release");
    leaf.put("op", Circles.HEADS_ACCEPT);
    List<Map<String, Object>> leaves = Arrays.asList(leaf);
    assertTrue(Circles.signedAtSend(Circles.HEADS_ACCEPT, leaves));
    assertTrue("by its leaf too", Circles.signedAtSend("asks.decide1", leaves));
    assertFalse("a release change is not", Circles.signedAtSend("contours.set", Arrays.asList(Proto.changeLeaf("release", "contours.set", "contours", 0, new LinkedHashMap<>()))));
    String body = "{\"env\": {\"op\": \"heads.accept\"}, \"leaves\": [{\"leaf\": {\"chain\": \"release\", \"op\": \"heads.accept\"}}], \"sig\": \"x\"}";
    OutboxTest.Phone phone = new OutboxTest.Phone();
    assertFalse("never queued", phone.open().add(new Circles.Write("POST", "/api/v1/circles/changes", body, "heads", "")));
    phone.file = "[{\"method\": \"POST\", \"path\": \"/api/v1/circles/changes\", \"body\": " + org.json.JSONObject.quote(body) + ", \"idem\": \"i\"}]";
    Outbox old = phone.open();
    assertEquals("one an older version queued is dropped", 1, old.takeDropped());
    assertEquals(0, old.items().size());
  }

  @Test public void desksOwnWordsAreShownAsTheyAre () {
    assertEquals("Часы на этом устройстве идут неверно.", Circles.refusalWords(clock()));
    assertEquals("This device's clock is behind. Set its time automatically, then try again.", Circles.refusalWords(GatewayError.of(422,
      "{\"error\": \"This device's clock is behind. Set its time automatically, then try again.\", \"code\": \"ts_order\", \"server_time\": 5, \"last_ts\": 9}")));
    assertEquals("This person already has an invite. Re-invite them from their page.", Circles.refusalWords(GatewayError.of(422,
      "{\"error\": \"This person already has an invite. Re-invite them from their page.\", \"code\": \"person_has_asker\"}")));
    assertNull("another code goes the usual way", Circles.refusalWords(GatewayError.of(422, "{\"error\": \"x\", \"code\": \"bad_cancel\"}")));
    assertNull("no words, nothing to show as is", Circles.refusalWords(GatewayError.of(422, "{\"error\": \" \", \"code\": \"clock\", \"server_time\": 5}")));
    assertNull(Circles.refusalWords(null));
  }
}
