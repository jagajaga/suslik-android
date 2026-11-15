package me.jagajaga.suslik.skills

import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A learned skill as the page a tap on a "💾 Learned" notice opens (owner, 2026-11-15: "click and see it"). */
class SkillPageTest {
  private fun text(r: TdApi.RichText): String = when (r) {
    is TdApi.RichTextPlain -> r.text
    is TdApi.RichTexts -> r.texts.joinToString("") { text(it) }
    is TdApi.RichTextUrl -> text(r.text)
    is TdApi.RichTextBold -> text(r.text)
    is TdApi.RichTextItalic -> text(r.text)
    is TdApi.RichTextFixed -> text(r.text)
    is TdApi.RichTextStrikethrough -> "~" + text(r.text) + "~"
    is TdApi.RichTextMarked -> "+" + text(r.text) + "+"
    else -> "?"
  }

  private fun shown(b: TdApi.PageBlock): String = when (b) {
    is TdApi.PageBlockTitle -> "T:" + text(b.title)
    is TdApi.PageBlockAuthorDate -> "M:" + text(b.author)
    is TdApi.PageBlockSubtitle -> "S:" + text(b.subtitle)
    is TdApi.PageBlockHeader -> "H:" + text(b.header)
    is TdApi.PageBlockSubheader -> "h:" + text(b.subheader)
    is TdApi.PageBlockParagraph -> text(b.text)
    is TdApi.PageBlockDivider -> "---"
    is TdApi.PageBlockList -> "list"
    else -> b.javaClass.simpleName
  }

  private val json = """
    {"name":"community-people-scouting","title":"community-people-scouting","description":"Find people **worth** meeting",
     "markdown":"# Community people scouting\n\nIntro.\n\n## Send\n- Send it.\n","archived":false,"updatedAt":1794707960579,"versions":8,
     "change":{"at":1794707960579,"created":false,"archived":false,"added":2,"removed":1,"diff":[
       {"op":"…","skipped":12},{"op":" ","text":"## Send"},{"op":"-","text":"- Send."},{"op":"+","text":"- Send it."},
       {"op":"+","text":"## Follow up"},{"op":"…","skipped":3}]}}
  """.trimIndent()

  @Test
  fun whatChangedComesFirstThenTheWholeSkill() {
    val skill = Skill.parse(JSONObject(json))
    val page = SkillPage.build(skill) { "Nov 15" }.pageBlocks.map(::shown)
    assertEquals(listOf(
      "T:Community people scouting",
      "M:community-people-scouting · Updated Nov 15 · 8 versions",
      "S:Find people worth meeting",
      "H:What changed",
      "Nov 15 · 2 lines added · 1 removed",
      "Send", "~• Send.~", "+• Send it.+", "+Follow up+",
      "H:The skill",
      "Intro.", "H:Send", "list",
    ), page)
  }

  @Test
  fun aNewSkillIsNotListedTwice() {
    val o = JSONObject(json)
    o.getJSONObject("change").put("created", true)
    val page = SkillPage.build(Skill.parse(o)) { "Nov 15" }.pageBlocks.map(::shown)
    assertTrue(page.contains("H:New skill"))
    assertTrue(page.none { it.startsWith("+") || it.startsWith("~") })
  }

  @Test
  fun theDemoSkillBuilds() {
    val s = SkillsDemo.skill("community-people-scouting")!!
    val page = SkillPage.build(s) { "Nov 13" }.pageBlocks.map(::shown)
    assertEquals("T:Community people scouting", page.first())
    assertTrue(page.contains("H:What changed") && page.contains("H:The skill"))
  }
}
