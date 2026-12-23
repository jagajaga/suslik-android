/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the drafter wrote (suslik#245, PROTOCOL.md §9 Draft, §10 `suggestion`), as a card carries it: shown only when
 * desk-llm-proxy's key signed it for this very ask and asker and its text is canonical and short enough, as desk-core
 * checks it again; anything else is "failed" and its text never reaches the card. Fixtures are the demo front desk's
 * cards with the field changed and the card signed again by desk-core (whose key the demo holds), so only the draft's
 * own checks can refuse them.
 */
// feature: asks.list, asks.decide
public class SuggestionTest {
  final String today = new SimpleDateFormat("yyyy-MM-dd").format(new Date());
  CircleLog log;
  AskCard.Keys keys;

  @Before public void world () throws Exception {
    DemoCircles.setState("ready");
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    keys = new AsksFlowTest().keys();
  }

  private JSONObject item (String ask) throws Exception {
    JSONArray a = AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("cards");
    for (int i = 0; i < a.length(); i++) {
      JSONObject o = a.getJSONObject(i);
      if (o.getJSONObject("card").getJSONObject("obj").getString("ask").equals(ask)) return o;
    }
    throw new AssertionError(ask);
  }

  private AskCard verify (JSONObject item) {
    return AskCard.verify(item, log, keys, System.currentTimeMillis(), today);
  }

  private static Map<String, Object> obj (JSONObject item) throws Exception {
    return new LinkedHashMap<>(Dcbor.map(Dcbor.fromJsonValue(item.getJSONObject("card").getJSONObject("obj")), "card"));
  }

  /** [item] with its card's `suggestion` replaced by [s] and the card signed again by desk-core. */
  private static JSONObject with (JSONObject item, Object s) throws Exception {
    Map<String, Object> card = obj(item);
    card.put("suggestion", s);
    JSONObject out = new JSONObject(item.toString());
    out.put("card", Dcbor.toJson(DemoCircles.signedObj("desk-core", "card", card)));
    out.put("card_sha256", Proto.dhash(card));
    return out;
  }

  /** A draft for [item]'s ask and asker, with [change] applied, signed by [by]'s key. */
  private static Map<String, Object> draft (JSONObject item, String by, Object... change) throws Exception {
    Map<String, Object> card = obj(item);
    Map<String, Object> d = DemoCircles.m("v", 1L, "k", "draft", "ask_sha256", Dcbor.map(card.get("question"), "q").get("ask_sha256"), "asker", card.get("asker"),
      "context_sha256", "ab".repeat(32), "dropped", 0L, "kind", "answer", "why", null, "text", "I'm free that evening.", "preview", null, "lang", "en",
      "used", DemoCircles.l("d:x"), "missing", DemoCircles.l(), "model", "test", "at", 1L);
    for (int i = 0; i + 1 < change.length; i += 2) d.put((String) change[i], change[i + 1]);
    Map<String, Object> signed = DemoCircles.signedObj(by, "draft", d);
    signed.put("by", "desk-llm-proxy");
    return DemoCircles.m("state", "ready", "why", null, "signed", signed);
  }

  @Test public void theDemosCardsCarryWhatTheDrafterWroteInHisVoice () throws Exception {
    AskCard dana = verify(item("ak_DANAAVAIL00000001"));
    assertTrue(dana.failure + " " + dana.failureDetail, dana.ok());
    AskCard.Suggestion s = dana.suggestion();
    assertTrue(s.isReady());
    assertEquals("answer", s.kind);
    assertTrue("first person, not \"Alex's evening\": " + s.text, s.text.startsWith("Yes, I'm free on ") && !s.text.contains("Alex"));
    assertFalse("at Close friends' level: no times", s.text.contains("18:00"));
    assertEquals(Canonical.form(s.text), s.text);
    List<String[]> from = dana.suggestionFrom();
    assertEquals(1, from.size());
    assertEquals("calendar", from.get(0)[0]);
    assertEquals(from.get(0)[1], from.get(0)[2]);
    // Work learns the country only
    AskCard tomas = verify(item("ak_TOMASWHERE000002"));
    assertEquals("travel", tomas.suggestionFrom().get(0)[0]);
    assertTrue(tomas.suggestion().text.contains("Marvelia") && tomas.suggestion().text.startsWith("I'll be away"));
    // no Spanish pack: in his language, from his own words, with no days
    AskCard ines = verify(item("ak_INESBOOK0000004"));
    assertEquals(DemoCircles.ownerLang(), ines.suggestion().lang);
    assertNull(ines.suggestion().preview);
    assertArrayEquals(new String[] {"own_parts", null, null}, ines.suggestionFrom().get(0));
  }

  @Test public void aDraftStillBeingWrittenOrOneThatToldNothingSaysSo () throws Exception {
    JSONObject tomas = item("ak_TOMASWHERE000002");
    AskCard holding = verify(with(tomas, draft(tomas, "desk-llm-proxy", "kind", "holding", "text", "None of those times work for me, sorry.",
      "used", DemoCircles.l(), "missing", DemoCircles.l("calendar"))));
    assertEquals("holding", holding.suggestion().kind);
    assertTrue("it tells no row: \"Suggested by Suslik\"", holding.suggestionFrom().isEmpty());
    assertEquals(Collections.singletonList("calendar"), holding.suggestion().missing);
    DemoCircles.setState("unread");
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    AskCard drafting = verify(item("ak_DANAAVAIL00000001"));
    assertEquals("drafting", drafting.suggestion().state);
    assertTrue(drafting.suggestionFrom().isEmpty());
  }

  @Test public void onlyTheProxysDraftForThisAskAndAskerIsShown () throws Exception {
    JSONObject dana = item("ak_DANAAVAIL00000001");
    AskCard ok = verify(with(dana, draft(dana, "desk-llm-proxy")));
    assertTrue(ok.ok());
    assertEquals("I'm free that evening.", ok.suggestion().text);
    String[][] refused = {{"desk-core", "k", "draft"}, {"desk-llm-proxy", "k", "parse"}, {"desk-llm-proxy", "ask_sha256", "00".repeat(32)},
      {"desk-llm-proxy", "asker", "as_tomas7ve"}};
    for (String[] r : refused) {
      AskCard c = verify(with(dana, draft(dana, r[0], r[1], r[2])));
      assertTrue("the card itself still verifies: " + c.failure, c.ok());
      assertEquals(Arrays.toString(r), "failed", c.suggestion().state);
      assertEquals("model", c.suggestion().why);
      assertNull("its text never reaches the card", c.suggestion().text);
    }
    // the text changed after the proxy signed it
    Map<String, Object> s = draft(dana, "desk-llm-proxy");
    Map<String, Object> signed = new LinkedHashMap<>(Dcbor.map(s.get("signed"), "signed"));
    Map<String, Object> o = new LinkedHashMap<>(Dcbor.map(signed.get("obj"), "obj"));
    o.put("text", "I'm free all week.");
    signed.put("obj", o);
    s.put("signed", signed);
    assertEquals("model", verify(with(dana, s)).suggestion().why);
  }

  @Test public void aDraftsTextIsCanonicalAndShort () throws Exception {
    JSONObject dana = item("ak_DANAAVAIL00000001");
    Object[][] unsafe = {{"text", "I'm  free."}, {"text", "I'm free\u00a0then."}, {"text", ""}, {"preview", "Я  свободен."}, {"lang", null}, {"kind", "maybe"},
      {"text", new String(new char[AskCard.Suggestion.MAX_TEXT + 1]).replace('\0', 'a')}};
    for (Object[] u : unsafe) assertEquals(Arrays.toString(u), "unsafe_text", verify(with(dana, draft(dana, "desk-llm-proxy", u[0], u[1]))).suggestion().why);
    assertTrue("1200 is still one", verify(with(dana, draft(dana, "desk-llm-proxy", "text", new String(new char[AskCard.Suggestion.MAX_TEXT]).replace('\0', 'a')))).suggestion().isReady());
    // the proxy's own no: no text, and its why
    AskCard none = verify(with(dana, draft(dana, "desk-llm-proxy", "kind", null, "why", "unsafe_text", "text", null)));
    assertEquals("unsafe_text", none.suggestion().why);
    assertEquals("model", verify(with(dana, draft(dana, "desk-llm-proxy", "kind", null, "why", "model", "text", null))).suggestion().why);
  }

  @Test public void aFailureIsReadByItsCodeAndNothingElse () throws Exception {
    JSONObject dana = item("ak_DANAAVAIL00000001");
    for (String why : new String[] {"paused", "no_ai", "changed", "model", "unsafe_text"})
      assertEquals(why, verify(with(dana, DemoCircles.m("state", "failed", "why", why, "signed", null))).suggestion().why);
    assertEquals("an unknown code reads as no answer", "model", verify(with(dana, DemoCircles.m("state", "failed", "why", "later", "signed", null))).suggestion().why);
    assertNull("an unknown state is none", verify(with(dana, DemoCircles.m("state", "maybe", "why", null, "signed", null))).suggestion());
    assertNull(verify(with(dana, null)).suggestion());
    // what it needed that the circle does not share: only the parts it knows
    AskCard c = verify(with(dana, draft(dana, "desk-llm-proxy", "missing", DemoCircles.l("travel", "health", "calendar"))));
    assertEquals(Arrays.asList("travel", "calendar"), c.suggestion().missing);
  }

  /** A calendar part at a free/busy precision is "your calendar, as free/busy" (design 07); at segments, "your calendar". */
  @Test public void aFreeBusyCalendarIsSaidAsOne () throws Exception {
    JSONObject dana = item("ak_DANAAVAIL00000001");
    for (String precision : new String[] {"free_busy_day", "free_busy_travel_day", "segments"}) {
      Map<String, Object> card = obj(dana);
      List<Object> ps = new java.util.ArrayList<>();
      for (Object p : Dcbor.list(card.get("parts"), "parts")) {
        Map<String, Object> m = new LinkedHashMap<>(Dcbor.map(p, "part"));
        m.put("precision", precision);
        ps.add(m);
      }
      card.put("parts", ps);
      card.put("suggestion", draft(dana, "desk-llm-proxy"));
      JSONObject item = new JSONObject(dana.toString()).put("card", Dcbor.toJson(DemoCircles.signedObj("desk-core", "card", card))).put("card_sha256", Proto.dhash(card));
      AskCard c = verify(item);
      assertTrue(c.failure + " " + c.failureDetail, c.ok());
      assertEquals(precision, precision.startsWith("free_busy") ? "free_busy" : "calendar", c.suggestionFrom().get(0)[0]);
    }
    for (String lang : new String[] {"en", "ru"}) {
      CircleWords w = CircleWords.of(lang);
      for (String k : new String[] {"calendar", "free_busy", "travel", "own_parts"}) assertNotNull(lang + " " + k, w.said("suggestion.from." + k));
    }
    assertEquals("Suslik wrote this from your calendar, as free/busy",
      CircleWords.of("en").said("suggestion.from", "from", CircleWords.of("en").said("suggestion.from.free_busy")));
  }

  @Test public void whereItCameFromIsThePartsWhoseRowsItTells () throws Exception {
    // Dana asks three things at once: two days, and a bakery
    JSONObject parts = item("ak_DANAAVAIL00000001");
    Map<String, Object> card = obj(parts);
    // the desk lists each part's rows: only the parts with a row it tells count
    List<Object> ps = new java.util.ArrayList<>();
    String[] rows = {"d:a", "d:b", "q:c"};
    int i = 0;
    for (Object p : DemoCircles.l(DemoCircles.part(0, "availability", DemoCircles.day(9), DemoCircles.day(9), "segments", "draft", null),
      DemoCircles.part(1, "availability", DemoCircles.day(10), DemoCircles.day(10), "segments", "no_draft", "away"),
      DemoCircles.part(2, "recommendation", null, null, "quotable", "no_draft", "no_match"))) {
      Map<String, Object> m = new LinkedHashMap<>(Dcbor.map(p, "part"));
      m.put("rows", DemoCircles.l(rows[i++]));
      ps.add(m);
    }
    card.put("parts", ps);
    card.put("suggestion", draft(parts, "desk-llm-proxy", "used", DemoCircles.l("d:b", "q:c")));
    JSONObject item = new JSONObject(parts.toString()).put("card", Dcbor.toJson(DemoCircles.signedObj("desk-core", "card", card))).put("card_sha256", Proto.dhash(card));
    AskCard c = verify(item);
    assertTrue(c.failure + " " + c.failureDetail, c.ok());
    List<String[]> from = c.suggestionFrom();
    assertEquals(2, from.size());
    assertEquals("calendar", from.get(0)[0]);
    assertEquals("the second day alone", from.get(0)[1], from.get(0)[2]);
    assertEquals("own_parts", from.get(1)[0]);
  }

  @Test public void aNewCardWithTheSameReplyKeepsAnEditBegunFromIt () throws Exception {
    JSONObject dana = item("ak_DANAAVAIL00000001");
    AskCard a = verify(with(dana, draft(dana, "desk-llm-proxy")));
    assertTrue(a.sameSuggestion(verify(with(dana, draft(dana, "desk-llm-proxy", "at", 2L)))));
    assertFalse(a.sameSuggestion(verify(with(dana, draft(dana, "desk-llm-proxy", "text", "I'm free.")))));
    assertFalse(a.sameSuggestion(verify(with(dana, DemoCircles.m("state", "drafting", "why", null, "signed", null)))));
  }
}
