package me.jagajaga.suslik.notes

import me.jagajaga.suslik.core.GatewayError
import me.jagajaga.suslik.core.SusLink
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale

/**
 * A document in the assistant's workspace on the note page (owner, 2026-11-24: a link in a reply said "Can't open this
 * note — bad note path"): the gateway's workspace answer, the "File not found" page and what each refusal shows.
 */
class WorkspaceDocTest {
  private val saved = Locale.getDefault()

  @Before fun english() = Locale.setDefault(Locale.US)
  @After fun restore() = Locale.setDefault(saved)

  /** The gateway's answer for chat 123's message 456 (suslik/docs/API.md). */
  private val report = """{"source":"workspace","path":"research/supplier-intros-2026-03-14.md","name":"supplier-intros-2026-03-14.md",
    "title":"supplier-intros-2026-03-14","kind":"markdown","markdown":"# Mutual connections\nSee [[Blake Ito]].","mtime":1795542528,
    "size":10527,"contentType":"text/markdown; charset=utf-8","links":{"Blake Ito":"People/Blake Ito.md"},
    "backlinks":[],"personId":null,"meetingId":null,"date":null,"aliases":[]}"""

  private val pdf = """{"source":"workspace","path":"research/graph.pdf","name":"graph.pdf","title":"graph.pdf","kind":"file",
    "markdown":"","mtime":0,"size":48213,"contentType":"application/pdf","links":{},"backlinks":[],"personId":null,
    "meetingId":null,"date":null,"aliases":[]}"""

  private fun text(r: TdApi.RichText): String = when (r) {
    is TdApi.RichTextPlain -> r.text
    is TdApi.RichTexts -> r.texts.joinToString("") { text(it) }
    is TdApi.RichTextUrl -> text(r.text)
    else -> "?"
  }

  @Test
  fun aWorkspaceDocument() {
    val n = Note.parse(JSONObject(report))
    assertTrue(n.isWorkspace)
    assertFalse(n.isFile)
    assertFalse(n.isGone)
    assertEquals("supplier-intros-2026-03-14", n.title)
    assertEquals("supplier-intros-2026-03-14.md", n.name)
    assertEquals(10527L, n.size)
    assertEquals("markdown", n.kind)
    // Reopened (Copy link, Share) by its workspace link, not as a vault note.
    assertEquals(SusLink.workspace("research/supplier-intros-2026-03-14.md"), n.link)
    assertEquals("suslik://workspace/research/supplier-intros-2026-03-14.md", n.link.toUri())
    // The page: the server's title, the report, wiki-links into the vault.
    val b = NotePage.build(n, NotePage.workspaceMeta(n, "Nov 24")).blocks
    assertEquals("supplier-intros-2026-03-14", text((b[0] as TdApi.PageBlockTitle).title))
    assertEquals("Updated Nov 24", text((b[1] as TdApi.PageBlockAuthorDate).author))
    assertEquals("Mutual connections", text((b[2] as TdApi.PageBlockHeader).header))
    assertEquals("suslik://note/People/Blake%20Ito.md", ((b[3] as TdApi.PageBlockParagraph).text as TdApi.RichTexts).texts
      .filterIsInstance<TdApi.RichTextUrl>().single().url)
  }

  @Test
  fun aFileToDownload() {
    val n = Note.parse(JSONObject(pdf))
    assertTrue(n.isFile)
    assertEquals("graph.pdf", n.title)
    assertEquals("application/pdf", n.contentType)
    assertEquals("47 KB", NotePage.workspaceMeta(n, ""))
    assertEquals("47 KB · Updated Nov 24", NotePage.workspaceMeta(n, "Nov 24"))
    assertEquals(1, NotePage.build(n, "").blocks.size)
    assertEquals("812 bytes", NotePage.size(812))
    assertEquals("4.2 MB", NotePage.size(4_400_000))
  }

  @Test
  fun aVaultNoteStaysOne() {
    val n = Note.parse(JSONObject("""{"path":"People/Blake Ito.md","title":"Blake Ito","markdown":"Hi","source":"vault"}"""))
    assertFalse(n.isWorkspace)
    assertEquals(SusLink.note("People/Blake Ito.md"), n.link)
    // Older servers send no source; an unknown one is not taken for the workspace.
    assertFalse(Note.parse(JSONObject("""{"path":"a.md","markdown":""}""")).isWorkspace)
    assertFalse(Note.parse(JSONObject("""{"path":"a.md","markdown":"","source":"elsewhere","kind":"file"}""")).isFile)
  }

  @Test
  fun aFileThatIsGone() {
    val n = Note.gone("research/old-intro-draft.md")
    assertTrue(n.isGone)
    assertTrue(n.isWorkspace)
    assertEquals("File not found", n.title)
    val b = NotePage.build(n, NotePage.workspaceMeta(n, "")).blocks
    assertEquals(2, b.size)
    assertEquals("File not found", text((b[0] as TdApi.PageBlockTitle).title))
    assertEquals("old-intro-draft.md is no longer in the assistant's workspace. Ask Suslik to send it again.",
      text((b[1] as TdApi.PageBlockParagraph).text))
    // The message-456 path names the file the same way.
    assertEquals("supplier-intros-2026-03-14.md is no longer in the assistant's workspace. Ask Suslik to send it again.",
      Note.goneText("../../../home/node/.openclaw/workspace/research/supplier-intros-2026-03-14.md"))
    // A phone set to Russian reads the same English: the app is English only.
    Locale.setDefault(Locale.forLanguageTag("ru"))
    assertEquals("File not found", Note.gone("a/b.md").title)
    assertEquals("b.md is no longer in the assistant's workspace. Ask Suslik to send it again.", Note.goneText("a/b.md"))
  }

  @Test
  fun whatEachRefusalShows() {
    val path = "research/old-intro-draft.md"
    assertEquals(NoteFailure.Gone(path),
      NoteFailure.of(path, true, GatewayError(404, "This file is no longer in the assistant's workspace.", "file_gone")))
    // Through a note link too (the bot's message-456 kind of link to a file that was deleted since).
    assertEquals(NoteFailure.Gone("../x/a.md"), NoteFailure.of("../x/a.md", false, GatewayError(404, "gone", "file_gone")))
    assertEquals(NoteFailure.Message("Can't open this link: it points outside your notes and the assistant's workspace."),
      NoteFailure.of("../../etc/passwd", false, GatewayError(400, "bad note path", "bad_path")))
    // An older server: no workspace route, or one without a workspace.
    val old = NoteFailure.Message("This server can't open assistant files yet.")
    assertEquals(old, NoteFailure.of(path, true, GatewayError(404, "Not found", "")))
    assertEquals(old, NoteFailure.of(path, false, GatewayError(404, "workspace is not set up on this server", "")))
    // A vault note that is not there, the network: the server's words.
    assertEquals(NoteFailure.Message("no such note"), NoteFailure.of("a.md", false, GatewayError(404, "no such note", "")))
    assertEquals(NoteFailure.Message("Network error: timeout"), NoteFailure.of(path, true, GatewayError(0, "Network error: timeout", "")))
    assertEquals(NoteFailure.Message("?"), NoteFailure.of(path, true, GatewayError(500, "", "")))
  }
}
