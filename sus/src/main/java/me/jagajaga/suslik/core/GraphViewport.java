/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * Pinch-zoom and pan of a graph (screen pixels), and what a tap hits. At scale 1 the whole graph fits the view; a pinch
 * zooms about the point between the fingers (that point stays under them); a drag pans, never past the graph's edges;
 * scale stays in [1, {@link #MAX_SCALE}]. Taps: the nearest dot whose target (at least [minHit] around its centre, the
 * finger's size even for a small dot) holds the point; else the nearest line within [lineHit]. Pure math, checked on
 * the JVM.
 */
// feature: graphs
public final class GraphViewport {
  public static final float MAX_SCALE = 6f;

  /** screen = content * scale + translation (content = the graph laid out to fill the view at scale 1). */
  public float scale = 1f, tx = 0f, ty = 0f;

  public float toScreenX (float cx) { return cx * scale + tx; }
  public float toScreenY (float cy) { return cy * scale + ty; }
  public float toContentX (float sx) { return (sx - tx) / scale; }
  public float toContentY (float sy) { return (sy - ty) / scale; }

  public boolean isZoomed () { return scale > 1.01f; }

  public void reset () {
    scale = 1f;
    tx = 0f;
    ty = 0f;
  }

  /** Zooms by [factor] keeping the content under ([fx], [fy]) where it is; the view is [w] × [h]. */
  public void zoomAt (float factor, float fx, float fy, float w, float h) {
    if (!(factor > 0) || Float.isInfinite(factor)) return;
    float s = Math.max(1f, Math.min(MAX_SCALE, scale * factor));
    float cx = toContentX(fx), cy = toContentY(fy);
    scale = s;
    tx = fx - cx * s;
    ty = fy - cy * s;
    clamp(w, h);
  }

  public void pan (float dx, float dy, float w, float h) {
    tx += dx;
    ty += dy;
    clamp(w, h);
  }

  /** The zoomed graph always covers the view: no empty band past its edge. */
  public void clamp (float w, float h) {
    tx = Math.max(w - w * scale, Math.min(0f, tx));
    ty = Math.max(h - h * scale, Math.min(0f, ty));
  }

  /** Whether a pan by [dx] would move the picture (false at an edge: the gesture is free to go elsewhere). */
  public boolean canPanX (float dx, float w) {
    if (!isZoomed()) return false;
    return dx > 0 ? tx < 0f : tx > w - w * scale;
  }

  /** Index of the dot hit at screen (px, py), or -1. [x], [y], [r] in screen pixels. */
  public static int hitNode (float px, float py, float[] x, float[] y, float[] r, float minHit) {
    int best = -1;
    float bestD = Float.MAX_VALUE;
    for (int i = 0; i < x.length; i++) {
      float dx = px - x[i], dy = py - y[i];
      float d = dx * dx + dy * dy;
      float reach = Math.max(r[i], minHit);
      if (d <= reach * reach && d < bestD) {
        bestD = d;
        best = i;
      }
    }
    return best;
  }

  /** Index of the line (from a[k] to b[k]) nearest to (px, py) within [tolerance], or -1. */
  public static int hitEdge (float px, float py, float[] x, float[] y, int[] a, int[] b, float tolerance) {
    int best = -1;
    float bestD = tolerance * tolerance;
    for (int k = 0; k < a.length; k++) {
      float d = segmentDistance2(px, py, x[a[k]], y[a[k]], x[b[k]], y[b[k]]);
      if (d <= bestD) {
        bestD = d;
        best = k;
      }
    }
    return best;
  }

  static float segmentDistance2 (float px, float py, float ax, float ay, float bx, float by) {
    float vx = bx - ax, vy = by - ay;
    float len = vx * vx + vy * vy;
    float t = len <= 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * vx + (py - ay) * vy) / len));
    float dx = px - (ax + t * vx), dy = py - (ay + t * vy);
    return dx * dx + dy * dy;
  }
}
