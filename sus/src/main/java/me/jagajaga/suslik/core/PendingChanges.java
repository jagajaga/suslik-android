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
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Pins, pin orders and stars made on this phone that the gateway has not taken yet (it could not be reached), kept in
 * a file next to the outbox so they survive the app being killed, and sent when the connection is back. One change per
 * item (a chat's pin, a message's star, the pinned order), the newest; each carries when it was made ({@code at}, ms),
 * so the gateway keeps it only if no other device changed the item since (owner, 2026-11-17: "pins and favourites must
 * be synced between devices").
 */
// feature: chats.sync.pins_favourites
final class PendingChanges {
  static final String FILE_NAME = "suslik-pending-changes.json";

  static final String PIN = "pin", STAR = "star", ORDER = "order";

  static final class Change {
    final String kind;
    final long chatId;
    /** The starred message's gateway id (stars only). */
    final long messageId;
    final boolean on;
    /** When it was made here, ms since 1970. */
    final long at;
    /** The pinned order, top first (ORDER only). */
    final long[] chatIds;
    /** The Favourites item a star adds (gateway JSON), so the list shows it while it waits; null otherwise. */
    final String entry;

    Change (String kind, long chatId, long messageId, boolean on, long at, long[] chatIds, String entry) {
      this.kind = kind;
      this.chatId = chatId;
      this.messageId = messageId;
      this.on = on;
      this.at = at;
      this.chatIds = chatIds != null ? chatIds : new long[0];
      this.entry = entry;
    }

    static Change pin (long chatId, boolean on, long at) {
      return new Change(PIN, chatId, 0, on, at, null, null);
    }

    static Change star (long chatId, long messageId, boolean on, long at, String entry) {
      return new Change(STAR, chatId, messageId, on, at, null, on ? entry : null);
    }

    static Change order (long[] chatIds, long at) {
      return new Change(ORDER, 0, 0, true, at, chatIds, null);
    }

    String key () {
      switch (kind) {
        case PIN: return "pin:" + chatId;
        case STAR: return "star:" + chatId + ":" + messageId;
        default: return "order";
      }
    }

    JSONObject toJson () throws JSONException {
      JSONObject o = new JSONObject().put("kind", kind).put("chatId", chatId).put("messageId", messageId).put("on", on).put("at", at);
      JSONArray ids = new JSONArray();
      for (long id : chatIds) ids.put(id);
      o.put("chatIds", ids);
      if (entry != null) o.put("entry", entry);
      return o;
    }

    static Change fromJson (JSONObject o) {
      JSONArray arr = o.optJSONArray("chatIds");
      long[] ids = new long[arr != null ? arr.length() : 0];
      for (int i = 0; i < ids.length; i++) ids[i] = arr.optLong(i);
      String entry = o.has("entry") ? o.optString("entry", null) : null;
      return new Change(o.optString("kind", PIN), o.optLong("chatId"), o.optLong("messageId"), o.optBoolean("on"), o.optLong("at"), ids, entry);
    }
  }

  private final File file;
  private final LinkedHashMap<String, Change> byKey = new LinkedHashMap<>();

  PendingChanges (File directory) {
    this.file = directory != null ? new File(directory, FILE_NAME) : null;
  }

  /** Reads the file (replacing what is held). */
  synchronized void load () {
    byKey.clear();
    if (file == null || !file.isFile()) return;
    try {
      JSONArray arr = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)).optJSONArray("changes");
      if (arr == null) return;
      for (int i = 0; i < arr.length(); i++) {
        Change c = Change.fromJson(arr.getJSONObject(i));
        byKey.put(c.key(), c);
      }
    } catch (IOException | JSONException e) {
      SusEngine.log("cannot read pending changes: %s", e.getMessage());
    }
  }

  /** Keeps [c] unless a newer change of the same item is waiting already. */
  synchronized void put (Change c) {
    Change held = byKey.get(c.key());
    if (held != null && held.at > c.at) return;
    byKey.remove(c.key());
    byKey.put(c.key(), c);
    save();
  }

  /** The server has [c]: it goes, unless a newer change of the same item was made meanwhile. */
  synchronized void done (Change c) {
    Change held = byKey.get(c.key());
    if (held != null && held.at == c.at) {
      byKey.remove(c.key());
      save();
    }
  }

  /** Oldest first, as they were made. */
  synchronized List<Change> all () {
    List<Change> out = new ArrayList<>(byKey.values());
    out.sort((a, b) -> Long.compare(a.at, b.at));
    return out;
  }

  synchronized Change pin (long chatId) {
    return byKey.get("pin:" + chatId);
  }

  synchronized Change star (long chatId, long messageId) {
    return byKey.get("star:" + chatId + ":" + messageId);
  }

  synchronized boolean isEmpty () {
    return byKey.isEmpty();
  }

  /** Signed out: nothing is kept. */
  synchronized void clear () {
    byKey.clear();
    if (file != null && file.exists() && !file.delete()) SusEngine.log("cannot delete pending changes");
  }

  private void save () {
    if (file == null) return;
    try {
      JSONArray arr = new JSONArray();
      for (Change c : all()) arr.put(c.toJson());
      File tmp = new File(file.getPath() + ".tmp");
      try (OutputStream out = new FileOutputStream(tmp)) {
        out.write(new JSONObject().put("changes", arr).toString().getBytes(StandardCharsets.UTF_8));
      }
      if (!tmp.renameTo(file)) SusEngine.log("cannot save pending changes");
    } catch (IOException | JSONException e) {
      SusEngine.log("cannot save pending changes: %s", e.getMessage());
    }
  }

  /** For the Favourites screen: the stars waiting here, as {chatId, messageId, on, entry?} JSON. */
  synchronized String starsJson () {
    JSONArray arr = new JSONArray();
    try {
      for (Change c : all()) {
        if (!STAR.equals(c.kind)) continue;
        JSONObject o = new JSONObject().put("chatId", c.chatId).put("messageId", c.messageId).put("on", c.on);
        if (c.entry != null) o.put("entry", new JSONObject(c.entry));
        arr.put(o);
      }
    } catch (JSONException ignored) { }
    return arr.toString();
  }
}
