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
    public final long size, chatId, messageId, date;
    public final int index;
    public final boolean fromBot, missing;

    Entry (String fileId, String name, String mimeType, String kind, long size, long chatId, String chatTitle, long messageId,
           int index, long date, boolean fromBot, boolean missing) {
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

  /** The selected files: long press starts it, taps toggle, the last untick ends it (as the chat list). */
  public static final class Selection {
    private final java.util.LinkedHashSet<String> keys = new java.util.LinkedHashSet<>();

    public boolean isActive () {
      return !keys.isEmpty();
    }

    public int count () {
      return keys.size();
    }

    public boolean contains (Entry e) {
      return keys.contains(e.key());
    }

    /** Ticks or unticks; true when the file is now selected. */
    public boolean toggle (Entry e) {
      if (keys.remove(e.key())) return false;
      keys.add(e.key());
      return true;
    }

    /** Every listed file; false when they all were already. */
    public boolean selectAll (List<Entry> entries) {
      int before = keys.size();
      for (Entry e : entries) keys.add(e.key());
      return keys.size() != before;
    }

    /** The selected entries among [entries], in list order (a reload may drop some). */
    public List<Entry> of (List<Entry> entries) {
      List<Entry> out = new ArrayList<>();
      if (entries != null) for (Entry e : entries) if (keys.contains(e.key())) out.add(e);
      return out;
    }

    /** Keeps only what the list still shows (after a filter, search or reload). */
    public void retain (List<Entry> entries) {
      java.util.Set<String> now = new java.util.HashSet<>();
      if (entries != null) for (Entry e : entries) now.add(e.key());
      keys.retainAll(now);
    }

    public void clear () {
      keys.clear();
    }
  }

  /** The kinds a filter chip keeps: null for all; "audio" takes voice notes too (as the gateway). */
  public static String filterKind (int chip) {
    switch (chip) {
      case 1: return "photo";
      case 2: return "document";
      case 3: return "audio";
      default: return null;
    }
  }

  public static List<Entry> parse (String json) throws org.json.JSONException {
    org.json.JSONArray arr = new org.json.JSONObject(json).optJSONArray("files");
    List<Entry> out = new ArrayList<>();
    if (arr == null) return out;
    for (int i = 0; i < arr.length(); i++) {
      org.json.JSONObject f = arr.getJSONObject(i);
      out.add(new Entry(f.optString("fileId"), f.optString("name"), f.optString("mimeType", "application/octet-stream"),
        f.optString("kind", "document"), f.optLong("size"), f.optLong("chatId"), f.optString("chatTitle"), f.optLong("messageId"),
        f.optInt("index"), f.optLong("date"), "bot".equals(f.optString("from")), f.optBoolean("missing")));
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

  /** The API path: every file, or one chat's, of one kind (null for all) and matching a name. */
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
}
