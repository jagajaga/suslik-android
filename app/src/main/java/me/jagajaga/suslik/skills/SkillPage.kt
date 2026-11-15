/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.skills

import me.jagajaga.suslik.notes.Note
import me.jagajaga.suslik.notes.NoteMarkdown
import me.jagajaga.suslik.notes.NotePage
import org.drinkless.tdlib.TdApi
import org.json.JSONObject

/** One line of a change: ' ' kept, '+' added, '-' removed, '…' [skipped] unchanged lines left out. */
data class DiffLine(val op: Char, val text: String, val skipped: Int = 0)

/** What the change a "💾 Learned" notice announced did to the skill. */
data class SkillChange(val at: Long, val created: Boolean, val archived: Boolean, val added: Int, val removed: Int, val diff: List<DiffLine>?)

/** A learned skill as the gateway returns it (/api/v1/skills/<name>). */
data class Skill(
  val name: String, val title: String, val description: String, val markdown: String, val archived: Boolean,
  val updatedAt: Long, val versions: Int, val change: SkillChange?,
) {
  companion object {
    fun parse(o: JSONObject): Skill {
      val c = o.optJSONObject("change")
      val change = c?.let {
        val d = it.optJSONArray("diff")
        val diff = d?.let { a ->
          (0 until a.length()).map { i ->
            val x = a.getJSONObject(i)
            DiffLine(x.optString("op", " ").firstOrNull() ?: ' ', x.optString("text"), x.optInt("skipped"))
          }
        }
        SkillChange(it.optLong("at"), it.optBoolean("created"), it.optBoolean("archived"), it.optInt("added"), it.optInt("removed"), diff)
      }
      val name = o.getString("name")
      return Skill(name, o.optString("title").ifEmpty { name }, o.optString("description"), o.optString("markdown"),
        o.optBoolean("archived"), o.optLong("updatedAt"), o.optInt("versions"), change)
    }
  }
}

/**
 * A skill as an Instant View page: its heading as the title, "skill-name · Updated …" under it, what it is for, then
 * "What changed" (added lines highlighted, removed ones struck through, a few unchanged lines around them), then the
 * whole skill. Pure (TdApi objects only), so it is unit-tested on the JVM.
 */
object SkillPage {
  fun build(skill: Skill, when_: (Long) -> String): TdApi.WebPageInstantView {
    val blocks = NoteMarkdown.parse(skill.markdown)
    val h1 = (blocks.firstOrNull() as? NoteMarkdown.Block.Heading)?.takeIf { it.level == 1 }?.let { NotePage.plain(it.text).trim() }
    val title = h1?.takeIf { it.isNotEmpty() } ?: skill.title
    val meta = listOfNotNull(
      skill.name.takeIf { it != title },
      if (skill.archived) "Archived" else null,
      if (skill.updatedAt > 0) "Updated " + when_(skill.updatedAt) else null,
      if (skill.versions > 1) "${skill.versions} versions" else null,
    ).joinToString(" · ")
    val note = Note("skill/" + skill.name, title, blocks, emptyMap(), emptyList(), null, null, skill.updatedAt / 1000)
    val page = NotePage.build(note, meta).blocks.toMutableList()
    // After the title and the grey line: what it is for, then the change.
    var at = page.indexOfFirst { it is TdApi.PageBlockAuthorDate }.takeIf { it >= 0 } ?: page.indexOfFirst { it is TdApi.PageBlockTitle }
    val top = ArrayList<TdApi.PageBlock>()
    if (skill.description.isNotBlank()) top.add(TdApi.PageBlockParagraph(NotePage.rich(NoteMarkdown.inline(skill.description.trim()), emptyMap()))) // body size: a subtitle outsized the title
    skill.change?.let { top.addAll(change(it, when_)) }
    if (top.isNotEmpty()) {
      page.addAll(at + 1, top)
      at += top.size
      if (at + 1 < page.size) page.add(at + 1, TdApi.PageBlockHeader(TdApi.RichTextPlain("The skill")))
    }
    return TdApi.WebPageInstantView(page.toTypedArray(), 0, 2, false, true, null)
  }

  fun change(c: SkillChange, when_: (Long) -> String): List<TdApi.PageBlock> {
    val out = ArrayList<TdApi.PageBlock>()
    val head = when {
      c.created -> "New skill"
      c.archived -> "Archived"
      else -> "What changed"
    }
    out.add(TdApi.PageBlockHeader(TdApi.RichTextPlain(head)))
    val counts = listOfNotNull(
      if (c.at > 0) when_(c.at) else null,
      if (!c.created && c.added > 0) "${c.added} ${if (c.added == 1) "line" else "lines"} added" else null,
      if (!c.created && c.removed > 0) "${c.removed} removed" else null,
    ).joinToString(" · ")
    if (counts.isNotEmpty()) out.add(TdApi.PageBlockParagraph(TdApi.RichTextItalic(TdApi.RichTextPlain(counts))))
    // A new skill is all additions: the whole skill follows anyway.
    if (c.created || c.diff == null) return out
    var lastWasGap = true
    for (d in c.diff) {
      when (d.op) {
        '+' -> line(d.text)?.let { out.add(TdApi.PageBlockParagraph(TdApi.RichTextMarked(it))); lastWasGap = false }
        '-' -> line(d.text)?.let { out.add(TdApi.PageBlockParagraph(TdApi.RichTextStrikethrough(it))); lastWasGap = false }
        '…' -> if (!lastWasGap) { out.add(TdApi.PageBlockDivider()); lastWasGap = true }
        else -> line(d.text)?.let { out.add(TdApi.PageBlockParagraph(it)); lastWasGap = false }
      }
    }
    if (out.last() is TdApi.PageBlockDivider) out.removeAt(out.size - 1)
    return out
  }

  /** One markdown line as shown text: list markers as "•", heading marks dropped (headings bold); null when blank. */
  fun line(src: String): TdApi.RichText? {
    var s = src.trim()
    if (s.isEmpty() || s == "---") return null
    var bold = false
    Regex("^#{1,6}\\s+").find(s)?.let { s = s.substring(it.range.last + 1); bold = true }
    Regex("^[-*+]\\s+(\\[[ xX]]\\s+)?").find(s)?.let { s = "• " + s.substring(it.range.last + 1) }
    val r = NotePage.rich(NoteMarkdown.inline(s), emptyMap())
    return if (bold) TdApi.RichTextBold(r) else r
  }
}
