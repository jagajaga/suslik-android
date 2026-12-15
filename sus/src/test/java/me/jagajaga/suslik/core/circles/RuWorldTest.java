/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */

package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * A Russian owner's Asks screen reads in Russian: every text it shows, from the demo's answers as a server sends them
 * and from the app's own words, has no Latin word left once what may stay in another language is taken out. That is
 * worked out from the data, never listed by hand: people's and the owner's names, what askers wrote (their questions,
 * earlier ones too), the answers that go to an asker in another language, and place names. The owner's own quotes are
 * his words, typed in his language: a preview quoting them is checked whole. An answer that may stay in the asker's
 * language may stay only in its own row: a preview row ("На вашем языке") that repeats it is caught.
 * Circle names are the owner's own words, and the previews, translations and digest questions are made for him: those
 * must be Russian.
 */
public class RuWorldTest {
  // feature: asks.list

  private Locale phone;

  @Before public void russianOwner () {
    phone = Locale.getDefault();
    Locale.setDefault(Locale.forLanguageTag("ru-RU"));
  }

  @After public void phoneAgain () {
    Locale.setDefault(phone);
  }

  private static final Pattern LATIN_WORD = Pattern.compile("\\p{IsLatin}{2,}");

  /**
   * The visible texts the Asks screen shows in [state], each with where it comes from; [allowed] gets what may stay
   * anywhere, [mine] what may stay in one row only (an answer in the asker's language, in its body row).
   */
  static Map<String, String> screen (String state, Set<String> allowed, Map<String, String> mine) throws Exception {
    assertTrue(DemoCircles.setState(state));
    CircleLog log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    String today = new SimpleDateFormat("yyyy-MM-dd").format(new Date());
    AskCard.Keys keys = new AsksFlowTest().keys();
    JSONObject asks = AsksFlowTest.get(Circles.ASKS), digest = AsksFlowTest.get(Circles.DIGEST);
    CircleWords cw = CircleWords.of("ru");
    Map<String, String> shown = new LinkedHashMap<>();
    // the owner's and the people's names, and the trips' places, may stay as they are
    allowed.add(log.ownerName());
    for (String person : log.people()) allowed.add(log.personName(person));
    for (String place : DemoCircles.places()) allowed.add(place);
    shown.put("asks.title", asks.optString("title"));
    shown.put("asks.text", asks.optString("text"));
    shown.put("asks.empty", asks.optString("empty"));
    shown.put("digest.title", digest.optString("title"));
    shown.put("digest.text", digest.optString("text"));
    JSONArray lines = digest.getJSONArray("lines");
    for (int i = 0; i < lines.length(); i++) shown.put("digest.line " + i, lines.getJSONObject(i).getString("text"));
    JSONArray qs = digest.getJSONArray("questions");
    for (int i = 0; i < qs.length(); i++) {
      Map<String, Object> q = Digest.open(Proto.unhex(DemoCircles.auditSeedHex()), qs.getJSONObject(i).getString("sealed"));
      shown.put("question " + i, (String) q.get("text"));
      shown.put("question " + i + " detail", (String) q.get("detail"));
      int a = 0;
      for (Object o : (List<?>) q.get("answers")) shown.put("question " + i + " answer " + a++, (String) ((Map<?, ?>) o).get("label"));
    }
    // today's automatic answers: what went to each asker may stay theirs; the line in his language must be his
    Object sum = digest.opt("summary");
    if (sum instanceof JSONObject) {
      @SuppressWarnings("unchecked")
      AutoSummary s = AutoSummary.open((Map<String, Object>) Dcbor.fromJson(sum.toString()), Proto.unhex(DemoCircles.auditSeedHex()));
      for (Map<String, Object> x : s.sent) {
        String body = (String) x.get("body"), preview = x.get("preview") instanceof String ? (String) x.get("preview") : null;
        shown.put("summary " + x.get("ask") + " body", body);
        mine.put("summary " + x.get("ask") + " body", body);
        shown.put("summary " + x.get("ask") + " in his language", preview != null ? preview : body);
      }
    }
    JSONArray a = asks.getJSONArray("cards");
    for (int i = 0; i < a.length(); i++) {
      AskCard c = AskCard.verify(a.getJSONObject(i), log, keys, System.currentTimeMillis(), today);
      assertTrue(state + " " + c.failure + " " + c.failureDetail, c.ok());
      String id = c.ask();
      shown.put(id + " circle", log.circleName(log.circleOf(c.person())));
      shown.put(id + " status", cw.ready(c.readyCode, log.personName(c.person())));
      allowed.add(c.questionText());                                   // what the asker wrote
      String askLang = String.valueOf(c.askObj().get("lang"));
      if (c.hasBody()) {
        String body = String.valueOf(c.body().get("text"));
        shown.put(id + " body", body);
        // the answer goes to the asker in theirs when desk-core has words for it, else in the owner's (§6.2)
        if (!"ru".equals(askLang) && DemoCircles.coreWords().has(askLang)) mine.put(id + " body", body);
      }
      if (c.preview() != null) shown.put(id + " preview", c.preview());
      for (Map<String, Object> t : c.translations()) shown.put(id + " translation", String.valueOf(t.get("text")));
      Object prev = c.item.get("previous");
      if (prev instanceof Map) {
        allowed.add(String.valueOf(((Map<?, ?>) prev).get("question")));
        allowed.add(String.valueOf(((Map<?, ?>) prev).get("body")));
      }
    }
    return shown;
  }

  /** What is left of [text] once everything [allowed] is taken out. */
  static String rest (String text, Set<String> allowed) {
    return rest(text, allowed, null);
  }

  /** What is left of [text] once everything [allowed], and [own] (what its row alone may keep), is taken out. */
  static String rest (String text, Set<String> allowed, String own) {
    String r = text;
    List<String> longestFirst = new ArrayList<>(allowed);
    if (own != null) longestFirst.add(own);
    longestFirst.sort((x, y) -> y.length() - x.length());
    for (String s : longestFirst) if (s != null && !s.isEmpty()) r = r.replace(s, " ");
    return r;
  }

  @Test public void aRussianOwnersAsksScreenIsRussian () throws Exception {
    for (String state : List.of("ready", "suspended", "no_approval", "held")) {
      Set<String> allowed = new LinkedHashSet<>();
      Map<String, String> mine = new LinkedHashMap<>();
      Map<String, String> shown = screen(state, allowed, mine);
      List<String> latin = new ArrayList<>();
      for (Map.Entry<String, String> e : shown.entrySet()) {
        String text = e.getValue();
        if (text == null || text.isEmpty()) continue;
        Matcher m = LATIN_WORD.matcher(rest(text, allowed, mine.get(e.getKey())));
        if (m.find()) latin.add(e.getKey() + ": " + text);
      }
      assertEquals(state + ": shown in Latin to a Russian owner", List.of(), latin);
    }
  }

  /** The check sees what it must: the English world's circle names, previews and digest question all fail it. */
  @Test public void theCheckCatchesAnEnglishWorld () throws Exception {
    Locale.setDefault(Locale.ENGLISH);
    Set<String> allowed = new LinkedHashSet<>();
    Map<String, String> mine = new LinkedHashMap<>();
    Map<String, String> shown = screen("ready", allowed, mine);
    Set<String> caught = new LinkedHashSet<>(), raw = new LinkedHashSet<>();
    for (Map.Entry<String, String> e : shown.entrySet())
      if (e.getValue() != null && LATIN_WORD.matcher(rest(e.getValue(), allowed, mine.get(e.getKey()))).find()) {
        raw.add(e.getKey());
        caught.add(e.getKey().replaceAll("^ak_[A-Z0-9]+ ", "card ").replaceAll(" \\d+", ""));
      }
    for (String k : List.of("asks.title", "digest.title", "question", "question detail", "question answer", "card circle", "card preview", "card translation"))
      assertTrue(k + " in " + caught, caught.contains(k));
    // an answer to an English asker stays theirs; one to a Spanish asker is in the owner's language (no Spanish pack)
    for (String k : List.of("ak_DANAAVAIL00000001 body", "ak_TOMASWHERE000002 body")) assertTrue(k + " stays: " + raw, !raw.contains(k));
    assertTrue("the Spanish asker's answer is the owner's language: " + raw, raw.contains("ak_INESBOOK0000004 body"));
    assertTrue("today's automatic answers are in the check: " + shown.keySet(), shown.keySet().stream().anyMatch(k -> k.startsWith("summary ")));
    assertTrue("an English answer to an English asker stays in its own row: " + raw, !raw.contains("summary ak_AUTOTOMAS00000001 body"));
  }
}
