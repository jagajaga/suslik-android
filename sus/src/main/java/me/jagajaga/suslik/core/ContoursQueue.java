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
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Contours' changes made on this phone that the server has not taken yet (§15.4; the offline-first contract): his review
 * answers and quotable marks, a contour's name and flags, a source's floor, his statements. Each is shown at once (the
 * overlays below draw the server's last answer with what waits laid over it), kept as JSON with the app's page cache
 * so it survives the app being closed, and sent oldest first with its own Idempotency-Key ([Item#idem], made once and
 * sent on every try), so a retry after a lost answer is not done twice. One change per thing, the newest: a newer
 * answer on the same item, flag on the same contour or floor of the same source replaces the one waiting (with a new
 * key: it is a new change). What needs the server first ([Contours#needsServer]) never waits here.
 */
public final class ContoursQueue {
  /** How often what waits is tried again while a Contours screen is open. */
  public static final long RETRY_MS = 10_000L;

  public static final class Item {
    public final String key, method, path, body, idem;
    /** When he made it, ms. */
    public final long at;

    Item (String key, String method, String path, String body, String idem, long at) {
      this.key = key;
      this.method = method;
      this.path = path;
      this.body = body;
      this.idem = idem;
      this.at = at;
    }

    public Contours.Request request () {
      return new Contours.Request(method, path, body);
    }

    JSONObject json () {
      try {
        return body == null ? new JSONObject() : new JSONObject(body);
      } catch (JSONException e) {
        return new JSONObject();
      }
    }
  }

  private final Map<String, Item> items = new LinkedHashMap<>();

  /**
   * The failure says the server could not be reached (no network, a timeout, a proxy without it behind) or the first
   * try is still running there (409 "in progress" on the same key): keep it and try again later.
   */
  public static boolean unreachable (int code, String message) {
    if (code == 0 || code == 408 || code == 502 || code == 503 || code == 504) return true;
    return code == 409 && message != null && message.contains("idempotency_in_progress");
  }

  /** What a request changes, so a newer one on the same thing replaces it while it waits. */
  static String keyOf (Contours.Request r, String idem) {
    JSONObject b;
    try {
      b = r.body == null ? new JSONObject() : new JSONObject(r.body);
    } catch (JSONException e) {
      b = new JSONObject();
    }
    if (r.path.equals(Contours.LABELS)) {
      JSONArray a = b.optJSONArray("items");
      JSONObject one = a != null ? a.optJSONObject(0) : null;
      String what = one != null ? one.optString("do") : "";
      // a quotable mark and a review answer on one item are two things; quote and unquote are one
      boolean mark = Contours.QUOTE.equals(what) || Contours.UNQUOTE.equals(what);
      return "label:" + (one != null ? one.optString("ref") : "?") + (mark ? ":quote" : ":answer");
    }
    if (r.path.equals(Contours.FLOORS)) {
      JSONArray a = b.optJSONArray("floors");
      JSONObject one = a != null ? a.optJSONObject(0) : null;
      return "floor:" + (one != null ? one.optString("source") : "?");
    }
    if (r.path.equals(Contours.STATEMENTS)) return "statement-new:" + idem; // each new one its own
    List<String> keys = new ArrayList<>();
    for (Iterator<String> it = b.keys(); it.hasNext(); ) {
      String k = it.next();
      if (!"version".equals(k)) keys.add(k);
    }
    Collections.sort(keys);
    String target = r.path.contains("?") ? r.path.substring(0, r.path.indexOf('?')) : r.path;
    return ("DELETE".equals(r.method) ? "delete:" : "change:") + target + ":" + String.join(",", keys);
  }

  /** Keeps [r] to send (the newest of each thing, with a new key); false for what needs the server first. */
  public synchronized boolean add (Contours.Request r, long nowMs) {
    if (Contours.needsServer(r)) return false;
    String idem = UUID.randomUUID().toString();
    String key = keyOf(r, idem);
    items.remove(key);
    items.put(key, new Item(key, r.method, r.path, r.body, idem, nowMs));
    return true;
  }

  /** The server took it (or refused it for good): it no longer waits. Only that very change: a newer one stays. */
  public synchronized void done (Item item) {
    Item cur = items.get(item.key);
    if (cur != null && cur.idem.equals(item.idem)) items.remove(item.key);
  }

  /** What waits, oldest first. */
  public synchronized List<Item> items () {
    return new ArrayList<>(items.values());
  }

  public synchronized boolean isEmpty () {
    return items.isEmpty();
  }

  public synchronized int size () {
    return items.size();
  }

  // ---------------------------------------------------------------- what waits, drawn over the last answer

  /** [p] as it will be once what waits is taken: a contour's new name and flags. */
  public synchronized Contours.Page apply (Contours.Page p) {
    if (p == null) return null;
    for (Item i : items.values()) {
      if (!"PATCH".equals(i.method) || !i.path.startsWith(Contours.PATH + "/")) continue;
      Contours.Contour c = p.contour(idOf(i.path));
      if (c == null) continue;
      JSONObject b = i.json();
      if (b.has("name")) c.name = b.optString("name");
      for (Contours.Flag f : c.flags) if (b.has(f.id)) f.on = b.optBoolean(f.id);
    }
    return p;
  }

  /**
   * [q] as it will be: an item he answered (Right, Move to…, Also…) has left the queue at once; one he marked or
   * unmarked shows its mark.
   */
  public synchronized Contours.Queue apply (Contours.Queue q) {
    if (q == null) return null;
    Map<String, String> answered = new LinkedHashMap<>();
    for (Item i : items.values()) {
      if (!i.path.equals(Contours.LABELS)) continue;
      JSONArray a = i.json().optJSONArray("items");
      JSONObject one = a != null ? a.optJSONObject(0) : null;
      if (one != null) answered.put(one.optString("ref") + "|" + kindOf(one.optString("do")), one.optString("do"));
    }
    for (Iterator<Contours.Item> it = q.items.iterator(); it.hasNext(); ) {
      Contours.Item x = it.next();
      if (answered.containsKey(x.ref + "|answer")) {
        it.remove();
        continue;
      }
      String mark = answered.get(x.ref + "|quote");
      if (mark != null && x.quote != null) x.quote.on = Contours.QUOTE.equals(mark);
    }
    return q;
  }

  /** [f] as it will be: a floor he confirmed is his, confirmed. */
  public synchronized Contours.Floors apply (Contours.Floors f) {
    if (f == null) return null;
    for (Item i : items.values()) {
      if (!i.path.equals(Contours.FLOORS)) continue;
      JSONArray a = i.json().optJSONArray("floors");
      JSONObject one = a != null ? a.optJSONObject(0) : null;
      Contours.FloorSource s = one != null ? f.source(one.optString("source")) : null;
      if (s == null) continue;
      List<String> ids = new ArrayList<>();
      JSONArray cs = one.optJSONArray("contours");
      if (cs != null) for (int k = 0; k < cs.length(); k++) ids.add(cs.optString(k));
      s.floor = ids;
      s.confirmed = true;
    }
    return f;
  }

  /** [s] as it will be: a new statement in the list (waiting), an edited one changed, a deleted one gone. */
  public synchronized Contours.Statements apply (Contours.Statements s) {
    if (s == null) return null;
    for (Item i : items.values()) {
      if (!i.path.startsWith(Contours.STATEMENTS)) continue;
      JSONObject b = i.json();
      if ("POST".equals(i.method)) {
        List<String> ids = ids(b);
        Contours.Statement n = new Contours.Statement("waiting:" + i.idem, b.optString("text"), ids, s.names(ids), i.at / 1000L);
        n.waiting = true;
        s.statements.add(n);
        continue;
      }
      Contours.Statement x = s.statement(idOf(i.path));
      if (x == null) continue;
      if ("DELETE".equals(i.method)) {
        s.statements.remove(x);
        continue;
      }
      if (b.has("text")) x.text = b.optString("text");
      if (b.has("contours")) {
        x.contours = ids(b);
        x.line = s.names(x.contours);
      }
      x.waiting = true;
    }
    return s;
  }

  private static String kindOf (String what) {
    return Contours.QUOTE.equals(what) || Contours.UNQUOTE.equals(what) ? "quote" : "answer";
  }

  private static List<String> ids (JSONObject b) {
    List<String> ids = new ArrayList<>();
    JSONArray cs = b.optJSONArray("contours");
    if (cs != null) for (int k = 0; k < cs.length(); k++) ids.add(cs.optString(k));
    return ids;
  }

  /** "ct_ab12cd34" from …/contours/ct_ab12cd34[?version=3], "st_1" from …/statements/st_1. */
  static String idOf (String path) {
    String p = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
    String id = p.substring(p.lastIndexOf('/') + 1);
    try {
      return java.net.URLDecoder.decode(id, "UTF-8");
    } catch (java.io.UnsupportedEncodingException e) {
      return id;
    }
  }

  // ---------------------------------------------------------------- kept on the phone

  public synchronized String toJson () {
    JSONArray a = new JSONArray();
    try {
      for (Item i : items.values()) {
        a.put(new JSONObject().put("key", i.key).put("method", i.method).put("path", i.path)
          .put("body", i.body == null ? JSONObject.NULL : i.body).put("idem", i.idem).put("at", i.at));
      }
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
    return a.toString();
  }

  public static ContoursQueue parse (String json) {
    ContoursQueue q = new ContoursQueue();
    if (json == null || json.isEmpty()) return q;
    try {
      JSONArray a = new JSONArray(json);
      for (int k = 0; k < a.length(); k++) {
        JSONObject o = a.optJSONObject(k);
        if (o == null) continue;
        Item i = new Item(o.optString("key"), o.optString("method"), o.optString("path"), o.isNull("body") ? null : o.optString("body"),
          o.optString("idem"), o.optLong("at"));
        boolean ours = i.path.startsWith(Contours.PATH + "/") || i.path.startsWith(Contours.STATEMENTS);
        if (!i.key.isEmpty() && !i.idem.isEmpty() && ours) q.items.put(i.key, i);
      }
    } catch (JSONException ignored) { }
    return q;
  }
}
