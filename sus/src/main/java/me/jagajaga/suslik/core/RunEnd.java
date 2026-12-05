/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONObject;

/**
 * How a run ended (docs/API.md "Action outcomes", RunEnd): a module's runs[].lastRun and a connector's
 * more.connectors[].lastRun. Done (with what it did, when it said), partial or skipped (each with the server's why),
 * or failed. A server older than RunEnd sends no state: its ok alone says done or failed, as before.
 */
// feature: connect.extensions
public final class RunEnd {
  public enum State { DONE, PARTIAL, SKIPPED, FAILED }

  public final State state;
  /** Why it did only part, skipped or failed, in the server's words; "" when it does not say. */
  public final String reason;
  /** What it did, in [unit]s; -1 when it did not say. */
  public final long count;
  public final String unit;

  RunEnd (State state, String reason, long count, String unit) {
    this.state = state;
    this.reason = reason == null ? "" : reason.trim();
    this.count = count;
    this.unit = unit == null ? "" : unit;
  }

  /** The end in a lastRun object; [ok] its ok, read as before when there is no state (an older server). */
  static RunEnd of (JSONObject j, boolean ok) {
    if (j == null) return new RunEnd(ok ? State.DONE : State.FAILED, "", -1, "");
    State s = state(j.isNull("state") ? "" : j.optString("state", ""), ok);
    JSONObject r = j.optJSONObject("result");
    long count = r == null || r.isNull("count") ? -1 : r.optLong("count", -1);
    String unit = r == null || r.isNull("unit") ? "" : r.optString("unit", "");
    // skipped and failed did nothing to count
    if (s == State.SKIPPED || s == State.FAILED || unit.isEmpty()) count = -1;
    return new RunEnd(s, j.isNull("reason") ? "" : j.optString("reason", ""), count, unit);
  }

  static State state (String wire, boolean ok) {
    switch (wire) {
      case "done": return State.DONE;
      case "partial": return State.PARTIAL;
      case "skipped": return State.SKIPPED;
      case "failed": return State.FAILED;
      default: return ok ? State.DONE : State.FAILED;
    }
  }

  public boolean failed () {
    return state == State.FAILED;
  }

  /** "12 messages"; "" when it did not say. */
  public String what () {
    return count < 0 ? "" : MemorySources.units(count, unit);
  }

  /** The server's why, or what to say when it gave none (or only raw text). */
  static String why (String reason, boolean failed) {
    if (reason == null || reason.trim().isEmpty()) return "your server didn't say why";
    return PlainReason.isRaw(reason) ? (failed ? PlainReason.FAILED : "your server didn't say why") : reason.trim();
  }

  private String why () {
    return why(reason, failed());
  }

  /**
   * The words, with [at] when it ended ("18:26", "" for none): "Done 18:26 · 12 messages", "Done 18:26", "Partly done
   * 18:26 · 3 posts: One feed did not answer.", "Skipped 18:26: The backup is paused: resume it first.", "Failed 18:26: why".
   */
  public String line (String at) {
    String when = at == null || at.isEmpty() ? "" : " " + at;
    String did = what().isEmpty() ? "" : " · " + what();
    switch (state) {
      case PARTIAL: return "Partly done" + when + did + ": " + why();
      case SKIPPED: return "Skipped" + when + ": " + why();
      case FAILED: return "Failed" + when + ": " + why();
      default: return "Done" + when + did;
    }
  }
}
