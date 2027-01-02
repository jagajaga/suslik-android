package me.jagajaga.suslik.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

public class TableWidthsTest {
  private static int[] of (int room, int[] natural, int... word) {
    int[] w = TableWidths.of(natural, word, room, 64, 96);
    if (w != null) assertTrue(Arrays.toString(w), Arrays.stream(w).sum() == room);
    return w;
  }

  @Test
  public void whatFitsFillsTheRoom () {
    assertArrayEquals(new int[] {100, 200}, of(300, new int[] {50, 100}, 50, 100));
    assertArrayEquals(new int[] {150, 150}, of(300, new int[] {0, 0}, 0, 0));
  }

  @Test
  public void theLongColumnsGiveWay () {
    assertArrayEquals("the short one keeps its line", new int[] {40, 260}, of(300, new int[] {40, 900}, 40, 80));
    assertArrayEquals(new int[] {20, 140, 140}, of(300, new int[] {20, 400, 600}, 20, 80, 80));
    assertArrayEquals("a long word is not broken", new int[] {190, 110}, of(300, new int[] {400, 400}, 190, 30));
  }

  @Test
  public void noColumnIsTooNarrowToRead () {
    assertNull(of(300, new int[] {300, 300, 300, 300}, 40, 40, 40, 40));
    assertNull(of(200, new int[] {300, 300}, 150, 80));
    assertArrayEquals(new int[] {75, 75, 75, 75}, of(300, new int[] {200, 200, 200, 200}, 40, 40, 40, 40));
  }
}
