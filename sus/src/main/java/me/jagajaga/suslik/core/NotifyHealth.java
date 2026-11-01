/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * Whether reply notifications can really reach this phone, from Suslik's own state only (not Telegram X's push and
 * notification settings, which Suslik doesn't use), and what the menu button's badge shows.
 */
public final class NotifyHealth {
  private NotifyHealth () { }

  public enum Problem {
    NONE,
    /** Android blocks all of the app's notifications. */
    BLOCKED,
    /** Android blocks the channel of reply notifications. */
    CHANNEL_BLOCKED,
    /** Neither Google push nor the background connection would wake the app while it is closed. */
    NO_DELIVERY
  }

  public enum Badge { NONE, UNREAD, UNREAD_MUTED, PROBLEM }

  /** @param enabled the app's own "Notify about replies" switch: off means the owner wants none, which is no problem. */
  public static Problem problem (boolean enabled, boolean androidAllows, boolean channelAllows, boolean googlePush, boolean backgroundConnection) {
    if (!enabled) return Problem.NONE;
    if (!androidAllows) return Problem.BLOCKED;
    if (!channelAllows) return Problem.CHANNEL_BLOCKED;
    if (!googlePush && !backgroundConnection) return Problem.NO_DELIVERY;
    return Problem.NONE;
  }

  public static Badge badge (Problem problem, int unreadCount, boolean unreadMuted) {
    if (problem != Problem.NONE) return Badge.PROBLEM;
    if (unreadCount > 0) return unreadMuted ? Badge.UNREAD_MUTED : Badge.UNREAD;
    return Badge.NONE;
  }
}
