package me.jagajaga.suslik.core;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * One local-time helper: every time, day and "ago" the app shows comes from core {@link When}, in the phone's zone,
 * locale and 12/24-hour setting. Anywhere else in Suslik's code (app me/jagajaga/suslik, sus core) a date formatter, a
 * hard "HH:mm", or an ISO time cut to its first ten characters (the UTC day, not the user's) fails this test, unless
 * src/test/resources/guards/local-time-allowlist.txt says why it is not a time shown to the user (file names,
 * protocol stamps, demo data). Read from the sources (run from sus/, as CI does).
 */
public class LocalTimeGuardTest {
  private static final Path APP = Paths.get("../app/src/main/java");
  private static final Path CORE = Paths.get("src/main/java");
  private static final Path ALLOW = Paths.get("src/test/resources/guards/local-time-allowlist.txt");

  /** What formats or cuts a time by hand: the term as the allowlist names it, and how it is found in code. */
  static final Map<String, Pattern> TERMS = new LinkedHashMap<>();
  static {
    TERMS.put("SimpleDateFormat", Pattern.compile("\\bSimpleDateFormat\\b"));
    TERMS.put("DateTimeFormatter", Pattern.compile("\\bDateTimeFormatter\\b"));
    TERMS.put("DateFormat.", Pattern.compile("(?<![A-Za-z])DateFormat\\s*\\.")); // java.text's and android.text.format's
    TERMS.put("\"...HH:mm...\"", Pattern.compile("\"[^\"\\n]*(HH|hh|H|h):mm[^\"\\n]*\""));
    TERMS.put("substring(0, 10)", Pattern.compile("substring\\(\\s*0\\s*,\\s*1[069]\\s*\\)"));
    TERMS.put(".take(10)", Pattern.compile("\\.take\\(\\s*1[069]\\s*\\)"));
    TERMS.put("Instant.toString()", Pattern.compile("Instant\\.ofEpoch\\w*\\([^()]*\\)\\.toString\\(\\)|toInstant\\(\\)\\.toString\\(\\)"));
  }

  /** The helper itself. */
  private static final String HELPER = "me/jagajaga/suslik/core/When.java";

  static List<Path> sources () throws IOException {
    assertTrue("run from sus/: " + APP.toAbsolutePath(), Files.isDirectory(APP));
    List<Path> out = new ArrayList<>();
    for (Path root : new Path[] {APP.resolve("me/jagajaga/suslik"), CORE.resolve("me/jagajaga/suslik/core")}) {
      try (Stream<Path> s = Files.walk(root)) {
        out.addAll(s.filter(p -> p.toString().endsWith(".kt") || p.toString().endsWith(".java")).sorted().collect(Collectors.toList()));
      }
    }
    return out;
  }

  static String rel (Path p) {
    Path root = p.startsWith(APP) ? APP : CORE;
    return root.relativize(p).toString().replace('\\', '/');
  }

  /** The code without its comments (a KDoc may show "18:26"). */
  static String code (String src) {
    return src.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)^\\s*//.*$", "").replaceAll("\\s//\\s.*", "");
  }

  /** "path | term" pairs the allowlist excuses, each with its reason. */
  static List<String> allowed () throws IOException {
    List<String> out = new ArrayList<>();
    for (String line : Files.readAllLines(ALLOW, StandardCharsets.UTF_8)) {
      if (line.trim().isEmpty() || line.startsWith("#")) continue;
      String[] f = line.split("\\s*\\|\\s*");
      assertTrue("an allowlist line is path | term | why: " + line, f.length == 3 && !f[2].trim().isEmpty());
      out.add(f[0].trim() + " | " + f[1].trim());
    }
    return out;
  }

  /** Every "path | term" in [src] (path [rel]) that formats a time by hand. */
  static List<String> findings (String rel, String src) {
    List<String> out = new ArrayList<>();
    String c = code(src);
    for (Map.Entry<String, Pattern> t : TERMS.entrySet()) {
      Matcher m = t.getValue().matcher(c);
      if (m.find()) out.add(rel + " | " + t.getKey());
    }
    return out;
  }

  @Test public void timesAreFormattedOnlyByWhen () throws IOException {
    List<String> allow = allowed(), found = new ArrayList<>();
    for (Path p : sources()) {
      String r = rel(p);
      if (r.equals(HELPER)) continue;
      for (String f : findings(r, new String(Files.readAllBytes(p), StandardCharsets.UTF_8))) {
        if (!allow.contains(f)) found.add(f);
      }
    }
    assertTrue("a time formatted outside core When (use When.time/day/when/ago; a file name or protocol stamp goes in "
      + ALLOW + " with its reason): " + found, found.isEmpty());
  }

  @Test public void theAllowlistHasNoStaleLines () throws IOException {
    List<String> live = new ArrayList<>();
    for (Path p : sources()) live.addAll(findings(rel(p), new String(Files.readAllBytes(p), StandardCharsets.UTF_8)));
    List<String> stale = new ArrayList<>();
    for (String a : allowed()) if (!live.contains(a)) stale.add(a);
    assertTrue("allowlist lines that excuse nothing any more (remove them): " + stale, stale.isEmpty());
  }

  @Test public void theGuardSeesWhatItBans () {
    // each way of formatting a time by hand is caught, and comments are not
    assertTrue(!findings("x.kt", "val s = SimpleDateFormat(\"d MMM\").format(d)").isEmpty());
    assertTrue(!findings("x.kt", "val s = android.text.format.DateFormat.getTimeFormat(c).format(ms)").isEmpty());
    assertTrue(!findings("x.kt", "val s = DateFormat.getDateInstance(DateFormat.MEDIUM).format(d)").isEmpty());
    assertTrue(!findings("x.kt", "val p = datePattern(\"MMMd\") + \", HH:mm\"").isEmpty());
    assertTrue(!findings("x.kt", "val day = iso.take(10)").isEmpty());
    assertTrue(!findings("x.java", "String day = iso.substring(0, 10);").isEmpty());
    assertTrue(!findings("x.kt", "date(java.time.Instant.ofEpochSecond(at).toString())").isEmpty());
    assertTrue(!findings("x.java", "DateTimeFormatter.ofPattern(\"H:mm\")").isEmpty());
    assertTrue(findings("x.kt", "/** \"18:26\" at HH:mm */\nval s = When.time(at)").isEmpty());
  }
}
