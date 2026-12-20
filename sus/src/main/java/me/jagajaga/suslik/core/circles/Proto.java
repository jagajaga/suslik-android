/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The front desk's wire format (jagajaga/suslik frontdesk/PROTOCOL.md, the port of frontdesk/proto.py): base64url and
 * hex, P-256 keys and raw signatures, the owner's envelopes over a Merkle root of typed, salted leaves, component
 * signatures, the genesis, the typed codes, and the asker's canonical ask, WebAuthn challenge and confirmation code.
 * Pure functions; checked against frontdesk/vectors/*.json (sus/src/test/resources/circles/vectors).
 */
public final class Proto {
  private Proto () { }

  public static final int VERSION = 1;
  public static final int MERKLE_DEPTH = 8;
  public static final List<String> CHAINS = Collections.unmodifiableList(Arrays.asList("approvers", "askers", "release", "changes"));
  public static final byte[] LABEL_DECIDE = ascii("suslik-decide-v1");
  public static final byte[] LABEL_CHANGE = ascii("suslik-change-v1");
  public static final Set<String> LEAF_TYPES = set("change", "decision.page", "decision.sender", "text");
  public static final List<String> COMPONENTS = Collections.unmodifiableList(Arrays.asList("desk-core", "desk-gate",
    "desk-export", "day-signer", "desk-llm-proxy", "draft-check", "contour-label", "graph-tools", "calendar-horizon",
    "federation", "fed-signer", "keyring"));
  public static final Set<String> ENV_KEYS = set("salt", "id", "op", "ts", "nonce", "key", "ctr", "heads");
  public static final Set<String> GENESIS_KEYS = set("v", "approvers", "audit_pub", "recovery_pub", "components", "blob_sha256", "ts", "salt", "hmac");
  public static final Set<String> ASK_KEYS = set("text", "owner_only", "lang", "tz");

  private static final SecureRandom RANDOM = new SecureRandom();

  static Set<String> set (String... s) {
    return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(s)));
  }

  static byte[] ascii (String s) {
    return s.getBytes(StandardCharsets.US_ASCII);
  }

  // ------------------------------------------------------------------------------------------ text encodings

  private static final char[] B64U = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray();
  private static final char[] HEX = "0123456789abcdef".toCharArray();

  public static String b64u (byte[] b) {
    StringBuilder sb = new StringBuilder((b.length * 4 + 2) / 3);
    int i = 0;
    for (; i + 3 <= b.length; i += 3) {
      int n = ((b[i] & 0xff) << 16) | ((b[i + 1] & 0xff) << 8) | (b[i + 2] & 0xff);
      sb.append(B64U[n >>> 18]).append(B64U[(n >>> 12) & 63]).append(B64U[(n >>> 6) & 63]).append(B64U[n & 63]);
    }
    int rest = b.length - i;
    if (rest == 1) {
      int n = (b[i] & 0xff) << 16;
      sb.append(B64U[n >>> 18]).append(B64U[(n >>> 12) & 63]);
    } else if (rest == 2) {
      int n = ((b[i] & 0xff) << 16) | ((b[i + 1] & 0xff) << 8);
      sb.append(B64U[n >>> 18]).append(B64U[(n >>> 12) & 63]).append(B64U[(n >>> 6) & 63]);
    }
    return sb.toString();
  }

  /** base64url without padding, with exactly one spelling: stray bits in the last character are refused. */
  public static byte[] unb64u (String s) {
    if (s == null) throw new ProtoException("not base64url");
    int len = s.length();
    if (len % 4 == 1) throw new ProtoException("not base64url");
    int[] v = new int[len];
    for (int i = 0; i < len; i++) {
      char c = s.charAt(i);
      int x;
      if (c >= 'A' && c <= 'Z') x = c - 'A';
      else if (c >= 'a' && c <= 'z') x = c - 'a' + 26;
      else if (c >= '0' && c <= '9') x = c - '0' + 52;
      else if (c == '-') x = 62;
      else if (c == '_') x = 63;
      else throw new ProtoException("not base64url");
      v[i] = x;
    }
    byte[] out = new byte[len * 3 / 4];
    int o = 0, i = 0;
    for (; i + 4 <= len; i += 4) {
      int n = (v[i] << 18) | (v[i + 1] << 12) | (v[i + 2] << 6) | v[i + 3];
      out[o++] = (byte) (n >>> 16);
      out[o++] = (byte) (n >>> 8);
      out[o++] = (byte) n;
    }
    int rest = len - i;
    if (rest == 2) {
      if ((v[i + 1] & 15) != 0) throw new ProtoException("not canonical base64url");
      out[o++] = (byte) ((v[i] << 2) | (v[i + 1] >>> 4));
    } else if (rest == 3) {
      if ((v[i + 2] & 3) != 0) throw new ProtoException("not canonical base64url");
      int n = (v[i] << 10) | (v[i + 1] << 4) | (v[i + 2] >>> 2);
      out[o++] = (byte) (n >>> 8);
      out[o++] = (byte) n;
    }
    return o == out.length ? out : Arrays.copyOf(out, o);
  }

  public static String hex (byte[] b) {
    char[] c = new char[b.length * 2];
    for (int i = 0; i < b.length; i++) {
      c[2 * i] = HEX[(b[i] >>> 4) & 15];
      c[2 * i + 1] = HEX[b[i] & 15];
    }
    return new String(c);
  }

  public static byte[] unhex (String s) {
    if (s == null || s.length() % 2 != 0) throw new ProtoException("not hex");
    byte[] out = new byte[s.length() / 2];
    for (int i = 0; i < out.length; i++) {
      int hi = Character.digit(s.charAt(2 * i), 16), lo = Character.digit(s.charAt(2 * i + 1), 16);
      if (hi < 0 || lo < 0) throw new ProtoException("not hex");
      out[i] = (byte) ((hi << 4) | lo);
    }
    return out;
  }

  /** A 32-byte hash as lowercase hex, and only that. */
  public static byte[] unhex32 (String s) {
    if (s == null || s.length() != 64 || !s.equals(s.toLowerCase(java.util.Locale.ROOT))) {
      throw new ProtoException("not a 32-byte lowercase hex hash");
    }
    return unhex(s);
  }

  public static byte[] sha256 (byte[]... parts) {
    try {
      MessageDigest d = MessageDigest.getInstance("SHA-256");
      for (byte[] p : parts) d.update(p);
      return d.digest();
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  public static String hx (byte[] b) {
    return hex(sha256(b));
  }

  private static final java.util.regex.Pattern SHA256 = java.util.regex.Pattern.compile("[0-9a-f]{64}");

  /** A sha256 as a record names one: exactly 64 lowercase hex digits. */
  public static boolean shaOk (Object h) {
    return h instanceof String && SHA256.matcher((String) h).matches();
  }

  /** hex(sha256(dcbor(v))): the hash of a signed object, a record or a content row. */
  public static String dhash (Object v) {
    return hx(Dcbor.encode(v));
  }

  public static byte[] random (int n) {
    byte[] b = new byte[n];
    RANDOM.nextBytes(b);
    return b;
  }

  /** 128 random bits, base64url: a leaf's or an envelope's salt. */
  public static String salt () {
    return b64u(random(16));
  }

  public static byte[] concat (byte[]... parts) {
    int n = 0;
    for (byte[] p : parts) n += p.length;
    byte[] out = new byte[n];
    int o = 0;
    for (byte[] p : parts) {
      System.arraycopy(p, 0, out, o, p.length);
      o += p.length;
    }
    return out;
  }

  // ------------------------------------------------------------------------------------------ P-256

  private static final BigInteger P256_P = new BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16);
  private static final BigInteger P256_B = new BigInteger("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16);
  private static final BigInteger P256_N = new BigInteger("ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551", 16);
  private static volatile ECParameterSpec p256;

  public static ECParameterSpec p256 () {
    ECParameterSpec s = p256;
    if (s == null) {
      try {
        AlgorithmParameters ap = AlgorithmParameters.getInstance("EC");
        ap.init(new ECGenParameterSpec("secp256r1"));
        p256 = s = ap.getParameterSpec(ECParameterSpec.class);
      } catch (Exception e) {
        throw new IllegalStateException(e);
      }
    }
    return s;
  }

  /** A public key from base64url of its 65-byte SEC1 uncompressed point, checked to lie on P-256. */
  public static PublicKey loadPub (String pubB64u) {
    byte[] raw = unb64u(pubB64u);
    if (raw.length != 65 || raw[0] != 4) throw new ProtoException("not an uncompressed P-256 point");
    BigInteger x = new BigInteger(1, Arrays.copyOfRange(raw, 1, 33));
    BigInteger y = new BigInteger(1, Arrays.copyOfRange(raw, 33, 65));
    if (x.compareTo(P256_P) >= 0 || y.compareTo(P256_P) >= 0) throw new ProtoException("not a P-256 point");
    BigInteger lhs = y.multiply(y).mod(P256_P);
    BigInteger rhs = x.pow(3).subtract(x.multiply(BigInteger.valueOf(3))).add(P256_B).mod(P256_P);
    if (!lhs.equals(rhs)) throw new ProtoException("not a P-256 point");
    try {
      return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x, y), p256()));
    } catch (Exception e) {
      throw new ProtoException("not a P-256 point");
    }
  }

  /** base64url of the SEC1 uncompressed point of a P-256 public key (any provider's, the Android keystore's too). */
  public static String pubOf (PublicKey key) {
    if (!(key instanceof java.security.interfaces.ECPublicKey)) throw new ProtoException("not an EC key");
    ECPoint w = ((java.security.interfaces.ECPublicKey) key).getW();
    return b64u(concat(new byte[] {4}, fixed32(w.getAffineX()), fixed32(w.getAffineY())));
  }

  static byte[] fixed32 (BigInteger n) {
    byte[] b = n.toByteArray();
    if (b.length == 32) return b;
    if (b.length > 32) {
      if (b.length == 33 && b[0] == 0) return Arrays.copyOfRange(b, 1, 33);
      throw new ProtoException("not a 32-byte number");
    }
    byte[] out = new byte[32];
    System.arraycopy(b, 0, out, 32 - b.length, b.length);
    return out;
  }

  /** A key id: hex(sha256(SEC1))[:32]. */
  public static String keyId (String pubB64u) {
    return hx(unb64u(pubB64u)).substring(0, 32);
  }

  /** A software P-256 private key from its scalar (tests, vectors, the recovery approver decrypted from its blob). */
  public static PrivateKey privFromScalar (byte[] scalar) {
    try {
      return KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(new BigInteger(1, scalar), p256()));
    } catch (Exception e) {
      throw new ProtoException("not a P-256 scalar");
    }
  }

  public static byte[] scalarOf (PrivateKey key) {
    return fixed32(((ECPrivateKey) key).getS());
  }

  /** The public half of a software key, from its scalar: G·s. */
  public static String pubOfScalar (byte[] scalar) {
    org.bouncycastle.math.ec.ECPoint q = org.bouncycastle.crypto.ec.CustomNamedCurves.getByName("secp256r1").getG()
      .multiply(new BigInteger(1, scalar)).normalize();
    return b64u(q.getEncoded(false));
  }

  /** The DER an Android keystore (or WebAuthn) returns, as raw r‖s (64 bytes). */
  public static byte[] derToRaw (byte[] der) {
    try {
      int i = 0;
      if (der[i++] != 0x30) throw new ProtoException("not a DER signature");
      int len = der[i++] & 0xff;
      if (len == 0x81) len = der[i++] & 0xff;
      if (len != der.length - i) throw new ProtoException("not a DER signature");
      byte[][] rs = new byte[2][];
      for (int k = 0; k < 2; k++) {
        if (der[i++] != 0x02) throw new ProtoException("not a DER signature");
        int l = der[i++] & 0xff;
        rs[k] = fixed32(new BigInteger(1, Arrays.copyOfRange(der, i, i + l)));
        i += l;
      }
      if (i != der.length) throw new ProtoException("not a DER signature");
      return concat(rs[0], rs[1]);
    } catch (ArrayIndexOutOfBoundsException e) {
      throw new ProtoException("not a DER signature");
    }
  }

  public static byte[] rawToDer (byte[] raw) {
    if (raw.length != 64) throw new ProtoException("a signature is 64 bytes");
    byte[] r = new BigInteger(1, Arrays.copyOfRange(raw, 0, 32)).toByteArray();
    byte[] s = new BigInteger(1, Arrays.copyOfRange(raw, 32, 64)).toByteArray();
    int len = 2 + r.length + 2 + s.length;
    byte[] out = new byte[2 + len];
    int o = 0;
    out[o++] = 0x30;
    out[o++] = (byte) len;
    out[o++] = 0x02;
    out[o++] = (byte) r.length;
    System.arraycopy(r, 0, out, o, r.length);
    o += r.length;
    out[o++] = 0x02;
    out[o++] = (byte) s.length;
    System.arraycopy(s, 0, out, o, s.length);
    return out;
  }

  /** ECDSA P-256 SHA-256 over msg with a software key: raw r‖s, base64url. */
  public static String signRaw (PrivateKey key, byte[] msg) {
    try {
      Signature s = Signature.getInstance("SHA256withECDSA");
      s.initSign(key);
      s.update(msg);
      return b64u(derToRaw(s.sign()));
    } catch (java.security.GeneralSecurityException e) {
      throw new ProtoException("cannot sign: " + e.getMessage());
    }
  }

  /** A raw r‖s signature over msg; high and low S both pass. Any malformed input is false. */
  public static boolean verifyRaw (String pubB64u, byte[] msg, String sigB64u) {
    try {
      byte[] sig = unb64u(sigB64u);
      if (sig.length != 64) return false;
      BigInteger r = new BigInteger(1, Arrays.copyOfRange(sig, 0, 32)), s = new BigInteger(1, Arrays.copyOfRange(sig, 32, 64));
      if (r.signum() == 0 || s.signum() == 0 || r.compareTo(P256_N) >= 0 || s.compareTo(P256_N) >= 0) return false;
      return verifyDer(loadPub(pubB64u), msg, rawToDer(sig));
    } catch (ProtoException e) {
      return false;
    }
  }

  static boolean verifyDer (PublicKey pub, byte[] msg, byte[] der) {
    try {
      Signature v = Signature.getInstance("SHA256withECDSA");
      v.initVerify(pub);
      v.update(msg);
      return v.verify(der);
    } catch (Exception e) {
      return false;
    }
  }

  // ------------------------------------------------------------------------------------------ the Merkle tree

  public static byte[] leafHash (Map<String, Object> leaf) {
    if (leaf == null || !LEAF_TYPES.contains(leaf.get("t")) || !(leaf.get("salt") instanceof String)) {
      throw new ProtoException("not a typed, salted leaf");
    }
    if (unb64u((String) leaf.get("salt")).length != 16) throw new ProtoException("a leaf's salt is 128 bits");
    return sha256(new byte[] {0}, Dcbor.encode(leaf));
  }

  static byte[] inner (byte[] a, byte[] b) {
    return sha256(new byte[] {1}, a, b);
  }

  /** Supplies the padding leaves' hashes (random in real use; fixed in the vectors). */
  public interface Pad {
    List<byte[]> next (int n);
  }

  public static final Pad RANDOM_PAD = n -> {
    List<byte[]> out = new ArrayList<>(n);
    for (int i = 0; i < n; i++) out.add(random(32));
    return out;
  };

  /** The root over the leaf hashes padded to 2^8, and each real leaf's path (sibling hashes, bottom up, hex). */
  public static final class Tree {
    public final byte[] root;
    public final List<List<String>> paths;

    Tree (byte[] root, List<List<String>> paths) {
      this.root = root;
      this.paths = paths;
    }
  }

  public static Tree merkle (List<byte[]> leafHashes, Pad pad) {
    int n = leafHashes.size(), width = 1 << MERKLE_DEPTH;
    if (n < 1 || n > width) throw new ProtoException("a batch holds 1 to 256 leaves");
    List<byte[]> level = new ArrayList<>(leafHashes);
    level.addAll((pad == null ? RANDOM_PAD : pad).next(width - n));
    List<List<String>> paths = new ArrayList<>();
    int[] idx = new int[n];
    for (int j = 0; j < n; j++) {
      paths.add(new ArrayList<>());
      idx[j] = j;
    }
    while (level.size() > 1) {
      for (int j = 0; j < n; j++) {
        paths.get(j).add(hex(level.get(idx[j] ^ 1)));
        idx[j] >>= 1;
      }
      List<byte[]> up = new ArrayList<>(level.size() / 2);
      for (int k = 0; k < level.size(); k += 2) up.add(inner(level.get(k), level.get(k + 1)));
      level = up;
    }
    return new Tree(level.get(0), paths);
  }

  public static byte[] merkleRootFrom (byte[] leafHash, long index, List<Object> path) {
    if (index < 0 || index >= (1 << MERKLE_DEPTH) || path == null || path.size() != MERKLE_DEPTH) {
      throw new ProtoException("a path has exactly 8 hashes");
    }
    byte[] h = leafHash;
    long i = index;
    for (Object sib : path) {
      byte[] s = unhex32(Dcbor.str(sib, "a path hash"));
      h = (i & 1) == 1 ? inner(s, h) : inner(h, s);
      i >>= 1;
    }
    return h;
  }

  // ------------------------------------------------------------------------------------------ envelopes

  public static void checkEnv (Map<String, Object> env) {
    if (env == null || !env.keySet().equals(ENV_KEYS)) {
      throw new ProtoException("an envelope has exactly salt, id, op, ts, nonce, key, ctr, heads");
    }
    if (unb64u(Dcbor.str(env.get("salt"), "salt")).length != 16 || unb64u(Dcbor.str(env.get("nonce"), "nonce")).length < 16) {
      throw new ProtoException("salt is 128 bits, nonce at least 128");
    }
    if (!(env.get("op") instanceof String) || ((String) env.get("op")).isEmpty()
      || !(env.get("id") instanceof String) || ((String) env.get("id")).isEmpty()) {
      throw new ProtoException("op and id are text");
    }
    for (String k : new String[] {"ts", "ctr"}) {
      Object v = env.get(k);
      if (!(v instanceof Long || v instanceof Integer) || ((Number) v).longValue() < 0) {
        throw new ProtoException(k + " is a non-negative integer");
      }
    }
    if (!(env.get("key") instanceof String) || ((String) env.get("key")).length() != 32) {
      throw new ProtoException("key is a key id");
    }
    Map<String, Object> heads = Dcbor.map(env.get("heads"), "heads");
    if (!heads.keySet().equals(new HashSet<>(CHAINS))) throw new ProtoException("heads names the four chains");
    for (String c : CHAINS) unhex32(Dcbor.str(heads.get(c), "a head"));
  }

  /** C = sha256(dcbor(the envelope, with heads.approvers left out: it is signed in clear)). */
  public static byte[] commitment (Map<String, Object> env) {
    checkEnv(env);
    Map<String, Object> c = new LinkedHashMap<>(env);
    Map<String, Object> heads = new LinkedHashMap<>(Dcbor.map(env.get("heads"), "heads"));
    heads.remove("approvers");
    c.put("heads", heads);
    return sha256(Dcbor.encode(c));
  }

  public static byte[] labelFor (String op) {
    return "asks.decide".equals(op) || "asks.decide1".equals(op) ? LABEL_DECIDE : LABEL_CHANGE;
  }

  public static byte[] signedMessage (byte[] label, byte[] c, String headsApprovers, byte[] root) {
    if (c.length != 32 || root.length != 32) throw new ProtoException("C and the root are 32 bytes");
    return concat(label, c, unhex32(headsApprovers), root);
  }

  public static String headsApprovers (Map<String, Object> env) {
    return Dcbor.str(Dcbor.map(env.get("heads"), "heads").get("approvers"), "heads.approvers");
  }

  public static byte[] envelopeMessage (Map<String, Object> env, byte[] root) {
    return signedMessage(labelFor(Dcbor.str(env.get("op"), "op")), commitment(env), headsApprovers(env), root);
  }

  /** One leaf of a signed envelope, checked against the signer's public key. Anything malformed is false. */
  public static boolean verifyLeaf (Map<String, Object> env, Map<String, Object> leaf, long index, List<Object> path, String sig, String pub) {
    try {
      byte[] root = merkleRootFrom(leafHash(leaf), index, path);
      return verifyRaw(pub, envelopeMessage(env, root), sig);
    } catch (ProtoException e) {
      return false;
    }
  }

  /** The asker page's check: it has C, never the envelope. */
  public static boolean verifyPageLeaf (String cHex, String headsApprovers, String op, Map<String, Object> leaf, long index,
                                        List<Object> path, String sig, String pub) {
    try {
      byte[] root = merkleRootFrom(leafHash(leaf), index, path);
      return verifyRaw(pub, signedMessage(labelFor(op), unhex32(cHex), headsApprovers, root), sig);
    } catch (ProtoException e) {
      return false;
    }
  }

  /** What the approver key signs for an envelope over these leaves, and the leaves' paths: sign {@link Prepared#message}. */
  public static final class Prepared {
    public final Map<String, Object> env;
    public final List<Map<String, Object>> leaves;
    public final Tree tree;
    public final byte[] message;

    Prepared (Map<String, Object> env, List<Map<String, Object>> leaves, Tree tree) {
      this.env = env;
      this.leaves = leaves;
      this.tree = tree;
      this.message = envelopeMessage(env, tree.root);
    }

    /** The wire form {env, leaves: [{leaf, index, path}], sig} once the key signed {@link #message} (raw r‖s). */
    public Map<String, Object> signed (byte[] rawSig) {
      if (rawSig.length != 64) throw new ProtoException("a signature is 64 bytes");
      Map<String, Object> out = new LinkedHashMap<>();
      out.put("env", env);
      List<Object> ls = new ArrayList<>();
      for (int i = 0; i < leaves.size(); i++) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("leaf", leaves.get(i));
        item.put("index", (long) i);
        item.put("path", new ArrayList<Object>(tree.paths.get(i)));
        ls.add(item);
      }
      out.put("leaves", ls);
      out.put("sig", b64u(rawSig));
      return out;
    }
  }

  public static Prepared prepare (Map<String, Object> env, List<Map<String, Object>> leaves, Pad pad) {
    List<byte[]> hs = new ArrayList<>();
    for (Map<String, Object> l : leaves) hs.add(leafHash(l));
    return new Prepared(env, leaves, merkle(hs, pad));
  }

  /** A new envelope: fresh salt, id and nonce. */
  public static Map<String, Object> newEnv (String op, long tsMs, String keyId, long ctr, Map<String, String> heads) {
    Map<String, Object> env = new LinkedHashMap<>();
    env.put("salt", salt());
    env.put("id", hex(random(16)));
    env.put("op", op);
    env.put("ts", tsMs);
    env.put("nonce", b64u(random(16)));
    env.put("key", keyId);
    env.put("ctr", ctr);
    Map<String, Object> h = new LinkedHashMap<>();
    for (String c : CHAINS) h.put(c, heads.get(c));
    env.put("heads", h);
    checkEnv(env);
    return env;
  }

  /** A change leaf {t, salt, chain, op, obj, base_version, body}. */
  public static Map<String, Object> changeLeaf (String chain, String op, String obj, long baseVersion, Map<String, Object> body) {
    if (!CHAINS.contains(chain)) throw new ProtoException("no such chain");
    Map<String, Object> l = new LinkedHashMap<>();
    l.put("t", "change");
    l.put("salt", salt());
    l.put("chain", chain);
    l.put("op", op);
    l.put("obj", obj);
    l.put("base_version", baseVersion);
    l.put("body", body);
    return l;
  }

  // ------------------------------------------------------------------------------------------ component keys

  public static byte[] componentMessage (String component, String kind, Object obj) {
    if (!COMPONENTS.contains(component) || kind == null || kind.isEmpty()) throw new ProtoException("unknown component or kind");
    for (int i = 0; i < kind.length(); i++) {
      char c = kind.charAt(i);
      if (!(Character.isLetterOrDigit(c) && c < 128) && c != '-' && c != '.') throw new ProtoException("unknown component or kind");
    }
    return concat(ascii("suslik-" + component + "-" + kind + "-v1"), sha256(Dcbor.encode(obj)));
  }

  public static boolean componentVerify (String pub, String component, String kind, Object obj, String sig) {
    try {
      return verifyRaw(pub, componentMessage(component, kind, obj), sig);
    } catch (ProtoException e) {
      return false;
    }
  }

  // ------------------------------------------------------------------------------------------ the genesis

  public static String genesisMac (byte[] secret, Map<String, Object> bundle) {
    Map<String, Object> body = new LinkedHashMap<>(bundle);
    body.remove("hmac");
    return b64u(hmacSha256(secret, concat(ascii("suslik-genesis-v1"), Dcbor.encode(body))));
  }

  public static byte[] hmacSha256 (byte[] key, byte[] msg) {
    try {
      Mac m = Mac.getInstance("HmacSHA256");
      m.init(new SecretKeySpec(key, "HmacSHA256"));
      return m.doFinal(msg);
    } catch (java.security.GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * The committed genesis (PROTOCOL.md §4): the bundle with ts and salt replaced by C = hex(H(dCBOR({salt, ts}))), so
   * the asker page, given only this, does not learn when circles was set up. The file keeps ts and salt as its opening.
   */
  public static Map<String, Object> committedGenesis (Map<String, Object> bundle) {
    Map<String, Object> opening = new LinkedHashMap<>();
    opening.put("salt", bundle.get("salt"));
    opening.put("ts", bundle.get("ts"));
    Map<String, Object> c = new LinkedHashMap<>(bundle);
    c.remove("ts");
    c.remove("salt");
    c.put("C", dhash(opening));
    return c;
  }

  /**
   * What the terminal, the app and an invite link show and pin, and every chain's first head: hex(H(dCBOR(committed
   * genesis))), never the hash of the file.
   */
  public static String fingerprint (Map<String, Object> bundle) {
    return dhash(committedGenesis(bundle));
  }

  /** The fingerprint of anchor/genesis.cbor's bytes. */
  public static String fingerprint (byte[] genesisBytes) {
    return fingerprint(Dcbor.map(Dcbor.decode(genesisBytes), "the genesis"));
  }

  /**
   * A record's committed form (PROTOCOL.md §4): the record with env replaced by what a signature check needs in clear,
   * {v, chain, seq, prev, C, key, op, heads_approvers, leaf, index, path, sig}; when and how often the owner signed
   * stays inside the salted C.
   */
  public static Map<String, Object> committedRecord (Map<String, Object> record) {
    Map<String, Object> env = Dcbor.map(record.get("env"), "env");
    Map<String, Object> c = new LinkedHashMap<>();
    for (String k : new String[] {"v", "chain", "seq", "prev"}) c.put(k, record.get(k));
    c.put("C", hex(commitment(env)));
    c.put("key", env.get("key"));
    c.put("op", env.get("op"));
    c.put("heads_approvers", Dcbor.map(env.get("heads"), "heads").get("approvers"));
    for (String k : new String[] {"leaf", "index", "path", "sig"}) c.put(k, record.get(k));
    return c;
  }

  /** A record's hash, and so a chain's head: hex(H(dCBOR(committed form))), never the hash of the file. */
  public static String recordHash (Map<String, Object> record) {
    return dhash(committedRecord(record));
  }

  /** Twenty digits in groups of five, for a person to compare on two screens. */
  public static String shortFingerprint (String fpHex) {
    BigInteger n = new BigInteger(fpHex.substring(0, 20), 16).mod(BigInteger.TEN.pow(20));
    String s = String.format(java.util.Locale.ROOT, "%020d", n);
    return s.substring(0, 5) + " " + s.substring(5, 10) + " " + s.substring(10, 15) + " " + s.substring(15, 20);
  }

  public static final String B32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

  /** The 128-bit enrolment secret (or a recovery code) as 26 base32 characters. */
  public static String typedCode (byte[] secret) {
    if (secret.length != 16) throw new ProtoException("a code is 128 bits");
    BigInteger n = new BigInteger(1, secret).shiftLeft(2);
    StringBuilder sb = new StringBuilder(26);
    for (int i = 0; i < 26; i++) sb.append(B32.charAt(n.shiftRight(5 * (25 - i)).intValue() & 31));
    return sb.toString();
  }

  /**
   * A typed or pasted code back to its 16 bytes; spaces and dashes are ignored, case too. A paste from a password
   * manager may bring a line break, a tab, a no-break space or a zero-width one with it: those are spaces too.
   */
  public static byte[] untypedCode (String code) {
    StringBuilder c = new StringBuilder();
    for (char ch : code.toUpperCase(java.util.Locale.ROOT).toCharArray()) if (!isCodeSpace(ch)) c.append(ch);
    if (c.length() != 26) throw new ProtoException("a code is 26 base32 characters");
    BigInteger n = BigInteger.ZERO;
    for (int i = 0; i < 26; i++) {
      int k = B32.indexOf(c.charAt(i));
      if (k < 0) throw new ProtoException("a code is 26 base32 characters");
      n = n.shiftLeft(5).or(BigInteger.valueOf(k));
    }
    if (n.testBit(0) || n.testBit(1)) throw new ProtoException("not a code");
    return fixedLen(n.shiftRight(2), 16);
  }

  /** What a code may have between its letters, typed or pasted: any space or line break, a dash, an invisible format mark. */
  static boolean isCodeSpace (char ch) {
    return Character.isWhitespace(ch) || Character.isSpaceChar(ch) || Character.getType(ch) == Character.FORMAT
      || Character.getType(ch) == Character.DASH_PUNCTUATION;
  }

  static byte[] fixedLen (BigInteger n, int len) {
    byte[] b = n.toByteArray();
    byte[] out = new byte[len];
    int copy = Math.min(b.length, len);
    System.arraycopy(b, b.length - copy, out, len - copy, copy);
    return out;
  }

  /** A typed code in groups, for reading aloud or copying from a screen: XXXXX XXXXX … (the last group is one longer). */
  public static String groupedCode (String code) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < code.length(); i += 5) {
      if (i > 0) sb.append(' ');
      sb.append(code, i, Math.min(code.length(), i + 5));
    }
    return sb.toString();
  }

  /**
   * A code as a screen draws it to write down: [groupedCode]'s characters in the same order, in rows of at most 15 as even
   * as the code allows, each row in three groups as even as the row allows, so that no group is a lone character
   * (26: "XXXXX XXXX XXXX" twice). Copy still copies [groupedCode]'s form; the characters are the same.
   */
  public static String codeLines (String code) {
    String s = code.replace(" ", "");
    int n = s.length(), rows = Math.max(1, (n + 14) / 15), at = 0;
    StringBuilder sb = new StringBuilder();
    for (int r = 0; r < rows; r++) {
      int len = n / rows + (r < n % rows ? 1 : 0), groups = Math.max(1, Math.min(3, len / 2));
      if (r > 0) sb.append('\n');
      for (int g = 0; g < groups; g++) {
        int k = len / groups + (g < len % groups ? 1 : 0);
        if (g > 0) sb.append(' ');
        sb.append(s, at, at + k);
        at += k;
      }
    }
    return sb.toString();
  }

  // ------------------------------------------------------------------------------------------ askers

  /** The canonical ask {text, owner_only, lang, tz}: what the passkey assertion and every later check bind to. */
  public static String askSha256 (Map<String, Object> ask) {
    if (ask == null || !ask.keySet().equals(ASK_KEYS) || !(ask.get("owner_only") instanceof Boolean)) {
      throw new ProtoException("an ask is exactly {text, owner_only, lang, tz}");
    }
    for (String k : new String[] {"text", "lang", "tz"}) {
      if (!(ask.get(k) instanceof String)) throw new ProtoException("text, lang and tz are text");
    }
    String text = (String) ask.get("text");
    if (!Normalizer.normalize(text, Normalizer.Form.NFC).equals(text)) throw new ProtoException("the question is not NFC");
    return dhash(ask);
  }

  /** H(gate_nonce (16 bytes) ‖ ts (8 bytes, big-endian ms) ‖ sha256 of the canonical ask). */
  public static byte[] webauthnChallenge (String gateNonceB64u, long tsMs, String askHex) {
    byte[] n = unb64u(gateNonceB64u);
    if (n.length != 16) throw new ProtoException("the gate's nonce is 128 bits");
    byte[] ts = new byte[8];
    for (int i = 0; i < 8; i++) ts[i] = (byte) (tsMs >>> (8 * (7 - i)));
    return sha256(n, ts, unhex32(askHex));
  }

  /** Six digits: H(credential public key (SEC1) ‖ asker id ‖ the owner's 64-bit nonce), first 8 bytes mod 10^6. */
  public static String confirmationCode (String credPubB64u, String askerId, String nonceB64u) {
    byte[] nonce = unb64u(nonceB64u);
    if (nonce.length != 8) throw new ProtoException("the confirmation nonce is 64 bits");
    byte[] d = sha256(unb64u(credPubB64u), askerId.getBytes(StandardCharsets.UTF_8), nonce);
    BigInteger n = new BigInteger(1, Arrays.copyOf(d, 8)).mod(BigInteger.valueOf(1_000_000));
    return String.format(java.util.Locale.ROOT, "%06d", n.longValue());
  }

  /** A credential's key hash, hex(sha256(SEC1)): what the app records first, before any nonce exists (§9.1 5). */
  public static String credHash (String credPubB64u) {
    return hx(unb64u(credPubB64u));
  }
}
