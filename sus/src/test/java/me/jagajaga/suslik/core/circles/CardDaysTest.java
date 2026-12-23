/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import me.jagajaga.suslik.core.SusException;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Which asks still wait for him (docs/CIRCLES.md §8.4): the ones whose answer is not on its way; and when a card drafted
 * again is one he must look at again.
 */
// feature: asks.list, asks.decide
public class CardDaysTest {
  private static final String DANA = "ak_DANAAVAIL00000001";

  private final CardRulesTest t = new CardRulesTest();
  private final long now = System.currentTimeMillis();

  @Before public void world () throws Exception {
    t.world();
  }

  /** [ask]'s card with [k], [v]… changed, signed again. */
  private JSONObject with (String ask, Object... kv) throws Exception {
    JSONObject it = CardRulesTest.item(ask);
    Map<String, Object> card = CardRulesTest.obj(it);
    for (int i = 0; i < kv.length; i += 2) card.put((String) kv[i], kv[i + 1]);
    return CardRulesTest.resigned(it, card);
  }

  private static Map<String, Object> sender (AskCard c, AskCard.Send s, long at) {
    return c.leaves(s, "h", at).get(1);
  }

  // ------------------------------------------------------------------------------------------ what still waits for him

  @Test public void anAnswerThatCameBackWaitsForHimAgain () throws Exception {
    for (String state : new String[] {"undone", "changed", "expired", "refused", "denied", "new one"}) {
      AskCard c = decided(state);
      assertTrue(state, c.open());
      assertEquals(state, 1, AsksCount.of(Collections.singletonList(c), Collections.emptyList(), a -> false).waiting);
      assertEquals(state, 1, (int) DigestGroups.count(Collections.singletonList(c), a -> false).get(DigestGroups.group(c.readyCode)));
    }
    for (String state : new String[] {"queued", "undoing", "suspended", "sent"}) {
      AskCard c = decided(state);
      assertFalse(state, c.open());
      assertNull(state, c.cardSend(now));
      assertEquals(state, 0, AsksCount.of(Collections.singletonList(c), Collections.emptyList(), a -> false).waiting);
      for (int n : DigestGroups.count(Collections.singletonList(c), a -> false).values()) assertEquals(state, 0, n);
    }
  }

  private AskCard decided (String state) throws Exception {
    JSONObject it = new JSONObject(CardRulesTest.item(DANA).toString());
    it.put("decided", new JSONObject().put("state", state).put("slot_at", JSONObject.NULL).put("line", "a line"));
    return t.verify(it, null);
  }

  /** A card drafted again that reads the same needs no second look; any other does. */
  @Test public void theSameDraftAgainIsNoChange () throws Exception {
    AskCard c = t.verify(CardRulesTest.item(DANA), null);
    AskCard again = t.verify(with(DANA, "export_seq", 99L), null);
    assertFalse("another card", c.cardSha.equals(again.cardSha));
    assertTrue(c.sameDraft(again, now));
    JSONObject it = CardRulesTest.item(DANA);
    Map<String, Object> card = CardRulesTest.obj(it);
    List<Object> parts = new ArrayList<>(Dcbor.list(card.get("parts"), "parts"));
    Map<String, Object> p = new LinkedHashMap<>(AskCard.map(parts.get(0)));
    p.put("reason", "hold");
    parts.set(0, p);
    card.put("parts", parts);
    assertFalse("a part that says another thing", c.sameDraft(t.verify(CardRulesTest.resigned(it, card), null), now));
  }

  /** [ask]'s card of the question [text] from [asker], with nothing drafted for it. */
  private AskCard undrafted (String ask, String asker, String person, String text) throws Exception {
    JSONObject it = CardRulesTest.item(DANA);
    Map<String, Object> card = CardRulesTest.obj(it), q = DemoCircles.m("text", text, "owner_only", false, "lang", "en", "tz", "Europe/Lisbon");
    card.put("question", DemoCircles.m("ask", q, "ask_sha256", Proto.askSha256(q), "assertion",
      Assertion.make(DemoCircles.key("passkey:" + asker), q, DemoCircles.HOST, Proto.b64u(new byte[16]), (Long) card.get("received_at"))));
    for (String k : new String[] {"parse", "body", "flag"}) card.put(k, null);
    card.put("ask", ask);
    card.put("parts", new ArrayList<>());
    card.put("asker", asker);
    card.put("person", person);
    AskCard c = t.verify(CardRulesTest.resigned(it, card), null);
    assertTrue(c.failure + " " + c.failureDetail, c.ok());
    return c;
  }

  /** His own answer is signed for the question he read: the same id under another one is no same draft, with nothing drafted for either. */
  @Test public void anotherQuestionUnderTheSameIdIsAChange () throws Exception {
    AskCard c = undrafted(DANA, DemoCircles.AS_DANA, DemoCircles.DANA, "Lunch on Friday?");
    assertTrue(c.sameDraft(undrafted(DANA, DemoCircles.AS_DANA, DemoCircles.DANA, "Lunch on Friday?"), now));
    assertFalse("another question", c.sameDraft(undrafted(DANA, DemoCircles.AS_DANA, DemoCircles.DANA, "Can I tell Ines?"), now));
    assertFalse("another asker", c.sameDraft(undrafted(DANA, DemoCircles.AS_TOMAS, DemoCircles.TOMAS, "Lunch on Friday?"), now));
  }

  /** One day is written once, and as the answer above it has it: desk-core's own words and dash, in his language. */
  @Test public void aWarningsDaysReadAsTheAnswersDo () throws Exception {
    CircleWords en = CircleWords.of("en"), ru = CircleWords.of("ru");
    assertEquals("Wed 23 Dec", en.days("2026-12-23", "2026-12-23").replace('\u00a0', ' '));
    assertEquals("ср, 23 дек", ru.days("2026-12-23", "2026-12-23").replace('\u00a0', ' '));
    assertEquals("Wed 23 Dec–Fri 25 Dec", en.days("2026-12-23", "2026-12-25").replace('\u00a0', ' '));
    assertEquals("ср, 23 дек – пт, 25 дек", ru.days("2026-12-23", "2026-12-25").replace('\u00a0', ' '));
    assertEquals("a day never breaks over two lines", "Wed\u00a023\u00a0Dec", en.days("2026-12-23", "2026-12-23"));
    for (String none : new String[] {null, "", "soon"}) {
      assertNull(en.days(none, "2026-12-23"));
      assertNull(en.days("2026-12-23", none));
    }
    for (String code : new String[] {"blocking_run", "cross_reader", "union"}) for (CircleWords cw : new CircleWords[] {en, ru}) {
      String one = cw.risk(code, "Dana", "2026-12-23", "2026-12-23", 1), two = cw.risk(code, "Dana", "2026-12-23", "2026-12-25", 3);
      assertTrue(one, one.endsWith(" " + cw.days("2026-12-23", "2026-12-23")) && !one.contains("{"));
      assertTrue(two, two.endsWith(" " + cw.days("2026-12-23", "2026-12-25")) && !two.contains("{"));
    }
    String today = java.time.LocalDate.now().toString(), body = en.days(today, today).replace('\u00a0', ' ');
    assertEquals("the form of the demo's answers, which are desk-core's", DemoCircles.dayWords(0).replace('\u00a0', ' '), body);
  }

  @Test public void aReasonThisVersionDoesNotKnowLeavesHisOwnWords () throws Exception {
    for (String lang : new String[] {"en", "ru"}) {
      CircleWords cw = CircleWords.of(lang);
      assertEquals(cw.get("ready.no_draft"), cw.reason("made_up_later", "Dana"));
      assertEquals(cw.get("ready.no_draft"), cw.ready("made_up_later", "Dana"));
    }
    JSONObject it = CardRulesTest.item(DANA);
    Map<String, Object> card = CardRulesTest.obj(it);
    List<Object> parts = new ArrayList<>(Dcbor.list(card.get("parts"), "parts"));
    Map<String, Object> p = new LinkedHashMap<>(AskCard.map(parts.get(0)));
    p.put("status", "none");
    p.put("reason", "made_up_later");
    parts.set(0, p);
    card.put("parts", parts);
    AskCard c = t.verify(CardRulesTest.resigned(it, card), null);
    assertTrue("shown, not hidden", c.ok() && c.open());
    assertEquals("no_draft", c.readyCode);
    AskCard.Send own = new AskCard.Send();
    own.kind = "owner";
    own.ownerText = "I will tell you on Monday.";
    assertEquals(2, c.leaves(own, "h", now).size());
  }

  /** A 200 can still say no: every result but `queued` is an answer that does not go. */
  /** A question the model did not read yet, or never will: said as that, never as the asker's wish for no AI. */
  @Test public void aQuestionNobodyReadSaysSo () throws Exception {
    for (String code : new String[] {"unread", "unreadable", "owner_only"}) {
      JSONObject it = CardRulesTest.item(DANA);
      Map<String, Object> card = CardRulesTest.obj(it);
      card.put("parse", null);
      card.put("parts", new ArrayList<>());
      card.put("suggestion", null);
      card.put("risk", new ArrayList<>());
      card.put("ready", false);
      card.put("ready_reason", code);
      AskCard c = t.verify(CardRulesTest.resigned(it, card), null);
      assertTrue(code + " " + c.failure + " " + c.failureDetail, c.ok());
      assertFalse("only the asker's own choice", c.noAi());
      assertNull("nothing to send in one tap", c.cardSend(now));
      if ("owner_only".equals(code)) continue;   // his ask did not choose it: not said on desk-core's word alone
      assertEquals(code, c.readyCode);
      assertEquals(CircleWords.of("en").get("ready." + code), CircleWords.of("en").ready(c.readyCode, "Dana"));
      assertEquals(DigestGroups.NEEDS_ANSWER, DigestGroups.group(c.readyCode));
      AskCard.Send own = new AskCard.Send();
      own.kind = "owner";
      own.ownerText = "I will tell you on Monday.";
      assertEquals("his own words go", "owner", sender(c, own, now).get("kind"));
    }
  }

  @Test public void aDecisionsResultsAreRead () {
    assertTrue(Circles.unsent("{\"results\": [{\"ask\": \"ak_A\", \"state\": \"queued\"}]}").isEmpty());
    Map<String, String> no = Circles.unsent("{\"results\": [{\"ask\": \"ak_A\", \"state\": \"queued\"}, {\"ask\": \"ak_B\", \"state\": \"changed\", \"code\": \"stale_card\"}, {\"ask\": \"ak_C\", \"state\": \"refused\"}, {\"ask\": \"ak_D\"}]}");
    assertEquals("{ak_B=changed, ak_C=refused, ak_D=}", no.toString());
    for (String odd : new String[] {null, "", "{}", "{\"results\": null}"}) assertTrue(Circles.unsent(odd).isEmpty());
  }

  /** The demo's states for the captures show what they are named for. */
  @Test public void theDemosOtherStates () throws Exception {
    AskCard was = t.verify(CardRulesTest.item(DANA), null);
    assertTrue(DemoCircles.setState("redrafted"));
    AskCard dana = t.verify(CardRulesTest.item(DANA), null);
    assertTrue(dana.failure + " " + dana.failureDetail, dana.ok() && dana.showsSuggestion(now));
    assertTrue("the same question", was.sameDraft(dana, now));
    assertFalse("written again, in other words", was.sameSuggestion(dana));
    assertTrue(DemoCircles.setState("unread"));
    assertEquals("unread", t.verify(CardRulesTest.item(DANA), null).readyCode);
    assertTrue(DemoCircles.setState("nonames"));
    assertFalse(DemoCircles.words().has("contour.name.confirm"));
    assertTrue(DemoCircles.setState("ready"));
    assertTrue(DemoCircles.words().has("contour.name.confirm"));
    assertTrue(DemoCircles.setState("failing"));
    assertTrue(DemoCircles.answer("POST", Circles.CHANGES, "{}") instanceof SusException);
    assertTrue(DemoCircles.setState("ready"));
  }
}
