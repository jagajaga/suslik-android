/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * A circle's choice and its signed records, both ways, by the circles registry (jagajaga/suslik frontdesk/ticks.py over
 * frontdesk/circle_parts.json, vendored byte for byte as circles/circle_parts.json; TicksTest checks it against the
 * shared vectors' `table` and every case of ticks.json). The app takes the registry from its own build, never from a
 * server answer: a server that could change it could make a level mean more than he saw.
 *
 * A circle is a set of his data and a set of people. Its choice is a level for each kind of data that has one level
 * (availability, whereabouts, contact details) and a level for each of his own parts (his contours: a job, a hobby, a
 * family group) that is on; every part left out is off. Only levels the server enforces are ever signed ([#cap]).
 */
public final class Ticks {
  private Ticks () { }

  /** A part is one of his contours. */
  public static final String PART_PREFIX = "ct_";
  /** Cells that release nothing. */
  static final Set<String> NONE = Proto.set("ask", "off", "never");
  public static final String ASK = "ask", OFF = "off";

  /** This choice makes no body: an unknown kind or level, or a part that is gone or never shared. */
  public static final class TickError extends IllegalArgumentException {
    TickError (String why) {
      super(why);
    }
  }

  /** One level of a kind: its number (1 the coarsest), whether the server keeps to it, what it lets go. */
  public static final class Level {
    public final int n;
    public final boolean enforced;
    final Map<String, String> grants;

    Level (int n, boolean enforced, Map<String, String> grants) {
      this.n = n;
      this.enforced = enforced;
      this.grants = grants;
    }
  }

  /** A choice: each kind of one level at a level or a cell, each part that is on at its level. Values: Long or String. */
  public static final class Choice {
    public final Map<String, Object> levels, parts;
    /**
     * The Blocked marker: he marked this circle Blocked, and anyone on it gets nothing from any circle (the body's
     * `"blocked": true`). Only a circle that shares nothing may carry it. Without it a circle that shares nothing just
     * shares nothing.
     */
    public final boolean blocked;

    public Choice (Map<String, Object> levels, Map<String, Object> parts) {
      this(levels, parts, false);
    }

    public Choice (Map<String, Object> levels, Map<String, Object> parts, boolean blocked) {
      this.levels = new LinkedHashMap<>(levels == null ? Collections.emptyMap() : levels);
      this.parts = new TreeMap<>(parts == null ? Collections.emptyMap() : parts);
      this.blocked = blocked;
    }

    public Choice copy () {
      return new Choice(levels, parts, blocked);
    }

    /** Whether anything is on: a kind at a level, or a part. */
    public boolean sharesAny () {
      for (Object v : levels.values()) if (on(v)) return true;
      for (Object v : parts.values()) if (on(v)) return true;
      return false;
    }

    @Override public boolean equals (Object o) {
      return o instanceof Choice && levels.equals(((Choice) o).levels) && parts.equals(((Choice) o).parts) && blocked == ((Choice) o).blocked;
    }

    @Override public int hashCode () {
      return (levels.hashCode() * 31 + parts.hashCode()) * 2 + (blocked ? 1 : 0);
    }

    @Override public String toString () {
      return "{levels=" + levels + ", parts=" + parts + (blocked ? ", blocked" : "") + "}";
    }
  }

  // ------------------------------------------------------------------------------------------ the registry

  private static volatile JSONObject table;

  /** The registry as this build has it. */
  public static JSONObject table () {
    JSONObject t = table;
    if (t != null) return t;
    try (InputStream in = Ticks.class.getClassLoader().getResourceAsStream("circles/circle_parts.json")) {
      if (in == null) throw new IllegalStateException("the circles registry is not in the build");
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] b = new byte[8192];
      for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
      t = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
    } catch (IOException | JSONException e) {
      throw new IllegalStateException(e);
    }
    table = t;
    return t;
  }

  public static long version () {
    return table().optLong("version");
  }

  /** The kinds of data, in the registry's order: [per] "kind" (one level a circle), "part" (a level a part), or null for all. */
  public static List<String> kinds (String per) {
    List<String> out = new ArrayList<>();
    JSONArray ks = table().optJSONArray("kinds");
    for (int i = 0; i < ks.length(); i++) {
      JSONObject k = ks.optJSONObject(i);
      if (per == null || per.equals(k.optString("per"))) out.add(k.optString("id"));
    }
    return out;
  }

  private static JSONObject kind (String id) {
    JSONArray ks = table().optJSONArray("kinds");
    for (int i = 0; i < ks.length(); i++) if (id.equals(ks.optJSONObject(i).optString("id"))) return ks.optJSONObject(i);
    throw new TickError("no kind " + id);
  }

  /** A kind's levels, coarsest first. */
  public static List<Level> levels (String kindId) {
    JSONArray ls = kind(kindId).optJSONArray("levels");
    List<Level> out = new ArrayList<>();
    for (int i = 0; i < ls.length(); i++) {
      JSONObject l = ls.optJSONObject(i);
      out.add(new Level(l.optInt("n"), l.optBoolean("enforced"), grants(l.optJSONObject("grants"))));
    }
    return out;
  }

  private static Map<String, String> grants (JSONObject g) {
    Map<String, String> out = new LinkedHashMap<>();
    if (g == null) return out;
    for (Iterator<String> it = g.keys(); it.hasNext(); ) {
      String k = it.next();
      out.put(k, g.optString(k));
    }
    return out;
  }

  /**
   * The levels a part of a kind not known yet may have: up to the finest any part kind has, enforced only where every
   * part kind enforces that level (they enforce theirs alike).
   */
  static List<Level> partLevels () {
    List<List<Level>> ks = new ArrayList<>();
    int most = 0;
    for (String k : kinds("part")) {
      ks.add(levels(k));
      most = Math.max(most, levels(k).size());
    }
    List<Level> out = new ArrayList<>();
    for (int n = 1; n <= most; n++) {
      boolean on = true;
      for (List<Level> x : ks) on &= x.size() >= n && x.get(n - 1).enforced;
      out.add(new Level(n, on, on ? ks.get(0).get(n - 1).grants : Collections.emptyMap()));
    }
    return out;
  }

  /** A part's kind as his newest contours.set says it; null when it has none the registry knows. */
  public static String partKind (String part, Map<String, Map<String, Object>> contours) {
    Map<String, Object> c = contours == null ? null : contours.get(part);
    Object k = c == null ? null : c.get("kind");
    return k instanceof String && kinds("part").contains(k) ? (String) k : null;
  }

  /** The levels [part] may have: its kind's, or for a part of no known kind what every part kind keeps to alike. */
  public static List<Level> levelsOf (String part, Map<String, Map<String, Object>> contours) {
    String k = partKind(part, contours);
    return k != null ? levels(k) : partLevels();
  }

  /** Whether [part] may be on in a circle: it is in his contours, not deleted and not marked never shared. */
  public static boolean shareable (String part, Map<String, Map<String, Object>> contours) {
    Map<String, Object> c = contours == null ? null : contours.get(part);
    return c != null && !Boolean.TRUE.equals(c.get("deleted")) && !Boolean.TRUE.equals(c.get("never_out"));
  }

  // ------------------------------------------------------------------------------------------ choices and bodies

  private static boolean num (Object v) {
    return v instanceof Long || v instanceof Integer;
  }

  /** The finest enforced level at or below [v]; a cell that releases nothing stays what it is (`never` falls back while it is not enforced). */
  static Object cap (List<Level> levels, Object v) {
    JSONObject cells = table().optJSONObject("cells");
    if (v instanceof String && cells.has((String) v)) {
      JSONObject c = cells.optJSONObject((String) v);
      return c.optBoolean("enforced") ? v : c.optString("until");
    }
    if (!num(v) || ((Number) v).longValue() < 1 || ((Number) v).longValue() > levels.size()) throw new TickError("no level " + v);
    long n = ((Number) v).longValue();
    long best = 0;
    for (Level l : levels) if (l.enforced && l.n <= n) best = Math.max(best, l.n);
    return best == 0 ? ASK : (Object) best;
  }

  /** The choice as it is signed: each cell capped to what the server enforces, a part by its kind's levels. */
  public static Choice effective (Choice choice, Map<String, Map<String, Object>> contours) {
    Map<String, Object> levels = new LinkedHashMap<>();
    for (String k : kinds("kind")) levels.put(k, cap(levels(k), choice.levels.containsKey(k) ? choice.levels.get(k) : ASK));
    Map<String, Object> parts = new TreeMap<>();
    for (Map.Entry<String, Object> e : choice.parts.entrySet()) {
      if (e.getKey() == null || !e.getKey().startsWith(PART_PREFIX)) throw new TickError("no part " + e.getKey());
      Object c = cap(levelsOf(e.getKey(), contours), e.getValue());
      parts.put(e.getKey(), ASK.equals(c) ? OFF : c);
    }
    for (String k : choice.levels.keySet()) if (!kinds("kind").contains(k)) throw new TickError("no kind " + k);
    Choice eff = new Choice(levels, parts, choice.blocked);
    if (eff.blocked && eff.sharesAny()) throw new TickError("a Blocked circle shares nothing");
    return eff;
  }

  /** The policy.set2 body [choice] signs for [circle]: the levels themselves, capped, and only the parts that are on. */
  public static Map<String, Object> set2Body (String circle, Choice choice, Map<String, Map<String, Object>> contours) {
    Choice eff = effective(choice, contours);
    Map<String, Object> on = new TreeMap<>();
    for (Map.Entry<String, Object> e : eff.parts.entrySet()) if (!NONE.contains(e.getValue())) on.put(e.getKey(), e.getValue());
    for (String p : on.keySet()) if (!shareable(p, contours)) throw new TickError(p + " cannot be shared");
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("circle", circle);
    body.put("kinds", new LinkedHashMap<>(eff.levels));
    body.put("parts", on);
    body.put("registry", version());
    // the Blocked marker, only on the circle he marked so: every other body stays as it was
    if (eff.blocked) body.put("blocked", true);
    return body;
  }

  private static final Set<String> SET2_KEYS = Proto.set("circle", "kinds", "parts", "registry");
  private static final Set<String> SET2_BLOCKED_KEYS = Proto.set("circle", "kinds", "parts", "registry", "blocked");

  /**
   * A policy.set2 body as every reader takes it with the contours as they are now, or null when it is not one: its
   * keys, a level for every kind and part, every kind and level the registry's, every part one of his contours. A part
   * whose kind changed since he signed may have fewer levels now: its finest, never more.
   */
  public static Choice read (Object body, Map<String, Map<String, Object>> contours) {
    if (!(body instanceof Map)) return null;
    Map<?, ?> b = (Map<?, ?>) body;
    boolean blocked = b.keySet().equals(SET2_BLOCKED_KEYS);
    // the marker is `true` or absent: `false`, or anything else there, is no body the app reads
    if (blocked && !Boolean.TRUE.equals(b.get("blocked"))) return null;
    if (!blocked && !b.keySet().equals(SET2_KEYS) || !(b.get("circle") instanceof String) || !(b.get("kinds") instanceof Map) || !(b.get("parts") instanceof Map)
      || !num(b.get("registry"))) return null;
    Map<String, Object> kinds = new LinkedHashMap<>(), parts = new TreeMap<>();
    for (Map.Entry<?, ?> e : ((Map<?, ?>) b.get("kinds")).entrySet()) {
      if (!(e.getKey() instanceof String)) return null;
      kinds.put((String) e.getKey(), e.getValue());
    }
    for (Map.Entry<?, ?> e : ((Map<?, ?>) b.get("parts")).entrySet()) {
      if (!(e.getKey() instanceof String)) return null;
      String p = (String) e.getKey();
      Object v = e.getValue();
      if (num(v) && ((Number) v).longValue() >= 1) v = Math.min(((Number) v).longValue(), (long) levelsOf(p, contours).size());
      parts.put(p, v);
    }
    try {
      return effective(new Choice(kinds, parts, blocked), contours);
    } catch (TickError e) {
      return null;
    }
  }

  /** What a policy.set2 record lets go, as every reader derives it: each intent's precision, the parts on (each shareable). */
  public static final class Derived {
    public final Map<String, String> intents;
    public final List<String> contours;
    public final Map<String, Object> parts, kinds;

    Derived (Map<String, String> intents, List<String> contours, Map<String, Object> parts, Map<String, Object> kinds) {
      this.intents = intents;
      this.contours = contours;
      this.parts = parts;
      this.kinds = kinds;
    }

    /** As a policy.set body reads (circle, contours, intents), for the app's readers of the old form. */
    public Map<String, Object> asPolicy (String circle) {
      Map<String, Object> in = new LinkedHashMap<>();
      for (Map.Entry<String, String> e : intents.entrySet()) if (!"none".equals(e.getValue())) in.put(e.getKey(), e.getValue());
      Map<String, Object> out = new LinkedHashMap<>();
      out.put("circle", circle);
      out.put("contours", new ArrayList<Object>(contours));
      out.put("intents", in);
      out.put("trip_lead_days", table().optLong("trip_lead_days"));
      out.put("quotes_auto", table().optBoolean("quotes_auto"));
      return out;
    }
  }

  /** The intents a policy may name, in the senders' order (render.py's LADDER without "other"). */
  static List<String> policyIntents () {
    return new ArrayList<>(Signing.LADDER.keySet());
  }

  private static int rank (String intent, Object precision) {
    List<String> l = Signing.LADDER.get(intent);
    int i = l == null || !(precision instanceof String) ? -1 : l.indexOf(precision);
    return Math.max(i, 0);
  }

  /** intent → the finest precision any enforced cell of [eff] grants it. */
  private static Map<String, String> grantsOf (Choice eff) {
    List<Map<String, String>> sources = new ArrayList<>();
    for (Map.Entry<String, Object> e : eff.levels.entrySet()) {
      if (NONE.contains(e.getValue())) continue;
      for (Level l : levels(e.getKey())) if (num(e.getValue()) && l.n == ((Number) e.getValue()).longValue()) sources.add(l.grants);
    }
    List<Level> pl = new ArrayList<>();
    for (Level l : partLevels()) if (l.enforced) pl.add(l);
    for (Object v : eff.parts.values()) {
      if (NONE.contains(v) || !num(v)) continue;
      Level best = null;
      for (Level l : pl) if (l.n <= ((Number) v).longValue() && (best == null || l.n > best.n)) best = l;
      if (best != null) sources.add(best.grants);
    }
    Map<String, String> out = new LinkedHashMap<>();
    for (Map<String, String> g : sources) for (Map.Entry<String, String> e : g.entrySet()) {
      if (!out.containsKey(e.getKey()) || rank(e.getKey(), e.getValue()) > rank(e.getKey(), out.get(e.getKey()))) out.put(e.getKey(), e.getValue());
    }
    return out;
  }

  /**
   * What a policy.set2 record means: each intent at the precision its levels grant, the parts that are on and still
   * shareable. A body it cannot read lets nothing go; it never falls back to an older record of the circle.
   */
  public static Derived derive (Object body, Map<String, Map<String, Object>> contours) {
    Choice eff = read(body, contours);
    Map<String, String> intents = new LinkedHashMap<>();
    if (eff == null) {
      for (String i : policyIntents()) intents.put(i, "none");
      return new Derived(intents, Collections.emptyList(), Collections.emptyMap(), Collections.emptyMap());
    }
    Map<String, Object> parts = new TreeMap<>();
    for (Map.Entry<String, Object> e : eff.parts.entrySet()) if (!NONE.contains(e.getValue()) && shareable(e.getKey(), contours)) parts.put(e.getKey(), e.getValue());
    Map<String, String> g = grantsOf(new Choice(eff.levels, parts));
    for (String i : policyIntents()) intents.put(i, g.containsKey(i) ? g.get(i) : "none");
    return new Derived(intents, new ArrayList<>(parts.keySet()), parts, eff.levels);
  }

  /**
   * The coarsest enforced level that grants at least what [intents] let go of this kind's intents (rounded up: a circle
   * in the old form never reads back as telling less than goes); `ask` when nothing of it goes.
   */
  private static Object covering (List<Level> levels, Map<String, Object> intents) {
    List<Level> on = new ArrayList<>();
    for (Level l : levels) if (l.enforced) on.add(l);
    Set<String> mine = new java.util.LinkedHashSet<>();
    for (Level l : on) mine.addAll(l.grants.keySet());
    boolean any = false;
    for (String i : mine) any |= rank(i, intents.get(i)) > 0;
    if (on.isEmpty() || !any) return ASK;
    for (Level l : on) {
      boolean covers = true;
      for (String i : mine) covers &= rank(i, intents.get(i)) <= rank(i, l.grants.containsKey(i) ? l.grants.get(i) : "none");
      if (covers) return (long) l.n;
    }
    return (long) on.get(on.size() - 1).n;
  }

  /**
   * A circle's newest policy record read back into a choice: a policy.set2 as signed ([read]); a policy.set (the old
   * form) each kind at the coarsest enforced level that covers what it lets go, each contour it names at the part level
   * that covers it; nothing signed yet, everything Ask me and every part off. One that blocks ([blocks]) reads back
   * marked Blocked, whichever form it was signed in (ticks.readback), so signing back what is read keeps the block: only
   * unticking Blocked ends it. The marker goes only into a policy.set2 body; desk-core refuses it in a policy.set.
   */
  public static Choice ticksOf (String op, Map<String, Object> policy, Map<String, Map<String, Object>> contours) {
    // a circle of ticked facts (policy.set3): no kind, each ticked topic on
    if (FactTicks.OP.equals(op)) {
      Map<String, Object> parts = new TreeMap<>();
      boolean blocked = blocks(op, policy);
      if (!blocked && policy != null && policy.get("parts") instanceof List) for (Object p : (List<?>) policy.get("parts")) if (p instanceof String) parts.put((String) p, 1L);
      return new Choice(null, parts, blocked);
    }
    if ("policy.set2".equals(op)) {
      Choice c = read(policy, contours);
      // a body desk-core would have refused reads back as nothing ticked, marked Blocked when it blocks (a marker that
      // is not `true`, or beside a tick), as ticks_of reads it: fail closed, so a Save never drops that block
      return c != null ? c : effective(new Choice(null, null, blocks(op, policy)), contours);
    }
    Map<String, Object> intents = new LinkedHashMap<>();
    if (policy != null && policy.get("intents") instanceof Map) for (Map.Entry<?, ?> e : ((Map<?, ?>) policy.get("intents")).entrySet()) intents.put(String.valueOf(e.getKey()), e.getValue());
    Map<String, Object> levels = new LinkedHashMap<>();
    for (String k : kinds("kind")) levels.put(k, covering(levels(k), intents));
    Object held = covering(partLevels(), intents);
    if (ASK.equals(held) && rank("whereabouts", intents.get("whereabouts")) > 0) {
      for (Level l : partLevels()) if (l.enforced) { held = (long) l.n; break; }
    }
    Map<String, Object> parts = new TreeMap<>();
    if (policy != null && policy.get("contours") instanceof List) for (Object c : (List<?>) policy.get("contours")) {
      if (c instanceof String) parts.put((String) c, ASK.equals(held) ? OFF : held);
    }
    return new Choice(levels, parts, blocks(op, policy));
  }

  /**
   * The level a kind of one level a circle ([kinds] "kind") takes when he switches it on: its most detailed level the
   * server keeps to (availability: 2, "segments"), never one it does not enforce. [ASK] when it has none yet: there is
   * nothing to switch on.
   */
  public static Object kindOn (String kind) {
    long best = 0;
    for (Level l : levels(kind)) if (l.enforced) best = Math.max(best, l.n);
    return best == 0 ? ASK : (Object) best;
  }

  /** The level a part takes when he switches it on: the level the registry proposes for its kind, else the coarsest. */
  public static Object partOn (String part, Map<String, Map<String, Object>> contours) {
    String k = partKind(part, contours);
    JSONObject pr = k == null ? null : table().optJSONObject("proposals").optJSONObject(k);
    Object v = pr != null ? (Object) pr.optLong("own") : (Object) 1L;
    Object c = cap(levelsOf(part, contours), v);
    return ASK.equals(c) ? OFF : c;
  }

  public static final String PROPOSAL_PREFIX = "pp_";

  /**
   * The circles Suslik proposes from his own parts (ticks.proposals, for the demo's server; the app signs what a real
   * server offers, checked by {@link #set2Body}): one per part whose kind the registry's `proposals` lists, that part
   * alone at its kind's `own` level, the kind levels the registry sets; never for a part of no kind, never shared,
   * deleted, already on alone in a circle ([taken]) or deleted as a proposal ([dismissed]). Each is
   * {id, part, kind, ticks: Choice}. Sorted by the registry's kinds, then by part.
   */
  public static List<Map<String, Object>> proposals (Map<String, Map<String, Object>> contours, java.util.Collection<String> taken, java.util.Collection<String> dismissed) {
    JSONObject pr = table().optJSONObject("proposals");
    List<String> order = kinds("part");
    List<Map<String, Object>> out = new ArrayList<>();
    for (String cid : new java.util.TreeSet<>(contours.keySet())) {
      String kind = partKind(cid, contours);
      String pid = PROPOSAL_PREFIX + cid;
      if (kind == null || !pr.has(kind) || !cid.startsWith(PART_PREFIX) || !shareable(cid, contours) || taken.contains(cid) || dismissed.contains(pid)) continue;
      JSONObject x = pr.optJSONObject(kind);
      Map<String, Object> levels = new LinkedHashMap<>();
      JSONObject lv = x.optJSONObject("levels");
      for (Iterator<String> it = lv.keys(); it.hasNext(); ) {
        String k = it.next();
        Object v = lv.opt(k);
        levels.put(k, v instanceof Number ? (Object) ((Number) v).longValue() : v);
      }
      Map<String, Object> parts = new TreeMap<>();
      parts.put(cid, x.optLong("own"));
      Map<String, Object> one = new LinkedHashMap<>();
      one.put("id", pid);
      one.put("part", cid);
      one.put("kind", kind);
      one.put("ticks", effective(new Choice(levels, parts), contours));
      out.add(one);
    }
    out.sort((a, b) -> {
      int k = Integer.compare(order.indexOf(a.get("kind")), order.indexOf(b.get("kind")));
      return k != 0 ? k : ((String) a.get("part")).compareTo((String) b.get("part"));
    });
    return out;
  }

  /** A choice as an answer has it ({levels, parts}: a proposal's `ticks`); null when it is not one. */
  public static Choice choiceOf (JSONObject o) {
    if (o == null || !(o.opt("levels") instanceof JSONObject) || !(o.opt("parts") instanceof JSONObject)) return null;
    // the marker is `true` or left out (ticks.blocked_refusals)
    if (o.has("blocked") && !Boolean.TRUE.equals(o.opt("blocked"))) return null;
    Map<String, Object> levels = new LinkedHashMap<>(), parts = new TreeMap<>();
    for (String[] side : new String[][] {{"levels"}, {"parts"}}) {
      JSONObject x = o.optJSONObject(side[0]);
      Map<String, Object> to = "levels".equals(side[0]) ? levels : parts;
      for (Iterator<String> it = x.keys(); it.hasNext(); ) {
        String k = it.next();
        Object v = x.opt(k);
        if (v instanceof Number && ((Number) v).doubleValue() == ((Number) v).longValue()) to.put(k, ((Number) v).longValue());
        else if (v instanceof String) to.put(k, v);
        else return null;
      }
    }
    return new Choice(levels, parts, o.has("blocked"));
  }

  /** Whether [v] lets something go (a level, not ask, off or never). */
  public static boolean on (Object v) {
    return v != null && !NONE.contains(v);
  }

  /**
   * Whether a circle's policy record, as signed, blocks: anyone on it gets nothing from ANY circle, however many others
   * they are in (sender.blocked_by, ticks.blocks). A policy.set2 blocks only with the Blocked marker (a circle he
   * marked Blocked); one that shares nothing without it just shares nothing. Any `blocked` key is taken as the marker,
   * whatever its value or the rest (fail closed: desk-core takes only `true` with nothing on, so others were refused).
   * A policy.set (the old form, signed before the marker) still blocks when it shares nothing, until he saves it again.
   */
  public static boolean blocks (String op, Object body) {
    if (FactTicks.OP.equals(op) || "policy.set2".equals(op)) return body instanceof Map && ((Map<?, ?>) body).containsKey("blocked");
    // an old form that carries a marker (desk-core refuses it) blocks too, as ticks.blocks reads it: fail closed
    return "policy.set".equals(op) && (body instanceof Map && ((Map<?, ?>) body).containsKey("blocked") || sharesNothing(op, body));
  }

  /**
   * Whether a circle's policy record, as signed, turns nothing on (ticks.shares_nothing): a policy.set2 whose every
   * kind and part is at a cell that releases nothing, or a policy.set with no intent above `none` and no contour.
   * Read from the body as he signed it; a body of another shape shares nothing either (every reader releases nothing).
   */
  public static boolean sharesNothing (String op, Object body) {
    if (!(body instanceof Map)) return false;
    Map<?, ?> b = (Map<?, ?>) body;
    if ("policy.set2".equals(op)) {
      if (!(b.get("kinds") instanceof Map) || !(b.get("parts") instanceof Map)) return false;
      List<Object> all = new ArrayList<>(((Map<?, ?>) b.get("kinds")).values());
      all.addAll(((Map<?, ?>) b.get("parts")).values());
      for (Object v : all) if (!(v instanceof String) || !NONE.contains(v)) return false;
      return true;
    }
    if ("policy.set".equals(op)) {
      Object intents = b.get("intents"), contours = b.get("contours");
      boolean none = intents == null;
      if (intents instanceof Map) {
        none = true;
        for (Object v : ((Map<?, ?>) intents).values()) none &= "none".equals(v);
      }
      return none && (contours == null || contours instanceof List && ((List<?>) contours).isEmpty());
    }
    return false;
  }

  /**
   * The policy.set body (the old form) of [choice] (ticks.policy_body): its parts that are on, each intent at what its
   * cells grant, the registry's lead and quotes setting and version. A part that is gone or never shared cannot be on.
   */
  public static Map<String, Object> policyBody (String circle, Choice choice, Map<String, Map<String, Object>> contours) {
    Choice eff = effective(choice, null);
    List<String> on = new ArrayList<>();
    for (Map.Entry<String, Object> e : eff.parts.entrySet()) if (!NONE.contains(e.getValue())) on.add(e.getKey());
    Collections.sort(on);
    for (String p : on) if (!shareable(p, contours)) throw new TickError(p + " cannot be shared");
    Map<String, String> g = grantsOf(eff);
    Map<String, Object> intents = new LinkedHashMap<>();
    for (String i : policyIntents()) intents.put(i, g.containsKey(i) ? g.get(i) : "none");
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("circle", circle);
    body.put("contours", new ArrayList<Object>(on));
    body.put("intents", intents);
    body.put("trip_lead_days", table().optLong("trip_lead_days"));
    body.put("quotes_auto", table().optBoolean("quotes_auto"));
    body.put("registry", version());
    return body;
  }

  /** The intents an Automatic circle may answer by itself, in the registry's order. */
  public static List<String> automaticIntents () {
    List<String> out = new ArrayList<>();
    JSONArray a = table().optJSONArray("automatic");
    for (int i = 0; a != null && i < a.length(); i++) out.add(a.optString(i));
    return out;
  }

  /** One auto_switch.set body per automatic intent (ticks.auto_bodies): on where Automatic is picked and a cell grants it. */
  public static List<Map<String, Object>> autoBodies (String circle, Choice choice, boolean automatic) {
    Map<String, String> g = grantsOf(effective(choice, null));
    List<Map<String, Object>> out = new ArrayList<>();
    for (String i : automaticIntents()) {
      Map<String, Object> b = new LinkedHashMap<>();
      b.put("circle", circle);
      b.put("intent", i);
      b.put("on", automatic && g.containsKey(i) && !"none".equals(g.get(i)));
      out.add(b);
    }
    return out;
  }

  private static boolean switchesMatch (Choice tk, Map<String, Boolean> auto) {
    boolean automatic = false;
    for (String i : automaticIntents()) automatic |= Boolean.TRUE.equals(auto.get(i));
    Map<String, Boolean> want = new LinkedHashMap<>();
    for (Map<String, Object> b : autoBodies("", tk, automatic)) want.put((String) b.get("intent"), (Boolean) b.get("on"));
    Set<String> all = new java.util.HashSet<>(auto.keySet());
    all.addAll(want.keySet());
    for (String i : all) if (Boolean.TRUE.equals(auto.get(i)) != Boolean.TRUE.equals(want.get(i))) return false;
    return true;
  }

  /**
   * "ticks" when a circle's records are exactly what their own read-back signs, "old" when he must check and save again
   * (ticks.form_of): a precision no level makes, a part gone or never shared, the old lead or quotes setting, a switch
   * the cells would not set, a policy.set saved before the registry, or one that shares nothing (it blocks until saved
   * again, marked or not). No policy and no switch on: nothing to migrate.
   * [auto]: the circle's switches as signed (intent → on).
   */
  public static String formOf (String op, Map<String, Object> policy, Map<String, Boolean> auto, Map<String, Map<String, Object>> contours) {
    if (policy == null) return auto.containsValue(Boolean.TRUE) ? "old" : "ticks";
    if (FactTicks.OP.equals(op)) return "ticks";
    Choice tk = ticksOf(op, policy, contours);
    if ("policy.set2".equals(op)) return switchesMatch(tk, auto) ? "ticks" : "old";
    // an old-form list that shares nothing blocks until he saves it again, as Blocked or as sharing nothing: he decides
    if (blocks(op, policy)) return "old";
    Map<String, Object> want;
    try {
      want = policyBody("", tk, contours);
    } catch (TickError e) {
      return "old";
    }
    Map<String, Object> intents = new LinkedHashMap<>();
    if (policy.get("intents") instanceof Map) for (Map.Entry<?, ?> e : ((Map<?, ?>) policy.get("intents")).entrySet()) intents.put(String.valueOf(e.getKey()), e.getValue());
    for (String i : intents.keySet()) if (!policyIntents().contains(i) && !"other".equals(i)) return "old";
    List<String> listed = new ArrayList<>();
    if (policy.get("contours") instanceof List) for (Object c : (List<?>) policy.get("contours")) listed.add(String.valueOf(c));
    Collections.sort(listed);
    if (!listed.equals(want.get("contours"))) return "old";
    for (String i : policyIntents()) if (!(intents.containsKey(i) ? intents.get(i) : "none").equals(((Map<?, ?>) want.get("intents")).get(i))) return "old";
    Object lead = policy.containsKey("trip_lead_days") ? policy.get("trip_lead_days") : 3L;
    if (!num(lead) || ((Number) lead).longValue() != ((Number) want.get("trip_lead_days")).longValue()) return "old";
    if (Boolean.TRUE.equals(policy.get("quotes_auto")) != Boolean.TRUE.equals(want.get("quotes_auto"))) return "old";
    if (!num(policy.get("registry"))) return "old";
    return switchesMatch(tk, auto) ? "ticks" : "old";
  }

  /**
   * What a person in [circles] gets together (the person page): each kind at the finest level any of them has and each
   * part at the highest level any of them has it on, as the senders take the union (sender.policy_for). A block is the
   * caller's to check first ({@link CircleLog#blockedBy}): this is only the union. [choices]: each circle's read-back.
   */
  public static Choice together (List<Choice> choices) {
    Map<String, Object> levels = new LinkedHashMap<>(), parts = new TreeMap<>();
    for (String k : kinds("kind")) levels.put(k, ASK);
    for (Choice c : choices) {
      for (Map.Entry<String, Object> e : c.levels.entrySet()) {
        Object was = levels.get(e.getKey());
        if (num(e.getValue()) && (!num(was) || ((Number) e.getValue()).longValue() > ((Number) was).longValue())) levels.put(e.getKey(), ((Number) e.getValue()).longValue());
      }
      for (Map.Entry<String, Object> e : c.parts.entrySet()) {
        Object was = parts.get(e.getKey());
        if (num(e.getValue()) && (!num(was) || ((Number) e.getValue()).longValue() > ((Number) was).longValue())) parts.put(e.getKey(), ((Number) e.getValue()).longValue());
      }
    }
    return new Choice(levels, parts);
  }

  // ------------------------------------------------------------------------------------------ the registry's words

  /** The registry's word for [key] in [lang] (English when it has none in that language), {placeholders} filled; null when it has none. */
  public static String word (String lang, String key, String... fill) {
    JSONObject w = table().optJSONObject("words");
    JSONObject in = w.optJSONObject(lang) != null ? w.optJSONObject(lang) : w.optJSONObject("en");
    String s = in.optString(key, null);
    return s == null ? null : Circles.filled(s, fill);
  }

  /**
   * What a proposal's [ticks] share, in short lines of the registry's words: "Shares: {what}" with each kind that is on
   * at its level, then each part that is on at its level ("Rowing club: What you marked, …"), as the sheet that adds it
   * says them; a proposal that shares no kind names its parts in the first line. [partName] names a part by its id.
   * Empty when nothing is on, or the registry has no proposal.shares.
   */
  public static List<String> shares (String lang, Choice ticks, Map<String, Map<String, Object>> contours, java.util.function.Function<String, String> partName) {
    List<String> out = new ArrayList<>();
    if (ticks == null || word(lang, "proposal.shares", "what", "") == null) return out;
    List<String> kinds = new ArrayList<>(), names = new ArrayList<>(), parts = new ArrayList<>();
    for (String k : kinds("kind")) {
      String w = on(ticks.levels.get(k)) ? levelWord(lang, k, ticks.levels.get(k)) : null;
      if (w != null) kinds.add(w);
    }
    for (Map.Entry<String, Object> e : ticks.parts.entrySet()) {
      if (!on(e.getValue())) continue;
      String name = partName.apply(e.getKey()), level = levelWord(lang, partKind(e.getKey(), contours), e.getValue());
      names.add(name);
      parts.add(level == null ? name : name + ": " + level);
    }
    String what = kinds.isEmpty() ? String.join(", ", names) : String.join("; ", kinds);
    if (!what.isEmpty()) out.add(word(lang, "proposal.shares", "what", what));
    out.addAll(parts);
    return out;
  }

  /** A kind's name ("Availability"). */
  public static String kindWord (String lang, String kind) {
    return word(lang, "type." + kind);
  }

  /**
   * What a level lets go, in the registry's words: a kind's level ("Rough plans: morning, afternoon, evening, travel
   * days"), a part's level by its kind (for a part of no known kind, only what he marked: no facts of it are read), or
   * the cell ("Ask me", "Off").
   */
  public static String levelWord (String lang, String kind, Object v) {
    if (v instanceof String) return word(lang, "cell." + v);
    if (kind == null) return word(lang, "level.marked");
    return word(lang, "type." + kind + "." + v);
  }

  static List<String> list (String... s) {
    return Arrays.asList(s);
  }
}
