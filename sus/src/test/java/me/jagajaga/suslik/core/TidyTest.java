package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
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
    assertEquals("Tidy up · 1 group", Tidy.pillLabel(1, false));
    assertEquals("Tidy up · 2 groups", Tidy.pillLabel(2, false));
    assertEquals("Порядок · 1 группа", Tidy.pillLabel(1, true));
    assertEquals("Порядок · 3 группы", Tidy.pillLabel(3, true));
    assertEquals("Порядок · 11 групп", Tidy.pillLabel(11, true));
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
    JSONObject b = new JSONObject(Tidy.combineBody(Arrays.asList(11L, 12L), 7, Collections.singletonList("pinned:11"), true, "k-1"));
    assertEquals("[11,12]", b.getJSONArray("chatIds").toString());
    assertEquals(7, b.getInt("folderId"));
    assertEquals("[\"pinned:11\"]", b.getJSONArray("confirm").toString());
    assertEquals("ru", b.getString("lang"));
    assertEquals("k-1", b.getString("clientKey"));
    assertFalse("no folder: no folderId", new JSONObject(Tidy.combineBody(Arrays.asList(1L, 2L), 0, Collections.emptyList(), false, "k")).has("folderId"));
    assertEquals("en", new JSONObject(Tidy.combineBody(Arrays.asList(1L, 2L), 0, Collections.emptyList(), false, "k")).getString("lang"));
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
    assertEquals("Combining needs the server, and you're offline. Try again when you're back online.", Tidy.offline(Tidy.Action.COMBINE, false));
    assertTrue(Tidy.offline(Tidy.Action.UNDO, false).startsWith("Undoing needs the server"));
    assertTrue(Tidy.offline(Tidy.Action.COMBINE, true).startsWith("Для объединения нужен сервер"));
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
    assertEquals("Golvik in Trips", 1, mine.size());
    assertEquals("Acme in Finance", "These 2 chats are all about the Acme invoice", v.forFolder(work).get(0).headline);
    Tidy.Group g = mine.get(0);
    assertEquals("These 4 chats are all about the Golvik trip", g.headline);
    assertEquals(1, v.recent.size());
    Set<Long> checked = Tidy.initiallyChecked(g);
    List<Long> ids = Tidy.chosen(g, checked);
    assertEquals(3, ids.size());

    // Without the pinned chat's token: 409 with what to confirm.
    String no = call(b, "POST", Tidy.combinePath(g.id), Tidy.combineBody(ids, travel, Collections.emptyList(), false, "k1"), "k1");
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
    String blocked = call(b, "POST", Tidy.combinePath(g.id), Tidy.combineBody(all, travel, Tidy.askTokens(r.confirm), false, "k2"), "k2");
    assertTrue(blocked, blocked.startsWith("ERR 409 ") && blocked.contains("\"blocked\""));

    String yes = call(b, "POST", Tidy.combinePath(g.id), Tidy.combineBody(ids, travel, Tidy.askTokens(r.confirm), false, "k3"), "k3");
    Tidy.Combined done = Tidy.combined(yes);
    assertNotNull(yes, done);
    assertEquals("the same key: the same answer", yes, call(b, "POST", Tidy.combinePath(g.id), Tidy.combineBody(ids, travel, Tidy.askTokens(r.confirm), false, "k3"), "k3"));
    assertTrue(FakeBackend.serverChat(ids.get(0)).archived);
    assertEquals(ids, FakeBackend.serverChat(done.chatId).sourceChatIds);
    Tidy.View after = Tidy.parse(call(b, "GET", Tidy.PATH, null, null));
    assertNull("combined: gone from the view", after.group(g.id));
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
}
