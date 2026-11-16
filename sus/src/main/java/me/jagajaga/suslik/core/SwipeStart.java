/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * When a sideways drag on a bubble starts swipe-to-reply (pure, JVM-tested; used by MessageView and CustomTouchHelper).
 *
 * <p>Telegram X starts the swipe only after two round trips: the text's language (for a Translate action) and the
 * message's available reactions (a request to TDLib, here our engine thread, which answers "unsupported"). Only then
 * does it hand the drag to the touch helper, which goes on from the next move. A drag that ends before that answer
 * (a quick swipe, a busy engine thread, a slow phone) started nothing: no reply bar. When the drag's direction already
 * has a quick action (Reply is computed with the message), the swipe starts at once, at the finger's current offset,
 * so even a drag whose last move is followed straight by the lift completes it.
 */
// feature: chat.reply
public final class SwipeStart {
  private SwipeStart () { }

  /** True if the drag by {@code dx} can start now: right-to-left needs a right-side action, left-to-right a left one. */
  public static boolean readyNow (int rightActions, int leftActions, float dx) {
    return (dx < 0 && rightActions > 0) || (dx > 0 && leftActions > 0);
  }

  /** The offset the touch helper starts from: the drag so far, kept to the directions the item may move in. */
  public static float startOffset (float dx, boolean canMoveLeft, boolean canMoveRight) {
    if (!canMoveLeft) dx = Math.max(0f, dx);
    if (!canMoveRight) dx = Math.min(0f, dx);
    return dx;
  }
}
