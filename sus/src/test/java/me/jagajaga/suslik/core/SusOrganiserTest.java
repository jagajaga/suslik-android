package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import org.json.JSONObject;
import org.junit.Test;

public class SusOrganiserTest {
  private static final When.Style UTC = When.DEFAULT.with(java.time.ZoneOffset.UTC);
  // 3 Nov 2026 12:00 UTC.
  private static final long NOV3 = 1793707200L;

  private static final String VIEW = "{\"type\":\"organiser\",\"enabled\":true,\"approved\":false,"
    + "\"preview\":{\"count\":54,\"text\":\"Suslik can archive 54 chats you haven't needed\",\"items\":["
    + "{\"chatId\":11,\"title\":\"Old trip\",\"reason\":\"Hotel check-in time · Trip is over\",\"kind\":\"archive\",\"lastOpened\":" + NOV3 + "},"
    + "{\"chatId\":12,\"title\":\"Tax 2024\",\"reason\":\" \",\"kind\":\"archive\",\"lastOpened\":0},"
    + "{\"chatId\":0,\"title\":\"broken\"}]},"
    + "\"note\":{\"run\":7,\"at\":1000,\"count\":8,\"text\":\"Archived Old trip, Tax 2024 + 6\"},"
    + "\"today\":{\"archived\":8,\"filed\":2,\"suggests\":3},"
    + "\"reasons\":{\"21\":\"Was the Acme fee taken twice? · Answered; nothing open\",\"22\":\"\",\"x\":\"bad key\"},"
    + "\"keepVisible\":[31,32]}";

  @Test
  public void parsesTheViewAndTheEvent () {
    SusOrganiser.View v = SusOrganiser.parse(VIEW);
    assertNotNull(v);
    assertTrue(v.enabled);
    assertFalse(v.approved);
    assertEquals(54, v.preview.count);
    assertEquals("Suslik can archive 54 chats you haven't needed", v.preview.text);
    assertEquals("a chat without an id is dropped", 2, v.preview.items.size());
    SusOrganiser.Item first = v.preview.items.get(0);
    assertEquals(11, first.chatId);
    assertEquals("Old trip", first.title);
    assertEquals("Hotel check-in time · Trip is over", first.reason);
    assertEquals("archive", first.kind);
    assertEquals(NOV3, first.lastOpened);
    assertEquals("", v.preview.items.get(1).reason);
    assertEquals(7, v.note.run);
    assertEquals(8, v.note.count);
    assertEquals("Archived Old trip, Tax 2024 + 6", v.note.text);
    assertEquals(8, v.archivedToday);
    assertEquals(2, v.filedToday);
    assertEquals(3, v.suggestsToday);
    assertEquals("Was the Acme fee taken twice? · Answered; nothing open", v.reason(21));
    assertNull("an empty reason is none", v.reason(22));
    assertNull(v.reason(99));
    assertTrue(v.keeps(31));
    assertFalse(v.keeps(21));
    assertNotNull(v.offer());
  }

  @Test
  public void nullsAndOtherAnswers () {
    SusOrganiser.View v = SusOrganiser.parse("{\"enabled\":false,\"approved\":false,\"preview\":null,\"note\":null,\"today\":{\"archived\":0,\"filed\":0,\"suggests\":0},\"reasons\":{},\"keepVisible\":[]}");
    assertNotNull(v);
    assertNull(v.preview);
    assertNull(v.note);
    assertNull(v.offer());
    assertNull("not the organiser's view", SusOrganiser.parse("{\"folders\":[]}"));
    assertNull(SusOrganiser.parse("not json"));
    SusOrganiser.View off = SusOrganiser.parse(VIEW.replace("\"enabled\":true", "\"enabled\":false"));
    assertNull("switched off: no offer even with a preview", off.offer());
  }

  @Test
  public void bodies () {
    assertEquals(Arrays.asList(12L), new JSONObject(SusOrganiser.approveBody(Collections.singletonList(12L))).getJSONArray("exclude").toList().stream().map(o -> ((Number) o).longValue()).collect(java.util.stream.Collectors.toList()));
    assertEquals(0, new JSONObject(SusOrganiser.approveBody(Collections.emptyList())).getJSONArray("exclude").length());
    assertEquals(7, new JSONObject(SusOrganiser.undoRunBody(7)).getLong("run"));
    assertEquals(11, new JSONObject(SusOrganiser.undoChatBody(11)).getLong("chatId"));
    assertEquals(5, new JSONObject(SusOrganiser.undoFiledBody(5)).getLong("filed"));
    assertEquals("/api/v1/organiser/keep/-1001", SusOrganiser.keepPath(-1001));
    SusOrganiser.Preview p = SusOrganiser.parse(VIEW).preview;
    assertEquals(Arrays.asList(12L), SusOrganiser.excluded(p, Collections.singleton(11L)));
    assertEquals(Arrays.asList(11L, 12L), SusOrganiser.excluded(p, Collections.emptySet()));
  }

  @Test
  public void words () {
    SusOrganiser.View v = SusOrganiser.parse(VIEW);
    assertEquals("Hotel check-in time · Trip is over · last\u00A0opened\u00A03\u00A0Nov", SusOrganiser.rowLine(v.preview.items.get(0), NOV3, UTC));
    assertEquals("", SusOrganiser.rowLine(v.preview.items.get(1), NOV3, UTC));
    assertEquals("Last\u00A0opened\u00A03\u00A0Nov", SusOrganiser.rowLine(new SusOrganiser.Item(1, "t", "", "archive", NOV3), NOV3, UTC));
    assertEquals("Archive 1 chat", SusOrganiser.archiveLabel(1));
    assertEquals("Archive 3 chats", SusOrganiser.archiveLabel(3));
    List<String> pill = SusOrganiser.previewLabels(v.preview);
    assertEquals("Suslik can archive 54 chats you haven't needed", pill.get(0));
    assertEquals("54 chats to archive", pill.get(pill.size() - 1));
    List<String> note = SusOrganiser.noteLabels(v.note);
    assertEquals("Archived Old trip, Tax 2024 + 6 · Undo", note.get(0));
    for (String s : note) assertTrue(s, s.endsWith(" · Undo"));
    for (String s : pill) assertTrue("short enough for the pill at 360 dp: " + s, s.length() <= 48);
    assertEquals("11,12,", SusOrganiser.previewKey(v.preview));
    assertNotNull("the note shows for a day", SusOrganiser.freshNote(v, 1000 + 3600));
    assertNull("and then goes", SusOrganiser.freshNote(v, 1000 + SusOrganiser.NOTE_SECONDS + 1));
    assertEquals("Suslik would file this · A trip", SusOrganiser.suggestionReason(true, "A trip"));
    assertEquals("Suslik would file this", SusOrganiser.suggestionReason(true, ""));
    assertEquals("A trip", SusOrganiser.suggestionReason(false, "A trip"));
  }

  @Test
  public void wouldFileOnAddSuggestions () {
    SusFolders.View v = SusFolders.parse("{\"folders\":[{\"id\":1,\"title\":\"Trips\",\"chatIds\":[]}],\"suggestions\":["
      + "{\"id\":1,\"kind\":\"add\",\"folderId\":1,\"chatIds\":[5],\"why\":\"A trip\",\"wouldFile\":true},"
      + "{\"id\":2,\"kind\":\"add\",\"folderId\":1,\"chatIds\":[6],\"why\":\"Also\"}]}");
    List<FolderReview.Item> items = FolderReview.items(v.suggestions);
    assertEquals("Suslik would file this · A trip", FolderReview.reason(items.get(0)));
    assertEquals("Also", FolderReview.reason(items.get(1)));
  }

  // ------------------------------------------------------------------ the demo server

  private static String call (FakeBackend b, String method, String path, String body) throws InterruptedException {
    BlockingQueue<Object[]> q = new ArrayBlockingQueue<>(1);
    b.request(method, path, body, null, (r, e) -> q.add(new Object[] {r, e}));
    Object[] got = q.poll(5, TimeUnit.SECONDS);
    assertNotNull("answered", got);
    if (got[1] != null) return "ERR " + ((SusException) got[1]).code;
    return (String) got[0];
  }

  /** The demo server's view once its background archiving is over (it archives a chat every STEP_MS). */
  private static SusOrganiser.View waitDone (FakeBackend b) throws InterruptedException {
    for (int i = 0; i < 100; i++) {
      SusOrganiser.View v = SusOrganiser.parse(call(b, "GET", SusOrganiser.PATH, null));
      if (v.archiving == null) return v;
      Thread.sleep(100);
    }
    throw new AssertionError("the demo's archiving never ended");
  }

  /** Pressing Archive: the chat list says "Archiving n chats…" at once, the preview gone, the rest of the view kept. */
  @Test
  public void approvingShowsTheLineAtOnce () {
    SusOrganiser.View v = SusOrganiser.parse(VIEW);
    SusOrganiser.View a = SusOrganiser.approving(v, 3);
    assertNull(a.offer());
    assertNull("no note of an older run over the line", a.note);
    assertTrue(a.approved);
    assertEquals(3, a.archiving.count);
    assertFalse(a.archiving.failed);
    assertEquals("Archiving 3 chats…", a.archiving.text);
    assertEquals(v.reasons, a.reasons);
    assertEquals(v.keepVisible, a.keepVisible);
    assertEquals("Archiving 1 chat…", SusOrganiser.approving(null, 1).archiving.text);
    assertEquals(Arrays.asList("Archiving 3 chats…", "Archiving 3…"), SusOrganiser.archivingLabels(a.archiving));
  }

  /** The server's line while it archives and after a failure (Try again), and none when it is not there. */
  @Test
  public void parsesTheArchivingLine () {
    SusOrganiser.View run = SusOrganiser.parse(VIEW.replace("\"today\":", "\"archiving\":{\"count\":12,\"done\":5,\"archived\":5,\"failed\":false,\"reason\":\"\",\"text\":\"Archiving 12 chats…\"},\"today\":"));
    assertEquals(12, run.archiving.count);
    assertEquals(5, run.archiving.done);
    assertFalse(run.archiving.failed);
    assertEquals(Arrays.asList("Archiving 12 chats…", "Archiving 12…"), SusOrganiser.archivingLabels(run.archiving));
    SusOrganiser.View failed = SusOrganiser.parse(VIEW.replace("\"today\":", "\"archiving\":{\"count\":12,\"done\":2,\"archived\":2,\"failed\":true,\"reason\":\"OpenClaw did not answer\",\"text\":\"Archived 2 of 12 chats: OpenClaw did not answer\"},\"today\":"));
    assertTrue(failed.archiving.failed);
    assertEquals("OpenClaw did not answer", failed.archiving.reason);
    assertEquals(Arrays.asList("Archived 2 of 12 chats: OpenClaw did not answer · Try again", "Archived 2 of 12 · Try again"), SusOrganiser.archivingLabels(failed.archiving));
    assertFalse("hiding the running line does not hide a failure", run.archiving.key().equals(failed.archiving.key()));
    assertNull(SusOrganiser.parse(VIEW).archiving);
    assertNull(SusOrganiser.parse(VIEW.replace("\"today\":", "\"archiving\":null,\"today\":")).archiving);
  }

  @Test
  public void demoPreviewApproveWithExcludeNoteUndo () throws Exception {
    FakeBackend b = new FakeBackend(1);
    SusOrganiser.View start = SusOrganiser.parse(call(b, "GET", SusOrganiser.PATH, null));
    assertNotNull(start);
    assertNull("nothing offered until a demo page asks", start.offer());
    SusOrganiser.View v = SusOrganiser.parse(call(b, "POST", SusOrganiser.PATH + "/demo-reset", "{}"));
    assertNotNull(v);
    assertTrue(v.enabled);
    assertFalse(v.approved);
    SusOrganiser.Preview p = v.offer();
    assertNotNull(p);
    assertTrue("3 or 4 demo chats", p.items.size() >= 3 && p.items.size() <= 4);
    assertEquals("Suslik can archive " + p.items.size() + " chats you haven't needed", p.text);
    for (SusOrganiser.Item it : p.items) {
      assertFalse(it.title.isEmpty());
      assertFalse(it.reason.isEmpty());
      // A whole thought: the row adds " · last opened …" after it, so a reason ending on "since" reads as cut off.
      String last = it.reason.substring(it.reason.lastIndexOf(' ') + 1);
      assertFalse(it.reason + " ends mid-sentence", java.util.Arrays.asList("since", "for", "to", "until", "of", "with", "on", "at").contains(last));
      assertTrue(it.lastOpened > 0);
      assertFalse(FakeBackend.serverChat(it.chatId).archived);
    }
    // He unticks the second one.
    long out = p.items.get(1).chatId;
    Set<Long> ticked = new LinkedHashSet<>();
    for (SusOrganiser.Item it : p.items) if (it.chatId != out) ticked.add(it.chatId);
    SusOrganiser.View answer = SusOrganiser.parse(call(b, "POST", SusOrganiser.APPROVE, SusOrganiser.approveBody(SusOrganiser.excluded(p, ticked))));
    assertNotNull(answer);
    assertTrue(answer.approved);
    assertNull("the preview is used up", answer.offer());
    // As the gateway: answered at once, the chats archived after it.
    assertNotNull("answered while archiving", answer.archiving);
    assertEquals(ticked.size(), answer.archiving.count);
    assertEquals("Archiving " + ticked.size() + " chats…", answer.archiving.text);
    assertNull("no note before it is done", answer.note);
    for (long id : ticked) assertFalse("not archived yet when it answers", FakeBackend.serverChat(id).archived);
    assertEquals("pressed again: nothing new", ticked.size(), SusOrganiser.parse(call(b, "POST", SusOrganiser.APPROVE, "{}")).archiving.count);
    SusOrganiser.View done = waitDone(b);
    for (long id : ticked) {
      assertTrue(FakeBackend.serverChat(id).archived);
      assertNotNull("an archived chat keeps its reason", done.reason(id));
    }
    assertFalse("the unticked one stays", FakeBackend.serverChat(out).archived);
    assertTrue("and is kept visible", done.keeps(out));
    assertNotNull(done.note);
    assertEquals(ticked.size(), done.note.count);
    assertTrue(done.note.text, done.note.text.startsWith("Archived " + p.items.get(0).title + ", "));
    assertNotNull(SusOrganiser.freshNote(done, System.currentTimeMillis() / 1000L));
    assertEquals(ticked.size(), done.archivedToday);

    // Undo of one chat, then the whole run.
    long first = ticked.iterator().next();
    SusOrganiser.View one = SusOrganiser.parse(call(b, "POST", SusOrganiser.UNDO, SusOrganiser.undoChatBody(first)));
    assertFalse(FakeBackend.serverChat(first).archived);
    assertNull(one.reason(first));
    assertEquals(ticked.size() - 1, one.note.count);
    SusOrganiser.View back = SusOrganiser.parse(call(b, "POST", SusOrganiser.UNDO, SusOrganiser.undoRunBody(one.note.run)));
    for (long id : ticked) assertFalse(FakeBackend.serverChat(id).archived);
    assertTrue(back.reasons.isEmpty());
    assertNull("the note goes with the run", back.note);
    assertEquals("ERR 404", call(b, "POST", SusOrganiser.UNDO, SusOrganiser.undoRunBody(one.note.run)));

    // Keep visible on and off.
    assertFalse(SusOrganiser.parse(call(b, "DELETE", SusOrganiser.keepPath(out), null)).keeps(out));
    assertTrue(SusOrganiser.parse(call(b, "PUT", SusOrganiser.keepPath(out), null)).keeps(out));
    assertEquals("ERR 404", call(b, "PUT", SusOrganiser.keepPath(999999), null));
  }

  /** The chats offered in a folders view (every suggestion's chatIds). */
  private static Set<Long> offered (String foldersJson) {
    Set<Long> out = new LinkedHashSet<>();
    org.json.JSONArray ss = new JSONObject(foldersJson).getJSONArray("suggestions");
    for (int i = 0; i < ss.length(); i++) {
      org.json.JSONArray ids = ss.getJSONObject(i).getJSONArray("chatIds");
      for (int j = 0; j < ids.length(); j++) out.add(ids.getLong(j));
    }
    return out;
  }

  private static int folderId (String foldersJson, String title) {
    org.json.JSONArray fs = new JSONObject(foldersJson).getJSONArray("folders");
    for (int i = 0; i < fs.length(); i++) if (title.equals(fs.getJSONObject(i).getString("title"))) return fs.getJSONObject(i).getInt("id");
    return 0;
  }

  /** The demo's folder part, as the gateway: tidied only when approved with it, one Undo, and still offered otherwise. */
  @Test
  public void demoTidiesFoldersWhenApproved () throws Exception {
    FakeBackend b = new FakeBackend(1);
    call(b, "POST", SusOrganiser.PATH + "/demo-reset", "{}");
    SusOrganiser.Preview p = SusOrganiser.parse(call(b, "POST", SusOrganiser.PATH + "/demo-folders", "{}")).offer();
    assertEquals("10 folders become 4", p.folders.text);
    assertFalse("with the chats", p.items.isEmpty());
    p = SusOrganiser.parse(call(b, "POST", SusOrganiser.PATH + "/demo-folders-only", "{}")).offer();
    assertTrue(p.items.isEmpty());
    SusOrganiser.View v = SusOrganiser.parse(call(b, "POST", SusOrganiser.APPROVE, SusOrganiser.approveBody(Collections.emptyList(), null)));
    assertNotNull("an app that says nothing about folders: still offered", v.offer());
    assertNull(v.note);
    v = SusOrganiser.parse(call(b, "POST", SusOrganiser.APPROVE, SusOrganiser.approveBody(Collections.emptyList(), true)));
    assertNull(v.offer());
    assertNull("nothing is archiving", v.archiving);
    assertEquals("folders", v.note.kind);
    assertEquals("10 folders are now 4", v.note.text);
    v = SusOrganiser.parse(call(b, "POST", SusOrganiser.UNDO, SusOrganiser.undoJobBody()));
    assertNull(v.note);
  }

  /**
   * As the gateway: a chat the organiser offers to archive (or archived) is never offered for a folder at the same time,
   * and is offered again once he keeps it.
   */
  @Test
  public void demoNeverOffersAChatForArchiveAndForAFolder () throws Exception {
    FakeBackend b = new FakeBackend(1);
    SusOrganiser.Preview p = SusOrganiser.parse(call(b, "POST", SusOrganiser.PATH + "/demo-reset", "{}")).offer();
    assertNotNull(p);
    Set<Long> preview = new LinkedHashSet<>();
    for (SusOrganiser.Item it : p.items) preview.add(it.chatId);
    String start = call(b, "GET", "/api/v1/folders", null);
    assertTrue("the demo's own suggestions are still there", offered(start).contains(b.chatIdByTitle("Trip to Varmond")));
    for (long id : preview) assertFalse("in the archive preview and offered for a folder: " + id, offered(start).contains(id));

    // Suggestions the gateway made before the preview: held back while it waits.
    int work = folderId(start, "Work");
    long kept = p.items.get(0).chatId, other = b.chatIdByTitle("Week plan");
    b.folders().suggestAdd(work, kept);
    b.folders().suggestCreate("Questions", "❓", p.items.get(1).chatId, other);
    String now = call(b, "GET", "/api/v1/folders", null);
    for (long id : preview) assertFalse("held while in the preview: " + id, offered(now).contains(id));
    assertTrue("the rest of a new folder is still offered", offered(now).contains(other));
    String similar = call(b, "POST", "/api/v1/folders/" + folderId(now, "Mail") + "/similar", "{}");
    for (long id : preview) assertFalse("Find Similar skips it too: " + id, offered(similar).contains(id));

    // Accepting the new folder files only what he was shown.
    org.json.JSONArray ss = new JSONObject(now).getJSONArray("suggestions");
    long create = 0;
    for (int i = 0; i < ss.length(); i++) if ("create".equals(ss.getJSONObject(i).getString("kind"))) create = ss.getJSONObject(i).getLong("id");
    String made = call(b, "POST", "/api/v1/folders/suggestions/" + create + "/accept", "{}");
    org.json.JSONArray fs = new JSONObject(made).getJSONArray("folders");
    for (int i = 0; i < fs.length(); i++) {
      if (!"Questions".equals(fs.getJSONObject(i).getString("title"))) continue;
      org.json.JSONArray ids = fs.getJSONObject(i).getJSONArray("chatIds");
      assertEquals(1, ids.length());
      assertEquals(other, ids.getLong(0));
    }

    // He keeps the first (unticks it): offered again; the archived ones stay held.
    Set<Long> ticked = new LinkedHashSet<>(preview);
    ticked.remove(kept);
    call(b, "POST", SusOrganiser.APPROVE, SusOrganiser.approveBody(SusOrganiser.excluded(p, ticked)));
    String during = call(b, "GET", "/api/v1/folders", null);
    for (long id : ticked) assertFalse("approved, still to archive: held " + id, offered(during).contains(id));
    waitDone(b);
    String after = call(b, "GET", "/api/v1/folders", null);
    assertTrue("kept: offered again", offered(after).contains(kept));
    for (long id : ticked) assertFalse("archived by Suslik: still held " + id, offered(after).contains(id));
  }
}
