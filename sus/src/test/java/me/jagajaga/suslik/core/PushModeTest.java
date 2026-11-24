package me.jagajaga.suslik.core;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PushModeTest {
  @Test
  public void fcmOnlyWhenTheServerHasIt () {
    assertEquals(PushMode.Mode.BACKGROUND_FETCH, PushMode.choose(false, true));
    assertEquals(PushMode.Mode.FCM, PushMode.choose(true, true));
    assertEquals(PushMode.Mode.BACKGROUND_FETCH, PushMode.choose(true, false));
    assertEquals(PushMode.Mode.BACKGROUND_FETCH, PushMode.choose(false, false));
  }

  @Test
  public void googlePushIsDroppedOnlyOnTheServersOwnNo () {
    assertTrue(PushMode.dropsGoogle(PushMode.Mode.BACKGROUND_FETCH, true, true));
    assertFalse("an offline start keeps the token", PushMode.dropsGoogle(PushMode.Mode.BACKGROUND_FETCH, false, true));
    assertFalse(PushMode.dropsGoogle(PushMode.Mode.BACKGROUND_FETCH, true, false));
    assertFalse(PushMode.dropsGoogle(PushMode.Mode.FCM, true, true));
    assertFalse(PushMode.dropsGoogle(PushMode.Mode.FCM, false, true));
  }

  /** PushTransport.ByServer (app, no JVM test there) decides by these two functions. */
  @Test
  public void byServerDecidesWithPushMode () throws Exception {
    String t = new String(Files.readAllBytes(Paths.get("../app/src/main/java/me/jagajaga/suslik/notify/PushTransport.java")), StandardCharsets.UTF_8);
    String byServer = t.substring(t.indexOf("final class ByServer"));
    assertTrue(byServer.contains("PushMode.choose(SusFetchJob.lastServerHasFcm(app), device)"));
    assertTrue(byServer.contains("PushMode.dropsGoogle(mode, confirmed, SusPush.isActive(app))) google.stop(app);"));
    assertEquals("google.stop only by dropsGoogle in apply, and in stop()", 2, byServer.split("google\\.stop\\(app\\)", -1).length - 1);
  }
}
