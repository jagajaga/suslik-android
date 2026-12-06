/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Outgoing messages the server has not confirmed yet (sending, waiting to be retried, or failed), kept in a file
 * next to the account's session so they survive the app being killed. An entry leaves once the server confirms the
 * message (by its client id) or the owner deletes it.
 */
// feature: chat.outbox
final class Outbox {
  static final String FILE_NAME = "suslik-outbox.json";

  /** One file of a message. A message has one bubble per file, in the order the owner picked them. */
  static final class Part {
    /** TdApi id of this file's bubble. */
    long id;
    SusModel.AttachmentInfo file;
    /** The gateway's id for the uploaded file, once uploaded (a retry then skips the upload). */
    String uploadedFileId;

    // In memory only.
    /** Telegram X is still making the file (see SusEngine.startGeneration). */
    transient boolean generating;
    /** The bubble's content (points at the upload's file entry), built when first shown. */
    transient org.drinkless.tdlib.TdApi.MessageContent content;
    transient SusFiles.Entry entry;
  }

  static final class Item {
    long chatId;
    /** Sent with every attempt; the gateway's idempotency key. Never changes for a message. */
    String clientId;
    /** TdApi id of the (first) bubble; changes when the owner resends (the bubble moves to the bottom). */
    long localId;
    int sendingId;
    int date;
    String text = "";
    boolean failed;
    /** Automatic attempts made since the last start (first send, retries; a manual Resend starts over). */
    int attempts;
    int errorCode;
    String errorMessage = "";
    /** The files of this one message (empty for plain text); the bot gets them in one turn. */
    final List<Part> parts = new ArrayList<>();
    /** A reply: the gateway id of the message it answers (0 = none) and the part of it quoted, if any. */
    long replyTo;
    String replyQuote;
    /** What the bot gets instead of the text (comments on selected text), null for an ordinary message. */
    String prompt;
    /**
     * As of when the gateway clears the chat's draft for this send (ms; 0: when it was sent): set when it was sent
     * while two versions of the draft were kept, so the other device's stays (feature chats.sync.drafts).
     */
    long draftAt;

    /** {@link #draftAt}, or when it was sent for items from before it was kept. */
    long draftAt () {
      return draftAt > 0 ? draftAt : date * 1000L;
    }

    /** The @-mentions in [text] (gateway `mentions`), kept so a retry or Resend sends them again. */
    List<Mentions.Mention> mentions = new ArrayList<>();

    // In memory only.
    /** An attempt is on the wire. */
    transient boolean inFlight;
    /** Bumped on every scheduled retry, so an older timer does nothing. */
    transient int retryToken;
    transient boolean retryScheduled;

    /** Whether one of this message's bubbles has the TdApi id [id]. */
    boolean owns (long id) {
      if (parts.isEmpty()) return id == localId;
      return part(id) != null;
    }

    Part part (long id) {
      for (Part part : parts) if (part.id == id) return part;
      return null;
    }

    /** The part that shows the text (TdFactory.messages does the same for a message from the server). */
    Part last () {
      return parts.isEmpty() ? null : parts.get(parts.size() - 1);
    }

    long[] ids () {
      if (parts.isEmpty()) return new long[] {localId};
      long[] out = new long[parts.size()];
      for (int i = 0; i < out.length; i++) out[i] = parts.get(i).id;
      return out;
    }

    /** Numbers the bubbles from [first] on; returns how many ids were taken. */
    int assignIds (long first) {
      localId = first;
      for (int i = 0; i < parts.size(); i++) parts.get(i).id = first + i;
      return Math.max(1, parts.size());
    }

    boolean anyGenerating () {
      for (Part part : parts) if (part.generating) return true;
      return false;
    }
  }

  private final File file;

  Outbox (File databaseDirectory) {
    this.file = new File(databaseDirectory, FILE_NAME);
  }

  List<Item> load () {
    List<Item> out = new ArrayList<>();
    if (!file.isFile()) return out;
    try (InputStream in = new FileInputStream(file)) {
      byte[] data = readAll(in);
      JSONArray arr = new JSONObject(new String(data, StandardCharsets.UTF_8)).optJSONArray("items");
      if (arr == null) return out;
      for (int i = 0; i < arr.length(); i++) {
        Item item = fromJson(arr.getJSONObject(i));
        if (item.clientId != null && !item.clientId.isEmpty() && item.chatId != 0) out.add(item);
      }
    } catch (IOException | JSONException e) {
      SusEngine.log("cannot read outbox: %s", e.getMessage());
    }
    return out;
  }

  void save (Iterable<Item> items) {
    JSONArray arr = new JSONArray();
    try {
      for (Item item : items) arr.put(toJson(item));
    } catch (JSONException e) {
      SusEngine.log("cannot write outbox: %s", e.getMessage());
      return;
    }
    if (arr.length() == 0) {
      if (file.exists() && !file.delete()) SusEngine.log("cannot delete outbox");
      return;
    }
    File dir = file.getParentFile();
    if (dir != null && !dir.exists() && !dir.mkdirs()) SusEngine.log("cannot create %s", dir);
    File tmp = new File(file.getPath() + ".tmp");
    try (OutputStream out = new FileOutputStream(tmp)) {
      out.write(("{\"items\":" + arr + "}").getBytes(StandardCharsets.UTF_8));
    } catch (IOException e) {
      SusEngine.log("cannot write outbox: %s", e.getMessage());
      return;
    }
    if (!tmp.renameTo(file)) SusEngine.log("cannot move outbox into place");
  }

  void clear () {
    if (file.exists() && !file.delete()) SusEngine.log("cannot delete outbox");
  }

  static JSONObject toJson (Item item) throws JSONException {
    JSONObject o = new JSONObject();
    o.put("chatId", item.chatId);
    o.put("clientId", item.clientId);
    o.put("localId", item.localId);
    o.put("sendingId", item.sendingId);
    o.put("date", item.date);
    o.put("text", item.text);
    o.put("failed", item.failed);
    o.put("attempts", item.attempts);
    o.put("errorCode", item.errorCode);
    o.put("errorMessage", item.errorMessage);
    if (item.replyTo > 0) o.put("replyTo", item.replyTo);
    if (item.replyQuote != null && !item.replyQuote.isEmpty()) o.put("replyQuote", item.replyQuote);
    if (item.prompt != null && !item.prompt.isEmpty()) o.put("prompt", item.prompt);
    if (item.mentions != null && !item.mentions.isEmpty()) o.put("mentions", Mentions.toJson(item.mentions));
    if (item.draftAt > 0) o.put("draftAt", item.draftAt);
    if (!item.parts.isEmpty()) {
      JSONArray files = new JSONArray();
      for (Part part : item.parts) {
        JSONObject f = new JSONObject();
        f.put("id", part.id);
        f.put("name", part.file.name);
        f.put("mimeType", part.file.mimeType);
        f.put("size", part.file.size);
        f.put("width", part.file.width);
        f.put("height", part.file.height);
        f.put("duration", part.file.duration);
        f.put("localPath", part.file.localPath);
        if (part.uploadedFileId != null) f.put("uploadedFileId", part.uploadedFileId);
        files.put(f);
      }
      o.put("files", files);
    }
    return o;
  }

  static Item fromJson (JSONObject o) {
    Item item = new Item();
    item.chatId = o.optLong("chatId");
    item.clientId = o.optString("clientId", null);
    item.localId = o.optLong("localId");
    item.sendingId = o.optInt("sendingId");
    item.date = o.optInt("date");
    item.text = o.optString("text", "");
    item.failed = o.optBoolean("failed");
    item.attempts = o.optInt("attempts");
    item.errorCode = o.optInt("errorCode");
    item.errorMessage = o.optString("errorMessage", "");
    item.replyTo = o.optLong("replyTo");
    item.replyQuote = o.isNull("replyQuote") ? null : o.optString("replyQuote", null);
    item.prompt = o.isNull("prompt") ? null : o.optString("prompt", null);
    item.mentions = Mentions.valid(item.text, Mentions.parse(o.optJSONArray("mentions")));
    item.draftAt = o.optLong("draftAt");
    JSONArray files = o.optJSONArray("files");
    if (files != null) {
      for (int i = 0; i < files.length(); i++) {
        JSONObject f = files.optJSONObject(i);
        if (f != null) item.parts.add(partFromJson(f, f.optLong("id", item.localId + i), f.isNull("uploadedFileId") ? null : f.optString("uploadedFileId", null)));
      }
    } else if (o.optJSONObject("file") != null) {
      // Written before messages could have several files.
      item.parts.add(partFromJson(o.optJSONObject("file"), item.localId, o.isNull("uploadedFileId") ? null : o.optString("uploadedFileId", null)));
    }
    return item;
  }

  private static Part partFromJson (JSONObject f, long id, String uploadedFileId) {
    SusModel.AttachmentInfo a = new SusModel.AttachmentInfo();
    a.name = f.optString("name", "file");
    a.mimeType = f.optString("mimeType", "application/octet-stream");
    a.size = f.optLong("size");
    a.width = f.optInt("width");
    a.height = f.optInt("height");
    a.duration = f.optInt("duration");
    a.localPath = f.isNull("localPath") ? null : f.optString("localPath", null);
    Part part = new Part();
    part.id = id;
    part.file = a;
    part.uploadedFileId = uploadedFileId;
    return part;
  }

  private static byte[] readAll (InputStream in) throws IOException {
    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
    byte[] buf = new byte[8192];
    int n;
    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    return out.toByteArray();
  }
}
