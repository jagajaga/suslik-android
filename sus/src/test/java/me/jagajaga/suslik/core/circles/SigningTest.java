/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * "The app signs only what it shows" (docs/CIRCLES.md §8.2): every part of a change has its line, made from the change
 * itself; a change with a part no line shows, of a kind its button does not sign, or granting under a name nobody signed,
 * is refused; and what only takes something away is never refused for a missing name.
 */
// feature: asks.decide, circles.edit, circles.stop_all
public class SigningTest {
  static final String TRAVEL = "ct_tr6vp4jc", FAMILY = "ct_fa2lk6xe", WORKS = "ct_wb5tq2ny", TASTES = "ct_ts3gu7ko";
  CircleLog log;

  @Before public void world () throws Exception {
    log = AppSigningVectorsTest.world();
  }

  static List<String> texts (Signing.Approved a) {
    return a.lines.stream().map(Signing.Line::text).collect(Collectors.toList());
  }

  interface Make {
    Object make () throws Exception;
  }

  static void refused (String code, String why, Make make) {
    try {
      Object a = make.make();
      fail(why + " was signed as " + (a instanceof Signing.Approved ? texts((Signing.Approved) a) : a));
    } catch (Signing.Refused e) {
      assertEquals(why + ": " + e.getMessage(), code, e.code);
    } catch (Exception e) {
      throw new AssertionError(why, e);
    }
  }

  static Map<String, Object> with (Map<String, Object> leaf, String key, Object value) {
    Map<String, Object> l = new LinkedHashMap<>(leaf), b = new LinkedHashMap<>(Dcbor.map(leaf.get("body"), "body"));
    b.put(key, value);
    l.put("body", b);
    return l;
  }

  static Map<String, String> intents (String... kv) {
    Map<String, String> m = new LinkedHashMap<>();
    for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
    return m;
  }

  // ------------------------------------------------------------------------------------------ policies and presets

  @Test public void everyPartOfAPolicyHasItsLine () {
    Map<String, Object> leaf = Circles.policy(log, DemoCircles.CLOSE, Arrays.asList(TRAVEL, WORKS), intents("availability", "segments", "whereabouts", "country"), 5, true);
    CircleWords cw = CircleWords.of("en");
    assertEquals(Arrays.asList("Close friends: What they get", cw.intent("availability") + ": " + cw.precision("segments"), cw.intent("whereabouts") + ": " + cw.precision("country"),
      "Travel: Where trips and quotes may come from", "Work: Where trips and quotes may come from", "Days before a trip shows: 5", "Answers with quotes count as ready: On"),
      texts(TestLog.signing(log).change(leaf)));
    // another value, another line: nothing here is said from anywhere but the body
    assertTrue(texts(TestLog.signing(log).change(with(with(leaf, "trip_lead_days", 9L), "quotes_auto", false)))
      .containsAll(Arrays.asList("Days before a trip shows: 9", "Answers with quotes count as ready: Off")));
    assertEquals("a preset's rows are its policy's", texts(TestLog.signing(log).change(leaf)),
      TestLog.signing(log).policyLines(leaf).stream().map(Signing.Line::text).collect(Collectors.toList()));
  }

  @Test public void aPolicyWithAPartNoLineShowsIsRefused () {
    Map<String, Object> leaf = Circles.policy(log, DemoCircles.CLOSE, Collections.singletonList(TRAVEL), intents("availability", "segments"), 3, false);
    refused(Signing.WRONG_CHANGE, "a field this app does not know", () -> TestLog.signing(log).change(with(leaf, "share_location", true)));
    refused(Signing.NO_LINE, "an intent it does not know", () -> TestLog.signing(log).change(with(leaf, "intents", intents("medical", "all"))));
    refused(Signing.NO_LINE, "a precision it does not know", () -> TestLog.signing(log).change(with(leaf, "intents", intents("availability", "minute"))));
    refused(Signing.WRONG_CHANGE, "a contour twice", () -> TestLog.signing(log).change(with(leaf, "contours", Arrays.asList(TRAVEL, TRAVEL))));
    Map<String, Object> short_ = with(leaf, "x", 1L);
    Dcbor.map(short_.get("body"), "body").remove("x");
    Dcbor.map(short_.get("body"), "body").remove("quotes_auto");
    refused(Signing.WRONG_CHANGE, "quotes_auto left out", () -> TestLog.signing(log).change(short_));
    Map<String, String> words = TestLog.words();
    for (String w : new String[] {"on", "policy"}) {
      Map<String, String> less = new HashMap<>(words);
      less.remove(w);
      refused(Signing.NO_WORDS, "without the word " + w, () -> new Signing(log, CircleWords.of("en"), less::get).change(with(leaf, "quotes_auto", true)));
    }
    // the words desk-core dropped (suslik #249) are the app's own: the server's when it still sends them, else the app's
    Map<String, String> older = new HashMap<>(words);
    older.put("tripLeadDays", "Lead days (the server's)");
    assertTrue(texts(new Signing(log, CircleWords.of("en"), older::get).change(leaf)).contains("Lead days (the server's): 3"));
  }

  /** The sheet words desk-core no longer sends (suslik #249): the app's own copy, in en and ru. */
  static final String[] DROPPED = {"whatTheyCanAsk", "whereFrom", "tripLeadDays", "quotesAuto"};

  /** A current server's words in [lang]: desk-core's core_words as vendored, with nothing kept from an older server. */
  static Map<String, String> currentServer (String lang) throws Exception {
    org.json.JSONObject core = DemoCircles.coreWords().getJSONObject(lang);
    Map<String, String> out = new HashMap<>();
    for (String k : core.keySet()) if (core.opt(k) instanceof String) out.put(k, core.getString(k));
    for (String f : new String[] {"never_out", "quotable_ok", "separate_storage", "deleted"}) out.put("contour." + f, "contour " + f);
    return out;
  }

  /**
   * A fresh device on a current server (one that never kept the words suslik #249 dropped) opens each sheet that
   * shows them: a circle's policy, a new circle with its policy, a trip and a quote, in en and ru, each line in the
   * app's own words (review of #79: these refused with no_words).
   */
  @Test public void aFreshDeviceOnACurrentServerOpensTheSheetsOfTheDroppedWords () throws Exception {
    for (String lang : new String[] {"en", "ru"}) {
      Map<String, String> server = currentServer(lang);
      CircleWords cw = CircleWords.of(lang);
      for (String w : DROPPED) {
        assertFalse(lang + ": a current server sends no " + w, server.containsKey(w));
        assertTrue(lang + ": the app has its own " + w, cw.has(w));
      }
      Signing s = new Signing(log, cw, server::get);
      // a circle's policy: where from, lead days, quotes
      List<String> policy = texts(s.change(Circles.policy(log, DemoCircles.CLOSE, Arrays.asList(TRAVEL, WORKS), intents("availability", "segments"), 5, true)));
      assertTrue(lang + " " + policy, policy.contains(log.contourName(TRAVEL) + ": " + cw.get("whereFrom")));
      assertTrue(lang + " " + policy, policy.contains(cw.get("tripLeadDays") + ": 5"));
      assertTrue(lang + " " + policy, policy.contains(cw.get("quotesAuto") + ": " + server.get("on")));
      // a new circle with a policy that lets them ask nothing: what they can ask
      Circles.Named n = Circles.circleName(log, "tc_fresh1te", "Neighbours", false);
      List<String> made = texts(s.change("circle.name", Arrays.asList(n.leaf, Circles.policy(log, "tc_fresh1te", Collections.emptyList(), intents(), 0, false)),
        content(n.hash, n.row), null));
      assertTrue(lang + " " + made, made.contains(cw.get("whatTheyCanAsk") + ": " + cw.precision("none")));
      // a trip and a quote, each from a part
      Map.Entry<String, Map<String, Object>> row = CircleLog.newContent("{\"from\":\"2027-03-04\",\"to\":\"2027-03-09\",\"country\":\"Marvelia\",\"city\":\"Port Ostrin\"}");
      Map<String, Object> trip = Circles.tripConfirm(log, "tr_1", row.getKey(), false);
      Dcbor.map(trip.get("body"), "body").put("contours", new java.util.ArrayList<Object>(Collections.singletonList(TRAVEL)));
      List<String> trips = texts(s.change("trip.confirm", Collections.singletonList(trip), content(row.getKey(), row.getValue()), null));
      assertTrue(lang + " " + trips, trips.contains(log.contourName(TRAVEL) + ": " + cw.get("whereFrom")));
      String text = "Alex likes Ilse Varnholm.";
      List<String> quote = texts(s.change("quote.mark", Collections.singletonList(Circles.quoteMark(log, "edge:1", text, Collections.singletonList(FAMILY),
        Collections.singletonList(DemoCircles.CLOSE), Collections.emptyList())), null, new Signing.Beside().text(text)));
      assertTrue(lang + " " + quote, quote.contains(log.contourName(FAMILY) + ": " + cw.get("whereFrom")));
    }
    assertEquals("Откуда могут быть поездки и цитаты", CircleWords.of("ru").get("whereFrom"));
  }

  /** A contour nobody signed a name for: in a policy only while that policy lets nobody learn more, field by field. */
  @Test public void anUnsignedContourIsOnlyEverTakenAway () throws Exception {
    refused(Signing.UNSIGNED_NAME, "granting it", () -> TestLog.signing(log).change(Circles.policy(log, DemoCircles.CLOSE, Arrays.asList(TRAVEL, TASTES), intents("availability", "segments"), 3, false)));
    Map<String, String> had = intents("availability", "free_busy_day", "whereabouts", "country");
    TestLog.append(log, Circles.policy(log, DemoCircles.CLOSE, Arrays.asList(TRAVEL, TASTES), had, 3, false));
    Signing s = TestLog.signing(log).contourHints(Collections.singletonMap(TASTES, "Tastes"));
    String mark = CircleWords.of("en").get("card.unverified_name");
    for (Map<String, Object> less : Arrays.asList(
      Circles.policy(log, DemoCircles.CLOSE, Collections.singletonList(TASTES), had, 3, false),
      Circles.policy(log, DemoCircles.CLOSE, Arrays.asList(TRAVEL, TASTES), intents("availability", "free_busy_day"), 3, false),
      Circles.policy(log, DemoCircles.CLOSE, Arrays.asList(TRAVEL, TASTES), had, 1, false))) {
      assertTrue(texts(s.change(less)).toString(), texts(s.change(less)).contains("Tastes · " + mark + ": Where trips and quotes may come from"));
    }
    for (Map<String, Object> more : Arrays.asList(
      Circles.policy(log, DemoCircles.CLOSE, Arrays.asList(TRAVEL, TASTES, FAMILY), had, 3, false),
      Circles.policy(log, DemoCircles.CLOSE, Arrays.asList(TRAVEL, TASTES), intents("availability", "segments", "whereabouts", "country"), 3, false),
      Circles.policy(log, DemoCircles.CLOSE, Arrays.asList(TRAVEL, TASTES), intents("availability", "free_busy_day", "whereabouts", "country", "status", "quotable"), 3, false),
      Circles.policy(log, DemoCircles.CLOSE, Arrays.asList(TRAVEL, TASTES), had, 4, false),
      Circles.policy(log, DemoCircles.CLOSE, Arrays.asList(TRAVEL, TASTES), had, 3, true))) {
      refused(Signing.UNSIGNED_NAME, "a policy that gives more: " + more.get("body"), () -> s.change(more));
    }
    assertFalse(s.contourSigned(TASTES));
    assertTrue(s.contourSigned(TRAVEL));
    // once he signed its name, it is granted under that name and no other
    TestLog.name(log, "contour", TASTES, "What I like");
    assertTrue(texts(TestLog.signing(log).contourHints(Collections.singletonMap(TASTES, "Tastes")).change(
      Circles.policy(log, DemoCircles.CLOSE, Arrays.asList(TRAVEL, TASTES), had, 3, true))).contains("What I like: Where trips and quotes may come from"));
  }

  // ------------------------------------------------------------------------------------------ one button, one kind of change

  @Test public void aButtonSignsItsOwnKindOfChangeOnly () {
    Map<String, Object> policy = Circles.policy(log, DemoCircles.CLOSE, Collections.singletonList(TRAVEL), intents("availability", "segments"), 3, false);
    Map<String, Object> members = Circles.members(log, DemoCircles.CLOSE, Collections.singletonList(DemoCircles.DANA));
    Signing s = TestLog.signing(log);
    refused(Signing.WRONG_CHANGE, "a policy behind Members", () -> s.change("circle.members", Arrays.asList(members, policy), null, null));
    refused(Signing.WRONG_CHANGE, "a policy as a setting", () -> s.change("settings.set", Collections.singletonList(policy), null, null));
    refused(Signing.WRONG_CHANGE, "a kind no button has", () -> s.change(Circles.headsMin(log)));
    refused(Signing.WRONG_CHANGE, "a widening outside its card", () -> s.change(Proto.changeLeaf("release", "policy.widen", "widen:" + DemoCircles.DANA + ":" + TRAVEL, 0,
      DemoCircles.m("person", DemoCircles.DANA, "intent", null, "contour", TRAVEL, "precision", null, "from_ask", "ak_1", "once", false, "void", false))));
    refused(Signing.WRONG_CHANGE, "nothing", () -> s.change("circle.members", Collections.emptyList(), null, null));
    Map<String, Object> decision = new LinkedHashMap<>(members);
    decision.put("t", "decision.page");
    refused(Signing.WRONG_CHANGE, "another type of leaf", () -> s.change("circle.members", Collections.singletonList(decision), null, null));
    Circles.Named person = Circles.personName(log, "pe_new0001", "Nadia Brook");
    refused(Signing.WRONG_CHANGE, "an envelope that does not start with its own change", () -> s.change("person.name",
      Arrays.asList(Circles.members(log, DemoCircles.CLOSE, Arrays.asList(DemoCircles.DANA, DemoCircles.INES)), person.leaf), content(person.hash, person.row), null));
  }

  static Map<String, Object> content (String hash, Object row) {
    return DemoCircles.m("content", DemoCircles.m(hash, row));
  }

  @Test public void whatRidesBesideAChangeIsItsOwn () {
    Circles.Named person = Circles.personName(log, "pe_new0001", "Nadia Brook");
    Signing s = TestLog.signing(log);
    List<Map<String, Object>> leaves = Collections.singletonList(person.leaf);
    assertEquals(Collections.singletonList("Nadia Brook: Name"), texts(s.change("person.name", leaves, content(person.hash, person.row), null)));
    refused(Signing.UNSIGNED_NAME, "a name that is not here", () -> s.change("person.name", leaves, null, null));
    Map.Entry<String, Map<String, Object>> other = CircleLog.newContent("Someone else");
    refused(Signing.WRONG_CHANGE, "another text under its hash", () -> s.change("person.name", leaves, content(person.hash, other.getValue()), null));
    Map<String, Object> both = content(person.hash, person.row);
    Dcbor.map(both.get("content"), "content").put(other.getKey(), other.getValue());
    refused(Signing.NO_LINE, "a text nothing names", () -> s.change("person.name", leaves, both, null));
    Map<String, Object> more = content(person.hash, person.row);
    more.put("note", "x");
    refused(Signing.NO_LINE, "a field beside the content", () -> s.change("person.name", leaves, more, null));
  }

  // ------------------------------------------------------------------------------------------ people, devices, contours

  @Test public void whoComesAndWhoLeavesIsSaid () throws Exception {
    assertEquals(Arrays.asList("Close friends: Members", "Ines Ortega: Members", "Tomas Vell: Members", "Dana Kirsch: Take out of this circle"),
      texts(TestLog.signing(log).change(Circles.members(log, DemoCircles.CLOSE, Arrays.asList(DemoCircles.INES, DemoCircles.TOMAS)))));
    refused(Signing.UNSIGNED_NAME, "adding someone nobody named", () -> TestLog.signing(log).change(Circles.members(log, DemoCircles.CLOSE, Arrays.asList(DemoCircles.DANA, "pe_nobody"))));
    // leaving is never refused for want of a word
    Map<String, String> less = TestLog.words();
    less.remove("members.takeOut");
    assertEquals(3, new Signing(log, CircleWords.of("en"), less::get).change(Circles.members(log, DemoCircles.CLOSE, Collections.singletonList(DemoCircles.INES))).lines.size());
  }

  @Test public void aContourGetsLooserOnlyUnderItsSignedName () throws Exception {
    Map<String, Object> strict = DemoCircles.m("id", TASTES, "version", 1L, "never_out", true, "quotable_ok", false);
    TestLog.append(log, Circles.contoursSet(log, Collections.singletonList(strict)));
    for (String[] looser : new String[][] {{"never_out", ""}, {"quotable_ok", "on"}}) {
      Map<String, Object> c = new LinkedHashMap<>(strict);
      c.put(looser[0], !looser[1].isEmpty());
      refused(Signing.UNSIGNED_NAME, looser[0], () -> TestLog.signing(log).change(Circles.contoursSet(log, Collections.singletonList(c))));
    }
    Map<String, Object> gone = new LinkedHashMap<>(strict);
    gone.put("deleted", true);
    assertEquals(Collections.singletonList(CircleWords.of("en").get("card.unverified_name") + ": contour never_out, contour deleted"),
      texts(TestLog.signing(log).change(Circles.contoursSet(log, Collections.singletonList(gone)))));
    TestLog.append(log, Circles.contoursSet(log, Collections.singletonList(gone)));
    refused(Signing.UNSIGNED_NAME, "bringing it back", () -> TestLog.signing(log).change(Circles.contoursSet(log, Collections.singletonList(strict))));
  }

  @Test public void takingAwayNeverWaitsForAName () {
    Map<String, String> none = new HashMap<>();
    for (String k : new String[] {"stopAll", "autoSwitch", "removePerson", "undo", "removeDevice"}) none.put(k, k);
    Signing s = new Signing(log, CircleWords.of("en"), none::get);
    AuditKeys.Change removal = AuditKeys.revoke(log, Proto.keyId(DemoCircles.devicePub()), Collections.emptyMap(), DemoCircles.auditSeeds(), Proto.random(32), System.currentTimeMillis());
    for (Map<String, Object> leaf : Arrays.asList(Circles.stopAll(log), Circles.undo(log, "ak_1"), Circles.autoSwitch(log, "tc_gone", "availability", false),
      Circles.revoke(log, "as_gone", null), removal.leaf)) {
      assertFalse((leaf == removal.leaf ? s.change("approver.revoke", Collections.singletonList(leaf), removal.beside, null) : s.change(leaf)).lines.isEmpty());
      assertTrue(leaf.get("op") + " goes both ways", Circles.narrows(Collections.singletonList(leaf)));
    }
    Map<String, String> on = new HashMap<>(none);
    on.put("on", "on");
    refused(Signing.UNSIGNED_NAME, "on, for a circle with no name", () -> new Signing(log, CircleWords.of("en"), on::get).change(Circles.autoSwitch(log, "tc_gone", "availability", true)));
    assertFalse("switching on is no narrowing", Circles.narrows(Collections.singletonList(Circles.autoSwitch(log, DemoCircles.CLOSE, "availability", true))));
    assertFalse("nor is one beside another change", Circles.narrows(Arrays.asList(Circles.stopAll(log), Circles.setting(log, "quiet", DemoCircles.m("from", "22:00", "to", "07:00")))));
  }

  @Test public void aStopStops () {
    for (Map<String, Object> body : Arrays.asList(DemoCircles.m("on", false), DemoCircles.m("on", true, "until", 1L), DemoCircles.m())) {
      Map<String, Object> leaf = new HashMap<>(Circles.stopAll(log));
      leaf.put("body", body);
      refused(Signing.WRONG_CHANGE, body.toString(), () -> TestLog.signing(log).change(leaf));
    }
  }

  @Test public void aQuoteIsMarkedByItsOwnText () {
    String text = "Alex likes Ilse Varnholm.";
    Map<String, Object> leaf = Circles.quoteMark(log, "edge:1", text, Collections.singletonList(FAMILY), Collections.singletonList(DemoCircles.CLOSE), Collections.singletonList(DemoCircles.TOMAS));
    assertEquals(Arrays.asList(text, "Close friends: Circle", "Tomas Vell: People", "Home: Where trips and quotes may come from"),
      texts(TestLog.signing(log).change("quote.mark", Collections.singletonList(leaf), null, new Signing.Beside().text(text))));
    refused(Signing.UNSIGNED_NAME, "another text", () -> TestLog.signing(log).change("quote.mark", Collections.singletonList(leaf), null, new Signing.Beside().text("Alex likes lunch.")));
    Map<String, Object> from = Circles.quoteMark(log, "edge:1", text, Collections.singletonList(TASTES), Collections.singletonList(DemoCircles.CLOSE), Collections.emptyList());
    refused(Signing.UNSIGNED_NAME, "from a contour nobody named", () -> TestLog.signing(log).change("quote.mark", Collections.singletonList(from), null, new Signing.Beside().text(text)));
  }

  @Test public void aTripIsConfirmedOnlyWhenItReads () {
    Map.Entry<String, Map<String, Object>> row = CircleLog.newContent("{\"from\":\"2027-03-04\",\"to\":\"2027-03-09\",\"country\":\"Marvelia\",\"city\":\"Port Ostrin\"}"), blank = CircleLog.newContent("{\"from\":\"2027-03-04\"}");
    Signing s = TestLog.signing(log);
    List<Map<String, Object>> leaf = Collections.singletonList(Circles.tripConfirm(log, "tr_1", row.getKey(), false));
    String line = texts(s.change("trip.confirm", leaf, content(row.getKey(), row.getValue()), null)).get(0).replace(' ', ' ');
    assertEquals("4 Mar 2027 – 9 Mar 2027, Marvelia, Port Ostrin: Confirm", line);
    refused(Signing.NO_LINE, "a trip whose text did not come", () -> s.change("trip.confirm", leaf, null, null));
    refused(Signing.NO_LINE, "a trip without its days", () -> s.change("trip.confirm", Collections.singletonList(Circles.tripConfirm(log, "tr_1", blank.getKey(), false)), content(blank.getKey(), blank.getValue()), null));
    assertEquals("deleting it needs no text", 1, s.change(Circles.tripConfirm(log, "tr_1", blank.getKey(), true)).lines.size());
  }

  /** "Not right?" under a trip Suslik found (suslik#247): its days and country, deleted, and nothing else is signed. */
  @Test public void aFoundTripIsOnlySaidNotRight () {
    String tf = "tf_1f1f1f1f1f1f1f1f1f1f1f1f1f1f1f1f";
    Signing s = TestLog.signing(log);
    Map<String, Object> leaf = Circles.notRight(log, tf, "2027-03-04", "2027-03-09", "PT");
    assertEquals(DemoCircles.m("trip", tf, "sha", null, "contours", Collections.emptyList(), "deleted", true, "from", "2027-03-04", "to", "2027-03-09", "country", "PT"), leaf.get("body"));
    assertEquals(Collections.singletonList("Portugal, 4 Mar 2027 – 9 Mar 2027: Not right: no one is told about this trip"),
      texts(s.change(leaf)).stream().map(t -> t.replace('\u00a0', ' ')).collect(java.util.stream.Collectors.toList()));
    // the card named its city: the sheet names it too, before the country that is signed (review of #65)
    assertEquals(Collections.singletonList("Varmond, Portugal, 4 Mar 2027 – 9 Mar 2027: Not right: no one is told about this trip"),
      texts(s.change("trip.confirm", Collections.singletonList(leaf), null, new Signing.Beside().foundTrip(tf, "Varmond"))).stream()
        .map(t -> t.replace('\u00a0', ' ')).collect(java.util.stream.Collectors.toList()));
    for (String[] bad : new String[][] {{"tr_1", "2027-03-04", "2027-03-09", "PT"}, {tf, "2027-03-09", "2027-03-04", "PT"}, {tf, "4 Mar", "2027-03-09", "PT"}, {tf, "2027-03-04", "2027-03-09", "Portugal"}}) {
      try {
        Circles.notRight(log, bad[0], bad[1], bad[2], bad[3]);
        fail(Arrays.toString(bad));
      } catch (ProtoException expected) {
        // not a found trip, or not its days and country
      }
    }
    Map<String, Object> body = DemoCircles.m("trip", tf, "sha", null, "contours", Collections.emptyList(), "deleted", true, "from", "2027-03-04", "to", "2027-03-09", "country", "PT");
    Object[][] wrong = {{"deleted", false}, {"contours", Collections.singletonList("ct_x")}, {"sha", "ab".repeat(32)}};
    for (Object[] w : wrong) {
      Map<String, Object> b = new java.util.LinkedHashMap<>(body);
      b.put((String) w[0], w[1]);
      refused(Signing.WRONG_CHANGE, "a found trip " + w[0], () -> s.change(Circles.change(log, "release", "trip.confirm", "trip:" + tf, b)));
    }
    Map<String, Object> mine = new java.util.LinkedHashMap<>(body);
    mine.put("trip", "tr_1");
    refused(Signing.WRONG_CHANGE, "one of his own trips", () -> s.change(Circles.change(log, "release", "trip.confirm", "trip:tr_1", mine)));
  }

  @Test public void aCalendarIsClassedOnlyUnderAVerifiedQuestionsName () {
    Map<String, Object> leaf = Circles.change(log, "changes", "calendar.classify", "calendar:" + DemoCircles.ROWING, DemoCircles.m("calendar", DemoCircles.ROWING, "class", "not_mine"));
    refused(Signing.UNSIGNED_NAME, "a calendar only the server named", () -> TestLog.signing(log).change(leaf));
    assertEquals(Collections.singletonList("Rowing club: Not mine"), texts(TestLog.signing(log).change("calendar.classify", Collections.singletonList(leaf), null, new Signing.Beside().calendar(DemoCircles.ROWING, "Rowing club"))));
    Map<String, Object> other = new LinkedHashMap<>(leaf);
    other.put("obj", "calendar:" + DemoCircles.HOME);
    refused(Signing.WRONG_CHANGE, "another calendar's object", () -> TestLog.signing(log).change("calendar.classify", Collections.singletonList(other), null, new Signing.Beside().calendar(DemoCircles.ROWING, "Rowing club")));
  }

  // ------------------------------------------------------------------------------------------ decisions

  static AskCard card (String ask) throws Exception {
    for (AskCard c : DemoCircles.verifiedCards(new java.text.SimpleDateFormat("yyyy-MM-dd").format(new java.util.Date()))) if (c.ask().equals(ask)) return c;
    throw new AssertionError(ask);
  }

  @Test public void aBatchShowsEveryTextAndPreviewItSigns () throws Exception {
    // two cards from confirmed phones (Ines' is not: nothing is signed for it, ConfirmNumberTest)
    List<AskCard> cs = Arrays.asList(card("ak_DANAAVAIL00000001"), card("ak_TOMASWHERE000002"));
    Signing.Approved a = TestLog.signing(log).decisions(cs, Arrays.asList(new AskCard.Send(), new AskCard.Send()));
    List<String> signed = new ArrayList<>(), shown = new ArrayList<>();
    for (Map<String, Object> l : a.leaves) if ("decision.sender".equals(l.get("t"))) signed.addAll(Arrays.asList((String) l.get("body_sha256"), (String) l.get("preview_sha256")));
    for (Signing.Line l : a.lines) shown.add(AskCard.bodySha(l.title));
    assertEquals(4, signed.size());
    assertTrue("a text that is signed and not shown", shown.containsAll(signed));
    for (AskCard c : cs) assertTrue(a.text(), a.text().contains(log.personName(c.person()) + " will see this"));
  }

  @Test public void partsAndAPoliteNoShowTheirOwnTexts () throws Exception {
    Map<String, Object> p0 = DemoCircles.m("n", 0L, "intent", "availability", "status", "draft"), p1 = DemoCircles.m("n", 1L, "intent", "whereabouts", "status", "held");
    AskCard whole = card("ak_DANAAVAIL00000001");
    Map<String, Object> obj = new LinkedHashMap<>(whole.card);
    obj.put("parts", Arrays.asList(p0, p1));
    AskCard c = TestLog.card(obj);
    c.deviceConfirmed = true;   // Dana's phone, as verify finds it (nothing is signed for a phone not confirmed)
    c.item.put("partial", DemoCircles.m("parts", Collections.singletonList(DemoCircles.m("n", 0L)), "text", "Free on Tuesday.", "preview", "You are free on Tuesday."));
    c.item.put("refusal", DemoCircles.m("text", "Alex can't answer this one.", "preview", "You can't answer this one."));
    AskCard.Send parts = c.partial();
    Signing.Approved a = TestLog.signing(log).decision(c, parts);
    assertEquals(Arrays.asList("Free on Tuesday. · Dana Kirsch will see this", "You are free on Tuesday. · In your language", CircleWords.of("en").intent("whereabouts") + ": Left out"), texts(a));
    // the parts ride exactly as desk-core listed them, never wrapped again
    assertEquals(Collections.singletonList(DemoCircles.m("n", 0L)), a.leaves.get(1).get("parts"));
    assertEquals(Arrays.asList("Alex can't answer this one. · Dana Kirsch will see this", "You can't answer this one. · In your language", CircleWords.of("en").intent("whereabouts") + ": Left out"),
      texts(TestLog.signing(log).decision(c, c.refusal())));
    c.item.put("partial", DemoCircles.m("parts", Collections.singletonList(DemoCircles.m("n", 0L, "quotes", true)), "text", "x"));
    assertEquals("a part field it does not know", null, c.partial());
    AskCard.Send unknown = new AskCard.Send();
    unknown.parts = new ArrayList<>(Collections.singletonList(DemoCircles.m("n", 7L)));
    try {
      TestLog.signing(log).decision(c, unknown);
      fail("a part the card does not have");
    } catch (ProtoException expected) { /* refused */ }
  }

  @Test public void aWideningIsForThisAnswerAlone () throws Exception {
    AskCard c = card("ak_DANAPLANS0000003");
    AskCard.Send s = new AskCard.Send();
    s.kind = "owner";
    s.ownerText = "Busy on Saturday.";
    s.check = "c0";
    // nothing is remembered for them any more (suslik#250): a widening not for this answer alone is never signed
    s.widenLeaf = c.widenLeaf(log, false);
    try {
      TestLog.signing(log).decision(c, s);
      fail("a Remember was signed");
    } catch (Signing.Refused expected) {
      assertEquals(Signing.NO_LINE, expected.code);
    }
    CircleWords cw = CircleWords.of("en");
    // at this detail once: it says it is for this answer only, never that it is remembered
    s.widenLeaf = c.widenLeaf(log, true);
    List<String> lines = texts(TestLog.signing(log).decision(c, s));
    Map<String, Object> b = Dcbor.map(s.widenLeaf.get("body"), "body");
    assertEquals(true, b.get("once"));
    assertEquals(cw.get("widen.once", "intent", cw.intent((String) b.get("intent")), "precision", cw.precision((String) b.get("precision"))), lines.get(lines.size() - 1));
    // a contour: under its signed name or not at all
    Map<String, Object> from = DemoCircles.m("person", DemoCircles.DANA, "intent", null, "contour", TRAVEL, "precision", null, "from_ask", c.ask(), "once", true, "void", false);
    s.widenLeaf = Proto.changeLeaf("release", "policy.widen", "widen:" + DemoCircles.DANA + ":" + TRAVEL, 0, from);
    lines = texts(TestLog.signing(log).decision(c, s));
    assertTrue(lines.toString(), lines.get(lines.size() - 1).contains("Travel") && lines.get(lines.size() - 1).contains("Dana Kirsch"));
    Map<String, Object> unnamed = new LinkedHashMap<>(from);
    unnamed.put("contour", TASTES);
    s.widenLeaf = Proto.changeLeaf("release", "policy.widen", "widen:" + DemoCircles.DANA + ":" + TASTES, 0, unnamed);
    refused(Signing.UNSIGNED_NAME, "a contour nobody named", () -> TestLog.signing(log).decision(c, s));
    s.widenLeaf = null;
    s.substituteLeaf = Circles.stopAll(log);
    refused(Signing.NO_LINE, "a change no line shows", () -> TestLog.signing(log).decision(c, s));
  }

  @Test public void aTextThatDoesNotReadAsItIsIsRefused () throws Exception {
    AskCard c = card("ak_DANAAVAIL00000001");
    for (String text : new String[] {"Free on ‮yadseuT‬.", "Free\u0007.", "​", ""}) for (boolean preview : new boolean[] {false, true}) {
      if (preview && AskText.line(text).isEmpty()) continue;   // no preview: there is none to show
      AskCard.Send s = new AskCard.Send();
      s.text = preview ? "Free on Tuesday." : text;
      s.preview = preview ? text : "You are free on Tuesday.";
      refused(Signing.NO_LINE, "\"" + text + "\"", () -> TestLog.signing(log).decision(c, s));
    }
  }

  @Test public void aTextToCheckIsTheOneOnScreen () {
    Map<String, Object> extra = DemoCircles.m("text", "See you on Friday.", "lang", "en");
    Map<String, Object> leaf = DemoCircles.m("t", "text", "salt", Proto.salt(), "sha256", AskCard.bodySha("See you on Friday."));
    assertEquals(Collections.singletonList("See you on Friday."), texts(TestLog.signing(log).text("draft.check", leaf, extra)));
    refused(Signing.WRONG_CHANGE, "another text", () -> TestLog.signing(log).text("draft.check", leaf, DemoCircles.m("text", "See you on Monday.", "lang", "en")));
    refused(Signing.WRONG_CHANGE, "another operation", () -> TestLog.signing(log).text("stop.all", leaf, extra));
  }

  // ------------------------------------------------------------------------------------------ digest answers

  @Test public void aButtonIsWordedByWhatItSigns () throws Exception {
    Map<String, Object> body = DemoCircles.m("calendar", DemoCircles.ROWING, "class", "not_mine");
    Map<String, Object> q = DemoCircles.m("v", 1L, "kind", "calendar", "text", "Is this your calendar?", "detail", "", "name", "Rowing club", "answers",
      Collections.singletonList(DemoCircles.m("id", "mine", "label", "Mine", "change", DemoCircles.m("chain", "changes", "op", "calendar.classify", "obj", "calendar:" + DemoCircles.ROWING, "body", body))));
    Digest.Question read = Digest.read(DemoCircles.m("by", "day-signer", "obj", DemoCircles.m("id", "dq", "kind", "calendar", "seq", 1L)), q);
    assertEquals("the question's own label says Mine", "Not mine", Signing.answerLabel(read.answers.get(0), TestLog.words()::get));
    assertEquals(Collections.singletonList("Rowing club: Not mine"), texts(TestLog.signing(log).answer(read, read.answers.get(0))));
    Digest.Question again = Digest.read(DemoCircles.m("by", "day-signer", "obj", DemoCircles.m("id", "dq", "kind", "calendar", "seq", 1L)), q);
    refused(Signing.WRONG_CHANGE, "an answer of another question", () -> TestLog.signing(log).answer(read, again.answers.get(0)));
  }

  // ------------------------------------------------------------------------------------------ signing again, and who may make one

  @Test public void aDecisionSignedAgainIsTheSameOneAtTheNewHeads () throws Exception {
    AskCard c = card("ak_DANAAVAIL00000001");
    Signing.Approved a = TestLog.signing(log).decision(c, new AskCard.Send());
    TestLog.append(log, Circles.change(log, "approvers", "approver.add", "approver:" + Proto.keyId(DemoCircles.pub("other")),
      DemoCircles.m("key", Proto.keyId(DemoCircles.pub("other")), "pub", DemoCircles.pub("other"), "kind", "hardware", "agree_sha256", Proto.hex(Proto.sha256(Proto.ascii("agree"))), "wraps_sha256", Proto.hex(Proto.sha256(Proto.ascii("wraps"))))));
    Signing.Approved b = Signing.again(a, log);
    assertEquals(a.text(), b.text());
    assertEquals(log.heads().get("approvers"), b.leaves.get(0).get("heads_approvers"));
    assertFalse(b.leaves.get(0).get("heads_approvers").equals(a.leaves.get(0).get("heads_approvers")));
    assertEquals("the sender's leaf names the new page leaf", Proto.hex(Proto.leafHash(b.leaves.get(0))), b.leaves.get(1).get("page_leaf"));
    for (String k : new String[] {"body_sha256", "preview_sha256", "to", "card_sha256", "kind"}) assertEquals(a.leaves.get(1).get(k), b.leaves.get(1).get(k));
  }

  @Test public void aQueuedChangeIsSignedAgainOnlyAtHeadsThisPhoneKnows () {
    Map<String, Object> leaf = Circles.setting(log, "quiet", DemoCircles.m("from", "22:00", "to", "07:00"));
    Proto.Prepared p = Circles.prepare(log, "settings.set", Proto.hx(Proto.ascii("a key")).substring(0, 32), 1, Collections.singletonList(leaf));
    Circles.Write w = new Circles.Write("POST", Circles.CHANGES, Circles.body(p.signed(new byte[64]), null), "", "Quiet hours: 22:00–07:00");
    refused("heads", "one the server named no heads for", () -> Signing.again(w, log));
    assertEquals("Quiet hours: 22:00–07:00", Signing.again(w.needsResign(log.heads()), log).text());
    for (String chain : Proto.CHAINS) {
      Map<String, String> other = new LinkedHashMap<>(log.heads());
      other.put(chain, Proto.hx(Proto.ascii("another history")));
      refused("heads", "an unknown head of " + chain, () -> Signing.again(w.needsResign(other), log));
    }
    Map<String, String> three = new LinkedHashMap<>(log.heads());
    three.remove("release");
    refused("heads", "three heads", () -> Signing.again(w.needsResign(three), log));
    Circles.Write silent = new Circles.Write("POST", Circles.CHANGES, w.body, "", "");
    refused(Signing.NO_LINE, "one that does not say what it does", () -> Signing.again(silent.needsResign(log.heads()), log));
  }

  private static Circles.Write queued (CircleLog log, Map<String, Object> leaf, String shown) {
    Proto.Prepared p = Circles.prepare(log, (String) leaf.get("op"), Proto.keyId(DemoCircles.devicePub()), log.maxCounter(Proto.keyId(DemoCircles.devicePub())) + 1, Collections.singletonList(leaf));
    return new Circles.Write("POST", Circles.CHANGES, Circles.body(p.signed(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), p.message))), null), "", shown);
  }

  private static me.jagajaga.suslik.core.GatewayError send (Circles.Write w) {
    Object a = DemoCircles.answer(w.method, w.path, w.body);
    if (a instanceof String) return null;
    me.jagajaga.suslik.core.SusException e = (me.jagajaga.suslik.core.SusException) a;
    return me.jagajaga.suslik.core.GatewayError.of(e.code, me.jagajaga.suslik.core.GatewayError.wire(e));
  }

  /**
   * The real order of it: an "on" whose answer was lost, then the "off", signed at the version the log had. The server
   * refuses the "off" as `stale`; signed again at the version the replayed log has, it is taken, and it is off.
   */
  @Test public void anOffTheServerCallsStaleIsSignedAtTheNewVersion () throws Exception {
    CircleLog phone = new CircleLog(log.pinned);
    phone.merge(AsksFlowTest.get(Circles.LOGS));
    Circles.Write on = queued(phone, Circles.autoSwitch(phone, DemoCircles.CLOSE, "availability", true), "on");
    Circles.Write off = queued(phone, Circles.autoSwitch(phone, DemoCircles.CLOSE, "availability", false), "When I'm free: off");
    assertNull("taken, and the answer lost", send(on));
    // a higher counter than the "on" had, as the app's own counter gives
    off = recounted(phone, off);
    me.jagajaga.suslik.core.GatewayError e = send(off);
    assertTrue(e + "", off.retriesStale(e));
    Circles.Write w = off.needsVersion();
    refused("stale", "the log is not read again yet: nothing newer", () -> Signing.again(w, phone));
    phone.merge(AsksFlowTest.get(Circles.LOGS));
    assertTrue("on there", phone.autoOn(DemoCircles.CLOSE, "availability"));
    assertTrue("so a circle answers automatically (no Questions intro)", phone.anyAutoOn());
    assertFalse(w.alreadyIn(phone));
    Signing.Approved a = Signing.again(w, phone);
    assertEquals("the same line", "When I'm free: off", a.text());
    assertEquals(1, a.leaves.size());
    assertEquals(phone.version("release", "auto:" + DemoCircles.CLOSE + ":availability"), a.leaves.get(0).get("base_version"));
    Circles.Write again = queued(phone, a.leaves.get(0), a.text());
    assertNull("and it is taken", send(again));
    phone.merge(AsksFlowTest.get(Circles.LOGS));
    assertFalse(phone.autoOn(DemoCircles.CLOSE, "availability"));
    assertFalse("switched off again: no circle answers automatically", phone.anyAutoOn());
    assertTrue("the log has it now: nothing to sign", w.alreadyIn(phone));
    assertFalse("the on is not what the log has", on.alreadyIn(phone));
    assertFalse("nor anything without a log", w.alreadyIn(new CircleLog(log.pinned)));
  }

  /** [w]'s leaves signed again with a counter past the one just used. */
  private static Circles.Write recounted (CircleLog log, Circles.Write w) {
    String key = Proto.keyId(DemoCircles.devicePub());
    Proto.Prepared p = Circles.prepare(log, Circles.opOf(w.body), key, log.maxCounter(key) + 2, Circles.leavesOf(w.body));
    return new Circles.Write(w.method, w.path, Circles.body(p.signed(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), p.message))), null), w.about, w.shown);
  }

  @Test public void aLineReadsAsOne () {
    assertEquals("Where I am: The city", new Signing.Line("Where I am", "The city").text());
    assertEquals("Alex can't answer this one. · Dana Kirsch will see this", new Signing.Line("Alex can't answer this one.", "Dana Kirsch will see this").text());
    assertEquals("Stop all release", new Signing.Line("Stop all release", "").text());
  }

  @Test public void nothingElseMakesAnApproval () {
    for (java.lang.reflect.Constructor<?> c : Signing.Approved.class.getDeclaredConstructors())
      assertTrue("private", java.lang.reflect.Modifier.isPrivate(c.getModifiers()) || c.isSynthetic());
    refused("no_log", "without a verified log", () -> new Signing(new CircleLog(log.pinned), CircleWords.of("en"), TestLog.words()::get));
  }

  /** Switching "urgent" signs the circle's name again: without a signed name on the phone there is nothing to sign. */
  @Test public void urgentIsNeverSignedUnderAPlaceholder () {
    Save s = Save.urgent(log, DemoCircles.CLOSE, true);
    assertTrue("the name as it is signed now", s.texts.containsValue(log.circleName(DemoCircles.CLOSE)));
    assertEquals(Boolean.TRUE, Dcbor.map(s.leaves.get(0).get("body"), "body").get("urgent"));
    CircleLog bare = new CircleLog(log.pinned);          // the chains are not here yet, so no name is
    assertNull(bare.circleName(DemoCircles.CLOSE));
    assertNull(Save.urgent(bare, DemoCircles.CLOSE, true));
  }

  /**
   * The demo counts versions as desk-core does: a leaf names the stored version plus the envelope's earlier leaves of the
   * same object; a stale first leaf, a gap or a version named twice refuses the whole envelope.
   */
  @Test public void theDemoCountsTheLeavesOfAnEnvelope () throws Exception {
    String obj = "settings:digest";
    long v = log.version("changes", obj);
    for (long[] wrong : new long[][] {{v + 1, v + 2}, {v, v}, {v, v + 2}, {v - 1, v}, {v, v - 1}}) {
      if (wrong[0] < 0 || wrong[1] < 0) continue;
      try {
        TestLog.append(log, times(wrong[0], "08:00"), times(wrong[1], "09:00"));
        fail("taken at versions " + Arrays.toString(wrong) + " over " + v);
      } catch (Chains.ChainException expected) { /* the whole envelope */ }
      log.merge(AsksFlowTest.get(Circles.LOGS));
      assertEquals("nothing of a refused envelope stays", v, log.version("changes", obj));
    }
    TestLog.append(log, times(v, "08:00"), times(v + 1, "09:00"));
    assertEquals(v + 2, log.version("changes", obj));
  }

  private static Map<String, Object> times (long version, String at) {
    return Proto.changeLeaf("changes", "settings.set", "settings:digest", version, DemoCircles.m("key", "digest", "value", DemoCircles.m("times", Collections.singletonList(at))));
  }
}
