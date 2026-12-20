/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

/** Read-only agent examples from the same golden files as the gateway. */
final class DemoAgents {
  private DemoAgents () { }

  static String read (String path) {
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
