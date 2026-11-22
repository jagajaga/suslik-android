package me.jagajaga.suslik.core;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** In-bubble selection geometry: offsets ↔ positions on a laid-out text (10 px per character). */
public class SelectionLayoutTest {
  //                         0123456789012345678901
  private static final String TEXT = "Hello world foo bar😀";

  /** line 0: "Hello" "world"; line 1: "foo" "bar" and an emoji (2 chars, 20 px). */
  private static SelectionLayout layout () {
    SelectionLayout l = new SelectionLayout(TEXT.length(), (run, count) -> count * 10f);
    l.addRun(0, 5, 0, 0, 0, 20, 50, false, false);
    l.addRun(6, 11, 0, 60, 0, 20, 50, false, false);
    l.addRun(12, 15, 1, 0, 24, 44, 30, false, false);
    l.addRun(16, 19, 1, 40, 24, 44, 30, false, false);
    l.addRun(19, 21, 1, 70, 24, 44, 20, true, false);
    return l;
  }

  @Test
  public void touchMapsToTheNearestCharacterBoundaryOnTheNearestLine () {
    SelectionLayout l = layout();
    assertEquals(2, l.offsetAt(23, 5));     // "He|llo"
    assertEquals(8, l.offsetAt(81, 10));    // "wo|rld"
    assertEquals(13, l.offsetAt(9, 30));    // "f|oo", line 1
    assertEquals(13, l.offsetAt(9, 200));   // far below: still the last line
    assertEquals(1, l.offsetAt(9, -50));    // far above: the first line
    assertEquals(21, l.offsetAt(1000, 30)); // past the end of line 1: after the emoji
    assertEquals(0, l.offsetAt(-100, 10));
  }

  @Test
  public void atomicRunsTakeACaretOnlyAroundThem () {
    SelectionLayout l = layout();
    assertEquals(19, l.offsetAt(75, 30));
    assertEquals(21, l.offsetAt(86, 30));
    assertEquals(70f, l.caret(19, false).x, 0f);
    assertEquals(90f, l.caret(21, true).x, 0f);
    assertEquals(90f, l.caret(20, true).x, 0f); // inside the emoji: after it
  }

  @Test
  public void caretsPreferTheEndOfALineForEndHandlesAndTheStartOfTheNextForStartHandles () {
    SelectionLayout l = layout();
    SelectionLayout.Caret end = l.caret(11, true);
    assertEquals(110f, end.x, 0f);
    assertEquals(0f, end.top, 0f);
    SelectionLayout.Caret start = l.caret(12, false);
    assertEquals(0f, start.x, 0f);
    assertEquals(24f, start.top, 0f);
    assertEquals(44f, start.bottom, 0f);
    assertEquals(50f, l.caret(5, true).x, 0f);
    assertEquals(60f, l.caret(6, false).x, 0f);
    assertEquals(30f, l.caret(3, false).x, 0f);
  }

  @Test
  public void selectionRectanglesCoverEveryTouchedRunAndTheGapsBetweenThemOnALine () {
    List<float[]> r = layout().rects(3, 14);
    assertEquals(3, r.size());
    assertArrayEquals(new float[] {30, 0, 60, 20}, r.get(0), 0f); // "lo" + the space up to "world"
    assertArrayEquals(new float[] {60, 0, 110, 20}, r.get(1), 0f);
    assertArrayEquals(new float[] {0, 24, 20, 44}, r.get(2), 0f);
    assertEquals(layout().rects(14, 3).size(), 3); // either direction
    assertTrue(layout().rects(7, 7).isEmpty());
  }

  @Test
  public void selectAllCoversTheLaidOutText () {
    SelectionLayout l = layout();
    assertEquals(0, l.firstOffset());
    assertEquals(21, l.lastOffset());
    assertEquals(5, l.rects(l.firstOffset(), l.lastOffset()).size());
  }

  @Test
  public void rightToLeftRunsMeasureFromTheirRightEdge () {
    SelectionLayout l = new SelectionLayout(5, (run, count) -> count * 10f);
    l.addRun(0, 5, 0, 100, 0, 20, 50, false, true);
    assertEquals(150f, l.caret(0, false).x, 0f);
    assertEquals(130f, l.caret(2, false).x, 0f);
    assertEquals(2, l.offsetAt(131, 5));
  }

  @Test
  public void wordsSnapForTheFirstDragAndDoubleTap () {
    assertArrayEquals(new int[] {6, 11}, SelectionLayout.wordAt(TEXT, 7));
    assertArrayEquals(new int[] {0, 5}, SelectionLayout.wordAt(TEXT, 5)); // just after a word
    assertArrayEquals(new int[] {0, 6}, SelectionLayout.wordAt("Привет, мир", 3));
    assertEquals(11, SelectionLayout.snapToWord(TEXT, 8, true));
    assertEquals(6, SelectionLayout.snapToWord(TEXT, 8, false));
    assertEquals(6, SelectionLayout.snapToWord(TEXT, 6, true)); // already at a boundary
    assertEquals(0, SelectionLayout.snapToWord(TEXT, 0, true));
    assertEquals(TEXT.length(), SelectionLayout.snapToWord(TEXT, TEXT.length(), false));
  }

  // The message slides right in selection mode (room for its check circle) and when swiped; the text records where it
  // was laid out. Owner, 2026-11-22: "живой" selected, the highlight and handles two letters to its left.

  @Test
  public void theSelectionModeRoomAndTheSwipeBothMoveTheContentRight () {
    assertEquals(0f, SelectionLayout.contentShift(0f, 0, false), 0f);
    assertEquals(37f, SelectionLayout.contentShift(0f, 37, false), 0f);   // selection mode: check circle on the left
    assertEquals(-25f, SelectionLayout.contentShift(-25f, 0, false), 0f); // swiped left to reply
    assertEquals(12f, SelectionLayout.contentShift(-25f, 37, false), 0f); // both
    assertEquals(-37f, SelectionLayout.contentShift(0f, 37, true), 0f);   // RTL: the circle is on the right
    assertEquals(-62f, SelectionLayout.contentShift(-25f, 37, true), 0f);
  }

  /** "• Она живой канал.": laid out from x 0 at 10 px per character, drawn [shift] px further right. */
  private static SelectionLayout drawnAt (float shift) {
    String line = "• Она живой канал.";
    SelectionLayout l = new SelectionLayout(line.length(), (run, count) -> count * 10f);
    l.addRun(0, line.length(), 0, 0 + shift, 100, 136, line.length() * 10f, false, false);
    return l;
  }

  @Test
  public void aWordIsHighlightedWhereItIsDrawnInSelectionMode () {
    float shift = SelectionLayout.contentShift(0f, 37, false);
    SelectionLayout l = drawnAt(shift);
    // "живой" = [6, 11): drawn at 60..110 px from the text's start, 37 px right of that on screen
    List<float[]> r = l.rects(6, 11);
    assertEquals(1, r.size());
    assertArrayEquals(new float[] {97f, 100f, 147f, 136f}, r.get(0), 0f);
    assertEquals(97f, l.caret(6, false).x, 0f);
    assertEquals(147f, l.caret(11, true).x, 0f);
    assertEquals(136f, l.caret(11, true).bottom, 0f); // the handles hang from the line's bottom
    // a long-press on the drawn letters selects that word, not the one 37 px to the left
    int at = l.offsetAt(120f, 118f);
    assertArrayEquals(new int[] {6, 11}, SelectionLayout.wordAt("• Она живой канал.", at));
    assertEquals(2, drawnAt(0f).offsetAt(23f, 118f)); // unshifted: the same arithmetic
  }
}
