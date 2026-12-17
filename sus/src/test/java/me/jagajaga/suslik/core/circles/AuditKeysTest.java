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
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import me.jagajaga.suslik.core.SusException;

import static me.jagajaga.suslik.core.circles.CirclesVectorsTest.l;
import static me.jagajaga.suslik.core.circles.CirclesVectorsTest.m;
import static me.jagajaga.suslik.core.circles.CirclesVectorsTest.s;
import static me.jagajaga.suslik.core.circles.CirclesVectorsTest.vec;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The devices' key-agreement keys and the wrapped audit keys (PROTOCOL.md §14): the server's own chain and wraps
 * (vectors/devices.json), then the app's own changes over the demo's front desk, which checks them as desk-core does.
 */
// feature: approvers.manage, approvers.recovery
public class AuditKeysTest {
  static List<String> hex (List<byte[]> seeds) {
    List<String> out = new ArrayList<>();
    for (byte[] b : seeds) out.add(Proto.hex(b));
    return out;
  }

  private static String hash (String pub) {
    return Proto.hx(Proto.unb64u(pub));
  }

  // ------------------------------------------------------------------------------------------ the server's chain

  /** Each step of devices.json, with the chain before it and after it. */
  private interface Step {
    void see (Map<String, Object> step, Chains.Record rec, Chains.State before, Chains.State after) throws Exception;
  }

  private static void steps (Map<String, Object> v, Step each) throws Exception {
    byte[] genesis = Proto.unhex(s(v.get("genesis_hex")));
    List<byte[]> recs = new ArrayList<>();
    for (Object o : l(v.get("steps"))) {
      Map<String, Object> step = m(o);
      long ts = (Long) step.get("ts");
      Chains.State before = Chains.verify(genesis, Collections.singletonMap("approvers", new ArrayList<>(recs)), null);
      Chains.settleRotations(before, ts);
      recs.add(Proto.unhex(s(step.get("record_hex"))));
      Chains.State after = Chains.verify(genesis, Collections.singletonMap("approvers", new ArrayList<>(recs)), null);
      List<Chains.Record> rs = after.records.get("approvers");
      each.see(step, rs.get(rs.size() - 1), before, after);
    }
  }

  private static Map<String, Object> beside (Map<String, Object> step) {
    Map<String, Object> out = new LinkedHashMap<>();
    if (step.get("wraps") != null) out.put("wraps", step.get("wraps"));
    if (step.get("agree_pub") != null) out.put("agree_pub", step.get("agree_pub"));
    return out;
  }

  /** The app wraps for exactly whom the server does, and finds the server's wraps right, at every step. */
  @Test public void theServersWrapsAreForWhomTheAppSays () throws Exception {
    Map<String, Object> v = vec("devices.json"), names = m(v.get("names"));
    Set<String> ops = new HashSet<>();
    steps(v, (step, rec, before, after) -> {
      String what = s(step.get("what")), signer = s(names.get(s(step.get("by"))));
      long ts = (Long) step.get("ts");
      ops.add(s(step.get("op")));
      assertEquals(what + ": nobody left out", Collections.emptyList(), AuditKeys.check(before, rec.op(), rec.body(), signer, beside(step), ts));
      assertEquals(what, step.get("audit_pub_now"), hash(after.effectiveAuditPub(ts)));
      assertEquals(what + ", a day later", step.get("audit_pub_a_day_later"), hash(after.effectiveAuditPub(ts + 24 * 3600_000L)));
      // without one of its wraps, that device is the one said to be left out
      Map<String, Object> wraps = m(step.get("wraps")), devices = m(wraps.get("devices"));
      for (String gone : devices.keySet()) {
        Map<String, Object> fewer = new LinkedHashMap<>(devices), w = new LinkedHashMap<>(wraps), body = new LinkedHashMap<>(rec.body()), files = beside(step);
        fewer.remove(gone);
        w.put("devices", fewer);
        files.put("wraps", w);
        body.put("wraps_sha256", Proto.dhash(w));
        if (rec.op().equals("approver.add")) refused(what + ": a new device is never left out", () -> AuditKeys.check(before, rec.op(), body, signer, files, ts));
        else assertEquals(what, Collections.singletonList(gone), AuditKeys.check(before, rec.op(), body, signer, files, ts));
      }
    });
    assertEquals("every change that carries a wrap", new HashSet<>(Arrays.asList("approver.add", "approver.revoke", "recovery.rotate", "recovery.cancel")), ops);
  }

  /** Each device reads its own wraps back, and each recovery key its own: after every step they hold just what the server says. */
  @Test public void eachDeviceAndCodeHoldsWhatTheServerSays () throws Exception {
    Map<String, Object> v = vec("devices.json"), names = m(v.get("names")), agree = m(v.get("agree_seeds")), codes = m(v.get("recovery_seeds")), audit = m(v.get("audit_seeds"));
    Map<String, List<byte[]>> held = new HashMap<>();
    JSONArray gens = new JSONArray();
    Map<String, JSONArray> forCode = new HashMap<>();
    byte[] first = Proto.unhex(s(audit.get("A0")));
    held.put("phone", Collections.singletonList(first));
    int[] seen = new int[2];
    steps(v, (step, rec, before, after) -> {
      Map<String, Object> wraps = m(step.get("wraps"));
      gens.put(new JSONObject().put("seq", rec.seq).put("op", rec.op()).put("wraps", Dcbor.toJson(wraps)));
      for (Map.Entry<String, Object> w : m(wraps.get("recovery")).entrySet()) forCode.computeIfAbsent(w.getKey(), k -> new JSONArray()).put(w.getValue());
      JSONObject answer = new JSONObject().put("generations", gens);
      for (Map.Entry<String, Object> e : m(step.get("held")).entrySet()) {
        List<String> want = new ArrayList<>();
        for (Object a : l(e.getValue())) want.add(s(audit.get(s(a))));
        String who = e.getKey(), what = step.get("what") + ": " + who;
        if (agree.containsKey(who)) {
          AuditKeys.Learned got = AuditKeys.learn(after, answer, s(names.get(who)), Proto.unhex(s(agree.get(who))), held.getOrDefault(who, Collections.emptyList()));
          assertTrue(what, got.whole);
          assertEquals(what, want, hex(got.seeds));
          held.put(who, got.seeds);
          assertEquals(what + ": opens what is sealed now", !want.contains(inForce(v, step)), AuditKeys.missing(after, got.seeds, (Long) step.get("ts")));
          seen[0]++;
        } else {
          byte[] seed = Proto.unhex(s(codes.get(who)));
          List<byte[]> blob = who.equals("recovery") ? Collections.singletonList(first) : Collections.emptyList();
          Recovery.Contents c = new Recovery.Contents(new byte[32], blob, Collections.emptyMap(), seed);
          assertEquals(what, want, hex(AuditKeys.recovered(after, c, forCode.get(hash(Seal.pub(seed))))));
          seen[1]++;
        }
      }
    });
    assertTrue("devices " + seen[0] + ", codes " + seen[1], seen[0] >= 30 && seen[1] >= 12);
  }

  private static String inForce (Map<String, Object> v, Map<String, Object> step) {
    for (Map.Entry<String, Object> e : m(v.get("audit_pubs")).entrySet()) if (e.getValue().equals(step.get("audit_pub_now"))) return s(m(v.get("audit_seeds")).get(e.getKey()));
    throw new AssertionError("no audit key of that hash");
  }

  @Test public void everyWrapOpensWithItsOwnKeyAndPurposeOnly () throws Exception {
    Map<String, Object> v = vec("devices.json"), agree = m(v.get("agree_seeds")), codes = m(v.get("recovery_seeds")), audit = m(v.get("audit_seeds"));
    int n = 0;
    for (Object o : l(v.get("wraps"))) {
      Map<String, Object> w = m(o);
      String to = s(w.get("to")), purpose = s(w.get("purpose")), sealed = s(w.get("wrap"));
      byte[] seed = Proto.unhex(s(agree.containsKey(to) ? agree.get(to) : codes.get(to)));
      List<String> want = new ArrayList<>();
      for (Object a : l(w.get("seeds"))) want.add(s(audit.get(s(a))));
      assertEquals(to, want, hex(AuditKeys.openSeeds(seed, purpose, sealed)));
      refused("under the other purpose", () -> AuditKeys.openSeeds(seed, purpose.equals(AuditKeys.DEVICE) ? AuditKeys.AUDIT : AuditKeys.DEVICE, sealed));
      refused("with another key", () -> AuditKeys.openSeeds(Proto.random(32), purpose, sealed));
      n++;
    }
    assertTrue(n > 20);
  }

  // ------------------------------------------------------------------------------------------ the app's own changes

  private CircleLog log;
  private long ctr = 500;
  private String phone, tablet, tabletAgree;

  @Before public void world () throws Exception {
    DemoCircles.setState("ready");
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    phone = Proto.keyId(DemoCircles.devicePub());
    JSONObject p = AsksFlowTest.get(Circles.APPROVERS + "/pending").getJSONObject("pending");
    tablet = Proto.keyId(p.getString("pub"));
    tabletAgree = p.getString("agree_pub");
  }

  private Object send (String method, String path, AuditKeys.Change c, Map<String, Object> beside) throws Exception {
    Proto.Prepared p = Circles.prepare(log, (String) c.leaf.get("op"), phone, ctr++, Collections.singletonList(c.leaf));
    Object r = AsksFlowTest.post(method, path, Circles.body(p.signed(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), p.message))), beside));
    if (r instanceof String) log.merge(AsksFlowTest.get(Circles.LOGS + "?since=" + log.since()));
    return r;
  }

  private void addTablet () throws Exception {
    JSONObject p = AsksFlowTest.get(Circles.APPROVERS + "/pending").getJSONObject("pending");
    AuditKeys.Change add = AuditKeys.add(log, p.getString("pub"), tabletAgree, DemoCircles.auditSeeds());
    Object r = send("POST", Circles.APPROVERS, add, add.beside);
    assertTrue(String.valueOf(r), r instanceof String);
  }

  private Map<String, String> served () throws Exception {
    return AuditKeys.agreePubs(log.state(), AsksFlowTest.get(Circles.AUDIT_KEYS), Collections.emptyList());
  }

  private static void refused (String why, Runnable r) {
    try {
      r.run();
    } catch (ProtoException expected) {
      return;
    }
    fail("not refused: " + why);
  }

  @Test public void aRemovedDeviceReadsNothingNew () throws Exception {
    addTablet();
    assertEquals(new HashSet<>(Arrays.asList(phone, tablet)), served().keySet());
    long now = System.currentTimeMillis();
    byte[] fresh = Proto.random(32);
    AuditKeys.Change out = AuditKeys.revoke(log, tablet, served(), DemoCircles.auditSeeds(), fresh, now);
    Map<String, Object> devices = m(m(out.beside.get("wraps")).get("devices"));
    assertEquals("the phone goes on, the tablet does not", Collections.singleton(phone), devices.keySet());
    assertEquals("a device already in gets the new one alone", hex(Collections.singletonList(fresh)),
      hex(AuditKeys.openSeeds(DemoCircles.deviceAgreeSeed(), AuditKeys.DEVICE, s(devices.get(phone)))));
    Object r = send("DELETE", Circles.APPROVERS + "/" + tablet, out, out.beside);
    assertTrue(String.valueOf(r), r instanceof String);
    JSONObject answer = AsksFlowTest.get(Circles.AUDIT_KEYS);
    AuditKeys.Learned mine = AuditKeys.learn(log.state(), answer, phone, DemoCircles.deviceAgreeSeed(), DemoCircles.auditSeeds());
    assertTrue(mine.whole);
    assertEquals(2, mine.seeds.size());
    assertEquals(Proto.hex(fresh), Proto.hex(mine.seeds.get(1)));
    assertFalse(AuditKeys.missing(log.state(), mine.seeds, now));
    assertTrue("without it, it would read nothing new", AuditKeys.missing(log.state(), DemoCircles.auditSeeds(), now));
    AuditKeys.Learned its = AuditKeys.learn(log.state(), answer, tablet, DemoCircles.scalar("tablet-agree"), Collections.emptyList());
    assertTrue(AuditKeys.missing(log.state(), its.seeds, now));
    // what was sealed before and after opens with the list, whichever key it was
    String before = Seal.seal(AuditKeys.pubOf(mine.seeds.get(0)), "digest", new byte[] {1}), after = Seal.seal(log.state().effectiveAuditPub(now), "digest", new byte[] {2});
    assertEquals(1, Seal.openAny(mine.seeds, "digest", before)[0]);
    assertEquals(2, Seal.openAny(mine.seeds, "digest", after)[0]);
    refused("the tablet opening it", () -> Seal.openAny(its.seeds, "digest", after));
  }

  /** The server lost a device's key: it is left out, the one he removes is out all the same, and he reads who is left. */
  @Test public void aLostKeyNeverKeepsADeviceIn () throws Exception {
    addTablet();
    AuditKeys.Change out = AuditKeys.revoke(log, phone, Collections.emptyMap(), DemoCircles.auditSeeds(), Proto.random(32), System.currentTimeMillis());
    assertTrue(m(m(out.beside.get("wraps")).get("devices")).isEmpty());
    Map<String, String> words = TestLog.words();
    words.put("audit_key.left_out", "{device} is left out");
    List<String> lines = SigningTest.texts(new Signing(log, CircleWords.of("en"), words::get).change("approver.revoke", Collections.singletonList(out.leaf), out.beside, null));
    assertEquals(tablet.substring(0, 8) + " is left out", lines.get(lines.size() - 1));
    words.remove("audit_key.left_out");
    lines = SigningTest.texts(new Signing(log, CircleWords.of("en"), words::get).change("approver.revoke", Collections.singletonList(out.leaf), out.beside, null));
    assertTrue("named without the word too: " + lines, lines.get(lines.size() - 1).startsWith(tablet.substring(0, 8)));
  }

  /** A device that came after he opened the page stays and gets the new key: he reads its name before he signs. */
  @Test public void aDeviceHeWasNotShownIsNamed () throws Exception {
    addTablet();
    AuditKeys.Change out = AuditKeys.revoke(log, phone, served(), DemoCircles.auditSeeds(), Proto.random(32), System.currentTimeMillis());
    Signing s = TestLog.signing(log);
    int lines = s.change("approver.revoke", Collections.singletonList(out.leaf), out.beside, null).lines.size();
    for (List<String> shown : Arrays.asList(Arrays.asList(phone, tablet), Collections.singletonList(phone))) {
      List<Signing.Line> read = s.change("approver.revoke", Collections.singletonList(out.leaf), out.beside, new Signing.Beside().devices(shown)).lines;
      assertEquals(shown + "", lines + 2 - shown.size(), read.size());
      if (shown.size() == 1) {
        assertEquals(tablet.substring(0, 8), read.get(lines).title);
        assertEquals(TestLog.words().get("line.device.registered"), read.get(lines).detail);
      }
    }
    // one that is out already is no news
    AuditKeys.Change first = AuditKeys.revoke(log, tablet, served(), DemoCircles.auditSeeds(), Proto.random(32), System.currentTimeMillis());
    assertTrue(send("DELETE", Circles.APPROVERS + "/" + tablet, first, first.beside) instanceof String);
    AuditKeys.Change next = AuditKeys.revoke(log, phone, served(), DemoCircles.auditSeeds(), Proto.random(32), System.currentTimeMillis());
    assertEquals(1, TestLog.signing(log).change("approver.revoke", Collections.singletonList(next.leaf), next.beside, new Signing.Beside().devices(Collections.singletonList(phone))).lines.size());
  }

  @Test public void onlyTheFilesTheChangeNamesGoWithIt () throws Exception {
    addTablet();
    long now = System.currentTimeMillis();
    Chains.State st = log.state();
    AuditKeys.Change out = AuditKeys.revoke(log, tablet, served(), DemoCircles.auditSeeds(), Proto.random(32), now);
    Map<String, Object> body = m(out.leaf.get("body")), wraps = m(out.beside.get("wraps"));
    assertEquals(Collections.emptyList(), AuditKeys.check(st, "approver.revoke", body, "", out.beside, now));
    refused("no wraps", () -> AuditKeys.check(st, "approver.revoke", body, "", null, now));
    refused("a file it does not name", () -> AuditKeys.check(st, "approver.revoke", body, "", DemoCircles.m("wraps", wraps, "agree_pub", tabletAgree), now));
    AuditKeys.Change other = AuditKeys.revoke(log, tablet, served(), DemoCircles.auditSeeds(), Proto.random(32), now);
    refused("another change's wraps", () -> AuditKeys.check(st, "approver.revoke", body, "", other.beside, now));
    // the one he removes among them, by its hash right
    Map<String, Object> more = new LinkedHashMap<>(m(wraps.get("devices")));
    more.put(tablet, AuditKeys.sealSeeds(tabletAgree, AuditKeys.DEVICE, DemoCircles.auditSeeds()));
    refused("a wrap for the removed device", () -> withWraps(st, body, DemoCircles.m("v", 1L, "devices", more, "recovery", wraps.get("recovery")), now));
    refused("none for the recovery key", () -> withWraps(st, body, DemoCircles.m("v", 1L, "devices", wraps.get("devices"), "recovery", DemoCircles.m()), now));
    refused("another version", () -> withWraps(st, body, DemoCircles.m("v", 2L, "devices", wraps.get("devices"), "recovery", wraps.get("recovery")), now));
    assertTrue("and the server refuses them", send("DELETE", Circles.APPROVERS + "/" + tablet, out, other.beside) instanceof SusException);
    assertTrue("so it does without any", send("DELETE", Circles.APPROVERS + "/" + tablet, out, null) instanceof SusException);
    // a new device's key is the one its record names
    AuditKeys.Change add = AuditKeys.add(log, Proto.pubOfScalar(Enrolment.newScalar()), tabletAgree, DemoCircles.auditSeeds());
    refused("another key-agreement key", () -> AuditKeys.check(st, "approver.add", m(add.leaf.get("body")), "",
      DemoCircles.m("wraps", add.beside.get("wraps"), "agree_pub", Seal.pub(Proto.random(32))), now));
    refused("nothing to give it", () -> AuditKeys.add(log, Proto.pubOfScalar(Enrolment.newScalar()), tabletAgree, Collections.singletonList(Proto.random(32))));
    refused("a key-agreement key of the old kind", () -> AuditKeys.add(log, Proto.pubOfScalar(Enrolment.newScalar()), Proto.pubOfScalar(Enrolment.newScalar()), DemoCircles.auditSeeds()));
  }

  private static void withWraps (Chains.State st, Map<String, Object> body, Map<String, Object> wraps, long now) {
    Map<String, Object> b = new LinkedHashMap<>(body);
    b.put("wraps_sha256", Proto.dhash(wraps));
    AuditKeys.check(st, "approver.revoke", b, "", DemoCircles.m("wraps", wraps), now);
  }

  /** The server's answer is not believed: a wrap counts only in the file the record names, a new key only when it is the record's. */
  @Test public void aWrapTheChainDoesNotNameIsNotLearnt () throws Exception {
    addTablet();
    byte[] wrong = Proto.random(32);
    AuditKeys.Change out = AuditKeys.revoke(log, tablet, served(), DemoCircles.auditSeeds(), Proto.random(32), System.currentTimeMillis());
    // signed with a seed in the wrap that is not the one audit_pub names
    Map<String, Object> devices = DemoCircles.m(phone, AuditKeys.sealSeeds(Seal.pub(DemoCircles.deviceAgreeSeed()), AuditKeys.DEVICE, Collections.singletonList(wrong)));
    Map<String, Object> wraps = DemoCircles.m("v", 1L, "devices", devices, "recovery", m(out.beside.get("wraps")).get("recovery")), body = m(out.leaf.get("body"));
    body.put("wraps_sha256", Proto.dhash(wraps));
    assertTrue(send("DELETE", Circles.APPROVERS + "/" + tablet, out, DemoCircles.m("wraps", wraps)) instanceof String);
    AuditKeys.Learned got = AuditKeys.learn(log.state(), AsksFlowTest.get(Circles.AUDIT_KEYS), phone, DemoCircles.deviceAgreeSeed(), DemoCircles.auditSeeds());
    assertFalse("said", got.whole);
    assertEquals("and what it had stays", hex(DemoCircles.auditSeeds()), hex(got.seeds));
    // the tablet's own wrap, in a file that is not the one its record names
    JSONObject answer = AsksFlowTest.get(Circles.AUDIT_KEYS);
    byte[] agree = DemoCircles.scalar("tablet-agree");
    assertEquals(1, AuditKeys.learn(log.state(), answer, tablet, agree, Collections.emptyList()).seeds.size());
    answer.getJSONArray("generations").getJSONObject(0).getJSONObject("wraps").getJSONObject("recovery").put(hash(tabletAgree), "x");
    got = AuditKeys.learn(log.state(), answer, tablet, agree, Collections.emptyList());
    assertFalse(got.whole);
    assertTrue(got.seeds.isEmpty());
    // a file the server lost is no fault of the others
    answer = AsksFlowTest.get(Circles.AUDIT_KEYS);
    answer.getJSONArray("generations").getJSONObject(1).put("wraps", JSONObject.NULL);
    got = AuditKeys.learn(log.state(), answer, tablet, agree, Collections.emptyList());
    assertTrue(got.whole);
    assertEquals(1, got.seeds.size());
  }

  @Test public void aDevicesKeyIsTheOneTheChainNames () throws Exception {
    addTablet();
    JSONObject answer = AsksFlowTest.get(Circles.AUDIT_KEYS);
    assertEquals(tabletAgree, AuditKeys.agreePubs(log.state(), answer, Collections.emptyList()).get(tablet));
    String own = Seal.pub(Proto.random(32));
    answer.getJSONObject("agree_pubs").put(tablet, own).put(phone, 7);
    assertTrue("the server's own key under its name", AuditKeys.agreePubs(log.state(), answer, Collections.emptyList()).isEmpty());
    assertEquals("the copy kept from before still counts", Collections.singletonMap(tablet, tabletAgree), AuditKeys.agreePubs(log.state(), answer, Arrays.asList(tabletAgree, own)));
    assertTrue(AuditKeys.agreePubs(log.state(), null, Collections.emptyList()).isEmpty());
  }

  /** A seed is kept before its change is sent: the newest few that no record names yet, beside every one the chain knows. */
  @Test public void aSeedDrawnForAChangeIsKeptUntilTheChainNamesIt () throws Exception {
    addTablet();
    List<byte[]> held = new ArrayList<>(DemoCircles.auditSeeds());
    byte[] fresh = Proto.random(32);
    held.add(fresh);
    assertEquals(hex(held), hex(AuditKeys.kept(log.state(), held)));
    assertEquals("not one of his audit keys yet", hex(DemoCircles.auditSeeds()), hex(AuditKeys.known(log.state(), held)));
    AuditKeys.Change out = AuditKeys.revoke(log, tablet, served(), held, fresh, System.currentTimeMillis());
    assertTrue(send("DELETE", Circles.APPROVERS + "/" + tablet, out, out.beside) instanceof String);
    for (int i = 0; i < 12; i++) held.add(Proto.random(32));
    List<String> kept = hex(AuditKeys.kept(log.state(), held));
    assertEquals(2 + AuditKeys.DRAFTS, kept.size());
    assertEquals("the chain's own first, then the newest drafts", hex(held).subList(0, 2), kept.subList(0, 2));
    assertEquals(hex(held).subList(held.size() - AuditKeys.DRAFTS, held.size()), kept.subList(2, kept.size()));
    assertEquals(hex(held).subList(0, 2), hex(AuditKeys.known(log.state(), held)));
    assertNotEquals(hex(DemoCircles.auditSeeds()), hex(AuditKeys.known(log.state(), held)));
  }
}
