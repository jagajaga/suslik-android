package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import me.jagajaga.suslik.core.MemorySources.BackupRow;
import me.jagajaga.suslik.core.MemorySources.MemoryRow;
import me.jagajaga.suslik.core.MemorySources.Section;

/**
 * Memory ▸ a source's setup page (suslik docs/API.md "Memory sources"): every source read, the page offering only what
 * the source says it offers (the switch only for a source fed by a job, the start date and priority only where
 * offered, the backup's words, Gmail's mail filter as its own part, "other" removing namespace by namespace), the
 * requests each control sends, the confirmation's words naming the episodes, the action lines, and the demo server.
 */
// feature: memory.sources
public class MemorySourcesTest {
  private static final ZoneId ZONE = ZoneId.of("Europe/Berlin");
  /** 2026-11-26 09:50 UTC. */
  private static final long NOW = 1_795_686_600L;

  @After public void forget () {
    DemoMemorySources.reset();
    DemoGraphs.setHealthFresh(false);
  }

  private static MemorySources.All demo () throws Exception {
    return MemorySources.parseAll((String) DemoMemorySources.answer("GET", MemorySources.PATH, null));
  }

  private static final String TELEGRAM = "{\"id\":\"telegram\",\"label\":\"Telegram\",\"kind\":\"graph\",\"status\":\"stale\",\"how\":\"Backed up daily.\","
    + "\"episodes\":64000,\"oldest\":\"2015-01-01\",\"newest\":\"2026-11-25\","
    + "\"memory\":{\"on\":true,\"since\":null,\"sinceOffered\":true,\"priority\":\"normal\",\"waitsFor\":null,\"schedule\":\"daily at 13:00\","
    + "\"lastRun\":{\"at\":1795611600,\"ok\":true,\"running\":false,\"message\":\"\"},\"canFeedNow\":true,\"canRemove\":true},"
    + "\"backup\":{\"word\":\"backup\",\"on\":true,\"schedule\":\"daily at 12:00\",\"lastRun\":{\"at\":1795608000,\"ok\":false,\"running\":false,\"message\":\"no network\"},"
    + "\"newest\":\"2026-11-25\",\"canRunNow\":true},"
    + "\"scope\":[{\"id\":\"groups\",\"label\":\"Groups of up to 25 people\",\"rule\":\"Groups with more than 25 people are not backed up (your rule).\",\"value\":\"80\"}],"
    + "\"behind\":{\"reason\":\"backup-failed\",\"text\":\"The last backup failed: no network.\",\"fix\":{\"action\":\"backup-now\",\"label\":\"Back up now\"}},"
    + "\"connection\":{\"id\":\"telegram\",\"title\":\"Telegram account\"},\"upload\":null,\"notes\":[\"The schedule is fixed.\"],\"namespaces\":[],"
    + "\"actions\":{\"backup-now\":{\"id\":\"a1\",\"state\":\"running\",\"message\":\"\",\"at\":1795686540},\"feed-now\":null,\"remove\":null}}";

  @Test public void readsASource () throws Exception {
    MemorySources.Source s = MemorySources.parseSource(TELEGRAM);
    assertEquals("telegram", s.id);
    assertEquals(64_000, s.episodes);
    assertTrue(s.memory.on);
    assertNull(s.memory.since);
    assertTrue(s.memory.sinceOffered);
    assertEquals("normal", s.memory.priority);
    assertEquals("daily at 13:00", s.memory.schedule);
    assertEquals(1_795_611_600L, s.memory.lastRun.at);
    assertFalse(s.backup.lastRun.ok);
    assertEquals("no network", s.backup.lastRun.message);
    assertEquals("backup-now", s.behind.fix.action);
    assertEquals("Groups with more than 25 people are not backed up (your rule).", s.scope.get(0).rule);
    assertEquals("running", s.actions.get("backup-now").state);
    assertNull(s.actions.get("remove"));
    assertTrue(MemorySources.busy(s));
    // an action's answer carries the source
    MemorySources.Source fromAction = MemorySources.parseSource("{\"request\":{\"id\":\"x\",\"state\":\"queued\"},\"source\":" + TELEGRAM + "}");
    assertEquals("telegram", fromAction.id);
    // a fed-by-hand source: no switch
    MemorySources.Source notes = MemorySources.parseSource("{\"id\":\"notes\",\"kind\":\"graph\",\"memory\":{\"on\":null,\"sinceOffered\":false,\"priority\":null,\"canRemove\":true}}");
    assertNull(notes.memory.on);
    assertNull(notes.memory.priority);
  }

  @Test public void readsTheDemosEverySource () throws Exception {
    MemorySources.All all = demo();
    // the server's order (no fixed order on the phone): the connectors' sources after the built-in ones
    assertEquals(Arrays.asList("telegram", "whatsapp", "gmail", "meetings", "calendar", "contacts", "location", "notes", "garmin", "slack", "cx-oura", "cx-my-weather", "other"),
      all.sources.stream().map(s -> s.id).collect(java.util.stream.Collectors.toList()));
    MemorySources.Source wa = all.get("whatsapp");
    assertEquals(3, wa.backup.phones.size());
    assertTrue(wa.backup.phones.get(0).needsKey);
    assertFalse(wa.backup.phones.get(2).needsKey);
    MemorySources.Source gmail = all.get("gmail");
    assertEquals(Arrays.asList("me@example.org", "work@example.com"), gmail.backup.accounts);
    MemorySources.Scope dropped = gmail.scope.get(2);
    assertEquals("dropped", dropped.id);
    assertEquals(8, dropped.counts.size());
    assertEquals(5000, dropped.counts.get(0).threads);
    assertTrue(gmail.scope.get(1).isParagraph());
    assertEquals("timeline", all.get("location").upload.kind);
    assertEquals(2, all.get("other").namespaces.size());
    assertEquals("sync", all.get("calendar").backup.word);
    // joined with the demo's data health: its counts and status, as the server joins graphs.js's
    assertEquals(13_579, gmail.episodes);
    assertEquals("ok", gmail.status);
    assertEquals(25, all.get("other").episodes);
  }

  @Test public void thePageOffersOnlyWhatTheSourceSays () throws Exception {
    MemorySources.All all = demo();
    assertEquals(Arrays.asList(Section.HEADER, Section.MEMORY, Section.BACKUP, Section.SCOPE, Section.CONNECTION, Section.NOTES, Section.DANGER),
      MemorySources.sections(all.get("telegram")));
    // Gmail's filter is a part of its own
    assertEquals(Arrays.asList(Section.HEADER, Section.MEMORY, Section.BACKUP, Section.SCOPE, Section.FILTER, Section.CONNECTION, Section.NOTES, Section.DANGER),
      MemorySources.sections(all.get("gmail")));
    // no backup for meetings, no memory for what is read directly, nothing but its notes for Slack
    assertEquals(Arrays.asList(Section.HEADER, Section.MEMORY, Section.CONNECTION, Section.NOTES, Section.DANGER), MemorySources.sections(all.get("meetings")));
    assertEquals(Arrays.asList(Section.HEADER, Section.BACKUP, Section.CONNECTION, Section.NOTES), MemorySources.sections(all.get("calendar")));
    assertEquals(Arrays.asList(Section.HEADER, Section.NOTES), MemorySources.sections(all.get("slack")));
    assertEquals(Arrays.asList(Section.HEADER, Section.MEMORY, Section.SCOPE, Section.UPLOAD, Section.NOTES, Section.DANGER), MemorySources.sections(all.get("location")));
    // fed by hand: no switch, no schedule, nothing to run; it can still be removed
    assertEquals(Arrays.asList(Section.HEADER, Section.SCOPE, Section.NOTES, Section.DANGER), MemorySources.sections(all.get("notes")));
    // other: each namespace its own Remove, no danger zone for all of it
    assertEquals(Arrays.asList(Section.HEADER, Section.NAMESPACES, Section.NOTES), MemorySources.sections(all.get("other")));

    assertEquals(Arrays.asList(MemoryRow.SWITCH, MemoryRow.SINCE, MemoryRow.PRIORITY, MemoryRow.LAST_RUN, MemoryRow.FEED_NOW), MemorySources.memoryRows(all.get("telegram")));
    assertEquals(Arrays.asList(MemoryRow.SWITCH, MemoryRow.PRIORITY, MemoryRow.LAST_RUN, MemoryRow.FEED_NOW), MemorySources.memoryRows(all.get("gmail")));
    assertEquals(Arrays.asList(MemoryRow.SWITCH, MemoryRow.LAST_RUN, MemoryRow.FEED_NOW), MemorySources.memoryRows(all.get("meetings")));
    assertEquals(Collections.emptyList(), MemorySources.memoryRows(all.get("calendar")));
    assertEquals(Arrays.asList(BackupRow.SWITCH, BackupRow.LAST_RUN, BackupRow.NEWEST, BackupRow.PHONE, BackupRow.PHONE, BackupRow.PHONE, BackupRow.RUN_NOW),
      MemorySources.backupRows(all.get("whatsapp")));
    assertEquals(Arrays.asList(BackupRow.SWITCH, BackupRow.LAST_RUN, BackupRow.ACCOUNTS, BackupRow.RUN_NOW), MemorySources.backupRows(all.get("gmail")));

    // waits for a higher priority: its line; behind: its part
    MemorySources.Source tg = MemorySources.parseSource(TELEGRAM.replace("\"waitsFor\":null", "\"waitsFor\":\"whatsapp\""));
    assertTrue(MemorySources.memoryRows(tg).contains(MemoryRow.WAITS));
    assertEquals(Section.BEHIND, MemorySources.sections(tg).get(1));
    // switched off: no Feed now; paused backup: no Back up now
    MemorySources.Source off = MemorySources.parseSource(TELEGRAM.replace("\"canFeedNow\":true", "\"canFeedNow\":false").replace("\"canRunNow\":true", "\"canRunNow\":false"));
    assertFalse(MemorySources.memoryRows(off).contains(MemoryRow.FEED_NOW));
    assertFalse(MemorySources.backupRows(off).contains(BackupRow.RUN_NOW));
  }

  @Test public void eachControlSendsItsRequest () throws Exception {
    assertEquals("PUT /api/v1/memory/sources/telegram {\"memory\":false}", MemorySources.setMemory("telegram", false).toString());
    assertEquals("PUT /api/v1/memory/sources/telegram {\"backup\":true}", MemorySources.setBackup("telegram", true).toString());
    assertEquals("PUT /api/v1/memory/sources/telegram {\"since\":\"2018-01-01\"}", MemorySources.setSince("telegram", "2018-01-01").toString());
    assertEquals("PUT /api/v1/memory/sources/telegram {\"since\":null}", MemorySources.setSince("telegram", null).toString());
    assertEquals("PUT /api/v1/memory/sources/gmail {\"priority\":\"low\"}", MemorySources.setPriority("gmail", "low").toString());
    assertEquals("POST /api/v1/memory/sources/gmail/feed-now {}", MemorySources.act("gmail", MemorySources.FEED_NOW).toString());
    MemorySources.Source tg = MemorySources.parseSource(TELEGRAM);
    assertEquals("POST /api/v1/memory/sources/telegram/remove {\"episodes\":64000}", MemorySources.remove(tg).toString());
    MemorySources.Source other = demo().get("other");
    MemorySources.Request ns = MemorySources.remove(other, other.namespaces.get(0));
    assertEquals("POST /api/v1/memory/sources/other/remove", ns.method + " " + ns.path);
    JSONObject body = new JSONObject(ns.body);
    assertEquals("scratch", body.getJSONArray("namespaces").getString(0));
    assertEquals(1, body.getJSONArray("namespaces").length());
    assertEquals(19, body.getLong("episodes"));
    // the behind fix, each kind
    String[][] fixes = {{"memory-on", "PUT /api/v1/memory/sources/telegram {\"memory\":true}"}, {"backup-on", "PUT /api/v1/memory/sources/telegram {\"backup\":true}"},
      {"backup-now", "POST /api/v1/memory/sources/telegram/backup-now {}"}, {"feed-now", "POST /api/v1/memory/sources/telegram/feed-now {}"}};
    for (String[] f : fixes) {
      MemorySources.Source s = MemorySources.parseSource(TELEGRAM.replace("\"action\":\"backup-now\"", "\"action\":\"" + f[0] + "\""));
      assertEquals(f[0], f[1], MemorySources.fix(s).toString());
    }
    assertNull(MemorySources.fix(MemorySources.parseSource(TELEGRAM.replace("\"action\":\"backup-now\"", "\"action\":\"reboot\""))));
    assertNull(MemorySources.fix(demo().get("gmail")));
  }

  @Test public void theConfirmationNamesTheEpisodes () throws Exception {
    MemorySources.Source tg = MemorySources.parseSource(TELEGRAM);
    assertEquals("Remove 64,000 episodes of Telegram from memory? Feeding stops. The backup is kept: turning feeding back on feeds it all again, which takes time and AI budget.",
      MemorySources.removeQuestion(tg, false));
    assertEquals("Удалить 64\u00a0000 эпизодов источника «Telegram» из памяти? Передача в память остановится. Бэкап сохранится: если снова включить передачу, всё передастся заново, а это время и бюджет ИИ.",
      MemorySources.removeQuestion(tg, true));
    MemorySources.All all = demo();
    // no backup: nothing said to be kept
    assertEquals("Remove 321 episodes of Recorded meetings from memory? Feeding stops. Turning feeding back on feeds it all again, which takes time and AI budget.",
      MemorySources.removeQuestion(all.get("meetings"), false));
    // fed by hand: no feeding to stop
    assertEquals("Remove 1,234 episodes of Notes and diary from memory? They come back only when fed again by hand.", MemorySources.removeQuestion(all.get("notes"), false));
    assertEquals("Remove 19 episodes in scratch from memory? They are deleted from the graph for good: there is no backup of them.",
      MemorySources.removeNamespaceQuestion(all.get("other").namespaces.get(0), false));
  }

  @Test public void sheetLinesNeverLeaveAWordAlone () throws Exception {
    String q = MemorySources.lines(MemorySources.removeQuestion(MemorySources.parseSource(TELEGRAM), false), MemorySources.SHEET_LINE);
    for (String line : q.split("\n")) {
      assertTrue(line, line.length() <= MemorySources.SHEET_LINE);
      assertTrue(line, line.trim().contains(" "));
    }
    assertEquals(MemorySources.removeQuestion(MemorySources.parseSource(TELEGRAM), false), q.replace('\n', ' '));
    // "budget." was alone at 1080 px: it takes "AI" with it
    assertEquals("aaaa bbbb\ncccc dd", MemorySources.lines("aaaa bbbb cccc dd", 14));
    assertEquals("one\ntwo three", MemorySources.lines("one\ntwo three", 20));
    for (String line : MemorySources.priorityQuestion(false).split("\n")) assertTrue(line, line.length() <= MemorySources.SHEET_LINE && line.contains(" "));
    for (String line : MemorySources.priorityQuestion(true).split("\n")) assertTrue(line, line.length() <= MemorySources.SHEET_LINE && line.contains(" "));
  }

  @Test public void linesFollowTheScreen () {
    assertEquals(43, MemorySources.lineWidth(360, false));
    assertEquals(50, MemorySources.lineWidth(411, false));
    assertEquals(39, MemorySources.lineWidth(360, true));
    assertEquals(46, MemorySources.lineWidth(411, true));
    assertEquals(72, MemorySources.lineWidth(1280, false));
    // the sheet's fixed width fits the narrowest phone
    assertTrue(MemorySources.SHEET_LINE <= MemorySources.lineWidth(360, true));
  }

  @Test public void words () throws Exception {
    assertEquals(Arrays.asList("Up to date", "Behind", "Off", "Read directly", "As written"),
      Arrays.asList(MemorySources.status("ok", false), MemorySources.status("stale", false), MemorySources.status("off", false),
        MemorySources.status("outside", false), MemorySources.status("manual", false)));
    MemorySources.Source tg = MemorySources.parseSource(TELEGRAM);
    assertEquals("Behind · 64,000 episodes in memory\n1 Jan 2015 – 25 Nov", MemorySources.headerLines(tg, "2026-11-26", false));
    assertEquals("Отстаёт · 64\u00a0000 эпизодов в памяти\n1 янв. 2015 – 25 нояб.", MemorySources.headerLines(tg, "2026-11-26", true));
    // read directly: no count, no range
    assertEquals("Read directly", MemorySources.headerLines(demo().get("calendar"), "2026-11-26", false));
    assertEquals("Back up now", MemorySources.runNow(tg.backup, false));
    assertEquals("Sync now", MemorySources.runNow(demo().get("calendar").backup, false));
    assertEquals("Sync", MemorySources.backupHeader(demo().get("calendar").backup, false));
    assertEquals("Back up now", MemorySources.fixLabel(tg, false));
    assertEquals("Сделать бэкап сейчас", MemorySources.fixLabel(tg, true));
    assertEquals("Everything", MemorySources.sinceValue(null, false));
    assertEquals("1 Jan 2018", MemorySources.sinceValue("2018-01-01", false));
    // a date never breaks across lines in a sentence ("18 / Nov." at 1080 px)
    assertEquals("The backup found nothing newer than 18\u00a0Nov.", MemorySources.keepDatesWhole("The backup found nothing newer than 18 Nov."));
    assertEquals("from 1\u00a0Mar\u00a02015 to 3\u00a0нояб.", MemorySources.keepDatesWhole("from 1 Mar 2015 to 3 нояб."));
    assertEquals("ежедневно в 13:00", MemorySources.schedule("daily at 13:00", true));
    assertEquals("каждые 15 минут", MemorySources.schedule("every 15 minutes", true));
    assertEquals("каждые 30 минут", MemorySources.schedule("every 30 minutes", true));
    assertEquals("каждый час", MemorySources.schedule("hourly", true));
    assertEquals("daily at 13:00", MemorySources.schedule("daily at 13:00", false));
    assertEquals("Paused: what is in memory stays", MemorySources.memorySwitchLine(tg.memory, false, false));
    assertEquals("daily at 13:00", MemorySources.memorySwitchLine(tg.memory, true, false));
    // 1795608000 = 25 Nov 2026 12:00 UTC, 13:00 in Berlin
    assertEquals("Failed 25 Nov, 13:00: no network", MemorySources.lastRun(tg.backup.lastRun, NOW, ZONE, true, false));
    MemorySources.Run running = new MemorySources.Run();
    running.running = true;
    assertEquals("Running now", MemorySources.lastRun(running, NOW, ZONE, true, false));
    MemorySources.Phone p = demo().get("whatsapp").backup.phones.get(0);
    p.backupDate = "2026-11-20";
    assertEquals("Backed up 20 Nov · needs its 64-digit key", MemorySources.phoneLine(p, "2026-11-26", false));
    assertEquals("Waits for WhatsApp, which has a higher priority", MemorySources.waits("WhatsApp", false));
    // the filter: a paragraph is its rule; the left-out row its counts by reason, one a line
    MemorySources.Source gmail = demo().get("gmail");
    assertEquals("Kept", MemorySources.scopeTitle(gmail.scope.get(1)));
    assertTrue(MemorySources.scopeLines(gmail.scope.get(1), false, false).startsWith("Mail between people is kept"));
    assertEquals("Left out · 12,345", MemorySources.scopeTitle(gmail.scope.get(2)));
    // the counts are never folded: the filter is shown whole
    assertFalse(MemorySources.foldable(gmail.scope.get(2)));
    assertTrue(MemorySources.scopeLines(gmail.scope.get(2), false, false).startsWith("app/service notification: 5,000\ncalendar: 3,000\n"));
    assertTrue(MemorySources.scopeLines(gmail.scope.get(2), false, false).endsWith("\nautomated sender: 45"));
    // a long list folds to three and how many more; a tap shows them all
    MemorySources.Scope out = demo().get("telegram").scope.get(2);
    assertTrue(MemorySources.foldable(out));
    assertEquals("Group 1 (30)\nGroup 2 (31)\nGroup 3 (32)\nand 3 more · tap to show", MemorySources.scopeLines(out, false, false));
    assertEquals(6, MemorySources.scopeLines(out, true, false).split("\n").length);
    // a rule over its items
    MemorySources.Scope groups = demo().get("telegram").scope.get(1);
    assertEquals("Groups of up to 25 people · 40", MemorySources.scopeTitle(groups));
    assertEquals("Groups with more than 25 people are not\nbacked up (your rule).", MemorySources.scopeLines(groups, false, false));
    // a day as a value reads as one
    MemorySources.Scope last = demo().get("location").scope.get(1);
    assertEquals("Last export · " + GraphText.date(last.value, null, false), MemorySources.scopeTitle(last, null, false));
    assertFalse(MemorySources.scopeTitle(last, null, false).contains("-"));
    // the demo's days move with today (DemoMemorySources.moved): its 2026-10-02 is that many days on
    String written = DemoMemorySources.moved("2026-10-02", LocalDate.now(java.time.ZoneOffset.UTC));
    assertEquals("19 episodes · last written " + written + "\n«A test note», «Another»", MemorySources.namespaceLines(demo().get("other").namespaces.get(0), false));
  }

  @Test public void theLastActionsLine () throws Exception {
    MemorySources.Source tg = MemorySources.parseSource(TELEGRAM);
    assertEquals("backup-now", MemorySources.lastAction(tg, NOW));
    assertEquals(Section.BACKUP, MemorySources.actionSection("backup-now"));
    assertEquals(Section.MEMORY, MemorySources.actionSection("feed-now"));
    assertEquals(Section.DANGER, MemorySources.actionSection("remove"));
    assertEquals("Back up now: running…", MemorySources.actionLine("backup-now", tg.actions.get("backup-now"), tg.backup, NOW, ZONE, true, false));
    MemorySources.Action a = new MemorySources.Action();
    a.state = "queued";
    assertEquals("Feed now: queued, starts within a minute", MemorySources.actionLine("feed-now", a, tg.backup, NOW, ZONE, true, false));
    a.state = "failed";
    a.message = "the feeder is busy";
    assertEquals("Feed now: failed: the feeder is busy", MemorySources.actionLine("feed-now", a, tg.backup, NOW, ZONE, true, false));
    // a finished one older than a day is old news
    MemorySources.Source old = MemorySources.parseSource(TELEGRAM.replace("\"state\":\"running\",\"message\":\"\",\"at\":1795686540", "\"state\":\"done\",\"message\":\"\",\"at\":1795000000"));
    assertNull(MemorySources.lastAction(old, NOW));
    assertFalse(MemorySources.busy(old));
  }

  @Test public void theDemoServerChangesOnlyWhatIsOffered () throws Exception {
    long now = NOW;
    // feeding off: "off", no Feed now; asked anyway: 409
    MemorySources.Source g = MemorySources.parseSource((String) DemoMemorySources.route("PUT", MemorySources.path("gmail"), "{\"memory\":false}", now));
    assertEquals("off", g.status);
    assertFalse(g.memory.on);
    assertFalse(g.memory.canFeedNow);
    assertEquals(409, ((SusException) DemoMemorySources.route("POST", MemorySources.actionPath("gmail", "feed-now"), "{}", now)).code);
    // Gmail has no start date, Meetings no priority, Calendar no memory: 400
    assertEquals(400, ((SusException) DemoMemorySources.route("PUT", MemorySources.path("gmail"), "{\"since\":\"2018-01-01\"}", now)).code);
    assertEquals(400, ((SusException) DemoMemorySources.route("PUT", MemorySources.path("meetings"), "{\"priority\":\"low\"}", now)).code);
    assertEquals(400, ((SusException) DemoMemorySources.route("PUT", MemorySources.path("calendar"), "{\"memory\":false}", now)).code);
    assertEquals(400, ((SusException) DemoMemorySources.route("PUT", MemorySources.path("telegram"), "{\"since\":\"2018-02-31\"}", now)).code);
    MemorySources.Source tg = MemorySources.parseSource((String) DemoMemorySources.route("PUT", MemorySources.path("telegram"), "{\"since\":\"2018-01-01\",\"priority\":\"high\"}", now));
    assertEquals("2018-01-01", tg.memory.since);
    assertEquals("high", tg.memory.priority);
    // a paused sync: its Sync now goes
    MemorySources.Source cal = MemorySources.parseSource((String) DemoMemorySources.route("PUT", MemorySources.path("calendar"), "{\"backup\":false}", now));
    assertFalse(cal.backup.canRunNow);
    // removing: feeding off at once, queued, running, done; then no episodes and nothing to remove
    MemorySources.Source m = MemorySources.parseSource((String) DemoMemorySources.route("POST", MemorySources.actionPath("meetings", "remove"), "{\"episodes\":321}", now));
    assertEquals("queued", m.actions.get("remove").state);
    assertFalse(m.memory.on);
    assertFalse(m.memory.canRemove);
    assertEquals(409, ((SusException) DemoMemorySources.route("POST", MemorySources.actionPath("meetings", "remove"), "{}", now + 1)).code);
    assertEquals("running", MemorySources.parseSource((String) DemoMemorySources.route("GET", MemorySources.path("meetings"), null, now + 3)).actions.get("remove").state);
    MemorySources.Source done = MemorySources.parseSource((String) DemoMemorySources.route("GET", MemorySources.path("meetings"), null, now + 7));
    assertEquals("done", done.actions.get("remove").state);
    assertEquals(0, done.episodes);
    assertFalse(done.memory.canRemove);
    // other: only its own namespaces, one at a time
    assertEquals(400, ((SusException) DemoMemorySources.route("POST", MemorySources.actionPath("other", "remove"), "{\"namespaces\":[\"telegram\"]}", now)).code);
    DemoMemorySources.route("POST", MemorySources.actionPath("other", "remove"), "{\"namespaces\":[\"scratch\"],\"episodes\":19}", now);
    MemorySources.Source other = MemorySources.parseSource((String) DemoMemorySources.route("GET", MemorySources.path("other"), null, now + 7));
    assertEquals(1, other.namespaces.size());
    assertEquals(6, other.episodes);
    assertEquals(404, ((SusException) DemoMemorySources.route("GET", MemorySources.path("nope"), null, now)).code);
    assertNull(DemoMemorySources.answer("GET", "/api/v1/memory-import", null));
  }

  @Test public void theDemosDaysAreToday () {
    String moved = DemoMemorySources.moved("{\"newest\":\"2026-11-25\",\"lastRun\":{\"at\":1795611600},\"label\":\"Group 1 (30)\"}", LocalDate.of(2026, 12, 1));
    JSONObject o = new JSONObject(moved);
    assertEquals("2026-11-30", o.getString("newest"));
    assertEquals(1_795_611_600L + 5 * 86_400, o.getJSONObject("lastRun").getLong("at"));
    assertEquals("Group 1 (30)", o.getString("label"));
  }

  @Test public void staleInTheDemoSaysWhyAndTheFix () throws Exception {
    // the attention demo: Telegram's import on and its backup 8 days behind
    DemoConnect.INSTANCE.demoImported("telegram");
    try {
      MemorySources.Source tg = demo().get("telegram");
      assertEquals("stale", tg.status);
      assertNotNull(tg.behind);
      assertEquals("backup-now", tg.behind.fix.action);
      List<Section> sections = MemorySources.sections(tg);
      assertEquals(Section.BEHIND, sections.get(1));
    } finally {
      DemoConnect.INSTANCE.reset();
    }
  }

  @Test public void aConnectorsSourceIsLikeEveryOther () throws Exception {
    DemoConnect.INSTANCE.reset();
    try {
      MemorySources.Source oura = demo().get("cx-oura");
      assertEquals("its label is the server's", "Oura", MemorySources.title(oura, false));
      assertEquals("Oura", MemorySources.title(oura, true));
      assertTrue("Oura's memory is on in the demo", oura.memory.on);
      assertEquals(412, oura.episodes);
      assertEquals("its connection is its connector", "oura", Connect.moreId(oura.connection.id));
      MemorySources.Source w = demo().get("cx-my-weather");
      assertNotNull(w);
      assertFalse("a connector's memory starts off: nothing imports until he turns it on", w.memory.on);
      assertEquals("off", w.status);
      assertEquals("his own connector's connection too", "my-weather", Connect.moreId(w.connection.id));
      DemoConnect.INSTANCE.signed("connector.delete", new JSONObject().put("id", "my-weather").put("data", "keep"));
      assertNull("his own connector's source is there while it is installed", demo().get("cx-my-weather"));
      DemoConnect.INSTANCE.reset();
      // the same switch as every source's: PUT {memory}
      MemorySources.Request on = MemorySources.setMemory("cx-my-weather", true);
      assertTrue(MemorySources.parseSource((String) DemoMemorySources.answer(on.method, on.path, on.body)).memory.on);
    } finally {
      DemoConnect.INSTANCE.reset();
      DemoMemorySources.reset();
    }
  }
}
