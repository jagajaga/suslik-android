/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notes

import me.jagajaga.suslik.core.GatewayError
import me.jagajaga.suslik.core.SusLink
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject

/** A note in a list (browse, search, backlinks, recent, a person's notes). */
data class NoteRow(val path: String, val title: String, val mtime: Long, val snippet: String?) {
  /** The folder it lives in ("" for the vault's top). */
  val dir: String get() = path.substringBeforeLast('/', "")

  fun toJson(): JSONObject = JSONObject().put("path", path).put("title", title).put("mtime", mtime)

  companion object {
    fun parse(o: JSONObject) = NoteRow(o.getString("path"), o.optString("title").ifEmpty { titleOf(o.getString("path")) },
      o.optLong("mtime"), o.optString("snippet").takeIf { it.isNotEmpty() && !o.isNull("snippet") })
    fun list(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { parse(a!!.getJSONObject(it)) }
    fun titleOf(path: String) = path.substringAfterLast('/').removeSuffix(".md")
  }
}

/**
 * One note as the gateway returns it (/api/v1/notes/note), or a document in the assistant's workspace
 * (/api/v1/notes/workspace, and a note link the bot pointed into its workspace): [source] says which. A workspace
 * document's [path] is relative to the workspace; [kind] "file" is one to download, [GONE] the page of one that is gone.
 */
data class Note(
  val path: String, val title: String, val blocks: List<NoteMarkdown.Block>, val links: Map<String, String?>,
  val backlinks: List<NoteRow>, val personId: String?, val meetingId: String?, val mtime: Long,
  val source: String = VAULT, val kind: String = MARKDOWN, val name: String = "", val size: Long = 0,
  val contentType: String = "",
  /** The markdown as the server sent it (front matter left out): what "Open in…" hands to another app. */
  val markdown: String = "",
) {
  val folder: String get() = path.substringBeforeLast('/', "")

  // feature: notes
  val isWorkspace: Boolean get() = source == WORKSPACE
  val isFile: Boolean get() = isWorkspace && kind == FILE
  val isGone: Boolean get() = isWorkspace && kind == GONE

  /** The link that opens it again (Copy link, Share). */
  val link: SusLink get() = if (isWorkspace) SusLink.workspace(path) else SusLink.note(path)

  companion object {
    const val VAULT = "vault"
    const val WORKSPACE = "workspace"
    const val MARKDOWN = "markdown"
    const val FILE = "file"
    /** Not the gateway's: the page of a workspace file that is no longer there (404 file_gone). */
    const val GONE = "gone"

    fun parse(o: JSONObject): Note {
      val lj = o.optJSONObject("links")
      val links = lj?.keys()?.asSequence()?.associateWith { k -> lj.optString(k).takeIf { !lj.isNull(k) && it.isNotEmpty() } }.orEmpty()
      fun opt(k: String) = o.optString(k).takeIf { !o.isNull(k) && it.isNotEmpty() }
      val path = o.getString("path")
      val source = if (opt("source") == WORKSPACE) WORKSPACE else VAULT
      val name = opt("name") ?: path.substringAfterLast('/')
      return Note(path, o.optString("title").ifEmpty { NoteRow.titleOf(path) }, NoteMarkdown.parse(o.optString("markdown")), links,
        NoteRow.list(o.optJSONArray("backlinks")), opt("personId"), opt("meetingId"), o.optLong("mtime"),
        source, opt("kind") ?: MARKDOWN, name, o.optLong("size"), opt("contentType").orEmpty(), o.optString("markdown"))
    }

    /** The "File not found" page of a workspace file the server no longer has ([path] as the link named it). */
    fun gone(path: String): Note = Note(path, "File not found",
      listOf(NoteMarkdown.Block.Paragraph(listOf(NoteMarkdown.Span.Text(goneText(path))))),
      emptyMap(), emptyList(), null, null, 0, WORKSPACE, GONE, fileName(path))

    /** "<name> is no longer in the assistant's workspace. Ask Suslik to send it again." */
    fun goneText(path: String): String = fileName(path).let { name ->
      "$name is no longer in the assistant's workspace. Ask Suslik to send it again."
    }

    /** The name of the read-only copy "Open in…" hands to another app: the note's file name, always ".md". */
    fun openInName(note: Note): String {
      val base = note.path.trimEnd('/').substringAfterLast('/').removeSuffix(".md").ifEmpty { note.title }
        .replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1f]"), "_").take(120).ifBlank { "Note" }
      return "$base.md"
    }

    private fun fileName(path: String) = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }
  }
}

/** What the note screen does when the gateway refuses a note or a workspace document. */
// feature: notes
sealed class NoteFailure {
  /** 404 file_gone: the "File not found" page ([Note.gone]). */
  data class Gone(val path: String) : NoteFailure()
  /** Anything else: a toast with [text]. */
  data class Message(val text: String) : NoteFailure()

  companion object {
    fun of(path: String, workspace: Boolean, e: GatewayError): NoteFailure = when {
      e.code == "file_gone" -> Gone(path)
      // An older server: no workspace route (404 without a code), or one that says so.
      e.message.contains("workspace is not set up", ignoreCase = true) || (workspace && e.status == 404 && e.code.isEmpty()) ->
        Message("This server can't open assistant files yet.")
      e.code == "bad_path" -> Message("Can't open this link: it points outside your notes and the assistant's workspace.")
      else -> Message(me.jagajaga.suslik.core.PlainReason.of(e.status, e.message))
    }
  }
}

/**
 * A note as an Instant View page (Telegram X's article renderer): title, a grey line under it, headings, paragraphs,
 * nested lists (tasks as ☐/☑), quotes and callouts, code, rules; bold / italic / code / strike / links inline.
 * Wiki-links become suslik://note/<path> links (unresolved ones stay plain text).
 * Pure (TdApi objects only), so it is unit-tested on the JVM.
 */
object NotePage {
  fun build(note: Note, meta: String?): TdApi.WebPageInstantView {
    val out = ArrayList<TdApi.PageBlock>()
    out.add(TdApi.PageBlockTitle(TdApi.RichTextPlain(note.title)))
    if (!meta.isNullOrEmpty()) out.add(TdApi.PageBlockAuthorDate(TdApi.RichTextPlain(meta), 0))
    var blocks = note.blocks
    // The note's own "# Title" is the page title already.
    (blocks.firstOrNull() as? NoteMarkdown.Block.Heading)?.let { h ->
      if (h.level == 1 && plain(h.text).trim().equals(note.title.trim(), ignoreCase = true)) blocks = blocks.drop(1)
    }
    var i = 0
    while (i < blocks.size) {
      when (val b = blocks[i]) {
        is NoteMarkdown.Block.Bullet -> {
          var j = i
          while (j < blocks.size && blocks[j] is NoteMarkdown.Block.Bullet) j++
          out.add(list(blocks.subList(i, j).map { it as NoteMarkdown.Block.Bullet }, note.links))
          i = j
          continue
        }
        is NoteMarkdown.Block.Quote -> {
          var j = i
          while (j < blocks.size && blocks[j] is NoteMarkdown.Block.Quote) j++
          val paras = blocks.subList(i, j).map { TdApi.PageBlockParagraph(rich((it as NoteMarkdown.Block.Quote).text, note.links)) }
          out.add(TdApi.PageBlockBlockQuote(paras.toTypedArray(), TdApi.RichTextPlain("")))
          i = j
          continue
        }
        is NoteMarkdown.Block.Heading -> out.add(
          if (b.level <= 2) TdApi.PageBlockHeader(rich(b.text, note.links)) else TdApi.PageBlockSubheader(rich(b.text, note.links)))
        is NoteMarkdown.Block.Paragraph -> out.add(TdApi.PageBlockParagraph(rich(b.text, note.links)))
        is NoteMarkdown.Block.Code -> out.add(TdApi.PageBlockPreformatted(TdApi.RichTextPlain(b.text), ""))
        is NoteMarkdown.Block.Embed -> out.add(TdApi.PageBlockParagraph(TdApi.RichTextItalic(TdApi.RichTextPlain("📎 " + b.target))))
        NoteMarkdown.Block.Rule -> out.add(TdApi.PageBlockDivider())
        is NoteMarkdown.Block.Table -> out.add(table(b, note.links))
      }
      i++
    }
    return TdApi.WebPageInstantView(out.toTypedArray(), 0, 2, false, true, null)
  }

  /** The "Linked from" rows: one link per note. */
  fun backlinks(rows: List<NoteRow>): List<TdApi.PageBlock> = rows.map { r ->
    val label = if (r.dir == "Daily") "Daily / " + r.title else r.title
    TdApi.PageBlockParagraph(TdApi.RichTextUrl(TdApi.RichTextPlain(label), uri(r.path), false))
  }

  fun uri(path: String): String = SusLink.note(path).toUri()

  /** The grey line under a workspace document's title: when it changed and, for a file, its size. */
  // feature: notes
  fun workspaceMeta(note: Note, day: String): String = listOfNotNull(
    if (note.isFile && note.size > 0) size(note.size) else null,
    if (day.isNotEmpty()) "Updated " + day else null,
  ).joinToString(" · ")

  /** "812 bytes", "10 KB", "4.2 MB". */
  fun size(bytes: Long): String {
    return when {
      bytes < 1024 -> "$bytes " + if (bytes == 1L) "byte" else "bytes"
      else -> me.jagajaga.suslik.core.UpdateDownload.size(bytes)
    }
  }

  /** Consecutive bullets as one list, deeper bullets nested in the item above them. */
  private fun list(items: List<NoteMarkdown.Block.Bullet>, links: Map<String, String?>): TdApi.PageBlockList {
    val out = ArrayList<TdApi.PageBlockListItem>()
    var i = 0
    while (i < items.size) {
      val b = items[i]
      var j = i + 1
      while (j < items.size && items[j].depth > b.depth) j++
      val inner = ArrayList<TdApi.PageBlock>()
      inner.add(TdApi.PageBlockParagraph(rich(b.text, links)))
      if (j > i + 1) inner.add(list(items.subList(i + 1, j), links))
      out.add(TdApi.PageBlockListItem(b.marker, inner.toTypedArray(), false, false, 0, ""))
      i = j
    }
    return TdApi.PageBlockList(out.toTypedArray())
  }

  /**
   * A markdown table as Instant View's: bordered, the header row bold on the theme's background, each column aligned as
   * its delimiter says. Instant View wraps cells at word breaks and scrolls the table sideways when it is still wider
   * than the screen.
   */
  /** Inline code up to this many characters does not wrap. */
  const val SHORT_CODE = 32

  /** Cells up to this many characters do not wrap. */
  const val SHORT_CELL = 24

  fun table(t: NoteMarkdown.Block.Table, links: Map<String, String?>): TdApi.PageBlockTable {
    fun align(a: NoteMarkdown.Align): TdApi.PageBlockHorizontalAlignment = when (a) {
      NoteMarkdown.Align.CENTER -> TdApi.PageBlockHorizontalAlignmentCenter()
      NoteMarkdown.Align.RIGHT -> TdApi.PageBlockHorizontalAlignmentRight()
      else -> TdApi.PageBlockHorizontalAlignmentLeft()
    }
    fun cell(cellSpans: List<NoteMarkdown.Span>, col: Int, header: Boolean): TdApi.PageBlockTableCell {
      // A short cell ("Item 1", "Jan 12", a name) stays on one line: the table grows and scrolls sideways rather than
      // breaking every cell into a column of single words. Longer text still wraps.
      val spans = if (plain(cellSpans).length > SHORT_CELL) cellSpans else cellSpans.map { sp ->
        when (sp) {
          is NoteMarkdown.Span.Text -> sp.copy(text = sp.text.replace(' ', '\u00A0'))
          is NoteMarkdown.Span.Wiki -> sp.copy(label = sp.label.replace(' ', '\u00A0'))
          is NoteMarkdown.Span.Url -> sp.copy(label = sp.label.replace(' ', '\u00A0'))
        }
      }
      val text = if (spans.isEmpty()) TdApi.RichTextPlain("") else rich(spans, links)
      return TdApi.PageBlockTableCell(if (header) TdApi.RichTextBold(text) else text, header, 1, 1,
        align(t.align.getOrElse(col) { NoteMarkdown.Align.NONE }), TdApi.PageBlockVerticalAlignmentTop())
    }
    val cells = ArrayList<Array<TdApi.PageBlockTableCell>>()
    cells.add(t.header.mapIndexed { k, c -> cell(c, k, true) }.toTypedArray())
    t.rows.forEach { r -> cells.add(r.mapIndexed { k, c -> cell(c, k, false) }.toTypedArray()) }
    return TdApi.PageBlockTable(TdApi.RichTextPlain(""), cells.toTypedArray(), true, false, false)
  }

  fun plain(spans: List<NoteMarkdown.Span>): String = spans.joinToString("") {
    when (it) {
      is NoteMarkdown.Span.Text -> it.text
      is NoteMarkdown.Span.Wiki -> it.label
      is NoteMarkdown.Span.Url -> it.label
    }
  }

  fun rich(spans: List<NoteMarkdown.Span>, links: Map<String, String?>): TdApi.RichText {
    val parts = spans.map { s ->
      when (s) {
        is NoteMarkdown.Span.Text -> {
          // Inline code is one word: its background is drawn once, not per word with gaps (short spans; long ones wrap).
          var r: TdApi.RichText = TdApi.RichTextPlain(if (s.code && s.text.length <= SHORT_CODE) s.text.replace(' ', '\u00A0') else s.text)
          if (s.code) r = TdApi.RichTextFixed(r)
          if (s.bold) r = TdApi.RichTextBold(r)
          if (s.italic) r = TdApi.RichTextItalic(r)
          if (s.strike) r = TdApi.RichTextStrikethrough(r)
          if (s.mark) r = TdApi.RichTextMarked(r)
          if (s.sup) r = TdApi.RichTextSuperscript(r)
          r
        }
        // In a table Obsidian writes [[target\|label]]; a server may keep that backslash in the link map's key.
        is NoteMarkdown.Span.Wiki -> (links[s.target] ?: links[s.target + "\\"])?.let { TdApi.RichTextUrl(TdApi.RichTextPlain(s.label), uri(it), false) }
          ?: TdApi.RichTextPlain(s.label)
        is NoteMarkdown.Span.Url -> TdApi.RichTextUrl(TdApi.RichTextPlain(s.label), s.url, false)
      }
    }
    return parts.singleOrNull() ?: TdApi.RichTexts(parts.toTypedArray())
  }
}
