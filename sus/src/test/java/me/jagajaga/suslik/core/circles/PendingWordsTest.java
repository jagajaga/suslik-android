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

  /** A key without its plural form ("confirm.line#few" is "confirm.line"). */
  static String word (String key) {
    int at = key.indexOf('#');
    return at < 0 ? key : key.substring(0, at);
  }

  /** The forms a counted word needs in [lang] (Plural.form): en one and other, ru one, few and many. */
  static final java.util.Map<String, Set<String>> FORMS = new java.util.HashMap<>();
  static {
    FORMS.put("en", new java.util.HashSet<>(java.util.Arrays.asList("one", "other")));
    FORMS.put("ru", new java.util.HashSet<>(java.util.Arrays.asList("one", "few", "many")));
  }

  @Test public void eachWaitsForTheVendoredFiles () throws Exception {
    JSONObject pending = langs("pending_words.json"), words = langs("words.json"), core = langs("core_words.json");
    Set<String> en = new java.util.TreeSet<>();
    for (String k : pending.getJSONObject("en").keySet()) en.add(word(k));
    assertFalse("nothing waits: remove the file", en.isEmpty());
    for (String lang : new String[] {"en", "ru"}) {
      // the same words in both, each counted one with every form its language counts by (ru has few and many, en not)
      Set<String> keys = pending.getJSONObject(lang).keySet(), same = new java.util.TreeSet<>();
      for (String k : keys) same.add(word(k));
      assertEquals(en, same);
      for (String k : keys) {
        if (k.indexOf('#') < 0) continue;
        for (String form : FORMS.get(lang)) assertTrue(lang + ": " + word(k) + "#" + form, keys.contains(word(k) + "#" + form));
      }
      for (String k : keys) {
        assertFalse(k + " is vendored now: remove it from pending_words.json", words.getJSONObject(lang).has(k) || core.getJSONObject(lang).has(k));
        assertEquals(pending.getJSONObject(lang).getString(k), CircleWords.of(lang).get(k));
      }
      for (String k : words.getJSONObject(lang).keySet()) assertEquals(words.getJSONObject(lang).getString(k), CircleWords.of(lang).get(k));
    }
    assertTrue(CircleWords.of("ru").said("days.checking").startsWith("Дни"));
  }
}
