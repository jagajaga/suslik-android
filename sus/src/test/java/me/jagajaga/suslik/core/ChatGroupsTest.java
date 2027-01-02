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

  /**
   * A group's title is a decoration over its first row, so whatever adds, moves, removes or changes a chat must have the
   * list measure its decorations again: without it a new first row's title was painted over the row above.
   */
  @Test public void everyChangeOfTheListMeasuresTheGroupsAgain () throws java.io.IOException {
    String adapter = source("component/dialogs/ChatsAdapter.java");
    assertTrue(between(adapter, "private static int suslikOrder (int flags) {", "\n  }").contains("return ChatView.suslikRows() ? flags | ORDER_INVALIDATE_DECORATIONS : flags;"));
    for (String name : new String[] {"removeChatById", "moveChat", "addChat", "updateChat"}) {
      String body = between(adapter, "public int " + name + " (TdApi.Chat chat,", "\n  }");
      for (String line : body.split("\n")) {
        String l = line.trim();
        if (l.startsWith("return ") && !l.equals("return 0;")) assertTrue(name + ": " + l, l.startsWith("return suslikOrder("));
      }
    }
    String list = source("v/ChatsRecyclerView.java");
    assertTrue("a new message without a move", between(list, "public void updateChatTopMessage (", "\n  }").contains("if (ChatView.suslikRows()) adapter.invalidateAttachedItemDecorations();"));
  }

  private static String between (String s, String from, String to) {
    int a = s.indexOf(from);
    assertTrue("no " + from, a >= 0);
    return s.substring(a, s.indexOf(to, a));
  }

  private static String source (String path) throws java.io.IOException {
    for (String root : new String[] {"app", "../app"}) {
      java.nio.file.Path p = java.nio.file.Paths.get(root, "src/main/java/org/thunderdog/challegram", path);
      if (java.nio.file.Files.exists(p)) return new String(java.nio.file.Files.readAllBytes(p), java.nio.charset.StandardCharsets.UTF_8);
    }
    throw new AssertionError("no " + path);
  }
}
