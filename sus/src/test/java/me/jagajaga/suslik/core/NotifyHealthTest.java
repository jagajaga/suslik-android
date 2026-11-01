package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class NotifyHealthTest {
  private static NotifyHealth.Problem p (boolean enabled, boolean android, boolean channel, boolean push, boolean bg) {
    return NotifyHealth.problem(enabled, android, channel, push, bg);
  }

  @Test
  public void healthyWithEitherDeliveryPath () {
    assertEquals(NotifyHealth.Problem.NONE, p(true, true, true, true, false));
    assertEquals(NotifyHealth.Problem.NONE, p(true, true, true, false, true));
  }

  @Test
  public void realProblems () {
    assertEquals(NotifyHealth.Problem.BLOCKED, p(true, false, true, true, true));
    assertEquals(NotifyHealth.Problem.CHANNEL_BLOCKED, p(true, true, false, true, true));
    assertEquals(NotifyHealth.Problem.NO_DELIVERY, p(true, true, true, false, false));
  }

  @Test
  public void turnedOffByTheOwnerIsNotAProblem () {
    assertEquals(NotifyHealth.Problem.NONE, p(false, false, false, false, false));
  }

  @Test
  public void badge () {
    assertEquals(NotifyHealth.Badge.NONE, NotifyHealth.badge(NotifyHealth.Problem.NONE, 0, false));
    assertEquals(NotifyHealth.Badge.UNREAD, NotifyHealth.badge(NotifyHealth.Problem.NONE, 3, false));
    assertEquals(NotifyHealth.Badge.UNREAD_MUTED, NotifyHealth.badge(NotifyHealth.Problem.NONE, 3, true));
    assertEquals(NotifyHealth.Badge.PROBLEM, NotifyHealth.badge(NotifyHealth.Problem.NO_DELIVERY, 3, false));
  }
}
