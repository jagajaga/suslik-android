/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static me.jagajaga.suslik.core.circles.SigningTest.refused;
import static me.jagajaga.suslik.core.circles.SigningTest.texts;
import static me.jagajaga.suslik.core.circles.SigningTest.with;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * His name and home time zone: one envelope the server's own list of writes takes (vectors/writes.json), with a line for
 * each of the two made from what is signed, and nothing signed when one of them has none.
 */
// feature: circles.settings
public class OwnerHomeTest {
  private CircleLog log;

  @Before public void unnamed () throws Exception {
    log = world("unnamed");
  }

  static CircleLog world (String state) throws Exception {
    assertTrue(DemoCircles.setState(state));
    CircleLog log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    return log;
  }

  private static Signing.Approved approved (CircleLog log, Save s) {
    return TestLog.signing(log).change(s.op(), s.leaves, s.extra(), null);
  }

  /** [s] signed and taken by the demo's desk-core, then read back. */
  private static void sign (CircleLog log, Save s) throws Exception {
    Signing.Approved a = approved(log, s);
    @SuppressWarnings("unchecked") Map<String, Object>[] leaves = a.leaves.toArray(new Map[0]);
    TestLog.appendWith(log, a.extra == null ? null : Dcbor.map(a.extra.get("content"), "content"), leaves);
  }

  private static Map<String, Object> body (Map<String, Object> leaf) {
    return Dcbor.map(leaf.get("body"), "body");
  }

  private static JSONObject home (Save s) throws Exception {
    assertEquals(1, s.texts.size());
    return new JSONObject(s.texts.values().iterator().next());
  }

  // ------------------------------------------------------------------------------------------ what the server takes

  @Test public void theServersListTakesEachOfThem () throws Exception {
    Map<String, Object> v = CirclesVectorsTest.vec("writes.json"), route = null;
    for (Save s : new Save[] {OwnerHome.save(log, "Alex", "en", "Europe/Lisbon"), OwnerHome.save(log, "Alex", "en", null), OwnerHome.save(log, null, "en", "Europe/Lisbon")}) {
      for (Object o : CirclesVectorsTest.l(v.get("routes"))) {
        Map<String, Object> r = CirclesVectorsTest.m(o);
        if (s.method.equals(r.get("method")) && s.path.equals(r.get("path"))) route = r;
      }
      assertTrue(s.method + " " + s.path + " is a route of the server", route != null);
      assertTrue(CirclesVectorsTest.l(route.get("env_op")).contains(approved(log, s).op));
      for (Map<String, Object> leaf : s.leaves) {
        assertTrue(CirclesVectorsTest.l(route.get("ops")).contains(leaf.get("op")));
        Map<String, Object> op = CirclesVectorsTest.m(CirclesVectorsTest.m(v.get("ops")).get(leaf.get("op")));
        assertEquals(op.get("chain"), leaf.get("chain"));
        assertEquals(op.get("obj"), leaf.get("obj"));
      }
    }
  }

  @Test public void bothGoInOneEnvelopeTheNameFirst () throws Exception {
    Save s = OwnerHome.save(log, "Alex", "en", "Europe/Lisbon");
    assertEquals("owner.name", s.op());
    assertEquals("owner.name", s.leaves.get(0).get("op"));
    assertEquals("home.set", s.leaves.get(1).get("op"));
    assertEquals(2, s.leaves.size());
    assertEquals(DemoCircles.m("name", "Alex", "lang", "en"), body(s.leaves.get(0)));
    assertEquals("the body holds only the hash", Collections.singletonMap("sha", s.texts.keySet().iterator().next()), body(s.leaves.get(1)));
    JSONObject home = home(s);
    assertEquals(new java.util.HashSet<>(Arrays.asList("tz", "days")), home.keySet());
    assertEquals("Europe/Lisbon", home.getString("tz"));
    assertEquals("seven days, Monday first, each at the usual hours", 7, home.getJSONArray("days").length());
    for (int i = 0; i < 7; i++) assertTrue(home.getJSONArray("days").isNull(i));
    sign(log, s);
    assertEquals("Alex", log.ownerName());
    assertEquals("Europe/Lisbon", OwnerHome.zone(log));
  }

  // ------------------------------------------------------------------------------------------ what he reads

  @Test public void bothLinesAreShownOrNothingIsSigned () {
    Save s = OwnerHome.save(log, "Alex", "en", "America/Argentina/Buenos_Aires");
    assertEquals(Arrays.asList("Alex: Your name for askers", "Home time zone: America/Argentina/Buenos Aires"), texts(approved(log, s)));
    for (String w : new String[] {"displayName", "homeTimeZone"}) {
      Map<String, String> less = new HashMap<>(TestLog.words());
      less.remove(w);
      refused(Signing.NO_WORDS, "both without the word " + w, () -> new Signing(log, CircleWords.of("en"), less::get).change(s.op(), s.leaves, s.extra(), null));
    }
    refused(Signing.UNSIGNED_NAME, "a blank name with a good zone", () -> TestLog.signing(log).change(s.op(), Arrays.asList(with(s.leaves.get(0), "name", " "), s.leaves.get(1)), s.extra(), null));
    refused(Signing.NO_LINE, "a name with something hidden in it", () -> TestLog.signing(log).change(s.op(), Arrays.asList(with(s.leaves.get(0), "name", "Al​ex"), s.leaves.get(1)), s.extra(), null));
    refused(Signing.WRONG_CHANGE, "the name under the zone's own button", () -> TestLog.signing(log).change("home.set", Arrays.asList(s.leaves.get(1), s.leaves.get(0)), s.extra(), null));
  }

  /** The zone he reads is the one in the content row the leaf names, whatever the page's field said. */
  @Test public void theZoneIsReadFromTheRowItsHashNames () {
    Save s = OwnerHome.save(log, null, "en", "Europe/Lisbon"), other = OwnerHome.save(log, null, "en", "Asia/Tbilisi");
    Map<String, Object> row = Dcbor.map(Dcbor.map(s.extra().get("content"), "content").values().iterator().next(), "row");
    Map<String, Object> otherRow = Dcbor.map(Dcbor.map(other.extra().get("content"), "content").values().iterator().next(), "row");
    String sha = s.texts.keySet().iterator().next();
    refused(Signing.WRONG_CHANGE, "another zone's row under this hash", () -> TestLog.signing(log).change(s.op(), s.leaves, beside(sha, otherRow), null));
    Map<String, Object> touched = new LinkedHashMap<>(row);
    touched.put("text", ((String) row.get("text")).replace("Lisbon", "Madrid"));
    refused(Signing.WRONG_CHANGE, "the row with another zone in it", () -> TestLog.signing(log).change(s.op(), s.leaves, beside(sha, touched), null));
    refused(Signing.NO_LINE, "the other home's own row", () -> TestLog.signing(log).change(s.op(), s.leaves, other.extra(), null));
    refused(Signing.NO_LINE, "no row at all", () -> TestLog.signing(log).change(s.op(), s.leaves, null, null));
    // the page keeps the text it wrote in the log at once: that alone is no row for the server
    log.putContent(sha, s.texts.get(sha));
    refused(Signing.NO_LINE, "no row beside it, only this phone's note", () -> TestLog.signing(log).change(s.op(), s.leaves, null, null));
    assertEquals(Collections.singletonList("Home time zone: Europe/Lisbon"), texts(approved(log, s)));
  }

  private static Map<String, Object> beside (String sha, Map<String, Object> row) {
    return Circles.m("content", Circles.m(sha, row));
  }

  private Save homeOf (String text) {
    Map.Entry<String, Map<String, Object>> c = CircleLog.newContent(text);
    Circles.Named n = new Circles.Named(Circles.change(log, "changes", "home.set", "home", Circles.m("sha", c.getKey())), c.getKey(), c.getValue());
    return Save.ownerHome(Collections.singletonList(n.leaf)).text(n, text);
  }

  @Test public void aHomeThatSaysMoreThanItsLineIsRefused () throws Exception {
    String usual = "[null,null,null,null,null,null,null]";
    assertEquals(Collections.singletonList("Home time zone: Asia/Tbilisi"), texts(approved(log, homeOf("{\"tz\":\"Asia/Tbilisi\",\"days\":" + usual + "}"))));
    String hours = new JSONArray().put(new JSONArray("[[\"07:00\",\"12:00\"],[\"12:00\",\"18:00\"],[\"18:00\",\"22:00\"]]")).toString();
    for (String text : new String[] {
      "{\"tz\":\"Asia/Tbilisi\",\"days\":" + usual + ",\"note\":\"x\"}", "{\"tz\":\"Asia/Tbilisi\"}", "{\"tz\":\"Asia/Tbilisi\",\"days\":[null]}",
      "{\"tz\":\"Asia/Tbilisi\",\"days\":" + hours.substring(0, hours.length() - 1) + ",null,null,null,null,null,null]}",
      "{\"tz\":\"Asia/Tbilisi\",\"tz\":\"Europe/Lisbon\",\"days\":" + usual + "}", "{\"days\":" + usual + "}", "not a home", "",
      "{\"tz\":\"EST\",\"days\":" + usual + "}", "{\"tz\":\"GMT+3\",\"days\":" + usual + "}", "{\"tz\":\"Mars/Olympus\",\"days\":" + usual + "}",
    }) refused(Signing.NO_LINE, text, () -> approved(log, homeOf(text)));
    refused(Signing.WRONG_CHANGE, "a field beside the hash", () -> {
      Save s = homeOf("{\"tz\":\"Asia/Tbilisi\",\"days\":" + usual + "}");
      return TestLog.signing(log).change(s.op(), Collections.singletonList(with(s.leaves.get(0), "tz", "Europe/Lisbon")), s.extra(), null);
    });
  }

  // ------------------------------------------------------------------------------------------ a change

  @Test public void aChangeSaysBothZonesAndKeepsHisHours () throws Exception {
    String week = "[[[\"07:00\",\"12:00\"],[\"12:00\",\"18:00\"],[\"18:00\",\"22:00\"]],null,null,null,null,null,null]";
    Map.Entry<String, Map<String, Object>> c = CircleLog.newContent("{\"tz\":\"Europe/Lisbon\",\"days\":" + week + "}");
    TestLog.appendWith(log, Collections.singletonMap(c.getKey(), c.getValue()), Circles.change(log, "changes", "home.set", "home", Circles.m("sha", c.getKey())));
    assertEquals("Europe/Lisbon", OwnerHome.zone(log));
    Save s = OwnerHome.save(log, null, "en", "America/New_York");
    assertEquals(new JSONArray(week).toString(), home(s).getJSONArray("days").toString());
    assertEquals(Collections.singletonList("Home time zone: Europe/Lisbon → America/New York"), texts(approved(log, s)));
    refused(Signing.NO_LINE, "his hours dropped without a word", () -> approved(log, homeOf(OwnerHome.content("America/New_York", null))));
    sign(log, s);
    assertEquals("America/New_York", OwnerHome.zone(log));
    assertNull("the zone he has", OwnerHome.save(log, null, "en", "America/New_York"));
  }

  @Test public void aHomeWhoseTextIsNotHereIsNotWrittenOver () throws Exception {
    TestLog.append(log, Circles.change(log, "changes", "home.set", "home", Circles.m("sha", Proto.hx(new byte[] {1}))));
    assertNull(OwnerHome.zone(log));
    refused(Signing.NO_LINE, "over a home that cannot be read", () -> OwnerHome.save(log, null, "en", "Europe/Lisbon"));
    refused(Signing.NO_LINE, "the same from elsewhere", () -> approved(log, homeOf(OwnerHome.content("Europe/Lisbon", null))));
  }

  // ------------------------------------------------------------------------------------------ what is asked

  @Test public void onlyWhatIsMissingIsAskedAndSigned () throws Exception {
    List<Circles.Write> none = Collections.emptyList();
    assertTrue(OwnerHome.needsName(log, none));
    assertTrue(OwnerHome.needsZone(log, none));
    sign(log, OwnerHome.save(log, " Alex  Kern\n", "en", null));
    assertEquals("on one line", "Alex Kern", log.ownerName());
    assertFalse(OwnerHome.needsName(log, none));
    assertTrue(OwnerHome.needsZone(log, none));
    assertNull("nothing changes", OwnerHome.save(log, "Alex Kern", "en", null));
    assertNull("nothing typed", OwnerHome.save(log, " ​ ", "en", null));
    Save s = OwnerHome.save(log, "Alex Kern", "en", "Europe/Lisbon");
    assertEquals("the name he has is not signed again", "home.set", s.op());
    assertEquals(1, s.leaves.size());
    CircleLog set = world("ready");
    assertFalse(OwnerHome.needsName(set, none));
    assertFalse(OwnerHome.needsZone(set, none));
  }

  @Test public void whatIsOnItsWayIsNotAskedAgain () {
    Save s = OwnerHome.save(log, "Alex", "en", "Europe/Lisbon");
    Proto.Prepared p = Circles.prepare(log, s.op(), Proto.keyId(DemoCircles.devicePub()), 900_000, s.leaves);
    Circles.Write w = new Circles.Write(s.method, s.path, Circles.body(p.signed(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), p.message))), s.extra()), s.about, "x");
    assertFalse(OwnerHome.needsName(log, Collections.singletonList(w)));
    assertFalse(OwnerHome.needsZone(log, Collections.singletonList(w)));
  }

  /** The server has no words for other languages: a preview in one would fail every draft. */
  @Test public void thePreviewsLanguageIsOneTheServerHas () {
    for (String[] l : new String[][] {{"ru", "ru"}, {"en", "en"}, {"de", "en"}, {"", "en"}})
      assertEquals(l[0], l[1], body(OwnerHome.save(log, "Alex", l[0], null).leaves.get(0)).get("lang"));
  }

  // ------------------------------------------------------------------------------------------ zones

  @Test public void onlyAPlacesZoneIsTaken () {
    for (String z : new String[] {"Europe/Lisbon", "America/Argentina/Buenos_Aires", "Asia/Tbilisi"}) assertTrue(z, OwnerHome.known(z));
    for (String z : new String[] {null, "", "EST", "UTC", "GMT+3", "GMT+03:00", "Etc/GMT-3", "Etc/UTC", "SystemV/EST5", "Europe/Lisbon ", "europe/lisbon", "Mars/Olympus", "+03:00"}) {
      assertFalse(String.valueOf(z), OwnerHome.known(z));
      if (z != null) refused(Signing.NO_LINE, z, () -> OwnerHome.save(log, null, "en", z));
    }
  }

  @Test public void theListIsEveryPlaceThePhoneKnows () {
    List<String> zones = OwnerHome.zones();
    assertTrue(zones.size() + " zones", zones.size() > 400);
    for (String z : zones) assertTrue(z, OwnerHome.known(z));
    assertTrue(zones.containsAll(Arrays.asList("Europe/Lisbon", "Asia/Tbilisi", "America/New_York")));
    assertEquals("Buenos Aires", OwnerHome.city("America/Argentina/Buenos_Aires"));
    assertTrue(OwnerHome.matches("America/New_York", "Нью-Йорк", "нью"));
    assertTrue(OwnerHome.matches("America/New_York", "Нью-Йорк", " new york "));
    assertFalse(OwnerHome.matches("America/New_York", "Нью-Йорк", "Lisbon"));
  }
}
