/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

/**
 * The owner's files (gateway GET /api/v1/files, side menu Files and a chat's files): one entry per file with its chat
 * and message, grouped by day for the list (pure, JVM-tested).
 */
public final class FileList {
  private FileList () { }

  public static final class Entry {
    public final String fileId, name, mimeType, kind, chatTitle;
    /** image, pdf, document, audio, video, archive, other (FileQuery.typeOf), or "transcript". */
    public final String type;
    public final long size, chatId, messageId, date;
    public final int index;
    public final boolean fromBot, missing;

    Entry (String fileId, String name, String mimeType, String kind, long size, long chatId, String chatTitle, long messageId,
           int index, long date, boolean fromBot, boolean missing) {
      this(fileId, name, mimeType, kind, size, chatId, chatTitle, messageId, index, date, fromBot, missing, null);
    }

    Entry (String fileId, String name, String mimeType, String kind, long size, long chatId, String chatTitle, long messageId,
           int index, long date, boolean fromBot, boolean missing, String type) {
      this.type = TRANSCRIPT.equals(kind) ? TRANSCRIPT : type != null && !type.isEmpty() ? type : FileQuery.typeOf(mimeType, kind, name);
      this.fileId = fileId;
      this.name = name;
      this.mimeType = mimeType;
      this.kind = kind;
      this.size = size;
      this.chatId = chatId;
      this.chatTitle = chatTitle;
      this.messageId = messageId;
      this.index = index;
      this.date = date;
      this.fromBot = fromBot;
      this.missing = missing;
    }

    /** The TdApi id of this file's bubble: a message with several files shows one bubble per file (TdFactory.messages). */
    public long tdMessageId () {
      return TdFactory.toTdMessageId(messageId) + index;
    }

    public boolean isPhoto () {
      return "photo".equals(kind);
    }

    public boolean isVideo () {
      return "video".equals(kind);
    }

    /** A meeting's transcript (owner, 2026-11-11: "in files we should also see meeting transcripts, not audio"). */
    public boolean isTranscript () {
      return TRANSCRIPT.equals(kind);
    }

    /** The meeting of a transcript entry, else null. */
    public String meetingId () {
      return isTranscript() ? fileId.substring(MEETING.length()) : null;
    }

    /** One file of one message: what a selection holds (a file id alone repeats when a file is forwarded). */
    public String key () {
      return chatId + ":" + messageId + ":" + index + ":" + fileId;
    }

    /** What the row shows, for "has the list changed?" (a reload with nothing new must not redraw the screen). */
    String shown () {
      return key() + "|" + name + "|" + size + "|" + chatTitle + "|" + date + "|" + missing;
    }
  }

  /** Whether two loads show the same rows: then the list on screen stays as it is (no rebind, no flash). */
  public static boolean sameRows (List<Entry> a, List<Entry> b) {
    if (a == null || b == null || a.size() != b.size()) return false;
    for (int i = 0; i < a.size(); i++) if (!a.get(i).shown().equals(b.get(i).shown())) return false;
    return true;
  }

  /**
   * Names for the entries of one zip, in order: each file's own name, with " (2)", " (3)" before the extension when the
   * name is already taken (case-insensitively, as most unzip tools treat them); "/" and "\" become "_"; empty: "file".
   */
  public static List<String> zipNames (List<String> names) {
    List<String> out = new ArrayList<>();
    java.util.Set<String> taken = new java.util.HashSet<>();
    for (String raw : names) {
      String name = raw == null ? "" : raw.trim().replace('/', '_').replace('\\', '_');
      if (name.isEmpty()) name = "file";
      int dot = name.lastIndexOf('.');
      String base = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
      String n = name;
      for (int i = 2; taken.contains(n.toLowerCase(java.util.Locale.ROOT)); i++) n = base + " (" + i + ")" + ext;
      taken.add(n.toLowerCase(java.util.Locale.ROOT));
      out.add(n);
    }
    return out;
  }

  /**
   * The selected files: long press starts it, taps toggle, the last untick ends it (as the chat list). It keeps files
   * across filters and searches (pick photos, then documents, then zip them together).
   */
  public static final class Selection {
    private final LinkedHashMap<String, Entry> picked = new LinkedHashMap<>();

    public boolean isActive () {
      return !picked.isEmpty();
    }

    public int count () {
      return picked.size();
    }

    public boolean contains (Entry e) {
      return picked.containsKey(e.key());
    }

    /** Ticks or unticks; true when the file is now selected. */
    public boolean toggle (Entry e) {
      if (picked.remove(e.key()) != null) return false;
      picked.put(e.key(), e);
      return true;
    }

    /** Every listed file; false when they all were already. */
    public boolean selectAll (List<Entry> entries) {
      int before = picked.size();
      for (Entry e : entries) if (!picked.containsKey(e.key())) picked.put(e.key(), e);
      return picked.size() != before;
    }

    /** Everything selected: those [entries] lists in its order, then the rest (picked under another filter). */
    public List<Entry> of (List<Entry> entries) {
      List<Entry> out = new ArrayList<>();
      java.util.Set<String> listed = new java.util.HashSet<>();
      if (entries != null) for (Entry e : entries) if (picked.containsKey(e.key()) && listed.add(e.key())) out.add(e);
      for (Map.Entry<String, Entry> p : picked.entrySet()) if (!listed.contains(p.getKey())) out.add(p.getValue());
      return out;
    }

    public void clear () {
      picked.clear();
    }
  }

  public static final String TRANSCRIPT = "transcript";
  private static final String MEETING = "meeting:";

  /** A finished meeting as a Files row: its transcript, dated when the meeting started (seconds). */
  public static Entry transcript (String meetingId, String title, long startSec) {
    String t = title == null || title.trim().isEmpty() ? "Meeting" : title.trim();
    return new Entry(MEETING + meetingId, t, "text/plain", TRANSCRIPT, 0, 0, "", 0, 0, startSec, false, false);
  }

  /**
   * The list a filter shows: the gateway's files and the meetings' transcripts, newest first. Transcripts only under
   * All and Transcripts, matching the search by title; files never under Transcripts.
   */
  public static List<Entry> merge (List<Entry> files, List<Entry> transcripts, String kind, String query) {
    List<Entry> out = new ArrayList<>();
    if (!TRANSCRIPT.equals(kind) && files != null) out.addAll(files);
    if ((kind == null || TRANSCRIPT.equals(kind)) && transcripts != null) {
      String q = query == null ? "" : query.trim().toLowerCase(java.util.Locale.ROOT);
      for (Entry t : transcripts) if (q.isEmpty() || t.name.toLowerCase(java.util.Locale.ROOT).contains(q)) out.add(t);
    }
    // Stable: equal dates keep files before transcripts, each in its own order.
    java.util.Collections.sort(out, (a, b) -> Long.compare(b.date, a.date));
    return out;
  }

  /** One transcript line: when it starts (seconds), who speaks, what was said. */
  public static final class Line {
    final double start;
    final String speaker, text;

    public Line (double start, String speaker, String text) {
      this.start = start;
      this.speaker = speaker;
      this.text = text;
    }
  }

  /** [12:05] or [1:02:05]. */
  public static String stamp (double seconds) {
    long s = Math.max(0, Math.round(Math.floor(seconds)));
    long h = s / 3600, m = s / 60 % 60, sec = s % 60;
    return h > 0 ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", h, m, sec) : String.format(java.util.Locale.ROOT, "%02d:%02d", m, sec);
  }

  /**
   * A transcript as the Transcript tab shows it, for Share and Zip: the title, a line under it (date, length), then one
   * paragraph per turn, "[mm:ss] Speaker: text"; a speaker who goes on keeps one paragraph per turn.
   */
  public static String transcriptText (String title, String subtitle, List<Line> lines) {
    StringBuilder b = new StringBuilder();
    b.append(title == null ? "" : title.trim()).append('\n');
    if (subtitle != null && !subtitle.trim().isEmpty()) b.append(subtitle.trim()).append('\n');
    b.append('\n');
    for (Line l : lines) {
      String t = l.text == null ? "" : l.text.trim();
      if (t.isEmpty()) continue;
      b.append('[').append(stamp(l.start)).append("] ").append(l.speaker == null || l.speaker.isEmpty() ? "?" : l.speaker).append(": ").append(t).append("\n\n");
    }
    return b.toString().trim() + "\n";
  }

  /** A file name for a transcript: the title, safe for every file system, with .txt. */
  public static String transcriptFileName (String title) {
    String n = title == null ? "" : title.trim().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
    if (n.length() > 80) n = n.substring(0, 80).trim();
    return (n.isEmpty() ? "Meeting" : n) + ".txt";
  }

  public static List<Entry> parse (String json) throws org.json.JSONException {
    org.json.JSONArray arr = new org.json.JSONObject(json).optJSONArray("files");
    List<Entry> out = new ArrayList<>();
    if (arr == null) return out;
    for (int i = 0; i < arr.length(); i++) {
      org.json.JSONObject f = arr.getJSONObject(i);
      out.add(new Entry(f.optString("fileId"), f.optString("name"), f.optString("mimeType", "application/octet-stream"),
        f.optString("kind", "document"), f.optLong("size"), f.optLong("chatId"), f.optString("chatTitle"), f.optLong("messageId"),
        f.optInt("index"), f.optLong("date"), "bot".equals(f.optString("from")), f.optBoolean("missing"), f.optString("type", "")));
    }
    return out;
  }

  /** Entries by local day (yyyy-mm-dd keys), in their order (newest first from the gateway). */
  public static Map<String, List<Entry>> byDay (List<Entry> entries, TimeZone tz) {
    Map<String, List<Entry>> out = new LinkedHashMap<>();
    java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT);
    f.setTimeZone(tz);
    for (Entry e : entries) {
      String day = f.format(new java.util.Date(e.date * 1000L));
      List<Entry> list = out.get(day);
      if (list == null) out.put(day, list = new ArrayList<>());
      list.add(e);
    }
    return out;
  }

  /** One file looked up by name (a search result or a mention opening its file): one chat's or every chat's, of one kind (null for all). */
  public static String path (long chatId, String kind, String query) {
    StringBuilder b = new StringBuilder("/api/v1/files?limit=300");
    if (chatId != 0) b.append("&chatId=").append(chatId);
    if (kind != null) b.append("&kind=").append(kind);
    if (query != null && !query.trim().isEmpty()) {
      try {
        b.append("&q=").append(java.net.URLEncoder.encode(query.trim(), "UTF-8"));
      } catch (java.io.UnsupportedEncodingException ignored) { }
    }
    return b.toString();
  }

  /**
   * One page of every file, or of one chat's ([chatId] 0: all), after [cursor] (the previous page's `next`; null for
   * the first): the screen loads them all and sorts, filters and searches on the phone (a few hundred files).
   */
  public static String pagePath (long chatId, String cursor) {
    StringBuilder b = new StringBuilder("/api/v1/files?limit=500");
    if (chatId != 0) b.append("&chatId=").append(chatId);
    if (cursor != null && !cursor.isEmpty()) {
      try {
        b.append("&before=").append(java.net.URLEncoder.encode(cursor, "UTF-8"));
      } catch (java.io.UnsupportedEncodingException ignored) { }
    }
    return b.toString();
  }

  /** The cursor of the next page, or null when this was the last. */
  public static String next (String json) throws org.json.JSONException {
    org.json.JSONObject o = new org.json.JSONObject(json);
    if (o.isNull("next")) return null;
    String n = o.optString("next", "");
    return n.isEmpty() ? null : n;
  }
}
