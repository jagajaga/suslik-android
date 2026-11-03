package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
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
 * Replies (owner: "reply to message is not working"): Telegram X's reply bar (swipe or the menu's Reply) sends
 * `replyTo` with the message, the sent bubble has TDLib's reply header (with the quoted part and who wrote it), the
 * header's message is found for GetRepliedMessage, and all of it survives the gateway round trip, an unsent message
 * kept across a restart and a client restart. Before, the engine dropped the reply: the gateway never got it.
 */
public class RepliesTest {
  private BlockingQueue<TdApi.Object> updates;
  private List<TdApi.Object> seen;
  private File dir;

  @Before
  public void setUp () throws Exception {
    FakeBackend.setSendFailure("off");
    FakeBackend.lastReply = null;
    // The engine's own demo factory: other tests leave theirs installed (a fixed backend, no resumed server), and a
    // client restart here must find the demo server as it was left, as in the app.
    SusEngine.setBackendFactory((url, token) -> token != null ? FakeBackend.resumed() : new FakeBackend());
    dir = Files.createTempDirectory("sus-replies").toFile();
  }

  // --- wire format ---

  @Test
  public void gatewayJsonCarriesTheReplyBothWays () throws Exception {
    JSONObject plain = GatewayBackend.sendBody("c1", "hi", null, 0, null);
    assertFalse("no replyTo on a plain message", plain.has("replyTo"));
    JSONObject whole = GatewayBackend.sendBody("c2", "what did you mean here?", Collections.emptyList(), 7, null);
    assertEquals(7, whole.getJSONObject("replyTo").getLong("messageId"));
    assertFalse(whole.getJSONObject("replyTo").has("quote"));
    JSONObject part = GatewayBackend.sendBody("c3", "why?", null, 7, "before 8");
    assertEquals("before 8", part.getJSONObject("replyTo").getString("quote"));

    SusModel.MessageInfo m = GatewayBackend.parseMessage(new JSONObject(
      "{\"id\":9,\"chatId\":3,\"role\":\"user\",\"text\":\"why?\",\"date\":1,\"replyTo\":{\"messageId\":7,\"quote\":\"before 8\"}}"));
    assertEquals(7, m.replyTo);
    assertEquals("before 8", m.replyQuote);
    SusModel.MessageInfo none = GatewayBackend.parseMessage(new JSONObject("{\"id\":10,\"role\":\"user\",\"text\":\"x\"}"));
    assertEquals(0, none.replyTo);
    assertNull(none.replyQuote);

    TdApi.MessageReplyToMessage r = (TdApi.MessageReplyToMessage) TdFactory.message(m).replyTo;
    assertEquals(TdFactory.toTdMessageId(7), r.messageId);
    assertEquals(m.chatId, r.chatId);
    assertEquals("before 8", r.quote.text.text);
    assertTrue(r.quote.isManual);
    assertNull("a plain message has no reply header", TdFactory.message(none).replyTo);
  }

  @Test
  public void composerTargetsMapToGatewayIds () {
    assertEquals(7, TdFactory.replyTargetGatewayId(new TdApi.InputMessageReplyToMessage(TdFactory.toTdMessageId(7), null, 0, null)));
    assertEquals("an album's later part is the same message", 7,
      TdFactory.replyTargetGatewayId(new TdApi.InputMessageReplyToMessage(TdFactory.toTdMessageId(7) + 2, null, 0, null)));
    long pending = TdFactory.toTdMessageId(7) + TdFactory.PENDING_ID_BASE + 3;
    assertEquals("a message still being sent has no gateway id", 0, TdFactory.replyTargetGatewayId(new TdApi.InputMessageReplyToMessage(pending, null, 0, null)));
    assertEquals(0, TdFactory.replyTargetGatewayId(null));
    assertEquals("Telegram X's external form for this same chat", 7,
      TdFactory.replyTargetGatewayId(new TdApi.InputMessageReplyToExternalMessage(5, TdFactory.toTdMessageId(7), null, 0, null), 5));
    assertEquals("another chat's message is no reply here", 0,
      TdFactory.replyTargetGatewayId(new TdApi.InputMessageReplyToExternalMessage(6, TdFactory.toTdMessageId(7), null, 0, null), 5));
    assertNull(TdFactory.replyQuote(new TdApi.InputMessageReplyToMessage(1, new TdApi.InputTextQuote(new TdApi.FormattedText("  ", new TdApi.TextEntity[0]), 0), 0, null)));
  }

  @Test
  public void unsentReplyIsKeptAcrossARestart () {
    Outbox store = new Outbox(dir);
    Outbox.Item item = new Outbox.Item();
    item.chatId = 3;
    item.clientId = "k";
    item.text = "why?";
    item.replyTo = 7;
    item.replyQuote = "before 8";
    store.save(Collections.singletonList(item));
    Outbox.Item back = store.load().get(0);
    assertEquals(7, back.replyTo);
    assertEquals("before 8", back.replyQuote);
  }

  // --- the engine with the demo server ---

  @Test
  public void replyToTheBotGoesToTheServerAndTheBubbleShowsTheQuote () throws Exception {
    Client client = signIn();
    long chatId = chatIds(client)[0];
    TdApi.Message bot = newestFromBot(client, chatId);
    forgetSeen();

    TdApi.Message pending = (TdApi.Message) call(client, send(chatId, "what did you mean here?", bot.id, null));
    TdApi.MessageReplyToMessage header = (TdApi.MessageReplyToMessage) pending.replyTo;
    assertNotNull("the sending bubble already has its reply header", header);
    assertEquals(bot.id, header.messageId);
    assertEquals(chatId, header.chatId);

    TdApi.UpdateMessageSendSucceeded ok = await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == pending.id, 5_000);
    assertEquals(chatId + ":" + TdFactory.toGatewayMessageId(bot.id) + ":", FakeBackend.lastReply);
    TdApi.MessageReplyToMessage sent = (TdApi.MessageReplyToMessage) ok.message.replyTo;
    assertNotNull("the sent bubble keeps the header", sent);
    assertEquals(bot.id, sent.messageId);

    // The header's message, as Telegram X asks for it; and the sent message as history gives it back.
    TdApi.Object replied = call(client, new TdApi.GetRepliedMessage(chatId, ok.message.id));
    assertTrue("replied message: " + replied, replied instanceof TdApi.Message);
    assertEquals(bot.id, ((TdApi.Message) replied).id);
    TdApi.Message again = (TdApi.Message) call(client, new TdApi.GetMessage(chatId, ok.message.id));
    assertEquals(bot.id, ((TdApi.MessageReplyToMessage) again.replyTo).messageId);

    // The demo bot answers knowing what it was asked about (the gateway gives the real bot the same).
    TdApi.UpdateNewMessage answer = await(TdApi.UpdateNewMessage.class, u -> u.message.chatId == chatId && !u.message.isOutgoing, 10_000);
    assertNotNull(answer);
    call(client, new TdApi.Close());
  }

  @Test
  public void quotedPartNamesItsAuthorAndPositionAndSurvivesAClientRestart () throws Exception {
    Client client = signIn();
    long chatId = chatIds(client)[0];
    TdApi.Message bot = newestFromBot(client, chatId);
    String botText = ((TdApi.MessageText) bot.content).text.text;
    String quote = botText.substring(Math.min(3, botText.length() - 1), Math.min(botText.length(), 12)).trim();
    forgetSeen();

    TdApi.Message pending = (TdApi.Message) call(client, send(chatId, "why?", bot.id, quote));
    TdApi.UpdateMessageSendSucceeded ok = await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == pending.id, 5_000);
    assertEquals(chatId + ":" + TdFactory.toGatewayMessageId(bot.id) + ":" + quote, FakeBackend.lastReply);
    TdApi.MessageReplyToMessage r = (TdApi.MessageReplyToMessage) ok.message.replyTo;
    assertEquals(quote, r.quote.text.text);
    assertTrue("Telegram X titles the quote by its origin", r.origin instanceof TdApi.MessageOriginUser);
    assertEquals("the bot wrote it", chatId, ((TdApi.MessageOriginUser) r.origin).senderUserId);
    assertEquals(botText.indexOf(quote), r.quote.position);

    // A new client (Telegram X restarts its TDLib client; the demo server keeps its messages, as the gateway does).
    long sentId = ok.message.id;
    Client again = restart(client);
    TdApi.Messages h = (TdApi.Messages) call(again, new TdApi.GetChatHistory(chatId, 0, 0, 20, false));
    TdApi.Message reloaded = null;
    for (TdApi.Message m : h.messages) if (m.id == sentId) reloaded = m;
    assertNotNull("the reply is in the history after a restart", reloaded);
    TdApi.MessageReplyToMessage back = (TdApi.MessageReplyToMessage) reloaded.replyTo;
    assertEquals(bot.id, back.messageId);
    assertEquals(quote, back.quote.text.text);
    assertTrue(back.origin instanceof TdApi.MessageOriginUser);
    call(again, new TdApi.Close());
  }

  @Test
  public void replyToOwnMessageAndToAMessageNotHeld () throws Exception {
    Client client = signIn();
    long chatId = chatIds(client)[0];
    TdApi.Messages h = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, 0, 0, 20, false));
    TdApi.Message mine = null;
    for (TdApi.Message m : h.messages) if (m.isOutgoing && (mine == null || m.id > mine.id)) mine = m;
    assertNotNull("the demo chat has an owner message", mine);
    long mineId = mine.id;
    forgetSeen();
    TdApi.Message pending = (TdApi.Message) call(client, send(chatId, "and this one", mineId, null));
    TdApi.UpdateMessageSendSucceeded ok = await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == pending.id, 5_000);
    assertEquals(mineId, ((TdApi.MessageReplyToMessage) ok.message.replyTo).messageId);

    // A reply to a message still being sent: Telegram X never offers it; if asked, it goes as a plain message.
    long notSent = TdFactory.toTdMessageId(1) + TdFactory.PENDING_ID_BASE + 99;
    TdApi.Message plain = (TdApi.Message) call(client, send(chatId, "plain", notSent, null));
    assertNull(plain.replyTo);
    call(client, new TdApi.Close());
  }

  // --- helpers ---

  private static TdApi.SendMessage send (long chatId, String text, long replyTo, String quote) {
    TdApi.InputTextQuote q = quote != null ? new TdApi.InputTextQuote(new TdApi.FormattedText(quote, new TdApi.TextEntity[0]), 0) : null;
    return new TdApi.SendMessage(chatId, null, new TdApi.InputMessageReplyToMessage(replyTo, q, 0, null), null, null,
      new TdApi.InputMessageText(new TdApi.FormattedText(text, new TdApi.TextEntity[0]), null, true));
  }

  private TdApi.Message newestFromBot (Client client, long chatId) throws InterruptedException {
    TdApi.Messages h = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, 0, 0, 20, false));
    for (TdApi.Message m : h.messages) if (!m.isOutgoing && m.content instanceof TdApi.MessageText) return m;
    fail("no bot message in the demo chat");
    return null;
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
    poll(TdApi.Ok.class, u -> false, 100);
    seen.clear();
  }

  private long[] chatIds (Client client) throws InterruptedException {
    return ((TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 50))).chatIds;
  }
}
