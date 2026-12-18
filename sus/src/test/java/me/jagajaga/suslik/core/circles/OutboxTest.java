/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import me.jagajaga.suslik.core.GatewayError;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * What he signed goes out (docs/CIRCLES.md §8.2, §15.4): on disk before it is sent, again on its own until it is
 * answered, across a restart, in order; and a narrowing also straight to the asker host at the same moment, whatever the
 * server or a write in front of it does, with the screen told which way has it. Nothing here calls flush: the app starts,
 * the network comes back or time passes.
 */
// feature: circles.stop_all, asks.decide, approvers.manage
public class OutboxTest {
  /** The phone around it: a disk that outlives the app, a clock that is moved, and a network that answers as told. */
  static final class Phone implements Outbox.Disk, Outbox.Net, Outbox.Clock, Outbox.Listener {
    String file;
    long now = 1_000_000;
    /** The asker hosts it learned, first first. */
    List<String> hosts = Collections.singletonList("ask.example");
    /** The sign-in the server knows him by; null signed out. */
    String login = "first";
    final List<String> log = new ArrayList<>();
    final List<Object[]> timers = new ArrayList<>(), server = new ArrayList<>(), page = new ArrayList<>();
    boolean asksNow = true;
    int moved;

    @Override public String read () {
      return file;
    }

    @Override public void write (String json) {
      file = json;
    }

    @Override public String signIn () {
      return login;
    }

    @Override public void server (Circles.Write w, Outbox.Reply reply) {
      assertTrue("never asked while signed out", login != null);
      assertTrue("on disk before it is sent", file != null && file.contains(w.idem));
      log.add("server " + w.about);
      server.add(new Object[] {w, reply});
    }

    @Override public List<String> hosts () {
      return hosts;
    }

    @Override public void page (String to, String body, Outbox.Reply reply) {
      assertTrue("on disk before it is sent", file != null && file.contains(JSONObject.quote(body)));
      log.add("page " + to);
      page.add(new Object[] {body, reply, to});
    }

    @Override public long now () {
      return now;
    }

    @Override public void after (long ms, Runnable run) {
      timers.add(new Object[] {now + ms, run});
    }

    @Override public void sent (Circles.Write w, String json) {
      log.add("sent " + w.about);
    }

    @Override public void refused (Circles.Write w, GatewayError e) {
      log.add("refused " + w.about + " " + (e == null ? null : e.code));
    }

    @Override public boolean resign (Circles.Write w) {
      log.add("resign " + w.about);
      return asksNow;
    }

    @Override public void moved () {
      moved++;
    }

    void pass (long ms) {
      now += ms;
      for (Object[] t : new ArrayList<>(timers)) if ((Long) t[0] <= now) {
        timers.remove(t);
        ((Runnable) t[1]).run();
      }
    }

    Circles.Write serverGot () {
      return (Circles.Write) server.get(0)[0];
    }

    void serverSays (String json, GatewayError e) {
      ((Outbox.Reply) server.remove(0)[1]).done(json, e);
    }

    void pageSays (String json, GatewayError e) {
      ((Outbox.Reply) page.remove(0)[1]).done(json, e);
    }

    /** The first post to [to] that waits for its answer gets it. */
    void pageSays (String to, String json, GatewayError e) {
      for (Object[] p : page) if (p[2].equals(to)) {
        page.remove(p);
        ((Outbox.Reply) p[1]).done(json, e);
        return;
      }
      throw new AssertionError("nothing waits at " + to);
    }

    List<Object> pagedTo () {
      List<Object> out = new ArrayList<>();
      for (Object[] p : page) out.add(p[2]);
      return out;
    }

    Outbox open () {
      Outbox o = new Outbox(this, this, this);
      o.listener(this);
      return o;
    }
  }

  static final GatewayError HEADS = GatewayError.of(409, "{\"error\": \"x\", \"code\": \"heads\", \"heads\": {\"approvers\": \"a\", \"askers\": \"b\", \"release\": \"c\", \"changes\": \"d\"}}");
  Phone phone;

  @Before public void phone () {
    phone = new Phone();
  }

  static String body (String op, Object on) {
    Map<String, Object> b = on == null ? DemoCircles.m() : DemoCircles.m("on", on);
    Map<String, Object> leaf = Proto.changeLeaf(op.startsWith("approver") ? "approvers" : "release", op, op, 0, b);
    Map<String, Object> signed = DemoCircles.m("env", DemoCircles.m("op", op), "leaves", Collections.singletonList(DemoCircles.m("leaf", leaf, "index", 0L, "path", Collections.emptyList())), "sig", "c2ln" + op);
    return Circles.body(signed, null);
  }

  static Circles.Write write (String op, String about) {
    return new Circles.Write("POST", "/api/v1/" + op, body(op, null), about, op + " line");
  }

  static final GatewayError NO_NETWORK = new GatewayError(0, "Network error: Unable to resolve host", "");
  static final GatewayError STALE = GatewayError.of(409, "{\"error\": \"x\", \"code\": \"stale\", \"versions\": {\"release:stop\": 7}}");

  static GatewayError status (int code) {
    return new GatewayError(code, "HTTP " + code, "");
  }

  // ------------------------------------------------------------------------------------------ kept and sent

  @Test public void aWriteIsSentOnceUnderOneKeyUntilItIsAnswered () {
    Outbox o = phone.open();
    assertTrue(o.add(write("settings.set", "s1")));
    assertTrue(o.waiting("s1"));
    String idem = phone.serverGot().idem;
    phone.serverSays(null, null);          // no answer
    assertTrue("still waits", o.waiting("s1"));
    assertTrue("not at once", phone.server.isEmpty());
    phone.pass(Outbox.FIRST_RETRY_MS);     // nobody asks for it: time does
    assertEquals(idem, phone.serverGot().idem);
    phone.serverSays("{}", null);
    assertFalse(o.waiting("s1"));
    assertEquals(Arrays.asList("server s1", "server s1", "sent s1"), phone.log);
    phone.pass(Outbox.LAST_RETRY_MS * 4);
    assertTrue("never again", phone.server.isEmpty());
  }

  @Test public void whatWaitedGoesOutWhenTheAppStartsAgain () {
    Outbox o = phone.open();
    o.add(write("settings.set", "s1"));
    o.add(write("owner.name", "s2"));
    String first = phone.serverGot().idem;
    // the app is killed with the request in the air
    phone.server.clear();
    phone.timers.clear();
    phone.log.clear();
    Outbox next = phone.open();
    assertTrue(next.waiting("s1"));
    next.wake();                           // what MainActivity does as it starts, whatever is on screen
    assertEquals("the same key, so the server takes it once", first, phone.serverGot().idem);
    phone.serverSays("{}", null);
    phone.serverSays("{}", null);
    assertEquals(Arrays.asList("server s1", "sent s1", "server s2", "sent s2"), phone.log);
    assertFalse(next.waiting("s2"));
    assertEquals(0, phone.open().items().size());
  }

  @Test public void theNetworkComingBackSendsAtOnceAndEndsTheLongWait () {
    Outbox o = phone.open();
    o.add(write("settings.set", "s1"));
    for (int i = 0; i < 12; i++) {
      phone.serverSays(null, null);
      assertTrue("further apart, never more than five minutes", phone.server.isEmpty());
      phone.pass(Outbox.LAST_RETRY_MS);
      assertEquals(1, phone.server.size());
    }
    phone.serverSays(null, null);
    o.wake();
    assertEquals(1, phone.server.size());
    phone.serverSays("{}", null);
    phone.pass(Outbox.LAST_RETRY_MS * 2);
    assertTrue("the old timer sends nothing more", phone.server.isEmpty());
  }

  @Test public void oneAtATimeInOrder () {
    Outbox o = phone.open();
    for (String s : new String[] {"s1", "s2", "s3"}) o.add(write("settings.set", s));
    assertEquals(1, phone.server.size());
    phone.serverSays(null, GatewayError.of(422, "{\"error\": \"no\", \"code\": \"bad\"}"));
    phone.serverSays("{}", null);
    phone.serverSays("{}", null);
    assertEquals("a refusal is said and the rest goes on", Arrays.asList("server s1", "refused s1 bad", "server s2", "sent s2", "server s3", "sent s3"), phone.log);
  }

  @Test public void approverChangesAreNeverKept () {
    Outbox o = phone.open();
    assertFalse(o.add(write("approver.revoke", "k1")));
    assertTrue(o.items().isEmpty());
    assertTrue(phone.server.isEmpty());
  }

  // ------------------------------------------------------------------------------------------ a narrowing, both ways

  @Test public void aNarrowingGoesBothWaysAtTheSameMoment () {
    Outbox o = phone.open();
    o.add(write("stop.all", "stop"));
    assertEquals("neither way waits for the other", Arrays.asList("server stop", "page ask.example"), phone.log);
    Outbox.Narrowing n = o.narrowings().get(0);
    assertTrue(n.notSentYet());
    assertEquals("stop.all line", n.shown);
    phone.pageSays("{}", null);
    assertEquals(Outbox.Way.CONFIRMED, n.page());
    assertEquals(Outbox.Way.WAITING, n.server());
    assertFalse("the page has it", n.notSentYet());
    assertTrue("the server still has to get it", o.waiting("stop"));
    phone.serverSays("{}", null);
    assertEquals(Outbox.Way.CONFIRMED, n.server());
    assertTrue(phone.moved >= 2);
    // shown a while, then gone
    phone.pass(Outbox.SHOWN_MS + 1);
    assertTrue(o.narrowings().isEmpty());
  }

  @Test public void aDeadServerDoesNotHoldItBack () {
    Outbox o = phone.open();
    o.add(write("asker.revoke", "pe_1"));
    for (int i = 0; i < 3; i++) {
      phone.serverSays(null, null);
      phone.pass(Outbox.LAST_RETRY_MS);
    }
    assertEquals("the page was asked once and has not answered", 1, phone.page.size());
    phone.pageSays(null, status(503));     // a server that is starting has refused nothing
    assertEquals(Outbox.Way.WAITING, o.narrowings().get(0).page());
    phone.pass(Outbox.LAST_RETRY_MS);
    phone.pageSays(null, status(429));
    phone.pass(Outbox.LAST_RETRY_MS);
    phone.pageSays("{}", null);
    assertEquals(Outbox.Way.CONFIRMED, o.narrowings().get(0).page());
    phone.pass(Outbox.LAST_RETRY_MS * 3);
    assertTrue("confirmed once is enough", phone.page.isEmpty());
  }

  @Test public void aPageThatRefusesLeavesItToTheServer () {
    Outbox o = phone.open();
    o.add(write("stop.all", "stop"));
    phone.pageSays(null, status(403));
    Outbox.Narrowing n = o.narrowings().get(0);
    assertEquals(Outbox.Way.REFUSED, n.page());
    assertTrue("the server may still take it", n.notSentYet());
    phone.serverSays(null, GatewayError.of(422, "{\"error\": \"no\", \"code\": \"bad\"}"));
    assertFalse("over: both refused", n.notSentYet());
    assertEquals(Outbox.Way.REFUSED, n.server());
  }

  /** The server fails on one change each time: after three tries that is said, the rest keep their order, and he can let it go. */
  @Test public void aChangeTheServerAlwaysFailsOnIsSaidAndCanBeLetGo () {
    Outbox o = phone.open();
    Circles.Write bad = write("circle.name", "c1"), next = write("person.name", "p1");
    o.add(bad);
    o.add(next);
    for (int i = 1; i <= 3; i++) {
      assertFalse("after " + (i - 1), o.failing(bad));
      int moved = phone.moved;
      phone.serverSays(null, status(500));
      assertTrue("nothing overtakes it", phone.server.isEmpty());
      if (i == 3) assertTrue("the page is told", phone.moved > moved);
      if (i < 3) phone.pass(Outbox.LAST_RETRY_MS);
    }
    assertTrue(o.failing(bad));
    assertFalse(o.failing(next));
    assertEquals("both are shown", Arrays.asList(bad, next), o.held());
    // Stop all goes past it at once
    o.add(write("stop.all", "stop"));
    assertEquals("stop", phone.serverGot().about);
    phone.serverSays("{}", null);
    assertTrue(o.discard(bad));
    assertFalse(o.failing(bad));
    assertEquals("p1", phone.serverGot().about);
    phone.serverSays("{}", null);
    assertTrue(o.items().isEmpty());
  }

  @Test public void noNetworkIsNotTheServerFailing () {
    Outbox o = phone.open();
    Circles.Write w = write("circle.name", "c1");
    o.add(w);
    for (int i = 0; i < 5; i++) {
      phone.serverSays(null, NO_NETWORK);
      phone.pass(Outbox.LAST_RETRY_MS);
    }
    assertFalse(o.failing(w));
  }

  /**
   * Both posts of a device's removal leave at once. When the chain has it before the asker page's copy comes, the page
   * no longer knows the key and refuses (400): the device is out, so the post is over, and nothing is said.
   */
  @Test public void aPageThatNoLongerKnowsTheRemovedDeviceIsDone () {
    for (boolean pageFirst : new boolean[] {false, true}) {
      phone = new Phone();
      Outbox o = phone.open();
      Outbox.Narrowing n = o.direct(null, body("approver.revoke", null), "approver.revoke line", "k1");
      GatewayError unknown = GatewayError.of(400, "{\"error\": \"refused\"}");
      if (pageFirst) phone.pageSays(null, unknown);
      o.atOnce(n, true, null);
      if (!pageFirst) phone.pageSays(null, unknown);
      assertEquals(Collections.singletonList(n), o.narrowings());
      assertEquals(Outbox.Way.CONFIRMED, n.server());
      assertFalse("nothing to wait for", n.notSentYet());
      assertFalse("and nothing to warn of", n.serverRefused());
      phone.pass(Outbox.LAST_RETRY_MS * 3);
      o.wake();
      assertTrue("never posted there again", phone.page.isEmpty());
      phone.pass(Outbox.SHOWN_MS + 1);
      o.wake();
      assertTrue("gone with the others", o.narrowings().isEmpty());
    }
  }

  /** A stop the page took holds there even when the server refuses it: it is kept, across a restart, until a lift names it. */
  @Test public void aStopThePageTookIsKept () {
    Outbox o = phone.open();
    assertFalse(o.stopping());
    Map<String, Object> leaf = Proto.changeLeaf("release", "stop.all", "stop", 7, DemoCircles.m("on", true));
    String hash = Proto.hex(Proto.leafHash(leaf));
    Map<String, Object> signed = DemoCircles.m("env", DemoCircles.m("op", "stop.all"), "leaves", Collections.singletonList(DemoCircles.m("leaf", leaf, "index", 0L, "path", Collections.emptyList())), "sig", "c2ln");
    o.add(new Circles.Write("POST", Circles.CHANGES, Circles.body(signed, null), "stop", "Stop all release"));
    assertTrue("nothing to lift yet", o.stopping());
    assertTrue(o.pageStops().isEmpty());
    phone.pageSays("{}", null);
    assertEquals(Collections.singleton(hash), o.pageStops());
    phone.serverSays(null, GatewayError.of(422, "{\"error\": \"x\", \"code\": \"refused\"}"));
    assertFalse("the server is done with it", o.stopping());
    assertEquals(Collections.singleton(hash), phone.open().pageStops());
    o.add(write("asker.revoke", "dana"));
    phone.pageSays("{}", null);
    assertEquals("no other narrowing is a stop", Collections.singleton(hash), o.pageStops());
  }

  private static Circles.Write stop (long version) {
    Map<String, Object> leaf = Proto.changeLeaf("release", "stop.all", "stop", version, DemoCircles.m("on", true));
    return new Circles.Write("POST", Circles.CHANGES, Circles.body(DemoCircles.m("env", DemoCircles.m("op", "stop.all"), "leaves",
      Collections.singletonList(DemoCircles.m("leaf", leaf, "index", 0L, "path", Collections.emptyList())), "sig", "c2ln" + version), null), "stop", "Stop all release");
  }

  /** Several stops are one row, the newest's, and none once both ways have it; Done on it means the earlier ones too. */
  @Test public void severalStopsAreOneRow () {
    Outbox o = phone.open();
    o.add(write("asker.revoke", "dana"));
    o.add(stop(7));
    o.add(stop(8));
    List<Outbox.Narrowing> rows = o.rows(null);
    assertEquals(2, rows.size());
    assertEquals("the others stay", "asker.revoke line", rows.get(0).shown);
    assertSame("the newest", o.narrowings().get(2), rows.get(1));
    for (int i = 0; i < 3; i++) phone.pageSays("{}", null);
    phone.serverSays("{}", null);
    phone.serverSays("{}", null);
    assertEquals("the server has only the first", 2, o.rows(null).size());
    phone.serverSays("{}", null);
    assertEquals("both ways have it", Collections.singletonList("asker.revoke line"), o.rows(null).stream().map(n -> n.shown).collect(java.util.stream.Collectors.toList()));

    Phone one = new Phone();
    o = one.open();
    o.add(stop(7));
    one.serverSays("{}", null);
    assertEquals("the asker page does not have it yet", 1, o.rows(null).size());
    one.pageSays("{}", null);
    assertTrue(o.rows(null).isEmpty());

    GatewayError no = GatewayError.of(422, "{\"error\": \"x\", \"code\": \"refused\"}");
    Phone other = new Phone();
    o = other.open();
    for (long v = 7; v < 10; v++) o.add(stop(v));
    for (int i = 0; i < 3; i++) other.pageSays("{}", null);
    other.serverSays(null, no);
    other.serverSays(null, no);
    o.dismiss(o.narrowings().get(1));
    assertEquals("the one still on its way is not put away", 1, o.narrowings().size());
    assertTrue(o.rows(null).isEmpty() || o.rows(null).get(0) == o.narrowings().get(0));
    other.serverSays(null, no);
    o.add(write("asker.revoke", "dana"));
    other.pageSays("{}", null);
    other.serverSays(null, no);
    o.dismiss(o.narrowings().get(1));
    assertEquals("Done on another row leaves the stop's", 1, o.rows(null).size());
  }

  @Test public void itSurvivesTheAppBeingKilledAndGoesOutWithoutATap () {
    Outbox o = phone.open();
    o.add(write("stop.all", "stop"));
    phone.server.clear();
    phone.page.clear();
    phone.timers.clear();
    phone.log.clear();
    Outbox next = phone.open();
    assertTrue(next.narrowings().get(0).notSentYet());
    next.wake();
    assertEquals(Arrays.asList("server stop", "page ask.example"), phone.log);
  }

  @Test public void itPassesAWriteThatWaitsForANewSignature () {
    Outbox o = phone.open();
    o.add(write("settings.set", "s1"));
    phone.asksNow = false;
    phone.serverSays(null, HEADS);
    o.add(write("owner.name", "s2"));
    assertTrue("another change waits its turn", phone.server.isEmpty());
    o.add(write("stop.all", "stop"));
    assertEquals("stop", phone.serverGot().about);
    phone.serverSays("{}", null);
    assertEquals(2, o.items().size());
  }

  @Test public void withoutAHostItSaysSoAndGoesOnceItIsKnown () {
    phone.hosts = Collections.emptyList();
    Outbox o = phone.open();
    assertTrue(o.noHost());
    o.add(write("stop.all", "stop"));
    assertEquals(Collections.singletonList("server stop"), phone.log);
    assertEquals(Outbox.Way.WAITING, o.narrowings().get(0).page());
    phone.hosts = Collections.singletonList("ask.example");
    o.wake();
    assertEquals(1, phone.page.size());
  }

  /**
   * The gateway's answers are signed by nothing: a host it names later goes after the first one learned, never in its
   * place. Every narrowing goes to each of them; only the first one says the page has it (a hijacked gateway's own host
   * would say so of a stop that never reached the page): the server's refusal is not said over it, and no answer is held
   * back for a stop only that host has.
   */
  @Test public void onlyTheFirstHostSaysThePageHasIt () {
    phone.hosts = Arrays.asList("ask.example", "later.example");
    Outbox o = phone.open();
    o.add(stop(7));
    assertEquals("each host at once", Arrays.asList("ask.example", "later.example"), phone.pagedTo());
    Outbox.Narrowing n = o.narrowings().get(0);
    phone.pageSays("later.example", "{}", null);
    assertEquals("a later host cannot say it", Outbox.Way.WAITING, n.page());
    assertTrue(n.notSentYet());
    assertTrue("nor that a stop holds there", o.pageStops().isEmpty());
    phone.pass(Outbox.LAST_RETRY_MS * 2);
    assertEquals("a host that took it gets it once", Collections.singletonList("ask.example"), phone.pagedTo());
    phone.serverSays(null, GatewayError.of(422, "{\"error\": \"x\", \"code\": \"refused\"}"));
    assertFalse("not said refused while the first one may take it", n.serverRefused());
    assertTrue(n.notSentYet());
    phone.pageSays("ask.example", null, status(403));
    assertEquals("the first one refused", Outbox.Way.REFUSED, n.page());
    assertTrue(n.serverRefused());
    assertTrue(o.pageStops().isEmpty());

    phone = new Phone();
    phone.hosts = Arrays.asList("ask.example", "later.example");
    o = phone.open();
    o.add(stop(7));
    n = o.narrowings().get(0);
    phone.pageSays("later.example", null, status(403));
    assertEquals("nor can it refuse it", Outbox.Way.WAITING, n.page());
    assertTrue(o.pageStops().isEmpty());
    phone.pageSays("ask.example", "{}", null);
    assertEquals(Outbox.Way.CONFIRMED, n.page());
    assertEquals("the first one's stop holds there", Collections.singleton(n.stop()), o.pageStops());
    phone.pass(Outbox.LAST_RETRY_MS * 2);
    assertTrue("a refusal is an answer: not asked again", phone.page.isEmpty());
  }

  /** The page has an earlier signature of the change: refusing the new one does not take that back. */
  @Test public void aPageThatHasTheChangeKeepsIt () {
    Outbox o = phone.open();
    Outbox.Narrowing n = o.direct(null, body("approver.revoke", null), "Pixel: Remove device", "k1");
    phone.pageSays("{}", null);
    o.direct(n, body("approver.revoke", "again"), "Pixel: Remove device", "k1");
    phone.pageSays(null, status(409));
    assertEquals(Outbox.Way.CONFIRMED, n.page());
  }

  /** Only desk-gate's own answer says the page took it: a parked domain or a sign-in page answers 200 too. */
  @Test public void onlyDeskGatesOwnAnswerConfirms () {
    assertTrue(Outbox.took(202, "{\"applied\": 1}"));
    assertTrue(Outbox.took(202, "{\"applied\": 3000000000}"));
    for (Object[] a : new Object[][] {{200, "{\"applied\": 1}"}, {201, "{\"applied\": 1}"}, {204, null}, {202, "{\"applied\": 0}"},
      {202, "{}"}, {202, "{\"applied\": \"1\"}"}, {202, "{\"applied\": true}"}, {202, "{\"applied\": -1}"}, {202, "{\"applied\": 1.5}"}, {202, "<html>"}, {202, ""}, {202, null}})
      assertFalse(java.util.Arrays.toString(a), Outbox.took((Integer) a[0], (String) a[1]));
  }

  /** A later host that does not answer is tried again on its own, and a host learned after the narrowing gets it too. */
  @Test public void everyKnownHostGetsItUntilItAnswers () {
    phone.hosts = Arrays.asList("ask.example", "later.example");
    Outbox o = phone.open();
    o.add(write("asker.revoke", "dana"));
    phone.pageSays("ask.example", "{}", null);
    phone.serverSays("{}", null);
    phone.pageSays("later.example", null, status(503));
    phone.pass(Outbox.LAST_RETRY_MS);
    assertEquals("only the one that has not got it", Collections.singletonList("later.example"), phone.pagedTo());
    phone.pass(Outbox.SHOWN_MS + 1);
    assertEquals("kept while a host still has to get it", 1, o.narrowings().size());
    // the app is closed: the next one knows which host has it
    phone.page.clear();
    phone.timers.clear();
    phone.hosts = Arrays.asList("ask.example", "later.example", "third.example");
    o = phone.open();
    o.wake();
    assertEquals(Arrays.asList("later.example", "third.example"), phone.pagedTo());
    phone.pageSays("later.example", "{}", null);
    phone.pageSays("third.example", "{}", null);
    phone.pass(Outbox.LAST_RETRY_MS * 2);
    assertTrue(phone.page.isEmpty());
    assertEquals(Outbox.Way.CONFIRMED, o.narrowings().get(0).page());
    phone.pass(Outbox.SHOWN_MS + 1);
    o.wake();
    assertTrue("over once every host has it", o.narrowings().isEmpty());
  }

  /** Signed again: the new envelope goes to every host, those that took the first one too. */
  @Test public void aNarrowingSignedAgainGoesToEveryHost () {
    phone.hosts = Arrays.asList("ask.example", "later.example");
    Outbox o = phone.open();
    Outbox.Narrowing n = o.direct(null, body("approver.revoke", null), "Pixel: Remove device", "k1");
    phone.pageSays("later.example", "{}", null);
    phone.pageSays("ask.example", null, status(403));
    String again = body("approver.revoke", "again");
    o.direct(n, again, "Pixel: Remove device", "k1");
    assertEquals(Arrays.asList("ask.example", "later.example"), phone.pagedTo());
    assertEquals(again, phone.page.get(1)[0]);
    phone.pageSays("later.example", "{}", null);
    // the app is closed: the next one knows which host has the new one
    phone.page.clear();
    phone.timers.clear();
    phone.open().wake();
    assertEquals(Collections.singletonList("ask.example"), phone.pagedTo());
  }

  @Test public void onlyWhatNarrowsGoesToThePage () {
    Outbox o = phone.open();
    for (String op : new String[] {"settings.set", "lift.stop", "policy.set", "asker.invite", "asks.decide1"}) o.add(write(op, op));
    o.add(new Circles.Write("POST", "/x", body("auto_switch.set", true), "on", "on"));
    o.add(new Circles.Write("POST", "/x", null, "deny", ""));
    assertTrue(phone.page.isEmpty());
    for (String op : new String[] {"asker.revoke", "stop.all", "asks.undo"}) o.add(write(op, op));
    o.add(new Circles.Write("POST", "/x", body("auto_switch.set", false), "off", "off"));
    assertEquals(4, phone.page.size());
    assertEquals(4, o.narrowings().size());
  }

  /** Removing an approver is sent at once by the screen itself; its direct way is this one's. */
  @Test public void aRemovedApproverGoesStraightToThePageToo () {
    Outbox o = phone.open();
    Outbox.Narrowing n = o.direct(null, body("approver.revoke", null), "Pixel: Remove device", "k1");
    assertEquals(Collections.singletonList("page ask.example"), phone.log);
    phone.pageSays(null, null);
    o.atOnce(n, false, status(403));
    assertEquals(Outbox.Way.REFUSED, n.server());
    assertTrue("the server refused, the page still gets it", n.notSentYet());
    assertFalse("said once the page has answered", n.serverRefused());
    phone.pass(Outbox.LAST_RETRY_MS);
    phone.pageSays("{}", null);
    assertEquals(Outbox.Way.CONFIRMED, n.page());
    assertTrue(n.serverRefused());
    // no answer, a server in trouble, a sign-in that ended: it refused nothing
    for (GatewayError e : new GatewayError[] {null, status(0), status(500), status(401), status(429)}) {
      o.atOnce(n, false, e);
      assertEquals(Outbox.Way.UNKNOWN, n.server());
      assertFalse(n.serverRefused());
    }
    o.direct(n, body("approver.revoke", null), "Pixel: Remove device", "k1");
    assertEquals("signed again, it is asked again", Outbox.Way.WAITING, n.server());
    // killed before the server answered: not known, so never said to be there
    Phone other = phone = new Phone();
    other.open().direct(null, body("approver.revoke", null), "Pixel: Remove device", "k1");
    Outbox.Narrowing kept = other.open().narrowings().get(0);
    assertEquals(Outbox.Way.UNKNOWN, kept.server());
    assertTrue(kept.notSentYet());
  }

  // ------------------------------------------------------------------------------------------ a server in trouble

  /** A signed decision as desk-core takes it, signed at [ts]. */
  static Circles.Write decision (String about, long ts) {
    return new Circles.Write("POST", Circles.DECISIONS, "{\"env\": {\"op\": \"asks.decide1\", \"ts\": " + ts + "}, \"leaves\": [], \"sig\": \"" + about + "\"}", about, about + " line");
  }

  /** Whatever is not a refusal leaves the write where it is, on disk, and it goes out when the server is well again. */
  @Test public void onlyARefusalEndsAWrite () {
    for (int code : new int[] {0, 301, 408, 429, 500, 502, 503, 504, 520, 524, 530}) for (boolean stop : new boolean[] {true, false}) {
      phone = new Phone();
      phone.hosts = Collections.emptyList(); // no asker host known: the server is the only way
      Outbox o = phone.open();
      Circles.Write w = stop ? write("stop.all", "w") : decision("w", phone.now);
      o.add(w);
      phone.serverSays(null, status(code));
      assertTrue(code + " keeps it", phone.file.contains(w.idem));
      assertFalse(phone.log.contains("refused w null"));
      if (stop) assertTrue("and it is not sent yet", o.narrowings().get(0).notSentYet());
      // the app is closed in between
      phone.timers.clear();
      o = phone.open();
      o.wake();
      assertEquals(code + ": the same write, the same key", w.idem, phone.serverGot().idem);
      phone.serverSays(null, status(code));
      phone.pass(Outbox.LAST_RETRY_MS);
      phone.serverSays("{}", null);
      assertEquals("sent w", phone.log.get(phone.log.size() - 1));
      assertTrue(o.items().isEmpty());
    }
    for (int code : new int[] {400, 403, 404, 409, 410, 413, 422}) {
      phone = new Phone();
      Outbox o = phone.open();
      o.add(write("stop.all", "w"));
      phone.serverSays(null, status(code));
      assertTrue(code + " ends it", o.items().isEmpty());
      assertEquals(Outbox.Way.REFUSED, o.narrowings().get(0).server());
      phone.pageSays(null, status(code));
      assertFalse(code + " ends the direct way too", o.narrowings().get(0).notSentYet());
    }
    assertFalse("the first try is still running there", Circles.refuses(new GatewayError(409, "idempotency_in_progress", "idempotency_in_progress")));
  }

  /**
   * A 401 ends his sign-in, not what he signed: it stays, "not sent yet", the server is asked again only under another
   * sign-in, however long that takes and whatever else happens, and then everything goes in the order it was signed.
   */
  @Test public void anEndedSignInKeepsWhatWaits () {
    for (boolean stop : new boolean[] {true, false}) for (boolean closed : new boolean[] {true, false}) {
      phone = new Phone();
      phone.hosts = Collections.emptyList();
      Outbox o = phone.open();
      Circles.Write w = stop ? write("stop.all", "w") : decision("w", phone.now);
      o.add(w);
      o.add(write("settings.set", "s1"));
      phone.serverSays(null, status(401));
      assertTrue(phone.server.isEmpty());
      assertTrue("kept on disk", phone.file.contains(w.idem));
      if (stop) assertTrue(o.narrowings().get(0).notSentYet());
      // the same sign-in is not tried again: not by time, by coming back, by the network or by another change
      phone.pass(Outbox.LAST_RETRY_MS * 3);
      o.wake();
      o.add(write("owner.name", "s2"));
      phone.login = null;
      o.wake();
      phone.pass(Outbox.LAST_RETRY_MS * 3);
      assertTrue(phone.server.isEmpty());
      if (closed) {
        phone.timers.clear();
        o = phone.open();
        o.wake();
        assertTrue("opened signed out", phone.server.isEmpty());
      }
      phone.login = "second";
      o.wake();
      assertEquals("the same write, the same key", w.idem, phone.serverGot().idem);
      phone.serverSays("{}", null);
      phone.serverSays("{}", null);
      phone.serverSays("{}", null);
      assertEquals(Arrays.asList("sent w", "sent s1", "sent s2"), sent());
      assertTrue(o.items().isEmpty());
    }
  }

  /** The app's engine answers "not signed in" while it starts: the same sign-in, once published, sends what waits. */
  @Test public void aPublishedSignInIsAskedAgain () {
    Outbox o = phone.open();
    o.add(write("stop.all", "stop"));
    phone.serverSays(null, status(401));
    o.wake();
    assertTrue(phone.server.isEmpty());
    o.signedIn();
    assertEquals("stop", phone.serverGot().about);
  }

  private static Circles.Write auto (boolean on, String circle) {
    return new Circles.Write("POST", "/x", body("auto_switch.set", on).replace("\"obj\":\"auto_switch.set\"", "\"obj\":\"auto:" + circle + "\""), (on ? "on " : "off ") + circle, (on ? "on " : "off ") + circle);
  }

  private static List<String> shown (List<Outbox.Ended> ended) {
    List<String> out = new ArrayList<>();
    for (Outbox.Ended e : ended) out.add(e.shown);
    return out;
  }

  /**
   * On, then off, before the server took either: off is his last word. Both name the version the log had, so a server
   * that took the "on" would refuse the "off": the "on" ends here and never goes, whatever it waited for. It is said
   * only when it may have reached the server, and until the server has answered the "off".
   */
  @Test public void whatHeTakesBackIsNeverSent () {
    for (String why : new String[] {"failing", "no answer", "no network", "a new signature", "its turn", "a sign-in"}) for (boolean closed : new boolean[] {true, false}) {
      phone = new Phone();
      Outbox o = phone.open();
      if (why.equals("its turn")) o.add(write("settings.set", "s1"));
      Circles.Write on = auto(true, "close"), other = auto(true, "work");
      o.add(on);
      o.add(other);
      boolean may = why.equals("failing") || why.equals("no answer");
      phone.serverSays(null, why.equals("a new signature") ? HEADS : why.equals("no answer") ? null : why.equals("a sign-in") ? status(401)
        : why.equals("no network") ? NO_NETWORK : status(500));
      if (closed) {
        phone.timers.clear();
        o = phone.open();
      }
      o.add(auto(false, "close"));
      assertFalse(why + ": off the disk", phone.file.contains(on.idem));
      List<String> said = may ? Collections.singletonList("on close") : Collections.emptyList();
      assertEquals(why, said, shown(o.ended()));
      if (closed) {
        phone.timers.clear();
        phone.server.clear();
        phone.page.clear();
        o = phone.open();
        assertEquals(why, said, shown(o.ended()));
      }
      phone.now += 2 * Outbox.SHOWN_MS;
      assertEquals("as long as the off is not answered", said, shown(o.ended()));
      for (Outbox.Ended e : o.ended()) assertFalse(e.expired);
      phone.log.clear();
      if (why.equals("a sign-in")) phone.login = "second";
      for (int i = 0; i < 6; i++) {
        o.wake();
        while (!phone.server.isEmpty()) phone.serverSays("{}", null);
        phone.pass(Outbox.LAST_RETRY_MS);
      }
      assertFalse(why + ": " + phone.log, phone.log.contains("server on close"));
      assertTrue(why + ": " + phone.log, phone.log.contains("sent off close"));
      assertTrue("another circle's is its own: " + phone.log, phone.log.contains("sent on work"));
      assertTrue(why + ": the off says it all now", o.ended().isEmpty());
    }
  }

  /** Only a write that never left the phone, or was turned away unread, is surely not there. */
  @Test public void aLostAnswerMayBeAnArrival () {
    for (GatewayError e : new GatewayError[] {NO_NETWORK, new GatewayError(0, "Failed to connect to /192.0.2.1:443", ""), status(401), status(429)}) assertTrue(e.message, Circles.notReached(e));
    for (GatewayError e : new GatewayError[] {null, new GatewayError(0, "Network error: timeout", ""), status(500)}) assertFalse(String.valueOf(e), Circles.notReached(e));
  }

  /** What a later off says better goes when that is answered, and by no clock: also one a screen has shown already. */
  @Test public void whatTheOffSaysGoesWithItsAnswerOnly () throws Exception {
    Outbox o = phone.open();
    o.add(auto(true, "close"));
    phone.serverSays(null, status(500));
    o.add(auto(false, "close"));
    JSONObject file = new JSONObject(phone.file);
    file.getJSONArray("ended").getJSONObject(0).put("seenAt", phone.now);
    phone.file = file.toString();
    o = phone.open();
    phone.now += 2 * Outbox.SHOWN_MS;
    assertEquals(Collections.singletonList("on close"), shown(o.ended()));
  }

  /** Tried twice: the first may have reached the server, whatever the second says. */
  @Test public void anEarlierTryMayHaveReachedIt () {
    Outbox o = phone.open();
    o.add(auto(true, "close"));
    phone.serverSays(null, status(500));
    o.wake();
    phone.serverSays(null, NO_NETWORK);
    o.add(auto(false, "close"));
    assertEquals(Collections.singletonList("on close"), shown(o.ended()));
  }

  /** The end of a suspension, then suspended again: the same, and the server alone is told. */
  @Test public void aSuspensionTakesItsEndBack () {
    Outbox o = phone.open();
    o.add(new Circles.Write("POST", "/x", body("asker.suspend", false), "lift", "lift"));
    phone.serverSays(null, status(500));
    Circles.Write s = new Circles.Write("POST", "/x", body("asker.suspend", true), "suspend", "suspend");
    assertTrue(s.takesAway());
    assertFalse("desk-gate's direct path does not take it", s.narrows());
    o.add(s);
    assertEquals(Collections.singletonList("lift"), shown(o.ended()));
    assertEquals("suspend", phone.serverGot().about);
    assertTrue(phone.page.isEmpty());
    phone.serverSays(null, status(500));
    // and the other way round nothing ends: lifting it is not his to lose, the server decides in order
    o.add(new Circles.Write("POST", "/x", body("asker.suspend", false), "again", "again"));
    assertEquals(1, o.ended().size());
    assertEquals(2, o.items().size());
  }

  /** The "on" was on its way when he took it back: it is not sent again, and said to be unsent unless it was taken. */
  @Test public void whatWasOnItsWayIsNotSentAgain () {
    for (GatewayError e : new GatewayError[] {status(500), NO_NETWORK, status(403), null}) {
      String json = e == null ? "{}" : null;
      phone = new Phone();
      Outbox o = phone.open();
      o.add(auto(true, "close"));
      o.add(auto(false, "close"));
      assertEquals(Collections.singletonList("on close"), shown(o.ended()));
      phone.serverSays(json, e);
      assertEquals("taken, refused, or never there: nothing to say", e != null && e.status == 500 ? 1 : 0, o.ended().size());
      assertEquals(json != null, phone.log.contains("sent on close"));
      assertFalse("he took it back: its refusal is not his to read", phone.log.toString().contains("refused on close"));
      assertEquals("off close", phone.serverGot().about);
      phone.serverSays("{}", null);
      phone.pass(Outbox.LAST_RETRY_MS);
      o.wake();
      assertTrue(phone.server.isEmpty());
      assertEquals(1, Collections.frequency(phone.log, "server on close"));
    }
  }

  /** A request that hangs holds a narrowing for a few seconds only; nothing is sent twice meanwhile, and the rest waits. */
  @Test public void aHangingWriteHoldsANarrowingForSecondsOnly () {
    Outbox o = phone.open();
    o.add(write("settings.set", "s1"));
    o.add(write("owner.name", "s2"));
    o.add(write("stop.all", "stop"));
    phone.pass(Outbox.HANG_MS - 1);
    assertEquals(1, phone.server.size());
    phone.pass(1);
    assertEquals(Arrays.asList("server s1", "page ask.example", "server stop"), phone.log);
    o.wake();
    assertEquals("s1 is still on its way", 2, phone.server.size());
    Object[] hanging = phone.server.remove(0);
    phone.serverSays("{}", null);
    assertTrue("s2 waits for s1", phone.server.isEmpty());
    ((Outbox.Reply) hanging[1]).done("{}", null);
    assertEquals(Arrays.asList("sent stop", "sent s1"), sent());
    assertEquals("s2", phone.serverGot().about);
  }

  private List<String> sent () {
    List<String> out = new ArrayList<>();
    for (String l : phone.log) if (l.startsWith("sent ")) out.add(l);
    return out;
  }

  /** The 401 of the old sign-in comes after the new one: the new one is tried at once. */
  @Test public void aLate401DoesNotHoldTheNewSignIn () {
    Outbox o = phone.open();
    o.add(write("stop.all", "stop"));
    phone.login = "second";
    phone.serverSays(null, status(401));
    assertEquals("stop", phone.serverGot().about);
    phone.serverSays(null, status(401));
    assertTrue("and turned away too, it waits", phone.server.isEmpty());
    assertTrue(o.narrowings().get(0).notSentYet());
  }

  /** The asker page knows no sign-in: a 401 there is a failed try, and it goes on while he is signed out. */
  @Test public void a401FromThePageIsOnlyAFailedTry () {
    for (boolean closed : new boolean[] {true, false}) {
      phone = new Phone();
      Outbox o = phone.open();
      o.add(write("stop.all", "stop"));
      phone.serverSays(null, status(401));
      phone.login = null;
      phone.pageSays(null, status(401));
      assertEquals(Outbox.Way.WAITING, o.narrowings().get(0).page());
      if (closed) {
        phone.timers.clear();
        o = phone.open();
        o.wake();
      } else phone.pass(Outbox.LAST_RETRY_MS);
      phone.pageSays("{}", null);
      assertEquals(Outbox.Way.CONFIRMED, o.narrowings().get(0).page());
      assertEquals("his server has still to get it", 1, o.items().size());
    }
  }

  /** One the server fails on every time: a narrowing behind it goes at once, both ways; the others keep their order. */
  @Test public void aWriteTheServerFailsOnHoldsNoNarrowing () {
    Outbox o = phone.open();
    o.add(write("settings.set", "s1"));
    o.add(write("owner.name", "s2"));
    o.add(write("stop.all", "stop"));
    assertEquals("the direct way waits for nothing", 1, phone.page.size());
    phone.serverSays(null, status(500));
    assertEquals("at once, with no wait", "stop", phone.serverGot().about);
    phone.serverSays("{}", null);
    assertTrue("s2 keeps its place behind s1", phone.server.isEmpty());
    for (int i = 0; i < 3; i++) {
      phone.pass(Outbox.LAST_RETRY_MS);
      assertEquals(1, phone.server.size());
      assertEquals("s1", phone.serverGot().about);
      phone.serverSays(null, status(500));
    }
    phone.pass(Outbox.LAST_RETRY_MS);
    phone.serverSays("{}", null);
    assertEquals("s2", phone.serverGot().about);
    phone.serverSays("{}", null);
    assertTrue(o.items().isEmpty());
  }

  /** A network that is not there is not asked again for the next one; the oldest goes first when it is back. */
  @Test public void withNoNetworkTheOrderStays () {
    Outbox o = phone.open();
    o.add(write("settings.set", "s1"));
    o.add(write("stop.all", "stop"));
    phone.serverSays(null, status(0));
    assertTrue(phone.server.isEmpty());
    o.wake();
    assertEquals("s1", phone.serverGot().about);
  }

  /** A decision is good for 24 hours: after them it ends by itself, and says what was not sent until he has seen it. */
  @Test public void aDecisionEndsAfterItsDay () {
    long day = 24 * 3600_000L;
    Outbox o = phone.open();
    o.add(decision("ak_1", phone.now));
    o.add(new Circles.Write("POST", "/x", decision("s1", phone.now).body.replace("asks.decide1", "settings.set"), "s1", "s1 line"));
    phone.serverSays(null, status(500));
    phone.timers.clear();
    phone.now += day - 1;
    o.wake();
    assertTrue(o.waiting("ak_1"));
    assertTrue(o.ended().isEmpty());
    phone.serverSays(null, status(500));
    int moved = phone.moved;
    phone.pass(Outbox.FIRST_RETRY_MS);
    assertFalse("its card is his to decide again", o.waiting("ak_1"));
    assertTrue("the screen hears it", phone.moved > moved);
    assertEquals("what was behind it goes", "s1", phone.serverGot().about);
    // not seen yet: it is said however much later, and after a restart
    phone.timers.clear();
    phone.now += 3 * day;
    o = phone.open();
    assertEquals("ak_1 line", o.ended().get(0).shown);
    assertTrue(o.ended().get(0).expired);
    assertEquals("a change has no such end", "s1", o.items().get(0).about);
    phone.now += Outbox.SHOWN_MS;
    assertEquals(1, o.ended().size());
    phone.now += 1;
    assertTrue("seen, then gone", o.ended().isEmpty());
    assertTrue(phone.open().ended().isEmpty());
  }

  /** A batch has the same day; one on its way to the server as its day ends is the server's to answer. */
  @Test public void aBatchHasTheSameDayAndOneBeingSentIsNotUnsent () {
    long day = 24 * 3600_000L;
    Outbox o = phone.open();
    o.add(decision("ak_1", phone.now));
    o.add(new Circles.Write("POST", Circles.DECISIONS, decision("ak_2,ak_3", phone.now).body.replace("asks.decide1", "asks.decide"), "ak_2,ak_3", "batch line"));
    phone.now += day;
    List<Outbox.Ended> ended = o.ended();
    assertEquals(1, ended.size());
    assertEquals("batch line", ended.get(0).shown);
    assertTrue("still on its way", o.waiting("ak_1"));
    phone.serverSays("{}", null);
    assertTrue(phone.log.contains("sent ak_1"));
    assertEquals("only the batch was not sent", 1, o.ended().size());
  }

  // ------------------------------------------------------------------------------------------ signed again

  @Test public void aWriteRefusedAtOldHeadsIsAskedForOnceAndSentAgain () {
    Outbox o = phone.open();
    Circles.Write w = write("settings.set", "s1");
    o.add(w);
    phone.serverSays(null, HEADS);
    assertEquals(Arrays.asList("server s1", "resign s1"), phone.log);
    Circles.Write waiting = o.items().get(0);
    assertEquals("the heads the server named are kept", "a", waiting.resignAt.get("approvers"));
    o.wake();
    phone.pass(Outbox.LAST_RETRY_MS);
    assertEquals("asked once", 2, phone.log.size());
    o.putOff(waiting);
    o.wake();
    assertEquals("and again when he put it off and came back", 3, phone.log.size());
    // across a restart
    phone.timers.clear();
    o = phone.open();
    o.wake();
    assertEquals(4, phone.log.size());
    String again = body("settings.set", true);
    o.resigned(o.items().get(0), again);
    assertEquals(again, phone.serverGot().body);
    assertNotEquals("a new envelope, a new key", w.idem, phone.serverGot().idem);
    phone.serverSays(null, HEADS);
    assertEquals("its one retry is spent", "refused s1 heads", phone.log.get(phone.log.size() - 1));
    assertTrue(o.items().isEmpty());
  }

  /** Put off, it is asked for again when he comes back: not because another write is tried again. */
  @Test public void oneHePutOffIsNotAskedForByAnothersRetry () {
    Outbox o = phone.open();
    o.add(write("settings.set", "s1"));
    phone.serverSays(null, HEADS);
    o.putOff(o.items().get(0));
    o.add(write("stop.all", "stop"));
    for (int i = 0; i < 5; i++) {
      phone.serverSays(null, status(500));
      phone.pass(Outbox.LAST_RETRY_MS);
    }
    assertEquals(1, Collections.frequency(phone.log, "resign s1"));
    o.wake();
    assertEquals(2, Collections.frequency(phone.log, "resign s1"));
    o.wake();
    assertEquals("asked, and not answered yet", 2, Collections.frequency(phone.log, "resign s1"));
  }

  @Test public void nobodyToAskIsNotAskedAndIsTriedLater () {
    phone.asksNow = false;
    Outbox o = phone.open();
    o.add(write("settings.set", "s1"));
    phone.serverSays(null, HEADS);
    phone.asksNow = true;
    o.wake();
    assertEquals(Arrays.asList("server s1", "resign s1", "resign s1"), phone.log);
  }

  /** A narrowing signed again: the page gets the new envelope too, even if it has not answered the first. */
  @Test public void aNarrowingSignedAgainGoesBothWaysAgain () {
    Outbox o = phone.open();
    o.add(write("stop.all", "stop"));
    phone.serverSays(null, HEADS);
    String again = body("stop.all", true);
    o.resigned(o.items().get(0), again);
    assertEquals(again, phone.serverGot().body);
    phone.pageSays(null, status(409));     // the first one, refused
    assertEquals("the new one goes to the page", again, phone.page.get(0)[0]);
    assertEquals(1, o.narrowings().size());
    phone.pageSays("{}", null);
    phone.serverSays("{}", null);
    Outbox.Narrowing n = o.narrowings().get(0);
    assertEquals(Outbox.Way.CONFIRMED, n.page());
    assertEquals(Outbox.Way.CONFIRMED, n.server());
  }

  @Test public void oneThatCannotBeSignedAgainIsRefusedAloud () {
    Outbox o = phone.open();
    o.add(write("settings.set", "s1"));
    phone.serverSays(null, HEADS);
    o.drop(o.items().get(0), HEADS);
    assertTrue(o.items().isEmpty());
    assertEquals("refused s1 heads", phone.log.get(phone.log.size() - 1));
  }

  // ------------------------------------------------------------------------------------------ refused at an old version

  /**
   * The "on" reached the server and its answer was lost; the "off", signed at the same version, is refused as `stale`:
   * he is asked for it once more. Until that one is taken nothing says the server has it; the page keeps the first.
   */
  @Test public void aStaleNarrowingIsAskedForOnceMore () {
    for (boolean closed : new boolean[] {true, false}) {
      phone = new Phone();
      Outbox o = phone.open();
      o.add(auto(false, "close"));
      phone.pageSays("{}", null);
      phone.serverSays(null, STALE);
      assertEquals("resign off close", phone.log.get(phone.log.size() - 1));
      if (closed) {
        phone.timers.clear();
        o = phone.open();
        o.wake();
        assertEquals(2, Collections.frequency(phone.log, "resign off close"));
      }
      Circles.Write w = o.items().get(0);
      assertTrue(w.stale);
      assertEquals(Outbox.Way.WAITING, o.narrowings().get(0).server());
      String again = auto(false, "close").body;
      o.resigned(w, again);
      assertEquals(again, phone.serverGot().body);
      assertNotEquals(w.idem, phone.serverGot().idem);
      assertTrue("the page has an off already", phone.page.isEmpty());
      if (closed) {
        phone.serverSays("{}", null);
        assertEquals(Outbox.Way.CONFIRMED, o.narrowings().get(0).server());
      } else {
        phone.serverSays(null, STALE);
        assertEquals("once", "refused off close stale", phone.log.get(phone.log.size() - 1));
        assertTrue(o.narrowings().get(0).serverRefused());
      }
      assertTrue(o.items().isEmpty());
    }
  }

  /** The page refused the first one, or has not answered yet: it gets the new one. */
  @Test public void thePageWithoutTheOffGetsTheNewOne () {
    Outbox o = phone.open();
    o.add(auto(false, "close"));
    phone.pageSays(null, status(409));
    phone.serverSays(null, STALE);
    String again = auto(false, "close").body;
    o.resigned(o.items().get(0), again);
    assertEquals(again, phone.page.get(0)[0]);
  }

  /** Only what means the same whatever came before it: a policy or an "on" could undo what is newer. */
  @Test public void nothingElseIsSignedAgainForStale () {
    for (Circles.Write w : new Circles.Write[] {auto(true, "close"), write("policy.set", "p"), new Circles.Write("POST", "/x", body("asker.suspend", false), "lift", "lift"), write("asks.undo", "ak")}) {
      phone = new Phone();
      Outbox o = phone.open();
      o.add(w);
      phone.serverSays(null, STALE);
      assertEquals("refused " + w.about + " stale", phone.log.get(phone.log.size() - 1));
      assertTrue(o.items().isEmpty());
    }
    for (Circles.Write w : new Circles.Write[] {write("stop.all", "s"), write("asker.revoke", "r"), auto(false, "c"), new Circles.Write("POST", "/x", body("asker.suspend", true), "s", "s")}) {
      assertTrue(w.body, w.retriesStale(STALE));
      assertFalse("another refusal", w.retriesStale(status(409)));
      assertFalse(w.retriesStale(null));
    }
  }

  /** Both of its one retries may be needed: old heads, then an old version. Neither is spent twice. */
  @Test public void oldHeadsAndAnOldVersionAreARetryEach () {
    Outbox o = phone.open();
    o.add(auto(false, "close"));
    phone.serverSays(null, HEADS);
    o.resigned(o.items().get(0), auto(false, "close").body);
    phone.serverSays(null, STALE);
    o.resigned(o.items().get(0), auto(false, "close").body);
    phone.serverSays(null, HEADS);
    assertEquals("refused off close heads", phone.log.get(phone.log.size() - 1));
    // the other way round
    phone = new Phone();
    o = phone.open();
    o.add(auto(false, "close"));
    phone.serverSays(null, STALE);
    o.resigned(o.items().get(0), auto(false, "close").body);
    phone.serverSays(null, HEADS);
    assertEquals("resign off close", phone.log.get(phone.log.size() - 1));
    o.resigned(o.items().get(0), auto(false, "close").body);
    phone.serverSays(null, STALE);
    assertEquals("refused off close stale", phone.log.get(phone.log.size() - 1));
  }

  /** The log has the off already (its own answer was lost): done, and nothing more is signed. */
  @Test public void whatTheLogHasIsDone () {
    Outbox o = phone.open();
    o.add(write("stop.all", "stop"));
    phone.serverSays(null, STALE);
    o.add(write("settings.set", "s1"));
    o.done(o.items().get(0));
    assertTrue(phone.log.contains("sent stop"));
    assertEquals(Outbox.Way.CONFIRMED, o.narrowings().get(0).server());
    phone.serverSays("{}", null);
    assertTrue(o.items().isEmpty());
  }

  // ------------------------------------------------------------------------------------------ refused, and read

  /** The server refused a narrowing: said across a restart until he has read it, or seven days. */
  @Test public void aRefusedNarrowingStaysUntilHeHasReadIt () {
    for (boolean page : new boolean[] {true, false}) {
      phone = new Phone();
      Outbox o = phone.open();
      o.add(write("stop.all", "stop"));
      phone.serverSays(null, status(403));
      Outbox.Narrowing n = o.narrowings().get(0);
      assertFalse("the page has not answered", n.serverRefused());
      o.dismiss(n);
      assertEquals("nothing to read yet", 1, o.narrowings().size());
      phone.pageSays(page ? "{}" : null, page ? null : status(403));
      assertTrue(n.serverRefused());
      phone.now += Outbox.REFUSED_MS;
      o = phone.open();
      assertTrue(o.narrowings().get(0).serverRefused());
      int moved = phone.moved;
      o.dismiss(o.narrowings().get(0));
      assertTrue(o.narrowings().isEmpty());
      assertTrue(phone.moved > moved);
      assertTrue("for good", phone.open().narrowings().isEmpty());
    }
    phone = new Phone();
    Outbox o = phone.open();
    o.add(write("stop.all", "stop"));
    phone.serverSays(null, status(403));
    phone.pageSays("{}", null);
    phone.now += Outbox.REFUSED_MS + 1;
    assertTrue(o.narrowings().isEmpty());
    // one the server has is not his to dismiss: it goes by itself
    o.add(write("stop.all", "stop"));
    phone.serverSays("{}", null);
    phone.pageSays("{}", null);
    o.dismiss(o.narrowings().get(0));
    assertEquals(1, o.narrowings().size());
  }

  // ------------------------------------------------------------------------------------------ not sent yet, and discarded

  private static List<String> about (List<Circles.Write> ws) {
    List<String> out = new ArrayList<>();
    for (Circles.Write w : ws) out.add(w.about);
    return out;
  }

  /** What is not going through says so, in order; what is sent this moment does not, nor a narrowing (it has its own row). */
  @Test public void whatIsNotGoingThroughSaysSo () {
    for (GatewayError e : new GatewayError[] {null, status(500), status(401), NO_NETWORK}) {
      phone = new Phone();
      Outbox o = phone.open();
      o.add(write("settings.set", "s1"));
      assertTrue("on its way", o.held().isEmpty());
      o.add(write("stop.all", "stop"));
      o.add(new Circles.Write("POST", Circles.DISMISS, "{}", "ak", ""));
      int moved = phone.moved;
      phone.serverSays(null, e);
      assertEquals("" + e, Collections.singletonList("s1"), about(o.held()));
      assertTrue("the screen hears it", phone.moved > moved);
      moved = phone.moved;
      o.add(write("owner.name", "s2"));
      assertEquals(Arrays.asList("s1", "s2"), about(o.held()));
      assertTrue(phone.moved > moved);
      assertEquals("after a restart too", Arrays.asList("s1", "s2"), about(phone.open().held()));
      o.signedIn();
      while (!phone.server.isEmpty()) phone.serverSays("{}", null);
      assertTrue(o.held().isEmpty());
      o.add(write("settings.set", "s3"));
      assertTrue("the next one is simply sent", o.held().isEmpty());
    }
    // signed out from the start, a request that hangs, and one that waits for his signature
    phone = new Phone();
    phone.login = null;
    Outbox o = phone.open();
    o.add(write("settings.set", "s1"));
    assertEquals(1, o.held().size());
    phone = new Phone();
    o = phone.open();
    o.add(write("settings.set", "s1"));
    phone.pass(Outbox.HANG_MS);
    assertEquals(1, o.held().size());
    phone.serverSays(null, HEADS);
    assertEquals(1, o.held().size());
  }

  /** A narrowing that got through does not say the failing one before it did. */
  @Test public void oneThatPassedLeavesTheOtherHeld () {
    Outbox o = phone.open();
    o.add(write("settings.set", "s1"));
    o.add(write("stop.all", "stop"));
    phone.serverSays(null, status(500));
    phone.serverSays("{}", null);
    assertEquals(Collections.singletonList("s1"), about(o.held()));
  }

  @Test public void whatHeDiscardsIsNotSentAndTheRestKeepsItsOrder () {
    for (boolean closed : new boolean[] {true, false}) {
      phone = new Phone();
      Outbox o = phone.open();
      for (String s : new String[] {"s1", "s2", "s3"}) o.add(write("settings.set", s));
      o.add(write("stop.all", "stop"));
      phone.serverSays(null, NO_NETWORK);
      if (closed) {
        phone.timers.clear();
        o = phone.open();
      }
      Circles.Write s2 = o.held().get(1);
      assertTrue(o.discard(s2));
      assertFalse(phone.file.contains(s2.idem));
      assertFalse("not twice", o.discard(s2));
      assertFalse("a narrowing always goes", o.discard(o.items().get(2)));
      assertTrue("it is his own doing: nothing more is said", o.ended().isEmpty());
      o.wake();
      while (!phone.server.isEmpty()) phone.serverSays("{}", null);
      assertEquals(Arrays.asList("sent s1", "sent s3", "sent stop"), sent());
    }
  }

  @Test public void aDiscardOutlivesTheApp () {
    Outbox o = phone.open();
    o.add(write("settings.set", "s1"));
    phone.serverSays(null, status(500));
    assertTrue(o.discard(o.items().get(0)));
    assertTrue(phone.open().items().isEmpty());
    o.add(write("settings.set", "s2"));
    assertTrue("the next one is simply sent", o.held().isEmpty());
  }

  /** Discarded while it hangs: never sent again, and when the server took it after all, he sees that. */
  @Test public void discardedOnItsWay () {
    for (Object answer : new Object[] {status(500), status(422), STALE, "{}"}) {
      String json = answer instanceof String ? (String) answer : null;
      phone = new Phone();
      Outbox o = phone.open();
      o.add(write("settings.set", "s1"));
      o.add(write("settings.set", "s2"));
      phone.pass(Outbox.HANG_MS);
      assertTrue(o.discard(o.held().get(0)));
      Object[] s1 = phone.server.remove(0);
      assertEquals("what was behind it goes", "s2", phone.serverGot().about);
      ((Outbox.Reply) s1[1]).done(json, json == null ? (GatewayError) answer : null);
      phone.serverSays("{}", null);
      phone.pass(Outbox.LAST_RETRY_MS);
      o.wake();
      assertTrue(phone.server.isEmpty());
      assertEquals(json != null, phone.log.contains("sent s1"));
      assertFalse("never a refusal", phone.log.toString().contains("refused"));
    }
  }

  // ------------------------------------------------------------------------------------------ an older version's queue

  @Test public void whatAnOlderVersionQueuedIsTakenOver () throws Exception {
    JSONArray old = new JSONArray();
    for (String op : new String[] {"stop.all", "approver.revoke", "settings.set"}) old.put(new JSONObject().put("method", "POST").put("path", "/" + op).put("body", body(op, null))
      .put("about", op).put("direct", true).put("needsServer", false).put("idem", "i-" + op).put("resign", false).put("resigned", false));
    phone.file = old.toString();
    Outbox o = phone.open();
    assertEquals(2, o.items().size());
    assertEquals(1, o.takeDropped());
    assertEquals("said once", 0, o.takeDropped());
    assertEquals("the Stop all goes to the page as well", 1, o.narrowings().size());
    assertTrue("in the new form from now on", phone.file.startsWith("{"));
    o.wake();
    assertEquals("i-stop.all", phone.serverGot().idem);
    assertEquals(1, phone.page.size());
  }

  @Test public void aBrokenFileStartsOver () {
    phone.file = "{\"writes\": [";
    assertTrue(phone.open().items().isEmpty());
  }
}
