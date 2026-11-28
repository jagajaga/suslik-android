package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class TidyTest {
  // As the gateway's groupJson / combineJson / viewWith word it (src/tidy.js): group 3 in folders 5 and 7, group 4 in 7.
  private static final String VIEW = "{\"groups\":[{\"id\":3,\"folderIds\":[5,7],\"chatIds\":[11,12,13,14],"
    + "\"headline\":\"These 4 chats are all about the Golvik trip\",\"about\":\"the Golvik trip\",\"title\":\"Golvik trip\","
    + "\"reason\":\"All plan the same trip\",\"score\":0.91,\"chats\":["
    + "{\"id\":11,\"title\":\"Flights to Golvik\",\"updatedAt\":100,\"when\":\"3 days ago\",\"state\":\"ask\",\"note\":\"Pinned: it will be unpinned and archived\",\"confirm\":[\"pinned:11\"],\"checked\":true},"
    + "{\"id\":12,\"title\":\"Golvik hotel\",\"updatedAt\":200,\"when\":\"2 days ago\",\"state\":\"ok\",\"note\":\"\",\"confirm\":[],\"checked\":true},"
    + "{\"id\":13,\"title\":\"Dinner\",\"updatedAt\":300,\"when\":\"1 day ago\",\"state\":\"ok\",\"note\":\"\",\"confirm\":[],\"checked\":true},"
    + "{\"id\":14,\"title\":\"Weather\",\"updatedAt\":400,\"when\":\"4 hours ago\",\"state\":\"blocked\",\"note\":\"A background task is running here\",\"confirm\":[],\"checked\":true}]},"
    + "{\"id\":4,\"folderIds\":[7],\"chatIds\":[21,22],\"headline\":\"These 2 chats are all about the Acme invoice\",\"title\":\"Acme invoice\",\"reason\":\"r\","
    + "\"chats\":[{\"id\":21,\"title\":\"A\",\"state\":\"ok\",\"confirm\":[],\"checked\":true},{\"id\":22,\"title\":\"B\",\"state\":\"ok\",\"confirm\":[],\"checked\":false}]}],"
    + "\"recent\":[{\"id\":9,\"chatId\":30,\"title\":\"Car rental\",\"sourceIds\":[31,32],\"text\":\"Combined 2 chats into “Car rental”\","
    + "\"undo\":{\"question\":\"Undo combining?\",\"text\":\"The 2 chats come back from the archive. What about the new chat?\",\"removeLabel\":\"Remove the new chat\",\"keepLabel\":\"Keep it too\"},\"createdAt\":50}],"
    + "\"computedAt\":1000,\"computing\":false}";

  @Test
  public void parsesTheViewAsTheGatewayWordsIt () {
    Tidy.View v = Tidy.parse(VIEW);
    assertNotNull(v);
    assertEquals(2, v.groups.size());
    Tidy.Group g = v.group(3);
    assertEquals("These 4 chats are all about the Golvik trip", g.headline);
    assertEquals("Golvik trip", g.title);
    assertEquals("All plan the same trip", g.reason);
    assertEquals(4, g.chats.size());
    Tidy.Row ask = g.row(11);
    assertEquals("3 days ago", ask.when);
    assertTrue(ask.asks());
    assertEquals(Collections.singletonList("pinned:11"), ask.confirm);
    Tidy.Row blocked = g.row(14);
    assertTrue(blocked.blocked());
    assertFalse("a blocked chat is never checked, whatever the answer says", blocked.checked);
    assertEquals(1, v.recent.size());
    Tidy.Combine c = v.recent.get(0);
    assertEquals(30, c.chatId);
    assertEquals(Arrays.asList(31L, 32L), c.sourceIds);
    assertEquals("Keep it too", c.undo.keepLabel);
    assertEquals(1000, v.computedAt);
  }

  @Test
  public void theTidyEventIsTheSameView () throws Exception {
    JSONObject event = new JSONObject(VIEW).put("type", "tidy");
    Tidy.View v = Tidy.parse(event.toString());
    assertNotNull(v);
    assertEquals(2, v.groups.size());
    assertNull("not a tidy view", Tidy.parse("{\"folders\":[]}"));
    assertNull(Tidy.parse("not json"));
  }

  @Test
  public void aFolderShowsOnlyGroupsWhoseFolderIdsHoldIt () {
    Tidy.View v = Tidy.parse(VIEW);
    assertEquals(Collections.singletonList(3L), ids(v.forFolder(5)));
    assertEquals(Arrays.asList(3L, 4L), ids(v.forFolder(7)));
    assertTrue("a folder no group names", v.forFolder(6).isEmpty());
    assertTrue("All chats (no folder)", v.forFolder(0).isEmpty());
    assertEquals(Collections.singletonList(4L), ids(v.without(3).forFolder(7)));
    assertEquals("3,4,", Tidy.key(v.forFolder(7)));
  }

  private static List<Long> ids (List<Tidy.Group> gs) {
    List<Long> out = new java.util.ArrayList<>();
    for (Tidy.Group g : gs) out.add(g.id);
    return out;
  }

  @Test
  public void entryLabelCountsGroups () {
    assertEquals("Tidy up · 1 group", Tidy.pillLabel(1));
    assertEquals("Tidy up · 2 groups", Tidy.pillLabel(2));
  }

  @Test
  public void checkingFollowsTheServerAndBlockedRowsNeverMove () {
    Tidy.Group g = Tidy.parse(VIEW).group(3);
    Set<Long> checked = Tidy.initiallyChecked(g);
    assertEquals(Arrays.asList(11L, 12L, 13L), Tidy.chosen(g, checked));
    assertFalse("blocked: no change", Tidy.toggle(g, checked, 14));
    assertFalse(checked.contains(14L));
    assertTrue(Tidy.toggle(g, checked, 12));
    assertTrue(Tidy.toggle(g, checked, 13));
    assertFalse("one chat is not a combine", Tidy.canCombine(g, checked));
    assertTrue(Tidy.toggle(g, checked, 13));
    assertTrue(Tidy.canCombine(g, checked));
    Tidy.Group q = Tidy.parse(VIEW).group(4);
    assertEquals("unchecked by the server", Collections.singletonList(21L), Tidy.chosen(q, Tidy.initiallyChecked(q)));
  }

  @Test
  public void askingRowsAreConfirmedOnlyWhenChecked () {
    Tidy.Group g = Tidy.parse(VIEW).group(3);
    Set<Long> checked = Tidy.initiallyChecked(g);
    List<Tidy.Row> rows = Tidy.toConfirm(g, checked);
    assertEquals(1, rows.size());
    assertEquals("Pinned: it will be unpinned and archived", rows.get(0).note);
    assertEquals(Collections.singletonList("pinned:11"), Tidy.tokens(rows));
    Tidy.toggle(g, checked, 11);
    assertTrue("unchecked: nothing to confirm", Tidy.toConfirm(g, checked).isEmpty());
  }

  @Test
  public void buildsTheRequests () throws Exception {
    assertEquals("/api/v1/tidy/groups/3/combine", Tidy.combinePath(3));
    assertEquals("/api/v1/tidy/groups/3/dismiss", Tidy.dismissPath(3));
    assertEquals("/api/v1/tidy/combines/9/undo", Tidy.undoPath(9));
    assertEquals("/api/v1/tidy/hints/40/continue", Tidy.hintPath(40, true));
    assertEquals("/api/v1/tidy/hints/40/dismiss", Tidy.hintPath(40, false));
    JSONObject b = new JSONObject(Tidy.combineBody(Arrays.asList(11L, 12L), 7, Collections.singletonList("pinned:11"), "k-1"));
    assertEquals("[11,12]", b.getJSONArray("chatIds").toString());
    assertEquals(7, b.getInt("folderId"));
    assertEquals("[\"pinned:11\"]", b.getJSONArray("confirm").toString());
    assertEquals("en", b.getString("lang"));
    assertEquals("k-1", b.getString("clientKey"));
    assertFalse("no folder: no folderId", new JSONObject(Tidy.combineBody(Arrays.asList(1L, 2L), 0, Collections.emptyList(), "k")).has("folderId"));
    assertEquals("en", new JSONObject(Tidy.combineBody(Arrays.asList(1L, 2L), 0, Collections.emptyList(), "k")).getString("lang"));
    assertTrue(new JSONObject(Tidy.undoBody(true)).getBoolean("keepNew"));
  }

  @Test
  public void readsRefusalsAndAnswers () {
    Tidy.Refusal ask = Tidy.refusal(409, "{\"error\":\"Confirm first\",\"confirm\":[{\"token\":\"pinned:11\",\"chatId\":11,\"text\":\"Flights: Pinned\"}]}");
    assertTrue(ask.asksToConfirm());
    assertEquals("Flights: Pinned", ask.confirm.get(0).text);
    assertEquals(Collections.singletonList("pinned:11"), Tidy.askTokens(ask.confirm));
    Tidy.Refusal blocked = Tidy.refusal(409, "{\"error\":\"“Weather” can’t be combined now. Uncheck it.\",\"blocked\":[{\"chatId\":14,\"note\":\"x\"}]}");
    assertFalse(blocked.asksToConfirm());
    assertTrue(blocked.blocked);
    assertEquals("“Weather” can’t be combined now. Uncheck it.", blocked.error);
    Tidy.Refusal plain = Tidy.refusal(503, "The bot is not reachable right now.");
    assertEquals("The bot is not reachable right now.", plain.error);
    assertFalse(plain.asksToConfirm());

    Tidy.Combined done = Tidy.combined("{\"combine\":{\"id\":5,\"chatId\":40,\"title\":\"Golvik trip\",\"sourceIds\":[11,12],\"text\":\"Combined 2 chats into “Golvik trip”\",\"undo\":{\"question\":\"Undo combining?\"}},\"chat\":{\"id\":40,\"title\":\"Golvik trip\"}}");
    assertNotNull(done);
    assertEquals(40, done.chatId);
    assertEquals("Combined 2 chats into “Golvik trip”", done.combine.text);
    assertNull(Tidy.combined("{}"));
    assertEquals(12, Tidy.continuedChat("{\"chat\":{\"id\":12,\"title\":\"Golvik hotel\"}}"));
  }

  @Test
  public void aChatsContinueHintRoundTripsThroughTheSavedChats () throws Exception {
    JSONObject chat = new JSONObject("{\"id\":50,\"title\":\"Check-in\",\"updatedAt\":1,\"continueHint\":{\"chatId\":12,\"title\":\"Golvik hotel\","
      + "\"text\":\"This looks like “Golvik hotel” from 2 days ago. Continue there?\",\"continueLabel\":\"Continue there\",\"dismissLabel\":\"Not now\"}}");
    SusModel.ChatInfo c = GatewayBackend.parseChat(chat);
    assertNotNull(c.continueHint);
    assertEquals(12, c.continueHint.chatId);
    assertEquals("Not now", c.continueHint.dismissLabel);
    SusModel.ChatInfo back = GatewayBackend.parseChat(ChatStore.chatJson(c));
    assertEquals(c.continueHint, back.continueHint);
    assertEquals(c.continueHint, c.copy().continueHint);
    assertNull(GatewayBackend.parseChat(new JSONObject("{\"id\":1,\"continueHint\":null}")).continueHint);
    assertNull(GatewayBackend.parseChat(new JSONObject("{\"id\":1}")).continueHint);
  }

  @Test
  public void tidyLinkNamesTheFolder () {
    SusLink l = SusLink.parse("suslik://tidy/5");
    assertEquals(SusLink.Kind.TIDY, l.kind);
    assertEquals(5, l.folderId());
    assertEquals("suslik://tidy/5", SusLink.tidy(5).toUri());
    assertEquals(l, SusLink.parse(SusLink.tidy(5).toUri()));
    assertNull(SusLink.parse("suslik://tidy/0"));
    assertNull(SusLink.parse("suslik://tidy/x"));
  }

  @Test
  public void offlineWordsNameTheAction () {
    assertEquals("Combining needs the server, and you're offline. Try again when you're back online.", Tidy.offline(Tidy.Action.COMBINE));
    assertTrue(Tidy.offline(Tidy.Action.UNDO).startsWith("Undoing needs the server"));
  }

  // ------------------------------------------------------------------ combining in the background, combine all

  // As the gateway's viewWith words it with jobs (src/tidy.js jobJson, activity): group 3 being summarised, group 5
  // combined a moment ago (in place, its combine left out of recent), group 4 failed once.
  private static final String JOB_VIEW = "{\"groups\":["
    + "{\"id\":3,\"folderIds\":[7],\"chatIds\":[11,12],\"headline\":\"These 2 chats are all about the trip\",\"title\":\"Trip\",\"chats\":["
    + "{\"id\":11,\"title\":\"A\",\"state\":\"ok\",\"confirm\":[],\"checked\":true},{\"id\":12,\"title\":\"B\",\"state\":\"ok\",\"confirm\":[],\"checked\":true}],"
    + "\"job\":{\"id\":21,\"groupId\":3,\"state\":\"running\",\"step\":\"summarising\",\"text\":\"Summarising 2 chats…\",\"chatId\":40,\"title\":\"Trip\","
    + "\"chatIds\":[11,12],\"combineId\":0,\"combine\":null,\"error\":\"\",\"retryLabel\":\"\",\"createdAt\":100,\"updatedAt\":101}},"
    + "{\"id\":5,\"folderIds\":[7],\"chatIds\":[31,32],\"headline\":\"These 2 chats are all about the car\",\"title\":\"Car\",\"chats\":[],"
    + "\"job\":{\"id\":22,\"groupId\":5,\"state\":\"done\",\"step\":\"done\",\"text\":\"Combined into “Car”\",\"chatId\":41,\"title\":\"Car\",\"chatIds\":[31,32],"
    + "\"combineId\":9,\"combine\":{\"id\":9,\"chatId\":41,\"title\":\"Car\",\"sourceIds\":[31,32],\"text\":\"Combined 2 chats into “Car”\","
    + "\"undo\":{\"question\":\"Undo combining?\",\"removeLabel\":\"Remove the new chat\",\"keepLabel\":\"Keep it too\"}},\"error\":\"\",\"retryLabel\":\"\"}},"
    + "{\"id\":4,\"folderIds\":[7],\"chatIds\":[51,52,53],\"headline\":\"These 3 chats are all about the cabin\",\"title\":\"Cabin\",\"chats\":["
    + "{\"id\":51,\"title\":\"C\",\"state\":\"ask\",\"note\":\"Pinned\",\"confirm\":[\"pinned:51\"],\"checked\":true},{\"id\":52,\"title\":\"D\",\"state\":\"ok\",\"confirm\":[],\"checked\":true},"
    + "{\"id\":53,\"title\":\"E\",\"state\":\"ok\",\"confirm\":[],\"checked\":true}],"
    + "\"job\":{\"id\":23,\"groupId\":4,\"state\":\"failed\",\"step\":\"summarising\",\"text\":\"Couldn’t combine: the bot is away. Nothing was lost: the chats are as they were.\","
    + "\"chatId\":0,\"title\":\"Cabin\",\"chatIds\":[51,52,53],\"error\":\"the bot is away\",\"retryLabel\":\"Retry\"}},"
    + "{\"id\":6,\"folderIds\":[7],\"chatIds\":[61,62],\"headline\":\"These 2 chats are all about lunch\",\"title\":\"Lunch\",\"chats\":["
    + "{\"id\":61,\"title\":\"F\",\"state\":\"ask\",\"note\":\"An automation moves\",\"confirm\":[\"automation:61\"],\"checked\":true},{\"id\":62,\"title\":\"G\",\"state\":\"ok\",\"confirm\":[],\"checked\":true}],\"job\":null},"
    + "{\"id\":8,\"folderIds\":[7],\"chatIds\":[71,72],\"headline\":\"These 2 chats are all about tea\",\"title\":\"Tea\",\"chats\":["
    + "{\"id\":71,\"title\":\"H\",\"state\":\"ok\",\"confirm\":[],\"checked\":true},{\"id\":72,\"title\":\"I\",\"state\":\"ok\",\"confirm\":[],\"checked\":false}]}],"
    + "\"recent\":[],\"jobs\":[{\"id\":21,\"groupId\":3,\"state\":\"running\",\"text\":\"Summarising 2 chats…\"},{\"id\":22,\"groupId\":5,\"state\":\"done\",\"text\":\"Combined into “Car”\"},"
    + "{\"id\":23,\"groupId\":4,\"state\":\"failed\",\"text\":\"x\"}],"
    + "\"activity\":{\"active\":1,\"failed\":1,\"done\":1,\"text\":\"Combining 1 group… · 1 done · 1 group couldn’t be combined\"},\"computedAt\":1000,\"computing\":false}";

  @Test
  public void parsesJobsAndActivityAsTheGatewayWordsThem () {
    Tidy.View v = Tidy.parse(JOB_VIEW);
    assertNotNull(v);
    Tidy.Job run = v.group(3).job;
    assertNotNull(run);
    assertTrue(run.active());
    assertEquals("summarising", run.step);
    assertEquals("Summarising 2 chats…", run.text);
    assertEquals(40, run.chatId);
    assertEquals(Arrays.asList(11L, 12L), run.chatIds);
    assertFalse("under way: no ticks or Combine", v.group(3).open());
    Tidy.Job done = v.group(5).job;
    assertTrue(done.done());
    assertEquals(9, done.combineId);
    assertEquals("Undo with the job's combine", "Keep it too", done.combine.undo.keepLabel);
    Tidy.Job failed = v.group(4).job;
    assertTrue(failed.failed());
    assertEquals("Retry", failed.retryLabel);
    assertTrue("failed: the normal card again", v.group(4).open());
    assertNull("no job", v.group(6).job);
    assertNull("job absent (an older server)", v.group(8).job);
    assertEquals(3, v.jobs.size());
    assertEquals(1, v.activity.active);
    assertEquals("Combining 1 group… · 1 done · 1 group couldn’t be combined", v.activity.text);
    assertFalse(v.activity.doneOnly());
    assertTrue(v.active());
    assertTrue("an older server's view: no jobs, no activity", Tidy.parse(VIEW).jobs.isEmpty());
    assertNull(Tidy.parse(VIEW).activity);
    assertFalse(Tidy.parse(VIEW).active());
    assertNull("nothing to say", Tidy.parse("{\"groups\":[],\"activity\":null}").activity);
  }

  @Test
  public void aChatBeingMadeSaysSummarisingAndKeepsItThroughTheSavedChats () throws Exception {
    JSONObject chat = new JSONObject("{\"id\":40,\"title\":\"Trip\",\"updatedAt\":1,\"combining\":{\"jobId\":21,\"state\":\"summarising\",\"text\":\"summarising…\"}}");
    SusModel.ChatInfo c = GatewayBackend.parseChat(chat);
    assertNotNull(c.combining);
    assertEquals("summarising…", c.combining.text);
    assertEquals(21, c.combining.jobId);
    assertEquals(c.combining, GatewayBackend.parseChat(ChatStore.chatJson(c)).combining);
    assertEquals(c.combining, c.copy().combining);
    assertNull(GatewayBackend.parseChat(new JSONObject("{\"id\":1,\"combining\":null}")).combining);
    assertNull(GatewayBackend.parseChat(new JSONObject("{\"id\":1}")).combining);
  }

  @Test
  public void combineAllTakesTheOpenGroupsWithTwoOrMoreChecked () throws Exception {
    Tidy.View v = Tidy.parse(JOB_VIEW);
    List<Tidy.Group> groups = v.forFolder(7);
    assertTrue("cabin (failed), lunch, tea: open", Tidy.offersCombineAll(groups));
    java.util.Map<Long, Set<Long>> checked = new java.util.HashMap<>();
    List<Tidy.Pick> picks = Tidy.picks(groups, checked);
    // 3 under way and 5 done are left out; tea has one chat checked: left out and not counted.
    assertEquals(Arrays.asList(4L, 6L), pickIds(picks));
    assertEquals(5, Tidy.chatCount(picks));
    assertEquals("Combine all · 2 groups, 5 chats", Tidy.combineAllLabel(picks.size(), Tidy.chatCount(picks)));
    assertEquals("Combine all · 1 group, 1 chat", Tidy.combineAllLabel(1, 1));
    // His ticks count, not the server's: tea with both checked joins, the cabin with one left goes.
    checked.put(8L, new java.util.HashSet<>(Arrays.asList(71L, 72L)));
    checked.put(4L, new java.util.HashSet<>(Collections.singletonList(52L)));
    assertEquals(Arrays.asList(6L, 8L), pickIds(Tidy.picks(groups, checked)));
    checked.clear();
    // One "Before combining" across the groups: the pinned cabin chat and the lunch chat's automation.
    List<Tidy.Row> asks = Tidy.asksOf(picks);
    assertEquals(Arrays.asList(51L, 61L), Arrays.asList(asks.get(0).id, asks.get(1).id));
    assertEquals(Arrays.asList("pinned:51", "automation:61"), Tidy.tokens(asks));
    assertEquals("2 chats need your OK before 2 groups are combined:", Tidy.confirmAllText(2, 2));
    assertEquals("1 chat needs your OK before 1 group is combined:", Tidy.confirmAllText(1, 1));
    JSONObject b = new JSONObject(Tidy.combineAllBody(picks, 7, Tidy.tokens(asks), "k-all"));
    assertEquals(Tidy.PATH + "/combine-all", Tidy.COMBINE_ALL_PATH);
    assertEquals(2, b.getJSONArray("groups").length());
    assertEquals(4, b.getJSONArray("groups").getJSONObject(0).getLong("id"));
    assertEquals("[51,52,53]", b.getJSONArray("groups").getJSONObject(0).getJSONArray("chatIds").toString());
    assertEquals("[61,62]", b.getJSONArray("groups").getJSONObject(1).getJSONArray("chatIds").toString());
    assertEquals(7, b.getInt("folderId"));
    assertEquals("[\"pinned:51\",\"automation:61\"]", b.getJSONArray("confirm").toString());
    assertEquals("k-all", b.getString("clientKey"));
    assertFalse(new JSONObject(Tidy.combineAllBody(picks, 0, Collections.emptyList(), "k")).has("folderId"));
    // Fewer than two open groups: no Combine all.
    assertFalse(Tidy.offersCombineAll(Arrays.asList(v.group(3), v.group(6))));
    assertFalse(Tidy.offersCombineAll(Collections.singletonList(v.group(6))));
  }

  private static List<Long> pickIds (List<Tidy.Pick> picks) {
    List<Long> out = new java.util.ArrayList<>();
    for (Tidy.Pick p : picks) out.add(p.group.id);
    return out;
  }

  @Test
  public void combineAllsConfirmationIsOneListAcrossTheGroups () {
    Tidy.Refusal r = Tidy.refusal(409, "{\"error\":\"Confirm first\",\"title\":\"Before combining\",\"text\":\"2 chats need your OK before 2 groups are combined:\","
      + "\"confirm\":[{\"token\":\"pinned:51\",\"chatId\":51,\"groupId\":4,\"text\":\"C: Pinned\"},{\"token\":\"automation:61\",\"chatId\":61,\"groupId\":6,\"text\":\"F: moves\"}]}");
    assertTrue(r.asksToConfirm());
    assertEquals("Before combining", r.title);
    assertEquals("2 chats need your OK before 2 groups are combined:", r.text);
    assertEquals(4, r.confirm.get(0).groupId);
    assertEquals(6, r.confirm.get(1).groupId);
    assertEquals(Arrays.asList("pinned:51", "automation:61"), Tidy.askTokens(r.confirm));
    assertEquals("", Tidy.refusal(503, "down").title);
  }

  @Test
  public void readsTheBackgroundAnswersAndAnOlderServersOne () throws Exception {
    JSONObject b = new JSONObject(Tidy.combineBody(Arrays.asList(1L, 2L), 7, Collections.emptyList(), "k", true));
    assertTrue("asks for the background", b.getBoolean("background"));
    assertFalse("the old body is unchanged", new JSONObject(Tidy.combineBody(Arrays.asList(1L, 2L), 7, Collections.emptyList(), "k")).has("background"));
    Tidy.Started st = Tidy.started("{\"job\":{\"id\":21,\"groupId\":3,\"state\":\"queued\",\"text\":\"Combining…\",\"chatId\":40},\"view\":" + JOB_VIEW + "}");
    assertNotNull(st);
    assertEquals(21, st.job.id);
    assertNotNull(st.view);
    assertEquals(5, st.view.groups.size());
    // An older server ignores background and answers when it is done: {combine, chat}. Not a job; already done.
    String old = "{\"combine\":{\"id\":5,\"chatId\":40,\"title\":\"Trip\",\"sourceIds\":[11,12],\"text\":\"Combined 2 chats into “Trip”\",\"undo\":{}},\"chat\":{\"id\":40}}";
    assertNull(Tidy.started(old));
    Tidy.Combined c = Tidy.combined(old);
    Tidy.Group g = Tidy.parse(JOB_VIEW).group(6);
    Tidy.Job done = Tidy.doneJob(g, c);
    assertTrue(done.done());
    assertTrue(done.local());
    assertEquals("Combined into “Trip”", done.text);
    assertEquals(40, done.chatId);
    assertEquals(5, done.combineId);
    assertSame(c.combine, done.combine);
    Tidy.Job pending = Tidy.localJob(g, Arrays.asList(61L, 62L));
    assertTrue(pending.active());
    assertTrue(pending.local());
    assertEquals("Combining…", pending.text);
    Tidy.AllStarted all = Tidy.allStarted("{\"jobs\":[{\"id\":21,\"groupId\":3},{\"id\":24,\"groupId\":6}],\"skipped\":[{\"groupId\":8,\"error\":\"This suggestion was turned down\"}],\"view\":" + JOB_VIEW + "}");
    assertEquals(2, all.jobs.size());
    assertEquals(Collections.singletonList(8L), all.skipped);
    assertEquals("This suggestion was turned down", all.skippedError);
    assertNotNull(all.view);
    assertNull(Tidy.allStarted("{\"error\":\"x\"}"));
    assertTrue("no /combine-all: one group after another", Tidy.noCombineAll(404));
    assertFalse(Tidy.noCombineAll(409));
    assertFalse(Tidy.noCombineAll(503));
    assertEquals("/api/v1/tidy/jobs/21", Tidy.jobPath(21));
    assertEquals("/api/v1/tidy/jobs/21/retry", Tidy.retryPath(21));
    assertEquals("/api/v1/tidy/jobs/21/dismiss", Tidy.dismissJobPath(21));
  }

  @Test
  public void thePhonesStandInsShowUntilTheServerHasItsOwnJob () {
    Tidy.View v = Tidy.parse(JOB_VIEW);
    java.util.Map<Long, Tidy.Group> mine = new java.util.LinkedHashMap<>();
    Tidy.Group lunch = v.group(6);
    mine.put(6L, lunch.withJob(Tidy.localJob(lunch, Arrays.asList(61L, 62L))));
    Tidy.View shown = Tidy.overlay(v, mine);
    assertTrue("tapped: Combining… at once", shown.group(6).job.active());
    assertTrue(shown.active());
    // The server's own job wins over the stand-in.
    mine.put(3L, v.group(3).withJob(Tidy.localJob(v.group(3), Arrays.asList(11L, 12L))));
    assertEquals(21, Tidy.overlay(v, mine).group(3).job.id);
    // An older server dropped the combined group: the finished one stays in place, its combine not in recent.
    Tidy.Combined c = Tidy.combined("{\"combine\":{\"id\":9,\"chatId\":30,\"title\":\"Car rental\",\"sourceIds\":[31,32],\"text\":\"t\",\"undo\":{}},\"chat\":{\"id\":30}}");
    Tidy.View oldServer = Tidy.parse(VIEW).without(4);
    Tidy.Group acme = Tidy.parse(VIEW).group(4);
    java.util.Map<Long, Tidy.Group> done = new java.util.LinkedHashMap<>();
    done.put(4L, acme.withJob(Tidy.doneJob(acme, c)));
    Tidy.View after = Tidy.overlay(oldServer, done);
    assertNotNull(after.group(4));
    assertTrue(after.group(4).job.done());
    assertTrue("shown in place, not also in recent", after.recent.isEmpty());
    assertEquals(1, Tidy.parse(VIEW).recent.size());
    assertSame("nothing of the phone's: the server's view", v, Tidy.overlay(v, new java.util.HashMap<>()));
  }

  @Test
  public void asksAgainWhileAJobRunsFasterWithTheLiveConnectionDown () {
    Tidy.View running = Tidy.parse(JOB_VIEW);
    assertEquals(3000, Tidy.pollDelayMs(running, false));
    assertEquals(15000, Tidy.pollDelayMs(running, true));
    Tidy.View still = Tidy.parse(VIEW);
    assertEquals("nothing under way: no asking", 0, Tidy.pollDelayMs(still, false));
    assertEquals(0, Tidy.pollDelayMs(still, true));
    assertEquals(0, Tidy.pollDelayMs(null, false));
    // Only a failed and a done job: nothing to wait for.
    Tidy.View settled = running.withJob(3, null);
    assertEquals(0, Tidy.pollDelayMs(new Tidy.View(settled.groups, settled.recent, 0, false, new java.util.ArrayList<>(), null), false));
  }

  @Test
  public void aFinishedOnlyIndicatorGoesByItself () {
    Tidy.Activity done = new Tidy.Activity(0, 0, 2, "Combined 2 groups");
    assertTrue(done.doneOnly());
    assertTrue(Tidy.activityShows(done, 1000, 1000 + Tidy.DONE_SHOWN_MS - 1));
    assertFalse(Tidy.activityShows(done, 1000, 1000 + Tidy.DONE_SHOWN_MS));
    Tidy.Activity running = new Tidy.Activity(1, 0, 1, "Combining 1 group… · 1 done");
    assertTrue("under way: stays", Tidy.activityShows(running, 1000, 1000 + 60_000));
    assertTrue("failed: stays", Tidy.activityShows(new Tidy.Activity(0, 1, 0, "1 group couldn’t be combined"), 1000, 1000 + 60_000));
    assertFalse(Tidy.activityShows(null, 0, 0));
  }

  @Test
  public void offlineWordsForCombineAllAndRetry () {
    assertTrue(Tidy.offline(Tidy.Action.COMBINE_ALL).startsWith("Combining all the groups needs the server, and you're offline."));
    assertTrue(Tidy.offline(Tidy.Action.RETRY).startsWith("Retrying needs the server"));
  }

  // ------------------------------------------------------------------ the demo server, as the gateway

  private static String call (FakeBackend b, String method, String path, String body, String key) throws InterruptedException {
    BlockingQueue<Object[]> q = new ArrayBlockingQueue<>(1);
    b.request(method, path, body, key, (r, e) -> q.add(new Object[] {r, e}));
    Object[] got = q.poll(5, TimeUnit.SECONDS);
    assertNotNull("answered", got);
    if (got[1] != null) {
      SusException e = (SusException) got[1];
      return "ERR " + e.code + " " + (e.body != null ? e.body : e.getMessage());
    }
    return (String) got[0];
  }

  @Test
  public void demoCombinesAfterConfirmingAndUndoes () throws Exception {
    FakeBackend b = new FakeBackend(1);
    Tidy.View v = Tidy.parse(call(b, "GET", Tidy.PATH, null, null));
    assertNotNull(v);
    int travel = 0, work = 0;
    JSONArray fs = new JSONObject(call(b, "GET", "/api/v1/folders", null, null)).getJSONArray("folders");
    for (int i = 0; i < fs.length(); i++) {
      if ("Trips".equals(fs.getJSONObject(i).getString("title"))) travel = fs.getJSONObject(i).getInt("id");
      if ("Finance".equals(fs.getJSONObject(i).getString("title"))) work = fs.getJSONObject(i).getInt("id");
    }
    assertTrue(travel > 0 && work > 0);
    List<Tidy.Group> mine = v.forFolder(travel);
    assertEquals("Golvik and the cabin in Trips", 2, mine.size());
    assertEquals("Acme in Finance", "These 2 chats are all about the Acme invoice", v.forFolder(work).get(0).headline);
    Tidy.Group g = mine.get(0);
    assertEquals("These 4 chats are all about the Golvik trip", g.headline);
    assertEquals(1, v.recent.size());
    Set<Long> checked = Tidy.initiallyChecked(g);
    List<Long> ids = Tidy.chosen(g, checked);
    assertEquals(3, ids.size());

    // Without the pinned chat's token: 409 with what to confirm.
    String no = call(b, "POST", Tidy.combinePath(g.id), Tidy.combineBody(ids, travel, Collections.emptyList(), "k1"), "k1");
    assertTrue(no, no.startsWith("ERR 409 "));
    Tidy.Refusal r = Tidy.refusal(409, no.substring("ERR 409 ".length()));
    assertTrue(r.asksToConfirm());
    assertEquals(Tidy.tokens(Tidy.toConfirm(g, checked)), Tidy.askTokens(r.confirm));
    // A blocked chat sent anyway: refused with what is blocked.
    // The same example as the Mac: the pinned hotel (1) asks, the dinner (2) with its background task is blocked.
    assertEquals("Golvik hotel", g.chats.get(1).title);
    assertEquals("ask", g.chats.get(1).state);
    assertEquals("Dinner in Golvik", g.chats.get(2).title);
    assertEquals("blocked", g.chats.get(2).state);
    List<Long> all = Arrays.asList(g.chats.get(0).id, g.chats.get(1).id, g.chats.get(2).id);
    String blocked = call(b, "POST", Tidy.combinePath(g.id), Tidy.combineBody(all, travel, Tidy.askTokens(r.confirm), "k2"), "k2");
    assertTrue(blocked, blocked.startsWith("ERR 409 ") && blocked.contains("\"blocked\""));

    String yes = call(b, "POST", Tidy.combinePath(g.id), Tidy.combineBody(ids, travel, Tidy.askTokens(r.confirm), "k3"), "k3");
    Tidy.Combined done = Tidy.combined(yes);
    assertNotNull(yes, done);
    assertEquals("the same key: the same answer", yes, call(b, "POST", Tidy.combinePath(g.id), Tidy.combineBody(ids, travel, Tidy.askTokens(r.confirm), "k3"), "k3"));
    assertTrue(FakeBackend.serverChat(ids.get(0)).archived);
    assertEquals(ids, FakeBackend.serverChat(done.chatId).sourceChatIds);
    Tidy.View after = Tidy.parse(call(b, "GET", Tidy.PATH, null, null));
    assertNull("combined the old way (no job): gone from the view", after.group(g.id));
    assertEquals(2, after.recent.size());
    JSONArray folders = new JSONObject(call(b, "GET", "/api/v1/folders", null, null)).getJSONArray("folders");
    boolean filed = false;
    for (int i = 0; i < folders.length(); i++) {
      JSONObject f = folders.getJSONObject(i);
      if (f.getInt("id") == travel) filed = f.getJSONArray("chatIds").toString().contains(String.valueOf(done.chatId));
    }
    assertTrue("the new chat is in the folder it was combined from", filed);

    Tidy.View undone = Tidy.parse(call(b, "POST", Tidy.undoPath(done.combine.id), Tidy.undoBody(false), "k4"));
    assertNotNull(undone.group(g.id));
    assertFalse(FakeBackend.serverChat(ids.get(0)).archived);
    assertNull("the new chat removed", b.serverChatOf(done.chatId));

    Tidy.View dismissed = Tidy.parse(call(b, "POST", Tidy.dismissPath(g.id), "{}", null));
    assertNull(dismissed.group(g.id));
  }

  @Test
  public void demoHintContinuesThere () throws Exception {
    FakeBackend b = new FakeBackend(1);
    long checkIn = b.chatIdByTitle("Hotel check-in time"), hotel = b.chatIdByTitle("Golvik hotel");
    Tidy.Hint h = FakeBackend.serverChat(checkIn).continueHint;
    assertNotNull(h);
    assertEquals(hotel, h.chatId);
    assertEquals(hotel, Tidy.continuedChat(call(b, "POST", Tidy.hintPath(checkIn, true), "{}", null)));
    assertTrue(FakeBackend.serverChat(checkIn).archived);
    assertNull(FakeBackend.serverChat(checkIn).continueHint);
    assertTrue(call(b, "POST", Tidy.hintPath(checkIn, true), "{}", null).startsWith("ERR 404"));
  }

  @Test
  public void demoOfflineFailsAsTheNetwork () throws Exception {
    FakeBackend b = new FakeBackend(1);
    FakeBackend.setNetwork("offline");
    try {
      assertTrue(call(b, "POST", Tidy.dismissPath(1), "{}", null).startsWith("ERR 0 "));
    } finally {
      FakeBackend.setNetwork("normal");
    }
  }

  private static Tidy.View waitFor (FakeBackend b, java.util.function.Predicate<Tidy.View> done) throws Exception {
    Tidy.View v = null;
    for (int i = 0; i < 100; i++) {
      v = Tidy.parse(call(b, "GET", Tidy.PATH, null, null));
      if (done.test(v)) return v;
      Thread.sleep(50);
    }
    throw new AssertionError("the demo's jobs never got there: " + call(b, "GET", Tidy.PATH, null, null));
  }

  private static int folder (FakeBackend b, String title) throws Exception {
    JSONArray fs = new JSONObject(call(b, "GET", "/api/v1/folders", null, null)).getJSONArray("folders");
    for (int i = 0; i < fs.length(); i++) if (title.equals(fs.getJSONObject(i).getString("title"))) return fs.getJSONObject(i).getInt("id");
    return 0;
  }

  @Test
  public void demoCombinesAllInTheBackgroundWithOneConfirmationAndRetries () throws Exception {
    long q = DemoTidy.queuedMs, s = DemoTidy.summarisingMs, f = DemoTidy.finishingMs;
    DemoTidy.queuedMs = 20;
    DemoTidy.summarisingMs = 60;
    DemoTidy.finishingMs = 20;
    try {
      FakeBackend b = new FakeBackend(1);
      int trips = folder(b, "Trips");
      Tidy.View v = Tidy.parse(call(b, "GET", Tidy.PATH, null, null));
      List<Tidy.Group> groups = v.forFolder(trips);
      assertTrue(Tidy.offersCombineAll(groups));
      List<Tidy.Pick> picks = Tidy.picks(groups, new java.util.HashMap<>());
      assertEquals(2, picks.size());
      assertEquals(5, Tidy.chatCount(picks));
      // Without the tokens: ONE 409 listing what both groups need (the pinned hotel, the cabin's automation).
      String no = call(b, "POST", Tidy.COMBINE_ALL_PATH, Tidy.combineAllBody(picks, trips, Collections.emptyList(), "a1"), "a1");
      assertTrue(no, no.startsWith("ERR 409 "));
      Tidy.Refusal r = Tidy.refusal(409, no.substring("ERR 409 ".length()));
      assertTrue(r.asksToConfirm());
      assertEquals(2, r.confirm.size());
      assertEquals("Before combining", r.title);
      assertEquals("2 chats need your OK before 2 groups are combined:", r.text);
      assertEquals(Tidy.tokens(Tidy.asksOf(picks)), Tidy.askTokens(r.confirm));
      assertTrue("nothing started", Tidy.parse(call(b, "GET", Tidy.PATH, null, null)).jobs.isEmpty());

      Tidy.AllStarted all = Tidy.allStarted(call(b, "POST", Tidy.COMBINE_ALL_PATH, Tidy.combineAllBody(picks, trips, Tidy.askTokens(r.confirm), "a2"), "a2"));
      assertNotNull(all);
      assertEquals(2, all.jobs.size());
      Tidy.Job golvik = all.jobs.get(0);
      assertTrue("answered at once", golvik.active());
      assertTrue("its new chat is listed at once", golvik.chatId > 0);
      SusModel.ChatInfo made = b.serverChatOf(golvik.chatId);
      assertEquals("summarising…", made.combining.text);
      assertFalse("the originals stay until it is done", FakeBackend.serverChat(picks.get(0).chatIds.get(0)).archived);
      assertTrue("the group stays in its place", all.view.group(golvik.groupId).job.active());
      assertNotNull(all.view.activity);
      assertTrue(all.view.activity.text, all.view.activity.text.startsWith("Combining 2 groups…"));

      Tidy.View after = waitFor(b, x -> !x.active());
      Tidy.Group g = after.group(golvik.groupId);
      assertTrue(g.job.done());
      assertEquals("Combined into “Golvik trip”", g.job.text);
      assertNotNull("Undo", g.job.combine);
      assertNull("the digest is in", b.serverChatOf(golvik.chatId).combining);
      assertTrue(b.serverMessagesOf(golvik.chatId).get(0).text.startsWith("I combined 3 chats"));
      assertTrue(FakeBackend.serverChat(picks.get(0).chatIds.get(0)).archived);
      for (Tidy.Combine c : after.recent) assertFalse("in place, not in recent", c.id == g.job.combineId);
      // The cabin's first try fails: nothing lost, its new chat gone, Retry.
      Tidy.Group cabin = after.group(DemoTidy.CABIN);
      assertTrue(cabin.job.failed());
      assertEquals("Retry", cabin.job.retryLabel);
      assertTrue(cabin.job.text, cabin.job.text.startsWith("Couldn’t combine: the bot didn’t answer while summarising. Nothing was lost"));
      assertTrue(cabin.open());
      assertEquals(0, cabin.job.chatId);
      assertEquals("1 group couldn’t be combined", after.activity.text.substring(after.activity.text.lastIndexOf(" · ") + 3));
      assertTrue(call(b, "GET", Tidy.jobPath(cabin.job.id), null, null).contains("\"failed\""));

      Tidy.Started again = Tidy.started(call(b, "POST", Tidy.retryPath(cabin.job.id), "{}", "r1"));
      assertNotNull(again);
      assertTrue(again.job.active());
      Tidy.View ok = waitFor(b, x -> x.group(DemoTidy.CABIN) != null && x.group(DemoTidy.CABIN).job != null && x.group(DemoTidy.CABIN).job.done());
      assertEquals("Combined into “Lake cabin weekend”", ok.group(DemoTidy.CABIN).job.text);

      // Undo from the card: the originals come back, the group is offered again without its job.
      Tidy.View undone = Tidy.parse(call(b, "POST", Tidy.undoPath(ok.group(DemoTidy.CABIN).job.combineId), Tidy.undoBody(false), "u1"));
      assertNotNull(undone.group(DemoTidy.CABIN));
      assertNull(undone.group(DemoTidy.CABIN).job);
    } finally {
      DemoTidy.queuedMs = q;
      DemoTidy.summarisingMs = s;
      DemoTidy.finishingMs = f;
    }
  }

  @Test
  public void demoCombinesOneGroupInTheBackgroundAndDismissesAFailure () throws Exception {
    long q = DemoTidy.queuedMs, s = DemoTidy.summarisingMs, f = DemoTidy.finishingMs;
    DemoTidy.queuedMs = 20;
    DemoTidy.summarisingMs = 60;
    DemoTidy.finishingMs = 20;
    try {
      FakeBackend b = new FakeBackend(1);
      int trips = folder(b, "Trips");
      Tidy.Group cabin = Tidy.parse(call(b, "GET", Tidy.PATH, null, null)).group(DemoTidy.CABIN);
      List<Long> ids = Tidy.chosen(cabin, Tidy.initiallyChecked(cabin));
      String asks = call(b, "POST", Tidy.combinePath(cabin.id), Tidy.combineBody(ids, trips, Collections.emptyList(), "c1", true), "c1");
      assertTrue(asks, asks.startsWith("ERR 409 "));
      Tidy.Refusal r = Tidy.refusal(409, asks.substring(8));
      Tidy.Started st = Tidy.started(call(b, "POST", Tidy.combinePath(cabin.id), Tidy.combineBody(ids, trips, Tidy.askTokens(r.confirm), "c2", true), "c2"));
      assertNotNull(st);
      assertEquals("the same key: the same job", st.job.id, Tidy.started(call(b, "POST", Tidy.combinePath(cabin.id),
        Tidy.combineBody(ids, trips, Tidy.askTokens(r.confirm), "c2", true), "c2")).job.id);
      Tidy.View failed = waitFor(b, x -> x.group(DemoTidy.CABIN).job != null && x.group(DemoTidy.CABIN).job.failed());
      Tidy.View hidden = Tidy.parse(call(b, "POST", Tidy.dismissJobPath(failed.group(DemoTidy.CABIN).job.id), "{}", null));
      assertNull("dismissed: the normal card", hidden.group(DemoTidy.CABIN).job);
      assertNull(hidden.activity);
    } finally {
      DemoTidy.queuedMs = q;
      DemoTidy.summarisingMs = s;
      DemoTidy.finishingMs = f;
    }
  }
}
