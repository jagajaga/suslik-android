/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The unsent state of each chat (the {@link Drafts} text with its @-mentions and reply, and the {@link TextComments}
 * still pending) is the gateway's, the same on every device of the account (owner, 2026-11-18: "make unsent message
 * also shared between devices"; gateway docs/API.md "Drafts"). This keeps, per chat, when it last changed here or
 * was taken from the server ({@code at}, ms) and whether that change still has to reach the server ({@code dirty}),
 * in a file next to the account's session, so a draft typed offline goes out on reconnect, also after a restart.
 * Per chat the newest change wins (the server's {@code updatedAt} against {@code at}). Files picked but not sent are
 * not kept in Android drafts at all, so they stay on the phone. Only the engine thread touches it.
 */
// feature: chats.sync.drafts
final class DraftSync {
  static final String FILE_NAME = "suslik-draft-sync.json";

  static final class State {
    long at;
    boolean dirty;
    /** {@link #signature} of what the server holds as of {@code at} (null: not known, as in files from before). */
    String sig;
  }

  private final File file;
  private final LinkedHashMap<Long, State> byChat = new LinkedHashMap<>();
  /**
   * The gateway's id of this phone (`deviceId` of a draft it took from us), 0 until known: a draft the server holds
   * from this device is our own change coming back, never another device's.
   */
  private long deviceId;
  /**
   * A `drafts` snapshot has been taken in since this file began: every chat the server holds a draft of has a state
   * here then, so a chat without one had nothing there (its first change starts from the empty draft, sig "").
   */
  private boolean known;
  DraftSync (File databaseDirectory) {
    this.file = databaseDirectory != null ? new File(databaseDirectory, FILE_NAME) : null;
  }

  /**
   * Reads the file. Without one (the first run with sync), every chat with a draft or comments kept on this phone
   * counts as changed when it was last saved and not yet on the server: it goes up unless the server has a newer one.
   */
  void load (Drafts drafts, TextComments comments) {
    byChat.clear();
    deviceId = 0;
    known = false;
    if (file != null && file.isFile()) {
      try (InputStream in = new FileInputStream(file)) {
        JSONObject root = new JSONObject(new String(readAll(in), StandardCharsets.UTF_8));
        deviceId = root.optLong("deviceId");
        known = root.optBoolean("known");
        JSONArray arr = root.optJSONArray("chats");
        if (arr != null) for (int i = 0; i < arr.length(); i++) {
          JSONObject o = arr.getJSONObject(i);
          State s = new State();
          s.at = o.optLong("at");
          s.dirty = o.optBoolean("dirty");
          s.sig = o.optString("sig", null);
          if (o.optLong("chatId") != 0) byChat.put(o.optLong("chatId"), s);
        }
        return;
      } catch (IOException | JSONException e) {
        SusEngine.log("cannot read draft sync: %s", e.getMessage());
      }
    }
    for (long chatId : localChats(drafts, comments)) {
      State s = new State();
      s.at = localTime(chatId, drafts, comments);
      s.dirty = true;
      byChat.put(chatId, s);
    }
    if (!byChat.isEmpty()) {
      SusEngine.log("drafts: %d chat(s) to upload (first run with sync)", byChat.size());
      save();
    }
  }

  static List<Long> localChats (Drafts drafts, TextComments comments) {
    List<Long> out = new ArrayList<>(drafts.all().keySet());
    for (long id : comments.chatIds()) if (!out.contains(id)) out.add(id);
    return out;
  }

  /** When the chat's local draft or comments were last saved (ms), for chats from before sync. */
  static long localTime (long chatId, Drafts drafts, TextComments comments) {
    long at = drafts.date(chatId) * 1000L;
    TextComments.Comment c = comments.latest(chatId);
    if (c != null) at = Math.max(at, c.savedAt);
    return at > 0 ? Math.min(at, System.currentTimeMillis()) : 1;
  }

  long deviceId () {
    return deviceId;
  }

  /** The server took a draft from this phone and says whose it is now ([id], 0 when it did not say). */
  void learnDevice (long id) {
    if (id <= 0 || id == deviceId) return;
    deviceId = id;
    save();
  }

  /** Whether the server's Draft [d] was made on this phone. */
  boolean fromHere (JSONObject d) {
    return d != null && deviceId > 0 && d.optLong("deviceId") == deviceId;
  }

  State get (long chatId) {
    return byChat.get(chatId);
  }

  long at (long chatId) {
    State s = byChat.get(chatId);
    return s != null ? s.at : 0;
  }

  boolean dirty (long chatId) {
    State s = byChat.get(chatId);
    return s != null && s.dirty;
  }

  /** Changed here at [now] (never before the last change, so it is newer than what it replaces). */
  long changed (long chatId, long now) {
    State s = byChat.get(chatId);
    if (s == null) {
      s = new State();
      s.sig = known ? "" : null;
      byChat.put(chatId, s);
    }
    s.at = Math.max(now, s.at + 1);
    s.dirty = true;
    save();
    return s.at;
  }

  /**
   * The server holds the chat's state as of [at] (taken from it, or ours acknowledged), with the content [sig]
   * ({@link #signature} of the server's Draft; null when the answer did not say).
   */
  void synced (long chatId, long at, String sig) {
    State s = byChat.get(chatId);
    if (s == null) {
      s = new State();
      byChat.put(chatId, s);
    }
    s.at = at;
    s.dirty = false;
    s.sig = sig;
    save();
  }

  /** The snapshot is in: from now on a chat with no state had no draft on the server. */
  void markKnown () {
    if (known) return;
    known = true;
    save();
  }

  /**
   * Changed here at [now], unsent, to go over the server's draft stamped [serverAt] (the gateway keeps the newest), whose content [sig]
   * this phone has now seen: what it sends is weighed against that one from now on.
   */
  void over (long chatId, long now, long serverAt, String sig) {
    State s = byChat.get(chatId);
    if (s == null) {
      s = new State();
      byChat.put(chatId, s);
    }
    s.at = Math.max(Math.max(now, s.at + 1), serverAt + 1);
    s.dirty = true;
    if (sig != null) s.sig = sig;
    save();
  }

  /** What the server held as of {@link #at} when it was last synced (null: not known). */
  String sig (long chatId) {
    State s = byChat.get(chatId);
    return s != null ? s.sig : null;
  }

  /**
   * Another device's change stamped in the very millisecond the server last acknowledged for this phone: the gateway
   * takes the later write on a tie, so a draft of the same [updatedAt] but other content than the acknowledged one
   * (our own change coming back is the same) holds there and is to be taken here.
   */
  boolean tieFromElsewhere (long chatId, long updatedAt, String sig) {
    State s = byChat.get(chatId);
    return s != null && !s.dirty && s.at == updatedAt && s.sig != null && !s.sig.equals(sig);
  }

  /**
   * The content of a server Draft (text, mentions, reply, comments, attachments) as a short stable string: the same
   * for the same content whatever the key order; "" for a cleared one; null for no draft.
   */
  static String signature (JSONObject d) {
    if (d == null) return null;
    if (d.optBoolean("empty")) return "";
    StringBuilder b = new StringBuilder();
    for (String k : new String[] {"text", "mentions", "replyTo", "comments", "attachments"}) {
      b.append(k).append('=');
      canonical(d.opt(k), b);
      b.append(';');
    }
    try {
      byte[] h = java.security.MessageDigest.getInstance("SHA-256").digest(b.toString().getBytes(StandardCharsets.UTF_8));
      StringBuilder hex = new StringBuilder();
      for (int i = 0; i < 12; i++) hex.append(String.format("%02x", h[i]));
      return hex.toString();
    } catch (java.security.NoSuchAlgorithmException e) {
      return b.toString();
    }
  }

  private static void canonical (Object v, StringBuilder b) {
    if (v instanceof JSONObject) {
      JSONObject o = (JSONObject) v;
      List<String> keys = new ArrayList<>(); // keys(): Android's org.json has no keySet()
      for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) keys.add(it.next());
      java.util.Collections.sort(keys);
      b.append('{');
      for (String k : keys) {
        b.append(JSONObject.quote(k)).append(':');
        canonical(o.opt(k), b);
        b.append(',');
      }
      b.append('}');
    } else if (v instanceof JSONArray) {
      JSONArray a = (JSONArray) v;
      b.append('[');
      for (int i = 0; i < a.length(); i++) {
        canonical(a.opt(i), b);
        b.append(',');
      }
      b.append(']');
    } else if (v == null || v == JSONObject.NULL) {
      b.append("null");
    } else if (v instanceof String) {
      b.append(JSONObject.quote((String) v));
    } else {
      b.append(v);
    }
  }

  /** A change the server refused: not sent again. */
  void drop (long chatId) {
    State s = byChat.get(chatId);
    if (s != null && s.dirty) {
      s.dirty = false;
      save();
    }
  }

  List<Long> dirtyChats () {
    List<Long> out = new ArrayList<>();
    for (Map.Entry<Long, State> e : byChat.entrySet()) if (e.getValue().dirty) out.add(e.getKey());
    return out;
  }

  void remove (long chatId) {
    if (byChat.remove(chatId) != null) save();
  }

  void clear () {
    byChat.clear();
    deviceId = 0;
    known = false;
    if (file != null && file.exists() && !file.delete()) SusEngine.log("cannot delete draft sync");
  }

  private void save () {
    if (file == null) return;
    JSONArray arr = new JSONArray();
    try {
      for (Map.Entry<Long, State> e : byChat.entrySet()) {
        JSONObject o = new JSONObject().put("chatId", e.getKey()).put("at", e.getValue().at).put("dirty", e.getValue().dirty);
        if (e.getValue().sig != null) o.put("sig", e.getValue().sig);
        arr.put(o);
      }
    } catch (JSONException e) {
      return;
    }
    File dir = file.getParentFile();
    if (dir != null && !dir.exists() && !dir.mkdirs()) SusEngine.log("cannot create %s", dir);
    File tmp = new File(file.getPath() + ".tmp");
    try (OutputStream out = new FileOutputStream(tmp)) {
      String root = "{" + (deviceId > 0 ? "\"deviceId\":" + deviceId + "," : "") + (known ? "\"known\":true," : "") + "\"chats\":" + arr + "}";
      out.write(root.getBytes(StandardCharsets.UTF_8));
    } catch (IOException e) {
      SusEngine.log("cannot write draft sync: %s", e.getMessage());
      return;
    }
    if (!tmp.renameTo(file)) SusEngine.log("cannot move draft sync into place");
  }

  // The gateway's shape

  /**
   * PUT /api/v1/drafts/:chatId's body for a chat's draft and comments (message ids as the gateway's), with [at]; null
   * when nothing is left (the caller sends DELETE then).
   */
  static JSONObject body (TdApi.DraftMessage draft, List<TextComments.Comment> comments, long at) throws JSONException {
    String text = Drafts.text(draft);
    long replyTd = Drafts.replyToMessageId(draft);
    long replyTo = replyTd > 0 && (replyTd & 0xFFFFF) < TdFactory.PENDING_ID_BASE ? TdFactory.toGatewayMessageId(replyTd) : 0;
    if (text.trim().isEmpty() && replyTo == 0 && (comments == null || comments.isEmpty())) return null;
    JSONObject o = new JSONObject();
    o.put("text", text);
    TdApi.FormattedText ft = draft != null && draft.content instanceof TdApi.DraftMessageContentText ? ((TdApi.DraftMessageContentText) draft.content).text : null;
    List<Mentions.Mention> mentions = ft != null ? Mentions.fromEntities(text, ft.entities) : new ArrayList<>();
    o.put("mentions", Mentions.toJson(mentions));
    if (replyTo > 0) {
      JSONObject r = new JSONObject().put("messageId", replyTo);
      TdApi.InputTextQuote q = ((TdApi.InputMessageReplyToMessage) draft.replyTo).quote;
      if (q != null && q.text != null && q.text.text != null && !q.text.text.isEmpty()) r.put("quote", q.text.text);
      o.put("replyTo", r);
    } else {
      o.put("replyTo", JSONObject.NULL);
    }
    JSONArray cs = new JSONArray();
    if (comments != null) for (TextComments.Comment c : comments) {
      if ((c.messageId & 0xFFFFF) >= TdFactory.PENDING_ID_BASE) continue;
      JSONObject j = new JSONObject();
      j.put("id", c.id);
      j.put("messageId", TdFactory.toGatewayMessageId(c.messageId));
      j.put("quote", c.quote);
      j.put("text", c.text);
      if (c.start >= 0 && c.end >= c.start) {
        j.put("start", c.start);
        j.put("end", c.end);
      }
      if (c.messageDate > 0) j.put("messageDate", c.messageDate);
      j.put("fromBot", c.fromBot);
      if (c.savedAt > 0) j.put("savedAt", c.savedAt);
      cs.put(j);
    }
    o.put("comments", cs);
    o.put("at", at);
    return o;
  }

  /** The server's Draft (docs/API.md) parsed for this phone. */
  static final class Remote {
    long chatId, updatedAt;
    boolean empty;
    /** Null when there is no text and no reply. */
    TdApi.DraftMessage draft;
    final List<TextComments.Comment> comments = new ArrayList<>();
  }

  static Remote parse (JSONObject d) {
    Remote r = new Remote();
    r.chatId = d.optLong("chatId");
    r.updatedAt = d.optLong("updatedAt");
    r.empty = d.optBoolean("empty", false);
    String text = d.optString("text", "");
    List<TdApi.TextEntity> entities = new ArrayList<>();
    List<Mentions.Mention> mentions = Mentions.valid(text, Mentions.parse(d.optJSONArray("mentions")));
    for (Mentions.Mention m : mentions) {
      if (!text.startsWith("@", m.offset)) continue; // a composer token is "@label"
      entities.add(new TdApi.TextEntity(m.offset, m.length, new TdApi.TextEntityTypeTextUrl(Mentions.composerUrl(m.ref, m.t))));
    }
    TdApi.InputMessageReplyTo replyTo = null;
    JSONObject rt = d.optJSONObject("replyTo");
    if (rt != null && rt.optLong("messageId") > 0) {
      String q = rt.optString("quote", "");
      TdApi.InputTextQuote quote = q.isEmpty() ? null : new TdApi.InputTextQuote(new TdApi.FormattedText(q, new TdApi.TextEntity[0]), 0);
      replyTo = new TdApi.InputMessageReplyToMessage(TdFactory.toTdMessageId(rt.optLong("messageId")), quote, 0, null);
    }
    TdApi.DraftMessage draft = new TdApi.DraftMessage(replyTo, (int) (r.updatedAt / 1000L),
      new TdApi.DraftMessageContentText(new TdApi.FormattedText(text, entities.toArray(new TdApi.TextEntity[0])), null), 0, null);
    r.draft = Drafts.isEmpty(draft) ? null : draft;
    JSONArray cs = d.optJSONArray("comments");
    if (cs != null) for (int i = 0; i < cs.length(); i++) {
      JSONObject c = cs.optJSONObject(i);
      if (c == null || c.optLong("messageId") <= 0) continue;
      String quote = c.optString("quote", ""), body = c.optString("text", "");
      if (quote.trim().isEmpty() || body.trim().isEmpty()) continue;
      int start = c.has("start") ? c.optInt("start", -1) : -1;
      int end = c.has("end") ? c.optInt("end", -1) : -1;
      if (start < 0 || end < start) {
        start = -1;
        end = -1;
      }
      String id = c.optString("id", "");
      r.comments.add(new TextComments.Comment(id.isEmpty() ? java.util.UUID.randomUUID().toString() : id, r.chatId,
        TdFactory.toTdMessageId(c.optLong("messageId")), start, end, quote, body, c.optInt("messageDate"), c.optBoolean("fromBot"), c.optLong("savedAt", r.updatedAt)));
    }
    return r;
  }

  // What a draft says, the way the phone keeps it

  /**
   * What the server's Draft [d] says as this phone keeps it ({@link #parse}): text, @-mentions, the reply with its
   * quote, comments (id, message, quote, text) and the names of files picked on another device; "" for none. The
   * gateway keeps no formatting, adds a mention's type and link, trims a quote and drops comments it cannot place, so
   * the phone's copy is compared with it by this, never by the JSON (see {@link #localKey}).
   */
  static String serverKey (JSONObject d) {
    if (d == null || d.optBoolean("empty")) return "";
    StringBuilder b = new StringBuilder(contentKey(parse(d)));
    JSONArray files = d.optJSONArray("attachments");
    if (files != null) for (int i = 0; i < files.length(); i++) {
      JSONObject f = files.optJSONObject(i);
      String name = f != null ? f.optString("name", "") : files.optString(i, "");
      if (!name.trim().isEmpty()) b.append("file=").append(name.trim()).append(';');
    }
    return b.toString();
  }

  /** {@link #serverKey} of this phone's draft and comments, as it would send them. */
  static String localKey (TdApi.DraftMessage draft, List<TextComments.Comment> comments) {
    try {
      JSONObject b = body(draft, comments, 1);
      return b == null ? "" : contentKey(parse(b));
    } catch (JSONException e) {
      return "?" + Drafts.text(draft); // only strings and whole numbers: does not happen
    }
  }

  private static String contentKey (Remote r) {
    StringBuilder b = new StringBuilder();
    TdApi.FormattedText ft = r.draft != null && r.draft.content instanceof TdApi.DraftMessageContentText ? ((TdApi.DraftMessageContentText) r.draft.content).text : null;
    if (ft != null && ft.text != null && !ft.text.isEmpty()) {
      b.append("text=").append(JSONObject.quote(ft.text)).append(';');
      if (ft.entities != null) for (TdApi.TextEntity e : ft.entities) {
        if (e.type instanceof TdApi.TextEntityTypeTextUrl) b.append("at=").append(e.offset).append('+').append(e.length).append(' ').append(((TdApi.TextEntityTypeTextUrl) e.type).url).append(';');
      }
    }
    long reply = r.draft != null ? Drafts.replyToMessageId(r.draft) : 0;
    if (reply != 0) {
      TdApi.InputTextQuote q = ((TdApi.InputMessageReplyToMessage) r.draft.replyTo).quote;
      String quote = q != null && q.text != null && q.text.text != null ? q.text.text.trim() : "";
      if (quote.length() > 1024) quote = quote.substring(0, 1024);
      b.append("reply=").append(reply).append(' ').append(JSONObject.quote(quote)).append(';');
    }
    List<String> cs = new ArrayList<>();
    for (TextComments.Comment c : r.comments) cs.add(JSONObject.quote(c.id) + " " + c.messageId + " " + JSONObject.quote(c.quote) + " " + JSONObject.quote(c.text));
    java.util.Collections.sort(cs);
    for (String c : cs) b.append("comment=").append(c).append(';');
    return b.toString();
  }

  private static byte[] readAll (InputStream in) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buf = new byte[8192];
    int n;
    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    return out.toByteArray();
  }
}
