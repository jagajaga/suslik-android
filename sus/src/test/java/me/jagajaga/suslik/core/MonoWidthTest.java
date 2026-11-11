package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.drinkless.tdlib.TdApi;
import org.junit.After;
import org.junit.Test;

/**
 * Tables and code blocks follow the bubble's real width ({@link Markdown#monoColumns()}, measured by the app at the
 * chat font size): owner, 2026-11-11, "fix monospace things, they always поехавшие".
 */
public class MonoWidthTest {
  private static final String TRIP = "| Dates | Where | Bookings |\n|---|---|---|\n"
    + "| Apr 12–15 | Pinecrest Bay | your normal hours, local time |\n"
    + "| Apr 16 | flying to Elmora | blocked |\n"
    + "| Apr 18–20 | conflict | blocked |";

  @After
  public void reset () {
    Markdown.setMonoColumns(Markdown.TABLE_WIDTH);
    Markdown.setMonoMeasure(null);
  }

  @Test
  public void codeIsClippedAtTheWidthTheAppMeasures () {
    // On the phone "▶" is drawn as an emoji image about 2.4 characters wide: the app's measure says 3.
    Markdown.setMonoMeasure(line -> line.length() + 2 * (int) line.chars().filter(c -> c == '\u25B6').count());
    Markdown.setMonoColumns(20);
    String diagram = "| a | ─▶ | b | ─▶ | cc |"; // 22 chars, 26 cells as drawn
    TdApi.FormattedText t = Markdown.parse("```\n" + diagram + "\nshort\n```");
    String first = t.text.split("\n")[0];
    assertTrue(first, first.endsWith("…"));
    assertTrue(first + " is " + Markdown.width(first) + " cells", Markdown.width(first) <= 20);
    assertEquals("| a | ─▶ | b | ─…", first);
    assertTrue(t.text.contains(Markdown.FULL_WIDTH));
  }

  private static boolean hasPre (TdApi.FormattedText t) {
    for (TdApi.TextEntity e : t.entities) if (e.type instanceof TdApi.TextEntityTypePre) return true;
    return false;
  }

  @Test
  public void theTripTableStacksOnAPhoneAndIsATableWhenItFits () {
    Markdown.setMonoColumns(36); // a phone bubble at the default size
    TdApi.FormattedText phone = Markdown.parse(TRIP);
    assertFalse("no monospace block on a phone", hasPre(phone));
    assertTrue(phone.text, phone.text.startsWith("Apr 12–15\nWhere: Pinecrest Bay\nBookings: your normal hours, local time\n\nApr 16\n"));
    assertTrue(phone.text.endsWith(Markdown.OPEN_TABLE));

    int natural = "Apr 12–15".length() + 2 + "flying to Elmora".length() + 2 + "your normal hours, local time".length();
    Markdown.setMonoColumns(natural);
    TdApi.FormattedText wide = Markdown.parse(TRIP);
    assertTrue("a table when it fits exactly", hasPre(wide));
    for (String line : wide.text.split("\n")) assertTrue(line, Markdown.width(line) <= natural);
    assertEquals("Apr 12–15  Pinecrest Bay     your normal hours, local time", wide.text.split("\n")[2]);

    Markdown.setMonoColumns(natural - 1);
    assertFalse("one column short: stacked, never wrapped cells", hasPre(Markdown.parse(TRIP)));
  }

  @Test
  public void codeIsNeverWrappedAndAWideLineOpensFullWidth () {
    Markdown.setMonoColumns(20);
    String src = "```\nshort\n┌──────────────────────────────┐\n│ a diagram wider than twenty │\n```";
    TdApi.FormattedText t = Markdown.parse(src);
    String[] lines = t.text.split("\n");
    assertEquals("short", lines[0]);
    assertEquals(20, Markdown.width(lines[1]));
    assertTrue(lines[1], lines[1].endsWith("…"));
    assertEquals(Markdown.FULL_WIDTH, lines[3]);
    TdApi.TextEntity link = null;
    for (TdApi.TextEntity e : t.entities) if (e.type instanceof TdApi.TextEntityTypeTextUrl) link = e;
    String url = ((TdApi.TextEntityTypeTextUrl) link.type).url;
    assertTrue(url, url.startsWith("suslik://view/code?d="));
    assertEquals("short\n┌──────────────────────────────┐\n│ a diagram wider than twenty │", Markdown.viewPayload(url.substring(url.indexOf("d=") + 2)));
    // The pre entity covers only the code, not the link line.
    for (TdApi.TextEntity e : t.entities) {
      if (e.type instanceof TdApi.TextEntityTypePre) assertFalse(t.text.substring(e.offset, e.offset + e.length).contains(Markdown.FULL_WIDTH));
    }
  }

  @Test
  public void codeThatFitsIsUntouched () {
    Markdown.setMonoColumns(40);
    TdApi.FormattedText t = Markdown.parse("```python\nprint('hi')\n```");
    assertEquals("print('hi')", t.text);
    assertEquals(1, t.entities.length);
  }

  @Test
  public void widthChangesAreReported () {
    Markdown.setMonoColumns(36);
    assertFalse(Markdown.setMonoColumns(36));
    assertTrue(Markdown.setMonoColumns(48));
    assertEquals(48, Markdown.monoColumns());
    assertTrue(Markdown.setMonoColumns(3));
    assertEquals("clamped to a sane minimum", 16, Markdown.monoColumns());
  }

  @Test
  public void viewPayloadRejectsGarbage () {
    assertEquals(null, Markdown.viewPayload("!!!not base64"));
  }

  @Test
  public void copyingACutCodeLineGivesTheWholeLine () {
    Markdown.setMonoColumns(20);
    String full = "[12:01:07] gradle :app:assembleRelease --no-daemon";
    String source = "Log:\n\n```\n" + full + "\nOK\n```";
    String shown = Markdown.parse(source).text;
    int at = shown.indexOf("[12:01:07]");
    int lineEnd = shown.indexOf('\n', at);
    assertTrue(shown.substring(at, lineEnd), shown.substring(at, lineEnd).endsWith("…"));
    // The cut line alone (as a long press on it selects), through its "…".
    assertEquals(full, Markdown.copyText(source, shown, at, lineEnd));
    // Its start only: the same characters as shown.
    assertEquals("[12:01:07]", Markdown.copyText(source, shown, at, at + 10));
    // The whole message: the line whole, the "Full width" link left out.
    assertEquals("Log:\n\n" + full + "\nOK", Markdown.copyText(source, shown, 0, shown.length()));
  }

  @Test
  public void copyingAStackedTableGivesItsMarkdown () {
    Markdown.setMonoColumns(36);
    String source = "Here:\n\n" + TRIP + "\n\nThat's all.";
    String shown = Markdown.parse(source).text;
    int in = shown.indexOf("flying to Elmora");
    String part = Markdown.copyText(source, shown, in, in + 6);
    assertTrue(part, part.startsWith("| Dates | Where | Bookings |\n"));
    assertTrue(part, part.contains("| Apr 16 | flying to Elmora | blocked |"));
    assertFalse(part, part.contains(Markdown.OPEN_TABLE));
    String all = Markdown.copyText(source, shown, 0, shown.length());
    assertTrue(all, all.startsWith("Here:\n\n| Dates |"));
    assertTrue(all, all.endsWith("|\n\nThat's all."));
  }

  @Test
  public void copyingFallsBackToTheShownTextWhenItNoLongerMatches () {
    Markdown.setMonoColumns(20);
    assertEquals("old", Markdown.copyText("```\nsomething else entirely here\n```", "old text", 0, 3));
    assertEquals("old", Markdown.copyText(null, "old text", 0, 3));
  }
}
