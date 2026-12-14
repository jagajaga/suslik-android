/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The parts of Suslik-to-Suslik pairing the app works out itself (docs/CIRCLES.md §10.4): fingerprints, the safety
 * number against federation's shared vectors (federation/vectors/safety.json, copied byte for byte), the safety QR, the
 * checks before a number is shown, and the invite code and its links.
 */
// feature: peers.verify, peers.pair
public class PeersTest {
  static final Path FED = Paths.get("src/test/resources/circles/federation");

  @SuppressWarnings("unchecked")
  static List<Map<String, Object>> cases () throws IOException {
    String json = new String(Files.readAllBytes(FED.resolve("safety.json")), StandardCharsets.UTF_8);
    List<Map<String, Object>> out = new ArrayList<>();
    for (Object o : Dcbor.list(Dcbor.map(Dcbor.fromJson(json), "vectors").get("cases"), "cases")) out.add((Map<String, Object>) o);
    return out;
  }

  @Test public void theCopyIsFederations () throws IOException {
    String want = null;
    for (String l : Files.readAllLines(FED.resolve("SOURCE"))) if (l.startsWith("sha256 safety.json ")) want = l.substring("sha256 safety.json ".length()).trim();
    assertEquals("safety.json differs from federation/vectors/safety.json as SOURCE pins it", want, Proto.hex(Proto.sha256(Files.readAllBytes(FED.resolve("safety.json")))));
  }

  @Test public void safetyNumbersMatchTheVectors () throws IOException {
    List<Map<String, Object>> cs = cases();
    assertTrue("at least three cases", cs.size() >= 3);
    for (Map<String, Object> c : cs) {
      byte[] a = Proto.unhex((String) c.get("root_a")), b = Proto.unhex((String) c.get("root_b"));
      assertEquals(c.get("fp_a"), Peers.fp(a));
      assertEquals(c.get("fp_b"), Peers.fp(b));
      List<String> n = Peers.safetyNumber(a, b);
      assertEquals(c.get("groups"), n);
      assertEquals("the same number on both phones", n, Peers.safetyNumber(b, a));
      assertEquals(12, n.size());
      for (String g : n) assertTrue(g, g.matches("[0-9]{5}"));
    }
  }

  @Test public void rootsAreSortedAsUnsignedBytes () {
    // 0x80 is below 0x7f as a signed byte: a signed compare would put these roots the other way round
    byte[] low = new byte[32], high = new byte[32];
    low[0] = 0x7f;
    high[0] = (byte) 0x80;
    assertEquals(Peers.safetyNumber(low, high), Peers.safetyNumber(high, low));
    assertTrue(Peers.compareUnsigned(low, high) < 0);
    assertNotEquals(Peers.safetyNumber(low, high), Peers.safetyNumber(low, low));
  }

  @Test public void theSafetyQrIsThePairSortedAsStrings () throws IOException {
    Map<String, Object> c = cases().get(0);
    String a = (String) c.get("fp_a"), b = (String) c.get("fp_b");
    String lo = a.compareTo(b) < 0 ? a : b, hi = a.compareTo(b) < 0 ? b : a;
    assertEquals("suslik-safety:1:" + lo + ":" + hi, Peers.safetyQr(a, b));
    assertEquals(Peers.safetyQr(a, b), Peers.safetyQr(b, a));
    assertEquals(Peers.QrMatch.MATCH, Peers.compareQr(Peers.safetyQr(b, a), a, b));
    assertEquals(Peers.QrMatch.MATCH, Peers.compareQr(" " + Peers.safetyQr(a, b) + "\n", b, a));
    String other = Peers.fp(new byte[32]);
    assertEquals(Peers.QrMatch.OTHER_PAIR, Peers.compareQr(Peers.safetyQr(a, other), a, b));
    assertEquals(Peers.QrMatch.NOT_SAFETY, Peers.compareQr("https://example.org", a, b));
    assertEquals(Peers.QrMatch.NOT_SAFETY, Peers.compareQr("suslik-safety:1:" + a.toUpperCase() + ":" + b, a, b));
    assertEquals(Peers.QrMatch.NOT_SAFETY, Peers.compareQr("suslik-safety:2:" + lo + ":" + hi, a, b));
    assertEquals(Peers.QrMatch.NOT_SAFETY, Peers.compareQr(null, a, b));
  }

  static Map<String, Object> answer (byte[] self, byte[] peer) {
    Map<String, Object> a = new LinkedHashMap<>();
    a.put("self", Circles.m("fp", Peers.fp(self), "root", Proto.b64u(self)));
    a.put("peer", Circles.m("fp", Peers.fp(peer), "root", Proto.b64u(peer)));
    a.put("version", 1L);
    a.put("verified", false);
    // what the server says the number is: never shown (here it is wrong on purpose)
    a.put("groups", new ArrayList<Object>(Arrays.asList("00000", "00000", "00000", "00000", "00000", "00000", "00000", "00000", "00000", "00000", "00000", "00000")));
    return a;
  }

  @SuppressWarnings("unchecked")
  @Test public void theNumberIsWorkedOutHereAfterEveryCheck () throws IOException {
    Map<String, Object> c = cases().get(1);
    byte[] self = Proto.unhex((String) c.get("root_a")), peer = Proto.unhex((String) c.get("root_b"));
    String sfp = Peers.fp(self), pfp = Peers.fp(peer);
    Peers.Safety ok = Peers.checkSafety(answer(self, peer), sfp, pfp);
    assertTrue(ok.ok());
    assertEquals("the app's own number, not the answer's groups", c.get("groups"), ok.groups);
    assertEquals(3, ok.lines().size());
    assertEquals(String.join(" ", ok.groups.subList(0, 4)), ok.lines().get(0));
    assertEquals(Peers.safetyQr(sfp, pfp), ok.qr());

    // a root that does not hash to its fingerprint
    Map<String, Object> swapped = answer(self, peer);
    ((Map<String, Object>) swapped.get("peer")).put("root", Proto.b64u(self));
    assertEquals(Peers.SafetyFailure.ROOT_MISMATCH, Peers.checkSafety(swapped, sfp, pfp).failure);
    Map<String, Object> shortRoot = answer(self, peer);
    ((Map<String, Object>) shortRoot.get("self")).put("root", Proto.b64u(Arrays.copyOf(self, 31)));
    assertEquals(Peers.SafetyFailure.ROOT_MISMATCH, Peers.checkSafety(shortRoot, sfp, pfp).failure);
    // our own root is not the one root.pin pinned (or nothing is pinned)
    assertEquals(Peers.SafetyFailure.NOT_PINNED, Peers.checkSafety(answer(self, peer), pfp, pfp).failure);
    assertEquals(Peers.SafetyFailure.NOT_PINNED, Peers.checkSafety(answer(self, peer), null, pfp).failure);
    // an answer about another Suslik
    assertEquals(Peers.SafetyFailure.OTHER_PEER, Peers.checkSafety(answer(self, peer), sfp, Peers.fp(new byte[32])).failure);
    // a version this app does not know
    Map<String, Object> v2 = answer(self, peer);
    v2.put("version", 2L);
    assertEquals(Peers.SafetyFailure.VERSION, Peers.checkSafety(v2, sfp, pfp).failure);
    // a broken answer fails closed
    Map<String, Object> broken = answer(self, peer);
    broken.remove("peer");
    assertFalse(Peers.checkSafety(broken, sfp, pfp).ok());
  }

  @Test public void onlyACheckedNumberIsVerified () {
    try {
      Peers.verifyLeaf(new CircleLog("x"), Peers.refused(Peers.SafetyFailure.ROOT_MISMATCH));
      fail("a refused number signs nothing");
    } catch (ProtoException expected) {
      // fine
    }
  }

  // ------------------------------------------------------------------------------------------ the invite code

  static String code (Map<String, Object> payload) {
    return Proto.b64u(Dcbor.encode(payload));
  }

  static Map<String, Object> payload () {
    return Circles.m("v", 1L, "endpoint", "https://lea-brandt.example/federation/v1", "group", Proto.b64u(new byte[32]),
      "token", Proto.b64u(new byte[16]), "fp", Peers.fp(new byte[32]), "suite", 77L);
  }

  @Test public void anInviteDecodes () {
    String c = code(payload());
    Peers.Invite inv = Peers.decode(c);
    assertEquals(Peers.fp(new byte[32]), inv.fp);
    assertEquals(Proto.b64u(new byte[32]), inv.group);
    assertEquals("lea-brandt.example", inv.host());
    assertEquals(c, inv.code);
    assertEquals(Peers.fp(DemoPeers.root("lea")), Peers.decode(DemoPeers.demoInviteCode()).fp);
  }

  static void refused (Peers.InviteFailure want, String code) {
    try {
      Peers.decode(code);
      fail("decoded " + code);
    } catch (Peers.InviteRefused e) {
      assertEquals(want, e.failure);
    }
  }

  @Test public void anotherSuiteIsRefusedWithItsOwnReason () {
    Map<String, Object> p = payload();
    p.put("suite", 1L);
    refused(Peers.InviteFailure.SUITE, code(p));
  }

  @Test public void aMangledInviteIsRefused () {
    refused(Peers.InviteFailure.BAD, null);
    refused(Peers.InviteFailure.BAD, "short");
    refused(Peers.InviteFailure.BAD, code(payload()) + "!");
    String c = code(payload());
    refused(Peers.InviteFailure.BAD, c.substring(0, c.length() - 7));
    for (String k : new String[] {"v", "endpoint", "group", "token", "fp", "suite"}) {
      Map<String, Object> p = payload();
      p.remove(k);
      refused(Peers.InviteFailure.BAD, code(p));
    }
    Map<String, Object> http = payload();
    http.put("endpoint", "http://lea-brandt.example/federation/v1");
    refused(Peers.InviteFailure.BAD, code(http));
    Map<String, Object> shortGroup = payload();
    shortGroup.put("group", Proto.b64u(new byte[16]));
    refused(Peers.InviteFailure.BAD, code(shortGroup));
    Map<String, Object> upper = payload();
    upper.put("fp", Peers.fp(new byte[32]).toUpperCase());
    refused(Peers.InviteFailure.BAD, code(upper));
    Map<String, Object> extra = payload();
    extra.put("do", "something");
    refused(Peers.InviteFailure.BAD, code(extra));
  }

  @Test public void theCodeIsReadFromEveryFormOfTheLink () {
    String c = code(payload());
    for (String link : new String[] {c, "suslik://peer#" + c, "suslik://peer?c=" + c, "suslik-exp://peer?c=" + c, "suslik-exp://peer#" + c,
      "SUSLIK://peer#" + c, "https://alex.example/peer#" + c, "https://alex.example:8443/base/peer#" + c, "  https://alex.example/peer#" + c + "\n",
      "suslik://peer/?c=" + c}) {
      assertEquals(link, c, Peers.codeOf(link));
    }
    for (String link : new String[] {"suslik://peer", "suslik://peer#", "suslik://pair?code=" + c, "https://alex.example/pair#" + c,
      "http://alex.example/peer#" + c, "https://alex.example/peer?c=abc#", "suslik://people#" + c, "javascript:alert(1)//peer#" + c, null}) {
      assertNull(link, Peers.codeOf(link));
    }
  }

  @Test public void theInviteLinkKeepsTheCodeInTheFragment () {
    String c = code(payload());
    assertEquals("https://alex.example/peer#" + c, Peers.link("alex.example", c));
    assertEquals("https://alex.example/base/peer#" + c, Peers.link("https://alex.example/base/", c));
    assertEquals(c, Peers.codeOf(Peers.link("https://alex.example", c)));
    for (String bad : new String[] {"http://alex.example", "alex.example?x=1", "alex.example#x", ""}) {
      try {
        Peers.link(bad, c);
        fail(bad);
      } catch (ProtoException expected) {
        // fine
      }
    }
  }

  @Test public void ourOwnInviteMustNameOurRoot () {
    Map<String, Object> p = payload();
    String c = code(p), self = (String) p.get("fp");
    assertEquals(self, Peers.checkOwnInvite(c, p, self).fp);
    try {
      Peers.checkOwnInvite(c, p, Peers.fp(new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32}));
      fail("another Suslik's invite is never shown as ours");
    } catch (Peers.InviteRefused expected) {
      // fine
    }
    Map<String, Object> other = payload();
    other.put("group", Proto.b64u(Proto.sha256(new byte[] {1})));
    try {
      Peers.checkOwnInvite(c, other, self);
      fail("the code must be the payload the answer names");
    } catch (Peers.InviteRefused expected) {
      // fine
    }
  }

  @Test public void theSusLinkIsAPeerLink () {
    String c = code(payload());
    me.jagajaga.suslik.core.SusLink l = me.jagajaga.suslik.core.SusLink.parse("suslik://peer?c=" + c);
    assertEquals(me.jagajaga.suslik.core.SusLink.Kind.PEER, l.kind);
    assertEquals(c, l.id);
    assertEquals("suslik://peer#" + c, l.toUri());
    assertEquals(c, me.jagajaga.suslik.core.SusLink.parse(l.toUri()).id);
    assertEquals(c, me.jagajaga.suslik.core.SusLink.parse("suslik-exp://peer?c=" + c).id);
    assertNull(me.jagajaga.suslik.core.SusLink.parse("suslik://peer#tooshort"));
    assertEquals("suslik://asks", me.jagajaga.suslik.core.SusLink.asks().toUri());
  }

  @Test public void anAskIsOneToAThousandCharacters () {
    assertFalse(Peers.askable(""));
    assertFalse(Peers.askable("   "));
    assertTrue(Peers.askable("Free on Friday?"));
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < 1000; i++) sb.appendCodePoint(0x1F600);
    assertTrue("1000 code points, 2000 UTF-16 units", Peers.askable(sb.toString()));
    sb.append('x');
    assertFalse(Peers.askable(sb.toString()));
  }

  @Test public void aPeerIsShownByTheAddressItsEndpointNames () {
    assertEquals("fed.vell.example", Peers.host("https://fed.vell.example/federation/v1"));
    assertEquals("mira-holt.example:8443", Peers.host("https://Mira-Holt.example:8443/federation/v1"));
    assertEquals("dana-kirsch.example", Peers.host("https://dana-kirsch.example"));
    for (String bad : new String[] {null, "", "http://vell.example/federation/v1", "https:///federation/v1",
        "https://user@vell.example/federation/v1", "https://vell example/federation/v1", "https://vell.example?x/federation/v1",
        "https://\u202evell.example/federation/v1", "ftp://vell.example/"}) {
      assertNull(String.valueOf(bad), Peers.host(bad));
    }
  }
}
