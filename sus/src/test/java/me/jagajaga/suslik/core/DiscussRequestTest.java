package me.jagajaga.suslik.core;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** One "Ask Suslik" request at a time, each with its own client key. */
public class DiscussRequestTest {
  @Test
  public void tapsWhileRunningAreIgnored () {
    DiscussRequest r = new DiscussRequest();
    String key = r.start();
    assertNotNull(key);
    assertTrue(r.isRunning());
    for (int i = 0; i < 4; i++) assertNull("taps 2-5 while the first is on its way make nothing", r.start());
    r.finish(key);
    assertFalse(r.isRunning());
    String next = r.start();
    assertNotNull("after the answer a tap is a new request", next);
    assertNotEquals("with a new client key", key, next);
  }

  @Test
  public void anOldAnswerDoesNotEndTheCurrentRequest () {
    DiscussRequest r = new DiscussRequest();
    String a = r.start();
    r.finish(a);
    String b = r.start();
    r.finish(a);
    assertTrue(r.isRunning());
    assertNull(r.start());
    r.finish(b);
    assertEquals(false, r.isRunning());
  }
}
