/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ChatGroupsTest {
  private static final long MIDNIGHT = 1_800_000_000L;

  private static SusModel.ChatInfo chat (long updatedAt, boolean pinned, int pinOrder) {
    SusModel.ChatInfo c = new SusModel.ChatInfo();
    c.id = 7;
    c.updatedAt = updatedAt;
    c.pinned = pinned;
    c.pinOrder = pinOrder;
    c.lastMessage = new SusModel.MessageInfo();
    return c;
  }

  private static int group (SusModel.ChatInfo c, boolean positionPinned) {
    return ChatGroups.of(TdFactory.order(c), positionPinned, MIDNIGHT);
  }

  @Test
  public void today_starts_at_midnight () {
    assertEquals(ChatGroups.TODAY, group(chat(MIDNIGHT, false, 0), false));
    assertEquals(ChatGroups.TODAY, group(chat(MIDNIGHT + 40_000, false, 0), false));
    assertEquals(ChatGroups.EARLIER, group(chat(MIDNIGHT - 1, false, 0), false));
  }

  @Test
  public void a_pinned_chat_is_pinned_however_old_and_in_a_folder_too () {
    for (int order : new int[] {-1, 0, 1, 40}) {
      assertEquals(ChatGroups.PINNED, group(chat(1_000, true, order), true));
      assertEquals("in a folder, pin order " + order, ChatGroups.PINNED, group(chat(1_000, true, order), false));
    }
  }

  @Test
  public void groups_follow_the_lists_order () {
    long pinned = TdFactory.order(chat(1_000, true, 2)), today = TdFactory.order(chat(MIDNIGHT + 5, false, 0)), earlier = TdFactory.order(chat(MIDNIGHT - 5, false, 0));
    assertTrue(pinned > today && today > earlier);
    assertTrue(ChatGroups.PINNED < ChatGroups.TODAY && ChatGroups.TODAY < ChatGroups.EARLIER);
  }

  @Test
  public void titles () {
    assertEquals("Today", ChatGroups.title(ChatGroups.TODAY));
    assertNull(ChatGroups.title(ChatGroups.ARCHIVE));
  }

  @Test
  public void a_folders_emoji_is_apart_from_its_words () {
    assertArrayEquals(new String[] {"📁", "Folder 1"}, ChatGroups.folderName("📁 Folder 1"));
    assertArrayEquals(new String[] {"🗓️", "Plans"}, ChatGroups.folderName("🗓️ Plans"));
    assertArrayEquals(new String[] {"", "My work"}, ChatGroups.folderName("My work"));
    assertArrayEquals(new String[] {"", "Дом и сад"}, ChatGroups.folderName("Дом и сад"));
    assertArrayEquals(new String[] {"", "📁"}, ChatGroups.folderName("📁"));
  }

  @Test
  public void counts () {
    assertEquals("Work", ChatGroups.withCount("Work", 0));
    assertEquals("Work · 3", ChatGroups.withCount("Work", 3));
    assertEquals("Work · 999+", ChatGroups.withCount("Work", 1200));
  }
}
