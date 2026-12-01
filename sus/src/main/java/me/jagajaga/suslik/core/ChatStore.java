/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The chat list and each recent chat's newest messages, kept on this phone next to the account's session
 * ({@value #FILE_NAME}), so a cold start shows the chats and their history at once, also offline, and then catches up
 * (owner, 2026-11-26: "all apps must be fast and work offline with cache"). Written by the engine a few seconds after
 * the chats or their messages change and when the app leaves the screen; read once when the session loads. The
 * server stays the truth: the first chat list from it replaces what was read here (chats gone there go here too), and
 * {@link CatchUp} fetches what each held window missed.
 *
 * Bounded: the {@link #MAX_WINDOWS} most recent chats keep their newest {@link #WINDOW} messages, and windows stop at
 * {@link #MAX_CHARS} characters of message text in all (long bot replies), so reading it stays quick on the engine
 * thread. Streaming copies are kept as they were (catch-up asks for the finished text). Unsent messages are the
 * outbox's ({@code suslik-outbox.json}), not here. The file names the server and a hash of the session, so another
 * account never reads it; signing out deletes it.
 */
// feature: cache.offline, offline.cache
final class ChatStore {
  static final String FILE_NAME = "suslik-chats.json";
  static final int VERSION = 1;
  static final int MAX_WINDOWS = 40;
  static final int WINDOW = 40;
  static final int MAX_CHARS = 600_000;

  /** What the file held. */
  static final class Snapshot {
    final List<SusModel.ChatInfo> chats = new ArrayList<>();
    final Map<Long, List<SusModel.MessageInfo>> windows = new LinkedHashMap<>();
    /** The gateway's folders view as it answered (SusFolders.parse), or null. */
    String folders;
    /** When the server last answered the chat list (ms), 0 if never. */
    long freshAt;
  }

  private final File file;

  ChatStore (File databaseDirectory) {
    this.file = databaseDirectory != null ? new File(databaseDirectory, FILE_NAME) : null;
  }

  /** The saved snapshot of [account] (see {@link #account}), or null when there is none or it is another account's. */
  Snapshot load (String account) {
    if (file == null || !file.isFile()) return null;
    try {
      return parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8), account);
    } catch (Exception e) { // IOException, JSONException (checked on Android), a malformed entry
      SusEngine.log("cannot read the saved chats: %s", e.getMessage());
      return null;
    }
  }

  /** Writes [json] (from {@link #encode}) in place of the file, atomically. */
  void save (String json) {
    if (file == null) return;
    File tmp = new File(file.getPath() + ".tmp");
    try (FileOutputStream out = new FileOutputStream(tmp)) {
      out.write(json.getBytes(StandardCharsets.UTF_8));
      out.getFD().sync();
    } catch (IOException e) {
      SusEngine.log("cannot save the chats: %s", e.getMessage());
      tmp.delete();
      return;
    }
    if (!tmp.renameTo(file)) {
      file.delete();
      if (!tmp.renameTo(file)) SusEngine.log("cannot save the chats: rename failed");
    }
  }

  void clear () {
    if (file != null) file.delete();
  }

  /** Which account a file belongs to: the server and a hash of the session token (the token itself never). */
  static String account (String server, String token) {
    return (server == null ? "" : server) + "#" + Integer.toHexString((token == null ? "" : token).hashCode());
  }

  /**
   * The file's text: every chat (as the gateway words it, so {@link GatewayBackend#parseChat} reads it back), and the
   * held windows of the most recent chats ([order]: newest first) within the bounds above.
   */
  static String encode (String account, Collection<SusModel.ChatInfo> chats, List<Long> order, Map<Long, ? extends Collection<SusModel.MessageInfo>> held,
                        String folders, long freshAt) {
    try {
      JSONObject root = new JSONObject().put("version", VERSION).put("account", account).put("freshAt", freshAt);
      JSONArray list = new JSONArray();
      for (SusModel.ChatInfo c : chats) list.put(chatJson(c));
      root.put("chats", list);
      JSONObject windows = new JSONObject();
      int chars = 0, kept = 0;
      for (Long id : order) {
        if (kept >= MAX_WINDOWS || chars >= MAX_CHARS) break;
        Collection<SusModel.MessageInfo> ms = held.get(id);
        if (ms == null || ms.isEmpty()) continue;
        List<SusModel.MessageInfo> newest = new ArrayList<>(ms);
        newest = newest.subList(Math.max(0, newest.size() - WINDOW), newest.size());
        JSONArray arr = new JSONArray();
        // newest first, so a window cut by the budget keeps the head (catch-up continues from its newest)
        for (int i = newest.size() - 1; i >= 0 && chars < MAX_CHARS; i--) {
          SusModel.MessageInfo m = newest.get(i);
          chars += m.text != null ? m.text.length() : 0;
          arr.put(messageJson(m));
        }
        windows.put(Long.toString(id), arr);
        kept++;
      }
      root.put("windows", windows);
      if (folders != null) root.put("folders", folders);
      return root.toString();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  static Snapshot parse (String text, String account) throws JSONException {
    JSONObject root = new JSONObject(text);
    if (root.optInt("version") != VERSION || !root.optString("account").equals(account)) return null;
    Snapshot s = new Snapshot();
    s.freshAt = root.optLong("freshAt");
    s.folders = root.has("folders") ? root.optString("folders", null) : null;
    JSONArray list = root.optJSONArray("chats");
    if (list != null) {
      for (int i = 0; i < list.length(); i++) {
        SusModel.ChatInfo c = GatewayBackend.parseChat(list.getJSONObject(i));
        if (c.lastMessage != null) c.lastMessage.chatId = c.id;
        s.chats.add(c);
      }
    }
    JSONObject windows = root.optJSONObject("windows");
    if (windows != null) {
      for (java.util.Iterator<String> keys = windows.keys(); keys.hasNext(); ) {
        String key = keys.next();
        long chatId = Long.parseLong(key);
        JSONArray arr = windows.getJSONArray(key);
        List<SusModel.MessageInfo> ms = new ArrayList<>();
        for (int i = arr.length() - 1; i >= 0; i--) { // oldest first
          SusModel.MessageInfo m = GatewayBackend.parseMessage(arr.getJSONObject(i));
          m.chatId = chatId;
          ms.add(m);
        }
        s.windows.put(chatId, ms);
      }
    }
    return s;
  }

  static JSONObject chatJson (SusModel.ChatInfo c) throws JSONException {
    JSONObject j = new JSONObject()
      .put("id", c.id).put("sessionKey", c.sessionKey).put("title", c.title).put("archived", c.archived)
      .put("pinned", c.pinned).put("pinOrder", c.pinOrder).put("muted", c.muted).put("markedUnread", c.markedUnread)
      .put("updatedAt", c.updatedAt).put("lastReadId", c.lastReadId).put("unreadCount", c.unreadCount)
      .put("backgroundRunning", c.backgroundRunning).put("origin", c.origin);
    if (c.meetingIds != null && !c.meetingIds.isEmpty()) j.put("meetingIds", new JSONArray(c.meetingIds));
    if (c.sourceChatIds != null && !c.sourceChatIds.isEmpty()) j.put("sourceChatIds", new JSONArray(c.sourceChatIds));
    if (c.continueHint != null) j.put("continueHint", c.continueHint.json());
    if (c.combining != null) j.put("combining", c.combining.json());
    boolean avatar = !c.avatarEmoji.isEmpty() || !c.avatarCategory.isEmpty() || !c.avatarFileId.isEmpty() || c.avatarVersion != 0;
    if (avatar) {
      j.put("avatar", new JSONObject().put("emoji", c.avatarEmoji).put("category", c.avatarCategory)
        .put("fileId", c.avatarFileId.isEmpty() ? JSONObject.NULL : c.avatarFileId).put("version", c.avatarVersion));
    }
    if (c.lastMessage != null) j.put("lastMessage", messageJson(c.lastMessage));
    return j;
  }

  /** A message as the gateway words it, everything {@link GatewayBackend#parseMessage} reads. */
  static JSONObject messageJson (SusModel.MessageInfo m) throws JSONException {
    JSONObject j = new JSONObject().put("id", m.id).put("chatId", m.chatId).put("role", m.fromBot ? "assistant" : "user")
      .put("text", m.text == null ? "" : m.text).put("date", m.date);
    if (m.streaming) j.put("streaming", true);
    if (m.clientId != null) j.put("clientId", m.clientId);
    if (m.delivery != null) j.put("delivery", m.delivery);
    if (m.deliveryStatus != 0 || m.deliveryError != null) {
      j.put("deliveryError", new JSONObject().put("status", m.deliveryStatus).put("error", m.deliveryError == null ? "" : m.deliveryError));
    }
    if (m.card != null) j.put("card", new JSONObject(m.card.json));
    if (m.widget != null) j.put("widget", new JSONObject(m.widget.json));
    if (m.favourite) j.put("favourite", true);
    if (m.mentions != null && !m.mentions.isEmpty()) {
      JSONArray a = new JSONArray();
      for (Mentions.Mention x : m.mentions) {
        JSONObject o = new JSONObject().put("ref", x.ref).put("offset", x.offset).put("length", x.length);
        if (x.label != null) o.put("label", x.label);
        if (x.t >= 0) o.put("t", x.t);
        if (x.deepLink != null) o.put("deepLink", x.deepLink);
        a.put(o);
      }
      j.put("mentions", a);
    }
    if (m.replyTo != 0) {
      JSONObject r = new JSONObject().put("messageId", m.replyTo);
      if (m.replyQuote != null) r.put("quote", m.replyQuote);
      j.put("replyTo", r);
    }
    if (!m.attachments.isEmpty()) {
      JSONArray atts = new JSONArray();
      for (SusModel.AttachmentInfo a : m.attachments) {
        atts.put(new JSONObject().put("fileId", a.fileId == null ? "" : a.fileId).put("name", a.name).put("mimeType", a.mimeType)
          .put("size", a.size).put("width", a.width).put("height", a.height).put("duration", a.duration).put("missing", a.missing));
      }
      j.put("attachments", atts);
    }
    return j;
  }
}
