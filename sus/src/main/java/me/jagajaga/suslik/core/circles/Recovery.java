/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.params.Argon2Parameters;

import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The recovery code and its blob (frontdesk/PROTOCOL.md §6, docs/CIRCLES.md §8.2). The code is 128 random bits, typed as
 * 26 base32 characters, shown once and never stored. Argon2id(the 16 code bytes, blob.salt, t = 3, m = 256 MiB, p = 1,
 * 64 bytes) gives the recovery X-Wing seed ([0:32]) and the blob key ([32:64]). The blob, kept on the server as
 * anchor/recovery-blob.cbor, is {v, salt, nonce, ct}: AES-256-GCM under the blob key of dCBOR({recovery_approver: hex
 * P-256 scalar, audit_seeds: [hex], pins: {components, recovery_pub}}), aad "suslik-recovery-blob-v1": the pins are
 * hex(sha256(dCBOR(components))) and the recovery X-Wing key (the genesis' own fingerprint cannot be inside a blob whose
 * hash the genesis carries). A gateway cannot forge it:
 * only the code gives its key.
 */
public final class Recovery {
  private Recovery () { }

  public static final int T = 3, M_KIB = 262144, P = 1, OUT = 64;
  static final byte[] AAD = Proto.ascii("suslik-recovery-blob-v1");

  /** A fresh 128-bit code. */
  public static byte[] newCode () {
    return Proto.random(16);
  }

  /** Argon2id over the code bytes with the blob's salt, at the protocol's cost (m = 256 MiB: seconds, and the memory). */
  public static byte[] derive (byte[] code, byte[] salt) {
    return derive(code, salt, T, M_KIB);
  }

  static byte[] derive (byte[] code, byte[] salt, int t, int mKib) {
    if (code.length != 16 || salt.length != 16) throw new ProtoException("the code and the salt are 128 bits");
    Argon2Parameters params = new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
      .withVersion(Argon2Parameters.ARGON2_VERSION_13)
      .withSalt(salt).withIterations(t).withMemoryAsKB(mKib).withParallelism(P).build();
    Argon2BytesGenerator g = new Argon2BytesGenerator();
    g.init(params);
    byte[] out = new byte[OUT];
    g.generateBytes(code, out);
    return out;
  }

  /** What the blob holds. */
  public static final class Contents {
    public final byte[] recoveryApprover;
    public final List<byte[]> auditSeeds;
    /** The pins: the components hash and the recovery public key. */
    public final String components, recoveryPub;

    public Contents (byte[] recoveryApprover, List<byte[]> auditSeeds, String components, String recoveryPub) {
      this.recoveryApprover = recoveryApprover;
      this.auditSeeds = auditSeeds;
      this.components = components;
      this.recoveryPub = recoveryPub;
    }

    /** The newest audit seed (a rotation appends). */
    public byte[] auditSeed () {
      return auditSeeds.get(auditSeeds.size() - 1);
    }
  }

  /** The keys the code gives for one blob salt. */
  public static final class Derived {
    public final byte[] recoverySeed, blobKey;

    Derived (byte[] out) {
      recoverySeed = Arrays.copyOfRange(out, 0, 32);
      blobKey = Arrays.copyOfRange(out, 32, 64);
    }

    public String recoveryPub () {
      return Seal.pub(recoverySeed);
    }
  }

  public static Derived derived (byte[] code, byte[] salt) {
    return new Derived(derive(code, salt));
  }

  static Derived derived (byte[] code, byte[] salt, int t, int mKib) {
    return new Derived(derive(code, salt, t, mKib));
  }

  /** A new blob under keys already derived (with the salt they were derived from). */
  public static Map<String, Object> seal (Derived keys, byte[] salt, Contents c) {
    Map<String, Object> pt = new LinkedHashMap<>();
    pt.put("recovery_approver", Proto.hex(c.recoveryApprover));
    List<Object> seeds = new ArrayList<>();
    for (byte[] s : c.auditSeeds) seeds.add(Proto.hex(s));
    pt.put("audit_seeds", seeds);
    Map<String, Object> pins = new LinkedHashMap<>();
    pins.put("components", c.components);
    pins.put("recovery_pub", c.recoveryPub);
    pt.put("pins", pins);
    byte[] nonce = Proto.random(12);
    Map<String, Object> blob = new LinkedHashMap<>();
    blob.put("v", (long) Proto.VERSION);
    blob.put("salt", Proto.b64u(salt));
    blob.put("nonce", Proto.b64u(nonce));
    blob.put("ct", Proto.b64u(gcm(true, keys.blobKey, nonce, Dcbor.encode(pt))));
    return blob;
  }

  public static byte[] blobSalt (Map<String, Object> blob) {
    check(blob);
    return Proto.unb64u((String) blob.get("salt"));
  }

  private static void check (Map<String, Object> blob) {
    if (blob == null || !blob.keySet().equals(Proto.set("v", "salt", "nonce", "ct")) || !Long.valueOf(Proto.VERSION).equals(blob.get("v"))) {
      throw new ProtoException("a recovery blob is {v, salt, nonce, ct}");
    }
    if (Proto.unb64u(Dcbor.str(blob.get("salt"), "salt")).length != 16 || Proto.unb64u(Dcbor.str(blob.get("nonce"), "nonce")).length != 12) {
      throw new ProtoException("a recovery blob's salt is 16 bytes and its nonce 12");
    }
  }

  /** Opens a blob; a wrong code or a forged blob throws. */
  public static Contents open (Derived keys, Map<String, Object> blob) {
    check(blob);
    byte[] pt = gcm(false, keys.blobKey, Proto.unb64u((String) blob.get("nonce")), Proto.unb64u(Dcbor.str(blob.get("ct"), "ct")));
    Map<String, Object> m = Dcbor.map(Dcbor.decode(pt), "the blob");
    if (!m.keySet().equals(Proto.set("recovery_approver", "audit_seeds", "pins"))) throw new ProtoException("the blob has the wrong fields");
    byte[] scalar = Proto.unhex32(Dcbor.str(m.get("recovery_approver"), "recovery_approver"));
    List<byte[]> seeds = new ArrayList<>();
    for (Object s : Dcbor.list(m.get("audit_seeds"), "audit_seeds")) seeds.add(Proto.unhex32(Dcbor.str(s, "an audit seed")));
    if (seeds.isEmpty()) throw new ProtoException("the blob has no audit seed");
    Map<String, Object> pins = Dcbor.map(m.get("pins"), "pins");
    if (!pins.keySet().equals(Proto.set("components", "recovery_pub"))) throw new ProtoException("the blob's pins are {components, recovery_pub}");
    String comps = Dcbor.str(pins.get("components"), "the pinned components");
    Proto.unhex32(comps);
    return new Contents(scalar, seeds, comps, Dcbor.str(pins.get("recovery_pub"), "the pinned recovery key"));
  }

  private static byte[] gcm (boolean encrypt, byte[] key, byte[] nonce, byte[] in) {
    try {
      Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
      c.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
      c.updateAAD(AAD);
      return c.doFinal(in);
    } catch (GeneralSecurityException e) {
      throw new ProtoException("the code does not open this blob");
    }
  }
}
