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
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Where backups go, read from the app's sources (run from sus/, as CI does): one form (settings/
 * SusBackupDestinationController.kt) is the only place that builds or sends backup.destination, and the Backups page
 * opens it and nothing else; the form is a secrets page (no screenshots, typed values forgotten); the secret key is a
 * secret field taken (and blanked) right before sending, goes beside the signed payload, and into no log line or toast.
 */
public class BackupDestinationGuardTest {
  private static final Path APP = Paths.get("../app/src/main/java/me/jagajaga/suslik");
  private static final Path FORM = APP.resolve("settings/SusBackupDestinationController.kt");
  private static final Path PAGE = APP.resolve("settings/SusBackupsController.kt");

  private static String read (Path p) {
    try {
      return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new AssertionError("cannot read " + p.toAbsolutePath(), e);
    }
  }

  @Test public void oneFormBuildsAndSendsTheChange () throws IOException {
    List<String> builders = new ArrayList<>();
    try (Stream<Path> w = Files.walk(APP)) {
      for (Path p : w.filter(x -> x.toString().endsWith(".kt")).collect(Collectors.toList())) {
        String src = read(p);
        if (src.contains("BackupDestination.OP") || src.contains("BackupDestination.args(") || src.contains("\"backup.destination\"")) {
          builders.add(APP.relativize(p).toString().replace('\\', '/'));
        }
      }
    }
    assertEquals(java.util.Collections.singletonList("settings/SusBackupDestinationController.kt"), builders);
    String page = read(PAGE);
    assertTrue("the page opens the one form", page.contains("R.id.btn_suslikBackupsChangeDestination -> SusBackupDestinationController.open(this, summary)"));
    assertTrue("its button only when the server takes the change", page.contains("if (page.destinationButton.isNotEmpty())"));
  }

  @Test public void theSecretKeyIsASecretFieldTakenRightBeforeSending () {
    String src = read(FORM);
    assertTrue("a secrets page", src.contains(": SusConnectPage(context, tdlib)"));
    assertTrue("a secret field", src.contains("private val secretKey = secretRow("));
    int take = src.indexOf("val secret = takeTyped(secretKey)[secretKey]");
    int sign = src.indexOf("BackupDestination.args(ep, bk, ak, secret)");
    int send = src.indexOf("SusSecrets.send(this, BackupDestination.OP, args, ");
    assertTrue("checked, taken, hashed into the args, sent", take > 0 && sign > take && send > sign);
    assertTrue("beside the payload", src.substring(send, src.indexOf('\n', send)).contains("secret = secret"));
    List<String> hits = new ArrayList<>();
    Matcher m = Pattern.compile("(Log\\.[a-z]\\(|println\\(|showToast\\(|notify\\()[^\\n]*").matcher(src);
    while (m.find()) if (Pattern.compile("secret|args|draft").matcher(m.group()).find()) hits.add(m.group().trim());
    assertEquals("log or toast lines with the secret key in them", new ArrayList<String>(), hits);
  }
}
