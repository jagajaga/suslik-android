/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * The Secrets screens' own line to the gateway (/api/v1/secrets…). Not through the engine's generic Api call: that
 * one signs the whole app out on any 401, and here a 401 is about the confirmation (step_up_required,
 * device_not_enrolled), it needs the error's `code` and `retryAfterSec`, and the diff and the screenshot are text and
 * PNG, not JSON. Blocking calls: the app runs them off the main thread. Nothing here logs a body.
 */
// feature: settings.secrets
public final class SecretsClient {
  /** One HTTP exchange. [body] is the JSON text to POST, or null for a GET. */
  public interface Transport {
    Reply send (String method, String path, String body) throws IOException;
  }

  /** What came back: status, content type, bytes, Retry-After. */
  public static final class Reply {
    public final int status;
    public final String type;
    public final byte[] bytes;
    public final String retryAfter;

    public Reply (int status, String type, byte[] bytes, String retryAfter) {
      this.status = status;
      this.type = type == null ? "" : type;
      this.bytes = bytes == null ? new byte[0] : bytes;
      this.retryAfter = retryAfter;
    }

    public static Reply json (int status, String json) {
      return new Reply(status, "application/json", json.getBytes(StandardCharsets.UTF_8), null);
    }

    public String text () {
      return new String(bytes, StandardCharsets.UTF_8);
    }

    public boolean ok () {
      return status >= 200 && status < 300;
    }
  }

  /** A call's outcome: the answer (json / text / bytes) or the problem. */
  public static final class Result {
    public final Reply reply;
    public final Secrets.Problem problem;

    Result (Reply reply, Secrets.Problem problem) {
      this.reply = reply;
      this.problem = problem;
    }

    public boolean ok () {
      return problem == null;
    }

    /** The answer as JSON (null when it was not). */
    public JSONObject json () {
      if (reply == null) return null;
      try {
        return new JSONObject(reply.text());
      } catch (Exception e) {
        return null;
      }
    }
  }

  private final Transport transport;
  private final String networkMessage;

  /** [networkMessage]: what to say when the server cannot be reached (localised by the app). */
  public SecretsClient (Transport transport, String networkMessage) {
    this.transport = transport;
    this.networkMessage = networkMessage;
  }

  public Result get (String path) {
    return call("GET", path, null);
  }

  public Result post (String path, String body) {
    return call("POST", path, body);
  }

  public Result call (String method, String path, String body) {
    Reply r;
    try {
      r = transport.send(method, path, body);
    } catch (IOException | RuntimeException e) {
      return new Result(null, Secrets.problem(0, null, null, networkMessage));
    }
    if (r.ok()) return new Result(r, null);
    String text = r.type.contains("json") || (r.bytes.length > 0 && r.bytes[0] == '{') ? r.text() : null;
    return new Result(r, Secrets.problem(r.status, text, r.retryAfter, PlainReason.of(r.status, null)));
  }

  // ---------------------------------------------------------------- over HTTPS

  private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
  private static final OkHttpClient HTTP = new OkHttpClient.Builder()
    .connectTimeout(GatewayBackend.CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
    .readTimeout(40, TimeUnit.SECONDS)   // a change waits up to 15 s for the host on the server
    .callTimeout(GatewayBackend.WRITE_TIMEOUT_S, TimeUnit.SECONDS)
    .addNetworkInterceptor(new RedirectBodies()) // the clients made from this one have it too
    .build();
  /** A page's read: 15 s in all (the offline-first contract), as the gateway's other screens. */
  private static final OkHttpClient READ = HTTP.newBuilder().callTimeout(Freshness.READ_TIMEOUT_S, TimeUnit.SECONDS).build();

  /** The signed-in gateway: [server] as the session has it (base URL), [token] the session token. */
  public static Transport http (String server, String token) {
    Transport reads = http(READ, server, token), changes = http(HTTP, server, token);
    return (method, path, body) -> ("GET".equals(method) ? reads : changes).send(method, path, body);
  }

  private static final java.util.Map<Integer, OkHttpClient> BOUNDED = new java.util.concurrent.ConcurrentHashMap<>();

  /**
   * The same, with the whole call bounded by [seconds] (connecting, sending, waiting, reading): a page never waits
   * longer than that. Wrap it in [timeouts] to tell a timeout from no network.
   */
  public static Transport http (String server, String token, int seconds) {
    OkHttpClient c = BOUNDED.computeIfAbsent(seconds, s -> HTTP.newBuilder().readTimeout(s, TimeUnit.SECONDS).callTimeout(s, TimeUnit.SECONDS).build());
    return http(c, server, token);
  }

  /**
   * [t], where a call that ran out of time comes back as 504 `timeout` with [message] (the screen says that, not "no
   * connection"); other failures pass as they are.
   */
  public static Transport timeouts (Transport t, String message) {
    return (method, path, body) -> {
      try {
        return t.send(method, path, body);
      } catch (java.io.InterruptedIOException e) {
        return Reply.json(504, "{\"error\":" + JSONObject.quote(message) + ",\"code\":\"timeout\"}");
      }
    };
  }

  static Transport http (OkHttpClient client, String server, String token) {
    String base = server.endsWith("/") ? server.substring(0, server.length() - 1) : server;
    return (method, path, body) -> {
      Request.Builder b = new Request.Builder().url(base + path)
        .header("Accept", "application/json, text/plain, image/png")
        .header("Cache-Control", "no-store");
      if (token != null && !token.isEmpty()) b.header("Authorization", "Bearer " + token);
      b.method(method, body == null ? null : RequestBody.create(body, JSON));
      try (Response response = client.newCall(b.build()).execute()) {
        ResponseBody rb = response.body();
        byte[] bytes = rb == null ? new byte[0] : rb.bytes();
        String type = rb == null || rb.contentType() == null ? "" : rb.contentType().toString();
        return new Reply(response.code(), type, bytes, response.header("Retry-After"));
      }
    };
  }
}
