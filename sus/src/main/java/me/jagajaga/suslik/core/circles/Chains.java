/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The four signed chains and the genesis (docs/CIRCLES.md §8.2; frontdesk/PROTOCOL.md §4): the port of
 * frontdesk/chains.py's verify for the owner's app. The app replays every chain itself, from the genesis it pinned at
 * enrolment, never trusting desk-core or the gateway, which only relay the records. Anything that does not verify
 * throws {@link ChainException}: the app then decides nothing and shows the failure.
 */
public final class Chains {
  private Chains () { }

  public static final int MAX_RECORDS = 1_000_000;
  public static final long RECOVERY_DELAY_MS = 24L * 3600 * 1000;
  static final java.util.Set<String> RECORD_KEYS = Proto.set("v", "chain", "seq", "prev", "env", "leaf", "index", "path", "sig");
  static final java.util.Set<String> CHANGE_KEYS = Proto.set("t", "salt", "chain", "op", "obj", "base_version", "body");

  public static class ChainException extends Exception {
    public ChainException (String message) {
      super(message);
    }
  }

  public static final class Approver {
    public final String key, pub, kind;
    /** The approvers seq that added it; 0 = the genesis. */
    public final long added;
    /** The approvers seq of its revocation, or -1. */
    public long revokedAt = -1;

    Approver (String key, String pub, String kind, long added) {
      this.key = key;
      this.pub = pub;
      this.kind = kind;
      this.added = added;
    }

    public boolean revoked () {
      return revokedAt >= 0;
    }
  }

  public static final class Record {
    public final String chain, hash, prev, sig;
    public final long seq, index;
    public final Map<String, Object> env, leaf;
    public final List<Object> path;

    Record (String chain, long seq, String hash, String prev, Map<String, Object> env, Map<String, Object> leaf, long index, List<Object> path, String sig) {
      this.chain = chain;
      this.seq = seq;
      this.hash = hash;
      this.prev = prev;
      this.env = env;
      this.leaf = leaf;
      this.index = index;
      this.path = path;
      this.sig = sig;
    }

    public String op () {
      return (String) leaf.get("op");
    }

    public String obj () {
      return (String) leaf.get("obj");
    }

    public Map<String, Object> body () {
      Object b = leaf.get("body");
      return b instanceof Map ? Dcbor.map(b, "body") : Collections.emptyMap();
    }

    public long ts () {
      return Dcbor.num(env.get("ts"), "ts");
    }

    public String signer () {
      return (String) env.get("key");
    }
  }

  public static final class Rotation {
    public final long seq, effectiveMs;
    public final String recoveryPub, auditPub, old, newKey, newPub;
    public boolean cancelled, settled;

    Rotation (long seq, long effectiveMs, String recoveryPub, String auditPub, String old, String newKey, String newPub) {
      this.seq = seq;
      this.effectiveMs = effectiveMs;
      this.recoveryPub = recoveryPub;
      this.auditPub = auditPub;
      this.old = old;
      this.newKey = newKey;
      this.newPub = newPub;
    }
  }

  /** What a verified replay knows. */
  public static final class State {
    public final Map<String, Object> genesis;
    public final String fingerprint;
    public final Map<String, Approver> approvers = new LinkedHashMap<>();
    public final Map<String, String> components = new LinkedHashMap<>();
    /** Components added after the genesis that the app has no pin for (their published key is not visible here). */
    public final List<String> unpinnedComponents = new ArrayList<>();
    public String recoveryPub, auditPub;
    public final List<Rotation> pendingRotations = new ArrayList<>();
    public final Map<String, List<Record>> records = new LinkedHashMap<>();
    public final Map<String, String> heads = new LinkedHashMap<>();
    public final Map<String, Map<String, Long>> positions = new HashMap<>();
    public final Map<String, Long> versions = new HashMap<>();

    State (Map<String, Object> genesis, String fingerprint) {
      this.genesis = genesis;
      this.fingerprint = fingerprint;
      for (String c : Proto.CHAINS) records.put(c, new ArrayList<>());
    }

    public long seq (String chain) {
      return records.get(chain).size();
    }

    /** Valid at an approvers position: added at or before it, not revoked at or before it. -1 = now. */
    public boolean keyValid (String key, long atApproversSeq) {
      Approver a = approvers.get(key);
      if (a == null) return false;
      long pos = atApproversSeq < 0 ? seq("approvers") : atApproversSeq;
      return a.added <= pos && (a.revokedAt < 0 || a.revokedAt > pos);
    }

    public long approversSeqOf (String head) throws ChainException {
      Long pos = positions.get("approvers").get(head);
      if (pos == null) throw new ChainException("the envelope names an approvers head that is not in the chain");
      return pos;
    }

    /** Whether a head is in this chain (at any position). */
    public boolean hasHead (String chain, String head) {
      Map<String, Long> p = positions.get(chain);
      return p != null && p.containsKey(head);
    }

    public Map<String, String> validKeys () {
      Map<String, String> out = new LinkedHashMap<>();
      for (Approver a : approvers.values()) if (keyValid(a.key, -1)) out.put(a.key, a.pub);
      return out;
    }

    /** The version a new change to (chain, obj) must name as its base_version. */
    public long version (String chain, String obj) {
      Long v = versions.get(chain + "\u0000" + obj);
      return v == null ? 0 : v;
    }

    /** The newest record of (chain, obj), or null. */
    public Record latest (String chain, String obj) {
      List<Record> rs = records.get(chain);
      for (int i = rs.size() - 1; i >= 0; i--) if (obj.equals(rs.get(i).obj())) return rs.get(i);
      return null;
    }

    /** The newest record of a chain with this op, or null. */
    public Record latestOp (String chain, String op) {
      List<Record> rs = records.get(chain);
      for (int i = rs.size() - 1; i >= 0; i--) if (op.equals(rs.get(i).op())) return rs.get(i);
      return null;
    }

    /** The newest recovery public key whose rotation has taken effect; never one still pending. */
    public String effectiveRecoveryPub (long nowMs) {
      String pub = recoveryPub;
      for (Rotation r : pendingRotations) if (!r.cancelled && r.effectiveMs <= nowMs) pub = r.recoveryPub;
      return pub;
    }

    public Approver recoveryApprover () {
      for (Approver a : approvers.values()) if ("recovery".equals(a.kind) && !a.revoked()) return a;
      return null;
    }
  }

  /** A component's own published key (for component.add), or null when the reader cannot see it. */
  public interface Published {
    String pub (String component);
  }

  // ------------------------------------------------------------------------------------------ the genesis

  public static Map<String, Object> checkGenesis (byte[] raw) throws ChainException {
    Map<String, Object> g;
    try {
      g = Dcbor.map(Dcbor.decode(raw), "the genesis");
    } catch (ProtoException e) {
      throw new ChainException("the genesis is not well formed: " + e.getMessage());
    }
    try {
      if (!g.keySet().equals(Proto.GENESIS_KEYS) || !Long.valueOf(Proto.VERSION).equals(g.get("v"))) {
        throw new ChainException("the genesis has the wrong fields");
      }
      List<Object> apps = Dcbor.list(g.get("approvers"), "approvers");
      if (apps.isEmpty()) throw new ChainException("the genesis names no approver");
      int recovery = 0, hardware = 0;
      for (Object o : apps) {
        Map<String, Object> a = Dcbor.map(o, "an approver");
        if (!a.keySet().equals(Proto.set("key", "pub", "kind"))) throw new ChainException("an approver's key id does not match its key");
        if ("recovery".equals(a.get("kind"))) recovery++;
        else if ("hardware".equals(a.get("kind"))) hardware++;
        else throw new ChainException("the genesis has one recovery approver and at least one device");
        if (!Proto.keyId(Dcbor.str(a.get("pub"), "pub")).equals(a.get("key"))) throw new ChainException("an approver's key id does not match its key");
        Proto.loadPub((String) a.get("pub"));
      }
      if (recovery != 1 || hardware < 1) throw new ChainException("the genesis has one recovery approver and at least one device");
      for (Map.Entry<String, Object> e : Dcbor.map(g.get("components"), "components").entrySet()) {
        if (!Proto.COMPONENTS.contains(e.getKey())) throw new ChainException("unknown component " + e.getKey());
        Proto.loadPub(Dcbor.str(e.getValue(), "a component key"));
      }
      if (Proto.unb64u(Dcbor.str(g.get("salt"), "salt")).length != 16) throw new ChainException("the genesis salt is not 128 bits");
      Dcbor.num(g.get("ts"), "ts");
      for (String k : new String[] {"audit_pub", "recovery_pub"}) {
        if (Proto.unb64u(Dcbor.str(g.get(k), k)).length != Seal.PUB_LEN) throw new ChainException(k + " is not an X-Wing public key");
      }
    } catch (ProtoException e) {
      throw new ChainException("the genesis: " + e.getMessage());
    }
    return g;
  }

  // ------------------------------------------------------------------------------------------ replay

  static Map<String, Object> parseRecord (byte[] raw, String chain, long seq) throws ChainException {
    Map<String, Object> r;
    try {
      r = Dcbor.map(Dcbor.decode(raw), "a record");
    } catch (ProtoException e) {
      throw new ChainException(chain + " #" + seq + " is not well formed: " + e.getMessage());
    }
    if (!r.keySet().equals(RECORD_KEYS) || !Long.valueOf(Proto.VERSION).equals(r.get("v")) || !chain.equals(r.get("chain"))
      || !Long.valueOf(seq).equals(r.get("seq"))) {
      throw new ChainException(chain + " #" + seq + " has the wrong fields or position");
    }
    Object l = r.get("leaf");
    if (!(l instanceof Map)) throw new ChainException(chain + " #" + seq + " is not a change for this chain");
    @SuppressWarnings("unchecked") Map<String, Object> leaf = (Map<String, Object>) l;
    if (!"change".equals(leaf.get("t")) || !chain.equals(leaf.get("chain"))) {
      throw new ChainException(chain + " #" + seq + " is not a change for this chain");
    }
    if (!leaf.keySet().equals(CHANGE_KEYS) || !(leaf.get("op") instanceof String) || !(leaf.get("obj") instanceof String)
      || !(leaf.get("base_version") instanceof Long) || !(leaf.get("body") instanceof Map)) {
      throw new ChainException(chain + " #" + seq + ": a change leaf is {t, salt, chain, op, obj, base_version, body}");
    }
    if (!(r.get("index") instanceof Long) || !(r.get("path") instanceof List) || !(r.get("sig") instanceof String)
      || !(r.get("prev") instanceof String) || !(r.get("env") instanceof Map)) {
      throw new ChainException(chain + " #" + seq + " has the wrong fields or position");
    }
    return r;
  }

  /**
   * Replays the chains from the genesis. {@code records} maps a chain to its record files' bytes, seq 1 first.
   * {@code published} gives a component's own published key; null when the app cannot see it (a later component then
   * counts as unpinned until enrolled through the host terminal's HMAC, §8.2).
   */
  @SuppressWarnings("unchecked")
  public static State verify (byte[] genesisRaw, Map<String, List<byte[]>> records, Published published) throws ChainException {
    Map<String, Object> g = checkGenesis(genesisRaw);
    String gh = Proto.fingerprint(g);
    State st = new State(g, gh);
    st.recoveryPub = (String) g.get("recovery_pub");
    st.auditPub = (String) g.get("audit_pub");
    for (Object o : (List<Object>) g.get("approvers")) {
      Map<String, Object> a = (Map<String, Object>) o;
      st.approvers.put((String) a.get("key"), new Approver((String) a.get("key"), (String) a.get("pub"), (String) a.get("kind"), 0));
    }
    for (Map.Entry<String, Object> e : ((Map<String, Object>) g.get("components")).entrySet()) st.components.put(e.getKey(), (String) e.getValue());
    Map<String, Map<Long, String>> ctrEnv = new HashMap<>();
    for (String chain : Proto.CHAINS) {           // approvers first: every other record's key is checked against it
      st.heads.put(chain, gh);
      Map<String, Long> pos = new HashMap<>();
      pos.put(gh, 0L);
      st.positions.put(chain, pos);
      List<byte[]> raws = records == null ? null : records.get(chain);
      if (raws == null) continue;
      if (raws.size() > MAX_RECORDS) throw new ChainException("too many records");
      long i = 0;
      for (byte[] raw : raws) {
        i++;
        Map<String, Object> r = parseRecord(raw, chain, i);
        if (!r.get("prev").equals(st.heads.get(chain))) throw new ChainException(chain + " #" + i + " does not follow the record before it");
        Map<String, Object> env = (Map<String, Object>) r.get("env");
        try {
          Proto.checkEnv(env);
        } catch (ProtoException e) {
          throw new ChainException(chain + " #" + i + ": " + e.getMessage());
        }
        Map<String, Object> heads = (Map<String, Object>) env.get("heads");
        if (!pos.containsKey((String) heads.get(chain))) throw new ChainException(chain + " #" + i + " was signed against a head this chain never had");
        Long ap = st.positions.get("approvers").get((String) heads.get("approvers"));
        if (ap == null) throw new ChainException(chain + " #" + i + " was signed against an approvers head the chain never had");
        String key = (String) env.get("key");
        Approver signer = st.approvers.get(key);
        if (signer == null || !st.keyValid(key, ap)) throw new ChainException(chain + " #" + i + " is not signed by a valid approver");
        if (signer.revoked() && signer.revokedAt <= acknowledged(st, chain)) throw new ChainException(chain + " #" + i + " is signed by a key revoked before it");
        Map<String, Object> leaf = (Map<String, Object>) r.get("leaf");
        if (!Proto.verifyLeaf(env, leaf, (Long) r.get("index"), (List<Object>) r.get("path"), (String) r.get("sig"), signer.pub)) {
          throw new ChainException(chain + " #" + i + ": the signature does not verify");
        }
        String c = Proto.hex(Proto.commitment(env));
        Map<Long, String> seen = ctrEnv.computeIfAbsent(key, k -> new HashMap<>());
        Long ctr = Dcbor.num(env.get("ctr"), "ctr");
        String was = seen.get(ctr);
        if (was != null && !was.equals(c)) throw new ChainException(chain + " #" + i + " reuses a counter");
        seen.put(ctr, c);
        String vk = chain + "\u0000" + leaf.get("obj");
        long base = (Long) leaf.get("base_version");
        if (base != st.version(chain, (String) leaf.get("obj"))) throw new ChainException(chain + " #" + i + " is stale (base_version)");
        st.versions.put(vk, base + 1);
        Record rec = new Record(chain, i, Proto.recordHash(r), (String) r.get("prev"), env, leaf, (Long) r.get("index"), (List<Object>) r.get("path"), (String) r.get("sig"));
        if (chain.equals("approvers")) applyApprover(st, rec, published);
        st.records.get(chain).add(rec);
        st.heads.put(chain, rec.hash);
        pos.put(rec.hash, i);
      }
    }
    return st;
  }

  /** The newest approvers position any earlier record of this chain was signed against. */
  static long acknowledged (State st, String chain) {
    long best = 0;
    for (Record rec : st.records.get(chain)) {
      Long p = st.positions.get("approvers").get(Proto.headsApprovers(rec.env));
      if (p != null) best = Math.max(best, p);
    }
    return best;
  }

  static void applyApprover (State st, Record rec, Published published) throws ChainException {
    String op = rec.op();
    Map<String, Object> b = rec.body();
    long i = rec.seq;
    Approver signer = st.approvers.get(rec.signer());
    try {
      switch (op) {
        case "approver.add": {
          java.util.Set<String> extra = new java.util.HashSet<>(b.keySet());
          extra.removeAll(Proto.set("key", "pub", "kind", "audit_wrap"));
          Object pub = b.get("pub"), key = b.get("key");
          if (!extra.isEmpty() || !"hardware".equals(b.get("kind")) || !(pub instanceof String) || !(key instanceof String)
            || !Proto.keyId((String) pub).equals(key) || st.approvers.containsKey(key)) {
            throw new ChainException("approvers #" + i + ": a bad approver.add");
          }
          Proto.loadPub((String) pub);
          st.approvers.put((String) key, new Approver((String) key, (String) pub, "hardware", i));
          break;
        }
        case "approver.revoke": {
          Approver target = st.approvers.get(b.get("key"));
          if (target == null || target.revoked()) throw new ChainException("approvers #" + i + ": revokes an unknown key");
          if ("recovery".equals(target.kind)) throw new ChainException("approvers #" + i + ": the recovery approver is replaced only by recovery.rotate");
          target.revokedAt = i;
          break;
        }
        case "component.add": {
          Object name = b.get("name"), pub = b.get("pub");
          if (!(name instanceof String) || !Proto.COMPONENTS.contains(name)) throw new ChainException("approvers #" + i + ": unknown component");
          Proto.loadPub(Dcbor.str(pub, "pub"));
          String seen = published == null ? null : published.pub((String) name);
          if (seen != null && !seen.equals(pub)) throw new ChainException("approvers #" + i + ": " + name + "'s key is not the one it published");
          if (seen == null && !pub.equals(st.components.get(name))) st.unpinnedComponents.add((String) name);
          st.components.put((String) name, (String) pub);
          break;
        }
        case "recovery.rotate": {
          if (!"recovery".equals(signer.kind)) throw new ChainException("approvers #" + i + ": a rotation is signed with the old recovery key");
          Map<String, Object> nw = b.get("new") instanceof Map ? Dcbor.map(b.get("new"), "new") : Collections.emptyMap();
          Object nk = nw.get("key"), np = nw.get("pub");
          if (!(np instanceof String) || !Proto.keyId((String) np).equals(nk) || st.approvers.containsKey(nk)) {
            throw new ChainException("approvers #" + i + ": a bad new recovery key");
          }
          for (String k : new String[] {"recovery_pub", "audit_pub"}) {
            if (!(b.get(k) instanceof String) || Proto.unb64u((String) b.get(k)).length != Seal.PUB_LEN) {
              throw new ChainException("approvers #" + i + ": " + k + " is not an X-Wing key");
            }
          }
          st.pendingRotations.add(new Rotation(i, rec.ts() + RECOVERY_DELAY_MS, (String) b.get("recovery_pub"), (String) b.get("audit_pub"),
            signer.key, (String) nk, (String) np));
          break;
        }
        case "recovery.cancel": {
          Rotation target = null;
          for (Rotation r : st.pendingRotations) if (Long.valueOf(r.seq).equals(b.get("seq"))) target = r;
          if (target == null || !"hardware".equals(signer.kind)) throw new ChainException("approvers #" + i + ": a bad cancel");
          target.cancelled = true;
          break;
        }
        default:
          throw new ChainException("approvers #" + i + ": " + op + " does not belong in this chain");
      }
    } catch (ProtoException e) {
      throw new ChainException("approvers #" + i + ": " + e.getMessage());
    }
  }

  /** Rotations whose day has passed: the old recovery key is revoked and the new one takes its place. */
  public static void settleRotations (State st, long nowMs) {
    for (Rotation r : st.pendingRotations) {
      if (r.cancelled || r.effectiveMs > nowMs || r.settled) continue;
      Approver old = st.approvers.get(r.old);
      if (old != null && !old.revoked()) old.revokedAt = r.seq;
      st.approvers.put(r.newKey, new Approver(r.newKey, r.newPub, "recovery", r.seq));
      st.recoveryPub = r.recoveryPub;
      st.auditPub = r.auditPub;
      r.settled = true;
    }
  }

  // ------------------------------------------------------------------------------------------ the app's head check

  /**
   * The app's alarm (§8.2 "Signed marks"): a chain the app saw at (seq, head) must still have that head at that seq.
   * Returns the chains that went behind or were rewritten, empty when all is well.
   */
  public static List<String> behind (State st, Map<String, long[]> seenSeqs, Map<String, String> seenHeads) {
    List<String> out = new ArrayList<>();
    for (String chain : Proto.CHAINS) {
      long[] s = seenSeqs.get(chain);
      String h = seenHeads.get(chain);
      if (s == null || h == null) continue;
      long seq = s[0];
      if (st.seq(chain) < seq) {
        out.add(chain);
        continue;
      }
      String here = seq == 0 ? st.fingerprint : st.records.get(chain).get((int) seq - 1).hash;
      if (!here.equals(h)) out.add(chain);
    }
    return out;
  }
}
