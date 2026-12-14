package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Contours' changes made offline (§15.4): what waits (one per thing, the newest, each with its own Idempotency-Key that
 * stays the same on every try and across a restart) and what never does (what needs the server first); the screens
 * drawing the last answer with what waits laid over it (an answered item gone from the queue at once, a mark shown, a
 * renamed contour, a confirmed floor, a new, edited or deleted statement); a newer change surviving the older one's
 * answer; and which failures mean "try again later".
 */
// feature: contours.review, contours.edit, contours.floors, contours.quote, statements.edit
public class ContoursQueueTest {
  private static final long T = 1_795_686_862_000L;

  private static Contours.Item item (int n) throws Exception {
    return Contours.parseQueue(ContoursTest.QUEUE).items.get(n);
  }

  private static Contours.Contour health () throws Exception {
    return Contours.parsePage(ContoursTest.page("ready")).contour("ct_hq4mzk2a");
  }

  @Test public void whatWaitsAndWhatNever () throws Exception {
    ContoursQueue q = new ContoursQueue();
    assertTrue(q.add(Contours.label(item(0), Contours.RIGHT, null), T));
    assertTrue(q.add(Contours.rename(health(), "Body"), T + 1));
    assertTrue(q.add(Contours.floor("groups", Collections.singletonList("ct_a")), T + 2));
    assertTrue(q.add(Contours.addStatement("I like tea.", Collections.singletonList("ct_a")), T + 3));
    // what needs the server first never waits
    assertFalse(q.add(Contours.preview(Contours.DESCRIBE, "ct_hq4mzk2a", null), T));
    assertFalse(q.add(Contours.propose(), T));
    assertFalse(q.add(Contours.merge(health(), health()), T));
    assertFalse(q.add(Contours.split(health(), "A", "", "B", ""), T));
    assertFalse(q.add(Contours.describe(health(), "New"), T));
    assertFalse(q.add(Contours.delete(health()), T));
    assertFalse(q.add(Contours.add("New", ""), T));
    assertEquals(4, q.size());
  }

  @Test public void theNewestOfEachThingWithANewKey () throws Exception {
    ContoursQueue q = new ContoursQueue();
    q.add(Contours.label(item(0), Contours.RIGHT, null), T);
    String first = q.items().get(0).idem;
    q.add(Contours.label(item(0), Contours.MOVE, "ct_b"), T + 1);
    assertEquals(1, q.size());
    assertTrue(q.items().get(0).body.contains("\"move\""));
    assertNotEquals(first, q.items().get(0).idem);
    // a mark and an answer on one item are two things; quote then unquote is one
    q.add(Contours.label(item(0), Contours.QUOTE, null), T + 2);
    q.add(Contours.label(item(0), Contours.UNQUOTE, null), T + 3);
    assertEquals(2, q.size());
    // another item is its own
    q.add(Contours.label(item(2), Contours.RIGHT, null), T + 4);
    assertEquals(3, q.size());
    // the two switches of one contour are two things; the same switch again replaces
    q.add(Contours.flag(health(), Contours.NEVER_OUT, false), T + 5);
    q.add(Contours.flag(health(), Contours.QUOTABLE_OK, true), T + 6);
    q.add(Contours.flag(health(), Contours.NEVER_OUT, true), T + 7);
    assertEquals(5, q.size());
    // each new statement is its own; two edits of one statement's text are one
    q.add(Contours.addStatement("A", Collections.singletonList("ct_a")), T + 8);
    q.add(Contours.addStatement("B", Collections.singletonList("ct_a")), T + 9);
    q.add(Contours.editStatement("st_1", "x", null), T + 10);
    q.add(Contours.editStatement("st_1", "y", null), T + 11);
    assertEquals(8, q.size());
    // one floor per source
    q.add(Contours.floor("groups", Collections.singletonList("ct_a")), T + 12);
    q.add(Contours.floor("groups", Collections.emptyList()), T + 13);
    q.add(Contours.floor("mail", Collections.emptyList()), T + 14);
    assertEquals(10, q.size());
  }

  @Test public void theKeyIsKeptAcrossTriesAndRestarts () throws Exception {
    ContoursQueue q = new ContoursQueue();
    q.add(Contours.label(item(0), Contours.ALSO, "ct_b"), T);
    q.add(Contours.deleteStatement("st_1"), T + 1);
    ContoursQueue back = ContoursQueue.parse(q.toJson());
    assertEquals(2, back.size());
    for (int k = 0; k < 2; k++) {
      ContoursQueue.Item a = q.items().get(k), b = back.items().get(k);
      assertEquals(a.idem, b.idem);
      assertEquals(a.key, b.key);
      assertEquals(a.method + " " + a.path + " " + a.body, b.method + " " + b.path + " " + b.body);
      assertEquals(a.at, b.at);
    }
    // the oldest goes first
    assertEquals(Contours.LABELS, back.items().get(0).path);
    // a stranger's file is not read as ours
    assertEquals(0, ContoursQueue.parse("[{\"key\":\"x\",\"method\":\"POST\",\"path\":\"/api/v1/chats/1/read\",\"body\":\"{}\",\"idem\":\"k\",\"at\":1}]").size());
    assertEquals(0, ContoursQueue.parse("not json").size());
    assertEquals(0, ContoursQueue.parse(null).size());
  }

  @Test public void aNewerChangeSurvivesTheOlderOnesAnswer () throws Exception {
    ContoursQueue q = new ContoursQueue();
    q.add(Contours.rename(health(), "Body"), T);
    ContoursQueue.Item sent = q.items().get(0);
    q.add(Contours.rename(health(), "Body and mind"), T + 1);
    q.done(sent);
    assertEquals(1, q.size());
    assertTrue(q.items().get(0).body.contains("Body and mind"));
    q.done(q.items().get(0));
    assertTrue(q.isEmpty());
  }

  @Test public void anAnsweredItemLeavesAtOnceAndAMarkShows () throws Exception {
    ContoursQueue q = new ContoursQueue();
    q.add(Contours.label(item(0), Contours.QUOTE, null), T);
    Contours.Queue shown = q.apply(Contours.parseQueue(ContoursTest.QUEUE));
    assertEquals(3, shown.items.size());
    assertTrue(shown.items.get(0).quote.on);
    q.add(Contours.label(item(2), Contours.MOVE, "ct_b"), T + 1);
    q.add(Contours.label(item(1), Contours.ALSO, "ct_b"), T + 2);
    shown = q.apply(Contours.parseQueue(ContoursTest.QUEUE));
    assertEquals(1, shown.items.size());
    assertEquals("edge:1", shown.items.get(0).ref);
    q.add(Contours.label(item(0), Contours.UNQUOTE, null), T + 3);
    assertFalse(q.apply(Contours.parseQueue(ContoursTest.QUEUE)).items.get(0).quote.on);
  }

  @Test public void aRenameAndASwitchShowAtOnce () throws Exception {
    ContoursQueue q = new ContoursQueue();
    q.add(Contours.rename(health(), "Body"), T);
    q.add(Contours.flag(health(), Contours.QUOTABLE_OK, true), T + 1);
    q.add(Contours.flag(health(), Contours.NEVER_OUT, false), T + 2);
    Contours.Contour c = q.apply(Contours.parsePage(ContoursTest.page("ready"))).contour("ct_hq4mzk2a");
    assertEquals("Body", c.name);
    assertTrue(c.quotable());
    assertFalse(c.flag(Contours.NEVER_OUT).on);
  }

  @Test public void aConfirmedFloorShowsAtOnce () throws Exception {
    String json = "{\"title\":\"t\",\"text\":\"t\",\"words\":{},\"sources\":[{\"id\":\"groups\",\"label\":\"Telegram groups\",\"items\":1,\"others\":true,"
      + "\"floor\":[],\"suggested\":[\"ct_a\"],\"reason\":\"r\",\"confirmed\":false,\"line\":\"l\"}],\"contours\":[{\"id\":\"ct_a\",\"name\":\"Home\"}]}";
    ContoursQueue q = new ContoursQueue();
    q.add(Contours.floor("groups", Collections.emptyList()), T);
    Contours.FloorSource s = q.apply(Contours.parseFloors(json)).source("groups");
    assertTrue(s.confirmed);
    assertTrue(s.picked().isEmpty());
  }

  @Test public void statementsShowAtOnce () throws Exception {
    String json = "{\"title\":\"T\",\"text\":\"t\",\"empty\":\"e\",\"words\":{},\"contours\":[{\"id\":\"ct_a\",\"name\":\"Work\"},{\"id\":\"ct_b\",\"name\":\"Tastes\"}],"
      + "\"statements\":[{\"id\":\"st_1\",\"text\":\"I design apps.\",\"contours\":[\"ct_a\"],\"line\":\"Work\",\"updated\":1},"
      + "{\"id\":\"st_2\",\"text\":\"I like tea.\",\"contours\":[\"ct_b\"],\"line\":\"Tastes\",\"updated\":1}]}";
    ContoursQueue q = new ContoursQueue();
    q.add(Contours.addStatement("I run.", Arrays.asList("ct_a", "ct_b")), T);
    q.add(Contours.editStatement("st_1", null, Collections.singletonList("ct_b")), T + 1);
    q.add(Contours.deleteStatement("st_2"), T + 2);
    Contours.Statements s = q.apply(Contours.parseStatements(json));
    List<String> texts = new java.util.ArrayList<>();
    for (Contours.Statement x : s.statements) texts.add(x.text + "|" + x.line + "|" + x.waiting);
    assertEquals(Arrays.asList("I design apps.|Tastes|true", "I run.|Work, Tastes|true"), texts);
  }

  @Test public void whichFailuresWait () {
    assertTrue(ContoursQueue.unreachable(0, "Network error: Failed to connect"));
    assertTrue(ContoursQueue.unreachable(503, null));
    assertTrue(ContoursQueue.unreachable(504, null));
    assertTrue(ContoursQueue.unreachable(408, null));
    assertTrue(ContoursQueue.unreachable(409, "{\"error\":\"idempotency_in_progress\"}"));
    // a refusal is final: a stale version, a statement naming someone, a bad name
    assertFalse(ContoursQueue.unreachable(409, "{\"error\":\"This contour changed.\",\"contour\":{}}"));
    assertFalse(ContoursQueue.unreachable(400, "{\"error\":\"It names someone else.\",\"code\":\"names_someone\"}"));
    assertFalse(ContoursQueue.unreachable(404, null));
  }
}
