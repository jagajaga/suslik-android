package me.jagajaga.suslik.notes

import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A vault note as the Instant View page the note screen shows (design 11). */
class NotePageTest {
  private fun note(md: String, links: Map<String, String?> = emptyMap(), title: String = "Blake Ito") = Note(
    "People/$title.md", title, NoteMarkdown.parse(md), links, emptyList(), "p-1", null, 0,
  )

  private fun text(r: TdApi.RichText): String = when (r) {
    is TdApi.RichTextPlain -> r.text
    is TdApi.RichTexts -> r.texts.joinToString("") { text(it) }
    is TdApi.RichTextUrl -> text(r.text)
    is TdApi.RichTextBold -> text(r.text)
    is TdApi.RichTextItalic -> text(r.text)
    is TdApi.RichTextFixed -> text(r.text)
    is TdApi.RichTextStrikethrough -> text(r.text)
    else -> "?"
  }

  private fun urls(r: TdApi.RichText): List<String> = when (r) {
    is TdApi.RichTexts -> r.texts.flatMap { urls(it) }
    is TdApi.RichTextUrl -> listOf(r.url)
    else -> emptyList()
  }

  @Test
  fun titleMetaAndTheNoteItself() {
    val md = """
      # Blake Ito
      Works at Company A. Met at [[Event 1]] and [[Nowhere]].

      ## Notes
      - Point 1 and **bold** text
      - Point 2
        - especially [[Celeste Jarvis|Celeste]]
      - [ ] Item 1

      > “Quote line 1,
      > quote line 2.”

      ### Code
      ```
      x = 1
      ```
      ---
    """.trimIndent()
    val links = mapOf("Event 1" to "Projects/Event 1.md", "Nowhere" to null, "Celeste Jarvis" to "People/Celeste Jarvis.md")
    val b = NotePage.build(note(md, links), "Updated Oct 29 · 2 meetings").blocks
    assertTrue(b[0] is TdApi.PageBlockTitle)
    assertEquals("Blake Ito", text((b[0] as TdApi.PageBlockTitle).title))
    assertEquals("Updated Oct 29 · 2 meetings", text((b[1] as TdApi.PageBlockAuthorDate).author))
    // The note's own "# Blake Ito" is not repeated.
    val p = b[2] as TdApi.PageBlockParagraph
    assertTrue(text(p.text).startsWith("Works at"))
    // Resolved wiki-links open the note in the app; unresolved ones stay text.
    assertEquals(listOf("suslik://note/Projects/Event%201.md"), urls(p.text))
    assertEquals("Notes", text((b[3] as TdApi.PageBlockHeader).header))
    val list = b[4] as TdApi.PageBlockList
    assertEquals(3, list.items.size)
    assertEquals("•", list.items[0].label)
    assertEquals("☐", list.items[2].label)
    val nested = list.items[1].blocks[1] as TdApi.PageBlockList
    assertEquals("Celeste", text((nested.items[0].blocks[0] as TdApi.PageBlockParagraph).text).substringAfter("especially "))
    val quote = b[5] as TdApi.PageBlockBlockQuote
    assertEquals(2, quote.blocks.size)
    assertTrue(b[6] is TdApi.PageBlockSubheader)
    assertEquals("x = 1", text((b[7] as TdApi.PageBlockPreformatted).text))
    assertTrue(b[8] is TdApi.PageBlockDivider)
    assertEquals(9, b.size)
  }

  @Test
  fun noMetaLineWhenThereIsNothingToSay() {
    val b = NotePage.build(note("Just text."), "").blocks
    assertTrue(b[0] is TdApi.PageBlockTitle)
    assertTrue(b[1] is TdApi.PageBlockParagraph)
  }

  @Test
  fun backlinksAreLinksToNotes() {
    val rows = listOf(NoteRow("Projects/Note 2.md", "Note 2", 0, null), NoteRow("Daily/2026-10-29.md", "2026-10-29", 0, null))
    val b = NotePage.backlinks(rows).map { (it as TdApi.PageBlockParagraph).text as TdApi.RichTextUrl }
    assertEquals("Note 2", text(b[0]))
    assertEquals("Daily / 2026-10-29", text(b[1]))
    assertEquals("suslik://note/Daily/2026-10-29.md", b[1].url)
  }

  @Test
  fun parsesTheGatewayAnswer() {
    val n = Note.parse(JSONObject("""{"path":"People/Blake Ito.md","title":"Blake Ito","markdown":"# Blake Ito\nHi","links":{"A":null,"B":"x/B.md"},
      "backlinks":[{"path":"a/N.md","title":"N","mtime":5}],"personId":null,"meetingId":"r1"}"""))
    assertEquals("People", n.folder)
    assertNull(n.links["A"])
    assertEquals("x/B.md", n.links["B"])
    assertNull(n.personId)
    assertEquals("r1", n.meetingId)
    assertEquals(0L, n.mtime)
    assertEquals("a", n.backlinks[0].dir)
  }
}
