package me.jagajaga.suslik.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Text fields in a page's header follow theme changes. Telegram X made two with no theme listener (the edit-folder
 * name, the chat pickers' search), so after switching to dark their text kept the light theme's dark colour on the
 * dark header. Read from the sources (run from sus/):
 *
 * <ul>
 * <li>no HeaderEditText is created without a theme provider, but BubbleHeaderView's, which has none to hand;</li>
 * <li>so every BubbleHeaderView is followed at once by followTheme(this) where it is made.</li>
 * </ul>
 */
public class HeaderThemeGuardTest {
  static final Path BUBBLE = UpstreamPromosGuardTest.TGX.resolve("component/user/BubbleHeaderView.java");

  @Test
  public void headerFieldsHaveAThemeProvider () {
    for (Path p : TelegramChannelsGuardTest.sources()) {
      if (p.endsWith("BubbleHeaderView.java")) continue;
      String code = UpstreamPromosGuardTest.code(p);
      assertFalse(p + " creates a header field that ignores theme changes",
        Pattern.compile("HeaderEditText\\.create\\([^;]*,\\s*null\\)").matcher(code).find());
    }
  }

  @Test
  public void bubbleHeadersFollowTheTheme () {
    assertTrue("BubbleHeaderView offers followTheme", UpstreamPromosGuardTest.code(BUBBLE).contains("public void followTheme ("));
    int made = 0;
    for (Path p : TelegramChannelsGuardTest.sources()) {
      String code = UpstreamPromosGuardTest.code(p);
      Matcher m = Pattern.compile("(\\w+) = new BubbleHeaderView\\([^;]*\\);\\s*(\\S[^;]*;)").matcher(code);
      while (m.find()) {
        made++;
        assertTrue(p + ": a BubbleHeaderView without followTheme(this) right after",
          m.group(2).equals(m.group(1) + ".followTheme(this);"));
      }
    }
    assertTrue("the pickers make BubbleHeaderViews", made >= 1);
  }
}
