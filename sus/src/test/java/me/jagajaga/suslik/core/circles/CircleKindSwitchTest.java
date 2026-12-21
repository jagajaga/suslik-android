/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static me.jagajaga.suslik.core.circles.CircleSetsScreensGuardTest.flat;
import static me.jagajaga.suslik.core.circles.CircleSetsScreensGuardTest.fun;
import static me.jagajaga.suslik.core.circles.CircleSetsTest.NONE;
import static me.jagajaga.suslik.core.circles.CircleSetsTest.policyBody;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Each kind of data on the circle form (availability, whereabouts, contact details) is a plain switch (2026-12-21: he
 * "ticked Availability", saw "Ask me" beside it and signed `availability: "ask"`, which shares nothing). Off signs "ask";
 * on signs the kind's most detailed level the server keeps to, never "ask" and never a level it does not enforce; a
 * kind with no such level has no switch at all. No level is listed to pick.
 */
public class CircleKindSwitchTest {
  final CircleSetsTest t = new CircleSetsTest();

  @Before public void ready () throws Exception {
    t.ready();
  }

  /** On is the most detailed enforced level of the registry, for every kind; none enforced: nothing to switch on. */
  @Test public void onIsTheMostDetailedEnforcedLevel () {
    for (String k : Ticks.kinds("kind")) {
      long top = 0;
      for (Ticks.Level l : Ticks.levels(k)) if (l.enforced) top = Math.max(top, l.n);
      Object on = Ticks.kindOn(k);
      if (top == 0) {
        assertEquals(k + " keeps to no level yet: no on", Ticks.ASK, on);
        continue;
      }
      assertEquals(k, top, on);
      boolean enforced = false;
      for (Ticks.Level l : Ticks.levels(k)) enforced |= l.n == (Long) on && l.enforced;
      assertTrue(k + " on at a level the server does not keep to", enforced);
      assertEquals("as signed, capped, it stays that level", on, Ticks.effective(new Ticks.Choice(Map.of(k, on), null), null).levels.get(k));
    }
    assertEquals("availability: free or busy in the morning, afternoon and evening", 2L, Ticks.kindOn("availability"));
    assertEquals("whereabouts: city or country", 1L, Ticks.kindOn("whereabouts"));
  }

  /**
   * Switching a kind on signs its level, never "ask" (what he signed on 2026-12-21); off signs "ask". The sheet says
   * the level's words, and a kind that is off as Off, as the switch shows it.
   */
  @Test public void switchingAKindOnNeverSignsAsk () throws Exception {
    String n = "tc_neigh5sw";
    assertTrue(t.post(Circles.TRUST_CIRCLES, Save.newCircle(t.log, n, "Neighbours")) instanceof String);
    Save people = Save.circleForm(t.log, n, false, null, false, Save.formChoice(t.log, n, false, null, NONE, NONE), List.of(DemoCircles.DANA, DemoCircles.TOMAS));
    String said = t.lines(people).toString();
    for (String p : List.of(DemoCircles.DANA, DemoCircles.TOMAS)) assertTrue("its sheet names " + p + ": " + said, said.contains(t.log.personName(p)));
    assertTrue(t.post(people.path, people) instanceof String);
    assertEquals(List.of(DemoCircles.DANA, DemoCircles.TOMAS), t.log.members(n));
    for (String c : new String[] {n, DemoCircles.WORK, DemoCircles.CLOSE}) for (String k : Ticks.kinds("kind")) {
      if (!Ticks.on(Ticks.kindOn(k))) continue;
      Map<String, Object> edits = new LinkedHashMap<>();
      Ticks.Choice shown = Save.formChoice(t.log, c, false, null, edits, NONE);
      if (Ticks.on(shown.levels.get(k))) {
        edits.put(k, Save.kindSwitched(shown, k));
        assertEquals(c + " " + k + " switched off", Ticks.ASK, edits.get(k));
        shown = Save.formChoice(t.log, c, false, null, edits, NONE);
      }
      edits.put(k, Save.kindSwitched(shown, k));
      Ticks.Choice on = Save.formChoice(t.log, c, false, null, edits, NONE);
      assertEquals(c + " " + k + " switched on", Ticks.kindOn(k), on.levels.get(k));
      Save s = Save.circleForm(t.log, c, false, null, t.log.circleUrgent(c), on, null);
      if (s == null) continue; // on as signed already: nothing to save
      Map<String, Object> body = policyBody(s);
      Object signed = ((Map<?, ?>) body.get("kinds")).get(k);
      assertFalse(c + " " + k + " on signs ask", Ticks.ASK.equals(signed));
      assertEquals(Ticks.kindOn(k), signed);
      assertEquals("the body is the registry's", Ticks.set2Body(c, on, t.log.contours()), body);
      List<String> sheet = t.lines(s);
      assertTrue(c + " the sheet says what goes out: " + sheet, sheet.contains(Ticks.kindWord("en", k) + " | " + Ticks.levelWord("en", k, Ticks.kindOn(k))));
      for (String l : sheet) assertFalse("the sheet says Off, as the switch, never Ask me: " + l, l.endsWith(" | " + Ticks.word("en", "cell.ask")));
    }
  }

  /** A circle signed at level 1 reads back on at 1 and saves as it is; off then on gives the most detailed enforced level. */
  @Test public void aLevelOneCircleReadsBackOnAndComesBackAtTheTop () throws Exception {
    String c = DemoCircles.WORK;
    Save one = Save.circleForm(t.log, c, false, null, t.log.circleUrgent(c), Save.formChoice(t.log, c, false, null, Map.<String, Object>of("availability", 1L), NONE), null);
    assertNotNull(one);
    assertEquals(1L, ((Map<?, ?>) policyBody(one).get("kinds")).get("availability"));
    assertTrue(t.post(one.path, one) instanceof String);
    Ticks.Choice shown = Save.formChoice(t.log, c, false, null, NONE, NONE);
    assertEquals("level 1 as signed, on", 1L, shown.levels.get("availability"));
    assertTrue(Ticks.on(shown.levels.get("availability")));
    assertNull("as it is: nothing to save", Save.circleForm(t.log, c, false, null, t.log.circleUrgent(c), shown, null));
    Map<String, Object> edits = new LinkedHashMap<>();
    edits.put("availability", Save.kindSwitched(shown, "availability"));
    assertEquals(Ticks.ASK, edits.get("availability"));
    edits.put("availability", Save.kindSwitched(Save.formChoice(t.log, c, false, null, edits, NONE), "availability"));
    assertEquals("back on: the most detailed enforced level", 2L, Save.formChoice(t.log, c, false, null, edits, NONE).levels.get("availability"));
  }

  /** Marked Blocked, nothing is on whatever was switched (rule S1). */
  @Test public void aBlockedCircleHasNothingOn () {
    Map<String, Object> edits = new LinkedHashMap<>();
    for (String k : Ticks.kinds("kind")) edits.put(k, Ticks.kindOn(k));
    Ticks.Choice c = Save.formChoice(t.log, DemoCircles.WORK, false, true, edits, NONE);
    assertTrue(c.blocked);
    assertFalse(c.sharesAny());
  }

  /**
   * The form's kind rows, read from its code: a switch whose tap is [Save.kindSwitched]; under an on one its level in the
   * registry's words; a kind with no enforced level a row saying so and no switch. Nothing lists a kind's levels, so no
   * level is offered that does nothing ("· not yet" taps that did nothing, 2026-12-21).
   */
  @Test public void theFormOffersNoLevelThatDoesNothing () throws Exception {
    String form = flat("SusCircleController.kt");
    String shares = fun(form, "private fun MutableList<ListItem>.shares(");
    assertTrue("a switch", shares.contains("toggle(R.id.btn_suslikCircleKind, icon, title, Toggle(Ticks.on(v), SusMemoryRows.GREEN, k))"));
    assertTrue("what goes out, under it", shares.contains("if (Ticks.on(v)) Ticks.levelWord(lang, k, v)?.let { note(R.id.btn_suslikCircleKindNote, it, payload = k) }"));
    assertTrue("no switch with nothing to switch on", shares.contains("if (!Ticks.on(v) && !Ticks.on(Ticks.kindOn(k))) return@flatMap listOf(row(R.id.btn_suslikCircleKindNotYet,"));
    assertTrue("a tap switches it", form.contains("R.id.btn_suslikCircleKind -> (payload(item) as? String)?.let { k -> levelEdits[k] = Save.kindSwitched(choice(log), k) rebuild() }"));
    assertEquals("the kind rows only", 1, form.split("R\\.id\\.btn_suslikCircleKind,", -1).length - 1);
    for (String gone : new String[] {"pickLevel", "Ticks.levels(", "pickOne(", "\"cell.ask\"", "levelEdits[k] = levels["})
      assertFalse("the form lists no level: " + gone, form.contains(gone));
    int edits = form.split("levelEdits\\[", -1).length - 1;
    assertEquals("every level the form sets is Save.kindSwitched's", form.split("levelEdits\\[k\\] = Save\\.kindSwitched\\(choice\\(log\\), k\\)", -1).length - 1, edits);
  }
}
