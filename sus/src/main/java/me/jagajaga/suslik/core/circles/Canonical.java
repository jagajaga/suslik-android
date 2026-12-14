/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import java.text.Normalizer;

/**
 * The canonical form of a body (docs/CIRCLES.md §8.2; PROTOCOL.md §11; frontdesk/canonical.py), the part the app needs:
 * the server canonicalises and refuses, the app re-hashes and shows exactly that text. What changes a text that passes
 * is NFC and the whitespace collapse (a run of White_Space becomes one space, one line break, or a blank line; lines
 * and the whole trimmed); the app applies those two before it signs an owner-written body's text leaf, and checks that
 * the server's canonical answer is the same text. Refusals (scripts, URLs, hidden characters) are the server's alone:
 * they need the pinned Unicode data, and an app that refused less would still sign only what the server answered.
 */
public final class Canonical {
  private Canonical () { }

  /** Unicode's White_Space property (PropList.txt), by code point. */
  static boolean whiteSpace (int cp) {
    return (cp >= 0x09 && cp <= 0x0d) || cp == 0x20 || cp == 0x85 || cp == 0xa0 || cp == 0x1680
      || (cp >= 0x2000 && cp <= 0x200a) || cp == 0x2028 || cp == 0x2029 || cp == 0x202f || cp == 0x205f || cp == 0x3000;
  }

  /** The line-breaking White_Space characters (a run counts its breaks; CR LF is one). */
  static boolean lineBreak (int cp) {
    return cp == '\n' || cp == '\r' || cp == 0x0b || cp == 0x0c || cp == 0x85 || cp == 0x2028 || cp == 0x2029;
  }

  /** NFC, then the whitespace collapse: canonical.py's transform for a text it does not refuse. */
  public static String form (String text) {
    String s = Normalizer.normalize(text, Normalizer.Form.NFC);
    StringBuilder out = new StringBuilder(s.length());
    int i = 0, n = s.length();
    while (i < n) {
      int cp = s.codePointAt(i);
      if (!whiteSpace(cp)) {
        out.appendCodePoint(cp);
        i += Character.charCount(cp);
        continue;
      }
      int breaks = 0, prev = -1;
      while (i < n && whiteSpace(s.codePointAt(i))) {
        int c = s.codePointAt(i);
        if (lineBreak(c) && !(c == '\n' && prev == '\r')) breaks++;
        prev = c;
        i += Character.charCount(c);
      }
      out.append(breaks >= 2 ? "\n\n" : breaks == 1 ? "\n" : " ");
    }
    String[] lines = out.toString().split("\n", -1);
    StringBuilder joined = new StringBuilder();
    for (int k = 0; k < lines.length; k++) {
      if (k > 0) joined.append('\n');
      joined.append(strip(lines[k], " "));
    }
    return strip(joined.toString(), " \n");
  }

  static String strip (String s, String chars) {
    int a = 0, b = s.length();
    while (a < b && chars.indexOf(s.charAt(a)) >= 0) a++;
    while (b > a && chars.indexOf(s.charAt(b - 1)) >= 0) b--;
    return s.substring(a, b);
  }
}
