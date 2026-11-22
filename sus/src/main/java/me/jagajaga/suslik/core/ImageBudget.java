/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * How large a message picture may be decoded, and whether the image cache may hold it.
 *
 * <p>Owner, 2026-11-02 … 11-22 (five reports): his just-sent screenshot was an empty bubble of the right size. The
 * phone sends the original file (a phone screenshot is 1440x3120), Telegram X decoded a photo alone in its bubble at
 * the file's full size (18.0 MB as ARGB), and its memory cache holds at most 15 MiB: putting the picture in evicted the
 * picture itself, and the cache recycles what it evicts, before the bubble ever got it. The read counted as done, the
 * bubble kept its placeholder. Telegram's own photos are at most 1280 px, so Telegram X never met it.
 *
 * <p>Two rules, each enough on its own: a photo alone in a bubble is decoded at the size it is drawn
 * ({@link #decodeLimit}), and a picture bigger than the cache is never put in it ({@link #fitsCache}).
 */
// feature: chat.images
public final class ImageBudget {
  private ImageBudget () { }

  /** Longest side a bubble's picture is decoded at, whatever its cell: a 2560 px ARGB square is 26 MB. */
  public static final int MAX_SIDE = 2560;
  /** Before the bubble is laid out (no cell yet): a size that fits any phone's bubble. */
  public static final int UNLAID_SIDE = 1280;

  /**
   * The ImageFile size (longest side, the decoder keeps the aspect) for a picture drawn in a cell of the given pixels:
   * the cell's longest side, at most {@link #MAX_SIDE}. Never 0, which Telegram X reads as "the file's full size".
   */
  public static int decodeLimit (int cellWidth, int cellHeight) {
    int side = Math.max(cellWidth, cellHeight);
    if (side <= 0) return UNLAID_SIDE;
    return Math.min(MAX_SIDE, side);
  }

  /** Whether a decoded picture of [bytes] may go into a memory cache of [cacheMaxBytes] without evicting itself. */
  public static boolean fitsCache (long bytes, long cacheMaxBytes) {
    return bytes > 0 && bytes <= cacheMaxBytes;
  }
}
