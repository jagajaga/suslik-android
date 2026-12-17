package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import org.json.JSONObject;
import org.junit.Test;

/**
 * "Tidy chats now" and the auto-archive level (features chats.tidy_now, chats.auto_archive_level): the view's new
 * fields, the review's Keep switches becoming approve's exclude list, the Undo after Archive (undo {job: true}), the
 * level (PUT level), the demo server doing what the gateway does, and the app's wiring of the chat list's ⋮, the
 * review, the Undo line and Settings ▸ Chats ▸ Auto-archive (read from the app's code; run from sus/, as CI does).
 */
public class TidyNowTest {
  private static final String VIEW = "{\"enabled\":true,\"approved\":true,\"level\":\"normal\","
    + "\"levels\":[{\"id\":\"gentle\",\"title\":\"Gentle\",\"detail\":\"Only chats that are clearly done\"},"
    + "{\"id\":\"normal\",\"title\":\"Normal\",\"detail\":\"Also feeds after a week unopened \"},"
    + "{\"id\":\"aggressive\",\"title\":\"Aggressive\",\"detail\":\"Feeds after 2 days unopened\"},{\"title\":\"no id\"}],"
    + "\"preview\":{\"count\":3,\"manual\":true,\"title\":\"Archive 3 chats?\",\"text\":\"Archive 3 chats?\",\"items\":["
    + "{\"chatId\":31,\"title\":\"Recipes\",\"reason\":\"A list you came back to\",\"kind\":\"reference\",\"code\":\"quiet\",\"reference\":true,\"lastOpened\":0},"
    + "{\"chatId\":32,\"title\":\"Parcel\",\"reason\":\"Delivered; nothing open\",\"kind\":\"question\",\"code\":\"oneOff\",\"reference\":false,\"lastOpened\":0},"
    + "{\"chatId\":33,\"title\":\"News\",\"reason\":\"A feed you stopped reading\",\"kind\":\"series\",\"code\":\"feed\",\"lastOpened\":0}]},"
    + "\"undoRun\":42,\"note\":null,\"today\":{\"archived\":0,\"filed\":0,\"suggests\":0},\"reasons\":{},\"keepVisible\":[]}";

  // ------------------------------------------------------------------ the view

  @Test
  public void parsesLevelsTheTidyPreviewAndTheUndoRun () {
    SusOrganiser.View v = SusOrganiser.parse(VIEW);
    assertNotNull(v);
    assertEquals("normal", v.level);
    assertEquals("a level without an id is dropped", 3, v.levels.size());
    assertEquals(Arrays.asList("gentle", "normal", "aggressive"), Arrays.asList(v.levels.get(0).id, v.levels.get(1).id, v.levels.get(2).id));
    assertEquals("Also feeds after a week unopened", v.levels.get(1).detail);
    assertEquals("Normal", v.currentLevel().title);
    assertTrue(v.canTidy());
    assertEquals(42, v.undoRun);
    SusOrganiser.Preview p = v.offer();
    assertTrue(p.manual);
    assertEquals("Archive 3 chats?", p.title);
    assertEquals("Archive 3 chats?", SusOrganiser.reviewTitle(p));
    assertEquals("riskiest first, as the server sends them", Arrays.asList(31L, 32L, 33L),
      Arrays.asList(p.items.get(0).chatId, p.items.get(1).chatId, p.items.get(2).chatId));
    assertTrue(p.items.get(0).reference);
    assertFalse(p.items.get(1).reference);
    assertFalse("no reference field: not one", p.items.get(2).reference);
    assertEquals("oneOff", p.items.get(1).code);

    // An older server: no levels, no Tidy (the ⋮ item and the Settings row stay away), the review titled from the count.
    SusOrganiser.View old = SusOrganiser.parse("{\"enabled\":true,\"approved\":false,\"preview\":{\"count\":2,\"text\":\"x\",\"items\":[{\"chatId\":1},{\"chatId\":2}]},"
      + "\"note\":null,\"reasons\":{},\"keepVisible\":[]}");
    assertFalse(old.canTidy());
    assertNull(old.currentLevel());
    assertEquals("", old.level);
    assertEquals(0, old.undoRun);
    assertFalse(old.preview.manual);
    assertEquals("Archive 2 chats?", SusOrganiser.reviewTitle(old.preview));
    assertEquals("pressing Archive keeps the levels", v.levels, SusOrganiser.approving(v, 2).levels);
  }

  // ------------------------------------------------------------------ Keep switches → exclude

  @Test
  public void keepSwitchesBecomeTheExcludeList () {
    SusOrganiser.Preview p = SusOrganiser.parse(VIEW).preview;
    SusOrganiser.Keeps k = new SusOrganiser.Keeps();
    assertEquals("all off at first: nothing excluded", Collections.emptyList(), k.exclude(p));
    assertEquals(3, k.archiving(p));
    assertEquals("Archive 3", SusOrganiser.archiveButton(k.archiving(p)));

    assertTrue("switched on: kept", k.toggle(33));
    assertTrue(k.toggle(31));
    assertTrue(k.keeps(31));
    assertFalse(k.keeps(32));
    assertEquals("the kept ones, in the preview's order", Arrays.asList(31L, 33L), k.exclude(p));
    assertEquals("the button counts the rest, live", "Archive 1", SusOrganiser.archiveButton(k.archiving(p)));
    assertEquals(Arrays.asList(31L, 33L), new JSONObject(SusOrganiser.approveBody(k.exclude(p))).getJSONArray("exclude").toList().stream()
      .map(o -> ((Number) o).longValue()).collect(java.util.stream.Collectors.toList()));

    assertFalse("switched off again: archived", k.toggle(31));
    assertEquals(Collections.singletonList(33L), k.exclude(p));
    assertEquals(2, k.archiving(p));

    // A chat the preview no longer has is forgotten (never sent as exclude).
    k.toggle(99);
    assertEquals(Collections.singletonList(33L), k.exclude(p));
    k.retain(p);
    assertFalse(k.keeps(99));
    assertTrue(k.keeps(33));
    k.toggle(31);
    k.toggle(32);
    assertEquals("every chat kept: Archive 0", 0, k.archiving(p));
  }

  /** The title counts what Archive archives, as the button does: one Keep on, "Archive 2 chats?" and "Archive 2". */
  @Test
  public void theTitleFollowsTheKeepSwitches () {
    SusOrganiser.Preview p = SusOrganiser.parse(VIEW).preview;
    SusOrganiser.Keeps k = new SusOrganiser.Keeps();
    assertEquals("nothing kept: the server's words", "Archive 3 chats?", SusOrganiser.reviewTitle(p, k.archiving(p)));
    k.toggle(31);
    assertEquals("Archive 2 chats?", SusOrganiser.reviewTitle(p, k.archiving(p)));
    assertEquals("Archive 2", SusOrganiser.archiveButton(k.archiving(p)));
    k.toggle(32);
    assertEquals("Archive 1 chat?", SusOrganiser.reviewTitle(p, k.archiving(p)));
    k.toggle(33);
    assertEquals("Archive 0 chats?", SusOrganiser.reviewTitle(p, k.archiving(p)));
    k.toggle(31);
    k.toggle(32);
    k.toggle(33);
    assertEquals("all off again: the server's words", p.title, SusOrganiser.reviewTitle(p, k.archiving(p)));
    assertEquals("Archive unused chats", SusOrganiser.reviewTitle(null, 0));
  }

  /** "last opened Oct 31" never breaks across lines: no breakable space inside it, whatever the date's form. */
  @Test
  public void theLastOpenedDateHoldsTogether () {
    When.Style utc = When.DEFAULT.with(java.time.ZoneOffset.UTC);
    long now = 1793707200L; // 3 Nov 2026 12:00 UTC
    for (long at : new long[] {now - 3 * 86400L, now - 400 * 86400L}) {
      String when = SusOrganiser.lastOpened(at, now, utc);
      assertTrue(when, when.startsWith("last\u00A0opened\u00A0"));
      for (char c : when.toCharArray()) assertFalse("a breakable space in \"" + when + "\"", Character.isWhitespace(c));
      String row = SusOrganiser.rowLine(new SusOrganiser.Item(1, "t", "Paid; nothing open", "x", at), now, utc);
      assertTrue(row, row.endsWith(" · " + when));
    }
  }

  // ------------------------------------------------------------------ Undo and the level: what goes to the server

  @Test
  public void undoAndLevelBodies () {
    JSONObject undo = new JSONObject(SusOrganiser.undoJobBody());
    assertEquals(1, undo.length());
    assertTrue(undo.getBoolean("job"));
    assertEquals("normal", new JSONObject(SusOrganiser.levelBody("normal")).getString("level"));
    assertEquals("/api/v1/organiser/tidy", SusOrganiser.TIDY);
    assertEquals("/api/v1/organiser/level", SusOrganiser.LEVEL);
    assertEquals("/api/v1/organiser/undo", SusOrganiser.UNDO);

    assertEquals(Arrays.asList("Archived 5 chats · Undo", "Archived 5 · Undo"), SusOrganiser.undoLabels(5));
    assertEquals("Archived 1 chat · Undo", SusOrganiser.undoLabels(1).get(0));
    assertTrue(SusOrganiser.undoShows(1000, 1000));
    assertTrue(SusOrganiser.undoShows(1000, 1000 + 9_999));
    assertFalse("gone after 10 s", SusOrganiser.undoShows(1000, 1000 + 10_000));
    assertFalse("never pressed", SusOrganiser.undoShows(0, 5000));
  }

  // ------------------------------------------------------------------ the demo server, as the gateway

  private static String call (FakeBackend b, String method, String path, String body) throws InterruptedException {
    BlockingQueue<Object[]> q = new ArrayBlockingQueue<>(1);
    b.request(method, path, body, null, (r, e) -> q.add(new Object[] {r, e}));
    Object[] got = q.poll(5, TimeUnit.SECONDS);
    assertNotNull("answered", got);
    if (got[1] != null) return "ERR " + ((SusException) got[1]).code;
    return (String) got[0];
  }

  private static SusOrganiser.View waitDone (FakeBackend b) throws InterruptedException {
    for (int i = 0; i < 100; i++) {
      SusOrganiser.View v = SusOrganiser.parse(call(b, "GET", SusOrganiser.PATH, null));
      if (v.archiving == null) return v;
      Thread.sleep(100);
    }
    throw new AssertionError("the demo's archiving never ended");
  }

  @Test
  public void demoTidyKeepArchiveUndo () throws Exception {
    FakeBackend b = new FakeBackend(1);
    call(b, "POST", SusOrganiser.PATH + "/demo-reset", "{}");
    SusOrganiser.View v = SusOrganiser.parse(call(b, "POST", SusOrganiser.TIDY, "{}"));
    SusOrganiser.Preview p = v.offer();
    assertNotNull(p);
    assertTrue(p.manual);
    assertEquals(6, p.items.size());
    assertEquals("Archive 6 chats?", p.title);
    assertTrue("the riskiest, a reference chat, first", p.items.get(0).reference);
    for (SusOrganiser.Item it : p.items.subList(1, p.items.size())) assertFalse(it.reference);
    for (SusOrganiser.Item it : p.items) {
      assertFalse(it.reason.isEmpty());
      assertFalse(it.code.isEmpty());
      assertFalse("nothing archived before approve", FakeBackend.serverChat(it.chatId).archived);
    }

    // He keeps the reference chat and archives the rest.
    SusOrganiser.Keeps k = new SusOrganiser.Keeps();
    long kept = p.items.get(0).chatId;
    k.toggle(kept);
    SusOrganiser.View answer = SusOrganiser.parse(call(b, "POST", SusOrganiser.APPROVE, SusOrganiser.approveBody(k.exclude(p))));
    assertEquals(5, answer.archiving.count);
    assertTrue(answer.undoRun > 0);
    SusOrganiser.View done = waitDone(b);
    assertFalse(FakeBackend.serverChat(kept).archived);
    assertTrue("kept: Keep visible from then on", done.keeps(kept));
    for (SusOrganiser.Item it : p.items) if (it.chatId != kept) assertTrue(FakeBackend.serverChat(it.chatId).archived);

    // Undo puts back that run.
    SusOrganiser.View back = SusOrganiser.parse(call(b, "POST", SusOrganiser.UNDO, SusOrganiser.undoJobBody()));
    for (SusOrganiser.Item it : p.items) assertFalse(it.title + " is back", FakeBackend.serverChat(it.chatId).archived);
    assertTrue(back.reasons.isEmpty());
    assertNull("its note goes with it", back.note);
  }

  @Test
  public void demoUndoStopsAnArchivingStillUnderWay () throws Exception {
    FakeBackend b = new FakeBackend(1);
    call(b, "POST", SusOrganiser.PATH + "/demo-reset", "{}");
    SusOrganiser.Preview p = SusOrganiser.parse(call(b, "POST", SusOrganiser.TIDY, "{}")).offer();
    call(b, "POST", SusOrganiser.APPROVE, SusOrganiser.approveBody(Collections.emptyList()));
    SusOrganiser.View back = SusOrganiser.parse(call(b, "POST", SusOrganiser.UNDO, SusOrganiser.undoJobBody()));
    assertNull("stopped", back.archiving);
    Thread.sleep(DemoOrganiser.STEP_MS * 3);
    for (SusOrganiser.Item it : p.items) assertFalse(it.title + " stays", FakeBackend.serverChat(it.chatId).archived);
  }

  @Test
  public void demoTidyWithNothingToTidy () throws Exception {
    FakeBackend b = new FakeBackend(1);
    call(b, "POST", SusOrganiser.PATH + "/demo-reset", "{}");
    call(b, "POST", SusOrganiser.PATH + "/demo-lean", "{}");
    SusOrganiser.View v = SusOrganiser.parse(call(b, "POST", SusOrganiser.TIDY, "{}"));
    assertNotNull(v);
    assertNull(v.preview);
    assertNull(v.offer());
    assertEquals("Nothing to tidy; your list is already lean", SusOrganiser.NOTHING_TO_TIDY);
  }

  @Test
  public void demoLevel () throws Exception {
    FakeBackend b = new FakeBackend(1);
    SusOrganiser.View start = SusOrganiser.parse(call(b, "POST", SusOrganiser.PATH + "/demo-reset", "{}"));
    assertEquals("gentle", start.level);
    assertEquals(3, start.levels.size());
    for (SusOrganiser.Level l : start.levels) assertFalse(l.id + " has its line", l.detail.isEmpty());
    SusOrganiser.View v = SusOrganiser.parse(call(b, "PUT", SusOrganiser.LEVEL, SusOrganiser.levelBody("aggressive")));
    assertEquals("aggressive", v.level);
    assertEquals("Aggressive", v.currentLevel().title);
    assertEquals("an unknown level is refused", "ERR 400", call(b, "PUT", SusOrganiser.LEVEL, SusOrganiser.levelBody("wild")));
    assertEquals("aggressive", SusOrganiser.parse(call(b, "GET", SusOrganiser.PATH, null)).level);
  }

  // ------------------------------------------------------------------ the app's wiring (read from its code)

  private static final Path APP = Paths.get("..", "app", "src", "main", "java");

  private static String read (String file) throws IOException {
    Path p = APP.resolve(file);
    assertTrue("run from sus/: " + p.toAbsolutePath(), Files.isRegularFile(p));
    return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
  }

  /** The body of a Kotlin `fun name(` or a Java method starting with [start], its braces matched. */
  private static String body (String src, String start) {
    int at = src.indexOf(start);
    assertTrue("no " + start, at >= 0);
    int open = src.indexOf('{', at + start.length() - 1), depth = 0;
    for (int i = open; i < src.length(); i++) {
      char c = src.charAt(i);
      if (c == '{') depth++;
      else if (c == '}' && --depth == 0) return src.substring(open + 1, i);
    }
    throw new AssertionError("unbalanced " + start);
  }

  /** The statements a `when`/`if` branch on [id] runs, up to the next branch. */
  private static String branch (String src, String id) {
    int at = src.indexOf(id);
    assertTrue("no branch on " + id, at >= 0);
    int end = src.length();
    for (String next : new String[] {"\n      R.id.", "} else if (", "\n    }"}) {
      int n = src.indexOf(next, at + id.length());
      if (n >= 0 && n < end) end = n;
    }
    return src.substring(at, end);
  }

  @Test
  public void theChatListsMenuOffersTidyNow () throws IOException {
    String main = read("org/thunderdog/challegram/ui/MainController.java");
    assertTrue("the chat list's header has a ⋮", body(main, "public void fillMenuItems (int id, HeaderView header, LinearLayout menu) {").contains("header.addMoreButton(menu, this)"));
    assertTrue("⋮ opens the menu", branch(body(main, "public void onMenuItemPressed (int id, View view) {"), "R.id.menu_btn_more").contains("suslikShowMore()"));
    String more = body(main, "public void suslikShowMore () {");
    assertTrue("the menu offers Tidy chats now", more.contains("ids.append(R.id.btn_suslikTidyNow)") && more.contains("\"Tidy chats now\""));
    assertTrue("only on a server that can tidy", more.indexOf("canTidy()") >= 0 && more.indexOf("canTidy()") < more.indexOf("btn_suslikTidyNow"));
    assertTrue("the item tidies", branch(body(main, "public void onMoreItemPressed (int id) {"), "R.id.btn_suslikTidyNow").contains("SusChatOrganiser.tidyNow(this)"));

    String organiser = read("me/jagajaga/suslik/ui/SusChatOrganiser.kt");
    String tidy = body(organiser, "fun tidyNow(");
    assertTrue("Tidy asks the server for a fresh preview", tidy.contains("call(c, \"POST\", SusOrganiser.TIDY"));
    assertTrue("with progress while it runs", tidy.indexOf("showProgress(") >= 0 && tidy.indexOf("showProgress(") < tidy.indexOf("SusOrganiser.TIDY")
      && tidy.contains("hideProgress("));
    assertTrue("nothing to tidy: says so", tidy.contains("openOkAlert(null, SusOrganiser.NOTHING_TO_TIDY)"));
    assertTrue("else the one review", tidy.contains("navigateTo(SusOrganiserController("));
  }

  @Test
  public void theReviewSendsTheKeptChatsAndOffersUndo () throws IOException {
    String review = read("me/jagajaga/suslik/ui/SusOrganiserController.kt");
    String archive = body(review, "fun archive(");
    assertTrue("exclude is the Keep switches'", archive.contains("val exclude = keeps.exclude(p)"));
    assertTrue("the count is what is not kept", archive.contains("val n = keeps.archiving(p)"));
    assertTrue("approve gets both", archive.contains("SusChatOrganiser.approve(this, exclude, n, folders = if (p.folders != null) folders else null)"));
    assertTrue("the Undo line follows", archive.contains("SusChatOrganiser.showUndo(n, folders)"));
    assertTrue("a row's tap flips its Keep switch", branch(body(review, "override fun onClick("), "R.id.btn_suslikOrganiserRow ->").contains("keeps.toggle(it.chatId)"));
    assertTrue("the button counts live", body(review, "private fun archiveRow(").contains("SusOrganiser.archiveButton(n, tidies(p))"));
    assertTrue("titled with the button's count", review.contains("SusOrganiser.reviewTitle(p, keeps.archiving(p), tidies(p))"));
    assertTrue("the title follows a row's tap", branch(body(review, "override fun onClick("), "R.id.btn_suslikOrganiserRow ->").contains("retitle()"));
    assertTrue("retitling updates the header itself (setName does not, for these screens)", body(review, "private fun retitle(").contains("headerView?.updateTextTitle(id, getName())"));

    String pill = read("me/jagajaga/suslik/ui/SusFolderSuggestionsBanner.kt");
    assertTrue("a tap on the Undo line undoes", pill.contains("if (pill.tag == MODE_UNDO) {\n        SusChatOrganiser.undoJob(owner)"));
    String organiser = read("me/jagajaga/suslik/ui/SusChatOrganiser.kt");
    assertTrue("Undo puts back his last approval", body(organiser, "fun undoJob(").contains("SusOrganiser.UNDO, SusOrganiser.undoJobBody()"));
    assertTrue("the line is the first thing the pill shows", body(pill, "fun refresh(").contains("val mode = when {\n      undo != null -> MODE_UNDO"));
  }

  @Test
  public void settingsChatsAutoArchiveSetsTheLevel () throws IOException {
    String theme = read("org/thunderdog/challegram/ui/SettingsThemeController.java");
    assertTrue("Settings ▸ Chats has the row", theme.contains("chats.add(0, new ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikAutoArchive"));
    assertTrue("it opens Auto-archive", branch(theme, "viewId == R.id.btn_suslikAutoArchive").contains("navigateTo(new me.jagajaga.suslik.ui.SusAutoArchiveController("));
    String page = read("me/jagajaga/suslik/ui/SusAutoArchiveController.kt");
    String click = body(page, "override fun onClick(");
    assertTrue("a tap sets that level", click.contains("SusChatOrganiser.setLevel(this, l.id)"));
    assertTrue("each level shows its line", body(page, "override fun bind(").contains("view.setData(l.detail)"));
    String organiser = read("me/jagajaga/suslik/ui/SusChatOrganiser.kt");
    assertTrue("PUT level", body(organiser, "fun setLevel(").contains("call(c, \"PUT\", SusOrganiser.LEVEL, SusOrganiser.levelBody(level), then)"));
  }

  /** The demo's levels are the gateway's ids, in its order (gentlest first). */
  @Test
  public void levelsAreTheGatewaysWords () {
    List<String> ids = Arrays.asList(DemoOrganiser.LEVELS[0][0], DemoOrganiser.LEVELS[1][0], DemoOrganiser.LEVELS[2][0]);
    assertEquals(Arrays.asList("gentle", "normal", "aggressive"), ids);
  }
}
