/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notes

/**
 * Obsidian markdown, cut down to what reads well on a phone: headings (ATX and setext), paragraphs, lists (nested, tasks),
 * quotes and callouts, code blocks, rules, GitHub tables, footnotes, embeds and images (as their name) and inline
 * bold / italic / code / strike / highlight / links / wiki-links, with CommonMark backslash escapes. YAML front matter
 * is left out. Pure Kotlin (no Android types) so it is unit-testable; the page side only styles the result.
 */
object NoteMarkdown {
  enum class Align { NONE, LEFT, CENTER, RIGHT }

  /** A task's marker: Instant View draws both as the app's checkbox (PageBlock.ListItemInfo.task). */
  const val TASK_OPEN = "☐"
  const val TASK_DONE = "☑"

  sealed interface Block {
    data class Heading(val level: Int, val text: List<Span>) : Block
    data class Paragraph(val text: List<Span>) : Block
    data class Bullet(val depth: Int, val marker: String, val text: List<Span>) : Block
    data class Quote(val text: List<Span>) : Block
    data class Code(val text: String) : Block
    data class Embed(val target: String) : Block
    data object Rule : Block
    /** A GitHub table: [header] cells, one [align] per column, and [rows] padded or cut to the header's width. */
    data class Table(val header: List<List<Span>>, val align: List<Align>, val rows: List<List<List<Span>>>) : Block
  }

  sealed interface Span {
    data class Text(
      val text: String, val bold: Boolean = false, val italic: Boolean = false, val code: Boolean = false,
      val strike: Boolean = false, val mark: Boolean = false, val sup: Boolean = false,
    ) : Span
    /** [[target|label]]: resolved later against the note's link map. */
    data class Wiki(val target: String, val label: String) : Span
    data class Url(val url: String, val label: String) : Span
  }

  private val HEADING = Regex("^(#{1,6})\\s+(.*)$")
  private val RULE = Regex("^([-*_])(?:[ \\t]*\\1){2,}$")
  private val EMBED = Regex("^!\\[\\[([^\\]|]+)(\\|[^\\]]*)?]]$")
  private val ITEM = Regex("^(\\s*)([-*+]|\\d+[.)])\\s+(.*)$")
  private val TASK = Regex("^\\[([ xX])]\\s+(.*)$")
  private val FOOTNOTE_DEF = Regex("^\\[\\^([^\\]\\s]+)]:\\s*(.*)$")
  private val DELIMITER_CELL = Regex("^:?-+:?$")

  fun parse(md: String): List<Block> {
    val out = ArrayList<Block>()
    var text = md.replace("\r\n", "\n").replace(Regex("<!--[\\s\\S]*?-->"), "")
    // YAML front matter (Obsidian properties) is not part of the note's body.
    Regex("^---[ \\t]*\\n[\\s\\S]*?\\n---[ \\t]*(\\n|$)").find(text)?.let { text = text.substring(it.range.last + 1) }
    val lines = text.split('\n')
    val footnotes = ArrayList<Block>()
    val para = StringBuilder()
    fun flush() {
      if (para.isNotBlank()) out.add(Block.Paragraph(inline(para.toString().trim())))
      para.setLength(0)
    }
    var i = 0
    while (i < lines.size) {
      val line = lines[i]
      val t = line.trim()
      val fence = Regex("^(`{3,}|~{3,})").find(t)?.value
      when {
        fence != null -> {
          flush()
          val code = StringBuilder()
          i++
          while (i < lines.size && !lines[i].trim().startsWith(fence)) { code.append(lines[i]).append('\n'); i++ }
          out.add(Block.Code(code.toString().trimEnd()))
        }
        t.isEmpty() -> flush()
        // Setext headings: "Title" underlined with === or ---.
        para.isNotEmpty() && Regex("^=+$").matches(t) -> {
          out.add(Block.Heading(1, inline(para.toString().trim()))); para.setLength(0)
        }
        para.isNotEmpty() && Regex("^-+$").matches(t) -> {
          out.add(Block.Heading(2, inline(para.toString().trim()))); para.setLength(0)
        }
        HEADING.matchEntire(t) != null -> {
          flush()
          val m = HEADING.matchEntire(t)!!
          out.add(Block.Heading(m.groupValues[1].length, inline(m.groupValues[2].trim().trimEnd('#').trim())))
        }
        RULE.matches(t) -> { flush(); out.add(Block.Rule) }
        EMBED.matchEntire(t) != null -> {
          flush()
          out.add(Block.Embed(EMBED.find(t)!!.groupValues[1].trim()))
        }
        t.contains('|') && i + 1 < lines.size && delimiterRow(lines[i + 1]) != null &&
          cells(t).size == delimiterRow(lines[i + 1])!!.size -> {
          flush()
          val align = delimiterRow(lines[i + 1])!!
          val header = cells(t).map { inline(it) }
          val rows = ArrayList<List<List<Span>>>()
          i += 2
          while (i < lines.size && lines[i].isNotBlank() && lines[i].contains('|')) {
            val c = cells(lines[i].trim())
            rows.add(List(align.size) { k -> inline(c.getOrElse(k) { "" }) })
            i++
          }
          out.add(Block.Table(header, align, rows))
          continue
        }
        t.startsWith(">") -> {
          flush()
          // Nested quotes are drawn as one; a callout header "> [!note] Title" becomes its title.
          val q = t.replace(Regex("^(>\\s?)+"), "").trim().replace(Regex("^\\[![^\\]]+][+-]?\\s*"), "")
          if (q.isNotEmpty()) out.add(Block.Quote(inline(q)))
        }
        FOOTNOTE_DEF.matchEntire(t) != null -> {
          flush()
          val m = FOOTNOTE_DEF.matchEntire(t)!!
          footnotes.add(Block.Paragraph(listOf(Span.Text(m.groupValues[1], sup = true), Span.Text(" ")) + inline(m.groupValues[2])))
        }
        ITEM.matchEntire(line) != null -> {
          flush()
          val m = ITEM.matchEntire(line)!!
          val depth = m.groupValues[1].replace("\t", "  ").length / 2
          var item = m.groupValues[3]
          var marker = if (m.groupValues[2][0].isDigit()) m.groupValues[2] else "•"
          TASK.matchEntire(item)?.let { c -> marker = if (c.groupValues[1] == " ") TASK_OPEN else TASK_DONE; item = c.groupValues[2] }
          out.add(Block.Bullet(depth.coerceAtMost(4), marker, inline(item)))
        }
        // An indented line under a list item continues that item.
        para.isEmpty() && line.first().isWhitespace() && out.lastOrNull() is Block.Bullet -> {
          val b = out.removeAt(out.size - 1) as Block.Bullet
          out.add(b.copy(text = b.text + Span.Text("\n") + inline(t)))
        }
        else -> {
          // A line break is shown as one, as Obsidian does by default; a trailing backslash (CommonMark's hard break) goes.
          if (para.isNotEmpty()) para.append('\n')
          val escapedBreak = Regex("(^|[^\\\\])(\\\\\\\\)*\\\\$").containsMatchIn(t)
          para.append(if (escapedBreak) t.dropLast(1).trimEnd() else t)
        }
      }
      i++
    }
    flush()
    if (footnotes.isNotEmpty()) { out.add(Block.Rule); out.addAll(footnotes) }
    return out
  }

  /** The alignment of each column if [line] is a table's delimiter row ("| :-- | :-: | --: |"), else null. */
  fun delimiterRow(line: String): List<Align>? {
    val t = line.trim()
    if (!t.contains('-') || !(t.contains('|') || t.contains(':'))) return null
    val c = cells(t)
    if (c.isEmpty() || c.any { !DELIMITER_CELL.matches(it) }) return null
    return c.map {
      when {
        it.startsWith(':') && it.endsWith(':') -> Align.CENTER
        it.endsWith(':') -> Align.RIGHT
        it.startsWith(':') -> Align.LEFT
        else -> Align.NONE
      }
    }
  }

  /**
   * A table row's cells, trimmed: split on "|" except an escaped "\|" (which becomes "|", as in GitHub) and a "|" inside
   * a [[wiki|label]] link; the optional outer pipes are dropped.
   */
  fun cells(row: String): List<String> {
    var s = row.trim()
    if (s.startsWith('|')) s = s.substring(1)
    if (s.endsWith('|') && !s.endsWith("\\|")) s = s.dropLast(1)
    val out = ArrayList<String>()
    val cur = StringBuilder()
    var wiki = 0
    var k = 0
    while (k < s.length) {
      val ch = s[k]
      when {
        ch == '\\' && k + 1 < s.length && s[k + 1] == '|' -> { cur.append('|'); k++ }
        s.startsWith("[[", k) -> { wiki++; cur.append("[["); k++ }
        s.startsWith("]]", k) && wiki > 0 -> { wiki--; cur.append("]]"); k++ }
        ch == '|' && wiki == 0 -> { out.add(cur.toString().trim()); cur.setLength(0) }
        else -> cur.append(ch)
      }
      k++
    }
    out.add(cur.toString().trim())
    return out
  }

  private val INLINE = Regex(
    "\\[\\[([^\\]|#\\n]*)(#[^\\]|\\n]*)?(?:\\|([^\\]\\n]*))?]]" + // 1 target, 2 heading, 3 label
      "|!\\[\\[([^\\]\\n]+)]]" + // 4 inline embed
      "|!\\[([^\\]\\n]*)]\\(([^)\\s]+)[^)]*\\)" + // 5 image alt, 6 image url
      "|\\[\\^([^\\]\\s]+)]" + // 7 footnote reference
      "|\\[([^\\]\\n]+)]\\(([^)\\s]+)\\)" + // 8 label, 9 url
      "|`([^`\\n]+)`" + // 10 code
      "|\\*\\*([^*\\n]+)\\*\\*|__([^_\\n]+)__" + // 11, 12 bold
      "|~~([^~\\n]+)~~" + // 13 strike
      "|==([^=\\n]+)==" + // 14 highlight
      "|(?<![\\w*])\\*([^*\\n]+)\\*(?!\\w)|(?<!\\w)_([^_\\n]+)_(?!\\w)" + // 15, 16 italic
      "|(https?://[^\\s)]+)", // 17 bare url
  )

  /** Escaped ASCII punctuation is hidden from the markup as a private-use character until the spans are built. */
  private const val ESCAPED = 0xE000
  private val ESCAPE = Regex("\\\\([!-/:-@\\[-`{-~])")

  private fun hide(s: String) = ESCAPE.replace(s) { (ESCAPED + it.groupValues[1][0].code).toChar().toString() }

  /** [code]: inside a code span an escape is not one, so its backslash comes back. */
  private fun show(s: String, code: Boolean = false): String {
    if (s.none { it.code in ESCAPED..ESCAPED + 0x7F }) return s
    val b = StringBuilder()
    for (ch in s) {
      if (ch.code in ESCAPED..ESCAPED + 0x7F) { if (code) b.append('\\'); b.append((ch.code - ESCAPED).toChar()) } else b.append(ch)
    }
    return b.toString()
  }

  fun inline(raw: String): List<Span> {
    val s = hide(raw)
    val out = ArrayList<Span>()
    fun text(t: String) { if (t.isNotEmpty()) out.add(Span.Text(show(t))) }
    var at = 0
    for (m in INLINE.findAll(s)) {
      text(s.substring(at, m.range.first))
      val g = m.groups
      fun v(n: Int) = show(g[n]!!.value)
      when {
        g[1] != null -> {
          val target = v(1).trim()
          val heading = g[2]?.let { show(it.value).removePrefix("#").trim() }.orEmpty()
          val label = g[3]?.let { show(it.value).trim() }?.takeIf { it.isNotEmpty() }
          if (target.isEmpty()) out.add(Span.Text(label ?: heading)) // [[#Heading]]: a place in this note
          else out.add(Span.Wiki(target, label ?: target.substringAfterLast('/')))
        }
        g[4] != null -> out.add(Span.Text("📎 " + v(4).substringBefore('|').trim(), italic = true))
        g[5] != null -> {
          val url = v(6)
          val label = "🖼 " + v(5).substringBefore('|').trim().ifEmpty { url.substringAfterLast('/') }
          out.add(if (url.startsWith("http://") || url.startsWith("https://")) Span.Url(url, label) else Span.Text(label, italic = true))
        }
        g[7] != null -> out.add(Span.Text(v(7), sup = true))
        g[8] != null -> {
          val url = v(9)
          val label = v(8)
          out.add(
            when {
              Regex("^(https?|mailto|tel|obsidian):", RegexOption.IGNORE_CASE).containsMatchIn(url) -> Span.Url(url, label)
              // [label](Other%20note.md): a markdown link to another note, as a wiki-link.
              !url.contains(':') -> Span.Wiki(runCatching { java.net.URLDecoder.decode(url.replace("+", "%2B"), "UTF-8") }
                .getOrDefault(url).substringBefore('#').removeSuffix(".md"), label)
              else -> Span.Text(label)
            },
          )
        }
        g[10] != null -> out.add(Span.Text(show(g[10]!!.value, code = true), code = true))
        g[11] != null || g[12] != null -> out.add(Span.Text(show((g[11] ?: g[12])!!.value), bold = true))
        g[13] != null -> out.add(Span.Text(v(13), strike = true))
        g[14] != null -> out.add(Span.Text(v(14), mark = true))
        g[15] != null || g[16] != null -> out.add(Span.Text(show((g[15] ?: g[16])!!.value), italic = true))
        g[17] != null -> out.add(Span.Url(v(17), v(17)))
      }
      at = m.range.last + 1
    }
    text(s.substring(at))
    return out
  }
}
