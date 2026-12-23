/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

/**
 * A circle's facts (policy.set3, the owner's reset of 2026-12-23: "multiple simple circles for each selection of facts"):
 * the topics he ticked (his parts, `ct_…`: every fact of a ticked one is in), the facts of ticked topics
 * he unticked ([off]), and the private-flagged facts he ticked ([on]: such a fact starts unticked). [off] and [on] are
 * signed as content rows whose text is a sorted JSON list of fact refs (jagajaga/suslik ticks.set3_read). Blocked is
 * the marker alone, with nothing ticked. A circle whose newest policy is an older form reads back as nothing ticked:
 * it shares nothing until he saves it again (the server reads only policy.set3).
 */
public final class FactTicks {
  public static final String OP = "policy.set3";

  public final TreeSet<String> parts, off, on;
  public final boolean blocked;
  /** A facts list as signed whose row is not on this phone: only a Save that leaves the lists as they are keeps it. */
  public final String offSha, onSha;
  final boolean unread;

  public FactTicks (Collection<String> parts, Collection<String> off, Collection<String> on, boolean blocked) {
    this(parts, off, on, blocked, null, null, false);
  }

  private FactTicks (Collection<String> parts, Collection<String> off, Collection<String> on, boolean blocked, String offSha, String onSha, boolean unread) {
    this.parts = new TreeSet<>(parts == null ? Collections.emptySet() : parts);
    this.off = new TreeSet<>(off == null ? Collections.emptySet() : off);
    this.on = new TreeSet<>(on == null ? Collections.emptySet() : on);
    this.blocked = blocked;
    this.offSha = offSha;
    this.onSha = onSha;
    this.unread = unread;
  }

  public static FactTicks none () {
    return new FactTicks(null, null, null, false);
  }

  /** Nothing ticked and the marker: anyone on it gets nothing from any circle. */
  public static FactTicks blockedOnes () {
    return new FactTicks(null, null, null, true);
  }

  /** The same choice with [parts], [off] and [on] as given (his edits), the block as it is. */
  public FactTicks with (Collection<String> parts, Collection<String> off, Collection<String> on) {
    boolean same = this.off.equals(new TreeSet<>(off)) && this.on.equals(new TreeSet<>(on));
    return new FactTicks(parts, off, on, blocked, same ? offSha : null, same ? onSha : null, unread);
  }

  public boolean sharesAny () {
    return !blocked && !parts.isEmpty();
  }

  /** Whether a fact of [topic] is in: its topic ticked, not unticked, and a private one only once he ticked it. */
  public boolean has (String topic, String ref, boolean isPrivate) {
    return !blocked && parts.contains(topic) && !off.contains(ref) && (!isPrivate || on.contains(ref));
  }

  @Override public boolean equals (Object o) {
    if (!(o instanceof FactTicks)) return false;
    FactTicks t = (FactTicks) o;
    return parts.equals(t.parts) && off.equals(t.off) && on.equals(t.on) && blocked == t.blocked;
  }

  @Override public int hashCode () {
    return Objects.hash(parts, off, on, blocked);
  }

  @Override public String toString () {
    return "{parts=" + parts + ", off=" + off + ", on=" + on + (blocked ? ", blocked" : "") + "}";
  }

  // ------------------------------------------------------------------------------------------ read back

  /** A refs row's text read as a sorted list of fact refs, each once; null when it is not one. */
  public static List<String> refs (String text) {
    if (text == null) return null;
    try {
      JSONArray a = new JSONArray(text);
      List<String> out = new ArrayList<>();
      for (int i = 0; i < a.length(); i++) {
        if (!(a.get(i) instanceof String)) return null;
        out.add(a.getString(i));
      }
      return new ArrayList<>(new TreeSet<>(out)).equals(out) ? out : null;
    } catch (JSONException e) {
      return null;
    }
  }

  /** The text of a refs row: the refs sorted, each once, as compact JSON. */
  public static String text (Collection<String> refs) {
    return new JSONArray(new ArrayList<>(new TreeSet<>(refs))).toString();
  }

  /**
   * A circle's choice as its newest policy record signs it. An older form (policy.set, policy.set2) or none: nothing
   * ticked, Blocked when it blocks (fail closed, so a Save never drops a block he did not lift). A list whose row is not
   * here reads as empty and is kept by its hash unless he changes the lists ([with]).
   */
  public static FactTicks of (CircleLog log, String circle) {
    Map<String, Object> body = log.policy(circle);
    if (!OP.equals(log.policyOp(circle)) || body == null) return log.blocks(circle) ? blockedOnes() : none();
    if (body.containsKey("blocked")) return blockedOnes();
    List<String> parts = new ArrayList<>();
    if (body.get("parts") instanceof List) for (Object p : (List<?>) body.get("parts")) if (p instanceof String) parts.add((String) p);
    String offSha = body.get("facts_off") instanceof String ? (String) body.get("facts_off") : null;
    String onSha = body.get("facts_on") instanceof String ? (String) body.get("facts_on") : null;
    List<String> off = offSha == null ? Collections.emptyList() : refs(log.text(offSha));
    List<String> on = onSha == null ? Collections.emptyList() : refs(log.text(onSha));
    // a facts_off list that can't be read shares nothing (the server's set3_read): read as nothing ticked
    if (off == null && log.text(offSha) != null) return none();
    return new FactTicks(parts, off == null ? Collections.emptyList() : off, on == null ? Collections.emptyList() : on, false, offSha, onSha, off == null || on == null);
  }

  // ------------------------------------------------------------------------------------------ signed

  /** A policy.set3 leaf for [circle] and the content rows of its lists (hash → row, and hash → text). */
  public static final class Signed {
    public final Map<String, Object> leaf;
    public final Map<String, Map<String, Object>> rows = new LinkedHashMap<>();
    public final Map<String, String> texts = new LinkedHashMap<>();

    Signed (Map<String, Object> leaf) {
      this.leaf = leaf;
    }
  }

  /**
   * The body [choice] signs for [circle]: its topics sorted, each list as the hash of a new row (none: null), or kept by
   * its signed hash when a row of it is not on this phone and he did not change the lists. Blocked: the marker, nothing
   * ticked.
   */
  public static Signed sign (CircleLog log, String circle, FactTicks choice) {
    // a list he changed whose signed row is not here: what it left out is not known, so it is never signed over
    if (choice.unread && !choice.blocked && choice.offSha == null && choice.onSha == null) throw new IllegalArgumentException("a facts list that is not on this phone");
    Map<String, Map<String, Object>> rows = new LinkedHashMap<>();
    Map<String, String> texts = new LinkedHashMap<>();
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("circle", circle);
    if (choice.blocked) {
      body.put("parts", new ArrayList<>());
      body.put("facts_off", null);
      body.put("facts_on", null);
      body.put("blocked", true);
    } else {
      body.put("parts", new ArrayList<Object>(choice.parts));
      body.put("facts_off", list(choice.off, choice.offSha, choice.unread, rows, texts));
      body.put("facts_on", list(choice.on, choice.onSha, choice.unread, rows, texts));
    }
    Signed s = new Signed(Circles.change(log, "release", OP, "policy:" + circle, body));
    s.rows.putAll(rows);
    s.texts.putAll(texts);
    return s;
  }

  private static String list (TreeSet<String> refs, String signed, boolean unread, Map<String, Map<String, Object>> rows, Map<String, String> texts) {
    // as signed: the same hash (a row not on this phone is kept as it is)
    if (unread && signed != null) return signed;
    if (refs.isEmpty()) return null;
    String text = text(refs);
    Map.Entry<String, Map<String, Object>> c = CircleLog.newContent(text);
    rows.put(c.getKey(), c.getValue());
    texts.put(c.getKey(), text);
    return c.getKey();
  }
}
