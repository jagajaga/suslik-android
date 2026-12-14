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

  @Test public void approverChangesAreSignedAtSend () {
    for (String op : new String[] { "approver.add", "approver.revoke", "component.add", "recovery.rotate", "recovery.cancel" })
      assertTrue(op, Circles.signedAtSend(op));
    for (String op : new String[] { "decide", "narrow", "asker.revoke", "asker.invite", "stop.all", "contours.set", "approvers", "" })
      assertFalse(op, Circles.signedAtSend(op));
    assertFalse(Circles.signedAtSend(null));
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
    for (String op : Arrays.asList("stop.all", "asker.revoke", "asker.suspend")) assertTrue(op, Circles.suspendedMaySign(op, Collections.singletonList(leaf(op))));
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
