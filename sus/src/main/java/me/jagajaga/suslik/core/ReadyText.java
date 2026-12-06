/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.function.Predicate;

/**
 * The words of a late answer's notice (feature deeplinks, ui/SusOpenNotice): "&lt;chat title&gt; is ready". When it doesn't
 * fit, only the title is cut ("Plans for the spring move: the storage unit… is ready"): what happened stays readable, as
 * on the Mac.
 */
public final class ReadyText {
  private ReadyText () { }

  /**
   * [format] with the whole [title] when [fits] takes it, else with the longest start of the title that fits, cut at a
   * word where one is near and ended with "…". At least one letter of the title is kept.
   */
  public static String fit (String title, String format, Predicate<String> fits) {
    String whole = String.format(format, title);
    if (fits.test(whole)) return whole;
    int lo = 1, hi = title.length() - 1, best = 1;
    while (lo <= hi) {
      int mid = (lo + hi) >>> 1;
      if (fits.test(cut(title, mid, format))) {
        best = mid;
        lo = mid + 1;
      } else {
        hi = mid - 1;
      }
    }
    // A word's end within the last few letters reads better than half a word.
    int space = title.lastIndexOf(' ', best);
    if (space > 0 && best - space <= 8 && fits.test(cut(title, space, format))) best = space;
    return cut(title, best, format);
  }

  private static String cut (String title, int n, String format) {
    String start = title.substring(0, n).replaceAll("[\\s,.:;\\-–—]+$", "");
    if (start.isEmpty()) start = title.substring(0, 1);
    return String.format(format, start + "…");
  }
}
