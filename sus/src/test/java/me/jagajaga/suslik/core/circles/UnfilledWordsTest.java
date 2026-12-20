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

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * No text on screen has a {placeholder} left in it. The server leaves some for the app to fill (a time, a day, a name);
 * every word and line passes {@link Circles#filled}, which gives none rather than one with a hole. That the screens
 * show them no other way is CirclesScreensGuardTest's noServerLineIsShownRaw.
 */
public class UnfilledWordsTest {
  // feature: asks.list, asks.undo

  /** A placeholder; "{…}", in the words about them, is not one. */
  private static final Pattern HOLE = Pattern.compile("\\{[A-Za-z0-9_]+\\}");

  private Locale phone;

  @Before public void keepPhone () {
    phone = Locale.getDefault();
  }

  @After public void phoneAgain () {
    Locale.setDefault(phone);
    DemoCircles.setState("ready");
  }

  @Test public void aWordWithAHoleIsNotShown () {
    assertEquals("Will go out at 18:05", Circles.filled("Will go out at {time}", "time", "18:05"));
    assertNull(Circles.filled("Will go out at {time}"));
    assertNull("a value the app does not have", Circles.filled("Will go out at {time}", "time", null));
    assertNull("another one's value", Circles.filled("{person} until {date}", "person", "Dana"));
    assertNull(Circles.filled("  "));
    assertNull(Circles.filled(null));
    assertEquals("a name is a name, whatever it reads as", "From {date} $1", Circles.filled("From {person}", "person", "{date} $1"));
  }

  /** Every word desk-core has, as a page with nothing to fill it would show it. */
  @Test public void everyServerWordIsWholeOrLeftOut () throws Exception {
    for (String lang : new String[] {"en", "ru"}) {
      JSONObject words = DemoCircles.coreWords().getJSONObject(lang);
      int holes = 0;
      for (Iterator<String> it = words.keys(); it.hasNext(); ) {
        String k = it.next(), raw = words.optString(k), shown = Circles.filled(raw);
        if (HOLE.matcher(raw).find()) {
          holes++;
          assertNull(lang + " " + k, shown);
        } else if (!raw.trim().isEmpty()) assertEquals(lang + " " + k, raw, shown);
      }
      assertTrue(lang + ": the pack has words to fill", holes > 20);
    }
  }

  /** The server's lines with a placeholder, in every demo world, are the ones the screens know how to fill. */
  @Test public void everyServerLineIsFilled () throws Exception {
    Set<String> filled = new TreeSet<>();
    for (String lang : new String[] {"en", "ru"}) {
      Locale.setDefault(Locale.forLanguageTag(lang));
      for (String state : new String[] {"ready", "held", "suspended", "no_approval", "hold", "stopped", "empty"}) {
        assertTrue(DemoCircles.setState(state));
        for (String path : new String[] {Circles.ASKS, Circles.ASKS + "?state=open", Circles.DIGEST, Circles.ASKERS, Circles.TRUST_CIRCLES, Circles.SETTINGS, Circles.APPROVERS, Circles.STATE}) {
          JSONObject a = AsksFlowTest.get(path);
          List<String[]> found = new ArrayList<>();
          collect("", a, found);
          for (String[] f : found) {
            String shown = Circles.filled(f[1], "person", "Dana", "date", "3 Jan", "time", "18:05");
            assertFalse(path + " " + f[0] + ": " + f[1], shown == null || HOLE.matcher(shown).find());
            filled.add(f[0].replaceAll("\\[\\d+\\]", ""));
          }
        }
      }
    }
    // a line new here needs its screen to fill it (line(o, key, "date" to …)), then its place in this list
    for (String f : filled) assertTrue("no screen fills " + f, Set.of(".collapsed.line", ".people.invites.line", ".cards.decided.line", ".people.devices.line", ".to_confirm.line").contains(f));
    assertTrue("the demo leaves them raw, as the server does: " + filled, filled.contains(".collapsed.line") || filled.contains(".people.invites.line"));
  }

  private static void collect (String at, Object v, List<String[]> out) {
    if (v instanceof JSONObject) {
      JSONObject o = (JSONObject) v;
      for (Iterator<String> it = o.keys(); it.hasNext(); ) {
        String k = it.next();
        if (!k.equals("words")) collect(at + "." + k, o.opt(k), out);
      }
    } else if (v instanceof JSONArray) {
      for (int i = 0; i < ((JSONArray) v).length(); i++) collect(at + "[" + i + "]", ((JSONArray) v).opt(i), out);
    } else if (v instanceof String && HOLE.matcher((String) v).find()) out.add(new String[] {at, (String) v});
  }

  /** An answer he has sent: its time only once there is one, and Undo until it has gone. */
  @Test public void anAnswerWaitingToGo () {
    Map<String, Object> d = DemoCircles.m("state", "queued", "line", "Will go out later, usually within an hour");
    assertEquals("Will go out later, usually within an hour", Circles.decidedLine(d));
    d.put("slot_at", null);
    assertEquals("a time not known yet", "Will go out later, usually within an hour", Circles.decidedLine(d));
    assertTrue("Undo needs no time", Circles.undoable(d));
    d.put("line", "Will go out at {time}");
    assertNull("a line for a time it does not have", Circles.decidedLine(d));
    assertTrue(Circles.undoable(d));
    d.put("slot_at", System.currentTimeMillis() + 3600_000L);
    String line = Circles.decidedLine(d);
    assertTrue(line, line.startsWith("Will go out at ") && line.matches(".*\\d.*") && !line.contains("{"));
    d.put("state", "suspended");
    assertTrue("held while its asker is suspended", Circles.undoable(d));
    for (String gone : new String[] {"sent", "denied", "undone"}) {
      d.put("state", gone);
      assertFalse(gone, Circles.undoable(d));
    }
  }
}
