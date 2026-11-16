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
 * Per-chat drafts, like Telegram's: text typed in a chat's composer and not sent (with the message it replies to),
 * kept on this phone in a file next to the account's session, so leaving the chat or restarting the app keeps it.
 * Telegram X saves it with {@code setChatDraftMessage} when the chat loses focus and reads {@code chat.draftMessage}
 * (the chat list's red "Draft:" row, the composer when the chat opens again). Only text drafts are kept; an empty text
 * without a reply removes the draft. Not synced to the gateway: other devices do not see it.
 */
// feature: chat.drafts
final class Drafts {
  static final String FILE_NAME = "suslik-drafts.json";

  private final File file;
  private final LinkedHashMap<Long, TdApi.DraftMessage> byChat = new LinkedHashMap<>();

  Drafts (File databaseDirectory) {
    this.file = databaseDirectory != null ? new File(databaseDirectory, FILE_NAME) : null;
  }

  /** Reads the file (replacing what is held). */
  void load () {
    byChat.clear();
    if (file == null || !file.isFile()) return;
    try (InputStream in = new FileInputStream(file)) {
      JSONArray arr = new JSONObject(new String(readAll(in), StandardCharsets.UTF_8)).optJSONArray("drafts");
      if (arr == null) return;
      for (int i = 0; i < arr.length(); i++) {
        JSONObject o = arr.getJSONObject(i);
        long chatId = o.optLong("chatId");
        TdApi.DraftMessage d = fromJson(o);
        if (chatId != 0 && !isEmpty(d)) byChat.put(chatId, d);
      }
    } catch (IOException | JSONException e) {
      SusEngine.log("cannot read drafts: %s", e.getMessage());
    }
  }

  TdApi.DraftMessage get (long chatId) {
    return byChat.get(chatId);
  }

  /** The draft's date (seconds), 0 without one. */
  int date (long chatId) {
    TdApi.DraftMessage d = byChat.get(chatId);
    return d != null ? d.date : 0;
  }

  /**
   * Sets or (null / empty) removes a chat's draft and saves. Returns whether anything changed, so the caller emits
   * {@code updateChatDraftMessage} only then (TDLib does not repeat an unchanged draft either).
   */
  boolean set (long chatId, TdApi.DraftMessage draft) {
    TdApi.DraftMessage old = byChat.get(chatId);
    if (isEmpty(draft)) {
      if (old == null) return false;
      byChat.remove(chatId);
    } else {
      TdApi.DraftMessage kept = normalize(draft);
      if (old != null && same(old, kept)) return false;
      byChat.put(chatId, kept);
    }
    save();
    return true;
  }

  boolean remove (long chatId) {
    return set(chatId, null);
  }

  /** Drops drafts of chats not in [known] (deleted elsewhere). */
  List<Long> retainOnly (java.util.Set<Long> known) {
    List<Long> gone = new ArrayList<>();
    for (Long id : byChat.keySet()) if (!known.contains(id)) gone.add(id);
    for (Long id : gone) byChat.remove(id);
    if (!gone.isEmpty()) save();
    return gone;
  }

  /** Signed out: nothing is kept. */
  void clear () {
    byChat.clear();
    if (file != null && file.exists() && !file.delete()) SusEngine.log("cannot delete drafts");
  }

  Map<Long, TdApi.DraftMessage> all () {
    return java.util.Collections.unmodifiableMap(byChat);
  }

  private void save () {
    if (file == null) return;
    JSONArray arr = new JSONArray();
    try {
      for (Map.Entry<Long, TdApi.DraftMessage> e : byChat.entrySet()) {
        JSONObject o = toJson(e.getValue());
        o.put("chatId", e.getKey());
        arr.put(o);
      }
    } catch (JSONException e) {
      SusEngine.log("cannot write drafts: %s", e.getMessage());
      return;
    }
    if (arr.length() == 0) {
      if (file.exists() && !file.delete()) SusEngine.log("cannot delete drafts");
      return;
    }
    File dir = file.getParentFile();
    if (dir != null && !dir.exists() && !dir.mkdirs()) SusEngine.log("cannot create %s", dir);
    File tmp = new File(file.getPath() + ".tmp");
    try (OutputStream out = new FileOutputStream(tmp)) {
      out.write(("{\"drafts\":" + arr + "}").getBytes(StandardCharsets.UTF_8));
    } catch (IOException e) {
      SusEngine.log("cannot write drafts: %s", e.getMessage());
      return;
    }
    if (!tmp.renameTo(file)) SusEngine.log("cannot move drafts into place");
  }

  // Shape

  static String text (TdApi.DraftMessage d) {
    if (d == null || !(d.content instanceof TdApi.DraftMessageContentText)) return "";
    TdApi.FormattedText t = ((TdApi.DraftMessageContentText) d.content).text;
    return t != null && t.text != null ? t.text : "";
  }

  static long replyToMessageId (TdApi.DraftMessage d) {
    return d != null && d.replyTo instanceof TdApi.InputMessageReplyToMessage ? ((TdApi.InputMessageReplyToMessage) d.replyTo).messageId : 0;
  }

  /** Nothing worth keeping: no text and no reply (or not a text draft at all). */
  static boolean isEmpty (TdApi.DraftMessage d) {
    if (d == null || !(d.content instanceof TdApi.DraftMessageContentText)) return true;
    return text(d).trim().isEmpty() && replyToMessageId(d) == 0;
  }

  /** What is kept: text with simple entities, the replied message (and quote), the date. */
  static TdApi.DraftMessage normalize (TdApi.DraftMessage d) {
    try {
      return fromJson(toJson(d));
    } catch (JSONException e) {
      return d;
    }
  }

  private static boolean same (TdApi.DraftMessage a, TdApi.DraftMessage b) {
    try {
      JSONObject x = toJson(a), y = toJson(b);
      x.remove("date");
      y.remove("date");
      return x.toString().equals(y.toString());
    } catch (JSONException e) {
      return false;
    }
  }

  static JSONObject toJson (TdApi.DraftMessage d) throws JSONException {
    JSONObject o = new JSONObject();
    o.put("date", d.date);
    o.put("text", text(d));
    TdApi.FormattedText t = d.content instanceof TdApi.DraftMessageContentText ? ((TdApi.DraftMessageContentText) d.content).text : null;
    if (t != null && t.entities != null && t.entities.length > 0) {
      JSONArray es = new JSONArray();
      for (TdApi.TextEntity e : t.entities) {
        String type = entityType(e.type);
        if (type == null) continue;
        JSONObject j = new JSONObject();
        j.put("offset", e.offset);
        j.put("length", e.length);
        j.put("type", type);
        if (e.type instanceof TdApi.TextEntityTypeTextUrl) j.put("url", ((TdApi.TextEntityTypeTextUrl) e.type).url);
        if (e.type instanceof TdApi.TextEntityTypePreCode) j.put("language", ((TdApi.TextEntityTypePreCode) e.type).language);
        es.put(j);
      }
      if (es.length() > 0) o.put("entities", es);
    }
    long replyTo = replyToMessageId(d);
    if (replyTo != 0) {
      o.put("replyTo", replyTo);
      TdApi.InputTextQuote q = ((TdApi.InputMessageReplyToMessage) d.replyTo).quote;
      if (q != null && q.text != null && q.text.text != null && !q.text.text.isEmpty()) {
        o.put("quote", q.text.text);
        o.put("quotePosition", q.position);
      }
    }
    return o;
  }

  static TdApi.DraftMessage fromJson (JSONObject o) {
    List<TdApi.TextEntity> entities = new ArrayList<>();
    JSONArray es = o.optJSONArray("entities");
    String text = o.optString("text", "");
    if (es != null) {
      for (int i = 0; i < es.length(); i++) {
        JSONObject j = es.optJSONObject(i);
        if (j == null) continue;
        TdApi.TextEntityType type = entityType(j.optString("type", ""), j);
        int offset = j.optInt("offset"), length = j.optInt("length");
        if (type == null || offset < 0 || length <= 0 || offset + length > text.length()) continue;
        entities.add(new TdApi.TextEntity(offset, length, type));
      }
    }
    TdApi.InputMessageReplyTo replyTo = null;
    long replyId = o.optLong("replyTo");
    if (replyId != 0) {
      TdApi.InputTextQuote quote = null;
      String q = o.optString("quote", "");
      if (!q.isEmpty()) quote = new TdApi.InputTextQuote(new TdApi.FormattedText(q, new TdApi.TextEntity[0]), o.optInt("quotePosition"));
      replyTo = new TdApi.InputMessageReplyToMessage(replyId, quote, 0, null);
    }
    TdApi.FormattedText ft = new TdApi.FormattedText(text, entities.toArray(new TdApi.TextEntity[0]));
    return new TdApi.DraftMessage(replyTo, o.optInt("date"), new TdApi.DraftMessageContentText(ft, null), 0, null);
  }

  private static String entityType (TdApi.TextEntityType t) {
    if (t instanceof TdApi.TextEntityTypeBold) return "bold";
    if (t instanceof TdApi.TextEntityTypeItalic) return "italic";
    if (t instanceof TdApi.TextEntityTypeUnderline) return "underline";
    if (t instanceof TdApi.TextEntityTypeStrikethrough) return "strike";
    if (t instanceof TdApi.TextEntityTypeSpoiler) return "spoiler";
    if (t instanceof TdApi.TextEntityTypeCode) return "code";
    if (t instanceof TdApi.TextEntityTypePre) return "pre";
    if (t instanceof TdApi.TextEntityTypePreCode) return "precode";
    if (t instanceof TdApi.TextEntityTypeTextUrl) return "url";
    return null; // anything else is plain text again after a restart
  }

  private static TdApi.TextEntityType entityType (String name, JSONObject j) {
    switch (name) {
      case "bold": return new TdApi.TextEntityTypeBold();
      case "italic": return new TdApi.TextEntityTypeItalic();
      case "underline": return new TdApi.TextEntityTypeUnderline();
      case "strike": return new TdApi.TextEntityTypeStrikethrough();
      case "spoiler": return new TdApi.TextEntityTypeSpoiler();
      case "code": return new TdApi.TextEntityTypeCode();
      case "pre": return new TdApi.TextEntityTypePre();
      case "precode": return new TdApi.TextEntityTypePreCode(j.optString("language", ""));
      case "url": return new TdApi.TextEntityTypeTextUrl(j.optString("url", ""));
      default: return null;
    }
  }

  private static byte[] readAll (InputStream in) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buf = new byte[8192];
    int n;
    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    return out.toByteArray();
  }
}
