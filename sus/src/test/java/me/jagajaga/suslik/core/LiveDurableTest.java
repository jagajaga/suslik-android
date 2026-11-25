package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * A room session that survives the gateway (2026-11-24: a redeploy during the owner's call lost the transcript): against
 * a scripted gateway that stores segments as SQLite would (once per seq, acked only once stored), restarts keeping
 * what it stored, goes deaf behind its proxy, refuses too many segments a second, and checks End's count.
 */
public class LiveDurableTest {
  @Rule public final TemporaryFolder tmp = new TemporaryFolder();

  /** The gateway's live socket, played: sessions, stored segments, acks, End with count. */
  static final class Gateway implements LiveSession.Connector {
    final LiveSessionTest.Clock clock;
    final Map<String, TreeMap<Integer, String>> stored = new HashMap<>();
    final Map<String, String> state = new HashMap<>();
    final List<JSONObject> got = new ArrayList<>();
    final List<Long> gotAt = new ArrayList<>();
    int connects, sessions;
    /** Accepting connections (false: restarting, or the phone is offline). */
    boolean up = true;
    /** New sockets open but nothing is answered and nothing closed (the proxy in front of a gateway that went away). */
    boolean deaf;
    /** Segments a second before 429 (0: no limit). */
    int perSecond;
    /** End answers "failed" (meetings service down; the gateway holds the segments and retries). */
    boolean failSave;
    Conn live;
    private long windowAt = -1;
    private int inWindow;

    Gateway (LiveSessionTest.Clock clock) { this.clock = clock; }

    final class Conn implements LiveSession.Socket {
      final LiveSession.Link link;
      boolean open = true;
      boolean deaf = Gateway.this.deaf;
      Conn (LiveSession.Link link) { this.link = link; }
      @Override public boolean send (String text) {
        if (!open) return false;
        JSONObject f = new JSONObject(text);
        LiveSession.textOnly(f);
        got.add(f);
        gotAt.add(clock.now());
        if (!deaf) handle(this, f);
        return true;
      }
      @Override public void close () { open = false; }
    }

    @Override public LiveSession.Socket connect (LiveSession.Link link) {
      connects++;
      Conn c = new Conn(link);
      live = c;
      clock.later(0, () -> {
        if (up) link.onOpen();
        else {
          c.open = false;
          link.onClosed(1006, "connection refused");
        }
      });
      return c;
    }

    /** The gateway process goes away (redeploy): its sockets close, SQLite keeps what was stored. */
    void restart (boolean comesBack) {
      up = comesBack;
      if (live != null && live.open) {
        live.open = false;
        live.link.onClosed(1006, "restart");
      }
    }

    /** Replies come later, on the socket's own thread (never inside the phone's send). */
    /** The current socket goes deaf (open, silent, never closed). */
    void deafen () { if (live != null) live.deaf = true; }

    void emit (Conn c, Object... kv) {
      String text = LiveSessionTest.o(kv).toString();
      clock.later(0, () -> { if (c.open) c.link.onText(text); });
    }

    JSONObject view (String id) {
      TreeMap<Integer, String> st = stored.get(id);
      return LiveSessionTest.o("id", id, "startedAt", "2026-11-24T23:00:00.000Z", "state", state.get(id), "lang", "ru", "mode", "room",
        "app", "Android (in person)", "event", JSONObject.NULL, "people", new JSONArray(), "lastSeq", st.isEmpty() ? 0 : st.lastKey(),
        "stored", st.size(), "meeting", "saved".equals(state.get(id)) ? LiveSessionTest.o("id", "M-" + id, "title", "Бюджет", "link", "suslik://meeting/M-" + id) : JSONObject.NULL);
    }

    void handle (Conn c, JSONObject f) {
      String id = f.optString("id");
      switch (f.getString("type")) {
        case "live.start": {
          // One open session per owner: an open one is ended and saved first.
          for (Map.Entry<String, String> e : state.entrySet()) if (e.getValue().equals("open")) e.setValue("saved");
          String s = "S" + (++sessions);
          stored.put(s, new TreeMap<>());
          state.put(s, "open");
          emit(c, "type", "live.started", "id", id, "session", view(s));
          return;
        }
        case "live.resume": {
          String s = f.getString("session");
          if (!state.containsKey(s)) emit(c, "type", "live.error", "id", id, "of", "live.resume", "status", 404, "error", "No such live session");
          else emit(c, "type", "live.started", "id", id, "session", view(s));
          return;
        }
        case "live.segment": {
          int seq = f.getInt("seq");
          if (perSecond > 0) {
            if (windowAt < 0 || clock.now() - windowAt >= 1000) {
              windowAt = clock.now();
              inWindow = 0;
            }
            if (++inWindow > perSecond) {
              emit(c, "type", "live.error", "of", "live.segment", "seq", seq, "status", 429, "error", "Too many segments", "retryAfterMs", 1000 - (clock.now() - windowAt));
              return;
            }
          }
          String s = f.getString("session");
          if (!"open".equals(state.get(s))) {
            emit(c, "type", "live.error", "of", "live.segment", "seq", seq, "status", 409, "error", "This live session has ended");
            return;
          }
          stored.get(s).put(seq, f.getString("text")); // INSERT OR IGNORE
          emit(c, "type", "live.ack", "seq", seq, "seqs", new JSONArray().put(seq));
          return;
        }
        case "live.end": {
          String s = f.getString("session");
          String st = state.get(s);
          if (st == null) {
            emit(c, "type", "live.error", "id", id, "of", "live.end", "status", 404, "error", "No such live session");
            return;
          }
          if (st.equals("saved") || st.equals("discarded")) {
            emit(c, "type", "live.ended", "id", id, "state", st, "session", view(s));
            return;
          }
          int have = stored.get(s).size();
          if (!f.optBoolean("discard") && f.has("count") && have < f.getInt("count")) {
            emit(c, "type", "live.error", "id", id, "of", "live.end", "status", 409, "error", "Missing segments: have " + have + " of " + f.getInt("count"), "stored", have);
            return;
          }
          if (f.optBoolean("discard")) {
            state.put(s, "discarded");
            stored.get(s).clear();
            emit(c, "type", "live.ended", "id", id, "state", "discarded", "session", view(s));
            return;
          }
          state.put(s, "saving");
          emit(c, "type", "live.ended", "id", id, "state", "saving", "session", view(s));
          state.put(s, failSave ? "failed" : "saved");
          emit(c, "type", "live.ended", "id", id, "state", state.get(s), "session", view(s));
          return;
        }
        default:
      }
    }

    List<JSONObject> sent (String type) {
      List<JSONObject> l = new ArrayList<>();
      for (JSONObject f : got) if (f.getString("type").equals(type)) l.add(f);
      return l;
    }
  }

  static LiveTranscript.Segment seg (double t0, String text) {
    return new LiveTranscript.Segment("room", t0, t0 + 2, text, "ru");
  }

  LiveJournal.Dir dir () throws IOException {
    return new LiveJournal.Dir(new File(tmp.getRoot(), "live"));
  }

  static TreeSet<Integer> seqs (int from, int to) {
    TreeSet<Integer> s = new TreeSet<>();
    for (int i = from; i <= to; i++) s.add(i);
    return s;
  }

  /** A room on [g], its journal in [d], open with session S1 and [n] segments stored and acked. */
  static LiveSession open (LiveSessionTest.Clock c, Gateway g, LiveJournal j, int n) {
    LiveSession s = LiveSession.room("ru", "Android (in person)", g, c, j);
    s.start();
    c.advance(0);
    assertEquals(LiveSession.Phase.OPEN, s.phase());
    for (int i = 1; i <= n; i++) s.segment(seg(i * 3, "Фраза номер " + i + " про бюджет."));
    c.advance(0);
    return s;
  }

  // ---------------------------------------------------------------- the gateway restarts mid-call

  @Test
  public void aGatewayRestartMidCallLosesNothingAndStoresNothingTwice () throws IOException {
    LiveSessionTest.Clock c = new LiveSessionTest.Clock();
    Gateway g = new Gateway(c);
    LiveJournal j = dir().create("ru", "Android (in person)", "room");
    LiveSession s = open(c, g, j, 3);
    assertEquals(seqs(1, 3), g.stored.get("S1").navigableKeySet());
    assertEquals(0, s.unackedCount());

    // The gateway stops answering, then is redeployed: two segments were said into a socket that is gone.
    g.deafen();
    s.segment(seg(12, "Четыре миллиона."));
    s.segment(seg(15, "Пять человек."));
    g.restart(false);
    assertFalse(s.connected());
    s.segment(seg(18, "Шестое, пока сервера нет."));
    c.advance(30_000); // still restarting: tried again and again
    int tries = g.connects;
    assertTrue("kept trying while the gateway was down: " + tries, tries >= 4);
    g.up = true;
    c.advance(16_000);
    assertTrue(s.connected());
    assertEquals("S1", g.sent("live.resume").get(g.sent("live.resume").size() - 1).getString("session"));
    assertEquals("resumed, never a second session", 1, g.sent("live.start").size());
    assertEquals("nothing lost", seqs(1, 6), g.stored.get("S1").navigableKeySet());
    assertEquals("Пять человек.", g.stored.get("S1").get(5));
    assertEquals(0, s.unackedCount());

    s.end(false);
    c.advance(0);
    JSONObject end = g.sent("live.end").get(0);
    assertEquals(6, end.getInt("count"));
    assertEquals(LiveSession.Phase.SAVED, s.phase());
    assertEquals("M-S1", s.meetingId());
    assertFalse("saved: nothing stays on the phone", j.exists());
  }

  @Test
  public void backoffIsJitteredWithinOneToFifteenSecondsAndNeverGivesUp () {
    LiveSessionTest.Clock c = new LiveSessionTest.Clock();
    Gateway g = new Gateway(c);
    g.up = false;
    LiveSession s = LiveSession.room("ru", null, g, c);
    s.random(new Random(7));
    s.start();
    c.advance(3_600_000); // an hour without the server
    List<Long> waits = new ArrayList<>();
    for (long w : c.delays) if (w > 0) waits.add(w); // the gateway's own 0 ms hops aside
    assertTrue(waits.size() > 200);
    boolean jittered = false;
    for (int i = 0; i < waits.size(); i++) {
      long base = LiveSession.BACKOFF_MS[Math.min(i, LiveSession.BACKOFF_MS.length - 1)];
      long w = waits.get(i);
      assertTrue("wait " + i + " = " + w, w >= 1000 && w <= 15000 && w >= base * 0.8 && w <= base);
      if (w != base) jittered = true;
    }
    assertTrue(jittered);
    assertTrue("still trying after an hour", g.connects > 200);
  }

  // ---------------------------------------------------------------- a dead socket that never errors

  @Test
  public void aDeadSocketThatNeverErrorsIsDroppedAndReplaced () throws IOException {
    LiveSessionTest.Clock c = new LiveSessionTest.Clock();
    Gateway g = new Gateway(c);
    LiveSession s = open(c, g, dir().create("ru", null, "room"), 1);
    g.deafen(); // open through the proxy, no close, no frames
    Gateway.Conn dead = g.live;
    s.segment(seg(5, "В пустоту."));
    c.advance(LiveSession.ACK_MS - 1000);
    assertTrue("not yet", s.connected());
    assertTrue(dead.open);
    c.advance(LiveSession.WATCH_MS + 1000);
    assertFalse("dropped by the phone", dead.open);
    c.advance(2_000);
    assertTrue(s.connected());
    assertTrue(g.live != dead);
    assertEquals(seqs(1, 2), g.stored.get("S1").navigableKeySet());
    assertEquals(0, s.unackedCount());
  }

  @Test
  public void anUnansweredResumeOrJoinIsADeadSocketToo () throws IOException {
    LiveSessionTest.Clock c = new LiveSessionTest.Clock();
    Gateway g = new Gateway(c);
    LiveSession s = open(c, g, dir().create("ru", null, "room"), 1);
    g.restart(true);
    g.deaf = true;
    c.advance(1_000); // reconnected, resume sent into the void
    assertTrue(s.connected());
    Gateway.Conn dead = g.live;
    g.deaf = false;
    c.advance(LiveSession.REPLY_MS + LiveSession.WATCH_MS);
    assertFalse(dead.open);
    assertTrue("a new socket, answered", s.connected() && g.live != dead && !g.live.deaf);

    // A companion following the Mac: its join unanswered is the same.
    LiveSessionTest.Wire w = new LiveSessionTest.Wire();
    LiveSessionTest.Clock c2 = new LiveSessionTest.Clock();
    LiveSession comp = LiveSession.companion(w, c2);
    comp.start();
    w.up();
    c2.advance(LiveSession.REPLY_MS + 500);
    assertFalse("dropped", w.open);
    assertFalse("reconnecting", comp.connected());
    c2.advance(1_000);
    assertEquals(2, w.connects);
    w.up();
    assertEquals("joined again", 2, w.all("live.join").size());
  }

  // ---------------------------------------------------------------- End while the server is away

  @Test
  public void stopWhileTheServerIsAwayKeepsTheJournalAndSavesOnceItIsBack () throws IOException {
    LiveSessionTest.Clock c = new LiveSessionTest.Clock();
    Gateway g = new Gateway(c);
    LiveJournal.Dir d = dir();
    LiveJournal j = d.create("ru", "Android (in person)", "room");
    LiveSession s = open(c, g, j, 2);
    g.restart(false);
    s.segment(seg(9, "Сказано без сервера."));
    s.end(false);
    assertEquals(LiveSession.Phase.SAVING, s.phase());
    c.advance(20 * 60_000); // twenty minutes: the old app gave up after 8 s and lost the call
    assertEquals(LiveSession.Phase.SAVING, s.phase());
    assertTrue(j.exists());
    assertEquals(1, d.pending().size());
    LiveJournal.Loaded l = j.load();
    assertEquals(Boolean.FALSE, l.end);
    assertEquals(3, l.segments.size());
    assertTrue(g.sent("live.end").isEmpty());

    g.up = true;
    c.advance(16_000);
    assertEquals(seqs(1, 3), g.stored.get("S1").navigableKeySet());
    assertEquals(3, g.sent("live.end").get(0).getInt("count"));
    assertEquals(LiveSession.Phase.SAVED, s.phase());
    assertFalse(j.exists());
    assertTrue(d.pending().isEmpty());
  }

  @Test
  public void missingSegmentsAreSentAgainAndEndAsksAgain () throws IOException {
    LiveSessionTest.Clock c = new LiveSessionTest.Clock();
    Gateway g = new Gateway(c);
    LiveJournal j = dir().create("ru", null, "room");
    LiveSession s = open(c, g, j, 4);
    g.stored.get("S1").remove(2); // acked once, gone since (a restore from an older copy)
    g.stored.get("S1").remove(3);
    s.end(false);
    c.advance(0);
    List<JSONObject> ends = g.sent("live.end");
    assertEquals(2, ends.size());
    assertEquals(4, ends.get(0).getInt("count"));
    assertEquals(4, ends.get(1).getInt("count"));
    assertEquals(seqs(1, 4), g.stored.get("S1").navigableKeySet());
    assertEquals(LiveSession.Phase.SAVED, s.phase());
    assertFalse(j.exists());
  }

  @Test
  public void aFailedSaveKeepsTheJournalAndAsksAgainLater () throws IOException {
    LiveSessionTest.Clock c = new LiveSessionTest.Clock();
    Gateway g = new Gateway(c);
    g.failSave = true;
    LiveJournal j = dir().create("ru", null, "room");
    LiveSession s = open(c, g, j, 2);
    s.end(false);
    c.advance(0);
    assertEquals(LiveSession.Phase.FAILED, s.phase());
    assertTrue("the server has every segment", s.serverHasAll());
    assertTrue("kept until the server says saved", j.exists());
    g.failSave = false;
    g.state.put("S1", "open"); // the gateway's own retry is due; the next End saves it
    c.advance(LiveSession.FAILED_RETRY_MS);
    assertEquals(2, g.sent("live.end").size());
    assertEquals(LiveSession.Phase.SAVED, s.phase());
    assertFalse(j.exists());
  }

  // ---------------------------------------------------------------- a session closed without the phone

  @Test
  public void aResumedSessionThatIsNoLongerOpenGivesItsUnackedSegmentsToANewOne () throws IOException {
    LiveSessionTest.Clock c = new LiveSessionTest.Clock();
    Gateway g = new Gateway(c);
    LiveJournal.Dir d = dir();
    LiveJournal j = d.create("ru", null, "room");
    LiveSession s = open(c, g, j, 3);
    g.restart(false);
    s.segment(seg(12, "Четвёртое, без связи."));
    s.segment(seg(15, "Пятое, без связи."));
    g.state.put("S1", "saved"); // the 45-minute idle sweep saved it meanwhile
    g.up = true;
    c.advance(16_000);
    assertEquals("a new session", 2, g.sent("live.start").size());
    assertEquals(seqs(1, 3), g.stored.get("S1").navigableKeySet());
    assertEquals("only what S1 lacks", seqs(4, 5), g.stored.get("S2").navigableKeySet());
    assertEquals("S2", s.sessionId());
    assertEquals("still listening", LiveSession.Phase.OPEN, s.phase());
    s.segment(seg(18, "Шестое, уже в новой."));
    c.advance(0);
    assertEquals(seqs(4, 6), g.stored.get("S2").navigableKeySet());
    s.end(false);
    c.advance(0);
    assertEquals(3, g.sent("live.end").get(0).getInt("count"));
    assertEquals("S2", g.sent("live.end").get(0).getString("session"));
    assertEquals(LiveSession.Phase.SAVED, s.phase());
    assertFalse(j.exists());
  }

  @Test
  public void aResume404SendsEverythingToANewSession () throws IOException {
    LiveSessionTest.Clock c = new LiveSessionTest.Clock();
    Gateway g = new Gateway(c);
    LiveJournal j = dir().create("ru", null, "room");
    LiveSession s = open(c, g, j, 3);
    g.restart(false);
    g.state.remove("S1");
    g.stored.remove("S1");
    g.up = true;
    c.advance(16_000);
    assertEquals("S2", s.sessionId());
    assertEquals("all of them", seqs(1, 3), g.stored.get("S2").navigableKeySet());
    s.end(false);
    c.advance(0);
    assertEquals(LiveSession.Phase.SAVED, s.phase());
  }

  // ---------------------------------------------------------------- the app is killed

  @Test
  public void anAppRestartFinishesTheSaveFromTheJournal () throws IOException {
    LiveSessionTest.Clock c = new LiveSessionTest.Clock();
    Gateway g = new Gateway(c);
    LiveJournal.Dir d = dir();
    LiveSession before = open(c, g, d.create("ru", "Android (in person)", "room"), 3);
    g.deafen();
    before.segment(seg(12, "Четвёртое."));
    before.segment(seg(15, "Пятое."));
    // The app is killed here: no Stop, no End, the socket gone with it.
    g.restart(true);
    assertEquals(1, d.pending().size());

    LiveSessionTest.Clock c2 = new LiveSessionTest.Clock();
    Gateway g2 = new Gateway(c2); // the same gateway database, a new process on the phone
    g2.stored.putAll(g.stored);
    g2.state.putAll(g.state);
    g2.sessions = g.sessions;
    LiveSession s = LiveSession.restore(d.pending().get(0), g2, c2);
    assertNotNull(s);
    assertEquals(5, s.lines().size());
    assertEquals(2, s.unackedCount());
    s.start();
    assertEquals(LiveSession.Phase.SAVING, s.phase());
    c2.advance(1_000);
    assertEquals("S1", g2.sent("live.resume").get(0).getString("session"));
    assertEquals("only the two it lacked were sent", 2, g2.sent("live.segment").size());
    assertEquals(seqs(1, 5), g2.stored.get("S1").navigableKeySet());
    assertEquals(5, g2.sent("live.end").get(0).getInt("count"));
    assertEquals(LiveSession.Phase.SAVED, s.phase());
    assertTrue(d.pending().isEmpty());
  }

  @Test
  public void anAppKilledBeforeTheGatewayEverAnsweredStartsTheSessionFromTheJournal () throws IOException {
    LiveSessionTest.Clock c = new LiveSessionTest.Clock();
    Gateway g = new Gateway(c);
    g.up = false;
    LiveJournal.Dir d = dir();
    LiveSession before = LiveSession.room("ru", "Android (in person)", g, c, d.create("ru", "Android (in person)", "room"));
    before.start();
    for (int i = 1; i <= 4; i++) before.segment(seg(i * 3, "Без сети " + i + "."));
    assertNull(before.sessionId());
    // killed; next launch, online
    LiveSessionTest.Clock c2 = new LiveSessionTest.Clock();
    Gateway g2 = new Gateway(c2);
    LiveSession s = LiveSession.restore(d.pending().get(0), g2, c2);
    s.start();
    c2.advance(1_000);
    assertEquals(seqs(1, 4), g2.stored.get("S1").navigableKeySet());
    assertEquals(4, g2.sent("live.end").get(0).getInt("count"));
    assertEquals(LiveSession.Phase.SAVED, s.phase());
    assertTrue(d.pending().isEmpty());
  }

  @Test
  public void aStopWithNothingSaidKeepsNothing () throws IOException {
    LiveSessionTest.Clock c = new LiveSessionTest.Clock();
    Gateway g = new Gateway(c);
    g.up = false;
    LiveJournal.Dir d = dir();
    LiveSession s = LiveSession.room("ru", null, g, c, d.create("ru", null, "room"));
    s.start();
    s.end(false);
    assertEquals(LiveSession.Phase.DISCARDED, s.phase());
    assertTrue(d.pending().isEmpty());
  }

  @Test
  public void aDiscardWhileAwayDropsTheWordsAndStillReachesTheGateway () throws IOException {
    LiveSessionTest.Clock c = new LiveSessionTest.Clock();
    Gateway g = new Gateway(c);
    LiveJournal.Dir d = dir();
    LiveJournal j = d.create("ru", null, "room");
    LiveSession s = open(c, g, j, 2);
    g.restart(false);
    s.end(true);
    String kept = new String(Files.readAllBytes(new File(new File(tmp.getRoot(), "live"), j.localId() + ".jsonl").toPath()), StandardCharsets.UTF_8);
    assertFalse("no words kept after a discard: " + kept, kept.contains("бюджет"));
    assertTrue(kept.contains("\"discard\":true"));
    // killed; next launch
    LiveSessionTest.Clock c2 = new LiveSessionTest.Clock();
    Gateway g2 = new Gateway(c2);
    g2.stored.putAll(g.stored);
    g2.state.putAll(g.state);
    LiveSession r = LiveSession.restore(d.pending().get(0), g2, c2);
    r.start();
    c2.advance(1_000);
    assertTrue(g2.sent("live.end").get(0).getBoolean("discard"));
    assertEquals(LiveSession.Phase.DISCARDED, r.phase());
    assertTrue(d.pending().isEmpty());
  }

  // ---------------------------------------------------------------- too many at once

  @Test
  public void aBurstIsPacedAndASegmentRefusedWith429IsSentAgain () throws IOException {
    LiveSessionTest.Clock c = new LiveSessionTest.Clock();
    Gateway g = new Gateway(c);
    LiveJournal j = dir().create("ru", null, "room");
    LiveSession s = open(c, g, j, 0);
    g.restart(false);
    for (int i = 1; i <= 40; i++) s.segment(seg(i, "Строка " + i + "."));
    g.perSecond = 10; // a stricter gateway than ours: some are refused
    g.up = true;
    c.advance(60_000);
    assertEquals("all stored in the end", seqs(1, 40), g.stored.get("S1").navigableKeySet());
    assertEquals(0, s.unackedCount());
    // Never more than 15 segments in any second.
    List<Long> at = new ArrayList<>();
    for (int i = 0; i < g.got.size(); i++) if (g.got.get(i).getString("type").equals("live.segment")) at.add(g.gotAt.get(i));
    for (int i = 0; i < at.size(); i++) {
      int n = 0;
      for (long t : at) if (t >= at.get(i) && t < at.get(i) + 1000) n++;
      assertTrue(n + " segments within a second from " + at.get(i), n <= LiveSession.PACE_PER_SECOND);
    }
    assertTrue("some were refused and sent again", at.size() > 40);
  }

  @Test
  public void aRoomWaitingForTheLastSaveHearsMeanwhileAndSendsItAllOnceStarted () throws IOException {
    LiveSessionTest.Clock c = new LiveSessionTest.Clock();
    Gateway g = new Gateway(c);
    LiveJournal.Dir d = dir();
    LiveSession s = LiveSession.room("ru", null, g, c, d.create("ru", null, "room"));
    s.segment(seg(1, "Пока не начата."));
    s.segment(seg(4, "Ещё до сессии."));
    c.advance(5_000);
    assertEquals("not connected before start", 0, g.connects);
    assertFalse(s.begun());
    s.start();
    c.advance(0);
    assertEquals(seqs(1, 2), g.stored.get("S1").navigableKeySet());
    // Stopped before it began: it begins, and saves.
    LiveSession t = LiveSession.room("ru", null, g, c, d.create("ru", null, "room"));
    t.segment(seg(1, "Сказано и остановлено до начала."));
    t.end(false);
    assertEquals(LiveSession.Phase.SAVING, t.phase());
    assertFalse(t.begun());
    t.start();
    assertEquals(LiveSession.Phase.SAVING, t.phase());
    c.advance(0);
    assertEquals(LiveSession.Phase.SAVED, t.phase());
    assertEquals(seqs(1, 1), g.stored.get("S2").navigableKeySet());
  }

  // ---------------------------------------------------------------- what the journal holds

  @Test
  public void theJournalHoldsOnlyWordsTimesAndIds () throws IOException {
    LiveSessionTest.Clock c = new LiveSessionTest.Clock();
    Gateway g = new Gateway(c);
    LiveJournal j = dir().create("ru", "Android (in person)", "room");
    LiveSession s = open(c, g, j, 3);
    g.restart(false);
    s.segment(seg(12, "Четвёртое."));
    g.state.put("S1", "saved");
    g.up = true;
    c.advance(16_000); // ack, carry, a second session
    g.restart(false);
    s.segment(seg(15, "Пятое."));
    s.end(false);
    List<String> lines = Files.readAllLines(new File(new File(tmp.getRoot(), "live"), j.localId() + ".jsonl").toPath(), StandardCharsets.UTF_8);
    java.util.Set<String> kinds = new java.util.HashSet<>();
    for (String line : lines) {
      JSONObject r = new JSONObject(line);
      kinds.add(r.getString("k"));
      for (String k : r.keySet()) {
        assertTrue(k + " in " + line, LiveJournal.FIELDS.contains(k));
        Object v = r.get(k);
        if (v instanceof JSONArray) for (Object x : (JSONArray) v) assertTrue(line, x instanceof Integer);
        else assertTrue(line, v instanceof String || v instanceof Number || v instanceof Boolean);
      }
    }
    assertEquals(new java.util.HashSet<>(java.util.Arrays.asList("head", "session", "seg", "ack", "carry", "end")), kinds);
    File[] all = new File(tmp.getRoot(), "live").listFiles();
    assertEquals("one file per call, nothing else", 1, all.length);
    assertTrue(all[0].getName().endsWith(".jsonl"));
  }
}
