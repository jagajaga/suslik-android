/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One widget's saved state (suslik.save / suslik.load): a small string map in a file of its own, under a directory
 * named by a hash of the widget id, so one widget can never name another's file. Loaded once, written whole and
 * atomically. {@link #flush} is called by the app off the main thread, shortly after a change and when the page goes.
 */
public final class WidgetState {
  public static final int MAX_BYTES = 200 * 1024, MAX_KEY = 128;

  private final File file;
  private final Map<String, String> values = new LinkedHashMap<>();
  private int bytes;
  private boolean dirty;

  private WidgetState (File file) {
    this.file = file;
  }

  /** The directory of a widget's own files. */
  public static File dir (File root, String widgetId) {
    return new File(root, WidgetPolicy.sha256(widgetId).substring(0, 32));
  }

  public static WidgetState open (File root, String widgetId) {
    WidgetState s = new WidgetState(new File(dir(root, widgetId), "state.json"));
    s.read();
    return s;
  }

  private void read () {
    try {
      if (!file.isFile() || file.length() > MAX_BYTES * 8L) return;
      JSONObject j = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
      for (Iterator<String> it = j.keys(); it.hasNext(); ) {
        String k = it.next();
        String v = j.optString(k, "");
        values.put(k, v);
        bytes += k.length() + v.length();
      }
    } catch (IOException | JSONException ignored) {
      values.clear(); // A damaged file is an empty state, not a crash.
      bytes = 0;
    }
  }

  /** False, and nothing changes, when the key is unusable or the state would grow past the limit. A null value removes. */
  public synchronized boolean save (String key, String value) {
    if (key == null || key.isEmpty() || key.length() > MAX_KEY) return false;
    String old = values.get(key);
    int next = bytes - (old == null ? 0 : key.length() + old.length()) + (value == null ? 0 : key.length() + value.length());
    if (value != null && next > MAX_BYTES) return false;
    if (value == null) {
      if (old == null) return true;
      values.remove(key);
    } else {
      if (value.equals(old)) return true;
      values.put(key, value);
    }
    bytes = next;
    dirty = true;
    return true;
  }

  public synchronized String load (String key) {
    return key == null ? null : values.get(key);
  }

  public synchronized boolean isDirty () {
    return dirty;
  }

  public void flush () throws IOException {
    byte[] data;
    synchronized (this) {
      if (!dirty) return;
      data = new JSONObject(values).toString().getBytes(StandardCharsets.UTF_8);
      dirty = false;
    }
    File dir = file.getParentFile();
    if (dir != null) dir.mkdirs();
    File tmp = new File(dir, "state.tmp");
    Files.write(tmp.toPath(), data);
    if (!tmp.renameTo(file)) {
      synchronized (this) { dirty = true; }
      throw new IOException("rename failed");
    }
  }
}
