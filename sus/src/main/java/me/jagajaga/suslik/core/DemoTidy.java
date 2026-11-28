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
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The demo server's Tidy up (gateway src/tidy.js), the same example as the Mac and iPhone demo: in the Trips folder, four
 * chats about the Golvik trip ("Golvik hotel" pinned, so it asks; "Dinner in Golvik" with a background task, so it is
 * blocked) and, in Finance, two about Acme invoice #2291; one combine to undo ("Car insurance renewal"); and
 * a new chat whose first message looks like "Golvik hotel" (its continueHint, set in FakeBackend). Answers the tidy
 * API as the gateway does (the view, 409s with what to confirm or what is blocked, combine, "Not these", undo, the
 * hint's two answers) and sends the "tidy" event, the chats and the folders as they change.
 *
 * Combining in the background as the gateway's tidy_jobs do (docs/API.md "Combining in the background"): Combine with
 * `background` and Combine all answer at once with a job per group; the new chat is listed at once ("summarising…"),
 * the jobs run one at a time with real timing (queued, summarising a couple of seconds, finishing, done) and the
 * first message becomes the digest when it is done. In Trips a second group, the lake cabin weekend (its booking chat
 * has an automation that moves, so it asks too), fails once ("the bot didn't answer") so Retry can be seen. Combine
 * all's 409 lists every chat to confirm across the groups at once. Demo links can hold the jobs at "summarising" (the
 * captures of a job under way) and hide yesterday's combine (the screen without "Recently combined").
 */
// feature: chats.folders.tidy
// feature: chats.folders.tidy.background
// feature: chats.folders.tidy.combine_all
final class DemoTidy {
  private static final class Group {
    final long id;
    final String about, title, reason;
    final List<Long> chats = new ArrayList<>();
    String status = "pending";

    Group (long id, String about, String title, String reason) {
      this.id = id;
      this.about = about;
      this.title = title;
      this.reason = reason;
    }
  }

  private static final class Done {
    final long id, groupId, chatId, createdAt;
    final String title;
    final List<Long> archived = new ArrayList<>();
    final List<Integer> folders = new ArrayList<>();
    /** How many chats it was made from (the seeded one's are not on the demo server). */
    int count;
    boolean undone;

    Done (long id, long groupId, long chatId, String title, long createdAt) {
      this.id = id;
      this.groupId = groupId;
      this.chatId = chatId;
      this.title = title;
      this.createdAt = createdAt;
    }
  }

  /** A combine job (the gateway's tidy_jobs row). */
  private static final class Job {
    final long id, groupId, createdAt;
    final List<Long> chatIds = new ArrayList<>();
    final String title, clientKey, batch;
    final int folderId;
    String state = "queued", step = "queued", error = "", snapshot = "{}";
    long chatId, combineId, updatedAt;
    boolean hidden, scheduled;

    Job (long id, long groupId, String title, int folderId, String clientKey, String batch, long now) {
      this.id = id;
      this.groupId = groupId;
      this.title = title;
      this.folderId = folderId;
      this.clientKey = clientKey;
      this.batch = batch;
      this.createdAt = now;
      this.updatedAt = now;
    }

    boolean active () {
      return "queued".equals(state) || "running".equals(state);
    }
  }

  private final FakeBackend fb;
  private final List<Group> groups = new ArrayList<>();
  private final List<Job> jobs = new ArrayList<>();
  private long nextJob = 1;
  /** The cabin group's first try fails ("the bot didn't answer"), the next works: Retry can be seen. */
  private boolean failedOnce;
  /** Demo links: jobs wait at "summarising" (captures of a job under way); yesterday's combine hidden. */
  private boolean hold, hideSeeded;
  /** A job's steps, as long as a real one takes on a small server. */
  static long queuedMs = 600, summarisingMs = 2600, finishingMs = 800;
  static final long DONE_SHOW_SEC = 600;
  static final long CABIN = 3;
  static final String AUTOMATION_NOTE = "Its automation “Check-in reminder” moves to the new chat";
  static final String FAILURE = "the bot didn’t answer while summarising";
  private final List<Done> combines = new ArrayList<>();
  /** Chats that ask first ("pinned:<id>") or cannot be combined now, with the server's note. */
  private final Map<Long, String[]> held = new LinkedHashMap<>();
  private long nextCombine = 1;

  static final String PINNED_NOTE = "Pinned: it will be unpinned and archived";
  static final String BLOCKED_NOTE = "A background task is running here";

  DemoTidy (FakeBackend fb) {
    this.fb = fb;
    Group golvik = group(1, "the Golvik trip", "Golvik trip", "All plan the same 3–6 March trip: flights, hotel, dinner",
      "Flights to Golvik", "Golvik hotel", "Dinner in Golvik", "Golvik weather");
    group(2, "the Acme invoice", "Acme invoice", "Both about invoice #2291 and its €49 fee",
      "Acme invoice #2291", "Was the Acme fee taken twice?");
    group(CABIN, "the lake cabin weekend", "Lake cabin weekend", "Both plan the same 14–16 March weekend at the cabin",
      "Cabin booking for the weekend", "Packing list for the cabin");
    long booking = fb.chatIdByTitle("Cabin booking for the weekend");
    if (booking != 0) held.put(booking, new String[] {"ask", AUTOMATION_NOTE, "automation:" + booking});
    if (!golvik.chats.isEmpty()) {
      // The same chats as the Mac and iPhone demo: the pinned hotel asks first, the dinner (background task) is held back.
      long hotel = fb.chatIdByTitle("Golvik hotel");
      if (hotel != 0) held.put(hotel, new String[] {"ask", PINNED_NOTE, "pinned:" + hotel});
      long dinner = fb.chatIdByTitle("Dinner in Golvik");
      if (dinner != 0) held.put(dinner, new String[] {"blocked", BLOCKED_NOTE, ""});
    }
    // One combine of yesterday, still to be undone: "Car insurance renewal" from two chats (not on the demo server: the
    // demo's archive stays empty).
    long car = fb.chatIdByTitle("Car insurance renewal");
    if (car != 0) {
      Done d = new Done(nextCombine++, 0, car, "Car insurance renewal", System.currentTimeMillis() / 1000L - 86400);
      d.count = 2;
      combines.add(d);
    }
  }

  private Group group (long id, String about, String title, String reason, String... chatTitles) {
    Group g = new Group(id, about, title, reason);
    for (String t : chatTitles) {
      long c = fb.chatIdByTitle(t);
      if (c != 0) g.chats.add(c);
    }
    if (g.chats.size() >= 2) groups.add(g);
    return g;
  }

  /** The demo's "Continue there?" on "Hotel check-in time", as the gateway's hintJson words it. */
  static Tidy.Hint hint (long chatId, String title) {
    return new Tidy.Hint(chatId, title, "This looks like “" + title + "” from 2 days ago. Continue there?", "Continue there", "Not now");
  }

  /** "2 days ago", as the gateway's ago(). */
  static String ago (long sec, long now) {
    long d = Math.max(0, now - sec);
    if (d < 3600) return "just now";
    if (d < 86400) {
      long h = Math.round(d / 3600.0);
      return h + (h == 1 ? " hour ago" : " hours ago");
    }
    long days = Math.round(d / 86400.0);
    return days + (days == 1 ? " day ago" : " days ago");
  }

  private Group find (long id) {
    for (Group g : groups) if (g.id == id) return g;
    return null;
  }

  /** The group's chats still there (not archived, not deleted). */
  private List<SusModel.ChatInfo> live (Group g) {
    List<SusModel.ChatInfo> out = new ArrayList<>();
    for (long id : g.chats) {
      SusModel.ChatInfo c = fb.serverChatOf(id);
      if (c != null && !c.archived) out.add(c);
    }
    return out;
  }

  private JSONObject groupJson (Group g, long now) throws JSONException {
    List<SusModel.ChatInfo> chats = live(g);
    if (chats.size() < 2) return null;
    JSONArray rows = new JSONArray();
    int usable = 0;
    for (SusModel.ChatInfo c : chats) {
      String[] h = held.get(c.id);
      String state = h != null ? h[0] : "ok";
      JSONArray confirm = new JSONArray();
      if (h != null && !h[2].isEmpty()) confirm.put(h[2]);
      if (!"blocked".equals(state)) usable++;
      rows.put(new JSONObject().put("id", c.id).put("title", c.title).put("updatedAt", c.updatedAt).put("when", ago(c.updatedAt, now))
        .put("state", state).put("note", h != null ? h[1] : "").put("confirm", confirm).put("checked", !"blocked".equals(state)));
    }
    if (usable < 2) return null;
    JSONArray folderIds = new JSONArray();
    for (Map.Entry<Integer, Set<Long>> f : fb.folders().membership().entrySet()) {
      int n = 0;
      for (SusModel.ChatInfo c : chats) if (f.getValue().contains(c.id)) n++;
      if (n >= 2) folderIds.put(f.getKey());
    }
    JSONArray ids = new JSONArray();
    for (SusModel.ChatInfo c : chats) ids.put(c.id);
    return new JSONObject().put("id", g.id).put("folderIds", folderIds).put("chatIds", ids)
      .put("headline", "These " + chats.size() + " chats are all about " + g.about).put("about", g.about).put("title", g.title)
      .put("reason", g.reason).put("chats", rows).put("score", 0.9);
  }

  private JSONObject combineJson (Done d) throws JSONException {
    SusModel.ChatInfo chat = fb.serverChatOf(d.chatId);
    String title = chat != null ? chat.title : d.title;
    int n = Math.max(d.count, d.archived.size());
    String chats = n == 1 ? "1 chat" : n + " chats";
    return new JSONObject().put("id", d.id).put("chatId", d.chatId).put("title", title).put("sourceIds", new JSONArray(d.archived))
      .put("text", "Combined " + chats + " into “" + title + "”")
      .put("undo", new JSONObject().put("question", "Undo combining?")
        .put("text", "The " + chats + " come back from the archive. What about the new chat?")
        .put("removeLabel", "Remove the new chat").put("keepLabel", "Keep it too"))
      .put("createdAt", d.createdAt);
  }

  /** The group's newest job the sheet shows (under way, failed, or done in the last 10 minutes), or null. */
  private Job shownJob (long groupId, long now) {
    Job out = null;
    for (Job j : jobs) if (j.groupId == groupId && shown(j, now)) out = j;
    return out;
  }

  private static boolean shown (Job j, long now) {
    return !j.hidden && (j.active() || "failed".equals(j.state) || ("done".equals(j.state) && j.updatedAt >= now - DONE_SHOW_SEC));
  }

  private Job activeJob (long groupId) {
    for (Job j : jobs) if (j.groupId == groupId && j.active()) return j;
    return null;
  }

  private Job job (long id) {
    for (Job j : jobs) if (j.id == id) return j;
    return null;
  }

  /** As the gateway's jobJson words it. */
  private JSONObject jobJson (Job j) throws JSONException {
    SusModel.ChatInfo chat = j.chatId != 0 ? fb.serverChatOf(j.chatId) : null;
    String title = chat != null ? chat.title : j.title;
    String text;
    if ("failed".equals(j.state)) text = "Couldn’t combine: " + j.error.replaceAll("[.\\s]+$", "") + ". Nothing was lost: the chats are as they were.";
    else if ("done".equals(j.state)) text = "Combined into “" + title + "”";
    else if ("summarising".equals(j.step)) text = "Summarising " + (j.chatIds.size() == 1 ? "1 chat" : j.chatIds.size() + " chats") + "…";
    else if ("archiving".equals(j.step)) text = "Archiving the originals…";
    else text = "Combining…";
    Done d = null;
    for (Done x : combines) if (x.id == j.combineId && !x.undone) d = x;
    return new JSONObject().put("id", j.id).put("groupId", j.groupId).put("state", j.state).put("step", j.step).put("text", text)
      .put("chatId", chat != null ? chat.id : 0).put("title", title).put("chatIds", new JSONArray(j.chatIds))
      .put("combineId", d != null ? d.id : 0).put("combine", d != null ? combineJson(d) : JSONObject.NULL)
      .put("error", "failed".equals(j.state) ? j.error : "").put("retryLabel", "failed".equals(j.state) ? "Retry" : "")
      .put("createdAt", j.createdAt).put("updatedAt", j.updatedAt);
  }

  private static String plural (int n, String one, String many) {
    return n + " " + (n == 1 ? one : many);
  }

  synchronized String view () {
    long now = System.currentTimeMillis() / 1000L;
    try {
      JSONArray gs = new JSONArray();
      java.util.Set<Long> inPlace = new java.util.HashSet<>();
      for (Group g : groups) {
        Job job = shownJob(g.id, now);
        boolean doneHere = job != null && "done".equals(job.state);
        if (!"pending".equals(g.status) && !("combined".equals(g.status) && doneHere)) continue;
        // Under way or done: the group as it was when Combine was pressed; else as it is now.
        JSONObject j = job == null || "failed".equals(job.state) ? groupJson(g, now) : new JSONObject(job.snapshot);
        if (j == null || !j.has("id")) continue;
        j.put("job", job != null ? jobJson(job) : JSONObject.NULL);
        if (doneHere) inPlace.add(job.combineId);
        gs.put(j);
      }
      JSONArray recent = new JSONArray();
      for (int i = combines.size() - 1; i >= 0; i--) {
        Done d = combines.get(i);
        if (d.undone || inPlace.contains(d.id) || (hideSeeded && d.groupId == 0)) continue;
        recent.put(combineJson(d));
      }
      JSONArray js = new JSONArray();
      int active = 0, failed = 0, done = 0;
      for (Job job : jobs) {
        if (!shown(job, now)) continue;
        js.put(jobJson(job));
        if (job.active()) active++;
        else if ("failed".equals(job.state)) failed++;
        else if (job.updatedAt >= now - 60) done++;
      }
      Object activity = JSONObject.NULL;
      if (active + failed + done > 0) {
        List<String> parts = new ArrayList<>();
        if (active > 0) parts.add("Combining " + plural(active, "group", "groups") + "…");
        if (done > 0 && active > 0) parts.add(done + " done");
        if (active == 0 && done > 0) parts.add("Combined " + plural(done, "group", "groups"));
        if (failed > 0) parts.add(plural(failed, "group", "groups") + " couldn’t be combined");
        activity = new JSONObject().put("active", active).put("failed", failed).put("done", done).put("text", String.join(" · ", parts));
      }
      return new JSONObject().put("groups", gs).put("recent", recent).put("jobs", js).put("activity", activity)
        .put("computedAt", now - 600).put("computing", false).toString();
    } catch (JSONException e) {
      return "{\"groups\":[],\"recent\":[]}";
    }
  }

  private static final Pattern COMBINE = Pattern.compile("^/api/v1/tidy/groups/(\\d+)/(combine|dismiss)$");
  private static final Pattern UNDO = Pattern.compile("^/api/v1/tidy/combines/(\\d+)/undo$");
  private static final Pattern HINT = Pattern.compile("^/api/v1/tidy/hints/(\\d+)/(continue|dismiss)$");
  private static final Pattern JOB = Pattern.compile("^/api/v1/tidy/jobs/(\\d+)(/retry|/dismiss)?$");

  private static SusException refused (int status, String error, String key, JSONArray list) {
    SusException e = new SusException(status, error);
    try {
      JSONObject body = new JSONObject().put("error", error);
      if (key != null) body.put(key, list);
      e.body = body.toString();
    } catch (JSONException ignored) { }
    return e;
  }

  /** The answer (String) or the failure (SusException) for a tidy call; null when the path is not one. */
  Object route (String method, String path, String json) {
    if (path == null || !path.startsWith(Tidy.PATH)) return null;
    try {
      JSONObject body = json != null && !json.isEmpty() ? new JSONObject(json) : new JSONObject();
      if ("GET".equals(method) && path.equals(Tidy.PATH)) return view();
      Matcher jm = JOB.matcher(path);
      if (jm.matches()) {
        long id = Long.parseLong(jm.group(1));
        String what = jm.group(2);
        if (what == null) return "GET".equals(method) ? jobAnswer(id) : new SusException(404, "Not found");
        if (!"POST".equals(method)) return new SusException(404, "Not found");
        return "/retry".equals(what) ? retry(id) : dismissJob(id);
      }
      if (!"POST".equals(method)) return new SusException(404, "Not found");
      if (path.equals(Tidy.PATH + "/demo-reset")) return reset(body.optBoolean("noRecent", false));
      if (path.equals(Tidy.PATH + "/demo-hold")) {
        synchronized (this) {
          hold = body.optBoolean("hold", true);
        }
        return view();
      }
      if (path.equals(Tidy.COMBINE_ALL_PATH)) return combineAll(body);
      Matcher m = COMBINE.matcher(path);
      if (m.matches()) {
        long id = Long.parseLong(m.group(1));
        return "combine".equals(m.group(2)) ? combine(id, body) : dismiss(id);
      }
      m = UNDO.matcher(path);
      if (m.matches()) return undo(Long.parseLong(m.group(1)), body.optBoolean("keepNew", false));
      m = HINT.matcher(path);
      if (m.matches()) return hint(Long.parseLong(m.group(1)), "continue".equals(m.group(2)));
      return new SusException(404, "Not found");
    } catch (JSONException e) {
      return new SusException(400, "Bad JSON");
    }
  }

  /** The demo's start again (captures run its pages once per theme and size): combines undone, groups pending, the hint back. */
  private Object reset (boolean noRecent) {
    List<Done> made = new ArrayList<>();
    List<Long> unfinished = new ArrayList<>();
    synchronized (this) {
      for (Done d : combines) if (d.groupId != 0 && !d.undone) made.add(d);
      for (Group g : groups) g.status = "pending";
      // Jobs under way leave their new chats behind: those go too.
      for (Job j : jobs) if (j.active() && j.chatId != 0) unfinished.add(j.chatId);
      jobs.clear();
      failedOnce = false;
      hold = false;
      hideSeeded = noRecent;
    }
    for (Done d : made) undo(d.id, false);
    for (long id : unfinished) fb.removeChat(id);
    long checkIn = fb.chatIdByTitle("Hotel check-in time"), hotel = fb.chatIdByTitle("Golvik hotel");
    if (checkIn != 0 && hotel != 0) {
      fb.setArchived(checkIn, false);
      fb.setHint(checkIn, hint(hotel, "Golvik hotel"));
    }
    String v = view();
    fb.emitTidy(v);
    return v;
  }

  private Object dismiss (long id) {
    synchronized (this) {
      Group g = find(id);
      if (g == null) return new SusException(404, "Suggestion not found");
      if ("pending".equals(g.status)) g.status = "dismissed";
    }
    String v = view();
    fb.emitTidy(v);
    return v;
  }

  /** What Combine of [g] with [want] meets: a plain refusal, chats held back, chats still to confirm, or the chats. */
  private static final class Check {
    SusException error;
    final List<SusModel.ChatInfo> chats = new ArrayList<>();
    final JSONArray blocked = new JSONArray(), missing = new JSONArray();
    String firstBlocked;
  }

  /** The gateway's checkGroup. Callers hold the lock. */
  private Check check (Group g, JSONArray want, java.util.Set<String> agreed) throws JSONException {
    Check k = new Check();
    if (!"pending".equals(g.status)) {
      k.error = refused(409, "combined".equals(g.status) ? "These chats were already combined" : "This suggestion was turned down", null, null);
      return k;
    }
    List<Long> ids = new ArrayList<>();
    if (want != null) for (int i = 0; i < want.length(); i++) if (!ids.contains(want.getLong(i))) ids.add(want.getLong(i));
    for (long c : ids) {
      if (!g.chats.contains(c)) { k.error = new SusException(400, "Only chats of this suggestion can be combined"); return k; }
      SusModel.ChatInfo info = fb.serverChatOf(c);
      if (info == null) { k.error = new SusException(404, "Chat not found"); return k; }
      if (info.archived) { k.error = refused(409, "One of these chats is already archived", null, null); return k; }
      k.chats.add(info);
    }
    if (k.chats.size() < 2) { k.error = new SusException(400, "Pick two or more chats to combine"); return k; }
    for (SusModel.ChatInfo c : k.chats) {
      String[] h = held.get(c.id);
      if (h != null && "blocked".equals(h[0])) {
        k.blocked.put(new JSONObject().put("chatId", c.id).put("groupId", g.id).put("note", h[1]));
        if (k.firstBlocked == null) k.firstBlocked = "“" + c.title + "” can’t be combined now: " + Character.toLowerCase(h[1].charAt(0)) + h[1].substring(1) + ". Uncheck it.";
      }
    }
    for (SusModel.ChatInfo c : k.chats) {
      String[] h = held.get(c.id);
      if (h != null && !h[2].isEmpty() && !agreed.contains(h[2])) k.missing.put(new JSONObject().put("token", h[2]).put("chatId", c.id).put("groupId", g.id).put("text", c.title + ": " + h[1]));
    }
    return k;
  }

  private static java.util.Set<String> agreed (JSONObject body) {
    java.util.Set<String> out = new java.util.HashSet<>();
    JSONArray confirm = body.optJSONArray("confirm");
    if (confirm != null) for (int i = 0; i < confirm.length(); i++) out.add(confirm.optString(i));
    return out;
  }

  private Object combine (long id, JSONObject body) throws JSONException {
    boolean background = body.optBoolean("background", false);
    String key = body.optString("clientKey", "");
    Group g;
    Check k;
    synchronized (this) {
      g = find(id);
      if (g == null) return new SusException(404, "Suggestion not found");
      if (background) {
        Job prior = null;
        if (!key.isEmpty()) for (Job j : jobs) if (key.equals(j.clientKey)) prior = j;
        if (prior == null) prior = activeJob(g.id);
        if (prior != null) return new JSONObject().put("job", jobJson(prior)).put("view", new JSONObject(view())).toString();
      } else if (activeJob(g.id) != null) {
        return refused(409, "Still combining", null, null);
      }
      k = check(g, body.optJSONArray("chatIds"), agreed(body));
      if (k.error != null) return k.error;
      if (k.firstBlocked != null) return refused(409, k.firstBlocked, "blocked", k.blocked);
      if (k.missing.length() > 0) return refusedConfirm("Confirm first", null, k.missing);
      if (!background) g.status = "combined";
    }
    if (background) {
      Job j = enqueue(g, k.chats, body.optInt("folderId", 0), key, "");
      synchronized (this) {
        return new JSONObject().put("job", jobJson(j)).put("view", new JSONObject(view())).toString();
      }
    }
    List<SusModel.ChatInfo> chats = k.chats;
    // The new chat with a digest of each, in the folder it was combined from (and every folder holding all of them).
    // In the server's words (chat-merge.js buildDigestContext); the server's digest is written by its model, the demo's is
    // the chat's last answer.
    List<Long> sourceIds = new ArrayList<>();
    for (SusModel.ChatInfo c : chats) sourceIds.add(c.id);
    long now = System.currentTimeMillis() / 1000L;
    SusModel.ChatInfo made = fb.addCombinedChat(g.title, digest(chats), sourceIds, null);
    Done d;
    synchronized (this) {
      d = new Done(nextCombine++, g.id, made.id, g.title, now);
      d.archived.addAll(sourceIds);
      combines.add(d);
    }
    for (long c : sourceIds) fb.setArchived(c, true);
    d.folders.addAll(file(made.id, sourceIds, body.optInt("folderId", 0)));
    fb.folders().emitNow();
    fb.emitTidy(view());
    JSONObject chat = ChatStore.chatJson(fb.serverChatOf(made.id));
    return new JSONObject().put("combine", combineJson(d)).put("chat", chat).toString();
  }

  /** The digest as the first message: a part per chat, its last answer and a link to it. */
  private String digest (List<SusModel.ChatInfo> chats) {
    StringBuilder digest = new StringBuilder("I combined " + chats.size() + " chats into this one. The originals are archived and linked below.\n");
    for (SusModel.ChatInfo c : chats) digest.append("\n**[").append(c.title).append("](suslik://chat/").append(c.id).append(")**\n").append(lastAnswer(c.id)).append('\n');
    digest.append("\nCarry on here.");
    return digest.toString().trim();
  }

  /** The first message while the digests are written: the owner's own questions, with links (the gateway's plain digest). */
  private String plainDigest (List<SusModel.ChatInfo> chats) {
    StringBuilder b = new StringBuilder("Combining " + chats.size() + " chats into this one; their summaries follow in a moment.\n");
    for (SusModel.ChatInfo c : chats) {
      List<SusModel.MessageInfo> list = fb.messagesOf(c.id);
      String asked = "";
      if (list != null) for (SusModel.MessageInfo m : list) if (!m.fromBot && m.text != null) { asked = m.text; break; }
      b.append("\n**[").append(c.title).append("](suslik://chat/").append(c.id).append(")**\n").append(asked).append('\n');
    }
    return b.toString().trim();
  }

  /** The new chat goes into [folderId] and every folder holding all of [sources]; the folders it went into. */
  private List<Integer> file (long chatId, List<Long> sources, int folderId) {
    List<Integer> out = new ArrayList<>();
    for (Map.Entry<Integer, Set<Long>> f : fb.folders().membership().entrySet()) {
      if (f.getKey() == folderId || f.getValue().containsAll(sources)) {
        fb.folders().addChat(f.getKey(), chatId, false);
        out.add(f.getKey());
      }
    }
    return out;
  }

  private static SusException refusedConfirm (String error, String text, JSONArray confirm) {
    SusException e = new SusException(409, error);
    try {
      JSONObject body = new JSONObject().put("error", error).put("title", "Before combining");
      if (text != null) body.put("text", text);
      e.body = body.put("confirm", confirm).toString();
    } catch (JSONException ignored) { }
    return e;
  }

  /**
   * A job for one checked group, as the gateway's enqueue: its new chat made and listed now ("summarising…"), in the
   * folders; the rest runs one job at a time.
   */
  private Job enqueue (Group g, List<SusModel.ChatInfo> chats, int folderId, String clientKey, String batch) throws JSONException {
    long now = System.currentTimeMillis() / 1000L;
    List<Long> sourceIds = new ArrayList<>();
    for (SusModel.ChatInfo c : chats) sourceIds.add(c.id);
    Job j;
    synchronized (this) {
      // A failed try of this group gives way to the new one.
      for (Job x : jobs) if (x.groupId == g.id && "failed".equals(x.state)) x.hidden = true;
      j = new Job(nextJob++, g.id, g.title, folderId, clientKey, batch, now);
      j.chatIds.addAll(sourceIds);
      JSONObject snap = groupJson(g, now);
      j.snapshot = snap != null ? snap.toString() : new JSONObject().put("id", g.id).put("title", g.title).toString();
      jobs.add(j);
    }
    makeChat(j, chats);
    pump();
    return j;
  }

  private void makeChat (Job j, List<SusModel.ChatInfo> chats) {
    SusModel.ChatInfo made = fb.addCombinedChat(j.title, plainDigest(chats), j.chatIds, new Tidy.Combining(j.id, "summarising", "summarising…"));
    synchronized (this) {
      j.chatId = made.id;
    }
    file(made.id, j.chatIds, j.folderId);
    fb.folders().emitNow();
    fb.emitTidy(view());
  }

  /** The next queued job, when none runs (the gateway runs one at a time). */
  private void pump () {
    Job next = null;
    synchronized (this) {
      for (Job j : jobs) if ("running".equals(j.state) || (j.scheduled && "queued".equals(j.state) && !j.hidden)) return;
      for (Job j : jobs) if ("queued".equals(j.state) && !j.scheduled && !j.hidden) { next = j; break; }
      if (next == null) return;
      next.scheduled = true;
    }
    Job job = next;
    fb.schedule(() -> run(job), queuedMs);
  }

  private void run (Job j) {
    boolean held;
    synchronized (this) {
      if (gone(j) || !"queued".equals(j.state)) return;
      j.state = "running";
      j.step = "summarising";
      j.updatedAt = System.currentTimeMillis() / 1000L;
      held = hold;
    }
    fb.emitTidy(view());
    if (!held) fb.schedule(() -> finish(j), summarisingMs);
  }

  private void finish (Job j) {
    boolean fail;
    synchronized (this) {
      if (gone(j) || !"running".equals(j.state)) return;
      fail = j.groupId == CABIN && !failedOnce;
      if (fail) {
        failedOnce = true;
        j.state = "failed";
        j.error = FAILURE;
      } else {
        j.step = "archiving";
      }
      j.updatedAt = System.currentTimeMillis() / 1000L;
    }
    if (fail) {
      // Everything put back: the new chat goes (he wrote nothing there).
      long made = j.chatId;
      synchronized (this) {
        j.chatId = 0;
      }
      fb.removeChat(made);
      fb.folders().emitNow();
      fb.emitTidy(view());
      pump();
      return;
    }
    fb.setCombining(j.chatId, new Tidy.Combining(j.id, "finishing", "finishing…"));
    fb.emitTidy(view());
    fb.schedule(() -> complete(j), finishingMs);
  }

  /** A job the demo's reset dropped, or one hidden meanwhile: its timers do nothing more. */
  private synchronized boolean gone (Job j) {
    return j.hidden || !jobs.contains(j);
  }

  private void complete (Job j) {
    if (gone(j)) return;
    List<SusModel.ChatInfo> chats = new ArrayList<>();
    for (long id : j.chatIds) {
      SusModel.ChatInfo c = fb.serverChatOf(id);
      if (c != null) chats.add(c);
    }
    fb.replaceFirstMessage(j.chatId, digest(chats));
    for (long id : j.chatIds) fb.setArchived(id, true);
    fb.setCombining(j.chatId, null);
    synchronized (this) {
      long now = System.currentTimeMillis() / 1000L;
      Done d = new Done(nextCombine++, j.groupId, j.chatId, j.title, now);
      d.archived.addAll(j.chatIds);
      d.folders.add(j.folderId);
      combines.add(d);
      j.combineId = d.id;
      j.state = "done";
      j.step = "done";
      j.updatedAt = now;
      Group g = find(j.groupId);
      if (g != null) g.status = "combined";
    }
    fb.folders().emitNow();
    fb.emitTidy(view());
    pump();
  }

  /**
   * Combine all, as the gateway's combineAll: every group with its ticks checked together first. Held-back chats
   * anywhere refuse the lot; everything still to confirm comes back as ONE list; groups decided meanwhile are skipped.
   */
  private Object combineAll (JSONObject body) throws JSONException {
    JSONArray asked = body.optJSONArray("groups");
    if (asked == null || asked.length() == 0) return new SusException(400, "Nothing to combine");
    String key = body.optString("clientKey", "");
    java.util.Set<String> ok = agreed(body);
    List<Object[]> checks = new ArrayList<>();
    List<Job> already = new ArrayList<>();
    JSONArray skipped = new JSONArray(), blocked = new JSONArray(), missing = new JSONArray();
    String firstBlocked = null;
    java.util.Set<Long> asking = new java.util.LinkedHashSet<>();
    synchronized (this) {
      if (!key.isEmpty()) {
        JSONArray prior = new JSONArray();
        for (Job j : jobs) if (key.equals(j.batch)) prior.put(jobJson(j));
        if (prior.length() > 0) return new JSONObject().put("jobs", prior).put("skipped", new JSONArray()).put("view", new JSONObject(view())).toString();
      }
      for (int i = 0; i < asked.length(); i++) {
        JSONObject a = asked.optJSONObject(i);
        if (a == null) continue;
        Group g = find(a.optLong("id"));
        if (g == null) { skipped.put(new JSONObject().put("groupId", a.optLong("id")).put("error", "Suggestion not found")); continue; }
        Job running = activeJob(g.id);
        if (running != null) { already.add(running); continue; }
        Check k = check(g, a.optJSONArray("chatIds"), ok);
        if (k.error != null) {
          if (k.error.code >= 500) return k.error;
          skipped.put(new JSONObject().put("groupId", g.id).put("error", k.error.getMessage()));
          continue;
        }
        for (int x = 0; x < k.blocked.length(); x++) blocked.put(k.blocked.get(x));
        if (firstBlocked == null) firstBlocked = k.firstBlocked;
        for (int x = 0; x < k.missing.length(); x++) {
          missing.put(k.missing.get(x));
          asking.add(k.missing.getJSONObject(x).getLong("chatId"));
        }
        checks.add(new Object[] {g, k});
      }
    }
    if (blocked.length() > 0) return refused(409, firstBlocked, "blocked", blocked);
    if (missing.length() > 0) {
      return refusedConfirm("Confirm first", (asking.size() == 1 ? "1 chat needs" : asking.size() + " chats need") + " your OK before "
        + (checks.size() == 1 ? "1 group is" : checks.size() + " groups are") + " combined:", missing);
    }
    if (checks.isEmpty() && already.isEmpty()) {
      SusException e = refused(409, skipped.length() > 0 ? skipped.getJSONObject(0).optString("error", "Nothing to combine") : "Nothing to combine", "skipped", skipped);
      return e;
    }
    JSONArray out = new JSONArray();
    List<Job> made = new ArrayList<>(already);
    int i = 0;
    for (Object[] c : checks) {
      made.add(enqueue((Group) c[0], ((Check) c[1]).chats, body.optInt("folderId", 0), key.isEmpty() ? "" : key + ":" + i, key));
      i++;
    }
    synchronized (this) {
      for (Job j : made) out.put(jobJson(j));
      return new JSONObject().put("jobs", out).put("skipped", skipped).put("view", new JSONObject(view())).toString();
    }
  }

  private Object jobAnswer (long id) throws JSONException {
    synchronized (this) {
      Job j = job(id);
      if (j == null) return new SusException(404, "No such job");
      return new JSONObject().put("job", jobJson(j)).toString();
    }
  }

  /** A failed job again from the start: its new chat made again, queued. */
  private Object retry (long id) throws JSONException {
    List<SusModel.ChatInfo> chats = new ArrayList<>();
    Job j;
    synchronized (this) {
      j = job(id);
      if (j == null || j.hidden) return new SusException(404, "Nothing to retry");
      if (!"failed".equals(j.state)) return new JSONObject().put("job", jobJson(j)).put("view", new JSONObject(view())).toString();
      Group g = find(j.groupId);
      if (g == null || !"pending".equals(g.status)) return refused(409, "This suggestion was turned down", null, null);
      for (long c : j.chatIds) {
        SusModel.ChatInfo info = fb.serverChatOf(c);
        if (info != null && !info.archived) chats.add(info);
      }
      if (chats.size() < 2) return refused(409, "These chats can’t be combined now", null, null);
      j.state = "queued";
      j.step = "queued";
      j.error = "";
      j.scheduled = false;
      j.updatedAt = System.currentTimeMillis() / 1000L;
    }
    makeChat(j, chats);
    pump();
    synchronized (this) {
      return new JSONObject().put("job", jobJson(j)).put("view", new JSONObject(view())).toString();
    }
  }

  private Object dismissJob (long id) {
    synchronized (this) {
      Job j = job(id);
      if (j == null) return new SusException(404, "Nothing here");
      if (j.active()) return refused(409, "Still combining", null, null);
      j.hidden = true;
    }
    String v = view();
    fb.emitTidy(v);
    return v;
  }

  private Object undo (long id, boolean keepNew) {
    Done d = null;
    synchronized (this) {
      for (Done x : combines) if (x.id == id) d = x;
      if (d == null) return new SusException(404, "Nothing to undo");
      if (d.undone) return view();
      d.undone = true;
      for (Job j : jobs) if (j.combineId == d.id) j.hidden = true;
      Group g = find(d.groupId);
      if (g != null && "combined".equals(g.status)) g.status = "pending";
    }
    for (long c : d.archived) fb.setArchived(c, false);
    if (!keepNew) fb.removeChat(d.chatId);
    fb.folders().emitNow();
    String v = view();
    fb.emitTidy(v);
    return v;
  }

  private Object hint (long chatId, boolean cont) throws JSONException {
    SusModel.ChatInfo chat = fb.serverChatOf(chatId);
    if (chat == null) return new SusException(404, "Chat not found");
    Tidy.Hint h = chat.continueHint;
    if (h == null) return new SusException(404, "No hint here");
    if (!cont) {
      SusModel.ChatInfo now = fb.setHint(chatId, null);
      return ChatStore.chatJson(now).toString();
    }
    SusModel.ChatInfo target = fb.serverChatOf(h.chatId);
    if (target == null) return new SusException(404, "That chat is gone");
    fb.moveOwnMessages(chatId, h.chatId);
    fb.setHint(chatId, null);
    fb.setArchived(chatId, true);
    return new JSONObject().put("chat", ChatStore.chatJson(fb.serverChatOf(h.chatId))).toString();
  }

  /** The chat's last answer, at most 140 characters: what the demo's digest says of it. */
  private String lastAnswer (long chatId) {
    List<SusModel.MessageInfo> list = fb.messagesOf(chatId);
    if (list == null) return "";
    for (int i = list.size() - 1; i >= 0; i--) {
      SusModel.MessageInfo m = list.get(i);
      if (m.fromBot && m.text != null && !m.text.isEmpty()) return m.text.length() > 140 ? m.text.substring(0, 139).trim() + "…" : m.text;
    }
    return "";
  }
}
