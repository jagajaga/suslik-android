/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import org.json.JSONArray;
import org.json.JSONObject;

/** Golden examples with task edits and deletions isolated to this demo session. */
final class DemoAgents {
  private final HashMap<String, String> goals = new HashMap<>();
  private final HashSet<String> deleted = new HashSet<>();
  private final HashMap<String, String> states = new HashMap<>();

  synchronized Object answer (String method, String path, String json) {
    if ("GET".equals(method)) return current(path);
    if (!"POST".equals(method)) return null;
    String op = path.substring(path.lastIndexOf('/') + 1);
    String state = "pause".equals(op) ? "paused" : "resume".equals(op) || "start".equals(op) ? "running" : "stop".equals(op) ? "stopped" : null;
    if (!"edit".equals(op) && !"delete".equals(op) && state == null) return null;
    String agentPath = path.substring(0, path.lastIndexOf('/'));
    String source = current(agentPath);
    if (source == null) return new SusException(404, "Agent not found");
    try {
      JSONObject body = new JSONObject(json == null ? "{}" : json);
      JSONObject agent = new JSONObject(source).getJSONObject("agent");
      String id = agent.getString("id");
      if (path.endsWith("/delete")) {
        if (!Boolean.TRUE.equals(body.opt("confirm"))) return new SusException(400, "Confirm deletion");
        deleted.add(id);
        return new JSONObject().put("ok", true).toString();
      }
      if (state != null) {
        states.put(id, state);
        return current(agentPath + "?includeRevisions=1");
      }
      if (!agent.getString("goal").equals(body.opt("expectedGoal"))) return new SusException(409, "Task changed");
      String goal = body.getString("goal").trim();
      if (goal.isEmpty() || goal.codePointCount(0, goal.length()) > 4000) return new SusException(400, "Invalid task");
      goals.put(id, goal);
      return current(agentPath + "?includeRevisions=1");
    } catch (Exception ignored) {
      return new SusException(400, "Invalid request");
    }
  }

  static String read (String path) {
    return new DemoAgents().current(path);
  }

  /** The fixtures' clock: their last check (run_c24's start) and the one the demo shows, 25 minutes ago. */
  private static final long CHECKED_AT = 1797086400L;

  /** Moves every time in a fixture by [by] seconds, so the demo is as fresh as real data. */
  private static void shift (Object value, long by) throws org.json.JSONException {
    if (value instanceof JSONArray) {
      JSONArray list = (JSONArray) value;
      for (int i = 0; i < list.length(); i++) {
        if (list.get(i) instanceof JSONObject || list.get(i) instanceof JSONArray) shift(list.get(i), by);
      }
      return;
    }
    JSONObject o = (JSONObject) value;
    java.util.List<String> keys = new java.util.ArrayList<>();
    for (java.util.Iterator<String> it = o.keys(); it.hasNext();) keys.add(it.next());
    for (String key : keys) {
      Object v = o.get(key);
      if (v instanceof JSONObject || v instanceof JSONArray) shift(v, by);
      else if (v instanceof Number && ((Number) v).longValue() > 1_700_000_000L && ((Number) v).longValue() < 1_900_000_000L)
        o.put(key, ((Number) v).longValue() + by);
    }
  }

  private String current (String path) {
    final String base = "/api/v1/agents";
    boolean expanded = path.endsWith("?includeRevisions=1");
    int query = path.indexOf('?');
    if (query >= 0) path = path.substring(0, query);
    try {
      JSONArray agents = new JSONArray();
      for (String file : new String[]{"cards-listings", "tracker-table-fares", "checklist-tasks"}) {
        try (InputStream in = DemoAgents.class.getResourceAsStream("/demo/agents/" + file + ".json")) {
          if (in == null) return null;
          ByteArrayOutputStream bytes = new ByteArrayOutputStream();
          byte[] buffer = new byte[4096];
          for (int n; (n = in.read(buffer)) != -1;) bytes.write(buffer, 0, n);
          JSONObject bundle = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
          shift(bundle, System.currentTimeMillis() / 1000 - 25 * 60 - CHECKED_AT);
          JSONObject agent = bundle.getJSONObject("agent");
          String id = agent.getString("id");
          if (states.containsKey(id)) {
            boolean paused = "paused".equals(states.get(id));
            agent.put("state", states.get(id)).put("pauseReason", paused ? "user" : JSONObject.NULL);
            if (!"running".equals(states.get(id))) agent.put("nextRunAt", JSONObject.NULL);
            else if (agent.isNull("nextRunAt")) agent.put("nextRunAt", System.currentTimeMillis() / 1000 + 86400);
          }
          if (deleted.contains(id)) continue;
          if (goals.containsKey(id)) agent.put("goal", goals.get(id));
          agent.remove("chatId");
          if (path.equals(base + "/" + agent.getString("id"))) {
            if ("cards-listings".equals(file)) {
              // Golden coordinates are in the ocean. Use public park locations in the sample map.
              JSONArray items = bundle.getJSONArray("items");
              for (int i = 0; i < items.length(); i++) {
                JSONObject place = items.getJSONObject(i).getJSONObject("fields").optJSONObject("where");
                if (place != null) place.put("lat", 40.785 - i * .008).put("lon", -73.968 - i * .004)
                  .put("label", i == 0 ? "North district · Approximate" : "Park district · Approximate");
              }
            }
            if (expanded) {
              JSONArray workers = new JSONArray();
              if ("cards-listings".equals(file)) workers.put(new JSONObject()
                .put("id", "sample1").put("title", "Review sources").put("status", "running")
                .put("stepCount", 3).put("step", new JSONObject().put("label", "Check availability")));
              bundle.put("workers", workers).put("revisions", new JSONArray()).put("currentId", agent.getString("id"));
            }
            return bundle.toString();
          }
          agents.put(agent);
        }
      }
      if (path.equals(base)) return new JSONObject().put("agents", agents).toString();
    } catch (Exception ignored) {
      // A missing fixture is unavailable in the demo.
    }
    return null;
  }
}
