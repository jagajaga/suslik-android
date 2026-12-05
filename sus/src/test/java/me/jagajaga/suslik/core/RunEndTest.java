package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.time.ZoneId;

/**
 * How a run ended (RunEnd, docs/API.md "Action outcomes"), read from a module's runs[].lastRun and a connector's
 * more.connectors[].lastRun: done with what it did, partly done and skipped with the server's why (neither failure nor
 * plain "Done"), failed with its why; a server older than RunEnd (no state) read from ok as before. Invented data.
 */
public class RunEndTest {
  private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
  /** 2026-12-05 18:26 UTC: 19:26 in Berlin. */
  private static final long NOW = 1796495160L;

  private static JSONObject end (boolean ok, String state, String reason, Object count, String unit) {
    JSONObject j = new JSONObject().put("at", NOW).put("ok", ok);
    if (state != null) j.put("state", state).put("reason", reason == null ? JSONObject.NULL : reason)
      .put("result", unit == null ? JSONObject.NULL : new JSONObject().put("count", count).put("unit", unit));
    return j;
  }

  /** A module's run as GET /api/v1/connect/ext/:id has it, parsed by the app's model. */
  private static Extensions.AtOk moduleRun (JSONObject lastRun) {
    JSONObject j = new JSONObject().put("id", "x-sample").put("title", "Sample").put("blurb", "").put("icon", JSONObject.NULL)
      .put("source", "builtin").put("account", JSONObject.NULL).put("order", JSONObject.NULL).put("facets", new JSONArray())
      .put("state", "connected").put("detail", "").put("on", true).put("needs", new JSONArray())
      .put("signin", new JSONObject().put("ways", new JSONArray()).put("login", JSONObject.NULL))
      .put("accounts", new JSONArray()).put("stores", new JSONArray())
      .put("runs", new JSONArray().put(new JSONObject().put("id", "sync").put("role", "sync").put("lastRun", lastRun).put("next", JSONObject.NULL)))
      .put("memory", JSONObject.NULL).put("backup", JSONObject.NULL).put("settings", new JSONArray()).put("actions", new JSONArray());
    return Extensions.extension(j).runs.get(0).last;
  }

  @Test public void aModuleRunSaysHowItEnded () {
    Extensions.AtOk done = moduleRun(end(true, "done", null, 12, "message"));
    assertEquals(RunEnd.State.DONE, done.end.state);
    assertEquals("Done 19:26 · 12 messages", done.end.line("19:26"));
    assertEquals("Done 19:26", moduleRun(end(true, "done", null, null, "item")).end.line("19:26"));

    Extensions.AtOk partial = moduleRun(end(false, "partial", "One feed did not answer.", 3, "item"));
    assertEquals(RunEnd.State.PARTIAL, partial.end.state);
    assertFalse("partly done is not a failure", partial.end.failed());
    assertEquals("Partly done 19:26 · 3 items: One feed did not answer.", partial.end.line("19:26"));

    Extensions.AtOk skipped = moduleRun(end(true, "skipped", "The backup is paused: resume it first.", 4, "chat"));
    assertEquals(RunEnd.State.SKIPPED, skipped.end.state);
    assertFalse(skipped.end.failed());
    // a skipped run did nothing: no count, even when one comes
    assertEquals("Skipped 19:26: The backup is paused: resume it first.", skipped.end.line("19:26"));

    Extensions.AtOk failed = moduleRun(end(false, "failed", "The service refused the saved sign-in.", null, null));
    assertTrue(failed.end.failed());
    assertEquals("Failed 19:26: The service refused the saved sign-in.", failed.end.line("19:26"));
  }

  @Test public void anOlderServerIsReadFromOk () {
    // no state: ok alone, as before RunEnd
    assertEquals(RunEnd.State.DONE, moduleRun(new JSONObject().put("at", NOW).put("ok", true)).end.state);
    Extensions.AtOk failed = moduleRun(new JSONObject().put("at", NOW).put("ok", false).put("reason", "Its sign-in ran out."));
    assertEquals(RunEnd.State.FAILED, failed.end.state);
    assertEquals("Failed 19:26: Its sign-in ran out.", failed.end.line("19:26"));
    // a state this app does not know: ok decides too
    assertEquals(RunEnd.State.DONE, moduleRun(end(true, "someday", null, null, null)).end.state);
    // a raw reason is never shown
    assertEquals("Failed: " + PlainReason.FAILED, moduleRun(end(false, "failed", "java.io.IOException: closed", null, null)).end.line(""));
    assertEquals("Skipped: your server didn't say why", moduleRun(end(true, "skipped", null, null, null)).end.line(""));
  }

  @Test public void aConnectorsLastRun () {
    // partial with ok false (its fetch failed after writing some): partly done, not failed
    Connect.Run partial = Connect.run(end(false, "partial", "The fetch stopped half-way.", 4, "item").put("message", "fetched some"));
    assertFalse(partial.end.failed());
    assertEquals("Partly done 19:26 · 4 items: The fetch stopped half-way.", partial.line("19:26"));
    assertEquals("Done 19:26 · 4 items", Connect.run(end(true, "done", null, 4, "item").put("message", "went well")).line("19:26"));
    assertEquals("Skipped 19:26: Paused.", Connect.run(end(true, "skipped", "Paused.", null, null)).line("19:26"));
    // nothing counted, or an older server: its own sentence as before
    assertEquals("19:26 · 3 requests to api.example.com",
      Connect.run(new JSONObject().put("at", NOW).put("ok", true).put("message", "3 requests to api.example.com")).line("19:26"));
    Connect.Run old = Connect.run(new JSONObject().put("at", NOW).put("ok", false).put("message", "timed out"));
    assertTrue(old.end.failed());
    assertEquals("19:26 · timed out", old.line("19:26"));
  }

  @Test public void aRunStartedHereEndsInTheSameWords () {
    assertEquals("Done 19:26 · 12 messages", ActionStatus.line(ActionStatus.of(RunEnd.of(end(true, "done", null, 12, "message"), true), NOW), NOW, BERLIN, true));
    ActionStatus partial = ActionStatus.of(RunEnd.of(end(false, "partial", "One feed did not answer.", 3, "item"), false), NOW);
    assertTrue(partial.isOver());
    assertFalse(partial.isFailure());
    assertEquals("Partly done 19:26 · 3 items: One feed did not answer.", ActionStatus.line(partial, NOW, BERLIN, true));
    ActionStatus skipped = ActionStatus.of(RunEnd.of(end(true, "skipped", "Paused.", null, null), true), NOW);
    assertTrue(skipped.isOver());
    assertFalse(skipped.isFailure());
    assertEquals("Skipped 19:26: Paused.", ActionStatus.line(skipped, NOW, BERLIN, true));
    ActionStatus failed = ActionStatus.of(RunEnd.of(end(false, "failed", "No answer.", null, null), false), NOW);
    assertTrue(failed.isFailure());
    assertEquals("Failed 19:26: No answer.", ActionStatus.line(failed, NOW, BERLIN, true));
  }
}
