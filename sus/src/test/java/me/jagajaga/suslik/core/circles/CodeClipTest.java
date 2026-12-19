/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * The recovery code copied for his password manager and pasted back: what goes on the clipboard is the code as shown,
 * the type-back takes it as it comes back (a line break, a tab, a no-break or zero-width space, any case), and the
 * clipboard is cleared only while it still holds that code.
 */
// feature: approvers.recovery
public class CodeClipTest {
  private static final byte[] SECRET = Proto.unhex("00112233445566778899aabbccddeeff");
  private static final String SHOWN = Proto.groupedCode(Proto.typedCode(SECRET));

  @Test public void theCopyIsTheCodeAsShown () {
    assertTrue(SHOWN.matches("[A-Z2-7]{5}( [A-Z2-7]{5}){4} [A-Z2-7]"));
    assertTrue(Enrolment.typedBack(SECRET, SHOWN));
  }

  @Test public void aPasteIsTakenAsTypingIs () {
    String[] pasted = {
      SHOWN + "\n", SHOWN + "\r\n", "\t" + SHOWN, SHOWN.toLowerCase(java.util.Locale.ROOT),
      SHOWN.replace(' ', '\u00a0'), SHOWN.replace(' ', '\u202f'), SHOWN.replace(" ", ""), SHOWN.replace(' ', '-'),
      SHOWN.replace(' ', '\u2013'), SHOWN.replace(" ", "\u200b"), "\ufeff" + SHOWN, SHOWN.replace(" ", "\n"),
    };
    for (String p : pasted) assertTrue(p, Enrolment.typedBack(SECRET, p));
  }

  @Test public void anythingElseIsStillWrong () {
    String other = Proto.groupedCode(Proto.typedCode(Proto.unhex("ffeeddccbbaa99887766554433221100")));
    assertFalse(Enrolment.typedBack(SECRET, other));
    assertFalse(Enrolment.typedBack(SECRET, SHOWN.substring(1)));
    assertFalse(Enrolment.typedBack(SECRET, SHOWN + "A"));
    assertFalse(Enrolment.typedBack(SECRET, SHOWN.replace(' ', '.')));
    assertFalse(Enrolment.typedBack(SECRET, SHOWN.replace(' ', '_')));
  }

  @Test public void clearedOnlyWhileItIsStillThere () {
    assertTrue(CodeClip.holds(SHOWN, SHOWN));
    assertTrue(CodeClip.holds(new StringBuilder(SHOWN), SHOWN));
    assertFalse("he copied something since", CodeClip.holds("something else", SHOWN));
    assertFalse("the same code, changed", CodeClip.holds(SHOWN + " ", SHOWN));
    assertFalse("nothing, or nothing readable", CodeClip.holds(null, SHOWN));
    assertFalse(CodeClip.holds(SHOWN, null));
  }
}
