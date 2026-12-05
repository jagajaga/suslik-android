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

  // ---------------------------------------------------------------- one name

  /** The memory sources, by id: each has one name, MemorySources.title, on every surface that shows it. */
  static final String IDS = "telegram|whatsapp|gmail|meetings|calendar|contacts|location|notes|garmin|slack|maps|other";
  /** A source's name written as its own literal ("case \"notes\": return \"Notes\"", "\"notes\" -> \"Notes\""). */
  static final Pattern OWN_NAME = Pattern.compile("(case \"(" + IDS + ")\":(\\s*case \"[a-z]+\":)*\\s*return \"[A-Z]"
    + "|\"(" + IDS + ")\"(\\s*,\\s*\"[a-z]+\")*\\s*->\\s*\"[A-Z])");
  /** The memory surfaces: its page, Data health, the import, the graph's parts. */
  static final String[] SURFACES = {"me/jagajaga/suslik/memory/", "me/jagajaga/suslik/graphs/", "core/GraphText.java", "core/MemoryImportText.java",
    "core/MemoryPage.java", "core/MemorySourcesQueue.java"};
  /** path | id -> why a literal there is not a source's name. */
  static final Map<String, String> NOT_A_NAME = new LinkedHashMap<>();
  static {
    NOT_A_NAME.put("me/jagajaga/suslik/core/GraphText.java | meetings", "a place's kind (where, place): the recorded meetings a tie was seen in");
    NOT_A_NAME.put("me/jagajaga/suslik/core/GraphText.java | telegram", "the graph's chats part, beside its groups part (sourceLabel)");
    NOT_A_NAME.put("me/jagajaga/suslik/core/GraphText.java | whatsapp", "the graph's chats part, beside its groups part (sourceLabel)");
  }

  static List<String> ownNames (String rel, String src) {
    List<String> out = new ArrayList<>();
    String code = src.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)^[ \\t]*//.*$", "");
    java.util.regex.Matcher m = OWN_NAME.matcher(code);
    while (m.find()) {
      String hit = rel + " | " + (m.group(2) != null ? m.group(2) : m.group(4));
      if (!out.contains(hit)) out.add(hit);
    }
    return out;
  }

  /** No memory surface names a source itself: Data health said "Notes" where its page said "Notes and diary" (5 Dec 2026). */
  @Test public void eachSourceHasOneName () throws Exception {
    List<String> found = new ArrayList<>();
    for (Path p : sources()) {
      String r = (p.startsWith(APP) ? APP : CORE).relativize(p).toString().replace('\\', '/');
      boolean surface = false;
      for (String s : SURFACES) surface |= r.contains(s);
      if (!surface) continue;
      for (String hit : ownNames(r, new String(Files.readAllBytes(p), StandardCharsets.UTF_8))) if (!NOT_A_NAME.containsKey(hit)) found.add(hit);
    }
    assertTrue("a memory surface names a source itself (call MemorySources.title, the one name): " + found, found.isEmpty());
    // and the surfaces say the same for every source the demo server has
    for (MemorySources.Source s : MemorySources.parseAll((String) DemoMemorySources.answer("GET", MemorySources.PATH, null)).sources) {
      Graphs.CatalogEntry c = new Graphs.CatalogEntry();
      c.id = s.id; c.label = "the server's own label";
      org.junit.Assert.assertEquals("Data health's name for " + s.id, MemorySources.title(s.id, "the server's own label"), GraphText.catalogLabel(c));
    }
    for (String id : new String[] {"meetings", "location", "notes"}) {
      org.junit.Assert.assertEquals("the graph's part " + id, MemorySources.title(id, null), GraphText.sourceLabel(id, null));
    }
    for (String id : new String[] {"telegram", "whatsapp", "gmail", "meetings"}) {
      org.junit.Assert.assertEquals("the import's " + id, MemorySources.title(id, null), MemoryImportText.sourceLabel(id));
    }
    org.junit.Assert.assertEquals("the import's maps", MemorySources.title("location", null), MemoryImportText.sourceLabel("maps"));
    org.junit.Assert.assertEquals("Notes and diary", GraphText.catalogLabel(entry("notes")));
  }

  static Graphs.CatalogEntry entry (String id) {
    Graphs.CatalogEntry c = new Graphs.CatalogEntry();
    c.id = id;
    return c;
  }

  @Test public void theNameScanSeesWhatItBans () {
    assertTrue(!ownNames("x.java", "case \"notes\": return \"Notes\";").isEmpty());
    assertTrue(!ownNames("x.kt", "\"notes\" -> \"Notes\"").isEmpty());
    assertTrue(ownNames("x.java", "case \"notes\": return \"note\";").isEmpty());
  }
}
