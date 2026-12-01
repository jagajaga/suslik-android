package me.jagajaga.suslik.notes

import me.jagajaga.suslik.notes.NoteMarkdown.Block
import me.jagajaga.suslik.notes.NoteMarkdown.Span
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Obsidian markdown as the Notes screen shows it. */
class NoteMarkdownTest {
  private fun check(c: Boolean, m: String) = assertTrue(m, c)

  @Test
  fun parsesVaultNotes() {
  val b = NoteMarkdown.parse("""# Title

![[16-15 Deal.m4a]]

PDF: [[16-15 Deal.pdf]] and **bold** text
continues *here* with `code`.

<!-- people:start -->
- **Calendar:** 4 events
  - [x] done [[Owen H.|Owen]]
1. first [site](https://x.org)
> [!note] Heads up
---
```
raw **not bold**
```
snake_case_name stays""")
  check(b[0] == Block.Heading(1, listOf(Span.Text("Title"))), "heading ${b[0]}")
  check(b[1] == Block.Embed("16-15 Deal.m4a"), "embed ${b[1]}")
  val p = b[2] as Block.Paragraph
  check(p.text.contains(Span.Wiki("16-15 Deal.pdf", "16-15 Deal.pdf")), "wiki $p")
  check(p.text.contains(Span.Text("bold", bold = true)), "bold")
  check(p.text.contains(Span.Text("here", italic = true)), "italic joined lines")
  check(p.text.contains(Span.Text("code", code = true)), "code")
  val l1 = b[3] as Block.Bullet
  check(l1.depth == 0 && l1.marker == "•" && l1.text[0] == Span.Text("Calendar:", bold = true), "bullet $l1")
  val l2 = b[4] as Block.Bullet
  check(l2.depth == 1 && l2.marker == "☑" && l2.text.contains(Span.Wiki("Owen H.", "Owen")), "task $l2")
  val l3 = b[5] as Block.Bullet
  check(l3.marker == "1." && l3.text.contains(Span.Url("https://x.org", "site")), "ordered $l3")
  check(b[6] == Block.Quote(listOf(Span.Text("Heads up"))), "callout ${b[6]}")
  check(b[7] == Block.Rule, "rule")
  check(b[8] == Block.Code("raw **not bold**"), "code block ${b[8]}")
  check(b[9] == Block.Paragraph(listOf(Span.Text("snake_case_name stays"))), "no italic in words ${b[9]}")
  check(b.size == 10, "count ${b.size}")
  }

  private fun t(s: String) = Span.Text(s)

  @Test
  fun tableWithHeaderAlignmentAndInlineFormatting() {
    val b = NoteMarkdown.parse("""
      Before
      | Name | Owner | Amount | Note |
      |:-----|:-----:|-------:|------|
      | **A** | [[Blake Ito\|Blake]] | 1,200 | ✅ [site](https://example.com) |
      | B | `x` | 3 | ~~old~~ |
      After
    """.trimIndent())
    assertEquals(Block.Paragraph(listOf(t("Before"))), b[0])
    val table = b[1] as Block.Table
    assertEquals(listOf(listOf(t("Name")), listOf(t("Owner")), listOf(t("Amount")), listOf(t("Note"))), table.header)
    assertEquals(listOf(NoteMarkdown.Align.LEFT, NoteMarkdown.Align.CENTER, NoteMarkdown.Align.RIGHT, NoteMarkdown.Align.NONE), table.align)
    assertEquals(2, table.rows.size)
    val r0 = table.rows[0]
    assertEquals(listOf(Span.Text("A", bold = true)), r0[0])
    assertEquals(listOf(Span.Wiki("Blake Ito", "Blake")), r0[1])
    assertEquals(listOf(t("✅ "), Span.Url("https://example.com", "site")), r0[3])
    assertEquals(listOf(Span.Text("x", code = true)), table.rows[1][1])
    assertEquals(listOf(Span.Text("old", strike = true)), table.rows[1][3])
    // The table ends at the first line without a pipe.
    assertEquals(Block.Paragraph(listOf(t("After"))), b[2])
    assertEquals(3, b.size)
  }

  @Test
  fun raggedRowsArePaddedOrCutToTheHeader() {
    val table = NoteMarkdown.parse("A | B | C\n--- | --- | ---\n| 1 |\n1 | 2 | 3 | 4\n| | x |").single() as Block.Table
    assertEquals(3, table.header.size)
    assertEquals(listOf(listOf(t("1")), emptyList(), emptyList()), table.rows[0])
    assertEquals(listOf(listOf(t("1")), listOf(t("2")), listOf(t("3"))), table.rows[1])
    assertEquals(listOf(emptyList(), listOf(t("x")), emptyList()), table.rows[2])
  }

  @Test
  fun escapedPipesStayInTheirCell() {
    val table = NoteMarkdown.parse("| Expr | Means |\n|---|---|\n| `a \\| b` | a or b \\| c |").single() as Block.Table
    assertEquals(2, table.rows[0].size)
    assertEquals(listOf(Span.Text("a | b", code = true)), table.rows[0][0])
    assertEquals(listOf(t("a or b | c")), table.rows[0][1])
    assertEquals(listOf("a", "b|c", ""), NoteMarkdown.cells("| a | b\\|c | |"))
  }

  @Test
  fun notATable() {
    // A header and delimiter of different widths, a lone pipe line, and a setext "---" are not tables.
    assertTrue(NoteMarkdown.parse("| a | b |\n|---|\n| 1 | 2 |").none { it is Block.Table })
    assertTrue(NoteMarkdown.parse("x | y").single() is Block.Paragraph)
    assertEquals(null, NoteMarkdown.delimiterRow("---"))
    assertEquals(listOf(NoteMarkdown.Align.NONE), NoteMarkdown.delimiterRow("|---|"))
  }

  @Test
  fun lineBreaksStayAsInObsidian() {
    assertEquals(Block.Paragraph(listOf(t("one\ntwo"))), NoteMarkdown.parse("one\ntwo").single())
    assertEquals(Block.Paragraph(listOf(t("one\ntwo"))), NoteMarkdown.parse("one\\\ntwo").single())
    assertEquals(2, NoteMarkdown.parse("one\n\ntwo").size)
  }

  @Test
  fun backslashEscapes() {
    assertEquals(listOf(t("*not italic*")), NoteMarkdown.inline("\\*not italic\\*"))
    assertEquals(listOf(t("a_b_ [x](y) # \\q")), NoteMarkdown.inline("a\\_b\\_ \\[x\\](y) \\# \\q"))
    assertEquals(listOf(t("\\")), NoteMarkdown.inline("\\\\"))
    assertEquals(listOf(Span.Text("2 * 3", bold = true)), NoteMarkdown.inline("**2 \\* 3**"))
    // Inside code an escape is not one.
    assertEquals(listOf(Span.Text("\\*", code = true)), NoteMarkdown.inline("`\\*`"))
    assertEquals(Block.Paragraph(listOf(t("# not a heading"))), NoteMarkdown.parse("\\# not a heading").single())
    assertEquals(Block.Paragraph(listOf(t("- not a list"))), NoteMarkdown.parse("\\- not a list").single())
  }

  @Test
  fun obsidianExtras() {
    val b = NoteMarkdown.parse("""
      ---
      tags: [a]
      ---
      Title
      =====
      Sub
      ---
      ~~~js
      let a = 1
      ~~~
      * * *
      > > nested
      - item
        continued
      line one\
      line two
      ==marked== and a note[^1] ![pic](https://example.com/p.png) ![local](img/x.png) [[#Part]] [other](Other%20note.md)

      [^1]: The footnote.
    """.trimIndent())
    assertEquals(Block.Heading(1, listOf(t("Title"))), b[0])
    assertEquals(Block.Heading(2, listOf(t("Sub"))), b[1])
    assertEquals(Block.Code("let a = 1"), b[2])
    assertEquals(Block.Rule, b[3])
    assertEquals(Block.Quote(listOf(t("nested"))), b[4])
    assertEquals(Block.Bullet(0, "•", listOf(t("item"), t("\n"), t("continued"))), b[5])
    val p = (b[6] as Block.Paragraph).text
    assertEquals(t("line one\nline two\n"), p[0])
    assertTrue(p.toString(), p.contains(Span.Text("marked", mark = true)))
    assertTrue(p.toString(), p.contains(Span.Text("1", sup = true)))
    assertTrue(p.toString(), p.contains(Span.Url("https://example.com/p.png", "🖼 pic")))
    assertTrue(p.toString(), p.contains(Span.Text("🖼 local", italic = true)))
    assertTrue(p.toString(), p.contains(t("Part")))
    assertTrue(p.toString(), p.contains(Span.Wiki("Other note", "other")))
    // Footnotes go to the end, under a rule.
    assertEquals(Block.Rule, b[7])
    assertEquals(Block.Paragraph(listOf(Span.Text("1", sup = true), t(" "), t("The footnote."))), b[8])
    assertEquals(9, b.size)
  }
}
