/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notes

/**
 * Obsidian markdown, cut down to what reads well on a phone: headings, paragraphs, lists, quotes and
 * callouts, code blocks, rules, embeds (as their name) and inline bold / italic / code / links / wiki-links.
 * Pure Kotlin (no Android types) so it is unit-testable; the Compose side only styles the result.
 */
object NoteMarkdown {
  sealed interface Block {
    data class Heading(val level: Int, val text: List<Span>) : Block
    data class Paragraph(val text: List<Span>) : Block
    data class Bullet(val depth: Int, val marker: String, val text: List<Span>) : Block
    data class Quote(val text: List<Span>) : Block
    data class Code(val text: String) : Block
    data class Embed(val target: String) : Block
    data object Rule : Block
  }

  sealed interface Span {
    data class Text(val text: String, val bold: Boolean = false, val italic: Boolean = false, val code: Boolean = false, val strike: Boolean = false) : Span
    /** [[target|label]]: resolved later against the note's link map. */
    data class Wiki(val target: String, val label: String) : Span
    data class Url(val url: String, val label: String) : Span
  }

  fun parse(md: String): List<Block> {
    val out = ArrayList<Block>()
    val lines = md.replace(Regex("<!--[\\s\\S]*?-->"), "").replace("\r\n", "\n").split('\n')
    val para = StringBuilder()
    fun flush() {
      if (para.isNotBlank()) out.add(Block.Paragraph(inline(para.toString().trim())))
      para.setLength(0)
    }
    var i = 0
    while (i < lines.size) {
      val line = lines[i]
      val t = line.trim()
      when {
        t.startsWith("```") -> {
          flush()
          val code = StringBuilder()
          i++
          while (i < lines.size && !lines[i].trim().startsWith("```")) { code.append(lines[i]).append('\n'); i++ }
          out.add(Block.Code(code.toString().trimEnd()))
        }
        t.isEmpty() -> flush()
        Regex("^(#{1,6})\\s+(.*)$").matchEntire(t) != null -> {
          flush()
          val m = Regex("^(#{1,6})\\s+(.*)$").matchEntire(t)!!
          out.add(Block.Heading(m.groupValues[1].length, inline(m.groupValues[2].trim().trimEnd('#').trim())))
        }
        Regex("^(-{3,}|\\*{3,}|_{3,})$").matches(t) -> { flush(); out.add(Block.Rule) }
        Regex("^!\\[\\[([^\\]|]+)(\\|[^\\]]*)?]]$").matchEntire(t) != null -> {
          flush()
          out.add(Block.Embed(Regex("^!\\[\\[([^\\]|]+)").find(t)!!.groupValues[1].trim()))
        }
        t.startsWith(">") -> {
          flush()
          // Callout header "> [!note] Title" becomes its title.
          val q = t.removePrefix(">").trim().replace(Regex("^\\[![^\\]]+][+-]?\\s*"), "")
          if (q.isNotEmpty()) out.add(Block.Quote(inline(q)))
        }
        Regex("^(\\s*)([-*+]|\\d+[.)])\\s+(.*)$").matchEntire(line) != null -> {
          flush()
          val m = Regex("^(\\s*)([-*+]|\\d+[.)])\\s+(.*)$").matchEntire(line)!!
          val depth = m.groupValues[1].replace("\t", "  ").length / 2
          var text = m.groupValues[3]
          var marker = if (m.groupValues[2][0].isDigit()) m.groupValues[2] else "•"
          Regex("^\\[([ xX])]\\s+(.*)$").matchEntire(text)?.let { c -> marker = if (c.groupValues[1] == " ") "☐" else "☑"; text = c.groupValues[2] }
          out.add(Block.Bullet(depth.coerceAtMost(4), marker, inline(text)))
        }
        else -> { if (para.isNotEmpty()) para.append(' '); para.append(t) }
      }
      i++
    }
    flush()
    return out
  }

  private val INLINE = Regex(
    "\\[\\[([^\\]|#\\n]+)(#[^\\]|\\n]*)?(?:\\|([^\\]\\n]*))?]]" + // 1 target, 2 heading, 3 label
      "|!\\[\\[([^\\]\\n]+)]]" + // 4 inline embed
      "|\\[([^\\]\\n]+)]\\((https?://[^)\\s]+)\\)" + // 5 label, 6 url
      "|`([^`\\n]+)`" + // 7 code
      "|\\*\\*([^*\\n]+)\\*\\*|__([^_\\n]+)__" + // 8, 9 bold
      "|~~([^~\\n]+)~~" + // 10 strike
      "|(?<![\\w*])\\*([^*\\n]+)\\*(?!\\w)|(?<!\\w)_([^_\\n]+)_(?!\\w)" + // 11, 12 italic
      "|(https?://[^\\s)]+)", // 13 bare url
  )

  fun inline(s: String): List<Span> {
    val out = ArrayList<Span>()
    var at = 0
    for (m in INLINE.findAll(s)) {
      if (m.range.first > at) out.add(Span.Text(s.substring(at, m.range.first)))
      val g = m.groups
      when {
        g[1] != null -> out.add(Span.Wiki(g[1]!!.value.trim(), g[3]?.value?.trim()?.takeIf { it.isNotEmpty() } ?: g[1]!!.value.trim().substringAfterLast('/')))
        g[4] != null -> out.add(Span.Text("📎 " + g[4]!!.value.substringBefore('|').trim(), italic = true))
        g[5] != null -> out.add(Span.Url(g[6]!!.value, g[5]!!.value))
        g[7] != null -> out.add(Span.Text(g[7]!!.value, code = true))
        g[8] != null || g[9] != null -> out.add(Span.Text((g[8] ?: g[9])!!.value, bold = true))
        g[10] != null -> out.add(Span.Text(g[10]!!.value, strike = true))
        g[11] != null || g[12] != null -> out.add(Span.Text((g[11] ?: g[12])!!.value, italic = true))
        g[13] != null -> out.add(Span.Url(g[13]!!.value, g[13]!!.value))
      }
      at = m.range.last + 1
    }
    if (at < s.length) out.add(Span.Text(s.substring(at)))
    return out
  }
}
