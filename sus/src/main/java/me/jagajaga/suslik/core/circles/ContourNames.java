/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import me.jagajaga.suslik.core.Contours;

/**
 * The contours' names that wait for his signature (docs/API.md "A contour's name"). Nobody signed the names the Memory
 * page uses, so a circle takes a contour only under the name he confirmed here. A contour renamed in Memory keeps its
 * signed name until he confirms the new one. A contour that is in no contours.set yet brings that list with it, in the
 * same envelope: desk-core takes a name only for a contour he signed. A part Suslik made (the parts job) comes with
 * its kind, which is signed in that list beside its first name, so his one Confirm leaves no part without a kind (the
 * owner: "no-one will label anything, do that automatically").
 */
public final class ContourNames {
  public static final String OP = "contour.name";

  /** A name waiting: the contour, the name exactly as its row shows it (which is what is signed), and the signed one. */
  public static final class Waiting {
    public final String id, name;
    /** The signed name it would take the place of, or null for a contour with none. */
    public final String signed;
    /** Memory's contour, for one in no contours.set yet; null for one that is in it. */
    public final Contours.Contour added;
    /**
     * The kind signed with its first name: the parts job's, for a part whose name was never signed and whose signed
     * row has no kind (he can't have set one: a kind is set only on a part with a signed name); null otherwise.
     */
    public final String kind;

    Waiting (String id, String name, String signed, Contours.Contour added, String kind) {
      this.id = id;
      this.name = name;
      this.signed = signed;
      this.added = added;
      this.kind = kind;
    }

    /** A part whose name was never signed: one Suslik found, or one he added in Memory. */
    public boolean isNew () {
      return signed == null;
    }

    public boolean neverOut () {
      return added != null && on(added, Contours.NEVER_OUT);
    }
  }

  private final CircleLog log;
  public final List<Waiting> waiting;

  /**
   * [listed]: GET /api/v1/trust-circles' `contours` (each with Memory's name as `unsigned_name`); [memory]: the Memory
   * page's contours, or null when they are not here; [going]: the contours whose name is signed and on its way ({@link
   * #going}). A name with nothing readable in it is not offered, nor a contour he can't put in the list now.
   */
  public ContourNames (CircleLog log, JSONArray listed, List<Contours.Contour> memory, Set<String> going) {
    this.log = log;
    Map<String, Contours.Contour> page = new LinkedHashMap<>();
    if (memory != null) for (Contours.Contour c : memory) page.put(c.id, c);
    Map<String, String> names = new LinkedHashMap<>();
    for (int i = 0; listed != null && i < listed.length(); i++) {
      JSONObject c = listed.optJSONObject(i);
      if (c == null || !(c.opt("id") instanceof String)) continue;
      String id = (String) c.opt("id");
      names.put(id, c.opt("unsigned_name") instanceof String ? (String) c.opt("unsigned_name") : null);
    }
    for (Contours.Contour c : page.values()) if (names.get(c.id) == null) names.put(c.id, c.name);
    Map<String, Map<String, Object>> signed = log.contours();
    List<Waiting> out = new ArrayList<>();
    for (Map.Entry<String, String> e : names.entrySet()) {
      String id = e.getKey(), name = AskText.line(e.getValue()), was = AskText.line(log.contourName(id));
      Map<String, Object> in = signed.get(id);
      if (name.isEmpty() || name.equals(was) || going.contains(id)) continue;
      if (in == null ? page.get(id) == null : Boolean.TRUE.equals(in.get("deleted"))) continue;
      Contours.Contour mem = page.get(id);
      String kind = was.isEmpty() && (in == null || !in.containsKey("kind")) && mem != null && Ticks.kinds("part").contains(mem.kind) ? mem.kind : null;
      out.add(new Waiting(id, name, was.isEmpty() ? null : was, in == null ? mem : null, kind));
    }
    waiting = Collections.unmodifiableList(out);
  }

  /** Whether some name that waits brings the contours' list with it (a new part, or a kind): then they are all confirmed in one save. */
  public boolean addsToList () {
    for (Waiting w : waiting) if (w.added != null || w.kind != null) return true;
    return false;
  }

  /** The parts Suslik found that wait: those whose first name comes with the parts job's kind (never his own parts). */
  public int found () {
    int n = 0;
    for (Waiting w : waiting) if (w.kind != null) n++;
    return n;
  }

  /**
   * [names] in one envelope: their contour.name leaves first, since desk-core takes an envelope's op from its first
   * leaf, then the contours.set that holds every contour he signed, as he signed it, and the added ones as Memory has them.
   */
  public Save save (List<Waiting> names) {
    if (names.isEmpty()) throw new IllegalArgumentException("a name that does not wait");
    Map<Circles.Named, String> texts = new LinkedHashMap<>();
    Save s = Save.contourNames(leaves(names, texts));
    for (Map.Entry<Circles.Named, String> t : texts.entrySet()) s.text(t.getKey(), t.getValue());
    return s;
  }

  /** The names that wait for [topics] whose name was never signed: a circle's Save signs them with it. */
  public List<Waiting> unsignedOf (java.util.Collection<String> topics) {
    List<Waiting> out = new ArrayList<>();
    for (Waiting w : waiting) if (w.isNew() && topics.contains(w.id)) out.add(w);
    return out;
  }

  /**
   * [names]' contour.name leaves alone, each name's row and text into [texts]: what a circle's Save carries (its routes
   * take contour.name beside policy.set3, not the contours' list).
   */
  public List<Map<String, Object>> nameLeaves (List<Waiting> names, Map<Circles.Named, String> texts) {
    if (!waiting.containsAll(names)) throw new IllegalArgumentException("a name that does not wait");
    List<Map<String, Object>> leaves = new ArrayList<>();
    for (Waiting w : names) {
      Circles.Named n = Circles.contourName(log, w.id, w.name);
      leaves.add(n.leaf);
      texts.put(n, w.name);
    }
    return leaves;
  }

  /**
   * [names]' leaves: their contour.name leaves, then the contours.set when one of them joins the list or brings its kind;
   * each name's row and text into [texts].
   */
  public List<Map<String, Object>> leaves (List<Waiting> names, Map<Circles.Named, String> texts) {
    if (!waiting.containsAll(names)) throw new IllegalArgumentException("a name that does not wait");
    List<Map<String, Object>> leaves = new ArrayList<>(), list = new ArrayList<>();
    for (Map<String, Object> c : log.contours().values()) list.add(new LinkedHashMap<>(c));
    boolean added = false;
    for (Waiting w : names) {
      Circles.Named n = Circles.contourName(log, w.id, w.name);
      leaves.add(n.leaf);
      texts.put(n, w.name);
      if (w.added != null) {
        added = true;
        Map<String, Object> r = row(w.added);
        if (w.kind != null) r.put("kind", w.kind);
        list.add(r);
      } else if (w.kind != null) {
        added = true;
        for (Map<String, Object> r : list) if (w.id.equals(r.get("id"))) r.put("kind", w.kind);
      }
    }
    if (added) leaves.add(Circles.contoursSet(log, list));
    return leaves;
  }

  /** A contour of the Memory page as contours.set holds it. */
  public static Map<String, Object> row (Contours.Contour c) {
    return Circles.m("id", c.id, "version", (long) c.version, "never_out", on(c, Contours.NEVER_OUT), "quotable_ok", on(c, Contours.QUOTABLE_OK),
      "separate_storage", false, "deleted", false);
  }

  private static boolean on (Contours.Contour c, String flag) {
    Contours.Flag f = c.flag(flag);
    return f != null && f.on;
  }

  /** The contours whose name is already signed in one of [writes], which waits or is on its way: not asked for again. */
  public static Set<String> going (List<Circles.Write> writes) {
    Set<String> out = new HashSet<>();
    for (Circles.Write w : writes) for (String o : w.objects()) if (o.startsWith("changes:contour:")) out.add(o.substring("changes:contour:".length()));
    return out;
  }
}
