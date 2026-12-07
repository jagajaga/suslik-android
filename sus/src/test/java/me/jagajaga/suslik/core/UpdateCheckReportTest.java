package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * The diagnostics' "updates" section (flat: checkedAt, problem, pending, available), only with what the phone knows;
 * its wiring into the diagnostics the phone posts; and the Inbox item's target (suslik://settings/updates) opening
 * Settings ▸ Updates.
 */
public class UpdateCheckReportTest {
  @Test public void theSection () {
    JSONObject j = UpdateCheckReport.section(1_796_000_000_123L, "Update check failed: x", true, "2.1.172-arm64", 210, 200);
    assertEquals(1_796_000_000L, j.optLong("checkedAt"));
    assertEquals("Update check failed: x", j.optString("problem"));
    assertTrue(j.getBoolean("pending"));
    assertEquals("2.1.172", j.optString("available"));
    assertEquals(4, j.length()); // flat, nothing else
  }

  @Test public void whatItDoesNotKnowIsLeftOut () {
    JSONObject j = UpdateCheckReport.section(0, null, false, null, 0, 200);
    assertFalse(j.has("checkedAt"));
    assertFalse(j.has("problem"));
    assertFalse(j.has("available"));
    assertFalse(j.getBoolean("pending"));
    assertFalse(UpdateCheckReport.section(5000, "  ", false, null, 0, 1).has("problem"));
    // the newer version found before is installed now: not "available" any more
    assertFalse(UpdateCheckReport.section(5000, null, false, "2.1.172", 210, 210).has("available"));
  }

  @Test public void theProblemWorthSaying () {
    assertEquals("Update check failed: Can't reach", UpdateCheckReport.problem("Can't reach", "cut", true, true));
    assertEquals("Update download stopped: cut", UpdateCheckReport.problem(null, "cut", true, true));
    assertEquals("Update download stopped", UpdateCheckReport.problem(null, "", false, false));
    assertEquals(UpdateCheckReport.CANT_INSTALL, UpdateCheckReport.problem(null, null, true, true));
    assertEquals(UpdateCheckReport.CHECKS_OFF, UpdateCheckReport.problem(null, null, false, true));
    assertNull(UpdateCheckReport.problem(null, null, false, false));
  }

  private static String read (String path) throws Exception {
    File f = new File(UpdatesWordsTest.root(), path);
    assertTrue("moved? " + path, f.isFile());
    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
  }

  /** The phone posts the section with its diagnostics, built from SusUpdater's record of its checks. */
  @Test public void diagnosticsCarryTheSection () throws Exception {
    String diag = read("app/src/main/java/me/jagajaga/suslik/notify/SusDiagnostics.java");
    assertTrue(diag.contains("j.put(\"updates\", me.jagajaga.suslik.ui.SusUpdater.diagnostics(app))"));
    String updater = read("app/src/main/java/me/jagajaga/suslik/ui/SusUpdater.java");
    assertTrue(updater.contains("UpdateCheckReport.section("));
    // every check of version.json is recorded: the user's, the automatic one and the quiet one of Settings
    int recorded = updater.split("checked\\(c\\.context\\(\\)|checked\\(context,", -1).length - 1;
    assertTrue("checks recorded: " + recorded, recorded >= 4);
  }

  /** The server's Inbox item targets suslik://settings/updates: a Settings link to the Updates page. */
  @Test public void inboxTargetOpensUpdates () throws Exception {
    SusLink l = SusLink.parse("suslik://settings/updates");
    assertEquals(SusLink.Kind.SETTINGS, l.kind);
    assertEquals("updates", l.id);
    assertEquals("updates", Find.settingsPage(l.id));
    assertTrue(read("app/src/main/java/me/jagajaga/suslik/settings/SusSettingsLinks.kt")
      .contains("\"updates\" -> SusUpdatesController(activity, tdlib)"));
  }
}
