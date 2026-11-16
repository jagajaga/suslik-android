/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * The launcher badge says how many chats are unread, as the Mac's Dock badge. Android has no badge of its own: a
 * launcher that shows a number adds up the app's notifications' numbers (Notification.setNumber), and shows nothing
 * without a notification. So each chat's notification counts 1, and the newest one also carries the unread chats that
 * have no notification of their own (read on no device, but notified long ago or marked unread): the sum is the
 * number of unread chats. Pure (JVM-tested); app notify/SusNotifier posts it.
 */
// feature: app.badge
public final class NotifyBadge {
  private NotifyBadge () { }

  /**
   * The number for the chat notification being posted now, with [otherShown] other chat notifications on screen and
   * [unreadChats] unread chats in all (the engine's count, which may lag the reply that brought this one: at least 1).
   */
  public static int number (int unreadChats, int otherShown) {
    return Math.max(1, unreadChats - Math.max(0, otherShown));
  }
}
