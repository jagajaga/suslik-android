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

  synchronized Object answer (String method, String path, String json) {
    if ("GET".equals(method)) return current(path);
    if (!"POST".equals(method) || !(path.endsWith("/edit") || path.endsWith("/delete"))) return null;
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
          JSONObject agent = bundle.getJSONObject("agent");
          String id = agent.getString("id");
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
