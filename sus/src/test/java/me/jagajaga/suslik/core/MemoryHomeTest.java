package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The Memory page made simple: the three questions at its top (is memory working, what does it know, does anything
 * need me), one list of sources, Details' few explained numbers, and the review screens' words. With the guards the
 * owner asked for: the main page has no raw-counter jargon and never lists the data problems themselves.
 */
// feature: memory.page
public class MemoryHomeTest {
  private static final ZoneId ZONE = ZoneId.of("Europe/Madrid");
  /** Mon 7 Dec 2026, 10:00 in Madrid. */
  private static final long NOW = 1_796_634_000L;
  private static final When.Style STYLE = new When.Style(ZONE, Locale.ENGLISH, true, "d MMM", "d MMM y");

  @After public void calmDown () {
    DemoGraphs.setHealthFresh(false);
    DemoConnect.INSTANCE.reset();
    DemoMemorySources.reset();
  }

  private static MemoryImport demo (String state) throws Exception {
    return MemoryImport.parse(DemoMemoryImport.json(state, NOW, ZONE));
  }

  private static Graphs.Health health () throws Exception {
    return Graphs.parseHealth(DemoGraphs.answer("GET", Graphs.HEALTH_PATH));
  }

  private static Graphs.Issues issues () throws Exception {
    return Graphs.parseIssues(DemoGraphs.answer("GET", Graphs.ISSUES_PATH));
  }

  private static MemorySources.All sources () throws Exception {
    return MemorySources.parseAll(String.valueOf(DemoMemorySources.answer("GET", MemorySources.PATH, null)));
  }

  /** The import paused by the subscription's weekly limit until Wed 9 Dec, 19:00 in Madrid, 184 left. */
  private static MemoryImport pausedForTheWeek () throws Exception {
    return MemoryImport.parse("{\"state\":\"paused\",\"ai\":\"subscription\",\"cap\":{\"share\":0.3},\"sources\":[{\"id\":\"telegram\",\"total\":900,\"done\":816}]"
      + ",\"episodes\":{\"total\":1000,\"done\":816,\"left\":184},\"estimate\":{\"seconds\":32529,\"usd\":null},\"spent\":{\"share\":0.3}"
      + ",\"paused_until\":1796839200,\"paused_reason\":\"subscription\",\"next_run\":1796839200,\"updated\":" + NOW + "}");
  }

  // ---------------------------------------------------------------- is memory working?

  @Test public void pausedForTheWeekSaysUntilWhenWhyAndWhatWaits () throws Exception {
    MemoryHome.Status s = MemoryHome.status(pausedForTheWeek(), null, NOW, STYLE);
    assertEquals("Paused until Wed 9 Dec, 19:00", s.title);
    assertEquals("Your AI plan's weekly limit is used up. 184 more to read in; nothing is lost.", s.detail);
    assertEquals(MemoryHome.Tone.PAUSED, s.tone);
    assertEquals(MemoryHome.Opens.DETAILS, s.opens);
  }

  @Test public void pausedByHisOwnCapOpensTheCap () throws Exception {
    MemoryHome.Status s = MemoryHome.status(demo("paused"), null, NOW, STYLE);
    // today: "Paused until 13:00", never "until at"
    assertTrue(s.title, s.title.matches("Paused until \\d{1,2}:\\d{2}"));
    assertTrue(s.detail, s.detail.startsWith("The AI limit you set is reached."));
    assertEquals(MemoryHome.Opens.CAP, s.opens);
  }

  @Test public void eachImportStateHasOneTrueLine () throws Exception {
    MemoryHome.Status moving = MemoryHome.status(demo("importing"), null, NOW, STYLE);
    assertTrue(moving.title, moving.title.startsWith("Reading in your history · "));
    assertTrue(moving.detail, moving.detail.startsWith("About 2 months left · 64,113 more to read in"));
    assertTrue(moving.bar > 0 && moving.bar < 1);

    MemoryHome.Status between = MemoryHome.status(demo("between-runs"), null, NOW, STYLE);
    assertEquals("Next run at 11:00", between.title);
    assertEquals(-1f, between.bar, 0);

    MemoryHome.Status stalled = MemoryHome.status(demo("stalled"), null, NOW, STYLE);
    assertEquals("Not reading anything new since 1 Dec", stalled.title);
    assertEquals(MemoryHome.Tone.PROBLEM, stalled.tone);

    assertEquals("Up to date", MemoryHome.status(demo("done"), null, NOW, STYLE).title);
    assertEquals("Nothing goes into memory yet", MemoryHome.status(demo("off"), null, NOW, STYLE).title);
    assertEquals("Counting what to read in…", MemoryHome.status(demo("waiting"), null, NOW, STYLE).title);
    assertTrue(MemoryHome.status(demo("monthly"), null, NOW, STYLE).detail.startsWith("Your monthly AI limit is reached."));
    assertEquals("Checking memory…", MemoryHome.status(null, null, NOW, STYLE).title);
  }

  @Test public void upToDateIsNeverSaidWhileASourceIsBehind () throws Exception {
    MemorySources.All all = sources();
    MemorySources.Source s = all.sources.get(0);
    s.state.feed = "behind";
    MemoryHome.Status st = MemoryHome.status(demo("done"), all, NOW, STYLE);
    assertEquals("Up to date, except " + MemorySources.title(s), st.title);
    assertEquals(MemoryHome.Tone.PAUSED, st.tone);
  }

  // ---------------------------------------------------------------- what does it know?

  @Test public void knowsTwoNumbersAndWhereFrom () throws Exception {
    MemoryHome.Knows k = MemoryHome.knows(health(), sources(), null);
    assertEquals("2,000 people · 250,000 facts", k.title);
    assertTrue(k.from, k.from.startsWith("From Telegram"));
    assertNull("no numbers, no row", MemoryHome.knows(null, sources(), null));
  }

  @Test public void namesAreListedThenCounted () {
    assertEquals("Telegram", MemoryHome.names(Collections.singletonList("Telegram")));
    assertEquals("Telegram and Gmail", MemoryHome.names(List.of("Telegram", "Gmail")));
    assertEquals("A, B, C and D", MemoryHome.names(List.of("A", "B", "C", "D")));
    assertEquals("A, B, C and 3 more", MemoryHome.names(List.of("A", "B", "C", "D", "E", "F")));
  }

  // ---------------------------------------------------------------- does anything need me?

  @Test public void needsAreOnlyWhatHeCanActOn () throws Exception {
    List<MemoryHome.Need> needs = MemoryHome.needs(demo("subscription-paused"), null, health(), sources(), issues(), Collections.emptySet());
    List<String> kinds = new ArrayList<>();
    for (MemoryHome.Need n : needs) kinds.add(n.kind);
    // a pause he cannot act on, groups the apps cannot name and housekeeping are never rows
    assertEquals(List.of("duplicate", "junk_person", "bad_date"), kinds);
    assertEquals("2 “same person?” questions", needs.get(0).title);
    assertEquals("2 contacts that may not be people", needs.get(1).title);
    assertEquals("2 facts with dates that look wrong", needs.get(2).title);
  }

  @Test public void sourcesBehindBecauseTheImportWaitsAreNoRows () throws Exception {
    MemorySources.All all = sources();
    all.sources.get(0).state.feed = "behind";
    for (String state : new String[] {"paused", "stalled"}) {
      for (MemoryHome.Need n : MemoryHome.needs(demo(state), null, null, all, null, Collections.emptySet())) {
        assertFalse(state + ": " + n.title, "source".equals(n.kind));
      }
    }
    assertEquals(1, MemoryHome.needs(demo("done"), null, null, all, null, Collections.emptySet()).size());
  }

  /** Three sources: WhatsApp's last backup did part of its work (a phone's backup still uploading), each in [feeds]. */
  private static MemorySources.All threeSources (String telegram, String whatsapp, String gmail) throws Exception {
    String run = "{\"at\":1796630000,\"ok\":true,\"running\":false,\"message\":\"Imported 2 of 3 phones; +0303's backup is still uploading from the phone.\"}";
    return MemorySources.parseAll("{\"sources\":["
      + "{\"id\":\"telegram\",\"label\":\"Telegram\",\"kind\":\"graph\",\"state\":{\"on\":true,\"feed\":\"" + telegram + "\",\"count\":10}},"
      + "{\"id\":\"whatsapp\",\"label\":\"WhatsApp\",\"kind\":\"graph\",\"backup\":{\"word\":\"backup\",\"on\":true,\"lastRun\":" + run + "},"
      + "\"state\":{\"on\":true,\"feed\":\"" + whatsapp + "\",\"count\":10}},"
      + "{\"id\":\"gmail\",\"label\":\"Gmail\",\"kind\":\"graph\",\"state\":{\"on\":true,\"feed\":\"" + gmail + "\",\"count\":10}}]}");
  }

  /** The page's red rows under "Needs you" (the review kinds are amber and never the badge's). */
  private static List<String> sourceRows (MemoryImport m, MemorySources.All all) {
    List<String> out = new ArrayList<>();
    for (MemoryHome.Need n : MemoryHome.needs(m, null, null, all, issues0(), Collections.emptySet())) if (!n.isReview()) out.add(n.sourceId);
    return out;
  }

  private static Graphs.Issues issues0 () {
    try { return issues(); } catch (Exception e) { throw new AssertionError(e); }
  }

  // Owner, Android 2.1.117: a red "!" on Memory in the side menu, and on the page nothing that explains it (the import
  // paused by the week's share, three sources behind only because of it). The badge and the rows are one rule now.
  @Test public void theBadgeIsOnExactlyWhenThePageShowsARowToActOn () throws Exception {
    String[] feeds = {"current", "behind", "failed", "running", "off"};
    int on = 0, off = 0;
    for (String state : DemoMemoryImport.STATES) for (String t : feeds) for (String w : feeds) {
      MemoryImport m = demo(state);
      MemorySources.All all = threeSources(t, w, "current");
      List<String> rows = sourceRows(m, all);
      String what = state + " telegram=" + t + " whatsapp=" + w;
      assertEquals(what, !rows.isEmpty(), MemoryHome.badge(m, null, null, all));
      List<String> said = new ArrayList<>();
      for (MemoryHome.Need n : MemoryHome.sourceNeeds(m, null, null, all)) said.add(n.sourceId);
      assertEquals(what, rows, said);
      if (rows.isEmpty()) off++; else on++;
    }
    assertTrue("both answers are tried", on > 0 && off > 0);
  }

  @Test public void aPauseForTheWeeksShareIsNoBadge () throws Exception {
    // the live case: paused by the subscription's share, sources behind only because of it, WhatsApp's partial backup
    MemorySources.All all = threeSources("behind", "behind", "current");
    for (String state : new String[] {"subscription-paused", "paused", "stalled"}) {
      assertFalse(state, MemoryHome.badge(demo(state), null, null, all));
      assertTrue(state, sourceRows(demo(state), all).isEmpty());
    }
    assertFalse(MemoryHome.badge(pausedForTheWeek(), null, null, all));
    // a source that failed is his to look at, paused or not: a row, and the badge
    MemorySources.All failed = threeSources("behind", "failed", "current");
    assertEquals(List.of("whatsapp"), sourceRows(demo("subscription-paused"), failed));
    assertTrue(MemoryHome.badge(demo("subscription-paused"), null, null, failed));
    // the same sources behind while the import runs: rows, and the badge
    assertEquals(List.of("telegram", "whatsapp"), sourceRows(demo("done"), all));
    assertTrue(MemoryHome.badge(demo("done"), null, null, all));
  }

  @Test public void aPhoneBackupStillUploadingIsNoBadge () throws Exception {
    MemorySources.All all = threeSources("current", "current", "current");
    for (String state : DemoMemoryImport.STATES) {
      assertFalse(state, MemoryHome.badge(demo(state), null, null, all));
      assertTrue(state, sourceRows(demo(state), all).isEmpty());
    }
  }

  // the smoke's demos (suslik://settings/demo-memory-attention, -paused): a badge with its row, and a pause without either
  @Test public void theDemosBadgeHasItsRowAndThePausedDemoHasNeither () throws Exception {
    DemoGraphs.setHealthFresh(false);
    DemoConnect.INSTANCE.demoImported("telegram");
    MemorySources.All all = sources();
    List<String> rows = sourceRows(demo("importing"), all);
    assertFalse(rows.isEmpty());
    assertTrue(MemoryHome.badge(demo("importing"), null, null, all));
    assertTrue(sourceRows(demo("paused"), all).isEmpty());
    assertFalse(MemoryHome.badge(demo("paused"), null, null, all));
  }

  @Test public void theBadgeAndTheSideMenuReadThePagesRule () throws IOException {
    String badge = new String(Files.readAllBytes(Paths.get("../app/src/main/java/me/jagajaga/suslik/memory/SusMemoryBadge.kt")), StandardCharsets.UTF_8);
    String drawer = new String(Files.readAllBytes(Paths.get("../app/src/main/java/me/jagajaga/suslik/ui/SusDrawer.kt")), StandardCharsets.UTF_8);
    String page = new String(Files.readAllBytes(Paths.get("../app/src/main/java/me/jagajaga/suslik/memory/SusMemoryController.kt")), StandardCharsets.UTF_8);
    assertTrue("the badge is MemoryHome.badge", badge.contains("MemoryHome.badge(memoryImport, overview, health, sources)"));
    assertTrue("the badge's words are the page's rows", badge.contains("MemoryHome.sourceNeeds(memoryImport, overview, health, sources)"));
    assertTrue("the side menu reads the badge's rows", drawer.contains("MemoryHome.badgeText(me.jagajaga.suslik.memory.SusMemoryBadge.needs())"));
    assertTrue("the page's rows are MemoryHome.needs", page.contains("MemoryHome.needs(memoryImport, overview, health.health, health.sources"));
    for (String src : new String[] {badge, drawer}) {
      for (String banned : new String[] {"MemoryPage.attention(", "MemoryPage.needsAttention(", "attentionText(", "needsAttention()"}) {
        assertFalse("a rule of its own: «" + banned + "»", src.contains(banned));
      }
    }
    // the page's rows are the badge's rows plus the review kinds, never a copy of the source rule
    String home = new String(Files.readAllBytes(Paths.get("src/main/java/me/jagajaga/suslik/core/MemoryHome.java")), StandardCharsets.UTF_8);
    int needs = home.indexOf("public static List<Need> needs (");
    assertTrue(needs > 0);
    String body = home.substring(needs, home.indexOf("\n  }\n", needs));
    assertTrue("needs() starts from sourceNeeds()", body.contains("sourceNeeds(m, o, h, sources)"));
    assertFalse("needs() has no source rule of its own", body.contains("MemoryPage.attention("));
  }

  @Test public void aSourceThatNeedsAKeyComesFirstAndOpensItsSource () throws Exception {
    MemorySources.All all = sources();
    all.sources.get(0).state.feed = "failed";
    List<MemoryHome.Need> needs = MemoryHome.needs(null, null, null, all, null, Collections.emptySet());
    assertEquals(1, needs.size());
    assertEquals("source", needs.get(0).kind);
    assertEquals(all.sources.get(0).id, needs.get(0).sourceId);
    assertEquals(MemorySources.title(all.sources.get(0)) + " couldn't be read last time", needs.get(0).title);
  }

  @Test public void answeredProblemsLeaveTheCountAndNothingLeftIsNothingNeedsYou () throws Exception {
    Graphs.Issues is = issues();
    java.util.Set<String> acted = new java.util.HashSet<>();
    for (Graphs.Issue i : is.items) if (MemoryHome.REVIEW_KINDS.contains(i.kind)) acted.add(i.id);
    assertTrue(MemoryHome.needs(null, null, null, null, is, acted).isEmpty());
    assertEquals("Nothing needs you", MemoryHome.nothingNeedsYou());
  }

  // ---------------------------------------------------------------- guards

  /** Words of the old page that meant nothing to him: none of them may come back on the main page. */
  static final String[] JARGON = {"Groups in memory", "Entries", "Linked to a person", "Known by name only", "registry",
    "Merged", "Ties", "Undated", "Dated in the future", "before 1990", "End before start", "namespace", "episode", "graph",
    "Data health", "Junk", "Wrong dates"};

  /** Every text the main page draws for these answers (status, knows, ask, needs, sources, Details' row). */
  private static List<String> mainTexts (MemoryImport m, Graphs.Health h, MemorySources.All s, Graphs.Issues is) {
    List<String> out = new ArrayList<>();
    MemoryHome.Status st = MemoryHome.status(m, s, NOW, STYLE);
    out.add(st.title);
    out.add(st.detail);
    MemoryHome.Knows k = MemoryHome.knows(h, s, m);
    if (k != null) { out.add(k.title); out.add(k.from); }
    out.add(MemoryHome.askTitle());
    out.add(MemoryHome.askHint());
    out.add(MemoryHome.needsHeader());
    for (MemoryHome.Need n : MemoryHome.needs(m, null, h, s, is, Collections.emptySet())) { out.add(n.title); out.add(n.detail); }
    out.add(MemoryHome.nothingNeedsYou());
    out.add(MemoryHome.sourcesHeader());
    for (MemorySources.Source src : MemoryHome.sourceRows(s)) { out.add(MemorySources.title(src)); out.add(MemoryHome.sourceLine(src, m)); }
    out.add(MemoryHome.detailsTitle());
    out.add(MemoryHome.detailsHint());
    out.removeIf(t -> t == null);
    return out;
  }

  @Test public void theMainPageHasNoCounterJargon () throws Exception {
    for (String state : new String[] {"importing", "paused", "subscription-paused", "stalled", "done", "between-runs", "monthly", "off", "waiting"}) {
      for (String t : mainTexts(demo(state), health(), sources(), issues())) {
        for (String bad : JARGON) assertFalse(state + ": «" + t + "» says «" + bad + "»", t.toLowerCase(Locale.ROOT).contains(bad.toLowerCase(Locale.ROOT)));
      }
    }
  }

  @Test public void theMainPageNeverListsTheProblemsThemselves () throws Exception {
    // 200 facts with wrong dates: one row with their count, not 200 rows
    JSONObject o = new JSONObject(DemoGraphs.answer("GET", Graphs.ISSUES_PATH));
    JSONArray items = o.getJSONArray("items");
    JSONObject date = null;
    for (int i = 0; i < items.length(); i++) if ("bad_date".equals(items.getJSONObject(i).getString("kind"))) date = items.getJSONObject(i);
    assertNotNull(date);
    for (int i = 0; i < 200; i++) items.put(new JSONObject(date.toString()).put("id", "bad_date:f" + i).put("title", "fact number " + i));
    o.getJSONObject("counts").put("bad_date", 203);
    Graphs.Issues many = Graphs.parseIssues(o.toString());
    List<MemoryHome.Need> needs = MemoryHome.needs(null, null, null, null, many, Collections.emptySet());
    assertEquals(3, needs.size());
    assertEquals("203 facts with dates that look wrong", needs.get(2).title);
    for (String t : mainTexts(null, health(), sources(), many)) {
      assertFalse("a problem's own words on the main page: " + t, t.contains("fact number") || t.contains("«"));
    }
  }

  @Test public void theMainPageListsEachSourceOnce () throws Exception {
    List<String> ids = new ArrayList<>();
    for (MemorySources.Source s : MemoryHome.sourceRows(sources())) {
      assertFalse(s.id + " twice", ids.contains(s.id));
      assertFalse("housekeeping is not a source", s.isOther());
      ids.add(s.id);
    }
    assertFalse(ids.isEmpty());
  }

  /** The page's code draws the old full lists nowhere: no issue rows, no counters, no second list of sources. */
  @Test public void theMainPageCodeDrawsNoProblemListAndNoCounters () throws IOException {
    Path page = Paths.get("../app/src/main/java/me/jagajaga/suslik/memory/SusMemoryController.kt");
    String src = new String(Files.readAllBytes(page), StandardCharsets.UTF_8);
    for (String banned : new String[] {"issues.items", "issues?.items", "Graphs.group(", "cardTitle", "issueTitle", ".totals", ".registry", ".network", ".dates", "catalog"}) {
      assertFalse("SusMemoryController draws «" + banned + "»", src.contains(banned));
    }
  }

  // ---------------------------------------------------------------- Details

  @Test public void detailsHaveFewExplainedNumbers () throws Exception {
    List<String> titles = new ArrayList<>();
    for (MemoryHome.Group g : MemoryHome.details(health())) {
      for (MemoryHome.Count c : g.counts) {
        titles.add(c.title);
        assertNotNull(c.title + " is explained", c.about);
        for (String bad : JARGON) assertFalse(c.title + " / " + c.about, (c.title + " " + c.about).toLowerCase(Locale.ROOT).contains(bad.toLowerCase(Locale.ROOT)));
      }
    }
    assertTrue(titles.toString(), titles.contains("250,000 facts"));
    assertTrue(titles.toString(), titles.contains("2,000 people"));
    // what is kept as history, said as such (never something to fix)
    assertTrue(titles.toString(), titles.contains("24,000 facts that have ended"));
    assertTrue(titles.toString(), titles.contains("1,240 plans whose day has passed"));
    assertEquals(9, titles.size());
  }

  // ---------------------------------------------------------------- review screens

  @Test public void aWrongDateSaysWhyInPlainWordsWithItsThreeAnswers () throws Exception {
    Graphs.Issue ends = null;
    for (Graphs.Issue i : issues().items) if ("bad_date".equals(i.kind) && i.subject("fact").contains("Kestrel")) ends = i;
    assertNotNull(ends);
    String today = "2026-12-07";
    assertTrue(MemoryHome.cardDetail(ends, today, STYLE), MemoryHome.cardDetail(ends, today, STYLE).matches("This date looks wrong: it ends \\(.+\\) before it starts \\(.+\\)\\.\\nFrom Kestrel team"));
    assertTrue(MemoryHome.cardTitle(ends).startsWith("«"));
    List<String> buttons = new ArrayList<>();
    for (Graphs.Action a : MemoryHome.primary(ends)) buttons.add(GraphText.action(ends, a));
    assertEquals(List.of("Fix date", "Remove", "Keep as is"), buttons);
    assertEquals("{\"date\":\"2030-01-02\"}", MemoryHome.primary(ends).get(0).dateBody("2030-01-02"));
    assertEquals("ask", MemoryHome.more(ends).get(0).kind);
    // an older server's "dated ahead" item still reads plainly
    JSONObject far = new JSONObject().put("id", "bad_date:f").put("kind", "bad_date").put("title", "t").put("detail", "x; in a chat")
      .put("subject", new JSONObject().put("type", "fact").put("fact", "f").put("validAt", "2031-03-24").put("problem", "far_future"));
    Graphs.Issue f = Graphs.parseIssues(new JSONObject().put("items", new JSONArray().put(far)).toString()).items.get(0);
    assertEquals("This date looks wrong: it is dated 24 Mar 2031, more than a year from now.\nFrom a chat", MemoryHome.cardDetail(f, today, STYLE));
  }

  @Test public void anOlderServerOffersOnlyAsk () throws Exception {
    JSONObject old = new JSONObject().put("id", "bad_date:x").put("kind", "bad_date").put("title", "t").put("detail", "it ends before it starts; in a chat")
      .put("subject", new JSONObject().put("type", "fact").put("fact", "The boat").put("validAt", "2026-12-01").put("invalidAt", "2026-03-01"))
      .put("actions", new JSONArray().put(new JSONObject().put("kind", "ask").put("label", "Ask Suslik").put("prompt", "?")));
    Graphs.Issue i = Graphs.parseIssues(new JSONObject().put("items", new JSONArray().put(old)).toString()).items.get(0);
    assertTrue(MemoryHome.primary(i).isEmpty());
    assertEquals("This date looks wrong: it ends (1 Mar) before it starts (1 Dec).\nFrom a chat", MemoryHome.cardDetail(i, "2026-12-07", STYLE));
    // and it is no "needs you" row: nothing there to answer
    assertTrue(MemoryHome.needs(null, null, null, null, one(i), Collections.emptySet()).isEmpty());
  }

  @Test public void aFactFixGoesOnlyToItsOwnRoute () throws Exception {
    for (String path : new String[] {"/api/v1/graphs/facts/abc/remove", "/api/v1/meetings/v1/people/p_1/same"}) {
      Graphs.Action a = action("remove", path);
      assertEquals(path, path.startsWith(Graphs.FACTS), a.runnable());
    }
    assertFalse(action("fine", "/api/v1/graphs/facts/../../x").runnable());
    assertFalse(action("fix_date", "https://evil.example/api/v1/graphs/facts/a/date").runnable());
  }

  private static Graphs.Issues one (Graphs.Issue i) {
    Graphs.Issues out = new Graphs.Issues();
    out.items.add(i);
    out.counts.put(i.kind, 1);
    return out;
  }

  private static Graphs.Action action (String kind, String path) throws Exception {
    JSONObject item = new JSONObject().put("id", "x").put("kind", "bad_date")
      .put("actions", new JSONArray().put(new JSONObject().put("kind", kind).put("label", kind).put("method", "POST").put("path", path).put("body", new JSONObject())));
    return Graphs.parseIssues(new JSONObject().put("items", new JSONArray().put(item)).toString()).items.get(0).actions.get(0);
  }
}
