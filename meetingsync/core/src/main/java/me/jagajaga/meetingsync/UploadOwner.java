// SPDX-License-Identifier: GPL-3.0-or-later
// Suslik's addition to the meeting-sync code (see meetingsync/README.md).

package me.jagajaga.meetingsync;

import org.json.JSONObject;

/**
 * Whose a queued recording is, and what an upload, a scan or a re-queue may do with it (pure: Prefs keeps the JSON,
 * Monitor and UploadWorker ask). A recording keeps the account it was queued under ({@code owner}: the server's id and
 * user id, from the host's sign-in) and the sign-in it was queued in ({@code signIn}). It goes only to that account;
 * under another one it is held, never sent, and the user can drop it from the queue.
 */
public final class UploadOwner {
  private UploadOwner () { }

  /** Pending-entry fields. */
  public static final String OWNER = "owner", SIGN_IN = "signIn", HELD = "held", LABEL = "ownerLabel";
  /** Why an entry is held: queued under another account, or the server refused its login. */
  public static final String HELD_OTHER = "other", HELD_REFUSED = "refused";

  public enum Decision {
    /** Signed out, or the account isn't known yet: try again later. */
    WAIT,
    /** Its account (or one with no accounts to tell apart): send it. */
    UPLOAD,
    /** Queued with no account (an older app, or the same sign-in before its account was known): it is this one's. */
    ADOPT,
    /** Another account's, or nobody can tell whose: keep it, send nothing. */
    HOLD
  }

  /**
   * [entryOwner]/[entrySignIn]: what the entry was queued under ("" or null: nothing). [owner]/[signIn]: the current
   * sign-in's (null: signed out or not known yet). [accounts]: false where there are no accounts to tell apart (the
   * demo, or meeting-sync's own settings).
   */
  public static Decision decide (String entryOwner, String entrySignIn, String owner, String signIn, boolean accounts) {
    boolean hasOwner = !empty(entryOwner);
    if (!accounts) return hasOwner ? Decision.HOLD : Decision.UPLOAD;
    if (empty(owner)) return Decision.WAIT;
    if (hasOwner) return entryOwner.equals(owner) ? Decision.UPLOAD : Decision.HOLD;
    if (empty(entrySignIn)) return Decision.ADOPT;
    return entrySignIn.equals(signIn) ? Decision.ADOPT : Decision.HOLD;
  }

  /**
   * A pending entry being written for a file: an entry already there keeps whose it is ([before]'s owner, sign-in,
   * label and hold), so a scan or a re-queue never gives another account's recording to this one.
   */
  public static JSONObject stamp (JSONObject fresh, JSONObject before, String owner, String signIn, String label) {
    try {
      boolean kept = before != null && (!empty(before.optString(OWNER)) || !empty(before.optString(SIGN_IN)));
      if (kept) {
        for (String k : new String[] {OWNER, SIGN_IN, LABEL, HELD}) if (before.has(k)) fresh.put(k, before.get(k));
      } else {
        fresh.put(OWNER, owner == null ? "" : owner).put(SIGN_IN, signIn == null ? "" : signIn).put(LABEL, label == null ? "" : label);
      }
      return fresh;
    } catch (org.json.JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Whether [entry] is held, and why ("" when not). */
  public static String held (JSONObject entry) {
    return entry == null ? "" : entry.optString(HELD, "");
  }

  /**
   * May a re-queue start [entry] again? Not held: yes. Held: only when [includeHeld] (the app came to the front, or a
   * sign-in's account became known) and the entry is the current account's.
   */
  public static boolean mayRequeue (JSONObject entry, String owner, boolean includeHeld) {
    if (empty(held(entry))) return true;
    if (!includeHeld || empty(owner)) return false;
    return owner.equals(entry.optString(OWNER, ""));
  }

  /** May a folder scan queue this file? Not when it is held for another account (or held with nobody's name). */
  public static boolean scanMayQueue (JSONObject entry, String owner) {
    if (entry == null || empty(held(entry))) return true;
    String o = entry.optString(OWNER, "");
    return !empty(o) && o.equals(owner);
  }

  /**
   * The folder's account after a scan under [owner] ([scanOwner]: the last scan's; null when signed out or not known):
   * returns {scanOwner, switchedAt}. The first scan with a known account takes it; a scan under another account
   * records the switch at [now]: files already in the folder then wait for the user's answer.
   */
  public static String[] afterScan (String scanOwner, long switchedAt, String owner, long now) {
    if (empty(owner) || owner.equals(scanOwner)) return new String[] {scanOwner == null ? "" : scanOwner, Long.toString(switchedAt)};
    if (empty(scanOwner)) return new String[] {owner, Long.toString(switchedAt)};
    return new String[] {owner, Long.toString(now)};
  }

  /** Is a file modified at [modified] kept back after an account switch at [switchedAt] (0: none)? */
  public static boolean keptBack (long modified, long switchedAt) {
    return switchedAt > 0 && modified < switchedAt;
  }

  private static boolean empty (String s) {
    return s == null || s.isEmpty();
  }
}
