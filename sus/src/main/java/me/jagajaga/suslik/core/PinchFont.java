/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * Two-finger pinch in a chat changes the text size one step at a time (pure, JVM-tested; used by MessagesRecyclerView).
 *
 * <p>Two thresholds keep it from firing by accident. A pinch takes the touch only once the fingers' distance has changed
 * by {@link #ENGAGE} of where it started and by more than the touch slop: two fingers resting on the list, or a
 * two-finger scroll, change nothing. After that each further change by a factor of {@link #STEP} moves one size
 * up or down, measured from the distance at the last step, so holding still never repeats a step and the size
 * follows the fingers back and forth.
 */
// feature: chat.text_size
public final class PinchFont {
  /** How much the fingers' distance must change (as a fraction of the start) before the pinch takes the touch. */
  public static final float ENGAGE = 0.08f;
  /** The distance ratio for one size step. */
  public static final float STEP = 1.18f;

  private final int count;
  private float start, anchor;
  private boolean tracking, engaged;
  private int index;

  /** {@code count} sizes, index 0 the smallest. */
  public PinchFont (int count) {
    this.count = count;
  }

  /** The second finger went down: {@code span} is their distance, {@code index} the current size. */
  public void begin (float span, int index) {
    this.start = this.anchor = span;
    this.index = clamp(index);
    this.tracking = span > 0f;
    this.engaged = false;
  }

  /** The gesture ended, was cancelled, or a finger lifted. */
  public void end () {
    tracking = engaged = false;
  }

  public boolean isTracking () {
    return tracking;
  }

  public boolean isEngaged () {
    return engaged;
  }

  /**
   * The fingers moved to distance {@code span}. Returns the size index to show now: the same index while nothing
   * changes. Engages first (see {@link #isEngaged()}) when the change passes both thresholds.
   */
  public int move (float span, float touchSlop) {
    if (!tracking || span <= 0f) {
      return index;
    }
    if (!engaged) {
      float d = Math.abs(span - start);
      if (d <= touchSlop || d < start * ENGAGE) {
        return index;
      }
      engaged = true;
      anchor = start;
    }
    while (span >= anchor * STEP && index < count - 1) {
      index++;
      anchor *= STEP;
    }
    while (span <= anchor / STEP && index > 0) {
      index--;
      anchor /= STEP;
    }
    // At either end the anchor follows the fingers, so the way back starts at once, not after undoing the overshoot.
    if (index == count - 1 && span > anchor) anchor = span;
    if (index == 0 && span < anchor) anchor = span;
    return index;
  }

  /** The index of the size nearest to {@code value} in {@code sizes}. */
  public static int nearest (float[] sizes, float value) {
    int best = 0;
    for (int i = 1; i < sizes.length; i++) {
      if (Math.abs(sizes[i] - value) < Math.abs(sizes[best] - value)) best = i;
    }
    return best;
  }

  private int clamp (int i) {
    return Math.max(0, Math.min(count - 1, i));
  }
}
