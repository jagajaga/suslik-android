/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

/**
 * suslik-gateway over HTTPS (REST, JSON) and a WebSocket for live events.
 * See suslik-gateway's docs/API.md for the contract.
 */
public final class GatewayBackend implements SusBackend {
  private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
  /**
   * Every request has a total timeout (the offline-first contract; feature cache.offline): a screen's read 15 s
   * ({@link Freshness#READ_TIMEOUT_S}, connect 10 s), a change 30 s, a slow read the gateway does on purpose (a chat's
   * export, a person's dossier) 120 s. Uploads and downloads go by chunk (60 s with nothing read, OkHttp's 10 s per
   * write); the live stream by its pings. A timeout is SusException.timeout: the screen says "The server didn't
   * answer in 15 s." (sus Freshness), never an endless spinner.
   */
  public static final int CONNECT_TIMEOUT_S = 10, WRITE_TIMEOUT_S = 30, SLOW_READ_TIMEOUT_S = 120;
  private static final OkHttpClient SHARED = new OkHttpClient.Builder()
    .connectTimeout(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .pingInterval(20, TimeUnit.SECONDS)
    .addNetworkInterceptor(new RedirectBodies()) // the clients made from this one have it too
    .addInterceptor(new TimeZoneSetting.Header()) // the phone's zone on every /api/v1/ request, read each time
    .build();
  static final OkHttpClient READS = SHARED.newBuilder().callTimeout(Freshness.READ_TIMEOUT_S, TimeUnit.SECONDS).build();
  static final OkHttpClient WRITES = SHARED.newBuilder().callTimeout(WRITE_TIMEOUT_S, TimeUnit.SECONDS).build();
  static final OkHttpClient SLOW_READS = SHARED.newBuilder().callTimeout(SLOW_READ_TIMEOUT_S, TimeUnit.SECONDS).build();

  /** The client whose total timeout fits [request] (see {@link #CONNECT_TIMEOUT_S}). */
  static OkHttpClient clientFor (String method, String path) {
    if (!"GET".equals(method)) return WRITES;
    if (path != null && (path.contains("/export") || path.contains("/dossier"))) return SLOW_READS;
    return READS;
  }
  /** Same pool, fewer keep-alive pings for the live stream while the app is in the background. */
  private static final OkHttpClient BACKGROUND = SHARED.newBuilder()
    .pingInterval(45, TimeUnit.SECONDS)
    .build();

  private final String baseUrl;
  private volatile String token;
  private final OkHttpClient http = SHARED;
  private final ScheduledExecutorService reconnect = Executors.newSingleThreadScheduledExecutor(r -> {
    Thread t = new Thread(r, "Suslik events");
    t.setDaemon(true);
    return t;
  });
  private volatile boolean closed;
  private volatile EventListener listener;
  // Live stream state, guarded by `this`. `socket` is null only while waiting to reconnect.
  private WebSocket socket;
  private java.util.concurrent.ScheduledFuture<?> pendingReconnect;
  private int backoffMs = 1000;
  private volatile boolean background;

  public GatewayBackend (String baseUrl, String token) {
    if (HttpUrl.parse(baseUrl) == null) {
      throw new IllegalArgumentException("bad url");
    }
    this.baseUrl = baseUrl;
    this.token = token;
  }

  // HTTP plumbing

  private HttpUrl url (String path) {
    HttpUrl u = HttpUrl.parse(baseUrl + path);
    if (u == null) throw new IllegalArgumentException(path);
    return u;
  }

  private final java.util.Set<Call> agentStreams = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());

  void watchAgent (SusFunctions.WatchAgent watch) {
    if (closed || watch.id == null || !watch.id.matches("[A-Za-z0-9._:@-]{1,64}") ||
        ".".equals(watch.id) || "..".equals(watch.id)) {
      watch.ended.run();
      return;
    }
    Request r = request(url("/api/v1/agents/" + watch.id + "/stream"))
      .header("Accept", "text/event-stream").get().build();
    Call call = http.newCall(r);
    agentStreams.add(call);
    watch.attach(call::cancel);
    if (closed) call.cancel();
    call.enqueue(new okhttp3.Callback() {
      @Override public void onFailure (Call ignored, IOException e) {
        agentStreams.remove(call);
        watch.ended.run();
      }

      @Override public void onResponse (Call ignored, Response response) {
        try (ResponseBody body = response.body()) {
          if (!response.isSuccessful() || body == null ||
              !response.header("Content-Type", "").startsWith("text/event-stream")) return;
          watch.changed.run(); // close the gap between the initial GET and subscription
          java.io.BufferedReader reader = new java.io.BufferedReader(body.charStream());
          boolean dirty = false;
          for (String line; !call.isCanceled() && (line = reader.readLine()) != null;) {
            if (line.startsWith("data:")) dirty = true;
            if (line.isEmpty() && dirty) {
              watch.changed.run();
              dirty = false;
            }
          }
        } catch (IOException ignoredRead) {
          // The screen falls back to timed refresh until the next focus.
        } finally {
          agentStreams.remove(call);
          watch.ended.run();
        }
      }
    });
  }

  private Request.Builder request (HttpUrl url) {
    Request.Builder b = new Request.Builder().url(url).header("Accept", "application/json");
    String t = token;
    if (t != null && !t.isEmpty()) {
      b.header("Authorization", "Bearer " + t);
    }
    return b;
  }

  private interface Parser<T> {
    T parse (JSONObject json) throws JSONException;
  }

  private <T> void call (Request request, Parser<T> parser, Callback<T> callback) {
    clientFor(request.method(), request.url().encodedPath()).newCall(request).enqueue(new okhttp3.Callback() {
      @Override
      public void onFailure (Call call, IOException e) {
        SusException failure = new SusException(0, "Network error: " + e.getMessage());
        failure.network = true;
        failure.timeout = e instanceof java.io.InterruptedIOException; // OkHttp's call, connect and read timeouts
        callback.onResult(null, failure);
      }

      @Override
      public void onResponse (Call call, Response response) {
        try (ResponseBody body = response.body()) {
          String text = body != null ? body.string() : "";
          if (!response.isSuccessful()) {
            String message = PlainReason.of(response.code(), null);
            try {
              JSONObject err = new JSONObject(text);
              message = err.optString("error", err.optString("detail", message));
            } catch (JSONException ignored) { }
            SusException failure = new SusException(response.code(), message);
            failure.body = text;
            String retry = response.header("Retry-After");
            if (retry != null) failure.retryAfterSeconds = SusPair.retryAfterSeconds(retry, System.currentTimeMillis());
            callback.onResult(null, failure);
            if (response.code() == 401 && token != null) {
              EventListener l = listener;
              if (l != null) l.onLoggedOut();
            }
            return;
          }
          JSONObject json = text.isEmpty() ? new JSONObject() : new JSONObject(text);
          callback.onResult(parser.parse(json), null);
        } catch (IOException | JSONException e) {
          callback.onResult(null, new SusException(0, "Bad response: " + e.getMessage()));
        }
      }
    });
  }

  private static RequestBody body (JSONObject json) {
    return RequestBody.create(json.toString(), JSON);
  }

  // JSON mapping (also used by tests)

  /** A message as the gateway words it (its id, role, text, date, files, star): a Favourites item made on the phone. */
  static JSONObject messageJson (SusModel.MessageInfo m) throws JSONException {
    org.json.JSONArray atts = new org.json.JSONArray();
    for (SusModel.AttachmentInfo a : m.attachments) {
      atts.put(new JSONObject().put("fileId", a.fileId == null ? "" : a.fileId).put("name", a.name).put("mimeType", a.mimeType).put("size", a.size));
    }
    JSONObject j = new JSONObject().put("id", m.id).put("chatId", m.chatId).put("role", m.fromBot ? "assistant" : "user")
      .put("text", m.text).put("date", m.date).put("attachments", atts);
    if (m.favourite) j.put("favourite", true);
    return j;
  }

  static SusModel.ChatInfo parseChat (JSONObject j) throws JSONException {
    SusModel.ChatInfo c = new SusModel.ChatInfo();
    c.id = j.getLong("id");
    c.sessionKey = j.optString("sessionKey", "");
    c.title = j.optString("title", "");
    c.archived = j.optBoolean("archived", false);
    c.pinned = j.optBoolean("pinned", false);
    c.pinOrder = c.pinned ? Math.max(0, j.optInt("pinOrder", 0)) : 0;
    c.muted = j.optBoolean("muted", false);
    c.markedUnread = j.optBoolean("markedUnread", false);
    c.updatedAt = j.optLong("updatedAt", 0);
    c.lastReadId = j.optLong("lastReadId", 0);
    c.unreadCount = j.optInt("unreadCount", 0);
    c.backgroundRunning = Math.max(0, j.optInt("backgroundRunning", 0));
    c.origin = j.optString("origin", "app");
    org.json.JSONArray meetings = j.optJSONArray("meetingIds");
    if (meetings != null) for (int i = 0; i < meetings.length(); i++) c.meetingIds.add(meetings.optString(i));
    org.json.JSONArray sources = j.optJSONArray("sourceChatIds");
    if (sources != null) for (int i = 0; i < sources.length(); i++) if (sources.optLong(i) > 0) c.sourceChatIds.add(sources.optLong(i));
    c.continueHint = Tidy.hint(j.optJSONObject("continueHint")); // feature: chats.tidy.hint
    c.combining = Tidy.combining(j.optJSONObject("combining")); // feature: chats.folders.tidy.background
    JSONObject avatar = j.optJSONObject("avatar");
    if (avatar != null) {
      c.avatarEmoji = avatar.optString("emoji", "");
      c.avatarCategory = avatar.optString("category", "");
      c.avatarFileId = avatar.isNull("fileId") ? "" : avatar.optString("fileId", "");
      c.avatarVersion = avatar.optInt("version", 0);
    }
    JSONObject last = j.optJSONObject("lastMessage");
    if (last != null) {
      c.lastMessage = parseMessage(last);
      c.lastMessage.chatId = c.id;
    }
    return c;
  }

  static SusModel.MessageInfo parseMessage (JSONObject j) throws JSONException {
    SusModel.MessageInfo m = new SusModel.MessageInfo();
    m.id = j.getLong("id");
    m.chatId = j.optLong("chatId", 0);
    m.fromBot = !"user".equals(j.optString("role", "assistant"));
    m.text = j.optString("text", "");
    m.date = j.optLong("date", 0);
    m.streaming = j.optBoolean("streaming", false);
    m.clientId = j.isNull("clientId") ? null : j.optString("clientId", null);
    m.delivery = j.isNull("delivery") ? null : j.optString("delivery", null);
    JSONObject de = j.optJSONObject("deliveryError");
    if (de != null) {
      m.deliveryStatus = de.optInt("status", 0);
      m.deliveryError = de.optString("error", "");
    }
    m.card = Card.parse(j.optJSONObject("card"));
    m.widget = Widget.parse(j.optJSONObject("widget"));
    m.favourite = j.optBoolean("favourite", false);
    m.mentions = Mentions.parse(j.optJSONArray("mentions"));
    JSONObject reply = j.optJSONObject("replyTo");
    if (reply != null) {
      m.replyTo = reply.optLong("messageId", 0);
      String quote = reply.optString("quote", "");
      m.replyQuote = quote.isEmpty() ? null : quote;
    }
    JSONArray atts = j.optJSONArray("attachments");
    if (atts != null) {
      for (int i = 0; i < atts.length(); i++) {
        JSONObject a = atts.getJSONObject(i);
        SusModel.AttachmentInfo info = new SusModel.AttachmentInfo();
        info.fileId = a.optString("fileId", "");
        info.name = a.optString("name", "file");
        info.mimeType = a.optString("mimeType", "application/octet-stream");
        info.size = a.optLong("size", 0);
        info.width = a.optInt("width", 0);
        info.height = a.optInt("height", 0);
        info.duration = a.optInt("duration", 0);
        info.missing = a.optBoolean("missing", false);
        m.attachments.add(info);
      }
    }
    return m;
  }

  // SusBackend

  @Override
  public void login (String username, String password, String totp, String deviceName, Callback<SusModel.Session> callback) {
    JSONObject json = new JSONObject();
    try {
      json.put("username", username == null ? "" : username.trim());
      json.put("password", password == null ? "" : password);
      json.put("totp", totp == null ? "" : totp.replace(" ", ""));
      json.put("deviceName", deviceName == null ? "Android" : deviceName);
    } catch (JSONException e) {
      callback.onResult(null, new SusException(0, e.getMessage()));
      return;
    }
    call(request(url("/api/v1/auth/login")).post(body(json)).build(), this::sessionFrom, callback);
  }

  @Override
  public void pair (String code, String deviceName, String deviceId, Callback<SusModel.Session> callback) {
    JSONObject json = new JSONObject();
    try {
      json.put("code", code == null ? "" : code);
      json.put("device_name", deviceName == null ? "Android" : deviceName);
      json.put("platform", "android");
      json.put("device_id", deviceId == null ? "" : deviceId);
    } catch (JSONException e) {
      callback.onResult(null, new SusException(0, e.getMessage()));
      return;
    }
    Request req = new Request.Builder().url(url("/api/v1/pair")).header("Accept", "application/json").post(body(json)).build();
    call(req, j -> {
      SusModel.Session s = SusPair.sessionFrom(j, baseUrl);
      token = s.token;
      return s;
    }, callback);
  }

  private SusModel.Session sessionFrom (JSONObject j) throws JSONException {
    {
      SusModel.Session s = new SusModel.Session();
      s.serverUrl = baseUrl;
      s.token = j.getString("token");
      JSONObject owner = j.optJSONObject("owner");
      JSONObject bot = j.optJSONObject("bot");
      s.ownerName = owner != null ? owner.optString("name", "Me") : "Me";
      s.botName = bot != null ? bot.optString("name", "") : "";
      token = s.token;
      return s;
    }
  }

  @Override
  public void request (String method, String path, String json, Callback<String> callback) {
    request(method, path, json, null, callback);
  }

  @Override
  public void request (String method, String path, String json, String idempotencyKey, Callback<String> callback) {
    String m = method == null ? "GET" : method.toUpperCase(java.util.Locale.ROOT);
    Request.Builder rb = request(url(path));
    if (idempotencyKey != null && !idempotencyKey.isEmpty() && !m.equals("GET")) rb.header("Idempotency-Key", idempotencyKey);
    RequestBody body = null;
    if (!m.equals("GET")) {
      try {
        body = body(json == null || json.isEmpty() ? new JSONObject() : new JSONObject(json));
      } catch (JSONException e) {
        callback.onResult(null, new SusException(0, e.getMessage()));
        return;
      }
    }
    rb.method(m, m.equals("GET") ? null : body);
    call(rb.build(), JSONObject::toString, callback);
  }

  @Override
  public void get (String path, String ifNoneMatch, Callback<Conditional> callback) {
    Request.Builder rb = request(url(path)).get();
    if (ifNoneMatch != null && !ifNoneMatch.isEmpty()) rb.header("If-None-Match", ifNoneMatch);
    clientFor("GET", path).newCall(rb.build()).enqueue(new okhttp3.Callback() {
      @Override
      public void onFailure (Call call, IOException e) {
        SusException failure = new SusException(0, "Network error: " + e.getMessage());
        failure.network = true;
        failure.timeout = e instanceof java.io.InterruptedIOException;
        callback.onResult(null, failure);
      }

      @Override
      public void onResponse (Call call, Response response) {
        try (ResponseBody body = response.body()) {
          String etag = response.header("ETag");
          String cacheControl = response.header("Cache-Control");
          if (response.code() == 304) {
            callback.onResult(new Conditional(304, etag != null ? etag : ifNoneMatch, null, cacheControl), null);
            return;
          }
          String text = body != null ? body.string() : "";
          if (!response.isSuccessful()) {
            String message = PlainReason.of(response.code(), null);
            try {
              JSONObject err = new JSONObject(text);
              message = err.optString("error", err.optString("detail", message));
            } catch (JSONException ignored) { }
            SusException failure = new SusException(response.code(), message);
            failure.body = text;
            callback.onResult(null, failure);
            if (response.code() == 401 && token != null) {
              EventListener l = listener;
              if (l != null) l.onLoggedOut();
            }
            return;
          }
          callback.onResult(new Conditional(200, etag, text.isEmpty() ? "{}" : text, cacheControl), null);
        } catch (IOException e) {
          callback.onResult(null, new SusException(0, "Bad response: " + e.getMessage()));
        }
      }
    });
  }

  @Override
  public void postJson (String path, String json, Callback<String> callback) {
    JSONObject body;
    try {
      body = json == null || json.isEmpty() ? new JSONObject() : new JSONObject(json);
    } catch (JSONException e) {
      callback.onResult(null, new SusException(0, e.getMessage()));
      return;
    }
    call(request(url(path)).post(body(body)).build(), JSONObject::toString, callback);
  }

  @Override
  public void passkeyLogin (String requestId, String responseJson, String deviceName, Callback<SusModel.Session> callback) {
    JSONObject json = new JSONObject();
    try {
      json.put("requestId", requestId);
      json.put("response", new JSONObject(responseJson));
      json.put("deviceName", deviceName == null ? "Android" : deviceName);
    } catch (JSONException e) {
      callback.onResult(null, new SusException(0, e.getMessage()));
      return;
    }
    call(request(url("/api/v1/auth/passkey/verify")).post(body(json)).build(), this::sessionFrom, callback);
  }

  @Override
  public void listChats (Callback<List<SusModel.ChatInfo>> callback) {
    call(request(url("/api/v1/chats")).get().build(), j -> {
      List<SusModel.ChatInfo> list = new ArrayList<>();
      JSONArray arr = j.getJSONArray("chats");
      for (int i = 0; i < arr.length(); i++) list.add(parseChat(arr.getJSONObject(i)));
      return list;
    }, callback);
  }

  @Override
  public void history (long chatId, long beforeId, int limit, Callback<SusModel.HistoryPage> callback) {
    HttpUrl.Builder u = url("/api/v1/chats/" + chatId + "/messages").newBuilder()
      .addQueryParameter("limit", String.valueOf(limit));
    if (beforeId > 0) u.addQueryParameter("before", String.valueOf(beforeId));
    call(request(u.build()).get().build(), j -> {
      SusModel.HistoryPage page = new SusModel.HistoryPage();
      JSONArray arr = j.getJSONArray("messages");
      for (int i = 0; i < arr.length(); i++) {
        SusModel.MessageInfo m = parseMessage(arr.getJSONObject(i));
        m.chatId = chatId;
        page.messages.add(m);
      }
      page.hasMore = j.optBoolean("hasMore", false);
      return page;
    }, callback);
  }

  @Override
  public void historyAfter (long chatId, long afterId, int limit, Callback<SusModel.HistoryPage> callback) {
    HttpUrl u = url("/api/v1/chats/" + chatId + "/messages").newBuilder()
      .addQueryParameter("after", String.valueOf(afterId))
      .addQueryParameter("limit", String.valueOf(limit)).build();
    call(request(u).get().build(), j -> parseAfterPage(j, chatId, afterId), callback);
  }

  /**
   * An `after=` answer. A gateway that does not know `after` (no "after" echoed) sent its newest
   * page instead; that is read like {@link SusModel.HistoryPage#newerThan}.
   */
  static SusModel.HistoryPage parseAfterPage (JSONObject j, long chatId, long afterId) throws JSONException {
    SusModel.HistoryPage page = new SusModel.HistoryPage();
    JSONArray arr = j.getJSONArray("messages");
    for (int i = 0; i < arr.length(); i++) {
      SusModel.MessageInfo m = parseMessage(arr.getJSONObject(i));
      m.chatId = chatId;
      page.messages.add(m);
    }
    page.hasMore = j.optBoolean("hasMore", false);
    if (!j.has("after")) return SusModel.HistoryPage.newerThan(page, afterId);
    return page;
  }

  @Override
  public void sendText (long chatId, String clientId, String text, List<String> fileIds, Callback<SusModel.MessageInfo> callback) {
    sendText(chatId, clientId, text, fileIds, 0, null, callback);
  }

  @Override
  public void sendText (long chatId, String clientId, String text, List<String> fileIds, long replyTo, String quote, Callback<SusModel.MessageInfo> callback) {
    sendText(chatId, clientId, text, fileIds, replyTo, quote, null, callback);
  }

  @Override
  public void sendText (long chatId, String clientId, String text, List<String> fileIds, long replyTo, String quote, String prompt, Callback<SusModel.MessageInfo> callback) {
    sendText(chatId, clientId, text, fileIds, replyTo, quote, prompt, null, callback);
  }

  @Override
  public void sendText (long chatId, String clientId, String text, List<String> fileIds, long replyTo, String quote, String prompt, List<Mentions.Mention> mentions, Callback<SusModel.MessageInfo> callback) {
    sendText(chatId, clientId, text, fileIds, replyTo, quote, prompt, mentions, 0, callback);
  }

  @Override
  public void sendText (long chatId, String clientId, String text, List<String> fileIds, long replyTo, String quote, String prompt, List<Mentions.Mention> mentions, long draftAt, Callback<SusModel.MessageInfo> callback) {
    JSONObject json;
    try {
      json = sendBody(clientId, text, fileIds, replyTo, quote, prompt, mentions);
      if (draftAt > 0) json.put("draftAt", draftAt);
    } catch (JSONException e) {
      callback.onResult(null, new SusException(0, e.getMessage()));
      return;
    }
    call(request(url("/api/v1/chats/" + chatId + "/messages")).post(body(json)).build(), j -> {
      SusModel.MessageInfo m = parseMessage(j);
      m.chatId = chatId;
      return m;
    }, callback);
  }

  /** The same with the message's @-mentions (refs, labels, UTF-16 ranges over [text]); none when empty. */
  static JSONObject sendBody (String clientId, String text, List<String> fileIds, long replyTo, String quote, String prompt, List<Mentions.Mention> mentions) throws JSONException {
    JSONObject json = sendBody(clientId, text, fileIds, replyTo, quote, prompt);
    List<Mentions.Mention> ok = Mentions.valid(text, mentions);
    if (!ok.isEmpty()) json.put("mentions", Mentions.toJson(ok));
    return json;
  }

  /** The same with what the bot gets instead of the text (comments on selected text); null = the text. */
  static JSONObject sendBody (String clientId, String text, List<String> fileIds, long replyTo, String quote, String prompt) throws JSONException {
    JSONObject json = sendBody(clientId, text, fileIds, replyTo, quote);
    if (prompt != null && !prompt.isEmpty()) json.put("prompt", prompt);
    return json;
  }

  /** Body of POST /api/v1/chats/:id/messages; a reply names its target (and the quoted part) as `replyTo`. */
  static JSONObject sendBody (String clientId, String text, List<String> fileIds, long replyTo, String quote) throws JSONException {
    JSONObject json = new JSONObject();
    json.put("clientId", clientId);
    json.put("text", text);
    JSONArray ids = new JSONArray();
    if (fileIds != null) for (String id : fileIds) ids.put(id);
    json.put("attachments", ids);
    if (replyTo > 0) {
      JSONObject r = new JSONObject();
      r.put("messageId", replyTo);
      if (quote != null && !quote.isEmpty()) r.put("quote", quote);
      json.put("replyTo", r);
    }
    return json;
  }

  // Files

  private static final int CHUNK = 4 << 20;
  private static final MediaType OCTETS = MediaType.get("application/offset+octet-stream");
  private final java.util.concurrent.ExecutorService io = Executors.newFixedThreadPool(3, r -> {
    Thread t = new Thread(r, "Suslik files");
    t.setDaemon(true);
    return t;
  });

  /** A file upload's requests: only their own host's answer says what arrived. */
  private JSONObject execJson (Request request) throws IOException, SusException {
    try (Response response = http.newCall(request).execute(); ResponseBody body = response.body()) {
      if (!RedirectBodies.sameHost(request, response.request())) throw new RedirectBodies.Refused();
      String text = body != null ? body.string() : "";
      JSONObject json;
      try {
        json = text.isEmpty() ? new JSONObject() : new JSONObject(text);
      } catch (JSONException e) {
        json = new JSONObject();
      }
      if (!response.isSuccessful()) {
        SusException e = new SusException(response.code(), json.optString("error", PlainReason.of(response.code(), null)));
        e.offset = json.optLong("offset", -1);
        throw e;
      }
      return json;
    }
  }

  @Override
  public void upload (java.io.File file, SusModel.AttachmentInfo meta, Progress progress, Callback<SusModel.AttachmentInfo> callback) {
    io.execute(() -> {
      try {
        long size = file.length();
        JSONObject create = new JSONObject();
        create.put("name", meta.name);
        create.put("mimeType", meta.mimeType);
        create.put("size", size);
        create.put("width", meta.width);
        create.put("height", meta.height);
        create.put("duration", meta.duration);
        JSONObject up = execJson(request(url("/api/v1/uploads")).post(body(create)).build());
        String id = up.getString("fileId");
        long offset = 0;
        int failures = 0;
        byte[] buf = new byte[CHUNK];
        try (java.io.RandomAccessFile in = new java.io.RandomAccessFile(file, "r")) {
          while (offset < size && !closed) {
            int n = (int) Math.min(CHUNK, size - offset);
            in.seek(offset);
            in.readFully(buf, 0, n);
            try {
              JSONObject st = execJson(request(url("/api/v1/uploads/" + id))
                .header("Upload-Offset", String.valueOf(offset))
                .patch(RequestBody.create(buf, OCTETS, 0, n)).build());
              offset = st.getLong("offset");
              failures = 0;
              progress.onProgress(offset, size);
            } catch (SusException e) {
              if (e.code == 409 && e.offset >= 0) {
                offset = e.offset; // server knows better: resume from there
              } else if (e.code >= 500 && ++failures < 8) {
                Thread.sleep(Math.min(30_000, 1000L << failures));
              } else {
                throw e;
              }
            } catch (RedirectBodies.Refused e) {
              throw e; // the same answer would come again: the message is kept and tried later
            } catch (IOException e) {
              if (++failures >= 8) throw e;
              Thread.sleep(Math.min(30_000, 1000L << failures));
              // Ask where the server got to before continuing.
              try {
                offset = execJson(request(url("/api/v1/uploads/" + id)).get().build()).getLong("offset");
              } catch (IOException | SusException ignored) { }
            }
          }
        }
        SusModel.AttachmentInfo result = new SusModel.AttachmentInfo();
        result.fileId = id;
        result.name = up.optString("name", meta.name);
        result.mimeType = up.optString("mimeType", meta.mimeType);
        result.size = size;
        result.width = meta.width;
        result.height = meta.height;
        result.duration = meta.duration;
        result.localPath = file.getAbsolutePath();
        callback.onResult(result, null);
      } catch (SusException e) {
        callback.onResult(null, e);
      } catch (Exception e) {
        callback.onResult(null, new SusException(0, "Upload failed: " + e.getMessage()));
      }
    });
  }

  @Override
  public void download (String fileId, java.io.File dest, Progress progress, Callback<java.io.File> callback) {
    download("/api/v1/files/" + fileId, false, dest, progress, callback);
  }

  @Override
  public void fetch (String path, java.io.File dest, Callback<java.io.File> callback) {
    // Never resumed: the same name may be another file by now.
    new java.io.File(dest.getPath() + ".part").delete();
    download(path, true, dest, (done, total) -> { }, callback);
  }

  /** [errorBody]: a failure carries the gateway's error answer (its message and code), else "File is no longer available". */
  private void download (String path, boolean errorBody, java.io.File dest, Progress progress, Callback<java.io.File> callback) {
    io.execute(() -> {
      java.io.File part = new java.io.File(dest.getPath() + ".part");
      try {
        java.io.File dir = dest.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("no storage");
        long have = part.exists() ? part.length() : 0;
        Request.Builder rb = request(url(path)).get();
        if (have > 0) rb.header("Range", "bytes=" + have + "-");
        try (Response response = http.newCall(rb.build()).execute(); ResponseBody body = response.body()) {
          if (response.code() != 200 && response.code() != 206) {
            if (errorBody) {
              String text = body != null ? body.string() : "";
              String message = PlainReason.of(response.code(), null);
              try {
                message = new JSONObject(text).optString("error", message);
              } catch (JSONException ignored) { }
              SusException e = new SusException(response.code(), message);
              e.body = text;
              throw e;
            }
            throw new SusException(response.code(), response.code() == 404 ? "File is no longer available" : PlainReason.of(response.code(), null));
          }
          boolean append = response.code() == 206;
          if (!append) have = 0;
          long total = have + (body != null ? body.contentLength() : 0);
          try (java.io.InputStream in = body.byteStream(); java.io.FileOutputStream out = new java.io.FileOutputStream(part, append)) {
            byte[] buf = new byte[65536];
            long done = have;
            long lastReport = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
              out.write(buf, 0, n);
              done += n;
              long now = System.currentTimeMillis();
              if (now - lastReport > 150) {
                lastReport = now;
                progress.onProgress(done, total);
              }
            }
          }
        }
        if (!part.renameTo(dest)) throw new IOException("cannot save file");
        progress.onProgress(dest.length(), dest.length());
        callback.onResult(dest, null);
      } catch (SusException e) {
        callback.onResult(null, e);
      } catch (Exception e) {
        callback.onResult(null, new SusException(0, "Download failed: " + e.getMessage()));
      }
    });
  }

  @Override
  public void createChat (String title, Callback<SusModel.ChatInfo> callback) {
    createChat(title, 0, callback);
  }

  @Override
  public void createChat (String title, int folderId, Callback<SusModel.ChatInfo> callback) {
    JSONObject json = new JSONObject();
    try {
      if (title != null) json.put("title", title);
      if (folderId > 0) json.put("folderId", folderId); // feature: chats.tidy.hint (started in a folder: it goes there)
    } catch (JSONException ignored) { }
    call(request(url("/api/v1/chats")).post(body(json)).build(), GatewayBackend::parseChat, callback);
  }

  @Override
  public void updateChat (long chatId, String title, Boolean archived, Boolean pinned, Callback<SusModel.ChatInfo> callback) {
    JSONObject json = new JSONObject();
    try {
      if (title != null) json.put("title", title);
      if (archived != null) json.put("archived", archived.booleanValue());
      if (pinned != null) json.put("pinned", pinned.booleanValue());
    } catch (JSONException ignored) { }
    call(request(url("/api/v1/chats/" + chatId)).patch(body(json)).build(), GatewayBackend::parseChat, callback);
  }

  @Override
  public void updateChatFlags (long chatId, Boolean muted, Boolean markedUnread, Callback<SusModel.ChatInfo> callback) {
    JSONObject json = new JSONObject();
    try {
      if (muted != null) json.put("muted", muted.booleanValue());
      if (markedUnread != null) json.put("markedUnread", markedUnread.booleanValue());
    } catch (JSONException ignored) { }
    call(request(url("/api/v1/chats/" + chatId)).patch(body(json)).build(), GatewayBackend::parseChat, callback);
  }

  @Override
  public void chatAvatar (long chatId, boolean picture, Callback<SusModel.ChatInfo> callback) {
    String path = "/api/v1/chats/" + chatId + (picture ? "/avatar/regenerate" : "/avatar/emoji");
    call(request(url(path)).post(body(new JSONObject())).build(), GatewayBackend::parseChat, callback);
  }

  @Override
  public void deleteChat (long chatId, Callback<Void> callback) {
    call(request(url("/api/v1/chats/" + chatId)).delete().build(), j -> null, callback);
  }

  @Override
  public void markRead (long chatId, long messageId) {
    JSONObject json = new JSONObject();
    try {
      json.put("messageId", messageId);
    } catch (JSONException ignored) { }
    call(request(url("/api/v1/chats/" + chatId + "/read")).post(body(json)).build(), j -> null, (r, e) -> { });
  }

  @Override
  public void deleteMessages (long chatId, long[] gatewayIds) {
    JSONObject json = new JSONObject();
    try {
      org.json.JSONArray ids = new org.json.JSONArray();
      for (long id : gatewayIds) ids.put(id);
      json.put("messageIds", ids);
    } catch (JSONException ignored) { }
    call(request(url("/api/v1/chats/" + chatId + "/messages/delete")).post(body(json)).build(), j -> null,
      (r, e) -> { if (e != null) SusEngine.log("delete messages failed: %s", e.getMessage()); });
  }

  @Override
  public void startEvents (EventListener listener) {
    this.listener = listener;
    connectEvents();
  }

  @Override
  public void onNetworkChanged () {
    WebSocket old;
    synchronized (this) {
      if (closed || listener == null) return;
      old = socket;
      socket = null;
      backoffMs = 1000;
    }
    if (old != null) {
      // The old socket may be bound to a network that is gone; its failure callback is ignored.
      old.cancel();
      EventListener l = listener;
      if (l != null) l.onConnectionState(false);
    }
    connectEvents();
  }

  /** Background + push: keep no socket (see {@link #setPushActive}). */
  private boolean suspended () {
    return background && pushActive;
  }

  private volatile boolean pushActive;
  private java.util.concurrent.ScheduledFuture<?> pendingSuspend;
  /** Lets a reply that is streaming when the app is left finish over the socket. */
  static long SUSPEND_GRACE_MS = 30_000;

  @Override
  public void setPushActive (boolean active) {
    this.pushActive = active;
    if (active && background) {
      scheduleSuspend();
    } else if (!active) {
      synchronized (this) {
        if (!closed && listener != null && socket == null) connectEvents();
      }
    }
  }

  private synchronized void scheduleSuspend () {
    if (pendingSuspend != null) pendingSuspend.cancel(false);
    try {
      pendingSuspend = reconnect.schedule(this::suspendNow, SUSPEND_GRACE_MS, TimeUnit.MILLISECONDS);
    } catch (java.util.concurrent.RejectedExecutionException ignored) { }
  }

  private void suspendNow () {
    WebSocket s;
    synchronized (this) {
      if (!suspended() || closed) return;
      s = socket;
      socket = null;
      if (pendingReconnect != null) {
        pendingReconnect.cancel(false);
        pendingReconnect = null;
      }
    }
    if (s != null) {
      SusEngine.log("live stream paused in the background (push is on)");
      s.close(1000, "background");
      EventListener l = listener;
      if (l != null) l.onConnectionState(false);
    }
  }

  @Override
  public void setBackground (boolean background) {
    this.background = background;
    if (background && pushActive) {
      scheduleSuspend();
    }
    if (!background) {
      synchronized (this) {
        if (pendingSuspend != null) {
          pendingSuspend.cancel(false);
          pendingSuspend = null;
        }
      }
      synchronized (this) {
        // Back in front: do not sit out the rest of a long backoff.
        if (!closed && listener != null && socket == null) {
          backoffMs = 1000;
          connectEvents();
        }
      }
    }
  }

  /** Opens the live stream (pings every 20 s, 45 s while in the background). */
  private synchronized void connectEvents () {
    if (closed || socket != null || suspended()) return;
    if (pendingReconnect != null) {
      pendingReconnect.cancel(false);
      pendingReconnect = null;
    }
    HttpUrl http = url("/api/v1/events");
    String wsUrl = (http.isHttps() ? "wss" : "ws") + http.toString().substring(http.scheme().length());
    Request r = new Request.Builder().url(wsUrl).header("Authorization", "Bearer " + token).build();
    OkHttpClient client = background ? BACKGROUND : this.http;
    socket = client.newWebSocket(r, new WebSocketListener() {
      @Override
      public void onOpen (WebSocket webSocket, Response response) {
        synchronized (GatewayBackend.this) {
          if (webSocket != socket) return;
          backoffMs = 1000;
        }
        EventListener l = listener;
        if (l != null) l.onConnectionState(true);
      }

      @Override
      public void onMessage (WebSocket webSocket, String text) {
        EventListener l = listener;
        if (l == null) return;
        try {
          dispatch(new JSONObject(text), l);
        } catch (JSONException e) {
          SusEngine.log("bad event: %s", e.getMessage());
        }
      }

      @Override
      public void onClosed (WebSocket webSocket, int code, String reason) {
        onDrop(webSocket, code == 4401);
      }

      @Override
      public void onFailure (WebSocket webSocket, Throwable t, Response response) {
        onDrop(webSocket, response != null && response.code() == 401);
      }
    });
  }

  static void dispatch (JSONObject event, EventListener l) throws JSONException {
    switch (event.optString("type")) {
      case "chat":
        l.onChatUpdated(parseChat(event.getJSONObject("chat")));
        break;
      case "chat.deleted":
        l.onChatDeleted(event.getLong("chatId"));
        break;
      case "hello":
        l.onLiveHello();
        // fall through: it carries the bot's state too
      case "status":
        if (event.has("connected")) l.onBotStatus(event.optBoolean("connected", true));
        break;
      case "notify.test":
        l.onNotifyTest();
        break;
      case "inbox": {
        JSONObject item = event.optJSONObject("item");
        String id = item != null ? item.optString("id", "") : "";
        if (!id.isEmpty()) l.onInbox(id);
        break;
      }
      case "folders":
        l.onFolders(event.toString());
        break;
      case "organiser":
        l.onOrganiser(event.toString());
        break;
      case "tidy":
        l.onTidy(event.toString());
        break;
      case "pins": {
        org.json.JSONArray arr = event.getJSONArray("chatIds");
        long[] ids = new long[arr.length()];
        for (int i = 0; i < ids.length; i++) ids[i] = arr.getLong(i);
        l.onPins(ids);
        break;
      }
      case "favourite": {
        JSONObject entry = event.optJSONObject("entry");
        l.onFavourite(event.getLong("chatId"), event.getLong("messageId"), event.optBoolean("favourite", false), entry != null ? entry.toString() : null);
        break;
      }
      case "draft": {
        JSONObject d = event.optJSONObject("draft");
        if (d != null && d.optLong("chatId") != 0) l.onDraft(d);
        break;
      }
      case "drafts": {
        org.json.JSONArray arr = event.optJSONArray("drafts");
        if (arr != null) l.onDrafts(arr);
        break;
      }
      case "messages.deleted": {
        org.json.JSONArray arr = event.getJSONArray("messageIds");
        long[] ids = new long[arr.length()];
        for (int i = 0; i < ids.length; i++) ids[i] = arr.getLong(i);
        l.onMessagesDeleted(event.getLong("chatId"), ids);
        break;
      }
      case "message": {
        SusModel.MessageInfo m = parseMessage(event.getJSONObject("message"));
        if (m.chatId == 0) m.chatId = event.optLong("chatId", 0);
        l.onMessage(m);
        break;
      }
      case "typing":
        l.onTyping(event.getLong("chatId"), event.optBoolean("active", false));
        break;
      case "background": {
        BackgroundWork.Item item = BackgroundWork.parse(event.optJSONObject("background"));
        if (item != null) l.onBackground(item);
        break;
      }
      case "activity": {
        JSONObject a = event.optJSONObject("activity");
        if (a != null && a.optLong("chatId") != 0) l.onActivity(ThinkingSteps.parse(a));
        break;
      }
      default:
        break;
    }
  }

  private void onDrop (WebSocket webSocket, boolean unauthorized) {
    EventListener l = listener;
    synchronized (this) {
      if (webSocket != socket) return; // replaced (network change) or already handled
      socket = null;
      if (closed) return;
      if (!unauthorized && !suspended()) {
        int delay = backoffMs;
        backoffMs = Math.min(backoffMs * 2, 30_000);
        try {
          pendingReconnect = reconnect.schedule(this::connectEvents, delay, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.RejectedExecutionException ignored) { }
      }
    }
    if (l == null) return;
    if (unauthorized) {
      l.onLoggedOut();
    } else {
      l.onConnectionState(false);
    }
  }

  @Override
  public void logout () {
    call(request(url("/api/v1/auth/logout")).post(body(new JSONObject())).build(), j -> null, (r, e) -> { });
  }

  @Override
  public void close () {
    closed = true;
    for (Call call : agentStreams) call.cancel();
    listener = null;
    WebSocket s;
    synchronized (this) {
      s = socket;
      socket = null;
      if (pendingReconnect != null) pendingReconnect.cancel(false);
    }
    if (s != null) s.close(1000, "bye");
    reconnect.shutdownNow();
    io.shutdown();
  }
}
