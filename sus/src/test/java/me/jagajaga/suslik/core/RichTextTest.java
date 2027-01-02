package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** Where headings, rules, drawings and sources stand in a message's text, and what everything else reads there. */
public class RichTextTest {
  private static final String DRAWING = "```view\n<title>A moon</title>\n<text>x</text>\n```", UNTITLED = "```view\n<text>x</text>\n```";

  private static String marks (TdApi.FormattedText t) {
    StringBuilder b = new StringBuilder();
    for (RichText.Mark m : RichText.marksOf(t)) {
      if (b.length() > 0) b.append(' ');
      b.append(m.kind).append(m.level > 0 ? String.valueOf(m.level) : "").append('(').append(t.text, m.start, m.end).append(")@").append(m.start);
    }
    return b.toString();
  }

  private static String pills (String markdown) {
    TdApi.FormattedText t = Markdown.parse(markdown);
    List<String> out = new ArrayList<>();
    for (RichText.Mark m : RichText.marksOf(t)) if (m.kind == RichText.Kind.PILL) out.add(t.text.substring(m.start, m.end));
    return String.join(",", out);
  }

  @Test
  public void headingsAndRules () {
    TdApi.FormattedText t = Markdown.parse("# One\n\ntext\n\n## Two\n### Three\n#### Four\n\n---\n\nend");
    assertEquals("One\n\ntext\n\nTwo\n\nThree\nFour\n——————————\n\nend", t.text);
    assertEquals("HEADING1(One)@0 HEADING2(Two)@11 HEADING3(Three)@16 RULE(——————————)@27", marks(t));
    for (TdApi.TextEntity e : t.entities) assertTrue(e.type instanceof TdApi.TextEntityTypeBold); // as before for everyone else
    assertEquals("", marks(Markdown.parse("plain **text**")));
    assertFalse(Markdown.parse("plain") instanceof RichText);
  }

  @Test
  public void aDrawingIsItsTitleInTheText () {
    TdApi.FormattedText t = Markdown.parse("before\n\n" + DRAWING + "\n\nafter");
    assertEquals("before\n\n[A moon]\n\nafter", t.text);
    assertEquals("DRAWING([A moon])@8", marks(t));
    assertEquals(0, t.entities.length);
    assertEquals("[A moon]", Markdown.parse("```svg\n<svg viewBox='0 0 9 9'><title>A moon</title><rect width='1' height='1'/></svg>\n```").text);
    assertEquals("code stays code", "a < b", Markdown.parse("```java\na < b\n```").text);
  }

  @Test
  public void aDrawingWithoutATitleLeavesNothing () {
    TdApi.FormattedText t = Markdown.parse("before\n\n" + UNTITLED + "\n\nafter");
    assertEquals("before\n\nafter", t.text);
    assertEquals("DRAWING()@8", marks(t));
    t = Markdown.parse("before\n\n" + UNTITLED);
    assertEquals("before", t.text);
    assertEquals("DRAWING()@6", marks(t));
    t = Markdown.parse(UNTITLED + "\n\n" + UNTITLED + "\n\n# after\n\n" + DRAWING + "\n\n" + UNTITLED);
    assertEquals("after\n\n[A moon]", t.text);
    assertEquals("DRAWING()@0 DRAWING()@0 HEADING1(after)@0 DRAWING([A moon])@7 DRAWING()@15", marks(t));
    assertEquals("a\n\nb", Markdown.parse("a\n\n```view\n<use/>\n```\n\nb").text);
  }

  @Test
  public void aDrawingInAListOrAQuoteHasItsOwnLine () {
    assertEquals("DRAWING([A moon])@6", marks(Markdown.parse("- one\n  " + DRAWING.replace("\n", "\n  "))));
    assertEquals("DRAWING([A moon])@0", marks(Markdown.parse("> " + DRAWING.replace("\n", "\n> "))));
    TdApi.FormattedText deep = Markdown.parse(">> " + DRAWING.replace("\n", "\n>> "));
    assertEquals("in a quote's quote it stays text", "│ [A moon]", deep.text);
    assertEquals("", marks(deep));
  }

  @Test
  public void everyFixtureReadsWithoutItsCode () {
    for (String f : DrawingTest.FIXTURES) {
      String source = DrawingTest.fixture(f);
      TdApi.FormattedText t = Markdown.parse(source);
      int drawings = 0;
      for (RichText.Mark m : RichText.marksOf(t)) if (m.kind == RichText.Kind.DRAWING) drawings++;
      assertEquals(f, DrawingTest.blocks(source).size(), drawings);
      for (String text : new String[] {t.text, Markdown.readable(source), SusEngine.notificationPreview(info(source))}) {
        assertFalse(f, text.contains("<") && !text.contains("x <- xs") || text.contains("viewBox") || text.contains("```view"));
      }
    }
    assertTrue(Markdown.readable(DrawingTest.fixture("sort")).contains("```haskell\nqsort"));
  }

  private static SusModel.MessageInfo info (String text) {
    SusModel.MessageInfo m = new SusModel.MessageInfo();
    m.text = text;
    return m;
  }

  private static final String LIST = "```view\n<title>Week</title><col><text>THIS WEEK</text>"
    + "<row><col><text>5</text><text>Tue</text></col><icon name='video'/><col><text>**Call** with Ann</text><text>30 minutes</text></col></row>"
    + "<grid cols='2'><text>a</text><text>1</text><text>b</text><text>2</text></grid>"
    + "<grid cols='2'><col><text>Left</text><text>one</text></col><col><text>Right</text><text>two</text></col></grid>"
    + "<row><col><text>x1</text><text>x2</text><text>x3</text><text>x4</text></col><text>y</text></row>"
    + "<grid cols='2'><row fill='card'><icon name='bus'/><text>Bus</text><text>7:40</text></row><row fill='card'><text>Sunny</text><text>16</text></row></grid>"
    + "<row><col fill='card'><text>Up</text><text>640</text></col><col fill='card'><text>Long</text><text>5 h</text></col></row>"
    + "<svg viewBox='0 0 99 9'><text x='1' y='5'>Mark</text></svg></col>\n```";
  private static final String WORDS = "THIS WEEK\n5 · Tue · Call with Ann · 30 minutes\na · 1\nb · 2\nLeft · one\nRight · two\nx1\nx2\nx3\nx4\ny\nBus · 7:40\nSunny · 16\nUp · 640\nLong · 5 h\nMark";

  @Test
  public void aDrawingIsCopiedAsItsWords () {
    TdApi.FormattedText t = Markdown.parse("before\n\n" + LIST + "\n\nafter");
    assertEquals("before\n\n" + WORDS + "\n\nafter", RichText.copy(t, 0, t.text.length()));
    assertEquals("after", RichText.copy(t, t.text.indexOf("after"), t.text.length()));
    t = Markdown.parse("before\n\n" + LIST.replace("<title>Week</title>", "") + "\n\nafter");
    assertEquals("without a title too", "before\n\n" + WORDS + "\n\nafter", RichText.copy(t, 0, t.text.length()));
    t = Markdown.parse("```svg\n<svg viewBox='0 0 9 9'><title>A moon</title><rect width='1' height='1'/></svg>\n```");
    assertEquals("one without words is its title", "[A moon]", RichText.copy(t, 0, t.text.length()));
    assertEquals("before\n\n" + WORDS.replace("\n", "  \n") + "\n\nafter", Markdown.readable("before\n\n" + LIST + "\n\nafter"));
  }

  @Test
  public void markdownWithoutDrawings () {
    assertEquals("**a**\n\nx\n\n- b", Markdown.readable("**a**\n\n" + DRAWING + "\n\n- b"));
    assertEquals("a\n\nx\n\nb", Markdown.readable("a\n\n" + UNTITLED + "\n\nb"));
    assertEquals("```md\n~~~view\n```", Markdown.readable("```md\n~~~view\n```"));
    assertEquals("x", Markdown.readable("x"));
    assertEquals("Drawing", SusEngine.notificationPreview(info(UNTITLED)));
  }

  @Test
  public void whatIsBeingWrittenNeverShowsItsCode () {
    for (String f : DrawingTest.FIXTURES) {
      String source = DrawingTest.fixture(f);
      int from = source.indexOf("```view") - 20, to = source.indexOf("\n```", from + 30) + 30;
      for (int cut = Math.max(0, from); cut <= Math.min(to, source.length()); cut++) {
        String text = Markdown.parse(source.substring(0, cut), true).text;
        String tail = text.substring(Math.max(0, text.length() - 60));
        assertFalse(f + " at " + cut + ": " + tail, text.contains("`") || text.contains("<") || text.contains("view"));
      }
    }
  }

  @Test
  public void aLinkWaitsForItsAddress () {
    String s = "Done. [Habr](https://habr.com/a) Next";
    for (int cut = 6; cut < s.indexOf(")") + 1; cut++) assertEquals("at " + cut, "Done.", Markdown.parse(s.substring(0, cut), true).text);
    assertEquals("Done. Habr", Markdown.parse(s.substring(0, s.indexOf(")") + 1), true).text);
    assertEquals("as it is when nothing more comes", "Done. [Habr](https://ha", Markdown.parse("Done. [Habr](https://ha").text);
    assertEquals("x[0] is", Markdown.parse("x[0] is", true).text);
  }

  @Test
  public void sourcesStandAfterASentence () {
    assertEquals("Habr", pills("It is so. [Habr](https://habr.com/1)"));
    assertEquals("A,B", pills("It is so! [A](https://a.org) [B](https://b.org)\n\nNext."));
    assertEquals("A", pills("It is so. [A](https://a.org) The next one."));
    assertEquals("A", pills("- an item… [A](https://a.org)"));
    assertEquals("A", pills("He said \"no.\" [A](https://a.org)"));
  }

  @Test
  public void otherLinksStayLinks () {
    assertEquals("", pills("See [the docs](https://a.org) for more."));
    assertEquals("", pills("Done. [The docs](https://a.org) say more."));
    assertEquals("", pills("Done. [The docs](https://a.org)."));
    assertEquals("", pills("[A](https://a.org)"));
    assertEquals("", pills("1. [A](https://a.org)\n2. [B](https://b.org)"));
    assertEquals("", pills("Done. [A](http://a.org)"));
    assertEquals("", pills("Done. [A](suslik://chat/1)"));
    assertEquals("", pills("Done. [A text that is much longer than forty letters](https://a.org)"));
    assertEquals("", pills("Done. https://a.org"));
  }

  @Test
  public void marksGoOnWithACardsText () {
    TdApi.FormattedText t = Markdown.parse("# A\n\n" + DRAWING);
    TdApi.FormattedText longer = RichText.carry(t, new TdApi.FormattedText(t.text + "\n\ncard", t.entities));
    assertEquals(marks(t), marks(longer));
    assertTrue(RichText.sameMarks(t, longer));
    assertSame(t.getClass(), longer.getClass());
  }

  @Test
  public void aScreenReaderHearsWhatIsDrawn () {
    assertEquals("before\n\nA moon. Full\n\nafter", RichText.spoken(Markdown.parse("before\n\n```view\n<title>A moon</title><text>Full</text>\n```\n\nafter")));
    assertEquals("before\n\nFull\nafter", RichText.spoken(Markdown.parse("before\n\n```view\n<text>Full</text>\n```\n\nafter")));
    assertEquals("a\n\n\n\nb", RichText.spoken(Markdown.parse("a\n\n---\n\nb")));
    assertEquals("plain", RichText.spoken(Markdown.parse("plain")));
  }

  @Test
  public void drawingsAreReadAheadOnce () {
    java.util.List<String> read = new java.util.ArrayList<>();
    Drawing.setAhead(d -> read.add(d.title));
    try {
      Markdown.parse(DRAWING + "\n\nand\n\n" + UNTITLED + "\n\n```view\n<use/>\n```");
    } finally {
      Drawing.setAhead(null);
    }
    assertEquals(java.util.Arrays.asList("A moon", ""), read);
  }

  @Test
  public void aGrowingDrawingIsNotTheSameText () {
    String s = "```view\n<title>A</title><box h='5' fill='red'/>";
    TdApi.FormattedText a = Markdown.parse(s, true), b = Markdown.parse(s + "<box h='5' fill='red'/>", true);
    assertEquals(a.text, b.text);
    assertFalse(RichText.sameMarks(a, b));
    assertTrue(RichText.sameMarks(Markdown.parse(DRAWING), Markdown.parse(DRAWING)));
  }

  // -------------------------------------------------------------------------------------------
  // Tables, code, check boxes

  private static RichText.Mark only (TdApi.FormattedText t, RichText.Kind kind) {
    RichText.Mark found = null;
    for (RichText.Mark m : RichText.marksOf(t)) {
      if (m.kind != kind) continue;
      assertTrue("one " + kind, found == null);
      found = m;
    }
    assertTrue("a " + kind + " in " + marks(t), found != null);
    return found;
  }

  private static String cells (TdApi.FormattedText t) {
    RichText.Mark m = only(t, RichText.Kind.TABLE);
    StringBuilder b = new StringBuilder();
    for (int r = 0; r < m.table.rows(); r++) {
      if (r > 0) b.append('\n');
      for (int c = 0; c < m.table.columns; c++) b.append('(').append(t.text, m.start + m.table.start(r, c), m.start + m.table.end(r, c)).append(')');
    }
    return b.toString();
  }

  @Test
  public void aTableKnowsItsCells () {
    TdApi.FormattedText t = Markdown.parse("Before\n\n| Что | 🟢 **Итог** | n |\n|:---|:---:|---:|\n| [a](https://a.org) b |  | 1<br>2 |\n| x \\| y | `c` |\n\nAfter");
    assertEquals("(Что)(🟢 Итог)(n)\n(a b)(\u00a0)(1\n2)\n(x | y)(c)(\u00a0)", cells(t));
    RichText.Table table = only(t, RichText.Kind.TABLE).table;
    assertEquals("[-1, 0, 1]", java.util.Arrays.toString(table.aligns));
    assertEquals("| Что | 🟢 **Итог** | n |\n| --- | :---: | ---: |\n| [a](https://a.org) b |  | 1<br>2 |\n| x \\| y | `c` |  |", table.markdown);
    for (TdApi.TextEntity e : t.entities) assertFalse("no monospace", e.type instanceof TdApi.TextEntityTypePre);
    assertEquals("in a list", "(a)(b)\n(1)(2)", cells(Markdown.parse("- item\n\n  | a | b |\n  |---|---|\n  | 1 | 2 |")));
    assertEquals("in a quote", "(a)(b)\n(1)(2)", cells(Markdown.parse("> | a | b |\n> |---|---|\n> | 1 | 2 |")));
    assertEquals("details in a cell are words", "(a)(b)\n(Why: because)(2)", cells(Markdown.parse("| a | b |\n|---|---|\n| <details><summary>Why</summary>because</details> | 2 |")));
  }

  @Test
  public void aTableIsCopiedAsMarkdownAndReadRowByRow () {
    TdApi.FormattedText t = Markdown.parse("Here:\n\n| a | b |\n|---|---|\n| 1 | 2 |\n\nEnd");
    assertEquals("Here:\n\n| a | b |\n| --- | --- |\n| 1 | 2 |\n\nEnd", RichText.copy(t, 0, t.text.length()));
    assertEquals("a part is what is selected", "b\n1", RichText.copy(t, t.text.indexOf('b'), t.text.indexOf('1') + 1));
    assertEquals("Here:\n\na, b\n1, 2\n\nEnd", RichText.spoken(t));
  }

  @Test
  public void aTableShowsNoPipesWhileItIsWritten () {
    String s = "Here:\n\n| One | Two |\n|:---|---:|\n| 1 | 2 |\n";
    for (int cut = 0; cut <= s.length(); cut++) {
      String text = Markdown.parse(s.substring(0, cut), true).text;
      assertFalse("at " + cut + ": " + text, text.contains("|") || text.contains("---"));
    }
    assertEquals("| One", Markdown.parse("| One").text);
  }

  @Test
  public void codeKnowsItsLanguage () {
    TdApi.FormattedText t = Markdown.parse("a\n\n```bash title\nls\n\nls -la\n```\n\n```\n" + "x".repeat(200) + "\n```\n\n    indented");
    assertEquals("CODE(ls\n\nls -la)@3 CODE(" + "x".repeat(200) + ")@15 CODE(indented)@217", marks(t));
    assertEquals("bash", RichText.marksOf(t).get(0).language());
    assertEquals("", RichText.marksOf(t).get(1).language());
  }

  @Test
  public void checkBoxesAreMarked () {
    TdApi.FormattedText t = Markdown.parse("- [x] one\n- [ ] two\n  - [x] three\n\n1. [ ] four");
    assertEquals("☑ one\n☐ two\n\u00a0\u00a0☑ three\n\n1. ☐ four", t.text);
    assertEquals("CHECK1(☑)@0 CHECK(☐)@6 CHECK1(☑)@14 CHECK(☐)@26", marks(t));
    assertEquals("typed, not a list", "", marks(Markdown.parse("☑ one ☐")));
  }

  // -------------------------------------------------------------------------------------------
  // Details

  /** What details in {@code t} say and hide, "+" before those that start open. */
  private static String details (TdApi.FormattedText t) {
    StringBuilder b = new StringBuilder();
    for (RichText.Mark m : RichText.marksOf(t)) {
      if (m.kind != RichText.Kind.DETAILS) continue;
      if (b.length() > 0) b.append(' ');
      b.append(m.startsOpen() ? "+" : "").append('[').append(t.text, m.start, m.summaryEnd()).append('|').append(t.text.substring(m.summaryEnd(), m.end).replaceFirst("^\n\n", "")).append(']');
    }
    return b.toString();
  }

  private static String details (String source) {
    return details(Markdown.parse(source));
  }

  @Test
  public void detailsAreASummaryAndWhatItHides () {
    String source = "Before\n\n<details>\n<summary>Почему <b>так</b></summary>\n\nОдин **два**\n\n- a\n- b\n\n| x | y |\n|---|---|\n| 1 | 2 |\n\n```js\nlet a = 1\n```\n\n</details>\n\nAfter";
    TdApi.FormattedText t = Markdown.parse(source);
    assertEquals("Before\n\nПочему так\n\nОдин два\n\n• a\n• b\n\nx  y\n1  2\n\nlet a = 1\n\nAfter", t.text);
    assertEquals("[Почему так|Один два\n\n• a\n• b\n\nx  y\n1  2\n\nlet a = 1]", details(t));
    assertEquals("(x)(y)\n(1)(2)", cells(t));
    assertEquals("js", only(t, RichText.Kind.CODE).language());
  }

  @Test
  public void detailsAreReadHoweverTheyAreWritten () {
    assertEquals("[S|B]", details("<details><summary>S</summary>B</details>"));
    assertEquals("[S|B]", details("<details><summary>S</summary>\nB\n</details>"));
    assertEquals("[S|B]", details("<DETAILS open>\n<Summary class=\"a\">\n S\n</Summary>\nB</DETAILS>"));
    assertEquals("[S T|B]", details("<details>\n<summary><h3>S</h3>\nT</summary>\n\nB\n\n</details>"));
    assertEquals("[Details|B]", details("<details>\n\nB\n\n</details>"));
    assertEquals("[S|]", details("<details><summary>S</summary></details>"));
    assertEquals("[a < b|B]", details("<details><summary><code>a &lt; b</code></summary>B</details>"));
    assertEquals("[S|B] [T|C]", details("<details><summary>S</summary>B</details>\n<details><summary>T</summary>C</details>"));
    assertEquals("[S|B] [T|C]", details("<details><summary>S</summary>B</details><details><summary>T</summary>C</details>"));
    TdApi.FormattedText t = Markdown.parse("<details><summary>S</summary>B</details> after");
    assertEquals("S\n\nB\n\nafter", t.text);
    assertEquals("[S|B]", details(t));
  }

  @Test
  public void detailsInDetailsInAListAndInAQuote () {
    assertEquals("[S|B\n\nT\n\nC\n\nD] [T|C]", details("<details>\n<summary>S</summary>\n\nB\n\n<details>\n<summary>T</summary>\n\nC\n\n</details>\n\nD\n\n</details>"));
    TdApi.FormattedText t = Markdown.parse("- one\n  <details>\n  <summary>S</summary>\n\n  B\n\n  </details>\n- two");
    assertEquals("[S|B]", details(t));
    assertTrue(t.text, t.text.startsWith("• one\n") && t.text.endsWith("\n• two"));
    assertEquals("[S|B\nC]", details("> <details>\n> <summary>S</summary>\n>\n> B\n> C\n>\n> </details>\n>\n> after"));
    assertEquals("a list within that ends with them", "[S|• a\n• b]", details("<details><summary>S</summary>\n\n- a\n- b\n</details>\n\nafter"));
  }

  @Test
  public void unclosedDetailsBreakNothing () {
    String source = "Before\n\n<details>\n<summary>S</summary>\n\nB\n\n## Next\n\n- a";
    TdApi.FormattedText t = Markdown.parse(source);
    assertEquals("Before\n\nS\n\nB\n\nNext\n\n• a", t.text);
    assertEquals("it may hold the rest of the answer", "+[S|B\n\nNext\n\n• a]", details(t));
    assertEquals("+[S|B]", details("<details><summary>S\n\nB"));
    assertEquals("only spoken of", "<details>\nhides text", Markdown.parse("<details> \nhides text").text);
    assertEquals("", details("<details> \nhides text"));
    assertEquals("a\n\n</details>", Markdown.parse("a\n\n</details>").text);
    assertEquals("<summary>a</summary>", Markdown.parse("<summary>a</summary>").text);
    assertEquals("The <details> tag and </details> too", Markdown.parse("The <details> tag and </details> too").text);
  }

  @Test
  public void detailsInCodeStayCode () {
    String code = "<details>\n<summary>S</summary>\nB\n</details>";
    TdApi.FormattedText t = Markdown.parse("```html\n" + code + "\n```");
    assertEquals(code, t.text);
    assertEquals("CODE(" + code + ")@0", marks(t));
    assertEquals("Use <details> and </details>", Markdown.parse("Use `<details>` and `</details>`").text);
    assertEquals("<details> hides", Markdown.parse("`<details>` hides").text);
    assertEquals("[S|</details> ends it]", details("<details><summary>S</summary>\n\n`</details>` ends it\n\n</details>"));
    assertEquals("[S|" + code + "]", details("<details><summary>S</summary>\n\n```\n" + code + "\n```\n\n</details>"));
    assertEquals("<details>", Markdown.parse("\\<details>").text);
  }

  @Test
  public void detailsShowNoTagsWhileTheyAreWritten () {
    String s = "Before\n\n<details open>\n<summary>The <b>bold</b> why</summary>\n\nOne two\n\n- a\n- b\n\n</details>\n\nAfter <b";
    for (int cut = 0; cut < s.indexOf("After"); cut++) {
      TdApi.FormattedText t = Markdown.parse(s.substring(0, cut), true);
      assertFalse("at " + cut + ": " + t.text, t.text.contains("<") || t.text.contains(">") || t.text.contains("summary"));
      assertFalse("closed while it grows, at " + cut, details(t).contains("+"));
    }
    String inline = "<details><summary>S</summary>B</details>";
    for (int cut = 0; cut <= inline.length(); cut++) assertFalse("at " + cut, Markdown.parse(inline.substring(0, cut), true).text.contains("<"));
    assertEquals("[S|B]", details(Markdown.parse("<details><summary>S</summary>B", true)));
    assertEquals("a < b", Markdown.parse("a < b", true).text);
  }

  @Test
  public void aDrawingInDetailsStaysInThem () {
    assertEquals("[S|[Drawing]]", details("<details><summary>S</summary>\n\n" + UNTITLED + "\n\n</details>\n\nafter"));
    assertEquals("[S|B]", details(Markdown.parse(UNTITLED + "\n\n<details><summary>S</summary>\n\nB\n\n</details>\n\n" + UNTITLED)));
  }

  @Test
  public void markdownForOthersHasNoTags () {
    assertEquals("a\n\n**Why so**\n\nB\n\nc", Markdown.readable("a\n\n<details>\n<summary>Why <b>so</b></summary>\n\nB\n\n</details>\n\nc"));
    assertEquals("`<details>` x", Markdown.readable("`<details>` x"));
    assertEquals("```\n<details><summary>S</summary></details>\n```", Markdown.readable("```\n<details><summary>S</summary></details>\n```"));
    assertEquals("**S**\n\n```\n<summary>\n```", Markdown.readable("<details><summary>S</summary>\n\n```\n<summary>\n```\n\n</details>"));
  }

  @Test
  public void equalBlocksAreTheSame () {
    String s = "<details><summary>S</summary>\n\n| a | b |\n|---|---|\n| 1 | 2 |\n\n</details>\n\n```js\nx\n```";
    assertTrue(RichText.sameMarks(Markdown.parse(s), Markdown.parse(s)));
    assertFalse(RichText.sameMarks(Markdown.parse(s), Markdown.parse(s.replace("js", "ts"))));
    assertFalse(RichText.sameMarks(Markdown.parse(s), Markdown.parse(s.replace("|---|---|", "|---|--:|"))));
  }

  @Test
  public void viewPayloadRejectsGarbage () {
    assertEquals(null, Markdown.viewPayload("!!!not base64"));
    assertEquals("a | б", Markdown.viewPayload(Markdown.viewLink("table", "a | б").split("d=")[1]));
  }

  /** What is sent is the text's characters alone: a table, code and details go as they were typed, the rest as before. */
  @Test public void typedBlocksAreSentAsWritten () {
    for (String typed : new String[] {"look:\n\n| a | b |\n|---|---|\n| 1 | 2 |", "```sh\nls -la\n```", "<details><summary>Why</summary>\n\nbody\n</details>"}) {
      assertEquals(typed, sent(typed));
    }
    assertEquals("bold and \u2022", sent("**bold** and \u2022"));
  }

  private static String sent (String typed) {
    return ((TdApi.FormattedText) SyncFunctions.execute(new TdApi.ParseMarkdown(new TdApi.FormattedText(typed, new TdApi.TextEntity[0])))).text;
  }
}
