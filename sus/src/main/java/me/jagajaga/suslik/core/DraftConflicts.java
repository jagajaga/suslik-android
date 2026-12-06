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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Chats whose draft changed here (not on the server yet) and on another device, both since the last sync: the other
 * copy, the server's whole Draft (with its `device` and `updatedAt`), kept until he picks one on the Compare sheet.
 * This phone's copy stays where it always is ({@link Drafts}, {@link TextComments}). While a chat is here nothing of
 * it goes up. A file of its own next to the drafts (temp file, fsync, rename), held aside on a 401 with them
 * ({@link HeldWork}) and deleted only on sign-out or when the chat is deleted here. The engine writes it; the screens
 * read it ({@link #current}), so every method is synchronized.
 */
// feature: chats.sync.drafts
public final class DraftConflicts {
  static final String FILE_NAME = "suslik-draft-conflicts.json";

  /** The other copy of a chat's draft, as the server sent it. Immutable. */
  public static final class Other {
    public final long chatId;
    /** The device that made it ("" when the server did not say). */
    public final String device;
    /** When it was made, ms (that device's clock). */
    public final long updatedAt;
    final String json;

    Other (long chatId, JSONObject theirs) {
      this.chatId = chatId;
      this.device = theirs.optString("device", "").trim();
      this.updatedAt = theirs.optLong("updatedAt");
      this.json = theirs.toString();
    }

    JSONObject draft () {
      try {
        return new JSONObject(json);
      } catch (JSONException e) {
        throw new IllegalStateException(e); // written from a JSONObject
      }
    }

    /** {@link DraftSync#signature} of this copy: which one the Compare sheet showed. */
    public String signature () {
      return DraftSync.signature(draft());
    }
  }

  private static volatile DraftConflicts current = new DraftConflicts(null);

  /** The signed-in account's (the engine installs it), for the screens. */
  public static DraftConflicts current () {
    return current;
  }

  static void install (DraftConflicts c) {
    current = c;
  }

  private final File file;
  private final LinkedHashMap<Long, Other> byChat = new LinkedHashMap<>();

  DraftConflicts (File databaseDirectory) {
    this.file = databaseDirectory != null ? new File(databaseDirectory, FILE_NAME) : null;
  }

  synchronized void load () {
    byChat.clear();
    if (file == null || !file.isFile()) return;
    try {
      JSONArray arr = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)).getJSONArray("chats");
      for (int i = 0; i < arr.length(); i++) {
        JSONObject o = arr.getJSONObject(i);
        long chatId = o.optLong("chatId");
        JSONObject theirs = o.optJSONObject("theirs");
        if (chatId != 0 && theirs != null) byChat.put(chatId, new Other(chatId, theirs));
      }
      if (!byChat.isEmpty()) SusEngine.log("drafts: %d chat(s) with two versions", byChat.size());
    } catch (IOException | JSONException e) {
      SusEngine.log("cannot read draft conflicts: %s", e.getClass().getSimpleName());
    }
  }

  /** The other copy of the chat's draft, null when there is none to choose from. */
  public synchronized Other get (long chatId) {
    return byChat.get(chatId);
  }

  public synchronized boolean has (long chatId) {
    return byChat.containsKey(chatId);
  }

  synchronized List<Long> chatIds () {
    return new ArrayList<>(byChat.keySet());
  }

  /** The other device's copy (or its newer one): kept, saved before anything else changes. */
  synchronized void put (long chatId, JSONObject theirs) {
    byChat.put(chatId, new Other(chatId, theirs));
    save();
  }

  synchronized void remove (long chatId) {
    if (byChat.remove(chatId) != null) save();
  }

  /** Signed out: nothing is kept. */
  synchronized void clear () {
    byChat.clear();
    if (file == null) return;
    for (File f : new File[] {file, new File(file.getPath() + ".tmp")}) {
      if (f.exists() && !f.delete()) SusEngine.log("cannot delete draft conflicts");
    }
  }

  private void save () {
    if (file == null) return;
    JSONArray arr = new JSONArray();
    try {
      for (Map.Entry<Long, Other> e : byChat.entrySet()) arr.put(new JSONObject().put("chatId", e.getKey()).put("theirs", e.getValue().draft()));
    } catch (JSONException e) {
      return;
    }
    File dir = file.getParentFile();
    if (dir != null && !dir.exists() && !dir.mkdirs()) SusEngine.log("cannot create %s", dir);
    File tmp = new File(file.getPath() + ".tmp");
    try (FileOutputStream out = new FileOutputStream(tmp)) {
      out.write(("{\"chats\":" + arr + "}").getBytes(StandardCharsets.UTF_8));
      out.getFD().sync();
    } catch (IOException e) {
      SusEngine.log("cannot write draft conflicts: %s", e.getClass().getSimpleName());
      return;
    }
    if (!tmp.renameTo(file)) SusEngine.log("cannot move draft conflicts into place");
  }
}
