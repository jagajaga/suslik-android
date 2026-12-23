/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import me.jagajaga.suslik.core.When;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * "The app signs only what it shows" (docs/CIRCLES.md §8.2): the one place that turns what is about to be signed into
 * the lines he reads, one or more per signed item, and the only maker of {@link Approved}, which is all the signing path
 * takes (SusCirclesStore.signed). A change it has no line for, a kind of change its button does not sign, a name the
 * signed records do not have for something he grants from, or a word the server did not send: {@link Refused}, and
 * nothing is signed. What only narrows may carry an unsigned name, marked as such, so it can always be switched off.
 */
public final class Signing {
  /** Nothing is signed: [code] says why ({@link #UNSIGNED_NAME} has words of its own on screen). */
  public static final class Refused extends RuntimeException {
    public final String code;

    Refused (String code, String detail) {
      super(code + ": " + detail);
      this.code = code;
    }
  }

  /** A contour, circle or person he grants from or to has no name in the signed records. */
  public static final String UNSIGNED_NAME = "unsigned_name";
  /** The proposal carries a change this button does not sign, or one that is not exactly its shape. */
  public static final String WRONG_CHANGE = "wrong_change";
  /** An item under the signature that this app cannot put a line to. */
  public static final String NO_LINE = "no_line";
  /** The server's answer lacks the word for a line. */
  public static final String NO_WORDS = "no_words";
  /** An answer for a card whose phone the log has not confirmed (AskCard.awaitsConfirm). */
  public static final String UNCONFIRMED = "unconfirmed";

  /** One line he reads before he signs: what it is, and what becomes of it (or "" when the title says it all). */
  public static final class Line {
    public final String title, detail;

    Line (String title, String detail) {
      this.title = title;
      this.detail = detail == null ? "" : detail;
    }

    /** On one line: "Where I am: The city"; after a sentence of its own, "Alex is away. · Dana will see this". */
    public String text () {
      return detail.isEmpty() ? title : title + (title.matches("(?s).*[.!?…]\\s*") ? " · " : ": ") + detail;
    }

    @Override public String toString () {
      return text();
    }
  }

  /** What may be signed: the leaves, and the lines made from them. Only this class makes one. */
  public static final class Approved {
    public final String op;
    public final List<Map<String, Object>> leaves;
    /** What rides beside the envelope (content rows, a checked text), or null. */
    public final Map<String, Object> extra;
    public final List<Line> lines;

    private Approved (String op, List<Map<String, Object>> leaves, Map<String, Object> extra, List<Line> lines) {
      if (leaves.isEmpty() || lines.isEmpty()) throw new Refused(NO_LINE, op);
      for (Line l : lines) if (AskText.line(l.title).isEmpty()) throw new Refused(NO_LINE, "a blank line for " + op);
      this.op = op;
      this.leaves = Collections.unmodifiableList(new ArrayList<>(leaves));
      this.extra = extra;
      this.lines = Collections.unmodifiableList(new ArrayList<>(lines));
    }

    /** Every line, one under the other: what the fingerprint prompt says he signs. */
    public String text () {
      StringBuilder b = new StringBuilder();
      for (Line l : lines) b.append(b.length() == 0 ? "" : "\n").append(l.text());
      return b.toString();
    }
  }

  /** The answer's `words`; null for a key the server did not send. */
  public interface Words {
    String get (String key);
  }

  private final CircleLog log;
  private final CircleWords cw;
  private final Words words;
  /** The server's own contour names (never signed): shown only marked unverified. */
  private final Map<String, String> contourHints = new HashMap<>();
  private long now = System.currentTimeMillis();
  /** Who the envelope being read frees from a block ({@link #freed}), and those of them a line has named already. */
  private Set<String> freed = Collections.emptySet(), told = new HashSet<>();

  public Signing (CircleLog log, CircleWords cw, Words words) {
    if (log == null || !log.verified()) throw new Refused("no_log", "no verified log");
    this.log = log;
    this.cw = cw;
    this.words = words;
  }

  /** The time a card's signed statements are read at (the tests' vectors are of another year). */
  Signing at (long ms) {
    now = ms;
    return this;
  }

  public Signing contourHints (Map<String, String> names) {
    if (names != null) contourHints.putAll(names);
    return this;
  }

  /**
   * [a] to be signed again at the heads [log] has now, after a 409 `heads`: the same changes and the same lines, a
   * decision bound to the new approvers head ({@link Circles#rebound}).
   */
  public static Approved again (Approved a, CircleLog log) {
    return new Approved(a.op, Circles.rebound(a.leaves, Circles.heads(log).get("approvers")), a.extra, a.lines);
  }

  /**
   * The same for a write that waited, from what it was signed as and the lines kept with it; refused when the heads the
   * server named are not places in this device's own replay, or when nothing says what it does. One refused as `stale`
   * is signed at the versions the verified log has, never at what the server says they are.
   */
  public static Approved again (Circles.Write w, CircleLog log) {
    if (w.stale) {
      List<Map<String, Object>> now = Circles.atNewVersions(Circles.leavesOf(w.body), log);
      if (now == null) throw new Refused("stale", "the log has nothing newer than it was signed at");
      return new Approved(Circles.opOf(w.body), now, null, one(w.shown, null));
    }
    if (w.resignAt == null || !log.knows(w.resignAt)) throw new Refused("heads", "the server named heads this log does not have");
    Map<String, Object> extra = Circles.extraOf(w.body);
    return new Approved(Circles.opOf(w.body), Circles.rebound(Circles.leavesOf(w.body), Circles.heads(log).get("approvers")),
      extra.isEmpty() ? null : extra, one(w.shown, null));
  }

  // ------------------------------------------------------------------------------------------ names

  private String word (String key, String... fill) {
    String w = words == null ? null : Circles.filled(words.get(key), fill);
    if (w == null) throw new Refused(NO_WORDS, key);
    return w;
  }

  /**
   * The app's own word [key] for what the screen calls it (Circles settings' "Daily summary"), so
   * the lines he signs say what the button he tapped said; only while the server has its word for it ([server]): one
   * without is a server that does not take the change.
   */
  private String own (String key, String server) {
    String w = word(server), mine = cw.said(key);
    return mine == null ? w : mine;
  }

  /** The answer's word, else the app's own for it ({@link CircleWords#said}). */
  private String said (String key) {
    String w = words == null ? null : Circles.filled(words.get(key));
    if (w == null) w = cw.said(key);
    if (w == null) throw new Refused(NO_WORDS, key);
    return w;
  }

  private String unverified (String hint) {
    String mark = cw.get("card.unverified_name");
    String h = AskText.line(hint);
    return h.isEmpty() ? mark : h + " · " + mark;
  }

  private static String blankToNull (String s) {
    String l = AskText.line(s);
    return l.isEmpty() ? null : l;
  }

  /** The signed name of something he grants; without one nothing is signed. */
  private static String signed (String name, String what) {
    String l = blankToNull(name);
    if (l == null) throw new Refused(UNSIGNED_NAME, what);
    return l;
  }

  private String person (Object id, boolean grants) {
    String name = id instanceof String ? log.personName((String) id) : null;
    return grants ? signed(name, "person " + id) : blankToNull(name) != null ? AskText.line(name) : unverified(null);
  }

  private String circle (Object id, boolean grants) {
    String name = id instanceof String ? log.circleName((String) id) : null;
    return grants ? signed(name, "circle " + id) : blankToNull(name) != null ? AskText.line(name) : unverified(null);
  }

  private String contour (Object id, boolean grants) {
    String name = id instanceof String ? log.contourName((String) id) : null;
    return grants ? signed(name, "contour " + id) : blankToNull(name) != null ? AskText.line(name) : unverified(contourHints.get(id));
  }

  /** A contour's row on a page: its signed name, or the server's marked unverified. */
  public String contourLabel (String id) {
    return contour(id, false);
  }

  public boolean contourSigned (String id) {
    return blankToNull(log.contourName(id)) != null;
  }

  // ------------------------------------------------------------------------------------------ policies

  /** Every intent's precisions, coarsest first (frontdesk/render.py LADDER). */
  static final Map<String, List<String>> LADDER;

  static {
    List<String> avail = Arrays.asList("none", "free_busy_day", "free_busy_travel_day", "segments");
    List<String> quote = Arrays.asList("none", "quotable");
    Map<String, List<String>> m = new LinkedHashMap<>();
    m.put("availability", avail);
    m.put("plans", avail);
    m.put("meeting_request", avail);
    m.put("whereabouts", Arrays.asList("none", "country", "city"));
    for (String q : new String[] {"recommendation", "preference", "status"}) m.put(q, quote);
    LADDER = Collections.unmodifiableMap(m);
  }

  private static int rank (String intent, Object precision) {
    List<String> l = LADDER.get(intent);
    int i = l == null ? -1 : precision == null ? 0 : l.indexOf(precision);
    if (i < 0) throw new Refused(NO_LINE, "unknown " + intent + " at " + precision);
    return i;
  }

  private static final Set<String> POLICY_KEYS = Proto.set("circle", "contours", "intents", "trip_lead_days", "quotes_auto");

  /** Whether [now] lets nobody learn more than [was] does (null: no policy yet, which allows nothing). */
  static boolean narrows (Map<String, Object> was, Map<String, Object> now) {
    Set<String> had = new HashSet<>(Circles.contours(was));
    if (!had.containsAll(Circles.contours(now))) return false;
    Map<String, String> before = Circles.intents(was);
    for (Map.Entry<String, String> e : Circles.intents(now).entrySet()) if (rank(e.getKey(), e.getValue()) > rank(e.getKey(), before.get(e.getKey()))) return false;
    long lead = was != null && was.get("trip_lead_days") instanceof Long ? (Long) was.get("trip_lead_days") : 0;
    if (was != null && (Long) now.get("trip_lead_days") > lead) return false;
    if (Boolean.TRUE.equals(now.get("quotes_auto")) && (was == null || !Boolean.TRUE.equals(was.get("quotes_auto")))) return false;
    return true;
  }

  /**
   * A policy.set's rows, every part of the signed body: who (the circle), each intent and its precision, each contour,
   * the days before a trip shows, and whether quotes go without a look. A part with no row, an unknown one included,
   * refuses the whole policy. A contour with no signed name is in it only while the policy lets nobody learn more.
   */
  private List<Line> policy (Map<String, Object> body, String newCircle) {
    if (!body.keySet().equals(POLICY_KEYS) || !(body.get("circle") instanceof String) || !(body.get("contours") instanceof List)
      || !(body.get("intents") instanceof Map) || !(body.get("trip_lead_days") instanceof Long) || !(body.get("quotes_auto") instanceof Boolean)) {
      throw new Refused(WRONG_CHANGE, "a policy has exactly " + POLICY_KEYS);
    }
    String id = (String) body.get("circle");
    boolean widens = !narrows(log.policy(id), body);
    List<Line> out = new ArrayList<>();
    out.add(new Line(newCircle != null ? newCircle : circle(id, widens), word("policy")));
    Map<String, Object> intents = Dcbor.map(body.get("intents"), "intents");
    for (Map.Entry<String, Object> e : intents.entrySet()) {
      rank(e.getKey(), e.getValue());
      if (!cw.has("intent." + e.getKey()) || !cw.has("precision." + e.getValue())) throw new Refused(NO_WORDS, e.getKey() + " " + e.getValue());
      out.add(new Line(cw.intent(e.getKey()), cw.precision((String) e.getValue())));
    }
    if (intents.isEmpty()) out.add(new Line(said("whatTheyCanAsk"), cw.precision("none")));
    Set<Object> seen = new HashSet<>();
    for (Object c : (List<?>) body.get("contours")) {
      if (!(c instanceof String) || !seen.add(c)) throw new Refused(WRONG_CHANGE, "a policy's contours are ids, each once");
      out.add(new Line(contour(c, widens), said("whereFrom")));
    }
    out.add(new Line(said("tripLeadDays"), String.valueOf(body.get("trip_lead_days"))));
    out.add(new Line(said("quotesAuto"), word(Boolean.TRUE.equals(body.get("quotes_auto")) ? "on" : "off")));
    return out;
  }

  /**
   * A policy.set2's rows (the registry's form): who (the circle), each kind of data at its level, and each of his parts:
   * on at its level, or off. Every word is the registry's, in his language; a body this app does not read exactly as
   * signed ({@link Ticks#read}: an unknown kind or level, a part that is not one of his, a level the server does not
   * keep to) is refused. A part he grants from needs its signed name, unless the policy only narrows.
   */
  private List<Line> policy2 (Map<String, Object> body, String newCircle) {
    // the Blocked marker is `true` or absent (Ticks.read refuses any other value, and a marker beside a tick)
    if (body.containsKey("blocked")) exact(body, "circle", "kinds", "parts", "registry", "blocked");
    else exact(body, "circle", "kinds", "parts", "registry");
    if (!(body.get("circle") instanceof String) || !Long.valueOf(Ticks.version()).equals(body.get("registry"))) throw new Refused(WRONG_CHANGE, "a policy of another registry");
    Map<String, Map<String, Object>> contours = log.contours();
    Ticks.Choice read = Ticks.read(body, contours);
    boolean same;
    try {
      same = read != null && Ticks.set2Body((String) body.get("circle"), read, contours).equals(body);
    } catch (Ticks.TickError e) {
      same = false;
    }
    if (!same) throw new Refused(WRONG_CHANGE, "a policy.set2 the app does not read as signed");
    String id = (String) body.get("circle");
    Ticks.Derived now = Ticks.derive(body, contours);
    // lifting a block (the marker switched off, or an old form that shared nothing saved unmarked) widens: its people get
    // what their circles share again, so every name it grants under must be signed, theirs first
    boolean lifts = !read.blocked && log.blocks(id);
    boolean widens = widens2(id, read.blocked, now);
    String lang = cw.lang;
    List<Line> out = new ArrayList<>();
    out.add(new Line(newCircle != null ? newCircle : circle(id, widens), word("policy")));
    // marked Blocked: its own line, first, in the registry's words (what it does to everyone on it)
    if (read.blocked) {
      String b = Ticks.word(lang, "circle.blocked"), what = Ticks.word(lang, "circle.blocked.line");
      if (b == null || what == null) throw new Refused(NO_WORDS, "circle.blocked");
      out.add(new Line(b, what));
    }
    if (lifts) {
      out.addAll(lifted(id));
      // "Tell me right away" still on as signed (a block from before Save.formUrgent, or from another app): the form's
      // Save signs it off with the block's end; any other envelope that ends the block leaves it on, and says so
      if (newCircle == null && log.circleUrgent(id)) out.add(new Line(word("urgent"), word("on")));
    }
    // each kind as the form's switch has it: at its level, or Off (signed "ask": none of it goes to this circle's people)
    for (String k : Ticks.kinds("kind")) {
      Object v = read.levels.get(k);
      String kind = Ticks.kindWord(lang, k), level = Ticks.levelWord(lang, k, Ticks.on(v) ? v : Ticks.OFF);
      if (kind == null || level == null) throw new Refused(NO_WORDS, k);
      out.add(new Line(kind, level));
    }
    // every part of his that may be shared, on or off: what is not on goes to nobody in this circle
    for (Map.Entry<String, Map<String, Object>> c : contours.entrySet()) {
      String p = c.getKey();
      Object v = read.parts.get(p);
      boolean on = Ticks.on(v);
      if (!on && !Ticks.shareable(p, contours)) continue;
      String level = Ticks.levelWord(lang, Ticks.partKind(p, contours), on ? v : Ticks.OFF);
      if (level == null) throw new Refused(NO_WORDS, "part " + p);
      out.add(new Line(contour(p, on && widens), level));
    }
    return out;
  }

  /**
   * The block lifted, said on a line of its own (it reads like any empty circle otherwise): who gets what their circles
   * share again, each under their signed name (it grants to them), or that nobody is in it.
   */
  private List<Line> lifted (String circle) {
    List<String> people = log.members(circle);
    if (people.isEmpty() && afterLists.getOrDefault(circle, Collections.emptyList()).isEmpty()) {
      String title = cw.said("circle.unblocked"), what = cw.said("circle.unblocked.nobody");
      if (title == null || what == null) throw new Refused(NO_WORDS, "circle.unblocked");
      return Collections.singletonList(new Line(title, what));
    }
    // only those it frees: someone another circle still blocks gets nothing still, and is not named here
    people.retainAll(freed);
    if (people.isEmpty()) {
      String title = cw.said("circle.unblocked");
      if (title == null) throw new Refused(NO_WORDS, "circle.unblocked");
      return Collections.singletonList(new Line(title, null));
    }
    return unblocked(people);
  }

  /**
   * The block ends for [people]: those on a circle once it is signed get what their circles share again, under their
   * signed names (it grants to them); those on none wait, and get nothing. Each is said once per envelope.
   */
  private List<Line> unblocked (List<String> people) {
    String title = cw.said("circle.unblocked");
    if (title == null) throw new Refused(NO_WORDS, "circle.unblocked");
    List<String> get = new ArrayList<>(), wait = new ArrayList<>();
    for (String p : people) {
      told.add(p);
      (after.containsKey(p) ? get : wait).add(p);
    }
    List<Line> out = new ArrayList<>();
    if (!get.isEmpty()) out.add(new Line(title, named("circle.unblocked.line", get, true)));
    if (!wait.isEmpty()) out.add(new Line(title, named("circle.unblocked.waits", wait, false)));
    return out;
  }

  private String named (String key, List<String> people, boolean grants) {
    List<String> names = new ArrayList<>();
    for (String p : people) names.add(person(p, grants));
    String line = cw.counted(key, people.size());
    if (line == null) throw new Refused(NO_WORDS, key);
    // counted, then every name: he consents for each person, and the sheet scrolls (review of #81). Lists on pages
    // cap their names (rule U7, CircleWords.names); a long sheet never goes into the short prompt (SusSignSheet.fits)
    return line.replace("{people}", String.join(", ", names));
  }

  /** Who the envelope being read puts under a block: on no circle that blocks them now, and on one once it is signed. */
  private Set<String> blocking = Collections.emptySet();

  /**
   * The block starts for [people]: "Blocked | 1 person will get nothing from any circle: Ines Ortega", counted as the
   * line of a block ending is, and every one of them named (as [named]), each by the name this envelope signs for them,
   * else their own.
   */
  private Line blocked (Set<String> people, Map<String, String> made) {
    String title = Ticks.word(cw.lang, "circle.blocked"), line = cw.counted("circle.blocking.line", people.size());
    if (title == null || line == null) throw new Refused(NO_WORDS, "circle.blocking.line");
    List<String> names = new ArrayList<>();
    for (String p : people) {
      String named = made.get("person:" + p);
      names.add(named != null ? named : person(p, false));
    }
    return new Line(title, line.replace("{people}", String.join(", ", names)));
  }

  /** Where the Blocked marker's own line is in [lines], else just before the end. */
  private int markerAt (List<Line> lines) {
    String b = Ticks.word(cw.lang, "circle.blocked"), what = Ticks.word(cw.lang, "circle.blocked.line");
    for (int i = 0; i < lines.size(); i++) if (java.util.Objects.equals(lines.get(i).title, b) && java.util.Objects.equals(lines.get(i).detail, what)) return i;
    return lines.size() - 1;
  }

  /** Each person on a circle once the envelope being read is signed → whether one of those circles blocks them. */
  private Map<String, Boolean> after = Collections.emptyMap();
  /** Each circle's people once the envelope being read is signed. */
  private Map<String, List<String>> afterLists = Collections.emptyMap();

  /**
   * Who [leaves] free from a block: on a circle that blocks them now, and on none that does once they are signed (its
   * people as the envelope's circle.members sets them, a circle it deletes gone, its policy as the envelope signs it).
   */
  private Set<String> freed (List<Map<String, Object>> leaves) {
    Map<String, List<String>> lists = log.lists();
    Map<String, Boolean> blocks = new HashMap<>();
    for (String c : lists.keySet()) blocks.put(c, log.blocks(c));
    for (Map<String, Object> leaf : leaves) {
      Object o = leaf.get("op"), body = leaf.get("body");
      if (!(o instanceof String) || !(body instanceof Map)) continue;
      @SuppressWarnings("unchecked") Map<String, Object> b = (Map<String, Object>) body;
      if (!(b.get("circle") instanceof String)) continue;
      String c = (String) b.get("circle");
      switch ((String) o) {
        case "circle.members": lists.put(c, CircleLog.membersOf(b, c)); break;
        case "circle.delete": lists.remove(c); break;
        case "policy.set": case "policy.set2": case FactTicks.OP: blocks.put(c, Ticks.blocks((String) o, b)); break;
        default: break;
      }
    }
    Map<String, Boolean> on = new HashMap<>();
    for (Map.Entry<String, List<String>> e : lists.entrySet()) {
      boolean blocking = blocks.containsKey(e.getKey()) ? blocks.get(e.getKey()) : log.blocks(e.getKey());
      for (String p : e.getValue()) on.put(p, on.getOrDefault(p, false) || blocking);
    }
    after = on;
    afterLists = lists;
    Set<String> out = new java.util.LinkedHashSet<>(), before = new HashSet<>();
    for (String c : log.lists().keySet()) if (log.blocks(c)) for (String p : log.members(c)) {
      before.add(p);
      if (!on.getOrDefault(p, false)) out.add(p);
    }
    Set<String> starts = new java.util.LinkedHashSet<>();
    for (Map.Entry<String, List<String>> e : lists.entrySet()) for (String p : e.getValue()) if (on.getOrDefault(p, false) && !before.contains(p)) starts.add(p);
    blocking = starts;
    return out;
  }

  /**
   * Whether a policy.set2 lets anybody learn more than the circle's newest policy does (none yet: anything on widens).
   * Lifting a block ([marked] false on a circle that blocks) does: its people get what their circles share again.
   */
  boolean widens2 (String circle, boolean marked, Ticks.Derived now) {
    if (!marked && log.blocks(circle)) return true;
    Map<String, Object> was = log.policyView(circle);
    if (was == null) return !now.contours.isEmpty() || now.intents.values().stream().anyMatch(v -> !"none".equals(v));
    Map<String, Object> asPolicy = now.asPolicy(circle);
    if (!narrows(was, asPolicy)) return true;
    // the same parts at a finer level tell more: compared with what the old record reads back as
    Ticks.Choice before = log.ticks(circle);
    for (Map.Entry<String, Object> e : now.parts.entrySet()) {
      Object b = before.parts.get(e.getKey());
      if (!Ticks.on(b) || ((Number) e.getValue()).longValue() > ((Number) b).longValue()) return true;
    }
    return false;
  }

  /** The topics' names the envelope being read signs (contour → name), each exactly as its row says it. */
  private Map<String, String> envNames = Collections.emptyMap();

  private static Map<String, String> envNames (List<Map<String, Object>> leaves, Map<String, String> rows) {
    Map<String, String> out = new HashMap<>();
    for (Map<String, Object> l : leaves) {
      if (!"contour.name".equals(l.get("op")) || !(l.get("body") instanceof Map)) continue;
      Map<?, ?> b = (Map<?, ?>) l.get("body");
      String text = rows.get(b.get("name_sha"));
      if (b.get("contour") instanceof String && blankToNull(text) != null && text.equals(AskText.line(text))) out.put((String) b.get("contour"), text);
    }
    return out;
  }

  /** A topic by the name this envelope signs for it, else its own ([contour]). */
  private String topic (String id, boolean grants) {
    String n = envNames.get(id);
    return n != null ? n : contour(id, grants);
  }

  /**
   * A policy.set3's rows (a circle of ticked facts): who (the circle), Blocked on a line of its own, each topic it ticks
   * (On) and each it no longer ticks (Off), how many facts of ticked topics are left out and how many private ones are
   * in. A body not of its shape (ticks.set3_ok), or a list that is not a sorted list of refs, is refused. A topic it
   * newly ticks needs its signed name, here or in this envelope.
   */
  private List<Line> policy3 (Map<String, Object> body, String newCircle, Map<String, String> rows, Set<String> used) {
    boolean marked = body.containsKey("blocked");
    if (marked) exact(body, "circle", "parts", "facts_off", "facts_on", "blocked");
    else exact(body, "circle", "parts", "facts_off", "facts_on");
    if (!(body.get("circle") instanceof String)) throw new Refused(WRONG_CHANGE, "a policy of no circle");
    String id = (String) body.get("circle");
    List<String> parts = new ArrayList<>();
    for (Object p : Dcbor.list(body.get("parts"), "parts")) {
      if (!(p instanceof String) || !((String) p).startsWith(Ticks.PART_PREFIX)) throw new Refused(WRONG_CHANGE, "a topic that is not a part");
      parts.add((String) p);
    }
    if (!new ArrayList<>(new java.util.TreeSet<>(parts)).equals(parts)) throw new Refused(WRONG_CHANGE, "topics not sorted, each once");
    List<String> off = refs(body.get("facts_off"), rows, used), on = refs(body.get("facts_on"), rows, used);
    if (marked && (!Boolean.TRUE.equals(body.get("blocked")) || !parts.isEmpty() || body.get("facts_off") != null || body.get("facts_on") != null))
      throw new Refused(WRONG_CHANGE, "Blocked with something ticked");
    FactTicks was = FactTicks.of(log, id);
    boolean lifts = !marked && log.blocks(id);
    Set<String> fewerOff = new HashSet<>(was.off);
    fewerOff.removeAll(off);
    boolean widens = lifts || !was.parts.containsAll(parts) || !was.on.containsAll(on) || !fewerOff.isEmpty();
    String lang = cw.lang;
    List<Line> out = new ArrayList<>();
    out.add(new Line(newCircle != null ? newCircle : circle(id, widens), word("policy")));
    if (marked) {
      String b = Ticks.word(lang, "circle.blocked"), what = Ticks.word(lang, "circle.blocked.line");
      if (b == null || what == null) throw new Refused(NO_WORDS, "circle.blocked");
      out.add(new Line(b, what));
    }
    if (lifts) out.addAll(lifted(id));
    for (String p : parts) out.add(new Line(topic(p, !was.parts.contains(p)), word("on")));
    for (String p : was.parts) if (!parts.contains(p)) out.add(new Line(topic(p, false), word("off")));
    if (!off.isEmpty()) out.add(new Line(counted("circle.facts.off", off.size()), null));
    if (!on.isEmpty()) out.add(new Line(counted("circle.facts.on", on.size()), null));
    if (!marked && parts.isEmpty()) out.add(new Line(said("circle.empty.line"), null));
    return out;
  }

  private String counted (String key, long n) {
    String w = cw.counted(key, n);
    if (w == null) throw new Refused(NO_WORDS, key);
    return w;
  }

  /** A facts list of a policy.set3: none, or the refs its row holds (sorted, each once); else refused. */
  private List<String> refs (Object sha, Map<String, String> rows, Set<String> used) {
    if (sha == null) return Collections.emptyList();
    if (!(sha instanceof String)) throw new Refused(WRONG_CHANGE, "a facts list that is no hash");
    String text = textOf(sha, rows, used);
    // a list whose row is not here can't be shown: never signed unseen
    if (text == null) throw new Refused(NO_LINE, "a facts list that is not here");
    List<String> r = FactTicks.refs(text);
    if (r == null) throw new Refused(WRONG_CHANGE, "a facts list that is not sorted refs");
    return r;
  }

  /** The rows a circle's policy leaf signs (a preset's too: from the policy itself, never from the server's line). */
  public List<Line> policyLines (Map<String, Object> leaf) {
    return policy(Dcbor.map(leaf.get("body"), "body"), null);
  }

  // ------------------------------------------------------------------------------------------ changes

  /** What each button's envelope may carry beside its own op: one kind of change, with what belongs to it. */
  private static final Map<String, Set<String>> CARRIES;

  static {
    Map<String, Set<String>> m = new HashMap<>();
    for (String op : new String[] {"policy.set", "circle.delete", "home.set", "settings.set", "trip.confirm", "stop.all", "lift.stop", "asks.undo",
      "hold.lift", "auto_switch.set", "asker.invite", "asker.confirm", "asker.revoke", "asker.suspend", "approver.add", "approver.revoke",
      "recovery.cancel", "contours.set", "statement.mark", "quote.mark", "policy.widen", "calendar.classify"}) m.put(op, Proto.set(op));
    // a new circle comes with its policy (and the people of a circle Suslik proposed); the circle form's one Save
    // carries the name, the policy, the people and the automatic switches its new policy no longer grants, turned off
    m.put("circle.name", Proto.set("circle.name", "policy.set", "policy.set2", "circle.members", "auto_switch.set", FactTicks.OP, "contour.name", "contours.set"));
    // a circle of ticked facts: its policy, the names of the topics it ticks that were never signed (with the list
    // that adds them), and its people, in one Save
    m.put(FactTicks.OP, Proto.set(FactTicks.OP, "contour.name", "contours.set", "circle.members"));
    m.put("policy.set2", Proto.set("policy.set2", "circle.members", "auto_switch.set"));
    m.put("circle.members", Proto.set("circle.members", "policy.widen"));     // moving a person voids what was remembered
    m.put("owner.name", Proto.set("owner.name", "home.set"));                 // the set-up's last step asks for both
    m.put("person.name", Proto.set("person.name", "circle.members"));         // a new person, put in a circle
    m.put("contour.name", Proto.set("contour.name", "contours.set"));         // a contour he names for the first time joins the list
    m.put("asker.pending", Proto.set("asker.pending", "asker.nonce"));        // the device recorded first, then its code
    CARRIES = Collections.unmodifiableMap(m);
  }

  /** What else a change's line needs, which its leaf names only by a hash or an id. */
  public static final class Beside {
    private final Map<String, String> texts = new HashMap<>();
    private final Map<String, String> calendars = new HashMap<>();
    private final Map<String, String> asks = new HashMap<>();
    private final Set<String> stops = new HashSet<>();
    private Set<String> devices;

    /**
     * The approving devices (their key ids) the page showed him before this change of them: each that came since is named in
     * a line of its own, as it stays and is given what the others are.
     */
    public Beside devices (Collection<String> shown) {
      devices = new HashSet<>(shown);
      return this;
    }

    /** The stops only the asker page may have ({@link Outbox#pageStops}), for lift.stop. */
    public Beside stops (Collection<String> direct) {
      stops.addAll(direct);
      return this;
    }

    /** A fact's text, for quote.mark: found by its own hash, so another text never stands in for it. */
    public Beside text (String text) {
      texts.put(AskCard.textSha(text), text);
      return this;
    }

    /** A calendar (its hash) as a verified digest question named it. */
    public Beside calendar (String hash, String named) {
      calendars.put(hash, named);
      return this;
    }

    /**
     * The city a found trip's card named ("You're in Varmond"), for "Not right?": the change signs its country, so the
     * sheet names both, as the card did and as signed.
     */
    public Beside foundTrip (String trip, String city) {
      if (trip != null && city != null && !city.isEmpty()) foundCities.put(trip, city);
      return this;
    }

    private final Map<String, String> foundCities = new HashMap<>();

    /** An ask's question, for Undo. */
    public Beside ask (String ask, String question) {
      asks.put(ask, question);
      return this;
    }
  }

  /** A change envelope: [leaves] under [op], [extra] beside it ({content: {hash: row}} or null). */
  public Approved change (String op, List<Map<String, Object>> leaves, Map<String, Object> extra, Beside beside) {
    Set<String> may = CARRIES.get(op);
    if (may == null || leaves == null || leaves.isEmpty()) throw new Refused(WRONG_CHANGE, op);
    boolean approvers = "approvers".equals(leaves.get(0).get("chain"));
    Map<String, String> rows = rows(approvers ? null : extra);
    Set<String> used = new HashSet<>();
    Beside b = beside == null ? new Beside() : beside;
    List<Line> lines = new ArrayList<>();
    // names this very envelope signs: a new circle's policy, a new person's circle
    Map<String, String> made = new HashMap<>();
    envNames = envNames(leaves, rows);
    freed = freed(leaves);
    told = new HashSet<>();
    for (Map<String, Object> leaf : leaves) {
      if (!"change".equals(leaf.get("t")) || !may.contains(leaf.get("op"))) throw new Refused(WRONG_CHANGE, op + " carries " + leaf.get("op"));
      lines.addAll(lines(leaf, rows, used, made, b));
    }
    // a block ends for whoever the envelope takes off every circle that blocks them, however it does (out of Blocked,
    // Blocked deleted, the marker switched off): said on a line of its own, each under their signed name (it widens)
    List<String> rest = new ArrayList<>(freed);
    rest.removeAll(told);
    if (!rest.isEmpty()) lines.addAll(unblocked(rest));
    // and a block starts for whoever it puts on a circle that blocks (put in Blocked, or a circle marked Blocked):
    // narrowing, so it needs no signed name, but said as plainly as its end is: under the Blocked marker when the
    // envelope switches it on, where a long policy would otherwise leave it last
    if (!blocking.isEmpty()) lines.add(markerAt(lines) + 1, blocked(blocking, made));
    freed = Collections.emptySet();
    blocking = Collections.emptySet();
    if (approvers) lines.addAll(wraps(op, leaves, extra, b.devices));
    // however many stops hold, it is one thing he does
    if ("lift.stop".equals(op)) lines = new ArrayList<>(lines.subList(0, 1));
    // the phone recorded and its number sent are one tap, "Send the number": one line, but only for that very pair;
    // any other asker.pending envelope lists every phone it names
    if ("asker.pending".equals(op) && numberSent(leaves)) lines = new ArrayList<>(lines.subList(0, 1));
    // desk-core takes an envelope's op from its first change
    if (!op.equals(leaves.get(0).get("op"))) throw new Refused(WRONG_CHANGE, op + " without its own change");
    if (!used.equals(rows.keySet())) throw new Refused(NO_LINE, "a text beside the change that nothing names");
    return new Approved(op, leaves, extra, lines);
  }

  /** Whether [leaves] are exactly one phone recorded and its number sent: [asker.pending(a, c), asker.nonce(a, c)]. */
  private static boolean numberSent (List<Map<String, Object>> leaves) {
    if (leaves.size() != 2 || !"asker.pending".equals(leaves.get(0).get("op")) || !"asker.nonce".equals(leaves.get(1).get("op"))) return false;
    Map<String, Object> a = Dcbor.map(leaves.get(0).get("body"), "body"), b = Dcbor.map(leaves.get(1).get("body"), "body");
    return a.get("asker") instanceof String && a.get("asker").equals(b.get("asker"))
      && a.get("cred_sha256") instanceof String && a.get("cred_sha256").equals(b.get("cred_sha256"));
  }

  /**
   * The device keys and wraps beside an approvers change, checked against it; a line for each device left without the new
   * audit key, and for each that is not among those he was [shown].
   */
  private List<Line> wraps (String op, List<Map<String, Object>> leaves, Map<String, Object> files, Set<String> shown) {
    if (leaves.size() != 1) throw new Refused(WRONG_CHANGE, "one approvers change at a time");
    List<String> out;
    try {
      out = AuditKeys.check(log.state(), op, Dcbor.map(leaves.get(0).get("body"), "body"), "", files, System.currentTimeMillis());
    } catch (ProtoException e) {
      throw new Refused(WRONG_CHANGE, e.getMessage());
    }
    List<Line> lines = new ArrayList<>();
    for (String key : out) {
      String said = words == null ? null : Circles.filled(words.get("audit_key.left_out"), "device", device(key));
      // a device is removed even where the word is missing
      lines.add(said == null ? new Line(device(key), cw.precision("none")) : new Line(said, null));
    }
    if (shown != null) for (Chains.Approver a : log.state().approvers.values()) {
      if ("hardware".equals(a.kind) && !a.revoked() && !shown.contains(a.key)) lines.add(new Line(device(a.key), word("line.device.registered")));
    }
    return lines;
  }

  /** A device by its signed name, or by the start of its key id. */
  private String device (String key) {
    String name = blankToNull(log.approverName(key));
    return name == null ? key.substring(0, Math.min(8, key.length())) : name;
  }

  public Approved change (Map<String, Object> leaf) {
    return change((String) leaf.get("op"), Collections.singletonList(leaf), null, null);
  }

  /** The content rows beside an envelope by hash, each checked against it. */
  private static Map<String, String> rows (Map<String, Object> extra) {
    Map<String, String> out = new LinkedHashMap<>();
    if (extra == null) return out;
    if (!extra.keySet().equals(Collections.singleton("content"))) throw new Refused(NO_LINE, "beside the change: " + extra.keySet());
    for (Map.Entry<String, Object> e : Dcbor.map(extra.get("content"), "content").entrySet()) {
      Map<String, Object> row = Dcbor.map(e.getValue(), "a row");
      if (!row.keySet().equals(Proto.set("salt", "text")) || !(row.get("text") instanceof String) || !Proto.dhash(row).equals(e.getKey())) {
        throw new Refused(WRONG_CHANGE, "a content row that is not its hash");
      }
      out.put(e.getKey(), (String) row.get("text"));
    }
    return out;
  }

  private String textOf (Object sha, Map<String, String> rows, Set<String> used) {
    if (!(sha instanceof String)) return null;
    if (rows.containsKey(sha)) {
      used.add((String) sha);
      return rows.get(sha);
    }
    return log.text((String) sha);
  }

  private static void exact (Map<String, Object> body, String... keys) {
    if (!body.keySet().equals(Proto.set(keys))) throw new Refused(WRONG_CHANGE, "a body of " + body.keySet());
  }

  private static List<Line> one (String title, String detail) {
    return new ArrayList<>(Collections.singletonList(new Line(title, detail)));
  }

  private Chains.Record latest (Map<String, Object> leaf) {
    return log.state().latest((String) leaf.get("chain"), (String) leaf.get("obj"));
  }

  private String askerPerson (Object asker, boolean grants) {
    CircleLog.Asker a = asker instanceof String ? log.askers().get(asker) : null;
    return person(a == null ? null : a.person, grants);
  }

  /** One change leaf's lines. */
  private List<Line> lines (Map<String, Object> leaf, Map<String, String> rows, Set<String> used, Map<String, String> made, Beside beside) {
    Map<String, Object> b = Dcbor.map(leaf.get("body"), "body");
    switch ((String) leaf.get("op")) {
      case "circle.name": {
        exact(b, "circle", "name_sha", "urgent");
        String name = signed(textOf(b.get("name_sha"), rows, used), "the circle's new name");
        made.put("circle:" + b.get("circle"), name);
        List<Line> out = one(name, word("name"));
        out.add(new Line(word("urgent"), word(Boolean.TRUE.equals(b.get("urgent")) ? "on" : "off")));
        return out;
      }
      case "policy.set":
        return policy(b, made.get("circle:" + b.get("circle")));
      case "policy.set2":
        return policy2(b, made.get("circle:" + b.get("circle")));
      case FactTicks.OP:
        return policy3(b, made.get("circle:" + b.get("circle")), rows, used);
      case "circle.members":
        return members(b, made);
      case "circle.delete":
        exact(b, "circle");
        return one(circle(b.get("circle"), false), word("delete"));
      case "person.name": {
        exact(b, "person", "name_sha");
        String name = signed(textOf(b.get("name_sha"), rows, used), "the person's name");
        made.put("person:" + b.get("person"), name);
        return one(name, word("name"));
      }
      case "contour.name": {
        exact(b, "contour", "name_sha");
        String text = textOf(b.get("name_sha"), rows, used), name = signed(text, "the contour's name");
        // nothing is hidden in it: what he reads is the very text that is signed
        if (!name.equals(text)) throw new Refused(NO_LINE, "a contour's name that does not read as it is");
        String was = blankToNull(log.contourName((String) b.get("contour")));
        made.put("contour:" + b.get("contour"), name);
        return one(name, was == null || was.equals(name) ? word("name") : word("contour.name.renamed", "name", name, "old", was));
      }
      case "owner.name": {
        exact(b, "name", "lang");
        String name = signed((String) b.get("name"), "his name");
        if (!name.equals(b.get("name"))) throw new Refused(NO_LINE, "a name that does not read as it is");
        return one(name, word("displayName"));
      }
      case "home.set": {
        exact(b, "sha");
        // only the row beside the change: rows() checked that it is this hash's, and desk-core needs it there
        if (!rows.containsKey(b.get("sha"))) throw new Refused(NO_LINE, "a home whose zone is not beside it");
        String zone = OwnerHome.shown(textOf(b.get("sha"), rows, used), OwnerHome.signed(log));
        if (zone == null) throw new Refused(NO_LINE, "a home that is more than a time zone this phone knows");
        return one(word("homeTimeZone"), zone);
      }
      case "settings.set":
        return setting(b);
      case "trip.confirm": {
        if (b.containsKey("from") || b.get("sha") == null) {
          // "Not right?" under a trip Suslik found: only ever deleted, with its days and country and nothing else
          exact(b, "trip", "sha", "contours", "deleted", "from", "to", "country");
          if (b.get("sha") != null || !Boolean.TRUE.equals(b.get("deleted")) || !Dcbor.list(b.get("contours"), "contours").isEmpty()
            || !Circles.foundTrip(String.valueOf(b.get("trip")))) throw new Refused(WRONG_CHANGE, "a found trip is only ever said not right");
          String place = foundPlace(cw, b.get("country") instanceof String ? (String) b.get("country") : null, null);
          String days = b.get("from") instanceof String && b.get("to") instanceof String ? days((String) b.get("from"), (String) b.get("to")) : null;
          if (place == null || days == null) throw new Refused(NO_LINE, "a found trip whose days and country are not here");
          // the card named its city: so does the sheet, before the country that is signed
          String city = beside == null ? null : AskText.line(String.valueOf(beside.foundCities.getOrDefault(String.valueOf(b.get("trip")), "")));
          return one((city == null || city.isEmpty() ? "" : city + ", ") + place + ", " + days, cw.said("trip.notRight.sign"));
        }
        exact(b, "trip", "sha", "contours", "deleted");
        boolean deleted = Boolean.TRUE.equals(b.get("deleted"));
        String text = textOf(b.get("sha"), rows, used);
        String trip = text == null ? null : trip(text);
        if (trip == null && !deleted) throw new Refused(NO_LINE, "a trip whose days and place are not here");
        List<Line> out = one(trip == null ? unverified(null) : trip, word(deleted ? "delete" : "confirm"));
        // a trip's contours only hold it back (§5.6), so an unsigned name is shown as one
        for (Object c : Dcbor.list(b.get("contours"), "contours")) out.add(new Line(contour(c, false), said("whereFrom")));
        return out;
      }
      case "stop.all":
        if (!b.equals(Circles.m("on", true))) throw new Refused(WRONG_CHANGE, "a stop that stops nothing");
        return one(word("stopAll"), cw.said("stop.detail"));
      case "lift.stop":
        exact(b, "stop");
        // the asker page takes the hash of any narrowing: one that is no stop would lift a removal
        if (!log.stops(beside.stops).contains(b.get("stop"))) throw new Refused(WRONG_CHANGE, "a lift of what is no stop");
        return one(word("liftStop"), null);
      case "asks.undo":
        exact(b, "ask");
        return one(word("undo"), AskText.line(beside.asks.get(b.get("ask"))));
      case "hold.lift":
        exact(b, "person");
        return one(person(b.get("person"), true), word("releaseHold"));
      case "auto_switch.set": {
        exact(b, "circle", "intent", "on");
        boolean on = Boolean.TRUE.equals(b.get("on"));
        rank((String) b.get("intent"), null);
        // off must never wait for a word
        String state = on ? word("on") : words.get("off") == null ? cw.precision("none") : words.get("off");
        List<Line> out = one(circle(b.get("circle"), on), word("autoSwitch"));
        out.add(new Line(cw.intent((String) b.get("intent")), state));
        return out;
      }
      case "asker.invite":
        if (!log.pinned.equals(b.get("fingerprint"))) throw new Refused(WRONG_CHANGE, "an invite names another genesis");
        return one(person(b.get("person"), true), word("invite"));
      // recording a phone and sending it a number confirm nothing: their own word, never "Confirm device"
      case "asker.pending":
      case "asker.nonce":
        return one(askerPerson(b.get("asker"), true), said("sendNumber") + " " + Circles.fingerprint((String) b.get("cred_sha256")));
      case "asker.confirm":
        return one(askerPerson(b.get("asker"), true), word("confirmDevice") + " " + Circles.fingerprint((String) b.get("cred_sha256")));
      case "asker.revoke":
        exact(b, "asker", "cred_sha256");
        return one(askerPerson(b.get("asker"), false), b.get("cred_sha256") == null ? word("removePerson") : word("removeDevice") + " " + Circles.fingerprint((String) b.get("cred_sha256")));
      case "asker.suspend":
        exact(b, "asker", "on");
        if (!Boolean.FALSE.equals(b.get("on"))) throw new Refused(NO_LINE, "a suspension has no button here");
        return one(askerPerson(b.get("asker"), true), word("liftSuspension"));
      case "approver.add":
        exact(b, "key", "pub", "kind", "agree_sha256", "wraps_sha256");
        if (!Proto.keyId((String) b.get("pub")).equals(b.get("key")) || !"hardware".equals(b.get("kind"))) throw new Refused(WRONG_CHANGE, "another key");
        return one(Proto.shortFingerprint(Proto.hx(Proto.unb64u((String) b.get("pub")))), word("addDevice"));
      case "approver.revoke":
        exact(b, "key", "audit_pub", "wraps_sha256");
        return one(device((String) b.get("key")), word("removeDevice"));
      case "recovery.cancel":
        // a removal's sets no audit key; a rotation's does
        if (!b.containsKey("audit_pub")) {
          exact(b, "seq", "wraps_sha256");
          for (Chains.Revocation r : log.state().pendingRevocations)
            if (Long.valueOf(r.seq).equals(b.get("seq")) && r.cancelled == null) return one(device(r.target), said("keepDevice"));
          throw new Refused(WRONG_CHANGE, "no removal waits there");
        }
        exact(b, "seq", "audit_pub", "wraps_sha256");
        return one(word("newRecoveryCode"), word("cancelRotation"));
      case "policy.widen":
        // outside a card only taking one back: a widening is signed with the card it is about (decisions)
        if (!Boolean.TRUE.equals(b.get("void"))) throw new Refused(WRONG_CHANGE, "a widening outside its card");
        return one(person(b.get("person"), false), word("revoke") + ": " + (b.get("contour") instanceof String
          ? cw.get("widen.contour", "contour", contour(b.get("contour"), false)) : cw.intent((String) b.get("intent"))));
      case "calendar.classify": {
        calendar(leaf);
        String named = blankToNull(beside.calendars.get(b.get("calendar")));
        if (named == null) throw new Refused(UNSIGNED_NAME, "no verified question named this calendar");
        return one(named, word(calendarWord((String) b.get("class"))));
      }
      case "contours.set":
        return contoursSet(b, made);
      case "statement.mark":
      case "quote.mark":
        return mark(leaf, b, rows, used, beside);
      default:
        throw new Refused(NO_LINE, String.valueOf(leaf.get("op")));
    }
  }

  private List<Line> members (Map<String, Object> b, Map<String, String> made) {
    exact(b, "circle", "people");
    Object id = b.get("circle");
    List<String> had = id instanceof String ? log.members((String) id) : Collections.emptyList();
    boolean adds = false;
    List<Line> people = new ArrayList<>();
    for (Object p : Dcbor.list(b.get("people"), "people")) {
      boolean added = !had.contains(p);
      adds |= added;
      String name = made.get("person:" + p);
      people.add(new Line(name != null ? name : person(p, added), word("members")));
    }
    for (String p : had) if (!Dcbor.list(b.get("people"), "people").contains(p)) {
      // who leaves is said even without the word: taking someone out is never refused for it
      String gone = words.get("members.takeOut");
      if (gone == null) gone = cw.said("members.takeOut");
      people.add(new Line(person(p, false), gone == null ? cw.precision("none") : gone));
    }
    String named = made.get("circle:" + id);
    List<Line> out = one(named != null ? named : circle(id, adds), people.isEmpty() ? cw.precision("none") : word("members"));
    out.addAll(people);
    return out;
  }

  private List<Line> setting (Map<String, Object> b) {
    exact(b, "key", "value");
    Object v = b.get("value");
    switch (String.valueOf(b.get("key"))) {
      case "digest": {
        Map<String, Object> d = Dcbor.map(v, "digest");
        exact(d, "times");
        List<String> times = new ArrayList<>();
        for (Object t : Dcbor.list(d.get("times"), "times")) times.add(signed((String) t, "a time"));
        return one(own("settings.summary", "digestTimes"), String.join(", ", times));
      }
      case "quiet": {
        // none: quiet hours turned off (desk-core keeps no quiet hours for a value that is not a map)
        if (v == null) return one(word("quietHours"), cw.said("settings.quiet.off"));
        Map<String, Object> q = Dcbor.map(v, "quiet");
        exact(q, "from", "to");
        return one(word("quietHours"), AskText.line((String) q.get("from")) + "–" + AskText.line((String) q.get("to")));
      }
      default:
        throw new Refused(NO_LINE, "the setting " + b.get("key"));
    }
  }

  private List<Line> contoursSet (Map<String, Object> b, Map<String, String> made) {
    exact(b, "contours");
    Map<String, Map<String, Object>> had = log.contours();
    List<Line> out = new ArrayList<>();
    for (Object o : Dcbor.list(b.get("contours"), "contours")) {
      Map<String, Object> c = Dcbor.map(o, "a contour"), was = had.get(c.get("id"));
      // a part's kind (a job, a hobby, personal life: which levels it has in a circle, what Suslik proposes for it), one
      // the registry knows or none
      Object kind = c.get("kind");
      if (c.containsKey("kind")) {
        if (!(kind instanceof String) || !Ticks.kinds("part").contains(kind)) throw new Refused(WRONG_CHANGE, "a contour's kind the registry does not have");
        exact(c, "id", "version", "never_out", "quotable_ok", "separate_storage", "deleted", "kind");
      } else exact(c, "id", "version", "never_out", "quotable_ok", "separate_storage", "deleted");
      // a contour nobody was granted yet tells nobody anything; one that is here may only become stricter unsigned
      boolean looser = was != null && (Boolean.TRUE.equals(was.get("never_out")) && !Boolean.TRUE.equals(c.get("never_out"))
        || !Boolean.TRUE.equals(was.get("quotable_ok")) && Boolean.TRUE.equals(c.get("quotable_ok"))
        || Boolean.TRUE.equals(was.get("deleted")) && !Boolean.TRUE.equals(c.get("deleted")));
      List<String> flags = new ArrayList<>();
      for (String f : new String[] {"never_out", "quotable_ok", "separate_storage", "deleted"}) if (Boolean.TRUE.equals(c.get(f))) flags.add(word("contour." + f));
      String named = made.get("contour:" + c.get("id"));
      out.add(new Line(named != null ? named : contour(c.get("id"), looser), String.join(", ", flags)));
      // a kind set, changed or taken away is a line of its own ("Rowing club: a hobby"), shown as a grant: a part's kind
      // sets how much of its facts each level lets Suslik read, so it may tell more
      Object had2 = was == null ? null : was.get("kind");
      if (!java.util.Objects.equals(had2, kind) && (was != null || kind != null)) {
        String said = cw.said(kind == null ? "part.kind.none" : "part.kind." + kind);
        if (said == null) throw new Refused(NO_WORDS, "part.kind");
        out.add(new Line(named != null ? named : contour(c.get("id"), true), said));
      }
    }
    return out;
  }

  /** statement.mark and quote.mark: the text itself, then every circle and person who may be told, then its contours. */
  private List<Line> mark (Map<String, Object> leaf, Map<String, Object> b, Map<String, String> rows, Set<String> used, Beside beside) {
    boolean quote = "quote.mark".equals(leaf.get("op"));
    Object sha = b.get(quote ? "sha256" : "sha");
    if (quote) exact(b, "key", "sha256", "contours", "receivers"); else exact(b, "sha", "contours", "receivers");
    String text = quote ? beside.texts.get(sha) : textOf(sha, rows, used);
    List<Line> out = one(signed(text, "the text he shares"), null);
    Map<String, Object> to = Dcbor.map(b.get("receivers"), "receivers");
    exact(to, "circles", "people");
    Chains.Record last = latest(leaf);
    Map<String, Object> was = last != null && last.body().get("receivers") instanceof Map ? Dcbor.map(last.body().get("receivers"), "receivers") : Collections.emptyMap();
    boolean grants = last == null || !java.util.Objects.equals(last.body().get(quote ? "sha256" : "sha"), sha)
      || !java.util.Objects.equals(last.body().get("contours"), b.get("contours"));
    for (String k : new String[] {"circles", "people"}) for (Object r : Dcbor.list(to.get(k), k)) {
      boolean added = !(was.get(k) instanceof List) || !((List<?>) was.get(k)).contains(r);
      grants |= added;
    }
    for (Object c : Dcbor.list(to.get("circles"), "circles")) out.add(new Line(circle(c, grants), word("circle")));
    for (Object p : Dcbor.list(to.get("people"), "people")) out.add(new Line(person(p, grants), word("people")));
    if (out.size() == 1) out.add(new Line(word("circle"), cw.precision("none")));
    boolean told = out.size() > 1 && !(Dcbor.list(to.get("circles"), "circles").isEmpty() && Dcbor.list(to.get("people"), "people").isEmpty());
    for (Object c : Dcbor.list(b.get("contours"), "contours")) out.add(new Line(contour(c, grants && told), said("whereFrom")));
    return out;
  }

  /** A trip's content on one line, "21 Jan – 27 Jan, Marvelia, Port Ostrin"; null when it is not a trip. */
  public static String trip (String content) {
    String[] p = tripParts(content);
    return p == null ? null : p[0] + ", " + p[1];
  }

  /**
   * Where a trip Suslik found is, as he reads it: the [city] it names, else its [country] (ISO 3166-1 alpha-2) by the
   * country's name in his language; null when the code names no country.
   */
  public static String foundPlace (CircleWords cw, String country, String city) {
    if (city != null && !AskText.line(city).isEmpty()) return AskText.line(city);
    if (country == null || !country.matches("[A-Z]{2}")) return null;
    String name = new java.util.Locale("", country).getDisplayCountry(new java.util.Locale(cw.lang));
    return name.isEmpty() || name.equals(country) ? null : name;
  }

  /** A trip's days ("21 Jan – 27 Jan 2027") and its place; null when the content is not a trip with both. */
  public static String[] tripParts (String content) {
    try {
      JSONObject o = new JSONObject(content);
      String days = days(o.optString("from"), o.optString("to"));
      String country = AskText.line(o.optString("country")), city = o.opt("city") instanceof String ? AskText.line(o.optString("city")) : "";
      return days == null || country.isEmpty() ? null : new String[] {days, city.isEmpty() ? country : country + ", " + city};
    } catch (JSONException | NullPointerException e) {
      return null;
    }
  }

  /** The days [from]..[to] (YYYY-MM-DD) as he reads them ("21 Jan – 27 Jan 2027"), or null for no days. */
  public static String days (String from, String to) {
    String a = from == null ? null : When.day(from), b = to == null ? null : When.day(to);
    if (a == null || b == null) return null;
    // each day kept on one line: a narrow screen breaks at the dash, never inside a day
    a = When.unbreakable(a);
    b = When.unbreakable(b);
    return a.equals(b) ? a : a + " – " + b;
  }

  // ------------------------------------------------------------------------------------------ the digest's questions

  private static final java.util.regex.Pattern HASH = java.util.regex.Pattern.compile("[0-9a-f]{64}");

  /** Throws unless [leaf] is exactly one calendar's calendar.classify. */
  private static void calendar (Map<String, Object> leaf) {
    Map<String, Object> b = Dcbor.map(leaf.get("body"), "body");
    exact(b, "calendar", "class");
    Object h = b.get("calendar");
    if (!(h instanceof String) || !HASH.matcher((String) h).matches() || !("calendar:" + h).equals(leaf.get("obj"))
      || !"changes".equals(leaf.get("chain")) || calendarWord(String.valueOf(b.get("class"))) == null) {
      throw new Refused(WRONG_CHANGE, "not one calendar's class");
    }
  }

  /** The words key of a calendar's class, or null for a class there is none of. */
  static String calendarWord (String cls) {
    switch (cls) {
      case "mine": return "mine";
      case "shared": return "shared";
      case "not_mine": return "notMine";
      default: return null;
    }
  }

  /**
   * An answer's button, worded by what it signs: never the label the question came with. Null when the answer's word
   * did not come (its button is left out).
   */
  public static String answerLabel (Digest.Answer a, Words w) {
    switch (a.op) {
      case "calendar.classify": return w.get(calendarWord((String) a.body.get("class")));
      case "calendar.seen": return w.get("seenAll");
      case "quote.mark": return w.get("withdrawQuote");
      default: return null;
    }
  }

  /**
   * A calendar change's row: its title, then what became of it, its day and time. A removed one comes without its title:
   * [event] ("Event") stands for it, so it reads like the rows next to it.
   */
  public static Line entryLine (Digest.Entry e, String event) {
    return new Line(e.title.isEmpty() ? event : e.title, e.label + " \u00b7 " + e.date + ", " + e.time);
  }

  /** One tap on a digest question's answer: the change the checked question holds, and the lines it showed. */
  public Approved answer (Digest.Question q, Digest.Answer a) {
    if (!q.answers.contains(a)) throw new Refused(WRONG_CHANGE, "an answer of another question");
    String label = answerLabel(a, words);
    if (label == null) throw new Refused(NO_WORDS, a.op);
    List<Line> lines = one(q.name.isEmpty() ? q.text : q.name, label);
    for (Digest.Entry e : q.entries) lines.add(entryLine(e, said("digest.removed_title")));
    return new Approved(a.op, Collections.singletonList(Proto.changeLeaf(a.chain, a.op, a.obj, log.version(a.chain, a.obj), a.body)), null, lines);
  }

  // ------------------------------------------------------------------------------------------ texts and decisions

  /** A text he signed to be tried (a text leaf, op preview): the leaf must be this very text's. */
  public Approved text (String op, Map<String, Object> leaf, Map<String, Object> extra) {
    if (!"preview".equals(op)) throw new Refused(WRONG_CHANGE, op);
    exact(extra, "ask");
    Map<String, Object> ask = Dcbor.map(extra.get("ask"), "ask");
    String text = (String) ask.get("text");
    Object sha = Proto.askSha256(ask);
    if (!"text".equals(leaf.get("t")) || !sha.equals(leaf.get("sha256"))) throw new Refused(WRONG_CHANGE, "another text");
    return new Approved(op, Collections.singletonList(leaf), extra, one(signed(text, "his text"), null));
  }

  /** One card's decision. */
  public Approved decision (AskCard card, AskCard.Send send) {
    return decisions(Collections.singletonList(card), Collections.singletonList(send));
  }

  /**
   * The decisions of [cards], each with its [sends]: for each, the exact text that goes and to whom, the same in his
   * language when it differs, every part left out, and what is remembered with it.
   */
  public Approved decisions (List<AskCard> cards, List<AskCard.Send> sends) {
    if (cards.isEmpty() || cards.size() != sends.size()) throw new Refused(NO_LINE, "no card");
    // nothing is signed to go to a phone the log has not confirmed, whatever the card's ready code (AskCard.awaitsConfirm)
    for (AskCard c : cards) if (c.awaitsConfirm()) throw new Refused(UNCONFIRMED, c.ask());
    String heads = log.heads().get("approvers");
    List<Map<String, Object>> leaves = new ArrayList<>();
    List<Line> lines = new ArrayList<>();
    for (int i = 0; i < cards.size(); i++) {
      leaves.addAll(cards.get(i).leaves(sends.get(i), heads, now));
      lines.addAll(decisionLines(cards.get(i), sends.get(i)));
    }
    return new Approved(Circles.decideOp(leaves), leaves, null, lines);
  }

  /** The warning a draft goes under: the days the day signer's statement names. */
  public static String warning (CircleWords cw, AskCard card, String who, String[] days) {
    String line = cw.risk("blocking_run", who, days[0], days[1], 1);
    if (line == null || cw.days(days[0], days[1]) == null) throw new Refused(NO_LINE, "no word for its warning");
    return line;
  }

  /** What [send] of [card] sends, in lines. */
  public List<Line> decisionLines (AskCard card, AskCard.Send send) {
    String who = person(card.person(), true);
    String[] t = card.texts(send);
    if (!AskText.readable(t[0]) || !AskText.line(t[1]).isEmpty() && !AskText.readable(t[1])) throw new Refused(NO_LINE, "a text that does not read as it is");
    List<Line> out = one(t[0], word("askerWillSee", "person", who));
    if (!AskText.line(t[1]).isEmpty() && !t[1].equals(t[0])) out.add(new Line(t[1], word("label.inYourLanguage")));
    String[] warned = "template".equals(send.kind) ? card.warnedDays(now) : null;
    if (warned != null) out.add(new Line(warning(cw, card, person(card.person(), true), warned), null));
    for (Map<String, Object> p : card.leftOut(send)) {
      out.add(new Line(cw.onDays(p.get("range"), cw.intent(AskCard.str(p, "intent"))), word("leftOut")));
    }
    if (send.substituteLeaf != null) throw new Refused(NO_LINE, "a question he sorted himself");
    if (send.widenLeaf != null) {
      card.checkWiden(send.widenLeaf);
      Map<String, Object> b = Dcbor.map(send.widenLeaf.get("body"), "body");
      // for this answer alone: nothing is remembered for them any more (suslik#250; desk-core refuses it as not_once)
      if (!Boolean.TRUE.equals(b.get("once"))) throw new Refused(NO_LINE, "a widening remembered for them");
      if (b.get("contour") instanceof String) out.add(new Line(cw.get("widen.contour", "contour", contour(b.get("contour"), true)), who));
      else out.add(new Line(cw.get("widen.once", "person", who, "intent", cw.intent((String) b.get("intent")),
        "precision", cw.precision((String) b.get("precision"))), null));
    }
    return out;
  }
}
