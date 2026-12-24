/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The demo's Memory sources (FakeBackend; suslik docs/API.md "Memory sources", src/sources.js): every source's setup as
 * the server shapes it, from a neutral copy of a real answer (resources/demo/memory-sources.json, its days moved to
 * today) joined with the demo's data health (DemoGraphs: label, status, episodes, dates), so the Data health rows and
 * the pages agree. PUT changes only what a source offers (anything else 400); the actions are queued, run 2 s later and
 * are done 6 s after they were asked, as the host does at its next minute; removing takes its episodes out. The
 * connectors' sources (cx-oura from the catalog, memory on; cx-my-weather, his own, once approved, memory off) are
 * invented like the rest.
 */
public final class DemoMemorySources {
  private DemoMemorySources () { }

  /** The day the copy was written: its days move by today's distance from it. */
  private static final LocalDate WRITTEN = LocalDate.of(2026, 11, 26);
  private static final Pattern DAY = Pattern.compile("\\b(20\\d\\d-\\d\\d-\\d\\d)\\b");
  private static final Pattern AT = Pattern.compile("(\"(?:at|updated)\"\\s*:\\s*)(\\d{9,11})");
  private static final long RUNS_AFTER = 2, DONE_AFTER = 6;

  private static JSONObject base;
  /** Per source: memory, since, priority, backup. */
  private static final Map<String, JSONObject> settings = new HashMap<>();
  /** Per source, per action: {id, state, message, at, namespaces?}, the state as asked (it moves on by time). */
  private static final Map<String, Map<String, JSONObject>> results = new HashMap<>();
  private static final Set<String> removed = new HashSet<>();
  private static final Set<String> removedNamespaces = new HashSet<>();
  /** Per source: episodes a demo Feed now put into memory (Garmin's first daily summaries). */
  private static final Map<String, Long> fedNow = new HashMap<>();
  /** What a demo Feed now of each source adds; the others find nothing new. */
  private static final Map<String, Long> FEED_ADDS = java.util.Collections.singletonMap("garmin", 3L);
  private static int nextId = 1;
  /** The server out of reach (the captures of the page offline): every request fails as a lost network does. */
  private static volatile boolean offline;

  public static void setOffline (boolean off) {
    offline = off;
  }

  /** The demo's start (the captures' reset). */
  public static synchronized void reset () {
    offline = false;
    settings.clear();
    results.clear();
    removed.clear();
    removedNamespaces.clear();
    fedNow.clear();
  }

  /** GET / PUT / POST under {@link MemorySources#PATH}: a String answer, a {@link SusException}, or null for another path. */
  public static synchronized Object answer (String method, String path, String body) {
    if (path == null || !(path.equals(MemorySources.PATH) || path.startsWith(MemorySources.PATH + "/"))) return null;
    if (offline) return new SusException(0, "Network error: Failed to connect");
    try {
      return route(method, path, body, System.currentTimeMillis() / 1000);
    } catch (JSONException e) {
      return new SusException(400, "Not JSON");
    }
  }

  static Object route (String method, String path, String body, long now) throws JSONException {
    String rest = path.substring(MemorySources.PATH.length());
    if (rest.isEmpty()) {
      if (!"GET".equals(method)) return new SusException(404, "Not found");
      JSONObject out = new JSONObject().put("sources", list(now)).put("updated", now - 40).put("generatedAt", DemoGraphs.day(0) + "T05:33:06Z");
      return out.toString();
    }
    String[] parts = rest.substring(1).split("/");
    String id = parts[0];
    JSONObject spec = shown(id) ? spec(id) : null;
    if (spec == null) return new SusException(404, "No such source");
    if (parts.length == 1) {
      if ("GET".equals(method)) return shape(id, now).toString();
      if ("PUT".equals(method)) {
        SusException bad = update(id, spec, body == null ? new JSONObject() : new JSONObject(body), now);
        return bad != null ? bad : shape(id, now).toString();
      }
      return new SusException(404, "Not found");
    }
    if (parts.length != 2 || !"POST".equals(method)) return new SusException(404, "Not found");
    String action = parts[1];
    Object asked = act(id, spec, action, body == null || body.isEmpty() ? new JSONObject() : new JSONObject(body), now);
    if (asked instanceof SusException) return asked;
    return new JSONObject().put("request", new JSONObject().put("id", asked).put("state", "queued")).put("source", shape(id, now)).toString();
  }

  // ---------------------------------------------------------------- the copy

  private static JSONObject base () throws JSONException {
    if (base == null) base = new JSONObject(moved(read("/demo/memory-sources.json", "{\"sources\":[]}"), today.get()));
    return base;
  }

  /** Today (UTC), whose date the copy's days are moved to; a test sets its own. */
  private static java.util.function.Supplier<LocalDate> today = () -> LocalDate.now(ZoneOffset.UTC);

  /** Moves the copy's days to [day] (null: the real today). Tests that spell a date out use it, so the clock's day never matters. */
  public static synchronized void setToday (LocalDate day) {
    today = day == null ? () -> LocalDate.now(ZoneOffset.UTC) : () -> day;
    base = null;
  }

  /** A demo answer kept as a resource; [missing] when it is not there. */
  static String read (String resource, String missing) {
    try (InputStream in = DemoMemorySources.class.getResourceAsStream(resource)) {
      if (in == null) return missing;
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
      return out.toString(StandardCharsets.UTF_8.name());
    } catch (IOException e) {
      return missing;
    }
  }

  /** The copy with its days and times moved to [today]. */
  static String moved (String json, LocalDate today) {
    long days = ChronoUnit.DAYS.between(WRITTEN, today);
    Matcher d = DAY.matcher(json);
    StringBuffer sb = new StringBuffer();
    while (d.find()) d.appendReplacement(sb, LocalDate.parse(d.group(1)).plusDays(days).toString());
    d.appendTail(sb);
    Matcher t = AT.matcher(sb.toString());
    StringBuffer out = new StringBuffer();
    while (t.find()) t.appendReplacement(out, Matcher.quoteReplacement(t.group(1) + (Long.parseLong(t.group(2)) + days * 86_400)));
    t.appendTail(out);
    return out.toString();
  }

  private static JSONObject spec (String id) throws JSONException {
    JSONArray a = base().optJSONArray("sources");
    if (a != null) for (int i = 0; i < a.length(); i++) if (id.equals(a.getJSONObject(i).optString("id"))) return a.getJSONObject(i);
    return null;
  }

  private static boolean feeds (JSONObject spec) {
    JSONObject m = spec.optJSONObject("memory");
    return m != null && !m.isNull("on");
  }

  private static JSONObject set (String id) {
    JSONObject s = settings.get(id);
    if (s == null) {
      s = new JSONObject();
      settings.put(id, s);
    }
    return s;
  }

  // ---------------------------------------------------------------- shape (src/sources.js Sources.shape)

  private static JSONArray list (long now) throws JSONException {
    JSONArray out = new JSONArray();
    JSONArray a = base().optJSONArray("sources");
    if (a != null) for (int i = 0; i < a.length(); i++) {
      String id = a.getJSONObject(i).getString("id");
      if (shown(id)) out.put(shape(id, now));
    }
    return out;
  }

  /**
   * A connector's source (cx-<id>) is there while its connector is: the catalog's (cx-oura) always, his own
   * (cx-my-weather) once its proposal was approved in the demo's Connections.
   */
  private static boolean shown (String id) {
    return !id.startsWith("cx-my-") || DemoConnect.installed(id.substring(3));
  }

  /** A connector's memory opt-in for DemoConnect (`memory` in GET /api/v1/connect): {on, episodes}; null when it has none. */
  public static synchronized JSONObject memoryOf (String id) {
    try {
      if (spec(id) == null || !shown(id)) return null;
      JSONObject s = shape(id, System.currentTimeMillis() / 1000);
      JSONObject m = s.optJSONObject("memory");
      return new JSONObject().put("on", m != null && m.optBoolean("on", false)).put("episodes", s.optLong("episodes", 0));
    } catch (JSONException e) {
      return null;
    }
  }

  private static JSONObject health () {
    try {
      return new JSONObject(DemoGraphs.answer("GET", Graphs.HEALTH_PATH));
    } catch (JSONException | NullPointerException e) {
      return new JSONObject();
    }
  }

  private static JSONObject find (JSONArray a, String id) {
    if (a != null) for (int i = 0; i < a.length(); i++) {
      JSONObject x = a.optJSONObject(i);
      if (x != null && id.equals(x.optString("id"))) return x;
    }
    return null;
  }

  static JSONObject shape (String id, long now) throws JSONException {
    JSONObject spec = spec(id);
    JSONObject out = new JSONObject(spec.toString());
    JSONObject h = health();
    JSONObject cat = find(h.optJSONArray("catalog"), id);
    JSONObject other = find(h.optJSONArray("sources"), "other");
    JSONObject set = set(id);
    JSONObject res = new JSONObject();
    for (String a : MemorySources.ACTIONS) res.put(a, result(id, a, now));
    JSONObject rm = res.optJSONObject(MemorySources.REMOVE);
    boolean removing = rm != null && ("queued".equals(rm.optString("state")) || "running".equals(rm.optString("state")));
    String status = cat != null ? cat.optString("status", "ok") : spec.optString("status");
    long episodes = "other".equals(id) ? (other == null ? spec.optLong("episodes") : other.optLong("episodes")) : cat != null ? cat.optLong("episodes") : spec.optLong("episodes");
    if (cat != null) {
      out.put("label", cat.optString("label", spec.optString("label")));
      // the server's how is a sentence (graphs_api.py); the demo's health writes it without its full stop
      String how = cat.optString("how", spec.optString("how"));
      out.put("how", how.isEmpty() || how.endsWith(".") ? how : how + ".");
      out.put("oldest", cat.optString("oldest", ""));
      out.put("newest", cat.optString("newest", ""));
    }
    JSONArray ns = new JSONArray();
    JSONArray specNs = spec.optJSONArray("namespaces");
    if (specNs != null) for (int i = 0; i < specNs.length(); i++) {
      JSONObject n = specNs.getJSONObject(i);
      if (removedNamespaces.contains(n.optString("ns"))) episodes -= n.optLong("episodes");
      else ns.put(n);
    }
    out.put("namespaces", ns);
    Long added = fedNow.get(id);
    if (added != null && !removed.contains(id)) {
      episodes += added;
      if (out.optString("newest").isEmpty()) out.put("oldest", DemoGraphs.day(added.intValue())).put("newest", DemoGraphs.day(1));
    }
    if (removed.contains(id)) {
      episodes = 0;
      out.put("oldest", "").put("newest", "");
    }
    out.put("episodes", Math.max(0, episodes));
    out.put("actions", res);
    JSONObject m = out.optJSONObject("memory");
    if (m != null) {
      boolean feed = feeds(spec);
      // A connector's memory starts off (nothing imports until he turns it on); the others as the copy says.
      boolean on = set.optBoolean("memory", !feed || spec.getJSONObject("memory").optBoolean("on", true));
      if (feed) m.put("on", on);
      if (m.optBoolean("sinceOffered")) m.put("since", set.has("since") ? set.get("since") : JSONObject.NULL);
      if (!m.isNull("priority")) m.put("priority", set.optString("priority", "normal"));
      m.put("canFeedNow", feed && on && !removing);
      m.put("canRemove", "other".equals(id) ? ns.length() > 0 : episodes > 0 && !removing);
      JSONObject fed = res.optJSONObject(MemorySources.FEED_NOW);
      if (fed != null && "done".equals(fed.optString("state"))) m.put("lastRun", new JSONObject().put("at", fed.optLong("at")).put("ok", true).put("running", false).put("message", ""));
      if (fed != null && "running".equals(fed.optString("state")) && m.optJSONObject("lastRun") != null) m.optJSONObject("lastRun").put("running", true);
      if (feed && !on) status = "off";
      // on, and nothing in memory yet: "Not in memory yet" and why (src/sources.js), never a silent 0
      else if (feed && episodes == 0 && !"other".equals(id)) status = "waiting";
      else if ("waiting".equals(status)) status = "ok";
    }
    JSONObject b = out.optJSONObject("backup");
    if (b != null) {
      boolean on = set.optBoolean("backup", true);
      b.put("on", on).put("canRunNow", on);
      if ("gmail".equals(id) && b.has("accounts")) {
        JSONArray choices = new JSONArray();
        JSONArray emails = b.getJSONArray("accounts");
        for (int i = 0; i < emails.length(); i++) {
          String label = i == 0 ? "personal" : "work";
          choices.put(new JSONObject().put("label", label).put("email", emails.getString(i))
            .put("enabled", set.optBoolean("backupAccount:" + label, true)));
        }
        b.put("accountChoices", choices);
      }
      JSONObject ran = res.optJSONObject(MemorySources.BACKUP_NOW);
      if (ran != null && "done".equals(ran.optString("state"))) {
        b.put("lastRun", new JSONObject().put("at", ran.optLong("at")).put("ok", true).put("running", false).put("message", ""));
      }
      if (ran != null && "running".equals(ran.optString("state")) && b.optJSONObject("lastRun") != null) b.optJSONObject("lastRun").put("running", true);
    }
    out.put("status", status);
    out.put("behind", "stale".equals(status) ? behind(out, spec) : "waiting".equals(status) ? notYet(out, spec) : JSONObject.NULL);
    out.put("state", state(id, out, status));
    times(out.getJSONObject("state"), out, now);
    return out;
  }

  /** What one counted thing of a source is (src/sources.js unitOf). */
  static String unit (String id) {
    switch (id) {
      case "telegram": case "whatsapp": return "conversation";
      case "gmail": return "thread";
      case "meetings": return "meeting";
      case "location": case "garmin": return "day";
      case "notes": return "note";
      default: return id.startsWith("cx-") ? "day" : "item";
    }
  }

  /** Its one state (src/sources.js stateOf), from the shaped source: what every screen reads. */
  /**
   * Its state's times, as the server sends them: the data's newest and oldest day, its last run (with a plain reason),
   * and its schedule as epochs (an interval, or its next run times; the demo's "daily at 13:00" is the server's clock,
   * here UTC), so the phone shows them in its own zone.
   */
  static void times (JSONObject st, JSONObject s, long now) throws JSONException {
    st.put("newest", noon(s.optString("newest"))).put("oldest", noon(s.optString("oldest"))).put("checkedAt", now);
    JSONObject m = s.optJSONObject("memory");
    JSONObject last = m == null ? null : m.optJSONObject("lastRun");
    st.put("lastRun", last == null ? JSONObject.NULL : new JSONObject().put("at", last.optLong("at")).put("ok", last.optBoolean("ok", true)).put("reason", JSONObject.NULL));
    String text = m == null ? "" : m.optString("schedule");
    // the host's plan of a job whose cron the server words only as "on a schedule" (Notes: seven runs a day): its clock
    // times in the server's zone (here UTC), sent as their next runs over the coming day, as the server sends them
    JSONObject plan = m == null ? null : (JSONObject) m.remove("plan");
    JSONArray clock = plan == null ? null : plan.optJSONArray("daily");
    Matcher every = Pattern.compile("every (\\d+) (minutes|hours)").matcher(text);
    Matcher daily = Pattern.compile("daily at (\\d{1,2}):(\\d{2})").matcher(text);
    if (clock != null && clock.length() > 0) {
      JSONArray at = new JSONArray();
      long next = Long.MAX_VALUE, latest = 0;
      for (int i = 0; i < clock.length(); i++) {
        String[] hm = clock.getString(i).split(":");
        long t = now - now % 86400 + Integer.parseInt(hm[0]) * 3600L + Integer.parseInt(hm[1]) * 60L;
        if (t <= now) t += 86400;
        at.put(t);
        next = Math.min(next, t);
        latest = Math.max(latest, t - 86400);
      }
      st.put("schedule", new JSONObject().put("daily", at)).put("nextRun", next);
      // its last run is its latest planned one (a minute after it starts), or a later Feed now: never a run long gone
      // beside "7 times a day"
      if (last != null) {
        // the copy's day is moved to today, its time of day kept: just after midnight that is still to come, so it is
        // the day before's
        long given = last.optLong("at");
        while (given > now) given -= 86400;
        long ran = Math.max(given, latest + 60);
        last.put("at", ran);
        st.getJSONObject("lastRun").put("at", ran);
      }
    } else if (every.find()) {
      long secs = Long.parseLong(every.group(1)) * ("hours".equals(every.group(2)) ? 3600 : 60);
      st.put("schedule", new JSONObject().put("every", secs)).put("nextRun", (last == null ? now : Math.max(now, last.optLong("at") + secs)));
    } else if (daily.find()) {
      long at = now - now % 86400 + Integer.parseInt(daily.group(1)) * 3600L + Integer.parseInt(daily.group(2)) * 60L;
      if (at <= now) at += 86400;
      st.put("schedule", new JSONObject().put("daily", new JSONArray().put(at))).put("nextRun", at);
    } else st.put("schedule", JSONObject.NULL).put("nextRun", JSONObject.NULL);
    // the backup's schedule as epochs too (backup.plan, as the server is asked to send it)
    JSONObject b = s.optJSONObject("backup");
    Matcher bd = Pattern.compile("daily at (\\d{1,2}):(\\d{2})").matcher(b == null ? "" : b.optString("schedule"));
    Matcher be = Pattern.compile("every (\\d+) (minutes|hours)").matcher(b == null ? "" : b.optString("schedule"));
    if (b != null && bd.find()) {
      long at = now - now % 86400 + Integer.parseInt(bd.group(1)) * 3600L + Integer.parseInt(bd.group(2)) * 60L;
      b.put("plan", new JSONObject().put("daily", new JSONArray().put(at <= now ? at + 86400 : at)));
    } else if (b != null && be.find()) {
      b.put("plan", new JSONObject().put("every", Long.parseLong(be.group(1)) * ("hours".equals(be.group(2)) ? 3600 : 60)));
    }
  }

  /** A day as noon UTC: the same calendar day in every zone a phone may be in. */
  private static Object noon (String ymd) {
    if (ymd == null || ymd.isEmpty()) return JSONObject.NULL;
    try {
      return LocalDate.parse(ymd).atStartOfDay(ZoneOffset.UTC).toEpochSecond() + 12 * 3600;
    } catch (java.time.format.DateTimeParseException e) {
      return JSONObject.NULL;
    }
  }

  private static JSONObject state (String id, JSONObject s, String status) throws JSONException {
    JSONObject m = s.optJSONObject("memory");
    JSONObject acts = s.optJSONObject("actions");
    JSONObject fed = acts == null ? null : acts.optJSONObject(MemorySources.FEED_NOW);
    String fedState = fed == null ? "" : fed.optString("state");
    boolean switchable = m != null && !m.isNull("on");
    long count = s.optLong("episodes");
    JSONObject out = new JSONObject().put("on", switchable ? (Object) m.optBoolean("on") : JSONObject.NULL)
      .put("count", count).put("unit", unit(id)).put("why", JSONObject.NULL).put("fix", JSONObject.NULL)
      .put("runningSince", JSONObject.NULL);
    JSONObject behind = s.optJSONObject("behind");
    String feed;
    // the catalog's manual with no job feeding it: imported by hand once; memory from no source is added as it is written.
    // A source a job feeds (Notes, every few hours) is never "manual" to the page, whatever the catalog says (src/sources.js).
    if ("other".equals(id)) feed = "on_save";
    else if ("manual".equals(status) && !switchable) feed = "upload";
    else if (m == null) feed = "direct";
    else if (switchable && !m.optBoolean("on")) feed = "off";
    else if ("running".equals(fedState)) {
      feed = "running";
      out.put("runningSince", fed.optLong("since", fed.optLong("at")));
    } else if (count == 0) feed = "waiting";
    else if ("stale".equals(status)) feed = "behind";
    // history still being read in (the import's backlog): not current; feeding while it imports, behind while it waits
    else if (count < DemoMemoryImport.backlogTotal(id)) {
      boolean moving = "importing".equals(DemoMemoryImport.state());
      feed = moving ? "running" : "behind";
      if (moving) out.put("runningSince", System.currentTimeMillis() / 1000 - 1800);
      else out.put("why", "The import is paused, so the rest of its history is not in memory yet.");
    }
    else feed = "current";
    out.put("feed", feed);
    if (("waiting".equals(feed) || "behind".equals(feed)) && behind != null) {
      out.put("why", behind.optString("text")).put("fix", behind.opt("fix") == null ? JSONObject.NULL : behind.get("fix"));
    } else if ("waiting".equals(feed)) {
      out.put("why", "queued".equals(fedState) ? "Nothing is in memory yet: the feed you asked for starts within a minute." : "Nothing is in memory yet: its first run has not happened.");
    }
    return out;
  }

  /** Why it is behind: the copy's reason when it has one, else the backup found nothing new (and Back up now). */
  private static Object behind (JSONObject s, JSONObject spec) throws JSONException {
    JSONObject m = s.optJSONObject("memory");
    JSONObject b = s.optJSONObject("backup");
    if (m != null && !m.isNull("on") && !m.optBoolean("on")) {
      return new JSONObject().put("reason", "memory-off").put("text", "Feeding into memory is off, so nothing new goes in.")
        .put("fix", new JSONObject().put("action", "memory-on").put("label", "Turn on"));
    }
    String word = b == null ? "backup" : b.optString("word", "backup");
    if (b != null && !b.optBoolean("on")) {
      return new JSONObject().put("reason", "backup-off").put("text", "The " + word + " is paused, so there is nothing new to feed.")
        .put("fix", new JSONObject().put("action", "backup-on").put("label", "Resume the " + word));
    }
    if (spec.optJSONObject("behind") != null) return spec.getJSONObject("behind");
    if (b != null) {
      String newest = GraphText.date(s.optString("newest"), DemoGraphs.day(0));
      return new JSONObject().put("reason", "nothing-new").put("text", "The " + word + " found nothing newer than " + (newest == null ? "what memory has" : newest) + ".")
        .put("fix", new JSONObject().put("action", "backup-now").put("label", "sync".equals(word) ? "Sync now" : "Back up now"));
    }
    return new JSONObject().put("reason", "not-fed").put("text", "Nothing new went into memory lately.")
      .put("fix", m != null && m.optBoolean("canFeedNow") ? new JSONObject().put("action", "feed-now").put("label", "Feed now") : JSONObject.NULL);
  }

  /** Why a source fed but empty has nothing in memory yet (src/sources.js notYet): the feed under way, else the copy's reason. */
  private static Object notYet (JSONObject s, JSONObject spec) throws JSONException {
    JSONObject fed = s.optJSONObject("actions") == null ? null : s.getJSONObject("actions").optJSONObject(MemorySources.FEED_NOW);
    String st = fed == null ? "" : fed.optString("state");
    if ("queued".equals(st) || "running".equals(st)) {
      return new JSONObject().put("reason", "waiting").put("text", "Nothing is in memory yet: the feed you asked for is under way.").put("fix", JSONObject.NULL);
    }
    if (spec.optJSONObject("behind") != null) return spec.getJSONObject("behind");
    return new JSONObject().put("reason", "waiting").put("text", "Feeding is on; nothing is in memory yet.").put("fix", JSONObject.NULL);
  }

  /** An action's state now: queued, running 2 s later, done 6 s after it was asked (its effect then). */
  private static Object result (String id, String action, long now) throws JSONException {
    Map<String, JSONObject> per = results.get(id);
    JSONObject r = per == null ? null : per.get(action);
    if (r == null) return JSONObject.NULL;
    long age = now - r.optLong("at");
    String state = age >= DONE_AFTER ? "done" : age >= RUNS_AFTER ? "running" : "queued";
    if ("done".equals(state) && !r.optBoolean("applied")) {
      r.put("applied", true);
      if (MemorySources.REMOVE.equals(action)) {
        JSONArray ns = r.optJSONArray("namespaces");
        if (ns != null) for (int i = 0; i < ns.length(); i++) removedNamespaces.add(ns.getString(i));
        else removed.add(id);
      }
      if (MemorySources.FEED_NOW.equals(action) && FEED_ADDS.containsKey(id)) {
        fedNow.put(id, (fedNow.containsKey(id) ? fedNow.get(id) : 0L) + FEED_ADDS.get(id));
        removed.remove(id);
      }
    }
    // as the host says it (scripts/sources.py follow): asked at `at`, its job began RUNS_AFTER later, ended DONE_AFTER
    // after the asking, with what a feed added
    long asked = r.optLong("at");
    JSONObject out = new JSONObject().put("id", r.getString("id")).put("state", state).put("message", "").put("at", "done".equals(state) ? asked + DONE_AFTER : asked);
    if (!"queued".equals(state)) out.put("since", asked + RUNS_AFTER);
    if ("done".equals(state) && MemorySources.FEED_NOW.equals(action)) {
      long n = FEED_ADDS.containsKey(id) ? FEED_ADDS.get(id) : 0;
      String u = unit(id);
      out.put("result", new JSONObject().put("count", n).put("unit", u))
        .put("message", n > 0 ? "added " + n + " " + u + (n == 1 ? "" : "s") : "nothing new");
    }
    if (r.has("namespaces")) out.put("namespaces", r.get("namespaces"));
    return out;
  }

  // ---------------------------------------------------------------- changes (Sources.update, Sources.act)

  private static SusException update (String id, JSONObject spec, JSONObject b, long now) throws JSONException {
    if (b.length() == 0) return new SusException(400, "Nothing to change");
    JSONObject m = spec.optJSONObject("memory");
    JSONObject next = new JSONObject(set(id).toString());
    for (java.util.Iterator<String> it = b.keys(); it.hasNext(); ) {
      String k = it.next();
      Object v = b.get(k);
      switch (k) {
        case "memory":
          if (!feeds(spec)) return new SusException(400, "This source is not fed into memory by a job");
          if (!(v instanceof Boolean)) return new SusException(400, "memory is true or false");
          next.put("memory", v);
          break;
        case "backupAccount":
          JSONObject choice = b.optJSONObject(k);
          if (!"gmail".equals(id) || choice == null || !(choice.opt("enabled") instanceof Boolean) ||
              !choice.optString("label").matches("personal|work")) return new SusException(400, "Unknown account");
          next.put("backupAccount:" + choice.optString("label"), choice.getBoolean("enabled"));
          break;
        case "backup":
          if (spec.optJSONObject("backup") == null) return new SusException(400, "This source has no backup or sync");
          if (!(v instanceof Boolean)) return new SusException(400, "backup is true or false");
          next.put("backup", v);
          break;
        case "since":
          if (m == null || !m.optBoolean("sinceOffered")) return new SusException(400, "This source has no start date");
          if (v == JSONObject.NULL) {
            next.remove("since");
          } else {
            String day = String.valueOf(v);
            try {
              if (!LocalDate.parse(day).toString().equals(day)) throw new IllegalArgumentException();
            } catch (RuntimeException e) {
              return new SusException(400, "since is a date (YYYY-MM-DD) or null");
            }
            if (day.compareTo(LocalDate.now(ZoneOffset.UTC).toString()) > 0) return new SusException(400, "since cannot be in the future");
            next.put("since", day);
          }
          break;
        case "priority":
          if (m == null || m.isNull("priority")) return new SusException(400, "This source has no priority");
          if (!"high".equals(v) && !"normal".equals(v) && !"low".equals(v)) return new SusException(400, "priority is high, normal, low");
          next.put("priority", v);
          break;
        default:
          return new SusException(400, "Unknown setting " + k);
      }
    }
    settings.put(id, next);
    return null;
  }

  private static Object act (String id, JSONObject spec, String action, JSONObject b, long now) throws JSONException {
    JSONObject set = set(id);
    JSONObject req = new JSONObject().put("id", "demo-" + (nextId++)).put("state", "queued").put("at", now);
    switch (action) {
      case MemorySources.BACKUP_NOW:
        if (spec.optJSONObject("backup") == null) return new SusException(400, "This source has no backup or sync");
        if (!set.optBoolean("backup", true)) return new SusException(409, "The backup is paused: resume it first");
        break;
      case MemorySources.FEED_NOW:
        if (!feeds(spec)) return new SusException(400, "This source is fed by hand");
        if (!set.optBoolean("memory", true)) return new SusException(409, "Feeding into memory is off: turn it on first");
        break;
      case MemorySources.REMOVE: {
        if (spec.optJSONObject("memory") == null) return new SusException(400, "This source is not in memory");
        Object cur = result(id, MemorySources.REMOVE, now);
        String state = cur instanceof JSONObject ? ((JSONObject) cur).optString("state") : "";
        if ("queued".equals(state) || "running".equals(state)) return new SusException(409, "A removal is already under way");
        if ("other".equals(id)) {
          JSONArray ns = b.optJSONArray("namespaces");
          if (ns == null || ns.length() == 0) return new SusException(400, "Say which memory to remove");
          Set<String> known = new HashSet<>();
          JSONArray specNs = spec.optJSONArray("namespaces");
          if (specNs != null) for (int i = 0; i < specNs.length(); i++) if (!removedNamespaces.contains(specNs.getJSONObject(i).optString("ns"))) known.add(specNs.getJSONObject(i).optString("ns"));
          for (int i = 0; i < ns.length(); i++) if (!known.contains(ns.optString(i))) return new SusException(400, "Only memory from none of your sources can be removed here");
          req.put("namespaces", ns);
        } else if (feeds(spec)) {
          set.put("memory", false); // off at once, as the server does
        }
        break;
      }
      default:
        return new SusException(404, "No such action");
    }
    Map<String, JSONObject> per = results.get(id);
    if (per == null) {
      per = new HashMap<>();
      results.put(id, per);
    }
    per.put(action, req);
    return req.getString("id");
  }
}
