/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** What a row of the Agents page says about one agent, from its own fields and its results (contract agents/v1). Pure. */
public final class AgentGlance {
  private AgentGlance () { }

  /** A result found or changed today. */
  public static final class Find {
    public final JSONObject agent, item;
    public final long at;

    Find (JSONObject agent, JSONObject item, long at) {
      this.agent = agent;
      this.item = item;
      this.at = at;
    }
  }

  /** How far it is from its last check to the next one, 0..1; 0 when it has no next check. */
  public static float progress (JSONObject agent, long now) {
    long last = agent.optLong("lastRunAt"), next = agent.optLong("nextRunAt");
    if (next <= 0) return 0f;
    if (last <= 0) last = agent.optLong("createdAt");
    if (last <= 0 || next <= last) return now >= next ? 1f : 0f;
    return Math.max(0f, Math.min(1f, (now - last) / (float) (next - last)));
  }

  /** "every 10 min", "every hour", "daily", "weekly"; empty for none. */
  public static String every (JSONObject agent) {
    JSONObject schedule = agent.optJSONObject("schedule");
    int m = schedule == null ? 0 : schedule.optInt("everyMinutes");
    if (m < 1) return "";
    if (m == 10080) return "weekly";
    if (m == 1440) return "daily";
    if (m == 60) return "every hour";
    if (m % 1440 == 0) return "every " + m / 1440 + " days";
    if (m % 60 == 0) return "every " + m / 60 + " hours";
    return "every " + m + " min";
  }

  /** "5 working for you". */
  public static String note (int running) {
    return running == 0 ? "None working now" : running + " working for you";
  }

  /** Why it stands still. */
  public static String paused (JSONObject agent) {
    switch (agent.isNull("pauseReason") ? "" : agent.optString("pauseReason")) {
      case "budget": return "Paused: its budget is spent";
      case "error": return "Paused: its last check failed";
      case "ended": return "Paused: it reached its end";
      case "user": return "Paused by you";
      default: return "Paused";
    }
  }

  private static List<JSONObject> rows (JSONObject o, String key) {
    List<JSONObject> out = new ArrayList<>();
    JSONArray a = o == null ? null : o.optJSONArray(key);
    for (int i = 0; a != null && i < a.length(); i++) if (a.optJSONObject(i) != null) out.add(a.optJSONObject(i));
    return out;
  }

  /** The newest run of an agent with its results, or null. */
  public static JSONObject lastRun (JSONObject bundle) {
    JSONObject last = null;
    for (JSONObject run : rows(bundle, "runs")) if (last == null || run.optLong("startedAt") > last.optLong("startedAt")) last = run;
    return last;
  }

  /** Whether it is checking at this moment. */
  public static boolean checking (JSONObject bundle) {
    JSONObject run = lastRun(bundle);
    return run != null && "running".equals(run.optString("status"));
  }

  /** What the last check said; empty when it was stopped for its budget: a running agent is not paused any more. */
  public static String said (JSONObject bundle) {
    JSONObject run = lastRun(bundle);
    return run == null || run.isNull("summary") || "budget".equals(run.optString("status")) ? "" : run.optString("summary").trim();
  }

  /** A checklist's "1 of 3", or empty when the agent keeps none. */
  public static String checklist (JSONObject bundle) {
    JSONObject agent = bundle == null ? null : bundle.optJSONObject("agent");
    for (JSONObject layout : rows(agent, "layouts")) {
      if (!"checklist".equals(layout.optString("type"))) continue;
      String done = layout.optString("doneStatus");
      int all = 0, ticked = 0;
      for (JSONObject item : rows(bundle, "items")) {
        if ("rejected".equals(item.optString("status"))) continue;
        all++;
        if (!done.isEmpty() && done.equals(item.optString("status"))) ticked++;
      }
      return all == 0 ? "" : ticked + " of " + all;
    }
    return "";
  }

  /** The value a tracker follows, from its newest result that is still live (its typed value object), or null. */
  public static JSONObject tracked (JSONObject bundle) {
    JSONObject agent = bundle == null ? null : bundle.optJSONObject("agent");
    JSONObject newest = null;
    for (JSONObject item : rows(bundle, "items")) {
      if (finished(agent, item.optString("status"))) continue;
      if (newest == null || item.optLong("lastChanged") > newest.optLong("lastChanged")) newest = item;
    }
    return newest == null ? null : followed(agent, newest);
  }

  /** The value a tracker follows in one result, or null when the agent is no tracker. */
  public static JSONObject followed (JSONObject agent, JSONObject item) {
    for (JSONObject layout : rows(agent, "layouts")) {
      if (!"tracker".equals(layout.optString("type"))) continue;
      List<JSONObject> series = rows(layout, "series");
      JSONObject fields = item.optJSONObject("fields");
      return series.isEmpty() || fields == null ? null : fields.optJSONObject(series.get(0).optString("field"));
    }
    return null;
  }

  private static boolean finished (JSONObject agent, String status) {
    if ("rejected".equals(status)) return true;
    for (JSONObject step : rows(agent, "pipeline")) if (step.optString("id").equals(status)) return step.optBoolean("final");
    return false;
  }

  /** What the agents found or saw change today (the phone's day), newest first. */
  public static List<Find> today (Iterable<JSONObject> bundles, long now, ZoneId zone) {
    LocalDate today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate();
    List<Find> out = new ArrayList<>();
    for (JSONObject bundle : bundles) {
      JSONObject agent = bundle.optJSONObject("agent");
      if (agent == null) continue;
      for (JSONObject item : rows(bundle, "items")) {
        long at = Math.max(item.optLong("firstSeen"), item.optLong("lastChanged"));
        if (at <= 0 || finished(agent, item.optString("status"))) continue;
        if (Instant.ofEpochSecond(at).atZone(zone).toLocalDate().equals(today)) out.add(new Find(agent, item, at));
      }
    }
    out.sort((a, b) -> Long.compare(b.at, a.at));
    return out;
  }
}
