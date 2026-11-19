package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

/**
 * Graph drawing (Graphs section): the layout is the same on every run, inside its box, dots apart, and readable per
 * view (the person in the middle, you left and them right, meetings newest on top, circles together); labels never
 * overlap each other or a dot and the subjects are always named; zoom keeps the point between the fingers in place and
 * never shows past the graph; a tap finds a dot within a finger's reach.
 */
public class GraphLayoutTest {
  /** A dot's spacing at 1080 px (graph about 1000 px wide, dots up to 26 px across with room): 0.08 of the width's half. */
  private static final double SEP = 0.08;

  private static Graphs.Graph demo (Graphs.View v, String subject, int days) throws Exception {
    return Graphs.parseGraph(DemoGraphs.answer("GET", Graphs.path(v, subject, null, days)));
  }

  private static void assertInBox (GraphLayout.Result r) {
    for (int i = 0; i < r.x.length; i++) {
      assertTrue("x " + r.x[i], r.x[i] >= -1 - 1e-9 && r.x[i] <= 1 + 1e-9);
      assertTrue("y " + r.y[i], r.y[i] >= -r.aspect - 1e-9 && r.y[i] <= r.aspect + 1e-9);
    }
  }

  private static double minDistance (GraphLayout.Result r) {
    double min = Double.MAX_VALUE;
    for (int i = 0; i < r.x.length; i++) for (int j = i + 1; j < r.x.length; j++) min = Math.min(min, Math.hypot(r.x[i] - r.x[j], r.y[i] - r.y[j]));
    return min;
  }

  /** The fitted circles show about this many people at 1080 px (GraphReveal.baseCount of a 360 × 390 dp drawing). */
  static final int BASE = GraphReveal.baseCount(360, 390);

  @Test
  public void circlesAreDeterministicInsideTheBoxAndApartAtTheZoomTheyShowAt () throws Exception {
    Graphs.Graph g = demo(Graphs.View.CIRCLES, null, 60);
    float[] at = GraphReveal.revealScales(g, BASE);
    for (double aspect : new double[] {0.8, 1.0, 1.3}) {
      GraphLayout.Result a = GraphLayout.layout(g, aspect, SEP, at), b = GraphLayout.layout(demo(Graphs.View.CIRCLES, null, 60), aspect, SEP, at);
      assertEquals(Arrays.toString(a.x), Arrays.toString(b.x));
      assertEquals(Arrays.toString(a.y), Arrays.toString(b.y));
      assertInBox(a);
      // Two people shown together are a dot's spacing apart on screen at the first zoom both show.
      for (int i = 0; i < a.x.length; i++) for (int j = i + 1; j < a.x.length; j++) {
        double need = SEP / Math.max(at[i], at[j]);
        assertTrue("dots " + i + " and " + j + " too close at zoom " + Math.max(at[i], at[j]),
          Math.hypot(a.x[i] - a.x[j], a.y[i] - a.y[j]) >= need * 0.98);
      }
    }
  }

  @Test
  public void aCircleStaysTogether () throws Exception {
    Graphs.Graph g = demo(Graphs.View.CIRCLES, null, 60);
    GraphLayout.Result r = GraphLayout.layout(g, 1.0, SEP);
    double in = 0, out = 0;
    int nin = 0, nout = 0;
    for (int i = 0; i < r.x.length; i++) for (int j = i + 1; j < r.x.length; j++) {
      int gi = g.nodes.get(i).group, gj = g.nodes.get(j).group;
      if (gi < 0 || gj < 0) continue;
      double d = Math.hypot(r.x[i] - r.x[j], r.y[i] - r.y[j]);
      if (gi == gj) { in += d; nin++; } else { out += d; nout++; }
    }
    assertTrue("within " + in / nin + " vs across " + out / nout, in / nin < 0.55 * (out / nout));
  }

  @Test
  public void thePersonIsInTheMiddleAndDirectTiesAreCloser () throws Exception {
    Graphs.Graph g = demo(Graphs.View.PERSON, "v_blake", 60);
    GraphLayout.Result r = GraphLayout.layout(g, 1.0, SEP);
    assertInBox(r);
    int c = g.indexOf("v_blake");
    assertEquals(0, r.x[c], 1e-9);
    assertEquals(0, r.y[c], 1e-9);
    double maxDirect = 0, minIndirect = Double.MAX_VALUE;
    for (int i = 0; i < r.x.length; i++) {
      if (i == c) continue;
      double d = Math.hypot(r.x[i], r.y[i]);
      if (g.nodes.get(i).has("indirect")) minIndirect = Math.min(minIndirect, d); else maxDirect = Math.max(maxDirect, d);
    }
    assertTrue(maxDirect + " < " + minIndirect, maxDirect < minIndirect);
    assertTrue(minDistance(r) >= SEP * 0.98);
  }

  @Test
  public void anIntroHasYouLeftAndThemRight () throws Exception {
    Graphs.Graph g = demo(Graphs.View.INTRO, "v_blake", 60);
    GraphLayout.Result r = GraphLayout.layout(g, 0.9, SEP);
    assertInBox(r);
    int you = g.indexOf("p_you"), them = g.indexOf("v_blake");
    assertEquals(-0.82, r.x[you], 1e-9);
    assertEquals(0.82, r.x[them], 1e-9);
    for (int i = 0; i < r.x.length; i++) if (i != you && i != them) assertTrue(r.x[i] > r.x[you] && r.x[i] < r.x[them]);
    assertTrue(minDistance(r) >= SEP * 0.98);
    // The real example (pins straight from the server) too.
    Graphs.Graph live = Graphs.parseGraph(GraphsTest.fixture("path"));
    GraphLayout.Result l = GraphLayout.layout(live, 0.9, SEP);
    assertEquals(-0.82, l.x[0], 1e-9);
    assertEquals(0.82, l.x[1], 1e-9);
  }

  @Test
  public void aChainRunsAlongTheLineInOrder () throws Exception {
    Graphs.Graph g = Graphs.parseGraph("{\"view\":\"path\",\"nodes\":[{\"id\":\"y\",\"kind\":\"you\",\"pin\":[-0.82,0]},{\"id\":\"t\",\"pin\":[0.82,0]},"
      + "{\"id\":\"b\",\"flags\":[\"chain\"]},{\"id\":\"a\",\"flags\":[\"chain\"]}],\"summary\":{\"chain\":[\"y\",\"a\",\"b\",\"t\"]}}");
    GraphLayout.Result r = GraphLayout.layout(g, 0.8, SEP);
    int a = g.indexOf("a"), b = g.indexOf("b");
    assertEquals(0, r.y[a], 1e-9);
    assertTrue(r.x[a] < r.x[b]);
  }

  @Test
  public void meetingsAreANewestFirstColumnWithTheirTopicsBeside () throws Exception {
    Graphs.Graph g = demo(Graphs.View.MEETINGS, null, 60);
    double aspect = GraphLayout.meetingsAspect(g, 0.16, 0.9, 4);
    GraphLayout.Result r = GraphLayout.layout(g, aspect, SEP);
    assertInBox(r);
    String lastDate = null;
    double lastY = -Double.MAX_VALUE;
    int meetings = 0;
    // Top to bottom in the left column: dates never go up.
    Integer[] order = new Integer[r.x.length];
    for (int i = 0; i < order.length; i++) order[i] = i;
    Arrays.sort(order, (p, q) -> Double.compare(r.y[p], r.y[q]));
    for (int i : order) {
      Graphs.Node n = g.nodes.get(i);
      if (!"meeting".equals(n.kind)) {
        assertEquals(GraphLayout.MEETINGS_RIGHT, r.x[i], 1e-9);
        assertEquals(1, r.side[i]);
        continue;
      }
      meetings++;
      assertEquals(GraphLayout.MEETINGS_LEFT, r.x[i], 1e-9);
      assertEquals(-1, r.side[i]);
      assertTrue(r.y[i] >= lastY);
      if (lastDate != null) assertTrue(n.date + " after " + lastDate, n.date.compareTo(lastDate) <= 0);
      lastDate = n.date;
      lastY = r.y[i];
    }
    assertTrue(meetings >= 10);
    // Rows far enough apart for a line of text each.
    assertTrue(minDistance(r) >= 0.16 * 0.9);
  }

  @Test
  public void aCrowdedRingIsSpreadUntilDotsAreApart () throws Exception {
    // 30 direct ties: the two alternating rings alone put neighbours closer than a dot's room; the spacing pass fixes it.
    StringBuilder nodes = new StringBuilder("{\"view\":\"person\",\"nodes\":[{\"id\":\"c\",\"focus\":true,\"pin\":[0,0]}");
    StringBuilder edges = new StringBuilder("],\"edges\":[");
    for (int i = 0; i < 30; i++) {
      nodes.append(",{\"id\":\"n").append(i).append("\",\"group\":").append(i % 3).append("}");
      edges.append(i > 0 ? "," : "").append("{\"source\":\"c\",\"target\":\"n").append(i).append("\"}");
    }
    Graphs.Graph g = Graphs.parseGraph(nodes.toString() + edges + "]}");
    GraphLayout.Result r = GraphLayout.layout(g, 1.0, 0.2);
    assertInBox(r);
    assertTrue("dots too close: " + minDistance(r), minDistance(r) >= 0.2 * 0.98);
  }

  @Test
  public void someoneInTwoCirclesSitsBetweenThem () throws Exception {
    // Contexts: no ties; Blake Ito (Circle 1) is also in Circle 5: nearer to it than his circle's others are.
    Graphs.Graph g = demo(Graphs.View.CIRCLES, null, 60);
    GraphLayout.Result r = GraphLayout.layout(g, 1.0, SEP);
    int b = g.indexOf("v_blake");
    assertTrue(g.nodes.get(b).circles.size() >= 2);
    int other = g.nodes.get(b).circles.get(1);
    double cx = 0, cy = 0;
    int n = 0;
    for (int i = 0; i < r.x.length; i++) if (g.nodes.get(i).group == other) { cx += r.x[i]; cy += r.y[i]; n++; }
    cx /= n; cy /= n;
    double mine = Math.hypot(r.x[b] - cx, r.y[b] - cy), others = 0;
    int m = 0;
    for (int i = 0; i < r.x.length; i++) if (i != b && g.nodes.get(i).group == g.nodes.get(b).group && g.nodes.get(i).circles.size() == 1) { others += Math.hypot(r.x[i] - cx, r.y[i] - cy); m++; }
    assertTrue(mine + " vs " + others / m, mine < others / m);
  }

  // ---------------------------------------------------------------- labels

  private static float[] fill (int n, float v) {
    float[] a = new float[n];
    Arrays.fill(a, v);
    return a;
  }

  @Test
  public void labelsNeverOverlapNorCoverADotAndStayInside () throws Exception {
    Graphs.Graph g = demo(Graphs.View.CIRCLES, null, 60);
    float[] at = GraphReveal.revealScales(g, BASE);
    GraphLayout.Result r = GraphLayout.layout(g, 1.0, SEP, at);
    boolean[] shown = GraphReveal.visible(at, 1f, null);
    int n = r.x.length;
    float w = 1000, pad = 40, k = (w - 2 * pad) / 2;
    float[] x = new float[n], y = new float[n], rad = new float[n], lw = new float[n];
    int[] order = g.revealOrder();
    boolean[] must = new boolean[n];
    for (int i = 0; i < n; i++) {
      x[i] = (float) (pad + (r.x[i] + 1) * k);
      y[i] = (float) (pad + (r.y[i] + 1) * k);
      // As the view draws them: hidden people have no dot and no name.
      rad[i] = shown[i] ? 12 : 0;
      lw[i] = shown[i] ? g.nodes.get(i).label.length() * 14f : 0;
    }
    n = r.x.length;
    must[order[3]] = true;
    GraphLabels.Placed p = GraphLabels.place(x, y, rad, lw, 30, 4, order, must, null, 0, 0, w, w);
    assertTrue(p.shown[order[3]]);
    assertTrue("too few labels: " + p.count(), p.count() >= GraphReveal.count(shown) / 3);
    for (int i = 0; i < n; i++) {
      if (!p.shown[i]) continue;
      assertTrue(p.left[i] >= 0 && p.top[i] >= 0 && p.right[i] <= w && p.bottom[i] <= w);
      for (int j = 0; j < n; j++) {
        if (j != i && p.shown[j]) assertFalse("labels " + i + " and " + j + " overlap",
          p.left[i] < p.right[j] && p.left[j] < p.right[i] && p.top[i] < p.bottom[j] && p.top[j] < p.bottom[i]);
        if (j != i) {
          float nx = Math.max(p.left[i], Math.min(x[j], p.right[i])), ny = Math.max(p.top[i], Math.min(y[j], p.bottom[i]));
          assertTrue("label " + i + " covers dot " + j, Math.hypot(x[j] - nx, y[j] - ny) >= rad[j] - 0.01);
        }
      }
    }
  }

  @Test
  public void subjectsAreLabelledEvenWhenCrowded () {
    // Four dots on one spot, room for two wide labels (below and above): the third subject still gets its name, the
    // one that is not a subject does not.
    float[] x = {100, 100, 100, 100}, y = {70, 70, 70, 70};
    boolean[] must = {false, true, true, true};
    GraphLabels.Placed p = GraphLabels.place(x, y, fill(4, 10), fill(4, 180), 20, 4, new int[] {0, 1, 2, 3}, must, null, 0, 0, 200, 140);
    assertTrue(p.shown[1]);
    assertTrue(p.shown[2]);
    assertTrue(p.shown[3]);
    assertFalse(p.shown[0]);
    assertTrue(p.left[3] >= 0 && p.right[3] <= 200);
  }

  @Test
  public void zoomingInShowsMoreNames () throws Exception {
    Graphs.Graph g = demo(Graphs.View.CIRCLES, null, 60);
    GraphLayout.Result r = GraphLayout.layout(g, 1.0, SEP);
    int n = r.x.length;
    int[] order = new int[n];
    for (int i = 0; i < n; i++) order[i] = i;
    double[] share = new double[2];
    float[] scales = {1, 2.5f};
    for (int s = 0; s < 2; s++) {
      float k = 330 * scales[s];
      float[] x = new float[n], y = new float[n], lw = new float[n];
      int visible = 0;
      for (int i = 0; i < n; i++) {
        x[i] = (float) (360 + r.x[i] * k);
        y[i] = (float) (360 + r.y[i] * k);
        lw[i] = g.nodes.get(i).label.length() * 14f;
        if (x[i] > 0 && x[i] < 720 && y[i] > 0 && y[i] < 720) visible++;
      }
      // Of the dots on screen (the zoomed view shows the middle), the share that gets a name.
      share[s] = GraphLabels.place(x, y, fill(n, 12), lw, 30, 4, order, null, null, 0, 0, 720, 720).count() / (double) visible;
    }
    assertTrue(Arrays.toString(share), share[1] > share[0] + 0.1);
  }

  @Test
  public void meetingsLabelsGoOutwards () {
    float[] x = {100, 300}, y = {100, 100};
    GraphLabels.Placed p = GraphLabels.place(x, y, fill(2, 8), fill(2, 60), 20, 4, new int[] {0, 1}, null, new int[] {-1, 1}, 0, 0, 500, 300);
    assertTrue(p.right[0] <= 100 - 8);
    assertTrue(p.left[1] >= 300 + 8);
  }

  @Test
  public void withoutLinesNamesGoBesideTheirDots () throws Exception {
    Graphs.Graph g = demo(Graphs.View.CIRCLES, null, 60);
    GraphLayout.Result r = GraphLayout.layout(g, 1.0, SEP);
    for (int s : r.side) assertEquals(2, s);
    GraphLabels.Placed p = GraphLabels.place(new float[] {100}, new float[] {100}, fill(1, 8), fill(1, 60), 20, 4, new int[] {0}, null, new int[] {2}, 0, 0, 400, 300);
    assertTrue(p.left[0] >= 108 && p.top[0] < 100 && p.bottom[0] > 100);
  }

  // ---------------------------------------------------------------- zoom and taps

  @Test
  public void pinchKeepsThePointUnderTheFingersAndNeverShowsPastTheGraph () {
    GraphViewport v = new GraphViewport();
    float w = 1000, h = 800;
    float cx = v.toContentX(300), cy = v.toContentY(200);
    v.zoomAt(2, 300, 200, w, h);
    assertEquals(2, v.scale, 1e-6);
    assertEquals(300, v.toScreenX(cx), 1e-3);
    assertEquals(200, v.toScreenY(cy), 1e-3);
    v.pan(5000, 5000, w, h);
    assertEquals(0, v.tx, 0);
    assertEquals(0, v.ty, 0);
    v.pan(-50000, -50000, w, h);
    assertEquals(w - w * v.scale, v.tx, 1e-3);
    assertEquals(h - h * v.scale, v.ty, 1e-3);
    v.zoomAt(100, 500, 400, w, h);
    assertEquals(GraphViewport.MAX_SCALE, v.scale, 1e-6);
    v.zoomAt(0.0001f, 500, 400, w, h);
    assertEquals(1, v.scale, 1e-6);
    assertEquals(0, v.tx, 1e-3);
    assertFalse(v.isZoomed());
    assertFalse(v.canPanX(10, w));
  }

  @Test
  public void aTapFindsTheDotWithinAFingersReach () {
    float[] x = {100, 400}, y = {100, 100}, r = {6, 6};
    // 20 px off a 6 px dot is still that dot with a 24 px reach; 40 px off is nothing.
    assertEquals(0, GraphViewport.hitNode(120, 100, x, y, r, 24));
    assertEquals(-1, GraphViewport.hitNode(140, 100, x, y, r, 24));
    assertEquals(1, GraphViewport.hitNode(390, 110, x, y, r, 24));
    // The nearest wins where reaches overlap.
    float[] cx = {100, 130}, cy = {100, 100};
    assertEquals(1, GraphViewport.hitNode(118, 100, cx, cy, r, 24));
    // A line between them, tapped in its middle.
    assertEquals(0, GraphViewport.hitEdge(250, 108, x, y, new int[] {0}, new int[] {1}, 12));
    assertEquals(-1, GraphViewport.hitEdge(250, 130, x, y, new int[] {0}, new int[] {1}, 12));
  }
}
