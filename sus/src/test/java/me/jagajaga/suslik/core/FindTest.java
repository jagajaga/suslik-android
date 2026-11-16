package me.jagajaga.suslik.core;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Universal search: requests, the gateway's answer, paging, chips, hints, recents and where results open. */
public class FindTest {
  static final String ANSWER = "{\"query\":{\"text\":\"grisha from:owen\",\"filters\":{\"chips\":["
    + "{\"kind\":\"person\",\"value\":\"Owen\",\"raw\":\"from:owen\"},{\"kind\":\"type\",\"value\":\"meeting,file\",\"raw\":\"type:meeting,file\"}]}},"
    + "\"topHit\":{\"type\":\"person\",\"kind\":\"person\",\"ref\":\"person:p1\",\"title\":\"Гриша Петров\",\"titleHighlights\":[[0,5]],"
    + "\"why\":[\"title\",\"translit\"],\"deepLink\":\"suslik://person/p1\",\"personId\":\"p1\"},"
    + "\"groups\":["
    + "{\"type\":\"person\",\"title\":\"People\",\"total\":2,\"more\":false,\"cursor\":null,\"items\":["
    + "  {\"type\":\"person\",\"kind\":\"person\",\"ref\":\"person:p1\",\"title\":\"Гриша Петров\",\"deepLink\":\"suslik://person/p1\"},"
    + "  {\"type\":\"person\",\"kind\":\"person\",\"ref\":\"person:p2\",\"title\":\"Гриша Ли\",\"deepLink\":\"suslik://person/p2\"}]},"
    + "{\"type\":\"meeting\",\"title\":\"Meetings\",\"total\":12,\"more\":true,\"cursor\":\"c5\",\"items\":["
    + "  {\"type\":\"meeting\",\"kind\":\"meeting\",\"ref\":\"meeting:r1\",\"title\":\"Sync\",\"snippet\":\"we agreed with Grisha\",\"highlights\":[[15,21],[40,90],[-1,3],[16,18]],"
    + "   \"meetingId\":\"r1\",\"deepLink\":\"suslik://meeting/r1\",\"moment\":{\"t\":754.6,\"snippet\":\"Grisha said\",\"highlights\":[[0,6]]}},"
    + "  {\"type\":\"meeting\",\"kind\":\"line\",\"ref\":\"line:r2:3\",\"title\":\"Standup\",\"subtitle\":\"1:05\",\"meetingId\":\"r2\",\"t\":65,\"deepLink\":\"suslik://meeting/r2?t=65\"}]},"
    + "{\"type\":\"message\",\"title\":\"Messages\",\"total\":1,\"more\":false,\"items\":["
    + "  {\"type\":\"message\",\"kind\":\"message\",\"ref\":\"message:9:4\",\"title\":\"Planning\",\"subtitle\":\"You\",\"chatId\":9,\"messageId\":4,\"deepLink\":\"suslik://chat/9?message=4\",\"why\":[\"typo\"]}]},"
    + "{\"type\":\"file\",\"title\":\"Files\",\"total\":0,\"items\":[]}"
    + "],\"tookMs\":31}";

  @Test
  public void requests () {
    assertEquals("/api/v1/find?q=from%3Aowen%20%D0%B2%D1%81%D1%82%D1%80%D0%B5%D1%87%D0%B0&limit=5", Find.path("  from:owen встреча "));
    assertEquals("/api/v1/find?q=a%26b&types=meeting&limit=20&cursor=c%2B5", Find.pagePath("a&b", "meeting", "c+5"));
    assertEquals("/api/v1/find?q=x&types=chat&limit=20", Find.pagePath("x", "chat", null));
    assertEquals("{\"ref\":\"chat:1\"}", Find.openedBody("chat:1"));
  }

  @Test
  public void staleAnswersAreDropped () {
    Find.Requests r = new Find.Requests();
    long a = r.begin("gr");
    long b = r.begin("gri");
    assertFalse(r.isCurrent(a));
    assertTrue(r.isCurrent(b));
    assertEquals("gri", r.query());
    r.cancel();
    assertFalse(r.isCurrent(b));
  }

  @Test
  public void parsesGroupsTopHitAndChips () throws Exception {
    Find.Result res = Find.parse(ANSWER);
    assertEquals(3, res.groups.size()); // the empty Files group is dropped
    assertEquals(Arrays.asList("person", "meeting", "message"), Arrays.asList(res.groups.get(0).type, res.groups.get(1).type, res.groups.get(2).type));
    assertEquals("person:p1", res.topHit.ref);
    // The top hit shows once: not again in its group.
    assertEquals(1, res.shown(res.group("person")).size());
    assertEquals("person:p2", res.shown(res.group("person")).get(0).ref);
    assertEquals(2, res.chips.size());
    assertEquals("With: Owen", Find.chipLabel(res.chips.get(0), false));
    assertEquals("Тип: встречи, файлы", Find.chipLabel(res.chips.get(1), true));
    Find.Group m = res.group("meeting");
    assertTrue(m.more);
    assertEquals("c5", m.cursor);
    assertEquals(12, m.total);
    assertTrue(res.group("person").cursor.isEmpty()); // null cursor reads as none
    assertFalse(res.isEmpty());
    assertEquals(31, res.tookMs);
  }

  @Test
  public void highlightsAreClampedSortedMerged () throws Exception {
    Find.Item meeting = Find.parse(ANSWER).group("meeting").items.get(0);
    // [15,21] and [16,18] merge, [40,90] is past the end (21 chars), [-1,3] is malformed.
    assertEquals(1, meeting.highlights.length);
    assertArrayEquals(new int[] {15, 21}, meeting.highlights[0]);
    assertEquals(0, Find.ranges(null, 10).length);
  }

  @Test
  public void meetingMomentsAndOldLineItems () throws Exception {
    Find.Result res = Find.parse(ANSWER);
    Find.Item meeting = res.group("meeting").items.get(0);
    assertNotNull(meeting.moment);
    Find.Line ml = Find.momentText(meeting.moment, false);
    assertEquals("at 12:34 · Grisha said", ml.text);
    assertArrayEquals(new int[] {11, 17}, ml.ranges[0]);
    assertEquals("Grisha", ml.text.substring(ml.ranges[0][0], ml.ranges[0][1]));
    assertEquals("на 12:34 · Grisha said", Find.momentText(meeting.moment, true).text);
    // The row opens the meeting; the moment line opens it at t.
    assertEquals(SusLink.meeting("r1"), Find.link(meeting));
    SusLink at = Find.momentLink(meeting);
    assertEquals(SusLink.Kind.MEETING, at.kind);
    assertEquals(754, at.seconds);
    assertEquals("transcript", at.tab);
    assertEquals("suslik://meeting/r1?t=754", at.toUri());
    // An older gateway's transcript line: among meetings, opens at its t.
    Find.Item line = res.group("meeting").items.get(1);
    assertTrue(line.isLine());
    assertEquals("meeting", line.type);
    assertNull(line.moment);
    assertEquals(65, Find.link(line).seconds);
    assertEquals("1:05:00", Find.clock(3900));
  }

  @Test
  public void oldLineGroupJoinsMeetings () throws Exception {
    String json = "{\"groups\":[{\"type\":\"meeting\",\"total\":1,\"items\":[{\"type\":\"meeting\",\"kind\":\"meeting\",\"ref\":\"meeting:a\"}]},"
      + "{\"type\":\"meeting\",\"total\":1,\"items\":[{\"type\":\"meeting\",\"kind\":\"line\",\"ref\":\"line:a:1\",\"t\":3},{\"kind\":\"line\",\"ref\":\"meeting:a\"}]}]}";
    Find.Result r = Find.parse(json);
    assertEquals(1, r.groups.size());
    assertEquals(2, r.groups.get(0).items.size());
    assertNull(r.topHit);
  }

  @Test
  public void showAllAppendsPages () throws Exception {
    Find.Result res = Find.parse(ANSWER);
    String page = "{\"groups\":[{\"type\":\"meeting\",\"total\":12,\"more\":true,\"cursor\":\"c25\",\"items\":["
      + "{\"type\":\"meeting\",\"ref\":\"meeting:r1\"},{\"type\":\"meeting\",\"ref\":\"meeting:r3\"},{\"type\":\"meeting\",\"ref\":\"meeting:r4\"}]}]}";
    Find.Result more = Find.appendPage(res, "meeting", page);
    Find.Group g = more.group("meeting");
    assertEquals(4, g.items.size()); // r1 again is not repeated
    assertEquals("c25", g.cursor);
    assertTrue(g.more);
    assertEquals(res.topHit, more.topHit);
    // A page with nothing new ends the group (no endless "Show more").
    Find.Result again = Find.appendPage(more, "meeting", page);
    assertFalse(again.group("meeting").more);
    // An empty answer ends it too.
    assertFalse(Find.appendPage(more, "meeting", "{\"groups\":[]}").group("meeting").more);
  }

  @Test
  public void removingAChipEditsTheQuery () throws Exception {
    Find.Result res = Find.parse(ANSWER);
    assertEquals("grisha", Find.removeChip("grisha from:owen", res.chips.get(0)));
    assertEquals("a b", Find.removeChip("a  From:Owen  b", res.chips.get(0)));
    assertEquals("xfrom:owen", Find.removeChip("xfrom:owen", res.chips.get(0))); // only a whole word
  }

  @Test
  public void whyHintsAndTitles () throws Exception {
    Find.Result res = Find.parse(ANSWER);
    assertEquals("translit", Find.whyHint(res.topHit, false));
    assertEquals("опечатка", Find.whyHint(res.group("message").items.get(0), true));
    assertNull(Find.whyHint(res.group("person").items.get(1), true));
    assertEquals("Вы", Find.subtitle(res.group("message").items.get(0), true));
    assertEquals("Встречи", Find.groupTitle("meeting", true, "Meetings"));
    assertEquals("Odd", Find.groupTitle("odd", false, "Odd"));
    Find.Item action = Find.parse("{\"groups\":[{\"type\":\"action\",\"items\":[{\"type\":\"action\",\"ref\":\"action:new-chat\",\"title\":\"New chat\",\"deepLink\":\"suslik://chat/new\"}]}]}").groups.get(0).items.get(0);
    assertEquals("Новый чат", Find.title(action, true));
    assertEquals("New chat", Find.title(action, false));
    assertEquals(SusLink.newChat(), Find.link(action));
  }

  @Test
  public void everyDeepLinkOpens () {
    assertEquals(SusLink.chat(5, 0), SusLink.parse("suslik://chat/5"));
    assertEquals(SusLink.chat(5, 8), SusLink.parse("suslik://chat/5?message=8"));
    assertEquals(SusLink.meetingAt("a b", 61), SusLink.parse("suslik://meeting/a%20b?t=61"));
    assertEquals(SusLink.meeting("x"), SusLink.parse("suslik://meeting/x?t=0"));
    assertEquals(SusLink.person("p"), SusLink.parse("suslik://person/p"));
    assertEquals(SusLink.note("Дела/план.md"), SusLink.parse("suslik://note/%D0%94%D0%B5%D0%BB%D0%B0/%D0%BF%D0%BB%D0%B0%D0%BD.md"));
    assertEquals(SusLink.file("f1"), SusLink.parse("suslik://file/f1"));
    assertEquals(SusLink.inbox("7"), SusLink.parse("suslik://inbox/7"));
    assertEquals(3, SusLink.parse("suslik://folder/3").folderId());
    assertNull(SusLink.parse("suslik://folder/x"));
    assertEquals(SusLink.newChat(), SusLink.parse("suslik://chat/new"));
    assertEquals(SusLink.newFolder(), SusLink.parse("suslik://folder/new"));
    assertEquals(SusLink.inbox(null), SusLink.parse("suslik://inbox"));
    assertEquals(SusLink.meetings(), SusLink.parse("suslik://meetings"));
    assertEquals(SusLink.people(null), SusLink.parse("suslik://people"));
    assertEquals(SusLink.notes(), SusLink.parse("suslik://notes"));
    assertEquals(SusLink.files(), SusLink.parse("suslik://files"));
    assertEquals(SusLink.workspace("research/x y.md"), SusLink.parse("suslik://workspace/research/x%20y.md"));
    assertEquals(SusLink.settings(null), SusLink.parse("suslik://settings"));
    assertEquals(SusLink.settings("read-aloud"), SusLink.parse("suslik://settings/read-aloud"));
    for (SusLink l : new SusLink[] {SusLink.newChat(), SusLink.newFolder(), SusLink.folder(4), SusLink.files(), SusLink.file("a/b"), SusLink.meetingAt("r", 9)}) {
      assertEquals(l, SusLink.parse(l.toUri()));
    }
    for (String p : new String[] {"notifications", "read-aloud", "devices", "passkeys", "updates"}) assertEquals(p, Find.settingsPage(p));
    assertEquals("themes", Find.settingsPage("appearance"));
    assertEquals("secure", Find.settingsPage("secrets"));
    assertNotNull(Find.settingsPage("diagnostics"));
  }

  @Test
  public void linkFromFieldsWhenTheDeepLinkIsMissing () throws Exception {
    String json = "{\"groups\":[{\"type\":\"message\",\"items\":[{\"type\":\"message\",\"ref\":\"m\",\"chatId\":3,\"messageId\":2}]},"
      + "{\"type\":\"person\",\"items\":[{\"type\":\"person\",\"ref\":\"p\",\"path\":\"People/Ann.md\"}]}]}";
    Find.Result r = Find.parse(json);
    assertEquals(SusLink.chat(3, 2), Find.link(r.group("message").items.get(0)));
    assertEquals(SusLink.note("People/Ann.md"), Find.link(r.group("person").items.get(0)));
  }

  @Test
  public void snippetsShowTheirMatch () throws Exception {
    String text = "one two three four five six seven eight nine ten eleven twelve Grisha came";
    int at = text.indexOf("Grisha");
    Find.Line l = Find.focus(text, new int[][] {{at, at + 6}, {at + 7, at + 11}});
    assertTrue(l.text.startsWith("…"));
    assertEquals(2, l.ranges.length);
    assertEquals("came", l.text.substring(l.ranges[1][0], l.ranges[1][1]));
    assertEquals("Grisha", l.text.substring(l.ranges[0][0], l.ranges[0][1]));
    assertTrue(l.ranges[0][0] <= 1 + 24);
    assertEquals("…", l.text.substring(0, 1));
    assertTrue(Character.isLetter(l.text.charAt(1))); // cut at a word start
    Find.Line near = Find.focus("hi Grisha", new int[][] {{3, 9}});
    assertEquals("hi Grisha", near.text);

    Find.Result res = Find.parse(ANSWER);
    Find.Item msg = Find.parse("{\"groups\":[{\"type\":\"message\",\"items\":[{\"type\":\"message\",\"ref\":\"m\",\"subtitle\":\"You\",\"snippet\":\"see Grisha\",\"highlights\":[[4,10]]}]}]}").groups.get(0).items.get(0);
    Find.Line ml = Find.subtitleLine(msg, true);
    assertEquals("Вы: see Grisha", ml.text);
    assertEquals("Grisha", ml.text.substring(ml.ranges[0][0], ml.ranges[0][1]));
    Find.Line line = Find.subtitleLine(res.group("meeting").items.get(1), false);
    assertEquals("1:05", line.text);
    Find.Line person = Find.subtitleLine(res.group("person").items.get(1), false);
    assertEquals("", person.text);
    Find.Line meeting = Find.subtitleLine(res.group("meeting").items.get(0), false);
    assertEquals("we agreed with Grisha", meeting.text); // the summary, not the people
  }

  @Test
  public void recentSearches () {
    Find.Recents r = new Find.Recents();
    r.add("Timur");
    r.add("  встреча   с  Тимуром ");
    r.add("timur");
    r.add("x"); // too short to be worth keeping
    assertEquals(Arrays.asList("timur", "встреча с Тимуром"), r.list());
    for (int i = 0; i < 20; i++) r.add("q" + i);
    assertEquals(Find.Recents.MAX, r.list().size());
    assertEquals("q19", r.list().get(0));
    Find.Recents back = Find.Recents.parse(r.toJson());
    assertEquals(r.list(), back.list());
    back.remove("Q19");
    assertEquals("q18", back.list().get(0));
    assertTrue(Find.Recents.parse("not json").list().isEmpty());
    back.clear();
    assertTrue(back.list().isEmpty());
  }
}
