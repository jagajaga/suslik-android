/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Memory ▸ a Data health source's setup page (suslik docs/API.md "Memory sources"): GET /api/v1/memory/sources and
 * /:id, PUT /:id {memory | since | priority | backup}, POST /:id/(backup-now | feed-now | remove). Each source says what
 * it offers; the page shows that and nothing else ([sections], [memoryRows], [backupRows]): feeding it into memory and
 * from when, its priority under the AI cap, its backup or sync, what it includes (view only; Gmail's mail filter on its
 * own), why it is behind and the one fix, its sign-in, a Timeline export to send, what is not offered and why, and
 * removing it from memory behind a confirmation that names the episodes. Every number is the server's: it answers at
 * once from its caches, so nothing here counts or waits. A 501 (a server without it) keeps Data health's read-only sheet.
 */
public final class MemorySources {
  private MemorySources () { }

  public static final String PATH = "/api/v1/memory/sources";
  public static final String BACKUP_NOW = "backup-now", FEED_NOW = "feed-now", REMOVE = "remove";
  public static final String[] ACTIONS = {BACKUP_NOW, FEED_NOW, REMOVE};
  public static final String[] PRIORITIES = {"high", "normal", "low"};
  /** Gmail's mail filter: the rule of what is kept, and what was left out by reason. Shown as a part of its own. */
  public static final String SCOPE_FILTER = "filter", SCOPE_DROPPED = "dropped";
  /** How often the page asks again while an action is queued or running. */
  public static final long POLL_MS = 3000;
  /** A finished action older than this is old news: its line goes. */
  public static final long RECENT_SECONDS = 24 * 3600;

  public static String path (String id) {
    return PATH + "/" + id;
  }

  public static String actionPath (String id, String action) {
    return path(id) + "/" + action;
  }

  // ---------------------------------------------------------------- the answer

  public static final class Run {
    public long at;
    public boolean ok, running;
    public String message = "";
  }

  public static final class Memory {
    /** Null: fed by hand, no switch. */
    public Boolean on;
    /** "2018-01-01", or null: everything. */
    public String since;
    public boolean sinceOffered;
    /** "high" | "normal" | "low"; null: not offered. */
    public String priority;
    public String waitsFor;
    public String schedule = "";
    public Run lastRun;
    public boolean canFeedNow, canRemove;
  }

  public static final class Phone {
    public String phone = "", backupDate = "";
    public boolean needsKey;
  }

  public static final class BackupAccount {
    public final String label, email;
    public boolean enabled;

    BackupAccount (String label, String email, boolean enabled) {
      this.label = label;
      this.email = email;
      this.enabled = enabled;
    }
  }

  public static final class Backup {
    /** "backup" or "sync": the words the page uses for it. */
    public String word = "backup";
    public boolean on;
    public String schedule = "", newest = "";
    /** Its schedule as the server's epochs (backup.plan: every [every] seconds, or daily at [daily]); none: 0 / empty. */
    public long every;
    public long[] daily = new long[0];
    public Run lastRun;
    public boolean canRunNow;
    public final List<Phone> phones = new ArrayList<>();
    public final List<String> accounts = new ArrayList<>();
    public final List<BackupAccount> accountChoices = new ArrayList<>();

    public boolean isSync () {
      return "sync".equals(word);
    }
  }

  public static final class Count {
    public String reason = "";
    public long threads;
  }

  public static final class Scope {
    public String id = "", label = "", value = "";
    public String rule;
    public final List<String> items = new ArrayList<>();
    public final List<Count> counts = new ArrayList<>();

    /** A paragraph, not a count (the mail filter's rule): its rule is the row. */
    public boolean isParagraph () {
      return value.isEmpty() && rule != null;
    }

    /** The same row without its rule: its items alone. */
    Scope copyWithoutRule () {
      Scope c = new Scope();
      c.id = id; c.label = label; c.value = value;
      c.items.addAll(items); c.counts.addAll(counts);
      return c;
    }
  }

  public static final class Fix {
    public String action = "", label = "";
  }

  public static final class Behind {
    public String reason = "", text = "";
    public Fix fix;
  }

  public static final class Connection {
    public String id = "", title = "";
  }

  public static final class Upload {
    public String kind = "", help = "";
  }

  public static final class Namespace {
    public String ns = "", detail = "";
    public long episodes;
    public final List<String> examples = new ArrayList<>();
  }

  public static final class Action {
    public String id = "", state = "", message = "";
    public long at;
    /** When its job really began (unix seconds, 0: not said); added: what a feed put into memory, in [unit]s (-1: not
     * said); reason: why it failed or added nothing, in a plain sentence ("" when not said). */
    public long started;
    public long added = -1;
    public String unit = "", reason = "";

    public boolean isPending () {
      return "queued".equals(state) || "running".equals(state);
    }
  }

  /**
   * A source's memory state, the one place every screen reads it (server docs/API.md "Memory sources", `state`):
   * the server's own, or for a server from before it, built from the older fields by [fallbackState].
   */
  public static final class State {
    /** Its memory switch; null: nothing to switch. */
    public Boolean on;
    /** off, waiting, running, current, behind, failed, upload, on_save, direct. */
    public String feed = "current";
    /** One plain sentence for why it is not current; null for none. */
    public String why;
    public Fix fix;
    /** What is in memory, in [unit]s (the graph's own count). */
    public long count;
    public String unit = "item";
    public long runningSince;
    /** The server said it (false: built here from an older server's fields). */
    public boolean given;
    /** The newest and oldest data in memory, its next run, when the graph was counted: unix seconds, 0 none. */
    public long newest, oldest, nextRun, checkedAt;
    /** Its last run: at (0: never), ok, and why it failed in plain words ("" not said). */
    public long lastRunAt;
    public boolean lastRunOk = true;
    public String lastRunReason = "";
    /** Its schedule: every [every] seconds, or daily at [daily] (unix seconds of its next runs over a day). */
    public long every;
    public long[] daily = new long[0];
    /** The server's own feed and why, kept while [markConnection] says its connection is off (null: not marked). */
    String givenFeed, givenWhy;

    /** Behind or failed: what the badge and the list's summary count, nothing else. */
    public boolean needsAttention () {
      return "behind".equals(feed) || "failed".equals(feed);
    }
  }

  public static final class Source {
    public String id = "", label = "", kind = "graph", status = "", how = "", oldest = "", newest = "";
    /** Never null once parsed. */
    public State state = new State();
    public long episodes;
    public Memory memory;
    public Backup backup;
    public final List<Scope> scope = new ArrayList<>();
    public Behind behind;
    public Connection connection;
    public Upload upload;
    public final List<String> notes = new ArrayList<>();
    public final List<Namespace> namespaces = new ArrayList<>();
    /** backup-now, feed-now, remove: the latest of each, or null. */
    public final Map<String, Action> actions = new LinkedHashMap<>();
    /** The answer it was read from (kept on the phone, read again for each drawing). */
    public String json = "{}";

    public boolean isOther () {
      return "other".equals(kind);
    }

    public boolean isDirect () {
      return "direct".equals(kind);
    }
  }

  public static final class All {
    public final List<Source> sources = new ArrayList<>();
    public Long updated;

    public Source get (String id) {
      for (Source s : sources) if (s.id.equals(id)) return s;
      return null;
    }
  }

  private static String str (JSONObject o, String key) {
    if (o == null || !o.has(key) || o.isNull(key)) return null;
    return o.optString(key, null);
  }

  private static String text (JSONObject o, String key) {
    String s = str(o, key);
    return s == null ? "" : s;
  }

  private static List<String> strings (JSONArray a) {
    List<String> out = new ArrayList<>();
    if (a != null) for (int i = 0; i < a.length(); i++) if (!a.isNull(i)) out.add(a.optString(i));
    return out;
  }

  private static Run run (JSONObject o) {
    if (o == null) return null;
    Run r = new Run();
    r.at = o.optLong("at");
    r.ok = o.optBoolean("ok", true);
    r.running = o.optBoolean("running");
    r.message = text(o, "message");
    return r;
  }

  public static All parseAll (String json) throws JSONException {
    JSONObject o = new JSONObject(json);
    All all = new All();
    JSONArray a = o.optJSONArray("sources");
    if (a != null) for (int i = 0; i < a.length(); i++) {
      JSONObject x = a.optJSONObject(i);
      if (x != null && !text(x, "id").isEmpty()) all.sources.add(source(x));
    }
    if (o.has("updated") && !o.isNull("updated")) all.updated = o.optLong("updated");
    return all;
  }

  /** GET /:id and PUT's answer (a Source), or an action's ({request, source}). */
  public static Source parseSource (String json) throws JSONException {
    JSONObject o = new JSONObject(json);
    JSONObject s = o.optJSONObject("source");
    return source(s != null ? s : o);
  }

  static Source source (JSONObject o) {
    Source s = new Source();
    s.json = o.toString();
    s.id = text(o, "id");
    s.label = text(o, "label");
    s.kind = o.optString("kind", "graph");
    s.status = text(o, "status");
    s.how = text(o, "how");
    s.episodes = Math.max(0, o.optLong("episodes"));
    s.oldest = text(o, "oldest");
    s.newest = text(o, "newest");
    JSONObject m = o.optJSONObject("memory");
    if (m != null) {
      Memory mem = new Memory();
      mem.on = m.has("on") && !m.isNull("on") ? m.optBoolean("on") : null;
      mem.since = str(m, "since");
      if (mem.since != null && mem.since.isEmpty()) mem.since = null;
      mem.sinceOffered = m.optBoolean("sinceOffered");
      mem.priority = str(m, "priority");
      mem.waitsFor = str(m, "waitsFor");
      if (mem.waitsFor != null && mem.waitsFor.isEmpty()) mem.waitsFor = null;
      mem.schedule = text(m, "schedule");
      mem.lastRun = run(m.optJSONObject("lastRun"));
      mem.canFeedNow = m.optBoolean("canFeedNow");
      mem.canRemove = m.optBoolean("canRemove");
      s.memory = mem;
    }
    JSONObject b = o.optJSONObject("backup");
    if (b != null) {
      Backup bk = new Backup();
      bk.word = "sync".equals(b.optString("word")) ? "sync" : "backup";
      bk.on = b.optBoolean("on");
      // its schedule as text, and as epochs when the server sends them (plan, or schedule as an object)
      JSONObject plan = b.optJSONObject("plan") != null ? b.optJSONObject("plan") : b.optJSONObject("schedule");
      bk.schedule = plan != null && b.optJSONObject("schedule") == plan ? "" : text(b, "schedule");
      if (plan != null) {
        bk.every = Math.max(0, plan.optLong("every"));
        JSONArray d = plan.optJSONArray("daily");
        if (d != null) {
          List<Long> at = new ArrayList<>();
          for (int i = 0; i < d.length(); i++) if (d.optLong(i) > 0) at.add(d.optLong(i));
          bk.daily = new long[at.size()];
          for (int i = 0; i < at.size(); i++) bk.daily[i] = at.get(i);
        }
      }
      bk.lastRun = run(b.optJSONObject("lastRun"));
      bk.newest = text(b, "newest");
      bk.canRunNow = b.optBoolean("canRunNow");
      JSONArray phones = b.optJSONArray("phones");
      if (phones != null) for (int i = 0; i < phones.length(); i++) {
        JSONObject p = phones.optJSONObject(i);
        if (p == null) continue;
        Phone ph = new Phone();
        ph.phone = text(p, "phone");
        ph.backupDate = text(p, "backupDate");
        ph.needsKey = p.optBoolean("needsKey");
        bk.phones.add(ph);
      }
      for (String a : strings(b.optJSONArray("accounts"))) if (!a.isEmpty()) bk.accounts.add(a);
      JSONArray choices = b.optJSONArray("accountChoices");
      if ("gmail".equals(s.id) && choices != null) {
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < choices.length(); i++) {
          JSONObject choice = choices.optJSONObject(i);
          if (choice == null || !(choice.opt("enabled") instanceof Boolean)) continue;
          String label = text(choice, "label"), email = text(choice, "email");
          if (!label.isEmpty() && !email.isEmpty() && seen.add(label))
            bk.accountChoices.add(new BackupAccount(label, email, choice.optBoolean("enabled")));
        }
      }
      s.backup = bk;
    }
    JSONArray scope = o.optJSONArray("scope");
    if (scope != null) for (int i = 0; i < scope.length(); i++) {
      JSONObject x = scope.optJSONObject(i);
      if (x == null) continue;
      Scope sc = new Scope();
      sc.id = text(x, "id");
      sc.label = text(x, "label");
      sc.value = text(x, "value");
      sc.rule = str(x, "rule");
      if (sc.rule != null && sc.rule.isEmpty()) sc.rule = null;
      sc.items.addAll(strings(x.optJSONArray("items")));
      JSONArray counts = x.optJSONArray("counts");
      if (counts != null) for (int j = 0; j < counts.length(); j++) {
        JSONObject c = counts.optJSONObject(j);
        if (c == null) continue;
        Count n = new Count();
        n.reason = text(c, "reason");
        n.threads = c.optLong("threads");
        sc.counts.add(n);
      }
      s.scope.add(sc);
    }
    JSONObject be = o.optJSONObject("behind");
    if (be != null) {
      Behind bh = new Behind();
      bh.reason = text(be, "reason");
      bh.text = text(be, "text");
      JSONObject f = be.optJSONObject("fix");
      if (f != null && !text(f, "action").isEmpty()) {
        bh.fix = new Fix();
        bh.fix.action = text(f, "action");
        bh.fix.label = text(f, "label");
      }
      s.behind = bh;
    }
    JSONObject c = o.optJSONObject("connection");
    if (c != null && !text(c, "id").isEmpty()) {
      s.connection = new Connection();
      s.connection.id = text(c, "id");
      s.connection.title = text(c, "title");
    }
    JSONObject u = o.optJSONObject("upload");
    if (u != null) {
      s.upload = new Upload();
      s.upload.kind = text(u, "kind");
      s.upload.help = text(u, "help");
    }
    for (String n : strings(o.optJSONArray("notes"))) if (!n.isEmpty()) s.notes.add(n);
    JSONArray ns = o.optJSONArray("namespaces");
    if (ns != null) for (int i = 0; i < ns.length(); i++) {
      JSONObject x = ns.optJSONObject(i);
      if (x == null || text(x, "ns").isEmpty()) continue;
      Namespace n = new Namespace();
      n.ns = text(x, "ns");
      n.episodes = Math.max(0, x.optLong("episodes"));
      n.detail = text(x, "detail");
      n.examples.addAll(strings(x.optJSONArray("examples")));
      s.namespaces.add(n);
    }
    JSONObject acts = o.optJSONObject("actions");
    for (String a : ACTIONS) {
      JSONObject x = acts == null ? null : acts.optJSONObject(a);
      Action ac = null;
      if (x != null) {
        ac = new Action();
        ac.id = text(x, "id");
        ac.state = text(x, "state");
        ac.message = text(x, "message");
        ac.at = x.optLong("at");
        // since (the server's word) or started (its first draft)
        ac.started = x.has("since") ? x.optLong("since") : x.optLong("started");
        JSONObject res = x.optJSONObject("result");
        if (x.has("result")) {
          // the server says what a run did here: a count (0: nothing new), or null when the run did not say how much,
          // which is a plain "Done" (its `message` is only for apps from before `result`)
          ac.added = res != null && res.has("count") && !res.isNull("count") ? res.optLong("count", -1) : -1;
          ac.unit = res == null ? "" : text(res, "unit");
          if (ac.added < 0) ac.message = "";
        } else {
          ac.added = x.has("added") && !x.isNull("added") ? x.optLong("added", -1) : -1;
        }
        ac.reason = text(x, "reason");
      }
      s.actions.put(a, ac);
    }
    JSONObject st = o.optJSONObject("state");
    s.state = st != null ? parseState(st) : fallbackState(s);
    return s;
  }

  private static State parseState (JSONObject o) {
    State st = new State();
    st.given = true;
    st.on = o.has("on") && !o.isNull("on") ? o.optBoolean("on") : null;
    st.feed = text(o, "feed");
    st.why = o.isNull("why") ? null : str(o, "why");
    if (st.why != null && st.why.isEmpty()) st.why = null;
    JSONObject f = o.optJSONObject("fix");
    if (f != null && !text(f, "action").isEmpty()) {
      st.fix = new Fix();
      st.fix.action = text(f, "action");
      st.fix.label = text(f, "label");
    }
    st.count = o.optLong("count");
    st.unit = text(o, "unit").isEmpty() ? "item" : text(o, "unit");
    st.runningSince = o.optLong("runningSince");
    st.newest = Math.max(0, o.optLong("newest"));
    st.oldest = Math.max(0, o.optLong("oldest"));
    st.nextRun = Math.max(0, o.optLong("nextRun"));
    st.checkedAt = Math.max(0, o.optLong("checkedAt"));
    JSONObject r = o.optJSONObject("lastRun");
    if (r != null) {
      st.lastRunAt = Math.max(0, r.optLong("at"));
      st.lastRunOk = r.optBoolean("ok", true);
      st.lastRunReason = text(r, "reason");
    }
    JSONObject sc = o.optJSONObject("schedule");
    if (sc != null) {
      st.every = Math.max(0, sc.optLong("every"));
      JSONArray d = sc.optJSONArray("daily");
      if (d != null) {
        List<Long> at = new ArrayList<>();
        for (int i = 0; i < d.length(); i++) if (d.optLong(i) > 0) at.add(d.optLong(i));
        st.daily = new long[at.size()];
        for (int i = 0; i < at.size(); i++) st.daily[i] = at.get(i);
      }
    }
    return st;
  }

  /**
   * The state of a source from a server from before `state`: the only place the older fields (`status`, `episodes`,
   * `behind`, `memory.on`) are read for what a source's memory is. Its count is in episodes.
   */
  public static State fallbackState (Source s) {
    State st = new State();
    st.on = s.memory == null ? null : s.memory.on;
    st.count = s.episodes;
    // what one counted thing is, by the source (never the store's word "episode")
    st.unit = unitOf(s.id);
    st.newest = day(s.newest);
    st.oldest = day(s.oldest);
    if (s.memory != null && s.memory.lastRun != null) {
      st.lastRunAt = s.memory.lastRun.at;
      st.lastRunOk = s.memory.lastRun.ok;
      st.lastRunReason = s.memory.lastRun.ok ? "" : s.memory.lastRun.message;
    }
    switch (s.status == null ? "" : s.status) {
      case "stale": st.feed = "behind"; break;
      // the switch decides off: an older server's "off" beside a switch that is on is not believed
      case "off": st.feed = Boolean.TRUE.equals(st.on) ? (s.episodes > 0 ? "current" : "waiting") : "off"; break;
      case "waiting": st.feed = "waiting"; break;
      case "manual": st.feed = s.upload != null ? "upload" : "on_save"; break;
      case "outside": st.feed = "direct"; break;
      default: st.feed = "current";
    }
    if (s.memory != null && s.memory.lastRun != null && s.memory.lastRun.running) {
      st.feed = "running";
      st.runningSince = s.memory.lastRun.at;
    }
    if (Boolean.FALSE.equals(st.on)) st.feed = "off";
    if (s.behind != null) {
      st.why = s.behind.text.isEmpty() ? null : s.behind.text;
      st.fix = s.behind.fix;
    }
    return st;
  }

  /** A connector's state from Connections' own copy (more.connectors[].memory), for a server without the sources list. */
  public static State stateOf (Connect.MemoryState m) {
    State st = new State();
    st.on = m.on;
    st.count = Math.max(0, m.episodes);
    st.unit = "day";
    st.feed = !m.on ? "off" : st.count > 0 ? "current" : "waiting";
    return st;
  }

  /** The same from a module's copy (extensions[].memory). */
  public static State stateOf (Extensions.Memory m) {
    State st = new State();
    st.on = m.on;
    st.count = Math.max(0, m.episodes);
    st.unit = "item";
    st.feed = !m.on ? "off" : st.count > 0 ? "current" : "waiting";
    return st;
  }

  /** What one counted thing of source [id] is, for a server that does not say. */
  static String unitOf (String id) {
    switch (id == null ? "" : id) {
      case "telegram": case "whatsapp": return "conversation";
      case "gmail": return "thread";
      case "meetings": return "meeting";
      case "notes": return "note";
      default: return id != null && (id.startsWith("cx-") || "garmin".equals(id)) ? "day" : "item";
    }
  }

  private static long day (String ymd) {
    return ymd == null || ymd.isEmpty() ? 0 : Math.max(0, When.parse(ymd));
  }

  /** Its state in a line: "Up to date · 24,680 conversations in memory"; with nothing in memory its word alone. */
  public static String stateLine (State st) {
    String w = feedWord(st.feed);
    if ("direct".equals(st.feed) || st.count == 0) return w;
    return w + " · " + units(st.count, st.unit) + " in memory";
  }

  /** The dates it covers, in the phone's zone: "1 Jan 2015 – 25 Nov", "newest 25 Nov"; null with none. */
  public static String stateRange (State st, long nowSeconds, When.Style style) {
    if (st.count == 0 || "direct".equals(st.feed)) return null;
    String to = st.newest > 0 ? When.day(st.newest, nowSeconds, style) : null;
    String from = st.oldest > 0 ? When.day(st.oldest, nowSeconds, style) : null;
    if (from != null && to != null) return from + " – " + to;
    return to != null ? "newest " + to : null;
  }

  // ---------------------------------------------------------------- what the page shows

  public enum Section { HEADER, BEHIND, MEMORY, BACKUP, SCOPE, FILTER, NAMESPACES, CONNECTION, UPLOAD, NOTES, DANGER }

  public enum MemoryRow { SWITCH, SCHEDULE, SINCE, PRIORITY, LAST_RUN, WAITS, FEED_NOW }

  public enum BackupRow { SWITCH, LAST_RUN, NEWEST, PHONE, ACCOUNTS, RUN_NOW }

  public static boolean isFilter (Scope s) {
    return SCOPE_FILTER.equals(s.id) || SCOPE_DROPPED.equals(s.id);
  }

  /** The page's parts for [s], in order: only what the source offers or has. */
  public static List<Section> sections (Source s) {
    List<Section> out = new ArrayList<>();
    out.add(Section.HEADER);
    if (whyShown(s)) out.add(Section.BEHIND);
    if (!memoryRows(s).isEmpty()) out.add(Section.MEMORY);
    if (s.backup != null) out.add(Section.BACKUP);
    boolean scope = false, filter = false;
    for (Scope x : s.scope) {
      if (isFilter(x)) filter = true;
      else scope = true;
    }
    if (scope) out.add(Section.SCOPE);
    if (filter) out.add(Section.FILTER);
    if (s.isOther() && !s.namespaces.isEmpty()) out.add(Section.NAMESPACES);
    if (s.connection != null) out.add(Section.CONNECTION);
    if (s.upload != null) out.add(Section.UPLOAD);
    if (!notesShown(s).isEmpty()) out.add(Section.NOTES);
    // "other" removes namespace by namespace (its own Remove on each)
    if (s.memory != null && s.memory.canRemove && !s.isOther()) out.add(Section.DANGER);
    return out;
  }

  /**
   * The memory card's rows: the switch (fed by a job; the schedule is its line), else the schedule alone; the start date
   * when offered; the priority when offered; the last run; what it waits for; Feed now.
   */
  public static List<MemoryRow> memoryRows (Source s) {
    List<MemoryRow> out = new ArrayList<>();
    Memory m = s.memory;
    if (m == null) return out;
    if (m.on != null) out.add(MemoryRow.SWITCH);
    else if (!m.schedule.isEmpty()) out.add(MemoryRow.SCHEDULE);
    if (m.sinceOffered) out.add(MemoryRow.SINCE);
    if (m.priority != null) out.add(MemoryRow.PRIORITY);
    if (memoryLastRun(s) != null) out.add(MemoryRow.LAST_RUN);
    if (m.waitsFor != null) out.add(MemoryRow.WAITS);
    if (m.canFeedNow) out.add(MemoryRow.FEED_NOW);
    return out;
  }

  public static List<BackupRow> backupRows (Source s) {
    List<BackupRow> out = new ArrayList<>();
    Backup b = s.backup;
    if (b == null) return out;
    out.add(BackupRow.SWITCH);
    if (b.lastRun != null) out.add(BackupRow.LAST_RUN);
    if (!b.newest.isEmpty()) out.add(BackupRow.NEWEST);
    for (int i = 0; i < b.phones.size(); i++) out.add(BackupRow.PHONE);
    if (!b.accountChoices.isEmpty() || !b.accounts.isEmpty()) out.add(BackupRow.ACCOUNTS);
    if (b.canRunNow) out.add(BackupRow.RUN_NOW);
    return out;
  }

  /** An action queued or running: the page asks again every [POLL_MS] until it is done. */
  public static boolean busy (Source s) {
    for (Action a : s.actions.values()) if (a != null && a.isPending()) return true;
    return false;
  }

  /** The last action to show a line for: queued, running, or finished in the last day. Null for none. */
  public static String lastAction (Source s, long nowSeconds) {
    String best = null;
    long at = Long.MIN_VALUE;
    for (Map.Entry<String, Action> e : s.actions.entrySet()) {
      Action a = e.getValue();
      if (a == null || a.state.isEmpty()) continue;
      if (!a.isPending() && nowSeconds - a.at > RECENT_SECONDS) continue;
      if (a.at >= at) {
        at = a.at;
        best = e.getKey();
      }
    }
    return best;
  }

  /** Where an action's line goes: backup-now under the backup, feed-now under memory, remove in the danger zone. */
  public static Section actionSection (String action) {
    switch (action) {
      case BACKUP_NOW: return Section.BACKUP;
      case FEED_NOW: return Section.MEMORY;
      default: return Section.DANGER;
    }
  }

  // ---------------------------------------------------------------- requests

  public static final class Request {
    public final String method, path, body;

    Request (String method, String path, String body) {
      this.method = method;
      this.path = path;
      this.body = body;
    }

    @Override public String toString () {
      return method + " " + path + " " + body;
    }
  }

  private static Request put (String id, String key, Object value) {
    try {
      return new Request("PUT", path(id), new JSONObject().put(key, value == null ? JSONObject.NULL : value).toString());
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  public static Request setMemory (String id, boolean on) {
    return put(id, "memory", on);
  }

  public static Request setGmailAccount (BackupAccount account, boolean enabled) {
    try {
      return put("gmail", "backupAccount", new JSONObject().put("label", account.label).put("enabled", enabled));
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  public static Request setBackup (String id, boolean on) {
    return put(id, "backup", on);
  }

  /** [day] "YYYY-MM-DD", or null: everything. */
  public static Request setSince (String id, String day) {
    return put(id, "since", day);
  }

  public static Request setPriority (String id, String priority) {
    return put(id, "priority", priority);
  }

  public static Request act (String id, String action) {
    return new Request("POST", actionPath(id, action), "{}");
  }

  /** The fix of why [s] is behind, as a request; null when there is none (or one this app does not know). */
  public static Request fix (Source s) {
    Fix f = whyShown(s) ? s.state.fix : null;
    if (f == null) return null;
    switch (f.action) {
      case "memory-on": return setMemory(s.id, true);
      case "backup-on": return setBackup(s.id, true);
      case BACKUP_NOW:
      case FEED_NOW: return act(s.id, f.action);
      default: return null;
    }
  }

  /** Removing [s] from memory with the count he confirmed. */
  public static Request remove (Source s) {
    try {
      return new Request("POST", actionPath(s.id, REMOVE), new JSONObject().put("episodes", s.episodes).toString());
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Removing one namespace of "other". */
  public static Request remove (Source s, Namespace ns) {
    try {
      return new Request("POST", actionPath(s.id, REMOVE), new JSONObject().put("namespaces", new JSONArray().put(ns.ns)).put("episodes", ns.episodes).toString());
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  // ---------------------------------------------------------------- words

  /** A source's one name, on every surface (its page, Data health, the import, the graph's parts): this table only. */
  public static String title (Source s) {
    return title(s.id, s.label);
  }

  public static String title (String id, String label) {
    switch (id == null ? "" : id) {
      case "telegram": return "Telegram";
      case "whatsapp": return "WhatsApp";
      case "gmail": return "Gmail";
      case "meetings": return "Recorded meetings";
      case "calendar": return "Google Calendar";
      case "contacts": return "Google Contacts";
      case "location": return "Google Maps timeline";
      case "notes": return "Notes and diary";
      case "garmin": return "Garmin";
      case "slack": return "Slack";
      case "other": return "Other memory";
      default: return label != null && !label.isEmpty() ? label : id;
    }
  }

  /** The page's status word, the same as Data health's ([GraphText#status]): one word for one state everywhere. */
  public static String status (String status) {
    return GraphText.status(status);
  }

  public static String episodes (long n) {
    // one thing remembered (a chat's day, a mail thread, a note): never the store's word "episode"
    return GraphText.count(n, "entry", "entries");
  }

  /** A day with its year: "1 Jan 2015" / "1 янв. 2015" (never "today's year" left out: a start date is a date). */
  public static String fullDate (String day) {
    return GraphText.date(day, "0000");
  }

  /**
   * The header row's lines, whole parts each: "Up to date · 64,000 episodes in memory" / "1 Jan 2015 – 25 Nov". A
   * source read directly has no episodes and no range (the dates the server has for it are not its own).
   */
  public static String headerLines (Source s, String today) {
    State st = s.state;
    String first = feedWord(st.feed);
    // read directly: nothing in memory to count; "Not in memory yet" already says there is nothing
    if ("direct".equals(st.feed) || st.count == 0 && ("waiting".equals(st.feed) || "off".equals(st.feed) || "running".equals(st.feed))) return first;
    first += " · " + units(st.count, st.unit) + " in memory";
    if (st.count == 0) return first;
    // its dates from its state (epochs, the phone's days) when the server sends them
    String range = stateRange(st, When.nowSeconds(), When.local());
    if (range != null) return first + "\n" + range;
    String from = GraphText.date(s.oldest, today), to = GraphText.date(s.newest, today);
    if (from != null && to != null) return first + "\n" + from + " – " + to;
    if (to != null) return first + "\nnewest " + to;
    return first;
  }

  public static String behindHeader () {
    return "Why it's behind";
  }

  /** Its header, by its state: why it is behind, why not in memory yet, why the last run failed. */
  public static String behindHeader (Source s) {
    switch (s.state.feed) {
      case "waiting": return "Why it's not in memory yet";
      case "failed": return "Why the last run failed";
      case "upload": return "What it waits for";
      case NOT_CONNECTED: return "Why nothing new comes in";
      default: return behindHeader();
    }
  }

  /** The why part is shown: a sentence, for a state that is not fine (off is said by its switch, running by its line). */
  public static boolean whyShown (Source s) {
    if (s.state.why == null) return false;
    switch (s.state.feed) {
      case "waiting": case "behind": case "failed": case "upload": case NOT_CONNECTED: return true;
      default: return false;
    }
  }

  /** A source whose connection is off: nothing new comes in, whatever the server last counted. */
  public static final String NOT_CONNECTED = "not_connected";

  /**
   * Says what is true of [s] while its connection (Settings ▸ Connections) is [off]: a source the server calls up to
   * date or waiting reads "Not connected" with a sentence why, never "Up to date". Called again with off false it is the
   * server's state again. Off, paused, failed, behind and the others keep their own words.
   */
  public static void markConnection (Source s, boolean off) {
    State st = s.state;
    if (st.givenFeed != null) {
      st.feed = st.givenFeed;
      st.why = st.givenWhy;
      st.givenFeed = null;
      st.givenWhy = null;
    }
    if (!off || s.connection == null || Boolean.FALSE.equals(st.on)) return;
    if (!"current".equals(st.feed) && !"waiting".equals(st.feed)) return;
    st.givenFeed = st.feed;
    st.givenWhy = st.why;
    st.feed = NOT_CONNECTED;
    String t = s.connection.title.isEmpty() ? "Its connection" : s.connection.title;
    st.why = t + " is not connected, so nothing new goes into memory. Connect it again in Settings ▸ Connections.";
  }

  /** A state's word, the same on Data health and on the source's page. */
  public static String feedWord (String feed) {
    switch (feed == null ? "" : feed) {
      case "current": return "Up to date";
      case "behind": return "Behind";
      case "off": return "Off";
      case "waiting": return "Not in memory yet";
      case "running": return "Feeding now";
      case "failed": return "Last run failed";
      case "upload": return "Imported once · not updated automatically";
      case "on_save": return "Added as you chat · always up to date";
      case "direct": return "Looked up when you ask";
      case NOT_CONNECTED: return "Not connected";
      // a state this app does not know yet: never its raw value
      default: return "Not known yet";
    }
  }

  /**
   * What a state that is never behind means, in a sentence under the source's header (the same words as Mac and iPhone);
   * null for the others, whose why part says it.
   */
  public static String feedExplanation (String feed) {
    switch (feed == null ? "" : feed) {
      case "upload": return "Imported by hand once; nothing updates it on its own, so it is never behind.";
      case "on_save": return "Each message goes into memory as it is saved, so it is never behind.";
      default: return null;
    }
  }

  /** "3 days", "1 conversation", "12,000 episodes": a count in its unit's words. */
  /** Every unit the server sends (docs/API.md: state.unit, result.unit), each with its own words. */
  public static final String[] UNITS = {"conversation", "thread", "meeting", "day", "note", "trip", "chat", "message", "changed day", "contact", "item"};

  public static String units (long n, String unit) {
    switch (unit == null ? "" : unit) {
      case "conversation": return GraphText.count(n, "conversation", "conversations");
      case "thread": return GraphText.count(n, "mail thread", "mail threads");
      case "meeting": return GraphText.count(n, "meeting", "meetings");
      case "day": return GraphText.count(n, "day", "days");
      case "note": return GraphText.count(n, "note", "notes");
      case "trip": return GraphText.count(n, "trip", "trips");
      case "chat": return GraphText.count(n, "chat", "chats");
      case "message": return GraphText.count(n, "message", "messages");
      case "changed day": return GraphText.count(n, "changed day", "changed days");
      case "contact": return GraphText.count(n, "contact", "contacts");
      // an older server counts in the store's episodes: said as entries, never its word
      case "episode": return GraphText.count(n, "entry", "entries");
      default: return GraphText.count(n, "item", "items");
    }
  }

  /** The fix's button: the server's label. */
  public static String fixLabel (Source s) {
    Fix f = s.state.fix;
    if (f == null) return "";
    if (!f.label.isEmpty()) return f.label;
    boolean sync = s.backup != null && s.backup.isSync();
    switch (f.action) {
      case "memory-on": return "Turn on";
      case "backup-on": return (sync ? "Resume the sync" : "Resume the backup");
      case BACKUP_NOW: return runNow(s.backup);
      case FEED_NOW: return feedNow();
      default: return f.label;
    }
  }

  public static String memoryHeader () {
    return "Memory";
  }

  public static String memorySwitch () {
    return "Feed into memory";
  }

  /** The switch's line: when it runs (its state's schedule, in local time), or what off means. */
  public static String memorySwitchLine (Source s, boolean on) {
    if (!on) return "Paused: what is in memory stays";
    String when = schedule(s);
    return when.isEmpty() ? "On" : when;
  }

  public static String scheduleTitle () {
    return "Schedule";
  }

  public static String sinceTitle () {
    return "Remember from";
  }

  public static String sinceValue (String since) {
    return since == null ? everything() : fullDate(since);
  }

  public static String everything () {
    return "Everything";
  }

  public static String sinceQuestion () {
    return "Feed memory from which day?";
  }

  public static String priorityTitle () {
    return "Priority";
  }

  public static String priority (String p) {
    switch (p == null ? "" : p) {
      case "high": return "High";
      case "low": return "Low";
      case "normal": return "Normal";
      default: return p == null ? "" : p;
    }
  }

  /** The priority sheet's question: what a priority does, whole sentences (the sheet's text view wraps them). */
  public static String priorityQuestion () {
    return "What goes first under the AI cap? A source waits while one above it still has history to feed.";
  }

  /**
   * The title of a source's last-run row: "Last fed" for feeding memory, "Last backup" / "Last sync" for its backup,
   * the words of the buttons beside them ("Feed now", "Back up now", "Sync now") and the Mac's and iPhone's words for
   * the same rows (Android said "Last run" where the Mac said "Last fed", 5 Dec 2026).
   */
  public static String lastRunTitle (Backup b) {
    if (b == null) return "Last fed";
    return b.isSync() ? "Last sync" : "Last backup";
  }

  /** "Running now", "25 Nov, 13:00", "Failed 25 Nov, 13:00: no network". */
  public static String lastRun (Run r, long nowSeconds, ZoneId zone, boolean h24) {
    if (r.running) return "Running now";
    String when = r.at > 0 ? MemoryImportText.when(r.at, nowSeconds, zone, h24) : "";
    if (r.ok) return when.isEmpty() ? "OK" : when;
    String failed = "Failed" + (when.isEmpty() ? "" : " " + when);
    return r.message.isEmpty() ? failed : failed + ": " + r.message;
  }

  public static String waits (String waitsForTitle) {
    return "Waits for " + waitsForTitle + ", which has a higher priority";
  }

  public static String feedNow () {
    return "Feed now";
  }

  public static String backupHeader (Backup b) {
    return b != null && b.isSync() ? "Sync" : "Backup";
  }

  public static String backupSwitch (Backup b) {
    return b.isSync() ? "Sync" : "Back up";
  }

  public static String backupSwitchLine (Backup b, boolean on) {
    if (!on) return "Paused: what was saved stays";
    // the backup has no state of its own: the server's text, without its clock times (they are the server's zone)
    String plan = When.schedule(b.every, b.daily, When.local());
    String when = plan != null ? plan : withoutClock(b.schedule);
    return when.isEmpty() ? "On" : when;
  }

  public static String runNow (Backup b) {
    return b != null && b.isSync() ? "Sync now" : "Back up now";
  }

  public static String newestTitle (Backup b) {
    return b.isSync() ? "Newest day synced" : "Newest day backed up";
  }

  /** A WhatsApp phone's line: "Backed up 20 Nov · needs its 64-character key". */
  public static String phoneLine (Phone p, String today) {
    String date = GraphText.date(p.backupDate, today);
    String line = date == null ? "No backup yet" : "Backed up " + date;
    return p.needsKey ? line + " · needs its 64-character key" : line;
  }

  public static String accountsTitle () {
    return "Accounts";
  }

  public static String scopeHeader () {
    return "What's included";
  }

  public static String filterHeader () {
    return "Mail filter";
  }

  /** Items shown before a long list folds ("and 15 more"); the mail filter's counts never fold. */
  public static final int SCOPE_ITEMS = 4;

  /** A list longer than [SCOPE_ITEMS]: folded to its first three, a tap shows them all. */
  public static boolean foldable (Scope s) {
    return s.counts.isEmpty() && s.items.size() > SCOPE_ITEMS;
  }

  /** Its words, said once on its page: a note that says again what its header line or a scope rule said goes. */
  public static List<String> notesShown (Source s) {
    List<String> said = new ArrayList<>();
    said.add(s.how);
    for (Scope x : s.scope) if (x.rule != null) said.add(x.rule);
    List<String> out = new ArrayList<>();
    for (String n : s.notes) {
      boolean again = false;
      for (String w : said) again |= repeats(w, n);
      if (!again) out.add(n);
    }
    return out;
  }

  /**
   * Whether [line] says [said] again: the same words (case and punctuation aside), or them as its first clause with a
   * tail after a comma ("…every few hours, from these folders." after "…every few hours."), never a longer sentence
   * that only starts the same ("Backed up daily and fed weekly."). The server's how, scope rule and note may each
   * repeat the source's one sentence (Notes, 5 Dec 2026); the page says it once.
   */
  public static boolean repeats (String said, String line) {
    String a = words(said);
    if (a.isEmpty() || line == null) return false;
    return words(line).equals(a) || words(line.split("[,;:.]", 2)[0]).equals(a);
  }

  private static String words (String t) {
    return t == null ? "" : t.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
  }

  /** A scope row's lines on [src]'s page: its rule only when the header line has not said it already. */
  public static String scopeLines (Source src, Scope s, boolean expanded) {
    if (s.rule != null && !s.isParagraph() && repeats(src.how, s.rule)) {
      Scope bare = s.copyWithoutRule();
      return scopeLines(bare, expanded);
    }
    return scopeLines(s, expanded);
  }

  /**
   * A scope row's lines under its title: its rule, then its items (or the counts by reason), each on its own line; a
   * long list folded unless [expanded]: "Group 1 (30)", …, "and 15 more · tap to show".
   */
  public static String scopeLines (Scope s, boolean expanded) {
    StringBuilder b = new StringBuilder();
    // the rule whole: its row's text view wraps it at the screen's width
    if (s.rule != null && !s.isParagraph()) b.append(s.rule);
    List<String> items = new ArrayList<>();
    if (!s.counts.isEmpty()) {
      for (Count c : s.counts) items.add(c.reason + ": " + GraphText.num(c.threads));
    } else if (foldable(s) && !expanded) {
      items.addAll(s.items.subList(0, SCOPE_ITEMS - 1));
      int more = s.items.size() - (SCOPE_ITEMS - 1);
      items.add("and " + more + " more · tap to show");
    } else {
      items.addAll(s.items);
    }
    for (String i : items) {
      if (b.length() > 0) b.append('\n');
      b.append(i);
    }
    if (s.isParagraph()) return s.rule + (b.length() > 0 ? "\n" + b : "");
    return b.toString();
  }

  /** A scope row's title: "Groups of up to 25 people · 87"; a paragraph's is its label, and its rule the lines. */
  public static String scopeTitle (Scope s) {
    return scopeTitle(s, null);
  }

  /** The same, a value that is a day in words: "Last export · 16 Nov". */
  public static String scopeTitle (Scope s, String today) {
    String v = s.value.matches("\\d{4}-\\d{2}-\\d{2}") ? GraphText.date(s.value, today) : s.value;
    return v.isEmpty() ? s.label : s.label + " · " + v;
  }

  /**
   * A note's text as the page shows it: the server's sentence whole, for its text view to wrap at the screen's own
   * width. Never broken into lines here: only its dates ([keepDatesWhole]) and its last two words (no word alone on the
   * last line) are joined by no-break spaces. The text's own line breaks stay; none is added.
   */
  public static String note (String text) {
    String t = keepDatesWhole(text);
    StringBuilder out = new StringBuilder(t.length());
    String[] paras = t.split("\n", -1);
    for (int i = 0; i < paras.length; i++) {
      if (i > 0) out.append('\n');
      String p = paras[i];
      int cut = p.lastIndexOf(' ');
      // the last word joins the one before it when it is short (a long one would push a whole line down)
      if (cut > 0 && p.length() - cut - 1 <= LAST_WORD && p.substring(0, cut).trim().indexOf(' ') > 0) p = p.substring(0, cut) + '\u00a0' + p.substring(cut + 1);
      out.append(p);
    }
    return out.toString();
  }

  /** The longest last word [note] keeps on the line of the word before it. */
  static final int LAST_WORD = 12;

  public static String namespacesHeader () {
    return "Memory from none of your sources";
  }

  /** "19 episodes · last written 2026-10-02" / "«A test note», «Another»". */
  public static String namespaceLines (Namespace n) {
    String first = episodes(n.episodes) + (n.detail.isEmpty() ? "" : " · " + n.detail);
    if (n.examples.isEmpty()) return first;
    StringBuilder b = new StringBuilder(first).append('\n');
    for (int i = 0; i < n.examples.size(); i++) {
      if (i > 0) b.append(", ");
      b.append('«').append(n.examples.get(i)).append('»');
    }
    return b.toString();
  }

  public static String connectionHeader () {
    return "Sign-in";
  }

  public static String connectionLine () {
    return "Settings ▸ Connections";
  }

  public static String uploadHeader () {
    return "New data";
  }

  public static String uploadTitle (Upload u) {
    return "timeline".equals(u.kind) ? "Add Timeline export…" : "Add a file…";
  }

  /** The chat message the export goes with (he sends it himself). */
  public static String uploadMessage (Upload u) {
    return "timeline".equals(u.kind) ? "My Google Maps Timeline export, for memory." : "";
  }

  public static String notesHeader () {
    return "About this source";
  }

  public static String namespacesNote () {
    return "Each group is named as it is stored. Tap one to remove it from memory.";
  }

  public static String dangerHeader () {
    return "Danger zone";
  }

  public static String removeTitle () {
    return "Remove from memory";
  }

  public static String removeAction () {
    return "Remove";
  }

  /** What removing does, under the danger zone's row. */
  public static String removeNote (Source s) {
    String n = units(s.state.count, s.state.unit);
    if (s.backup != null) return "Takes its " + n + " out of memory. " + (s.backup.isSync() ? "What was synced stays." : "The backup stays.");
    return "Takes its " + n + " out of memory.";
  }

  /**
   * The confirmation, with the count he sees: "Remove 64,000 episodes of Telegram from memory? Feeding stops. The backup
   * is kept: turning feeding back on feeds it all again, which takes time and AI budget." Each sentence only where it is
   * true: feeding stops only for a source fed by a job; a backup is kept only where there is one.
   */
  public static String removeQuestion (Source s) {
    String name = title(s);
    StringBuilder b = new StringBuilder("Remove " + units(s.state.count, s.state.unit) + " of " + name + " from memory?");
    boolean fed = s.memory != null && s.memory.on != null;
    if (fed) b.append(" Feeding stops.");
    if (s.backup != null) {
      b.append(s.backup.isSync() ? " What was synced is kept: turning feeding back on feeds it all again, which takes time and AI budget."
        : " The backup is kept: turning feeding back on feeds it all again, which takes time and AI budget.");
    } else if (fed) {
      b.append(" Turning feeding back on feeds it all again, which takes time and AI budget.");
    } else {
      b.append(" They come back only when fed again by hand.");
    }
    return b.toString();
  }

  public static String removeNamespaceQuestion (Namespace n) {
    return "Remove " + episodes(n.episodes) + " filed as «" + n.ns + "» from memory? They are deleted for good: there is no backup of them.";
  }

  public static String actionName (String action, Backup b) {
    switch (action) {
      case BACKUP_NOW: return runNow(b);
      case FEED_NOW: return feedNow();
      default: return "Removing from memory";
    }
  }

  /**
   * An action's line under its button, in the phone's time zone, through its whole life: "Queued, starts within a
   * minute", "Running since 18:25", then "Done 18:26 · added 12" / "Done 18:26 · nothing new" / "Done 18:26", or
   * "Failed 18:26: <why>". The asking is not the doing: a server from before it followed its job says "done" with
   * "started" as soon as the job was asked to start, shown as what it is ("Started 18:26").
   */
  public static String actionLine (String action, Action a, Backup b, long nowSeconds, ZoneId zone, boolean h24) {
    return ActionStatus.line(actionStatus(action, a), nowSeconds, zone, h24);
  }

  /**
   * Where an action stands, as every "do it now" says it ([ActionStatus]): queued, running since, done with what it did
   * (the server's result count, "nothing new", or its sentence), or failed with its plain reason. A server that says
   * "done" with "started" as soon as it asked the job to start is "Started", never "done".
   */
  public static ActionStatus actionStatus (String action, Action a) {
    long count = a.added;
    String unit = a.unit.isEmpty() ? "item" : a.unit;
    if ("failed".equals(a.state)) return ActionStatus.failed(a.at, a.reason.isEmpty() ? a.message : a.reason);
    if ("done".equals(a.state) && REMOVE.equals(action) && count >= 0) return ActionStatus.done(a.at, "removed " + GraphText.num(count) + " " + unitWord(unit, count));
    // nothing added, and the server says why: both, in its words
    if ("done".equals(a.state) && count == 0 && !a.reason.isEmpty() && !PlainReason.isRaw(a.reason)) return ActionStatus.done(a.at, "nothing new. " + a.reason);
    // a message that only repeats the state ("done", "ok") or is raw says nothing of what it did
    String m = a.message.trim().toLowerCase(java.util.Locale.ROOT);
    String message = m.equals("done") || m.equals("ok") || m.equals("finished") || PlainReason.isRaw(a.message) && !m.equals("started") ? "" : a.message;
    return ActionStatus.of(a.state, a.at, a.started, message, count, unitWord(unit, 1), unitWord(unit, 2));
  }

  /** The word for [n] things of the server's [unit] ("day"/"days"): the same list as [units], one for every screen. */
  static String unitWord (String unit, long n) {
    String w = units(n, unit);
    return w.substring(w.indexOf(' ') + 1);
  }



  public static boolean actionFailed (Action a) {
    return "failed".equals(a.state);
  }


  /**
   * When it feeds, from its state's schedule in the phone's zone ("daily at 13:00 and 17:00", "every 30 minutes"); a
   * server without it: its own text without its clock times, which are in the server's zone.
   */
  public static String schedule (Source s) {
    String t = When.schedule(s.state.every, s.state.daily, When.local());
    return t != null ? t : withoutClock(s.memory == null ? "" : s.memory.schedule);
  }

  private static final Pattern CLOCK = Pattern.compile("\\s+at\\s+\\d{1,2}:\\d{2}(\\s*(,|and)\\s*\\d{1,2}:\\d{2})*");

  /**
   * The server's schedule text without its clock times ("daily at 12:00" → "daily"): they are in the server's zone, which
   * a phone elsewhere would read an hour or more off its own last-run time. Run times come only from epochs.
   */
  static String withoutClock (String text) {
    return text == null ? "" : CLOCK.matcher(text).replaceAll("").trim();
  }

  /** Its feeding's last run: its state's (epoch, ok, plain reason), else the old field; null: never ran. */
  public static Run memoryLastRun (Source s) {
    State st = s.state;
    if (st.given && (st.lastRunAt > 0 || "running".equals(st.feed))) {
      Run r = new Run();
      r.running = "running".equals(st.feed);
      r.at = r.running && st.runningSince > 0 ? st.runningSince : st.lastRunAt;
      r.ok = st.lastRunOk;
      r.message = st.lastRunReason;
      return r;
    }
    return s.memory == null ? null : s.memory.lastRun;
  }


  private static final Pattern DAY_MONTH = Pattern.compile("(\\d{1,2}) (Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec|янв\\.|февр\\.|мар\\.|апр\\.|мая|июн\\.|июл\\.|авг\\.|сент\\.|окт\\.|нояб\\.|дек\\.)( \\d{4})?");

  /** A sentence whose dates never break across lines: "18 Nov" and "1 Mar 2015" joined by no-break spaces. */
  public static String keepDatesWhole (String text) {
    if (text == null) return "";
    Matcher m = DAY_MONTH.matcher(text);
    StringBuffer sb = new StringBuffer();
    while (m.find()) m.appendReplacement(sb, Matcher.quoteReplacement(m.group().replace(' ', '\u00a0')));
    m.appendTail(sb);
    return sb.toString();
  }

  /** The sources' ids in the list's order (for logs). */
  public static List<String> ids (All all) {
    if (all == null) return Collections.emptyList();
    List<String> out = new ArrayList<>();
    for (Source s : all.sources) out.add(s.id + "=" + s.status);
    return out;
  }

  /** A day in the phone's calendar as the server writes it. */
  public static String day (int year, int month1, int dayOfMonth) {
    return String.format(Locale.ROOT, "%04d-%02d-%02d", year, month1, dayOfMonth);
  }
}
