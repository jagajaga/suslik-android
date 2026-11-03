package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The card model (Card, CardDraft) and its TdApi form (CardMarkup), docs/API.md "Interactive cards". */
public class CardTest {
  private static Card card (String json) {
    Card c = Card.parse(json);
    assertNotNull(c);
    return c;
  }

  private static final String CHECKLIST = "{\"id\":\"c1\",\"kind\":\"checklist\",\"title\":\"Archive these emails?\",\"submit\":\"Archive\","
    + "\"minSelect\":1,\"maxSelect\":2,\"state\":\"open\",\"items\":[{\"id\":\"m1\",\"label\":\"A\",\"checked\":true},"
    + "{\"id\":\"m2\",\"label\":\"B\",\"detail\":\"b\\nb2\",\"meta\":\"Sun\",\"checked\":false},{\"id\":\"m3\",\"label\":\"C\",\"checked\":true}]}";

  @Test
  public void parsesEveryKindAndRejectsUnknown () {
    Card c = card(CHECKLIST);
    assertEquals(Card.CHECKLIST, c.kind);
    assertEquals(3, c.items.size());
    assertEquals("Sun", c.items.get(1).meta);
    assertEquals(1, c.minCount());
    assertEquals(2, c.maxCount());
    assertFalse(c.answered());
    assertNull(Card.parse("{\"id\":\"x\",\"kind\":\"poll\"}"));
    assertNull(Card.parse("{\"kind\":\"buttons\"}"));
    assertNull(Card.parse("not json"));
    Card form = card("{\"id\":\"f\",\"kind\":\"form\",\"fields\":[{\"id\":\"n\",\"type\":\"number\",\"label\":\"Guests\",\"value\":4,\"min\":1,\"max\":12},"
      + "{\"id\":\"t\",\"type\":\"toggle\",\"label\":\"Terrace\",\"value\":true},{\"id\":\"s\",\"type\":\"text\",\"label\":\"Name\",\"required\":true}]}");
    assertEquals(4.0, (Double) form.fields.get(0).value, 0);
    assertEquals(Boolean.TRUE, form.fields.get(1).value);
    assertEquals("Send", form.submitLabel(false));
    assertFalse(form.hasCancel());
    assertTrue(card("{\"id\":\"k\",\"kind\":\"confirm\",\"title\":\"Delete?\",\"submit\":\"Delete 214\",\"danger\":true}").hasCancel());
  }

  @Test
  public void checklistSelectionCountsAndBounds () {
    CardDraft d = new CardDraft(card(CHECKLIST));
    assertEquals(2, d.count());
    assertEquals("Archive 2", d.submitText(false));
    assertEquals("2 of 3 selected", d.countText(false));
    assertTrue(d.canSubmit());
    assertTrue(d.toggle("m2"));
    assertEquals("Archive 3", d.submitText(false));
    assertEquals("Tick at most 2", d.problem(false));
    assertFalse(d.canSubmit());
    d.setAll(false);
    assertEquals("Tick at least 1", d.problem(false));
    assertFalse(d.toggle("nope"));
    d.setAll(true);
    d.toggle("m1");
    assertEquals("✓ Archive 2 of 3", d.summary(Card.ACTION_SUBMIT, false));
    JSONObject body = d.answerBody(Card.ACTION_SUBMIT);
    assertEquals("submit", body.optString("action"));
    assertEquals("[\"m2\",\"m3\"]", body.optJSONArray("selected").toString()); // the card's order
  }

  @Test
  public void choiceNeedsAPick () {
    CardDraft d = new CardDraft(card("{\"id\":\"ch\",\"kind\":\"choice\",\"options\":[{\"id\":\"v7\",\"label\":\"Option 1\"},{\"id\":\"v6\",\"label\":\"v6\"}]}"));
    assertFalse(d.canSubmit());
    assertFalse(d.pick("v8"));
    assertTrue(d.pick("v7"));
    assertTrue(d.canSubmit());
    assertEquals("Choose", d.submitText(false));
    assertEquals("Option 1", d.summary(Card.ACTION_SUBMIT, false));
    JSONObject body = d.answerBody(Card.ACTION_SUBMIT);
    assertEquals("v7", body.optString("option"));
  }

  @Test
  public void formValuesValidationAndSteps () {
    Card c = card("{\"id\":\"f\",\"kind\":\"form\",\"submit\":\"Book\",\"cancel\":\"Not now\",\"fields\":["
      + "{\"id\":\"name\",\"type\":\"text\",\"label\":\"Name\",\"required\":true},"
      + "{\"id\":\"guests\",\"type\":\"number\",\"label\":\"Guests\",\"value\":11,\"min\":1,\"max\":12},"
      + "{\"id\":\"when\",\"type\":\"datetime\",\"label\":\"When\",\"value\":\"2026-11-05T20:30\"},"
      + "{\"id\":\"terrace\",\"type\":\"toggle\",\"label\":\"Terrace\"}]}");
    CardDraft d = new CardDraft(c);
    assertEquals("Fill in: Name", d.problem(false));
    assertEquals(Boolean.FALSE, d.value("terrace")); // a toggle without a value is off, and is sent
    assertTrue(d.set("name", "Adrian"));
    assertNull(d.problem(false));
    assertTrue(d.step("guests", 1));
    assertEquals(12.0, (Double) d.value("guests"), 0);
    assertFalse(d.canStep("guests", 1));
    assertFalse(d.step("guests", 1));
    assertTrue(d.set("guests", 40)); // typed: clamped to max
    assertEquals(12.0, (Double) d.value("guests"), 0);
    assertTrue(d.set("name", ""));
    assertNull(d.value("name"));
    d.set("name", "A");
    JSONObject v = d.answerBody(Card.ACTION_SUBMIT).optJSONObject("values");
    assertEquals(12L, v.opt("guests")); // a whole number goes as an integer
    assertEquals("2026-11-05T20:30", v.opt("when"));
    assertEquals(false, v.opt("terrace"));
    assertEquals("✓ Book", d.summary(Card.ACTION_SUBMIT, false));
    assertEquals("✕ Not now", d.summary(Card.ACTION_CANCEL, false));
    assertEquals("{\"action\":\"cancel\"}", d.answerBody(Card.ACTION_CANCEL).toString());
    assertTrue(c.hasCancel());
  }

  @Test
  public void datesShownInWords () {
    assertEquals("20:30", CardDraft.when(Card.TIME, "20:30", Locale.US));
    int year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR);
    assertTrue(CardDraft.when(Card.DATE, year + "-11-05", Locale.US).matches("[A-Z][a-z]{2} 5")); // "Thu 5" this year
    assertTrue(CardDraft.when(Card.DATE, (year + 1) + "-11-05", Locale.US).endsWith("Nov " + (year + 1)));
    assertTrue(CardDraft.when(Card.DATETIME, "2026-11-05T20:30", Locale.US).endsWith(" · 20:30"));
    assertEquals("soon", CardDraft.when(Card.DATE, "soon", Locale.US));
    assertArrayEquals(new int[] {2026, 11, 5, 20, 30}, CardDraft.parseWhen("2026-11-05T20:30"));
    assertEquals("2026-11-05T09:05", CardDraft.format(Card.DATETIME, 2026, 11, 5, 9, 5));
    assertEquals("09:05", CardDraft.format(Card.TIME, 2026, 11, 5, 9, 5));
  }

  @Test
  public void answeredCardIsFrozenWithItsAnswer () {
    Card c = card("{\"id\":\"c1\",\"kind\":\"checklist\",\"submit\":\"Archive\",\"state\":\"answered\",\"items\":[{\"id\":\"m1\",\"label\":\"A\",\"checked\":true},"
      + "{\"id\":\"m2\",\"label\":\"B\",\"checked\":true}],\"answer\":{\"action\":\"submit\",\"selected\":[\"m2\"],\"summary\":\"✓ Archive 1 of 2\",\"at\":5,\"via\":\"telegram\"}}");
    CardDraft d = new CardDraft(c);
    assertTrue(d.frozen());
    assertFalse(d.isChecked("m1")); // the answer, not the bot's suggestion
    assertTrue(d.isChecked("m2"));
    assertFalse(d.toggle("m1"));
    assertFalse(d.setAll(true));
    assertFalse(d.canSubmit());
    assertEquals("telegram", c.answer.via);
  }

  @Test
  public void draftsLiveUntilTheCardIsAnswered () {
    CardDraft.forgetAll();
    Card open = card(CHECKLIST);
    CardDraft d = CardDraft.of(open);
    d.toggle("m1");
    assertTrue(CardDraft.of(card(CHECKLIST)) == d); // same card again (a rebuilt message): same picks
    Card answered = card(CHECKLIST.replace("\"state\":\"open\"", "\"state\":\"answered\",\"answer\":{\"action\":\"submit\",\"selected\":[\"m3\"],\"summary\":\"x\"}"));
    CardDraft frozen = CardDraft.of(answered);
    assertTrue(frozen != d);
    assertTrue(frozen.isChecked("m3"));
    assertFalse(frozen.isChecked("m1"));
  }

  @Test
  public void clientIdIsStablePerAnswer () throws Exception {
    JSONObject a = new JSONObject("{\"action\":\"submit\",\"selected\":[\"m1\"]}");
    JSONObject b = new JSONObject("{\"action\":\"submit\",\"selected\":[\"m2\"]}");
    assertEquals(CardDraft.clientId("c1", a), CardDraft.clientId("c1", new JSONObject(a.toString())));
    assertFalse(CardDraft.clientId("c1", a).equals(CardDraft.clientId("c1", b)));
    assertFalse(CardDraft.clientId("c1", a).equals(CardDraft.clientId("c2", a)));
  }

  // ------------------------------------------------------------------ CardMarkup

  @Test
  public void buttonsBecomeTelegramXKeyboardRows () {
    Card c = card("{\"id\":\"s\",\"kind\":\"buttons\",\"options\":[{\"id\":\"a\",\"label\":\"Tue 10:00\"},{\"id\":\"b\",\"label\":\"Tue 15:30\"},"
      + "{\"id\":\"c\",\"label\":\"Wed 11:00\"},{\"id\":\"d\",\"label\":\"Suggest other times\"},{\"id\":\"e\",\"label\":\"Open\",\"url\":\"https://x.example\"}]}");
    TdApi.ReplyMarkupInlineKeyboard k = (TdApi.ReplyMarkupInlineKeyboard) CardMarkup.markup(c);
    assertEquals(3, k.rows.length);
    assertEquals(3, k.rows[0].length);
    assertEquals(1, k.rows[1].length);
    assertEquals("Suggest other times", k.rows[1][0].text);
    assertTrue(k.rows[2][0].type instanceof TdApi.InlineKeyboardButtonTypeUrl);
    byte[] data = ((TdApi.InlineKeyboardButtonTypeCallback) k.rows[0][1].type).data;
    assertEquals("sk:s:o:b", new String(data, StandardCharsets.UTF_8));
    assertArrayEquals(new String[] {"s", "o", "b"}, CardMarkup.parseData(data));
    assertFalse(CardMarkup.isCard(k));
    // Yes / No: one row of two.
    k = (TdApi.ReplyMarkupInlineKeyboard) CardMarkup.markup(card("{\"id\":\"y\",\"kind\":\"buttons\",\"options\":[{\"id\":\"yes\",\"label\":\"Yes\"},{\"id\":\"no\",\"label\":\"No\"}]}"));
    assertEquals(1, k.rows.length);
    assertEquals(2, k.rows[0].length);
  }

  @Test
  public void answeredButtonsMarkTheChoiceAndDimTheRest () {
    Card c = card("{\"id\":\"y:1\",\"kind\":\"buttons\",\"state\":\"answered\",\"options\":[{\"id\":\"yes\",\"label\":\"Yes\"},{\"id\":\"no\",\"label\":\"Not now\"}],"
      + "\"answer\":{\"action\":\"option\",\"option\":\"yes\",\"summary\":\"Yes\"}}");
    TdApi.ReplyMarkupInlineKeyboard k = (TdApi.ReplyMarkupInlineKeyboard) CardMarkup.markup(c);
    assertEquals("✓ Yes", k.rows[0][0].text);
    assertTrue(k.rows[0][0].style instanceof TdApi.ButtonStylePrimary);
    assertFalse(CardMarkup.isFrozenOther(k.rows[0][0]));
    assertEquals("Not now", k.rows[0][1].text);
    assertTrue(CardMarkup.isFrozenOther(k.rows[0][1]));
    // card ids may contain ':'
    assertArrayEquals(new String[] {"y:1", "x", "no"}, CardMarkup.parseData(((TdApi.InlineKeyboardButtonTypeCallback) k.rows[0][1].type).data));
    assertNull(CardMarkup.parseData("other".getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  public void otherKindsTravelAsAMarkerWithTheCard () {
    Card c = card(CHECKLIST);
    TdApi.ReplyMarkup m = CardMarkup.markup(c);
    assertTrue(CardMarkup.isCard(m));
    Card back = CardMarkup.card(m);
    assertNotNull(back);
    assertEquals(c.json, back.json);
    assertEquals(Arrays.asList("m1", "m2", "m3"), Arrays.asList(back.items.get(0).id, back.items.get(1).id, back.items.get(2).id));
    assertNull(CardMarkup.card(null));
  }

  @Test
  public void gatewayMessageCarriesItsCard () throws Exception {
    SusModel.MessageInfo m = GatewayBackend.parseMessage(new JSONObject("{\"id\":3,\"chatId\":7,\"role\":\"assistant\",\"text\":\"Pick\",\"date\":1,\"card\":" + CHECKLIST + "}"));
    assertNotNull(m.card);
    assertEquals("c1", m.card.id);
    TdApi.Message td = TdFactory.message(m);
    assertTrue(CardMarkup.isCard(td.replyMarkup));
    SusModel.MessageInfo plain = GatewayBackend.parseMessage(new JSONObject("{\"id\":4,\"chatId\":7,\"role\":\"assistant\",\"text\":\"x\",\"date\":1}"));
    assertNull(plain.card);
    assertNull(TdFactory.message(plain).replyMarkup);
    // a changed card is a changed message (answered elsewhere)
    SusModel.MessageInfo answered = m.copy();
    answered.card = Card.parse(CHECKLIST.replace("\"state\":\"open\"", "\"state\":\"answered\""));
    assertFalse(CatchUp.sameBody(m, answered));
    assertTrue(CatchUp.sameBody(m, m.copy()));
  }
}
