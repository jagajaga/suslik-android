/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * A source's setup offline (owner: "all apps must be fast and work offline with cache"): the page opens from
 * the last answer kept on the phone and says how old it is; a switch, start date or priority changed while the server
 * cannot be reached waits here (one per source and setting, the newest) and is sent when it can, the control showing
 * the waiting value and that it waits until the server takes it; Back up now and Feed now wait the same way (once
 * each). Removing from memory never waits: it needs the server, and the page says so. Kept as JSON on the phone
 * ([toJson] / [parse]) so it survives the app being closed.
 */
public final class MemorySourcesQueue {
  /** An answer older than this is said to be old even online (the server refreshes every 10 minutes). */
  public static final long OLD_MS = 15 * 60_000L;
  /** How often a waiting change is tried again while the page is open. */
  public static final long RETRY_MS = 10_000L;

  public static final class Item {
    public final String source, key, method, path, body;
    /** When he made it, ms. */
    public final long at;

    Item (String source, String key, String method, String path, String body, long at) {
      this.source = source;
      this.key = key;
      this.method = method;
      this.path = path;
      this.body = body;
      this.at = at;
    }

    public MemorySources.Request request () {
      return new MemorySources.Request(method, path, body);
    }
  }

  private final Map<String, Item> items = new LinkedHashMap<>();

  /** The failure says the server could not be reached (no network, a proxy without it behind): wait and send later. */
  public static boolean unreachable (int code) {
    return code == 0 || code == 502 || code == 503 || code == 504;
  }

  /** Removing never waits for a connection; everything else the page sends can. */
  public static boolean queueable (MemorySources.Request r) {
    return !r.path.endsWith("/" + MemorySources.REMOVE);
  }

  /** "telegram" from …/sources/telegram[/action]. */
  static String sourceOf (MemorySources.Request r) {
    String rest = r.path.startsWith(MemorySources.PATH + "/") ? r.path.substring(MemorySources.PATH.length() + 1) : r.path;
    int slash = rest.indexOf('/');
    return slash < 0 ? rest : rest.substring(0, slash);
  }

  /** What a request changes: "telegram:memory", "telegram:since", "telegram:backup-now". */
  static String keyOf (MemorySources.Request r) {
    String id = sourceOf(r);
    if ("POST".equals(r.method)) return id + ":" + r.path.substring(r.path.lastIndexOf('/') + 1);
    try {
      JSONObject b = new JSONObject(r.body == null ? "{}" : r.body);
      JSONObject choice = b.optJSONObject("backupAccount");
      if (choice != null) return id + ":backupAccount:" + choice.optString("label");
      List<String> keys = new ArrayList<>();
      for (java.util.Iterator<String> it = b.keys(); it.hasNext(); ) keys.add(it.next());
      Collections.sort(keys);
      return id + ":" + String.join(",", keys);
    } catch (JSONException e) {
      return id + ":?";
    }
  }

  /** Keeps [r] to send later (the newest of each source and setting); false for what never waits. */
  public synchronized boolean add (MemorySources.Request r, long nowMs) {
    if (!queueable(r)) return false;
    String key = keyOf(r);
    items.remove(key);
    items.put(key, new Item(sourceOf(r), key, r.method, r.path, r.body, nowMs));
    return true;
  }

  /** The server took it (or refused it for good): it no longer waits. Only that very change: a newer one stays. */
  public synchronized void done (Item item) {
    Item cur = items.get(item.key);
    if (cur != null && cur.at == item.at && cur.path.equals(item.path) && String.valueOf(cur.body).equals(String.valueOf(item.body))) items.remove(item.key);
  }

  /** What waits, oldest first. */
  public synchronized List<Item> items () {
    return new ArrayList<>(items.values());
  }

  public synchronized boolean isEmpty () {
    return items.isEmpty();
  }

  /** What waits for [source]: "memory", "since", "priority", "backup", "backup-now", "feed-now". */
  public synchronized Set<String> waiting (String source) {
    Set<String> out = new TreeSet<>();
    for (Item i : items.values()) if (i.source.equals(source)) out.add(i.key.substring(i.key.indexOf(':') + 1));
    return out;
  }

  /**
   * [s] as it will be once what waits for it is sent: the switches, start date and priority he set (the page draws
   * those). A paused feed is "off" at once, as the server will say.
   */
  public synchronized MemorySources.Source apply (MemorySources.Source s) {
    if (s == null) return null;
    for (Item i : items.values()) {
      if (!i.source.equals(s.id) || !"PUT".equals(i.method)) continue;
      JSONObject b;
      try {
        b = new JSONObject(i.body);
      } catch (JSONException e) {
        continue;
      }
      if (b.has("memory") && s.memory != null && s.memory.on != null) {
        s.memory.on = b.optBoolean("memory");
        s.memory.canFeedNow = s.memory.on && s.memory.canFeedNow;
        if (!s.memory.on) {
          s.status = "off";
          s.state.on = false;
          s.state.feed = "off";
          s.state.why = "Switched off: nothing new goes into memory.";
          s.state.fix = null;
          // as the server says it once it has it: behind because feeding is off, and the fix turns it on
          if (s.behind != null) {
            s.behind.reason = "memory-off";
            s.behind.text = "Feeding into memory is off, so nothing new goes in.";
            s.behind.fix = new MemorySources.Fix();
            s.behind.fix.action = "memory-on";
            s.behind.fix.label = "Turn on";
          }
        } else if ("off".equals(s.state.feed) || Boolean.FALSE.equals(s.state.on)) {
          // switched on here, not sent yet: its state follows its switch (never "Off" beside a switch that is on)
          s.state.on = true;
          s.state.feed = s.state.count > 0 ? "current" : "waiting";
          s.state.why = null;
          s.state.fix = null;
        }
      }
      JSONObject choice = b.optJSONObject("backupAccount");
      if (choice != null && s.backup != null) {
        for (MemorySources.BackupAccount account : s.backup.accountChoices) {
          if (account.label.equals(choice.optString("label"))) account.enabled = choice.optBoolean("enabled");
        }
      }
      if (b.has("backup") && s.backup != null) {
        s.backup.on = b.optBoolean("backup");
        s.backup.canRunNow = s.backup.on;
      }
      if (b.has("since") && s.memory != null && s.memory.sinceOffered) s.memory.since = b.isNull("since") ? null : b.optString("since");
      if (b.has("priority") && s.memory != null && s.memory.priority != null) s.memory.priority = b.optString("priority");
    }
    return s;
  }

  public synchronized String toJson () {
    JSONArray a = new JSONArray();
    try {
      for (Item i : items.values()) {
        a.put(new JSONObject().put("source", i.source).put("key", i.key).put("method", i.method).put("path", i.path)
          .put("body", i.body == null ? JSONObject.NULL : i.body).put("at", i.at));
      }
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
    return a.toString();
  }

  public static MemorySourcesQueue parse (String json) {
    MemorySourcesQueue q = new MemorySourcesQueue();
    if (json == null || json.isEmpty()) return q;
    try {
      JSONArray a = new JSONArray(json);
      for (int k = 0; k < a.length(); k++) {
        JSONObject o = a.optJSONObject(k);
        if (o == null) continue;
        Item i = new Item(o.optString("source"), o.optString("key"), o.optString("method"), o.optString("path"),
          o.isNull("body") ? null : o.optString("body"), o.optLong("at"));
        if (!i.key.isEmpty() && i.path.startsWith(MemorySources.PATH + "/")) q.items.put(i.key, i);
      }
    } catch (JSONException ignored) { }
    return q;
  }

  // ---------------------------------------------------------------- words

  /** The line under the header when the page shows a kept answer: offline, or old. Null when it is fresh. */
  public static String freshness (long savedAtMs, long nowMs, boolean offline) {
    long age = Math.max(0, nowMs - savedAtMs);
    if (!offline && age < OLD_MS) return null;
    String ago = ago(age);
    if (offline) return "Offline · updated " + ago;
    return "Updated " + ago;
  }

  /** "just now", "5 min ago", "3 h ago", "2 days ago". */
  public static String ago (long ms) {
    return When.ago(0, Math.max(0, ms) / 1000L);
  }

  /** A control's value while its change waits: "Paused · waiting to send" (short: a switch's line is one line). */
  public static String pending (String value) {
    return value + " · waiting to send";
  }

  /** A switch's short state for its waiting line. */
  public static String onOff (boolean on) {
    return on ? "On" : "Paused";
  }

  /** An action waiting for the connection: "Back up now: waits for a connection". */
  public static String pendingAction (String action, MemorySources.Backup b) {
    return MemorySources.actionName(action, b) + ": waits for a connection";
  }

  /** Why Remove from memory is off while offline. */
  public static String removeNeedsServer () {
    return "Removing needs your server online.";
  }
}
