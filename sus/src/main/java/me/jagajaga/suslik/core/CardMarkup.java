/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * A card as the reply markup of its message, so it travels with the message through Telegram X (history,
 * updateNewMessage, updateMessageEdited when it gets answered) and Telegram X rebuilds it when it changes.
 *
 * <ul>
 * <li>{@code buttons}: Telegram X's own inline keyboard. Each option is a callback button with data
 * {@code sk:<cardId>:o:<optionId>} (the engine answers it in GetCallbackQueryAnswer), a link option a URL button. When
 * answered, the chosen one reads "✓ Yes" in the primary style and every button's data is {@code sk:<cardId>:x:<id>}:
 * a tap only says "Already answered"; Telegram X dims those that are not the chosen one. A draft card's Edit has
 * {@code sk:<cardId>:e:<optionId>}: the app opens the draft for editing instead of answering (SusCardEdit). A card the
 * gateway closed (done or replaced, no option chosen) is no keyboard: it goes to the glass card below, which shows it
 * as any answered card, its title and the inert line "✓ Sent · 11:52" / "✕ Replaced by a newer card · 11:52".</li>
 * <li>Other kinds: one callback button whose data is {@link #MARKER} + the card JSON. Telegram X's message draws the
 * glass card for it (SusCardBlock) instead of a keyboard.</li>
 * </ul>
 */
public final class CardMarkup {
  private CardMarkup () { }

  public static final String MARKER = "suscard\u0000";
  static final String PREFIX = "sk:";

  public static TdApi.ReplyMarkup markup (Card card) {
    if (card == null) return null;
    if (!Card.BUTTONS.equals(card.kind)) return cardMarkup(card);
    boolean answered = card.answered();
    String chosen = answered && card.answer != null ? card.answer.option : "";
    // Closed by the gateway (done another way, or replaced by a newer card): no option was chosen. Not a keyboard, whose
    // buttons look pressable whatever they say: the glass card draws it as every answered card, its title and one inert
    // line, "✓ Sent · 11:52" or "✕ Replaced by a newer card · 11:52" (SusCardBlock's ResultRow), as the Mac does.
    if (closed(card)) return cardMarkup(card);
    List<TdApi.InlineKeyboardButton> buttons = new ArrayList<>();
    for (Card.Option o : card.options) {
      TdApi.InlineKeyboardButtonType type;
      if (!o.url.isEmpty()) {
        type = new TdApi.InlineKeyboardButtonTypeUrl(o.url);
      } else {
        type = new TdApi.InlineKeyboardButtonTypeCallback(data(card.id, answered ? "x" : card.editsDraft(o.id) ? "e" : "o", o.id));
      }
      boolean isChosen = answered && o.id.equals(chosen);
      String label = isChosen ? "✓ " + o.label : o.label;
      TdApi.ButtonStyle style = isChosen || (!answered && Card.STYLE_PRIMARY.equals(o.style)) ? new TdApi.ButtonStylePrimary()
        : !answered && Card.STYLE_DANGER.equals(o.style) ? new TdApi.ButtonStyleDanger() : new TdApi.ButtonStyleDefault();
      buttons.add(new TdApi.InlineKeyboardButton(label, 0, style, type));
    }
    return new TdApi.ReplyMarkupInlineKeyboard(rows(buttons), false);
  }

  /** The marker markup: SusCardBlock draws the card itself instead of a keyboard. */
  private static TdApi.ReplyMarkup cardMarkup (Card card) {
    TdApi.InlineKeyboardButton b = new TdApi.InlineKeyboardButton(card.title, 0, new TdApi.ButtonStyleDefault(),
      new TdApi.InlineKeyboardButtonTypeCallback((MARKER + card.json).getBytes(StandardCharsets.UTF_8)));
    return new TdApi.ReplyMarkupInlineKeyboard(new TdApi.InlineKeyboardButton[][] {{b}}, false);
  }

  /** A buttons card the gateway closed: frozen with an answer that chose no option (state done or replaced). */
  public static boolean closed (Card card) {
    return Card.BUTTONS.equals(card.kind) && card.answered() && card.answer != null && card.option(card.answer.option) == null;
  }

  /**
   * Buttons in rows as in the mockup (design/mockups/interactive/03): short labels three to a row, medium ones two,
   * a long one alone; a row never mixes a long label with others.
   */
  static TdApi.InlineKeyboardButton[][] rows (List<TdApi.InlineKeyboardButton> buttons) {
    List<TdApi.InlineKeyboardButton[]> rows = new ArrayList<>();
    List<TdApi.InlineKeyboardButton> row = new ArrayList<>();
    int rowCap = 0;
    for (TdApi.InlineKeyboardButton b : buttons) {
      int len = b.text.codePointCount(0, b.text.length());
      int cap = len <= 10 ? 3 : len <= 16 ? 2 : 1;
      int newCap = row.isEmpty() ? cap : Math.min(rowCap, cap);
      if (!row.isEmpty() && row.size() + 1 > newCap) {
        rows.add(row.toArray(new TdApi.InlineKeyboardButton[0]));
        row.clear();
        newCap = cap;
      }
      row.add(b);
      rowCap = newCap;
    }
    if (!row.isEmpty()) rows.add(row.toArray(new TdApi.InlineKeyboardButton[0]));
    return rows.toArray(new TdApi.InlineKeyboardButton[0][]);
  }

  static byte[] data (String cardId, String op, String optionId) {
    return (PREFIX + cardId + ":" + op + ":" + optionId).getBytes(StandardCharsets.UTF_8);
  }

  /** The card a marker markup carries, or null. */
  public static Card card (TdApi.ReplyMarkup markup) {
    byte[] data = markerData(markup);
    if (data == null) return null;
    String s = new String(data, StandardCharsets.UTF_8);
    return Card.parse(s.substring(MARKER.length()));
  }

  /** Whether [markup] is a card drawn by Suslik (not a keyboard). */
  public static boolean isCard (TdApi.ReplyMarkup markup) {
    return markerData(markup) != null;
  }

  private static byte[] markerData (TdApi.ReplyMarkup markup) {
    if (!(markup instanceof TdApi.ReplyMarkupInlineKeyboard)) return null;
    TdApi.InlineKeyboardButton[][] rows = ((TdApi.ReplyMarkupInlineKeyboard) markup).rows;
    if (rows == null || rows.length != 1 || rows[0].length != 1) return null;
    if (!(rows[0][0].type instanceof TdApi.InlineKeyboardButtonTypeCallback)) return null;
    byte[] data = ((TdApi.InlineKeyboardButtonTypeCallback) rows[0][0].type).data;
    byte[] marker = MARKER.getBytes(StandardCharsets.UTF_8);
    if (data == null || data.length < marker.length) return null;
    for (int i = 0; i < marker.length; i++) if (data[i] != marker[i]) return null;
    return data;
  }

  /** A tap on a card button: {cardId, op ("o" answer, "x" already answered, "e" edit the draft), optionId}, or null for other data. */
  public static String[] parseData (byte[] data) {
    if (data == null) return null;
    String s = new String(data, StandardCharsets.UTF_8);
    if (!s.startsWith(PREFIX)) return null;
    String rest = s.substring(PREFIX.length());
    // Card and option ids are [A-Za-z0-9._:@-], so they may contain ':' — the op is the first ":o:" / ":x:" / ":e:".
    int at = -1;
    String op = null;
    for (int i = 0; i + 3 <= rest.length(); i++) {
      if (rest.startsWith(":o:", i) || rest.startsWith(":x:", i) || rest.startsWith(":e:", i)) {
        at = i;
        op = rest.substring(i + 1, i + 2);
        break;
      }
    }
    if (at <= 0) return null;
    return new String[] {rest.substring(0, at), op, rest.substring(at + 3)};
  }

  /** Whether a keyboard button belongs to an answered card and is not the chosen one (Telegram X dims it). */
  public static boolean isFrozenOther (TdApi.InlineKeyboardButton button) {
    if (!(button.type instanceof TdApi.InlineKeyboardButtonTypeCallback)) return false;
    String[] d = parseData(((TdApi.InlineKeyboardButtonTypeCallback) button.type).data);
    return d != null && "x".equals(d[1]) && !(button.style instanceof TdApi.ButtonStylePrimary);
  }
}
