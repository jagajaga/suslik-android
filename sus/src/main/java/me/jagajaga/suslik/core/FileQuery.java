/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Finding a file in Files (owner, 2026-11-18: "in files make sort, search etc"; as Finder / Google Drive): the whole
 * list is on the phone (every page of GET /api/v1/files), so sorting, filtering and grouping are local and instant.
 * Search matches names and chat titles here at once and adds what the gateway's find (types=file: typos, the other
 * keyboard layout or script, and the text inside files) answers a moment later, by file id. Pure, JVM-tested; the
 * screen (files/SusFilesController) draws what this returns.
 */
// feature: files.sort_search
public final class FileQuery {
  private FileQuery () { }

  // ------------------------------------------------------------------ kinds

  public static final String IMAGE = "image", PDF = "pdf", DOCUMENT = "document", AUDIO = "audio", VIDEO = "video",
    ARCHIVE = "archive", OTHER = "other";
  /** The kind filter's choices, in the order of the picker and of sorting by kind (transcripts come last). */
  public static final String[] TYPES = {IMAGE, PDF, DOCUMENT, AUDIO, VIDEO, ARCHIVE, OTHER};

  private static final java.util.regex.Pattern IMAGE_EXT = ext("jpg|jpeg|png|gif|webp|heic|heif|bmp|tif|tiff|svg");
  private static final java.util.regex.Pattern VIDEO_EXT = ext("mp4|mov|m4v|webm|mkv|avi");
  private static final java.util.regex.Pattern AUDIO_EXT = ext("mp3|m4a|ogg|oga|opus|wav|flac|aac");
  private static final java.util.regex.Pattern ARCHIVE_EXT = ext("zip|rar|7z|tar|gz|tgz|bz2|xz|zst");
  private static final java.util.regex.Pattern DOC_EXT = ext("txt|md|markdown|csv|tsv|json|xml|html|htm|yaml|yml|log|doc|docx|xls|xlsx|ppt|pptx|odt|ods|odp|rtf|pages|numbers|key|epub");

  private static java.util.regex.Pattern ext (String list) {
    return java.util.regex.Pattern.compile("\\.(" + list + ")$", java.util.regex.Pattern.CASE_INSENSITIVE);
  }

  /**
   * A file's kind, as the gateway's `type` (used when an older gateway does not send it): image, video, audio, pdf,
   * archive, document, else other; by mime type, the attachment's kind or the name's extension, in that order of kinds.
   */
  public static String typeOf (String mime, String kind, String name) {
    String m = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
    String k = kind == null ? "" : kind;
    String n = name == null ? "" : name.trim();
    if (m.startsWith("image/") || k.equals("photo") || IMAGE_EXT.matcher(n).find()) return IMAGE;
    if (m.startsWith("video/") || k.equals("video") || VIDEO_EXT.matcher(n).find()) return VIDEO;
    if (m.startsWith("audio/") || k.equals("audio") || k.equals("voice") || AUDIO_EXT.matcher(n).find()) return AUDIO;
    if (m.equals("application/pdf") || n.toLowerCase(Locale.ROOT).endsWith(".pdf")) return PDF;
    if (ARCHIVE_EXT.matcher(n).find() || m.equals("application/zip") || m.equals("application/x-zip-compressed") || m.equals("application/x-7z-compressed")
      || m.startsWith("application/x-rar") || m.equals("application/vnd.rar") || m.equals("application/x-tar") || m.equals("application/gzip")
      || m.equals("application/x-gzip") || m.equals("application/x-bzip2") || m.equals("application/x-xz")) return ARCHIVE;
    if (m.startsWith("text/") || m.contains("msword") || m.contains("officedocument") || m.contains("opendocument") || m.contains("rtf")
      || m.contains("epub") || DOC_EXT.matcher(n).find()) return DOCUMENT;
    return OTHER;
  }

  /** What the kind filter calls a kind (plural, as a filter). */
  public static String typeLabel (String type, boolean ru) {
    if (type == null) return ru ? "Все типы" : "Any kind";
    switch (type) {
      case IMAGE: return ru ? "Изображения" : "Images";
      case PDF: return "PDF";
      case DOCUMENT: return ru ? "Документы" : "Documents";
      case AUDIO: return ru ? "Аудио" : "Audio";
      case VIDEO: return ru ? "Видео" : "Video";
      case ARCHIVE: return ru ? "Архивы" : "Archives";
      case FileList.TRANSCRIPT: return ru ? "Расшифровки" : "Transcripts";
      default: return ru ? "Другое" : "Other";
    }
  }

  private static int typeRank (String type) {
    for (int i = 0; i < TYPES.length; i++) if (TYPES[i].equals(type)) return i;
    return FileList.TRANSCRIPT.equals(type) ? TYPES.length + 1 : TYPES.length;
  }

  // ------------------------------------------------------------------ sort

  /** How the list is ordered (remembered on the phone). */
  public enum Sort {
    NEWEST("newest"), OLDEST("oldest"), NAME("name"), SIZE("size"), KIND("kind"), CHAT("chat");

    public final String key;

    Sort (String key) {
      this.key = key;
    }

    /** The saved choice; newest first for anything else. */
    public static Sort parse (String key) {
      for (Sort s : values()) if (s.key.equals(key)) return s;
      return NEWEST;
    }

    public boolean byDate () {
      return this == NEWEST || this == OLDEST;
    }

    /** The radio row in the Sort by sheet. */
    public String option (boolean ru) {
      switch (this) {
        case OLDEST: return ru ? "Дата добавления, сначала старые" : "Date added, oldest first";
        case NAME: return ru ? "Имя" : "Name";
        case SIZE: return ru ? "Размер, сначала большие" : "Size, largest first";
        case KIND: return ru ? "Тип" : "Kind";
        case CHAT: return ru ? "Чат" : "Chat";
        default: return ru ? "Дата добавления, сначала новые" : "Date added, newest first";
      }
    }

    /** The short form (the sort chip of a chat's Files tab). */
    public String label (boolean ru) {
      switch (this) {
        case OLDEST: return ru ? "Сначала старые" : "Oldest first";
        case NAME: return ru ? "По имени" : "By name";
        case SIZE: return ru ? "По размеру" : "By size";
        case KIND: return ru ? "По типу" : "By kind";
        case CHAT: return ru ? "По чату" : "By chat";
        default: return ru ? "Сначала новые" : "Newest first";
      }
    }
  }

  /** Newest first among equals; the list given is newest first already (as the gateway sends it): a stable sort. */
  private static final Comparator<FileList.Entry> NEWEST_FIRST = (a, b) -> Long.compare(b.date, a.date);

  /** [entries] in [sort]'s order (a new list); equal ones newest first. Names compare as people read them: "2" before "10". */
  public static List<FileList.Entry> sort (List<FileList.Entry> entries, Sort sort) {
    List<FileList.Entry> out = new ArrayList<>(entries);
    Comparator<FileList.Entry> c;
    switch (sort) {
      case OLDEST: c = (a, b) -> Long.compare(a.date, b.date); break;
      case NAME: c = (a, b) -> natural(a.name, b.name); break;
      case SIZE: c = (a, b) -> Long.compare(b.size, a.size); break;
      case KIND: c = (a, b) -> Integer.compare(typeRank(a.type), typeRank(b.type)); break;
      case CHAT: c = (a, b) -> {
        // Files without a chat (meeting transcripts) after every chat.
        boolean na = a.chatTitle == null || a.chatTitle.isEmpty(), nb = b.chatTitle == null || b.chatTitle.isEmpty();
        if (na != nb) return na ? 1 : -1;
        int r = natural(a.chatTitle, b.chatTitle);
        return r != 0 ? r : Long.compare(a.chatId, b.chatId);
      }; break;
      default: c = NEWEST_FIRST;
    }
    Collections.sort(out, c.thenComparing(NEWEST_FIRST));
    return out;
  }

  /** Case- and ё-insensitive, digit runs by their value ("Week 9" before "Week 10"). */
  public static int natural (String a, String b) {
    String x = fold(a), y = fold(b);
    int i = 0, j = 0;
    while (i < x.length() && j < y.length()) {
      char cx = x.charAt(i), cy = y.charAt(j);
      if (Character.isDigit(cx) && Character.isDigit(cy)) {
        int si = i, sj = j;
        while (i < x.length() && Character.isDigit(x.charAt(i))) i++;
        while (j < y.length() && Character.isDigit(y.charAt(j))) j++;
        String dx = x.substring(si, i).replaceFirst("^0+(?=.)", ""), dy = y.substring(sj, j).replaceFirst("^0+(?=.)", "");
        if (dx.length() != dy.length()) return dx.length() - dy.length();
        int r = dx.compareTo(dy);
        if (r != 0) return r;
      } else {
        if (cx != cy) return cx - cy;
        i++;
        j++;
      }
    }
    return (x.length() - i) - (y.length() - j);
  }

  // ------------------------------------------------------------------ filters

  public enum Range { ANY, TODAY, WEEK, MONTH, CUSTOM }

  public static final String FROM_ME = "owner", FROM_BOT = "bot";

  /** What the list is narrowed to; every part combines with the others, with search and with sort. */
  public static final class Filters {
    /** One of TYPES or FileList.TRANSCRIPT; null for every kind. */
    public String type;
    /** 0 for every chat. */
    public long chatId;
    public String chatTitle = "";
    public Range range = Range.ANY;
    /** CUSTOM: the first and the last day (Unix seconds of any moment in them). */
    public long fromDay, toDay;
    /** FROM_ME, FROM_BOT or null. */
    public String sender;

    public boolean isEmpty () {
      return type == null && chatId == 0 && range == Range.ANY && sender == null;
    }

    public Filters copy () {
      Filters f = new Filters();
      f.type = type;
      f.chatId = chatId;
      f.chatTitle = chatTitle;
      f.range = range;
      f.fromDay = fromDay;
      f.toDay = toDay;
      f.sender = sender;
      return f;
    }
  }

  private static Calendar dayStart (long millis, TimeZone tz) {
    Calendar c = Calendar.getInstance(tz, Locale.ROOT);
    c.setTimeInMillis(millis);
    c.set(Calendar.HOUR_OF_DAY, 0);
    c.set(Calendar.MINUTE, 0);
    c.set(Calendar.SECOND, 0);
    c.set(Calendar.MILLISECOND, 0);
    return c;
  }

  /** The Monday this week began on, at midnight (weeks start on Monday, as in Russia and most of Europe). */
  private static Calendar weekStart (long millis, TimeZone tz) {
    Calendar c = dayStart(millis, tz);
    int back = (c.get(Calendar.DAY_OF_WEEK) - Calendar.MONDAY + 7) % 7;
    c.add(Calendar.DAY_OF_MONTH, -back);
    return c;
  }

  /** The date filter as [from, to) in Unix seconds (Long.MAX_VALUE: no end), at [nowMillis] in [tz]. */
  public static long[] bounds (Filters f, long nowMillis, TimeZone tz) {
    switch (f.range) {
      case TODAY: return new long[] {dayStart(nowMillis, tz).getTimeInMillis() / 1000, Long.MAX_VALUE};
      case WEEK: return new long[] {weekStart(nowMillis, tz).getTimeInMillis() / 1000, Long.MAX_VALUE};
      case MONTH: {
        Calendar c = dayStart(nowMillis, tz);
        c.set(Calendar.DAY_OF_MONTH, 1);
        return new long[] {c.getTimeInMillis() / 1000, Long.MAX_VALUE};
      }
      case CUSTOM: {
        long a = Math.min(f.fromDay, f.toDay), b = Math.max(f.fromDay, f.toDay);
        Calendar end = dayStart(b * 1000, tz);
        end.add(Calendar.DAY_OF_MONTH, 1);
        return new long[] {dayStart(a * 1000, tz).getTimeInMillis() / 1000, end.getTimeInMillis() / 1000};
      }
      default: return new long[] {Long.MIN_VALUE, Long.MAX_VALUE};
    }
  }

  /** Whether [e] passes [f] (a meeting transcript has no chat and no sender: a chat or a sender filter leaves it out). */
  public static boolean keeps (Filters f, FileList.Entry e, long[] bounds) {
    if (f.type != null && !f.type.equals(e.type)) return false;
    if (f.chatId != 0 && e.chatId != f.chatId) return false;
    if (f.sender != null && (e.isTranscript() || (FROM_BOT.equals(f.sender) != e.fromBot))) return false;
    return e.date >= bounds[0] && e.date < bounds[1];
  }

  /** The chats that have files, for the chat filter: [chatId, title], the one with the newest file first. */
  public static List<Object[]> chats (List<FileList.Entry> entries) {
    Map<Long, Object[]> out = new LinkedHashMap<>();
    for (FileList.Entry e : sort(entries, Sort.NEWEST)) {
      if (e.chatId == 0 || e.isTranscript()) continue;
      Object[] c = out.get(e.chatId);
      if (c == null) out.put(e.chatId, new Object[] {e.chatId, e.chatTitle, 1});
      else c[2] = (Integer) c[2] + 1;
    }
    return new ArrayList<>(out.values());
  }

  // ------------------------------------------------------------------ chips

  public static final String CHIP_SORT = "sort", CHIP_TYPE = "type", CHIP_CHAT = "chat", CHIP_DATE = "date", CHIP_FROM = "from";

  /** A chip over the list: unset it opens its picker, set (the accent, with ×) a tap takes the filter off. */
  public static final class Chip {
    public final String kind, label;
    public final boolean set;

    Chip (String kind, String label, boolean set) {
      this.kind = kind;
      this.label = label;
      this.set = set;
    }
  }

  /**
   * The chips: Kind, Chat, Date, From, each showing its value once set. A chat's own Files tab has no Chat chip and
   * starts with the sort (it has no header menu of its own).
   */
  public static List<Chip> chips (Filters f, Sort sort, boolean oneChat, boolean ru, TimeZone tz) {
    List<Chip> out = new ArrayList<>();
    if (oneChat) out.add(new Chip(CHIP_SORT, sort.label(ru), false));
    out.add(f.type != null ? new Chip(CHIP_TYPE, typeLabel(f.type, ru), true) : new Chip(CHIP_TYPE, ru ? "Тип" : "Kind", false));
    if (!oneChat) out.add(f.chatId != 0 ? new Chip(CHIP_CHAT, f.chatTitle == null || f.chatTitle.isEmpty() ? (ru ? "Чат" : "Chat") : f.chatTitle, true)
      : new Chip(CHIP_CHAT, ru ? "Чат" : "Chat", false));
    out.add(f.range != Range.ANY ? new Chip(CHIP_DATE, rangeLabel(f, ru, tz), true) : new Chip(CHIP_DATE, ru ? "Дата" : "Date", false));
    out.add(f.sender != null ? new Chip(CHIP_FROM, senderLabel(f.sender, ru), true) : new Chip(CHIP_FROM, ru ? "От кого" : "From", false));
    return out;
  }

  public static String senderLabel (String sender, boolean ru) {
    if (FROM_ME.equals(sender)) return ru ? "От меня" : "From me";
    if (FROM_BOT.equals(sender)) return ru ? "От Суслика" : "From Suslik";
    return ru ? "От всех" : "Anyone";
  }

  private static final String[] MONTHS_EN = {"January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"};
  private static final String[] MONTHS_RU = {"Январь", "Февраль", "Март", "Апрель", "Май", "Июнь", "Июль", "Август", "Сентябрь", "Октябрь", "Ноябрь", "Декабрь"};
  private static final String[] SHORT_EN = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
  private static final String[] SHORT_RU = {"янв", "фев", "мар", "апр", "мая", "июн", "июл", "авг", "сен", "окт", "ноя", "дек"};

  public static String rangeLabel (Filters f, boolean ru, TimeZone tz) {
    switch (f.range) {
      case TODAY: return ru ? "Сегодня" : "Today";
      case WEEK: return ru ? "На этой неделе" : "This week";
      case MONTH: return ru ? "В этом месяце" : "This month";
      case CUSTOM: {
        long a = Math.min(f.fromDay, f.toDay), b = Math.max(f.fromDay, f.toDay);
        String x = day(a, ru, tz), y = day(b, ru, tz);
        return x.equals(y) ? x : x + " – " + y;
      }
      default: return ru ? "Любое время" : "Any time";
    }
  }

  private static String day (long sec, boolean ru, TimeZone tz) {
    Calendar c = Calendar.getInstance(tz, Locale.ROOT);
    c.setTimeInMillis(sec * 1000);
    return c.get(Calendar.DAY_OF_MONTH) + " " + (ru ? SHORT_RU : SHORT_EN)[c.get(Calendar.MONTH)];
  }

  // ------------------------------------------------------------------ search

  /** Lower case, ё as е, one character for one (so ranges found here hold in the original text). */
  public static String fold (String s) {
    if (s == null) return "";
    char[] c = s.toCharArray();
    for (int i = 0; i < c.length; i++) {
      char l = Character.toLowerCase(c[i]);
      c[i] = l == 'ё' ? 'е' : l;
    }
    return new String(c);
  }

  private static String[] words (String query) {
    String q = fold(query).trim();
    return q.isEmpty() ? new String[0] : q.split("\\s+");
  }

  /** Every place a word of [query] is in [text], merged and in order. */
  public static int[][] ranges (String text, String query) {
    String t = fold(text);
    List<int[]> found = new ArrayList<>();
    for (String w : words(query)) {
      for (int at = t.indexOf(w); at >= 0; at = t.indexOf(w, at + 1)) found.add(new int[] {at, at + w.length()});
    }
    return merge(found);
  }

  static int[][] merge (List<int[]> spans) {
    Collections.sort(spans, (a, b) -> a[0] != b[0] ? Integer.compare(a[0], b[0]) : Integer.compare(a[1], b[1]));
    List<int[]> out = new ArrayList<>();
    for (int[] s : spans) {
      if (s[1] <= s[0]) continue;
      int[] last = out.isEmpty() ? null : out.get(out.size() - 1);
      if (last != null && s[0] <= last[1]) last[1] = Math.max(last[1], s[1]);
      else out.add(new int[] {s[0], s[1]});
    }
    return out.toArray(new int[0][]);
  }

  /** Whether every word of [query] is in the file's name or its chat's title (the instant answer, before the server's). */
  public static boolean matchesHere (FileList.Entry e, String query) {
    String name = fold(e.name), chat = fold(e.chatTitle);
    String[] w = words(query);
    if (w.length == 0) return true;
    for (String x : w) if (!name.contains(x) && !chat.contains(x)) return false;
    return true;
  }

  /** What the gateway's find said about one file: where its name matched, and the text inside it that did. */
  public static final class Hit {
    public final String title, snippet;
    public final int[][] titleRanges, snippetRanges;

    public Hit (String title, int[][] titleRanges, String snippet, int[][] snippetRanges) {
      this.title = title == null ? "" : title;
      this.titleRanges = titleRanges == null ? new int[0][] : titleRanges;
      this.snippet = snippet == null ? "" : snippet;
      this.snippetRanges = snippetRanges == null ? new int[0][] : snippetRanges;
    }

    /** Found by what is inside the file (a highlighted snippet of its text). */
    public boolean byContent () {
      return !snippet.trim().isEmpty() && snippetRanges.length > 0;
    }
  }

  /** GET /api/v1/find?q=&types=file&limit=50 */
  public static String findPath (String query) {
    try {
      return "/api/v1/find?q=" + java.net.URLEncoder.encode(query == null ? "" : query.trim(), "UTF-8").replace("+", "%20") + "&types=file&limit=50";
    } catch (java.io.UnsupportedEncodingException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The find answer's files by file id (a file found twice keeps its best, first, result). */
  public static Map<String, Hit> hits (Find.Result r) {
    Map<String, Hit> out = new LinkedHashMap<>();
    if (r == null) return out;
    for (Find.Group g : r.groups) {
      if (!Find.FILE.equals(g.type)) continue;
      for (Find.Item it : g.items) {
        if (it.fileId.isEmpty() || out.containsKey(it.fileId)) continue;
        out.put(it.fileId, new Hit(it.title, it.titleHighlights, it.snippet, it.highlights));
      }
    }
    if (r.topHit != null && Find.FILE.equals(r.topHit.type) && !r.topHit.fileId.isEmpty() && !out.containsKey(r.topHit.fileId)) {
      Find.Item it = r.topHit;
      out.put(it.fileId, new Hit(it.title, it.titleHighlights, it.snippet, it.highlights));
    }
    return out;
  }

  /** A row of the list: the file, what to highlight in its name and chat title, and the matching text inside it. */
  public static final class Row {
    public final FileList.Entry entry;
    public final int[][] nameRanges, chatRanges;
    /** The text inside the file that matched (one line, cut to show the match), or null. */
    public final String snippet;
    public final int[][] snippetRanges;

    Row (FileList.Entry entry, int[][] nameRanges, int[][] chatRanges, String snippet, int[][] snippetRanges) {
      this.entry = entry;
      this.nameRanges = nameRanges;
      this.chatRanges = chatRanges;
      this.snippet = snippet;
      this.snippetRanges = snippetRanges;
    }

    /** What the row shows, for "has the list changed?" (a list that did not change is not redrawn). */
    public String shown () {
      return entry.shown() + "|" + spans(nameRanges) + "|" + spans(chatRanges) + "|" + snippet + spans(snippetRanges);
    }

    private static String spans (int[][] r) {
      StringBuilder b = new StringBuilder();
      for (int[] x : r) b.append(x[0]).append('-').append(x[1]).append(',');
      return b.toString();
    }
  }

  private static final int[][] NONE = new int[0][];

  /**
   * The list on screen: [all] narrowed by [f], searched for [query] (names and chat titles here; anything the server
   * found by file id in [hits], null while it has not answered), in [sort]'s order.
   */
  public static List<Row> rows (List<FileList.Entry> all, Filters f, Sort sort, String query, Map<String, Hit> hits, long nowMillis, TimeZone tz) {
    long[] b = bounds(f, nowMillis, tz);
    boolean searching = words(query).length > 0;
    List<FileList.Entry> kept = new ArrayList<>();
    for (FileList.Entry e : all) {
      if (!keeps(f, e, b)) continue;
      if (searching && !matchesHere(e, query) && (hits == null || e.isTranscript() || !hits.containsKey(e.fileId))) continue;
      kept.add(e);
    }
    List<Row> out = new ArrayList<>();
    for (FileList.Entry e : sort(kept, sort)) {
      if (!searching) {
        out.add(new Row(e, NONE, NONE, null, NONE));
        continue;
      }
      Hit h = hits == null || e.isTranscript() ? null : hits.get(e.fileId);
      List<int[]> name = new ArrayList<>(java.util.Arrays.asList(ranges(e.name, query)));
      // The server's own highlights in the name (a typo, the other layout) when it names the file as the list does.
      if (h != null && h.title.equals(e.name)) for (int[] r : h.titleRanges) if (r[0] >= 0 && r[1] <= e.name.length()) name.add(new int[] {r[0], r[1]});
      String snippet = null;
      int[][] snippetRanges = NONE;
      if (h != null && h.byContent()) {
        Find.Line line = Find.focus(h.snippet.replace('\n', ' ').replace('\r', ' ').replace('\t', ' '), h.snippetRanges);
        snippet = line.text;
        snippetRanges = line.ranges;
      }
      out.add(new Row(e, merge(name), ranges(e.chatTitle, query), snippet, snippetRanges));
    }
    return out;
  }

  /** Whether two lists show the same rows (then the screen is left as it is). */
  public static boolean sameRows (List<Row> a, List<Row> b) {
    if (a == null || b == null || a.size() != b.size()) return false;
    for (int i = 0; i < a.size(); i++) if (!a.get(i).shown().equals(b.get(i).shown())) return false;
    return true;
  }

  // ------------------------------------------------------------------ groups

  /** A titled block of rows; a list not sorted by date is one block without a title. */
  public static final class Group {
    public final String title;
    public final List<Row> rows = new ArrayList<>();

    Group (String title) {
      this.title = title;
    }
  }

  /** Sorted by date: Today, Yesterday, This week, then one block per month ("October 2026"); otherwise one block. */
  public static List<Group> groups (List<Row> rows, Sort sort, long nowMillis, TimeZone tz, boolean ru) {
    List<Group> out = new ArrayList<>();
    if (!sort.byDate()) {
      if (!rows.isEmpty()) {
        Group g = new Group(null);
        g.rows.addAll(rows);
        out.add(g);
      }
      return out;
    }
    String last = null;
    for (Row r : rows) {
      String key = groupKey(r.entry.date, nowMillis, tz);
      if (!key.equals(last)) {
        out.add(new Group(groupTitle(key, ru)));
        last = key;
      }
      out.get(out.size() - 1).rows.add(r);
    }
    return out;
  }

  /** "today", "yesterday", "week" (earlier this week), else the month "yyyy-mm"; a date ahead of now counts as today. */
  public static String groupKey (long dateSec, long nowMillis, TimeZone tz) {
    long today = dayStart(nowMillis, tz).getTimeInMillis() / 1000;
    if (dateSec >= today) return "today";
    Calendar y = dayStart(nowMillis, tz);
    y.add(Calendar.DAY_OF_MONTH, -1);
    if (dateSec >= y.getTimeInMillis() / 1000) return "yesterday";
    if (dateSec >= weekStart(nowMillis, tz).getTimeInMillis() / 1000) return "week";
    Calendar c = Calendar.getInstance(tz, Locale.ROOT);
    c.setTimeInMillis(dateSec * 1000);
    return String.format(Locale.ROOT, "%04d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1);
  }

  public static String groupTitle (String key, boolean ru) {
    switch (key) {
      case "today": return ru ? "Сегодня" : "Today";
      case "yesterday": return ru ? "Вчера" : "Yesterday";
      case "week": return ru ? "На этой неделе" : "This week";
      default: {
        int year = Integer.parseInt(key.substring(0, 4)), month = Integer.parseInt(key.substring(5, 7));
        return (ru ? MONTHS_RU : MONTHS_EN)[month - 1] + " " + year;
      }
    }
  }
}
