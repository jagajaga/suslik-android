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

  /** This device's approver key id: the demo signs with its invented phone key. */
  static final String ME = Proto.keyId(DemoCircles.devicePub());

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

  /**
   * Every two of the three differ in at least {@link ConfirmNumber#APART} places, for any number: over 20,000 numbers,
   * where decoys drawn without the rule would come within two places of another about eight times.
   */
  @Test public void noDecoyIsASlipOfAnotherForAnyNumber () throws Exception {
    JSONObject c = vector();
    String pub = c.getString("cred_pub"), asker = c.getString("asker");
    java.util.Random r = new java.util.Random(79);
    for (int i = 0; i < 20000; i++) {
      byte[] n = new byte[8];
      r.nextBytes(n);
      String nonce = Proto.b64u(n);
      List<String> three = ConfirmNumber.choices(pub, asker, nonce);
      for (int a = 0; a < 3; a++) for (int b = a + 1; b < 3; b++)
        assertTrue(nonce + ": " + three, ConfirmNumber.differ(three.get(a), three.get(b)) >= ConfirmNumber.APART);
    }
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
    assertEquals(ConfirmNumber.Step.SEND, ConfirmNumber.step(log, p, missed, ME));
    assertEquals(0, ConfirmNumber.sent(log, p));

    // "Confirm it's Ines": the first number (the first fingerprint)
    send(Save.sendCode(log, p.asker, p.credSha, System.currentTimeMillis()));
    assertEquals(ConfirmNumber.Step.CHOOSE, ConfirmNumber.step(log, p, missed, ME));
    String first = ConfirmNumber.nonce(log, p);
    assertEquals(1, ConfirmNumber.sent(log, p));
    assertTrue(ConfirmNumber.choices(p.credPub, p.asker, first).contains(Proto.confirmationCode(p.credPub, p.asker, first)));

    // its three are this device's only: on another device (another key), or with no key, a new number first
    assertEquals(ConfirmNumber.Step.ELSEWHERE, ConfirmNumber.step(log, p, missed, Proto.keyId(DemoCircles.pub("tablet"))));
    assertEquals(ConfirmNumber.Step.ELSEWHERE, ConfirmNumber.step(log, p, missed, null));

    // a wrong tap signs nothing: that number is offered no more
    missed.add(first);
    assertEquals(ConfirmNumber.Step.MISSED, ConfirmNumber.step(log, p, missed, ME));
    // Send a new number: three new ones to choose from
    send(Save.sendCode(log, p.asker, p.credSha, System.currentTimeMillis()));
    String second = ConfirmNumber.nonce(log, p);
    assertNotEquals(first, second);
    assertEquals(2, ConfirmNumber.sent(log, p));
    assertEquals(ConfirmNumber.Step.CHOOSE, ConfirmNumber.step(log, p, missed, ME));
    assertNotEquals(ConfirmNumber.choices(p.credPub, p.asker, first), ConfirmNumber.choices(p.credPub, p.asker, second));

    // the right one (the second fingerprint): confirmed, and no longer a to-do
    send(Save.confirmDevice(log, p.asker, p.credSha));
    assertEquals(ConfirmNumber.Step.CONFIRMED, ConfirmNumber.step(log, p, missed, ME));
    assertEquals(0, AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("to_confirm").length());
  }

  /**
   * "Send the number" is one tap, so its sheet has one line, though it signs the phone recorded and its number; that
   * line says a number is sent, never "Confirm device", which only the real confirm says.
   */
  @Test public void sendingANumberIsOneLineToSign () throws Exception {
    String[] ines = DemoCircles.inesPhone();
    CircleWords cw = CircleWords.of("en");
    Save s = Save.sendCode(log, ines[0], ines[1], System.currentTimeMillis());
    assertEquals(2, s.leaves.size());
    List<String> lines = SigningTest.texts(TestLog.signing(log).change((String) s.leaves.get(0).get("op"), s.leaves, s.extra(), null));
    assertEquals(String.valueOf(lines), 1, lines.size());
    assertTrue(String.valueOf(lines), lines.get(0).contains(Circles.fingerprint(ines[1])));
    assertTrue(String.valueOf(lines), lines.get(0).contains(cw.said("sendNumber")));
    assertFalse(String.valueOf(lines), lines.get(0).contains(cw.said("confirmDevice")));
    // the real confirm (after the number): its own line
    send(s);
    Save c = Save.confirmDevice(log, ines[0], ines[1]);
    List<String> confirm = SigningTest.texts(TestLog.signing(log).change((String) c.leaves.get(0).get("op"), c.leaves, c.extra(), null));
    assertEquals(1, confirm.size());
    assertTrue(String.valueOf(confirm), confirm.get(0).contains(cw.said("confirmDevice")) && confirm.get(0).contains(Circles.fingerprint(ines[1])));
    assertNotEquals(lines, confirm);
  }

  /** Only the very pair [pending(a, c), nonce(a, c)] is one line: an envelope naming a second phone lists both (review P3). */
  @Test public void anEnvelopeOfTwoPhonesNamesBoth () throws Exception {
    String[] ines = DemoCircles.inesPhone();
    String other = Proto.hx(Proto.sha256("x".getBytes()));
    java.util.List<java.util.Map<String, Object>> leaves = new java.util.ArrayList<>();
    leaves.add(Circles.pending(log, ines[0], ines[1]));
    leaves.add(Circles.pending(log, DemoCircles.AS_TOMAS, other));
    List<String> lines = SigningTest.texts(TestLog.signing(log).change("asker.pending", leaves, null, null));
    assertEquals(String.valueOf(lines), 2, lines.size());
    assertTrue(String.valueOf(lines), lines.get(0).contains(Circles.fingerprint(ines[1])) && lines.get(1).contains(Circles.fingerprint(other)));
    // and a number for another phone than the one recorded: both phones
    leaves.set(1, Save.sendCode(log, ines[0], other, System.currentTimeMillis()).leaves.get(1));
    assertEquals(2, SigningTest.texts(TestLog.signing(log).change("asker.pending", leaves, null, null)).size());
  }

  /**
   * A key the log names under another asker is nobody's phone to confirm here (review P2): the server naming Dana's
   * confirmed laptop under Ines' invite gets no phone, so no number and no removal is signed for it; desk-core would cut
   * that key off for Dana too.
   */
  @Test public void anotherAskersKeyIsNoPhone () throws Exception {
    JSONArray people = AsksFlowTest.get(Circles.ASKERS).getJSONArray("people");
    String danaPub = null, danaSha = null, danaAsker = null;
    for (int i = 0; i < people.length(); i++) {
      JSONArray d = people.getJSONObject(i).getJSONArray("devices");
      for (int j = 0; j < d.length(); j++) {
        JSONObject o = d.getJSONObject(j);
        if (DemoCircles.AS_DANA.equals(o.optString("asker")) && o.opt("cred_pub") instanceof String) {
          danaPub = o.getString("cred_pub");
          danaSha = o.getString("cred_sha256");
          danaAsker = o.getString("asker");
        }
      }
    }
    assertNotNull(danaPub);
    assertEquals("confirmed", ConfirmNumber.logState(log, danaAsker, danaSha));
    String ines = DemoCircles.inesPhone()[0];
    assertTrue(ConfirmNumber.taken(log, ines, danaSha));
    assertNull("Dana's key under Ines' invite", ConfirmNumber.phone(log, ines, danaSha, danaPub));
    // her own asker still has it, and Ines' own phone is still hers
    assertFalse(ConfirmNumber.taken(log, danaAsker, danaSha));
    assertNotNull(ConfirmNumber.phone(log, danaAsker, danaSha, danaPub));
    JSONObject t = AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("to_confirm").getJSONObject(0);
    assertNotNull(ConfirmNumber.phone(log, ines, DemoCircles.inesPhone()[1], t.getString("cred_pub")));
  }

  /** The person page's state of a phone is the log's: pending, a number sent, confirmed, removed; never the server's word for it. */
  @Test public void aPhonesStateIsTheLogs () throws Exception {
    String[] ines = DemoCircles.inesPhone();
    assertEquals("pending", ConfirmNumber.logState(log, ines[0], ines[1]));
    assertEquals("registered", ConfirmNumber.logState(log, ines[0], Proto.hx(Proto.sha256("y".getBytes()))));
    send(Save.sendCode(log, ines[0], ines[1], System.currentTimeMillis()));
    assertEquals("nonce_sent", ConfirmNumber.logState(log, ines[0], ines[1]));
    send(Save.confirmDevice(log, ines[0], ines[1]));
    assertEquals("confirmed", ConfirmNumber.logState(log, ines[0], ines[1]));
    send(Save.removeDevice(log, ines[0], ines[1]));
    assertEquals("revoked", ConfirmNumber.logState(log, ines[0], ines[1]));
  }

  /** The captures' Ines after his fingerprint: a number sent once (opening the page again sends none), then confirmed. */
  @Test public void theDemoSignsWhatTheSheetWould () throws Exception {
    String[] ines = DemoCircles.inesPhone();
    JSONObject t = AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("to_confirm").getJSONObject(0);
    ConfirmNumber.Phone p = ConfirmNumber.phone(log, ines[0], ines[1], t.getString("cred_pub"));
    DemoCircles.inesNumberSent(false);
    DemoCircles.inesNumberSent(false);
    log.merge(AsksFlowTest.get(Circles.LOGS + "?since=" + log.since()));
    assertEquals(ConfirmNumber.Step.CHOOSE, ConfirmNumber.step(log, p, ConfirmNumber.Missed.parse(null), ME));
    assertEquals(1, ConfirmNumber.sent(log, p));
    assertEquals(1, AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("to_confirm").length());
    DemoCircles.inesNumberSent(true);
    log.merge(AsksFlowTest.get(Circles.LOGS + "?since=" + log.since()));
    assertEquals(ConfirmNumber.Step.CONFIRMED, ConfirmNumber.step(log, p, ConfirmNumber.Missed.parse(null), ME));
    assertEquals(0, AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("to_confirm").length());
  }

  /**
   * The review's HIGH: a new invitee's first ask comes from a phone the log has not confirmed, and its ready code stops
   * at "first_ask" before the device is looked at. The card offers "Confirm it's {person}" and Decline only: no Send of
   * what Suslik wrote, no Edit's send, no parts, no polite no, no batch, and nothing signs an answer to that phone.
   * Once the log confirms the phone, the same question has its Send.
   */
  @Test public void aFirstAskFromAnUnconfirmedPhoneHasConfirmAndNoSend () throws Exception {
    long now = System.currentTimeMillis();
    AskCard ines = SigningTest.card("ak_INESBOOK0000004");
    assertTrue(ines.ok());
    assertEquals("the case the review found: first_ask, not unconfirmed", "first_ask", ines.readyCode);
    assertFalse(ines.deviceConfirmed);
    assertTrue("what Suslik wrote is on the card", ines.showsSuggestion(now));
    assertTrue("the card offers Confirm", ines.awaitsConfirm());
    assertNull("no Send", ines.cardSend(now));
    assertFalse(ines.sendableInOneTap(now));
    assertFalse("never in a batch", ines.goesTogether(now) || ines.mayTickFirst());
    ines.item.put("partial", DemoCircles.m("parts", java.util.Collections.singletonList(DemoCircles.m("n", 0L)), "text", "A book.", "preview", "A book."));
    ines.item.put("refusal", DemoCircles.m("text", "No.", "preview", "No."));
    assertNull("no parts", ines.partial());
    assertNull("no polite no", ines.refusal());
    // its status line says "phone", as its chip and the screen it opens do, not desk-core's "Confirm the device first"
    assertEquals("Confirm the phone first", CircleWords.of("en").ready(ines, "Ines"));
    assertEquals("Сначала подтвердите телефон", CircleWords.of("ru").ready(ines, "Ines"));
    assertNotEquals(CircleWords.of("en").ready("unconfirmed", "Ines"), CircleWords.of("en").ready(ines, "Ines"));
    // Edit's own words, or any send made by hand: refused before anything is signed
    AskCard.Send own = new AskCard.Send();
    own.kind = "owner";
    own.ownerText = "A book.";
    own.check = "00";
    for (AskCard.Send s : new AskCard.Send[] {new AskCard.Send(), own}) {
      try {
        TestLog.signing(log).decision(ines, s);
        throw new AssertionError("signed an answer to an unconfirmed phone");
      } catch (Signing.Refused r) {
        assertEquals(Signing.UNCONFIRMED, r.code);
      }
      try {
        ines.leaves(s, "", now);
        throw new AssertionError("leaves for an unconfirmed phone");
      } catch (ProtoException e) {
        assertTrue(e.getMessage(), e.getMessage().startsWith("unconfirmed"));
      }
    }
    // the same question once the log confirms her phone: Send is back
    DemoCircles.inesNumberSent(true);
    AskCard confirmed = SigningTest.card("ak_INESBOOK0000004");
    assertTrue(confirmed.deviceConfirmed);
    assertFalse(confirmed.awaitsConfirm());
    assertNotNull(confirmed.cardSend(now));
  }

  /**
   * A wrong tap is kept on the device it was made on: a number his tablet sent offers its three on the tablet only, so
   * this phone (and a reinstall, with a new key) asks for a new number instead of a one-in-two guess (review MEDIUM).
   */
  @Test public void aNumberAnotherDeviceSentIsChosenThereOnly () throws Exception {
    String[] ines = DemoCircles.inesPhone();
    JSONObject t = AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("to_confirm").getJSONObject(0);
    ConfirmNumber.Phone p = ConfirmNumber.phone(log, ines[0], ines[1], t.getString("cred_pub"));
    DemoCircles.inesNumberSentElsewhere();
    log.merge(AsksFlowTest.get(Circles.LOGS + "?since=" + log.since()));
    ConfirmNumber.Missed none = ConfirmNumber.Missed.parse(null);
    assertEquals(ConfirmNumber.Step.ELSEWHERE, ConfirmNumber.step(log, p, none, ME));
    assertEquals(ConfirmNumber.Step.CHOOSE, ConfirmNumber.step(log, p, none, Proto.keyId(DemoCircles.pub("tablet"))));
    // a new number from this phone: its three are this phone's, and the tablet's are gone
    send(Save.sendCode(log, p.asker, p.credSha, System.currentTimeMillis()));
    assertEquals(ConfirmNumber.Step.CHOOSE, ConfirmNumber.step(log, p, none, ME));
    assertEquals(ConfirmNumber.Step.ELSEWHERE, ConfirmNumber.step(log, p, none, Proto.keyId(DemoCircles.pub("tablet"))));
  }

  @Test public void aRemovedPhoneHasNothingLeftToConfirm () throws Exception {
    String[] ines = DemoCircles.inesPhone();
    JSONObject t = AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("to_confirm").getJSONObject(0);
    ConfirmNumber.Phone p = ConfirmNumber.phone(log, ines[0], ines[1], t.getString("cred_pub"));
    assertNotNull(p);
    send(Save.removeDevice(log, p.asker, p.credSha));
    assertEquals(ConfirmNumber.Step.REMOVED, ConfirmNumber.step(log, p, ConfirmNumber.Missed.parse(null), ME));
    assertEquals(0, AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("to_confirm").length());
  }
}
