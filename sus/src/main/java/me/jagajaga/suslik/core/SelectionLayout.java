/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 *
 * In-bubble text selection geometry. Behaviour modelled on official Telegram for Android's
 * TextSelectionHelper (DrKLO/Telegram, GPLv2 or later); this is an independent implementation
 * for Telegram X's own text engine.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Maps character offsets of a laid-out text to positions and back, for drawing a selection,
 * placing its handles and hit-testing touches. Pure Java (no Android): the app fills it with the
 * runs Telegram X's {@code Text} drew (one run per text part, each on one line).
 *
 * <p>Offsets are into the full text; a run covers [start, end). Runs that are a single picture
 * (emoji, custom emoji) are atomic: a caret can only sit before or after them.
 */
// feature: chat.selection.text
public final class SelectionLayout {
  /** Width of the first {@code count} characters of a run (from its start). */
  public interface Measurer {
    float advance (int runIndex, int count);
  }

  public static final class Run {
    public final int start, end, line;
    public final float x, top, bottom, width;
    public final boolean atomic, rtl;

    Run (int start, int end, int line, float x, float top, float bottom, float width, boolean atomic, boolean rtl) {
      this.start = start;
      this.end = end;
      this.line = line;
      this.x = x;
      this.top = top;
      this.bottom = bottom;
      this.width = width;
      this.atomic = atomic;
      this.rtl = rtl;
    }
  }

  /** A caret: x and the vertical extent of its line. */
  public static final class Caret {
    public final float x, top, bottom;

    Caret (float x, float top, float bottom) {
      this.x = x;
      this.top = top;
      this.bottom = bottom;
    }
  }

  private final List<Run> runs = new ArrayList<>();
  private final Measurer measurer;
  private final int textLength;

  public SelectionLayout (int textLength, Measurer measurer) {
    this.textLength = textLength;
    this.measurer = measurer;
  }

  /** Adds a run; runs must be added in text order. Empty runs are ignored. */
  public void addRun (int start, int end, int line, float x, float top, float bottom, float width, boolean atomic, boolean rtl) {
    if (end <= start || start < 0 || end > textLength) return;
    runs.add(new Run(start, end, line, x, top, bottom, width, atomic, rtl));
  }

  public int runCount () {
    return runs.size();
  }

  public Run run (int index) {
    return runs.get(index);
  }

  public boolean isEmpty () {
    return runs.isEmpty();
  }

  public int textLength () {
    return textLength;
  }

  /** First and last offsets that are covered by any run (what "select all" selects). */
  public int firstOffset () {
    return runs.isEmpty() ? 0 : runs.get(0).start;
  }

  public int lastOffset () {
    return runs.isEmpty() ? 0 : runs.get(runs.size() - 1).end;
  }

  /**
   * How far right of where its text was laid out a message is drawn: the swipe ({@code swipe}, px) plus the room the
   * check circle takes in selection mode ({@code selectableOffset}, px; it opens on the left, so in RTL the content moves
   * left). Telegram X applies both as canvas translations around the text it draws; a layout built from the text's own
   * coordinates is off by this much (owner, 2026-11-22: the highlight sat two letters left of the selected word).
   */
  public static float contentShift (float swipe, int selectableOffset, boolean rtl) {
    return swipe + (rtl ? -selectableOffset : selectableOffset);
  }

  // Offset → position

  private float charX (int runIndex, int offset) {
    Run r = runs.get(runIndex);
    int k = Math.max(0, Math.min(offset - r.start, r.end - r.start));
    float adv;
    if (r.atomic) {
      adv = k == 0 ? 0f : r.width;
    } else {
      adv = Math.max(0f, Math.min(r.width, measurer.advance(runIndex, k)));
    }
    return r.rtl ? r.x + r.width - adv : r.x + adv;
  }

  /**
   * Where a caret for {@code offset} goes. At a run boundary, {@code preferEnd} puts it at the end
   * of the previous run (selection end handles) rather than the start of the next (start handles),
   * which matters where a line wraps.
   */
  public Caret caret (int offset, boolean preferEnd) {
    if (runs.isEmpty()) return new Caret(0, 0, 0);
    int endsHere = -1, startsHere = -1, prev = -1, next = -1;
    for (int i = 0; i < runs.size(); i++) {
      Run r = runs.get(i);
      if (offset > r.start && offset < r.end) return at(i, offset);
      if (r.end == offset && endsHere < 0) endsHere = i;
      if (r.start == offset && startsHere < 0) startsHere = i;
      if (r.end <= offset) prev = i;
      if (r.start >= offset && next < 0) next = i;
    }
    if (preferEnd && endsHere >= 0) return at(endsHere, offset);
    if (startsHere >= 0) return at(startsHere, offset);
    if (endsHere >= 0) return at(endsHere, offset);
    // in a gap (a trimmed space or a line break) or outside the text
    int pick = preferEnd ? (prev >= 0 ? prev : next) : (next >= 0 ? next : prev);
    Run r = runs.get(pick);
    return at(pick, pick == prev ? r.end : r.start);
  }

  private Caret at (int runIndex, int offset) {
    Run r = runs.get(runIndex);
    return new Caret(charX(runIndex, offset), r.top, r.bottom);
  }

  // Position → offset

  /** The offset nearest to (x, y): the closest line by y, then the nearest character boundary. */
  public int offsetAt (float x, float y) {
    if (runs.isEmpty()) return 0;
    // pick the line whose vertical span is nearest to y
    int bestLine = runs.get(0).line;
    float bestDist = Float.MAX_VALUE;
    for (Run r : runs) {
      float d = y < r.top ? r.top - y : y > r.bottom ? y - r.bottom : 0f;
      if (d < bestDist) {
        bestDist = d;
        bestLine = r.line;
      }
    }
    int bestOffset = -1;
    float bestDx = Float.MAX_VALUE;
    for (int i = 0; i < runs.size(); i++) {
      Run r = runs.get(i);
      if (r.line != bestLine) continue;
      if (r.atomic) {
        for (int off : new int[] {r.start, r.end}) {
          float dx = Math.abs(charX(i, off) - x);
          if (dx < bestDx) { bestDx = dx; bestOffset = off; }
        }
        continue;
      }
      // binary search for the boundary nearest x (advances grow with k)
      int lo = 0, hi = r.end - r.start;
      float target = r.rtl ? r.x + r.width - x : x - r.x;
      while (lo < hi) {
        int mid = (lo + hi) >>> 1;
        if (measurer.advance(i, mid) < target) lo = mid + 1; else hi = mid;
      }
      for (int k = Math.max(0, lo - 1); k <= Math.min(r.end - r.start, lo); k++) {
        float dx = Math.abs(charX(i, r.start + k) - x);
        if (dx < bestDx) { bestDx = dx; bestOffset = r.start + k; }
      }
    }
    return bestOffset < 0 ? runs.get(0).start : bestOffset;
  }

  // Selection rectangles

  /** Rectangles (left, top, right, bottom) covering [selStart, selEnd), one per touched run. */
  public List<float[]> rects (int selStart, int selEnd) {
    List<float[]> out = new ArrayList<>();
    int a = Math.min(selStart, selEnd), b = Math.max(selStart, selEnd);
    if (a == b) return out;
    for (int i = 0; i < runs.size(); i++) {
      Run r = runs.get(i);
      int s = Math.max(a, r.start), e = Math.min(b, r.end);
      if (s >= e) continue;
      float x1 = charX(i, s), x2 = charX(i, e);
      float left = Math.min(x1, x2), right = Math.max(x1, x2);
      // extend over the gap to the next run on the same line when that gap is selected too
      if (i + 1 < runs.size()) {
        Run n = runs.get(i + 1);
        if (n.line == r.line && e == r.end && b >= n.start && n.start >= r.end) {
          float nx = n.rtl ? n.x + n.width : n.x;
          if (!r.rtl && nx > right) right = nx;
        }
      }
      out.add(new float[] {left, r.top, right, r.bottom});
    }
    return out;
  }

  // Words

  private static boolean isWordChar (char c) {
    return Character.isLetterOrDigit(c) || c == '_' || c == '\'' || c == '’' || Character.getType(c) == Character.NON_SPACING_MARK;
  }

  /** [start, end) of the word at offset (or the single character there if it is not a word char). */
  public static int[] wordAt (CharSequence text, int offset) {
    int n = text.length();
    if (n == 0) return new int[] {0, 0};
    int o = Math.max(0, Math.min(offset, n - 1));
    if (!isWordChar(text.charAt(o)) && o > 0 && isWordChar(text.charAt(o - 1))) o--;
    if (!isWordChar(text.charAt(o))) return new int[] {o, Math.min(n, o + 1)};
    int s = o, e = o + 1;
    while (s > 0 && isWordChar(text.charAt(s - 1))) s--;
    while (e < n && isWordChar(text.charAt(e))) e++;
    return new int[] {s, e};
  }

  /** The word boundary nearest to offset (start or end of the word it is in). */
  public static int snapToWord (CharSequence text, int offset, boolean towardsEnd) {
    if (offset <= 0 || offset >= text.length()) return Math.max(0, Math.min(offset, text.length()));
    if (!isWordChar(text.charAt(offset - 1)) || !isWordChar(text.charAt(offset))) return offset; // already at a boundary
    int[] w = wordAt(text, offset);
    return towardsEnd ? w[1] : w[0];
  }
}
