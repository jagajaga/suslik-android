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
      for (String text : new String[] {t.text, Markdown.withoutDrawings(source), SusEngine.notificationPreview(info(source))}) {
        assertFalse(f, text.contains("<") && !text.contains("x <- xs") || text.contains("viewBox") || text.contains("```view"));
      }
    }
    assertTrue(Markdown.withoutDrawings(DrawingTest.fixture("sort")).contains("```haskell\nqsort"));
  }

  private static SusModel.MessageInfo info (String text) {
    SusModel.MessageInfo m = new SusModel.MessageInfo();
    m.text = text;
    return m;
  }

  @Test
  public void markdownWithoutDrawings () {
    assertEquals("**a**\n\n[A moon]\n\n- b", Markdown.withoutDrawings("**a**\n\n" + DRAWING + "\n\n- b"));
    assertEquals("a\n\nb", Markdown.withoutDrawings("a\n\n" + UNTITLED + "\n\nb"));
    assertEquals("```md\n~~~view\n```", Markdown.withoutDrawings("```md\n~~~view\n```"));
    assertEquals("x", Markdown.withoutDrawings("x"));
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
}
