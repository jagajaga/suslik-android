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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The backup key's sheet (app secure/SusKeySheet.kt), read from its source (run from sus/, as CI does): its own window
 * is FLAG_SECURE before the key is drawn, in the demo too; the key's text is not selectable, not saved, marked
 * sensitive; Copy marks the clip sensitive and clears it after a minute; the key comes only from its own export's
 * answer (BackupPage.keyOf) and goes into no log line, toast or notification.
 */
public class BackupKeySheetGuardTest {
  private static final Path SHEET = Paths.get("../app/src/main/java/me/jagajaga/suslik/secure/SusKeySheet.kt");
  private static final Path PAGE = Paths.get("../app/src/main/java/me/jagajaga/suslik/settings/SusBackupsController.kt");

  private static String read (Path p) {
    try {
      return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new AssertionError("cannot read " + p.toAbsolutePath(), e);
    }
  }

  @Test public void theSheetsWindowIsSecureBeforeTheKeyIsDrawnAndInTheDemoToo () {
    String src = read(SHEET);
    int shown = src.indexOf("val dialog = page.showAlert(b)");
    int secure = src.indexOf("dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)");
    int filled = src.indexOf("groups.forEachIndexed");
    assertTrue("shown, then FLAG_SECURE, then the groups filled in", shown > 0 && secure > shown && filled > secure);
    String between = src.substring(shown, filled);
    assertFalse("no UI.post or other wait between showing it and making it secure", between.contains("UI.post") || between.contains("postDelayed"));
    assertFalse("never skipped in the demo", src.contains("SusDemo.isActive) w.") || between.contains("SusDemo"));
    assertFalse("never cleared", src.contains("clearFlags"));
  }

  @Test public void theKeysTextIsNotSelectableSavedOrReadOut () {
    String src = read(SHEET);
    for (String must : new String[] {"setTextIsSelectable(false)", "isSaveEnabled = false", "freezesText = false",
      "setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)", "IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS"}) {
      assertTrue(must, src.contains(must));
    }
    assertFalse("no selectable text", src.contains("setTextIsSelectable(true)") || src.contains("textIsSelectable = true"));
    assertTrue("the typed groups' fields are secret fields", src.contains("SusSecretsPage.secretField("));
  }

  @Test public void copyIsSensitiveAndExpires () {
    String src = read(SHEET);
    int at = src.indexOf("internal fun copy(");
    assertTrue(at > 0);
    String copy = src.substring(at);
    assertTrue("marked sensitive", copy.contains("ClipDescription.EXTRA_IS_SENSITIVE") && copy.contains("\"android.content.extra.IS_SENSITIVE\""));
    assertTrue("cleared after a minute", copy.contains("BackupPage.CLIPBOARD_CLEAR_MS") && copy.contains("clearPrimaryClip()"));
    assertTrue("only when nothing was copied since", copy.contains("if (changes <= 1)"));
    assertEquals(60_000L, BackupPage.CLIPBOARD_CLEAR_MS);
    assertEquals("Copied. The clipboard is cleared in 1 minute.", BackupPage.COPIED);
    assertTrue("the sheet says so", src.contains("status.text = BackupPage.COPIED"));
  }

  @Test public void theKeyComesOnlyFromItsOwnExportAndGoesNowhere () {
    String src = read(SHEET);
    assertTrue("from its own export's answer", src.contains("val key = BackupPage.keyOf(j, s.exportId)"));
    assertFalse("never read from another field", Pattern.compile("optString\\(\"key\"").matcher(src).find());
    List<String> hits = new ArrayList<>();
    Matcher m = Pattern.compile("(Log\\.[a-z]\\(|println\\(|showToast\\(|notify\\()[^\\n]*").matcher(src);
    while (m.find()) if (Pattern.compile("\\bkey\\b|s\\.key|\\$\\{?k\\b|groups|typed|secret").matcher(m.group()).find()) hits.add(m.group().trim());
    assertEquals("log or toast lines with the key in them", new ArrayList<String>(), hits);
    assertTrue("closing drops it", src.contains("s.key = null"));
    assertTrue("a late answer is dropped", src.contains("if (!s.alive"));
    String page = read(PAGE);
    assertFalse("the page never holds the key", page.contains("keyOf(") || page.contains("backup.key.export"));
  }
}
