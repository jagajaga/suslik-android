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

  @Test public void eachAskKeepsItsOwnAcrossARestart () {
    OwnTexts t = new OwnTexts();
    t.put(A, OwnTexts.Kind.WHOLE, "I will tell you on Monday.\n", 0);
    t.put(B, OwnTexts.Kind.WHOLE, "Not this week.", 0);
    t = OwnTexts.read(t.json());
    assertEquals("as he typed it", "I will tell you on Monday.\n", t.get(A, OwnTexts.Kind.WHOLE, 1));
    assertEquals("Not this week.", t.get(B, OwnTexts.Kind.WHOLE, 1));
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

  /** A sentence an older version kept for the draft (there is none now) is read back as his whole answer. */
  @Test public void aSentenceKeptBeforeIsHisWholeAnswer () {
    OwnTexts t = OwnTexts.read("{\"SENTENCE ak_A\": {\"text\": \"Bring the board game.\", \"edited_at\": 3},"
      + " \"WHOLE ak_B\": {\"text\": \"His own answer.\", \"edited_at\": 3}, \"SENTENCE ak_B\": {\"text\": \"A sentence.\", \"edited_at\": 3}}");
    assertEquals("Bring the board game.", t.get(A, OwnTexts.Kind.WHOLE, 4));
    assertEquals("never over one he wrote", "His own answer.", t.get(B, OwnTexts.Kind.WHOLE, 4));
    assertFalse("nothing else is kept", t.json().contains("SENTENCE"));
  }

  @Test public void aBrokenCopyIsNoTextAndNoCrash () {
    for (String bad : new String[] {null, "", "{", "[]", "{\"WHOLE ak_A\": 3}"}) assertFalse(bad, OwnTexts.read(bad).has(A, 0));
  }
}
