package me.jagajaga.suslik.notes

import me.jagajaga.suslik.notes.NoteMarkdown.Block
import me.jagajaga.suslik.notes.NoteMarkdown.Span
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
}
