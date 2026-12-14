package me.jagajaga.suslik.core;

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
 * One freshness indicator in the app (the offline-first contract: "every screen that shows cached data uses this one
 * component"): the words "Updating…", "Offline · updated…", "Couldn't update", "hasn't been saved", "didn't answer in"
 * live in sus Freshness and are shown only by app cache/SusSync; no screen words them itself or builds a second
 * capsule. Read from the sources (run from sus/, as CI does).
 */
public class SusSyncGuardTest {
  private static final Path APP = Paths.get("../app/src/main/java");

  /** The indicator's words, English and Russian, as a screen would write them in a string literal. */
  private static final String[] WORDS = {
    "\"Updating…\"", "\"Updating...\"", "\"Couldn't update", "Couldn\\'t update", "\"Offline ·", "Offline · updated", "hasn't been saved",
    "didn't answer in", "\"Обновление…\"", "\"Не удалось обновить\"", "\"Не удалось обновить ·", "\"Нет сети ·", "\"Нет связи ·", "Нет связи · обновлено", "обновлено только что",
    "ещё не сохранена",
  };

  /** Who may hold a SusSync: the list base every section extends, the two pager pages, the chat list's. */
  private static final String[] HOLDERS = {
    "me/jagajaga/suslik/settings/SusList.kt", "me/jagajaga/suslik/meetings/SusRecordingController.kt",
    "me/jagajaga/suslik/people/SusPersonController.kt", "me/jagajaga/suslik/cache/",
  };

  private static List<Path> sources () throws IOException {
    assertTrue("run from sus/: " + APP.toAbsolutePath(), Files.isDirectory(APP));
    try (Stream<Path> s = Files.walk(APP)) {
      return s.filter(p -> p.toString().endsWith(".kt") || p.toString().endsWith(".java")).sorted().collect(Collectors.toList());
    }
  }

  private static String rel (Path p) {
    return APP.relativize(p).toString().replace('\\', '/');
  }

  /** The code without its comments (the KDoc may name the indicator's words). */
  private static String read (Path p) throws IOException {
    String src = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    return src.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)^\\s*//.*$", "").replaceAll("\\s//\\s.*", "");
  }

  @Test public void onlyTheIndicatorSaysHowFreshAScreenIs () throws IOException {
    List<String> own = new ArrayList<>();
    for (Path p : sources()) {
      String r = rel(p);
      if (r.startsWith("me/jagajaga/suslik/cache/")) continue;
      String src = read(p);
      for (String w : WORDS) if (src.contains(w)) own.add(r + ": " + w);
    }
    assertTrue("a screen words the freshness indicator itself (use cache/SusSync, words in sus Freshness): " + own, own.isEmpty());
  }

  @Test public void noScreenBuildsASecondIndicator () throws IOException {
    List<String> own = new ArrayList<>();
    for (Path p : sources()) {
      String r = rel(p);
      boolean holder = false;
      for (String h : HOLDERS) holder |= r.startsWith(h);
      if (holder) continue;
      String src = read(p);
      if (src.contains("SusSync(")) own.add(r);
    }
    assertTrue("a screen makes its own SusSync (a SusList page has `sync`; ask before adding a holder): " + own, own.isEmpty());
  }

  @Test public void theWordsAreFreshnesss () throws IOException {
    String sync = read(APP.resolve("me/jagajaga/suslik/cache/SusSync.kt"));
    for (String w : WORDS) assertTrue("SusSync words it itself: " + w, !sync.contains(w));
    assertTrue(sync.contains("Freshness.offline(") && sync.contains("Freshness.updating(") && sync.contains("Freshness.couldNotUpdate("));
    // Retry in the phone's language each time the capsule shows, not only the language it was built in
    assertTrue(sync.substring(sync.indexOf("private fun show()")).contains("action.text = Freshness.retry()"));
  }
}
