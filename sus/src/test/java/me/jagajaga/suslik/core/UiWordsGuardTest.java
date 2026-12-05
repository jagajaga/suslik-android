package me.jagajaga.suslik.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Plain words: no internal name reaches a screen. Every prose string literal in app me/jagajaga/suslik and sus core is
 * checked for the words below (the store's and the runtime's names, codes and file names); an exception is a line of
 * src/test/resources/guards/ui-words-allowlist.txt that says why (a term the user really meets, demo data that
 * mirrors the server's own text).
 */
public class UiWordsGuardTest {
  private static final String ALLOW = "ui-words-allowlist.txt";

  /** Each banned term, as the allowlist names it, and how it is found in a literal. */
  static final Map<String, Pattern> TERMS = new LinkedHashMap<>();
  static {
    int i = Pattern.CASE_INSENSITIVE;
    TERMS.put("namespace", Pattern.compile("\\bnamespaces?\\b", i));
    TERMS.put("episode", Pattern.compile("\\bepisodes?\\b", i));
    TERMS.put("as written", Pattern.compile("\\bas written\\b", i));
    TERMS.put("manual", Pattern.compile("^\\s*manual\\s*$|\\bmanual\\b(?! (backup|export|install|step))", i));
    TERMS.put("the graph", Pattern.compile("\\bthe graph\\b|\\bin graph\\b", i));
    TERMS.put("entities", Pattern.compile("\\bentit(y|ies)\\b", i));
    TERMS.put("HTTP code", Pattern.compile("\\bHTTP ?\\d|^HTTP ?$"));
    TERMS.put("status code", Pattern.compile("\\bstatus \\d|^\\s*Error ?$|\\bError \\d", i));
    TERMS.put("exception", Pattern.compile("Exception\\b|\\b[A-Z][a-z]+[A-Z][A-Za-z]*Error\\b"));
    TERMS.put("cx_", Pattern.compile("\\bcx[_-][a-z]"));
    TERMS.put("file name", Pattern.compile("\\b[\\w-]+\\.(py|json|ya?ml|toml)\\b"));
    TERMS.put("container", Pattern.compile("\\bcontainers?\\b", i));
    TERMS.put("systemd", Pattern.compile("\\bsystemd\\b|\\bsystemctl\\b", i));
    TERMS.put("watermark", Pattern.compile("\\bwatermarks?\\b", i));
    TERMS.put("feeder", Pattern.compile("\\bfeeders?\\b", i));
    TERMS.put("MCP", Pattern.compile("\\bMCP\\b"));
  }

  /** "path | term" for each banned term in a prose literal of [source]'s code. */
  static List<String> findings (UiSources.Source s, List<UiSources.Literal> where) {
    List<String> out = new ArrayList<>();
    for (UiSources.Literal l : UiSources.literals(s)) {
      if (!UiSources.isProse(l.text) && !l.text.matches("(HTTP|Error) ?")) continue;
      for (Map.Entry<String, Pattern> t : TERMS.entrySet()) {
        if (t.getValue().matcher(l.text).find()) {
          out.add(s.path + " | " + t.getKey());
          if (where != null) where.add(l);
        }
      }
    }
    return out;
  }

  @Test public void noInternalNamesOnScreen () throws IOException {
    List<String> allow = UiSources.allowlist(ALLOW), found = new ArrayList<>();
    for (UiSources.Source s : UiSources.sources()) {
      List<UiSources.Literal> where = new ArrayList<>();
      List<String> f = findings(s, where);
      for (int k = 0; k < f.size(); k++) {
        String term = f.get(k).substring(f.get(k).indexOf(" | ") + 3);
        if (!UiSources.allowed(allow, s.path, term)) found.add("[" + term + "] " + where.get(k));
      }
    }
    assertTrue("internal words in UI text (say it plainly; a term the user really meets goes in src/test/resources/guards/"
      + ALLOW + " with why):\n" + String.join("\n", found), found.isEmpty());
  }

  @Test public void theAllowlistHasNoStaleLines () throws IOException {
    List<String> live = new ArrayList<>();
    for (UiSources.Source s : UiSources.sources()) live.addAll(findings(s, null));
    List<String> stale = new ArrayList<>();
    for (String a : UiSources.allowlist(ALLOW)) {
      boolean used = false;
      for (String l : live) {
        int bar = l.indexOf(" | ");
        used |= UiSources.allowed(java.util.Collections.singletonList(a), l.substring(0, bar), l.substring(bar + 3));
      }
      if (!used) stale.add(a);
    }
    assertTrue("allowlist lines that excuse nothing any more (remove them): " + stale, stale.isEmpty());
  }

  @Test public void theScanSeesWhatItBans () {
    UiSources.Source s = new UiSources.Source("x.kt", UiSources.code(String.join("\n",
      "val a = \"Other namespaces\"",
      "val b = \"Entities\"",
      "val c = \"in the graph: 3\"",
      "val d = \"HTTP \" + code",
      "/** \"Episodes\" in a comment is fine */",
      "val e = \"namespace\"")));
    List<String> f = findings(s, null);
    assertTrue(f.toString(), f.contains("x.kt | namespace") && f.contains("x.kt | entities") && f.contains("x.kt | the graph") && f.contains("x.kt | HTTP code"));
    assertFalse("a comment and a bare key are not UI text: " + f, f.contains("x.kt | episode"));
    assertTrue(f.toString(), f.size() == 4);
  }
}
