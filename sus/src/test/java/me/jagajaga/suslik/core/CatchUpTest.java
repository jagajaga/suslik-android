package me.jagajaga.suslik.core;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Collections;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Catch-up rules: where to fetch from, whether to, and what of a fetched page to apply. */
public class CatchUpTest {
  private static SusModel.MessageInfo msg (long id, String text, boolean streaming) {
    SusModel.MessageInfo m = new SusModel.MessageInfo(id, 7, id % 2 == 0, text, 1000 + id);
    m.streaming = streaming;
    return m;
  }

  private static TreeMap<Long, SusModel.MessageInfo> held (SusModel.MessageInfo... ms) {
    TreeMap<Long, SusModel.MessageInfo> map = new TreeMap<>();
    for (SusModel.MessageInfo m : ms) map.put(m.id, m);
    return map;
  }

  private static List<Long> ids (List<SusModel.MessageInfo> ms) {
    List<Long> out = new ArrayList<>();
    for (SusModel.MessageInfo m : ms) out.add(m.id);
    return out;
  }

  @Test
  public void cursorIsTheNewestHeldOrBeforeTheOldestStreaming () {
    assertEquals(0, CatchUp.cursor(held()));
    assertEquals(4, CatchUp.cursor(held(msg(3, "a", false), msg(4, "b", false))));
    // a reply cut mid-stream is fetched again, and everything after it
    assertEquals(3, CatchUp.cursor(held(msg(3, "a", false), msg(4, "b", true), msg(5, "c", false))));
    assertEquals(3, CatchUp.cursor(held(msg(3, "a", false), msg(4, "b", true), msg(6, "d", true))));
  }

  @Test
  public void neededOnlyForHeldChatsThatAreBehind () {
    SusModel.MessageInfo last = msg(4, "b", false);
    assertFalse("nothing held: history loads fresh", CatchUp.needed(held(), msg(9, "x", false)));
    assertFalse("up to date", CatchUp.needed(held(msg(3, "a", false), last), msg(4, "b", false)));
    assertTrue("server has a newer message", CatchUp.needed(held(msg(3, "a", false), last), msg(5, "c", false)));
    assertTrue("the last one changed (finished meanwhile)", CatchUp.needed(held(msg(4, "b", true)), msg(4, "b and more", false)));
    assertTrue("a held reply is still streaming", CatchUp.needed(held(msg(4, "b", true)), null));
    assertFalse("server row without a message", CatchUp.needed(held(last), null));
    assertTrue("server row older than held: the newest held is gone there", CatchUp.needed(held(msg(3, "a", false), last), msg(3, "a", false)));
  }

  private static SusModel.MessageInfo waiting (long id) {
    SusModel.MessageInfo m = msg(id, "resent", false);
    m.fromBot = false;
    m.delivery = Delivery.WAITING;
    return m;
  }

  private static java.util.Set<Long> returned (Long... ids) {
    return new java.util.HashSet<>(Arrays.asList(ids));
  }

  @Test
  public void newestGoneWhenTheServerRowIsOlderThanTheNewestHeld () {
    SusModel.MessageInfo a = msg(3, "a", false);
    assertTrue("the duplicate reply on top was hidden", CatchUp.newestGone(held(a, msg(4, "dup", false)), msg(3, "a", false)));
    assertFalse("same newest", CatchUp.newestGone(held(a, msg(4, "b", false)), msg(4, "b", false)));
    assertFalse("server is ahead", CatchUp.newestGone(held(a), msg(4, "b", false)));
    assertFalse("nothing held", CatchUp.newestGone(held(), msg(4, "b", false)));
    assertFalse("no server row message", CatchUp.newestGone(held(a, msg(4, "b", false)), null));
    assertFalse("newest still streaming", CatchUp.newestGone(held(a, msg(4, "b", true)), a));
    assertFalse("newest waiting on a resend made here", CatchUp.newestGone(held(a, waiting(4)), a));
    assertFalse("a newest held waiting resend alone does not make it needed", CatchUp.needed(held(a, waiting(4)), a));
  }

  @Test
  public void goneDropsWhatTheServerNoLongerReturnsInTheFetchedRange () {
    TreeMap<Long, SusModel.MessageInfo> h = held(msg(2, "b", false), msg(3, "c", false), msg(4, "dup", false), msg(5, "e", false), msg(6, "dup2", false));
    // fetched after 2 up to the head, held up to 6 when it started: 4 and 6 were hidden
    assertEquals(Arrays.asList(4L, 6L), CatchUp.gone(h, 2, 6, returned(3L, 5L, 7L)));
    assertEquals("all returned: nothing goes", Collections.emptyList(), CatchUp.gone(h, 2, 6, returned(3L, 4L, 5L, 6L)));
  }

  @Test
  public void goneKeepsWhatIsOutsideTheFetchedRange () {
    TreeMap<Long, SusModel.MessageInfo> h = held(msg(1, "a", false), msg(2, "b", false), msg(3, "c", false), msg(4, "d", false), msg(9, "live", false));
    // at or below the cursor: the fetch says nothing about them
    assertEquals(Collections.singletonList(3L), CatchUp.gone(h, 2, 4, returned(4L)));
    // above the newest held when the fetch started (a live message that came meanwhile)
    assertEquals(Collections.emptyList(), CatchUp.gone(h, 4, 4, returned()));
    assertEquals(Collections.emptyList(), CatchUp.gone(h, 3, 4, returned(4L)));
    assertEquals(Collections.emptyList(), CatchUp.gone(h, 5, 3, returned()));
  }

  @Test
  public void goneKeepsStreamingAndPendingMessages () {
    TreeMap<Long, SusModel.MessageInfo> h = held(msg(2, "b", false), msg(3, "c", true), waiting(4), msg(5, "e", false));
    assertEquals(Collections.singletonList(5L), CatchUp.gone(h, 2, 5, returned()));
  }

  @Test
  public void toApplyKeepsIdOrderAndOneCopyPerId () {
    List<SusModel.MessageInfo> fetched = Arrays.asList(msg(7, "g", false), msg(5, "e", false), msg(6, "f", false), msg(5, "e", false));
    assertEquals(Arrays.asList(5L, 6L, 7L), ids(CatchUp.toApply(held(msg(4, "d", false)), fetched)));
  }

  @Test
  public void toApplySkipsWhatIsHeldAsIs () {
    TreeMap<Long, SusModel.MessageInfo> h = held(msg(4, "d", false), msg(5, "e", true));
    List<SusModel.MessageInfo> got = CatchUp.toApply(h, Arrays.asList(msg(4, "d", false), msg(5, "e final", false), msg(6, "f", false)));
    assertEquals(Arrays.asList(5L, 6L), ids(got));
    assertEquals("e final", got.get(0).text);
    assertFalse(got.get(0).streaming);
  }

  @Test
  public void toApplyPrefersTheMostFinishedCopy () {
    List<SusModel.MessageInfo> got = CatchUp.toApply(held(), Arrays.asList(msg(5, "e final", false), msg(5, "e", true)));
    assertEquals(1, got.size());
    assertEquals("e final", got.get(0).text);
    got = CatchUp.toApply(held(), Arrays.asList(msg(5, "e longer", true), msg(5, "e", true)));
    assertEquals("e longer", got.get(0).text);
    got = CatchUp.toApply(held(), Arrays.asList(msg(5, "e", true), msg(5, "e longer", true)));
    assertEquals("e longer", got.get(0).text);
  }

  @Test
  public void toApplyNeverTakesAReplyBack () {
    // finished on the phone already, the page caught it mid-stream: keep the finished text
    assertTrue(CatchUp.toApply(held(msg(5, "e final", false)), Arrays.asList(msg(5, "e", true))).isEmpty());
    assertTrue(CatchUp.toApply(held(msg(5, "e longer", true)), Arrays.asList(msg(5, "e", true))).isEmpty());
    // a real change still goes through (the reply was rewritten, or it grew)
    assertEquals(1, CatchUp.toApply(held(msg(5, "e final", false)), Arrays.asList(msg(5, "e edited", false))).size());
    assertEquals(1, CatchUp.toApply(held(msg(5, "e", true)), Arrays.asList(msg(5, "e more", true))).size());
  }

  @Test
  public void staleIsAStreamingPrefixOfWhatIsShown () {
    assertTrue(CatchUp.stale(msg(5, "hello world", false), msg(5, "hello", true)));
    assertTrue(CatchUp.stale(msg(5, "hello world", false), msg(5, "hello world", true)));
    assertTrue(CatchUp.stale(msg(5, "hello world", true), msg(5, "hello", true)));
    assertFalse("same streaming text is not behind", CatchUp.stale(msg(5, "hello", true), msg(5, "hello", true)));
    assertFalse("growing", CatchUp.stale(msg(5, "hello", true), msg(5, "hello world", true)));
    assertFalse("finished copy", CatchUp.stale(msg(5, "hello world", true), msg(5, "hello", false)));
    assertFalse("different text", CatchUp.stale(msg(5, "hello world", false), msg(5, "bye", true)));
    assertFalse("nothing held", CatchUp.stale(null, msg(5, "hello", true)));
  }

  @Test
  public void needsNewerWhenOpenedAtTheReadPositionBelowAnUnreadReply () {
    SusModel.MessageInfo head = msg(15, "reply", false);
    assertTrue("nothing held, anchored at 14", CatchUp.needsNewer(held(), 14, -10, head));
    assertTrue("window ends at the anchor", CatchUp.needsNewer(held(msg(13, "a", false), msg(14, "b", false)), 14, -10, head));
    assertFalse("window reaches the head", CatchUp.needsNewer(held(msg(14, "b", false), head), 14, -10, head));
    assertFalse("no newer side asked for", CatchUp.needsNewer(held(), 14, 0, head));
    assertFalse("from the newest end", CatchUp.needsNewer(held(), Long.MAX_VALUE, -10, head));
    assertFalse("anchor is the head", CatchUp.needsNewer(held(), 15, -10, head));
    assertFalse("enough newer held already", CatchUp.needsNewer(held(msg(14, "b", false), msg(15, "c", false), msg(16, "d", false)), 14, -2, msg(20, "z", false)));
  }

  @Test
  public void newerThanFlagsAGapOnlyWhenOneCanExist () {
    SusModel.HistoryPage newest = new SusModel.HistoryPage();
    for (long id = 51; id <= 100; id++) newest.messages.add(msg(id, "m", false));
    newest.hasMore = true;
    SusModel.HistoryPage p = SusModel.HistoryPage.newerThan(newest, 10);
    assertTrue("messages 11..50 are not in the page", p.gapBefore);
    assertEquals(50, p.messages.size());
    p = SusModel.HistoryPage.newerThan(newest, 50);
    assertFalse("contiguous", p.gapBefore);
    p = SusModel.HistoryPage.newerThan(newest, 90);
    assertFalse(p.gapBefore);
    assertEquals(Arrays.asList(91L, 92L, 93L, 94L, 95L, 96L, 97L, 98L, 99L, 100L), ids(p.messages));
    newest.hasMore = false;
    assertFalse("the page is the whole chat", SusModel.HistoryPage.newerThan(newest, 10).gapBefore);
    assertFalse(p.hasMore);
  }

  @Test
  public void parseAfterPageTrustsAnEchoedCursorOnly () throws Exception {
    JSONObject withAfter = new JSONObject("{\"after\":40,\"hasMore\":true,\"messages\":["
      + "{\"id\":41,\"chatId\":7,\"role\":\"assistant\",\"text\":\"a\",\"date\":1,\"streaming\":false,\"attachments\":[]}]}");
    SusModel.HistoryPage p = GatewayBackend.parseAfterPage(withAfter, 7, 40);
    assertTrue(p.hasMore);
    assertFalse(p.gapBefore);
    assertEquals(41, p.messages.get(0).id);
    assertEquals(7, p.messages.get(0).chatId);

    // an older gateway ignores after= and sends its newest page
    JSONObject old = new JSONObject("{\"hasMore\":true,\"messages\":["
      + "{\"id\":90,\"role\":\"user\",\"text\":\"x\",\"date\":1,\"streaming\":false,\"attachments\":[]},"
      + "{\"id\":91,\"role\":\"assistant\",\"text\":\"y\",\"date\":2,\"streaming\":false,\"attachments\":[]}]}");
    p = GatewayBackend.parseAfterPage(old, 7, 40);
    assertTrue(p.gapBefore);
    assertFalse(p.hasMore);
    p = GatewayBackend.parseAfterPage(old, 7, 90);
    assertFalse(p.gapBefore);
    assertEquals(Arrays.asList(91L), ids(p.messages));
  }
  private static SusModel.MessageInfo withFile (SusModel.MessageInfo m, String name) {
    SusModel.AttachmentInfo a = new SusModel.AttachmentInfo();
    a.fileId = "f-" + name;
    a.name = name;
    a.mimeType = "application/pdf";
    m.attachments.add(a);
    return m;
  }

  /**
   * Owner, 2026-11-07 ("I see no file"): the bot's PDF was added to its reply 4 s after the text, while a catch-up
   * fetch was on its way. The fetch, read just before the file, answered after the live update: it must not take
   * the file away again.
   */
  @Test
  public void aFetchFromBeforeTheFileDoesNotTakeItAway () {
    SusModel.MessageInfo shown = withFile(msg(27, "PDF is ready", false), "report.pdf");
    SusModel.MessageInfo fetched = msg(27, "PDF is ready", false);
    assertTrue(CatchUp.stale(shown, fetched));
    assertTrue(CatchUp.toApply(held(shown), Collections.singletonList(fetched)).isEmpty());
  }

  @Test
  public void aFileThatArrivesIsApplied () {
    SusModel.MessageInfo shown = msg(27, "PDF is ready", false);
    SusModel.MessageInfo fetched = withFile(msg(27, "PDF is ready", false), "report.pdf");
    assertFalse(CatchUp.stale(shown, fetched));
    assertEquals(1, CatchUp.toApply(held(shown), Collections.singletonList(fetched)).size());
  }

  @Test
  public void anEditedTextWithFewerFilesIsStillApplied () {
    // Not the late-file race: the text changed, so it is news.
    assertFalse(CatchUp.stale(withFile(msg(27, "PDF is ready", false), "a.pdf"), msg(27, "PDF moved", false)));
    // A held copy still streaming is behind any finished one.
    assertFalse(CatchUp.stale(withFile(msg(27, "PDF", true), "a.pdf"), msg(27, "PDF is ready", false)));
  }
}
