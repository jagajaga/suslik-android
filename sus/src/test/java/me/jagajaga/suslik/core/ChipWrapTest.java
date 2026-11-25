package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Inline chips at the end of a line (owner, 2026-11-25: a note chip that wrapped left an icon-wide gap before its
 * second line). Numbers at 420 dpi (2.625 px per dp): a code chip's padding 6 dp = 16 px, a source chip's disc room
 * 23 dp = 60 px, a bubble's text 300 dp = 788 px wide.
 */
public class ChipWrapTest {
  static final int CHIP = 16, SOURCE = 60, LINE = 788;

  @Test
  public void aChipThatFitsALineMovesWholeInsteadOfSplitting () {
    // "…the notes are in " then [Weekly planning notes] (60 + 330 + 24 px): 520 px used, 268 left.
    assertTrue(ChipWrap.breakBefore(520, SOURCE + 330 + 24, LINE));
    // a code chip too
    assertTrue(ChipWrap.breakBefore(700, CHIP + 80 + CHIP, LINE));
  }

  @Test
  public void aChipThatFitsTheRestOfTheLineStays () {
    assertFalse(ChipWrap.breakBefore(300, SOURCE + 330 + 24, LINE));
    assertFalse("exactly to the end", ChipWrap.breakBefore(LINE - 100, 100, LINE));
  }

  @Test
  public void aChipAtTheStartOfALineNeverMovesItWouldOnlyLeaveAnEmptyLine () {
    assertFalse(ChipWrap.breakBefore(0, LINE + 200, LINE));
    assertFalse(ChipWrap.breakBefore(0, 400, LINE));
  }

  @Test
  public void onlyAChipWiderThanALineIsSplit () {
    assertFalse(ChipWrap.breakBefore(300, LINE + 1, LINE));
    assertTrue(ChipWrap.breakBefore(300, LINE, LINE));
  }

  @Test
  public void aWrappedPartStartsAtTheLineEdgeWithAPillsPaddingNotADiscsRoom () {
    assertEquals("a source chip's first part holds its disc", SOURCE, ChipWrap.leftRoom(true, true, CHIP, SOURCE));
    assertEquals("the part it wrapped onto: no disc, no disc-wide gap", CHIP, ChipWrap.leftRoom(true, false, CHIP, SOURCE));
    assertEquals(CHIP, ChipWrap.leftRoom(false, true, CHIP, SOURCE));
    assertEquals(CHIP, ChipWrap.leftRoom(false, false, CHIP, SOURCE));
  }

  @Test
  public void punctuationAfterAChipGoesWithIt () {
    String s = "see [Note]. Then";
    int end = s.indexOf(']') + 1;
    assertEquals(end + 1, ChipWrap.gluedEnd(s, end));
    assertEquals("nothing glued before a space", 3, ChipWrap.gluedEnd(s, 3));
    assertEquals("a suffix to the next space", "Note's".length(), ChipWrap.gluedEnd("Note's x", 4));
    assertEquals("to the end of the text", 6, ChipWrap.gluedEnd("chip),", 4));
    assertEquals("a new line ends it", 5, ChipWrap.gluedEnd("chip:\nnext", 4));
    assertEquals(3, ChipWrap.gluedEnd("abc", 3));
  }

  /**
   * Telegram X's {@code Text} lays the chips out with these (read from the sources, run from sus/ as CI does): the
   * check before a chip's text, its rooms by part, and its pill and moved parts by the same rooms.
   */
  @Test
  public void theTextEngineLaysChipsOutWithThese () {
    String text = ImageBudgetGuardTest.code(ImageBudgetGuardTest.APP.resolve("util/text/Text.java"));
    String before = ImageBudgetGuardTest.method(text, "processTextOrEmoji");
    assertTrue("a chip's text is preceded by the keep-whole check", before.contains("suslikKeepChipWhole("));
    assertTrue(before.indexOf("suslikKeepChipWhole(") < before.indexOf("processPartSplitty("));
    String whole = ImageBudgetGuardTest.method(text, "suslikKeepChipWhole");
    assertTrue(whole.contains("ChipWrap.breakBefore(") && whole.contains("ChipWrap.gluedEnd(") && whole.contains("newLineOrEllipsis("));
    String room = ImageBudgetGuardTest.method(text, "suslikChipLeftRoom");
    assertTrue("rooms by part come from ChipWrap.leftRoom", room.contains("ChipWrap.leftRoom(") && room.contains("partStart <= entity.getStart()"));
    String part = ImageBudgetGuardTest.method(text, "processPart");
    assertTrue("a part's left side is its own room", part.contains("currentX += suslikChipLeftRoom(entity, start)"));
    assertFalse("no disc's room on every part", part.contains("SUSLIK_SOURCE_ROOM_DP"));
    String pill = ImageBudgetGuardTest.method(text, "addHighlightPath");
    assertTrue("the pill holds a disc only where the text left it room", pill.contains("suslikChipLeftRoom(part)"));
    String move = ImageBudgetGuardTest.method(text, "moveToNextLine");
    assertTrue("a chip moved to the next line keeps its room", move.contains("suslikChipLeftRoom(part)") && move.contains("setXY(lead"));
  }
}
