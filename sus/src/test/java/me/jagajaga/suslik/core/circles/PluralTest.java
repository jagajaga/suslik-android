/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

/** The one plural rule (CLDR cardinal, en and ru) at the counts where the forms turn. */
public class PluralTest {
  // jagajaga/suslik frontdesk/plural_vectors.json at feat/circles-core 7fe49800 (unchanged since 43ee6082) (with core_words.json), byte for byte
  static final String VECTORS_SHA256 = "3644d2285359eed4e40a214366de458dd744f92c78a119309d584676f2752373";

  /** Every reader gives the shared vectors' forms: {lang: {n: form}}. */
  @Test public void theSharedVectorsHold () throws Exception {
    byte[] b = java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("src/test/resources/circles/plural_vectors.json"));
    assertEquals(VECTORS_SHA256, Proto.hx(b));
    JSONObject v = new JSONObject(new String(b, java.nio.charset.StandardCharsets.UTF_8));
    int n = 0;
    for (String lang : new String[] {"en", "ru"}) {
      JSONObject cases = v.getJSONObject(lang);
      for (String k : cases.keySet()) {
        assertEquals(lang + " " + k, cases.getString(k), Plural.form(lang, Long.parseLong(k)));
        n++;
      }
    }
    assertEquals("both languages' cases", 30, n);
  }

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

  /** The app's own counted words (a risk line's days) take their plural form in their own language. */
  @Test public void theAppsOwnCountedWordsTakeTheirForm () {
    assertEquals("1 day changed since Dana was last told", CircleWords.of("en").risk("told_changed", "Dana", "", "", 1));
    assertEquals("3 days changed since Dana was last told", CircleWords.of("en").risk("told_changed", "Dana", "", "", 3));
    assertEquals("Дана: 1 день изменился с последнего сообщения", CircleWords.of("ru").risk("told_changed", "Дана", "", "", 1));
    assertEquals("Дана: 3 дня изменились с последнего сообщения", CircleWords.of("ru").risk("told_changed", "Дана", "", "", 3));
    assertEquals("Дана: 5 дней изменились с последнего сообщения", CircleWords.of("ru").risk("told_changed", "Дана", "", "", 5));
    assertEquals("About today", CircleWords.of("en").risk("today", "Dana", "", "", 0));
    assertNull("a code with no word shows no line", CircleWords.of("en").risk("no_such_code", "Dana", "", "", 2));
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
