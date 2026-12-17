/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static me.jagajaga.suslik.core.circles.CirclesVectorsTest.l;
import static me.jagajaga.suslik.core.circles.CirclesVectorsTest.m;
import static me.jagajaga.suslik.core.circles.CirclesVectorsTest.s;
import static me.jagajaga.suslik.core.circles.CirclesVectorsTest.vec;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * The approvers chain's rules as every chain reader applies them (jagajaga/suslik frontdesk/vectors/approvers-fold.json):
 * the genesis and the records of every step a writer accepted, replayed by the app's own {@link Chains#verify}. Each
 * step's record is taken on replay exactly when the vector says (`on_replay`), and the settled state after each step
 * (each approver's state, when it was added, revoked or provisional until, its key's validity, every pending
 * revocation and rotation, the recovery and audit key in force, whom a new one is wrapped for) is the vector's.
 */
// feature: approvers.manage
public class ApproversFoldTest {
  @Test public void theAppReplaysEveryStepAsTheFoldSays () throws Exception {
    Map<String, Object> v = vec("approvers-fold.json");
    byte[] genesis = Proto.unhex(s(v.get("genesis_hex")));
    Map<String, String> label = new HashMap<>();
    for (Map.Entry<String, Object> e : m(v.get("names")).entrySet()) label.put(s(e.getValue()), e.getKey());
    Map<String, Object> published = m(v.get("published"));
    Chains.Published pub = c -> (String) published.get(c);
    Map<String, List<byte[]>> accepted = new HashMap<>();
    List<String> wrong = new ArrayList<>();
    List<Object> steps = l(v.get("steps"));
    assertTrue("the fold has its steps", steps.size() > 100);
    int taken = 0, refused = 0;
    for (int i = 0; i < steps.size(); i++) {
      Map<String, Object> step = m(steps.get(i));
      String what = i + " (" + step.get("what") + ")";
      Map<String, List<byte[]>> with = new HashMap<>();
      for (Map.Entry<String, List<byte[]>> e : accepted.entrySet()) with.put(e.getKey(), new ArrayList<>(e.getValue()));
      with.computeIfAbsent(s(step.get("chain")), k -> new ArrayList<>()).add(Proto.unhex(s(step.get("record_hex"))));
      boolean took;
      String why = "";
      try {
        Chains.verify(genesis, with, pub);
        took = true;
      } catch (Chains.ChainException e) {
        took = false;
        why = ": " + e.getMessage();
      }
      if (took) taken++;
      else refused++;
      if (took != (Boolean) step.get("on_replay")) wrong.add(what + ": on replay the vector says " + step.get("on_replay") + ", the app " + took + why);
      // a writer that refused it never put it on the chain: the next step follows the last accepted one
      if ("accepted".equals(step.get("verdict"))) accepted = with;
      Chains.State st = Chains.verify(genesis, accepted, pub);
      long now = (Long) step.get("now_ms");
      Chains.settleRotations(st, now);
      Map<String, Object> want = m(step.get("state")), got = view(st, now, label);
      for (String k : want.keySet()) {
        if (!java.util.Objects.equals(want.get(k), got.get(k))) {
          wrong.add(what + ": " + k + " is " + got.get(k) + ", the vector says " + want.get(k));
        }
      }
      if (!want.keySet().equals(got.keySet())) wrong.add(what + ": the state names " + got.keySet() + ", the vector " + want.keySet());
    }
    assertEquals("every step as the fold says", "", String.join("\n", wrong));
    assertTrue("records taken and refused on replay both", taken > 50 && refused > 10);
  }

  // a recovery's removal falls due by the clock: the phone it names approves nothing from then on, with no later record
  // and no answer from the server to say so
  @Test public void aRemovalThatFellDueEndsTheApprover () throws Exception {
    Map<String, Object> v = vec("approvers-fold.json");
    byte[] genesis = Proto.unhex(s(v.get("genesis_hex")));
    Map<String, Object> published = m(v.get("published"));
    Map<String, List<byte[]>> accepted = new HashMap<>();
    int due = 0;
    for (Object o : l(v.get("steps"))) {
      Map<String, Object> step = m(o);
      if (!"accepted".equals(step.get("verdict"))) continue;
      accepted.computeIfAbsent(s(step.get("chain")), k -> new ArrayList<>()).add(Proto.unhex(s(step.get("record_hex"))));
      Chains.State st = Chains.verify(genesis, accepted, c -> (String) published.get(c));
      for (Chains.Revocation r : st.pendingRevocations) {
        if (r.cancelled != null || r.settled || st.approvers.get(r.target).revoked()) continue;
        due++;
        assertNotEquals("not before it is due", CircleLog.DeviceState.REVOKED, CircleLog.deviceState(st, r.target, r.effectiveMs - 1));
        assertEquals("from then on", CircleLog.DeviceState.REVOKED, CircleLog.deviceState(st, r.target, r.effectiveMs));
      }
    }
    assertTrue("the fold has such removals", due > 0);
  }

  /** The settled state at [now], as approvers-fold.json names it (frontdesk/release_vectors.py approvers_view). */
  static Map<String, Object> view (Chains.State st, long now, Map<String, String> label) {
    Map<String, Object> approvers = new LinkedHashMap<>();
    for (Chains.Approver a : st.approvers.values()) {
      String state = a.revoked() ? "revoked" : st.suspended(a.key, -1) ? "suspended" : st.provisional(a.key, now) ? "provisional" : "valid";
      Map<String, Object> kv = new LinkedHashMap<>();
      kv.put("decision", st.keyValid(a.key, -1));
      kv.put("narrowing", st.keyValid(a.key, -1, true));
      Map<String, Object> o = new LinkedHashMap<>();
      o.put("kind", a.kind);
      o.put("state", state);
      o.put("added", a.added);
      o.put("added_ms", a.addedMs);
      o.put("revoked_at", a.revoked() ? a.revokedAt : null);
      o.put("provisional_until", a.provisionalUntil);
      o.put("last_revoke_ms", a.lastRevokeMs);
      o.put("key_valid", kv);
      approvers.put(name(label, a.key), o);
    }
    List<Object> revocations = new ArrayList<>();
    for (Chains.Revocation r : st.pendingRevocations) {
      Map<String, Object> o = new LinkedHashMap<>();
      o.put("seq", r.seq);
      o.put("target", name(label, r.target));
      o.put("by", name(label, r.by));
      o.put("effective_ms", r.effectiveMs);
      o.put("cancelled", r.cancelled);
      o.put("settled", r.settled);
      revocations.add(o);
    }
    List<Object> rotations = new ArrayList<>();
    for (Chains.Rotation r : st.pendingRotations) {
      Map<String, Object> o = new LinkedHashMap<>();
      o.put("seq", r.seq);
      o.put("old", name(label, r.old));
      o.put("new", name(label, r.newKey));
      o.put("effective_ms", r.effectiveMs);
      o.put("cancelled", r.cancelled);
      o.put("settled", r.settled);
      rotations.add(o);
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("approvers", approvers);
    out.put("pending_revocations", revocations);
    out.put("pending_rotations", rotations);
    out.put("recovery_pub", st.effectiveRecoveryPub(now));
    out.put("audit_sha256", Proto.hx(Proto.unb64u(st.effectiveAuditPub(now))));
    // whom a removal and a rotation would wrap a new audit key for, in this state
    Map<String, Object> wraps = new LinkedHashMap<>();
    for (String op : new String[] {"approver.revoke", "recovery.rotate"}) {
      java.util.TreeSet<String> to = new java.util.TreeSet<>();
      for (String k : st.wrapDevices(op, Collections.singletonMap("key", null), st.recoveryApprover().key, now)) to.add(name(label, k));
      wraps.put(op, new ArrayList<Object>(to));
    }
    out.put("wraps", wraps);
    out.put("revocation_recovery_pub", st.wrapRecovery("approver.revoke", Collections.emptyMap(), now).get(0));
    return out;
  }

  static String name (Map<String, String> label, String key) {
    String n = label.get(key);
    return n == null ? key : n;
  }
}
