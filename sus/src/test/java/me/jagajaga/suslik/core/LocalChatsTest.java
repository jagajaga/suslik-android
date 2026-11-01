package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LocalChatsTest {
  private static final long BASE = 1_761_750_900L;

  private final LocalChats chats = new LocalChats();
  private final List<TdApi.Update> updates = new ArrayList<>();
  private final Map<Long, String> avatars = new HashMap<>();

  private TdApi.Chat put (int lines) {
    LocalChats.Line[] l = new LocalChats.Line[lines];
    for (int i = 0; i < lines; i++) l[i] = new LocalChats.Line(i % 3, 60.0 * i + 2, "line " + i);
    return chats.put(new SusFunctions.PutLocalChat("rec-1", "Pitch", BASE, new LocalChats.Speaker[] {
      new LocalChats.Speaker(0, "Blake Ito", 3, false, null),
      new LocalChats.Speaker(1, "You", 0, true, null),
      new LocalChats.Speaker(2, "Speaker 3", 5, false, "?"),
    }, l), updates::add, avatars);
  }

  @Test
  public void chatIsAReadOnlyGroupOutOfTheChatList () {
    TdApi.Chat chat = put(5);
    assertTrue(chat.id < 0);
    assertTrue(chat.type instanceof TdApi.ChatTypeBasicGroup);
    assertEquals(0, chat.positions.length);
    assertTrue(!chat.permissions.canSendBasicMessages);
    assertTrue(LocalChats.isLocal(chat.id));
    // two speaker users, the group, the chat
    assertEquals(4, updates.size());
    assertTrue(updates.get(3) instanceof TdApi.UpdateNewChat);
    assertEquals("?", avatars.get(LocalChats.USER_BASE + 2));
  }

  @Test
  public void ownerLinesAreOutgoing () {
    TdApi.Chat chat = put(3);
    TdApi.Message first = (TdApi.Message) chats.handle(new TdApi.GetMessage(chat.id, LocalChats.messageId(0)));
    TdApi.Message second = (TdApi.Message) chats.handle(new TdApi.GetMessage(chat.id, LocalChats.messageId(1)));
    assertTrue(!first.isOutgoing);
    assertTrue(second.isOutgoing);
    assertEquals(TdFactory.MY_USER_ID, ((TdApi.MessageSenderUser) second.senderId).userId);
    TdApi.User blake = (TdApi.User) chats.handle(new TdApi.GetUser(((TdApi.MessageSenderUser) first.senderId).userId));
    assertEquals("Blake Ito", blake.firstName);
  }

  @Test
  public void historyPagesNewestFirst () {
    TdApi.Chat chat = put(10);
    TdApi.Messages page = (TdApi.Messages) chats.handle(new TdApi.GetChatHistory(chat.id, 0, 0, 4, false));
    assertEquals(4, page.totalCount);
    assertEquals(LocalChats.messageId(9), page.messages[0].id);
    assertEquals(LocalChats.messageId(6), page.messages[3].id);
    TdApi.Messages older = (TdApi.Messages) chats.handle(new TdApi.GetChatHistory(chat.id, page.messages[3].id, 0, 4, false));
    assertEquals(LocalChats.messageId(6), older.messages[0].id); // the anchor itself comes back first
    TdApi.Messages around = (TdApi.Messages) chats.handle(new TdApi.GetChatHistory(chat.id, LocalChats.messageId(5), -2, 5, false));
    assertEquals(LocalChats.messageId(7), around.messages[0].id);
    assertEquals(LocalChats.messageId(3), around.messages[4].id);
  }

  @Test
  public void timeIsTheOffsetIntoTheRecording () {
    TdApi.Chat chat = put(3);
    assertEquals("2:02", LocalChats.timeLabel(chat.id, BASE + 122));
    assertEquals("1:02:10", LocalChats.timeLabel(chat.id, BASE + 3730));
    assertNull(LocalChats.timeLabel(12345, BASE));
  }

  @Test
  public void otherChatsAreNotAnswered () {
    put(2);
    assertNull(chats.handle(new TdApi.GetChat(77)));
    assertNull(chats.handle(new TdApi.GetUser(77)));
  }

  @Test
  public void searchFindsLines () {
    TdApi.Chat chat = put(12);
    TdApi.FoundChatMessages found = (TdApi.FoundChatMessages) chats.handle(new TdApi.SearchChatMessages(chat.id, null, "line 1", null, 0, 0, 20, null));
    assertEquals(3, found.totalCount); // line 11, 10, 1
  }

  @Test
  public void putAgainKeepsTheChatId () {
    long id = put(2).id;
    assertEquals(id, put(4).id);
  }

  @Test
  public void nothingIsPinned () {
    TdApi.Chat chat = put(5);
    TdApi.FoundChatMessages found = (TdApi.FoundChatMessages) chats.handle(new TdApi.SearchChatMessages(chat.id, null, "", null, 0, 0, 20, new TdApi.SearchMessagesFilterPinned()));
    assertEquals(0, found.totalCount);
  }
}
