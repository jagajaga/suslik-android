package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.TimeZone;

public class FileListTest {
  private static final String JSON = "{\"files\":["
    + "{\"fileId\":\"a\",\"name\":\"note.ogg\",\"mimeType\":\"audio/ogg\",\"kind\":\"voice\",\"size\":10,\"chatId\":102,\"chatTitle\":\"Work\",\"messageId\":4,\"index\":0,\"date\":1794200000,\"from\":\"owner\"},"
    + "{\"fileId\":\"b\",\"name\":\"Deck.pdf\",\"mimeType\":\"application/pdf\",\"kind\":\"document\",\"size\":2048,\"chatId\":102,\"chatTitle\":\"Work\",\"messageId\":3,\"index\":1,\"date\":1794190000,\"from\":\"bot\"},"
    + "{\"fileId\":\"c\",\"name\":\"terrace.png\",\"mimeType\":\"image/png\",\"kind\":\"photo\",\"size\":99,\"chatId\":101,\"chatTitle\":\"Trip\",\"messageId\":7,\"index\":0,\"date\":1794100000,\"from\":\"owner\"}"
    + "],\"next\":null}";

  @Test
  public void parsesEachFileWithItsChatAndMessage () throws Exception {
    List<FileList.Entry> e = FileList.parse(JSON);
    assertEquals(3, e.size());
    assertEquals("Deck.pdf", e.get(1).name);
    assertEquals("Work", e.get(1).chatTitle);
    assertTrue(e.get(1).fromBot);
    assertFalse(e.get(0).fromBot);
    assertTrue(e.get(2).isPhoto());
    assertEquals(0, FileList.parse("{}").size());
  }

  @Test
  public void aFileOfSeveralIsItsOwnBubble () throws Exception {
    List<FileList.Entry> e = FileList.parse(JSON);
    assertEquals(TdFactory.toTdMessageId(3) + 1, e.get(1).tdMessageId());
    assertEquals(TdFactory.toTdMessageId(4), e.get(0).tdMessageId());
  }

  @Test
  public void groupedByLocalDayNewestFirst () throws Exception {
    // New York's day, not UTC's: all three are a day later in UTC.
    Map<String, List<FileList.Entry>> d = FileList.byDay(FileList.parse(JSON), TimeZone.getTimeZone("America/New_York"));
    assertEquals(List.of("2026-11-08", "2026-11-07"), List.copyOf(d.keySet()));
    assertEquals(2, d.get("2026-11-08").size());
    assertEquals("terrace.png", d.get("2026-11-07").get(0).name);
  }

  @Test
  public void lookupPath () {
    assertEquals("/api/v1/files?limit=300", FileList.path(0, null, ""));
    assertEquals("/api/v1/files?limit=300&chatId=101&kind=photo&q=deck+v3", FileList.path(101, "photo", " deck v3 "));
  }

  @Test
  public void demoServesFilesAsTheGateway () throws Exception {
    FakeBackend fb = new FakeBackend(0);
    String all = DemoFiles.list(fb, "/api/v1/files");
    List<FileList.Entry> e = FileList.parse(all);
    assertTrue("a dozen demo files", e.size() >= 11);
    for (int i = 1; i < e.size(); i++) assertTrue("newest first", e.get(i - 1).date >= e.get(i).date);
    List<FileList.Entry> photos = FileList.parse(DemoFiles.list(fb, "/api/v1/files?kind=photo"));
    assertFalse(photos.isEmpty());
    for (FileList.Entry x : photos) assertTrue(x.isPhoto());
    for (FileList.Entry x : FileList.parse(DemoFiles.list(fb, "/api/v1/files?kind=audio"))) assertTrue(x.kind.equals("voice") || x.kind.equals("audio"));
    assertEquals(1, FileList.parse(DemoFiles.list(fb, "/api/v1/files?q=FILE-3")).size());
    long varmond = e.stream().filter(x -> x.chatTitle.equals("Trip to Varmond")).findFirst().get().chatId;
    for (FileList.Entry x : FileList.parse(DemoFiles.list(fb, "/api/v1/files?chatId=" + varmond))) assertEquals(varmond, x.chatId);
    assertTrue("a demo PDF opens", new String(DemoFiles.bytes(e.stream().filter(x -> x.name.endsWith(".pdf")).findFirst().get().fileId)).startsWith("%PDF"));
  }
  /** Owner, 2026-11-11: "select multiple and share or zip". Entries of one zip never share a name. */
  @Test
  public void zipNamesNeverCollide () {
    assertEquals(java.util.Arrays.asList("Deck.pdf", "Deck (2).pdf", "deck (3).PDF", "notes", "notes (2)", "a_b.txt", "file"),
      FileList.zipNames(java.util.Arrays.asList("Deck.pdf", "Deck.pdf", "deck.PDF", "notes", "notes", "a/b.txt", " ")));
  }

  @Test
  public void selectionTogglesKeepsListOrderAndFollowsTheList () throws Exception {
    List<FileList.Entry> e = FileList.parse(JSON);
    FileList.Selection s = new FileList.Selection();
    assertFalse(s.isActive());
    assertTrue(s.toggle(e.get(2)));
    assertTrue(s.toggle(e.get(0)));
    assertEquals(2, s.count());
    assertEquals("list order, not tap order", "note.ogg", s.of(e).get(0).name);
    assertFalse(s.toggle(e.get(2)));
    assertTrue(s.contains(e.get(0)) && !s.contains(e.get(2)));
    assertTrue(s.selectAll(e));
    assertEquals(3, s.count());
    assertFalse("nothing new to select", s.selectAll(e));
    assertEquals("kept across a filter: the unlisted ones after the listed", java.util.Arrays.asList("terrace.png", "note.ogg", "Deck.pdf"),
      s.of(e.subList(2, 3)).stream().map(x -> x.name).collect(java.util.stream.Collectors.toList()));
    s.clear();
    assertFalse(s.isActive());
  }

  /** Owner, 2026-11-11: "each loading of the preview is refreshing the screen". A reload with the same files redraws nothing. */
  @Test
  public void sameRowsOnlyWhenNothingShownChanged () throws Exception {
    List<FileList.Entry> a = FileList.parse(JSON), b = FileList.parse(JSON);
    assertTrue(FileList.sameRows(a, b));
    assertFalse(FileList.sameRows(a, b.subList(0, 2)));
    assertFalse(FileList.sameRows(a, FileList.parse(JSON.replace("Deck.pdf", "Deck2.pdf"))));
    assertFalse(FileList.sameRows(null, b));
  }
  /** Owner, 2026-11-11: "in files we should also be able to see meeting transcripts (not audio)". */
  @Test
  public void transcriptsMixInUnderAllAndAloneUnderTranscripts () throws Exception {
    List<FileList.Entry> files = FileList.parse(JSON); // dates 1794200000, 1794190000, 1794100000
    List<FileList.Entry> tr = java.util.Arrays.asList(FileList.transcript("m1", "Meeting 1", 1794195000L),
      FileList.transcript("m2", "  ", 1794000000L));
    List<FileList.Entry> all = FileList.merge(files, tr, null, "");
    assertEquals(5, all.size());
    assertEquals("newest first, the transcript between the files", "Meeting 1", all.get(1).name);
    assertTrue(all.get(1).isTranscript());
    assertEquals("m1", all.get(1).meetingId());
    assertNull(all.get(0).meetingId());
    assertEquals("an untitled meeting", "Meeting", all.get(4).name);
    assertEquals(2, FileList.merge(files, tr, FileList.TRANSCRIPT, "").size());
    assertEquals("search by title", 1, FileList.merge(files, tr, FileList.TRANSCRIPT, "meeting 1").size());
    assertEquals("no transcripts among photos", 3, FileList.merge(files, tr, "photo", "").size());
  }

  @Test
  public void aTranscriptExportsAsTheTabShowsIt () {
    String t = FileList.transcriptText("Meeting 1", "Nov 6, 22:15 · 34 min", java.util.Arrays.asList(
      new FileList.Line(5.4, "Adrian", "Hi Blake."), new FileList.Line(65, "Blake Ito", " Line 2. "),
      new FileList.Line(70, "Blake Ito", " "), new FileList.Line(3725, null, "Bye")));
    assertEquals("Meeting 1\nNov 6, 22:15 · 34 min\n\n[00:05] Adrian: Hi Blake.\n\n[01:05] Blake Ito: Line 2.\n\n[1:02:05] ?: Bye\n", t);
    assertEquals("A_B_ c.txt", FileList.transcriptFileName("A/B: c"));
    assertEquals("Meeting.txt", FileList.transcriptFileName(""));
  }
}
