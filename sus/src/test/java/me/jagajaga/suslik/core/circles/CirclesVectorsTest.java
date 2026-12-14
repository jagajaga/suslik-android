/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.PrivateKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The app's crypto core against every file of jagajaga/suslik frontdesk/vectors/ (copied to
 * src/test/resources/circles/vectors, pinned by SOURCE), plus the app's own recovery-blob vector.
 */
// feature: approvers.manage
public class CirclesVectorsTest {
  static final File DIR = new File("src/test/resources/circles/vectors");

  @SuppressWarnings("unchecked")
  static Map<String, Object> vec (String name) throws IOException {
    return (Map<String, Object>) Dcbor.fromJson(new String(Files.readAllBytes(new File(DIR, name).toPath()), StandardCharsets.UTF_8));
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> m (Object o) {
    return (Map<String, Object>) o;
  }

  @SuppressWarnings("unchecked")
  static List<Object> l (Object o) {
    return (List<Object>) o;
  }

  static String s (Object o) {
    return (String) o;
  }

  @Test public void theCopyIsTheUpstreamCopyByteForByte () throws IOException {
    List<String> lines = Files.readAllLines(new File(DIR, "SOURCE").toPath());
    TreeSet<String> pinned = new TreeSet<>();
    for (String line : lines) {
      if (!line.startsWith("sha256 ")) continue;
      String[] p = line.split(" ");
      byte[] b = Files.readAllBytes(new File(DIR, p[1]).toPath());
      assertEquals(p[1] + " differs from the copy SOURCE pins: run scripts/sync-circles-vectors.sh, never edit it", p[2], Proto.hx(b));
      pinned.add(p[1]);
    }
    TreeSet<String> files = new TreeSet<>();
    for (String f : DIR.list()) if (f.endsWith(".json")) files.add(f);
    assertEquals("every vector file is pinned in SOURCE", files, pinned);
    assertArrayEquals("the app's own words (src/main/resources/circles/words.json) are the vectors' words.json",
      Files.readAllBytes(new File(DIR, "words.json").toPath()), Files.readAllBytes(new File("src/main/resources/circles/words.json").toPath()));
    assertTrue(pinned.containsAll(Arrays.asList("words.json", "asker.json", "chain.json", "component.json", "dcbor.json", "envelope.json", "keys.json", "seal.json")));
  }

  @Test public void dcbor () throws IOException {
    Map<String, Object> v = vec("dcbor.json");
    for (Object o : l(v.get("ok"))) {
      Map<String, Object> c = m(o);
      assertEquals(c.get("cbor_hex"), Proto.hex(Dcbor.encode(c.get("json"))));
      Object back = Dcbor.decode(Proto.unhex(s(c.get("cbor_hex"))));
      assertEquals(c.get("cbor_hex"), Proto.hex(Dcbor.encode(back)));
    }
    for (Object o : l(v.get("bad_json"))) {
      try {
        Dcbor.encode(Dcbor.fromJson(s(m(o).get("json"))));
        fail("accepted " + m(o).get("why"));
      } catch (ProtoException expected) { /* refused */ }
    }
    for (Object o : l(v.get("bad_cbor"))) {
      try {
        Dcbor.decode(Proto.unhex(s(m(o).get("cbor_hex"))));
        fail("decoded " + m(o).get("why"));
      } catch (ProtoException expected) { /* refused */ }
    }
  }

  @Test public void keys () throws IOException {
    for (Object o : l(vec("keys.json").get("keys"))) {
      Map<String, Object> k = m(o);
      byte[] scalar = Proto.unhex(s(k.get("priv_scalar_hex")));
      assertEquals(k.get("pub"), Proto.pubOfScalar(scalar));
      assertEquals(k.get("key_id"), Proto.keyId(s(k.get("pub"))));
      PrivateKey priv = Proto.privFromScalar(scalar);
      byte[] msg = "x".getBytes(StandardCharsets.UTF_8);
      String sig = Proto.signRaw(priv, msg);
      assertTrue(Proto.verifyRaw(s(k.get("pub")), msg, sig));
      assertFalse(Proto.verifyRaw(s(k.get("pub")), "y".getBytes(StandardCharsets.UTF_8), sig));
      assertEquals(k.get("pub"), Proto.pubOf(Proto.loadPub(s(k.get("pub")))));
    }
  }

  @Test public void base64urlHasOneSpelling () {
    assertArrayEquals(new byte[] {(byte) 0xfb}, Proto.unb64u("-w"));
    for (String bad : new String[] {"-x", "A", "ab=", "a+b", "a/b"}) {
      try {
        Proto.unb64u(bad);
        fail("accepted " + bad);
      } catch (ProtoException expected) { /* refused */ }
    }
    byte[] r = Proto.random(31);
    assertArrayEquals(r, Proto.unb64u(Proto.b64u(r)));
  }

  @Test public void envelopes () throws IOException {
    for (Object o : l(vec("envelope.json").get("cases"))) {
      Map<String, Object> c = m(o);
      Map<String, Object> env = m(c.get("env"));
      assertEquals(c.get("C_hex"), Proto.hex(Proto.commitment(env)));
      assertEquals(c.get("label"), new String(Proto.labelFor(s(env.get("op"))), StandardCharsets.US_ASCII));
      List<Object> leaves = l(c.get("leaves"));
      for (Object lo : leaves) {
        Map<String, Object> item = m(lo);
        byte[] lh = Proto.leafHash(m(item.get("leaf")));
        assertEquals(item.get("leaf_hash"), Proto.hex(lh));
        byte[] root = Proto.merkleRootFrom(lh, (Long) item.get("index"), l(item.get("path")));
        assertEquals(c.get("root_hex"), Proto.hex(root));
        assertEquals(c.get("msg_hex"), Proto.hex(Proto.envelopeMessage(env, root)));
        assertTrue(c.get("name") + ": leaf verifies",
          Proto.verifyLeaf(env, m(item.get("leaf")), (Long) item.get("index"), l(item.get("path")), s(c.get("sig")), s(c.get("pub"))));
        assertTrue("the page's check, from C alone", Proto.verifyPageLeaf(s(c.get("C_hex")), Proto.headsApprovers(env), s(env.get("op")),
          m(item.get("leaf")), (Long) item.get("index"), l(item.get("path")), s(c.get("sig")), s(c.get("pub"))));
      }
      Map<String, Object> first = m(leaves.get(0));
      for (Object to : l(c.get("tampered"))) {
        Map<String, Object> t = m(to);
        Map<String, Object> e2 = new LinkedHashMap<>(env);
        Map<String, Object> leaf = new LinkedHashMap<>(m(first.get("leaf")));
        long index = (Long) first.get("index");
        if (t.containsKey("env_patch")) e2.putAll(m(t.get("env_patch")));
        if (t.containsKey("leaf0_patch")) leaf.putAll(m(t.get("leaf0_patch")));
        if (t.containsKey("index0")) index = (Long) t.get("index0");
        assertFalse(c.get("name") + ": " + t.get("why"), Proto.verifyLeaf(e2, leaf, index, l(first.get("path")), s(c.get("sig")), s(c.get("pub"))));
      }
    }
  }

  /** The app's page leaf builder makes every decision page leaf of envelope.json byte for byte, from its fields. */
  @Test public void theAppsPageLeafIsTheVectors () throws IOException {
    int n = 0;
    for (Object o : l(vec("envelope.json").get("cases"))) {
      for (Object lo : l(m(o).get("leaves"))) {
        Map<String, Object> leaf = m(m(lo).get("leaf"));
        if (!"decision.page".equals(leaf.get("t"))) continue;
        assertEquals(Circles.PAGE_KEYS, leaf.keySet());
        Map<String, Object> mine = AskCard.pageLeaf(s(leaf.get("salt")), s(leaf.get("ask")), leaf.get("ask_sha256"), s(leaf.get("body_sha256")),
          leaf.get("to"), s(leaf.get("heads_approvers")));
        assertArrayEquals(Dcbor.encode(leaf), Dcbor.encode(mine));
        assertEquals(m(lo).get("leaf_hash"), Proto.hex(Proto.leafHash(mine)));
        n++;
      }
    }
    assertTrue("envelope.json has decision page leaves", n >= 2);
  }

  @Test public void theAppsOwnEnvelopeVerifiesThroughEveryLeafAndHidesTheBatchSize () throws IOException {
    Map<String, Object> k = m(l(vec("keys.json").get("keys")).get(0));
    PrivateKey priv = Proto.privFromScalar(Proto.unhex(s(k.get("priv_scalar_hex"))));
    Map<String, String> heads = new HashMap<>();
    for (String ch : Proto.CHAINS) heads.put(ch, Proto.hex(Proto.sha256(ch.getBytes(StandardCharsets.UTF_8))));
    Map<String, Object> env = Proto.newEnv("asks.decide", 1765700000000L, s(k.get("key_id")), 3, heads);
    List<Map<String, Object>> leaves = new ArrayList<>();
    for (int i = 0; i < 3; i++) {
      Map<String, Object> leaf = new LinkedHashMap<>();
      leaf.put("t", "decision.page");
      leaf.put("salt", Proto.salt());
      leaf.put("n", (long) i);
      leaves.add(leaf);
    }
    Proto.Prepared p = Proto.prepare(env, leaves, null);
    Map<String, Object> wire = p.signed(Proto.unb64u(Proto.signRaw(priv, p.message)));
    for (Object o : l(wire.get("leaves"))) {
      Map<String, Object> item = m(o);
      assertEquals(Proto.MERKLE_DEPTH, l(item.get("path")).size());
      assertTrue(Proto.verifyLeaf(env, m(item.get("leaf")), (Long) item.get("index"), l(item.get("path")), s(wire.get("sig")), s(k.get("pub"))));
    }
    // padding is random: the same leaves give another root
    assertNotEquals(Proto.hex(p.tree.root), Proto.hex(Proto.prepare(env, leaves, null).tree.root));
  }

  @Test public void componentSignature () throws IOException {
    Map<String, Object> v = vec("component.json");
    byte[] msg = Proto.componentMessage(s(v.get("component")), s(v.get("kind")), v.get("obj"));
    assertEquals(v.get("msg_hex"), Proto.hex(msg));
    assertTrue(Proto.componentVerify(s(v.get("pub")), s(v.get("component")), s(v.get("kind")), v.get("obj"), s(v.get("sig"))));
    assertFalse(Proto.componentVerify(s(v.get("pub")), s(v.get("component")), "slice", v.get("obj"), s(v.get("sig"))));
    assertFalse(Proto.componentVerify(s(v.get("pub")), "desk-gate", s(v.get("kind")), v.get("obj"), s(v.get("sig"))));
    Map<String, Object> other = new LinkedHashMap<>(m(v.get("obj")));
    other.put("state", "sent");
    assertFalse(Proto.componentVerify(s(v.get("pub")), s(v.get("component")), s(v.get("kind")), other, s(v.get("sig"))));
  }

  @Test public void sealOpensTheVectorAndRoundTrips () throws IOException {
    Map<String, Object> v = vec("seal.json");
    byte[] seed = Proto.unhex(s(v.get("seed_hex")));
    assertEquals(v.get("pub"), Seal.pub(seed));
    assertEquals(v.get("plaintext"), new String(Seal.open(seed, s(v.get("purpose")), s(v.get("sealed"))), StandardCharsets.UTF_8));
    try {
      Seal.open(seed, "digest", s(v.get("sealed")));
      fail("opened under another purpose");
    } catch (ProtoException expected) { /* refused */ }
    String mine = Seal.seal(s(v.get("pub")), "digest", "the 9th".getBytes(StandardCharsets.UTF_8));
    assertEquals("the 9th", new String(Seal.open(seed, "digest", mine), StandardCharsets.UTF_8));
    byte[] other = Proto.random(32);
    try {
      Seal.open(other, "digest", mine);
      fail("opened with another key");
    } catch (ProtoException expected) { /* refused */ }
  }

  @Test public void askers () throws IOException {
    Map<String, Object> v = vec("asker.json");
    Map<String, Object> ask = m(v.get("ask"));
    assertEquals(v.get("ask_cbor_hex"), Proto.hex(Dcbor.encode(ask)));
    assertEquals(v.get("ask_sha256"), Proto.askSha256(ask));
    Map<String, Object> w = m(v.get("webauthn"));
    assertEquals(w.get("challenge_b64u"), Proto.b64u(Proto.webauthnChallenge(s(w.get("gate_nonce")), (Long) w.get("ts"), s(v.get("ask_sha256")))));
    Map<String, Object> c = m(v.get("confirm"));
    assertEquals(c.get("cred_hash"), Proto.credHash(s(c.get("cred_pub"))));
    assertEquals(c.get("code"), Proto.confirmationCode(s(c.get("cred_pub")), s(c.get("asker")), s(c.get("nonce"))));
    Map<String, Object> t = m(v.get("typed_code"));
    assertEquals(t.get("code"), Proto.typedCode(Proto.unhex(s(t.get("secret_hex")))));
    assertArrayEquals(Proto.unhex(s(t.get("secret_hex"))), Proto.untypedCode(Proto.groupedCode(s(t.get("code"))).toLowerCase()));
    Map<String, Object> notNfc = new LinkedHashMap<>(ask);
    notNfc.put("text", "Zürich");
    try {
      Proto.askSha256(notNfc);
      fail("a question not in NFC");
    } catch (ProtoException expected) { /* refused */ }
  }

  static Map<String, List<byte[]>> chainRecords (Map<String, Object> v) {
    Map<String, List<byte[]>> recs = new HashMap<>();
    for (Object o : l(v.get("records"))) {
      byte[] raw = Proto.unhex(s(m(o).get("cbor_hex")));
      String chain = s(m(Dcbor.decode(raw)).get("chain"));
      recs.computeIfAbsent(chain, k -> new ArrayList<>()).add(raw);
    }
    return recs;
  }

  @Test public void chainReplay () throws Exception {
    Map<String, Object> v = vec("chain.json");
    byte[] genesis = Proto.unhex(s(v.get("genesis_hex")));
    Chains.State st = Chains.verify(genesis, chainRecords(v), null);
    assertEquals(v.get("fingerprint"), st.fingerprint);
    assertEquals(v.get("short_fingerprint"), Proto.shortFingerprint(st.fingerprint));
    assertEquals(m(v.get("heads")), new LinkedHashMap<String, Object>(st.heads));
    assertEquals(new TreeSet<>(l(v.get("valid_keys"))), new TreeSet<Object>(st.validKeys().keySet()));
    Map<String, Object> g = Chains.checkGenesis(genesis);
    assertEquals(g.get("hmac"), Proto.genesisMac(Proto.unhex(s(v.get("enrol_secret_hex"))), g));
    // the fingerprint is the committed genesis's hash (no ts, no salt: C), never the file's
    assertEquals(v.get("genesis_committed_hex"), Proto.hex(Dcbor.encode(Proto.committedGenesis(g))));
    assertEquals(v.get("fingerprint"), Proto.fingerprint(genesis));
    assertEquals(v.get("fingerprint"), Enrolment.fingerprint(g));
    assertFalse(Proto.hx(genesis).equals(v.get("fingerprint")));
    // a record's hash (so every head, and the heads.approvers a signer signs) is its committed form's, never the file's
    for (Object o : l(v.get("records"))) {
      Map<String, Object> r = m(o);
      Map<String, Object> rec = m(Dcbor.decode(Proto.unhex(s(r.get("cbor_hex")))));
      assertEquals(r.get("committed_hex"), Proto.hex(Dcbor.encode(Proto.committedRecord(rec))));
      assertEquals(r.get("hash"), Proto.recordHash(rec));
      assertFalse(Proto.hx(Proto.unhex(s(r.get("cbor_hex")))).equals(r.get("hash")));
    }
  }

  @Test public void chainRefusesTampering () throws Exception {
    Map<String, Object> v = vec("chain.json");
    byte[] genesis = Proto.unhex(s(v.get("genesis_hex")));
    Map<String, List<byte[]>> recs = chainRecords(v);
    // a record moved to another chain, a record dropped from before another, a flipped bit in a signature
    Map<String, List<byte[]>> moved = new HashMap<>();
    moved.put("changes", recs.get("release"));
    expectRefused(genesis, moved, "a record in the wrong chain");
    Map<String, List<byte[]>> noAdd = new HashMap<>();
    noAdd.put("release", recs.get("release"));
    expectRefused(genesis, noAdd, "a record signed by a key whose approver.add was cut");
    Map<String, Object> rec = m(Dcbor.decode(recs.get("release").get(0)));
    rec.put("sig", Proto.b64u(Proto.random(64)));
    Map<String, List<byte[]>> forged = new HashMap<>(recs);
    forged.put("release", Arrays.asList(Dcbor.encode(rec)));
    expectRefused(genesis, forged, "a forged signature");
    Map<String, Object> rec2 = m(Dcbor.decode(recs.get("release").get(0)));
    Map<String, Object> leaf = new LinkedHashMap<>(m(rec2.get("leaf")));
    leaf.put("base_version", 1L);
    rec2.put("leaf", leaf);
    Map<String, List<byte[]>> stale = new HashMap<>(recs);
    stale.put("release", Arrays.asList(Dcbor.encode(rec2)));
    expectRefused(genesis, stale, "a changed leaf");
    // the salt that commits ts is 128 bits, and there is one
    for (Object salt : new Object[] {Proto.b64u(new byte[8]), null}) {
      Map<String, Object> gm = new LinkedHashMap<>(m(Dcbor.decode(genesis)));
      if (salt == null) gm.remove("salt");
      else gm.put("salt", salt);
      try {
        Chains.checkGenesis(Dcbor.encode(gm));
        fail("a genesis salt of " + salt);
      } catch (Chains.ChainException expected) { /* refused */ }
    }
    byte[] g2 = genesis.clone();
    g2[g2.length - 1] ^= 1;
    try {
      Chains.verify(g2, recs, null);
      fail("a changed genesis");
    } catch (Chains.ChainException expected) { /* refused */ }
  }

  static void expectRefused (byte[] genesis, Map<String, List<byte[]>> recs, String why) {
    try {
      Chains.verify(genesis, recs, null);
      fail("accepted " + why);
    } catch (Chains.ChainException expected) { /* refused */ }
  }

  @Test public void theHeadAlarmFiresOnARollback () throws Exception {
    Map<String, Object> v = vec("chain.json");
    byte[] genesis = Proto.unhex(s(v.get("genesis_hex")));
    Chains.State st = Chains.verify(genesis, chainRecords(v), null);
    Map<String, long[]> seqs = new HashMap<>();
    Map<String, String> heads = new HashMap<>();
    for (String c : Proto.CHAINS) {
      seqs.put(c, new long[] {st.seq(c)});
      heads.put(c, st.heads.get(c));
    }
    assertTrue(Chains.behind(st, seqs, heads).isEmpty());
    Map<String, List<byte[]>> rolled = chainRecords(v);
    rolled.remove("release");
    Chains.State back = Chains.verify(genesis, rolled, null);
    assertEquals(Arrays.asList("release"), Chains.behind(back, seqs, heads));
  }

  @Test public void canonicalFormOfWhatPasses () throws IOException {
    for (Object o : l(vec("canonical.json").get("passes"))) {
      Map<String, Object> c = m(o);
      String out = Canonical.form(s(c.get("in")));
      assertEquals(String.valueOf(c.get("why")), c.get("out"), out);
      assertEquals(c.get("body_sha256"), AskCard.bodySha(out));
      assertEquals("the form is a fixed point", out, Canonical.form(out));
    }
  }

  @Test public void auditWrapOpensTheVectorAndRoundTrips () throws IOException {
    @SuppressWarnings("unchecked")
    Map<String, Object> v = (Map<String, Object>) Dcbor.fromJson(new String(Files.readAllBytes(new File("src/test/resources/circles/audit-wrap.json").toPath()), StandardCharsets.UTF_8));
    PrivateKey k = Proto.privFromScalar(Proto.unhex(s(v.get("agree_scalar_hex"))));
    assertEquals(v.get("agree_pub"), Proto.pubOfScalar(Proto.unhex(s(v.get("agree_scalar_hex")))));
    byte[] pt = Seal.openP256(Seal.agreement(k), s(v.get("agree_pub")), Seal.AUDIT_WRAP_INFO, s(v.get("sealed")));
    assertEquals(v.get("plaintext_hex"), Proto.hex(pt));
    List<byte[]> seeds = Enrolment.openAuditWrap(Seal.agreement(k), s(v.get("agree_pub")), s(v.get("sealed")));
    assertEquals(2, seeds.size());
    String mine = Enrolment.auditWrap(s(v.get("agree_pub")), seeds);
    assertEquals(Proto.hex(seeds.get(1)), Proto.hex(Enrolment.openAuditWrap(Seal.agreement(k), s(v.get("agree_pub")), mine).get(1)));
    PrivateKey other = Proto.privFromScalar(Enrolment.newScalar());
    try {
      Seal.openP256(Seal.agreement(other), s(v.get("agree_pub")), Seal.AUDIT_WRAP_INFO, mine);
      fail("opened with another key");
    } catch (ProtoException expected) { /* refused */ }
  }

  @Test public void theRelaysMacsBindKeyAndPins () {
    byte[] secret = Proto.random(16);
    String pub = Proto.pubOfScalar(Enrolment.newScalar()), agree = Proto.pubOfScalar(Enrolment.newScalar());
    String mac = Enrolment.pendingMac(secret, pub, agree);
    assertTrue(Enrolment.macOk(mac, Enrolment.pendingMac(secret, pub, agree)));
    assertFalse("a swapped approver key", Enrolment.macOk(mac, Enrolment.pendingMac(secret, agree, pub)));
    assertFalse("another secret", Enrolment.macOk(mac, Enrolment.pendingMac(Proto.random(16), pub, agree)));
    Map<String, Object> pins = new LinkedHashMap<>();
    pins.put("fingerprint", Proto.hx(new byte[] {1}));
    Map<String, Object> other = new LinkedHashMap<>();
    other.put("fingerprint", Proto.hx(new byte[] {2}));
    assertFalse(Enrolment.macOk(Enrolment.pinsMac(secret, pins), Enrolment.pinsMac(secret, other)));
  }

  @Test public void recoveryBlob () throws IOException {
    @SuppressWarnings("unchecked")
    Map<String, Object> v = (Map<String, Object>) Dcbor.fromJson(new String(Files.readAllBytes(new File("src/test/resources/circles/recovery.json").toPath()), StandardCharsets.UTF_8));
    for (Object o : l(v.get("cases"))) {
      Map<String, Object> c = m(o);
      int mKib = ((Long) c.get("m_kib")).intValue();
      if (mKib > 4096) {
        // the protocol's 256 MiB: only where the JVM has room (CI's shards may not); the small case covers the code
        Assume.assumeTrue(Runtime.getRuntime().maxMemory() > 768L << 20);
        assertEquals(Recovery.M_KIB, mKib);
      }
      Map<String, Object> blob = m(c.get("blob"));
      byte[] code = Proto.untypedCode(s(c.get("code")));
      Recovery.Derived d = Recovery.derived(code, Recovery.blobSalt(blob), ((Long) c.get("t")).intValue(), mKib);
      assertEquals(c.get("out_hex"), Proto.hex(Proto.concat(d.recoverySeed, d.blobKey)));
      assertEquals(c.get("recovery_pub_sha256"), Proto.hx(Proto.unb64u(d.recoveryPub())));
      Recovery.Contents got = Recovery.open(d, blob);
      Map<String, Object> plain = m(c.get("plain"));
      assertEquals(plain.get("recovery_approver"), Proto.hex(got.recoveryApprover));
      assertEquals(m(plain.get("pins")).get("components"), got.components);
      assertEquals(m(plain.get("pins")).get("recovery_pub"), got.recoveryPub);
      assertEquals(l(plain.get("audit_seeds")).get(0), Proto.hex(got.auditSeed()));
      Map<String, Object> forged = new LinkedHashMap<>(blob);
      byte[] ct = Proto.unb64u(s(blob.get("ct")));
      ct[0] ^= 1;
      forged.put("ct", Proto.b64u(ct));
      try {
        Recovery.open(d, forged);
        fail("a forged blob opened");
      } catch (ProtoException expected) { /* refused */ }
      // the app's own blob round-trips
      Map<String, Object> mine = Recovery.seal(d, Recovery.blobSalt(blob), got);
      assertEquals(Proto.hex(got.recoveryApprover), Proto.hex(Recovery.open(d, mine).recoveryApprover));
    }
  }

  // ------------------------------------------------------------------------------------------ render.json, sender-checks.json

  /** The server's renders: body and preview hash as dhash({"text": T}), the hash the app's leaves carry. */
  @Test public void renderHashesAreTheLeavesOwn () throws IOException {
    List<Object> cases = l(vec("render.json").get("cases"));
    assertTrue(cases.size() > 0);
    for (Object o : cases) {
      Map<String, Object> c = m(o);
      assertEquals(s(c.get("name")), c.get("body_sha256"), AskCard.bodySha(s(c.get("body"))));
      assertEquals(s(c.get("name")), c.get("preview_sha256"), AskCard.bodySha(s(c.get("preview"))));
    }
  }

  /**
   * The decisions desk-gate's sender checks: the chain replays here, every envelope's commitment is the app's, each
   * leaf verifies under its signer (all but the forged one), the sender leaf names its page leaf, an owner body is in
   * canonical form exactly where the sender says so, and the app's own leaves have the same fields.
   */
  @Test public void senderChecksDecisionsAreTheAppsShape () throws Exception {
    Map<String, Object> v = vec("sender-checks.json");
    Map<String, List<byte[]>> recs = new HashMap<>();
    for (Object o : l(v.get("records_hex"))) {
      byte[] raw = Proto.unhex(s(o));
      recs.computeIfAbsent(s(m(Dcbor.decode(raw)).get("chain")), k -> new ArrayList<>()).add(raw);
    }
    Chains.State st = Chains.verify(Proto.unhex(s(v.get("genesis_hex"))), recs, null);
    int decisions = 0, batchCases = 0;
    for (Object o : l(v.get("cases"))) {
      Map<String, Object> c = m(o);
      String name = s(c.get("name")), code = s(c.get("code"));
      // phase 3's automatic answers carry no device decision: the gate checks them alone (PROTOCOL.md §10)
      if (!(m(c.get("item")).get("decision") instanceof Map)) continue;
      decisions++;
      Map<String, Object> d = m(m(c.get("item")).get("decision"));
      Map<String, Object> env = m(d.get("env"));
      assertEquals(name, d.get("C"), Proto.hex(Proto.commitment(env)));
      String pub = st.approvers.get(s(env.get("key"))).pub;
      Map<String, Object> page = m(d.get("page")), sender = m(d.get("sender"));
      for (Map<String, Object> it : java.util.Arrays.asList(page, sender)) {
        boolean ok = Proto.verifyLeaf(env, m(it.get("leaf")), (Long) it.get("index"), l(it.get("path")), s(d.get("sig")), pub);
        assertEquals(name, !"bad_signature".equals(code), ok);
      }
      Map<String, Object> sl = m(sender.get("leaf"));
      assertEquals(name, Proto.hex(Proto.leafHash(m(page.get("leaf")))), sl.get("page_leaf"));
      if (sl.get("body") instanceof Map) {
        String text = s(m(sl.get("body")).get("text"));
        // a body the sender passes is already in canonical form (the hidden-character refusal is the server's)
        if (!"canonical_format".equals(code)) assertEquals(name, text, Canonical.form(text));
        // an owner body is the whole answer; an added sentence follows the template body, so it hashes on its own
        if ("owner".equals(sl.get("kind"))) assertEquals(name, AskCard.bodySha(text), sl.get("body_sha256"));
      }
      // the batch op: what the sender refuses there (an owner body, a held second step) the app never batches
      if (Circles.DECIDE.equals(env.get("op"))) {
        List<Map<String, Object>> mine = java.util.Arrays.asList(m(page.get("leaf")), sl);
        if ("ok".equals(code)) assertTrue(name, Circles.batchable(mine));
        if ("not_alone".equals(code) || "held".equals(code)) assertFalse(name, Circles.batchable(mine));
        batchCases++;
      }
    }
    assertTrue("no decisions in the vectors", decisions > 10);
    assertTrue("no batch cases in the vectors", batchCases >= 3);
    // the app's own template decision has exactly the fields of the sender's "ok" one
    Map<String, Object> ok = m(m(m(l(v.get("cases")).get(0)).get("item")).get("decision"));
    DemoCircles.setState("ready");
    CircleLog log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    AskCard card = AskCard.verify(CardRulesTest.item("ak_DANAAVAIL00000001"), log, new AsksFlowTest().keys(), System.currentTimeMillis(),
      new java.text.SimpleDateFormat("yyyy-MM-dd").format(new java.util.Date()));
    List<Map<String, Object>> mine = card.leaves(new AskCard.Send(), log.heads().get("approvers"));
    assertEquals(new java.util.TreeSet<>(m(m(ok.get("page")).get("leaf")).keySet()), new java.util.TreeSet<>(mine.get(0).keySet()));
    assertEquals(new java.util.TreeSet<>(m(m(ok.get("sender")).get("leaf")).keySet()), new java.util.TreeSet<>(mine.get(1).keySet()));
  }
}
