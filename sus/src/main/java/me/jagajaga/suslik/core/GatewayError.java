/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * A failed gateway call as its JSON error answer has it: the HTTP status, the human message ("error") and the machine
 * code ("code", e.g. file_gone, bad_path; "" when the answer has none). Screens that act on the code ask the engine
 * for it ([SusFunctions.Api#errorBody]): the engine's error then carries [wire] as its message, which [of] reads back.
 */
public final class GatewayError {
  public final int status;
  public final String message;
  public final String code;
  /** The server's clock (ms) a "clock" refusal carries (server_time), 0 without one. */
  public final long serverTime;
  /** The current heads a 409 "heads" refusal carries ({chain: hex}), empty without them. */
  public final java.util.Map<String, String> heads;

  public GatewayError (int status, String message, String code) {
    this(status, message, code, 0);
  }

  public GatewayError (int status, String message, String code, long serverTime) {
    this(status, message, code, serverTime, null);
  }

  public GatewayError (int status, String message, String code, long serverTime, java.util.Map<String, String> heads) {
    this.status = status;
    this.message = message == null ? "" : message;
    this.code = code == null ? "" : code;
    this.serverTime = serverTime;
    this.heads = heads == null ? java.util.Collections.emptyMap() : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(heads));
  }

  /** The engine's message for a failure: the gateway's JSON error answer, or {"error": message} without one. */
  public static String wire (SusException e) {
    if (e.body != null) {
      try {
        JSONObject o = new JSONObject(e.body);
        if (o.has("error") || o.has("code")) return o.toString();
      } catch (JSONException ignored) { }
    }
    try {
      return new JSONObject().put("error", e.getMessage() != null ? e.getMessage() : PlainReason.FAILED).toString();
    } catch (JSONException x) {
      throw new IllegalStateException(x);
    }
  }

  /** [text]: [wire]'s JSON, or a plain message (a failure that never reached the gateway). */
  public static GatewayError of (int status, String text) {
    if (text != null && text.startsWith("{")) {
      try {
        JSONObject o = new JSONObject(text);
        String message = o.isNull("error") ? o.optString("detail", "") : o.optString("error", "");
        java.util.Map<String, String> heads = new java.util.LinkedHashMap<>();
        JSONObject h = o.optJSONObject("heads");
        if (h != null) for (java.util.Iterator<String> it = h.keys(); it.hasNext(); ) {
          String c = it.next();
          if (h.opt(c) instanceof String) heads.put(c, h.optString(c));
        }
        return new GatewayError(status, message, o.isNull("code") ? "" : o.optString("code", ""), o.optLong("server_time", 0), heads);
      } catch (JSONException ignored) { }
    }
    return new GatewayError(status, text, "");
  }

  @Override
  public String toString () {
    return status + " " + code + " " + message;
  }
}
