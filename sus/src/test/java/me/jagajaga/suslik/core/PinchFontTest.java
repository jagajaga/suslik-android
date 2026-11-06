package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PinchFontTest {
  private static final float[] SIZES = {12f, 13f, 14f, 15f, 16f, 18f, 20f, 22f, 24f, 26f};
  private static final float SLOP = 16f;

  private static PinchFont at (int index) {
    PinchFont p = new PinchFont(SIZES.length);
    p.begin(400f, index);
    return p;
  }

  @Test
  public void restingFingersChangeNothing () {
    PinchFont p = at(3);
    assertEquals(3, p.move(410f, SLOP));   // 2.5%: jitter
    assertEquals(3, p.move(428f, SLOP));   // 7%: still under the threshold
    assertFalse(p.isEngaged());
  }

  @Test
  public void smallSpanNeedsMoreThanTheSlop () {
    PinchFont p = new PinchFont(SIZES.length);
    p.begin(100f, 3);
    assertEquals(3, p.move(115f, SLOP));   // 15% but only 15 px
    assertFalse(p.isEngaged());
  }

  @Test
  public void engagingAloneDoesNotStep () {
    PinchFont p = at(3);
    assertEquals(3, p.move(440f, SLOP));   // 10%: takes the touch, under one step
    assertTrue(p.isEngaged());
  }

  @Test
  public void spreadingStepsUpOncePerStep () {
    PinchFont p = at(3);
    assertEquals(4, p.move(400f * 1.19f, SLOP));
    assertEquals(4, p.move(400f * 1.19f, SLOP));               // holding still repeats nothing
    assertEquals(5, p.move(400f * 1.18f * 1.18f + 1f, SLOP));
  }

  @Test
  public void pinchingStepsDownAndBack () {
    PinchFont p = at(3);
    assertEquals(2, p.move(400f / 1.19f, SLOP));
    assertEquals(3, p.move(400f + 1f, SLOP));                  // back to where it started: back to the size
  }

  @Test
  public void aFastSpreadJumpsSeveralSteps () {
    PinchFont p = at(0);
    assertEquals(3, p.move(400f * 1.18f * 1.18f * 1.18f + 1f, SLOP));
  }

  @Test
  public void stopsAtTheEndsAndComesBackAtOnce () {
    PinchFont p = at(SIZES.length - 1);
    assertEquals(SIZES.length - 1, p.move(1200f, SLOP));
    assertEquals(SIZES.length - 2, p.move(1200f / 1.19f, SLOP)); // no need to undo the overshoot first
    PinchFont q = at(0);
    assertEquals(0, q.move(100f, SLOP));
    assertEquals(1, q.move(100f * 1.19f, SLOP));
  }

  @Test
  public void endedGestureIgnoresMoves () {
    PinchFont p = at(3);
    p.end();
    assertEquals(3, p.move(900f, SLOP));
    assertFalse(p.isTracking());
  }

  @Test
  public void nearestSize () {
    assertEquals(3, PinchFont.nearest(SIZES, 15f));
    assertEquals(5, PinchFont.nearest(SIZES, 17.6f));
    assertEquals(0, PinchFont.nearest(SIZES, 3f));
  }
}
