/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.time.ZoneId;

/**
 * Where a "do it now" stands (Feed now, Run now, Restart, Check the folder now, a fix, an update check), and its one
 * line: asked → queued → running since a local time → done with what it did ("12 new days", "nothing new"), or
 * failed with a plain reason. Every such line in the app comes from [line]:
 * <ul>
 *   <li>"Done" comes only from a result: "Done 18:26" when it was not counted, "Done 18:26 · nothing new" for 0,
 *   "Done 18:26 · added 3 days"; a server that answers "done" with "started" as soon as it asked the job to start is
 *   "Started 18:25", never "done · started";</li>
 *   <li>a state this app does not know is never shown as its raw value ([of]);</li>
 *   <li>a failure's reason is plain words ([PlainReason]); none given, it says the server did not say why.</li>
 * </ul>
 * The guard {@code ActionStatusTest} renders every state and fails on a "Done" without a result or a raw state.
 */
public final class ActionStatus {
  public enum Phase {
    /** Sent; the server has not answered yet. */
    ASKING,
    /** The server took it and starts it soon. */
    QUEUED,
    /** Under way since [since]. */
    RUNNING,
    /** Asked to start at [at]; what it did is not known yet (an older server's "started"). */
    STARTED,
    /** Done at [at]; [result] what it did ("added 3 days", "nothing new"), empty when not counted. */
    DONE,
    /** Failed at [at]; [reason] why. */
    FAILED,
    /** Did only part of it at [at]; [result] what it did (may be empty), [reason] why (RunEnd partial). */
    PARTIAL,
    /** Did nothing this time, on purpose, at [at]; [reason] why (RunEnd skipped). */
    SKIPPED,
    /** Followed for a long time without an outcome: still not known. */
    NO_ANSWER,
  }

  public final Phase phase;
  /** Unix seconds: when it started running (RUNNING), finished or failed (DONE, FAILED), was asked (others); 0 unknown. */
  public final long at;
  /** What it did, in words ("12 new days", "nothing new"); null or empty: not said. */
  public final String result;
  /** Why it failed, as the server or the app said it; made plain by [line]. */
  public final String reason;

  private ActionStatus (Phase phase, long at, String result, String reason) {
    this.phase = phase;
    this.at = Math.max(0, at);
    this.result = result == null ? "" : result.trim();
    this.reason = reason == null ? "" : reason.trim();
  }

  public static ActionStatus asking (long at) { return new ActionStatus(Phase.ASKING, at, null, null); }
  public static ActionStatus queued (long at) { return new ActionStatus(Phase.QUEUED, at, null, null); }
  public static ActionStatus running (long since) { return new ActionStatus(Phase.RUNNING, since, null, null); }
  public static ActionStatus started (long at) { return new ActionStatus(Phase.STARTED, at, null, null); }
  public static ActionStatus done (long at, String result) { return new ActionStatus(Phase.DONE, at, result, null); }
  public static ActionStatus failed (long at, String reason) { return new ActionStatus(Phase.FAILED, at, null, reason); }
  /** A run's end ([RunEnd]) at [at]: done with what it did, partly done or skipped with why, or failed. */
  public static ActionStatus of (RunEnd end, long at) {
    switch (end.state) {
      case PARTIAL: return new ActionStatus(Phase.PARTIAL, at, end.what(), end.reason);
      case SKIPPED: return new ActionStatus(Phase.SKIPPED, at, null, end.reason);
      case FAILED: return failed(at, end.reason);
      default: return done(at, end.what());
    }
  }
  public static ActionStatus noAnswer (long askedAt) { return new ActionStatus(Phase.NO_ANSWER, askedAt, null, null); }

  /** Whether it has its outcome (done or failed): nothing more to follow. */
  public boolean isOver () {
    return phase == Phase.DONE || phase == Phase.FAILED || phase == Phase.NO_ANSWER || phase == Phase.PARTIAL || phase == Phase.SKIPPED;
  }

  public boolean isFailure () {
    return phase == Phase.FAILED || phase == Phase.NO_ANSWER;
  }

  /** What [added] new items mean as a result: "nothing new", "1 new day", "12 new days"; null when not said (< 0). */
  public static String added (long added, String one, String other) {
    if (added < 0) return null;
    if (added == 0) return "nothing new";
    return "added " + GraphText.num(added) + " " + (added == 1 ? one : other);
  }

  /**
   * From the server's own words: state ("queued", "running", "done", "failed"), when (at, started), its message and the
   * count it added (-1: not said). A "done" whose message is "started" is the asking, not the outcome; any other state
   * is shown as waiting for the server, never as itself.
   */
  public static ActionStatus of (String state, long at, long started, String message, long added, String one, String other) {
    String m = message == null ? "" : message.trim();
    // a message that only repeats the state, or raw text, says nothing of what it did
    if (m.equalsIgnoreCase("done") || m.equalsIgnoreCase("ok") || !m.equalsIgnoreCase("started") && !m.isEmpty() && PlainReason.isRaw(m) && !"failed".equals(state)) m = "";
    switch (state == null ? "" : state) {
      case "queued": return queued(at);
      case "running": return running(started > 0 ? started : at);
      case "done": {
        if (m.equalsIgnoreCase("started")) {
          // "started" is the asking, never a result: with a count, the count is what it did
          if (added < 0) return started(started > 0 ? started : at);
          m = "";
        }
        String count = added(added, one, other);
        return done(at, !m.isEmpty() ? m : count);
      }
      case "failed": return failed(at, m);
      default: return asking(at);
    }
  }

  /** The one line, times in the phone's zone and 12/24 hours. */
  public static String line (ActionStatus s, long nowSeconds, ZoneId zone, boolean h24) {
    String at = s.at > 0 ? " " + MemoryImportText.when(s.at, nowSeconds, zone, h24) : "";
    switch (s.phase) {
      case ASKING: return "Asking your server…";
      case QUEUED: return "Queued, starts within a minute";
      case RUNNING: return s.at > 0 ? "Running since " + MemoryImportText.when(s.at, nowSeconds, zone, h24) : "Running now";
      case STARTED: return "Started" + at;
      // the same words in every app: "Done 18:26" (not counted), "Done 18:26 · nothing new", "Done 18:26 · added 3 days"
      case DONE: return "Done" + at + (s.result.isEmpty() ? "" : " · " + s.result);
      case FAILED: return "Failed" + at + ": " + (s.reason.isEmpty() ? "your server didn't say why" : PlainReason.isRaw(s.reason) ? PlainReason.FAILED : s.reason);
      // a run that did only part of its work or skipped itself: never "Done", never failure red
      case PARTIAL: return "Partly done" + at + (s.result.isEmpty() ? "" : " · " + s.result) + ": " + RunEnd.why(s.reason, false);
      case SKIPPED: return "Skipped" + at + ": " + RunEnd.why(s.reason, false);
      case NO_ANSWER: return "No outcome yet" + (s.at > 0 ? " (asked" + at + ")" : "") + ": your server hasn't reported one. Look again later.";
      default: return "Asking your server…";
    }
  }

}
