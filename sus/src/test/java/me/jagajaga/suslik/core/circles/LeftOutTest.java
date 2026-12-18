/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/** What a card leaves out: a row for each kind of question, a line for each part with the day it was asked about. */
// feature: asks.list
public class LeftOutTest {
  private static String shown (List<String[]> rows) {
    StringBuilder b = new StringBuilder();
    for (String[] r : rows) b.append(r[0]).append(" | ").append(r[1]).append('\n');
    return b.toString().replace('\u00a0', ' ').replace('\u2009', ' ');
  }

  private static final List<Map<String, Object>> PARTS = Arrays.asList(
    DemoCircles.part(0, "availability", "2027-01-02", "2027-01-02", "segments", "no_draft", "night"),
    DemoCircles.part(1, "plans", "2027-01-03", "2027-01-03", "free_busy_day", "no_draft", "away"),
    DemoCircles.part(2, "availability", null, null, "segments", "no_draft", "past"),
    DemoCircles.part(3, "availability", "2027-01-04", "2027-01-05", "segments", "no_draft", "two_days"));

  @Test public void eachKindOnceEachDayOnItsLine () {
    assertEquals("When I'm free | Sat 2 Jan: This is at night for you\nThis is about the past\nMon 4 Jan–Tue 5 Jan: This touches two of your days\n"
      + "My plans | Sun 3 Jan: You're away that day\n", shown(CircleWords.of("en").leftOut(PARTS, false, "Tomas")));
    assertEquals("Когда я свободен | сб, 2 янв: У вас в это время ночь\nЭто про прошлое\nпн, 4 янв – вт, 5 янв: Это приходится на два ваших дня\n"
      + "Мои планы | вс, 3 янв: В этот день вы в отъезде\n", shown(CircleWords.of("ru").leftOut(PARTS, false, "Tomas")));
  }

  @Test public void aHoldIsTheCardsOwn () {
    List<Map<String, Object>> held = Collections.singletonList(DemoCircles.part(0, "availability", "2027-01-02", "2027-01-02", "segments", "no_draft", "hold"));
    assertNull("its status line says it once", CircleWords.of("en").leftOut(held, true, "Tomas").get(0)[1]);
    assertEquals("When I'm free | Sat 2 Jan: Questions are on hold\n", shown(CircleWords.of("en").leftOut(held, false, "Tomas")));
  }

  @Test public void anUnknownReasonIsThePoliteOne () {
    List<Map<String, Object>> odd = Collections.singletonList(DemoCircles.part(0, "availability", "2027-01-02", "2027-01-02", "segments", "no_draft", "brand_new"));
    assertEquals("When I'm free | Sat 2 Jan: " + CircleWords.of("en").ready("no_draft", "Tomas").replace('\u00a0', ' ') + "\n", shown(CircleWords.of("en").leftOut(odd, false, "Tomas")));
  }
}
