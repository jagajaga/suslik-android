/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.json.JSONObject;
import org.junit.Test;

/** The one plural rule (CLDR cardinal, en and ru) at the counts where the forms turn. */
public class PluralTest {
  @Test public void englishIsOneOnlyForOne () {
    long[] n = {0, 1, 2, 5, 11, 21, 22, 25};
    String[] f = {"other", "one", "other", "other", "other", "other", "other", "other"};
    for (int i = 0; i < n.length; i++) assertEquals("en " + n[i], f[i], Plural.form("en", n[i]));
  }

  @Test public void russianTurnsOnTheLastDigitsButNotTheTeens () {
    long[] n = {0, 1, 2, 5, 11, 21, 22, 25, 12, 14, 111, 112, 101, 104};
    String[] f = {"many", "one", "few", "many", "many", "one", "few", "many", "many", "many", "many", "many", "one", "few"};
    for (int i = 0; i < n.length; i++) assertEquals("ru " + n[i], f[i], Plural.form("ru", n[i]));
  }

  @Test public void aWordIsItsFormFilled () throws Exception {
    JSONObject w = new JSONObject().put("lang", "en").put("x#one", "{n} answer").put("x#other", "{n} answers");
    assertEquals("1 answer", Plural.word(w, "x", 1));
    assertEquals("2 answers", Plural.word(w, "x", 2));
    assertNull("no bare key is read", Plural.word(new JSONObject().put("lang", "en").put("x", "{n} answers"), "x", 2));
  }

  /** The language is the words' own: ru words take ru's forms; none, or one not known, takes "other", logged once. */
  @Test public void theWordsSayTheirLanguage () throws Exception {
    JSONObject ru = new JSONObject().put("lang", "ru").put("x#one", "{n} ответ").put("x#few", "{n} ответа").put("x#many", "{n} ответов");
    assertEquals("22 ответа", Plural.word(ru, "x", 22));
    assertEquals("25 ответов", Plural.word(ru, "x", 25));
    java.util.List<String> logged = new java.util.ArrayList<>();
    java.util.function.Consumer<String> was = Plural.log;
    Plural.log = logged::add;
    Plural.forgetWarning();
    try {
      JSONObject none = new JSONObject().put("x#one", "{n} answer").put("x#other", "{n} answers");
      assertEquals("1 answers", Plural.word(none, "x", 1));
      assertEquals("other", Plural.form("de", 1));
      assertEquals("other", Plural.form(null, 1));
      assertEquals("logged once: " + logged, 1, logged.size());
    } finally {
      Plural.log = was;
    }
  }
}
