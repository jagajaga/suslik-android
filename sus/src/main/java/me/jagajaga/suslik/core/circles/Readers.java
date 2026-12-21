/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The parts of the server that read his signed records before anything leaves (GET /api/v1/circles/state, `readers`):
 * which of them are not where this phone is. What the server says of one is only its word; its signed mark, checked with
 * the key he pinned, says which records it has taken, and is compared with the newest this phone has verified. A mark's
 * age says nothing: one whose chains did not change is not signed again.
 */
public final class Readers {
  public static final String GATE = "desk-gate";
  /**
   * Always listed: one that is missing has not started, and never passes for healthy. draft-check is not one: a server
   * without it (suslik's draft-check removal) lists none, and one that still lists it is checked as it says.
   */
  private static final List<String> ALWAYS = Arrays.asList(GATE, "day-signer", "desk-export");

  public enum Kind {
    /** The server's own word: it waits for a signature, refuses the log, has not started, or cannot be reached. */
    STOPPED,
    /** A change has not reached it for longer than it ever takes. */
    LATE,
    /** Its mark is of other records than this phone verified, or not signed by the key he pinned. */
    ROLLED_BACK
  }

  public static final class Problem {
    public final String reader;
    public final Kind kind;
    /** The server's sentence of why, for {@link Kind#STOPPED}; or null. */
    public final String why;

    Problem (String reader, Kind kind, String why) {
      this.reader = reader;
      this.kind = kind;
      this.why = why;
    }
  }

  private Readers () { }

  /** Those that are not well, in the server's order; empty for a server that does not list them, or before the set-up. */
  public static List<Problem> problems (CircleLog log, JSONObject state, long nowMs) {
    List<Problem> out = new ArrayList<>();
    JSONArray a = state == null ? null : state.optJSONArray("readers");
    if (a == null || !log.verified() || !"done".equals(state.optString("genesis"))) return out;
    Map<String, JSONObject> listed = new LinkedHashMap<>();
    for (int i = 0; i < a.length(); i++) {
      JSONObject r = a.optJSONObject(i);
      if (r != null && r.opt("reader") instanceof String) listed.put(r.optString("reader"), r);
    }
    for (String r : ALWAYS) if (!listed.containsKey(r)) listed.put(r, new JSONObject());
    for (Map.Entry<String, JSONObject> e : listed.entrySet()) {
      Kind k = check(log, e.getKey(), e.getValue(), nowMs);
      if (k != null) out.add(new Problem(e.getKey(), k, k == Kind.STOPPED ? AskText.line(e.getValue().opt("why") instanceof String ? e.getValue().optString("why") : null) : null));
    }
    return out;
  }

  private static Kind check (CircleLog log, String reader, JSONObject r, long nowMs) {
    long lateAfterMs = r.opt("late_after_s") instanceof Number ? r.optLong("late_after_s") * 1000 : -1;
    Kind kind = null;
    JSONObject signed = r.optJSONObject("mark");
    if (signed != null) {
      Map<String, Object> seqs, heads;
      try {
        Map<String, Object> mark = Dcbor.map(Dcbor.fromJsonValue(signed.getJSONObject("obj")), "a mark");
        String pub = AskCard.key(log.state(), reader);
        if (pub == null || !reader.equals(signed.opt("by")) || !reader.equals(mark.get("reader")) || !"mark".equals(mark.get("k"))
          || !Proto.componentVerify(pub, reader, "mark", mark, signed.optString("sig"))) return Kind.ROLLED_BACK;
        seqs = Dcbor.map(mark.get("seqs"), "seqs");
        heads = Dcbor.map(mark.get("heads"), "heads");
        if (seqs.isEmpty() || !seqs.keySet().equals(heads.keySet())) return Kind.ROLLED_BACK;
        for (Map.Entry<String, Object> s : seqs.entrySet()) {
          long seq = Dcbor.num(s.getValue(), "a seq"), mine = log.state().seq(s.getKey());
          if (seq > mine) continue;                    // it is ahead of this phone's copy, which the next refresh brings
          if (seq < 0 || !log.headAt(s.getKey(), seq).equals(heads.get(s.getKey()))) return Kind.ROLLED_BACK;
          if (seq < mine && lateAfterMs >= 0 && nowMs - log.arrivedAt(s.getKey(), seq + 1) > lateAfterMs) kind = Kind.LATE;
        }
      } catch (Exception e) {
        return Kind.ROLLED_BACK;
      }
    } else if (GATE.equals(reader) && lateAfterMs >= 0) {
      // the asker page signs a mark at its first look: without one nothing has reached it
      for (String c : Proto.CHAINS) if (log.state().seq(c) > 0 && nowMs - log.arrivedAt(c, 1) > lateAfterMs) kind = Kind.LATE;
    }
    return "ok".equals(r.opt("state")) ? kind : Kind.STOPPED;
  }

  /** What the circles page says of [p], or null without the words for it. */
  public static String line (Problem p, CircleWords words) {
    String name = words.component(p.reader);
    switch (p.kind) {
      case ROLLED_BACK: return words.get("heads.behind.text", "component", name);
      case STOPPED: if (p.why != null && !p.why.isEmpty()) return p.why;
      default: return words.get("change.not_reached", "component", name);
    }
  }

  /** The one that keeps an answer he approved from leaving, or null. */
  public static Problem holding (List<Problem> problems) {
    for (Problem p : problems) if (GATE.equals(p.reader)) return p;
    return null;
  }
}
