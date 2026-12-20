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

  /** Every card the demo front desk lists in [state], verified against its log (kept in [log]); [auto] replaces Dana's `auto`. */
  private java.util.List<AskCard> cards (String state, Object danaAuto) throws Exception {
    DemoCircles.setState(state);
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    JSONArray a = AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("cards");
    java.util.List<AskCard> out = new java.util.ArrayList<>();
    for (int i = 0; i < a.length(); i++) {
      JSONObject o = a.getJSONObject(i);
      if (danaAuto != null && o.getJSONObject("card").getJSONObject("obj").getString("ask").equals(DANA)) o = new JSONObject(o.toString()).put("auto", danaAuto);
      out.add(AskCard.verify(o, log, new AsksFlowTest().keys(), System.currentTimeMillis(), today));
    }
    return out;
  }

  private static java.util.List<AskCard> only (java.util.List<AskCard> cards, String ask) {
    java.util.List<AskCard> out = new java.util.ArrayList<>();
    for (AskCard c : cards) if (c.ask().equals(ask)) out.add(c);
    return out;
  }

  /**
   * "Suslik wrote an answer to each question. Nothing goes out until you tap Send." only while every word is true
   * (review of suslik-mac #115, shared by Android): never beside a circle that answers automatically, also when no card
   * on the tab says it goes and when the questions from that circle are not on the tab; never when desk-core says a card
   * goes; never on a day something went automatically.
   */
  @Test public void theIntroIsSaidOnlyWhileEveryWordIsTrue () throws Exception {
    long now = System.currentTimeMillis();
    java.util.List<AskCard> ready = cards("ready", null);
    CircleLog off = log;
    assertFalse("no switch on", off.anyAutoOn());
    for (AskCard c : ready) assertTrue(c.ask() + " checked out", c.ok());
    assertTrue("every question shows Suslik's answer, nothing switched on, nothing went", AskCard.showsIntro(ready, off, 0, now));
    assertFalse("the summary under the cards says an answer went automatically today", AskCard.showsIntro(ready, off, 1, now));
    assertFalse("no verified log: the switches are not known", AskCard.showsIntro(ready, null, 0, now));
    assertFalse("no open question: nothing to say it of", AskCard.showsIntro(java.util.Collections.<AskCard>emptyList(), off, 0, now));

    // Close friends answers availability automatically; desk-core says nothing of Dana's card (auto null)
    java.util.List<AskCard> automatic = cards("automatic", JSONObject.NULL);
    CircleLog on = log;
    assertTrue(on.anyAutoOn());
    AskCard dana = only(automatic, DANA).get(0);
    assertTrue("Dana's card may go automatically", dana.mayGoAutomatically(on));
    assertNull("though desk-core does not say when", dana.autoReleaseAt());
    assertTrue("the same cards with no switch on would say it", AskCard.showsIntro(automatic, off, 0, now));
    assertFalse("a card that may go by itself: not said", AskCard.showsIntro(automatic, on, 0, now));
    // only Tomas's question (Work answers by hand) on the tab: Close friends' next question still goes by itself
    java.util.List<AskCard> tomas = only(automatic, TOMAS);
    assertFalse(tomas.get(0).mayGoAutomatically(on));
    assertTrue("with no switch on it would be said", AskCard.showsIntro(tomas, off, 0, now));
    assertFalse("a switch on anywhere: not said, though no card on the tab may go", AskCard.showsIntro(tomas, on, 0, now));

    // desk-core says Dana's card goes, whatever this phone's log says of the switches
    java.util.List<AskCard> goes = cards("ready", new JSONObject().put("goes", true).put("release_at", now + 3_600_000L).put("why", JSONObject.NULL));
    assertNotNull(only(goes, DANA).get(0).autoReleaseAt());
    assertFalse("desk-core says one goes: not said", AskCard.showsIntro(goes, off, 0, now));
  }

  /** The automatic line never stands on a card he answered: on the server (not open), or on this phone (it waits to go). */
  @Test public void theAutomaticLineIsNeverOnAnAnsweredCard () throws Exception {
    AskCard dana = only(cards("automatic", null), DANA).get(0);
    Long at = dana.autoReleaseAt();
    assertNotNull(at);
    assertEquals("unanswered: desk-core's time", at, dana.autoLineAt(false));
    assertNull("his Send waits on this phone: no line", dana.autoLineAt(true));
    for (String state : new String[] {"queued", "sent", "undoing"}) {
      AskCard c = AskCard.verify(reverify(state, at), log, new AsksFlowTest().keys(), System.currentTimeMillis(), today);
      assertTrue(state + ": verified", c.ok());
      assertTrue(state + ": answered", c.answered());
      assertNull(state + ": answered on the server, no line", c.autoLineAt(false));
    }
  }

  /** Dana's card in the automatic world, as desk-core lists it, with `auto` saying it goes at [at] and `decided` [state]. */
  private JSONObject reverify (String state, long at) throws Exception {
    DemoCircles.setState("automatic");
    JSONArray a = AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("cards");
    for (int i = 0; i < a.length(); i++) {
      JSONObject o = a.getJSONObject(i);
      if (o.getJSONObject("card").getJSONObject("obj").getString("ask").equals(DANA))
        return new JSONObject(o.toString()).put("auto", new JSONObject().put("goes", true).put("release_at", at).put("why", JSONObject.NULL))
          .put("decided", new JSONObject().put("state", state));
    }
    throw new AssertionError(DANA);
  }

  /**
   * "Filled in from your 3 most recent answers" and the parts the template leaves out are about the template: they stand
   * under it, never under the draft Suslik wrote that the card shows and Send signs (review of suslik-mac #115).
   */
  @Test public void theTemplatesLinesStandOnlyUnderTheTemplate () throws Exception {
    long now = System.currentTimeMillis();
    AskCard dana = card("ready", DANA);
    assertTrue(dana.showsSuggestion(now));
    assertTrue("there is a template under the draft", dana.hasBody());
    assertFalse("the card shows the draft: no template lines", dana.showsTemplate(false, false, now));
    assertTrue("he sent the template: its lines", dana.showsTemplate(true, true, now));
    assertFalse("he sent the draft or his own words: none", dana.showsTemplate(true, false, now));
    boolean sawTemplate = false;
    for (String state : new String[] {"ready", "days", "parts", "held", "unread", "hold", "suspended", "no_approval", "automatic"}) {
      for (AskCard c : cards(state, null)) {
        if (!c.ok() || !c.open()) continue;
        assertEquals(state + " " + c.ask() + ": template lines only under the template", !c.showsSuggestion(now), c.showsTemplate(false, false, now));
        sawTemplate |= !c.showsSuggestion(now);
      }
    }
    assertTrue("some demo card shows no draft", sawTemplate);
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
