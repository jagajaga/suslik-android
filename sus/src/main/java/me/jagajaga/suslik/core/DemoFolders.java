/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The demo server's folders (gateway src/folders.js): a few topic folders over the demo chats, "Week plan" in two of
 * them, and one pending suggestion. Answers the folder API like the gateway and sends the "folders" event on change.
 * Decides "create" and "merge" suggestions as the gateway does too: tests put them in to run a mixed batch
 * (core/SuggestionSelection).
 */
final class DemoFolders {
  private static final class Folder {
    final int id;
    String title, emoji;
    final Set<Long> chats = new LinkedHashSet<>();
    final Set<Long> removed = new LinkedHashSet<>();

    Folder (int id, String title, String emoji) {
      this.id = id;
      this.title = title;
      this.emoji = emoji;
    }
  }

  /** A pending suggestion: "add" (the demo's own), or "create" and "merge" as the gateway makes them (tests). */
  private static final class Suggestion {
    final long id;
    final int folderId;
    final List<Long> chats = new ArrayList<>();
    final String source;
    String kind = "add";
    /** Why it is suggested (the gateway's review), shown under the row. */
    String why = "";
    /** The organiser would file this chat by itself ("wouldFile", feature chats.organiser). */
    boolean wouldFile;
    /** "create": the new folder's name. */
    String title = "", emoji = "";
    /** "merge": the folder that goes, and the one that takes its chats. */
    int fromId, intoId;

    Suggestion (long id, int folderId, String source) {
      this.id = id;
      this.folderId = folderId;
      this.source = source;
    }
  }

  private final FakeBackend fb;
  private final List<Folder> folders = new ArrayList<>();
  private int nextId = 1;
  /** Pending suggestions: at first, Week plan for Folder 1 and Trip to Varmond for Trips, each with its reason. */
  private final List<Suggestion> suggestions = new ArrayList<>();
  /** Chats dismissed for a folder ("folderId:chatId"): never suggested for it again. */
  private final Set<String> declined = new LinkedHashSet<>();
  private long nextSuggestion = 1;

  DemoFolders (FakeBackend fb) {
    this.fb = fb;
    Folder money = add("Folder 1", "📁", "Meeting 1", "Chat A", "Follow-up with Blake");
    Folder mail = add("Mail", "📧", "Mail triage", "Promotions cleanup", "Inbox since Friday");
    add("Plans", "🗓️", "Trip to Varmond", "Week plan", "Dinner on Thursday");
    add("Work", "💻", "Code review", "Week plan");
    // Tidy up's demo (DemoTidy, the same as the Mac's): the Golvik trip in Trips, the Acme invoice in Finance.
    Folder trips = add("Trips", "🧳", "Flights to Golvik", "Golvik hotel", "Dinner in Golvik", "Golvik weather", "Hotel check-in time",
      "Cabin booking for the weekend", "Packing list for the cabin");
    add("Finance", "💶", "Acme invoice #2291", "Was the Acme fee taken twice?", "Car insurance renewal");
    // What the gateway's review makes of these chats: one folder per chat, the one he keeps such chats in, with its
    // reason. Week plan's promises to Blake go with the other Blake chats (Folder 1); the Varmond trip goes to Trips,
    // where the Golvik trip is (never Work, never a new "Travel" next to Trips).
    Object[][] firstOnes = {
      {"Week plan", money, "Items for Blake, like Follow-up with Blake"},
      {"Trip to Varmond", trips, "A trip, like your Golvik chats"},
    };
    for (Object[] t : firstOnes) {
      long id = fb.chatIdByTitle((String) t[0]);
      if (id == 0) continue;
      Suggestion s = new Suggestion(nextSuggestion++, ((Folder) t[1]).id, "");
      s.chats.add(id);
      s.why = (String) t[2];
      // The organiser's demo: the trip is one it would file in Trips by itself.
      s.wouldFile = "Trip to Varmond".equals(t[0]);
      suggestions.add(s);
    }
    if (money.chats.isEmpty() && mail.chats.isEmpty()) folders.clear();
  }

  private Folder add (String title, String emoji, String... chatTitles) {
    Folder f = new Folder(nextId++, title, emoji);
    for (String t : chatTitles) {
      long id = fb.chatIdByTitle(t);
      if (id != 0) f.chats.add(id);
    }
    folders.add(f);
    return f;
  }

  /** Each folder's chats, in tab order (DemoTidy: which folders hold a group). */
  synchronized java.util.Map<Integer, Set<Long>> membership () {
    java.util.Map<Integer, Set<Long>> out = new java.util.LinkedHashMap<>();
    for (Folder f : folders) out.put(f.id, new LinkedHashSet<>(f.chats));
    return out;
  }

  /** A chat filed in a folder by the server itself (a combined chat, a chat started in a folder). */
  synchronized void addChat (int folderId, long chatId, boolean emit) {
    Folder f = folder(folderId);
    if (f == null || !f.chats.add(chatId)) return;
    f.removed.remove(chatId);
    if (emit) changed();
  }

  /** Tells the app the folders as they are now (after DemoTidy filed chats without telling). */
  synchronized void emitNow () {
    changed();
  }

  private Folder folder (int id) {
    for (Folder f : folders) if (f.id == id) return f;
    return null;
  }

  synchronized String view () {
    try {
      JSONArray fs = new JSONArray();
      int pos = 0;
      for (Folder f : folders) {
        JSONArray ids = new JSONArray();
        for (long id : f.chats) if (fb.hasChat(id)) ids.put(id);
        fs.put(new JSONObject().put("id", f.id).put("title", f.title).put("emoji", f.emoji).put("description", "").put("origin", "auto").put("position", pos++).put("chatIds", ids));
      }
      JSONArray ss = new JSONArray();
      Set<Long> held = fb.organiserHeld();
      // As the gateway: a suggestion about a folder that is gone is stale.
      for (Suggestion s : new ArrayList<>(suggestions)) {
        // As the gateway: a merge whose folders do not share most of their chats (MERGE_OVERLAP) is stale too.
        boolean stale = "add".equals(s.kind) ? folder(s.folderId) == null
          : "merge".equals(s.kind) && (folder(s.fromId) == null || folder(s.intoId) == null || !mergeFits(folder(s.fromId), folder(s.intoId)));
        if (stale) {
          suggestions.remove(s);
          continue;
        }
        // As the gateway: a chat the organiser is putting away waits, unshown, until he keeps it.
        List<Long> shown = shown(s, held);
        if (!"merge".equals(s.kind) && shown.isEmpty()) continue;
        ss.put(json(s, shown));
      }
      return new JSONObject().put("folders", fs).put("suggestions", ss).put("building", false).put("builtAt", 1).toString();
    } catch (Exception e) {
      return "{\"folders\":[],\"suggestions\":[]}";
    }
  }

  private static final Pattern ONE = Pattern.compile("^/api/v1/folders/(\\d+)$");
  private static final Pattern CHAT = Pattern.compile("^/api/v1/folders/(\\d+)/chats/(\\d+)$");
  private static final Pattern DECIDE = Pattern.compile("^/api/v1/folders/suggestions/(\\d+)/(accept|dismiss)$");
  private static final Pattern SIMILAR = Pattern.compile("^/api/v1/folders/(\\d+)/similar$");

  /** A suggestion's chats he is shown: not the ones the organiser is putting away (held). */
  private static List<Long> shown (Suggestion s, Set<Long> held) {
    List<Long> out = new ArrayList<>();
    for (long id : s.chats) if (!held.contains(id)) out.add(id);
    return out;
  }

  private JSONObject json (Suggestion s, List<Long> chats) throws Exception {
    Folder target = folder(s.folderId);
    JSONArray ids = new JSONArray();
    JSONArray titles = new JSONArray();
    for (long id : chats) {
      ids.put(id);
      titles.put(fb.chatTitle(id));
    }
    if ("create".equals(s.kind)) {
      return new JSONObject().put("id", s.id).put("kind", "create").put("title", s.title).put("emoji", s.emoji).put("chatIds", ids).put("chatTitles", titles)
        .put("why", chats.size() + " chat" + (chats.size() == 1 ? "" : "s") + " on this, and no folder covers it")
        .put("text", "New folder \"" + s.emoji + " " + s.title + "\" with " + chats.size() + " chat" + (chats.size() == 1 ? "" : "s"));
    }
    if ("merge".equals(s.kind)) {
      Folder a = folder(s.fromId), b = folder(s.intoId);
      return new JSONObject().put("id", s.id).put("kind", "merge").put("fromId", s.fromId).put("intoId", s.intoId).put("chatIds", ids).put("chatTitles", titles)
        .put("why", mergeWhy(a, b))
        .put("text", "Merge \"" + (a != null ? a.emoji + " " + a.title : "") + "\" into \"" + (b != null ? b.emoji + " " + b.title : "") + "\"");
    }
    JSONObject o = new JSONObject().put("id", s.id).put("kind", "add").put("folderId", s.folderId).put("chatIds", ids).put("chatTitles", titles)
      .put("text", "Add " + chats.size() + " to \"" + (target != null ? target.emoji + " " + target.title : "") + "\"");
    if (!s.source.isEmpty()) o.put("source", s.source);
    if (s.wouldFile) o.put("wouldFile", true);
    // As the gateway: every suggestion says why; a Find Similar pick is like the chats in its folder.
    o.put("why", !s.why.isEmpty() ? s.why : "Like the chats in " + (target != null ? target.title : "this folder"));
    return o;
  }

  /** The gateway's rule (src/folders.js MERGE_OVERLAP): 60% of the folder that goes is in the other already. */
  static boolean mergeFits (Folder a, Folder b) {
    int shared = 0;
    for (long c : a.chats) if (b.chats.contains(c)) shared++;
    return shared > 0 && shared >= 0.6 * a.chats.size();
  }

  /** A merge's reason as the gateway words it: how much of the folder that goes is already in the other. */
  private static String mergeWhy (Folder a, Folder b) {
    if (a == null || b == null) return "";
    int shared = 0;
    for (long c : a.chats) if (b.chats.contains(c)) shared++;
    if (shared == a.chats.size()) return a.chats.size() == 1 ? "Its only chat is already in " + b.title : "All " + shared + " of its chats are already in " + b.title;
    return shared + " of " + a.title + "'s " + a.chats.size() + " chats are already in " + b.title;
  }

  /** Tests: a pending "add" suggestion (these chats for that folder), as the gateway's organiser makes. */
  synchronized long suggestAdd (int folderId, long... chats) {
    Suggestion s = new Suggestion(nextSuggestion++, folderId, "");
    for (long id : chats) s.chats.add(id);
    suggestions.add(s);
    return s.id;
  }

  /** Tests: a pending "create" suggestion (a new folder with these chats). */
  synchronized long suggestCreate (String title, String emoji, long... chats) {
    Suggestion s = new Suggestion(nextSuggestion++, 0, "");
    s.kind = "create";
    s.title = title;
    s.emoji = emoji;
    for (long id : chats) s.chats.add(id);
    suggestions.add(s);
    return s.id;
  }

  /** Tests: a pending "merge" suggestion (folder [fromId] into [intoId]); it is about folders, it has no chat. */
  synchronized long suggestMerge (int fromId, int intoId) {
    Suggestion s = new Suggestion(nextSuggestion++, 0, "");
    s.kind = "merge";
    s.fromId = fromId;
    s.intoId = intoId;
    suggestions.add(s);
    return s.id;
  }

  /** Tests: was this chat dismissed for this folder (so it is never suggested for it again)? */
  synchronized boolean declined (int folderId, long chatId) {
    return declined.contains(folderId + ":" + chatId);
  }

  private Suggestion suggestion (long id) {
    for (Suggestion s : suggestions) if (s.id == id) return s;
    return null;
  }

  /** Find Similar in the demo: every other chat not in the folder, never dismissed for it and not held by the organiser, one suggestion each. */
  private String similar (Folder f) throws Exception {
    JSONArray out = new JSONArray();
    Set<Long> held = fb.organiserHeld();
    for (long id : fb.chatIds()) {
      if (f.chats.contains(id) || f.removed.contains(id) || declined.contains(f.id + ":" + id) || held.contains(id)) continue;
      boolean pending = false;
      for (Suggestion s : suggestions) if (s.folderId == f.id && s.chats.contains(id)) pending = true;
      if (pending || out.length() >= 3) continue;
      Suggestion s = new Suggestion(nextSuggestion++, f.id, "similar");
      s.chats.add(id);
      suggestions.add(s);
      out.put(json(s, s.chats));
    }
    changed();
    return new JSONObject().put("suggestions", out).toString();
  }

  /** The answer for a folder API call, or null when the path is not one (404 is "{}" with error set by the caller). */
  synchronized String route (String method, String path, String json) {
    if (path == null || !path.startsWith("/api/v1/folders")) return null;
    try {
      JSONObject body = json != null && !json.isEmpty() ? new JSONObject(json) : new JSONObject();
      if ("GET".equals(method) && (path.equals("/api/v1/folders") || path.equals("/api/v1/folders/suggestions"))) return view();
      if ("POST".equals(method) && path.equals("/api/v1/folders")) {
        Folder f = new Folder(nextId++, body.optString("title", "Folder"), body.optString("emoji", "📁"));
        JSONArray ids = body.optJSONArray("chatIds");
        if (ids != null) for (int i = 0; i < ids.length(); i++) f.chats.add(ids.getLong(i));
        folders.add(f);
        changed();
        return new JSONObject().put("id", f.id).put("title", f.title).toString();
      }
      if ("POST".equals(method) && path.equals("/api/v1/folders/order")) {
        JSONArray ids = body.optJSONArray("ids");
        List<Folder> ordered = new ArrayList<>();
        if (ids != null) for (int i = 0; i < ids.length(); i++) { Folder f = folder(ids.getInt(i)); if (f != null && !ordered.contains(f)) ordered.add(f); }
        for (Folder f : folders) if (!ordered.contains(f)) ordered.add(f);
        folders.clear();
        folders.addAll(ordered);
        changed();
        return view();
      }
      if ("POST".equals(method) && path.equals("/api/v1/folders/rebuild")) return view();
      Matcher m = DECIDE.matcher(path);
      if ("POST".equals(method) && m.matches()) {
        Suggestion s = suggestion(Long.parseLong(m.group(1)));
        if (s == null) return "";
        boolean accept = "accept".equals(m.group(2));
        // He decides what he was shown: a chat the organiser holds back was not on it (as the gateway).
        List<Long> decided = shown(s, fb.organiserHeld());
        if (!"add".equals(s.kind)) {
          // The whole suggestion, as the gateway: a new folder with its chats, or one folder into another.
          if (accept && "create".equals(s.kind)) {
            Folder made = new Folder(nextId++, s.title, s.emoji.isEmpty() ? "📁" : s.emoji);
            made.chats.addAll(decided);
            folders.add(made);
          } else if (accept) {
            Folder from = folder(s.fromId), into = folder(s.intoId);
            if (from == null || into == null) return "";
            into.chats.addAll(from.chats);
            folders.remove(from);
          }
          suggestions.remove(s);
          changed();
          return view();
        }
        if (body.has("chatId")) {
          long one = body.getLong("chatId");
          if (!s.chats.contains(one)) return "";
          decided.clear();
          decided.add(one);
        }
        Folder f = folder(s.folderId);
        for (long id : decided) {
          if (accept && f != null) f.chats.add(id);
          if (!accept) declined.add(s.folderId + ":" + id);
          s.chats.remove(id);
        }
        if (s.chats.isEmpty()) suggestions.remove(s);
        changed();
        return view();
      }
      m = SIMILAR.matcher(path);
      if ("POST".equals(method) && m.matches()) {
        Folder f = folder(Integer.parseInt(m.group(1)));
        return f == null ? "" : similar(f);
      }
      m = ONE.matcher(path);
      if (m.matches()) {
        Folder f = folder(Integer.parseInt(m.group(1)));
        if (f == null) return "";
        if ("PATCH".equals(method)) {
          if (body.has("title")) f.title = body.getString("title");
          if (body.has("emoji")) f.emoji = body.getString("emoji");
        } else if ("DELETE".equals(method)) {
          folders.remove(f);
        }
        changed();
        return new JSONObject().put("id", f.id).toString();
      }
      m = CHAT.matcher(path);
      if (m.matches()) {
        Folder f = folder(Integer.parseInt(m.group(1)));
        if (f == null) return "";
        long chat = Long.parseLong(m.group(2));
        if ("PUT".equals(method)) { f.chats.add(chat); f.removed.remove(chat); } else if ("DELETE".equals(method)) { f.chats.remove(chat); f.removed.add(chat); }
        changed();
        return new JSONObject().put("id", f.id).toString();
      }
    } catch (Exception e) {
      return "";
    }
    return null;
  }

  private void changed () {
    fb.emitFolders(view());
  }
}
