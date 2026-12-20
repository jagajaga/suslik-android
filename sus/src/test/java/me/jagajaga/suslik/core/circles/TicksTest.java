/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The circles registry's port ({@link Ticks}) against every case of the server's frontdesk/vectors/ticks.json: the
 * registry it carries is the vectors' `table`, `set2` bodies and what every reader derives from them, `readback` of
 * records in the old form and their form, `refusals`, `proposals` and `blocks` (a list that shares nothing).
 */
public class TicksTest {
  static final File DIR = new File("src/test/resources/circles/vectors");

  @SuppressWarnings("unchecked")
  static Map<String, Object> vectors () throws Exception {
    String s = new String(Files.readAllBytes(new File(DIR, "ticks.json").toPath()), StandardCharsets.UTF_8);
    return (Map<String, Object>) Dcbor.fromJsonValue(new JSONObject(s));
  }

  @SuppressWarnings("unchecked")
  static List<Map<String, Object>> cases (String key) throws Exception {
    List<Map<String, Object>> out = new ArrayList<>();
    for (Object o : (List<Object>) vectors().get(key)) out.add((Map<String, Object>) o);
    assertFalse(key + " has cases", out.isEmpty());
    return out;
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> map (Object o) {
    return o == null ? null : (Map<String, Object>) o;
  }

  @SuppressWarnings("unchecked")
  static Map<String, Map<String, Object>> contours (Object o) {
    Map<String, Map<String, Object>> out = new LinkedHashMap<>();
    for (Map.Entry<String, Object> e : map(o).entrySet()) out.put(e.getKey(), (Map<String, Object>) e.getValue());
    return out;
  }

  static Ticks.Choice choice (Object o) {
    Map<String, Object> c = map(o);
    return new Ticks.Choice(map(c.get("levels")), map(c.get("parts")), Boolean.TRUE.equals(c.get("blocked")));
  }

  static Map<String, Boolean> auto (Object o) {
    Map<String, Boolean> out = new LinkedHashMap<>();
    for (Map.Entry<String, Object> e : map(o).entrySet()) out.put(e.getKey(), Boolean.TRUE.equals(e.getValue()));
    return out;
  }

  static Map<String, Object> lets (Map<String, Object> intents) {
    Map<String, Object> out = new java.util.TreeMap<>(intents);
    out.values().removeIf("none"::equals);
    return out;
  }

  @Test public void theRegistryInTheBuildIsTheVectorsTable () throws Exception {
    Object table = vectors().get("table");
    assertEquals("circles/circle_parts.json is the server's registry byte for byte in meaning",
      table, Dcbor.fromJsonValue(Ticks.table()));
    assertEquals(((Number) map(table).get("version")).longValue(), Ticks.version());
  }

  @Test public void set2BodiesAndWhatEveryReaderDerives () throws Exception {
    for (Map<String, Object> c : cases("set2")) {
      String why = (String) c.get("why");
      Map<String, Map<String, Object>> cs = contours(c.get("contours"));
      Map<String, Object> body = map(c.get("body")), want = map(c.get("derived"));
      if (c.get("choice") != null) assertEquals(why, body, Ticks.set2Body("tc_x", choice(c.get("choice")), cs));
      Ticks.Derived d = Ticks.derive(body, cs);
      // an intent at "none" is one left out (a body no reader takes has no intents at all)
      assertEquals(why + ": intents", lets(map(want.get("intents"))), lets(new LinkedHashMap<String, Object>(d.intents)));
      assertEquals(why + ": contours", want.get("contours"), new ArrayList<Object>(d.contours));
      assertEquals(why + ": parts", want.get("parts"), new LinkedHashMap<>(d.parts));
      assertEquals(why + ": kinds", want.get("kinds"), new LinkedHashMap<>(d.kinds));
      // a body every reader takes as signed is one the app reads back exactly; any other releases nothing
      boolean readable = want.get("registry") != null;
      assertEquals(why + ": read", readable, Ticks.read(body, cs) != null);
    }
  }

  @Test public void oldRecordsReadBackIntoTicksAndTheirForm () throws Exception {
    for (Map<String, Object> c : cases("readback")) {
      String why = (String) c.get("why");
      Map<String, Map<String, Object>> cs = contours(c.get("contours"));
      Map<String, Object> policy = map(c.get("policy")), want = map(c.get("ticks"));
      // a policy.set2 record comes as what readers make of it, its body under "set2"
      String op = policy == null ? null : policy.get("set2") != null ? "policy.set2" : "policy.set";
      if ("policy.set2".equals(op)) policy = map(policy.get("set2"));
      Ticks.Choice got = Ticks.ticksOf(op, policy, cs);
      assertEquals(why + ": levels", want.get("levels"), new LinkedHashMap<>(got.levels));
      assertEquals(why + ": parts", want.get("parts"), new LinkedHashMap<>(got.parts));
      assertEquals(why + ": marked Blocked only when the record is", Boolean.TRUE.equals(want.get("blocked")), got.blocked);
      assertEquals(why + ": form", c.get("form"), Ticks.formOf(op, policy, auto(c.get("auto")), cs));
    }
  }

  @Test public void choicesThatMakeNoBodyAreRefused () throws Exception {
    for (Map<String, Object> c : cases("refusals")) {
      Map<String, Map<String, Object>> cs = contours(c.get("contours"));
      try {
        Ticks.set2Body("tc_x", choice(c.get("choice")), cs);
        fail(c.get("why") + ": made a policy.set2 body");
      } catch (Ticks.TickError expected) { }
      try {
        Ticks.policyBody("tc_x", choice(c.get("choice")), cs);
        fail(c.get("why") + ": made a policy.set body");
      } catch (Ticks.TickError expected) { }
    }
  }

  @Test public void choicesAreCappedToWhatTheServerEnforces () throws Exception {
    for (Map<String, Object> c : cases("makes")) {
      Ticks.Choice eff = Ticks.effective(choice(c.get("choice")), null);
      Map<String, Object> want = map(c.get("effective"));
      assertEquals(c.get("choice") + ": levels", want.get("levels"), new LinkedHashMap<>(eff.levels));
      assertEquals(c.get("choice") + ": parts", want.get("parts"), new LinkedHashMap<>(eff.parts));
      assertEquals(c.get("choice") + ": policy.set", c.get("policy"), Ticks.policyBody("tc_x", choice(c.get("choice")), contours(c.get("contours"))));
      assertEquals(c.get("choice") + ": switches", c.get("auto"), new ArrayList<Object>(Ticks.autoBodies("tc_x", choice(c.get("choice")), Boolean.TRUE.equals(c.get("automatic")))));
    }
  }

  @Test public void proposalsOnePerJobHobbyAndFamilyPart () throws Exception {
    for (Map<String, Object> c : cases("proposals")) {
      Map<String, Map<String, Object>> cs = contours(c.get("contours"));
      @SuppressWarnings("unchecked") List<String> taken = (List<String>) c.get("taken"), dismissed = (List<String>) c.get("dismissed");
      List<Map<String, Object>> got = Ticks.proposals(cs, taken, dismissed);
      @SuppressWarnings("unchecked") List<Object> want = (List<Object>) c.get("proposals");
      assertEquals("taken " + taken + ", dismissed " + dismissed, want.size(), got.size());
      for (int i = 0; i < want.size(); i++) {
        Map<String, Object> w = map(want.get(i)), g = got.get(i);
        assertEquals(w.get("id"), g.get("id"));
        assertEquals(w.get("part"), g.get("part"));
        assertEquals(w.get("kind"), g.get("kind"));
        Ticks.Choice tk = (Ticks.Choice) g.get("ticks");
        assertEquals(w.get("id") + ": levels", map(w.get("ticks")).get("levels"), new LinkedHashMap<>(tk.levels));
        assertEquals(w.get("id") + ": parts", map(w.get("ticks")).get("parts"), new LinkedHashMap<>(tk.parts));
        assertEquals(w.get("id") + ": the body Add this circle signs", w.get("set2"), Ticks.set2Body("tc_x", tk, cs));
      }
    }
  }

  /** Only the Blocked marker blocks (any `blocked` key: fail closed), or an old-form record that shares nothing. */
  @Test public void aCircleMarkedBlockedBlocks () throws Exception {
    boolean some = false, none = false, marked = false;
    for (Map<String, Object> c : cases("blocks")) {
      String why = c.get("why") + " (" + c.get("op") + ")";
      boolean blocks = Boolean.TRUE.equals(c.get("blocks"));
      assertEquals(why, blocks, Ticks.blocks((String) c.get("op"), c.get("body")));
      if (c.get("readable") != null) assertEquals(why + ": read", c.get("readable"), Ticks.read(c.get("body"), Collections.emptyMap()) != null);
      if (Boolean.TRUE.equals(c.get("readable")) && blocks) {
        assertTrue(why + ": reads back marked", Ticks.read(c.get("body"), Collections.emptyMap()).blocked);
        assertEquals(why + ": the body the marker signs", c.get("body"), Ticks.set2Body("tc_x", new Ticks.Choice(null, null, true), Collections.emptyMap()));
        marked = true;
      }
      some |= blocks;
      none |= !blocks;
    }
    assertTrue("blocking, sharing and marked cases", some && none && marked);
    // the app's own new circle (nothing ticked yet) shares nothing and blocks nobody without the marker
    Map<String, Object> empty = Ticks.set2Body("tc_x", new Ticks.Choice(null, null), Collections.emptyMap());
    assertTrue(Ticks.sharesNothing("policy.set2", empty));
    assertFalse(Ticks.blocks("policy.set2", empty));
    Map<String, Object> marker = Ticks.set2Body("tc_x", new Ticks.Choice(null, null, true), Collections.emptyMap());
    assertFalse(Ticks.blocks("circle.name", marker));
    assertEquals("the marker is the only key added", Proto.set("circle", "kinds", "parts", "registry", "blocked"), marker.keySet());
  }

  @Test public void theMarkerBesideATickOrNotTrueSignsNothing () throws Exception {
    int n = 0;
    for (Map<String, Object> c : cases("blocked_refusals")) {
      Map<String, Object> ch = map(c.get("choice"));
      JSONObject json = new JSONObject(ch);
      if (!Boolean.TRUE.equals(ch.get("blocked"))) {
        assertNull(c.get("why") + ": the app reads no such choice", Ticks.choiceOf(json));
      } else {
        try {
          Ticks.set2Body("tc_x", choice(ch), contours(c.get("contours")));
          fail(c.get("why") + ": made a policy.set2 body");
        } catch (Ticks.TickError expected) { }
      }
      n++;
    }
    assertTrue(n > 0);
  }

  /** What the server's own cases leave open: a part alone is sharing; the old form without the registry, or a switch the cells don't set, is "old". */
  @Test public void sharingAPartAloneIsNoBlockAndOldRecordsSaySo () {
    Map<String, Map<String, Object>> cs = new LinkedHashMap<>();
    cs.put("ct_a", new LinkedHashMap<>());
    Map<String, Object> parts = new LinkedHashMap<>();
    parts.put("ct_a", 1L);
    Map<String, Object> partOnly = Ticks.set2Body("tc_x", new Ticks.Choice(null, parts), cs);
    assertFalse("every kind Ask me, one part on: it shares", Ticks.sharesNothing("policy.set2", partOnly));
    Map<String, Object> oldPart = Ticks.policyBody("tc_x", new Ticks.Choice(null, parts), cs);
    for (Map.Entry<String, Object> e : map(oldPart.get("intents")).entrySet()) e.setValue("none");
    assertFalse("the old form naming a contour shares it", Ticks.sharesNothing("policy.set", oldPart));
    oldPart.put("contours", new ArrayList<>());
    assertTrue(Ticks.sharesNothing("policy.set", oldPart));
    Map<String, Object> levels = new LinkedHashMap<>();
    levels.put("availability", 1L);
    Map<String, Object> own = Ticks.policyBody("tc_x", new Ticks.Choice(levels, null), cs);
    Map<String, Boolean> none = new LinkedHashMap<>();
    assertEquals("the registry's own body", "ticks", Ticks.formOf("policy.set", own, none, cs));
    own.remove("registry");
    assertEquals("saved before the registry", "old", Ticks.formOf("policy.set", own, none, cs));
    Map<String, Object> set2 = Ticks.set2Body("tc_x", new Ticks.Choice(levels, null), cs);
    Map<String, Boolean> where = new LinkedHashMap<>();
    where.put("whereabouts", true);
    assertEquals("a switch on for what it does not share", "old", Ticks.formOf("policy.set2", set2, where, cs));
    assertEquals("ticks", Ticks.formOf("policy.set2", set2, none, cs));
  }

  @Test public void togetherIsTheFinestOfEachAndNothingWhereNoneShares () {
    Map<String, Object> a = new LinkedHashMap<>(), b = new LinkedHashMap<>(), pa = new LinkedHashMap<>(), pb = new LinkedHashMap<>();
    a.put("availability", 1L);
    b.put("availability", 2L);
    b.put("whereabouts", "ask");
    pa.put("ct_a", 2L);
    pb.put("ct_a", 1L);
    pb.put("ct_b", "off");
    Ticks.Choice t = Ticks.together(java.util.Arrays.asList(new Ticks.Choice(a, pa), new Ticks.Choice(b, pb)));
    assertEquals(2L, t.levels.get("availability"));
    assertEquals(Ticks.ASK, t.levels.get("whereabouts"));
    assertEquals(2L, t.parts.get("ct_a"));
    assertNull("a part off everywhere is not listed", t.parts.get("ct_b"));
  }
}
