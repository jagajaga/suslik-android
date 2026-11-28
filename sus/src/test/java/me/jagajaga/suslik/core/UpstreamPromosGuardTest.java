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
 * No Telegram X promo sheet on a first open ("Folders are here!" covered Settings, 2026-11-28). Read from the sources
 * (run from sus/, as CI does): {@link UpstreamPromos#SHOWN} is off, and Telegram X reaches its promos only through the
 * two places that read it.
 *
 * <ul>
 * <li>MainController.showSuggestions returns on the switch before it offers anything, and every show…Suggestion() of
 *     the chat list is called from there only (a new one called elsewhere would show past the switch);</li>
 * <li>the folders sheet (ChatFoldersFeatureController) is opened by MainController alone;</li>
 * <li>Settings' feature notices (what hasPendingFeatureAddedNotification reads) come from the two getters, which
 *     return none on the switch; nothing outside Settings reads the stored notices.</li>
 * </ul>
 */
public class UpstreamPromosGuardTest {
  static final Path TGX = Paths.get("../app/src/main/java/org/thunderdog/challegram");
  static final Path MAIN = TGX.resolve("ui/MainController.java");
  static final Path SETTINGS = TGX.resolve("unsorted/Settings.java");
  static final String GATE = "if (!me.jagajaga.suslik.core.UpstreamPromos.SHOWN) return";

  static String code (Path p) {
    try {
      String s = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
      return s.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
    } catch (IOException e) {
      throw new AssertionError("cannot read " + p.toAbsolutePath(), e);
    }
  }

  /** The body of the method declared by [signature] (its braces matched), or a failure naming it. */
  static String body (String code, String signature) {
    int at = code.indexOf(signature);
    assertTrue("no " + signature, at >= 0);
    int open = code.indexOf('{', at), depth = 0;
    for (int i = open; i < code.length(); i++) {
      char c = code.charAt(i);
      if (c == '{') depth++;
      else if (c == '}' && --depth == 0) return code.substring(open + 1, i);
    }
    throw new AssertionError("unbalanced " + signature);
  }

  static String firstStatementAfterChecks (String body) {
    return body.replaceFirst("(?s)^\\s*if \\(!UI\\.inUiThread\\(\\)\\)\\s*throw new IllegalStateException\\(\\);", "").trim();
  }

  @Test
  public void theSwitchIsOff () {
    assertFalse("Telegram X's promos are off in Suslik", UpstreamPromos.SHOWN);
  }

  @Test
  public void theChatListOffersNothingPastTheSwitch () {
    String main = code(MAIN);
    String suggestions = body(main, "private void showSuggestions ()");
    assertTrue("showSuggestions must return on UpstreamPromos.SHOWN before it offers anything:\n" + suggestions,
      firstStatementAfterChecks(suggestions).startsWith(GATE));
    // Every promo the chat list can offer is a show…Suggestion() method; each is called from showSuggestions only.
    Matcher m = Pattern.compile("\\b(show\\w*Suggestion)\\s*\\(\\s*\\)").matcher(main);
    List<String> promos = new ArrayList<>();
    while (m.find()) if (!promos.contains(m.group(1))) promos.add(m.group(1));
    assertTrue("the chat list's promos were not found: " + promos, promos.size() >= 3);
    String outside = main.replace(suggestions, "");
    for (String p : promos) {
      int calls = 0;
      Matcher c = Pattern.compile("(?<!boolean |void )\\b" + p + "\\s*\\(\\s*\\)").matcher(outside);
      while (c.find()) calls++;
      assertEquals(p + "() is called outside showSuggestions, past the switch", 0, calls);
    }
  }

  @Test
  public void onlyTheChatListOpensTheFoldersSheet () throws IOException {
    List<String> openers;
    try (Stream<Path> s = Files.walk(TGX.getParent().getParent().getParent())) {
      openers = s.filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".kt"))
        .filter(p -> code(p).contains("new ChatFoldersFeatureController("))
        .map(p -> p.getFileName().toString()).collect(Collectors.toList());
    }
    assertEquals("the folders sheet opens past the switch", List.of("MainController.java"), openers);
  }

  @Test
  public void featureNoticesAreNoneOnTheSwitch () throws IOException {
    String settings = code(SETTINGS);
    for (String getter : new String[] {"public long getAddedFeaturesNotifications ()", "public long getRemovedFeaturesNotifications ()"}) {
      assertTrue(getter + " must return none on UpstreamPromos.SHOWN first", body(settings, getter).trim().startsWith(GATE));
    }
    assertTrue("hasPendingFeatureAddedNotification must read the gated getter",
      body(settings, "public boolean hasPendingFeatureAddedNotification (").contains("getAddedFeaturesNotifications()"));
    List<String> readers;
    try (Stream<Path> s = Files.walk(TGX.getParent().getParent().getParent())) {
      readers = s.filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".kt"))
        .filter(p -> !p.equals(SETTINGS))
        .filter(p -> code(p).matches("(?s).*\\b(KEY_FEATURES_ADDED_NOTIFICATIONS|KEY_FEATURES_REMOVED_NOTIFICATIONS|_addedFeaturesNotifications|_removedFeaturesNotifications)\\b.*"))
        .map(p -> p.getFileName().toString()).collect(Collectors.toList());
    }
    assertEquals("feature notices read past the getters", List.of(), readers);
  }
}
