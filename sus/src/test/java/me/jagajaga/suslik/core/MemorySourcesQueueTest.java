package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

/**
 * A source's setup offline (owner: "all apps must be fast and work offline with cache"): what waits (one
 * per source and setting, the newest; Back up now and Feed now once each; removing never), the page drawing it as set
 * and marked as waiting, a newer change surviving the older one's answer, the queue kept across restarts, which
 * failures mean "offline", and the lines saying how old the kept answer is.
 */
// feature: memory.sources
public class MemorySourcesQueueTest {
  private static final long T = 1_795_686_862_000L;

  @After public void online () {
    DemoMemorySources.reset();
  }

  private static MemorySources.Source demo (String id) throws Exception {
    return MemorySources.parseAll((String) DemoMemorySources.answer("GET", MemorySources.PATH, null)).get(id);
  }

  private static List<String> keys (MemorySourcesQueue q) {
    List<String> out = new java.util.ArrayList<>();
    for (MemorySourcesQueue.Item i : q.items()) out.add(i.key + "=" + i.body);
    return out;
  }

  @Test public void gmailAccountChangesWaitAndApplyIndependently () throws Exception {
    MemorySources.Source gmail = demo("gmail");
    assertEquals(2, gmail.backup.accountChoices.size());
    MemorySources.BackupAccount first = gmail.backup.accountChoices.get(0);
    MemorySources.BackupAccount second = gmail.backup.accountChoices.get(1);
    MemorySourcesQueue q = new MemorySourcesQueue();
    MemorySources.Request off = MemorySources.setGmailAccount(first, false);
    assertEquals("PUT", off.method);
    assertEquals("/api/v1/memory/sources/gmail", off.path);
    org.json.JSONObject choice = new org.json.JSONObject(off.body).getJSONObject("backupAccount");
    assertEquals(first.label, choice.getString("label"));
    assertFalse(choice.getBoolean("enabled"));
    q.add(off, T);
    q.add(MemorySources.setGmailAccount(second, false), T + 1);
    q.add(MemorySources.setGmailAccount(first, true), T + 2);
    assertEquals(2, q.waiting("gmail").size());
    q.apply(gmail);
    assertTrue(first.enabled);
    assertFalse(second.enabled);
    MemorySources.Source result = MemorySources.parseSource((String) DemoMemorySources.answer(off.method, off.path, off.body));
    assertFalse(result.backup.accountChoices.get(0).enabled);
    assertTrue(result.backup.accountChoices.get(1).enabled);
  }

  @Test public void olderServersKeepReadOnlyAccounts () throws Exception {
    MemorySources.Source gmail = MemorySources.parseSource("{\"id\":\"gmail\",\"backup\":{\"accounts\":[\"a@example.org\"]}}");
    assertTrue(gmail.backup.accountChoices.isEmpty());
    assertEquals(Collections.singletonList("a@example.org"), gmail.backup.accounts);
    assertTrue(MemorySources.backupRows(gmail).contains(MemorySources.BackupRow.ACCOUNTS));
  }

  @Test public void whatWaitsAndWhatNever () {
    MemorySourcesQueue q = new MemorySourcesQueue();
    assertTrue(q.add(MemorySources.setMemory("telegram", false), T));
    assertTrue(q.add(MemorySources.setSince("telegram", "2018-01-01"), T + 1));
    assertTrue(q.add(MemorySources.act("telegram", MemorySources.BACKUP_NOW), T + 2));
    // a second flip of the same switch replaces the first: only where it ends up is sent
    assertTrue(q.add(MemorySources.setMemory("telegram", true), T + 3));
    assertTrue(q.add(MemorySources.act("telegram", MemorySources.BACKUP_NOW), T + 4));
    // (each in the order of its newest change: they go out in the order he made them)
    assertEquals(Arrays.asList("telegram:since={\"since\":\"2018-01-01\"}", "telegram:memory={\"memory\":true}", "telegram:backup-now={}"), keys(q));
    assertEquals(new TreeSet<>(Arrays.asList("memory", "since", "backup-now")), q.waiting("telegram"));
    assertEquals(Collections.emptySet(), q.waiting("gmail"));
    // removing needs the server: never kept to send later
    MemorySources.Source tg = new MemorySources.Source();
    tg.id = "telegram";
    tg.episodes = 10;
    assertFalse(MemorySourcesQueue.queueable(MemorySources.remove(tg)));
    assertFalse(q.add(MemorySources.remove(tg), T + 5));
    assertEquals(3, q.items().size());
  }

  @Test public void theServersAnswerTakesOnlyThatChange () {
    MemorySourcesQueue q = new MemorySourcesQueue();
    q.add(MemorySources.setMemory("gmail", false), T);
    MemorySourcesQueue.Item sent = q.items().get(0);
    // he flipped it back while the first was on its way: the newer one still waits
    q.add(MemorySources.setMemory("gmail", true), T + 10);
    q.done(sent);
    assertEquals(Collections.singletonList("gmail:memory={\"memory\":true}"), keys(q));
    q.done(q.items().get(0));
    assertTrue(q.isEmpty());
  }

  @Test public void thePageDrawsWhatWaits () throws Exception {
    MemorySourcesQueue q = new MemorySourcesQueue();
    q.add(MemorySources.setMemory("telegram", false), T);
    q.add(MemorySources.setSince("telegram", "2018-01-01"), T);
    q.add(MemorySources.setPriority("telegram", "high"), T);
    q.add(MemorySources.setBackup("telegram", false), T);
    q.add(MemorySources.setMemory("gmail", false), T);
    MemorySources.Source tg = q.apply(demo("telegram"));
    assertFalse(tg.memory.on);
    assertEquals("off", tg.status);
    assertFalse(tg.memory.canFeedNow);
    assertEquals("2018-01-01", tg.memory.since);
    assertEquals("high", tg.memory.priority);
    assertFalse(tg.backup.on);
    assertFalse(tg.backup.canRunNow);
    // stale with feeding off: its state is off at once, as the server will say; its switch is what turns it back on
    // (no second "Turn on" under a why)
    DemoConnect.INSTANCE.demoImported("telegram");
    try {
      MemorySources.Source behind = q.apply(demo("telegram"));
      assertEquals("off", behind.state.feed);
      assertEquals(Boolean.FALSE, behind.state.on);
      assertEquals("Off · 24,680 conversations in memory", MemorySources.headerLines(behind, null).split("\n")[0]);
      assertFalse(MemorySources.sections(behind).contains(MemorySources.Section.BEHIND));
      assertNull(MemorySources.fix(behind));
    } finally {
      DemoConnect.INSTANCE.reset();
    }
    // Everything again: the start date cleared
    q.add(MemorySources.setSince("telegram", null), T + 1);
    assertNull(q.apply(demo("telegram")).memory.since);
    // a setting a source does not offer changes nothing (Gmail has no start date)
    q.add(MemorySources.setSince("gmail", "2018-01-01"), T);
    assertNull(q.apply(demo("gmail")).memory.since);
    assertNull(q.apply(null));
  }

  @Test public void keptAcrossRestarts () {
    MemorySourcesQueue q = new MemorySourcesQueue();
    q.add(MemorySources.setPriority("whatsapp", "low"), T);
    q.add(MemorySources.act("gmail", MemorySources.FEED_NOW), T + 1);
    MemorySourcesQueue back = MemorySourcesQueue.parse(q.toJson());
    assertEquals(keys(q), keys(back));
    assertEquals(T + 1, back.items().get(1).at);
    assertEquals("POST /api/v1/memory/sources/gmail/feed-now {}", back.items().get(1).request().toString());
    assertTrue(MemorySourcesQueue.parse("not json").isEmpty());
    assertTrue(MemorySourcesQueue.parse(null).isEmpty());
    // only the sources' own paths are ever sent from it
    assertTrue(MemorySourcesQueue.parse("[{\"key\":\"x:y\",\"method\":\"POST\",\"path\":\"/api/v1/chats\",\"body\":\"{}\"}]").isEmpty());
  }

  @Test public void offlineIsALostConnectionNotARefusal () throws Exception {
    assertTrue(MemorySourcesQueue.unreachable(0));
    assertTrue(MemorySourcesQueue.unreachable(502));
    assertTrue(MemorySourcesQueue.unreachable(504));
    assertFalse(MemorySourcesQueue.unreachable(400));
    assertFalse(MemorySourcesQueue.unreachable(409));
    assertFalse(MemorySourcesQueue.unreachable(501));
    DemoMemorySources.setOffline(true);
    Object r = DemoMemorySources.answer("PUT", MemorySources.path("telegram"), "{\"memory\":false}");
    assertTrue(r instanceof SusException);
    assertTrue(MemorySourcesQueue.unreachable(((SusException) r).code));
    DemoMemorySources.setOffline(false);
    assertTrue(DemoMemorySources.answer("GET", MemorySources.PATH, null) instanceof String);
  }

  @Test public void words () {
    assertNull(MemorySourcesQueue.freshness(T - 60_000, T, false));
    assertEquals("Updated 20 min ago", MemorySourcesQueue.freshness(T - 20 * 60_000, T, false));
    assertEquals("Offline · updated just now", MemorySourcesQueue.freshness(T - 10_000, T, true));
    assertEquals("Offline · updated 3 h ago", MemorySourcesQueue.freshness(T - 3 * 3_600_000, T, true));
    assertEquals("Offline · updated 2 days ago", MemorySourcesQueue.freshness(T - 2 * 86_400_000L, T, true));
    assertEquals("Paused: what is in memory stays · waiting to send", MemorySourcesQueue.pending("Paused: what is in memory stays"));
    MemorySources.Backup b = new MemorySources.Backup();
    assertEquals("Back up now: waits for a connection", MemorySourcesQueue.pendingAction(MemorySources.BACKUP_NOW, b));
    b.word = "sync";
    assertEquals("Sync now: waits for a connection", MemorySourcesQueue.pendingAction(MemorySources.BACKUP_NOW, b));
    assertEquals("Removing needs your server online.", MemorySourcesQueue.removeNeedsServer());
    assertEquals("Paused · waiting to send", MemorySourcesQueue.pending(MemorySourcesQueue.onOff(false)));
  }
}
