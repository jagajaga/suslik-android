/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The demo server's Tidy up (gateway src/tidy.js), the same example as the Mac and iPhone demo: in the Trips folder, four
 * chats about the Golvik trip ("Golvik hotel" pinned, so it asks; "Dinner in Golvik" with a background task, so it is
 * blocked) and, in Finance, two about Acme invoice #2291; one combine to undo ("Car insurance renewal"); and
 * a new chat whose first message looks like "Golvik hotel" (its continueHint, set in FakeBackend). Answers the tidy
 * API as the gateway does (the view, 409s with what to confirm or what is blocked, combine, "Not these", undo, the
 * hint's two answers) and sends the "tidy" event, the chats and the folders as they change.
 */
// feature: chats.folders.tidy
final class DemoTidy {
  private static final class Group {
    final long id;
    final String about, title, reason;
    final List<Long> chats = new ArrayList<>();
    String status = "pending";

    Group (long id, String about, String title, String reason) {
      this.id = id;
      this.about = about;
      this.title = title;
      this.reason = reason;
    }
  }

  private static final class Done {
    final long id, groupId, chatId, createdAt;
    final String title;
    final List<Long> archived = new ArrayList<>();
    final List<Integer> folders = new ArrayList<>();
    /** How many chats it was made from (the seeded one's are not on the demo server). */
    int count;
    boolean undone;

    Done (long id, long groupId, long chatId, String title, long createdAt) {
      this.id = id;
      this.groupId = groupId;
      this.chatId = chatId;
      this.title = title;
      this.createdAt = createdAt;
    }
  }

  private final FakeBackend fb;
  private final List<Group> groups = new ArrayList<>();
  private final List<Done> combines = new ArrayList<>();
  /** Chats that ask first ("pinned:<id>") or cannot be combined now, with the server's note. */
  private final Map<Long, String[]> held = new LinkedHashMap<>();
  private long nextCombine = 1;

  static final String PINNED_NOTE = "Pinned: it will be unpinned and archived";
  static final String BLOCKED_NOTE = "A background task is running here";

  DemoTidy (FakeBackend fb) {
    this.fb = fb;
    Group golvik = group(1, "the Golvik trip", "Golvik trip", "All plan the same 3–6 March trip: flights, hotel, dinner",
      "Flights to Golvik", "Golvik hotel", "Dinner in Golvik", "Golvik weather");
    group(2, "the Acme invoice", "Acme invoice", "Both about invoice #2291 and its €49 fee",
      "Acme invoice #2291", "Was the Acme fee taken twice?");
    if (!golvik.chats.isEmpty()) {
      // The same chats as the Mac and iPhone demo: the pinned hotel asks first, the dinner (background task) is held back.
      long hotel = fb.chatIdByTitle("Golvik hotel");
      if (hotel != 0) held.put(hotel, new String[] {"ask", PINNED_NOTE, "pinned:" + hotel});
      long dinner = fb.chatIdByTitle("Dinner in Golvik");
      if (dinner != 0) held.put(dinner, new String[] {"blocked", BLOCKED_NOTE, ""});
    }
    // One combine of yesterday, still to be undone: "Car insurance renewal" from two chats (not on the demo server: the
    // demo's archive stays empty).
    long car = fb.chatIdByTitle("Car insurance renewal");
    if (car != 0) {
      Done d = new Done(nextCombine++, 0, car, "Car insurance renewal", System.currentTimeMillis() / 1000L - 86400);
      d.count = 2;
      combines.add(d);
    }
  }

  private Group group (long id, String about, String title, String reason, String... chatTitles) {
    Group g = new Group(id, about, title, reason);
    for (String t : chatTitles) {
      long c = fb.chatIdByTitle(t);
      if (c != 0) g.chats.add(c);
    }
    if (g.chats.size() >= 2) groups.add(g);
    return g;
  }

  /** The demo's "Continue there?" on "Hotel check-in time", as the gateway's hintJson words it. */
  static Tidy.Hint hint (long chatId, String title) {
    return new Tidy.Hint(chatId, title, "This looks like “" + title + "” from 2 days ago. Continue there?", "Continue there", "Not now");
  }

  /** "2 days ago", as the gateway's ago(). */
  static String ago (long sec, long now) {
    long d = Math.max(0, now - sec);
    if (d < 3600) return "just now";
    if (d < 86400) {
      long h = Math.round(d / 3600.0);
      return h + (h == 1 ? " hour ago" : " hours ago");
    }
    long days = Math.round(d / 86400.0);
    return days + (days == 1 ? " day ago" : " days ago");
  }

  private Group find (long id) {
    for (Group g : groups) if (g.id == id) return g;
    return null;
  }

  /** The group's chats still there (not archived, not deleted). */
  private List<SusModel.ChatInfo> live (Group g) {
    List<SusModel.ChatInfo> out = new ArrayList<>();
    for (long id : g.chats) {
      SusModel.ChatInfo c = fb.serverChatOf(id);
      if (c != null && !c.archived) out.add(c);
    }
    return out;
  }

  private JSONObject groupJson (Group g, long now) throws JSONException {
    List<SusModel.ChatInfo> chats = live(g);
    if (chats.size() < 2) return null;
    JSONArray rows = new JSONArray();
    int usable = 0;
    for (SusModel.ChatInfo c : chats) {
      String[] h = held.get(c.id);
      String state = h != null ? h[0] : "ok";
      JSONArray confirm = new JSONArray();
      if (h != null && !h[2].isEmpty()) confirm.put(h[2]);
      if (!"blocked".equals(state)) usable++;
      rows.put(new JSONObject().put("id", c.id).put("title", c.title).put("updatedAt", c.updatedAt).put("when", ago(c.updatedAt, now))
        .put("state", state).put("note", h != null ? h[1] : "").put("confirm", confirm).put("checked", !"blocked".equals(state)));
    }
    if (usable < 2) return null;
    JSONArray folderIds = new JSONArray();
    for (Map.Entry<Integer, Set<Long>> f : fb.folders().membership().entrySet()) {
      int n = 0;
      for (SusModel.ChatInfo c : chats) if (f.getValue().contains(c.id)) n++;
      if (n >= 2) folderIds.put(f.getKey());
    }
    JSONArray ids = new JSONArray();
    for (SusModel.ChatInfo c : chats) ids.put(c.id);
    return new JSONObject().put("id", g.id).put("folderIds", folderIds).put("chatIds", ids)
      .put("headline", "These " + chats.size() + " chats are all about " + g.about).put("about", g.about).put("title", g.title)
      .put("reason", g.reason).put("chats", rows).put("score", 0.9);
  }

  private JSONObject combineJson (Done d) throws JSONException {
    SusModel.ChatInfo chat = fb.serverChatOf(d.chatId);
    String title = chat != null ? chat.title : d.title;
    int n = Math.max(d.count, d.archived.size());
    String chats = n == 1 ? "1 chat" : n + " chats";
    return new JSONObject().put("id", d.id).put("chatId", d.chatId).put("title", title).put("sourceIds", new JSONArray(d.archived))
      .put("text", "Combined " + chats + " into “" + title + "”")
      .put("undo", new JSONObject().put("question", "Undo combining?")
        .put("text", "The " + chats + " come back from the archive. What about the new chat?")
        .put("removeLabel", "Remove the new chat").put("keepLabel", "Keep it too"))
      .put("createdAt", d.createdAt);
  }

  synchronized String view () {
    long now = System.currentTimeMillis() / 1000L;
    try {
      JSONArray gs = new JSONArray();
      for (Group g : groups) {
        if (!"pending".equals(g.status)) continue;
        JSONObject j = groupJson(g, now);
        if (j != null) gs.put(j);
      }
      JSONArray recent = new JSONArray();
      for (int i = combines.size() - 1; i >= 0; i--) if (!combines.get(i).undone) recent.put(combineJson(combines.get(i)));
      return new JSONObject().put("groups", gs).put("recent", recent).put("computedAt", now - 600).put("computing", false).toString();
    } catch (JSONException e) {
      return "{\"groups\":[],\"recent\":[]}";
    }
  }

  private static final Pattern COMBINE = Pattern.compile("^/api/v1/tidy/groups/(\\d+)/(combine|dismiss)$");
  private static final Pattern UNDO = Pattern.compile("^/api/v1/tidy/combines/(\\d+)/undo$");
  private static final Pattern HINT = Pattern.compile("^/api/v1/tidy/hints/(\\d+)/(continue|dismiss)$");

  private static SusException refused (int status, String error, String key, JSONArray list) {
    SusException e = new SusException(status, error);
    try {
      JSONObject body = new JSONObject().put("error", error);
      if (key != null) body.put(key, list);
      e.body = body.toString();
    } catch (JSONException ignored) { }
    return e;
  }

  /** The answer (String) or the failure (SusException) for a tidy call; null when the path is not one. */
  Object route (String method, String path, String json) {
    if (path == null || !path.startsWith(Tidy.PATH)) return null;
    try {
      JSONObject body = json != null && !json.isEmpty() ? new JSONObject(json) : new JSONObject();
      if ("GET".equals(method) && path.equals(Tidy.PATH)) return view();
      if (!"POST".equals(method)) return new SusException(404, "Not found");
      if (path.equals(Tidy.PATH + "/demo-reset")) return reset();
      Matcher m = COMBINE.matcher(path);
      if (m.matches()) {
        long id = Long.parseLong(m.group(1));
        return "combine".equals(m.group(2)) ? combine(id, body) : dismiss(id);
      }
      m = UNDO.matcher(path);
      if (m.matches()) return undo(Long.parseLong(m.group(1)), body.optBoolean("keepNew", false));
      m = HINT.matcher(path);
      if (m.matches()) return hint(Long.parseLong(m.group(1)), "continue".equals(m.group(2)));
      return new SusException(404, "Not found");
    } catch (JSONException e) {
      return new SusException(400, "Bad JSON");
    }
  }

  /** The demo's start again (captures run its pages once per theme and size): combines undone, groups pending, the hint back. */
  private Object reset () {
    List<Done> made = new ArrayList<>();
    synchronized (this) {
      for (Done d : combines) if (d.groupId != 0 && !d.undone) made.add(d);
      for (Group g : groups) g.status = "pending";
    }
    for (Done d : made) undo(d.id, false);
    long checkIn = fb.chatIdByTitle("Hotel check-in time"), hotel = fb.chatIdByTitle("Golvik hotel");
    if (checkIn != 0 && hotel != 0) {
      fb.setArchived(checkIn, false);
      fb.setHint(checkIn, hint(hotel, "Golvik hotel"));
    }
    String v = view();
    fb.emitTidy(v);
    return v;
  }

  private Object dismiss (long id) {
    synchronized (this) {
      Group g = find(id);
      if (g == null) return new SusException(404, "Suggestion not found");
      if ("pending".equals(g.status)) g.status = "dismissed";
    }
    String v = view();
    fb.emitTidy(v);
    return v;
  }

  private Object combine (long id, JSONObject body) throws JSONException {
    Group g;
    List<SusModel.ChatInfo> chats = new ArrayList<>();
    synchronized (this) {
      g = find(id);
      if (g == null) return new SusException(404, "Suggestion not found");
      if (!"pending".equals(g.status)) return refused(409, "combined".equals(g.status) ? "These chats were already combined" : "This suggestion was turned down", null, null);
      JSONArray want = body.optJSONArray("chatIds");
      List<Long> ids = new ArrayList<>();
      if (want != null) for (int i = 0; i < want.length(); i++) if (!ids.contains(want.getLong(i))) ids.add(want.getLong(i));
      for (long c : ids) {
        if (!g.chats.contains(c)) return new SusException(400, "Only chats of this suggestion can be combined");
        SusModel.ChatInfo info = fb.serverChatOf(c);
        if (info == null) return new SusException(404, "Chat not found");
        if (info.archived) return refused(409, "One of these chats is already archived", null, null);
        chats.add(info);
      }
      if (chats.size() < 2) return new SusException(400, "Pick two or more chats to combine");
      JSONArray blocked = new JSONArray();
      String first = null;
      for (SusModel.ChatInfo c : chats) {
        String[] h = held.get(c.id);
        if (h != null && "blocked".equals(h[0])) {
          blocked.put(new JSONObject().put("chatId", c.id).put("note", h[1]));
          if (first == null) first = "“" + c.title + "” can’t be combined now: " + Character.toLowerCase(h[1].charAt(0)) + h[1].substring(1) + ". Uncheck it.";
        }
      }
      if (first != null) return refused(409, first, "blocked", blocked);
      java.util.Set<String> agreed = new java.util.HashSet<>();
      JSONArray confirm = body.optJSONArray("confirm");
      if (confirm != null) for (int i = 0; i < confirm.length(); i++) agreed.add(confirm.optString(i));
      JSONArray missing = new JSONArray();
      for (SusModel.ChatInfo c : chats) {
        String[] h = held.get(c.id);
        if (h != null && !h[2].isEmpty() && !agreed.contains(h[2])) missing.put(new JSONObject().put("token", h[2]).put("chatId", c.id).put("text", c.title + ": " + h[1]));
      }
      if (missing.length() > 0) return refused(409, "Confirm first", "confirm", missing);
      g.status = "combined";
    }
    // The new chat with a digest of each, in the folder it was combined from (and every folder holding all of them).
    // In the server's words (chat-merge.js buildDigestContext); the server's digest is written by its model, the demo's is
    // the chat's last answer.
    StringBuilder digest = new StringBuilder("I combined " + chats.size() + " chats into this one. The originals are archived and linked below.\n");
    List<Long> sourceIds = new ArrayList<>();
    for (SusModel.ChatInfo c : chats) {
      digest.append("\n**[").append(c.title).append("](suslik://chat/").append(c.id).append(")**\n").append(lastAnswer(c.id)).append('\n');
      sourceIds.add(c.id);
    }
    digest.append("\nCarry on here.");
    long now = System.currentTimeMillis() / 1000L;
    SusModel.ChatInfo made = fb.addCombinedChat(g.title, digest.toString().trim(), sourceIds);
    Done d;
    synchronized (this) {
      d = new Done(nextCombine++, g.id, made.id, g.title, now);
      d.archived.addAll(sourceIds);
      combines.add(d);
    }
    for (long c : sourceIds) fb.setArchived(c, true);
    int folderId = body.optInt("folderId", 0);
    for (Map.Entry<Integer, Set<Long>> f : fb.folders().membership().entrySet()) {
      if (f.getKey() == folderId || f.getValue().containsAll(sourceIds)) {
        fb.folders().addChat(f.getKey(), made.id, false);
        d.folders.add(f.getKey());
      }
    }
    fb.folders().emitNow();
    fb.emitTidy(view());
    JSONObject chat = ChatStore.chatJson(fb.serverChatOf(made.id));
    return new JSONObject().put("combine", combineJson(d)).put("chat", chat).toString();
  }

  private Object undo (long id, boolean keepNew) {
    Done d = null;
    synchronized (this) {
      for (Done x : combines) if (x.id == id) d = x;
      if (d == null) return new SusException(404, "Nothing to undo");
      if (d.undone) return view();
      d.undone = true;
      Group g = find(d.groupId);
      if (g != null && "combined".equals(g.status)) g.status = "pending";
    }
    for (long c : d.archived) fb.setArchived(c, false);
    if (!keepNew) fb.removeChat(d.chatId);
    fb.folders().emitNow();
    String v = view();
    fb.emitTidy(v);
    return v;
  }

  private Object hint (long chatId, boolean cont) throws JSONException {
    SusModel.ChatInfo chat = fb.serverChatOf(chatId);
    if (chat == null) return new SusException(404, "Chat not found");
    Tidy.Hint h = chat.continueHint;
    if (h == null) return new SusException(404, "No hint here");
    if (!cont) {
      SusModel.ChatInfo now = fb.setHint(chatId, null);
      return ChatStore.chatJson(now).toString();
    }
    SusModel.ChatInfo target = fb.serverChatOf(h.chatId);
    if (target == null) return new SusException(404, "That chat is gone");
    fb.moveOwnMessages(chatId, h.chatId);
    fb.setHint(chatId, null);
    fb.setArchived(chatId, true);
    return new JSONObject().put("chat", ChatStore.chatJson(fb.serverChatOf(h.chatId))).toString();
  }

  /** The chat's last answer, at most 140 characters: what the demo's digest says of it. */
  private String lastAnswer (long chatId) {
    List<SusModel.MessageInfo> list = fb.messagesOf(chatId);
    if (list == null) return "";
    for (int i = list.size() - 1; i >= 0; i--) {
      SusModel.MessageInfo m = list.get(i);
      if (m.fromBot && m.text != null && !m.text.isEmpty()) return m.text.length() > 140 ? m.text.substring(0, 139).trim() + "…" : m.text;
    }
    return "";
  }
}
