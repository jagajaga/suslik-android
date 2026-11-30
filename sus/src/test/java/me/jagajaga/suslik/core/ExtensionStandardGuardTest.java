/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Assume;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * G7 (spec section 10, D20, D22): the app's connection screens are per kind, never per service. Over connect/,
 * memory/, settings/ and graphs/SusDataHealth.kt (read from the sources, run from sus/ as CI does):
 * <ol>
 *   <li>no string literal equals an id of the bundled catalogue (connect/catalog.json, read at test time);</li>
 *   <li>every controller class in connect/ is constructed from SusExtensionRouter, or is one of the controllers the
 *   merge base already had; and their number only shrinks (git merge-base origin/spike HEAD, or SHRINK_BASE);</li>
 *   <li>SusExtensionRouter's {@code when} labels are constants of the engine's Extensions enums (the schema's) only.</li>
 * </ol>
 * Each rule has a mutant: a temporary copy of the sources with one violation planted, which the rule reports.
 */
public class ExtensionStandardGuardTest {
  private static final Path REPO = Paths.get("..");
  private static final String APP = "app/src/main/java/me/jagajaga/suslik/";
  private static final String CONNECT = APP + "connect/";
  /** The scanned part of the app: whole folders, and one file. */
  private static final String[] SCOPE = {APP + "connect", APP + "memory", APP + "settings", APP + "graphs/SusDataHealth.kt"};
  private static final String ROUTER = "object SusExtensionRouter";

  // ---------------------------------------------------------------- reading

  private static String read (Path p) {
    try {
      return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new AssertionError("cannot read " + p.toAbsolutePath(), e);
    }
  }

  /** The scanned Kotlin sources under [repo] (subfolders too), by their repository path. */
  static Map<String, String> sources (Path repo) {
    Map<String, String> out = new TreeMap<>();
    for (String s : SCOPE) {
      Path p = repo.resolve(s);
      assertTrue("run from sus/: " + p.toAbsolutePath(), Files.exists(p));
      if (Files.isDirectory(p)) {
        try (Stream<Path> files = Files.walk(p)) {
          for (Path f : files.filter(f -> f.toString().endsWith(".kt") && Files.isRegularFile(f)).sorted().collect(Collectors.toList())) {
            out.put(s + "/" + p.relativize(f).toString().replace('\\', '/'), read(f));
          }
        } catch (IOException e) {
          throw new AssertionError(p.toString(), e);
        }
      } else {
        out.put(s, read(p));
      }
    }
    return out;
  }

  private static Map<String, String> connectOnly (Map<String, String> src) {
    Map<String, String> out = new TreeMap<>();
    for (Map.Entry<String, String> e : src.entrySet()) {
      if (e.getKey().startsWith(CONNECT)) out.put(e.getKey(), e.getValue());
    }
    return out;
  }

  /** Every id the bundled catalogue names: its extensions', accounts' and destinations'. */
  static TreeSet<String> catalogueIds () {
    String text;
    try (InputStream in = ExtensionStandardGuardTest.class.getResourceAsStream("/connect/catalog.json")) {
      if (in == null) throw new AssertionError("connect/catalog.json is not on the class path");
      ByteArrayOutputStream b = new ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
      text = new String(b.toByteArray(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new AssertionError(e);
    }
    JSONObject catalog = new JSONObject(text);
    TreeSet<String> ids = new TreeSet<>();
    for (String list : new String[] {"extensions", "accounts", "destinations"}) {
      JSONArray a = catalog.optJSONArray(list);
      if (a == null) continue;
      for (int i = 0; i < a.length(); i++) {
        String id = a.getJSONObject(i).optString("id", "");
        if (!id.isEmpty()) ids.add(id);
      }
    }
    return ids;
  }

  // ---------------------------------------------------------------- a small Kotlin lexer

  /**
   * Kotlin source as its string literals' constant parts (a template's code is lexed as code, so a literal inside it
   * counts too) and its shape: the code without comments, each string kept as one quoted word of its letters (no
   * quotes, braces or brackets inside), a template's code left out. Brackets in the shape balance.
   */
  static final class Lexed {
    final List<String> literals = new ArrayList<>();
    final StringBuilder shape = new StringBuilder();
    int muted;

    void emit (CharSequence c) {
      if (muted == 0) shape.append(c);
    }

    void emit (char c) {
      if (muted == 0) shape.append(c);
    }
  }

  static Lexed lex (String s) {
    Lexed out = new Lexed();
    code(s, 0, out, false);
    return out;
  }

  /** Code from [i]; with [template], up to and past the `}` that closes a string template's `${`. */
  private static int code (String s, int i, Lexed out, boolean template) {
    int depth = 0;
    while (i < s.length()) {
      char c = s.charAt(i);
      if (s.startsWith("//", i)) {
        int n = s.indexOf('\n', i);
        i = n < 0 ? s.length() : n;
      } else if (s.startsWith("/*", i)) {
        int nest = 0;
        do {
          if (s.startsWith("/*", i)) { nest++; i += 2; } else if (s.startsWith("*/", i)) { nest--; i += 2; } else i++;
        } while (nest > 0 && i < s.length());
        out.emit(' ');
      } else if (c == '"') {
        boolean raw = s.startsWith("\"\"\"", i);
        out.emit('"');
        i = string(s, i + (raw ? 3 : 1), out, raw);
        out.emit('"');
      } else if (c == '\'') {
        int j = i + 1;
        j += j < s.length() && s.charAt(j) == '\\' ? 2 : 1;
        while (j < s.length() && s.charAt(j) != '\'') j++;
        out.emit("'c'");
        i = j + 1;
      } else {
        if (c == '{') depth++;
        if (c == '}') {
          if (depth == 0 && template) return i + 1;
          depth--;
        }
        out.emit(c);
        i++;
      }
    }
    return i;
  }

  /** A string's body from [i] (past its opening quotes); returns the index past its closing quotes. */
  private static int string (String s, int i, Lexed out, boolean raw) {
    StringBuilder piece = new StringBuilder();
    while (i < s.length()) {
      char c = s.charAt(i);
      if (raw && s.startsWith("\"\"\"", i)) {
        int q = i;
        while (q < s.length() && s.charAt(q) == '"') q++;
        for (int k = 0; k < q - i - 3; k++) piece.append('"'); // """a"""" ends with the last three
        flush(piece, out);
        return q;
      }
      if (!raw && c == '"') {
        flush(piece, out);
        return i + 1;
      }
      if (!raw && c == '\\' && i + 1 < s.length()) {
        piece.append(s.charAt(i + 1));
        i += 2;
      } else if (c == '$' && i + 1 < s.length() && s.charAt(i + 1) == '{') {
        flush(piece, out);
        out.muted++;
        i = code(s, i + 2, out, true);
        out.muted--;
      } else if (c == '$' && i + 1 < s.length() && Character.isJavaIdentifierStart(s.charAt(i + 1))) {
        flush(piece, out);
        int j = i + 1;
        while (j < s.length() && Character.isJavaIdentifierPart(s.charAt(j))) j++;
        i = j;
      } else {
        piece.append(c);
        i++;
      }
    }
    flush(piece, out);
    return i;
  }

  private static void flush (StringBuilder piece, Lexed out) {
    if (piece.length() == 0) return;
    out.literals.add(piece.toString());
    out.emit(piece.toString().replaceAll("[\"'\\\\(){}\\[\\]]", ""));
    piece.setLength(0);
  }

  /** In a shape: the text between the `{` at or after [from] and its matching `}`. */
  private static String braces (String shape, int from) {
    int open = indexOutside(shape, "{", from);
    if (open < 0) return "";
    int depth = 0;
    for (int i = open; i < shape.length(); i++) {
      char c = shape.charAt(i);
      if (c == '"') {
        i = shape.indexOf('"', i + 1);
        if (i < 0) break;
        continue;
      }
      if (c == '{') depth++;
      if (c == '}' && --depth == 0) return shape.substring(open + 1, i);
    }
    return shape.substring(open + 1);
  }

  /** In a shape: where [what] is next, outside strings; -1 when it is not. */
  private static int indexOutside (String shape, String what, int from) {
    for (int i = from; i < shape.length(); i++) {
      if (shape.charAt(i) == '"') {
        i = shape.indexOf('"', i + 1);
        if (i < 0) return -1;
        continue;
      }
      if (shape.startsWith(what, i)) return i;
    }
    return -1;
  }

  // ---------------------------------------------------------------- rule (a): no catalogue id as a literal

  static List<String> idLiterals (Map<String, String> src, TreeSet<String> ids) {
    List<String> out = new ArrayList<>();
    for (Map.Entry<String, String> e : src.entrySet()) {
      for (String l : lex(e.getValue()).literals) {
        if (ids.contains(l)) out.add(e.getKey() + ": \"" + l + "\" is a catalogue id (decide by kind, from the description)");
      }
    }
    return out;
  }

  // ---------------------------------------------------------------- rule (b): controllers reached from the router

  private static final Pattern CONTROLLER = Pattern.compile("\\b(?:class|object)\\s+(\\w*Controller)\\b");

  /** The controller classes connect/ declares. */
  static TreeSet<String> controllers (Map<String, String> connect) {
    TreeSet<String> out = new TreeSet<>();
    for (String s : connect.values()) {
      Matcher m = CONTROLLER.matcher(lex(s).shape);
      while (m.find()) out.add(m.group(1));
    }
    return out;
  }

  /** SusExtensionRouter's body (its shape); empty when no file declares it. */
  static String router (Map<String, String> connect) {
    for (String s : connect.values()) {
      String shape = lex(s).shape.toString();
      int at = indexOutside(shape, ROUTER, 0);
      if (at >= 0) return braces(shape, at);
    }
    return "";
  }

  /** The controllers of [connect] that SusExtensionRouter does not construct: the screens of their own. */
  static TreeSet<String> ownScreens (Map<String, String> connect) {
    String r = router(connect);
    TreeSet<String> out = new TreeSet<>();
    for (String c : controllers(connect)) if (!Pattern.compile("\\b" + c + "\\s*\\(").matcher(r).find()) out.add(c);
    return out;
  }

  static List<String> controllerProblems (Map<String, String> connect, Map<String, String> base) {
    List<String> out = new ArrayList<>();
    if (router(connect).isEmpty()) out.add("no " + ROUTER + " in connect/");
    TreeSet<String> now = ownScreens(connect), before = ownScreens(base);
    for (String c : now) if (!before.contains(c)) out.add(c + " is a screen of its own: SusExtensionRouter must construct it (one screen per kind)");
    if (now.size() > before.size()) out.add(now.size() + " controllers not reached from SusExtensionRouter, " + before.size() + " at the merge base (shrink-only)");
    return out;
  }

  // ---------------------------------------------------------------- rule (c): the router's when labels

  private static final Pattern ENUM_LABEL = Pattern.compile("Extensions\\.(\\w+)\\.(\\w+)");

  static List<String> routerLabelProblems (Map<String, String> connect) {
    List<String> out = new ArrayList<>();
    String r = router(connect);
    if (r.isEmpty()) {
      out.add("no " + ROUTER + " in connect/");
      return out;
    }
    int whens = 0;
    for (int at = indexOutside(r, "when", 0); at >= 0; at = indexOutside(r, "when", at + 4)) {
      boolean word = (at == 0 || !Character.isJavaIdentifierPart(r.charAt(at - 1)))
        && (at + 4 >= r.length() || !Character.isJavaIdentifierPart(r.charAt(at + 4)));
      if (!word) continue;
      whens++;
      int i = at + 4;
      while (i < r.length() && Character.isWhitespace(r.charAt(i))) i++;
      if (i >= r.length() || r.charAt(i) != '(') {
        out.add("a when without a subject in SusExtensionRouter (switch on an Extensions enum)");
        continue;
      }
      for (int depth = 0; i < r.length(); i++) {
        if (r.charAt(i) == '(') depth++;
        if (r.charAt(i) == ')' && --depth == 0) break;
      }
      for (String label : labels(braces(r, i))) {
        if (label.equals("else")) continue;
        Matcher m = ENUM_LABEL.matcher(label);
        if (!m.matches() || !isEnumConstant(m.group(1), m.group(2))) out.add("SusExtensionRouter's when label " + label + " is not an Extensions enum constant");
      }
    }
    if (whens == 0) out.add("SusExtensionRouter has no when over a kind");
    return out;
  }

  /** A when body's (a shape's) branch conditions, each comma-separated one on its own. */
  private static List<String> labels (String body) {
    List<String> out = new ArrayList<>();
    int depth = 0;
    StringBuilder label = new StringBuilder();
    boolean inValue = false;
    for (int i = 0; i < body.length(); i++) {
      char c = body.charAt(i);
      if (c == '"') {
        int j = body.indexOf('"', i + 1);
        if (j < 0) j = body.length() - 1;
        if (!inValue) label.append(body, i, j + 1);
        i = j;
        continue;
      }
      if (c == '(' || c == '{' || c == '[') depth++;
      if (c == ')' || c == '}' || c == ']') depth--;
      if (depth == 0 && !inValue && body.startsWith("->", i)) {
        for (String l : label.toString().split(",")) if (!l.trim().isEmpty()) out.add(l.trim());
        label.setLength(0);
        inValue = true;
        i += 2;
        while (i < body.length() && Character.isWhitespace(body.charAt(i))) i++; // the value may start on the next line
        i--;
        continue;
      }
      // A branch's value ends at a line break outside brackets; a label may go on after a trailing comma.
      if (depth == 0 && c == '\n' && inValue) {
        inValue = false;
        continue;
      }
      if (!inValue) label.append(c);
    }
    return out;
  }

  private static boolean isEnumConstant (String type, String name) {
    try {
      Class<?> c = Class.forName("me.jagajaga.suslik.core.Extensions$" + type);
      if (!c.isEnum()) return false;
      for (Object k : c.getEnumConstants()) if (((Enum<?>) k).name().equals(name)) return true;
      return false;
    } catch (ClassNotFoundException e) {
      return false;
    }
  }

  // ---------------------------------------------------------------- the merge base

  /** Runs git in the repository; null when it cannot (no git, no history, an unknown commit). */
  private static String git (String... args) {
    List<String> cmd = new ArrayList<>(Arrays.asList("git", "-C", REPO.toString()));
    cmd.addAll(Arrays.asList(args));
    try {
      Process p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start();
      String text;
      try (InputStream in = p.getInputStream()) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
        text = new String(b.toByteArray(), StandardCharsets.UTF_8);
      }
      if (!p.waitFor(30, TimeUnit.SECONDS)) {
        p.destroyForcibly();
        return null;
      }
      return p.exitValue() == 0 ? text : null;
    } catch (IOException e) {
      return null;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return null;
    }
  }

  /** SHRINK_BASE when it names a commit: set, not empty and not all zeros (a new branch's push has no "before"). */
  static String shrinkBase (String env) {
    return env != null && !env.trim().isEmpty() && !env.trim().matches("0+") ? env.trim() : null;
  }

  /** The commit to compare with: SHRINK_BASE (CI: the pull request's base), else git merge-base origin/spike HEAD; null if none resolves. */
  private static String mergeBase (String asked) {
    String base = asked;
    if (base == null) {
      String mb = git("merge-base", "origin/spike", "HEAD");
      base = mb == null ? null : mb.trim();
    }
    if (base == null || base.isEmpty()) return null;
    String commit = git("rev-parse", "--verify", "--quiet", base + "^{commit}");
    return commit == null ? null : commit.trim();
  }

  enum Verdict { RUN, SKIP, FAIL }

  /**
   * What the shrink-only rule does: compare when a base resolved; else fail when one was asked for (SHRINK_BASE names a
   * commit) or this is a pull request's run (GITHUB_EVENT_NAME pull_request), where a skip would pass the PR unchecked
   * (the shard runner counts a skip as a pass); else (a local copy without history) skip and say why.
   */
  static Verdict verdict (String shrinkBase, String event, String resolved) {
    if (resolved != null) return Verdict.RUN;
    if (shrinkBase != null || "pull_request".equals(event)) return Verdict.FAIL;
    return Verdict.SKIP;
  }

  /** connect/'s Kotlin sources at [base], subfolders too. */
  private static Map<String, String> connectAt (String base) {
    Map<String, String> out = new TreeMap<>();
    String list = git("ls-tree", "-r", "--name-only", base, "--", CONNECT);
    if (list == null) throw new AssertionError("git ls-tree " + base + " " + CONNECT + " failed");
    for (String f : list.split("\n")) {
      if (!f.endsWith(".kt")) continue;
      String text = git("show", base + ":" + f);
      if (text == null) throw new AssertionError("git show " + base + ":" + f + " failed");
      out.put(f, text);
    }
    return out;
  }

  // ---------------------------------------------------------------- the rules over the app

  @Test public void noLiteralIsACatalogueId () {
    TreeSet<String> ids = catalogueIds();
    assertFalse("the bundled catalogue names extensions", ids.isEmpty());
    assertEquals(new ArrayList<String>(), idLiterals(sources(REPO), ids));
  }

  @Test public void everyControllerIsReachedFromTheRouterOrWasThereBefore () {
    String asked = shrinkBase(System.getenv("SHRINK_BASE")), event = System.getenv("GITHUB_EVENT_NAME");
    String base = mergeBase(asked);
    switch (verdict(asked, event, base)) {
      case FAIL:
        throw new AssertionError("no merge base: " + (asked != null ? "SHRINK_BASE " + asked + " does not resolve" : "a pull request's run without origin/spike")
          + " (check out with fetch-depth: 0); the shrink-only rule cannot be skipped here");
      case SKIP:
        System.out.println("skipped: no merge base");
        Assume.assumeTrue("skipped: no merge base (no git history here; set SHRINK_BASE or fetch origin/spike)", false);
        break;
      case RUN:
        break;
    }
    Map<String, String> before = connectAt(base);
    assertFalse("connect/ at " + base + " has controllers", controllers(before).isEmpty());
    assertEquals("compared with " + base, new ArrayList<String>(), controllerProblems(connectOnly(sources(REPO)), before));
  }

  @Test public void theRoutersWhenLabelsAreTheSchemasEnums () {
    assertEquals(new ArrayList<String>(), routerLabelProblems(connectOnly(sources(REPO))));
  }

  // ---------------------------------------------------------------- mutants: each rule, broken once in a copy, reports

  /** A temporary copy of the scanned sources with [file] (a repository path) changed by [change]. */
  private static Map<String, String> plant (String file, java.util.function.UnaryOperator<String> change) throws IOException {
    return plant(file, change, null, null);
  }

  /** The same, and a new file [extra] (a repository path) with [text] in the copy. */
  private static Map<String, String> plant (String file, java.util.function.UnaryOperator<String> change, String extra, String text0) throws IOException {
    Path dir = Files.createTempDirectory("g7-mutant");
    try {
      if (extra != null) {
        Path x = dir.resolve(extra);
        Files.createDirectories(x.getParent());
        Files.write(x, text0.getBytes(StandardCharsets.UTF_8));
      }
      for (Map.Entry<String, String> e : sources(REPO).entrySet()) {
        Path p = dir.resolve(e.getKey());
        Files.createDirectories(p.getParent());
        String text = e.getKey().equals(file) ? change.apply(e.getValue()) : e.getValue();
        Files.write(p, text.getBytes(StandardCharsets.UTF_8));
      }
      return sources(dir);
    } finally {
      try (Stream<Path> walk = Files.walk(dir)) {
        for (Path p : walk.sorted((a, b) -> b.getNameCount() - a.getNameCount()).collect(Collectors.toList())) Files.deleteIfExists(p);
      }
    }
  }

  private static final String SHEETS = CONNECT + "SusExtensions.kt";

  private static String once (String text, String what, String with) {
    assertTrue("the text to break is there: " + what, text.contains(what));
    return text.replace(what, with);
  }

  @Test public void aCatalogueIdLiteralIsReported () throws IOException {
    String id = catalogueIds().first();
    Map<String, String> m = plant(SHEETS, s -> once(s, "object SusExtensionRouter {", "object SusExtensionRouter {\n  val planted = \"" + id + "\""));
    List<String> before = idLiterals(sources(REPO), catalogueIds()), p = idLiterals(m, catalogueIds());
    p.removeAll(before);
    assertEquals(p.toString(), 1, p.size());
    assertTrue(p.get(0), p.get(0).startsWith(SHEETS + ": \"" + id + "\""));
    // and inside a template's code, and in a raw string, too; never in a comment
    m = plant(SHEETS, s -> s + "\nval a = \"x${f(\"" + id + "\")}\"\nval b = \"\"\"" + id + "\"\"\"\n// \"" + id + "\"\n/* \"" + id + "\" */\n");
    p = idLiterals(m, catalogueIds());
    p.removeAll(before);
    assertEquals(p.toString(), 2, p.size());
  }

  @Test public void aNewControllerOfItsOwnIsReported () throws IOException {
    Map<String, String> base = connectOnly(sources(REPO));
    assertEquals("the tree compared with itself", new ArrayList<String>(), controllerProblems(base, base));
    Map<String, String> m = connectOnly(plant(SHEETS, s -> s + "\nclass FooController(context: Context, tdlib: Tdlib) : SusConnectPage(context, tdlib)\n"));
    List<String> p = controllerProblems(m, base);
    assertTrue(p.toString(), p.size() == 2 && p.get(0).startsWith("FooController is a screen of its own") && p.get(1).contains("shrink-only"));
    // one of its own renamed into a new one: the count holds, the name is new
    String legacy = ownScreens(base).first();
    Map<String, String> renamed = new TreeMap<>();
    for (Map.Entry<String, String> e : m.entrySet()) renamed.put(e.getKey(), e.getValue().replaceAll("\\bclass " + legacy + "\\b", "class GoneScreen"));
    p = controllerProblems(renamed, base);
    assertEquals(p.toString(), 1, p.size());
    assertTrue(p.get(0), p.get(0).startsWith("FooController is a screen of its own"));
    // in a subfolder of connect/ too
    m = connectOnly(plant(SHEETS, s -> s, CONNECT + "deep/SusDeep.kt", "class DeepController(context: Context) : SusConnectPage(context)\n"));
    p = controllerProblems(m, base);
    assertTrue(p.toString(), p.size() == 2 && p.get(0).startsWith("DeepController is a screen of its own"));
    // constructed from the router, a new controller is a kind's screen: allowed
    m = connectOnly(plant(SHEETS, s -> once(s, "object SusExtensionRouter {", "object SusExtensionRouter {\n  fun foo(c: Context, t: Tdlib) = FooController(c, t)")
      + "\nclass FooController(context: Context, tdlib: Tdlib) : SusConnectPage(context, tdlib)\n"));
    assertEquals(new ArrayList<String>(), controllerProblems(m, base));
  }

  /** Every input combination of the run / skip / fail decision; a decision that skips where it must fail is caught. */
  static List<String> verdictProblems (java.util.function.BiFunction<String, String, Verdict> noBase, java.util.function.Function<String, Verdict> withBase) {
    List<String> out = new ArrayList<>();
    for (String asked : new String[] {null, "abc123"}) {
      for (String event : new String[] {null, "push", "pull_request", "schedule"}) {
        Verdict want = asked != null || "pull_request".equals(event) ? Verdict.FAIL : Verdict.SKIP;
        if (noBase.apply(asked, event) != want) out.add("no base, SHRINK_BASE " + asked + ", event " + event + ": not " + want);
        if (withBase.apply(event) != Verdict.RUN) out.add("a base, event " + event + ": not RUN");
      }
    }
    return out;
  }

  @Test public void theShrinkOnlyRuleFailsWhereItMustNotSkip () {
    assertEquals(new ArrayList<String>(), verdictProblems((a, e) -> verdict(a, e, null), e -> verdict(null, e, "abc123")));
    assertEquals(new ArrayList<String>(), verdictProblems((a, e) -> verdict(a, e, null), e -> verdict("abc123", e, "abc123")));
    // SHRINK_BASE: a commit, or nothing (unset, empty, a new branch's all-zero "before")
    assertEquals("abc123", shrinkBase(" abc123 "));
    for (String none : new String[] {null, "", "  ", "0000000000000000000000000000000000000000"}) assertEquals(null, shrinkBase(none));
    // mutants: one that always skips without a base, one that ignores the pull request, one that ignores SHRINK_BASE, one that never runs
    assertFalse(verdictProblems((a, e) -> Verdict.SKIP, e -> Verdict.RUN).isEmpty());
    assertFalse(verdictProblems((a, e) -> a != null ? Verdict.FAIL : Verdict.SKIP, e -> Verdict.RUN).isEmpty());
    assertFalse(verdictProblems((a, e) -> "pull_request".equals(e) ? Verdict.FAIL : Verdict.SKIP, e -> Verdict.RUN).isEmpty());
    assertFalse(verdictProblems((a, e) -> verdict(a, e, null), e -> Verdict.SKIP).isEmpty());
  }

  @Test public void aStringWhenLabelInTheRouterIsReported () throws IOException {
    Map<String, String> m = connectOnly(plant(SHEETS, s -> once(s, "    Extensions.AuthKind.KEYS -> KeysBlock", "    \"x\" -> KeysBlock\n    Extensions.AuthKind.KEYS -> KeysBlock")));
    List<String> p = routerLabelProblems(m);
    assertEquals(p.toString(), 1, p.size());
    assertTrue(p.get(0), p.get(0).contains("\"x\""));
    // a constant that is not one of the enum's, and a when without a subject
    m = connectOnly(plant(SHEETS, s -> once(s, "Extensions.AuthKind.KEYS ->", "Extensions.AuthKind.KEYS, Extensions.AuthKind.PASSKEY ->")));
    assertEquals(1, routerLabelProblems(m).size());
    m = connectOnly(plant(SHEETS, s -> once(s, "object SusExtensionRouter {", "object SusExtensionRouter {\n  fun pick(id: String) = when { id.isEmpty() -> 1\n    else -> 2 }")));
    assertEquals(1, routerLabelProblems(m).size());
  }
}
