package me.jagajaga.suslik.core;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Thinking steps: the gateway's activity snapshots, the per-chat state the UI reads, the stored "Thought for" runs. */
public class ThinkingStepsTest {
  @Before public void clean () { ThinkingSteps.reset(); }
  @After public void after () { ThinkingSteps.reset(); }

  private static final String SNAP = "{\"type\":\"activity\",\"activity\":{\"chatId\":7,\"runId\":\"r1\",\"phase\":\"working\",\"active\":true," +
    "\"startedAt\":1000,\"endedAt\":null,\"answerAt\":null,\"thoughtMs\":500,\"messageId\":null,\"steps\":[" +
    "{\"id\":\"t1\",\"kind\":\"thinking\",\"label\":\"Thinking\",\"summary\":\"You want the dinner notes\",\"startedAt\":1000,\"endedAt\":1400,\"status\":\"done\"}," +
    "{\"id\":\"s2\",\"kind\":\"memory\",\"label\":\"Search memory for Victor\",\"startedAt\":1400,\"endedAt\":null,\"status\":\"running\"}]}}";

  private static class Recorder implements SusBackend.EventListener {
    final List<ThinkingSteps.Run> runs = new ArrayList<>();
    @Override public void onChatUpdated (SusModel.ChatInfo chat) { }
    @Override public void onChatDeleted (long chatId) { }
    @Override public void onMessage (SusModel.MessageInfo message) { }
    @Override public void onTyping (long chatId, boolean active) { }
    @Override public void onConnectionState (boolean connected) { }
    @Override public void onLoggedOut () { }
    @Override public void onActivity (ThinkingSteps.Run run) { runs.add(run); }
  }

  @Test
  public void activityEventIsParsed () throws Exception {
    Recorder r = new Recorder();
    GatewayBackend.dispatch(new JSONObject(SNAP), r);
    GatewayBackend.dispatch(new JSONObject("{\"type\":\"activity\",\"activity\":{}}"), r); // no chat: dropped
    assertEquals(1, r.runs.size());
    ThinkingSteps.Run run = r.runs.get(0);
    assertEquals(7, run.chatId);
    assertTrue(run.working());
    assertEquals(0, run.messageId);
    assertEquals(2, run.steps.size());
    assertEquals("memory", run.current().kind);
    assertEquals("Search memory for Victor…", ThinkingSteps.currentText(run));
    assertEquals("You want the dinner notes", run.steps.get(0).summary);
  }

  /** A reconnect: a turn held from before is not at work any more; a finished one stays; the replay brings one back. */
  @Test
  public void helloDropsTurnsHeldFromBefore () throws Exception {
    final boolean[] hello = {false};
    Recorder r = new Recorder() {
      @Override public void onLiveHello () { hello[0] = true; }
    };
    GatewayBackend.dispatch(new JSONObject(SNAP), r);
    ThinkingSteps.update(r.runs.get(0));
    ThinkingSteps.Run finished = ThinkingSteps.parse(new JSONObject("{\"chatId\":8,\"runId\":\"r2\",\"phase\":\"done\",\"active\":false,\"startedAt\":1000,\"thoughtMs\":500,\"messageId\":3,\"steps\":[]}"));
    ThinkingSteps.update(finished);
    assertTrue(ThinkingSteps.isThinking(7));
    GatewayBackend.dispatch(new JSONObject("{\"type\":\"hello\",\"connected\":true}"), r);
    assertTrue(hello[0]);
    java.util.List<Long> told = new java.util.ArrayList<>();
    ThinkingSteps.Listener open = new ThinkingSteps.Listener() {
      @Override public void onRun (ThinkingSteps.Run run) { }
      @Override public void onDropped (long chatId) {
        assertNull("gone before the open chat asks", ThinkingSteps.live(chatId));
        told.add(chatId);
      }
    };
    ThinkingSteps.addListener(open);
    assertEquals(List.of(7L), ThinkingSteps.dropLive());
    ThinkingSteps.removeListener(open);
    assertEquals("the open chat holds a copy of its own", List.of(7L), told);
    assertFalse(ThinkingSteps.isThinking(7));
    assertNull(ThinkingSteps.live(7));
    assertNotNull(ThinkingSteps.latest(8));
    ThinkingSteps.update(r.runs.get(0));
    assertTrue(ThinkingSteps.isThinking(7));
  }

  @Test
  public void liveThenDoneThenStoredForTheReply () throws Exception {
    File f = File.createTempFile("thinking", ".json");
    assertTrue(f.delete());
    ThinkingSteps.setStorage(f);
    ThinkingSteps.Run working = ThinkingSteps.parse(new JSONObject(SNAP).getJSONObject("activity"));
    ThinkingSteps.update(working);
    assertTrue(ThinkingSteps.isThinking(7));
    assertNotNull(ThinkingSteps.live(7));

    JSONObject answering = new JSONObject(SNAP).getJSONObject("activity").put("phase", "answering").put("answerAt", 24_000);
    ThinkingSteps.update(ThinkingSteps.parse(answering));
    assertFalse("the reply is being written: typing, not thinking", ThinkingSteps.isThinking(7));
    assertNotNull(ThinkingSteps.live(7));

    JSONObject done = new JSONObject(SNAP).getJSONObject("activity").put("phase", "done").put("messageId", 42).put("thoughtMs", 23_000).put("endedAt", 30_000);
    ThinkingSteps.update(ThinkingSteps.parse(done));
    assertNull(ThinkingSteps.live(7));
    assertEquals("Thought for 23 s", ThinkingSteps.thoughtFor(ThinkingSteps.forMessage(7, 42)));
    // A late "working" snapshot of the finished run does not bring it back.
    ThinkingSteps.update(working);
    assertNull(ThinkingSteps.live(7));

    // Survives a restart (the file), and is forgotten with the chat.
    ThinkingSteps.reset();
    ThinkingSteps.setStorage(f);
    assertEquals(2, ThinkingSteps.forMessage(7, 42).steps.size());
    assertNull(ThinkingSteps.forMessage(7, 41));
    ThinkingSteps.forgetChat(7);
    ThinkingSteps.reset();
    ThinkingSteps.setStorage(f);
    assertNull(ThinkingSteps.forMessage(7, 42));
    Files.deleteIfExists(f.toPath());
  }

  @Test
  public void storeKeepsTheNewest () {
    for (int i = 1; i <= ThinkingSteps.KEEP + 5; i++) {
      ThinkingSteps.update(ThinkingSteps.demo(1, "r" + i, 0, 20_000, i));
    }
    assertNull(ThinkingSteps.forMessage(1, 5));
    assertNotNull(ThinkingSteps.forMessage(1, 6));
    assertNotNull(ThinkingSteps.forMessage(1, ThinkingSteps.KEEP + 5));
  }

  @Test
  public void wording () {
    assertEquals("23 s", ThinkingSteps.duration(23_400));
    assertEquals("1 s", ThinkingSteps.duration(80));
    assertEquals("1 min 5 s", ThinkingSteps.duration(65_000));
    assertEquals("2 min", ThinkingSteps.duration(120_000));
    assertEquals("12 min", ThinkingSteps.duration(725_000));
    assertEquals("0:07", ThinkingSteps.elapsed(ThinkingSteps.demo(1, "r", 1_000, 0, 0), 8_000));
    assertEquals("1 step", ThinkingSteps.stepsCount(1));
    assertEquals("5 steps", ThinkingSteps.stepsCount(5));
  }

  @Test
  public void currentTextPrefersALiveThinkingSummary () {
    ThinkingSteps.Run r = ThinkingSteps.demo(1, "r", 0, 0, 0);
    assertEquals("Thinking…", ThinkingSteps.currentText(r));
    r = ThinkingSteps.demo(1, "r", 0, 700, 0);
    assertEquals("Thinking…", ThinkingSteps.currentText(r)); // summary not there yet
    r = ThinkingSteps.demo(1, "r", 0, 1_200, 0);
    assertEquals("You want to know what came out of the dinner with Victor…", ThinkingSteps.currentText(r));
    r = ThinkingSteps.demo(1, "r", 0, 3_000, 0);
    assertEquals("Searching your meetings for “Victor Lindqvist”…", ThinkingSteps.currentText(r));
  }

  @Test
  public void demoTurn () {
    ThinkingSteps.Run mid = ThinkingSteps.demo(1, "r", 0, 6_000, 0);
    assertTrue(mid.working());
    assertEquals(3, mid.steps.size());
    assertEquals("done", mid.steps.get(1).status);
    assertTrue(mid.steps.get(2).running());
    ThinkingSteps.Run answering = ThinkingSteps.demo(1, "r", 0, ThinkingSteps.DEMO_ANSWER_MS, 0);
    assertEquals(ThinkingSteps.ANSWERING, answering.phase);
    for (ThinkingSteps.Step s : answering.steps) assertFalse(s.running());
    ThinkingSteps.Run done = ThinkingSteps.demo(1, "r", 0, 14_000, 9);
    assertTrue(done.done());
    assertEquals("Thought for 11 s", ThinkingSteps.thoughtFor(done));
    assertEquals(5, ThinkingSteps.visibleSteps(done, 8).size());
    assertEquals("d5", ThinkingSteps.visibleSteps(done, 2).get(1).id);
  }
}
