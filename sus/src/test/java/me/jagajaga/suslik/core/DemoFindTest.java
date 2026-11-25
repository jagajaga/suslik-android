package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** The demo's universal search (DemoFind) answers as the gateway does: core/Find reads it. */
public class DemoFindTest {
  /** The app's transliterations (android.icu there), from ICU4J here: the same ICU. */
  @BeforeClass
  public static void unicodeTransliteration () {
    List<java.util.function.UnaryOperator<String>> latin = new ArrayList<>();
    for (String id : new String[] {"Russian-Latin/BGN; Any-Latin; Latin-ASCII", "Any-Latin; Latin-ASCII"}) {
      com.ibm.icu.text.Transliterator t = com.ibm.icu.text.Transliterator.getInstance(id);
      latin.add(t::transliterate);
    }
    FakeBackend.setTransliterators(latin);
  }

  private static List<DemoFind.Doc> docs () {
    List<DemoFind.Doc> docs = new ArrayList<>(DemoFind.fixtures(1_800_000_000L));
    docs.add(new DemoFind.Doc(Find.CHAT, "chat:7", "Follow-up with Blake", null, "", "suslik://chat/7", 1_799_999_000L).put("chatId", 7L));
    for (int i = 1; i <= 8; i++) {
      docs.add(new DemoFind.Doc(Find.MESSAGE, "message:7:" + i, "Follow-up with Blake", i % 2 == 0 ? "Суслик" : "You",
        "Line " + i + ": send Blake Ito Item 1 by Friday", "suslik://chat/7?message=" + i, 1_799_999_000L + i).put("chatId", 7L).put("messageId", (long) i));
    }
    DemoFind.Doc file = new DemoFind.Doc(Find.FILE, "file:f1:7:1", "file-3.pdf", "application/pdf", "", "suslik://file/f1", 1_799_999_000L).put("fileId", "f1").put("chatId", 7L);
    file.hasFile = true;
    file.folder = "Folder 1";
    docs.add(file);
    return docs;
  }

  private static Find.Result find (String q) throws Exception {
    return Find.parse(DemoFind.answer(docs(), q, "", Find.LIMIT, null, null));
  }

  @Test
  public void aNameFindsThePersonFirstThenEveryKind () throws Exception {
    Find.Result r = find("blake");
    assertNotNull(r.topHit);
    assertEquals("person:v_blake", r.topHit.ref);
    assertEquals(Find.PERSON, r.groups.get(0).type);
    assertNotNull(r.group(Find.CHAT));
    assertNotNull(r.group(Find.MEETING));
    assertNotNull(r.group(Find.NOTE));
    assertNotNull(r.group(Find.MESSAGE));
    // The title's match is highlighted where it stands.
    assertEquals(1, r.topHit.titleHighlights.length);
    assertEquals("Blake", r.topHit.title.substring(r.topHit.titleHighlights[0][0], r.topHit.titleHighlights[0][1]));
    assertNull(Find.whyHint(r.topHit, false));
  }

  @Test
  public void moreThanAPageOffersShowAllAndPagesWithoutOverlap () throws Exception {
    Find.Result r = find("blake");
    Find.Group g = r.group(Find.MESSAGE);
    assertEquals(Find.LIMIT, g.items.size());
    assertEquals(8, g.total);
    assertTrue(g.more);
    Find.Result all = Find.appendPage(r, Find.MESSAGE, DemoFind.answer(docs(), "blake", Find.MESSAGE, Find.PAGE, g.cursor, null));
    Find.Group whole = all.group(Find.MESSAGE);
    assertEquals(8, whole.items.size());
    assertFalse(whole.more);
    java.util.Set<String> refs = new java.util.HashSet<>();
    for (Find.Item i : whole.items) assertTrue(i.ref, refs.add(i.ref));
  }

  @Test
  public void aTypoTheOtherLayoutAndTheOtherScriptStillFindAndSayWhy () throws Exception {
    assertEquals("typo", Find.whyHint(find("blaka").topHit, false));
    assertEquals("person:v_blake", find("blaka").topHit.ref);
    assertEquals("layout", Find.whyHint(find("идфлу").topHit, false)); // "blake" on the Russian layout
    assertEquals("person:v_blake", find("идфлу").topHit.ref);
    assertEquals("translit", Find.whyHint(find("вармонд").group(Find.NOTE).items.get(0), false));
    assertEquals("person:v_blake", find("bleyk").topHit.ref); // Блейк Ито, spelled as BGN does
    assertEquals("person:v_celeste", find("selesta").topHit.ref);
  }

  @Test
  public void aSpellingMatchTakesEitherWayOfWritingCyrillicInLatin () {
    assertTrue(DemoFind.sameSpelling("zhenya", "женя", true)); // BGN
    assertTrue(DemoFind.sameSpelling("elena", "елена", true)); // ISO-style, where BGN writes "yelena"
    assertTrue(DemoFind.sameSpelling("yelena", "елена", true));
    assertTrue(DemoFind.sameSpelling("ольга", "olga", true));
    assertFalse(DemoFind.sameSpelling("olga", "olga", true));
    assertFalse(DemoFind.sameSpelling("ol", "ольга", true));
  }

  @Test
  public void aMeetingCarriesTheTranscriptMomentThatMatched () throws Exception {
    Find.Item m = find("checkpoint").group(Find.MEETING).items.get(0);
    assertEquals("meeting:demo-meeting-1", m.ref);
    assertNotNull(m.moment);
    assertEquals(602, (int) m.moment.t);
    assertEquals("At 10:02", "At " + Find.clock(m.moment.t));
    assertTrue(m.moment.highlights.length > 0);
    assertEquals("Checkpoint", m.moment.snippet.substring(m.moment.highlights[0][0], m.moment.highlights[0][1]));
  }

  @Test
  public void filtersBecomeChipsAndNarrowTheAnswer () throws Exception {
    Find.Result r = find("checkpoint type:meeting,file from:blake");
    assertEquals(2, r.chips.size());
    assertEquals("Type: meetings, files", Find.chipLabel(r.chips.get(0), false));
    assertEquals("With: blake", Find.chipLabel(r.chips.get(1), false));
    for (Find.Group g : r.groups) assertEquals(Find.MEETING, g.type); // the file names no person
    assertEquals("checkpoint from:blake", Find.removeChip("checkpoint type:meeting,file from:blake", r.chips.get(0)));
    Find.Result files = find("file has:file in:folder");
    assertEquals(1, files.groups.size());
    assertEquals("file:f1:7:1", files.groups.get(0).items.get(0).ref);
  }

  @Test
  public void nothingMatchesNothing () throws Exception {
    assertTrue(find("zzzzzz").isEmpty());
    assertTrue(find("").isEmpty());
    assertTrue(find("blake -blake").isEmpty());
  }

  @Test
  public void anActionIsFoundByItsNameInRussian () throws Exception {
    Find.Result r = find("настройки");
    assertEquals(Find.ACTION, r.groups.get(0).type);
    assertEquals("action:settings", r.topHit.ref);
    assertEquals("Настройки", Find.title(r.topHit, true));
  }
}
