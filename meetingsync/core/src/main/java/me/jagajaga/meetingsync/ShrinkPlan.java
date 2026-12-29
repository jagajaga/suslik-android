// SPDX-License-Identifier: GPL-3.0-or-later
// From the meeting-sync project (see meetingsync/README.md).

package me.jagajaga.meetingsync;

/**
 * When a recording is worth shrinking before it is sent (pure: UploadWorker asks). The original always starts at once
 * and only its own upload can show that the link is slow: a speed kept from an earlier recording said "slow" on a good
 * link (it was measured on a tiny file) and held a 60 MB recording back for 8 minutes.
 */
public final class ShrinkPlan {
  private ShrinkPlan () { }

  /** Bytes of the original the phone shrinks per second: a 20-minute recording took 5 minutes, a 60 MB one 8. */
  static final long SHRINK_BPS = 80_000;
  /** A stretch of sending this long, with no failure in it, is judged by its rate. */
  static final long STRETCH_MS = 20_000;

  /** The original is so far along on the server that the rest of it is no bigger than a shrunk copy (~1/5). */
  public static boolean keepOriginal (long size, Long serverHas) {
    return serverHas != null && serverHas > 0 && size - serverHas <= size / 5;
  }

  /** At this rate, shrinking and then sending the ~1/5 is done sooner than sending the [left] bytes. */
  static boolean pays (long size, long left, long bytesPerSec) {
    if (bytesPerSec <= 0) return false;
    double rate = bytesPerSec;
    return left / rate > (double) size / SHRINK_BPS + size / 5 / rate;
  }

  /** "Voice 261025_153837.wav" -> "Voice 261025_153837.m4a" (the name the server files it under). */
  public static String name (String original) {
    int dot = original.lastIndexOf('.');
    return (dot < 0 ? original : original.substring(0, dot)) + ".m4a";
  }

  /**
   * Watches one recording's own upload. Each unbroken stretch of {@link #STRETCH_MS} is judged alone, so neither a fast
   * start nor time spent offline hides or fakes a slow link; a failure starts a new stretch.
   */
  public static final class Link {
    private final long size;
    private long since, from = -1;

    public Link (long size) { this.size = size; }

    /** The server holds [offset] bytes at [now]; true: stop here and send a shrunk copy instead. */
    public boolean progressed (long offset, long now) {
      if (from < 0 || offset < from) {
        since = now;
        from = offset;
        return false;
      }
      long ms = now - since;
      if (ms < STRETCH_MS) return false;
      boolean shrink = pays(size, size - offset, (offset - from) * 1000 / ms);
      since = now;
      from = offset;
      return shrink;
    }

    /** A try failed: what follows is measured afresh. */
    public void failed () { from = -1; }
  }
}
