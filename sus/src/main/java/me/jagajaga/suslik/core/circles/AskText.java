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
      if (cp == '\n') {
        if (lines >= MAX_LINES) break;
        lines++;
        col = 0;
        out.append('\n');
        continue;
      }
      int t = Character.getType(cp);
      if (t == Character.CONTROL || t == Character.FORMAT || t == Character.PRIVATE_USE || t == Character.UNASSIGNED || t == Character.SURROGATE) continue;
      if (col >= MAX_LINE) continue;
      out.appendCodePoint(cp);
      col++;
    }
    return out.toString().trim();
  }
}
