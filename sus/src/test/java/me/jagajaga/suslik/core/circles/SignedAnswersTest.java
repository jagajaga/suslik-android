/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** A card whose answer waits or is on its way shows what this phone signed, and never takes the draft for it. */
// feature: asks.decide, asks.undo
public class SignedAnswersTest {
  private static final String DANA = "ak_DANAAVAIL00000001", TOMAS = "ak_TOMASWHERE000002";
  private static final List<Circles.Write> NONE = Collections.emptyList();
  private static final long DAY = 24L * 3600_000;
  private final AsksFlowTest flow = new AsksFlowTest();
  private final SignedAnswers kept = new SignedAnswers();
  private long now;

  @Before public void world () throws Exception {
    flow.world();
    now = System.currentTimeMillis();
  }

  private JSONObject item (String ask) throws Exception {
    return CardRulesTest.item(ask);
  }

  private AskCard verify (JSONObject item) throws Exception {
    AskCard c = AskCard.verify(item, flow.log, flow.keys(), now, flow.today);
    assertTrue(c.failure + " " + c.failureDetail, c.ok());
    return c;
  }

  private AskCard card (String ask, String decided) throws Exception {
    return verify(decided(item(ask), decided));
  }

  private static JSONObject decided (JSONObject item, String state) throws Exception {
    return item.put("decided", state == null ? JSONObject.NULL : new JSONObject().put("state", state).put("slot_at", JSONObject.NULL).put("line", "On its way"));
  }

  /** The same ask's card as desk-core draws it again: the same draft under a new id. */
  private AskCard redrawn (String ask, String decided) throws Exception {
    Map<String, Object> obj = CardRulesTest.obj(item(ask));
    obj.put("id", "cd_REDRAWN000000001");
    return verify(decided(CardRulesTest.resigned(item(ask), obj), decided));
  }

  private static AskCard.Send own (String text) {
    AskCard.Send s = new AskCard.Send();
    s.kind = "owner";
    s.ownerText = text;
    return s;
  }

  private static long ctr = 5000;

  private Circles.Write write (List<Map<String, Object>> leaves, String about) {
    return new Circles.Write("POST", Circles.DECISIONS, Circles.body(flow.sign(Circles.decideOp(leaves), leaves, ctr++), null), about, "");
  }

  private Circles.Write sign (AskCard c, AskCard.Send s) {
    kept.put(c, s, now);
    return write(c.leaves(s, flow.log.heads().get("approvers"), now), c.ask());
  }

  private static String results (String... askAndState) throws Exception {
    JSONArray a = new JSONArray();
    for (int i = 0; i < askAndState.length; i += 2) a.put(new JSONObject().put("ask", askAndState[i]).put("state", askAndState[i + 1]));
    return new JSONObject().put("results", a).toString();
  }

  /** Shown while it waits here, once the server took it, and after a restart and a refresh: always [text]. */
  private SignedAnswers.Answer shownThroughout (AskCard.Send s, String text) throws Exception {
    AskCard open = card(DANA, null);
    Circles.Write w = sign(open, s);
    assertTrue(SignedAnswers.deciding(open, Arrays.asList(w)));
    assertEquals(text, kept.of(open, Arrays.asList(w), now).text);
    assertEquals("after a restart, still waiting", text, SignedAnswers.read(kept.json()).of(open, Arrays.asList(w), now).text);
    assertNull("not on its way and not waiting: the draft is a draft", kept.of(open, NONE, now));
    assertNull("an answer the server has not said it took is not this phone's", kept.of(card(DANA, "queued"), NONE, now));
    assertTrue(kept.answered(w, results(DANA, "queued")));
    for (String state : new String[] {"queued", "undoing", "suspended", "sent"}) {
      assertEquals(state, text, kept.of(card(DANA, state), NONE, now).text);
      assertEquals(state + " after a restart", text, SignedAnswers.read(kept.json()).of(card(DANA, state), NONE, now).text);
    }
    assertNull("the list says it is open again: the draft is a draft", kept.of(open, NONE, now));
    assertFalse("another write about it decides nothing", SignedAnswers.deciding(open, Arrays.asList(new Circles.Write("POST", Circles.ASKS + "/" + DANA + "/undo", w.body, DANA, ""))));
    return SignedAnswers.read(kept.json()).of(card(DANA, "queued"), NONE, now);
  }

  @Test public void aPoliteNoIsShownAndNothingOfTheDraft () throws Exception {
    AskCard c = card(DANA, null);
    AskCard.Send s = new AskCard.Send();
    s.kind = "refusal";
    s.text = "I can't say this time, sorry.";
    s.preview = "В этот раз не скажу, извините.";
    assertNotEquals(s.text, c.suggestion().text);
    SignedAnswers.Answer a = shownThroughout(s, s.text);
    assertEquals(s.preview, a.preview);
  }

  @Test public void hisOwnWordsAreShownAndNothingOfTheDraft () throws Exception {
    SignedAnswers.Answer a = shownThroughout(own("I will tell you on Monday."), "I will tell you on Monday.");
    assertEquals(a.text, a.preview);
  }

  @Test public void whatSuslikWroteHeSentIsShownAsItWas () throws Exception {
    AskCard c = card(DANA, null);
    SignedAnswers.Answer a = shownThroughout(c.cardSend(now), c.suggestion().text);
    assertEquals("his own words, in his language", a.text, a.preview);
  }

  @Test public void whatAnotherDeviceSignedIsUnknownHere () throws Exception {
    assertNull(kept.of(card(DANA, "queued"), NONE, now));
    // this phone's own never went (the server said no), and another device answered the same card
    AskCard c = card(DANA, null);
    Circles.Write w = sign(c, own("From this phone."));
    assertNull(kept.of(card(DANA, "queued"), NONE, now));
    assertTrue(kept.answered(w, results(DANA, "refused")));
    assertEquals("{}", kept.json());
  }

  /** Taken back or returned: desk-core draws a new card each time, and what is signed on that one is another answer. */
  @Test public void anAnswerTakenBackIsNotTakenForTheNextOne () throws Exception {
    Circles.Write w = sign(card(DANA, null), own("The first one."));
    kept.answered(w, results(DANA, "queued"));
    assertNotNull(kept.of(card(DANA, "queued"), NONE, now));
    assertNull("the draft is a draft again", kept.of(redrawn(DANA, null), NONE, now));
    assertNull("answered on another device then", kept.of(redrawn(DANA, "queued"), NONE, now));
    AskCard next = redrawn(DANA, null);
    Circles.Write other = write(next.leaves(own("From somewhere else."), flow.log.heads().get("approvers"), now), DANA);
    assertTrue(SignedAnswers.deciding(next, Arrays.asList(other)));
    assertNull("never a text the decision that waits does not sign", kept.of(next, Arrays.asList(other), now));
    kept.answered(other, results(DANA, "queued"));
    assertEquals("{}", kept.json());
    // neither other words on the same card nor the same words on another card are what he signed here
    AskCard first = card(DANA, null);
    sign(first, own("The first one."));
    for (Circles.Write w2 : new Circles.Write[] {write(first.leaves(own("Other words."), flow.log.heads().get("approvers"), now), DANA),
      write(next.leaves(own("The first one."), flow.log.heads().get("approvers"), now), DANA)}) assertNull(kept.of(first, Arrays.asList(w2), now));
  }

  /** The card is drawn again while his answer still waits on this phone (a calendar turn): the decision is the same one. */
  @Test public void aNewCardUnderAWaitingAnswerStillShowsIt () throws Exception {
    Circles.Write w = sign(card(DANA, null), own("I will tell you on Monday."));
    AskCard redrawn = redrawn(DANA, null);
    assertNotEquals(card(DANA, null).cardSha, redrawn.cardSha);
    assertTrue(SignedAnswers.deciding(redrawn, Arrays.asList(w)));
    assertEquals("I will tell you on Monday.", kept.of(redrawn, Arrays.asList(w), now).text);
    assertEquals("signed again at new heads, it is the same decision", "I will tell you on Monday.", kept.of(redrawn, Arrays.asList(w.resignedAs(w.body)), now).text);
    // and when the server then says that the card changed, the new draft is a draft
    kept.answered(w, results(DANA, "changed"));
    assertNull(kept.of(redrawn, NONE, now));
  }

  @Test public void aBatchKeepsEachAndDropsOnlyTheRefused () throws Exception {
    AskCard dana = card(DANA, null), tomas = card(TOMAS, null);
    List<Map<String, Object>> leaves = new ArrayList<>();
    for (AskCard c : new AskCard[] {dana, tomas}) {
      kept.put(c, c.refusal(), now);
      leaves.addAll(c.leaves(c.refusal(), flow.log.heads().get("approvers"), now));
    }
    Circles.Write w = write(leaves, DANA + "," + TOMAS);
    assertEquals(dana.refusal().text, kept.of(dana, Arrays.asList(w), now).text);
    assertEquals(tomas.refusal().text, kept.of(tomas, Arrays.asList(w), now).text);
    kept.answered(w, results(DANA, "queued", TOMAS, "changed"));
    assertEquals(dana.refusal().text, kept.of(card(DANA, "queued"), NONE, now).text);
    assertNull(kept.of(card(TOMAS, "queued"), NONE, now));
  }

  @Test public void itGoesAfterEightDaysAndABrokenCopyIsNoCrash () throws Exception {
    Circles.Write w = sign(card(DANA, null), own("One."));
    kept.answered(w, results(DANA, "queued"));
    AskCard c = card(DANA, "sent");
    assertNotNull(kept.of(c, NONE, now + 8 * DAY));
    assertNull(kept.of(c, NONE, now + 8 * DAY + 1));
    assertEquals("{}", kept.json());
    for (String bad : new String[] {null, "", "{", "[]", "{\"" + DANA + "\": 3}", "{\"" + DANA + "\": {\"text\": \"One.\", \"taken\": true}}"})
      assertNull(bad, SignedAnswers.read(bad).of(c, NONE, now));
    Circles.Write unread = new Circles.Write("POST", Circles.DECISIONS, "{", DANA, "");
    assertFalse(SignedAnswers.deciding(c, Arrays.asList(unread)));
    assertFalse(kept.answered(unread, "{"));
  }
}
