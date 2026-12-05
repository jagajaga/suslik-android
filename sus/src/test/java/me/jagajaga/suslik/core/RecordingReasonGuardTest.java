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
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A meeting recording that failed (or waits to be tried again) says why in the server's plain words, its `reason`
 * (docs/API.md, recording objects); its `error` is the raw error for the server's log and is never shown. Read from
 * the sources (run from sus/): meeting-sync's core (uploads, the bot's lines) and the app's Meetings screens.
 */
public class RecordingReasonGuardTest {
  private static final Path MEETINGSYNC = Paths.get("../meetingsync/core/src/main/java/me/jagajaga/meetingsync");
  private static final Path MEETINGS = Paths.get("../app/src/main/java/me/jagajaga/suslik/meetings");

  /** A recording's raw error put into words: "${r.error}", "+ r.error", "r.error ?:" (the phone's own upload error is f.error). */
  static final Pattern RAW_ERROR = Pattern.compile("\\$\\{\\s*(r|rec|recording|d)\\??\\.error\\b|\\+\\s*(r|rec|recording|d)\\??\\.error\\b|\\b(r|rec|recording|d)\\??\\.error\\s*\\?:");

  static List<String> findings (String rel, String src) {
    List<String> out = new ArrayList<>();
    String[] lines = src.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)^[ \\t]*//.*$", "").split("\n");
    for (int i = 0; i < lines.length; i++) {
      if (lines[i].contains("Log.")) continue;
      if (RAW_ERROR.matcher(lines[i]).find()) out.add(rel + ": " + lines[i].trim());
    }
    return out;
  }

  private static List<Path> sources (Path root) throws IOException {
    assertTrue("run from sus/: " + root.toAbsolutePath(), Files.isDirectory(root));
    try (Stream<Path> s = Files.walk(root)) {
      return s.filter(p -> p.toString().endsWith(".kt") || p.toString().endsWith(".java")).sorted().collect(Collectors.toList());
    }
  }

  private static String read (Path p) throws IOException {
    return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
  }

  @Test public void aRecordingsRawErrorIsNeverShown () throws IOException {
    List<String> found = new ArrayList<>();
    for (Path root : new Path[] {MEETINGSYNC, MEETINGS}) for (Path p : sources(root)) found.addAll(findings(p.toString(), read(p)));
    assertTrue("a recording's raw error on screen (show its reason):\n" + String.join("\n", found), found.isEmpty());
  }

  @Test public void itsReasonIsReadAndShown () throws IOException {
    // both parsers read it; the list row and the uploads say it
    assertTrue(read(MEETINGSYNC.resolve("ServerApi.kt")).contains("reason = str(\"reason\")"));
    assertTrue(read(MEETINGS.resolve("MeetingData.kt")).contains("x.str(\"reason\")"));
    assertTrue(read(MEETINGS.resolve("MeetingLook.kt")).contains("r.reason"));
    String uploads = read(MEETINGSYNC.resolve("Uploads.kt"));
    assertTrue(uploads.contains("mk(failedLine(r)") && uploads.contains("r.reason?.let"));
  }

  @Test public void theScanSeesWhatItBans () {
    assertFalse(findings("x.kt", "mk(\"Failed on the server · ${r.error ?: \"unknown error\"}\", Tone.Problem)").isEmpty());
    assertFalse(findings("x.kt", "\"failed: \" + r.error").isEmpty());
    assertFalse(findings("x.kt", "val t = r?.error ?: \"temporary error\"").isEmpty());
    assertTrue(findings("x.kt", "else -> mk((f.error ?: \"Failed\").replaceFirstChar { it.uppercase() }, Tone.Problem)").isEmpty());
    assertTrue(findings("x.kt", "durationS = d, error = str(\"error\"),").isEmpty());
  }
}
