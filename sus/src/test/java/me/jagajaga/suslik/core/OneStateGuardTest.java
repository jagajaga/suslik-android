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
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * One source of truth for a source's memory state: its `state` (MemorySources.State). The old fields that each screen used to
 * read on its own (a count as `episodes`, `ready`, `inGraph`, a connector's or module's `memory.on`, the catalog's
 * `status` for a source the sources list has) are read nowhere but the parsers and MemorySources.fallbackState; every other
 * reader is in src/test/resources/guards/one-state-allowlist.txt with its reason. Read from the sources (run from sus/).
 */
public class OneStateGuardTest {
  private static final Path APP = Paths.get("../app/src/main/java");
  private static final Path CORE = Paths.get("src/main/java");
  private static final Path ALLOW = Paths.get("src/test/resources/guards/one-state-allowlist.txt");

  static final Map<String, Pattern> TERMS = new LinkedHashMap<>();
  static {
    TERMS.put("episodes", Pattern.compile("\\.episodes\\b"));
    TERMS.put("ready", Pattern.compile("\\.ready\\b"));
    TERMS.put("inGraph", Pattern.compile("\\.inGraph\\b"));
    TERMS.put("memory.on", Pattern.compile("memory\\??\\.on\\b"));
    TERMS.put("catalog status", Pattern.compile("\\b(d|c|cat|entry)\\.status\\b(?!\\s*=[^=])"));
  }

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
    return (p.startsWith(APP) ? APP : CORE).relativize(p).toString().replace('\\', '/');
  }

  /** "path | term" for each old field read in [src] (comments and log lines are not readers). */
  static List<String> findings (String rel, String src) {
    List<String> out = new ArrayList<>();
    String code = src.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)^[ \\t]*//.*$", "");
    for (String line : code.split("\n")) {
      if (line.contains("Log.")) continue;
      for (Map.Entry<String, Pattern> t : TERMS.entrySet()) {
        String hit = rel + " | " + t.getKey();
        if (t.getValue().matcher(line).find() && !out.contains(hit)) out.add(hit);
      }
    }
    return out;
  }

  static boolean allowed (List<String> allow, String hit) {
    int bar = hit.indexOf(" | ");
    return allow.contains(hit) || allow.contains(hit.substring(0, bar) + " | *");
  }

  static List<String> allowlist () throws IOException {
    List<String> out = new ArrayList<>();
    for (String line : Files.readAllLines(ALLOW, StandardCharsets.UTF_8)) {
      if (line.trim().isEmpty() || line.startsWith("#")) continue;
      String[] f = line.split("\\s*\\|\\s*");
      assertTrue("an allowlist line is path | term | why: " + line, f.length == 3 && !f[2].trim().isEmpty());
      out.add(f[0].trim() + " | " + f[1].trim());
    }
    return out;
  }

  @Test public void screensReadOnlyTheState () throws IOException {
    List<String> allow = allowlist(), found = new ArrayList<>();
    for (Path p : sources()) {
      for (String hit : findings(rel(p), new String(Files.readAllBytes(p), StandardCharsets.UTF_8))) if (!allowed(allow, hit)) found.add(hit);
    }
    assertTrue("a screen reads a source's old memory fields (read its MemorySources.State: Source.state, "
      + "SusSourcesStore.stateOf; an older server's copy goes through MemorySources.stateOf/fallbackState): " + found, found.isEmpty());
  }

  @Test public void theAllowlistHasNoStaleLines () throws IOException {
    List<String> live = new ArrayList<>();
    for (Path p : sources()) live.addAll(findings(rel(p), new String(Files.readAllBytes(p), StandardCharsets.UTF_8)));
    List<String> stale = new ArrayList<>();
    for (String a : allowlist()) {
      boolean used = false;
      for (String l : live) used |= allowed(java.util.Collections.singletonList(a), l);
      if (!used) stale.add(a);
    }
    assertTrue("allowlist lines that excuse nothing any more (remove them): " + stale, stale.isEmpty());
  }

  @Test public void theScanSeesWhatItBans () {
    assertTrue(!findings("x.kt", "val n = c.memory.episodes").isEmpty());
    assertTrue(!findings("x.kt", "if (c.memory?.on == true) show()").isEmpty());
    assertTrue(!findings("x.kt", "val s = d.status").isEmpty());
    assertTrue(findings("x.kt", "android.util.Log.i(\"x\", \"${c.memory?.on}\")").isEmpty());
  }
}
