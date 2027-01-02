package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

// feature: inbox
public class InboxNeedsTest {
  private static String item (String id, String kind, String priority, String actions, boolean read) {
    return "{\"id\":\"" + id + "\",\"kind\":\"" + kind + "\",\"priority\":\"" + priority + "\",\"actions\":" + actions + ",\"read\":" + read + "}";
  }

  private static String inbox (String... items) {
    return "{\"items\":[" + String.join(",", items) + "]}";
  }

  @Test public void newsIsUnreadButNeedsNothing () {
    InboxNeeds.Counts c = InboxNeeds.count(inbox(
      item("a", "meeting", "normal", "[]", false), item("b", "brief", "normal", "[]", false), item("c", "backup", "normal", "[]", false)), null);
    assertEquals(new InboxNeeds.Counts(3, 0), c);
  }

  @Test public void buttonsUrgencyAndAskingKindsNeedTheOwner () {
    InboxNeeds.Counts c = InboxNeeds.count(inbox(
      item("a", "info", "normal", "[{\"id\":\"ok\",\"label\":\"OK\"}]", false), item("b", "info", "high", "[]", false),
      item("c", "reminder", "normal", "[]", false), item("d", "reminder", "normal", "[]", true), item("e", "info", "normal", "[]", false)), Collections.emptySet());
    assertEquals(new InboxNeeds.Counts(4, 3), c);
  }

  @Test public void aCardToFillInWaitsToo () {
    String json = "{\"items\":[{\"id\":\"a\",\"kind\":\"info\",\"hasCard\":true},{\"id\":\"b\",\"kind\":\"info\",\"hasCard\":false}]}";
    assertEquals(new InboxNeeds.Counts(2, 1), InboxNeeds.count(json, null));
  }

  @Test public void whatThisPhoneHasStillToSendCountsAsDone () {
    String json = inbox(item("a", "reminder", "normal", "[]", false), item("b", "reminder", "normal", "[]", false), item("c", "reminder", "normal", "[]", false));
    assertEquals(new InboxNeeds.Counts(1, 1), InboxNeeds.count(json, Arrays.asList("inbox:a:read", "inbox:b:dismiss")));
  }

  @Test public void anAnswerThatIsNotAnInboxCountsNothing () {
    assertNull(InboxNeeds.count("{}", null));
    assertNull(InboxNeeds.count("<html>", null));
  }

  @Test public void theWords () {
    assertNull(InboxNeeds.text(0));
    assertEquals("1 thing needs you", InboxNeeds.text(1));
    assertEquals("2 things need you", InboxNeeds.text(2));
    assertTrue(InboxNeeds.asks("email", false, false));
    assertFalse(InboxNeeds.asks("info", false, false));
  }
}
