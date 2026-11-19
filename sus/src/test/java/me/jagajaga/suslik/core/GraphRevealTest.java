package me.jagajaga.suslik.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

/**
 * Semantic zoom of the circles (owner, 2026-11-19: "show lines, make it more interactive and if I zoom in show more
 * people"). Pinned: the fitted picture shows the most important people and every circle's leads; zooming in reveals more
 * in rank order and zooming out hides them again; revealing never moves a dot; lines only between people on screen, a few
 * per person at first, bridges and the tapped person's always; the server's new fields are read.
 */
public class GraphRevealTest {
  /** Nodes a..f ranked 1 → 0; c is a lead (always shown); edges as listed. */
  private static Graphs.Graph six (String edges) throws Exception {
    return Graphs.parseGraph("{\"view\":\"network\",\"nodes\":["
      + "{\"id\":\"f\",\"rank\":0.0},{\"id\":\"e\",\"rank\":0.2},{\"id\":\"d\",\"rank\":0.4},"
      + "{\"id\":\"c\",\"rank\":0.6,\"meta\":{\"lead\":true}},{\"id\":\"b\",\"rank\":0.8},{\"id\":\"a\",\"rank\":1.0}],"
      + "\"edges\":[" + edges + "]}");
  }

  private static String edge (String a, String b, double w, boolean bridge) {
    return "{\"source\":\"" + a + "\",\"target\":\"" + b + "\",\"weight\":" + w + ",\"strength\":\"strong\"" + (bridge ? ",\"bridge\":true" : "") + "}";
  }

  private static boolean[] shown (Graphs.Graph g, float[] at, float scale) {
    return GraphReveal.visible(at, scale, null);
  }

  private static String ids (Graphs.Graph g, boolean[] v) {
    StringBuilder b = new StringBuilder();
    for (int i : g.revealOrder()) if (v[i]) b.append(g.nodes.get(i).id);
    return b.toString();
  }

  @Test
  public void theFittedPictureShowsTheFirstByRankAndZoomRevealsTheRestInOrder () throws Exception {
    Graphs.Graph g = six("");
    assertEquals("abcdef", ids(g, new boolean[] {true, true, true, true, true, true}));
    float[] at = GraphReveal.revealScales(g, 2);
    assertEquals("ab", ids(g, shown(g, at, 1f)).replace("c", ""));
    assertTrue("a lead shows at once", shown(g, at, 1f)[g.indexOf("c")]);
    // person k (0-based) shows at √((k + 1) / base): d at √2, e at √2.5, f at √3
    assertEquals("abc", ids(g, shown(g, at, 1.4f)));
    assertEquals("abcd", ids(g, shown(g, at, 1.42f)));
    assertEquals("abcde", ids(g, shown(g, at, 1.6f)));
    assertEquals("abcdef", ids(g, shown(g, at, 1.74f)));
    // zooming out hides them again
    assertEquals("abc", ids(g, shown(g, at, 1f)));
    // more room (a bigger screen) shows more at once
    assertEquals("abcdef", ids(g, shown(g, GraphReveal.revealScales(g, 6), 1f)));
  }

  @Test
  public void whatIsForcedShowsWhateverTheZoom () throws Exception {
    Graphs.Graph g = six("");
    float[] at = GraphReveal.revealScales(g, 2);
    boolean[] forced = new boolean[6];
    forced[g.indexOf("f")] = true;                   // the tapped person's neighbour, a focused circle's member
    assertEquals("abcf", ids(g, GraphReveal.visible(at, 1f, forced)));
  }

  @Test
  public void anAnswerWithoutRanksShowsEveryone () throws Exception {
    Graphs.Graph g = Graphs.parseGraph("{\"view\":\"person\",\"nodes\":[{\"id\":\"a\"},{\"id\":\"b\"},{\"id\":\"c\"}]}");
    assertFalse(g.ranked());
    float[] at = GraphReveal.revealScales(g, 1);
    assertArrayEquals(new float[] {1f, 1f, 1f}, at, 0f);
  }

  @Test
  public void baseCountGrowsWithTheDrawing () {
    assertEquals(GraphReveal.MIN_BASE, GraphReveal.baseCount(100, 100));
    assertEquals(30, GraphReveal.baseCount(360, 390));
    assertTrue(GraphReveal.baseCount(600, 600) > GraphReveal.baseCount(360, 390));
  }

  @Test
  public void linesOnlyBetweenPeopleOnScreenAFewEachAtFirstAllWhenZoomedIn () throws Exception {
    // a, b and c are on screen at 1×; a has four ties to people on screen or not
    Graphs.Graph g = six(String.join(",", edge("a", "b", 0.9, false), edge("a", "c", 0.5, false), edge("b", "c", 0.2, false),
      edge("a", "d", 0.8, false), edge("c", "f", 0.7, false), edge("b", "e", 0.1, true)));
    float[] at = GraphReveal.revealScales(g, 2);
    boolean[] v1 = shown(g, at, 1f);
    boolean[] l1 = GraphReveal.lines(g, v1, 1f, -1);
    // only a–b, a–c, b–c have both ends on screen; a's two strongest are a–b and a–c; b–c is c's and b's second
    assertArrayEquals(new boolean[] {true, true, true, false, false, false}, l1);
    // a–d once d shows (a's second strongest then); c–f waits for f
    boolean[] v2 = shown(g, at, 1.42f);
    boolean[] l2 = GraphReveal.lines(g, v2, 1.42f, -1);
    assertTrue(l2[3]);
    assertFalse(l2[4]);
    // at 3× every line between people on screen
    boolean[] l3 = GraphReveal.lines(g, shown(g, at, 3f), 3f, -1);
    assertArrayEquals(new boolean[] {true, true, true, true, true, true}, l3);
  }

  @Test
  public void aPersonsWeakestLinesWaitButBridgesAndTheTappedPersonsLinesDoNot () throws Exception {
    // a is tied to b, c, d, e (all on screen when base is 6); at 1× a keeps 2 of its own, but b–e is a bridge
    Graphs.Graph g = six(String.join(",", edge("a", "b", 0.9, false), edge("a", "c", 0.8, false), edge("a", "d", 0.3, false),
      edge("a", "e", 0.2, false), edge("b", "e", 0.05, true), edge("e", "f", 0.04, false)));
    float[] at = GraphReveal.revealScales(g, 6);
    boolean[] v = shown(g, at, 1f);
    boolean[] l = GraphReveal.lines(g, v, 1f, -1);
    assertTrue(l[0] && l[1]);
    // a–d and a–e are kept by d and e themselves (their strongest); e's are a–e and the bridge
    assertTrue(l[2]);
    assertTrue("a bridge is always drawn", l[4]);
    boolean[] tapped = GraphReveal.lines(g, v, 1f, g.indexOf("a"));
    for (int k = 0; k < 4; k++) assertTrue("the tapped person's line " + k, tapped[k]);
    // 3 per person once zoomed a little
    assertEquals(3, GraphReveal.linesPerPerson(2f));
    assertEquals(4, GraphReveal.linesPerPerson(5f));
    assertEquals(2, GraphReveal.linesPerPerson(1f));
  }

  @Test
  public void aBridgeAndTheTappedPersonsWeakestLineShowEvenWhenNobodyKeepsThem () throws Exception {
    // a, b, c one tight circle; d, e, f another; b–e is a weak bridge, c–d a weak plain tie: neither is anyone's top two
    Graphs.Graph g = six(String.join(",", edge("a", "b", 0.9, false), edge("a", "c", 0.9, false), edge("b", "c", 0.9, false),
      edge("d", "e", 0.9, false), edge("e", "f", 0.9, false), edge("d", "f", 0.9, false), edge("b", "e", 0.01, true), edge("c", "d", 0.01, false)));
    float[] at = GraphReveal.revealScales(g, 6);
    boolean[] v = shown(g, at, 1f);
    boolean[] l = GraphReveal.lines(g, v, 1f, -1);
    assertTrue("the bridge", l[6]);
    assertFalse("c–d waits", l[7]);
    assertTrue("c tapped: all its lines", GraphReveal.lines(g, v, 1f, g.indexOf("c"))[7]);
    assertTrue("d tapped: all its lines", GraphReveal.lines(g, v, 1f, g.indexOf("d"))[7]);
  }

  @Test
  public void equalTiesGoToWhoeverShowsFirst () throws Exception {
    // f is tied equally to a, b and c: at 1× (base 6) f keeps the two shown first, a and b
    Graphs.Graph g = six(String.join(",", edge("f", "c", 0.5, false), edge("f", "b", 0.5, false), edge("f", "a", 0.5, false),
      edge("a", "b", 0.9, false), edge("a", "c", 0.9, false), edge("b", "c", 0.9, false), edge("a", "d", 0.95, false), edge("b", "d", 0.95, false), edge("c", "d", 0.95, false)));
    float[] at = GraphReveal.revealScales(g, 6);
    boolean[] l = GraphReveal.lines(g, shown(g, at, 1f), 1f, -1);
    assertFalse("f–c", l[0]);
    assertTrue("f–b", l[1]);
    assertTrue("f–a", l[2]);
  }

  @Test
  public void revealingNeverMovesADot () throws Exception {
    // The view lays out once for every person (the layout has no zoom parameter); the same answer gives the same places.
    Graphs.Graph g = Graphs.parseGraph(DemoGraphs.answer("GET", Graphs.path(Graphs.View.CIRCLES, null, null, 60)));
    float[] at = GraphReveal.revealScales(g, GraphLayoutTest.BASE);
    GraphLayout.Result a = GraphLayout.layout(g, 1.0, 0.08, at), b = GraphLayout.layout(g, 1.0, 0.08, at);
    assertEquals(Arrays.toString(a.x), Arrays.toString(b.x));
    // every circle has someone at the first level (its leads)
    boolean[] first = GraphReveal.visible(at, 1f, null);
    for (Graphs.Group gr : g.groups) {
      boolean any = false;
      for (int i : g.membersOf(gr.id)) any |= first[i];
      assertTrue("circle " + gr.label + " is empty at the fitted size", any);
    }
    assertTrue(GraphReveal.count(first) < g.nodes.size() / 2);
    assertEquals(g.nodes.size(), GraphReveal.count(GraphReveal.visible(at, GraphViewport.MAX_SCALE, null)));
  }

  @Test
  public void theCirclesNewFieldsAreRead () throws Exception {
    Graphs.Graph g = Graphs.parseGraph("{\"view\":\"network\",\"nodes\":[{\"id\":\"p_a\",\"rank\":1,\"meta\":{\"importance\":0.8,\"last\":\"2026-11-18\",\"lead\":true}},"
      + "{\"id\":\"p_b\",\"rank\":0.5}],\"edges\":[{\"source\":\"p_a\",\"target\":\"p_b\",\"weight\":0.4,\"bridge\":true,\"strength\":\"strong\"}],"
      + "\"groups\":[{\"id\":0,\"key\":\"tgchat_1\",\"label\":\"Riverside School, class of 2011\",\"placeLabel\":\"Riverside School · class of 2011\","
      + "\"title\":\"year2011@riverside.example\",\"nameSource\":\"generated\",\"generatedName\":\"Riverside School, class of 2011\",\"members\":[\"p_a\",\"p_b\",\"p_c\"],"
      + "\"leads\":[\"p_a\"],\"merged\":[{\"title\":\"ДР Ники 02.02\",\"kind\":\"group\",\"reason\":\"event\",\"members\":9}],"
      + "\"meetings\":[{\"id\":\"r1\",\"title\":\"Reunion\",\"date\":\"2026-10-01\",\"link\":\"suslik://meeting/r1\"}]}],"
      + "\"dropped\":[{\"title\":\"33\",\"reason\":\"unnamed\",\"members\":7}]}");
    Graphs.Node a = g.nodes.get(0);
    assertEquals(1.0, a.rank, 0);
    assertEquals(0.8, a.importance, 1e-9);
    assertEquals("2026-11-18", a.last);
    assertTrue(a.lead);
    assertTrue(g.edges.get(0).bridge);
    Graphs.Group gr = g.groups.get(0);
    assertEquals("tgchat_1", gr.key);
    assertTrue(gr.renamable());
    assertEquals("year2011@riverside.example", gr.title);
    assertEquals("generated", gr.nameSource);
    assertEquals(Arrays.asList("p_a", "p_b", "p_c"), gr.members);
    assertEquals("event", gr.merged.get(0).reason);
    assertEquals("suslik://meeting/r1", gr.meetings.get(0).link);
    assertEquals(Arrays.asList(0, 1), g.membersOf(0));            // p_c is not on the graph
    assertEquals("33", g.dropped.get(0)[0]);
    assertEquals("/api/v1/graphs/circles/tgchat_1/name", Graphs.renameCirclePath("tgchat_1"));
    assertEquals("/api/v1/graphs/circles/org%3Alakeside.example/name", Graphs.renameCirclePath("org:lakeside.example"));
    assertEquals("{\"name\":\"Group 1\"}", Graphs.renameCircleBody("  Group   1 "));
    assertEquals("{\"name\":null}", Graphs.renameCircleBody(" "));
  }

  @Test
  public void theCirclesViewTakesUpTo250PeopleOtherViews80 () throws Exception {
    StringBuilder b = new StringBuilder();
    for (int i = 0; i < 300; i++) b.append(i > 0 ? "," : "").append("{\"id\":\"p").append(i).append("\"}");
    assertEquals(250, Graphs.parseGraph("{\"view\":\"network\",\"nodes\":[" + b + "]}").nodes.size());
    assertEquals(80, Graphs.parseGraph("{\"view\":\"person\",\"nodes\":[" + b + "]}").nodes.size());
  }

  @Test
  public void theDemoRenamesACircleAndGivesItBack () throws Exception {
    String path = Graphs.renameCirclePath("tgchat_1007");
    String r = DemoGraphs.answer("PUT", path, Graphs.renameCircleBody("Одноклассники"));
    assertTrue(r, r.contains("\"nameSource\":\"owner\""));
    Graphs.Graph g = Graphs.parseGraph(DemoGraphs.answer("GET", Graphs.path(Graphs.View.CIRCLES, null, null, 60)));
    Graphs.Group school = null;
    for (Graphs.Group gr : g.groups) if ("tgchat_1007".equals(gr.key)) school = gr;
    assertEquals("Одноклассники", school.label);
    assertEquals("owner", school.nameSource);
    DemoGraphs.answer("PUT", path, Graphs.renameCircleBody(null));
    g = Graphs.parseGraph(DemoGraphs.answer("GET", Graphs.path(Graphs.View.CIRCLES, null, null, 60)));
    for (Graphs.Group gr : g.groups) if ("tgchat_1007".equals(gr.key)) assertEquals("Riverside School, class of 2011", gr.label);
    assertNull(DemoGraphs.answer("PUT", Graphs.renameCirclePath("nope"), "{}"));
  }
}
