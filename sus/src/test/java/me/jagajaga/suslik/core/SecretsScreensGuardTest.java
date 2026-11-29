package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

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
 * Settings → Secrets, the rules for what he types (secrets-in-apps.md §3: "never keep a typed value after sending"),
 * read from the app's sources (run from sus/, as CI does): every page is a SusSecretsPage, which forbids screenshots
 * (FLAG_SECURE; the offline demo only), every field is incognito for the keyboard and closed to autofill, a value or a
 * card is taken out of its fields (and blanked) before the change that carries it is built, nothing logs a value, links
 * open only as https in a Custom Tab, and nothing goes through the engine's generic Api call (a 401 there signs out).
 */
public class SecretsScreensGuardTest {
  private static final Path SECURE = Paths.get("../app/src/main/java/me/jagajaga/suslik/secure");
  private static final Path CORE = Paths.get("src/main/java/me/jagajaga/suslik/core");

  private static String read (Path p) {
    try {
      return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new AssertionError("cannot read " + p.toAbsolutePath(), e);
    }
  }

  private static List<Path> pages () throws IOException {
    assertTrue("run from sus/: " + SECURE.toAbsolutePath(), Files.isDirectory(SECURE));
    try (Stream<Path> s = Files.list(SECURE)) {
      return s.filter(p -> p.toString().endsWith(".kt")).sorted().collect(Collectors.toList());
    }
  }

  /** The text of the function `fun name(` in [src], up to the next top-level-ish `fun ` or class. */
  private static String function (String src, String name) {
    int at = src.indexOf("fun " + name + "(");
    if (at < 0) fail("no fun " + name);
    int next = src.indexOf("\n  fun ", at + 5);
    int next2 = src.indexOf("\n  override fun ", at + 5);
    int next3 = src.indexOf("\n  private fun ", at + 5);
    int end = src.length();
    for (int n : new int[] {next, next2, next3}) if (n > 0 && n < end) end = n;
    return src.substring(at, end);
  }

  @Test public void everySecretsScreenIsASecretsPage () throws IOException {
    Pattern cls = Pattern.compile("class (\\w+)\\([^)]*\\) *: *([\\w.]+)\\(");
    int n = 0;
    for (Path p : pages()) {
      Matcher m = cls.matcher(read(p));
      while (m.find()) {
        if (m.group(1).equals("SusSecretsPage")) continue;
        n++;
        assertEquals(m.group(1) + " (" + p.getFileName() + ") must extend SusSecretsPage (no screenshots, typed values forgotten)", "SusSecretsPage", m.group(2).replaceAll(".*\\.", ""));
      }
    }
    assertTrue("found the pages", n >= 10);
    String base = read(SECURE.resolve("SusSecretsPage.kt"));
    assertTrue("abstract class SusSecretsPage(context: Context, tdlib: Tdlib) : SusList(", base.contains("abstract class SusSecretsPage(context: Context, tdlib: Tdlib) : SusList("));
  }

  @Test public void noScreenshotsOfTheseScreens () {
    String base = read(SECURE.resolve("SusSecretsPage.kt"));
    // Set while a page is in view; the only exception is the offline demo (sample data, captured by the smoke run).
    assertTrue(base.contains("if (on && !SusDemo.isActive) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else w.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)"));
    assertTrue("onFocus turns it on", function(base, "onFocus").contains("secure(true)"));
    assertFalse("nothing else clears it early", function(base, "onFocus").contains("secure(false)"));
  }

  @Test public void everyFieldIsIncognitoAndClosedToAutofill () throws IOException {
    String base = read(SECURE.resolve("SusSecretsPage.kt"));
    String sf = function(base, "secretField");
    for (String flag : new String[] {"InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS", "EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING",
      "View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS", "isSaveEnabled = false"}) {
      assertTrue("secretField sets " + flag, sf.contains(flag));
    }
    assertTrue("registered fields get it", function(base, "editRow").contains("secretField(edit.editText"));
    // Any other field set up in the package (an editRow override, the set-up code) goes through secretField too.
    for (Path p : pages()) {
      String src = read(p);
      int at = -1;
      while ((at = src.indexOf("override fun editRow(", at + 1)) >= 0) {
        String body = src.substring(at, Math.min(src.length(), src.indexOf("\n  }", at) + 4));
        assertTrue(p.getFileName() + ": editRow must use secretField", body.contains("secretField(") || body.contains("super.editRow("));
      }
      assertFalse(p.getFileName() + ": no autofill hints on a secrets page", src.contains("setAutofillHints(") || src.contains("AUTOFILL_HINT_"));
    }
    String set = function(read(SECURE.resolve("SusSecrets.kt")), "setUp");
    assertTrue("the authenticator code field is a secret field", set.contains("SusSecretsPage.secretField("));
  }

  @Test public void typedValuesAreTakenBeforeTheChangeThatCarriesThem () throws IOException {
    int sends = 0;
    for (Path p : pages()) {
      String src = read(p);
      Matcher m = Pattern.compile("SusSecrets\\.send\\(this, \"(secret\\.set|card\\.save|pay\\.save)\"").matcher(src);
      while (m.find()) {
        sends++;
        String before = src.substring(Math.max(0, m.start() - 1200), m.start());
        int fn = before.lastIndexOf("fun ");
        String body = fn >= 0 ? before.substring(fn) : before;
        assertTrue(p.getFileName() + ": " + m.group(1) + " is built from takeTyped(...) in the same function (fields blanked first)", body.contains("takeTyped("));
        assertFalse(p.getFileName() + ": " + m.group(1) + " must not read the field's row text", body.contains(".stringValue"));
      }
    }
    assertEquals("secret.set and card.save", 2, sends);
    String base = read(SECURE.resolve("SusSecretsPage.kt"));
    assertTrue("takeTyped goes through SecretDraft.take with the wiper", function(base, "takeTyped").contains("draft.take(wiper"));
    assertTrue("leaving the page forgets", function(base, "destroy").contains("forgetTyped()"));
    assertTrue("going to the background forgets", function(base, "onActivityPause").contains("forgetTyped()"));
  }

  @Test public void nothingLogsAValue () throws IOException {
    Pattern log = Pattern.compile("(Log\\.[a-z]\\(|println\\(|printStackTrace)[^\\n]*");
    Pattern bad = Pattern.compile("\\$\\{?(payload|typed|args|value|sig|cvc|digits|number|draft|body|t\\[|card\\b|key\\b)");
    List<String> hits = new ArrayList<>();
    for (Path p : pages()) {
      Matcher m = log.matcher(read(p));
      while (m.find()) if (bad.matcher(m.group()).find()) hits.add(p.getFileName() + ": " + m.group().trim());
    }
    assertEquals("log lines with a value in them", new ArrayList<String>(), hits);
    for (String f : new String[] {"Secrets.java", "SecretsClient.java", "SecretDraft.java", "DemoSecrets.java"}) {
      String src = read(CORE.resolve(f));
      assertFalse(f + " logs nothing", src.contains("Log.") || src.contains("System.out") || src.contains("System.err") || src.contains("printStackTrace"));
    }
  }

  @Test public void linksOpenOnlyAsHttpsInACustomTab () throws IOException {
    for (Path p : pages()) {
      String src = read(p);
      assertFalse(p.getFileName() + ": no WebView on a secrets page", src.contains("WebView"));
      if (!p.getFileName().toString().equals("SusSecretsPage.kt")) {
        assertFalse(p.getFileName() + ": open links with openBrowser", src.contains("ACTION_VIEW") || src.contains("CustomTabsIntent"));
      }
    }
    String open = function(read(SECURE.resolve("SusSecretsPage.kt")), "openBrowser");
    assertTrue("only a link Secrets.openable takes", open.indexOf("Secrets.openable(url)") >= 0 && open.indexOf("Secrets.openable(url)") < open.indexOf("CustomTabsIntent"));
  }

  @Test public void secretsNeverGoThroughTheEnginesGenericCall () throws IOException {
    for (Path p : pages()) assertFalse(p.getFileName() + ": SusFunctions.Api signs out on a step-up 401", read(p).contains("SusFunctions"));
    String settings = read(Paths.get("../app/src/main/java/me/jagajaga/suslik/settings/SusSettingsController.kt"));
    assertFalse(settings.contains("\"/api/v1/secure\"") || settings.contains("\"/api/v1/secrets"));
  }

  @Test public void eachChangeIsSignedFreshRightBeforeSending () {
    String send = function(read(SECURE.resolve("SusSecrets.kt")), "send");
    Matcher m = Pattern.compile("Secrets\\.payload\\(Secrets\\.newId\\(random\\), op, args, System\\.currentTimeMillis\\(\\), Secrets\\.newNonce\\(random\\), thisDevice\\(o\\)\\)").matcher(send);
    assertTrue("a new id, nonce and time, and this device, for every change", m.find());
    assertTrue("signed after the payload is built", send.indexOf("SusPhoneKey.sign(") > m.start());
    assertTrue("unsigned only for the three", send.contains("if (!Secrets.needsSignature(op)) return post(null)"));
  }

  @Test public void thePhonesKeyIsMadeOnlyBySetUpAndRemovedOnlyWhenAllowed () throws IOException {
    String secrets = read(SECURE.resolve("SusSecrets.kt")), phone = read(SECURE.resolve("SusPhoneKey.kt"));
    int forgets = 0, makes = 0, deletes = 0;
    for (Path p : pages()) {
      String src = read(p);
      forgets += src.split("SusPhoneKey\\.forget\\(\\)", -1).length - 1;
      makes += src.split("SusPhoneKey\\.ensure\\(\\)", -1).length - 1;
      deletes += src.split("deleteEntry\\(", -1).length - 1;
    }
    assertEquals("one caller removes the key", 1, forgets);
    assertEquals("one caller makes the key", 1, makes);
    assertEquals("one place deletes it", 1, deletes);
    assertTrue("only for set-up", function(secrets, "send").contains("op == \"device.enroll\" -> SusPhoneKey.ensure()"));
    String answer = function(secrets, "answerForget");
    assertTrue("the account and key are read again", answer.contains("val remove = forget.removesKey(answer, account(), SusPhoneKey.publicKey())"));
    assertTrue("only on that decision", answer.contains("if (remove) SusPhoneKey.forget()"));
    assertTrue("only the status of that change", function(secrets, "poll").contains("c.settled() && forget != null && forget.id() == f.id) answerForget(forget, c)"));
    String sign = function(phone, "sign");
    int invalid = sign.indexOf("catch (e: KeyPermanentlyInvalidatedException)"), other = sign.indexOf("catch (e: Exception)");
    assertTrue("a permanently invalid key is cleaned up straight away", invalid > 0 && other > invalid && !sign.contains("SusSecrets.")
      && sign.substring(invalid, other).contains("\n      forget()\n"));
    assertEquals("no other error removes it", 1, sign.split("forget\\(\\)", -1).length - 1);
  }
}
