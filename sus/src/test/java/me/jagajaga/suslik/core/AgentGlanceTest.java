/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.time.ZoneOffset;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;

/** feature: agents */
public class AgentGlanceTest {
  private static JSONObject demo (String id) throws Exception {
    return new JSONObject(DemoAgents.read("/api/v1/agents/" + id));
  }

  @Test public void aCheckStoppedForItsBudgetSaysNothingOnceTheAgentRuns () throws Exception {
    String run = "{\"runs\":[{\"startedAt\":1,\"status\":\"%s\",\"summary\":\"2 checked\"}]}";
    org.junit.Assert.assertEquals("2 checked", AgentGlance.said(new org.json.JSONObject(String.format(run, "ok"))));
    org.junit.Assert.assertEquals("", AgentGlance.said(new org.json.JSONObject(String.format(run, "budget"))));
  }

  @Test public void progressRunsFromTheLastCheckToTheNext () throws Exception {
    JSONObject a = new JSONObject().put("lastRunAt", 1000).put("nextRunAt", 2000);
    assertEquals(.25f, AgentGlance.progress(a, 1250), 1e-4);
    assertEquals(1f, AgentGlance.progress(a, 9000), 0);
    assertEquals(0f, AgentGlance.progress(a, 10), 0);
    assertEquals(0f, AgentGlance.progress(a.put("nextRunAt", JSONObject.NULL), 1250), 0);
    assertEquals("never checked: from when it was made", .5f, AgentGlance.progress(new JSONObject().put("createdAt", 1000).put("nextRunAt", 2000), 1500), 1e-4);
  }

  @Test public void schedulesInWords () throws Exception {
    int[] minutes = {10, 60, 240, 1440, 2880, 10080, 0};
    String[] words = {"every 10 min", "every hour", "every 4 hours", "daily", "every 2 days", "weekly", ""};
    for (int i = 0; i < minutes.length; i++)
      assertEquals(words[i], AgentGlance.every(new JSONObject().put("schedule", new JSONObject().put("everyMinutes", minutes[i]))));
    assertEquals("", AgentGlance.every(new JSONObject()));
  }

  @Test public void eachKindSaysItsOwnValue () throws Exception {
    assertEquals("1 of 3", AgentGlance.checklist(demo("ag_list1")));
    assertEquals("", AgentGlance.checklist(demo("ag_track1")));
    assertEquals("the live fare, not the one that is gone", 162, AgentGlance.tracked(demo("ag_track1")).getInt("amount"));
    assertEquals(null, AgentGlance.tracked(demo("ag_cards1")));
    assertFalse(AgentGlance.checking(demo("ag_cards1")));
  }

  @Test public void todayIsThePhonesDayNewestFirstWithoutTheRejected () throws Exception {
    long now = 1_800_000_000L;
    JSONObject bundle = new JSONObject("{\"agent\":{\"id\":\"a\",\"pipeline\":[{\"id\":\"gone\",\"final\":true}]},\"items\":["
      + "{\"id\":\"old\",\"status\":\"new\",\"firstSeen\":" + (now - 90000) + "},"
      + "{\"id\":\"no\",\"status\":\"rejected\",\"firstSeen\":" + now + "},"
      + "{\"id\":\"gone\",\"status\":\"gone\",\"firstSeen\":" + now + "},"
      + "{\"id\":\"first\",\"status\":\"new\",\"firstSeen\":" + (now - 60) + "},"
      + "{\"id\":\"changed\",\"status\":\"new\",\"firstSeen\":" + (now - 900000) + ",\"lastChanged\":" + now + "}]}");
    List<AgentGlance.Find> found = AgentGlance.today(List.of(bundle), now, ZoneOffset.UTC);
    assertEquals(2, found.size());
    assertEquals("changed", found.get(0).item.getString("id"));
    assertEquals("first", found.get(1).item.getString("id"));
  }

  @Test public void theDemoIsFreshAndCanBePausedAndResumed () throws Exception {
    long now = When.nowSeconds();
    JSONObject agent = demo("ag_cards1").getJSONObject("agent");
    assertTrue(agent.getLong("lastRunAt") <= now && agent.getLong("nextRunAt") > now);
    DemoAgents demo = new DemoAgents();
    demo.answer("POST", "/api/v1/agents/ag_list1/resume", "{}");
    JSONObject resumed = new JSONObject((String) demo.answer("GET", "/api/v1/agents/ag_list1", null)).getJSONObject("agent");
    assertEquals("running", resumed.getString("state"));
    assertTrue(resumed.isNull("pauseReason"));
    demo.answer("POST", "/api/v1/agents/ag_list1/pause", "{}");
    assertTrue(((String) demo.answer("GET", "/api/v1/agents", null)).contains("\"pauseReason\":\"user\""));
  }
}
