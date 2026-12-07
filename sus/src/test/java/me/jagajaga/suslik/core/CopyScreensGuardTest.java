package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * A copy of the backup on Android, read from the sources (run from sus/, as CI does): the add-on sheet holds the sign-in's
 * port (CopyCatch) before it starts the sign-in and before the browser opens, says the port is taken instead of opening
 * anything, listens only for the sign-in's own state, and never logs the caught address; the pasted address is a secret
 * field taken (and blanked) before it is sent; Pause on a copy is the signed backup.copy.pause and never the add-on's
 * unsigned PUT; Turn on is the signed backup.copy.on; the Backups page's copies open their add-on sheet, and Add a copy
 * opens the approval sheet of the proposal it made.
 */
public class CopyScreensGuardTest {
  private static final Path APP = Paths.get("../app/src/main/java/me/jagajaga/suslik");

  private static String read (Path p) {
    try {
      return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new AssertionError("cannot read " + p.toAbsolutePath(), e);
    }
  }

  /** The body of `fun name(` up to the next member at the class's indentation. */
  private static String function (String src, String name) {
    int at = src.indexOf("fun " + name + "(");
    if (at < 0) return "";
    int end = src.length();
    for (String next : new String[] {"\n  fun ", "\n  override fun ", "\n  private fun ", "\n  protected fun ", "\n  /**", "\n  private val ", "\n  private var "}) {
      int n = src.indexOf(next, at + 5);
      if (n > 0 && n < end) end = n;
    }
    return src.substring(at, end);
  }

  private static boolean before (String body, String first, String then) {
    int a = body.indexOf(first), b = body.indexOf(then);
    return a >= 0 && b >= 0 && a < b;
  }

  static List<String> problems (String sheet, String backups) {
    List<String> out = new ArrayList<>();
    String signIn = function(sheet, "signIn");
    if (!before(signIn, "CopyCatch.open()", "\"/signin\"")) out.add("the sign-in starts before the port is held");
    if (!signIn.contains("portTaken = true\n      return show()") || !before(signIn, "if (held == null)", "\"/signin\"")) out.add("a taken port does not stop the sign-in");
    if (!sheet.contains("if (portTaken) add(note(BackupCopies.PORT_TAKEN)")) out.add("a taken port is not said");
    String open = function(sheet, "openSignIn");
    if (!before(open, "held.expect(state)", "openBrowser(l.url)")) out.add("the browser opens before the catch listens");
    if (!open.contains("val state = l.state()") || !open.contains("if (state.isEmpty()) return closeCatch()")) out.add("the catch listens for any state");
    if (!open.contains("val held = catcher ?: return")) out.add("the browser opens with nothing listening");
    if (function(sheet, "openSignIn").contains("Log.") || function(sheet, "sendRedirect").contains("redirect}")) out.add("the caught address is logged");
    String paste = function(sheet, "sendPasted");
    if (!paste.contains("takeTyped(row)") || !before(paste, "takeTyped(row)", "sendRedirect(")) out.add("the pasted address is not taken first");
    if (paste.contains("stringValue")) out.add("the pasted address is read from the row");
    if (!sheet.contains("secretRow(R.id.edit_suslikCopyRedirect")) out.add("the paste field is not a secret field");
    String pause = function(sheet, "pauseCopy");
    if (!pause.contains("BackupCopies.pause(cid)") || !pause.contains("SusSecrets.send(this, req.op, req.body")) out.add("a copy's pause is not signed");
    if (pause.contains("/more/") || pause.contains("SusConnect.call(")) out.add("a copy's pause goes unsigned");
    if (!sheet.contains("R.id.btn_suslikAddonPause -> if (k != null) pauseCopy(c) else pause(c)")) out.add("Pause on a copy is the add-on's");
    if (!function(sheet, "turnOn").contains("SusSecrets.send(this, req.op, req.body")) out.add("Turn on is not signed");
    if (!function(sheet, "resumeCopy").contains("BackupCopies.resume(cid)")) out.add("a copy's resume is not its own");
    if (!function(sheet, "destroy").contains("closeCatch()")) out.add("the port stays held after the sheet");
    if (!backups.contains("R.id.btn_suslikBackupsCopy -> ((v.tag as? ListItem)?.data as? String)?.let { navigateTo(SusExtensionRouter.addon(")) out.add("a copy's row opens no add-on sheet");
    String add = function(backups, "addCopy");
    if (!add.contains("BackupCopies.proposal(id, k)") || !add.contains("navigateTo(SusConnectorApprovalController(")) out.add("Add a copy does not go through the approval sheet");
    return out;
  }

  private static String sheet () {
    return read(APP.resolve("connect/SusAddons.kt"));
  }

  private static String backups () {
    return read(APP.resolve("settings/SusBackupsController.kt"));
  }

  @Test public void theCopysSheetAndTheBackupsPageKeepTheRules () {
    assertEquals(new ArrayList<String>(), problems(sheet(), backups()));
  }

  /** The guard can fail: each rule, broken once in a copy of the sources, is reported. */
  @Test public void theGuardCatchesEachBreak () {
    String sheet = sheet(), backups = backups();
    String[][] breaks = {
      {"port after start", "    val held = try { CopyCatch.open() } catch (e: java.io.IOException) { null }\n", ""},
      {"taken port goes on", "      portTaken = true\n      return show()\n", "      portTaken = true\n"},
      {"taken port unsaid", "    if (portTaken) add(note(BackupCopies.PORT_TAKEN).setTextColorId(ColorId.textNegative))\n", ""},
      {"browser first", "    held.expect(state) { redirect -> UI.post { if (!isDestroyed) sendRedirect(redirect) } }\n", ""},
      {"any state", "    if (state.isEmpty()) return closeCatch()\n", ""},
      {"pasted read from the row", "takeTyped(row)[row].orEmpty().trim()", "row.stringValue.orEmpty().trim()"},
      {"paste not secret", "secretRow(R.id.edit_suslikCopyRedirect, ", "valued(R.id.edit_suslikCopyRedirect, "},
      {"pause unsigned", "SusSecrets.send(this, req.op, req.body, \"Pause ${c.title}\") { reload() }",
        "SusConnect.call(\"PUT\", \"${Connect.BASE}/more/${c.id}\", JSONObject().put(\"on\", false)) { reload() }"},
      {"pause the add-on's", "R.id.btn_suslikAddonPause -> if (k != null) pauseCopy(c) else pause(c)", "R.id.btn_suslikAddonPause -> pause(c)"},
      {"held after", "    stopPolling()\n    closeCatch()\n    super.destroy()", "    stopPolling()\n    super.destroy()"},
    };
    for (String[] b : breaks) {
      assertTrue(b[0] + ": the text to break is there", sheet.contains(b[1]));
      assertFalse(b[0] + " broken is caught", problems(sheet.replace(b[1], b[2]), backups).isEmpty());
    }
    String row = "R.id.btn_suslikBackupsCopy -> ((v.tag as? ListItem)?.data as? String)?.let { navigateTo(SusExtensionRouter.addon(";
    assertTrue(backups.contains(row));
    assertFalse(problems(sheet, backups.replace(row, "R.id.btn_suslikBackupsCopy -> (")).isEmpty());
  }
}
