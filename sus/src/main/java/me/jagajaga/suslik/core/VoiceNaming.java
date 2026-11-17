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
import java.util.Locale;
import java.util.Map;

/**
 * Namings in progress, app-wide (owner, 2026-11-17: "When I select a person for the voice, I don't see the progress of
 * processing that"). Picking a person for a voice asks Meeting Sync with {@code ?async=true}; it answers 202 with a task
 * the app follows at {@code GET /v1/voices/tasks/<id>} (docs/API.md "Naming a voice (progress)"): saving → learning
 * (N samples) → searching (k of N other voices) → relabelling (k of K meetings), then a result or an error. The gateway
 * adds {@code asked} (which meeting and speaker, or which voice, and the person picked), so a row can be found again after
 * a restart even when Meeting Sync merged the voice on the way.
 *
 * <p>This store keeps, per task: what was asked, the name the row shows meanwhile (optimistic) and the label to put back
 * if it fails, the task as last seen, and when to ask again. Rows are busy (no second naming) while theirs runs. Pure: the
 * clock is passed in, the app does the HTTP and the drawing. Saved as JSON so a restarted app still knows what it showed;
 * running tasks it never saw are adopted from {@code GET /v1/voices/tasks}. The wording (en/ru, Russian plurals) is here
 * too, so it is tested once.
 */
// feature: meetings.voice_naming_progress
public final class VoiceNaming {
  public static final String RUNNING = "running", DONE = "done", FAILED = "failed", LOST = "lost";
  public static final String[] STEPS = {"saving", "learning", "searching", "relabelling"};
  public static final String PENDING = "pending", SKIPPED = "skipped";

  /** Polls once a second for the first half minute (a naming takes 6–30 s), then less often. */
  static final long FAST_MS = 1000, FAST_FOR_MS = 30_000, SLOW_MS = 3000, SLOW_FOR_MS = 120_000, SLOWEST_MS = 5000;
  /** A naming not over after this is given up on (Meeting Sync forgets tasks after an hour anyway). */
  static final long GIVE_UP_MS = 10 * 60_000;
  /** Finished ones stay this long (the bar's confirmation, Undo), then are forgotten: a bar does not linger for days. */
  static final long KEEP_FINISHED_MS = 10 * 60_000;
  /** A request sent but never answered (the app died before the 202): given up on after this unless adopted. */
  static final long UNSENT_MS = 60_000;

  // ------------------------------------------------------------------ model

  /** What the owner asked (the gateway's {@code asked}, or what this phone sent). */
  public static final class Asked {
    public String action = "name", recording, voice, person, name;
    public int speaker = -1;
    public long at;

    public static Asked speaker (String action, String recording, int speaker, String person, String name) {
      Asked a = new Asked();
      a.action = action; a.recording = recording; a.speaker = speaker; a.person = person; a.name = name;
      return a;
    }

    public static Asked voice (String action, String voice, String person, String name) {
      Asked a = new Asked();
      a.action = action; a.voice = voice; a.person = person; a.name = name;
      return a;
    }

    static Asked parse (JSONObject o) {
      if (o == null) return null;
      Asked a = new Asked();
      a.action = str(o, "action", "name");
      a.recording = str(o, "recording", null);
      a.speaker = o.isNull("speaker") ? -1 : o.optInt("speaker", -1);
      a.voice = str(o, "voice", null);
      a.person = str(o, "person", null);
      a.name = str(o, "name", null);
      a.at = o.optLong("at");
      return a.recording == null && a.voice == null ? null : a;
    }

    JSONObject toJson () {
      JSONObject o = new JSONObject();
      try {
      o.put("action", action).put("recording", nul(recording)).put("speaker", speaker >= 0 ? (Object) speaker : JSONObject.NULL)
        .put("voice", nul(voice)).put("person", nul(person)).put("name", nul(name)).put("at", at);
      } catch (JSONException e) {
        throw new IllegalStateException(e);
      }
      return o;
    }

    /** The row it is about: a meeting's speaker, or a voice. */
    public String row () {
      return recording != null ? "s:" + recording + ":" + speaker : "v:" + voice;
    }
  }

  public static final class Step {
    public final String key;
    public String state = PENDING;
    public int done, total;
    Step (String key) { this.key = key; }
  }

  public static final class Entry {
    /** Meeting Sync's task id; "local-…" until its 202 arrives. */
    public String id;
    public String kind = "name";
    public Asked asked;
    /** The call made (without ?async=true) and its body: Retry sends them again. */
    public String path, body;
    /** What the row shows while this runs or after it worked; [oldLabel] after it failed. */
    public String shownName, oldLabel;
    public String status = RUNNING, error;
    public final Step[] steps = new Step[STEPS.length];
    /** Voices Meeting Sync joined into this one on its own; similar ones it only suggests. */
    public int merged, similar;
    /** Once done: meetings relabelled, the voice / person it ended as, the name. */
    public int relabelled = -1;
    public String resultPerson, resultName;
    /** The voice the task is about now (follows merges). */
    public String voice;
    /** The task as last seen (the sheet reads it). */
    public String taskJson;
    public int version = -1;
    public long startedAt, updatedAt, finishedAt, nextPollAt;
    public boolean polling, adopted, dismissed, reported;

    Entry () {
      for (int i = 0; i < STEPS.length; i++) steps[i] = new Step(STEPS[i]);
      steps[0].state = "running";
    }

    public boolean local () { return id.startsWith("local-"); }
    public boolean running () { return RUNNING.equals(status); }
    public boolean done () { return DONE.equals(status); }
    public boolean failed () { return FAILED.equals(status); }
    public boolean lost () { return LOST.equals(status); }
    public boolean undo () { return "not".equals(kind); }

    public Step step (String key) {
      for (Step s : steps) if (s.key.equals(key)) return s;
      return null;
    }

    /** The step being worked on (the first not finished), or null when over. */
    public Step current () {
      if (!running()) return null;
      for (Step s : steps) if ("running".equals(s.state)) return s;
      for (Step s : steps) if (PENDING.equals(s.state)) return s;
      return steps[steps.length - 1];
    }

    /** The name the row shows: the chosen one while it runs or once done, the old label after a failure. */
    public String rowName () {
      if ((failed() || lost()) && oldLabel != null) return oldLabel;
      return shownName != null ? shownName : oldLabel;
    }

    /** How far, 0..1, over the four steps (for a determinate indicator). */
    public float fraction () {
      if (!running()) return 1f;
      float sum = 0;
      for (Step s : steps) {
        if ("done".equals(s.state) || SKIPPED.equals(s.state)) sum += 1;
        else if ("running".equals(s.state) && s.total > 0) sum += Math.min(1f, s.done / (float) s.total);
      }
      return sum / steps.length;
    }
  }

  private final Map<String, Entry> entries = new LinkedHashMap<>();
  private int seq;

  // ------------------------------------------------------------------ changes

  /**
   * The owner picked: an entry shown at once (optimistic), before the server answers. Null when the row is already busy
   * with one (it is disabled until that ends).
   */
  public synchronized Entry begin (String kind, Asked asked, String path, String body, String shownName, String oldLabel, long now) {
    if (busy(asked.row())) return null;
    Entry e = new Entry();
    e.id = "local-" + now + "-" + (++seq);
    e.kind = kind;
    asked.at = now / 1000;
    e.asked = asked;
    e.path = path;
    e.body = body;
    e.shownName = shownName;
    e.oldLabel = oldLabel;
    e.voice = asked.voice;
    e.startedAt = e.updatedAt = now;
    e.nextPollAt = Long.MAX_VALUE; // nothing to poll until the 202
    // An older finished one for the same row makes way.
    entries.values().removeIf(o -> !o.running() && o.asked.row().equals(asked.row()));
    entries.put(e.id, e);
    return e;
  }

  /** The 202 (the task) for a local entry. */
  public synchronized Entry accepted (String localId, JSONObject task, long now) {
    Entry e = entries.remove(localId);
    if (e == null) return null;
    String id = task != null ? task.optString("id", "") : "";
    if (id.isEmpty()) { // an old server answered the change itself (done synchronously)
      e.id = localId;
      entries.put(e.id, e);
      finishSync(e, task, now);
      return e;
    }
    e.id = id;
    entries.remove(id); // adopted from the list meanwhile: this one knows the label to roll back to
    entries.put(id, e);
    apply(e, task, now);
    return e;
  }

  private void finishSync (Entry e, JSONObject answer, long now) {
    for (Step s : e.steps) s.state = SKIPPED;
    e.steps[0].state = "done";
    e.status = DONE;
    e.relabelled = answer != null ? answer.optInt("relabelled", -1) : -1;
    e.finishedAt = e.updatedAt = now;
    e.nextPollAt = Long.MAX_VALUE;
  }

  /** The POST failed (no task): the row goes back to what it showed. */
  public synchronized Entry sendFailed (String localId, String error, long now) {
    Entry e = entries.get(localId);
    if (e == null) return null;
    fail(e, error, now);
    return e;
  }

  private void fail (Entry e, String error, long now) {
    e.status = FAILED;
    e.error = error == null || error.trim().isEmpty() ? "?" : clip(error.trim(), 200);
    for (Step s : e.steps) if ("running".equals(s.state)) s.state = FAILED;
    e.finishedAt = e.updatedAt = now;
    e.nextPollAt = Long.MAX_VALUE;
    e.polling = false;
  }

  /** A poll's answer (or any task JSON for a known id). Returns the entry when it changed. */
  public synchronized Entry update (JSONObject task, long now) {
    if (task == null) return null;
    Entry e = entries.get(task.optString("id", ""));
    if (e == null) return null;
    e.polling = false;
    return apply(e, task, now) ? e : null;
  }

  /** 404: Meeting Sync forgot the task (it restarted, or an hour passed). The change may or may not have been made. */
  public synchronized Entry notFound (String id, long now) {
    Entry e = entries.get(id);
    if (e == null || !e.running()) return null;
    lose(e, now);
    return e;
  }

  private void lose (Entry e, long now) {
    e.status = LOST;
    e.finishedAt = e.updatedAt = now;
    e.nextPollAt = Long.MAX_VALUE;
    e.polling = false;
  }

  /** A poll that did not get through (network): ask again later; lost once it has run too long. */
  public synchronized Entry pollFailed (String id, long now) {
    Entry e = entries.get(id);
    if (e == null || !e.running()) return null;
    e.polling = false;
    if (now - e.startedAt >= GIVE_UP_MS) {
      lose(e, now);
      return e;
    }
    e.nextPollAt = now + delayMs(e, now);
    return null;
  }

  /** Running entries due a poll now (marked as polling until answered). Local ones too old to be answered are lost. */
  public synchronized List<Entry> due (long now) {
    List<Entry> out = new ArrayList<>();
    for (Entry e : entries.values()) {
      if (!e.running()) continue;
      if (now - e.startedAt >= GIVE_UP_MS) { lose(e, now); continue; }
      if (e.local()) continue;
      if (!e.polling && now >= e.nextPollAt) {
        e.polling = true;
        out.add(e);
      }
    }
    return out;
  }

  /** Local entries the server never answered (the app died while sending): lost once {@link #UNSENT_MS} passed. */
  public synchronized List<Entry> expireUnsent (long now, boolean sending) {
    List<Entry> out = new ArrayList<>();
    for (Entry e : entries.values()) {
      if (e.running() && e.local() && !sending && now - e.startedAt >= UNSENT_MS) {
        lose(e, now);
        out.add(e);
      }
    }
    return out;
  }

  /** When to ask next: every second at first, then every 3 s, then 5 s. */
  static long delayMs (Entry e, long now) {
    long ran = now - e.startedAt;
    return ran < FAST_FOR_MS ? FAST_MS : ran < SLOW_FOR_MS ? SLOW_MS : SLOWEST_MS;
  }

  /**
   * {@code GET /v1/voices/tasks} (newest first): known tasks are brought up to date, running ones this phone did not
   * start (or forgot: another device, a restart before the 202) are adopted when the gateway says what was asked.
   * Returns what changed.
   */
  public synchronized List<Entry> adopt (JSONObject list, long now) {
    List<Entry> out = new ArrayList<>();
    JSONArray tasks = list != null ? list.optJSONArray("tasks") : null;
    for (int i = 0; tasks != null && i < tasks.length(); i++) {
      JSONObject t = tasks.optJSONObject(i);
      if (t == null || t.optString("id", "").isEmpty()) continue;
      Entry e = entries.get(t.optString("id"));
      if (e != null) {
        if (apply(e, t, now)) out.add(e);
        continue;
      }
      Asked asked = Asked.parse(t.optJSONObject("asked"));
      if (!RUNNING.equals(t.optString("status")) || asked == null) continue;
      // A naming this phone sent but whose 202 it never saw.
      Entry mine = null;
      for (Entry o : entries.values()) {
        if (o.local() && o.running() && o.asked.row().equals(asked.row()) && eq(o.asked.name, asked.name)) { mine = o; break; }
      }
      if (mine != null) {
        out.add(accepted(mine.id, t, now));
        continue;
      }
      if (busy(asked.row())) continue;
      Entry n = new Entry();
      n.id = t.optString("id");
      n.kind = str(t, "kind", "name");
      n.asked = asked;
      n.adopted = true;
      n.shownName = "not".equals(n.kind) ? null : asked.name;
      n.startedAt = asked.at > 0 ? Math.min(now, asked.at * 1000) : now;
      entries.put(n.id, n);
      apply(n, t, now);
      out.add(n);
    }
    return out;
  }

  /** Brings [e] to the task as the server sent it; false when nothing new (an older or the same version). */
  private boolean apply (Entry e, JSONObject t, long now) {
    if (t == null) return false;
    int version = t.optInt("version", 0);
    if (version < e.version || (version == e.version && e.taskJson != null && !e.local())) {
      e.nextPollAt = now + delayMs(e, now);
      return false;
    }
    e.version = version;
    e.taskJson = t.toString();
    e.kind = str(t, "kind", e.kind);
    String v = str(t, "voice", null);
    if (v != null) e.voice = v;
    if (e.asked == null || e.asked.at == 0) {
      Asked a = Asked.parse(t.optJSONObject("asked"));
      if (a != null) e.asked = a;
    }
    JSONArray steps = t.optJSONArray("steps");
    for (int i = 0; steps != null && i < steps.length(); i++) {
      JSONObject s = steps.optJSONObject(i);
      Step st = s != null ? e.step(s.optString("key")) : null;
      if (st == null) continue;
      String state = s.optString("state", PENDING);
      st.state = "running".equals(state) || "done".equals(state) || SKIPPED.equals(state) || FAILED.equals(state) ? state : PENDING;
      st.total = Math.max(0, s.optInt("total"));
      st.done = Math.max(0, Math.min(s.optInt("done"), st.total > 0 ? st.total : Integer.MAX_VALUE));
    }
    JSONArray ms = t.optJSONArray("matches");
    e.merged = 0;
    e.similar = 0;
    for (int i = 0; ms != null && i < ms.length(); i++) {
      JSONObject m = ms.optJSONObject(i);
      if (m == null) continue;
      if ("merged".equals(m.optString("state"))) e.merged++; else e.similar++;
    }
    String status = t.optString("status", RUNNING);
    e.updatedAt = now;
    if (DONE.equals(status)) {
      e.status = DONE;
      JSONObject r = t.optJSONObject("result");
      if (r != null) {
        e.relabelled = r.has("relabelled") ? r.optInt("relabelled") : r.has("meetings") ? r.optInt("meetings") : -1;
        e.resultPerson = str(r, "merged_into", str(r, "person", null));
        e.resultName = str(r, "name", null);
        if (e.resultName != null && !"not".equals(e.kind) && !"me".equals(e.resultName)) e.shownName = e.resultName;
      }
      e.finishedAt = now;
      e.nextPollAt = Long.MAX_VALUE;
      e.polling = false;
    } else if (FAILED.equals(status)) {
      fail(e, str(t, "error", "?"), now);
    } else {
      e.status = RUNNING;
      e.nextPollAt = now + delayMs(e, now);
    }
    return true;
  }

  /** Try again after a failure or a lost task: a new entry for the same row, sent the same way. */
  public synchronized Entry retry (String id, long now) {
    Entry old = entries.get(id);
    if (old == null || old.running() || old.path == null) return null;
    entries.remove(id);
    Asked a = old.asked;
    return begin(old.kind, a, old.path, old.body, old.shownName, old.oldLabel, now);
  }

  /** The owner closed a finished one's bar. */
  public synchronized boolean dismiss (String id) {
    Entry e = entries.get(id);
    if (e == null || e.running()) return false;
    e.dismissed = true;
    return true;
  }

  /** Marks a finished entry as told (toast or the screen showing it); true the first time. */
  public synchronized boolean report (String id) {
    Entry e = entries.get(id);
    if (e == null || e.running() || e.reported) return false;
    e.reported = true;
    return true;
  }

  /** Forgets finished entries after {@link #KEEP_FINISHED_MS}. */
  public synchronized void prune (long now) {
    entries.values().removeIf(e -> !e.running() && now - e.finishedAt > KEEP_FINISHED_MS);
  }

  // ------------------------------------------------------------------ queries

  public synchronized Entry get (String id) { return entries.get(id); }

  /** Newest first. */
  public synchronized List<Entry> all () {
    List<Entry> out = new ArrayList<>(entries.values());
    Collections.reverse(out);
    return out;
  }

  public synchronized boolean busy (String row) {
    for (Entry e : entries.values()) if (e.running() && e.asked.row().equals(row)) return true;
    return false;
  }

  public synchronized boolean anyRunning () {
    for (Entry e : entries.values()) if (e.running()) return true;
    return false;
  }

  /** A meeting speaker's newest entry not dismissed, or null. */
  public synchronized Entry forSpeaker (String recording, int speaker) {
    return newest(e -> e.asked.recording != null && e.asked.recording.equals(recording) && e.asked.speaker == speaker);
  }

  /** A voice's newest entry not dismissed (asked about it, or about it now after a merge), or null. */
  public synchronized Entry forVoice (String voice) {
    if (voice == null) return null;
    return newest(e -> voice.equals(e.asked.voice) || voice.equals(e.voice));
  }

  /** A meeting's entries not dismissed, newest first. */
  public synchronized List<Entry> forRecording (String recording) {
    return select(e -> recording.equals(e.asked.recording));
  }

  /**
   * Entries about a person page (a registry person or a voice): picked as them, their voice, or ending as them.
   * Newest first, not dismissed.
   */
  public synchronized List<Entry> forPerson (String id) {
    if (id == null) return Collections.emptyList();
    return select(e -> id.equals(e.asked.person) || id.equals(e.asked.voice) || id.equals(e.voice) || id.equals(e.resultPerson));
  }

  /** Running entries, newest first. */
  public synchronized List<Entry> running () {
    return select(Entry::running);
  }

  private interface Pick { boolean test (Entry e); }

  private Entry newest (Pick p) {
    List<Entry> l = select(p);
    return l.isEmpty() ? null : l.get(0);
  }

  private List<Entry> select (Pick p) {
    List<Entry> out = new ArrayList<>();
    for (Entry e : entries.values()) if (!e.dismissed && p.test(e)) out.add(e);
    Collections.reverse(out);
    return out;
  }

  // ------------------------------------------------------------------ saved form

  public synchronized String save () {
    try {
      return saveJson();
    } catch (JSONException e) {
      return "{}";
    }
  }

  private String saveJson () throws JSONException {
    JSONArray a = new JSONArray();
    for (Entry e : entries.values()) {
      JSONObject o = new JSONObject().put("id", e.id).put("kind", e.kind).put("asked", e.asked.toJson())
        .put("path", nul(e.path)).put("body", nul(e.body)).put("shownName", nul(e.shownName)).put("oldLabel", nul(e.oldLabel))
        .put("status", e.status).put("error", nul(e.error)).put("task", nul(e.taskJson)).put("startedAt", e.startedAt)
        .put("finishedAt", e.finishedAt).put("adopted", e.adopted).put("dismissed", e.dismissed).put("reported", e.reported);
      a.put(o);
    }
    return new JSONObject().put("v", 1).put("entries", a).toString();
  }

  /** What [save] wrote; running tasks are polled again at once. */
  public static VoiceNaming load (String json, long now) {
    VoiceNaming n = new VoiceNaming();
    if (json == null || json.isEmpty()) return n;
    try {
      JSONArray a = new JSONObject(json).optJSONArray("entries");
      for (int i = 0; a != null && i < a.length(); i++) {
        JSONObject o = a.optJSONObject(i);
        Asked asked = o != null ? Asked.parse(o.optJSONObject("asked")) : null;
        if (asked == null || o.optString("id", "").isEmpty()) continue;
        Entry e = new Entry();
        e.id = o.optString("id");
        e.kind = str(o, "kind", "name");
        e.asked = asked;
        e.path = str(o, "path", null);
        e.body = str(o, "body", null);
        e.shownName = str(o, "shownName", null);
        e.oldLabel = str(o, "oldLabel", null);
        e.startedAt = o.optLong("startedAt", now);
        e.adopted = o.optBoolean("adopted");
        e.dismissed = o.optBoolean("dismissed");
        e.reported = o.optBoolean("reported");
        String task = str(o, "task", null);
        if (task != null) {
          try { n.apply(e, new JSONObject(task), now); } catch (Exception ignored) { }
        }
        String status = str(o, "status", RUNNING);
        e.status = status;
        e.error = str(o, "error", null);
        e.finishedAt = o.optLong("finishedAt", 0);
        e.nextPollAt = e.running() && !e.local() ? now : Long.MAX_VALUE;
        e.polling = false;
        n.entries.put(e.id, e);
      }
    } catch (Exception ignored) { }
    n.prune(now);
    return n;
  }

  // ------------------------------------------------------------------ wording

  /** What a row and a bar say (English or Russian). */
  public static final class Words {
    private Words () { }

    /** Russian plural: 1 / 21 → one, 2–4 / 22 → few, 5–20 / 11–14 → many. */
    public static String ru (int n, String one, String few, String many) {
      int m10 = Math.abs(n) % 10, m100 = Math.abs(n) % 100;
      if (m10 == 1 && m100 != 11) return one;
      if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return few;
      return many;
    }

    private static String en (int n, String one, String other) { return n == 1 ? one : other; }

    private static String who (Entry e, boolean ru) {
      String n = e.shownName != null ? e.shownName : e.asked.name;
      if ("me".equals(n)) return ru ? "вы" : "you";
      return n != null ? n : (e.oldLabel != null ? e.oldLabel : (ru ? "голос" : "the voice"));
    }

    /** The step being done, with its counts: "Comparing with other voices · 120 of 297". */
    public static String step (Entry e, boolean ru) {
      return step(e, ru, false);
    }

    /** The same, short enough for a row next to its name at 360 dp: "Comparing voices · 120 of 297". */
    public static String stepShort (Entry e, boolean ru) {
      return step(e, ru, true);
    }

    private static String step (Entry e, boolean ru, boolean shortly) {
      Step s = e.current();
      if (s == null) return "";
      switch (s.key) {
        case "saving":
          return e.undo() ? (ru ? "Отменяю…" : "Undoing…") : (ru ? "Сохраняю…" : "Saving…");
        case "learning":
          return ru ? "Изучаю голос…" : "Learning the voice…";
        case "searching":
          String what = shortly ? (ru ? "Сверяю голоса" : "Comparing voices") : (ru ? "Сравниваю с другими голосами" : "Comparing with other voices");
          if (s.total > 0 && "running".equals(s.state)) return String.format(Locale.ROOT, ru ? "%s · %d из %d" : "%s · %d of %d", what, s.done, s.total);
          return what + "…";
        default:
          if (s.total > 0 && "running".equals(s.state)) {
            if (shortly) return String.format(Locale.ROOT, ru ? "Обновляю встречи · %d из %d" : "Updating meetings · %d of %d", s.done, s.total);
            return ru
              ? String.format(Locale.ROOT, "Обновляю расшифровки · %d из %d %s", s.done, s.total, ru(s.total, "встречи", "встреч", "встреч"))
              : String.format(Locale.ROOT, "Updating transcripts · %d of %d %s", s.done, s.total, en(s.total, "meeting", "meetings"));
          }
          return ru ? "Обновляю расшифровки…" : "Updating transcripts…";
      }
    }

    /** A bar's first line. */
    public static String title (Entry e, boolean ru) {
      String who = who(e, ru);
      boolean me = "me".equals(e.shownName != null ? e.shownName : e.asked.name);
      if (e.running()) {
        if (e.undo()) return ru ? "Отменяю: " + who : "Undoing " + who;
        if (me) return ru ? "Отмечаю, что это вы" : "Marking it as you";
        return ru ? "Называю голос: " + who : "Naming " + who;
      }
      if (e.failed()) {
        if (e.undo()) return ru ? "Не удалось отменить" : "Couldn't undo";
        return ru ? "Не сохранено: " + who : "Couldn't name " + who;
      }
      if (e.lost()) return ru ? "Связь с задачей потеряна" : "Lost track of the naming";
      if (e.undo()) return ru ? "Отменено" : "Undone";
      int n = e.relabelled;
      if (n > 0) return ru
        ? "Имя применено на " + n + " " + ru(n, "встрече", "встречах", "встречах")
        : "Named in " + n + " " + en(n, "meeting", "meetings");
      return ru ? "Имя сохранено" : "Named";
    }

    /** A bar's second line: the step while it runs; once over, what else changed. */
    public static String detail (Entry e, boolean ru) {
      if (e.running()) return step(e, ru);
      if (e.failed()) return (e.error != null ? e.error : "?") + (e.oldLabel != null ? (ru ? " · снова «" + e.oldLabel + "»" : " · back to “" + e.oldLabel + "”") : "");
      if (e.lost()) return ru ? "Сервер перезапустился — показано, что сохранилось" : "The server restarted — showing what it kept";
      if (e.undo()) return (e.oldLabel != null ? e.oldLabel : who(e, ru)) + (ru ? " · имя снято" : " · name removed");
      List<String> parts = new ArrayList<>();
      parts.add(cap(who(e, ru)));
      parts.addAll(changes(e, ru));
      return join(parts);
    }

    /**
     * What Meeting Sync did beyond saving the name (owner: "is it reprocessing other voices after I've selected the
     * one?"): "compared with 297 other voices", "2 joined automatically", "3 similar voices".
     */
    public static List<String> changes (Entry e, boolean ru) {
      List<String> parts = new ArrayList<>();
      Step s = e.step("searching");
      if (s != null && "done".equals(s.state) && s.total > 0) parts.add(ru
        ? "сравнено с " + s.total + " " + ru(s.total, "голосом", "голосами", "голосами")
        : s.total + " other " + en(s.total, "voice", "voices") + " compared");
      if (e.merged > 0) parts.add(ru
        ? "автоматически объединено: " + e.merged
        : e.merged + " joined automatically");
      if (e.similar > 0) parts.add(similar(e.similar, ru));
      return parts;
    }

    public static String similar (int n, boolean ru) {
      return ru ? n + " " + ru(n, "похожий голос", "похожих голоса", "похожих голосов") : n + " similar " + en(n, "voice", "voices");
    }

    /** The person page's line while their voice is being matched: "Matching voice in 3 meetings…", else the step. */
    public static String personLine (Entry e, boolean ru) {
      if (!e.running()) return detail(e, ru);
      Step r = e.step("relabelling");
      if (r != null && "running".equals(r.state) && r.total > 0) return ru
        ? "Сопоставляю голос на " + r.total + " " + ru(r.total, "встрече", "встречах", "встречах") + "…"
        : "Matching voice in " + r.total + " " + en(r.total, "meeting", "meetings") + "…";
      return step(e, ru);
    }

    /** People's "Voices to name" row while namings run: "Naming Conrad Doyle…" or "Naming 2 voices…". */
    public static String peopleLine (List<Entry> running, boolean ru) {
      if (running.isEmpty()) return null;
      if (running.size() == 1) return title(running.get(0), ru) + "…";
      int n = running.size();
      return ru ? "Называю " + n + " " + ru(n, "голос", "голоса", "голосов") + "…" : "Naming " + n + " voices…";
    }

    /** The toast when it ended off screen. */
    public static String toast (Entry e, boolean ru) {
      String t = title(e, ru);
      if (e.done() && !e.undo()) {
        return t + " · " + who(e, ru) + (e.similar > 0 ? " · " + similar(e.similar, ru) : "");
      }
      return t + " · " + detail(e, ru);
    }

    public static String review (boolean ru) { return ru ? "Посмотреть" : "Review"; }
    public static String undo (boolean ru) { return ru ? "Отменить" : "Undo"; }
    public static String retry (boolean ru) { return ru ? "Повторить" : "Retry"; }

    private static String cap (String s) {
      return s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1);
    }

    private static String join (List<String> parts) {
      StringBuilder b = new StringBuilder();
      for (String p : parts) {
        if (p == null || p.isEmpty()) continue;
        if (b.length() > 0) b.append(" · ");
        b.append(p);
      }
      return b.toString();
    }
  }

  // ------------------------------------------------------------------ demo (offline)

  /**
   * The offline demo's naming job: the task JSON Meeting Sync would send [ms] after it started, moving through the
   * steps in about eight seconds (saving 0.6 s, learning 4 samples till 1.8 s, comparing 297 voices till 6 s,
   * relabelling 3 meetings till 8 s), joining one voice and finding three similar ones. [failAt] &gt; 0 fails it then.
   */
  public static JSONObject demoTask (String id, String kind, JSONObject asked, String voice, String name, long ms, long failAt) {
    try {
      return demoTaskJson(id, kind, asked, voice, name, ms, failAt);
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  private static JSONObject demoTaskJson (String id, String kind, JSONObject asked, String voice, String name, long ms, long failAt) throws JSONException {
    long[] bounds = {600, 1800, 6000, 8000};
    int[] totals = {0, 4, 297, 3};
    if ("not".equals(kind)) totals[3] = 1;
    boolean failed = failAt > 0 && ms >= failAt;
    long now = failed ? failAt : ms;
    JSONArray steps = new JSONArray();
    long start = 0;
    for (int i = 0; i < STEPS.length; i++) {
      long end = bounds[i];
      String state;
      int done;
      if (now >= end) { state = "done"; done = totals[i]; }
      else if (now >= start) { state = failed ? FAILED : "running"; done = (int) (totals[i] * (now - start) / (end - start)); }
      else { state = PENDING; done = 0; }
      steps.put(new JSONObject().put("key", STEPS[i]).put("state", state).put("done", done).put("total", totals[i]));
      start = end;
    }
    JSONArray matches = new JSONArray();
    if (!"not".equals(kind)) {
      if (now >= 2400) matches.put(demoMatch("v_demo_418", "Voice #418", 0.91, "merged", 1, "demo-kestrel", "Kestrel growth: signups and B2B outreach"));
      if (now >= 3200) matches.put(demoMatch("v_demo_7", "Voice #7", 0.62, "suggested", 2, "demo-caterers", "Caterers for the fair, menu and seating"));
      if (now >= 4300) matches.put(demoMatch("v_demo_12", "Voice #12", 0.47, "suggested", 1, "demo-greenhouse", "Greenhouse supplier showroom tour"));
      if (now >= 5400) matches.put(demoMatch("v_demo_31", "Voice #31", 0.44, "suggested", 1, "demo-bookshops", "The future of small bookshops in the AI era"));
    }
    boolean over = !failed && ms >= bounds[3];
    JSONObject result = null;
    if (over) {
      String person = asked != null ? asked.optString("person", "") : "";
      result = new JSONObject().put("person", person.isEmpty() ? (voice != null ? voice : "v_demo") : person)
        .put("name", name != null ? name : JSONObject.NULL).put("relabelled", totals[3]);
      if (asked != null && !asked.isNull("speaker")) result.put("speaker", asked.optInt("speaker"));
    }
    JSONObject o = new JSONObject().put("id", id).put("kind", kind).put("voice", nul(voice)).put("name", nul(name))
      .put("status", failed ? FAILED : over ? DONE : RUNNING).put("steps", steps).put("matches", matches)
      .put("result", result != null ? result : JSONObject.NULL)
      .put("error", failed ? "Meeting Sync is busy with another voice, try again in a minute" : JSONObject.NULL)
      .put("version", (int) (now / 100) + (over || failed ? 1000 : 0));
    if (asked != null) o.put("asked", asked);
    return o;
  }

  private static JSONObject demoMatch (String id, String label, double score, String state, int meetings, String rec, String title) throws JSONException {
    return new JSONObject().put("id", id).put("label", label).put("named", false).put("owner", false).put("score", score)
      .put("state", state).put("meetings", meetings)
      .put("recordings", new JSONArray().put(new JSONObject().put("id", rec).put("title", title).put("date", "2026-10-26T11:00:00")));
  }

  // ------------------------------------------------------------------ helpers

  private static String str (JSONObject o, String key, String fallback) {
    if (o == null || !o.has(key) || o.isNull(key)) return fallback;
    String s = o.optString(key, "").trim();
    return s.isEmpty() ? fallback : s;
  }

  private static Object nul (String s) { return s == null ? JSONObject.NULL : s; }

  private static boolean eq (String a, String b) { return a == null ? b == null : a.equals(b); }

  private static String clip (String s, int n) { return s.length() <= n ? s : s.substring(0, n - 1) + "…"; }
}
