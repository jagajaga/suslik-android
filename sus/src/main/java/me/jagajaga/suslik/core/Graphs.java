/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The Graphs section (owner: "a new tab on the left with graphs … that would also help me to debug the db"):
 * the gateway's answers (GET /api/v1/graphs/network|person/:id|path|meetings|pulse|health|issues; the
 * gateway's docs/API.md "Graphs") parsed for the app. Graph answers share one shape (nodes, edges, groups); pulse, health and issues are lists.
 * Unknown fields are ignored, missing ones get defaults, and an edge whose end is not among the nodes is dropped, so a
 * newer server never breaks the drawing.
 */
// feature: graphs
public final class Graphs {
  private Graphs () { }

  public static final String BASE = "/api/v1/graphs";
  /** The server caps every graph at these (the app never needs its own cap). */
  public static final int MAX_NODES = 80, MAX_EDGES = 240;
  /**
   * Circles only: every member of his circles (the app reveals them by rank as he zooms in), and the strong ties among
   * them (at most 3 per person).
   */
  public static final int MAX_NETWORK_NODES = 250, MAX_NETWORK_EDGES = 750;

  /**
   * The section's views, in the order of its tabs (the most useful first, as the spec ranks them). Data health is not
   * one: it is on the Memory page ({@link #HEALTH_PATH}, {@link MemoryPage}).
   */
  public enum View {
    CIRCLES("circles"), PERSON("person"), INTRO("intro"), PULSE("pulse"), MEETINGS("meetings");

    /** Its name in suslik://graphs/&lt;key&gt;. */
    public final String key;

    View (String key) { this.key = key; }

    public static View of (String key) {
      if (key != null) for (View v : values()) if (v.key.equalsIgnoreCase(key)) return v;
      return null;
    }

    /** Whether the view draws a graph (the others are lists). */
    public boolean isGraph () { return this == CIRCLES || this == PERSON || this == INTRO || this == MEETINGS; }
  }

  /** Days choices of the meetings view. */
  public static final int[] MEETING_DAYS = {14, 30, 60, 180};

  /** The request path of a view. [subject]: the person (PERSON) or whom to reach (INTRO); [from] null = him. */
  public static String path (View v, String subject, String from, int days) {
    switch (v) {
      case CIRCLES: return BASE + "/network?limit=" + MAX_NETWORK_NODES;
      case PERSON: return BASE + "/person/" + enc(subject) + "?limit=40";
      case INTRO: return BASE + "/path?to=" + enc(subject) + (from != null && !from.isEmpty() ? "&from=" + enc(from) : "") + "&limit=30";
      case PULSE: return BASE + "/pulse";
      case MEETINGS: return BASE + "/meetings?days=" + days + "&limit=60";
      default: throw new IllegalArgumentException();
    }
  }

  public static final String ISSUES_PATH = BASE + "/issues?kind=all&limit=200";
  /** Data health: each source's freshness, the graph's counts (the Memory page; was the Graphs view "health"). */
  // feature: memory.page
  public static final String HEALTH_PATH = BASE + "/health";

  /** A fact's fixes from the review of dates: POST {@code /api/v1/graphs/facts/<uuid>/date|remove|fine}. */
  public static final String FACTS = BASE + "/facts/";

  // feature: graphs.circles.names
  /** The request that renames a circle (PUT; body {@link #renameCircleBody}); his name wins over the generated one. */
  public static String renameCirclePath (String key) {
    return BASE + "/circles/" + enc(key) + "/name";
  }

  /** {"name": "…"}; null or blank gives the circle back its generated name ({"name": null}). */
  public static String renameCircleBody (String name) {
    try {
      String n = name == null ? "" : name.replaceAll("\\s+", " ").trim();
      return new JSONObject().put("name", n.isEmpty() ? JSONObject.NULL : n).toString();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  static String enc (String s) {
    try {
      return java.net.URLEncoder.encode(s == null ? "" : s, "UTF-8").replace("+", "%20");
    } catch (java.io.UnsupportedEncodingException e) {
      throw new IllegalStateException(e);
    }
  }

  // ---------------------------------------------------------------- graph answers

  public static final class Place {
    public final String ns, kind, name, person;

    Place (String ns, String kind, String name, String person) {
      this.ns = ns;
      this.kind = kind;
      this.name = name;
      this.person = person;
    }

    static Place parse (JSONObject o) {
      if (o == null) return null;
      return new Place(o.optString("ns", ""), o.optString("kind", "other"), str(o, "name"), str(o, "person"));
    }
  }

  public static final class Node {
    public final String id, kind, label, name;
    /** Colour slot 0..7, -1 grey. */
    public final int group;
    /** 0..1, importance (dot size). */
    public final double weight;
    public final String subtitle, detail, link;
    /** The subject(s): always labelled. */
    public final boolean focus;
    /** Fixed position in -1..1 (x, y), or null. */
    public final double[] pin;
    public final Set<String> flags;
    public final Place place;
    /** meta: circle (null when none), ties, betweenness, meetings; date, recordingId. */
    public final Integer circle;
    public final int ties, meetings;
    public final double betweenness;
    public final String date, recordingId;
    /**
     * Network: reveal priority 0..1 (1 first; the app shows people in this order as he zooms in), -1 when the server
     * sent none; importance 0..1; the newest contact (YYYY-MM-DD); one of a circle's leads (always shown).
     */
    public double rank = -1, importance = -1;
    public String last;
    public boolean lead;

    Node (String id, String kind, String label, String name, int group, double weight, String subtitle, String detail, String link,
          boolean focus, double[] pin, Set<String> flags, Place place, Integer circle, int ties, int meetings, double betweenness, String date, String recordingId) {
      this.id = id;
      this.kind = kind;
      this.label = label;
      this.name = name;
      this.group = group;
      this.weight = weight;
      this.subtitle = subtitle;
      this.detail = detail;
      this.link = link;
      this.focus = focus;
      this.pin = pin;
      this.flags = flags;
      this.place = place;
      this.circle = circle;
      this.ties = ties;
      this.meetings = meetings;
      this.betweenness = betweenness;
      this.date = date;
      this.recordingId = recordingId;
    }

    public boolean has (String flag) { return flags.contains(flag); }
    /** Marked weak by the server (e.g. a contact only named together with them): listed apart. */
    public boolean weak;
    /** Why it is here (path: its tie to them; network: why in each circle). */
    public List<Evidence> evidence = new ArrayList<>();
    /** Network: every circle (group id) they are in, their own first. */
    public List<Integer> circles = new ArrayList<>();
    public boolean isPerson () { return "person".equals(kind) || "you".equals(kind); }
    /** The registry person this node opens (a person, or a place that is someone's own chat). */
    public String personId () {
      // Any person's id (registry p_…, or a person known by another id): only places, meetings and topics are not people.
      if (isPerson() && !id.startsWith("ns:") && !id.startsWith("m:") && !id.startsWith("t:")) return id;
      if (place != null && place.person != null) return place.person;
      return null;
    }
  }

  public static final class Evidence {
    public final String kind;
    public final int count;
    public final Place place;
    /** The richer evidence (when the server sends it): what it is ("DM with X", a meeting's title), when, where it opens. */
    public final String source, title, date, link;
    /** The server marks a co-mention and the like as weak; never guessed here. */
    public final boolean weak;
    /** A shared group's size (0 unknown). */
    public int members;
    /** The instances (the meetings attended together, …), newest first, each with its own link. */
    public final List<EvidenceItem> items = new ArrayList<>();

    Evidence (String kind, int count, Place place, String source, String title, String date, String link, boolean weak) {
      this.kind = kind;
      this.count = count;
      this.place = place;
      this.source = source;
      this.title = title;
      this.date = date;
      this.link = link;
      this.weak = weak;
    }

    /** A suslik:// link the app can open, or null. */
    public String openable () {
      return link != null && link.startsWith(SusLink.SCHEME + "://") && SusLink.parse(link) != null ? link : null;
    }
  }

  public static final class EvidenceItem {
    public final String id, title, date, link;

    EvidenceItem (String id, String title, String date, String link) {
      this.id = id;
      this.title = title;
      this.date = date;
      this.link = link;
    }

    public String openable () {
      return link != null && link.startsWith(SusLink.SCHEME + "://") && SusLink.parse(link) != null ? link : null;
    }
  }

  /** Someone only named together with the subject (the server lists them apart and never draws them). */
  public static final class Mention {
    public final String id, name, link;
    public final List<Evidence> evidence;

    Mention (String id, String name, String link, List<Evidence> evidence) {
      this.id = id;
      this.name = name;
      this.link = link;
      this.evidence = evidence;
    }
  }

  static List<Evidence> evidence (JSONArray v) {
    List<Evidence> ev = new ArrayList<>();
    if (v == null) return ev;
    for (int j = 0; j < v.length(); j++) {
      JSONObject x = v.optJSONObject(j);
      if (x == null) continue;
      String source = x.has("source") && !(x.opt("source") instanceof JSONObject) ? str(x, "source") : str(x, "sourceId");
      if (source == null) source = str(x, "id");
      Evidence e = new Evidence(x.optString("kind", ""), x.optInt("count", 1), Place.parse(x.optJSONObject("place")),
        source, str(x, "title"), str(x, "date"), str(x, "link"), weak(x));
      e.members = x.optInt("members", x.optInt("writers", 0));
      JSONArray items = x.optJSONArray("items");
      if (items != null) for (int k = 0; k < items.length(); k++) {
        JSONObject it = items.optJSONObject(k);
        if (it != null) e.items.add(new EvidenceItem(str(it, "id"), str(it, "title"), str(it, "date"), str(it, "link")));
      }
      ev.add(e);
    }
    return ev;
  }

  /** Whether the server marked a tie, a node or an evidence item weak (`strength: "weak"`, `weak: true`, or a "weak" flag). */
  static boolean weak (JSONObject o) {
    if (o == null) return false;
    if (o.optBoolean("weak")) return true;
    if ("weak".equalsIgnoreCase(o.optString("strength", ""))) return true;
    JSONArray f = o.optJSONArray("flags");
    if (f != null) for (int i = 0; i < f.length(); i++) if ("weak".equals(f.optString(i))) return true;
    return false;
  }

  public static final class Edge {
    public final String source, target;
    /** Indexes of the two ends in {@link Graph#nodes}. */
    public final int a, b;
    public final double weight;
    public final List<String> kinds;
    public final String detail;
    public final List<Evidence> evidence;
    /** Marked weak by the server (drawn dashed, listed apart). */
    public boolean weak;
    /** Network: the two people's own circles differ (drawn in the accent colour). */
    public boolean bridge;

    Edge (String source, String target, int a, int b, double weight, List<String> kinds, String detail, List<Evidence> evidence) {
      this.source = source;
      this.target = target;
      this.a = a;
      this.b = b;
      this.weight = weight;
      this.kinds = kinds;
      this.detail = detail;
      this.evidence = evidence;
    }
  }

  public static final class Group {
    public final int id, color, size, shown;
    /** His name for it, else the generated one, else the place's heading (the gateway decides). */
    public String label;
    /** Contexts: "group" (a small chat), "meetings" (a series), "org"; null before. */
    public String kind, link;
    public List<Evidence> evidence = new ArrayList<>();
    /**
     * Network (2026-11-19 late): its lasting key (rename: PUT /api/v1/graphs/circles/&lt;key&gt;/name), the place's raw
     * title ("year2011@riverside.example") and heading, where the name comes from ("owner", "generated", "place"), the model's
     * name, every member (most important first), its leads, what it is made of besides its anchor, its people's newest
     * meetings and its newest activity.
     */
    public String key, title, placeLabel, nameSource, generatedName, last;
    public final List<String> members = new ArrayList<>(), leads = new ArrayList<>();
    public final List<Merged> merged = new ArrayList<>();
    public final List<Meeting> meetings = new ArrayList<>();

    /** Whether he may rename it (the server gave it a key). */
    public boolean renamable () { return key != null && !key.isEmpty(); }

    Group (int id, String label, int color, int size, int shown) {
      this.id = id;
      this.label = label;
      this.color = color;
      this.size = size;
      this.shown = shown;
    }
  }

  /** A place folded into a circle: why ("workplace", "same", "overlap", "event", "unnamed", "series", "same people"). */
  public static final class Merged {
    public final String title, kind, reason;
    public final int members;

    Merged (String title, String kind, String reason, int members) {
      this.title = title;
      this.kind = kind;
      this.reason = reason;
      this.members = members;
    }
  }

  public static final class Graph {
    public String view = "", title = "";
    public final List<Node> nodes = new ArrayList<>();
    public final List<Edge> edges = new ArrayList<>();
    public final List<Group> groups = new ArrayList<>();
    public final Map<String, Double> metrics = new LinkedHashMap<>();
    public int truncatedTotal = -1, truncatedShown = -1;
    public String subjectId, subjectName, subjectLink;
    public String sourceId, sourceName;
    public boolean sourceYou;
    /** Path summary: whether they know each other directly, the places they share, mutual contacts ranked, the chain. */
    public boolean direct;
    public final List<Place> places = new ArrayList<>();
    public final List<String> mutual = new ArrayList<>();
    public int mutualTotal;
    public List<String> chain;
    /** Path: what ties the two directly (strong first), and people only named together with them (weak, not drawn). */
    public final List<Evidence> directEvidence = new ArrayList<>();
    public final List<Mention> alsoMentioned = new ArrayList<>();
    public int alsoMentionedTotal;
    /** Meetings: storylines (most recently active first) and the meetings in none. */
    public final List<Thread> threads = new ArrayList<>();
    public final List<Meeting> loose = new ArrayList<>();
    /** Network: bridges, strongest first. */
    public final List<String> bridges = new ArrayList<>();
    /** Person → path fallback: why the answer is a path. */
    public String note;
    /** Network: chats that are no circle, with why ([title, reason, members]). */
    public final List<String[]> dropped = new ArrayList<>();
    public String cachedAt;
    public boolean stale;
    private Map<String, Integer> index;

    public int indexOf (String id) {
      if (index == null) {
        index = new HashMap<>();
        for (int i = 0; i < nodes.size(); i++) index.put(nodes.get(i).id, i);
      }
      Integer i = index.get(id);
      return i == null ? -1 : i;
    }

    public Node node (String id) {
      int i = indexOf(id);
      return i < 0 ? null : nodes.get(i);
    }

    public Group group (int id) {
      for (Group g : groups) if (g.id == id) return g;
      return null;
    }

    /** Edges at node [i] (indexes into {@link #edges}). */
    public List<Integer> edgesOf (int i) {
      List<Integer> out = new ArrayList<>();
      for (int e = 0; e < edges.size(); e++) if (edges.get(e).a == i || edges.get(e).b == i) out.add(e);
      return out;
    }

    /** The node's neighbours, strongest tie first. */
    public List<Integer> neighbours (int i) {
      List<int[]> list = new ArrayList<>();
      List<Integer> es = edgesOf(i);
      for (int e : es) list.add(new int[] {edges.get(e).a == i ? edges.get(e).b : edges.get(e).a, e});
      Collections.sort(list, (x, y) -> {
        int c = Double.compare(edges.get(y[1]).weight, edges.get(x[1]).weight);
        return c != 0 ? c : nodes.get(x[0]).id.compareTo(nodes.get(y[0]).id);
      });
      List<Integer> out = new ArrayList<>();
      for (int[] p : list) out.add(p[0]);
      return out;
    }

    /** The edge between two nodes, or null. */
    public Edge edge (int a, int b) {
      for (Edge e : edges) if ((e.a == a && e.b == b) || (e.a == b && e.b == a)) return e;
      return null;
    }

    public boolean isEmpty () { return nodes.isEmpty(); }

    /** Whether the server ranks its people for semantic zoom (network since 2026-11-19 late). */
    public boolean ranked () {
      for (Node n : nodes) if (n.rank >= 0) return true;
      return false;
    }

    /**
     * Node indexes in reveal order: by rank (highest first), then weight, then id; an answer without ranks by weight.
     * Leads (always shown) come first among equal ranks.
     */
    public int[] revealOrder () {
      Integer[] idx = new Integer[nodes.size()];
      for (int i = 0; i < idx.length; i++) idx[i] = i;
      java.util.Arrays.sort(idx, (a, b) -> {
        Node p = nodes.get(a), q = nodes.get(b);
        int c = Double.compare(q.rank, p.rank);
        if (c != 0) return c;
        c = Boolean.compare(q.lead, p.lead);
        if (c != 0) return c;
        c = Double.compare(q.weight, p.weight);
        return c != 0 ? c : p.id.compareTo(q.id);
      });
      int[] out = new int[idx.length];
      for (int i = 0; i < out.length; i++) out[i] = idx[i];
      return out;
    }

    /** Node indexes of a circle's members that are on the graph (the group's members, else who has it in meta.circles). */
    public List<Integer> membersOf (int groupId) {
      List<Integer> out = new ArrayList<>();
      Group gr = group(groupId);
      if (gr != null && !gr.members.isEmpty()) {
        for (String id : gr.members) {
          int i = indexOf(id);
          if (i >= 0) out.add(i);
        }
        return out;
      }
      for (int i = 0; i < nodes.size(); i++) {
        Node n = nodes.get(i);
        if (n.circles.contains(groupId) || (n.circles.isEmpty() && n.group == groupId)) out.add(i);
      }
      return out;
    }
  }

  public static final class Meeting {
    public final String id, title, date, link, recordingId;
    public final List<String> topics = new ArrayList<>(), people = new ArrayList<>();

    Meeting (String id, String title, String date, String link, String recordingId) {
      this.id = id;
      this.title = title;
      this.date = date;
      this.link = link;
      this.recordingId = recordingId;
    }

    static Meeting parse (JSONObject o) {
      Meeting m = new Meeting(o.optString("id"), o.optString("title", ""), str(o, "date"), str(o, "link"), str(o, "recordingId"));
      strings(o.optJSONArray("topics"), m.topics);
      strings(o.optJSONArray("people"), m.people);
      return m;
    }
  }

  public static final class Thread {
    public final String id, title;
    public final List<String> topics = new ArrayList<>();
    /** [id, name, link, count] */
    public final List<String[]> people = new ArrayList<>();
    /** Oldest first. */
    public final List<Meeting> meetings = new ArrayList<>();

    Thread (String id, String title) {
      this.id = id;
      this.title = title;
    }
  }

  static void strings (JSONArray a, List<String> out) {
    if (a != null) for (int i = 0; i < a.length(); i++) if (!a.optString(i).isEmpty()) out.add(a.optString(i));
  }

  public static Graph parseGraph (String json) throws JSONException {
    JSONObject o = new JSONObject(json);
    Graph g = new Graph();
    g.view = o.optString("view", "");
    g.title = o.optString("title", "");
    g.cachedAt = str(o, "cachedAt");
    g.stale = o.optBoolean("stale");
    g.note = str(o, "note");
    JSONArray nodes = o.optJSONArray("nodes");
    Set<String> seen = new HashSet<>();
    boolean network = "network".equals(g.view);
    int maxNodes = network ? MAX_NETWORK_NODES : MAX_NODES, maxEdges = network ? MAX_NETWORK_EDGES : MAX_EDGES;
    if (nodes != null) for (int i = 0; i < nodes.length() && g.nodes.size() < maxNodes; i++) {
      JSONObject n = nodes.optJSONObject(i);
      if (n == null) continue;
      String id = n.optString("id", "");
      if (id.isEmpty() || !seen.add(id)) continue;
      double[] pin = null;
      JSONArray p = n.optJSONArray("pin");
      if (p != null && p.length() == 2) pin = new double[] {clamp(p.optDouble(0, 0), -1, 1), clamp(p.optDouble(1, 0), -1, 1)};
      Set<String> flags = new HashSet<>();
      JSONArray f = n.optJSONArray("flags");
      if (f != null) for (int k = 0; k < f.length(); k++) flags.add(f.optString(k));
      JSONObject meta = n.optJSONObject("meta");
      if (meta == null) meta = new JSONObject();
      String name = n.optString("name", "");
      String label = n.optString("label", "");
      if (label.isEmpty()) label = name.isEmpty() ? id : name;
      if (name.isEmpty()) name = label;
      int group = n.optInt("group", -1);
      if (group < -1 || group > 7) group = -1;
      g.nodes.add(new Node(id, n.optString("kind", "person"), label, name, group, clamp(n.optDouble("weight", 0.5), 0, 1),
        str(n, "subtitle"), str(n, "detail"), str(n, "link"), n.optBoolean("focus"), pin, flags, Place.parse(n.optJSONObject("place")),
        meta.has("circle") && !meta.isNull("circle") ? meta.optInt("circle") : null, meta.optInt("ties"), meta.optInt("meetings"),
        meta.optDouble("betweenness", 0), str(meta, "date"), str(meta, "recordingId")));
      Node added = g.nodes.get(g.nodes.size() - 1);
      added.weak = weak(n);
      added.evidence = evidence(n.optJSONArray("evidence"));
      JSONArray cs = meta.optJSONArray("circles");
      if (cs != null) for (int k = 0; k < cs.length(); k++) if (cs.opt(k) instanceof Number) added.circles.add(cs.optInt(k));
      if (n.opt("rank") instanceof Number) added.rank = clamp(n.optDouble("rank"), 0, 1);
      if (meta.opt("importance") instanceof Number) added.importance = clamp(meta.optDouble("importance"), 0, 1);
      added.last = str(meta, "last");
      added.lead = meta.optBoolean("lead");
    }
    JSONArray edges = o.optJSONArray("edges");
    Set<String> pairs = new HashSet<>();
    if (edges != null) for (int i = 0; i < edges.length() && g.edges.size() < maxEdges; i++) {
      JSONObject e = edges.optJSONObject(i);
      if (e == null) continue;
      String s = e.optString("source", ""), t = e.optString("target", "");
      int a = g.indexOf(s), b = g.indexOf(t);
      if (a < 0 || b < 0 || a == b) continue;
      if (!pairs.add(Math.min(a, b) + ":" + Math.max(a, b))) continue;
      List<String> kinds = new ArrayList<>();
      JSONArray k = e.optJSONArray("kinds");
      if (k != null) for (int j = 0; j < k.length(); j++) kinds.add(k.optString(j));
      List<Evidence> ev = evidence(e.optJSONArray("evidence"));
      Edge edge = new Edge(s, t, a, b, clamp(e.optDouble("weight", 0.5), 0, 1), kinds, str(e, "detail"), ev);
      edge.weak = weak(e);
      edge.bridge = e.optBoolean("bridge");
      g.edges.add(edge);
    }
    JSONArray groups = o.optJSONArray("groups");
    if (groups != null) for (int i = 0; i < groups.length(); i++) {
      JSONObject x = groups.optJSONObject(i);
      if (x == null) continue;
      Group gr = new Group(x.optInt("id", i), x.optString("label", ""), x.optInt("color", x.optInt("id", -1)), x.optInt("size", 0), x.optInt("shown", 0));
      gr.kind = str(x, "kind");
      gr.link = str(x, "link");
      gr.evidence = evidence(x.optJSONArray("evidence"));
      gr.key = str(x, "key");
      gr.title = str(x, "title");
      gr.placeLabel = str(x, "placeLabel");
      gr.nameSource = str(x, "nameSource");
      gr.generatedName = str(x, "generatedName");
      gr.last = str(x, "last");
      strings(x.optJSONArray("members"), gr.members);
      strings(x.optJSONArray("leads"), gr.leads);
      JSONArray mg = x.optJSONArray("merged");
      if (mg != null) for (int k = 0; k < mg.length(); k++) {
        JSONObject m = mg.optJSONObject(k);
        if (m != null && !m.optString("title").isEmpty()) gr.merged.add(new Merged(m.optString("title"), str(m, "kind"), str(m, "reason"), m.optInt("members")));
      }
      JSONArray ms = x.optJSONArray("meetings");
      if (ms != null) for (int k = 0; k < ms.length(); k++) if (ms.optJSONObject(k) != null) gr.meetings.add(Meeting.parse(ms.optJSONObject(k)));
      g.groups.add(gr);
    }
    JSONObject m = o.optJSONObject("metrics");
    if (m != null) for (java.util.Iterator<String> it = m.keys(); it.hasNext(); ) {
      String key = it.next();
      if (m.opt(key) instanceof Number) g.metrics.put(key, m.optDouble(key));
    }
    JSONObject tr = o.optJSONObject("truncated");
    if (tr != null) {
      g.truncatedTotal = tr.optInt("total", -1);
      g.truncatedShown = tr.optInt("shown", -1);
    }
    JSONObject subject = o.optJSONObject("subject");
    if (subject != null) {
      g.subjectId = str(subject, "id");
      g.subjectName = str(subject, "name");
      g.subjectLink = str(subject, "link");
    }
    JSONObject source = o.optJSONObject("source");
    if (source != null) {
      g.sourceId = str(source, "id");
      g.sourceName = str(source, "name");
      g.sourceYou = source.optBoolean("you");
    }
    JSONObject summary = o.optJSONObject("summary");
    if (summary != null) {
      g.direct = summary.optBoolean("direct");
      JSONArray places = summary.optJSONArray("places");
      if (places != null) for (int i = 0; i < places.length(); i++) {
        Place p = Place.parse(places.optJSONObject(i));
        if (p != null) g.places.add(p);
      }
      JSONArray mutual = summary.optJSONArray("mutual");
      if (mutual != null) for (int i = 0; i < mutual.length(); i++) if (!mutual.optString(i).isEmpty()) g.mutual.add(mutual.optString(i));
      g.mutualTotal = summary.optInt("mutualTotal", g.mutual.size());
      g.directEvidence.addAll(evidence(summary.optJSONArray("directEvidence")));
      JSONArray also = summary.optJSONArray("alsoMentioned");
      if (also != null) for (int i = 0; i < also.length(); i++) {
        JSONObject am = also.optJSONObject(i);
        if (am == null || am.optString("id").isEmpty()) continue;
        g.alsoMentioned.add(new Mention(am.optString("id"), am.optString("name", am.optString("id")), str(am, "link"), evidence(am.optJSONArray("evidence"))));
      }
      g.alsoMentionedTotal = Math.max(summary.optInt("alsoMentionedTotal", 0), g.alsoMentioned.size());
      JSONArray chain = summary.optJSONArray("chain");
      if (chain != null) {
        g.chain = new ArrayList<>();
        for (int i = 0; i < chain.length(); i++) g.chain.add(chain.optString(i));
      }
    }
    JSONArray threads = o.optJSONArray("threads");
    if (threads != null) for (int i = 0; i < threads.length(); i++) {
      JSONObject t = threads.optJSONObject(i);
      if (t == null) continue;
      Thread th = new Thread(t.optString("id", "t" + i), t.optString("title", ""));
      strings(t.optJSONArray("topics"), th.topics);
      JSONArray ps = t.optJSONArray("people");
      if (ps != null) for (int k = 0; k < ps.length(); k++) {
        JSONObject p = ps.optJSONObject(k);
        if (p != null) th.people.add(new String[] {p.optString("id"), p.optString("name", p.optString("id")), str(p, "link"), Integer.toString(p.optInt("count"))});
      }
      JSONArray ms = t.optJSONArray("meetings");
      if (ms != null) for (int k = 0; k < ms.length(); k++) if (ms.optJSONObject(k) != null) th.meetings.add(Meeting.parse(ms.optJSONObject(k)));
      if (!th.meetings.isEmpty()) g.threads.add(th);
    }
    JSONArray loose = o.optJSONArray("loose");
    if (loose != null) for (int i = 0; i < loose.length(); i++) if (loose.optJSONObject(i) != null) g.loose.add(Meeting.parse(loose.optJSONObject(i)));
    JSONArray dropped = o.optJSONArray("dropped");
    if (dropped != null) for (int i = 0; i < dropped.length(); i++) {
      JSONObject d = dropped.optJSONObject(i);
      if (d != null && !d.optString("title").isEmpty()) g.dropped.add(new String[] {d.optString("title"), d.optString("reason", ""), Integer.toString(d.optInt("members"))});
    }
    JSONArray bridges = o.optJSONArray("bridges");
    if (bridges != null) for (int i = 0; i < bridges.length(); i++) {
      JSONObject b = bridges.optJSONObject(i);
      if (b != null && !b.optString("id").isEmpty()) g.bridges.add(b.optString("id"));
    }
    return g;
  }

  // ---------------------------------------------------------------- pulse

  public static final class PulseItem {
    public final String id, name, link, last, first, why;
    /** Active days per month, aligned with {@link Pulse#months}. */
    public final int[] months;
    public final double recentPerMonth, beforePerMonth;
    public final int lately, telegram, email, meetings;

    PulseItem (String id, String name, String link, int[] months, double recentPerMonth, double beforePerMonth, int lately,
               String last, String first, int telegram, int email, int meetings, String why) {
      this.id = id;
      this.name = name;
      this.link = link;
      this.months = months;
      this.recentPerMonth = recentPerMonth;
      this.beforePerMonth = beforePerMonth;
      this.lately = lately;
      this.last = last;
      this.first = first;
      this.telegram = telegram;
      this.email = email;
      this.meetings = meetings;
      this.why = why;
    }
  }

  public enum PulseList { RISING, FADING, LATELY }

  public static final class Pulse {
    public String[] months = new String[0];
    /** Newest data per source ("YYYY-MM-DD", null when the source has none). */
    public String asOfTelegram, asOfEmail, asOfMeetings, today;
    public final List<PulseItem> fading = new ArrayList<>(), rising = new ArrayList<>(), lately = new ArrayList<>(), top = new ArrayList<>();
    public int people, fadingCount, risingCount, latelyCount;
    public boolean stale;

    public List<PulseItem> list (PulseList l) {
      switch (l) {
        case RISING: return rising;
        case FADING: return fading;
        default: return lately;
      }
    }

    public int count (PulseList l) {
      switch (l) {
        case RISING: return Math.max(risingCount, rising.size());
        case FADING: return Math.max(fadingCount, fading.size());
        default: return Math.max(latelyCount, lately.size());
      }
    }

    /**
     * The source that lags: Telegram's newest data more than 2 days behind the newest of the others (the 11 Nov stall);
     * null when none does. The Pulse view puts a banner on it.
     */
    public String laggingTelegram () {
      if (asOfTelegram == null) return null;
      String newest = max(asOfEmail, asOfMeetings);
      if (newest == null) newest = today;
      if (newest == null) return null;
      return days(asOfTelegram, newest) > 2 ? asOfTelegram : null;
    }
  }

  public static Pulse parsePulse (String json) throws JSONException {
    JSONObject o = new JSONObject(json);
    Pulse p = new Pulse();
    JSONArray months = o.optJSONArray("months");
    if (months != null) {
      p.months = new String[months.length()];
      for (int i = 0; i < months.length(); i++) p.months[i] = months.optString(i);
    }
    JSONObject asOf = o.optJSONObject("asOf");
    if (asOf != null) {
      p.asOfTelegram = str(asOf, "telegram");
      p.asOfEmail = str(asOf, "email");
      p.asOfMeetings = str(asOf, "meetings");
    }
    p.today = str(o, "today");
    p.stale = o.optBoolean("stale");
    readItems(o.optJSONArray("fading"), p.fading, p.months.length);
    readItems(o.optJSONArray("rising"), p.rising, p.months.length);
    readItems(o.optJSONArray("lately"), p.lately, p.months.length);
    readItems(o.optJSONArray("top"), p.top, p.months.length);
    JSONObject counts = o.optJSONObject("counts");
    if (counts != null) {
      p.people = counts.optInt("people");
      p.fadingCount = counts.optInt("fading");
      p.risingCount = counts.optInt("rising");
      p.latelyCount = counts.optInt("lately");
    }
    return p;
  }

  private static void readItems (JSONArray a, List<PulseItem> out, int monthCount) {
    if (a == null) return;
    for (int i = 0; i < a.length(); i++) {
      JSONObject x = a.optJSONObject(i);
      if (x == null || x.optString("id").isEmpty()) continue;
      JSONArray m = x.optJSONArray("months");
      int n = monthCount > 0 ? monthCount : (m != null ? m.length() : 0);
      int[] months = new int[n];
      if (m != null) {
        // Aligned to the right: the newest month is the last one whatever the server sent.
        int shift = n - m.length();
        for (int k = 0; k < m.length(); k++) if (k + shift >= 0 && k + shift < n) months[k + shift] = Math.max(0, m.optInt(k));
      }
      JSONObject src = x.optJSONObject("sources");
      if (src == null) src = new JSONObject();
      out.add(new PulseItem(x.optString("id"), x.optString("name", x.optString("id")), str(x, "link"), months,
        x.optDouble("recentPerMonth", 0), x.optDouble("beforePerMonth", 0), x.optInt("lately"), str(x, "last"), str(x, "first"),
        src.optInt("telegram"), src.optInt("email"), src.optInt("meetings"), str(x, "why")));
    }
  }

  // ---------------------------------------------------------------- health

  public static final class Source {
    public final String id, label, newest, lastWrite, status;
    public final int namespaces, episodes, written24h, written7d;
    public final double ageDays, dataAgeDays;
    /** null for manual sources. */
    public final Integer expectEveryDays;
    /** Whether its data is in the graph yet (false: a module on, nothing imported), the oldest data, its catalog entry. */
    public boolean inGraph = true;
    public String oldest, catalog;

    Source (String id, String label, int namespaces, int episodes, String newest, String lastWrite, double ageDays, double dataAgeDays,
            Integer expectEveryDays, int written24h, int written7d, String status) {
      this.id = id;
      this.label = label;
      this.namespaces = namespaces;
      this.episodes = episodes;
      this.newest = newest;
      this.lastWrite = lastWrite;
      this.ageDays = ageDays;
      this.dataAgeDays = dataAgeDays;
      this.expectEveryDays = expectEveryDays;
      this.written24h = written24h;
      this.written7d = written7d;
      this.status = status;
    }
  }

  public static final class Warning {
    public final String level, source, text;

    Warning (String level, String source, String text) {
      this.level = level;
      this.source = source;
      this.text = text;
    }
  }

  /** Every source the bot has, in the graph or not (health.catalog). */
  public static final class CatalogEntry {
    public String id, label, how, note, status, newest, oldest, exportWhere, exportLastWrite;
    public boolean inGraph;
    public long episodes;
    public final List<String> graphSources = new ArrayList<>();
  }

  public static final class Health {
    public final List<CatalogEntry> catalog = new ArrayList<>();
    public final Map<String, Long> totals = new LinkedHashMap<>(), dates = new LinkedHashMap<>(), registry = new LinkedHashMap<>(), network = new LinkedHashMap<>();
    /** What memory keeps as history: ended (facts whose end came), pastPlans (plans whose day passed). Empty: an older server. */
    public final Map<String, Long> history = new LinkedHashMap<>();
    public final List<Source> sources = new ArrayList<>();
    public final List<Warning> warnings = new ArrayList<>();
    public String generatedAt;
    public boolean stale;
  }

  public static Health parseHealth (String json) throws JSONException {
    JSONObject o = new JSONObject(json);
    Health h = new Health();
    h.generatedAt = str(o, "generatedAt");
    h.stale = o.optBoolean("stale");
    numbers(o.optJSONObject("totals"), h.totals);
    numbers(o.optJSONObject("dates"), h.dates);
    numbers(o.optJSONObject("registry"), h.registry);
    numbers(o.optJSONObject("network"), h.network);
    numbers(o.optJSONObject("history"), h.history);
    JSONArray s = o.optJSONArray("sources");
    if (s != null) for (int i = 0; i < s.length(); i++) {
      JSONObject x = s.optJSONObject(i);
      if (x == null) continue;
      h.sources.add(new Source(x.optString("id", "other"), x.optString("label", x.optString("id")), x.optInt("namespaces"), x.optInt("episodes"),
        str(x, "newest"), str(x, "lastWrite"), x.optDouble("ageDays", 0), x.optDouble("dataAgeDays", 0),
        x.has("expectEveryDays") && !x.isNull("expectEveryDays") ? x.optInt("expectEveryDays") : null,
        x.optInt("written24h"), x.optInt("written7d"), x.optString("status", "ok")));
      Source src = h.sources.get(h.sources.size() - 1);
      src.inGraph = x.optBoolean("inGraph", true);
      src.oldest = str(x, "oldest");
      src.catalog = str(x, "catalog");
    }
    JSONArray cat = o.optJSONArray("catalog");
    if (cat != null) for (int i = 0; i < cat.length(); i++) {
      JSONObject x = cat.optJSONObject(i);
      if (x == null || x.optString("id").isEmpty()) continue;
      CatalogEntry c = new CatalogEntry();
      c.id = x.optString("id");
      c.label = x.optString("label", c.id);
      c.inGraph = x.optBoolean("inGraph");
      c.episodes = x.optLong("episodes");
      c.newest = str(x, "newest");
      c.oldest = str(x, "oldest");
      c.how = str(x, "how");
      c.note = str(x, "note");
      c.status = x.optString("status", c.inGraph ? "ok" : "outside");
      strings(x.optJSONArray("graphSources"), c.graphSources);
      JSONObject ex = x.optJSONObject("export");
      if (ex != null) {
        c.exportWhere = str(ex, "where");
        c.exportLastWrite = str(ex, "lastWrite");
      }
      h.catalog.add(c);
    }
    JSONArray w = o.optJSONArray("warnings");
    if (w != null) for (int i = 0; i < w.length(); i++) {
      JSONObject x = w.optJSONObject(i);
      if (x != null && !x.optString("text").isEmpty()) h.warnings.add(new Warning(x.optString("level", "info"), x.optString("source", ""), x.optString("text")));
    }
    return h;
  }

  private static void numbers (JSONObject o, Map<String, Long> out) {
    if (o == null) return;
    for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
      String k = it.next();
      Object v = o.opt(k);
      if (v instanceof Number) out.put(k, ((Number) v).longValue());
    }
  }

  // ---------------------------------------------------------------- issues

  /** Kinds in the order the list shows them (the data problems first, the bot's own housekeeping last). */
  public static final List<String> ISSUE_KINDS = Collections.unmodifiableList(Arrays.asList(
    "stale_source", "junk_person", "duplicate", "unnamed_group", "stray_namespace", "bad_date"));

  public static final class Action {
    public final String kind, label, link, method, path, body, input, prompt, why;
    public final boolean available;

    Action (String kind, String label, boolean available, String link, String method, String path, String body, String input, String prompt, String why) {
      this.kind = kind;
      this.label = label;
      this.available = available;
      this.link = link;
      this.method = method;
      this.path = path;
      this.body = body;
      this.input = input;
      this.prompt = prompt;
      this.why = why;
    }

    /** rename: the current name the field starts with. */
    public String currentName () {
      try {
        return body == null ? "" : new JSONObject(body).optString("name", "");
      } catch (JSONException e) {
        return "";
      }
    }

    /** fix_date: the day the field starts with (the fact's own, YYYY-MM-DD), or null. */
    public String currentDate () {
      try {
        String d = body == null ? "" : new JSONObject(body).optString("date", "");
        return d.matches("\\d{4}-\\d{2}-\\d{2}") ? d : null;
      } catch (JSONException e) {
        return null;
      }
    }

    /** fix_date: the body to POST with the day he picked. */
    public String dateBody (String day) {
      try {
        return new JSONObject().put("date", day).toString();
      } catch (JSONException e) {
        throw new IllegalStateException(e);
      }
    }

    /** rename: the body to POST with the owner's new name. */
    public String renameBody (String name) {
      try {
        return new JSONObject().put("name", name).toString();
      } catch (JSONException e) { // Android's org.json declares it; a string value never throws
        throw new IllegalStateException(e);
      }
    }

    /**
     * Whether the app can carry it out: open needs a link, POST ones a path under /api/v1/ (never another host, never
     * a path the issue made up outside the gateway's people routes), ask a prompt; unavailable ones never run.
     */
    public boolean runnable () {
      if (!available) return false;
      switch (kind) {
        case "open": return link != null && link.startsWith(SusLink.SCHEME + "://");
        case "rename": case "merge": case "different": case "not_person":
          return "POST".equals(method) && path != null && path.startsWith("/api/v1/meetings/v1/people/") && !path.contains("..") && !path.contains("://");
        // a fact with a wrong date (review of dates): its own route under the gateway's graphs, nothing else
        case "fix_date": case "remove": case "fine":
          return "POST".equals(method) && path != null && path.startsWith(FACTS) && !path.contains("..") && !path.contains("://");
        case "ask": return prompt != null && !prompt.trim().isEmpty();
        default: return false;
      }
    }
  }

  public static final class Issue {
    public final String id, kind, severity, title, detail, subjectType;
    public final double score;
    public final JSONObject subject;
    public final List<Action> actions;

    Issue (String id, String kind, String severity, String title, String detail, double score, String subjectType, JSONObject subject, List<Action> actions) {
      this.id = id;
      this.kind = kind;
      this.severity = severity;
      this.title = title;
      this.detail = detail;
      this.score = score;
      this.subjectType = subjectType;
      this.subject = subject;
      this.actions = actions;
    }

    /** subject.name (person), subject.a.name / b.name (pair), subject.label (source) … */
    public String subject (String key) {
      return str(subject, key);
    }

    public String pair (String side, String key) {
      JSONObject o = subject.optJSONObject(side);
      return o == null ? null : str(o, key);
    }

    public int severityRank () {
      return "high".equals(severity) ? 0 : "medium".equals(severity) ? 1 : 2;
    }
  }

  public static final class Issues {
    public final Map<String, Integer> counts = new LinkedHashMap<>();
    public final List<Issue> items = new ArrayList<>();
    public int total, shown;
    public boolean stale;

    public int count () {
      int n = 0;
      for (int c : counts.values()) n += c;
      return Math.max(n, items.size());
    }
  }

  public static Issues parseIssues (String json) throws JSONException {
    JSONObject o = new JSONObject(json);
    Issues out = new Issues();
    out.stale = o.optBoolean("stale");
    JSONObject counts = o.optJSONObject("counts");
    if (counts != null) for (java.util.Iterator<String> it = counts.keys(); it.hasNext(); ) {
      String k = it.next();
      out.counts.put(k, counts.optInt(k));
    }
    JSONArray items = o.optJSONArray("items");
    if (items != null) for (int i = 0; i < items.length(); i++) {
      JSONObject x = items.optJSONObject(i);
      if (x == null || x.optString("id").isEmpty()) continue;
      List<Action> actions = new ArrayList<>();
      JSONArray a = x.optJSONArray("actions");
      if (a != null) for (int k = 0; k < a.length(); k++) {
        JSONObject y = a.optJSONObject(k);
        if (y == null) continue;
        JSONObject body = y.optJSONObject("body");
        actions.add(new Action(y.optString("kind", ""), y.optString("label", y.optString("kind")), y.optBoolean("available", true),
          str(y, "link"), y.optString("method", "POST").toUpperCase(Locale.ROOT), str(y, "path"), body != null ? body.toString() : null,
          str(y, "input"), str(y, "prompt"), str(y, "why")));
      }
      JSONObject subject = x.optJSONObject("subject");
      if (subject == null) subject = new JSONObject();
      out.items.add(new Issue(x.optString("id"), x.optString("kind", ""), x.optString("severity", "low"), x.optString("title", ""),
        x.optString("detail", ""), x.optDouble("score", 0), subject.optString("type", ""), subject, actions));
    }
    JSONObject tr = o.optJSONObject("truncated");
    out.total = tr != null ? tr.optInt("total", out.items.size()) : out.items.size();
    out.shown = tr != null ? tr.optInt("shown", out.items.size()) : out.items.size();
    return out;
  }

  /** One kind's issues under its header: worst first, then by score. */
  public static final class IssueGroup {
    public final String kind;
    /** How many the server knows (the list may hold fewer). */
    public final int count;
    public final List<Issue> items;

    IssueGroup (String kind, int count, List<Issue> items) {
      this.kind = kind;
      this.count = count;
      this.items = items;
    }
  }

  /**
   * The issues by kind in {@link #ISSUE_KINDS} order (unknown kinds after them, by name), items worst first, then by
   * score; [acted] (issue ids the owner just fixed) left out, and their kinds' counts lowered: the gateway caches issues
   * for 5 min, so a refetch right after a fix still lists it.
   */
  public static List<IssueGroup> group (Issues issues, Set<String> acted) {
    Map<String, List<Issue>> by = new LinkedHashMap<>();
    Map<String, Integer> gone = new HashMap<>();
    for (Issue i : issues.items) {
      if (acted != null && acted.contains(i.id)) {
        gone.put(i.kind, gone.containsKey(i.kind) ? gone.get(i.kind) + 1 : 1);
        continue;
      }
      List<Issue> l = by.get(i.kind);
      if (l == null) by.put(i.kind, l = new ArrayList<>());
      l.add(i);
    }
    List<String> kinds = new ArrayList<>();
    for (String k : ISSUE_KINDS) if (by.containsKey(k)) kinds.add(k);
    List<String> other = new ArrayList<>();
    for (String k : by.keySet()) if (!ISSUE_KINDS.contains(k)) other.add(k);
    Collections.sort(other);
    kinds.addAll(other);
    List<IssueGroup> out = new ArrayList<>();
    for (String k : kinds) {
      List<Issue> l = by.get(k);
      Collections.sort(l, (x, y) -> {
        int c = Integer.compare(x.severityRank(), y.severityRank());
        return c != 0 ? c : Double.compare(y.score, x.score);
      });
      Integer server = issues.counts.get(k);
      int count = Math.max(l.size(), (server != null ? server : 0) - (gone.containsKey(k) ? gone.get(k) : 0));
      out.add(new IssueGroup(k, count, l));
    }
    return out;
  }

  /** All issues still open after [acted] (the tab's badge). */
  public static int openCount (Issues issues, Set<String> acted) {
    int listed = 0, gone = 0, server = 0;
    for (Issue i : issues.items) {
      if (acted != null && acted.contains(i.id)) gone++;
      else listed++;
    }
    for (int c : issues.counts.values()) server += c;
    return Math.max(listed, server - gone);
  }

  // ---------------------------------------------------------------- the section itself

  public static final class Info {
    public final boolean enabled;
    public final int maxNodes;

    Info (boolean enabled, int maxNodes) {
      this.enabled = enabled;
      this.maxNodes = maxNodes;
    }
  }

  public static Info parseInfo (String json) throws JSONException {
    JSONObject o = new JSONObject(json);
    return new Info(o.optBoolean("enabled", true), o.optInt("maxNodes", MAX_NODES));
  }

  // ---------------------------------------------------------------- helpers

  static String str (JSONObject o, String key) {
    if (o == null || !o.has(key) || o.isNull(key)) return null;
    String s = o.optString(key, "");
    return s.isEmpty() ? null : s;
  }

  static double clamp (double v, double lo, double hi) {
    if (Double.isNaN(v)) return lo;
    return Math.max(lo, Math.min(hi, v));
  }

  private static String max (String a, String b) {
    if (a == null) return b;
    if (b == null) return a;
    return a.compareTo(b) >= 0 ? a : b;
  }

  /** Whole days from one "YYYY-MM-DD" (or ISO time) to another; 0 when either does not parse. */
  public static long days (String from, String to) {
    long a = epochDay(from), b = epochDay(to);
    return a == Long.MIN_VALUE || b == Long.MIN_VALUE ? 0 : b - a;
  }

  static long epochDay (String s) {
    if (s == null || s.length() < 10 || s.charAt(4) != '-' || s.charAt(7) != '-') return Long.MIN_VALUE;
    int y, m, d;
    try {
      y = Integer.parseInt(s.substring(0, 4));
      m = Integer.parseInt(s.substring(5, 7));
      d = Integer.parseInt(s.substring(8, 10));
    } catch (NumberFormatException e) {
      return Long.MIN_VALUE;
    }
    if (m < 1 || m > 12 || d < 1 || d > 31) return Long.MIN_VALUE;
    // Days from civil (H. Hinnant), no java.time on old Androids.
    y -= m <= 2 ? 1 : 0;
    long era = (y >= 0 ? y : y - 399) / 400;
    long yoe = y - era * 400;
    long doy = (153L * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1;
    long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    return era * 146097 + doe - 719468;
  }
}
