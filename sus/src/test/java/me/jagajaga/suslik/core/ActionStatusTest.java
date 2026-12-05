package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * The action line (ActionStatus.line), the one way every "do it now" says where it stands: "Done" never renders
 * without what it did, the asking ("done · started") is never shown as done, an unknown state never renders raw, and
 * a failure always says why in plain words.
 */
public class ActionStatusTest {
  private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
  /** 2026-12-05 18:26 UTC: 19:26 in Berlin. */
  private static final long NOW = 1796495160L;

  private static String line (ActionStatus s) {
    return ActionStatus.line(s, NOW, BERLIN, true);
  }

  /** Every state the server can send, with every kind of message and count, plus states this app does not know. */
  private static List<ActionStatus> everything () {
    List<ActionStatus> out = new ArrayList<>();
    String[] states = {"queued", "running", "done", "failed", "", "weird_state", "cancelled", "DONE", null};
    String[] messages = {"", "started", "Started", "12 new days", "HTTP 502", "java.io.IOException: closed", null};
    long[] added = {-1, 0, 1, 12};
    for (String st : states) for (String m : messages) for (long a : added) {
      out.add(ActionStatus.of(st, NOW - 60, NOW - 120, m, a, "day", "days"));
    }
    out.add(ActionStatus.done(NOW, null));
    out.add(ActionStatus.done(NOW, ""));
    out.add(ActionStatus.failed(NOW, null));
    out.add(ActionStatus.noAnswer(NOW - 1800));
    return out;
  }

  /** "Done" only from a result: never for the asking (an older server's "done · started"), never "· started". */
  @Test public void doneComesOnlyFromAResult () {
    for (ActionStatus s : everything()) {
      String l = line(s);
      assertFalse("the asking shown as done: " + l, l.toLowerCase().matches(".*done.*started.*"));
      if (l.startsWith("Done")) assertEquals(l, ActionStatus.Phase.DONE, s.phase);
      if (l.startsWith("Done") && l.contains(" · ")) assertFalse("a raw text as a result: " + l, PlainReason.isRaw(l.substring(l.indexOf(" · ") + 3)));
    }
  }

  @Test public void anUnknownStateNeverRendersRaw () {
    for (String st : new String[] {"weird_state", "cancelled", "DONE", ""}) {
      String l = line(ActionStatus.of(st, NOW, 0, "", -1, "day", "days"));
      assertFalse(l, l.contains(st.isEmpty() ? "\u0000" : st));
      assertEquals("Asking your server…", l);
    }
  }

  @Test public void aFailureAlwaysSaysWhyPlainly () {
    for (ActionStatus s : everything()) {
      if (s.phase != ActionStatus.Phase.FAILED) continue;
      String l = line(s);
      assertTrue(l, l.startsWith("Failed 19:2") && l.length() > "Failed 19:25: ".length());
      assertFalse("raw failure text: " + l, PlainReason.isRaw(l.substring(l.indexOf(": ") + 2)));
    }
  }

  @Test public void theLifecycleInWords () {
    assertEquals("Queued, starts within a minute", line(ActionStatus.of("queued", NOW, 0, "", -1, "day", "days")));
    assertEquals("Running since 19:24", line(ActionStatus.of("running", NOW, NOW - 120, "", -1, "day", "days")));
    assertEquals("Done 19:26 · added 12 days", line(ActionStatus.of("done", NOW, 0, "", 12, "day", "days")));
    assertEquals("Done 19:26 · nothing new", line(ActionStatus.of("done", NOW, 0, "", 0, "day", "days")));
    // not counted (suslik#11: result.count null): plain "Done", as Mac and iPhone say it
    assertEquals("Done 19:26", line(ActionStatus.done(NOW, null)));
    // an older server's "done · started" is the asking: started, its result still to come
    assertEquals("Started 19:26", line(ActionStatus.of("done", NOW, 0, "started", -1, "day", "days")));
    assertEquals("Failed 19:26: no network on the server", line(ActionStatus.failed(NOW, "no network on the server")));
    assertEquals("Failed 19:26: That didn't work. Try again.", line(ActionStatus.failed(NOW, "java.io.IOException: closed")));
    assertEquals("Failed 19:26: your server didn't say why", line(ActionStatus.failed(NOW, "")));
  }
}
