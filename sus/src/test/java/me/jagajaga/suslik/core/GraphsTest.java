package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

/**
 * The Graphs section's answers (example answers in the gateway's shapes as fixtures): parsing, what the issue list
 * shows after a fix, which actions may run, the Telegram lag banner, and the localised lines (Russian plurals, dates,
 * ties from evidence).
 */
public class GraphsTest {
  static String fixture (String name) throws IOException {
    return new String(Files.readAllBytes(Paths.get("src", "test", "resources", "graphs", name + ".json")), StandardCharsets.UTF_8);
  }

  @Test
  public void networkParsesNodesEdgesGroupsAndMetrics () throws Exception {
    Graphs.Graph g = Graphs.parseGraph(fixture("network"));
    assertEquals("network", g.view);
    assertEquals(2, g.nodes.size());
    Graphs.Node n = g.nodes.get(0);
    assertEquals("p_a000000001", n.id);
    assertEquals(0, n.group);
    assertTrue(n.has("bridge"));
    assertEquals(Integer.valueOf(0), n.circle);
    assertEquals(64, n.ties);
    assertEquals("suslik://person/p_a000000001", n.link);
    assertEquals("p_a000000001", n.personId());
    // Every person's dot has its actions, whatever its id looks like (the demo's are v_…); places, meetings, topics none.
    Graphs.Graph mixed = Graphs.parseGraph("{\"nodes\":[{\"id\":\"v_blake\",\"kind\":\"person\"},{\"id\":\"m:1\",\"kind\":\"meeting\"},{\"id\":\"t:x\",\"kind\":\"topic\"},"
      + "{\"id\":\"ns:tg_1\",\"kind\":\"place\",\"place\":{\"ns\":\"tg_1\",\"kind\":\"chat\",\"person\":\"p_9\"}}]}");
    assertEquals("v_blake", mixed.nodes.get(0).personId());
    assertNull(mixed.nodes.get(1).personId());
    assertNull(mixed.nodes.get(2).personId());
    assertEquals("p_9", mixed.nodes.get(3).personId());
    assertEquals(2, g.groups.size());
    assertEquals("G.R.P.", g.groups.get(0).label);
    assertEquals(12.0, g.metrics.get("circles"), 0);
    assertEquals(400, g.truncatedTotal);
    assertEquals("p_a000000001", g.bridges.get(0));
  }

  @Test
  public void edgesToNodesNotInTheAnswerAreDropped () throws Exception {
    // The network example's two edges name people trimmed out of its nodes; the meetings one names topics it left out.
    assertEquals(0, Graphs.parseGraph(fixture("network")).edges.size());
    Graphs.Graph m = Graphs.parseGraph(fixture("meetings"));
    assertEquals(2, m.nodes.size());
    assertTrue(m.edges.isEmpty());
    // An edge between two present nodes stays, with both ends as indexes; a duplicate and a self-loop do not.
    Graphs.Graph g = Graphs.parseGraph("{\"view\":\"network\",\"nodes\":[{\"id\":\"a\"},{\"id\":\"b\"}],\"edges\":["
      + "{\"source\":\"a\",\"target\":\"b\",\"weight\":0.5},{\"source\":\"b\",\"target\":\"a\"},{\"source\":\"a\",\"target\":\"a\"},{\"source\":\"a\",\"target\":\"z\"}]}");
    assertEquals(1, g.edges.size());
    assertEquals(0, g.edges.get(0).a);
    assertEquals(1, g.edges.get(0).b);
  }

  @Test
  public void personAndPathCarryPinsFocusAndSummary () throws Exception {
    Graphs.Graph p = Graphs.parseGraph(fixture("person"));
    assertTrue(p.nodes.get(0).focus);
    assertEquals(0, p.nodes.get(0).pin[0], 0);
    assertEquals("p_a000000001", p.subjectId);
    assertEquals(2, p.edges.size());
    assertEquals(2, p.edges.get(0).evidence.size());
    assertEquals("p_a000000002", p.edges.get(0).evidence.get(1).place.person);
    Graphs.Graph path = Graphs.parseGraph(fixture("path"));
    assertEquals("you", path.nodes.get(0).kind);
    assertEquals(-0.82, path.nodes.get(0).pin[0], 1e-9);
    assertTrue(path.direct);
    assertEquals(60, path.mutualTotal);
    assertNull(path.chain);
    assertTrue(path.sourceYou);
    assertEquals(2, path.places.size());
  }

  @Test
  public void malformedValuesAreClampedNotThrown () throws Exception {
    Graphs.Graph g = Graphs.parseGraph("{\"nodes\":[{\"id\":\"a\",\"group\":12,\"weight\":7,\"pin\":[5,-9]},{\"id\":\"a\"},{\"label\":\"no id\"}]}");
    assertEquals(1, g.nodes.size());
    assertEquals(-1, g.nodes.get(0).group);
    assertEquals(1, g.nodes.get(0).weight, 0);
    assertEquals(1, g.nodes.get(0).pin[0], 0);
    assertEquals(-1, g.nodes.get(0).pin[1], 0);
    assertEquals("a", g.nodes.get(0).label);
  }

  @Test
  public void pulseListsAndTheTelegramLag () throws Exception {
    Graphs.Pulse p = Graphs.parsePulse(fixture("pulse"));
    assertEquals(1, p.fading.size());
    assertEquals(7, p.fading.get(0).beforePerMonth, 0);
    assertEquals(1200, p.fading.get(0).telegram);
    assertEquals(14, p.count(Graphs.PulseList.RISING));
    // Telegram ends 11-11, email 11-18: the banner shows Telegram's date.
    assertEquals("2026-11-11", p.laggingTelegram());
    p.asOfTelegram = "2026-11-16";
    assertNull(p.laggingTelegram());
    p.asOfTelegram = "2026-11-15";
    assertEquals("2026-11-15", p.laggingTelegram());
  }

  @Test
  public void pulseMonthsAlignToTheNewestMonth () throws Exception {
    Graphs.Pulse p = Graphs.parsePulse("{\"months\":[\"2026-09\",\"2026-10\",\"2026-11\"],\"lately\":[{\"id\":\"p\",\"months\":[4,5]}]}");
    assertArrayEquals(new int[] {0, 4, 5}, p.lately.get(0).months);
  }

  private static void assertArrayEquals (int[] want, int[] got) {
    assertEquals(Arrays.toString(want), Arrays.toString(got));
  }

  @Test
  public void healthSourcesCountsAndWarnings () throws Exception {
    Graphs.Health h = Graphs.parseHealth(fixture("health"));
    assertEquals(3, h.sources.size());
    assertEquals("stale", h.sources.get(0).status);
    assertEquals(Integer.valueOf(2), h.sources.get(0).expectEveryDays);
    assertEquals(Long.valueOf(250000), h.totals.get("facts"));
    assertEquals(Long.valueOf(9), h.registry.get("pendingQuestions"));
    assertEquals(3, h.warnings.size());
    String en = GraphText.warning(h.warnings.get(0), h, "2026-11-19");
    assertTrue(en, en.startsWith("Telegram chats: memory is 8 days behind (newest 11 Nov"));
  }

  @Test
  public void issuesGroupByKindWorstFirstAndDropWhatWasFixed () throws Exception {
    Graphs.Issues issues = Graphs.parseIssues(fixture("issues"));
    assertEquals(6, issues.items.size());
    List<Graphs.IssueGroup> groups = Graphs.group(issues, null);
    assertEquals(Arrays.asList("stale_source", "junk_person", "duplicate", "unnamed_group", "stray_namespace", "bad_date"), kinds(groups));
    assertEquals(12, groups.get(1).count);
    assertEquals(66, Graphs.openCount(issues, null));
    // Fixed a junk person: gone from the list and the count at once, whatever the cached refetch says.
    List<Graphs.IssueGroup> after = Graphs.group(issues, new HashSet<>(Collections.singletonList("junk_person:p_a000000004")));
    assertFalse(kinds(after).contains("junk_person"));
    assertEquals(65, Graphs.openCount(issues, new HashSet<>(Collections.singletonList("junk_person:p_a000000004"))));
  }

  @Test
  public void issuesWithinAKindAreSortedBySeverityThenScore () throws Exception {
    Graphs.Issues issues = Graphs.parseIssues("{\"items\":["
      + "{\"id\":\"a\",\"kind\":\"duplicate\",\"severity\":\"low\",\"score\":99},"
      + "{\"id\":\"b\",\"kind\":\"duplicate\",\"severity\":\"high\",\"score\":1},"
      + "{\"id\":\"c\",\"kind\":\"duplicate\",\"severity\":\"high\",\"score\":5},"
      + "{\"id\":\"d\",\"kind\":\"new_kind\",\"severity\":\"high\",\"score\":5}]}");
    List<Graphs.IssueGroup> groups = Graphs.group(issues, null);
    assertEquals(Arrays.asList("duplicate", "new_kind"), kinds(groups));
    assertEquals("c", groups.get(0).items.get(0).id);
    assertEquals("b", groups.get(0).items.get(1).id);
    assertEquals("a", groups.get(0).items.get(2).id);
  }

  private static List<String> kinds (List<Graphs.IssueGroup> groups) {
    List<String> out = new java.util.ArrayList<>();
    for (Graphs.IssueGroup g : groups) out.add(g.kind);
    return out;
  }

  @Test
  public void onlySafeActionsRun () throws Exception {
    Graphs.Issues issues = Graphs.parseIssues(fixture("issues"));
    Graphs.Issue junk = issues.items.get(0);
    Graphs.Action open = junk.actions.get(0), rename = junk.actions.get(1), hide = junk.actions.get(2), ask = junk.actions.get(3);
    assertTrue(open.runnable());
    assertTrue(rename.runnable());
    assertEquals("Л.М.", rename.currentName());
    assertEquals("{\"name\":\"N\"}", rename.renameBody("N"));
    assertFalse(hide.runnable());
    assertNotNull(hide.why);
    assertTrue(ask.runnable());
    // A path off the people routes, another host, or a non-POST never runs.
    for (String bad : new String[] {"/api/v1/chats/1", "https://evil.example/api/v1/meetings/v1/people/x/rename", "/api/v1/meetings/v1/people/../../admin"}) {
      Graphs.Issues x = Graphs.parseIssues("{\"items\":[{\"id\":\"i\",\"kind\":\"junk_person\",\"actions\":[{\"kind\":\"rename\",\"method\":\"POST\",\"path\":\"" + bad + "\",\"body\":{\"name\":\"a\"}}]}]}");
      assertFalse(bad, x.items.get(0).actions.get(0).runnable());
    }
    Graphs.Issues get = Graphs.parseIssues("{\"items\":[{\"id\":\"i\",\"kind\":\"duplicate\",\"actions\":[{\"kind\":\"merge\",\"method\":\"DELETE\",\"path\":\"/api/v1/meetings/v1/people/a/same\"}]}]}");
    assertFalse(get.items.get(0).actions.get(0).runnable());
    Graphs.Issues web = Graphs.parseIssues("{\"items\":[{\"id\":\"i\",\"kind\":\"junk_person\",\"actions\":[{\"kind\":\"open\",\"link\":\"https://example.com\"}]}]}");
    assertFalse(web.items.get(0).actions.get(0).runnable());
    // A server with the "not a person" state: the junk person's fix runs in one tap, with what the server guessed.
    Graphs.Issues marked = Graphs.parseIssues("{\"items\":[{\"id\":\"i\",\"kind\":\"junk_person\",\"actions\":[{\"kind\":\"not_person\",\"label\":\"Not a person\","
      + "\"available\":true,\"method\":\"POST\",\"path\":\"/api/v1/meetings/v1/people/p_1/not-person\",\"body\":{\"what\":\"bot\"}}]}]}");
    Graphs.Action notPerson = marked.items.get(0).actions.get(0);
    assertTrue(notPerson.runnable());
    assertEquals("{\"what\":\"bot\"}", notPerson.body);
    assertEquals("Not a person", GraphText.action(marked.items.get(0), notPerson));
    Graphs.Issues elsewhere = Graphs.parseIssues("{\"items\":[{\"id\":\"i\",\"kind\":\"junk_person\",\"actions\":[{\"kind\":\"not_person\",\"method\":\"POST\",\"path\":\"/api/v1/chats/1\"}]}]}");
    assertFalse(elsewhere.items.get(0).actions.get(0).runnable());
  }

  @Test
  public void requestPaths () {
    assertEquals("/api/v1/graphs/network?limit=250", Graphs.path(Graphs.View.CIRCLES, null, null, 60));
    assertEquals("/api/v1/graphs/person/%D0%98%20%D0%9F?limit=40", Graphs.path(Graphs.View.PERSON, "И П", null, 60));
    assertEquals("/api/v1/graphs/path?to=p_1&limit=30", Graphs.path(Graphs.View.INTRO, "p_1", null, 60));
    assertEquals("/api/v1/graphs/path?to=p_1&from=p_2&limit=30", Graphs.path(Graphs.View.INTRO, "p_1", "p_2", 60));
    assertEquals("/api/v1/graphs/meetings?days=14&limit=60", Graphs.path(Graphs.View.MEETINGS, null, null, 14));
    assertEquals(Graphs.View.INTRO, Graphs.View.of("intro"));
    assertNull(Graphs.View.of("nope"));
  }

  @Test
  public void tiesAreToldFromTheirEvidence () throws Exception {
    Graphs.Graph p = Graphs.parseGraph(fixture("person"));
    Graphs.Edge e = p.edges.get(0);
    assertEquals("23 facts in group «T.»; 3 facts in N.O.'s chat", GraphText.tie(e));
    Graphs.Edge m = p.edges.get(1);
  }

  @Test
  public void pulseReasonsComeFromTheNumbers () throws Exception {
    Graphs.Pulse p = Graphs.parsePulse(fixture("pulse"));
    assertEquals("7 days a month before, now 1", GraphText.pulseWhy(p.fading.get(0), Graphs.PulseList.FADING, p.today));
    assertEquals("13 active days in 2 weeks", GraphText.pulseWhy(p.lately.get(0), Graphs.PulseList.LATELY, p.today));
    assertEquals("1 day", GraphText.perMonthDays(1));
  }

  @Test
  public void errorsSayWhatToDo () {
    assertEquals("Memory isn't set up on your server", GraphText.error(501, "x"));
    assertEquals("Memory is starting up. Try again in a few minutes.", GraphText.error(503, null));
    assertEquals("Not in your people", GraphText.error(404, "whatever"));
    // the memory store's error text and the engine's network text never reach him raw
    assertEquals("Memory didn't answer. Try again in a minute.", GraphText.error(502, "neo4j: Connection refused"));
    assertEquals(PlainReason.OFFLINE, GraphText.error(0, "Network error: Unable to resolve host"));
    assertEquals("A plain sentence from the server.", GraphText.error(400, "A plain sentence from the server."));
  }

  @Test
  public void theDemoAnswersEveryViewInTheGatewaysShape () throws Exception {
    Graphs.Graph net = Graphs.parseGraph(DemoGraphs.answer("GET", Graphs.path(Graphs.View.CIRCLES, null, null, 60)));
    assertTrue(net.nodes.size() >= 120);
    // Circles: every member, ranked; strong ties only; everyone says which circles and why.
    assertTrue(net.ranked());
    assertFalse(net.edges.isEmpty());
    for (Graphs.Edge e : net.edges) assertFalse(e.weak);
    assertEquals(Integer.valueOf(net.nodes.get(0).group), net.nodes.get(0).circles.get(0));
    assertFalse(net.nodes.get(0).evidence.isEmpty());
    assertEquals("group", net.groups.get(0).kind);
    assertEquals(8, net.groups.size());
    Graphs.Graph person = Graphs.parseGraph(DemoGraphs.answer("GET", Graphs.path(Graphs.View.PERSON, "v_blake", null, 60)));
    assertEquals("v_blake", person.subjectId);
    assertTrue(person.nodes.get(0).focus);
    Graphs.Graph intro = Graphs.parseGraph(DemoGraphs.answer("GET", Graphs.path(Graphs.View.INTRO, "v_blake", null, 60)));
    assertTrue(intro.direct);
    assertFalse(intro.mutual.isEmpty());
    for (int days : Graphs.MEETING_DAYS) {
      Graphs.Graph m = Graphs.parseGraph(DemoGraphs.answer("GET", Graphs.path(Graphs.View.MEETINGS, null, null, days)));
      assertFalse(m.isEmpty());
    }
    assertFalse(Graphs.parsePulse(DemoGraphs.answer("GET", Graphs.path(Graphs.View.PULSE, null, null, 60))).rising.isEmpty());
    assertNotNull(Graphs.parsePulse(DemoGraphs.answer("GET", Graphs.path(Graphs.View.PULSE, null, null, 60))).laggingTelegram());
    Graphs.Health h = Graphs.parseHealth(DemoGraphs.answer("GET", Graphs.HEALTH_PATH));
    assertEquals(11, h.sources.size());
    assertEquals("the built-in sources, the catalog connector Oura (cx-oura) and his own Weather (cx-my-weather)", 12, h.catalog.size());
    assertEquals("cx-oura", h.catalog.get(10).id);
    assertEquals("cx-my-weather", h.catalog.get(11).id);
    Graphs.Graph meetings = Graphs.parseGraph(DemoGraphs.answer("GET", Graphs.path(Graphs.View.MEETINGS, null, null, 60)));
    assertEquals(2, meetings.threads.size());
    assertTrue(meetings.threads.get(0).meetings.size() >= 2);
    assertFalse(meetings.loose.isEmpty());
    Graphs.Issues issues = Graphs.parseIssues(DemoGraphs.answer("GET", Graphs.ISSUES_PATH));
    // every kind but stale_source: the demo's Telegram import is off, so its backup is never behind (jagajaga/suslik #29)
    assertEquals(5, Graphs.group(issues, null).size());
    assertNotNull(DemoGraphs.failure(Graphs.path(Graphs.View.PERSON, "nobody", null, 60)));
    assertNull(DemoGraphs.failure(Graphs.path(Graphs.View.PERSON, "Blake Ito", null, 60)));
    assertNull(DemoGraphs.answer("GET", "/api/v1/inbox"));
  }

  @Test
  public void weakTiesAreOnlyWhatTheServerMarksAndEvidenceLinksOpen () throws Exception {
    Graphs.Graph g = Graphs.parseGraph("{\"view\":\"path\",\"nodes\":[{\"id\":\"a\",\"name\":\"A\"},{\"id\":\"b\",\"name\":\"B\",\"flags\":[\"mutual\",\"weak\"]},{\"id\":\"c\",\"name\":\"C\"}],"
      + "\"edges\":[{\"source\":\"a\",\"target\":\"b\",\"strength\":\"weak\",\"evidence\":[{\"kind\":\"comention\",\"title\":\"Quiz night\",\"date\":\"2025-11-02\",\"link\":\"suslik://meeting/r1\",\"weak\":true}]},"
      + "{\"source\":\"a\",\"target\":\"c\",\"evidence\":[{\"kind\":\"dm\",\"source\":\"tg_1\",\"title\":\"C\",\"date\":\"2025-10-01\",\"link\":\"https://x.example\"},"
      + "{\"kind\":\"fact\",\"count\":3,\"place\":{\"ns\":\"g\",\"kind\":\"group\",\"name\":\"G\"}}]}]}");
    assertTrue(g.nodes.get(1).weak);
    assertFalse(g.nodes.get(2).weak);
    Graphs.Edge weak = g.edges.get(0), strong = g.edges.get(1);
    assertTrue(weak.weak);
    assertFalse(strong.weak);
    // Nothing is called weak without the server's mark: three facts in a group are not.
    assertFalse(strong.evidence.get(1).weak);
    assertEquals("suslik://meeting/r1", weak.evidence.get(0).openable());
    assertNull(strong.evidence.get(0).openable());
    assertEquals("tg_1", strong.evidence.get(0).source);
    assertEquals("Weak: Quiz night · 2 Nov 2025", GraphText.tieLines(weak));
    assertEquals("a direct chat with C, last 1 Oct 2025\n3 facts in group «G»", GraphText.tieLines(strong));
    assertEquals("Open «Quiz night» · 2 Nov 2025", GraphText.openEvidence(weak.evidence.get(0)));
  }

  @Test
  public void theEvidenceLadderAnswerParses () throws Exception {
    // The server's evidence shape (graph-tools evidence.py): strength per tie and per item, instances with links, people
    // only named together listed apart (never drawn), the direct evidence of you and them.
    Graphs.Graph g = Graphs.parseGraph(fixture("path-evidence"));
    Graphs.Edge e = g.edges.get(0);
    assertFalse(e.weak);
    Graphs.Evidence attended = e.evidence.get(1);
    assertEquals("attended", attended.kind);
    assertEquals(2, attended.items.size());
    assertEquals("suslik://meeting/r2", attended.items.get(0).openable());
    assertEquals("at 2 meetings together, last 17 Nov 2025", GraphText.tie(attended));
    assertEquals("both in group «Group 1» (12 members)", GraphText.tie(e.evidence.get(0)));
    assertEquals(1, g.alsoMentioned.size());
    assertEquals(5, g.alsoMentionedTotal);
    Graphs.Mention m = g.alsoMentioned.get(0);
    assertEquals("Erin Q.", m.name);
    assertTrue(m.evidence.get(0).weak);
    assertEquals("Weak: named together in 1 meeting", GraphText.tieLines(m.evidence));
    assertEquals(1, g.directEvidence.size());
    assertEquals("dm", g.directEvidence.get(0).kind);
    assertEquals("tg_42", g.directEvidence.get(0).source);
    // Nobody only named together is among the drawn mutual contacts.
    for (Graphs.Mention x : g.alsoMentioned) assertTrue(g.indexOf(x.id) < 0);
  }

  @Test
  public void theSourceCatalogAndWhatsAppHaveTheirNames () throws Exception {
    Graphs.Health h = Graphs.parseHealth("{\"sources\":[{\"id\":\"whatsapp\",\"label\":\"WhatsApp chats\",\"episodes\":0,\"inGraph\":false,\"status\":\"stale\",\"catalog\":\"whatsapp\"},"
      + "{\"id\":\"wagroups\",\"label\":\"WhatsApp groups\"},{\"id\":\"fitness\",\"label\":\"Fitness app runs\"}],"
      + "\"catalog\":[{\"id\":\"whatsapp\",\"label\":\"WhatsApp\",\"inGraph\":false,\"graphSources\":[\"whatsapp\",\"wagroups\"],\"episodes\":0,\"status\":\"stale\","
      + "\"note\":\"Not in the graph yet. Backed up daily.\",\"export\":{\"where\":\"vault/WhatsApp\",\"lastWrite\":\"2025-11-18T04:00:00Z\"}},"
      + "{\"id\":\"calendar\",\"label\":\"Google Calendar\",\"inGraph\":false,\"graphSources\":[],\"status\":\"outside\",\"export\":null},"
      + "{\"id\":\"telegram\",\"label\":\"Telegram\",\"inGraph\":true,\"graphSources\":[\"telegram\",\"groups\"],\"episodes\":18680,\"oldest\":\"2016-04-01\",\"newest\":\"2025-11-11\",\"status\":\"stale\"}]}");
    assertFalse(h.sources.get(0).inGraph);
    assertEquals("whatsapp", h.sources.get(0).catalog);
    assertEquals("Fitness app runs", GraphText.sourceLabel(h.sources.get(2)));
    assertEquals(3, h.catalog.size());
    Graphs.CatalogEntry wa = h.catalog.get(0), cal = h.catalog.get(1), tg = h.catalog.get(2);
    assertEquals(Arrays.asList("whatsapp", "wagroups"), wa.graphSources);
    assertEquals("vault/WhatsApp", wa.exportWhere);
    assertEquals("nothing in memory yet · backed up 18 Nov 2025", GraphText.catalogLine(wa, "2026-11-19"));
    assertEquals("in memory: 18,680 entries · 1 Apr 2016 – 11 Nov 2025", GraphText.catalogLine(tg, "2026-11-19"));
    // the source page's words (MemorySources.status): no "Manual", "Import off", "Not in graph"
    assertEquals("Looked up when you ask", GraphText.status("outside"));
    assertEquals("Behind", GraphText.status("stale"));
    assertEquals("Off", GraphText.status("off"));
    assertEquals("Imported once · not updated automatically", GraphText.status("manual"));
    assertEquals("Not in memory yet", GraphText.status("waiting"));
    wa.status = "waiting";
    assertEquals("backed up 18 Nov 2025", GraphText.catalogLine(wa, "2026-11-19"));
  }

  /**
   * A fix the server says cannot be done yet is never a button, greyed or not (the dead "Name it" beside "Naming a
   * group is not in the apps yet" in the demo, 5 Dec 2026): the sheet offers what can run, and says the reason as a
   * plain sentence.
   */
  @Test
  public void anUnavailableFixIsAPlainLineNeverAButton () throws Exception {
    Graphs.Issues demo = Graphs.parseIssues(DemoGraphs.answer("GET", Graphs.ISSUES_PATH));
    Graphs.Issue group = null;
    for (Graphs.Issue i : demo.items) if ("unnamed_group".equals(i.kind)) group = i;
    assertNotNull("the demo has an unnamed group", group);
    List<Graphs.Action> offered = GraphText.offered(group);
    assertEquals(1, offered.size());
    assertEquals("ask", offered.get(0).kind);
    assertEquals(Collections.singletonList("Only the web People page can name a group for now."), GraphText.notOffered(group));
    // The server's words as they come: an unavailable action of a kind the app knows, with and without its reason.
    Graphs.Issues x = Graphs.parseIssues("{\"items\":[{\"id\":\"i\",\"kind\":\"junk_person\",\"actions\":["
      + "{\"kind\":\"rename\",\"label\":\"Rename\",\"available\":false,\"why\":\"the registry is read-only. \",\"method\":\"POST\",\"path\":\"/api/v1/meetings/v1/people/p_1/rename\"},"
      + "{\"kind\":\"open\",\"label\":\"Open\",\"available\":false,\"link\":\"suslik://person/p_1\"},"
      + "{\"kind\":\"ask\",\"label\":\"Ask Suslik\",\"available\":true,\"prompt\":\"What is it?\"}]}]}");
    Graphs.Issue i = x.items.get(0);
    assertEquals(1, GraphText.offered(i).size());
    assertEquals("ask", GraphText.offered(i).get(0).kind);
    assertEquals(Collections.singletonList("The registry is read-only."), GraphText.notOffered(i));
  }
}
