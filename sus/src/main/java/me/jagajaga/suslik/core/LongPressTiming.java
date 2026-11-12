/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * Whether a bubble's long press may fire now (pure, JVM-tested; used by MessageView).
 *
 * <p>Telegram X fires a long press from a delayed runnable. When the main thread stalls past that delay during a drag
 * (seen on 2026-11-12: a 670 ms stall right after the finger went down), the runnable runs before the queued moves are
 * delivered, so a vertical drag that never paused opened the message menu and the chat did not scroll. A runnable that
 * runs late waits one more short delay, after which the queued input has been seen and a drag has cancelled it.
 */
public final class LongPressTiming {
  private LongPressTiming () { }

  /** How late a long press may run and still count as on time. */
  public static final long LATE_MS = 100;
  /** The wait for queued input when it ran late: two frames. */
  public static final long RECHECK_MS = 34;

  /** True if the long press due at {@code dueAt} and running at {@code now} must first let queued input through. */
  public static boolean waitForInput (long dueAt, long now, boolean alreadyWaited) {
    return !alreadyWaited && now - dueAt > LATE_MS;
  }

  /**
   * True if a press that went down at {@code downTime} and lifted at {@code upTime}, with no move that cancelled it, was
   * a long press: a finger held still past the timeout whose long press was still waiting for the late input to arrive.
   */
  public static boolean heldLongEnough (long downTime, long upTime, long timeout) {
    return upTime - downTime >= timeout;
  }
}
