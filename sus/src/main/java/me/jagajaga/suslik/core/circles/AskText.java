/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

/**
 * The fixed "someone else's words" component's text (docs/CIRCLES.md §15.1): an asker's question (or a machine
 * translation of it) shown literally, but with control, format, private-use, unassigned and surrogate characters
 * stripped (no bidi trick or hidden character can make it read as the app's own words) and its lines capped.
 */
public final class AskText {
  private AskText () { }

  public static final int MAX_LINES = 12, MAX_LINE = 400;

  public static String foreign (String text) {
    if (text == null) return "";
    StringBuilder out = new StringBuilder();
    int lines = 1, col = 0;
    for (int i = 0; i < text.length(); ) {
      int cp = text.codePointAt(i);
      i += Character.charCount(cp);
      if (cp == '\n' || cp == 0x2028 || cp == 0x2029) {   // Unicode's own line and paragraph breaks draw as one too
        if (lines >= MAX_LINES) break;
        lines++;
        col = 0;
        out.append('\n');
        continue;
      }
      if (hidden(cp) || Character.getType(cp) == Character.UNASSIGNED) continue;
      if (col >= MAX_LINE) continue;
      out.appendCodePoint(cp);
      col++;
    }
    return out.toString().trim();
  }

  /**
   * Whether [cp] draws nothing or changes how its neighbours draw: controls, format and direction characters, private use,
   * and Unicode's default-ignorable ones that are letters or marks (the Hangul fillers, variation selectors, the empty
   * braille cell with them). A character only newer than this phone's Unicode is not: it draws as a box he can see.
   */
  static boolean hidden (int cp) {
    int t = Character.getType(cp);
    return t == Character.CONTROL || t == Character.FORMAT || t == Character.PRIVATE_USE || t == Character.SURROGATE
      || cp == 0x034f || cp == 0x115f || cp == 0x1160 || cp == 0x17b4 || cp == 0x17b5 || cp >= 0x180b && cp <= 0x180f || cp == 0x2065 || cp == 0x2800
      || cp == 0x3164 || cp >= 0xfe00 && cp <= 0xfe0f || cp == 0xffa0 || cp >= 0xfff0 && cp <= 0xfff8 || cp >= 0xe0000 && cp <= 0xe0fff;
  }

  /**
   * Whether [text] (an answer's own, of several lines) reads as it is: no control but a line break, no character that
   * changes direction. The joiners some scripts and emoji are written with may stay.
   */
  public static boolean readable (String text) {
    for (int i = 0; i < text.length(); ) {
      int cp = text.codePointAt(i), t = Character.getType(cp);
      i += Character.charCount(cp);
      if (t == Character.SURROGATE || t == Character.PRIVATE_USE || t == Character.CONTROL && cp != '\n' || t == Character.FORMAT && cp != 0x200c && cp != 0x200d) return false;
    }
    return !line(text).isEmpty();
  }

  /** Whether [text] is one line that shows all it has: something visible, no line break, nothing {@link #hidden}. */
  public static boolean plain (String text) {
    for (int i = 0; i < text.length(); ) {
      int cp = text.codePointAt(i);
      i += Character.charCount(cp);
      if (hidden(cp) || cp == 0x2028 || cp == 0x2029) return false;
    }
    return !line(text).isEmpty();
  }

  /**
   * A name or title from outside on one line (docs/CIRCLES.md §8.2): every line break and run of spaces one space, hidden
   * characters gone, so it cannot pass as another line. Empty when nothing visible is left.
   */
  public static String line (String text) {
    if (text == null) return "";
    StringBuilder out = new StringBuilder();
    boolean space = false;
    for (int i = 0; i < text.length(); ) {
      int cp = text.codePointAt(i);
      i += Character.charCount(cp);
      if (Character.isWhitespace(cp) || Character.isSpaceChar(cp) || cp == 0x85) {   // NEL: a line break Java counts as a control
        space = out.length() > 0;
        continue;
      }
      if (hidden(cp)) continue;
      if (space) out.append(' ');
      space = false;
      out.appendCodePoint(cp);
    }
    return out.toString();
  }
}
