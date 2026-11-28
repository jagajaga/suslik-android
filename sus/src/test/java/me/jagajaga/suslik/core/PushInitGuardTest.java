package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Telegram X's push handling stays gone, and the phone's push identity stays out of its log. Google push is Suslik's
 * own (SusFirebaseService, SusPush). Telegram X's token retrievers pass the push token or the installation ID in
 * their log messages, through PushManagerBridge. Read from the sources (run from sus/):
 *
 * <ul>
 * <li>nothing initializes the bridge;</li>
 * <li>until it is initialized, its log and error do nothing but that check: no other way out for a message.</li>
 * </ul>
 */
public class PushInitGuardTest {
  static final Path BRIDGE = Paths.get("../extension/bridge/src/main/kotlin/tgx/bridge/PushManagerBridge.kt");

  @Test
  public void nothingInitializesTelegramXsPush () {
    for (Path p : TelegramChannelsGuardTest.sources()) {
      assertFalse(p + " initializes Telegram X's push", UpstreamPromosGuardTest.code(p).contains("PushManagerBridge.initialize("));
    }
  }

  @Test
  public void theBridgeLogsNothingUninitialized () {
    String code = UpstreamPromosGuardTest.code(BRIDGE);
    assertTrue("the bridge is where the messages go", code.contains("@JvmStatic fun log(") && code.contains("@JvmStatic fun error("));
    assertEquals("if (::managerFactory.isInitialized) manager.log(format, *args)",
      UpstreamPromosGuardTest.body(code, "@JvmStatic fun log(").trim());
    assertEquals("if (::managerFactory.isInitialized) manager.error(format, t)",
      UpstreamPromosGuardTest.body(code, "@JvmStatic fun error(").trim());
  }
}
