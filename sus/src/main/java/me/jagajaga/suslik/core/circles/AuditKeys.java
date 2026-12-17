/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The devices' key-agreement keys and the wrapped audit keys (frontdesk/PROTOCOL.md §14). Everything the front desk keeps
 * for him is sealed to the audit key in force, and every device removed, every new recovery code and every cancel of one
 * sets a new one, so what left reads nothing new. The signer draws its seed and wraps it, in the same request, for
 * exactly the devices and the recovery key that go on; the chain names the wraps by their hash only. A device reads its
 * own wraps back and keeps the seeds the signed chain vouches for. vectors/devices.json pins all of it.
 */
public final class AuditKeys {
  private AuditKeys () { }

  /** What a wrap is sealed for: to a device's key-agreement key, or to a recovery key. */
  public static final String DEVICE = "device", AUDIT = "audit";
  /** How many seeds that no record names are kept: drawn for a change whose answer never came. */
  static final int DRAFTS = 8;

  // ------------------------------------------------------------------------------------------ keys and seeds

  /** How the approvers chain names a device's key-agreement key: hex(sha256(its 1216 bytes)). */
  public static String agreeSha (String agreePub) {
    if (!Seal.pubOk(agreePub)) throw new ProtoException("a key-agreement key is an X-Wing public key");
    return Proto.hx(Proto.unb64u(agreePub));
  }

  /** Audit seeds, oldest first, sealed to a device's key ({@link #DEVICE}) or to a recovery key ({@link #AUDIT}). */
  static String sealSeeds (String pub, String purpose, List<byte[]> seeds) {
    if (seeds.isEmpty()) throw new ProtoException("no audit key to give");
    List<Object> hex = new ArrayList<>();
    for (byte[] s : seeds) hex.add(Proto.hex(s));
    return Seal.seal(pub, purpose, Dcbor.encode(Circles.m("audit_seeds", hex)));
  }

  static List<byte[]> openSeeds (byte[] seed, String purpose, String sealed) {
    Map<String, Object> m = Dcbor.map(Dcbor.decode(Seal.open(seed, purpose, sealed)), "a wrap");
    if (!m.keySet().equals(Collections.singleton("audit_seeds"))) throw new ProtoException("a wrap is {audit_seeds}");
    List<byte[]> out = new ArrayList<>();
    for (Object o : Dcbor.list(m.get("audit_seeds"), "audit_seeds")) out.add(Proto.unhex32(Dcbor.str(o, "a seed")));
    if (out.isEmpty()) throw new ProtoException("no audit seed");
    return out;
  }

  /** Each seed's public key, by the seed's hash: deriving one takes a phone some milliseconds. */
  private static final Map<String, String> PUBS = new ConcurrentHashMap<>();

  static String pubOf (byte[] seed) {
    return PUBS.computeIfAbsent(Proto.hx(seed), k -> Seal.pub(seed));
  }

  /** Those of [seeds] whose public key the signed chain set as an audit key, each once, oldest first. */
  public static List<byte[]> known (Chains.State st, List<byte[]> seeds) {
    List<byte[]> out = new ArrayList<>();
    if (st == null) return out;
    Map<String, byte[]> by = new HashMap<>();
    for (byte[] s : seeds) by.put(pubOf(s), s);
    for (Chains.AuditGen g : st.auditGens) if (by.containsKey(g.pub)) out.add(by.get(g.pub));
    return out;
  }

  /** What a device keeps of [seeds]: the {@link #known} ones, then the newest that no record names (yet). */
  public static List<byte[]> kept (Chains.State st, List<byte[]> seeds) {
    List<byte[]> out = known(st, seeds), drafts = new ArrayList<>();
    Set<String> have = new java.util.HashSet<>();
    for (byte[] s : out) have.add(Proto.hx(s));
    for (byte[] s : seeds) if (have.add(Proto.hx(s))) drafts.add(s);
    out.addAll(drafts.subList(Math.max(0, drafts.size() - DRAFTS), drafts.size()));
    return out;
  }

  /** Whether no one of [seeds] opens what is sealed at [nowMs]: the device then reads nothing new (audit_key.missing). */
  public static boolean missing (Chains.State st, List<byte[]> seeds, long nowMs) {
    String pub = st.effectiveAuditPub(nowMs);
    for (byte[] s : seeds) if (pubOf(s).equals(pub)) return false;
    return true;
  }

  // ------------------------------------------------------------------------------------------ the server's answer

  /**
   * The devices' key-agreement keys, device → key, out of an answer's `agree_pubs` and the copies [kept] from before:
   * only one whose hash is the one the signed chain names for that device. A device with none is in no wrap.
   */
  public static Map<String, String> agreePubs (Chains.State st, JSONObject answer, Collection<String> kept) {
    Map<String, String> bySha = new HashMap<>(), out = new LinkedHashMap<>();
    for (String pub : kept) if (Seal.pubOk(pub)) bySha.put(agreeSha(pub), pub);
    JSONObject served = answer == null ? null : answer.optJSONObject("agree_pubs");
    if (served != null) for (java.util.Iterator<String> i = served.keys(); i.hasNext(); ) {
      Object pub = served.opt(i.next());
      if (Seal.pubOk(pub)) bySha.put(agreeSha((String) pub), (String) pub);
    }
    for (Chains.Approver a : st.approvers.values()) if (bySha.containsKey(a.agreeSha256)) out.put(a.key, bySha.get(a.agreeSha256));
    return out;
  }

  /** What a device read of its wraps. */
  public static final class Learned {
    /** Every seed it holds now that the chain vouches for, oldest first. */
    public final List<byte[]> seeds;
    /** Every wrap that is this device's checked out and opened. */
    public final boolean whole;

    Learned (List<byte[]> seeds, boolean whole) {
      this.seeds = seeds;
      this.whole = whole;
    }
  }

  /**
   * Reads [key]'s own wraps in a GET /api/v1/approvers/audit-keys answer with its [agreeSeed], beside the seeds it
   * [held]. A wrap counts only in the file the signed record names by hash, and a new audit key only when it is the
   * record's `audit_pub`; what does not check out is left, and the device keeps the seeds it has.
   */
  public static Learned learn (Chains.State st, JSONObject answer, String key, byte[] agreeSeed, List<byte[]> held) {
    List<byte[]> all = new ArrayList<>(held);
    boolean whole = true;
    JSONArray gens = answer == null ? null : answer.optJSONArray("generations");
    List<Chains.Record> recs = st.records.get("approvers");
    for (int i = 0; gens != null && i < gens.length(); i++) {
      JSONObject g = gens.optJSONObject(i);
      if (g == null || g.isNull("wraps")) continue;   // the server lost that file
      try {
        long seq = g.optLong("seq");
        if (seq < 1 || seq > recs.size()) throw new ProtoException("a wrap of no record");
        Map<String, Object> body = recs.get((int) seq - 1).body(), wraps = Dcbor.map(Dcbor.fromJsonValue(g.opt("wraps")), "wraps");
        if (!Proto.dhash(wraps).equals(body.get("wraps_sha256"))) throw new ProtoException("not the wraps the record names");
        Object mine = Dcbor.map(wraps.get("devices"), "devices").get(key);
        if (mine == null) continue;
        List<byte[]> seeds = openSeeds(agreeSeed, DEVICE, Dcbor.str(mine, "a wrap"));
        Object pub = body.get("audit_pub");
        if (pub != null && (seeds.size() != 1 || !pubOf(seeds.get(0)).equals(pub))) throw new ProtoException("not the record's audit key");
        all.addAll(seeds);
      } catch (RuntimeException e) {
        whole = false;
      }
    }
    return new Learned(known(st, all), whole);
  }

  /**
   * Every audit seed the recovery code gives: the blob's, and those wrapped to its recovery key since (`audit_wraps` of
   * the recovery answer), as far as the signed chain vouches for them.
   */
  public static List<byte[]> recovered (Chains.State st, Recovery.Contents blob, JSONArray wraps) {
    List<byte[]> all = new ArrayList<>(blob.auditSeeds);
    for (int i = 0; wraps != null && i < wraps.length(); i++) {
      try {
        all.addAll(openSeeds(blob.recoverySeed, AUDIT, wraps.optString(i)));
      } catch (RuntimeException e) {
        // not for this code: the others still count
      }
    }
    return known(st, all);
  }

  // ------------------------------------------------------------------------------------------ the changes that carry wraps

  /** An approvers change and what is posted beside its envelope. */
  public static final class Change {
    public final Map<String, Object> leaf;
    /** {wraps} and, for a new device, {agree_pub}: never on the direct path, which takes the envelope alone. */
    public final Map<String, Object> beside;

    Change (Map<String, Object> leaf, Map<String, Object> beside) {
      this.leaf = leaf;
      this.beside = beside;
    }
  }

  /**
   * approver.add: a new device with every audit key the signer holds. Throws when it holds none; one that lacks the key in
   * force ({@link #missing}) adds no device from its own screen, as the new one could read nothing new either.
   */
  public static Change add (CircleLog log, String pub, String agreePub, List<byte[]> seeds) {
    String key = Proto.keyId(pub);
    Map<String, Object> body = Circles.m("key", key, "pub", pub, "kind", "hardware", "agree_sha256", agreeSha(agreePub));
    Change c = change(log, "approver.add", "approver:" + key, body, "", Collections.singletonMap(key, agreePub), known(log.state(), seeds), null, 0);
    c.beside.put("agree_pub", agreePub);
    return c;
  }

  /** approver.revoke: [key] is out, and [fresh], the new audit key's seed, goes to every device that stays and to the recovery key. */
  public static Change revoke (CircleLog log, String key, Map<String, String> agree, List<byte[]> seeds, byte[] fresh, long nowMs) {
    return change(log, "approver.revoke", "approver:" + key, Circles.m("key", key, "audit_pub", pubOf(fresh)), "", agree, known(log.state(), seeds), fresh, nowMs);
  }

  /**
   * recovery.cancel of the rotation or the recovery's revocation that approvers record [seq] began. A rotation's sets a
   * new audit key ([fresh]); a revocation's gives its target back every one, and draws none.
   */
  public static Change cancel (CircleLog log, long seq, Map<String, String> agree, List<byte[]> seeds, byte[] fresh, long nowMs) {
    boolean rotation = false;
    for (Chains.Rotation r : log.state().pendingRotations) rotation |= r.seq == seq;
    Map<String, Object> body = Circles.m("seq", seq);
    if (rotation) body.put("audit_pub", pubOf(fresh));
    return change(log, "recovery.cancel", "recovery", body, "", agree, known(log.state(), seeds), rotation ? fresh : null, nowMs);
  }

  /**
   * The change [op] with [body], its wraps made for exactly whom the rules say in the log's state ({@link
   * Chains.State#wrapDevices}, {@link Chains.State#wrapRecovery}): a device already in gets only the [fresh] seed, every
   * other wrap all of [seeds] and then the fresh one. A device whose key is not at hand ([agree]) gets none, so a lost
   * file never keeps a stolen device in; a new device's own is never left out.
   */
  static Change change (CircleLog log, String op, String obj, Map<String, Object> body, String signer, Map<String, String> agree,
                        List<byte[]> seeds, byte[] fresh, long nowMs) {
    Chains.State st = log.state();
    List<byte[]> all = new ArrayList<>(seeds);
    if (fresh != null) all.add(fresh);
    List<byte[]> device = fresh != null ? Collections.singletonList(fresh) : all;
    Map<String, Object> devices = new LinkedHashMap<>(), recovery = new LinkedHashMap<>();
    for (String k : st.wrapDevices(op, body, signer, nowMs)) {
      String pub = agree.get(k);
      if (pub == null && !"approver.add".equals(op)) continue;
      devices.put(k, sealSeeds(pub, DEVICE, device));
    }
    for (String pub : st.wrapRecovery(op, body, nowMs)) recovery.put(Proto.hx(Proto.unb64u(pub)), sealSeeds(pub, AUDIT, all));
    Map<String, Object> wraps = Circles.m("v", (long) Proto.VERSION, "devices", devices, "recovery", recovery);
    Map<String, Object> b = new LinkedHashMap<>(body);
    b.put("wraps_sha256", Proto.dhash(wraps));
    Map<String, Object> beside = new LinkedHashMap<>();
    beside.put("wraps", wraps);
    return new Change(Circles.change(log, "approvers", op, obj, b), beside);
  }

  /**
   * Checks what is [beside] an approvers change against it, as desk-core does before it appends one: the files it names
   * and no other, each by its hash, with a wrap for exactly the recovery key and no device that must not have one.
   * Returns the devices left out ("won't read new items until you add it again"); throws on anything else.
   */
  static List<String> check (Chains.State st, String op, Map<String, Object> body, String signer, Map<String, Object> beside, long nowMs) {
    Set<String> want = new java.util.HashSet<>();
    if (body.containsKey("wraps_sha256")) want.add("wraps");
    if (body.containsKey("agree_sha256")) want.add("agree_pub");
    if (beside == null || !beside.keySet().equals(want)) throw new ProtoException("beside this change: exactly " + want);
    if (want.contains("agree_pub") && !agreeSha(Dcbor.str(beside.get("agree_pub"), "agree_pub")).equals(body.get("agree_sha256"))) {
      throw new ProtoException("agree_pub is not the key the record names");
    }
    if (!want.contains("wraps")) return Collections.emptyList();
    Map<String, Object> wraps = Dcbor.map(beside.get("wraps"), "wraps");
    if (!wraps.keySet().equals(Proto.set("v", "devices", "recovery")) || !Long.valueOf(Proto.VERSION).equals(wraps.get("v"))) throw new ProtoException("wraps is {v, devices, recovery}");
    if (!Proto.dhash(wraps).equals(body.get("wraps_sha256"))) throw new ProtoException("not the wraps the record names");
    Set<String> must = st.wrapDevices(op, body, signer, nowMs), codes = new java.util.HashSet<>();
    Set<String> devices = Dcbor.map(wraps.get("devices"), "devices").keySet();
    for (String pub : st.wrapRecovery(op, body, nowMs)) codes.add(Proto.hx(Proto.unb64u(pub)));
    if (!must.containsAll(devices) || !Dcbor.map(wraps.get("recovery"), "recovery").keySet().equals(codes)) {
      throw new ProtoException("a wrap for someone who must not have one, or none for the recovery key");
    }
    List<String> out = new ArrayList<>(must);
    out.removeAll(devices);
    if ("approver.add".equals(op) && !out.isEmpty()) throw new ProtoException("the new device is given no audit key");
    return out;
  }
}
