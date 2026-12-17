package me.jagajaga.suslik.core;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/** suslik:// links: what notifications, share targets and in-app links point at. */
public class SusLinkTest {
  @Test
  public void chatsAndChats () {
    assertEquals(SusLink.chats(), SusLink.parse("suslik://chats"));
    assertEquals(SusLink.chats(), SusLink.parse("SUSLIK://chats/"));
    SusLink c = SusLink.parse("suslik://chat/42?message=7");
    assertEquals(SusLink.Kind.CHAT, c.kind);
    assertEquals(42, c.chatId);
    assertEquals(7, c.messageId);
    assertEquals(0, SusLink.parse("suslik://chat/42").messageId);
    assertEquals("suslik://chat/42?message=7", SusLink.chat(42, 7).toUri());
    assertEquals("suslik://chat/42", SusLink.chat(42, 0).toUri());
  }

  @Test
  public void meetingsPeopleNotesInbox () {
    assertEquals(SusLink.meeting("rec 1"), SusLink.parse("suslik://meeting/rec%201"));
    assertEquals(SusLink.person("p-17"), SusLink.parse("suslik://person/p-17"));
    assertEquals(SusLink.note("Real Meetings/2026-10-31 Адриан.md"), SusLink.parse(SusLink.note("Real Meetings/2026-10-31 Адриан.md").toUri()));
    assertEquals("suslik://note/Daily/2026-11-01.md", SusLink.note("Daily/2026-11-01.md").toUri());
    assertEquals(SusLink.inbox(null), SusLink.parse("suslik://inbox"));
    assertEquals(SusLink.inbox("n5"), SusLink.parse("suslik://inbox/n5"));
    assertEquals(SusLink.people(null), SusLink.parse("suslik://people"));
    assertEquals(SusLink.people("voices"), SusLink.parse("suslik://people/voices"));
    assertEquals(SusLink.person("v_1", "info"), SusLink.parse("suslik://person/v_1?tab=info"));
    assertEquals("suslik://person/v_1?tab=chats", SusLink.person("v_1", "chats").toUri());
    assertEquals(SusLink.person("v_1"), SusLink.person("v_1", ""));
    org.junit.Assert.assertNotEquals(SusLink.person("v_1"), SusLink.person("v_1", "notes"));
    assertEquals(null, SusLink.parse("suslik://people/a/b"));
  }

  @Test
  public void roundTripsEverything () {
    for (SusLink l : new SusLink[] {SusLink.chats(), SusLink.chat(9, 3), SusLink.meeting("a+b/c?"), SusLink.person("Анна"), SusLink.person("p 1", "notes"), SusLink.people(null), SusLink.people("voices"), SusLink.note("a b/c+d.md"), SusLink.inbox("x"), SusLink.inbox(null)}) {
      assertEquals(l.toUri(), l, SusLink.parse(l.toUri()));
    }
  }

  /** A link that arrives is kept by its address, so a kind without one closes the app (SusLinks.keep). */
  @Test
  public void everyKindHasItsAddress () {
    SusLink[] one = {
      SusLink.chats(), SusLink.chat(9, 3), SusLink.meeting("r1"), SusLink.people("voices"), SusLink.person("p 1", "notes"),
      SusLink.note("a b.md"), SusLink.workspace("a b.md"), SusLink.inbox("n5"), SusLink.settings("circles"), SusLink.map(),
      SusLink.favourites(), SusLink.skill("tidy-up", 5), SusLink.newChat(), SusLink.folder(3), SusLink.newFolder(),
      SusLink.files(), SusLink.file("f1"), SusLink.graphs("circles", null), SusLink.live("start"), SusLink.memory("details"),
      SusLink.tidy(3), SusLink.asks(), SusLink.view("code", "e30")};
    java.util.EnumSet<SusLink.Kind> left = java.util.EnumSet.allOf(SusLink.Kind.class);
    for (SusLink l : one) {
      left.remove(l.kind);
      assertEquals(l.toUri(), l, SusLink.parse(l.toUri()));
    }
    assertEquals("kinds without an example here", java.util.EnumSet.noneOf(SusLink.Kind.class), left);
  }

  @Test
  public void rejectsWhatIsNotOurs () {
    assertNull(SusLink.parse(null));
    assertNull(SusLink.parse("https://t.me/x"));
    assertNull(SusLink.parse("suslik://unknown/1"));
    assertNull(SusLink.parse("suslik://chat/abc"));
    assertNull(SusLink.parse("suslik://chat/0"));
    assertNull(SusLink.parse("suslik://chat/5?message=-1"));
    assertNull(SusLink.parse("suslik://meeting/"));
    assertEquals(SusLink.meetings(), SusLink.parse("suslik://meetings"));
    assertEquals(SusLink.meeting("r1", "transcript"), SusLink.parse("suslik://meeting/r1?tab=transcript"));
    assertEquals("transcript", SusLink.parse(SusLink.meeting("r1", "transcript").toUri()).tab);
    assertNull(SusLink.parse("suslik://meeting/a/b"));
    // A note link with "..", or an absolute path, is not refused here any more: the gateway decides (it maps the bot's
    // paths into its workspace and refuses the rest with 400 bad_path), see WorkspaceLinksTest.
    assertEquals(SusLink.note("../secrets.md"), SusLink.parse("suslik://note/../secrets.md"));
    assertEquals(SusLink.note("a/../../b"), SusLink.parse("suslik://note/a/../../b"));
    assertEquals(SusLink.note("/etc/passwd"), SusLink.parse("suslik://note//etc/passwd"));
    assertNull(SusLink.parse("suslik://note/%00.md"));
    assertNull(SusLink.parse("suslik://chats/extra"));
  }

  @org.junit.Test
  public void settingsPages () {
    org.junit.Assert.assertEquals("suslik://settings", SusLink.settings(null).toUri());
    org.junit.Assert.assertEquals(SusLink.Kind.SETTINGS, SusLink.parse("suslik://settings").kind);
    org.junit.Assert.assertNull(SusLink.parse("suslik://settings").id);
    org.junit.Assert.assertEquals("meetings", SusLink.parse("suslik://settings/meetings").id);
    org.junit.Assert.assertNull(SusLink.parse("suslik://settings/a/b"));
  }

  @Test
  public void aConnectorProposalOpensItsApprovalSheet () {
    // The Inbox item "Approve the Weather connector?" links suslik://connector-proposal/<id> (docs/API.md "Connector framework").
    SusLink l = SusLink.parse("suslik://connector-proposal/p_7Kx-2");
    assertEquals(SusLink.Kind.SETTINGS, l.kind);
    assertEquals("connector-proposal-p_7Kx-2", l.id);
    assertEquals("suslik://settings/connector-proposal-p_7Kx-2", l.toUri());
    assertEquals(l, SusLink.parse(l.toUri()));
    assertNull(SusLink.parse("suslik://connector-proposal/"));
    assertNull(SusLink.parse("suslik://connector-proposal/a/b"));
    assertNull(SusLink.parse("suslik://connector-proposal/a%20b"));
  }

  @Test
  public void notesPageAndMap () {
    assertEquals("suslik://notes", SusLink.notes().toUri());
    assertEquals(SusLink.notes(), SusLink.parse("suslik://notes"));
    assertNull(SusLink.parse("suslik://notes").id);
    assertNull(SusLink.parse("suslik://note/"));
    assertEquals("suslik://map", SusLink.map().toUri());
    assertEquals(SusLink.map(), SusLink.parse("suslik://map"));
    SusLink p = SusLink.parse("suslik://map/person/p%2017");
    assertEquals("p 17", p.mapPerson());
    assertNull(p.mapMeeting());
    assertEquals("r1", SusLink.parse("suslik://map/meeting/r1").mapMeeting());
    for (SusLink l : new SusLink[] {SusLink.mapOfPerson("Анна/b"), SusLink.mapAtMeeting("x:y"), SusLink.notes()}) {
      assertEquals(l.toUri(), l, SusLink.parse(l.toUri()));
    }
    assertNull(SusLink.parse("suslik://map/place/1"));
    assertNull(SusLink.parse("suslik://map/person/"));
    assertNull(SusLink.parse("suslik://map/person/a/b"));
    assertNull(SusLink.parse("suslik://notes/x"));
  }

  @Test
  public void graphs () {
    assertEquals(SusLink.graphs(null, null), SusLink.parse("suslik://graphs"));
    assertEquals(SusLink.graphs("pulse", null), SusLink.parse("suslik://graphs/pulse"));
    assertEquals(SusLink.graphs("person", "p_0123456789"), SusLink.parse("suslik://graphs/person/p_0123456789"));
    assertEquals(SusLink.graphs("intro", "Илья Петров"), SusLink.parse(SusLink.graphs("intro", "Илья Петров").toUri()));
    assertEquals("suslik://graphs/meetings?days=14", SusLink.graphs("meetings", "14").toUri());
    assertEquals(SusLink.graphs("meetings", "14"), SusLink.parse("suslik://graphs/meetings?days=14"));
    assertEquals(SusLink.graphs("meetings", null), SusLink.parse("suslik://graphs/meetings?days=9999"));
    assertNull(SusLink.parse("suslik://graphs/nope"));
    assertNull(SusLink.parse("suslik://graphs/pulse/x"));
    assertEquals(SusLink.graphs("person", null), SusLink.parse("suslik://graphs/person/"));
    assertNull(SusLink.parse("suslik://graphs/person/a/b"));
  }

  @Test
  public void memory () {
    assertEquals(SusLink.memory(), SusLink.parse("suslik://memory"));
    assertEquals("suslik://memory", SusLink.memory().toUri());
    assertNull(SusLink.parse("suslik://memory/x"));
    // Data health's old place in Graphs opens the Memory page, where it is now.
    assertEquals(SusLink.memory(), SusLink.parse("suslik://graphs/health"));
    assertNull(SusLink.parse("suslik://graphs/health/x"));
  }
}
