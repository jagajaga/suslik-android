package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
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
 * Per-chat drafts (owner: "if text was on input field in chat but not sent — don't delete it if we quit the chat"):
 * Telegram X's setChatDraftMessage is kept on the phone, comes back as chat.draftMessage (also after a restart), moves
 * the chat up like Telegram, keeps the replied message, and goes away when the text is sent or emptied.
 */
public class DraftsTest {
  private BlockingQueue<TdApi.Object> updates;
  private List<TdApi.Object> seen;
  private File dir;

  @Before
  public void setUp () throws Exception {
    FakeBackend.setSendFailure("off");
    FakeBackend.tidyPin = false; // the demo starts with nothing pinned: a draft's chat goes to the very top
    dir = Files.createTempDirectory("sus-drafts").toFile();
  }

  @org.junit.After
  public void tearDown () {
    FakeBackend.tidyPin = true;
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

  private Client restart (Client old) throws InterruptedException {
    call(old, new TdApi.Close());
    Client again = start();
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateReady, 10_000);
    call(again, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    return again;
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

  private void forgetSeen () throws InterruptedException {
    poll(TdApi.Ok.class, u -> false, 100); // drain
    seen.clear();
  }

  private long[] chatIds (Client client) throws InterruptedException {
    return ((TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 50))).chatIds;
  }

  private static TdApi.DraftMessage draft (String text, long replyTo, int date) {
    TdApi.FormattedText t = new TdApi.FormattedText(text, new TdApi.TextEntity[] {new TdApi.TextEntity(0, Math.min(4, text.length()), new TdApi.TextEntityTypeBold())});
    return new TdApi.DraftMessage(replyTo != 0 ? new TdApi.InputMessageReplyToMessage(replyTo, null, 0, null) : null, date, new TdApi.DraftMessageContentText(t, null), 0, null);
  }

  private static TdApi.SetChatDraftMessage set (long chatId, TdApi.DraftMessage d) {
    return new TdApi.SetChatDraftMessage(chatId, null, d);
  }

  private static TdApi.Chat chat (Client client, long chatId) throws InterruptedException {
    return (TdApi.Chat) call(client, new TdApi.GetChat(chatId));
  }

  private static int now () {
    return (int) (System.currentTimeMillis() / 1000L);
  }

  @Test
  public void draftIsAnnouncedAndKeptAcrossARestartWithItsReply () throws Exception {
    Client client = signIn();
    long[] ids = chatIds(client);
    long chatId = ids[ids.length - 1]; // the oldest chat
    TdApi.Messages h = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, 0, 0, 10, false));
    long replyTo = h.messages[h.messages.length - 1].id;
    forgetSeen();

    assertTrue(call(client, set(chatId, draft("half a thought", replyTo, now() + 60))) instanceof TdApi.Ok);
    TdApi.UpdateChatDraftMessage u = await(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chatId, 2_000);
    assertEquals("half a thought", Drafts.text(u.draftMessage));
    assertEquals(replyTo, Drafts.replyToMessageId(u.draftMessage));
    // Typing a draft is activity: the chat moves to the top, as in Telegram.
    assertEquals(chatId, chatIds(client)[0]);
    assertTrue(u.positions.length == 1 && u.positions[0].order > 0);
    assertEquals("half a thought", Drafts.text(chat(client, chatId).draftMessage));

    Client again = restart(client);
    TdApi.UpdateNewChat announced = await(TdApi.UpdateNewChat.class, x -> x.chat.id == chatId, 5_000);
    assertEquals("the chat list row has the draft at once", "half a thought", Drafts.text(announced.chat.draftMessage));
    TdApi.DraftMessage back = chat(again, chatId).draftMessage;
    assertEquals("half a thought", Drafts.text(back));
    assertEquals(replyTo, Drafts.replyToMessageId(back));
    TdApi.TextEntity[] es = ((TdApi.DraftMessageContentText) back.content).text.entities;
    assertEquals(1, es.length);
    assertTrue(es[0].type instanceof TdApi.TextEntityTypeBold);
    assertEquals(chatId, chatIds(again)[0]);
    // The composer shows the replied message: Telegram X asks for it before the history is loaded.
    TdApi.Object replied = call(again, new TdApi.GetMessage(chatId, replyTo));
    assertTrue("replied message found after a restart: " + replied, replied instanceof TdApi.Message);
    assertEquals(replyTo, ((TdApi.Message) replied).id);
    call(again, new TdApi.Close());
  }

  @Test
  public void sendingTheTextClearsTheDraft () throws Exception {
    Client client = signIn();
    long chatId = chatIds(client)[0];
    call(client, set(chatId, draft("send me", 0, now())));
    await(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chatId && x.draftMessage != null, 2_000);
    forgetSeen();

    call(client, new TdApi.SendMessage(chatId, null, null, null, null,
      new TdApi.InputMessageText(new TdApi.FormattedText("send me", new TdApi.TextEntity[0]), null, true)));
    TdApi.UpdateChatDraftMessage cleared = await(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chatId, 2_000);
    assertNull(cleared.draftMessage);
    assertNull(chat(client, chatId).draftMessage);
    Client again = restart(client);
    assertNull("gone after a restart too", chat(again, chatId).draftMessage);
    assertFalse("no file left without drafts", new File(dir, Drafts.FILE_NAME).exists());
    call(again, new TdApi.Close());
  }

  @Test
  public void emptyTextClearsAndAnUnchangedDraftIsNotRepeated () throws Exception {
    Client client = signIn();
    long chatId = chatIds(client)[0];
    call(client, set(chatId, draft("x", 0, now())));
    await(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chatId && x.draftMessage != null, 2_000);
    forgetSeen();
    call(client, set(chatId, draft("x", 0, now() + 5))); // same text, Telegram X saving on every blur
    assertNull(poll(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chatId, 300));

    call(client, set(chatId, draft("   ", 0, now())));
    TdApi.UpdateChatDraftMessage cleared = await(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chatId, 2_000);
    assertNull(cleared.draftMessage);
    assertNull(chat(client, chatId).draftMessage);
    call(client, new TdApi.Close());
  }

  @Test
  public void replyWithoutTextIsAlsoADraft () throws Exception {
    Client client = signIn();
    long chatId = chatIds(client)[0];
    TdApi.Messages h = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, 0, 0, 10, false));
    long replyTo = h.messages[0].id;
    call(client, set(chatId, draft("", replyTo, now())));
    TdApi.UpdateChatDraftMessage u = await(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chatId, 2_000);
    assertEquals(replyTo, Drafts.replyToMessageId(u.draftMessage));
    call(client, new TdApi.Close());
  }

  @Test
  public void signingOutForgetsDrafts () throws Exception {
    Client client = signIn();
    long chatId = chatIds(client)[0];
    call(client, set(chatId, draft("private", 0, now())));
    await(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chatId, 2_000);
    assertTrue(new File(dir, Drafts.FILE_NAME).exists());
    call(client, new TdApi.LogOut());
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateClosed, 10_000);
    assertFalse(new File(dir, Drafts.FILE_NAME).exists());
  }

  @Test
  public void fileRoundTripKeepsTextEntitiesReplyAndQuote () throws Exception {
    Drafts a = new Drafts(dir);
    TdApi.DraftMessage d = draft("bold rest", 42 << 20, 1_700_000_000);
    ((TdApi.InputMessageReplyToMessage) d.replyTo).quote = new TdApi.InputTextQuote(new TdApi.FormattedText("quoted", new TdApi.TextEntity[0]), 3);
    assertTrue(a.set(7, d));
    Drafts b = new Drafts(dir);
    b.load();
    TdApi.DraftMessage back = b.get(7);
    assertEquals("bold rest", Drafts.text(back));
    assertEquals(42 << 20, Drafts.replyToMessageId(back));
    assertEquals(1_700_000_000, back.date);
    assertEquals("quoted", ((TdApi.InputMessageReplyToMessage) back.replyTo).quote.text.text);
    assertEquals(3, ((TdApi.InputMessageReplyToMessage) back.replyTo).quote.position);
    TdApi.TextEntity e = ((TdApi.DraftMessageContentText) back.content).text.entities[0];
    assertEquals(0, e.offset);
    assertEquals(4, e.length);
    assertTrue(e.type instanceof TdApi.TextEntityTypeBold);
  }
}
