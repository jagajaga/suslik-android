/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notes

import me.jagajaga.suslik.core.GatewayError
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.settings.tr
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
  val contentType: String = ""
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
        source, opt("kind") ?: MARKDOWN, name, o.optLong("size"), opt("contentType").orEmpty())
    }

    /** The "File not found" page of a workspace file the server no longer has ([path] as the link named it). */
    fun gone(path: String): Note = Note(path, tr("File not found", "Файл не найден"),
      listOf(NoteMarkdown.Block.Paragraph(listOf(NoteMarkdown.Span.Text(goneText(path))))),
      emptyMap(), emptyList(), null, null, 0, WORKSPACE, GONE, fileName(path))

    /** "<name> is no longer in the assistant's workspace. Ask Suslik to send it again." */
    fun goneText(path: String): String = fileName(path).let { name ->
      tr("$name is no longer in the assistant's workspace. Ask Suslik to send it again.",
        "«$name» больше нет в файлах ассистента. Попросите Суслика прислать его снова.")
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
        Message(tr("This server can't open assistant files yet.", "Этот сервер пока не открывает файлы ассистента."))
      e.code == "bad_path" -> Message(tr("Can't open this link: it points outside your notes and the assistant's workspace.",
        "Не открыть ссылку: она ведёт за пределы заметок и файлов ассистента."))
      else -> Message(e.message.ifEmpty { "?" })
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
    if (day.isNotEmpty()) tr("Updated ", "Изменено ") + day else null,
  ).joinToString(" · ")

  /** "812 bytes", "10 KB", "4.2 MB" (Russian: "10 КБ", "4,2 МБ"). */
  fun size(bytes: Long): String {
    val ru = java.util.Locale.getDefault().language == "ru"
    return when {
      bytes < 1024 -> "$bytes " + if (ru) "Б" else if (bytes == 1L) "byte" else "bytes"
      else -> me.jagajaga.suslik.core.UpdateDownload.size(bytes, ru)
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
          var r: TdApi.RichText = TdApi.RichTextPlain(s.text)
          if (s.code) r = TdApi.RichTextFixed(r)
          if (s.bold) r = TdApi.RichTextBold(r)
          if (s.italic) r = TdApi.RichTextItalic(r)
          if (s.strike) r = TdApi.RichTextStrikethrough(r)
          r
        }
        is NoteMarkdown.Span.Wiki -> links[s.target]?.let { TdApi.RichTextUrl(TdApi.RichTextPlain(s.label), uri(it), false) }
          ?: TdApi.RichTextPlain(s.label)
        is NoteMarkdown.Span.Url -> TdApi.RichTextUrl(TdApi.RichTextPlain(s.label), s.url, false)
      }
    }
    return parts.singleOrNull() ?: TdApi.RichTexts(parts.toTypedArray())
  }
}
