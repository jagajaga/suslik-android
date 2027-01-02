package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** The TdApi conversation Telegram X has with TDLib, played against the demo backend. */
public class EngineFlowTest {
  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(10_000);
  private final List<TdApi.Object> seen = new ArrayList<>();

  private Client newClient () {
    return Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
  }

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), r);
    return r;
  }

  @SuppressWarnings("unchecked")
  private <T extends TdApi.Object> T await (Class<T> type, Predicate<T> match) throws InterruptedException {
    for (TdApi.Object o : seen) {
      if (type.isInstance(o) && match.test((T) o)) return (T) o;
    }
    long deadline = System.currentTimeMillis() + 10_000;
    while (System.currentTimeMillis() < deadline) {
      TdApi.Object o = updates.poll(100, TimeUnit.MILLISECONDS);
      if (o == null) continue;
      seen.add(o);
      if (type.isInstance(o) && match.test((T) o)) return (T) o;
    }
    fail("timed out waiting for " + type.getSimpleName());
    return null;
  }

  private static TdApi.SetTdlibParameters params (File dir) {
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    return p;
  }

  /**
   * Telegram X opens the next client the moment one says it is closed, and keeps that client's thread as "the" TDLib
   * thread; an answer of the closed one on any other thread crashes it (Tdlib.ensureTdlibThread).
   */
  @Test
  public void aClosedClientAnswersOnTheThreadOfTheNextOne () throws Exception {
    BlockingQueue<Thread> next = new ArrayBlockingQueue<>(1);
    BlockingQueue<Thread> late = new ArrayBlockingQueue<>(1);
    java.util.concurrent.CountDownLatch asked = new java.util.concurrent.CountDownLatch(1);
    Client client = Client.create(u -> {
      if (!(u instanceof TdApi.UpdateAuthorizationState) || !(((TdApi.UpdateAuthorizationState) u).authorizationState instanceof TdApi.AuthorizationStateClosed)) return;
      try { asked.await(10, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
      newClient().send(new TdApi.SetOption("use_pfs", new TdApi.OptionValueBoolean(true)), r -> next.add(Thread.currentThread()));
    }, Throwable::printStackTrace, Throwable::printStackTrace);
    client.send(new TdApi.Close(), null);
    client.send(new TdApi.LoadChats(new TdApi.ChatListMain(), 20), r -> late.add(Thread.currentThread()));
    asked.countDown();
    Thread a = late.poll(10, TimeUnit.SECONDS);
    assertNotNull("what was asked before the end is answered", a);
    assertEquals(next.poll(10, TimeUnit.SECONDS), a);
  }

  @Test
  public void loginListChatsChatAndStream () throws Exception {
    File dir = Files.createTempDirectory("sus").toFile();
    Client client = newClient();
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateWaitTdlibParameters);
    assertTrue(call(client, params(dir)) instanceof TdApi.Ok);
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateWaitPhoneNumber);

    TdApi.Object bad = call(client, new SusFunctions.Login("demo", "wrong", "000000", "test"));
    assertTrue(bad instanceof TdApi.Error);
    assertEquals(401, ((TdApi.Error) bad).code);

    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateReady);
    await(TdApi.UpdateUser.class, u -> u.user.id == TdFactory.MY_USER_ID);
    // One message is one message (owner): Telegram X splits text at this option, read from updates only.
    TdApi.UpdateOption max = await(TdApi.UpdateOption.class, u -> u.name.equals("message_text_length_max"));
    assertEquals(SusEngine.MAX_MESSAGE_CHARS, ((TdApi.OptionValueInteger) max.value).value);
    assertEquals(100_000, SusEngine.MAX_MESSAGE_CHARS);

    assertTrue(call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 20)) instanceof TdApi.Ok);
    TdApi.UpdateNewChat first = await(TdApi.UpdateNewChat.class, u -> true);
    assertEquals(1, first.chat.positions.length);
    assertTrue(first.chat.type instanceof TdApi.ChatTypePrivate);
    // the bot user of the chat was announced before the chat
    int userIndex = -1, chatIndex = -1;
    for (int i = 0; i < seen.size(); i++) {
      if (seen.get(i) instanceof TdApi.UpdateUser && ((TdApi.UpdateUser) seen.get(i)).user.id == first.chat.id && userIndex < 0) userIndex = i;
      if (seen.get(i) == first) chatIndex = i;
    }
    assertTrue(userIndex >= 0 && userIndex < chatIndex);
    TdApi.Object end = call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    assertEquals(404, ((TdApi.Error) end).code);

    TdApi.Chats chats = (TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 10));
    assertEquals(42, chats.totalCount); // incl. the nine chats with drawings, the one with everything else an answer may have, the demo people, meeting and reading chats, the seven interactive-card chats, the four widget chats, the tables chat, the selection chat, the workspace chat, the chip-wrap chat and Tidy up's ten
    long chatId = chats.chatIds[0];

    // message search (the demo answers like the gateway): a person's name finds the chats mentioning them
    TdApi.FoundMessages found = (TdApi.FoundMessages) call(client, new TdApi.SearchMessages(new TdApi.ChatListMain(), "blake ito", "", 20, null, null, 0, 0));
    assertEquals(2, found.messages.length);
    assertTrue(found.messages[0].date >= found.messages[1].date);
    TdApi.FoundMessages none = (TdApi.FoundMessages) call(client, new TdApi.SearchMessages(new TdApi.ChatListMain(), "nobody here", "", 20, null, null, 0, 0));
    assertEquals(0, none.messages.length);

    TdApi.Messages history = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, 0, 0, 50, false));
    assertTrue(history.messages.length >= 2);
    assertTrue(history.messages[0].id > history.messages[1].id); // newest first
    assertEquals(0, history.messages[0].id & ((1 << 20) - 1)); // server-style ids
    // older page from the oldest message is inclusive of the anchor and then ends
    TdApi.Message oldest = history.messages[history.messages.length - 1];
    TdApi.Messages older = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, oldest.id, 0, 50, false));
    assertEquals(1, older.messages.length);

    call(client, new TdApi.OpenChat(chatId));
    TdApi.InputMessageText input = new TdApi.InputMessageText(new TdApi.FormattedText("hello bot", new TdApi.TextEntity[0]), null, true);
    TdApi.Message pending = (TdApi.Message) call(client, new TdApi.SendMessage(chatId, null, null, null, null, input));
    assertNotNull(pending.sendingState);
    TdApi.UpdateMessageSendSucceeded ok = await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == pending.id);
    assertTrue(ok.message.isOutgoing);
    TdApi.UpdateNewMessage reply = await(TdApi.UpdateNewMessage.class, u -> !u.message.isOutgoing && u.message.chatId == chatId);
    await(TdApi.UpdateChatAction.class, u -> u.chatId == chatId && u.action instanceof TdApi.ChatActionTyping);
    TdApi.UpdateMessageContent last = await(TdApi.UpdateMessageContent.class, u -> u.messageId == reply.message.id
      && ((TdApi.MessageText) u.newContent).text.text.equals("Ты написал: hello bot"));
    assertNotNull(last);
    await(TdApi.UpdateChatAction.class, u -> u.chatId == chatId && u.action instanceof TdApi.ChatActionCancel);

    // rename, archive
    assertTrue(call(client, new TdApi.SetChatTitle(chatId, "Renamed")) instanceof TdApi.Ok);
    await(TdApi.UpdateChatTitle.class, u -> u.chatId == chatId && u.title.equals("Renamed"));
    assertTrue(call(client, new TdApi.AddChatToList(chatId, new TdApi.ChatListArchive())) instanceof TdApi.Ok);
    await(TdApi.UpdateChatAddedToList.class, u -> u.chatId == chatId && u.chatList instanceof TdApi.ChatListArchive);

    // new chat
    TdApi.Chat created = (TdApi.Chat) call(client, new SusFunctions.CreateChat("Fresh"));
    assertEquals("Fresh", created.title);
    await(TdApi.UpdateNewChat.class, u -> u.chat.id == created.id);

    // unknown functions are answered, never left hanging
    TdApi.Object unknown = call(client, new TdApi.GetInstalledStickerSets(new TdApi.StickerTypeRegular()));
    assertEquals(SusFunctions.ERROR_UNSUPPORTED, ((TdApi.Error) unknown).code);

    // the session survives a restart; logging out forgets it
    call(client, new TdApi.Close());
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateClosed);
    seen.clear();
    updates.clear();
    Client again = newClient();
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateWaitTdlibParameters);
    call(again, params(dir));
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateReady);
    call(again, new TdApi.LogOut());
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateClosed);
    seen.clear();
    updates.clear();
    Client third = newClient();
    call(third, params(dir));
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateWaitPhoneNumber);
  }

  @Test
  public void sendsAFileAndShowsItAsADocument () throws Exception {
    File dir = Files.createTempDirectory("sus").toFile();
    Client client = newClient();
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateWaitTdlibParameters);
    call(client, params(dir));
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateReady);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    TdApi.UpdateNewChat chat = await(TdApi.UpdateNewChat.class, u -> true);

    File pdf = new File(dir, "report.pdf");
    Files.write(pdf.toPath(), new byte[] {'%', 'P', 'D', 'F', 1, 2, 3});
    TdApi.SendMessage send = new TdApi.SendMessage();
    send.chatId = chat.chat.id;
    send.inputMessageContent = new TdApi.InputMessageDocument(new TdApi.InputDocument(new TdApi.InputFileLocal(pdf.getPath()), null, false), new TdApi.FormattedText("see", new TdApi.TextEntity[0]));
    TdApi.Object pending = call(client, send);
    assertTrue(pending instanceof TdApi.Message);
    TdApi.MessageDocument shown = (TdApi.MessageDocument) ((TdApi.Message) pending).content;
    assertEquals("report.pdf", shown.document.fileName);
    assertEquals(pdf.getPath(), shown.document.document.local.path);
    TdApi.UpdateMessageSendSucceeded ok = await(TdApi.UpdateMessageSendSucceeded.class, u -> true);
    TdApi.MessageDocument done = (TdApi.MessageDocument) ok.message.content;
    assertEquals("see", done.caption.text);
    assertEquals("application/pdf", done.document.mimeType);
    assertTrue("uploaded file stays local", done.document.document.local.isDownloadingCompleted);
    assertEquals(shown.document.document.id, done.document.document.id);
  }
}
