package me.jagajaga.suslik.core;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * No hard line breaks in prose: a text view wraps a sentence at whatever width the screen has, so no UI string literal
 * has a "\n" inside a sentence (a lower-case word, a comma or a colon before it and a lower-case word after), and no
 * code cuts prose into lines by a count of characters (the old MemorySources.lines with SHEET_LINE/ROW_LINE: sized for
 * a 360 dp phone, it broke sentences mid-way on every wider screen). Separate parts may still be joined with "\n".
 */
public class UiLineBreaksGuardTest {
  /** A break inside a sentence, as written in a literal. */
  static final Pattern MID_SENTENCE = Pattern.compile("[a-z,;:]\\\\n[a-z]");
  /** Cutting prose into lines by its length. */
  static final Pattern HAND_WRAP = Pattern.compile("\\bSHEET_LINE\\b|\\bROW_LINE\\b|\\blineWidth\\s*\\(|MemorySources\\.lines\\s*\\(|static String lines\\s*\\(String");
  /** Not prose: a protocol's or a file format's own line breaks. */
  static final Pattern NOT_PROSE = Pattern.compile("HTTP/1|\\\\r\\\\n|%PDF|\\bobj\\b|endobj");

  static List<String> findings (UiSources.Source s) {
    List<String> out = new ArrayList<>();
    for (UiSources.Literal l : UiSources.literals(s)) {
      if (NOT_PROSE.matcher(l.text).find()) continue;
      if (MID_SENTENCE.matcher(l.text).find()) out.add("a break inside a sentence: " + l);
    }
    String[] lines = s.lines();
    for (int i = 0; i < lines.length; i++) {
      if (HAND_WRAP.matcher(lines[i]).find()) out.add("prose cut by a character count: " + s.path + ":" + (i + 1) + " " + lines[i].trim());
    }
    return out;
  }

  @Test public void proseIsWrappedByItsTextViewOnly () throws IOException {
    List<String> found = new ArrayList<>();
    for (UiSources.Source s : UiSources.sources()) found.addAll(findings(s));
    assertTrue("hard line breaks in UI text (write the sentence whole; its text view wraps it):\n" + String.join("\n", found), found.isEmpty());
  }

  @Test public void theScanSeesWhatItBans () {
    assertTrue(!findings(new UiSources.Source("x.kt", "val q = \"What goes first under\\nthe AI cap?\"")).isEmpty());
    assertTrue(!findings(new UiSources.Source("x.java", "return lines(text, SHEET_LINE);")).isEmpty());
    assertTrue(!findings(new UiSources.Source("x.kt", "addNote(MemorySources.lines(t, rowLine))")).isEmpty());
    // a new paragraph, separate parts, a protocol: fine
    assertTrue(findings(new UiSources.Source("x.kt", "val q = \"What goes first?\\nA source waits.\" + a + \"\\n\" + b")).isEmpty());
    assertTrue(findings(new UiSources.Source("x.kt", "val h = \"HTTP/1.1 200 OK\\r\\nContent-Type: text/html\"")).isEmpty());
  }
}
