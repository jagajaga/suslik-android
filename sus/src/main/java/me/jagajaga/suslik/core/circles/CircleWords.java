/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The app-local words of docs/CIRCLES.md §15.2: the only words the app keeps itself, for codes the server sends (intent
 * and precision ids, reason, ready and risk codes, component names), the approver-state banner, "this card failed
 * verification", the head-behind alarm and the trust-on-first-use warning. Read from jagajaga/suslik's
 * frontdesk/vectors/words.json, shipped unchanged as the resource circles/words.json (CirclesVectorsTest pins the copy).
 * A reason or ready code with no entry shows ready.no_draft; a risk code with no entry shows no line;
 * no word is ever made up for a code.
 */
public final class CircleWords {
  private final Map<String, String> words;
  public final String lang;

  private CircleWords (String lang, Map<String, String> words) {
    this.lang = lang;
    this.words = words;
  }

  private static volatile Map<String, Object> all, pending;

  static Map<String, Object> all () {
    Map<String, Object> a = all;
    if (a == null) all = a = read("circles/words.json");
    return a;
  }

  /** The agreed words the vendored files do not have yet: each is used only while they lack it. */
  static Map<String, Object> pending () {
    Map<String, Object> p = pending;
    if (p == null) pending = p = read("circles/pending_words.json");
    return p;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> read (String resource) {
    try (InputStream in = CircleWords.class.getClassLoader().getResourceAsStream(resource)) {
      if (in == null) throw new IllegalStateException("the app's own circles words are not in the build");
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      int n;
      while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
      return (Map<String, Object>) Dcbor.fromJson(new String(out.toByteArray(), StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The words in [lang] (a language tag; "ru-RU" → "ru"), or English when the file has none for it. */
  @SuppressWarnings("unchecked")
  public static CircleWords of (String lang) {
    Map<String, Object> langs = Dcbor.map(all().get("langs"), "langs");
    String l = lang == null ? "en" : lang.toLowerCase(java.util.Locale.ROOT);
    int dash = l.indexOf('-');
    if (dash > 0) l = l.substring(0, dash);
    if (!langs.containsKey(l)) l = "en";
    Map<String, String> m = new LinkedHashMap<>();
    for (Map.Entry<String, Object> e : ((Map<String, Object>) langs.get(l)).entrySet()) m.put(e.getKey(), (String) e.getValue());
    for (Map.Entry<String, Object> e : Dcbor.map(Dcbor.map(pending().get("langs"), "langs").get(l), l).entrySet()) m.putIfAbsent(e.getKey(), (String) e.getValue());
    return new CircleWords(l, Collections.unmodifiableMap(m));
  }

  /** Every key it has: the guards compare it with the vendored file (a word of the app's own would show here). */
  java.util.Set<String> keys () {
    return words.keySet();
  }

  public boolean has (String key) {
    return words.containsKey(key);
  }

  /** The word for [key] with its {placeholders} filled from [args] (name, value, name, value…); null when none. */
  public String get (String key, String... args) {
    String w = words.get(key);
    if (w == null) return null;
    for (int i = 0; i + 1 < args.length; i += 2) w = w.replace("{" + args[i] + "}", args[i + 1] == null ? "" : args[i + 1]);
    return w;
  }

  /**
   * The word for something only the app knows of (a change it could not send, a text it keeps): {@link #get}, else
   * desk-core's own word as it is vendored here, for a server that does not send that one.
   */
  public String said (String key, String... args) {
    String own = get(key, args);
    if (own != null) return own;
    Map<String, Object> core = coreWords;
    if (core == null) coreWords = core = read("circles/core_words.json");
    Object w = Dcbor.map(core.get(lang), lang).get(key);
    return w instanceof String ? Circles.filled((String) w, args) : null;
  }

  private static volatile Map<String, Object> coreWords;

  public String intent (String id) {
    String w = get("intent." + id);
    return w != null ? w : get("intent.other");
  }

  /** Several intents in one answer ("availability,plans", as desk-core joins them): each in its own word. */
  public String intents (String ids) {
    java.util.Set<String> out = new java.util.LinkedHashSet<>();
    for (String id : ids.split(",")) out.add(intent(id));
    return String.join(", ", out);
  }

  public String precision (String id) {
    String w = get("precision." + id);
    return w != null ? w : get("precision.none");
  }

  /** A part's reason: its word; for a code this version does not know, only what is true of every part without a draft: he can write the answer himself. */
  public String reason (String code, String person) {
    String w = get("reason." + code, "person", person);
    return w != null ? w : get("ready.no_draft", "person", person);
  }

  /**
   * [c]'s ready line. A hold with no part is its person's: the question came under it and nobody read it. On a question that
   * was read it can be "Stop all release" too, so nothing more is said there.
   */
  public String ready (AskCard c, String person) {
    return "hold".equals(c.readyCode) && c.parts().isEmpty() ? get("hold.many") : ready(c.readyCode, person);
  }

  public String ready (String code, String person) {
    if ("checking".equals(code)) return get("days.checking");
    if ("checked_again".equals(code)) return get("days.checkedAgain");
    if ("hold".equals(code)) return get("hold.line");
    String w = get("ready." + code, "person", person);
    return w != null ? w : get("ready.no_draft", "person", person);
  }

  /**
   * The days [from]..[to] (YYYY-MM-DD) as desk-core writes them into the answer on the same card ("Wed 23 Dec",
   * "Wed 23 Dec–Fri 25 Dec"; its date.* words): one day once. Null when either is no day.
   */
  public String days (String from, String to) {
    String a = day(from), b = day(to);
    if (a == null || b == null) return null;
    return a.equals(b) ? a : said("date.range", "from", a, "to", b);
  }

  private String day (String iso) {
    java.time.LocalDate d;
    try {
      d = java.time.LocalDate.parse(iso);
    } catch (java.time.format.DateTimeParseException | NullPointerException e) {
      return null;
    }
    String w = said("date.weekday_day", "weekday", said("date.weekday." + d.getDayOfWeek().getValue()), "day", String.valueOf(d.getDayOfMonth()), "month", said("date.month." + d.getMonthValue()));
    return w == null ? null : me.jagajaga.suslik.core.When.unbreakable(w);
  }

  /**
   * A risk line, or null for a code with no word (shown as no line); a counted one in its plural form ([Plural]). Its
   * days ([from]..[to], YYYY-MM-DD) read as {@link #days} has them, the whole "{from}–{to}" of the word.
   */
  public String risk (String code, String person, String from, String to, int n) {
    String w = words.containsKey("risk." + code) ? words.get("risk." + code) : Plural.word(words::get, "risk." + code, n);
    if (w == null) return null;
    String days = days(from, to);
    return w.replace("{from}–{to}", days == null ? "" : days).replace("{person}", person == null ? "" : person);
  }

  public String component (String name) {
    String w = get("component." + name);
    return w != null ? w : name;
  }
}
