/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Set;

/** The words agreed and not vendored yet: in both languages, shown only while the vendored files lack them, and gone from here once they have them. */
public class PendingWordsTest {
  static JSONObject langs (String file) throws Exception {
    try (InputStream in = CircleWords.class.getClassLoader().getResourceAsStream("circles/" + file)) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] b = new byte[8192];
      for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
      JSONObject o = new JSONObject(out.toString("UTF-8"));
      return o.has("langs") ? o.getJSONObject("langs") : o;
    }
  }

  @Test public void eachWaitsForTheVendoredFiles () throws Exception {
    JSONObject pending = langs("pending_words.json"), words = langs("words.json"), core = langs("core_words.json");
    Set<String> keys = pending.getJSONObject("en").keySet();
    assertFalse("nothing waits: remove the file", keys.isEmpty());
    for (String lang : new String[] {"en", "ru"}) {
      assertEquals(keys, pending.getJSONObject(lang).keySet());
      for (String k : keys) {
        assertFalse(k + " is vendored now: remove it from pending_words.json", words.getJSONObject(lang).has(k) || core.getJSONObject(lang).has(k));
        assertEquals(pending.getJSONObject(lang).getString(k), CircleWords.of(lang).get(k));
      }
      for (String k : words.getJSONObject(lang).keySet()) assertEquals(words.getJSONObject(lang).getString(k), CircleWords.of(lang).get(k));
    }
    assertTrue(CircleWords.of("ru").get("days.checking").startsWith("Дни"));
  }
}
