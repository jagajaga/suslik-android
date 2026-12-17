/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The chat organiser (gateway GET /api/v1/organiser and its "organiser" live event): once a day the server picks chats
 * he has not needed for a while and offers to archive them (the preview); once he approves, it archives such chats by
 * itself and says what it did (the note, with Undo). Archived chats keep the one-line reason; Keep visible chats are
 * never archived. Pure (JVM-tested): the view, the request bodies and the words the chat list and review screen show.
 */
public final class SusOrganiser {
  private SusOrganiser () { }

  public static final String PATH = "/api/v1/organiser";
  public static final String APPROVE = PATH + "/approve";
  public static final String UNDO = PATH + "/undo";
  /** POST: "Tidy chats now", a fresh preview at his level (feature chats.tidy_now). */
  public static final String TIDY = PATH + "/tidy";
  /** PUT {level}: Settings ▸ Chats ▸ Auto-archive (feature chats.auto_archive_level). */
  public static final String LEVEL = PATH + "/level";

  /** PUT turns Keep visible on for the chat, DELETE turns it off. */
  public static String keepPath (long chatId) {
    return PATH + "/keep/" + chatId;
  }

  /** One chat the preview offers to archive. */
  public static final class Item {
    public final long chatId;
    /** code: the reason's kind (feed, muted, oneOff, faded, quiet, series, model; "" from an older server). */
    public final String title, reason, kind, code;
    /** Unix seconds; 0 when the server does not know. */
    public final long lastOpened;
    /** A chat he keeps to look things up (only a Tidy offers one): the row says "Reference". */
    public final boolean reference;

    public Item (long chatId, String title, String reason, String kind, long lastOpened) {
      this(chatId, title, reason, kind, "", false, lastOpened);
    }

    public Item (long chatId, String title, String reason, String kind, String code, boolean reference, long lastOpened) {
      this.chatId = chatId;
      this.title = title;
      this.reason = reason;
      this.kind = kind;
      this.code = code;
      this.reference = reference;
      this.lastOpened = lastOpened;
    }
  }

  /** A folder as it would be after the preview's folder part. */
  public static final class Folder {
    public final long id;
    /** was: its title now when that changes, "" when not. */
    public final String title, emoji, was;
    public final int chats;
    /** One he made or named: never merged, renamed or deleted. */
    public final boolean yours;
    /** The folders merged into it ("🧳 Trips"). */
    public final List<String> from;

    public Folder (long id, String title, String emoji, String was, int chats, boolean yours, List<String> from) {
      this.id = id;
      this.title = title;
      this.emoji = emoji;
      this.was = was;
      this.chats = chats;
      this.yours = yours;
      this.from = from;
    }

    /** "🧳 Travel". */
    public String name () {
      return emoji.isEmpty() ? title : emoji + " " + title;
    }

    /** The row's second line: "24 chats · was Trips · with Flights, Hotels"; "9 chats · yours, stays as it is". */
    public String line () {
      StringBuilder b = new StringBuilder(chats == 1 ? "1 chat" : chats + " chats");
      if (yours) b.append(" · yours, stays as it is");
      if (!was.isEmpty()) b.append(" · was ").append(was);
      if (!from.isEmpty()) b.append(" · with ").append(String.join(", ", from));
      return b.toString();
    }
  }

  /** The preview's folder part: his folders as approving would leave them; only when he says so (approve's folders). */
  public static final class Folders {
    public final int before, after;
    /** text: "19 folders become 8"; detail: what happens to the chats. */
    public final String text, detail;
    /** In the folders' order. */
    public final List<Folder> rows;

    public Folders (int before, int after, String text, String detail, List<Folder> rows) {
      this.before = before;
      this.after = after;
      this.text = text;
      this.detail = detail;
      this.rows = rows;
    }
  }

  public static final class Preview {
    public final int count;
    /** "Suslik can archive 54 chats you haven't needed"; title: "Archive 54 chats?" (the review's title). */
    public final String text, title;
    /** Riskiest first, as the server sends them. */
    public final List<Item> items;
    /** A "Tidy chats now" preview he asked for (not the daily one). */
    public final boolean manual;
    /** What it would do to his folders, or null. */
    public final Folders folders;

    public Preview (int count, String text, List<Item> items) {
      this(count, text, "", false, items);
    }

    public Preview (int count, String text, String title, boolean manual, List<Item> items) {
      this(count, text, title, manual, items, null);
    }

    public Preview (int count, String text, String title, boolean manual, List<Item> items, Folders folders) {
      this.folders = folders;
      this.count = count;
      this.text = text;
      this.title = title;
      this.manual = manual;
      this.items = items;
    }
  }

  /** An auto-archive level as the server words it: gentle, normal, aggressive (Settings ▸ Chats ▸ Auto-archive). */
  public static final class Level {
    public final String id, title, detail;

    public Level (String id, String title, String detail) {
      this.id = id;
      this.title = title;
      this.detail = detail;
    }
  }

  /** What the last daily run did ("Archived Old trip, Tax 2024 + 6"); Undo takes the whole run back. */
  public static final class Note {
    public final long run;
    /** Unix seconds. */
    public final long at;
    public final int count;
    public final String text;
    /** "archived", "folders" (only tidied them) or "filed" (chats it put in a folder); "archived" from an older server. */
    public final String kind;

    public Note (long run, long at, int count, String text) {
      this(run, at, count, text, "archived");
    }

    public Note (long run, long at, int count, String text, String kind) {
      this.kind = kind;
      this.run = run;
      this.at = at;
      this.count = count;
      this.text = text;
    }
  }

  /**
   * His approval being carried out in the background (gateway view.archiving): "Archiving 12 chats…" while it runs; after
   * a failure "Archived 2 of 12 chats: <why>" (failed), and pressing Archive again carries on (Try again).
   */
  public static final class Archiving {
    public final int count, done, archived;
    public final boolean failed;
    public final String reason, text;

    public Archiving (int count, int done, int archived, boolean failed, String reason, String text) {
      this.count = count;
      this.done = done;
      this.archived = archived;
      this.failed = failed;
      this.reason = reason;
      this.text = text;
    }

    /** What the pill's ✕ hides: this line in this state (a later failure, or a new run, shows again). */
    public String key () {
      return (failed ? "failed:" + archived + "/" + count + ":" + reason : "running:" + count);
    }
  }

  public static final class View {
    public final boolean enabled, approved;
    public final Preview preview;
    public final Note note;
    /** Null when nothing is being archived. */
    public final Archiving archiving;
    public final int archivedToday, filedToday, suggestsToday;
    public final Map<Long, String> reasons;
    public final Set<Long> keepVisible;
    /** His auto-archive level ("" from a server without levels) and the levels to choose from (empty then). */
    public final String level;
    public final List<Level> levels;
    /** The run of his last approval (what Undo after a Tidy puts back); 0 when none. */
    public final long undoRun;

    public View (boolean enabled, boolean approved, Preview preview, Note note, int archivedToday, int filedToday, int suggestsToday,
                 Map<Long, String> reasons, Set<Long> keepVisible) {
      this(enabled, approved, preview, note, null, archivedToday, filedToday, suggestsToday, reasons, keepVisible);
    }

    public View (boolean enabled, boolean approved, Preview preview, Note note, Archiving archiving, int archivedToday, int filedToday,
                 int suggestsToday, Map<Long, String> reasons, Set<Long> keepVisible) {
      this(enabled, approved, preview, note, archiving, archivedToday, filedToday, suggestsToday, reasons, keepVisible, "", Collections.emptyList(), 0);
    }

    public View (boolean enabled, boolean approved, Preview preview, Note note, Archiving archiving, int archivedToday, int filedToday,
                 int suggestsToday, Map<Long, String> reasons, Set<Long> keepVisible, String level, List<Level> levels, long undoRun) {
      this.level = level;
      this.levels = levels;
      this.undoRun = undoRun;
      this.enabled = enabled;
      this.approved = approved;
      this.preview = preview;
      this.note = note;
      this.archiving = archiving;
      this.archivedToday = archivedToday;
      this.filedToday = filedToday;
      this.suggestsToday = suggestsToday;
      this.reasons = reasons;
      this.keepVisible = keepVisible;
    }

    /** The archived chat's reason, or null. */
    public String reason (long chatId) {
      String r = reasons.get(chatId);
      return r == null || r.isEmpty() ? null : r;
    }

    public boolean keeps (long chatId) {
      return keepVisible.contains(chatId);
    }

    /** A preview with chats or folders in it, or null. */
    public Preview offer () {
      return enabled && preview != null && (!preview.items.isEmpty() || preview.folders != null) ? preview : null;
    }

    /** The server can tidy now and has levels (an older one has neither): the chat list's ⋮ offers Tidy chats now. */
    public boolean canTidy () {
      return !levels.isEmpty();
    }

    /** His level as the server words it, or null (an older server, or a level it no longer lists). */
    public Level currentLevel () {
      for (Level l : levels) if (l.id.equals(level)) return l;
      return null;
    }
  }

  public static final View EMPTY = new View(false, false, null, null, 0, 0, 0, Collections.emptyMap(), Collections.emptySet());

  /** GET /api/v1/organiser's answer, an approve or undo answer, or the "organiser" event; null when it is not one. */
  public static View parse (String json) {
    try {
      JSONObject o = new JSONObject(json);
      if (!o.has("enabled") && !o.has("preview") && !o.has("reasons")) return null;
      Preview preview = null;
      JSONObject p = o.optJSONObject("preview");
      if (p != null) {
        List<Item> items = new ArrayList<>();
        JSONArray a = p.optJSONArray("items");
        if (a != null) for (int i = 0; i < a.length(); i++) {
          JSONObject it = a.getJSONObject(i);
          long id = it.optLong("chatId", 0);
          if (id == 0) continue;
          items.add(new Item(id, it.optString("title", ""), it.optString("reason", "").trim(), it.optString("kind", ""),
            it.optString("code", ""), it.optBoolean("reference", false), it.optLong("lastOpened", 0)));
        }
        preview = new Preview(p.optInt("count", items.size()), p.optString("text", ""), p.optString("title", "").trim(),
          p.optBoolean("manual", false), items, folders(p.optJSONObject("folders")));
      }
      Note note = null;
      JSONObject n = o.optJSONObject("note");
      if (n != null && n.has("run")) note = new Note(n.optLong("run"), n.optLong("at"), n.optInt("count"), n.optString("text", ""),
        n.optString("kind", "archived"));
      Archiving archiving = null;
      JSONObject g = o.optJSONObject("archiving");
      if (g != null && g.optInt("count", 0) > 0) {
        archiving = new Archiving(g.optInt("count"), g.optInt("done"), g.optInt("archived"), g.optBoolean("failed", false),
          g.optString("reason", "").trim(), g.optString("text", "").trim());
      }
      JSONObject t = o.optJSONObject("today");
      Map<Long, String> reasons = new LinkedHashMap<>();
      JSONObject r = o.optJSONObject("reasons");
      if (r != null) for (java.util.Iterator<String> ks = r.keys(); ks.hasNext(); ) {
        String k = ks.next();
        try {
          reasons.put(Long.parseLong(k), r.optString(k, "").trim());
        } catch (NumberFormatException ignored) { }
      }
      Set<Long> keep = new LinkedHashSet<>();
      JSONArray kv = o.optJSONArray("keepVisible");
      if (kv != null) for (int i = 0; i < kv.length(); i++) keep.add(kv.getLong(i));
      List<Level> levels = new ArrayList<>();
      JSONArray ls = o.optJSONArray("levels");
      if (ls != null) for (int i = 0; i < ls.length(); i++) {
        JSONObject l = ls.optJSONObject(i);
        if (l == null || l.optString("id", "").isEmpty()) continue;
        levels.add(new Level(l.optString("id"), l.optString("title", l.optString("id")), l.optString("detail", "").trim()));
      }
      return new View(o.optBoolean("enabled", false), o.optBoolean("approved", false), preview, note, archiving,
        t != null ? t.optInt("archived") : 0, t != null ? t.optInt("filed") : 0, t != null ? t.optInt("suggests") : 0, reasons, keep,
        o.optString("level", ""), Collections.unmodifiableList(levels), o.optLong("undoRun", 0));
    } catch (Exception e) {
      return null;
    }
  }

  private static Folders folders (JSONObject f) {
    if (f == null) return null;
    List<Folder> rows = new ArrayList<>();
    JSONArray a = f.optJSONArray("rows");
    if (a != null) for (int i = 0; i < a.length(); i++) {
      JSONObject r = a.optJSONObject(i);
      if (r == null || r.optString("title", "").isEmpty()) continue;
      List<String> from = new ArrayList<>();
      JSONArray m = r.optJSONArray("from");
      if (m != null) for (int k = 0; k < m.length(); k++) {
        JSONObject o = m.optJSONObject(k);
        if (o != null && !o.optString("title", "").isEmpty()) from.add(o.optString("title"));
      }
      rows.add(new Folder(r.optLong("id"), r.optString("title"), r.optString("emoji", ""), r.optString("was", ""),
        r.optInt("chats"), r.optBoolean("yours", false), from));
    }
    if (rows.isEmpty()) return null;
    return new Folders(f.optInt("before"), f.optInt("after"), f.optString("text", "").trim(), f.optString("detail", "").trim(), rows);
  }

  // ------------------------------------------------------------------ request bodies

  /** POST approve: the preview minus the chats he unticked (they become Keep visible). */
  public static String approveBody (Collection<Long> exclude) {
    JSONArray a = new JSONArray();
    for (long id : exclude) a.put(id);
    return body("exclude", a);
  }

  /**
   * The same with the folder part: [folders] true tidies them, false leaves them as they are for good, null when the
   * preview had none (nothing is said about them).
   */
  public static String approveBody (Collection<Long> exclude, Boolean folders) {
    if (folders == null) return approveBody(exclude);
    try {
      return new JSONObject(approveBody(exclude)).put("folders", folders.booleanValue()).toString();
    } catch (Exception e) {
      return approveBody(exclude);
    }
  }

  /** POST undo of a whole daily run (the note's Undo). */
  public static String undoRunBody (long run) {
    return body("run", run);
  }

  /** POST undo of his last approval's run (the Undo after Archive; the server stops it if it is still archiving). */
  public static String undoJobBody () {
    return body("job", true);
  }

  /** PUT level: gentle, normal or aggressive. */
  public static String levelBody (String level) {
    return body("level", level);
  }

  /** POST undo of one archived chat. */
  public static String undoChatBody (long chatId) {
    return body("chatId", chatId);
  }

  /** POST undo of one chat the server filed in a folder (its log id). */
  public static String undoFiledBody (long logId) {
    return body("filed", logId);
  }

  private static String body (String key, Object value) {
    try {
      return new JSONObject().put(key, value).toString();
    } catch (Exception e) {
      return "{}";
    }
  }

  /** The preview minus the ticked chats: what approve sends as exclude, in the preview's order. */
  public static List<Long> excluded (Preview p, Set<Long> ticked) {
    List<Long> out = new ArrayList<>();
    if (p != null) for (Item it : p.items) if (!ticked.contains(it.chatId)) out.add(it.chatId);
    return out;
  }

  /** The chats Archive takes away: the preview's, minus the ones he kept ([exclude]), in the preview's order. */
  public static List<Long> archivingIds (Preview p, Collection<Long> exclude) {
    List<Long> out = new ArrayList<>();
    if (p == null) return out;
    Set<Long> kept = new HashSet<>(exclude != null ? exclude : Collections.<Long>emptyList());
    for (Item it : p.items) if (!kept.contains(it.chatId)) out.add(it.chatId);
    return out;
  }

  /** "Archiving 3 chats…", as the gateway words the line while his approval is carried out. */
  public static String archivingText (int n) {
    return n == 1 ? "Archiving 1 chat…" : "Archiving " + n + " chats…";
  }

  /**
   * What the chat list shows the moment he presses Archive, before the server answers: the preview gone and the
   * "Archiving n chats…" line, none for n 0 (only folders: the server's answer brings the note); the server's answer
   * and events then replace it. The rest of [v] stays.
   */
  public static View approving (View v, int n) {
    View b = v != null ? v : EMPTY;
    return new View(b.enabled, true, null, null, n == 0 ? null : new Archiving(n, 0, 0, false, "", archivingText(n)),
      b.archivedToday, b.filedToday, b.suggestsToday, b.reasons, b.keepVisible, b.level, b.levels, b.undoRun);
  }

  // ------------------------------------------------------------------ what the screens say

  /**
   * The pill's words while his approval is carried out, longest first: "Archiving 12 chats…", "Archiving 12…"; after a
   * failure the server's "Archived 2 of 12 chats: <why> · Try again", then "Archived 2 of 12 · Try again".
   */
  public static List<String> archivingLabels (Archiving a) {
    List<String> out = new ArrayList<>();
    if (a.failed) {
      if (!a.text.isEmpty()) out.add(a.text + " · Try again");
      out.add("Archived " + a.archived + " of " + a.count + " · Try again");
    } else {
      out.add(a.text.isEmpty() ? archivingText(a.count) : a.text);
      out.add("Archiving " + a.count + "…");
    }
    return out;
  }

  /**
   * The preview as a key: the chat list's pill, once "Not now" is pressed, stays hidden until this changes (as the
   * folder suggestions' dismiss).
   */
  public static String previewKey (Preview p) {
    if (p == null) return "";
    StringBuilder b = new StringBuilder();
    for (Item it : p.items) b.append(it.chatId).append(',');
    if (p.folders != null) {
      b.append("folders:").append(p.folders.before).append('>');
      for (Folder f : p.folders.rows) b.append(f.id).append(',');
    }
    return b.toString();
  }

  /** How long the note stays on the chat list: the day after the run. */
  public static final long NOTE_SECONDS = 24 * 3600L;

  /** The note to show now, or null: one from the last day. */
  public static Note freshNote (View v, long nowSeconds) {
    Note n = v != null ? v.note : null;
    if (n == null || n.text.isEmpty()) return null;
    return nowSeconds - n.at <= NOTE_SECONDS ? n : null;
  }

  /**
   * The pill's words for the preview, longest first: the next is shown when one is cut (it must fit beside the compose
   * button at 360 dp).
   */
  public static List<String> previewLabels (Preview p) {
    List<String> out = new ArrayList<>();
    int n = p.count > 0 ? p.count : p.items.size();
    if (!p.text.isEmpty()) out.add(p.text);
    if (p.items.isEmpty() && p.folders != null) {
      if (!p.folders.text.isEmpty()) out.add(Character.toUpperCase(p.folders.text.charAt(0)) + p.folders.text.substring(1));
      out.add("Tidy your folders");
      return out;
    }
    out.add(n == 1 ? "Archive 1 unused chat" : "Archive " + n + " unused chats");
    out.add(n == 1 ? "1 chat to archive" : n + " chats to archive");
    return out;
  }

  /** The pill's words after a run, longest first: "Archived Old trip, Tax 2024 + 6 · Undo", then "Archived 8 · Undo". */
  public static List<String> noteLabels (Note n) {
    List<String> out = new ArrayList<>();
    if (!n.text.isEmpty()) out.add(n.text + " · Undo");
    if (n.kind.equals("folders")) {
      out.add("Folders tidied · Undo");
      return out;
    }
    if (n.kind.equals("filed")) {
      out.add((n.count == 1 ? "Filed 1 chat" : "Filed " + n.count + " chats") + " · Undo");
      return out;
    }
    out.add((n.count == 1 ? "Archived 1 chat" : "Archived " + n.count + " chats") + " · Undo");
    out.add("Archived " + n.count + " · Undo");
    return out;
  }

  /** "last opened 3 Nov" ("3 Nov 2025" in an earlier year; empty when unknown), as every day the app shows (When). */
  public static String lastOpened (long unixSeconds, long nowSeconds, When.Style style) {
    if (unixSeconds <= 0) return "";
    // Held together on one line (no-break spaces): a wrapped row never leaves "Oct" at one line's end and "31" below.
    return ("last opened " + When.day(unixSeconds, nowSeconds, style)).replace(' ', NBSP);
  }

  /** The no-break space that holds "last opened Oct 31" on one line. */
  public static final char NBSP = '\u00A0';

  /** The review row's second line: the reason, then when he last opened it. */
  public static String rowLine (Item it, long nowSeconds, When.Style style) {
    String when = lastOpened(it.lastOpened, nowSeconds, style);
    if (it.reason.isEmpty()) return when.isEmpty() ? "" : Character.toUpperCase(when.charAt(0)) + when.substring(1);
    return when.isEmpty() ? it.reason : it.reason + " · " + when;
  }

  /** The review screen's action: "Archive 3 chats" (nothing ticked: "Archive 0 chats", greyed). */
  public static String archiveLabel (int n) {
    return n == 1 ? "Archive 1 chat" : "Archive " + n + " chats";
  }

  // ------------------------------------------------------------------ the review's Keep switches (feature chats.tidy_now)

  /**
   * The review's Keep switches: every chat starts off (archived); a chat he switches on is kept, sent as exclude (the
   * server keeps it visible from then on). The Archive button counts the rest.
   */
  public static final class Keeps {
    private final Set<Long> kept = new LinkedHashSet<>();

    public boolean keeps (long chatId) {
      return kept.contains(chatId);
    }

    /** Flips the chat's switch; true when it is now kept. */
    public boolean toggle (long chatId) {
      if (kept.remove(chatId)) return false;
      kept.add(chatId);
      return true;
    }

    /** Forgets the chats the preview no longer has. */
    public void retain (Preview p) {
      Set<Long> ids = new LinkedHashSet<>();
      if (p != null) for (Item it : p.items) ids.add(it.chatId);
      kept.retainAll(ids);
    }

    /** What approve sends as exclude: the kept chats, in the preview's order. */
    public List<Long> exclude (Preview p) {
      List<Long> out = new ArrayList<>();
      if (p != null) for (Item it : p.items) if (kept.contains(it.chatId)) out.add(it.chatId);
      return out;
    }

    /** How many chats Archive archives: the preview's chats not kept. */
    public int archiving (Preview p) {
      int n = 0;
      if (p != null) for (Item it : p.items) if (!kept.contains(it.chatId)) n++;
      return n;
    }
  }

  /** The review's button: "Archive 5" (every chat kept: "Archive 0", greyed). */
  public static String archiveButton (int n) {
    return "Archive " + n;
  }

  /** The same with the folder part switched on: "Archive 5 and tidy folders", "Tidy folders" when no chat is archived. */
  public static String archiveButton (int n, boolean folders) {
    if (!folders) return archiveButton(n);
    return n == 0 ? "Tidy folders" : archiveButton(n) + " and tidy folders";
  }

  /** The title with the folder part: "Tidy your folders?" when only they change, else as without it. */
  public static String reviewTitle (Preview p, int archiving, boolean folders) {
    if (p != null && p.folders != null && archiving == 0 && (folders || p.items.isEmpty())) return "Tidy your folders?";
    return reviewTitle(p, archiving);
  }

  /** The review's title before any Keep is switched on: the server's "Archive 6 chats?", else the same words from the count. */
  public static String reviewTitle (Preview p) {
    if (p == null) return "Archive unused chats";
    if (!p.title.isEmpty()) return p.title;
    int n = p.count > 0 ? p.count : p.items.size();
    return archiveQuestion(n);
  }

  /**
   * The review's title as he switches Keep: "Archive 5 chats?", the same count as the button ([archiving]: the chats not
   * kept); the server's own words while nothing is kept.
   */
  public static String reviewTitle (Preview p, int archiving) {
    if (p == null) return reviewTitle(null);
    if (archiving == p.items.size()) return reviewTitle(p);
    return archiveQuestion(archiving);
  }

  private static String archiveQuestion (int n) {
    return n == 1 ? "Archive 1 chat?" : "Archive " + n + " chats?";
  }

  /** A Tidy that found nothing (preview null). */
  public static final String NOTHING_TO_TIDY = "Nothing to tidy; your list is already lean";

  /** How long "Archived 5 chats · Undo" stays on the chat list after Archive. */
  public static final long UNDO_MS = 10_000L;

  /** The Undo line after Archive: "Archived 5 chats", then "Archived 5" when cut (each with " · Undo"). */
  public static List<String> undoLabels (int n) {
    List<String> out = new ArrayList<>();
    out.add((n == 1 ? "Archived 1 chat" : "Archived " + n + " chats") + " · Undo");
    out.add("Archived " + n + " · Undo");
    return out;
  }

  /** The same when his folders were tidied with it ("Folders tidied" alone when no chat was archived). */
  public static List<String> undoLabels (int n, boolean folders) {
    if (!folders) return undoLabels(n);
    List<String> out = new ArrayList<>();
    if (n > 0) {
      out.add((n == 1 ? "Archived 1 chat" : "Archived " + n + " chats") + ", tidied folders · Undo");
      out.add("Archived " + n + ", tidied folders · Undo");
    } else {
      out.add("Folders tidied · Undo");
    }
    return out;
  }

  /** What Undo says it put back: "5 chats are back", "5 chats and your folders are back", "Your folders are back". */
  public static String backText (int n, boolean folders) {
    String chats = n == 1 ? "1 chat" : n + " chats";
    if (!folders) return chats + (n == 1 ? " is back" : " are back");
    return n == 0 ? "Your folders are back as they were" : chats + " and your folders are back";
  }

  /** The same for the note's Undo. */
  public static String backText (Note n) {
    if (n.kind.equals("filed")) return n.count == 1 ? "1 chat is out of its folder" : n.count + " chats are out of their folders";
    return n.kind.equals("folders") ? backText(0, true) : backText(n.count, false);
  }

  /** Whether the Undo line of an Archive pressed at [atMillis] still shows at [nowMillis]. */
  public static boolean undoShows (long atMillis, long nowMillis) {
    return atMillis > 0 && nowMillis >= atMillis && nowMillis - atMillis < UNDO_MS;
  }

  /** The start of a folder suggestion's reason when the server would file the chat by itself. */
  public static final String WOULD_FILE = "Suslik would file this";

  /** A folder suggestion's reason line: "Suslik would file this · Like your Golvik chats" when it would. */
  public static String suggestionReason (boolean wouldFile, String why) {
    if (!wouldFile) return why;
    return why == null || why.isEmpty() ? WOULD_FILE : WOULD_FILE + " · " + why;
  }
}
