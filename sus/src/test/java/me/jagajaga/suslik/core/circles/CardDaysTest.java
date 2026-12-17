/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import me.jagajaga.suslik.core.SusException;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The days a draft tells (docs/CIRCLES.md §8.4): only the day signer's statement says whether they may go, how, or not
 * yet; desk-core's `risk` never does. And which asks still wait for him: the ones whose answer is not on its way.
 */
// feature: asks.list, asks.decide
public class CardDaysTest {
  private static final String DANA = "ak_DANAAVAIL00000001", TOMAS = "ak_TOMASWHERE000002";

  private final CardRulesTest t = new CardRulesTest();
  private final long now = System.currentTimeMillis();
  private String from, to;

  @Before public void world () throws Exception {
    t.world();
    Map<String, Object> f = flag(CardRulesTest.obj(CardRulesTest.item(DANA)));
    from = (String) f.get("from");
    to = (String) f.get("to");
  }

  private static Map<String, Object> flag (Map<String, Object> card) {
    return new LinkedHashMap<>(AskCard.map(AskCard.map(card.get("flag")).get("obj")));
  }

  /** [ask]'s card with the day signer's statement changed by [k], [v]…; a null statement is none at all. */
  private JSONObject with (String ask, Object risk, Object... kv) throws Exception {
    JSONObject it = CardRulesTest.item(ask);
    Map<String, Object> card = CardRulesTest.obj(it);
    if (kv == null) card.put("flag", null);
    else {
      Map<String, Object> f = flag(card);
      for (int i = 0; i < kv.length; i += 2) f.put((String) kv[i], kv[i + 1]);
      card.put("flag", DemoCircles.signedObj("day-signer", "flags", f));
    }
    if (risk != null) card.put("risk", risk);
    return CardRulesTest.resigned(it, card);
  }

  private static List<Object> risk (String code, boolean blocking) {
    return new ArrayList<>(Collections.singletonList(DemoCircles.m("code", code, "dates", new ArrayList<>(), "blocking", blocking)));
  }

  private static Map<String, Object> sender (AskCard c, AskCard.Send s, long at) {
    return c.leaves(s, "h", at).get(1);
  }

  private static void unchecked (AskCard c, long at) {
    assertFalse(c.sendableInOneTap(at));
    for (AskCard.Send s : Arrays.asList(new AskCard.Send(), c.partial())) {
      if (s == null) continue;
      try {
        sender(c, s, at);
        fail("a draft whose days nobody vouches for was signed");
      } catch (ProtoException e) {
        assertTrue(e.getMessage(), e.getMessage().startsWith("days_unchecked"));
      }
    }
    // his own words and a polite no tell nothing of them
    AskCard.Send own = new AskCard.Send();
    own.kind = "owner";
    own.ownerText = "I will tell you on Monday.";
    own.check = "c0";
    assertFalse(sender(c, own, at).containsKey("flagged"));
    if (c.refusal() != null) assertFalse(sender(c, c.refusal(), at).containsKey("flagged"));
  }

  @Test public void aClearStatementSendsItAndNamesNoFlag () throws Exception {
    AskCard c = t.verify(CardRulesTest.item(DANA), null);
    assertEquals(AskCard.Days.CLEAR, c.days(now));
    assertTrue(c.ready);
    assertFalse(c.signsAlone(now));
    assertNull(c.warnedDays(now));
    assertFalse(sender(c, new AskCard.Send(), now).containsKey("flagged"));
  }

  @Test public void aWarnedOneGoesAloneUnderItsWarning () throws Exception {
    AskCard c = t.verify(with(DANA, null, "flag", true), null);
    assertEquals(AskCard.Days.WARNED, c.days(now));
    assertFalse(c.ready);
    assertEquals("blocking", c.readyCode);
    assertTrue(c.signsAlone(now));
    assertTrue("it can still be sent, alone", c.sendableInOneTap(now));
    assertArrayEquals(new String[] {from, to}, c.warnedDays(now));
    AskCard short1 = t.verify(with(DANA, null, "flag", true, "not_after", now + 60_000L), null);
    assertEquals("the page looks again when a warning runs out too", now + 60_000L, short1.daysUntil(now));
    List<Map<String, Object>> leaves = c.leaves(new AskCard.Send(), "h", now);
    assertEquals(true, leaves.get(1).get("flagged"));
    assertEquals(Circles.DECIDE1, Circles.decideOp(leaves));
    // the warning is about the statement's days, also when they reach past the card's
    AskCard wide = t.verify(with(DANA, null, "flag", true, "from", "2020-01-01", "to", "2099-12-31"), null);
    assertArrayEquals(new String[] {"2020-01-01", "2099-12-31"}, wide.warnedDays(now));
  }

  /** desk-core may be wrong either way: what counts is what the sender checks, the day signer's own statement. */
  @Test public void theStatementWinsOverTheCardsRisk () throws Exception {
    AskCard clear = t.verify(with(DANA, risk("blocking_run", true)), null);
    assertTrue(clear.ready);
    assertFalse(clear.signsAlone(now));
    assertFalse(sender(clear, new AskCard.Send(), now).containsKey("flagged"));
    AskCard warned = t.verify(with(DANA, risk("blocking_run", false), "flag", true), null);
    assertFalse(warned.ready);
    assertEquals(true, sender(warned, new AskCard.Send(), now).get("flagged"));
    AskCard none = t.verify(with(DANA, new ArrayList<>(), (Object[]) null), null);
    unchecked(none, now);
  }

  @Test public void noStatementOverAllItsDaysIsStillBeingChecked () throws Exception {
    List<JSONObject> cards = new ArrayList<>();
    cards.add(with(DANA, null, (Object[]) null));
    cards.add(with(DANA, null, "from", "2099-01-01", "to", "2099-12-31"));
    cards.add(with(DANA, null, "from", "2020-01-01", "to", "2020-12-31"));
    cards.add(with(DANA, null, "flag", "false"));
    for (JSONObject it : cards) {
      AskCard c = t.verify(it, null);
      assertTrue("no failed check", c.ok());
      assertEquals(AskCard.Days.CHECKING, c.days(now));
      assertEquals("checking", c.readyCode);
      unchecked(c, now);
    }
    // one that is another person's, or signed by another key, is a failed check
    AskCard other = t.verify(with(DANA, null, "person", DemoCircles.TOMAS), null);
    assertEquals(AskCard.Failure.FLAG, other.failure);
    assertEquals(AskCard.Days.CHECKING, other.days(now));
  }

  /** Two things keep such a draft out of a batch, and either is enough: it is not ready, and its days are not checked. */
  @Test public void oneStillBeingCheckedNeverGoesWithOthers () throws Exception {
    AskCard c = t.verify(with(DANA, null, (Object[]) null), null);
    assertEquals(AskCard.Days.CHECKING, c.days(now));
    assertFalse(c.goesTogether(now));
    c.ready = true;
    assertFalse("also when something else calls it ready", c.goesTogether(now));
    AskCard clear = t.verify(CardRulesTest.item(DANA), null);
    assertTrue("a checked one goes", clear.goesTogether(now));
    clear.ready = false;
    assertFalse("but not before it is ready", clear.goesTogether(now));
  }

  /** A draft that answers two ranges tells the days of both, whichever comes first. */
  @Test public void theStatementCoversEveryRange () throws Exception {
    for (String day : new String[] {"2001-01-01", "2099-01-01"}) for (boolean first : new boolean[] {true, false}) for (boolean covers : new boolean[] {true, false}) {
      JSONObject it = covers ? with(DANA, null, "from", "2000-01-01", "to", "2099-12-31") : CardRulesTest.item(DANA);
      Map<String, Object> card = CardRulesTest.obj(it), part = AskCard.map(Dcbor.list(card.get("parts"), "parts").get(0)), more = new LinkedHashMap<>(part);
      more.put("range", DemoCircles.m("from", day, "to", day));
      card.put("parts", new ArrayList<Object>(first ? Arrays.asList(more, part) : Arrays.asList(part, more)));
      assertEquals(day + first, covers ? AskCard.Days.CLEAR : AskCard.Days.CHECKING, t.verify(CardRulesTest.resigned(it, card), null).days(now));
    }
  }

  @Test public void anEndedStatementStopsItAlsoWhileItIsOnScreen () throws Exception {
    AskCard c = t.verify(with(DANA, null, "not_after", now + 60_000L), null);
    assertTrue(c.ready);
    assertEquals(now + 60_000L, c.daysUntil(now));
    assertEquals(AskCard.Days.CHECKED_AGAIN, c.days(now + 60_000L));
    assertEquals(0, c.daysUntil(now + 60_000L));
    unchecked(c, now + 60_000L);
    AskCard late = t.verify(with(DANA, null, "flag", true, "not_after", now - 1), null);
    assertEquals("checked_again", late.readyCode);
    unchecked(late, now);
  }

  @Test public void whereHeIsTellsDaysToo () throws Exception {
    AskCard c = t.verify(CardRulesTest.item(TOMAS), null);
    assertEquals(AskCard.Days.CLEAR, c.days(now));
    unchecked(t.verify(with(TOMAS, null, (Object[]) null), null), now);
  }

  /** No receipt says that an answer of his ever reached them: the card's own risk says whether it is their first. */
  @Test public void withoutAReceiptItIsNeverReady () throws Exception {
    JSONObject it = new JSONObject(CardRulesTest.item(DANA).toString());
    it.put("receipt", JSONObject.NULL);
    assertEquals("blocking", t.verify(it, null).readyCode);
    JSONObject first = with(DANA, risk("first_ask", false));
    first.put("receipt", JSONObject.NULL);
    AskCard c = t.verify(first, null);
    assertEquals("first_ask", c.readyCode);
    assertFalse(c.ready);
  }

  // ------------------------------------------------------------------------------------------ what still waits for him

  @Test public void anAnswerThatCameBackWaitsForHimAgain () throws Exception {
    for (String state : new String[] {"undone", "changed", "expired", "refused", "denied", "new one"}) {
      AskCard c = decided(state);
      assertTrue(state, c.open());
      assertTrue(state, c.ready);
      assertTrue(state, c.sendableInOneTap(now));
      assertEquals(state, 1, AsksCount.of(Collections.singletonList(c), Collections.emptyList(), a -> false).waiting);
      assertEquals(state, 1, (int) DigestGroups.count(Collections.singletonList(c), a -> false).get(DigestGroups.READY));
    }
    for (String state : new String[] {"queued", "undoing", "suspended", "sent"}) {
      AskCard c = decided(state);
      assertFalse(state, c.open());
      assertFalse(state, c.ready);
      assertFalse(state, c.sendableInOneTap(now));
      assertEquals(state, 0, AsksCount.of(Collections.singletonList(c), Collections.emptyList(), a -> false).waiting);
      for (int n : DigestGroups.count(Collections.singletonList(c), a -> false).values()) assertEquals(state, 0, n);
    }
  }

  private AskCard decided (String state) throws Exception {
    JSONObject it = new JSONObject(CardRulesTest.item(DANA).toString());
    it.put("decided", new JSONObject().put("state", state).put("slot_at", JSONObject.NULL).put("line", "a line"));
    return t.verify(it, null);
  }

  /** "Send N ready": only open, ready cards whose days are clear now, whatever they were when the page opened. */
  @Test public void onlyClearCardsGoTogether () throws Exception {
    AskCard c = t.verify(with(DANA, null, "not_after", now + 60_000L), null);
    assertTrue(c.goesTogether(now));
    assertFalse("its statement ran out on screen", c.goesTogether(now + 60_000L));
    assertFalse(t.verify(with(DANA, null, "flag", true), null).goesTogether(now));
    assertTrue(decided("undone").goesTogether(now));
    for (String state : new String[] {"queued", "undoing", "suspended", "sent"}) assertFalse(state, decided(state).goesTogether(now));
  }

  /** A card drafted again that reads the same needs no second look; any other does. */
  @Test public void theSameDraftAgainIsNoChange () throws Exception {
    AskCard c = t.verify(CardRulesTest.item(DANA), null);
    AskCard again = t.verify(with(DANA, null, "export_seq", 99L), null);
    assertFalse("another card", c.cardSha.equals(again.cardSha));
    assertTrue(c.sameDraft(again, now));
    assertFalse("now with a warning", c.sameDraft(t.verify(with(DANA, null, "flag", true), null), now));
    assertFalse("now being checked", c.sameDraft(t.verify(with(DANA, null, (Object[]) null), null), now));
    AskCard warned = t.verify(with(DANA, null, "flag", true), null);
    assertFalse("about other days", warned.sameDraft(t.verify(with(DANA, null, "flag", true, "to", "2099-12-31"), null), now));
    for (String what : new String[] {"text", "preview", "none", "part"}) {
      JSONObject it = CardRulesTest.item(DANA);
      Map<String, Object> card = CardRulesTest.obj(it);
      Map<String, Object> body = new LinkedHashMap<>(AskCard.map(card.get("body")));
      if (what.equals("part")) {
        List<Object> parts = new ArrayList<>(Dcbor.list(card.get("parts"), "parts"));
        Map<String, Object> p = new LinkedHashMap<>(AskCard.map(parts.get(0)));
        p.put("reason", "hold");
        parts.set(0, p);
        card.put("parts", parts);
      } else if (what.equals("none")) card.put("body", null);
      else {
        body.put(what, "Something else.");
        card.put("body", body);
      }
      assertFalse(what, c.sameDraft(t.verify(CardRulesTest.resigned(it, card), null), now));
    }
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

  /** What he reads before the fingerprint has the warning too, and a draft without its word is not signed. */
  @Test public void thePromptSaysTheWarning () throws Exception {
    AskCard c = t.verify(with(DANA, null, "flag", true, "from", "2020-01-01", "to", "2099-12-31"), null);
    List<String> lines = new ArrayList<>();
    for (Signing.Line l : TestLog.signing(t.log).decision(c, new AskCard.Send()).lines) lines.add(l.title);
    String want = CircleWords.of("en").get("risk.blocking_run", "from", "Wed\u00a01\u00a0Jan", "to", "Thu\u00a031\u00a0Dec");
    assertTrue(lines + "", lines.contains(want));
    lines.clear();
    for (Signing.Line l : TestLog.signing(t.log).decision(t.verify(CardRulesTest.item(DANA), null), new AskCard.Send()).lines) lines.add(l.title);
    assertFalse(lines + "", lines.stream().anyMatch(x -> x.startsWith("Something on these days")));
    try {
      Signing.warning(CircleWords.of("en"), c, "Dana", new String[] {"2026-12-23", "soon"});
      fail("a warning that can't name its days");
    } catch (Signing.Refused e) { assertEquals(Signing.NO_LINE, e.code); }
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
    card.put("body", null);
    card.put("flag", null);
    AskCard c = t.verify(CardRulesTest.resigned(it, card), null);
    assertTrue("shown, not hidden", c.ok() && c.open());
    assertEquals("no_draft", c.readyCode);
    AskCard.Send own = new AskCard.Send();
    own.kind = "owner";
    own.ownerText = "I will tell you on Monday.";
    own.check = "c0";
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
      card.put("body", null);
      card.put("flag", null);
      card.put("risk", new ArrayList<>());
      card.put("ready", false);
      card.put("ready_reason", code);
      AskCard c = t.verify(CardRulesTest.resigned(it, card), null);
      assertTrue(code + " " + c.failure + " " + c.failureDetail, c.ok());
      assertFalse("only the asker's own choice", c.noAi());
      assertFalse(c.ready);
      assertFalse(c.sendableInOneTap(now));
      if ("owner_only".equals(code)) continue;   // his ask did not choose it: not said on desk-core's word alone
      assertEquals(code, c.readyCode);
      assertEquals(CircleWords.of("en").get("ready." + code), CircleWords.of("en").ready(c.readyCode, "Dana"));
      assertEquals(DigestGroups.NEEDS_ANSWER, DigestGroups.group(c.readyCode));
      AskCard.Send own = new AskCard.Send();
      own.kind = "owner";
      own.ownerText = "I will tell you on Monday.";
      own.check = "c0";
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
    assertTrue(DemoCircles.setState("days"));
    AskCard dana = t.verify(CardRulesTest.item(DANA), null), tomas = t.verify(CardRulesTest.item(TOMAS), null);
    assertEquals("blocking", dana.readyCode);
    assertEquals("checking", tomas.readyCode);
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

  @Test public void theDemosCardsHaveTheirStatements () throws Exception {
    JSONArray a = AsksFlowTest.get(Circles.ASKS).getJSONArray("cards");
    for (int i = 0; i < a.length(); i++) {
      AskCard c = t.verify(a.getJSONObject(i), null);
      if (c.ok()) assertTrue(c.ask(), c.daysChecked(now));
    }
  }
}
