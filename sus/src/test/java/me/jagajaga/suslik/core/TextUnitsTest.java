/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class TextUnitsTest {
  private static String shown(String s) { return TextUnits.keepTogether(s).replace(TextUnits.NBSP, '~'); }

  @Test public void aShortPathMovesAsOnePiece() {
    assertEquals("You can connect these later in Settings~▸~Connections.",
      shown("You can connect these later in Settings ▸ Connections."));
    assertEquals("Their keys are in Settings~▸~Secrets.", shown("Their keys are in Settings ▸ Secrets."));
  }

  @Test public void aLongPathBreaksOnlyAfterAnArrow() {
    assertEquals("Open Settings~▸~Connections~▸ Google~▸~Advanced now",
      shown("Open Settings ▸ Connections ▸ Google ▸ Advanced now"));
  }

  @Test public void punctuationNeverStartsALine() {
    assertEquals("A short nickname (a–z, 0–9,~_), not the email", shown("A short nickname (a–z, 0–9, _), not the email"));
    assertEquals("alex@example.org~· in memory", shown("alex@example.org · in memory"));
  }

  @Test public void onlySpacesChangeAndPlainTextStaysAsItIs() {
    String s = "Plain words, nothing to keep together.\nA new line ▸ arrow";
    assertEquals(s, TextUnits.keepTogether(s.replace(" ", " ")).replace(TextUnits.NBSP, ' '));
    assertEquals(s.length(), TextUnits.keepTogether(s).length());
    assertEquals("Plain words, nothing to keep together.", TextUnits.keepTogether("Plain words, nothing to keep together."));
    assertEquals("▸ first", shown("▸ first"));
  }
}
