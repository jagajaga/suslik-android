/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.List;

/**
 * Asynchronous view of suslik-gateway. Callbacks may run on any thread; the engine
 * moves them onto its own thread before touching state.
 */
public interface SusBackend {
  interface Callback<T> {
    void onResult (T result, SusException error);
  }

  interface EventListener {
    void onChatUpdated (SusModel.ChatInfo chat);
    void onChatDeleted (long chatId);
    /** New or changed message; for a streaming bot reply this repeats with growing text. */
    void onMessage (SusModel.MessageInfo message);
    void onTyping (long chatId, boolean active);
    /** Connection to the live stream changed. */
    void onConnectionState (boolean connected);
    /** Server says the token is no longer valid. */
    void onLoggedOut ();
    /** Messages were deleted (on this or another device). */
    default void onMessagesDeleted (long chatId, long[] gatewayIds) { }
    /** The server asked for a test notification. */
    default void onNotifyTest () { }

    /** The bot put a notification in the inbox (only its id; the app fetches it). */
    default void onInbox (String id) { }

    /** What the bot is doing in a turn ("thinking steps"): live only, never a message or a notification. */
    default void onActivity (ThinkingSteps.Run run) { }

    /** A background task of a chat changed (sub-agent work; top-level tasks only): never a message or a notification. */
    default void onBackground (BackgroundWork.Item item) { }

    /** The folders changed (gateway "folders" event: the whole view, see SusFolders.parse). */
    default void onFolders (String json) { }

    /** The chat organiser changed (gateway "organiser" event: the whole view, see SusOrganiser.parse). */
    // feature: chats.organiser
    default void onOrganiser (String json) { }

    /** Tidy up changed (gateway "tidy" event: the whole view, see Tidy.parse). */
    // feature: chats.folders.tidy
    default void onTidy (String json) { }

    /** The pinned chats in their order, top first, after a pin, unpin or reorder on any device ("pins" event). */
    default void onPins (long[] chatIds) { }

    /**
     * A star given or taken on any device ("favourite" event): [entryJson] is the Favourites item (as in GET
     * /api/v1/favourites) when given, else null.
     */
    default void onFavourite (long chatId, long messageId, boolean favourite, String entryJson) { }

    // feature: chats.sync.drafts
    /** A chat's unsent draft changed on some device ("draft" event: the gateway's Draft, docs/API.md). */
    default void onDraft (org.json.JSONObject draft) { }

    /** Every unsent draft, once on each connect ("drafts" event). */
    default void onDrafts (org.json.JSONArray drafts) { }

    /** Whether the gateway's bot (OpenClaw) is connected: the live stream's "hello" and "status" events. */
    default void onBotStatus (boolean connected) { }

    /**
     * The live stream (re)connected ("hello"). The gateway sends the turns at work right after it, so a turn held from
     * before (a gateway restart forgets it and its end never comes) is not at work any more.
     */
    default void onLiveHello () { }
  }

  void login (String username, String password, String totp, String deviceName, Callback<SusModel.Session> callback);

  /** Signs in with a setup code (feature: auth.pair). */
  default void pair (String code, String deviceName, String deviceId, Callback<SusModel.Session> callback) {
    callback.onResult(null, new SusException(404, "Pairing is not supported"));
  }

  /** Any JSON API call (GET/POST/PATCH/DELETE) on the gateway; returns the response text. */
  void request (String method, String path, String json, Callback<String> callback);

  /**
   * [request] with an Idempotency-Key (feature cache.offline): the gateway answers a retry with the same key with the
   * first answer and does nothing again. A backend that does not know the header simply sends the request.
   */
  default void request (String method, String path, String json, String idempotencyKey, Callback<String> callback) {
    request(method, path, json, callback);
  }

  /** POSTs a JSON body to an API path and returns the JSON response text. */
  void postJson (String path, String json, Callback<String> callback);

  /** Signs in with a passkey assertion (WebAuthn response JSON). */
  void passkeyLogin (String requestId, String responseJson, String deviceName, Callback<SusModel.Session> callback);

  void listChats (Callback<List<SusModel.ChatInfo>> callback);

  void history (long chatId, long beforeId, int limit, Callback<SusModel.HistoryPage> callback);

  /**
   * Catch-up after the live stream was down: up to [limit] messages with ids above [afterId], oldest
   * first, in their current state (a reply that was streaming comes back finished). {@code hasMore}:
   * there are more after the last one; {@code gapBefore}: the server could not answer from [afterId]
   * on, so messages between it and the first one returned may be missing.
   * The default asks for the newest page and keeps what is newer than [afterId].
   */
  default void historyAfter (long chatId, long afterId, int limit, Callback<SusModel.HistoryPage> callback) {
    history(chatId, 0, limit, (page, error) -> callback.onResult(page != null ? SusModel.HistoryPage.newerThan(page, afterId) : null, error));
  }

  /** Sends text with optional already-uploaded files (gateway file ids, may be empty). */
  void sendText (long chatId, String clientId, String text, List<String> fileIds, Callback<SusModel.MessageInfo> callback);

  /**
   * A reply: [replyTo] is the gateway id of the message it answers (0 = none), [quote] the part of it the owner
   * selected (null = the whole message). Backends that cannot reply (test doubles) send plain text.
   */
  default void sendText (long chatId, String clientId, String text, List<String> fileIds, long replyTo, String quote, Callback<SusModel.MessageInfo> callback) {
    sendText(chatId, clientId, text, fileIds, callback);
  }

  /** Comments on selected text: [prompt] is what the bot gets instead of [text]. Test doubles without it send the text. */
  default void sendText (long chatId, String clientId, String text, List<String> fileIds, long replyTo, String quote, String prompt, Callback<SusModel.MessageInfo> callback) {
    sendText(chatId, clientId, text, fileIds, replyTo, quote, callback);
  }

  /** @-mentions in [text] (gateway docs/MENTIONS.md), empty or null for none. Test doubles without them send the text. */
  // feature: chat.mentions
  default void sendText (long chatId, String clientId, String text, List<String> fileIds, long replyTo, String quote, String prompt, List<Mentions.Mention> mentions, Callback<SusModel.MessageInfo> callback) {
    sendText(chatId, clientId, text, fileIds, replyTo, quote, prompt, callback);
  }

  /**
   * The same, saying when the composer was emptied by this send ([draftAt], ms; 0 = now): the gateway clears the
   * chat's draft as of then on every device (a draft typed since on another device stays).
   */
  default void sendText (long chatId, String clientId, String text, List<String> fileIds, long replyTo, String quote, String prompt, List<Mentions.Mention> mentions, long draftAt, Callback<SusModel.MessageInfo> callback) {
    sendText(chatId, clientId, text, fileIds, replyTo, quote, prompt, mentions, callback);
  }

  interface Progress {
    void onProgress (long done, long total);
  }

  /** Uploads a local file (resumable, any size); the result's fileId can be attached to a message. */
  void upload (java.io.File file, SusModel.AttachmentInfo meta, Progress progress, Callback<SusModel.AttachmentInfo> callback);

  /** Downloads a gateway file into dest (via a temporary file, renamed when complete). */
  void download (String fileId, java.io.File dest, Progress progress, Callback<java.io.File> callback);

  /**
   * A GET's answer: its status (200, or 304 when [ifNoneMatch] still matches), ETag, body (null on a 304) and the
   * server's Cache-Control (null without one; "no-store": the phone keeps no copy, Freshness.keepable).
   */
  final class Conditional {
    public final int status;
    public final String etag;
    public final String body;
    public final String cacheControl;

    public Conditional (int status, String etag, String body) {
      this(status, etag, body, null);
    }

    public Conditional (int status, String etag, String body, String cacheControl) {
      this.status = status;
      this.etag = etag;
      this.body = body;
      this.cacheControl = cacheControl;
    }
  }

  /** A conditional GET (feature: cache.offline); a backend without ETags answers every time in full. */
  default void get (String path, String ifNoneMatch, Callback<Conditional> callback) {
    request("GET", path, null, (json, error) -> callback.onResult(error == null ? new Conditional(200, null, json) : null, error));
  }

  /** GETs a gateway answer that is a file (a path under /api/v1 with its query) into dest; a failure keeps its body. */
  // feature: notes
  default void fetch (String path, java.io.File dest, Callback<java.io.File> callback) {
    callback.onResult(null, new SusException(501, "Not supported"));
  }

  void createChat (String title, Callback<SusModel.ChatInfo> callback);

  /**
   * A new chat started with a folder tab selected ([folderId] &gt; 0): the gateway files it there and matches its first
   * message against that folder's recent chats (Chat.continueHint). Test doubles without folders ignore it.
   */
  // feature: chats.tidy.hint
  default void createChat (String title, int folderId, Callback<SusModel.ChatInfo> callback) {
    createChat(title, callback);
  }

  void updateChat (long chatId, String title, Boolean archived, Boolean pinned, Callback<SusModel.ChatInfo> callback);

  /** Mute and "Mark as unread" (null = leave as it is); kept on the gateway, so every device agrees. */
  default void updateChatFlags (long chatId, Boolean muted, Boolean markedUnread, Callback<SusModel.ChatInfo> callback) {
    callback.onResult(null, new SusException(SusFunctions.ERROR_UNSUPPORTED, "Not supported by this server"));
  }

  /** A new picture ([picture]; it arrives later as a chat update) or the emoji only. */
  default void chatAvatar (long chatId, boolean picture, Callback<SusModel.ChatInfo> callback) {
    callback.onResult(null, new SusException(SusFunctions.ERROR_UNSUPPORTED, "Not supported by this server"));
  }

  void deleteChat (long chatId, Callback<Void> callback);

  void markRead (long chatId, long messageId);

  /** Deletes messages in Suslik on every device (the bot's own transcript keeps them). */
  default void deleteMessages (long chatId, long[] gatewayIds) { }

  void startEvents (EventListener listener);

  /** The device switched networks: drop a possibly dead live connection and reconnect now. */
  default void onNetworkChanged () { }

  /**
   * The app went to (or came back from) the background. A backend may ping less often while
   * in the background and should reconnect at once, skipping any backoff, when it returns.
   */
  default void setBackground (boolean background) { }

  /**
   * Google push reaches this device, so while in the background no live connection is needed:
   * the backend drops it after a short grace period and reconnects when the app returns.
   */
  default void setPushActive (boolean active) { }

  void logout ();

  void close ();
}
