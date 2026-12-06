/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Links open the right chat (feature deeplinks): once, in the sign-in they came from, and never late. Invented data
 * only: the sign-ins acorn (a.example) and birch (b.example), chats 101-104; a clock the test moves.
 */
public class OpenOrderTest {
  private static final String A = "https://a.example", B = "https://b.example";
  private static final String ACORN = SignIn.id(A, "acorn-token"), BIRCH = SignIn.id(B, "birch-token");

  private long now = 1_000_000L;
  private final OpenOrder order = new OpenOrder(() -> now);

  private void after (long ms) {
    now += ms;
  }

  // ---- answers (SusInbox.open) ----

  @Test public void anAnswerInTimeMovesHim () {
    OpenOrder.Ticket t = order.ticket(ACORN);
    after(1_400);
    assertEquals(OpenOrder.Decision.MOVE, order.decide(t, ACORN));
  }

  @Test public void anAnswerAfterTheTimeOffersOpen () {
    assertEquals(1_500, OpenOrder.LATE_AFTER_MS);
    OpenOrder.Ticket t = order.ticket(ACORN);
    after(1_600);
    assertEquals(OpenOrder.Decision.NOTICE, order.decide(t, ACORN));
  }

  @Test public void anyTouchSinceMakesItLate () {
    OpenOrder.Ticket t = order.ticket(ACORN);
    after(100);
    order.touched(); // he started typing in chat 101
    assertEquals(OpenOrder.Decision.NOTICE, order.decide(t, ACORN));
  }

  @Test public void aTouchBeforeTheTapDoesNotCount () {
    order.touched(); // the finger that tapped
    OpenOrder.Ticket t = order.ticket(ACORN);
    after(200);
    assertEquals(OpenOrder.Decision.MOVE, order.decide(t, ACORN));
  }

  @Test public void aNewerRequestReplacesAnOlderOneWithoutANotice () {
    OpenOrder.Ticket inbox = order.ticket(ACORN);
    OpenOrder.Ticket link = order.ticket(null); // a notification for chat 104 came meanwhile
    after(3_000);
    assertEquals(OpenOrder.Decision.DROP, order.decide(inbox, ACORN));
    assertNotEquals(inbox.number, link.number);
    assertEquals(link.number, order.newest());
  }

  @Test public void anotherSignInDropsIt () {
    OpenOrder.Ticket t = order.ticket(ACORN);
    after(100);
    assertEquals(OpenOrder.Decision.DROP, order.decide(t, BIRCH));
    assertEquals("signed out", OpenOrder.Decision.DROP, order.decide(t, null));
  }

  @Test public void aTapOnTheInboxPageIsLateOnlyOnceHeTouchesSomethingElse () {
    OpenOrder.Ticket t = order.tapInList(ACORN);
    after(4_000); // a seeded chat is made first
    assertEquals(OpenOrder.Decision.MOVE, order.decide(t, ACORN));
    order.touched();
    assertEquals(OpenOrder.Decision.NOTICE, order.decide(t, ACORN));
  }

  @Test public void aNoticeExpiresAfterItsTime () {
    OpenOrder.Ticket t = order.ticket(ACORN);
    after(30_000);
    assertEquals(false, order.expired(t));
    after(100);
    assertEquals(true, order.expired(t));
  }

  @Test public void theSharedOrderCountsTouches () {
    OpenOrder.Ticket t = OpenOrder.shared().ticket(ACORN);
    OpenOrder.touch();
    assertEquals(OpenOrder.Decision.NOTICE, OpenOrder.shared().decide(t, ACORN));
  }

  // ---- links that wait (MainActivity.handleIntent, SusLinks) ----

  @Test public void aColdStartLinkWaitsForTheStackAndTheSignInThenOpens () {
    order.hold("suslik://chat/104", true, ACORN, false);
    // The engine hasn't published its sign-in yet: unknown, not another one's.
    assertEquals(OpenOrder.Release.WAIT, order.release(null, null, false));
    assertEquals(OpenOrder.Release.WAIT, order.release(null, null, true));
    // The chat list is up, the sign-in published, 4 s later (a slow start): never late for starting.
    after(4_000);
    assertEquals(OpenOrder.Release.WAIT, order.release(A, "acorn-token", false));
    assertEquals(OpenOrder.Release.ROUTE, order.release(A, "acorn-token", true));
    assertNull("opened once", order.held());
    assertEquals(OpenOrder.Release.WAIT, order.release(A, "acorn-token", true));
  }

  @Test public void aTapFromAnotherSignInOpensTheChatList () {
    order.hold("suslik://chat/104", true, ACORN, true);
    assertEquals(OpenOrder.Release.CHATS, order.release(B, "birch-token", true));
    order.hold("suslik://chat/104", true, "", true); // shown before sign-ins were remembered
    assertEquals(OpenOrder.Release.CHATS, order.release(A, "acorn-token", true));
  }

  @Test public void aLinkFromOutsideIsNotChecked () {
    order.hold("suslik://chat/102", false, null, true);
    assertEquals(OpenOrder.Release.ROUTE, order.release(null, null, true));
  }

  @Test public void aLinkOnABusyScreenOpensWhenItIsFreeInTime () {
    order.hold("suslik://chat/103", true, ACORN, true);
    assertEquals(OpenOrder.Release.WAIT, order.release(A, "acorn-token", false)); // a screen still moving
    after(300);
    assertEquals(OpenOrder.Release.ROUTE, order.release(A, "acorn-token", true));
  }

  @Test public void aLinkHeldPastItsTimeOffersOpenAndOneFromOutsideGoes () {
    order.hold("suslik://chat/103", true, ACORN, true);
    after(5_000); // the recorder was open
    assertEquals(OpenOrder.Release.NOTICE, order.release(A, "acorn-token", true));
    order.hold("suslik://chat/103", false, null, true);
    after(5_000);
    assertEquals(OpenOrder.Release.DROP, order.release(A, "acorn-token", true));
  }

  @Test public void aTouchWhileALinkWaitsMakesItLate () {
    order.hold("suslik://chat/103", true, ACORN, true);
    order.touched();
    assertEquals(OpenOrder.Release.NOTICE, order.release(A, "acorn-token", true));
  }

  @Test public void theNewestLinkIsKept () {
    order.hold("suslik://chat/101", true, ACORN, false);
    OpenOrder.Held newer = order.hold("suslik://chat/104", true, ACORN, false);
    assertSame(newer, order.held());
    assertEquals("suslik://chat/104", order.held().link);
  }

  @Test public void aLinkWaitingMoreThanItsTimeIsDropped () {
    order.hold("suslik://chat/104", true, ACORN, false);
    after(30_100); // signed out: no sign-in ever came
    assertEquals(OpenOrder.Release.DROP, order.release(null, null, true));
    assertNull(order.held());
  }

  @Test public void aNewerRequestDropsAWaitingLink () {
    order.hold("suslik://chat/104", true, ACORN, true);
    order.ticket(ACORN); // he tapped an Inbox row
    assertEquals(OpenOrder.Release.DROP, order.release(A, "acorn-token", true));
  }

  // ---- the sign-in a cold start waits for, and the demo's sign-ins ----

  @Test public void eachDemoSignInIsItsOwn () throws Exception {
    BlockingQueue<SusModel.Session> got = new ArrayBlockingQueue<>(4);
    FakeBackend demo = new FakeBackend();
    demo.login("demo", FakeBackend.DEMO_PASSWORD, "", "Phone", (s, e) -> got.add(s));
    demo.pair(FakeBackend.DEMO_PAIR_CODE, "Phone", "device-1", (s, e) -> got.add(s));
    SusModel.Session first = got.poll(10, TimeUnit.SECONDS), second = got.poll(10, TimeUnit.SECONDS);
    assertNotEquals(SignIn.id(first.serverUrl, first.token), SignIn.id(second.serverUrl, second.token));
    // A notification shown for the first: its tap after the second opens the chat list.
    order.hold("suslik://chat/101", true, SignIn.id(first.serverUrl, first.token), true);
    assertEquals(OpenOrder.Release.CHATS, order.release(second.serverUrl, second.token, true));
  }
}
