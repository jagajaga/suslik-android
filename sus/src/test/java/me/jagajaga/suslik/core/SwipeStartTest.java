package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SwipeStartTest {
  @Test
  public void replyStartsAtOnceRightToLeft () {
    // A bot bubble: Reply on the right side, nothing else (no reactions, no translation here).
    assertTrue(SwipeStart.readyNow(1, 0, -24f));
  }

  @Test
  public void noActionOnThatSideWaits () {
    assertFalse(SwipeStart.readyNow(1, 0, 24f));
    assertFalse(SwipeStart.readyNow(0, 0, -24f));
    assertFalse(SwipeStart.readyNow(0, 1, -24f));
    assertTrue(SwipeStart.readyNow(0, 1, 24f));
  }

  @Test
  public void noMovementIsNoDirection () {
    assertFalse(SwipeStart.readyNow(1, 1, 0f));
  }

  @Test
  public void offsetIsTheDragSoFar () {
    // The emulator's late single move: the whole drag at once, and the lift right after it must still complete.
    assertEquals(-540f, SwipeStart.startOffset(-540f, true, false), 0f);
    assertEquals(-540f, SwipeStart.startOffset(-540f, true, true), 0f);
  }

  @Test
  public void offsetKeepsToAllowedDirections () {
    assertEquals(0f, SwipeStart.startOffset(-540f, false, true), 0f);
    assertEquals(0f, SwipeStart.startOffset(300f, true, false), 0f);
    assertEquals(300f, SwipeStart.startOffset(300f, false, true), 0f);
  }
}
