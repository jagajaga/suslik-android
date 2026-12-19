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

  /** The reviewer's probe: no_approval showed "Yes, I'm free…" and signed "Alex's evening…". Now the card shows the template it sends. */
  @Test public void aCardWaitingForItsFirstStandardAnswerShowsAndSendsTheTemplate () throws Exception {
    long now = System.currentTimeMillis();
    AskCard c = card("no_approval", DANA);
    assertEquals("no_approval", c.readyCode);
    assertTrue("Suslik did write one", c.suggestion().isReady());
    assertFalse("but the card shows the standard answer that starts automatic answers", c.showsSuggestion(now));
    AskCard.Send s = c.cardSend(now);
    assertNotNull(s);
    assertEquals("template", s.kind);
    assertEquals("the template's text, as shown", c.bodyText(), c.texts(s)[0]);
    assertEquals("Edit starts with what the card shows", c.bodyText(), c.editStart(now));
    assertFalse("with no proof yet it never goes automatically", c.mayGoAutomatically(log));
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
    assertEquals("19:00", Circles.nextDigest(Arrays.asList("09:00", "19:00"), "12:30"));
    assertEquals("the first of tomorrow's", "09:00", Circles.nextDigest(Arrays.asList("19:00", "09:00"), "20:00"));
    assertNull(Circles.nextDigest(Arrays.asList("9", "later"), "12:00"));
    assertEquals("If you don’t answer first, this may go automatically at 19:00, as: “x”", CircleWords.of("en").said("card.autoAt", "time", "19:00", "text", "x"));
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
