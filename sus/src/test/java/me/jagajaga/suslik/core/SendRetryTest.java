package me.jagajaga.suslik.core;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Which send failures are retried on their own, and how long between attempts. */
public class SendRetryTest {
  @Test
  public void connectionAndRestartingGatewayAreTransient () {
    for (int code : new int[] {0, 408, 429, 500, 502, 503, 504}) {
      assertTrue("code " + code, SendRetry.isTransient(code));
    }
  }

  @Test
  public void refusalsAreFinal () {
    for (int code : new int[] {400, 401, 403, 404, 409, 413, 422, 501}) {
      assertFalse("code " + code, SendRetry.isTransient(code));
    }
  }

  @Test
  public void backoffDoublesFromTwoSecondsUpToAMinute () {
    assertEquals(0, SendRetry.delayMs(0));
    assertEquals(2_000, SendRetry.delayMs(1));
    assertEquals(4_000, SendRetry.delayMs(2));
    assertEquals(8_000, SendRetry.delayMs(3));
    assertEquals(16_000, SendRetry.delayMs(4));
    assertEquals(32_000, SendRetry.delayMs(5));
    assertEquals(60_000, SendRetry.delayMs(6));
    assertEquals(60_000, SendRetry.delayMs(7));
    assertEquals(60_000, SendRetry.delayMs(100));
  }

  @Test
  public void givesUpAfterEightAttempts () {
    assertTrue(SendRetry.shouldRetry(1, 503));
    assertTrue(SendRetry.shouldRetry(7, 0));
    assertFalse(SendRetry.shouldRetry(8, 503));
    assertFalse(SendRetry.shouldRetry(1, 400));
    // The automatic window covers a gateway or OpenClaw restart (well over a minute) but ends within minutes.
    long total = 0;
    for (int a = 1; a < SendRetry.MAX_ATTEMPTS; a++) total += SendRetry.delayMs(a);
    assertEquals(182_000, total);
  }
}
