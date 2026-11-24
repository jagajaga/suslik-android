/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import java.util.UUID;

/** Pairing with a setup code: how failures are told to the UI, and how the answer becomes a session. feature: auth.pair */
public final class SusPair {
  private SusPair () { }

  public enum Failure { INVALID, RATE_LIMITED, OFFLINE, UNSUPPORTED, SERVER, SIGNED_IN }

  private static final String PREFIX = "pair:";
  private static final long DEFAULT_RETRY_SECONDS = 600;

  public static Failure classify (SusException e) {
    if (e.network) return Failure.OFFLINE;
    switch (e.code) {
      case 401: return Failure.INVALID;
      case 429: return Failure.RATE_LIMITED;
      case 404:
      case 405: return Failure.UNSUPPORTED;
      default: return Failure.SERVER;
    }
  }

  public static TdApi.Error toError (Failure f, SusException e) {
    int code;
    switch (f) {
      case OFFLINE: code = 0; break;
      case SIGNED_IN: code = 400; break;
      default: code = e != null ? e.code : 0; break;
    }
    String message = PREFIX + f.name().toLowerCase(Locale.ROOT);
    if (f == Failure.RATE_LIMITED) {
      long seconds = e != null && e.retryAfterSeconds > 0 ? e.retryAfterSeconds : DEFAULT_RETRY_SECONDS;
      message += ":" + seconds;
    }
    return new TdApi.Error(code, message);
  }

  /** The failure a {@link #toError} message names, or null when it is not a pairing message. */
  public static Failure failureOf (TdApi.Error e) {
    if (e == null || e.message == null || !e.message.startsWith(PREFIX)) return null;
    String rest = e.message.substring(PREFIX.length());
    int colon = rest.indexOf(':');
    String name = colon < 0 ? rest : rest.substring(0, colon);
    for (Failure f : Failure.values()) {
      if (f.name().toLowerCase(Locale.ROOT).equals(name)) return f;
    }
    return null;
  }

  public static long retryAfterOf (TdApi.Error e) {
    if (failureOf(e) != Failure.RATE_LIMITED) return 0;
    int colon = e.message.lastIndexOf(':');
    if (colon < PREFIX.length()) return DEFAULT_RETRY_SECONDS;
    try {
      return Long.parseLong(e.message.substring(colon + 1));
    } catch (NumberFormatException ex) {
      return DEFAULT_RETRY_SECONDS;
    }
  }

  /**
   * Seconds a {@code Retry-After} header asks to wait (RFC 9110: delay-seconds or an HTTP-date), or 0 when it says
   * nothing usable (the caller then says {@value #DEFAULT_RETRY_SECONDS}). A date in the past is 1 second.
   */
  public static long retryAfterSeconds (String header, long nowMillis) {
    if (header == null) return 0;
    String h = header.trim();
    if (h.isEmpty()) return 0;
    try {
      return Math.max(0, Long.parseLong(h));
    } catch (NumberFormatException notSeconds) {
      try {
        long at = java.time.ZonedDateTime.parse(h, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();
        return Math.max(1, (at - nowMillis + 999) / 1000);
      } catch (java.time.format.DateTimeParseException notADate) {
        return 0;
      }
    }
  }

  public static SusModel.Session sessionFrom (JSONObject j, String serverUrl) throws JSONException {
    String token = j.getString("token");
    if (token.isEmpty()) throw new JSONException("empty token");
    SusModel.Session s = new SusModel.Session();
    s.serverUrl = serverUrl;
    s.token = token;
    JSONObject owner = j.optJSONObject("owner");
    JSONObject bot = j.optJSONObject("bot");
    s.ownerName = owner != null ? owner.optString("name", "Me") : "Me";
    s.botName = bot != null ? bot.optString("name", "") : "";
    String reported = j.optString("server_url", "");
    if (!reported.isEmpty() && !sameOrigin(reported, serverUrl)) {
      SusEngine.log("pair: the server names another address; keeping the one we reached");
    }
    return s;
  }

  private static boolean sameOrigin (String a, String b) {
    try {
      java.net.URI x = new java.net.URI(a.trim()), y = new java.net.URI(b.trim());
      return x.getScheme() != null && x.getHost() != null
        && x.getScheme().equalsIgnoreCase(y.getScheme()) && x.getHost().equalsIgnoreCase(y.getHost())
        && port(x) == port(y);
    } catch (java.net.URISyntaxException e) {
      return false;
    }
  }

  private static int port (java.net.URI u) {
    if (u.getPort() >= 0) return u.getPort();
    return "https".equalsIgnoreCase(u.getScheme()) ? 443 : 80;
  }

  /** Ids that could not be written, by directory: one id per install for as long as the process lives. */
  private static final java.util.Map<String, String> UNSAVED_IDS = new java.util.HashMap<>();

  /**
   * A random id for this install, kept in dir/device-id. Not a secret, and never the token. When the file cannot be
   * written the failure is logged and the same id is kept for this process, so a retried pairing is the same device.
   */
  public static synchronized String deviceId (File dir) {
    File f = new File(dir, "device-id");
    try {
      if (f.isFile()) {
        String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
        if (!s.isEmpty()) return s;
      }
    } catch (IOException e) {
      SusEngine.log("pair: cannot read the device id: %s", e.getMessage());
    }
    String key = dir.getAbsolutePath();
    String id = UNSAVED_IDS.get(key);
    if (id == null) id = UUID.randomUUID().toString();
    try {
      dir.mkdirs();
      Files.write(f.toPath(), id.getBytes(StandardCharsets.UTF_8));
      UNSAVED_IDS.remove(key);
    } catch (IOException e) {
      SusEngine.log("pair: cannot save the device id: %s", e.getMessage());
      UNSAVED_IDS.put(key, id);
    }
    return id;
  }
}
