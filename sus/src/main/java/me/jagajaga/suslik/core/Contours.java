/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Memory ▸ Contours (circles phase 1; suslik docs/API.md "Contours"): the owner's own sensitivity labels on his memory.
 * The answers of GET /api/v1/contours (the page), …/proposals, …/floors, …/:id/review and …/:id/search, and
 * /api/v1/statements, parsed into what the screens draw, and the requests the screens send. Every word a screen shows
 * is the server's: a title, a line, a label or a key of the answer's [Words] (never the app's own); numbers come as
 * fields and only times (unix seconds) are formatted, in the phone's zone ([When]). A server without circles answers
 * 404 on every route: the Memory page then shows no entry.
 */
public final class Contours {
  private Contours () { }

  public static final String PATH = "/api/v1/contours";
  public static final String PROPOSALS = PATH + "/proposals";
  public static final String FLOORS = PATH + "/floors";
  public static final String PREVIEW = PATH + "/preview";
  public static final String LABELS = PATH + "/labels";
  public static final String MERGE = PATH + "/merge";
  public static final String SPLIT = PATH + "/split";
  public static final String STATEMENTS = "/api/v1/statements";
  /** The review queue of what no contour holds yet: GET /api/v1/contours/unsorted/review. */
  public static final String UNSORTED = "unsorted";
  public static final String NEVER_OUT = "never_out", QUOTABLE_OK = "quotable_ok";
  /** How often the page asks again while the host reads a sample (state "proposing"), only while it is shown. */
  public static final long POLL_MS = 3000;
  /** The shortest search the server takes (q ≥ 2 characters). */
  public static final int MIN_QUERY = 2;

  /** The keys of [Words] the screens use (the server words each; a missing key leaves its button out). */
  public static final String W_SAVE = "save", W_CANCEL = "cancel", W_RENAME = "rename", W_MERGE = "merge", W_SPLIT = "split",
    W_DELETE = "delete", W_RIGHT = "right", W_MOVE_TO = "moveTo", W_ALSO = "also", W_QUOTE = "quote", W_UNQUOTE = "unquote", W_WHO_MAY_KNOW = "whoMayKnow",
    W_ADD_CONTOUR = "addContour", W_NAME = "name", W_DESCRIPTION = "description", W_NEEDS_SERVER = "needsServer",
    // not named in the contract's list (its "…"): reported to the server's author
    W_REVIEW = "review", W_SEARCH = "search", W_NEVER_OUT = "neverOut", W_QUOTABLE_OK = "quotableOk",
    W_ADD_STATEMENT = "addStatement", W_EDIT = "edit", W_CONTOURS = "contours",
    W_BY_FLOOR = "byFloor", W_BY_MODEL = "byModel", W_BY_OWNER = "byOwner";

  // ---------------------------------------------------------------- the words

  /** The flat map of button and label texts an answer carries: a key's text, or null (the button is left out). */
  public static final class Words {
    public final Map<String, String> map;

    Words (Map<String, String> map) {
      this.map = Collections.unmodifiableMap(map);
    }

    public String get (String key) {
      String s = map.get(key);
      return s == null || s.trim().isEmpty() ? null : s;
    }

    public boolean has (String key) {
      return get(key) != null;
    }

    public static Words parse (JSONObject o) {
      Map<String, String> m = new LinkedHashMap<>();
      if (o != null) {
        for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
          String k = it.next();
          Object v = o.opt(k);
          if (v instanceof String) m.put(k, (String) v);
        }
      }
      return new Words(m);
    }

    public static final Words NONE = new Words(new LinkedHashMap<>());
  }

  // ---------------------------------------------------------------- the page

  /** The first run's steps (§15.1 1, 6–8), then the list. An unknown state is shown as the list, never as its raw value. */
  public enum State { START, PROPOSING, PROPOSAL, FLOORS, LABELLING, READY }

  public static State state (String s) {
    if (s == null) return State.READY;
    switch (s) {
      case "start": return State.START;
      case "proposing": return State.PROPOSING;
      case "proposal": return State.PROPOSAL;
      case "floors": return State.FLOORS;
      case "labelling": return State.LABELLING;
      default: return State.READY;
    }
  }

  public static final class Flag {
    public final String id, label, help;
    public boolean on;

    Flag (String id, String label, boolean on, String help) {
      this.id = id;
      this.label = label;
      this.on = on;
      this.help = help;
    }
  }

  public static final class Contour {
    public final String id, description, line;
    public String name;
    public final int version;
    public final long items, queue;
    /** Shares of its items labelled by a source's floor, by the model and by him (0..1 each). */
    public final double byFloor, byModel, byOwner;
    /** The answer said who labelled its items (`shares`). */
    public final boolean hasShares;
    public final List<Flag> flags = new ArrayList<>();
    public final List<String> badges = new ArrayList<>();
    public final JSONObject json;
    /**
     * The kind the parts job gave a part it made (`work`, `interests`, `personal_life`), which his one Confirm signs
     * with the part's name ({@link me.jagajaga.suslik.core.circles.ContourNames}); null for a part he made himself.
     */
    public final String kind;

    Contour (JSONObject o) {
      json = o;
      kind = o.opt("kind") instanceof String ? (String) o.opt("kind") : null;
      id = o.optString("id");
      name = o.optString("name");
      description = o.optString("description");
      version = o.optInt("version");
      items = o.optLong("items");
      queue = o.optLong("queue");
      line = o.optString("line");
      JSONObject s = o.optJSONObject("shares");
      hasShares = s != null;
      byFloor = s != null ? s.optDouble("floor", 0) : 0;
      byModel = s != null ? s.optDouble("model", 0) : 0;
      byOwner = s != null ? s.optDouble("owner", 0) : 0;
      JSONArray f = o.optJSONArray("flags");
      if (f != null) for (int i = 0; i < f.length(); i++) {
        JSONObject x = f.optJSONObject(i);
        if (x != null && !x.optString("id").isEmpty()) flags.add(new Flag(x.optString("id"), x.optString("label"), x.optBoolean("on"), str(x, "help")));
      }
      strings(o.optJSONArray("badges"), badges);
    }

    public Flag flag (String id) {
      for (Flag f : flags) if (f.id.equals(id)) return f;
      return null;
    }

    /** "May be quoted" is allowed in it: its facts can be marked (Find items to quote). */
    public boolean quotable () {
      Flag f = flag(QUOTABLE_OK);
      return f != null && f.on;
    }

    /** The row's grey lines: its description, then its counts and badges ("1,234 items · 4 to check · Never leaves"). */
    public String lines () {
      StringBuilder b = new StringBuilder();
      if (!description.isEmpty()) b.append(description);
      StringBuilder l = new StringBuilder(line);
      for (String badge : badges) {
        if (l.length() > 0) l.append(" · ");
        l.append(badge);
      }
      if (l.length() > 0) {
        if (b.length() > 0) b.append('\n');
        b.append(l);
      }
      return b.toString();
    }
  }

  public static final class Banner {
    public final String text;
    public final boolean warning;

    Banner (String text, boolean warning) {
      this.text = text;
      this.warning = warning;
    }
  }

  public static final class Estimate {
    public final long items, seconds;
    public final double usd;
    public final String text;

    Estimate (JSONObject o) {
      items = o.optLong("items");
      seconds = o.optLong("seconds");
      usd = o.optDouble("usd", 0);
      text = o.optString("text");
    }
  }

  public static final class Progress {
    public final long done, total;
    public final String text;

    Progress (JSONObject o) {
      done = o.optLong("done");
      total = o.optLong("total");
      text = o.optString("text");
    }

    /** 0..1 for the bar, or -1 with nothing to count. */
    public float fraction () {
      if (total <= 0) return -1f;
      return (float) Math.max(0, Math.min(1, (double) done / total));
    }
  }

  public static final class Action {
    public final String id, label;

    Action (String id, String label) {
      this.id = id;
      this.label = label;
    }
  }

  public static final class Unsorted {
    public final long items, queue;
    public final String name, line;

    Unsorted (JSONObject o) {
      items = o.optLong("items");
      queue = o.optLong("queue");
      name = o.optString("name");
      line = o.optString("line");
    }
  }

  public static final class Link {
    public final String id, title, line;

    Link (String id, String title, String line) {
      this.id = id;
      this.title = title;
      this.line = line;
    }
  }

  public static final class Page {
    public State state = State.READY;
    public String title = "", text = "";
    public Banner banner;
    public Estimate estimate;
    public Progress progress;
    public Action action;
    public final List<Contour> contours = new ArrayList<>();
    public Unsorted unsorted;
    public final List<Link> links = new ArrayList<>();
    public String cost;
    public Words words = Words.NONE;
    /** When the server made this answer, unix seconds, or 0. */
    public long updated;

    public Contour contour (String id) {
      for (Contour c : contours) if (c.id.equals(id)) return c;
      return null;
    }

    public Link link (String id) {
      for (Link l : links) if (l.id.equals(id)) return l;
      return null;
    }

    /** The page asks again every few seconds while shown: the host is reading a sample. */
    public boolean polls () {
      return state == State.PROPOSING;
    }

    /** The other contours, for Merge into… and Move to… / Also… */
    public List<Contour> others (String id) {
      List<Contour> out = new ArrayList<>();
      for (Contour c : contours) if (!c.id.equals(id)) out.add(c);
      return out;
    }
  }

  public static Page parsePage (String json) throws JSONException {
    JSONObject o = new JSONObject(json);
    Page p = new Page();
    p.state = state(o.optString("state", null));
    p.title = o.optString("title");
    p.text = o.optString("text");
    JSONObject b = o.optJSONObject("banner");
    if (b != null && !b.optString("text").isEmpty()) p.banner = new Banner(b.optString("text"), "warning".equals(b.optString("tone")));
    JSONObject e = o.optJSONObject("estimate");
    if (e != null) p.estimate = new Estimate(e);
    JSONObject pr = o.optJSONObject("progress");
    if (pr != null) p.progress = new Progress(pr);
    JSONObject a = o.optJSONObject("action");
    if (a != null && !a.optString("id").isEmpty() && !a.optString("label").isEmpty()) p.action = new Action(a.optString("id"), a.optString("label"));
    JSONArray cs = o.optJSONArray("contours");
    if (cs != null) for (int i = 0; i < cs.length(); i++) {
      JSONObject c = cs.optJSONObject(i);
      if (c != null && !c.optString("id").isEmpty()) p.contours.add(new Contour(c));
    }
    JSONObject u = o.optJSONObject("unsorted");
    if (u != null && !u.optString("name").isEmpty()) p.unsorted = new Unsorted(u);
    JSONArray ls = o.optJSONArray("links");
    if (ls != null) for (int i = 0; i < ls.length(); i++) {
      JSONObject l = ls.optJSONObject(i);
      if (l != null && !l.optString("id").isEmpty() && !l.optString("title").isEmpty()) p.links.add(new Link(l.optString("id"), l.optString("title"), l.optString("line")));
    }
    JSONObject cost = o.optJSONObject("cost");
    if (cost != null && !cost.optString("text").isEmpty()) p.cost = cost.optString("text");
    p.words = Words.parse(o.optJSONObject("words"));
    p.updated = o.optLong("updated", 0);
    return p;
  }

  /** A share as the screens show it: a whole percent ("20%"), 0..100. */
  public static String percent (double share) {
    return Math.round(Math.max(0, Math.min(1, share)) * 100) + "%";
  }

  /** The 409 answer's contour as it is now ({error, contour}), or null. */
  public static Contour conflict (String body) {
    if (body == null || !body.startsWith("{")) return null;
    try {
      JSONObject c = new JSONObject(body).optJSONObject("contour");
      return c != null && !c.optString("id").isEmpty() ? new Contour(c) : null;
    } catch (JSONException e) {
      return null;
    }
  }

  /** [page] with [c] in its place (a 409's fresh contour), as JSON to keep. */
  public static String withContour (String pageJson, Contour c) throws JSONException {
    JSONObject o = new JSONObject(pageJson);
    JSONArray cs = o.optJSONArray("contours");
    if (cs != null) for (int i = 0; i < cs.length(); i++) {
      JSONObject x = cs.optJSONObject(i);
      if (x != null && c.id.equals(x.optString("id"))) cs.put(i, c.json);
    }
    return o.toString();
  }

  // ---------------------------------------------------------------- the proposal

  public static final class Proposed {
    public final String key;
    public String name, description;
    public boolean neverOut, quotableOk;
    public final String neverOutReason, quotableOkReason;
    /** What the model suggested for "May be quoted" (shown with its reason; the draft starts with it off). */
    public final boolean quotableSuggested;

    Proposed (String key, String name, String description, boolean neverOut, boolean quotableSuggested, String neverOutReason, String quotableOkReason) {
      this.key = key;
      this.name = name;
      this.description = description;
      this.neverOut = neverOut;
      this.quotableOk = false;
      this.quotableSuggested = quotableSuggested;
      this.neverOutReason = neverOutReason;
      this.quotableOkReason = quotableOkReason;
    }

    /** One he adds himself: no reasons, both flags off. */
    public static Proposed added (String key, String name, String description) {
      return new Proposed(key, name, description, false, false, null, null);
    }
  }

  public static final class Proposal {
    /** "none" | "working" | "ready" | "failed". */
    public String state = "none";
    public String title = "", text = "", error;
    public final List<Proposed> contours = new ArrayList<>();
    public Words words = Words.NONE;
    public long made;

    public boolean isReady () {
      return "ready".equals(state);
    }

    public boolean working () {
      return "working".equals(state);
    }
  }

  /**
   * The proposal as he starts editing it. "May be quoted" is never on unless he turns it on: the model's value is a
   * suggestion shown with its reason (§5.5), so every draft starts with it off.
   */
  public static Proposal parseProposal (String json) throws JSONException {
    JSONObject o = new JSONObject(json);
    Proposal p = new Proposal();
    p.state = o.optString("state", "none");
    p.title = o.optString("title");
    p.text = o.optString("text");
    p.error = str(o, "error");
    JSONArray cs = o.optJSONArray("contours");
    if (cs != null) for (int i = 0; i < cs.length(); i++) {
      JSONObject c = cs.optJSONObject(i);
      if (c == null) continue;
      JSONObject n = c.optJSONObject(NEVER_OUT), q = c.optJSONObject(QUOTABLE_OK);
      p.contours.add(new Proposed(c.optString("key", "p" + i), c.optString("name"), c.optString("description"),
        n != null && n.optBoolean("on"), q != null && q.optBoolean("on"), n != null ? str(n, "reason") : null, q != null ? str(q, "reason") : null));
    }
    p.words = Words.parse(o.optJSONObject("words"));
    p.made = o.optLong("made", 0);
    return p;
  }

  // ---------------------------------------------------------------- source floors

  public static final class Named {
    public final String id, name;

    /** A named id for a pick list (the circles a statement may reach use the contour picker). */
    public static Named of (String id, String name) {
      return new Named(id, name);
    }

    Named (String id, String name) {
      this.id = id;
      this.name = name;
    }
  }

  public static final class FloorSource {
    public final String id, label, reason;
    public String line;
    public final long items;
    /** Other people write its text (chats, groups, mail, meetings, notes): nothing of it is sorted until he confirms. */
    public final boolean others;
    public List<String> floor = new ArrayList<>();
    public final List<String> suggested = new ArrayList<>();
    public boolean confirmed;

    FloorSource (JSONObject o) {
      id = o.optString("id");
      label = o.optString("label");
      items = o.optLong("items");
      others = o.optBoolean("others");
      strings(o.optJSONArray("floor"), floor);
      strings(o.optJSONArray("suggested"), suggested);
      reason = str(o, "reason");
      confirmed = o.optBoolean("confirmed");
      line = o.optString("line");
    }

    /** What the picker starts with: his floor once confirmed, else the suggestion. */
    public List<String> picked () {
      return confirmed ? floor : suggested;
    }
  }

  public static final class Floors {
    public String title = "", text = "";
    public Words words = Words.NONE;
    public final List<FloorSource> sources = new ArrayList<>();
    public final List<Named> contours = new ArrayList<>();

    public FloorSource source (String id) {
      for (FloorSource s : sources) if (s.id.equals(id)) return s;
      return null;
    }

    /** The names of [ids] in his order, ", " between (a floor's contours, for its row). */
    public String names (List<String> ids) {
      return Contours.names(contours, ids);
    }
  }

  public static Floors parseFloors (String json) throws JSONException {
    JSONObject o = new JSONObject(json);
    Floors f = new Floors();
    f.title = o.optString("title");
    f.text = o.optString("text");
    f.words = Words.parse(o.optJSONObject("words"));
    JSONArray s = o.optJSONArray("sources");
    if (s != null) for (int i = 0; i < s.length(); i++) {
      JSONObject x = s.optJSONObject(i);
      if (x != null && !x.optString("id").isEmpty()) f.sources.add(new FloorSource(x));
    }
    named(o.optJSONArray("contours"), f.contours);
    return f;
  }

  // ---------------------------------------------------------------- the review queue and search

  public static final class ItemContour {
    public final String id, name, by;
    public final double conf;

    ItemContour (JSONObject o) {
      id = o.optString("id");
      name = o.optString("name");
      by = o.optString("by");
      conf = o.optDouble("conf", 0);
    }

    /** "Health 64%": the name and the model's confidence, a whole percent (a number the answer sends as a field). */
    public String withConfidence () {
      return name + " " + Math.round(Math.max(0, Math.min(1, conf)) * 100) + "%";
    }
  }

  public static final class Quote {
    public boolean on;
    public final boolean can;
    public final String why;

    Quote (boolean on, boolean can, String why) {
      this.on = on;
      this.can = can;
      this.why = why;
    }
  }

  public static final class Item {
    public final String ref, kind, sha256, text, source, why, whyText;
    /** When it was said or written, unix seconds, or 0. */
    public final long at;
    public final List<ItemContour> contours = new ArrayList<>();
    public final List<String> notes = new ArrayList<>();
    public final Quote quote;

    Item (JSONObject o) {
      ref = o.optString("ref");
      kind = o.optString("kind");
      sha256 = o.optString("sha256");
      text = o.optString("text");
      source = o.optString("source");
      at = o.optLong("at", 0);
      why = o.optString("why");
      whyText = o.optString("whyText");
      JSONArray cs = o.optJSONArray("contours");
      if (cs != null) for (int i = 0; i < cs.length(); i++) {
        JSONObject c = cs.optJSONObject(i);
        if (c != null) contours.add(new ItemContour(c));
      }
      strings(o.optJSONArray("notes"), notes);
      JSONObject q = o.optJSONObject("quote");
      quote = q != null ? new Quote(q.optBoolean("on"), q.optBoolean("can"), str(q, "why")) : null;
    }

    public boolean fact () {
      return "edge".equals(kind);
    }

    /** "Health 64% · Money 31%". */
    public String contoursLine () {
      StringBuilder b = new StringBuilder();
      for (ItemContour c : contours) {
        if (b.length() > 0) b.append(" · ");
        b.append(c.withConfidence());
      }
      return b.toString();
    }

    /** May he mark it "May be quoted" (or take the mark back) here: a fact the server says can be. */
    public boolean quotable () {
      return quote != null && quote.can && fact();
    }
  }

  public static final class Queue {
    public String contourId = "", contourName = "";
    public boolean contourQuotable;
    public String title = "", text = "", empty = "";
    public final List<Item> items = new ArrayList<>();
    public boolean more;
    public Words words = Words.NONE;
  }

  public static Queue parseQueue (String json) throws JSONException {
    JSONObject o = new JSONObject(json);
    Queue q = new Queue();
    JSONObject c = o.optJSONObject("contour");
    if (c != null) {
      q.contourId = c.optString("id");
      q.contourName = c.optString("name");
      q.contourQuotable = c.optBoolean(QUOTABLE_OK);
    }
    q.title = o.optString("title");
    q.text = o.optString("text");
    q.empty = o.optString("empty");
    JSONArray a = o.optJSONArray("items");
    if (a != null) for (int i = 0; i < a.length(); i++) {
      JSONObject x = a.optJSONObject(i);
      if (x != null && !x.optString("ref").isEmpty()) q.items.add(new Item(x));
    }
    q.more = o.optBoolean("more");
    q.words = Words.parse(o.optJSONObject("words"));
    return q;
  }

  /** POST /api/v1/contours/labels's answer. */
  public static final class LabelsResult {
    public int done;
    public final List<String> stale = new ArrayList<>();
    /** ref → why (a sentence of the server's). */
    public final Map<String, String> refused = new LinkedHashMap<>();
  }

  public static LabelsResult parseLabels (String json) throws JSONException {
    JSONObject o = new JSONObject(json);
    LabelsResult r = new LabelsResult();
    r.done = o.optInt("done");
    strings(o.optJSONArray("stale"), r.stale);
    JSONArray a = o.optJSONArray("refused");
    if (a != null) for (int i = 0; i < a.length(); i++) {
      JSONObject x = a.optJSONObject(i);
      if (x != null) r.refused.put(x.optString("ref"), x.optString("why"));
    }
    return r;
  }

  // ---------------------------------------------------------------- statements

  public static final class Statement {
    public final String id;
    public String text, line;
    public List<String> contours = new ArrayList<>();
    public long updated;
    /** Written on this phone and not yet taken by the server. */
    public boolean waiting;

    Statement (String id, String text, List<String> contours, String line, long updated) {
      this.id = id;
      this.text = text;
      this.contours = contours;
      this.line = line;
      this.updated = updated;
    }
  }

  public static final class Statements {
    public String title = "", text = "", empty = "";
    public Words words = Words.NONE;
    public final List<Named> contours = new ArrayList<>();
    public final List<Statement> statements = new ArrayList<>();

    public Statement statement (String id) {
      for (Statement s : statements) if (s.id.equals(id)) return s;
      return null;
    }

    public String names (List<String> ids) {
      return Contours.names(contours, ids);
    }
  }

  public static Statements parseStatements (String json) throws JSONException {
    JSONObject o = new JSONObject(json);
    Statements s = new Statements();
    s.title = o.optString("title");
    s.text = o.optString("text");
    s.empty = o.optString("empty");
    s.words = Words.parse(o.optJSONObject("words"));
    named(o.optJSONArray("contours"), s.contours);
    JSONArray a = o.optJSONArray("statements");
    if (a != null) for (int i = 0; i < a.length(); i++) {
      JSONObject x = a.optJSONObject(i);
      if (x == null || x.optString("id").isEmpty()) continue;
      List<String> ids = new ArrayList<>();
      strings(x.optJSONArray("contours"), ids);
      s.statements.add(new Statement(x.optString("id"), x.optString("text"), ids, x.optString("line"), x.optLong("updated", 0)));
    }
    return s;
  }

  /** The 400 a statement that names someone else gets ({error, code: "names_someone"}). */
  public static final String NAMES_SOMEONE = "names_someone";

  // ---------------------------------------------------------------- the preview

  public static final class Preview {
    public final long items, seconds;
    public final double usd;
    public final String text, confirm;
    public final List<String> narrows = new ArrayList<>();

    Preview (JSONObject o) {
      items = o.optLong("items");
      seconds = o.optLong("seconds");
      usd = o.optDouble("usd", 0);
      text = o.optString("text");
      confirm = o.optString("confirm");
      strings(o.optJSONArray("narrows"), narrows);
    }

    /** What the confirmation says: the cost sentence, then what becomes stricter, one line each. */
    public String question () {
      StringBuilder b = new StringBuilder(text);
      for (String n : narrows) {
        if (b.length() > 0) b.append('\n');
        b.append(n);
      }
      return b.toString();
    }
  }

  public static Preview parsePreview (String json) throws JSONException {
    return new Preview(new JSONObject(json));
  }

  // ---------------------------------------------------------------- requests

  public static final class Request {
    public final String method, path, body;

    public Request (String method, String path, String body) {
      this.method = method;
      this.path = path;
      this.body = body;
    }

    @Override public String toString () {
      return method + " " + path + " " + body;
    }
  }

  public static String path (String id) {
    return PATH + "/" + enc(id);
  }

  public static String reviewPath (String id) {
    return path(id) + "/review";
  }

  /** Search of a contour's facts, or null for a query too short to send. */
  public static String searchPath (String id, String q) {
    String t = q == null ? "" : q.trim();
    if (t.codePointCount(0, t.length()) < MIN_QUERY) return null;
    return path(id) + "/search?q=" + enc(t);
  }

  public static Request propose () {
    return new Request("POST", PROPOSALS, "{}");
  }

  /** The proposal as he edited it, saved once (the same call adds a contour later). */
  public static Request save (List<Proposed> list) {
    JSONArray a = new JSONArray();
    try {
      for (Proposed p : list) {
        a.put(new JSONObject().put("name", p.name.trim()).put("description", p.description.trim()).put(NEVER_OUT, p.neverOut).put(QUOTABLE_OK, p.quotableOk));
      }
      return new Request("POST", PATH, new JSONObject().put("contours", a).toString());
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  public static Request add (String name, String description) {
    List<Proposed> one = new ArrayList<>();
    one.add(Proposed.added("new", name, description));
    return save(one);
  }

  private static Request patch (Contour c, String field, Object value) {
    try {
      return new Request("PATCH", path(c.id), new JSONObject().put("version", c.version).put(field, value).toString());
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  public static Request rename (Contour c, String name) {
    return patch(c, "name", name.trim());
  }

  public static Request describe (Contour c, String description) {
    return patch(c, "description", description.trim());
  }

  public static Request flag (Contour c, String flagId, boolean on) {
    return patch(c, flagId, on);
  }

  public static Request delete (Contour c) {
    return new Request("DELETE", path(c.id) + "?version=" + c.version, null);
  }

  public static Request merge (Contour from, Contour into) {
    try {
      JSONObject v = new JSONObject().put(from.id, from.version).put(into.id, into.version);
      return new Request("POST", MERGE, new JSONObject().put("from", from.id).put("into", into.id).put("versions", v).toString());
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  public static Request split (Contour c, String name1, String description1, String name2, String description2) {
    try {
      return new Request("POST", SPLIT, new JSONObject().put("id", c.id).put("version", c.version).put("into", splitInto(name1, description1, name2, description2)).toString());
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  private static JSONArray splitInto (String name1, String description1, String name2, String description2) throws JSONException {
    return new JSONArray().put(new JSONObject().put("name", name1.trim()).put("description", description1.trim()))
      .put(new JSONObject().put("name", name2.trim()).put("description", description2.trim()));
  }

  /** "describe" | "merge" | "split" | "delete" | "add". */
  public static final String DESCRIBE = "describe", MERGE_OP = "merge", SPLIT_OP = "split", DELETE_OP = "delete", ADD = "add";

  /**
   * POST /api/v1/contours/preview: [into] is the contour merged into (merge), the two new contours (split) or the new
   * one (add); null otherwise.
   */
  public static Request preview (String op, String id, Object into) {
    try {
      JSONObject b = new JSONObject().put("op", op);
      if (id != null) b.put("id", id);
      if (into != null) b.put("into", into);
      return new Request("POST", PREVIEW, b.toString());
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  public static Request previewSplit (Contour c, String name1, String description1, String name2, String description2) {
    try {
      return preview(SPLIT_OP, c.id, splitInto(name1, description1, name2, description2));
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  public static Request previewAdd (String name, String description) {
    try {
      return preview(ADD, null, new JSONObject().put("name", name.trim()).put("description", description.trim()));
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** "right" | "move" | "also" | "quote" | "unquote". */
  public static final String RIGHT = "right", MOVE = "move", ALSO = "also", QUOTE = "quote", UNQUOTE = "unquote";

  /** His answer on one item (the hash of the text as it was shown, so a changed item comes back as stale). */
  public static Request label (Item item, String what, String contourId) {
    try {
      JSONObject one = new JSONObject().put("ref", item.ref).put("sha256", item.sha256).put("do", what);
      if (contourId != null) one.put("contour", contourId);
      return new Request("POST", LABELS, new JSONObject().put("items", new JSONArray().put(one)).toString());
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** A source's floor confirmed as [contours] (empty: "no floor"). */
  public static Request floor (String source, List<String> contours) {
    try {
      JSONObject one = new JSONObject().put("source", source).put("contours", new JSONArray(contours));
      return new Request("PUT", FLOORS, new JSONObject().put("floors", new JSONArray().put(one)).toString());
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  public static Request addStatement (String text, List<String> contours) {
    try {
      return new Request("POST", STATEMENTS, new JSONObject().put("text", text.trim()).put("contours", new JSONArray(contours)).toString());
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** [text] or [contours] changed (null: unchanged). */
  public static Request editStatement (String id, String text, List<String> contours) {
    try {
      JSONObject b = new JSONObject();
      if (text != null) b.put("text", text.trim());
      if (contours != null) b.put("contours", new JSONArray(contours));
      return new Request("PATCH", STATEMENTS + "/" + enc(id), b.toString());
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  public static Request deleteStatement (String id) {
    return new Request("DELETE", STATEMENTS + "/" + enc(id), null);
  }

  /**
   * Needs the server first, so it is refused offline with the cached `words.needsServer` and never queued: the
   * preview itself, asking for a proposal, and every change the app shows a preview's cost for before he confirms
   * (a description, merge, split, delete or add; saving the proposal is the first add). Everything else is queued.
   */
  public static boolean needsServer (Request r) {
    if (r.path.equals(PREVIEW) || r.path.equals(PROPOSALS) || r.path.equals(MERGE) || r.path.equals(SPLIT)) return true;
    if ("POST".equals(r.method) && r.path.equals(PATH)) return true;
    if (r.path.startsWith(PATH + "/") && !r.path.startsWith(FLOORS) && !r.path.equals(LABELS)) {
      if ("DELETE".equals(r.method)) return true;
      if ("PATCH".equals(r.method) && r.body != null) {
        try {
          return new JSONObject(r.body).has("description");
        } catch (JSONException e) {
          return true;
        }
      }
    }
    return false;
  }

  // ---------------------------------------------------------------- helpers

  static String names (List<Named> all, List<String> ids) {
    StringBuilder b = new StringBuilder();
    for (Named n : all) {
      if (!ids.contains(n.id)) continue;
      if (b.length() > 0) b.append(", ");
      b.append(n.name);
    }
    return b.toString();
  }

  private static void named (JSONArray a, List<Named> out) {
    if (a != null) for (int i = 0; i < a.length(); i++) {
      JSONObject x = a.optJSONObject(i);
      if (x != null && !x.optString("id").isEmpty()) out.add(new Named(x.optString("id"), x.optString("name")));
    }
  }

  private static void strings (JSONArray a, List<String> out) {
    if (a != null) for (int i = 0; i < a.length(); i++) {
      String s = a.optString(i, "");
      if (!s.isEmpty()) out.add(s);
    }
  }

  /** A string field, null when absent, null or empty. */
  static String str (JSONObject o, String key) {
    if (o == null || o.isNull(key)) return null;
    String s = o.optString(key, "");
    return s.isEmpty() ? null : s;
  }

  static String enc (String s) {
    try {
      return URLEncoder.encode(s, StandardCharsets.UTF_8.name()).replace("+", "%20");
    } catch (java.io.UnsupportedEncodingException e) {
      throw new IllegalStateException(e);
    }
  }
}
