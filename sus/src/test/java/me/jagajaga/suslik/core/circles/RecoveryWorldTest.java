/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static me.jagajaga.suslik.core.circles.DemoCircles.m;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Recovery over a real chain and real blobs (a genesis of this app's own, a rotation, a cancelled one): only the blob in
 * force at that moment opens, only with its own code, and only when it pins the genesis this device is served.
 */
public class RecoveryWorldTest {
  // feature: approvers.recovery

  private static final long HOUR = 3600_000L;
  private static final int T = 1, M = 8;   // Argon2id at a test's cost

  private final long t0 = System.currentTimeMillis() - 10 * 24 * HOUR;
  /** When a rotation here was signed: the log settles one by the real clock, so its day has to be still running. */
  private final long at = System.currentTimeMillis() - 2 * HOUR;
  private final Enrolment.Material first = Enrolment.material(T, M);
  private static final String AGREE = Seal.pub(DemoCircles.deviceAgreeSeed());
  private Map<String, Object> genesis;
  private CircleLog log;

  @Before public void world () throws Exception {
    genesis = Enrolment.bundle(Proto.random(16), DemoCircles.devicePub(), AGREE, first, DemoCircles.components(), t0);
    log = served(genesis);
  }

  private static CircleLog served (Map<String, Object> genesis) throws Exception {
    CircleLog l = new CircleLog(Enrolment.fingerprint(genesis));
    l.merge(new JSONObject().put("genesis", Proto.b64u(Dcbor.encode(genesis))));
    assertTrue(l.verified());
    return l;
  }

  /** [leaf] signed by the key [scalar] at [ts], served as the approvers chain's next record. */
  private void sign (byte[] scalar, Map<String, Object> leaf, long ts) throws Exception {
    String key = Proto.keyId(Proto.pubOfScalar(scalar));
    Proto.Prepared p = Circles.prepare(log, (String) leaf.get("op"), key, log.maxCounter(key) + 1, Collections.singletonList(leaf), ts);
    Map<String, Object> wire = p.signed(Proto.unb64u(Proto.signRaw(Proto.privFromScalar(scalar), p.message)));
    Map<String, Object> item = Dcbor.map(Dcbor.list(wire.get("leaves"), "leaves").get(0), "a leaf");
    long seq = log.state().records.get("approvers").size() + 1L;
    Map<String, Object> rec = m("v", 1L, "chain", "approvers", "seq", seq, "prev", log.heads().get("approvers"), "env", wire.get("env"), "leaf", item.get("leaf"),
      "index", item.get("index"), "path", item.get("path"), "sig", wire.get("sig"));
    log.merge(new JSONObject().put("genesis", Proto.b64u(Dcbor.encode(genesis))).put("records", new JSONObject().put("approvers", new JSONArray().put(Proto.b64u(Dcbor.encode(rec)))))
      .put("from", new JSONObject().put("approvers", seq)));
  }

  private String open (Enrolment.Material with, byte[] blob, long now, boolean here) {
    try {
      Recovery.Contents c = Enrolment.opened(with.recoveryCode, blob, log.state(), now, here, T, M);
      assertArrayEquals(with.recoveryApprover, c.recoveryApprover);
      return "ok";
    } catch (Enrolment.PinException e) {
      return e.code;
    } catch (ProtoException e) {
      return e.getMessage();
    }
  }

  /** A new code as the app makes it, over the devices there are ([AGREE] is the phone's key). */
  private Enrolment.Rotation rotation () {
    return Enrolment.rotation(log, Collections.singletonList(first.auditSeed), Proto.keyId(first.recoveryApproverPub), agree(), at, Enrolment.material(T, M));
  }

  private static Map<String, String> agree () {
    return Collections.singletonMap(Proto.keyId(DemoCircles.devicePub()), AGREE);
  }

  private static final String NOT_IN_FORCE = "the recovery blob is not the one in force";

  @Test public void onlyTheGenesisBlobAndItsCode () {
    assertEquals("ok", open(first, first.blobBytes, t0 + HOUR, false));
    byte[] other = Enrolment.bundle(Proto.random(16), DemoCircles.devicePub(), AGREE, Enrolment.material(T, M), DemoCircles.components(), t0).toString().getBytes();
    assertEquals("the hash comes first", NOT_IN_FORCE, open(first, other, t0 + HOUR, false));
    try {
      Enrolment.opened(Recovery.newCode(), first.blobBytes, log.state(), t0 + HOUR, false, T, M);
      fail("another code opened it");
    } catch (ProtoException expected) { /* refused */ }
  }

  private static final byte[] TABLET = DemoCircles.scalar("tablet");
  private static final String TABLET_PUB = Proto.pubOfScalar(TABLET), TABLET_AGREE = Seal.pub(Proto.random(32));

  private Enrolment.Joining joining (byte[] code, String pub, String agree) throws Exception {
    return Enrolment.joining(code, new JSONObject().put("blob", Proto.b64u(first.blobBytes)), log, pub, agree, at + HOUR, T, M);
  }

  /** The approver.add of a recovery was taken and its answer lost: the code again finds this device there, and only pins. */
  @Test public void recoveringAgainAfterTheAnswerWasLost () throws Exception {
    Enrolment.Joining one = joining(first.recoveryCode, TABLET_PUB, TABLET_AGREE);
    assertEquals("approver.add", one.add.leaf.get("op"));
    assertArrayEquals(first.recoveryApprover, one.approver);
    sign(one.approver, one.add.leaf, at);
    assertTrue(Enrolment.onChain(log.state(), TABLET_PUB));
    Map<String, Object> again = AuditKeys.add(log, TABLET_PUB, TABLET_AGREE, one.seeds).leaf;
    try {
      sign(one.approver, again, at + HOUR);
      fail("the chain took the same key twice");
    } catch (Chains.ChainException expected) { /* so a second approver.add could never finish */ }
    Enrolment.Joining two = joining(first.recoveryCode, TABLET_PUB, TABLET_AGREE);
    assertNull("nothing to sign", two.add);
    assertEquals(AuditKeysTest.hex(one.seeds), AuditKeysTest.hex(two.seeds));
  }

  /** The device that set circles up, its set-up forgotten here: the code proves the genesis, and it only pins. */
  @Test public void theDeviceThatSetItUpComesBackWithTheCode () throws Exception {
    Enrolment.Joining j = joining(first.recoveryCode, DemoCircles.devicePub(), AGREE);
    assertNull(j.add);
    assertEquals(Collections.singletonList(Proto.hex(first.auditSeed)), AuditKeysTest.hex(j.seeds));
  }

  /** A removed device is not one that only has to pin. */
  @Test public void aRemovedDeviceIsNotThere () throws Exception {
    Enrolment.Joining j = joining(first.recoveryCode, TABLET_PUB, TABLET_AGREE);
    sign(j.approver, j.add.leaf, at);
    Map<String, String> stay = agree();
    sign(DemoCircles.scalar("phone"), AuditKeys.revoke(log, Proto.keyId(TABLET_PUB), stay, j.seeds, Proto.random(32), at + HOUR).leaf, at + HOUR);
    assertFalse(Enrolment.onChain(log.state(), TABLET_PUB));
    assertFalse("nor one that never was", Enrolment.onChain(log.state(), Proto.pubOfScalar(Enrolment.newScalar())));
    assertFalse(Enrolment.onChain(null, TABLET_PUB));
  }

  /** Being on the chain the server shows proves nothing: without the code for that very genesis nothing is pinned. */
  @Test public void beingOnTheServersChainIsNoProof () throws Exception {
    assertTrue(Enrolment.onChain(log.state(), DemoCircles.devicePub()));
    for (byte[] code : new byte[][] {Recovery.newCode(), Enrolment.material(T, M).recoveryCode}) {
      try {
        joining(code, DemoCircles.devicePub(), AGREE);
        fail("another code was taken");
      } catch (ProtoException expected) { /* refused */ }
    }
    // a genesis of the server's own making, naming this device and his real blob
    Map<String, Object> forged = Enrolment.bundle(Proto.random(16), DemoCircles.devicePub(), AGREE, Enrolment.material(T, M), DemoCircles.components(), t0);
    forged.put("recovery_pub", first.derived.recoveryPub());
    forged.put("blob_sha256", Proto.hx(first.blobBytes));
    log = served(forged);
    assertTrue(Enrolment.onChain(log.state(), DemoCircles.devicePub()));
    try {
      joining(first.recoveryCode, DemoCircles.devicePub(), AGREE);
      fail("his code opened his blob under another genesis");
    } catch (Enrolment.PinException e) {
      assertEquals("genesis", e.code);
    }
  }

  @Test public void aRotationTakesOverAfterItsDay () throws Exception {
    Enrolment.Rotation r = rotation();
    assertFalse(Enrolment.taken(r, log.state()));
    sign(first.recoveryApprover, r.change.leaf, at);
    assertTrue("in the log, its answer may have been lost", Enrolment.taken(r, log.state()));
    assertFalse("another one is not", Enrolment.taken(rotation(), log.state()));
    assertEquals("its 24 hours are not over: the old code still opens the old blob", "ok", open(first, first.blobBytes, at + 23 * HOUR, false));
    assertEquals(NOT_IN_FORCE, open(r.material, r.material.blobBytes, at + 23 * HOUR, false));
    assertEquals("then the new one, which pins the same genesis under its own recovery key", "ok", open(r.material, r.material.blobBytes, at + 25 * HOUR, false));
    assertEquals(NOT_IN_FORCE, open(first, first.blobBytes, at + 25 * HOUR, false));
    List<byte[]> seeds = Enrolment.opened(r.material.recoveryCode, r.material.blobBytes, log.state(), at + 25 * HOUR, false, T, M).auditSeeds;
    assertEquals("and both audit seeds", Arrays.asList(Proto.hex(first.auditSeed), Proto.hex(r.material.auditSeed)), Arrays.asList(Proto.hex(seeds.get(0)), Proto.hex(seeds.get(1))));
  }

  @Test public void aCancelledRotationNeverDoes () throws Exception {
    Enrolment.Rotation r = rotation();
    sign(first.recoveryApprover, r.change.leaf, at);
    AuditKeys.Change cancel = AuditKeys.cancel(log, 1, agree(), Arrays.asList(first.auditSeed, r.material.auditSeed), Proto.random(32), at + HOUR);
    sign(DemoCircles.scalar("phone"), cancel.leaf, at + HOUR);
    assertEquals("ok", open(first, first.blobBytes, at + 25 * HOUR, false));
    assertEquals(NOT_IN_FORCE, open(r.material, r.material.blobBytes, at + 25 * HOUR, false));
    assertFalse("its code is worth nothing", Enrolment.taken(r, log.state()));
  }

  /** Someone with the recovery code removes a device: a device that was there long enough stops it, and reads whom it keeps. */
  @Test public void aRemovalWithTheRecoveryCodeIsStopped () throws Exception {
    byte[] phone = DemoCircles.scalar("phone"), tablet = Enrolment.newScalar(), late = Enrolment.newScalar();
    String me = Proto.keyId(DemoCircles.devicePub()), kept = Proto.keyId(Proto.pubOfScalar(tablet)), lateKey = Proto.keyId(Proto.pubOfScalar(late)), tabletAgree = Seal.pub(Proto.random(32));
    List<byte[]> held = Collections.singletonList(first.auditSeed);
    sign(phone, AuditKeys.add(log, Proto.pubOfScalar(tablet), tabletAgree, held).leaf, t0 + HOUR);
    sign(phone, AuditKeys.add(log, Proto.pubOfScalar(late), Seal.pub(Proto.random(32)), held).leaf, at - HOUR);
    assertNull("nothing to stop", Chains.stoppableRemoval(log.state(), kept, me, at));
    byte[] fresh = Proto.random(32);
    sign(first.recoveryApprover, AuditKeys.revoke(log, kept, agree(), held, fresh, at).leaf, at);
    Chains.State st = log.state();
    long due = st.pendingRevocations.get(0).effectiveMs;
    Long seq = Chains.stoppableRemoval(st, kept, me, at + HOUR);
    assertEquals(Long.valueOf(st.pendingRevocations.get(0).seq), seq);
    assertNull("another device is not being removed", Chains.stoppableRemoval(st, lateKey, me, at + HOUR));
    assertNull("not by the one it removes", Chains.stoppableRemoval(st, kept, kept, at + HOUR));
    assertNull("nor by one added just before", Chains.stoppableRemoval(st, kept, lateKey, at + HOUR));
    assertNull("nor by a device with no key", Chains.stoppableRemoval(st, kept, null, at + HOUR));
    assertNull("once it is due it is done", Chains.stoppableRemoval(st, kept, me, due));
    assertEquals("until then it can be stopped", seq, Chains.stoppableRemoval(st, kept, me, due - 1));
    assertEquals("and is not gone", none(), Chains.removedByRecovery(st, due - 1));
    assertEquals("then it is the lost one", Collections.singletonList(kept), Chains.removedByRecovery(st, due));

    List<byte[]> all = Arrays.asList(first.auditSeed, fresh);
    AuditKeys.Change keep = AuditKeys.cancel(log, seq, Collections.singletonMap(kept, tabletAgree), all, new byte[0], at + HOUR);
    Signing signing = new Signing(log, CircleWords.of("en"), k -> null);
    List<Signing.Line> lines = signing.change("recovery.cancel", Collections.singletonList(keep.leaf), keep.beside, null).lines;
    assertEquals(1, lines.size());
    assertEquals("whom it keeps", kept.substring(0, 8), lines.get(0).title);
    assertEquals("Keep this device", lines.get(0).detail);
    AuditKeys.Change none = AuditKeys.cancel(log, 99, agree(), all, new byte[0], at + HOUR);
    try {
      signing.change("recovery.cancel", Collections.singletonList(none.leaf), none.beside, null);
      fail("a record that began no removal");
    } catch (Signing.Refused e) { assertEquals(Signing.WRONG_CHANGE, e.code); }
    sign(phone, keep.leaf, at + HOUR);
    assertNull("stopped", Chains.stoppableRemoval(log.state(), kept, me, at + HOUR));
    assertTrue("it signs again", log.state().validKeys().containsKey(kept));
    assertEquals("nor lost, ever", none(), Chains.removedByRecovery(log.state(), due + HOUR));
    try {
      signing.change("recovery.cancel", Collections.singletonList(keep.leaf), keep.beside, null);
      fail("a removal that waits no more was signed");
    } catch (Signing.Refused e) { assertEquals(Signing.WRONG_CHANGE, e.code); }
  }

  private static List<String> none () {
    return Collections.emptyList();
  }

  /** Which removals are the recovery code's: at once for a device just added, and never one that a device signed. */
  @Test public void aLostDeviceIsTheOneTheCodeRemoved () throws Exception {
    byte[] phone = DemoCircles.scalar("phone"), old = DemoCircles.scalar("tablet"), young = DemoCircles.scalar("late"), mine = Enrolment.newScalar(), later = Enrolment.newScalar();
    String oldKey = Proto.keyId(Proto.pubOfScalar(old)), youngKey = Proto.keyId(Proto.pubOfScalar(young)), mineKey = Proto.keyId(Proto.pubOfScalar(mine));
    List<byte[]> held = Collections.singletonList(first.auditSeed);
    for (byte[] d : new byte[][] {old, later}) sign(phone, AuditKeys.add(log, Proto.pubOfScalar(d), Seal.pub(Proto.random(32)), held).leaf, t0 + HOUR);
    for (byte[] d : new byte[][] {young, mine}) sign(phone, AuditKeys.add(log, Proto.pubOfScalar(d), Seal.pub(Proto.random(32)), held).leaf, at - HOUR);
    assertEquals(none(), Chains.removedByRecovery(log.state(), at));
    sign(phone, AuditKeys.revoke(log, mineKey, agree(), held, Proto.random(32), at).leaf, at);
    assertEquals("removed on a device: asked about there", none(), Chains.removedByRecovery(log.state(), at));
    sign(first.recoveryApprover, AuditKeys.revoke(log, youngKey, agree(), held, Proto.random(32), at + 1000).leaf, at + 1000);
    assertEquals("at once", Collections.singletonList(youngKey), Chains.removedByRecovery(log.state(), at + 1000));
    sign(first.recoveryApprover, AuditKeys.revoke(log, oldKey, agree(), held, Proto.random(32), at + 2000).leaf, at + 2000);
    long due = log.state().pendingRevocations.get(0).effectiveMs;
    sign(first.recoveryApprover, AuditKeys.revoke(log, Proto.keyId(Proto.pubOfScalar(later)), agree(), held, Proto.random(32), at + 3000).leaf, at + 3000);
    assertEquals("the others wait", Collections.singletonList(youngKey), Chains.removedByRecovery(log.state(), due - 1));
    assertEquals("each its own time", Arrays.asList(youngKey, oldKey), Chains.removedByRecovery(log.state(), due));
    sign(phone, AuditKeys.revoke(log, oldKey, agree(), held, Proto.random(32), at + HOUR).leaf, at + HOUR);
    assertEquals("a device was faster", Collections.singletonList(youngKey), Chains.removedByRecovery(log.state(), due));
  }

  /** The wraps of [c] for the recovery key [pub], as the recovery answer's `audit_wraps` has them. */
  private static JSONArray wrapsFor (AuditKeys.Change c, String pub) {
    Object w = Dcbor.map(Dcbor.map(c.beside.get("wraps"), "wraps").get("recovery"), "recovery").get(Proto.hx(Proto.unb64u(pub)));
    return w == null ? new JSONArray() : new JSONArray().put(w);
  }

  private List<String> recovered (Enrolment.Material with, long now, JSONArray wraps) {
    return AuditKeysTest.hex(AuditKeys.recovered(log.state(), Enrolment.opened(with.recoveryCode, with.blobBytes, log.state(), now, false, T, M), wraps));
  }

  /** What is set after a new code was made is the new code's: the old one, which may be the leaked one, gets none of it, until the rotation is cancelled. */
  @Test public void eachCodeOpensTheAuditKeysWrappedToIt () throws Exception {
    byte[] phone = DemoCircles.scalar("phone"), lost = Enrolment.newScalar(), afterLoss = Proto.random(32), afterCancel = Proto.random(32);
    Enrolment.Rotation r = rotation();
    sign(first.recoveryApprover, r.change.leaf, at);
    List<byte[]> held = new java.util.ArrayList<>(Arrays.asList(first.auditSeed, r.material.auditSeed));
    String pub = Proto.pubOfScalar(lost);
    sign(phone, AuditKeys.add(log, pub, Seal.pub(Proto.random(32)), held).leaf, at + HOUR / 4);
    AuditKeys.Change out = AuditKeys.revoke(log, Proto.keyId(pub), agree(), held, afterLoss, at + HOUR / 2);
    sign(phone, out.leaf, at + HOUR / 2);
    held.add(afterLoss);
    String now = r.material.derived.recoveryPub(), old = first.derived.recoveryPub();
    assertEquals("the new code opens every one", AuditKeysTest.hex(held), recovered(r.material, at + 25 * HOUR, wrapsFor(out, now)));
    assertEquals("the old one has no wrap of it", 0, wrapsFor(out, old).length());
    assertEquals("nor opens the new one's", AuditKeysTest.hex(Collections.singletonList(first.auditSeed)), recovered(first, at + HOUR, wrapsFor(out, now)));
    AuditKeys.Change back = AuditKeys.cancel(log, 1, agree(), held, afterCancel, at + HOUR);
    sign(phone, back.leaf, at + HOUR);
    held.add(afterCancel);
    assertEquals("cancelled, the old code is whole again", AuditKeysTest.hex(held), recovered(first, at + 25 * HOUR, wrapsFor(back, old)));
    assertEquals("and the new one gets nothing more", 0, wrapsFor(back, now).length());
  }

  /** A device comes while he writes the new code down: the same code and blob, wrapped anew; a device with no key at hand is left out. */
  @Test public void theSameCodeIsWrappedForTheDevicesThereAreNow () throws Exception {
    Enrolment.Rotation r = rotation();
    String recovery = Proto.keyId(first.recoveryApproverPub), pub = Proto.pubOfScalar(Enrolment.newScalar()), tablet = Seal.pub(Proto.random(32));
    sign(DemoCircles.scalar("phone"), AuditKeys.add(log, pub, tablet, Collections.singletonList(first.auditSeed)).leaf, at);
    try {
      AuditKeys.check(log.state(), "recovery.rotate", Dcbor.map(r.change.leaf.get("body"), "body"), recovery, m("wraps", r.change.beside.get("wraps"), "agree_pub", tablet), at);
      fail("a file it does not name");
    } catch (ProtoException expected) { /* refused */ }
    assertEquals("the first wraps miss the tablet", Collections.singletonList(Proto.keyId(pub)),
      AuditKeys.check(log.state(), "recovery.rotate", Dcbor.map(r.change.leaf.get("body"), "body"), recovery, r.change.beside, at));
    Map<String, String> both = new LinkedHashMap<>(agree());
    both.put(Proto.keyId(pub), tablet);
    Enrolment.Rotation again = Enrolment.again(r.material, log, Collections.singletonList(first.auditSeed), recovery, both, at);
    assertEquals(Collections.emptyList(), AuditKeys.check(log.state(), "recovery.rotate", Dcbor.map(again.change.leaf.get("body"), "body"), recovery, again.change.beside, at));
    assertEquals("one code, one blob", r.beside().get("blob"), again.beside().get("blob"));
    sign(first.recoveryApprover, again.change.leaf, at + HOUR);
    assertTrue(Enrolment.taken(r, log.state()));
  }

  /** A blob from before the genesis was pinned: a new device refuses it, the one that made this genesis may rotate away from it. */
  @Test public void aBlobWithoutTheGenesisPinIsOnlyForTheDeviceThatMadeIt () throws Exception {
    Map<String, Object> pins = m("components", Enrolment.componentsHash(DemoCircles.components()), "recovery_pub", first.derived.recoveryPub());
    byte[] old = Dcbor.encode(Recovery.seal(first.derived, first.blobSalt, new Recovery.Contents(first.recoveryApprover, Collections.singletonList(first.auditSeed), pins)));
    genesis = new LinkedHashMap<>(genesis);
    genesis.put("blob_sha256", Proto.hx(old));
    log = served(genesis);
    assertEquals("pins", open(first, old, t0 + HOUR, false));
    assertEquals("ok", open(first, old, t0 + HOUR, true));
    // but one that pins another genesis is refused there too
    pins = new LinkedHashMap<>(pins);
    pins.put("genesis", Proto.hx(Proto.ascii("another")));
    byte[] foreign = Dcbor.encode(Recovery.seal(first.derived, first.blobSalt, new Recovery.Contents(first.recoveryApprover, Collections.singletonList(first.auditSeed), pins)));
    genesis = new LinkedHashMap<>(genesis);
    genesis.put("blob_sha256", Proto.hx(foreign));
    log = served(genesis);
    assertEquals("genesis", open(first, foreign, t0 + HOUR, true));
    assertEquals("genesis", open(first, foreign, t0 + HOUR, false));
  }
}
