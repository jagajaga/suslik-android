/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/** Memory ▸ What Suslik knows: the server's cards parsed and worded. The fixture is invented, in the server's shape. */
// feature: memory.cards
public class MemoryCardsTest {
  private static MemoryCards.All cards () throws Exception {
    try (InputStream in = MemoryCardsTest.class.getResourceAsStream("/graphs/cards.json")) {
      if (in == null) throw new IOException("no fixture");
      return MemoryCards.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
    }
  }

  @Test public void theMemoryPagesRowCountsHisCardsAndNamesTheSubjectsInOrder () throws Exception {
    assertEquals("3 cards: boats, sheds", cards().line()); // the ferry is not his
    assertEquals("1 card: home", MemoryCards.parse("{\"subjects\":[{\"id\":\"home\",\"title\":\"Home\",\"now\":1}]}").line());
  }

  @Test public void withoutCardsThereIsNoRow () throws Exception {
    assertNull(MemoryCards.parse("{\"view\":\"cards\",\"subjects\":[]}").line());
    assertNull(MemoryCards.parse("{}").line());
    assertNull("only things that are not his", MemoryCards.parse("{\"subjects\":[{\"id\":\"a\",\"not_his\":2}]}").line());
  }

  @Test public void aSubjectSaysHowManyHoldAndHowManyEnded () throws Exception {
    assertEquals("1 now · 1 ended", cards().subject("boats").counts());
    assertEquals("1 now", cards().subject("sheds").counts());
    assertEquals("2 not yours", MemoryCards.parse("{\"subjects\":[{\"id\":\"a\",\"not_his\":2}]}").subject("a").counts());
    assertNull(cards().subject("gone"));
  }

  @Test public void cardsAreGroupedByStatus () throws Exception {
    MemoryCards.Subject s = cards().subject("boats");
    assertEquals("Rowing boat", s.find(MemoryCards.Status.NOW, "").get(0).name);
    assertEquals("Старая лодка", s.find(MemoryCards.Status.ENDED, "").get(0).name);
    assertEquals("Ferry", s.find(MemoryCards.Status.NOT_HIS, "").get(0).name);
    assertEquals("a status this app does not know is not lost", MemoryCards.Status.NOW,
      MemoryCards.parse("{\"subjects\":[{\"id\":\"a\",\"cards\":[{\"id\":\"1\",\"name\":\"X\",\"status\":\"planned\"}]}]}").subject("a").cards.get(0).status);
  }

  @Test public void searchLooksInTheNameTheOtherNamesAndTheText () throws Exception {
    MemoryCards.Subject s = cards().subject("boats");
    assertEquals(1, s.find(MemoryCards.Status.NOW, "drum").size());
    assertEquals(1, s.find(MemoryCards.Status.NOW, " GREEN shed ").size());
    assertEquals(1, s.find(MemoryCards.Status.ENDED, "СТАРАЯ").size());
    assertEquals(0, s.find(MemoryCards.Status.NOW, "green ferry").size());
  }

  @Test public void aCardsWords () throws Exception {
    MemoryCards.Subject s = cards().subject("boats");
    MemoryCards.Card boat = s.cards.get(0), old = s.cards.get(1), ferry = s.cards.get(2);
    assertEquals("Also called Drum", boat.alsoCalled());
    assertNull(old.alsoCalled());
    assertEquals("Kept in the round shed. Painted green in 2024.", boat.summary());
    assertEquals("Likely", boat.doubt());
    assertEquals("Likely", boat.howSure());
    assertNull("a certain card says nothing in a list", old.doubt());
    assertEquals("Certain", old.howSure());
    assertNull(ferry.howSure());
    assertEquals("Not sure", cards().subject("sheds").cards.get(0).doubt());
    assertEquals("Bo · 2024-02-02 09:00", boat.quotes.get(0).source());
    assertEquals(boat, s.card(boat.id));
  }

  @Test public void missingAndNullFieldsAreEmptyNotTheWordNull () throws Exception {
    MemoryCards.Card c = MemoryCards.parse("{\"subjects\":[{\"id\":\"a\",\"title\":null,\"cards\":[null,{\"name\":\"X\",\"also\":[null,\"\"],"
      + "\"since\":null,\"quotes\":[{\"text\":\"hi\",\"who\":null,\"when\":\"2024\"},{\"text\":\"\"}]}]}]}").subject("a").cards.get(0);
    assertEquals("", c.since);
    assertNull(c.summary());
    assertNull(c.alsoCalled());
    assertNull(c.howSure());
    assertEquals(1, c.quotes.size());
    assertEquals("2024", c.quotes.get(0).source());
  }

  /** The demo has every kind of row the screens draw, counts that match its cards and links the app can open. */
  @Test public void theDemoShowsEveryCase () throws Exception {
    String json = DemoGraphs.answer("GET", MemoryCards.PATH);
    assertNotNull(json);
    new JSONObject(json);
    MemoryCards.All all = MemoryCards.parse(json);
    assertTrue(all.subjects.size() >= 5);
    Set<String> seen = new HashSet<>(), ids = new HashSet<>();
    for (MemoryCards.Subject s : all.subjects) {
      assertEquals(s.title, s.now, s.find(MemoryCards.Status.NOW, "").size());
      assertEquals(s.title, s.ended, s.find(MemoryCards.Status.ENDED, "").size());
      assertEquals(s.title, s.notHis, s.find(MemoryCards.Status.NOT_HIS, "").size());
      for (MemoryCards.Card c : s.cards) {
        assertTrue(c.name, ids.add(c.id));
        seen.add(c.status.name());
        seen.add(String.valueOf(c.howSure()));
        assertFalse(c.name, c.quotes.isEmpty());
        for (MemoryCards.Quote q : c.quotes) assertEquals(q.link, SusLink.Kind.NOTE, SusLink.parse(q.link).kind);
      }
    }
    for (String want : new String[] {"NOW", "ENDED", "NOT_HIS", "Certain", "Likely", "Not sure"}) assertTrue(want, seen.contains(want));
  }
}
