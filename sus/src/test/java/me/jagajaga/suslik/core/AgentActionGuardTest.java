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

  @Test public void askWaitsForListedChat() throws Exception {
    JSONObject agent = new JSONObject().put("state", "draft").put("chatId", 42);
    assertEquals(0, AgentActions.askChatId(agent));
    assertEquals(42, AgentActions.askChatId(agent.put("state", "running")));
    assertEquals(42, AgentActions.askChatId(agent.put("state", "paused")));
    assertEquals(0, AgentActions.askChatId(agent.put("chatId", JSONObject.NULL)));
  }

  @Test public void itemActionsRetainOrderAndStatusChanges() throws Exception {
    JSONObject teach = new JSONObject().put("id", "learn").put("kind", "teach");
    JSONObject status = new JSONObject().put("setStatus", "saved");
    JSONObject look = new JSONObject().put("id", "save").put("kind", "look").put("payload", status);
    JSONObject agent = new JSONObject().put("actions", new JSONArray().put(teach));
    JSONObject item = new JSONObject().put("actions", new JSONArray().put(look));
    assertEquals(java.util.List.of(teach, look), AgentActions.forItem(agent, item));
    assertEquals(java.util.List.of(look), AgentActions.forItem(new JSONObject(), item));
    assertTrue(AgentActions.changesStatus(status));
    assertTrue(AgentActions.changesStatus(status.put("open", "source")));
    assertFalse(AgentActions.changesStatus(new JSONObject().put("compare", true)));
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

  @Test public void expandedDemoIncludesSanitizedWorker() throws Exception {
    JSONObject bundle = new JSONObject(DemoAgents.read("/api/v1/agents/ag_cards1?includeRevisions=1"));
    assertEquals("ag_cards1", bundle.getString("currentId"));
    assertEquals("Check availability", bundle.getJSONArray("workers").getJSONObject(0).getJSONObject("step").getString("label"));
    assertFalse(new JSONObject(DemoAgents.read("/api/v1/agents/ag_cards1")).has("workers"));
  }

  @Test public void agentPagesUseResultCardsAndKeepLongGoalsInInfo() throws Exception {
    Path ui = Path.of("../app/src/main/java/me/jagajaga/suslik/ui");
    String screen = Files.readString(ui.resolve("SusAgentsController.kt"));
    String rows = Files.readString(ui.resolve("AgentRows.kt"));
    String index = screen.substring(screen.indexOf("private fun MutableList<ListItem>.agentList"), screen.indexOf("private fun controls"));
    assertFalse(index.contains("\"goal\""));
    assertTrue(index.contains("active(data, \"running\")") && index.contains("active(data, \"paused\")"));
    assertFalse(screen.contains("ListItem.TYPE_SETTING"));
    assertTrue(screen.contains("includeRevisions=1"));
    assertTrue(screen.contains("runs.drop(1)"));
    assertTrue(screen.contains("if (showRejected) for (item in rejected)"));
    assertTrue(screen.contains("any { it.str(\"id\") == target }"));
    assertTrue(screen.contains("gallery(model.media, false)"));
    assertTrue(screen.contains("gallery(model.media, true)"));
    assertTrue(rows.contains("gallery.open(host, i)"));
    assertTrue(rows.contains("buildAgentFlow(ctx, bundle, expanded, go)"));
    assertTrue(rows.contains("false -> \"Unverified\""));
  }

  @Test public void resultMapsFollowHistoryAndUseTheTypedCoordinates() throws Exception {
    Path ui = Path.of("../app/src/main/java/me/jagajaga/suslik/ui");
    String screen = Files.readString(ui.resolve("SusAgentsController.kt"));
    String detail = screen.substring(screen.indexOf("private fun MutableList<ListItem>.detail"), screen.indexOf("private fun alternatives"));
    assertTrue(detail.contains("!= \"geo\""));
    assertTrue(detail.indexOf("caption(\"History\")") > detail.indexOf("actionBar("));
    assertTrue(detail.indexOf("location(label, lat, lon)") > detail.indexOf("caption(\"History\")"));
    String view = Files.readString(ui.resolve("AgentMapView.kt"));
    assertTrue(view.contains("LatLng(lat, lon)") && view.contains("SusMapController.mapStyle()"));
    assertTrue(view.contains("it.onDestroy()"));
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
    assertTrue(screen.contains("AgentActions.askChatId(a)"));
    assertTrue(screen.contains("long && !goalExpanded"));
    for (String field : java.util.List.of("spentToday", "spentTotal", "perDay", "total"))
      assertTrue(screen.contains("AgentPresentation.amount(budget, \"" + field + "\")"));
    assertTrue(handlers.contains("AgentActions.forItem(a, item)"));
    assertTrue(handlers.contains("if (AgentActions.changesStatus(payload)) load(\"action\", body)"));
    assertTrue(handlers.contains("!payload.has(\"open\") || AgentActions.changesStatus(payload)"));
    assertTrue(handlers.contains("opened.add(url)"));
    assertTrue(handlers.contains("!historical && item.optBoolean"));
    assertTrue(handlers.contains("!historical) prepare.add"));
    assertTrue(handlers.contains("action.optJSONObject(\"payload\") ?: JSONObject()"));
    assertTrue(handlers.contains("payload.optBoolean(\"compare\")"));
    assertTrue(handlers.contains("if (!compared.add(id)) compared.remove(id)"));
    assertTrue(handlers.contains("openDraft = true"));
    assertTrue(screen.substring(0, bar).contains("actionBar(a, item, fields)"));
    assertFalse(screen.substring(0, bar).contains("load(\"action\""));
    assertFalse(screen.substring(0, bar).contains("objects(\"actions\")"));
    for (String kind : kinds) assertTrue(screen.substring(bar).contains("\"" + kind + "\" ->"));
  }

  @Test public void demoTaskEditsRequireCurrentGoalAndDeletionRequiresExplicitConsent() throws Exception {
    DemoAgents demo = new DemoAgents();
    String base = "/api/v1/agents";
    String page = base + "/ag_cards1";
    JSONObject agent = new JSONObject((String) demo.answer("GET", page, null)).getJSONObject("agent");
    assertEquals("running", agent.getString("state"));
    String original = agent.getString("goal");
    String longGoal = "A\n".repeat(1999) + "🌿!";
    JSONObject request = new JSONObject().put("expectedGoal", original).put("goal", longGoal + "!");
    assertEquals(400, ((SusException) demo.answer("POST", page + "/edit", request.toString())).code);
    String body = request.put("goal", longGoal).toString();
    JSONObject result = new JSONObject((String) demo.answer("POST", page + "/edit", body));
    assertEquals(longGoal, result.getJSONObject("agent").getString("goal"));
    assertEquals(409, ((SusException) demo.answer("POST", page + "/edit", body)).code);
    for (String invalid : new String[]{"{}", "{\"confirm\":false}", "{\"confirm\":\"true\"}"})
      assertEquals(400, ((SusException) demo.answer("POST", page + "/delete", invalid)).code);
    assertTrue(((String) demo.answer("GET", base, null)).contains("ag_cards1"));
    assertTrue(new JSONObject((String) demo.answer("POST", page + "/delete", "{\"confirm\":true}")).getBoolean("ok"));
    assertFalse(((String) demo.answer("GET", base, null)).contains("ag_cards1"));
    assertEquals(404, ((SusException) demo.answer("POST", page + "/edit", body)).code);
    assertEquals(original, new JSONObject(DemoAgents.read(page)).getJSONObject("agent").getString("goal"));
  }

  @Test public void agentTaskEditorWorksWhileRunningAndLeavesOldVersionsReadOnly() throws Exception {
    Path ui = Path.of("../app/src/main/java/me/jagajaga/suslik/ui");
    String screen = Files.readString(ui.resolve("SusAgentsController.kt"));
    String editor = Files.readString(ui.resolve("AgentTaskEditor.kt"));
    assertTrue(screen.contains("if (!historical) buttons(management(a)"));
    assertTrue(screen.contains("currentId != key"));
    assertTrue(screen.contains("listOf(\"draft\", \"running\", \"paused\")"));
    assertTrue(screen.contains("put(\"expectedGoal\", original)"));
    int delete = screen.indexOf("AgentButton(\"Delete agent\"");
    int confirm = screen.indexOf("confirm(\"Delete", delete);
    assertTrue(delete >= 0 && confirm > delete);
    assertTrue(screen.indexOf("load(\"delete\", JSONObject().put(\"confirm\", true))") > confirm);
    assertTrue(screen.contains("load(\"stop\")"));
    assertTrue(editor.contains("TYPE_TEXT_FLAG_MULTI_LINE"));
    assertTrue(editor.contains("setText(draft ?: original)"));
  }
}
