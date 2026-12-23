/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** The demo's front desk between two starts of the app: what was signed is still in its history ({@link DemoCircles#setStorage}). */
// feature: asks.decide
public class DemoWorldTest {
  @Rule public TemporaryFolder dir = new TemporaryFolder();
  private File file;
  private int fresh;

  @Before public void storage () throws Exception {
    file = new File(dir.getRoot(), "world.json");
    start("1");
  }

  @After public void none () {
    DemoCircles.setStorage(null, "", null);
  }

  /** The app starts: nothing is in memory, only the file. */
  private void start (String build) {
    fresh = 0;
    DemoCircles.setStorage(file, build, () -> fresh++);
  }

  private static CircleLog log () throws Exception {
    CircleLog log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    return log;
  }

  /** Signed and sent as the app does it, through the route. */
  private static Object send (CircleLog log, String path, String op, List<Map<String, Object>> leaves) throws Exception {
    return DemoCircles.answer("POST", path, body(log, op, leaves));
  }

  private static String body (CircleLog log, String op, List<Map<String, Object>> leaves) throws Exception {
    Proto.Prepared p = Circles.prepare(log, op, Proto.keyId(DemoCircles.devicePub()), log.maxCounter(Proto.keyId(DemoCircles.devicePub())) + 1, leaves);
    return Circles.body(p.signed(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), p.message))), null);
  }

  private static String history () throws Exception {
    return AsksFlowTest.get(Circles.LOGS).getJSONObject("records").toString();
  }

  @Test public void whatWasSignedIsStillThereAfterARestart () throws Exception {
    CircleLog log = log();
    assertEquals("the first start makes a world", 1, fresh);
    String stop = body(log, "stop.all", Collections.singletonList(Circles.stopAll(log)));
    assertTrue(DemoCircles.answer("POST", Circles.CHANGES, stop) instanceof String);
    String before = history(), asks = AsksFlowTest.get(Circles.ASKS).getJSONArray("cards").toString();
    log.merge(AsksFlowTest.get(Circles.LOGS + "?since=" + log.since()));
    start("1");
    assertEquals(before, history());
    assertTrue("the same cards in the same order", new org.json.JSONArray(asks).similar(AsksFlowTest.get(Circles.ASKS).getJSONArray("cards")));
    assertEquals("what the app kept still belongs to it", 0, fresh);
    assertTrue("the same envelope again is a replay", ((me.jagajaga.suslik.core.SusException) DemoCircles.answer("POST", Circles.CHANGES, stop)).body.contains("\"replay\""));
    // a change signed before the restart, over the log the app kept, is taken after it: no fork, no counter used twice
    assertTrue(send(log, Circles.CHANGES, "lift.stop", Circles.liftStops(log, Collections.singletonList(log.state().latest("release", "stop").hash))) instanceof String);
    log.merge(AsksFlowTest.get(Circles.LOGS + "?since=" + log.since()));
    assertTrue(log.verified());
  }

  @Test public void aWorldThatIsNotThisOnesIsMadeAnew () throws Exception {
    String first = history();
    start("2");
    assertNotEquals("another build", first, history());
    assertEquals(1, fresh);

    JSONObject kept = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
    Files.write(file.toPath(), kept.put("at", System.currentTimeMillis() - DemoCircles.KEPT_MS - 1000).toString().getBytes(StandardCharsets.UTF_8));
    start("2");
    String second = history();
    assertEquals("a day old", 1, fresh);

    Files.write(file.toPath(), "{\"build\":\"2\"".getBytes(StandardCharsets.UTF_8));
    start("2");
    assertNotEquals("a broken copy", second, history());
    assertEquals(1, fresh);
    assertTrue(log().verified());

    java.util.Locale was = java.util.Locale.getDefault();
    try {
      java.util.Locale.setDefault(new java.util.Locale("ru"));
      start("2");
      log();
      assertEquals("another language", 1, fresh);
    } finally {
      java.util.Locale.setDefault(was);
    }
  }

  @Test public void aStateHeOpenedStaysAndOffTakesNothing () throws Exception {
    assertTrue(DemoCircles.setState("suspended"));
    assertEquals("a new world each time", 1, fresh);
    String before = history();
    assertTrue(DemoCircles.setState("off"));
    start("1");
    DemoCircles.setEnabled(true);
    assertEquals(before, history());
    assertEquals(0, fresh);
  }

  @Test public void settingCirclesUpGoesOnWhereItWas () throws Exception {
    DemoCircles.setState("enrol");
    start("1");
    assertEquals("waiting", AsksFlowTest.get(Circles.GENESIS).getString("state"));
    Enrolment.Code code = Enrolment.parse(DemoCircles.enrolQr());
    String agree = Seal.pub(DemoCircles.deviceAgreeSeed());
    Map<String, Object> bundle = Enrolment.bundle(code.secret, DemoCircles.devicePub(), agree, Enrolment.material(1, 1024), DemoCircles.components(), System.currentTimeMillis());
    assertTrue(DemoCircles.answer("POST", Circles.GENESIS, new JSONObject().put("bundle", Dcbor.toJson(bundle))
      .put("agree_pubs", new JSONObject(Enrolment.agreePubs(DemoCircles.devicePub(), agree))).toString()) instanceof String);
    start("1");
    JSONObject s = AsksFlowTest.get(Circles.GENESIS);
    for (int i = 0; i < 3 && !"done".equals(s.getString("state")); i++) s = AsksFlowTest.get(Circles.GENESIS);
    assertEquals("done", s.getString("state"));
    start("1");
    assertEquals(Enrolment.fingerprint(bundle), DemoCircles.fingerprint());
    assertEquals(0, fresh);
  }

  /** The demo's lost tablet: removed at once with the recovery code, so this phone, still an approver, is asked about it. */
  @Test public void theLostTabletIsTheOneTheCodeRemoved () throws Exception {
    assertTrue(DemoCircles.setState("lost"));
    CircleLog log = log();
    long now = System.currentTimeMillis();
    assertEquals(Collections.singletonList(Proto.keyId(DemoCircles.pub("tablet"))), Chains.removedByRecovery(log.state(), now));
    assertEquals(CircleLog.DeviceState.APPROVER, log.deviceState(Proto.keyId(DemoCircles.devicePub()), now));
    assertEquals("the line names it", "Tablet", log.approverName(Proto.keyId(DemoCircles.pub("tablet"))));
  }

  /** A Russian owner's Memory names his contours in Russian: the one not in his list yet too, not the English demo's "Money". */
  @Test public void memorysContourOutsideTheListIsNamedInHisLanguage () throws Exception {
    java.util.Locale was = java.util.Locale.getDefault();
    try {
      for (String[] l : new String[][] {{"en", "Money"}, {"ru", "Деньги"}}) {
        java.util.Locale.setDefault(new java.util.Locale(l[0]));
        start("1");
        org.json.JSONArray cs = DemoCircles.trustCircles().getJSONArray("contours");
        String name = null;
        for (int i = 0; i < cs.length(); i++) if (DemoCircles.MONEY.equals(cs.getJSONObject(i).getString("id"))) name = cs.getJSONObject(i).getString("unsigned_name");
        assertEquals(l[0], l[1], name);
      }
    } finally {
      java.util.Locale.setDefault(was);
    }
  }

  @Test public void aPhoneThatWasRemovedIsNoApprover () throws Exception {
    assertTrue(DemoCircles.setState("removed"));
    CircleLog log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    assertEquals(CircleLog.DeviceState.REVOKED, log.deviceState(Proto.keyId(DemoCircles.devicePub()), System.currentTimeMillis()));
    assertFalse(log.state().validKeys().containsKey(Proto.keyId(DemoCircles.devicePub())));
    assertEquals("by its own record, at any time", CircleLog.DeviceState.REVOKED, log.deviceState(Proto.keyId(DemoCircles.devicePub()), 0));
    assertTrue("the device added before stays", log.state().validKeys().containsKey(Proto.keyId(DemoCircles.inventedPending().getString("pub"))));
  }
}
