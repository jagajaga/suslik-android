package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

/** The organiser's archiving held on screen until the server's job ends (core/ArchiveHold). */
public class ArchiveHoldTest {
  private static SusOrganiser.View view (SusOrganiser.Archiving a) {
    return new SusOrganiser.View(true, true, null, null, a, 0, 0, 0, Collections.emptyMap(), Collections.emptySet());
  }

  private static SusOrganiser.Archiving running () {
    return new SusOrganiser.Archiving(3, 1, 1, false, "", "Archiving 3 chats…");
  }

  private static SusOrganiser.Archiving failed (String why) {
    return new SusOrganiser.Archiving(3, 1, 1, true, why, "Archived 1 of 3 chats: " + why);
  }

  @Test
  public void heldChatsShowArchivedOverTheServersWord () {
    ArchiveHold h = new ArchiveHold();
    assertNull(h.over(1));
    h.archive(Arrays.asList(1L, 2L, 3L), false);
    assertTrue(h.active());
    assertEquals(Boolean.TRUE, h.over(1));
    assertNull("a chat he did not archive is not held", h.over(9));
    h.seen(1, false); // a stale list
    assertEquals("the hold wins over a stale list", Boolean.TRUE, h.over(1));
  }

  @Test
  public void aViewFromBeforeTheApprovalDoesNotEndIt () {
    ArchiveHold h = new ArchiveHold();
    h.archive(Arrays.asList(1L, 2L), false);
    assertFalse("no archiving yet: the server has not taken it", h.onView(view(null)));
    assertFalse("a failure from before (Try again) does not end it", h.onView(view(failed("old"))));
    assertNull("nothing to settle yet", h.settled());
    assertTrue(h.active());
    assertFalse(h.onView(view(running())));
    assertTrue("once running, the job's end asks for a fresh list", h.onView(view(null)));
    assertTrue("held until that list is in", h.active() && h.settling());
    assertEquals(Boolean.TRUE, h.over(1));
    assertFalse("asked once", h.onView(view(null)));
    assertNotNull(h.settled());
    assertFalse(h.active());
  }

  @Test
  public void theAnswerAloneMeansTheServerTookIt () {
    ArchiveHold h = new ArchiveHold();
    h.archive(Arrays.asList(1L), false);
    h.accepted();
    assertTrue(h.onView(view(null)));
    h.seen(1, false); // the fresh list
    ArchiveHold.Release r = h.settled();
    assertNotNull(r);
    assertEquals("never archived on the server: back", Arrays.asList(1L), r.back);
  }

  @Test
  public void aFailurePutsBackOnlyTheChatsTheServerDidNotArchive () {
    ArchiveHold h = new ArchiveHold();
    h.archive(Arrays.asList(1L, 2L, 3L), false);
    h.onView(view(running()));
    assertTrue(h.onView(view(failed("the server is busy right now"))));
    h.seen(1, true);
    h.seen(2, false);
    ArchiveHold.Release r = h.settled();
    assertNotNull(r);
    assertEquals(Arrays.asList(2L, 3L), r.back);
    assertEquals(Boolean.TRUE, r.archived.get(1L));
    assertEquals(Boolean.FALSE, r.archived.get(2L));
    assertFalse("no word on 3: not in the map", r.archived.containsKey(3L));
    assertEquals("2 chats couldn't be archived and are back in your list: the server is busy right now", ArchiveHold.backText(r));
    assertFalse(h.active());
    // Try again takes those two again.
    assertEquals(new java.util.LinkedHashSet<>(Arrays.asList(2L, 3L)), h.archive(Collections.emptyList(), true));
  }

  @Test
  public void aJobThatEndsWithChatsLeftAloneSaysSo () {
    ArchiveHold h = new ArchiveHold();
    h.archive(Arrays.asList(1L, 2L), false);
    h.onView(view(running()));
    h.seen(1, true);
    assertTrue(h.onView(view(null)));
    ArchiveHold.Release r = h.settled();
    assertEquals(Collections.singletonList(2L), r.back);
    assertEquals("1 chat couldn't be archived and is back in your list: something in it changed since you looked", ArchiveHold.backText(r));
  }

  @Test
  public void everyChatConfirmedEndsItQuietly () {
    ArchiveHold h = new ArchiveHold();
    h.archive(Arrays.asList(1L, 2L), false);
    h.seen(1, true);
    assertNull(h.onConfirmed());
    h.seen(2, true);
    ArchiveHold.Release r = h.onConfirmed();
    assertNotNull(r);
    assertTrue(r.back.isEmpty());
    assertNull(ArchiveHold.backText(r));
  }

  @Test
  public void aFailedCallPutsEverythingBackWithoutASecondMessage () {
    ArchiveHold h = new ArchiveHold();
    h.archive(Arrays.asList(1L, 2L), false);
    ArchiveHold.Release r = h.cancel();
    assertEquals(Arrays.asList(1L, 2L), r.back);
    assertNull("the call's own failure says why", ArchiveHold.backText(r));
  }

  @Test
  public void undoShowsTheChatsBackAtOnceUntilAnswered () {
    ArchiveHold h = new ArchiveHold();
    h.archive(Arrays.asList(1L, 2L), false);
    h.onView(view(running()));
    h.seen(1, true);
    h.seen(2, true);
    assertNotNull(h.onConfirmed()); // the job is done
    assertFalse(h.active());
    h.undo();
    assertEquals(Boolean.FALSE, h.over(1));
    assertEquals(Boolean.FALSE, h.over(2));
    h.seen(1, true); // a stale event from before the undo
    assertEquals("the undo wins over it", Boolean.FALSE, h.over(1));
    assertFalse("the job's views do not end an undo", h.onView(view(null)));
    assertNull("nor a confirmation", h.onConfirmed());
    ArchiveHold.Release r = h.cancel();
    assertTrue("nothing to say after Undo", r.back.isEmpty());
    assertNull(ArchiveHold.backText(r));
  }

  @Test
  public void undoWhileTheJobRunsTakesTheHeldChatsBack () {
    ArchiveHold h = new ArchiveHold();
    h.archive(Arrays.asList(1L, 2L, 3L), false);
    h.accepted();
    h.undo();
    for (long id : new long[] {1, 2, 3}) assertEquals(Boolean.FALSE, h.over(id));
  }

  @Test
  public void archivingIdsArePreviewMinusKept () {
    SusOrganiser.Preview p = new SusOrganiser.Preview(3, "", Arrays.asList(
      new SusOrganiser.Item(5, "a", "", "", 0), new SusOrganiser.Item(6, "b", "", "", 0), new SusOrganiser.Item(7, "c", "", "", 0)));
    assertEquals(Arrays.asList(5L, 7L), SusOrganiser.archivingIds(p, Collections.singletonList(6L)));
    assertTrue(SusOrganiser.archivingIds(null, Collections.emptyList()).isEmpty());
  }
}
