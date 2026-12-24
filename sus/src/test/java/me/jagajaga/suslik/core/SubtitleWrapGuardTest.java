package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A row's grey line wraps, it is never cut with "…": Telegram X's SettingView wraps the subtitle of every info row
 * (TYPE_INFO, TYPE_INFO_COMPACT, TYPE_INFO_SUPERCOMPACT, what Suslik's valued rows are) and grows by its extra lines,
 * and Suslik's list pages (Settings, Memory, Connections, Secrets, Data health) never ellipsize a row's text themselves.
 * Two rows are cut on purpose ([onlyTheCardsRowsAreCut]). Read from the sources (run from sus/).
 */
public class SubtitleWrapGuardTest {
  private static final Path APP = Paths.get("../app/src/main/java");
  private static final Path SETTING_VIEW = APP.resolve("org/thunderdog/challegram/component/base/SettingView.java");
  private static final String[] PAGES = {
    "me/jagajaga/suslik/settings", "me/jagajaga/suslik/memory", "me/jagajaga/suslik/connect", "me/jagajaga/suslik/secure",
    "me/jagajaga/suslik/graphs/SusDataHealth.kt",
  };

  @Test public void infoRowSubtitlesWrap () throws IOException {
    String src = new String(Files.readAllBytes(SETTING_VIEW), StandardCharsets.UTF_8);
    String wraps = src.substring(src.indexOf("private boolean wrapsSubtitle ()"));
    wraps = wraps.substring(0, wraps.indexOf('}'));
    for (String type : new String[] {"TYPE_INFO ", "TYPE_INFO_COMPACT", "TYPE_INFO_SUPERCOMPACT"}) {
      assertTrue("SettingView.wrapsSubtitle() must cover " + type.trim() + ": " + wraps, wraps.contains(type.trim() + " ") || wraps.contains(type.trim() + ";"));
    }
    String name = src.substring(src.indexOf("private void setDisplayItemName ("));
    name = name.substring(0, name.indexOf("} else {"));
    assertTrue("a wrapping subtitle is built as wrapping text: " + name, name.contains("wrapsSubtitle()") && name.contains(".singleLine(false)"));
    String measure = src.substring(src.indexOf("private boolean wrapsName ()"));
    measure = measure.substring(0, measure.indexOf('}'));
    assertTrue("a wrapping subtitle grows its row (wrapsName): " + measure, measure.contains("wrapsSubtitle()"));
  }

  @Test public void listPagesNeverEllipsizeARow () throws IOException {
    List<String> found = new ArrayList<>();
    for (String page : PAGES) {
      Path root = APP.resolve(page);
      List<Path> files;
      try (Stream<Path> s = Files.isDirectory(root) ? Files.walk(root) : Stream.of(root)) {
        files = s.filter(p -> p.toString().endsWith(".kt") || p.toString().endsWith(".java")).collect(Collectors.toList());
      }
      for (Path p : files) {
        String code = new String(Files.readAllBytes(p), StandardCharsets.UTF_8).replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)^[ \\t]*//.*$", "");
        if (code.matches("(?s).*(TruncateAt|isSingleLine = true|setSingleLine\\(|maxLines = 1|setMaxLines\\(1\\)).*")) found.add(APP.relativize(p).toString());
      }
    }
    assertTrue("a list page cuts a row's text with \"…\" (let the row wrap): " + found, found.isEmpty());
  }

  /**
   * The two rows that may end in "…" (the owner's design): the Memory page's list of subjects and a card's text in a
   * subject's list. A tap on either opens the whole of it; any other row says everything itself.
   */
  // feature: memory.cards
  @Test public void onlyTheCardsRowsAreCut () throws IOException {
    List<String> cut = new ArrayList<>();
    try (Stream<Path> s = Files.walk(APP.resolve("me/jagajaga/suslik"))) {
      for (Path p : s.filter(f -> f.toString().endsWith(".kt")).sorted().collect(Collectors.toList())) {
        String code = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
        for (int at = code.indexOf("cut = "); at >= 0; at = code.indexOf("cut = ", at + 1)) if (Character.isDigit(code.charAt(at + 6)) && code.lastIndexOf("SusMemoryRows.Info(", at) > code.lastIndexOf('\n', at)) cut.add(p.getFileName().toString());
      }
    }
    assertEquals(java.util.Arrays.asList("SusMemoryCardsController.kt", "SusMemoryController.kt"), cut);
  }
}
