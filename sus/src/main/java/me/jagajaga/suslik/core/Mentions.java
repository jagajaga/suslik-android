/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * @-mentions in the composer (gateway docs/MENTIONS.md): when an "@" opens the picker and what it searches for, the
 * gateway's GET /api/v1/mentions as a request and parsed rows, the composer's atomic tokens (a link span with a
 * {@link #COMPOSER_PREFIX} URL over "@Label") and how they turn into the send body's `mentions` (UTF-16 offsets over the
 * text), and how a message's mentions are drawn: each range becomes a markdown link to its deep link before the
 * message's markdown is parsed. Pure, JVM-tested (MentionsTest); drawn by ui/SusMentions and InlineSearchContext.
 */
// feature: chat.mentions
public final class Mentions {
  private Mentions () { }

  public static final String PATH = "/api/v1/mentions";
  /** Typing pauses this long before a request goes out. */
  public static final long DEBOUNCE_MS = 160;
  public static final int LIMIT = 8;
  /** The longest query the picker follows; past it the "@" is just text. */
  public static final int MAX_QUERY = 64;
  /** A label longer than this is cut (the gateway takes 1–120 characters). */
  public static final int MAX_LABEL = 120;
  /** The gateway takes at most this many mentions per message. */
  public static final int MAX_MENTIONS = 50;

  public static final String PERSON = "person", MEETING = "meeting", CHAT = "chat", FILE = "file", NOTE = "note",
    FOLDER = "folder", INBOX = "inbox";
  /** The chip row, in order (null = all). */
  public static final List<String> TYPES = Collections.unmodifiableList(java.util.Arrays.asList(PERSON, MEETING, CHAT, FILE, NOTE, FOLDER, INBOX));

  /** The composer token's link: never shown, never sent; the engine turns it into a mention. */
  public static final String COMPOSER_PREFIX = "suslik://mention/";

  // ------------------------------------------------------------------ the trigger

  /** An "@" the picker follows: where it is, the query after it (to the caret), and a type typed as a prefix. */
  public static final class Trigger {
    /** Index of the "@". */
    public final int start;
    /** The caret: the token replaces [start, end). */
    public final int end;
    /** What follows "@" up to the caret, as typed. */
    public final String raw;
    /** The search text (the type prefix taken off). */
    public final String query;
    /** A type typed as a prefix ("@meeting:", "@встр:"), or null. */
    public final String type;

    Trigger (int start, int end, String raw, String query, String type) {
      this.start = start;
      this.end = end;
      this.raw = raw;
      this.query = query;
      this.type = type;
    }
  }

  /**
   * The "@" the caret is in the query of, or null: an "@" at the start or after whitespace or an opening mark, not
   * after a letter, digit, ".", "_" or "@" (e-mail addresses, handles), not in inline code or a code fence, not inside
   * an existing token ([tokens]: [start, end) pairs). The query runs to the caret on one line, at most
   * {@link #MAX_QUERY} characters, single spaces allowed (names), never two in a row or a leading one.
   */
  public static Trigger trigger (String text, int cursor, int[][] tokens) {
    if (text == null || cursor <= 0 || cursor > text.length()) return null;
    int at = -1;
    for (int i = cursor - 1; i >= 0 && i >= cursor - 1 - MAX_QUERY; i--) {
      char c = text.charAt(i);
      if (c == '\n') return null;
      if (c == '@') {
        at = i;
        break;
      }
    }
    if (at < 0) return null;
    if (tokens != null) {
      for (int[] t : tokens) {
        if (t == null || t.length < 2) continue;
        if (at >= t[0] && at < t[1]) return null;
        if (cursor > t[0] && cursor < t[1]) return null;
        if (t[0] > at && t[0] < cursor) return null; // a token between the "@" and the caret
      }
    }
    if (at > 0 && !opensMention(text.charAt(at - 1))) return null;
    String raw = text.substring(at + 1, cursor);
    if (raw.startsWith(" ") || raw.contains("  ") || raw.indexOf('@') >= 0 || raw.indexOf('\t') >= 0) return null;
    if (inCode(text, at)) return null;
    String type = null;
    String query = raw;
    int colon = raw.indexOf(':');
    if (colon > 0) {
      String t = typeAlias(raw.substring(0, colon));
      if (t != null) {
        type = t;
        query = raw.substring(colon + 1).replaceFirst("^ +", "");
      }
    }
    return new Trigger(at, cursor, raw, query, type);
  }

  /** May an "@" after [c] open the picker? Whitespace and opening marks yes; letters, digits, ".", "_", "@" no. */
  static boolean opensMention (char c) {
    if (Character.isWhitespace(c)) return true;
    return "([{«\"'“„‘‹—–-".indexOf(c) >= 0;
  }

  /** Is [at] inside inline code (an odd number of backticks before it on its line) or a ``` fence? */
  static boolean inCode (String text, int at) {
    int lineStart = text.lastIndexOf('\n', at - 1) + 1;
    int ticks = 0;
    for (int i = lineStart; i < at; i++) if (text.charAt(i) == '`') ticks++;
    if (ticks % 2 == 1) return true;
    int fences = 0;
    int pos = 0;
    while (pos < lineStart) {
      int nl = text.indexOf('\n', pos);
      if (nl < 0 || nl >= lineStart) nl = lineStart;
      String line = text.substring(pos, nl).trim();
      if (line.startsWith("```") || line.startsWith("~~~")) fences++;
      pos = nl + 1;
    }
    return fences % 2 == 1;
  }

  /**
   * The type a typed prefix ("meeting:", "m:", "встр:") picks, as the gateway reads it (src/mentions.js): the type's id,
   * or the start of the type's own name as the chips and search show it in one of the app's languages
   * ({@link Find#groupTitle}: "Meetings", "Встречи"), when no other type's name starts so. Null when it is none.
   */
  public static String typeAlias (String word) {
    String w = word == null ? "" : word.trim().toLowerCase(Locale.ROOT);
    if (w.isEmpty()) return null;
    if (TYPES.contains(w)) return w;
    String found = null;
    for (String t : TYPES) {
      for (boolean ru : new boolean[] {false, true}) {
        if (!Find.groupTitle(t, ru, t).toLowerCase(Locale.ROOT).startsWith(w)) continue;
        if (found != null && !found.equals(t)) return null; // "f": Files and Folders
        found = t;
      }
    }
    return found;
  }

  // ------------------------------------------------------------------ the picker

  /** GET /api/v1/mentions for the query (type: the chip or the typed prefix; chatId: the chat written in). */
  public static String path (String query, String type, long chatId) {
    StringBuilder b = new StringBuilder(PATH).append("?q=").append(Find.enc(query == null ? "" : query.trim())).append("&limit=").append(LIMIT);
    if (type != null && !type.isEmpty()) b.append("&type=").append(Find.enc(type));
    if (chatId > 0) b.append("&chatId=").append(chatId);
    return b.toString();
  }

  /** One row of the picker. */
  public static final class Item {
    public final String type, ref, label, title, subtitle, snippet, deepLink, emoji, context;
    public final int[][] titleHighlights;
    /** Seconds into a meeting to mention it at, -1 for none. */
    public final long t;
    /** Unix seconds, 0 for none. */
    public final long at;

    Item (JSONObject o) {
      type = str(o, "type");
      ref = str(o, "ref");
      title = str(o, "title");
      String l = str(o, "label");
      label = cleanLabel(l.isEmpty() ? title : l);
      subtitle = str(o, "subtitle");
      JSONObject m = o.optJSONObject("moment");
      String ms = m != null ? str(m, "snippet") : "";
      snippet = !ms.isEmpty() ? ms : str(o, "snippet");
      deepLink = str(o, "deepLink");
      emoji = str(o, "emoji");
      context = str(o, "context");
      titleHighlights = ranges(o.optJSONArray("titleHighlights"), title.length());
      long tt = o.has("t") && !o.isNull("t") ? (long) Math.floor(o.optDouble("t", -1)) : -1;
      t = MEETING.equals(type) ? tt : -1;
      at = o.optLong("at", 0);
    }

    public Item (String type, String ref, String label, String title, String subtitle) {
      this.type = type;
      this.ref = ref;
      this.label = cleanLabel(label);
      this.title = title;
      this.subtitle = subtitle == null ? "" : subtitle;
      this.snippet = "";
      this.deepLink = deepLink(ref, -1);
      this.emoji = "";
      this.context = "";
      this.titleHighlights = new int[0][];
      this.t = -1;
      this.at = 0;
    }

    /** The line under the title: the moment or match (snippet) when there is one, else the subtitle. */
    public String detail () {
      return !snippet.isEmpty() ? snippet : subtitle;
    }
  }

  /** The picker's answer. */
  public static final class Result {
    public final String query;
    /** The type in force (chip or typed prefix), null for all. */
    public final String type;
    /** What this account can mention (the chips). */
    public final List<String> types;
    public final List<Item> items;

    Result (String query, String type, List<String> types, List<Item> items) {
      this.query = query;
      this.type = type;
      this.types = types;
      this.items = items;
    }
  }

  public static Result parse (String json) throws JSONException {
    JSONObject o = new JSONObject(json);
    JSONObject q = o.optJSONObject("query");
    String query = q != null ? str(q, "text") : "";
    String type = q != null && !q.isNull("type") ? q.optString("type", null) : null;
    if (type != null && type.isEmpty()) type = null;
    List<String> types = new ArrayList<>();
    JSONArray ta = o.optJSONArray("types");
    if (ta != null) {
      for (int i = 0; i < ta.length(); i++) if (TYPES.contains(ta.optString(i))) types.add(ta.optString(i));
    } else {
      types.addAll(TYPES);
    }
    List<Item> items = new ArrayList<>();
    JSONArray ia = o.optJSONArray("items");
    Set<String> seen = new HashSet<>();
    if (ia != null) {
      for (int i = 0; i < ia.length(); i++) {
        JSONObject it = ia.optJSONObject(i);
        if (it == null) continue;
        Item item = new Item(it);
        if (item.ref.isEmpty() || item.label.isEmpty() || refType(item.ref) == null) continue;
        if (!seen.add(item.ref + "@" + item.t)) continue;
        items.add(item);
      }
    }
    return new Result(query, type, Collections.unmodifiableList(types), Collections.unmodifiableList(items));
  }

  /**
   * When a query with a space finds nothing, the next word will not help: "owen " after "owen" found nothing closes
   * the picker (the owner is writing on). Keeps what found nothing for one "@".
   */
  public static final class Session {
    private final Set<String> empty = new HashSet<>();
    private int start = -1;

    /** The picker follows a new "@" at [start]: forget the old one's answers. */
    public void at (int start) {
      if (start != this.start) {
        empty.clear();
        this.start = start;
      }
    }

    public void found (String query, int count) {
      if (count == 0) empty.add(norm(query));
    }

    /** Should the picker stay open for [query]? */
    public boolean keepOpen (String query) {
      if (query == null || !query.endsWith(" ")) return true;
      return !empty.contains(norm(query));
    }

    private static String norm (String q) {
      return q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
    }
  }

  // ------------------------------------------------------------------ mentions

  /** A mention in a message: a stable ref, the label at the time, the range "@label" in the text (UTF-16 units). */
  public static final class Mention {
    public final String type, ref, label, deepLink;
    public final int offset, length;
    /** Meetings: seconds into the recording, -1 for none. */
    public final long t;

    public Mention (String ref, String label, int offset, int length, long t, String deepLink) {
      this.ref = ref;
      this.type = refType(ref);
      this.label = label;
      this.offset = offset;
      this.length = length;
      this.t = MEETING.equals(type) ? t : -1;
      this.deepLink = deepLink != null && !deepLink.isEmpty() ? deepLink : Mentions.deepLink(ref, this.t);
    }

    public Mention at (int newOffset) {
      return new Mention(ref, label, newOffset, length, t, deepLink);
    }

    @Override
    public String toString () {
      return ref + "@" + offset + "+" + length;
    }
  }

  /** The type of a ref ("person:p_1" → person), null when it is not one the gateway takes. */
  public static String refType (String ref) {
    if (ref == null) return null;
    int c = ref.indexOf(':');
    if (c <= 0 || c == ref.length() - 1) return null;
    String t = ref.substring(0, c);
    return TYPES.contains(t) ? t : null;
  }

  /** The deep link of a ref (the gateway's grammar, docs/API.md "Find"), null when unknown. */
  public static String deepLink (String ref, long t) {
    String type = refType(ref);
    if (type == null) return null;
    String id = ref.substring(type.length() + 1);
    switch (type) {
      case PERSON: return id.startsWith("note/") ? "suslik://note/" + encPath(id.substring(5)) : "suslik://person/" + Find.enc(id);
      case MEETING: return "suslik://meeting/" + Find.enc(id) + (t > 0 ? "?t=" + t : "");
      case CHAT: return "suslik://chat/" + id;
      case FILE: return "suslik://file/" + Find.enc(id);
      case NOTE: return "suslik://note/" + encPath(id);
      case FOLDER: return "suslik://folder/" + id;
      case INBOX: return "suslik://inbox/" + Find.enc(id);
      default: return null;
    }
  }

  static String encPath (String p) {
    StringBuilder b = new StringBuilder();
    for (String seg : p.split("/", -1)) {
      if (b.length() > 0) b.append('/');
      b.append(Find.enc(seg));
    }
    return b.toString();
  }

  /** One line, trimmed, at most {@link #MAX_LABEL} characters, no leading "@". */
  public static String cleanLabel (String s) {
    if (s == null) return "";
    String l = s.replaceAll("[\\r\\n\\t]+", " ").replaceAll(" {2,}", " ").trim();
    while (l.startsWith("@")) l = l.substring(1).trim();
    if (l.length() > MAX_LABEL) l = l.substring(0, MAX_LABEL).trim();
    return l;
  }

  /** The text a token shows: "@" + label. */
  public static String tokenText (String label) {
    return "@" + cleanLabel(label);
  }

  /** The composer token's link for [ref] (at [t] seconds for a meeting moment). */
  public static String composerUrl (String ref, long t) {
    return COMPOSER_PREFIX + Find.enc(ref) + (t > 0 ? "?t=" + t : "");
  }

  public static boolean isComposerUrl (String url) {
    return url != null && url.startsWith(COMPOSER_PREFIX);
  }

  /** [ref, t] of a composer token's link, null when it is not one. */
  public static Object[] parseComposerUrl (String url) {
    if (!isComposerUrl(url)) return null;
    String rest = url.substring(COMPOSER_PREFIX.length());
    long t = -1;
    int q = rest.indexOf('?');
    if (q >= 0) {
      for (String kv : rest.substring(q + 1).split("&")) {
        if (kv.startsWith("t=")) {
          try { t = Long.parseLong(kv.substring(2)); } catch (NumberFormatException ignored) { }
        }
      }
      rest = rest.substring(0, q);
    }
    String ref;
    try {
      ref = URLDecoder.decode(rest.replace("+", "%2B"), "UTF-8");
    } catch (Exception e) {
      return null;
    }
    return refType(ref) == null ? null : new Object[] {ref, t};
  }

  /**
   * The mentions of a composed text: its link entities with a composer token's URL over "@label" (Telegram X keeps a
   * span as a TextUrl entity through the composer, drafts and Markdown). Overlaps and malformed ones are dropped.
   */
  public static List<Mention> fromEntities (String text, TdApi.TextEntity[] entities) {
    List<Mention> out = new ArrayList<>();
    if (text == null || entities == null) return out;
    for (TdApi.TextEntity e : entities) {
      if (!(e.type instanceof TdApi.TextEntityTypeTextUrl)) continue;
      Object[] parsed = parseComposerUrl(((TdApi.TextEntityTypeTextUrl) e.type).url);
      if (parsed == null) continue;
      if (e.offset < 0 || e.length <= 1 || e.offset + e.length > text.length()) continue;
      String span = text.substring(e.offset, e.offset + e.length);
      if (!span.startsWith("@")) continue;
      String label = span.substring(1);
      if (label.isEmpty() || !label.equals(cleanLabel(label))) continue;
      out.add(new Mention((String) parsed[0], label, e.offset, e.length, (Long) parsed[1], null));
    }
    return valid(text, out);
  }

  /**
   * The composed text as markdown with its tokens as links to their composer URLs, so parsing the owner's markdown
   * (Telegram X's ParseMarkdown on send) keeps them where they are.
   */
  public static String composerMarkdown (TdApi.FormattedText text) {
    if (text == null || text.text == null) return "";
    List<Mention> tokens = fromEntities(text.text, text.entities);
    if (tokens.isEmpty()) return text.text;
    StringBuilder b = new StringBuilder(text.text);
    for (int i = tokens.size() - 1; i >= 0; i--) {
      Mention m = tokens.get(i);
      String span = text.text.substring(m.offset, m.offset + m.length);
      b.replace(m.offset, m.offset + m.length, "[" + escape(span) + "](" + composerUrl(m.ref, m.t) + ")");
    }
    return b.toString();
  }

  /** Sorted by offset, in the text as "@label" (or "label"), not overlapping, at most {@link #MAX_MENTIONS}. */
  public static List<Mention> valid (String text, List<Mention> mentions) {
    List<Mention> sorted = new ArrayList<>();
    if (text == null || mentions == null) return sorted;
    for (Mention m : mentions) if (m != null && matches(text, m)) sorted.add(m);
    Collections.sort(sorted, (a, b) -> Integer.compare(a.offset, b.offset));
    List<Mention> out = new ArrayList<>();
    int end = -1;
    for (Mention m : sorted) {
      if (m.offset < end) continue;
      out.add(m);
      end = m.offset + m.length;
      if (out.size() >= MAX_MENTIONS) break;
    }
    return out;
  }

  static boolean matches (String text, Mention m) {
    if (m.ref == null || m.type == null || m.label == null || m.label.isEmpty()) return false;
    if (m.offset < 0 || m.length <= 0 || m.offset + m.length > text.length()) return false;
    String span = text.substring(m.offset, m.offset + m.length);
    return span.equals("@" + m.label) || span.equals(m.label);
  }

  /** The send body's / outbox's `mentions`: [{ref, label, offset, length, t?}]. */
  public static JSONArray toJson (List<Mention> mentions) throws JSONException {
    JSONArray a = new JSONArray();
    if (mentions == null) return a;
    for (Mention m : mentions) {
      JSONObject o = new JSONObject();
      o.put("ref", m.ref);
      o.put("label", m.label);
      o.put("offset", m.offset);
      o.put("length", m.length);
      if (m.t > 0) o.put("t", m.t);
      a.put(o);
    }
    return a;
  }

  /** A message's `mentions` (the gateway's, with their deep links; or the outbox's own copy). */
  public static List<Mention> parse (JSONArray a) {
    List<Mention> out = new ArrayList<>();
    if (a == null) return out;
    for (int i = 0; i < a.length(); i++) {
      JSONObject o = a.optJSONObject(i);
      if (o == null) continue;
      String ref = str(o, "ref");
      if (refType(ref) == null) continue;
      long t = o.has("t") && !o.isNull("t") ? (long) Math.floor(o.optDouble("t", -1)) : -1;
      out.add(new Mention(ref, str(o, "label"), o.optInt("offset", -1), o.optInt("length", 0), t, str(o, "deepLink")));
    }
    return out;
  }

  // ------------------------------------------------------------------ drawing a message

  /**
   * The message's markdown with each mention as a link to its deep link ("[@Owen](suslik://person/p_1)"), so the
   * bubble shows it as a tappable link; a range that does not match the text stays plain text. A file's link carries
   * its name, so a tap can find the file to open.
   */
  public static String markdown (String text, List<Mention> mentions) {
    if (text == null || mentions == null || mentions.isEmpty()) return text;
    List<Mention> ok = valid(text, mentions);
    if (ok.isEmpty()) return text;
    StringBuilder b = new StringBuilder(text);
    for (int i = ok.size() - 1; i >= 0; i--) {
      Mention m = ok.get(i);
      String link = renderLink(m);
      if (link == null) continue;
      String span = text.substring(m.offset, m.offset + m.length);
      b.replace(m.offset, m.offset + m.length, "[" + escape(span) + "](" + link + ")");
    }
    return b.toString();
  }

  /**
   * A mention reads as one: its link is also medium weight, so it stands out where the theme draws links in the
   * text's own colour (the light themes' outgoing bubble).
   */
  public static TdApi.FormattedText emphasize (TdApi.FormattedText ft) {
    if (ft == null || ft.entities == null || ft.entities.length == 0) return ft;
    List<TdApi.TextEntity> add = new ArrayList<>();
    for (TdApi.TextEntity e : ft.entities) {
      if (!(e.type instanceof TdApi.TextEntityTypeTextUrl) || e.length < 2 || e.offset + e.length > ft.text.length()) continue;
      String url = ((TdApi.TextEntityTypeTextUrl) e.type).url;
      if (url == null || !url.startsWith("suslik://") || ft.text.charAt(e.offset) != '@') continue;
      boolean bold = false;
      for (TdApi.TextEntity b : ft.entities) bold |= b.type instanceof TdApi.TextEntityTypeBold && b.offset <= e.offset && b.offset + b.length >= e.offset + e.length;
      if (!bold) add.add(new TdApi.TextEntity(e.offset, e.length, new TdApi.TextEntityTypeBold()));
    }
    if (add.isEmpty()) return ft;
    List<TdApi.TextEntity> all = new ArrayList<>(java.util.Arrays.asList(ft.entities));
    all.addAll(add);
    Collections.sort(all, (a, b) -> a.offset != b.offset ? Integer.compare(a.offset, b.offset) : Integer.compare(b.length, a.length));
    ft.entities = all.toArray(new TdApi.TextEntity[0]);
    return ft;
  }

  static String renderLink (Mention m) {
    String link = m.deepLink;
    if (link == null || !link.startsWith("suslik://") || link.indexOf(')') >= 0 || link.indexOf(' ') >= 0) link = deepLink(m.ref, m.t);
    if (link == null) return null;
    if (FILE.equals(m.type) && link.indexOf('?') < 0) link += "?name=" + Find.enc(m.label);
    return link;
  }

  /** Backslash before every ASCII punctuation mark: the span reads as itself inside a markdown link. */
  static String escape (String s) {
    StringBuilder b = new StringBuilder(s.length() + 8);
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c < 128 && "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~".indexOf(c) >= 0) b.append('\\');
      b.append(c);
    }
    return b.toString();
  }

  // ------------------------------------------------------------------ tokens in the composer

  /** What to do with a token whose text is now [now] (it was [expected]). */
  public enum Edit { KEEP, REMOVE, PLAIN }

  /**
   * A token is atomic: characters deleted from it (Backspace at its end, a cut inside) remove all of it; anything
   * else that changed its text (typing inside, a spell-check replacement) leaves plain text.
   */
  public static Edit tokenEdit (String expected, String now) {
    if (expected == null || now == null) return Edit.PLAIN;
    if (now.equals(expected)) return Edit.KEEP;
    if (now.length() < expected.length() && isSubsequence(now, expected)) return Edit.REMOVE;
    return Edit.PLAIN;
  }

  static boolean isSubsequence (String small, String big) {
    int j = 0;
    for (int i = 0; i < big.length() && j < small.length(); i++) if (big.charAt(i) == small.charAt(j)) j++;
    return j == small.length();
  }

  /**
   * The caret steps over a token: a collapsed caret at [pos] strictly inside [start, end) moves to the edge it came
   * towards (from [prev]), else the nearer one.
   */
  public static int snap (int start, int end, int pos, int prev) {
    if (pos <= start || pos >= end) return pos;
    if (prev <= start) return end;
    if (prev >= end) return start;
    return pos - start <= end - pos ? start : end;
  }

  // ------------------------------------------------------------------ helpers

  private static String str (JSONObject o, String key) {
    return o == null || o.isNull(key) ? "" : o.optString(key, "");
  }

  private static int[][] ranges (JSONArray a, int max) {
    if (a == null) return new int[0][];
    List<int[]> out = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) {
      JSONArray r = a.optJSONArray(i);
      if (r == null || r.length() < 2) continue;
      int s = r.optInt(0, -1), e = r.optInt(1, -1);
      if (s < 0 || e <= s || e > max) continue;
      out.add(new int[] {s, e});
    }
    return out.toArray(new int[0][]);
  }
}
