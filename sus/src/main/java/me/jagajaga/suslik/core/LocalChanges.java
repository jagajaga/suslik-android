/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The server's local changes (GET /api/v1/updates, server.local): the code changes this install keeps on top of the
 * releases, as a declared list in patch order; an update held back by one of them; code changed outside the list.
 * Acting on a blocked change: POST /api/v1/updates/local/&lt;id&gt; {"action":"drop"} (left out at the next update; it stays
 * live until then) or {"action":"rework"} (the assistant reworks it for the new release; a proposal follows). An
 * older server sends no server.local: then the page shows nothing of it. The screen's words live here.
 */
// feature: updates
public final class LocalChanges {
  public static final String ACTION_PATH = "/api/v1/updates/local/";
  public static final String DROP = "drop";
  public static final String REWORK = "rework";

  public enum State { APPLIED, RETIRED, BLOCKED, REWORKED, DROPPED, UNKNOWN }

  public static final class Change {
    public final String id;
    public final String title;
    public final String reason;
    public final State state;
    /** null: none. */
    public final String detail;
    /** "YYYY-MM-DD" or null. */
    public final String date;

    public Change (String id, String title, String reason, State state, String detail, String date) {
      this.id = id;
      this.title = title;
      this.reason = reason;
      this.state = state;
      this.detail = detail;
      this.date = date;
    }

    /** Only a blocked change can be left out or reworked (the server answers 409 otherwise). */
    public boolean actionable () {
      return state == State.BLOCKED;
    }
  }

  /**
   * A rework he asked for (waiting.rework), kept by the server so every device shows the same: asked (the assistant
   * works on it in its chat "Rework: &lt;title&gt;" and he approves what it proposes) or ready (the reworked version
   * is kept; the update can go ahead).
   */
  public static final class Rework {
    public final boolean finished;
    /** When he asked (unix seconds); 0: not known (asked before the server kept the time). */
    public final long at;

    public Rework (boolean finished, long at) {
      this.finished = finished;
      this.at = at;
    }
  }

  /** An update held back by a conflicting change. */
  public static final class Waiting {
    /** "v1.4.0". */
    public final String release;
    /** The id of the change that conflicts with it. */
    public final String patch;
    public final String detail;
    /** null: no rework asked (or an older server, which does not keep one). */
    public final Rework rework;

    public Waiting (String release, String patch, String detail) {
      this(release, patch, detail, null);
    }

    public Waiting (String release, String patch, String detail, Rework rework) {
      this.release = release;
      this.patch = patch;
      this.detail = detail;
      this.rework = rework;
    }
  }

  /** In patch order. */
  public final List<Change> changes;
  /** null: no update is waiting. */
  public final Waiting waiting;
  /** The code was changed outside the declared list. */
  public final boolean drift;

  public LocalChanges (List<Change> changes, Waiting waiting, boolean drift) {
    this.changes = changes;
    this.waiting = waiting;
    this.drift = drift;
  }

  /** server.local, or null when the server sends none (an older one). Entries without an id are left out. */
  public static LocalChanges from (JSONObject server) {
    JSONObject local = server == null ? null : server.optJSONObject("local");
    if (local == null) return null;
    List<Change> changes = new ArrayList<>();
    JSONArray a = local.optJSONArray("changes");
    if (a != null) {
      for (int i = 0; i < a.length(); i++) {
        JSONObject c = a.optJSONObject(i);
        if (c == null || str(c, "id").isEmpty()) continue;
        String title = str(c, "title");
        changes.add(new Change(str(c, "id"), title.isEmpty() ? str(c, "id") : title, str(c, "reason"), state(str(c, "state")),
          nullIfEmpty(str(c, "detail")), nullIfEmpty(str(c, "date"))));
      }
    }
    JSONObject w = local.optJSONObject("waiting");
    Waiting waiting = w == null || str(w, "release").isEmpty() ? null : new Waiting(str(w, "release"), str(w, "patch"), str(w, "detail"),
      rework(w.optJSONObject("rework")));
    // a server before the "reworked" state keeps the change blocked once its rework is ready: it is reworked all the same
    if (waiting != null && waiting.rework != null && waiting.rework.finished) {
      for (int i = 0; i < changes.size(); i++) {
        Change c = changes.get(i);
        if (c.id.equals(waiting.patch) && c.state == State.BLOCKED) changes.set(i, new Change(c.id, c.title, c.reason, State.REWORKED, c.detail, c.date));
      }
    }
    return new LocalChanges(Collections.unmodifiableList(changes), waiting, local.optBoolean("drift", false));
  }

  /** waiting.rework, or null when none is asked (or its state is one this app does not know). */
  static Rework rework (JSONObject r) {
    if (r == null) return null;
    String s = str(r, "state");
    if (!"asked".equals(s) && !"ready".equals(s)) return null;
    return new Rework("ready".equals(s), r.isNull("at") ? 0 : Math.max(0, r.optLong("at", 0)));
  }

  /** Whether the waiting update is still held back: one waits and its blocking change is not reworked yet. */
  public boolean blocking () {
    return waiting != null && (waiting.rework == null || !waiting.rework.finished);
  }

  /** Whether [c] offers its ways out now: the change that holds the update back, while no rework is asked. */
  public boolean offersActions (Change c) {
    return c.actionable() && waiting != null && waiting.patch.equals(c.id) && waiting.rework == null;
  }

  private static State state (String s) {
    switch (s) {
      case "applied": return State.APPLIED;
      case "retired": return State.RETIRED;
      case "blocked": return State.BLOCKED;
      case "reworked": return State.REWORKED;
      case "dropped": return State.DROPPED;
      default: return State.UNKNOWN;
    }
  }

  /** The change [id], or null. */
  public Change find (String id) {
    for (Change c : changes) if (c.id.equals(id)) return c;
    return null;
  }

  /** Whether the Updates page has anything of it to show: a row for the list, or the drift warning. */
  public boolean shown () {
    return !changes.isEmpty() || drift;
  }

  // ------------------------------------------------------------------ the screen's words

  public static final String TITLE = "Local changes";
  public static final String DRIFT = "Code was changed outside the list of local changes";
  public static final String HINT = "Changes made to this server's code, kept on top of each release in this order.";
  public static final String UPDATE_WITHOUT = "Update without it";
  /** The local-changes row's state while a change holds an update back (the Apple apps' badge). */
  public static final String UPDATE_WAITING = "Update waiting";
  public static final String REWORK_IT = "Ask Suslik to rework it";

  /** "1 local change", "3 local changes". */
  public String countLine () {
    int n = changes.size();
    return n == 1 ? "1 local change" : n + " local changes";
  }

  public static String stateLabel (State s) {
    switch (s) {
      case APPLIED: return "Applied";
      case RETIRED: return "In the release now";
      case BLOCKED: return "Blocks the update";
      case REWORKED: return "Reworked · the update can go ahead";
      case DROPPED: return "Left out at the next update";
      default: return "";
    }
  }

  /**
   * "Update to v1.4.0 is waiting: Gmail retries conflicts with it"; once that change is reworked, "Update to v1.4.0 can
   * go ahead: it uses the reworked Gmail retries"; null when nothing waits.
   */
  public String waitingLine () {
    if (waiting == null) return null;
    return waitingTitle() + ": " + waitingWhy();
  }

  /** The waiting card's title: "Update to v1.4.0 is waiting", or "… can go ahead" once its blocker is reworked. */
  public String waitingTitle () {
    if (waiting == null) return null;
    return "Update to " + waiting.release + (blocking() ? " is waiting" : " can go ahead");
  }

  /** Why, under the title: what conflicts with it, or that it uses the reworked change when it runs. */
  public String waitingWhy () {
    if (waiting == null) return null;
    Change c = find(waiting.patch);
    String what = c != null ? c.title : waiting.patch.isEmpty() ? "a local change" : waiting.patch;
    return blocking() ? what + " conflicts with it" : "it uses the reworked “" + what + "” when it runs";
  }

  /** One row per change, in order: its title, its state (a rework asked or ready reads here), and why it was made. */
  public static final class Row {
    public final Change change;
    public final String label;
    /** The state's line, then the rework's chat sentence while it is asked, then why it was made; blanks left out. */
    public final List<String> lines;
    /** A rework is asked for it and not ready yet. */
    public final boolean reworking;

    Row (Change change, String label, List<String> lines, boolean reworking) {
      this.change = change;
      this.label = label;
      this.lines = lines;
      this.reworking = reworking;
    }
  }

  public List<Row> rows () {
    List<Row> out = new ArrayList<>();
    for (Change c : changes) {
      boolean asked = c.state == State.BLOCKED && waiting != null && waiting.patch.equals(c.id) && waiting.rework != null && !waiting.rework.finished;
      String label = asked ? reworkTitle() : stateLabel(c.state);
      List<String> lines = new ArrayList<>();
      for (String l : new String[] {label, asked ? reworkLine() : null, c.reason}) if (l != null && !l.trim().isEmpty()) lines.add(l);
      out.add(new Row(c, label, Collections.unmodifiableList(lines), asked));
    }
    return Collections.unmodifiableList(out);
  }

  /** A rework asked and not ready yet: "Being reworked since 18:26" (local time); null else (ready reads as the state). */
  public String reworkTitle () {
    Rework r = waiting == null ? null : waiting.rework;
    if (r == null || r.finished) return null;
    return "Being reworked" + (r.at > 0 ? " since " + When.when(r.at) : "");
  }

  /** Where the asked rework happens and what he does; null when none is asked (or it is ready). */
  public String reworkLine () {
    Rework r = waiting == null ? null : waiting.rework;
    if (r == null || r.finished) return null;
    Change c = find(waiting.patch);
    String title = c != null ? c.title : waiting.patch;
    return "Suslik works on it in the chat “Rework: " + title + "”. You approve what it proposes there.";
  }

  /** The confirmation's question and its warning (the Apple apps' words). */
  public static String dropQuestion (Change c, Waiting w) {
    String q = w != null ? "Update to " + w.release + " without “" + c.title + "”?" : "Update without “" + c.title + "”?";
    return q + "\n\nThe change stays until the update and is left out after it. You can ask Suslik for it again later.";
  }

  /** What the page says after the server took the action. */
  public static String done (String action) {
    return DROP.equals(action) ? "It will be left out at the next update" : "Suslik is reworking it for the new release and will ask you to approve it.";
  }

  /** The server's refusal in the page's words (403 owner_only, 404 unknown id, 409 not for this state). */
  public static String refused (int status, String message) {
    switch (status) {
      case 403: return "Only the server's owner can do this";
      case 404: return "This change is no longer on the server";
      case 409: return "Only a change that blocks the update can be changed";
      default: return PlainReason.of(status, message);
    }
  }

  public static String actionBody (String action) {
    return "{\"action\":\"" + action + "\"}";
  }

  private static String str (JSONObject o, String key) {
    return o.isNull(key) ? "" : o.optString(key, "").trim();
  }

  private static String nullIfEmpty (String s) {
    return s.isEmpty() ? null : s;
  }
}
