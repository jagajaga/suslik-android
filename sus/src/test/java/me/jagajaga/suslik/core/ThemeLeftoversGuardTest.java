package me.jagajaga.suslik.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Telegram X's themes and folder icons stay gone (the review's L5 and L9). Read from the sources (run from sus/):
 *
 * <ul>
 * <li>Settings → Themes offers Suslik's Deep glass themes only, and no "Bubbles in Chats" or Wallpaper row;</li>
 * <li>an install on a removed theme moves to Deep glass: the migration runs on both paths of the Deep glass one;</li>
 * <li>the folder icon picker has no Telegram icon: no name in ICON_NAMES resolves to Telegram's logo, and the Premium
 *     crown and Bitcoin drawables are gone.</li>
 * </ul>
 */
public class ThemeLeftoversGuardTest {
  static final String MANAGER = UpstreamPromosGuardTest.code(UpstreamPromosGuardTest.TGX.resolve("theme/ThemeManager.java"));
  static final String THEME = UpstreamPromosGuardTest.code(UpstreamPromosGuardTest.TGX.resolve("ui/SettingsThemeController.java"));
  static final String SETTINGS = UpstreamPromosGuardTest.code(UpstreamPromosGuardTest.TGX.resolve("telegram/TdlibSettingsManager.java"));
  static final String TD = UpstreamPromosGuardTest.code(UpstreamPromosGuardTest.TGX.resolve("data/TD.java"));

  @Test
  public void onlyDeepThemesAreOffered () {
    String body = UpstreamPromosGuardTest.body(MANAGER, "public List<ThemeInfo> getBuiltinThemes (");
    Matcher m = Pattern.compile("ThemeId\\.(\\w+)").matcher(body);
    int n = 0;
    while (m.find()) {
      n++;
      assertTrue("built-in theme " + m.group(1) + " is not Deep glass", m.group(1).startsWith("DEEP_"));
    }
    assertTrue("the Deep themes are offered", n >= 2);
  }

  @Test
  public void themesPageHasNoTelegramRows () {
    assertFalse("no Bubbles in Chats row", THEME.contains("R.string.ChatStyleBubbles"));
    assertFalse("no Wallpaper row", THEME.contains("R.id.btn_chatBackground, 0, R.string.Wallpaper"));
  }

  @Test
  public void removedThemesMoveToDeepGlass () {
    String once = UpstreamPromosGuardTest.body(SETTINGS, "private void suslikMigrateToDeepGlass (");
    int calls = 0;
    for (int i = once.indexOf("suslikMigrateToDeepOnly("); i >= 0; i = once.indexOf("suslikMigrateToDeepOnly(", i + 1)) calls++;
    assertTrue("both paths of the Deep glass migration run the Deep-only one", calls == 2);
    String only = UpstreamPromosGuardTest.body(SETTINGS, "private void suslikMigrateToDeepOnly (");
    assertTrue("a theme that is not Deep or custom moves", only.contains("!ThemeManager.isCustomTheme(saved) && !ThemeManager.isDeepTheme(saved)"));
    assertTrue("chats become bubbles", only.contains("ThemeManager.CHAT_STYLE_BUBBLES"));
  }

  @Test
  public void folderIconsHaveNoTelegramIcons () {
    String icons = UpstreamPromosGuardTest.body(TD, "public static @DrawableRes int iconByName (");
    assertFalse("no folder icon is Telegram's logo", icons.contains("R.drawable.baseline_telegram_24"));
    assertFalse("no Premium crown", icons.contains("baseline_crown_24"));
    assertFalse("no Bitcoin", icons.contains("baseline_currency_bitcoin_24"));
    java.nio.file.Path res = UpstreamPromosGuardTest.TGX.resolve("../../../../res/drawable");
    assertTrue("res/drawable found", Files.isDirectory(res));
    assertFalse("the crown drawable is gone", Files.exists(res.resolve("baseline_crown_24.xml")));
    assertFalse("the Bitcoin drawable is gone", Files.exists(res.resolve("baseline_currency_bitcoin_24.xml")));
  }
}
