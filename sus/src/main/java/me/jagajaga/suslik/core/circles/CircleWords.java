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

  /** A counted word ("<key>#<form>", the form by {@link Plural}), {n} filled: this app's, else desk-core's; null when none. */
  public String counted (String key, long n) {
    return Plural.word(k -> "lang".equals(k) ? lang : raw(k), key, n);
  }

  /**
   * [key]'s word as it is, {placeholders} and all, for a caller that fills them itself ("{a} and {b}"): this app's, else
   * desk-core's vendored one; null when neither has it. {@link #said} gives null for such a word, its holes unfilled.
   */
  public String template (String key) {
    return raw(key);
  }

  /** [key]'s word as it is, {placeholders} and all: this app's, else desk-core's vendored one; null when neither has it. */
  private String raw (String key) {
    String own = words.get(key);
    if (own != null) return own;
    Map<String, Object> core = coreWords;
    if (core == null) coreWords = core = read("circles/core_words.json");
    Object w = Dcbor.map(core.get(lang), lang).get(key);
    return w instanceof String ? (String) w : null;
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
   * [text] about a part's days ([range], {from, to}, as asked): "Sat 2 Jan: This is at night for you". [text] alone when
   * the part has no days.
   */
  public String onDays (Object range, String text) {
    String days = range instanceof Map ? days(AskCard.str(Dcbor.map(range, "range"), "from"), AskCard.str(Dcbor.map(range, "range"), "to")) : null;
    String w = days == null ? null : said("reason.onDays", "days", days, "reason", text);
    return w != null ? w : text;
  }

  /**
   * The parts an answer leaves out, one row for each kind of question in the order asked: the kind ("When I'm free"),
   * then a line for each part, the days it was asked about and why ("Sat 2 Jan: This is at night for you"; the reason
   * alone for a part with no days). A hold is the whole card's ([hold]): its status line says it once, so its parts have
   * no line. Each row is {title, its lines or null}.
   */
  public java.util.List<String[]> leftOut (java.util.List<Map<String, Object>> parts, boolean hold, String person) {
    Map<String, java.util.List<String>> rows = new LinkedHashMap<>();
    for (Map<String, Object> p : parts) {
      java.util.List<String> lines = rows.computeIfAbsent(intent(AskCard.str(p, "intent")), k -> new java.util.ArrayList<>());
      Object code = p.get("reason");
      if (hold && "hold".equals(code)) continue;
      lines.add(onDays(p.get("range"), reason(code instanceof String ? (String) code : "other", person)));
    }
    java.util.List<String[]> out = new java.util.ArrayList<>();
    for (Map.Entry<String, java.util.List<String>> e : rows.entrySet()) out.add(new String[] {e.getKey(), e.getValue().isEmpty() ? null : String.join("\n", e.getValue())});
    return out;
  }

  /**
   * [c]'s ready line. A hold with no part is its person's: the question came under it and nobody read it. On a question that
   * was read it can be "Stop all release" too, so nothing more is said there.
   */
  public String ready (AskCard c, String person) {
    // a phone not confirmed holds the card first, whatever its ready code (a first ask stops before the device); said
    // with "phone", as its chip and the screen it opens say it (desk-core's ready.unconfirmed says "device")
    if (c.awaitsConfirm()) {
      String w = get("confirm.first", "person", person);
      return w != null ? w : ready("unconfirmed", person);
    }
    return "hold".equals(c.readyCode) && c.parts().isEmpty() ? said("hold.many") : ready(c.readyCode, person);
  }

  public String ready (String code, String person) {
    if ("checking".equals(code)) return said("days.checking");
    if ("checked_again".equals(code)) return said("days.checkedAgain");
    if ("hold".equals(code)) return said("hold.line");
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

  /**
   * Days [from]..[to] (YYYY-MM-DD) in the app's short style, as the Questions tab writes a trip (design 07b): "21–27 Dec",
   * "28 Dec–3 Jan", one day once ("21 Dec"); the year only where it is not [today]'s ("8–12 Jan 2027"). Its words are
   * desk-core's date.* (date.day, date.day_year, date.range); null when either is no day.
   */
  public String span (String from, String to, String today) {
    java.time.LocalDate a, b, t;
    try {
      a = java.time.LocalDate.parse(from);
      b = java.time.LocalDate.parse(to);
      t = java.time.LocalDate.parse(today);
    } catch (java.time.format.DateTimeParseException | NullPointerException e) {
      return null;
    }
    if (b.isBefore(a)) return null;
    String end = shortDay(b, b.getYear() != t.getYear());
    if (end == null) return null;
    if (a.equals(b)) return me.jagajaga.suslik.core.When.unbreakable(end);
    String start = a.getYear() == b.getYear() && a.getMonth() == b.getMonth() ? String.valueOf(a.getDayOfMonth())
      : shortDay(a, a.getYear() != b.getYear() && a.getYear() != t.getYear());
    String range = start == null ? null : said("date.range", "from", start, "to", end);
    return range == null ? null : me.jagajaga.suslik.core.When.unbreakable(range);
  }

  private String shortDay (java.time.LocalDate d, boolean year) {
    String month = said("date.month." + d.getMonthValue());
    if (month == null) return null;
    return year ? said("date.day_year", "day", String.valueOf(d.getDayOfMonth()), "month", month, "year", String.valueOf(d.getYear()))
      : said("date.day", "day", String.valueOf(d.getDayOfMonth()), "month", month);
  }

  /** How long ago [thenMs] was at [nowMs] ("just now", "12 min ago", "3 h ago", "2 d ago"): a card's head line (design 07). */
  public String ago (long thenMs, long nowMs) {
    long m = Math.max(0, nowMs - thenMs) / 60_000;
    if (m < 1) return said("ago.now");
    if (m < 60) return counted("ago.min", m);
    if (m < 24 * 60) return counted("ago.h", m / 60);
    return counted("ago.d", m / (24 * 60));
  }

  /** How many names a list gives (rule U7): past that, the first ones and how many more ({@link #names}). */
  public static final int MOST_NAMES = 3;

  /**
   * [names] as one list ("Dana Kirsch, Ines Ortega"), capped visibly (rule U7): more than {@link #MOST_NAMES}, the first
   * ones and how many more ("Dana Kirsch, Ines Ortega and 3 more"). Without that word, every name: never cut silently.
   */
  public String names (java.util.List<String> names) {
    if (names.size() <= MOST_NAMES) return String.join(", ", names);
    String w = counted("people.more", names.size() - (MOST_NAMES - 1));
    return w == null ? String.join(", ", names) : w.replace("{people}", String.join(", ", names.subList(0, MOST_NAMES - 1)));
  }

  /** The first name of a display name, as the cards say it ("Dana asks", "Tell Dana no"): its first word; the whole name if it has one. */
  public static String firstName (String name) {
    if (name == null) return null;
    String n = name.trim();
    int i = 0;
    while (i < n.length() && !Character.isWhitespace(n.charAt(i))) i++;
    return i == 0 ? name : n.substring(0, i);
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
