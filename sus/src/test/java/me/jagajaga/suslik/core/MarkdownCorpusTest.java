package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * A Markdown corpus (CommonMark + GFM as bots and people write it): exact plain text and entity
 * spans for representative inputs, and the TDLib entity invariants checked for every input.
 */
public class MarkdownCorpusTest {
  private static final String NB = " ";

  // -------------------------------------------------------------------------------------------
  // Helpers

  /** Renders, checks well-formedness, and compares text and entities ("Type offset+length"). */
  private static TdApi.FormattedText check (String source, String text, String... entities) {
    TdApi.FormattedText t = Markdown.parse(source);
    assertWellFormed(source, t);
    assertEquals("text of: " + source, text, t.text);
    assertEquals("entities of: " + source, Arrays.asList(entities), describe(t));
    return t;
  }

  static List<String> describe (TdApi.FormattedText t) {
    List<String> out = new ArrayList<>();
    for (TdApi.TextEntity e : t.entities) {
      String type = e.type.getClass().getSimpleName().replace("TextEntityType", "");
      if (e.type instanceof TdApi.TextEntityTypeTextUrl) type += "(" + ((TdApi.TextEntityTypeTextUrl) e.type).url + ")";
      if (e.type instanceof TdApi.TextEntityTypePreCode) type += "(" + ((TdApi.TextEntityTypePreCode) e.type).language + ")";
      out.add(type + " " + e.offset + "+" + e.length);
    }
    return out;
  }

  private static boolean isPre (TdApi.TextEntityType t) {
    return t instanceof TdApi.TextEntityTypePre || t instanceof TdApi.TextEntityTypePreCode;
  }

  private static boolean isLink (TdApi.TextEntityType t) {
    return t instanceof TdApi.TextEntityTypeUrl || t instanceof TdApi.TextEntityTypeTextUrl || t instanceof TdApi.TextEntityTypeEmailAddress;
  }

  /**
   * TDLib's rules: within bounds, non-empty, sorted, properly nested (never crossing), nothing
   * inside Pre/PreCode/Code, no quote inside a quote, no link inside a link, Pre only at top level
   * or directly in a quote, and no offset splitting a surrogate pair.
   */
  static void assertWellFormed (String source, TdApi.FormattedText t) {
    String s = t.text;
    TdApi.TextEntity[] es = t.entities;
    for (int i = 0; i < es.length; i++) {
      TdApi.TextEntity e = es[i];
      String where = "entity " + i + " of: " + source;
      assertTrue("empty " + where, e.length > 0);
      assertTrue("out of bounds " + where, e.offset >= 0 && e.offset + e.length <= s.length());
      assertFalse("splits surrogate pair " + where, splitsPair(s, e.offset) || splitsPair(s, e.offset + e.length));
      if (i > 0) {
        TdApi.TextEntity p = es[i - 1];
        assertTrue("unsorted " + where, p.offset < e.offset || (p.offset == e.offset && p.length >= e.length));
      }
    }
    for (int i = 0; i < es.length; i++) {
      for (int j = 0; j < es.length; j++) {
        if (i == j) continue;
        TdApi.TextEntity a = es[i], b = es[j];
        int ae = a.offset + a.length, be = b.offset + b.length;
        if (ae <= b.offset || be <= a.offset) continue;
        boolean aInB = b.offset <= a.offset && ae <= be;
        boolean bInA = a.offset <= b.offset && be <= ae;
        String pair = describe(t).get(i) + " / " + describe(t).get(j) + " in: " + source;
        assertTrue("crossing entities " + pair, aInB || bInA);
        if (aInB && !(bInA && i < j)) {
          // a is inside b (for identical spans, only check one direction)
          TdApi.TextEntityType outer = b.type, inner = a.type;
          if (bInA) continue; // same span: harmless pairs like Bold+Italic, Bold+TextUrl
          assertFalse("entity inside code " + pair, isPre(outer) || outer instanceof TdApi.TextEntityTypeCode);
          assertFalse("quote in quote " + pair, inner instanceof TdApi.TextEntityTypeBlockQuote && outer instanceof TdApi.TextEntityTypeBlockQuote);
          assertFalse("link in link " + pair, isLink(inner) && isLink(outer));
          if (isPre(inner)) {
            assertTrue("pre inside " + pair, outer instanceof TdApi.TextEntityTypeBlockQuote);
          }
        }
        if (aInB && bInA) {
          assertFalse("duplicate code " + pair, isPre(a.type) && isPre(b.type));
        }
      }
    }
  }

  private static boolean splitsPair (String s, int i) {
    return i > 0 && i < s.length() && Character.isHighSurrogate(s.charAt(i - 1)) && Character.isLowSurrogate(s.charAt(i));
  }

  private static String slice (TdApi.FormattedText t, int index) {
    TdApi.TextEntity e = t.entities[index];
    return t.text.substring(e.offset, e.offset + e.length);
  }

  // -------------------------------------------------------------------------------------------
  // Headings

  @Test
  public void headingsAreBoldWithSpacing () {
    check("# Заголовок первый\nТекст после заголовка.\n## Second\n### Third\nBody under third.\n#### Four\n##### Five\n###### Six",
      "Заголовок первый\n\nТекст после заголовка.\n\nSecond\n\nThird\nBody under third.\n\nFour\nFive\nSix",
      "Bold 0+16", "Bold 42+6", "Bold 50+5", "Bold 75+4", "Bold 80+4", "Bold 85+3");
  }

  @Test
  public void headingVariants () {
    check("#   Spaced heading   ##\n#hashtag\n####### seven", "Spaced heading\n\n#hashtag\n####### seven", "Bold 0+14");
    check("Setext One\n==========\nSetext Two\n---", "Setext One\n\nSetext Two", "Bold 0+10", "Bold 12+10");
    check("## Итоги *года*", "Итоги года", "Bold 0+10", "Italic 6+4");
  }

  // -------------------------------------------------------------------------------------------
  // Emphasis

  @Test
  public void emphasisKinds () {
    check("***bold italic*** **bold** *it* _it_ __b__ ~~gone~~",
      "bold italic bold it it b gone",
      "Bold 0+11", "Italic 0+11", "Bold 12+4", "Italic 17+2", "Italic 20+2", "Bold 23+1", "Strikethrough 25+4");
  }

  @Test
  public void emphasisNesting () {
    check("*a **b** c* and **a *b* c**", "a b c and a b c", "Italic 0+5", "Bold 2+1", "Bold 10+5", "Italic 12+1");
    check("**`code` inside**", "code inside", "Bold 0+11", "Code 0+4");
  }

  @Test
  public void flankingRules () {
    check("call some_function_name and __init__ now", "call some_function_name and init now", "Bold 28+4");
    check("2*3*4 = 24, a * b * c", "2*3*4 = 24, a * b * c");
    check("при**вет**мир", "приветмир", "Bold 3+3");
    check("**Важно:**текст", "Важно:текст", "Bold 0+6");
    check("**unclosed bold and *unclosed it", "**unclosed bold and *unclosed it");
    check("lone * star, _ underscore, ~ tilde, ~~~triple~~~", "lone * star, _ underscore, ~ tilde, ~~~triple~~~");
    check("*foo**bar*", "foo**bar", "Italic 0+8");
  }

  @Test
  public void escapes () {
    check("\\*not italic\\* \\_x\\_ \\# \\[a\\](b) \\`c\\` back\\slash", "*not italic* _x_ # [a](b) `c` back\\slash");
  }

  // -------------------------------------------------------------------------------------------
  // Code

  @Test
  public void inlineCode () {
    check("use `a*b*c` and ``x ` y`` and ` `` ` and `**not bold**`", "use a*b*c and x ` y and `` and **not bold**",
      "Code 4+5", "Code 14+5", "Code 24+2", "Code 31+12");
    check("unmatched `tick here", "unmatched `tick here");
  }

  @Test
  public void fencedAndIndentedCode () {
    TdApi.FormattedText t = check("```python\ndef f(**kw): return `x` # *not* md\n```\n~~~\nplain ~~~ block\n~~~\n\n    indented code\n    line2",
      "def f(**kw): return `x` # *not* md\n\nplain ~~~ block\n\nindented code\nline2",
      "PreCode(python) 0+34", "Pre 36+15", "Pre 53+19");
    assertEquals("indented code\nline2", slice(t, 2));
    check("Before\n````md\n```\n# not a heading\n- [link](x)\n```\n````\nAfter",
      "Before\n\n```\n# not a heading\n- [link](x)\n```\n\nAfter", "PreCode(md) 8+35");
    check("```\nunclosed **bold**", "unclosed **bold**", "Pre 0+17");
    check("```\n```", " ", "Pre 0+1");
    check("```js title=\"x\"\na\n\n\n\nb\n```", "a\n\n\n\nb", "PreCode(js) 0+6");
  }

  @Test
  public void codeInsideListAndQuote () {
    check("1. Step one\n   ```bash\n   echo *hi*\n   ```\n2. Step two\n   > quoted in list",
      "1. Step one\necho *hi*\n2. Step two\nquoted in list", "PreCode(bash) 12+9", "BlockQuote 34+14");
    // Four spaces inside a list are continuation text, not code.
    check("- item\n\n      not code", "• item\n\n" + NB + NB + "not code");
    check("> ```\n> x = 1\n> ```", "x = 1", "BlockQuote 0+5", "Pre 0+5");
  }

  // -------------------------------------------------------------------------------------------
  // Quotes

  @Test
  public void quotes () {
    check("> quote **one**\ncontinued lazily\n\nafter", "quote one\ncontinued lazily\nafter", "BlockQuote 0+26", "Bold 6+3");
    check("> first\n>\n> second paragraph", "first\n\nsecond paragraph", "BlockQuote 0+23");
    check("> a\n\n> b", "a\nb", "BlockQuote 0+1", "BlockQuote 2+1");
  }

  @Test
  public void nestedQuotesAreMarkedNotNested () {
    check("> outer\n>\n> > inner\n> > more\n>\n> outer again", "outer\n\n│ inner\n│ more\n\nouter again", "BlockQuote 0+34");
    check("> > > deep", "│ │ deep", "BlockQuote 0+8");
  }

  // -------------------------------------------------------------------------------------------
  // Lists

  @Test
  public void bulletLists () {
    check("- one\n* two\n+ three", "• one\n• two\n• three");
    check("- a\nlazy line\n- b", "• a\n" + NB + NB + "lazy line\n• b");
    check("Список:\n- первый\n- второй **жирный**\n\nКонец", "Список:\n\n• первый\n• второй жирный\n\nКонец", "Bold 27+6");
  }

  @Test
  public void nestedLists () {
    check("- two\n  - nested **a**\n    - deeper\n      - deepest\n- back",
      "• two\n" + NB + NB + "◦ nested a\n" + NB + NB + NB + NB + "▪ deeper\n" + NB + NB + NB + NB + NB + NB + "• deepest\n• back",
      "Bold 17+1");
    check("1. first\n   - sub\n2. second", "1. first\n" + NB + NB + NB + "◦ sub\n2. second");
  }

  @Test
  public void orderedLists () {
    check("1. a\n2. b\n3. c", "1. a\n2. b\n3. c");
    check("7. seven\n8. eight", "7. seven\n8. eight");
    check("1. one\n1. one again\n1. and again", "1. one\n2. one again\n3. and again");
    check("1) paren\n2) paren", "1) paren\n2) paren");
    check("Text\n2. not a list", "Text\n2. not a list");
    check("Steps:\n1. go", "Steps:\n\n1. go");
  }

  @Test
  public void taskLists () {
    check("- [ ] todo\n- [x] done\n- [X] Done\n- [ ]\n1. [ ] ordered", "☐ todo\n☑ done\n☑ Done\n☐\n1. ☐ ordered");
    check("- [ ] **важно**", "☐ важно", "Bold 2+5");
  }

  @Test
  public void looseListsAndMultiParagraphItems () {
    check("- para one\n\n  second paragraph of item\n\n- item two",
      "• para one\n\n" + NB + NB + "second paragraph of item\n\n• item two");
    check("- a\n\n- b", "• a\n\n• b");
    check("- a\n- b\n\n  more b\n- c", "• a\n\n• b\n\n" + NB + NB + "more b\n\n• c");
  }

  // -------------------------------------------------------------------------------------------
  // Links

  @Test
  public void links () {
    check("[link](https://ex.com/a_(b)) <https://auto.link> and [**bold**](https://x.y \"title\")",
      "link https://auto.link and bold",
      "TextUrl(https://ex.com/a_(b)) 0+4", "Url 5+17", "TextUrl(https://x.y) 27+4", "Bold 27+4");
    check("![alt text](https://img/p.png) and ![](https://img/q.png)", "alt text and https://img/q.png",
      "TextUrl(https://img/p.png) 0+8", "TextUrl(https://img/q.png) 13+17");
    check("[ref][1], [Short], [2]: not def\n\n[1]: https://one.example \"T\"\n[short]: <https://short.example>",
      "ref, Short, [2]: not def", "TextUrl(https://one.example) 0+3", "TextUrl(https://short.example) 5+5");
    check("[no link] and [x](not closed", "[no link] and [x](not closed");
    check("[outer [inner](https://a) text](https://b)", "[outer inner text](https://b)", "TextUrl(https://a) 7+5", "Url 19+9");
  }

  @Test
  public void bareUrlsAndEmails () {
    check("bare https://bare.example/path?x=1. and www.site.org, (https://p.example/x) mail a@b.co <c@d.org>",
      "bare https://bare.example/path?x=1. and www.site.org, (https://p.example/x) mail a@b.co c@d.org",
      "Url 5+29", "Url 40+12", "Url 55+19", "EmailAddress 81+6", "EmailAddress 88+7");
    check("https://example.com/foo_bar_baz_", "https://example.com/foo_bar_baz_", "Url 0+31");
    check("**https://x.com**", "https://x.com", "Url 0+13", "Bold 0+13");
    check("[see https://a.com](https://b.com)", "see https://a.com", "TextUrl(https://b.com) 0+17");
    check("`https://in.code`", "https://in.code", "Code 0+15");
  }

  // -------------------------------------------------------------------------------------------
  // Rules, breaks, HTML

  @Test
  public void horizontalRules () {
    String r = Markdown.RULE;
    check("above\n\n---\n***\n___\n- - -\nbelow", "above\n\n" + r + "\n\n" + r + "\n\n" + r + "\n\n" + r + "\n\nbelow");
  }

  @Test
  public void lineBreaksAndParagraphs () {
    check("line one  \nline two\\\nline three<br>four<BR/>five", "line one\nline two\nline three\nfour\nfive");
    check("a\n\n\n\n\nb", "a\n\nb");
    check("a<br><br><br><br>b", "a\n\nb");
    check("\n\n  lead and trail  \n\n", "lead and trail");
  }

  @Test
  public void htmlAndEntities () {
    check("end &amp; &lt;tag&gt; &#1046; &#x1F600; &bogus; <span>raw</span>", "end & <tag> Ж 😀 &bogus; <span>raw</span>");
    check("<details>\n<summary>Hi</summary>\n</details>", "<details>\n<summary>Hi</summary>\n</details>");
  }

  // -------------------------------------------------------------------------------------------
  // Tables

  @Test
  public void simpleTable () {
    // Aligned columns two spaces apart, a rule under the header; no box, nothing wrapped.
    check("| a | b |\n|---|---|\n| 1 | 2 |", "a  b\n─  ─\n1  2", "Pre 0+14");
    check("Name | Value\n--- | ---\na \\| b | **x**\nemoji 😀 | ok",
      "Name      Value\n────────  ─────\na | b     x\nemoji 😀  ok", "Pre 0+56");
  }

  @Test
  public void tableAlignment () {
    check("| L | C | R |\n|:--|:-:|--:|\n| left | mid | 1 |\n| x | y | 12345 |",
      "L     C    R\n────  ───  ─────\nleft  mid      1\nx      y   12345", "Pre 0+63");
  }

  @Test
  public void wideTableStacksRowsAndLinksTheWholeTable () {
    // Owner, 2026-11-11: a table wider than the bubble came out as 5-line wrapped cells. Now one
    // block per row (first cell bold, "Header: value" lines) and the whole table behind a link.
    TdApi.FormattedText t = Markdown.parse("Intro\n\n| Name | Description | Qty |\n|:-----|:-----------:|----:|\n| **Яблоко** | Очень длинное описание товара которое не помещается | 3 |\n| `x` | short | 12345 |\n\nOutro");
    assertWellFormed("wide table", t);
    assertEquals("Intro\n\n"
      + "Яблоко\nDescription: Очень длинное описание товара которое не помещается\nQty: 3\n\n"
      + "x\nDescription: short\nQty: 12345\n"
      + Markdown.OPEN_TABLE + "\n\nOutro", t.text);
    List<String> d = describe(t);
    assertTrue(d.toString(), d.contains("Bold 7+6") && d.contains("Italic 14+13") && d.contains("Italic 79+5"));
    TdApi.TextEntity url = null;
    for (TdApi.TextEntity e : t.entities) if (e.type instanceof TdApi.TextEntityTypeTextUrl) url = e;
    assertTrue("an Open table link", url != null && t.text.substring(url.offset, url.offset + url.length).equals(Markdown.OPEN_TABLE));
    String u = ((TdApi.TextEntityTypeTextUrl) url.type).url;
    assertTrue(u, u.startsWith("suslik://view/table?d="));
    assertEquals("| Name | Description | Qty |\n| --- | :---: | ---: |\n| Яблоко | Очень длинное описание товара которое не помещается | 3 |\n| x | short | 12345 |",
      Markdown.viewPayload(u.substring(u.indexOf("d=") + 2)));
    for (TdApi.TextEntity e : t.entities) assertFalse("no monospace for a stacked table", e.type instanceof TdApi.TextEntityTypePre);
  }

  @Test
  public void tableLongWordsAreNeverCut () {
    String url = "https://example.com/a/very/long/path/that/never/ends";
    TdApi.FormattedText t = Markdown.parse("| k | link |\n|---|---|\n| 1 | " + url + " |");
    assertWellFormed("long word table", t);
    assertTrue(t.text, t.text.startsWith("1\nlink: " + url + "\n"));
  }

  @Test
  public void tableInQuoteAndNotATable () {
    check("> | a | b |\n> |---|---|\n> | 1 | 2 |", "a  b\n─  ─\n1  2", "BlockQuote 0+14", "Pre 0+14");
    check("a | b\nnot a delimiter row", "a | b\nnot a delimiter row");
    check("| a | b |\n|---|\n| 1 | 2 |", "| a | b |\n|---|\n| 1 | 2 |");
  }

  @Test
  public void tablesApi () {
    List<Markdown.Table> tables = Markdown.tables("Text\n\n| **Имя** | Age | Note |\n|:---|:---:|---:|\n| Аня | 30 | `x` [y](https://z) |\n| Bob | 4 |\n\n> | q |\n> |---|\n> | 1 |");
    assertEquals(2, tables.size());
    Markdown.Table t = tables.get(0);
    assertEquals(Arrays.asList("Имя", "Age", "Note"), t.header);
    assertEquals(Arrays.asList(Arrays.asList("Аня", "30", "x y"), Arrays.asList("Bob", "4", "")), t.rows);
    assertEquals(Arrays.asList(Markdown.ALIGN_LEFT, Markdown.ALIGN_CENTER, Markdown.ALIGN_RIGHT), t.alignments);
    assertEquals(Arrays.asList("q"), tables.get(1).header);
    assertEquals(Arrays.asList(Markdown.ALIGN_NONE), tables.get(1).alignments);
    assertTrue(Markdown.tables("no tables | here").isEmpty());
    assertTrue(Markdown.tables(null).isEmpty());
  }

  // -------------------------------------------------------------------------------------------
  // Unicode

  @Test
  public void emojiAndCyrillicOffsets () {
    TdApi.FormattedText t = check("😀 **жирный 👍🏽** _курсив_ [ссылка 🔗](https://t.me) `код`",
      "😀 жирный 👍🏽 курсив ссылка 🔗 код",
      "Bold 3+11", "Italic 15+6", "TextUrl(https://t.me) 22+9", "Code 32+3");
    assertEquals("жирный 👍🏽", slice(t, 0));
    assertEquals("ссылка 🔗", slice(t, 2));
    check("👨‍👩‍👧 *семья*", "👨‍👩‍👧 семья", "Italic 9+5");
    check("**😀**", "😀", "Bold 0+2");
  }

  // -------------------------------------------------------------------------------------------
  // A realistic bot answer

  @Test
  public void realisticAnswer () {
    String src = "## План\n\n"
      + "Вот что нужно сделать:\n\n"
      + "1. **Установить** зависимости:\n"
      + "   ```bash\n   npm install\n   ```\n"
      + "2. Запустить `npm start`\n"
      + "   - проверить порт *3000*\n"
      + "   - открыть https://localhost:3000\n\n"
      + "> **Примечание:** это пример.\n\n"
      + "---\n\n"
      + "| Шаг | Время |\n|---|--:|\n| 1 | 5 мин |\n";
    TdApi.FormattedText t = check(src,
      "План\n\n"
        + "Вот что нужно сделать:\n\n"
        + "1. Установить зависимости:\n"
        + "npm install\n"
        + "2. Запустить npm start\n"
        + NB + NB + NB + "◦ проверить порт 3000\n"
        + NB + NB + NB + "◦ открыть https://localhost:3000\n"
        + "Примечание: это пример.\n"
        + Markdown.RULE + "\n\n"
        + "Шаг  Время\n───  ─────\n1    5 мин",
      "Bold 0+4", "Bold 33+10", "PreCode(bash) 57+11", "Code 82+9", "Italic 112+4",
      "Url 130+22", "BlockQuote 153+23", "Bold 153+11", "Pre 189+32");
    String[] slices = {"План", "Установить", "npm install", "npm start", "3000", "https://localhost:3000",
      "Примечание: это пример.", "Примечание:", "Шаг  Время\n───  ─────\n1    5 мин"};
    for (int i = 0; i < slices.length; i++) assertEquals(slices[i], slice(t, i));
  }

  // -------------------------------------------------------------------------------------------
  // User-typed messages render their markdown too

  @Test
  public void userMessagesRenderMarkdown () {
    SusModel.MessageInfo info = new SusModel.MessageInfo(1, 1, false, "**hi** see https://example.org", 0);
    TdApi.MessageText content = (TdApi.MessageText) TdFactory.content(info);
    assertEquals("hi see https://example.org", content.text.text);
    assertEquals(Arrays.asList("Bold 0+2", "Url 7+19"), describe(content.text));
    TdApi.Message pending = TdFactory.pendingMessage(1, 2, "_x_ y", 1);
    assertEquals("x y", ((TdApi.MessageText) pending.content).text.text);
  }

  // -------------------------------------------------------------------------------------------
  // Robustness: random markdown soup never breaks the invariants

  private static final String[] TOKENS = {
    "*", "**", "***", "_", "__", "~~", "~", "`", "``", "```", "\n", "\n\n", " ", "  ", "    ", "> ", ">", "- ", "* ", "+ ",
    "1. ", "2) ", "# ", "### ", "[", "]", "(", ")", "![", "](https://x.y)", "<", ">", "<br>", "&amp;", "\\", "|", "|---|",
    "---", "[ ] ", "[x] ", "https://u.rl/p", "www.w.org", "a@b.cd", "слово", "word", "😀", "👍🏽", "x_y", "2*3", "\t", ":",
  };

  @Test
  public void randomSoupIsWellFormed () {
    Random random = new Random(42);
    for (int n = 0; n < 4000; n++) {
      StringBuilder b = new StringBuilder();
      int len = 1 + random.nextInt(40);
      for (int k = 0; k < len; k++) b.append(TOKENS[random.nextInt(TOKENS.length)]);
      String src = b.toString();
      TdApi.FormattedText t;
      try {
        t = Markdown.parse(src);
        Markdown.tables(src);
      } catch (RuntimeException e) {
        throw new AssertionError("crash on: " + src, e);
      }
      assertWellFormed(src, t);
    }
  }

  @Test
  public void hostileNestingAndSizeStayFast () {
    String[] units = {"> - 1. ", "*a ", "_b_ ", "[x", "<x ", "| a | b |\n", "> ", "- ", "<a@b.c", ".c", "---", "#"};
    for (String unit : units) {
      StringBuilder b = new StringBuilder();
      while (b.length() < 30000) b.append(unit);
      long start = System.nanoTime();
      TdApi.FormattedText t = Markdown.parse(b.toString());
      long ms = (System.nanoTime() - start) / 1_000_000;
      assertTrue("slow (" + ms + " ms) on " + unit, ms < 3000);
      if (t.entities.length < 2000) assertWellFormed(unit + "...", t);
    }
  }

  @Test
  public void nullAndEmpty () {
    assertEquals("", Markdown.parse(null).text);
    assertEquals("", Markdown.parse("").text);
    assertEquals(0, Markdown.parse("   \n\n").entities.length);
  }

  @Test
  public void checkerRejectsBadEntities () {
    TdApi.FormattedText crossing = new TdApi.FormattedText("abcdef", new TdApi.TextEntity[] {
      new TdApi.TextEntity(0, 3, new TdApi.TextEntityTypeBold()), new TdApi.TextEntity(2, 3, new TdApi.TextEntityTypeItalic())});
    TdApi.FormattedText inCode = new TdApi.FormattedText("abcdef", new TdApi.TextEntity[] {
      new TdApi.TextEntity(0, 6, new TdApi.TextEntityTypePre()), new TdApi.TextEntity(1, 2, new TdApi.TextEntityTypeBold())});
    TdApi.FormattedText pair = new TdApi.FormattedText("😀", new TdApi.TextEntity[] {
      new TdApi.TextEntity(1, 1, new TdApi.TextEntityTypeBold())});
    for (TdApi.FormattedText bad : new TdApi.FormattedText[] {crossing, inCode, pair}) {
      try {
        assertWellFormed("synthetic", bad);
      } catch (AssertionError expected) {
        continue;
      }
      fail("checker accepted " + describe(bad));
    }
  }
}
