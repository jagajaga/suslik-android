package me.jagajaga.suslik.core;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** R12: only adb turns on the sign-in screen's sheet log (suslik://demo-pair-checks/on); a web page never does. */
public class DemoLinkSourceTest {
  @Test public void adbShellIsTrusted () {
    assertTrue(DemoLinkSource.trusted("android-app://com.android.shell", false));
    assertTrue(DemoLinkSource.trusted("android-app://com.android.shell/", false));
  }

  @Test public void browsersAndOtherAppsAreNot () {
    assertFalse(DemoLinkSource.trusted("android-app://com.android.chrome", false));
    assertFalse(DemoLinkSource.trusted("android-app://org.mozilla.firefox", false));
    assertFalse(DemoLinkSource.trusted("https://evil.example/", false));
    assertFalse(DemoLinkSource.trusted("android-app://com.android.shell.evil", false));
    assertFalse(DemoLinkSource.trusted("null", false));
    assertFalse(DemoLinkSource.trusted(null, false));
    assertFalse(DemoLinkSource.trusted("", false));
  }

  @Test public void aReferrerExtraIsNeverTrustedEvenNamingTheShell () {
    // intent://demo-pair-checks/on#Intent;scheme=suslik;S.android.intent.extra.REFERRER_NAME=android-app://com.android.shell;end
    assertFalse(DemoLinkSource.trusted("android-app://com.android.shell", true));
  }

  @Test public void mainActivityChecksTheSourceBeforeTheSwitch () throws Exception {
    String main = new String(Files.readAllBytes(Paths.get("../app/src/main/java/org/thunderdog/challegram/MainActivity.java")), StandardCharsets.UTF_8);
    int link = main.indexOf("\"suslik://demo-pair-checks/\"");
    int check = main.indexOf("DemoLinkSource.trusted(", link);
    int set = main.indexOf("setPairChecks(", link);
    assertTrue("MainActivity handles suslik://demo-pair-checks/", link > 0);
    assertTrue("the source is checked before SusDemo.setPairChecks", check > link && check < set);
    assertTrue(main.substring(link, set).contains("Intent.EXTRA_REFERRER_NAME"));
  }
}
