/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.time.ZoneId;
import java.util.List;
import java.util.Locale;

import me.jagajaga.suslik.core.When;

/** Circles settings' times: what the time pickers set is what desk-core keeps, and what the page says is the phone's clock. */
// feature: circles.settings
public class SettingsTimesTest {
  static final When.Style H24 = new When.Style(ZoneId.of("Europe/Lisbon"), Locale.ENGLISH, true, "d MMM", "d MMM y");
  static final When.Style H12 = H24.with(ZoneId.of("Europe/Lisbon"), false);
  static final String AND = CircleWords.of("en").template("list.and");

  @Test public void aPickedTimeIsKeptAsDeskCoreKeepsIt () {
    assertEquals("09:05", SettingsTimes.wire(9, 5));
    assertEquals("00:00", SettingsTimes.wire(0, 0));
    assertEquals("23:59", SettingsTimes.wire(23, 59));
    assertArrayEquals(new int[] {9, 5}, SettingsTimes.parse("09:05"));
    for (String bad : new String[] {"9:05", "24:00", "12:60", "09-05", "", null, "09:05 "}) assertNull(bad, SettingsTimes.parse(bad));
  }

  @Test public void theSummaryTimesAreReadOnceEachEarliestFirst () throws Exception {
    JSONObject d = new JSONObject().put("times", new JSONArray().put("19:00").put("09:00").put("19:00").put("7pm"));
    assertEquals(List.of("09:00", "19:00"), SettingsTimes.summary(d));
    assertEquals(List.of(), SettingsTimes.summary(null));
    assertEquals(List.of("09:00", "13:30", "19:00"), SettingsTimes.with(List.of("09:00", "19:00"), null, "13:30"));
    assertEquals("changed in place", List.of("08:00", "19:00"), SettingsTimes.with(List.of("09:00", "19:00"), "09:00", "08:00"));
    assertEquals("changed to one it has: once", List.of("19:00"), SettingsTimes.with(List.of("09:00", "19:00"), "09:00", "19:00"));
    assertEquals(List.of("19:00"), SettingsTimes.without(List.of("09:00", "19:00"), "09:00"));
    assertNull("never none", SettingsTimes.without(List.of("09:00"), "09:00"));
    assertNull("nothing to take away", SettingsTimes.without(List.of("09:00", "19:00"), "10:00"));
  }

  @Test public void thePageSaysThemOnThePhonesClock () {
    assertEquals("9:00 and 19:00", SettingsTimes.line(List.of("09:00", "19:00"), H24, AND));
    assertEquals("9:00, 13:30 and 19:00", SettingsTimes.line(List.of("09:00", "13:30", "19:00"), H24, AND));
    assertEquals("9:00", SettingsTimes.line(List.of("09:00"), H24, AND));
    assertNull(SettingsTimes.line(List.of(), H24, AND));
    assertEquals("9:00\u00a0AM and 7:00\u00a0PM", SettingsTimes.line(List.of("09:00", "19:00"), H12, AND));
    assertEquals("9:00 и 19:00", SettingsTimes.line(List.of("09:00", "19:00"), H24, CircleWords.of("ru").template("list.and")));
  }

  @Test public void quietHoursAreTwoDifferentTimesOrNone () throws Exception {
    assertArrayEquals(new String[] {"22:00", "07:00"}, SettingsTimes.quiet(new JSONObject().put("from", "22:00").put("to", "07:00")));
    assertNull("turned off", SettingsTimes.quiet(null));
    assertNull("the same start and end are never quiet to desk-core", SettingsTimes.quiet(new JSONObject().put("from", "22:00").put("to", "22:00")));
    assertNull(SettingsTimes.quiet(new JSONObject().put("from", "22:00")));
    assertEquals("22:00–7:00: notifications wait until 7:00", CircleWords.of("en").said("settings.quiet.line", "from", SettingsTimes.shown("22:00", H24), "to", SettingsTimes.shown("07:00", H24)));
  }
}
