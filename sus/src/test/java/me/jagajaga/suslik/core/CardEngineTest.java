package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;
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

/** Answering cards through the engine, against the demo server (its answer route follows the gateway's rules). */
public class CardEngineTest {
  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(10_000);
  private final List<TdApi.Object> seen = new ArrayList<>();

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), r);
    return r;
  }

  @SuppressWarnings("unchecked")
  private <T extends TdApi.Object> T await (Class<T> type, Predicate<T> match) throws InterruptedException {
    for (TdApi.Object o : seen) if (type.isInstance(o) && match.test((T) o)) return (T) o;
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

  private Client signedIn () throws Exception {
    File dir = Files.createTempDirectory("sus-cards").toFile();
    Client client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateWaitTdlibParameters);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    assertTrue(call(client, p) instanceof TdApi.Ok);
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateReady);
    assertTrue(call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 50)) instanceof TdApi.Ok);
    return client;
  }

  private long chat (String title) throws InterruptedException {
    return await(TdApi.UpdateNewChat.class, u -> title.equals(u.chat.title)).chat.id;
  }

  private static TdApi.Messages history (Client client, long chatId) throws InterruptedException {
    call(client, new TdApi.OpenChat(chatId));
    // As Telegram X pages it: from the newest, then on from the oldest one returned.
    List<TdApi.Message> all = new ArrayList<>();
    long from = 0;
    for (int i = 0; i < 10; i++) {
      TdApi.Messages page = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, from, from == 0 ? 0 : 0, 50, false));
      if (page.messages.length == 0) break;
      for (TdApi.Message m : page.messages) if (m.id != from) all.add(m);
      long oldest = page.messages[page.messages.length - 1].id;
      if (oldest == from) break;
      from = oldest;
    }
    return new TdApi.Messages(all.size(), all.toArray(new TdApi.Message[0]));
  }

  private static TdApi.Message withCard (TdApi.Messages h, String cardId) {
    for (TdApi.Message m : h.messages) {
      Card c = CardMarkup.card(m.replyMarkup);
      if (c != null && c.id.equals(cardId)) return m;
      if (m.replyMarkup instanceof TdApi.ReplyMarkupInlineKeyboard) {
        for (TdApi.InlineKeyboardButton[] row : ((TdApi.ReplyMarkupInlineKeyboard) m.replyMarkup).rows) for (TdApi.InlineKeyboardButton b : row) {
          if (b.type instanceof TdApi.InlineKeyboardButtonTypeCallback) {
            String[] d = CardMarkup.parseData(((TdApi.InlineKeyboardButtonTypeCallback) b.type).data);
            if (d != null && d[0].equals(cardId)) return m;
          }
        }
      }
    }
    fail("no message with card " + cardId);
    return null;
  }

  @Test
  public void checklistAnswerFreezesTheCardAndAddsTheOwnersBubble () throws Exception {
    Client client = signedIn();
    long chatId = chat(DemoCards.TRIAGE);
    TdApi.Message bot = withCard(history(client, chatId), "c_triage");
    Card card = CardMarkup.card(bot.replyMarkup);
    assertEquals(40, card.items.size());
    CardDraft draft = new CardDraft(card);
    assertEquals("Archive 31", draft.submitText(false));
    draft.setAll(false);
    draft.toggle("m1");
    draft.toggle("m2");
    TdApi.Object r = call(client, new SusFunctions.AnswerCard(chatId, bot.id, card.id, draft.answerBody(Card.ACTION_SUBMIT).toString()));
    assertTrue(String.valueOf(r), r instanceof TdApi.Ok);
    // The bot's message is edited with the frozen card (Telegram X rebuilds its markup), the answer is a new owner bubble.
    TdApi.UpdateMessageEdited edited = await(TdApi.UpdateMessageEdited.class, u -> u.messageId == bot.id && CardMarkup.isCard(u.replyMarkup));
    Card frozen = CardMarkup.card(edited.replyMarkup);
    assertTrue(frozen.answered());
    assertEquals("✓ Archive 2 of 40", frozen.answer.summary);
    TdApi.UpdateNewMessage mine = await(TdApi.UpdateNewMessage.class, u -> u.message.chatId == chatId && u.message.isOutgoing);
    assertEquals("✓ Archive 2 of 40", ((TdApi.MessageText) mine.message.content).text.text);
    // A second, different answer: 409, the card stays as answered first.
    CardDraft other = new CardDraft(card);
    TdApi.Object again = call(client, new SusFunctions.AnswerCard(chatId, bot.id, card.id, other.answerBody(Card.ACTION_SUBMIT).toString()));
    assertEquals(409, ((TdApi.Error) again).code);
    // The same answer again (a retry after a lost response): the same result, no second bubble.
    int before = count(chatId);
    TdApi.Object same = call(client, new SusFunctions.AnswerCard(chatId, bot.id, card.id, draft.answerBody(Card.ACTION_SUBMIT).toString()));
    assertTrue(same instanceof TdApi.Ok);
    Thread.sleep(400);
    assertEquals(before, count(chatId));
  }

  private int count (long chatId) {
    int n = 0;
    for (TdApi.Object o : seen) if (o instanceof TdApi.UpdateNewMessage && ((TdApi.UpdateNewMessage) o).message.chatId == chatId && ((TdApi.UpdateNewMessage) o).message.isOutgoing) n++;
    for (TdApi.Object o : updates) if (o instanceof TdApi.UpdateNewMessage && ((TdApi.UpdateNewMessage) o).message.chatId == chatId && ((TdApi.UpdateNewMessage) o).message.isOutgoing) n++;
    return n;
  }

  @Test
  public void keyboardTapAnswersWithTheOption () throws Exception {
    Client client = signedIn();
    long chatId = chat(DemoCards.FOLLOW_UP);
    TdApi.Message bot = withCard(history(client, chatId), "c_file_again");
    TdApi.ReplyMarkupInlineKeyboard k = (TdApi.ReplyMarkupInlineKeyboard) bot.replyMarkup;
    byte[] no = ((TdApi.InlineKeyboardButtonTypeCallback) k.rows[0][1].type).data;
    TdApi.Object r = call(client, new TdApi.GetCallbackQueryAnswer(chatId, bot.id, new TdApi.CallbackQueryPayloadData(no)));
    assertTrue(String.valueOf(r), r instanceof TdApi.CallbackQueryAnswer);
    assertEquals("", ((TdApi.CallbackQueryAnswer) r).text);
    TdApi.UpdateMessageEdited edited = await(TdApi.UpdateMessageEdited.class, u -> u.messageId == bot.id && u.replyMarkup != null);
    TdApi.InlineKeyboardButton[] row = ((TdApi.ReplyMarkupInlineKeyboard) edited.replyMarkup).rows[0];
    assertEquals("Yes", row[0].text);
    assertEquals("✓ No", row[1].text);
    assertTrue(CardMarkup.isFrozenOther(row[0]));
    TdApi.UpdateNewMessage mine = await(TdApi.UpdateNewMessage.class, u -> u.message.chatId == chatId && u.message.isOutgoing);
    assertEquals("No", ((TdApi.MessageText) mine.message.content).text.text);
    // Any tap now only says it is answered.
    byte[] yes = ((TdApi.InlineKeyboardButtonTypeCallback) row[0].type).data;
    TdApi.Object late = call(client, new TdApi.GetCallbackQueryAnswer(chatId, bot.id, new TdApi.CallbackQueryPayloadData(yes)));
    assertEquals("Already answered", ((TdApi.CallbackQueryAnswer) late).text);
  }

  @Test
  public void answeredElsewhereShowsTheFirstAnswerFrozen () throws Exception {
    Client client = signedIn();
    long chatId = chat(DemoCards.CLEANUP);
    TdApi.Message bot = withCard(history(client, chatId), "c_cleanup");
    // Another device (or Telegram) cancels first; this engine hears nothing of it.
    BlockingQueue<String> other = new ArrayBlockingQueue<>(1);
    FakeBackend.resumed().request("POST", "/api/v1/chats/" + chatId + "/cards/c_cleanup/answer", "{\"clientId\":\"phone-2\",\"action\":\"cancel\"}",
      (r, e) -> other.add(e == null ? r : "error " + e.code));
    assertTrue(other.poll(5, TimeUnit.SECONDS).contains("\"answered\""));
    TdApi.Object r = call(client, new SusFunctions.AnswerCard(chatId, bot.id, "c_cleanup", "{\"action\":\"submit\"}"));
    assertEquals(409, ((TdApi.Error) r).code);
    TdApi.UpdateMessageEdited edited = await(TdApi.UpdateMessageEdited.class, u -> u.messageId == bot.id && CardMarkup.isCard(u.replyMarkup));
    Card frozen = CardMarkup.card(edited.replyMarkup);
    assertTrue(frozen.answered());
    assertEquals(Card.ACTION_CANCEL, frozen.answer.action);
  }

  @Test
  public void invalidAnswerIsRefusedAndNothingChanges () throws Exception {
    Client client = signedIn();
    long chatId = chat(DemoCards.DINNER);
    TdApi.Message bot = withCard(history(client, chatId), "c_dinner");
    JSONObject body = new JSONObject("{\"action\":\"submit\",\"values\":{\"name\":\"\"}}");
    TdApi.Object r = call(client, new SusFunctions.AnswerCard(chatId, bot.id, "c_dinner", body.toString()));
    assertEquals(400, ((TdApi.Error) r).code);
    TdApi.Object missing = call(client, new SusFunctions.AnswerCard(chatId, bot.id, "nope", "{\"action\":\"submit\"}"));
    assertEquals(404, ((TdApi.Error) missing).code);
    TdApi.Object cancel = call(client, new SusFunctions.AnswerCard(chatId, bot.id, "c_dinner", "{\"action\":\"cancel\"}"));
    assertTrue(cancel instanceof TdApi.Ok);
    TdApi.UpdateNewMessage mine = await(TdApi.UpdateNewMessage.class, u -> u.message.chatId == chatId && u.message.isOutgoing);
    assertEquals("✕ Cancel", ((TdApi.MessageText) mine.message.content).text.text);
  }

  @Test
  public void answeredCardsComeFrozenFromHistory () throws Exception {
    Client client = signedIn();
    long chatId = chat(DemoCards.ANSWERED);
    TdApi.Messages h = history(client, chatId);
    Card c = CardMarkup.card(withCard(h, "c_triage_done").replyMarkup);
    assertTrue(c.answered());
    assertEquals(12, c.answer.selected.size());
    TdApi.ReplyMarkupInlineKeyboard k = (TdApi.ReplyMarkupInlineKeyboard) withCard(h, "c_promos").replyMarkup;
    assertEquals("✓ Yes", k.rows[0][0].text);
  }
}
