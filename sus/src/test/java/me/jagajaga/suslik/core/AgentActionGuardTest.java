package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import static org.junit.Assert.*;

// feature: agents
public class AgentActionGuardTest {
  private static void collect(JSONObject parent, Set<String> kinds) {
    JSONArray actions = parent.getJSONArray("actions");
    for (int i = 0; i < actions.length(); i++) kinds.add(actions.getJSONObject(i).getString("kind"));
  }

  @Test public void demoLoadsTheThreeGoldens() throws Exception {
    JSONArray agents = new JSONObject(DemoAgents.read("/api/v1/agents")).getJSONArray("agents");
    assertEquals(3, agents.length());
    for (int i = 0; i < agents.length(); i++) {
      String id = agents.getJSONObject(i).getString("id");
      JSONObject bundle = new JSONObject(DemoAgents.read("/api/v1/agents/" + id));
      assertEquals(id, bundle.getJSONObject("agent").getString("id"));
      assertTrue(bundle.getJSONArray("items").length() > 0);
    }
  }

  @Test public void fixtureActionsStayInOneBar() throws Exception {
    Set<String> kinds = new HashSet<>();
    try (var files = Files.list(Path.of("src/main/resources/demo/agents"))) {
      for (Path file : files.toArray(Path[]::new)) {
        JSONObject bundle = new JSONObject(Files.readString(file));
        assertEquals("agents/v1", bundle.getString("schema"));
        collect(bundle.getJSONObject("agent"), kinds);
        JSONArray items = bundle.getJSONArray("items");
        for (int i = 0; i < items.length(); i++) collect(items.getJSONObject(i), kinds);
      }
    }
    assertEquals(Set.of("act", "look", "teach"), kinds);
    Path ui = Path.of("../app/src/main/java/me/jagajaga/suslik/ui");
    String screen = Files.readString(ui.resolve("SusAgentsController.kt"));
    int bar = screen.indexOf("private fun MutableList<ListItem>.actionBar");
    assertTrue(bar > 0);
    String handlers = screen.substring(bar);
    assertTrue(handlers.contains("action.optJSONObject(\"payload\") ?: JSONObject()"));
    assertTrue(handlers.contains("payload.optBoolean(\"compare\")"));
    assertTrue(handlers.contains("if (!compared.add(id)) compared.remove(id)"));
    assertTrue(handlers.contains("openDraft = true"));
    assertTrue(screen.substring(0, bar).contains("actionBar(a, item, fields)"));
    assertFalse(screen.substring(0, bar).contains("load(\"action\""));
    assertFalse(screen.substring(0, bar).contains("objects(\"actions\")"));
    for (String kind : kinds) assertTrue(screen.substring(bar).contains("\"" + kind + "\" ->"));
  }
}
