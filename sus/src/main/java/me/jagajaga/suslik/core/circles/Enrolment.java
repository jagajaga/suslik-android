/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The genesis and the approver keys on the app's side (docs/CIRCLES.md §8.2; PROTOCOL.md §4, §6, §13; suslik
 * docs/API.md "The state, and the genesis"). The terminal QR is {@code suslik-genesis:v1:<code>:<components hash>}; the
 * typed path checks {@code components_mac} under the secret. The app pins the components from the QR or the code, never
 * from an answer, makes the audit key, the recovery code, the recovery approver key and the recovery blob, and sends the
 * genesis bundle under one HMAC. The recovery blob pins the components, the recovery key and the genesis itself
 * ({@link #genesisPin}); on recovery all three must be the server's, or nothing is pinned.
 */
public final class Enrolment {
  private Enrolment () { }

  public static final String QR_PREFIX = "suslik-genesis:v1:";
  public static final String DEVICE_PREFIX = "suslik-approver:v1:";
  public static final String PINS_PREFIX = "suslik-pins:v1:";

  /** What the terminal's QR (or the typed code) gives: the enrolment secret, and the components hash when scanned. */
  public static final class Code {
    public final byte[] secret;
    /** hex(sha256(dCBOR(components))) from the QR; null on the typed path (components_mac is checked instead). */
    public final String componentsHash;

    Code (byte[] secret, String componentsHash) {
      this.secret = secret;
      this.componentsHash = componentsHash;
    }
  }

  /** The terminal QR's text, or a typed code (26 base32 characters, spaces and dashes ignored). */
  public static Code parse (String text) {
    String t = text == null ? "" : text.trim();
    if (t.startsWith(QR_PREFIX)) {
      String[] p = t.substring(QR_PREFIX.length()).split(":");
      if (p.length != 2) throw new ProtoException("not an enrolment QR");
      Proto.unhex32(p[1]);
      return new Code(Proto.untypedCode(p[0]), p[1]);
    }
    return new Code(Proto.untypedCode(t), null);
  }

  public static String componentsHash (Map<String, Object> components) {
    return Proto.dhash(components);
  }

  public static String componentsMac (byte[] secret, Map<String, Object> components) {
    return Proto.b64u(Proto.hmacSha256(secret, Proto.concat(Proto.ascii("suslik-components-v1"), Dcbor.encode(components))));
  }

  /** Pins the components the server shows: the QR's hash, or the typed code's HMAC. False: genesis.mismatch, stop. */
  public static boolean componentsMatch (Code code, Map<String, Object> components, String mac) {
    if (components == null || components.isEmpty()) return false;
    for (Map.Entry<String, Object> e : components.entrySet()) {
      if (!Proto.COMPONENTS.contains(e.getKey()) || !(e.getValue() instanceof String)) return false;
      try {
        Proto.loadPub((String) e.getValue());
      } catch (ProtoException x) {
        return false;
      }
    }
    if (code.componentsHash != null) return code.componentsHash.equals(componentsHash(components));
    if (mac == null) return false;
    return java.security.MessageDigest.isEqual(Proto.ascii(componentsMac(code.secret, components)), Proto.ascii(mac));
  }

  /** Everything the app makes at the genesis, before the bundle is signed off. The code is shown once and never kept. */
  public static final class Material {
    public final byte[] recoveryCode, blobSalt, auditSeed, recoveryApprover;
    public final Recovery.Derived derived;
    public final String recoveryApproverPub;
    public Map<String, Object> blob;
    public byte[] blobBytes;

    Material (byte[] recoveryCode, byte[] blobSalt, byte[] auditSeed, byte[] recoveryApprover, Recovery.Derived derived) {
      this.recoveryCode = recoveryCode;
      this.blobSalt = blobSalt;
      this.auditSeed = auditSeed;
      this.recoveryApprover = recoveryApprover;
      this.derived = derived;
      this.recoveryApproverPub = Proto.pubOfScalar(recoveryApprover);
    }

    public String typedCode () {
      return Proto.typedCode(recoveryCode);
    }

    public String auditPub () {
      return Seal.pub(auditSeed);
    }
  }

  /** A fresh P-256 scalar, below the group order (a software key: the recovery approver). */
  public static byte[] newScalar () {
    java.math.BigInteger n = new java.math.BigInteger("ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551", 16);
    while (true) {
      byte[] s = Proto.random(32);
      java.math.BigInteger v = new java.math.BigInteger(1, s);
      if (v.signum() > 0 && v.compareTo(n) < 0) return s;
    }
  }

  /** Makes the recovery code and its keys (Argon2id at the protocol's cost: run it off the main thread). */
  public static Material material () {
    return material(Recovery.T, Recovery.M_KIB);
  }

  static Material material (int t, int mKib) {
    byte[] code = Recovery.newCode(), salt = Proto.random(16);
    return new Material(code, salt, Proto.random(32), newScalar(), Recovery.derived(code, salt, t, mKib));
  }

  /**
   * The genesis as its recovery blob pins it: hex(sha256(dCBOR(the bundle without `blob_sha256` and `hmac`))), all the
   * genesis fixes before the blob exists. Every later rotation's blob carries the same value.
   */
  public static String genesisPin (Map<String, Object> genesis) {
    Map<String, Object> g = new LinkedHashMap<>(genesis);
    g.remove("blob_sha256");
    g.remove("hmac");
    return Proto.dhash(g);
  }

  /** Seals [m]'s blob over [seeds] and [genesis] (whose components are the pinned ones); one material, one blob. */
  private static void seal (Material m, List<byte[]> seeds, Map<String, Object> genesis) {
    if (m.blob != null) throw new IllegalStateException("this recovery code has its blob already");
    Map<String, Object> pins = new LinkedHashMap<>();
    pins.put("components", componentsHash(Dcbor.map(genesis.get("components"), "components")));
    pins.put("recovery_pub", m.derived.recoveryPub());
    pins.put("genesis", genesisPin(genesis));
    m.blob = Recovery.seal(m.derived, m.blobSalt, new Recovery.Contents(m.recoveryApprover, seeds, pins));
    m.blobBytes = Dcbor.encode(m.blob);
  }

  /**
   * The genesis bundle (PROTOCOL.md §4) with its HMAC under the enrolment secret (or the trust-on-first-use secret). Its
   * order is what lets the blob pin it: every field but the blob's hash, then the blob over them, its hash, the HMAC.
   */
  public static Map<String, Object> bundle (byte[] secret, String approverPub, Material m, Map<String, Object> components, long tsMs) {
    Map<String, Object> b = new LinkedHashMap<>();
    b.put("v", (long) Proto.VERSION);
    List<Object> apps = new ArrayList<>();
    apps.add(approver(approverPub, "hardware"));
    apps.add(approver(m.recoveryApproverPub, "recovery"));
    b.put("approvers", apps);
    b.put("audit_pub", m.auditPub());
    b.put("recovery_pub", m.derived.recoveryPub());
    b.put("components", new LinkedHashMap<>(components));
    b.put("ts", tsMs);
    // 128 random bits that commit ts: the fingerprint and the asker page see C, not when circles was set up
    b.put("salt", Proto.b64u(Proto.random(16)));
    seal(m, java.util.Collections.singletonList(m.auditSeed), b);
    b.put("blob_sha256", Proto.hx(m.blobBytes));
    b.put("hmac", "");
    b.put("hmac", Proto.genesisMac(secret, b));
    return b;
  }

  static Map<String, Object> approver (String pub, String kind) {
    Map<String, Object> a = new LinkedHashMap<>();
    a.put("key", Proto.keyId(pub));
    a.put("pub", pub);
    a.put("kind", kind);
    return a;
  }

  /** The fingerprint the app shows beside the terminal's: the committed genesis's hash (Proto.fingerprint). */
  public static String fingerprint (Map<String, Object> bundle) {
    return Proto.fingerprint(bundle);
  }

  /** The genesis answer's fingerprint must be the app's own before it pins anything. */
  public static boolean sameGenesis (Map<String, Object> bundle, String answered) {
    return answered != null && fingerprint(bundle).equals(answered);
  }

  // ------------------------------------------------------------------------------------------ recovery

  /**
   * hex(sha256) of the recovery blob in force at [nowMs]: the genesis', or the newest rotation's that has taken effect (24
   * hours after its env.ts). One still waiting does not count, and a cancelled one never does.
   */
  public static String blobInForce (Chains.State st, long nowMs) {
    String sha = (String) st.genesis.get("blob_sha256");
    for (Chains.Rotation r : st.pendingRotations) {
      if (r.cancelled == null && r.effectiveMs <= nowMs) sha = (String) st.records.get("approvers").get((int) r.seq - 1).body().get("blob_sha256");
    }
    return sha;
  }

  /** The blob's pins do not say this is the genesis it was made for: [code] says which does not. */
  public static final class PinException extends ProtoException {
    public final String code;

    PinException (String code) {
      super("the recovery blob's pins: " + code);
      this.code = code;
    }
  }

  /**
   * A blob's [pins], opened with a code that gives [derivedPub], against the served chain replayed as [st]: exactly
   * {components, recovery_pub, genesis}, the served genesis' components and the genesis itself, and a recovery key that is
   * both the one in force on that chain at [nowMs] and the one this code gives. Throws {@link PinException} otherwise.
   */
  static void pinned (Map<String, Object> pins, String derivedPub, Chains.State st, long nowMs) {
    if (!pins.keySet().equals(Proto.set("components", "recovery_pub", "genesis"))) throw new PinException("pins");
    if (!componentsHash(Dcbor.map(st.genesis.get("components"), "components")).equals(pins.get("components"))) throw new PinException("components");
    if (!genesisPin(st.genesis).equals(pins.get("genesis"))) throw new PinException("genesis");
    Object pub = pins.get("recovery_pub");
    if (!(pub instanceof String) || !pub.equals(st.effectiveRecoveryPub(nowMs))) throw new PinException("recovery_pub");
    if (!pub.equals(derivedPub)) throw new PinException("code");
  }

  /** Recovery on a new device: [code] opens the blob in force, and nothing is trusted until its pins check out ({@link #pinned}). */
  public static Recovery.Contents recover (byte[] code, byte[] blobBytes, Chains.State st, long nowMs) {
    return opened(code, blobBytes, st, nowMs, false, Recovery.T, Recovery.M_KIB);
  }

  /** The same on a device that pinned this genesis itself, which may open a blob from before the genesis was pinned, to rotate away from it. */
  public static Recovery.Contents current (byte[] code, byte[] blobBytes, Chains.State st, long nowMs) {
    return opened(code, blobBytes, st, nowMs, true, Recovery.T, Recovery.M_KIB);
  }

  static Recovery.Contents opened (byte[] code, byte[] blobBytes, Chains.State st, long nowMs, boolean here, int t, int mKib) {
    if (!Proto.hx(blobBytes).equals(blobInForce(st, nowMs))) throw new ProtoException("the recovery blob is not the one in force");
    Map<String, Object> blob = Dcbor.map(Dcbor.decode(blobBytes), "the blob");
    Recovery.Derived d = Recovery.derived(code, Recovery.blobSalt(blob), t, mKib);
    Recovery.Contents c = Recovery.open(d, blob);
    Map<String, Object> pins = new LinkedHashMap<>(c.pins);
    // this device checked the genesis when it was made (here): a blob of before has only the other two
    if (here) pins.putIfAbsent("genesis", genesisPin(st.genesis));
    pinned(pins, d.recoveryPub(), st, nowMs);
    return c;
  }

  // ------------------------------------------------------------------------------------------ adding a device both ways

  /** What a new device shows (PROTOCOL.md §14): its one-time 128-bit secret, as a QR to scan or a code to type. */
  public static String deviceQr (byte[] secret) {
    return DEVICE_PREFIX + Proto.typedCode(secret);
  }

  /** The new device's secret from its QR or its typed code. */
  public static byte[] parseDeviceCode (String text) {
    String t = text == null ? "" : text.trim();
    if (t.startsWith(DEVICE_PREFIX)) t = t.substring(DEVICE_PREFIX.length());
    return Proto.untypedCode(t);
  }

  /** What the enrolled device shows back: the pins (the genesis fingerprint), for the new device to take from it. */
  public static String pinsQr (String fingerprint) {
    return PINS_PREFIX + fingerprint;
  }

  public static String parsePinsQr (String text) {
    if (text == null || !text.trim().startsWith(PINS_PREFIX)) throw new ProtoException("not a pins QR");
    String fp = text.trim().substring(PINS_PREFIX.length());
    Proto.unhex32(fp);
    return fp;
  }

  // ------------------------------------------------------------------------------------------ the relay (PROTOCOL.md §14)

  /** The pending entry's mac: base64url(HMAC-SHA256(secret, "suslik-approver-v1" ‖ dCBOR({pub, agree_pub}))). */
  public static String pendingMac (byte[] secret, String pub, String agreePub) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("pub", pub);
    m.put("agree_pub", agreePub);
    return Proto.b64u(Proto.hmacSha256(secret, Proto.concat(Proto.ascii("suslik-approver-v1"), Dcbor.encode(m))));
  }

  /** The pins' mac: HMAC(secret, "suslik-pins-v1" ‖ dCBOR(pins)). */
  public static String pinsMac (byte[] secret, Map<String, Object> pins) {
    return Proto.b64u(Proto.hmacSha256(secret, Proto.concat(Proto.ascii("suslik-pins-v1"), Dcbor.encode(pins))));
  }

  public static boolean macOk (String expected, String got) {
    return got != null && java.security.MessageDigest.isEqual(Proto.ascii(expected), Proto.ascii(got));
  }

  /** The audit seeds sealed to a new device's agreement key (audit_wrap): dCBOR({audit_seeds: [hex, newest last]}). */
  public static String auditWrap (String agreePub, List<byte[]> seeds) {
    List<Object> hex = new ArrayList<>();
    for (byte[] s : seeds) hex.add(Proto.hex(s));
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("audit_seeds", hex);
    return Seal.sealP256(agreePub, Seal.AUDIT_WRAP_INFO, Dcbor.encode(m));
  }

  /** The audit seeds from an audit_wrap, newest last. */
  public static List<byte[]> openAuditWrap (Seal.Agreement agree, String agreePub, String wrap) {
    Map<String, Object> m = Dcbor.map(Dcbor.decode(Seal.openP256(agree, agreePub, Seal.AUDIT_WRAP_INFO, wrap)), "the audit wrap");
    List<byte[]> out = new ArrayList<>();
    for (Object o : Dcbor.list(m.get("audit_seeds"), "audit_seeds")) out.add(Proto.unhex32(Dcbor.str(o, "a seed")));
    if (out.isEmpty()) throw new ProtoException("no audit seed");
    return out;
  }

  /** approver.add's change leaf for a new device ([log] gives the base_version). */
  public static Map<String, Object> addLeaf (CircleLog log, String pub) {
    return addLeaf(log, pub, null);
  }

  /** approver.add with the audit key wrapped to the new device ([auditWrap] null: none). */
  public static Map<String, Object> addLeaf (CircleLog log, String pub, String auditWrap) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("key", Proto.keyId(pub));
    body.put("pub", pub);
    body.put("kind", "hardware");
    if (auditWrap != null) body.put("audit_wrap", auditWrap);
    String obj = "approver:" + Proto.keyId(pub);
    return Proto.changeLeaf("approvers", "approver.add", obj, log.version("approvers", obj), body);
  }

  public static Map<String, Object> revokeLeaf (CircleLog log, String keyId) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("key", keyId);
    String obj = "approver:" + keyId;
    return Proto.changeLeaf("approvers", "approver.revoke", obj, log.version("approvers", obj), body);
  }

  /** A rotation: new code, recovery approver, recovery and audit keys, and blob; signed with the OLD recovery approver. */
  public static final class Rotation {
    public final Material material;
    public final Map<String, Object> leaf;

    Rotation (Material material, Map<String, Object> leaf) {
      this.material = material;
      this.leaf = leaf;
    }
  }

  /** Whether the chain holds [r], waiting or in force: it was taken, whatever became of the answer. */
  public static boolean taken (Rotation r, Chains.State st) {
    for (Chains.Rotation t : st.pendingRotations) if (t.cancelled == null && r.material.derived.recoveryPub().equals(t.recoveryPub)) return true;
    return false;
  }

  public static Rotation rotation (CircleLog log, List<byte[]> oldAuditSeeds) {
    return rotation(log, oldAuditSeeds, material());
  }

  static Rotation rotation (CircleLog log, List<byte[]> oldAuditSeeds, Material m) {
    List<byte[]> seeds = new ArrayList<>(oldAuditSeeds);
    seeds.add(m.auditSeed);
    seal(m, seeds, log.state().genesis);
    Map<String, Object> nw = new LinkedHashMap<>();
    nw.put("key", Proto.keyId(m.recoveryApproverPub));
    nw.put("pub", m.recoveryApproverPub);
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("new", nw);
    body.put("recovery_pub", m.derived.recoveryPub());
    body.put("audit_pub", m.auditPub());
    body.put("blob_sha256", Proto.hx(m.blobBytes));
    return new Rotation(m, Proto.changeLeaf("approvers", "recovery.rotate", "recovery", log.version("approvers", "recovery"), body));
  }

  /** Whether a typed-back code is the one shown (spaces, dashes and case ignored). */
  public static boolean typedBack (byte[] code, String typed) {
    try {
      return Arrays.equals(code, Proto.untypedCode(typed));
    } catch (ProtoException e) {
      return false;
    }
  }
}
