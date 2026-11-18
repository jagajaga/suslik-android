package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** How much of a card the chat shows (CardFold): whole, folded at 8 with "Show all N", answered compact. */
public class CardFoldTest {
  private static final TimeZone NEW_YORK = TimeZone.getTimeZone("America/New_York");
  /** 2026-11-18 12:00 New York. */
  private static final long NOW = 1795021200L;

  @Before
  public void reset () {
    CardFold.forgetAll();
  }

  private static Card checklist (String id, int n, String answer) throws Exception {
    JSONArray items = new JSONArray();
    for (int i = 0; i < n; i++) items.put(new JSONObject().put("id", "m" + i).put("label", "🔴 Sender " + i).put("checked", i < 4));
    JSONObject j = new JSONObject().put("id", id).put("kind", Card.CHECKLIST).put("title", "Кому набросать ответ?").put("submit", "Набросать").put("items", items);
    if (answer != null) j.put("state", "answered").put("answer", new JSONObject(answer));
    return Card.parse(j);
  }

  private static Card choice () {
    return Card.parse("{\"id\":\"ch\",\"kind\":\"choice\",\"title\":\"Which file?\",\"options\":[{\"id\":\"a\",\"label\":\"A\"},{\"id\":\"b\",\"label\":\"B\"}]}");
  }

  @Test
  public void shortListsShowWholeWithNoFold () throws Exception {
    for (int n : new int[] {1, 8, 9, 10}) {
      Card c = checklist("c" + n, n, null);
      assertFalse("n=" + n, CardFold.folds(c));
      assertEquals(n, CardFold.shownItems(c));
      assertFalse(CardFold.toggle(c));
      assertEquals(n, CardFold.shownItems(c));
    }
  }

  @Test
  public void longListShowsEightThenUnfoldsInPlace () throws Exception {
    Card c = checklist("pick", 24, null);
    assertTrue(CardFold.folds(c));
    assertEquals(8, CardFold.shownItems(c));
    assertEquals("Show all 24", CardFold.toggleText(c, false));
    assertEquals("Показать все 24", CardFold.toggleText(c, true));
    assertTrue(CardFold.toggle(c));
    assertEquals(24, CardFold.shownItems(c));
    assertEquals("Свернуть", CardFold.toggleText(c, true));
    assertEquals("Show less", CardFold.toggleText(c, false));
    assertFalse(CardFold.toggle(c));
    assertEquals(8, CardFold.shownItems(c));
    assertEquals(8, CardFold.shownItems(checklist("pick11", 11, null)));
  }

  @Test
  public void unfoldingIsPerCardAndSurvivesAReparse () throws Exception {
    Card a = checklist("a", 24, null);
    Card b = checklist("b", 24, null);
    CardFold.toggle(a);
    assertEquals(24, CardFold.shownItems(checklist("a", 24, null)));
    assertEquals(8, CardFold.shownItems(b));
  }

  @Test
  public void answeringFoldsBackToTheResult () throws Exception {
    Card open = checklist("pick", 24, null);
    CardFold.toggle(open);
    Card done = checklist("pick", 24, "{\"action\":\"submit\",\"selected\":[\"m0\",\"m1\",\"m2\",\"m3\"],\"summary\":\"✓ Набросать 4 of 24\",\"at\":1795015920,\"via\":\"app\"}");
    assertTrue(CardFold.folds(done));
    assertEquals(0, CardFold.shownItems(done));
    assertEquals("Показать список (24)", CardFold.toggleText(done, true));
    assertEquals("Show the list (24)", CardFold.toggleText(done, false));
    assertTrue(CardFold.toggle(done));
    assertEquals(24, CardFold.shownItems(done));
    // even a short answered list folds to the result
    Card shortDone = checklist("short", 3, "{\"action\":\"submit\",\"selected\":[\"m0\"],\"summary\":\"✓ Archive 1 of 3\"}");
    assertEquals(0, CardFold.shownItems(shortDone));
  }

  @Test
  public void otherKindsHaveNoItemRowsAndNoFold () {
    Card c = choice();
    assertFalse(CardFold.folds(c));
    assertEquals(0, CardFold.shownItems(c));
    assertFalse(CardFold.toggle(c));
  }

  @Test
  public void answerLineAsTheMacShowsIt () throws Exception {
    Card done = checklist("pick", 24, "{\"action\":\"submit\",\"summary\":\"✓ Набросать 4 of 24\",\"at\":1795015920,\"via\":\"app\"}");
    assertEquals("Набросать 4 of 24", CardFold.answerText(done));
    assertFalse(CardFold.cancelled(done));
    assertEquals(" · 10:32", CardFold.answerTail(done, true, NOW, NEW_YORK));
    Card tg = checklist("tg", 24, "{\"action\":\"cancel\",\"summary\":\"✕ Отмена\",\"at\":1794439980,\"via\":\"telegram\"}");
    assertTrue(CardFold.cancelled(tg));
    assertEquals("Отмена", CardFold.answerText(tg));
    assertEquals(" · в Telegram · 11 ноя, 18:33", CardFold.answerTail(tg, true, NOW, NEW_YORK));
    assertEquals(" · in Telegram · 11 Nov, 18:33", CardFold.answerTail(tg, false, NOW, NEW_YORK));
    Card noDate = checklist("nd", 2, "{\"action\":\"submit\",\"summary\":\"✓ Go\"}");
    assertEquals("", CardFold.answerTail(noDate, false, NOW, NEW_YORK));
    assertEquals("", CardFold.answerText(checklist("open", 2, null)));
  }

  @Test
  public void datesTodayThisYearAndBefore () {
    assertEquals("09:05", CardFold.when(1795010700L, NOW, false, NEW_YORK));       // 2026-11-18 09:05
    assertEquals("17 Nov, 23:59", CardFold.when(1794977940L, NOW, false, NEW_YORK));
    assertEquals("3 Jan 2025", CardFold.when(1735923600L, NOW, false, NEW_YORK));
    assertEquals("3 янв 2025", CardFold.when(1735923600L, NOW, true, NEW_YORK));
    // the app's own clock (12 hours on this phone) for the time part; a past year has none
    CardFold.Clock twelve = at -> "9:05 AM";
    assertEquals("9:05 AM", CardFold.when(1795010700L, NOW, false, NEW_YORK, twelve));
    assertEquals("17 Nov, 9:05 AM", CardFold.when(1794977940L, NOW, false, NEW_YORK, twelve));
    assertEquals("3 Jan 2025", CardFold.when(1735923600L, NOW, false, NEW_YORK, twelve));
  }

  @Test
  public void unfoldKeepsTheCardTopFoldKeepsTheRowUnderTheFinger () {
    // unfolding: rows come in below; the card's top stays
    assertEquals(300, CardFold.anchoredTop(true, 300, 900, 2400));
    // folding from the bottom of a long list: the "Show less" row was at 2400 in the card, now at 900
    assertEquals(300 + 2400 - 900, CardFold.anchoredTop(false, 300, 2400, 900));
  }
}
