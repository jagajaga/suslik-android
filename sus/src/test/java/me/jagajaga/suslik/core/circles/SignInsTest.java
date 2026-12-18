/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import me.jagajaga.suslik.core.When;

import org.json.JSONObject;
import org.junit.Test;

import java.time.ZoneOffset;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

// feature: settings.devices
public class SignInsTest {
  private static final When.Style STYLE = new When.Style(ZoneOffset.UTC, Locale.ENGLISH, true, "d MMM", "d MMM y");
  private static final long NOW = 1797530400L; // Thu 17 Dec 2026, 18:00 UTC

  private static String line (String device) throws Exception {
    return SignIns.line(new JSONObject(device), "This device", "added ", "last seen ", NOW, STYLE);
  }

  @Test public void anotherSignInIsLookedFor () {
    assertFalse(SignIns.others("{\"devices\":[{\"id\":1,\"current\":true}]}"));
    assertFalse(SignIns.others("{\"devices\":[]}"));
    assertTrue(SignIns.others("{\"devices\":[{\"id\":1,\"current\":true},{\"id\":2,\"current\":false}]}"));
    assertTrue("one this phone is not marked in", SignIns.others("{\"devices\":[{\"id\":2}]}"));
  }

  @Test public void heIsAskedWhenNothingSaysOtherwise () {
    for (String answer : new String[] {null, "", "[]", "{}", "{\"devices\":null}"}) assertTrue("" + answer, SignIns.others(answer));
  }

  @Test public void aDeviceWithNoNameIsNotGivenOne () throws Exception {
    for (String d : new String[] {"{}", "{\"name\":null}", "{\"name\":\"\"}", "{\"name\":\"  \"}"}) assertEquals(d, "Unnamed device", SignIns.name(new JSONObject(d), "Unnamed device"));
    assertEquals("Pixel 8", SignIns.name(new JSONObject("{\"name\":\"Pixel 8\"}"), "Unnamed device"));
  }

  @Test public void allThatIsKnownIsSaid () throws Exception {
    long added = NOW - 14 * 86400, seen = NOW - 3600;
    String times = "\"created_at\":" + added + ",\"last_seen_at\":" + seen;
    String both = "added " + When.when(added, NOW, STYLE) + " · last seen " + When.when(seen, NOW, STYLE);
    assertTrue(both, both.contains("3 Dec") && both.contains("17:00"));
    assertEquals(both, line("{" + times + "}"));
    assertEquals("the one in his hand is marked", "This device · " + both, line("{\"current\":true," + times + "}"));
  }

  @Test public void whatIsNotKnownIsLeftOut () throws Exception {
    assertEquals("last seen " + When.when(NOW - 60, NOW, STYLE), line("{\"created_at\":0,\"last_seen_at\":" + (NOW - 60) + "}"));
    assertEquals("added " + When.when(NOW - 60, NOW, STYLE), line("{\"created_at\":" + (NOW - 60) + ",\"last_seen_at\":null}"));
    assertEquals("", line("{}"));
  }
}
