package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.util.Collections;

/**
 * The demo server's Contours keeps the contract the screens are built on (suslik docs/API.md "Contours"): the first run
 * walks start → proposing → proposal → floors → labelling, a server without circles answers 404 everywhere, a stale
 * version gets 409 with the contour as it is now, a statement naming someone gets 400 names_someone, an answer on a
 * changed item comes back stale and a quote of a fact naming someone is refused with why; and every answer parses
 * into what the screens draw, with every word the screens ask for.
 */
// feature: contours.review, contours.edit, contours.floors, contours.quote, statements.edit
public class DemoContoursTest {
  @After public void back () {
    DemoContours.proposingMs = 10000;
    DemoContours.setState("ready");
  }

  private static String ok (String method, String path, String body) {
    Object a = DemoContours.answer(method, path, body);
    if (a instanceof SusException) throw new AssertionError(method + " " + path + ": " + ((SusException) a).code + " " + ((SusException) a).body);
    return (String) a;
  }

  private static SusException refused (String method, String path, String body) {
    Object a = DemoContours.answer(method, path, body);
    assertTrue(method + " " + path + " was taken", a instanceof SusException);
    return (SusException) a;
  }

  private static Contours.Page page () throws Exception {
    return Contours.parsePage(ok("GET", Contours.PATH, null));
  }

  private static void send (Contours.Request r) {
    ok(r.method, r.path, r.body);
  }

  @Test public void theFirstRun () throws Exception {
    DemoContours.proposingMs = 0;
    DemoContours.setState("start");
    Contours.Page p = page();
    assertEquals(Contours.State.START, p.state);
    assertNotNull(p.estimate);
    assertEquals("propose", p.action.id);
    assertTrue(p.contours.isEmpty());
    assertTrue(p.links.isEmpty());
    assertFalse(Contours.parseProposal(ok("GET", Contours.PROPOSALS, null)).isReady());
    send(Contours.propose());
    assertEquals(Contours.State.PROPOSAL, page().state);
    Contours.Proposal pr = Contours.parseProposal(ok("GET", Contours.PROPOSALS, null));
    assertTrue(pr.isReady());
    assertTrue(pr.contours.size() >= 6 && pr.contours.size() <= 10);
    for (Contours.Proposed c : pr.contours) {
      assertFalse(c.name + ": may be quoted starts off", c.quotableOk);
      assertNotNull(c.neverOutReason);
      assertNotNull(c.quotableOkReason);
    }
    pr.contours.remove(pr.contours.size() - 1);
    pr.contours.get(0).name = "Body";
    Contours.Page saved = Contours.parsePage(ok("POST", Contours.PATH, Contours.save(pr.contours).body));
    assertEquals(Contours.State.FLOORS, saved.state);
    assertEquals("Body", saved.contours.get(0).name);
    assertEquals(pr.contours.size(), saved.contours.size());
    // nothing of others' text is sorted until each floor is confirmed
    Contours.Floors f = Contours.parseFloors(ok("GET", Contours.FLOORS, null));
    for (Contours.FloorSource s : f.sources) {
      assertFalse(s.confirmed);
      assertNotNull(s.reason);
      send(Contours.floor(s.id, Collections.emptyList()));
    }
    assertEquals(Contours.State.LABELLING, page().state);
    assertTrue(page().progress.fraction() >= 0);
  }

  @Test public void aServerWithoutCircles () {
    DemoContours.setState("off");
    assertEquals(404, refused("GET", Contours.PATH, null).code);
    assertEquals(404, refused("GET", Contours.STATEMENTS, null).code);
    assertEquals(404, refused("GET", Contours.FLOORS, null).code);
    assertNull(DemoContours.answer("GET", "/api/v1/memory/sources", null));
  }

  @Test public void aStaleVersionGetsTheContourNow () throws Exception {
    Contours.Contour c = page().contours.get(0);
    send(Contours.rename(c, "Body"));
    // still the version it saw: renames keep it; a description raises it
    send(Contours.describe(page().contour(c.id), "Doctors only."));
    SusException e = refused("PATCH", Contours.path(c.id), Contours.rename(c, "Again").body);
    assertEquals(409, e.code);
    Contours.Contour now = Contours.conflict(e.body);
    assertNotNull(now);
    assertEquals(c.version + 1, now.version);
    assertEquals("Body", now.name);
  }

  @Test public void mergeKeepsTheStrictestFlags () throws Exception {
    Contours.Page p = page();
    Contours.Contour health = p.contours.get(0), tastes = p.contour("ct_ts3gu7ko");
    assertTrue(health.flag(Contours.NEVER_OUT).on);
    assertTrue(tastes.quotable());
    Contours.Preview pv = Contours.parsePreview(ok("POST", Contours.PREVIEW, Contours.preview(Contours.MERGE_OP, tastes.id, health.id).body));
    assertFalse(pv.confirm.isEmpty());
    assertFalse(pv.narrows.isEmpty());
    Contours.Page after = Contours.parsePage(ok("POST", Contours.MERGE, Contours.merge(tastes, health).body));
    assertNull(after.contour(tastes.id));
    assertTrue(after.contour(health.id).flag(Contours.NEVER_OUT).on);
    assertFalse(after.contour(health.id).quotable());
  }

  @Test public void reviewAnswersAndQuotes () throws Exception {
    Contours.Queue q = Contours.parseQueue(ok("GET", Contours.reviewPath("ct_hq4mzk2a"), null));
    assertFalse(q.items.isEmpty());
    Contours.Item first = q.items.get(0);
    Contours.LabelsResult r = Contours.parseLabels(ok("POST", Contours.LABELS, Contours.label(first, Contours.RIGHT, null).body));
    assertEquals(1, r.done);
    Contours.Queue after = Contours.parseQueue(ok("GET", Contours.reviewPath("ct_hq4mzk2a"), null));
    assertEquals(q.items.size() - 1, after.items.size());
    // an item that changed since it was shown comes back stale
    String changed = Contours.label(after.items.get(0), Contours.RIGHT, null).body.replace(after.items.get(0).sha256, "0000");
    assertEquals(1, Contours.parseLabels(ok("POST", Contours.LABELS, changed)).stale.size());
    // a fact naming someone is never quoted, and says why
    Contours.Item named = null;
    for (Contours.Item i : after.items) if (i.notes.contains("Names someone else")) named = i;
    assertNotNull(named);
    assertFalse(named.quotable());
    r = Contours.parseLabels(ok("POST", Contours.LABELS, Contours.label(named, Contours.QUOTE, null).body));
    // refused for naming someone, with the same sentence the item shows (not for some other reason)
    assertEquals(named.quote.why, r.refused.get(named.ref));
    // a quotable contour's fact can be found and marked
    Contours.Queue found = Contours.parseQueue(ok("GET", Contours.searchPath("ct_ts3gu7ko", "jazz"), null));
    assertEquals(1, found.items.size());
    assertTrue(found.items.get(0).quotable());
    assertEquals(1, Contours.parseLabels(ok("POST", Contours.LABELS, Contours.label(found.items.get(0), Contours.QUOTE, null).body)).done);
    assertTrue(Contours.parseQueue(ok("GET", Contours.searchPath("ct_ts3gu7ko", "jazz"), null)).items.get(0).quote.on);
    // and the unsorted queue holds what no contour does
    for (Contours.Item i : Contours.parseQueue(ok("GET", Contours.reviewPath(Contours.UNSORTED), null)).items) assertTrue(i.contours.isEmpty());
  }

  @Test public void aStatementNamingSomeoneIsRefused () throws Exception {
    Contours.Statements s = Contours.parseStatements(ok("GET", Contours.STATEMENTS, null));
    int n = s.statements.size();
    SusException e = refused("POST", Contours.STATEMENTS, Contours.addStatement("I go hiking with Tavi on Sundays.", Collections.singletonList("ct_ts3gu7ko")).body);
    assertEquals(400, e.code);
    GatewayError g = GatewayError.of(e.code, GatewayError.wire(e));
    assertEquals(Contours.NAMES_SOMEONE, g.code);
    assertFalse(PlainReason.isRaw(g.message));
    s = Contours.parseStatements(ok("POST", Contours.STATEMENTS, Contours.addStatement("I go hiking on Sundays.", Collections.singletonList("ct_ts3gu7ko")).body));
    assertEquals(n + 1, s.statements.size());
    assertEquals("Tastes", s.statements.get(n).line);
  }

  @Test public void everyWordTheScreensAskFor () throws Exception {
    Contours.Words w = page().words;
    for (String k : new String[] {Contours.W_SAVE, Contours.W_CANCEL, Contours.W_RENAME, Contours.W_MERGE, Contours.W_SPLIT, Contours.W_DELETE,
      Contours.W_RIGHT, Contours.W_MOVE_TO, Contours.W_ALSO, Contours.W_QUOTE, Contours.W_UNQUOTE, Contours.W_ADD_CONTOUR, Contours.W_NAME,
      Contours.W_DESCRIPTION, Contours.W_NEEDS_SERVER, Contours.W_REVIEW, Contours.W_SEARCH, Contours.W_NEVER_OUT, Contours.W_QUOTABLE_OK,
      Contours.W_ADD_STATEMENT, Contours.W_EDIT, Contours.W_CONTOURS, Contours.W_BY_FLOOR, Contours.W_BY_MODEL, Contours.W_BY_OWNER}) {
      assertTrue("demo words lack " + k, w.has(k));
    }
    JSONObject o = new JSONObject(ok("GET", Contours.PATH, null));
    assertTrue(o.has("updated"));
  }
}
