/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import me.jagajaga.suslik.core.SusException;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The Asks flow end to end against the demo front desk (core DemoCircles, which signs with invented component and
 * passkey keys and verifies every write like desk-core): cards verified and "ready" worked out by the app, a batch of
 * ready cards decided with one signature, Remember on a single card, an offline decision queued with its key, and a
 * forged card refused (spec §16.6).
 */
// feature: asks.list, asks.decide, asks.digest, asks.dismiss, asks.undo
public class AsksFlowTest {
  private static final String AGREE = Seal.pub(DemoCircles.deviceAgreeSeed());
  CircleLog log;
  final String today = new SimpleDateFormat("yyyy-MM-dd").format(new Date());

  static JSONObject get (String path) throws Exception {
    Object a = DemoCircles.answer("GET", path, null);
    if (a instanceof SusException) throw (SusException) a;
    return new JSONObject((String) a);
  }

  static Object post (String method, String path, String body) {
    return DemoCircles.answer(method, path, body);
  }

  @Before public void world () throws Exception {
    DemoCircles.setState("ready");
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(get(Circles.LOGS));
  }

  AskCard.Keys keys () throws Exception {
    JSONObject askers = get(Circles.ASKERS);
    Map<String, List<String>> pubs = new LinkedHashMap<>();
    JSONArray people = askers.getJSONArray("people");
    for (int i = 0; i < people.length(); i++) {
      JSONArray d = people.getJSONObject(i).getJSONArray("devices");
      for (int j = 0; j < d.length(); j++) {
        JSONObject o = d.getJSONObject(j);
        if (o.opt("cred_pub") instanceof String) pubs.computeIfAbsent(o.getString("asker"), k -> new ArrayList<>()).add(o.getString("cred_pub"));
      }
    }
    String host = askers.optString("host");
    return new AskCard.Keys() {
      @Override public String askerHost () {
        return host;
      }

      @Override public List<String> credPubs (String asker) {
        return pubs.getOrDefault(asker, Collections.emptyList());
      }
    };
  }

  List<AskCard> cards () throws Exception {
    JSONArray a = get(Circles.ASKS + "?state=open").getJSONArray("cards");
    AskCard.Keys k = keys();
    List<AskCard> out = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) out.add(AskCard.verify(a.getJSONObject(i), log, k, System.currentTimeMillis(), today));
    return out;
  }

  AskCard card (List<AskCard> cs, String ask) {
    for (AskCard c : cs) if (c.ask().equals(ask)) return c;
    throw new AssertionError(ask);
  }

  Map<String, Object> sign (String op, List<Map<String, Object>> leaves, long ctr) {
    Proto.Prepared p = Circles.prepare(log, op, Proto.keyId(DemoCircles.devicePub()), ctr, leaves);
    return p.signed(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), p.message)));
  }

  @Test public void cardsVerifyAndReadyIsTheAppsOwn () throws Exception {
    List<AskCard> cs = cards();
    assertEquals(4, cs.size());
    for (AskCard c : cs) assertTrue(c.ask() + ": " + c.failure + " " + c.failureDetail, c.ok());
    assertTrue(card(cs, "ak_DANAAVAIL00000001").ready);
    assertTrue(card(cs, "ak_TOMASWHERE000002").ready);
    AskCard plans = card(cs, "ak_DANAPLANS0000003");
    assertFalse(plans.ready);
    assertEquals("no_draft", plans.readyCode);
    assertNotNull(plans.widen());
    AskCard ines = card(cs, "ak_INESBOOK0000004");
    assertFalse("a first ask, from an unconfirmed device, with a quote: never pre-ticked", ines.ready);
    assertEquals("first_ask", ines.readyCode);
    assertFalse(ines.deviceConfirmed);
    assertEquals(1, ines.translations().size());
    // names come from the verified changes records, never from the answer
    assertEquals("Dana Kirsch", log.personName(plans.person()));
    assertEquals("Close friends", log.circleName(log.circleOf(plans.person())));
  }

  @Test public void aForgedCardIsRefused () throws Exception {
    DemoCircles.setState("forged");
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(get(Circles.LOGS));
    AskCard c = card(cards(), "ak_DANAAVAIL00000001");
    assertEquals(AskCard.Failure.CARD_SIGNATURE, c.failure);
    assertFalse(c.ready);
  }

  @Test public void aRewordedQuestionOrAMovedAskerIsRefused () throws Exception {
    AskCard.Keys k = keys();
    JSONObject item = get(Circles.ASKS).getJSONArray("cards").getJSONObject(0);
    // a gateway stand-in rewords the question and re-signs nothing: the card signature fails first
    JSONObject reworded = new JSONObject(item.toString());
    reworded.getJSONObject("card").getJSONObject("obj").getJSONObject("question").getJSONObject("ask").put("text", "Where do you live?");
    assertEquals(AskCard.Failure.CARD_SIGNATURE, AskCard.verify(reworded, log, k, System.currentTimeMillis(), today).failure);
    // desk-core itself (holding its key) re-signs a reworded question: the asker's assertion fails
    Map<String, Object> obj = Dcbor.map(Dcbor.fromJsonValue(reworded.getJSONObject("card").getJSONObject("obj")), "card");
    Map<String, Object> q = new LinkedHashMap<>(Dcbor.map(obj.get("question"), "q"));
    q.put("ask_sha256", Proto.askSha256(Dcbor.map(q.get("ask"), "ask")));
    obj.put("question", q);
    JSONObject resigned = new JSONObject().put("card", Dcbor.toJson(DemoCircles.signedObj("desk-core", "card", obj)));
    assertEquals(AskCard.Failure.ASSERTION, AskCard.verify(resigned, log, k, System.currentTimeMillis(), today).failure);
    // a card moved to another person than the asker was invited for
    Map<String, Object> moved = Dcbor.map(Dcbor.fromJsonValue(item.getJSONObject("card").getJSONObject("obj")), "card");
    moved.put("person", "pe_tomas7ve");
    JSONObject movedItem = new JSONObject().put("card", Dcbor.toJson(DemoCircles.signedObj("desk-core", "card", moved)));
    assertEquals(AskCard.Failure.ASSERTION, AskCard.verify(movedItem, log, k, System.currentTimeMillis(), today).failure);
  }

  @Test public void aBatchOfReadyCardsTakesOneSignature () throws Exception {
    List<AskCard> cs = cards();
    List<Map<String, Object>> leaves = new ArrayList<>();
    String ha = log.heads().get("approvers");
    for (AskCard c : cs) if (c.ready) leaves.addAll(c.leaves(new AskCard.Send(), ha, System.currentTimeMillis()));
    assertEquals(4, leaves.size());
    Object r = post("POST", Circles.DECISIONS, Circles.body(sign(Circles.decideOp(leaves), leaves, 100), null));
    assertTrue(String.valueOf(r), r instanceof String);
    JSONArray results = new JSONObject((String) r).getJSONArray("results");
    assertEquals(2, results.length());
    for (int i = 0; i < 2; i++) assertEquals("queued", results.getJSONObject(i).getString("state"));
    // the same envelope again is a replay
    Object again = post("POST", Circles.DECISIONS, Circles.body(sign(Circles.decideOp(leaves), leaves, 100), null));
    assertTrue(again instanceof SusException);
    assertEquals(409, ((SusException) again).code);
  }

  // Decline is quiet (suslik#250): the card stays a while, declined, waiting for nothing; it takes only "Tell them no"
  @Test public void aDeclineIsQuietAndTakesOnlyTellThemNo () throws Exception {
    String ask = "ak_DANAAVAIL00000001";
    int before = AsksCount.of(cards(), Collections.emptyList(), a -> false).waiting;
    int grouped = DigestGroups.count(cards(), a -> false).values().stream().mapToInt(Integer::intValue).sum();
    assertTrue(String.valueOf(post("POST", Circles.DISMISS, new JSONObject().put("asks", new JSONArray().put(ask)).toString())).contains(ask));
    List<AskCard> cs = cards();
    AskCard c = card(cs, ask);
    assertTrue(c.ok());
    long now = System.currentTimeMillis();
    Map<String, Object> d = c.declined(now);
    assertNotNull("declined just now", d);
    for (String k : new String[] {"title", "line", "tell_no"}) assertFalse(k, String.valueOf(d.get(k)).isEmpty());
    assertTrue(c.wasDeclined());
    assertEquals("waits for nothing more from him", before - 1, AsksCount.of(cs, Collections.emptyList(), a -> false).waiting);
    assertEquals("in no digest group", grouped - 1, DigestGroups.count(cs, a -> false).values().stream().mapToInt(Integer::intValue).sum());
    // its time over: no "Tell them no" any more
    assertNull(c.declined(((Number) d.get("until")).longValue()));
    // the draft is not taken now
    List<Map<String, Object>> send = c.leaves(new AskCard.Send(), log.heads().get("approvers"), now);
    JSONObject r = new JSONObject((String) post("POST", Circles.DECISIONS, Circles.body(sign(Circles.decideOp(send), send, 200), null)));
    assertEquals("declined", r.getJSONArray("results").getJSONObject(0).getString("code"));
    // Tell them no: the card's polite no, one signed decision; then the card goes
    AskCard.Send no = c.refusal();
    assertNotNull(no);
    List<Map<String, Object>> leaves = c.leaves(no, log.heads().get("approvers"), now);
    r = new JSONObject((String) post("POST", Circles.DECISIONS, Circles.body(sign(Circles.decideOp(leaves), leaves, 201), null)));
    assertEquals("queued", r.getJSONArray("results").getJSONObject(0).getString("state"));
    for (AskCard o : cards()) assertNotEquals(ask, o.ask());
  }

  @Test public void rememberRidesOnOneCardAndAppendsAWidening () throws Exception {
    AskCard plans = card(cards(), "ak_DANAPLANS0000003");
    AskCard.Send s = new AskCard.Send();
    s.widenLeaf = plans.widenLeaf(log, false);
    List<Map<String, Object>> leaves = plans.leaves(s, log.heads().get("approvers"), System.currentTimeMillis());
    assertEquals(3, leaves.size());
    assertEquals(Proto.hex(Proto.leafHash(leaves.get(2))), leaves.get(1).get("widen"));
    Object r = post("POST", Circles.DECISIONS, Circles.body(sign(Circles.decideOp(leaves), leaves, 101), null));
    assertTrue(String.valueOf(r), r instanceof String);
    log.merge(get(Circles.LOGS + "?since=" + log.since()));
    assertEquals(1, log.widenings("pe_dana2kir").size());
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> withBody (Map<String, Object> leaf, String key, Object value) {
    Map<String, Object> l = new java.util.LinkedHashMap<>(leaf);
    Map<String, Object> b = new java.util.LinkedHashMap<>((Map<String, Object>) leaf.get("body"));
    b.put(key, value);
    l.put("body", b);
    return l;
  }

  private static void refused (AskCard c, AskCard.Send s, String why) {
    try {
      c.leaves(s, "h", System.currentTimeMillis());
      fail(why + " was signed");
    } catch (ProtoException e) {
      assertTrue(e.getMessage(), e.getMessage().startsWith("wrong_widen"));
    }
  }

  // (1) a Remember shows what its leaf says, not what the card says
  @Test public void aRememberShowsWhatItsLeafSigns () throws Exception {
    AskCard plans = card(cards(), "ak_DANAPLANS0000003");
    Map<String, Object> leaf = plans.widenLeaf(log, false);
    Map<String, Object> shown = AskCard.widenShown(leaf, plans.widen());
    assertEquals(plans.person(), shown.get("person"));
    assertEquals(((Map<?, ?>) leaf.get("body")).get("intent"), shown.get("intent"));
    Map<String, Object> other = withBody(withBody(leaf, "person", "pe_someone9"), "intent", "whereabouts");
    Map<String, Object> shownOther = AskCard.widenShown(other, plans.widen());
    assertEquals("pe_someone9", shownOther.get("person"));
    assertEquals("whereabouts", shownOther.get("intent"));
  }

  // (2) a Remember about another person or another ask is never signed
  @Test public void aRememberThatIsNotThisCardsIsRefused () throws Exception {
    AskCard plans = card(cards(), "ak_DANAPLANS0000003");
    Map<String, Object> leaf = plans.widenLeaf(log, false);
    AskCard.Send s = new AskCard.Send();
    s.widenLeaf = withBody(leaf, "person", "pe_tomas7ve");
    refused(plans, s, "another person's widening");
    s.widenLeaf = withBody(leaf, "from_ask", "ak_TOMASWHERE000002");
    refused(plans, s, "a widening from another ask");
    Map<String, Object> otherObj = new java.util.LinkedHashMap<>(leaf);
    otherObj.put("obj", "widen:pe_tomas7ve:plans");
    s.widenLeaf = otherObj;
    refused(plans, s, "a widening of another person's object");
    s.widenLeaf = leaf;
    assertEquals(3, plans.leaves(s, "h", System.currentTimeMillis()).size());
  }

  // (3) exactly one widening rides on a Remember
  @Test public void aDecisionCarriesExactlyOneWidening () throws Exception {
    AskCard plans = card(cards(), "ak_DANAPLANS0000003");
    AskCard.Send s = new AskCard.Send();
    s.widenLeaf = plans.widenLeaf(log, false);
    s.substituteLeaf = plans.widenLeaf(log, true);
    refused(plans, s, "a second widening");
    AskCard.Send none = new AskCard.Send();
    none.substituteLeaf = plans.widenLeaf(log, false);
    refused(plans, none, "a widening without a Remember");
    AskCard.Send one = new AskCard.Send();
    one.widenLeaf = plans.widenLeaf(log, false);
    long widens = plans.leaves(one, "h", System.currentTimeMillis()).stream().filter(l -> "policy.widen".equals(l.get("op"))).count();
    assertEquals(1, widens);
  }

  @Test public void anOfflineDecisionIsQueuedWithItsKeyAndSentLater () throws Exception {
    AskCard dana = card(cards(), "ak_DANAAVAIL00000001");
    List<Map<String, Object>> leaves = dana.leaves(new AskCard.Send(), log.heads().get("approvers"), System.currentTimeMillis());
    Map<String, Object> signed = sign(Circles.decideOp(leaves), leaves, 102);
    OutboxTest.Phone phone = new OutboxTest.Phone();
    Outbox q = phone.open();
    q.add(new Circles.Write("POST", Circles.DECISIONS, Circles.body(signed, null), dana.ask(), "Free on Tuesday."));
    Circles.Write w = phone.serverGot();
    phone.serverSays(null, null);          // offline
    assertTrue(q.waiting(dana.ask()));
    q = phone.open();                      // the app again, later
    q.wake();
    Circles.Write kept = (Circles.Write) phone.server.get(phone.server.size() - 1)[0];
    assertEquals(w.idem, kept.idem);
    assertEquals(w.body, kept.body);
    Object r = post(kept.method, kept.path, kept.body);
    assertTrue(String.valueOf(r), r instanceof String);
  }

  @Test public void aStaleChangeIsRefused () throws Exception {
    Map<String, Object> first = Circles.setting(log, "digest", Arrays.asList("08:00", "20:00"));
    assertTrue(post("POST", Circles.CHANGES, Circles.body(sign("settings.set", Collections.singletonList(first), 103), null)) instanceof String);
    // the same base_version again, without replaying the log first
    Map<String, Object> stale = Circles.setting(log, "digest", Arrays.asList("07:00"));
    Object r = post("POST", Circles.CHANGES, Circles.body(sign("settings.set", Collections.singletonList(stale), 104), null));
    assertTrue(r instanceof SusException);
    assertEquals(409, ((SusException) r).code);
  }

  @Test public void aBatchWithAChangeLeafOrAForgedSignatureIsRefusedByTheChains () throws Exception {
    AskCard dana = card(cards(), "ak_DANAAVAIL00000001");
    List<Map<String, Object>> leaves = dana.leaves(new AskCard.Send(), log.heads().get("approvers"), System.currentTimeMillis());
    Map<String, Object> signed = sign(Circles.decideOp(leaves), leaves, 105);
    signed.put("sig", Proto.b64u(Proto.random(64)));
    Object r = post("POST", Circles.DECISIONS, Circles.body(signed, null));
    assertTrue(r instanceof SusException);
    assertEquals(400, ((SusException) r).code);
  }

  /** The op by card count: one card under the batch op, or a batch under asks.decide1, is refused (code batch_op). */
  @Test public void aDecisionUnderTheWrongOpIsRefused () throws Exception {
    AskCard dana = card(cards(), "ak_DANAAVAIL00000001");
    List<Map<String, Object>> one = dana.leaves(new AskCard.Send(), log.heads().get("approvers"), System.currentTimeMillis());
    assertEquals(Circles.DECIDE1, Circles.decideOp(one));
    Object r = post("POST", Circles.DECISIONS, Circles.body(sign(Circles.DECIDE, one, 106), null));
    assertTrue(r instanceof SusException);
    assertEquals(400, ((SusException) r).code);
    List<Map<String, Object>> two = new ArrayList<>();
    String ha = log.heads().get("approvers");
    for (AskCard c : cards()) if (c.ready) two.addAll(c.leaves(new AskCard.Send(), ha, System.currentTimeMillis()));
    assertEquals(Circles.DECIDE, Circles.decideOp(two));
    r = post("POST", Circles.DECISIONS, Circles.body(sign(Circles.DECIDE1, two, 107), null));
    assertTrue(r instanceof SusException);
    assertEquals(400, ((SusException) r).code);
  }

  @Test public void theLogAlarmsWhenTheServerRollsBack () throws Exception {
    Map<String, Object> leaf = Circles.setting(log, "quiet", "22:00-07:00");
    assertTrue(post("POST", Circles.CHANGES, Circles.body(sign("settings.set", Collections.singletonList(leaf), 106), null)) instanceof String);
    assertTrue(log.merge(get(Circles.LOGS + "?since=" + log.since())).behind.isEmpty());
    // a fresh world is the same genesis with fewer records: rewritten below what this device saw
    DemoCircles.setState("ready");
    try {
      log.merge(get(Circles.LOGS));
      fail("a rewrite below what the device saw was accepted");
    } catch (Chains.ChainException expected) { /* refused */ }
  }

  /** Both of the demo's questions, opened, answered with one tap each, and gone from the next digest. */
  @Test public void theDigestsQuestionsAreAnsweredAndGone () throws Exception {
    List<byte[]> seed = DemoCircles.auditSeeds();
    Digest.Memory memory = new Digest.Memory();
    Digest.Opened got = Digest.openAll(log, get(Circles.DIGEST).getJSONArray("questions"), seed, memory);
    assertEquals(0, got.failed);
    assertEquals(2, got.questions.size());
    long ctr = 110;
    for (Digest.Question q : got.questions) {
      Signing.Approved a = TestLog.signing(log).answer(q, q.answers.get(0));
      Object r = post("POST", Circles.CHANGES, Circles.body(sign(a.op, a.leaves, ctr++), a.extra));
      assertTrue(String.valueOf(r), r instanceof String);
      memory.answer(q.topic, q.seq);
      log.merge(get(Circles.LOGS + "?since=" + log.since()));
    }
    assertEquals("Rowing club", memory.calendar(DemoCircles.ROWING));
    assertTrue(Digest.openAll(log, get(Circles.DIGEST).getJSONArray("questions"), seed, memory).questions.isEmpty());
  }

  @Test public void enrolmentFromTheTerminalQr () throws Exception {
    DemoCircles.setState("enrol");
    JSONObject g = get(Circles.GENESIS);
    assertEquals("waiting", g.getString("state"));
    Enrolment.Code code = Enrolment.parse(DemoCircles.enrolQr());
    Map<String, Object> comps = Dcbor.map(Dcbor.fromJsonValue(g.getJSONObject("components")), "components");
    assertTrue(Enrolment.componentsMatch(code, comps, null));
    // the typed path checks the HMAC instead
    Enrolment.Code typed = Enrolment.parse(Proto.groupedCode(Proto.typedCode(DemoCircles.enrolSecret())));
    assertTrue(Enrolment.componentsMatch(typed, comps, g.getString("components_mac")));
    Map<String, Object> swapped = new LinkedHashMap<>(comps);
    swapped.put("desk-core", DemoCircles.devicePub());
    assertFalse("a swapped component", Enrolment.componentsMatch(code, swapped, null));
    assertFalse("a swapped component on the typed path", Enrolment.componentsMatch(typed, swapped, g.getString("components_mac")));
    Enrolment.Material m = Enrolment.material(1, 1024);
    assertTrue(Enrolment.typedBack(m.recoveryCode, Proto.groupedCode(m.typedCode()).toLowerCase()));
    assertFalse(Enrolment.typedBack(m.recoveryCode, "AAAAAAAAAAAAAAAAAAAAAAAAAA"));
    long ts = System.currentTimeMillis();
    Map<String, Object> bundle = Enrolment.bundle(code.secret, DemoCircles.devicePub(), AGREE, m, comps, ts);
    // the fingerprint is the committed genesis's (ts and a fresh salt behind C), never the bundle's own hash
    assertEquals(16, Proto.unb64u((String) bundle.get("salt")).length);
    String fp = Enrolment.fingerprint(bundle);
    assertEquals(Proto.dhash(Proto.committedGenesis(bundle)), fp);
    assertNotEquals(Proto.dhash(bundle), fp);
    assertFalse(Proto.committedGenesis(bundle).containsKey("ts") || Proto.committedGenesis(bundle).containsKey("salt"));
    assertNotEquals("another salt, another fingerprint", fp, Enrolment.fingerprint(Enrolment.bundle(code.secret, DemoCircles.devicePub(), AGREE, Enrolment.material(1, 1024), comps, ts)));
    JSONObject post = new JSONObject().put("session", "es_demo").put("bundle", Dcbor.toJson(bundle)).put("blob", Proto.b64u(m.blobBytes));
    assertTrue("the key the bundle names by hash comes beside it", post("POST", Circles.GENESIS, post.toString()) instanceof SusException);
    post.put("agree_pubs", new JSONObject(Enrolment.agreePubs(DemoCircles.devicePub(), Seal.pub(Proto.random(32)))));
    assertTrue("that one, no other", post("POST", Circles.GENESIS, post.toString()) instanceof SusException);
    post.put("agree_pubs", new JSONObject(Enrolment.agreePubs(DemoCircles.devicePub(), AGREE)));
    Object r = post("POST", Circles.GENESIS, post.toString());
    assertTrue(String.valueOf(r), r instanceof String);
    assertEquals(Enrolment.fingerprint(bundle), new JSONObject((String) r).getString("fingerprint"));
    String state = "";
    for (int i = 0; i < 3 && !"done".equals(state); i++) state = get(Circles.GENESIS).getString("state");
    assertEquals("done", state);
    assertTrue(Enrolment.sameGenesis(bundle, get(Circles.GENESIS).getString("fingerprint")));
    // a bundle under another secret is refused
    DemoCircles.setState("enrol");
    Map<String, Object> wrong = Enrolment.bundle(Proto.random(16), DemoCircles.devicePub(), AGREE, Enrolment.material(1, 1024), comps, System.currentTimeMillis());
    Object refused = post("POST", Circles.GENESIS, new JSONObject().put("bundle", Dcbor.toJson(wrong)).toString());
    assertTrue(refused instanceof SusException);
  }

  @Test public void addingADeviceThroughTheRelay () throws Exception {
    byte[] secret = Enrolment.parseDeviceCode(Proto.groupedCode(DemoCircles.newDeviceCode()));
    JSONObject p = get(Circles.APPROVERS + "/pending").getJSONObject("pending");
    assertTrue(Enrolment.macOk(Enrolment.pendingMac(secret, p.getString("pub"), p.getString("agree_pub")), p.getString("mac")));
    assertFalse("another code", Enrolment.macOk(Enrolment.pendingMac(Proto.random(16), p.getString("pub"), p.getString("agree_pub")), p.getString("mac")));
    AuditKeys.Change add = AuditKeys.add(log, p.getString("pub"), p.getString("agree_pub"), DemoCircles.auditSeeds());
    assertTrue(post("POST", Circles.APPROVERS, Circles.body(sign("approver.add", Collections.singletonList(add.leaf), 111), add.beside)) instanceof String);
    log.merge(get(Circles.LOGS + "?since=" + log.since()));
    assertTrue(log.state().validKeys().containsKey(Proto.keyId(p.getString("pub"))));
    // the new device reads its own wrap with its key-agreement key
    AuditKeys.Learned got = AuditKeys.learn(log.state(), get(Circles.AUDIT_KEYS), Proto.keyId(p.getString("pub")), DemoCircles.scalar("tablet-agree"), Collections.emptyList());
    assertTrue(got.whole);
    assertEquals(AuditKeysTest.hex(DemoCircles.auditSeeds()), AuditKeysTest.hex(got.seeds));
    Map<String, Object> pins = new LinkedHashMap<>();
    pins.put("fingerprint", log.pinned);
    assertTrue(post("POST", Circles.APPROVERS + "/pending/pins", new JSONObject().put("pins", new JSONObject(pins)).put("mac", Enrolment.pinsMac(secret, pins)).toString()) instanceof String);
    JSONObject back = get(Circles.APPROVERS + "/pending/pins").getJSONObject("pins");
    assertTrue(Enrolment.macOk(Enrolment.pinsMac(secret, Dcbor.map(Dcbor.fromJsonValue(back.getJSONObject("pins")), "pins")), back.getString("mac")));
  }

  @Test public void inviteAndCommitBeforeRevealConfirmation () throws Exception {
    Circles.Invite inv = Circles.invite(log, "pe_dana2kir", System.currentTimeMillis() + 7 * 86400000L);
    assertTrue(post("POST", Circles.INVITES, Circles.body(sign("asker.invite", Collections.singletonList(inv.leaf), 107), null)) instanceof String);
    String link = inv.link(DemoCircles.HOST, log.pinned, null);
    assertTrue(link.startsWith("https://" + DemoCircles.HOST + "/#i=" + inv.asker + "&t="));
    assertTrue(link.endsWith("&f=" + log.pinned));
    log.merge(get(Circles.LOGS + "?since=" + log.since()));
    assertEquals("pe_dana2kir", log.askers().get(inv.asker).person);
    // a new passkey registers: the app records its hash first, then picks the nonce, then checks the typed code
    String credPub = Proto.pubOfScalar(Enrolment.newScalar());
    String credSha = Proto.credHash(credPub);
    Map<String, Object> pending = Circles.pending(log, inv.asker, credSha);
    long after = log.version("askers", inv.asker) + 1;
    String nonce = Proto.b64u(Proto.random(8));
    Map<String, Object> n = Circles.nonce(log, inv.asker, credSha, nonce, System.currentTimeMillis(), after);
    Object r = post("POST", Circles.ASKERS + "/" + inv.asker + "/nonce", Circles.body(sign("asker.pending", Arrays.asList(pending, n), 108), null));
    assertTrue(String.valueOf(r), r instanceof String);
    String code = Proto.confirmationCode(credPub, inv.asker, nonce);
    assertEquals(6, code.length());
    log.merge(get(Circles.LOGS + "?since=" + log.since()));
    assertEquals(nonce, log.askers().get(inv.asker).nonces.get(credSha));
    assertTrue(post("POST", Circles.ASKERS + "/" + inv.asker + "/confirm",
      Circles.body(sign("asker.confirm", Collections.singletonList(Circles.confirm(log, inv.asker, credSha)), 109), null)) instanceof String);
    log.merge(get(Circles.LOGS + "?since=" + log.since()));
    assertTrue(log.askers().get(inv.asker).confirmed(credSha));
  }

  static JSONObject device (String asker) throws Exception {
    JSONArray people = get(Circles.ASKERS).getJSONArray("people");
    for (int i = 0; i < people.length(); i++) {
      JSONArray d = people.getJSONObject(i).getJSONArray("devices");
      for (int j = 0; j < d.length(); j++) if (asker.equals(d.getJSONObject(j).getString("asker"))) return d.getJSONObject(j);
    }
    throw new AssertionError("no device of " + asker);
  }

  // GET /askers flags a passkey that may have been copied (copied_at, its line line.device.copied) until the device is
  // revoked or the person invited again; no other device is flagged
  @Test public void aCopiedPasskeyIsFlaggedUntilRevokedOrReinvited () throws Exception {
    JSONObject words = get(Circles.ASKERS).getJSONObject("words");
    JSONObject tomas = device(DemoCircles.AS_TOMAS);
    assertTrue(tomas.get("copied_at") instanceof Long);
    assertEquals(words.getString("line.device.copied"), tomas.getString("line"));
    for (String other : new String[] {DemoCircles.AS_DANA, DemoCircles.AS_INES}) assertTrue(device(other).isNull("copied_at"));
    String cred = tomas.getString("cred_sha256");
    assertTrue(post("DELETE", Circles.ASKERS + "/" + DemoCircles.AS_TOMAS + "?device=" + cred,
      Circles.body(sign("asker.revoke", Collections.singletonList(Circles.revoke(log, DemoCircles.AS_TOMAS, cred)), 110), null)) instanceof String);
    assertTrue(device(DemoCircles.AS_TOMAS).isNull("copied_at"));
    DemoCircles.setState("ready");
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(get(Circles.LOGS));
    assertTrue(device(DemoCircles.AS_TOMAS).get("copied_at") instanceof Long);
    Circles.Invite inv = Circles.invite(log, DemoCircles.TOMAS, System.currentTimeMillis() + 7 * 86400000L);
    assertTrue(post("POST", Circles.INVITES, Circles.body(sign("asker.invite", Collections.singletonList(inv.leaf), 111), null)) instanceof String);
    assertTrue(device(DemoCircles.AS_TOMAS).isNull("copied_at"));
  }

  // a re-invite keeps the person's asker id (a fresh token and expiry): the old link stops working, devices stay; only
  // a first invite mints an id
  @Test public void aReinviteKeepsThePersonsAskerId () throws Exception {
    Circles.Invite again = Circles.invite(log, DemoCircles.TOMAS, System.currentTimeMillis() + 7 * 86400000L);
    assertEquals(DemoCircles.AS_TOMAS, again.asker);
    assertTrue(post("POST", Circles.INVITES, Circles.body(sign("asker.invite", Collections.singletonList(again.leaf), 112), null)) instanceof String);
    log.merge(get(Circles.LOGS + "?since=" + log.since()));
    assertEquals(1, log.askersOf(DemoCircles.TOMAS).size());
    CircleLog.Asker tomas = log.askers().get(DemoCircles.AS_TOMAS);
    assertEquals(Proto.hx(again.token), tomas.tokenSha);
    assertTrue("his device stays", !tomas.creds.isEmpty());
    Circles.Invite third = Circles.invite(log, DemoCircles.TOMAS, System.currentTimeMillis() + 7 * 86400000L);
    assertEquals(DemoCircles.AS_TOMAS, third.asker);
    assertTrue("a fresh token each time", !Arrays.equals(again.token, third.token));
    // someone with no live asker gets a new id: nobody yet, or a person whose asker was revoked (removed)
    String fresh = Circles.invite(log, "pe_nobody01", System.currentTimeMillis() + 7 * 86400000L).asker;
    assertTrue(fresh.startsWith("as_") && !fresh.equals(DemoCircles.AS_TOMAS));
    Object r = post("DELETE", Circles.ASKERS + "/" + DemoCircles.AS_INES,
      Circles.body(sign("asker.revoke", Collections.singletonList(Circles.revoke(log, DemoCircles.AS_INES, null)), 113), null));
    assertTrue(String.valueOf(r), r instanceof String);
    log.merge(get(Circles.LOGS + "?since=" + log.since()));
    assertTrue(log.askers().get(DemoCircles.AS_INES).revoked);
    String ines = Circles.invite(log, DemoCircles.INES, System.currentTimeMillis() + 7 * 86400000L).asker;
    assertTrue(ines, !ines.equals(DemoCircles.AS_INES));
  }
}
