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
  /** Provisional devices; a recovery-key revocation of a seasoned device waits this long. */
  public static final long APPROVER_WAIT_MS = 72L * 3600 * 1000;
  /** An approvers record may be signed this much before the newest one (env.ts never goes back further). */
  public static final long APPROVER_BACK_MS = 5 * 1000;
  /** What a suspended device may still sign. */
  static final java.util.Set<String> SUSPENDED_MAY = Proto.set("stop.all", "asker.revoke", "asker.suspend");
  static final java.util.Set<String> RECORD_KEYS = Proto.set("v", "chain", "seq", "prev", "env", "leaf", "index", "path", "sig");
  static final java.util.Set<String> CHANGE_KEYS = Proto.set("t", "salt", "chain", "op", "obj", "base_version", "body");

  public static class ChainException extends Exception {
    public ChainException (String message) {
      super(message);
    }
  }

  /** approverRule refuses an approvers-chain change; {@code code} is the reason a route answers with. */
  public static final class ApproverRefused extends ChainException {
    public final String code;

    ApproverRefused (String code, String message) {
      super(message);
      this.code = code;
    }
  }

  /**
   * A change a suspended device may still sign: stop.all, asker.revoke, or asker.suspend that suspends ({@code on} is
   * exactly true; {@code on: false} lifts a suspension, a widening). Never an approvers change.
   */
  public static boolean narrows (String chain, Object op, Object body) {
    if ("approvers".equals(chain) || !(op instanceof String) || !SUSPENDED_MAY.contains(op)) return false;
    return !"asker.suspend".equals(op) || body instanceof Map && Boolean.TRUE.equals(((Map<?, ?>) body).get("on"));
  }

  public static final class Approver {
    public final String key, pub, kind;
    /** The approvers seq that added it; 0 = the genesis. */
    public final long added;
    /** The approvers seq of its revocation, or -1. */
    public long revokedAt = -1;
    /** When it was enrolled: the time its approver.add took effect (the genesis's ts). */
    public final long addedMs;
    /** Added through recovery: until then it revokes no older approver and cancels nothing (0: not provisional). */
    public long provisionalUntil;
    /** When it last revoked another approver, or null. */
    public Long lastRevokeMs;

    Approver (String key, String pub, String kind, long added, long addedMs) {
      this.key = key;
      this.pub = pub;
      this.kind = kind;
      this.added = added;
      this.addedMs = addedMs;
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
    /** The approvers seq of the recovery.cancel that cancelled it, or null. */
    public Long cancelled;
    public boolean settled;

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

  /** A recovery-key revocation of a seasoned device, waiting {@link #APPROVER_WAIT_MS}; its target is suspended. */
  public static final class Revocation {
    public final long seq, effectiveMs;
    public final String target, by;
    /** The approvers seq of the recovery.cancel that cancelled it, or null. */
    public Long cancelled;
    public boolean settled;

    Revocation (long seq, String target, String by, long effectiveMs) {
      this.seq = seq;
      this.target = target;
      this.by = by;
      this.effectiveMs = effectiveMs;
    }
  }

  /** What an approvers change does (approverRule): at once or waiting, provisional until, what it cancels. */
  static final class Rule {
    boolean atOnce = true;
    long effectiveMs;
    long provisionalUntil;
    String cancels;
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
    public final List<Revocation> pendingRevocations = new ArrayList<>();
    /** The newest env.ts on the approvers chain (null before its first record): when each of its records takes effect. */
    public Long approversTs;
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

    /**
     * When an approvers change signed at [ts] takes effect: the newest time the chain has seen, its own included. A
     * record dated up to {@link #APPROVER_BACK_MS} earlier never un-settles or re-orders anything.
     */
    public long approversAt (long ts) {
      return approversTs == null ? ts : Math.max(ts, approversTs);
    }

    /** Valid at an approvers position (-1 = now), and not suspended there. */
    public boolean keyValid (String key, long atApproversSeq) {
      return keyValid(key, atApproversSeq, false);
    }

    /**
     * Valid at an approvers position: added at or before it, not revoked at or before it, and not suspended there (a
     * pending recovery-key revocation), unless what it signs only narrows ({@link #narrows}). -1 = now.
     */
    public boolean keyValid (String key, long atApproversSeq, boolean narrowing) {
      Approver a = approvers.get(key);
      if (a == null) return false;
      long pos = atApproversSeq < 0 ? seq("approvers") : atApproversSeq;
      return a.added <= pos && (a.revokedAt < 0 || a.revokedAt > pos) && (narrowing || !suspended(key, pos));
    }

    /** A recovery-key revocation of this key is pending at that approvers position (-1 = now), not cancelled there. */
    public boolean suspended (String key, long atApproversSeq) {
      long pos = atApproversSeq < 0 ? seq("approvers") : atApproversSeq;
      for (Revocation r : pendingRevocations) {
        if (r.target.equals(key) && r.seq <= pos && (r.cancelled == null || r.cancelled > pos)) return true;
      }
      return false;
    }

    /**
     * A recovery-key revocation of this key, or a rotation away from it, not cancelled and due by [atMs]: from its due
     * time the key signs nothing on any chain, whatever approvers record comes after.
     */
    public boolean removedBy (String key, long atMs) {
      for (Rotation r : pendingRotations) if (r.old.equals(key) && r.cancelled == null && r.effectiveMs <= atMs) return true;
      for (Revocation r : pendingRevocations) if (r.target.equals(key) && r.cancelled == null && r.effectiveMs <= atMs) return true;
      return false;
    }

    public boolean provisional (String key, long atMs) {
      Approver a = approvers.get(key);
      return a != null && a.provisionalUntil > atMs;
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
      for (Rotation r : pendingRotations) if (r.cancelled == null && r.effectiveMs <= nowMs) pub = r.recoveryPub;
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
      st.approvers.put((String) a.get("key"), new Approver((String) a.get("key"), (String) a.get("pub"), (String) a.get("kind"), 0, (Long) g.get("ts")));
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
        long ts = Dcbor.num(env.get("ts"), "ts"), at = ts;
        if (chain.equals("approvers")) {
          if (st.approversTs != null && ts < st.approversTs - APPROVER_BACK_MS) {
            throw new ChainException("approvers #" + i + " is signed more than 5 seconds before the newest approvers record (env.ts goes back)");
          }
          st.approversTs = at = st.approversAt(ts);
          settleBy(st, at, i);                    // what had taken effect by the time this record was signed
        }
        String key = (String) env.get("key");
        Approver signer = st.approvers.get(key);
        Map<String, Object> leaf = (Map<String, Object>) r.get("leaf");
        // valid where the signer stood, and not revoked anywhere this chain has already acknowledged; a suspended
        // signer only narrows
        boolean narrowing = narrows(chain, leaf.get("op"), leaf.get("body"));
        if (signer == null || !st.keyValid(key, ap, narrowing)) throw new ChainException(chain + " #" + i + " is not signed by a valid approver");
        long acked = acknowledged(st, chain);
        if (signer.revoked() && signer.revokedAt <= acked) throw new ChainException(chain + " #" + i + " is signed by a key revoked before it");
        if (!narrowing && st.suspended(key, acked)) throw new ChainException(chain + " #" + i + " is signed by a key suspended before it");
        // a waited revocation or a rotation is in effect at its due time, on every chain
        if (st.removedBy(key, at)) throw new ChainException(chain + " #" + i + " is signed after its key was removed");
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
        // signed in a batch of decisions (asks.decide): it stays on the chain, and no reader applies it
        if (chain.equals("approvers") && !Circles.DECIDE.equals(env.get("op"))) applyApprover(st, rec, published);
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

  /** A hardware approver enrolled more than {@link #APPROVER_WAIT_MS} before [atMs]. */
  static boolean seasoned (Approver a, long atMs) {
    return "hardware".equals(a.kind) && atMs - a.addedMs > APPROVER_WAIT_MS;
  }

  /** Revoked, or gone by [atMs] through a rotation or a recovery-key revocation that had taken effect. */
  static boolean removed (State st, String key, long atMs) {
    Approver a = st.approvers.get(key);
    return a == null || a.revoked() || st.removedBy(key, atMs);
  }

  /**
   * The approvers chain's rules for one change signed by [key] at [ts] (docs/CIRCLES.md §8.2; frontdesk/chains.py
   * approver_rule, as a reader applies it: no clock, every time rule judged at the change's time, read as
   * {@link State#approversAt}). vectors/approvers-fold.json pins every rule. Throws {@link ApproverRefused} with the
   * code desk-core answers with.
   */
  static Rule approverRule (State st, String key, String op, Map<String, Object> body, long ts) throws ApproverRefused {
    if (body == null) throw new ApproverRefused("bad_body", "a change body is a map");
    if (st.approversTs != null && ts < st.approversTs - APPROVER_BACK_MS) {
      throw new ApproverRefused("ts_order", "signed before the last approvers change");
    }
    long at = st.approversAt(ts);
    return judge(st, key, op, body, at, at);
  }

  /** approverRule's rules judged at [t]; the times the change records (a wait's due time, a provisional end) count from [signed]. */
  static Rule judge (State st, String key, String op, Map<String, Object> body, long t, long signed) throws ApproverRefused {
    Approver s = st.approvers.get(key);
    if (s == null || removed(st, key, t)) throw new ApproverRefused("not_approver", "the signer is not an approver");
    if (st.suspended(key, -1)) throw new ApproverRefused("suspended", "a device whose revocation is pending signs no approvers change");
    Rule out = new Rule();
    switch (op) {
      case "approver.add":
        if ("recovery".equals(s.kind)) out.provisionalUntil = signed + APPROVER_WAIT_MS;
        else if (s.provisionalUntil > t) out.provisionalUntil = s.provisionalUntil;   // a provisional device's device stays provisional
        return out;
      case "approver.revoke": {
        Object k = body.get("key");
        Approver x = k instanceof String ? st.approvers.get(k) : null;
        if (x == null || removed(st, x.key, t)) throw new ApproverRefused("unknown_key", "revokes an unknown key");
        if ("recovery".equals(x.kind)) throw new ApproverRefused("recovery_approver", "the recovery approver is replaced only by recovery.rotate");
        // a device added through recovery revokes no older approver for 72 hours, whatever is pending
        if (s.provisionalUntil > t && x.added < s.added) throw new ApproverRefused("provisional", "a device added through recovery revokes no older approver for 72 hours");
        for (Revocation r : st.pendingRevocations) {
          if (r.target.equals(x.key) && r.cancelled == null) {
            if ("recovery".equals(s.kind)) throw new ApproverRefused("pending", "its revocation is already pending");
            return out;                                     // a device revokes it at once
          }
        }
        if ("recovery".equals(s.kind) && seasoned(x, t) && !(x.lastRevokeMs != null && t - x.lastRevokeMs < APPROVER_WAIT_MS)) {
          out.atOnce = false;
          out.effectiveMs = signed + APPROVER_WAIT_MS;
        }
        return out;
      }
      case "recovery.rotate":
        if (!"recovery".equals(s.kind)) throw new ApproverRefused("not_recovery", "a rotation is signed with the old recovery key");
        for (Rotation r : st.pendingRotations) {
          if (r.cancelled == null && r.effectiveMs > t) throw new ApproverRefused("rotation_pending", "another rotation is pending: the first in the chain wins");
        }
        return out;
      case "recovery.cancel": {
        if (s.provisionalUntil > t) throw new ApproverRefused("provisional", "a device added through recovery cancels nothing for 72 hours");
        Object seq = body.get("seq");
        if (!(seq instanceof Long)) throw new ApproverRefused("bad_cancel", "a cancel names a pending change by its seq, an integer");
        Rotation rot = null;
        Revocation rev = null;
        for (Rotation r : st.pendingRotations) if (r.seq == (Long) seq) { rot = r; break; }
        for (Revocation r : st.pendingRevocations) if (r.seq == (Long) seq) { rev = r; break; }
        Long cancelled = rot != null ? rot.cancelled : rev != null ? rev.cancelled : null;
        long due = rot != null ? rot.effectiveMs : rev != null ? rev.effectiveMs : 0;
        if (rot == null && rev == null || cancelled != null || due <= t) throw new ApproverRefused("bad_cancel", "nothing pending to cancel");
        if (rot != null) {                                  // a device, never the recovery key
          if (!"hardware".equals(s.kind)) throw new ApproverRefused("bad_cancel", "a rotation is cancelled by a device, never by the recovery key");
          out.cancels = "rotation";
          return out;
        }
        if (!seasoned(s, t)) throw new ApproverRefused("not_seasoned", "a revocation is cancelled by a device enrolled more than 72 hours ago");
        out.cancels = "revocation";
        return out;
      }
      default:
        return out;
    }
  }

  static void applyApprover (State st, Record rec, Published published) throws ChainException {
    String op = rec.op();
    Map<String, Object> b = rec.body();
    long i = rec.seq;
    Approver signer = st.approvers.get(rec.signer());
    Rule rule = null;
    if (op.equals("approver.add") || op.equals("approver.revoke") || op.equals("recovery.rotate") || op.equals("recovery.cancel")) {
      try {
        rule = approverRule(st, signer.key, op, b, rec.ts());
      } catch (ApproverRefused e) {
        throw new ChainException("approvers #" + i + ": " + e.getMessage());
      }
    }
    long at = st.approversAt(rec.ts());                    // when it takes effect (verify has counted this record)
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
          Approver a = new Approver((String) key, (String) pub, "hardware", i, at);
          a.provisionalUntil = rule.provisionalUntil;
          st.approvers.put((String) key, a);
          break;
        }
        case "approver.revoke": {
          Approver target = st.approvers.get(b.get("key"));
          signer.lastRevokeMs = at;
          if (rule.atOnce) {
            target.revokedAt = i;                           // a device may retire itself
            for (Revocation r : st.pendingRevocations) if (r.target.equals(target.key) && r.cancelled == null) r.settled = true;
          } else {
            st.pendingRevocations.add(new Revocation(i, target.key, signer.key, rule.effectiveMs));
          }
          break;
        }
        case "component.add": {
          Object name = b.get("name"), pub = b.get("pub");
          if (!(name instanceof String) || !Proto.COMPONENTS.contains(name) || !(pub instanceof String)) throw new ChainException("approvers #" + i + ": unknown component");
          Proto.loadPub((String) pub);
          String seen = published == null ? null : published.pub((String) name);
          if (seen != null && !seen.equals(pub)) throw new ChainException("approvers #" + i + ": " + name + "'s key is not the one it published");
          if (seen == null && !pub.equals(st.components.get(name))) st.unpinnedComponents.add((String) name);
          st.components.put((String) name, (String) pub);
          break;
        }
        case "recovery.rotate": {
          Map<String, Object> nw = b.get("new") instanceof Map ? Dcbor.map(b.get("new"), "new") : Collections.emptyMap();
          Object nk = nw.get("key"), np = nw.get("pub");
          if (!(nk instanceof String) || !(np instanceof String) || !Proto.keyId((String) np).equals(nk) || st.approvers.containsKey(nk)) {
            throw new ChainException("approvers #" + i + ": a bad new recovery key");
          }
          for (String k : new String[] {"recovery_pub", "audit_pub"}) {
            if (!(b.get(k) instanceof String) || Proto.unb64u((String) b.get(k)).length != Seal.PUB_LEN) {
              throw new ChainException("approvers #" + i + ": " + k + " is not an X-Wing key");
            }
          }
          st.pendingRotations.add(new Rotation(i, at + RECOVERY_DELAY_MS, (String) b.get("recovery_pub"), (String) b.get("audit_pub"),
            signer.key, (String) nk, (String) np));
          break;
        }
        case "recovery.cancel": {
          long seq = (Long) b.get("seq");
          if ("rotation".equals(rule.cancels)) {
            for (Rotation r : st.pendingRotations) if (r.seq == seq) { r.cancelled = i; break; }
          } else {
            for (Revocation r : st.pendingRevocations) if (r.seq == seq) { r.cancelled = i; break; }
          }
          break;
        }
        default:
          throw new ChainException("approvers #" + i + ": " + op + " does not belong in this chain");
      }
    } catch (ProtoException e) {
      throw new ChainException("approvers #" + i + ": " + e.getMessage());
    }
  }

  /**
   * Rotations whose day, and recovery-key revocations whose 72 hours, had passed by [nowMs]: the old recovery key and
   * each target are revoked at approvers position [atSeq] (null: at the record that began it), and the new recovery
   * key takes its place.
   */
  static void settleBy (State st, long nowMs, Long atSeq) {
    for (Rotation r : st.pendingRotations) {
      if (r.cancelled != null || r.effectiveMs > nowMs || r.settled) continue;
      Approver old = st.approvers.get(r.old);
      if (old != null && !old.revoked()) old.revokedAt = atSeq == null ? r.seq : atSeq;
      st.approvers.put(r.newKey, new Approver(r.newKey, r.newPub, "recovery", r.seq, r.effectiveMs));
      st.recoveryPub = r.recoveryPub;
      st.auditPub = r.auditPub;
      r.settled = true;
    }
    for (Revocation r : st.pendingRevocations) {
      if (r.cancelled != null || r.effectiveMs > nowMs || r.settled) continue;
      Approver t = st.approvers.get(r.target);
      if (t != null && !t.revoked()) t.revokedAt = atSeq == null ? r.seq : atSeq;
      r.settled = true;
    }
  }

  /**
   * After verify: rotations and recovery-key revocations whose wait has passed by [nowMs] take effect, from the
   * record that began them. (On replay, verify settles what had passed by each approvers record's own time.)
   */
  public static void settleRotations (State st, long nowMs) {
    settleBy(st, nowMs, null);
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
