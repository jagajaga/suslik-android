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
final class Outbox {
  static final String FILE_NAME = "suslik-outbox.json";

  static final class Item {
    long chatId;
    /** Sent with every attempt; the gateway's idempotency key. Never changes for a message. */
    String clientId;
    /** TdApi id of the bubble; changes when the owner resends (the bubble moves to the bottom). */
    long localId;
    int sendingId;
    int date;
    String text = "";
    boolean failed;
    /** Automatic attempts made since the last start (first send, retries; a manual Resend starts over). */
    int attempts;
    int errorCode;
    String errorMessage = "";
    /** The attachment, if any (null for plain text). */
    SusModel.AttachmentInfo file;
    /** The gateway's id for the uploaded attachment, once uploaded (a retry then skips the upload). */
    String uploadedFileId;
    /** A reply: the gateway id of the message it answers (0 = none) and the part of it quoted, if any. */
    long replyTo;
    String replyQuote;
    /** What the bot gets instead of the text (comments on selected text), null for an ordinary message. */
    String prompt;

    // In memory only.
    /** An attempt is on the wire. */
    transient boolean inFlight;
    /** Bumped on every scheduled retry, so an older timer does nothing. */
    transient int retryToken;
    transient boolean retryScheduled;
    /** The bubble's content (media: points at the upload's file entry), built when first shown. */
    transient org.drinkless.tdlib.TdApi.MessageContent content;
    transient SusFiles.Entry entry;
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
    if (item.uploadedFileId != null) o.put("uploadedFileId", item.uploadedFileId);
    if (item.replyTo > 0) o.put("replyTo", item.replyTo);
    if (item.replyQuote != null && !item.replyQuote.isEmpty()) o.put("replyQuote", item.replyQuote);
    if (item.prompt != null && !item.prompt.isEmpty()) o.put("prompt", item.prompt);
    if (item.file != null) {
      JSONObject f = new JSONObject();
      f.put("name", item.file.name);
      f.put("mimeType", item.file.mimeType);
      f.put("size", item.file.size);
      f.put("width", item.file.width);
      f.put("height", item.file.height);
      f.put("duration", item.file.duration);
      f.put("localPath", item.file.localPath);
      o.put("file", f);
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
    item.uploadedFileId = o.isNull("uploadedFileId") ? null : o.optString("uploadedFileId", null);
    item.replyTo = o.optLong("replyTo");
    item.replyQuote = o.isNull("replyQuote") ? null : o.optString("replyQuote", null);
    item.prompt = o.isNull("prompt") ? null : o.optString("prompt", null);
    JSONObject f = o.optJSONObject("file");
    if (f != null) {
      SusModel.AttachmentInfo a = new SusModel.AttachmentInfo();
      a.name = f.optString("name", "file");
      a.mimeType = f.optString("mimeType", "application/octet-stream");
      a.size = f.optLong("size");
      a.width = f.optInt("width");
      a.height = f.optInt("height");
      a.duration = f.optInt("duration");
      a.localPath = f.isNull("localPath") ? null : f.optString("localPath", null);
      item.file = a;
    }
    return item;
  }

  private static byte[] readAll (InputStream in) throws IOException {
    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
    byte[] buf = new byte[8192];
    int n;
    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    return out.toByteArray();
  }
}
