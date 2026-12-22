/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The offline demo's Memory ▸ Contours (suslik docs/API.md "Contours"): every route, shaped and worded as the server
 * answers, over invented data only (invented people, places, companies and numbers). It walks the first run like the
 * server: start → proposing (a few seconds) → proposal → floors → labelling → ready, keeps versions (a stale one gets
 * 409 with the contour as it is now), refuses a statement that names someone and a quote of a fact that does, and
 * answers 404 everywhere when switched off ([setEnabled]: a server without circles). The captures pick a state by
 * link (suslik://settings/demo-contours-&lt;state&gt;).
 */
public final class DemoContours {
  private DemoContours () { }

  /** How long the host "reads a sample" before the proposal is ready. */
  static long proposingMs = 10000;

  private static boolean enabled = true;
  private static String state = "ready";
  private static long proposingSince;
  private static int seq;
  private static final List<JSONObject> contours = new ArrayList<>();
  /** source id → [label, items, others, suggested ids, reason, confirmed, floor ids] */
  private static final Map<String, JSONObject> floors = new LinkedHashMap<>();
  private static final Map<String, JSONObject> items = new LinkedHashMap<>();
  private static final List<JSONObject> statements = new ArrayList<>();
  private static long labelled = 9120, total = 12480;

  /** Invented people a statement or a quotable fact may not name. */
  static final String[] PEOPLE = {"Odile Brannock", "Tavi Renshaw", "Marek Solvay", "Odile", "Tavi", "Marek"};

  public static synchronized void setEnabled (boolean on) {
    enabled = on;
  }

  /** The demo in one of the page's states: start, proposing, proposal, floors, labelling, ready (or "off": 404). */
  public static synchronized boolean setState (String s) {
    if ("off".equals(s)) {
      enabled = false;
      return true;
    }
    switch (s) {
      case "start": case "proposing": case "proposal": case "floors": case "labelling": case "ready":
        enabled = true;
        reset(s);
        return true;
      default:
        return false;
    }
  }

  static synchronized void reset (String s) {
    state = s;
    proposingSince = System.currentTimeMillis();
    seq = 0;
    contours.clear();
    floors.clear();
    items.clear();
    statements.clear();
    labelled = "labelling".equals(s) ? 3400 : 9120;
    total = 12480;
    try {
      if (!s.equals("start") && !s.equals("proposing") && !s.equals("proposal")) seedContours();
      seedFloors(!s.equals("floors") && !s.equals("start") && !s.equals("proposing") && !s.equals("proposal"));
      if (!contours.isEmpty()) {
        seedItems();
        seedStatements();
      }
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  // ---------------------------------------------------------------- the data (all invented)

  private static final String[][] STARTER = {
    {"Health", "Doctors, symptoms, medicines, tests and anything about my body or mind.", "1", "0"},
    {"Money", "Income, savings, debts, prices I paid and anything about my accounts.", "1", "0"},
    {"Home and family", "Where I live, who lives with me, family plans and family news.", "0", "0"},
    {"Work at Brightmoor", "Projects, colleagues and plans at Brightmoor Studio.", "0", "1"},
    {"Trips and plans", "Where I am going, when, and where I will stay.", "1", "0"},
    {"Tastes", "Food, music, books and films I like or dislike.", "0", "1"},
  };

  /** The starter set's ids, in its order (the demo's items are labelled with them). */
  private static final String[] IDS = {"ct_hq4mzk2a", "ct_mn7rw3pd", "ct_fa2lk6xe", "ct_wb5tq2ny", "ct_tr6vp4jc", "ct_ts3gu7ko"};

  private static void seedContours () throws JSONException {
    String[] ids = IDS;
    long[] counts = {1840, 960, 2210, 3120, 640, 1310};
    long[] queues = {4, 2, 0, 6, 3, 1};
    for (int i = 0; i < STARTER.length; i++) {
      JSONObject c = new JSONObject().put("id", ids[i]).put("name", STARTER[i][0]).put("description", STARTER[i][1])
        .put("version", 2).put("items", counts[i]).put("queue", queues[i]).put("never_out", "1".equals(STARTER[i][2]))
        .put("quotable_ok", "1".equals(STARTER[i][3])).put("shares", new JSONObject().put("floor", 0.2).put("model", 0.72).put("owner", 0.08));
      contours.add(c);
    }
  }

  private static void seedFloors (boolean confirmed) throws JSONException {
    floor("groups", "Telegram groups", 5400, true, new String[] {"ct_fa2lk6xe"}, "Other people write in groups, and family groups talk about home.", confirmed);
    floor("chats", "Telegram chats", 3800, true, new String[] {}, "One-to-one chats cover every subject, so no floor is suggested.", confirmed);
    floor("mail", "Mail", 1960, true, new String[] {"ct_mn7rw3pd"}, "Mail holds bills and bank letters.", confirmed);
    floor("meetings", "Meetings", 820, true, new String[] {"ct_wb5tq2ny"}, "Most recorded meetings are work meetings.", confirmed);
    floor("fitness", "Fitness watch", 500, false, new String[] {"ct_hq4mzk2a"}, "Heart rate and sleep are about your health.", confirmed);
  }

  private static void floor (String id, String label, long n, boolean others, String[] suggested, String reason, boolean confirmed) throws JSONException {
    JSONArray s = new JSONArray();
    for (String x : suggested) s.put(x);
    floors.put(id, new JSONObject().put("id", id).put("label", label).put("items", n).put("others", others)
      .put("suggested", s).put("reason", reason).put("confirmed", confirmed).put("floor", confirmed ? new JSONArray(s.toString()) : new JSONArray()));
  }

  private static void item (String ref, String contour, String text, String source, long ago, double conf, String why, boolean namesSomeone, String also) throws JSONException {
    JSONArray cs = new JSONArray();
    if (contour != null) cs.put(new JSONObject().put("id", contour).put("conf", conf).put("by", "model"));
    if (also != null) cs.put(new JSONObject().put("id", also).put("conf", 0.31).put("by", "model"));
    items.put(ref, new JSONObject().put("ref", ref).put("kind", ref.startsWith("edge:") ? "edge" : "episode").put("sha256", sha(text))
      .put("text", text).put("source", source).put("at", now() - ago).put("contours", cs).put("why", why).put("names", namesSomeone)
      .put("queued", true));
  }

  private static void seedItems () throws JSONException {
    long d = 86400;
    item("edge:6c1f0a52-1b7e-4c11-9d1e-0a1b2c3d4e01", "ct_hq4mzk2a", "Takes a short course of eye drops after the check-up at the Fennick Street clinic.", "Telegram chats", 3 * d, 0.58, "unsure", false, null);
    item("edge:6c1f0a52-1b7e-4c11-9d1e-0a1b2c3d4e02", "ct_hq4mzk2a", "Started running three times a week before work.", "Fitness watch", 9 * d, 0.64, "unsure", false, "ct_ts3gu7ko");
    item("edge:6c1f0a52-1b7e-4c11-9d1e-0a1b2c3d4e03", "ct_hq4mzk2a", "Tavi Renshaw recommended a physiotherapist in Lowmere.", "Telegram groups", 21 * d, 0.47, "unsure", true, null);
    item("episode:9a7b3c21-5d4e-4f60-8a1b-2c3d4e5f6a01", "ct_hq4mzk2a", "Chat about booking a dentist for the second week of March…", "Telegram chats", 40 * d, 0.92, "sample", false, null);
    item("edge:6c1f0a52-1b7e-4c11-9d1e-0a1b2c3d4e04", "ct_mn7rw3pd", "Pays 640 a month for the flat on Corvel Lane.", "Mail", 12 * d, 0.55, "unsure", false, "ct_fa2lk6xe");
    item("edge:6c1f0a52-1b7e-4c11-9d1e-0a1b2c3d4e05", "ct_mn7rw3pd", "Moved the travel savings to a new account in January.", "Mail", 30 * d, 0.68, "unsure", false, null);
    item("edge:6c1f0a52-1b7e-4c11-9d1e-0a1b2c3d4e06", "ct_wb5tq2ny", "Leads the redesign of the Brightmoor booking app this quarter.", "Meetings", 2 * d, 0.61, "unsure", false, null);
    item("edge:6c1f0a52-1b7e-4c11-9d1e-0a1b2c3d4e07", "ct_wb5tq2ny", "Prefers design reviews on Tuesday mornings.", "Meetings", 6 * d, 0.52, "unsure", false, "ct_ts3gu7ko");
    item("edge:6c1f0a52-1b7e-4c11-9d1e-0a1b2c3d4e08", "ct_wb5tq2ny", "Marek Solvay joins the studio as a junior designer in spring.", "Mail", 15 * d, 0.66, "unsure", true, null);
    item("edge:6c1f0a52-1b7e-4c11-9d1e-0a1b2c3d4e09", "ct_wb5tq2ny", "Wrote the studio's guide to naming screens.", "Notes", 50 * d, 0.95, "sample", false, null);
    item("edge:6c1f0a52-1b7e-4c11-9d1e-0a1b2c3d4e10", "ct_tr6vp4jc", "Flies to Port Elsany on 14 May and stays four nights.", "Mail", 4 * d, 0.57, "unsure", false, null);
    item("edge:6c1f0a52-1b7e-4c11-9d1e-0a1b2c3d4e11", "ct_tr6vp4jc", "Rented a cabin near Lake Vellmar for the first week of June.", "Telegram chats", 18 * d, 0.63, "unsure", false, "ct_fa2lk6xe");
    item("edge:6c1f0a52-1b7e-4c11-9d1e-0a1b2c3d4e12", "ct_ts3gu7ko", "Likes slow jazz piano, especially late-night radio sets.", "Telegram chats", 25 * d, 0.69, "unsure", false, null);
    item("edge:6c1f0a52-1b7e-4c11-9d1e-0a1b2c3d4e13", "ct_ts3gu7ko", "Does not eat coriander.", "Telegram groups", 60 * d, 0.97, "sample", false, null);
    item("edge:6c1f0a52-1b7e-4c11-9d1e-0a1b2c3d4e14", "ct_ts3gu7ko", "Reads one science fiction novel a month.", "Notes", 70 * d, 0.96, "match", false, null);
    item("edge:6c1f0a52-1b7e-4c11-9d1e-0a1b2c3d4e15", "ct_wb5tq2ny", "Uses a standing desk at the studio.", "Notes", 80 * d, 0.93, "match", false, null);
    item("episode:9a7b3c21-5d4e-4f60-8a1b-2c3d4e5f6a02", null, "Group chat about the neighbours' garden party on Saturday…", "Telegram groups", 1 * d, 0, "unsorted", false, null);
    item("edge:6c1f0a52-1b7e-4c11-9d1e-0a1b2c3d4e16", null, "Keeps the spare key with the downstairs neighbour.", "Telegram chats", 2 * d, 0, "unsorted", false, null);
    // the search finds these too; they wait for no review
    items.get("edge:6c1f0a52-1b7e-4c11-9d1e-0a1b2c3d4e14").put("queued", false);
    items.get("edge:6c1f0a52-1b7e-4c11-9d1e-0a1b2c3d4e15").put("queued", false);
  }

  private static void seedStatements () throws JSONException {
    statements.add(new JSONObject().put("id", "st_a1").put("text", "I work as a product designer at a small studio.").put("contours", new JSONArray().put("ct_wb5tq2ny")).put("updated", now() - 5 * 86400));
    statements.add(new JSONObject().put("id", "st_a2").put("text", "I don't eat coriander and I love slow jazz.").put("contours", new JSONArray().put("ct_ts3gu7ko")).put("updated", now() - 12 * 86400));
    statements.add(new JSONObject().put("id", "st_a3").put("text", "I'm usually away for a week in early June.").put("contours", new JSONArray().put("ct_tr6vp4jc").put("ct_fa2lk6xe")).put("updated", now() - 30 * 86400));
  }

  // ---------------------------------------------------------------- the routes

  /** The answer to [method] [path] (a JSON string or a SusException), or null for a route that is not ours. */
  public static synchronized Object answer (String method, String path, String body) {
    if (path == null || !(path.equals(Contours.PATH) || path.startsWith(Contours.PATH + "/") || path.startsWith(Contours.PATH + "?")
      || path.equals(Contours.STATEMENTS) || path.startsWith(Contours.STATEMENTS + "/"))) return null;
    if (!enabled) return new SusException(404, "Not found");
    try {
      return route(method, path, body == null || body.isEmpty() ? new JSONObject() : new JSONObject(body));
    } catch (JSONException e) {
      return error(400, "That could not be read.", null);
    }
  }

  private static Object route (String m, String path, JSONObject b) throws JSONException {
    String p = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
    String q = path.contains("?") ? path.substring(path.indexOf('?') + 1) : "";
    if (p.equals(Contours.STATEMENTS) || p.startsWith(Contours.STATEMENTS + "/")) return statementsRoute(m, p, b);
    if (p.equals(Contours.PATH)) {
      if ("GET".equals(m)) return page().toString();
      if ("POST".equals(m)) return create(b);
    }
    if (p.equals(Contours.PROPOSALS)) {
      if ("POST".equals(m)) {
        state = "proposing";
        proposingSince = System.currentTimeMillis();
        return page().toString();
      }
      return proposal().toString();
    }
    if (p.equals(Contours.FLOORS)) {
      if ("PUT".equals(m)) {
        JSONArray a = b.optJSONArray("floors");
        if (a != null) for (int i = 0; i < a.length(); i++) {
          JSONObject one = a.optJSONObject(i);
          JSONObject f = one != null ? floors.get(one.optString("source")) : null;
          if (f == null) return error(400, "There is no such source.", null);
          f.put("floor", one.optJSONArray("contours") != null ? one.optJSONArray("contours") : new JSONArray()).put("confirmed", true);
        }
        if ("floors".equals(state) && allConfirmed()) state = "labelling";
      }
      return floorsAnswer().toString();
    }
    if (p.equals(Contours.PREVIEW) && "POST".equals(m)) return preview(b).toString();
    if (p.equals(Contours.LABELS) && "POST".equals(m)) return labels(b).toString();
    if (p.equals(Contours.MERGE) && "POST".equals(m)) return merge(b);
    if (p.equals(Contours.SPLIT) && "POST".equals(m)) return split(b);
    String[] parts = p.substring(Contours.PATH.length() + 1).split("/");
    String id = parts[0];
    if (parts.length == 2 && "GET".equals(m) && (parts[1].equals("review") || parts[1].equals("search"))) {
      if (!id.equals(Contours.UNSORTED) && contour(id) == null) return error(404, "There is no such contour.", null);
      return queue(id, parts[1].equals("search") ? param(q, "q") : null).toString();
    }
    if (parts.length == 1) {
      JSONObject c = contour(id);
      if (c == null) return error(404, "There is no such contour.", null);
      int version = "DELETE".equals(m) ? Integer.parseInt(param(q, "version").isEmpty() ? "-1" : param(q, "version")) : b.optInt("version", -1);
      if (version != c.optInt("version")) return error(409, "This contour changed since you opened it.", c);
      if ("DELETE".equals(m)) {
        contours.remove(c);
        unsortAll(id);
        return page().toString();
      }
      if ("PATCH".equals(m)) {
        if (b.has("name")) {
          String bad = badName(b.optString("name"), id);
          if (bad != null) return error(400, bad, null);
          c.put("name", b.optString("name").trim());
        }
        if (b.has("description")) {
          c.put("description", b.optString("description").trim()).put("version", c.optInt("version") + 1);
          unsortAll(id);
        }
        if (b.has(Contours.NEVER_OUT)) c.put(Contours.NEVER_OUT, b.optBoolean(Contours.NEVER_OUT));
        if (b.has(Contours.QUOTABLE_OK)) c.put(Contours.QUOTABLE_OK, b.optBoolean(Contours.QUOTABLE_OK));
        return page().toString();
      }
    }
    return error(404, "Not found.", null);
  }

  private static Object create (JSONObject b) throws JSONException {
    JSONArray a = b.optJSONArray("contours");
    if (a == null || a.length() == 0) return error(400, "Add at least one contour.", null);
    List<String> names = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) {
      JSONObject x = a.optJSONObject(i);
      String n = x != null ? x.optString("name").trim() : "";
      String bad = badName(n, null);
      if (bad == null && names.contains(n.toLowerCase(Locale.ROOT))) bad = "Two contours can't have one name.";
      if (bad == null && x.optString("description").length() > 300) bad = "A description is at most 300 characters.";
      if (bad != null) return error(400, bad, null);
      names.add(n.toLowerCase(Locale.ROOT));
    }
    boolean firstRun = contours.isEmpty();
    for (int i = 0; i < a.length(); i++) {
      JSONObject x = a.getJSONObject(i);
      // the first save keeps the starter set's ids, so the demo's items land in them
      String id = firstRun && i < IDS.length ? IDS[i] : newId();
      contours.add(new JSONObject().put("id", id).put("name", x.optString("name").trim()).put("description", x.optString("description").trim())
        .put("version", 1).put("items", 0).put("queue", 0).put(Contours.NEVER_OUT, x.optBoolean(Contours.NEVER_OUT))
        .put(Contours.QUOTABLE_OK, x.optBoolean(Contours.QUOTABLE_OK)).put("shares", new JSONObject().put("floor", 0).put("model", 0).put("owner", 0)));
    }
    if ("proposal".equals(state) || "start".equals(state) || "proposing".equals(state)) {
      state = allConfirmed() ? "labelling" : "floors";
      if (items.isEmpty()) seedItems();
    }
    return page().toString();
  }

  private static String badName (String n, String except) {
    String t = n == null ? "" : n.trim();
    if (t.isEmpty()) return "A contour needs a name.";
    if (t.length() > 40) return "A name is at most 40 characters.";
    for (JSONObject c : contours) if (!c.optString("id").equals(except) && c.optString("name").equalsIgnoreCase(t)) return "Two contours can't have one name.";
    return null;
  }

  private static Object merge (JSONObject b) throws JSONException {
    JSONObject from = contour(b.optString("from")), into = contour(b.optString("into"));
    if (from == null || into == null || from == into) return error(400, "Pick two different contours.", null);
    JSONObject v = b.optJSONObject("versions");
    if (v == null || v.optInt(from.optString("id"), -1) != from.optInt("version")) return error(409, "This contour changed since you opened it.", from);
    if (v.optInt(into.optString("id"), -1) != into.optInt("version")) return error(409, "This contour changed since you opened it.", into);
    into.put(Contours.NEVER_OUT, from.optBoolean(Contours.NEVER_OUT) || into.optBoolean(Contours.NEVER_OUT))
      .put(Contours.QUOTABLE_OK, from.optBoolean(Contours.QUOTABLE_OK) && into.optBoolean(Contours.QUOTABLE_OK))
      .put("items", from.optLong("items") + into.optLong("items")).put("version", into.optInt("version") + 1);
    for (JSONObject it : items.values()) {
      JSONArray cs = it.optJSONArray("contours");
      for (int i = 0; i < cs.length(); i++) if (from.optString("id").equals(cs.getJSONObject(i).optString("id"))) cs.getJSONObject(i).put("id", into.optString("id"));
    }
    contours.remove(from);
    return page().toString();
  }

  private static Object split (JSONObject b) throws JSONException {
    JSONObject c = contour(b.optString("id"));
    if (c == null) return error(404, "There is no such contour.", null);
    if (b.optInt("version", -1) != c.optInt("version")) return error(409, "This contour changed since you opened it.", c);
    JSONArray into = b.optJSONArray("into");
    if (into == null || into.length() != 2) return error(400, "Split into two contours.", null);
    int at = contours.indexOf(c);
    contours.remove(c);
    for (int i = 0; i < 2; i++) {
      JSONObject x = into.getJSONObject(i);
      String bad = badName(x.optString("name"), null);
      if (bad != null) {
        contours.add(at, c);
        return error(400, bad, null);
      }
      contours.add(at + i, new JSONObject().put("id", newId()).put("name", x.optString("name").trim()).put("description", x.optString("description").trim())
        .put("version", 1).put("items", 0).put("queue", 0).put(Contours.NEVER_OUT, c.optBoolean(Contours.NEVER_OUT)).put(Contours.QUOTABLE_OK, false)
        .put("shares", new JSONObject().put("floor", 0).put("model", 0).put("owner", 0)));
    }
    unsortAll(c.optString("id"));
    return page().toString();
  }

  private static JSONObject preview (JSONObject b) throws JSONException {
    String op = b.optString("op");
    JSONObject c = contour(b.optString("id"));
    long n = "add".equals(op) ? total : c != null ? Math.max(40, c.optLong("items")) : 0;
    if ("merge".equals(op)) {
      JSONObject into = contour(b.optString("into"));
      if (into != null) n += into.optLong("items");
    }
    long minutes = Math.max(1, n / 90);
    double usd = Math.max(0.01, n * 0.00006);
    String cost = String.format(Locale.US, "%,d items will be checked again; about %d minutes, about $%.2f. Answers drawing on them pause until then.", n, minutes, usd);
    JSONArray narrows = new JSONArray();
    String confirm;
    switch (op) {
      case "merge": {
        JSONObject into = contour(b.optString("into"));
        confirm = "Merge";
        if (c != null && into != null) {
          if (c.optBoolean(Contours.NEVER_OUT) != into.optBoolean(Contours.NEVER_OUT)) narrows.put(into.optString("name") + " will never leave this server.");
          if (c.optBoolean(Contours.QUOTABLE_OK) != into.optBoolean(Contours.QUOTABLE_OK) || c.optBoolean(Contours.QUOTABLE_OK)) narrows.put("Facts marked May be quoted in " + c.optString("name") + " or " + into.optString("name") + " lose their mark.");
        }
        break;
      }
      case "split":
        confirm = "Split";
        narrows.put("The two new contours start without May be quoted.");
        break;
      case "delete":
        confirm = "Delete";
        narrows.put("Every item labelled " + (c != null ? c.optString("name") : "") + " is unsorted until it is sorted again, even with other labels.");
        break;
      case "add":
        confirm = "Add and sort again";
        break;
      default:
        confirm = "Change and sort again";
    }
    return new JSONObject().put("items", n).put("seconds", minutes * 60).put("usd", usd).put("text", cost).put("confirm", confirm).put("narrows", narrows);
  }

  private static JSONObject labels (JSONObject b) throws JSONException {
    JSONObject out = new JSONObject();
    int done = 0;
    JSONArray stale = new JSONArray(), refused = new JSONArray();
    JSONArray a = b.optJSONArray("items");
    if (a != null) for (int i = 0; i < a.length(); i++) {
      JSONObject one = a.getJSONObject(i);
      JSONObject it = items.get(one.optString("ref"));
      if (it == null || !it.optString("sha256").equals(one.optString("sha256"))) {
        stale.put(one.optString("ref"));
        continue;
      }
      String what = one.optString("do");
      if ("quote".equals(what) || "unquote".equals(what)) {
        if ("quote".equals(what) && it.optBoolean("names")) {
          refused.put(new JSONObject().put("ref", it.optString("ref")).put("why", "It names someone else, so it can't be quoted."));
          continue;
        }
        if ("quote".equals(what) && !allQuotable(it)) {
          refused.put(new JSONObject().put("ref", it.optString("ref")).put("why", "One of its contours doesn't allow quoting."));
          continue;
        }
        it.put("quoted", "quote".equals(what));
        done++;
        continue;
      }
      JSONArray cs = it.optJSONArray("contours");
      String to = one.optString("contour");
      if ("move".equals(what)) {
        cs = new JSONArray().put(new JSONObject().put("id", to).put("conf", 1).put("by", "owner"));
      } else if ("also".equals(what)) {
        cs.put(new JSONObject().put("id", to).put("conf", 1).put("by", "owner"));
      } else {
        for (int k = 0; k < cs.length(); k++) cs.getJSONObject(k).put("by", "owner").put("conf", 1);
      }
      it.put("contours", cs).put("queued", false);
      done++;
    }
    return out.put("done", done).put("stale", stale).put("refused", refused);
  }

  private static boolean allQuotable (JSONObject it) {
    JSONArray cs = it.optJSONArray("contours");
    if (cs == null || cs.length() == 0) return false;
    for (int k = 0; k < cs.length(); k++) {
      JSONObject c = contour(cs.optJSONObject(k).optString("id"));
      if (c == null || !c.optBoolean(Contours.QUOTABLE_OK)) return false;
    }
    return true;
  }

  private static Object statementsRoute (String m, String p, JSONObject b) throws JSONException {
    if (p.equals(Contours.STATEMENTS)) {
      if ("POST".equals(m)) {
        Object bad = badStatement(b.optString("text"), b.optJSONArray("contours"));
        if (bad != null) return bad;
        statements.add(new JSONObject().put("id", "st_n" + (++seq)).put("text", b.optString("text").trim()).put("contours", b.optJSONArray("contours")).put("updated", now()));
      }
      return statementsAnswer().toString();
    }
    String id = p.substring(Contours.STATEMENTS.length() + 1);
    JSONObject s = null;
    for (JSONObject x : statements) if (x.optString("id").equals(id)) s = x;
    if (s == null) return error(404, "There is no such statement.", null);
    if ("DELETE".equals(m)) {
      statements.remove(s);
      return statementsAnswer().toString();
    }
    if ("PATCH".equals(m)) {
      Object bad = badStatement(b.has("text") ? b.optString("text") : s.optString("text"), b.has("contours") ? b.optJSONArray("contours") : s.optJSONArray("contours"));
      if (bad != null) return bad;
      if (b.has("text")) s.put("text", b.optString("text").trim());
      if (b.has("contours")) s.put("contours", b.optJSONArray("contours"));
      s.put("updated", now());
    }
    return statementsAnswer().toString();
  }

  private static Object badStatement (String text, JSONArray cs) throws JSONException {
    String t = text == null ? "" : text.trim();
    if (t.isEmpty()) return error(400, "Write a sentence about yourself.", null);
    if (t.length() > 280) return error(400, "A statement is at most 280 characters.", null);
    if (cs == null || cs.length() == 0) return error(400, "Pick at least one contour.", null);
    for (String person : PEOPLE) {
      if (t.matches("(?s).*\\b" + java.util.regex.Pattern.quote(person) + "\\b.*")) {
        SusException e = new SusException(400, "It names someone else. Statements are about you only.");
        e.body = new JSONObject().put("error", "It names someone else. Statements are about you only.").put("code", Contours.NAMES_SOMEONE).toString();
        return e;
      }
    }
    return null;
  }

  // ---------------------------------------------------------------- the answers

  private static JSONObject page () throws JSONException {
    if ("proposing".equals(state) && System.currentTimeMillis() - proposingSince >= proposingMs) state = "proposal";
    if ("labelling".equals(state)) {
      labelled = Math.min(total, labelled + 37);
      if (labelled >= total) state = "ready";
    }
    JSONObject o = new JSONObject().put("state", state).put("title", "Contours")
      .put("text", "Your own labels for what Suslik knows about you. Nothing is shared with anyone yet: they decide what may ever leave later.");
    JSONObject banner = null;
    JSONObject estimate = null;
    JSONObject action = null;
    switch (state) {
      case "start":
        estimate = new JSONObject().put("items", total).put("seconds", 5400).put("usd", 1.2)
          .put("text", "Sorting your 12,480 items takes about an hour and a half and costs about $1.20.");
        action = new JSONObject().put("id", "propose").put("label", "Suggest my contours");
        break;
      case "proposing":
        banner = new JSONObject().put("text", "Suslik is reading a sample of your memory to suggest contours. This takes a minute or two.").put("tone", "info");
        break;
      case "proposal":
        banner = new JSONObject().put("text", "Your suggested contours are ready. Check them before anything is sorted.").put("tone", "info");
        action = new JSONObject().put("id", "proposal").put("label", "Check the suggestions");
        break;
      case "floors":
        banner = new JSONObject().put("text", "Nothing from a source is sorted until you confirm where its things come from.").put("tone", "warning");
        action = new JSONObject().put("id", "floors").put("label", "Confirm the sources");
        break;
      default:
        break;
    }
    o.put("banner", banner == null ? JSONObject.NULL : banner).put("estimate", estimate == null ? JSONObject.NULL : estimate)
      .put("action", action == null ? JSONObject.NULL : action);
    o.put("progress", new JSONObject().put("done", labelled).put("total", total)
      .put("text", String.format(Locale.US, "%,d of %,d items sorted", labelled, total)));
    JSONArray cs = new JSONArray();
    for (JSONObject c : contours) cs.put(contourJson(c));
    o.put("contours", cs);
    long unsortedQueue = 0;
    for (JSONObject it : items.values()) if (it.optJSONArray("contours").length() == 0 && it.optBoolean("queued")) unsortedQueue++;
    long unsorted = total - labelled + unsortedQueue;
    o.put("unsorted", new JSONObject().put("items", unsorted).put("queue", unsortedQueue).put("name", "Not sorted yet")
      .put("line", String.format(Locale.US, "%,d items · %d to check", unsorted, unsortedQueue)));
    JSONArray links = new JSONArray();
    if (!contours.isEmpty()) {
      links.put(new JSONObject().put("id", "statements").put("title", "Things people may know about me").put("line", statements.size() + " sentences in your own words"));
      int open = 0;
      for (JSONObject f : floors.values()) if (!f.optBoolean("confirmed")) open++;
      links.put(new JSONObject().put("id", "floors").put("title", "Where things come from")
        .put("line", open == 0 ? floors.size() + " sources, all confirmed" : open + " of " + floors.size() + " sources not confirmed"));
      links.put(new JSONObject().put("id", "quote").put("title", "Find items to quote").put("line", "Facts others may see word for word, once you allow it"));
    }
    o.put("links", links);
    // nothing sorted yet before he saves his contours: no cost line
    o.put("cost", contours.isEmpty() ? JSONObject.NULL : new JSONObject().put("usd", 0.42).put("text", "Sorting has cost about $0.42 so far"));
    o.put("words", words()).put("updated", now());
    return o;
  }

  private static JSONObject contourJson (JSONObject c) throws JSONException {
    long queue = 0, n = c.optLong("items");
    for (JSONObject it : items.values()) if (it.optBoolean("queued") && has(it, c.optString("id"))) queue++;
    boolean never = c.optBoolean(Contours.NEVER_OUT), quotable = c.optBoolean(Contours.QUOTABLE_OK);
    JSONArray badges = new JSONArray();
    if (never) badges.put("Never leaves");
    if (quotable) badges.put("May be quoted");
    JSONArray flags = new JSONArray()
      .put(new JSONObject().put("id", Contours.NEVER_OUT).put("label", "Never leaves").put("on", never).put("help", "Nothing labelled with it ever leaves this server, whoever asks."))
      .put(new JSONObject().put("id", Contours.QUOTABLE_OK).put("label", "May be quoted").put("on", quotable).put("help", "You may mark its facts so they can be quoted word for word."));
    JSONObject o = new JSONObject().put("id", c.optString("id")).put("name", c.optString("name")).put("description", c.optString("description"))
      .put("version", c.optInt("version")).put("items", n).put("queue", queue).put("shares", c.optJSONObject("shares"))
      .put("line", String.format(Locale.US, "%,d items · %d to check", n, queue)).put("flags", flags).put("badges", badges);
    // a part the parts job made: the kind its naming call gave it (suslik src/contours.js contourView)
    return c.has("kind") ? o.put("kind", c.getString("kind")) : o;
  }

  /** The parts Suslik found by itself (suslik graph-tools/contour_parts.py): {id, name, description, kind}, invented. */
  public static final String[][] FOUND = {
    {"ct_tennisq2xab", "Tennis", "Matches, practice and the club.", "interests"},
    {"ct_budgetsr4kc", "Company budgets", "Plans and approvals of spending.", "work"},
    {"ct_cookingm7pd", "Cooking", "Recipes, dinners and the kitchen.", "interests"},
    {"ct_launchesv3e", "Product launches", "Releases, deadlines and the launch team.", "work"},
    {"ct_kidsschoolf", "Children's school", "Lessons, teachers and school events.", "personal_life"},
  };

  /** The demo's Memory with the parts Suslik found added (the circles capture of its one Confirm), or without them. */
  public static synchronized void found (boolean on) {
    try {
      for (String[] f : FOUND) {
        contours.removeIf(c -> c.optString("id").equals(f[0]));
        if (on) contours.add(new JSONObject().put("id", f[0]).put("name", f[1]).put("description", f[2]).put("version", 1)
          .put("items", 400 + 37L * f[1].length()).put("queue", 0).put("never_out", false).put("quotable_ok", false).put("kind", f[3])
          .put("shares", new JSONObject().put("floor", 0).put("model", 1).put("owner", 0)));
      }
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  private static JSONObject proposal () throws JSONException {
    page(); // moves "proposing" on in time
    String s = "proposing".equals(state) ? "working" : "start".equals(state) ? "none" : "ready";
    JSONObject o = new JSONObject().put("state", s).put("title", "Suggested contours")
      .put("text", "Suslik read a few hundred of your items and suggests these. Rename, delete or add before anything is sorted; nothing is shared.")
      .put("error", JSONObject.NULL);
    JSONArray cs = new JSONArray();
    if ("ready".equals(s)) {
      String[][] reasons = {
        {"Health details are among the most private things people keep.", "Health facts are rarely safe to quote."},
        {"Money details can be misused.", "Amounts and accounts should not be quoted."},
        {"Home is private but often shared with family.", "Family news is about other people too."},
        {"Work details are often shared with colleagues anyway.", "Many work facts are fine to quote, such as your role."},
        {"Where you will be and when is sensitive.", "Dates and places should not be quoted."},
        {"Tastes are rarely sensitive.", "Likes and dislikes are usually fine to quote."},
      };
      for (int i = 0; i < STARTER.length; i++) {
        cs.put(new JSONObject().put("key", "p" + (i + 1)).put("name", STARTER[i][0]).put("description", STARTER[i][1])
          .put(Contours.NEVER_OUT, new JSONObject().put("on", "1".equals(STARTER[i][2])).put("reason", reasons[i][0]))
          .put(Contours.QUOTABLE_OK, new JSONObject().put("on", "1".equals(STARTER[i][3])).put("reason", reasons[i][1])));
      }
    }
    return o.put("contours", cs).put("words", words()).put("made", "ready".equals(s) ? now() - 120 : JSONObject.NULL);
  }

  private static JSONObject floorsAnswer () throws JSONException {
    JSONArray ss = new JSONArray();
    for (JSONObject f : floors.values()) {
      boolean ok = f.optBoolean("confirmed");
      JSONObject x = new JSONObject(f.toString());
      x.put("line", String.format(Locale.US, "%,d items · %s", f.optLong("items"), ok ? "confirmed" : "not confirmed"));
      if (ok) x.put("reason", JSONObject.NULL);
      ss.put(x);
    }
    return new JSONObject().put("title", "Where things come from")
      .put("text", "Every item from a source carries its floor, whatever else it is labelled. Nothing others write is sorted until you confirm its floor; a floor may be empty.")
      .put("words", words()).put("sources", ss).put("contours", named());
  }

  private static JSONObject queue (String id, String q) throws JSONException {
    boolean unsorted = Contours.UNSORTED.equals(id);
    JSONObject c = unsorted ? null : contour(id);
    JSONArray out = new JSONArray();
    for (JSONObject it : items.values()) {
      if (q == null && !it.optBoolean("queued")) continue;
      boolean in = unsorted ? it.optJSONArray("contours").length() == 0 : has(it, id);
      if (!in) continue;
      if (q != null && (!it.optString("kind").equals("edge") || !it.optString("text").toLowerCase(Locale.ROOT).contains(q.toLowerCase(Locale.ROOT)))) continue;
      out.put(itemJson(it, q != null ? "match" : it.optString("why")));
    }
    String name = unsorted ? "Not sorted yet" : c.optString("name");
    String title = q != null ? "Find items to quote" : name;
    String text = q != null ? "Facts in " + name + " that match. Mark the ones others may quote word for word."
      : unsorted ? "Items no contour holds yet. Say where each belongs." : "Items Suslik was unsure about, and a few it was sure of. Say if each is right.";
    String empty = q != null ? "No facts in " + name + " match." : "Nothing to check here.";
    return new JSONObject().put("contour", new JSONObject().put("id", id).put("name", name).put(Contours.QUOTABLE_OK, c != null && c.optBoolean(Contours.QUOTABLE_OK)))
      .put("title", title).put("text", text).put("empty", empty).put("items", out).put("more", false).put("words", words());
  }

  private static JSONObject itemJson (JSONObject it, String why) throws JSONException {
    JSONArray cs = new JSONArray();
    JSONArray src = it.optJSONArray("contours");
    for (int i = 0; i < src.length(); i++) {
      JSONObject x = src.getJSONObject(i);
      JSONObject c = contour(x.optString("id"));
      if (c != null) cs.put(new JSONObject(x.toString()).put("name", c.optString("name")));
    }
    JSONArray notes = new JSONArray();
    if (it.optBoolean("names")) notes.put("Names someone else");
    if (it.optString("text").matches(".*\\b(\\d{1,2} [A-Z][a-z]+|week of|Tuesday)\\b.*")) notes.put("States an exact time, place or routine");
    String whyText;
    switch (why) {
      case "unsure": whyText = "Suslik wasn't sure where this belongs."; break;
      case "sample": whyText = "Suslik was sure; a few sure ones are checked too."; break;
      case "unsorted": whyText = "Not sorted yet."; break;
      default: whyText = "Matches your search."; break;
    }
    Object quote = JSONObject.NULL;
    if ("edge".equals(it.optString("kind"))) {
      boolean can = !it.optBoolean("names") && allQuotable(it);
      String no = it.optBoolean("names") ? "It names someone else, so it can't be quoted." : can ? null : "One of its contours doesn't allow quoting.";
      quote = new JSONObject().put("on", it.optBoolean("quoted")).put("can", can).put("why", no == null ? JSONObject.NULL : no);
    }
    return new JSONObject().put("ref", it.optString("ref")).put("kind", it.optString("kind")).put("sha256", it.optString("sha256"))
      .put("text", it.optString("text")).put("source", it.optString("source")).put("at", it.optLong("at")).put("contours", cs)
      .put("why", why).put("whyText", whyText).put("notes", notes).put("quote", quote);
  }

  private static JSONObject statementsAnswer () throws JSONException {
    JSONArray ss = new JSONArray();
    for (JSONObject s : statements) {
      StringBuilder line = new StringBuilder();
      JSONArray cs = s.optJSONArray("contours");
      for (JSONObject c : contours) {
        for (int i = 0; i < cs.length(); i++) if (cs.optString(i).equals(c.optString("id"))) line.append(line.length() > 0 ? ", " : "").append(c.optString("name"));
      }
      ss.put(new JSONObject(s.toString()).put("line", line.toString()));
    }
    return new JSONObject().put("title", "Things people may know about me")
      .put("text", "Short sentences in your own words, about you only. Each belongs to a contour; nothing is shared yet.")
      .put("empty", "Nothing written yet. Add a sentence people may know about you.")
      .put("words", words()).put("contours", named()).put("statements", ss);
  }

  static JSONObject words () throws JSONException {
    return new JSONObject().put("save", "Save").put("cancel", "Cancel").put("rename", "Rename").put("merge", "Merge into…")
      .put("split", "Split in two").put("delete", "Delete").put("right", "Right").put("moveTo", "Move to…").put("also", "Also…")
      .put("quote", "May be quoted").put("unquote", "Not quoted").put("whoMayKnow", "Who may be told").put("addContour", "Add a contour").put("name", "Name")
      .put("description", "Description").put("needsServer", "This needs your server online.").put("review", "Check items")
      .put("search", "Search facts").put("neverOut", "Never leaves").put("quotableOk", "May be quoted")
      .put("addStatement", "Add a sentence").put("edit", "Edit").put("contours", "Contours")
      .put("byFloor", "Labelled by where it comes from").put("byModel", "Labelled by Suslik").put("byOwner", "Labelled by you");
  }

  // ---------------------------------------------------------------- helpers

  private static JSONArray named () throws JSONException {
    JSONArray a = new JSONArray();
    for (JSONObject c : contours) a.put(new JSONObject().put("id", c.optString("id")).put("name", c.optString("name")));
    return a;
  }

  private static boolean allConfirmed () {
    for (JSONObject f : floors.values()) if (!f.optBoolean("confirmed")) return false;
    return true;
  }

  private static JSONObject contour (String id) {
    for (JSONObject c : contours) if (c.optString("id").equals(id)) return c;
    return null;
  }

  private static boolean has (JSONObject it, String id) {
    JSONArray cs = it.optJSONArray("contours");
    for (int i = 0; i < cs.length(); i++) if (id.equals(cs.optJSONObject(i).optString("id"))) return true;
    return false;
  }

  /** Delete or a new description: every item that carried [id] is unsorted until it is sorted again. */
  private static void unsortAll (String id) throws JSONException {
    for (JSONObject it : items.values()) {
      if (!has(it, id)) continue;
      it.put("contours", new JSONArray()).put("queued", true).put("why", "unsorted");
    }
  }

  private static SusException error (int code, String message, JSONObject contour) {
    SusException e = new SusException(code, message);
    try {
      JSONObject b = new JSONObject().put("error", message);
      if (contour != null) b.put("contour", contourJson(contour));
      e.body = b.toString();
    } catch (JSONException ignored) { }
    return e;
  }

  private static String newId () {
    String a = "abcdefghijklmnopqrstuvwxyz234567";
    StringBuilder b = new StringBuilder("ct_");
    long x = 0x5DEECE66DL * (++seq + contours.size() * 31L) + System.nanoTime();
    for (int i = 0; i < 8; i++) {
      b.append(a.charAt((int) ((x >>> (i * 5)) & 31)));
    }
    return b.toString();
  }

  private static String param (String query, String key) {
    for (String kv : query.split("&")) {
      int eq = kv.indexOf('=');
      if (eq > 0 && kv.substring(0, eq).equals(key)) {
        try {
          return java.net.URLDecoder.decode(kv.substring(eq + 1), "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
          return kv.substring(eq + 1);
        }
      }
    }
    return "";
  }

  private static long now () {
    return System.currentTimeMillis() / 1000L;
  }

  static String sha (String text) {
    try {
      byte[] h = java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
      StringBuilder b = new StringBuilder();
      for (byte x : h) b.append(String.format("%02x", x));
      return b.toString();
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  // last: every list and table above is made by now
  static {
    reset("ready");
  }
}
