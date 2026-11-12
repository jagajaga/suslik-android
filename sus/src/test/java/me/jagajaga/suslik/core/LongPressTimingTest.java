/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LongPressTimingTest {
  @Test
  public void anOnTimeLongPressFires () {
    assertFalse(LongPressTiming.waitForInput(1000, 1000, false));
    assertFalse(LongPressTiming.waitForInput(1000, 1000 + LongPressTiming.LATE_MS, false));
  }

  @Test
  public void aLongPressAfterAStallLetsTheQueuedDragThroughFirst () {
    // Down at 0, due at 400, the main thread stalled until 670: the drag's moves are still queued.
    assertTrue(LongPressTiming.waitForInput(400, 670, false));
  }

  @Test
  public void itWaitsOnlyOnce () {
    assertFalse(LongPressTiming.waitForInput(400, 2000, true));
  }

  @Test
  public void aStillPressLiftedWhileTheLongPressWaitedIsStillALongPress () {
    // Held 900 ms with a 400 ms timeout; the stalled app saw the long press due at 873 and the lift at 900.
    assertTrue(LongPressTiming.heldLongEnough(0, 900, 400));
    assertFalse(LongPressTiming.heldLongEnough(0, 250, 400));
  }
}
