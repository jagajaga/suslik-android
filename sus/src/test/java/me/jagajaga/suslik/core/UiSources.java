package me.jagajaga.suslik.core;

import static org.junit.Assert.assertTrue;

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
 * Suslik's own code as the UI-truth guards read it (run from sus/, as CI does): app me/jagajaga/suslik and sus core,
 * comments stripped (a KDoc may quote what the code must not say), each string literal with its line, and allowlist
 * files of "path | term | why".
 */
final class UiSources {
  private UiSources () { }

  static final Path APP = Paths.get("../app/src/main/java");
  static final Path CORE = Paths.get("src/main/java");

  /** One source file: its path from the java root, its code without comments (line numbers kept). */
  static final class Source {
    final String path, code;

    Source (String path, String code) {
      this.path = path;
      this.code = code;
    }

    String[] lines () {
      return code.split("\n", -1);
    }
  }

  /** A string literal: its file, line, the line's code and the literal's text (escapes as written). */
  static final class Literal {
    final String path, line, text;
    final int number;

    Literal (String path, int number, String line, String text) {
      this.path = path;
      this.number = number;
      this.line = line;
      this.text = text;
    }

    @Override public String toString () {
      return path + ":" + number + " \"" + (text.length() > 90 ? text.substring(0, 90) + "…" : text) + "\"";
    }
  }

  static List<Source> sources () throws IOException {
    assertTrue("run from sus/: " + APP.toAbsolutePath(), Files.isDirectory(APP));
    List<Source> out = new ArrayList<>();
    for (Path root : new Path[] {APP.resolve("me/jagajaga/suslik"), CORE.resolve("me/jagajaga/suslik/core")}) {
      try (Stream<Path> s = Files.walk(root)) {
        for (Path p : s.filter(x -> x.toString().endsWith(".kt") || x.toString().endsWith(".java")).sorted().collect(Collectors.toList())) {
          Path base = p.startsWith(APP) ? APP : CORE;
          out.add(new Source(base.relativize(p).toString().replace('\\', '/'), code(new String(Files.readAllBytes(p), StandardCharsets.UTF_8))));
        }
      }
    }
    return out;
  }

  /** The code without comments, line numbers kept (a block comment becomes its newlines). */
  static String code (String src) {
    Matcher m = Pattern.compile("(?s)/\\*.*?\\*/").matcher(src);
    StringBuffer b = new StringBuffer();
    while (m.find()) m.appendReplacement(b, Matcher.quoteReplacement(m.group().replaceAll("[^\n]", "")));
    m.appendTail(b);
    return b.toString().replaceAll("(?m)^[ \\t]*//.*$", "").replaceAll("(?m)([ \\t])//[ \\t].*$", "$1");
  }

  private static final Pattern LITERAL = Pattern.compile("\"((?:[^\"\\\\\\n]|\\\\.)*)\"");

  /** The string literals of the code's lines that are not logging (a log line is for the developer). */
  static List<Literal> literals (Source s) {
    List<Literal> out = new ArrayList<>();
    String[] lines = s.lines();
    for (int i = 0; i < lines.length; i++) {
      String l = lines[i];
      if (l.contains("Log.") || l.contains("android.util.Log")) continue;
      Matcher m = LITERAL.matcher(l);
      // a Kotlin template's code (${count(m.episodes)}, $name) is not text
      while (m.find()) out.add(new Literal(s.path, i + 1, l, m.group(1).replaceAll("\\$\\{[^}]*}", "{}").replaceAll("\\$[a-zA-Z_][a-zA-Z0-9_.]*", "{}")));
    }
    return out;
  }

  /** A literal a person reads: words with a space, or a capitalised word ("Entities"); not a key, a path or a tag. */
  static boolean isProse (String text) {
    String t = text.trim();
    return !t.isEmpty() && (t.contains(" ") || t.matches("[A-Z][a-z].*")) && !t.matches("[a-z0-9_./:-]+");
  }

  /** An allowlist's "path | term" pairs; each line must say why. */
  static List<String> allowlist (String name) throws IOException {
    List<String> out = new ArrayList<>();
    for (String line : Files.readAllLines(Paths.get("src/test/resources/guards/" + name), StandardCharsets.UTF_8)) {
      if (line.trim().isEmpty() || line.startsWith("#")) continue;
      String[] f = line.split("\\s*\\|\\s*");
      assertTrue("an allowlist line is path | term | why: " + line, f.length == 3 && !f[2].trim().isEmpty());
      out.add(f[0].trim() + " | " + f[1].trim());
    }
    return out;
  }

  /** Whether [path] | [term] is allowed: by the file, or by every file under a directory ("me/x/" or "me/x/Demo*"). */
  static boolean allowed (List<String> allow, String path, String term) {
    for (String a : allow) {
      int bar = a.indexOf(" | ");
      String p = a.substring(0, bar), t = a.substring(bar + 3);
      if (!t.equals(term) && !t.equals("*")) continue;
      if (p.equals(path)) return true;
      if (p.endsWith("*") && path.startsWith(p.substring(0, p.length() - 1))) return true;
      if (p.endsWith("/") && path.startsWith(p)) return true;
    }
    return false;
  }
}
