package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.List;

public class VoiceNamingTest {
  private static final long T0 = 1_000_000L;

  private static VoiceNaming.Asked speaker3 () {
    return VoiceNaming.Asked.speaker("name", "demo-meeting-1", 3, "demo-conrad", "Conrad Doyle");
  }

  private static VoiceNaming.Entry begin (VoiceNaming n) {
    return n.begin("name", speaker3(), "/v1/recordings/demo-meeting-1/speakers/3/name", "{\"name\":\"Conrad Doyle\"}", "Conrad Doyle", "Speaker 3", T0);
  }

  /** The demo job's task [ms] in, as the server would send it (the gateway's asked included). */
  private static JSONObject task (String id, long ms) {
    return VoiceNaming.demoTask(id, "name", speaker3().toJson(), "v_u3", "Conrad Doyle", ms, 0);
  }

  @Test
  public void thePickShowsAtOnceAndTheRowIsBusyUntilItEnds () {
    VoiceNaming n = new VoiceNaming();
    VoiceNaming.Entry e = begin(n);
    assertNotNull(e);
    assertTrue(e.local());
    assertEquals("Conrad Doyle", e.rowName());
    assertEquals("Saving…", VoiceNaming.Words.step(e, false));
    assertEquals("Naming Conrad Doyle", VoiceNaming.Words.title(e, false));
    assertSame(e, n.forSpeaker("demo-meeting-1", 3));
    assertNull("a second naming of the same speaker waits", begin(n));
    assertTrue(n.due(T0 + 5000).isEmpty()); // nothing to poll before the 202
    n.accepted(e.id, task("vt-1", 0), T0 + 300);
    assertEquals("vt-1", e.id);
    assertNull(begin(n));
    n.update(task("vt-1", 9000), T0 + 9000);
    assertTrue(e.done());
    assertNotNull("once over the row can be named again", begin(n));
  }

  @Test
  public void stepsSayWhatIsDoneWithTheirCounts () {
    VoiceNaming n = new VoiceNaming();
    VoiceNaming.Entry e = begin(n);
    n.accepted(e.id, task("vt-1", 1000), T0);
    assertEquals("Learning the voice…", VoiceNaming.Words.step(e, false));
    n.update(task("vt-1", 1800 + 2100), T0 + 1);
    assertEquals("Comparing with other voices · 148 of 297", VoiceNaming.Words.step(e, false));
    assertEquals("Сравниваю с другими голосами · 148 из 297", VoiceNaming.Words.step(e, true));
    assertEquals("Сверяю голоса · 148 из 297", VoiceNaming.Words.stepShort(e, true));
    assertEquals("Comparing voices · 148 of 297", VoiceNaming.Words.stepShort(e, false));
    n.update(task("vt-1", 6800), T0 + 2);
    assertEquals("Updating transcripts · 1 of 3 meetings", VoiceNaming.Words.step(e, false));
    assertEquals("Обновляю расшифровки · 1 из 3 встреч", VoiceNaming.Words.step(e, true));
    assertEquals("Updating meetings · 1 of 3", VoiceNaming.Words.stepShort(e, false));
    assertEquals("Matching voice in 3 meetings…", VoiceNaming.Words.personLine(e, false));
    assertEquals("Сопоставляю голос на 3 встречах…", VoiceNaming.Words.personLine(e, true));
    assertTrue(e.fraction() > 0.75f && e.fraction() < 1f);
  }

  @Test
  public void doneSaysWhereItWasNamedAndWhatElseChanged () {
    VoiceNaming n = new VoiceNaming();
    VoiceNaming.Entry e = begin(n);
    n.accepted(e.id, task("vt-1", 9000), T0);
    assertTrue(e.done());
    assertEquals(3, e.relabelled);
    assertEquals(1, e.merged);
    assertEquals(3, e.similar);
    assertEquals("demo-conrad", e.resultPerson);
    assertEquals("Named in 3 meetings", VoiceNaming.Words.title(e, false));
    assertEquals("Имя применено на 3 встречах", VoiceNaming.Words.title(e, true));
    assertEquals("Conrad Doyle · 297 other voices compared · 1 joined automatically · 3 similar voices", VoiceNaming.Words.detail(e, false));
    assertEquals("Conrad Doyle · сравнено с 297 голосами · автоматически объединено: 1 · 3 похожих голоса", VoiceNaming.Words.detail(e, true));
  }

  @Test
  public void russianCountsAgree () {
    String[] want = {"1 встрече", "2 встречах", "5 встречах", "11 встречах", "21 встрече", "22 встречах", "112 встречах"};
    int[] ns = {1, 2, 5, 11, 21, 22, 112};
    for (int i = 0; i < ns.length; i++) assertEquals(want[i], ns[i] + " " + VoiceNaming.Words.ru(ns[i], "встрече", "встречах", "встречах"));
    assertEquals("1 похожий голос", VoiceNaming.Words.similar(1, true));
    assertEquals("3 похожих голоса", VoiceNaming.Words.similar(3, true));
    assertEquals("12 похожих голосов", VoiceNaming.Words.similar(12, true));
    assertEquals("1 similar voice", VoiceNaming.Words.similar(1, false));
    assertEquals("Сравниваю с другими голосами…", VoiceNaming.Words.step(stepAt("searching", 0, 0), true));
    assertEquals("Обновляю расшифровки · 0 из 1 встречи", VoiceNaming.Words.step(stepAt("relabelling", 0, 1), true));
    assertEquals("Обновляю расшифровки · 3 из 21 встречи", VoiceNaming.Words.step(stepAt("relabelling", 3, 21), true));
    assertEquals("Updating transcripts · 0 of 1 meeting", VoiceNaming.Words.step(stepAt("relabelling", 0, 1), false));
  }

  private static VoiceNaming.Entry stepAt (String key, int done, int total) {
    VoiceNaming n = new VoiceNaming();
    VoiceNaming.Entry e = begin(n);
    JSONArray steps = new JSONArray();
    boolean before = true;
    for (String k : VoiceNaming.STEPS) {
      boolean it = k.equals(key);
      steps.put(new JSONObject().put("key", k).put("state", it ? "running" : before ? "done" : "pending").put("done", it ? done : 0).put("total", it ? total : 0));
      if (it) before = false;
    }
    n.accepted(e.id, new JSONObject().put("id", "vt-x").put("status", "running").put("steps", steps).put("version", 1), T0);
    return e;
  }

  @Test
  public void aFailureRollsTheRowBackAndCanBeRetried () {
    VoiceNaming n = new VoiceNaming();
    VoiceNaming.Entry e = begin(n);
    n.accepted(e.id, VoiceNaming.demoTask("vt-1", "name", null, "v_u3", "Conrad Doyle", 4000, 3000), T0);
    assertTrue(e.failed());
    assertEquals("Speaker 3", e.rowName());
    assertEquals("Couldn't name Conrad Doyle", VoiceNaming.Words.title(e, false));
    assertEquals("Не сохранено: Conrad Doyle", VoiceNaming.Words.title(e, true));
    assertTrue(VoiceNaming.Words.detail(e, false).endsWith(" · back to “Speaker 3”"));
    assertEquals("failed", e.step("searching").state);
    VoiceNaming.Entry again = n.retry("vt-1", T0 + 10);
    assertNotNull(again);
    assertTrue(again.running());
    assertEquals("Conrad Doyle", again.rowName());
    assertEquals("/v1/recordings/demo-meeting-1/speakers/3/name", again.path);
    assertNull(n.get("vt-1"));

    VoiceNaming.Entry sent = n.sendFailed(again.id, "No connection", T0 + 20);
    assertEquals("Speaker 3", sent.rowName());
    assertEquals("No connection · back to “Speaker 3”", VoiceNaming.Words.detail(sent, false));
  }

  @Test
  public void pollsEverySecondThenLessOftenAndGivesUpAfterTenMinutes () {
    VoiceNaming n = new VoiceNaming();
    VoiceNaming.Entry e = begin(n);
    n.accepted(e.id, task("vt-1", 100), T0);
    assertTrue(n.due(T0 + 999).isEmpty());
    List<VoiceNaming.Entry> d = n.due(T0 + 1000);
    assertEquals(1, d.size());
    assertTrue("one poll at a time", n.due(T0 + 5000).isEmpty());
    assertNull(n.pollFailed("vt-1", T0 + 1500)); // network: again in a second
    assertEquals(T0 + 2500, e.nextPollAt);
    n.update(task("vt-1", 200), T0 + 40_000);
    assertEquals(T0 + 43_000, e.nextPollAt);
    n.update(task("vt-1", 300), T0 + 200_000);
    assertEquals(T0 + 205_000, e.nextPollAt);
    assertNotNull(n.pollFailed("vt-1", T0 + 10 * 60_000));
    assertTrue(e.lost());
    assertEquals("Lost track of the naming", VoiceNaming.Words.title(e, false));
  }

  @Test
  public void anOlderAnswerDoesNotUndoANewerOne () {
    VoiceNaming n = new VoiceNaming();
    VoiceNaming.Entry e = begin(n);
    n.accepted(e.id, task("vt-1", 5000), T0);
    assertNull(n.update(task("vt-1", 1000), T0 + 1));
    assertEquals("searching", e.current().key);
  }

  @Test
  public void notFoundIsLost () {
    VoiceNaming n = new VoiceNaming();
    VoiceNaming.Entry e = begin(n);
    n.accepted(e.id, task("vt-1", 100), T0);
    assertSame(e, n.notFound("vt-1", T0 + 5));
    assertTrue(e.lost());
    assertEquals("Speaker 3", e.rowName());
  }

  @Test
  public void runningTasksOfAnotherStartAreAdoptedByWhatWasAsked () {
    VoiceNaming n = new VoiceNaming();
    JSONObject other = VoiceNaming.demoTask("vt-9", "name",
      VoiceNaming.Asked.voice("name", "v_u412", "v_frederico", "Frederico Rios").toJson().put("at", T0 / 1000), "v_u412", "Frederico Rios", 2000, 0);
    JSONObject finished = task("vt-8", 9000);
    JSONObject noAsked = VoiceNaming.demoTask("vt-7", "name", null, "v_x", "X", 1000, 0);
    List<VoiceNaming.Entry> got = n.adopt(new JSONObject().put("tasks", new JSONArray().put(other).put(finished).put(noAsked)), T0 + 3000);
    assertEquals(1, got.size());
    VoiceNaming.Entry e = got.get(0);
    assertTrue(e.adopted);
    assertEquals("Frederico Rios", e.rowName());
    assertSame(e, n.forVoice("v_u412"));
    assertEquals(1, n.forPerson("v_frederico").size());
    assertTrue(n.busy("v:v_u412"));
    // Adopted again: brought up to date, not doubled.
    n.adopt(new JSONObject().put("tasks", new JSONArray().put(VoiceNaming.demoTask("vt-9", "name", null, "v_u412", "Frederico Rios", 9000, 0))), T0 + 9000);
    assertEquals(1, n.all().size());
    assertTrue(e.done());
  }

  @Test
  public void aNamingWhose202WasNeverSeenIsFoundInTheList () {
    VoiceNaming n = new VoiceNaming();
    VoiceNaming.Entry e = begin(n);
    n.adopt(new JSONObject().put("tasks", new JSONArray().put(task("vt-5", 3000))), T0 + 4000);
    assertEquals("vt-5", e.id);
    assertEquals("Speaker 3", e.oldLabel);
    assertEquals(1, n.all().size());
  }

  @Test
  public void unsentOnesAreLostAfterAMinute () {
    VoiceNaming n = new VoiceNaming();
    VoiceNaming.Entry e = begin(n);
    assertTrue(n.expireUnsent(T0 + 30_000, false).isEmpty());
    assertTrue(n.expireUnsent(T0 + 70_000, true).isEmpty());
    assertEquals(1, n.expireUnsent(T0 + 70_000, false).size());
    assertTrue(e.lost());
  }

  @Test
  public void aRestartKeepsTheLabelToRollBackToAndPollsAtOnce () {
    VoiceNaming n = new VoiceNaming();
    VoiceNaming.Entry e = begin(n);
    n.accepted(e.id, task("vt-1", 3000), T0);
    VoiceNaming.Entry done = n.begin("name", VoiceNaming.Asked.voice("name", "v_u415", null, "Lydia Haven"), "/v1/voices/v_u415/name", "{}", "Lydia Haven", "Voice #415", T0);
    n.accepted(done.id, VoiceNaming.demoTask("vt-2", "name", null, "v_u415", "Lydia Haven", 9000, 0), T0 + 1);
    VoiceNaming m = VoiceNaming.load(n.save(), T0 + 5000);
    VoiceNaming.Entry r = m.get("vt-1");
    assertEquals("Speaker 3", r.oldLabel);
    assertEquals("Conrad Doyle", r.rowName());
    assertTrue(r.running());
    assertEquals("searching", r.current().key);
    assertEquals(1, m.due(T0 + 5000).size());
    assertTrue(m.get("vt-2").done());
    assertEquals(3, m.get("vt-2").similar);
    assertEquals("", m.get("vt-2").error == null ? "" : "error");
    assertNotNull(VoiceNaming.load(n.save(), T0 + 9 * 60_000).get("vt-2"));
    assertTrue(VoiceNaming.load(n.save(), T0 + 11 * 60_000).get("vt-2") == null); // finished ones are forgotten after ten minutes
  }

  @Test
  public void dismissedOnesLeaveTheScreens () {
    VoiceNaming n = new VoiceNaming();
    VoiceNaming.Entry e = begin(n);
    assertFalse("a running one can't be closed", n.dismiss(e.id));
    n.accepted(e.id, task("vt-1", 9000), T0);
    assertTrue(n.dismiss("vt-1"));
    assertNull(n.forSpeaker("demo-meeting-1", 3));
    assertTrue(n.report("vt-1"));
    assertFalse(n.report("vt-1"));
  }

  @Test
  public void undoOfASpeakerNamingSaysSo () {
    VoiceNaming n = new VoiceNaming();
    VoiceNaming.Entry u = n.begin("not", VoiceNaming.Asked.speaker("not", "demo-meeting-1", 3, "demo-conrad", null),
      "/v1/recordings/demo-meeting-1/speakers/3/not", "{\"person\":\"demo-conrad\"}", "Speaker 3", "Conrad Doyle", T0);
    assertEquals("Undoing…", VoiceNaming.Words.step(u, false));
    assertEquals("Speaker 3", u.rowName());
    n.accepted(u.id, VoiceNaming.demoTask("vt-3", "not", null, "v_u3", null, 9000, 0), T0);
    assertEquals("Undone", VoiceNaming.Words.title(u, false));
    assertEquals("Conrad Doyle · name removed", VoiceNaming.Words.detail(u, false));
    assertEquals("Speaker 3", u.rowName());
  }

  @Test
  public void anOldServerAnsweringAtOnceIsDone () {
    VoiceNaming n = new VoiceNaming();
    VoiceNaming.Entry e = begin(n);
    n.accepted(e.id, new JSONObject().put("ok", true).put("relabelled", 2), T0);
    assertTrue(e.done());
    assertEquals("Named in 2 meetings", VoiceNaming.Words.title(e, false));
  }

  @Test
  public void markingAsYouReadsAsYou () {
    VoiceNaming n = new VoiceNaming();
    VoiceNaming.Entry e = n.begin("name", VoiceNaming.Asked.speaker("name", "r", 2, null, "me"), "/p", "{}", "me", "Speaker 2", T0);
    assertEquals("Marking it as you", VoiceNaming.Words.title(e, false));
    assertEquals("Отмечаю, что это вы", VoiceNaming.Words.title(e, true));
  }
}
