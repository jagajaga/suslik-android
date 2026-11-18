/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/**
 * Meetings written out as Markdown files to share (owner, 2026-11-18: "let me mass share transcript+summary files"):
 * per meeting its title, when, how long, where, who, then the summary (description, key points, decisions, action
 * items as checkboxes) and the transcript with times and speakers, or only one of the two; a file each or all in one.
 *
 * The same text, byte for byte, as the Mac's MeetingExport (jagajaga/suslik-mac Sources/SuslikKit/MeetingExport.swift),
 * read from the same detail JSON the way the Mac's MeetingDetail.parse reads it: both apps' tests compare their output
 * with the same golden files (sus/src/test/resources/meeting-export, Tests/SuslikKitTests/Fixtures/meeting-export).
 * The words in the files stay English in either app's language, as on the Mac. Pure (JVM-tested).
 */
// feature: meetings.export
public final class MeetingExport {
  private MeetingExport () { }

  /** What goes in a file. The keys are the Mac's raw values. */
  public enum Content {
    BOTH("both"), SUMMARY("summary"), TRANSCRIPT("transcript");
    public final String key;
    Content (String key) { this.key = key; }
  }

  /** Several meetings: a file each, or one file with all of them (oldest first). */
  public enum Layout {
    PER_MEETING("perMeeting"), ONE_FILE("oneFile");
    public final String key;
    Layout (String key) { this.key = key; }
  }

  public static final class Action {
    public final String task, owner, due;
    public Action (String task, String owner, String due) { this.task = task; this.owner = owner; this.due = due; }
  }

  public static final class Speaker {
    public final int speaker;
    public final String label;
    public final boolean owner;
    public Speaker (int speaker, String label, boolean owner) { this.speaker = speaker; this.label = label; this.owner = owner; }
  }

  public static final class Turn {
    public final int speaker;
    public final double start;
    public final String text;
    public Turn (int speaker, double start, String text) { this.speaker = speaker; this.start = start; this.text = text; }
  }

  /** What a file needs from a recording's detail (GET /api/v1/meetings/v1/recordings/:id/detail). */
  public static final class Meeting {
    public String id = "", title = "Meeting", description = "";
    /** Unix ms, or null when the server sent no (readable) time. */
    public Long start;
    public Double duration;
    public String place;
    public final List<String> keyPoints = new ArrayList<>(), decisions = new ArrayList<>();
    public final List<Action> actions = new ArrayList<>();
    public final List<Speaker> speakers = new ArrayList<>();
    public final List<Turn> turns = new ArrayList<>();

    /** The speaker's name as the transcript shows it ("You" for the owner). */
    public String name (int speaker) {
      for (Speaker s : speakers) if (s.speaker == speaker) return s.owner ? "You" : s.label;
      return "Speaker " + (speaker + 1);
    }
  }

  /** One file to share: its name ("2026-11-17 Title.md") and its text. */
  public static final class File {
    public final String name, text;
    public File (String name, String text) { this.name = name; this.text = text; }
  }

  // ------------------------------------------------------------------ reading the detail (as MeetingDetail.parse)

  public static Meeting parse (JSONObject o) {
    return parse(o, TimeZone.getDefault());
  }

  /** [zone]: the one a time without an offset is read in (tests pin it). */
  public static Meeting parse (JSONObject o, TimeZone zone) {
    Meeting m = new Meeting();
    JSONObject summary = o.optJSONObject("summary");
    if (summary == null) summary = new JSONObject();
    m.id = string(o, "id");
    String title = nonBlank(o, "title");
    if (title == null) title = nonBlank(summary, "title");
    m.title = title != null ? title : "Meeting";
    m.start = time(o.opt("meeting_start") instanceof String ? (String) o.opt("meeting_start") : null, zone);
    Object len = o.opt("duration_s");
    m.duration = len instanceof Number ? ((Number) len).doubleValue() : null;
    m.description = string(summary, "description");
    strings(summary.optJSONArray("key_points"), m.keyPoints);
    strings(summary.optJSONArray("decisions"), m.decisions);
    JSONArray items = summary.optJSONArray("action_items");
    for (int i = 0; items != null && i < items.length(); i++) {
      Object x = items.opt(i);
      if (x instanceof JSONObject) {
        JSONObject a = (JSONObject) x;
        m.actions.add(new Action(string(a, "task"), string(a, "owner"), string(a, "due")));
      } else {
        m.actions.add(new Action(String.valueOf(x), "", ""));
      }
    }
    JSONArray sp = o.optJSONArray("speakers");
    for (int i = 0; sp != null && i < sp.length(); i++) {
      JSONObject x = sp.optJSONObject(i);
      if (x == null || !(x.opt("speaker") instanceof Number)) continue;
      int n = ((Number) x.opt("speaker")).intValue();
      String person = nonBlank(x, "person");
      Object owner = x.opt("owner");
      String label = x.opt("label") instanceof String ? (String) x.opt("label") : "Speaker " + (n + 1);
      m.speakers.add(new Speaker(n, label, owner instanceof Boolean ? (Boolean) owner : "owner".equals(person)));
    }
    JSONArray tr = o.optJSONArray("turns");
    for (int i = 0; tr != null && i < tr.length(); i++) {
      JSONObject t = tr.optJSONObject(i);
      if (t == null || !(t.opt("speaker") instanceof Number)) continue;
      Object start = t.opt("start");
      m.turns.add(new Turn(((Number) t.opt("speaker")).intValue(), start instanceof Number ? ((Number) start).doubleValue() : 0,
        string(t, "text")));
    }
    JSONObject pd = o.optJSONObject("place_detail"), p = o.optJSONObject("place");
    m.place = pd != null ? nonBlank(pd, "label") : null;
    if (m.place == null && p != null) m.place = nonBlank(p, "label");
    return m;
  }

  /** A string field, "" for missing, null or not a string (Android's org.json reads null as "null"). */
  private static String string (JSONObject o, String key) {
    Object v = o.opt(key);
    return v instanceof String ? (String) v : "";
  }

  private static String nonBlank (JSONObject o, String key) {
    String s = string(o, key);
    return s.trim().isEmpty() ? null : s;
  }

  private static void strings (JSONArray a, List<String> out) {
    for (int i = 0; a != null && i < a.length(); i++) {
      Object x = a.opt(i);
      String s = x instanceof JSONObject ? string((JSONObject) x, "name") : String.valueOf(x);
      if (!s.isEmpty()) out.add(s);
    }
  }

  private static final String[] TIME_PATTERNS = {
    "yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd HH:mm:ss",
  };

  /**
   * Meeting Sync's local wall-clock time ("2026-10-29T15:15:00", Python's isoformat: maybe with microseconds, maybe
   * with an offset) in this phone's zone. The whole string must be read, as the Mac's DateFormatter does.
   */
  public static Long time (String s) {
    return time(s, TimeZone.getDefault());
  }

  static Long time (String s, TimeZone zone) {
    if (s == null || s.isEmpty()) return null;
    s = s.replaceFirst("^(\\d{4}-\\d\\d-\\d\\d[T ]\\d\\d:\\d\\d:\\d\\d)\\.\\d+", "$1");
    for (String p : TIME_PATTERNS) {
      SimpleDateFormat f = new SimpleDateFormat(p, Locale.US);
      f.setTimeZone(zone);
      f.setLenient(false);
      ParsePosition at = new ParsePosition(0);
      Date d = f.parse(s, at);
      if (d != null && at.getIndex() == s.length()) return d.getTime();
    }
    return null;
  }

  // ------------------------------------------------------------------ writing

  /** "m:ss", or "h:mm:ss" from an hour up (MeetingDetail.clock). */
  public static String clock (double seconds) {
    long s = Math.max(0, (long) Math.floor(seconds));
    return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
      : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
  }

  private static String format (long ms, String pattern, TimeZone zone) {
    SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
    f.setTimeZone(zone);
    return f.format(new Date(ms));
  }

  private static void list (StringBuilder out, String heading, List<String> items) {
    if (items.isEmpty()) return;
    out.append("## ").append(heading).append("\n\n");
    for (int i = 0; i < items.size(); i++) out.append(i > 0 ? "\n" : "").append("- ").append(items.get(i));
    out.append("\n\n");
  }

  /** The people in it, each once, in the order the detail lists its speakers. */
  public static List<String> people (Meeting d) {
    Set<String> out = new LinkedHashSet<>();
    for (Speaker s : d.speakers) {
      String n = d.name(s.speaker);
      if (!n.isEmpty()) out.add(n);
    }
    return new ArrayList<>(out);
  }

  public static String markdown (Meeting d, Content content, TimeZone zone) {
    StringBuilder out = new StringBuilder("# ").append(d.title.isEmpty() ? "Meeting" : d.title).append("\n\n");
    List<String> meta = new ArrayList<>();
    if (d.start != null) meta.add(format(d.start, "d MMM yyyy, HH:mm", zone));
    if (d.duration != null && d.duration > 0) meta.add(clock(d.duration));
    if (d.place != null && !d.place.isEmpty()) meta.add(d.place);
    if (!meta.isEmpty()) out.append(String.join(" · ", meta)).append("\n\n");
    List<String> people = people(d);
    if (!people.isEmpty()) out.append("**With:** ").append(String.join(", ", people)).append("\n\n");
    if (content != Content.TRANSCRIPT) {
      if (!d.description.isEmpty()) out.append(trim(d.description)).append("\n\n");
      list(out, "Key points", d.keyPoints);
      list(out, "Decisions", d.decisions);
      if (!d.actions.isEmpty()) {
        out.append("## Action items\n\n");
        for (int i = 0; i < d.actions.size(); i++) {
          Action a = d.actions.get(i);
          List<String> who = new ArrayList<>();
          if (!a.owner.isEmpty()) who.add(a.owner);
          if (!a.due.isEmpty()) who.add(a.due);
          out.append(i > 0 ? "\n" : "").append("- [ ] ").append(a.task);
          if (!who.isEmpty()) out.append(" — ").append(String.join(" · ", who));
        }
        out.append("\n\n");
      }
      if (d.description.isEmpty() && d.keyPoints.isEmpty() && d.decisions.isEmpty() && d.actions.isEmpty()) {
        out.append("_No summary for this meeting._\n\n");
      }
    }
    if (content != Content.SUMMARY) {
      if (!d.turns.isEmpty()) {
        out.append("## Transcript\n\n");
        for (int i = 0; i < d.turns.size(); i++) {
          Turn t = d.turns.get(i);
          out.append(i > 0 ? "\n\n" : "").append("**").append(clock(t.start)).append(' ').append(d.name(t.speaker)).append(":** ").append(t.text);
        }
        out.append("\n");
      } else if (content == Content.TRANSCRIPT) {
        out.append("_No transcript for this meeting._\n\n");
      }
    }
    return trim(out.toString()) + "\n";
  }

  /** "2026-11-12 Meeting 1.md": date first so a folder of them sorts by time; safe on every file system. */
  public static String fileName (Meeting d, TimeZone zone) {
    String name = d.title.isEmpty() ? "Meeting" : d.title;
    if (d.start != null) name = format(d.start, "yyyy-MM-dd", zone) + " " + name;
    return safe(name) + ".md";
  }

  /** All in one file: "2026-11-16 – 2026-11-17 3 meetings.md" (one date when they are all on one day). */
  public static String combinedName (List<Meeting> ds, TimeZone zone) {
    String first = null, last = null;
    for (Meeting d : chronological(ds)) {
      if (d.start == null) continue;
      String day = format(d.start, "yyyy-MM-dd", zone);
      if (first == null) first = day;
      last = day;
    }
    String name = ds.size() + " meetings";
    if (first != null) name = (first.equals(last) ? first : first + " – " + last) + " " + name;
    return safe(name) + ".md";
  }

  /** The files to share: a file per meeting in the order given (same names numbered " 2"), or one with all of them. */
  public static List<File> files (List<Meeting> ds, Content content, Layout layout, TimeZone zone) {
    List<File> out = new ArrayList<>();
    if (ds.isEmpty()) return out;
    if (layout == Layout.ONE_FILE && ds.size() > 1) {
      StringBuilder text = new StringBuilder();
      for (Meeting d : chronological(ds)) {
        if (text.length() > 0) text.append("\n---\n\n");
        text.append(markdown(d, content, zone));
      }
      out.add(new File(combinedName(ds, zone), text.toString()));
      return out;
    }
    Set<String> taken = new HashSet<>();
    for (Meeting d : ds) out.add(new File(unique(fileName(d, zone), taken), markdown(d, content, zone)));
    return out;
  }

  /** Oldest first; meetings without a time after the others, each group in the order given. */
  public static List<Meeting> chronological (List<Meeting> ds) {
    List<Meeting> out = new ArrayList<>(ds);
    Collections.sort(out, (a, b) -> {
      if (a.start == null || b.start == null) return a.start == null ? (b.start == null ? 0 : 1) : -1;
      return Long.compare(a.start, b.start);
    }); // stable
    return out;
  }

  /** "Title.md", then "Title 2.md", "Title 3.md" (compared ignoring case, as the Mac's disk does). */
  static String unique (String name, Set<String> taken) {
    String base = name.endsWith(".md") ? name.substring(0, name.length() - 3) : name;
    String n = name;
    for (int i = 2; taken.contains(n.toLowerCase(Locale.ROOT)); i++) n = base + " " + i + ".md";
    taken.add(n.toLowerCase(Locale.ROOT));
    return n;
  }

  /** Characters no file system takes become "-", spaces at the ends go, at most 120 characters (before ".md"). */
  static String safe (String name) {
    StringBuilder b = new StringBuilder(name.length());
    for (int i = 0; i < name.length(); i++) {
      char c = name.charAt(i);
      b.append("/:\\?%*|\"<>\n\r\t".indexOf(c) >= 0 ? '-' : c);
    }
    String s = b.toString();
    int start = 0, end = s.length();
    while (start < end && isSpace(s.charAt(start))) start++;
    while (end > start && isSpace(s.charAt(end - 1))) end--;
    s = s.substring(start, end);
    int cut = s.codePointCount(0, s.length()) > 120 ? s.offsetByCodePoints(0, 120) : s.length();
    return s.substring(0, cut);
  }

  /** Swift's CharacterSet.whitespaces: tab and the space separators. */
  private static boolean isSpace (char c) {
    return c == '\t' || Character.getType(c) == Character.SPACE_SEPARATOR;
  }

  /** Swift's whitespacesAndNewlines at both ends. */
  static String trim (String s) {
    int start = 0, end = s.length();
    while (start < end && isSpaceOrNewline(s.charAt(start))) start++;
    while (end > start && isSpaceOrNewline(s.charAt(end - 1))) end--;
    return s.substring(start, end);
  }

  private static boolean isSpaceOrNewline (char c) {
    return isSpace(c) || (c >= 0x0A && c <= 0x0D) || c == 0x85 || c == 0x2028 || c == 0x2029;
  }

  // ------------------------------------------------------------------ the choice before sharing

  /** The share sheet's options, in its order; the first of each is the default. */
  public static final Content[] CONTENTS = {Content.BOTH, Content.SUMMARY, Content.TRANSCRIPT};
  public static final Layout[] LAYOUTS = {Layout.PER_MEETING, Layout.ONE_FILE};

  public static String label (Content c, boolean ru) {
    switch (c) {
      case SUMMARY: return ru ? "Только сводка" : "Summary only";
      case TRANSCRIPT: return ru ? "Только текст встречи" : "Transcript only";
      default: return ru ? "Сводка и текст встречи" : "Summary and transcript";
    }
  }

  public static String label (Layout l, boolean ru) {
    return l == Layout.ONE_FILE ? (ru ? "Всё в одном файле" : "All in one file") : (ru ? "Файл на каждую встречу" : "One file per meeting");
  }

  /** "Share 3 meetings" / "Поделиться 3 встречами", the sheet's title. */
  public static String title (int count, boolean ru) {
    if (!ru) return count == 1 ? "Share the meeting" : "Share " + count + " meetings";
    return count == 1 ? "Поделиться встречей" : "Поделиться " + count + " " + plural(count, "встречей", "встречами", "встречами");
  }

  /** "Loading 2 of 5…" while the details arrive. */
  public static String progress (int done, int total, boolean ru) {
    return ru ? "Загрузка " + done + " из " + total + "…" : "Loading " + done + " of " + total + "…";
  }

  /** The toast naming the meetings that could not be loaded (they are left out). */
  public static String skipped (List<String> titles, boolean ru) {
    String names = String.join(", ", titles);
    if (titles.size() == 1) return (ru ? "Не удалось загрузить, пропущена: " : "Couldn't load, left out: ") + names;
    return (ru ? "Не удалось загрузить, пропущены: " : "Couldn't load, left out: ") + names;
  }

  /** Russian plural forms: 1 встреча, 2 встречи, 5 встреч. */
  static String plural (int n, String one, String few, String many) {
    int m10 = n % 10, m100 = n % 100;
    if (m10 == 1 && m100 != 11) return one;
    if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return few;
    return many;
  }
}
