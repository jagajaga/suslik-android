/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** What he typed and has not sent: his own words are never lost to a page left, a restart or a new card. */
public class OwnTextsTest {
  private static final String A = "ak_A", B = "ak_B";
  private static final long DAY = 24L * 3600_000;

  @Test public void eachAskAndKindKeepsItsOwnAcrossARestart () {
    OwnTexts t = new OwnTexts();
    t.put(A, OwnTexts.Kind.WHOLE, "I will tell you on Monday.", 0);
    t.put(A, OwnTexts.Kind.SENTENCE, "Bring the board game.\n", 0);
    t.put(B, OwnTexts.Kind.WHOLE, "Not this week.", 0);
    t = OwnTexts.read(t.json());
    assertEquals("I will tell you on Monday.", t.get(A, OwnTexts.Kind.WHOLE, 1));
    assertEquals("as he typed it", "Bring the board game.\n", t.get(A, OwnTexts.Kind.SENTENCE, 1));
    assertEquals("Not this week.", t.get(B, OwnTexts.Kind.WHOLE, 1));
    assertNull(t.get(B, OwnTexts.Kind.SENTENCE, 1));
    assertTrue(t.drop(A));
    assertFalse(t.drop(A));
    assertFalse(t.has(A, 1));
    assertTrue(t.has(B, 1));
  }

  @Test public void itGoesEightDaysAfterTheLastEdit () {
    OwnTexts t = new OwnTexts();
    t.put(A, OwnTexts.Kind.WHOLE, "one", 0);
    t.put(A, OwnTexts.Kind.WHOLE, "one two", 5 * DAY);
    assertEquals("one two", t.get(A, OwnTexts.Kind.WHOLE, 13 * DAY));
    assertNull(t.get(A, OwnTexts.Kind.WHOLE, 13 * DAY + 1));
    assertEquals("{}", t.json());
  }

  @Test public void anEmptiedFieldKeepsNothing () {
    OwnTexts t = new OwnTexts();
    t.put(A, OwnTexts.Kind.WHOLE, "one", 0);
    t.put(A, OwnTexts.Kind.WHOLE, " \n", 1);
    assertFalse(t.has(A, 1));
  }

  @Test public void aSentenceWhoseDraftIsGoneIsHisWholeAnswer () {
    OwnTexts t = new OwnTexts();
    t.put(A, OwnTexts.Kind.SENTENCE, "Bring the board game.", 3);
    t.sentenceToWhole(A, 4);
    assertEquals("Bring the board game.", t.get(A, OwnTexts.Kind.WHOLE, 4));
    assertNull(t.get(A, OwnTexts.Kind.SENTENCE, 4));
    t.put(B, OwnTexts.Kind.WHOLE, "His own answer.", 3);
    t.put(B, OwnTexts.Kind.SENTENCE, "A sentence.", 3);
    t.sentenceToWhole(B, 4);
    assertEquals("never over one he wrote", "His own answer.", t.get(B, OwnTexts.Kind.WHOLE, 4));
  }

  @Test public void aBrokenCopyIsNoTextAndNoCrash () {
    for (String bad : new String[] {null, "", "{", "[]", "{\"WHOLE ak_A\": 3}"}) assertFalse(bad, OwnTexts.read(bad).has(A, 0));
  }
}
