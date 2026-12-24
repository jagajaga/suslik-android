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
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * "Thinking steps": what the bot does during a turn (the gateway's {@code activity} events, labels already sanitized
 * there). One {@link Run} per turn: the live one per chat while the bot works, and finished ones kept per reply
 * message (in a small file, so "Thought for 23 s" and "Show steps" survive scrolling and restarts). Never messages,
 * never notifications.
 */
public final class ThinkingSteps {
  private ThinkingSteps () { }

  public static final String WORKING = "working", ANSWERING = "answering", DONE = "done";

  public static final class Step {
    public String id = "", kind = "tool", label = "", summary = "", status = "running";
    public long startedAt, endedAt;

    public boolean running () { return "running".equals(status); }
    public boolean failed () { return "failed".equals(status); }
  }

  public static final class Run {
    public long chatId;
    public String runId = "";
    public String phase = WORKING;
    public long startedAt, endedAt, answerAt, thoughtMs;
    /** Gateway id of the reply the steps belong to (0 while unknown). */
    public long messageId;
    public final List<Step> steps = new ArrayList<>();
    /** When this device got the run (elapsed time keeps counting from the server's start, clock skew aside). */
    public long receivedAt;

    public boolean working () { return WORKING.equals(phase); }
    public boolean done () { return DONE.equals(phase); }

    /** The step on screen: the newest one running, else the newest. */
    public Step current () {
      for (int i = steps.size() - 1; i >= 0; i--) if (steps.get(i).running()) return steps.get(i);
      return steps.isEmpty() ? null : steps.get(steps.size() - 1);
    }
  }

  // --- JSON (the gateway's activity snapshot; also the stored form) ---

  public static Run parse (JSONObject o) {
    Run r = new Run();
    r.chatId = o.optLong("chatId");
    r.runId = o.optString("runId", "");
    String phase = o.optString("phase", WORKING);
    r.phase = DONE.equals(phase) || ANSWERING.equals(phase) ? phase : WORKING;
    r.startedAt = o.optLong("startedAt");
    r.endedAt = o.optLong("endedAt");
    r.answerAt = o.optLong("answerAt");
    r.thoughtMs = Math.max(0, o.optLong("thoughtMs"));
    r.messageId = o.optLong("messageId");
    r.receivedAt = o.optLong("receivedAt", System.currentTimeMillis());
    JSONArray arr = o.optJSONArray("steps");
    for (int i = 0; arr != null && i < arr.length() && i < 60; i++) {
      JSONObject s = arr.optJSONObject(i);
      if (s == null) continue;
      Step st = new Step();
      st.id = s.optString("id", "s" + i);
      st.kind = s.optString("kind", "tool");
      st.label = clip(s.optString("label", ""), 80);
      st.summary = clip(s.optString("summary", ""), 120);
      st.startedAt = s.optLong("startedAt");
      st.endedAt = s.optLong("endedAt");
      String status = s.optString("status", "running");
      st.status = "done".equals(status) || "failed".equals(status) ? status : "running";
      r.steps.add(st);
    }
    return r;
  }

  public static JSONObject toJson (Run r) {
    JSONObject o = new JSONObject();
    try {
      o.put("chatId", r.chatId).put("runId", r.runId).put("phase", r.phase).put("startedAt", r.startedAt)
        .put("endedAt", r.endedAt).put("answerAt", r.answerAt).put("thoughtMs", r.thoughtMs).put("messageId", r.messageId)
        .put("receivedAt", r.receivedAt);
      JSONArray arr = new JSONArray();
      for (Step s : r.steps) {
        arr.put(new JSONObject().put("id", s.id).put("kind", s.kind).put("label", s.label).put("summary", s.summary)
          .put("startedAt", s.startedAt).put("endedAt", s.endedAt).put("status", s.status));
      }
      o.put("steps", arr);
    } catch (JSONException ignored) { }
    return o;
  }

  private static String clip (String s, int max) {
    s = s == null ? "" : s.replaceAll("[\\u0000-\\u001f]+", " ").trim();
    return s.length() > max ? s.substring(0, max - 1) + "…" : s;
  }

  // --- the hub: live runs per chat, finished runs per reply ---

  public interface Listener {
    /** Any thread. */
    void onRun (Run run);
    /** The stream reconnected and the chat's live run is forgotten; one still at work comes with the replay. Any thread. */
    default void onDropped (long chatId) { }
  }

  private static final List<Listener> listeners = new CopyOnWriteArrayList<>();
  /** chatId → the newest run of the chat (live, or finished in this process). */
  private static final Map<Long, Run> latest = new LinkedHashMap<>();
  /** "chatId:messageId" → finished run, oldest first (trimmed to {@link #KEEP}). */
  private static final LinkedHashMap<String, Run> byMessage = new LinkedHashMap<>();
  static final int KEEP = 300;
  private static File storage;
  private static boolean loaded;

  public static void addListener (Listener l) { listeners.add(l); }
  public static void removeListener (Listener l) { listeners.remove(l); }

  /** Where finished runs are kept (set once at start-up); loads what is there. */
  public static synchronized void setStorage (File file) {
    storage = file;
    loaded = false;
    load();
  }

  private static void load () {
    if (loaded) return;
    loaded = true;
    byMessage.clear();
    File f = storage;
    if (f == null || !f.exists()) return;
    try {
      JSONArray arr = new JSONArray(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
      for (int i = 0; i < arr.length(); i++) {
        JSONObject o = arr.optJSONObject(i);
        if (o == null) continue;
        Run r = parse(o);
        if (r.messageId != 0) byMessage.put(key(r.chatId, r.messageId), r);
      }
    } catch (Exception ignored) {
      // A damaged file only loses the old "Thought for" lines.
    }
  }

  private static void save () {
    File f = storage;
    if (f == null) return;
    JSONArray arr = new JSONArray();
    for (Run r : byMessage.values()) arr.put(toJson(r));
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

  private static String key (long chatId, long messageId) {
    return chatId + ":" + messageId;
  }

  /** A snapshot from the gateway (or the demo). Older snapshots of a run already finished are ignored. */
  public static void update (Run run) {
    synchronized (ThinkingSteps.class) {
      load();
      Run prev = latest.get(run.chatId);
      if (prev != null && prev.runId.equals(run.runId) && prev.done() && !run.done()) return;
      if (prev != null && !prev.runId.equals(run.runId) && !prev.done() && run.done() && run.startedAt < prev.startedAt) {
        // A late final of an older turn: keep it for its reply only.
      } else {
        latest.put(run.chatId, run);
      }
      if (run.done() && run.messageId != 0 && !run.steps.isEmpty()) {
        byMessage.remove(key(run.chatId, run.messageId));
        byMessage.put(key(run.chatId, run.messageId), run);
        while (byMessage.size() > KEEP) byMessage.remove(byMessage.keySet().iterator().next());
        save();
      }
    }
    for (Listener l : listeners) {
      try {
        l.onRun(run);
      } catch (Throwable ignored) { }
    }
  }

  /** The chat's run while the bot works on it (working or answering), else null. */
  public static synchronized Run live (long chatId) {
    Run r = latest.get(chatId);
    return r != null && !r.done() ? r : null;
  }

  /** The chat's newest run in this process (live or just finished), else null. */
  public static synchronized Run latest (long chatId) {
    return latest.get(chatId);
  }

  /** "thinking…" instead of "typing…": the bot is on steps, not writing the reply yet. */
  public static synchronized boolean isThinking (long chatId) {
    Run r = latest.get(chatId);
    return r != null && r.working();
  }

  /** The finished steps of a reply (gateway message id), or null. */
  public static synchronized Run forMessage (long chatId, long messageId) {
    load();
    return messageId != 0 ? byMessage.get(key(chatId, messageId)) : null;
  }

  /**
   * The live stream reconnected: runs still at work are forgotten (the gateway replays the ones really at work right
   * after its hello), finished ones stay. Returns the chats that had one (owner: chats last active days ago
   * said "thinking…" after the server restarted).
   */
  public static List<Long> dropLive () {
    List<Long> dropped = new ArrayList<>();
    synchronized (ThinkingSteps.class) {
      for (Iterator<Map.Entry<Long, Run>> it = latest.entrySet().iterator(); it.hasNext(); ) {
        Map.Entry<Long, Run> e = it.next();
        if (!e.getValue().done()) {
          dropped.add(e.getKey());
          it.remove();
        }
      }
    }
    for (long chatId : dropped) {
      for (Listener l : listeners) {
        try {
          l.onDropped(chatId);
        } catch (Throwable ignored) { }
      }
    }
    return dropped;
  }

  /** A chat was deleted: forget its runs. */
  public static void forgetChat (long chatId) {
    synchronized (ThinkingSteps.class) {
      latest.remove(chatId);
      boolean changed = byMessage.keySet().removeIf((k) -> k.startsWith(chatId + ":"));
      if (changed) save();
    }
  }

  /** Tests only. */
  static synchronized void reset () {
    latest.clear();
    byMessage.clear();
    storage = null;
    loaded = true;
    listeners.clear();
  }

  // --- wording ---

  /** "23 s", "1 min 5 s", "12 min" (ChatGPT: "Thought for 23s"). */
  public static String duration (long ms) {
    long s = Math.max(1, Math.round(ms / 1000.0));
    if (s < 60) return s + " s";
    long m = s / 60;
    long rest = s % 60;
    if (m >= 10 || rest == 0) return m + " min";
    return m + " min " + rest + " s";
  }

  /** The line left above a reply: "Thought for 23 s". */
  public static String thoughtFor (Run r) {
    long ms = r.thoughtMs > 0 ? r.thoughtMs : Math.max(0, (r.answerAt > 0 ? r.answerAt : r.endedAt) - r.startedAt);
    return "Thought for " + duration(ms);
  }

  /** Live elapsed time "0:07" from the run's start (by this device's clock when the server's is ahead). */
  public static String elapsed (Run r, long now) {
    long start = r.startedAt > 0 ? Math.min(r.startedAt, now) : r.receivedAt;
    long s = Math.max(0, (now - start) / 1000);
    return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
  }

  /** What the live element says: the current step's label (a thinking step's summary when it has one) + "…". */
  public static String currentText (Run r) {
    Step s = r.current();
    String t;
    if (s == null) t = "Thinking";
    else if ("thinking".equals(s.kind)) t = !s.summary.isEmpty() && s.running() ? s.summary : "Thinking";
    else t = s.label.isEmpty() ? "Working" : s.label;
    t = t.replaceAll("[.…]+$", "");
    return t + "…";
  }

  /** "4 steps" for the expanded list's header. */
  public static String stepsCount (int n) {
    return n + (n == 1 ? " step" : " steps");
  }

  // --- demo (offline server "demo"; emulator captures) ---

  /** When the demo turn's reply starts (ms after its start). */
  public static final long DEMO_ANSWER_MS = 10_800;

  private static final long[][] DEMO_TIMES = { {600, 2600}, {2600, 5200}, {5200, 7400}, {7400, 9000}, {9000, DEMO_ANSWER_MS} };
  private static final String[][] DEMO_STEPS = {
    {"thinking", "Thinking", "You want to know what came out of the dinner with Victor"},
    {"memory", "Searching your meetings for “Victor Lindqvist”", ""},
    {"note", "Reading “2026-10-30 Dinner with Victor”", ""},
    {"thinking", "Thinking", "Checking what was agreed and what is still open"},
    {"command", "Check calendar for follow-ups", ""},
  };

  /**
   * The demo turn [ms] after it started at [startedAt]: five steps (thinking, a memory search, a note, thinking, a
   * command) over 10.8 s, then the answer; [messageId] != 0 marks it done with that reply.
   */
  public static Run demo (long chatId, String runId, long startedAt, long ms, long messageId) {
    Run r = new Run();
    r.chatId = chatId;
    r.runId = runId;
    r.startedAt = startedAt;
    r.receivedAt = startedAt;
    for (int i = 0; i < DEMO_STEPS.length; i++) {
      long from = DEMO_TIMES[i][0], to = DEMO_TIMES[i][1];
      if (ms < from) break;
      Step s = new Step();
      String[] d = DEMO_STEPS[i];
      s.id = "d" + (i + 1);
      s.kind = d[0];
      s.label = d[1];
      // A thinking step's summary arrives a moment after it starts.
      s.summary = ms >= from + 500 || ms >= to ? (d[2]) : "";
      s.startedAt = startedAt + from;
      if (ms >= to) {
        s.endedAt = startedAt + to;
        s.status = "done";
      }
      r.steps.add(s);
    }
    if (messageId != 0) {
      r.phase = DONE;
      r.answerAt = startedAt + DEMO_ANSWER_MS;
      r.endedAt = startedAt + Math.max(ms, DEMO_ANSWER_MS);
      r.messageId = messageId;
    } else if (ms >= DEMO_ANSWER_MS) {
      r.phase = ANSWERING;
      r.answerAt = startedAt + DEMO_ANSWER_MS;
    }
    r.thoughtMs = Math.min(ms, DEMO_ANSWER_MS);
    return r;
  }

  /** Change points of the demo turn (ms), for its timer. */
  public static long[] demoTimes () {
    return new long[] {0, 600, 1100, 2600, 5200, 7400, 7900, 9000, DEMO_ANSWER_MS};
  }

  /** Steps as shown in lists (the expanded element, the sheet): oldest first, at most [max] (the newest ones). */
  public static List<Step> visibleSteps (Run r, int max) {
    if (r.steps.size() <= max) return Collections.unmodifiableList(r.steps);
    return Collections.unmodifiableList(r.steps.subList(r.steps.size() - max, r.steps.size()));
  }
}
