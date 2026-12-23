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
 * The answer a card shows is the answer its Send signs, or it has no Send (review of #65: a card showed Suslik's draft
 * while Send signed the template, with no sheet). Also what Edit starts with, and when the intro "Nothing goes out until
 * you tap Send" is said.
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

  @Test public void aHeldCardShowingADraftHasNoSend () throws Exception {
    long now = System.currentTimeMillis();
    for (String[] x : new String[][] {{"hold", DANA}, {"suspended", TOMAS}}) {
      AskCard c = card(x[0], x[1]);
      if (!c.showsSuggestion(now)) continue;
      assertNull(x[0] + ": a draft it may not send is not sent, nor the template under it", c.cardSend(now));
    }
    // and never another way round: whenever a draft is shown, Send is that draft or nothing
    for (String state : new String[] {"ready", "days", "parts", "unread", "hold", "suspended"}) {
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

  /** Every card the demo front desk lists in [state], verified against its log (kept in [log]). */
  private java.util.List<AskCard> cards (String state) throws Exception {
    DemoCircles.setState(state);
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    JSONArray a = AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("cards");
    java.util.List<AskCard> out = new java.util.ArrayList<>();
    for (int i = 0; i < a.length(); i++) {
      JSONObject o = a.getJSONObject(i);
      out.add(AskCard.verify(o, log, new AsksFlowTest().keys(), System.currentTimeMillis(), today));
    }
    return out;
  }

  /**
   * "Suslik wrote an answer to each question. Nothing goes out until you tap Send." only while every word is true
   * (review of suslik-mac #115, shared by Android): every card checked out and every open one shows Suslik's answer.
   * Nothing goes without his Send, so nothing else holds it back.
   */
  @Test public void theIntroIsSaidOnlyWhileEveryWordIsTrue () throws Exception {
    long now = System.currentTimeMillis();
    java.util.List<AskCard> ready = cards("ready");
    for (AskCard c : ready) assertTrue(c.ask() + " checked out", c.ok());
    assertTrue("every question shows Suslik's answer", AskCard.showsIntro(ready, now));
    assertFalse("no open question: nothing to say it of", AskCard.showsIntro(java.util.Collections.<AskCard>emptyList(), now));
    // a card that shows no answer Suslik wrote: not "an answer to each question"
    boolean sawBare = false;
    for (String state : new String[] {"days", "parts", "unread", "hold", "suspended"}) {
      java.util.List<AskCard> cs = cards(state);
      boolean bare = false;
      for (AskCard c : cs) bare |= c.ok() && c.open() && !c.showsSuggestion(now);
      if (bare) assertFalse(state + ": a card without Suslik's answer", AskCard.showsIntro(cs, now));
      sawBare |= bare;
    }
    assertTrue("some demo card shows no answer Suslik wrote", sawBare);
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
    for (String state : new String[] {"ready", "days", "parts", "unread", "hold", "suspended"}) {
      for (AskCard c : cards(state)) {
        if (!c.ok() || !c.open()) continue;
        assertEquals(state + " " + c.ask() + ": template lines only under the template", !c.showsSuggestion(now), c.showsTemplate(false, false, now));
        sawTemplate |= !c.showsSuggestion(now);
      }
    }
    assertTrue("some demo card shows no draft", sawTemplate);
  }
}
