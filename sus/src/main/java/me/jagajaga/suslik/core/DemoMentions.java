/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The offline demo's @-mention picker (GET /api/v1/mentions, gateway docs/MENTIONS.md): the demo's people, meetings,
 * notes, chats, files, a folder and inbox items, matched by word prefix in either script (a little transliteration so
 * "@блейк" finds Blake), filtered by type, "@" alone suggesting the chat's own context first.
 */
// feature: chat.mentions
final class DemoMentions {
  private DemoMentions () { }

  /** [type, ref, title, subtitle, emoji, also-known-as] */
  private static final String[][] FIXED = {
    {"person", "person:v_blake", "Blake Ito", "Founder · 4 meetings", "", "блейк ито"},
    {"person", "person:v_celeste", "Celeste Jarvis", "6 meetings · last 28 Oct", "", "селеста"},
    {"person", "person:v_conrad", "Conrad Doyle", "Mapwise · 2 meetings", "", "конрад"},
    {"person", "person:v_ari", "Ari Basso", "4 meetings", "", "ари бассо"},
    {"person", "person:v_frederico", "Frederico Rios", "Mapwise · 3 meetings", "", "фредерико"},
    {"meeting", "meeting:demo-meeting-1", "Meeting 1", "Today · Blake Ito, Ari Basso", "", "встреча 1"},
    {"meeting", "meeting:demo-startup", "Meeting 2", "Today 18:57 · 1 h 42 min", "", "встреча 2"},
    {"note", "note:People/Blake Ito.md", "Blake Ito", "People", "", "заметка"},
    {"note", "note:Projects/Note 2.md", "Note 2", "Projects", "", "заметка 2"},
    {"folder", "folder:1", "Folder 1", "3 chats", "📁", "папка 1"},
    {"inbox", "inbox:demo1", "Reminder 1", "Reminder · due today", "", "напоминание"},
  };

  static String answer (String path, List<SusModel.ChatInfo> chats) {
    String q = "", type = null;
    long chatId = 0;
    for (String kv : path.substring(path.indexOf('?') + 1).split("&")) {
      try {
        if (kv.startsWith("q=")) q = URLDecoder.decode(kv.substring(2), "UTF-8");
        else if (kv.startsWith("type=")) type = URLDecoder.decode(kv.substring(5), "UTF-8");
        else if (kv.startsWith("chatId=")) chatId = Long.parseLong(kv.substring(7));
      } catch (Exception ignored) { }
    }
    q = q.trim();
    int colon = q.indexOf(':');
    if (colon > 0 && Mentions.typeAlias(q.substring(0, colon)) != null) {
      type = Mentions.typeAlias(q.substring(0, colon));
      q = q.substring(colon + 1).trim();
    }
    if (type != null && !Mentions.TYPES.contains(type)) type = null;
    String needle = q.toLowerCase(Locale.ROOT);
    List<String[]> all = new ArrayList<>();
    for (String[] f : FIXED) all.add(f);
    for (SusModel.ChatInfo c : chats) all.add(new String[] {"chat", "chat:" + c.id, c.title, c.id == chatId ? "This chat" : "Chat", "", ""});
    for (int i = 0; i < DemoFiles.FILES.length; i++) {
      String[] f = DemoFiles.FILES[i];
      all.add(new String[] {"file", "file:" + DemoFiles.PREFIX + i, f[3], "in " + f[0], "", ""});
    }
    try {
      JSONArray items = new JSONArray();
      for (String[] f : all) {
        if (items.length() >= Mentions.LIMIT) break;
        if (type != null && !type.equals(f[0])) continue;
        int at = needle.isEmpty() ? 0 : wordAt(f[2], needle);
        boolean alias = at < 0 && !needle.isEmpty() && wordAt(f[5], needle) >= 0;
        if (!needle.isEmpty() && at < 0 && !alias) continue;
        if (needle.isEmpty() && type == null && !"person".equals(f[0]) && !"meeting".equals(f[0]) && !"chat".equals(f[0])) continue;
        JSONObject it = new JSONObject().put("type", f[0]).put("ref", f[1]).put("label", f[2]).put("title", f[2]).put("subtitle", f[3])
          .put("deepLink", Mentions.deepLink(f[1], -1));
        if (!f[4].isEmpty()) it.put("emoji", f[4]);
        if (!needle.isEmpty() && at >= 0) it.put("titleHighlights", new JSONArray().put(new JSONArray().put(at).put(at + needle.length())));
        if (needle.isEmpty() && "meeting".equals(f[0])) it.put("context", "recent");
        items.put(it);
      }
      JSONArray types = new JSONArray();
      for (String t : Mentions.TYPES) types.put(t);
      return new JSONObject().put("query", new JSONObject().put("text", q).put("type", type == null ? JSONObject.NULL : type))
        .put("types", types).put("items", items).toString();
    } catch (JSONException e) {
      return "{\"items\":[]}";
    }
  }

  /** Where a word of [text] starts with [needle] (case-insensitive), -1 for none. */
  static int wordAt (String text, String needle) {
    String t = text.toLowerCase(Locale.ROOT);
    int from = 0;
    while (true) {
      int i = t.indexOf(needle, from);
      if (i < 0) return -1;
      if (i == 0 || !Character.isLetterOrDigit(t.charAt(i - 1))) return i;
      from = i + 1;
    }
  }

  /** The demo bot's answer to a message with mentions: it names what it was given, as the real bot gets it. */
  static String answer (List<Mentions.Mention> mentions) {
    StringBuilder b = new StringBuilder("Got the context for ");
    for (int i = 0; i < mentions.size(); i++) {
      Mentions.Mention m = mentions.get(i);
      if (i > 0) b.append(i == mentions.size() - 1 ? " and " : ", ");
      b.append("**").append(m.label).append("** (").append(kind(m.type)).append(')');
    }
    return b.append(". Here is what I know.").toString();
  }

  private static String kind (String type) {
    switch (type) {
      case Mentions.PERSON: return "person";
      case Mentions.MEETING: return "meeting";
      case Mentions.CHAT: return "chat";
      case Mentions.FILE: return "file";
      case Mentions.NOTE: return "note";
      case Mentions.FOLDER: return "folder";
      default: return "inbox item";
    }
  }
}
