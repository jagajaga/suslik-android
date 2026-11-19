/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Which names a graph shows, and where (screen pixels): a label only where it fits (the rule of the chat's graph
 * pictures, graph_view.html): never over another label, never over another dot, never past the drawing's edges. The
 * subjects ([must], the focus nodes) are always labelled; the rest by [order] (most important first) while room is left.
 * Each label tries below its dot, above, right, left; a node with a [side] (the meetings view's columns) tries that side
 * first; side 2 (a picture without lines) tries beside the dot before above and below. Pure geometry, so it is checked on the JVM.
 */
// feature: graphs
public final class GraphLabels {
  private GraphLabels () { }

  public static final class Placed {
    /** Whether node i's label is drawn, and its box (left, top, right, bottom) when it is. */
    public final boolean[] shown;
    public final float[] left, top, right, bottom;

    Placed (int n) {
      shown = new boolean[n];
      left = new float[n];
      top = new float[n];
      right = new float[n];
      bottom = new float[n];
    }

    public int count () {
      int c = 0;
      for (boolean s : shown) if (s) c++;
      return c;
    }
  }

  /**
   * @param x,y      dot centres
   * @param r        dot radii
   * @param w        label widths (measured text), h the label height
   * @param gap      space between a dot and its label
   * @param order    nodes by importance, most important first (every node once)
   * @param must     always labelled
   * @param side     -1 left first, 1 right first, 0 below first; null = 0 for all
   * @param minX,minY,maxX,maxY  the area labels must stay in
   */
  public static Placed place (float[] x, float[] y, float[] r, float[] w, float h, float gap, int[] order, boolean[] must, int[] side,
                              float minX, float minY, float maxX, float maxY) {
    int n = x.length;
    Placed out = new Placed(n);
    List<float[]> taken = new ArrayList<>();
    // Subjects first, then the rest by importance.
    int[] seq = new int[n];
    int k = 0;
    for (int i : order) if (must != null && must[i]) seq[k++] = i;
    for (int i : order) if (must == null || !must[i]) seq[k++] = i;
    for (int s = 0; s < k; s++) {
      int i = seq[s];
      if (w[i] <= 0) continue;
      boolean required = must != null && must[i];
      float[] best = null;
      float[] fallback = null;
      for (float[] c : candidates(x[i], y[i], r[i], w[i], h, gap, side != null ? side[i] : 0)) {
        boolean inside = c[0] >= minX && c[1] >= minY && c[2] <= maxX && c[3] <= maxY;
        if (!inside) {
          if (required && fallback == null) fallback = clampInto(c, minX, minY, maxX, maxY);
          continue;
        }
        if (hitsLabel(c, taken) || hitsDot(c, i, x, y, r)) {
          if (required && fallback == null) fallback = c;
          continue;
        }
        best = c;
        break;
      }
      if (best == null && required) best = fallback;
      if (best == null) continue;
      taken.add(best);
      out.shown[i] = true;
      out.left[i] = best[0];
      out.top[i] = best[1];
      out.right[i] = best[2];
      out.bottom[i] = best[3];
    }
    return out;
  }

  private static float[][] candidates (float cx, float cy, float r, float w, float h, float gap, int side) {
    float[] below = {cx - w / 2, cy + r + gap, cx + w / 2, cy + r + gap + h};
    float[] above = {cx - w / 2, cy - r - gap - h, cx + w / 2, cy - r - gap};
    float[] right = {cx + r + gap, cy - h / 2, cx + r + gap + w, cy + h / 2};
    float[] left = {cx - r - gap - w, cy - h / 2, cx - r - gap, cy + h / 2};
    // Then the diagonals: a crowded spot still names most of its dots.
    float d = r * 0.7f + gap;
    float[] belowRight = {cx + d, cy + d, cx + d + w, cy + d + h};
    float[] belowLeft = {cx - d - w, cy + d, cx - d, cy + d + h};
    float[] aboveRight = {cx + d, cy - d - h, cx + d + w, cy - d};
    float[] aboveLeft = {cx - d - w, cy - d - h, cx - d, cy - d};
    // 2: beside the dot first (a picture without lines: a name above or below reads as its neighbour's).
    if (side == 2) return new float[][] {right, left, belowRight, belowLeft, aboveRight, aboveLeft, below, above};
    if (side < 0) return new float[][] {left, below, above, belowLeft, aboveLeft};
    if (side > 0) return new float[][] {right, below, above, belowRight, aboveRight};
    return new float[][] {below, above, right, left, belowRight, belowLeft, aboveRight, aboveLeft};
  }

  private static float[] clampInto (float[] c, float minX, float minY, float maxX, float maxY) {
    float w = c[2] - c[0], h = c[3] - c[1];
    float l = Math.max(minX, Math.min(c[0], maxX - w));
    float t = Math.max(minY, Math.min(c[1], maxY - h));
    return new float[] {l, t, l + w, t + h};
  }

  static boolean hitsLabel (float[] c, List<float[]> taken) {
    for (float[] t : taken) if (c[0] < t[2] && t[0] < c[2] && c[1] < t[3] && t[1] < c[3]) return true;
    return false;
  }

  /** Whether the box covers any other dot (circle against rectangle). */
  static boolean hitsDot (float[] c, int self, float[] x, float[] y, float[] r) {
    for (int j = 0; j < x.length; j++) {
      if (j == self) continue;
      float nx = Math.max(c[0], Math.min(x[j], c[2]));
      float ny = Math.max(c[1], Math.min(y[j], c[3]));
      float dx = x[j] - nx, dy = y[j] - ny;
      if (dx * dx + dy * dy < r[j] * r[j]) return true;
    }
    return false;
  }
}
