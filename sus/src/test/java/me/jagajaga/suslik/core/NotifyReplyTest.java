/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** A notification's reply goes only to the sign-in it was shown for; a reply that can't go is kept. */
public class NotifyReplyTest {
  private static final String A = "https://a.example", B = "https://b.example";

  @Test
  public void sameSignInSends () {
    assertEquals(NotifyReply.Decision.SEND, NotifyReply.decide(NotifyReply.signIn(A, "t1"), A, "t1"));
  }

  @Test
  public void anotherServerSendsNothing () {
    assertEquals(NotifyReply.Decision.OTHER_SIGN_IN, NotifyReply.decide(NotifyReply.signIn(A, "t1"), B, "t1"));
  }

  @Test
  public void anotherSignInOnTheSameServerSendsNothing () {
    assertEquals(NotifyReply.Decision.OTHER_SIGN_IN, NotifyReply.decide(NotifyReply.signIn(A, "t1"), A, "t2"));
  }

  @Test
  public void signedOutSendsNothing () {
    assertEquals(NotifyReply.Decision.OTHER_SIGN_IN, NotifyReply.decide(NotifyReply.signIn(A, "t1"), null, null));
    assertEquals(NotifyReply.Decision.OTHER_SIGN_IN, NotifyReply.decide(NotifyReply.signIn(A, "t1"), A, ""));
  }

  @Test
  public void aNotificationFromBeforeSendsNothing () {
    // Shown by an older version: its buttons say nothing about whose they are.
    assertEquals(NotifyReply.Decision.OTHER_SIGN_IN, NotifyReply.decide(null, A, "t1"));
    assertEquals(NotifyReply.Decision.OTHER_SIGN_IN, NotifyReply.decide("", A, "t1"));
  }

  @Test
  public void theNameCarriesNoToken () {
    String s = NotifyReply.signIn(A, "secret-token");
    assertEquals(32, s.length());
    assertFalse(s.contains("secret"));
    assertNotEquals(s, NotifyReply.signIn(A, "secret-token2"));
    assertNull(NotifyReply.signIn(null, "t"));
    assertNull(NotifyReply.signIn(A, null));
  }

  @Test
  public void aDraftIsNeverReplaced () {
    assertEquals("hello", NotifyReply.draftWith(null, "hello"));
    assertEquals("hello", NotifyReply.draftWith("  ", "hello"));
    assertEquals("half a thought\n\nhello", NotifyReply.draftWith("half a thought", "hello"));
    assertEquals("x\n\nhello", NotifyReply.draftWith("x\n\nhello", "hello"));
    assertTrue(NotifyReply.draftWith("mine", "reply").startsWith("mine"));
  }
}
