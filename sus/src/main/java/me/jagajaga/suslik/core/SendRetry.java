/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * When a message that did not reach the server is sent again on its own, and when it stays failed
 * for the owner to resend by hand.
 *
 * <p>Every attempt reuses the message's client id, which the gateway stores with the message (unique per chat)
 * and passes on to OpenClaw as {@code idempotencyKey}: a resend of a message the server did receive returns the
 * stored one and is never delivered to the bot twice. That is what makes retrying ambiguous failures (a timeout
 * after the request left the phone) safe.
 */
public final class SendRetry {
  private SendRetry () { }

  /** Automatic attempts in total, the first send included. With {@link #delayMs} that is about three minutes. */
  public static final int MAX_ATTEMPTS = 8;
  static final long FIRST_DELAY_MS = 2_000;
  static final long MAX_DELAY_MS = 60_000;
  /** Tests only: divides the waits (the rules stay the same, a test does not wait minutes). */
  static volatile int testSpeedUp = 1;

  /**
   * Whether a failure is the connection or the server being briefly away, so the same send may simply be tried
   * again: no answer at all (code 0: no network, refused, reset, timed out, unreadable answer), a gateway that is
   * restarting or cannot reach the bot (502, 503, 504, and 500 while it starts), 408 and 429.
   * Anything else (400, 401, 403, 404, 413…) is the server refusing this message; trying again cannot help.
   */
  public static boolean isTransient (int code) {
    switch (code) {
      case 0:
      case 408:
      case 429:
      case 500:
      case 502:
      case 503:
      case 504:
        return true;
      default:
        return false;
    }
  }

  /** Wait before automatic attempt number {@code attempt + 1}, after {@code attempt} failed ones: 2, 4, 8, 16, 32, 60, 60… s. */
  public static long delayMs (int attempt) {
    if (attempt < 1) return 0;
    long d = FIRST_DELAY_MS << Math.min(attempt - 1, 20);
    return Math.min(d, MAX_DELAY_MS);
  }

  /**
   * After {@code attempts} failed attempts, the last with {@code code}: whether to try again on its own
   * (else the message shows as failed with Resend).
   */
  public static boolean shouldRetry (int attempts, int code) {
    return isTransient(code) && attempts < MAX_ATTEMPTS;
  }
}
