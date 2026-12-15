/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * Where a line must not break. The app's text layout (Telegram X's Text) breaks after punctuation; a no-break space or a
 * word joiner right after it ("чт, 21 янв") keeps the punctuation with what follows, so a weekday stays with
 * its date, as Android's own line breaker keeps it.
 */
public final class NoBreak {
  private NoBreak () { }

  /** Whether the character at [index] of [s] joins what is before it to what follows: a no-break space or U+2060. */
  public static boolean joinsNext (CharSequence s, int index) {
    if (index < 0 || index >= s.length()) return false;
    char c = s.charAt(index);
    return c == '\u00a0' || c == '\u202f' || c == '\u2007' || c == '\u2060';
  }
}
