// SPDX-License-Identifier: GPL-3.0-or-later

package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import me.jagajaga.meetingsync.ShrinkPlan;
import org.junit.Test;

/** A recording is sent as it is unless its own upload proves slow (meetingsync ShrinkPlan, used by UploadWorker). */
public class ShrinkPlanTest {
  private static final long MB = 1_048_576L, SIZE = 60 * MB;

  /** Sends [chunk] bytes at [bps] over and over; the seconds until it says shrink, -1 when the file is up first. */
  private static long sendsUntilShrink (ShrinkPlan.Link link, long size, long sent, long chunk, long bps) {
    long now = 1_000_000, start = now;
    link.progressed(sent, now);
    while (sent < size) {
      long n = Math.min(chunk, size - sent);
      sent += n;
      now += n * 1000 / bps;
      if (link.progressed(sent, now)) return (now - start) / 1000;
    }
    return -1;
  }

  @Test public void aGoodLinkNeverShrinks () {
    for (long bps : new long[] {6_000_000, 1_000_000, 200_000, 100_000})
      assertEquals(bps + " B/s", -1, sendsUntilShrink(new ShrinkPlan.Link(SIZE), SIZE, 0, 256 * 1024, bps));
  }

  @Test public void aSlowLinkIsFoundOutSoon () {
    for (long bps : new long[] {50_000, 20_000, 5_000}) {
      long s = sendsUntilShrink(new ShrinkPlan.Link(SIZE), SIZE, 0, 256 * 1024, bps);
      assertTrue(bps + " B/s: after " + s + " s", s >= 20 && s <= 60);
    }
  }

  @Test public void aLinkThatTurnsSlowIsFoundOutAfterAFastStart () {
    ShrinkPlan.Link link = new ShrinkPlan.Link(SIZE);
    assertFalse(link.progressed(0, 0));
    assertFalse(link.progressed(10 * MB, 20_000));
    assertTrue(link.progressed(10 * MB + 200_000, 40_000));
  }

  @Test public void whatIsNearlySentIsFinished () {
    assertEquals(-1, sendsUntilShrink(new ShrinkPlan.Link(SIZE), SIZE, 49 * MB, 256 * 1024, 20_000));
    assertTrue(ShrinkPlan.keepOriginal(SIZE, 49 * MB));
    assertFalse(ShrinkPlan.keepOriginal(SIZE, 10 * MB));
    assertFalse(ShrinkPlan.keepOriginal(SIZE, 0L));
    assertFalse(ShrinkPlan.keepOriginal(SIZE, null));
  }

  @Test public void timeOfflineIsNotASlowLink () {
    ShrinkPlan.Link link = new ShrinkPlan.Link(SIZE);
    assertFalse(link.progressed(0, 0));
    link.failed();
    assertFalse("back after five minutes", link.progressed(0, 300_000));
    assertFalse(link.progressed(MB, 301_000));
    assertFalse(link.progressed(SIZE / 2, 325_000));
  }

  @Test public void aShortStretchDecidesNothing () {
    ShrinkPlan.Link link = new ShrinkPlan.Link(SIZE);
    assertFalse(link.progressed(0, 0));
    assertFalse("one slow small piece, as a tiny file is", link.progressed(20_000, 5_000));
    assertFalse(link.progressed(20 * MB, 21_000));
  }

  @Test public void theCopyKeepsTheRecordingsName () {
    assertEquals("Voice 261025_153837.m4a", ShrinkPlan.name("Voice 261025_153837.wav"));
    assertEquals("Voice.1.m4a", ShrinkPlan.name("Voice.1.ogg"));
    assertEquals("Voice.m4a", ShrinkPlan.name("Voice"));
  }
}
