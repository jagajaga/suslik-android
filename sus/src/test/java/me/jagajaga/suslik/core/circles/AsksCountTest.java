/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */

package me.jagajaga.suslik.core.circles;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;

/** The Asks badge and the Asks line are one count: open, undecided, not queued asks, whatever their readiness. */
// feature: asks.list
public class AsksCountTest {
  private static final JSONObject WORDS = new JSONObject();
  static {
    WORDS.put("lang", "en");
    WORDS.put("line.asks#one", "{n} waiting for you");
    WORDS.put("line.asks#other", "{n} waiting for you");
    WORDS.put("line.asks.none", "No questions yet");
    WORDS.put("line.asks.allClear", "All answered");
  }

  /** A card as the answer lists it; not verified (no log), which must not change whether it waits. */
  private static AskCard card (String ask, String state, boolean decided) throws Exception {
    JSONObject item = new JSONObject().put("card", new JSONObject().put("obj", new JSONObject().put("id", "cd_" + ask).put("ask", ask).put("state", state)));
    if (decided) item.put("decided", new JSONObject().put("state", "sent").put("line", "Sent"));
    return AskCard.verify(item, null, null, System.currentTimeMillis(), "2027-03-04");
  }

  private static int badge (AsksCount c) {
    return c.waiting;
  }

  /** The number the line shows, or -1 for none / all clear. */
  private static int lineNumber (AsksCount c) {
    String l = c.line(WORDS);
    return l.endsWith(" waiting for you") ? Integer.parseInt(l.substring(0, l.indexOf(' '))) : -1;
  }

  @Test public void theBadgeIsTheLinesNumber () throws Exception {
    List<AskCard> cards = new ArrayList<>();
    cards.add(card("ak_ready", "open", false));      // waits (ready or not is no matter)
    cards.add(card("ak_nodraft", "open", false));    // waits
    cards.add(card("ak_decided", "open", true));     // decided: no
    cards.add(card("ak_queued", "open", false));     // queued offline: no
    cards.add(card("ak_closed", "closed", false));   // closed: no
    Set<String> queued = Collections.singleton("ak_queued");
    // a collapsed peer's asks wait too; one already among the cards counts once
    AsksCount c = AsksCount.of(cards, List.of("ak_peer1", "ak_peer2", "ak_ready"), queued::contains);
    assertEquals(4, badge(c));
    assertEquals(badge(c), lineNumber(c));
    assertEquals("4 waiting for you", c.line(WORDS));
  }

  @Test public void noAskAtAllSaysNone () {
    AsksCount c = AsksCount.of(Collections.emptyList(), Collections.emptyList(), a -> false);
    assertEquals(0, badge(c));
    assertEquals("No questions yet", c.line(WORDS));
  }

  @Test public void nothingWaitingSaysAllClear () throws Exception {
    AsksCount c = AsksCount.of(List.of(card("ak_1", "open", true), card("ak_2", "sent", false)), Collections.emptyList(), a -> false);
    assertEquals(0, badge(c));
    assertEquals("All answered", c.line(WORDS));
  }

  @Test public void aQueuedPeerAskDoesNotWait () throws Exception {
    AsksCount c = AsksCount.of(List.of(card("ak_1", "open", false)), List.of("ak_peer"), "ak_peer"::equals);
    assertEquals(1, badge(c));
    assertEquals(badge(c), lineNumber(c));
  }
}
