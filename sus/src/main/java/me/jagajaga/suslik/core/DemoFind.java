/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The demo's GET /api/v1/find, as the Mac's DemoFind: the demo's chats, messages, folders and files, a few people,
 * meetings (their summaries and transcript moments), notes, inbox items and the app's actions, searched the way the
 * gateway does it in small: a prefix on the last word, typos, Cyrillic⇄Latin spelling, the other keyboard layout,
 * from:/in:/type:/has:file and -word, answered in the gateway's JSON so the app's parsing (core/Find) is the real
 * one. Pure, JVM-tested (DemoFindTest); FakeBackend gives it the corpus.
 */
// feature: search.universal
final class DemoFind {
  private DemoFind () { }

  static final class Doc {
    final String type, ref, title, subtitle, body, link;
    /** Unix seconds, 0 for none. */
    long at;
    /** Other words it is found by (a person's name in the other script, an action's name in Russian). */
    String keys = "";
    final Map<String, Object> extra = new LinkedHashMap<>();
    final List<String> people = new ArrayList<>();
    /** The folder's name the chat (its messages, files) is in, or null. */
    String folder;
    boolean hasFile;
    /** A meeting's transcript lines: seconds in, text. A matching one is the item's moment. */
    final List<double[]> lineAt = new ArrayList<>();
    final List<String> lines = new ArrayList<>();

    Doc (String type, String ref, String title, String subtitle, String body, String link, long at) {
      this.type = type;
      this.ref = ref;
      this.title = title;
      this.subtitle = subtitle;
      this.body = body == null ? "" : body;
      this.link = link;
      this.at = at;
    }

    Doc put (String key, Object value) {
      extra.put(key, value);
      return this;
    }

    Doc line (double t, String text) {
      lineAt.add(new double[] {t});
      lines.add(text);
      return this;
    }
  }

  /** Groups in the order ties go, each with the weight its kind has. */
  private static final String[] TYPES = {Find.PERSON, Find.FOLDER, Find.CHAT, Find.ACTION, Find.MEETING, Find.NOTE, Find.FILE, Find.INBOX, Find.MESSAGE};
  private static final double[] PRIOR = {1.5, 1.4, 1.3, 1.2, 1.1, 1, 1, 0.9, 0.7};

  // ------------------------------------------------------------------ words

  private static final class Word {
    final String word;
    final int start, end;

    Word (String word, int start, int end) {
      this.word = word;
      this.start = start;
      this.end = end;
    }
  }

  static List<Word> words (String s) {
    List<Word> out = new ArrayList<>();
    int i = 0, n = s.length();
    while (i < n) {
      if (!Character.isLetterOrDigit(s.charAt(i))) {
        i++;
        continue;
      }
      int j = i;
      while (j < n && Character.isLetterOrDigit(s.charAt(j))) j++;
      out.add(new Word(s.substring(i, j).toLowerCase(Locale.ROOT), i, j));
      i = j;
    }
    return out;
  }

  /**
   * Unicode's transliterations to Latin, each one way of spelling a Cyrillic word in Latin letters (ICU's
   * "Russian-Latin/BGN": "zhenya", "Any-Latin": "elena"): the app installs Android's (android.icu, see
   * {@link FakeBackend#setTransliterators}), the tests ICU4J's. None: no spelling match.
   */
  static volatile List<java.util.function.UnaryOperator<String>> transliterators = new ArrayList<>();

  /** [w] in Latin letters, one form per transliteration (letters and digits only, lower case, no repeats). */
  static List<String> latin (String w) {
    List<String> out = new ArrayList<>();
    for (java.util.function.UnaryOperator<String> t : transliterators) {
      String l = t.apply(w);
      if (l == null) continue;
      StringBuilder b = new StringBuilder(l.length());
      for (int i = 0; i < l.length(); i++) {
        char c = l.charAt(i);
        if (Character.isLetterOrDigit(c)) b.append(Character.toLowerCase(c));
      }
      if (!out.contains(b.toString())) out.add(b.toString());
    }
    return out;
  }

  /** Whether [term] spells [word] (or, as the last word, its start) in another script. */
  static boolean sameSpelling (String term, String word, boolean last) {
    List<String> ts = latin(term), ws = latin(word);
    if (ts.equals(java.util.Collections.singletonList(term)) && ws.equals(java.util.Collections.singletonList(word))) return false;
    for (String tl : ts) {
      for (String wl : ws) {
        if (tl.equals(wl) || (last && tl.length() >= 3 && wl.startsWith(tl))) return true;
      }
    }
    return false;
  }

  /** Whether one of [name]'s spellings contains one of [part]'s. */
  static boolean spelledIn (String name, String part) {
    for (String n : latin(name)) for (String p : latin(part)) if (n.contains(p)) return true;
    return false;
  }

  private static final String KEYS_EN = "qwertyuiop[]asdfghjkl;'zxcvbnm,.`", KEYS_RU = "йцукенгшщзхъфывапролджэячсмитьбюё";

  /** [w] as typed with the other keyboard layout. */
  static String layout (String w) {
    StringBuilder b = new StringBuilder();
    for (int i = 0; i < w.length(); i++) {
      char c = w.charAt(i);
      int e = KEYS_EN.indexOf(c), r = KEYS_RU.indexOf(c);
      b.append(e >= 0 ? KEYS_RU.charAt(e) : r >= 0 ? KEYS_EN.charAt(r) : c);
    }
    return b.toString();
  }

  static int distance (String a, String b) {
    if (a.isEmpty() || b.isEmpty()) return Math.max(a.length(), b.length());
    int[] prev = new int[b.length() + 1];
    for (int j = 0; j <= b.length(); j++) prev[j] = j;
    for (int i = 1; i <= a.length(); i++) {
      int[] cur = new int[b.length() + 1];
      cur[0] = i;
      for (int j = 1; j <= b.length(); j++) {
        cur[j] = Math.min(Math.min(prev[j] + 1, cur[j - 1] + 1), prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
      }
      prev = cur;
    }
    return prev[b.length()];
  }

  /** How a query term matches a word of the text: null, or why ("exact", "prefix", "translit", "layout", "typo"). */
  static String match (String term, String word, boolean last) {
    if (word.equals(term)) return "exact";
    if (last && term.length() >= 2 && word.startsWith(term)) return "prefix";
    if (sameSpelling(term, word, last)) return "translit";
    String lay = layout(term);
    if (!lay.equals(term) && (word.equals(lay) || (last && lay.length() >= 3 && word.startsWith(lay)))) return "layout";
    int n = term.length();
    int allowed = n >= 9 ? 2 : n >= 5 ? 1 : 0;
    if (allowed > 0 && Math.abs(word.length() - n) <= allowed && distance(term, word) <= allowed) return "typo";
    return null;
  }

  // ------------------------------------------------------------------ the query

  static final class Parsed {
    final List<String> terms = new ArrayList<>(), exclude = new ArrayList<>(), types = new ArrayList<>(), people = new ArrayList<>(), folders = new ArrayList<>();
    boolean hasFile;
    final JSONArray chips = new JSONArray();
  }

  private static void chip (Parsed p, String kind, String value, String raw) {
    try {
      p.chips.put(new JSONObject().put("kind", kind).put("value", value).put("raw", raw));
    } catch (JSONException ignored) { }
  }

  static Parsed parse (String q) {
    Parsed p = new Parsed();
    for (String t : q.trim().split("\\s+")) {
      if (t.isEmpty()) continue;
      String low = t.toLowerCase(Locale.ROOT);
      String value = t.indexOf(':') > 0 ? t.substring(t.indexOf(':') + 1).replace("\"", "") : "";
      if ((low.startsWith("from:") || low.startsWith("with:")) && !value.isEmpty()) {
        p.people.add(value.toLowerCase(Locale.ROOT));
        chip(p, "person", value, t);
      } else if (low.startsWith("in:") && !value.isEmpty()) {
        p.folders.add(value.toLowerCase(Locale.ROOT));
        chip(p, "folder", value, t);
      } else if (low.startsWith("type:") && !value.isEmpty()) {
        p.types.addAll(Arrays.asList(value.toLowerCase(Locale.ROOT).split(",")));
        chip(p, "type", value, t);
      } else if (low.equals("has:file")) {
        p.hasFile = true;
        chip(p, "has", "file", t);
      } else if ((low.startsWith("after:") || low.startsWith("before:")) && !value.isEmpty()) {
        chip(p, low.startsWith("after:") ? "after" : "before", value, t);
      } else if (t.startsWith("-") && t.length() > 1) {
        p.exclude.add(low.substring(1));
      } else {
        for (Word w : words(t)) p.terms.add(w.word);
      }
    }
    return p;
  }

  // ------------------------------------------------------------------ searching

  private static final class Scored {
    final Doc doc;
    final double score;
    final JSONObject item;

    Scored (Doc doc, double score, JSONObject item) {
      this.doc = doc;
      this.score = score;
      this.item = item;
    }
  }

  private static JSONArray spans (List<int[]> spans) {
    JSONArray a = new JSONArray();
    for (int[] s : spans) a.put(new JSONArray().put(s[0]).put(s[1]));
    return a;
  }

  /** Up to ~140 characters of [body] around the first span, the spans moved with it. */
  private static String snippet (String body, List<int[]> spans, List<int[]> moved) {
    if (body.length() <= 140) {
      moved.addAll(spans);
      return body;
    }
    int first = body.length();
    for (int[] s : spans) first = Math.min(first, s[0]);
    if (spans.isEmpty()) first = 0;
    int start = Math.max(0, first - 40);
    while (start > 0 && Character.isLowSurrogate(body.charAt(start))) start--;
    int end = Math.min(body.length(), start + 140);
    while (end < body.length() && Character.isLowSurrogate(body.charAt(end))) end++;
    String lead = start > 0 ? "…" : "", tail = end < body.length() ? "…" : "";
    int shift = lead.length() - start;
    for (int[] s : spans) if (s[0] >= start && s[1] <= end) moved.add(new int[] {s[0] + shift, s[1] + shift});
    return lead + body.substring(start, end) + tail;
  }

  /**
   * The answer to [q]: every group with [limit] items, or the page of the one type in [types] from [cursor] (an
   * offset). [frecency]: how often each ref was opened, null for never.
   */
  static String answer (List<Doc> docs, String q, String types, int limit, String cursor, Map<String, Integer> frecency) {
    try {
      Parsed parsed = parse(q == null ? "" : q);
      Set<String> wanted = new HashSet<>();
      if (types != null && !types.isEmpty()) wanted.addAll(Arrays.asList(types.split(","))); else wanted.addAll(parsed.types);
      boolean single = wanted.size() == 1;
      int perGroup = Math.min(50, Math.max(1, limit > 0 ? limit : single ? Find.PAGE : Find.LIMIT));
      int offset = 0;
      if (single && cursor != null) {
        try {
          offset = Math.max(0, Integer.parseInt(cursor));
        } catch (NumberFormatException ignored) { }
      }
      List<Scored> scored = new ArrayList<>();
      for (Doc d : docs) {
        if (!wanted.isEmpty() && !wanted.contains(d.type)) continue;
        if (parsed.hasFile && !d.hasFile) continue;
        boolean people = true;
        for (String p : parsed.people) {
          boolean any = false;
          for (String name : d.people) any |= name.toLowerCase(Locale.ROOT).contains(p) || spelledIn(name.toLowerCase(Locale.ROOT), p);
          people &= any;
        }
        if (!people) continue;
        boolean inFolder = true;
        for (String f : parsed.folders) inFolder &= d.folder != null && d.folder.toLowerCase(Locale.ROOT).contains(f);
        if (!inFolder) continue;
        String hay = (d.title + " " + d.body + " " + d.keys).toLowerCase(Locale.ROOT);
        boolean excluded = false;
        for (String x : parsed.exclude) excluded |= hay.contains(x);
        if (excluded) continue;
        List<Word> titleWords = words(d.title), bodyWords = words(d.body), keyWords = words(d.keys);
        Set<String> why = new TreeSet<>();
        List<int[]> titleSpans = new ArrayList<>(), bodySpans = new ArrayList<>();
        double score = 0;
        boolean ok = true;
        int momentAt = -1;
        List<int[]> momentSpans = null;
        for (int i = 0; i < parsed.terms.size() && ok; i++) {
          String term = parsed.terms.get(i);
          boolean last = i == parsed.terms.size() - 1, hit = false;
          for (Word w : titleWords) {
            String how = match(term, w.word, last);
            if (how == null) continue;
            hit = true;
            titleSpans.add(new int[] {w.start, w.end});
            score += 3 * ("exact".equals(how) ? 1 : "prefix".equals(how) ? 0.8 : 0.6);
            if (!"exact".equals(how)) why.add(how);
          }
          for (Word w : bodyWords) {
            String how = match(term, w.word, last);
            if (how == null) continue;
            hit = true;
            bodySpans.add(new int[] {w.start, w.end});
            score += "exact".equals(how) ? 1 : "prefix".equals(how) ? 0.8 : 0.6;
            if (!"exact".equals(how)) why.add(how);
          }
          if (!hit) {
            for (Word w : keyWords) {
              if (match(term, w.word, last) == null) continue;
              hit = true;
              score += 1;
              why.add("alias");
            }
          }
          for (int l = 0; l < d.lines.size(); l++) {
            List<int[]> ls = new ArrayList<>();
            for (Word w : words(d.lines.get(l))) if (match(term, w.word, last) != null) ls.add(new int[] {w.start, w.end});
            if (ls.isEmpty()) continue;
            hit = true;
            score += 0.5;
            if (momentAt < 0) {
              momentAt = l;
              momentSpans = ls;
            }
          }
          ok = hit;
        }
        if (!ok || (parsed.terms.isEmpty() && parsed.chips.length() == 0)) continue;
        if (parsed.terms.isEmpty()) score = 1;
        if (!titleSpans.isEmpty()) why.add("title");
        score *= PRIOR[Arrays.asList(TYPES).indexOf(d.type)];
        score *= 1 + (frecency != null && frecency.get(d.ref) != null ? frecency.get(d.ref) : 0);
        JSONObject item = new JSONObject().put("type", d.type).put("kind", d.type).put("ref", d.ref).put("title", d.title)
          .put("why", new JSONArray(why)).put("deepLink", d.link).put("score", Math.round(score * 1000) / 1000.0).put("titleHighlights", spans(titleSpans));
        if (d.subtitle != null) item.put("subtitle", d.subtitle);
        if (d.at > 0) item.put("at", d.at);
        List<int[]> moved = new ArrayList<>();
        item.put("snippet", snippet(d.body, bodySpans, moved));
        item.put("highlights", spans(moved));
        for (Map.Entry<String, Object> e : d.extra.entrySet()) item.put(e.getKey(), e.getValue());
        if (momentAt >= 0) {
          List<int[]> mm = new ArrayList<>();
          String s = snippet(d.lines.get(momentAt), momentSpans, mm);
          item.put("moment", new JSONObject().put("t", d.lineAt.get(momentAt)[0]).put("snippet", s).put("highlights", spans(mm)));
        }
        scored.add(new Scored(d, score, item));
      }
      // Ties by ref: the same order every time, or pages would overlap.
      scored.sort((a, b) -> a.score != b.score ? Double.compare(b.score, a.score) : a.doc.ref.compareTo(b.doc.ref));
      List<JSONObject> groups = new ArrayList<>();
      final Map<String, Double> best = new HashMap<>();
      for (String type : TYPES) {
        List<Scored> xs = new ArrayList<>();
        for (Scored s : scored) if (s.doc.type.equals(type)) xs.add(s);
        if (xs.size() <= offset) continue;
        List<Scored> page = xs.subList(offset, Math.min(xs.size(), offset + perGroup));
        boolean more = xs.size() > offset + perGroup;
        best.put(type, page.get(0).score);
        JSONArray items = new JSONArray();
        for (Scored s : page) items.put(s.item);
        groups.add(new JSONObject().put("type", type).put("title", Find.groupTitle(type, false, type)).put("total", xs.size()).put("items", items)
          .put("more", more).put("cursor", more ? String.valueOf(offset + perGroup) : JSONObject.NULL));
      }
      groups.sort((a, b) -> Double.compare(best.get(b.optString("type")), best.get(a.optString("type"))));
      Object top = JSONObject.NULL;
      if (!groups.isEmpty()) top = groups.get(0).getJSONArray("items").get(0);
      return new JSONObject()
        .put("query", new JSONObject().put("text", q).put("terms", new JSONArray(parsed.terms)).put("filters", new JSONObject().put("types", new JSONArray(parsed.types)).put("hasFile", parsed.hasFile).put("chips", parsed.chips)))
        .put("groups", new JSONArray(groups)).put("topHit", top).put("tookMs", 1).toString();
    } catch (JSONException e) {
      return "{}";
    }
  }

  // ------------------------------------------------------------------ the demo's own things

  /** People, meetings, notes and the app's actions of the demo ([now]: Unix seconds); FakeBackend adds its chats, messages, folders, files and inbox. */
  static List<Doc> fixtures (long now) {
    List<Doc> docs = new ArrayList<>();
    String[][] people = {
      {"v_blake", "Blake Ito", "Блейк Ито", "Company A"},
      {"v_celeste", "Celeste Jarvis", "Селеста Джарвис", "6 meetings"},
      {"v_conrad", "Conrad Doyle", "Конрад Дойл", "Mapwise"},
      {"v_frederico", "Frederico Rios", "Фредерико Риос", "Mapwise"},
      {"v_ari", "Ari Basso", "Ари Бассо", "4 meetings"},
      {"v_anna", "Anna Kovacs", "Анна Ковач", "1 meeting"},
    };
    for (String[] p : people) {
      Doc d = new Doc(Find.PERSON, "person:" + p[0], p[1], p[3], "", "suslik://person/" + p[0], 0).put("personId", p[0]);
      d.keys = p[2];
      d.people.add(p[1]);
      docs.add(d);
    }
    Doc pitch = new Doc(Find.MEETING, "meeting:demo-meeting-1", "Meeting 1", "Blake Ito",
      "Blake asked for the summary; checkpoint one comes first.", "suslik://meeting/demo-meeting-1", now - 86400).put("meetingId", "demo-meeting-1");
    pitch.people.add("Blake Ito");
    pitch.line(96, "Line 1.")
      .line(602, "Checkpoint one comes first, then the rest.")
      .line(754, "Line 3.");
    docs.add(pitch);
    Doc startup = new Doc(Find.MEETING, "meeting:demo-startup", "Meeting 2", "Owen, Celeste Jarvis",
      "Summary 2.", "suslik://meeting/demo-startup", now - 3600).put("meetingId", "demo-startup");
    startup.people.addAll(Arrays.asList("Owen", "Celeste Jarvis"));
    startup.line(3915, "Line 4.");
    docs.add(startup);
    Doc inkind = new Doc(Find.MEETING, "meeting:demo-inkind", "Meeting 3", "Maria",
      "Summary 3.", "suslik://meeting/demo-inkind", now - 14400).put("meetingId", "demo-inkind");
    inkind.people.add("Maria");
    docs.add(inkind);
    String[][] notes = {
      {"People/Blake Ito.md", "Works at Company A."},
      {"Projects/Note 2.md", "Note 2: Company A, Company B, Company C."},
      {"Travel/Varmond.md", "Strand, the Casa Exemplo hotel, tram 12 early in the morning, cinnamon buns by the quay."},
    };
    for (String[] n : notes) {
      String file = n[0].substring(n[0].lastIndexOf('/') + 1).replace(".md", ""), dir = n[0].substring(0, n[0].lastIndexOf('/'));
      docs.add(new Doc(Find.NOTE, "note:" + n[0], file, dir, n[1], "suslik://note/" + n[0].replace(" ", "%20"), now - 200000).put("path", n[0]));
    }
    String[][] actions = {
      {"new-chat", "New chat", "suslik://chat/new"}, {"new-folder", "New folder", "suslik://folder/new"},
      {"inbox", "Inbox", "suslik://inbox"}, {"meetings", "Meetings", "suslik://meetings"},
      {"people", "People", "suslik://people"}, {"notes", "Notes", "suslik://notes"},
      {"files", "Files", "suslik://files"}, {"settings", "Settings", "suslik://settings"},
      {"settings-notifications", "Settings › Notifications", "suslik://settings/notifications"},
      {"settings-appearance", "Settings › Appearance", "suslik://settings/appearance"},
      {"settings-devices", "Settings › Devices", "suslik://settings/devices"},
      {"settings-updates", "Settings › Updates", "suslik://settings/updates"},
    };
    for (String[] a : actions) {
      Doc d = new Doc(Find.ACTION, "action:" + a[0], a[1], null, "", a[2], 0);
      // Found by its name in either of the app's languages (as the app shows it), no other words.
      String ru = Find.actionTitleRu(a[0]);
      d.keys = ru == null ? "" : ru;
      docs.add(d);
    }
    return docs;
  }
}
