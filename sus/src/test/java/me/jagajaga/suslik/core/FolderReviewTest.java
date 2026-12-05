package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class FolderReviewTest {
  private static final String VIEW = "{\"folders\":[{\"id\":1,\"title\":\"Work\",\"emoji\":\"💻\",\"chatIds\":[5]},{\"id\":2,\"title\":\"Plans\",\"emoji\":\"🗓️\",\"chatIds\":[]}],"
    + "\"suggestions\":["
    + "{\"id\":10,\"kind\":\"add\",\"folderId\":1,\"chatIds\":[7,8],\"chatTitles\":[\"Seven\",\"Eight\"],\"text\":\"Add 2\"},"
    + "{\"id\":11,\"kind\":\"create\",\"title\":\"Trips\",\"emoji\":\"✈️\",\"chatIds\":[9,7],\"text\":\"New folder\"},"
    + "{\"id\":12,\"kind\":\"merge\",\"fromId\":2,\"intoId\":1,\"chatIds\":[],\"text\":\"Merge\"},"
    + "{\"id\":13,\"kind\":\"add\",\"folderId\":2,\"source\":\"similar\",\"chatIds\":[3],\"text\":\"Add 1\"},"
    + "{\"id\":14,\"kind\":\"add\",\"folderId\":1,\"source\":\"similar\",\"chatIds\":[4],\"text\":\"Add 1\"},"
    + "{\"id\":15,\"kind\":\"add\",\"folderId\":2,\"source\":\"similar\",\"chatIds\":[6],\"text\":\"Add 1\"}"
    + "],\"building\":false}";

  private static List<String> keys (List<FolderReview.Item> items) {
    List<String> out = new ArrayList<>();
    for (FolderReview.Item i : items) out.add(i.key());
    return out;
  }

  @Test
  public void oneItemPerChatSimilarFirst () {
    SusFolders.View v = SusFolders.parse(VIEW);
    List<FolderReview.Item> items = FolderReview.items(v.suggestions);
    // Similar: folder 2's search is the latest (id 15), so its picks lead, in id order; then folder 1's; then the rest.
    assertEquals(java.util.Arrays.asList("13:3", "15:6", "14:4", "10:7", "10:8", "11:9", "12:0"), keys(items));
    assertEquals("Eight", items.get(4).chatTitle);
    assertEquals("💻 Work", FolderReview.folderName(v, items.get(3)));
    assertEquals("✈️ Trips", FolderReview.folderName(v, items.get(5)));
    assertEquals(2, items.get(5).chats().length); // a new folder takes all its chats
    assertEquals(1, items.get(3).chats().length);
  }

  /** The server's reason is shown under every row, whatever its kind; an older server's row has none. */
  @Test
  public void reasonUnderAChatSuggestion () {
    String v = "{\"folders\":[{\"id\":1,\"title\":\"Work\",\"emoji\":\"💻\",\"chatIds\":[]}],\"suggestions\":["
      + "{\"id\":1,\"kind\":\"add\",\"folderId\":1,\"chatIds\":[7],\"why\":\" Invoices, like your other Work chats \",\"text\":\"Add 1\"},"
      + "{\"id\":2,\"kind\":\"add\",\"folderId\":1,\"chatIds\":[8],\"text\":\"Add 1\"},"
      + "{\"id\":3,\"kind\":\"create\",\"title\":\"Trips\",\"why\":\"x\",\"chatIds\":[9],\"text\":\"New\"}]}";
    List<FolderReview.Item> items = FolderReview.items(SusFolders.parse(v).suggestions);
    assertEquals("Invoices, like your other Work chats", FolderReview.reason(items.get(0)));
    assertEquals("", FolderReview.reason(items.get(1)));
    assertEquals("x", FolderReview.reason(items.get(2)));
  }

  /** The demo server suggests as the gateway does: one suggestion per chat, each with its reason. */
  @Test
  public void demoSuggestsOnePerChatWithAReason () {
    FakeBackend fb = new FakeBackend(0);
    List<FolderReview.Item> items = FolderReview.items(SusFolders.parse(fb.folders().route("GET", "/api/v1/folders", null)).suggestions);
    assertEquals(2, items.size());
    java.util.Set<Long> chats = new java.util.HashSet<>();
    for (FolderReview.Item i : items) {
      assertEquals(1, i.suggestion.chatIds.length);
      assertTrue(chats.add(i.chatId));
      assertTrue(!FolderReview.reason(i).isEmpty());
    }
  }

  /**
   * The demo suggests what the gateway would: every row has a reason, a chat goes to a folder it is not in, and a
   * merge of folders that do not share their chats is not offered (src/folders.js MERGE_OVERLAP).
   */
  @Test
  public void demoFollowsTheGatewaysRules () {
    FakeBackend fb = new FakeBackend(0);
    DemoFolders demo = fb.folders();
    SusFolders.View v = SusFolders.parse(demo.route("GET", "/api/v1/folders", null));
    for (FolderReview.Item i : FolderReview.items(v.suggestions)) {
      assertTrue(i.key() + " has a reason", !FolderReview.reason(i).isEmpty());
      assertTrue(i.key() + " is for a folder the chat is not in", !v.folder(i.suggestion.folderId).chatIds.contains(i.chatId));
    }
    int mail = -1, plans = -1;
    for (SusFolders.Folder f : v.folders) { if (f.title.equals("Mail")) mail = f.id; if (f.title.equals("Plans")) plans = f.id; }
    demo.suggestMerge(mail, plans);
    v = SusFolders.parse(demo.route("GET", "/api/v1/folders", null));
    for (SusFolders.Suggestion s : v.suggestions) assertTrue("no merge of folders with nothing in common", !"merge".equals(s.kind));
    for (long c : v.folder(mail).chatIds) demo.addChat(plans, c, false);
    demo.suggestMerge(mail, plans);
    v = SusFolders.parse(demo.route("GET", "/api/v1/folders", null));
    SusFolders.Suggestion merge = null;
    for (SusFolders.Suggestion s : v.suggestions) if ("merge".equals(s.kind)) merge = s;
    assertTrue(merge != null);
    assertEquals("All 3 of its chats are already in Plans", merge.why);
  }

  @Test
  public void decidesOneChatOfSeveral () throws Exception {
    SusFolders.View v = SusFolders.parse(VIEW);
    List<FolderReview.Item> items = FolderReview.items(v.suggestions);
    assertEquals(7L, new JSONObject(FolderReview.decideBody(items.get(3))).getLong("chatId"));
    assertEquals("{}", FolderReview.decideBody(items.get(0))); // its only chat: the whole suggestion
    assertEquals("{}", FolderReview.decideBody(items.get(5)));
    assertEquals("{}", FolderReview.decideBody(items.get(6)));
    JSONObject nf = new JSONObject(FolderReview.newFolderBody("Trips", "✈️", new long[] {9, 7}));
    assertEquals("Trips", nf.getString("title"));
    assertEquals(2, nf.getJSONArray("chatIds").length());
  }

  @Test
  public void nextOpensTheFollowingOne () {
    List<FolderReview.Item> before = FolderReview.items(SusFolders.parse(VIEW).suggestions);
    // 10:7 decided: the server keeps 10 with chat 8 only.
    String after = VIEW.replace("\"chatIds\":[7,8],\"chatTitles\":[\"Seven\",\"Eight\"]", "\"chatIds\":[8],\"chatTitles\":[\"Eight\"]");
    List<FolderReview.Item> now = FolderReview.items(SusFolders.parse(after).suggestions);
    assertEquals("10:8", FolderReview.next(before, before.get(3), now).key());
    // The last one decided: the one before it.
    List<FolderReview.Item> lastGone = new ArrayList<>(before.subList(0, 6));
    assertEquals("11:9", FolderReview.next(before, before.get(6), lastGone).key());
    assertNull(FolderReview.next(before, before.get(0), new ArrayList<>()));
  }

  @Test
  public void parsesFindSimilar () {
    List<SusFolders.Suggestion> found = FolderReview.parseSimilar("{\"suggestions\":[{\"id\":20,\"kind\":\"add\",\"folderId\":1,\"source\":\"similar\",\"chatIds\":[3]},{\"id\":21,\"kind\":\"add\",\"folderId\":1,\"source\":\"similar\",\"chatIds\":[6]}]}");
    assertEquals(2, found.size());
    assertTrue(FolderReview.isSimilar(found.get(0)));
    assertEquals(2, FolderReview.chatCount(found));
    assertEquals(0, FolderReview.parseSimilar("{}").size());
  }

  /** The demo server answers as the gateway: one chat of a suggestion at a time, Find Similar as one-chat picks. */
  @Test
  public void demoServerDecidesChatByChat () throws Exception {
    FakeBackend fb = new FakeBackend(0);
    DemoFolders demo = fb.folders();
    SusFolders.View v = SusFolders.parse(demo.route("GET", "/api/v1/folders", null));
    List<FolderReview.Item> items = FolderReview.items(v.suggestions);
    assertEquals(2, items.size());
    FolderReview.Item first = items.get(0);
    SusFolders.View after = SusFolders.parse(demo.route("POST", "/api/v1/folders/suggestions/" + first.suggestion.id + "/accept", FolderReview.decideBody(first)));
    assertTrue(after.folder(first.suggestion.folderId).chatIds.contains(first.chatId));
    List<FolderReview.Item> left = FolderReview.items(after.suggestions);
    assertEquals(1, left.size());
    assertEquals(items.get(1).key(), FolderReview.next(items, first, left).key());
    after = SusFolders.parse(demo.route("POST", "/api/v1/folders/suggestions/" + left.get(0).suggestion.id + "/dismiss", FolderReview.decideBody(left.get(0))));
    assertEquals(0, after.suggestions.size());
    int dismissedFor = left.get(0).suggestion.folderId;
    assertTrue(!after.folder(dismissedFor).chatIds.contains(left.get(0).chatId));

    List<SusFolders.Suggestion> found = FolderReview.parseSimilar(demo.route("POST", "/api/v1/folders/" + dismissedFor + "/similar", "{}"));
    assertTrue(!found.isEmpty());
    for (SusFolders.Suggestion s : found) {
      assertTrue(FolderReview.isSimilar(s));
      assertTrue("a dismissed chat is never offered again", s.chatIds[0] != left.get(0).chatId);
    }
    List<FolderReview.Item> now = FolderReview.items(SusFolders.parse(demo.route("GET", "/api/v1/folders", null)).suggestions);
    assertEquals(found.get(0).id, now.get(0).suggestion.id);
  }

  /**
   * A reason is never cut (the owner: nothing cut off): the row gives it at least 3 lines to wrap onto, enough for the
   * longest the server makes (~45 characters) after "Suslik would file this · " on a 360dp phone. The emulator's
   * folders check (smoke.sh) asserts on the real layout that no row's text is ellipsized.
   */
  @Test
  public void aReasonWrapsInsteadOfBeingCut () {
    assertTrue("a reason may take 3 lines or more", FolderReview.REASON_LINES >= 3);
    assertEquals("no reason: one line, where the chat goes", 1, FolderReview.rowLines(""));
    assertEquals(1, FolderReview.rowLines(null));
    assertEquals("where it goes, then the reason's lines", 1 + FolderReview.REASON_LINES, FolderReview.rowLines("Suslik would file this · A trip, like your Golvik chats"));
  }
}
