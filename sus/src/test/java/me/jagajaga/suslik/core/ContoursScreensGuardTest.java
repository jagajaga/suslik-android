package me.jagajaga.suslik.core;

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
 * Memory ▸ Contours is a thin client (circles §15.2): every word on its screens is the server's (a title, a line, a
 * label, a key of `words`), so no screen holds a sentence or a label of its own; its rows are the Memory page's
 * (SusMemoryRows and SusList's cards), so none paints its own colours or text views; and a queued change goes out with
 * the Idempotency-Key it was kept with, the same on every try. Read from the sources (run from sus/).
 */
// feature: contours.review, contours.edit, contours.floors, contours.quote, statements.edit
public class ContoursScreensGuardTest {
  private static final Path MEMORY = Paths.get("../app/src/main/java/me/jagajaga/suslik/memory");

  static List<Path> screens () throws IOException {
    assertTrue("run from sus/: " + MEMORY.toAbsolutePath(), Files.isDirectory(MEMORY));
    try (Stream<Path> s = Files.list(MEMORY)) {
      return s.filter(p -> {
        String n = p.getFileName().toString();
        return n.startsWith("SusContour") || n.equals("SusStatementsController.kt");
      }).sorted().collect(Collectors.toList());
    }
  }

  /** A string literal a screen would show: prose, outside a log line. */
  static List<String> ownWords (String path, String code) {
    List<String> out = new ArrayList<>();
    String[] lines = UiSources.code(code).split("\n", -1);
    Pattern lit = Pattern.compile("\"((?:[^\"\\\\$]|\\\\.)*)\"");
    for (int i = 0; i < lines.length; i++) {
      String l = lines[i];
      if (l.contains("Log.")) continue;
      Matcher m = lit.matcher(l);
      while (m.find()) {
        String t = m.group(1);
        // a separator (" · ", ", ") is not a word
        if (UiSources.isProse(t) && t.matches("(?s).*[A-Za-z].*")) out.add(path + ":" + (i + 1) + " \"" + t + "\"");
      }
    }
    return out;
  }

  /** Its own look: a colour, a text view, a paint or a text size of its own. */
  static final Pattern OWN_LOOK = Pattern.compile("0x[Ff][Ff][0-9A-Fa-f]{6}|Color\\.(rgb|argb|parseColor)|\\bTextView\\(|\\bPaints\\.|setTextSize\\(|\\bnew Paint\\(|\\bPaint\\(\\)");

  @Test public void noWordsOfTheirOwn () throws IOException {
    List<String> found = new ArrayList<>();
    for (Path p : screens()) found.addAll(ownWords(p.getFileName().toString(), new String(Files.readAllBytes(p), StandardCharsets.UTF_8)));
    assertTrue("a Contours screen words something itself (the server sends every word: use the answer's title, text, line, "
      + "label or a key of its words):\n" + String.join("\n", found), found.isEmpty());
  }

  @Test public void noLookOfTheirOwn () throws IOException {
    List<String> found = new ArrayList<>();
    for (Path p : screens()) {
      String[] lines = UiSources.code(new String(Files.readAllBytes(p), StandardCharsets.UTF_8)).split("\n", -1);
      for (int i = 0; i < lines.length; i++) if (OWN_LOOK.matcher(lines[i]).find()) found.add(p.getFileName() + ":" + (i + 1) + " " + lines[i].trim());
    }
    assertTrue("a Contours screen styles itself (use SusMemoryRows' rows and tiles, SusList's cards and notes):\n" + String.join("\n", found), found.isEmpty());
  }

  @Test public void aQueuedChangeKeepsItsKey () throws IOException {
    String store = new String(Files.readAllBytes(MEMORY.resolve("SusContoursStore.kt")), StandardCharsets.UTF_8);
    String flush = store.substring(store.indexOf("fun flush("));
    assertTrue("flush sends each change with the Idempotency-Key it was kept with", flush.contains("idempotencyKey = next.idem"));
    assertFalse("flush never makes a new key for a kept change", flush.substring(0, flush.indexOf("tdlib.client().send")).contains("randomUUID"));
  }

  /** An item's answers are one compact row of the app's chips under it, never a full-width row each. */
  @Test public void reviewAnswersAreOneRowOfChips () throws IOException {
    String review = UiSources.code(new String(Files.readAllBytes(MEMORY.resolve("SusContourReviewController.kt")), StandardCharsets.UTF_8));
    assertTrue("the review queue's answers go on one chips row under each item (SusChipsView via chipsRow)", review.contains("chipsRow(") && review.contains("SusChipsView.Chip("));
    assertFalse("an answer as its own full-width row (button(…)/toggle(…)) makes the queue too tall: put it on the item's chips row",
      review.matches("(?s).*\\b(button|toggle)\\(R\\.id\\.btn_suslikContour(Answer|QuoteItem).*"));
  }

  @Test public void theScanSeesWhatItBans () {
    assertFalse(ownWords("x.kt", "addNote(\"Nothing to check here.\")").isEmpty());
    assertFalse(ownWords("x.kt", "button(R.id.x, 0, \"Save\")").isEmpty());
    assertTrue(ownWords("x.kt", "android.util.Log.i(\"Suslik\", \"contours page: state\")").isEmpty());
    assertTrue(ownWords("x.kt", "api(\"GET\", Contours.PATH) { }").isEmpty());
    assertTrue(ownWords("x.kt", "joinToString(\" · \")").isEmpty());
    assertTrue(OWN_LOOK.matcher("val c = 0xFF22B3A0.toInt()").find());
    assertFalse(OWN_LOOK.matcher("SusMemoryRows.BLUE").find());
  }
}
