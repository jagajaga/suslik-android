/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Fixes of data problems (Memory → Data health: not a person, rename, same / different person) the owner made that
 * the server has not confirmed yet, kept in a file so they survive the app being killed. The app takes a fix at once
 * (its row leaves the list) and sends it; one made offline, or while the server is unreachable, waits here and is sent
 * again later. A fix the server refuses (4xx) leaves the queue and its problem comes back.
 */
// feature: graphs.debug
public final class IssueFixes {
  public static final String FILE_NAME = "suslik-issue-fixes.json";

  public static final class Fix {
    public final String issueId, kind, path, body;
    public final long at;

    public Fix (String issueId, String kind, String path, String body, long at) {
      this.issueId = issueId;
      this.kind = kind;
      this.path = path;
      this.body = body;
      this.at = at;
    }
  }

  private final File file;
  private final Map<String, Fix> fixes = new LinkedHashMap<>();

  public IssueFixes (File dir) {
    this.file = new File(dir, FILE_NAME);
    load();
  }

  /** Whether a failed attempt waits to be sent again (no network, the server unreachable or busy) rather than refused. */
  public static boolean retryable (int code) {
    return code == 0 || code == 408 || code == 429 || code >= 500;
  }

  public synchronized List<Fix> all () {
    return new ArrayList<>(fixes.values());
  }

  /** The problems whose fix waits for the server: hidden from the list as if fixed. */
  public synchronized Set<String> ids () {
    return new LinkedHashSet<>(fixes.keySet());
  }

  /** Queue a fix (a newer one for the same problem replaces it). */
  public synchronized void add (Fix fix) {
    fixes.remove(fix.issueId);
    fixes.put(fix.issueId, fix);
    save();
  }

  public synchronized void remove (String issueId) {
    if (fixes.remove(issueId) != null) save();
  }

  private void load () {
    if (!file.exists()) return;
    try {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      try (InputStream in = new FileInputStream(file)) {
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) bytes.write(buf, 0, n);
      }
      JSONArray a = new JSONArray(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
      for (int i = 0; i < a.length(); i++) {
        JSONObject o = a.getJSONObject(i);
        Fix f = new Fix(o.getString("issueId"), o.getString("kind"), o.getString("path"), o.optString("body", "{}"), o.optLong("at"));
        fixes.put(f.issueId, f);
      }
    } catch (IOException | JSONException e) {
      fixes.clear();   // an unreadable queue is dropped: the problems show again and can be fixed again
    }
  }

  private void save () {
    JSONArray a = new JSONArray();
    try {
      for (Fix f : fixes.values()) {
        a.put(new JSONObject().put("issueId", f.issueId).put("kind", f.kind).put("path", f.path).put("body", f.body).put("at", f.at));
      }
    } catch (JSONException e) { // Android's org.json declares it; strings never throw
      throw new IllegalStateException(e);
    }
    File tmp = new File(file.getPath() + ".tmp");
    try (FileOutputStream out = new FileOutputStream(tmp)) {
      out.write(a.toString().getBytes(StandardCharsets.UTF_8));
      out.getFD().sync();
    } catch (IOException e) {
      return;
    }
    if (!tmp.renameTo(file)) tmp.delete();
  }
}
