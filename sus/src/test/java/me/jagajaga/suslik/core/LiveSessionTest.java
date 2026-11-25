package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * The phone's side of the live socket (LiveSession) against a scripted gateway: a room session (start, segments with
 * acks, resend after a reconnect, ask, end after the last ack), and a companion that joins the Mac's call (snapshot,
 * new lines, the Mac's questions, its own questions, the end) — gateway docs/API.md "Live meeting assistant".
 */
public class LiveSessionTest {
  /** A socket the test plays the gateway on: what the phone sent, and the link to answer on. */
  static final class Wire implements LiveSession.Connector {
    final List<JSONObject> sent = new ArrayList<>();
    LiveSession.Link link;
    int connects;
    boolean open;

    @Override public LiveSession.Socket connect (LiveSession.Link l) {
      link = l;
      connects++;
      open = true;
      return new LiveSession.Socket() {
        @Override public boolean send (String text) {
          if (!open) return false;
          sent.add(new JSONObject(text));
          return true;
        }
        @Override public void close () { open = false; }
      };
    }

    void up () { link.onOpen(); }
    void down () { open = false; link.onClosed(1006, "gone"); }
    void say (Object... kv) { link.onText(o(kv).toString()); }
    JSONObject last (String type) {
      for (int i = sent.size() - 1; i >= 0; i--) if (sent.get(i).optString("type").equals(type)) return sent.get(i);
      return null;
    }
    List<JSONObject> all (String type) {
      List<JSONObject> l = new ArrayList<>();
      for (JSONObject f : sent) if (f.optString("type").equals(type)) l.add(f);
      return l;
    }
  }

  /** Runs delayed work when the test says so, on a clock the test moves. */
  static final class Clock implements LiveSession.Scheduler {
    long t;
    final List<Runnable> due = new ArrayList<>();
    final List<Long> at = new ArrayList<>();
    final List<Long> delays = new ArrayList<>();
    @Override public void later (long ms, Runnable r) { due.add(r); at.add(t + ms); delays.add(ms); }
    @Override public long now () { return t; }
    /** Everything queued now, in time order (the clock moves to each one's time). */
    void run () {
      List<Runnable> l = new ArrayList<>(due);
      List<Long> a = new ArrayList<>(at);
      due.clear();
      at.clear();
      Integer[] order = new Integer[l.size()];
      for (int i = 0; i < order.length; i++) order[i] = i;
      java.util.Arrays.sort(order, (x, y) -> Long.compare(a.get(x), a.get(y)));
      for (int i : order) {
        t = Math.max(t, a.get(i));
        l.get(i).run();
      }
    }
    /** Moves the clock [ms] on, running whatever falls due on the way (also what that schedules). */
    void advance (long ms) {
      long end = t + ms;
      while (true) {
        int next = -1;
        for (int i = 0; i < at.size(); i++) if (at.get(i) <= end && (next < 0 || at.get(i) < at.get(next))) next = i;
        if (next < 0) break;
        Runnable r = due.remove(next);
        t = Math.max(t, at.remove(next));
        r.run();
      }
      t = end;
    }
  }

  static JSONObject o (Object... kv) {
    JSONObject j = new JSONObject();
    for (int i = 0; i + 1 < kv.length; i += 2) j.put((String) kv[i], kv[i + 1]);
    return j;
  }

  static JSONObject session (String id, String state) {
    return o("id", id, "startedAt", "2026-11-20T10:00:00.000Z", "state", state, "lang", "ru", "mode", "room", "app", "Android (in person)", "event", JSONObject.NULL, "people", new JSONArray(), "lastSeq", 0, "meeting", JSONObject.NULL);
  }

  static LiveTranscript.Segment seg (double t0, String text) {
    return new LiveTranscript.Segment("room", t0, t0 + 2, text, "ru");
  }

  @Test
  public void aRoomSessionStartsSendsSegmentsAndResendsTheUnackedOnesAfterAReconnect () {
    Wire w = new Wire();
    Clock c = new Clock();
    LiveSession s = LiveSession.room("auto", "Android (in person)", w, c);
    s.start();
    assertEquals(LiveSession.Phase.CONNECTING, s.phase());
    w.up();
    JSONObject start = w.last("live.start");
    assertEquals("room", start.getString("mode"));
    assertEquals("auto", start.getString("lang"));
    // Said before the gateway answered: queued, sent with the session once it exists.
    s.segment(seg(1, "Добрый день."));
    assertEquals(0, w.all("live.segment").size());
    w.say("type", "live.started", "id", start.getString("id"), "session", session("S1", "open"));
    assertEquals(LiveSession.Phase.OPEN, s.phase());
    assertEquals("S1", s.sessionId());
    s.segment(seg(4, "Обсудим бюджет."));
    s.segment(seg(8, "Два миллиона на квартал."));
    List<JSONObject> segs = w.all("live.segment");
    assertEquals(3, segs.size());
    assertEquals(1, segs.get(0).getInt("seq"));
    assertEquals("S1", segs.get(0).getString("session"));
    assertEquals("room", segs.get(2).getString("speaker"));
    assertEquals(3, segs.get(2).getInt("seq"));
    w.say("type", "live.ack", "seq", 2, "seqs", new JSONArray().put(1).put(2));
    assertEquals(1, s.unackedCount());

    // The connection drops: a reconnect after the backoff resumes the session and sends seq 3 again.
    w.down();
    assertFalse(s.connected());
    assertEquals(1000L, (long) c.delays.get(c.delays.size() - 1));
    c.run();
    assertEquals(2, w.connects);
    w.up();
    JSONObject resume = w.last("live.resume");
    assertEquals("S1", resume.getString("session"));
    assertNull(w.all("live.start").size() == 1 ? null : "a second start");
    int before = w.all("live.segment").size();
    w.say("type", "live.started", "id", resume.getString("id"), "session", session("S1", "open"));
    List<JSONObject> again = w.all("live.segment").subList(before, w.all("live.segment").size());
    assertEquals(1, again.size());
    assertEquals(3, again.get(0).getInt("seq"));
    assertEquals("Два миллиона на квартал.", again.get(0).getString("text"));
    w.say("type", "live.ack", "seq", 3, "seqs", new JSONArray().put(3));
    assertEquals(0, s.unackedCount());
    assertEquals(3, s.lines().size());
  }

  @Test
  public void backoffGrowsAndStopsAtFifteenSeconds () {
    Wire w = new Wire();
    Clock c = new Clock();
    LiveSession s = LiveSession.room("ru", null, w, c);
    s.random(new java.util.Random() { @Override public double nextDouble () { return 0; } }); // no jitter here
    s.start();
    for (int i = 0; i < 7; i++) {
      w.down();
      c.run();
    }
    assertEquals(java.util.Arrays.asList(1000L, 2000L, 4000L, 8000L, 15000L, 15000L, 15000L), c.delays);
    w.up(); // a connection that works resets it
    w.down();
    assertEquals(1000L, (long) c.delays.get(c.delays.size() - 1));
  }

  @Test
  public void askStreamsAnAnswerWithQuotes () {
    Wire w = new Wire();
    LiveSession s = LiveSession.room("ru", null, w, new Clock());
    s.start();
    w.up();
    w.say("type", "live.started", "id", "x", "session", session("S1", "open"));
    String id = s.ask("  Какой бюджет?  ", "voice");
    JSONObject ask = w.last("live.ask");
    assertEquals(id, ask.getString("id"));
    assertEquals("Какой бюджет?", ask.getString("question"));
    assertEquals("voice", ask.getString("via"));
    assertEquals("S1", ask.getString("session"));
    assertEquals("thinking", s.answers().get(0).state);
    assertTrue(s.answers().get(0).mine);
    w.say("type", "live.answer", "id", id, "state", "delta", "text", "Два мил");
    assertEquals("Два мил", s.answers().get(0).text);
    w.say("type", "live.answer", "id", id, "state", "done", "text", "Два миллиона [00:08].", "quotes",
      new JSONArray().put(o("t", 8, "speaker", "room", "text", "Два миллиона на квартал.")));
    LiveSession.Answer a = s.answers().get(0);
    assertEquals("done", a.state);
    assertEquals(1, a.quotes.size());
    assertEquals(8, a.quotes.get(0).t, 0.001);
    // A late delta after done does not reopen it.
    w.say("type", "live.answer", "id", id, "state", "delta", "text", "Два");
    assertEquals("done", s.answers().get(0).state);
    assertNull(s.ask("   ", "typed"));
    // Rate limit: the answer card says so instead of spinning.
    String id2 = s.ask("Ещё?", "typed");
    w.say("type", "live.error", "id", id2, "of", "live.ask", "status", 429, "error", "Too many questions: wait a little");
    assertEquals("error", s.answers().get(1).state);
    assertEquals("Too many questions: wait a little", s.answers().get(1).error);
  }

  @Test
  public void askWhileOfflineFailsAtOnceInsteadOfSpinning () {
    Wire w = new Wire();
    LiveSession s = LiveSession.room("ru", null, w, new Clock());
    s.start();
    w.up();
    w.say("type", "live.started", "id", "x", "session", session("S1", "open"));
    w.down();
    s.ask("Что решили?", "typed");
    assertEquals("error", s.answers().get(0).state);
    assertEquals("offline", s.answers().get(0).error);
    assertEquals(0, w.all("live.ask").size());
  }

  @Test
  public void endWaitsForTheLastAcksThenSavesAndCloses () {
    Wire w = new Wire();
    Clock c = new Clock();
    LiveSession s = LiveSession.room("ru", null, w, c);
    s.start();
    w.up();
    w.say("type", "live.started", "id", "x", "session", session("S1", "open"));
    s.segment(seg(1, "Последняя мысль перед концом."));
    s.end(false);
    assertEquals(LiveSession.Phase.SAVING, s.phase());
    assertNull("not before the last segment is stored", w.last("live.end"));
    s.segment(seg(3, "Сказано после стопа.")); // dropped: the meeting is over
    assertEquals(1, w.all("live.segment").size());
    w.say("type", "live.ack", "seq", 1, "seqs", new JSONArray().put(1));
    JSONObject end = w.last("live.end");
    assertEquals("S1", end.getString("session"));
    assertFalse(end.has("discard"));
    w.say("type", "live.ended", "id", end.getString("id"), "state", "saving", "session", session("S1", "saving"));
    assertEquals(LiveSession.Phase.SAVING, s.phase());
    JSONObject saved = session("S1", "saved");
    saved.put("meeting", o("id", "M7", "title", "Бюджет", "link", "suslik://meeting/M7"));
    w.say("type", "live.ended", "id", end.getString("id"), "state", "saved", "session", saved);
    assertEquals(LiveSession.Phase.SAVED, s.phase());
    assertEquals("M7", s.meetingId());
    assertFalse("closed once saved", w.open);
    // A drop now does not reconnect.
    int n = c.due.size();
    w.link.onClosed(1000, "bye");
    assertEquals(n, c.due.size());
  }

  @Test
  public void endWithoutAnAckNeverGoesButADiscardGoesAtOnce () {
    Wire w = new Wire();
    Clock c = new Clock();
    LiveSession s = LiveSession.room("ru", null, w, c);
    s.start();
    w.up();
    w.say("type", "live.started", "id", "x", "session", session("S1", "open"));
    s.segment(seg(1, "Без подтверждения."));
    s.end(false);
    c.advance(10_000); // the old 8 s wait is gone: End never goes with a segment the gateway may not have
    assertNull(w.last("live.end"));
    assertEquals(LiveSession.Phase.SAVING, s.phase());

    LiveSession d = LiveSession.room("ru", null, w, c);
    d.start();
    w.up();
    w.say("type", "live.started", "id", "y", "session", session("S2", "open"));
    d.segment(seg(1, "Не сохранять."));
    d.end(true);
    JSONObject end = w.last("live.end");
    assertTrue(end.getBoolean("discard"));
    assertFalse("a discard names no count", end.has("count"));
  }

  @Test
  public void endBeforeTheGatewayAnsweredKeepsNothing () {
    Wire w = new Wire();
    LiveSession s = LiveSession.room("ru", null, w, new Clock());
    s.start();
    s.end(false);
    assertEquals(LiveSession.Phase.DISCARDED, s.phase());
    assertFalse(w.open);
  }

  @Test
  public void aSessionEndedElsewhereFailsTheRoomInsteadOfSendingForever () {
    Wire w = new Wire();
    LiveSession s = LiveSession.room("ru", null, w, new Clock());
    s.start();
    w.up();
    w.say("type", "live.started", "id", "x", "session", session("S1", "open"));
    s.segment(seg(1, "Текст."));
    w.say("type", "live.error", "of", "live.segment", "seq", 1, "status", 409, "error", "This live session has ended");
    assertEquals(LiveSession.Phase.FAILED, s.phase());
    assertEquals("This live session has ended", s.error());
  }

  @Test
  public void aCompanionJoinsTheMacCallAndFollowsIt () {
    Wire w = new Wire();
    Clock c = new Clock();
    LiveSession s = LiveSession.companion(w, c);
    s.start();
    w.up();
    JSONObject join = w.last("live.join");
    assertEquals(2, join.length()); // type + id: the only door in
    JSONObject mac = session("M1", "open");
    mac.put("mode", "call");
    mac.put("app", "zoom");
    mac.put("event", o("title", "Pilot with Northwind"));
    w.say("type", "live.joined", "id", join.getString("id"), "session", mac,
      "segments", new JSONArray().put(o("seq", 1, "speaker", "them", "t0", 5, "t1", 9, "text", "The pilot is 40 thousand.")),
      "answers", new JSONArray().put(o("id", "m1", "question", "How much?", "via", "voice", "state", "done", "text", "$40k [00:05].",
        "quotes", new JSONArray().put(o("t", 5, "speaker", "them", "text", "The pilot is 40 thousand.")))));
    assertEquals(LiveSession.Phase.OPEN, s.phase());
    assertEquals("zoom", s.app());
    assertEquals("call", s.mode());
    assertEquals("Pilot with Northwind", s.eventTitle());
    assertEquals(1, s.lines().size());
    assertEquals("How much?", s.answers().get(0).question);
    assertFalse(s.answers().get(0).mine);
    assertEquals(1, s.answers().get(0).quotes.size());

    // The Mac keeps talking; a segment repeated by the gateway shows once.
    w.say("type", "live.transcript", "session", "M1", "segments", new JSONArray().put(o("seq", 2, "speaker", "me", "t0", 10, "t1", 12, "text", "For how long?")));
    w.say("type", "live.transcript", "session", "M1", "segments", new JSONArray().put(o("seq", 2, "speaker", "me", "t0", 10, "t1", 12, "text", "For how long?")));
    w.say("type", "live.transcript", "session", "OTHER", "segments", new JSONArray().put(o("seq", 9, "speaker", "me", "t0", 1, "t1", 2, "text", "not this call")));
    assertEquals(2, s.lines().size());
    assertEquals("me", s.lines().get(1).speaker);

    // The Mac asks: the card appears with the question, then fills.
    w.say("type", "live.question", "id", "m2", "session", "M1", "question", "And after?", "via", "typed");
    w.say("type", "live.answer", "id", "m2", "session", "M1", "state", "done", "text", "$12k a month.", "quotes", new JSONArray());
    assertEquals("And after?", s.answers().get(1).question);
    assertEquals("$12k a month.", s.answers().get(1).text);

    // The phone asks on the Mac's session, discreetly.
    String mine = s.ask("Who is Ann?", "typed");
    assertEquals("M1", w.last("live.ask").getString("session"));
    w.say("type", "live.answer", "id", mine, "state", "done", "text", "The vendor's lead.", "quotes", new JSONArray());
    assertTrue(s.answers().get(2).mine);
    assertEquals("done", s.answers().get(2).state);
    // A companion never ends nor feeds the Mac's session.
    s.end(false);
    s.segment(new LiveTranscript.Segment("room", 1, 2, "ignored", "en"));
    assertNull(w.last("live.end"));
    assertNull(w.last("live.segment"));

    // The Mac stops: the companion shows the meeting and stays for the next call.
    JSONObject saved = session("M1", "saved");
    saved.put("meeting", o("id", "MEET", "title", "Pilot", "link", "suslik://meeting/MEET"));
    w.say("type", "live.ended", "state", "saved", "session", saved);
    assertEquals(LiveSession.Phase.SAVED, s.phase());
    assertEquals("MEET", s.meetingId());
    assertTrue("still following", w.open);
    w.down(); // and after a drop it comes back (the next call)
    c.run();
    assertEquals(2, w.connects);
    w.up();
    assertEquals(2, w.all("live.join").size());
    w.say("type", "live.opened", "session", session("M2", "open"));
    assertEquals("M2", s.sessionId());
    assertEquals(LiveSession.Phase.OPEN, s.phase());
    assertEquals(0, s.lines().size());
    assertEquals(0, s.answers().size());
    assertNull(s.meetingId());
  }

  @Test
  public void aCompanionWithNothingLiveWaitsAndRejoinsAfterADrop () {
    Wire w = new Wire();
    Clock c = new Clock();
    LiveSession s = LiveSession.companion(w, c);
    s.start();
    w.up();
    w.say("type", "live.joined", "id", w.last("live.join").getString("id"), "session", JSONObject.NULL, "segments", new JSONArray(), "answers", new JSONArray());
    assertEquals(LiveSession.Phase.NONE, s.phase());
    assertNull(s.sessionId());
    w.down();
    c.run();
    w.up();
    assertEquals(2, w.all("live.join").size());
    s.leave();
    assertEquals(LiveSession.Phase.CLOSED, s.phase());
    assertFalse(w.open);
    w.link.onClosed(1000, "bye");
    int n = w.connects;
    c.advance(60_000);
    assertEquals("no reconnect after leaving", n, w.connects);
  }

  @Test
  public void staleSocketsAreIgnored () {
    Wire w = new Wire();
    Clock c = new Clock();
    LiveSession s = LiveSession.companion(w, c);
    s.start();
    LiveSession.Link old = w.link;
    w.up();
    w.down();
    c.run();
    w.up();
    old.onText(o("type", "live.opened", "session", session("ZZ", "open")).toString());
    assertNull(s.sessionId());
    old.onClosed(1006, "late");
    assertTrue(s.connected());
  }

  @Test
  public void framesNamingSoundAreRefusedBeforeTheyLeave () {
    try {
      LiveSession.textOnly(o("type", "live.segment", "text", "hi", "audioBase64", "UklGRg=="));
      fail("audio field went out");
    } catch (IllegalStateException expected) { }
    try {
      LiveSession.textOnly(o("type", "live.start", "event", o("title", "x", "pcm", new JSONArray().put(1))));
      fail("nested pcm field went out");
    } catch (IllegalStateException expected) { }
    LiveSession.textOnly(o("type", "live.segment", "text", "the samples were audio files")); // words are fine
  }

  @Test
  public void everyFrameThePhoneSendsIsTextOnlyAndKnownToTheGateway () {
    Wire w = new Wire();
    Clock c = new Clock();
    LiveSession s = LiveSession.room("en", "Android (in person)", w, c);
    s.start();
    w.up();
    w.say("type", "live.started", "id", "x", "session", session("S1", "open"));
    s.segment(seg(1, "hello there everyone"));
    s.setLang("ru");
    s.ask("q", "typed");
    w.down();
    c.run();
    w.up();
    s.end(true);
    c.run();
    LiveSession comp = LiveSession.companion(w, c);
    comp.start();
    w.up();
    // The gateway's FRAMES (src/live.js): each type with the fields it accepts.
    java.util.Map<String, java.util.Set<String>> known = new java.util.HashMap<>();
    known.put("live.start", set("type", "id", "lang", "app", "event", "mode"));
    known.put("live.resume", set("type", "id", "session"));
    known.put("live.join", set("type", "id"));
    known.put("live.segment", set("type", "session", "seq", "speaker", "t0", "t1", "text", "lang"));
    known.put("live.lang", set("type", "session", "lang"));
    known.put("live.ask", set("type", "id", "session", "question", "via"));
    known.put("live.end", set("type", "id", "session", "discard", "count"));
    java.util.Set<String> types = new java.util.HashSet<>();
    for (JSONObject f : w.sent) types.add(f.getString("type"));
    assertEquals("every kind of frame was sent", known.keySet(), types);
    for (JSONObject f : w.sent) {
      java.util.Set<String> ok = known.get(f.getString("type"));
      assertTrue("unknown frame " + f, ok != null);
      for (String k : f.keySet()) assertTrue(f.getString("type") + " has " + k, ok.contains(k));
      if (f.has("speaker")) assertTrue(f.getString("speaker").matches("me|them|room"));
    }
  }

  @Test
  public void liveLinks () {
    assertEquals(SusLink.Kind.LIVE, SusLink.parse("suslik://live").kind);
    assertNull(SusLink.parse("suslik://live").tab);
    assertEquals("start", SusLink.parse("suslik://live?do=start").tab);
    assertEquals("suslik://live?do=start", SusLink.live("start").toUri());
    assertEquals("suslik://live", SusLink.live().toUri());
    assertNull(SusLink.live("rm -rf").tab);
    assertNull(SusLink.parse("suslik://live/extra"));
  }

  private static java.util.Set<String> set (String... s) {
    return new java.util.HashSet<>(java.util.Arrays.asList(s));
  }
}
