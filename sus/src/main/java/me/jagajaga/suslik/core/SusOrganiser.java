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
// feature: chats.organiser
public final class SusOrganiser {
  private SusOrganiser () { }

  public static final String PATH = "/api/v1/organiser";
  public static final String APPROVE = PATH + "/approve";
  public static final String UNDO = PATH + "/undo";

  /** PUT turns Keep visible on for the chat, DELETE turns it off. */
  public static String keepPath (long chatId) {
    return PATH + "/keep/" + chatId;
  }

  /** One chat the preview offers to archive. */
  public static final class Item {
    public final long chatId;
    public final String title, reason, kind;
    /** Unix seconds; 0 when the server does not know. */
    public final long lastOpened;

    public Item (long chatId, String title, String reason, String kind, long lastOpened) {
      this.chatId = chatId;
      this.title = title;
      this.reason = reason;
      this.kind = kind;
      this.lastOpened = lastOpened;
    }
  }

  public static final class Preview {
    public final int count;
    /** "Suslik can archive 54 chats you haven't needed". */
    public final String text;
    public final List<Item> items;

    public Preview (int count, String text, List<Item> items) {
      this.count = count;
      this.text = text;
      this.items = items;
    }
  }

  /** What the last daily run did ("Archived Old trip, Tax 2024 + 6"); Undo takes the whole run back. */
  public static final class Note {
    public final long run;
    /** Unix seconds. */
    public final long at;
    public final int count;
    public final String text;

    public Note (long run, long at, int count, String text) {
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

    public View (boolean enabled, boolean approved, Preview preview, Note note, int archivedToday, int filedToday, int suggestsToday,
                 Map<Long, String> reasons, Set<Long> keepVisible) {
      this(enabled, approved, preview, note, null, archivedToday, filedToday, suggestsToday, reasons, keepVisible);
    }

    public View (boolean enabled, boolean approved, Preview preview, Note note, Archiving archiving, int archivedToday, int filedToday,
                 int suggestsToday, Map<Long, String> reasons, Set<Long> keepVisible) {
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

    /** A preview with chats in it, or null. */
    public Preview offer () {
      return enabled && preview != null && !preview.items.isEmpty() ? preview : null;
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
          items.add(new Item(id, it.optString("title", ""), it.optString("reason", "").trim(), it.optString("kind", ""), it.optLong("lastOpened", 0)));
        }
        preview = new Preview(p.optInt("count", items.size()), p.optString("text", ""), items);
      }
      Note note = null;
      JSONObject n = o.optJSONObject("note");
      if (n != null && n.has("run")) note = new Note(n.optLong("run"), n.optLong("at"), n.optInt("count"), n.optString("text", ""));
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
      return new View(o.optBoolean("enabled", false), o.optBoolean("approved", false), preview, note, archiving,
        t != null ? t.optInt("archived") : 0, t != null ? t.optInt("filed") : 0, t != null ? t.optInt("suggests") : 0, reasons, keep);
    } catch (Exception e) {
      return null;
    }
  }

  // ------------------------------------------------------------------ request bodies

  /** POST approve: the preview minus the chats he unticked (they become Keep visible). */
  public static String approveBody (Collection<Long> exclude) {
    JSONArray a = new JSONArray();
    for (long id : exclude) a.put(id);
    return body("exclude", a);
  }

  /** POST undo of a whole daily run (the note's Undo). */
  public static String undoRunBody (long run) {
    return body("run", run);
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

  /** "Archiving 3 chats…", as the gateway words the line while his approval is carried out. */
  public static String archivingText (int n) {
    return n == 1 ? "Archiving 1 chat…" : "Archiving " + n + " chats…";
  }

  /**
   * What the chat list shows the moment he presses Archive, before the server answers: the preview gone and the
   * "Archiving n chats…" line (the server's answer and events then replace it). The rest of [v] stays.
   */
  public static View approving (View v, int n) {
    View b = v != null ? v : EMPTY;
    return new View(b.enabled, true, null, null, new Archiving(n, 0, 0, false, "", archivingText(n)),
      b.archivedToday, b.filedToday, b.suggestsToday, b.reasons, b.keepVisible);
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
    out.add(n == 1 ? "Archive 1 unused chat" : "Archive " + n + " unused chats");
    out.add(n == 1 ? "1 chat to archive" : n + " chats to archive");
    return out;
  }

  /** The pill's words after a run, longest first: "Archived Old trip, Tax 2024 + 6 · Undo", then "Archived 8 · Undo". */
  public static List<String> noteLabels (Note n) {
    List<String> out = new ArrayList<>();
    if (!n.text.isEmpty()) out.add(n.text + " · Undo");
    out.add((n.count == 1 ? "Archived 1 chat" : "Archived " + n.count + " chats") + " · Undo");
    out.add("Archived " + n.count + " · Undo");
    return out;
  }

  /** "last opened 3 Nov" ("3 Nov 2025" in an earlier year; empty when unknown), as every day the app shows (When). */
  public static String lastOpened (long unixSeconds, long nowSeconds, When.Style style) {
    if (unixSeconds <= 0) return "";
    return "last opened " + When.day(unixSeconds, nowSeconds, style);
  }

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

  /** The start of a folder suggestion's reason when the server would file the chat by itself. */
  public static final String WOULD_FILE = "Suslik would file this";

  /** A folder suggestion's reason line: "Suslik would file this · Like your Golvik chats" when it would. */
  public static String suggestionReason (boolean wouldFile, String why) {
    if (!wouldFile) return why;
    return why == null || why.isEmpty() ? WOULD_FILE : WOULD_FILE + " · " + why;
  }
}
