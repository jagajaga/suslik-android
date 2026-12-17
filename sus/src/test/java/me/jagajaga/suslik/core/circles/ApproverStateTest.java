/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */

package me.jagajaga.suslik.core.circles;

import me.jagajaga.suslik.core.GatewayError;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The approving devices as GET /v1/approvers gives them (active, provisional, suspended, revoked; provisional_until;
 * revocations), what a suspended device may still sign, and the "clock" refusal said as how far off this device is.
 */
// feature: approvers.manage
public class ApproverStateTest {
  static final String AHEAD = "{minutes} ahead", BEHIND = "{minutes} behind";

  static Map<String, Object> leaf (String chain, String op) {
    Map<String, Object> l = new java.util.LinkedHashMap<>();
    l.put("t", "change");
    l.put("chain", chain);
    l.put("op", op);
    return l;
  }

  @Test public void approverChangesAreSignedAtSend () {
    for (String op : new String[] { "approver.add", "approver.revoke", "component.add", "recovery.rotate", "recovery.cancel" })
      assertTrue(op, Circles.signedAtSend(op, java.util.Collections.emptyList()));
    for (String op : new String[] { "decide", "narrow", "asker.revoke", "asker.invite", "stop.all", "contours.set", "approvers", "" })
      assertFalse(op, Circles.signedAtSend(op, java.util.Collections.singletonList(leaf("release", op))));
    assertFalse(Circles.signedAtSend(null, null));
    // whatever the envelope's op: a leaf on the approvers chain, or a leaf with an approver op on another chain
    assertTrue("a leaf on the approvers chain", Circles.signedAtSend("change", java.util.Arrays.asList(leaf("release", "contours.set"), leaf("approvers", "threshold.set"))));
    assertTrue("a leaf whose op is one", Circles.signedAtSend("change", java.util.Collections.singletonList(leaf("changes", "component.add"))));
  }

  static String body (String envOp, String... chainOps) throws Exception {
    org.json.JSONArray ls = new org.json.JSONArray();
    for (int i = 0; i + 1 < chainOps.length; i += 2)
      ls.put(new org.json.JSONObject().put("leaf", new org.json.JSONObject().put("t", "change").put("chain", chainOps[i]).put("op", chainOps[i + 1])).put("index", i / 2));
    return new org.json.JSONObject().put("env", new org.json.JSONObject().put("op", envOp).put("ts", 1L)).put("leaves", ls).put("sig", "x").toString();
  }

  @Test public void onlyTheRefusalOfAKeyThatApprovesNothingIsOne () {
    assertTrue(Circles.notApprover(GatewayError.of(403, "{\"error\": \"not signed by a valid approver\", \"code\": \"not_approver\"}")));
    assertFalse("suspended has its own words", Circles.notApprover(GatewayError.of(403, "{\"error\": \"x\", \"code\": \"suspended\"}")));
    assertTrue("of an approver change", Circles.notApprover(GatewayError.of(422, "{\"error\": \"x\", \"code\": \"not_approver\"}")));
    assertFalse(Circles.notApprover(null));
  }

  @Test public void theQueueKeepsNoApproverChange () throws Exception {
    Circles.Write revoke = new Circles.Write("DELETE", "/approvers/k1", body("approver.revoke", "approvers", "approver.revoke"), "k1", "");
    Circles.Write cancel = new Circles.Write("POST", "/recovery/cancel", body("recovery.cancel", "approvers", "recovery.cancel"), "recovery", "");
    Circles.Write byLeaf = new Circles.Write("POST", "/x", body("change", "release", "contours.set", "approvers", "threshold.set"), "x", "");
    Circles.Write byLeafOp = new Circles.Write("POST", "/x", body("change", "changes", "component.add"), "x", "");
    Circles.Write byEnv = new Circles.Write("POST", "/components", body("component.add"), "c", "");
    Circles.Write decide = new Circles.Write("POST", "/decisions", body("decide", "asks", "decide"), "as_1", "");
    Circles.Write deny = new Circles.Write("POST", "/deny", null, "as_2", "");
    Circles.Write junk = new Circles.Write("POST", "/y", "not json", "as_3", "");
    for (Circles.Write w : new Circles.Write[] { revoke, cancel, byLeaf, byLeafOp, byEnv }) assertTrue(w.path, w.approverChange());
    for (Circles.Write w : new Circles.Write[] { decide, deny, junk }) assertFalse(w.path, w.approverChange());
    OutboxTest.Phone phone = new OutboxTest.Phone();
    Outbox q = phone.open();
    for (Circles.Write w : new Circles.Write[] { revoke, cancel, byLeaf, byLeafOp }) assertFalse("never queued: " + w.path, q.add(w));
    assertTrue(q.add(decide));
    assertEquals(1, q.items().size());
  }

  @Test public void anOldQueuesApproverChangesAreDropped () throws Exception {
    // a queue an older version saved, approver changes among the rest
    org.json.JSONArray saved = new org.json.JSONArray();
    String[][] rows = { { "/decisions", body("decide", "asks", "decide") }, { "/approvers/k1", body("approver.revoke", "approvers", "approver.revoke") },
      { "/narrow", body("narrow", "asks", "narrow") }, { "/recovery/cancel", body("recovery.cancel", "approvers", "recovery.cancel") } };
    for (String[] r : rows) saved.put(new org.json.JSONObject().put("method", "POST").put("path", r[0]).put("body", r[1]).put("about", "a")
      .put("direct", false).put("needsServer", false).put("idem", "i" + r[0]));
    OutboxTest.Phone phone = new OutboxTest.Phone();
    phone.file = saved.toString();
    Outbox q = phone.open();
    assertEquals("the rest kept, in order", java.util.Arrays.asList("/decisions", "/narrow"), paths(q.items()));
    assertEquals("two dropped, and said", 2, q.takeDropped());
    assertEquals("nothing left to drop", 0, phone.open().takeDropped());
    assertFalse(phone.file.contains("approver.revoke"));
  }

  static List<String> paths (List<Circles.Write> ws) {
    List<String> out = new java.util.ArrayList<>();
    for (Circles.Write w : ws) out.add(w.path);
    return out;
  }

  // an enrolled phone opened with no network: its kept log gives the list and the state; only a phone that never pinned
  // a genesis is "set up circles first", and a log not known yet is no banner at all
  @Test public void anEnrolledPhoneOpenedOfflineShowsItsKeptList () throws Exception {
    DemoCircles.setState("ready");
    String fp = DemoCircles.fingerprint();
    CircleLog online = new CircleLog(fp);
    online.merge(AsksFlowTest.get(Circles.LOGS));
    CircleLog kept = CircleLog.fromJson(new JSONObject(online.toJson().toString())); // the phone's copy, read offline
    String me = Proto.keyId(DemoCircles.devicePub());
    long now = System.currentTimeMillis();
    assertEquals(CircleLog.DeviceState.APPROVER, Circles.deviceState(fp, kept, me, now));
    List<String> rows = new java.util.ArrayList<>();
    for (Chains.Approver a : kept.state().approvers.values()) if (!a.revoked()) rows.add(a.kind + (a.key.equals(me) ? " (this phone)" : ""));
    assertEquals(Arrays.asList("hardware (this phone)", "recovery"), rows.stream().sorted().collect(java.util.stream.Collectors.toList()));
    // nothing kept and nothing fetched: not known yet, never the setup line
    assertEquals(CircleLog.DeviceState.UNKNOWN, Circles.deviceState(fp, new CircleLog(fp), me, now));
    assertEquals(CircleLog.DeviceState.UNKNOWN, Circles.deviceState(fp, null, me, now));
    assertEquals(CircleLog.DeviceState.NO_GENESIS, Circles.deviceState(null, kept, me, now));
    assertEquals("another phone's key", CircleLog.DeviceState.NOT_APPROVER, Circles.deviceState(fp, kept, "k_someone_else", now));
  }

  @Test public void aClockRefusalSaysHowFarOffThisDeviceIs () {
    GatewayError e = GatewayError.of(422, "{\"error\": \"signed more than 10 minutes from the server's clock: check this device's time, then sign again\", \"code\": \"clock\", \"server_time\": 1795620000000}");
    assertEquals("clock", e.code);
    assertEquals(1795620000000L, e.serverTime);
    assertEquals(0L, GatewayError.of(422, "{\"error\": \"x\", \"code\": \"clock\"}").serverTime);
    long server = e.serverTime;
    assertEquals("12 ahead", Circles.clockLine(server, server + 12 * 60000L + 20000, AHEAD, BEHIND));
    assertEquals("13 ahead", Circles.clockLine(server, server + 12 * 60000L + 31000, AHEAD, BEHIND));
    assertEquals("47 behind", Circles.clockLine(server, server - 47 * 60000L, AHEAD, BEHIND));
    assertEquals("at least a minute", "1 behind", Circles.clockLine(server, server - 10000, AHEAD, BEHIND));
    assertEquals("1 ahead", Circles.clockLine(server, server, AHEAD, BEHIND));
    assertNull("no server time, no claim", Circles.clockLine(0, server, AHEAD, BEHIND));
    CircleWords ru = CircleWords.of("ru");
    assertEquals("Часы этого устройства спешат на 12 мин. Включите автоматическое время и подпишите ещё раз.",
      Circles.clockLine(server, server + 12 * 60000L, ru.get("clock.ahead"), ru.get("clock.behind")));
  }

  @Test public void provisionalAndSuspendedDevicesAndUntilWhen () throws Exception {
    JSONObject a = new JSONObject()
      .put("approvers", new JSONArray()
        .put(new JSONObject().put("key", "k_phone").put("state", "active").put("provisional_until", JSONObject.NULL))
        .put(new JSONObject().put("key", "k_tablet").put("state", "provisional").put("provisional_until", 1795880000000L))
        .put(new JSONObject().put("key", "k_old").put("state", "suspended").put("provisional_until", JSONObject.NULL)))
      .put("revocations", new JSONArray()
        .put(new JSONObject().put("seq", 9).put("key", "k_other").put("effective_at", 1795990000000L))
        .put(new JSONObject().put("seq", 8).put("key", "k_old").put("effective_at", 1795700000000L)));
    assertEquals("active", Circles.approverState(a, "k_phone").state);
    assertEquals(0L, Circles.approverState(a, "k_phone").until);
    assertEquals("provisional", Circles.approverState(a, "k_tablet").state);
    assertEquals(1795880000000L, Circles.approverState(a, "k_tablet").until);
    assertEquals("suspended", Circles.approverState(a, "k_old").state);
    assertEquals("its own revocation's effective_at", 1795700000000L, Circles.approverState(a, "k_old").until);
    assertNull(Circles.approverState(a, "k_unknown"));
    assertNull(Circles.approverState(new JSONObject(), "k_phone"));
  }

  static Map<String, Object> leaf (String op) {
    Map<String, Object> l = new LinkedHashMap<>();
    l.put("t", "change");
    l.put("op", op);
    return l;
  }

  @Test public void aSuspendedDeviceSignsOnlyStopRevokeAndSuspend () {
    Map<String, Object> suspend = Proto.changeLeaf("askers", "asker.suspend", "as_1", 0, DemoCircles.m("asker", "as_1", "on", true)),
      lift = Proto.changeLeaf("askers", "asker.suspend", "as_1", 0, DemoCircles.m("asker", "as_1", "on", false));
    assertTrue(Circles.suspendedMaySign("stop.all", Collections.singletonList(Proto.changeLeaf("release", "stop.all", "stop", 0, DemoCircles.m("on", true)))));
    assertTrue(Circles.suspendedMaySign("asker.revoke", Collections.singletonList(Proto.changeLeaf("askers", "asker.revoke", "as_1", 0, DemoCircles.m("asker", "as_1", "cred_sha256", null)))));
    assertTrue(Circles.suspendedMaySign("asker.suspend", Collections.singletonList(suspend)));
    assertFalse("lifting a suspension", Circles.suspendedMaySign("asker.suspend", Collections.singletonList(lift)));
    for (String op : Arrays.asList("approver.add", "approver.revoke", "asker.invite", "policy.widen", "trip.confirm", "recovery.cancel"))
      assertFalse(op, Circles.suspendedMaySign(op, Collections.singletonList(leaf(op))));
    assertFalse("another leaf in the envelope", Circles.suspendedMaySign("asker.revoke", Arrays.asList(leaf("asker.revoke"), leaf("asker.invite"))));
    Map<String, Object> decision = new LinkedHashMap<>();
    decision.put("t", "decision");
    assertFalse("a decision", Circles.suspendedMaySign("asker.suspend", Collections.singletonList(decision)));
    List<Map<String, Object>> none = Collections.emptyList();
    assertFalse(Circles.suspendedMaySign("decide", none));
  }

  // the person page's invite button: "Can ask my Suslik" first, then "Re-invite" (a new asker.invite each time)
  @Test public void thePersonPageReinvitesOnceThereWasAnInvite () throws Exception {
    assertEquals("canAsk", Circles.inviteButtonWord(0));
    assertEquals("asker.reinvite", Circles.inviteButtonWord(1));
    assertEquals("asker.reinvite", Circles.inviteButtonWord(3));
    assertEquals("Пригласить заново", DemoCircles.coreWords().getJSONObject("ru").getString(Circles.inviteButtonWord(1)));
    String askers = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("../app/src/main/java/me/jagajaga/suslik/circles/SusAskersController.kt")), java.nio.charset.StandardCharsets.UTF_8);
    assertTrue(askers.contains("w(Circles.inviteButtonWord(invites?.length() ?: 0))?.let { rows += button(R.id.btn_suslikAskerCanAsk,"));
    assertFalse("the button is never Send again", askers.contains("w(\"sendAgain\"))?.let { rows += button(R.id.btn_suslikAskerCanAsk"));
  }
}
