/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Chat folders (gateway src/folders.js): AI-built topic folders with the owner's changes, shown as Telegram X's folder
 * tabs. Pure (JVM-tested): parses the gateway's view, says which chats came in or went out of which folder, and maps
 * a folder to and from TDLib's ChatFolder (Telegram X's own folder screens edit it). A tab reads "emoji title".
 */
// feature: chats.folders
public final class SusFolders {
  private SusFolders () { }

  public static final class Folder {
    public final int id;
    public final String title, emoji, description;
    public final Set<Long> chatIds;

    public Folder (int id, String title, String emoji, String description, Set<Long> chatIds) {
      this.id = id;
      this.title = title;
      this.emoji = emoji;
      this.description = description;
      this.chatIds = chatIds;
    }
  }

  public static final class Suggestion {
    public final long id;
    public final String kind, text;
    public final long[] chatIds;
    /** "add": the folder the chats are suggested for (0 otherwise). */
    public int folderId;
    /** "create": the new folder's name. */
    public String title = "", emoji = "";
    /** "similar" for Find Similar's picks ("add" only), else empty. */
    public String source = "";
    /** Why the server suggests it, one short line in plain words ("add"; empty from older servers). */
    public String why = "";
    /** "add": the organiser would file this chat by itself once approved (feature chats.organiser). */
    public boolean wouldFile;
    /** The chats' titles as the gateway knows them, parallel to chatIds (may be shorter). */
    public String[] chatTitles = new String[0];

    public Suggestion (long id, String kind, String text, long[] chatIds) {
      this.id = id;
      this.kind = kind;
      this.text = text;
      this.chatIds = chatIds;
    }
  }

  public static final class View {
    public final List<Folder> folders;
    public final List<Suggestion> suggestions;
    public final boolean building;

    public View (List<Folder> folders, List<Suggestion> suggestions, boolean building) {
      this.folders = folders;
      this.suggestions = suggestions;
      this.building = building;
    }

    public Folder folder (int id) {
      for (Folder f : folders) if (f.id == id) return f;
      return null;
    }

    /** The folders a chat is in, in tab order. */
    public List<Folder> of (long chatId) {
      List<Folder> out = new ArrayList<>();
      for (Folder f : folders) if (f.chatIds.contains(chatId)) out.add(f);
      return out;
    }
  }

  public static final View EMPTY = new View(new ArrayList<>(), new ArrayList<>(), false);

  /** The gateway's GET /api/v1/folders answer or its "folders" live event; null when it is not one. */
  public static View parse (String json) {
    try {
      JSONObject o = new JSONObject(json);
      JSONArray fs = o.optJSONArray("folders");
      if (fs == null) return null;
      List<Folder> folders = new ArrayList<>();
      for (int i = 0; i < fs.length(); i++) {
        JSONObject f = fs.getJSONObject(i);
        Set<Long> ids = new LinkedHashSet<>();
        JSONArray c = f.optJSONArray("chatIds");
        if (c != null) for (int j = 0; j < c.length(); j++) ids.add(c.getLong(j));
        folders.add(new Folder(f.getInt("id"), f.optString("title", ""), f.optString("emoji", ""), f.optString("description", ""), ids));
      }
      List<Suggestion> suggestions = new ArrayList<>();
      JSONArray ss = o.optJSONArray("suggestions");
      if (ss != null) for (int i = 0; i < ss.length(); i++) {
        JSONObject s = ss.getJSONObject(i);
        JSONArray c = s.optJSONArray("chatIds");
        long[] ids = new long[c != null ? c.length() : 0];
        for (int j = 0; j < ids.length; j++) ids[j] = c.getLong(j);
        Suggestion sg = new Suggestion(s.getLong("id"), s.optString("kind", ""), s.optString("text", ""), ids);
        sg.folderId = s.optInt("folderId", 0);
        sg.title = s.optString("title", "");
        sg.emoji = s.optString("emoji", "");
        sg.source = s.optString("source", "");
        sg.why = s.optString("why", "").trim();
        sg.wouldFile = s.optBoolean("wouldFile", false);
        JSONArray t = s.optJSONArray("chatTitles");
        if (t != null) {
          sg.chatTitles = new String[t.length()];
          for (int j = 0; j < t.length(); j++) sg.chatTitles[j] = t.optString(j, "");
        }
        suggestions.add(sg);
      }
      return new View(folders, suggestions, o.optBoolean("building", false));
    } catch (Exception e) {
      return null;
    }
  }

  /** One chat's change: in (true) or out (false) of a folder. */
  public static final class Change {
    public final long chatId;
    public final int folderId;
    public final boolean in;

    Change (long chatId, int folderId, boolean in) {
      this.chatId = chatId;
      this.folderId = folderId;
      this.in = in;
    }
  }

  /** What changed between two views, chat by chat (a deleted folder takes all its chats out). */
  public static List<Change> diff (View before, View after) {
    List<Change> out = new ArrayList<>();
    Map<Integer, Set<Long>> was = new LinkedHashMap<>();
    for (Folder f : before.folders) was.put(f.id, f.chatIds);
    Map<Integer, Set<Long>> now = new LinkedHashMap<>();
    for (Folder f : after.folders) now.put(f.id, f.chatIds);
    for (Map.Entry<Integer, Set<Long>> e : now.entrySet()) {
      Set<Long> old = was.containsKey(e.getKey()) ? was.get(e.getKey()) : new LinkedHashSet<>();
      for (long id : e.getValue()) if (!old.contains(id)) out.add(new Change(id, e.getKey(), true));
      for (long id : old) if (!e.getValue().contains(id)) out.add(new Change(id, e.getKey(), false));
    }
    for (Map.Entry<Integer, Set<Long>> e : was.entrySet()) {
      if (now.containsKey(e.getKey())) continue;
      for (long id : e.getValue()) out.add(new Change(id, e.getKey(), false));
    }
    return out;
  }

  /** The tab's text: the emoji, then the title. */
  public static String tabName (Folder f) {
    return f.emoji == null || f.emoji.isEmpty() ? f.title : f.emoji + " " + f.title;
  }

  public static TdApi.ChatFolderName name (Folder f) {
    return new TdApi.ChatFolderName(new TdApi.FormattedText(tabName(f), new TdApi.TextEntity[0]), false);
  }

  public static TdApi.ChatFolderInfo info (Folder f) {
    return new TdApi.ChatFolderInfo(f.id, name(f), new TdApi.ChatFolderIcon("Custom"), -1, false, false);
  }

  public static TdApi.ChatFolderInfo[] infos (View v) {
    TdApi.ChatFolderInfo[] out = new TdApi.ChatFolderInfo[v.folders.size()];
    for (int i = 0; i < out.length; i++) out[i] = info(v.folders.get(i));
    return out;
  }

  /** TDLib's ChatFolder for Telegram X's folder screens: the folder's chats are its included chats. */
  public static TdApi.ChatFolder folder (Folder f) {
    long[] ids = new long[f.chatIds.size()];
    int i = 0;
    for (long id : f.chatIds) ids[i++] = id;
    return new TdApi.ChatFolder(name(f), new TdApi.ChatFolderIcon("Custom"), -1, false, new long[0], ids, new long[0],
      false, false, false, false, false, false, false, false);
  }

  /** {emoji, title} from a name Telegram X's editor wrote ("📁 Folder 1", or just a title). */
  public static String[] split (String name) {
    String s = name == null ? "" : name.trim();
    int cp = s.isEmpty() ? 0 : s.codePointAt(0);
    if (cp == 0 || !isPictograph(cp)) return new String[] {"", s};
    int end = 0;
    // The whole leading emoji: its code points, variation selectors, joiners and the pictographs they join.
    while (end < s.length()) {
      int c = s.codePointAt(end);
      if (end > 0 && !(isPictograph(c) || c == 0xFE0F || c == 0x200D || (c >= 0x1F3FB && c <= 0x1F3FF))) break;
      if (end > 0 && isPictograph(c) && s.codePointBefore(end) != 0x200D) break;
      end += Character.charCount(c);
    }
    return new String[] {s.substring(0, end), s.substring(end).trim()};
  }

  private static boolean isPictograph (int cp) {
    return (cp >= 0x1F000 && cp <= 0x1FAFF) || (cp >= 0x2600 && cp <= 0x27BF) || (cp >= 0x2B00 && cp <= 0x2BFF) || (cp >= 0x1F1E6 && cp <= 0x1F1FF);
  }

  /** The included chats Telegram X's editor sends, minus and plus what the folder has: {toAdd, toRemove}. */
  public static long[][] membershipEdit (Folder f, long[] included) {
    Set<Long> want = new LinkedHashSet<>();
    for (long id : included) want.add(id);
    List<Long> add = new ArrayList<>();
    for (long id : want) if (!f.chatIds.contains(id)) add.add(id);
    List<Long> remove = new ArrayList<>();
    for (long id : f.chatIds) if (!want.contains(id)) remove.add(id);
    return new long[][] {toArray(add), toArray(remove)};
  }

  private static long[] toArray (List<Long> l) {
    long[] a = new long[l.size()];
    for (int i = 0; i < a.length; i++) a[i] = l.get(i);
    return a;
  }
}
