/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * Where a finger lands on a row of chips (ui/SusChipsView lays them out and draws them; this is its arithmetic, pure
 * Java). A chip is drawn {@link #CHIP_HEIGHT} dp tall, but its touch target is {@link #TOUCH} dp: rows that wrap stand
 * a whole target apart ({@link #ROW_GAP}), so every row's chips get 48 dp, not only the last row's; the first row's
 * reaches up to the view's top and the last row's down to its bottom; side by side, each takes half the gap.
 */
public final class ChipTargets {
  private ChipTargets () { }

  /** How tall a chip is drawn (dp). */
  public static final float CHIP_HEIGHT = 34f;
  /** A chip's touch target, however small it is drawn (Android's 48 dp). */
  public static final float TOUCH = 48f;
  /** Between two chips in a row (dp). */
  public static final float GAP = 8f;
  /** Between two rows (dp): one row's top to the next is a whole touch target. */
  public static final float ROW_GAP = TOUCH - CHIP_HEIGHT;

  /**
   * The chip whose target holds ({@code x}, {@code y}), or -1. {@code r} is each chip's drawn box, {left, top, right,
   * bottom}; {@code half} is half a target's height and {@code side} half the gap, in the same units. Where two
   * targets meet, the nearer box wins.
   */
  public static int hit (float[][] r, float x, float y, float half, float side) {
    if (r.length == 0) return -1;
    float firstTop = Float.MAX_VALUE, lastTop = -Float.MAX_VALUE;
    for (float[] b : r) {
      firstTop = Math.min(firstTop, b[1]);
      lastTop = Math.max(lastTop, b[1]);
    }
    int best = -1;
    float bestD = Float.MAX_VALUE;
    for (int i = 0; i < r.length; i++) {
      float[] b = r[i];
      if (x < b[0] - side || x > b[2] + side) continue;
      float dy = y - (b[1] + b[3]) / 2f;
      boolean inside = Math.abs(dy) <= half || (b[1] == firstTop && dy < 0) || (b[1] == lastTop && dy > 0);
      if (!inside) continue;
      float dx = x < b[0] ? b[0] - x : x > b[2] ? x - b[2] : 0f;
      float d = dx + Math.abs(dy);
      if (d < bestD) {
        bestD = d;
        best = i;
      }
    }
    return best;
  }
}
