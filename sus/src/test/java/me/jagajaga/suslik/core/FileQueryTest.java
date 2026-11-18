package me.jagajaga.suslik.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.stream.Collectors;

/** Owner, 2026-11-18: "in files make sort, search etc" (as Finder / Google Drive). */
public class FileQueryTest {
  private static final TimeZone TZ = TimeZone.getTimeZone("Europe/Moscow");
  /** Wednesday 2026-11-18 12:00 Moscow. */
  private static final long NOW = 1794992400_000L;
  private static final long H = 3600, D = 86400;
  private static final long T = NOW / 1000;

  private static String file (String id, String name, String mime, String kind, long size, long chatId, String chat, long date, boolean bot, String type) {
    return "{\"fileId\":\"" + id + "\",\"name\":\"" + name + "\",\"mimeType\":\"" + mime + "\",\"kind\":\"" + kind + "\",\"size\":" + size
      + ",\"chatId\":" + chatId + ",\"chatTitle\":\"" + chat + "\",\"messageId\":1,\"index\":0,\"date\":" + date + ",\"from\":\"" + (bot ? "bot" : "owner") + "\""
      + (type != null ? ",\"type\":\"" + type + "\"" : "") + "}";
  }

  /** Newest first, as the gateway sends them. */
  private static List<FileList.Entry> sample () throws Exception {
    return FileList.parse("{\"files\":[" + String.join(",",
      file("a", "boarding-pass.pdf", "application/pdf", "document", 300, 1, "Trip to Varmond", T - H, true, null),          // today
      file("b", "Week 10 plan.md", "text/markdown", "document", 20, 2, "Week plan", T - D, false, null),                   // yesterday
      file("c", "terrace.JPG", "application/octet-stream", "document", 5000, 1, "Trip to Varmond", T - 2 * D, false, null), // Monday: this week
      file("d", "Week 9 plan.md", "text/markdown", "document", 20, 2, "Week plan", T - 3 * D, true, null),                 // Sunday: November
      file("e", "photos.zip", "application/zip", "document", 90000, 3, "Ёлка", T - 20 * D, true, null),                    // October
      file("f", "note.ogg", "audio/ogg", "voice", 10, 3, "Ёлка", T - 21 * D, false, null),
      file("g", "clip.bin", "application/octet-stream", "document", 7, 2, "Week plan", T - 22 * D, true, "video")) + "],\"next\":null}");
  }

  private static List<String> names (List<FileQuery.Row> rows) {
    return rows.stream().map(r -> r.entry.fileId).collect(Collectors.toList());
  }

  private static List<String> ids (List<FileList.Entry> e) {
    return e.stream().map(x -> x.fileId).collect(Collectors.toList());
  }

  @Test
  public void kindsByMimeKindAndExtension () {
    assertEquals("image", FileQuery.typeOf("image/png", "photo", "a.png"));
    assertEquals("image", FileQuery.typeOf("application/octet-stream", "document", "IMG_1.HEIC"));
    assertEquals("video", FileQuery.typeOf("video/mp4", "video", "a.mp4"));
    assertEquals("audio", FileQuery.typeOf("audio/ogg", "voice", "voice.ogg"));
    assertEquals("audio", FileQuery.typeOf("", "document", "song.FLAC"));
    assertEquals("pdf", FileQuery.typeOf("application/pdf", "document", "x"));
    assertEquals("pdf", FileQuery.typeOf("application/octet-stream", "document", "Deck.PDF"));
    assertEquals("archive", FileQuery.typeOf("application/zip", "document", "a"));
    assertEquals("archive", FileQuery.typeOf("", "document", "backup.tar.gz"));
    assertEquals("archive", FileQuery.typeOf("application/x-rar-compressed", "document", "a"));
    assertEquals("document", FileQuery.typeOf("text/markdown", "document", "a.md"));
    assertEquals("document", FileQuery.typeOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "document", "a"));
    assertEquals("document", FileQuery.typeOf("", "document", "budget.xlsx"));
    assertEquals("other", FileQuery.typeOf("application/octet-stream", "document", "data.bin"));
    assertEquals("other", FileQuery.typeOf(null, null, null));
  }

  @Test
  public void theGatewaysKindWinsAndTranscriptsStayTranscripts () throws Exception {
    List<FileList.Entry> e = sample();
    assertEquals("video", e.get(6).type);
    assertEquals("image", e.get(2).type);
    assertEquals(FileList.TRANSCRIPT, FileList.transcript("m", "Pitch", T).type);
  }

  @Test
  public void sortsEveryWayNewestFirstAmongEquals () throws Exception {
    List<FileList.Entry> e = sample();
    assertEquals(Arrays.asList("a", "b", "c", "d", "e", "f", "g"), ids(FileQuery.sort(e, FileQuery.Sort.NEWEST)));
    assertEquals(Arrays.asList("g", "f", "e", "d", "c", "b", "a"), ids(FileQuery.sort(e, FileQuery.Sort.OLDEST)));
    assertEquals("as people read numbers: 9 before 10", Arrays.asList("a", "g", "f", "e", "c", "d", "b"), ids(FileQuery.sort(e, FileQuery.Sort.NAME)));
    assertEquals(Arrays.asList("e", "c", "a", "b", "d", "f", "g"), ids(FileQuery.sort(e, FileQuery.Sort.SIZE)));
    assertEquals("images, pdfs, documents, audio, video, archives", Arrays.asList("c", "a", "b", "d", "f", "g", "e"), ids(FileQuery.sort(e, FileQuery.Sort.KIND)));
    List<FileList.Entry> withMeeting = new ArrayList<>(e);
    withMeeting.add(0, FileList.transcript("m", "Pitch", T));
    assertEquals("chats by title, Ё as Е, files without a chat last", Arrays.asList("a", "c", "b", "d", "g", "e", "f", "meeting:m"),
      ids(FileQuery.sort(withMeeting, FileQuery.Sort.CHAT)));
    assertEquals("the input is left as it was", "a", e.get(0).fileId);
  }

  @Test
  public void naturalOrder () {
    assertTrue(FileQuery.natural("file2", "file10") < 0);
    assertTrue(FileQuery.natural("file010", "file9") > 0);
    assertTrue(FileQuery.natural("Ёж", "еж") == 0);
    assertTrue(FileQuery.natural("a", "ab") < 0);
    assertTrue(FileQuery.natural("B", "a") > 0);
  }

  @Test
  public void sortIsRememberedByItsKey () {
    for (FileQuery.Sort s : FileQuery.Sort.values()) assertEquals(s, FileQuery.Sort.parse(s.key));
    assertEquals(FileQuery.Sort.NEWEST, FileQuery.Sort.parse(null));
    assertEquals(FileQuery.Sort.NEWEST, FileQuery.Sort.parse("bogus"));
    assertTrue(FileQuery.Sort.OLDEST.byDate());
    assertFalse(FileQuery.Sort.NAME.byDate());
  }

  @Test
  public void filtersCombine () throws Exception {
    List<FileList.Entry> e = sample();
    FileQuery.Filters f = new FileQuery.Filters();
    assertTrue(f.isEmpty());
    assertEquals(7, FileQuery.rows(e, f, FileQuery.Sort.NEWEST, "", null, NOW, TZ).size());
    f.type = "document";
    assertEquals(Arrays.asList("b", "d"), names(FileQuery.rows(e, f, FileQuery.Sort.NEWEST, "", null, NOW, TZ)));
    f.sender = FileQuery.FROM_BOT;
    assertEquals(Arrays.asList("d"), names(FileQuery.rows(e, f, FileQuery.Sort.NEWEST, "", null, NOW, TZ)));
    f.type = null;
    f.chatId = 1;
    assertEquals(Arrays.asList("a"), names(FileQuery.rows(e, f, FileQuery.Sort.NEWEST, "", null, NOW, TZ)));
    f.sender = FileQuery.FROM_ME;
    assertEquals(Arrays.asList("c"), names(FileQuery.rows(e, f, FileQuery.Sort.NEWEST, "", null, NOW, TZ)));
    assertFalse(f.isEmpty());
    FileQuery.Filters g = f.copy();
    g.chatId = 0;
    assertEquals("a copy is its own", 1, f.chatId);
  }

  @Test
  public void dateRangesFromMidnightMondayAndTheFirst () throws Exception {
    List<FileList.Entry> e = sample();
    FileQuery.Filters f = new FileQuery.Filters();
    f.range = FileQuery.Range.TODAY;
    assertEquals(Arrays.asList("a"), names(FileQuery.rows(e, f, FileQuery.Sort.NEWEST, "", null, NOW, TZ)));
    f.range = FileQuery.Range.WEEK;
    assertEquals("Monday on: not Sunday", Arrays.asList("a", "b", "c"), names(FileQuery.rows(e, f, FileQuery.Sort.NEWEST, "", null, NOW, TZ)));
    f.range = FileQuery.Range.MONTH;
    assertEquals(Arrays.asList("a", "b", "c", "d"), names(FileQuery.rows(e, f, FileQuery.Sort.NEWEST, "", null, NOW, TZ)));
    f.range = FileQuery.Range.CUSTOM;
    f.fromDay = T - 2 * D; // the days, in either order, both whole
    f.toDay = T - 22 * D;
    assertEquals(Arrays.asList("c", "d", "e", "f", "g"), names(FileQuery.rows(e, f, FileQuery.Sort.NEWEST, "", null, NOW, TZ)));
    f.fromDay = f.toDay = T - D;
    assertEquals(Arrays.asList("b"), names(FileQuery.rows(e, f, FileQuery.Sort.NEWEST, "", null, NOW, TZ)));
    long[] b = FileQuery.bounds(f, NOW, TZ);
    assertEquals(D, b[1] - b[0]);
  }

  @Test
  public void transcriptsHaveNoChatOrSender () throws Exception {
    List<FileList.Entry> all = new ArrayList<>(sample());
    all.add(FileList.transcript("m", "Meeting 1", T - 5 * H));
    FileQuery.Filters f = new FileQuery.Filters();
    f.type = FileList.TRANSCRIPT;
    assertEquals(Arrays.asList("meeting:m"), names(FileQuery.rows(all, f, FileQuery.Sort.NEWEST, "", null, NOW, TZ)));
    f.type = null;
    f.sender = FileQuery.FROM_ME;
    assertFalse(names(FileQuery.rows(all, f, FileQuery.Sort.NEWEST, "", null, NOW, TZ)).contains("meeting:m"));
    assertEquals("search by its title", Arrays.asList("meeting:m"), names(FileQuery.rows(all, new FileQuery.Filters(), FileQuery.Sort.NEWEST, "meeting 1", null, NOW, TZ)));
    Map<String, FileQuery.Hit> hits = new HashMap<>();
    hits.put("meeting:m", new FileQuery.Hit("x", null, "pitch text", new int[][] {{0, 5}}));
    assertEquals("the server's file hits never name a transcript", 0, FileQuery.rows(all, new FileQuery.Filters(), FileQuery.Sort.NEWEST, "zzz", hits, NOW, TZ).size());
  }

  @Test
  public void searchHereByNameAndChatHighlighted () throws Exception {
    List<FileList.Entry> e = sample();
    List<FileQuery.Row> r = FileQuery.rows(e, new FileQuery.Filters(), FileQuery.Sort.NEWEST, "  WEEK plan ", null, NOW, TZ);
    assertEquals(Arrays.asList("b", "d", "g"), names(r));
    assertArrayEquals(new int[][] {{0, 4}, {8, 12}}, r.get(0).nameRanges);
    assertArrayEquals("both words in the chat title", new int[][] {{0, 4}, {5, 9}}, r.get(0).chatRanges);
    assertEquals("chat only", 0, r.get(2).nameRanges.length);
    assertNull(r.get(0).snippet);
    List<FileQuery.Row> yo = FileQuery.rows(e, new FileQuery.Filters(), FileQuery.Sort.NEWEST, "елка", null, NOW, TZ);
    assertEquals("ё typed as е", Arrays.asList("e", "f"), names(yo));
    assertArrayEquals(new int[][] {{0, 4}}, yo.get(0).chatRanges);
    assertEquals("every word must match", 0, FileQuery.rows(e, new FileQuery.Filters(), FileQuery.Sort.NEWEST, "week varmond", null, NOW, TZ).size());
    assertArrayEquals("overlaps merged", new int[][] {{0, 6}}, FileQuery.ranges("aaaaaa", "aaaa aa"));
  }

  @Test
  public void theServersHitsJoinByFileIdWithTheTextInside () throws Exception {
    List<FileList.Entry> e = sample();
    Map<String, FileQuery.Hit> hits = new HashMap<>();
    // A typo the phone cannot match ("bording"), and the text inside the boarding pass.
    hits.put("a", new FileQuery.Hit("boarding-pass.pdf", new int[][] {{0, 8}}, "Puffair boarding pass. Flight XX 4417 London Gatwick to Varmond. Gate 14, seat 12A", new int[][] {{8, 16}}));
    hits.put("zz", new FileQuery.Hit("gone.pdf", null, "", null));
    List<FileQuery.Row> r = FileQuery.rows(e, new FileQuery.Filters(), FileQuery.Sort.NEWEST, "bording", hits, NOW, TZ);
    assertEquals("a file only the server knows is not listed", Arrays.asList("a"), names(r));
    assertArrayEquals(new int[][] {{0, 8}}, r.get(0).nameRanges);
    assertEquals("Puffair boarding pass. Flight XX 4417 London Gatwick to Varmond. Gate 14, seat 12A", r.get(0).snippet);
    assertArrayEquals(new int[][] {{8, 16}}, r.get(0).snippetRanges);
    String far = "Flight XX 4417 London Gatwick to Varmond, terminal south. Gate 14, seat 12A";
    hits.put("a", new FileQuery.Hit("boarding-pass.pdf", null, far, new int[][] {{far.indexOf("12A"), far.indexOf("12A") + 3}}));
    FileQuery.Row cut = FileQuery.rows(e, new FileQuery.Filters(), FileQuery.Sort.NEWEST, "12a", hits, NOW, TZ).get(0);
    assertTrue("cut to show the match: " + cut.snippet, cut.snippet.startsWith("…"));
    assertEquals("12A", cut.snippet.substring(cut.snippetRanges[0][0], cut.snippetRanges[0][1]));
    hits.put("a", new FileQuery.Hit("other-name.pdf", new int[][] {{0, 5}}, "no match shown", new int[0][]));
    FileQuery.Row name = FileQuery.rows(e, new FileQuery.Filters(), FileQuery.Sort.NEWEST, "q", hits, NOW, TZ).get(0);
    assertEquals("no highlights from a different name", 0, name.nameRanges.length);
    assertNull("a snippet without a match is not shown", name.snippet);
    assertEquals("results follow the sort", Arrays.asList("a", "g", "d", "b"),
      names(FileQuery.rows(e, new FileQuery.Filters(), FileQuery.Sort.NAME, "plan", Map.of("a", new FileQuery.Hit("", null, "", null)), NOW, TZ)));
    FileQuery.Filters pdf = new FileQuery.Filters();
    pdf.type = "image";
    assertEquals("filters hold while searching", 0, FileQuery.rows(e, pdf, FileQuery.Sort.NEWEST, "bording", hits, NOW, TZ).size());
  }

  @Test
  public void hitsReadFromTheFindAnswer () throws Exception {
    String json = "{\"query\":{\"text\":\"seat\"},\"groups\":[{\"type\":\"file\",\"title\":\"Files\",\"total\":2,\"more\":false,\"items\":["
      + "{\"type\":\"file\",\"kind\":\"file\",\"ref\":\"file:a\",\"title\":\"boarding-pass.pdf\",\"snippet\":\"Gate 14, seat 12A\",\"highlights\":[[9,13]],\"titleHighlights\":[],\"fileId\":\"a\",\"chatId\":1,\"messageId\":3,\"chatTitle\":\"Trip\"},"
      + "{\"type\":\"file\",\"kind\":\"file\",\"ref\":\"file:b\",\"title\":\"x\",\"snippet\":\"\",\"highlights\":[],\"titleHighlights\":[],\"fileId\":\"b\"}]},"
      + "{\"type\":\"message\",\"title\":\"Messages\",\"items\":[{\"type\":\"message\",\"ref\":\"message:1:2\",\"title\":\"t\",\"fileId\":\"\"}]}],\"topHit\":null,\"tookMs\":3}";
    Map<String, FileQuery.Hit> h = FileQuery.hits(Find.parse(json));
    assertEquals(Arrays.asList("a", "b"), new ArrayList<>(h.keySet()));
    assertTrue(h.get("a").byContent());
    assertFalse(h.get("b").byContent());
    assertEquals(0, FileQuery.hits(null).size());
    assertEquals("/api/v1/find?q=seat%2012a%20%D1%91&types=file&limit=50", FileQuery.findPath(" seat 12a ё "));
  }

  @Test
  public void dateGroupsOnlyWhenSortedByDate () throws Exception {
    List<FileQuery.Row> rows = FileQuery.rows(sample(), new FileQuery.Filters(), FileQuery.Sort.NEWEST, "", null, NOW, TZ);
    List<FileQuery.Group> g = FileQuery.groups(rows, FileQuery.Sort.NEWEST, NOW, TZ, false);
    assertEquals(Arrays.asList("Today", "Yesterday", "This week", "November 2026", "October 2026"), g.stream().map(x -> x.title).collect(Collectors.toList()));
    assertEquals(3, g.get(4).rows.size());
    List<FileQuery.Group> ru = FileQuery.groups(FileQuery.rows(sample(), new FileQuery.Filters(), FileQuery.Sort.OLDEST, "", null, NOW, TZ), FileQuery.Sort.OLDEST, NOW, TZ, true);
    assertEquals(Arrays.asList("Октябрь 2026", "Ноябрь 2026", "На этой неделе", "Вчера", "Сегодня"), ru.stream().map(x -> x.title).collect(Collectors.toList()));
    List<FileQuery.Group> byName = FileQuery.groups(rows, FileQuery.Sort.NAME, NOW, TZ, false);
    assertEquals(1, byName.size());
    assertNull(byName.get(0).title);
    assertEquals(0, FileQuery.groups(new ArrayList<>(), FileQuery.Sort.SIZE, NOW, TZ, false).size());
    assertEquals("today", FileQuery.groupKey(T + D, NOW, TZ));
    assertEquals("a Monday's yesterday is last week's Sunday", "yesterday", FileQuery.groupKey(T - 3 * D + H, NOW - 2 * D * 1000, TZ));
  }

  @Test
  public void chipsShowTheirValueOnceSet () {
    FileQuery.Filters f = new FileQuery.Filters();
    List<FileQuery.Chip> c = FileQuery.chips(f, FileQuery.Sort.NAME, false, false, TZ);
    assertEquals(Arrays.asList("Kind", "Chat", "Date", "From"), c.stream().map(x -> x.label).collect(Collectors.toList()));
    assertTrue(c.stream().noneMatch(x -> x.set));
    f.type = "pdf";
    f.chatId = 4;
    f.chatTitle = "Trip to Varmond";
    f.range = FileQuery.Range.CUSTOM;
    f.fromDay = T - 6 * D;
    f.toDay = T;
    f.sender = FileQuery.FROM_BOT;
    c = FileQuery.chips(f, FileQuery.Sort.NAME, false, false, TZ);
    assertEquals(Arrays.asList("PDF", "Trip to Varmond", "12 Nov – 18 Nov", "From Suslik"), c.stream().map(x -> x.label).collect(Collectors.toList()));
    assertTrue(c.stream().allMatch(x -> x.set));
    List<FileQuery.Chip> one = FileQuery.chips(new FileQuery.Filters(), FileQuery.Sort.SIZE, true, true, TZ);
    assertEquals("a chat's tab: the sort first, no chat chip", Arrays.asList("По размеру", "Тип", "Дата", "От кого"), one.stream().map(x -> x.label).collect(Collectors.toList()));
    assertEquals(FileQuery.CHIP_SORT, one.get(0).kind);
    f.range = FileQuery.Range.WEEK;
    assertEquals("На этой неделе", FileQuery.rangeLabel(f, true, TZ));
  }

  @Test
  public void chatsWithFilesNewestFirstWithCounts () throws Exception {
    List<FileList.Entry> all = new ArrayList<>(sample());
    all.add(FileList.transcript("m", "Pitch", T));
    List<Object[]> c = FileQuery.chats(all);
    assertEquals(Arrays.asList("Trip to Varmond", "Week plan", "Ёлка"), c.stream().map(x -> (String) x[1]).collect(Collectors.toList()));
    assertEquals(3, c.get(1)[2]);
  }

  @Test
  public void sameRowsSeesHighlightsAndSnippets () throws Exception {
    List<FileList.Entry> e = sample();
    List<FileQuery.Row> a = FileQuery.rows(e, new FileQuery.Filters(), FileQuery.Sort.NEWEST, "plan", null, NOW, TZ);
    assertTrue(FileQuery.sameRows(a, FileQuery.rows(e, new FileQuery.Filters(), FileQuery.Sort.NEWEST, "plan", null, NOW, TZ)));
    assertFalse("other highlights", FileQuery.sameRows(a, FileQuery.rows(e, new FileQuery.Filters(), FileQuery.Sort.NEWEST, "pla", null, NOW, TZ)));
    Map<String, FileQuery.Hit> hits = Map.of("b", new FileQuery.Hit("", null, "the plan", new int[][] {{4, 8}}));
    assertFalse("a snippet came", FileQuery.sameRows(a, FileQuery.rows(e, new FileQuery.Filters(), FileQuery.Sort.NEWEST, "plan", hits, NOW, TZ)));
    assertFalse(FileQuery.sameRows(null, a));
  }

  @Test
  public void everyPageThenDone () throws Exception {
    assertEquals("/api/v1/files?limit=500", FileList.pagePath(0, null));
    assertEquals("/api/v1/files?limit=500&chatId=7&before=1794.2.3", FileList.pagePath(7, "1794.2.3"));
    assertEquals("1794.2.3", FileList.next("{\"files\":[],\"next\":\"1794.2.3\"}"));
    assertNull(FileList.next("{\"files\":[],\"next\":null}"));
    assertNull(FileList.next("{\"files\":[]}"));
  }

  @Test
  public void demoFindsTheBoardingPassByWhatIsInIt () throws Exception {
    FakeBackend fb = new FakeBackend(0);
    List<FileList.Entry> all = FileList.parse(DemoFiles.list(fb, "/api/v1/files"));
    assertTrue(all.stream().anyMatch(x -> x.type.equals("archive")));
    assertTrue(all.stream().anyMatch(x -> x.type.equals("document") && x.name.endsWith(".xlsx")));
    java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
    String[] answer = new String[1];
    fb.request("GET", FileQuery.findPath("seat 12A"), null, (r, err) -> { answer[0] = r; done.countDown(); });
    assertTrue(done.await(10, java.util.concurrent.TimeUnit.SECONDS));
    String json = answer[0];
    Map<String, FileQuery.Hit> hits = FileQuery.hits(Find.parse(json));
    List<FileQuery.Row> r = FileQuery.rows(all, new FileQuery.Filters(), FileQuery.Sort.NEWEST, "seat 12A", hits, System.currentTimeMillis(), TimeZone.getDefault());
    assertEquals(1, r.size());
    assertEquals("Puffair-XX-4417-boarding-pass.pdf", r.get(0).entry.name);
    assertTrue(r.get(0).snippet, r.get(0).snippet.contains("seat 12A"));
  }
}
