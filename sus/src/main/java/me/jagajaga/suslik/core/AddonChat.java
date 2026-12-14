/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * "Add your add-on" under Your add-ons (feature addons.create_chat): POST /api/v1/addons/chat makes a new chat in
 * which Suslik greets him and asks what the add-on should do; the answer is {chatId}, and the app opens that chat as
 * any other. The greeting is the server's: the app never writes it. It needs the server: offline the app says so and
 * nothing waits. Pure (JVM-tested): the request, the answer and the words of a failure.
 */
public final class AddonChat {
  private AddonChat () { }

  /** POST, device auth, no body. */
  public static final String PATH = "/api/v1/addons/chat";

  /** The row's words. */
  public static String label () {
    return "Add your add-on";
  }

  /** The chat's id in the answer ({"chatId": "123"} or {"chatId": 123}); 0 when the answer has none. */
  public static long chatId (String json) {
    if (json == null || json.isEmpty()) return 0;
    try {
      Object v = new JSONObject(json).opt("chatId");
      if (v instanceof Number) return ((Number) v).longValue();
      if (v instanceof String) return Long.parseLong(((String) v).trim());
    } catch (JSONException | NumberFormatException ignored) { }
    return 0;
  }

  /** The engine's answer to the screen: {"chatId": n}. */
  public static String answer (long chatId) {
    try {
      return new JSONObject().put("chatId", chatId).toString();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Offline: nothing was sent. */
  public static String offline () {
    return "Making an add-on needs a connection to the server.";
  }

  /** An answer without a chat in it. */
  public static String unreadable () {
    return "The server didn't say which chat it made. Try again.";
  }

  /**
   * A failure as the screen says it: one that never reached the server (status 0) or came while offline is the
   * offline words; else the server's own {error} text, or its plain reason.
   */
  public static String failure (int status, String body, boolean online) {
    return NewThread.failure(status, body, online, offline());
  }
}
