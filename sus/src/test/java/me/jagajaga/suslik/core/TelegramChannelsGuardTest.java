package me.jagajaga.suslik.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * No Telegram notification channels (the review's L2: "Private Chats and Mentions", "Groups" and "Channels" in a group
 * named after the account, in Android's notification settings). Suslik posts on its own, ungrouped channels
 * (SusNotifier). Read from the sources (run from sus/, as CI does):
 *
 * <ul>
 * <li>nothing in the app creates a notification channel group, and nothing builds Telegram X's channel group object
 *     (TdlibNotificationChannelGroup), which is what made the group and its three channels;</li>
 * <li>every start removes the groups an older install has: TdlibNotificationManager.onPerformStartup queues the
 *     removal, and TdlibNotificationChannelGroup.removeAll deletes every group of the app.</li>
 * </ul>
 */
public class TelegramChannelsGuardTest {
  static final Path APP = UpstreamPromosGuardTest.TGX.getParent().getParent().getParent();
  static final Path MANAGER = UpstreamPromosGuardTest.TGX.resolve("telegram/TdlibNotificationManager.java");
  static final Path GROUP = UpstreamPromosGuardTest.TGX.resolve("telegram/TdlibNotificationChannelGroup.java");

  static List<Path> sources () {
    try (Stream<Path> s = Files.walk(APP)) {
      return s.filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".kt")).collect(Collectors.toList());
    } catch (IOException e) {
      throw new AssertionError("cannot list " + APP.toAbsolutePath(), e);
    }
  }

  @Test
  public void noSourceCreatesAChannelGroup () {
    List<Path> all = sources();
    assertTrue("app sources found under " + APP.toAbsolutePath(), all.size() > 100);
    for (Path p : all) {
      String code = UpstreamPromosGuardTest.code(p);
      assertFalse(p + " creates a notification channel group", code.contains("createNotificationChannelGroup("));
      assertFalse(p + " builds Telegram X's channel group", code.contains("new TdlibNotificationChannelGroup("));
    }
  }

  @Test
  public void startupRemovesTelegramGroups () {
    String manager = UpstreamPromosGuardTest.code(MANAGER);
    String startup = UpstreamPromosGuardTest.body(manager, "public void onPerformStartup (");
    assertTrue("onPerformStartup queues REMOVE_TELEGRAM_CHANNELS", startup.contains("REMOVE_TELEGRAM_CHANNELS"));
    int handler = manager.indexOf("case REMOVE_TELEGRAM_CHANNELS:");
    assertTrue("the queue handles REMOVE_TELEGRAM_CHANNELS", handler >= 0);
    String handled = manager.substring(handler, manager.indexOf("break;", handler));
    assertTrue("REMOVE_TELEGRAM_CHANNELS calls TdlibNotificationChannelGroup.removeAll()",
      handled.contains("TdlibNotificationChannelGroup.removeAll()"));
    String removeAll = UpstreamPromosGuardTest.body(UpstreamPromosGuardTest.code(GROUP), "public static void removeAll (");
    assertTrue("removeAll walks every group", removeAll.contains("getNotificationChannelGroups()"));
    assertTrue("removeAll deletes each group", removeAll.contains("deleteNotificationChannelGroup(group.getId())"));
  }
}
