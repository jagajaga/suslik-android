/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The owner's app's own replay of the four chains (GET /api/v1/logs; docs/CIRCLES.md §8.2, §15.2): the records and
 * content rows it has seen, kept between runs, verified from the genesis it pinned at enrolment, and what they say.
 * Names on every circles screen come from here (person.name, circle.name, approver.name and their content rows), never
 * from an answer; so do circle membership, policies, widenings, askers and their devices, the phase-3 switches, and the
 * base_version a new change must carry. A log that does not verify, or a head behind what the app saw, is an alarm,
 * never silently accepted.
 */
public final class CircleLog {
  /** The fingerprint pinned at enrolment (hex sha256 of anchor/genesis.cbor). */
  public final String pinned;
  byte[] genesis;
  final Map<String, List<byte[]>> records = new LinkedHashMap<>();
  /** Content rows by hash: {salt, text} (rows deleted on the server stay here only while kept). */
  final Map<String, String> content = new HashMap<>();
  /** The heads and seqs the app saw last time (for the alarm). */
  final Map<String, String> seenHeads = new HashMap<>();
  final Map<String, long[]> seenSeqs = new HashMap<>();
  private Chains.State state;

  public CircleLog (String pinnedFingerprint) {
    this.pinned = pinnedFingerprint;
    for (String c : Proto.CHAINS) records.put(c, new ArrayList<>());
  }

  public Chains.State state () {
    return state;
  }

  public boolean verified () {
    return state != null;
  }

  // ------------------------------------------------------------------------------------------ merging an answer

  /** What a merge found. */
  public static final class Merge {
    /** Chains that went behind or were rewritten below what the app saw (heads.behind), empty when none. */
    public final List<String> behind;

    Merge (List<String> behind) {
      this.behind = behind;
    }
  }

  /** chain:seq → when a record came that this phone did not have while it was running; not kept. */
  private final Map<String, Long> arrived = new HashMap<>();

  /** When [chain]'s record [seq] came here, or, for one kept from before, when it was signed (never later than it came). */
  long arrivedAt (String chain, long seq) {
    Long at = arrived.get(chain + ":" + seq);
    if (at != null) return at;
    Object ts = state.records.get(chain).get((int) seq - 1).env.get("ts");
    return ts instanceof Long ? (Long) ts : 0;
  }

  /** The head [chain] had at [seq] (0: the genesis). */
  String headAt (String chain, long seq) {
    return seq == 0 ? state.fingerprint : state.records.get(chain).get((int) seq - 1).hash;
  }

  /** The `since` query for the next GET /api/v1/logs: approvers:3,askers:0,… */
  public String since () {
    StringBuilder sb = new StringBuilder();
    for (String c : Proto.CHAINS) {
      if (sb.length() > 0) sb.append(',');
      sb.append(c).append(':').append(records.get(c).size());
    }
    return sb.toString();
  }

  /**
   * Adds a GET /api/v1/logs answer and replays everything from the genesis. Throws when the genesis is not the pinned
   * one or a chain does not verify; the log is then left as it was.
   */
  public Merge merge (JSONObject answer) throws Chains.ChainException {
    byte[] g;
    try {
      g = Proto.unb64u(answer.optString("genesis"));
    } catch (ProtoException e) {
      throw new Chains.ChainException("the genesis is not base64url");
    }
    if (!Proto.fingerprint(g).equals(pinned)) throw new Chains.ChainException("the server's genesis is not the one this device pinned");
    Map<String, List<byte[]>> next = new LinkedHashMap<>();
    JSONObject recs = answer.optJSONObject("records");
    JSONObject from = answer.optJSONObject("from");
    for (String c : Proto.CHAINS) {
      List<byte[]> have = records.get(c);
      List<byte[]> l = new ArrayList<>(have);
      JSONArray a = recs == null ? null : recs.optJSONArray(c);
      if (a != null && a.length() > 0) {
        long start = from == null ? 1 : from.optLong(c, 1);
        if (start < 1 || start > l.size() + 1) throw new Chains.ChainException(c + ": the answer skips records");
        // records the app has: they must be byte for byte the same (no rewrite below what it saw)
        for (int i = 0; i < a.length(); i++) {
          byte[] raw;
          try {
            raw = Proto.unb64u(a.optString(i));
          } catch (ProtoException e) {
            throw new Chains.ChainException(c + ": a record is not base64url");
          }
          int at = (int) (start - 1 + i);
          if (at < l.size()) {
            if (!java.util.Arrays.equals(l.get(at), raw)) throw new Chains.ChainException(c + " was rewritten below what this device saw");
          } else {
            l.add(raw);
          }
        }
      }
      next.put(c, l);
    }
    Chains.State st = Chains.verify(g, next, null);
    Chains.settleRotations(st, System.currentTimeMillis());
    JSONObject rows = answer.optJSONObject("content");
    Map<String, String> addRows = new HashMap<>();
    if (rows != null) {
      for (java.util.Iterator<String> it = rows.keys(); it.hasNext(); ) {
        String h = it.next();
        String text = contentRow(h, rows.optString(h));
        if (text != null) addRows.put(h, text);
      }
    }
    List<String> behind = Chains.behind(st, seenSeqs, seenHeads);
    if (state != null) for (String c : Proto.CHAINS) for (int i = records.get(c).size(); i < next.get(c).size(); i++) arrived.put(c + ":" + (i + 1), System.currentTimeMillis());
    this.genesis = g;
    records.clear();
    records.putAll(next);
    content.putAll(addRows);
    state = st;
    for (String c : Proto.CHAINS) {
      if (!behind.contains(c)) {
        seenSeqs.put(c, new long[] {st.seq(c)});
        seenHeads.put(c, st.heads.get(c));
      }
    }
    return new Merge(behind);
  }

  /** A content row's text if its bytes hash to [hash] and it is {salt, text}; else null (never trusted). */
  public static String contentRow (String hash, String b64) {
    try {
      byte[] raw = Proto.unb64u(b64);
      if (!Proto.hx(raw).equals(hash)) return null;
      Map<String, Object> row = Dcbor.map(Dcbor.decode(raw), "a content row");
      if (!row.keySet().equals(Proto.set("salt", "text"))) return null;
      return Dcbor.str(row.get("text"), "text");
    } catch (ProtoException e) {
      return null;
    }
  }

  /** A new salted content row for [text]: its hash and the {salt, text} the write carries in `content`. */
  public static Map.Entry<String, Map<String, Object>> newContent (String text) {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("salt", Proto.salt());
    row.put("text", text);
    return new java.util.AbstractMap.SimpleImmutableEntry<>(Proto.dhash(row), row);
  }

  /** Text the app just wrote: shown at once, before the log comes back with it. */
  public void putContent (String hash, String text) {
    content.put(hash, text);
  }

  // ------------------------------------------------------------------------------------------ kept between runs

  public JSONObject toJson () {
    try {
      JSONObject o = new JSONObject();
      o.put("pinned", pinned);
      if (genesis != null) o.put("genesis", Proto.b64u(genesis));
      JSONObject r = new JSONObject();
      for (String c : Proto.CHAINS) {
        JSONArray a = new JSONArray();
        for (byte[] b : records.get(c)) a.put(Proto.b64u(b));
        r.put(c, a);
      }
      o.put("records", r);
      JSONObject ct = new JSONObject();
      for (Map.Entry<String, String> e : content.entrySet()) ct.put(e.getKey(), e.getValue());
      o.put("content", ct);
      JSONObject seen = new JSONObject();
      for (String c : Proto.CHAINS) {
        if (seenHeads.containsKey(c)) seen.put(c, new JSONArray().put(seenSeqs.get(c)[0]).put(seenHeads.get(c)));
      }
      o.put("seen", seen);
      return o;
    } catch (org.json.JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The kept log, replayed again (a kept log that no longer verifies is dropped: the next answer rebuilds it). */
  public static CircleLog fromJson (JSONObject o) {
    CircleLog log = new CircleLog(o.optString("pinned"));
    JSONObject seen = o.optJSONObject("seen");
    if (seen != null) {
      for (String c : Proto.CHAINS) {
        JSONArray a = seen.optJSONArray(c);
        if (a != null) {
          log.seenSeqs.put(c, new long[] {a.optLong(0)});
          log.seenHeads.put(c, a.optString(1));
        }
      }
    }
    JSONObject ct = o.optJSONObject("content");
    if (ct != null) for (java.util.Iterator<String> it = ct.keys(); it.hasNext(); ) {
      String k = it.next();
      log.content.put(k, ct.optString(k));
    }
    try {
      if (o.has("genesis")) {
        byte[] g = Proto.unb64u(o.getString("genesis"));
        if (!Proto.fingerprint(g).equals(log.pinned)) return log;
        JSONObject r = o.optJSONObject("records");
        Map<String, List<byte[]>> recs = new LinkedHashMap<>();
        for (String c : Proto.CHAINS) {
          List<byte[]> l = new ArrayList<>();
          JSONArray a = r == null ? null : r.optJSONArray(c);
          if (a != null) for (int i = 0; i < a.length(); i++) l.add(Proto.unb64u(a.getString(i)));
          recs.put(c, l);
        }
        Chains.State st = Chains.verify(g, recs, null);
        Chains.settleRotations(st, System.currentTimeMillis());
        log.genesis = g;
        log.records.putAll(recs);
        log.state = st;
      }
    } catch (Exception e) {
      // not trusted: dropped
    }
    return log;
  }

  // ------------------------------------------------------------------------------------------ what the records say

  public Map<String, String> heads () {
    return state == null ? Collections.emptyMap() : state.heads;
  }

  /**
   * Whether every head in [heads] (the ones a 409 named) is a place in the chains this device replayed itself: the
   * genesis or a record of that chain. One it does not know is another history, and nothing is signed for it.
   */
  public boolean knows (Map<String, String> heads) {
    if (state == null || heads == null || !heads.keySet().equals(new java.util.HashSet<>(Proto.CHAINS))) return false;
    for (String c : Proto.CHAINS) {
      boolean found = state.fingerprint.equals(heads.get(c));
      for (Chains.Record r : state.records.get(c)) found |= r.hash.equals(heads.get(c));
      if (!found) return false;
    }
    return true;
  }

  /**
   * The stop.all records that still hold, oldest first: each until a lift.stop names it. Two can stand at once (two of his
   * devices), and one lift ends one: they share their object, so a second lift is signed once the first is in.
   */
  public List<String> stops () {
    List<String> out = new ArrayList<>();
    if (state != null) for (Chains.Record r : state.records.get("release")) {
      if (Circles.DECIDE.equals(r.env.get("op"))) continue;   // no reader applies a change signed in a batch of decisions
      if ("stop.all".equals(r.op())) out.add(r.hash);
      else if ("lift.stop".equals(r.op())) out.remove(r.body().get("stop"));
    }
    return out;
  }

  /**
   * {@link #stops} and those only the asker page has, by what a lift.stop names. [direct]: the leaf hashes of the stops
   * the page confirmed ({@link Outbox#pageStops}). One this log has too is the log's; one a lift has named is over.
   */
  public List<String> stops (java.util.Collection<String> direct) {
    List<String> out = stops();
    Set<String> known = new java.util.HashSet<>();
    if (state != null) for (Chains.Record r : state.records.get("release")) {
      if (Circles.DECIDE.equals(r.env.get("op"))) continue;
      if ("stop.all".equals(r.op())) known.add(Proto.hex(Proto.leafHash(r.leaf)));
      else if ("lift.stop".equals(r.op())) known.add(String.valueOf(r.body().get("stop")));
    }
    for (String leaf : direct) if (known.add(leaf)) out.add(leaf);
    return out;
  }

  public long version (String chain, String obj) {
    return state == null ? 0 : state.version(chain, obj);
  }

  /** Free text behind a record's hash field, or null when the row is not at hand. */
  public String text (String hash) {
    return hash == null ? null : content.get(hash);
  }

  private Chains.Record latest (String chain, String obj) {
    return state == null ? null : state.latest(chain, obj);
  }

  /** A person's display name from the verified person.name record; null: unverified. */
  public String personName (String person) {
    Chains.Record r = latest("changes", "person:" + person);
    return r == null ? null : text((String) r.body().get("name_sha"));
  }

  public String circleName (String circle) {
    Chains.Record r = latest("changes", "circle:" + circle);
    return r == null ? null : text((String) r.body().get("name_sha"));
  }

  /**
   * A contour's signed name (changes contour.name, obj contour:&lt;ct&gt;, body {contour, name_sha}), or null: the server's
   * own name for it is not signed, so nothing is granted from a contour under it.
   */
  public String contourName (String contour) {
    Chains.Record r = latest("changes", "contour:" + contour);
    return r == null || !"contour.name".equals(r.op()) || !contour.equals(r.body().get("contour")) ? null : text((String) r.body().get("name_sha"));
  }

  /** Whether a lift.stop names the stop whose leaf hash is [leaf], by that or by its record. */
  public boolean lifted (String leaf) {
    String record = null;
    if (state != null) for (Chains.Record r : state.records.get("release")) {
      if (Circles.DECIDE.equals(r.env.get("op"))) continue;
      if ("stop.all".equals(r.op()) && Proto.hex(Proto.leafHash(r.leaf)).equals(leaf)) record = r.hash;
      else if ("lift.stop".equals(r.op()) && (leaf.equals(r.body().get("stop")) || r.body().get("stop").equals(record))) return true;
    }
    return false;
  }

  /** The contours of the newest contours.set, each with its flags as he signed them (contour id → its row); none before the first. */
  public Map<String, Map<String, Object>> contours () {
    Map<String, Map<String, Object>> out = new LinkedHashMap<>();
    Chains.Record r = latest("release", "contours");
    if (r != null && r.body().get("contours") instanceof List) for (Object o : (List<?>) r.body().get("contours")) {
      Map<String, Object> c = Dcbor.map(o, "a contour");
      out.put((String) c.get("id"), c);
    }
    return out;
  }

  public boolean circleUrgent (String circle) {
    Chains.Record r = latest("changes", "circle:" + circle);
    return r != null && Boolean.TRUE.equals(r.body().get("urgent"));
  }

  public String approverName (String key) {
    Chains.Record r = latest("changes", "approver:" + key);
    return r == null ? null : text((String) r.body().get("name_sha"));
  }

  /** The owner's display name (owner.name in release). */
  public String ownerName () {
    Chains.Record r = latest("release", "owner.name");
    return r == null ? null : (String) r.body().get("name");
  }

  /** Every person the logs name (person.name), in the order they were first signed. */
  public List<String> people () {
    List<String> out = new ArrayList<>();
    if (state == null) return out;
    for (Chains.Record r : state.records.get("changes")) {
      if ("person.name".equals(r.op())) {
        Object p = r.body().get("person");
        if (p instanceof String && !out.contains(p)) out.add((String) p);
      }
    }
    return out;
  }

  /** The circles that exist (circle.name signed, no circle.delete after it), in signing order. */
  public List<String> circles () {
    List<String> out = new ArrayList<>();
    if (state == null) return out;
    for (Chains.Record r : state.records.get("changes")) {
      if ("circle.name".equals(r.op()) && r.body().get("circle") instanceof String && !out.contains(r.body().get("circle"))) {
        out.add((String) r.body().get("circle"));
      }
    }
    for (Chains.Record r : state.records.get("release")) {
      if ("circle.delete".equals(r.op())) out.remove(r.body().get("circle"));
    }
    return out;
  }

  /**
   * Each circle's people (jagajaga/suslik#265, ticks.members_of): its newest `circle.members` record, the whole list. A
   * body that is not exactly {circle: the circle its obj names, people: person ids, each once} leaves the circle with
   * nobody in it, never the list signed before; deleting a circle takes its people out. Circles are independent sets:
   * one person may be on several lists, and gets what each of those circles allows.
   */
  public Map<String, List<String>> lists () {
    Map<String, List<String>> of = new LinkedHashMap<>();
    if (state == null) return of;
    for (Chains.Record r : state.records.get("release")) {
      Map<String, Object> b = r.body();
      if ("circle.members".equals(r.op())) {
        String obj = r.obj();
        String circle = obj != null && obj.startsWith("members:") ? obj.substring("members:".length()) : "";
        if (circle.isEmpty()) continue;
        of.put(circle, membersOf(b, circle));
      } else if ("circle.delete".equals(r.op()) && b.get("circle") instanceof String) {
        of.remove(b.get("circle"));
      }
    }
    return of;
  }

  /** A circle.members body as every reader takes it: its people, or nobody when it is not exactly its shape. */
  static List<String> membersOf (Map<String, Object> b, String circle) {
    List<String> none = new ArrayList<>();
    if (b == null || !b.keySet().equals(Proto.set("circle", "people")) || !circle.equals(b.get("circle")) || !(b.get("people") instanceof List)) return none;
    List<String> out = new ArrayList<>();
    for (Object p : (List<?>) b.get("people")) {
      if (!(p instanceof String) || ((String) p).isEmpty() || out.contains(p)) return none;
      out.add((String) p);
    }
    return out;
  }

  /** Every circle [person] is in, in the order the circles were made. */
  public List<String> circlesOf (String person) {
    List<String> out = new ArrayList<>();
    Map<String, List<String>> lists = lists();
    for (String c : circles()) if (lists.containsKey(c) && lists.get(c).contains(person)) out.add(c);
    return out;
  }

  /** The one circle [person] is in; null when they are in none, or in several ({@link #circlesOf} has them all). */
  public String circleOf (String person) {
    List<String> in = circlesOf(person);
    return in.size() == 1 ? in.get(0) : null;
  }

  public List<String> members (String circle) {
    List<String> l = lists().get(circle);
    return l == null ? new ArrayList<>() : new ArrayList<>(l);
  }

  /** A circle's policy as signed (the body of its newest policy.set or policy.set2), or null. */
  public Map<String, Object> policy (String circle) {
    Chains.Record r = latest("release", "policy:" + circle);
    return r == null ? null : r.body();
  }

  /** Which op signed a circle's newest policy: "policy.set" (the old form), "policy.set2", or null for none yet. */
  public String policyOp (String circle) {
    Chains.Record r = latest("release", "policy:" + circle);
    return r == null ? null : r.op();
  }

  /**
   * A circle's policy as the app's readers of the old form take it (its intents and contours): a policy.set as signed,
   * a policy.set2 as every reader derives it with the contours as they are now ({@link Ticks#derive}); null for none.
   */
  public Map<String, Object> policyView (String circle) {
    Map<String, Object> p = policy(circle);
    if (p == null || !"policy.set2".equals(policyOp(circle))) return p;
    return Ticks.derive(p, contours()).asPolicy(circle);
  }

  /** A circle's choice read back from its newest policy record ({@link Ticks#ticksOf}). */
  public Ticks.Choice ticks (String circle) {
    return Ticks.ticksOf(policyOp(circle), policy(circle), contours());
  }

  /** Whether a circle's newest policy, as signed, blocks its people from every circle ({@link Ticks#blocks}). */
  public boolean blocks (String circle) {
    return Ticks.blocks(policyOp(circle), policy(circle));
  }

  /** The circles of [person] whose policy shares nothing: while any is, they get nothing from any circle (sender.blocked_by). */
  public List<String> blockedBy (String person) {
    List<String> out = new ArrayList<>();
    for (String c : circlesOf(person)) if (blocks(c)) out.add(c);
    return out;
  }

  /** A circle's automatic switches as signed, for the registry's automatic intents (intent → on). */
  public Map<String, Boolean> autos (String circle) {
    Map<String, Boolean> out = new LinkedHashMap<>();
    for (String i : Ticks.automaticIntents()) out.put(i, autoOn(circle, i));
    return out;
  }

  /** "old" when the circle's records are not what their read-back signs, so he checks and saves it ({@link Ticks#formOf}). */
  public String form (String circle) {
    return Ticks.formOf(policyOp(circle), policy(circle), autos(circle), contours());
  }

  /**
   * A circle saved in the old form (policy.set) whose records are not what the registry's form would sign: the form
   * says so and its Save signs policy.set2. A policy.set2 is never "old" here: a switch on beside it is the automatic
   * answers page's to change.
   */
  public boolean oldForm (String circle) {
    return "policy.set".equals(policyOp(circle)) && "old".equals(form(circle));
  }

  /** A person's standing widenings (policy.widen, neither once nor voided), newest per object. */
  public List<Chains.Record> widenings (String person) {
    List<Chains.Record> out = new ArrayList<>();
    if (state == null) return out;
    Map<String, Chains.Record> by = new LinkedHashMap<>();
    for (Chains.Record r : state.records.get("release")) {
      if ("policy.widen".equals(r.op()) && person.equals(r.body().get("person"))) by.put(r.obj(), r);
    }
    for (Chains.Record r : by.values()) {
      if (!Boolean.TRUE.equals(r.body().get("void")) && !Boolean.TRUE.equals(r.body().get("once"))) out.add(r);
    }
    return out;
  }

  /**
   * Whether any circle × intent has its phase-3 switch on (the newest auto_switch.set of each says on): then a question
   * from that circle, also one not asked yet, may go out without a tap.
   */
  public boolean anyAutoOn () {
    if (state == null) return false;
    Set<String> objs = new java.util.LinkedHashSet<>();
    for (Chains.Record r : state.records.get("release")) if ("auto_switch.set".equals(r.op())) objs.add(r.obj());
    for (String obj : objs) {
      Chains.Record r = latest("release", obj);
      if (r != null && Boolean.TRUE.equals(r.body().get("on"))) return true;
    }
    return false;
  }

  /** Whether the phase-3 switch is on for a circle × intent. */
  public boolean autoOn (String circle, String intent) {
    Chains.Record r = latest("release", "auto:" + circle + ":" + intent);
    return r != null && Boolean.TRUE.equals(r.body().get("on"));
  }

  /** An asker as the askers chain says: who it is for, its devices' states (cred hash → pending | confirmed | revoked). */
  public static final class Asker {
    public final String id;
    public String person, tokenSha;
    public long expiresAt;
    public boolean revoked, suspended;
    public final Map<String, String> creds = new LinkedHashMap<>();
    /** The newest signed nonce per credential (base64url, 8 bytes). */
    public final Map<String, String> nonces = new HashMap<>();

    Asker (String id) {
      this.id = id;
    }

    public boolean confirmed (String credSha) {
      return "confirmed".equals(creds.get(credSha));
    }

    /** Assertions are accepted only from a credential in the log, pending or confirmed (§9.1 5). */
    public boolean accepts (String credSha) {
      String s = creds.get(credSha);
      return !revoked && ("pending".equals(s) || "confirmed".equals(s));
    }
  }

  public Map<String, Asker> askers () {
    Map<String, Asker> out = new LinkedHashMap<>();
    if (state == null) return out;
    for (Chains.Record r : state.records.get("askers")) {
      Map<String, Object> b = r.body();
      Object id = b.get("asker");
      if (!(id instanceof String)) continue;
      Asker a = out.get(id);
      if (a == null) out.put((String) id, a = new Asker((String) id));
      Object cred = b.get("cred_sha256");
      switch (r.op()) {
        case "asker.invite":
          a.person = (String) b.get("person");
          a.tokenSha = (String) b.get("token_sha256");
          a.expiresAt = b.get("expires_at") instanceof Long ? (Long) b.get("expires_at") : 0;
          a.revoked = false;
          break;
        case "asker.pending":
          if (cred instanceof String && !"revoked".equals(a.creds.get(cred))) a.creds.put((String) cred, "pending");
          break;
        case "asker.nonce":
          if (cred instanceof String && b.get("nonce") instanceof String) a.nonces.put((String) cred, (String) b.get("nonce"));
          break;
        case "asker.confirm":
          if (cred instanceof String && "pending".equals(a.creds.get(cred))) a.creds.put((String) cred, "confirmed");
          break;
        case "asker.revoke":
          if (cred instanceof String) {
            a.creds.put((String) cred, "revoked");
          } else {
            a.revoked = true;
            for (String k : new ArrayList<>(a.creds.keySet())) a.creds.put(k, "revoked");
          }
          break;
        case "asker.suspend":
          if (b.get("on") instanceof Boolean) a.suspended = (Boolean) b.get("on");   // one without a boolean `on` changes nothing
          break;
        default:
          break;
      }
    }
    return out;
  }

  /** The askers of a person. */
  public List<Asker> askersOf (String person) {
    List<Asker> out = new ArrayList<>();
    for (Asker a : askers().values()) if (person.equals(a.person)) out.add(a);
    return out;
  }

  // ------------------------------------------------------------------------------------------ this device

  /** This device's approver state, worked out from the chain (§15.2 "the approver-state banner"). */
  /** UNKNOWN: an enrolled phone whose log is not known yet (nothing kept and no network): no banner, never NO_GENESIS. */
  public enum DeviceState { NO_GENESIS, NOT_APPROVER, APPROVER, PROVISIONAL, REVOKED, ROTATION_PENDING, UNKNOWN }

  public static final long PROVISIONAL_MS = 72L * 3600 * 1000;

  public DeviceState deviceState (String keyId, long nowMs) {
    return deviceState(state, keyId, nowMs);
  }

  static DeviceState deviceState (Chains.State state, String keyId, long nowMs) {
    if (state == null) return DeviceState.NO_GENESIS;
    Chains.Approver a = keyId == null ? null : state.approvers.get(keyId);
    if (a == null) return DeviceState.NOT_APPROVER;
    // by its own record, or by a recovery's that has fallen due: no later record need say so
    if (Chains.removed(state, keyId, nowMs)) return DeviceState.REVOKED;
    // added through recovery (or by a device that was): provisional until the chain says, 72 hours from its add
    if (state.provisional(keyId, nowMs)) return DeviceState.PROVISIONAL;
    for (Chains.Rotation r : state.pendingRotations) if (r.cancelled == null && !r.settled && r.effectiveMs > nowMs) return DeviceState.ROTATION_PENDING;
    return DeviceState.APPROVER;
  }

  /** The newest counter the chains hold for a key (a device that lost its own counter continues above it). */
  public long maxCounter (String keyId) {
    long best = -1;
    if (state == null) return best;
    for (String c : Proto.CHAINS) {
      for (Chains.Record r : state.records.get(c)) {
        if (keyId.equals(r.signer())) best = Math.max(best, Dcbor.num(r.env.get("ctr"), "ctr"));
      }
    }
    return best;
  }
}
