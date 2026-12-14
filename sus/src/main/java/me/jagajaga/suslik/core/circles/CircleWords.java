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
 * A reason or ready code with no entry shows reason.other / ready.no_draft; a risk code with no entry shows no line;
 * no word is ever made up for a code.
 */
public final class CircleWords {
  private final Map<String, String> words;
  public final String lang;

  private CircleWords (String lang, Map<String, String> words) {
    this.lang = lang;
    this.words = words;
  }

  private static volatile Map<String, Object> all;

  @SuppressWarnings("unchecked")
  static Map<String, Object> all () {
    Map<String, Object> a = all;
    if (a != null) return a;
    try (InputStream in = CircleWords.class.getClassLoader().getResourceAsStream("circles/words.json")) {
      if (in == null) throw new IllegalStateException("the app's own circles words are not in the build");
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      int n;
      while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
      a = (Map<String, Object>) Dcbor.fromJson(new String(out.toByteArray(), StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    all = a;
    return a;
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
    // words asked of fd-core and not yet in the vendored file: the file's own entry wins once it is re-vendored
    for (Map.Entry<String, String[]> e : PENDING.entrySet()) m.putIfAbsent(e.getKey(), "ru".equals(l) ? e.getValue()[1] : e.getValue()[0]);
    return new CircleWords(l, Collections.unmodifiableMap(m));
  }

  /**
   * TODO(fd-core words.json: label.inYourLanguage, label.machineTranslation): drop each entry once the vendored file
   * has its key. The card's preview is the same answer rendered in his own language (bound by preview_sha256, §15),
   * not a translation; "Machine translation" labels only desk-llm's translation of someone else's question.
   * Values: English, Russian.
   */
  static final Map<String, String[]> PENDING;
  static {
    Map<String, String[]> p = new LinkedHashMap<>();
    p.put("label.inYourLanguage", new String[] {"In your language", "На вашем языке"});
    p.put("label.machineTranslation", new String[] {"Machine translation", "Машинный перевод"});
    PENDING = Collections.unmodifiableMap(p);
  }

  /** Every key it has (the vendored file's, plus any [PENDING] fallback): the guards compare it with the file. */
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

  public String intent (String id) {
    String w = get("intent." + id);
    return w != null ? w : get("intent.other");
  }

  public String precision (String id) {
    String w = get("precision." + id);
    return w != null ? w : get("precision.none");
  }

  /** A part's reason: its word, else reason.other. */
  public String reason (String code, String person) {
    String w = get("reason." + code, "person", person);
    return w != null ? w : get("reason.other", "person", person);
  }

  public String ready (String code, String person) {
    String w = get("ready." + code, "person", person);
    return w != null ? w : get("ready.no_draft", "person", person);
  }

  /** A risk line, or null for a code with no word (shown as no line). */
  public String risk (String code, String person, String from, String to, int n) {
    return get("risk." + code, "person", person, "from", from, "to", to, "n", Integer.toString(n));
  }

  public String component (String name) {
    String w = get("component." + name);
    return w != null ? w : name;
  }
}
