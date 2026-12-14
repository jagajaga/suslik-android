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
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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

  @Test public void theSenderLeafNamesItsPageLeaf () throws Exception {
    AskCard c = AskCard.verify(item("ak_DANAAVAIL00000001"), log, keys(null), System.currentTimeMillis(), today);
    List<Map<String, Object>> leaves = c.leaves(new AskCard.Send(), log.heads().get("approvers"));
    Map<String, Object> page = leaves.get(0), sender = leaves.get(1);
    assertEquals("decision.page", page.get("t"));
    assertEquals("decision.sender", sender.get("t"));
    assertEquals(Proto.hex(Proto.leafHash(page)), sender.get("page_leaf"));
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
    for (Map<String, Object> leaf : c.leaves(new AskCard.Send(), log.heads().get("approvers"))) assertEquals(to, leaf.get("to"));
  }

  @Test public void addASentenceSignsTheTemplateBodyThenTheSentence () throws Exception {
    AskCard c = AskCard.verify(item("ak_DANAAVAIL00000001"), log, keys(null), System.currentTimeMillis(), today);
    AskCard.Send s = new AskCard.Send();
    s.sentence = "Bring the board game.";
    s.check = Proto.hex(new byte[32]);
    List<Map<String, Object>> leaves = c.leaves(s, log.heads().get("approvers"));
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
    Map<String, Object> add = Enrolment.addLeaf(log, p.getString("pub"), null);
    Proto.Prepared pa = Circles.prepare(log, "approver.add", Proto.keyId(DemoCircles.devicePub()), 300, Collections.singletonList(add));
    assertTrue(AsksFlowTest.post("POST", Circles.APPROVERS, Circles.body(pa.signed(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), pa.message))), null)) instanceof String);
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
}
