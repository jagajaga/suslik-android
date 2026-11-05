package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.junit.After;
import org.junit.Before;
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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Messages that did not reach the server: retried on their own when the failure was the connection or a restarting
 * gateway, failed with Resend / Copy / Edit / Delete otherwise, and kept across a restart. Played against the demo
 * backend with its send-failure switch.
 */
public class OutboxTest {
  private BlockingQueue<TdApi.Object> updates;
  private List<TdApi.Object> seen;
  private File dir;

  @Before
  public void setUp () throws Exception {
    SendRetry.testSpeedUp = 100; // 2 s → 20 ms; a minute → 600 ms
    FakeBackend.setSendFailure("off");
    dir = Files.createTempDirectory("sus-outbox").toFile();
  }

  @After
  public void tearDown () {
    SendRetry.testSpeedUp = 1;
    FakeBackend.setSendFailure("off");
  }

  private Client start () throws InterruptedException {
    updates = new ArrayBlockingQueue<>(10_000);
    seen = new ArrayList<>();
    BlockingQueue<TdApi.Object> q = updates;
    Client client = Client.create(q::add, Throwable::printStackTrace, Throwable::printStackTrace);
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateWaitTdlibParameters, 10_000);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    assertTrue(call(client, p) instanceof TdApi.Ok);
    return client;
  }

  private Client signIn () throws InterruptedException {
    Client client = start();
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateReady, 10_000);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    return client;
  }

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), r);
    return r;
  }

  @SuppressWarnings("unchecked")
  private <T extends TdApi.Object> T poll (Class<T> type, Predicate<T> match, long ms) throws InterruptedException {
    for (TdApi.Object o : seen) {
      if (type.isInstance(o) && match.test((T) o)) return (T) o;
    }
    long deadline = System.currentTimeMillis() + ms;
    while (System.currentTimeMillis() < deadline) {
      TdApi.Object o = updates.poll(20, TimeUnit.MILLISECONDS);
      if (o == null) continue;
      seen.add(o);
      if (type.isInstance(o) && match.test((T) o)) return (T) o;
    }
    return null;
  }

  private <T extends TdApi.Object> T await (Class<T> type, Predicate<T> match, long ms) throws InterruptedException {
    T found = poll(type, match, ms);
    if (found == null) fail("timed out waiting for " + type.getSimpleName());
    return found;
  }

  private long firstChat (Client client) throws InterruptedException {
    return ((TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 10))).chatIds[0];
  }

  private static TdApi.SendMessage text (long chatId, String text) {
    return new TdApi.SendMessage(chatId, null, null, null, null, new TdApi.InputMessageText(new TdApi.FormattedText(text, new TdApi.TextEntity[0]), null, false));
  }

  private static String textOf (TdApi.Message m) {
    return m.content instanceof TdApi.MessageText ? ((TdApi.MessageText) m.content).text.text : null;
  }

  /** How many of the chat's messages, as the server has them, are the owner's with this text. */
  private int onServer (Client client, long chatId, String text) throws InterruptedException {
    // A new engine would show the outbox too; count only server-style ids (low bits zero).
    TdApi.Messages h = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, 0, 0, 100, false));
    int n = 0;
    for (TdApi.Message m : h.messages) {
      if (m.isOutgoing && m.sendingState == null && text.equals(textOf(m))) n++;
    }
    return n;
  }

  @Test
  public void restartingGatewayIsRetriedUntilItGoesThrough () throws Exception {
    Client client = signIn();
    long chatId = firstChat(client);
    FakeBackend.setSendFailure("503x2");
    TdApi.Message pending = (TdApi.Message) call(client, text(chatId, "while restarting"));
    assertTrue(pending.sendingState instanceof TdApi.MessageSendingStatePending);
    TdApi.UpdateMessageSendSucceeded ok = await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == pending.id, 5_000);
    assertEquals("while restarting", textOf(ok.message));
    assertNull("never shown as failed while retrying", poll(TdApi.UpdateMessageSendFailed.class, u -> true, 0));
    assertEquals(1, onServer(client, chatId, "while restarting"));
  }

  @Test
  public void networkErrorsAreRetriedToo () throws Exception {
    Client client = signIn();
    long chatId = firstChat(client);
    FakeBackend.setSendFailure("netx3");
    TdApi.Message pending = (TdApi.Message) call(client, text(chatId, "offline"));
    await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == pending.id, 5_000);
  }

  @Test
  public void retryAfterALostAnswerReusesTheClientIdSoTheBotHearsItOnce () throws Exception {
    Client client = signIn();
    long chatId = firstChat(client);
    FakeBackend.setSendFailure("lostx1");
    TdApi.Message m = (TdApi.Message) call(client, text(chatId, "said once"));
    await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == m.id, 5_000);
    Thread.sleep(200);
    assertEquals(1, onServer(client, chatId, "said once"));
  }

  @Test
  public void eighthAttemptIsTheLast () throws Exception {
    Client client = signIn();
    long chatId = firstChat(client);
    FakeBackend.setSendFailure("503x7");
    TdApi.Message a = (TdApi.Message) call(client, text(chatId, "seven failures"));
    await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == a.id, 10_000);

    FakeBackend.setSendFailure("503x8");
    TdApi.Message b = (TdApi.Message) call(client, text(chatId, "eight failures"));
    TdApi.UpdateMessageSendFailed failed = await(TdApi.UpdateMessageSendFailed.class, u -> u.oldMessageId == b.id, 10_000);
    assertEquals(503, failed.error.code);
    assertTrue(((TdApi.MessageSendingStateFailed) failed.message.sendingState).canRetry);
    assertNull(poll(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == b.id, 300));
  }

  @Test
  public void refusalFailsAtOnceAndOffersResendCopyEdit () throws Exception {
    Client client = signIn();
    long chatId = firstChat(client);
    // Only one failure allowed: an automatic retry would get through, so none must happen.
    FakeBackend.setSendFailure("400x1");
    TdApi.Message m = (TdApi.Message) call(client, text(chatId, "refused **once**"));
    TdApi.UpdateMessageSendFailed failed = await(TdApi.UpdateMessageSendFailed.class, u -> u.oldMessageId == m.id, 5_000);
    assertEquals(400, failed.error.code);
    assertNull("a refusal is not retried", poll(TdApi.UpdateMessageSendSucceeded.class, u -> true, 300));

    // The failed bubble is a real message to the UI: properties (Copy needs canBeSaved), text for Copy/Share, history.
    TdApi.MessageProperties props = (TdApi.MessageProperties) call(client, new TdApi.GetMessageProperties(chatId, m.id));
    assertTrue(props.canBeSaved);
    assertTrue(props.canBeCopied);
    assertTrue(props.canBeEdited);
    assertTrue(props.canBeDeletedOnlyForSelf);
    TdApi.Message got = (TdApi.Message) call(client, new TdApi.GetMessage(chatId, m.id));
    assertTrue(got.sendingState instanceof TdApi.MessageSendingStateFailed);
    assertEquals("refused **once**", ((TdApi.Text) call(client, new SusFunctions.GetMessageMarkdown(chatId, new long[] {m.id}))).text);
    TdApi.Messages h = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, 0, 0, 50, false));
    assertEquals(m.id, h.messages[0].id);
    assertTrue(h.messages[0].sendingState instanceof TdApi.MessageSendingStateFailed);

    // Resend: the bubble moves to the bottom with a new id and goes through.
    TdApi.Messages resent = (TdApi.Messages) call(client, new TdApi.ResendMessages(chatId, new long[] {m.id}, null, 0));
    long newId = resent.messages[0].id;
    assertTrue(newId > m.id);
    await(TdApi.UpdateDeleteMessages.class, u -> u.messageIds.length == 1 && u.messageIds[0] == m.id, 2_000);
    await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == newId, 5_000);
    assertEquals(1, onServer(client, chatId, "refused once")); // Markdown rendered
    // A sent message cannot be resent or edited.
    assertTrue(call(client, new TdApi.ResendMessages(chatId, new long[] {newId}, null, 0)) instanceof TdApi.Error);
  }

  @Test
  public void editingAFailedMessageSendsTheNewText () throws Exception {
    Client client = signIn();
    long chatId = firstChat(client);
    FakeBackend.setSendFailure("413x1");
    TdApi.Message m = (TdApi.Message) call(client, text(chatId, "too long text"));
    await(TdApi.UpdateMessageSendFailed.class, u -> u.oldMessageId == m.id, 5_000);
    TdApi.Message edited = (TdApi.Message) call(client, new TdApi.EditMessageText(chatId, m.id, null,
      new TdApi.InputMessageText(new TdApi.FormattedText("short", new TdApi.TextEntity[0]), null, false)));
    assertEquals("short", textOf(edited));
    await(TdApi.UpdateMessageContent.class, u -> u.messageId == m.id, 2_000);
    TdApi.UpdateNewMessage again = await(TdApi.UpdateNewMessage.class, u -> u.message.id > m.id && "short".equals(textOf(u.message)), 2_000);
    await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == again.message.id, 5_000);
    assertEquals(1, onServer(client, chatId, "short"));
    assertEquals(0, onServer(client, chatId, "too long text"));
  }

  @Test
  public void failedMessageSurvivesARestartAndDeleteForgetsIt () throws Exception {
    Client client = signIn();
    long chatId = firstChat(client);
    FakeBackend.setSendFailure("400");
    TdApi.Message m = (TdApi.Message) call(client, text(chatId, "keep me"));
    await(TdApi.UpdateMessageSendFailed.class, u -> u.oldMessageId == m.id, 5_000);
    call(client, new TdApi.Close());

    // A new process: the session and the failed message come back.
    FakeBackend.setSendFailure("off");
    Client again = start();
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateReady, 10_000);
    call(again, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    TdApi.Messages h = (TdApi.Messages) call(again, new TdApi.GetChatHistory(chatId, 0, 0, 50, false));
    assertEquals(m.id, h.messages[0].id);
    assertEquals("keep me", textOf(h.messages[0]));
    assertTrue(h.messages[0].sendingState instanceof TdApi.MessageSendingStateFailed);
    assertEquals(400, ((TdApi.MessageSendingStateFailed) h.messages[0].sendingState).error.code);
    // Failed stays failed after a restart (only Resend sends it).
    assertNull(poll(TdApi.UpdateMessageSendSucceeded.class, u -> true, 300));

    call(again, new TdApi.DeleteMessages(chatId, new long[] {m.id}, false));
    TdApi.Messages after = (TdApi.Messages) call(again, new TdApi.GetChatHistory(chatId, 0, 0, 50, false));
    for (TdApi.Message x : after.messages) assertFalse(x.id == m.id);
    call(again, new TdApi.Close());
    assertFalse("the outbox file is gone with its last message", new File(dir, Outbox.FILE_NAME).exists());
  }

  @Test
  public void messageStillSendingWhenKilledGoesOutAfterTheRestart () throws Exception {
    Client client = signIn();
    long chatId = firstChat(client);
    FakeBackend.setSendFailure("503");
    TdApi.Message m = (TdApi.Message) call(client, text(chatId, "sent later"));
    Thread.sleep(100); // a couple of failed attempts, still retrying
    assertNull(poll(TdApi.UpdateMessageSendFailed.class, u -> true, 0));
    call(client, new TdApi.Close());

    FakeBackend.setSendFailure("off");
    Client again = start();
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateReady, 10_000);
    call(again, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == m.id, 5_000);
    assertEquals(1, onServer(again, chatId, "sent later"));
  }

  @Test
  public void outboxFileRoundTrip () throws Exception {
    Outbox store = new Outbox(dir);
    Outbox.Item item = new Outbox.Item();
    item.chatId = 7;
    item.clientId = "c-1";
    item.localId = (5L << 20) + 64 + 3;
    item.sendingId = 3;
    item.date = 1_761_750_900;
    item.text = "привет\nworld";
    item.failed = true;
    item.attempts = 8;
    item.errorCode = 503;
    item.errorMessage = "The bot is not reachable right now";
    Outbox.Part part = new Outbox.Part();
    part.id = item.localId;
    part.file = new SusModel.AttachmentInfo();
    part.file.name = "a.jpg";
    part.file.mimeType = "image/jpeg";
    part.file.localPath = "/tmp/a.jpg";
    part.file.width = 10;
    part.uploadedFileId = "f-9";
    item.parts.add(part);
    List<Outbox.Item> list = new ArrayList<>();
    list.add(item);
    store.save(list);
    Outbox.Item back = new Outbox(dir).load().get(0);
    assertEquals(item.chatId, back.chatId);
    assertEquals(item.clientId, back.clientId);
    assertEquals(item.localId, back.localId);
    assertEquals(item.sendingId, back.sendingId);
    assertEquals(item.date, back.date);
    assertEquals(item.text, back.text);
    assertTrue(back.failed);
    assertEquals(8, back.attempts);
    assertEquals(503, back.errorCode);
    assertEquals(item.errorMessage, back.errorMessage);
    assertEquals(1, back.parts.size());
    assertEquals(item.localId, back.parts.get(0).id);
    assertEquals("a.jpg", back.parts.get(0).file.name);
    assertEquals("/tmp/a.jpg", back.parts.get(0).file.localPath);
    assertEquals(10, back.parts.get(0).file.width);
    assertEquals("f-9", back.parts.get(0).uploadedFileId);
    store.save(new ArrayList<>());
    assertFalse(new File(dir, Outbox.FILE_NAME).exists());
  }
}
