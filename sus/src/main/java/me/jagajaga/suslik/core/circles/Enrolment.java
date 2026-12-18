/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONObject;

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

  /**
   * The keys [code] gives with [salt], for a set-up begun before (the code typed from his paper): the audit key and the
   * recovery approver are new, since neither was ever his to write down.
   */
  static Material material (byte[] code, byte[] salt, int t, int mKib) {
    return new Material(code, salt, Proto.random(32), newScalar(), Recovery.derived(code, salt, t, mKib));
  }

  static Material material (int t, int mKib) {
    return material(Recovery.newCode(), Proto.random(16), t, mKib);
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
   * order is what lets the blob pin it: every field but the blob's hash, then the blob over them, its hash, the HMAC. The
   * device is named with its key-agreement key's hash; the key itself is posted beside the bundle ({@link #agreePubs}).
   */
  public static Map<String, Object> bundle (byte[] secret, String approverPub, String agreePub, Material m, Map<String, Object> components, long tsMs) {
    Map<String, Object> b = new LinkedHashMap<>();
    b.put("v", (long) Proto.VERSION);
    List<Object> apps = new ArrayList<>();
    apps.add(device(approverPub, agreePub));
    apps.add(recovery(m.recoveryApproverPub));
    b.put("approvers", apps);
    b.put("audit_pub", m.auditPub());
    b.put("recovery_pub", m.derived.recoveryPub());
    b.put("components", new LinkedHashMap<>(components));
    b.put("ts", tsMs);
    // 128 random bits that commit ts: the fingerprint and the asker page see C, not when circles was set up
    b.put("salt", Proto.b64u(Proto.random(16)));
    m.blob = null;   // made again at a later time, the blob names the genesis it goes with: the same code, a new nonce
    seal(m, java.util.Collections.singletonList(m.auditSeed), b);
    b.put("blob_sha256", Proto.hx(m.blobBytes));
    b.put("hmac", "");
    b.put("hmac", Proto.genesisMac(secret, b));
    return b;
  }

  /** A device in the genesis: {key, pub, kind, agree_sha256}. */
  static Map<String, Object> device (String pub, String agreePub) {
    return Circles.m("key", Proto.keyId(pub), "pub", pub, "kind", "hardware", "agree_sha256", AuditKeys.agreeSha(agreePub));
  }

  static Map<String, Object> recovery (String pub) {
    return Circles.m("key", Proto.keyId(pub), "pub", pub, "kind", "recovery");
  }

  /** What is posted as `agree_pubs` beside the bundle: the one device's key-agreement key under its key id. */
  public static Map<String, Object> agreePubs (String approverPub, String agreePub) {
    return Circles.m(Proto.keyId(approverPub), agreePub);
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

  /** Whether the device with the approver key [pub] is on the chain [st] already, and not removed. */
  public static boolean onChain (Chains.State st, String pub) {
    Chains.Approver a = st == null ? null : st.approvers.get(Proto.keyId(pub));
    return a != null && !a.revoked();
  }

  /** What joining with the recovery code comes to, once the code has proved the genesis ({@link #recover}). */
  public static final class Joining {
    /** Every audit key the code gives. */
    public final List<byte[]> seeds;
    /** The recovery approver, which signs {@link #add}. */
    public final byte[] approver;
    /**
     * approver.add for this device, or null when the chain has it already: the answer to an earlier try was lost, or it
     * set circles up or was added and never pinned. The chain takes a key once, so what is left is to pin.
     */
    public final AuditKeys.Change add;

    Joining (List<byte[]> seeds, byte[] approver, AuditKeys.Change add) {
      this.seeds = seeds;
      this.approver = approver;
      this.add = add;
    }
  }

  /** This device ([pub], [agreePub]) joins [log] with the recovery [code] and the recovery answer. Throws as {@link #recover} does. */
  public static Joining joining (byte[] code, JSONObject recovery, CircleLog log, String pub, String agreePub, long nowMs) {
    return joining(code, recovery, log, pub, agreePub, nowMs, Recovery.T, Recovery.M_KIB);
  }

  static Joining joining (byte[] code, JSONObject recovery, CircleLog log, String pub, String agreePub, long nowMs, int t, int mKib) {
    Chains.State st = log.state();
    Recovery.Contents c = opened(code, Proto.unb64u(recovery.optString("blob")), st, nowMs, false, t, mKib);
    List<byte[]> seeds = AuditKeys.recovered(st, c, recovery.optJSONArray("audit_wraps"));
    return new Joining(seeds, c.recoveryApprover, onChain(st, pub) ? null : AuditKeys.add(log, pub, agreePub, seeds));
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

  /** A rotation: new code, recovery approver, recovery and audit keys, and blob; signed with the OLD recovery approver. */
  public static final class Rotation {
    public final Material material;
    /** The change as it is signed now, and the wraps that go with it. */
    public final AuditKeys.Change change;

    Rotation (Material material, AuditKeys.Change change) {
      this.material = material;
      this.change = change;
    }

    /** What is posted beside the envelope. */
    public Map<String, Object> beside () {
      Map<String, Object> b = new LinkedHashMap<>(change.beside);
      b.put("blob", Proto.b64u(material.blobBytes));
      return b;
    }
  }

  /** Whether the chain holds [r], waiting or in force: it was taken, whatever became of the answer. */
  public static boolean taken (Rotation r, Chains.State st) {
    for (Chains.Rotation t : st.pendingRotations) if (t.cancelled == null && r.material.derived.recoveryPub().equals(t.recoveryPub)) return true;
    return false;
  }

  /**
   * A new recovery code for the log as it is at [nowMs], to be signed by the recovery key [signer] that is in force: a new
   * audit key with it, for the new code and for every device but those the old recovery key added ([agree] has their
   * keys). [seeds] are the audit keys there were: the new code opens them all.
   */
  public static Rotation rotation (CircleLog log, List<byte[]> seeds, String signer, Map<String, String> agree, long nowMs) {
    return rotation(log, seeds, signer, agree, nowMs, material());
  }

  static Rotation rotation (CircleLog log, List<byte[]> seeds, String signer, Map<String, String> agree, long nowMs, Material m) {
    List<byte[]> all = AuditKeys.known(log.state(), seeds);
    all.add(m.auditSeed);
    seal(m, all, log.state().genesis);
    return again(m, log, seeds, signer, agree, nowMs);
  }

  /**
   * The same new code, its wraps made anew for the devices there are now: one was added or removed, or the server found
   * the first ones wrong. The code he wrote down and its blob stay.
   */
  public static Rotation again (Material m, CircleLog log, List<byte[]> seeds, String signer, Map<String, String> agree, long nowMs) {
    Map<String, Object> body = Circles.m("new", Circles.m("key", Proto.keyId(m.recoveryApproverPub), "pub", m.recoveryApproverPub),
      "recovery_pub", m.derived.recoveryPub(), "audit_pub", m.auditPub(), "blob_sha256", Proto.hx(m.blobBytes));
    return new Rotation(m, AuditKeys.change(log, "recovery.rotate", "recovery", body, signer, agree, AuditKeys.known(log.state(), seeds), m.auditSeed, nowMs));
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
