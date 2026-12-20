/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

/**
 * A mini-app on a bot message (gateway docs/API.md "Widgets"). Only what the card needs travels with the message; the
 * document is fetched when the card first comes on screen ({@link SusFunctions.GetWidgetDocument}). It rides through
 * Telegram X as the message's reply markup, one callback button carrying this JSON, as {@link CardMarkup} does for cards.
 */
public final class Widget {
  public static final String MARKER = "suswidget\u0000";

  public final String id, title, sha256;
  /** Preferred inline height in dp, 0 for the app's default. */
  public final int height;
  public final long size;
  public final String json;

  public final java.util.List<CardMedia> media = new java.util.ArrayList<>();

  private Widget (String id, String title, int height, long size, String sha256, String json) {
    this.id = id;
    this.title = title;
    this.height = height;
    this.size = size;
    this.sha256 = sha256;
    this.json = json;
  }

  public static Widget parse (JSONObject j) {
    if (j == null) return null;
    String id = j.optString("id", "");
    if (id.isEmpty()) return null;
    Widget widget = new Widget(id, j.optString("title", ""), j.isNull("height") ? 0 : j.optInt("height", 0), j.optLong("size", 0), j.optString("sha256", ""), j.toString());
    widget.media.addAll(CardMedia.parse(j.optJSONArray("media"), false));
    return widget;
  }

  public static TdApi.ReplyMarkup markup (Widget w) {
    if (w == null) return null;
    TdApi.InlineKeyboardButton b = new TdApi.InlineKeyboardButton(w.title, 0, new TdApi.ButtonStyleDefault(),
      new TdApi.InlineKeyboardButtonTypeCallback((MARKER + w.json).getBytes(StandardCharsets.UTF_8)));
    return new TdApi.ReplyMarkupInlineKeyboard(new TdApi.InlineKeyboardButton[][] {{b}}, false);
  }

  /** The widget a marker markup carries, or null. */
  public static Widget of (TdApi.ReplyMarkup markup) {
    if (!(markup instanceof TdApi.ReplyMarkupInlineKeyboard)) return null;
    TdApi.InlineKeyboardButton[][] rows = ((TdApi.ReplyMarkupInlineKeyboard) markup).rows;
    if (rows == null || rows.length != 1 || rows[0].length != 1 || !(rows[0][0].type instanceof TdApi.InlineKeyboardButtonTypeCallback)) return null;
    String s = new String(((TdApi.InlineKeyboardButtonTypeCallback) rows[0][0].type).data, StandardCharsets.UTF_8);
    if (!s.startsWith(MARKER)) return null;
    try {
      return parse(new JSONObject(s.substring(MARKER.length())));
    } catch (JSONException e) {
      return null;
    }
  }

  public static boolean same (Widget a, Widget b) {
    return a == null ? b == null : b != null && a.json.equals(b.json);
  }
}
