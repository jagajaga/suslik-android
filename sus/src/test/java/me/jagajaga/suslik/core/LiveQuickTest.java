package me.jagajaga.suslik.core;

import static me.jagajaga.suslik.core.LiveSessionTest.o;
import static me.jagajaga.suslik.core.LiveSessionTest.session;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Quick actions on the live screen (feature live.quick): each sends one `live.ask` with its `action` and the card's
 * label as `question` (gateway docs/API.md "Live meeting assistant"); his other device's quick asks show as such.
 */
public class LiveQuickTest {
  private static LiveSession open (LiveSessionTest.Wire w) {
    LiveSession s = LiveSession.room("auto", null, w, new LiveSessionTest.Clock());
    s.start();
    w.up();
    w.say("type", "live.started", "id", "x", "session", session("S1", "open"));
    return s;
  }

  @Test
  public void eachActionSendsItsOwnAskWithTheLabelInThePhonesLanguage () {
    String[][] want = {
      {"questions", "Suggest questions", "Подсказать вопросы"},
      {"catchup", "Catch up (last 1 min)", "Что я пропустил (последняя минута)"},
      {"summary", "Summarize so far", "Итоги на сейчас"},
      {"actions", "Action items", "Задачи"},
    };
    assertEquals(want.length, LiveQuick.values().length);
    for (int ru = 0; ru < 2; ru++) {
      LiveSessionTest.Wire w = new LiveSessionTest.Wire();
      LiveSession s = open(w);
      for (int i = 0; i < want.length; i++) {
        LiveQuick q = LiveQuick.values()[i];
        String id = s.askQuick(q, ru == 1);
        JSONObject f = w.last("live.ask");
        assertEquals(id, f.getString("id"));
        assertEquals("S1", f.getString("session"));
        assertEquals(want[i][0], f.getString("action"));
        assertEquals(want[i][1 + ru], f.getString("question"));
        assertEquals("typed", f.getString("via"));
        // Nothing else rides along: the gateway refuses unknown fields.
        assertEquals(6, f.length());
        LiveSession.Answer a = s.answers().get(i);
        assertEquals(want[i][0], a.action);
        assertEquals(want[i][1 + ru], a.question);
        assertTrue(a.mine);
        assertEquals("thinking", a.state);
      }
      assertEquals(4, w.all("live.ask").size());
    }
  }

  @Test
  public void aTypedQuestionCarriesNoActionAndTheAnswerStreamsAsAnyOther () {
    LiveSessionTest.Wire w = new LiveSessionTest.Wire();
    LiveSession s = open(w);
    s.ask("Сколько?", "typed");
    assertFalse(w.last("live.ask").has("action"));
    assertNull(s.answers().get(0).action);
    String id = s.askQuick(LiveQuick.CATCHUP, false);
    w.say("type", "live.answer", "id", id, "state", "delta", "text", "• Anna");
    w.say("type", "live.answer", "id", id, "state", "done", "text", "• Anna sends the plan by Wednesday [00:48]", "quotes",
      new JSONArray().put(o("t", 48, "speaker", "room", "text", "Anna sends the plan by Wednesday.")));
    LiveSession.Answer a = s.answers().get(1);
    assertEquals("done", a.state);
    assertEquals("catchup", a.action);
    assertEquals(1, a.quotes.size());
    assertNull(s.askQuick(null, false));
  }

  @Test
  public void offlineTheQuickCardFailsAtOnce () {
    LiveSessionTest.Wire w = new LiveSessionTest.Wire();
    LiveSession s = open(w);
    w.down();
    s.askQuick(LiveQuick.SUMMARY, true);
    assertEquals("error", s.answers().get(0).state);
    assertEquals(0, w.all("live.ask").size());
  }

  @Test
  public void theMacsQuickAsksShowAsQuickAndUnknownActionsAsPlainQuestions () {
    LiveSessionTest.Wire w = new LiveSessionTest.Wire();
    LiveSession s = LiveSession.companion(w, new LiveSessionTest.Clock());
    s.start();
    w.up();
    JSONObject mac = session("M1", "open");
    w.say("type", "live.joined", "id", w.last("live.join").getString("id"), "session", mac, "segments", new JSONArray(),
      "answers", new JSONArray().put(o("id", "m1", "question", "Action items", "action", "actions", "via", "typed", "state", "done", "text", "• Them — send the offer")));
    assertEquals("actions", s.answers().get(0).action);
    w.say("type", "live.question", "id", "m2", "session", "M1", "question", "Catch up (last 1 min)", "action", "catchup", "via", "typed");
    w.say("type", "live.question", "id", "m3", "session", "M1", "question", "Something new", "action", "translate", "via", "typed");
    w.say("type", "live.question", "id", "m4", "session", "M1", "question", "Plain", "action", JSONObject.NULL, "via", "typed");
    assertEquals("catchup", s.answers().get(1).action);
    assertEquals("Catch up (last 1 min)", s.answers().get(1).question);
    assertNull(s.answers().get(2).action);
    assertNull(s.answers().get(3).action);
    // Asked from this phone while following the Mac: same frame as in the room.
    s.askQuick(LiveQuick.QUESTIONS, false);
    assertEquals("questions", w.last("live.ask").getString("action"));
    assertEquals("M1", w.last("live.ask").getString("session"));
  }

  @Test
  public void wireNamesAreStableAndOnlyKnownOnesRead () {
    assertEquals(LiveQuick.CATCHUP, LiveQuick.of("catchup"));
    assertEquals(LiveQuick.ACTIONS, LiveQuick.of("actions"));
    assertNull(LiveQuick.of("CATCHUP"));
    assertNull(LiveQuick.of(""));
    assertNull(LiveQuick.of(null));
    for (LiveQuick q : LiveQuick.values()) {
      assertEquals(q, LiveQuick.of(q.wire));
      assertFalse(q.chip(false).isEmpty());
      assertFalse(q.chip(true).isEmpty());
    }
    assertEquals("1 min", LiveQuick.CATCHUP.chipHint(false));
    assertNull(LiveQuick.SUMMARY.chipHint(true));
  }

  /** The demo's socket answers quick asks as the gateway would: bullets citing the last minute for catch-up. */
  @Test
  public void theDemoCatchUpQuotesOnlyTheLastMinute () throws Exception {
    DemoLive d = new DemoLive();
    d.answerDelayMs = 1;
    List<String> got = new ArrayList<>();
    CountDownLatch done = new CountDownLatch(1);
    LiveSession.Socket[] sock = new LiveSession.Socket[1];
    sock[0] = d.connect(new LiveSession.Link() {
      @Override public void onOpen () {}
      @Override public void onText (String text) {
        got.add(text);
        JSONObject f = new JSONObject(text);
        if ("live.answer".equals(f.optString("type")) && "done".equals(f.optString("state"))) done.countDown();
        if ("live.error".equals(f.optString("type"))) done.countDown();
      }
      @Override public void onClosed (int code, String reason) {}
    });
    sock[0].send(o("type", "live.start", "id", "a", "mode", "room").toString());
    double[] t0 = {3, 40, 75, 100};
    for (int i = 0; i < t0.length; i++) {
      sock[0].send(o("type", "live.segment", "session", "S", "seq", i + 1, "speaker", "room", "t0", t0[i], "t1", t0[i] + 4, "text", "line " + (i + 1)).toString());
    }
    sock[0].send(o("type", "live.ask", "id", "q1", "session", "S", "question", "Catch up (last 1 min)", "action", "catchup", "via", "typed").toString());
    assertTrue(done.await(5, TimeUnit.SECONDS));
    JSONObject fin = null;
    for (String g : got) { JSONObject f = new JSONObject(g); if ("done".equals(f.optString("state"))) fin = f; }
    String text = fin.getString("text");
    // Last end 104 s: the window is after 44 s, so line 1 (3-7) and line 2 (40-44) are out.
    assertFalse(text, text.contains("line 1"));
    assertFalse(text, text.contains("line 2"));
    assertTrue(text, text.contains("• line 3 [01:15]"));
    assertTrue(text, text.contains("• line 4 [01:40]"));
    assertEquals(2, fin.getJSONArray("quotes").length());

    // A busy minute: two or three lines, as the gateway asks of the bot (the newest three here).
    got.clear();
    CountDownLatch busy = new CountDownLatch(1);
    DemoLive d3 = new DemoLive();
    d3.answerDelayMs = 1;
    LiveSession.Socket s3 = d3.connect(new LiveSession.Link() {
      @Override public void onOpen () {}
      @Override public void onText (String text) {
        JSONObject f = new JSONObject(text);
        if ("done".equals(f.optString("state"))) { got.add(f.getString("text")); busy.countDown(); }
      }
      @Override public void onClosed (int code, String reason) {}
    });
    s3.send(o("type", "live.start", "id", "a", "mode", "room").toString());
    for (int i = 0; i < 5; i++) s3.send(o("type", "live.segment", "session", "S", "seq", i + 1, "speaker", "room", "t0", 50 + 10 * i, "t1", 54 + 10 * i, "text", "busy " + (i + 1)).toString());
    s3.send(o("type", "live.ask", "id", "q3", "session", "S", "question", "Catch up (last 1 min)", "action", "catchup", "via", "typed").toString());
    assertTrue(busy.await(5, TimeUnit.SECONDS));
    assertEquals("• busy 3 [01:10]\n• busy 4 [01:20]\n• busy 5 [01:30]", got.get(0));

    CountDownLatch bad = new CountDownLatch(1);
    DemoLive d2 = new DemoLive();
    LiveSession.Socket s2 = d2.connect(new LiveSession.Link() {
      @Override public void onOpen () {}
      @Override public void onText (String text) { if (text.contains("live.error") && text.contains("bad action")) bad.countDown(); }
      @Override public void onClosed (int code, String reason) {}
    });
    s2.send(o("type", "live.ask", "id", "q2", "session", "S", "question", "x", "action", "translate").toString());
    assertTrue(bad.await(5, TimeUnit.SECONDS));
  }
}
