package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The organiser's archiving shown at once (owner: "If I tidy or archive chats, I should see that immediately, even if on
 * the server it's working async"). Archive on the review (the daily one and "Tidy chats now") and Try again take the
 * chats out of the chat list and into the Archive the moment he presses it; the server archives them one by one in the
 * background. Undo puts the job's chats back at once the same way.
 *
 * <p>The chats held here are shown as held over every chat list and chat event from the server until the job ends (a
 * list fetched before the server got to a chat must not bring it back). When it ends, the engine fetches the chat
 * list once more ({@link #onView} says when); with that list each chat goes to the server's word on it
 * ({@link #settled}): the chats the server did not archive come back, and {@link Release#back} names them (with the
 * server's reason when the job stopped on a failure). Not thread-safe: the engine uses it on its own thread.
 */
// feature: chats.organiser
public final class ArchiveHold {
  /** Held chat → archived as shown. */
  private final Map<Long, Boolean> shown = new LinkedHashMap<>();
  /** Held chat → archived as the server last said it (absent: not since the hold started). */
  private final Map<Long, Boolean> server = new HashMap<>();
  /** The chats of the last approval (what Undo puts back once the hold has ended). */
  private final Set<Long> last = new LinkedHashSet<>();
  /** The server took the approval: the job is under way (an earlier view's "nothing archiving" no longer ends it). */
  private boolean running;
  /** The chats that came back when the last job stopped (what Try again archives again on screen). */
  private final List<Long> lastBack = new ArrayList<>();
  private boolean undoing;
  /** The job has ended: the reason ("" when it simply ended) until the next chat list settles it; null otherwise. */
  private String settling;

  /** What ending the hold does: each chat's place as the server last said it, the chats that came back and why. */
  public static final class Release {
    /** Held chat → archived, as the server last said it while held (a chat it said nothing of is not here). */
    public final Map<Long, Boolean> archived;
    /** The chats he archived that the server did not (they come back to the list); empty after Undo. */
    public final List<Long> back;
    /**
     * The server's reason when its job stopped on a failure; "" when it ended; null after Undo or a failed call (the
     * call's own failure says why).
     */
    public final String reason;

    Release (Map<Long, Boolean> archived, List<Long> back, String reason) {
      this.archived = archived;
      this.back = back;
      this.reason = reason;
    }
  }

  public boolean active () {
    return !shown.isEmpty();
  }

  /** Held chats, in the order he archived them. */
  public Set<Long> ids () {
    return Collections.unmodifiableSet(new LinkedHashSet<>(shown.keySet()));
  }

  /** How [chatId] is shown while held (true: archived), or null when it is not held. */
  public Boolean over (long chatId) {
    return shown.get(chatId);
  }

  /**
   * He pressed Archive on [ids] (or Try again: [carryOn], the same approval goes on, so Undo still puts back the
   * chats archived before it stopped; no [ids]: the chats that came back when it stopped): they are archived on
   * screen from now on.
   */
  public Set<Long> archive (Collection<Long> ids, boolean carryOn) {
    if (!carryOn) last.clear();
    if (carryOn && ids.isEmpty()) ids = new ArrayList<>(lastBack);
    lastBack.clear();
    undoing = false;
    running = false;
    settling = null;
    for (Long id : ids) {
      if (id == null) continue;
      shown.put(id, true);
      last.add(id);
    }
    return ids();
  }

  /** He pressed Undo: the approval's chats are back in the list on screen at once, until the undo is answered. */
  public Set<Long> undo () {
    undoing = true;
    running = false;
    settling = null;
    server.clear(); // from now on the server's word is the undo's
    for (Long id : last) shown.put(id, false);
    for (Long id : new ArrayList<>(shown.keySet())) shown.put(id, false);
    return ids();
  }

  /** The server's own word on a held chat (its chat list or its chat event), before the hold is laid over it. */
  public void seen (long chatId, boolean archived) {
    if (shown.containsKey(chatId)) server.put(chatId, archived);
  }

  /** The server answered the approval: its job is under way. */
  public void accepted () {
    if (active() && !undoing) running = true;
  }

  /**
   * The organiser's view as the server says it now. True when the job has just ended (no archiving any more) or
   * stopped on a failure: the engine fetches the chat list, then calls {@link #settled}. False while it runs, before
   * the server has taken the approval (a view from before it, or the failure he is trying again), or when already
   * settling.
   */
  public boolean onView (SusOrganiser.View v) {
    if (!active() || undoing || settling != null || v == null) return false;
    SusOrganiser.Archiving a = v.archiving;
    if (a != null && !a.failed) {
      running = true;
      return false;
    }
    if (!running) return false;
    settling = a != null ? a.reason : "";
    return true;
  }

  /** The job has ended and is waiting for a chat list fetched after it. */
  public boolean settling () {
    return settling != null && active();
  }

  /** The chat list fetched after the job ended is in (its words seen): the hold ends with them. */
  public Release settled () {
    if (!active() || settling == null) return null;
    return end(settling);
  }

  /** Every held chat archived, as the server says: the job is done for them whatever view comes next. */
  public Release onConfirmed () {
    if (!active() || undoing) return null;
    for (Long id : shown.keySet()) {
      if (!Boolean.TRUE.equals(server.get(id))) return null;
    }
    return end("");
  }

  /** The approve or undo call failed, or the undo was answered: everything held goes to the server's word. */
  public Release cancel () {
    return active() ? end(null) : null;
  }

  private Release end (String reason) {
    Map<Long, Boolean> archived = new LinkedHashMap<>();
    List<Long> back = new ArrayList<>();
    for (Map.Entry<Long, Boolean> e : shown.entrySet()) {
      Boolean said = server.get(e.getKey());
      boolean onServer = Boolean.TRUE.equals(said);
      if (said != null) archived.put(e.getKey(), said);
      if (!undoing && e.getValue() && !onServer) back.add(e.getKey());
    }
    if (!undoing && reason != null) {
      lastBack.clear();
      lastBack.addAll(back);
    }
    shown.clear();
    server.clear();
    running = false;
    undoing = false;
    settling = null;
    return new Release(archived, back, reason);
  }

  /**
   * The message when chats came back because the server did not archive them, or null when none did: the server's
   * reason after a failure ("2 chats couldn't be archived and are back in your list: the server is busy"), else
   * why the server leaves a chat alone (something in it changed since he looked).
   */
  public static String backText (Release r) {
    if (r == null || r.back.isEmpty()) return null;
    int n = r.back.size();
    if (r.reason == null) return null;
    String chats = n == 1 ? "1 chat couldn't be archived and is back in your list" : n + " chats couldn't be archived and are back in your list";
    if (r.reason.isEmpty()) return chats + ": something in " + (n == 1 ? "it" : "them") + " changed since you looked";
    return chats + ": " + r.reason;
  }
}
