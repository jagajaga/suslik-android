package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;

/**
 * Shared meeting files are the Mac's, byte for byte: the same detail JSON (resources meeting-export/details.json, also
 * in jagajaga/suslik-mac Tests/SuslikKitTests/Fixtures/meeting-export) gives the same files for every choice of
 * content and layout as the golden files there, which the Mac's MeetingExportGoldenTests compares its own output with.
 *
 * To write the golden files again: -DmeetingExport.write=DIR (then copy them to both repos and check the Mac agrees).
 */
public class MeetingExportTest {
  private static final TimeZone UTC = TimeZone.getTimeZone("UTC");

  private static String resource (String name) throws IOException {
    try (InputStream in = MeetingExportTest.class.getResourceAsStream("/meeting-export/" + name)) {
      assertNotNull("missing test resource meeting-export/" + name, in);
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
      return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
  }

  private static List<MeetingExport.Meeting> fixture () throws IOException {
    JSONArray a = new JSONArray(resource("details.json"));
    List<MeetingExport.Meeting> out = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) out.add(MeetingExport.parse(a.getJSONObject(i), UTC));
    return out;
  }

  /** The files as one text: ">>> name" then the file, for each file (the Mac test writes the same). */
  static String serialize (List<MeetingExport.File> files) {
    StringBuilder b = new StringBuilder();
    for (MeetingExport.File f : files) b.append(">>> ").append(f.name).append('\n').append(f.text);
    return b.toString();
  }

  @Test
  public void everyChoiceGivesTheMacsFiles () throws IOException {
    List<MeetingExport.Meeting> ds = fixture();
    String dir = System.getProperty("meetingExport.write");
    for (MeetingExport.Content c : MeetingExport.Content.values()) {
      for (MeetingExport.Layout l : MeetingExport.Layout.values()) {
        String name = c.key + "-" + l.key + ".txt";
        String got = serialize(MeetingExport.files(ds, c, l, UTC));
        if (dir != null) {
          Path p = Paths.get(dir, name);
          Files.createDirectories(p.getParent());
          Files.write(p, got.getBytes(StandardCharsets.UTF_8));
          continue;
        }
        assertEquals(name, resource(name), got);
      }
    }
  }

  @Test
  public void aSummaryReadsAsTheMacWritesIt () throws IOException {
    MeetingExport.Meeting d = fixture().get(0);
    String md = MeetingExport.markdown(d, MeetingExport.Content.SUMMARY, UTC);
    assertTrue(md, md.startsWith("# Kick-off: plan/review?\n\n17 Nov 2026, 10:03 · 1:02:05 · Cambridge, UK\n\n"));
    assertTrue(md, md.contains("**With:** You, Silas Merton, Speaker 4\n\n"));
    assertTrue(md, md.contains("## Action items\n\n- [ ] One-page plan — Adrian · Fri\n- [ ] Send the list — Silas Merton\n"));
    assertTrue(md, md.contains("- [ ] Read the Dr. Watt notes\n- [ ] Plain string item\n"));
    assertTrue(md, md.contains("## Key points\n\n- Start with item 1\n- Hire two people by March\n- 42\n\n"));
    assertTrue(md, !md.contains("## Transcript") && md.endsWith("\n") && !md.endsWith("\n\n"));
    String both = MeetingExport.markdown(d, MeetingExport.Content.BOTH, UTC);
    assertTrue(both, both.contains("## Transcript\n\n**0:00 You:** Let's start with the plan.\n\n**1:05 Silas Merton:** "));
    assertTrue(both, both.contains("**1:00:00 Speaker 8:** Someone the detail does not list."));
    String only = MeetingExport.markdown(d, MeetingExport.Content.TRANSCRIPT, UTC);
    assertTrue(only, !only.contains("## Key points") && !only.contains("Adrian and Silas planned") && only.contains("**With:**"));
  }

  @Test
  public void emptyPartsSayWhatIsMissing () throws IOException {
    List<MeetingExport.Meeting> ds = fixture();
    MeetingExport.Meeting ceo = ds.get(1), lab2 = ds.get(2);
    assertEquals("Еженедельная встреча отдела продаж: итоги*", ceo.title);
    assertTrue(MeetingExport.markdown(ceo, MeetingExport.Content.SUMMARY, UTC).contains("_No summary for this meeting._"));
    assertTrue(MeetingExport.markdown(lab2, MeetingExport.Content.TRANSCRIPT, UTC).contains("_No transcript for this meeting._"));
    assertTrue(!MeetingExport.markdown(lab2, MeetingExport.Content.BOTH, UTC).contains("_No transcript"));
    // The owner flag wins over person "owner"; a length of 0 and a blank place are left out.
    assertTrue(MeetingExport.markdown(ceo, MeetingExport.Content.BOTH, UTC).contains("**With:** Ульяна, You\n"));
    assertTrue(MeetingExport.markdown(lab2, MeetingExport.Content.SUMMARY, UTC).contains("\n17 Nov 2026, 15:45 · Zoom\n"));
    assertTrue(MeetingExport.markdown(ceo, MeetingExport.Content.SUMMARY, UTC).contains("\n16 Nov 2026, 17:30\n"));
  }

  @Test
  public void namesSortByDateAreSafeAndNeverCollide () throws IOException {
    List<MeetingExport.Meeting> ds = fixture();
    List<MeetingExport.File> files = MeetingExport.files(ds, MeetingExport.Content.BOTH, MeetingExport.Layout.PER_MEETING, UTC);
    assertEquals(Arrays.asList("2026-11-17 Kick-off- plan-review-.md", "2026-11-16 Еженедельная встреча отдела продаж- итоги-.md",
      "2026-11-17 Kick-off- plan-review- 2.md"), names(files));
    List<MeetingExport.File> one = MeetingExport.files(ds, MeetingExport.Content.BOTH, MeetingExport.Layout.ONE_FILE, UTC);
    assertEquals(Arrays.asList("2026-11-16 – 2026-11-17 3 meetings.md"), names(one));
    // Oldest first, a rule between them.
    String text = one.get(0).text;
    assertTrue(text.startsWith("# Еженедельная встреча"));
    assertEquals(2, text.split("\n---\n\n# ", -1).length - 1);
    assertTrue(text.indexOf("Second part of the kick-off") > text.indexOf("Let's start with the plan."));
    // One meeting "all in one file" is just its file.
    assertEquals(names(MeetingExport.files(ds.subList(0, 1), MeetingExport.Content.BOTH, MeetingExport.Layout.PER_MEETING, UTC)),
      names(MeetingExport.files(ds.subList(0, 1), MeetingExport.Content.BOTH, MeetingExport.Layout.ONE_FILE, UTC)));
    // Same day: one date.
    assertEquals("2026-11-17 2 meetings.md", MeetingExport.combinedName(Arrays.asList(ds.get(0), ds.get(2)), UTC));
    MeetingExport.Meeting none = new MeetingExport.Meeting();
    assertEquals("2 meetings.md", MeetingExport.combinedName(Arrays.asList(none, none), UTC));
    // No time: after the others.
    assertEquals(Arrays.asList(ds.get(1), ds.get(0), none), MeetingExport.chronological(Arrays.asList(none, ds.get(0), ds.get(1))));
    assertEquals("Meeting.md", MeetingExport.fileName(none, UTC));
    Set<String> taken = new HashSet<>();
    assertEquals("A.md", MeetingExport.unique("A.md", taken));
    assertEquals("a 2.md", MeetingExport.unique("a.md", taken));
    StringBuilder longTitle = new StringBuilder();
    for (int i = 0; i < 200; i++) longTitle.append('ж');
    assertEquals(120, MeetingExport.safe(longTitle.toString()).length());
    assertEquals("x", MeetingExport.safe(" \u2003x\u00a0"));
    assertEquals("-x", MeetingExport.safe("\tx"));
  }

  @Test
  public void timesAreReadWhole () {
    assertEquals(Long.valueOf(1763373792000L), MeetingExport.time("2025-11-17T10:03:12", UTC));
    assertEquals(Long.valueOf(1763373792000L), MeetingExport.time("2025-11-17T10:03:12.999999", UTC));
    assertEquals(Long.valueOf(1763373792000L), MeetingExport.time("2025-11-17T11:03:12+01:00", UTC));
    assertEquals(Long.valueOf(1763373780000L), MeetingExport.time("2025-11-17T10:03", UTC));
    assertEquals(Long.valueOf(1763373792000L), MeetingExport.time("2025-11-17 10:03:12", UTC));
    assertNull(MeetingExport.time("2025-11-17", UTC));
    assertNull(MeetingExport.time("2025-11-17T10:03:12 tomorrow", UTC));
    assertNull(MeetingExport.time("", UTC));
    assertEquals("0:00", MeetingExport.clock(-3));
    assertEquals("59:59", MeetingExport.clock(3599.99));
    assertEquals("1:00:00", MeetingExport.clock(3600));
  }

  @Test
  public void theSheetSpeaksBothLanguages () {
    assertEquals("Share 3 meetings", MeetingExport.title(3, false));
    assertEquals("Share the meeting", MeetingExport.title(1, false));
    assertEquals("Поделиться 3 встречами", MeetingExport.title(3, true));
    assertEquals("Поделиться 21 встречей", MeetingExport.title(21, true));
    assertEquals("Поделиться встречей", MeetingExport.title(1, true));
    assertEquals("Loading 2 of 5…", MeetingExport.progress(2, 5, false));
    assertEquals("Загрузка 2 из 5…", MeetingExport.progress(2, 5, true));
    assertEquals("Сводка и текст встречи", MeetingExport.label(MeetingExport.CONTENTS[0], true));
    assertEquals("One file per meeting", MeetingExport.label(MeetingExport.LAYOUTS[0], false));
    assertEquals("Couldn't load, left out: A, B", MeetingExport.skipped(Arrays.asList("A", "B"), false));
    assertEquals("Не удалось загрузить, пропущена: A", MeetingExport.skipped(Arrays.asList("A"), true));
  }

  @Test
  public void nullsFromAndroidsJsonAreNotText () {
    JSONObject o = new JSONObject().put("title", JSONObject.NULL).put("summary", new JSONObject().put("description", JSONObject.NULL))
      .put("speakers", new JSONArray().put(new JSONObject().put("speaker", 0).put("label", JSONObject.NULL)));
    MeetingExport.Meeting d = MeetingExport.parse(o);
    assertEquals("Meeting", d.title);
    assertEquals("", d.description);
    assertEquals("Speaker 1", d.name(0));
  }

  private static List<String> names (List<MeetingExport.File> files) {
    List<String> out = new ArrayList<>();
    for (MeetingExport.File f : files) out.add(f.name);
    return out;
  }
}
