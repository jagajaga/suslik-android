/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Semantic zoom of the circles (owner, 2026-11-19: "show lines, make it more interactive and if I zoom in show more
 * people"). The server sends every member of his circles with a reveal rank; at the fitted size the app shows the first
 * [base] of them (each circle's leads among them), and as he pinches in the visible area shrinks with the square of the
 * scale, so about base × scale² people fit: person number k (0-based, in reveal order) appears at scale √((k + 1) / base).
 * Zooming out hides them again. Positions never depend on the zoom (GraphLayout lays everyone out once, spacing two people
 * by what they need at the first scale both are shown), so revealing never moves a dot.
 *
 * Lines: a tie shows when both people do; each person keeps only their strongest few, more as he zooms in (bridges
 * between circles always, the tapped person's all), so no picture is a hairball. Pure math, checked on the JVM.
 */
// feature: graphs, graphs.circles.zoom, graphs.circles.lines
public final class GraphReveal {
  private GraphReveal () { }

  /** People at the fitted size: one per this many dp square of the drawing, and never fewer than MIN_BASE. */
  public static final float CELL_DP = 68f;
  public static final int MIN_BASE = 12;

  /** How many people the fitted picture shows for a drawing of [widthDp] × [heightDp]. */
  public static int baseCount (float widthDp, float heightDp) {
    return Math.max(MIN_BASE, Math.round(widthDp * heightDp / (CELL_DP * CELL_DP)));
  }

  /**
   * The scale at which each node first shows: 1 for the first [base] in [order] and for every lead, then √((k + 1) / base).
   * An answer without ranks (older server, other views) shows everyone at 1.
   */
  public static float[] revealScales (Graphs.Graph g, int base) {
    int n = g.nodes.size();
    float[] at = new float[n];
    java.util.Arrays.fill(at, 1f);
    if (!g.ranked() || base <= 0) return at;
    int[] order = g.revealOrder();
    for (int k = 0; k < order.length; k++) {
      int i = order[k];
      at[i] = g.nodes.get(i).lead ? 1f : (float) Math.max(1.0, Math.sqrt((k + 1.0) / base));
    }
    return at;
  }

  /** Which nodes show at [scale]: revealed by now, or [forced] (a focused circle's people, the tapped one's neighbours). */
  public static boolean[] visible (float[] revealAt, float scale, boolean[] forced) {
    boolean[] out = new boolean[revealAt.length];
    // A hair of slack: a pinch that stops at exactly a person's scale shows them.
    for (int i = 0; i < out.length; i++) out[i] = revealAt[i] <= scale * 1.0001f || (forced != null && forced[i]);
    return out;
  }

  /**
   * Lines each person keeps at [scale]: 2 at the fitted size, 3 once zoomed, 4 from 3× (all of them made the close-up
   * a hairball on the emulator captures; the tapped person still shows every one).
   */
  public static int linesPerPerson (float scale) {
    return scale < 1.6f ? 2 : scale < 3f ? 3 : 4;
  }

  /**
   * Which edges are drawn: both ends visible, and the edge among the [linesPerPerson] strongest of either end (strongest
   * first; equal weights to the end revealed first). Bridges between circles and every edge of [selected] are always drawn.
   */
  public static boolean[] lines (Graphs.Graph g, boolean[] visible, float scale, int selected) {
    int m = g.edges.size();
    int[] order = g.revealOrder();
    int[] pos = new int[order.length];
    for (int k = 0; k < order.length; k++) pos[order[k]] = k;
    boolean[] out = new boolean[m];
    int per = linesPerPerson(scale);
    List<List<Integer>> at = new ArrayList<>();
    for (int i = 0; i < g.nodes.size(); i++) at.add(new ArrayList<>());
    for (int e = 0; e < m; e++) {
      Graphs.Edge x = g.edges.get(e);
      if (!visible[x.a] || !visible[x.b]) continue;
      if (x.bridge || x.a == selected || x.b == selected || per == Integer.MAX_VALUE) out[e] = true;
      at.get(x.a).add(e);
      at.get(x.b).add(e);
    }
    if (per == Integer.MAX_VALUE) return out;
    for (int i = 0; i < at.size(); i++) {
      List<Integer> es = at.get(i);
      if (es.isEmpty()) continue;
      final int self = i;
      Collections.sort(es, (p, q) -> {
        Graphs.Edge a = g.edges.get(p), b = g.edges.get(q);
        int c = Double.compare(b.weight, a.weight);
        if (c != 0) return c;
        int oa = a.a == self ? a.b : a.a, ob = b.a == self ? b.b : b.a;
        c = Integer.compare(pos[oa], pos[ob]);
        return c != 0 ? c : Integer.compare(p, q);
      });
      for (int k = 0; k < Math.min(per, es.size()); k++) out[es.get(k)] = true;
    }
    return out;
  }

  /** How many are visible. */
  public static int count (boolean[] visible) {
    int c = 0;
    for (boolean v : visible) if (v) c++;
    return c;
  }
}
