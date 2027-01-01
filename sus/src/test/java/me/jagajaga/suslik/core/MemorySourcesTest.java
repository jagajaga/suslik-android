package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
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

  @Before public void thatDay () { When.setClock(() -> NOW); }

  @After public void forget () {
    When.setClock(null);
    DemoMemorySources.reset();
    DemoGraphs.setHealthFresh(false);
  }

  private static MemorySources.All demo () throws Exception {
    return MemorySources.parseAll((String) DemoMemorySources.answer("GET", MemorySources.PATH, null));
  }

  /** The demo as it answers at [now] (epoch seconds, UTC), its days moved to that day: no test depends on the real clock. */
  private static MemorySources.All demoAt (long now) throws Exception {
    DemoMemorySources.setToday(java.time.Instant.ofEpochSecond(now).atZone(java.time.ZoneOffset.UTC).toLocalDate());
    try {
      return MemorySources.parseAll(String.valueOf(DemoMemorySources.route("GET", MemorySources.PATH, null, now)));
    } finally {
      DemoMemorySources.setToday(null);
    }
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
    // fed every few hours by its job (notes-incremental): the switch, the folders it feeds, no backup of its own; its
    // note says again what its header line says, so there is no About part
    assertEquals(Arrays.asList(Section.HEADER, Section.MEMORY, Section.SCOPE, Section.DANGER), MemorySources.sections(all.get("notes")));
    // other: each namespace its own Remove, no danger zone for all of it
    assertEquals(Arrays.asList(Section.HEADER, Section.NAMESPACES, Section.NOTES), MemorySources.sections(all.get("other")));

    assertEquals(Arrays.asList(MemoryRow.SWITCH, MemoryRow.SINCE, MemoryRow.PRIORITY, MemoryRow.LAST_RUN, MemoryRow.FEED_NOW), MemorySources.memoryRows(all.get("telegram")));
    assertEquals(Arrays.asList(MemoryRow.SWITCH, MemoryRow.PRIORITY, MemoryRow.LAST_RUN, MemoryRow.FEED_NOW), MemorySources.memoryRows(all.get("gmail")));
    assertEquals(Arrays.asList(MemoryRow.SWITCH, MemoryRow.LAST_RUN, MemoryRow.FEED_NOW), MemorySources.memoryRows(all.get("meetings")));
    MemorySources.Source notes = all.get("notes");
    assertEquals(Arrays.asList(MemoryRow.SWITCH, MemoryRow.LAST_RUN, MemoryRow.FEED_NOW), MemorySources.memoryRows(notes));
    // the catalog's "manual" (no cadence of its own) never reaches the page: a job feeds it, so it is up to date
    assertEquals("current", notes.state.feed);
    // its seven runs a day, as the server sends them (the server's words are only "on a schedule")
    assertEquals(7, notes.state.daily.length);
    // its last run is its latest planned one, within the hours between two runs (at most 6), never a run long gone and
    // never one still to come: at fixed moments of a day, also just after midnight (it failed then on the real clock)
    for (long nowS : new long[] {1_796_515_860L /* 00:11 UTC */, 1_796_558_400L /* 12:00 */, 1_796_601_540L /* 23:59 */}) {
      MemorySources.State st = demoAt(nowS).get("notes").state;
      assertTrue("last run " + st.lastRunAt + " at " + nowS, st.lastRunAt <= nowS + 60 && nowS - st.lastRunAt <= 6 * 3600);
    }
    assertEquals(Arrays.asList("Diary", "Daily"), notes.scope.get(0).items);
    // its one sentence said once: the header line; the Folders card lists the folders, and no note repeats it
    assertEquals("Your diary and notes are added to memory every few hours.", notes.how);
    assertEquals("Diary\nDaily", MemorySources.scopeLines(notes, notes.scope.get(0), false));
    assertEquals(Collections.emptyList(), MemorySources.notesShown(notes));
    // another source's rule and notes that say something new stay
    MemorySources.Source telegram = all.get("telegram");
    assertEquals(telegram.notes, MemorySources.notesShown(telegram));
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
    assertEquals("Remove 64,000 conversations of Telegram from memory? Feeding stops. The backup is kept: turning feeding back on feeds it all again, which takes time and AI budget.",
      MemorySources.removeQuestion(tg));
    MemorySources.All all = demo();
    // no backup: nothing said to be kept
    assertEquals("Remove 321 meetings of Recorded meetings from memory? Feeding stops. Turning feeding back on feeds it all again, which takes time and AI budget.",
      MemorySources.removeQuestion(all.get("meetings")));
    // fed by a job with no backup of its own: feeding stops, nothing said to be kept
    assertEquals("Remove 1,234 notes of Notes and diary from memory? Feeding stops. Turning feeding back on feeds it all again, which takes time and AI budget.",
      MemorySources.removeQuestion(all.get("notes")));
    // fed by hand: no feeding to stop
    MemorySources.Source byHand = MemorySources.parseSource("{\"id\":\"notes\",\"label\":\"Notes and diary\",\"kind\":\"graph\",\"episodes\":5,"
      + "\"memory\":{\"on\":null,\"sinceOffered\":false,\"priority\":null,\"canRemove\":true},\"actions\":{}}");
    assertEquals("Remove 5 notes of Notes and diary from memory? They come back only when fed again by hand.", MemorySources.removeQuestion(byHand));
    assertEquals("Remove 19 entries filed as «scratch» from memory? They are deleted for good: there is no backup of them.",
      MemorySources.removeNamespaceQuestion(all.get("other").namespaces.get(0)));
  }

  /** A sheet's question is whole sentences: its text view wraps them at the sheet's width (no line cut by count). */
  @Test public void sheetTextIsNeverCutIntoLines () throws Exception {
    for (String q : new String[] {MemorySources.removeQuestion(MemorySources.parseSource(TELEGRAM)), MemorySources.priorityQuestion()}) {
      assertFalse(q, q.contains("\n"));
    }
  }

  /** The server's `state` is what the page and Data health say; an older server's fields make the same state. */
  @Test public void oneStatePerSource () throws Exception {
    MemorySources.Source g = MemorySources.parseSource("{\"id\":\"garmin\",\"label\":\"Garmin\",\"kind\":\"graph\",\"status\":\"manual\",\"episodes\":0,"
      + "\"memory\":{\"on\":true,\"canFeedNow\":true,\"schedule\":\"every 30 minutes\"},\"actions\":{},"
      + "\"state\":{\"on\":true,\"feed\":\"waiting\",\"why\":\"Nothing is in memory yet: its first run has not happened.\","
      + "\"fix\":{\"action\":\"feed-now\",\"label\":\"Feed now\"},\"count\":0,\"unit\":\"day\",\"runningSince\":null}}");
    assertTrue(g.state.given);
    assertEquals("waiting", g.state.feed);               // the catalog's "manual" never reaches the page
    assertEquals("Not in memory yet", MemorySources.headerLines(g, "2026-12-05"));
    assertTrue(MemorySources.sections(g).contains(Section.BEHIND));
    assertEquals("Why it's not in memory yet", MemorySources.behindHeader(g));
    assertEquals("POST /api/v1/memory/sources/garmin/feed-now {}", MemorySources.fix(g).toString());
    MemorySources.Source fed = MemorySources.parseSource("{\"id\":\"garmin\",\"kind\":\"graph\",\"status\":\"ok\",\"episodes\":3,"
      + "\"oldest\":\"2026-12-02\",\"newest\":\"2026-12-04\",\"actions\":{},\"state\":{\"on\":true,\"feed\":\"current\",\"count\":3,\"unit\":\"day\"}}");
    assertEquals("Up to date · 3 days in memory\n2 Dec – 4 Dec", MemorySources.headerLines(fed, "2026-12-05"));
    assertFalse(MemorySources.sections(fed).contains(Section.BEHIND));
    // an older server: the same state from status, episodes and behind
    MemorySources.Source old = MemorySources.parseSource(TELEGRAM);
    assertFalse(old.state.given);
    assertEquals("behind", old.state.feed);
    assertEquals("Behind · 64,000 conversations in memory\n1 Jan 2015 – 25 Nov", MemorySources.headerLines(old, "2026-11-26"));
    assertEquals(Arrays.asList("1 day", "2 conversations", "3 mail threads", "1 meeting", "5 notes", "7 items"),
      Arrays.asList(MemorySources.units(1, "day"), MemorySources.units(2, "conversation"), MemorySources.units(3, "thread"),
        MemorySources.units(1, "meeting"), MemorySources.units(5, "note"), MemorySources.units(7, "whatever")));
    for (String f : new String[] {"off", "waiting", "running", "current", "behind", "failed", "upload", "on_save", "direct"}) {
      assertFalse(f, MemorySources.feedWord(f).equals(f));
    }
  }

  /** A request in the server's words: since, result {count, unit}, reason. */
  /** suslik#11: a done always has a result; its count null is "not counted" (finished, no count), 0 is "nothing new". */
  @Test public void aResultsCountNullIsNotNothingNew () throws Exception {
    MemorySources.Source tg = MemorySources.parseSource(TELEGRAM);
    String counted = TELEGRAM.replace("\"state\":\"running\",\"message\":\"\",\"at\":1795686540",
      "\"state\":\"done\",\"message\":\"\",\"at\":1795686540,\"result\":{\"count\":%s,\"unit\":\"day\"}");
    MemorySources.Source unknown = MemorySources.parseSource(String.format(counted, "null"));
    MemorySources.Source zero = MemorySources.parseSource(String.format(counted, "0"));
    String end = MemoryImportText.when(1795686540, NOW, ZONE, true);
    assertEquals("Done " + end, MemorySources.actionLine("backup-now", unknown.actions.get("backup-now"), tg.backup, NOW, ZONE, true));
    assertEquals("Done " + end + " · nothing new", MemorySources.actionLine("backup-now", zero.actions.get("backup-now"), tg.backup, NOW, ZONE, true));
  }

  @Test public void aRequestsResultInItsUnit () throws Exception {
    MemorySources.Source tg = MemorySources.parseSource(TELEGRAM);
    MemorySources.Source s = MemorySources.parseSource("{\"id\":\"garmin\",\"kind\":\"graph\",\"actions\":{\"feed-now\":"
      + "{\"id\":\"a\",\"state\":\"done\",\"message\":\"added 3 days\",\"at\":" + (NOW - 60) + ",\"since\":" + (NOW - 120)
      + ",\"result\":{\"count\":3,\"unit\":\"day\"}}}}");
    MemorySources.Action a = s.actions.get("feed-now");
    assertEquals(NOW - 120, a.started);
    String end = MemoryImportText.when(NOW - 60, NOW, ZONE, true);
    assertEquals("Done " + end + " · added 3 days", MemorySources.actionLine("feed-now", a, tg.backup, NOW, ZONE, true));
    // a run that did not say how much: plain "Done", never the message "done" or a count; "nothing new" only for a known 0
    for (String result : new String[] {"null", "{\"count\":null,\"unit\":\"day\"}"}) {
      MemorySources.Action u = MemorySources.parseSource("{\"id\":\"garmin\",\"kind\":\"graph\",\"actions\":{\"feed-now\":"
        + "{\"id\":\"b\",\"state\":\"done\",\"message\":\"done\",\"at\":" + (NOW - 60) + ",\"since\":" + (NOW - 120)
        + ",\"result\":" + result + "}}}").actions.get("feed-now");
      assertEquals(result, "Done " + end, MemorySources.actionLine("feed-now", u, tg.backup, NOW, ZONE, true));
    }
    MemorySources.Action zero = MemorySources.parseSource("{\"id\":\"garmin\",\"kind\":\"graph\",\"actions\":{\"feed-now\":"
      + "{\"id\":\"c\",\"state\":\"done\",\"message\":\"nothing new\",\"at\":" + (NOW - 60) + ",\"result\":{\"count\":0,\"unit\":\"day\"}}}}").actions.get("feed-now");
    assertEquals("Done " + end + " · nothing new", MemorySources.actionLine("feed-now", zero, tg.backup, NOW, ZONE, true));
    a.added = 0;
    a.reason = "The memory-import cap is reached.";
    assertEquals("Done " + end + " · nothing new. The memory-import cap is reached.", MemorySources.actionLine("feed-now", a, tg.backup, NOW, ZONE, true));
    a.state = "failed";
    a.reason = "Garmin asked for a new sign-in.";
    assertEquals("Failed " + end + ": Garmin asked for a new sign-in.", MemorySources.actionLine("feed-now", a, tg.backup, NOW, ZONE, true));
  }

  /** Guard: a note is the server's sentence whole; the text view wraps it. Nothing here may break it into lines. */
  @Test public void aNoteNeverGetsALineBreak () throws Exception {
    String how = "Fetched by its connector; its episodes go into the graph only while its memory switch is on.";
    String note = MemorySources.note(how);
    assertFalse(note, note.contains("\n"));
    assertEquals(how, note.replace('\u00a0', ' '));
    assertTrue("its last two words stay together", note.endsWith("is\u00a0on."));
    assertEquals("one\ntwo three\u00a0four", MemorySources.note("one\ntwo three four"));   // its own breaks stay, none is added
    // every sentence the demo's pages show, Garmin's first
    for (MemorySources.Source s : demo().sources) {
      List<String> texts = new ArrayList<>(s.notes);
      texts.add(s.how);
      if (s.behind != null) texts.add(s.behind.text);
      for (String x : texts) assertFalse(s.id + ": " + x, MemorySources.note(x).contains("\n"));
    }
  }

  @Test public void words () throws Exception {
    // one word for one state, here and on Data health; no jargon ("As written", "Manual", "Import off")
    assertEquals(Arrays.asList("Up to date", "Behind", "Off", "Looked up when you ask", "Imported once · not updated automatically", "Not in memory yet"),
      Arrays.asList(MemorySources.status("ok"), MemorySources.status("stale"), MemorySources.status("off"),
        MemorySources.status("outside"), MemorySources.status("manual"), MemorySources.status("waiting")));
    for (String st : new String[] {"ok", "stale", "off", "outside", "manual", "waiting"}) assertEquals(GraphText.status(st), MemorySources.status(st));
    MemorySources.Source tg = MemorySources.parseSource(TELEGRAM);
    assertEquals("Behind · 64,000 conversations in memory\n1 Jan 2015 – 25 Nov", MemorySources.headerLines(tg, "2026-11-26"));
    // read directly: no count, no range
    assertEquals("Looked up when you ask", MemorySources.headerLines(demo().get("calendar"), "2026-11-26"));
    assertEquals("Back up now", MemorySources.runNow(tg.backup));
    assertEquals("Sync now", MemorySources.runNow(demo().get("calendar").backup));
    assertEquals("Sync", MemorySources.backupHeader(demo().get("calendar").backup));
    assertEquals("Back up now", MemorySources.fixLabel(tg));
    assertEquals("Everything", MemorySources.sinceValue(null));
    assertEquals("1 Jan 2018", MemorySources.sinceValue("2018-01-01"));
    // a date never breaks across lines in a sentence ("18 / Nov." at 1080 px)
    assertEquals("The backup found nothing newer than 18\u00a0Nov.", MemorySources.keepDatesWhole("The backup found nothing newer than 18 Nov."));
    assertEquals("from 1\u00a0Mar\u00a02015 to 3\u00a0нояб.", MemorySources.keepDatesWhole("from 1 Mar 2015 to 3 нояб."));
    // no state schedule from this server: its own text, without its clock (the server's zone, not the phone's)
    assertEquals("daily", MemorySources.schedule(tg));
    assertEquals("Paused: what is in memory stays", MemorySources.memorySwitchLine(tg, false));
    assertEquals("daily", MemorySources.memorySwitchLine(tg, true));
    // 1795608000 = 25 Nov 2026 12:00 UTC, 13:00 in Berlin
    assertEquals("Failed 25 Nov, 13:00: no network", MemorySources.lastRun(tg.backup.lastRun, NOW, ZONE, true));
    MemorySources.Run running = new MemorySources.Run();
    running.running = true;
    assertEquals("Running now", MemorySources.lastRun(running, NOW, ZONE, true));
    MemorySources.Phone p = demo().get("whatsapp").backup.phones.get(0);
    p.backupDate = "2026-11-20";
    assertEquals("Backed up 20 Nov · needs its 64-character key", MemorySources.phoneLine(p, "2026-11-26"));
    assertEquals("Waits for WhatsApp, which has a higher priority", MemorySources.waits("WhatsApp"));
    // the filter: a paragraph is its rule; the left-out row its counts by reason, one a line
    MemorySources.Source gmail = demo().get("gmail");
    assertEquals("Kept", MemorySources.scopeTitle(gmail.scope.get(1)));
    assertTrue(MemorySources.scopeLines(gmail.scope.get(1), false).startsWith("Mail between people is kept"));
    assertEquals("Left out · 12,345", MemorySources.scopeTitle(gmail.scope.get(2)));
    // the counts are never folded: the filter is shown whole
    assertFalse(MemorySources.foldable(gmail.scope.get(2)));
    assertTrue(MemorySources.scopeLines(gmail.scope.get(2), false).startsWith("app/service notification: 5,000\ncalendar: 3,000\n"));
    assertTrue(MemorySources.scopeLines(gmail.scope.get(2), false).endsWith("\nautomated sender: 45"));
    // a long list folds to three and how many more; a tap shows them all
    MemorySources.Scope out = demo().get("telegram").scope.get(2);
    assertTrue(MemorySources.foldable(out));
    assertEquals("Group 1 (30)\nGroup 2 (31)\nGroup 3 (32)\nand 2 more · tap to show", MemorySources.scopeLines(out, false));
    assertEquals(5, MemorySources.scopeLines(out, true).split("\n").length);
    // a rule over its items
    MemorySources.Scope groups = demo().get("telegram").scope.get(1);
    assertEquals("Groups of up to 25 people · 40", MemorySources.scopeTitle(groups));
    // the rule whole: its row wraps it
    assertEquals("Groups with more than 25 people are not backed up (your rule).", MemorySources.scopeLines(groups, false));
    // a day as a value reads as one
    MemorySources.Scope last = demo().get("location").scope.get(1);
    assertEquals("Last export · " + GraphText.date(last.value, null), MemorySources.scopeTitle(last, null));
    assertFalse(MemorySources.scopeTitle(last, null).contains("-"));
    // the demo's days move with today (DemoMemorySources.moved): its 2026-10-02 is that many days on
    String written = DemoMemorySources.moved("2026-10-02", LocalDate.now(java.time.ZoneOffset.UTC));
    assertEquals("19 entries · last written " + written + "\n«A test note», «Another»", MemorySources.namespaceLines(demo().get("other").namespaces.get(0)));
  }

  @Test public void theLastActionsLine () throws Exception {
    MemorySources.Source tg = MemorySources.parseSource(TELEGRAM);
    assertEquals("backup-now", MemorySources.lastAction(tg, NOW));
    assertEquals(Section.BACKUP, MemorySources.actionSection("backup-now"));
    assertEquals(Section.MEMORY, MemorySources.actionSection("feed-now"));
    assertEquals(Section.DANGER, MemorySources.actionSection("remove"));
    MemorySources.Action run = tg.actions.get("backup-now");
    assertEquals("Running since " + MemoryImportText.when(run.at, NOW, ZONE, true), MemorySources.actionLine("backup-now", run, tg.backup, NOW, ZONE, true));
    // a run's whole life under its button, in the phone's own time zone (not the server's)
    long askedAt = NOW - 600, began = NOW - 540, ended = NOW - 480;
    MemorySources.Action a = new MemorySources.Action();
    a.state = "queued";
    a.at = askedAt;
    assertEquals("Queued, starts within a minute", MemorySources.actionLine("feed-now", a, tg.backup, NOW, ZONE, true));
    a.state = "running";
    a.started = began;
    assertEquals("Running since " + MemoryImportText.when(began, NOW, ZONE, true), MemorySources.actionLine("feed-now", a, tg.backup, NOW, ZONE, true));
    a.state = "done";
    a.at = ended;
    a.added = 12;
    a.message = "added 12";
    String end = MemoryImportText.when(ended, NOW, ZONE, true);
    assertEquals("Done " + end + " · added 12", MemorySources.actionLine("feed-now", a, tg.backup, NOW, ZONE, true));
    a.added = 0;
    a.message = "nothing new";
    assertEquals("Done " + end + " · nothing new", MemorySources.actionLine("feed-now", a, tg.backup, NOW, ZONE, true));
    a.message = "nothing added: the subscription pauses the feeders";
    assertEquals("Done " + end + " · nothing added: the subscription pauses the feeders", MemorySources.actionLine("feed-now", a, tg.backup, NOW, ZONE, true));
    a.state = "failed";
    a.message = "ended with exit-code (status 1)";
    // a raw exit code is no reason for him
    assertEquals("Failed " + end + ": " + PlainReason.FAILED, MemorySources.actionLine("feed-now", a, tg.backup, NOW, ZONE, true));
    // a server from before it followed the job: "done · started" only meant asked
    MemorySources.Action asked = new MemorySources.Action();
    asked.state = "done";
    asked.message = "started";
    asked.at = ended;
    assertEquals("Started " + end, MemorySources.actionLine("feed-now", asked, tg.backup, NOW, ZONE, true));
    // the same instant in another zone shows that zone's clock
    java.time.ZoneId la = java.time.ZoneId.of("America/Los_Angeles"), tokyo = java.time.ZoneId.of("Asia/Tokyo");
    assertNotEquals(MemorySources.actionLine("feed-now", a, tg.backup, NOW, la, true), MemorySources.actionLine("feed-now", a, tg.backup, NOW, tokyo, true));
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
      assertEquals("its label is the server's", "Oura", MemorySources.title(oura));
      assertEquals("Oura", MemorySources.title(oura));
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

  /** A line says again what was said: the same words, or them with a tail; never a different sentence. */
  @Test public void aSentenceIsSaidOnce () {
    assertTrue(MemorySources.repeats("Your diary and notes are added to memory every few hours.", "Your diary and notes are added to memory every few hours."));
    assertTrue(MemorySources.repeats("Your diary and notes are added to memory every few hours.", "your diary and notes are added to memory every few hours, from these folders."));
    assertFalse(MemorySources.repeats("Your diary and notes are added to memory every few hours.", "Your diary is private."));
    assertFalse(MemorySources.repeats("", "Anything."));
    assertFalse(MemorySources.repeats("Backed up daily.", "Backed up daily and added to memory five times a day."));
  }

  /**
   * The last-run rows are named after what ran, as on the Mac and the iPhone (Android said "Last run" where the Mac said
   * "Last fed", 5 Dec 2026): "Last fed" beside Feed now, "Last backup" / "Last sync" beside Back up now / Sync now.
   */
  @Test public void lastRunRowsSayWhatRan () throws Exception {
    MemorySources.Source s = MemorySources.parseSource(TELEGRAM);
    assertEquals("Last fed", MemorySources.lastRunTitle(null));
    assertEquals("Last backup", MemorySources.lastRunTitle(s.backup));
    MemorySources.Backup sync = new MemorySources.Backup();
    sync.word = "sync";
    assertEquals("Last sync", MemorySources.lastRunTitle(sync));
    // each beside its own button's word
    assertEquals("Feed now", MemorySources.feedNow());
    assertEquals("Back up now", MemorySources.runNow(s.backup));
    assertEquals("Sync now", MemorySources.runNow(sync));
  }
}
