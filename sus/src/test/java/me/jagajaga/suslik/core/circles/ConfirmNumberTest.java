/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;

/**
 * "Confirm it's {person}" by number matching (design 13): the three numbers he chooses from are the phone's confirmation
 * code and two decoys, the same three in the same places every time for one number (so opening the screen again never
 * gives the real one away), a new set for a new number; a wrong tap is kept, and the steps follow the signed log.
 */
// feature: askers.confirm
public class ConfirmNumberTest {
  private CircleLog log;

  @Before public void world () throws Exception {
    DemoCircles.setState("ready");
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
  }

  /** The asker page's own case (vectors/asker.json, made by desk-core): its code is the real one of the three. */
  private static JSONObject vector () throws Exception {
    return new JSONObject(new String(Files.readAllBytes(new File("src/test/resources/circles/vectors/asker.json").toPath()), "UTF-8")).getJSONObject("confirm");
  }

  @Test public void theRealNumberIsOneOfThreeAndTheSameEachTime () throws Exception {
    JSONObject c = vector();
    String pub = c.getString("cred_pub"), asker = c.getString("asker"), nonce = c.getString("nonce"), code = c.getString("code");
    List<String> three = ConfirmNumber.choices(pub, asker, nonce);
    assertEquals(ConfirmNumber.CHOICES, three.size());
    assertEquals("the code the asker page shows is there once", 1, three.stream().filter(code::equals).count());
    assertEquals("three numbers, no two alike", 3, new HashSet<>(three).size());
    for (String n : three) assertTrue(n, n.matches("[0-9]{6}"));
    for (int i = 0; i < 3; i++) for (int j = i + 1; j < 3; j++)
      assertTrue("no decoy reads like a slip of another: " + three, ConfirmNumber.differ(three.get(i), three.get(j)) >= ConfirmNumber.APART);
    // opened again, on this device or another: the same three in the same places
    for (int i = 0; i < 5; i++) assertEquals(three, ConfirmNumber.choices(pub, asker, nonce));
    assertTrue(ConfirmNumber.right(pub, asker, nonce, code));
    for (String n : three) assertEquals(n.equals(code), ConfirmNumber.right(pub, asker, nonce, n));
  }

  @Test public void aNewNumberHasNewDecoysAndTheRealOneMovesAbout () throws Exception {
    JSONObject c = vector();
    String pub = c.getString("cred_pub"), asker = c.getString("asker");
    int[] at = new int[ConfirmNumber.CHOICES];
    List<String> before = null;
    for (int i = 0; i < 300; i++) {
      byte[] n = new byte[8];
      n[0] = (byte) i;
      n[1] = (byte) (i >> 8);
      String nonce = Proto.b64u(n);
      List<String> three = ConfirmNumber.choices(pub, asker, nonce);
      at[three.indexOf(Proto.confirmationCode(pub, asker, nonce))]++;
      if (before != null) assertNotEquals(before, three);
      before = three;
    }
    // the real one is not always in one place: each place has it about a third of the time
    for (int k = 0; k < at.length; k++) assertTrue("place " + k + ": " + at[k], at[k] > 60);
  }

  @Test public void aNumberIsShownInTwoGroupsThatNeverBreak () {
    assertEquals("418\u00a0907", ConfirmNumber.shown("418907"));
  }

  @Test public void aWrongTapIsKeptAndOnlyTheNewestAre () {
    ConfirmNumber.Missed m = ConfirmNumber.Missed.parse(null);
    assertFalse(m.has("a"));
    m.add("a");
    ConfirmNumber.Missed again = ConfirmNumber.Missed.parse(m.toString());
    assertTrue("kept as it was", again.has("a"));
    for (int i = 0; i < ConfirmNumber.Missed.KEPT; i++) again.add("n" + i);
    assertFalse("the oldest goes", again.has("a"));
    assertTrue(again.has("n0") && again.has("n" + (ConfirmNumber.Missed.KEPT - 1)));
    assertEquals(ConfirmNumber.Missed.KEPT, again.all().size());
  }

  /** Signed and sent as the app does it, through the demo's route. */
  private void send (Save s) throws Exception {
    String op = (String) s.leaves.get(0).get("op");
    Proto.Prepared p = Circles.prepare(log, op, Proto.keyId(DemoCircles.devicePub()), log.maxCounter(Proto.keyId(DemoCircles.devicePub())) + 1, s.leaves);
    Object a = DemoCircles.answer(s.method, s.path, Circles.body(p.signed(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), p.message))), s.extra()));
    assertTrue(String.valueOf(a), a instanceof String);
    log.merge(AsksFlowTest.get(Circles.LOGS + "?since=" + log.since()));
  }

  @Test public void theStepsFollowTheSignedLog () throws Exception {
    JSONArray todo = AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("to_confirm");
    assertEquals(1, todo.length());
    JSONObject t = todo.getJSONObject(0);
    ConfirmNumber.Phone p = ConfirmNumber.phone(log, t.getString("asker"), t.getString("cred_sha256"), t.getString("cred_pub"));
    assertNotNull(p);
    assertEquals("whose phone it is comes from the log", log.askers().get(t.getString("asker")).person, p.person);
    assertNull("a key that is not the one named is no phone", ConfirmNumber.phone(log, p.asker, p.credSha, DemoCircles.devicePub()));
    assertNull("nor is an asker the log does not have", ConfirmNumber.phone(log, "as_nobody00", p.credSha, p.credPub));
    ConfirmNumber.Missed missed = ConfirmNumber.Missed.parse(null);
    assertEquals(ConfirmNumber.Step.SEND, ConfirmNumber.step(log, p, missed));
    assertEquals(0, ConfirmNumber.sent(log, p));

    // "Confirm it's Ines": the first number (the first fingerprint)
    send(Save.sendCode(log, p.asker, p.credSha, System.currentTimeMillis()));
    assertEquals(ConfirmNumber.Step.CHOOSE, ConfirmNumber.step(log, p, missed));
    String first = ConfirmNumber.nonce(log, p);
    assertEquals(1, ConfirmNumber.sent(log, p));
    assertTrue(ConfirmNumber.choices(p.credPub, p.asker, first).contains(Proto.confirmationCode(p.credPub, p.asker, first)));

    // a wrong tap signs nothing: that number is offered no more
    missed.add(first);
    assertEquals(ConfirmNumber.Step.MISSED, ConfirmNumber.step(log, p, missed));
    // Send a new number: three new ones to choose from
    send(Save.sendCode(log, p.asker, p.credSha, System.currentTimeMillis()));
    String second = ConfirmNumber.nonce(log, p);
    assertNotEquals(first, second);
    assertEquals(2, ConfirmNumber.sent(log, p));
    assertEquals(ConfirmNumber.Step.CHOOSE, ConfirmNumber.step(log, p, missed));
    assertNotEquals(ConfirmNumber.choices(p.credPub, p.asker, first), ConfirmNumber.choices(p.credPub, p.asker, second));

    // the right one (the second fingerprint): confirmed, and no longer a to-do
    send(Save.confirmDevice(log, p.asker, p.credSha));
    assertEquals(ConfirmNumber.Step.CONFIRMED, ConfirmNumber.step(log, p, missed));
    assertEquals(0, AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("to_confirm").length());
  }

  /** "Send the number" is one tap, so its sheet has one line, though it signs the phone recorded and its number. */
  @Test public void sendingANumberIsOneLineToSign () throws Exception {
    String[] ines = DemoCircles.inesPhone();
    Save s = Save.sendCode(log, ines[0], ines[1], System.currentTimeMillis());
    assertEquals(2, s.leaves.size());
    List<String> lines = SigningTest.texts(TestLog.signing(log).change((String) s.leaves.get(0).get("op"), s.leaves, s.extra(), null));
    assertEquals(String.valueOf(lines), 1, lines.size());
    assertTrue(String.valueOf(lines), lines.get(0).contains(Circles.fingerprint(ines[1])));
  }

  /** The captures' Ines after his fingerprint: a number sent once (opening the page again sends none), then confirmed. */
  @Test public void theDemoSignsWhatTheSheetWould () throws Exception {
    String[] ines = DemoCircles.inesPhone();
    JSONObject t = AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("to_confirm").getJSONObject(0);
    ConfirmNumber.Phone p = ConfirmNumber.phone(log, ines[0], ines[1], t.getString("cred_pub"));
    DemoCircles.inesNumberSent(false);
    DemoCircles.inesNumberSent(false);
    log.merge(AsksFlowTest.get(Circles.LOGS + "?since=" + log.since()));
    assertEquals(ConfirmNumber.Step.CHOOSE, ConfirmNumber.step(log, p, ConfirmNumber.Missed.parse(null)));
    assertEquals(1, ConfirmNumber.sent(log, p));
    assertEquals(1, AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("to_confirm").length());
    DemoCircles.inesNumberSent(true);
    log.merge(AsksFlowTest.get(Circles.LOGS + "?since=" + log.since()));
    assertEquals(ConfirmNumber.Step.CONFIRMED, ConfirmNumber.step(log, p, ConfirmNumber.Missed.parse(null)));
    assertEquals(0, AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("to_confirm").length());
  }

  @Test public void aRemovedPhoneHasNothingLeftToConfirm () throws Exception {
    String[] ines = DemoCircles.inesPhone();
    JSONObject t = AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("to_confirm").getJSONObject(0);
    ConfirmNumber.Phone p = ConfirmNumber.phone(log, ines[0], ines[1], t.getString("cred_pub"));
    assertNotNull(p);
    send(Save.removeDevice(log, p.asker, p.credSha));
    assertEquals(ConfirmNumber.Step.REMOVED, ConfirmNumber.step(log, p, ConfirmNumber.Missed.parse(null)));
    assertEquals(0, AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("to_confirm").length());
  }
}
