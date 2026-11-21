package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * A card's title and text are shown with its message for every kind (CardText), and a draft reply's Edit / Send
 * (Card.draftSend, CardMarkup, the demo server). Once a draft reply's card showed Send / Edit / Skip and no draft.
 */
public class CardTextTest {
  /** The demo draft chat's message 4 and its card, as the gateway holds them (DemoCards). */
  static final String REPLY = DemoCards.DRAFT_REPLY;
  static final String DRAFT_CARD = DemoCards.DRAFT_CARD;
  /** Message 2's card: a title and no text. */
  static final String QUESTION_CARD = DemoCards.DRAFT_QUESTION_CARD;

  private static Card card (String json) {
    Card c = Card.parse(json);
    assertNotNull(json, c);
    return c;
  }

  private static TdApi.FormattedText shown (String markdown, Card card) {
    return CardText.append(Markdown.parse(markdown), markdown, card);
  }

  private static TdApi.TextEntity entity (TdApi.FormattedText t, Class<?> type, int start) {
    for (TdApi.TextEntity e : t.entities) if (type.isInstance(e.type) && e.offset == start) return e;
    return null;
  }

  @Test
  public void theDraftToTimIsShownWholeUnderTheReply () {
    Card c = card(DRAFT_CARD);
    TdApi.FormattedText reply = Markdown.parse(REPLY);
    TdApi.FormattedText t = shown(REPLY, c);
    assertTrue("the reply comes first, unchanged", t.text.startsWith(reply.text));
    int title = t.text.indexOf("Reply to Tim Orlov?", reply.text.length());
    assertTrue("the title after the reply: " + t.text, title > reply.text.length());
    TdApi.TextEntity bold = entity(t, TdApi.TextEntityTypeBold.class, title);
    assertNotNull("the title is bold", bold);
    assertEquals("Reply to Tim Orlov?".length(), bold.length);
    int draft = t.text.indexOf("Тима, привет!");
    assertTrue("the draft under the title", draft > title);
    TdApi.TextEntity quote = entity(t, TdApi.TextEntityTypeBlockQuote.class, draft);
    assertNotNull("the draft is one quote", quote);
    assertEquals("the quote runs to the end, both paragraphs", t.text.length(), quote.offset + quote.length);
    assertTrue(t.text.endsWith("даже если это не твоя история :)"));
    assertTrue("paragraphs kept", t.text.contains("Первые семена для грядок тоже есть.\n\nЯ в городе до понедельника"));
    assertEquals("one empty line between the reply and the title", "\n\n", t.text.substring(title - 2, title));
    for (TdApi.TextEntity e : reply.entities) {
      boolean kept = false;
      for (TdApi.TextEntity f : t.entities) kept |= f.offset == e.offset && f.length == e.length && f.type.getClass() == e.type.getClass();
      assertTrue("the reply's own formatting stays", kept);
    }
  }

  @Test
  public void theBotMessageTheChatShowsCarriesTheCardsText () {
    SusModel.MessageInfo bot = new SusModel.MessageInfo(4, 356, true, REPLY, 1795221578L);
    bot.card = card(DRAFT_CARD);
    String shown = ((TdApi.MessageText) TdFactory.message(bot).content).text.text;
    assertTrue(shown, shown.contains("Reply to Tim Orlov?\nТима, привет!"));
    SusModel.MessageInfo mine = new SusModel.MessageInfo(3, 356, false, "Посмотри мои переписки с ними", 1795221543L);
    assertEquals("Посмотри мои переписки с ними", ((TdApi.MessageText) TdFactory.message(mine).content).text.text);
  }

  @Test
  public void theEarlierQuestionCardShowsItsTitle () {
    String reply = "Данные о грядках и соседях — из профиля. Под сообщением карточка: могу набросать текст для Лены.";
    TdApi.FormattedText t = shown(reply, card(QUESTION_CARD));
    assertTrue(t.text, t.text.endsWith("\n\nНабросать Лене сообщение с предложением встречи?"));
  }

  /** Every kind the gateway (and the bot's suslik-cards plugin) sends: its text ends the message, with its Markdown. */
  @Test
  public void everyKindShowsItsTitleAndText () {
    String[] kinds = {Card.BUTTONS, Card.CHOICE, Card.CHECKLIST, Card.FORM, Card.CONFIRM};
    String extra = "\"options\":[{\"id\":\"a\",\"label\":\"A\"},{\"id\":\"b\",\"label\":\"B\"}],\"items\":[{\"id\":\"i\",\"label\":\"I\"}],"
      + "\"fields\":[{\"id\":\"f\",\"type\":\"text\",\"label\":\"F\"}],\"submit\":\"Go\"";
    for (String kind : kinds) {
      Card c = card("{\"id\":\"c_" + kind + "\",\"kind\":\"" + kind + "\",\"title\":\"Title of " + kind + "\","
        + "\"text\":\"**Moves** 214 emails to Trash.\\n\\nYou can restore them for `30` days.\"," + extra + "}");
      TdApi.FormattedText t = shown("Here it is.", c);
      String what = kind + ": " + t.text;
      assertTrue(what, t.text.startsWith("Here it is.\n\n"));
      int text = t.text.indexOf("Moves 214 emails to Trash.\n\nYou can restore them for 30 days.");
      assertTrue("the text, both paragraphs, markdown rendered: " + what, text > 0);
      assertNotNull("bold kept: " + what, entity(t, TdApi.TextEntityTypeBold.class, text));
      assertNotNull("code kept: " + what, entity(t, TdApi.TextEntityTypeCode.class, t.text.indexOf("30 days")));
      assertNotNull("quoted: " + what, entity(t, TdApi.TextEntityTypeBlockQuote.class, text));
      // The title: on the card for the kinds drawn as one (SusCardBlock's header), in the message for buttons.
      assertEquals(what, CardText.titleInMessage(c), t.text.contains("Title of " + kind));
      assertEquals(what, Card.BUTTONS.equals(kind), CardText.titleInMessage(c));
      assertTrue("above the buttons: the text ends the message", t.text.endsWith("30 days."));
    }
  }

  @Test
  public void aCardThatCameAloneIsNotTitledTwiceAndNothingIsAddedWithoutTitleOrText () {
    Card c = card("{\"id\":\"c1\",\"kind\":\"buttons\",\"title\":\"Send the deck?\",\"options\":[{\"id\":\"y\",\"label\":\"Yes\"}]}");
    assertEquals("Send the deck?", shown("Send the deck?", c).text);
    Card empty = card("{\"id\":\"c2\",\"kind\":\"checklist\",\"title\":\"Archive?\",\"items\":[{\"id\":\"i\",\"label\":\"I\"}]}");
    TdApi.FormattedText m = Markdown.parse("Done.");
    assertTrue("nothing to add: the same text", CardText.append(m, "Done.", empty) == m);
    assertEquals("a card under an empty reply", "Send the deck?", CardText.append(new TdApi.FormattedText(" ", new TdApi.TextEntity[0]), "", c).text);
  }

  @Test
  public void aChoiceUnderItsOwnTitleIsNotTitledAgain () {
    Card c = card("{\"id\":\"c_file\",\"kind\":\"choice\",\"title\":\"Which file?\",\"text\":\"Both are PDFs.\",\"options\":[{\"id\":\"a\",\"label\":\"A\"},{\"id\":\"b\",\"label\":\"B\"}]}");
    assertTrue(CardText.repeatsTitle(c, "Which file?"));
    assertTrue("the reply, then the card's text", CardText.repeatsTitle(c, shown("Which file?", c).text));
    assertFalse(CardText.repeatsTitle(c, "Blake’s calendar has three free slots. Which file?"));
    assertFalse(CardText.repeatsTitle(c, "Which file?s"));
    assertFalse(CardText.repeatsTitle(c, null));
  }

  @Test
  public void answeredWithAnEditedDraftShowsWhatWasSent () throws Exception {
    JSONObject j = new JSONObject(DRAFT_CARD);
    j.put("state", "answered");
    j.put("answer", new JSONObject().put("action", "option").put("option", "send:d_0123456789").put("text", "Тима, привет! Найдёшь 30 минут?")
      .put("summary", "Send · изменено").put("via", "app"));
    Card c = card(j.toString());
    assertEquals("Тима, привет! Найдёшь 30 минут?", c.shownText());
    TdApi.FormattedText t = shown(REPLY, c);
    assertTrue(t.text.endsWith("Тима, привет! Найдёшь 30 минут?"));
    assertFalse(t.text.contains("председатель уже подписал план"));
    assertEquals(card(DRAFT_CARD).text, card(DRAFT_CARD).shownText());
  }

  @Test
  public void theDraftsEditOpensTheEditorAndSendTakesTheEditedText () throws Exception {
    Card c = card(DRAFT_CARD);
    assertEquals("send:d_0123456789", c.draftSend().id);
    assertTrue(c.editsDraft("edit:d_0123456789"));
    assertFalse(c.editsDraft("send:d_0123456789"));
    assertFalse(c.editsDraft("skip:d_0123456789"));
    JSONObject edited = c.draftAnswer("  Тима, привет! Найдёшь 30 минут?\n");
    assertEquals("option", edited.getString("action"));
    assertEquals("send:d_0123456789", edited.getString("option"));
    assertEquals("Тима, привет! Найдёшь 30 минут?", edited.getString("text"));
    assertEquals(3, edited.length());
    assertFalse("unchanged: a plain Send", c.draftAnswer(c.text + "\n").has("text"));
    assertNull("empty", c.draftAnswer("   "));
    assertNull("longer than a Telegram message", c.draftAnswer(new String(new char[Card.EDITED_MAX + 1]).replace('\0', 'x')));
    assertNotNull(c.draftAnswer(new String(new char[Card.EDITED_MAX]).replace('\0', 'x')));
    // Not drafts: no text, no Edit, answered.
    assertNull(card(QUESTION_CARD).draftSend());
    assertNull(card(DRAFT_CARD.replace("edit:d_0123456789", "change:d_0123456789")).draftSend());
    JSONObject done = new JSONObject(DRAFT_CARD).put("state", "answered");
    assertNull(card(done.toString()).draftSend());
    assertFalse(card(done.toString()).editsDraft("edit:d_0123456789"));

    // The keyboard: Edit is marked for the app ("e"), Send and Skip answer ("o").
    TdApi.InlineKeyboardButton[][] rows = ((TdApi.ReplyMarkupInlineKeyboard) CardMarkup.markup(c)).rows;
    List<String[]> taps = new ArrayList<>();
    for (TdApi.InlineKeyboardButton[] row : rows) for (TdApi.InlineKeyboardButton b : row) taps.add(CardMarkup.parseData(((TdApi.InlineKeyboardButtonTypeCallback) b.type).data));
    assertEquals(3, taps.size());
    assertEquals("c_abcdef012345|o|send:d_0123456789", String.join("|", taps.get(0)));
    assertEquals("c_abcdef012345|e|edit:d_0123456789", String.join("|", taps.get(1)));
    assertEquals("c_abcdef012345|o|skip:d_0123456789", String.join("|", taps.get(2)));
    TdApi.InlineKeyboardButton[][] plain = ((TdApi.ReplyMarkupInlineKeyboard) CardMarkup.markup(card(QUESTION_CARD))).rows;
    assertEquals("o", CardMarkup.parseData(((TdApi.InlineKeyboardButtonTypeCallback) plain[0][0].type).data)[1]);
  }

  @Test
  public void theDemoServerKeepsTheEditedTextLikeTheGateway () throws Exception {
    FakeBackend fb = new FakeBackend();
    SusModel.ChatInfo chat = null;
    for (SusModel.ChatInfo x : fb.chatsForDemo()) if (DemoCards.DRAFT.equals(x.title)) chat = x;
    assertNotNull("the demo has chat 356", chat);
    List<SusModel.MessageInfo> list = fb.messagesOf(chat.id);
    assertEquals("c_0123456789ab", list.get(1).card.id);
    assertEquals("c_abcdef012345", list.get(3).card.id);
    JSONObject body = list.get(3).card.draftAnswer("Тима, привет! Найдёшь 30 минут?").put("clientId", "e1");
    DemoCards.Result r = DemoCards.answer(new HashMap<>(), chat, list, "c_abcdef012345", body.toString());
    assertEquals(r.body, 200, r.status);
    assertEquals("Send · edited", r.ownerMessage.text);
    assertEquals("Тима, привет! Найдёшь 30 минут?", r.botMessage.card.answer.text);
    assertEquals("Тима, привет! Найдёшь 30 минут?", r.botMessage.card.shownText());
  }

  @Test
  public void copyingTheShownTextPastTheReplyCopiesWhatIsShown () {
    String source = "```\n" + new String(new char[400]).replace('\0', 'x') + "\n```";
    Card c = card(DRAFT_CARD);
    String shown = shown(source, c).text;
    String reply = Markdown.parse(source).text;
    assertTrue("the code line is cut on screen", reply.contains("…"));
    assertEquals("the whole code line, then the draft as shown", Markdown.copyText(source, reply, 0, reply.length()) + shown.substring(reply.length()),
      Markdown.copyText(source, shown, 0, shown.length()));
    assertTrue(Markdown.copyText(source, shown, 0, shown.length()).contains(new String(new char[400]).replace('\0', 'x')));
  }
}
