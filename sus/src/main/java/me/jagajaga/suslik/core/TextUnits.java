/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * Where a note may not break its line: the one rule for Suslik's notes (SusNoteText draws it). The result has the same
 * length as the input, with some spaces turned into no-break spaces (U+00A0), so spans and links keep their places.
 * <ul>
 *   <li>A word with no letter or digit ("▸", "·", "–", "_),") never starts a line: it stays on the line of the word before.</li>
 *   <li>"Settings ▸ Connections" moves to the next line as one piece when the piece is short ({@link #MAX_UNIT} characters
 *   or less); a longer path may break after an arrow, never before one.</li>
 * </ul>
 */
public final class TextUnits {
  private TextUnits() {}

  public static final char NBSP = ' ';
  public static final char ARROW = '▸';
  /** The longest "word ▸ word" kept whole: about two thirds of a note line at 360 dp. */
  public static final int MAX_UNIT = 24;

  public static String keepTogether(String text) {
    if (text == null || text.indexOf(' ') < 0) return text;
    char[] c = text.toCharArray();
    int n = c.length;
    for (int i = 0; i < n; i++) {
      if (c[i] != ' ') continue;
      int start = i + 1, end = start;
      while (end < n && !isBreak(c[end])) end++;
      if (end == start || i == 0 || isBreak(c[i - 1])) continue;
      if (!hasLetterOrDigit(c, start, end)) {
        c[i] = NBSP;
        // "word ▸ word": the arrow and the next word too, when the whole piece is short.
        if (end - start == 1 && c[start] == ARROW && end < n && c[end] == ' ') {
          int prevStart = i;
          while (prevStart > 0 && !isBreak(c[prevStart - 1])) prevStart--;
          int nextEnd = end + 1;
          while (nextEnd < n && !isBreak(c[nextEnd])) nextEnd++;
          if (nextEnd > end + 1 && nextEnd - prevStart <= MAX_UNIT) c[end] = NBSP;
        }
      }
    }
    return new String(c);
  }

  private static boolean isBreak(char ch) {
    return ch == ' ' || ch == '\n';
  }

  private static boolean hasLetterOrDigit(char[] c, int from, int to) {
    for (int i = from; i < to; i++) if (Character.isLetterOrDigit(c[i])) return true;
    return false;
  }
}
