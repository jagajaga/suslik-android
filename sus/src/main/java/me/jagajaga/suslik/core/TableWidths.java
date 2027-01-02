/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.Arrays;

/** How wide the columns of a table in an answer are. Only sums: what a cell needs is measured by who draws it. */
public final class TableWidths {
  private TableWidths () { }

  /**
   * The width of each column, all of {@code room} together; or null when some would be too narrow to read, and the rows
   * are better shown one under another.
   *
   * @param natural the widest cell of each column, each of its lines on one line
   * @param word the longest word of each column: it is not broken
   * @param narrow no column with more in it is narrower than this
   * @param roomy no column with long text (more than 4 times {@code narrow}) is narrower than this
   */
  public static int[] of (int[] natural, int[] word, int room, int narrow, int roomy) {
    final int n = natural.length;
    int[] least = new int[n];
    long all = 0, leastAll = 0;
    int widest = 1;
    for (int i = 0; i < n; i++) {
      least[i] = Math.min(natural[i], Math.max(word[i], natural[i] > narrow * 4 ? roomy : narrow));
      all += natural[i];
      leastAll += least[i];
      widest = Math.max(widest, natural[i]);
    }
    if (leastAll > room) return null;
    int[] out = new int[n];
    if (all <= room) { // what is left over goes to each by what it has
      for (int i = 0; i < n; i++) out[i] = all == 0 ? room / n : natural[i] + (int) ((room - all) * natural[i] / all);
    } else {
      int low = 0, high = widest; // the widest any column may be
      while (low < high) {
        int mid = (low + high + 1) / 2;
        if (sum(natural, least, mid) <= room) low = mid; else high = mid - 1;
      }
      for (int i = 0; i < n; i++) out[i] = Math.max(least[i], Math.min(natural[i], low));
    }
    int last = 0;
    for (int i = 1; i < n; i++) if (out[i] >= out[last]) last = i;
    out[last] += room - Arrays.stream(out).sum();
    return out;
  }

  private static long sum (int[] natural, int[] least, int most) {
    long s = 0;
    for (int i = 0; i < natural.length; i++) s += Math.max(least[i], Math.min(natural[i], most));
    return s;
  }
}
