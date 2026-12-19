/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A card checked before this phone's log has verified (the app just started, the demo just reset, the network away) is
 * not checked yet: it says "checking" and counts in no digest group. Only a refusal of the card itself, or a log that
 * did not verify, is "failed". Fixtures are the demo front desk's open cards.
 */
// feature: asks.list
public class CardLoadingTest {
  final String today = new SimpleDateFormat("yyyy-MM-dd").format(new Date());
  final long now = System.currentTimeMillis();
  CircleLog log;
  AskCard.Keys keys;
  List<JSONObject> items = new ArrayList<>();

  @Before public void world () throws Exception {
    DemoCircles.setState("ready");
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    keys = new AsksFlowTest().keys();
    JSONArray a = AsksFlowTest.get(Circles.ASKS + "?state=open").getJSONArray("cards");
    for (int i = 0; i < a.length(); i++) items.add(a.getJSONObject(i));
    assertFalse(items.isEmpty());
  }

  private List<AskCard> verify (CircleLog l) {
    List<AskCard> out = new ArrayList<>();
    for (JSONObject o : items) out.add(AskCard.verify(o, l, keys, now, today));
    return out;
  }

  @Test public void aCardBeforeTheLogVerifiesIsCheckingNotFailed () {
    // no log yet, and a log kept but not replayed yet: the same
    for (CircleLog l : new CircleLog[] {null, new CircleLog(DemoCircles.fingerprint())}) {
      for (AskCard c : verify(l)) {
        assertFalse(c.ok());
        assertEquals(AskCard.Failure.NO_LOG, c.failure);
        assertTrue("checking while the log loads", c.waitsForLog(false));
        assertFalse("a log that did not verify is a failure", c.waitsForLog(true));
      }
    }
  }

  @Test public void aRealRefusalIsNeverChecking () throws Exception {
    for (AskCard c : verify(log)) {
      assertTrue(c.ask(), c.ok());
      assertFalse(c.waitsForLog(false));
    }
    // the card's words changed after desk-core signed them: refused for itself, with the log verified
    JSONObject item = new JSONObject(items.get(0).toString());
    Map<String, Object> card = new LinkedHashMap<>(Dcbor.map(Dcbor.fromJsonValue(item.getJSONObject("card").getJSONObject("obj")), "card"));
    card.put("person", "pe_someone");
    item.getJSONObject("card").put("obj", Dcbor.toJson(card));
    AskCard forged = AskCard.verify(item, log, keys, now, today);
    assertFalse(forged.ok());
    assertNotEquals(AskCard.Failure.NO_LOG, forged.failure);
    assertFalse("failed, not checking", forged.waitsForLog(false));
  }

  @Test public void aCardNotCheckedYetCountsInNoGroup () {
    Map<String, Integer> checked = DigestGroups.count(verify(log), a -> false);
    assertTrue("the demo's open cards fall in groups", checked.values().stream().mapToInt(Integer::intValue).sum() > 0);
    Map<String, Integer> loading = DigestGroups.count(verify(null), a -> false);
    for (Map.Entry<String, Integer> e : loading.entrySet()) assertEquals("not \"needs your own answer\" while loading: " + e.getKey(), 0, (int) e.getValue());
    assertEquals(Collections.emptyList(), DigestGroups.lines(loading, new JSONObject().put("lang", "en").put("lines.no_draft#other", "{n} need your own answer")));
  }
}
