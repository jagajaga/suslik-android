package me.jagajaga.suslik.core;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** feature: inbox.multiselect */
public class InboxSelectionTest {
  private static final List<String> LISTED = Arrays.asList("a", "b", "c", "d");
  private static final List<Boolean> READ = Arrays.asList(false, true, false, true);

  @Test public void togglesInAndOut () {
    InboxSelection s = new InboxSelection();
    assertFalse(s.isActive());
    assertTrue(s.toggle("b"));
    assertTrue(s.toggle("a"));
    assertEquals(2, s.count());
    assertFalse(s.toggle("b"));
    assertFalse(s.contains("b"));
    assertTrue(s.contains("a"));
    assertFalse(s.toggle("a"));
    assertFalse(s.isActive());
  }

  @Test public void idsFollowTheListOrder () {
    InboxSelection s = new InboxSelection();
    s.toggle("c");
    s.toggle("gone");
    s.toggle("a");
    assertEquals(Arrays.asList("a", "c", "gone"), s.ids(LISTED));
  }

  @Test public void selectAllAddsTheRest () {
    InboxSelection s = new InboxSelection();
    s.toggle("b");
    assertTrue(s.selectAll(LISTED));
    assertEquals(LISTED, s.ids(LISTED));
    assertFalse(s.selectAll(LISTED));
  }

  @Test public void reloadDropsItemsNoLongerListed () {
    InboxSelection s = new InboxSelection();
    s.toggle("a");
    s.toggle("c");
    assertFalse(s.retain(Arrays.asList("a", "b")));
    assertEquals(Collections.singletonList("a"), s.ids(LISTED));
    assertTrue(s.retain(Collections.singletonList("b")));
    assertFalse(s.isActive());
    assertFalse(new InboxSelection().retain(LISTED)); // nothing was selected: nothing ended
  }

  @Test public void markReadSendsOnlyTheUnreadOnes () {
    assertEquals(Arrays.asList("a", "c"), InboxSelection.unread(LISTED, READ, Arrays.asList("c", "a", "b")));
    assertEquals(Collections.emptyList(), InboxSelection.unread(LISTED, READ, Arrays.asList("b", "d")));
    // Mark all as read: the whole list.
    assertEquals(Arrays.asList("a", "c"), InboxSelection.unread(LISTED, READ, LISTED));
  }
}
