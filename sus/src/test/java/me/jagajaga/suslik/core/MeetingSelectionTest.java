package me.jagajaga.suslik.core;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Selecting meetings in the Meetings list (long press, taps, the header's counter). */
public class MeetingSelectionTest {
  @Test
  public void longPressStartsTapsToggleLastOneCloses () {
    MeetingSelection s = new MeetingSelection();
    assertEquals(MeetingSelection.Change.NONE, s.tap("a"));
    assertFalse("a tap outside a selection opens the row", s.isActive());
    assertEquals(MeetingSelection.Change.OPENED, s.longPress("a"));
    assertEquals(MeetingSelection.Change.COUNT, s.tap("b"));
    assertEquals(MeetingSelection.Change.COUNT, s.tap("c"));
    assertEquals(Arrays.asList("a", "b", "c"), s.ids());
    assertEquals(MeetingSelection.Change.COUNT, s.tap("b"));
    assertEquals(Arrays.asList("a", "c"), s.ids());
    assertEquals("a long press while selecting toggles too", MeetingSelection.Change.COUNT, s.longPress("c"));
    assertEquals(MeetingSelection.Change.CLOSED, s.tap("a"));
    assertFalse(s.isActive());
    assertEquals(0, s.count());
  }

  @Test
  public void keepsPickOrderAndTheGatewayLimit () {
    MeetingSelection s = new MeetingSelection();
    s.longPress("m0");
    for (int i = 1; i < MeetingSelection.MAX; i++) assertEquals(MeetingSelection.Change.COUNT, s.tap("m" + i));
    assertEquals(MeetingSelection.Change.FULL, s.tap("extra"));
    assertEquals(MeetingSelection.MAX, s.count());
    assertFalse(s.contains("extra"));
    assertEquals("m0", s.ids().get(0));
    assertEquals(MeetingSelection.Change.COUNT, s.tap("m5"));
    assertEquals(MeetingSelection.Change.COUNT, s.tap("extra"));
    assertEquals("extra", s.ids().get(MeetingSelection.MAX - 1));
  }

  @Test
  public void reloadDropsRowsThatAreGone () {
    MeetingSelection s = new MeetingSelection();
    assertEquals(MeetingSelection.Change.NONE, s.retain(Arrays.asList("a")));
    s.longPress("a");
    s.tap("b");
    assertEquals(MeetingSelection.Change.NONE, s.retain(Arrays.asList("a", "b", "c")));
    assertEquals(MeetingSelection.Change.COUNT, s.retain(Arrays.asList("b", "c")));
    assertEquals(Arrays.asList("b"), s.ids());
    assertEquals(MeetingSelection.Change.CLOSED, s.retain(Arrays.asList("c")));
    assertFalse(s.isActive());
    assertEquals(MeetingSelection.Change.NONE, s.longPress(""));
    s.longPress("x");
    s.clear();
    assertTrue(!s.isActive() && s.ids().isEmpty());
  }
}
