/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Universal search (the chat list's header search): the gateway's GET /api/v1/find (docs/API.md "Find (universal
 * search)") as requests, parsed results, "Show all" pages merged into their group, the removable filter chips, the
 * "why" hint, recent searches and where a result opens. Pure, JVM-tested (FindTest); drawn by ui/SusFind.
 */
// feature: search.universal
public final class Find {
  private Find () { }

  public static final String PATH = "/api/v1/find";
  public static final String OPENED_PATH = "/api/v1/find/opened";
  /** Typing pauses this long before a request goes out. */
  public static final long DEBOUNCE_MS = 220;
  /** Items per group on the first page; a "Show all" page asks for this many of one type. */
  public static final int LIMIT = 5, PAGE = 20;

  public static final String PERSON = "person", FOLDER = "folder", CHAT = "chat", MEETING = "meeting", FILE = "file",
    NOTE = "note", INBOX = "inbox", MESSAGE = "message", ACTION = "action";

  // ------------------------------------------------------------------ requests

  static String enc (String s) {
    try {
      return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
    } catch (java.io.UnsupportedEncodingException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The first page for [query]: every group, LIMIT each. */
  public static String path (String query) {
    return PATH + "?q=" + enc(query.trim()) + "&limit=" + LIMIT;
  }

  /** The next page of one group ("Show all", then "Show more"): its type and cursor. */
  public static String pagePath (String query, String type, String cursor) {
    StringBuilder b = new StringBuilder(PATH).append("?q=").append(enc(query.trim())).append("&types=").append(enc(type)).append("&limit=").append(PAGE);
    if (cursor != null && !cursor.isEmpty()) b.append("&cursor=").append(enc(cursor));
    return b.toString();
  }

  public static String openedBody (String ref) {
    try {
      return new JSONObject().put("ref", ref == null ? "" : ref).toString();
    } catch (org.json.JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * Debounce and stale answers: each keystroke takes a new number; a timer or an answer that comes back with an
   * older number is dropped (the request itself cannot be recalled, its answer is ignored).
   */
  public static final class Requests {
    private long seq;
    private String query = "";

    /** The query changed: the number its timer and request carry. */
    public synchronized long begin (String q) {
      query = q == null ? "" : q.trim();
      return ++seq;
    }

    /** Nothing in flight counts any more (search closed). */
    public synchronized void cancel () {
      seq++;
      query = "";
    }

    public synchronized boolean isCurrent (long n) {
      return n == seq;
    }

    public synchronized String query () {
      return query;
    }
  }

  // ------------------------------------------------------------------ results

  /** A transcript moment inside a meeting result: [t] seconds in, its own snippet. */
  public static final class Moment {
    public final double t;
    public final String snippet;
    public final int[][] highlights;

    Moment (double t, String snippet, int[][] highlights) {
      this.t = t;
      this.snippet = snippet;
      this.highlights = highlights;
    }
  }

  public static final class Item {
    public final String type, kind, ref, title, subtitle, snippet, deepLink, emoji;
    public final int[][] highlights, titleHighlights;
    public final List<String> why;
    /** Unix seconds, 0 for none. */
    public final long at;
    public final double score;
    public final long chatId, messageId, size;
    public final String meetingId, personId, fileId, mime, path;
    /** "line" items (older gateways): seconds into the meeting; -1 for none. */
    public final double t;
    /** Meetings: the best transcript moment, or null. */
    public final Moment moment;

    Item (JSONObject o) {
      kind = o.optString("kind", o.optString("type", ""));
      type = "line".equals(kind) ? MEETING : o.optString("type", kind);
      ref = o.optString("ref", "");
      title = str(o, "title");
      subtitle = str(o, "subtitle");
      snippet = str(o, "snippet");
      deepLink = str(o, "deepLink");
      emoji = str(o, "emoji");
      highlights = ranges(o.optJSONArray("highlights"), snippet.length());
      titleHighlights = ranges(o.optJSONArray("titleHighlights"), title.length());
      List<String> w = new ArrayList<>();
      JSONArray wa = o.optJSONArray("why");
      if (wa != null) for (int i = 0; i < wa.length(); i++) w.add(wa.optString(i));
      why = Collections.unmodifiableList(w);
      at = o.optLong("at", 0);
      score = o.optDouble("score", 0);
      chatId = o.optLong("chatId", 0);
      messageId = o.optLong("messageId", 0);
      size = o.optLong("size", 0);
      meetingId = str(o, "meetingId");
      personId = str(o, "personId");
      fileId = str(o, "fileId");
      mime = str(o, "mime");
      path = str(o, "path");
      t = o.has("t") && !o.isNull("t") ? o.optDouble("t", -1) : -1;
      JSONObject m = o.optJSONObject("moment");
      if (m != null && m.has("t")) {
        String ms = str(m, "snippet");
        moment = new Moment(Math.max(0, m.optDouble("t", 0)), ms, ranges(m.optJSONArray("highlights"), ms.length()));
      } else {
        moment = null;
      }
    }

    /** A transcript line from an older gateway ("line" items, before moments rolled up into their meeting). */
    public boolean isLine () {
      return "line".equals(kind);
    }
  }

  private static String str (JSONObject o, String key) {
    return o.isNull(key) ? "" : o.optString(key, "");
  }

  public static final class Group {
    public final String type, title;
    public final int total;
    public final boolean more;
    public final String cursor;
    public final List<Item> items;

    Group (String type, String title, int total, boolean more, String cursor, List<Item> items) {
      this.type = type;
      this.title = title;
      this.total = total;
      this.more = more;
      this.cursor = cursor;
      this.items = Collections.unmodifiableList(items);
    }
  }

  /** A filter the server read from the query (from:owen, in:"…", type:…, after:…): shown as a removable chip. */
  public static final class Chip {
    public final String kind, value, raw;

    Chip (String kind, String value, String raw) {
      this.kind = kind;
      this.value = value;
      this.raw = raw;
    }
  }

  public static final class Result {
    public final String text;
    public final List<Chip> chips;
    public final List<Group> groups;
    public final Item topHit;
    public final long tookMs;

    Result (String text, List<Chip> chips, List<Group> groups, Item topHit, long tookMs) {
      this.text = text;
      this.chips = Collections.unmodifiableList(chips);
      this.groups = Collections.unmodifiableList(groups);
      this.topHit = topHit;
      this.tookMs = tookMs;
    }

    public boolean isEmpty () {
      if (topHit != null) return false;
      for (Group g : groups) if (!g.items.isEmpty()) return false;
      return true;
    }

    public Group group (String type) {
      for (Group g : groups) if (g.type.equals(type)) return g;
      return null;
    }

    /** A group's rows as shown: without the top hit (it is shown once, above the groups). */
    public List<Item> shown (Group g) {
      if (topHit == null) return g.items;
      List<Item> out = new ArrayList<>(g.items.size());
      for (Item i : g.items) if (!i.ref.equals(topHit.ref)) out.add(i);
      return out;
    }
  }

  /** Highlight ranges as [start, end) inside a text of [length]: clamped, sorted, overlaps merged, empty dropped. */
  public static int[][] ranges (JSONArray a, int length) {
    if (a == null || a.length() == 0) return new int[0][];
    List<int[]> list = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) {
      JSONArray r = a.optJSONArray(i);
      if (r == null || r.length() < 2) continue;
      int s = Math.max(0, r.optInt(0, -1)), e = Math.min(length, r.optInt(1, -1));
      if (r.optInt(0, -1) < 0 || e <= s) continue;
      list.add(new int[] {s, e});
    }
    list.sort(Comparator.comparingInt(x -> x[0]));
    List<int[]> merged = new ArrayList<>();
    for (int[] r : list) {
      int[] last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
      if (last != null && r[0] <= last[1]) last[1] = Math.max(last[1], r[1]);
      else merged.add(r);
    }
    return merged.toArray(new int[0][]);
  }

  /** The best group first, as the server ordered them; empty groups dropped. */
  public static Result parse (String json) throws org.json.JSONException {
    JSONObject o = new JSONObject(json);
    JSONObject query = o.optJSONObject("query");
    String text = query != null ? str(query, "text") : "";
    List<Chip> chips = new ArrayList<>();
    JSONObject filters = query != null ? query.optJSONObject("filters") : null;
    JSONArray ca = filters != null ? filters.optJSONArray("chips") : null;
    if (ca != null) {
      for (int i = 0; i < ca.length(); i++) {
        JSONObject c = ca.optJSONObject(i);
        if (c == null) continue;
        String raw = str(c, "raw"), value = str(c, "value");
        if (raw.isEmpty() && value.isEmpty()) continue;
        chips.add(new Chip(str(c, "kind"), value.isEmpty() ? raw : value, raw));
      }
    }
    List<Group> groups = new ArrayList<>();
    JSONArray ga = o.optJSONArray("groups");
    if (ga != null) {
      for (int i = 0; i < ga.length(); i++) {
        JSONObject g = ga.optJSONObject(i);
        if (g == null) continue;
        List<Item> items = items(g.optJSONArray("items"));
        if (items.isEmpty()) continue;
        String type = str(g, "type");
        Group merged = null;
        for (int k = 0; k < groups.size(); k++) {
          if (groups.get(k).type.equals(type)) { // old gateways: "line" items in their own group -> with meetings
            Group prev = groups.get(k);
            merged = new Group(type, prev.title, prev.total + g.optInt("total", items.size()), prev.more || g.optBoolean("more"), prev.cursor, concat(prev.items, items));
            groups.set(k, merged);
          }
        }
        if (merged == null) {
          String c = str(g, "cursor");
          groups.add(new Group(type, str(g, "title"), Math.max(g.optInt("total", items.size()), items.size()), g.optBoolean("more", false) && !c.isEmpty(), c, items));
        }
      }
    }
    JSONObject th = o.optJSONObject("topHit");
    Item top = th != null ? new Item(th) : null;
    return new Result(text, chips, groups, top != null && !top.ref.isEmpty() ? top : null, o.optLong("tookMs", 0));
  }

  private static List<Item> items (JSONArray a) {
    List<Item> out = new ArrayList<>();
    if (a == null) return out;
    Set<String> seen = new LinkedHashSet<>();
    for (int i = 0; i < a.length(); i++) {
      JSONObject j = a.optJSONObject(i);
      if (j == null) continue;
      Item it = new Item(j);
      if (it.ref.isEmpty() || !seen.add(it.ref)) continue;
      out.add(it);
    }
    return out;
  }

  private static List<Item> concat (List<Item> a, List<Item> b) {
    List<Item> out = new ArrayList<>(a);
    Set<String> seen = new LinkedHashSet<>();
    for (Item i : a) seen.add(i.ref);
    for (Item i : b) if (seen.add(i.ref)) out.add(i);
    return out;
  }

  /** [base] with the page of group [type] (a "Show all"/"Show more" answer) appended: new items, the page's cursor. */
  public static Result appendPage (Result base, String type, String pageJson) throws org.json.JSONException {
    Result page = parse(pageJson);
    Group got = page.group(type);
    List<Group> groups = new ArrayList<>(base.groups);
    for (int k = 0; k < groups.size(); k++) {
      Group g = groups.get(k);
      if (!g.type.equals(type)) continue;
      if (got == null) {
        groups.set(k, new Group(g.type, g.title, g.items.size(), false, "", g.items));
      } else {
        List<Item> items = concat(g.items, got.items);
        boolean grew = items.size() > g.items.size();
        groups.set(k, new Group(g.type, g.title, Math.max(g.total, items.size()), got.more && grew, got.cursor, items));
      }
    }
    return new Result(base.text, base.chips, groups, base.topHit, base.tookMs);
  }

  // ------------------------------------------------------------------ chips, hints, titles

  /** The query without the chip's text (its raw form as typed), spaces tidied. */
  public static String removeChip (String query, Chip chip) {
    if (query == null) return "";
    String raw = chip.raw;
    String out = query;
    if (!raw.isEmpty()) {
      int i = indexOfToken(out, raw);
      if (i < 0) i = indexOfToken(out.toLowerCase(Locale.ROOT), raw.toLowerCase(Locale.ROOT));
      if (i >= 0) out = out.substring(0, i) + out.substring(i + raw.length());
    }
    return out.trim().replaceAll("\\s{2,}", " ");
  }

  /** Where [token] stands as a whole word in [s] (spaces or the ends around it), else -1. */
  private static int indexOfToken (String s, String token) {
    int from = 0;
    while (true) {
      int i = s.indexOf(token, from);
      if (i < 0) return -1;
      int e = i + token.length();
      boolean startOk = i == 0 || Character.isWhitespace(s.charAt(i - 1));
      boolean endOk = e == s.length() || Character.isWhitespace(s.charAt(e));
      if (startOk && endOk) return i;
      from = i + 1;
    }
  }

  /** A chip's label: "From: owen", "In: Folder 1", "Type: meeting", "After: 2026-10". */
  public static String chipLabel (Chip c, boolean ru) {
    String v = c.value;
    switch (c.kind) {
      case "person": return (ru ? "С: " : "With: ") + v;
      case "folder": return (ru ? "В папке: " : "In: ") + v;
      case "type": return (ru ? "Тип: " : "Type: ") + typeName(v, ru);
      case "has": return "file".equals(v) ? (ru ? "С файлами" : "Has file") : (ru ? "Есть: " : "Has: ") + v;
      case "after": return (ru ? "После " : "After ") + v;
      case "before": return (ru ? "До " : "Before ") + v;
      case "date": return v;
      default: return c.raw.isEmpty() ? v : c.raw;
    }
  }

  private static String typeName (String list, boolean ru) {
    StringBuilder b = new StringBuilder();
    for (String t : list.split(",")) {
      if (t.trim().isEmpty()) continue;
      if (b.length() > 0) b.append(", ");
      b.append(groupTitle(t.trim(), ru, null).toLowerCase(ru ? new Locale("ru") : Locale.ROOT));
    }
    return b.length() > 0 ? b.toString() : list;
  }

  /** A small hint saying the match was not literal: the keyboard layout, the other script, a typo. Null for none. */
  public static String whyHint (Item item, boolean ru) {
    if (item == null) return null;
    List<String> w = item.why;
    if (w.contains("layout")) return ru ? "раскладка" : "layout";
    if (w.contains("translit")) return ru ? "транслит" : "translit";
    if (w.contains("typo")) return ru ? "опечатка" : "typo";
    return null;
  }

  /** A section's title in the app's language; [fallback] (the server's) for a type the app does not know. */
  public static String groupTitle (String type, boolean ru, String fallback) {
    switch (type) {
      case PERSON: return ru ? "Люди" : "People";
      case FOLDER: return ru ? "Папки" : "Folders";
      case CHAT: return ru ? "Чаты" : "Chats";
      case MEETING: return ru ? "Встречи" : "Meetings";
      case FILE: return ru ? "Файлы" : "Files";
      case NOTE: return ru ? "Заметки" : "Notes";
      case INBOX: return ru ? "Входящие" : "Inbox";
      case MESSAGE: return ru ? "Сообщения" : "Messages";
      case ACTION: return ru ? "Действия" : "Actions";
      default: return fallback != null && !fallback.isEmpty() ? fallback : type;
    }
  }

  private static final String[][] ACTIONS_RU = {
    {"new-chat", "Новый чат"}, {"new-folder", "Новая папка"}, {"inbox", "Входящие"}, {"meetings", "Встречи"},
    {"people", "Люди"}, {"notes", "Заметки"}, {"files", "Файлы"}, {"settings", "Настройки"},
    {"settings-notifications", "Настройки уведомлений"}, {"settings-appearance", "Оформление"},
    {"settings-read-aloud", "Чтение вслух"}, {"settings-devices", "Устройства"}, {"settings-passkeys", "Ключи доступа"},
    {"settings-secrets", "Секреты и платежи"}, {"settings-updates", "Обновления"}, {"settings-diagnostics", "Диагностика"},
  };

  /** An item's title as shown: the apps' own actions in Russian when the app is (the server names them in English). */
  public static String title (Item item, boolean ru) {
    if (ru && ACTION.equals(item.type) && item.ref.startsWith("action:")) {
      String t = actionTitleRu(item.ref.substring("action:".length()));
      if (t != null) return t;
    }
    return item.title;
  }

  /** An app action's title in Russian ("new-chat" → "Новый чат"), null for one the app does not know. */
  static String actionTitleRu (String id) {
    for (String[] a : ACTIONS_RU) if (a[0].equals(id)) return a[1];
    return null;
  }

  /** The server's "You" / "Суслик" for messages, in the app's language. */
  public static String subtitle (Item item, boolean ru) {
    if (MESSAGE.equals(item.type) && "You".equals(item.subtitle)) return ru ? "Вы" : "You";
    return item.subtitle;
  }

  /** "m:ss" or "h:mm:ss" for a moment [seconds] into a meeting. */
  public static String clock (double seconds) {
    long s = (long) Math.max(0, Math.floor(seconds));
    long h = s / 3600, m = (s % 3600) / 60, r = s % 60;
    return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, r) : String.format(Locale.ROOT, "%d:%02d", m, r);
  }

  /** A line of text with its highlighted ranges. */
  public static final class Line {
    public final String text;
    public final int[][] ranges;

    Line (String text, int[][] ranges) {
      this.text = text;
      this.ranges = ranges;
    }
  }

  /** At most this many characters before the first match stay in a one-line snippet. */
  static final int LEAD = 24;

  /**
   * [text] cut so its first match shows on one line: from a word start at most LEAD characters before it, with "…"
   * in front when cut; ranges shifted along (those cut off dropped).
   */
  public static Line focus (String text, int[][] ranges) {
    if (ranges.length == 0 || ranges[0][0] <= LEAD) return new Line(text, ranges);
    int first = ranges[0][0];
    int start = first - LEAD;
    int sp = text.indexOf(' ', start);
    if (sp >= 0 && sp < first) start = sp + 1;
    String out = "…" + text.substring(start);
    int shift = 1 - start;
    List<int[]> moved = new ArrayList<>();
    for (int[] r : ranges) if (r[0] >= start) moved.add(new int[] {r[0] + shift, r[1] + shift});
    return new Line(out, moved.toArray(new int[0][]));
  }

  private static Line prefixed (String prefix, Line l) {
    if (prefix.isEmpty()) return l;
    int[][] r = new int[l.ranges.length][];
    for (int i = 0; i < r.length; i++) r[i] = new int[] {l.ranges[i][0] + prefix.length(), l.ranges[i][1] + prefix.length()};
    return new Line(prefix + l.text, r);
  }

  /**
   * The row's second line: the snippet around the match (a message's "You: …", a transcript line's "1:05 · …"), else
   * the server's subtitle (a meeting's people, a file's type, a note's folder).
   */
  public static Line subtitleLine (Item item, boolean ru) {
    Line snip = item.snippet.isEmpty() ? null : focus(item.snippet, item.highlights);
    String sub = subtitle(item, ru);
    if (MESSAGE.equals(item.type)) {
      String p = sub.isEmpty() ? "" : sub + ": ";
      return snip != null ? prefixed(p, snip) : new Line(sub, new int[0][]);
    }
    if (item.isLine()) {
      String p = (item.t >= 0 ? clock(item.t) : sub) + " · ";
      return snip != null ? prefixed(p, snip) : new Line(item.t >= 0 ? clock(item.t) : sub, new int[0][]);
    }
    if (snip != null) return snip;
    return new Line(sub, new int[0][]);
  }

  /** The moment line under a meeting, focused on its match, highlights shifted after "at 12:34 · ". */
  public static Line momentText (Moment m, boolean ru) {
    String head = (ru ? "на " : "at ") + clock(m.t);
    if (m.snippet.isEmpty()) return new Line(head, new int[0][]);
    return prefixed(head + " · ", focus(m.snippet, m.highlights));
  }

  // ------------------------------------------------------------------ opening

  /** What opening [item] does: its deep link, or one built from its fields when the link is missing or unknown. */
  public static SusLink link (Item item) {
    SusLink l = SusLink.parse(item.deepLink);
    if (l != null) return l;
    switch (item.type) {
      case CHAT: return item.chatId > 0 ? SusLink.chat(item.chatId, 0) : null;
      case MESSAGE: return item.chatId > 0 ? SusLink.chat(item.chatId, item.messageId) : null;
      case MEETING: return item.meetingId.isEmpty() ? null : SusLink.meetingAt(item.meetingId, item.t > 0 ? item.t : 0);
      case PERSON: return !item.personId.isEmpty() ? SusLink.person(item.personId) : !item.path.isEmpty() ? SusLink.note(item.path) : null;
      case NOTE: return item.path.isEmpty() ? null : SusLink.note(item.path);
      case FILE: return item.fileId.isEmpty() ? null : SusLink.file(item.fileId);
      default: return null;
    }
  }

  /** The meeting at its moment (the secondary line under a meeting result). */
  public static SusLink momentLink (Item item) {
    SusLink l = link(item);
    if (item.moment == null || l == null || l.kind != SusLink.Kind.MEETING || l.id == null) return l;
    return SusLink.meetingAt(l.id, item.moment.t);
  }

  /** suslik://settings/<page> names from the gateway, as the app's own settings pages are called. */
  public static String settingsPage (String page) {
    if (page == null) return null;
    switch (page) {
      case "appearance": return "themes";
      case "secrets": return "secure";
      case "diagnostics": return "notifications"; // push and connection health live there
      default: return page;
    }
  }

  // ------------------------------------------------------------------ recent searches

  /** Recent searches, newest first: the same text (any case) once, at most MAX. */
  public static final class Recents {
    public static final int MAX = 10;
    private final List<String> list = new ArrayList<>();

    public static Recents parse (String json) {
      Recents r = new Recents();
      if (json == null || json.isEmpty()) return r;
      try {
        JSONArray a = new JSONArray(json);
        for (int i = a.length() - 1; i >= 0; i--) r.add(a.optString(i));
      } catch (Exception ignored) { }
      return r;
    }

    public String toJson () {
      return new JSONArray(list).toString();
    }

    public List<String> list () {
      return Collections.unmodifiableList(list);
    }

    public void add (String q) {
      String s = q == null ? "" : q.trim().replaceAll("\\s+", " ");
      if (s.length() < 2) return;
      remove(s);
      list.add(0, s);
      while (list.size() > MAX) list.remove(list.size() - 1);
    }

    public void remove (String q) {
      if (q == null) return;
      String s = q.trim();
      list.removeIf(x -> x.equalsIgnoreCase(s));
    }

    public void clear () {
      list.clear();
    }
  }
}
