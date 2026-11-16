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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Background work: tasks the bot hands to sub-agents for a chat ("it's running, I'll send the file"), from the
 * gateway's {@code background} events and its {@code GET /api/v1/background}, {@code GET /api/v1/chats/:id/background}
 * snapshots (docs/API.md "Background work"; labels already sanitized there). Only top-level tasks are kept (a task's
 * status and steps include its helpers). Kept in a small file too, so a restarted app shows its running cards and its
 * "Done · 18 min" rows before the gateway answers. Never messages, never notifications.
 */
// feature: chat.background_work
public final class BackgroundWork {
  private BackgroundWork () { }

  public static final String RUNNING = "running", DONE = "done", FAILED = "failed", CANCELLED = "cancelled";
  /** Tasks kept per chat (newest). */
  static final int KEEP_PER_CHAT = 20;

  public static final class Item {
    public String id = "", title = "", model = "", modelLabel = "", thinking = "", status = RUNNING, error = "", resultSummary = "";
    public long chatId, startedAt, endedAt, elapsedMs;
    public int stepCount;
    public boolean canCancel;
    /** The current step (null when none or finished); its helper's title, if a helper does it. */
    public ThinkingSteps.Step step;
    public String stepHelper = "";
    /** Steps oldest first; for a helper's step its title is in {@link #helperOf}. */
    public final List<ThinkingSteps.Step> steps = new ArrayList<>();
    public final Map<String, String> helperOf = new HashMap<>();
    public final List<String> files = new ArrayList<>();
    /** When this device got it (a running card counts on from {@link #startedAt}, or from here without one). */
    public long receivedAt;

    public boolean running () { return RUNNING.equals(status); }
    public boolean failed () { return FAILED.equals(status); }
    public boolean cancelled () { return CANCELLED.equals(status); }
  }

  // --- JSON (the gateway's Background snapshot; also the stored form) ---

  /** A gateway snapshot; null for a helper (parentId set) or one without id or chat. */
  public static Item parse (JSONObject o) {
    if (o == null || o.optString("id", "").isEmpty() || o.optLong("chatId") == 0) return null;
    if (!o.isNull("parentId") && !o.optString("parentId", "").isEmpty()) return null;
    Item it = new Item();
    it.id = o.optString("id");
    it.chatId = o.optLong("chatId");
    it.title = clip(str(o, "title"), 80);
    if (it.title.isEmpty()) it.title = "Background task";
    it.model = str(o, "model");
    it.modelLabel = clip(str(o, "modelLabel"), 30);
    it.thinking = clip(str(o, "thinking"), 20);
    String st = str(o, "status");
    it.status = DONE.equals(st) || FAILED.equals(st) || CANCELLED.equals(st) ? st : RUNNING;
    it.startedAt = o.optLong("startedAt");
    it.endedAt = o.isNull("endedAt") ? 0 : o.optLong("endedAt");
    it.elapsedMs = Math.max(0, o.optLong("elapsedMs"));
    it.stepCount = Math.max(0, o.optInt("stepCount"));
    it.canCancel = o.optBoolean("canCancel", false) && it.running();
    it.error = clip(str(o, "error"), 160);
    it.receivedAt = o.optLong("receivedAt", System.currentTimeMillis());
    JSONObject step = o.optJSONObject("step");
    if (step != null && it.running()) {
      it.step = step(step, "current");
      it.stepHelper = clip(str(step, "helper"), 60);
    }
    JSONArray arr = o.optJSONArray("steps");
    for (int i = 0; arr != null && i < arr.length() && i < 60; i++) {
      JSONObject s = arr.optJSONObject(i);
      if (s == null) continue;
      ThinkingSteps.Step st2 = step(s, "s" + i);
      it.steps.add(st2);
      String helper = clip(str(s, "helper"), 60);
      if (!helper.isEmpty()) it.helperOf.put(st2.id, helper);
    }
    JSONObject result = o.optJSONObject("result");
    if (result != null && DONE.equals(it.status)) {
      it.resultSummary = clip(str(result, "summary"), 220);
      JSONArray files = result.optJSONArray("files");
      for (int i = 0; files != null && i < files.length() && i < 5; i++) {
        JSONObject f = files.optJSONObject(i);
        String name = f != null ? clip(str(f, "name"), 80) : "";
        if (!name.isEmpty()) it.files.add(name);
      }
    }
    return it;
  }

  private static ThinkingSteps.Step step (JSONObject s, String fallbackId) {
    ThinkingSteps.Step st = new ThinkingSteps.Step();
    st.id = s.optString("id", fallbackId);
    st.kind = s.optString("kind", "tool");
    st.label = clip(str(s, "label"), 80);
    st.summary = clip(str(s, "summary"), 120);
    st.startedAt = s.optLong("startedAt");
    st.endedAt = s.isNull("endedAt") ? 0 : s.optLong("endedAt");
    String status = s.optString("status", "running");
    st.status = "done".equals(status) || "failed".equals(status) ? status : "running";
    return st;
  }

  /** {@code {"items": [Background]}} (the REST snapshots) → the top-level tasks in it. */
  public static List<Item> parseList (String json) {
    List<Item> out = new ArrayList<>();
    try {
      JSONArray arr = new JSONObject(json).optJSONArray("items");
      for (int i = 0; arr != null && i < arr.length(); i++) {
        Item it = parse(arr.optJSONObject(i));
        if (it != null) out.add(it);
      }
    } catch (Exception ignored) { }
    return out;
  }

  public static JSONObject toJson (Item it) {
    JSONObject o = new JSONObject();
    try {
      o.put("id", it.id).put("chatId", it.chatId).put("title", it.title).put("model", it.model).put("modelLabel", it.modelLabel)
        .put("thinking", it.thinking).put("status", it.status).put("startedAt", it.startedAt).put("endedAt", it.endedAt)
        .put("elapsedMs", it.elapsedMs).put("stepCount", it.stepCount).put("canCancel", it.canCancel).put("error", it.error)
        .put("receivedAt", it.receivedAt);
      if (it.step != null) o.put("step", stepJson(it.step).put("helper", it.stepHelper));
      JSONArray arr = new JSONArray();
      for (ThinkingSteps.Step s : it.steps) {
        JSONObject j = stepJson(s);
        String h = it.helperOf.get(s.id);
        if (h != null) j.put("helper", h);
        arr.put(j);
      }
      o.put("steps", arr);
      if (DONE.equals(it.status)) {
        JSONArray files = new JSONArray();
        for (String f : it.files) files.put(new JSONObject().put("name", f));
        o.put("result", new JSONObject().put("summary", it.resultSummary).put("files", files));
      }
    } catch (JSONException ignored) { }
    return o;
  }

  private static JSONObject stepJson (ThinkingSteps.Step s) throws JSONException {
    return new JSONObject().put("id", s.id).put("kind", s.kind).put("label", s.label).put("summary", s.summary)
      .put("startedAt", s.startedAt).put("endedAt", s.endedAt).put("status", s.status);
  }

  private static String str (JSONObject o, String k) {
    return o.isNull(k) ? "" : o.optString(k, "");
  }

  private static String clip (String s, int max) {
    s = s == null ? "" : s.replaceAll("[\\u0000-\\u001f]+", " ").trim();
    return s.length() > max ? s.substring(0, max - 1) + "…" : s;
  }

  // --- the hub ---

  public interface Listener {
    /** Something about [chatId]'s background work changed. Any thread. */
    void onBackgroundChanged (long chatId);
  }

  private static final List<Listener> listeners = new CopyOnWriteArrayList<>();
  /** id → task, in arrival order. */
  private static final LinkedHashMap<String, Item> items = new LinkedHashMap<>();
  /** The gateway's Chat.backgroundRunning per chat (the list line before any task arrived). */
  private static final Map<Long, Integer> chatCounts = new HashMap<>();
  private static File storage;
  private static boolean loaded = true;

  public static void addListener (Listener l) { listeners.add(l); }
  public static void removeListener (Listener l) { listeners.remove(l); }

  /** Where tasks are kept (set once at start-up); loads what is there. */
  public static synchronized void setStorage (File file) {
    storage = file;
    loaded = false;
    load();
  }

  private static void load () {
    if (loaded) return;
    loaded = true;
    items.clear();
    File f = storage;
    if (f == null || !f.exists()) return;
    try {
      JSONArray arr = new JSONArray(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
      for (int i = 0; i < arr.length(); i++) {
        Item it = parse(arr.optJSONObject(i));
        if (it != null) items.put(it.id, it);
      }
    } catch (Exception ignored) {
      // A damaged file only loses old rows; the gateway's snapshot brings them back.
    }
  }

  private static void save () {
    File f = storage;
    if (f == null) return;
    JSONArray arr = new JSONArray();
    for (Item it : items.values()) arr.put(toJson(it));
    File tmp = new File(f.getPath() + ".tmp");
    try (FileOutputStream out = new FileOutputStream(tmp)) {
      out.write(arr.toString().getBytes(StandardCharsets.UTF_8));
      out.getFD().sync();
    } catch (Exception e) {
      return;
    }
    //noinspection ResultOfMethodCallIgnored
    tmp.renameTo(f);
  }

  /** One snapshot (a live event). Returns whether the chat's list line ("working in background…") changed. */
  public static boolean update (Item it) {
    if (it == null) return false;
    boolean before;
    synchronized (BackgroundWork.class) {
      load();
      before = working(it.chatId);
      items.put(it.id, it);
      trim(it.chatId);
      save();
    }
    notify(it.chatId);
    return before != working(it.chatId);
  }

  /**
   * A chat's whole list (GET /api/v1/chats/:id/background): what it does not name is gone (another device's
   * deleted chat, an old row). Returns whether the list line changed.
   */
  public static boolean replaceChat (long chatId, List<Item> list) {
    boolean before;
    synchronized (BackgroundWork.class) {
      load();
      before = working(chatId);
      items.values().removeIf((i) -> i.chatId == chatId);
      for (Item it : list) if (it != null && it.chatId == chatId) items.put(it.id, it);
      trim(chatId);
      save();
    }
    notify(chatId);
    return before != working(chatId);
  }

  /**
   * The account's running and recent tasks (GET /api/v1/background, on every (re)connect): adds and updates them; a
   * task this device still shows running that is not there any more ended while it was away (its chat's own list,
   * fetched when the chat opens, says how). Returns the chats whose list line changed.
   */
  public static List<Long> merge (List<Item> list) {
    List<Long> touched = new ArrayList<>();
    Map<Long, Boolean> before = new HashMap<>();
    synchronized (BackgroundWork.class) {
      load();
      java.util.Set<String> seen = new java.util.HashSet<>();
      for (Item it : list) if (it != null) seen.add(it.id);
      for (Item it : items.values()) before.putIfAbsent(it.chatId, working(it.chatId));
      for (Item it : list) if (it != null) before.putIfAbsent(it.chatId, working(it.chatId));
      for (Item it : items.values()) {
        if (it.running() && !seen.contains(it.id)) {
          it.status = DONE;
          it.canCancel = false;
          it.step = null;
          if (it.endedAt == 0) it.endedAt = Math.max(it.startedAt, System.currentTimeMillis());
        }
      }
      for (Item it : list) if (it != null) items.put(it.id, it);
      for (Long chatId : before.keySet()) trim(chatId);
      save();
    }
    for (Map.Entry<Long, Boolean> e : before.entrySet()) {
      notify(e.getKey());
      if (e.getValue() != working(e.getKey())) touched.add(e.getKey());
    }
    return touched;
  }

  /** The gateway's count for a chat (Chat.backgroundRunning). Returns whether the list line changed. */
  public static boolean setChatCount (long chatId, int running) {
    boolean before, after;
    synchronized (BackgroundWork.class) {
      before = working(chatId);
      if (running > 0) chatCounts.put(chatId, running); else chatCounts.remove(chatId);
      after = working(chatId);
    }
    if (before != after) notify(chatId);
    return before != after;
  }

  private static void trim (long chatId) {
    List<Item> of = new ArrayList<>();
    for (Item it : items.values()) if (it.chatId == chatId) of.add(it);
    if (of.size() <= KEEP_PER_CHAT) return;
    Collections.sort(of, (a, b) -> Long.compare(a.startedAt, b.startedAt));
    for (int i = 0; i < of.size() - KEEP_PER_CHAT; i++) {
      if (!of.get(i).running()) items.remove(of.get(i).id);
    }
  }

  private static void notify (long chatId) {
    for (Listener l : listeners) {
      try {
        l.onBackgroundChanged(chatId);
      } catch (Throwable ignored) { }
    }
  }

  /** Running tasks of a chat, oldest first. */
  public static synchronized List<Item> running (long chatId) {
    load();
    List<Item> out = new ArrayList<>();
    for (Item it : items.values()) if (it.chatId == chatId && it.running()) out.add(it);
    Collections.sort(out, (a, b) -> Long.compare(a.startedAt, b.startedAt));
    return out;
  }

  /** Finished tasks of a chat, by when they ended. */
  public static synchronized List<Item> finished (long chatId) {
    load();
    List<Item> out = new ArrayList<>();
    for (Item it : items.values()) if (it.chatId == chatId && !it.running()) out.add(it);
    Collections.sort(out, (a, b) -> Long.compare(a.endedAt, b.endedAt));
    return out;
  }

  /** Every task kept (the demo server answers with them). */
  public static synchronized List<Item> all () {
    load();
    return new ArrayList<>(items.values());
  }

  public static synchronized Item get (String id) {
    load();
    return items.get(id);
  }

  /** The chat list shows "working in background…": a task of the chat runs (or the gateway says so). */
  public static synchronized boolean working (long chatId) {
    load();
    for (Item it : items.values()) if (it.chatId == chatId && it.running()) return true;
    Integer n = chatCounts.get(chatId);
    return n != null && n > 0;
  }

  /** A chat was deleted: forget its tasks. */
  public static void forgetChat (long chatId) {
    synchronized (BackgroundWork.class) {
      load();
      chatCounts.remove(chatId);
      if (items.values().removeIf((i) -> i.chatId == chatId)) save();
    }
    notify(chatId);
  }

  /** Signed out: nothing of the account stays. */
  public static void clear () {
    synchronized (BackgroundWork.class) {
      items.clear();
      chatCounts.clear();
      save();
    }
  }

  /** Tests only. */
  static synchronized void reset () {
    items.clear();
    chatCounts.clear();
    storage = null;
    loaded = true;
    listeners.clear();
  }

  // --- wording ---

  /** "45 s", "18 min", "1 h 5 min". */
  public static String duration (long ms, boolean ru) {
    long s = Math.max(1, Math.round(ms / 1000.0));
    if (s < 60) return s + (ru ? " с" : " s");
    long m = s / 60;
    if (m < 60) return m + (ru ? " мин" : " min");
    long h = m / 60, rest = m % 60;
    return h + (ru ? " ч" : " h") + (rest > 0 ? " " + rest + (ru ? " мин" : " min") : "");
  }

  /** How long a task has run (to [now] while running, to its end afterwards). */
  public static long elapsedMs (Item it, long now) {
    if (!it.running()) return it.endedAt > 0 && it.startedAt > 0 ? Math.max(0, it.endedAt - it.startedAt) : it.elapsedMs;
    long start = it.startedAt > 0 ? Math.min(it.startedAt, now) : it.receivedAt;
    return Math.max(0, now - start);
  }

  /** A running card's clock: "6:12", "1:02:40". */
  public static String clock (Item it, long now) {
    long s = elapsedMs(it, now) / 1000;
    if (s >= 3600) return String.format(java.util.Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
    return String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60);
  }

  /** What a running card says it does now: the current step (a thinking step's summary) + "…". */
  public static String currentText (Item it, boolean ru) {
    ThinkingSteps.Step s = it.step;
    String t;
    if (s == null) t = ru ? "Работает" : "Working";
    else if ("thinking".equals(s.kind)) t = !s.summary.isEmpty() ? s.summary : (ru ? "Думает" : "Thinking");
    else t = s.label.isEmpty() ? (ru ? "Работает" : "Working") : s.label;
    return t.replaceAll("[.…]+$", "") + "…";
  }

  /** The card's small line: "Fable 5.2 · high · 12 steps". */
  public static String meta (Item it, boolean ru) {
    List<String> parts = new ArrayList<>();
    if (!it.modelLabel.isEmpty()) parts.add(it.modelLabel);
    else if (!it.model.isEmpty()) parts.add(it.model);
    if (!it.thinking.isEmpty()) parts.add(it.thinking);
    if (it.stepCount > 0) parts.add(ThinkingSteps.stepsCount(it.stepCount, ru));
    return String.join(" · ", parts);
  }

  /** A finished task's one line: "Done · 18 min", "Failed: why", "Stopped · 3 min". */
  public static String finishedLine (Item it, boolean ru) {
    long ms = elapsedMs(it, System.currentTimeMillis());
    if (it.failed()) return (ru ? "Не удалось: " : "Failed: ") + (it.error.isEmpty() ? (ru ? "ошибка" : "an error") : it.error);
    if (it.cancelled()) return (ru ? "Остановлено · " : "Stopped · ") + duration(ms, ru);
    return (ru ? "Готово · " : "Done · ") + duration(ms, ru);
  }

  /** The chat list's line while the chat works in the background. */
  public static String listLine (boolean ru) {
    return ru ? "работает в фоне…" : "working in background…";
  }

  /** The chat header's subtitle: "working · 6 min" (from the oldest running task), or null when nothing runs. */
  public static String headerLine (long chatId, long now, boolean ru) {
    List<Item> run = running(chatId);
    if (run.isEmpty()) return working(chatId) ? (ru ? "работает…" : "working…") : null;
    long ms = elapsedMs(run.get(0), now);
    long min = Math.max(1, ms / 60_000);
    String d = min < 60 ? min + (ru ? " мин" : " min") : duration(ms, ru);
    return (ru ? "работает · " : "working · ") + d;
  }

  /**
   * Where a finished task's row goes in the chat: under the newest message dated at or before its end. [dateSec] is a
   * message's date, [newerDateSec] the date of the message right after it (-1 when it is the newest).
   */
  public static boolean rowAfter (Item it, long dateSec, long newerDateSec) {
    long end = it.endedAt > 0 ? it.endedAt : it.startedAt;
    return dateSec * 1000L <= end && (newerDateSec < 0 || newerDateSec * 1000L > end);
  }

  // --- demo (offline server "demo"; emulator captures) ---

  /**
   * The demo tasks of a chat at [now]: one running for [runningMs] (an orchestrator with a helper reading meetings),
   * and, when [withFinished], one done 18 min long and one failed, ended before [now].
   */
  public static List<Item> demo (long chatId, long now, long runningMs, boolean withFinished, boolean ru) {
    List<Item> out = new ArrayList<>();
    Item r = new Item();
    r.id = "bg_demo_running";
    r.chatId = chatId;
    r.title = ru ? "Материал для Orchard" : "Orchard research";
    r.model = "claude-fable-5-2";
    r.modelLabel = "Fable 5.2";
    r.thinking = "high";
    r.startedAt = now - runningMs;
    r.receivedAt = r.startedAt;
    r.canCancel = true;
    String helper = ru ? "Ноябрьские встречи" : "November meetings";
    String[][] steps = {
      {"thinking", ru ? "Думает" : "Thinking", ru ? "Нужны цитаты для слайдов про повестку и бюджет" : "You want quotes for the agenda and budget slides"},
      {"memory", ru ? "Ищу во встречах «Orchard»" : "Searching your meetings for “Orchard”", ""},
      {"agent", ru ? "Запускаю помощника: Ноябрьские встречи" : "Starting a helper: November meetings", ""},
      {"note", ru ? "Читаю «2026-11-05 Orchard intro»" : "Reading “2026-11-05 Orchard intro”", ""},
      {"note", ru ? "Читаю «2026-11-12 Orchard follow-up»" : "Reading “2026-11-12 Orchard follow-up”", ""},
    };
    long t = r.startedAt;
    for (int i = 0; i < steps.length; i++) {
      ThinkingSteps.Step s = new ThinkingSteps.Step();
      s.id = "b" + (i + 1);
      s.kind = steps[i][0];
      s.label = steps[i][1];
      s.summary = steps[i][2];
      s.startedAt = t;
      t += Math.max(1000, runningMs / (steps.length + 1));
      boolean last = i == steps.length - 1;
      s.endedAt = last ? 0 : t;
      s.status = last ? "running" : "done";
      r.steps.add(s);
      if (i >= 3) r.helperOf.put(s.id, helper);
    }
    r.step = r.steps.get(r.steps.size() - 1);
    r.stepHelper = helper;
    r.stepCount = 14;
    out.add(r);
    if (withFinished) {
      Item d = new Item();
      d.id = "bg_demo_done";
      d.chatId = chatId;
      d.title = ru ? "Сводка писем за неделю" : "Weekly inbox digest";
      d.modelLabel = "Opus 5.5";
      d.status = DONE;
      d.startedAt = now - runningMs - 40 * 60_000L;
      d.endedAt = d.startedAt + 18 * 60_000L;
      d.stepCount = 9;
      d.resultSummary = ru ? "Собрал 12 писем, 3 требуют ответа." : "Collected 12 threads, 3 need a reply.";
      d.files.add("Weekly digest.md");
      d.receivedAt = d.endedAt;
      out.add(d);
      Item f = new Item();
      f.id = "bg_demo_failed";
      f.chatId = chatId;
      f.title = ru ? "Расшифровка звонка" : "Call transcript";
      f.modelLabel = "Fable 5.2";
      f.status = FAILED;
      f.error = ru ? "Модель отклонила запрос (400)" : "LLM request rejected (400)";
      f.startedAt = now - runningMs - 15 * 60_000L;
      f.endedAt = f.startedAt + 3_000L;
      f.receivedAt = f.endedAt;
      out.add(f);
    }
    return out;
  }
}
