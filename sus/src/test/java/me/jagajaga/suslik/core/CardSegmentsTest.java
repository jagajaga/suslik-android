package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.file.Paths;

public class CardSegmentsTest {
  private static float width (float[] e, int i) { return e[i * 2 + 1] - e[i * 2]; }

  @Test
  public void thePickedButtonIsWiderAndTheRowStaysFull () {
    for (int n = 2; n <= 3; n++) for (int picked = -1; picked < n; picked++) {
      float[] e = CardSegments.edges(n, picked, 12f, 312f, 2f);
      assertEquals(12f, e[0], .01f);
      assertEquals(312f, e[n * 2 - 1], .01f);
      for (int i = 0; i < n; i++) {
        if (i > 0) assertEquals("the gap before " + i, 2f, e[i * 2] - e[i * 2 - 1], .01f);
        int other = picked == 0 ? 1 : 0;
        assertEquals(n + " buttons, " + picked + " picked, width of " + i, width(e, other) * (i == picked ? 1.2f : 1f), width(e, i), .01f);
      }
    }
  }

  /** The card's touch areas are the drawn buttons, moved when the choice moves (they were equal thirds). */
  @Test
  public void touchAndDrawingUseTheSameEdges () {
    String card = UpstreamPromosGuardTest.code(Paths.get("../app/src/main/java/me/jagajaga/suslik/ui/cards/SusCardBlock.kt"));
    String row = UpstreamPromosGuardTest.body(card, "inner class SegmentRow(");
    String place = UpstreamPromosGuardTest.body(row, "fun place(");
    assertTrue(place.contains("CardSegments.edges(") && place.contains("targets.forEachIndexed") && place.contains("cells["));
    assertTrue("drawn from the same edges", UpstreamPromosGuardTest.body(row, "override fun draw(").matches("(?s)\\s*place\\(.*cells\\[i \\* 2\\].*"));
    assertTrue("a new choice moves them", UpstreamPromosGuardTest.body(row, "override fun tap(").contains("place("));
  }
}
