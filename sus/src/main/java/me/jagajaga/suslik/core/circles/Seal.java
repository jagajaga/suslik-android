/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.bouncycastle.crypto.SecretWithEncapsulation;
import org.bouncycastle.crypto.agreement.X25519Agreement;
import org.bouncycastle.crypto.digests.SHA3Digest;
import org.bouncycastle.crypto.digests.SHAKEDigest;
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters;
import org.bouncycastle.crypto.params.X25519PublicKeyParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMExtractor;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMGenerator;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMPrivateKeyParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMPublicKeyParameters;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Sealing (frontdesk/PROTOCOL.md §6): HPKE (RFC 9180) base mode with the X-Wing KEM (MLKEM768-X25519, id 0x647a),
 * HKDF-SHA256 and AES-256-GCM; info "suslik-seal-&lt;purpose&gt;-v1", empty aad, out = base64url(enc ‖ ciphertext).
 * A private key is a 32-byte seed: SHAKE256(seed, 96) gives ML-KEM-768's d‖z and the X25519 key; a public key is
 * mlkem_pk (1184 bytes) ‖ x25519_pk (32 bytes). X-Wing's combiner: SHA3-256(ss_M ‖ ss_X ‖ ct_X ‖ pk_X ‖ "\.//^\").
 */
public final class Seal {
  private Seal () { }

  public static final int KEM_ID = 0x647a, KDF_ID = 0x0001, AEAD_ID = 0x0002;
  public static final int MLKEM_PK = 1184, MLKEM_CT = 1088, X_LEN = 32, PUB_LEN = MLKEM_PK + X_LEN, ENC_LEN = MLKEM_CT + X_LEN;
  private static final byte[] XWING_LABEL = {0x5c, 0x2e, 0x2f, 0x2f, 0x5e, 0x5c};
  private static final byte[] SUITE = Proto.concat(Proto.ascii("HPKE"), i2osp(KEM_ID, 2), i2osp(KDF_ID, 2), i2osp(AEAD_ID, 2));
  private static final SecureRandom RANDOM = new SecureRandom();

  private static final class Keys {
    final MLKEMPrivateKeyParameters mlkem;
    final X25519PrivateKeyParameters x;

    Keys (byte[] seed) {
      if (seed.length != 32) throw new ProtoException("an X-Wing seed is 32 bytes");
      byte[] ex = new byte[96];
      SHAKEDigest shake = new SHAKEDigest(256);
      shake.update(seed, 0, 32);
      shake.doFinal(ex, 0, 96);
      mlkem = new MLKEMPrivateKeyParameters(MLKEMParameters.ml_kem_768, Arrays.copyOfRange(ex, 0, 64));
      x = new X25519PrivateKeyParameters(ex, 64);
    }

    byte[] xPub () {
      return x.generatePublicKey().getEncoded();
    }
  }

  /** The public key of a seed, base64url (1216 bytes). */
  public static String pub (byte[] seed) {
    Keys k = new Keys(seed);
    return Proto.b64u(Proto.concat(k.mlkem.getPublicKey(), k.xPub()));
  }

  private static byte[] combine (byte[] ssM, byte[] ssX, byte[] ctX, byte[] pkX) {
    SHA3Digest d = new SHA3Digest(256);
    for (byte[] b : new byte[][] {ssM, ssX, ctX, pkX, XWING_LABEL}) d.update(b, 0, b.length);
    byte[] out = new byte[32];
    d.doFinal(out, 0);
    return out;
  }

  private static byte[] x25519 (X25519PrivateKeyParameters priv, byte[] pub) {
    X25519Agreement a = new X25519Agreement();
    a.init(priv);
    byte[] out = new byte[32];
    a.calculateAgreement(new X25519PublicKeyParameters(pub, 0), out, 0);
    return out;
  }

  /** HPKE base mode, info = "suslik-seal-&lt;purpose&gt;-v1", empty aad. */
  public static String seal (String pubB64u, String purpose, byte[] plaintext) {
    byte[] pk = Proto.unb64u(pubB64u);
    if (pk.length != PUB_LEN) throw new ProtoException("an X-Wing public key is 1216 bytes");
    byte[] pkM = Arrays.copyOfRange(pk, 0, MLKEM_PK), pkX = Arrays.copyOfRange(pk, MLKEM_PK, PUB_LEN);
    SecretWithEncapsulation m = new MLKEMGenerator(RANDOM)
      .generateEncapsulated(new MLKEMPublicKeyParameters(MLKEMParameters.ml_kem_768, pkM));
    X25519PrivateKeyParameters eph = new X25519PrivateKeyParameters(RANDOM);
    byte[] ctX = eph.generatePublicKey().getEncoded();
    byte[] ss = combine(m.getSecret(), x25519(eph, pkX), ctX, pkX);
    byte[] enc = Proto.concat(m.getEncapsulation(), ctX);
    return Proto.b64u(Proto.concat(enc, aead(true, ss, purpose, plaintext)));
  }

  /** Opens a sealed value with the private seed; a wrong key or any change throws. */
  public static byte[] open (byte[] seed, String purpose, String sealedB64u) {
    byte[] blob = Proto.unb64u(sealedB64u);
    if (blob.length < ENC_LEN + 16) throw new ProtoException("too short to be sealed");
    Keys k = new Keys(seed);
    byte[] ctM = Arrays.copyOfRange(blob, 0, MLKEM_CT), ctX = Arrays.copyOfRange(blob, MLKEM_CT, ENC_LEN);
    byte[] ssM = new MLKEMExtractor(k.mlkem).extractSecret(ctM);
    byte[] ss = combine(ssM, x25519(k.x, ctX), ctX, k.xPub());
    return aead(false, ss, purpose, Arrays.copyOfRange(blob, ENC_LEN, blob.length));
  }

  private static byte[] aead (boolean encrypt, byte[] sharedSecret, String purpose, byte[] in) {
    return aead(encrypt, SUITE, sharedSecret, Proto.ascii("suslik-seal-" + purpose + "-v1"), in);
  }

  private static byte[] aead (boolean encrypt, byte[] suite, byte[] sharedSecret, byte[] info, byte[] in) {
    byte[] pskIdHash = labeledExtract(suite, new byte[0], "psk_id_hash", new byte[0]);
    byte[] infoHash = labeledExtract(suite, new byte[0], "info_hash", info);
    byte[] ctx = Proto.concat(new byte[] {0}, pskIdHash, infoHash);
    byte[] secret = labeledExtract(suite, sharedSecret, "secret", new byte[0]);
    byte[] key = labeledExpand(suite, secret, "key", ctx, 32);
    byte[] nonce = labeledExpand(suite, secret, "base_nonce", ctx, 12);
    try {
      Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
      c.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
      return c.doFinal(in);
    } catch (GeneralSecurityException e) {
      throw new ProtoException("cannot open: " + e.getClass().getSimpleName());
    }
  }

  static byte[] i2osp (int n, int len) {
    byte[] b = new byte[len];
    for (int i = 0; i < len; i++) b[len - 1 - i] = (byte) (n >>> (8 * i));
    return b;
  }

  /** RFC 9180 LabeledExtract with HKDF-SHA256, under [suite] (the HPKE or the KEM suite id). */
  static byte[] labeledExtract (byte[] suite, byte[] salt, String label, byte[] ikm) {
    byte[] s = salt.length == 0 ? new byte[32] : salt;
    return Proto.hmacSha256(s, Proto.concat(Proto.ascii("HPKE-v1"), suite, Proto.ascii(label), ikm));
  }

  /** RFC 9180 LabeledExpand with HKDF-SHA256. */
  static byte[] labeledExpand (byte[] suite, byte[] prk, String label, byte[] info, int len) {
    byte[] labeled = Proto.concat(i2osp(len, 2), Proto.ascii("HPKE-v1"), suite, Proto.ascii(label), info);
    return hkdfExpand(prk, labeled, len);
  }

  // ------------------------------------------------------------------------------------------ DHKEM(P-256): the audit wrap

  public static final int P256_KEM = 0x0010;
  private static final byte[] P256_SUITE = Proto.concat(Proto.ascii("HPKE"), i2osp(P256_KEM, 2), i2osp(KDF_ID, 2), i2osp(AEAD_ID, 2));
  private static final byte[] P256_KEM_SUITE = Proto.concat(Proto.ascii("KEM"), i2osp(P256_KEM, 2));
  public static final String AUDIT_WRAP_INFO = "suslik-audit-wrap-v1";

  /** ECDH with the recipient's private key (the keystore's PURPOSE_AGREE_KEY key on Android): the x-coordinate. */
  public interface Agreement {
    byte[] dh (java.security.PublicKey ephemeral);
  }

  static byte[] p256Shared (byte[] dh, byte[] enc, byte[] pkR) {
    byte[] prk = labeledExtract(P256_KEM_SUITE, new byte[0], "eae_prk", dh);
    return labeledExpand(P256_KEM_SUITE, prk, "shared_secret", Proto.concat(enc, pkR), 32);
  }

  /** HPKE base mode with DHKEM(P-256), HKDF-SHA256, AES-256-GCM to [pubB64u]; out = enc (65) ‖ ct, base64url. */
  public static String sealP256 (String pubB64u, String info, byte[] plaintext) {
    try {
      java.security.KeyPairGenerator g = java.security.KeyPairGenerator.getInstance("EC");
      g.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"), RANDOM);
      java.security.KeyPair eph = g.generateKeyPair();
      javax.crypto.KeyAgreement ka = javax.crypto.KeyAgreement.getInstance("ECDH");
      ka.init(eph.getPrivate());
      ka.doPhase(Proto.loadPub(pubB64u), true);
      byte[] enc = Proto.unb64u(Proto.pubOf(eph.getPublic()));
      byte[] ss = p256Shared(ka.generateSecret(), enc, Proto.unb64u(pubB64u));
      return Proto.b64u(Proto.concat(enc, aead(true, P256_SUITE, ss, Proto.ascii(info), plaintext)));
    } catch (GeneralSecurityException e) {
      throw new ProtoException("cannot seal: " + e.getClass().getSimpleName());
    }
  }

  /** Opens [sealedB64u] for the recipient whose public key is [pubB64u], doing ECDH through [agree]. */
  public static byte[] openP256 (Agreement agree, String pubB64u, String info, String sealedB64u) {
    byte[] blob = Proto.unb64u(sealedB64u);
    if (blob.length < 65 + 16) throw new ProtoException("too short to be sealed");
    byte[] enc = Arrays.copyOfRange(blob, 0, 65);
    byte[] dh = agree.dh(Proto.loadPub(Proto.b64u(enc)));
    if (dh == null || dh.length != 32) throw new ProtoException("no agreement");
    return aead(false, P256_SUITE, p256Shared(dh, enc, Proto.unb64u(pubB64u)), Proto.ascii(info), Arrays.copyOfRange(blob, 65, blob.length));
  }

  /** A software key's agreement (tests and the demo). */
  public static Agreement agreement (java.security.PrivateKey priv) {
    return eph -> {
      try {
        javax.crypto.KeyAgreement ka = javax.crypto.KeyAgreement.getInstance("ECDH");
        ka.init(priv);
        ka.doPhase(eph, true);
        return ka.generateSecret();
      } catch (GeneralSecurityException e) {
        return null;
      }
    };
  }

  static byte[] hkdfExpand (byte[] prk, byte[] info, int len) {
    byte[] out = new byte[len];
    byte[] t = new byte[0];
    int o = 0;
    for (int i = 1; o < len; i++) {
      t = Proto.hmacSha256(prk, Proto.concat(t, info, new byte[] {(byte) i}));
      int n = Math.min(t.length, len - o);
      System.arraycopy(t, 0, out, o, n);
      o += n;
    }
    return out;
  }
}
