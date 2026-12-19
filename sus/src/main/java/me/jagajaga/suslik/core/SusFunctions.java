/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;

/**
 * Suslik requests that have no TDLib equivalent. They travel through the same
 * {@code Client.send} pipe as regular TdApi functions, so UI code needs no new plumbing.
 */
public final class SusFunctions {
  private SusFunctions () { }

  /** A foreground page listens for invalidations and always reads a fresh bundle on reconnect. */
  public static final class WatchAgent extends TdApi.Function<TdApi.Ok> {
    public static final int CONSTRUCTOR = 0x5a5a0046;
    final String id;
    final Runnable changed, ended;
    private Runnable cancel;
    private boolean stopped;

    public WatchAgent (String id, Runnable changed, Runnable ended) {
      this.id = id;
      this.changed = changed;
      this.ended = ended;
    }

    synchronized void attach (Runnable cancel) {
      if (stopped) cancel.run();
      else this.cancel = cancel;
    }

    public synchronized void stop () {
      stopped = true;
      if (cancel != null) cancel.run();
      cancel = null;
    }

    @Override public int getConstructor () { return CONSTRUCTOR; }
    @Override public String toString () { return "WatchAgent"; }
  }

  /** Log in to suslik-gateway. Valid in authorizationStateWaitPhoneNumber. Returns Ok. */
  public static final class Login extends TdApi.Function<TdApi.Ok> {
    public static final int CONSTRUCTOR = 0x5a5a0001;
    public String serverUrl;
    public String username = "";
    public String password;
    public String totp;
    public String deviceName;

    public Login (String serverUrl, String username, String password, String totp, String deviceName) {
      this(serverUrl, password, totp, deviceName);
      this.username = username == null ? "" : username;
    }

    public Login (String serverUrl, String password, String totp, String deviceName) {
      this.serverUrl = serverUrl;
      this.password = password;
      this.totp = totp;
      this.deviceName = deviceName;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }

    @Override
    public String toString () {
      return "SusLogin { serverUrl = " + serverUrl + " }"; // never log credentials
    }
  }

  /** Pair with a setup code (feature: auth.pair). Valid in authorizationStateWaitPhoneNumber. Returns Ok. */
  public static final class Pair extends TdApi.Function<TdApi.Ok> {
    public static final int CONSTRUCTOR = 0x5a5a0040;
    public String serverUrl;
    public String code;
    public String deviceName;

    public Pair (String serverUrl, String code, String deviceName) {
      this.serverUrl = serverUrl;
      this.code = code;
      this.deviceName = deviceName;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }

    @Override
    public String toString () {
      return "SusPair { serverUrl = " + serverUrl + " }"; // never log the code
    }
  }

  /** The chat's avatar: a new picture (queued, arrives as a chat update) or the emoji only. Returns Ok. */
  public static final class ChatAvatar extends TdApi.Function<TdApi.Ok> {
    public static final int CONSTRUCTOR = 0x5a5a0020;
    public final long chatId;
    public final boolean picture;

    public ChatAvatar (long chatId, boolean picture) {
      this.chatId = chatId;
      this.picture = picture;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }

    @Override
    public String toString () {
      return "ChatAvatar { chatId = " + chatId + ", picture = " + picture + " }";
    }
  }

  /**
   * Text sent together with the chat's pending comments ({@link TextComments}): an ordinary text send for Telegram X
   * (its bubble shows {@code text}), and the engine posts {@code prompt} with it for the bot.
   */
  public static final class CommentsMessage extends TdApi.InputMessageText {
    public final String prompt;

    public CommentsMessage (String text, String prompt, TdApi.LinkPreviewOptions linkPreviewOptions, boolean clearDraft) {
      super(new TdApi.FormattedText(text, new TdApi.TextEntity[0]), linkPreviewOptions, clearDraft);
      this.prompt = prompt;
    }
  }

  /**
   * The composer's draft, saved like any other, with the draft its text started from ([from]: the last one it showed
   * or saved, null for none). Another device's may have replaced that one here since: then both are kept
   * ({@link DraftConflicts}) instead of his text silently winning. Returns Ok.
   */
  public static final class SaveDraft extends TdApi.SetChatDraftMessage {
    public final TdApi.DraftMessage from;

    public SaveDraft (long chatId, TdApi.MessageTopic topicId, TdApi.DraftMessage draftMessage, TdApi.DraftMessage from) {
      super(chatId, topicId, draftMessage);
      this.from = from;
    }
  }

  /**
   * The Compare sheet's choice for a chat with two versions of its draft ({@link DraftVersions#USE_PHONE},
   * {@link DraftVersions#USE_OTHER}, {@link DraftVersions#USE_BOTH}), made on the other copy the sheet showed
   * ([shown]: {@link DraftConflicts.Other#signature}). Returns Ok; an error when that copy changed meanwhile (the
   * newer one is kept and shown instead) or there is nothing to choose any more.
   */
  public static final class ResolveDraftConflict extends TdApi.Function<TdApi.Ok> {
    public static final int CONSTRUCTOR = 0x5a5a0c02;
    public final long chatId;
    public final int choice;
    public final String shown;

    public ResolveDraftConflict (long chatId, int choice, String shown) {
      this.chatId = chatId;
      this.choice = choice;
      this.shown = shown;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /**
   * Demo only (emulator captures): two versions of an invented draft in the chat, as if it changed here offline and on
   * another device ([variant]: "" short ones, "long", "sent" (sent here meanwhile), "files"). Returns Ok; an error
   * outside the offline demo.
   */
  public static final class DemoDraftVersions extends TdApi.Function<TdApi.Ok> {
    public static final int CONSTRUCTOR = 0x5a5a0c03;
    public final long chatId;
    public final String variant;

    public DemoDraftVersions (long chatId, String variant) {
      this.chatId = chatId;
      this.variant = variant != null ? variant : "";
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /** A chat's pending comments changed: the chat list's draft line and position follow. Returns Ok. */
  public static final class CommentsChanged extends TdApi.Function<TdApi.Ok> {
    public static final int CONSTRUCTOR = 0x5a5a0c01;
    public long chatId;

    public CommentsChanged (long chatId) {
      this.chatId = chatId;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /** Create a new conversation with the bot. Returns the new TdApi.Chat. */
  public static final class CreateChat extends TdApi.Function<TdApi.Chat> {
    public static final int CONSTRUCTOR = 0x5a5a0002;
    public String title;
    /** The folder tab it was started from (0: none), feature chats.tidy.hint. */
    public int folderId;

    public CreateChat (String title) {
      this.title = title;
    }

    public CreateChat (String title, int folderId) {
      this.title = title;
      this.folderId = folderId;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /**
   * Passkey (WebAuthn) steps against the gateway. LOGIN_OPTIONS / REGISTER_OPTIONS return the
   * gateway's JSON ({requestId, options}) as TdApi.Text; LOGIN_VERIFY signs in (like Login)
   * and REGISTER_VERIFY adds a passkey to the signed-in account, both returning Ok.
   */
  public static final class Passkey extends TdApi.Function<TdApi.Object> {
    public static final int CONSTRUCTOR = 0x5a5a0004;
    public static final int LOGIN_OPTIONS = 1, LOGIN_VERIFY = 2, REGISTER_OPTIONS = 3, REGISTER_VERIFY = 4;
    public int step;
    public String serverUrl;
    public String requestId;
    public String responseJson;
    public String deviceName;

    public Passkey (int step, String serverUrl, String requestId, String responseJson, String deviceName) {
      this.step = step;
      this.serverUrl = serverUrl;
      this.requestId = requestId;
      this.responseJson = responseJson;
      this.deviceName = deviceName;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }

    @Override
    public String toString () {
      return "SusPasskey { step = " + step + " }";
    }
  }

  /**
   * Plain gateway API call for Suslik's own screens (settings, devices, passkeys): method,
   * path under /api/v1 and optional JSON body. Returns the JSON response as TdApi.Text.
   */
  public static final class Api extends TdApi.Function<TdApi.Text> {
    public static final int CONSTRUCTOR = 0x5a5a0005;
    public String method;
    public String path;
    public String body;
    /** A failure's message is the gateway's JSON error answer (GatewayError.wire), for screens that act on its code. */
    public boolean errorBody;
    /** Sent as the Idempotency-Key header (a change the server must do once however often it is sent); null: none. */
    public String idempotencyKey;

    public Api (String method, String path, String body) {
      this.method = method;
      this.path = path;
      this.body = body;
    }

    public Api (String method, String path, String body, boolean errorBody) {
      this(method, path, body);
      this.errorBody = errorBody;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /**
   * A gateway answer that is a file, not JSON (GET [path] under /api/v1, e.g. a workspace document's bytes), saved to
   * [dest]. Returns the saved file's path as TdApi.Text; a failure's message is GatewayError.wire.
   */
  public static final class Fetch extends TdApi.Function<TdApi.Text> {
    public static final int CONSTRUCTOR = 0x5a5a0015;
    public String path;
    public String dest;

    public Fetch (String path, String dest) {
      this.path = path;
      this.dest = dest;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /**
   * A change the app made on screen at once (an Inbox item read or dismissed), for the server when it can be reached
   * (feature cache.offline): kept with the engine's pins and stars (PendingChanges, across restarts), sent with its own
   * Idempotency-Key on every try; a newer request with the same [key] replaces it while it waits. Returns Ok at once;
   * a refusal comes back through the notifier (onChangeRefused with [key]).
   */
  public static final class QueueRequest extends TdApi.Function<TdApi.Ok> {
    public static final int CONSTRUCTOR = 0x5a5a0042;
    public String key;
    public String method;
    public String path;
    public String body;

    public QueueRequest (String key, String method, String path, String body) {
      this.key = key;
      this.method = method;
      this.path = path;
      this.body = body;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /**
   * The organiser's Archive (its review, "Tidy chats now", Try again) or the Undo after it (feature chats.organiser,
   * core/ArchiveHold): [chatIds] leave the chat list for the Archive at once ([undo]: the approval's chats come back at
   * once), then POST [path] with [body] goes to the server, and they stay so over every chat list and event until the
   * server's job ends. [carryOn]: Try again, the same approval going on. Returns the answer (the organiser's view) as
   * TdApi.Text; a failed call puts every chat back as the server has it.
   */
  public static final class OrganiserArchive extends TdApi.Function<TdApi.Text> {
    public static final int CONSTRUCTOR = 0x5a5a0044;
    public long[] chatIds;
    public boolean undo;
    public boolean carryOn;
    public String path;
    public String body;

    public OrganiserArchive (long[] chatIds, boolean undo, boolean carryOn, String path, String body) {
      this.chatIds = chatIds;
      this.undo = undo;
      this.carryOn = carryOn;
      this.path = path;
      this.body = body;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /**
   * "Add your add-on" (feature addons.create_chat, core/AddonChat): POST /api/v1/addons/chat. The server makes a chat
   * and greets him in it; the chat is in the chat list before the answer comes back (the list is read again when the
   * live event has not brought it yet). Returns {"chatId": n} as TdApi.Text; a failure's message is GatewayError.wire.
   * Needs the server: never queued.
   */
  public static final class CreateAddonChat extends TdApi.Function<TdApi.Text> {
    public static final int CONSTRUCTOR = 0x5a5a0045;
    /** Made once per tap, sent as the Idempotency-Key header: a tap sent twice makes one chat. */
    public String clientKey;

    public CreateAddonChat (String clientKey) {
      this.clientKey = clientKey;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /**
   * "Continue in new chat" from the message [messageId] (Telegram X's id) of [chatId] (feature chats.new_thread,
   * core/NewThread): POST /api/v1/chats/:id/continue with [clientKey] as its Idempotency-Key. The new chat is in the
   * chat list before the answer comes back (from the answer itself, not only the live event). Returns the gateway's
   * answer as TdApi.Text; a failure's message is GatewayError.wire. Needs the server: never queued.
   */
  public static final class ContinueChat extends TdApi.Function<TdApi.Text> {
    public static final int CONSTRUCTOR = 0x5a5a0043;
    public long chatId;
    public long messageId;
    public String clientKey;

    public ContinueChat (long chatId, long messageId, String clientKey) {
      this.chatId = chatId;
      this.messageId = messageId;
      this.clientKey = clientKey;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /**
   * A conditional GET for a screen that keeps its answers on the phone (feature: cache.offline): [ifNoneMatch] is the
   * ETag saved with the copy, or null. Returns TdApi.Text with JSON
   * {"status":200|304,"etag":"…"|null,"cacheControl":"…"|null,"body":"…"}: 304 (no body) when the copy is still what
   * the server has. A server without ETags always answers 200. cacheControl "no-store": keep no copy.
   */
  public static final class ApiGet extends TdApi.Function<TdApi.Text> {
    public static final int CONSTRUCTOR = 0x5a5a0041;
    public String path;
    public String ifNoneMatch;

    public ApiGet (String path, String ifNoneMatch) {
      this.path = path;
      this.ifNoneMatch = ifNoneMatch;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /**
   * The tables in a message's Markdown, as JSON
   * {"tables":[{"header":[..],"rows":[[..]],"alignments":[..]}]} in TdApi.Text.
   */
  public static final class GetMessageTables extends TdApi.Function<TdApi.Text> {
    public static final int CONSTRUCTOR = 0x5a5a0006;
    public long chatId;
    public long messageId;

    public GetMessageTables (long chatId, long messageId) {
      this.chatId = chatId;
      this.messageId = messageId;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /** Server URL the current session talks to, as TdApi.Text. */
  public static final class GetServerUrl extends TdApi.Function<TdApi.Text> {
    public static final int CONSTRUCTOR = 0x5a5a0003;

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /** Ok or a Suslik-specific error code; see {@link SusEngine}. */
  public static final int ERROR_UNSUPPORTED = 501;
  public static final String UNSUPPORTED_PREFIX = "SUSLIK_UNSUPPORTED";

  public static boolean isUnsupported (TdApi.Error error) {
    return error != null && error.code == ERROR_UNSUPPORTED;
  }

  /**
   * A content-free push arrived ({@code kind} "message", "read" or "deleted"), the periodic background fetch ran
   * ("fetch"), or something of ours started after the process was dead ("start": boot, an app update, the connection
   * service restarted after a kill): refresh the chat list over HTTPS, post or clear notifications, then answer Ok.
   * Works from a cold start; the first one of a process (and every "fetch") also announces replies that arrived while
   * the app was dead.
   */
  public static final class PushWake extends TdApi.Function<TdApi.Ok> {
    public static final int CONSTRUCTOR = 0x5a5a0007;
    public String kind;
    public long chatId;
    public long messageId;

    public PushWake (String kind, long chatId, long messageId) {
      this.kind = kind;
      this.chatId = chatId;
      this.messageId = messageId;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /**
   * Sends copies of messages (their text and files, by gateway file id) into another chat as the
   * user's own messages. Answers Ok after all were sent, or the first error.
   */
  public static final class Forward extends TdApi.Function<TdApi.Ok> {
    public static final int CONSTRUCTOR = 0x5a5a0008;
    public long fromChatId;
    public long[] messageIds;
    public long toChatId;

    public Forward (long fromChatId, long[] messageIds, long toChatId) {
      this.fromChatId = fromChatId;
      this.messageIds = messageIds;
      this.toChatId = toChatId;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /**
   * "Edit last" (the Mac's ↑ in an empty field): takes back the chat's newest unsent message (its bubble goes, it is
   * never sent) or, when everything was sent, copies the owner's last sent message. Answers a Text whose first line is "unsent"
   * or "copy" and the rest the message's text, or an error when the chat has no message of the owner.
   */
  public static final class EditLast extends TdApi.Function<TdApi.Text> {
    public static final int CONSTRUCTOR = 0x5a5a0030;
    public long chatId;

    public EditLast (long chatId) {
      this.chatId = chatId;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /** The original Markdown of messages (each once, oldest first, separated by a blank line). */
  public static final class GetMessageMarkdown extends TdApi.Function<TdApi.Text> {
    public static final int CONSTRUCTOR = 0x5a5a0009;
    public long chatId;
    public long[] messageIds;

    public GetMessageMarkdown (long chatId, long[] messageIds) {
      this.chatId = chatId;
      this.messageIds = messageIds;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /**
   * A read-only chat that lives only in this process (a meeting transcript): each speaker is a group member with
   * a name and colour, the owner's lines are outgoing. Telegram X renders it like any chat. Returns the TdApi.Chat;
   * putting the same key again replaces its content (same chat id).
   */
  public static final class PutLocalChat extends TdApi.Function<TdApi.Chat> {
    public static final int CONSTRUCTOR = 0x5a5a000a;
    public String key;
    public String title;
    /** Unix seconds of the first line's zero (a line's date is base + its offset). */
    public long baseDate;
    public LocalChats.Speaker[] speakers;
    public LocalChats.Line[] lines;

    public PutLocalChat (String key, String title, long baseDate, LocalChats.Speaker[] speakers, LocalChats.Line[] lines) {
      this.key = key;
      this.title = title;
      this.baseDate = baseDate;
      this.speakers = speakers;
      this.lines = lines;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /**
   * Answers an interactive card (gateway {@code POST /api/v1/chats/:id/cards/:cardId/answer}). [messageId] is the
   * TDLib id of the bot message carrying it, [body] the answer without clientId ({@link CardDraft#answerBody}).
   * Returns Ok once the gateway took it (the frozen card and the owner's answer bubble arrive as message updates);
   * Error 409 "Already answered" when another answer was first (the card is then shown frozen with that answer).
   */
  public static final class AnswerCard extends TdApi.Function<TdApi.Ok> {
    public static final int CONSTRUCTOR = 0x5a5a000b;
    public long chatId;
    public long messageId;
    public String cardId;
    public String body;

    public AnswerCard (long chatId, long messageId, String cardId, String body) {
      this.chatId = chatId;
      this.messageId = messageId;
      this.cardId = cardId;
      this.body = body;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }

    @Override
    public String toString () {
      return "SusAnswerCard { chatId = " + chatId + ", messageId = " + messageId + " }"; // never log the answer
    }
  }

  /** A widget's document (gateway GET /api/v1/chats/:id/widgets/:widgetId); the answer's text is the JSON with `html`. */
  public static final class GetWidgetDocument extends TdApi.Function<TdApi.Text> {
    public static final int CONSTRUCTOR = 0x5a5a000c;
    public long chatId;
    public String widgetId;

    public GetWidgetDocument (long chatId, String widgetId) {
      this.chatId = chatId;
      this.widgetId = widgetId;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }

    @Override
    public String toString () {
      return "SusGetWidgetDocument { chatId = " + chatId + " }";
    }
  }

  /**
   * Stars a message (or takes the star off): gateway POST/DELETE .../messages/:id/favourite. [messageId] is the
   * TdApi id of any part of it. Ok once the gateway has it; every device then shows it ({@code SusEngine.isFavourite}).
   */
  public static final class SetFavourite extends TdApi.Function<TdApi.Ok> {
    public static final int CONSTRUCTOR = 0x5a5a000f;
    public long chatId;
    public long messageId;
    public boolean favourite;

    public SetFavourite (long chatId, long messageId, boolean favourite) {
      this.chatId = chatId;
      this.messageId = messageId;
      this.favourite = favourite;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }

    @Override
    public String toString () {
      return "SusSetFavourite { chatId = " + chatId + ", messageId = " + messageId + ", favourite = " + favourite + " }";
    }
  }

  /** What the owner confirmed a widget may say (gateway POST .../widgets/:widgetId/result); his message arrives as an update. */
  public static final class SendWidgetResult extends TdApi.Function<TdApi.Ok> {
    public static final int CONSTRUCTOR = 0x5a5a000d;
    public long chatId;
    public String widgetId;
    public String text;
    public String clientId;

    public SendWidgetResult (long chatId, String widgetId, String text, String clientId) {
      this.chatId = chatId;
      this.widgetId = widgetId;
      this.text = text;
      this.clientId = clientId;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }

    @Override
    public String toString () {
      return "SusSendWidgetResult { chatId = " + chatId + " }"; // never log the text
    }
  }
}
