package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

/** Settings ▸ Updates ▸ Local changes: server.local read as the contract has it, the page's words, the demo's actions. */
public class LocalChangesTest {
  private static final String LOCAL = "{\"changes\":["
    + "{\"id\":\"01-gmail-retry\",\"title\":\"Gmail retries\",\"reason\":\"Timeouts\",\"state\":\"applied\",\"detail\":null,\"date\":\"2026-11-12\"},"
    + "{\"id\":\"02-x\",\"title\":\"Quiet hours\",\"reason\":\"No 6 a.m. pings\",\"state\":\"blocked\",\"detail\":\"Scheduler rewritten\",\"date\":null},"
    + "{\"id\":\"03-y\",\"title\":\"Voice limit\",\"reason\":\"\",\"state\":\"retired\"},"
    + "{\"id\":\"04-z\",\"title\":\"\",\"reason\":\"r\",\"state\":\"dropped\"},"
    + "{\"title\":\"no id: left out\",\"state\":\"applied\"},"
    + "{\"id\":\"05-new\",\"title\":\"Later state\",\"state\":\"someday\"}],"
    + "\"waiting\":{\"release\":\"v1.4.0\",\"patch\":\"02-x\",\"detail\":\"conflict\"},\"drift\":true}";

  private static Updates parse (String local) throws Exception {
    String server = "{\"running\":\"v1.3.0\",\"latest\":\"v1.4.0\",\"newer\":true,\"checkedAt\":1,\"changes\":[],\"current\":null"
      + (local == null ? "" : ",\"local\":" + local) + "}";
    return Updates.parse("{\"server\":" + server + ",\"apps\":null}");
  }

  @After public void demoBack () {
    DemoUpdates.variant = DemoUpdates.Variant.BEHIND;
    DemoUpdates.reset();
  }

  @Test public void readsTheContract () throws Exception {
    LocalChanges l = parse(LOCAL).local;
    assertEquals(5, l.changes.size());
    assertEquals("01-gmail-retry", l.changes.get(0).id);
    assertEquals(LocalChanges.State.APPLIED, l.changes.get(0).state);
    assertNull(l.changes.get(0).detail);
    assertEquals("2026-11-12", l.changes.get(0).date);
    LocalChanges.Change blocked = l.changes.get(1);
    assertEquals(LocalChanges.State.BLOCKED, blocked.state);
    assertTrue(blocked.actionable());
    assertFalse(l.changes.get(0).actionable());
    assertEquals("Scheduler rewritten", blocked.detail);
    assertNull(blocked.date);
    assertEquals(LocalChanges.State.RETIRED, l.changes.get(2).state);
    assertEquals("04-z", l.changes.get(3).title); // no title: its id
    assertEquals(LocalChanges.State.DROPPED, l.changes.get(3).state);
    assertEquals(LocalChanges.State.UNKNOWN, l.changes.get(4).state);
    assertEquals("v1.4.0", l.waiting.release);
    assertTrue(l.drift);
    assertTrue(l.shown());
  }

  @Test public void aBlockedUpdateSaysSo () throws Exception {
    Updates u = parse(LOCAL);
    assertTrue(u.updateBlocked());
    assertEquals("v1.4.0 waiting: a local change conflicts", u.statusTitle());
    Updates free = parse("{\"changes\":[{\"id\":\"a\",\"title\":\"A\",\"state\":\"applied\"}],\"waiting\":null}");
    assertFalse(free.updateBlocked());
    assertEquals("Update available", free.statusTitle());
    assertFalse(parse(null).updateBlocked());
    LocalChanges.Change c = u.local.find("02-x");
    assertEquals("Update to v1.4.0 without “Quiet hours”?\n\nThe change stays until the update and is left out after it. "
      + "You can ask Suslik for it again later.", LocalChanges.dropQuestion(c, u.local.waiting));
  }

  @Test public void anOlderServerSendsNone () throws Exception {
    assertNull(parse(null).local);
    assertNull(Updates.unsupported().local);
    assertNull(Updates.parse("{\"server\":null,\"apps\":null}").local);
    LocalChanges empty = parse("{\"changes\":[],\"waiting\":null,\"drift\":false}").local;
    assertTrue(empty.changes.isEmpty());
    assertNull(empty.waiting);
    assertFalse(empty.shown());
    assertNull(empty.waitingLine());
  }

  @Test public void words () throws Exception {
    LocalChanges l = parse(LOCAL).local;
    assertEquals("5 local changes", l.countLine());
    assertEquals("1 local change", parse("{\"changes\":[{\"id\":\"a\",\"title\":\"A\",\"state\":\"applied\"}]}").local.countLine());
    assertEquals("Update to v1.4.0 is waiting: Quiet hours conflicts with it", l.waitingLine());
    assertEquals("Applied", LocalChanges.stateLabel(LocalChanges.State.APPLIED));
    assertEquals("In the release now", LocalChanges.stateLabel(LocalChanges.State.RETIRED));
    assertEquals("Blocks the update", LocalChanges.stateLabel(LocalChanges.State.BLOCKED));
    assertEquals("Left out at the next update", LocalChanges.stateLabel(LocalChanges.State.DROPPED));
    assertEquals("", LocalChanges.stateLabel(LocalChanges.State.UNKNOWN));
    assertEquals("Code was changed outside the list of local changes", LocalChanges.DRIFT);
    assertEquals("{\"action\":\"drop\"}", LocalChanges.actionBody(LocalChanges.DROP));
    assertEquals("Only the server's owner can do this", LocalChanges.refused(403, "owner_only"));
    assertEquals("This change is no longer on the server", LocalChanges.refused(404, ""));
    assertEquals("Only a change that blocks the update can be changed", LocalChanges.refused(409, ""));
    assertEquals("Couldn't reach the server", LocalChanges.refused(0, " "));
  }

  @Test public void demoShowsAppliedRetiredAndBlockedWithWaiting () throws Exception {
    DemoUpdates.variant = DemoUpdates.Variant.BEHIND;
    LocalChanges l = Updates.parse(DemoUpdates.answer(1_795_000_000_000L)).local;
    assertEquals(3, l.changes.size());
    assertEquals(LocalChanges.State.BLOCKED, l.find(DemoUpdates.BLOCKED_ID).state);
    assertEquals(DemoUpdates.BLOCKED_ID, l.waiting.patch);
    assertEquals("v1.3.0", l.waiting.release);
    assertEquals(LocalChanges.State.APPLIED, l.find("01-gmail-retry").state);
    assertEquals(LocalChanges.State.RETIRED, l.find("03-voice-wake").state);
    DemoUpdates.variant = DemoUpdates.Variant.CURRENT;
    LocalChanges current = Updates.parse(DemoUpdates.answer(1_795_000_000_000L)).local;
    assertNull(current.waiting);
    assertEquals(LocalChanges.State.RETIRED, current.find("03-voice-wake").state);
  }

  @Test public void demoActionsAnswerAsTheServer () throws Exception {
    DemoUpdates.variant = DemoUpdates.Variant.BEHIND;
    assertEquals(404, ((SusException) DemoUpdates.act("nope", LocalChanges.actionBody(LocalChanges.DROP))).code);
    assertEquals(409, ((SusException) DemoUpdates.act("01-gmail-retry", LocalChanges.actionBody(LocalChanges.DROP))).code);
    assertEquals("{\"ok\":true}", DemoUpdates.act(DemoUpdates.BLOCKED_ID, LocalChanges.actionBody(LocalChanges.REWORK)));
    assertEquals(LocalChanges.State.BLOCKED, Updates.parse(DemoUpdates.answer(1L)).local.find(DemoUpdates.BLOCKED_ID).state);
    assertEquals("{\"ok\":true}", DemoUpdates.act(DemoUpdates.BLOCKED_ID, LocalChanges.actionBody(LocalChanges.DROP)));
    LocalChanges after = Updates.parse(DemoUpdates.answer(1L)).local;
    assertEquals(LocalChanges.State.DROPPED, after.find(DemoUpdates.BLOCKED_ID).state);
    assertNull(after.waiting);
    assertEquals(409, ((SusException) DemoUpdates.act(DemoUpdates.BLOCKED_ID, LocalChanges.actionBody(LocalChanges.DROP))).code);
  }
}
