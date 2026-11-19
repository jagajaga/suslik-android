/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Where each dot of a Graphs answer goes: deterministic (the same answer always lands the same way, nothing random, so
 * the picture does not jump on a refresh) and laid out per view, as the spec asks (the design notes §4):
 * <ul>
 *   <li>circles (network): each circle a cluster (heavier people in its middle), clusters around the centre in proportion
 *   to their size, then a force pass settles ties and clusters;</li>
 *   <li>person: the person in the middle (its pin), direct ties on a ring by circle and strength, people known only
 *   through them on an outer ring next to whom they know;</li>
 *   <li>path (intro): the two ends at their pins (you left, them right), a chain of people on the line between, shared
 *   places and mutual contacts in the middle, ranked from the top;</li>
 *   <li>meetings: meetings in a column on the left by date (newest on top), people and topics on the right, each next to
 *   the meetings that name it.</li>
 * </ul>
 * Then no two dots closer than [minSep] where the area allows it, and all inside the box. Coordinates: x in [-1, 1],
 * y in [-aspect, aspect] (aspect = height / width of the drawing), so one scale maps both to the screen. Runs off the UI
 * thread (a few ms for the 80 dots the server sends at most).
 */
// feature: graphs
public final class GraphLayout {
  private GraphLayout () { }

  public static final class Result {
    public final double[] x, y;
    public final double aspect;
    /** Meetings view: which side a label goes (-1 left of the dot, 1 right, 0 anywhere). */
    public final int[] side;

    Result (double[] x, double[] y, double aspect, int[] side) {
      this.x = x;
      this.y = y;
      this.aspect = aspect;
      this.side = side;
    }
  }

  /** Forces of the circles view: other circles push harder, each pulls its own together, all drift to the middle. */
  private static final double REPEL_OTHER = 1.2, CLUSTER_PULL = 0.3, GRAVITY = 0.15;
  /** How much a free layout may be stretched along its short side to fill the box. */
  private static final double STRETCH = 1.4;

  private static final double GOLDEN = StrictMath.PI * (3 - StrictMath.sqrt(5));

  /** The meetings view's column positions (x): meetings, then people and topics. */
  public static final double MEETINGS_LEFT = -0.5, MEETINGS_RIGHT = 0.06;

  public static Result layout (Graphs.Graph g, double aspect, double minSep) {
    return layout(g, aspect, minSep, null);
  }

  /**
   * [revealAt]: the zoom at which each dot first shows (GraphReveal; null = all at once). Two dots are kept
   * minSep / (the larger of their two scales) apart: far enough for the first zoom at which both are on screen, so the
   * circles' many people fit and revealing them never moves anyone.
   */
  public static Result layout (Graphs.Graph g, double aspect, double minSep, float[] revealAt) {
    int n = g.nodes.size();
    double[] x = new double[n], y = new double[n];
    int[] side = new int[n];
    boolean[] fixed = new boolean[n];
    if (n == 0) return new Result(x, y, aspect, side);
    String view = g.view == null ? "" : g.view;
    switch (view) {
      case "meetings":
        meetings(g, aspect, x, y, side, fixed);
        break;
      case "person":
        person(g, aspect, minSep, x, y, fixed);
        break;
      case "path":
        path(g, aspect, minSep, x, y, fixed);
        break;
      default:
        network(g, aspect, minSep, x, y, fixed);
        // Circles: names beside their dots (a name above or below reads as its neighbour's).
        if (g.edges.isEmpty() || "network".equals(view)) java.util.Arrays.fill(side, 2);
        break;
    }
    separate(x, y, fixed, aspect, minSep, revealAt);
    return new Result(x, y, aspect, side);
  }

  // ---------------------------------------------------------------- circles

  private static void network (Graphs.Graph g, double aspect, double minSep, double[] x, double[] y, boolean[] fixed) {
    int n = g.nodes.size();
    // Clusters by colour slot, biggest first; grey (-1) last.
    Map<Integer, List<Integer>> groups = new LinkedHashMap<>();
    for (int i = 0; i < n; i++) {
      int key = g.nodes.get(i).group;
      List<Integer> l = groups.get(key);
      if (l == null) groups.put(key, l = new ArrayList<>());
      l.add(i);
    }
    List<Integer> keys = new ArrayList<>(groups.keySet());
    Collections.sort(keys, (a, b) -> {
      if ((a == -1) != (b == -1)) return a == -1 ? 1 : -1;
      int c = Integer.compare(groups.get(b).size(), groups.get(a).size());
      return c != 0 ? c : Integer.compare(a, b);
    });
    double s = minSep * 1.35;
    double[] radius = new double[keys.size()];
    double ring = 0;
    for (int k = 0; k < keys.size(); k++) {
      radius[k] = s * StrictMath.sqrt(groups.get(keys.get(k)).size()) * 0.62 + s * 0.5;
      ring += 2 * radius[k] + s;
    }
    ring = keys.size() > 1 ? ring / (2 * StrictMath.PI) : 0;
    double angle = -StrictMath.PI / 2;
    double total = 0;
    for (double r : radius) total += 2 * r + s;
    int[] slotOf = new int[n];
    double[] cx = new double[keys.size()], cy = new double[keys.size()];
    for (int k = 0; k < keys.size(); k++) {
      double share = (2 * radius[k] + s) / total * 2 * StrictMath.PI;
      double a = angle + share / 2;
      angle += share;
      cx[k] = ring * StrictMath.cos(a);
      cy[k] = ring * StrictMath.sin(a);
      List<Integer> members = new ArrayList<>(groups.get(keys.get(k)));
      Collections.sort(members, byWeight(g));
      for (int m = 0; m < members.size(); m++) {
        int i = members.get(m);
        slotOf[i] = k;
        // Vogel's sunflower: heavier people in the middle of their circle.
        double rr = s * 0.62 * StrictMath.sqrt(m + 0.5);
        x[i] = cx[k] + rr * StrictMath.cos(m * GOLDEN);
        y[i] = cy[k] + rr * StrictMath.sin(m * GOLDEN);
      }
    }
    // Contexts (no ties drawn): someone in several circles is also pulled to the others, so a bridge sits between them.
    int[][] also = new int[n][];
    for (int i = 0; i < n; i++) {
      List<Integer> more = new ArrayList<>();
      for (int cid : g.nodes.get(i).circles) {
        Graphs.Group gr = g.group(cid);
        int key = gr != null ? gr.color : cid;
        int k = keys.indexOf(key);
        if (k >= 0 && k != slotOf[i] && !more.contains(k)) more.add(k);
      }
      also[i] = new int[more.size()];
      for (int k = 0; k < more.size(); k++) also[i][k] = more.get(k);
    }
    forces(g, x, y, fixed, slotOf, also, s * 1.2, 260);
    fit(x, y, fixed, aspect);
  }

  /** Fruchterman–Reingold with each node also pulled to its own cluster's middle (circles stay together). */
  private static void forces (Graphs.Graph g, double[] x, double[] y, boolean[] fixed, int[] slotOf, int[][] also, double k, int iterations) {
    int n = x.length;
    if (n < 2) return;
    double[] dx = new double[n], dy = new double[n];
    int slots = 0;
    for (int v : slotOf) slots = Math.max(slots, v + 1);
    double[] sx = new double[slots], sy = new double[slots];
    int[] sn = new int[slots];
    double span = 0;
    for (int i = 0; i < n; i++) span = Math.max(span, Math.max(Math.abs(x[i]), Math.abs(y[i])));
    double t = Math.max(span, k) * 0.12;
    // Contexts (the circles view, and any graph without ties): the circles hold people together, so they pull harder and
    // push other circles further; ties only nudge (a strong tie inside a circle, a bridge between two).
    boolean contexts = g.edges.isEmpty() || "network".equals(g.view);
    double pullK = contexts ? 2.0 : CLUSTER_PULL;
    double repelK = contexts ? 2.0 : REPEL_OTHER;
    for (int it = 0; it < iterations; it++) {
      Arrays.fill(dx, 0);
      Arrays.fill(dy, 0);
      for (int i = 0; i < n; i++) {
        for (int j = i + 1; j < n; j++) {
          double ex = x[i] - x[j], ey = y[i] - y[j];
          double d2 = ex * ex + ey * ey;
          if (d2 < 1e-12) {
            ex = 1e-3 * ((i * 7 + j) % 5 - 2);
            ey = 1e-3 * ((i * 3 + j) % 7 - 3);
            d2 = ex * ex + ey * ey + 1e-12;
          }
          double f = k * k / d2 * (slotOf[i] == slotOf[j] ? 1 : repelK);
          dx[i] += ex * f;
          dy[i] += ey * f;
          dx[j] -= ex * f;
          dy[j] -= ey * f;
        }
      }
      for (Graphs.Edge e : g.edges) {
        double ex = x[e.a] - x[e.b], ey = y[e.a] - y[e.b];
        double d = StrictMath.sqrt(ex * ex + ey * ey);
        double f = d / k * (0.35 + 0.65 * e.weight) * (slotOf[e.a] == slotOf[e.b] ? 1 : 0.35) * (contexts ? 0.25 : 1);
        dx[e.a] -= ex * f;
        dy[e.a] -= ey * f;
        dx[e.b] += ex * f;
        dy[e.b] += ey * f;
      }
      Arrays.fill(sx, 0);
      Arrays.fill(sy, 0);
      Arrays.fill(sn, 0);
      for (int i = 0; i < n; i++) {
        sx[slotOf[i]] += x[i];
        sy[slotOf[i]] += y[i];
        sn[slotOf[i]]++;
      }
      for (int i = 0; i < n; i++) {
        int c = slotOf[i];
        double gx = sx[c] / sn[c] - x[i], gy = sy[c] / sn[c] - y[i];
        double pull = StrictMath.sqrt(gx * gx + gy * gy) / k * pullK;
        double r = StrictMath.sqrt(x[i] * x[i] + y[i] * y[i]) / k * GRAVITY;
        dx[i] += gx * pull - x[i] * r;
        dy[i] += gy * pull - y[i] * r;
        for (int o : also[i]) {
          if (sn[o] == 0) continue;
          double ox = sx[o] / sn[o] - x[i], oy = sy[o] / sn[o] - y[i];
          double op = StrictMath.sqrt(ox * ox + oy * oy) / k * pullK * 0.6;
          dx[i] += ox * op;
          dy[i] += oy * op;
        }
      }
      for (int i = 0; i < n; i++) {
        if (fixed[i]) continue;
        double d = StrictMath.sqrt(dx[i] * dx[i] + dy[i] * dy[i]);
        if (d < 1e-12) continue;
        double step = Math.min(d, t);
        x[i] += dx[i] / d * step;
        y[i] += dy[i] / d * step;
      }
      t = Math.max(t * 0.975, k * 0.004);
    }
  }

  /** Scales and centres free layouts (no pins) to fill the box. */
  private static void fit (double[] x, double[] y, boolean[] fixed, double aspect) {
    for (boolean f : fixed) if (f) return;
    double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
    for (int i = 0; i < x.length; i++) {
      minX = Math.min(minX, x[i]);
      maxX = Math.max(maxX, x[i]);
      minY = Math.min(minY, y[i]);
      maxY = Math.max(maxY, y[i]);
    }
    double w = maxX - minX, h = maxY - minY;
    double mx = (minX + maxX) / 2, my = (minY + maxY) / 2;
    double fx = w < 1e-9 ? Double.MAX_VALUE : 2 / w, fy = h < 1e-9 ? Double.MAX_VALUE : 2 * aspect / h;
    double sc = Math.min(fx, fy);
    if (sc == Double.MAX_VALUE) sc = 1;
    // A wide layout in a tall box (or the other way) is stretched a little along its short side: fills the drawing
    // without distorting the circles much.
    double sx = Math.min(fx, sc * STRETCH), sy = Math.min(fy, sc * STRETCH);
    for (int i = 0; i < x.length; i++) {
      x[i] = (x[i] - mx) * sx;
      y[i] = (y[i] - my) * sy;
    }
  }

  // ---------------------------------------------------------------- person

  private static void person (Graphs.Graph g, double aspect, double minSep, double[] x, double[] y, boolean[] fixed) {
    int n = g.nodes.size();
    int center = -1;
    for (int i = 0; i < n; i++) {
      Graphs.Node node = g.nodes.get(i);
      if (node.pin != null) {
        x[i] = node.pin[0];
        y[i] = node.pin[1] * aspect;
        fixed[i] = true;
        if (center < 0 && node.focus) center = i;
      }
    }
    if (center < 0) {
      for (int i = 0; i < n; i++) if (g.nodes.get(i).focus) { center = i; break; }
      if (center < 0) center = 0;
      x[center] = 0;
      y[center] = 0;
      fixed[center] = true;
    }
    final int c = center;
    List<Integer> inner = new ArrayList<>(), outer = new ArrayList<>();
    for (int i = 0; i < n; i++) {
      if (fixed[i]) continue;
      boolean direct = g.edge(i, c) != null && !g.nodes.get(i).has("indirect");
      (direct ? inner : outer).add(i);
    }
    // Ring 1: by circle (colours together), strongest first within it.
    Collections.sort(inner, (a, b) -> {
      Graphs.Node p = g.nodes.get(a), q = g.nodes.get(b);
      int k = Integer.compare(p.group < 0 ? 99 : p.group, q.group < 0 ? 99 : q.group);
      if (k != 0) return k;
      Graphs.Edge ea = g.edge(a, c), eb = g.edge(b, c);
      k = Double.compare(eb != null ? eb.weight : 0, ea != null ? ea.weight : 0);
      return k != 0 ? k : p.id.compareTo(q.id);
    });
    double ry = Math.min(1, aspect);
    double[] angle = new double[n];
    ring(inner, 0.52, 0.52 * ry, minSep, x, y, angle, -StrictMath.PI / 2);
    // Ring 2: next to the people they know on ring 1 (circular mean of their angles), then spread.
    double[] want = new double[n];
    for (int i : outer) {
      double sx = 0, sy = 0;
      for (int nb : g.neighbours(i)) if (inner.contains(nb)) {
        sx += StrictMath.cos(angle[nb]);
        sy += StrictMath.sin(angle[nb]);
      }
      want[i] = sx == 0 && sy == 0 ? -StrictMath.PI / 2 : StrictMath.atan2(sy, sx);
    }
    Collections.sort(outer, (a, b) -> {
      int k = Double.compare(want[a], want[b]);
      return k != 0 ? k : g.nodes.get(a).id.compareTo(g.nodes.get(b).id);
    });
    if (!outer.isEmpty()) {
      double r = 0.9, rr = 0.9 * ry;
      double perimeter = StrictMath.PI * (3 * (r + rr) - StrictMath.sqrt((3 * r + rr) * (r + 3 * rr)));
      double step = 2 * StrictMath.PI / Math.max(outer.size(), 1);
      double minStep = Math.min(step, minSep * 1.6 / perimeter * 2 * StrictMath.PI);
      // Wanted angles, kept in order and at least minStep apart.
      double[] a = new double[outer.size()];
      for (int k = 0; k < a.length; k++) a[k] = want[outer.get(k)];
      for (int k = 1; k < a.length; k++) a[k] = Math.max(a[k], a[k - 1] + minStep);
      double over = a[a.length - 1] - a[0] - (2 * StrictMath.PI - minStep);
      if (over > 0) for (int k = 0; k < a.length; k++) a[k] -= over * k / Math.max(1, a.length - 1);
      for (int k = 0; k < a.length; k++) {
        int i = outer.get(k);
        x[i] = r * StrictMath.cos(a[k]);
        y[i] = rr * StrictMath.sin(a[k]);
      }
    }
  }

  /** Nodes evenly on an ellipse; a second, wider ring takes every other one when one ring would be too tight. */
  private static void ring (List<Integer> nodes, double rx, double ry, double minSep, double[] x, double[] y, double[] angle, double start) {
    int m = nodes.size();
    if (m == 0) return;
    double perimeter = StrictMath.PI * (3 * (rx + ry) - StrictMath.sqrt((3 * rx + ry) * (rx + 3 * ry)));
    boolean two = perimeter / m < minSep * 1.1;
    for (int k = 0; k < m; k++) {
      double a = start + 2 * StrictMath.PI * k / m;
      double f = two && k % 2 == 1 ? 1.28 : 1;
      int i = nodes.get(k);
      angle[i] = a;
      x[i] = rx * f * StrictMath.cos(a);
      y[i] = ry * f * StrictMath.sin(a);
    }
  }

  // ---------------------------------------------------------------- path

  private static void path (Graphs.Graph g, double aspect, double minSep, double[] x, double[] y, boolean[] fixed) {
    int n = g.nodes.size();
    List<Integer> pinned = new ArrayList<>();
    for (int i = 0; i < n; i++) {
      Graphs.Node node = g.nodes.get(i);
      if (node.pin != null) {
        x[i] = node.pin[0];
        y[i] = node.pin[1] * aspect;
        fixed[i] = true;
        pinned.add(i);
      }
    }
    // Without pins: "you" (or the source) left, the subject right.
    if (pinned.isEmpty()) {
      int you = -1, them = -1;
      for (int i = 0; i < n; i++) {
        Graphs.Node node = g.nodes.get(i);
        if ("you".equals(node.kind) || node.id.equals(g.sourceId)) you = i;
        else if (node.id.equals(g.subjectId)) them = i;
      }
      if (you >= 0) { x[you] = -0.82; y[you] = 0; fixed[you] = true; }
      if (them >= 0) { x[them] = 0.82; y[them] = 0; fixed[them] = true; }
    }
    List<String> chain = g.chain != null ? g.chain : Collections.<String>emptyList();
    List<Integer> chainNodes = new ArrayList<>();
    for (String id : chain) {
      int i = g.indexOf(id);
      if (i >= 0 && !fixed[i]) chainNodes.add(i);
    }
    for (int k = 0; k < chainNodes.size(); k++) {
      int i = chainNodes.get(k);
      x[i] = -0.82 + 1.64 * (k + 1) / (chainNodes.size() + 1);
      y[i] = 0;
      fixed[i] = true; // on the line, in order
    }
    List<Integer> middle = new ArrayList<>();
    for (int i = 0; i < n; i++) if (!fixed[i]) middle.add(i);
    Collections.sort(middle, (a, b) -> {
      Graphs.Node p = g.nodes.get(a), q = g.nodes.get(b);
      int k = Integer.compare("place".equals(p.kind) ? 0 : 1, "place".equals(q.kind) ? 0 : 1);
      if (k != 0) return k;
      int ra = g.mutual.indexOf(p.id), rb = g.mutual.indexOf(q.id);
      k = Integer.compare(ra < 0 ? Integer.MAX_VALUE : ra, rb < 0 ? Integer.MAX_VALUE : rb);
      if (k != 0) return k;
      k = Double.compare(q.weight, p.weight);
      return k != 0 ? k : p.id.compareTo(q.id);
    });
    int m = middle.size();
    if (m == 0) return;
    // A grid between the ends: as many columns as keep its cells near square, rows from the top.
    double w = 1.1, h = 2 * aspect * 0.86;
    int cols = Math.max(1, (int) StrictMath.round(StrictMath.sqrt(m * w / h)));
    cols = Math.min(cols, Math.max(1, (int) (w / Math.max(minSep, 1e-6)) + 1));
    int rows = (m + cols - 1) / cols;
    boolean lineFree = chainNodes.isEmpty();
    for (int k = 0; k < m; k++) {
      int r = k / cols, col = k % cols;
      int inRow = Math.min(cols, m - r * cols);
      double cx = inRow == 1 ? 0 : -w / 2 + w * col / (inRow - 1);
      double cy = rows == 1 ? (lineFree ? -minSep * 1.2 : -aspect * 0.45) : -h / 2 + h * r / (rows - 1);
      int i = middle.get(k);
      x[i] = cx;
      y[i] = cy;
    }
  }

  // ---------------------------------------------------------------- meetings

  private static void meetings (Graphs.Graph g, double aspect, double[] x, double[] y, int[] side, boolean[] fixed) {
    int n = g.nodes.size();
    List<Integer> left = new ArrayList<>(), right = new ArrayList<>();
    for (int i = 0; i < n; i++) ("meeting".equals(g.nodes.get(i).kind) ? left : right).add(i);
    // Newest on top: by date (meta.date, else the subtitle), then title.
    Collections.sort(left, (a, b) -> {
      Graphs.Node p = g.nodes.get(a), q = g.nodes.get(b);
      String da = p.date != null ? p.date : p.subtitle != null ? p.subtitle : "", db = q.date != null ? q.date : q.subtitle != null ? q.subtitle : "";
      int k = db.compareTo(da);
      return k != 0 ? k : p.id.compareTo(q.id);
    });
    double top = -aspect * 0.94, bottom = aspect * 0.94;
    column(left, top, bottom, MEETINGS_LEFT, x, y);
    for (int i : left) side[i] = -1;
    // People and topics next to the meetings that name them (mean row), people before topics on a tie.
    double[] bary = new double[n];
    for (int i : right) {
      double sum = 0;
      int c = 0;
      for (int nb : g.neighbours(i)) if (left.contains(nb)) {
        sum += left.indexOf(nb);
        c++;
      }
      bary[i] = c == 0 ? Double.MAX_VALUE : sum / c;
    }
    Collections.sort(right, (a, b) -> {
      int k = Double.compare(bary[a], bary[b]);
      if (k != 0) return k;
      Graphs.Node p = g.nodes.get(a), q = g.nodes.get(b);
      k = Integer.compare("person".equals(p.kind) ? 0 : 1, "person".equals(q.kind) ? 0 : 1);
      if (k != 0) return k;
      k = Double.compare(q.weight, p.weight);
      return k != 0 ? k : p.id.compareTo(q.id);
    });
    column(right, top, bottom, MEETINGS_RIGHT, x, y);
    for (int i : right) side[i] = 1;
    for (int i = 0; i < n; i++) fixed[i] = true;
  }

  private static void column (List<Integer> nodes, double top, double bottom, double cx, double[] x, double[] y) {
    int m = nodes.size();
    for (int k = 0; k < m; k++) {
      int i = nodes.get(k);
      x[i] = cx;
      y[i] = m == 1 ? 0 : top + (bottom - top) * k / (m - 1);
    }
  }

  /** The aspect (height / width) the meetings view needs for [rows] rows [rowSep] apart (units of the width / 2). */
  public static double meetingsAspect (Graphs.Graph g, double rowSep, double minAspect, double maxAspect) {
    int left = 0, right = 0;
    for (Graphs.Node node : g.nodes) if ("meeting".equals(node.kind)) left++; else right++;
    int rows = Math.max(left, right);
    double need = (rows - 1) * rowSep / 2 / 0.94;
    return Math.max(minAspect, Math.min(maxAspect, need));
  }

  // ---------------------------------------------------------------- spacing

  /**
   * No two dots closer than [minSep] (both move apart, a fixed one stays), everything inside the box; a bounded number of
   * passes, so a crowded answer in a small box ends as even as it can.
   */
  static void separate (double[] x, double[] y, boolean[] fixed, double aspect, double minSep) {
    separate(x, y, fixed, aspect, minSep, null);
  }

  static void separate (double[] x, double[] y, boolean[] fixed, double aspect, double minSep0, float[] revealAt) {
    int n = x.length;
    for (int pass = 0; pass < 80; pass++) {
      boolean moved = false;
      for (int i = 0; i < n; i++) {
        for (int j = i + 1; j < n; j++) {
          if (fixed[i] && fixed[j]) continue;
          double ex = x[j] - x[i], ey = y[j] - y[i];
          double d = StrictMath.sqrt(ex * ex + ey * ey);
          double minSep = revealAt == null ? minSep0 : minSep0 / Math.max(1f, Math.max(revealAt[i], revealAt[j]));
          if (d >= minSep) continue;
          if (d < 1e-9) {
            double a = (i * 31 + j * 17) % 360 * StrictMath.PI / 180;
            ex = StrictMath.cos(a);
            ey = StrictMath.sin(a);
            d = 1;
          } else {
            ex /= d;
            ey /= d;
          }
          double push = (minSep - (d < 1e-9 ? 0 : d)) + 1e-6;
          if (fixed[i]) {
            x[j] += ex * push;
            y[j] += ey * push;
          } else if (fixed[j]) {
            x[i] -= ex * push;
            y[i] -= ey * push;
          } else {
            x[i] -= ex * push / 2;
            y[i] -= ey * push / 2;
            x[j] += ex * push / 2;
            y[j] += ey * push / 2;
          }
          moved = true;
        }
      }
      for (int i = 0; i < n; i++) {
        if (fixed[i]) continue;
        x[i] = Math.max(-1, Math.min(1, x[i]));
        y[i] = Math.max(-aspect, Math.min(aspect, y[i]));
      }
      if (!moved) break;
    }
  }

  private static Comparator<Integer> byWeight (Graphs.Graph g) {
    return (a, b) -> {
      Graphs.Node p = g.nodes.get(a), q = g.nodes.get(b);
      int k = Double.compare(q.weight, p.weight);
      return k != 0 ? k : p.id.compareTo(q.id);
    };
  }
}
