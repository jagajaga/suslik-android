package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class NotifyBadgeTest {
  @Test
  public void notificationsAddUpToTheUnreadChats () {
    // Three unread chats, two of them already notified: the new one carries the third.
    assertEquals(2, NotifyBadge.number(4, 2));
    int sum = NotifyBadge.number(4, 2) + 1 + 1;
    assertEquals(4, sum);
    // The engine's count has not caught up with this reply yet: it still counts.
    assertEquals(1, NotifyBadge.number(0, 0));
    assertEquals(1, NotifyBadge.number(2, 3));
    assertEquals(5, NotifyBadge.number(5, -1));
  }
}
