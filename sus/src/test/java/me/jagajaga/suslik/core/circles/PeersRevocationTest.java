/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import me.jagajaga.suslik.core.SusException;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.PrivateKey;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The pre-signed revocation (docs/CIRCLES.md §10.7, the phase 4 contract's last section): federation's wrap vector
 * (federation/vectors/revocation-wrap.json, copied byte for byte) opens with the app's own HPKE; peer.revocation's
 * chain, obj and body, exactly; that the demo's stand-in checks it and never appends it; and that a notice is kept only
 * when it is this Suslik's own, signed by its root, and is posted only to a peer's https federation endpoint.
 */
// feature: peers.revoke
public class PeersRevocationTest {
  CircleLog log;
  String key;
  /** Approvals are never appended, so the chains' counter does not move: the phone keeps its own (as SusApproverKey does). */
  int sent;

  @Before public void world () throws Exception {
    DemoCircles.setState("ready");
    refresh();
    key = Proto.keyId(DemoCircles.devicePub());
  }

  void refresh () throws Exception {
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(new JSONObject((String) DemoCircles.answer("GET", Circles.LOGS, null)));
  }

  String body (Map<String, Object> leaf) {
    Proto.Prepared p = Circles.prepare(log, "peer.revocation", key, log.maxCounter(key) + 1 + sent++, Collections.singletonList(leaf));
    return Peers.requestBody(p.signed(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), p.message))), null);
  }

  static Map<String, Object> vector () throws Exception {
    String json = new String(Files.readAllBytes(PeersTest.FED.resolve("revocation-wrap.json")), StandardCharsets.UTF_8);
    return Dcbor.map(Dcbor.fromJson(json), "the vector");
  }

  @Test public void theCopyIsFederations () throws Exception {
    String want = null;
    for (String l : Files.readAllLines(PeersTest.FED.resolve("SOURCE"))) {
      if (l.startsWith("sha256 revocation-wrap.json ")) want = l.substring("sha256 revocation-wrap.json ".length()).trim();
    }
    assertEquals("revocation-wrap.json differs from federation's as SOURCE pins it", want,
      Proto.hex(Proto.sha256(Files.readAllBytes(PeersTest.FED.resolve("revocation-wrap.json")))));
  }

  @Test public void theVectorOpensWithTheAppsHpke () throws Exception {
    Map<String, Object> v = vector();
    PrivateKey priv = Proto.privFromScalar(Proto.unhex((String) v.get("scalar_hex")));
    assertEquals(v.get("agree_pub"), Proto.pubOfScalar(Proto.unhex((String) v.get("scalar_hex"))));
    assertEquals(Peers.REVOCATION_INFO, v.get("info"));
    byte[] pt = Seal.openP256(Seal.agreement(priv), (String) v.get("agree_pub"), Peers.REVOCATION_INFO, (String) v.get("sealed"));
    assertEquals(v.get("plaintext"), new String(pt, StandardCharsets.UTF_8));
    // the audit wrap's info, a flipped byte, or another key: nothing opens
    for (String info : new String[] {Seal.AUDIT_WRAP_INFO, "suslik-revocation-wrap-v2"}) {
      try {
        Seal.openP256(Seal.agreement(priv), (String) v.get("agree_pub"), info, (String) v.get("sealed"));
        fail(info);
      } catch (ProtoException expected) { }
    }
    byte[] blob = Proto.unb64u((String) v.get("sealed"));
    blob[blob.length - 1] ^= 1;
    try {
      Seal.openP256(Seal.agreement(priv), (String) v.get("agree_pub"), Peers.REVOCATION_INFO, Proto.b64u(blob));
      fail("tampered");
    } catch (ProtoException expected) { }
    byte[] other = Enrolment.newScalar();
    try {
      Seal.openP256(Seal.agreement(Proto.privFromScalar(other)), (String) v.get("agree_pub"), Peers.REVOCATION_INFO, (String) v.get("sealed"));
      fail("another key");
    } catch (ProtoException expected) { }
  }

  @Test public void theLeafIsExactlyTheContracts () throws Exception {
    String agree = (String) vector().get("agree_pub");
    Map<String, Object> leaf = Peers.revocationLeaf(log, agree);
    assertEquals("changes", leaf.get("chain"));
    assertEquals("peer.revocation", leaf.get("op"));
    assertEquals("revocation:" + Proto.hex(Proto.sha256(Proto.unb64u(agree))).substring(0, 32), leaf.get("obj"));
    assertEquals(Circles.m("agree_pub", agree), leaf.get("body"));
    for (String bad : new String[] {null, "", agree.substring(1), agree.substring(0, 86) + "A", Proto.b64u(new byte[65])}) {
      try {
        Peers.revocationLeaf(log, bad);
        fail(String.valueOf(bad));
      } catch (ProtoException expected) { }
    }
  }

  @Test public void theDemoWrapsItsOwnSignedNoticeAndNeverAppendsTheApproval () throws Exception {
    byte[] scalar = Enrolment.newScalar();
    String agree = Proto.pubOfScalar(scalar);
    int before = log.state().records.get("changes").size();
    Object a = DemoCircles.answer("POST", Peers.REVOCATION, body(Peers.revocationLeaf(log, agree)));
    assertTrue(String.valueOf(a), a instanceof String);
    JSONObject o = new JSONObject((String) a);
    String self = Peers.selfFp(log);
    assertEquals(self, o.getString("fp"));
    String notice = Peers.openRevocation(Seal.agreement(Proto.privFromScalar(scalar)), agree, o.getString("wrapped"), self);
    Map<String, Object> n = Dcbor.map(Dcbor.fromJson(notice), "notice");
    assertEquals(new java.util.HashSet<>(Arrays.asList("kind", "signed", "sig")), n.keySet());
    assertEquals(self, Dcbor.map(n.get("signed"), "signed").get("fp"));
    refresh();
    assertEquals("an approval only", before, log.state().records.get("changes").size());
    // the same envelope again is a replay
    String again = body(Peers.revocationLeaf(log, agree));
    Object first = DemoCircles.answer("POST", Peers.REVOCATION, again);
    assertTrue(String.valueOf(first), first instanceof String);
    assertTrue("a replay", DemoCircles.answer("POST", Peers.REVOCATION, again) instanceof SusException);
    // any other op under the route is refused
    Object wrong = DemoCircles.answer("POST", Peers.REVOCATION, body(Peers.rejoin(log, DemoPeers.group("dana"))));
    assertTrue(String.valueOf(wrong), wrong instanceof SusException);
  }

  @Test public void aNoticeIsKeptOnlyWhenItIsOursAndSigned () throws Exception {
    String self = DemoPeers.selfFp();
    String good = DemoPeers.notice();
    Peers.checkNotice(good, self);
    try {
      Peers.checkNotice(good, Peers.fp(DemoPeers.root("dana")));
      fail("another Suslik's");
    } catch (ProtoException expected) { }
    JSONObject o = new JSONObject(good);
    String[] mutants = {
      new JSONObject(good).put("kind", "epoch_mismatch").toString(),
      new JSONObject(good).put("extra", 1).toString(),
      new JSONObject(good).put("sig", Proto.b64u(new byte[64])).toString(),
      new JSONObject(good).put("signed", o.getJSONObject("signed").put("ts", 1L)).toString(),
      new JSONObject(good).put("signed", new JSONObject(o.getJSONObject("signed").toString()).put("v", 2)).toString(),
      new JSONObject(good).put("signed", new JSONObject(o.getJSONObject("signed").toString()).put("fp", Peers.fp(DemoPeers.root("dana")))).toString(),
      new JSONObject(good).put("signed", new JSONObject(o.getJSONObject("signed").toString()).put("successor", "x")).toString(),
      "[]",
    };
    for (String bad : mutants) {
      try {
        Peers.checkNotice(bad, self);
        fail(bad);
      } catch (ProtoException expected) { }
    }
  }

  @Test public void theNoticeGoesOnlyToAPeersFederationEndpoint () {
    assertEquals("https://dana-demo.example/federation/v1/notice", Peers.noticeUrl("https://dana-demo.example/federation/v1"));
    assertEquals("https://tomas.example:8443/x/federation/v1/notice", Peers.noticeUrl("https://tomas.example:8443/x/federation/v1"));
    for (String bad : new String[] {null, "", "http://dana-demo.example/federation/v1", "https://dana-demo.example/",
      "https://dana-demo.example/federation/v1/", "https:///federation/v1", "https://a@dana-demo.example/federation/v1",
      "https://dana-demo.example/federation/v1?x=/federation/v1", "javascript://x/federation/v1"}) {
      assertNull(bad, Peers.noticeUrl(bad));
    }
    Map<String, Object> answer = Circles.m("peers", Arrays.asList(
      Circles.m("fp", "a", "endpoint", "https://dana-demo.example/federation/v1"),
      Circles.m("fp", "b", "endpoint", "https://dana-demo.example/federation/v1"),
      Circles.m("fp", "c", "endpoint", "http://bad.example/federation/v1"),
      Circles.m("fp", "d")));
    List<String> kept = Peers.endpoints(Arrays.asList("https://old-tomas.example/federation/v1", "nonsense"), answer);
    assertEquals(Arrays.asList("https://old-tomas.example/federation/v1", "https://dana-demo.example/federation/v1"), kept);
  }
}
