package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

// feature: chats.folders.suggestions.multiselect
public class SuggestionSelectionTest {
  // Work has chat 5; suggestions: chats 7 and 8 for Work, a new folder Trips with 9 and 7, a merge, chat 3 for Plans.
  private static final String VIEW = "{\"folders\":[{\"id\":1,\"title\":\"Work\",\"emoji\":\"💻\",\"chatIds\":[5]},{\"id\":2,\"title\":\"Plans\",\"emoji\":\"🗓️\",\"chatIds\":[9]}],"
    + "\"suggestions\":["
    + "{\"id\":10,\"kind\":\"add\",\"folderId\":1,\"chatIds\":[7,8],\"chatTitles\":[\"Seven\",\"Eight\"],\"text\":\"Add 2\"},"
    + "{\"id\":11,\"kind\":\"create\",\"title\":\"Trips\",\"emoji\":\"✈️\",\"chatIds\":[9,7],\"text\":\"New folder\"},"
    + "{\"id\":12,\"kind\":\"merge\",\"fromId\":2,\"intoId\":1,\"chatIds\":[],\"text\":\"Merge\"},"
    + "{\"id\":13,\"kind\":\"add\",\"folderId\":2,\"chatIds\":[3],\"chatTitles\":[\"Three\"],\"text\":\"Add 1\"}"
    + "],\"building\":false}";

  private static final SusFolders.View V = SusFolders.parse(VIEW);
  /** 10:7, 10:8, 11:9, 12:0, 13:3 */
  private static final List<FolderReview.Item> LISTED = FolderReview.items(V.suggestions);

  private static List<String> keys (List<FolderReview.Item> items) {
    List<String> out = new ArrayList<>();
    for (FolderReview.Item i : items) out.add(i.key());
    return out;
  }

  private static FolderReview.Item item (String key) {
    for (FolderReview.Item i : LISTED) if (i.key().equals(key)) return i;
    throw new AssertionError("no item " + key);
  }

  private static List<FolderReview.Item> items (String... keys) {
    List<FolderReview.Item> out = new ArrayList<>();
    for (String k : keys) out.add(item(k));
    return out;
  }

  private static List<String> sent (List<SuggestionSelection.Step> steps) {
    List<String> out = new ArrayList<>();
    for (SuggestionSelection.Step s : steps) for (SuggestionSelection.Call c : s.calls) out.add(c.toString());
    return out;
  }

  @Test public void listIsAsTheTestsAssume () {
    assertEquals(Arrays.asList("10:7", "10:8", "11:9", "12:0", "13:3"), keys(LISTED));
  }

  @Test public void togglesInAndOut () {
    SuggestionSelection s = new SuggestionSelection();
    assertFalse(s.isActive());
    assertTrue(s.toggle(item("10:8")));
    assertTrue(s.toggle(item("10:7")));
    assertEquals(2, s.count());
    assertTrue(s.contains(item("10:7")));
    assertFalse(s.contains(item("13:3")));
    assertFalse(s.toggle(item("10:8")));
    assertFalse(s.contains(item("10:8")));
    assertFalse(s.toggle(item("10:7")));
    assertFalse(s.isActive());
  }

  @Test public void selectedItemsFollowTheListOrder () {
    SuggestionSelection s = new SuggestionSelection();
    s.toggle(item("13:3"));
    s.toggle(item("10:7"));
    s.toggle(item("12:0"));
    assertEquals(Arrays.asList("10:7", "12:0", "13:3"), keys(s.items(LISTED)));
  }

  @Test public void selectAllAddsTheRest () {
    SuggestionSelection s = new SuggestionSelection();
    s.toggle(item("11:9"));
    assertTrue(s.selectAll(LISTED));
    assertEquals(5, s.count());
    assertEquals(keys(LISTED), keys(s.items(LISTED)));
    assertFalse(s.selectAll(LISTED));
  }

  @Test public void reloadDropsItemsNoLongerListed () {
    SuggestionSelection s = new SuggestionSelection();
    s.toggle(item("10:7"));
    s.toggle(item("13:3"));
    // 13 was decided on another device: one stays selected.
    assertFalse(s.retain(items("10:7", "10:8", "12:0")));
    assertEquals(1, s.count());
    assertEquals(Collections.singletonList("10:7"), keys(s.items(LISTED)));
    // The other too: that ends the selection.
    assertTrue(s.retain(items("12:0")));
    assertFalse(s.isActive());
    assertFalse(new SuggestionSelection().retain(LISTED)); // nothing was selected: nothing ended
    // An action works on what is still listed only.
    s.toggle(item("10:8"));
    assertEquals(Collections.emptyList(), keys(s.items(items("12:0"))));
  }

  @Test public void aMixedSelectionSaysWhatCanMove () {
    List<FolderReview.Item> all = LISTED;
    assertEquals(Arrays.asList("10:7", "10:8", "11:9", "13:3"), keys(SuggestionSelection.chatItems(all)));
    assertEquals(1, SuggestionSelection.skipped(all));
    assertEquals(0, SuggestionSelection.skipped(items("10:7", "13:3")));
    assertFalse(SuggestionSelection.hasChats(item("12:0")));
    // Chat 7 is in two of them: it goes to the folder once.
    assertEquals("[7, 8, 9, 3]", Arrays.toString(SuggestionSelection.chats(SuggestionSelection.chatItems(all))));
  }

  @Test public void acceptSaysWhereTheChatsGoFolderByFolder () {
    List<SuggestionSelection.Share> shares = SuggestionSelection.byFolder(V, LISTED);
    assertEquals(3, shares.size());
    assertEquals("💻 Work", shares.get(0).folder);
    assertEquals(2, shares.get(0).chats);
    assertEquals("✈️ Trips", shares.get(1).folder);
    assertEquals(2, shares.get(1).chats); // the new folder takes both its chats
    assertEquals("🗓️ Plans", shares.get(2).folder);
    assertEquals(1, shares.get(2).chats);
    assertEquals(0, SuggestionSelection.byFolder(V, items("12:0")).size());
  }

  @Test public void acceptAndDismissDecideEachItemItsOwnWay () throws Exception {
    List<SuggestionSelection.Step> accept = SuggestionSelection.decide(LISTED, true);
    assertEquals(5, accept.size());
    assertEquals(Arrays.asList(
      "POST /api/v1/folders/suggestions/10/accept {\"chatId\":7}",
      "POST /api/v1/folders/suggestions/10/accept {\"chatId\":8}",
      "POST /api/v1/folders/suggestions/11/accept {}",
      "POST /api/v1/folders/suggestions/12/accept {}",
      "POST /api/v1/folders/suggestions/13/accept {}"), sent(accept));
    List<SuggestionSelection.Step> dismiss = SuggestionSelection.decide(items("10:8", "12:0"), false);
    assertEquals(Arrays.asList(
      "POST /api/v1/folders/suggestions/10/dismiss {\"chatId\":8}",
      "POST /api/v1/folders/suggestions/12/dismiss {}"), sent(dismiss));
    assertEquals("10:8", dismiss.get(0).item.key());
    // The same body the one-by-one review sends.
    assertEquals(FolderReview.decideBody(item("10:8")), dismiss.get(0).calls.get(0).body);
  }

  @Test public void moveAddsTheChatsByHandThenAnswersTheSuggestion () {
    // To Plans (2), which has chat 9 already. The merge gets no step.
    List<SuggestionSelection.Step> steps = SuggestionSelection.move(V, 2, LISTED);
    assertEquals(Arrays.asList("10:7", "10:8", "11:9", "13:3"), keys(stepItems(steps)));
    assertEquals(Arrays.asList(
      "PUT /api/v1/folders/2/chats/7", "POST /api/v1/folders/suggestions/10/dismiss {\"chatId\":7}",
      "PUT /api/v1/folders/2/chats/8", "POST /api/v1/folders/suggestions/10/dismiss {\"chatId\":8}",
      // the new-folder suggestion: its chats not yet in Plans, then the whole suggestion
      "PUT /api/v1/folders/2/chats/7", "POST /api/v1/folders/suggestions/11/dismiss {}",
      // suggested for Plans itself: accepted, not dismissed
      "POST /api/v1/folders/suggestions/13/accept {}"), sent(steps));
    // The owner's own add comes before the answer: a refused add leaves the suggestion pending.
    assertEquals("PUT", steps.get(0).calls.get(0).method);
    assertNull(steps.get(0).calls.get(0).body);
  }

  private static List<FolderReview.Item> stepItems (List<SuggestionSelection.Step> steps) {
    List<FolderReview.Item> out = new ArrayList<>();
    for (SuggestionSelection.Step s : steps) out.add(s.item);
    return out;
  }

  @Test public void newFolderTakesEveryChatOnceThenAnswersEachSuggestion () throws Exception {
    SuggestionSelection.Call make = SuggestionSelection.newFolder("Taxes", "🧮", LISTED);
    assertEquals("POST /api/v1/folders", make.method + " " + make.path);
    JSONObject body = new JSONObject(make.body);
    assertEquals("Taxes", body.getString("title"));
    assertEquals("🧮", body.getString("emoji"));
    assertEquals("[7,8,9,3]", body.getJSONArray("chatIds").toString());
    assertEquals(Arrays.asList(
      "POST /api/v1/folders/suggestions/10/dismiss {\"chatId\":7}",
      "POST /api/v1/folders/suggestions/10/dismiss {\"chatId\":8}",
      "POST /api/v1/folders/suggestions/11/dismiss {}",
      "POST /api/v1/folders/suggestions/13/dismiss {}"), sent(SuggestionSelection.afterNewFolder(LISTED)));
  }

  @Test public void rowsGoAtOnceAndOnlyTheRefusedComeBack () {
    List<FolderReview.Item> sent = items("10:7", "11:9", "13:3");
    assertEquals(Arrays.asList("10:8", "12:0"), keys(SuggestionSelection.without(LISTED, sent)));
    Set<String> refused = new LinkedHashSet<>(Collections.singletonList("11:9"));
    // Back in its own place, between the rows that never left.
    assertEquals(Arrays.asList("10:8", "11:9", "12:0"), keys(SuggestionSelection.rollback(LISTED, sent, refused)));
    assertEquals(Collections.singletonList("11:9"), keys(SuggestionSelection.refused(sent, refused)));
    assertEquals(Collections.emptyList(), keys(SuggestionSelection.refused(sent, Collections.<String>emptySet())));
    // All refused: the list is as it was.
    assertEquals(keys(LISTED), keys(SuggestionSelection.rollback(LISTED, sent, new LinkedHashSet<>(keys(sent)))));
  }

  // ---- the demo server (FakeBackend) answers a batch as the gateway does -----------------------------------------

  /** Runs the steps as the screen does (an item is refused when one of its calls is); the refused keys. */
  private static Set<String> run (DemoFolders demo, List<SuggestionSelection.Step> steps) {
    Set<String> refused = new LinkedHashSet<>();
    for (SuggestionSelection.Step s : steps) {
      for (SuggestionSelection.Call c : s.calls) {
        String answer = demo.route(c.method, c.path, c.body);
        if (answer == null || answer.isEmpty()) {
          refused.add(s.item.key());
          break;
        }
      }
    }
    return refused;
  }

  private static SusFolders.View view (DemoFolders demo) {
    return SusFolders.parse(demo.route("GET", "/api/v1/folders", null));
  }

  private static int folderId (SusFolders.View v, String title) {
    for (SusFolders.Folder f : v.folders) if (f.title.equals(title)) return f.id;
    throw new AssertionError("no folder " + title);
  }

  @Test public void demoServerAcceptsAMixedBatch () {
    FakeBackend fb = new FakeBackend(0);
    DemoFolders demo = fb.folders();
    SusFolders.View v = view(demo);
    int plans = folderId(v, "Plans"), mail = folderId(v, "Mail");
    long review = fb.chatIdByTitle("Code review"), dinner = fb.chatIdByTitle("Dinner on Thursday");
    demo.suggestCreate("Evenings", "🌙", dinner, review);
    for (long c : v.folder(mail).chatIds) demo.addChat(plans, c, false); // a merge needs the same chats (as the gateway)
    demo.suggestMerge(mail, plans);
    v = view(demo);
    List<FolderReview.Item> list = FolderReview.items(v.suggestions);
    assertEquals(4, list.size()); // the two chats' suggestions, the new folder, the merge
    SuggestionSelection s = new SuggestionSelection();
    s.selectAll(list);
    List<FolderReview.Item> picked = s.items(list);
    assertEquals(1, SuggestionSelection.skipped(picked));
    Set<Long> mailChats = new LinkedHashSet<>(v.folder(mail).chatIds);

    assertEquals(Collections.emptySet(), run(demo, SuggestionSelection.decide(picked, true)));
    SusFolders.View after = view(demo);
    assertEquals(0, after.suggestions.size());
    assertTrue(after.folder(list.get(0).suggestion.folderId).chatIds.contains(list.get(0).chatId));
    assertTrue(after.folder(list.get(1).suggestion.folderId).chatIds.contains(list.get(1).chatId));
    assertEquals(new LinkedHashSet<>(Arrays.asList(dinner, review)), after.folder(folderId(after, "Evenings")).chatIds);
    assertNull("the merged folder is gone", after.folder(mail));
    assertTrue(after.folder(plans).chatIds.containsAll(mailChats));
    assertTrue(s.retain(FolderReview.items(after.suggestions))); // the reload ends the selection
  }

  @Test public void demoServerMovesChatsAndRemembersTheAnswer () {
    FakeBackend fb = new FakeBackend(0);
    DemoFolders demo = fb.folders();
    SusFolders.View v = view(demo);
    int plans = folderId(v, "Plans"), mail = folderId(v, "Mail");
    for (long c : v.folder(mail).chatIds) demo.addChat(plans, c, false);
    demo.suggestMerge(mail, plans);
    v = view(demo);
    List<FolderReview.Item> list = FolderReview.items(v.suggestions);
    assertEquals(3, list.size());
    long a = list.get(0).chatId, b = list.get(1).chatId;
    int fa = list.get(0).suggestion.folderId, fb2 = list.get(1).suggestion.folderId;

    List<SuggestionSelection.Step> steps = SuggestionSelection.move(v, mail, list);
    assertEquals(2, steps.size());
    assertEquals(Collections.emptySet(), run(demo, steps));
    SusFolders.View after = view(demo);
    assertTrue(after.folder(mail).chatIds.contains(a) && after.folder(mail).chatIds.contains(b));
    assertFalse(after.folder(fa).chatIds.contains(a) || after.folder(fb2).chatIds.contains(b));
    // The owner's decision: neither chat is offered for its folder again (Find Similar skips them); the merge still waits.
    assertTrue(demo.declined(fa, a) && demo.declined(fb2, b));
    List<FolderReview.Item> left = FolderReview.items(after.suggestions);
    assertEquals(1, left.size());
    assertEquals("merge", left.get(0).kind());
    for (SusFolders.Suggestion found : FolderReview.parseSimilar(demo.route("POST", "/api/v1/folders/" + fa + "/similar", "{}"))) {
      assertTrue(found.chatIds[0] != a);
    }
    for (SusFolders.Suggestion found : FolderReview.parseSimilar(demo.route("POST", "/api/v1/folders/" + fb2 + "/similar", "{}"))) {
      assertTrue(found.chatIds[0] != b);
    }
  }

  @Test public void demoServerRefusesOneOfThreeAndOnlyThatRowComesBack () {
    FakeBackend fb = new FakeBackend(0);
    DemoFolders demo = fb.folders();
    SusFolders.View v = view(demo);
    int plans = folderId(v, "Plans"), mail = folderId(v, "Mail");
    for (long c : v.folder(mail).chatIds) demo.addChat(plans, c, false);
    long gone = demo.suggestMerge(mail, plans);
    v = view(demo);
    List<FolderReview.Item> list = FolderReview.items(v.suggestions);
    assertEquals(3, list.size());
    // The merge is decided on another device while this list is on screen.
    assertFalse(demo.route("POST", "/api/v1/folders/suggestions/" + gone + "/dismiss", "{}").isEmpty());

    Set<String> refused = run(demo, SuggestionSelection.decide(list, true));
    assertEquals(Collections.singleton(gone + ":0"), refused);
    assertEquals(1, SuggestionSelection.refused(list, refused).size());
    assertEquals(Collections.singletonList(gone + ":0"), keys(SuggestionSelection.rollback(list, list, refused)));
    // The other two went through.
    SusFolders.View after = view(demo);
    assertTrue(after.folder(list.get(0).suggestion.folderId).chatIds.contains(list.get(0).chatId) && after.folder(list.get(1).suggestion.folderId).chatIds.contains(list.get(1).chatId));
    assertEquals(0, after.suggestions.size());
  }

  @Test public void demoServerMakesOneFolderOfTheSelection () throws Exception {
    FakeBackend fb = new FakeBackend(0);
    DemoFolders demo = fb.folders();
    SusFolders.View v = view(demo);
    List<FolderReview.Item> list = FolderReview.items(v.suggestions);
    long a = list.get(0).chatId, b = list.get(1).chatId;
    int fa = list.get(0).suggestion.folderId, fb2 = list.get(1).suggestion.folderId;
    SuggestionSelection.Call make = SuggestionSelection.newFolder("Taxes", "🧮", list);
    String made = demo.route(make.method, make.path, make.body);
    int id = new JSONObject(made).getInt("id");
    assertEquals(Collections.emptySet(), run(demo, SuggestionSelection.afterNewFolder(list)));
    SusFolders.View after = view(demo);
    assertEquals(new LinkedHashSet<>(Arrays.asList(a, b)), after.folder(id).chatIds);
    assertEquals(0, after.suggestions.size());
    assertTrue(demo.declined(fa, a) && demo.declined(fb2, b));
    // Find Similar for the new folder, as the one-by-one flow: its picks lead the reloaded list.
    List<SusFolders.Suggestion> found = FolderReview.parseSimilar(demo.route("POST", "/api/v1/folders/" + id + "/similar", "{}"));
    assertFalse(found.isEmpty());
    assertEquals(found.get(0).id, FolderReview.items(view(demo).suggestions).get(0).suggestion.id);
  }
}
