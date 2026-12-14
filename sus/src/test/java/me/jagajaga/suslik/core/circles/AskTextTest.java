/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The "someone else's words" component strips what could make an asker's text pose as the app's, and caps it. */
// feature: asks.list
public class AskTextTest {
  @Test public void stripsHiddenAndBidiCharacters () {
    assertEquals("Is Alex free? (yes)", AskText.foreign("Is Alex free?‮ (yes)​"));
    assertEquals("ab", AskText.foreign("a\u0007b"));
    assertEquals("Café ✓", AskText.foreign("Café ✓"));
  }

  @Test public void capsLinesAndLength () {
    StringBuilder many = new StringBuilder();
    for (int i = 0; i < 40; i++) many.append("line ").append(i).append('\n');
    assertEquals(AskText.MAX_LINES, AskText.foreign(many.toString()).split("\n").length);
    StringBuilder longLine = new StringBuilder();
    for (int i = 0; i < 1000; i++) longLine.append('x');
    assertTrue(AskText.foreign(longLine.toString()).length() <= AskText.MAX_LINE);
  }
}
