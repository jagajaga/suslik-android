/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** A late answer's notice keeps " is ready" and cuts only the chat title (invented titles; width as a letter count). */
public class ReadyTextTest {
  private static final String READY = "%s is ready";
  private static final String LONG = "Plans for the spring move: the storage unit, the van and the new lease";

  @Test public void aTitleThatFitsIsWhole () {
    assertEquals("Week plan is ready", ReadyText.fit("Week plan", READY, s -> s.length() <= 40));
  }

  @Test public void aLongTitleIsCutAndTheSuffixStays () {
    String s = ReadyText.fit(LONG, READY, t -> t.length() <= 60);
    assertTrue(s, s.endsWith("… is ready"));
    assertTrue(s, s.length() <= 60);
    assertEquals("Plans for the spring move: the storage unit, the… is ready", s);
  }

  @Test public void itKeepsAsMuchOfTheTitleAsFits () {
    for (int room = 14; room <= 90; room++) {
      final int r = room;
      String s = ReadyText.fit(LONG, READY, t -> t.length() <= r);
      assertTrue(room + ": " + s, s.endsWith(" is ready"));
      assertTrue(room + ": " + s, s.length() <= r || s.length() == "P… is ready".length());
      // Nothing longer of the title would have fitted, but for a word's end within 8 letters.
      String title = s.substring(0, s.length() - " is ready".length()).replace("…", "");
      if (!s.equals(LONG + " is ready")) assertTrue(room + ": " + s, title.length() + 1 + 10 + 8 >= r - 1);
    }
  }

  @Test public void atLeastOneLetterIsKept () {
    assertEquals("P… is ready", ReadyText.fit(LONG, READY, t -> false));
  }
}
