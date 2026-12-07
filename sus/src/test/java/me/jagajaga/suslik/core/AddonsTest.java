package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Add-ons made from chat (suslik docs/API.md "Addon", "AddonSheet", addon.rollback): the answers read as the server
 * shapes them, an older server's rows left where they were, which section a row goes to, its line and "Next …" text,
 * when Roll back is offered, when Approve may be tapped, the rollback's signed payload, an update's diff, and the demo.
 */
public class AddonsTest {
  private static final String D64 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
  /** 2026-12-07 10:00 in UTC (a Monday). */
  private static final long NOW = ZonedDateTime.of(2026, 12, 7, 10, 0, 0, 0, ZoneId.of("UTC")).toEpochSecond();
  private static final When.Style UTC = When.DEFAULT.with(ZoneId.of("UTC"), true);
  private final AtomicLong now = new AtomicLong(NOW * 1000);

  @Before public void clock () {
    DemoConnect.clock = now::get;
    DemoSecrets.clock = now::get;
    DemoConnect.INSTANCE.reset();
    DemoSecrets.INSTANCE.reset();
  }

  @After public void restore () {
    DemoConnect.clock = System::currentTimeMillis;
    DemoSecrets.clock = System::currentTimeMillis;
    DemoConnect.INSTANCE.reset();
    DemoSecrets.INSTANCE.reset();
  }

  private static Connect.Connector row (String json) {
    try {
      return Connect.connector(new JSONObject(json));
    } catch (Exception e) {
      throw new AssertionError(e);
    }
  }

  private static String addon (String extra) {
    return "{\"id\":\"my-slack-backup\",\"title\":\"Slack text backup\",\"kind\":\"form\",\"source\":\"custom\",\"on\":true,\"state\":\"connected\","
      + "\"detail\":\"Saved 1,240 Slack messages from 14 channels.\",\"digest\":\"" + D64 + "\",\"addon\":{\"schedule\":\"Every day at 03:00\","
      + "\"reads\":[\"Your Slack messages.\"],\"writes\":[\"Notes in Add-ons/Slack/.\"],\"reach\":[\"Nothing on the internet.\"],\"gets\":[\"No keys or passwords.\"],"
      + "\"recipe\":null,\"lastRun\":{\"at\":" + (NOW - 7 * 3600) + ",\"ok\":true,\"did\":\"Saved 1,240 Slack messages from 14 channels.\",\"why\":\"\"},"
      + "\"lastOk\":" + (NOW - 7 * 3600) + ",\"folder\":\"Add-ons/Slack\",\"tests\":5" + extra + "}}";
  }

  // ---------------------------------------------------------------- reading

  @Test public void readsAnAddonAsTheServerShapesIt () {
    Connect.Connector c = row(addon(",\"nextRun\":" + (NOW + 17 * 3600) + ",\"previous\":{\"digest\":\"" + D64 + "\"}"));
    Addons.Addon a = c.addon;
    assertNotNull(a);
    assertEquals("Every day at 03:00", a.schedule);
    assertEquals(Collections.singletonList("Your Slack messages."), a.reads);
    assertEquals(Collections.singletonList("Notes in Add-ons/Slack/."), a.writes);
    assertEquals(Collections.singletonList("Nothing on the internet."), a.reach);
    assertEquals(Collections.singletonList("No keys or passwords."), a.gets);
    assertFalse(a.isRecipe());
    assertTrue(a.lastRun.ok);
    assertEquals("Saved 1,240 Slack messages from 14 channels.", a.lastRun.did);
    assertEquals(NOW + 17 * 3600, a.nextRun);
    assertEquals(D64, a.previous);
    assertEquals("Add-ons/Slack", a.folder);
    assertEquals(5, a.tests);
  }

  @Test public void anOlderServerSendsNoAddonAndItsRowStaysUnderYourConnectors () {
    Connect.Connector old = row("{\"id\":\"my-slack-backup\",\"title\":\"Slack text backup\",\"kind\":\"form\",\"source\":\"custom\",\"state\":\"connected\"}");
    assertNull(old.addon);
    assertEquals(Addons.Section.CONNECTORS, Addons.section(old));
    // only his own connectors are add-ons: a catalogue row that carried one stays a connector
    Connect.Connector catalogue = row(addon("").replace("\"source\":\"custom\"", "\"source\":\"catalog\""));
    assertNull(catalogue.addon);
    assertEquals(Addons.Section.CONNECTORS, Addons.section(catalogue));
    assertNull("an addon that is not an object is none", row(addon("").replaceFirst("\"addon\":\\{", "\"addon\":7,\"x\":{")).addon);
  }

  @Test public void eachRowGoesToItsSection () throws Exception {
    Connect.More m = Connect.more(new JSONObject("{\"connectors\":[" + addon("") + ","
      + "{\"id\":\"my-weather\",\"title\":\"Weather\",\"kind\":\"form\",\"source\":\"custom\",\"state\":\"connected\"},"
      + "{\"id\":\"oura\",\"title\":\"Oura\",\"kind\":\"form\",\"source\":\"catalog\",\"state\":\"connected\"}],"
      + "\"proposals\":[{\"id\":\"p00000000000000a1\",\"title\":\"Garmin week\",\"state\":\"new\",\"at\":1,\"kind\":\"addon\"},"
      + "{\"id\":\"air-quality\",\"title\":\"Air quality\",\"state\":\"new\",\"at\":1}]}"));
    assertEquals(Addons.Section.ADDONS, Addons.section(m.get("my-slack-backup")));
    assertEquals(Addons.Section.CONNECTORS, Addons.section(m.get("my-weather")));
    assertEquals(Addons.Section.CONNECTORS, Addons.section(m.get("oura")));
    assertEquals(Collections.singletonList("my-slack-backup"), ids(Addons.of(m)));
    assertTrue(m.proposal("p00000000000000a1").isAddon());
    assertFalse(m.proposal("air-quality").isAddon());
    assertEquals(Addons.Section.ADDONS, Addons.section(m.proposal("p00000000000000a1")));
    assertEquals(Addons.Section.CONNECTORS, Addons.section(m.proposal("air-quality")));
    assertEquals(1, Addons.proposals(m).size());
    // Your connectors' old rows leave the add-ons to their own section; his other connectors stay
    Connect.Overview o = Connect.overview(new JSONObject().put("connections", new org.json.JSONArray()).put("more", new JSONObject(
      "{\"connectors\":[" + addon("") + ",{\"id\":\"my-weather\",\"title\":\"Weather\",\"kind\":\"form\",\"source\":\"custom\",\"state\":\"connected\"}]}")));
    assertEquals(Collections.singletonList("my-weather"), ids(ExtensionSheet.oldInUse(o)));
  }

  private static List<String> ids (List<Connect.Connector> list) {
    List<String> out = new java.util.ArrayList<>();
    for (Connect.Connector c : list) out.add(c.id);
    return out;
  }

  // ---------------------------------------------------------------- the row and the sheet

  @Test public void theRowSaysWhatItDidAndWhenItRunsNext () {
    Connect.Connector c = row(addon(",\"nextRun\":" + (NOW + 17 * 3600)));
    assertEquals("Saved 1,240 Slack messages from 14 channels.", Addons.subtitle(c));
    assertEquals("the sheet's status does not repeat its last run", "On", Addons.status(c));
    assertEquals("within a day: the time alone", "Next 3:00", Addons.next(c, NOW, UTC));
    Connect.Connector later = row(addon(",\"nextRun\":" + (NOW + 3 * 24 * 3600 - 2 * 3600)));
    assertEquals("further out: its day too", "Next Thu 8:00", Addons.next(later, NOW, UTC));
    assertEquals("no next run: nothing", "", Addons.next(row(addon(",\"nextRun\":null")), NOW, UTC));
    Connect.Connector paused = row(addon(",\"nextRun\":" + (NOW + 3600)).replace("\"on\":true", "\"on\":false").replace("\"state\":\"connected\"", "\"state\":\"off\"")
      .replace("\"detail\":\"Saved 1,240 Slack messages from 14 channels.\"", "\"detail\":\"\""));
    assertTrue(Addons.paused(paused));
    assertEquals("paused: nothing", "", Addons.next(paused, NOW, UTC));
    assertEquals("Paused.", Addons.subtitle(paused));
    assertEquals("Paused", Addons.status(paused));
    assertEquals("Paused", Addons.nextRun(paused, NOW, UTC));
    Connect.Connector recipe = row(addon(",\"nextRun\":null,\"setup\":\"After the nightly backup\"").replace("\"recipe\":null", "\"recipe\":\"backup-copy\""));
    assertEquals("a recipe says its setup", "After the nightly backup", Addons.next(recipe, NOW, UTC));
    Connect.Connector failed = row(addon("").replace("\"state\":\"connected\"", "\"state\":\"failed\"").replace("\"detail\":\"Saved 1,240 Slack messages from 14 channels.\"", "\"detail\":\"\"")
      .replace("\"ok\":true,\"did\":\"Saved 1,240 Slack messages from 14 channels.\",\"why\":\"\"", "\"ok\":false,\"did\":\"\",\"why\":\"Too big.\""));
    assertEquals("failed, no detail: why it failed", "Too big.", Addons.subtitle(failed));
    assertEquals("Its last run failed", Addons.status(failed));
    assertEquals("7 h ago · Too big.", Addons.lastRun(failed, NOW));
    assertEquals("7 h ago · Saved 1,240 Slack messages from 14 channels.", Addons.lastRun(c, NOW));
  }

  @Test public void rollBackIsOfferedOnlyWithAVersionBefore () {
    assertTrue(Addons.canRollBack(row(addon(",\"previous\":{\"digest\":\"" + D64 + "\"}"))));
    assertFalse(Addons.canRollBack(row(addon(",\"previous\":null"))));
    assertFalse(Addons.canRollBack(row(addon(""))));
    assertFalse("a digest that is not one is none", Addons.canRollBack(row(addon(",\"previous\":{\"digest\":\"abc\"}"))));
    assertFalse(Addons.canRollBack(null));
  }

  @Test public void theSheetsWordsAndQuestions () {
    Connect.Connector c = row(addon(""));
    assertEquals("Change my add-on \"Slack text backup\": ", Addons.changePrompt(c.title));
    assertEquals("Remove Slack text backup? The notes it wrote stay in your vault (Add-ons/Slack).", Addons.removeQuestion(c));
    assertEquals("Go back to the version before the last change? The notes it wrote stay.", Addons.ROLL_BACK_QUESTION);
  }

  @Test public void theRollbackIsSignedWithTheVersionBefore () throws Exception {
    assertTrue(Secrets.OPS.contains("addon.rollback"));
    assertTrue(Secrets.needsSignature("addon.rollback"));
    assertFalse("it carries nothing typed", Secrets.carriesTyped("addon.rollback", Secrets.rollbackArgs("my-slack-backup", D64)));
    assertEquals("{\"digest\":\"" + D64 + "\",\"id\":\"my-slack-backup\"}", Secrets.json(Secrets.rollbackArgs("my-slack-backup", D64)));
  }

  @Test public void theFacetListEndsWithAddon () {
    assertEquals(Extensions.Facet.ADDON, Extensions.Facet.of("addon"));
    Extensions.Facet[] all = Extensions.Facet.values();
    assertEquals("the last before UNKNOWN", Extensions.Facet.ADDON, all[all.length - 2]);
  }

  // ---------------------------------------------------------------- the approval sheet

  private static Addons.Sheet sheet (String proof, String extra) {
    try {
      Connect.Proposal p = Connect.proposal(new JSONObject("{\"id\":\"p00000000000000a1\",\"title\":\"Garmin week\",\"state\":\"new\",\"digest\":\"" + D64 + "\","
        + "\"addon\":{\"when\":\"Mondays at 08:00\",\"reads\":[\"A copy of Garmin/.\"],\"writes\":[\"Messages to you.\"],\"reach\":[],\"gets\":[],"
        + "\"cant\":\"\",\"params\":[],\"changes\":[],\"recipe\":null,\"proof\":" + proof + ",\"code\":\"def run(): pass\",\"tests\":null,\"previousCode\":null,"
        + "\"samples\":{\"vault.json\":\"[]\",\"other.json\":\"x\"}" + extra + "}}"));
      assertTrue(p.isAddon());
      return p.addon;
    } catch (Exception e) {
      throw new AssertionError(e);
    }
  }

  private static String proof (String state, String files, int count) {
    return "{\"state\":\"" + state + "\",\"tests\":{\"passed\":4,\"failed\":" + ("failed".equals(state) ? 1 : 0) + ",\"failure\":\"" + ("failed".equals(state) ? "test_week: expected 3 runs" : "") + "\"},"
      + "\"dryRun\":{\"ok\":true,\"did\":\"Would send: You ran 21.4 km in 3 runs this week.\",\"files\":" + files + ",\"count\":" + count + ",\"messages\":1,"
      + "\"why\":\"\",\"sample\":\"\",\"message\":\"\"}}";
  }

  @Test public void approveWaitsUntilTheChecksPassed () {
    Addons.Sheet passed = sheet(proof("passed", "[]", 0), "");
    assertTrue(passed.approvable());
    assertFalse(passed.checking());
    assertEquals(Arrays.asList("The assistant's own tests: 4 passed.", "A trial on sample data: Would send: You ran 21.4 km in 3 runs this week."), passed.checked());
    Addons.Sheet checking = sheet(proof("checking", "[]", 0), "");
    assertFalse(checking.approvable());
    assertTrue(checking.checking());
    assertTrue(checking.checked().isEmpty());
    assertFalse("an unknown state is still checking", sheet(proof("odd", "[]", 0), "").approvable());
    Addons.Sheet failed = sheet(proof("failed", "[]", 0), "");
    assertFalse(failed.approvable());
    assertEquals(Arrays.asList("test_week: expected 3 runs", Addons.TOLD), failed.failure());
    assertFalse("code of its own, nothing checked: not yet", sheet("null", "").approvable());
    Addons.Sheet recipe = sheetRecipe();
    assertTrue("a recipe has nothing of the assistant's to check", recipe.approvable());
    assertTrue(recipe.isRecipe());
  }

  private static Addons.Sheet sheetRecipe () {
    try {
      return Connect.proposal(new JSONObject("{\"id\":\"p1\",\"title\":\"Backup copy\",\"kind\":\"addon\",\"addon\":{\"when\":\"After the nightly backup\","
        + "\"recipe\":\"backup-copy\",\"proof\":null,\"code\":null}}")).addon;
    } catch (Exception e) {
      throw new AssertionError(e);
    }
  }

  @Test public void theTrialsFilesShowFiveAndHowManyMore () {
    String seven = "[\"a.md\",\"b.md\",\"c.md\",\"d.md\",\"e.md\",\"f.md\",\"g.md\"]";
    assertEquals(Arrays.asList("a.md", "b.md", "c.md", "d.md", "e.md", "and 37 more"), sheet(proof("passed", seven, 42), "").files());
    assertEquals(Arrays.asList("a.md", "b.md"), sheet(proof("passed", "[\"a.md\",\"b.md\"]", 2), "").files());
    assertTrue(sheet(proof("passed", "[]", 0), "").files().isEmpty());
  }

  @Test public void readsTheSheetsSamplesAndCant () {
    Addons.Sheet s = sheet(proof("passed", "[]", 0), "");
    assertEquals("only the two sample files it may carry", Collections.singletonList("vault.json"), new java.util.ArrayList<>(s.samples.keySet()));
    assertEquals(Addons.SEALED, s.cantLine());
    assertEquals("Mondays at 08:00", s.when);
    assertEquals("def run(): pass", s.code);
    assertEquals("", s.previousCode);
  }

  @Test public void aConnectorProposalHasNoAddon () throws Exception {
    Connect.Proposal p = Connect.proposal(new JSONObject("{\"id\":\"air-quality\",\"title\":\"Air quality\",\"state\":\"new\",\"digest\":\"d\"}"));
    assertNull(p.addon);
    assertFalse(p.isAddon());
    assertEquals("", p.kind);
  }

  @Test public void anUpdatesCodeShowsItsChangedLines () {
    assertEquals(Arrays.asList("  a", "- b", "+ B", "  c", "+ d"), Addons.diff("a\nb\nc", "a\nB\nc\nd"));
    assertEquals(Arrays.asList("+ x", "+ y"), Addons.diff(null, "x\ny"));
    assertEquals(Arrays.asList("- x"), Addons.diff("x", ""));
  }

  // ---------------------------------------------------------------- the demo

  private Connect.Overview overview () {
    SecretsClient.Result r = new SecretsClient(DemoConnect.INSTANCE, "offline").get(Connect.BASE);
    assertTrue(r.ok());
    return Connect.overview(r.json());
  }

  @Test public void theDemoHasTwoAddonsAndOneToApprove () throws Exception {
    Connect.More m = overview().more;
    // with the demo's two copies of the backup, the backup-copy recipe's add-ons (BackupCopiesTest)
    assertEquals(Arrays.asList("my-slack-backup", "my-bank-mail", "my-copy-dropbox", "my-copy-drive"), ids(Addons.of(m)));
    Connect.Connector slack = m.get("my-slack-backup");
    assertEquals("Saved 1,240 Slack messages from 14 channels.", Addons.subtitle(slack));
    assertTrue(Addons.canRollBack(slack));
    assertEquals("Every day at 03:00", slack.addon.schedule);
    assertEquals(5, slack.addon.tests);
    Connect.Connector bank = m.get("my-bank-mail");
    assertEquals(Connect.Tone.FAILED, Connect.tone(bank));
    assertTrue(Addons.subtitle(bank).startsWith("Your vault's Gmail folder is larger"));
    assertFalse(Addons.canRollBack(bank));
    assertEquals(NOW + 4 * 3600, bank.addon.nextRun);
    assertEquals(Collections.singletonList("p00000000000000a1"), proposalIds(Addons.proposals(m)));
    SecretsClient c = new SecretsClient(DemoConnect.INSTANCE, "offline");
    Connect.Proposal p = Connect.proposal(c.get(Connect.proposalPath("p00000000000000a1")).json());
    assertEquals("Garmin week", p.title);
    assertTrue(p.addon.approvable());
    assertEquals("Mondays at 08:00", p.addon.when);
    assertEquals(4, p.addon.proof.passed);
    assertEquals(20, p.addon.code.split("\n").length);
    String said = DemoConnect.INSTANCE.signed("connector.approve", new JSONObject().put("id", p.id).put("digest", p.digest));
    assertTrue(said.contains("Garmin week is on"));
  }

  private static List<String> proposalIds (List<Connect.Proposal> list) {
    List<String> out = new java.util.ArrayList<>();
    for (Connect.Proposal p : list) out.add(p.id);
    return out;
  }

  @Test public void theDemoPausesResumesRollsBackAndRemoves () throws Exception {
    SecretsClient c = new SecretsClient(DemoConnect.INSTANCE, "offline");
    Connect.Connector paused = Connect.connector(c.call("PUT", "/api/v1/connect/more/my-slack-backup", "{\"on\":false}").json());
    assertTrue(Addons.paused(paused));
    assertEquals("", Addons.next(paused, NOW, UTC));
    String digest = paused.digest;
    try {
      DemoConnect.INSTANCE.signed("connector.on", new JSONObject().put("id", "my-slack-backup").put("digest", D64));
      throw new AssertionError("resumed another version");
    } catch (DemoConnect.Stale e) {
      assertTrue(e.getMessage().contains("changed"));
    }
    DemoConnect.INSTANCE.signed("connector.on", new JSONObject().put("id", "my-slack-backup").put("digest", digest));
    assertFalse(Addons.paused(overview().more.get("my-slack-backup")));
    Connect.Connector slack = overview().more.get("my-slack-backup");
    String back = DemoConnect.INSTANCE.signed("addon.rollback", Secrets.rollbackArgs(slack.id, slack.addon.previous));
    assertTrue(back.contains("The notes it wrote stay"));
    assertFalse("nothing before it any more", Addons.canRollBack(overview().more.get("my-slack-backup")));
    assertTrue(DemoConnect.INSTANCE.signed("connector.delete", new JSONObject().put("id", "my-bank-mail").put("data", "keep")).contains("stay"));
    assertEquals(Arrays.asList("my-slack-backup", "my-copy-dropbox", "my-copy-drive"), ids(Addons.of(overview().more)));
    // through the demo's Secrets as the app sends it: an unknown op would be refused
    assertTrue(Secrets.OPS.contains("addon.rollback"));
  }

  /** The schedule is said through When, in the reader's zone and clock format, as the next run; the server's words without parts. */
  @Test public void theScheduleIsSaidInTheReadersTimeFormat () throws Exception {
    long at = ZonedDateTime.of(2026, 12, 8, 3, 0, 0, 0, ZoneId.of("UTC")).toEpochSecond();
    When.Style h12 = When.DEFAULT.with(ZoneId.of("UTC"), false);
    Addons.Addon daily = Addons.addon(new JSONObject().put("schedule", "Every day at 03:00")
      .put("scheduleParts", new JSONObject().put("kind", "daily").put("at", at)));
    assertEquals("Daily at 3:00", Addons.schedule(daily, UTC));
    assertEquals("Daily at " + When.time(at, h12), Addons.schedule(daily, h12));
    Addons.Addon weekly = Addons.addon(new JSONObject().put("schedule", "Mondays at 03:00")
      .put("scheduleParts", new JSONObject().put("kind", "weekly").put("at", at).put("days", new org.json.JSONArray().put("mon"))));
    assertEquals("Every Monday at 3:00", Addons.schedule(weekly, UTC));
    Addons.Addon every = Addons.addon(new JSONObject().put("schedule", "Every 6 hours")
      .put("scheduleParts", new JSONObject().put("kind", "every").put("minutes", 360)));
    assertEquals("Every 6 hours", Addons.schedule(every, UTC));
    Addons.Addon old = Addons.addon(new JSONObject().put("schedule", "Every day at 03:00"));
    assertEquals("Every day at 03:00", Addons.schedule(old, UTC));
    Addons.Sheet sheet = Addons.sheet(new JSONObject().put("when", "Mondays at 08:00")
      .put("whenParts", new JSONObject().put("kind", "weekly").put("at", at).put("days", new org.json.JSONArray().put("mon").put("fri"))));
    assertEquals("Mon and Fri at 3:00", Addons.whenWords(sheet, UTC));
  }
}
