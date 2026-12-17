/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.security.PrivateKey;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The rules a card, an assertion and a log must pass, one case each, against the demo front desk: a card whose
 * question hash is not its ask's, an assertion from a passkey the askers chain never recorded or that skipped user
 * verification or that another key signed, the ready rules (an unconfirmed device, a quote without quotes_auto), the
 * sender leaf naming its page leaf, and the chains (a record that does not follow the one before it, a key used against
 * an approvers head older than the key, the head-behind alarm, a genesis this device did not pin).
 */
// feature: asks.list, asks.decide, logs.verify
public class CardRulesTest {
  CircleLog log;
  final String today = new SimpleDateFormat("yyyy-MM-dd").format(new Date());

  @Before public void world () throws Exception {
    DemoCircles.setState("ready");
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
  }

  AskCard.Keys keys (List<String> extra) throws Exception {
    AsksFlowTest t = new AsksFlowTest();
    AskCard.Keys k = t.keys();
    return new AskCard.Keys() {
      @Override public String askerHost () {
        return k.askerHost();
      }

      @Override public List<String> credPubs (String asker) {
        List<String> out = new ArrayList<>(k.credPubs(asker));
        if (extra != null) out.addAll(extra);
        return out;
      }
    };
  }

  static JSONObject item (String ask) throws Exception {
    JSONArray a = AsksFlowTest.get(Circles.ASKS).getJSONArray("cards");
    for (int i = 0; i < a.length(); i++) {
      JSONObject it = a.getJSONObject(i);
      if (ask.equals(it.getJSONObject("card").getJSONObject("obj").getString("ask"))) return it;
    }
    throw new AssertionError(ask);
  }

  static Map<String, Object> obj (JSONObject item) {
    return new LinkedHashMap<>(Dcbor.map(Dcbor.fromJsonValue(item.getJSONObject("card").getJSONObject("obj")), "card"));
  }

  /** The item with [card] as desk-core signed it (desk-core holds its key: only the rules below the signature are left). */
  static JSONObject resigned (JSONObject item, Map<String, Object> card) throws Exception {
    JSONObject out = new JSONObject(item.toString());
    out.put("card", Dcbor.toJson(DemoCircles.signedObj("desk-core", "card", card)));
    out.put("card_sha256", Proto.dhash(card));
    return out;
  }

  AskCard verify (JSONObject item, List<String> extraCreds) throws Exception {
    return AskCard.verify(item, log, keys(extraCreds), System.currentTimeMillis(), today);
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> sub (Map<String, Object> m, String k) {
    Map<String, Object> c = new LinkedHashMap<>((Map<String, Object>) m.get(k));
    m.put(k, c);
    return c;
  }

  // ------------------------------------------------------------------------------------------ cards

  // ------------------------------------------------------------------------------------------ held checks (spec #94)

  /** A card whose draft check came back held is not ready, not in "Send N ready", and has no one-tap Send. */
  @Test public void aHeldCardIsNeverReadyNorSentInOneTap () throws Exception {
    AskCard plain = verify(item("ak_DANAAVAIL00000001"), null);
    assertTrue(plain.ready);
    assertTrue(plain.sendableInOneTap(System.currentTimeMillis()));
    assertTrue(DemoCircles.setState("held"));
    AskCard held = verify(item("ak_DANAAVAIL00000001"), null);
    assertTrue(held.ok());
    assertTrue(held.held());
    assertFalse(held.ready);
    assertEquals("check_held", held.readyCode);
    assertFalse(held.sendableInOneTap(System.currentTimeMillis()));
  }

  /** A batch (asks.decide) is plain sends: a change leaf, an owner body, a body with its check, or second refuse it. */
  @Test public void aBatchNeverCarriesAChangeLeafAnOwnerBodyOrASecondStep () throws Exception {
    String ha = log.heads().get("approvers");
    AskCard dana = verify(item("ak_DANAAVAIL00000001"), null), tomas = verify(item("ak_TOMASWHERE000002"), null);
    List<Map<String, Object>> one = dana.leaves(new AskCard.Send(), ha, System.currentTimeMillis());
    assertEquals(Circles.DECIDE1, Circles.decideOp(one));
    // both ops sign under "suslik-decide-v1"
    assertTrue(Arrays.equals(Proto.LABEL_DECIDE, Proto.labelFor(Circles.DECIDE1)));
    assertTrue(Arrays.equals(Proto.LABEL_DECIDE, Proto.labelFor(Circles.DECIDE)));
    List<Map<String, Object>> two = new ArrayList<>(one);
    two.addAll(tomas.leaves(new AskCard.Send(), ha, System.currentTimeMillis()));
    assertEquals(Circles.DECIDE, Circles.decideOp(two));
    // each of these refuses the batch on its own
    List<java.util.function.Consumer<List<Map<String, Object>>>> spoil = new ArrayList<>();
    spoil.add(l -> l.add(Circles.stopAll(log)));
    spoil.add(l -> l.add(Circles.textLeaf(AskCard.textSha("x"))));
    spoil.add(l -> l.get(1).put("kind", "owner"));
    spoil.add(l -> l.get(1).put("body", Collections.singletonMap("text", "x")));
    spoil.add(l -> l.get(1).put("check", "00"));
    spoil.add(l -> l.get(1).put("second", true));
    for (java.util.function.Consumer<List<Map<String, Object>>> sp : spoil) {
      List<Map<String, Object>> bad = new ArrayList<>();
      for (Map<String, Object> leaf : two) bad.add(new LinkedHashMap<>(leaf));
      sp.accept(bad);
      assertFalse(Circles.batchable(bad));
      try {
        Circles.decideOp(bad);
        fail("a batch carried " + bad);
      } catch (ProtoException expected) { /* refused */ }
    }
  }

  /** second: true is set only by confirming a held verdict whose reason its screen showed, for that very check. */
  @Test public void secondIsSetOnlyAfterTheHeldReasonWasShown () throws Exception {
    AskCard dana = verify(item("ak_DANAAVAIL00000001"), null);
    Map<String, Object> verdict = DemoCircles.heldVerdict(DemoCircles.HELD_TEXT);
    AskCard.Send s = new AskCard.Send();
    s.kind = "owner";
    s.ownerText = DemoCircles.HELD_TEXT;
    s.check = AskCard.checkSha(verdict);
    AskCard.Held held = AskCard.Held.open(verdict, DemoCircles.auditSeeds());
    assertEquals(Collections.singletonList("Ines Ortega"), held.names());
    assertEquals(Collections.singletonList("ct_fa2lk6xe"), held.contours());
    try {
      s.confirmHeld(held);
      fail("confirmed before the reason was shown");
    } catch (IllegalStateException expected) { /* refused */ }
    assertFalse(s.second());
    assertFalse(dana.leaves(s, log.heads().get("approvers"), System.currentTimeMillis()).get(1).containsKey("second"));
    AskCard.Held unread = AskCard.Held.open(verdict, Collections.emptyList());
    unread.shown();
    assertFalse("a reason this device cannot read was not shown", unread.wasShown());
    assertTrue("what draft-check hid is a reason too", new AskCard.Held(verdict, DemoCircles.m("hidden", 2L)).readable());
    assertFalse(new AskCard.Held(verdict, DemoCircles.m("hidden", 0L)).readable());
    held.shown();
    // another check's confirmation, or a verdict that was not held, confirms nothing
    AskCard.Send other = new AskCard.Send();
    other.kind = "owner";
    other.check = "00";
    try {
      other.confirmHeld(held);
      fail("confirmed another check");
    } catch (IllegalStateException expected) { /* refused */ }
    Map<String, Object> proceed = new LinkedHashMap<>(verdict);
    proceed.put("class", "proceed");
    AskCard.Held notHeld = new AskCard.Held(proceed, null);
    notHeld.shown();
    AskCard.Send p = new AskCard.Send();
    p.check = AskCard.checkSha(proceed);
    try {
      p.confirmHeld(notHeld);
      fail("confirmed a proceed verdict");
    } catch (IllegalStateException expected) { /* refused */ }
    s.confirmHeld(held);
    assertTrue(s.second());
    List<Map<String, Object>> leaves = dana.leaves(s, log.heads().get("approvers"), System.currentTimeMillis());
    assertEquals(Boolean.TRUE, leaves.get(1).get("second"));
    assertEquals(Circles.DECIDE1, Circles.decideOp(leaves));
  }


  @Test public void aQuestionHashThatIsNotTheAsksIsRefused () throws Exception {
    JSONObject it = item("ak_DANAAVAIL00000001");
    Map<String, Object> card = obj(it);
    Map<String, Object> q = sub(card, "question");
    Map<String, Object> other = new LinkedHashMap<>(Dcbor.map(q.get("ask"), "ask"));
    other.put("text", "Something else entirely?");
    q.put("ask_sha256", Proto.askSha256(other));
    assertEquals(AskCard.Failure.QUESTION, verify(resigned(it, card), null).failure);
  }

  @Test public void anAssertionFromAPasskeyTheChainNeverRecordedIsRefused () throws Exception {
    JSONObject it = item("ak_DANAAVAIL00000001");
    Map<String, Object> card = obj(it);
    Map<String, Object> q = sub(card, "question");
    long ts = (Long) Dcbor.map(q.get("assertion"), "a").get("ts");
    byte[] sc = Enrolment.newScalar();
    PrivateKey stranger = Proto.privFromScalar(sc);
    String strangerPub = Proto.pubOfScalar(sc);
    q.put("assertion", Assertion.make(stranger, Dcbor.map(q.get("ask"), "ask"), DemoCircles.HOST, Proto.b64u(Proto.random(16)), ts));
    AskCard c = verify(resigned(it, card), Collections.singletonList(strangerPub));
    assertEquals(AskCard.Failure.ASSERTION, c.failure);
  }

  // ------------------------------------------------------------------------------------------ suspended askers (§8.4)

  /** A question that came while its person is on hold or over budget: desk-core has it read by nobody, so no part says why. */
  @Test public void aQuestionThatCameHeldSaysSoAndCanBeReleased () throws Exception {
    assertTrue(DemoCircles.setState("hold"));
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    long now = System.currentTimeMillis();
    String[][] held = {{"ak_DANAAVAIL00000001", "hold"}, {"ak_TOMASWHERE000002", "over_budget"}};
    for (String[] x : held) {
      AskCard c = verify(item(x[0]), null);
      assertTrue(c.failure + " " + c.failureDetail, c.ok() && c.open());
      assertTrue("as desk-core signs it", c.parts().isEmpty() && !c.hasBody());
      assertEquals(x[1], c.readyCode);
      assertEquals(DigestGroups.HELD, DigestGroups.group(c.readyCode));
      assertFalse(c.ready || c.sendableInOneTap(now) || c.goesTogether(now));
      assertTrue(c.holdToRelease());
      for (String lang : new String[] {"en", "ru"}) assertNotEquals(CircleWords.of(lang).get("ready.no_draft"), CircleWords.of(lang).ready(c.readyCode, "Dana"));
      // once answered there is nothing left to release on it
      assertFalse(verify(item(x[0]).put("decided", new JSONObject().put("state", "queued")), null).holdToRelease());
    }
    assertEquals("On hold: many questions in a short time", CircleWords.of("en").ready(verify(item(held[0][0]), null), "Dana"));
    assertEquals("Задержано: много вопросов за короткое время", CircleWords.of("ru").ready(verify(item(held[0][0]), null), "Dana"));
    for (String lang : new String[] {"en", "ru"})
      assertEquals("over budget keeps its own words", CircleWords.of(lang).get("ready.over_budget"), CircleWords.of(lang).ready(verify(item(held[1][0]), null), "Tomas"));
    // released, each is read and drafted; the other person's stays held
    AskCard dana = verify(item(held[0][0]), null);
    assertEquals("only the one who is on hold", Collections.singletonList(dana.person()), heldPeople());
    JSONArray more = DemoCircles.asksAnswer(false).getJSONArray("collapsed");
    assertEquals(1, more.length());
    assertEquals(dana.person(), more.getJSONObject(0).getString("person"));
    assertEquals("{person} sent 2 more", more.getJSONObject(0).getString("line"));
    assertEquals("late", DemoCircles.stateAnswer().getJSONArray("jobs").getJSONObject(0).getString("state"));
    Save s = Save.releaseHold(log, dana.ask(), dana.person());
    AsksFlowTest t = new AsksFlowTest();
    t.log = log;
    Object r = AsksFlowTest.post(s.method, s.path, Circles.body(t.sign("hold.lift", s.leaves, 700), s.extra()));
    assertTrue(String.valueOf(r), r instanceof String);
    assertEquals("[\"" + held[0][0] + "\"]", new JSONObject((String) r).getJSONArray("released").toString());
    AskCard free = verify(item(held[0][0]), null);
    assertTrue(free.hasBody() && !free.holdToRelease());
    assertNotEquals("hold", free.readyCode);
    assertEquals(Collections.emptyList(), heldPeople());
    assertEquals(0, DemoCircles.asksAnswer(false).getJSONArray("collapsed").length());
    assertTrue(verify(item(held[1][0]), null).holdToRelease());
  }

  private static List<String> heldPeople () throws Exception {
    List<String> out = new ArrayList<>();
    JSONArray people = DemoCircles.askersAnswer().getJSONArray("people");
    for (int i = 0; i < people.length(); i++) if (people.getJSONObject(i).getBoolean("held")) out.add(people.getJSONObject(i).getString("id"));
    return out;
  }

  /** A reason this version does not know: the question is there without a draft, and he can still say a polite no. */
  @Test public void aReasonFromALaterServerLeavesThePoliteNo () throws Exception {
    JSONObject it = item("ak_DANAAVAIL00000001");
    Map<String, Object> card = obj(it);
    List<Object> parts = new ArrayList<>();
    for (Object o : (List<?>) card.get("parts")) {
      Map<String, Object> p = new LinkedHashMap<>(Dcbor.map(o, "part"));
      p.put("status", "no_draft");
      p.put("reason", "made_up_later");
      parts.add(p);
    }
    card.put("parts", parts);
    card.put("body", null);
    card.put("flag", null);
    card.put("ready_reason", "made_up_later_too");
    AskCard c = verify(resigned(it, card), null);
    assertTrue(c.failure + " " + c.failureDetail, c.ok() && c.open());
    assertEquals("no_draft", c.readyCode);
    long now = System.currentTimeMillis();
    assertFalse("nothing to send, alone or with others, and no hold", c.ready || c.sendableInOneTap(now) || c.goesTogether(now) || c.holdToRelease());
    assertNotNull(c.refusal());
    Signing.Approved no = TestLog.signing(log).decision(c, c.refusal());
    assertEquals(Circles.DECIDE1, no.op);
    assertTrue("what he reads is the no", no.text().contains(c.refusal().preview));
    assertEquals("refusal", no.leaves.get(1).get("kind"));
  }

  /** A hold that came after the question was read: its parts say it, as before, and the card's own reason alone is enough to hold it. */
  @Test public void aQuestionReadBeforeTheHoldIsHeldToo () throws Exception {
    for (String by : new String[] {"parts", "card", "both"}) {
      JSONObject it = item("ak_DANAAVAIL00000001");
      Map<String, Object> card = obj(it);
      if (!"card".equals(by)) {
        List<Object> parts = new ArrayList<>();
        for (Object o : (List<?>) card.get("parts")) {
          Map<String, Object> p = new LinkedHashMap<>(Dcbor.map(o, "part"));
          p.put("status", "no_draft");
          p.put("reason", "hold");
          parts.add(p);
        }
        card.put("parts", parts);
        card.put("body", null);
        card.put("flag", null);
      }
      if (!"parts".equals(by)) card.put("ready_reason", "hold");
      AskCard c = verify(resigned(it, card), null);
      assertTrue(by + " " + c.failure + " " + c.failureDetail, c.ok());
      assertFalse(c.parts().isEmpty());
      assertEquals(by, "hold", c.readyCode);
      assertFalse(by, c.ready || c.goesTogether(System.currentTimeMillis()));
      assertTrue(by, c.holdToRelease());
      // it can be "Stop all release" as well: no reason is claimed
      assertEquals(by, "On hold", CircleWords.of("en").ready(c, "Dana"));
      assertEquals(by, "Задержано", CircleWords.of("ru").ready(c, "Dana"));
    }
    // over its budget of days a read question has its reason in a part, and lifting a hold would not draft it
    JSONObject it = item("ak_DANAAVAIL00000001");
    Map<String, Object> card = obj(it);
    Map<String, Object> p = new LinkedHashMap<>(Dcbor.map(((List<?>) card.get("parts")).get(0), "part"));
    p.put("status", "no_draft");
    p.put("reason", "over_budget");
    card.put("parts", new ArrayList<>(java.util.Arrays.asList(p)));
    card.put("body", null);
    card.put("flag", null);
    card.put("ready_reason", "over_budget");
    AskCard c = verify(resigned(it, card), null);
    assertEquals("over_budget", c.readyCode);
    assertFalse(c.holdToRelease());
    assertFalse("a question nobody holds", verify(item("ak_DANAAVAIL00000001"), null).holdToRelease());
  }

  /** The demo's suspended state: Tomas' card as desk-core holds it, no body and "suspended", his device still confirmed. */
  @Test public void aSuspendedAskersCardIsHeldAndItsDeviceStaysConfirmed () throws Exception {
    AskCard plain = verify(item("ak_TOMASWHERE000002"), null);
    assertTrue(plain.ready);
    assertTrue(DemoCircles.setState("suspended"));
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    assertTrue(log.askers().get(DemoCircles.AS_TOMAS).suspended);
    AskCard c = verify(item("ak_TOMASWHERE000002"), null);
    assertTrue(c.failure + " " + c.failureDetail, c.ok());
    assertTrue(c.deviceConfirmed);
    assertTrue(c.suspended(log));
    assertFalse(c.hasBody());
    assertFalse(c.ready);
    assertEquals("suspended", c.readyCode);
    assertFalse(c.sendableInOneTap(System.currentTimeMillis()));
    // the others are as they were
    assertTrue(verify(item("ak_DANAAVAIL00000001"), null).ready);
    // lifting it (asker.suspend on: false, posted as a change) drafts his card again
    Map<String, Object> lift = Circles.suspend(log, DemoCircles.AS_TOMAS, false);
    Proto.Prepared p = Circles.prepare(log, "asker.suspend", Proto.keyId(DemoCircles.devicePub()), 950, Collections.singletonList(lift));
    Object r = AsksFlowTest.post("POST", Circles.CHANGES, Circles.body(p.signed(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), p.message))), null));
    assertTrue(String.valueOf(r), r instanceof String);
    log.merge(AsksFlowTest.get(Circles.LOGS + "?since=" + log.since()));
    assertFalse(log.askers().get(DemoCircles.AS_TOMAS).suspended);
    AskCard lifted = verify(item("ak_TOMASWHERE000002"), null);
    assertTrue(lifted.hasBody());
    assertTrue(lifted.ready);
  }

  Map<String, Object> suspendWire (Map<String, Object> leaf, long ctr) {
    Proto.Prepared p = Circles.prepare(log, "asker.suspend", Proto.keyId(DemoCircles.devicePub()), ctr, Collections.singletonList(leaf));
    return p.signed(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), p.message)));
  }

  void suspendRecord (Map<String, Object> body, long ctr) throws Exception {
    Map<String, Object> leaf = Circles.suspend(log, DemoCircles.AS_TOMAS, true);
    leaf.put("body", body);
    DemoCircles.append(suspendWire(leaf, ctr));
    log.merge(AsksFlowTest.get(Circles.LOGS + "?since=" + log.since()));
  }

  /**
   * The log alone holds a card: a suspension the card does not show yet (its body still there) is held all the same,
   * one without a boolean `on` changes nothing, a re-invite keeps it, and `on: false` lifts it.
   */
  @Test public void aSuspensionIsTheLogsAndOnlyABooleanOnChangesIt () throws Exception {
    long ctr = 900;
    DemoCircles.append(suspendWire(Circles.suspend(log, DemoCircles.AS_TOMAS, true), ++ctr));
    log.merge(AsksFlowTest.get(Circles.LOGS + "?since=" + log.since()));
    AskCard c = verify(item("ak_TOMASWHERE000002"), null);
    assertTrue(c.failure + " " + c.failureDetail, c.ok());
    assertTrue(c.hasBody());
    assertTrue(c.deviceConfirmed);
    assertFalse(c.ready);
    assertEquals("suspended", c.readyCode);
    assertFalse(c.sendableInOneTap(System.currentTimeMillis()));
    Map<String, Object> noOn = new LinkedHashMap<>();
    noOn.put("asker", DemoCircles.AS_TOMAS);
    suspendRecord(noOn, ++ctr);
    assertTrue(log.askers().get(DemoCircles.AS_TOMAS).suspended);
    Map<String, Object> stringOn = new LinkedHashMap<>(noOn);
    stringOn.put("on", "false");
    suspendRecord(stringOn, ++ctr);
    assertTrue(log.askers().get(DemoCircles.AS_TOMAS).suspended);
    Map<String, Object> inv = new LinkedHashMap<>();
    inv.put("asker", DemoCircles.AS_TOMAS);
    inv.put("person", DemoCircles.TOMAS);
    inv.put("token_sha256", Proto.hx(Proto.random(16)));
    inv.put("expires_at", System.currentTimeMillis() + 86400000L);
    inv.put("fingerprint", log.pinned);
    Proto.Prepared p = Circles.prepare(log, "asker.invite", Proto.keyId(DemoCircles.devicePub()), ++ctr,
      Collections.singletonList(Circles.change(log, "askers", "asker.invite", DemoCircles.AS_TOMAS, inv)));
    DemoCircles.append(p.signed(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), p.message))));
    log.merge(AsksFlowTest.get(Circles.LOGS + "?since=" + log.since()));
    assertEquals(inv.get("token_sha256"), log.askers().get(DemoCircles.AS_TOMAS).tokenSha);
    assertTrue(log.askers().get(DemoCircles.AS_TOMAS).suspended);
    Map<String, Object> lift = new LinkedHashMap<>(noOn);
    lift.put("on", false);
    suspendRecord(lift, ++ctr);
    assertFalse(log.askers().get(DemoCircles.AS_TOMAS).suspended);
    AskCard lifted = verify(item("ak_TOMASWHERE000002"), null);
    assertTrue(lifted.ready);
  }

  /**
   * desk-core's "no_approval" (no standard answer to this person approved yet) is taken as given: it holds a card that
   * would be ready, keeps its one-tap Send (that is how the first one goes), and never makes a card more ready.
   */
  @Test public void noApprovalHoldsAReadyCardAndIsTakenAsGiven () throws Exception {
    assertTrue(DemoCircles.setState("no_approval"));
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    AskCard c = verify(item("ak_DANAAVAIL00000001"), null);
    assertTrue(c.failure + " " + c.failureDetail, c.ok());
    assertFalse(c.ready);
    assertEquals("no_approval", c.readyCode);
    assertTrue(c.sendableInOneTap(System.currentTimeMillis()));
    assertTrue(verify(item("ak_TOMASWHERE000002"), null).ready);
    // a card the app already holds keeps its own reason
    JSONObject it = item("ak_INESBOOK0000004");
    Map<String, Object> card = obj(it);
    card.put("ready_reason", "no_approval");
    AskCard ines = verify(resigned(it, card), null);
    assertTrue(ines.ok());
    assertEquals("first_ask", ines.readyCode);
    // and any other server reason on a card the app finds ready changes nothing
    JSONObject t = item("ak_TOMASWHERE000002");
    Map<String, Object> tc = obj(t);
    tc.put("ready_reason", "something_new");
    assertTrue(verify(resigned(t, tc), null).ready);
  }

  /**
   * The Asks row groups the cards by desk-core's own table (digest_groups.json): on every demo world with cards, the
   * row's counts and lines are the digest's, and after a lift too.
   */
  @Test public void theAsksRowIsTheDigestsCounts () throws Exception {
    for (String state : List.of("ready", "held", "suspended", "no_approval", "hold", "lift")) {
      assertTrue(DemoCircles.setState("lift".equals(state) ? "suspended" : state));
      log = new CircleLog(DemoCircles.fingerprint());
      log.merge(AsksFlowTest.get(Circles.LOGS));
      if ("lift".equals(state)) {
        Map<String, Object> lift = Circles.suspend(log, DemoCircles.AS_TOMAS, false);
        Proto.Prepared p = Circles.prepare(log, "asker.suspend", Proto.keyId(DemoCircles.devicePub()), 950, Collections.singletonList(lift));
        Object lifted = AsksFlowTest.post("POST", Circles.CHANGES, Circles.body(p.signed(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), p.message))), null));
        assertFalse(String.valueOf(lifted), lifted instanceof Throwable);
        log.merge(AsksFlowTest.get(Circles.LOGS));
      }
      JSONObject asks = AsksFlowTest.get(Circles.ASKS), digest = AsksFlowTest.get(Circles.DIGEST);
      List<AskCard> cards = new ArrayList<>();
      JSONArray a = asks.getJSONArray("cards");
      for (int i = 0; i < a.length(); i++) {
        AskCard c = verify(a.getJSONObject(i), null);
        assertTrue(state + " " + c.failure + " " + c.failureDetail, c.ok());
        cards.add(c);
      }
      Map<String, Integer> by = DigestGroups.count(cards, ask -> false);
      JSONObject counts = digest.getJSONObject("counts");
      Map<String, Integer> want = new LinkedHashMap<>();
      for (String k : List.of("ready", "no_draft", "review", "held")) want.put(k, counts.getInt(k));
      if ("held".equals(state)) assertTrue(state + " " + by, by.get(DigestGroups.HELD) > 0);    // check_held: held, as desk-core counts it
      assertEquals(state, want, DigestGroups.digestCounts(by));
      List<String> lines = new ArrayList<>();
      JSONArray dl = digest.getJSONArray("lines");
      for (int i = 0; i < dl.length(); i++) if (DigestGroups.grouped(dl.getJSONObject(i).getString("id"))) lines.add(dl.getJSONObject(i).getString("text"));
      assertEquals(state, lines, DigestGroups.lines(by, asks.getJSONObject("words")));
      if ("suspended".equals(state)) assertTrue(state + " " + by, by.get(DigestGroups.HELD) > 0);
      if ("no_approval".equals(state)) assertTrue(state + " " + by, by.get(DigestGroups.REVIEW) > 0);
    }
    // a decided ask, or one whose decision waits in the queue, no longer counts
    assertTrue(DemoCircles.setState("ready"));
    JSONObject decided = new JSONObject(item("ak_TOMASWHERE000002").toString()).put("decided", new JSONObject().put("at", 1).put("state", "queued"));
    AskCard d = verify(decided, null), back = verify(new JSONObject(decided.toString()).put("decided", new JSONObject().put("at", 1).put("state", "undone")), null), q = verify(item("ak_DANAAVAIL00000001"), null);
    assertEquals(Map.of("ready", 0, "held", 0, "needs_answer", 0, "review", 0), DigestGroups.count(List.of(d), ask -> false));
    assertEquals("one he took back waits for him again", 1, DigestGroups.count(List.of(back), ask -> false).values().stream().mapToInt(Integer::intValue).sum());
    assertEquals(Map.of("ready", 0, "held", 0, "needs_answer", 0, "review", 0), DigestGroups.count(List.of(q), ask -> true));
    assertEquals(1, DigestGroups.count(List.of(q), ask -> false).values().stream().mapToInt(Integer::intValue).sum());
  }

  /** Every readiness the card can come to is in desk-core's table. */
  @Test public void everyReadinessHasItsGroup () throws Exception {
    String src = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("src/main/java/me/jagajaga/suslik/core/circles/AskCard.java")), java.nio.charset.StandardCharsets.UTF_8);
    java.util.regex.Matcher m = java.util.regex.Pattern.compile("readyCode = \"([a-z_]+)\"").matcher(src);
    JSONObject reasons = DigestGroups.table().getJSONObject("reasons");
    int n = 0;
    for (; m.find(); n++) {
      String code = m.group(1);
      // drafted again since it was checked: only this phone can tell, and it counts as review
      assertTrue(code + " has no group", reasons.has(code) || "checked_again".equals(code) && "review".equals(DigestGroups.group(code)));
    }
    assertTrue(n > 10);
    assertEquals("held", DigestGroups.group("check_held"));
    assertEquals("held", DigestGroups.group("suspended"));
    assertEquals("review", DigestGroups.group("no_approval"));
    assertEquals("needs_answer", DigestGroups.group("no_draft"));
    assertEquals("ready", DigestGroups.group("ready"));
    assertEquals("a reason desk-core adds later counts as review, as desk-core counts it", "review", DigestGroups.group("something_new"));
  }

  /** A part desk-core held for the suspension holds the card even before this device has the record. */
  @Test public void aPartHeldForSuspensionHoldsTheCard () throws Exception {
    JSONObject it = item("ak_TOMASWHERE000002");
    Map<String, Object> card = obj(it);
    List<Object> parts = new ArrayList<>(Dcbor.list(card.get("parts"), "parts"));
    Map<String, Object> part = new LinkedHashMap<>(Dcbor.map(parts.get(0), "part"));
    part.put("reason", "suspended");
    parts.set(0, part);
    card.put("parts", parts);
    AskCard c = verify(resigned(it, card), null);
    assertTrue(c.failure + " " + c.failureDetail, c.ok());
    assertFalse(c.ready);
    assertEquals("suspended", c.readyCode);
  }

  @Test public void anUnconfirmedDeviceIsNeverReady () throws Exception {
    // Ines' passkey is pending: with a receipt (not her first ask) the card stops at "unconfirmed"
    JSONObject it = new JSONObject(item("ak_INESBOOK0000004").toString());
    Map<String, Object> card = obj(it);
    Map<String, Object> receipt = new LinkedHashMap<>();
    receipt.put("v", 1L);
    receipt.put("k", "receipt");
    receipt.put("ask", "ak_INESOLD00000009");
    receipt.put("person", card.get("person"));
    receipt.put("asker", card.get("asker"));
    receipt.put("released_days", 1L);
    receipt.put("at", System.currentTimeMillis() - 10L * 86400000);
    it.put("receipt", Dcbor.toJson(DemoCircles.signedObj("desk-gate", "receipt", receipt)));
    AskCard c = verify(it, null);
    assertTrue(c.failure + " " + c.failureDetail, c.ok());
    assertTrue(c.receiptVerified);
    assertFalse(c.deviceConfirmed);
    assertFalse(c.ready);
    assertEquals("unconfirmed", c.readyCode);
  }

  @Test public void aQuoteIsNeverReadyWithoutQuotesAuto () throws Exception {
    JSONObject it = item("ak_TOMASWHERE000002");
    Map<String, Object> card = obj(it);
    List<Object> parts = new ArrayList<>(Dcbor.list(card.get("parts"), "parts"));
    Map<String, Object> part = new LinkedHashMap<>(Dcbor.map(parts.get(0), "part"));
    part.put("intent", "status");
    parts.set(0, part);
    card.put("parts", parts);
    Map<String, Object> parse = sub(card, "parse");
    Map<String, Object> po = sub(parse, "obj");
    Map<String, Object> pp = sub(po, "parse");
    List<Object> asks = new ArrayList<>(Dcbor.list(pp.get("asks"), "asks"));
    Map<String, Object> a0 = new LinkedHashMap<>(Dcbor.map(asks.get(0), "ask"));
    a0.put("intent", "status");
    asks.set(0, a0);
    pp.put("asks", asks);
    card.put("parse", DemoCircles.signedObj("desk-llm-proxy", "parse", po));
    AskCard c = verify(resigned(it, card), null);
    assertTrue(c.failure + " " + c.failureDetail, c.ok());
    assertFalse(c.ready);
    assertEquals("quote", c.readyCode);
  }

  /** A field desk-llm-proxy adds to its parse later (the time the question was asked) is taken as signed, and only as signed. */
  @Test public void aParseWithTheTimeItWasAskedVerifiesOnlyAsSigned () throws Exception {
    for (String ask : new String[] {"ak_DANAAVAIL00000001", "ak_TOMASWHERE000002"}) {
      JSONObject it = item(ask);
      AskCard before = verify(it, null);
      assertTrue(before.ok() && before.parseVerified);
      Map<String, Object> card = obj(it);
      Map<String, Object> po = sub(sub(card, "parse"), "obj");
      assertFalse("the app does not know the field yet", po.containsKey("asked_at"));
      po.put("asked_at", 1797519420000L);
      Map<String, Object> signed = DemoCircles.signedObj("desk-llm-proxy", "parse", po);
      card.put("parse", signed);
      AskCard c = verify(resigned(it, card), null);
      assertTrue(c.failure + " " + c.failureDetail, c.ok());
      assertTrue(c.parseVerified);
      assertEquals("nothing else about the card changes", before.readyCode, c.readyCode);
      assertEquals(before.ready, c.ready);
      assertEquals(before.sendableInOneTap(System.currentTimeMillis()), c.sendableInOneTap(System.currentTimeMillis()));
      // changed, taken out or put in after desk-llm-proxy signed: refused, though desk-core signed the card around it
      Map<String, Object> changed = new LinkedHashMap<>(po), without = new LinkedHashMap<>(po);
      changed.put("asked_at", 1797519420001L);
      without.remove("asked_at");
      for (Map<String, Object> wrong : List.of(changed, without)) {
        Map<String, Object> parse = new LinkedHashMap<>(signed);
        parse.put("obj", wrong);
        card.put("parse", parse);
        AskCard bad = verify(resigned(it, card), null);
        assertFalse(bad.ok());
        assertEquals(AskCard.Failure.PARSE, bad.failure);
      }
      Map<String, Object> old = obj(it);
      sub(sub(old, "parse"), "obj").put("asked_at", 1797519420000L);
      assertEquals("put into a parse signed without it", AskCard.Failure.PARSE, verify(resigned(it, old), null).failure);
    }
  }

  @Test public void theSenderLeafNamesItsPageLeaf () throws Exception {
    AskCard c = AskCard.verify(item("ak_DANAAVAIL00000001"), log, keys(null), System.currentTimeMillis(), today);
    List<Map<String, Object>> leaves = c.leaves(new AskCard.Send(), log.heads().get("approvers"), System.currentTimeMillis());
    Map<String, Object> page = leaves.get(0), sender = leaves.get(1);
    assertEquals("decision.page", page.get("t"));
    assertEquals("decision.sender", sender.get("t"));
    assertEquals(Proto.hex(Proto.leafHash(page)), sender.get("page_leaf"));
    assertEquals(Circles.PAGE_KEYS, page.keySet());
    assertEquals(c.ask(), page.get("ask"));
    assertEquals(Circles.DECIDE1, Circles.decideOp(leaves));
  }

  /** Before signing, a page leaf about another card, without its ask, or with another key is refused (M3). */
  @Test public void aPageLeafAboutAnotherCardIsRefusedBeforeSigning () throws Exception {
    AskCard c = verify(item("ak_DANAAVAIL00000001"), null);
    String heads = log.heads().get("approvers");
    List<Map<String, Object>> leaves = c.leaves(new AskCard.Send(), heads, System.currentTimeMillis());
    for (String how : List.of("other ask", "no ask", "extra key")) {
      Map<String, Object> page = new LinkedHashMap<>(leaves.get(0)), sender = new LinkedHashMap<>(leaves.get(1));
      if ("other ask".equals(how)) page.put("ask", "ak_TOMASWHERE000002");
      if ("no ask".equals(how)) page.remove("ask");
      if ("extra key".equals(how)) page.put("n", 0L);
      sender.put("page_leaf", Proto.hex(Proto.leafHash(page)));    // even naming the altered page
      try {
        Circles.decideOp(List.of(page, sender));
        fail(how + " was signed");
      } catch (ProtoException expected) {
        // refused
      }
    }
    // and a sender naming no page of its own write
    Map<String, Object> sender = new LinkedHashMap<>(leaves.get(1));
    sender.put("page_leaf", Proto.hex(new byte[32]));
    try {
      Circles.decideOp(List.of(leaves.get(0), sender));
      fail("a sender naming no page of its write was signed");
    } catch (ProtoException expected) {
      // refused
    }
  }

  /**
   * A decision's `to` is the card's channel, asker and person and nothing else: for a group card fed-signer refuses
   * any `members` but exactly the asking peer's root fingerprint, so the app never names members itself.
   */
  @Test public void aGroupDecisionsToNamesNoMembers () throws Exception {
    JSONObject it = item("ak_DANAAVAIL00000001");
    Map<String, Object> card = obj(it);
    card.put("channel", "group");
    card.put("members", Collections.singletonList("not-the-peers-root-fingerprint"));
    AskCard c = verify(resigned(it, card), null);
    assertEquals(AskCard.Failure.NONE, c.failure);
    Map<String, Object> to = new LinkedHashMap<>();
    to.put("channel", "group");
    to.put("asker", c.asker());
    to.put("person", c.person());
    for (Map<String, Object> leaf : c.leaves(new AskCard.Send(), log.heads().get("approvers"), System.currentTimeMillis())) assertEquals(to, leaf.get("to"));
  }

  @Test public void addASentenceSignsTheTemplateBodyThenTheSentence () throws Exception {
    AskCard c = AskCard.verify(item("ak_DANAAVAIL00000001"), log, keys(null), System.currentTimeMillis(), today);
    AskCard.Send s = new AskCard.Send();
    s.sentence = "Bring the board game.";
    s.check = Proto.hex(new byte[32]);
    List<Map<String, Object>> leaves = c.leaves(s, log.heads().get("approvers"), System.currentTimeMillis());
    Map<String, Object> page = leaves.get(0), sender = leaves.get(1);
    String body = c.bodyText() + "\n\nBring the board game.";
    assertEquals(AskCard.bodySha(body), page.get("body_sha256"));
    assertEquals(AskCard.bodySha(body), sender.get("body_sha256"));
    assertEquals(AskCard.bodySha(c.preview() + "\n\nBring the board game."), sender.get("preview_sha256"));
    assertEquals("template", sender.get("kind"));
    assertEquals("Bring the board game.", Dcbor.map(sender.get("body"), "body").get("text"));
    assertEquals(s.check, sender.get("check"));
  }

  // ------------------------------------------------------------------------------------------ assertions

  static Map<String, Object> ask () {
    Map<String, Object> a = new LinkedHashMap<>();
    a.put("text", "Free on Friday?");
    a.put("owner_only", false);
    a.put("lang", "en");
    a.put("tz", "Europe/Lisbon");
    return a;
  }

  @Test public void anAssertionNeedsUserVerificationAndItsOwnKeysSignature () throws Exception {
    byte[] sc = Enrolment.newScalar();
    PrivateKey k = Proto.privFromScalar(sc);
    String pub = Proto.pubOfScalar(sc);
    long now = System.currentTimeMillis();
    String nonce = Proto.b64u(new byte[16]);
    Assertion.check(Assertion.make(k, ask(), "ask.example.org", nonce, now), ask(), pub, "ask.example.org", now);
    try {
      Assertion.check(Assertion.make(k, ask(), "ask.example.org", nonce, now, (byte) Assertion.FLAG_UP), ask(), pub, "ask.example.org", now);
      fail("an assertion without user verification was accepted");
    } catch (Assertion.Refused r) {
      assertEquals("user_verified", r.code);
    }
    String other = Proto.pubOfScalar(Enrolment.newScalar());
    try {
      Assertion.check(Assertion.make(k, ask(), "ask.example.org", nonce, now), ask(), other, "ask.example.org", now);
      fail("an assertion another key signed was accepted");
    } catch (Assertion.Refused r) {
      assertEquals("signature", r.code);
    }
  }

  // ------------------------------------------------------------------------------------------ chains

  static Map<String, List<byte[]>> raws (JSONObject logs) {
    Map<String, List<byte[]>> out = new LinkedHashMap<>();
    JSONObject recs = logs.getJSONObject("records");
    for (String c : Proto.CHAINS) {
      List<byte[]> l = new ArrayList<>();
      JSONArray a = recs.optJSONArray(c);
      if (a != null) for (int i = 0; i < a.length(); i++) l.add(Proto.unb64u(a.getString(i)));
      out.put(c, l);
    }
    return out;
  }

  @Test public void aRecordThatDoesNotFollowTheOneBeforeItIsRefused () throws Exception {
    JSONObject logs = AsksFlowTest.get(Circles.LOGS);
    byte[] g = Proto.unb64u(logs.getString("genesis"));
    Map<String, List<byte[]>> recs = raws(logs);
    List<byte[]> askers = recs.get("askers");
    assertTrue(askers.size() >= 3);
    Chains.verify(g, recs, null);
    // the last record claims to follow the one two back: a fork the server could serve one device and not another
    int last = askers.size() - 1;
    Map<String, Object> r = new LinkedHashMap<>(Dcbor.map(Dcbor.decode(askers.get(last)), "record"));
    r.put("prev", Proto.hx(askers.get(last - 2)));
    askers.set(last, Dcbor.encode(r));
    try {
      Chains.verify(g, recs, null);
      fail("a forked record was accepted");
    } catch (Chains.ChainException e) {
      assertTrue(e.getMessage(), e.getMessage().contains("does not follow"));
    }
  }

  @Test public void aKeyUsedAgainstAnApproversHeadOlderThanItIsRefused () throws Exception {
    // the tablet joins through the relay (approvers #1) ...
    byte[] secret = Enrolment.parseDeviceCode(Proto.groupedCode(DemoCircles.newDeviceCode()));
    JSONObject p = AsksFlowTest.get(Circles.APPROVERS + "/pending").getJSONObject("pending");
    assertTrue(Enrolment.macOk(Enrolment.pendingMac(secret, p.getString("pub"), p.getString("agree_pub")), p.getString("mac")));
    AuditKeys.Change add = AuditKeys.add(log, p.getString("pub"), p.getString("agree_pub"), DemoCircles.auditSeeds());
    Proto.Prepared pa = Circles.prepare(log, "approver.add", Proto.keyId(DemoCircles.devicePub()), 300, Collections.singletonList(add.leaf));
    assertTrue(AsksFlowTest.post("POST", Circles.APPROVERS, Circles.body(pa.signed(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), pa.message))), add.beside)) instanceof String);
    JSONObject logs = AsksFlowTest.get(Circles.LOGS);
    log.merge(logs);
    byte[] g = Proto.unb64u(logs.getString("genesis"));
    Map<String, List<byte[]>> recs = raws(logs);
    // ... then signs a change naming the approvers head from before it was added
    Map<String, String> heads = new HashMap<>(Circles.heads(log));
    heads.put("approvers", log.state().fingerprint);
    Map<String, Object> leaf = Circles.setting(log, "quiet", "22:00-07:00");
    String tablet = Proto.keyId(p.getString("pub"));
    Proto.Prepared pr = Proto.prepare(Proto.newEnv("settings.set", System.currentTimeMillis(), tablet, 1, heads), Collections.singletonList(leaf), null);
    Map<String, Object> wire = pr.signed(Proto.unb64u(Proto.signRaw(DemoCircles.key("tablet"), pr.message)));
    Map<String, Object> item = Dcbor.map(Dcbor.list(wire.get("leaves"), "leaves").get(0), "leaf item");
    List<byte[]> changes = recs.get("changes");
    Map<String, Object> rec = new LinkedHashMap<>();
    rec.put("v", 1L);
    rec.put("chain", "changes");
    rec.put("seq", (long) changes.size() + 1);
    rec.put("prev", log.heads().get("changes"));
    rec.put("env", wire.get("env"));
    rec.put("leaf", leaf);
    rec.put("index", item.get("index"));
    rec.put("path", item.get("path"));
    rec.put("sig", wire.get("sig"));
    changes.add(Dcbor.encode(rec));
    try {
      Chains.verify(g, recs, null);
      fail("a key used before it was added was accepted");
    } catch (Chains.ChainException e) {
      assertTrue(e.getMessage(), e.getMessage().contains("valid approver"));
    }
  }

  @Test public void aHeadOtherThanTheOneSeenIsBehind () throws Exception {
    Chains.State st = log.state();
    Map<String, long[]> seqs = new HashMap<>();
    Map<String, String> heads = new HashMap<>();
    seqs.put("changes", new long[] {1});
    heads.put("changes", st.records.get("changes").get(0).hash);
    assertTrue(Chains.behind(st, seqs, heads).isEmpty());
    heads.put("changes", Proto.hex(new byte[32]));
    assertEquals(Collections.singletonList("changes"), Chains.behind(st, seqs, heads));
  }

  @Test public void aGenesisThisDeviceDidNotPinIsRefused () throws Exception {
    CircleLog other = new CircleLog(Proto.hex(new byte[32]));
    try {
      other.merge(AsksFlowTest.get(Circles.LOGS));
      fail("a genesis this device did not pin was accepted");
    } catch (Chains.ChainException e) {
      assertTrue(e.getMessage(), e.getMessage().contains("pinned"));
    }
  }

  // the card's line no longer names the person (it is on his card); the confirm before signing does (e7800330)
  @Test public void rememberConfirmNamesThePersonTheCardLineDoesNot () {
    java.util.Map<String, Object> wd = new java.util.HashMap<>();
    wd.put("intent", "availability");
    wd.put("precision", "segments");
    wd.put("was", "free_busy_day");
    CircleWords en = CircleWords.of("en"), ru = CircleWords.of("ru");
    assertEquals("Remember for Dana: " + en.intent("availability") + " as “" + en.precision("segments") + "”", Circles.widenConfirm(wd, en, "Dana", null));
    assertEquals("Dana: запомнить " + ru.intent("availability") + " — «" + ru.precision("segments") + "»", Circles.widenConfirm(wd, ru, "Dana", null));
    assertFalse(Circles.widenLine(wd, en, "Dana", null).contains("Dana"));
    assertFalse(Circles.widenLine(wd, ru, "Dana", null).contains("Dana"));
    java.util.Map<String, Object> contour = new java.util.HashMap<>();
    contour.put("contour", "c_work");
    assertEquals("Share more: also things from “Work”", Circles.widenConfirm(contour, en, "Dana", "Work"));
  }
}
