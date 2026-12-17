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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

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
    assertTrue(post(Circles.CHANGES, "lift.stop", Collections.singletonList(Circles.liftStop(log, stop.hash)), null) instanceof String);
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
    assertTrue(post(Circles.CHANGES, "lift.stop", Collections.singletonList(Circles.liftStop(log, made.get(1))), null) instanceof String);
    assertEquals("lift.stop", log.state().latest("release", "stop").op());
    assertEquals("the first still holds", made.subList(0, 1), log.stops());
    assertTrue(post(Circles.CHANGES, "lift.stop", Collections.singletonList(Circles.liftStop(log, made.get(0))), null) instanceof String);
    assertEquals(Collections.emptyList(), log.stops());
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

  static JSONObject trip (JSONArray trips, String state) {
    for (int i = 0; i < trips.length(); i++) if (state.equals(trips.getJSONObject(i).getString("state"))) return trips.getJSONObject(i);
    return null;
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
    assertEquals(0, AsksFlowTest.get(Circles.SETTINGS).getJSONArray("trips").length());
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
