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
// feature: memory.sources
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

  public static final class Backup {
    /** "backup" or "sync": the words the page uses for it. */
    public String word = "backup";
    public boolean on;
    public String schedule = "", newest = "";
    public Run lastRun;
    public boolean canRunNow;
    public final List<Phone> phones = new ArrayList<>();
    public final List<String> accounts = new ArrayList<>();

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

    public boolean isPending () {
      return "queued".equals(state) || "running".equals(state);
    }
  }

  public static final class Source {
    public String id = "", label = "", kind = "graph", status = "", how = "", oldest = "", newest = "";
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
      bk.schedule = text(b, "schedule");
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
      }
      s.actions.put(a, ac);
    }
    return s;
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
    if (s.behind != null) out.add(Section.BEHIND);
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
    if (!s.notes.isEmpty()) out.add(Section.NOTES);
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
    if (m.lastRun != null) out.add(MemoryRow.LAST_RUN);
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
    if (!b.accounts.isEmpty()) out.add(BackupRow.ACCOUNTS);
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
    Fix f = s.behind == null ? null : s.behind.fix;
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

  public static String title (Source s, boolean ru) {
    return title(s.id, s.label, ru);
  }

  public static String title (String id, String label, boolean ru) {
    switch (id == null ? "" : id) {
      case "telegram": return "Telegram";
      case "whatsapp": return "WhatsApp";
      case "gmail": return "Gmail";
      case "meetings": return ru ? "Записанные встречи" : "Recorded meetings";
      case "calendar": return ru ? "Google Календарь" : "Google Calendar";
      case "contacts": return ru ? "Google Контакты" : "Google Contacts";
      case "location": return ru ? "Хронология Google Карт" : "Google Maps timeline";
      case "notes": return ru ? "Заметки и дневник" : "Notes and diary";
      case "garmin": return "Garmin";
      case "slack": return "Slack";
      case "other": return ru ? "Другие пространства" : "Other namespaces";
      default: return label != null && !label.isEmpty() ? label : id;
    }
  }

  /** The page's status word: "Up to date", "Behind", "Off", "Read directly", "As written". */
  public static String status (String status, boolean ru) {
    switch (status == null ? "" : status) {
      case "ok": return ru ? "Актуально" : "Up to date";
      case "stale": return ru ? "Отстаёт" : "Behind";
      case "off": return ru ? "Выключено" : "Off";
      case "outside": return ru ? "Читается напрямую" : "Read directly";
      case "manual": return ru ? "Как записано" : "As written";
      default: return status == null ? "" : status;
    }
  }

  public static String episodes (long n, boolean ru) {
    return GraphText.count(n, "episode", "episodes", "эпизод", "эпизода", "эпизодов", ru);
  }

  /** A day with its year: "1 Jan 2015" / "1 янв. 2015" (never "today's year" left out: a start date is a date). */
  public static String fullDate (String day, boolean ru) {
    return GraphText.date(day, "0000", ru);
  }

  /**
   * The header row's lines, whole parts each: "Up to date · 64,000 episodes in memory" / "1 Jan 2015 – 25 Nov". A
   * source read directly has no episodes and no range (the dates the server has for it are not its own).
   */
  public static String headerLines (Source s, String today, boolean ru) {
    String first = status(s.status, ru);
    if (s.isDirect() && s.episodes == 0) return first;
    first += " · " + episodes(s.episodes, ru) + (ru ? " в памяти" : " in memory");
    if (s.episodes == 0) return first;
    String from = GraphText.date(s.oldest, today, ru), to = GraphText.date(s.newest, today, ru);
    if (from != null && to != null) return first + "\n" + from + " – " + to;
    if (to != null) return first + "\n" + (ru ? "новейшее " : "newest ") + to;
    return first;
  }

  public static String behindHeader (boolean ru) {
    return ru ? "Почему отстаёт" : "Why it's behind";
  }

  /** The fix's button: the server's label in English, its own words in Russian. */
  public static String fixLabel (Source s, boolean ru) {
    Fix f = s.behind == null ? null : s.behind.fix;
    if (f == null) return "";
    if (!ru && !f.label.isEmpty()) return f.label;
    boolean sync = s.backup != null && s.backup.isSync();
    switch (f.action) {
      case "memory-on": return ru ? "Включить" : "Turn on";
      case "backup-on": return ru ? (sync ? "Возобновить синхронизацию" : "Возобновить бэкап") : (sync ? "Resume the sync" : "Resume the backup");
      case BACKUP_NOW: return runNow(s.backup, ru);
      case FEED_NOW: return feedNow(ru);
      default: return f.label;
    }
  }

  public static String memoryHeader (boolean ru) {
    return ru ? "Память" : "Memory";
  }

  public static String memorySwitch (boolean ru) {
    return ru ? "Передавать в память" : "Feed into memory";
  }

  /** The switch's line: when it runs, or what off means. */
  public static String memorySwitchLine (Memory m, boolean on, boolean ru) {
    if (!on) return ru ? "На паузе: то, что уже в памяти, остаётся" : "Paused: what is in memory stays";
    return m.schedule.isEmpty() ? (ru ? "Включено" : "On") : schedule(m.schedule, ru);
  }

  public static String scheduleTitle (boolean ru) {
    return ru ? "Расписание" : "Schedule";
  }

  public static String sinceTitle (boolean ru) {
    return ru ? "Помнить с" : "Remember from";
  }

  public static String sinceValue (String since, boolean ru) {
    return since == null ? everything(ru) : fullDate(since, ru);
  }

  public static String everything (boolean ru) {
    return ru ? "Всё" : "Everything";
  }

  public static String sinceQuestion (boolean ru) {
    return ru ? "С какого дня передавать в память?" : "Feed memory from which day?";
  }

  public static String priorityTitle (boolean ru) {
    return ru ? "Приоритет" : "Priority";
  }

  public static String priority (String p, boolean ru) {
    switch (p == null ? "" : p) {
      case "high": return ru ? "Высокий" : "High";
      case "low": return ru ? "Низкий" : "Low";
      case "normal": return ru ? "Обычный" : "Normal";
      default: return p == null ? "" : p;
    }
  }

  /** The priority sheet's question: what a priority does, on lines of whole words at 720 px. */
  public static String priorityQuestion (boolean ru) {
    return lines(ru ? "Что передавать первым при лимите ИИ?\nИсточник ждёт, пока у более важного осталась история."
      : "What goes first under the AI cap?\nA source waits while one above it still has history to feed.", SHEET_LINE);
  }

  public static String lastRunTitle (boolean ru) {
    return ru ? "Последний запуск" : "Last run";
  }

  /** "Running now", "25 Nov, 13:00", "Failed 25 Nov, 13:00: no network". */
  public static String lastRun (Run r, long nowSeconds, ZoneId zone, boolean h24, boolean ru) {
    if (r.running) return ru ? "Идёт сейчас" : "Running now";
    String when = r.at > 0 ? MemoryImportText.when(r.at, nowSeconds, zone, h24, ru) : "";
    if (r.ok) return when.isEmpty() ? (ru ? "Успешно" : "OK") : when;
    String failed = (ru ? "Ошибка" : "Failed") + (when.isEmpty() ? "" : " " + when);
    return r.message.isEmpty() ? failed : failed + ": " + r.message;
  }

  public static String waits (String waitsForTitle, boolean ru) {
    return ru ? "Ждёт источник «" + waitsForTitle + "»: у него приоритет выше"
      : "Waits for " + waitsForTitle + ", which has a higher priority";
  }

  public static String feedNow (boolean ru) {
    return ru ? "Передать сейчас" : "Feed now";
  }

  public static String backupHeader (Backup b, boolean ru) {
    return b != null && b.isSync() ? (ru ? "Синхронизация" : "Sync") : (ru ? "Бэкап" : "Backup");
  }

  public static String backupSwitch (Backup b, boolean ru) {
    return b.isSync() ? (ru ? "Синхронизировать" : "Sync") : (ru ? "Делать бэкап" : "Back up");
  }

  public static String backupSwitchLine (Backup b, boolean on, boolean ru) {
    if (!on) return ru ? "На паузе: сохранённое остаётся" : "Paused: what was saved stays";
    return b.schedule.isEmpty() ? (ru ? "Включено" : "On") : schedule(b.schedule, ru);
  }

  public static String runNow (Backup b, boolean ru) {
    return b != null && b.isSync() ? (ru ? "Синхронизировать сейчас" : "Sync now") : (ru ? "Сделать бэкап сейчас" : "Back up now");
  }

  public static String newestTitle (Backup b, boolean ru) {
    return b.isSync() ? (ru ? "Самый новый день" : "Newest day synced") : (ru ? "Самый новый день в бэкапе" : "Newest day backed up");
  }

  /** A WhatsApp phone's line: "Backed up 20 Nov · needs its 64-digit key". */
  public static String phoneLine (Phone p, String today, boolean ru) {
    String date = GraphText.date(p.backupDate, today, ru);
    String line = date == null ? (ru ? "Бэкапа нет" : "No backup yet") : (ru ? "Бэкап " : "Backed up ") + date;
    return p.needsKey ? line + (ru ? " · нужен его 64-значный ключ" : " · needs its 64-digit key") : line;
  }

  public static String accountsTitle (boolean ru) {
    return ru ? "Аккаунты" : "Accounts";
  }

  public static String scopeHeader (boolean ru) {
    return ru ? "Что входит" : "What's included";
  }

  public static String filterHeader (boolean ru) {
    return ru ? "Фильтр почты" : "Mail filter";
  }

  /** Items shown before a long list folds ("and 15 more"); the mail filter's counts never fold. */
  public static final int SCOPE_ITEMS = 4;

  /** A list longer than [SCOPE_ITEMS]: folded to its first three, a tap shows them all. */
  public static boolean foldable (Scope s) {
    return s.counts.isEmpty() && s.items.size() > SCOPE_ITEMS;
  }

  /**
   * A scope row's lines under its title: its rule, then its items (or the counts by reason), each on its own line; a
   * long list folded unless [expanded]: "Group 1 (30)", …, "and 15 more · tap to show".
   */
  public static String scopeLines (Scope s, boolean expanded, boolean ru) {
    return scopeLines(s, expanded, ru, ROW_LINE);
  }

  /** The same, its rule kept whole in lines of at most [width] characters (the phone's width, [lineWidth]). */
  public static String scopeLines (Scope s, boolean expanded, boolean ru, int width) {
    StringBuilder b = new StringBuilder();
    if (s.rule != null && !s.isParagraph()) b.append(lines(s.rule, width));
    List<String> items = new ArrayList<>();
    if (!s.counts.isEmpty()) {
      for (Count c : s.counts) items.add(c.reason + ": " + GraphText.num(c.threads, ru));
    } else if (foldable(s) && !expanded) {
      items.addAll(s.items.subList(0, SCOPE_ITEMS - 1));
      int more = s.items.size() - (SCOPE_ITEMS - 1);
      items.add(ru ? "и ещё " + more + " · нажмите, чтобы показать" : "and " + more + " more · tap to show");
    } else {
      items.addAll(s.items);
    }
    for (String i : items) {
      if (b.length() > 0) b.append('\n');
      b.append(i);
    }
    if (s.isParagraph()) return lines(s.rule, width) + (b.length() > 0 ? "\n" + b : "");
    return b.toString();
  }

  /** A scope row's title: "Groups of up to 25 people · 87"; a paragraph's is its label, and its rule the lines. */
  public static String scopeTitle (Scope s) {
    return scopeTitle(s, null, false);
  }

  /** The same, a value that is a day in words: "Last export · 16 Nov". */
  public static String scopeTitle (Scope s, String today, boolean ru) {
    String v = s.value.matches("\\d{4}-\\d{2}-\\d{2}") ? GraphText.date(s.value, today, ru) : s.value;
    return v.isEmpty() ? s.label : s.label + " · " + v;
  }

  /** The widest line of a row's grey lines (and a note's) that fits a 360 dp phone: kept whole by [lines]. */
  public static final int ROW_LINE = 44;

  /**
   * How many characters a row's grey lines (or a note) hold on a screen [dp] wide, a little under what fits (measured
   * on the emulator: 46 at 360 dp, 52 at 411 dp), so [lines] never leaves a line to be broken again: 43 at 360 dp, 50 at
   * 411 dp. [sheet]: an options sheet's text, which has more padding (39 and 46).
   */
  public static int lineWidth (int dp, boolean sheet) {
    int w = sheet ? (int) ((dp - 70) / 7.4) : (int) ((dp - 48) / 7.2);
    return Math.max(32, Math.min(sheet ? 64 : 72, w));
  }

  public static String namespacesHeader (boolean ru) {
    return ru ? "Пространства вне источников" : "Namespaces outside your sources";
  }

  /** "19 episodes · last written 2026-10-02" / "«A test note», «Another»". */
  public static String namespaceLines (Namespace n, boolean ru) {
    String first = episodes(n.episodes, ru) + (n.detail.isEmpty() ? "" : " · " + n.detail);
    if (n.examples.isEmpty()) return first;
    StringBuilder b = new StringBuilder(first).append('\n');
    for (int i = 0; i < n.examples.size(); i++) {
      if (i > 0) b.append(", ");
      b.append('«').append(n.examples.get(i)).append('»');
    }
    return b.toString();
  }

  public static String connectionHeader (boolean ru) {
    return ru ? "Вход" : "Sign-in";
  }

  public static String connectionLine (boolean ru) {
    return ru ? "Настройки ▸ Подключения" : "Settings ▸ Connections";
  }

  public static String uploadHeader (boolean ru) {
    return ru ? "Новые данные" : "New data";
  }

  public static String uploadTitle (Upload u, boolean ru) {
    return "timeline".equals(u.kind) ? (ru ? "Добавить экспорт Хронологии…" : "Add Timeline export…") : (ru ? "Добавить файл…" : "Add a file…");
  }

  /** The chat message the export goes with (he sends it himself). */
  public static String uploadMessage (Upload u, boolean ru) {
    return "timeline".equals(u.kind) ? (ru ? "Экспорт Хронологии Google Карт для памяти." : "My Google Maps Timeline export, for memory.") : "";
  }

  public static String notesHeader (boolean ru) {
    return ru ? "Об этом источнике" : "About this source";
  }

  public static String namespacesNote (boolean ru) {
    return ru ? "Нажмите на пространство, чтобы удалить его из памяти." : "Tap a namespace to remove it from memory.";
  }

  /**
   * A sheet's text broken into lines of at most [max] characters, never leaving one word alone on the last line of a
   * paragraph. Telegram X's sheets break even at no-break spaces, so lines are kept whole by their length: [SHEET_LINE]
   * fits the narrowest phone (360 dp), and a line that fits is never broken again.
   */
  public static String lines (String text, int max) {
    StringBuilder out = new StringBuilder();
    for (String para : text.split("\n")) {
      if (out.length() > 0) out.append('\n');
      List<StringBuilder> ls = new ArrayList<>();
      for (String w : para.trim().split(" +")) {
        if (w.isEmpty()) continue;
        StringBuilder cur = ls.isEmpty() ? null : ls.get(ls.size() - 1);
        if (cur == null || cur.length() + 1 + w.length() > max) ls.add(new StringBuilder(w));
        else cur.append(' ').append(w);
      }
      int n = ls.size();
      if (n >= 2 && ls.get(n - 1).indexOf(" ") < 0) {
        // one word alone: the line above gives it its last word
        StringBuilder prev = ls.get(n - 2);
        int cut = prev.lastIndexOf(" ");
        if (cut > 0) {
          ls.get(n - 1).insert(0, prev.substring(cut + 1) + " ");
          prev.setLength(cut);
        }
      }
      for (int i = 0; i < n; i++) {
        if (i > 0) out.append('\n');
        out.append(ls.get(i));
      }
    }
    return out.toString();
  }

  /** The widest line of a sheet's text that fits a 360 dp phone in Telegram X's sheet font. */
  public static final int SHEET_LINE = 38;

  public static String dangerHeader (boolean ru) {
    return ru ? "Опасная зона" : "Danger zone";
  }

  public static String removeTitle (boolean ru) {
    return ru ? "Удалить из памяти" : "Remove from memory";
  }

  public static String removeAction (boolean ru) {
    return ru ? "Удалить" : "Remove";
  }

  /** What removing does, under the danger zone's row. */
  public static String removeNote (Source s, boolean ru) {
    String n = episodes(s.episodes, ru);
    if (s.backup != null) return ru ? "Удаляет " + n + " из памяти. Бэкап остаётся." : "Takes its " + n + " out of memory. The backup stays.";
    return ru ? "Удаляет " + n + " из памяти." : "Takes its " + n + " out of memory.";
  }

  /**
   * The confirmation, with the count he sees: "Remove 64,000 episodes of Telegram from memory? Feeding stops. The backup
   * is kept: turning feeding back on feeds it all again, which takes time and AI budget." Each sentence only where it is
   * true: feeding stops only for a source fed by a job; a backup is kept only where there is one.
   */
  public static String removeQuestion (Source s, boolean ru) {
    String name = title(s, ru);
    StringBuilder b = new StringBuilder(ru ? "Удалить " + episodes(s.episodes, true) + " источника «" + name + "» из памяти?"
      : "Remove " + episodes(s.episodes, false) + " of " + name + " from memory?");
    boolean fed = s.memory != null && s.memory.on != null;
    if (fed) b.append(ru ? " Передача в память остановится." : " Feeding stops.");
    if (s.backup != null) {
      b.append(ru ? " Бэкап сохранится: если снова включить передачу, всё передастся заново, а это время и бюджет ИИ."
        : " The backup is kept: turning feeding back on feeds it all again, which takes time and AI budget.");
    } else if (fed) {
      b.append(ru ? " Если снова включить передачу, всё передастся заново, а это время и бюджет ИИ."
        : " Turning feeding back on feeds it all again, which takes time and AI budget.");
    } else {
      b.append(ru ? " Вернуть их можно, только передав заново вручную." : " They come back only when fed again by hand.");
    }
    return b.toString();
  }

  public static String removeNamespaceQuestion (Namespace n, boolean ru) {
    return ru ? "Удалить " + episodes(n.episodes, true) + " из пространства «" + n.ns + "»? Они удаляются из графа насовсем: бэкапа у них нет."
      : "Remove " + episodes(n.episodes, false) + " in " + n.ns + " from memory? They are deleted from the graph for good: there is no backup of them.";
  }

  public static String actionName (String action, Backup b, boolean ru) {
    switch (action) {
      case BACKUP_NOW: return runNow(b, ru);
      case FEED_NOW: return feedNow(ru);
      default: return ru ? "Удаление из памяти" : "Removing from memory";
    }
  }

  /** "Back up now: queued, starts within a minute" / "…: running" / "…: done at 10:04" / "…: failed: <why>". */
  public static String actionLine (String action, Action a, Backup b, long nowSeconds, ZoneId zone, boolean h24, boolean ru) {
    String name = actionName(action, b, ru) + ": ";
    switch (a.state) {
      case "queued": return name + (ru ? "в очереди, начнётся в течение минуты" : "queued, starts within a minute");
      case "running": return name + (ru ? "идёт…" : "running…");
      case "done": return name + (ru ? "готово " : "done ") + MemoryImportText.when(a.at, nowSeconds, zone, h24, ru)
        + (a.message.isEmpty() ? "" : " · " + a.message);
      case "failed": return name + (ru ? "не удалось" : "failed") + (a.message.isEmpty() ? "" : ": " + a.message);
      default: return name + a.state;
    }
  }

  public static boolean actionFailed (Action a) {
    return "failed".equals(a.state);
  }

  private static final Pattern DAILY = Pattern.compile("daily at (\\d{1,2}:\\d{2})");
  private static final Pattern EVERY = Pattern.compile("every (\\d+) (minute|minutes|hour|hours)");

  /** The server's schedule in the app's language: "daily at 13:00" → "ежедневно в 13:00"; others as they are. */
  public static String schedule (String s, boolean ru) {
    if (s == null) return "";
    if (!ru) return s;
    Matcher m = DAILY.matcher(s);
    if (m.matches()) return "ежедневно в " + m.group(1);
    if ("hourly".equals(s)) return "каждый час";
    m = EVERY.matcher(s);
    if (m.matches()) {
      long n = Long.parseLong(m.group(1));
      boolean minutes = m.group(2).startsWith("minute");
      return GraphText.ru(n, "каждую", "каждые", "каждые") + " " + n + " " + (minutes ? GraphText.ru(n, "минуту", "минуты", "минут") : GraphText.ru(n, "час", "часа", "часов"));
    }
    return s;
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
