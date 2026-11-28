/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Tidy up (gateway src/tidy.js, docs/API.md "Tidy up: similar chats"): in a folder, chats about one matter are offered
 * for combining into one chat. The server words everything (headline, reason, per-chat notes, what to confirm, undo);
 * the app shows it from its cache and sends what was tapped. Pure (JVM-tested): parses the view (GET /api/v1/tidy and
 * the live "tidy" event), says which groups a folder shows, what Combine may send and must confirm first, builds the
 * requests and reads the answers, including a chat's continueHint.
 */
// feature: chats.folders.tidy
public final class Tidy {
  private Tidy () { }

  public static final String PATH = "/api/v1/tidy";

  /** One chat of a group: "ok", "ask" (confirm its tokens first) or "blocked" (unchecked, cannot be checked). */
  public static final class Row {
    public final long id;
    public final String title, when, state, note;
    public final long updatedAt;
    public final List<String> confirm;
    public final boolean checked;

    public Row (long id, String title, long updatedAt, String when, String state, String note, List<String> confirm, boolean checked) {
      this.id = id;
      this.title = title;
      this.updatedAt = updatedAt;
      this.when = when;
      this.state = state;
      this.note = note;
      this.confirm = confirm;
      this.checked = checked;
    }

    public boolean blocked () {
      return "blocked".equals(state);
    }

    public boolean asks () {
      return !blocked() && !confirm.isEmpty();
    }
  }

  public static final class Group {
    public final long id;
    public final Set<Integer> folderIds;
    public final String headline, about, title, reason;
    public final List<Row> chats;

    public Group (long id, Set<Integer> folderIds, String headline, String about, String title, String reason, List<Row> chats) {
      this.id = id;
      this.folderIds = folderIds;
      this.headline = headline;
      this.about = about;
      this.title = title;
      this.reason = reason;
      this.chats = chats;
    }

    public Row row (long chatId) {
      for (Row r : chats) if (r.id == chatId) return r;
      return null;
    }
  }

  /** The undo question's words, as the server put them. */
  public static final class Undo {
    public final String question, text, removeLabel, keepLabel;

    public Undo (String question, String text, String removeLabel, String keepLabel) {
      this.question = question;
      this.text = text;
      this.removeLabel = removeLabel;
      this.keepLabel = keepLabel;
    }
  }

  /** A combine that can still be undone (the view's "recent", and Combine's answer). */
  public static final class Combine {
    public final long id, chatId, createdAt;
    public final String title, text;
    public final List<Long> sourceIds;
    public final Undo undo;

    public Combine (long id, long chatId, String title, String text, List<Long> sourceIds, Undo undo, long createdAt) {
      this.id = id;
      this.chatId = chatId;
      this.title = title;
      this.text = text;
      this.sourceIds = sourceIds;
      this.undo = undo;
      this.createdAt = createdAt;
    }
  }

  public static final class View {
    public final List<Group> groups;
    public final List<Combine> recent;
    public final long computedAt;
    public final boolean computing;

    public View (List<Group> groups, List<Combine> recent, long computedAt, boolean computing) {
      this.groups = groups;
      this.recent = recent;
      this.computedAt = computedAt;
      this.computing = computing;
    }

    public Group group (long id) {
      for (Group g : groups) if (g.id == id) return g;
      return null;
    }

    /** The groups this folder shows: those whose folderIds hold it (the server lists the folders with two of its chats). */
    public List<Group> forFolder (int folderId) {
      List<Group> out = new ArrayList<>();
      if (folderId <= 0) return out;
      for (Group g : groups) if (g.folderIds.contains(folderId)) out.add(g);
      return out;
    }

    /** The view without a group, at once ("Not these", a combine sent); the server's next view replaces it. */
    public View without (long groupId) {
      List<Group> left = new ArrayList<>();
      for (Group g : groups) if (g.id != groupId) left.add(g);
      return new View(left, recent, computedAt, computing);
    }

    /** The view without a recent combine (undone). */
    public View withoutCombine (long combineId) {
      List<Combine> left = new ArrayList<>();
      for (Combine c : recent) if (c.id != combineId) left.add(c);
      return new View(groups, left, computedAt, computing);
    }
  }

  public static final View EMPTY = new View(new ArrayList<>(), new ArrayList<>(), 0, false);

  private static List<String> strings (JSONArray a) {
    List<String> out = new ArrayList<>();
    if (a != null) for (int i = 0; i < a.length(); i++) {
      String s = a.optString(i, "");
      if (!s.isEmpty()) out.add(s);
    }
    return out;
  }

  private static List<Long> longs (JSONArray a) {
    List<Long> out = new ArrayList<>();
    if (a != null) for (int i = 0; i < a.length(); i++) if (a.optLong(i) > 0) out.add(a.optLong(i));
    return out;
  }

  private static String text (JSONObject o, String key) {
    return o == null || o.isNull(key) ? "" : o.optString(key, "");
  }

  /** The gateway's GET /api/v1/tidy answer or its "tidy" event; null when it is not one. */
  public static View parse (String json) {
    try {
      JSONObject o = new JSONObject(json);
      JSONArray gs = o.optJSONArray("groups");
      if (gs == null) return null;
      List<Group> groups = new ArrayList<>();
      for (int i = 0; i < gs.length(); i++) {
        JSONObject g = gs.optJSONObject(i);
        if (g == null || g.optLong("id") <= 0) continue;
        Set<Integer> folders = new LinkedHashSet<>();
        JSONArray f = g.optJSONArray("folderIds");
        if (f != null) for (int j = 0; j < f.length(); j++) if (f.optInt(j) > 0) folders.add(f.optInt(j));
        List<Row> rows = new ArrayList<>();
        JSONArray cs = g.optJSONArray("chats");
        if (cs != null) for (int j = 0; j < cs.length(); j++) {
          JSONObject c = cs.optJSONObject(j);
          if (c == null || c.optLong("id") <= 0) continue;
          String state = text(c, "state");
          boolean blocked = "blocked".equals(state);
          rows.add(new Row(c.optLong("id"), text(c, "title"), c.optLong("updatedAt"), text(c, "when"), state.isEmpty() ? "ok" : state,
            text(c, "note"), strings(c.optJSONArray("confirm")), !blocked && c.optBoolean("checked", true)));
        }
        groups.add(new Group(g.optLong("id"), folders, text(g, "headline"), text(g, "about"), text(g, "title"), text(g, "reason"), rows));
      }
      List<Combine> recent = new ArrayList<>();
      JSONArray rs = o.optJSONArray("recent");
      if (rs != null) for (int i = 0; i < rs.length(); i++) {
        Combine c = combine(rs.optJSONObject(i));
        if (c != null) recent.add(c);
      }
      return new View(groups, recent, o.optLong("computedAt"), o.optBoolean("computing", false));
    } catch (JSONException e) {
      return null;
    }
  }

  static Combine combine (JSONObject r) {
    if (r == null || r.optLong("id") <= 0) return null;
    JSONObject u = r.optJSONObject("undo");
    Undo undo = new Undo(text(u, "question"), text(u, "text"), text(u, "removeLabel"), text(u, "keepLabel"));
    return new Combine(r.optLong("id"), r.optLong("chatId"), text(r, "title"), text(r, "text"), longs(r.optJSONArray("sourceIds")), undo, r.optLong("createdAt"));
  }

  // ------------------------------------------------------------------ the folder's entry

  /**
   * "Tidy up · 2 groups" (the folder's entry on the chat list). Short: the entry sits left of the compose button, and
   * "… 2 groups of similar chats" was cut at 360 and 412 dp (emulator captures, 2026-11-27).
   */
  public static String pillLabel (int groups, boolean ru) {
    if (!ru) return "Tidy up · " + (groups == 1 ? "1 group" : groups + " groups");
    int d = groups % 10, h = groups % 100;
    String word = d == 1 && h != 11 ? "группа" : d >= 2 && d <= 4 && (h < 12 || h > 14) ? "группы" : "групп";
    return "Порядок · " + groups + " " + word;
  }

  /** Which groups the entry offers ("3,7,"): hiding the entry lasts until this changes. */
  public static String key (List<Group> groups) {
    StringBuilder b = new StringBuilder();
    for (Group g : groups) b.append(g.id).append(',');
    return b.toString();
  }

  // ------------------------------------------------------------------ choosing

  /** The rows checked when the group is shown: as the server says, never a blocked one. */
  public static Set<Long> initiallyChecked (Group g) {
    Set<Long> out = new LinkedHashSet<>();
    for (Row r : g.chats) if (r.checked && !r.blocked()) out.add(r.id);
    return out;
  }

  /** A tap on a row: blocked rows never change. */
  public static boolean toggle (Group g, Set<Long> checked, long chatId) {
    Row r = g.row(chatId);
    if (r == null || r.blocked()) return false;
    if (!checked.remove(chatId)) checked.add(chatId);
    return true;
  }

  /** The checked chats in the group's order, blocked ones left out. */
  public static List<Long> chosen (Group g, Set<Long> checked) {
    List<Long> out = new ArrayList<>();
    for (Row r : g.chats) if (checked.contains(r.id) && !r.blocked()) out.add(r.id);
    return out;
  }

  /** Combine is offered with two or more chats checked. */
  public static boolean canCombine (Group g, Set<Long> checked) {
    return chosen(g, checked).size() >= 2;
  }

  /** The checked rows that ask first: their notes are the confirmation's lines, their tokens go with Combine. */
  public static List<Row> toConfirm (Group g, Set<Long> checked) {
    List<Row> out = new ArrayList<>();
    for (Row r : g.chats) if (checked.contains(r.id) && r.asks()) out.add(r);
    return out;
  }

  public static List<String> tokens (List<Row> rows) {
    List<String> out = new ArrayList<>();
    for (Row r : rows) for (String t : r.confirm) if (!out.contains(t)) out.add(t);
    return out;
  }

  // ------------------------------------------------------------------ requests

  public static String combinePath (long groupId) {
    return PATH + "/groups/" + groupId + "/combine";
  }

  public static String dismissPath (long groupId) {
    return PATH + "/groups/" + groupId + "/dismiss";
  }

  public static String undoPath (long combineId) {
    return PATH + "/combines/" + combineId + "/undo";
  }

  /** POST /api/v1/tidy/hints/:chatId/continue or …/dismiss. */
  public static String hintPath (long chatId, boolean cont) {
    return PATH + "/hints/" + chatId + (cont ? "/continue" : "/dismiss");
  }

  /** Combine's body: {chatIds, folderId (where it was opened; left out without one), confirm, lang, clientKey}. */
  public static String combineBody (List<Long> chatIds, int folderId, List<String> confirm, boolean ru, String clientKey) {
    try {
      JSONObject o = new JSONObject().put("chatIds", new JSONArray(chatIds));
      if (folderId > 0) o.put("folderId", folderId);
      o.put("confirm", new JSONArray(confirm)).put("lang", ru ? "ru" : "en").put("clientKey", clientKey == null ? "" : clientKey);
      return o.toString();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  public static String undoBody (boolean keepNew) {
    return "{\"keepNew\":" + keepNew + "}";
  }

  // ------------------------------------------------------------------ answers

  /** What the server asked to confirm before it combines (a 409 with "confirm"). */
  public static final class Ask {
    public final String token, text;
    public final long chatId;

    public Ask (String token, long chatId, String text) {
      this.token = token;
      this.chatId = chatId;
      this.text = text;
    }
  }

  /** A refused Combine: confirm these first (a 409 with "confirm"), or a plain message (blocked, gone, 503, …). */
  public static final class Refusal {
    public final int status;
    public final String error;
    public final List<Ask> confirm;
    public final boolean blocked;

    Refusal (int status, String error, List<Ask> confirm, boolean blocked) {
      this.status = status;
      this.error = error;
      this.confirm = confirm;
      this.blocked = blocked;
    }

    public boolean asksToConfirm () {
      return status == 409 && !confirm.isEmpty();
    }
  }

  /** A failure's body (GatewayError.wire's JSON, or a plain message) as a Refusal. */
  public static Refusal refusal (int status, String body) {
    List<Ask> asks = new ArrayList<>();
    String error = body == null ? "" : body;
    boolean blocked = false;
    if (body != null && body.startsWith("{")) {
      try {
        JSONObject o = new JSONObject(body);
        error = text(o, "error");
        JSONArray a = o.optJSONArray("confirm");
        if (a != null) for (int i = 0; i < a.length(); i++) {
          JSONObject x = a.optJSONObject(i);
          if (x != null && !text(x, "token").isEmpty()) asks.add(new Ask(text(x, "token"), x.optLong("chatId"), text(x, "text")));
        }
        blocked = o.optJSONArray("blocked") != null;
      } catch (JSONException ignored) { }
    }
    return new Refusal(status, error, asks, blocked);
  }

  public static List<String> askTokens (List<Ask> asks) {
    List<String> out = new ArrayList<>();
    for (Ask a : asks) if (!out.contains(a.token)) out.add(a.token);
    return out;
  }

  /** Combine's answer {combine, chat}: the combine and the new chat's id; null when it is not one. */
  public static final class Combined {
    public final Combine combine;
    public final long chatId;

    Combined (Combine combine, long chatId) {
      this.combine = combine;
      this.chatId = chatId;
    }
  }

  public static Combined combined (String json) {
    try {
      JSONObject o = new JSONObject(json);
      Combine c = combine(o.optJSONObject("combine"));
      JSONObject chat = o.optJSONObject("chat");
      long id = chat != null ? chat.optLong("id") : 0;
      if (c == null) return null;
      return new Combined(c, id > 0 ? id : c.chatId);
    } catch (JSONException e) {
      return null;
    }
  }

  /** "Continue there" answers {chat}: the earlier chat to open; 0 when it is not one. */
  public static long continuedChat (String json) {
    try {
      JSONObject chat = new JSONObject(json).optJSONObject("chat");
      return chat != null ? chat.optLong("id") : 0;
    } catch (JSONException e) {
      return 0;
    }
  }

  // ------------------------------------------------------------------ a new chat's "continue there?"

  /** Chat.continueHint: the earlier chat this new one looks like, and the bar's words. */
  // feature: chats.tidy.hint
  public static final class Hint {
    public final long chatId;
    public final String title, text, continueLabel, dismissLabel;

    public Hint (long chatId, String title, String text, String continueLabel, String dismissLabel) {
      this.chatId = chatId;
      this.title = title;
      this.text = text;
      this.continueLabel = continueLabel;
      this.dismissLabel = dismissLabel;
    }

    JSONObject json () throws JSONException {
      return new JSONObject().put("chatId", chatId).put("title", title).put("text", text).put("continueLabel", continueLabel).put("dismissLabel", dismissLabel);
    }

    @Override
    public boolean equals (Object o) {
      if (!(o instanceof Hint)) return false;
      Hint h = (Hint) o;
      return chatId == h.chatId && title.equals(h.title) && text.equals(h.text) && continueLabel.equals(h.continueLabel) && dismissLabel.equals(h.dismissLabel);
    }

    @Override
    public int hashCode () {
      return java.util.Objects.hash(chatId, title, text);
    }
  }

  /** A chat's "continueHint" (null, absent or malformed: none). */
  public static Hint hint (JSONObject o) {
    if (o == null || o.optLong("chatId") <= 0 || text(o, "text").isEmpty()) return null;
    return new Hint(o.optLong("chatId"), text(o, "title"), text(o, "text"), text(o, "continueLabel"), text(o, "dismissLabel"));
  }

  // ------------------------------------------------------------------ the app's own words

  public enum Action { COMBINE, DISMISS, UNDO, CONTINUE }

  /** What a tap that needs the server says when the phone is offline (never a spinner). */
  public static String offline (Action a, boolean ru) {
    if (ru) {
      switch (a) {
        case COMBINE: return "Для объединения нужен сервер, а вы не в сети. Попробуйте снова, когда появится связь.";
        case DISMISS: return "Чтобы убрать это предложение, нужен сервер, а вы не в сети. Попробуйте снова, когда появится связь.";
        case UNDO: return "Для отмены нужен сервер, а вы не в сети. Попробуйте снова, когда появится связь.";
        default: return "Для этого нужен сервер, а вы не в сети. Попробуйте снова, когда появится связь.";
      }
    }
    switch (a) {
      case COMBINE: return "Combining needs the server, and you're offline. Try again when you're back online.";
      case DISMISS: return "Turning this down needs the server, and you're offline. Try again when you're back online.";
      case UNDO: return "Undoing needs the server, and you're offline. Try again when you're back online.";
      default: return "This needs the server, and you're offline. Try again when you're back online.";
    }
  }
}
