/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.drinkless.tdlib.TdApi;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The screen that opens after a crash (SettingsBugController with a Crash) has Suslik's text and keeps every action.
 * Read from the sources (run from sus/, as CI does):
 *
 * <ul>
 * <li>its changed text is exactly {@link #CHANGED}, and the text that stays is exactly {@link #KEPT};</li>
 * <li>no changed text can come from Telegram X's translations: not from the ones the release build fetches
 *     (builtin-strings.txt), from another language's resources, or from a language pack. A text that stays keeps its
 *     translations;</li>
 * <li>each row shows when it did and does what it did. Erasing still asks twice, and nothing else there erases.</li>
 * <li>the page itself shows no raw engine line and no log tool: they are under one collapsed "Details for support" row,
 *     in plain words, and open the same pages as before.</li>
 * </ul>
 */
public class RecoveryScreenGuardTest {
  static final Path RES = Paths.get("../app/src/main/res");
  static final Path BUILTIN = Paths.get("../app/src/main/other/builtin-strings.txt");
  static final Path FETCH = Paths.get("../buildSrc/src/main/kotlin/tgx/gradle/task/FetchLocalizedStringsTask.kt");
  static final Path SCREEN = UpstreamPromosGuardTest.TGX.resolve("ui/SettingsBugController.java");
  static final Path TDLIB_UI = UpstreamPromosGuardTest.TGX.resolve("telegram/TdlibUi.java");
  static final Path MAIN = UpstreamPromosGuardTest.TGX.resolve("MainActivity.java");

  /** Changed: English in every language. */
  static final Map<String, String> CHANGED = new TreeMap<>();
  static {
    CHANGED.put("LaunchTitle", "Suslik had a problem");
    CHANGED.put("LaunchAppGuideDatabaseBroken", "The last error said that there was a problem with Suslik\\'s database.\\n\\nPress **Launch App** to try again. If Suslik keeps closing:\\n\\n• Check you have enough free space: **%1$s**.\\n• Check for other storage problems, such as an SD card that was removed or isn\\'t recognized.\\n• Restart your device.");
    CHANGED.put("LaunchAppGuideExternalError", "The last error may have come from your device or its storage.\\n\\nPress **Launch App** to try again. If Suslik keeps closing:\\n\\n• Check you have enough free space: **%1$s**.\\n• Check for other storage problems, such as an SD card that was removed or isn\\'t recognized.\\n• Restart your device.");
    CHANGED.put("LaunchSubtitleTdlibIssue", "Internal error");
    CHANGED.put("LaunchAppGuideTdlibIssue", "Suslik closed because of an internal error.\\n\\nPress **Launch App** to try again. If Suslik keeps closing:\\n\\n• [Verify](%2$s) you have the latest Suslik version installed.\\n• Restart your device.");
    CHANGED.put("LaunchAppGuideFatalError", "Suslik closed unexpectedly.\\n\\nPress **Launch App** to try again.");
    CHANGED.put("LaunchSupportDetails", "Details for support");
    CHANGED.put("LaunchSupportDetailsShow", "Logs for Suslik\\'s support. Tap to show");
    CHANGED.put("LaunchSupportDetailsHide", "Tap to hide");
    CHANGED.put("LaunchSupportEngineLog", "Chat engine log");
    CHANGED.put("LaunchSupportAppLog", "App log");
    CHANGED.put("LaunchSupportDeveloperTools", "Developer tools");
  }

  /** Unchanged. */
  static final Map<String, String> KEPT = new TreeMap<>();
  static {
    KEPT.put("LaunchApp", "Launch App");
    KEPT.put("LaunchAppCheckUpdate", "Check for Updates");
    KEPT.put("LaunchAppShareError", "Share error details");
    KEPT.put("LaunchAppViewError", "View error details");
    KEPT.put("LaunchAppEraseDatabase", "Erase Database &amp; Launch App");
    KEPT.put("LaunchAppUserSubtitle", "offline");
    KEPT.put("LaunchSubtitleDiskFull", "Disk storage is full");
    KEPT.put("LaunchAppGuideDiskFull", "Suslik has previously failed to launch because the device storage was full.\\n\\nMake sure there\\'s enough storage space available and press **Launch App** to try again.\\n\\nCurrently available: %1$s");
    KEPT.put("LaunchSubtitleDatabaseBroken", "Corrupted database");
    KEPT.put("LaunchSubtitleExternalError", "External error");
    KEPT.put("LaunchSubtitleFatalError", "Unexpected error");
  }

  /** The unchanged texts whose translations the release build fetches. */
  static final List<String> TRANSLATED = List.of("LaunchApp", "LaunchAppShareError", "LaunchAppViewError", "LaunchSubtitleDiskFull",
    "LaunchAppGuideDiskFull", "LaunchSubtitleDatabaseBroken", "LaunchSubtitleExternalError");

  /** What the screen's code must hold, with every run of white space as one space. */
  static final String[] ROWS = {
    "items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_launchApp, R.drawable.baseline_warning_24, R.string.LaunchApp).setTextColorId(ColorId.textNeutral)); if (!(BuildConfig.DEBUG || BuildConfig.EXPERIMENTAL)) { items.add(new ListItem(ListItem.TYPE_SEPARATOR_FULL)); items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_update, R.drawable.baseline_system_update_24, R.string.LaunchAppCheckUpdate)); } items.add(new ListItem(ListItem.TYPE_SEPARATOR_FULL)); if (crash.getType() == Crash.Type.DISK_FULL) {",
    "if (crash.getType() == Crash.Type.DISK_FULL) { items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_showError, R.drawable.baseline_info_24, R.string.LaunchAppViewError)); } else { items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_shareError, R.drawable.baseline_share_24, R.string.LaunchAppShareError)); }",
    "case Crash.Type.TDLIB_INITIALIZATION_FAILURE: case Crash.Type.TDLIB_DATABASE_BROKEN: case Crash.Type.TDLIB: { items.add(new ListItem(ListItem.TYPE_SEPARATOR_FULL)); items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_eraseDatabase, R.drawable.baseline_delete_forever_24, R.string.LaunchAppEraseDatabase).setTextColorId(ColorId.textNegative)); break; } } items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM)); items.add(new ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, getCrashGuide(), false));",
    // the log tools: one collapsed row, opened in place
    "items.add(new ListItem(ListItem.TYPE_SHADOW_TOP)); items.add(new ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_supportDetails, R.drawable.baseline_help_outline_24, R.string.LaunchSupportDetails)); items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM)); } if (!isMainCrash) switch (section) {",
    "private boolean supportDetailsOpen; private void toggleSupportDetails () { int i = adapter.indexOfViewById(R.id.btn_supportDetails); if (i == -1) return; supportDetailsOpen = !supportDetailsOpen; if (supportDetailsOpen) { List<ListItem> rows = Arrays.asList( new ListItem(ListItem.TYPE_SEPARATOR_FULL), new ListItem(ListItem.TYPE_SETTING, R.id.btn_tdlib, R.drawable.baseline_storage_24, R.string.LaunchSupportEngineLog), new ListItem(ListItem.TYPE_SEPARATOR_FULL), new ListItem(ListItem.TYPE_SETTING, R.id.btn_appLogs, R.drawable.baseline_description_24, R.string.LaunchSupportAppLog), new ListItem(ListItem.TYPE_SEPARATOR_FULL), new ListItem(ListItem.TYPE_SETTING, R.id.btn_testingUtils, R.drawable.baseline_build_24, R.string.LaunchSupportDeveloperTools) ); adapter.getItems().addAll(i + 1, rows); adapter.notifyItemRangeInserted(i + 1, rows.size()); } else { adapter.getItems().subList(i + 1, i + 7).clear(); adapter.notifyItemRangeRemoved(i + 1, 6); } adapter.updateValuedSettingById(R.id.btn_supportDetails); }",
    "if (itemId == R.id.btn_supportDetails) { view.setData(Lang.getString(supportDetailsOpen ? R.string.LaunchSupportDetailsHide : R.string.LaunchSupportDetailsShow)); }",
    "return isMainCrash ? BackHeaderButton.TYPE_CLOSE : super.getBackButton();"
  };

  static final String[] ACTIONS = {
    "if (viewId == R.id.btn_launchApp) { ((MainActivity) context).proceedFromRecovery(); } else if (viewId == R.id.btn_supportDetails) { toggleSupportDetails(); } else if",
    "(viewId == R.id.btn_update) { Intents.openSelfGooglePlay(); } else if",
    "(viewId == R.id.btn_shareError) { Intents.shareText(U.getUsefulMetadata(null) + \"\\n\" + crash.message); } else if",
    "(viewId == R.id.btn_showError) { TextController c = new TextController(context, tdlib); c.setArguments(TextController.Arguments.fromRawText(getCrashName(), crash.message, \"text/plain\")); navigateTo(c); } else if",
    "(viewId == R.id.btn_tdlib) { openTdlibLogs(testerLevel, crash); } else if",
    "(viewId == R.id.btn_appLogs) { SettingsBugController c = new SettingsBugController(context, tdlib); c.setArguments(new Args(Section.MAIN, crash).setTesterLevel(testerLevel)); navigateTo(c); } else if",
    "c.setArguments(new Args(Section.UTILITIES, crash).setTesterLevel(testerLevel)); navigateTo(c); } }; if (crash != null) { callback.runWithBool(true); } else {",
    // Erasing, for the crash's account (its two questions are in TdlibUi) and for the accounts he picks
    "(viewId == R.id.btn_eraseDatabase) { if (isErasingData) return; if (crash.accountId != TdlibAccount.NO_ID) { tdlib.context().tdlib(crash.accountId).ui().eraseLocalData(this, false, new TdlibUi.EraseCallback() {",
    "public void onEraseDataCompleted () { isErasingData = false; ((MainActivity) context).proceedFromRecovery(); }",
    "((MainActivity) context()).batchPerformFor(Lang.getMarkdownString(this, R.string.EraseDatabaseWarn), Lang.getString(R.string.EraseConfirm), accounts -> { showWarning(Lang.getMarkdownString(this, R.string.EraseDatabaseWarn2), success -> { if (success && !isDestroyed() && isFocused() && navigationController() != null) {",
    "if (!error.get()) { ((MainActivity) context).proceedFromRecovery(); UI.showToast(R.string.EraseDatabaseDone, Toast.LENGTH_SHORT); } else { UI.showToast(R.string.EraseDatabaseError, Toast.LENGTH_SHORT); }"
  };

  static final String ASKS_TWICE = "context.showWarning(hint != null ? TextUtils.concat(info, \"\\n\\n\", hint) : info, success -> { if (success) { context.showWarning(Lang.getMarkdownString(context, R.string.EraseDatabaseWarn2), success2 -> { if (success2 && !context.isDestroyed() && context.isFocused() && context.navigationController() != null) {";

  static String read (Path p) {
    try {
      return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new AssertionError("cannot read " + p.toAbsolutePath(), e);
    }
  }

  static String flat (String code) {
    return code.replaceAll("\\s+", " ");
  }

  static int count (String text, String part) {
    int n = 0;
    for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + part.length())) n++;
    return n;
  }

  /** Every Launch… string in [xml], as it is written there. */
  static Map<String, String> strings (String xml) {
    Map<String, String> out = new TreeMap<>();
    Matcher m = Pattern.compile("(?s)<string name=\"(Launch\\w*)\"[^>]*>(.*?)</string>").matcher(xml);
    while (m.find()) assertEquals(m.group(1) + " is there twice", null, out.put(m.group(1), m.group(2)));
    return out;
  }

  static List<String> actionProblems (String screen, String tdlibUi) {
    List<String> out = new ArrayList<>();
    for (String row : ROWS) if (!screen.contains(row)) out.add("a row changed: " + row);
    for (String action : ACTIONS) if (!screen.contains(action)) out.add("an action changed: " + action);
    if (!tdlibUi.contains(ASKS_TWICE)) out.add("erasing one account does not ask twice");
    if (count(screen, "R.id.btn_eraseDatabase, R.drawable") != 1) out.add("not one erase row");
    if (count(screen, ".eraseLocalData(") != 1) out.add("not one eraseLocalData");
    if (count(screen, ".eraseTdlibDatabase(") != 2) out.add("not two eraseTdlibDatabase");
    if (count(screen, "Intents.shareText(") != 1) out.add("not one shareText");
    return out;
  }

  @Test
  public void itsTextIsSusliks () {
    Map<String, String> found = strings(read(RES.resolve("values/strings.xml")));
    for (Map.Entry<String, String> e : CHANGED.entrySet()) assertEquals(e.getKey(), e.getValue(), found.get(e.getKey()));
    for (Map.Entry<String, String> e : KEPT.entrySet()) assertEquals(e.getKey(), e.getValue(), found.get(e.getKey()));
  }

  /** The startup error's name has no version any more (Share error details has it), and its guide keeps the Verify link. */
  @Test
  public void theStartupErrorKeepsItsLinkAndTheSharedVersion () {
    String screen = flat(UpstreamPromosGuardTest.code(SCREEN));
    assertTrue("LaunchSubtitleTdlibIssue has no argument", screen.contains("case Crash.Type.TDLIB: case Crash.Type.TDLIB_INITIALIZATION_FAILURE: return Lang.getString(R.string.LaunchSubtitleTdlibIssue);"));
    assertTrue("its guide", screen.contains("case Crash.Type.TDLIB: case Crash.Type.TDLIB_INITIALIZATION_FAILURE: resId = R.string.LaunchAppGuideTdlibIssue; break;"));
    assertTrue("Verify opens the same address", screen.contains("return Lang.getMarkdownStringSecure(this, resId, getDiskAvailableInfo(), AppUpdater.getDownloadUrl(null).url);"));
    assertTrue("what is shared has the version", flat(UpstreamPromosGuardTest.code(UpstreamPromosGuardTest.TGX.resolve("U.java")))
      .contains("\"TDLib: \" + Td.tdlibVersion() + \" (tdlib/td@\" + Td.tdlibCommitHash() + \")\\n\""));
  }

  /** The only link in any of its text is Verify. */
  @Test
  public void itsOnlyLinkIsVerify () {
    for (Map.Entry<String, String> e : strings(read(RES.resolve("values/strings.xml"))).entrySet()) {
      String text = e.getKey().equals("LaunchAppGuideTdlibIssue") ? e.getValue().replace("[Verify](%2$s)", "") : e.getValue();
      assertFalse(e.getKey() + " has another link or address: " + text, text.contains("](") || text.contains("://") || text.contains("t.me") || text.contains("@"));
    }
  }

  @Test
  public void noChangedTextIsTranslated () throws IOException {
    List<String> fetched = new ArrayList<>();
    for (String line : read(BUILTIN).split("\n")) fetched.add(line.trim());
    for (String key : CHANGED.keySet()) assertFalse("the release build fetches Telegram X's translations of " + key, fetched.contains(key));
    for (String key : TRANSLATED) assertTrue("unchanged, so it keeps its translations: " + key, fetched.contains(key));
    // The build keeps only the listed keys of what it fetches.
    String task = flat(read(FETCH));
    assertTrue("the build fetches only the listed keys", task.contains("val requiredKeys = arrayOf( rtlKey, nameKey, *builtInStrings )")
      && task.contains("if (!requiredKeys.contains(name)) continue"));
    // No other resource of the app has them, in any language.
    try (Stream<Path> s = Files.walk(RES.getParent().getParent())) {
      for (Path p : s.filter(x -> x.toString().endsWith(".xml") && x.toString().replace('\\', '/').contains("/res/values")).collect(Collectors.toList())) {
        if (p.endsWith(Paths.get("res/values/strings.xml"))) continue;
        for (String key : CHANGED.keySet()) assertFalse(p + " has " + key, read(p).contains("name=\"" + key + "\""));
      }
    }
  }

  /** Language packs: Lang asks for each string first, and the engine has none, so the app's own text is shown. */
  @Test
  public void noLanguagePackHasText () {
    for (String key : CHANGED.keySet()) {
      TdApi.Object answer = SyncFunctions.execute(new TdApi.GetLanguagePackString("", "android_x", "de", key));
      assertTrue(key + ": " + answer, answer instanceof TdApi.Error && ((TdApi.Error) answer).code == 404);
    }
  }

  @Test
  public void everyActionStays () {
    assertEquals(new ArrayList<String>(), actionProblems(flat(UpstreamPromosGuardTest.code(SCREEN)), flat(UpstreamPromosGuardTest.code(TDLIB_UI))));
    String main = flat(UpstreamPromosGuardTest.code(MAIN));
    assertTrue("a stored crash opens the screen", main.contains("Crash crash = TdlibManager.instance().getRecoveryCrashInfo(); if (crash != null) { SettingsBugController c = new SettingsBugController(this, tdlib); c.setArguments(new SettingsBugController.Args(crash)); navigation.initController(c);"));
    assertTrue("Launch App leaves it", main.contains("public void proceedFromRecovery () { if (TdlibManager.instance().exitRecoveryMode()) { navigation.reuse(); initController(account.tdlib(), account.tdlib().authorizationStatus()); } }"));
  }

  /** The guard of the actions can fail: each of these breaks one thing, in memory only. */
  @Test
  public void theActionGuardCatchesEachBreak () {
    String screen = flat(UpstreamPromosGuardTest.code(SCREEN)), tdlibUi = flat(UpstreamPromosGuardTest.code(TDLIB_UI));
    assertEquals(new ArrayList<String>(), actionProblems(screen, tdlibUi));
    String[][] breaks = {
      {"R.id.btn_launchApp, R.drawable.baseline_warning_24", "R.id.btn_update, R.drawable.baseline_warning_24"},
      {"if (!(BuildConfig.DEBUG || BuildConfig.EXPERIMENTAL)) { items.add", "if (false) { items.add"},
      {"if (crash.getType() == Crash.Type.DISK_FULL) { items.add", "if (false) { items.add"},
      {"case Crash.Type.TDLIB_INITIALIZATION_FAILURE: case Crash.Type.TDLIB_DATABASE_BROKEN: case Crash.Type.TDLIB: { items", "case Crash.Type.TDLIB: { items"},
      {"new ListItem(ListItem.TYPE_SETTING, R.id.btn_tdlib, R.drawable.baseline_storage_24, R.string.LaunchSupportEngineLog), ", ""},
      {"R.id.btn_appLogs, R.drawable.baseline_description_24, R.string.LaunchSupportAppLog", "R.id.btn_appLogs, 0, R.string.AppLogs"},
      {"R.id.btn_testingUtils, R.drawable.baseline_build_24, R.string.LaunchSupportDeveloperTools", "R.id.btn_testingUtils, 0, R.string.TestMode"},
      {"R.id.btn_supportDetails, R.drawable.baseline_help_outline_24, R.string.LaunchSupportDetails)); items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM));", "R.id.btn_supportDetails, R.drawable.baseline_help_outline_24, R.string.LaunchSupportDetails));"},
      {"} else if (viewId == R.id.btn_supportDetails) { toggleSupportDetails(); }", "}"},
      {"supportDetailsOpen = !supportDetailsOpen;", ""},
      {"return isMainCrash ? BackHeaderButton.TYPE_CLOSE", "return isMainCrash ? BackHeaderButton.TYPE_BACK"},
      {"{ ((MainActivity) context).proceedFromRecovery(); } else if", "{ } else if"},
      {"Intents.openSelfGooglePlay();", ""},
      {"Intents.shareText(U.getUsefulMetadata(null) + \"\\n\" + crash.message);", "Intents.shareText(crash.message);"},
      {"fromRawText(getCrashName(), crash.message, \"text/plain\")", "fromRawText(getCrashName(), \"\", \"text/plain\")"},
      {"openTdlibLogs(testerLevel, crash);", ""},
      {"new Args(Section.MAIN, crash)", "new Args(Section.PUSH, crash)"},
      {"new Args(Section.UTILITIES, crash)", "new Args(Section.MAIN, crash)"},
      {"{ if (isErasingData) return; if (crash.accountId", "{ if (crash.accountId"},
      {"public void onEraseDataCompleted () { isErasingData = false; ((MainActivity) context).proceedFromRecovery(); }", "public void onEraseDataCompleted () { }"},
      {"showWarning(Lang.getMarkdownString(this, R.string.EraseDatabaseWarn2), success -> { if (success && ", "showWarning(Lang.getMarkdownString(this, R.string.EraseDatabaseWarn2), success -> { if ("},
      {"if (!error.get()) { ((MainActivity) context).proceedFromRecovery();", "{ ((MainActivity) context).proceedFromRecovery();"},
      {"Intents.openSelfGooglePlay(); }", "Intents.openSelfGooglePlay(); } else if (viewId == R.id.btn_help) { tdlib.eraseTdlibDatabase(null); }"},
      {"Intents.openSelfGooglePlay(); }", "Intents.openSelfGooglePlay(); } else if (viewId == R.id.btn_help) { Intents.shareText(crash.message); }"}
    };
    for (String[] b : breaks) {
      String broken = screen.replace(b[0], b[1]);
      assertFalse("this break changes nothing: " + b[0], broken.equals(screen));
      assertFalse("not caught: " + b[0] + " -> " + b[1], actionProblems(broken, tdlibUi).isEmpty());
    }
    String once = tdlibUi.replace("success2 -> { if (success2 && ", "success2 -> { if (");
    assertFalse("this break changes nothing", once.equals(tdlibUi));
    assertFalse("not caught: the second question is ignored", actionProblems(screen, once).isEmpty());
  }

  /** The crash page's own rows, from the account card to the "Details for support" row. */
  static String mainPage (String screen) {
    int from = screen.indexOf("ArrayList<ListItem> items = new ArrayList<>(); if (isMainCrash) {");
    int to = screen.indexOf("if (!isMainCrash) switch (section) {");
    assertTrue("the crash page's rows are not where they were", from >= 0 && to > from);
    return screen.substring(from, to);
  }

  /** What the crash page itself must never show: a raw engine line, an engine name or a log tool. */
  static final String[] NOT_ON_THE_PAGE = {
    "crash.message", "R.string.TdlibLogs", "R.string.AppLogs", "R.string.TestMode", "R.string.Debug", "getLogFile(",
    "R.id.btn_tdlib", "R.id.btn_appLogs", "R.id.btn_testingUtils", "btn_tdlib_", "\"TDLib", "getTdlibVersionSignature("
  };

  static List<String> pageProblems (String screen) {
    List<String> out = new ArrayList<>();
    String page = mainPage(screen);
    for (String s : NOT_ON_THE_PAGE) if (page.contains(s)) out.add("the crash page shows " + s);
    if (count(page, "R.id.btn_supportDetails") != 1) out.add("not one Details for support row");
    // collapsed until tapped: the flag starts false and only the toggle sets it
    if (!screen.contains("private boolean supportDetailsOpen;")) out.add("Details for support does not start collapsed");
    if (count(screen, "supportDetailsOpen = ") != 1) out.add("something else opens Details for support");
    if (count(screen, "toggleSupportDetails()") != 1) out.add("not one way to open Details for support");
    return out;
  }

  @Test
  public void thePageShowsNoEngineLineOrLogTool () {
    assertEquals(new ArrayList<String>(), pageProblems(flat(UpstreamPromosGuardTest.code(SCREEN))));
  }

  /** Its words are plain: no engine name, log level or file name in any of the screen's own strings. */
  @Test
  public void itsWordsArePlain () {
    for (Map.Entry<String, String> e : strings(read(RES.resolve("values/strings.xml"))).entrySet()) {
      for (String w : new String[] {"TDLib", "Telegram", "Verbosity", "ASSERT", "tdlib_log", "Testing Utilities"}) {
        assertFalse(e.getKey() + " says " + w, e.getValue().contains(w));
      }
    }
  }

  /** The page guard can fail: each break puts back one thing the page must not show, in memory only. */
  @Test
  public void thePageGuardCatchesEachBreak () {
    String screen = flat(UpstreamPromosGuardTest.code(SCREEN));
    assertEquals(new ArrayList<String>(), pageProblems(screen));
    String guide = "items.add(new ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, getCrashGuide(), false));";
    String[][] breaks = {
      {guide, "items.add(new ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, crash.message, false)); " + guide},
      {guide, guide + " items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_tdlib, 0, R.string.TdlibLogs, false));"},
      {guide, guide + " items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_appLogs, 0, R.string.AppLogs, false));"},
      {guide, guide + " items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_testingUtils, 0, R.string.TestMode, false));"},
      {guide, guide + " items.add(new ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_tdlib_logSize, 0, R.string.DebugLogSize, false));"},
      {"private boolean supportDetailsOpen;", "private boolean supportDetailsOpen = true;"},
      {"if (!isMainCrash) switch (section) {", "switch (section) {"},
      {"R.id.btn_supportDetails, R.drawable.baseline_help_outline_24", "R.id.btn_launchApp, R.drawable.baseline_help_outline_24"}
    };
    for (String[] b : breaks) {
      String broken = screen.replace(b[0], b[1]);
      assertFalse("this break changes nothing: " + b[0], broken.equals(screen));
      boolean caught;
      try {
        caught = !pageProblems(broken).isEmpty();
      } catch (AssertionError e) {
        caught = true;
      }
      assertTrue("not caught: " + b[0] + " -> " + b[1], caught);
    }
  }
}
