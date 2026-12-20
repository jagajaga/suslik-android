package me.jagajaga.suslik.core;

import static org.junit.Assert.*;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

// feature: chat.cards
// feature: chat.widgets
// feature: agents
public class CardMediaTest {
  @Test public void allCardsAndWidgetsKeepTheSameGallery() throws Exception {
    JSONArray media = new JSONArray()
      .put(new JSONObject().put("type", "image").put("url", "https://example.org/a.jpg"))
      .put(new JSONObject().put("type", "video").put("url", "https://example.org/b.mp4")
        .put("preview", "https://example.org/b.jpg").put("caption", "Tour"));
    JSONObject json = new JSONObject().put("id", "example").put("media", media);
    for (String kind : new String[]{"choice", "buttons", "checklist", "form", "confirm"}) {
      Card card = Card.parse(json.put("kind", kind));
      assertEquals(2, card.media.size());
      assertFalse(card.media.get(0).video);
      assertTrue(card.media.get(1).video);
      assertEquals("Tour", card.media.get(1).caption);
    }
    Widget widget = Widget.of(Widget.markup(Widget.parse(json)));
    assertEquals("https://example.org/b.jpg", widget.media.get(1).preview);
  }

  @Test public void publicHttpsOnlyAndBounded() {
    JSONArray list = new JSONArray();
    for (String bad : new String[]{"http://example.org/a", "file:///data/example", "https://localhost/a",
        "https://127.0.0.1/a", "https://[::1]/a", "https://x.local/a", "https://user@example.org/a",
        "https://example.org:8080/a", "https://x.internal/a", "https://example.org/a b"}) list.put(bad);
    assertTrue(CardMedia.parse(list, true).isEmpty());
    list = new JSONArray();
    for (int i = 0; i < 21; i++) list.put("https://example.org/" + i);
    assertEquals(20, CardMedia.parse(list, true).size());
  }
}
