package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** "💾 Learned: updated `x`" notices: each skill name opens the skill (owner, 2026-11-15: "I want to be able to click and see it"). */
public class SkillNoticeTest {
  private static final long AT = 1_794_707_960L; // the notice's date, seconds

  @Test
  public void eachNamedSkillBecomesALinkWithTheNoticeTime () {
    String notice = "💾 Learned: updated `community-people-scouting` (Description covers reply follow-up); created `fresh-one`. "
      + "Say \"undo\" to revert this skill change.";
    TdApi.FormattedText f = Markdown.parse(SkillNotice.linkify(notice, AT));
    assertEquals("💾 Learned: updated community-people-scouting (Description covers reply follow-up); created fresh-one. "
      + "Say \"undo\" to revert this skill change.", f.text);
    int links = 0;
    for (TdApi.TextEntity e : f.entities) {
      if (!(e.type instanceof TdApi.TextEntityTypeTextUrl)) continue;
      links++;
      String name = f.text.substring(e.offset, e.offset + e.length);
      SusLink l = SusLink.parse(((TdApi.TextEntityTypeTextUrl) e.type).url);
      assertEquals(SusLink.Kind.SKILL, l.kind);
      assertEquals(name, l.id);
      assertEquals(Long.toString(AT * 1000L), l.tab);
    }
    assertEquals(2, links);
  }

  @Test
  public void otherTextIsLeftAlone () {
    String code = "I updated `community-people-scouting` for you.";
    assertEquals(code, SkillNotice.linkify(code, AT));
    assertEquals("💾 Learned: nothing named", SkillNotice.linkify("💾 Learned: nothing named", AT));
    assertNull(SkillNotice.linkify(null, AT));
  }

  @Test
  public void skillLinks () {
    assertEquals("suslik://skill/gmail-bulk-triage?at=5", SusLink.skill("gmail-bulk-triage", 5).toUri());
    assertEquals("suslik://skill/gmail-bulk-triage", SusLink.skill("gmail-bulk-triage", 0).toUri());
    assertEquals(SusLink.skill("a.b-c", 7), SusLink.parse("suslik://skill/a.b-c?at=7"));
    assertNull(SusLink.parse("suslik://skill/../etc"));
    assertNull(SusLink.parse("suslik://skill/A"));
    assertNull(SusLink.parse("suslik://skill/"));
    assertTrue(SusLink.parse("suslik://skill/x?at=oops").tab == null);
  }
}
