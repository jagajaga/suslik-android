package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The owner: no placeholder text on Settings ▸ Updates. No "coming soon" (any case) in the sources and strings that
 * build the screen: the parser and its words, the offline demo, the page, the app's strings and string resources.
 */
public class UpdatesWordsTest {
  static final String[] SOURCES = {
    "sus/src/main/java/me/jagajaga/suslik/core/Updates.java",
    "sus/src/main/java/me/jagajaga/suslik/core/DemoUpdates.java",
    "app/src/main/java/me/jagajaga/suslik/settings/SusAppPages.kt",
    "app/src/main/java/me/jagajaga/suslik/settings/SusNotesView.kt",
    "app/src/main/java/me/jagajaga/suslik/ui/SusStrings.java",
  };

  /** The repository root: the test runs from sus/ (Gradle) or the root. */
  static File root () {
    File d = new File("").getAbsoluteFile();
    while (d != null && !new File(d, "settings.gradle.kts").isFile()) d = d.getParentFile();
    if (d == null) throw new IllegalStateException("no settings.gradle.kts above " + new File("").getAbsolutePath());
    return d;
  }

  static List<File> files (File root) {
    List<File> out = new ArrayList<>();
    for (String s : SOURCES) out.add(new File(root, s));
    for (String module : new String[] {"app", "sus"}) {
      File[] dirs = new File(root, module + "/src/main/res").listFiles((dir, name) -> name.startsWith("values"));
      if (dirs == null) continue;
      for (File d : dirs) {
        File[] xml = d.listFiles((dir, name) -> name.endsWith(".xml"));
        if (xml != null) for (File f : xml) out.add(f);
      }
    }
    return out;
  }

  static List<String> hits (List<File> files) throws IOException {
    List<String> out = new ArrayList<>();
    for (File f : files) {
      List<String> lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
      for (int i = 0; i < lines.size(); i++) {
        if (lines.get(i).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").contains("coming soon")) out.add(f + ":" + (i + 1));
      }
    }
    return out;
  }

  @Test public void noComingSoonOnTheUpdatesScreen () throws IOException {
    File root = root();
    List<File> files = files(root);
    for (String s : SOURCES) assertTrue("moved? " + s, new File(root, s).isFile()); // a rename must not empty the scan
    assertFalse("no string resources found", files.size() <= SOURCES.length);
    assertEquals(new ArrayList<String>(), hits(files));
  }

  @Test public void theScanFindsIt () throws IOException {
    File f = File.createTempFile("updates", ".kt");
    try {
      Files.write(f.toPath(), "val x = \"Updating is Coming  Soon.\"\n".getBytes(StandardCharsets.UTF_8));
      List<File> one = new ArrayList<>();
      one.add(f);
      assertEquals(1, hits(one).size());
    } finally {
      f.delete();
    }
  }

  /**
   * The owner's order: the server's status, this app (version, check now, the download), automatic updates, then
   * what's new (the server's, then this app's) at the very end of the page.
   */
  @Test public void whatsNewComesLast () throws IOException {
    String text = new String(Files.readAllBytes(new File(root(), SOURCES[2]).toPath()), StandardCharsets.UTF_8);
    int start = text.indexOf("override fun items(): List<ListItem> = buildList {", text.indexOf("class SusUpdatesController"));
    assertTrue("SusUpdatesController.items() not found", start >= 0);
    int end = text.indexOf("\n  }\n", start);
    String page = text.substring(start, end);
    String[] order = {"addServer()", "addHeader(\"This app\")", "btn_suslikUpdateCheck", "btn_suslikUpdateRow",
      "SusStrings.UPDATE_MODE)", "SusStrings.UPDATE_MODE_HINT", "addServerNotes()", "addAppNotes()"};
    int last = -1;
    for (String piece : order) {
      int at = page.indexOf(piece);
      assertTrue(piece + " is not on the page", at >= 0);
      assertTrue(piece + " is out of order: Settings ▸ Updates must read " + String.join(" → ", order), at > last);
      last = at;
    }
  }
}
