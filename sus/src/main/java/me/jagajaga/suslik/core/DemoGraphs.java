/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

/**
 * GET /api/v1/graphs/* in the offline demo, in the gateway's shapes: eight circles of made-up
 * people (the demo's People among them, with their ids, so "Open" lands on their page), the demo's meetings, a pulse, a
 * health report with a stalled Telegram import, and one issue of each kind with the people routes as fixes. Nothing
 * random: the captures look the same on every run. Dates count back from today.
 */
public final class DemoGraphs {
  private DemoGraphs () { }

  /**
   * The Memory page's calm demo (suslik://settings/demo-memory-calm): every source fresh, so data health raises no
   * badge. Off by default: the stalled Telegram import of the health report.
   */
  private static volatile boolean healthFresh;

  public static void setHealthFresh (boolean fresh) {
    healthFresh = fresh;
  }

  /**
   * Telegram's backup is behind only when it is his to keep: its import on (the demo connector's Telegram signed in)
   * and the calm demo not asked for. With the import off it is "off", as the server says (jagajaga/suslik #29).
   */
  private static String telegramStatus () {
    if (!DemoConnect.INSTANCE.historyOn("telegram")) return "off";
    return healthFresh ? "ok" : "stale";
  }

  /** [id, name, circle] — circle -1 is grey. */
  private static final String[][] PEOPLE = {
    {"v_blake", "Blake Ito", "0"}, {"p_lydia", "Lydia Haven", "0"}, {"p_brianna", "Brianna Cole", "0"}, {"p_owen", "Owen Lawson", "0"},
    {"p_rick", "Rick Bennett", "0"}, {"p_ole", "Ole Berg", "0"}, {"p_ana", "Ana Ruiz", "0"}, {"p_sam", "Sam Patel", "0"}, {"p_dana", "Dana Wu", "0"},
    {"p_mikhail", "Михаил Зорин", "1"}, {"p_ilya", "Илья Петров", "1"}, {"p_asmirnova", "Анна Смирнова", "1"}, {"p_denis", "Денис Ким", "1"},
    {"p_kirill", "Кирилл Орлов", "1"}, {"p_ivan", "Иван Соколов", "1"}, {"p_pavel", "Павел Волков", "1"}, {"p_oleg", "Олег Лебедев", "1"},
    {"v_ari", "Ari Basso", "2"}, {"v_anna", "Anna Kovacs", "2"}, {"v_celeste", "Celeste Jarvis", "2"}, {"p_maria", "Maria Lopez", "2"},
    {"p_tom", "Tom Ashby", "2"}, {"p_jules", "Jules Martin", "2"},
    {"v_conrad", "Conrad Doyle", "3"}, {"v_frederico", "Frederico Rios", "3"}, {"p_priya", "Priya Shah", "3"}, {"p_lena", "Lena Vogel", "3"},
    {"p_lea", "Lea Moreau", "4"}, {"p_tobias", "Tobias Klein", "4"}, {"p_yuki", "Yuki Tanaka", "4"}, {"p_ravi", "Ravi Iyer", "4"}, {"p_marta", "Marta Nowak", "4"},
    {"p_aleksei", "Алексей Гордеев", "5"}, {"p_nika", "Ника Белова", "5"}, {"p_sergei", "Сергей Попов", "5"}, {"p_vera", "Вера Ким", "5"}, {"p_lev", "Lev Markin", "5"},
    {"p_dima", "Дима Козлов", "6"}, {"p_katya", "Катя Морозова", "6"}, {"p_sasha", "Саша Новиков", "6"}, {"p_zhenya", "Женя Фролова", "6"},
    {"p_dinara", "Dinara Usmanova", "7"}, {"p_pierre", "Pierre Lambert", "7"}, {"p_claire", "Claire Dubois", "7"},
    {"p_tennis", "Tennis Club Bot", "-1"}, {"p_nv", "Н.В.?", "-1"},
  };

  private static final String[][] CIRCLES = {
    {"Circle 1", "tgchat_1001"}, {"Lakeside · Harbor Labs", "tgchat_1002"}, {"Kestrel", "tgchat_1003"}, {"Mapwise", "tgchat_1004"},
    {"Circle 5", "tgchat_1005"}, {"Northlight", "tgchat_1006"}, {"Riverside School, 2011", "tgchat_1007"}, {"Board games", "tgchat_1008"},
  };

  /** Ties between circles: the bridges. */
  private static final String[][] BRIDGES = {
    {"v_blake", "p_lea"}, {"v_blake", "v_ari"}, {"p_mikhail", "v_ari"}, {"p_mikhail", "p_lea"}, {"v_conrad", "v_ari"},
    {"p_lydia", "p_maria"}, {"p_dinara", "p_claire"}, {"p_claire", "p_aleksei"}, {"p_ilya", "p_dima"}, {"p_tobias", "p_ivan"},
    {"p_owen", "v_conrad"}, {"p_nv", "p_ilya"}, {"p_nv", "p_kirill"}, {"p_tennis", "p_pierre"},
  };

  /** The answer for a demo request, or null when the path is not a graphs one. */
  public static String answer (String method, String path) {
    return answer(method, path, null);
  }

  /** The answer for a demo request with its JSON body (a circle's rename), or null when the path is not a graphs one. */
  public static String answer (String method, String path, String json) {
    if (path == null || !path.startsWith(Graphs.BASE)) return null;
    if ("PUT".equals(method) && path.startsWith(Graphs.BASE + "/circles/") && path.endsWith("/name")) {
      try {
        return rename(path, json);
      } catch (JSONException e) {
        return null;
      }
    }
    if (!"GET".equals(method)) return "{}";
    String route = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
    try {
      switch (route) {
        case Graphs.BASE: return new JSONObject().put("enabled", true).put("maxNodes", 80).put("maxNetworkNodes", 250).put("circleRename", true)
          .put("views", new JSONArray().put("network").put("person").put("path").put("meetings").put("pulse").put("health").put("issues").put("cards")).toString();
        case Graphs.BASE + "/network": return network().toString();
        case Graphs.BASE + "/pulse": return pulse().toString();
        case Graphs.BASE + "/health": return health().toString();
        case MemoryCards.PATH: return DemoMemorySources.read("/demo/memory-cards.json", "{\"view\":\"cards\",\"subjects\":[]}");
        case Graphs.BASE + "/issues": return issues().toString();
        case Graphs.BASE + "/meetings": return meetings(intParam(path, "days", 60)).toString();
        case Graphs.BASE + "/path": return path(param(path, "to"));
        default:
          if (route.startsWith(Graphs.BASE + "/person/")) return person(dec(route.substring((Graphs.BASE + "/person/").length())));
          return null;
      }
    } catch (JSONException e) {
      return null;
    }
  }

  /** Whether a demo request should fail like the gateway (unknown person 404): the error, or null. */
  public static SusException failure (String path) {
    if (path == null || !path.startsWith(Graphs.BASE)) return null;
    String route = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
    String who = route.startsWith(Graphs.BASE + "/person/") ? dec(route.substring((Graphs.BASE + "/person/").length()))
      : route.equals(Graphs.BASE + "/path") ? param(path, "to") : null;
    if (who != null && find(who) < 0) return new SusException(404, "Not in your people");
    return null;
  }

  // ---------------------------------------------------------------- network

  private static int circleOf (int i) { return Integer.parseInt(PEOPLE[i][2]); }

  private static int find (String idOrName) {
    if (idOrName == null) return -1;
    for (int i = 0; i < PEOPLE.length; i++) if (PEOPLE[i][0].equals(idOrName) || PEOPLE[i][1].equalsIgnoreCase(idOrName)) return i;
    // The demo's person picker names its registry people p_<voice> (PeopleDemo.pickable): v_blake is p_blake there.
    if (idOrName.startsWith("p_")) for (int i = 0; i < PEOPLE.length; i++) if (PEOPLE[i][0].equals("v_" + idOrName.substring(2))) return i;
    return -1;
  }

  /** Every tie: inside a circle each person to the next two, plus the bridges. [a, b, facts]. */
  private static List<int[]> ties () {
    List<int[]> out = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (int c = 0; c < CIRCLES.length; c++) {
      List<Integer> members = new ArrayList<>();
      for (int i = 0; i < PEOPLE.length; i++) if (circleOf(i) == c) members.add(i);
      int m = members.size();
      for (int k = 0; k < m; k++) {
        for (int step = 1; step <= (m > 5 ? 2 : 1); step++) {
          if (m < 2 || (step == 2 && m < 4)) continue;
          int a = members.get(k), b = members.get((k + step) % m);
          if (seen.add(Math.min(a, b) + ":" + Math.max(a, b))) out.add(new int[] {a, b, 3 + (a * 7 + b * 3) % 40});
        }
      }
    }
    for (String[] br : BRIDGES) {
      int a = find(br[0]), b = find(br[1]);
      if (seen.add(Math.min(a, b) + ":" + Math.max(a, b))) out.add(new int[] {a, b, 2 + (a + b) % 9});
    }
    return out;
  }

  private static JSONObject place (String ns, String kind, String name, String person) throws JSONException {
    JSONObject p = new JSONObject().put("ns", ns).put("kind", kind).put("name", name);
    if (person != null) p.put("person", person);
    return p;
  }

  private static JSONObject edge (int a, int b, int facts, double maxFacts) throws JSONException {
    int ca = circleOf(a), cb = circleOf(b);
    JSONArray ev = new JSONArray();
    JSONArray kinds = new JSONArray().put("fact");
    if (ca == cb && ca >= 0) {
      ev.put(new JSONObject().put("kind", "fact").put("count", facts).put("place", place(CIRCLES[ca][1], "group", CIRCLES[ca][0], null)));
      ev.put(new JSONObject().put("kind", "group").put("count", 1).put("place", place(CIRCLES[ca][1], "group", CIRCLES[ca][0], null)));
      kinds.put("group");
    } else {
      ev.put(new JSONObject().put("kind", "fact").put("count", facts).put("place", place("tg_" + (500 + b), "chat", PEOPLE[b][1], PEOPLE[b][0])));
      ev.put(new JSONObject().put("kind", "mention").put("count", 1).put("place", place("tg_" + (500 + b), "chat", PEOPLE[b][1], PEOPLE[b][0])));
      kinds.put("mention");
    }
    return new JSONObject().put("source", PEOPLE[a][0]).put("target", PEOPLE[b][0])
      .put("weight", Math.round(Math.log(1 + facts) / Math.log(1 + maxFacts) * 1000) / 1000.0).put("kinds", kinds).put("evidence", ev);
  }

  /**
   * Circles as the server sends them since 2026-11-19 late (worlds of people, ranked, with
   * their ties and names): every member of eight worlds (the demo's people and more made-up ones), ranked for the app's semantic zoom,
   * the strong ties among them (each person's two strongest to people ranked above them, bridges between circles marked),
   * and each circle's key, generated name, place title, what it is made of and its meetings. His renames stick.
   */
  private static final String[][] CIRCLE_PLACES = {
    // generated name, place title, kind, merged one-off chat (or ""), meeting title (or "")
    {"Circle 1", "Group 1", "group", "Event 14.06", "Meeting 1"},
    {"Lakeside", "Lakeside", "org", "33", ""},
    {"Kestrel", "Kestrel", "org", "", "Weekly team <-> Editors Meeting"},
    {"Mapwise partners", "Mapwise × Lakeside", "meetings", "", "Mapwise sync"},
    {"Circle 5", "Group 5 | example.org", "meetings", "", "Meeting 9"},
    {"Northlight crew (R-14)", "Р-14 | Нортлайт", "group", "", ""},
    {"Riverside School, class of 2011", "year2011@riverside.example", "group", "Quiz night 2014 2015", ""},
    {"Board game nights", "Клуб настолок", "group", "Турнир в субботу 🎲", ""},
  };
  private static final String[] FIRST = {"Alex", "Мария", "Ben", "Ольга", "Chris", "Никита", "Emma", "Пётр", "Jonas", "Юлия", "Kate", "Роман",
    "Leo", "Таня", "Mila", "Глеб", "Noah", "Вика", "Omar", "Аня"};
  private static final String[] LAST = {"Stone", "Иванова", "Fischer", "Белов", "Novak", "Егорова", "Reyes", "Зайцев", "Holm", "Кузнецова", "Park",
    "Соловьёв", "Brandt", "Лаптева", "Costa"};
  /** Extra made-up members per circle (on top of the demo's own people), so zooming in has someone to show. */
  private static final int[] EXTRA = {14, 26, 12, 8, 6, 9, 11, 13};
  private static final Map<String, String> RENAMED = new java.util.concurrent.ConcurrentHashMap<>();

  private static String circleKey (int c) { return CIRCLES[c][1]; }

  /** [id, name, circle, importance×1000] of every circle member: the demo's people first, then the made-up ones. */
  private static List<String[]> members () {
    List<String[]> out = new ArrayList<>();
    for (int i = 0; i < PEOPLE.length; i++) {
      int c = circleOf(i);
      if (c < 0) continue;
      out.add(new String[] {PEOPLE[i][0], PEOPLE[i][1], Integer.toString(c), Integer.toString(950 - (i * 37) % 420)});
    }
    int k = 0;
    for (int c = 0; c < CIRCLES.length; c++) {
      for (int j = 0; j < EXTRA[c]; j++, k++) {
        String name = FIRST[(k * 7 + c) % FIRST.length] + " " + LAST[(k * 5 + j) % LAST.length];
        out.add(new String[] {"x_" + c + "_" + j, name, Integer.toString(c), Integer.toString(480 - (k * 53) % 430)});
      }
    }
    return out;
  }

  private static JSONObject network () throws JSONException {
    List<String[]> ms = members();
    int n = ms.size();
    double[] imp = new double[n];
    int[] circle = new int[n];
    Map<String, Integer> at = new LinkedHashMap<>();
    for (int i = 0; i < n; i++) {
      imp[i] = Integer.parseInt(ms.get(i)[3]) / 1000.0;
      circle[i] = Integer.parseInt(ms.get(i)[2]);
      at.put(ms.get(i)[0], i);
    }
    // A few of the demo's people are in a second circle too (the bridges of the old demo).
    Map<Integer, List<Integer>> also = new LinkedHashMap<>();
    for (String[] br : BRIDGES) {
      Integer a = at.get(br[0]), b = at.get(br[1]);
      if (a == null || b == null || circle[a] == circle[b]) continue;
      also.computeIfAbsent(a, x -> new ArrayList<>());
      if (!also.get(a).contains(circle[b])) also.get(a).add(circle[b]);
    }
    // Reveal order: each circle's two most important first, then everyone by importance.
    List<Integer> byImp = new ArrayList<>();
    for (int i = 0; i < n; i++) byImp.add(i);
    byImp.sort((x, y) -> imp[x] != imp[y] ? Double.compare(imp[y], imp[x]) : ms.get(x)[0].compareTo(ms.get(y)[0]));
    Set<Integer> leads = new LinkedHashSet<>();
    for (int c = 0; c < CIRCLES.length; c++) {
      int got = 0;
      for (int i : byImp) if (circle[i] == c && got < 2) { leads.add(i); got++; }
    }
    List<Integer> order = new ArrayList<>();
    for (int i : byImp) if (leads.contains(i)) order.add(i);
    for (int i : byImp) if (!leads.contains(i)) order.add(i);
    int[] pos = new int[n];
    for (int k = 0; k < n; k++) pos[order.get(k)] = k;
    JSONArray nodes = new JSONArray(), edges = new JSONArray(), groups = new JSONArray(), bridges = new JSONArray();
    for (int k = 0; k < n; k++) {
      int i = order.get(k);
      String[] m = ms.get(i);
      int c = circle[i];
      JSONArray circles = new JSONArray().put(c);
      for (int o : also.getOrDefault(i, new ArrayList<>())) circles.put(o);
      JSONObject meta = new JSONObject().put("circle", c).put("circles", circles).put("importance", Math.round(imp[i] * 1000) / 1000.0)
        .put("last", day(1 + (i * 13) % 300)).put("ties", 2 + i % 9);
      if (leads.contains(i)) meta.put("lead", true);
      JSONObject node = new JSONObject().put("id", m[0]).put("kind", "person").put("label", label(m[1])).put("name", m[1]).put("group", c)
        .put("weight", Math.round(Math.sqrt(imp[i]) * 1000) / 1000.0).put("rank", n > 1 ? Math.round((1.0 - k / (double) (n - 1)) * 10000) / 10000.0 : 1.0)
        .put("link", "suslik://person/" + m[0]).put("subtitle", groupName(c)).put("detail", "in «" + groupName(c) + "»").put("meta", meta)
        .put("evidence", new JSONArray().put(circleEvidence(c, i)));
      if (circles.length() > 1) {
        node.put("flags", new JSONArray().put("bridge"));
        bridges.put(new JSONObject().put("id", m[0]).put("name", m[1]).put("score", (double) circles.length()).put("circles", circles));
      }
      nodes.put(node);
    }
    // Ties: each person's two strongest to people of their circle ranked above them; the bridges between circles.
    Set<String> seen = new HashSet<>();
    for (int k = 1; k < n; k++) {
      int i = order.get(k);
      List<Integer> above = new ArrayList<>();
      for (int q = 0; q < k; q++) if (circle[order.get(q)] == circle[i]) above.add(order.get(q));
      if (above.isEmpty()) continue;
      int first = above.get((i * 7) % above.size()), second = above.get((i * 3 + 1) % above.size());
      for (int j : new int[] {first, second}) {
        if (j == i || !seen.add(Math.min(i, j) + ":" + Math.max(i, j))) continue;
        edges.put(tie(ms, i, j, circle[i], 0.2 + ((i * 31 + j * 17) % 70) / 100.0, false, Math.min(pos[i], pos[j]), n));
      }
    }
    for (String[] br : BRIDGES) {
      Integer a = at.get(br[0]), b = at.get(br[1]);
      if (a == null || b == null || circle[a] == circle[b] || !seen.add(Math.min(a, b) + ":" + Math.max(a, b))) continue;
      edges.put(tie(ms, a, b, circle[b], 0.35 + ((a + b) % 40) / 100.0, true, Math.max(pos[a], pos[b]), n));
    }
    for (int c = 0; c < CIRCLES.length; c++) {
      JSONArray members = new JSONArray(), lead = new JSONArray();
      for (int i : byImp) if (circle[i] == c || also.getOrDefault(i, new ArrayList<>()).contains(c)) members.put(ms.get(i)[0]);
      for (int i : order) if (circle[i] == c && leads.contains(i) && lead.length() < 2) lead.put(ms.get(i)[0]);
      String[] pl = CIRCLE_PLACES[c];
      JSONObject g = new JSONObject().put("id", c).put("circle", c).put("key", circleKey(c)).put("color", c).put("kind", pl[2])
        .put("label", groupName(c)).put("placeLabel", pl[1].replace(" | ", " · ")).put("title", pl[1])
        .put("nameSource", RENAMED.containsKey(circleKey(c)) ? "owner" : "generated").put("generatedName", pl[0])
        .put("size", members.length()).put("shown", members.length()).put("members", members).put("leads", lead).put("last", day(1 + c * 9))
        .put("evidence", new JSONArray().put(circleEvidence(c, 0)))
        .put("places", new JSONArray().put(place(CIRCLES[c][1], "group", pl[1], null)));
      if (!pl[3].isEmpty()) g.put("merged", new JSONArray().put(new JSONObject().put("title", pl[3]).put("kind", "group")
        .put("reason", pl[3].matches(".*\\p{L}.*") ? "event" : "unnamed").put("members", 7)));
      if (!pl[4].isEmpty()) g.put("meetings", new JSONArray().put(new JSONObject().put("id", "demo-meeting-1").put("title", pl[4]).put("date", day(3 + c))
        .put("link", "suslik://meeting/demo-meeting-1")));
      groups.put(g);
    }
    return new JSONObject().put("view", "network").put("layout", "contexts").put("title", "Your circles").put("nodes", nodes).put("edges", edges).put("groups", groups)
      .put("bridges", bridges).put("dropped", new JSONArray().put(new JSONObject().put("title", "НоВыЙ 2030 гОд").put("kind", "group").put("reason", "event").put("members", 13)))
      .put("metrics", new JSONObject().put("people", n).put("circles", CIRCLES.length).put("candidates", 202).put("dropped", 126).put("ties", edges.length() * 3))
      .put("truncated", new JSONObject().put("total", n).put("shown", n)).put("cachedAt", isoNow()).put("stale", false);
  }

  private static String groupName (int c) {
    String own = RENAMED.get(circleKey(c));
    return own != null ? own : CIRCLE_PLACES[c][0];
  }

  private static JSONObject circleEvidence (int c, int salt) throws JSONException {
    String[] pl = CIRCLE_PLACES[c];
    if ("meetings".equals(pl[2])) {
      return new JSONObject().put("kind", "attended").put("strength", "strong").put("count", 4).put("id", "demo-meeting-1").put("title", pl[4])
        .put("date", day(3 + c)).put("place", place("meetings", "meetings", "Recorded meetings", null))
        .put("items", new JSONArray().put(new JSONObject().put("id", "demo-meeting-1").put("title", pl[4]).put("date", day(3 + c)).put("link", "suslik://meeting/demo-meeting-1")));
    }
    if ("org".equals(pl[2])) return new JSONObject().put("kind", "org").put("strength", "strong").put("count", 1).put("id", pl[0].toLowerCase(Locale.ROOT) + ".io").put("title", pl[0]);
    return new JSONObject().put("kind", "group").put("strength", "strong").put("count", 1).put("id", CIRCLES[c][1]).put("title", pl[1])
      .put("date", day(2 + (salt + c) % 9)).put("first", day(900 + c * 40)).put("members", 9 + c * 2)
      .put("place", place(CIRCLES[c][1], "group", pl[1], null));
  }

  private static JSONObject tie (List<String[]> ms, int a, int b, int c, double w, boolean bridge, int rankPos, int n) throws JSONException {
    JSONObject ev = circleEvidence(c, a + b);
    String kind = ev.getString("kind").equals("attended") ? "attended" : "group";
    if (kind.equals("group")) ev = ev.put("kind", "group");
    JSONObject e = new JSONObject().put("source", ms.get(a)[0]).put("target", ms.get(b)[0]).put("weight", Math.round(w * 1000) / 1000.0)
      .put("kinds", new JSONArray().put(kind)).put("strength", "strong").put("evidence", new JSONArray().put(ev))
      .put("detail", kind.equals("attended") ? "both at 4 meetings" : "both in group «" + CIRCLE_PLACES[c][1] + "»")
      .put("rank", n > 1 ? Math.round((1.0 - rankPos / (double) (n - 1)) * 10000) / 10000.0 : 1.0);
    if (bridge) e.put("bridge", true);
    return e;
  }

  /** PUT /api/v1/graphs/circles/&lt;key&gt;/name in the demo: his name sticks until he clears it. */
  private static String rename (String path, String json) throws JSONException {
    String key = dec(path.substring((Graphs.BASE + "/circles/").length(), path.length() - "/name".length()));
    int c = -1;
    for (int i = 0; i < CIRCLES.length; i++) if (circleKey(i).equals(key)) c = i;
    if (c < 0) return null;
    JSONObject body = json == null || json.isEmpty() ? new JSONObject() : new JSONObject(json);
    String name = body.isNull("name") ? "" : body.optString("name", "").trim();
    if (name.isEmpty()) RENAMED.remove(key);
    else RENAMED.put(key, name);
    return new JSONObject().put("key", key).put("label", groupName(c)).put("nameSource", name.isEmpty() ? "generated" : "owner")
      .put("generatedName", CIRCLE_PLACES[c][0]).put("placeLabel", CIRCLE_PLACES[c][1]).toString();
  }

  /** "Blake Ito" → "Blake Ito"; long names cut to 24 like the server. */
  private static String label (String name) {
    return name.length() <= 24 ? name : name.substring(0, 23) + "…";
  }

  // ---------------------------------------------------------------- person

  private static String person (String who) throws JSONException {
    int center = find(who);
    if (center < 0) return null;
    List<int[]> ties = ties();
    double maxFacts = 1;
    for (int[] t : ties) maxFacts = Math.max(maxFacts, t[2]);
    Set<Integer> direct = new LinkedHashSet<>();
    for (int[] t : ties) {
      if (t[0] == center) direct.add(t[1]);
      if (t[1] == center) direct.add(t[0]);
    }
    Set<Integer> indirect = new LinkedHashSet<>();
    for (int[] t : ties) {
      if (direct.contains(t[0]) && t[1] != center && !direct.contains(t[1])) indirect.add(t[1]);
      if (direct.contains(t[1]) && t[0] != center && !direct.contains(t[0])) indirect.add(t[0]);
    }
    Set<Integer> all = new LinkedHashSet<>();
    all.add(center);
    all.addAll(direct);
    for (int i : indirect) if (all.size() < 40) all.add(i);
    JSONArray nodes = new JSONArray(), edges = new JSONArray(), groups = new JSONArray();
    Set<Integer> circles = new LinkedHashSet<>();
    for (int i : all) {
      int c = circleOf(i);
      if (c >= 0) circles.add(c);
      JSONObject n = new JSONObject().put("id", PEOPLE[i][0]).put("kind", "person").put("label", label(PEOPLE[i][1])).put("name", PEOPLE[i][1])
        .put("group", c).put("weight", i == center ? 1 : direct.contains(i) ? 0.7 : 0.35).put("link", "suslik://person/" + PEOPLE[i][0])
        .put("meta", new JSONObject().put("circle", c >= 0 ? (Object) c : JSONObject.NULL));
      if (c >= 0) n.put("subtitle", CIRCLES[c][0]);
      if (i == center) n.put("focus", true).put("pin", new JSONArray().put(0).put(0)).put("detail", direct.size() * 3 + " people");
      else if (!direct.contains(i)) n.put("flags", new JSONArray().put("indirect"));
      nodes.put(n);
    }
    for (int[] t : ties) if (all.contains(t[0]) && all.contains(t[1])) edges.put(edge(t[0], t[1], t[2], maxFacts));
    for (int c : circles) groups.put(new JSONObject().put("id", c).put("label", CIRCLES[c][0]).put("size", 20 + c * 3).put("circle", c).put("color", c));
    return new JSONObject().put("view", "person").put("title", "Network around " + PEOPLE[center][1]).put("nodes", nodes).put("edges", edges)
      .put("groups", groups).put("subject", new JSONObject().put("id", PEOPLE[center][0]).put("name", PEOPLE[center][1]).put("link", "suslik://person/" + PEOPLE[center][0]))
      .put("metrics", new JSONObject().put("ties", direct.size() * 3).put("circle", circleOf(center)))
      .put("truncated", new JSONObject().put("total", all.size() + 12).put("shown", all.size())).put("cachedAt", isoNow()).put("stale", false).toString();
  }

  // ---------------------------------------------------------------- path

  private static String path (String to) throws JSONException {
    int target = find(to);
    if (target < 0) return null;
    List<int[]> ties = ties();
    int c = circleOf(target);
    boolean direct = c == 0 || c == 2 || c == 3 || c == 1;
    List<Integer> mutual = new ArrayList<>();
    for (int[] t : ties) {
      int other = t[0] == target ? t[1] : t[1] == target ? t[0] : -1;
      if (other >= 0 && circleOf(other) >= 0 && mutual.size() < 6) mutual.add(other);
    }
    for (int i = 0; i < PEOPLE.length && mutual.size() < 5; i++) if (i != target && circleOf(i) == c && !mutual.contains(i)) mutual.add(i);
    JSONArray nodes = new JSONArray(), edges = new JSONArray();
    String you = "p_you";
    nodes.put(new JSONObject().put("id", you).put("kind", "you").put("label", "You").put("name", "Adrian").put("group", 0).put("weight", 1).put("focus", true)
      .put("pin", new JSONArray().put(-0.82).put(0)));
    nodes.put(new JSONObject().put("id", PEOPLE[target][0]).put("kind", "person").put("label", label(PEOPLE[target][1])).put("name", PEOPLE[target][1])
      .put("group", 0).put("weight", 1).put("focus", true).put("link", "suslik://person/" + PEOPLE[target][0]).put("pin", new JSONArray().put(0.82).put(0))
      .put("detail", "120 facts in " + PEOPLE[target][1] + "'s chat"));
    JSONArray places = new JSONArray();
    if (direct) {
      String[][] shared = {
        {"tg_" + (500 + target), "chat", PEOPLE[target][1]},
        {"gmail_" + PEOPLE[target][0], "email", PEOPLE[target][1]},
        {c >= 0 ? CIRCLES[c][1] : "tgchat_9", "group", c >= 0 ? CIRCLES[c][0] : "Group"},
        {"meetings", "meetings", "Recorded meetings"},
      };
      for (String[] s : shared) {
        JSONObject p = place(s[0], s[1], s[2], "chat".equals(s[1]) || "email".equals(s[1]) ? PEOPLE[target][0] : null);
        places.put(p);
        String id = "ns:" + s[0];
        nodes.put(new JSONObject().put("id", id).put("kind", "place").put("label", label(s[2])).put("name", s[2]).put("group", 2).put("weight", 0.5).put("place", p));
        edges.put(new JSONObject().put("source", id).put("target", you).put("weight", 0.4).put("kinds", new JSONArray().put(s[1])));
        edges.put(new JSONObject().put("source", id).put("target", PEOPLE[target][0]).put("weight", 0.4).put("kinds", new JSONArray().put(s[1])));
      }
    }
    JSONArray mutualIds = new JSONArray();
    for (int m : mutual) {
      mutualIds.put(PEOPLE[m][0]);
      nodes.put(new JSONObject().put("id", PEOPLE[m][0]).put("kind", "person").put("label", label(PEOPLE[m][1])).put("name", PEOPLE[m][1]).put("group", 1)
        .put("weight", 0.6).put("subtitle", "mutual contact").put("flags", new JSONArray().put("mutual")).put("link", "suslik://person/" + PEOPLE[m][0]));
      edges.put(new JSONObject().put("source", you).put("target", PEOPLE[m][0]).put("weight", 0.5).put("kinds", new JSONArray().put("fact"))
        .put("evidence", new JSONArray().put(new JSONObject().put("kind", "fact").put("count", 12 + m).put("place", place("tg_" + (500 + m), "chat", PEOPLE[m][1], PEOPLE[m][0])))));
      edges.put(new JSONObject().put("source", PEOPLE[m][0]).put("target", PEOPLE[target][0]).put("weight", 0.45).put("kinds", new JSONArray().put("fact").put("group"))
        .put("evidence", new JSONArray().put(new JSONObject().put("kind", "group").put("count", 1).put("place", place(c >= 0 ? CIRCLES[c][1] : "tgchat_9", "group", c >= 0 ? CIRCLES[c][0] : "Group", null)))
          .put(new JSONObject().put("kind", "attended").put("source", "demo-meeting-1").put("title", "Meeting 1").put("date", day(21)).put("link", "suslik://meeting/demo-meeting-1"))));
    }
    JSONArray groups = new JSONArray().put(new JSONObject().put("id", 0).put("label", "you and them").put("color", 0))
      .put(new JSONObject().put("id", 1).put("label", "mutual contacts").put("color", 1)).put(new JSONObject().put("id", 2).put("label", "shared places").put("color", 2));
    JSONObject summary = new JSONObject().put("direct", direct).put("places", places).put("mutual", mutualIds).put("mutualTotal", mutual.size() * 4 + 3).put("chain", JSONObject.NULL);
    // The evidence ladder (graph-tools evidence.py): what ties you directly, and who is only named together with them
    // (a bookseller from one meeting's summary): listed apart, never drawn, never an introducer.
    if (direct) summary.put("directEvidence", new JSONArray()
      .put(new JSONObject().put("kind", "dm").put("strength", "strong").put("count", 120).put("id", "tg_" + (500 + target)).put("title", PEOPLE[target][1]).put("date", day(3))
        .put("link", "suslik://person/" + PEOPLE[target][0]))
      .put(new JSONObject().put("kind", "attended").put("strength", "strong").put("count", 2).put("id", "demo-meeting-1").put("title", "Meeting 1").put("date", day(21))
        .put("items", new JSONArray().put(new JSONObject().put("id", "demo-meeting-1").put("title", "Meeting 1").put("date", day(21)).put("link", "suslik://meeting/demo-meeting-1"))
          .put(new JSONObject().put("id", "demo-caterers").put("title", "Caterers for the fair, menu and seating").put("date", day(25)).put("link", "suslik://meeting/demo-caterers")))));
    int named = find("p_aleksei");
    if (named >= 0 && named != target) summary.put("alsoMentioned", new JSONArray().put(new JSONObject().put("id", PEOPLE[named][0]).put("name", PEOPLE[named][1])
      .put("link", "suslik://person/" + PEOPLE[named][0]).put("evidence", new JSONArray().put(new JSONObject().put("kind", "meeting").put("strength", "weak").put("count", 1)
        .put("id", "demo-bookshops").put("title", "The future of small bookshops in the AI era").put("date", day(32)).put("link", "suslik://meeting/demo-bookshops")
        .put("items", new JSONArray().put(new JSONObject().put("id", "demo-bookshops").put("title", "The future of small bookshops in the AI era").put("date", day(32)).put("link", "suslik://meeting/demo-bookshops")))))))
      .put("alsoMentionedTotal", 3);
    return new JSONObject().put("view", "path").put("title", "How you know " + PEOPLE[target][1]).put("nodes", nodes).put("edges", edges).put("groups", groups)
      .put("subject", new JSONObject().put("id", PEOPLE[target][0]).put("name", PEOPLE[target][1]).put("link", "suslik://person/" + PEOPLE[target][0]))
      .put("source", new JSONObject().put("id", you).put("name", "Adrian").put("you", true)).put("summary", summary).put("cachedAt", isoNow()).put("stale", false).toString();
  }

  // ---------------------------------------------------------------- meetings

  /** [recording id or "", title, days ago, topics…; people after "|"] */
  private static final String[][] MEETINGS = {
    {"demo-startup", "Meeting 2", "0", "Topic 1", "Topic 2", "|", "p_owen"},
    {"demo-inkind", "Meeting 3", "0", "Topic 1", "hiring", "|", "p_maria"},
    {"", "Meeting 4", "3", "Topic 3", "Topic 4", "Topic 5", "|", "p_lea"},
    {"", "Meeting 5", "6", "Topic 3", "Topic 6", "|", "p_tobias"},
    {"", "Coffee with Ilya", "9", "Topic 5", "bookshops", "|", "p_ilya"},
    {"demo-meeting-1", "Meeting 1", "21", "Topic 1", "Old Town", "|", "v_blake"},
    {"demo-kestrel", "Kestrel growth: signups and B2B outreach", "24", "B2B outreach", "Topic 2", "|", "v_ari"},
    {"demo-greenhouse", "Greenhouse supplier showroom tour", "25", "Old Town", "seedlings", "|"},
    {"demo-caterers", "Meeting 6", "25", "Topic 2", "Topic 7", "|", "p_rick"},
    {"", "Meeting 7", "29", "Topic 8", "Topic 5", "Topic 3", "|", "p_mikhail"},
    {"demo-bookshops", "The future of small bookshops in the AI era", "32", "bookshops", "Topic 2", "|", "p_ilya"},
    {"", "Meeting 8", "40", "Old Town", "Topic 1", "|", "v_blake", "p_owen"},
  };

  private static JSONObject meetings (int days) throws JSONException {
    JSONArray nodes = new JSONArray(), edges = new JSONArray();
    Map<String, Integer> topicCount = new LinkedHashMap<>(), personCount = new LinkedHashMap<>();
    List<String[]> shown = new ArrayList<>();
    for (String[] m : MEETINGS) if (Integer.parseInt(m[2]) <= days) shown.add(m);
    for (String[] m : shown) {
      boolean people = false;
      for (int k = 3; k < m.length; k++) {
        if ("|".equals(m[k])) { people = true; continue; }
        Map<String, Integer> map = people ? personCount : topicCount;
        map.put(m[k], map.containsKey(m[k]) ? map.get(m[k]) + 1 : 1);
      }
    }
    int max = 1;
    for (int v : topicCount.values()) max = Math.max(max, v);
    for (int k = 0; k < shown.size(); k++) {
      String[] m = shown.get(k);
      String day = day(Integer.parseInt(m[2]));
      String id = "m:demo-" + k;
      JSONObject n = new JSONObject().put("id", id).put("kind", "meeting").put("label", GraphText.date(day, day)).put("name", m[1]).put("group", 0)
        .put("weight", 0.8).put("subtitle", day).put("meta", new JSONObject().put("date", day).put("recordingId", m[0].isEmpty() ? JSONObject.NULL : m[0]));
      if (!m[0].isEmpty()) n.put("link", "suslik://meeting/" + m[0]);
      nodes.put(n);
      boolean people = false;
      for (int j = 3; j < m.length; j++) {
        if ("|".equals(m[j])) { people = true; continue; }
        int count = (people ? personCount : topicCount).get(m[j]);
        if (count < 2) continue; // named in two or more, as the server
        String target = people ? m[j] : "t:" + m[j].toLowerCase(Locale.ROOT);
        edges.put(new JSONObject().put("source", id).put("target", target).put("weight", 1).put("kinds", new JSONArray().put(people ? "meeting" : "mention")));
      }
    }
    int topics = 0, people = 0;
    for (Map.Entry<String, Integer> t : personCount.entrySet()) {
      if (t.getValue() < 2) continue;
      int i = find(t.getKey());
      people++;
      nodes.put(new JSONObject().put("id", t.getKey()).put("kind", "person").put("label", label(PEOPLE[i][1])).put("name", PEOPLE[i][1]).put("group", 1)
        .put("weight", Math.min(1, t.getValue() / (double) max)).put("subtitle", "in " + t.getValue() + " meetings").put("link", "suslik://person/" + t.getKey())
        .put("meta", new JSONObject().put("meetings", t.getValue())));
    }
    for (Map.Entry<String, Integer> t : topicCount.entrySet()) {
      if (t.getValue() < 2) continue;
      topics++;
      nodes.put(new JSONObject().put("id", "t:" + t.getKey().toLowerCase(Locale.ROOT)).put("kind", "topic").put("label", t.getKey()).put("name", t.getKey()).put("group", 2)
        .put("weight", t.getValue() / (double) max).put("subtitle", "in " + t.getValue() + " meetings").put("meta", new JSONObject().put("meetings", t.getValue())));
    }
    JSONArray groups = new JSONArray().put(new JSONObject().put("id", 0).put("label", "meetings").put("color", 0))
      .put(new JSONObject().put("id", 1).put("label", "people").put("color", 1)).put(new JSONObject().put("id", 2).put("label", "topics").put("color", 2));
    // Storylines: meetings that share people and topics, most recently active first (oldest meeting first inside).
    JSONArray threads = new JSONArray(), loose = new JSONArray();
    String[][] lines = {{"Thread 1", "Topic 1", "Old Town"}, {"Thread 2", "Topic 3", "Topic 5"}};
    Set<Integer> used = new HashSet<>();
    for (String[] line : lines) {
      JSONArray ms = new JSONArray();
      for (int k = shown.size() - 1; k >= 0; k--) {
        String[] m = shown.get(k);
        boolean hit = false;
        for (int j = 3; j < m.length; j++) if (m[j].equals(line[1]) || m[j].equals(line[2])) hit = true;
        if (!hit || used.contains(k)) continue;
        used.add(k);
        ms.put(meetingJson(k, m));
      }
      if (ms.length() >= 2) threads.put(new JSONObject().put("id", "th:" + line[0].toLowerCase(Locale.ROOT)).put("title", line[0])
        .put("topics", new JSONArray().put(line[1]).put(line[2])).put("people", new JSONArray()).put("meetings", ms));
    }
    for (int k = 0; k < shown.size(); k++) if (!used.contains(k)) loose.put(meetingJson(k, shown.get(k)));
    return new JSONObject().put("view", "meetings").put("threads", threads).put("loose", loose).put("title", "Meetings of the last " + days + " days").put("nodes", nodes).put("edges", edges).put("groups", groups)
      .put("metrics", new JSONObject().put("meetings", shown.size() + (days >= 60 ? 30 : 0)).put("shownMeetings", shown.size()).put("people", people).put("topics", topics).put("days", days))
      .put("cachedAt", isoNow()).put("stale", false);
  }

  private static JSONObject meetingJson (int k, String[] m) throws JSONException {
    JSONObject o = new JSONObject().put("id", "m:demo-" + k).put("title", m[1]).put("date", day(Integer.parseInt(m[2])));
    if (!m[0].isEmpty()) o.put("link", "suslik://meeting/" + m[0]).put("recordingId", m[0]);
    JSONArray topics = new JSONArray(), people = new JSONArray();
    boolean p = false;
    for (int j = 3; j < m.length; j++) {
      if ("|".equals(m[j])) { p = true; continue; }
      (p ? people : topics).put(m[j]);
    }
    return o.put("topics", topics).put("people", people);
  }

  // ---------------------------------------------------------------- pulse

  private static JSONObject pulseItem (String id, int[] months, double recent, double before, int lately, int lastAgo, String first, int telegram, int email, int meetings, String why) throws JSONException {
    int i = find(id);
    JSONArray m = new JSONArray();
    for (int v : months) m.put(v);
    JSONObject src = new JSONObject();
    if (telegram > 0) src.put("telegram", telegram);
    if (email > 0) src.put("email", email);
    if (meetings > 0) src.put("meetings", meetings);
    JSONObject o = new JSONObject().put("id", id).put("name", PEOPLE[i][1]).put("link", "suslik://person/" + id).put("months", m)
      .put("recentPerMonth", recent).put("beforePerMonth", before).put("lately", lately).put("last", day(lastAgo)).put("first", first).put("sources", src);
    if (why != null) o.put("why", why);
    return o;
  }

  private static JSONObject pulse () throws JSONException {
    JSONArray months = new JSONArray();
    Calendar c = utc();
    c.set(Calendar.DAY_OF_MONTH, 1);
    c.add(Calendar.MONTH, -11);
    for (int k = 0; k < 12; k++) {
      months.put(String.format(Locale.US, "%04d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1));
      c.add(Calendar.MONTH, 1);
    }
    String thisYear = day(0).substring(0, 4);
    JSONArray rising = new JSONArray()
      .put(pulseItem("p_lea", new int[] {0, 0, 0, 0, 0, 0, 0, 0, 1, 4, 9, 7}, 10, 0.2, 7, 2, thisYear + "-05-29", 21, 6, 3, "10.0 active days a month lately, new this year"))
      .put(pulseItem("p_tobias", new int[] {0, 0, 0, 0, 0, 0, 0, 0, 0, 2, 6, 5}, 6, 0, 4, 3, thisYear + "-09-02", 9, 11, 2, "6.0 active days a month lately, new this year"))
      .put(pulseItem("p_owen", new int[] {0, 0, 0, 0, 0, 0, 1, 0, 2, 3, 5, 6}, 5.5, 0.3, 5, 0, thisYear + "-06-14", 14, 8, 4, "5.5 active days a month lately, new this year"))
      .put(pulseItem("p_yuki", new int[] {0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 3, 4}, 3.5, 0, 3, 5, thisYear + "-10-01", 6, 2, 1, "3.5 active days a month lately, new this year"));
    JSONArray fading = new JSONArray()
      .put(pulseItem("p_ilya", new int[] {11, 9, 8, 7, 8, 6, 7, 5, 4, 2, 1, 0}, 1, 7, 0, 48, "2016-01-09", 1200, 3, 6, "7.0 active days a month before, 1.0 lately"))
      .put(pulseItem("p_claire", new int[] {4, 5, 3, 4, 4, 3, 3, 2, 1, 1, 0, 0}, 0.5, 3.4, 0, 55, "2019-03-02", 210, 14, 0, "3.4 active days a month before, 0.5 lately"))
      .put(pulseItem("p_tennis", new int[] {6, 6, 7, 5, 6, 4, 5, 3, 1, 0, 0, 0}, 0, 5.2, 0, 70, "2024-04-20", 380, 0, 0, "5.2 active days a month before, 0.0 lately"));
    JSONArray lately = new JSONArray()
      .put(pulseItem("p_mikhail", new int[] {20, 22, 19, 25, 23, 21, 24, 26, 22, 25, 23, 13}, 23, 22, 13, 0, "2017-03-04", 2500, 40, 12, null))
      .put(pulseItem("v_blake", new int[] {0, 0, 0, 0, 0, 0, 0, 2, 3, 5, 6, 4}, 6, 1, 4, 1, thisYear + "-07-01", 25, 18, 3, null))
      .put(pulseItem("v_ari", new int[] {8, 9, 10, 9, 11, 10, 12, 9, 10, 11, 9, 6}, 10, 10, 6, 0, "2021-01-12", 640, 20, 30, null))
      .put(pulseItem("p_owen", new int[] {0, 0, 0, 0, 0, 0, 1, 0, 2, 3, 5, 6}, 5.5, 0.3, 5, 0, thisYear + "-06-14", 14, 8, 4, null))
      .put(pulseItem("p_lea", new int[] {0, 0, 0, 0, 0, 0, 0, 0, 1, 4, 9, 7}, 10, 0.2, 7, 2, thisYear + "-05-29", 21, 6, 3, null))
      .put(pulseItem("v_conrad", new int[] {2, 3, 2, 1, 3, 2, 4, 3, 2, 3, 4, 3}, 3, 2.6, 3, 4, "2022-08-08", 120, 33, 9, null));
    return new JSONObject().put("view", "pulse").put("months", months)
      .put("asOf", new JSONObject().put("meetings", day(2)).put("telegram", day(8)).put("email", day(1))).put("today", day(0))
      .put("fading", fading).put("rising", rising).put("lately", lately).put("top", new JSONArray())
      .put("counts", new JSONObject().put("people", 450).put("fading", fading.length()).put("rising", rising.length()).put("lately", 70))
      .put("cachedAt", isoNow()).put("stale", false);
  }

  // ---------------------------------------------------------------- health and issues

  private static JSONObject source (String id, String label, int namespaces, int episodes, int newestAgo, int writeAgo, Integer every, int w24, int w7, String status) throws JSONException {
    return new JSONObject().put("id", id).put("label", label).put("namespaces", namespaces).put("episodes", episodes)
      .put("newest", day(newestAgo) + "T07:50:00Z").put("lastWrite", day(writeAgo) + "T05:13:49Z").put("expectEveryDays", every == null ? JSONObject.NULL : every)
      .put("written24h", w24).put("written7d", w7).put("ageDays", writeAgo).put("dataAgeDays", newestAgo).put("status", status);
  }

  private static JSONObject health () throws JSONException {
    String tgStatus = telegramStatus();
    boolean fresh = !"stale".equals(tgStatus);
    int tgAge = fresh ? 0 : 8;
    JSONArray sources = new JSONArray()
      .put(source("telegram", "Telegram chats", 400, 18680, tgAge, 0, 2, fresh ? 14 : 2, fresh ? 96 : 2, tgStatus))
      .put(source("groups", "Telegram groups", 120, 6000, tgAge, 0, 2, fresh ? 6 : 3, fresh ? 41 : 3, tgStatus))
      .put(source("whatsapp", "WhatsApp chats", 212, 3000, 1, 1, 2, 9, 40, "ok"))
      .put(source("wagroups", "WhatsApp groups", 18, 456, 1, 1, 2, 3, 20, "ok"))
      .put(source("email", "Email", 4500, 13579, 1, 1, 2, 4, 68, "ok"))
      .put(source("meetings", "Meetings", 1, 321, 2, 2, 7, 0, 9, "ok"))
      .put(source("assistant", "Assistant", 3, 345, 0, 0, null, 6, 40, "manual"))
      .put(source("location", "Locations", 1, 246, 10, 10, null, 0, 1, "ok"))
      .put(source("notes", "Notes and diary", 2, 1234, 1, 0, null, 3, 25, "manual"))
      // namespaces of no known source (the setup page of "Other memory" removes them one by one)
      .put(source("other", "Other memory", 2, 25, 55, 55, null, 0, 0, "manual"))
      // a catalog connector's memory (Oura, memory on: its own namespace cx_oura)
      .put(source("cx_oura", "Oura", 1, 412, 0, 0, 1, 4, 28, "ok"));
    JSONArray warnings = new JSONArray();
    if (!fresh) {
      warnings.put(new JSONObject().put("level", "warn").put("source", "telegram").put("text", "Telegram chats: 8 days behind (newest " + day(8) + ", last import " + day(0) + ")"))
        .put(new JSONObject().put("level", "warn").put("source", "groups").put("text", "Telegram groups: 8 days behind (newest " + day(8) + ", last import " + day(0) + ")"));
    }
    warnings.put(new JSONObject().put("level", "info").put("source", "other").put("text", "25 entries in memory come from none of your sources"));
    warnings.put(new JSONObject().put("level", "warn").put("source", "catalog").put("text", "Not kept in memory: Google Calendar, Google Contacts, Slack. Suslik reads them directly."));
    JSONArray catalog = new JSONArray()
      .put(cat("telegram", "Telegram", true, 24680, tgAge, "2016-04-01", tgStatus, "Backed up daily to the vault", 0, "telegram", "groups"))
      .put(cat("whatsapp", "WhatsApp", true, 3456, 1, "2021-06-01", "ok", "Backed up daily to the vault", 1, "whatsapp", "wagroups"))
      .put(cat("gmail", "Gmail", true, 13579, 1, "2013-01-01", "ok", "Imported every day", -1, "email"))
      .put(cat("meetings", "Meetings", true, 321, 2, "2025-04-01", "ok", "Each recording after it is processed", -1, "meetings"))
      .put(cat("calendar", "Google Calendar", false, 0, -1, null, "outside", "Suslik reads it directly", -1))
      .put(cat("contacts", "Google Contacts", false, 0, -1, null, "outside", "Suslik reads it directly", -1))
      .put(cat("location", "Google Maps timeline", true, 246, 10, "2017-01-01", "ok", "Each Timeline export you send", -1, "location"))
      // fed every few hours by its job (notes-incremental); the catalog still says manual (it has no cadence of its own)
      .put(cat("notes", "Notes and diary", true, 1234, 1, "2019-01-01", "manual", "Your diary and notes are added to memory every few hours", -1, "notes"))
      // Garmin's connector with its feeding on and nothing in memory yet (its page says why)
      .put(cat("garmin", "Garmin", false, 0, -1, null, "waiting", "Its data goes into memory only while Feed into memory is on", -1, "cx_garmin"))
      .put(cat("slack", "Slack", false, 0, -1, null, "outside", "Read and written through Slack's own tools", -1))
      // the connectors' sources, after the built-in ones in the server's order (no fixed list on the phone)
      .put(cat("cx-oura", "Oura", true, 412, 0, "2025-11-27", "ok", "Fetched every 6 hours by its connector", -1, "cx_oura"));
    if (DemoConnect.installed("my-weather")) catalog.put(cat("cx-my-weather", "Weather", false, 0, -1, null, "off", "Your own connector; memory is off until you turn it on", -1, "cx_my_weather"));
    return new JSONObject().put("view", "health").put("generatedAt", isoNow()).put("catalog", catalog)
      .put("totals", new JSONObject().put("namespaces", 5000).put("episodes", 80000).put("entities", 170000).put("linkedEntities", 4000).put("facts", 250000).put("entitiesWithoutFacts", 40000))
      .put("sources", sources)
      .put("dates", new JSONObject().put("future", 100).put("before1990", 250).put("invalidBeforeValid", 10).put("undated", 60000))
      .put("registry", new JSONObject().put("active", 2000).put("merged", 400).put("pendingQuestions", 9))
      .put("network", new JSONObject().put("people", 600).put("ties", 1800).put("circles", 12))
      .put("history", new JSONObject().put("ended", 24000).put("pastPlans", 1240))
      .put("warnings", warnings).put("cachedAt", isoNow()).put("stale", false);
  }

  private static JSONObject cat (String id, String label, boolean inGraph, int episodes, int newestAgo, String oldest, String status, String how, int exportAgo, String... sources) throws JSONException {
    JSONArray gs = new JSONArray();
    for (String x : sources) gs.put(x);
    String note = inGraph ? "In memory: " + episodes + " entries, " + oldest + " to " + day(newestAgo) + ". " + how + "."
      : (sources.length == 0 ? "Not kept in memory. " + how + "." : "Nothing in memory yet. " + how + ".");
    JSONObject o = new JSONObject().put("id", id).put("label", label).put("inGraph", inGraph).put("graphSources", gs).put("episodes", episodes)
      .put("status", status).put("how", how).put("note", note);
    if (newestAgo >= 0) o.put("newest", day(newestAgo));
    if (oldest != null) o.put("oldest", oldest);
    o.put("export", exportAgo >= 0 ? new JSONObject().put("where", "vault/" + label).put("lastWrite", day(exportAgo) + "T04:10:00Z") : JSONObject.NULL);
    return o;
  }

  private static JSONObject act (String kind, String label) throws JSONException {
    return new JSONObject().put("kind", kind).put("label", label).put("available", true);
  }

  /** "Not a person" on a junk person (POST …/not-person {what}): one tap marks it as what the server guessed. */
  private static JSONObject notPerson (String people, String id, String what) throws JSONException {
    return act("not_person", "Not a person").put("method", "POST").put("path", people + id + "/not-person").put("body", new JSONObject().put("what", what));
  }

  /**
   * A fact whose dates cannot be right, as the server sends it (graph-tools date_issue): its plain problem and the three
   * answers (Fix date, Remove, Keep as is), then Ask Suslik. [end] null: dated more than a year ahead.
   */
  private static JSONObject badDate (String uuid, String fact, String start, String end, String ns, String kind, String place) throws JSONException {
    String path = Graphs.FACTS + uuid + "/";
    boolean ends = end != null;
    String why = ends ? "it ends before it starts" : "it is dated more than a year ahead";
    return new JSONObject().put("id", "bad_date:" + uuid).put("kind", "bad_date").put("severity", "low")
      .put("title", fact).put("detail", why + "; in " + place)
      .put("subject", new JSONObject().put("type", "fact").put("uuid", uuid).put("fact", fact).put("validAt", start).put("invalidAt", ends ? end : JSONObject.NULL)
        .put("problem", ends ? "ends_before_start" : "far_future").put("place", place(ns, kind, place, null)))
      .put("actions", new JSONArray()
        .put(act("fix_date", "Fix date").put("method", "POST").put("path", path + "date").put("body", new JSONObject().put("date", start)).put("input", "date"))
        .put(act("remove", "Remove").put("method", "POST").put("path", path + "remove").put("body", new JSONObject()))
        .put(act("fine", "Keep as is").put("method", "POST").put("path", path + "fine").put("body", new JSONObject()))
        .put(act("ask", "Ask Suslik").put("prompt", "This fact in my memory has a wrong date (" + why + "): «" + fact + "». What is the right date?")))
      .put("score", 0);
  }

  private static JSONObject issues () throws JSONException {
    JSONArray items = new JSONArray();
    String people = "/api/v1/meetings/v1/people/";
    boolean stale = "stale".equals(telegramStatus());
    if (stale) items.put(new JSONObject().put("id", "stale_source:telegram").put("kind", "stale_source").put("severity", "high")
      .put("title", "Telegram chats: nothing newer than " + day(8) + " (8 days)").put("detail", "last write " + day(0) + ", newest data " + day(8) + "; expected every 2 days")
      .put("subject", new JSONObject().put("type", "source").put("id", "telegram").put("label", "Telegram chats").put("lastWrite", day(0) + "T05:13:49Z").put("newest", day(8) + "T07:50:00Z"))
      .put("actions", new JSONArray().put(act("ask", "Ask Suslik").put("prompt", "Memory has nothing from Telegram chats newer than " + day(8) + " (last import " + day(0) + "). Why is the import not bringing new data?")))
      .put("score", 8));
    items.put(new JSONObject().put("id", "junk_person:p_nv").put("kind", "junk_person").put("severity", "high")
      .put("title", "«Н.В.?» is listed as a person").put("detail", "named like a question; linked to 34 people in your network")
      .put("subject", new JSONObject().put("type", "person").put("id", "p_nv").put("name", "Н.В.?").put("link", "suslik://person/p_nv"))
      .put("actions", new JSONArray().put(act("open", "Open").put("link", "suslik://person/p_nv"))
        .put(notPerson(people, "p_nv", "junk"))
        .put(act("rename", "Rename").put("method", "POST").put("path", people + "p_nv/rename").put("body", new JSONObject().put("name", "Н.В.?")).put("input", "name"))
        .put(act("ask", "Ask Suslik").put("prompt", "«Н.В.?» (p_nv) in my people registry is not a real person. What is it, and how should we clean it up?")))
      .put("score", 34));
    items.put(new JSONObject().put("id", "junk_person:p_tennis").put("kind", "junk_person").put("severity", "medium")
      .put("title", "«Tennis Club Bot» is listed as a person").put("detail", "its own chat's summary calls it a bot; linked to 1 person")
      .put("subject", new JSONObject().put("type", "person").put("id", "p_tennis").put("name", "Tennis Club Bot").put("link", "suslik://person/p_tennis"))
      .put("actions", new JSONArray().put(act("open", "Open").put("link", "suslik://person/p_tennis"))
        .put(notPerson(people, "p_tennis", "bot"))
        .put(act("rename", "Rename").put("method", "POST").put("path", people + "p_tennis/rename").put("body", new JSONObject().put("name", "Tennis Club Bot")).put("input", "name")))
      .put("score", 1));
    items.put(new JSONObject().put("id", "duplicate:v_anna+p_annak").put("kind", "duplicate").put("severity", "medium")
      .put("title", "«Anna Kovacs» and «Anna Ko.» may be one person").put("detail", "the registry asks: same person?; anna@kestrel.example / anna.k@gmail.example")
      .put("subject", new JSONObject().put("type", "pair").put("a", new JSONObject().put("id", "v_anna").put("name", "Anna Kovacs").put("link", "suslik://person/v_anna"))
        .put("b", new JSONObject().put("id", "p_annak").put("name", "Anna Ko.").put("link", "suslik://person/p_annak")))
      .put("actions", new JSONArray().put(act("open", "Open").put("link", "suslik://person/v_anna")).put(act("open", "Open").put("link", "suslik://person/p_annak"))
        .put(act("merge", "Same person").put("method", "POST").put("path", people + "v_anna/same").put("body", new JSONObject().put("other", "p_annak")))
        .put(act("different", "Different people").put("method", "POST").put("path", people + "v_anna/different").put("body", new JSONObject().put("other", "p_annak"))))
      .put("score", 2.95));
    items.put(new JSONObject().put("id", "duplicate:p_sam+p_samp").put("kind", "duplicate").put("severity", "medium")
      .put("title", "«Sam Patel» and «Samuel Patel» may be one person").put("detail", "same full name in another order; +1 415 555 0101")
      .put("subject", new JSONObject().put("type", "pair").put("a", new JSONObject().put("id", "p_sam").put("name", "Sam Patel").put("link", "suslik://person/p_sam"))
        .put("b", new JSONObject().put("id", "p_samp").put("name", "Samuel Patel").put("link", "suslik://person/p_samp")))
      .put("actions", new JSONArray().put(act("open", "Open").put("link", "suslik://person/p_sam")).put(act("open", "Open").put("link", "suslik://person/p_samp"))
        .put(act("merge", "Same person").put("method", "POST").put("path", people + "p_sam/same").put("body", new JSONObject().put("other", "p_samp")))
        .put(act("different", "Different people").put("method", "POST").put("path", people + "p_sam/different").put("body", new JSONObject().put("other", "p_samp"))))
      .put("score", 1.5));
    items.put(new JSONObject().put("id", "unnamed_group:tgchat_1000000001").put("kind", "unnamed_group").put("severity", "medium")
      .put("title", "A Telegram group has no name").put("detail", "41 items in memory; its title is not in your Telegram notes either")
      .put("subject", new JSONObject().put("type", "group").put("ns", "tgchat_1000000001").put("name", JSONObject.NULL).put("suggestedName", JSONObject.NULL))
      .put("actions", new JSONArray().put(new JSONObject().put("kind", "name").put("label", "Name it").put("available", false).put("why", "only the web People page can name a group for now"))
        .put(act("ask", "Ask Suslik").put("prompt", "The Telegram group tgchat_1000000001 has no name in my roster. What is it?")))
      .put("score", 41));
    items.put(new JSONObject().put("id", "stray_namespace:main").put("kind", "stray_namespace").put("severity", "medium")
      .put("title", "19 entries from no source, filed as «main»").put("detail", "last written " + day(73) + ": Weekly plan, Call notes, Corrections")
      .put("subject", new JSONObject().put("type", "namespace").put("ns", "main").put("episodes", 19).put("examples", new JSONArray().put("Weekly plan").put("Call notes")))
      .put("actions", new JSONArray().put(act("ask", "Ask Suslik").put("prompt", "Memory has 19 entries from no source, filed as «main» (e.g. Weekly plan). Where should they live?")))
      .put("score", 19));
    items.put(badDate("6a1f0c2e-7d3b-4e5f-9a10-2b3c4d5e6f01", "Blake and Ari rent the boat at Varmond harbour for the weekend", day(-12), day(-3), "tg_42", "chat", "Trip to Varmond"));
    // only recent contradictions are asked about (a plan dated ahead is no error; an old one is history already)
    items.put(badDate("6a1f0c2e-7d3b-4e5f-9a10-2b3c4d5e6f02", "The Kestrel offsite moved from Friday to Thursday", day(5), day(9), "tg_43", "chat", "Kestrel team"));
    JSONObject counts = new JSONObject().put("stale_source", stale ? 2 : 0).put("junk_person", 2).put("duplicate", 2).put("unnamed_group", 1).put("stray_namespace", 1).put("bad_date", 2);
    return new JSONObject().put("view", "issues").put("kinds", new JSONArray(Graphs.ISSUE_KINDS)).put("counts", counts).put("items", items)
      .put("truncated", new JSONObject().put("total", items.length()).put("shown", items.length())).put("cachedAt", isoNow()).put("stale", false);
  }

  // ---------------------------------------------------------------- helpers

  private static Calendar utc () {
    Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US);
    c.setTimeInMillis(System.currentTimeMillis());
    return c;
  }

  /** "YYYY-MM-DD", [ago] days before today (UTC). */
  static String day (int ago) {
    Calendar c = utc();
    c.add(Calendar.DAY_OF_MONTH, -ago);
    return String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
  }

  private static String isoNow () {
    return day(0) + "T05:33:06.688Z";
  }

  private static String param (String path, String key) {
    int q = path.indexOf('?');
    if (q < 0) return null;
    for (String kv : path.substring(q + 1).split("&")) if (kv.startsWith(key + "=")) return dec(kv.substring(key.length() + 1));
    return null;
  }

  private static int intParam (String path, String key, int dflt) {
    try {
      String v = param(path, key);
      return v == null ? dflt : Integer.parseInt(v);
    } catch (NumberFormatException e) {
      return dflt;
    }
  }

  private static String dec (String s) {
    try {
      return java.net.URLDecoder.decode(s, "UTF-8");
    } catch (java.io.UnsupportedEncodingException | IllegalArgumentException e) {
      return s;
    }
  }
}
