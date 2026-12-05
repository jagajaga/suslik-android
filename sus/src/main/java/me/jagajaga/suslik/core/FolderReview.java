/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reviewing the AI's folder suggestions chat by chat, as the Mac's Suggestions page does (SuslikKit
 * SuggestionReview.swift): an "add" suggestion with several chats is one item per chat (the chat opens, the owner
 * decides it, the next one opens); "create" is one item showing its first chat; "merge" is one item with no chat.
 * Find Similar's picks come first, the latest search on top. Pure (JVM-tested); the screens are app ui/SusFolderReview.
 */
// feature: chats.folders.suggestions.review
public final class FolderReview {
  private FolderReview () { }

  public static final class Item {
    public final SusFolders.Suggestion suggestion;
    /** The chat the item is about (0 for a merge). */
    public final long chatId;
    public final String chatTitle;

    Item (SusFolders.Suggestion suggestion, long chatId, String chatTitle) {
      this.suggestion = suggestion;
      this.chatId = chatId;
      this.chatTitle = chatTitle;
    }

    /** Stable while the other chats of the same suggestion are decided. */
    public String key () {
      return suggestion.id + ":" + chatId;
    }

    public String kind () {
      return suggestion.kind;
    }

    public boolean isAdd () {
      return "add".equals(suggestion.kind);
    }

    public boolean isCreate () {
      return "create".equals(suggestion.kind);
    }

    /** The chats that go into a folder when this item is accepted or sent to another folder. */
    public long[] chats () {
      if (isAdd()) return chatId != 0 ? new long[] {chatId} : new long[0];
      return suggestion.chatIds;
    }
  }

  /**
   * The chat list's pill: "3 folder suggestions". Short: with the star and the close button it must fit 260 dp beside
   * the compose button on a 360 dp screen.
   */
  public static String pillLabel (int n) {
    return n == 1 ? "1 folder suggestion" : n + " folder suggestions";
  }

  public static boolean isSimilar (SusFolders.Suggestion s) {
    return "add".equals(s.kind) && "similar".equals(s.source);
  }

  /** The review list: Find Similar's chats first (the latest search's folder on top), then the rest in server order. */
  public static List<Item> items (List<SusFolders.Suggestion> suggestions) {
    Map<Integer, Long> latest = new HashMap<>();
    List<SusFolders.Suggestion> similar = new ArrayList<>();
    List<SusFolders.Suggestion> rest = new ArrayList<>();
    for (SusFolders.Suggestion s : suggestions) {
      if (isSimilar(s)) {
        similar.add(s);
        Long was = latest.get(s.folderId);
        latest.put(s.folderId, was == null ? s.id : Math.max(was, s.id));
      } else {
        rest.add(s);
      }
    }
    similar.sort((a, b) -> {
      long la = latest.get(a.folderId), lb = latest.get(b.folderId);
      if (la != lb) return Long.compare(lb, la);
      return Long.compare(a.id, b.id);
    });
    List<Item> out = new ArrayList<>();
    for (List<SusFolders.Suggestion> group : java.util.Arrays.asList(similar, rest)) {
      for (SusFolders.Suggestion s : group) {
        switch (s.kind) {
          case "add":
            for (int i = 0; i < s.chatIds.length; i++) out.add(new Item(s, s.chatIds[i], title(s, i)));
            break;
          case "create":
            out.add(new Item(s, s.chatIds.length > 0 ? s.chatIds[0] : 0, s.chatIds.length > 0 ? title(s, 0) : ""));
            break;
          default:
            out.add(new Item(s, 0, ""));
        }
      }
    }
    return out;
  }

  private static String title (SusFolders.Suggestion s, int i) {
    return i < s.chatTitles.length && s.chatTitles[i] != null ? s.chatTitles[i] : "";
  }

  /**
   * The body of POST /api/v1/folders/suggestions/:id/accept|dismiss for this item: {"chatId": n} decides one chat of a
   * several-chat "add" suggestion; a whole suggestion (one chat, create, merge) gets {} (older servers understand it).
   */
  public static String decideBody (Item item) {
    try {
      JSONObject o = new JSONObject();
      if (item.isAdd() && item.chatId != 0 && item.suggestion.chatIds.length > 1) o.put("chatId", item.chatId);
      return o.toString();
    } catch (Exception e) {
      return "{}";
    }
  }

  /**
   * Lines a suggestion row's reason may take: it wraps, never cut (the owner: nothing cut off). A reason is at most
   * ~45 characters (the server's review), "Suslik would file this · " before it makes ~70, which is 3 lines on a
   * 360dp phone.
   */
  public static final int REASON_LINES = 3;

  /** The row's subtitle lines: where the chat goes, then the reason's (rowLines("") is 1). */
  public static int rowLines (String reason) {
    return reason == null || reason.isEmpty() ? 1 : 1 + REASON_LINES;
  }

  /**
   * The reason shown under an item, whatever its kind: the server's one line (empty from older servers), after
   * "Suslik would file this" when the organiser would file the chat by itself.
   */
  public static String reason (Item item) {
    return SusOrganiser.suggestionReason(item.isAdd() && item.suggestion.wouldFile, item.suggestion.why);
  }

  /** The body of POST /api/v1/folders (a new folder with these chats). */
  public static String newFolderBody (String title, String emoji, long[] chatIds) {
    try {
      JSONArray ids = new JSONArray();
      for (long id : chatIds) ids.put(id);
      return new JSONObject().put("title", title).put("emoji", emoji == null ? "" : emoji).put("chatIds", ids).toString();
    } catch (Exception e) {
      return "{}";
    }
  }

  /**
   * What opens once [decided] is answered: the next item of the list as it was that is still there, else the
   * nearest one before it (a decision can take other items with it); null when nothing is left (Mail's way, as the Mac).
   */
  public static Item next (List<Item> before, Item decided, List<Item> after) {
    if (after.isEmpty()) return null;
    int i = -1;
    for (int k = 0; k < before.size(); k++) if (before.get(k).key().equals(decided.key())) { i = k; break; }
    if (i >= 0) {
      for (int k = i + 1; k < before.size(); k++) {
        Item want = before.get(k);
        for (Item a : after) if (a.key().equals(want.key())) return a;
      }
      for (int k = i - 1; k >= 0; k--) {
        Item want = before.get(k);
        for (Item a : after) if (a.key().equals(want.key())) return a;
      }
    }
    for (Item a : after) if (!a.key().equals(decided.key())) return a;
    return null;
  }

  /** The folder's name as the bar shows it: "📁 Folder 1". */
  public static String folderName (SusFolders.View view, Item item) {
    if (item.isCreate()) return (item.suggestion.emoji.isEmpty() ? "" : item.suggestion.emoji + " ") + item.suggestion.title;
    SusFolders.Folder f = view != null ? view.folder(item.suggestion.folderId) : null;
    return f != null ? SusFolders.tabName(f) : "";
  }

  /** The Find Similar answer's suggestions (POST /api/v1/folders/:id/similar), as parsed suggestions. */
  public static List<SusFolders.Suggestion> parseSimilar (String json) {
    try {
      JSONObject o = new JSONObject(json);
      SusFolders.View v = SusFolders.parse(new JSONObject().put("folders", new JSONArray()).put("suggestions", o.optJSONArray("suggestions") != null ? o.getJSONArray("suggestions") : new JSONArray()).toString());
      return v != null ? v.suggestions : new ArrayList<>();
    } catch (Exception e) {
      return new ArrayList<>();
    }
  }

  /** How many chats Find Similar found. */
  public static int chatCount (List<SusFolders.Suggestion> suggestions) {
    int n = 0;
    for (SusFolders.Suggestion s : suggestions) n += s.chatIds.length;
    return n;
  }
}
