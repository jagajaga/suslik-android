package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * A sent photo must reach its bubble (owner, 2026-11-22: "I sent the picture again and it's not showing"). Telegram X's
 * memory cache holds at most 15 MiB and recycles what it evicts; a picture decoded bigger than that evicted itself on
 * the way in. See ImageBudget, and ImageBudgetGuardTest for where the app uses it.
 */
public class ImageBudgetTest {
  /** Telegram X's cache: min(15 MiB, memory class / 7). */
  static final long CACHE = 15L << 20;

  /** What the decoder makes of a [w]x[h] picture with ImageFile size [limit] (longest side, aspect kept), as ARGB. */
  static long decodedBytes (int w, int h, int limit) {
    float ratio = Math.min((float) limit / w, (float) limit / h);
    if (ratio < 1f) {
      w = (int) (w * ratio);
      h = (int) (h * ratio);
    }
    return 4L * w * h;
  }

  @Test
  public void theOwnersScreenshotAtFullSizeIsBiggerThanTheCache () {
    // Why the bubble stayed empty: 1440x3120 ARGB = 18.0 MB.
    assertFalse(ImageBudget.fitsCache(4L * 1440 * 3120, CACHE));
  }

  @Test
  public void aPhotoAloneIsDecodedAtItsCellsSizeAndFitsTheCache () {
    // The bubble of that screenshot at 1080 px (Pixel 6 in CI) and on a 1440 px phone, and a wide camera photo.
    int[][] cells = {{550, 1192}, {820, 1776}, {1290, 968}, {343, 744}};
    int[][] files = {{1440, 3120}, {2296, 3056}, {4080, 3060}, {12240, 16320}};
    for (int[] cell : cells) {
      int limit = ImageBudget.decodeLimit(cell[0], cell[1]);
      assertEquals(Math.max(cell[0], cell[1]), limit);
      for (int[] f : files) {
        long bytes = decodedBytes(f[0], f[1], limit);
        assertTrue(f[0] + "x" + f[1] + " in " + cell[0] + "x" + cell[1] + ": " + bytes, ImageBudget.fitsCache(bytes, CACHE));
      }
    }
  }

  @Test
  public void theLimitIsNeverZeroWhichMeansTheFilesFullSize () {
    assertEquals(ImageBudget.UNLAID_SIDE, ImageBudget.decodeLimit(0, 0));
    assertEquals(ImageBudget.UNLAID_SIDE, ImageBudget.decodeLimit(-1, 0));
    assertTrue(ImageBudget.decodeLimit(1, 1) > 0);
  }

  @Test
  public void theLimitIsCappedForHugeCells () {
    assertEquals(ImageBudget.MAX_SIDE, ImageBudget.decodeLimit(4000, 9000));
    assertEquals(ImageBudget.MAX_SIDE, ImageBudget.decodeLimit(ImageBudget.MAX_SIDE, 10));
  }

  @Test
  public void fitsCacheAtTheEdge () {
    assertTrue(ImageBudget.fitsCache(CACHE, CACHE));
    assertFalse(ImageBudget.fitsCache(CACHE + 1, CACHE));
    assertFalse(ImageBudget.fitsCache(0, CACHE));
  }
}
