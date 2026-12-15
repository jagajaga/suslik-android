/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONObject;

/**
 * The one plural rule for the front desk's counted words (CLDR cardinal, integers): a word with {n} is
 * "<key>#<form>" in core_words.json, never a bare key. en: one, other. ru: one, few, many ("other" is for fractions,
 * which a count never is). Pinned by frontdesk/plural_vectors.json. The language is the words' own "lang" (the one
 * served after the server's en fallback); without a known one every count takes "other", logged once.
 */
public final class Plural {
  private Plural () { }

  /** Where the one "no known language" line goes (the app's log; tests listen). */
  public static java.util.function.Consumer<String> log = System.err::println;
  private static final java.util.concurrent.atomic.AtomicBoolean warned = new java.util.concurrent.atomic.AtomicBoolean();

  /** Tests: the next unknown language is logged again. */
  static void forgetWarning () {
    warned.set(false);
  }

  /** The CLDR form of [n] in [lang]: "one", "few", "many", or "other" for an unknown or missing language. */
  public static String form (String lang, long n) {
    long a = Math.abs(n);
    if ("ru".equals(lang)) {
      long d = a % 10, h = a % 100;
      if (d == 1 && h != 11) return "one";
      if (d >= 2 && d <= 4 && (h < 12 || h > 14)) return "few";
      return "many";
    }
    if ("en".equals(lang)) return a == 1 ? "one" : "other";
    if (warned.compareAndSet(false, true)) log.accept("circles words: no known language (" + lang + "): counts take \"other\"");
    return "other";
  }

  /** [words]' form of [key] for [n] in the words' own "lang", with {n} filled; null when they have no such form. */
  public static String word (JSONObject words, String key, long n) {
    return words == null ? null : word(k -> words.optString(k, null), key, n);
  }

  /** The same over any lookup of words by key (the app's own words.json: [CircleWords]). */
  public static String word (java.util.function.Function<String, String> words, String key, long n) {
    String lang = words.apply("lang");
    String s = words.apply(key + "#" + form(lang == null || lang.isEmpty() ? null : lang, n));
    return s == null || s.isEmpty() ? null : s.replace("{n}", Long.toString(n));
  }
}
