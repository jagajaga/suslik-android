/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Settings ▸ Circles against the demo front desk: Stop all release and lifting it, trips (the typed line, confirming
 * the candidate, editing, deleting), and Re-invite everyone (one invite per person who had one, in one envelope).
 */
// feature: circles.stop_all, circles.trips, askers.reinvite, statements.edit, contours.quote
public class CirclesSettingsTest {
  CircleLog log;
  long ctr = 500;

  @Before public void world () throws Exception {
    DemoCircles.setState("ready");
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
  }

  Object post (String path, String op, List<Map<String, Object>> leaves, Map<String, Object> extra) throws Exception {
    Proto.Prepared p = Circles.prepare(log, op, Proto.keyId(DemoCircles.devicePub()), ctr++, leaves);
    Object r = AsksFlowTest.post("POST", path, Circles.body(p.signed(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), p.message))), extra));
    log.merge(AsksFlowTest.get(Circles.LOGS + "?since=" + log.since()));
    return r;
  }

  @Test public void stopAllAndLiftIt () throws Exception {
    assertTrue(post(Circles.CHANGES, "stop.all", Collections.singletonList(Circles.stopAll(log)), null) instanceof String);
    Chains.Record stop = log.state().latest("release", "stop");
    assertEquals("stop.all", stop.op());
    assertTrue(post(Circles.CHANGES, "lift.stop", Circles.liftStops(log, List.of(stop.hash)), null) instanceof String);
    Chains.Record lifted = log.state().latest("release", "stop");
    assertEquals("lift.stop", lifted.op());
    assertEquals(stop.hash, lifted.body().get("stop"));
  }

  /** Two of his devices each stopped everything: lifting one leaves the other, and the page keeps its button. */
  @Test public void everyStopIsLiftedOnItsOwn () throws Exception {
    assertEquals(Collections.emptyList(), log.stops());
    List<String> made = new ArrayList<>();
    for (int i = 0; i < 2; i++) {
      assertTrue(post(Circles.CHANGES, "stop.all", Collections.singletonList(Circles.stopAll(log)), null) instanceof String);
      made.add(log.state().latest("release", "stop").hash);
    }
    assertEquals(made, log.stops());
    assertTrue(post(Circles.CHANGES, "lift.stop", Circles.liftStops(log, List.of(made.get(1))), null) instanceof String);
    assertEquals("lift.stop", log.state().latest("release", "stop").op());
    assertEquals("the first still holds", made.subList(0, 1), log.stops());
    assertTrue(post(Circles.CHANGES, "lift.stop", Circles.liftStops(log, List.of(made.get(0))), null) instanceof String);
    assertEquals(Collections.emptyList(), log.stops());
  }

  /** One tap lifts every stop, also one that only the asker page has: the server refused it, or never recorded it. */
  @Test public void releaseAgainLiftsEveryStop () throws Exception {
    assertNull("nothing holds", Save.liftStops(log, Collections.emptyList()));
    long first = log.version("release", "stop");
    List<String> both = new ArrayList<>();
    for (int i = 0; i < 2; i++) {
      Map<String, Object> l = Circles.stopAll(log);
      both.add(Proto.hex(Proto.leafHash(l)));
      assertTrue(post(Circles.CHANGES, "stop.all", Collections.singletonList(l), null) instanceof String);
    }
    assertEquals("the page has both of them too", log.stops(), log.stops(both));
    String leaf = Proto.hex(Proto.leafHash(Circles.stopAll(log)));   // signed, and never in the log
    List<String> page = List.of(both.get(0), leaf);
    List<String> all = new ArrayList<>(log.stops());
    all.add(leaf);
    assertEquals(all, log.stops(page));
    for (String l : List.of(both.get(0), both.get(1), leaf)) assertFalse(log.lifted(l));
    Save s = Save.liftStops(log, page);
    assertEquals("one path, one envelope", Circles.CHANGES, s.path);
    for (int i = 0; i < 3; i++) {
      assertEquals(first + 2 + i, s.leaves.get(i).get("base_version"));
      assertEquals(DemoCircles.m("stop", all.get(i)), s.leaves.get(i).get("body"));
    }
    Signing.Approved a = TestLog.signing(log).change("lift.stop", s.leaves, s.extra(), new Signing.Beside().stops(page));
    assertEquals("one thing he does, however many stops", TestLog.words().get("liftStop"), a.text());
    assertTrue(post(s.path, a.op, a.leaves, null) instanceof String);
    assertEquals(Collections.emptyList(), log.stops(page));
    for (String l : List.of(both.get(0), both.get(1), leaf)) assertTrue("by its record and by its leaf", log.lifted(l));
    Map<String, Object> next = Circles.stopAll(log);
    assertTrue(post(Circles.CHANGES, "stop.all", Collections.singletonList(next), null) instanceof String);
    assertFalse("a lift of others is not its", log.lifted(Proto.hex(Proto.leafHash(next))));
    Outbox box = new OutboxTest.Phone().open();
    Map<String, Object> signed = DemoCircles.m("env", DemoCircles.m("op", "stop.all"), "leaves", List.of(DemoCircles.m("leaf", next, "index", 0L, "path", List.of())), "sig", "c2ln");
    box.add(new Circles.Write("POST", Circles.CHANGES, Circles.body(signed, null), "stop", "Stop all release"));
    assertEquals(1, box.rows(log).size());
    assertTrue(post(Circles.CHANGES, "lift.stop", Circles.liftStops(log, log.stops()), null) instanceof String);
    assertEquals("lifted: it says nothing more", 0, box.rows(log).size());
    assertNull(Save.liftStops(log, page));
  }

  /** No reader applies a change signed in a batch of decisions: there it stops nothing, and lifts nothing. */
  @Test public void aStopInABatchOfDecisionsIsNone () throws Exception {
    Map<String, Object> in = Circles.stopAll(log);
    TestLog.appendAs(log, Circles.DECIDE, null, in);
    String leaf = Proto.hex(Proto.leafHash(in));
    assertEquals(Collections.emptyList(), log.stops());
    assertEquals("the page has it", List.of(leaf), log.stops(List.of(leaf)));
    TestLog.append(log, Circles.stopAll(log));
    List<String> held = log.stops();
    assertEquals(1, held.size());
    TestLog.appendAs(log, Circles.DECIDE, null, Circles.liftStops(log, held).get(0));
    assertEquals(held, log.stops());
    assertFalse(log.lifted(held.get(0)));
  }

  /** The asker page takes the hash of any narrowing in a lift: one that is no stop would let a removed device back in. */
  @Test public void aLiftNamesOnlyStops () throws Exception {
    String other = Proto.hex(Proto.leafHash(Proto.changeLeaf("approvers", "approver.revoke", "approver:x", 1, DemoCircles.m("key", "x"))));
    for (List<String> bad : List.of(List.of(other), List.of(Proto.hex(Proto.leafHash(Circles.stopAll(log)))))) {
      try {
        TestLog.signing(log).change("lift.stop", Circles.liftStops(log, bad), null, new Signing.Beside().stops(List.of(Proto.hex(Proto.leafHash(Circles.stopAll(log))))));
        fail("a lift of what is no stop was signed");
      } catch (Signing.Refused e) {
        assertEquals(Signing.WRONG_CHANGE, e.code);
      }
    }
  }

  /**
   * Circles settings (design 16): the daily summary's times and the quiet hours as the time pickers set them, quiet
   * hours turned off, and Pause all answers and Resume answers: what he signs says what the page said, and the settings
   * answer has what he signed.
   */
  @Test public void theSettingsHeSignsSayWhatThePageSaid () throws Exception {
    Map<String, Object> summary = Circles.setting(log, "digest", DemoCircles.m("times", SettingsTimes.with(List.of("09:00", "19:00"), "09:00", SettingsTimes.wire(8, 30))));
    Signing.Approved a = TestLog.signing(log).change("settings.set", List.of(summary), null, null);
    assertEquals("Daily summary: 08:30, 19:00", a.text());
    assertTrue(post(Circles.CHANGES, "settings.set", List.of(summary), null) instanceof String);
    assertEquals(List.of("08:30", "19:00"), SettingsTimes.summary(AsksFlowTest.get(Circles.SETTINGS).getJSONObject("digest")));

    Map<String, Object> quiet = Circles.setting(log, "quiet", DemoCircles.m("from", SettingsTimes.wire(23, 0), "to", SettingsTimes.wire(7, 0)));
    assertEquals("Quiet hours: 23:00–07:00", TestLog.signing(log).change("settings.set", List.of(quiet), null, null).text());
    assertTrue(post(Circles.CHANGES, "settings.set", List.of(quiet), null) instanceof String);
    assertEquals(List.of("23:00", "07:00"), List.of(SettingsTimes.quiet(AsksFlowTest.get(Circles.SETTINGS).getJSONObject("quiet"))));

    Map<String, Object> off = Circles.setting(log, "quiet", null);
    assertEquals("Quiet hours: Off: notifications come at any time", TestLog.signing(log).change("settings.set", List.of(off), null, null).text());
    assertTrue(post(Circles.CHANGES, "settings.set", List.of(off), null) instanceof String);
    assertTrue("off", AsksFlowTest.get(Circles.SETTINGS).isNull("quiet"));
    assertNull(SettingsTimes.quiet(AsksFlowTest.get(Circles.SETTINGS).optJSONObject("quiet")));

    Signing.Approved pause = TestLog.signing(log).change("stop.all", List.of(Circles.stopAll(log)), null, null);
    assertEquals("Pause all answers: No answer goes out until you choose “Resume answers”.", pause.text());
    assertTrue(post(Circles.CHANGES, "stop.all", pause.leaves, null) instanceof String);
    Signing.Approved resume = TestLog.signing(log).change("lift.stop", Circles.liftStops(log, log.stops()), null, new Signing.Beside().stops(log.stops()));
    assertEquals("Resume answers", resume.text());
    // a server without its word for it takes no such change: nothing is signed
    try {
      new Signing(log, CircleWords.of("en"), k -> "stopAll".equals(k) ? null : TestLog.words().get(k)).change("stop.all", List.of(Circles.stopAll(log)), null, null);
      fail("signed with no word from the server");
    } catch (Signing.Refused e) {
      assertEquals(Signing.NO_WORDS, e.code);
    }
    // the app's own "Daily summary" only while the server has its word for the summary times
    try {
      new Signing(log, CircleWords.of("en"), k -> "digestTimes".equals(k) ? null : TestLog.words().get(k)).change("settings.set", List.of(summary), null, null);
      fail("signed the summary times with no word from the server");
    } catch (Signing.Refused e) {
      assertEquals(Signing.NO_WORDS, e.code);
    }
  }

  /**
   * Circles are independent sets (suslik#265): a person may be on several lists, each list is signed whole, and their
   * page puts them in exactly the circles ticked there, each list that changes once.
   */
  @Test public void aPersonMayBeInSeveralCircles () throws Exception {
    assertEquals(java.util.Arrays.asList(DemoCircles.CLOSE, DemoCircles.WORK), log.circlesOf(DemoCircles.INES));
    assertNull("in two: no one circle", log.circleOf(DemoCircles.INES));
    assertEquals(Collections.singletonMap(DemoCircles.INES, List.of(DemoCircles.WORK)), Save.alsoIn(log, DemoCircles.CLOSE, log.members(DemoCircles.CLOSE)));
    List<String> all = new ArrayList<>(log.members(DemoCircles.CLOSE));
    all.add(DemoCircles.TOMAS);
    assertTrue("Tomas of Work may join Close friends too",
      Dcbor.list(Dcbor.map(Save.members(log, DemoCircles.CLOSE, all).leaves.get(0).get("body"), "body").get("people"), "people").contains(DemoCircles.TOMAS));
    Save both = Save.personCircles(log, DemoCircles.TOMAS, List.of(DemoCircles.CLOSE, DemoCircles.WORK));
    assertEquals("only the list he joins changes", List.of("circle:" + DemoCircles.CLOSE), List.of(circleOf(both, 0)));
    Save out = Save.personCircles(log, DemoCircles.INES, List.of(DemoCircles.WORK));
    assertEquals(1, out.leaves.size());
    assertFalse("out of Close friends", Dcbor.list(Dcbor.map(out.leaves.get(0).get("body"), "body").get("people"), "people").contains(DemoCircles.INES));
    assertNull("as they are: nothing to sign", Save.personCircles(log, DemoCircles.INES, List.of(DemoCircles.CLOSE, DemoCircles.WORK)));
    try {
      Save.place(log, DemoCircles.INES, List.of(DemoCircles.WORK));
      org.junit.Assert.fail("placed someone who is in a circle");
    } catch (IllegalArgumentException expected) {
      // their page changes their circles (the place route takes only someone in none)
    }
  }

  private static String circleOf (Save s, int i) throws Exception {
    return "circle:" + Dcbor.map(s.leaves.get(i).get("body"), "body").get("circle");
  }

  /** A preset on a server that takes no contour names yet: only what works without trips and quotes is left of it. */
  @Test public void aPresetWithoutContoursFillsInOnlyWhatWorks () throws Exception {
    JSONObject all = new JSONObject("{\"contours\": [], \"intents\": {\"availability\": \"free_busy_day\", \"whereabouts\": \"country\", \"recommendation\": \"quotable\", \"plans\": \"free_busy_travel_day\", \"meeting_request\": \"none\"}, \"trip_lead_days\": 3, \"quotes_auto\": true}");
    JSONObject left = Circles.withoutContours(all);
    assertEquals("{\"availability\":\"free_busy_day\"}", left.getJSONObject("intents").toString());
    assertEquals(false, left.getBoolean("quotes_auto"));
    assertEquals("the server's own stays as it was", 5, all.getJSONObject("intents").length());
    org.junit.Assert.assertNull(Circles.withoutContours(new JSONObject("{\"contours\": [\"ct_a\"], \"intents\": {\"availability\": \"free_busy_day\"}}")));
    org.junit.Assert.assertNull(Circles.withoutContours(new JSONObject("{\"contours\": [], \"intents\": {\"whereabouts\": \"city\"}}")));
  }

  /** The trip page's fields: two days from the date pickers, a country, a city or none. */
  @Test public void aTripIsPickedOnItsPage () throws Exception {
    JSONObject o = new JSONObject(Circles.tripContent("2027-03-04", "2027-03-09", " Marvelia ", " "));
    assertEquals("2027-03-04", o.getString("from"));
    assertEquals("2027-03-09", o.getString("to"));
    assertEquals("Marvelia", o.getString("country"));
    assertTrue(o.isNull("city"));
    assertEquals("Port Ostrin", new JSONObject(Circles.tripContent("2027-03-04", "2027-03-04", "Marvelia", "Port Ostrin")).getString("city"));
    assertNull("ends before it starts", Circles.tripContent("2027-03-09", "2027-03-04", "Marvelia", null));
    assertNull("no country", Circles.tripContent("2027-03-04", "2027-03-09", " ", "Port Ostrin"));
    assertNull("not a day", Circles.tripContent("2027-02-30", "2027-03-09", "Marvelia", null));
    assertNull(Circles.tripContent(null, "2027-03-09", "Marvelia", null));
  }

  @Test public void aTripIsTypedAsOneLine () throws Exception {
    String c = Circles.tripContent("2027-03-04 – 2027-03-09, Marvelia, Port Ostrin");
    JSONObject o = new JSONObject(c);
    assertEquals("2027-03-04", o.getString("from"));
    assertEquals("2027-03-09", o.getString("to"));
    assertEquals("Marvelia", o.getString("country"));
    assertEquals("Port Ostrin", o.getString("city"));
    assertEquals("2027-03-04 – 2027-03-09, Marvelia, Port Ostrin", Circles.tripLine(c));
    assertTrue(new JSONObject(Circles.tripContent("2027-03-04 to 2027-03-09, Marvelia")).isNull("city"));
    assertNull("ends before it starts", Circles.tripContent("2027-03-09 - 2027-03-04, Marvelia"));
    assertNull(Circles.tripContent("next week, Marvelia"));
    assertEquals("", Circles.tripLine("not json"));
  }

  /** His own trip in [state]: one Suslik found (tf_, suslik#247) is not his. */
  static JSONObject trip (JSONArray trips, String state) {
    for (int i = 0; i < trips.length(); i++) {
      JSONObject t = trips.getJSONObject(i);
      if (state.equals(t.getString("state")) && !Circles.foundTrip(t.getString("id"))) return t;
    }
    return null;
  }

  static JSONObject found (JSONArray trips) {
    for (int i = 0; i < trips.length(); i++) if (Circles.foundTrip(trips.getJSONObject(i).getString("id"))) return trips.getJSONObject(i);
    return null;
  }

  /** A trip Suslik found is listed with its days and country and no content; "Not right?" signs his word on it, and it is gone. */
  @Test public void aFoundTripIsSaidNotRight () throws Exception {
    JSONObject t = found(AsksFlowTest.get(Circles.SETTINGS).getJSONArray("trips"));
    assertNotNull(t);
    assertTrue(t.isNull("sha"));
    assertEquals("PT", t.getString("country"));
    assertEquals("Found in your calendar and notes", t.getString("line"));
    assertTrue(post(Circles.CHANGES, "trip.confirm", Collections.singletonList(Circles.notRight(log, t.getString("id"), t.getString("from"), t.getString("to"), t.getString("country"))), null) instanceof String);
    assertNull(found(AsksFlowTest.get(Circles.SETTINGS).getJSONArray("trips")));
    assertNull("not his trip either", trip(AsksFlowTest.get(Circles.SETTINGS).getJSONArray("trips"), "confirmed"));
  }

  @Test public void confirmEditAndDeleteATrip () throws Exception {
    JSONObject cand = trip(AsksFlowTest.get(Circles.SETTINGS).getJSONArray("trips"), "candidate");
    assertNotNull(cand);
    String id = cand.getString("id");
    assertTrue(post(Circles.CHANGES, "trip.confirm", Collections.singletonList(Circles.tripConfirm(log, id, cand.getString("sha"), false)), null) instanceof String);
    JSONObject conf = trip(AsksFlowTest.get(Circles.SETTINGS).getJSONArray("trips"), "confirmed");
    assertEquals(id, conf.getString("id"));
    assertNull(trip(AsksFlowTest.get(Circles.SETTINGS).getJSONArray("trips"), "candidate"));
    // edited: a new content row, its hash in the leaf, the row in `content`
    String text = Circles.tripContent("2027-05-01 – 2027-05-03, Velmora, Castrel");
    Map.Entry<String, Map<String, Object>> row = CircleLog.newContent(text);
    Map<String, Object> rows = new LinkedHashMap<>();
    rows.put(row.getKey(), row.getValue());
    Map<String, Object> extra = new LinkedHashMap<>();
    extra.put("content", rows);
    assertTrue(post(Circles.CHANGES, "trip.confirm", Collections.singletonList(Circles.tripConfirm(log, id, row.getKey(), false)), extra) instanceof String);
    assertEquals(text, log.text(row.getKey()));
    assertEquals("Confirmed trip", trip(AsksFlowTest.get(Circles.SETTINGS).getJSONArray("trips"), "confirmed").getString("line"));
    assertEquals(1L, log.state().version("release", "trip:" + id) - 1);
    assertTrue(post(Circles.CHANGES, "trip.confirm", Collections.singletonList(Circles.tripConfirm(log, id, row.getKey(), true)), null) instanceof String);
    JSONArray left = AsksFlowTest.get(Circles.SETTINGS).getJSONArray("trips");
    assertEquals("only the one Suslik found", 1, left.length());
    assertNotNull(found(left));
  }

  @Test public void reinviteEveryoneWhoHadAnInvite () throws Exception {
    List<String> people = new ArrayList<>();
    for (String p : log.people()) if (!log.askersOf(p).isEmpty()) people.add(p);
    assertEquals(3, people.size());
    List<Map<String, Object>> leaves = new ArrayList<>();
    List<Circles.Invite> invites = new ArrayList<>();
    for (String p : people) {
      Circles.Invite inv = Circles.invite(log, p, System.currentTimeMillis() + 7 * 86400000L);
      invites.add(inv);
      leaves.add(inv.leaf);
    }
    Object r = post(Circles.REINVITE_ALL, "asker.invite", leaves, null);
    assertTrue(String.valueOf(r), r instanceof String);
    assertEquals(log.pinned, new JSONObject((String) r).getString("fingerprint"));
    for (int i = 0; i < people.size(); i++) assertEquals(people.get(i), log.askers().get(invites.get(i).asker).person);
  }

  /** Settings' lines are the core words, as the server writes them: a calendar's class, a trip's state, the asker
   *  address filled with its host; the empty world has no calendars and no trips (the app shows empty.*). */
  @Test public void theSettingsLinesAreTheCoreWords () throws Exception {
    org.json.JSONObject words = DemoCircles.words();
    assertTrue(DemoCircles.setState("ready"));
    JSONObject s = AsksFlowTest.get(Circles.SETTINGS);
    assertEquals(words.getString("calendar.mine"), s.getJSONArray("calendars").getJSONObject(0).getString("line"));
    assertEquals(words.getString("isThisATrip"), trip(s.getJSONArray("trips"), "candidate").getString("line"));
    assertEquals("Invite links open on " + DemoCircles.HOST, s.getJSONObject("asker_host").getString("line"));
    for (String k : new String[] {"empty.calendars", "empty.trips", "line.trip.confirmed", "line.askerHost", "device.passkey"})
      assertTrue(k, words.has(k));
    assertTrue(DemoCircles.setState("empty"));
    s = AsksFlowTest.get(Circles.SETTINGS);
    assertEquals(0, s.getJSONArray("calendars").length());
    assertEquals(0, s.getJSONArray("trips").length());
    assertTrue(DemoCircles.setState("ready"));
  }

  /** The captures' stopped world: a confirmed trip and Stop all release, verified; and Re-invite everyone's links. */
  @Test public void theCapturesStoppedWorldAndReinviteLinks () throws Exception {
    assertTrue(DemoCircles.setState("stopped"));
    CircleLog l = new CircleLog(DemoCircles.fingerprint());
    l.merge(AsksFlowTest.get(Circles.LOGS));
    assertTrue(l.verified());
    assertEquals("stop.all", l.state().latest("release", "stop").op());
    JSONObject conf = trip(AsksFlowTest.get(Circles.SETTINGS).getJSONArray("trips"), "confirmed");
    assertEquals("Confirmed trip", conf.getString("line"));
    assertNotNull(trip(AsksFlowTest.get(Circles.SETTINGS).getJSONArray("trips"), "candidate"));
    Map<String, String> links = DemoCircles.reinviteLinks();
    assertEquals(3, links.size());
    for (String link : links.values()) assertTrue(link, link.contains(DemoCircles.HOST) && link.contains(l.pinned));
    // the fingerprint a link pins and the one the screens show are one function's: the committed genesis's hash
    String fp = Proto.fingerprint(Proto.unb64u(AsksFlowTest.get(Circles.LOGS).getString("genesis")));
    assertEquals(fp, DemoCircles.fingerprint());
    assertEquals(fp, l.pinned);
    for (String link : links.values()) assertEquals(fp, link.replaceAll(".*&f=([0-9a-f]{64}).*", "$1"));
    JSONObject state = AsksFlowTest.get(Circles.STATE);
    assertEquals(Proto.shortFingerprint(fp), state.getString("short_fingerprint"));
    DemoCircles.setState("ready");
  }

  @Test public void theCapturesCardsVerify () throws Exception {
    List<AskCard> cards = DemoCircles.verifiedCards(new java.text.SimpleDateFormat("yyyy-MM-dd").format(new java.util.Date()));
    assertEquals(4, cards.size());
    for (AskCard c : cards) assertTrue(c.ask() + " " + c.failure, c.ok());
    assertNotNull(DemoCircles.asksAnswer().optJSONObject("words"));
  }

  @Test public void statementAndQuoteMarksNameTheirReceivers () throws Exception {
    Map.Entry<String, Map<String, Object>> row = CircleLog.newContent("I run on Sunday mornings.");
    Map<String, Object> rows = new LinkedHashMap<>();
    rows.put(row.getKey(), row.getValue());
    Map<String, Object> extra = new LinkedHashMap<>();
    extra.put("content", rows);
    List<String> close = Collections.singletonList("tc_close3fr");
    assertTrue(post(Circles.CHANGES, "statement.mark", Collections.singletonList(
      Circles.statementMark(log, "st_RUNSUND4", row.getKey(), Collections.singletonList("ct_tr6vp4jc"), close, Collections.emptyList())), extra) instanceof String);
    Map<String, Object> b = log.state().latest("release", "statement:st_RUNSUND4").body();
    assertEquals(row.getKey(), b.get("sha"));
    assertEquals(close, Dcbor.map(b.get("receivers"), "receivers").get("circles"));
    assertEquals("I run on Sunday mornings.", log.text(row.getKey()));
    assertTrue(post(Circles.CHANGES, "quote.mark", Collections.singletonList(
      Circles.quoteMark(log, "edge:7d1c2a90-0000-4000-8000-00000000a001", "Alex likes Ilse Varnholm.", Collections.singletonList("ct_fa2lk6xe"), close, Collections.emptyList())), null) instanceof String);
    assertEquals(AskCard.textSha("Alex likes Ilse Varnholm."), log.state().latest("release", "quote:edge:7d1c2a90-0000-4000-8000-00000000a001").body().get("sha256"));
  }
}
