/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;

/**
 * The answer a card shows is the answer its Send signs, or it has no Send (review of #65: a no_approval card showed
 * Suslik's draft while Send signed the template, with no sheet). Also what Edit starts with, and which cards may still
 * go out automatically (the intro "Nothing goes out until you tap Send" is said only when none may).
 */
// feature: asks.decide
public class CardSendTest {
  private final String today = new SimpleDateFormat("yyyy-MM-dd").format(new Date());
  private CircleLog log;

  private AskCard card (String state, String ask) throws Exception {
    DemoCircles.setState(state);
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    JSONArray a = AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("cards");
    for (int i = 0; i < a.length(); i++) {
      JSONObject o = a.getJSONObject(i);
      if (o.getJSONObject("card").getJSONObject("obj").getString("ask").equals(ask))
        return AskCard.verify(o, log, new AsksFlowTest().keys(), System.currentTimeMillis(), today);
    }
    throw new AssertionError(state + " " + ask);
  }

  private static final String DANA = "ak_DANAAVAIL00000001", TOMAS = "ak_TOMASWHERE000002";

  @Test public void aShownDraftIsWhatSendSigns () throws Exception {
    long now = System.currentTimeMillis();
    AskCard c = card("ready", DANA);
    assertTrue(c.failure + " " + c.failureDetail, c.ok());
    assertTrue("the card shows what Suslik wrote", c.showsSuggestion(now));
    AskCard.Send s = c.cardSend(now);
    assertNotNull("it has a Send", s);
    assertEquals("his own words, so draft-check reads them", "owner", s.kind);
    assertEquals("the very text on the card", c.suggestion().text, s.ownerText);
    assertEquals("and that is what the decision binds", c.suggestion().text, c.texts(s)[0]);
    assertTrue("never the template under it", !c.suggestion().text.equals(c.bodyText()));
    assertEquals("Edit starts with it", c.suggestion().text, c.editStart(now));
  }

  /** Every card has one text, Suslik's: also one waiting for its first standard answer, which shows and sends the draft. */
  @Test public void aCardWaitingForItsFirstStandardAnswerShowsAndSendsTheDraft () throws Exception {
    long now = System.currentTimeMillis();
    AskCard c = card("no_approval", DANA);
    assertEquals("no_approval", c.readyCode);
    assertTrue("Suslik did write one", c.suggestion().isReady());
    assertTrue("the card shows it", c.showsSuggestion(now));
    AskCard.Send s = c.cardSend(now);
    assertNotNull(s);
    assertEquals("his own words, draft-checked", "owner", s.kind);
    assertEquals("the draft's text, as shown", c.suggestion().text, c.texts(s)[0]);
    assertEquals("Edit starts with what the card shows", c.suggestion().text, c.editStart(now));
    assertFalse("with no proof yet it never goes automatically", c.mayGoAutomatically(log));
    assertNull(c.autoReleaseAt());
  }

  @Test public void aHeldCardShowingADraftHasNoSend () throws Exception {
    long now = System.currentTimeMillis();
    for (String[] x : new String[][] {{"hold", DANA}, {"suspended", TOMAS}}) {
      AskCard c = card(x[0], x[1]);
      if (!c.showsSuggestion(now)) continue;
      assertNull(x[0] + ": a draft it may not send is not sent, nor the template under it", c.cardSend(now));
    }
    // and never another way round: whenever a draft is shown, Send is that draft or nothing
    for (String state : new String[] {"ready", "days", "parts", "held", "unread", "hold", "suspended", "no_approval", "automatic"}) {
      DemoCircles.setState(state);
      log = new CircleLog(DemoCircles.fingerprint());
      log.merge(AsksFlowTest.get(Circles.LOGS));
      JSONArray a = AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("cards");
      for (int i = 0; i < a.length(); i++) {
        AskCard c = AskCard.verify(a.getJSONObject(i), log, new AsksFlowTest().keys(), now, today);
        AskCard.Send s = c.cardSend(now);
        if (s == null) continue;
        String shown = c.showsSuggestion(now) ? c.suggestion().text : c.bodyText();
        assertEquals(state + " " + c.ask() + ": Send signs what the card shows", shown, c.texts(s)[0]);
        assertEquals(state + " " + c.ask() + ": a draft goes as his own words", c.showsSuggestion(now), "owner".equals(s.kind));
      }
    }
  }

  @Test public void onlyACircleThatAnswersAutomaticallyMaySendWithoutATap () throws Exception {
    assertFalse("no switch on: nothing goes without him", card("ready", DANA).mayGoAutomatically(log));
    AskCard c = card("automatic", DANA);
    assertTrue("Close friends answers availability automatically", c.mayGoAutomatically(log));
    assertFalse("Work does not", card("automatic", TOMAS).mayGoAutomatically(log));
    // when, as desk-core says it: the next digest's release, on a whole minute, and only where it says it goes
    Long at = c.autoReleaseAt();
    assertNotNull(at);
    assertEquals(0, at % 60_000);
    assertTrue(at > System.currentTimeMillis() && at <= System.currentTimeMillis() + 86_400_000L);
    assertNull("Work's question waits for him", card("automatic", TOMAS).autoReleaseAt());
    assertNull("nothing switched on", card("ready", DANA).autoReleaseAt());
    assertEquals("Goes automatically at 19:45 unless you answer first", CircleWords.of("en").said("auto.goes", "time", "19:45"));
    assertEquals("Уйдёт автоматически в 19:45, если вы не ответите раньше", CircleWords.of("ru").said("auto.goes", "time", "19:45"));
  }

  /** The time is desk-core's alone: said only where it says the draft goes, with a real time, on a card still open. */
  @Test public void aReleaseTimeIsSaidOnlyWhereDeskCoreSaysTheDraftGoes () throws Exception {
    DemoCircles.setState("automatic");
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    JSONArray a = AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("cards");
    JSONObject dana = null;
    for (int i = 0; i < a.length(); i++)
      if (a.getJSONObject(i).getJSONObject("card").getJSONObject("obj").getString("ask").equals(DANA)) dana = a.getJSONObject(i);
    assertNotNull(dana);
    long at = 1_800_000_000_000L;
    Object[][] cases = {
      {new JSONObject().put("goes", true).put("release_at", at).put("why", JSONObject.NULL), null, at},
      {new JSONObject().put("goes", false).put("release_at", at).put("why", "check_held"), null, null},
      {new JSONObject().put("goes", true).put("release_at", 0L).put("why", JSONObject.NULL), null, null},
      {new JSONObject().put("goes", true).put("why", JSONObject.NULL), null, null},
      {JSONObject.NULL, null, null},
      {new JSONObject().put("goes", true).put("release_at", at).put("why", JSONObject.NULL), new JSONObject().put("state", "queued"), null},
    };
    for (Object[] x : cases) {
      JSONObject o = new JSONObject(dana.toString()).put("auto", x[0]);
      if (x[1] != null) o.put("decided", x[1]);
      AskCard c = AskCard.verify(o, log, new AsksFlowTest().keys(), System.currentTimeMillis(), today);
      assertTrue(o.get("auto") + " " + x[1] + ": verified", c.ok());
      assertEquals(o.get("auto") + " " + x[1], x[2], c.autoReleaseAt());
    }
  }

  /** The demo's release: 45 minutes after the next of its 09:00 and 19:00 digests, never one already past. */
  @Test public void theDemosReleaseIsTheNextOneStillAhead () {
    java.time.ZoneId z = java.time.ZoneId.systemDefault();
    java.time.LocalDate d = java.time.LocalDate.of(2027, 1, 12);
    long[][] cases = {
      {d.atTime(9, 44, 30).atZone(z).toInstant().toEpochMilli(), d.atTime(9, 45).atZone(z).toInstant().toEpochMilli()},
      {d.atTime(10, 0).atZone(z).toInstant().toEpochMilli(), d.atTime(19, 45).atZone(z).toInstant().toEpochMilli()},
      {d.atTime(20, 0).atZone(z).toInstant().toEpochMilli(), d.plusDays(1).atTime(9, 45).atZone(z).toInstant().toEpochMilli()},
    };
    for (long[] c : cases) assertEquals(new Date(c[0]).toString(), c[1], DemoCircles.nextRelease(c[0]));
  }

  @Test public void aFoundTripSaysWhereItWasFoundOnlyAsItsRowDoes () {
    assertEquals("calendar", Circles.foundTripSource(Arrays.asList("calendar")));
    assertEquals("notes", Circles.foundTripSource(Arrays.asList("notes")));
    assertEquals("calendar_notes", Circles.foundTripSource(Arrays.asList("notes", "calendar")));
    assertNull("not said, not guessed", Circles.foundTripSource(null));
    assertNull(Circles.foundTripSource(Arrays.asList("email")));
    CircleWords en = CircleWords.of("en");
    for (String k : new String[] {"calendar", "notes", "calendar_notes"}) assertNotNull(k, en.said("found.from." + k));
    assertEquals("You're in Varmond, 8–12 Jan 2027 (from your notes).", en.said("found.trip.from", "place", "Varmond", "dates", "8–12 Jan 2027", "from", en.said("found.from.notes")));
    assertEquals("You're in Portugal, 8–12 Jan 2027.", en.said("found.trip", "place", "Portugal", "dates", "8–12 Jan 2027"));
  }
}
