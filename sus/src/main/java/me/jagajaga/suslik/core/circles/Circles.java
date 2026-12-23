/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Circles phases 2 and 3 on the app's side (suslik docs/API.md "Circles: asks, approval, circles, askers"): the owner
 * routes, and every signed write the app builds itself from what it verified and showed. A write is one envelope
 * (PROTOCOL.md §3) over its leaves, signed with one biometric by the approver key; this class makes the leaves and the
 * request around the signature, the app's key signs {@link Proto.Prepared#message}.
 */
public final class Circles {
  private Circles () { }

  public static final String STATE = "/api/v1/circles/state";
  public static final String GENESIS = "/api/v1/circles/genesis";
  public static final String APPROVERS = "/api/v1/approvers";
  public static final String RECOVERY = APPROVERS + "/recovery";
  public static final String AUDIT_KEYS = APPROVERS + "/audit-keys";
  public static final String ASKS = "/api/v1/asks";
  public static final String DIGEST = ASKS + "/digest";
  public static final String DECISIONS = ASKS + "/decisions";
  /**
   * A decision's op: one card is asks.decide1 (Send, Edit's owner body, Adjust, a change leaf such as Remember); more
   * than one is a batch, asks.decide, of plain sends only. Both sign under "suslik-decide-v1".
   */
  public static final String DECIDE1 = "asks.decide1", DECIDE = "asks.decide";
  /** How long a signed decision can still be taken. */
  static final long DECISION_MS = 24L * 3600_000;
  public static final String DISMISS = ASKS + "/dismiss";
  public static final String TRUST_CIRCLES = "/api/v1/trust-circles";
  public static final String PEOPLE = "/api/v1/circles/people";
  /** One topic (part) of his facts: GET …/parts/:ct/facts lists its facts for a circle's ticks (policy.set3). */
  public static final String PARTS = "/api/v1/circles/parts";
  public static final String ASKERS = "/api/v1/askers";
  public static final String INVITES = ASKERS + "/invites";
  public static final String REINVITE_ALL = ASKERS + "/reinvite-all";
  public static final String SETTINGS = "/api/v1/circles-settings";
  public static final String CHANGES = "/api/v1/circles/changes";
  public static final String LOGS = "/api/v1/logs";
  /** The direct narrowing path on the asker host (not through the gateway). */
  public static final String NARROW = "/v1/narrow";

  public static final String ID_ALPHABET = Proto.B32;

  /** A new id: prefix + 8 base32 characters (asks and cards are made by the server). */
  public static String newId (String prefix) {
    byte[] r = Proto.random(8);
    StringBuilder sb = new StringBuilder(prefix);
    for (int i = 0; i < 8; i++) sb.append(ID_ALPHABET.charAt(r[i] & 31));
    return sb.toString();
  }

  // ------------------------------------------------------------------------------------------ envelopes

  /** The four heads the app saw (its own replay), for env.heads. */
  public static Map<String, String> heads (CircleLog log) {
    Map<String, String> h = new LinkedHashMap<>(log.heads());
    if (h.size() != 4) throw new ProtoException("the log is not replayed yet");
    return h;
  }

  public static Proto.Prepared prepare (CircleLog log, String op, String keyId, long ctr, List<Map<String, Object>> leaves) {
    return prepare(log, op, keyId, ctr, leaves, System.currentTimeMillis());
  }

  /** The same at [tsMs]: the one clock retry signs at the server's time ({@link #retryTs}). */
  public static Proto.Prepared prepare (CircleLog log, String op, String keyId, long ctr, List<Map<String, Object>> leaves, long tsMs) {
    return Proto.prepare(Proto.newEnv(op, tsMs, keyId, ctr, heads(log)), leaves, null);
  }

  /**
   * What a suspended device may still sign while a recovery is removing it (PROTOCOL.md: GET /v1/approvers state
   * suspended): stop everything, revoke or suspend an asker. Anything else is refused before it is signed.
   */
  public static final java.util.Set<String> SUSPENDED_OPS = java.util.Collections.unmodifiableSet(new java.util.HashSet<>(java.util.Arrays.asList("stop.all", "asker.revoke", "asker.suspend")));

  /**
   * This phone's approver state, from what it holds itself: the genesis it pinned when it enrolled ([pinned]; null: it
   * never did) and its replayed log, kept on the phone ([log]). Enrolment never depends on a fetch: an enrolled phone
   * whose log is not known yet (nothing kept, no network) is UNKNOWN, never "set up circles first".
   */
  public static CircleLog.DeviceState deviceState (String pinned, CircleLog log, String keyId, long nowMs) {
    if (pinned == null) return CircleLog.DeviceState.NO_GENESIS;
    if (log == null || !log.verified()) return CircleLog.DeviceState.UNKNOWN;
    return log.deviceState(keyId, nowMs);
  }

  /**
   * An approver change (an approver.*, recovery.* or component.* op, or any leaf on the approvers chain whatever its
   * op) or a heads.accept. Signed when it is sent and never queued, since desk-core takes one only within 30 seconds
   * before its own clock and 2 seconds after it, and after the newest approvers record; offline it is refused. The one
   * signing path (SusCirclesStore.signed) asks this.
   */
  public static boolean signedAtSend (String op, List<? extends Map<String, ?>> leaves) {
    if (approverOp(op)) return true;
    if (leaves != null) for (Map<String, ?> l : leaves) if (approverLeaf(l.get("chain"), l.get("op"))) return true;
    return false;
  }

  static boolean approverOp (Object op) {
    if (!(op instanceof String)) return false;
    String o = (String) op;
    return o.startsWith("approver.") || o.startsWith("recovery.") || o.startsWith("component.") || HEADS_ACCEPT.equals(o);
  }

  public static final String HEADS_ACCEPT = "heads.accept";

  // ------------------------------------------------------------------------------------------ one retry

  /** What a refused signed write does next: nothing (its refusal is shown), or one new signature. */
  public enum Retry {
    /** Show the refusal. */
    NONE,
    /** 422 clock: sign again once at a time based on the server's (server_time), only a change sent at once. */
    CLOCK,
    /** 409 heads with the current heads: replay the log, check them, sign again once at them. */
    HEADS,
    /** 422 bad_wraps: a device came or went meanwhile; read the log and the keys again, wrap and sign again once. */
    WRAPS
  }

  /**
   * One retry, never two (PROTOCOL.md; the circles API, "Refusals of a signed write"). A 422 `clock` with the
   * server's time is signed again once, and only for a change sent at once ([atOnce]): never one from the queue. A 409
   * `heads` that names the current heads is signed again once at them, a queued decision included. [clockTried] and
   * [headsTried]: that retry was already made for this change; a second refusal is shown, never retried.
   */
  public static Retry retry (me.jagajaga.suslik.core.GatewayError e, boolean atOnce, boolean clockTried, boolean headsTried) {
    return retry(e, atOnce, clockTried, headsTried, true);
  }

  /** The same for an approvers change that carries wraps, until [wrapsTried]. */
  public static Retry retry (me.jagajaga.suslik.core.GatewayError e, boolean atOnce, boolean clockTried, boolean headsTried, boolean wrapsTried) {
    if (e == null) return Retry.NONE;
    if (e.status == 422 && "bad_wraps".equals(e.code) && atOnce && !wrapsTried) return Retry.WRAPS;
    if (e.status == 422 && "clock".equals(e.code) && e.serverTime > 0 && atOnce && !clockTried) return Retry.CLOCK;
    if (e.status == 409 && "heads".equals(e.code) && !e.heads.isEmpty() && !headsTried) return Retry.HEADS;
    return Retry.NONE;
  }

  /**
   * The env.ts of the one clock retry: the server's time when it refused ([serverTime]), plus what passed here since
   * that answer came ([refusedAt] to [now], this device's own elapsed time, never its wall clock).
   */
  public static long retryTs (long serverTime, long refusedAt, long now) {
    return serverTime + Math.max(0, now - refusedAt);
  }

  /** Whether the heads a 409 `heads` returned are the ones this phone's own replay now has (else nothing is signed). */
  public static boolean headsAre (Map<String, String> returned, Map<String, String> replayed) {
    return returned != null && !returned.isEmpty() && returned.equals(replayed);
  }

  /** The codes whose refusal desk-core words itself in the owner's language (`error`): shown as they are. */
  public static final java.util.Set<String> SERVER_WORDED = java.util.Collections.unmodifiableSet(new java.util.HashSet<>(
    java.util.Arrays.asList("clock", "ts_order", "person_has_asker")));

  /** The server's own words for a refusal it words itself ([SERVER_WORDED]), or null. */
  public static String refusalWords (me.jagajaga.suslik.core.GatewayError e) {
    if (e == null || !SERVER_WORDED.contains(e.code) || e.message.trim().isEmpty()) return null;
    return e.message.trim();
  }

  /** desk-core's refusal of a key that approves nothing (any more), 403 or, of an approver change, 422: said in this phone's own words, its text is for a log. */
  public static boolean notApprover (me.jagajaga.suslik.core.GatewayError e) {
    return e != null && "not_approver".equals(e.code);
  }

  /** The change leaves a signed body carries ({env, leaves: [{leaf, index, path}], sig, …}), to sign them again. */
  public static List<Map<String, Object>> leavesOf (String body) {
    Map<String, Object> b = Dcbor.map(Dcbor.fromJson(body), "a signed body");
    List<Map<String, Object>> out = new ArrayList<>();
    for (Object o : Dcbor.list(b.get("leaves"), "leaves")) out.add(Dcbor.map(Dcbor.map(o, "a leaf item").get("leaf"), "a leaf"));
    return out;
  }

  /** The envelope's op of a signed body. */
  public static String opOf (String body) {
    return Dcbor.str(Dcbor.map(Dcbor.map(Dcbor.fromJson(body), "a signed body").get("env"), "env").get("op"), "op");
  }

  /** What rides beside the envelope in a signed body (content rows, a blob, a text): kept when it is signed again. */
  public static Map<String, Object> extraOf (String body) {
    Map<String, Object> b = new LinkedHashMap<>(Dcbor.map(Dcbor.fromJson(body), "a signed body"));
    b.keySet().removeAll(java.util.Arrays.asList("env", "leaves", "sig"));
    return b;
  }

  static boolean approverLeaf (Object chain, Object op) {
    return "approvers".equals(chain) || approverOp(op);
  }

  /** Whether a suspended device may sign [op] with [leaves]: the op and every leaf's are among [SUSPENDED_OPS]. */
  public static boolean suspendedMaySign (String op, List<Map<String, Object>> leaves) {
    if (!SUSPENDED_OPS.contains(op)) return false;
    // the chain's own rule (Chains.narrows): an asker.suspend with on: false lifts one, which a suspended device may not
    for (Map<String, Object> l : leaves) if (!"change".equals(l.get("t")) || !Chains.narrows((String) l.get("chain"), l.get("op"), l.get("body"))) return false;
    return true;
  }

  /**
   * The person page's invite button: canAsk before any invite, asker.reinvite after (every asker.invite is a fresh link
   * with a new token, the same operation as a copied passkey's Re-invite; nothing re-shares an old link).
   */
  public static String inviteButtonWord (int invites) {
    return invites == 0 ? "canAsk" : "asker.reinvite";
  }

  /**
   * A "clock" refusal (422: signed more than 10 minutes from the server's clock) in words that say how far off this
   * device is: [ahead] or [behind] with {minutes}, rounded and at least 1. Null without the server's time.
   */
  public static String clockLine (long serverTimeMs, long nowMs, String ahead, String behind) {
    if (serverTimeMs <= 0) return null;
    long diff = nowMs - serverTimeMs;
    long minutes = Math.max(1, Math.round(Math.abs(diff) / 60000.0));
    return (diff >= 0 ? ahead : behind).replace("{minutes}", String.valueOf(minutes));
  }

  /** An approver's state as GET /v1/approvers gives it, and until when (ms, 0 when not provisional or suspended). */
  public static final class ApproverState {
    public final String state;
    public final long until;

    ApproverState (String state, long until) {
      this.state = state;
      this.until = until;
    }
  }

  /**
   * [key]'s state in the approvers answer: provisional until its provisional_until (added with the recovery code, 72 h),
   * suspended until the effective_at of the waiting revocation that names it; null when the answer does not list it.
   */
  public static ApproverState approverState (org.json.JSONObject answer, String key) {
    if (answer == null || key == null) return null;
    org.json.JSONArray a = answer.optJSONArray("approvers");
    if (a == null) return null;
    for (int i = 0; i < a.length(); i++) {
      org.json.JSONObject ap = a.optJSONObject(i);
      if (ap == null || !key.equals(ap.optString("key"))) continue;
      String state = ap.optString("state");
      long until = 0;
      if ("provisional".equals(state)) until = ap.optLong("provisional_until", 0);
      if ("suspended".equals(state)) {
        org.json.JSONArray r = answer.optJSONArray("revocations");
        for (int j = 0; r != null && j < r.length(); j++) {
          org.json.JSONObject x = r.optJSONObject(j);
          if (x != null && key.equals(x.optString("key"))) until = Math.max(until, x.optLong("effective_at", 0));
        }
      }
      return new ApproverState(state, until);
    }
    return null;
  }

  /** A request the app sends (or queues): method, path, JSON body, and the Idempotency-Key it keeps on every try. */
  public static final class Write {
    public final String method, path, body, idem;
    /** What it is about (an ask, a person), for the screens' overlays. */
    public final String about;
    /** What it does, in the lines he signed: shown again when it must be signed again, and while it waits. Empty: unsigned. */
    public final String shown;
    /** A 409 `heads` refused it and named these heads: it waits to be signed again at the current ones. Null: it does not. */
    public final Map<String, String> resignAt;
    /** It was signed again once already (its one retry): another refusal is shown, never retried. */
    public final boolean resigned;
    /** A 409 `stale` refused it, and it only takes something away: it waits to be signed again at the version its object has now. */
    public final boolean stale;
    /** That was done once already: another `stale` is shown. */
    public final boolean staleTried;

    public Write (String method, String path, String body, String about, String shown) {
      this(method, path, body, about, shown, java.util.UUID.randomUUID().toString(), null, false, false, false);
    }

    private Write (String method, String path, String body, String about, String shown, String idem, Map<String, String> resignAt, boolean resigned,
                   boolean stale, boolean staleTried) {
      this.method = method;
      this.path = path;
      this.body = body;
      this.about = about;
      this.shown = shown == null ? "" : shown;
      this.idem = idem;
      this.resignAt = resignAt;
      this.resigned = resigned;
      this.stale = stale;
      this.staleTried = staleTried;
    }

    public boolean resign () {
      return resignAt != null || stale;
    }

    /** The same write, waiting to be signed again: the server refused it at [heads], which it names. */
    public Write needsResign (Map<String, String> heads) {
      return new Write(method, path, body, about, shown, idem, new LinkedHashMap<>(heads), resigned, false, staleTried);
    }

    /**
     * Whether a 409 `stale` of it is answered with one new signature: the "on" it takes back reached the server first
     * and its answer was lost, so this was signed at an older version and nothing is off there. Only what means the
     * same whatever came before it, never a policy: that could widen what is newer.
     */
    public boolean retriesStale (me.jagajaga.suslik.core.GatewayError e) {
      if (e == null || e.status != 409 || !"stale".equals(e.code) || staleTried || !takesAway()) return false;
      try {
        for (JSONObject l : leaves(new JSONObject(body))) if (!STALE_OPS.contains(l.opt("op"))) return false;
      } catch (JSONException x) {
        return false;
      }
      return true;
    }

    /** The same write, waiting for that signature. */
    public Write needsVersion () {
      return new Write(method, path, body, about, shown, idem, null, resigned, true, staleTried);
    }

    /** Whether [log] already has all it does as the newest of each object (its own answer was lost, or another device did it). */
    public boolean alreadyIn (CircleLog log) {
      List<Map<String, Object>> ls = leavesOf(body);
      for (Map<String, Object> l : ls) {
        Chains.Record r = log.state() == null ? null : log.state().latest((String) l.get("chain"), (String) l.get("obj"));
        if (r == null || !l.get("op").equals(r.op()) || !l.get("body").equals(r.body())) return false;
      }
      return !ls.isEmpty();
    }

    /** The same write signed again ([newBody]: a new envelope, so a new Idempotency-Key): its one retry is spent. */
    public Write resignedAs (String newBody) {
      return new Write(method, path, newBody, about, shown, java.util.UUID.randomUUID().toString(), null, resigned || !stale, false, staleTried || stale);
    }

    /**
     * An approver change ({@link #signedAtSend} over the envelope's op and its leaves): never kept in the queue, and
     * dropped from a queue an older app version left.
     */
    public boolean approverChange () {
      if (body == null) return false;
      try {
        JSONObject b = new JSONObject(body);
        JSONObject env = b.optJSONObject("env");
        if (env != null && approverOp(env.opt("op"))) return true;
        for (JSONObject leaf : leaves(b)) if (approverLeaf(leaf.opt("chain"), leaf.opt("op"))) return true;
      } catch (JSONException e) {
        return false;
      }
      return false;
    }

    /** Whether it only narrows, so it also goes straight to desk-gate ({@link #narrowing}). */
    public boolean narrows () {
      return every(false);
    }

    /** Whether it only takes something away: what {@link #narrows}, and a suspension, which desk-gate's direct path does not take. */
    public boolean takesAway () {
      return every(true);
    }

    private boolean every (boolean orSuspends) {
      if (body == null) return false;
      try {
        List<JSONObject> ls = leaves(new JSONObject(body));
        for (JSONObject l : ls) {
          JSONObject b = l.optJSONObject("body");
          Object on = b == null ? null : b.opt("on");
          if (orSuspends && "change".equals(l.opt("t")) && "asker.suspend".equals(l.opt("op")) && Boolean.TRUE.equals(on)) continue;
          if (!narrowing(l.opt("t"), l.opt("op"), on)) return false;
        }
        return !ls.isEmpty();
      } catch (JSONException e) {
        return false;
      }
    }

    /** The objects its change leaves are about, as the chains count their versions ("release:stop"). */
    java.util.Set<String> objects () {
      java.util.Set<String> out = new java.util.HashSet<>();
      if (body == null) return out;
      try {
        for (JSONObject l : leaves(new JSONObject(body))) if ("change".equals(l.opt("t"))) out.add(l.opt("chain") + ":" + l.opt("obj"));
      } catch (JSONException e) {
        // not a signed write: about nothing
      }
      return out;
    }

    /** The leaf hash of the stop.all [body] signs, or null: what a lift.stop names while no chain has it. */
    static String stopLeaf (String body) {
      try {
        for (JSONObject l : leaves(new JSONObject(body))) if ("change".equals(l.opt("t")) && "stop.all".equals(l.opt("op"))) return Proto.hex(Proto.leafHash(Dcbor.map(Dcbor.fromJsonValue(l), "leaf")));
      } catch (JSONException | ProtoException e) {
        // not a signed write
      }
      return null;
    }

    private static List<JSONObject> leaves (JSONObject b) {
      List<JSONObject> out = new ArrayList<>();
      JSONArray ls = b.optJSONArray("leaves");
      for (int i = 0; ls != null && i < ls.length(); i++) {
        JSONObject item = ls.optJSONObject(i), leaf = item == null ? null : item.optJSONObject("leaf");
        if (leaf != null) out.add(leaf);
      }
      return out;
    }

    /** Whether this is a decision signed 24 hours ago or more: no server takes it any longer (§8.4, "Validity and replay"). */
    public boolean tooOld (long nowMs) {
      if (body == null) return false;
      try {
        JSONObject env = new JSONObject(body).optJSONObject("env");
        return env != null && (DECIDE1.equals(env.opt("op")) || DECIDE.equals(env.opt("op"))) && env.has("ts") && nowMs - env.getLong("ts") >= DECISION_MS;
      } catch (JSONException e) {
        return false;
      }
    }

    JSONObject json () throws JSONException {
      JSONObject o = new JSONObject().put("method", method).put("path", path).put("body", body).put("about", about).put("shown", shown)
        .put("idem", idem).put("resigned", resigned).put("stale", stale).put("staleTried", staleTried);
      if (resignAt != null) o.put("resignAt", new JSONObject(resignAt));
      return o;
    }

    static Write of (JSONObject o) {
      Map<String, String> at = null;
      JSONObject h = o.optJSONObject("resignAt");
      // an older version kept only that it waits: it names no heads, so it is sent once more and the answer names them
      if (h != null) {
        at = new LinkedHashMap<>();
        for (java.util.Iterator<String> i = h.keys(); i.hasNext(); ) {
          String k = i.next();
          at.put(k, h.optString(k));
        }
      }
      return new Write(o.optString("method"), o.optString("path"), o.optString("body"), o.optString("about"), o.optString("shown"),
        o.optString("idem"), at, o.optBoolean("resigned"), o.optBoolean("stale"), o.optBoolean("staleTried"));
    }

    @Override public String toString () {
      return method + " " + path + " (" + about + ")";
    }
  }

  /** What desk-gate takes on its direct path (frontdesk/gate.py NARROW_OPS): only what takes something away. */
  private static final java.util.Set<String> NARROW_OPS = Proto.set("asker.revoke", "approver.revoke", "auto_switch.set", "stop.all", "asks.undo");

  /** What is signed again once after a 409 `stale` ({@link Write#retriesStale}). */
  private static final java.util.Set<String> STALE_OPS = Proto.set("stop.all", "asker.revoke", "auto_switch.set", "asker.suspend");

  /**
   * [leaves] at the versions [log] has now, after a 409 `stale`; null when the log has nothing newer than they were
   * signed at: then the server refused something else, and nothing is signed.
   */
  static List<Map<String, Object>> atNewVersions (List<Map<String, Object>> leaves, CircleLog log) {
    boolean newer = false;
    List<Map<String, Object>> out = new ArrayList<>();
    for (Map<String, Object> l : leaves) {
      String chain = (String) l.get("chain"), obj = (String) l.get("obj");
      long now = log.version(chain, obj);
      newer |= now > Dcbor.num(l.get("base_version"), "base_version");
      out.add(Proto.changeLeaf(chain, (String) l.get("op"), obj, now, Dcbor.map(l.get("body"), "body")));
    }
    return newer ? out : null;
  }

  private static boolean narrowing (Object t, Object op, Object on) {
    return "change".equals(t) && op instanceof String && NARROW_OPS.contains(op) && (!"auto_switch.set".equals(op) || Boolean.FALSE.equals(on));
  }

  /** Whether every one of [leaves] only narrows: then the same envelope also goes straight to desk-gate, whatever screen signed it. */
  public static boolean narrows (List<Map<String, Object>> leaves) {
    for (Map<String, Object> l : leaves) if (!narrowing(l.get("t"), l.get("op"), AskCard.map(l.get("body")).get("on"))) return false;
    return !leaves.isEmpty();
  }

  /**
   * [leaves] to be signed at another approvers head: a decision's page leaf names the head its envelope is signed at
   * (desk-core and the gate refuse another), and its sender leaf names the page leaf; everything else stays as he saw it.
   */
  public static List<Map<String, Object>> rebound (List<Map<String, Object>> leaves, String headsApprovers) {
    Map<String, String> moved = new java.util.HashMap<>();
    List<Map<String, Object>> out = new ArrayList<>();
    for (Map<String, Object> l : leaves) {
      if ("decision.page".equals(l.get("t"))) {
        Map<String, Object> page = new LinkedHashMap<>(l);
        page.put("heads_approvers", headsApprovers);
        moved.put(Proto.hex(Proto.leafHash(l)), Proto.hex(Proto.leafHash(page)));
        l = page;
      }
      out.add(l);
    }
    for (int i = 0; i < out.size(); i++) {
      Map<String, Object> l = out.get(i);
      if (!"decision.sender".equals(l.get("t")) || !moved.containsKey(l.get("page_leaf"))) continue;
      Map<String, Object> sender = new LinkedHashMap<>(l);
      sender.put("page_leaf", moved.get(l.get("page_leaf")));
      out.set(i, sender);
    }
    return out;
  }

  /** The signed wire envelope as a request body, plus [extra] fields (content rows, a blob, a text). */
  public static String body (Map<String, Object> signed, Map<String, Object> extra) {
    Map<String, Object> b = new LinkedHashMap<>(signed);
    if (extra != null) b.putAll(extra);
    return Dcbor.toJson(b).toString();
  }

  // ------------------------------------------------------------------------------------------ change leaves

  public static Map<String, Object> change (CircleLog log, String chain, String op, String obj, Map<String, Object> body) {
    return Proto.changeLeaf(chain, op, obj, log.version(chain, obj), body);
  }

  static Map<String, Object> m (Object... kv) {
    Map<String, Object> out = new LinkedHashMap<>();
    for (int i = 0; i + 1 < kv.length; i += 2) out.put((String) kv[i], kv[i + 1]);
    return out;
  }

  /** A name kept as a salted content row: the leaf body names it by hash; the row rides in `content`. */
  public static final class Named {
    public final Map<String, Object> leaf;
    public final String hash;
    public final Map<String, Object> row;

    Named (Map<String, Object> leaf, String hash, Map<String, Object> row) {
      this.leaf = leaf;
      this.hash = hash;
      this.row = row;
    }
  }

  public static Named personName (CircleLog log, String person, String name) {
    Map.Entry<String, Map<String, Object>> c = CircleLog.newContent(name);
    return new Named(change(log, "changes", "person.name", "person:" + person, m("person", person, "name_sha", c.getKey())), c.getKey(), c.getValue());
  }

  public static Named circleName (CircleLog log, String circle, String name, boolean urgent) {
    Map.Entry<String, Map<String, Object>> c = CircleLog.newContent(name);
    return new Named(change(log, "changes", "circle.name", "circle:" + circle, m("circle", circle, "name_sha", c.getKey(), "urgent", urgent)), c.getKey(), c.getValue());
  }

  public static Named contourName (CircleLog log, String contour, String name) {
    Map.Entry<String, Map<String, Object>> c = CircleLog.newContent(name);
    return new Named(change(log, "changes", "contour.name", "contour:" + contour, m("contour", contour, "name_sha", c.getKey())), c.getKey(), c.getValue());
  }

  public static Map<String, Object> members (CircleLog log, String circle, List<String> people) {
    return change(log, "release", "circle.members", "members:" + circle, m("circle", circle, "people", new ArrayList<Object>(people)));
  }

  /** A circle's policy: [intents] intent → precision (none left out), the contours trips and quotes may come from. */
  public static Map<String, Object> policy (CircleLog log, String circle, List<String> contours, Map<String, String> intents, long tripLeadDays, boolean quotesAuto) {
    Map<String, Object> in = new LinkedHashMap<>();
    for (Map.Entry<String, String> e : intents.entrySet()) {
      if (e.getValue() == null || "none".equals(e.getValue())) continue;
      in.put(e.getKey(), e.getValue());
    }
    return change(log, "release", "policy.set", "policy:" + circle,
      m("circle", circle, "contours", new ArrayList<Object>(contours), "intents", in, "trip_lead_days", tripLeadDays, "quotes_auto", quotesAuto));
  }

  /**
   * A circle's policy in the registry's form (policy.set2, jagajaga/suslik#253): the levels he ticked, each capped to
   * what the server enforces, and the parts that are on ({@link Ticks#set2Body}, against the contours of the log).
   */
  public static Map<String, Object> policy2 (CircleLog log, String circle, Ticks.Choice choice) {
    return change(log, "release", "policy.set2", "policy:" + circle, Ticks.set2Body(circle, choice, log.contours()));
  }

  public static Map<String, Object> circleDelete (CircleLog log, String circle) {
    return change(log, "release", "circle.delete", "circle:" + circle, m("circle", circle));
  }

  /**
   * Where a found trip was found, as its row says (`sources`: "calendar", "notes"): "calendar", "notes" or
   * "calendar_notes" for found.from.*; null when the row does not say, and then the card does not either.
   */
  public static String foundTripSource (java.util.Collection<String> sources) {
    if (sources == null) return null;
    boolean cal = sources.contains("calendar"), notes = sources.contains("notes");
    return cal && notes ? "calendar_notes" : cal ? "calendar" : notes ? "notes" : null;
  }

  public static Map<String, Object> autoSwitch (CircleLog log, String circle, String intent, boolean on) {
    return change(log, "release", "auto_switch.set", "auto:" + circle + ":" + intent, m("circle", circle, "intent", intent, "on", on));
  }

  public static Map<String, Object> unwiden (CircleLog log, Chains.Record widening) {
    Map<String, Object> b = new LinkedHashMap<>(widening.body());
    b.put("void", true);
    return change(log, "release", "policy.widen", widening.obj(), b);
  }

  /** owner.name: his display name, and the language his previews are in. */
  public static Map<String, Object> ownerName (CircleLog log, String name, String lang) {
    return change(log, "release", "owner.name", "owner.name", m("name", name, "lang", lang));
  }

  public static Map<String, Object> setting (CircleLog log, String key, Object value) {
    return change(log, "changes", "settings.set", "settings:" + key, m("key", key, "value", value));
  }

  public static Map<String, Object> undo (CircleLog log, String ask) {
    return change(log, "release", "asks.undo", "undo:" + ask, m("ask", ask));
  }

  public static Map<String, Object> holdLift (CircleLog log, String person) {
    return change(log, "changes", "hold.lift", "hold:" + person, m("person", person));
  }

  public static Map<String, Object> stopAll (CircleLog log) {
    return change(log, "release", "stop.all", "stop", m("on", true));
  }

  /**
   * One lift.stop for each of [stops] ({@link CircleLog#stops(java.util.Collection)}), for one envelope: they share their
   * object, so each is at the version after the last.
   */
  public static List<Map<String, Object>> liftStops (CircleLog log, List<String> stops) {
    List<Map<String, Object>> out = new ArrayList<>();
    long version = log.version("release", "stop");
    for (String stop : stops) {
      Proto.unhex32(stop);
      out.add(Proto.changeLeaf("release", "lift.stop", "stop", version++, m("stop", stop)));
    }
    return out;
  }

  /**
   * trip.confirm for trip [trip] whose content row hashes to [sha]: with the contours its last record named (none for
   * a new trip) and no receivers (everyone whose policy allows its contours and some whereabouts), or deleted.
   */
  @SuppressWarnings("unchecked")
  public static Map<String, Object> tripConfirm (CircleLog log, String trip, String sha, boolean deleted) {
    Proto.unhex32(sha);
    List<Object> contours = new ArrayList<>();
    Chains.Record last = log.state().latest("release", "trip:" + trip);
    if (last != null && last.body().get("contours") instanceof List) contours.addAll((List<Object>) last.body().get("contours"));
    return change(log, "release", "trip.confirm", "trip:" + trip, m("trip", trip, "sha", sha, "contours", contours, "deleted", deleted));
  }

  private static final java.util.regex.Pattern FOUND_TRIP = java.util.regex.Pattern.compile("tf_[0-9a-f]{32}"),
    ISO_DAY = java.util.regex.Pattern.compile("\\d{4}-\\d{2}-\\d{2}"), COUNTRY = java.util.regex.Pattern.compile("[A-Z]{2}");

  /** Whether [trip] is the id of a trip Suslik found itself (`tf_` and the hash of its evidence), not one of his. */
  public static boolean foundTrip (String trip) {
    return trip != null && FOUND_TRIP.matcher(trip).matches();
  }

  /**
   * "Not right?" for a trip Suslik found in his calendar and notes (API.md circles-settings `trips`, PROTOCOL.md §9 trip
   * row): a deleted trip.confirm of its id with no content and no contours, naming its days [from]..[to] (YYYY-MM-DD)
   * and its [country] (ISO 3166-1 alpha-2), since the id changes with the evidence and his word on those days does not.
   */
  public static Map<String, Object> notRight (CircleLog log, String trip, String from, String to, String country) {
    if (!foundTrip(trip) || from == null || to == null || country == null || !ISO_DAY.matcher(from).matches() || !ISO_DAY.matcher(to).matches()
      || from.compareTo(to) > 0 || !COUNTRY.matcher(country).matches()) throw new ProtoException("bad_trip: not a trip Suslik found");
    return change(log, "release", "trip.confirm", "trip:" + trip, m("trip", trip, "sha", null, "contours", new ArrayList<>(), "deleted", true,
      "from", from, "to", to, "country", country));
  }

  private static final java.util.regex.Pattern TRIP = java.util.regex.Pattern.compile(
    "^\\s*(\\d{4}-\\d{2}-\\d{2})\\s*(?:\u2013|\u2014|-|to)\\s*(\\d{4}-\\d{2}-\\d{2})\\s*,\\s*([^,]+?)\\s*(?:,\\s*([^,]+?)\\s*)?$");

  /**
   * A trip typed as one line, "2027-03-04 – 2027-03-09, Marvelia, Port Ostrin" (the city may be left out), as its content:
   * JSON text {from, to, country, city}; null when it does not read as one or ends before it starts.
   */
  public static String tripContent (String line) {
    java.util.regex.Matcher mt = TRIP.matcher(line == null ? "" : line);
    if (!mt.matches()) return null;
    return tripContent(mt.group(1), mt.group(2), mt.group(3), mt.group(4));
  }

  private static final java.util.regex.Pattern DAY = java.util.regex.Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

  /**
   * A trip picked on its page (the dates from the date pickers, the place typed) as its content: JSON text {from, to,
   * country, city}; null when a date is not a day, it ends before it starts, or there is no country. A blank city is
   * none.
   */
  public static String tripContent (String from, String to, String country, String city) {
    if (from == null || to == null || !DAY.matcher(from).matches() || !DAY.matcher(to).matches() || to.compareTo(from) < 0) return null;
    try {
      java.time.LocalDate.parse(from);
      java.time.LocalDate.parse(to);
    } catch (java.time.format.DateTimeParseException e) {
      return null;
    }
    String c = country == null ? "" : country.trim(), t = city == null ? "" : city.trim();
    if (c.isEmpty()) return null;
    try {
      return new org.json.JSONObject().put("from", from).put("to", to).put("country", c)
        .put("city", t.isEmpty() ? org.json.JSONObject.NULL : t).toString();
    } catch (org.json.JSONException e) {
      return null;
    }
  }

  /** A trip's content back as the line it is typed as (empty when the row is not a trip). */
  public static String tripLine (String content) {
    try {
      org.json.JSONObject o = new org.json.JSONObject(content);
      String city = o.opt("city") instanceof String ? ", " + o.getString("city") : "";
      return o.getString("from") + " \u2013 " + o.getString("to") + ", " + o.getString("country") + city;
    } catch (org.json.JSONException | NullPointerException e) {
      return "";
    }
  }

  /** heads.min, naming the newest record of each chain. Nothing sends one yet; only {@link #headsAccept} is made from it. */
  public static Map<String, Object> headsMin (CircleLog log) {
    Map<String, Object> heads = new LinkedHashMap<>(), seqs = new LinkedHashMap<>();
    for (String c : Proto.CHAINS) {
      heads.put(c, log.heads().get(c));
      seqs.put(c, log.state().seq(c));
    }
    return change(log, "release", "heads.min", "heads.min", m("heads", heads, "seqs", seqs));
  }

  /** heads.accept after a restore, once the app checked the heads against those it last saw. */
  public static Map<String, Object> headsAccept (CircleLog log) {
    Map<String, Object> b = headsMin(log);
    Map<String, Object> body = Dcbor.map(b.get("body"), "body");
    return change(log, "release", "heads.accept", "heads.accept", body);
  }

  /**
   * contours.set: every contour's flags as they are now (at the genesis and after every contour change), and its kind
   * when it has one (a job, a hobby, personal life: ticks.part_kind; what Suslik proposes for it, and how much of its
   * facts each level lets go). A contour without one is signed without the key.
   */
  public static Map<String, Object> contoursSet (CircleLog log, List<Map<String, Object>> contours) {
    List<Object> l = new ArrayList<>();
    for (Map<String, Object> c : contours) {
      Map<String, Object> row = m("id", c.get("id"), "version", c.get("version"), "never_out", Boolean.TRUE.equals(c.get("never_out")),
        "quotable_ok", Boolean.TRUE.equals(c.get("quotable_ok")), "separate_storage", Boolean.TRUE.equals(c.get("separate_storage")),
        "deleted", Boolean.TRUE.equals(c.get("deleted")));
      if (c.get("kind") instanceof String) row.put("kind", c.get("kind"));
      l.add(row);
    }
    return change(log, "release", "contours.set", "contours", m("contours", l));
  }

  /** statement.mark: who may receive a statement (its salted content hash), with its contours. */
  public static Map<String, Object> statementMark (CircleLog log, String statement, String sha, List<String> contours, List<String> circles, List<String> people) {
    return change(log, "release", "statement.mark", "statement:" + statement,
      m("sha", sha, "contours", new ArrayList<Object>(contours), "receivers", m("circles", new ArrayList<Object>(circles), "people", new ArrayList<Object>(people))));
  }

  /** quote.mark: a graph fact he read and marked, bound to sha256 of its text. */
  public static Map<String, Object> quoteMark (CircleLog log, String edgeKey, String factText, List<String> contours, List<String> circles, List<String> people) {
    return change(log, "release", "quote.mark", "quote:" + edgeKey,
      m("key", edgeKey, "sha256", AskCard.textSha(factText), "contours", new ArrayList<Object>(contours),
        "receivers", m("circles", new ArrayList<Object>(circles), "people", new ArrayList<Object>(people))));
  }

  // ------------------------------------------------------------------------------------------ askers

  /** An invite: the asker id and the 128-bit token the app keeps (never the server), and its signed leaf. */
  public static final class Invite {
    public final String asker;
    public final byte[] token;
    public final Map<String, Object> leaf;

    Invite (String asker, byte[] token, Map<String, Object> leaf) {
      this.asker = asker;
      this.token = token;
      this.leaf = leaf;
    }

    /**
     * https://&lt;host&gt;/#i=&lt;asker&gt;&amp;t=&lt;token&gt;&amp;f=&lt;fingerprint&gt;[&amp;n=&lt;name&gt;]: the fragment
     * never reaches a server. The owner's [name] is the link's word only, outside the signed asker.invite: changing it
     * re-signs nothing.
     */
    public String link (String host, String fingerprint, String name) {
      return inviteLink(host, asker, token, fingerprint, name);
    }
  }

  /** The invite link; {@code n} (InviteName.field: cleaned, base64url) only when the cleaned [name] is not empty. */
  public static String inviteLink (String host, String asker, byte[] token, String fingerprint, String name) {
    return withName("https://" + host + "/#i=" + asker + "&t=" + Proto.b64u(token) + "&f=" + fingerprint, name);
  }

  /** An invite link with its name field for [name] in place of any it had (none when the cleaned name is empty). */
  public static String withName (String link, String name) {
    int at = link.indexOf("&n=");
    String base = at < 0 ? link : link.substring(0, at);
    String n = InviteName.field(name);
    return n == null ? base : base + "&n=" + n;
  }

  /**
   * asker.invite for [person]: a fresh token and expiry, under the person's live asker id when there is one (a
   * re-invite: desk-core's fold replaces that asker's token, so the old link stops working while its devices and
   * suspension stay; it refuses a second live asker, 422 person_has_asker). Only a first invite mints an id.
   */
  public static Invite invite (CircleLog log, String person, long expiresAtMs) {
    String asker = null;
    for (CircleLog.Asker a : log.askersOf(person)) if (!a.revoked) asker = a.id;
    if (asker == null) asker = newId("as_");
    byte[] token = Proto.random(16);
    Map<String, Object> leaf = change(log, "askers", "asker.invite", asker,
      m("asker", asker, "person", person, "token_sha256", Proto.hx(token), "expires_at", expiresAtMs, "fingerprint", log.pinned));
    return new Invite(asker, token, leaf);
  }

  /** Commit before reveal: asker.pending records the credential's hash before any nonce exists. */
  public static Map<String, Object> pending (CircleLog log, String asker, String credSha) {
    return change(log, "askers", "asker.pending", asker, m("asker", asker, "cred_sha256", credSha));
  }

  /** The 64-bit nonce, picked only after asker.pending is signed; its leaf follows pending in the same chain. */
  public static Map<String, Object> nonce (CircleLog log, String asker, String credSha, String nonce, long tsMs, long versionAfterPending) {
    return Proto.changeLeaf("askers", "asker.nonce", asker, versionAfterPending,
      m("asker", asker, "cred_sha256", credSha, "nonce", nonce, "ts", tsMs));
  }

  public static Map<String, Object> confirm (CircleLog log, String asker, String credSha) {
    return change(log, "askers", "asker.confirm", asker, m("asker", asker, "cred_sha256", credSha));
  }

  /** Suspend [asker] ([on]) or lift it: it still asks, but its answers wait (PROTOCOL.md §8.4). */
  public static Map<String, Object> suspend (CircleLog log, String asker, boolean on) {
    return change(log, "askers", "asker.suspend", asker, m("asker", asker, "on", on));
  }

  /** Revoke one device ([credSha]) or, null, every device and the invite. */
  public static Map<String, Object> revoke (CircleLog log, String asker, String credSha) {
    return change(log, "askers", "asker.revoke", asker, m("asker", asker, "cred_sha256", credSha));
  }

  // ------------------------------------------------------------------------------------------ text leaves

  /**
   * The op for a decision's [leaves], by how many cards they decide (their decision.sender leaves): one is asks.decide1;
   * a batch is asks.decide and must carry no change leaf and no owner-written body (the servers refuse both under it).
   */
  public static String decideOp (List<Map<String, Object>> leaves) {
    checkPages(leaves);
    int cards = 0;
    for (Map<String, Object> leaf : leaves) if ("decision.sender".equals(leaf.get("t"))) cards++;
    if (cards == 0) throw new ProtoException("a decision decides at least one card");
    if (cards == 1) return DECIDE1;
    if (!batchable(leaves)) throw new ProtoException("a batch carries plain sends only: no change leaf, no owner body");
    return DECIDE;
  }

  /** The keys of a decision's page leaf, no more and no fewer (PROTOCOL.md §3; the senders, the gate and the page refuse any other). */
  public static final java.util.Set<String> PAGE_KEYS = java.util.Collections.unmodifiableSet(new java.util.HashSet<>(
    java.util.Arrays.asList("t", "salt", "ask", "ask_sha256", "body_sha256", "to", "heads_approvers")));

  /**
   * Before signing: every page leaf has exactly [PAGE_KEYS], and every sender leaf names a page leaf of the same write
   * (page_leaf) about its own ask, with the same ask_sha256. A page leaf naming another card is refused.
   */
  public static void checkPages (List<Map<String, Object>> leaves) {
    Map<String, Map<String, Object>> pages = new java.util.HashMap<>();
    for (Map<String, Object> leaf : leaves) {
      if (!"decision.page".equals(leaf.get("t"))) continue;
      if (!leaf.keySet().equals(PAGE_KEYS)) throw new ProtoException("a decision page leaf has exactly " + PAGE_KEYS + ", not " + leaf.keySet());
      if (!(leaf.get("ask") instanceof String)) throw new ProtoException("a decision page leaf names its ask");
      pages.put(Proto.hex(Proto.leafHash(leaf)), leaf);
    }
    for (Map<String, Object> leaf : leaves) {
      if (!"decision.sender".equals(leaf.get("t"))) continue;
      Map<String, Object> page = pages.get(leaf.get("page_leaf"));
      if (page == null) throw new ProtoException("a decision's sender leaf names a page leaf of its own write");
      if (!page.get("ask").equals(leaf.get("ask")) || !java.util.Objects.equals(page.get("ask_sha256"), leaf.get("ask_sha256")))
        throw new ProtoException("a decision's page leaf is about another ask");
    }
  }

  /**
   * Whether [leaves] may go under asks.decide: decision leaves only, none of them an owner-written body (nor the
   * `check` or `second` an older app put beside one).
   */
  public static boolean batchable (List<Map<String, Object>> leaves) {
    for (Map<String, Object> leaf : leaves) {
      Object t = leaf.get("t");
      if (!"decision.page".equals(t) && !"decision.sender".equals(t)) return false;
      if ("owner".equals(leaf.get("kind")) || leaf.containsKey("body") || leaf.containsKey("check") || leaf.containsKey("second")) return false;
    }
    return true;
  }

  /** {t: "text", salt, sha256}: an owner signature over one text that is no record (op preview). */
  public static Map<String, Object> textLeaf (String sha256) {
    Proto.unhex32(sha256);
    return m("t", "text", "salt", Proto.salt(), "sha256", sha256);
  }

  /** The canonical ask of a preview ("What would Dana get for…?"). */
  public static Map<String, Object> previewAsk (String text, String lang, String tz) {
    return m("text", java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC), "owner_only", false, "lang", lang, "tz", tz);
  }

  // ------------------------------------------------------------------------------------------ the policy in the app's own words

  /** A policy's intents as the app renders them (§15.2): "When I'm free: Free or busy, by day", one line each. */
  public static List<String> policyLines (Map<String, Object> policy, CircleWords w) {
    List<String> out = new ArrayList<>();
    for (Map.Entry<String, String> e : intents(policy).entrySet()) out.add(w.intent(e.getKey()) + ": " + w.precision(e.getValue()));
    return out;
  }

  /** A policy's intent → precision map ({intent: precision}; "none" left out). */
  public static Map<String, String> intents (Map<String, Object> policy) {
    Map<String, String> out = new LinkedHashMap<>();
    if (policy == null || !(policy.get("intents") instanceof Map)) return out;
    for (Map.Entry<String, Object> e : Dcbor.map(policy.get("intents"), "intents").entrySet()) {
      if (e.getValue() instanceof String && !"none".equals(e.getValue())) out.put(e.getKey(), (String) e.getValue());
    }
    return out;
  }

  @SuppressWarnings("unchecked")
  public static List<String> contours (Map<String, Object> policy) {
    if (policy == null || !(policy.get("contours") instanceof List)) return Collections.emptyList();
    List<String> out = new ArrayList<>();
    for (Object o : (List<Object>) policy.get("contours")) if (o instanceof String) out.add((String) o);
    return out;
  }

  /**
   * A person's device row, from one place: its title is the answer's device.passkey ("Passkey · added 11 Dec", the
   * phone's day form, its year only when not this year), or without that word the device's state line; its detail is
   * the state line (when the title is not it) and then the key's fingerprint. The fingerprint is never in the title:
   * a device item has no kind yet and an iCloud Keychain passkey's AAGUID is all zero, so the date says which it is.
   * [passkeyWord] the answer's words' device.passkey (null: not sent); [registeredAtMs] 0 when unknown.
   */
  public static String[] deviceRow (String passkeyWord, String stateLine, String credSha256, long registeredAtMs, long nowSeconds, me.jagajaga.suslik.core.When.Style style) {
    String title = null;
    if (passkeyWord != null && registeredAtMs > 0) title = passkeyWord.replace("{date}", me.jagajaga.suslik.core.When.day(registeredAtMs / 1000, nowSeconds, style));
    String fingerprint = fingerprint(credSha256);
    List<String> detail = new ArrayList<>();
    if (title != null && stateLine != null && !stateLine.isEmpty()) detail.add(stateLine);
    if (!fingerprint.isEmpty()) detail.add(fingerprint);
    if (title == null) title = stateLine == null ? "" : stateLine;
    return new String[] {title, String.join("\n", detail)};
  }

  /** A key's fingerprint as shown: the first 16 hex digits of its sha256, in groups of four. */
  public static String fingerprint (String credSha256) {
    if (credSha256 == null) return "";
    String h = credSha256.length() > 16 ? credSha256.substring(0, 16) : credSha256;
    StringBuilder b = new StringBuilder();
    for (int i = 0; i < h.length(); i += 4) {
      if (b.length() > 0) b.append('\u00a0');
      b.append(h, i, Math.min(h.length(), i + 4));
    }
    return b.toString();
  }

  /** A widening's diff on its card, in the app's words: widen.intent / widen.contour. */
  public static String widenLine (Map<String, Object> widen, CircleWords w, String person, String contourName) {
    if (widen == null) return null;
    if (widen.get("contour") instanceof String) return w.get("widen.contour", "person", person, "contour", contourName);
    return w.get("widen.intent", "person", person, "intent", w.intent(AskCard.str(widen, "intent")),
      "precision", w.precision(AskCard.str(widen, "precision")), "was", w.precision(AskCard.str(widen, "was")));
  }

  /**
   * A decided answer's line (an item's `decided` {state, slot_at, line}): desk-core's words, with the time it goes at
   * once the gate has said ({time} in them, or after them). Until then slot_at is null and no time is shown, never one
   * made up here, and never words with a hole in them.
   */
  public static String decidedLine (Map<String, Object> decided) {
    Object slot = decided.get("slot_at");
    return slot instanceof Long ? filled(AskCard.str(decided, "line"), "time", me.jagajaga.suslik.core.When.when((Long) slot / 1000)) : filled(AskCard.str(decided, "line"));
  }

  private static final java.util.regex.Pattern HOLE = java.util.regex.Pattern.compile("\\{[A-Za-z0-9_]+\\}");

  /**
   * A word or line of the server's as it is shown: its {placeholders} filled from [kv] (name, value, …). Null when it is
   * blank or one is left: the control or line is left out, and words with a hole in them never reach the screen.
   */
  public static String filled (String line, String... kv) {
    if (line == null || line.trim().isEmpty()) return null;
    Map<String, String> with = new LinkedHashMap<>();
    for (int i = 0; i + 1 < kv.length; i += 2) if (kv[i + 1] != null) with.put(kv[i], kv[i + 1]);
    // one pass: a name that itself reads "{date}" is a name, not a hole
    java.util.regex.Matcher m = HOLE.matcher(line);
    StringBuffer out = new StringBuffer();
    while (m.find()) {
      String k = m.group().substring(1, m.group().length() - 1);
      if (!with.containsKey(k)) return null;
      m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(with.get(k)));
    }
    return m.appendTail(out).toString();
  }

  /** Whether an answer of [intent] is made from what a contour holds: where he is (his trips) and what he said (quotes). */
  public static boolean needsContours (String intent) {
    return "whereabouts".equals(intent) || AskCard.QUOTE_INTENTS.contains(intent);
  }

  /** A precision that tells his travel, which is known from trips only. */
  public static boolean needsTrips (String precision) {
    return precision.contains("travel");
  }

  /** What of a preset's [policy] works without any contour, or null when nothing does or it is about contours. */
  public static JSONObject withoutContours (JSONObject policy) {
    JSONArray cs = policy.optJSONArray("contours");
    JSONObject intents = policy.optJSONObject("intents");
    if (cs != null && cs.length() > 0 || intents == null) return null;
    try {
      JSONObject left = new JSONObject();
      for (java.util.Iterator<String> i = intents.keys(); i.hasNext(); ) {
        String id = i.next(), precision = intents.optString(id);
        if (!needsContours(id) && !needsTrips(precision) && !"none".equals(precision)) left.put(id, precision);
      }
      return left.length() == 0 ? null : new JSONObject(policy.toString()).put("intents", left).put("quotes_auto", false);
    } catch (JSONException e) {
      return null;
    }
  }

  /**
   * What the server did not take of a decision it answered 200 ({results: [{ask, state, code}]}): each ask whose state is
   * anything but `queued`, with that state. Its card and his own text stay, and he is told.
   */
  public static Map<String, String> unsent (String json) {
    Map<String, String> out = new LinkedHashMap<>();
    try {
      org.json.JSONArray a = new org.json.JSONObject(json).optJSONArray("results");
      for (int i = 0; a != null && i < a.length(); i++) {
        org.json.JSONObject r = a.optJSONObject(i);
        if (r != null && !"queued".equals(r.optString("state"))) out.put(r.optString("ask"), r.optString("state"));
      }
    } catch (Exception e) {
      // an answer that says nothing of any ask: the page reads the cards again anyway
    }
    return out;
  }

  /** Undo is there until the answer has gone (queued, or held while its asker is suspended), whatever is known of when. */
  public static boolean undoable (Map<String, Object> decided) {
    return "queued".equals(decided.get("state")) || "suspended".equals(decided.get("state"));
  }

  /**
   * Whether [e] refuses a signed write, so it is over: a 4xx, except 401 (his sign-in ended, not the write), 408 and 429
   * (later) and the 409 of a first try still running there. No answer, a 5xx or anything else refuses nothing: the write
   * is kept and tried again.
   */
  public static boolean refuses (me.jagajaga.suslik.core.GatewayError e) {
    return e != null && e.status >= 400 && e.status < 500 && e.status != 401 && e.status != 429 && !unreachable(e.status, e.message);
  }

  /**
   * Whether [e] says the server has not taken the write: it never left the phone (no address, no connection), or was
   * turned away unread (401, 429). Any other failure leaves that open.
   */
  static boolean notReached (me.jagajaga.suslik.core.GatewayError e) {
    if (e == null) return false;
    String m = e.message.toLowerCase(java.util.Locale.ROOT);
    return e.status == 401 || e.status == 429 || e.status == 0 && (m.contains("unable to resolve host") || m.contains("failed to connect"));
  }

  /** Lost connection (not a refusal): the write stays queued. */
  public static boolean unreachable (int code, String body) {
    return me.jagajaga.suslik.core.ContoursQueue.unreachable(code, body);
  }
}
