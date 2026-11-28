/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Tidy up (gateway src/tidy.js, docs/API.md "Tidy up: similar chats"): in a folder, chats about one matter are offered
 * for combining into one chat. The server words everything (headline, reason, per-chat notes, what to confirm, undo);
 * the app shows it from its cache and sends what was tapped. Pure (JVM-tested): parses the view (GET /api/v1/tidy and
 * the live "tidy" event), says which groups a folder shows, what Combine may send and must confirm first, builds the
 * requests and reads the answers, including a chat's continueHint.
 */
// feature: chats.folders.tidy
public final class Tidy {
  private Tidy () { }

  public static final String PATH = "/api/v1/tidy";

  /** One chat of a group: "ok", "ask" (confirm its tokens first) or "blocked" (unchecked, cannot be checked). */
  public static final class Row {
    public final long id;
    public final String title, when, state, note;
    public final long updatedAt;
    public final List<String> confirm;
    public final boolean checked;

    public Row (long id, String title, long updatedAt, String when, String state, String note, List<String> confirm, boolean checked) {
      this.id = id;
      this.title = title;
      this.updatedAt = updatedAt;
      this.when = when;
      this.state = state;
      this.note = note;
      this.confirm = confirm;
      this.checked = checked;
    }

    public boolean blocked () {
      return "blocked".equals(state);
    }

    public boolean asks () {
      return !blocked() && !confirm.isEmpty();
    }
  }

  public static final class Group {
    public final long id;
    public final Set<Integer> folderIds;
    public final String headline, about, title, reason;
    public final List<Row> chats;
    /** The group's newest combine job (TidyGroup.job): under way, just done, or failed; null when none. */
    // feature: chats.folders.tidy.background
    public final Job job;

    public Group (long id, Set<Integer> folderIds, String headline, String about, String title, String reason, List<Row> chats) {
      this(id, folderIds, headline, about, title, reason, chats, null);
    }

    public Group (long id, Set<Integer> folderIds, String headline, String about, String title, String reason, List<Row> chats, Job job) {
      this.id = id;
      this.folderIds = folderIds;
      this.headline = headline;
      this.about = about;
      this.title = title;
      this.reason = reason;
      this.chats = chats;
      this.job = job;
    }

    /** The same group with [job] (null: without one). */
    public Group withJob (Job job) {
      return new Group(id, folderIds, headline, about, title, reason, chats, job);
    }

    /** Ticks, Combine and Not these: no job, or a failed one (shown with Retry). */
    public boolean open () {
      return job == null || job.failed();
    }

    public Row row (long chatId) {
      for (Row r : chats) if (r.id == chatId) return r;
      return null;
    }
  }

  /** The undo question's words, as the server put them. */
  public static final class Undo {
    public final String question, text, removeLabel, keepLabel;

    public Undo (String question, String text, String removeLabel, String keepLabel) {
      this.question = question;
      this.text = text;
      this.removeLabel = removeLabel;
      this.keepLabel = keepLabel;
    }
  }

  /** A combine that can still be undone (the view's "recent", and Combine's answer). */
  public static final class Combine {
    public final long id, chatId, createdAt;
    public final String title, text;
    public final List<Long> sourceIds;
    public final Undo undo;

    public Combine (long id, long chatId, String title, String text, List<Long> sourceIds, Undo undo, long createdAt) {
      this.id = id;
      this.chatId = chatId;
      this.title = title;
      this.text = text;
      this.sourceIds = sourceIds;
      this.undo = undo;
      this.createdAt = createdAt;
    }
  }

  public static final class View {
    public final List<Group> groups;
    public final List<Combine> recent;
    public final long computedAt;
    public final boolean computing;
    /** Every job the sheet shows (view.jobs); empty from a server without background combines. */
    public final List<Job> jobs;
    /** The small indicator's words while the sheet is closed (view.activity), or null. */
    public final Activity activity;

    public View (List<Group> groups, List<Combine> recent, long computedAt, boolean computing) {
      this(groups, recent, computedAt, computing, new ArrayList<>(), null);
    }

    public View (List<Group> groups, List<Combine> recent, long computedAt, boolean computing, List<Job> jobs, Activity activity) {
      this.groups = groups;
      this.recent = recent;
      this.computedAt = computedAt;
      this.computing = computing;
      this.jobs = jobs;
      this.activity = activity;
    }

    /** A job is queued or running (its group's, or one of view.jobs): the app keeps asking while the live stream is down. */
    // feature: chats.folders.tidy.background
    public boolean active () {
      for (Job j : jobs) if (j.active()) return true;
      for (Group g : groups) if (g.job != null && g.job.active()) return true;
      return false;
    }

    /** The view with group [groupId] carrying [job] (what the screen shows at once after a tap). */
    public View withJob (long groupId, Job job) {
      List<Group> out = new ArrayList<>();
      for (Group g : groups) out.add(g.id == groupId ? g.withJob(job) : g);
      return new View(out, recent, computedAt, computing, jobs, activity);
    }

    public Group group (long id) {
      for (Group g : groups) if (g.id == id) return g;
      return null;
    }

    /** The groups this folder shows: those whose folderIds hold it (the server lists the folders with two of its chats). */
    public List<Group> forFolder (int folderId) {
      List<Group> out = new ArrayList<>();
      if (folderId <= 0) return out;
      for (Group g : groups) if (g.folderIds.contains(folderId)) out.add(g);
      return out;
    }

    /** The view without a group, at once ("Not these", a combine sent); the server's next view replaces it. */
    public View without (long groupId) {
      List<Group> left = new ArrayList<>();
      for (Group g : groups) if (g.id != groupId) left.add(g);
      return new View(left, recent, computedAt, computing, jobs, activity);
    }

    /** The view without a recent combine (undone). */
    public View withoutCombine (long combineId) {
      List<Combine> left = new ArrayList<>();
      for (Combine c : recent) if (c.id != combineId) left.add(c);
      return new View(groups, left, computedAt, computing, jobs, activity);
    }
  }

  public static final View EMPTY = new View(new ArrayList<>(), new ArrayList<>(), 0, false);

  private static List<String> strings (JSONArray a) {
    List<String> out = new ArrayList<>();
    if (a != null) for (int i = 0; i < a.length(); i++) {
      String s = a.optString(i, "");
      if (!s.isEmpty()) out.add(s);
    }
    return out;
  }

  private static List<Long> longs (JSONArray a) {
    List<Long> out = new ArrayList<>();
    if (a != null) for (int i = 0; i < a.length(); i++) if (a.optLong(i) > 0) out.add(a.optLong(i));
    return out;
  }

  private static String text (JSONObject o, String key) {
    return o == null || o.isNull(key) ? "" : o.optString(key, "");
  }

  /** The gateway's GET /api/v1/tidy answer or its "tidy" event; null when it is not one. */
  public static View parse (String json) {
    try {
      JSONObject o = new JSONObject(json);
      JSONArray gs = o.optJSONArray("groups");
      if (gs == null) return null;
      List<Group> groups = new ArrayList<>();
      for (int i = 0; i < gs.length(); i++) {
        JSONObject g = gs.optJSONObject(i);
        if (g == null || g.optLong("id") <= 0) continue;
        Set<Integer> folders = new LinkedHashSet<>();
        JSONArray f = g.optJSONArray("folderIds");
        if (f != null) for (int j = 0; j < f.length(); j++) if (f.optInt(j) > 0) folders.add(f.optInt(j));
        List<Row> rows = new ArrayList<>();
        JSONArray cs = g.optJSONArray("chats");
        if (cs != null) for (int j = 0; j < cs.length(); j++) {
          JSONObject c = cs.optJSONObject(j);
          if (c == null || c.optLong("id") <= 0) continue;
          String state = text(c, "state");
          boolean blocked = "blocked".equals(state);
          rows.add(new Row(c.optLong("id"), text(c, "title"), c.optLong("updatedAt"), text(c, "when"), state.isEmpty() ? "ok" : state,
            text(c, "note"), strings(c.optJSONArray("confirm")), !blocked && c.optBoolean("checked", true)));
        }
        groups.add(new Group(g.optLong("id"), folders, text(g, "headline"), text(g, "about"), text(g, "title"), text(g, "reason"), rows, job(g.optJSONObject("job"))));
      }
      List<Combine> recent = new ArrayList<>();
      JSONArray rs = o.optJSONArray("recent");
      if (rs != null) for (int i = 0; i < rs.length(); i++) {
        Combine c = combine(rs.optJSONObject(i));
        if (c != null) recent.add(c);
      }
      List<Job> jobs = new ArrayList<>();
      JSONArray js = o.optJSONArray("jobs");
      if (js != null) for (int i = 0; i < js.length(); i++) {
        Job j = job(js.optJSONObject(i));
        if (j != null) jobs.add(j);
      }
      return new View(groups, recent, o.optLong("computedAt"), o.optBoolean("computing", false), jobs, activity(o.optJSONObject("activity")));
    } catch (JSONException e) {
      return null;
    }
  }

  static Combine combine (JSONObject r) {
    if (r == null || r.optLong("id") <= 0) return null;
    JSONObject u = r.optJSONObject("undo");
    Undo undo = new Undo(text(u, "question"), text(u, "text"), text(u, "removeLabel"), text(u, "keepLabel"));
    return new Combine(r.optLong("id"), r.optLong("chatId"), text(r, "title"), text(r, "text"), longs(r.optJSONArray("sourceIds")), undo, r.optLong("createdAt"));
  }

  // ------------------------------------------------------------------ combining in the background

  /**
   * A combine job (TidyJob, docs/API.md "Combining in the background"): Combine and Combine all answer at once with
   * one per group; the server runs them one at a time and words every step (text). An id below zero is the phone's own
   * stand-in, shown from the tap until the server's answer.
   */
  // feature: chats.folders.tidy.background
  public static final class Job {
    public final long id, groupId, chatId, combineId, createdAt, updatedAt;
    public final String state, step, text, title, error, retryLabel;
    public final List<Long> chatIds;
    public final Combine combine;

    public Job (long id, long groupId, String state, String step, String text, long chatId, String title, List<Long> chatIds,
                long combineId, Combine combine, String error, String retryLabel, long createdAt, long updatedAt) {
      this.id = id;
      this.groupId = groupId;
      this.state = state;
      this.step = step;
      this.text = text;
      this.chatId = chatId;
      this.title = title;
      this.chatIds = chatIds;
      this.combineId = combineId;
      this.combine = combine;
      this.error = error;
      this.retryLabel = retryLabel;
      this.createdAt = createdAt;
      this.updatedAt = updatedAt;
    }

    public boolean active () {
      return "queued".equals(state) || "running".equals(state);
    }

    public boolean done () {
      return "done".equals(state);
    }

    public boolean failed () {
      return "failed".equals(state);
    }

    /** The phone's stand-in until the server answers (never sent to the server: retry, dismiss need a real one). */
    public boolean local () {
      return id < 0;
    }
  }

  /** view.activity: how many combines run, failed or just finished, and the indicator's words. */
  public static final class Activity {
    public final int active, failed, done;
    public final String text;

    public Activity (int active, int failed, int done, String text) {
      this.active = active;
      this.failed = failed;
      this.done = done;
      this.text = text;
    }

    /** Only finished ones: the indicator goes by itself a few seconds after it appeared. */
    public boolean doneOnly () {
      return active == 0 && failed == 0 && done > 0;
    }

    /**
     * The server's words for the pill, longest first: the whole text, then without the middle parts, then the part that
     * matters most alone (what failed, else what runs). The pill shows the first that fits ("Combined 1 group · 1 g…"
     * cut off the failure at 360 dp). Parts are the gateway's, joined by " · "; nothing is reworded here.
     */
    public java.util.List<String> labels () {
      java.util.List<String> out = new java.util.ArrayList<>();
      String[] parts = text == null ? new String[0] : text.split(" · ");
      if (parts.length == 0) return out;
      out.add(text);
      String first = parts[0], last = parts[parts.length - 1];
      if (parts.length > 2) out.add(failed > 0 ? first + " · " + last : first);
      if (parts.length > 1) {
        String alone = failed > 0 ? last : first;
        if (!out.contains(alone)) out.add(alone);
      }
      return out;
    }
  }

  /** Chat.combining: a chat a job is still making; the chat list shows text ("summarising…") under its name. */
  public static final class Combining {
    public final long jobId;
    public final String state, text;

    public Combining (long jobId, String state, String text) {
      this.jobId = jobId;
      this.state = state;
      this.text = text;
    }

    JSONObject json () throws JSONException {
      return new JSONObject().put("jobId", jobId).put("state", state).put("text", text);
    }

    @Override
    public boolean equals (Object o) {
      if (!(o instanceof Combining)) return false;
      Combining c = (Combining) o;
      return jobId == c.jobId && state.equals(c.state) && text.equals(c.text);
    }

    @Override
    public int hashCode () {
      return java.util.Objects.hash(jobId, state, text);
    }
  }

  static Job job (JSONObject j) {
    if (j == null || j.optLong("id") <= 0) return null;
    String state = text(j, "state");
    return new Job(j.optLong("id"), j.optLong("groupId"), state.isEmpty() ? "queued" : state, text(j, "step"), text(j, "text"), j.optLong("chatId"),
      text(j, "title"), longs(j.optJSONArray("chatIds")), j.optLong("combineId"), combine(j.optJSONObject("combine")), text(j, "error"),
      text(j, "retryLabel"), j.optLong("createdAt"), j.optLong("updatedAt"));
  }

  static Activity activity (JSONObject a) {
    if (a == null) return null;
    int active = Math.max(0, a.optInt("active")), failed = Math.max(0, a.optInt("failed")), done = Math.max(0, a.optInt("done"));
    String t = text(a, "text");
    if (t.isEmpty() || active + failed + done == 0) return null;
    return new Activity(active, failed, done, t);
  }

  /** A chat's "combining" (null, absent or malformed: none). */
  public static Combining combining (JSONObject o) {
    if (o == null || text(o, "text").isEmpty()) return null;
    return new Combining(o.optLong("jobId"), text(o, "state"), text(o, "text"));
  }

  /** What the group shows from the tap until the server's answer: "Combining…" (the server's first words too). */
  public static Job localJob (Group g, List<Long> chatIds) {
    return new Job(-g.id, g.id, "queued", "queued", "Combining…", 0, g.title, chatIds, 0, null, "", "", 0, 0);
  }

  /**
   * An older server's answer ({combine, chat}, after it waited): already done. Shown in the group's place as the new
   * server does, "Combined into “…”" with Open and Undo.
   */
  public static Job doneJob (Group g, Combined c) {
    String t = c.combine.title.isEmpty() ? g.title : c.combine.title;
    return new Job(-g.id, g.id, "done", "done", "Combined into “" + t + "”", c.chatId, t,
      c.combine.sourceIds, c.combine.id, c.combine, "", "", c.combine.createdAt, c.combine.createdAt);
  }

  /**
   * The server's view with what the phone knows sooner: [mine] (groupId → the group with the job it shows: a tap the
   * server has not answered yet, or an older server's finished combine) wins over a group without a job (or with a
   * failed one), and is put back where the server no longer lists it (an older server drops a combined group). A job
   * of the server's own (under way or done) always wins. Combines shown in place leave "recent".
   */
  public static View overlay (View v, java.util.Map<Long, Group> mine) {
    if (mine.isEmpty()) return v;
    List<Group> out = new ArrayList<>();
    Set<Long> seen = new LinkedHashSet<>();
    Set<Long> inPlace = new LinkedHashSet<>();
    for (Group g : v.groups) {
      Group m = mine.get(g.id);
      seen.add(g.id);
      if (m != null && (g.job == null || g.job.failed())) {
        out.add(m);
        if (m.job != null && m.job.combineId > 0) inPlace.add(m.job.combineId);
      } else {
        out.add(g);
      }
    }
    int at = 0;
    for (Group m : mine.values()) {
      if (seen.contains(m.id)) continue;
      out.add(Math.min(at++, out.size()), m);
      if (m.job != null && m.job.combineId > 0) inPlace.add(m.job.combineId);
    }
    for (Group g : out) if (g.job != null && g.job.done() && g.job.combineId > 0) inPlace.add(g.job.combineId);
    List<Combine> recent = new ArrayList<>();
    for (Combine c : v.recent) if (!inPlace.contains(c.id)) recent.add(c);
    return new View(out, recent, v.computedAt, v.computing, v.jobs, v.activity);
  }

  /**
   * How long until the app asks GET /api/v1/tidy again: while a job is queued or running, every 3 s with the live
   * connection down (no events tell it), a slow safety ask every 15 s while it is up; 0: not at all.
   */
  public static long pollDelayMs (View v, boolean liveUp) {
    if (v == null || !v.active()) return 0;
    return liveUp ? POLL_LIVE_MS : POLL_DOWN_MS;
  }

  public static final long POLL_DOWN_MS = 3000, POLL_LIVE_MS = 15000;

  /** A finished-only indicator stays this long after it first showed. */
  public static final long DONE_SHOWN_MS = 6000;

  /** Whether the indicator shows [a] now: under way or failed, yes; only finished, for [DONE_SHOWN_MS] after [since]. */
  public static boolean activityShows (Activity a, long since, long now) {
    if (a == null) return false;
    if (!a.doneOnly()) return true;
    return since > 0 && now - since < DONE_SHOWN_MS;
  }

  public static String jobPath (long jobId) {
    return PATH + "/jobs/" + jobId;
  }

  public static String retryPath (long jobId) {
    return PATH + "/jobs/" + jobId + "/retry";
  }

  public static String dismissJobPath (long jobId) {
    return PATH + "/jobs/" + jobId + "/dismiss";
  }

  /** A background combine's or a retry's answer {job, view}; null when it is not one (an older server's {combine, chat}). */
  public static final class Started {
    public final Job job;
    public final View view;

    Started (Job job, View view) {
      this.job = job;
      this.view = view;
    }
  }

  public static Started started (String json) {
    try {
      JSONObject o = new JSONObject(json);
      Job j = job(o.optJSONObject("job"));
      if (j == null) return null;
      JSONObject v = o.optJSONObject("view");
      return new Started(j, v != null ? parse(v.toString()) : null);
    } catch (JSONException e) {
      return null;
    }
  }

  // ------------------------------------------------------------------ combine all

  /** One group of Combine all: its checked chats (two or more), and the ones that ask first. */
  // feature: chats.folders.tidy.combine_all
  public static final class Pick {
    public final Group group;
    public final List<Long> chatIds;
    public final List<Row> asks;

    Pick (Group group, List<Long> chatIds, List<Row> asks) {
      this.group = group;
      this.chatIds = chatIds;
      this.asks = asks;
    }
  }

  public static final String COMBINE_ALL_PATH = PATH + "/combine-all";

  /** Combine all is offered while two or more groups listed have no job (or a failed one). */
  public static boolean offersCombineAll (List<Group> groups) {
    int n = 0;
    for (Group g : groups) if (g.open()) n++;
    return n >= 2;
  }

  /**
   * What Combine all sends: every listed group without a job (or with a failed one) and two or more checked, with its
   * ticks as they are ([checked] by group id; a group not in it, as the server checked it). Fewer than two: left out.
   */
  public static List<Pick> picks (List<Group> groups, java.util.Map<Long, Set<Long>> checked) {
    List<Pick> out = new ArrayList<>();
    for (Group g : groups) {
      if (!g.open()) continue;
      Set<Long> c = checked.get(g.id);
      if (c == null) c = initiallyChecked(g);
      List<Long> ids = chosen(g, c);
      if (ids.size() < 2) continue;
      out.add(new Pick(g, ids, toConfirm(g, c)));
    }
    return out;
  }

  public static int chatCount (List<Pick> picks) {
    int n = 0;
    for (Pick p : picks) n += p.chatIds.size();
    return n;
  }

  /** Every chat of [picks] that asks first, across the groups: one "Before combining" for all of them. */
  public static List<Row> asksOf (List<Pick> picks) {
    List<Row> out = new ArrayList<>();
    for (Pick p : picks) out.addAll(p.asks);
    return out;
  }

  /** "Combine all · 3 groups, 8 chats": what the button will touch. */
  public static String combineAllLabel (int groups, int chats) {
    return "Combine all · " + (groups == 1 ? "1 group" : groups + " groups") + ", " + (chats == 1 ? "1 chat" : chats + " chats");
  }

  /** Before combining all: "2 chats need your OK before 3 groups are combined:" (the server's 409 words it the same). */
  public static String confirmAllText (int chats, int groups) {
    return (chats == 1 ? "1 chat needs" : chats + " chats need") + " your OK before " + (groups == 1 ? "1 group is" : groups + " groups are") + " combined:";
  }

  /** Combine all's body: {groups: [{id, chatIds}], folderId (left out without one), confirm, lang, clientKey}. */
  public static String combineAllBody (List<Pick> picks, int folderId, List<String> confirm, String clientKey) {
    try {
      JSONArray gs = new JSONArray();
      for (Pick p : picks) gs.put(new JSONObject().put("id", p.group.id).put("chatIds", new JSONArray(p.chatIds)));
      JSONObject o = new JSONObject().put("groups", gs);
      if (folderId > 0) o.put("folderId", folderId);
      o.put("confirm", new JSONArray(confirm)).put("lang", "en").put("clientKey", clientKey == null ? "" : clientKey);
      return o.toString();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Combine all's answer {jobs, skipped: [{groupId, error}], view}; null when it is not one. */
  public static final class AllStarted {
    public final List<Job> jobs;
    public final List<Long> skipped;
    public final String skippedError;
    public final View view;

    AllStarted (List<Job> jobs, List<Long> skipped, String skippedError, View view) {
      this.jobs = jobs;
      this.skipped = skipped;
      this.skippedError = skippedError;
      this.view = view;
    }
  }

  public static AllStarted allStarted (String json) {
    try {
      JSONObject o = new JSONObject(json);
      JSONArray js = o.optJSONArray("jobs");
      if (js == null) return null;
      List<Job> jobs = new ArrayList<>();
      for (int i = 0; i < js.length(); i++) {
        Job j = job(js.optJSONObject(i));
        if (j != null) jobs.add(j);
      }
      List<Long> skipped = new ArrayList<>();
      String error = "";
      JSONArray sk = o.optJSONArray("skipped");
      if (sk != null) for (int i = 0; i < sk.length(); i++) {
        JSONObject x = sk.optJSONObject(i);
        if (x == null) continue;
        skipped.add(x.optLong("groupId"));
        if (error.isEmpty()) error = text(x, "error");
      }
      JSONObject v = o.optJSONObject("view");
      return new AllStarted(jobs, skipped, error, v != null ? parse(v.toString()) : null);
    } catch (JSONException e) {
      return null;
    }
  }

  /** A server without Combine all (404 on /combine-all, or 405): the app combines the groups one after another. */
  public static boolean noCombineAll (int status) {
    return status == 404 || status == 405;
  }

  // ------------------------------------------------------------------ the folder's entry

  /**
   * "Tidy up · 2 groups" (the folder's entry on the chat list). Short: the entry sits left of the compose button, and
   * "… 2 groups of similar chats" was cut at 360 and 412 dp (emulator captures, 2026-11-27).
   */
  public static String pillLabel (int groups) {
    return "Tidy up · " + (groups == 1 ? "1 group" : groups + " groups");
  }

  /** Which groups the entry offers ("3,7,"): hiding the entry lasts until this changes. */
  public static String key (List<Group> groups) {
    StringBuilder b = new StringBuilder();
    for (Group g : groups) b.append(g.id).append(',');
    return b.toString();
  }

  // ------------------------------------------------------------------ choosing

  /** The rows checked when the group is shown: as the server says, never a blocked one. */
  public static Set<Long> initiallyChecked (Group g) {
    Set<Long> out = new LinkedHashSet<>();
    for (Row r : g.chats) if (r.checked && !r.blocked()) out.add(r.id);
    return out;
  }

  /** A tap on a row: blocked rows never change. */
  public static boolean toggle (Group g, Set<Long> checked, long chatId) {
    Row r = g.row(chatId);
    if (r == null || r.blocked()) return false;
    if (!checked.remove(chatId)) checked.add(chatId);
    return true;
  }

  /** The checked chats in the group's order, blocked ones left out. */
  public static List<Long> chosen (Group g, Set<Long> checked) {
    List<Long> out = new ArrayList<>();
    for (Row r : g.chats) if (checked.contains(r.id) && !r.blocked()) out.add(r.id);
    return out;
  }

  /** Combine is offered with two or more chats checked. */
  public static boolean canCombine (Group g, Set<Long> checked) {
    return chosen(g, checked).size() >= 2;
  }

  /** The checked rows that ask first: their notes are the confirmation's lines, their tokens go with Combine. */
  public static List<Row> toConfirm (Group g, Set<Long> checked) {
    List<Row> out = new ArrayList<>();
    for (Row r : g.chats) if (checked.contains(r.id) && r.asks()) out.add(r);
    return out;
  }

  public static List<String> tokens (List<Row> rows) {
    List<String> out = new ArrayList<>();
    for (Row r : rows) for (String t : r.confirm) if (!out.contains(t)) out.add(t);
    return out;
  }

  // ------------------------------------------------------------------ requests

  public static String combinePath (long groupId) {
    return PATH + "/groups/" + groupId + "/combine";
  }

  public static String dismissPath (long groupId) {
    return PATH + "/groups/" + groupId + "/dismiss";
  }

  public static String undoPath (long combineId) {
    return PATH + "/combines/" + combineId + "/undo";
  }

  /** POST /api/v1/tidy/hints/:chatId/continue or …/dismiss. */
  public static String hintPath (long chatId, boolean cont) {
    return PATH + "/hints/" + chatId + (cont ? "/continue" : "/dismiss");
  }

  /** Combine's body: {chatIds, folderId (where it was opened; left out without one), confirm, lang, clientKey}. */
  public static String combineBody (List<Long> chatIds, int folderId, List<String> confirm, String clientKey) {
    return combineBody(chatIds, folderId, confirm, clientKey, false);
  }

  /** As above; [background]: the server answers at once with the job ({job, view}); an older one ignores it and waits. */
  public static String combineBody (List<Long> chatIds, int folderId, List<String> confirm, String clientKey, boolean background) {
    try {
      JSONObject o = new JSONObject().put("chatIds", new JSONArray(chatIds));
      if (folderId > 0) o.put("folderId", folderId);
      o.put("confirm", new JSONArray(confirm)).put("lang", "en").put("clientKey", clientKey == null ? "" : clientKey);
      if (background) o.put("background", true);
      return o.toString();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  public static String undoBody (boolean keepNew) {
    return "{\"keepNew\":" + keepNew + "}";
  }

  // ------------------------------------------------------------------ answers

  /** What the server asked to confirm before it combines (a 409 with "confirm"). */
  public static final class Ask {
    public final String token, text;
    public final long chatId, groupId;

    public Ask (String token, long chatId, String text) {
      this(token, chatId, 0, text);
    }

    public Ask (String token, long chatId, long groupId, String text) {
      this.token = token;
      this.chatId = chatId;
      this.groupId = groupId;
      this.text = text;
    }
  }

  /** A refused Combine: confirm these first (a 409 with "confirm"), or a plain message (blocked, gone, 503, …). */
  public static final class Refusal {
    public final int status;
    public final String error;
    public final List<Ask> confirm;
    public final boolean blocked;
    /** The confirmation's title ("Before combining") and, for Combine all, its line over the list; "" when not given. */
    public final String title, text;

    Refusal (int status, String error, List<Ask> confirm, boolean blocked, String title, String text) {
      this.status = status;
      this.error = error;
      this.confirm = confirm;
      this.blocked = blocked;
      this.title = title;
      this.text = text;
    }

    public boolean asksToConfirm () {
      return status == 409 && !confirm.isEmpty();
    }
  }

  /** A failure's body (GatewayError.wire's JSON, or a plain message) as a Refusal. */
  public static Refusal refusal (int status, String body) {
    List<Ask> asks = new ArrayList<>();
    String error = body == null ? "" : body;
    String title = "", text = "";
    boolean blocked = false;
    if (body != null && body.startsWith("{")) {
      try {
        JSONObject o = new JSONObject(body);
        error = text(o, "error");
        title = text(o, "title");
        text = text(o, "text");
        JSONArray a = o.optJSONArray("confirm");
        if (a != null) for (int i = 0; i < a.length(); i++) {
          JSONObject x = a.optJSONObject(i);
          if (x != null && !text(x, "token").isEmpty()) asks.add(new Ask(text(x, "token"), x.optLong("chatId"), x.optLong("groupId"), text(x, "text")));
        }
        blocked = o.optJSONArray("blocked") != null;
      } catch (JSONException ignored) { }
    }
    return new Refusal(status, error, asks, blocked, title, text);
  }

  public static List<String> askTokens (List<Ask> asks) {
    List<String> out = new ArrayList<>();
    for (Ask a : asks) if (!out.contains(a.token)) out.add(a.token);
    return out;
  }

  /** Combine's answer {combine, chat}: the combine and the new chat's id; null when it is not one. */
  public static final class Combined {
    public final Combine combine;
    public final long chatId;

    Combined (Combine combine, long chatId) {
      this.combine = combine;
      this.chatId = chatId;
    }
  }

  public static Combined combined (String json) {
    try {
      JSONObject o = new JSONObject(json);
      Combine c = combine(o.optJSONObject("combine"));
      JSONObject chat = o.optJSONObject("chat");
      long id = chat != null ? chat.optLong("id") : 0;
      if (c == null) return null;
      return new Combined(c, id > 0 ? id : c.chatId);
    } catch (JSONException e) {
      return null;
    }
  }

  /** "Continue there" answers {chat}: the earlier chat to open; 0 when it is not one. */
  public static long continuedChat (String json) {
    try {
      JSONObject chat = new JSONObject(json).optJSONObject("chat");
      return chat != null ? chat.optLong("id") : 0;
    } catch (JSONException e) {
      return 0;
    }
  }

  // ------------------------------------------------------------------ a new chat's "continue there?"

  /** Chat.continueHint: the earlier chat this new one looks like, and the bar's words. */
  // feature: chats.tidy.hint
  public static final class Hint {
    public final long chatId;
    public final String title, text, continueLabel, dismissLabel;

    public Hint (long chatId, String title, String text, String continueLabel, String dismissLabel) {
      this.chatId = chatId;
      this.title = title;
      this.text = text;
      this.continueLabel = continueLabel;
      this.dismissLabel = dismissLabel;
    }

    JSONObject json () throws JSONException {
      return new JSONObject().put("chatId", chatId).put("title", title).put("text", text).put("continueLabel", continueLabel).put("dismissLabel", dismissLabel);
    }

    @Override
    public boolean equals (Object o) {
      if (!(o instanceof Hint)) return false;
      Hint h = (Hint) o;
      return chatId == h.chatId && title.equals(h.title) && text.equals(h.text) && continueLabel.equals(h.continueLabel) && dismissLabel.equals(h.dismissLabel);
    }

    @Override
    public int hashCode () {
      return java.util.Objects.hash(chatId, title, text);
    }
  }

  /** A chat's "continueHint" (null, absent or malformed: none). */
  public static Hint hint (JSONObject o) {
    if (o == null || o.optLong("chatId") <= 0 || text(o, "text").isEmpty()) return null;
    return new Hint(o.optLong("chatId"), text(o, "title"), text(o, "text"), text(o, "continueLabel"), text(o, "dismissLabel"));
  }

  // ------------------------------------------------------------------ the app's own words

  public enum Action { COMBINE, COMBINE_ALL, RETRY, DISMISS, UNDO, CONTINUE }

  /** What a tap that needs the server says when the phone is offline (never a spinner). */
  public static String offline (Action a) {
    switch (a) {
      case COMBINE: return "Combining needs the server, and you're offline. Try again when you're back online.";
      case COMBINE_ALL: return "Combining all the groups needs the server, and you're offline. Try again when you're back online.";
      case RETRY: return "Retrying needs the server, and you're offline. Try again when you're back online.";
      case DISMISS: return "Turning this down needs the server, and you're offline. Try again when you're back online.";
      case UNDO: return "Undoing needs the server, and you're offline. Try again when you're back online.";
      default: return "This needs the server, and you're offline. Try again when you're back online.";
    }
  }
}
