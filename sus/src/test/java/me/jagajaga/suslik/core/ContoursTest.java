package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/**
 * Memory ▸ Contours' answers as the screens draw them (suslik docs/API.md "Contours"): the first run's states (an unknown
 * one is the list, never its raw value), the page's parts, the words (a missing key is no button, never the app's own
 * word), the proposal's "May be quoted" off whatever the model suggested, the floors' picker starting at the
 * suggestion, review items' lines, the 409's contour, and the requests' paths and bodies (the version carried, what
 * needs the server first).
 */
// feature: contours.review, contours.edit, contours.floors, contours.quote, statements.edit
public class ContoursTest {
  private static final String CONTOUR = "{\"id\":\"ct_hq4mzk2a\",\"name\":\"Health\",\"description\":\"Doctors and medicines.\",\"version\":3,"
    + "\"items\":1234,\"queue\":4,\"shares\":{\"floor\":0.2,\"model\":0.7,\"owner\":0.1},\"line\":\"1,234 items · 4 to check\","
    + "\"flags\":[{\"id\":\"never_out\",\"label\":\"Never leaves\",\"on\":true,\"help\":\"Never leaves this server.\"},"
    + "{\"id\":\"quotable_ok\",\"label\":\"May be quoted\",\"on\":false,\"help\":\"Its facts may be quoted.\"}],\"badges\":[\"Never leaves\"]}";

  static String page (String state) {
    return "{\"state\":\"" + state + "\",\"title\":\"Contours\",\"text\":\"Your own labels.\",\"banner\":{\"text\":\"Check them.\",\"tone\":\"warning\"},"
      + "\"estimate\":{\"items\":12000,\"seconds\":5400,\"usd\":1.2,\"text\":\"About an hour and a half.\"},"
      + "\"progress\":{\"done\":3400,\"total\":12000,\"text\":\"3,400 of 12,000 items sorted\"},"
      + "\"action\":{\"id\":\"propose\",\"label\":\"Suggest my contours\"},\"contours\":[" + CONTOUR + "],"
      + "\"unsorted\":{\"items\":8600,\"queue\":20,\"name\":\"Not sorted yet\",\"line\":\"8,600 items · 20 to check\"},"
      + "\"links\":[{\"id\":\"statements\",\"title\":\"Things people may know about me\",\"line\":\"3 sentences\"},{\"id\":\"quote\",\"title\":\"Find items to quote\",\"line\":\"\"}],"
      + "\"cost\":{\"usd\":0.42,\"text\":\"Sorting has cost about $0.42 so far\"},\"words\":{\"save\":\"Save\",\"needsServer\":\"Needs your server.\",\"rename\":\"\"},\"updated\":1795620000}";
  }

  @Test public void theStatesDriveTheFirstRun () throws Exception {
    assertEquals(Contours.State.START, Contours.parsePage(page("start")).state);
    assertEquals(Contours.State.PROPOSING, Contours.parsePage(page("proposing")).state);
    assertEquals(Contours.State.PROPOSAL, Contours.parsePage(page("proposal")).state);
    assertEquals(Contours.State.FLOORS, Contours.parsePage(page("floors")).state);
    assertEquals(Contours.State.LABELLING, Contours.parsePage(page("labelling")).state);
    assertEquals(Contours.State.READY, Contours.parsePage(page("ready")).state);
    // an unknown state is the list, never shown raw
    assertEquals(Contours.State.READY, Contours.parsePage(page("rebuilding")).state);
    assertEquals(Contours.State.READY, Contours.state(null));
    // only "proposing" asks again on its own
    assertTrue(Contours.parsePage(page("proposing")).polls());
    assertFalse(Contours.parsePage(page("labelling")).polls());
    assertFalse(Contours.parsePage(page("ready")).polls());
  }

  @Test public void thePageAsTheScreenDrawsIt () throws Exception {
    Contours.Page p = Contours.parsePage(page("labelling"));
    assertEquals("Contours", p.title);
    assertTrue(p.banner.warning);
    assertEquals("Check them.", p.banner.text);
    assertEquals(0.2833f, p.progress.fraction(), 0.001f);
    assertEquals("propose", p.action.id);
    assertEquals("Not sorted yet", p.unsorted.name);
    assertEquals("Sorting has cost about $0.42 so far", p.cost);
    assertEquals(1795620000L, p.updated);
    Contours.Contour c = p.contour("ct_hq4mzk2a");
    assertEquals(3, c.version);
    assertTrue(c.flag(Contours.NEVER_OUT).on);
    assertFalse(c.quotable());
    assertEquals(0.7, c.byModel, 1e-9);
    assertTrue(c.hasShares);
    assertEquals("70%", Contours.percent(c.byModel));
    assertEquals("0%", Contours.percent(-0.2));
    assertEquals("100%", Contours.percent(1.4));
    assertFalse(new Contours.Contour(new JSONObject("{\"id\":\"ct_x\"}")).hasShares);
    // its description, then its counts and badges, each its own line, nothing cut
    assertEquals("Doctors and medicines.\n1,234 items · 4 to check · Never leaves", c.lines());
    assertEquals("Find items to quote", p.link("quote").title);
    assertNull(p.link("floors"));
    assertTrue(p.others("ct_hq4mzk2a").isEmpty());
  }

  @Test public void wordsAreTheServersOrNone () throws Exception {
    Contours.Words w = Contours.parsePage(page("ready")).words;
    assertEquals("Save", w.get(Contours.W_SAVE));
    assertEquals("Needs your server.", w.get(Contours.W_NEEDS_SERVER));
    // an empty or missing key leaves its button out: the app never words it itself
    assertNull(w.get(Contours.W_RENAME));
    assertNull(w.get(Contours.W_MERGE));
    assertFalse(w.has(Contours.W_DELETE));
    assertNull(Contours.Words.NONE.get(Contours.W_SAVE));
  }

  @Test public void aProposalStartsWithQuotingOff () throws Exception {
    String json = "{\"state\":\"ready\",\"title\":\"Suggested\",\"text\":\"t\",\"error\":null,\"contours\":["
      + "{\"key\":\"p1\",\"name\":\"Tastes\",\"description\":\"Food and music.\",\"never_out\":{\"on\":false,\"reason\":\"Rarely sensitive.\"},\"quotable_ok\":{\"on\":true,\"reason\":\"Fine to quote.\"}},"
      + "{\"key\":\"p2\",\"name\":\"Health\",\"description\":\"Doctors.\",\"never_out\":{\"on\":true,\"reason\":\"Private.\"},\"quotable_ok\":{\"on\":false,\"reason\":\"Not safe.\"}}],"
      + "\"words\":{\"save\":\"Save\"},\"made\":1795620000}";
    Contours.Proposal p = Contours.parseProposal(json);
    assertTrue(p.isReady());
    assertNull(p.error);
    Contours.Proposed tastes = p.contours.get(0);
    // the model suggested it, with its reason; he has not turned it on
    assertTrue(tastes.quotableSuggested);
    assertFalse(tastes.quotableOk);
    assertEquals("Fine to quote.", tastes.quotableOkReason);
    assertTrue(p.contours.get(1).neverOut);
    // saved once, as edited
    tastes.name = "Food and music";
    tastes.quotableOk = true;
    JSONObject body = new JSONObject(Contours.save(p.contours).body);
    assertEquals("POST", Contours.save(p.contours).method);
    JSONArray a = body.getJSONArray("contours");
    assertEquals(2, a.length());
    assertEquals("Food and music", a.getJSONObject(0).getString("name"));
    assertTrue(a.getJSONObject(0).getBoolean("quotable_ok"));
    assertFalse(a.getJSONObject(1).getBoolean("quotable_ok"));
    assertTrue(a.getJSONObject(1).getBoolean("never_out"));
  }

  @Test public void floorsStartAtTheSuggestion () throws Exception {
    String json = "{\"title\":\"Where things come from\",\"text\":\"t\",\"words\":{},\"sources\":["
      + "{\"id\":\"groups\",\"label\":\"Telegram groups\",\"items\":5400,\"others\":true,\"floor\":[],\"suggested\":[\"ct_a\"],\"reason\":\"Groups.\",\"confirmed\":false,\"line\":\"5,400 items · not confirmed\"},"
      + "{\"id\":\"mail\",\"label\":\"Mail\",\"items\":10,\"others\":true,\"floor\":[],\"suggested\":[\"ct_a\"],\"reason\":null,\"confirmed\":true,\"line\":\"10 items · confirmed\"}],"
      + "\"contours\":[{\"id\":\"ct_a\",\"name\":\"Home\"},{\"id\":\"ct_b\",\"name\":\"Money\"}]}";
    Contours.Floors f = Contours.parseFloors(json);
    assertEquals(Collections.singletonList("ct_a"), f.source("groups").picked());
    // confirmed empty is "no floor", not the suggestion
    assertTrue(f.source("mail").picked().isEmpty());
    assertNull(f.source("mail").reason);
    assertEquals("Home, Money", f.names(Arrays.asList("ct_b", "ct_a")));
    Contours.Request r = Contours.floor("groups", Arrays.asList("ct_a", "ct_b"));
    assertEquals("PUT", r.method);
    assertEquals(Contours.FLOORS, r.path);
    assertEquals("{\"floors\":[{\"source\":\"groups\",\"contours\":[\"ct_a\",\"ct_b\"]}]}", r.body);
    assertEquals("{\"floors\":[{\"source\":\"mail\",\"contours\":[]}]}", Contours.floor("mail", Collections.emptyList()).body);
  }

  static final String QUEUE = "{\"contour\":{\"id\":\"ct_hq4mzk2a\",\"name\":\"Health\",\"quotable_ok\":true},\"title\":\"Health\",\"text\":\"t\",\"empty\":\"Nothing to check.\","
    + "\"items\":[{\"ref\":\"edge:1\",\"kind\":\"edge\",\"sha256\":\"aa\",\"text\":\"Runs on Tuesdays.\",\"source\":\"Notes\",\"at\":1795620000,"
    + "\"contours\":[{\"id\":\"ct_hq4mzk2a\",\"name\":\"Health\",\"conf\":0.644,\"by\":\"model\"},{\"id\":\"ct_b\",\"name\":\"Tastes\",\"conf\":0.31,\"by\":\"model\"}],"
    + "\"why\":\"unsure\",\"whyText\":\"Suslik wasn't sure.\",\"notes\":[\"States an exact time, place or routine\"],\"quote\":{\"on\":false,\"can\":true,\"why\":null}},"
    + "{\"ref\":\"episode:2\",\"kind\":\"episode\",\"sha256\":\"bb\",\"text\":\"A chat…\",\"source\":\"Telegram chats\",\"at\":null,\"contours\":[],\"why\":\"unsorted\",\"whyText\":\"Not sorted.\",\"notes\":[],\"quote\":null},"
    + "{\"ref\":\"edge:3\",\"kind\":\"edge\",\"sha256\":\"cc\",\"text\":\"Odile recommended a dentist.\",\"source\":\"Mail\",\"at\":1795600000,\"contours\":[],\"why\":\"unsure\",\"whyText\":\"w\",\"notes\":[\"Names someone else\"],\"quote\":{\"on\":false,\"can\":false,\"why\":\"It names someone else.\"}}],"
    + "\"more\":false,\"words\":{\"right\":\"Right\"}}";

  @Test public void reviewItems () throws Exception {
    Contours.Queue q = Contours.parseQueue(QUEUE);
    assertEquals("ct_hq4mzk2a", q.contourId);
    assertTrue(q.contourQuotable);
    assertEquals(3, q.items.size());
    Contours.Item i = q.items.get(0);
    assertTrue(i.fact());
    assertTrue(i.quotable());
    assertEquals("Health 64% · Tastes 31%", i.contoursLine());
    assertEquals(1795620000L, i.at);
    Contours.Item ep = q.items.get(1);
    assertFalse(ep.fact());
    assertFalse(ep.quotable());
    assertEquals(0L, ep.at);
    assertEquals("", ep.contoursLine());
    Contours.Item named = q.items.get(2);
    assertFalse(named.quotable());
    assertEquals("It names someone else.", named.quote.why);
  }

  @Test public void answersCarryTheHashShown () throws Exception {
    Contours.Item i = Contours.parseQueue(QUEUE).items.get(0);
    Contours.Request r = Contours.label(i, Contours.MOVE, "ct_b");
    assertEquals(Contours.LABELS, r.path);
    JSONObject one = new JSONObject(r.body).getJSONArray("items").getJSONObject(0);
    assertEquals("edge:1", one.getString("ref"));
    assertEquals("aa", one.getString("sha256"));
    assertEquals("move", one.getString("do"));
    assertEquals("ct_b", one.getString("contour"));
    assertFalse(new JSONObject(Contours.label(i, Contours.RIGHT, null).body).getJSONArray("items").getJSONObject(0).has("contour"));
    Contours.LabelsResult res = Contours.parseLabels("{\"done\":1,\"stale\":[\"edge:9\"],\"refused\":[{\"ref\":\"edge:3\",\"why\":\"It names someone else.\"}]}");
    assertEquals(1, res.done);
    assertEquals(Collections.singletonList("edge:9"), res.stale);
    assertEquals("It names someone else.", res.refused.get("edge:3"));
  }

  @Test public void changesCarryTheVersionTheySaw () throws Exception {
    Contours.Contour c = Contours.parsePage(page("ready")).contour("ct_hq4mzk2a");
    Contours.Request rename = Contours.rename(c, "  Body  ");
    assertEquals("PATCH", rename.method);
    assertEquals("/api/v1/contours/ct_hq4mzk2a", rename.path);
    assertEquals(3, new JSONObject(rename.body).getInt("version"));
    assertEquals("Body", new JSONObject(rename.body).getString("name"));
    assertEquals("/api/v1/contours/ct_hq4mzk2a?version=3", Contours.delete(c).path);
    assertFalse(new JSONObject(Contours.flag(c, Contours.QUOTABLE_OK, true).body).has("name"));
    Contours.Contour other = new Contours.Contour(new JSONObject(CONTOUR.replace("ct_hq4mzk2a", "ct_b").replace("\"version\":3", "\"version\":5")));
    JSONObject merge = new JSONObject(Contours.merge(c, other).body);
    assertEquals(3, merge.getJSONObject("versions").getInt("ct_hq4mzk2a"));
    assertEquals(5, merge.getJSONObject("versions").getInt("ct_b"));
    JSONObject split = new JSONObject(Contours.split(c, "A", "a", "B", "b").body);
    assertEquals(2, split.getJSONArray("into").length());
    assertEquals(3, split.getInt("version"));
    // the preview of a split names the two new contours; of a merge, the one merged into
    assertEquals(2, new JSONObject(Contours.previewSplit(c, "A", "a", "B", "b").body).getJSONArray("into").length());
    assertEquals("ct_b", new JSONObject(Contours.preview(Contours.MERGE_OP, c.id, "ct_b").body).getString("into"));
  }

  @Test public void whatNeedsTheServerFirst () throws Exception {
    Contours.Contour c = Contours.parsePage(page("ready")).contour("ct_hq4mzk2a");
    Contours.Item i = Contours.parseQueue(QUEUE).items.get(0);
    // the contract's four, and what is shown only after a preview (delete, add, saving the proposal)
    assertTrue(Contours.needsServer(Contours.preview(Contours.DESCRIBE, c.id, null)));
    assertTrue(Contours.needsServer(Contours.propose()));
    assertTrue(Contours.needsServer(Contours.merge(c, c)));
    assertTrue(Contours.needsServer(Contours.split(c, "A", "", "B", "")));
    assertTrue(Contours.needsServer(Contours.describe(c, "New")));
    assertTrue(Contours.needsServer(Contours.delete(c)));
    assertTrue(Contours.needsServer(Contours.add("New", "")));
    // everything else waits in the queue
    assertFalse(Contours.needsServer(Contours.rename(c, "New")));
    assertFalse(Contours.needsServer(Contours.flag(c, Contours.NEVER_OUT, false)));
    assertFalse(Contours.needsServer(Contours.label(i, Contours.RIGHT, null)));
    assertFalse(Contours.needsServer(Contours.label(i, Contours.QUOTE, null)));
    assertFalse(Contours.needsServer(Contours.floor("groups", Collections.emptyList())));
    assertFalse(Contours.needsServer(Contours.addStatement("I like tea.", Collections.singletonList("ct_b"))));
    assertFalse(Contours.needsServer(Contours.editStatement("st_1", "I like tea.", null)));
    assertFalse(Contours.needsServer(Contours.deleteStatement("st_1")));
  }

  @Test public void aStaleVersionComesBackAsTheContourNow () throws Exception {
    String body = "{\"error\":\"This contour changed.\",\"contour\":" + CONTOUR.replace("\"version\":3", "\"version\":4").replace("Health", "Body") + "}";
    Contours.Contour fresh = Contours.conflict(body);
    assertNotNull(fresh);
    assertEquals(4, fresh.version);
    Contours.Page p = Contours.parsePage(Contours.withContour(page("ready"), fresh));
    assertEquals("Body", p.contour("ct_hq4mzk2a").name);
    assertEquals(4, p.contour("ct_hq4mzk2a").version);
    assertNull(Contours.conflict("{\"error\":\"x\"}"));
    assertNull(Contours.conflict("Network error"));
  }

  @Test public void searchNeedsTwoCharacters () {
    assertNull(Contours.searchPath("ct_a", " a "));
    assertNull(Contours.searchPath("ct_a", null));
    assertEquals("/api/v1/contours/ct_a/search?q=jazz%20piano", Contours.searchPath("ct_a", " jazz piano "));
    assertEquals("/api/v1/contours/unsorted/review", Contours.reviewPath(Contours.UNSORTED));
  }

  @Test public void statementsAndThePreview () throws Exception {
    Contours.Statements s = Contours.parseStatements("{\"title\":\"T\",\"text\":\"t\",\"empty\":\"None yet.\",\"words\":{},"
      + "\"contours\":[{\"id\":\"ct_a\",\"name\":\"Work\"}],\"statements\":[{\"id\":\"st_1\",\"text\":\"I design apps.\",\"contours\":[\"ct_a\"],\"line\":\"Work\",\"updated\":1795620000}]}");
    assertEquals("I design apps.", s.statement("st_1").text);
    assertEquals(1795620000L, s.statement("st_1").updated);
    assertEquals("{\"text\":\"New\"}", Contours.editStatement("st_1", " New ", null).body);
    assertEquals("{\"contours\":[\"ct_a\"]}", Contours.editStatement("st_1", null, Collections.singletonList("ct_a")).body);
    Contours.Preview p = Contours.parsePreview("{\"items\":840,\"seconds\":600,\"usd\":0.05,\"text\":\"840 items will be checked again.\",\"confirm\":\"Merge\",\"narrows\":[\"Home will never leave.\"]}");
    assertEquals("840 items will be checked again.\nHome will never leave.", p.question());
    assertEquals("Merge", p.confirm);
  }
}
