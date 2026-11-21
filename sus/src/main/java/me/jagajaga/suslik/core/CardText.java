/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;

import java.util.ArrayList;
import java.util.List;

/**
 * A card's title and text as the end of its message's text, so they read like the rest of the reply: Markdown,
 * several paragraphs, selectable and copied with the message (owner, 2026-11-21: "не вижу карточку" — a draft reply's
 * card showed Send / Edit / Skip and no draft).
 *
 * <ul>
 * <li>The text (a draft, what a confirm will do, a summary): a quote after the reply, every kind. Once answered with
 * an edited draft, the text that was chosen ({@link Card#shownText}).</li>
 * <li>The title: a bold line before the quote for {@code buttons}, which are Telegram X's own keyboard with no card
 * around them. The other kinds draw their title on the card (SusCardBlock). Left out when the reply is just the
 * title (a card that came alone, the gateway gives its message the title as text).</li>
 * </ul>
 */
// feature: chat.cards
public final class CardText {
  private CardText () { }

  /** Whether the title goes in the message: buttons (Telegram X's keyboard, no card around it); the others draw it. */
  public static boolean titleInMessage (Card card) {
    return Card.BUTTONS.equals(card.kind);
  }

  /** Whether the message above already says the card's title (a card that came alone, "Which file?" then "Which file?"). */
  public static boolean repeatsTitle (Card card, String messageText) {
    String t = card.title.trim();
    if (t.isEmpty() || messageText == null) return false;
    String m = messageText.trim();
    return m.equals(t) || m.startsWith(t + "\n"); // the reply is the title, then this card's text (CardText)
  }

  /** {@code message} (the reply as rendered from {@code markdown}) with [card]'s title and text after it. */
  public static TdApi.FormattedText append (TdApi.FormattedText message, String markdown, Card card) {
    if (card == null) return message;
    String title = titleInMessage(card) ? card.title.trim() : "";
    String reply = markdown == null ? "" : markdown.trim();
    if (!title.isEmpty() && (title.equals(reply) || repeatsTitle(card, message.text))) title = "";
    TdApi.FormattedText body = card.shownText().trim().isEmpty() ? null : Markdown.parse(card.shownText().trim());
    if (body != null && body.text.trim().isEmpty()) body = null;
    if (title.isEmpty() && body == null) return message;

    StringBuilder sb = new StringBuilder();
    List<TdApi.TextEntity> ents = new ArrayList<>();
    String base = message.text;
    if (!base.trim().isEmpty()) {
      sb.append(base);
      if (message.entities != null) for (TdApi.TextEntity e : message.entities) ents.add(e);
      // One empty line after the reply, however it ended.
      while (sb.length() > 0 && sb.charAt(sb.length() - 1) == '\n') sb.setLength(sb.length() - 1);
      sb.append("\n\n");
    }
    if (!title.isEmpty()) {
      int at = sb.length();
      sb.append(title);
      ents.add(new TdApi.TextEntity(at, title.length(), new TdApi.TextEntityTypeBold()));
      if (body != null) sb.append('\n');
    }
    if (body != null) {
      int at = sb.length();
      sb.append(body.text);
      ents.add(new TdApi.TextEntity(at, body.text.length(), new TdApi.TextEntityTypeBlockQuote()));
      if (body.entities != null) for (TdApi.TextEntity e : body.entities) {
        // A quote cannot hold another one: the card's own quotes read as its text.
        if (e.type instanceof TdApi.TextEntityTypeBlockQuote || e.type instanceof TdApi.TextEntityTypeExpandableBlockQuote) continue;
        ents.add(new TdApi.TextEntity(at + e.offset, e.length, e.type));
      }
    }
    return new TdApi.FormattedText(sb.toString(), ents.toArray(new TdApi.TextEntity[0]));
  }
}
