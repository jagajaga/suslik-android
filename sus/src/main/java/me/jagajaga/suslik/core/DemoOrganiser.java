/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The demo server's chat organiser (gateway GET /api/v1/organiser, core/SusOrganiser): after demo-reset, a preview of
 * four demo chats he has not needed, each with its reason. Approve answers at once, as the gateway (202): the preview
 * gives way to "Archiving 4 chats…" and the chats are archived one by one in the background (minus the unticked ones,
 * which become Keep visible), then the note. demo-hold keeps the archiving under way after its first chat (the
 * captures of the line); Undo brings a run or one chat back; Keep visible turns on and off. Sends the "organiser" event on
 * every change, as the gateway. Invented data only.
 */
final class DemoOrganiser {
  /** The preview's chats and why, as the gateway's review words them; how long ago he last opened each (days). */
  private static final Object[][] PICKS = {
    {"Golvik weather", "Weather for a trip · Trip is over", 33},
    {"Was the Acme fee taken twice?", "Acme fee question · Answered; nothing open", 41},
    {"Acme invoice #2291", "Invoice #2291 · Paid; nothing open", 47},
    {"Reading demo", "A long read · Read once, never reopened", 58},
  };

  /**
   * "Tidy chats now" at his level (feature chats.tidy_now), riskiest first as the gateway sorts them: a reference chat,
   * then the most recently used. Title, reason, code, reference, days since he last opened it.
   */
  private static final Object[][] TIDY = {
    {"Packing list for the cabin", "A list you came back to; nothing new in it", "quiet", true, 21},
    {"Cabin booking for the weekend", "Booking confirmed; nothing open", "oneOff", false, 24},
    {"Golvik weather", "Weather for a trip · Trip is over", "faded", false, 33},
    {"Was the Acme fee taken twice?", "Acme fee question · Answered; nothing open", "oneOff", false, 41},
    {"Acme invoice #2291", "Invoice #2291 · Paid; nothing open", "oneOff", false, 47},
    {"Reading demo", "A long read · Read once, never reopened", "quiet", false, 58},
  };

  /** The levels as the gateway words them (archive-rules.js LEVEL_TEXT). */
  static final String[][] LEVELS = {
    {"gentle", "Gentle", "Only chats that are clearly done; Suslik asks the model about the rest"},
    {"normal", "Normal", "Also feeds after a week unopened and chats that went quiet for their rhythm"},
    {"aggressive", "Aggressive", "Keeps only what you used in the last 7 days, pinned, kept, or waiting for you"},
  };

  /** One daily run: the chats it archived, in order. */
  private static final class Run {
    final long id, at;
    final List<Long> chats = new ArrayList<>();

    Run (long id, long at) {
      this.id = id;
      this.at = at;
    }
  }

  private final FakeBackend fb;
  private boolean enabled = true, approved;
  /** The preview is a Tidy he asked for; codes and reference marks of its chats. */
  private boolean manual;
  private final Map<Long, String> codes = new LinkedHashMap<>();
  private final Set<Long> references = new LinkedHashSet<>();
  private String level = "gentle";
  /** demo-tidy-empty: the next Tidy finds nothing. */
  private boolean lean;
  /** demo-folders: the preview has a folder part too (captures and tests); tidied: the run that tidied them. */
  private boolean folders;
  private long foldersRun;
  /** The folder part as the gateway words it: title, emoji, chats, yours, its title now, the folders merged into it. */
  private static final Object[][] FOLDERS = {
    {"Travel", "\uD83E\uDDF3", 24, false, "Trips", new String[] {"Golvik", "Flights and hotels"}},
    {"Suppliers", "\uD83D\uDCE6", 11, false, "", new String[] {"Invoices"}},
    {"Cabin", "\uD83C\uDFE1", 9, true, "", new String[0]},
    {"Work", "\uD83D\uDCBC", 17, false, "", new String[] {"Meetings", "Follow-ups", "Quarterly planning"}},
  };
  /** The preview's chats (chatId → reason), empty once approved. */
  private final Map<Long, String> preview = new LinkedHashMap<>();
  private final Map<Long, Long> lastOpened = new LinkedHashMap<>();
  /** Archived by the organiser: chatId → reason (the Archive's rows show it). */
  private final Map<Long, String> reasons = new LinkedHashMap<>();
  private final Set<Long> keep = new LinkedHashSet<>();
  private Run last;
  private long nextRun = 1;
  /**
   * As the gateway (src/organiser.js held): the chats it is putting away, in the preview or archived by it. The demo's
   * folder suggestions leave these out, so a chat is never offered for archiving and for a folder at once. A snapshot,
   * so DemoFolders reads it without this lock.
   */
  private volatile Set<Long> held = new LinkedHashSet<>();
  private int archivedToday;
  /** Approved and being archived (gateway view.archiving): the chats still to archive; null when none. */
  private List<Long> left;
  private int jobCount, jobDone;
  private Run jobRun;
  /** demo-hold: the archiving stops after its first chat and stays "Archiving…" until the next reset. */
  private boolean hold;
  /**
   * demo-fail: the archiving stops after its first chat on a failure, as the gateway's job does (the rest stay in the
   * list, the pill says why with Try again); null when it does not, the reason once it has stopped.
   */
  private boolean failAfterFirst;
  private String failed;
  /** Bumped by reset: a background archiving of an earlier demo stops. */
  private int generation;
  /** Between two chats of the background archiving. */
  static final long STEP_MS = 400;

  DemoOrganiser (FakeBackend fb) {
    this.fb = fb;
    // No preview until a demo page asks (demo-reset): the folder suggestions' pill, which the captures tap, stays
    // the chat list's pill at the demo's start.
  }

  private void seed () {
    preview.clear();
    codes.clear();
    references.clear();
    manual = false;
    folders = false;
    foldersRun = 0;
    long now = System.currentTimeMillis() / 1000L;
    for (Object[] p : PICKS) {
      long id = fb.chatIdByTitle((String) p[0]);
      if (id == 0 || keep.contains(id)) continue;
      preview.put(id, (String) p[1]);
      lastOpened.put(id, now - (Integer) p[2] * 86400L);
    }
  }

  synchronized String view () {
    try {
      JSONObject o = new JSONObject().put("enabled", enabled).put("approved", approved);
      if (preview.isEmpty() && !folders) {
        o.put("preview", JSONObject.NULL);
      } else {
        JSONArray items = new JSONArray();
        for (Map.Entry<Long, String> e : preview.entrySet()) {
          String code = codes.containsKey(e.getKey()) ? codes.get(e.getKey()) : "";
          items.put(new JSONObject().put("chatId", e.getKey()).put("title", fb.chatTitle(e.getKey())).put("reason", e.getValue())
            .put("kind", "archive").put("code", code).put("reference", references.contains(e.getKey()))
            .put("lastOpened", lastOpened.containsKey(e.getKey()) ? lastOpened.get(e.getKey()) : 0L));
        }
        int n = preview.size();
        String title = n == 0 ? "Tidy your folders?" : "Archive " + n + (n == 1 ? " chat?" : " chats?");
        o.put("preview", new JSONObject().put("count", n).put("items", items).put("manual", manual).put("title", title)
          .put("folders", folders ? folderPart() : JSONObject.NULL)
          .put("text", n == 0 ? "Suslik can tidy your folders: " + FOLDERS_TEXT : manual ? title : "Suslik can archive " + n + (n == 1 ? " chat" : " chats") + " you haven't needed"));
      }
      o.put("level", level);
      JSONArray levels = new JSONArray();
      for (String[] l : LEVELS) levels.put(new JSONObject().put("id", l[0]).put("title", l[1]).put("detail", l[2]));
      o.put("levels", levels);
      long undoRun = jobRun != null ? jobRun.id : 0L;
      o.put("undoRun", undoRun > 0 ? (Object) undoRun : JSONObject.NULL);
      if (left != null) {
        int archived = jobRun.chats.size();
        o.put("archiving", new JSONObject().put("count", jobCount).put("done", jobDone).put("archived", archived)
          .put("failed", failed != null).put("reason", failed != null ? failed : "")
          .put("text", failed != null ? "Archived " + archived + " of " + jobCount + " chats: " + failed : SusOrganiser.archivingText(jobCount)));
      } else {
        o.put("archiving", JSONObject.NULL);
      }
      if (left == null && last != null && last.chats.isEmpty() && last.id == foldersRun) {
        o.put("note", new JSONObject().put("run", last.id).put("at", last.at).put("count", 0).put("kind", "folders").put("text", FOLDERS_DONE)
          .put("detail", "Each chat is in one folder now."));
      } else if (left == null && last != null && !last.chats.isEmpty()) {
        o.put("note", new JSONObject().put("run", last.id).put("at", last.at).put("count", last.chats.size()).put("kind", "archived")
          .put("text", noteText(last) + (last.id == foldersRun ? "; " + FOLDERS_DONE : "")).put("detail", "They're in Archive, each with the reason."));
      } else {
        o.put("note", JSONObject.NULL);
      }
      o.put("today", new JSONObject().put("archived", archivedToday).put("filed", 0).put("suggests", 0));
      JSONObject rs = new JSONObject();
      for (Map.Entry<Long, String> e : reasons.entrySet()) rs.put(String.valueOf(e.getKey()), e.getValue());
      o.put("reasons", rs);
      JSONArray kv = new JSONArray();
      for (long id : keep) kv.put(id);
      o.put("keepVisible", kv);
      return o.toString();
    } catch (Exception e) {
      return "{\"enabled\":false}";
    }
  }

  private static final String FOLDERS_TEXT = "10 folders become 4", FOLDERS_DONE = "10 folders are now 4";

  private static JSONObject folderPart () throws Exception {
    JSONArray rows = new JSONArray();
    for (int i = 0; i < FOLDERS.length; i++) {
      Object[] f = FOLDERS[i];
      JSONArray from = new JSONArray();
      for (String t : (String[]) f[5]) from.put(new JSONObject().put("title", t).put("emoji", ""));
      rows.put(new JSONObject().put("id", i + 1).put("title", f[0]).put("emoji", f[1]).put("chats", f[2]).put("yours", f[3]).put("was", f[4]).put("from", from));
    }
    return new JSONObject().put("before", 10).put("after", 4).put("moved", 41).put("closed", 2).put("text", FOLDERS_TEXT)
      .put("detail", "Each chat goes in one folder, its best one; chats you filed stay. 2 open folder questions close.").put("rows", rows);
  }

  /** "Archived Golvik weather, Acme invoice #2291 + 2", as the gateway words it. */
  private String noteText (Run r) {
    StringBuilder b = new StringBuilder("Archived ");
    int shown = Math.min(2, r.chats.size());
    for (int i = 0; i < shown; i++) {
      if (i > 0) b.append(", ");
      b.append(fb.chatTitle(r.chats.get(i)));
    }
    if (r.chats.size() > shown) b.append(" + ").append(r.chats.size() - shown);
    return b.toString();
  }

  private static final Pattern KEEP = Pattern.compile("^" + Pattern.quote(SusOrganiser.PATH) + "/keep/(-?\\d+)$");

  /** The answer for an organiser API call, or null when the path is not one ("" is a 404). */
  synchronized String route (String method, String path, String json) {
    if (path == null || !path.startsWith(SusOrganiser.PATH)) return null;
    try {
      JSONObject body = json != null && !json.isEmpty() ? new JSONObject(json) : new JSONObject();
      if ("GET".equals(method) && path.equals(SusOrganiser.PATH)) return view();
      if ("POST".equals(method) && path.equals(SusOrganiser.APPROVE)) return approve(body.optJSONArray("exclude"), body.has("folders") ? body.getBoolean("folders") : null);
      if ("POST".equals(method) && path.equals(SusOrganiser.UNDO)) return undo(body);
      if ("POST".equals(method) && path.equals(SusOrganiser.TIDY)) return tidy();
      if ("PUT".equals(method) && path.equals(SusOrganiser.LEVEL)) {
        String l = body.optString("level", "");
        for (String[] known : LEVELS) {
          if (known[0].equals(l)) {
            level = l;
            return changed();
          }
        }
        return "400";
      }
      if ("POST".equals(method) && path.equals(SusOrganiser.PATH + "/demo-reset")) return reset();
      if ("POST".equals(method) && path.startsWith(SusOrganiser.PATH + "/demo-folders")) {
        folders = true;
        if (path.endsWith("-only")) preview.clear();
        return changed();
      }
      if ("POST".equals(method) && path.equals(SusOrganiser.PATH + "/demo-lean")) {
        lean = true;
        return view();
      }
      if ("POST".equals(method) && path.equals(SusOrganiser.PATH + "/demo-fail")) {
        failAfterFirst = true;
        return view();
      }
      if ("POST".equals(method) && path.equals(SusOrganiser.PATH + "/demo-hold")) {
        hold = true;
        return view();
      }
      Matcher m = KEEP.matcher(path);
      if (m.matches()) {
        long id = Long.parseLong(m.group(1));
        if (!fb.hasChat(id)) return "";
        if ("PUT".equals(method)) {
          keep.add(id);
          preview.remove(id);
        } else if ("DELETE".equals(method)) {
          keep.remove(id);
        } else {
          return null;
        }
        return changed();
      }
    } catch (Exception e) {
      return "";
    }
    return null;
  }

  private String approve (JSONArray exclude, Boolean tidyFolders) throws Exception {
    if (left != null && failed != null) { // Try again: the job carries on with the chats still to archive
      failed = null;
      failAfterFirst = false;
      final int gen = generation;
      Thread t = new Thread(() -> archiveInBackground(gen), "demo-organiser");
      t.setDaemon(true);
      t.start();
      return changed();
    }
    if (left != null) return view(); // pressed again while it runs: nothing new
    if (preview.isEmpty() && !folders) return view();
    Set<Long> out = new LinkedHashSet<>();
    if (exclude != null) for (int i = 0; i < exclude.length(); i++) out.add(exclude.getLong(i));
    approved = true;
    left = new ArrayList<>();
    for (long id : preview.keySet()) {
      if (out.contains(id)) keep.add(id);
      else left.add(id);
    }
    pending.clear();
    pending.putAll(preview);
    preview.clear();
    jobCount = left.size();
    jobDone = 0;
    jobRun = new Run(nextRun++, System.currentTimeMillis() / 1000L);
    if (tidyFolders != null) { // not said (an app that does not show them): they stay offered
      if (tidyFolders && folders) foldersRun = jobRun.id;
      folders = false;
    }
    if (left.isEmpty()) { // only the folders: done at once
      left = null;
      if (foldersRun == jobRun.id) last = jobRun;
      return changed();
    }
    final int gen = generation;
    Thread t = new Thread(() -> archiveInBackground(gen), "demo-organiser");
    t.setDaemon(true);
    t.start();
    return changed();
  }

  /** The reasons of the approved chats until each is archived. */
  private final Map<Long, String> pending = new LinkedHashMap<>();

  /** One chat every STEP_MS, each leaving the list as it goes; the note when all are done. */
  private void archiveInBackground (int gen) {
    for (;;) {
      try {
        Thread.sleep(STEP_MS);
      } catch (InterruptedException e) {
        return;
      }
      synchronized (this) {
        if (gen != generation || left == null) return;
        if (hold && jobDone >= 1) return;
        if (failAfterFirst && jobDone >= 1 && !left.isEmpty()) {
          failed = "the server is busy right now";
          changed();
          return;
        }
        if (left.isEmpty()) {
          left = null;
          if (!jobRun.chats.isEmpty()) {
            last = jobRun;
            archivedToday += jobRun.chats.size();
          }
          changed();
          return;
        }
        long id = left.remove(0);
        fb.setArchived(id, true);
        reasons.put(id, pending.remove(id));
        jobRun.chats.add(id);
        jobDone++;
        changed();
      }
    }
  }

  /** "Tidy chats now": a fresh preview of the TIDY chats (none after demo-lean), nothing archived before approve. */
  private String tidy () {
    if (left != null) return view(); // his last approval still runs: the gateway previews nothing new meanwhile
    preview.clear();
    codes.clear();
    references.clear();
    manual = true;
    long now = System.currentTimeMillis() / 1000L;
    if (!lean) for (Object[] t : TIDY) {
      long id = fb.chatIdByTitle((String) t[0]);
      if (id == 0 || keep.contains(id) || reasons.containsKey(id)) continue;
      preview.put(id, (String) t[1]);
      codes.put(id, (String) t[2]);
      if ((Boolean) t[3]) references.add(id);
      lastOpened.put(id, now - (Integer) t[4] * 86400L);
    }
    return changed();
  }

  private String undo (JSONObject body) {
    long run = body.optBoolean("job", false) ? (jobRun != null ? jobRun.id : 0) : body.optLong("run", 0);
    if (run > 0 && run == foldersRun) foldersRun = 0; // the folders as they were
    if (body.optBoolean("job", false)) {
      // His last approval's run: stopped when it still archives, its chats back; never another run.
      if (jobRun == null) return "";
      left = null;
      failed = null;
      for (long id : jobRun.chats) back(id);
      jobRun.chats.clear();
      if (last != null && last.id == jobRun.id) last = null;
      return changed();
    }
    if (body.has("run")) {
      if (last == null || last.id != body.optLong("run")) return "";
      for (long id : last.chats) back(id);
      last = null;
    } else if (body.has("chatId")) {
      long id = body.optLong("chatId");
      if (!reasons.containsKey(id)) return "";
      back(id);
      if (last != null) {
        last.chats.remove(id);
        if (last.chats.isEmpty()) last = null;
      }
    } else if (!body.has("filed")) {
      return "";
    }
    return changed();
  }

  /** A chat out of the archive. */
  private void back (long id) {
    fb.setArchived(id, false);
    reasons.remove(id);
    archivedToday = Math.max(0, archivedToday - 1);
  }

  /** The demo's start: what the organiser archived comes back, nothing kept, the preview again. */
  private String reset () {
    for (long id : new ArrayList<>(reasons.keySet())) fb.setArchived(id, false);
    reasons.clear();
    keep.clear();
    last = null;
    approved = false;
    archivedToday = 0;
    left = null;
    pending.clear();
    hold = false;
    failAfterFirst = false;
    failed = null;
    lean = false;
    level = "gentle";
    jobRun = null;
    generation++;
    seed();
    return changed();
  }

  /** The chats it is putting away now (see held). */
  Set<Long> held () {
    return held;
  }

  private String changed () {
    Set<Long> now = new LinkedHashSet<>(preview.keySet());
    if (left != null) now.addAll(left);
    now.addAll(reasons.keySet());
    held = now;
    String v = view();
    fb.emitOrganiser(v);
    // What it holds back changed, and with it the folder suggestions shown (as the gateway).
    fb.folders().emitNow();
    return v;
  }
}
