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
