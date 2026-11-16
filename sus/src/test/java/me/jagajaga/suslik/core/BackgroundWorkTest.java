package me.jagajaga.suslik.core;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Background work: the gateway's snapshots → the per-chat tasks the chat, its list row and its header read. */
public class BackgroundWorkTest {
  @Before public void clean () { BackgroundWork.reset(); }
  @After public void after () { BackgroundWork.reset(); }

  /** A running task as the gateway sends it (docs/API.md "Background work"). */
  private static final String RUNNING = "{\"type\":\"background\",\"background\":{\"id\":\"bg_1\",\"chatId\":7,\"parentId\":null,\"runId\":\"r1\"," +
    "\"title\":\"Orchard research\",\"model\":\"claude-fable-5-2\",\"modelLabel\":\"Fable 5.2\",\"thinking\":\"high\",\"status\":\"running\"," +
    "\"startedAt\":1000000,\"endedAt\":null,\"elapsedMs\":360000,\"step\":{\"kind\":\"note\",\"label\":\"Reading “2026-11-12 Orchard”\",\"helper\":\"November meetings\"}," +
    "\"stepCount\":12,\"steps\":[{\"id\":\"s1\",\"kind\":\"thinking\",\"label\":\"Thinking\",\"summary\":\"You want quotes\",\"startedAt\":1000000,\"endedAt\":1001000,\"status\":\"done\"}," +
    "{\"id\":\"s2\",\"kind\":\"note\",\"label\":\"Reading “2026-11-12 Orchard”\",\"helper\":\"November meetings\",\"startedAt\":1001000,\"endedAt\":null,\"status\":\"running\"}]," +
    "\"helpers\":[{\"id\":\"bg_2\",\"title\":\"November meetings\",\"status\":\"running\"}],\"tokens\":{\"total\":1000},\"result\":null,\"error\":null,\"canCancel\":true}}";

  private static final class Recorder implements SusBackend.EventListener {
    final List<BackgroundWork.Item> items = new ArrayList<>();
    @Override public void onChatUpdated (SusModel.ChatInfo chat) { }
    @Override public void onChatDeleted (long chatId) { }
    @Override public void onMessage (SusModel.MessageInfo message) { }
    @Override public void onTyping (long chatId, boolean active) { }
    @Override public void onConnectionState (boolean connected) { }
    @Override public void onLoggedOut () { }
    @Override public void onBackground (BackgroundWork.Item item) { items.add(item); }
  }

  private static BackgroundWork.Item item (String id, long chatId, String status, long startedAt, long endedAt) throws Exception {
    return BackgroundWork.parse(new JSONObject().put("id", id).put("chatId", chatId).put("title", "T " + id).put("status", status)
      .put("startedAt", startedAt).put("endedAt", endedAt == 0 ? JSONObject.NULL : endedAt).put("canCancel", "running".equals(status)));
  }

  @Test
  public void eventIsParsedHelpersDropped () throws Exception {
    Recorder r = new Recorder();
    GatewayBackend.dispatch(new JSONObject(RUNNING), r);
    GatewayBackend.dispatch(new JSONObject(RUNNING.replace("\"parentId\":null", "\"parentId\":\"bg_0\"")), r); // a helper: its task shows it
    GatewayBackend.dispatch(new JSONObject("{\"type\":\"background\",\"background\":{\"id\":\"x\"}}"), r); // no chat
    assertEquals(1, r.items.size());
    BackgroundWork.Item it = r.items.get(0);
    assertEquals("bg_1", it.id);
    assertEquals(7, it.chatId);
    assertTrue(it.running());
    assertTrue(it.canCancel);
    assertEquals("Reading “2026-11-12 Orchard”…", BackgroundWork.currentText(it, false));
    assertEquals("November meetings", it.stepHelper);
    assertEquals("Fable 5.2 · high · 12 steps", BackgroundWork.meta(it, false));
    assertEquals("Fable 5.2 · high · 12 шагов", BackgroundWork.meta(it, true));
    assertEquals(2, it.steps.size());
    assertEquals("November meetings", it.helperOf.get("s2"));
    assertNull(it.helperOf.get("s1"));
    assertEquals("6:00", BackgroundWork.clock(it, 1_360_000));
    assertEquals("1:00:05", BackgroundWork.clock(it, 1_000_000 + 3_605_000));
    // The stored form reads back the same.
    BackgroundWork.Item again = BackgroundWork.parse(BackgroundWork.toJson(it));
    assertEquals(BackgroundWork.toJson(it).toString(), BackgroundWork.toJson(again).toString());
  }

  @Test
  public void chatCountsListAndHeaderLines () throws Exception {
    assertFalse(BackgroundWork.working(7));
    assertNull(BackgroundWork.headerLine(7, 0, false));
    // The chat row says it before any task arrived (Chat.backgroundRunning).
    assertTrue(BackgroundWork.setChatCount(7, 1));
    assertFalse(BackgroundWork.setChatCount(7, 1));
    assertTrue(BackgroundWork.working(7));
    assertEquals("working…", BackgroundWork.headerLine(7, 0, false));
    assertEquals("working in background…", BackgroundWork.listLine(false));
    assertEquals("работает в фоне…", BackgroundWork.listLine(true));
    assertFalse("the line stays: a task runs", BackgroundWork.update(item("a", 7, "running", 1_000_000, 0)));
    assertEquals("working · 6 min", BackgroundWork.headerLine(7, 1_000_000 + 6 * 60_000 + 20_000, false));
    assertEquals("работает · 1 мин", BackgroundWork.headerLine(7, 1_000_000 + 5_000, true));
    assertEquals("working · 1 h 5 min", BackgroundWork.headerLine(7, 1_000_000 + 65 * 60_000, false));
    BackgroundWork.setChatCount(7, 0);
    assertTrue("a task still runs", BackgroundWork.working(7));
    assertTrue(BackgroundWork.update(item("a", 7, "done", 1_000_000, 1_000_000 + 18 * 60_000)));
    assertFalse(BackgroundWork.working(7));
    assertTrue(BackgroundWork.running(7).isEmpty());
    assertEquals(1, BackgroundWork.finished(7).size());
    assertFalse("another chat", BackgroundWork.working(8));
  }

  @Test
  public void finishedLines () throws Exception {
    BackgroundWork.Item done = item("d", 7, "done", 1_000_000, 1_000_000 + 18 * 60_000 + 10_000);
    assertEquals("Done · 18 min", BackgroundWork.finishedLine(done, false));
    assertEquals("Готово · 18 мин", BackgroundWork.finishedLine(done, true));
    BackgroundWork.Item failed = BackgroundWork.parse(new JSONObject().put("id", "f").put("chatId", 7).put("status", "failed")
      .put("error", "LLM request rejected (400)").put("startedAt", 1).put("endedAt", 2).put("result", new JSONObject().put("summary", "x")));
    assertEquals("Failed: LLM request rejected (400)", BackgroundWork.finishedLine(failed, false));
    assertEquals("", failed.resultSummary);
    BackgroundWork.Item stopped = item("s", 7, "cancelled", 1_000_000, 1_000_000 + 45_000);
    assertEquals("Stopped · 45 s", BackgroundWork.finishedLine(stopped, false));
    assertFalse("finished: no Stop", stopped.canCancel);
    assertEquals("Background task", BackgroundWork.parse(new JSONObject().put("id", "n").put("chatId", 7)).title);
    assertEquals("1 h", BackgroundWork.duration(3_600_000, false));
  }

  @Test
  public void finishedRowGoesAfterTheNewestMessageBeforeItsEnd () throws Exception {
    // "collect the material" 1000 s, "it's running, I'll send the file" 1010 s, the file 2100 s (unix s).
    long[] dates = {1_000, 1_010, 2_100};
    BackgroundWork.Item done = item("d", 7, "done", 1_011_000, 2_090_000);
    assertEquals(1, rowIndex(done, dates));
    assertEquals("ended with the file's second: after it", 2, rowIndex(item("e", 7, "done", 1_011_000, 2_100_000), dates));
    assertEquals("ended before every message loaded: not shown", -1, rowIndex(item("f", 7, "failed", 1, 999_000), dates));
    assertEquals("still to come: under the newest", 2, rowIndex(item("g", 7, "done", 1, 9_000_000), dates));
  }

  /** The one message (oldest first) the row goes under, -1 for none. */
  private static int rowIndex (BackgroundWork.Item it, long[] dates) {
    int found = -1;
    for (int i = 0; i < dates.length; i++) {
      if (BackgroundWork.rowAfter(it, dates[i], i + 1 < dates.length ? dates[i + 1] : -1)) {
        assertEquals("exactly one place", -1, found);
        found = i;
      }
    }
    return found;
  }

  @Test
  public void snapshotsMergeAndReplace () throws Exception {
    BackgroundWork.update(item("a", 7, "running", 1_000, 0));
    BackgroundWork.update(item("b", 8, "running", 2_000, 0));
    // Reconnect: "b" is still running, "a" is not in the snapshot any more (it ended while away).
    List<Long> touched = BackgroundWork.merge(Arrays.asList(item("b", 8, "running", 2_000, 0), item("c", 9, "running", 3_000, 0)));
    assertEquals(Arrays.asList(7L, 9L), sorted(touched));
    assertFalse(BackgroundWork.working(7));
    assertTrue(BackgroundWork.working(8));
    // The chat's own list says how it ended.
    assertFalse(BackgroundWork.replaceChat(7, BackgroundWork.parseList("{\"items\":[{\"id\":\"a\",\"chatId\":7,\"status\":\"failed\",\"error\":\"boom\",\"startedAt\":1000,\"endedAt\":5000}," +
      "{\"id\":\"h\",\"chatId\":7,\"parentId\":\"a\",\"status\":\"running\"},{\"id\":\"z\",\"chatId\":8,\"status\":\"running\"}]}")));
    assertEquals(1, BackgroundWork.finished(7).size());
    assertEquals("Failed: boom", BackgroundWork.finishedLine(BackgroundWork.finished(7).get(0), false));
    assertNull("another chat's item in the list is not taken", BackgroundWork.get("z"));
    assertTrue(BackgroundWork.parseList("not json").isEmpty());
    BackgroundWork.forgetChat(8);
    assertFalse(BackgroundWork.working(8));
  }

  @Test
  public void keptAcrossRestartsAndTrimmed () throws Exception {
    File f = File.createTempFile("background", ".json");
    assertTrue(f.delete());
    BackgroundWork.setStorage(f);
    for (int i = 0; i < BackgroundWork.KEEP_PER_CHAT + 5; i++) BackgroundWork.update(item("d" + i, 7, "done", 1_000 + i, 2_000 + i));
    BackgroundWork.update(item("run", 7, "running", 500, 0)); // the oldest, but running: kept
    assertEquals(BackgroundWork.KEEP_PER_CHAT, BackgroundWork.finished(7).size());
    BackgroundWork.reset();
    BackgroundWork.setStorage(f);
    assertEquals(1, BackgroundWork.running(7).size());
    assertEquals("run", BackgroundWork.running(7).get(0).id);
    assertNotNull(BackgroundWork.get("d24"));
    assertNull("oldest finished trimmed", BackgroundWork.get("d0"));
    BackgroundWork.clear();
    BackgroundWork.reset();
    BackgroundWork.setStorage(f);
    assertTrue("signed out: nothing kept", BackgroundWork.all().isEmpty());
    assertTrue(f.delete());
  }

  @Test
  public void demoHasARunningTaskWithAHelperAndFinishedRows () {
    List<BackgroundWork.Item> d = BackgroundWork.demo(7, 10_000_000, 6 * 60_000, true, false);
    assertEquals(3, d.size());
    BackgroundWork.Item run = d.get(0);
    assertTrue(run.running());
    assertEquals("working · 6 min", headerAfter(d, 10_000_000));
    assertEquals("Reading “2026-11-12 Orchard follow-up”…", BackgroundWork.currentText(run, false));
    assertEquals("Done · 18 min", BackgroundWork.finishedLine(d.get(1), false));
    assertTrue(BackgroundWork.finishedLine(d.get(2), false).startsWith("Failed: "));
  }

  private static String headerAfter (List<BackgroundWork.Item> list, long now) {
    for (BackgroundWork.Item it : list) BackgroundWork.update(it);
    return BackgroundWork.headerLine(7, now, false);
  }

  private static List<Long> sorted (List<Long> l) {
    List<Long> out = new ArrayList<>(l);
    Collections.sort(out);
    return out;
  }
}
