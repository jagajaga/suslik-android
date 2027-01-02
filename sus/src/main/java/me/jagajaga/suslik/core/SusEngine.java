/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * One engine per {@link Client}: serves the TdApi functions the Suslik UI uses and emits the
 * TdApi updates TDLib would, backed by a {@link SusBackend}. All state lives on one thread,
 * the same for all engines (named "TDLib thread", like TDLib's receiver thread), so no locking is needed.
 */
public final class SusEngine implements Client.Engine {
  /** Creates the backend for a server URL; "demo" gives the built-in offline demo. */
  public interface BackendFactory {
    SusBackend create (String serverUrl, String token);
  }

  public interface Logger {
    void log (String message);
  }

  /**
   * App-side hook for notifications while the UI is not looking. Called on the engine thread;
   * implementations must be quick and thread-safe. Only how a reply reaches this process is
   * transport-specific (today the engine's own WebSocket); what to show is decided here.
   */
  public interface Notifier {
    /**
     * A bot reply finished (fired once per message, never for streaming deltas, history
     * loads or the chat the user is looking at). {@code messageId} is the TdApi message id. [silent]: an earlier post
     * of the same chat list pass made the sound. Returns whether it was posted (false: already notified, notifications
     * off, or the post failed, which leaves it to the next catch-up). See {@link NotifyOnce}.
     */
    boolean onBotMessage (long chatId, String chatTitle, String botName, String preview, long messageId, boolean silent);

    /** Whether the notifier's marks are [owner]'s ({@link NotifyOnce#marksFor}); false: the engine seeds them. */
    default boolean marksFor (String owner) {
      return true;
    }

    /**
     * Marks each chat's message (chat id to TdApi message id) as known without posting; [owner] not null: the first
     * list of his marks ({@link NotifyOnce#seed}), else only raises marks ({@link NotifyOnce#markKnown}).
     */
    default void markKnown (Map<Long, Long> tdMessageIds, String owner) { }

    /** The chat was opened or read (here or on another device): drop its notification. */
    default void onChatRead (long chatId) { }

    /** Chats muted on this phone only (older versions); moved to the server once it answers. */
    default long[] locallyMutedChats () {
      return new long[0];
    }

    default void forgetLocalMute (long chatId) { }

    /** Signed in, also on every start with a saved session. */
    default void onSignedIn () { }

    /** `/me` named whose account the signed-in session is ({@link SignIn#owner}): work waiting for it may go now. */
    default void onOwnerKnown () { }

    /** Signed out (the session is forgotten). */
    default void onSignedOut () { }

    /** Live event stream connected or reconnecting. */
    default void onConnectionState (boolean connected) { }

    /** The server sent a test notification ("suslik-admin notify-test"); {@code via} names the path. */
    default void onTestNotification (String via) { }

    /** A new inbox notification from the bot arrived over the live connection. */
    default void onInboxItem (String id) { }

    /** How many chats of the main list are unread (not muted): the launcher badge (NotifyBadge). */
    default void onUnreadChats (int count) { }

    /**
     * A change made offline was refused by the server once it could be sent (feature cache.offline): it was taken back
     * on screen; [what] is "title", "archived", "muted", "markedUnread", "read" or the app's request key; or
     * {@link #ORGANISER_REFUSED} when the organiser's job did not archive chats he archived (they came back; [message] is
     * the whole sentence).
     */
    default void onChangeRefused (String what, String message) { }
  }

  /** Longest notification preview, in UTF-16 units. */
  public static final int PREVIEW_MAX = 200;

  private static volatile BackendFactory backendFactory = (serverUrl, token) -> {
    if (FakeBackend.DEMO_URL.equalsIgnoreCase(serverUrl.trim())) {
      // A stored session (a new engine in the same process) finds the demo "server" as it was left.
      return token != null ? FakeBackend.resumed() : new FakeBackend();
    }
    return new GatewayBackend(serverUrl, token);
  };
  private static volatile Logger logger = message -> { };
  private static volatile Notifier notifier;
  private static volatile boolean appInBackground;
  /** Live engines, for process-wide signals (network changes, app background state). */
  private static final Set<SusEngine> live = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

  public static void setBackendFactory (BackendFactory factory) {
    backendFactory = factory;
  }

  public static void setLogger (Logger l) {
    logger = l != null ? l : message -> { };
  }

  public static void setNotifier (Notifier n) {
    notifier = n;
  }

  /**
   * Whether no Suslik screen is visible. While in the background an open chat still gets
   * notifications (nobody is looking at it) and the live stream pings less often.
   */
  public static void setAppInBackground (boolean background) {
    appInBackground = background;
    for (SusEngine e : liveEngines()) {
      e.post(() -> {
        if (e.backend == null) return;
        e.backend.setBackground(background);
        if (background && e.chatsLoaded) e.saveChatsNow(false); // the process may be killed from here on
        // Back in front: whatever the live stream missed (it may have been paused, or died without
        // noticing) shows up in the chat list, and catch-up brings it into held and open chats.
        if (!background && e.isReady() && e.chatsLoaded) e.refreshChats();
      });
    }
  }

  private static volatile boolean pushActive;

  /**
   * Google push reaches this device: while the app is in the background the live stream is
   * paused (after a short grace) and pushes wake the engine instead (see {@link SusFunctions.PushWake}).
   */
  public static void setPushActive (boolean active) {
    pushActive = active;
    for (SusEngine e : liveEngines()) {
      e.post(() -> {
        if (e.backend != null) e.backend.setPushActive(active);
      });
    }
  }

  /** The device switched networks: drop a possibly dead socket and reconnect now. */
  /**
   * The bubble's text width in monospace characters (the app measures it at the chat font size). When it changes, the
   * held messages with tables or code are shown again at the new width (Markdown renders them to fit).
   */
  public static void setMonoColumns (int columns) {
    if (!Markdown.setMonoColumns(columns)) return;
    for (SusEngine e : liveEngines()) e.post(e::renderMonoAgain);
  }

  /** How the app measures monospace lines (its paint changed): held tables and code are laid out again with it. */
  public static void setMonoMeasure (Markdown.MonoMeasure measure) {
    Markdown.setMonoMeasure(measure);
    for (SusEngine e : liveEngines()) e.post(e::renderMonoAgain);
  }

  private void renderMonoAgain () {
    for (ChatState c : chats.values()) {
      for (SusModel.MessageInfo m : new ArrayList<>(c.messages.values())) {
        if (m.text == null || !Markdown.hasMonoBlocks(m.text)) continue;
        for (TdApi.Message part : tdMessages(m)) emit(new TdApi.UpdateMessageContent(c.info.id, part.id, part.content));
      }
    }
  }

  /** A held message's text as written (markdown): what Copy gives for a reply with a table or code. Null when not held. */
  public static String sourceText (long chatId, long tdMessageId) {
    long id = TdFactory.toGatewayMessageId(tdMessageId);
    for (SusEngine e : liveEngines()) {
      // Read on the engine's thread (its maps are not shared); a Copy tap waits at most 300 ms.
      String[] out = new String[1];
      java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
      e.post(() -> {
        ChatState c = e.chats.get(chatId);
        SusModel.MessageInfo m = c != null ? c.messages.get(id) : null;
        if (m != null) out[0] = m.text;
        done.countDown();
      });
      try {
        if (done.await(300, java.util.concurrent.TimeUnit.MILLISECONDS) && out[0] != null) return out[0];
      } catch (InterruptedException ignored) {
        Thread.currentThread().interrupt();
      }
    }
    return null;
  }

  /** The card [cardId] as held on the bot message [tdMessageId] (or the newest that has it), null when none: a draft's Edit. */
  public static Card heldCard (long chatId, long tdMessageId, String cardId) {
    for (SusEngine e : liveEngines()) {
      Card[] out = new Card[1];
      java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
      e.post(() -> {
        SusModel.MessageInfo m = e.cardMessage(chatId, tdMessageId, cardId);
        if (m != null) out[0] = m.card;
        done.countDown();
      });
      try {
        if (done.await(300, java.util.concurrent.TimeUnit.MILLISECONDS) && out[0] != null) return out[0];
      } catch (InterruptedException ignored) {
        Thread.currentThread().interrupt();
      }
    }
    return null;
  }

  public static void onNetworkChanged () {
    for (SusEngine e : liveEngines()) {
      e.post(() -> {
        if (e.backend != null) e.backend.onNetworkChanged();
      });
    }
  }

  /**
   * Tests only: closes every engine still running in this JVM (as {@code TdApi.Close}). Engines of earlier tests share
   * the static notifier: one of them moved a local mute meant for the next test's engine (a CI flake).
   */
  static void closeAllForTest () throws InterruptedException {
    for (SusEngine e : liveEngines()) {
      java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
      e.post(() -> { e.logOut(null, false); done.countDown(); });
      done.await(5, java.util.concurrent.TimeUnit.SECONDS);
    }
  }

  private static List<SusEngine> liveEngines () {
    synchronized (live) {
      return new ArrayList<>(live);
    }
  }

  static void log (String format, Object... args) {
    try {
      logger.log(args.length == 0 ? format : String.format(java.util.Locale.ROOT, format, args));
    } catch (Throwable ignored) { }
  }

  private static final class Pending {
    final TdApi.Function<?> function;
    final Client.ResultHandler handler;
    final Client.ExceptionHandler exceptionHandler;

    Pending (TdApi.Function<?> function, Client.ResultHandler handler, Client.ExceptionHandler exceptionHandler) {
      this.function = function;
      this.handler = handler;
      this.exceptionHandler = exceptionHandler;
    }
  }

  private static final class ChatState {
    SusModel.ChatInfo info;
    final TreeMap<Long, SusModel.MessageInfo> messages = new TreeMap<>();
    /** All pages up to this gateway id have been read. Newer live updates may still have holes. */
    long historyThrough;
    boolean opened;
    boolean typing;
    /** Newest gateway message id already notified about (or known when the chat appeared). */
    long notifiedUpTo;
    /** Last message the notifier really posted (not merely marked as old news; a failed post is not counted). */
    long notifiedShown;
    /** A catch-up fetch is running ({@link CatchUp}); another one is wanted after it (a recheck: {@link #recheckAgain}). */
    boolean catchingUp, catchUpAgain, recheckAgain;
    /** The running catch-up: its cursor, the newest held when it started, and the ids its pages returned (CatchUp.gone). */
    long catchUpFrom, catchUpUpTo;
    final Set<Long> catchUpReturned = new HashSet<>();

    long lastGatewayId () {
      return messages.isEmpty() ? 0 : messages.lastKey();
    }

    /** Newest server message id known, also before the history is loaded (local bubbles sort after it). */
    long newestGatewayId () {
      return Math.max(lastGatewayId(), info.lastMessage != null ? info.lastMessage.id : 0);
    }
  }

  private final Client.ResultHandler updateHandler;
  private final Client.ExceptionHandler updateExceptionHandler;
  private final Client.ExceptionHandler defaultExceptionHandler;
  /**
   * One for all engines, like TDLib's receiver thread: Telegram X remembers the newest client's thread and crashes when an
   * answer comes on another one, and a closed engine still answers what was asked before, after the next one has started.
   */
  private static final ScheduledExecutorService thread = Executors.newSingleThreadScheduledExecutor(r -> {
    Thread t = new Thread(r, "TDLib thread");
    t.setDaemon(true);
    return t;
  });
  /** Closed for good: nothing new is taken, what is already queued still runs. */
  private volatile boolean ended;
  private final ExecutorService network = Executors.newCachedThreadPool(r -> {
    Thread t = new Thread(r, "Suslik network");
    t.setDaemon(true);
    return t;
  });

  private TdApi.AuthorizationState authState = new TdApi.AuthorizationStateWaitTdlibParameters();
  private SessionStore sessionStore;
  private File sessionDir;
  private final SusFiles files = new SusFiles();
  private SusModel.Session session;
  private SusBackend backend;
  private boolean closed;

  private final LinkedHashMap<Long, ChatState> chats = new LinkedHashMap<>();
  private final Set<Long> announcedChats = new HashSet<>();
  private boolean chatsLoaded;
  private boolean chatsLoading;
  /** A refresh was asked for while one was in flight (its answer may predate the reconnect). */
  private boolean refreshAgain;
  /** Messages being applied come from a catch-up: the chat row's unread count already has them. */
  private boolean applyingCatchUp;
  /** Push wakes that arrived before the session was restored (cold start). */
  private final List<Pending> waitingForReady = new ArrayList<>();
  /** Run after a chat list refresh that starts after they were added completes (success or not). */
  private final List<Runnable> afterNextRefresh = new ArrayList<>();

  // Notify after a cold start (feature notify.push): replies that arrived while the process was dead.

  /** Owner question: at most this many chats posted by one catch-up, newest first; the rest stay unread, silently. */
  static final int CATCH_UP_CHATS = 5;
  /** Owner question: a catch-up leaves a reply older than this many seconds unannounced (0: any age is announced). */
  static final long CATCH_UP_MAX_AGE_S = 0;
  /** Owner question: opening the app after a kill also announces the chats he isn't looking at (false: it stays quiet). */
  static final boolean CATCH_UP_ON_OPEN = false;

  /**
   * A push, a background fetch or a restart asked for the catch-up ({@link #announceUnread}); it stays asked until a
   * chat list succeeds with the owner known, so a failed list neither notifies nor uses it up.
   */
  private boolean catchUpPending = CATCH_UP_ON_OPEN;
  /** This process has done its catch-up: later pushes announce only what they name (a fetch always catches up). */
  private boolean caughtUp;
  /** The notifier's marks were checked against this session's owner (and seeded if they weren't his). */
  private boolean marksChecked;
  /** A chat list answer is being applied: its posts make one sound, the first ({@link #postReply}). */
  private boolean inListPass;
  private boolean listPassSounded;
  private SusException chatsLoadError;
  /** The chat list and recent messages kept on the phone (see {@link ChatStore}); the account's file. */
  private ChatStore chatStore = new ChatStore(null);
  /** What the file held at start, applied when the session is ready. */
  private ChatStore.Snapshot savedChats;
  /** Chats shown from the file that the server has not listed yet: their newest message there is old news too. */
  private final Set<Long> fromStore = new HashSet<>();
  /** The gateway's last folders view (its JSON), kept with the chats. */
  private String foldersJson;
  private boolean chatsSaveScheduled;
  private static volatile long chatsFreshAt;
  private static volatile boolean chatsFromStore;
  private final List<Pending> waitingForChats = new ArrayList<>();
  /** Asked before setTdlibParameters loaded the stored session (GetServerUrl): answered once it is loaded. */
  private final List<Pending> waitingForSession = new ArrayList<>();
  private final Set<String> loadChatsAnswered = new HashSet<>();
  private int sendingCounter;
  /** Outgoing messages not yet confirmed by the server, by client id (see {@link Outbox}, {@link SendRetry}). */
  private final LinkedHashMap<String, Outbox.Item> outbox = new LinkedHashMap<>();
  private Outbox outboxStore;
  /** Unsent composer text per chat (see {@link Drafts}); replaced by the account's file in setTdlibParameters. */
  private Drafts drafts = new Drafts(null);
  /** Pending comments on selected text per chat (see {@link TextComments}); the account's file, like drafts. */
  private TextComments comments = TextComments.current();
  /** Whether each chat's draft and comments are on the gateway yet (see {@link DraftSync}); the account's file. */
  private DraftSync draftSync = new DraftSync(null);
  /** Chats whose draft is on its way to the gateway now, and those changed again meanwhile. */
  private final java.util.Set<Long> draftsInFlight = new java.util.HashSet<>(), draftsAgain = new java.util.HashSet<>();
  /**
   * The connection whose `drafts` snapshot is in (null: none yet on this one). Nothing goes up before it: another
   * device may have changed a draft while this phone was away, and only the snapshot says so.
   */
  private SusBackend draftsSeenOn;
  /** Chats whose draft changed here and on another device: the other copy, until he picks (DraftConflicts). */
  private DraftConflicts draftConflicts = new DraftConflicts(null);
  /**
   * What another device's draft replaced here (text and comments), per chat, in memory: a composer whose text started
   * from that makes the phone's copy of a conflict from it, comments included. Gone with the next change made here.
   */
  private final Map<Long, Replaced> draftsReplaced = new HashMap<>();
  /** The last server draft (its signature) taken here per chat: the same one arriving again late is no conflict. */
  private final Map<Long, String> draftsTakenSig = new HashMap<>();
  /**
   * What this phone last sent per chat ({@link DraftSync#localKey}), in memory: its own event can come before the
   * answer that teaches the phone its device id, and must not count as another device's.
   */
  private final Map<Long, String> draftsSentKey = new HashMap<>();
  /** Chats sent from while two versions were kept: the empty saves that follow the send change nothing. */
  private final java.util.Set<Long> draftsSentOverConflict = new java.util.HashSet<>();

  private static final class Replaced {
    final TdApi.DraftMessage draft;
    final List<TextComments.Comment> comments;
    JSONObject theirs;

    Replaced (TdApi.DraftMessage draft, List<TextComments.Comment> comments, JSONObject theirs) {
      this.draft = draft;
      this.comments = comments;
      this.theirs = theirs;
    }
  }
  /** Chats the server left out of its list or says are deleted, still here for what is unsent in them. */
  private final java.util.Set<Long> unlisted = new java.util.HashSet<>();
  /** Chats he deleted here: a draft event or answer still on its way does not bring their text back. */
  private final java.util.Set<Long> deletedHere = new java.util.HashSet<>();

  public SusEngine (Client.ResultHandler updateHandler, Client.ExceptionHandler updateExceptionHandler, Client.ExceptionHandler defaultExceptionHandler) {
    this.updateHandler = updateHandler;
    this.updateExceptionHandler = updateExceptionHandler;
    this.defaultExceptionHandler = defaultExceptionHandler;
    synchronized (live) {
      live.add(this);
    }
    post(() -> {
      emit(new TdApi.UpdateOption("version", new TdApi.OptionValueString("suslik-1")));
      emit(new TdApi.UpdateOption("commit_hash", new TdApi.OptionValueString("suslik")));
      emit(new TdApi.UpdateAuthorizationState(authState));
      // Nothing to connect to before sign-in; otherwise the UI says "Starting up…" forever.
      emit(new TdApi.UpdateConnectionState(new TdApi.ConnectionStateReady()));
    });
  }

  // Threading

  private void post (Runnable r) {
    if (ended) return;
    thread.execute(() -> {
      try {
        r.run();
      } catch (Throwable t) {
        log("engine task failed: %s", t);
        if (defaultExceptionHandler != null) {
          defaultExceptionHandler.onException(t);
        }
      }
    });
  }

  private void postDelayed (Runnable r, long delayMs) {
    if (ended) return;
    thread.schedule(() -> post(r), delayMs, TimeUnit.MILLISECONDS);
  }

  /** Wraps a backend callback so that it runs on the engine thread. */
  private <T> SusBackend.Callback<T> onThread (SusBackend.Callback<T> callback) {
    return (result, error) -> post(() -> callback.onResult(result, error));
  }

  @Override
  public void send (TdApi.Function<?> function, Client.ResultHandler handler, Client.ExceptionHandler exceptionHandler) {
    if (function == null) {
      return;
    }
    if (SyncFunctions.isSync(function)) {
      TdApi.Object result = SyncFunctions.execute(function);
      post(() -> reply(new Pending(function, handler, exceptionHandler), result));
      return;
    }
    post(() -> handle(new Pending(function, handler, exceptionHandler)));
  }

  private void reply (Pending p, TdApi.Object result) {
    if (p.handler == null) {
      return;
    }
    try {
      p.handler.onResult(result);
    } catch (Throwable t) {
      Client.ExceptionHandler h = p.exceptionHandler != null ? p.exceptionHandler : defaultExceptionHandler;
      if (h != null) {
        try {
          h.onException(t);
        } catch (Throwable ignored) { }
      }
    }
  }

  private void emit (TdApi.Update update) {
    if (updateHandler == null) {
      return;
    }
    if (chatsLoaded && !(update instanceof TdApi.UpdateFile) && !(update instanceof TdApi.UpdateChatAction)) saveChatsSoon();
    try {
      updateHandler.onResult(update);
    } catch (Throwable t) {
      Client.ExceptionHandler h = updateExceptionHandler != null ? updateExceptionHandler : defaultExceptionHandler;
      if (h != null) {
        try {
          h.onException(t);
        } catch (Throwable ignored) { }
      }
    }
  }

  private static TdApi.Error unsupported (TdApi.Function<?> f) {
    return new TdApi.Error(SusFunctions.ERROR_UNSUPPORTED, SusFunctions.UNSUPPORTED_PREFIX + ": " + f.getClass().getSimpleName());
  }

  private static TdApi.Error notFound (String what) {
    return new TdApi.Error(404, what + " not found");
  }

  private static TdApi.Error toError (SusException e) {
    return new TdApi.Error(e.code, e.getMessage() != null ? e.getMessage() : PlainReason.FAILED);
  }

  private boolean isReady () {
    return authState instanceof TdApi.AuthorizationStateReady;
  }

  // Dispatch

  /** Transcript chats that live on the phone only (see LocalChats). */
  private final LocalChats localChats = new LocalChats();

  /**
   * Answered Ok with nothing done: housekeeping Telegram X sends on its own. A menu item must never reach one of these,
   * it would look as if it worked (MenuFunctionsTest fails when one does): make it work or hide the item.
   */
  static final Set<Integer> ACK_ONLY = new HashSet<>(java.util.Arrays.asList(
    TdApi.SetOption.CONSTRUCTOR,
    TdApi.SetNetworkType.CONSTRUCTOR,
    TdApi.SetLogStream.CONSTRUCTOR,
    TdApi.DisableProxy.CONSTRUCTOR,
    TdApi.SetPollAnswer.CONSTRUCTOR,
    TdApi.SetScopeNotificationSettings.CONSTRUCTOR,
    TdApi.RegisterDevice.CONSTRUCTOR,
    TdApi.SetUserPrivacySettingRules.CONSTRUCTOR,
    TdApi.OptimizeStorage.CONSTRUCTOR,
    TdApi.ClearRecentlyFoundChats.CONSTRUCTOR,
    TdApi.AddRecentlyFoundChat.CONSTRUCTOR,
    TdApi.RemoveRecentlyFoundChat.CONSTRUCTOR,
    TdApi.SendChatAction.CONSTRUCTOR,
    TdApi.ReadAllChatMentions.CONSTRUCTOR,
    TdApi.ReadAllChatReactions.CONSTRUCTOR,
    TdApi.SetBotUpdatesStatus.CONSTRUCTOR,
    TdApi.SetDefaultReactionType.CONSTRUCTOR,
    TdApi.SetFileGenerationProgress.CONSTRUCTOR,
    TdApi.WriteGeneratedFilePart.CONSTRUCTOR,
    TdApi.CancelDownloadFile.CONSTRUCTOR, // a file row's cancel: the download finishes anyway (Pause is not in the message menu)
    TdApi.AddFileToDownloads.CONSTRUCTOR,
    TdApi.CancelPreliminaryUploadFile.CONSTRUCTOR
  ));

  private void handle (Pending p) {
    TdApi.Function<?> f = p.function;
    if (closed && !(f instanceof TdApi.GetAuthorizationState)) {
      reply(p, new TdApi.Error(500, "Request aborted"));
      return;
    }
    if (f instanceof SusFunctions.PutLocalChat) {
      reply(p, localChats.put((SusFunctions.PutLocalChat) f, this::emit, AVATAR_EMOJI));
      return;
    }
    TdApi.Object local = localChats.handle(f);
    if (local != null) {
      reply(p, local);
      return;
    }
    if (ACK_ONLY.contains(f.getConstructor())) {
      reply(p, new TdApi.Ok());
      return;
    }
    switch (f.getConstructor()) {
      // Lifecycle and auth
      case TdApi.SetTdlibParameters.CONSTRUCTOR:
        setTdlibParameters(p, (TdApi.SetTdlibParameters) f);
        return;
      case TdApi.GetAuthorizationState.CONSTRUCTOR:
        reply(p, authState);
        return;
      case SusFunctions.Login.CONSTRUCTOR:
        login(p, (SusFunctions.Login) f);
        return;
      case SusFunctions.Pair.CONSTRUCTOR:
        pair(p, (SusFunctions.Pair) f);
        return;
      case SusFunctions.Passkey.CONSTRUCTOR:
        passkey(p, (SusFunctions.Passkey) f);
        return;
      case SusFunctions.GetMessageMarkdown.CONSTRUCTOR: {
        SusFunctions.GetMessageMarkdown g = (SusFunctions.GetMessageMarkdown) f;
        ChatState c = chats.get(g.chatId);
        java.util.TreeMap<Long, String> texts = new java.util.TreeMap<>();
        if (c != null) {
          for (long id : g.messageIds) {
            Outbox.Item unsent = outboxItem(g.chatId, id);
            if (unsent != null) {
              // Only the part that shows the text, so a selected album does not repeat it.
              if (!unsent.text.trim().isEmpty() && (unsent.parts.isEmpty() || unsent.last().id == id)) texts.put(id, unsent.text.trim());
              continue;
            }
            SusModel.MessageInfo m = c.messages.get(TdFactory.toGatewayMessageId(id));
            if (m != null && m.text != null && !m.text.trim().isEmpty()) texts.put(TdFactory.toTdMessageId(m.id), m.text.trim());
          }
        }
        reply(p, new TdApi.Text(String.join("\n\n", texts.values())));
        return;
      }
      case SusFunctions.Forward.CONSTRUCTOR:
        forward(p, (SusFunctions.Forward) f);
        return;
      case SusFunctions.EditLast.CONSTRUCTOR:
        editLast(p, ((SusFunctions.EditLast) f).chatId);
        return;
      case SusFunctions.SetFavourite.CONSTRUCTOR:
        setFavourite(p, (SusFunctions.SetFavourite) f);
        return;
      case SusFunctions.CommentsChanged.CONSTRUCTOR: {
        // Like a changed draft: the chat list's row and the chat's place in it.
        long chatId = ((SusFunctions.CommentsChanged) f).chatId;
        ChatState c = chats.get(chatId);
        if (c != null) emit(new TdApi.UpdateChatDraftMessage(chatId, drafts.get(chatId), positions(c)));
        if (c != null) {
          draftsReplaced.remove(chatId); // changed here on top of what came
          draftChanged(chatId);
        }
        reply(p, new TdApi.Ok());
        return;
      }
      case SusFunctions.QueueRequest.CONSTRUCTOR: {
        SusFunctions.QueueRequest q = (SusFunctions.QueueRequest) f;
        if (pendingChanges == null || !isReady()) {
          reply(p, new TdApi.Error(401, "Not signed in"));
          return;
        }
        List<PendingChanges.Change> list = new ArrayList<>();
        list.add(PendingChanges.Change.request(q.key, q.method, q.path, q.body, nowMs()));
        // Kept first, then answered: whoever asks next finds it waiting (the reply raced the queue before).
        for (PendingChanges.Change c : list) pendingChanges.put(c);
        reply(p, new TdApi.Ok()); // done at once on screen; the server gets it when it can
        sendChanges(list, error -> { });
        return;
      }
      case SusFunctions.PushWake.CONSTRUCTOR:
        pushWake(p, (SusFunctions.PushWake) f);
        return;
      case SusFunctions.ContinueChat.CONSTRUCTOR:
        continueChat(p, (SusFunctions.ContinueChat) f);
        return;
      case SusFunctions.CreateAddonChat.CONSTRUCTOR:
        createAddonChat(p, (SusFunctions.CreateAddonChat) f);
        return;
      case SusFunctions.OrganiserArchive.CONSTRUCTOR:
        organiserArchive(p, (SusFunctions.OrganiserArchive) f);
        return;
      case SusFunctions.WatchAgent.CONSTRUCTOR: {
        SusFunctions.WatchAgent watch = (SusFunctions.WatchAgent) f;
        if (isReady() && backend instanceof GatewayBackend) ((GatewayBackend) backend).watchAgent(watch);
        else watch.ended.run();
        reply(p, new TdApi.Ok());
        return;
      }
      case SusFunctions.Api.CONSTRUCTOR: {
        SusFunctions.Api a = (SusFunctions.Api) f;
        if ("local:cache-size".equals(a.path)) {
          reply(p, new TdApi.Text("{\"bytes\":" + dirSize(files.cacheDir()) + "}"));
          return;
        }
        if ("local:clear-cache".equals(a.path)) {
          clearDir(files.cacheDir());
          files.forgetDownloads();
          reply(p, new TdApi.Text("{}"));
          return;
        }
        if (backend == null || !isReady()) {
          reply(p, new TdApi.Error(401, "Not signed in"));
          return;
        }
        backend.request(a.method, a.path, a.body, a.idempotencyKey, onThread((json, error) -> reply(p, error == null ? new TdApi.Text(json)
          : a.errorBody ? new TdApi.Error(error.code, GatewayError.wire(error)) : toError(error))));
        return;
      }
      case SusFunctions.ApiGet.CONSTRUCTOR: {
        SusFunctions.ApiGet g = (SusFunctions.ApiGet) f;
        if (backend == null || !isReady()) {
          reply(p, new TdApi.Error(401, "Not signed in"));
          return;
        }
        backend.get(g.path, g.ifNoneMatch, onThread((answer, error) -> {
          if (error != null) {
            reply(p, toError(error));
            return;
          }
          try {
            org.json.JSONObject o = new org.json.JSONObject().put("status", answer.status)
              .put("etag", answer.etag != null ? answer.etag : org.json.JSONObject.NULL)
              .put("cacheControl", answer.cacheControl != null ? answer.cacheControl : org.json.JSONObject.NULL)
              .put("body", answer.body != null ? answer.body : org.json.JSONObject.NULL);
            reply(p, new TdApi.Text(o.toString()));
          } catch (org.json.JSONException e) {
            reply(p, new TdApi.Error(0, "Bad response: " + e.getMessage()));
          }
        }));
        return;
      }
      case SusFunctions.Fetch.CONSTRUCTOR: {
        SusFunctions.Fetch fetch = (SusFunctions.Fetch) f;
        if (backend == null || !isReady()) {
          reply(p, new TdApi.Error(401, GatewayError.wire(new SusException(401, "Not signed in"))));
          return;
        }
        backend.fetch(fetch.path, new java.io.File(fetch.dest), onThread((file, error) -> reply(p, error == null
          ? new TdApi.Text(file.getPath()) : new TdApi.Error(error.code, GatewayError.wire(error)))));
        return;
      }
      case SusFunctions.GetMessageTables.CONSTRUCTOR: {
        SusFunctions.GetMessageTables g = (SusFunctions.GetMessageTables) f;
        ChatState c = chats.get(g.chatId);
        SusModel.MessageInfo m = c != null ? c.messages.get(TdFactory.toGatewayMessageId(g.messageId)) : null;
        reply(p, new TdApi.Text(tablesJson(m != null ? m.text : "")));
        return;
      }
      case SusFunctions.GetServerUrl.CONSTRUCTOR:
        if (authState instanceof TdApi.AuthorizationStateWaitTdlibParameters) {
          // the stored session is not loaded yet (a cold start): "" here would read as "not signed in"
          waitingForSession.add(p);
          return;
        }
        reply(p, new TdApi.Text(session != null ? session.serverUrl : ""));
        return;
      case TdApi.LogOut.CONSTRUCTOR:
        logOut(p, true);
        return;
      case TdApi.Destroy.CONSTRUCTOR:
        logOut(p, true);
        return;
      case TdApi.Close.CONSTRUCTOR:
        logOut(p, false);
        return;
      case TdApi.SetAlarm.CONSTRUCTOR: {
        double seconds = ((TdApi.SetAlarm) f).seconds;
        if (seconds <= 0) {
          reply(p, new TdApi.Ok());
        } else {
          postDelayed(() -> reply(p, new TdApi.Ok()), (long) (seconds * 1000));
        }
        return;
      }
      case TdApi.SetAuthenticationPhoneNumber.CONSTRUCTOR:
      case TdApi.RequestQrCodeAuthentication.CONSTRUCTOR:
      case TdApi.CheckAuthenticationBotToken.CONSTRUCTOR:
        reply(p, new TdApi.Error(400, "Suslik signs in with the server password, not Telegram"));
        return;
      case TdApi.GetOption.CONSTRUCTOR:
        reply(p, option(((TdApi.GetOption) f).name));
        return;
      case TdApi.GetProxies.CONSTRUCTOR:
        reply(p, new TdApi.AddedProxies(new TdApi.AddedProxy[0]));
        return;
      case TdApi.GetApplicationConfig.CONSTRUCTOR:
        reply(p, new TdApi.JsonValueObject(new TdApi.JsonObjectMember[0]));
        return;
      case TdApi.GetScopeNotificationSettings.CONSTRUCTOR:
        reply(p, TdFactory.scopeNotificationSettings());
        return;
      case TdApi.GetRecentlyOpenedChats.CONSTRUCTOR:
      case TdApi.GetTopChats.CONSTRUCTOR:
      case TdApi.SearchChatsOnServer.CONSTRUCTOR:
      case TdApi.GetCreatedPublicChats.CONSTRUCTOR:
        reply(p, new TdApi.Chats(0, new long[0]));
        return;
      case TdApi.GetContacts.CONSTRUCTOR:
      case TdApi.SearchContacts.CONSTRUCTOR:
        reply(p, new TdApi.Users(0, new long[0]));
        return;
      case TdApi.GetChatSponsoredMessages.CONSTRUCTOR:
        reply(p, new TdApi.SponsoredMessages(new TdApi.SponsoredMessage[0], 0));
        return;

      // Users
      case TdApi.GetMe.CONSTRUCTOR:
        if (session == null) {
          reply(p, new TdApi.Error(401, "Unauthorized"));
        } else {
          reply(p, me());
        }
        return;
      case TdApi.GetUser.CONSTRUCTOR: {
        long userId = ((TdApi.GetUser) f).userId;
        TdApi.User user = user(userId);
        reply(p, user != null ? user : notFound("User"));
        return;
      }
      case TdApi.GetUserFullInfo.CONSTRUCTOR: {
        long userId = ((TdApi.GetUserFullInfo) f).userId;
        if (userId == TdFactory.MY_USER_ID && session != null) {
          reply(p, TdFactory.myFullInfo());
        } else {
          ChatState c = chats.get(userId);
          reply(p, c != null ? TdFactory.botFullInfo(c.info, session != null ? session.botName : "") : notFound("User"));
        }
        return;
      }

      // Chats
      case TdApi.SetChatDraftMessage.CONSTRUCTOR: {
        TdApi.SetChatDraftMessage d = (TdApi.SetChatDraftMessage) f;
        ChatState c = chats.get(d.chatId);
        if (c == null) {
          reply(p, notFound("Chat"));
          return;
        }
        if (!(d instanceof SusFunctions.SaveDraft) || composerSave(c, d.draftMessage, ((SusFunctions.SaveDraft) d).from)) setDraft(c, d.draftMessage);
        reply(p, new TdApi.Ok());
        return;
      }
      case SusFunctions.ResolveDraftConflict.CONSTRUCTOR:
        resolveDraftConflict(p, (SusFunctions.ResolveDraftConflict) f);
        return;
      case SusFunctions.DemoDraftVersions.CONSTRUCTOR:
        demoDraftVersions(p, (SusFunctions.DemoDraftVersions) f);
        return;
      case TdApi.LoadChats.CONSTRUCTOR:
        loadChats(p, ((TdApi.LoadChats) f).chatList);
        return;
      case TdApi.GetChats.CONSTRUCTOR:
        getChats(p, ((TdApi.GetChats) f).chatList, ((TdApi.GetChats) f).limit);
        return;
      case TdApi.GetChat.CONSTRUCTOR: {
        ChatState c = chats.get(((TdApi.GetChat) f).chatId);
        reply(p, c != null ? tdChat(c) : notFound("Chat"));
        return;
      }
      case TdApi.CreatePrivateChat.CONSTRUCTOR: {
        ChatState c = chats.get(((TdApi.CreatePrivateChat) f).userId);
        reply(p, c != null ? tdChat(c) : notFound("Chat"));
        return;
      }
      case TdApi.SearchChats.CONSTRUCTOR:
        searchChats(p, (TdApi.SearchChats) f);
        return;
      case TdApi.OpenChat.CONSTRUCTOR: {
        ChatState c = chats.get(((TdApi.OpenChat) f).chatId);
        if (c != null && isPeeking(c.info.id)) {
          // Open to look at, not to read (a folder suggestion's review): unread, notifications and the mark stay.
          log("open chat %d to look, not read", c.info.id);
          if (!c.messages.isEmpty()) catchUp(c, true);
        } else if (c != null) {
          c.opened = true;
          notifyChatRead(c.info.id);
          if (c.info.markedUnread) clearMarkedUnread(c); // opening a chat takes "Mark as unread" back
          // Held messages behind the chat row (a placeholder still "streaming", a reply that came while away), and the
          // newest ones again: an earlier reply may have got its files since (CatchUp.recheckCursor).
          if (!c.messages.isEmpty()) catchUp(c, true);
        }
        // Its background tasks as the gateway has them (running cards, Done/Failed rows), also after a restart.
        if (c != null && isReady()) refreshChatBackground(c.info.id);
        reply(p, c != null ? new TdApi.Ok() : notFound("Chat"));
        return;
      }
      case TdApi.CloseChat.CONSTRUCTOR: {
        // Telegram X sends closeChat once the last screen showing the chat goes away.
        ChatState c = chats.get(((TdApi.CloseChat) f).chatId);
        if (c != null) {
          c.opened = false;
        }
        reply(p, new TdApi.Ok());
        return;
      }
      case TdApi.ViewMessages.CONSTRUCTOR:
        viewMessages(p, (TdApi.ViewMessages) f);
        return;
      case TdApi.ToggleChatIsMarkedAsUnread.CONSTRUCTOR: {
        TdApi.ToggleChatIsMarkedAsUnread t = (TdApi.ToggleChatIsMarkedAsUnread) f;
        updateChatFlags(p, t.chatId, null, t.isMarkedAsUnread);
        return;
      }
      case TdApi.SetChatNotificationSettings.CONSTRUCTOR: {
        TdApi.SetChatNotificationSettings s = (TdApi.SetChatNotificationSettings) f;
        updateChatFlags(p, s.chatId, TdFactory.isMuted(s.notificationSettings), null);
        return;
      }
      case TdApi.SetPinnedChats.CONSTRUCTOR:
        setPinnedChats(p, (TdApi.SetPinnedChats) f);
        return;
      case SusFunctions.ChatAvatar.CONSTRUCTOR:
        chatAvatar(p, (SusFunctions.ChatAvatar) f);
        return;
      case SusFunctions.CreateChat.CONSTRUCTOR:
        createChat(p, (SusFunctions.CreateChat) f);
        return;
      case TdApi.SetChatTitle.CONSTRUCTOR: {
        TdApi.SetChatTitle t = (TdApi.SetChatTitle) f;
        updateChat(p, t.chatId, t.title, null, null);
        return;
      }
      case TdApi.AddChatToList.CONSTRUCTOR: {
        TdApi.AddChatToList a = (TdApi.AddChatToList) f;
        if (a.chatList instanceof TdApi.ChatListFolder) {
          int fid = ((TdApi.ChatListFolder) a.chatList).chatFolderId;
          if (folderOr(p, fid) == null) return;
          folderCall(p, "PUT", "/api/v1/folders/" + fid + "/chats/" + a.chatId, "{}", v -> reply(p, new TdApi.Ok()));
          return;
        }
        updateChat(p, a.chatId, null, a.chatList instanceof TdApi.ChatListArchive, null);
        return;
      }
      case TdApi.GetChatFolder.CONSTRUCTOR: {
        SusFolders.Folder fo = folderOr(p, ((TdApi.GetChatFolder) f).chatFolderId);
        if (fo != null) reply(p, SusFolders.folder(fo));
        return;
      }
      case TdApi.CreateChatFolder.CONSTRUCTOR:
        createFolder(p, ((TdApi.CreateChatFolder) f).folder);
        return;
      case TdApi.EditChatFolder.CONSTRUCTOR: {
        TdApi.EditChatFolder e = (TdApi.EditChatFolder) f;
        editFolder(p, e.chatFolderId, e.folder);
        return;
      }
      case TdApi.DeleteChatFolder.CONSTRUCTOR: {
        int fid = ((TdApi.DeleteChatFolder) f).chatFolderId;
        if (folderOr(p, fid) == null) return;
        folderCall(p, "DELETE", "/api/v1/folders/" + fid, null, v -> reply(p, new TdApi.Ok()));
        return;
      }
      case TdApi.ReorderChatFolders.CONSTRUCTOR: {
        org.json.JSONArray ids = new org.json.JSONArray();
        for (int id : ((TdApi.ReorderChatFolders) f).chatFolderIds) ids.put(id);
        folderCall(p, "POST", "/api/v1/folders/order", "{\"ids\":" + ids + "}", v -> reply(p, new TdApi.Ok()));
        return;
      }
      case TdApi.GetChatFolderChatsToLeave.CONSTRUCTOR:
        reply(p, new TdApi.Chats(0, new long[0]));
        return;
      case TdApi.GetChatFolderDefaultIconName.CONSTRUCTOR:
        reply(p, new TdApi.ChatFolderIcon("Custom"));
        return;
      case TdApi.GetRecommendedChatFolders.CONSTRUCTOR:
        reply(p, new TdApi.RecommendedChatFolders(new TdApi.RecommendedChatFolder[0]));
        return;
      case TdApi.ToggleChatIsPinned.CONSTRUCTOR: {
        TdApi.ToggleChatIsPinned t = (TdApi.ToggleChatIsPinned) f;
        setPin(p, t.chatId, t.isPinned);
        return;
      }
      case TdApi.DeleteChat.CONSTRUCTOR:
      case TdApi.DeleteChatHistory.CONSTRUCTOR: {
        long chatId = f instanceof TdApi.DeleteChat ? ((TdApi.DeleteChat) f).chatId : ((TdApi.DeleteChatHistory) f).chatId;
        boolean removeFromList = !(f instanceof TdApi.DeleteChatHistory) || ((TdApi.DeleteChatHistory) f).removeFromChatList;
        deleteChat(p, chatId, removeFromList);
        return;
      }
      case TdApi.GetChatPinnedMessage.CONSTRUCTOR:
        reply(p, notFound("Message"));
        return;

      // Messages
      case TdApi.GetChatHistory.CONSTRUCTOR:
        getChatHistory(p, (TdApi.GetChatHistory) f);
        return;
      case TdApi.GetMessage.CONSTRUCTOR: {
        TdApi.GetMessage g = (TdApi.GetMessage) f;
        TdApi.Message m = findMessage(g.chatId, g.messageId);
        if (m == null && chats.containsKey(g.chatId) && backend != null && g.messageId > 0) {
          // Not held (a draft's reply after a restart, asked for before the history loads): fetch it.
          fetchMessage(p, g.chatId, g.messageId);
          return;
        }
        reply(p, m != null ? m : notFound("Message"));
        return;
      }
      case TdApi.GetRepliedMessage.CONSTRUCTOR: {
        // A reply's header: the message it answers, fetched when not held (an old target, or after a restart).
        TdApi.GetRepliedMessage g = (TdApi.GetRepliedMessage) f;
        TdApi.Message m = findMessage(g.chatId, g.messageId);
        TdApi.MessageReplyToMessage r = m != null && m.replyTo instanceof TdApi.MessageReplyToMessage ? (TdApi.MessageReplyToMessage) m.replyTo : null;
        if (r == null || r.chatId != g.chatId) {
          reply(p, notFound("Message"));
          return;
        }
        TdApi.Message target = findMessage(r.chatId, r.messageId);
        if (target == null && backend != null && r.messageId > 0) {
          fetchMessage(p, r.chatId, r.messageId);
          return;
        }
        reply(p, target != null ? target : notFound("Message"));
        return;
      }
      case TdApi.GetMessageProperties.CONSTRUCTOR: {
        TdApi.GetMessageProperties g = (TdApi.GetMessageProperties) f;
        TdApi.Message m = findMessage(g.chatId, g.messageId);
        reply(p, m != null ? TdFactory.properties(m) : notFound("Message"));
        return;
      }
      case TdApi.GetMessageLocally.CONSTRUCTOR: {
        TdApi.GetMessageLocally g = (TdApi.GetMessageLocally) f;
        TdApi.Message m = findMessage(g.chatId, g.messageId);
        reply(p, m != null ? m : notFound("Message"));
        return;
      }
      case TdApi.GetMessages.CONSTRUCTOR: {
        TdApi.GetMessages g = (TdApi.GetMessages) f;
        TdApi.Message[] result = new TdApi.Message[g.messageIds.length];
        int count = 0;
        for (int i = 0; i < g.messageIds.length; i++) {
          result[i] = findMessage(g.chatId, g.messageIds[i]);
          if (result[i] != null) count++;
        }
        reply(p, new TdApi.Messages(count, result));
        return;
      }
      case TdApi.GetChatMessageCount.CONSTRUCTOR: {
        ChatState c = chats.get(((TdApi.GetChatMessageCount) f).chatId);
        reply(p, new TdApi.Count(c != null ? c.messages.size() : 0));
        return;
      }
      case TdApi.SearchChatMessages.CONSTRUCTOR: {
        TdApi.SearchChatMessages q = (TdApi.SearchChatMessages) f;
        if (q.filter != null && !(q.filter instanceof TdApi.SearchMessagesFilterEmpty) || q.fromMessageId != 0) {
          reply(p, new TdApi.FoundChatMessages(0, new TdApi.Message[0], 0));
          return;
        }
        searchMessages(q.query, q.chatId, q.limit, list -> reply(p, new TdApi.FoundChatMessages(list.length, list, 0)), p);
        return;
      }
      case TdApi.SearchMessages.CONSTRUCTOR: {
        TdApi.SearchMessages q = (TdApi.SearchMessages) f;
        if (q.offset != null && !q.offset.isEmpty() || q.filter != null && !(q.filter instanceof TdApi.SearchMessagesFilterEmpty)) {
          reply(p, new TdApi.FoundMessages(0, new TdApi.Message[0], ""));
          return;
        }
        searchMessages(q.query, 0, q.limit, list -> reply(p, new TdApi.FoundMessages(list.length, list, "")), p);
        return;
      }
      case TdApi.SendMessage.CONSTRUCTOR:
        sendMessage(p, (TdApi.SendMessage) f);
        return;
      case TdApi.SendMessageAlbum.CONSTRUCTOR:
        sendAlbum(p, (TdApi.SendMessageAlbum) f);
        return;
      case TdApi.ResendMessages.CONSTRUCTOR:
        resendMessages(p, (TdApi.ResendMessages) f);
        return;
      case TdApi.EditMessageText.CONSTRUCTOR: {
        TdApi.EditMessageText e = (TdApi.EditMessageText) f;
        TdApi.FormattedText text = e.inputMessageContent instanceof TdApi.InputMessageText ? ((TdApi.InputMessageText) e.inputMessageContent).text : null;
        editUnsent(p, e.chatId, e.messageId, text);
        return;
      }
      case TdApi.EditMessageCaption.CONSTRUCTOR: {
        TdApi.EditMessageCaption e = (TdApi.EditMessageCaption) f;
        editUnsent(p, e.chatId, e.messageId, e.caption);
        return;
      }

      // Files
      case TdApi.GetFile.CONSTRUCTOR: {
        SusFiles.Entry e = files.get(((TdApi.GetFile) f).fileId);
        reply(p, e != null ? files.td(e) : notFound("File"));
        return;
      }
      case TdApi.DownloadFile.CONSTRUCTOR:
        downloadFile(p, (TdApi.DownloadFile) f);
        return;
      case TdApi.PreliminaryUploadFile.CONSTRUCTOR:
        preliminaryUpload(p, (TdApi.PreliminaryUploadFile) f);
        return;
      case TdApi.FinishFileGeneration.CONSTRUCTOR: {
        TdApi.FinishFileGeneration g = (TdApi.FinishFileGeneration) f;
        SusFiles.Entry e = generations.remove(g.generationId);
        if (e != null && g.error == null && new File(e.localPath).isFile()) {
          files.markLocal(e, e.localPath);
          emitFile(e);
        }
        if (e != null) generatedSendFinished(g.generationId, e, g.error);
        reply(p, new TdApi.Ok());
        return;
      }
      case TdApi.DeleteFile.CONSTRUCTOR: {
        SusFiles.Entry e = files.get(((TdApi.DeleteFile) f).fileId);
        if (e == null) {
          reply(p, notFound("File"));
          return;
        }
        if (files.deleteCachedCopy(e)) emitFile(e);
        reply(p, new TdApi.Ok());
        return;
      }
      case TdApi.DeleteMessages.CONSTRUCTOR: {
        TdApi.DeleteMessages d = (TdApi.DeleteMessages) f;
        ChatState c = chats.get(d.chatId);
        boolean outboxChanged = false;
        for (long id : d.messageIds) {
          Outbox.Item unsent = outboxItem(d.chatId, id);
          if (unsent != null) {
            removeUnsent(unsent, id);
            outboxChanged = true;
          }
        }
        if (outboxChanged) saveOutbox();
        if (c != null) {
          java.util.LinkedHashSet<Long> gateway = new java.util.LinkedHashSet<>();
          for (long id : d.messageIds) {
            long gw = TdFactory.toGatewayMessageId(id);
            // Low bits at or above PENDING_ID_BASE: a message that never reached the server.
            if (id - TdFactory.toTdMessageId(gw) < TdFactory.PENDING_ID_BASE && c.messages.containsKey(gw)) {
              gateway.add(gw);
            }
          }
          removeMessages(c, d.messageIds, gateway);
          if (backend != null && !gateway.isEmpty()) {
            long[] ids = new long[gateway.size()];
            int k = 0;
            for (long id : gateway) ids[k++] = id;
            backend.deleteMessages(c.info.id, ids);
          }
        }
        reply(p, new TdApi.Ok());
        return;
      }
      case TdApi.GetCallbackQueryAnswer.CONSTRUCTOR:
        callbackAnswer(p, (TdApi.GetCallbackQueryAnswer) f);
        return;
      case SusFunctions.GetWidgetDocument.CONSTRUCTOR: {
        SusFunctions.GetWidgetDocument g = (SusFunctions.GetWidgetDocument) f;
        SusBackend b = backend;
        if (b == null) {
          reply(p, new TdApi.Error(401, "Not signed in"));
          return;
        }
        b.request("GET", "/api/v1/chats/" + g.chatId + "/widgets/" + urlPart(g.widgetId), null, onThread((result, error) ->
          reply(p, error != null ? toError(error) : new TdApi.Text(result))));
        return;
      }
      case SusFunctions.SendWidgetResult.CONSTRUCTOR: {
        SusFunctions.SendWidgetResult s = (SusFunctions.SendWidgetResult) f;
        SusBackend b = backend;
        if (b == null) {
          reply(p, new TdApi.Error(401, "Not signed in"));
          return;
        }
        org.json.JSONObject body = new org.json.JSONObject();
        try {
          body.put("clientId", s.clientId).put("text", s.text);
        } catch (org.json.JSONException e) {
          reply(p, new TdApi.Error(400, "Bad text"));
          return;
        }
        b.request("POST", "/api/v1/chats/" + s.chatId + "/widgets/" + urlPart(s.widgetId) + "/result", body.toString(), onThread((result, error) -> {
          if (error != null) {
            reply(p, toError(error));
            return;
          }
          applyCardResult(s.chatId, 0, result);
          reply(p, new TdApi.Ok());
        }));
        return;
      }
      case SusFunctions.AnswerCard.CONSTRUCTOR: {
        SusFunctions.AnswerCard a = (SusFunctions.AnswerCard) f;
        SusModel.MessageInfo m = cardMessage(a.chatId, a.messageId, a.cardId);
        if (m == null || backend == null) {
          reply(p, notFound("Card"));
          return;
        }
        try {
          answerCard(a.chatId, m, new org.json.JSONObject(a.body), error -> reply(p, error != null ? error : new TdApi.Ok()));
        } catch (org.json.JSONException e) {
          reply(p, new TdApi.Error(400, "Bad answer"));
        }
        return;
      }
      default:
        log("unsupported %s", f.getClass().getSimpleName());
        reply(p, unsupported(f));
    }
  }

  // Interactive cards (docs/API.md "Interactive cards"; Card, CardDraft, CardMarkup)

  static String alreadyAnswered () {
    return "Already answered";
  }

  /** The held bot message carrying card [cardId]: the one with [tdMessageId], else the newest that has it. */
  private SusModel.MessageInfo cardMessage (long chatId, long tdMessageId, String cardId) {
    ChatState c = chats.get(chatId);
    if (c == null || cardId == null) return null;
    SusModel.MessageInfo m = c.messages.get(TdFactory.toGatewayMessageId(tdMessageId));
    if (m != null && m.card != null && cardId.equals(m.card.id)) return m;
    for (SusModel.MessageInfo x : c.messages.descendingMap().values()) {
      if (x.card != null && cardId.equals(x.card.id)) return x;
    }
    return null;
  }

  /** A tap on a card's inline button (CardMarkup data "sk:<card>:o|x:<option>"): answers the card with that option. */
  private void callbackAnswer (Pending p, TdApi.GetCallbackQueryAnswer q) {
    byte[] data = q.payload instanceof TdApi.CallbackQueryPayloadData ? ((TdApi.CallbackQueryPayloadData) q.payload).data : null;
    String[] d = CardMarkup.parseData(data);
    SusModel.MessageInfo m = d != null ? cardMessage(q.chatId, q.messageId, d[0]) : null;
    if (m == null || backend == null) {
      reply(p, new TdApi.Error(400, "This button no longer works"));
      return;
    }
    if ("x".equals(d[1]) || m.card.answered()) {
      reply(p, new TdApi.CallbackQueryAnswer(alreadyAnswered(), false, ""));
      return;
    }
    CardDraft draft = new CardDraft(m.card);
    if (!draft.pick(d[2])) {
      reply(p, new TdApi.Error(400, "This button no longer works"));
      return;
    }
    answerCard(q.chatId, m, draft.answerBody(Card.ACTION_OPTION), error ->
      reply(p, error == null ? new TdApi.CallbackQueryAnswer("", false, "")
        : error.code == 409 ? new TdApi.CallbackQueryAnswer(alreadyAnswered(), false, "") : error));
  }

  interface CardDone {
    void done (TdApi.Error error);
  }

  /**
   * Posts an answer with a client id derived from the card and the answer ({@link CardDraft#clientId}): a retry after
   * a lost response, by this code or a second tap, is the same request to the gateway. Network failures and a
   * restarting gateway are retried (2, 4, 8 s); a 409 shows the card frozen with the answer that came first.
   */
  private void answerCard (long chatId, SusModel.MessageInfo m, org.json.JSONObject body, CardDone done) {
    String cardId = m.card.id;
    try {
      body.remove("clientId");
      body.put("clientId", CardDraft.clientId(cardId, body));
    } catch (org.json.JSONException ignored) { }
    String path;
    try {
      path = "/api/v1/chats/" + chatId + "/cards/" + java.net.URLEncoder.encode(cardId, "UTF-8") + "/answer";
    } catch (java.io.UnsupportedEncodingException e) {
      path = "/api/v1/chats/" + chatId + "/cards/" + cardId + "/answer";
    }
    postCardAnswer(chatId, m.id, path, body.toString(), 1, done);
  }

  private static String urlPart (String s) {
    try {
      return java.net.URLEncoder.encode(s, "UTF-8");
    } catch (java.io.UnsupportedEncodingException e) {
      return s;
    }
  }

  private void postCardAnswer (long chatId, long gatewayId, String path, String json, int attempt, CardDone done) {
    SusBackend b = backend;
    if (b == null) {
      done.done(new TdApi.Error(401, "Not signed in"));
      return;
    }
    b.request("POST", path, json, onThread((result, error) -> {
      if (error == null) {
        applyCardResult(chatId, gatewayId, result);
        done.done(null);
      } else if (error.code == 409) {
        applyCardResult(chatId, gatewayId, error.body);
        done.done(new TdApi.Error(409, alreadyAnswered()));
      } else if (SendRetry.isTransient(error.code) && attempt < CARD_ATTEMPTS) {
        log("card answer: attempt %d failed (%d), retrying", attempt, error.code);
        postDelayed(() -> postCardAnswer(chatId, gatewayId, path, json, attempt + 1, done), CARD_RETRY_MS << (attempt - 1));
      } else {
        done.done(toError(error));
      }
    }));
  }

  static final int CARD_ATTEMPTS = 4;
  static long CARD_RETRY_MS = 2_000;

  /** {card, message} (or a 409's {error, card}): the bot message gets the frozen card, the owner's answer is added. */
  private void applyCardResult (long chatId, long gatewayId, String json) {
    if (json == null || json.isEmpty()) return;
    org.json.JSONObject o;
    try {
      o = new org.json.JSONObject(json);
    } catch (org.json.JSONException e) {
      return;
    }
    ChatState c = chats.get(chatId);
    if (c == null) return;
    Card card = Card.parse(o.optJSONObject("card"));
    SusModel.MessageInfo held = c.messages.get(gatewayId);
    if (card != null && held != null && !CatchUp.sameCard(held.card, card)) {
      SusModel.MessageInfo copy = held.copy();
      copy.card = card;
      applyMessage(copy);
    }
    org.json.JSONObject answer = o.optJSONObject("message");
    if (answer != null) {
      try {
        SusModel.MessageInfo m = GatewayBackend.parseMessage(answer);
        if (m.chatId == 0) m.chatId = chatId;
        SusModel.MessageInfo existing = c.messages.get(m.id);
        if (existing == null || !CatchUp.sameContent(existing, m)) applyMessage(m);
      } catch (org.json.JSONException ignored) { }
    }
  }

  /** The gateway refuses a message longer than this (bridge.js sendTextOnce: 100 000 characters). */
  public static final int MAX_MESSAGE_CHARS = 100_000;

  private TdApi.OptionValue option (String name) {
    switch (name) {
      case "version":
        return new TdApi.OptionValueString("suslik-1");
      case "my_id":
        return session != null ? new TdApi.OptionValueInteger(TdFactory.MY_USER_ID) : new TdApi.OptionValueEmpty();
      case "unix_time":
        return new TdApi.OptionValueInteger(System.currentTimeMillis() / 1000L);
      case "message_text_length_max":
        return new TdApi.OptionValueInteger(MAX_MESSAGE_CHARS);
      case "message_caption_length_max":
        return new TdApi.OptionValueInteger(MAX_MESSAGE_CHARS);
      default:
        return new TdApi.OptionValueEmpty();
    }
  }

  // Auth

  private void setTdlibParameters (Pending p, TdApi.SetTdlibParameters params) {
    if (!(authState instanceof TdApi.AuthorizationStateWaitTdlibParameters)) {
      reply(p, new TdApi.Error(400, "Unexpected setTdlibParameters"));
      return;
    }
    File dir = new File(params.databaseDirectory != null && !params.databaseDirectory.isEmpty() ? params.databaseDirectory : ".");
    sessionDir = dir;
    sessionStore = new SessionStore(dir);
    session = sessionStore.load();
    outboxStore = new Outbox(dir);
    outbox.clear();
    pendingChanges = new PendingChanges(dir);
    PENDING = pendingChanges;
    drafts = new Drafts(dir);
    comments = new TextComments(dir);
    TextComments.install(comments);
    draftSync = new DraftSync(dir);
    draftConflicts = new DraftConflicts(dir);
    DraftConflicts.install(draftConflicts);
    draftsInFlight.clear();
    draftsAgain.clear();
    draftsReplaced.clear();
    draftsTakenSig.clear();
    draftsSentKey.clear();
    draftsSentOverConflict.clear();
    chatStore = new ChatStore(dir);
    savedChats = null;
    if (session != null) {
      long t0 = System.currentTimeMillis();
      savedChats = chatStore.load(ChatStore.account(session.serverUrl, session.token));
      if (savedChats != null) log("chats: %d restored from the phone (%d windows) in %d ms", savedChats.chats.size(), savedChats.windows.size(), System.currentTimeMillis() - t0);
      loadSavedWork();
    } else {
      outboxStore.clear();
      pendingChanges.clear();
      drafts.clear();
      comments.clear();
      draftSync.clear();
      draftConflicts.clear();
      chatStore.clear();
    }
    String filesDir = params.filesDirectory != null && !params.filesDirectory.isEmpty() ? params.filesDirectory : dir.getPath();
    files.setCacheDir(new File(filesDir, "suslik"));
    reply(p, new TdApi.Ok());
    if (session != null) {
      becomeReady();
      SusModel.Session started = session;
      if (backend != null) readAccount(backend, started, null); // a session saved before accounts were kept
    } else {
      setAuthState(new TdApi.AuthorizationStateWaitPhoneNumber());
    }
    List<Pending> woke = new ArrayList<>(waitingForSession);
    waitingForSession.clear();
    for (Pending w : woke) handle(w);
  }

  /** Reads the unsent work files of the signed-in account (at start, or after held work came back). */
  private void loadSavedWork () {
    drafts.load();
    if (!drafts.all().isEmpty()) log("drafts: %d restored", drafts.all().size());
    comments.load();
    if (comments.total() > 0) log("comments: %d restored", comments.total());
    draftSync.load(drafts, comments);
    draftConflicts.load(); // feature: chats.sync.drafts
    pendingChanges.load();
    if (!pendingChanges.isEmpty()) log("pins/stars: %d change(s) waiting for the server", pendingChanges.all().size());
    for (Outbox.Item item : outboxStore.load()) {
      outbox.put(item.clientId, item);
      sendingCounter = Math.max(sendingCounter, item.sendingId + Math.max(0, item.parts.size() - 1));
    }
    if (!outbox.isEmpty()) log("outbox: %d unsent message(s) restored", outbox.size());
  }

  /**
   * Reads `/me` for [s] once it is needed: the account name (held work is matched by it) and whose account it is
   * ({@link SignIn#owner}: the server's id and user id; queued recordings are matched by it). Saves them with the
   * session, publishes the sign-in again, then runs [then] (also when it can't be read).
   */
  private void readAccount (SusBackend b, SusModel.Session s, Runnable then) {
    if (s.account != null && !s.account.isEmpty() && s.owner != null && !s.owner.isEmpty()) {
      if (then != null) then.run();
      return;
    }
    ownerAskedAt = System.currentTimeMillis();
    b.request("GET", "/api/v1/me", null, onThread((text, error) -> {
      if (error == null && text != null) {
        try {
          org.json.JSONObject me = new org.json.JSONObject(text);
          String account = me.optString("account", "");
          if (!account.isEmpty()) s.account = account;
          org.json.JSONObject user = me.optJSONObject("user");
          org.json.JSONObject server = me.optJSONObject("server");
          org.json.JSONObject owner = me.optJSONObject("owner");
          String userId = user != null && user.has("id") && !user.isNull("id") ? String.valueOf(user.opt("id")) : "";
          String who = SignIn.owner(server != null ? server.optString("id", "") : "", s.serverUrl, userId);
          if (who != null) {
            s.owner = who;
            s.ownerLabel = SignIn.ownerLabel(s.serverUrl, owner != null ? owner.optString("name", "") : "");
          }
          if (session == s) {
            if (sessionStore != null && (!account.isEmpty() || who != null)) sessionStore.save(s);
            if (who != null && isReady()) {
              publishSignIn();
              ownerKnown();
            }
          }
        } catch (org.json.JSONException e) {
          log("cannot read the account: %s", e.getMessage());
        }
      }
      if (then != null) then.run();
    }));
  }

  /** When `/me` was last asked for this engine's session (0: never). */
  private long ownerAskedAt;
  /** How often a session with no known account may ask `/me` again (tests shorten it). */
  static volatile long ownerRecheckMs = 60_000L;

  /**
   * The app came to the front or the network is back: a session whose account isn't known yet asks `/me` again, at
   * most once a minute. Until then nothing that waits for its account (queued recordings) can go out.
   */
  public static void recheckOwner () {
    for (SusEngine e : liveEngines()) e.post(e::recheckOwnerNow);
  }

  private void recheckOwnerNow () {
    SusModel.Session s = session;
    SusBackend b = backend;
    if (s == null || b == null || !isReady() || (s.owner != null && !s.owner.isEmpty())) return;
    if (System.currentTimeMillis() - ownerAskedAt < ownerRecheckMs) return;
    readAccount(b, s, null);
  }

  private void ownerKnown () {
    // The marks and a catch-up waited for whose account this is: a fresh list does them now.
    if (chatsLoaded && (catchUpPending || !marksChecked)) refreshChats();
    Notifier n = notifier;
    if (n != null) {
      try {
        n.onOwnerKnown();
      } catch (Throwable t) {
        log("notifier failed: %s", t);
      }
    }
  }

  /**
   * The server ended this sign-in (401): unsent work is kept aside for the same account (HeldWork), not deleted, and
   * the app goes back to sign-in.
   */
  private void signInExpired () {
    if (session != null && sessionDir != null) {
      int held = HeldWork.hold(sessionDir, HeldWork.key(session.serverUrl, session.account));
      if (held > 0) log("sign-in ended: %d file(s) of unsent work kept for this account", held);
    }
    logOut(null, true);
  }

  private void setAuthState (TdApi.AuthorizationState state) {
    authState = state;
    emit(new TdApi.UpdateAuthorizationState(state));
  }

  private void login (Pending p, SusFunctions.Login login) {
    if (!(authState instanceof TdApi.AuthorizationStateWaitPhoneNumber)) {
      reply(p, new TdApi.Error(400, "Already signed in"));
      return;
    }
    String url = normalizeUrl(login.serverUrl);
    if (url.isEmpty()) {
      reply(p, new TdApi.Error(400, "Enter the server address"));
      return;
    }
    SusBackend candidate;
    try {
      candidate = backendFactory.create(url, null);
    } catch (Throwable t) {
      reply(p, new TdApi.Error(400, "Bad server address"));
      return;
    }
    candidate.login(login.username, login.password, login.totp, login.deviceName, onThread((s, error) -> {
      if (error != null) {
        candidate.close();
        reply(p, toError(error));
        return;
      }
      if (!(authState instanceof TdApi.AuthorizationStateWaitPhoneNumber)) {
        candidate.close();
        reply(p, new TdApi.Error(400, "Login no longer expected"));
        return;
      }
      signedIn(p, candidate, s, url);
    }));
  }

  /** The tail every sign-in shares: keep the session, store it, take the backend, answer Ok, go ready. */
  private void signedIn (Pending p, SusBackend candidate, SusModel.Session s, String url) {
    s.serverUrl = url;
    session = s;
    if (sessionStore != null) {
      sessionStore.save(s);
    }
    backend = candidate;
    // Whose sign-in this is, before anything is sent: the same account's held work comes back with it.
    readAccount(candidate, s, () -> {
      if (backend != candidate || session != s) {
        reply(p, new TdApi.Error(400, "Login no longer expected"));
        return;
      }
      int back = HeldWork.restore(sessionDir, HeldWork.key(s.serverUrl, s.account));
      if (back > 0) {
        log("signed in again: %d file(s) of unsent work back", back);
        loadSavedWork();
      }
      reply(p, new TdApi.Ok());
      becomeReady();
    });
  }

  private void pair (Pending p, SusFunctions.Pair f) {
    if (!(authState instanceof TdApi.AuthorizationStateWaitPhoneNumber)) {
      reply(p, SusPair.toError(SusPair.Failure.SIGNED_IN, null));
      return;
    }
    String url = normalizeUrl(f.serverUrl);
    if (url.isEmpty()) {
      reply(p, new TdApi.Error(400, "Enter the server address"));
      return;
    }
    SusBackend candidate;
    try {
      candidate = backendFactory.create(url, null);
    } catch (Throwable t) {
      reply(p, new TdApi.Error(400, "Bad server address"));
      return;
    }
    String deviceId = SusPair.deviceId(sessionDir != null ? sessionDir : new File("."));
    candidate.pair(f.code, f.deviceName, deviceId, onThread((s, error) -> {
      if (error != null) {
        candidate.close();
        reply(p, SusPair.toError(SusPair.classify(error), error));
        return;
      }
      if (!(authState instanceof TdApi.AuthorizationStateWaitPhoneNumber)) {
        candidate.close();
        reply(p, SusPair.toError(SusPair.Failure.SIGNED_IN, null));
        return;
      }
      signedIn(p, candidate, s, url);
    }));
  }

  private SusBackend passkeyBackend;

  private void passkey (Pending p, SusFunctions.Passkey k) {
    boolean registering = k.step == SusFunctions.Passkey.REGISTER_OPTIONS || k.step == SusFunctions.Passkey.REGISTER_VERIFY;
    if (registering) {
      if (!isReady() || backend == null) {
        reply(p, new TdApi.Error(401, "Sign in first"));
        return;
      }
      String path = k.step == SusFunctions.Passkey.REGISTER_OPTIONS ? "/api/v1/passkeys/register/options" : "/api/v1/passkeys/register/verify";
      String body = k.step == SusFunctions.Passkey.REGISTER_OPTIONS ? "{}" :
        "{\"requestId\":" + org.json.JSONObject.quote(k.requestId) + ",\"name\":" + org.json.JSONObject.quote(k.deviceName == null ? "Android" : k.deviceName) + ",\"response\":" + k.responseJson + "}";
      backend.postJson(path, body, onThread((json, error) -> {
        if (error != null) reply(p, toError(error));
        else reply(p, k.step == SusFunctions.Passkey.REGISTER_OPTIONS ? new TdApi.Text(json) : new TdApi.Ok());
      }));
      return;
    }
    if (!(authState instanceof TdApi.AuthorizationStateWaitPhoneNumber)) {
      reply(p, new TdApi.Error(400, "Already signed in"));
      return;
    }
    String url = normalizeUrl(k.serverUrl);
    if (k.step == SusFunctions.Passkey.LOGIN_OPTIONS) {
      SusBackend candidate;
      try {
        candidate = backendFactory.create(url, null);
      } catch (Throwable t) {
        reply(p, new TdApi.Error(400, "Bad server address"));
        return;
      }
      if (passkeyBackend != null) passkeyBackend.close();
      passkeyBackend = candidate;
      candidate.postJson("/api/v1/auth/passkey/options", "{}", onThread((json, error) -> {
        if (error != null) reply(p, toError(error));
        else reply(p, new TdApi.Text(json));
      }));
      return;
    }
    SusBackend candidate = passkeyBackend;
    if (candidate == null) {
      reply(p, new TdApi.Error(400, "Passkey request expired, try again"));
      return;
    }
    candidate.passkeyLogin(k.requestId, k.responseJson, k.deviceName, onThread((s, error) -> {
      if (error != null) {
        reply(p, toError(error));
        return;
      }
      if (!(authState instanceof TdApi.AuthorizationStateWaitPhoneNumber)) {
        reply(p, new TdApi.Error(400, "Login no longer expected"));
        return;
      }
      passkeyBackend = null;
      signedIn(p, candidate, s, url);
    }));
  }

  static String normalizeUrl (String url) {
    if (url == null) {
      return "";
    }
    String u = url.trim();
    if (u.isEmpty() || u.equalsIgnoreCase(FakeBackend.DEMO_URL)) {
      return u.toLowerCase(java.util.Locale.ROOT);
    }
    if (!u.startsWith("http://") && !u.startsWith("https://")) {
      u = "https://" + u;
    }
    while (u.endsWith("/")) {
      u = u.substring(0, u.length() - 1);
    }
    return u;
  }

  private static volatile SignIn current;

  /**
   * The sign-in as one whole (server, login, its id and whose account), or null when signed out. Read it once where
   * the server and the login are both needed: {@link #sessionServer} and {@link #sessionToken}, one after the other,
   * can be of two sign-ins.
   */
  public static SignIn signIn () {
    return current;
  }

  /** The signed-in gateway, or null when signed out. With the login too, read {@link #signIn} once. */
  public static String sessionServer () {
    SignIn s = current;
    return s != null ? s.server : null;
  }

  /** This device's login, or null when signed out. With the server too, read {@link #signIn} once. */
  public static String sessionToken () {
    SignIn s = current;
    return s != null ? s.token : null;
  }

  /** Makes this engine's session the published sign-in (at ready, and when `/me` named its account). */
  private void publishSignIn () {
    SusModel.Session s = session;
    if (s == null) return;
    java.util.List<Runnable> waiting;
    synchronized (signInWaiters) {
      current = new SignIn(s.serverUrl, s.token, s.owner, s.ownerLabel);
      waiting = new java.util.ArrayList<>(signInWaiters);
      signInWaiters.clear();
    }
    for (Runnable r : waiting) {
      try {
        r.run();
      } catch (Throwable t) {
        log("sign-in listener failed: %s", t);
      }
    }
  }

  private static final java.util.List<Runnable> signInWaiters = new java.util.ArrayList<>();

  /**
   * Runs [r] once, as soon as a sign-in is known: at once (on this thread) when one is published, else when the engine
   * publishes one (on the engine's thread). A cold start knows its sign-in only once the engine is ready (feature
   * deeplinks: a notification's tap waits for it rather than count as another sign-in's).
   */
  public static void onSignInPublished (Runnable r) {
    synchronized (signInWaiters) {
      if (current == null) {
        signInWaiters.add(r);
        return;
      }
    }
    r.run();
  }

  private void becomeReady () {
    publishSignIn();
    if (backend == null) {
      backend = backendFactory.create(session.serverUrl, session.token);
    }
    backend.setBackground(appInBackground);
    backend.setPushActive(pushActive);
    emit(new TdApi.UpdateOption("my_id", new TdApi.OptionValueInteger(TdFactory.MY_USER_ID)));
    // The gateway has no limit on pinned chats; Telegram X's selection bar would stop at its default of 5.
    emit(new TdApi.UpdateOption("pinned_chat_count_max", new TdApi.OptionValueInteger(1000)));
    emit(new TdApi.UpdateOption("pinned_archived_chat_count_max", new TdApi.OptionValueInteger(1000)));
    // One message is one message (owner: long ones were split): Telegram X cuts text at this option (its
    // default 4000), which it reads from updates only. The gateway takes up to MAX_MESSAGE_CHARS.
    emit(new TdApi.UpdateOption("message_text_length_max", new TdApi.OptionValueInteger(MAX_MESSAGE_CHARS)));
    emit(new TdApi.UpdateOption("message_caption_length_max", new TdApi.OptionValueInteger(MAX_MESSAGE_CHARS)));
    emit(new TdApi.UpdateUser(me()));
    emit(new TdApi.UpdateChatFolders(new TdApi.ChatFolderInfo[0], 0, false));
    emit(new TdApi.UpdateScopeNotificationSettings(new TdApi.NotificationSettingsScopePrivateChats(), TdFactory.scopeNotificationSettings()));
    emit(new TdApi.UpdateScopeNotificationSettings(new TdApi.NotificationSettingsScopeGroupChats(), TdFactory.scopeNotificationSettings()));
    emit(new TdApi.UpdateScopeNotificationSettings(new TdApi.NotificationSettingsScopeChannelChats(), TdFactory.scopeNotificationSettings()));
    setAuthState(new TdApi.AuthorizationStateReady());
    emit(new TdApi.UpdateConnectionState(new TdApi.ConnectionStateConnecting()));
    liveConnected = false;
    Notifier n = notifier;
    if (n != null) {
      try {
        n.onSignedIn();
        n.onConnectionState(false);
      } catch (Throwable t) {
        log("notifier failed: %s", t);
      }
    }
    restoreSavedChats();
    refreshChats();
    resumeOutbox();
    List<Pending> woke = new ArrayList<>(waitingForReady);
    waitingForReady.clear();
    for (Pending w : woke) handle(w);
    SusBackend b = backend;
    b.startEvents(new SusBackend.EventListener() {
      @Override
      public void onChatUpdated (SusModel.ChatInfo chat) {
        post(() -> { if (backend == b) applyListed(chat); });
      }

      @Override
      public void onChatDeleted (long chatId) {
        post(() -> { if (backend == b) chatMissing(chatId); });
      }

      @Override
      public void onFolders (String json) {
        SusFolders.View v = SusFolders.parse(json);
        if (v != null) post(() -> { if (backend == b) { foldersJson = json; applyFolders(v); } });
      }

      @Override
      public void onOrganiser (String json) {
        post(() -> {
          if (backend != b) return;
          applyOrganiser(json);
          organiserSeen();
        });
      }

      @Override
      public void onTidy (String json) {
        post(() -> { if (backend == b) applyTidy(json); });
      }

      @Override
      public void onMessage (SusModel.MessageInfo message) {
        if (message.fromBot) {
          // Content-free trace (no text), used by the emulator test to see replies arrive.
          log("bot message chat=%d id=%d streaming=%b len=%d", message.chatId, message.id, message.streaming, message.text != null ? message.text.length() : 0);
        }
        post(() -> {
          if (backend != b) return;
          ChatState c = chats.get(message.chatId);
          // A late streaming copy (or the gateway's paced reveal) after the finished text came by catch-up.
          if (c != null && CatchUp.stale(c.messages.get(message.id), message)) return;
          applyMessage(message);
        });
      }

      @Override
      public void onNotifyTest () {
        Notifier n = notifier;
        if (n != null) {
          try {
            n.onTestNotification("live connection");
          } catch (Throwable t) {
            log("notifier failed: %s", t);
          }
        }
      }

      @Override
      public void onInbox (String id) {
        Notifier n = notifier;
        if (n != null) {
          try {
            n.onInboxItem(id);
          } catch (Throwable t) {
            log("notifier failed: %s", t);
          }
        }
      }

      @Override
      public void onMessagesDeleted (long chatId, long[] gatewayIds) {
        post(() -> {
          if (backend != b) return;
          ChatState c = chats.get(chatId);
          if (c == null) return;
          List<Long> ids = new ArrayList<>();
          for (long id : gatewayIds) ids.add(id);
          removeMessages(c, null, ids);
        });
      }

      @Override
      public void onTyping (long chatId, boolean active) {
        post(() -> { if (backend == b) setTyping(chatId, active); });
      }

      @Override
      public void onPins (long[] chatIds) {
        post(() -> { if (backend == b) applyPins(chatIds); });
      }

      @Override
      public void onDraft (JSONObject draft) {
        post(() -> { if (backend == b) mergeDraft(draft, false); });
      }

      @Override
      public void onDrafts (JSONArray list) {
        post(() -> { if (backend == b) mergeDrafts(list); });
      }

      @Override
      public void onFavourite (long chatId, long messageId, boolean favourite, String entryJson) {
        post(() -> { if (backend == b) applyFavourite(chatId, messageId, favourite, entryJson); });
      }

      @Override
      public void onActivity (ThinkingSteps.Run run) {
        post(() -> { if (backend == b) applyActivity(run); });
      }

      @Override
      public void onBackground (BackgroundWork.Item item) {
        post(() -> { if (backend == b && BackgroundWork.update(item)) emitListLine(item.chatId); });
      }

      @Override
      public void onConnectionState (boolean connected) {
        post(() -> {
          if (backend != b) return;
          liveConnected = connected;
          if (!connected) draftsSeenOn = null; // feature: chats.sync.drafts: the next connection's snapshot first
          emit(new TdApi.UpdateConnectionState(connected ? new TdApi.ConnectionStateReady() : new TdApi.ConnectionStateConnecting()));
          Notifier n = notifier;
          if (n != null) {
            try {
              n.onConnectionState(connected);
            } catch (Throwable t) {
              log("notifier failed: %s", t);
            }
          }
          if (connected) {
            // Pins and stars made while offline first: the list fetched next shows them either way (applyChat).
            sendPendingChanges();
            // Drafts changed while offline go once the gateway's `drafts` snapshot is in (mergeDrafts).
            refreshChats();
            retryWaitingNow();
            refreshBackground();
          }
        });
      }

      @Override
      public void onBotStatus (boolean connected) {
        post(() -> { if (backend == b) setBotConnected(connected); });
      }

      @Override
      public void onLiveHello () {
        post(() -> { if (backend == b) dropStaleTurns(); });
      }

      @Override
      public void onLoggedOut () {
        post(() -> { if (backend == b) signInExpired(); });
      }
    });
  }

  // The chat organiser (core/SusOrganiser): the server's view on start and refresh, then its "organiser" event; the
  // chat list's pill, the review screen, the Archive's reasons and the chat menu's Keep visible read it from here.

  private static volatile SusOrganiser.View organiserView = SusOrganiser.EMPTY;
  private static final Set<Runnable> organiserListeners = new java.util.concurrent.CopyOnWriteArraySet<>();

  /** The organiser as the server last said it (EMPTY before it answers, or from a server without it). */
  public static SusOrganiser.View organiser () {
    return organiserView;
  }

  /** The archived chat's one-line reason from the organiser, or null. */
  public static String organiserReason (long chatId) {
    return organiserView.reason(chatId);
  }

  /** Called on the thread that brought the view (post to the UI). */
  public static void addOrganiserListener (Runnable l) {
    organiserListeners.add(l);
  }

  public static void removeOrganiserListener (Runnable l) {
    organiserListeners.remove(l);
  }

  /** A view from the event, a GET, or an approve, undo or keep answer (they return the view). */
  public static void applyOrganiser (String json) {
    SusOrganiser.View v = SusOrganiser.parse(json);
    if (v == null) return;
    setOrganiser(v);
  }

  /** The view shown now, without the server (the moment he presses Archive; put back when the call fails). */
  public static void setOrganiser (SusOrganiser.View v) {
    organiserView = v;
    log("organiser: enabled=%s approved=%s preview=%d note=%s reasons=%d keep=%d", v.enabled, v.approved,
      v.preview != null ? v.preview.items.size() : 0, v.note != null ? v.note.run : 0, v.reasons.size(), v.keepVisible.size());
    for (Runnable l : organiserListeners) {
      try {
        l.run();
      } catch (Throwable t) {
        log("organiser listener failed: %s", t);
      }
    }
  }

  private void refreshOrganiser () {
    SusBackend b = backend;
    if (b == null) return;
    b.request("GET", SusOrganiser.PATH, null, onThread((json, error) -> {
      if (backend != b) return;
      // An older server has no organiser (404): nothing shows.
      if (error != null) {
        log("organiser failed: %s", error.getMessage());
        return;
      }
      applyOrganiser(json);
      organiserSeen();
    }));
  }

  /** The organiser's archiving shown at once (core/ArchiveHold): chats held archived, or back after Undo. */
  private final ArchiveHold archiveHold = new ArchiveHold();

  /** [info] with the organiser's held archiving over it (the server's job has not finished with the chat). */
  private SusModel.ChatInfo withHeldArchive (SusModel.ChatInfo info) {
    Boolean held = archiveHold.over(info.id);
    if (held == null || held == info.archived) return info;
    SusModel.ChatInfo n = info.copy();
    n.archived = held;
    return n;
  }

  /** Chat lists asked for so far, and the one the hold waits for (after its job ended; -1: none). */
  private int listRequests;
  private int holdSettlesAfter = -1;

  /**
   * The organiser's view changed: when the job it shows has ended (or stopped), the chat list is fetched again, and
   * with it the held chats are let go (each to the server's word on it); one already on its way may be from before.
   */
  private void organiserSeen () {
    if (!archiveHold.active() || !archiveHold.onView(organiserView)) return;
    holdSettlesAfter = listRequests;
    if (chatsLoading) refreshAgain = true;
    else refreshChats();
  }

  /**
   * Archive on the organiser's review, Try again, or the Undo after it: the chats move on screen at once, then the call
   * goes; they stay so until the server's job ends (organiserSeen, or every chat archived on the server). A failed
   * call puts them back as the server has them.
   */
  private void organiserArchive (Pending p, SusFunctions.OrganiserArchive f) {
    SusBackend b = backend;
    if (b == null || !isReady()) {
      reply(p, new TdApi.Error(401, "Not signed in"));
      return;
    }
    java.util.Set<Long> ids;
    if (f.undo) {
      ids = archiveHold.undo();
    } else {
      List<Long> list = new ArrayList<>();
      if (f.chatIds != null) for (long id : f.chatIds) list.add(id);
      ids = archiveHold.archive(list, f.carryOn);
    }
    log("organiser: %s %d chat(s) on screen at once", f.undo ? "undo" : "archive", ids.size());
    for (Long id : ids) {
      ChatState c = chats.get(id);
      if (c != null) applyChat(c.info.copy());
    }
    b.request("POST", f.path, f.body, onThread((json, error) -> {
      if (backend != b) return;
      if (error != null) {
        log("organiser: %s refused: %s", f.undo ? "undo" : "archive", error.getMessage());
        releaseHold(archiveHold.cancel());
        reply(p, toError(error));
        return;
      }
      if (f.undo) releaseHold(archiveHold.cancel());
      else archiveHold.accepted();
      applyOrganiser(json);
      organiserSeen();
      reply(p, new TdApi.Text(json));
      if (archiveHold.active()) refreshOrganiser(); // an event newer than this answer may have come first
    }));
  }

  /**
   * The hold ends: each chat goes to the server's word on it (a chat it never archived comes back to the list), and
   * the chats that came back are named with why.
   */
  private void releaseHold (ArchiveHold.Release r) {
    if (r == null) return;
    java.util.Set<Long> ids = new java.util.LinkedHashSet<>(r.archived.keySet());
    ids.addAll(r.back);
    for (Long id : ids) {
      ChatState c = chats.get(id);
      Boolean said = r.archived.get(id);
      boolean archived = said != null ? said : !r.back.contains(id) && c != null && c.info.archived;
      if (c == null || c.info.archived == archived) continue;
      SusModel.ChatInfo n = c.info.copy();
      n.archived = archived;
      applyChat(n);
    }
    if (!archiveHold.settling()) holdSettlesAfter = -1;
    log("organiser: hold released (%d back%s)", r.back.size(), r.reason != null && !r.reason.isEmpty() ? ": " + r.reason : "");
    String text = ArchiveHold.backText(r);
    Notifier n = notifier;
    if (text != null && n != null) {
      try {
        n.onChangeRefused(ORGANISER_REFUSED, text);
      } catch (Throwable t) {
        log("notifier failed: %s", t);
      }
    }
    if (r.reason == null) refreshChats(); // after Undo or a failed call: what the server holds (a settled hold has it)
  }

  /** onChangeRefused's [what] when the organiser did not archive some chats he archived; the message says it all. */
  public static final String ORGANISER_REFUSED = "organiser";

  // Tidy up (core/Tidy): the server's view arrives as the "tidy" event; the app keeps it (its cache) and shows it.

  /** Listens to the "tidy" event's view (the whole view as JSON), on the engine's thread. */
  public interface TidyListener {
    void onTidy (String json);
  }

  private static final Set<TidyListener> tidyListeners = new java.util.concurrent.CopyOnWriteArraySet<>();

  public static void addTidyListener (TidyListener l) {
    tidyListeners.add(l);
  }

  public static void removeTidyListener (TidyListener l) {
    tidyListeners.remove(l);
  }

  private static void applyTidy (String json) {
    if (Tidy.parse(json) == null) return;
    log("tidy: view");
    for (TidyListener l : tidyListeners) {
      try {
        l.onTidy(json);
      } catch (Throwable t) {
        log("tidy listener failed: %s", t);
      }
    }
  }

  // A new chat's "continue there?" (Chat.continueHint): kept per chat, the open chat's bar follows it.
  private static final java.util.concurrent.ConcurrentHashMap<Long, Tidy.Hint> HINTS = new java.util.concurrent.ConcurrentHashMap<>();
  private static final Set<java.util.function.LongConsumer> hintListeners = new java.util.concurrent.CopyOnWriteArraySet<>();

  /** The chat's continueHint as the server last said it, or null. */
  public static Tidy.Hint chatContinueHint (long chatId) {
    return HINTS.get(chatId);
  }

  /** Called on the engine's thread with the chat whose hint came, changed or went. */
  public static void addHintListener (java.util.function.LongConsumer l) {
    hintListeners.add(l);
  }

  public static void removeHintListener (java.util.function.LongConsumer l) {
    hintListeners.remove(l);
  }

  private static void noteHint (SusModel.ChatInfo info) {
    Tidy.Hint was = info.continueHint != null ? HINTS.put(info.id, info.continueHint) : HINTS.remove(info.id);
    if (java.util.Objects.equals(was, info.continueHint)) return;
    for (java.util.function.LongConsumer l : hintListeners) {
      try {
        l.accept(info.id);
      } catch (Throwable t) {
        log("hint listener failed: %s", t);
      }
    }
  }

  // Tidy up in the background: the new chat a job is still making says so in the list ("summarising…").
  private static final java.util.concurrent.ConcurrentHashMap<Long, Tidy.Combining> COMBINING = new java.util.concurrent.ConcurrentHashMap<>();

  /** Chat.combining's words for the chat list ("summarising…"), or null when no job is making the chat. */
  public static String chatCombiningText (long chatId) {
    Tidy.Combining c = COMBINING.get(chatId);
    return c != null && !c.text.isEmpty() ? c.text : null;
  }

  /** Keeps the chat's "combining"; true when the list's line changes. */
  private static boolean noteCombining (SusModel.ChatInfo info) {
    Tidy.Combining was = info.combining != null ? COMBINING.put(info.id, info.combining) : COMBINING.remove(info.id);
    return !java.util.Objects.equals(was, info.combining);
  }

  private static volatile boolean liveConnected;

  /**
   * Whether the live connection (the gateway's event stream) is up now: while it is down nothing tells the app that a
   * Tidy up job moved on, so the Tidy screen asks every few seconds (Tidy.pollDelayMs).
   */
  public static boolean liveConnected () {
    return liveConnected;
  }

  private static volatile boolean botConnected = true;
  private static final java.util.Set<Runnable> botStatusListeners = new java.util.concurrent.CopyOnWriteArraySet<>();

  /**
   * Whether the gateway reports its bot connected (true until it says otherwise): with the live connection up and the
   * bot down, a chat's subtitle says "Bot offline" (ui/SusChatSubtitle), as the Mac's badge does.
   */
  public static boolean botConnected () {
    return botConnected;
  }

  /** Called on the engine's thread when [botConnected] changes. */
  public static void addBotStatusListener (Runnable r) {
    botStatusListeners.add(r);
  }

  public static void removeBotStatusListener (Runnable r) {
    botStatusListeners.remove(r);
  }

  static void setBotConnected (boolean connected) {
    if (botConnected == connected) return;
    botConnected = connected;
    log("bot %s", connected ? "connected" : "offline");
    for (Runnable r : botStatusListeners) {
      try {
        r.run();
      } catch (Throwable t) {
        log("bot status listener failed: %s", t);
      }
    }
  }

  private void logOut (Pending p, boolean forgetSession) {
    if (forgetSession) {
      current = null;
      BackgroundWork.clear();
    }
    if (authState instanceof TdApi.AuthorizationStateClosed) {
      if (p != null) reply(p, new TdApi.Ok());
      return;
    }
    if (forgetSession && isReady()) {
      setAuthState(new TdApi.AuthorizationStateLoggingOut());
    }
    SusBackend b = backend;
    backend = null;
    if (b != null) {
      if (forgetSession) {
        b.logout();
      }
      b.close();
    }
    if (forgetSession) {
      if (sessionStore != null) {
        sessionStore.clear();
      }
      outbox.clear();
      if (outboxStore != null) outboxStore.clear();
      if (pendingChanges != null) pendingChanges.clear();
      drafts.clear();
      comments.clear();
      draftSync.clear();
      draftConflicts.clear();
      draftsReplaced.clear();
      draftsTakenSig.clear();
      draftsSentKey.clear();
      draftsSentOverConflict.clear();
      chatStore.clear();
      chatsFreshAt = 0;
      session = null;
      Notifier n = notifier;
      if (n != null) {
        try {
          n.onSignedOut();
        } catch (Throwable t) {
          log("notifier failed: %s", t);
        }
      }
    }
    if (!forgetSession && session != null && chatsLoaded) saveChatsNow(true); // closing: written before the thread goes
    for (Pending w : waitingForSession) reply(w, new TdApi.Text(""));
    waitingForSession.clear();
    if (p != null) reply(p, new TdApi.Ok());
    setAuthState(new TdApi.AuthorizationStateClosing());
    closed = true;
    synchronized (live) {
      live.remove(this);
    }
    setAuthState(new TdApi.AuthorizationStateClosed());
    network.shutdown();
    ended = true;
  }

  // Users

  /** The owner's picture (Suslik's, written to a file by the app at start); null for none. */
  public static volatile String ownerPhotoPath;
  private SusFiles.Entry ownerPhoto;

  private TdApi.User me () {
    TdApi.User user = TdFactory.me(session.ownerName);
    String path = ownerPhotoPath;
    if (path != null && new java.io.File(path).isFile()) {
      if (ownerPhoto == null) ownerPhoto = files.forLocal(new java.io.File(path), "suslik.png", "image/png");
      TdApi.File f = files.td(ownerPhoto);
      user.profilePhoto = new TdApi.ProfilePhoto(1, f, f, null, false, false);
    }
    return user;
  }

  private TdApi.User user (long userId) {
    if (userId == TdFactory.MY_USER_ID) {
      return session != null ? me() : null;
    }
    ChatState c = chats.get(userId);
    return c != null ? botUser(c.info) : null;
  }

  // Chats

  private static final java.util.concurrent.ConcurrentHashMap<Long, String> AVATAR_EMOJI = new java.util.concurrent.ConcurrentHashMap<>();

  /** The emoji a chat's avatar shows until (or instead of) its picture, or null. */
  public static String avatarEmoji (long chatId) {
    return AVATAR_EMOJI.get(chatId);
  }

  private static final java.util.concurrent.ConcurrentHashMap<Long, String> ORIGIN = new java.util.concurrent.ConcurrentHashMap<>();
  private static final java.util.concurrent.ConcurrentHashMap<Long, java.util.List<String>> MEETINGS = new java.util.concurrent.ConcurrentHashMap<>();

  private static final java.util.concurrent.ConcurrentHashMap<Long, java.util.List<Long>> SOURCES = new java.util.concurrent.ConcurrentHashMap<>();

  /** The chats a chat was made from ("Chat about these"; empty for ordinary chats). */
  public static java.util.List<Long> chatSources (long chatId) {
    java.util.List<Long> s = SOURCES.get(chatId);
    return s != null ? s : java.util.Collections.emptyList();
  }

  /** The Meeting Sync recordings a chat discusses (empty for ordinary chats). */
  public static java.util.List<String> chatMeetings (long chatId) {
    java.util.List<String> m = MEETINGS.get(chatId);
    return m != null ? m : java.util.Collections.emptyList();
  }

  /** Where a chat came from: "app" for chats started in Suslik, "telegram" for the bot's Telegram sessions. */
  /** The main chat keeps its fixed picture (the gateway refuses to change it), so the menu does not offer to. */
  public static boolean chatHasFixedAvatar (long chatId) {
    return FIXED_AVATAR.contains(chatId);
  }

  private static final Set<Long> FIXED_AVATAR = java.util.concurrent.ConcurrentHashMap.newKeySet();

  private static void noteFixedAvatar (SusModel.ChatInfo info) {
    if (info.sessionKey != null && info.sessionKey.endsWith(":main")) FIXED_AVATAR.add(info.id);
  }

  /** Starred messages as the screens were last told ("chatId:gatewayId"), for the message menu's label. */
  private static final Set<String> FAVOURITE = java.util.concurrent.ConcurrentHashMap.newKeySet();

  static void noteFavourite (long chatId, long gatewayId, boolean favourite) {
    String key = chatId + ":" + gatewayId;
    if (favourite) FAVOURITE.add(key); else FAVOURITE.remove(key);
  }

  /** Whether the message with TdApi id [tdMessageId] (any of its parts) is starred. */
  public static boolean isFavourite (long chatId, long tdMessageId) {
    return FAVOURITE.contains(chatId + ":" + TdFactory.toGatewayMessageId(tdMessageId));
  }

  public static String chatOrigin (long chatId) {
    String o = ORIGIN.get(chatId);
    return o != null ? o : "app";
  }

  /** The avatar picture as TdApi files (downloaded like any other file), or null. */
  private TdApi.ChatPhotoInfo avatarPhoto (SusModel.ChatInfo info) {
    if (info.avatarFileId == null || info.avatarFileId.isEmpty()) return null;
    SusModel.AttachmentInfo a = new SusModel.AttachmentInfo();
    a.fileId = info.avatarFileId;
    a.name = "avatar-" + info.id + "-" + info.avatarVersion + ".png";
    a.mimeType = "image/png";
    TdApi.File f = files.td(files.forAttachment(a));
    return new TdApi.ChatPhotoInfo(f, f, null, false, false);
  }

  private TdApi.User botUser (SusModel.ChatInfo info) {
    TdApi.User user = TdFactory.botUser(info);
    TdApi.ChatPhotoInfo photo = avatarPhoto(info);
    if (photo != null) user.profilePhoto = new TdApi.ProfilePhoto(info.id * 1000L + info.avatarVersion, photo.small, photo.big, null, false, false);
    return user;
  }

  /** The chat's last message: the newest held, unless the chat row knows a newer one (catch-up pending). */
  private static SusModel.MessageInfo lastMessage (ChatState c) {
    SusModel.MessageInfo held = c.messages.isEmpty() ? null : c.messages.lastEntry().getValue();
    SusModel.MessageInfo row = c.info.lastMessage;
    return held == null || (row != null && row.id > held.id) ? row : held;
  }

  private TdApi.Chat tdChat (ChatState c) {
    SusModel.MessageInfo last = lastMessage(c);
    TdApi.Chat chat = TdFactory.chat(c.info, last != null ? tdMessage(last) : null);
    chat.photo = avatarPhoto(c.info);
    chat.lastReadOutboxMessageId = Long.MAX_VALUE >> 1; // the bot has always "read" everything
    chat.draftMessage = drafts.get(c.info.id);
    chat.positions = positions(c);
    return chat;
  }

  /** When the server last answered the chat list (ms; 0: not since this account signed in on this phone). */
  public static long chatsFreshAt () {
    return chatsFreshAt;
  }

  /** The chats on screen are the phone's copy: the server has not answered the list since the app started. */
  public static boolean chatsFromStore () {
    return chatsFromStore;
  }

  private static final long CHATS_SAVE_DELAY_MS = 8000;
  private final ExecutorService saver = Executors.newSingleThreadExecutor(r -> {
    Thread t = new Thread(r, "Suslik chats saver");
    t.setDaemon(true);
    return t;
  });

  /** The chats as the file had them, before the server answers: the list and recent history at once (also offline). */
  private void restoreSavedChats () {
    ChatStore.Snapshot s = savedChats;
    savedChats = null;
    if (s == null || !chats.isEmpty() || s.chats.isEmpty()) return;
    for (SusModel.ChatInfo info : s.chats) {
      applyChat(info);
      fromStore.add(info.id);
      ChatState c = chats.get(info.id);
      List<SusModel.MessageInfo> window = s.windows.get(info.id);
      if (c != null && window != null) for (SusModel.MessageInfo m : window) c.messages.put(m.id, m);
    }
    if (s.folders != null) {
      SusFolders.View v = SusFolders.parse(s.folders);
      if (v != null) {
        foldersJson = s.folders;
        applyFolders(v);
      }
    }
    chatsLoaded = true;
    chatsFromStore = true;
    chatsFreshAt = s.freshAt;
    emitUnreadCounts();
  }

  /** The chats or their messages changed: written a few seconds later (once for a burst). */
  private void saveChatsSoon () {
    if (chatsSaveScheduled || session == null) return;
    chatsSaveScheduled = true;
    postDelayed(() -> { if (chatsSaveScheduled) saveChatsNow(false); }, CHATS_SAVE_DELAY_MS);
  }

  /** Writes the chat list and the recent chats' newest messages ({@link ChatStore}); [sync]: before returning. */
  private void saveChatsNow (boolean sync) {
    chatsSaveScheduled = false;
    if (session == null || closed) return;
    List<ChatState> recent = new ArrayList<>(chats.values());
    recent.sort((a, b) -> Long.compare(order(b), order(a)));
    List<SusModel.ChatInfo> infos = new ArrayList<>();
    List<Long> ids = new ArrayList<>();
    Map<Long, java.util.Collection<SusModel.MessageInfo>> held = new HashMap<>();
    for (ChatState c : recent) {
      // A new chat with nothing in it yet is the server's to list, which it does from the first message on: one with
      // something unsent is kept here.
      if (c.info.lastMessage == null && c.messages.isEmpty() && !hasUnsent(c.info.id)) continue;
      infos.add(c.info);
      ids.add(c.info.id);
      if (!c.messages.isEmpty()) held.put(c.info.id, c.messages.values());
    }
    String json = ChatStore.encode(ChatStore.account(session.serverUrl, session.token), infos, ids, held, foldersJson, chatsFreshAt);
    ChatStore store = chatStore;
    try {
      java.util.concurrent.Future<?> done = saver.submit(() -> store.save(json));
      if (sync) done.get(5, TimeUnit.SECONDS);
    } catch (Exception e) {
      log("chats: not saved (%s)", e);
    }
  }

  private void refreshChats () {
    if (backend == null) {
      return;
    }
    if (chatsLoading) {
      refreshAgain = true;
      return;
    }
    chatsLoading = true;
    List<Runnable> after = new ArrayList<>(afterNextRefresh);
    afterNextRefresh.clear();
    SusBackend b = backend;
    int request = ++listRequests;
    b.listChats(onThread((list, error) -> {
      if (backend != b) return;
      inListPass = true;
      listPassSounded = false;
      try {
        applyChatList(list, error, after);
      } finally {
        inListPass = false;
      }
      // The first list asked for after the organiser's job ended settles its hold.
      if (error == null && holdSettlesAfter >= 0 && request > holdSettlesAfter) {
        holdSettlesAfter = -1;
        releaseHold(archiveHold.settled());
      }
    }));
  }

  /** The chat list's answer ([error] null: [list] is the server's), then [after]: the work that waited for it. */
  private void applyChatList (List<SusModel.ChatInfo> list, SusException error, List<Runnable> after) {
    chatsLoading = false;
    if (error != null) {
      log("listChats failed: %s", error.getMessage());
      chatsLoadError = error;
      if (error.code == 401) {
        signInExpired();
        return;
      }
    } else {
      chatsLoadError = null;
      chatsFreshAt = System.currentTimeMillis(); // before the updates below, which screens read it on
      chatsFromStore = false;
      String owner = session != null ? session.owner : null;
      boolean ownerKnown = owner != null && !owner.isEmpty();
      if (ownerKnown && !marksChecked) {
        marksChecked = true;
        seedMarks(list, owner);
      }
      Set<Long> seen = new HashSet<>();
      for (SusModel.ChatInfo chat : list) {
        seen.add(chat.id);
        ChatState held = chats.get(chat.id);
        if (held != null && fromStore.remove(chat.id) && chat.lastMessage != null) {
          // Shown from the phone's copy: what arrived since is as old as it would be on a start without one.
          held.notifiedUpTo = Math.max(held.notifiedUpTo, chat.lastMessage.id);
        }
        applyListed(chat);
      }
      fromStore.clear();
      saveChatsSoon();
      // A chat on screen after a reconnect or coming back: what changed in its newest messages meanwhile.
      for (ChatState c : chats.values()) {
        if (c.opened && !c.messages.isEmpty()) catchUp(c, true);
      }
      for (Long id : new ArrayList<>(chats.keySet())) {
        ChatState c = chats.get(id);
        // Drafts (new chats without messages) exist only here until their first message.
        if (!seen.contains(id) && (unlisted.contains(id) || !(c != null && c.info.lastMessage == null && c.messages.isEmpty()))) {
          chatMissing(id);
        }
      }
      moveLocalMutesToServer();
      refreshFolders();
      refreshOrganiser();
      emitUnreadCounts();
      if (catchUpPending && ownerKnown) {
        catchUpPending = false;
        caughtUp = true;
        announceUnread();
      }
    }
    chatsLoaded = true;
    List<Pending> waiting = new ArrayList<>(waitingForChats);
    waitingForChats.clear();
    for (Pending w : waiting) {
      handle(w);
    }
    for (Runnable r : after) r.run();
    if (!afterNextRefresh.isEmpty() || refreshAgain) { // a push or a reconnect came while this one was in flight
      refreshAgain = false;
      refreshChats();
    }
  }

  /**
   * A push said something happened (or a background fetch, or a restart: kinds "fetch" and "start"). The chat list
   * (with each chat's last message and read state) tells what: applyChat notifies new replies and clears notifications
   * read elsewhere, and chats deleted elsewhere disappear. A chat this process has only just learnt about (cold start)
   * treats its last message as old news, so the pushed message is notified here, and the first wake of a process (and
   * every fetch) also announces the other chats' replies that arrived while it was dead ({@link #announceUnread}).
   */
  private void pushWake (Pending p, SusFunctions.PushWake w) {
    if (!isReady()) {
      if (authState instanceof TdApi.AuthorizationStateWaitTdlibParameters) {
        waitingForReady.add(p); // becomeReady handles it
      } else {
        reply(p, new TdApi.Error(401, "Not signed in"));
      }
      return;
    }
    log("push wake kind=%s chat=%d message=%d", w.kind, w.chatId, w.messageId);
    // The periodic fetch (no push on this server) says nothing about what arrived: it always catches up.
    if (!caughtUp || "fetch".equals(w.kind)) catchUpPending = true;
    afterNextRefresh.add(() -> {
      if ("message".equals(w.kind)) {
        ChatState c = chats.get(w.chatId);
        SusModel.MessageInfo m = c != null ? c.info.lastMessage : null;
        if (m != null && m.fromBot && !m.streaming && m.id >= w.messageId) notifyPushed(c, m);
      }
      reply(p, new TdApi.Ok());
    });
    if (!chatsLoading) refreshChats();
  }

  /**
   * The catch-up after a process start, a cold push or a background fetch: every chat whose newest message is an
   * unread finished reply is announced (the notifier drops what it has notified), at most {@link #CATCH_UP_CHATS}
   * chats, newest first; the rest are only marked, so they stay unread without a later burst. Never while a Suslik
   * screen is in front: he is looking at the list.
   */
  private void announceUnread () {
    Notifier n = notifier;
    if (n == null || (!appInBackground && !CATCH_UP_ON_OPEN)) return;
    List<ChatState> news = new ArrayList<>();
    for (ChatState c : chats.values()) {
      SusModel.MessageInfo m = c.info.lastMessage;
      if (m != null && m.fromBot && !m.streaming) news.add(c);
    }
    // Message ids order messages within one chat only: across chats, by date (then chat id).
    news.sort((a, b) -> {
      int byDate = Long.compare(b.info.lastMessage.date, a.info.lastMessage.date);
      return byDate != 0 ? byDate : Long.compare(b.info.id, a.info.id);
    });
    long nowS = System.currentTimeMillis() / 1000;
    int posted = 0;
    Map<Long, Long> rest = new HashMap<>();
    for (ChatState c : news) {
      SusModel.MessageInfo m = c.info.lastMessage;
      if (posted < CATCH_UP_CHATS && !tooOld(m.date, nowS, CATCH_UP_MAX_AGE_S)) {
        if (notifyPushed(c, m)) posted++;
      } else if (!c.info.muted && m.id > c.info.lastReadId) {
        rest.put(c.info.id, TdFactory.toTdMessageId(m.id));
      }
    }
    if (rest.isEmpty()) return;
    try {
      n.markKnown(rest, null);
    } catch (Throwable t) {
      log("notifier failed: %s", t);
    }
  }

  /** Whether a reply of [dateS] is past the catch-up's age limit [maxAgeS] at [nowS] (0: no limit). */
  static boolean tooOld (long dateS, long nowS, long maxAgeS) {
    return maxAgeS > 0 && nowS - dateS > maxAgeS;
  }

  /**
   * The first list of a session whose owner's marks the notifier hasn't got (first sign-in, another account, an
   * upgrade): each chat's newest message, from the server's [list], is known, silently, before anything announces.
   */
  private void seedMarks (List<SusModel.ChatInfo> list, String owner) {
    Notifier n = notifier;
    if (n == null) return;
    try {
      if (n.marksFor(owner)) return;
      Map<Long, Long> newest = new HashMap<>();
      for (SusModel.ChatInfo chat : list) {
        if (chat.lastMessage != null) newest.put(chat.id, TdFactory.toTdMessageId(chat.lastMessage.id));
      }
      n.markKnown(newest, owner);
      log("notify: %d chat(s) known for a new account", newest.size());
    } catch (Throwable t) {
      log("notifier failed: %s", t);
    }
  }

  /** Like maybeNotify, for a reply a push or a catch-up announced (the notifier drops repeats). Returns whether posted. */
  private boolean notifyPushed (ChatState c, SusModel.MessageInfo m) {
    Notifier n = notifier;
    if (n == null || (c.opened && !appInBackground) || c.notifiedShown >= m.id) return false;
    // Muted, or read: on another device, or here (also offline: c.info has a read still waiting for the server, see
    // withPendingChat).
    if (c.info.muted || m.id <= c.info.lastReadId) return false;
    c.notifiedUpTo = Math.max(c.notifiedUpTo, m.id);
    String preview = notificationPreview(m);
    if (preview.isEmpty()) return false;
    if (!postReply(n, c, m, preview)) return false; // a post that failed is tried again by the next catch-up
    c.notifiedShown = m.id;
    return true;
  }

  /** Hands a reply to the notifier: one sound per chat list pass, the first post's; the others are silent. */
  private boolean postReply (Notifier n, ChatState c, SusModel.MessageInfo m, String preview) {
    boolean silent = inListPass && listPassSounded;
    boolean posted;
    try {
      posted = n.onBotMessage(c.info.id, TdFactory.chatTitle(c.info), session != null ? session.botName : "", preview, TdFactory.toTdMessageId(m.id), silent);
    } catch (Throwable t) {
      log("notifier failed: %s", t);
      return false;
    }
    if (posted && inListPass) listPassSounded = true;
    return posted;
  }

  private void applyChat (SusModel.ChatInfo info) {
    info = withHeldArchive(withPendingChat(withPendingPin(info)));
    ChatState c = chats.get(info.id);
    boolean background = BackgroundWork.setChatCount(info.id, info.backgroundRunning);
    if ((noteCombining(info) || background) && c != null) emitListLine(info.id);
    if (c == null) {
      c = new ChatState();
      c.info = info;
      chats.put(info.id, c);
      if (info.lastMessage != null) {
        info.lastMessage.chatId = info.id;
        // Whatever the chat already holds when it appears is old news, not a notification.
        c.notifiedUpTo = info.lastMessage.id;
      }
      if (info.avatarEmoji != null && !info.avatarEmoji.isEmpty()) AVATAR_EMOJI.put(info.id, info.avatarEmoji);
      noteFixedAvatar(info);
      if (info.origin != null) ORIGIN.put(info.id, info.origin);
      if (info.meetingIds != null && !info.meetingIds.isEmpty()) MEETINGS.put(info.id, new java.util.ArrayList<>(info.meetingIds));
      if (info.sourceChatIds != null && !info.sourceChatIds.isEmpty()) SOURCES.put(info.id, new java.util.ArrayList<>(info.sourceChatIds));
      noteHint(info);
      emit(new TdApi.UpdateUser(botUser(info)));
      emit(new TdApi.UpdateNewChat(tdChat(c)));
      announcedChats.add(info.id);
      return;
    }
    SusModel.ChatInfo old = c.info;
    c.info = info;
    if (info.lastMessage != null) {
      info.lastMessage.chatId = info.id;
    }
    if (CatchUp.needed(c.messages, info.lastMessage)) {
      // The live stream missed something in a chat whose messages are held (and maybe on screen):
      // fetch it and hand it on as ordinary updates, so an open chat updates in place. The newest held one gone from
      // the server (a missed messages.deleted) is only reached by a recheck, which then removes it.
      catchUp(c, CatchUp.newestGone(c.messages, info.lastMessage));
    }
    if (info.avatarEmoji != null && !info.avatarEmoji.isEmpty()) AVATAR_EMOJI.put(info.id, info.avatarEmoji);
    if (info.origin != null) ORIGIN.put(info.id, info.origin);
    if (info.meetingIds != null && !info.meetingIds.isEmpty()) MEETINGS.put(info.id, new java.util.ArrayList<>(info.meetingIds));
    if (info.sourceChatIds != null && !info.sourceChatIds.isEmpty()) SOURCES.put(info.id, new java.util.ArrayList<>(info.sourceChatIds));
    noteHint(info);
    boolean avatarChanged = !java.util.Objects.equals(old.avatarEmoji, info.avatarEmoji) || !java.util.Objects.equals(old.avatarCategory, info.avatarCategory)
      || !java.util.Objects.equals(old.avatarFileId, info.avatarFileId) || old.avatarVersion != info.avatarVersion;
    if (!TdFactory.chatTitle(old).equals(TdFactory.chatTitle(info)) || avatarChanged) {
      emit(new TdApi.UpdateUser(botUser(info)));
      emit(new TdApi.UpdateChatTitle(info.id, TdFactory.chatTitle(info)));
    }
    if (avatarChanged) {
      emit(new TdApi.UpdateChatAccentColors(info.id, TdFactory.accentFor(info), 0, null, -1, 0));
      emit(new TdApi.UpdateChatPhoto(info.id, avatarPhoto(info)));
    }
    if (old.archived != info.archived) {
      emit(new TdApi.UpdateChatPosition(info.id, new TdApi.ChatPosition(TdFactory.chatList(old), 0, false, null)));
      emit(new TdApi.UpdateChatAddedToList(info.id, TdFactory.chatList(info)));
      emit(new TdApi.UpdateChatRemovedFromList(info.id, TdFactory.chatList(old)));
      // Archived: out of its folder tabs too (unarchived: back, with emitPositions below).
      if (info.archived) for (SusFolders.Folder fo : folderView.of(info.id)) {
        emit(new TdApi.UpdateChatPosition(info.id, new TdApi.ChatPosition(new TdApi.ChatListFolder(fo.id), 0, false, null)));
      }
    }
    if (old.archived != info.archived || old.pinned != info.pinned || old.pinOrder != info.pinOrder || old.updatedAt != info.updatedAt) {
      emitPositions(c);
    }
    if (old.unreadCount != info.unreadCount || old.lastReadId != info.lastReadId) {
      emit(new TdApi.UpdateChatReadInbox(info.id, TdFactory.readUpToTdId(info.lastReadId), info.unreadCount));
    }
    if (old.markedUnread != info.markedUnread) {
      emit(new TdApi.UpdateChatIsMarkedAsUnread(info.id, info.markedUnread));
    }
    if (old.muted != info.muted) {
      emit(new TdApi.UpdateChatNotificationSettings(info.id, TdFactory.notificationSettings(info.muted)));
    }
    if (old.lastMessage == null || info.lastMessage == null || old.lastMessage.id != info.lastMessage.id) {
      emitLastMessage(c);
    }
    if (info.lastMessage != null && info.lastMessage.id > info.lastReadId) {
      // A reply that finished while the live stream was down shows up only here.
      maybeNotify(c, info.lastMessage);
    }
    if (info.lastReadId > old.lastReadId && c.notifiedUpTo > 0 && info.lastReadId >= c.notifiedUpTo) {
      notifyChatRead(info.id); // read on another device
    }
    if (old.archived != info.archived) emitUnreadCounts(); // the lists' counts, its folder tabs' too
  }

  /** Fetches what a held chat missed after {@link CatchUp#cursor} and applies it (see {@link CatchUp}). */
  private void catchUp (ChatState c) {
    catchUp(c, false);
  }

  /** [recheck]: also fetch the newest held messages again (see CatchUp.recheckCursor): a chat on screen or opened. */
  private void catchUp (ChatState c, boolean recheck) {
    if (backend == null) return;
    if (c.catchingUp) {
      c.catchUpAgain = true;
      c.recheckAgain |= recheck;
      return;
    }
    c.catchingUp = true;
    c.catchUpFrom = recheck ? CatchUp.recheckCursor(c.messages) : CatchUp.cursor(c.messages);
    c.catchUpUpTo = c.lastGatewayId();
    c.catchUpReturned.clear();
    catchUpPage(c, c.catchUpFrom, 0);
  }

  private void catchUpPage (ChatState c, long after, int page) {
    SusBackend b = backend;
    long chatId = c.info.id;
    b.historyAfter(chatId, after, CatchUp.PAGE, onThread((result, error) -> {
      if (backend != b || chats.get(chatId) != c) return;
      if (error != null) {
        // Left as is: the next chat list (reconnect, push, back in front) asks again.
        log("catch-up chat=%d failed: %s", chatId, error.getMessage());
        c.catchingUp = false;
        return;
      }
      if (result.gapBefore) {
        log("catch-up chat=%d: gap after %d, reloading from the head", chatId, after);
        dropWindow(c);
        return;
      }
      long next = after;
      List<SusModel.MessageInfo> apply = CatchUp.toApply(c.messages, result.messages);
      // A star set or taken off on another device while away: no change on screen, only the menu's label.
      for (SusModel.MessageInfo m : result.messages) {
        SusModel.MessageInfo held = c.messages.get(m.id);
        if (held != null && !apply.contains(m) && held.favourite != m.favourite && !m.streaming) {
          held.favourite = m.favourite;
          noteFavourite(chatId, m.id, m.favourite);
        }
      }
      log("catch-up chat=%d after=%d fetched=%d applied=%d", chatId, after, result.messages.size(), apply.size());
      applyingCatchUp = true;
      try {
        for (SusModel.MessageInfo m : apply) {
          m.chatId = chatId;
          applyMessage(m);
        }
      } finally {
        applyingCatchUp = false;
      }
      for (SusModel.MessageInfo m : result.messages) {
        next = Math.max(next, m.id);
        c.catchUpReturned.add(m.id);
      }
      if (result.hasMore) {
        if (page + 1 < CatchUp.MAX_PAGES && next > after) {
          catchUpPage(c, next, page + 1);
        } else {
          log("catch-up chat=%d: too far behind, reloading from the head", chatId);
          dropWindow(c);
        }
        return;
      }
      // Up to the head: what the server no longer returns in the fetched range was deleted or hidden there.
      List<Long> gone = CatchUp.gone(c.messages, c.catchUpFrom, c.catchUpUpTo, c.catchUpReturned);
      c.catchUpReturned.clear();
      if (!gone.isEmpty()) {
        log("catch-up chat=%d: %d gone on the server", chatId, gone.size());
        removeMessages(c, null, gone);
      }
      c.catchingUp = false;
      if (c.catchUpAgain) {
        boolean recheck = c.recheckAgain;
        c.catchUpAgain = false;
        c.recheckAgain = false;
        if (recheck) {
          if (!c.messages.isEmpty()) catchUp(c, true);
        } else if (CatchUp.needed(c.messages, c.info.lastMessage)) {
          catchUp(c, CatchUp.newestGone(c.messages, c.info.lastMessage));
        }
      }
    }));
  }

  /** Too far behind to catch up message by message: forget the held window; history loads afresh. */
  private void dropWindow (ChatState c) {
    c.messages.clear();
    c.historyThrough = 0;
    c.catchingUp = false;
    c.catchUpAgain = false;
    c.recheckAgain = false;
    c.catchUpReturned.clear();
    emitLastMessage(c);
  }

  /** Something typed here and not sent: a draft, comments, or a message still in the outbox. */
  private boolean hasUnsent (long chatId) {
    if (drafts.get(chatId) != null || comments.count(chatId) > 0 || draftConflicts.has(chatId)) return true;
    for (Outbox.Item item : outbox.values()) if (item.chatId == chatId) return true;
    return false;
  }

  /** Whether the chat is here and, as far as the phone knows, on the server. */
  private boolean onServer (long chatId) {
    return chats.containsKey(chatId) && !unlisted.contains(chatId);
  }

  /** The server listed or announced the chat: a draft that waited for it goes now. */
  private void applyListed (SusModel.ChatInfo info) {
    boolean back = !onServer(info.id);
    unlisted.remove(info.id);
    deletedHere.remove(info.id); // it really is back
    archiveHold.seen(info.id, info.archived); // the server's word, before the hold is laid over it
    applyChat(info);
    if (archiveHold.active()) releaseHold(archiveHold.onConfirmed());
    if (back) pushDraft(info.id);
  }

  /**
   * The server left the chat out of its list, or says it is deleted: neither deletes what is unsent in it. With
   * something unsent the chat stays in the list, so that can be found and used; it goes with a later list once
   * nothing is unsent, or when he deletes it here. An open one stays too: the composer saves its text on leaving.
   */
  private void chatMissing (long chatId) {
    ChatState c = chats.get(chatId);
    if (c != null && (c.opened || hasUnsent(chatId))) unlisted.add(chatId);
    else removeChat(chatId);
  }

  /** He deleted the chat here: what was typed in it and not sent goes with it. */
  private void forgetUnsent (long chatId) {
    drafts.remove(chatId);
    comments.removeChat(chatId);
    draftSync.remove(chatId);
    draftConflicts.remove(chatId);
    draftsReplaced.remove(chatId);
    draftsTakenSig.remove(chatId);
    draftsSentKey.remove(chatId);
    draftsSentOverConflict.remove(chatId);
  }

  /** Takes the chat off the lists. What was typed in it and not sent is not touched ({@link #forgetUnsent}). */
  private void removeChat (long chatId) {
    unlisted.remove(chatId);
    ChatState c = chats.remove(chatId);
    if (c == null) {
      return;
    }
    ThinkingSteps.forgetChat(chatId);
    BackgroundWork.forgetChat(chatId);
    emit(new TdApi.UpdateChatPosition(chatId, new TdApi.ChatPosition(TdFactory.chatList(c.info), 0, false, null)));
    emit(new TdApi.UpdateChatRemovedFromList(chatId, TdFactory.chatList(c.info)));
    for (SusFolders.Folder fo : folderView.of(chatId)) {
      emit(new TdApi.UpdateChatPosition(chatId, new TdApi.ChatPosition(new TdApi.ChatListFolder(fo.id), 0, false, null)));
    }
    emitUnreadCounts();
  }

  /** TDLib's order: newer activity first, where typing a draft counts as activity (its date). */
  private long order (ChatState c) {
    long base = TdFactory.order(c.info);
    int draftDate = Math.max(drafts.date(c.info.id), comments.date(c.info.id));
    if (draftDate == 0) return base;
    long time = Math.max(Math.max(c.info.updatedAt, draftDate), 1);
    return TdFactory.pinnedFirst(c.info, (time << 20) | (c.info.id & 0xFFFFF));
  }

  private TdApi.ChatPosition position (ChatState c) {
    return new TdApi.ChatPosition(TdFactory.chatList(c.info), order(c), c.info.pinned, null);
  }

  /**
   * The chat's place in its main or archive list and in every folder it is in (SusFolders). An archived chat is in no
   * folder tab (as on the Mac): the gateway's folders still list it, e.g. the chats Tidy up combined and archived.
   */
  private TdApi.ChatPosition[] positions (ChatState c) {
    List<SusFolders.Folder> in = c.info.archived ? java.util.Collections.emptyList() : folderView.of(c.info.id);
    TdApi.ChatPosition[] out = new TdApi.ChatPosition[1 + in.size()];
    out[0] = position(c);
    for (int i = 0; i < in.size(); i++) out[i + 1] = new TdApi.ChatPosition(new TdApi.ChatListFolder(in.get(i).id), order(c), false, null);
    return out;
  }

  private void emitPositions (ChatState c) {
    for (TdApi.ChatPosition pos : positions(c)) emit(new TdApi.UpdateChatPosition(c.info.id, pos));
  }

  // Folders (gateway src/folders.js, core/SusFolders): AI-built topic folders as Telegram X's folder tabs.

  private SusFolders.View folderView = SusFolders.EMPTY;
  private static volatile int folderSuggestions;

  /** How many folder suggestions wait for the owner (the folder tab's long-press menu shows them). */
  public static int folderSuggestionCount () {
    return folderSuggestions;
  }

  private static volatile String folderSuggestionKey = "";

  /** The waiting suggestions' ids, joined: the chat list's banner, once dismissed, stays hidden until this changes. */
  public static String folderSuggestionKey () {
    return folderSuggestionKey;
  }

  private void refreshFolders () {
    SusBackend b = backend;
    if (b == null) return;
    b.request("GET", "/api/v1/folders", null, onThread((json, error) -> {
      if (backend != b) return;
      if (error != null) {
        log("folders failed: %s", error.getMessage());
        return;
      }
      SusFolders.View v = SusFolders.parse(json);
      if (v != null) {
        foldersJson = json;
        applyFolders(v);
      }
    }));
  }

  /** A new view of the folders: the tabs, then each chat that came in or went out of one, then the counters. */
  private void applyFolders (SusFolders.View v) {
    SusFolders.View before = folderView;
    folderView = v;
    folderSuggestions = FolderReview.items(v.suggestions).size(); // as many as the rows the list shows
    StringBuilder key = new StringBuilder();
    for (SusFolders.Suggestion sg : v.suggestions) key.append(sg.id).append(',');
    folderSuggestionKey = key.toString();
    emit(new TdApi.UpdateChatFolders(SusFolders.infos(v), 0, false));
    for (SusFolders.Change ch : SusFolders.diff(before, v)) {
      ChatState c = chats.get(ch.chatId);
      if (c == null || c.info.archived) continue; // never in a folder tab
      emit(new TdApi.UpdateChatPosition(ch.chatId, new TdApi.ChatPosition(new TdApi.ChatListFolder(ch.folderId), ch.in ? order(c) : 0, false, null)));
    }
    emitUnreadCounts();
    log("folders: %d folders, %d suggestions", v.folders.size(), v.suggestions.size());
  }

  /** The folder from a Telegram X request, or an error reply. */
  private SusFolders.Folder folderOr (Pending p, int id) {
    SusFolders.Folder f = folderView.folder(id);
    if (f == null) reply(p, notFound("Chat folder"));
    return f;
  }

  /** Gateway call, then the folders as they now are, then {@code then} with them (on the engine thread). */
  private void folderCall (Pending p, String method, String path, String body, java.util.function.Consumer<SusFolders.View> then) {
    SusBackend b = backend;
    if (b == null || !isReady()) {
      reply(p, new TdApi.Error(401, "Not signed in"));
      return;
    }
    b.request(method, path, body, onThread((json, error) -> {
      if (backend != b) return;
      if (error != null) {
        reply(p, toError(error));
        return;
      }
      b.request("GET", "/api/v1/folders", null, onThread((view, err2) -> {
        SusFolders.View v = err2 == null ? SusFolders.parse(view) : null;
        if (v != null) {
          foldersJson = view;
          applyFolders(v);
        }
        then.accept(folderView);
      }));
    }));
  }

  private static String folderBody (TdApi.ChatFolder f) {
    String[] ne = SusFolders.split(f.name != null && f.name.text != null ? f.name.text.text : "");
    org.json.JSONObject o = new org.json.JSONObject();
    try {
      o.put("title", ne[1]);
      if (!ne[0].isEmpty()) o.put("emoji", ne[0]);
    } catch (org.json.JSONException ignored) { }
    return o.toString();
  }

  private void createFolder (Pending p, TdApi.ChatFolder f) {
    String body = folderBody(f);
    try {
      org.json.JSONObject o = new org.json.JSONObject(body);
      org.json.JSONArray ids = new org.json.JSONArray();
      for (long id : f.includedChatIds) ids.put(id);
      o.put("chatIds", ids);
      body = o.toString();
    } catch (org.json.JSONException ignored) { }
    SusBackend b = backend;
    if (b == null || !isReady()) {
      reply(p, new TdApi.Error(401, "Not signed in"));
      return;
    }
    b.request("POST", "/api/v1/folders", body, onThread((json, error) -> {
      if (error != null) {
        reply(p, toError(error));
        return;
      }
      int id;
      try {
        id = new org.json.JSONObject(json).getInt("id");
      } catch (org.json.JSONException e) {
        reply(p, new TdApi.Error(500, "Bad folder answer"));
        return;
      }
      folderCall(p, "GET", "/api/v1/folders", null, v -> {
        SusFolders.Folder made = v.folder(id);
        reply(p, made != null ? SusFolders.info(made) : notFound("Chat folder"));
      });
    }));
  }

  /** Telegram X's folder editor: the name, then the chats it now includes (added and removed one by one). */
  private void editFolder (Pending p, int id, TdApi.ChatFolder f) {
    SusFolders.Folder cur = folderOr(p, id);
    if (cur == null) return;
    long[][] edit = SusFolders.membershipEdit(cur, f.includedChatIds);
    List<String[]> calls = new ArrayList<>();
    calls.add(new String[] {"PATCH", "/api/v1/folders/" + id, folderBody(f)});
    for (long c : edit[0]) calls.add(new String[] {"PUT", "/api/v1/folders/" + id + "/chats/" + c, "{}"});
    for (long c : edit[1]) calls.add(new String[] {"DELETE", "/api/v1/folders/" + id + "/chats/" + c, null});
    runFolderCalls(p, calls, 0, () -> folderCall(p, "GET", "/api/v1/folders", null, v -> {
      SusFolders.Folder now = v.folder(id);
      reply(p, now != null ? SusFolders.info(now) : notFound("Chat folder"));
    }));
  }

  private void runFolderCalls (Pending p, List<String[]> calls, int i, Runnable done) {
    if (i >= calls.size()) {
      done.run();
      return;
    }
    SusBackend b = backend;
    if (b == null) {
      reply(p, new TdApi.Error(401, "Not signed in"));
      return;
    }
    String[] c = calls.get(i);
    b.request(c[0], c[1], c[2], onThread((json, error) -> {
      if (error != null) {
        reply(p, toError(error));
        return;
      }
      runFolderCalls(p, calls, i + 1, done);
    }));
  }

  /** setChatDraftMessage: kept on the phone, announced like TDLib (with the chat's new position) when it changed. */
  private void setDraft (ChatState c, TdApi.DraftMessage draft) {
    // A reply bar on a message of this chat named as "external" (Telegram X does so at times) is the same reply.
    if (draft != null && draft.replyTo instanceof TdApi.InputMessageReplyToExternalMessage
      && ((TdApi.InputMessageReplyToExternalMessage) draft.replyTo).chatId == c.info.id) {
      TdApi.InputMessageReplyToExternalMessage x = (TdApi.InputMessageReplyToExternalMessage) draft.replyTo;
      draft = new TdApi.DraftMessage(new TdApi.InputMessageReplyToMessage(x.messageId, x.quote, x.checklistTaskId, x.pollOptionId),
        draft.date, draft.content, draft.effectId, draft.suggestedPostInfo);
    }
    if (!drafts.set(c.info.id, draft)) return;
    draftsReplaced.remove(c.info.id); // feature: chats.sync.drafts: changed here on top of what came
    emit(new TdApi.UpdateChatDraftMessage(c.info.id, drafts.get(c.info.id), positions(c)));
    draftChanged(c.info.id);
  }

  // The chat's draft and pending comments are the gateway's (DraftSync; docs/API.md "Drafts"): a change made here goes
  // up at once with when it was made; one from another device comes as a `draft` event (and every draft as the
  // `drafts` snapshot on each connect). With nothing unsent here the newest change wins. No network: it waits on disk
  // and goes on reconnect, once that connection's snapshot is in (draftsSeenOn). A chat changed here and on another
  // device since the last sync keeps both copies until he picks one (mergeUnsent, DraftConflicts, DraftVersions);
  // content decides that, never clocks. The composer itself decides whether to show another device's draft while it is
  // being edited (MessagesController.onChatDraftMessageChanged): it keeps its own text then and saves it with the draft
  // it started from, so the engine keeps both (composerSave).

  /** The draft or comments of [chatId] changed here: stamp it now and send it. */
  private void draftChanged (long chatId) {
    if (draftsSentOverConflict.contains(chatId)) {
      // Sent while two versions were kept: the field emptied by that send changes nothing (the other copy is the
      // server's draft and stays). Anything typed afterwards is a change like any other.
      if (localKey(chatId).isEmpty()) return;
      draftsSentOverConflict.remove(chatId);
    }
    draftSync.changed(chatId, nowMs());
    pushDraft(chatId);
  }

  /** {@link DraftSync#localKey} of what is here for the chat. */
  private String localKey (long chatId) {
    return DraftSync.localKey(drafts.get(chatId), comments.list(chatId));
  }

  /** Changes made while offline (or before sync), after a reconnect. */
  private void sendPendingDrafts () {
    for (long chatId : draftSync.dirtyChats()) pushDraft(chatId);
  }

  /** Sends the chat's draft as it is now (one request per chat at a time; a change meanwhile goes right after). */
  private void pushDraft (long chatId) {
    SusBackend b = backend;
    if (b == null || deletedHere.contains(chatId) || !draftSync.dirty(chatId) || !onServer(chatId)) return; // applyListed sends it once the chat is listed
    if (draftsSeenOn != b) return; // mergeDrafts sends it once this connection's snapshot is in
    if (draftConflicts.has(chatId)) return; // two versions: nothing goes until he picks one
    if (draftsInFlight.contains(chatId)) {
      draftsAgain.add(chatId);
      return;
    }
    long at = draftSync.at(chatId);
    JSONObject body;
    try {
      body = DraftSync.body(drafts.get(chatId), comments.list(chatId), at);
    } catch (JSONException e) {
      log("drafts: cannot write chat %d: %s", chatId, e.getMessage());
      return;
    }
    draftsInFlight.add(chatId);
    draftsSentKey.put(chatId, localKey(chatId));
    String path = "/api/v1/drafts/" + chatId;
    SusBackend.Callback<String> done = onThread((json, error) -> {
      draftsInFlight.remove(chatId);
      if (backend != b) return;
      if (error != null && error.code == 0) {
        draftsAgain.remove(chatId); // waits for the reconnect
        return;
      }
      if (error != null) {
        log("drafts: chat %d refused (%d %s)", chatId, error.code, error.getMessage());
        // 404: the server does not have the chat (now); the change is not on it and keeps waiting.
        if (error.code != 404 && draftSync.at(chatId) == at) draftSync.drop(chatId);
      } else {
        try {
          JSONObject answer = new JSONObject(json);
          JSONObject held = answer.optJSONObject("draft");
          if (held == null || answer.optBoolean("changed", true)) {
            if (held != null) draftSync.learnDevice(held.optLong("deviceId")); // ours now: the server says whose that is
            if (draftSync.at(chatId) == at) draftSync.synced(chatId, at, DraftSync.signature(held));
          } else if (draftSync.at(chatId) == at) {
            // Not taken: the same content, or another draft holds there. That draft is weighed against what is unsent
            // here before anything counts as synced (mergeDraft).
            mergeDraft(held, true);
          }
        } catch (JSONException e) {
          log("drafts: bad answer for chat %d", chatId);
        }
      }
      if (draftsAgain.remove(chatId)) pushDraft(chatId);
    });
    if (body == null) b.request("DELETE", path + "?at=" + at, null, done);
    else b.request("PUT", path, body.toString(), done);
  }

  /** The gateway's every draft (on connect): each merged; a chat with a draft only here sends it (first run too). */
  private void mergeDrafts (JSONArray list) {
    draftsSeenOn = backend;
    draftSync.markKnown();
    java.util.Set<Long> named = new java.util.HashSet<>();
    for (int i = 0; i < list.length(); i++) {
      JSONObject d = list.optJSONObject(i);
      if (d == null) continue;
      named.add(d.optLong("chatId"));
      mergeDraft(d, true);
    }
    for (long chatId : DraftSync.localChats(drafts, comments)) {
      if (named.contains(chatId)) continue;
      if (!draftSync.dirty(chatId)) draftSync.changed(chatId, Math.max(1, draftSync.at(chatId)));
    }
    sendPendingDrafts(); // what changed here while away, now that the server's are known
  }

  /**
   * One draft as the gateway holds it. Nothing unsent here: newer than this phone's (or cleared later than it changed
   * here), it replaces the chat's draft and comments here; older, ours goes up again (the gateway keeps the newer).
   * Stamped in the same millisecond as the change here the server acknowledged but with other content, it is another
   * device's: the gateway takes the later write on a tie, so it holds there and is taken here too
   * (DraftSync.tieFromElsewhere). Something unsent here: {@link #mergeUnsent}, where content decides, never clocks.
   * [snapshot]: what the server holds now (the connect snapshot, or the answer to a PUT it did not take), not an event.
   */
  private void mergeDraft (JSONObject json, boolean snapshot) {
    DraftSync.Remote r = DraftSync.parse(json);
    if (r.chatId == 0 || deletedHere.contains(r.chatId)) return; // deleted here: a late event says nothing
    long local = draftSync.at(r.chatId);
    String sig = DraftSync.signature(json);
    String here = localKey(r.chatId), there = DraftSync.serverKey(json);
    // Ours: by the device id the server gave this phone, or (before it is known) by being what this phone sent.
    boolean fromHere = draftSync.fromHere(json) || !r.empty && there.equals(draftsSentKey.get(r.chatId));
    if (draftConflicts.has(r.chatId)) {
      mergeIntoConflict(r, json, sig, here, there, fromHere);
      return;
    }
    if (draftSync.dirty(r.chatId) && there.equals(here)) {
      // The server already says what is unsent here (ours that got there, its answer lost; or the same words typed
      // on another device). The gateway drops formatting, so what is here stays.
      draftSync.synced(r.chatId, Math.max(local, r.updatedAt), sig);
      return;
    }
    // Our own change coming back (an event late behind a newer save, a snapshot after a kill): never taken over what
    // is here, never sent again for it.
    if (fromHere) {
      // Stamped later than our unsent change (the gateway re-stamps the same words another device saves): what is
      // here still goes over it.
      if (draftSync.dirty(r.chatId) && r.updatedAt >= local) goOver(r.chatId, r.updatedAt, null);
      if (r.updatedAt <= local || draftSync.dirty(r.chatId)) return;
    }
    if (draftSync.dirty(r.chatId) && !fromHere && draftSync.sig(r.chatId) != null) {
      mergeUnsent(r, json, sig, here);
      return;
    }
    // Our PUT went over another device's draft the server had stored just before it: its event comes after our
    // answer, older than our change, with other words. Neither was seen on the other device: both are kept.
    if (!snapshot && !draftSync.dirty(r.chatId) && !fromHere && r.updatedAt < local && !r.empty && !here.isEmpty() && !there.equals(here)
      && !sig.equals(draftSync.sig(r.chatId)) && !sig.equals(draftsTakenSig.get(r.chatId))) {
      draftSync.changed(r.chatId, nowMs()); // the phone's copy is not the server's any more: it waits for his pick
      openConflict(r.chatId, json, "an earlier change of it");
      return;
    }
    if (r.updatedAt > local || draftSync.tieFromElsewhere(r.chatId, r.updatedAt, sig)) {
      takeDraft(r, json, sig);
    } else if (r.updatedAt < local) {
      boolean hasLocal = drafts.get(r.chatId) != null || comments.count(r.chatId) > 0;
      if (draftSync.dirty(r.chatId) || hasLocal || !r.empty) {
        if (!draftSync.dirty(r.chatId)) draftSync.changed(r.chatId, local);
        pushDraft(r.chatId);
      }
    } else if (snapshot && draftSync.dirty(r.chatId)) {
      draftSync.synced(r.chatId, local, sig); // the server already has exactly this change
    }
  }

  /** The server's draft replaces the one here (what it replaced is kept in memory for a composer still on it). */
  private void takeDraft (DraftSync.Remote r, JSONObject json, String sig) {
    long chatId = r.chatId;
    Replaced was = draftsReplaced.get(chatId);
    if (was != null) was.theirs = json;
    else if (!localKey(chatId).isEmpty()) draftsReplaced.put(chatId, new Replaced(drafts.get(chatId), comments.list(chatId), json));
    boolean changedText = drafts.set(chatId, r.draft);
    boolean changedComments = comments.replaceChat(chatId, r.comments);
    draftSync.synced(chatId, r.updatedAt, sig);
    draftsTakenSig.put(chatId, sig);
    ChatState c = chats.get(chatId);
    if ((changedText || changedComments) && c != null) {
      log("drafts: chat %d from another device", chatId);
      emit(new TdApi.UpdateChatDraftMessage(chatId, drafts.get(chatId), positions(c)));
    }
  }

  /**
   * Another device's draft for a chat with a change here the server has not got. Times never decide (clocks differ).
   * The server's draft unchanged since this phone last synced it (or cleared there: nothing to lose) — ours goes up.
   * Nothing here but a clear — theirs is taken. Otherwise both changed since the last sync: both are kept and neither
   * is sent until he picks one ({@link DraftConflicts}).
   */
  private void mergeUnsent (DraftSync.Remote r, JSONObject json, String sig, String here) {
    long chatId = r.chatId;
    boolean unchanged = sig.equals(draftSync.sig(chatId));
    if (r.empty && !unchanged && !here.isEmpty() && DraftVersions.ASK_WHEN_CLEARED_ELSEWHERE) {
      openConflict(chatId, json, "a clear");
      return;
    }
    if (unchanged || r.empty) {
      goOver(chatId, r.updatedAt, sig);
      return;
    }
    if (here.isEmpty()) {
      takeDraft(r, json, sig);
      return;
    }
    openConflict(chatId, json, "a change");
  }

  /**
   * What is here goes up over the server's draft stamped [serverAt]. A stamp ahead of this phone's clock (another
   * device's clock is ahead) cannot be gone over now: the gateway never stamps later than its own now, so sending
   * again at once would only be refused again. It waits for the next connection then.
   */
  private void goOver (long chatId, long serverAt, String sig) {
    draftSync.over(chatId, nowMs(), serverAt, sig);
    if (serverAt < nowMs()) pushDraft(chatId);
  }

  /** Both copies are kept: the other one in the record (saved first), this phone's where it is, unsent. */
  private void openConflict (long chatId, JSONObject theirs, String what) {
    draftConflicts.put(chatId, theirs);
    draftsReplaced.remove(chatId);
    if (!draftSync.dirty(chatId)) draftSync.changed(chatId, nowMs());
    log("drafts: chat %d changed here and on another device (%s), both kept (%d and %d chars)", chatId, what,
      Drafts.text(drafts.get(chatId)).length(), theirs.optString("text", "").length());
    emitDraftLine(chatId);
  }

  /** The chat list's row and the bar above the composer follow (a draft update, as TDLib sends). */
  private void emitDraftLine (long chatId) {
    ChatState c = chats.get(chatId);
    if (c != null) emit(new TdApi.UpdateChatDraftMessage(chatId, drafts.get(chatId), positions(c)));
  }

  /**
   * A server draft for a chat with two versions kept. Ours coming back changes nothing. Cleared or sent there, or the
   * same words as here now: the choice is no longer needed (what is here goes up). Another change there: the record
   * takes the newer copy, and the bar stays.
   */
  private void mergeIntoConflict (DraftSync.Remote r, JSONObject json, String sig, String here, String there, boolean fromHere) {
    long chatId = r.chatId;
    if (fromHere) return;
    if ((r.empty && !DraftVersions.ASK_WHEN_CLEARED_ELSEWHERE) || there.equals(here)) {
      draftConflicts.remove(chatId);
      draftsSentOverConflict.remove(chatId);
      if (there.equals(here)) {
        draftSync.synced(chatId, Math.max(draftSync.at(chatId), r.updatedAt), sig);
      } else if (here.isEmpty()) {
        draftSync.synced(chatId, r.updatedAt, sig);
      } else {
        goOver(chatId, r.updatedAt, sig);
      }
      log("drafts: chat %d has one version again", chatId);
      emitDraftLine(chatId);
      return;
    }
    DraftConflicts.Other kept = draftConflicts.get(chatId);
    if (!sig.equals(kept.signature())) {
      draftConflicts.put(chatId, json);
      log("drafts: chat %d changed again on another device, the newer copy kept", chatId);
      emitDraftLine(chatId);
    }
  }

  /**
   * The composer saves [draft], its text having started from [from]. When another device's draft replaced that one
   * here since, both changed: both are kept, the phone's copy built from the composer's text and the comments that
   * draft had. Returns whether to save [draft] as usual.
   */
  private boolean composerSave (ChatState c, TdApi.DraftMessage draft, TdApi.DraftMessage from) {
    long chatId = c.info.id;
    Replaced was = draftsReplaced.get(chatId);
    TdApi.DraftMessage now = drafts.get(chatId);
    if (was == null || draftConflicts.has(chatId)) return true;
    if (ComposerSync.sameDraft(from, now) || ComposerSync.sameDraft(draft, now)) return true; // it had that one, or says the same
    if (!ComposerSync.sameDraft(from, was.draft)) return true; // started from something else: as before
    if (Drafts.isEmpty(draft)) return false; // emptied a draft it never showed: the other device's stays
    draftConflicts.put(chatId, was.theirs); // first: a kill after it finds both again
    drafts.set(chatId, draft);
    comments.replaceChat(chatId, was.comments);
    draftSync.changed(chatId, nowMs());
    openConflict(chatId, was.theirs, "the composer");
    return false;
  }

  /**
   * He sent from the chat while two versions of its draft were kept. The send took this phone's copy; the other one is
   * the server's draft and stays: marked as synced here, and the empty field this send leaves behind sends nothing
   * ({@link #draftChanged}). It waits behind the bar ({@link DraftVersions#FILL_COMPOSER_AFTER_SEND}: in the field).
   */
  private void sentOverConflict (ChatState c, DraftConflicts.Other over) {
    long chatId = c.info.id;
    if (DraftVersions.FILL_COMPOSER_AFTER_SEND) {
      DraftSync.Remote r = DraftSync.parse(over.draft());
      drafts.set(chatId, r.draft);
      comments.replaceChat(chatId, r.comments);
      draftConflicts.remove(chatId);
    } else {
      drafts.set(chatId, null);
    }
    draftSync.synced(chatId, over.updatedAt, over.signature());
    draftsSentOverConflict.add(chatId);
    draftsReplaced.remove(chatId);
    log("drafts: chat %d sent with two versions kept, the other one stays", chatId);
    emitDraftLine(chatId);
  }

  /** Demo only: two versions of an invented draft (DemoDraftVersions), the other one from the demo's "MacBook". */
  private void demoDraftVersions (Pending p, SusFunctions.DemoDraftVersions f) {
    ChatState c = chats.get(f.chatId);
    if (!(backend instanceof FakeBackend) || c == null) {
      reply(p, new TdApi.Error(400, "Only in the demo"));
      return;
    }
    String mine, theirs;
    switch (f.variant) {
      case "long":
        mine = "Packing list for the weekend: two warm layers, the blue rain jacket, walking boots, a flask, the paper map of the valley, spare socks, plasters, the small torch and its batteries. Leave the big camera at home this time.";
        theirs = "Packing list for the weekend: two warm layers, the rain jacket, walking boots, a flask and sandwiches for Saturday, the paper map of the valley, spare socks, sun cream, the small torch. Ask whether the hut has blankets or we bring sleeping bags.";
        break;
      default:
        mine = "milk, eggs, a loaf of rye";
        theirs = "milk, bread, two lemons";
    }
    try {
      JSONObject other = new JSONObject().put("text", theirs);
      if ("files".equals(f.variant)) other.put("attachments", new JSONArray().put(new JSONObject().put("name", "shop-list.png")).put(new JSONObject().put("name", "receipt.pdf")));
      // Fixed times per state (today, just after midnight; yesterday's in the first minutes of a day), so every
      // capture of a state (light, dark, each size) shows the same times.
      int minute;
      switch (f.variant) {
        case "long": minute = 7; break;
        case "files": minute = 9; break;
        case "sent": minute = 11; break;
        default: minute = 5;
      }
      long midnight = java.time.LocalDate.now(When.local().zone).atStartOfDay(When.local().zone).toInstant().toEpochMilli();
      if (nowMs() < midnight + 12 * 60_000L) midnight -= 86_400_000L;
      long otherAt = midnight + minute * 60_000L;
      long phoneAt = midnight + 2 * 60_000L;
      ((FakeBackend) backend).otherDeviceDraft(f.chatId, other, otherAt);
      JSONObject held = new JSONObject(other.toString()).put("chatId", f.chatId).put("updatedAt", otherAt).put("device", "MacBook").put("deviceId", 202);
      draftConflicts.put(f.chatId, held);
      if ("sent".equals(f.variant)) {
        drafts.set(f.chatId, null);
        draftSync.synced(f.chatId, otherAt, DraftSync.signature(held));
      } else {
        drafts.set(f.chatId, new TdApi.DraftMessage(null, (int) (phoneAt / 1000L),
          new TdApi.DraftMessageContentText(new TdApi.FormattedText(mine, new TdApi.TextEntity[0]), null), 0, null));
        draftSync.changed(f.chatId, nowMs());
      }
    } catch (JSONException e) {
      reply(p, new TdApi.Error(400, "Bad demo draft"));
      return;
    }
    emitDraftLine(f.chatId);
    reply(p, new TdApi.Ok());
  }

  /** The Compare sheet's choice: saved here first, then the record goes, then it is sent over the other copy. */
  private void resolveDraftConflict (Pending p, SusFunctions.ResolveDraftConflict f) {
    long chatId = f.chatId;
    DraftConflicts.Other other = draftConflicts.get(chatId);
    if (other == null || chats.get(chatId) == null) {
      reply(p, new TdApi.Error(404, "This draft has one version now"));
      return;
    }
    if (!other.signature().equals(f.shown)) {
      reply(p, new TdApi.Error(409, DraftVersions.device(other) + " changed it again. Compare once more."));
      return;
    }
    JSONObject theirs = other.draft();
    DraftSync.Remote r = DraftSync.parse(theirs);
    switch (f.choice) {
      case DraftVersions.USE_PHONE:
        break;
      case DraftVersions.USE_OTHER:
        drafts.set(chatId, r.draft);
        comments.replaceChat(chatId, r.comments);
        break;
      case DraftVersions.USE_BOTH:
        drafts.set(chatId, DraftVersions.bothDrafts(drafts.get(chatId), r.draft, (int) (nowMs() / 1000L)));
        comments.replaceChat(chatId, DraftVersions.bothComments(comments.list(chatId), r.comments));
        break;
      default:
        reply(p, new TdApi.Error(400, "Unknown choice"));
        return;
    }
    draftSync.over(chatId, nowMs(), other.updatedAt, other.signature());
    draftConflicts.remove(chatId);
    draftsSentOverConflict.remove(chatId);
    draftsReplaced.remove(chatId);
    log("drafts: chat %d, version %d picked", chatId, f.choice);
    emitDraftLine(chatId);
    reply(p, new TdApi.Ok());
    pushDraft(chatId); // offline: it waits, and the next snapshot weighs it again
  }

  private void emitLastMessage (ChatState c) {
    SusModel.MessageInfo last = lastMessage(c);
    emit(new TdApi.UpdateChatLastMessage(c.info.id, last != null ? tdMessage(last) : null, positions(c)));
  }

  private void emitUnreadCounts () {
    for (boolean archived : new boolean[] {false, true}) {
      int total = 0, unread = 0, unreadUnmuted = 0, marked = 0, markedUnmuted = 0, unreadMessages = 0, unmutedMessages = 0;
      for (ChatState c : chats.values()) {
        if (c.info.archived != archived) continue;
        total++;
        if (c.info.unreadCount > 0 || c.info.markedUnread) { // TDLib counts a marked chat as unread too
          unread++;
          if (!c.info.muted) unreadUnmuted++;
        }
        if (c.info.markedUnread) {
          marked++;
          if (!c.info.muted) markedUnmuted++;
        }
        unreadMessages += c.info.unreadCount;
        if (!c.info.muted) unmutedMessages += c.info.unreadCount;
      }
      TdApi.ChatList list = archived ? new TdApi.ChatListArchive() : new TdApi.ChatListMain();
      emit(new TdApi.UpdateUnreadChatCount(list, total, unread, unreadUnmuted, marked, markedUnmuted));
      Notifier n = notifier;
      if (!archived && n != null) {
        try {
          n.onUnreadChats(unreadUnmuted);
        } catch (Throwable t) {
          log("notifier failed: %s", t);
        }
      }
      emit(new TdApi.UpdateUnreadMessageCount(list, unreadMessages, unmutedMessages));
    }
    for (SusFolders.Folder fo : folderView.folders) {
      int total = 0, unread = 0, unreadUnmuted = 0, marked = 0, markedUnmuted = 0, unreadMessages = 0, unmutedMessages = 0;
      for (long id : fo.chatIds) {
        ChatState c = chats.get(id);
        if (c == null || c.info.archived) continue;
        total++;
        if (c.info.unreadCount > 0 || c.info.markedUnread) {
          unread++;
          if (!c.info.muted) unreadUnmuted++;
        }
        if (c.info.markedUnread) {
          marked++;
          if (!c.info.muted) markedUnmuted++;
        }
        unreadMessages += c.info.unreadCount;
        if (!c.info.muted) unmutedMessages += c.info.unreadCount;
      }
      TdApi.ChatList list = new TdApi.ChatListFolder(fo.id);
      emit(new TdApi.UpdateUnreadChatCount(list, total, unread, unreadUnmuted, marked, markedUnmuted));
      emit(new TdApi.UpdateUnreadMessageCount(list, unreadMessages, unmutedMessages));
    }
  }

  private static String listKey (TdApi.ChatList list) {
    return list instanceof TdApi.ChatListArchive ? "archive" : list instanceof TdApi.ChatListFolder ? "folder:" + ((TdApi.ChatListFolder) list).chatFolderId : "main";
  }

  private void loadChats (Pending p, TdApi.ChatList list) {
    if (!isReady()) {
      reply(p, new TdApi.Error(401, "Unauthorized"));
      return;
    }
    if (list instanceof TdApi.ChatListFolder && folderView.folder(((TdApi.ChatListFolder) list).chatFolderId) == null) {
      reply(p, notFound("Chats"));
      return;
    }
    if (!chatsLoaded) {
      waitingForChats.add(p);
      refreshChats();
      return;
    }
    // Every chat is announced with updateNewChat as soon as it is known; the first loadChats
    // per list reports success, later ones report the end of the list, as TDLib does.
    if (loadChatsAnswered.add(listKey(list))) {
      reply(p, new TdApi.Ok());
    } else {
      reply(p, notFound("Chats"));
    }
  }

  private void getChats (Pending p, TdApi.ChatList list, int limit) {
    if (!chatsLoaded) {
      waitingForChats.add(p);
      refreshChats();
      return;
    }
    boolean archive = list instanceof TdApi.ChatListArchive;
    SusFolders.Folder folder = list instanceof TdApi.ChatListFolder ? folderView.folder(((TdApi.ChatListFolder) list).chatFolderId) : null;
    List<ChatState> matching = new ArrayList<>();
    for (ChatState c : chats.values()) {
      if (list instanceof TdApi.ChatListFolder ? folder != null && !c.info.archived && folder.chatIds.contains(c.info.id) : c.info.archived == archive) matching.add(c);
    }
    matching.sort((a, b) -> {
      if (folder == null && a.info.pinned != b.info.pinned) return a.info.pinned ? -1 : 1;
      return Long.compare(order(b), order(a));
    });
    int n = Math.min(Math.max(limit, 0), matching.size());
    long[] ids = new long[n];
    for (int i = 0; i < n; i++) ids[i] = matching.get(i).info.id;
    reply(p, new TdApi.Chats(matching.size(), ids));
  }

  private void searchChats (Pending p, TdApi.SearchChats s) {
    String q = s.query == null ? "" : s.query.trim().toLowerCase(java.util.Locale.ROOT);
    List<Long> ids = new ArrayList<>();
    for (ChatState c : chats.values()) {
      if (q.isEmpty() || TdFactory.chatTitle(c.info).toLowerCase(java.util.Locale.ROOT).contains(q)) {
        ids.add(c.info.id);
      }
      if (ids.size() >= s.limit) break;
    }
    long[] arr = new long[ids.size()];
    for (int i = 0; i < arr.length; i++) arr[i] = ids.get(i);
    reply(p, new TdApi.Chats(arr.length, arr));
  }

  private void createChat (Pending p, SusFunctions.CreateChat f) {
    if (!isReady()) {
      reply(p, new TdApi.Error(401, "Unauthorized"));
      return;
    }
    SusBackend b = backend;
    b.createChat(f.title, f.folderId, onThread((info, error) -> {
      if (error != null) {
        reply(p, toError(error));
        return;
      }
      applyChat(info);
      emitUnreadCounts();
      reply(p, tdChat(chats.get(info.id)));
    }));
  }

  /**
   * "Add your add-on" (core/AddonChat): the gateway makes the chat and greets him in it. Its answer names the chat
   * only, so the reply waits for the chat list when the live event has not brought the chat yet: the screen opens a
   * chat the engine has.
   */
  private void createAddonChat (Pending p, SusFunctions.CreateAddonChat f) {
    if (backend == null || !isReady()) {
      reply(p, new TdApi.Error(401, "Not signed in"));
      return;
    }
    SusBackend b = backend;
    b.request("POST", AddonChat.PATH, "{}", f.clientKey, onThread((json, error) -> {
      if (error != null) {
        reply(p, new TdApi.Error(error.code, GatewayError.wire(error)));
        return;
      }
      long id = AddonChat.chatId(json);
      log("addon chat: made %d", id);
      if (id == 0) {
        reply(p, new TdApi.Error(500, AddonChat.unreadable()));
        return;
      }
      // The gateway answers the chat itself (as POST /api/v1/chats does): into the list at once.
      if (backend == b && !chats.containsKey(id)) {
        try {
          JSONObject o = new JSONObject(json);
          if (o.optLong("id") == id) {
            applyChat(GatewayBackend.parseChat(o));
            emitUnreadCounts();
          }
        } catch (JSONException e) {
          log("addon chat: chat not read: %s", e);
        }
      }
      if (chats.containsKey(id) || backend != b) {
        reply(p, new TdApi.Text(AddonChat.answer(id)));
        return;
      }
      afterNextRefresh.add(() -> reply(p, new TdApi.Text(AddonChat.answer(id))));
      if (!chatsLoading) refreshChats();
    }));
  }

  /**
   * "Continue in new chat" (core/NewThread): the gateway makes the chat; it goes into the list from the answer at once
   * (the live "chat" event brings the same chat again). The answer is the screen's (automations to ask about).
   */
  private void continueChat (Pending p, SusFunctions.ContinueChat f) {
    if (backend == null || !isReady()) {
      reply(p, new TdApi.Error(401, "Not signed in"));
      return;
    }
    if (LocalChats.isLocal(f.chatId)) {
      reply(p, new TdApi.Error(400, "{\"error\":\"This chat lives on this phone only\"}"));
      return;
    }
    SusBackend b = backend;
    long from = TdFactory.toGatewayMessageId(f.messageId);
    b.request("POST", NewThread.path(f.chatId), NewThread.body(from, f.clientKey), f.clientKey, onThread((json, error) -> {
      if (error != null) {
        reply(p, new TdApi.Error(error.code, GatewayError.wire(error)));
        return;
      }
      NewThread.Result r = NewThread.parse(json);
      if (r != null && backend == b) {
        try {
          applyChat(GatewayBackend.parseChat(r.chat));
          emitUnreadCounts();
        } catch (JSONException e) {
          log("continue: chat not read: %s", e);
        }
      }
      log("continue: chat %d from message %d -> %s", f.chatId, from, r != null ? Long.toString(r.chatId) : "no chat");
      reply(p, new TdApi.Text(json));
    }));
  }

  private void updateChat (Pending p, long chatId, String title, Boolean archived, Boolean pinned) {
    ChatState c = chats.get(chatId);
    if (c == null || backend == null) {
      reply(p, notFound("Chat"));
      return;
    }
    if (pinned == null) { // feature cache.offline: a rename or an archive works offline, sent when it can be
      List<PendingChanges.Change> list = new ArrayList<>();
      long at = nowMs();
      if (title != null) list.add(PendingChanges.Change.chat(chatId, "title", JSONObject.quote(title), at));
      if (archived != null) list.add(PendingChanges.Change.chat(chatId, "archived", archived.toString(), at));
      changeChat(p, chatId, list);
      return;
    }
    backend.updateChat(chatId, title, archived, pinned, onThread((info, error) -> {
      if (error != null) {
        reply(p, toError(error));
        return;
      }
      applyChat(info);
      emitUnreadCounts();
      reply(p, new TdApi.Ok());
    }));
  }

  /** Chats muted on this phone before mute moved to the gateway: tell it once, then the phone forgets them. */
  private void moveLocalMutesToServer () {
    Notifier n = notifier;
    SusBackend b = backend;
    if (n == null || b == null) return;
    for (long id : n.locallyMutedChats()) {
      ChatState c = chats.get(id);
      if (c == null) continue;
      if (c.info.muted) {
        n.forgetLocalMute(id);
        continue;
      }
      b.updateChatFlags(id, true, null, onThread((info, error) -> {
        if (error != null) {
          log("moving the mute of chat %d to the server failed: %s", id, error.getMessage());
        } else {
          n.forgetLocalMute(id);
          applyChat(info);
          emitUnreadCounts();
        }
      }));
    }
  }

  /** Mute and "Mark as unread": on the gateway, then here from its answer, so nothing shows that was not kept. */
  private void updateChatFlags (Pending p, long chatId, Boolean muted, Boolean markedUnread) {
    ChatState c = chats.get(chatId);
    if (c == null || backend == null) {
      reply(p, notFound("Chat"));
      return;
    }
    // Mute and the unread mark work offline, sent when they can be
    if (pendingChanges != null) {
      List<PendingChanges.Change> list = new ArrayList<>();
      long at = nowMs();
      if (muted != null) list.add(PendingChanges.Change.chat(chatId, "muted", muted.toString(), at));
      if (markedUnread != null) list.add(PendingChanges.Change.chat(chatId, "markedUnread", markedUnread.toString(), at));
      changeChat(p, chatId, list);
      return;
    }
    backend.updateChatFlags(chatId, muted, markedUnread, onThread((info, error) -> {
      if (error != null) {
        // Telegram X changed its copy of the settings before asking: put them back.
        ChatState now = chats.get(chatId);
        if (now != null && muted != null) emit(new TdApi.UpdateChatNotificationSettings(chatId, TdFactory.notificationSettings(now.info.muted)));
        reply(p, toError(error));
        return;
      }
      applyChat(info);
      emitUnreadCounts();
      reply(p, new TdApi.Ok());
    }));
  }

  private void clearMarkedUnread (ChatState c) {
    c.info.markedUnread = false;
    emit(new TdApi.UpdateChatIsMarkedAsUnread(c.info.id, false));
    emitUnreadCounts();
    SusBackend b = backend;
    if (b == null) return;
    b.updateChatFlags(c.info.id, null, false, onThread((info, error) -> {
      if (error != null) {
        log("clearing the unread mark of chat %d failed: %s", c.info.id, error.getMessage());
      } else {
        applyChat(info);
        emitUnreadCounts();
      }
    }));
  }

  // Pins (in their order) and stars are the gateway's, the same on every device at once (owner: "pins and
  // favourites must be synced between devices"). A change shows here at once and goes out with the time it was made;
  // the gateway keeps the newest change of each chat and message and tells every device ("pins", "favourite"). Made
  // while it cannot be reached, the change waits in PendingChanges and goes out when the connection is back.

  private PendingChanges pendingChanges;
  /** The waiting changes of the signed-in account, for the Favourites screen (pendingStarsJson). */
  private static volatile PendingChanges PENDING;

  static long nowMs () {
    return System.currentTimeMillis();
  }

  /** The chat menu's Pin / Unpin. */
  private void setPin (Pending p, long chatId, boolean on) {
    ChatState c = chats.get(chatId);
    if (c == null || backend == null) {
      reply(p, notFound("Chat"));
      return;
    }
    List<PendingChanges.Change> list = new ArrayList<>();
    list.add(PendingChanges.Change.pin(chatId, on, nowMs()));
    showPins(list);
    sendChanges(list, true, error -> reply(p, error != null ? toError(error) : new TdApi.Ok()));
  }

  /**
   * The selection bar's Pin and Telegram X's drag of a pinned chat: the list's pinned chats become exactly [chatIds],
   * in that order (the other list's pinned chats keep their order after them).
   */
  private void setPinnedChats (Pending p, TdApi.SetPinnedChats s) {
    boolean archive = s.chatList instanceof TdApi.ChatListArchive;
    if (backend == null) {
      reply(p, new TdApi.Error(401, "Not signed in"));
      return;
    }
    Set<Long> want = new HashSet<>();
    for (long id : s.chatIds) want.add(id);
    long at = nowMs();
    List<PendingChanges.Change> list = new ArrayList<>();
    for (ChatState c : chats.values()) {
      if (c.info.archived == archive && c.info.pinned != want.contains(c.info.id)) list.add(PendingChanges.Change.pin(c.info.id, want.contains(c.info.id), at));
    }
    if (s.chatIds.length > 1 && !Arrays.equals(s.chatIds, pinnedIds(archive))) list.add(PendingChanges.Change.order(s.chatIds, at));
    if (list.isEmpty()) {
      reply(p, new TdApi.Ok());
      return;
    }
    showPins(list);
    sendChanges(list, true, error -> reply(p, error != null ? toError(error) : new TdApi.Ok()));
  }

  /** The pinned chats of one list, top first, as shown here. */
  private long[] pinnedIds (boolean archive) {
    List<ChatState> pinned = new ArrayList<>();
    for (ChatState c : chats.values()) if (c.info.pinned && c.info.archived == archive) pinned.add(c);
    pinned.sort((a, b) -> Long.compare(order(b), order(a)));
    long[] out = new long[pinned.size()];
    for (int i = 0; i < out.length; i++) out[i] = pinned.get(i).info.id;
    return out;
  }

  /** The pinned order of every list here, top first. */
  private List<Long> pinnedOrder () {
    List<ChatState> pinned = new ArrayList<>();
    for (ChatState c : chats.values()) if (c.info.pinned) pinned.add(c);
    pinned.sort((a, b) -> Long.compare(order(b), order(a)));
    List<Long> out = new ArrayList<>();
    for (ChatState c : pinned) out.add(c.info.id);
    return out;
  }

  /** Pins, unpins and a reorder as they show before the gateway answers: a new pin on top, as the gateway does. */
  private void showPins (List<PendingChanges.Change> list) {
    List<Long> order = pinnedOrder();
    for (PendingChanges.Change ch : list) {
      if (PendingChanges.PIN.equals(ch.kind)) {
        order.remove(ch.chatId);
        if (ch.on) order.add(0, ch.chatId);
      } else if (PendingChanges.ORDER.equals(ch.kind)) {
        List<Long> head = new ArrayList<>();
        for (long id : ch.chatIds) if (order.contains(id)) head.add(id);
        order.removeAll(head);
        order.addAll(0, head);
      }
    }
    applyOrder(order);
  }

  /** Every chat's pin and place as [order] says (top first). */
  private void applyOrder (List<Long> order) {
    for (ChatState c : new ArrayList<>(chats.values())) {
      int rank = order.indexOf(c.info.id) + 1;
      if (c.info.pinned == (rank > 0) && c.info.pinOrder == rank) continue;
      SusModel.ChatInfo n = c.info.copy();
      n.pinned = rank > 0;
      n.pinOrder = rank;
      applyChat(n);
    }
    emitUnreadCounts();
  }

  /** The gateway's pinned order (the "pins" event, a pin's answer); a change still waiting here is kept over it. */
  void applyPins (long[] chatIds) {
    List<Long> order = new ArrayList<>();
    for (long id : chatIds) order.add(id);
    applyOrder(order);
  }

  /** A chat from the gateway with the pin still waiting here applied over it. */
  /** [info] with the title, archive, mute and unread mark changed here and not yet sent over it (feature cache.offline). */
  private SusModel.ChatInfo withPendingChat (SusModel.ChatInfo info) {
    if (pendingChanges == null || !pendingChanges.waits(info.id)) return info;
    SusModel.ChatInfo n = info.copy();
    for (String field : CHAT_FIELDS) {
      PendingChanges.Change w = pendingChanges.chat(info.id, field);
      if (w == null) continue;
      Object v;
      try {
        v = new org.json.JSONTokener(w.value).nextValue();
      } catch (Exception e) { // JSONException, checked on Android
        continue;
      }
      switch (field) {
        case "title": n.title = String.valueOf(v); break;
        case "archived": n.archived = Boolean.TRUE.equals(v); break;
        case "muted": n.muted = Boolean.TRUE.equals(v); break;
        default: n.markedUnread = Boolean.TRUE.equals(v); break;
      }
    }
    PendingChanges.Change r = pendingChanges.read(info.id);
    if (r != null && r.messageId > n.lastReadId) { // read here, not yet on the server: still read
      n.lastReadId = r.messageId;
      if (n.lastMessage == null || n.lastMessage.id <= r.messageId) n.unreadCount = 0;
      n.markedUnread = false;
    }
    return n;
  }

  private static final String[] CHAT_FIELDS = {"title", "archived", "muted", "markedUnread"};

  /** How many changes made on this phone wait for the server (the app's pending marks). */
  public static int pendingChangeCount () {
    PendingChanges pc = PENDING;
    return pc != null ? pc.size() : 0;
  }

  /** Whether a change of [chatId] made on this phone waits for the server. */
  public static boolean chatChangeWaits (long chatId) {
    PendingChanges pc = PENDING;
    return pc != null && pc.waits(chatId);
  }

  /** The keys of the app's requests that wait for the server ({@link SusFunctions.QueueRequest}). */
  public static List<String> waitingRequests () {
    PendingChanges pc = PENDING;
    return pc != null ? pc.requestKeys() : new ArrayList<>();
  }

  /** Queues [list] (each field of a chat), shows it at once and sends it; the reply never waits for the server. */
  private void changeChat (Pending p, long chatId, List<PendingChanges.Change> list) {
    ChatState c = chats.get(chatId);
    if (c == null) {
      reply(p, notFound("Chat"));
      return;
    }
    for (PendingChanges.Change ch : list) pendingChanges.put(ch);
    applyChat(c.info.copy()); // with the waiting changes over it
    emitUnreadCounts();
    reply(p, new TdApi.Ok());
    if (backend != null) sendChanges(list, error -> { });
  }

  private SusModel.ChatInfo withPendingPin (SusModel.ChatInfo info) {
    PendingChanges.Change w = pendingChanges != null ? pendingChanges.pin(info.id) : null;
    if (w == null || w.on == info.pinned) return info;
    SusModel.ChatInfo n = info.copy();
    n.pinned = w.on;
    n.pinOrder = w.on ? -1 : 0;
    return n;
  }

  interface ChangesDone {
    void done (SusException refused);
  }

  /**
   * Sends [list] in order (a pin before the reorder that places it). New changes ([queue]) wait in PendingChanges from
   * the start, so a chat list or event arriving while they are on their way does not take them back; each leaves once
   * the gateway answers, and the answer is shown (a newer change from another device may have won). No network: they
   * stay waiting and [done] gets no error. Refused (the chat or message is gone): the gateway's state is fetched again
   * and [done] gets the error.
   */
  private void sendChanges (List<PendingChanges.Change> list, boolean queue, ChangesDone done) {
    if (queue) for (PendingChanges.Change c : list) pendingChanges.put(c);
    sendChanges(list, done);
  }

  private void sendChanges (List<PendingChanges.Change> list, ChangesDone done) {
    if (list.isEmpty()) {
      done.done(null);
      return;
    }
    PendingChanges.Change ch = list.get(0);
    List<PendingChanges.Change> rest = list.subList(1, list.size());
    SusBackend b = backend;
    if (b == null) {
      done.done(null);
      return;
    }
    String method, path, body;
    try {
      switch (ch.kind) {
        case PendingChanges.PIN:
          method = "PUT";
          path = "/api/v1/pins/" + ch.chatId;
          body = new JSONObject().put("pinned", ch.on).put("at", ch.at).toString();
          break;
        case PendingChanges.ORDER: {
          JSONArray ids = new JSONArray();
          for (long id : ch.chatIds) ids.put(id);
          method = "PUT";
          path = "/api/v1/pins";
          body = new JSONObject().put("chatIds", ids).put("at", ch.at).toString();
          break;
        }
        case PendingChanges.CHAT:
        case PendingChanges.READ:
        case PendingChanges.REQUEST:
          method = ch.method();
          path = ch.path();
          body = ch.body();
          break;
        default:
          method = ch.on ? "POST" : "DELETE";
          path = "/api/v1/chats/" + ch.chatId + "/messages/" + ch.messageId + "/favourite" + (ch.on ? "" : "?at=" + ch.at);
          body = new JSONObject().put("at", ch.at).toString();
          break;
      }
    } catch (JSONException e) {
      done.done(new SusException(400, e.getMessage()));
      return;
    }
    b.request(method, path, body, ch.idem, onThread((json, error) -> {
      if (backend != b) return;
      // No answer, or the gateway still runs the first try: kept, sent again on the next connection.
      if (error != null && (error.code == 0 || error.code == 409)) {
        done.done(null);
        return;
      }
      pendingChanges.done(ch);
      if (error != null) {
        log("pins/stars: %s refused (%d)", ch.key(), error.code);
        if (PendingChanges.STAR.equals(ch.kind)) showStar(ch.chatId, ch.messageId, !ch.on, null);
        refreshChats(); // what the server holds goes back on screen
        if (PendingChanges.CHAT.equals(ch.kind) || PendingChanges.READ.equals(ch.kind) || PendingChanges.REQUEST.equals(ch.kind)) {
          Notifier n = notifier;
          if (n != null) {
            try {
              n.onChangeRefused(PendingChanges.CHAT.equals(ch.kind) || PendingChanges.REQUEST.equals(ch.kind) ? ch.field : "read", error.getMessage());
            } catch (Throwable t) {
              log("notifier failed: %s", t);
            }
          }
        }
        if (rest.isEmpty()) done.done(error);
        else sendChanges(new ArrayList<>(rest), done); // the others still go
        return;
      }
      showAnswer(ch, json);
      sendChanges(new ArrayList<>(rest), done);
    }));
  }

  /** The gateway's answer to a change: its pinned order, or the message's star as it holds it now. */
  private void showAnswer (PendingChanges.Change ch, String json) {
    if (PendingChanges.READ.equals(ch.kind) || PendingChanges.REQUEST.equals(ch.kind)) return;
    try {
      JSONObject o = new JSONObject(json);
      if (PendingChanges.CHAT.equals(ch.kind)) {
        if (o.has("id")) applyChat(GatewayBackend.parseChat(o)); // the chat as the server holds it now
        return;
      }
      if (PendingChanges.STAR.equals(ch.kind)) {
        JSONObject m = o.optJSONObject("message");
        if (m != null && pendingChanges.star(ch.chatId, ch.messageId) == null) showStar(ch.chatId, ch.messageId, m.optBoolean("favourite", false), ch.entry);
        return;
      }
      JSONArray ids = o.optJSONArray("chatIds");
      if (ids == null) return;
      long[] order = new long[ids.length()];
      for (int i = 0; i < order.length; i++) order[i] = ids.getLong(i);
      applyPins(order);
    } catch (JSONException e) {
      log("pins/stars: bad answer: %s", e.getMessage());
    }
  }

  /** The changes made while the gateway could not be reached, oldest first (on every reconnect). */
  private void sendPendingChanges () {
    if (pendingChanges == null || pendingChanges.isEmpty()) return;
    if (pendingSending) { // one pass at a time (a reconnect and a push can both ask): the next one after it
      pendingAgain = true;
      return;
    }
    pendingSending = true;
    List<PendingChanges.Change> list = pendingChanges.all();
    log("pins/stars: sending %d waiting change(s)", list.size());
    sendChanges(list, false, error -> {
      pendingSending = false;
      if (pendingAgain) {
        pendingAgain = false;
        sendPendingChanges();
      }
    });
  }

  private boolean pendingSending, pendingAgain;

  // Stars

  /** Listens to stars given or taken (here or on another device), for the Favourites screen. */
  public interface FavouritesListener {
    /** On the engine's thread; [entryJson] is the Favourites item when given (may be null). */
    void onFavourite (long chatId, long gatewayMessageId, boolean favourite, String entryJson);
  }

  private static final Set<FavouritesListener> favouritesListeners = new java.util.concurrent.CopyOnWriteArraySet<>();

  public static void addFavouritesListener (FavouritesListener l) {
    favouritesListeners.add(l);
  }

  public static void removeFavouritesListener (FavouritesListener l) {
    favouritesListeners.remove(l);
  }

  /** The stars waiting to be sent, as [{chatId, messageId, on, entry?}] JSON, for the Favourites screen to show over the list. */
  public static String pendingStarsJson () {
    PendingChanges pc = PENDING;
    return pc != null ? pc.starsJson() : "[]";
  }

  /** The star shown here: the held message, the menu's label, the Favourites screen. */
  private void showStar (long chatId, long gatewayId, boolean on, String entryJson) {
    ChatState c = chats.get(chatId);
    SusModel.MessageInfo held = c != null ? c.messages.get(gatewayId) : null;
    if (held != null && held.favourite != on) {
      // A new state of the message, never a change in place (the demo server holds the same objects).
      held = held.copy();
      held.favourite = on;
      c.messages.put(gatewayId, held);
    }
    noteFavourite(chatId, gatewayId, on);
    String entry = on ? (entryJson != null ? entryJson : favouriteEntry(c, held)) : null;
    for (FavouritesListener l : favouritesListeners) {
      try {
        l.onFavourite(chatId, gatewayId, on, entry);
      } catch (Throwable t) {
        log("favourites listener failed: %s", t);
      }
    }
  }

  /** A star from another device (the "favourite" event); a change still waiting here wins until it is sent. */
  private void applyFavourite (long chatId, long gatewayId, boolean on, String entryJson) {
    if (pendingChanges != null && pendingChanges.star(chatId, gatewayId) != null) return;
    showStar(chatId, gatewayId, on, entryJson);
  }

  /** The Favourites item for a message held here (gateway JSON), or null when it is not held. */
  private static String favouriteEntry (ChatState c, SusModel.MessageInfo m) {
    if (c == null || m == null) return null;
    try {
      SusModel.MessageInfo starred = m.copy();
      starred.favourite = true;
      starred.chatId = c.info.id;
      return new JSONObject().put("chatId", c.info.id).put("chatTitle", TdFactory.chatTitle(c.info))
        .put("favouritedAt", nowMs() / 1000).put("message", GatewayBackend.messageJson(starred)).toString();
    } catch (JSONException e) {
      return null;
    }
  }

  private void chatAvatar (Pending p, SusFunctions.ChatAvatar a) {
    ChatState c = chats.get(a.chatId);
    if (c == null || backend == null) {
      reply(p, notFound("Chat"));
      return;
    }
    backend.chatAvatar(a.chatId, a.picture, onThread((info, error) -> {
      if (error != null) {
        reply(p, toError(error));
        return;
      }
      applyChat(info);
      reply(p, new TdApi.Ok());
    }));
  }

  private void deleteChat (Pending p, long chatId, boolean removeFromList) {
    ChatState c = chats.get(chatId);
    if (c == null || backend == null) {
      reply(p, notFound("Chat"));
      return;
    }
    if (!removeFromList) {
      reply(p, new TdApi.Error(400, "Clearing history without deleting the chat is not supported"));
      return;
    }
    backend.deleteChat(chatId, onThread((ignored, error) -> {
      if (error != null && error.code != 404) { // 404: already gone there, and he wants it gone here
        reply(p, toError(error));
        return;
      }
      deletedHere.add(chatId);
      removeChat(chatId);
      forgetUnsent(chatId);
      reply(p, new TdApi.Ok());
    }));
  }

  private static final java.util.Set<Long> peeking = java.util.concurrent.ConcurrentHashMap.newKeySet();

  /**
   * A chat opened to look at, not to read (owner: never mark read what he has not read): while set, opening it and
   * the messages on screen leave its unread count, its notifications and "Mark as unread" as they are.
   */
  public static void setPeeking (long chatId, boolean peek) {
    if (peek) peeking.add(chatId); else peeking.remove(chatId);
  }

  public static boolean isPeeking (long chatId) {
    return peeking.contains(chatId);
  }

  private void viewMessages (Pending p, TdApi.ViewMessages v) {
    ChatState c = chats.get(v.chatId);
    if (c == null) {
      reply(p, notFound("Chat"));
      return;
    }
    if (isPeeking(v.chatId)) {
      reply(p, new TdApi.Ok());
      return;
    }
    long maxId = 0;
    for (long id : v.messageIds) maxId = Math.max(maxId, TdFactory.toGatewayMessageId(id));
    if (maxId > c.info.lastReadId) {
      log("read chat %d up to %d (%s, opened=%b)", c.info.id, maxId, v.source != null ? v.source.getClass().getSimpleName() : "no source", c.opened);
      c.info.lastReadId = maxId;
      int unread = 0;
      for (SusModel.MessageInfo m : c.messages.tailMap(maxId, false).values()) {
        if (m.fromBot) unread++;
      }
      c.info.unreadCount = unread;
      emit(new TdApi.UpdateChatReadInbox(c.info.id, TdFactory.readUpToTdId(maxId), unread));
      if (c.info.markedUnread) { // the gateway takes the mark back with the read
        c.info.markedUnread = false;
        emit(new TdApi.UpdateChatIsMarkedAsUnread(c.info.id, false));
      }
      emitUnreadCounts();
      if (backend != null && pendingChanges != null) {
        // Kept until the server has it (before, a read made offline was lost)
        List<PendingChanges.Change> read = new ArrayList<>();
        read.add(PendingChanges.Change.read(c.info.id, maxId, nowMs()));
        sendChanges(read, true, error -> { });
      } else if (backend != null) {
        backend.markRead(c.info.id, maxId);
      }
      if (!appInBackground) {
        notifyChatRead(c.info.id);
      }
    }
    reply(p, new TdApi.Ok());
  }

  private void setTyping (long chatId, boolean active) {
    ChatState c = chats.get(chatId);
    if (c == null) {
      return;
    }
    // While the bot is on its steps it is "thinking…", whatever OpenClaw's typing flag does between tools.
    if (!active && ThinkingSteps.isThinking(chatId)) {
      active = true;
    }
    if (c.typing == active) {
      return;
    }
    c.typing = active;
    emit(new TdApi.UpdateChatAction(chatId, null, new TdApi.MessageSenderUser(chatId), active ? new TdApi.ChatActionTyping() : new TdApi.ChatActionCancel()));
  }

  /** The chat list's row reads its line again ("working in background…" came or went), like a changed draft. */
  private void emitListLine (long chatId) {
    ChatState c = chats.get(chatId);
    if (c != null) emit(new TdApi.UpdateChatDraftMessage(chatId, drafts.get(chatId), positions(c)));
  }

  /** Background work running or recently ended, after every (re)connect (events may have been missed meanwhile). */
  private void refreshBackground () {
    SusBackend b = backend;
    if (b == null) return;
    b.request("GET", "/api/v1/background", null, onThread((json, error) -> {
      if (backend != b || error != null || json == null) return;
      for (Long chatId : BackgroundWork.merge(BackgroundWork.parseList(json))) {
        emitListLine(chatId);
        // Ended while away: the chat's own list says how.
        refreshChatBackground(chatId);
      }
    }));
  }

  private void refreshChatBackground (long chatId) {
    SusBackend b = backend;
    if (b == null) return;
    b.request("GET", "/api/v1/chats/" + chatId + "/background", null, onThread((json, error) -> {
      if (backend != b || error != null || json == null) return;
      if (BackgroundWork.replaceChat(chatId, BackgroundWork.parseList(json))) emitListLine(chatId);
    }));
  }

  /**
   * The live stream (re)connected: no chat stays "thinking…" or "typing…" from before (its end may never come); the
   * gateway's replay right after brings back the turns really at work.
   */
  private void dropStaleTurns () {
    ThinkingSteps.dropLive();
    for (Map.Entry<Long, ChatState> e : chats.entrySet()) if (e.getValue().typing) setTyping(e.getKey(), false);
  }

  /** A thinking-steps snapshot: kept by [ThinkingSteps] for the UI; the chat's status says "thinking…" meanwhile. */
  private void applyActivity (ThinkingSteps.Run run) {
    ChatState c = chats.get(run.chatId);
    if (c == null) {
      return;
    }
    boolean before = ThinkingSteps.isThinking(run.chatId);
    ThinkingSteps.update(run);
    boolean now = ThinkingSteps.isThinking(run.chatId);
    if (now && !c.typing) {
      setTyping(run.chatId, true);
    } else if (before != now && c.typing) {
      // Same action, other words ("thinking…" ↔ "typing…"): Telegram X's status manager re-reads the text.
      emit(new TdApi.UpdateChatAction(run.chatId, null, new TdApi.MessageSenderUser(run.chatId), new TdApi.ChatActionTyping()));
    }
    if (run.done() && c.typing && !now) {
      // The turn is over; the gateway's own typing=false normally follows, this only covers a lost one.
      setTyping(run.chatId, false);
    }
  }

  // Messages

  private void fetchMessage (Pending p, long chatId, long tdMessageId) {
    long gatewayId = TdFactory.toGatewayMessageId(tdMessageId);
    SusBackend b = backend;
    b.history(chatId, gatewayId + 1, 1, onThread((page, error) -> {
      TdApi.Message found = findMessage(chatId, tdMessageId); // came in meanwhile
      if (found == null && error == null && backend == b) {
        for (SusModel.MessageInfo m : page.messages) {
          if (m.id != gatewayId) continue;
          m.chatId = chatId;
          List<TdApi.Message> parts = tdMessages(m);
          long index = tdMessageId - TdFactory.toTdMessageId(gatewayId);
          if (index >= 0 && index < parts.size()) found = parts.get((int) index);
        }
      }
      reply(p, found != null ? found : notFound("Message"));
    }));
  }

  private TdApi.Message findMessage (long chatId, long tdMessageId) {
    ChatState c = chats.get(chatId);
    if (c == null) return null;
    Outbox.Item unsent = outboxItem(chatId, tdMessageId);
    if (unsent != null) return outboxMessage(unsent, unsent.part(tdMessageId));
    long gatewayId = TdFactory.toGatewayMessageId(tdMessageId);
    SusModel.MessageInfo m = c.messages.get(gatewayId);
    if (m == null && c.info.lastMessage != null && c.info.lastMessage.id == gatewayId) {
      m = c.info.lastMessage;
    }
    if (m == null) return null;
    List<TdApi.Message> parts = tdMessages(m);
    long index = tdMessageId - TdFactory.toTdMessageId(gatewayId);
    return index >= 0 && index < parts.size() ? parts.get((int) index) : null;
  }

  private void getChatHistory (Pending p, TdApi.GetChatHistory g) {
    ChatState c = chats.get(g.chatId);
    if (c == null) {
      reply(p, notFound("Chat"));
      return;
    }
    int limit = Math.max(1, Math.min(g.limit, 100));
    int offset = Math.min(0, Math.max(g.offset, -99));
    long fromGateway = g.fromMessageId == 0 ? Long.MAX_VALUE : TdFactory.toGatewayMessageId(g.fromMessageId);
    if (CatchUp.needsNewer(c.messages, fromGateway, offset, c.info.lastMessage) && !g.onlyLocal && backend != null) {
      // Opened at the read position (an unread reply below it): the newer side is not held yet. Fetch up to the
      // head first, so the open chat shows the unread reply and the held window stays contiguous with the head.
      loadNewer(c, c.messages.isEmpty() ? fromGateway : Math.max(fromGateway, c.messages.lastKey()), 0, () -> olderHistory(p, g, c, limit, offset, fromGateway));
      return;
    }
    olderHistory(p, g, c, limit, offset, fromGateway);
  }

  /** Fills the held window from [after] towards the head (pages of CatchUp.PAGE, at most MAX_PAGES), then [then]. */
  private void loadNewer (ChatState c, long after, int page, Runnable then) {
    SusBackend b = backend;
    long chatId = c.info.id;
    b.historyAfter(chatId, after, CatchUp.PAGE, onThread((result, error) -> {
      if (backend != b) return;
      if (error != null || result.gapBefore) {
        if (error != null) log("history after %d in chat=%d failed: %s", after, chatId, error.getMessage());
        then.run();
        return;
      }
      long next = after;
      for (SusModel.MessageInfo m : result.messages) {
        m.chatId = chatId;
        if (!CatchUp.stale(c.messages.get(m.id), m)) c.messages.put(m.id, m);
        next = Math.max(next, m.id);
      }
      if (result.hasMore && next > after && page + 1 < CatchUp.MAX_PAGES) {
        loadNewer(c, next, page + 1, then);
      } else {
        then.run();
      }
    }));
  }

  private void olderHistory (Pending p, TdApi.GetChatHistory g, ChatState c, int limit, int offset, long fromGateway) {
    olderHistory(p, g, c, limit, offset, fromGateway, true);
  }

  private void olderHistory (Pending p, TdApi.GetChatHistory g, ChatState c, int limit, int offset, long fromGateway, boolean retry) {
    // A live edit can put an isolated old row below the saved window. Read from the first gap
    // under the requested anchor, never from that isolated row. Deleted ids are legal gaps too:
    // use the actual page returned by the gateway, even when its ids are not consecutive.
    int needOlder = limit + offset;
    long top = fromGateway == Long.MAX_VALUE ? c.lastGatewayId() : fromGateway;
    int held = 0;
    while (held < needOlder && top - held > c.historyThrough && c.messages.containsKey(top - held)) held++;
    long missing = top - held;
    if (held >= needOlder || (top > 0 && missing <= c.historyThrough)) {
      answerHistory(p, c, fromGateway, limit, offset, 0);
      return;
    }
    boolean scrolling = fromGateway != Long.MAX_VALUE && offset == 0;
    if (g.onlyLocal || backend == null) {
      // Never jump past an unverified hole during a local-first load.
      answerHistory(p, c, fromGateway, limit, offset, missing + 1);
      return;
    }
    long before = fromGateway == Long.MAX_VALUE && held == 0 ? 0 : missing + 1;
    SusBackend b = backend;
    b.history(c.info.id, before, Math.max(needOlder, 30), onThread((page, error) -> {
      if (backend != b || chats.get(c.info.id) != c) {
        reply(p, notFound("Chat"));
        return;
      }
      if (error != null) {
        // An anchor alone is discarded by the loader. Returning it as a successful page
        // would permanently mark the top reached. Keep offline opening fast and retry only
        // a scroll with no usable older row, once, on a transient failure.
        if (scrolling && missing >= fromGateway - 1) {
          if (retry && error.retryAfterSeconds <= 0 && (error.code == 0 || error.code >= 500 || error.code == 408)) {
            postDelayed(() -> {
              if (backend == b && chats.get(c.info.id) == c) olderHistory(p, g, c, limit, offset, fromGateway, false);
              else reply(p, notFound("Chat"));
            }, 350);
          } else reply(p, toError(error));
        } else if (!c.messages.isEmpty()) {
          answerHistory(p, c, fromGateway, limit, offset, scrolling ? missing + 1 : 0);
        } else reply(p, toError(error));
        return;
      }
      for (SusModel.MessageInfo m : page.messages) {
        m.chatId = c.info.id;
        if (!CatchUp.stale(c.messages.get(m.id), m)) c.messages.put(m.id, m);
        reconcile(c, m);
      }
      if (!page.hasMore) c.historyThrough = Math.max(c.historyThrough, top == 0 ? c.lastGatewayId() : top);
      answerHistory(p, c, fromGateway, limit, offset, 0);
    }));
  }

  private void answerHistory (Pending p, ChatState c, long fromGateway, int limit, int offset, long floor) {
    List<TdApi.Message> out = new ArrayList<>();
    if (offset < 0) {
      List<SusModel.MessageInfo> newer = new ArrayList<>(c.messages.tailMap(fromGateway, false).values());
      int take = Math.min(-offset, newer.size());
      for (int i = take - 1; i >= 0; i--) {
        addNewestFirst(out, newer.get(i));
      }
    }
    int newerCount = out.size();
    boolean reachedEnd = true;
    for (SusModel.MessageInfo m : c.messages.headMap(fromGateway, true).descendingMap().values()) {
      if (m.id < floor || out.size() >= limit) {
        reachedEnd = false;
        break;
      }
      addNewestFirst(out, m);
    }
    // Unsent messages sit between the server's by id: add those inside the window this answer covers.
    boolean hasOutbox = false;
    for (Outbox.Item item : outbox.values()) if (item.chatId == c.info.id) { hasOutbox = true; break; }
    if (hasOutbox) {
      boolean newestIncluded = offset < 0 ? newerCount < -offset : fromGateway == Long.MAX_VALUE;
      long upper = newestIncluded ? Long.MAX_VALUE : (offset < 0 && newerCount > 0 ? out.get(0).id : TdFactory.toTdMessageId(fromGateway) + TdFactory.MAX_PARTS - 1);
      long lower = reachedEnd || out.isEmpty() ? Long.MIN_VALUE : out.get(out.size() - 1).id;
      List<TdApi.Message> local = outboxBetween(c.info.id, lower, upper);
      if (!local.isEmpty()) {
        out.addAll(local);
        out.sort((a, b) -> Long.compare(b.id, a.id));
      }
    }
    if (!out.isEmpty() && historyShown.add(c.info.id)) {
      // The emulator gate reads it: a chat opened offline shows its saved messages
      log("content chat: %s, %d messages", chatsFromStore || fromStore.contains(c.info.id) ? "phone" : "server", out.size());
    }
    reply(p, new TdApi.Messages(c.messages.size(), out.toArray(new TdApi.Message[0])));
  }

  /** Chats whose history was answered since the engine started (the first one is logged). */
  private final Set<Long> historyShown = new HashSet<>();

  private void setFavourite (Pending p, SusFunctions.SetFavourite s) {
    ChatState c = chats.get(s.chatId);
    long gatewayId = TdFactory.toGatewayMessageId(s.messageId);
    if (c == null || LocalChats.isLocal(s.chatId)) {
      reply(p, notFound("Chat"));
      return;
    }
    if (backend == null) {
      reply(p, new TdApi.Error(401, "Not signed in"));
      return;
    }
    // Not held here is fine (a star taken off from Favourites for a chat not opened yet): the gateway knows it.
    PendingChanges.Change ch = PendingChanges.Change.star(s.chatId, gatewayId, s.favourite, nowMs(), s.favourite ? favouriteEntry(c, c.messages.get(gatewayId)) : null);
    showStar(s.chatId, gatewayId, s.favourite, ch.entry);
    List<PendingChanges.Change> list = new ArrayList<>();
    list.add(ch);
    sendChanges(list, true, error -> reply(p, error != null ? toError(error) : new TdApi.Ok()));
  }

  private void forward (Pending p, SusFunctions.Forward fw) {
    ChatState from = chats.get(fw.fromChatId);
    ChatState to = chats.get(fw.toChatId);
    if (from == null || to == null || backend == null) {
      reply(p, notFound("Chat"));
      return;
    }
    java.util.TreeMap<Long, SusModel.MessageInfo> picked = new java.util.TreeMap<>();
    for (long id : fw.messageIds) {
      SusModel.MessageInfo m = from.messages.get(TdFactory.toGatewayMessageId(id));
      if (m != null) picked.put(m.id, m);
    }
    if (picked.isEmpty()) {
      reply(p, notFound("Message"));
      return;
    }
    List<SusModel.MessageInfo> queue = new ArrayList<>(picked.values());
    SusBackend b = backend;
    forwardNext(p, b, to, queue, 0);
  }

  private void forwardNext (Pending p, SusBackend b, ChatState to, List<SusModel.MessageInfo> queue, int i) {
    if (i >= queue.size()) {
      reply(p, new TdApi.Ok());
      return;
    }
    SusModel.MessageInfo m = queue.get(i);
    List<String> fileIds = new ArrayList<>();
    for (SusModel.AttachmentInfo a : m.attachments) {
      if (!a.missing && a.fileId != null && !a.fileId.isEmpty()) fileIds.add(a.fileId);
    }
    String text = m.text == null ? "" : m.text;
    if (text.trim().isEmpty() && fileIds.isEmpty()) {
      forwardNext(p, b, to, queue, i + 1);
      return;
    }
    b.sendText(to.info.id, UUID.randomUUID().toString(), text, fileIds, onThread((sent, error) -> {
      if (backend != b) return;
      if (error != null) {
        reply(p, toError(error));
        return;
      }
      if (sent != null) {
        sent.chatId = to.info.id;
        applyMessage(sent);
      }
      forwardNext(p, b, to, queue, i + 1);
    }));
  }

  /** Removes gateway messages (all their parts) and any extra TdApi ids, and tells the UI. */
  private void removeMessages (ChatState c, long[] extraTdIds, java.util.Collection<Long> gatewayIds) {
    java.util.LinkedHashSet<Long> ids = new java.util.LinkedHashSet<>();
    if (extraTdIds != null) for (long id : extraTdIds) ids.add(id);
    for (long gw : gatewayIds) {
      SusModel.MessageInfo gone = c.messages.remove(gw);
      if (gone != null) {
        for (TdApi.Message part : tdMessages(gone)) ids.add(part.id);
      } else {
        ids.add(TdFactory.toTdMessageId(gw));
      }
      if (c.info.lastMessage != null && c.info.lastMessage.id == gw) {
        c.info.lastMessage = c.messages.isEmpty() ? null : c.messages.lastEntry().getValue();
      }
    }
    if (ids.isEmpty()) return;
    long[] all = new long[ids.size()];
    int k = 0;
    for (long id : ids) all[k++] = id;
    emit(new TdApi.UpdateDeleteMessages(c.info.id, all, true, false));
    emitLastMessage(c);
  }

  private void addNewestFirst (List<TdApi.Message> out, SusModel.MessageInfo m) {
    List<TdApi.Message> parts = tdMessages(m);
    for (int i = parts.size() - 1; i >= 0; i--) out.add(parts.get(i));
  }

  private void sendMessage (Pending p, TdApi.SendMessage s) {
    ChatState c = chats.get(s.chatId);
    if (c == null || backend == null) {
      reply(p, notFound("Chat"));
      return;
    }
    replyForNextSend = s.replyTo;
    try {
      sendMessageWithReply(p, c, s);
    } finally {
      replyForNextSend = null;
    }
  }

  /**
   * The reply of the send being made (Telegram X's reply bar): the next outbox item takes it, so a media send or the
   * first file of an album carries it too. Set only for the duration of one SendMessage / SendMessageAlbum.
   */
  private TdApi.InputMessageReplyTo replyForNextSend;

  private void sendMessageWithReply (Pending p, ChatState c, TdApi.SendMessage s) {
    if (!(s.inputMessageContent instanceof TdApi.InputMessageText)) {
      sendMedia(p, c, s.inputMessageContent);
      return;
    }
    TdApi.FormattedText text = ((TdApi.InputMessageText) s.inputMessageContent).text;
    String body = text != null && text.text != null ? text.text : "";
    if (body.trim().isEmpty()) {
      reply(p, new TdApi.Error(400, "Message must be non-empty"));
      return;
    }
    boolean clearDraft = ((TdApi.InputMessageText) s.inputMessageContent).clearDraft;
    // Sent while two versions are kept: the other one stays the chat's draft.
    DraftConflicts.Other over = clearDraft ? draftConflicts.get(c.info.id) : null;
    if (over != null) sentOverConflict(c, over);
    else if (clearDraft) setDraft(c, null); // TDLib: the sent text was the draft
    Outbox.Item item = newOutboxItem(c, body);
    if (over != null) {
      item.draftAt = over.updatedAt - 1; // the gateway clears the draft as of then: the other device's is newer and stays
      saveOutbox();
    }
    item.mentions = Mentions.fromEntities(body, text.entities);
    if (!item.mentions.isEmpty()) {
      saveOutbox();
      log("send %d mention(s)", item.mentions.size());
    }
    if (s.inputMessageContent instanceof SusFunctions.CommentsMessage) {
      item.prompt = ((SusFunctions.CommentsMessage) s.inputMessageContent).prompt;
      saveOutbox();
      log("send comments (%d chars for the bot)", item.prompt.length());
    }
    TdApi.Message pending = outboxMessage(item, null);
    reply(p, pending);
    emit(new TdApi.UpdateNewMessage(pending));
    emit(new TdApi.UpdateChatLastMessage(c.info.id, pending, positions(c)));
    attempt(item);
  }

  // Outbox: unconfirmed outgoing messages, retried with the same client id (SendRetry), kept across restarts.

  private Outbox.Item newOutboxItem (ChatState c, String text) {
    return newOutboxItem(c, text, null);
  }

  private Outbox.Item newOutboxItem (ChatState c, String text, List<Outbox.Part> parts) {
    Outbox.Item item = new Outbox.Item();
    item.chatId = c.info.id;
    item.clientId = UUID.randomUUID().toString();
    item.sendingId = ++sendingCounter;
    item.localId = TdFactory.toTdMessageId(c.newestGatewayId()) + TdFactory.PENDING_ID_BASE + item.sendingId;
    if (parts != null) {
      item.parts.addAll(parts);
      sendingCounter += item.assignIds(item.localId) - 1;
    }
    item.date = (int) (System.currentTimeMillis() / 1000L);
    item.text = text != null ? text : "";
    if (replyForNextSend != null) {
      item.replyTo = TdFactory.replyTargetGatewayId(replyForNextSend, c.info.id);
      item.replyQuote = TdFactory.replyQuote(replyForNextSend);
      if (item.replyTo == 0) log("reply to a message without a gateway id: sent as a plain message");
      replyForNextSend = null; // an album: its first file is the reply
    }
    outbox.put(item.clientId, item);
    saveOutbox();
    return item;
  }

  private void saveOutbox () {
    if (outboxStore != null) outboxStore.save(new ArrayList<>(outbox.values()));
  }

  private Outbox.Item outboxItem (long chatId, long tdMessageId) {
    for (Outbox.Item item : outbox.values()) {
      if (item.chatId == chatId && item.owns(tdMessageId)) return item;
    }
    return null;
  }

  /** The owner deleted bubble [id] of an unsent message: that file goes, the message with its last file. */
  private void removeUnsent (Outbox.Item item, long id) {
    Outbox.Part part = item.part(id);
    if (part != null && item.parts.size() > 1) {
      boolean hadText = item.last() == part;
      item.parts.remove(part);
      if (item.localId == id) item.localId = item.parts.get(0).id;
      if (hadText) {
        // The text moves to the file that is now the last one.
        Outbox.Part last = item.last();
        last.content = null;
        emit(new TdApi.UpdateMessageContent(item.chatId, last.id, outboxMessage(item, last).content));
      }
      return;
    }
    outbox.remove(item.clientId);
    item.retryToken++;
    item.retryScheduled = false;
  }

  private static TdApi.Error outboxError (Outbox.Item item) {
    String message = item.errorMessage != null && !item.errorMessage.isEmpty() ? item.errorMessage : "Not sent";
    return new TdApi.Error(item.errorCode != 0 ? item.errorCode : 400, message);
  }

  /** The bubbles of an unconfirmed message, one per file. */
  private List<TdApi.Message> outboxMessages (Outbox.Item item) {
    List<TdApi.Message> out = new ArrayList<>();
    if (item.parts.isEmpty()) {
      out.add(outboxMessage(item, null));
    } else {
      for (Outbox.Part part : item.parts) out.add(outboxMessage(item, part));
    }
    return out;
  }

  private static List<SusModel.AttachmentInfo> attachmentsOf (Outbox.Item item) {
    List<SusModel.AttachmentInfo> out = new ArrayList<>(item.parts.size());
    for (Outbox.Part part : item.parts) out.add(part.file);
    return out;
  }

  /** The bubble for an unconfirmed message or one of its files: sending (clock) or failed (red mark, Resend). */
  private TdApi.Message outboxMessage (Outbox.Item item, Outbox.Part part) {
    TdApi.Message m = TdFactory.pendingMessage(item.chatId, part != null ? part.id : item.localId, Mentions.markdown(item.text, item.mentions), item.sendingId);
    m.date = item.date;
    if (part != null) {
      if (part.content == null) {
        // The bubble shows the phone's own file (with upload progress), never a second entry for the same file.
        if (part.entry == null && part.file.localPath != null && new File(part.file.localPath).isFile()) {
          part.entry = files.forLocal(new File(part.file.localPath), part.file.name, part.file.mimeType);
          part.entry.width = part.file.width;
          part.entry.height = part.file.height;
          part.entry.duration = part.file.duration;
          if (part.uploadedFileId != null) {
            part.entry.uploaded = true;
            files.bindGatewayId(part.entry, part.uploadedFileId);
          }
        }
        part.content = files.content(part.file, Mentions.emphasize(Markdown.parse(part == item.last() ? Mentions.markdown(item.text, item.mentions) : "")), part.entry);
      }
      m.content = part.content;
      List<SusModel.AttachmentInfo> attachments = attachmentsOf(item);
      m.mediaAlbumId = TdFactory.albumIds(attachments, attachments.size(), item.parts.get(0).id)[item.parts.indexOf(part)];
    }
    m.replyTo = TdFactory.replyTo(item.chatId, item.replyTo, item.replyQuote);
    fillReply(m);
    if (item.failed) m.sendingState = new TdApi.MessageSendingStateFailed(outboxError(item), true, false, false, false, 0, 0);
    return m;
  }

  /** One send attempt (upload first if the file is not on the server yet). */
  private void attempt (Outbox.Item item) {
    SusBackend b = backend;
    if (b == null || item.inFlight || item.failed || outbox.get(item.clientId) != item) return;
    item.inFlight = true;
    item.retryScheduled = false;
    item.retryToken++;
    item.attempts++;
    uploadNext(item, b);
  }

  /**
   * Uploads the files that are not on the server yet, one at a time, then sends the one message naming them all. The
   * largest goes first: if the server refuses a file for its size, it does so before the others were uploaded.
   */
  private void uploadNext (Outbox.Item item, SusBackend b) {
    Outbox.Part next = null;
    long nextSize = -1;
    for (Outbox.Part part : item.parts) {
      if (part.uploadedFileId != null) continue;
      File file = part.file.localPath != null ? new File(part.file.localPath) : null;
      long size = file != null && file.isFile() ? file.length() : part.file.size;
      if (size > SusFiles.maxUploadBytes) {
        item.inFlight = false;
        markFailed(item, 413, tooLarge(part.file.name));
        return;
      }
      if (file == null || !file.isFile() || file.length() == 0) {
        item.inFlight = false;
        markFailed(item, 400, named(item, part, "The file is no longer on this phone"));
        return;
      }
      if (file.length() > nextSize) {
        next = part;
        nextSize = file.length();
      }
    }
    if (next == null) {
      postText(item, b);
      return;
    }
    Outbox.Part part = next;
    File file = new File(part.file.localPath);
    if (part.entry == null) part.entry = files.forLocal(file, part.file.name, part.file.mimeType);
    SusFiles.Entry entry = part.entry;
    entry.uploading = true;
    b.upload(file, part.file, (done, total) -> post(() -> {
      entry.uploadedSize = done;
      emitFile(entry);
    }), onThread((uploaded, error) -> {
      if (backend != b) return;
      entry.uploading = false;
      if (error != null) {
        item.inFlight = false;
        emitFile(entry);
        if (outbox.get(item.clientId) == item) attemptFailed(item, new SusException(error.code, named(item, part, error.getMessage())));
        return;
      }
      entry.uploaded = true;
      files.bindGatewayId(entry, uploaded.fileId);
      if (uploaded.name != null && !uploaded.name.isEmpty()) entry.name = uploaded.name; // the cache path is by the server's name
      emitFile(entry);
      keepSentCopy(entry);
      part.uploadedFileId = uploaded.fileId;
      if (outbox.get(item.clientId) != item) {
        item.inFlight = false; // deleted while uploading
        return;
      }
      saveOutbox();
      uploadNext(item, b);
    }));
  }

  /** An error about one file of a message with several says which. */
  private static String named (Outbox.Item item, Outbox.Part part, String message) {
    return item.parts.size() > 1 ? part.file.name + ": " + message : message;
  }

  private static String tooLarge (String name) {
    long mb = SusFiles.maxUploadBytes >> 20;
    String limit = mb >= 1024 && mb % 1024 == 0 ? (mb >> 10) + " GB" : mb + " MB";
    return name + " is larger than " + limit + " and can't be sent";
  }

  private static String tooMany (int files) {
    return (files == 1 ? "1 file" : files + " files") + " didn't fit: a message holds up to " + AlbumPlan.MAX_FILES + ". Resend to send them as the next one";
  }

  private void postText (Outbox.Item item, SusBackend b) {
    List<String> ids = null;
    if (!item.parts.isEmpty()) {
      ids = new ArrayList<>();
      for (Outbox.Part part : item.parts) ids.add(part.uploadedFileId);
    }
    if (item.replyTo > 0) log("send reply to %d (quote %d chars)", item.replyTo, item.replyQuote == null ? 0 : item.replyQuote.length());
    b.sendText(item.chatId, item.clientId, item.text, ids, item.replyTo, item.replyQuote, item.prompt, item.mentions, item.draftAt(), onThread((sent, error) -> {
      if (backend != b) return;
      item.inFlight = false;
      if (outbox.get(item.clientId) != item) return; // already confirmed over the live stream, or deleted
      if (error != null) {
        attemptFailed(item, error);
        return;
      }
      sent.chatId = item.chatId;
      sent.clientId = item.clientId;
      applyMessage(sent);
    }));
  }

  private void attemptFailed (Outbox.Item item, SusException error) {
    log("send attempt %d failed: code=%d", item.attempts, error.code);
    if (SendRetry.shouldRetry(item.attempts, error.code)) {
      // Still shows as sending; tried again after the backoff, or at once when the live connection is back.
      item.retryScheduled = true;
      int token = ++item.retryToken;
      saveOutbox();
      postDelayed(() -> {
        if (item.retryToken == token && item.retryScheduled) {
          log("send retry %d", item.attempts + 1);
          attempt(item);
        }
      }, SendRetry.delayMs(item.attempts) / Math.max(1, SendRetry.testSpeedUp));
      return;
    }
    markFailed(item, error.code, error.getMessage());
  }

  private void markFailed (Outbox.Item item, int code, String message) {
    item.failed = true;
    item.retryScheduled = false;
    item.errorCode = code;
    item.errorMessage = message != null ? message : "";
    saveOutbox();
    log("send failed for good: code=%d after %d attempt(s)", code, item.attempts);
    for (TdApi.Message failed : outboxMessages(item)) {
      emit(new TdApi.UpdateMessageSendFailed(failed, failed.id, outboxError(item)));
    }
  }

  /** The live connection is back: messages waiting for a retry go now instead of after their backoff. */
  private void retryWaitingNow () {
    for (Outbox.Item item : new ArrayList<>(outbox.values())) {
      if (item.retryScheduled && !item.inFlight && !item.failed) {
        log("send retry %d (connection back)", item.attempts + 1);
        attempt(item);
      }
    }
  }

  /** After a start: messages that were still being sent when the app was killed go again (same client id). */
  private void resumeOutbox () {
    for (Outbox.Item item : new ArrayList<>(outbox.values())) {
      if (!item.failed && !item.inFlight) attempt(item);
    }
  }

  /** Resend (by hand): the failed bubble moves to the bottom and is sent again with its client id. */
  private Outbox.Item resend (Outbox.Item item) {
    ChatState c = chats.get(item.chatId);
    long[] oldIds = item.ids();
    item.sendingId = ++sendingCounter;
    sendingCounter += item.assignIds(TdFactory.toTdMessageId(c != null ? c.newestGatewayId() : TdFactory.toGatewayMessageId(oldIds[0])) + TdFactory.PENDING_ID_BASE + item.sendingId) - 1;
    item.date = (int) (System.currentTimeMillis() / 1000L);
    item.failed = false;
    item.attempts = 0;
    item.errorCode = 0;
    item.errorMessage = "";
    saveOutbox();
    emit(new TdApi.UpdateDeleteMessages(item.chatId, oldIds, true, false));
    List<TdApi.Message> pending = outboxMessages(item);
    for (TdApi.Message m : pending) emit(new TdApi.UpdateNewMessage(m));
    if (c != null) emit(new TdApi.UpdateChatLastMessage(c.info.id, pending.get(pending.size() - 1), positions(c)));
    attempt(item);
    return item;
  }

  /** The gateway's delivery state of an owner message changed: the bubble's clock / red mark follows (TDLib's updates). */
  private void emitDelivery (TdApi.Message part, SusModel.MessageInfo was, SusModel.MessageInfo now) {
    log("delivery chat=%d id=%d %s -> %s", now.chatId, now.id, was.delivery, now.delivery);
    if (Delivery.FAILED.equals(now.delivery)) {
      emit(new TdApi.UpdateMessageSendFailed(part, part.id, Delivery.error(now)));
    } else if (Delivery.WAITING.equals(now.delivery)) {
      emit(new TdApi.UpdateDeleteMessages(now.chatId, new long[] {part.id}, true, false));
      emit(new TdApi.UpdateNewMessage(part));
    } else {
      emit(new TdApi.UpdateMessageSendSucceeded(part, part.id));
    }
  }

  /** Resend of a message the gateway holds as failed: same client id, the gateway queues it again under that key. */
  private TdApi.Message resendStored (ChatState c, SusModel.MessageInfo m) {
    SusModel.MessageInfo waiting = Delivery.resent(m);
    c.messages.put(m.id, waiting);
    TdApi.Message part = tdMessages(waiting).get(0);
    emit(new TdApi.UpdateDeleteMessages(c.info.id, new long[] {part.id}, true, false));
    emit(new TdApi.UpdateNewMessage(part));
    SusBackend b = backend;
    List<String> fileIds = new ArrayList<>();
    for (SusModel.AttachmentInfo a : m.attachments) if (a.fileId != null && !a.fileId.isEmpty()) fileIds.add(a.fileId);
    // As of when it was first sent (a draft typed since stays), and never over a kept other version of the draft.
    DraftConflicts.Other over = draftConflicts.get(c.info.id);
    long draftAt = over != null ? Math.min(m.date * 1000L, over.updatedAt - 1) : m.date * 1000L;
    b.sendText(c.info.id, m.clientId, m.text, fileIds, m.replyTo, m.replyQuote, null, m.mentions, draftAt, onThread((stored, error) -> {
      if (backend != b) return;
      if (error != null) {
        SusModel.MessageInfo failed = Delivery.failedLocally(waiting, error.code, error.getMessage());
        applyMessage(failed);
        return;
      }
      stored.chatId = c.info.id;
      applyMessage(stored);
    }));
    return part;
  }

  private void resendMessages (Pending p, TdApi.ResendMessages r) {
    List<TdApi.Message> out = new ArrayList<>();
    ChatState chat = chats.get(r.chatId);
    for (long id : r.messageIds) {
      Outbox.Item item = outboxItem(r.chatId, id);
      if (item != null && item.failed) {
        out.addAll(outboxMessages(resend(item))); // all its files; their other ids in this request are then no longer known
        continue;
      }
      SusModel.MessageInfo stored = chat != null ? chat.messages.get(TdFactory.toGatewayMessageId(id)) : null;
      if (stored != null && Delivery.canResend(stored) && backend != null) out.add(resendStored(chat, stored));
    }
    if (out.isEmpty()) {
      reply(p, new TdApi.Error(400, "Message can't be resent"));
      return;
    }
    reply(p, new TdApi.Messages(out.size(), out.toArray(new TdApi.Message[0])));
  }

  /** Edit of a failed message: new text, then sent again (same client id: if the server did get the first text, that one stays). */
  private void editUnsent (Pending p, long chatId, long messageId, TdApi.FormattedText text) {
    Outbox.Item item = outboxItem(chatId, messageId);
    if (item == null || !item.failed) {
      reply(p, new TdApi.Error(400, "Message can't be edited"));
      return;
    }
    String body = text != null && text.text != null ? text.text : "";
    if (body.trim().isEmpty() && item.parts.isEmpty()) {
      reply(p, new TdApi.Error(400, "Message must be non-empty"));
      return;
    }
    item.text = body;
    item.mentions = Mentions.fromEntities(body, text != null ? text.entities : null);
    Outbox.Part shown = item.last(); // the part with the text
    if (shown != null) shown.content = null;
    saveOutbox();
    TdApi.Message edited = outboxMessage(item, shown);
    emit(new TdApi.UpdateMessageContent(chatId, edited.id, edited.content));
    reply(p, edited);
    post(() -> {
      if (outbox.get(item.clientId) == item && item.failed) resend(item);
    });
  }

  /** An unsent message that can be taken back into the field: not on the wire now, text only (files stay queued). */
  static boolean canTakeBack (Outbox.Item item) {
    return (item.failed || !item.inFlight) && item.parts.isEmpty() && item.prompt == null;
  }

  /** SusFunctions.EditLast: the newest unsent message taken back, else the owner's last sent one copied. */
  private void editLast (Pending p, long chatId) {
    Outbox.Item newest = null;
    for (Outbox.Item item : outbox.values()) {
      if (item.chatId == chatId && canTakeBack(item) && (newest == null || item.localId > newest.localId)) newest = item;
    }
    if (newest != null) {
      outbox.remove(newest.clientId);
      newest.retryToken++;
      newest.retryScheduled = false;
      saveOutbox();
      emit(new TdApi.UpdateDeleteMessages(chatId, newest.ids(), true, false));
      log("edit last: took back an unsent message in %d", chatId);
      reply(p, new TdApi.Text("unsent\n" + newest.text));
      return;
    }
    ChatState c = chats.get(chatId);
    if (c != null) {
      for (SusModel.MessageInfo m : c.messages.descendingMap().values()) {
        if (m.fromBot || m.text == null || m.text.trim().isEmpty()) continue;
        reply(p, new TdApi.Text("copy\n" + m.text));
        return;
      }
    }
    reply(p, new TdApi.Error(404, "No message to edit"));
  }

  /** The outbox's messages of a chat within [lower, upper] (TdApi ids), newest first. */
  private List<TdApi.Message> outboxBetween (long chatId, long lower, long upper) {
    List<TdApi.Message> out = new ArrayList<>();
    for (Outbox.Item item : outbox.values()) {
      if (item.chatId != chatId) continue;
      for (TdApi.Message m : outboxMessages(item)) if (m.id >= lower && m.id <= upper) out.add(m);
    }
    out.sort((a, b) -> Long.compare(b.id, a.id));
    return out;
  }

  /** A message from the server carries the client id of one still in the outbox: the server has it, drop the local bubble. */
  private void reconcile (ChatState c, SusModel.MessageInfo m) {
    Outbox.Item item = m.clientId != null ? outbox.get(m.clientId) : null;
    if (item == null || item.chatId != c.info.id) return;
    outbox.remove(item.clientId);
    item.retryToken++;
    item.retryScheduled = false;
    saveOutbox();
    emit(new TdApi.UpdateDeleteMessages(c.info.id, item.ids(), true, false));
  }


  // Files

  private final Map<Integer, List<Pending>> downloadWaiters = new HashMap<>();

  private void emitFile (SusFiles.Entry e) {
    emit(new TdApi.UpdateFile(files.td(e)));
  }

  private void downloadFile (Pending p, TdApi.DownloadFile d) {
    SusFiles.Entry e = files.get(d.fileId);
    FileStats.downloadAsked.incrementAndGet();
    log("file %d: download asked (known=%b, gateway=%b, local=%b)", d.fileId, e != null, e != null && !e.gatewayId.isEmpty(), e != null && SusFiles.hasLocal(e));
    if (e == null) {
      FileStats.note("download asked for an unknown file id");
      reply(p, notFound("File"));
      return;
    }
    if (SusFiles.hasLocal(e)) {
      reply(p, files.td(e));
      return;
    }
    e.downloaded = false;
    if (d.synchronous) {
      List<Pending> waiting = downloadWaiters.get(e.id);
      if (waiting == null) downloadWaiters.put(e.id, waiting = new ArrayList<>());
      waiting.add(p);
    }
    if (!startDownload(e)) {
      FileStats.note("download asked for a file without a gateway id");
      List<Pending> waiting = downloadWaiters.remove(e.id);
      if (waiting != null) for (Pending w : waiting) if (w != p) reply(w, new TdApi.Error(400, "File cannot be downloaded"));
      reply(p, new TdApi.Error(400, "File cannot be downloaded"));
      return;
    }
    if (!d.synchronous) {
      reply(p, files.td(e));
    }
  }

  /** Starts fetching a gateway file into the cache (once); false when it cannot be fetched. */
  private boolean startDownload (SusFiles.Entry e) {
    if (e.downloading) return true;
    SusBackend b = backend;
    File dest = files.cachedFile(e);
    if (b == null || dest == null) return false;
    e.downloading = true;
    FileStats.downloadsStarted.incrementAndGet();
    emitFile(e);
    b.download(e.gatewayId, dest, (done, total) -> post(() -> {
      if (!e.downloading) return;
      e.downloadedSize = done;
      if (total > 0) e.size = total;
      emitFile(e);
    }), onThread((file, error) -> {
      e.downloading = false;
      if (error == null) {
        files.markLocal(e, file.getPath());
        FileStats.downloadsDone.incrementAndGet();
      } else {
        FileStats.downloadsFailed.incrementAndGet();
        FileStats.note("download failed: " + error.code);
        log("download %d failed: %s", e.id, error.getMessage());
      }
      emitFile(e);
      List<Pending> waiting = downloadWaiters.remove(e.id);
      if (waiting != null) {
        for (Pending w : waiting) reply(w, error == null ? files.td(e) : toError(error));
      }
    }));
    return true;
  }

  /** Photos up to this size are fetched by the engine itself. */
  static final long PREFETCH_MAX = 20L << 20;

  /**
   * Photos are fetched as soon as a message with one is handed to Telegram X, whatever Telegram X's own
   * auto-download decides (data saver, which is on while roaming by default, mobile limits, a chat type it does
   * not expect): these are the user's own chats, and a photo bubble without its picture is an empty rectangle
   * (the gateway sends no thumbnail). The finished download reaches the bubble as an ordinary updateFile.
   */
  private void prefetchPhotos () {
    if (files.unseenPhotos.isEmpty()) return;
    List<SusFiles.Entry> todo = new ArrayList<>(files.unseenPhotos);
    files.unseenPhotos.clear();
    post(() -> {
      for (SusFiles.Entry e : todo) {
        if (SusFiles.hasLocal(e) || e.downloading || e.gatewayId.isEmpty() || e.size > PREFETCH_MAX) continue;
        if (startDownload(e)) FileStats.prefetched.incrementAndGet();
      }
    });
  }

  /**
   * A sent file stays on this phone under its gateway id, where a downloaded one would be: the source can be a
   * camera shot in Telegram X's private folder, a generated or shared temporary file, which go away. The bubble
   * then keeps its picture after confirmation, catch-up and a restart, without downloading what was just sent.
   */
  private void keepSentCopy (SusFiles.Entry e) {
    File src = new File(e.localPath);
    File dest = files.cachedFile(e);
    if (dest == null || dest.getAbsolutePath().equals(src.getAbsolutePath())) return;
    if (!src.isFile()) {
      FileStats.sentKeepFailed.incrementAndGet();
      FileStats.note("sent file gone before it was kept");
      return;
    }
    Thread t = new Thread(() -> {
      File part = new File(dest.getPath() + ".part");
      try {
        dest.getParentFile().mkdirs();
        java.nio.file.Files.copy(src.toPath(), part.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        if (part.length() != src.length() || !part.renameTo(dest)) throw new java.io.IOException("incomplete copy");
      } catch (Throwable error) {
        part.delete();
        FileStats.sentKeepFailed.incrementAndGet();
        FileStats.note("sent copy not kept: " + error.getClass().getSimpleName());
        log("file %d: sent copy not kept: %s", e.id, error);
        return;
      }
      post(() -> {
        if (dest.isFile()) {
          FileStats.sentKept.incrementAndGet();
          files.markLocal(e, dest.getPath());
          emitFile(e);
        }
      });
    }, "Suslik sent copy");
    t.setDaemon(true);
    t.start();
  }

  private final Map<Long, SusFiles.Entry> generations = new HashMap<>();
  private long nextGenerationId = 1;

  /**
   * TDLib's file generation: the app asks for a file it will produce itself (voice
   * recordings, converted media); we name the destination, it writes there and finishes.
   */
  private void preliminaryUpload (Pending p, TdApi.PreliminaryUploadFile u) {
    if (u.file instanceof TdApi.InputFileGenerated) {
      TdApi.InputFileGenerated g = (TdApi.InputFileGenerated) u.file;
      String name = u.fileType instanceof TdApi.FileTypeVoiceNote ? "voice.ogg" : u.fileType instanceof TdApi.FileTypeVideoNote ? "video.mp4" : "file";
      SusFiles.Entry e = files.forGeneration(name);
      long generationId = nextGenerationId++;
      generations.put(generationId, e);
      reply(p, files.td(e));
      emit(new TdApi.UpdateFileGenerationStart(generationId, g.originalPath, e.localPath, g.conversion));
      return;
    }
    String path = localPath(u.file);
    if (path == null || !new File(path).isFile()) {
      reply(p, new TdApi.Error(400, "File not found"));
      return;
    }
    File file = new File(path);
    reply(p, files.td(files.forLocal(file, file.getName(), mimeFor(file.getName(), "application/octet-stream"))));
  }

  /** Local path behind an InputFile (TGX sends local paths, or "generated" files from a path). */
  private String localPath (TdApi.InputFile f) {
    if (f instanceof TdApi.InputFileLocal) return ((TdApi.InputFileLocal) f).path;
    if (f instanceof TdApi.InputFileGenerated) return ((TdApi.InputFileGenerated) f).originalPath;
    if (f instanceof TdApi.InputFileId) {
      SusFiles.Entry e = files.get(((TdApi.InputFileId) f).id);
      return e != null && !e.localPath.isEmpty() && new File(e.localPath).isFile() ? e.localPath : null;
    }
    return null;
  }

  private static String mimeFor (String name, String fallback) {
    String n = name.toLowerCase(java.util.Locale.ROOT);
    int dot = n.lastIndexOf('.');
    String ext = dot >= 0 ? n.substring(dot + 1) : "";
    switch (ext) {
      case "jpg": case "jpeg": return "image/jpeg";
      case "png": return "image/png";
      case "webp": return "image/webp";
      case "gif": return "image/gif";
      case "heic": return "image/heic";
      case "mp4": return "video/mp4";
      case "mov": return "video/quicktime";
      case "webm": return "video/webm";
      case "ogg": case "oga": case "opus": return "audio/ogg";
      case "mp3": return "audio/mpeg";
      case "m4a": return "audio/mp4";
      case "pdf": return "application/pdf";
      case "txt": return "text/plain";
      default: return fallback;
    }
  }

  private void sendAlbum (Pending p, TdApi.SendMessageAlbum a) {
    ChatState c = chats.get(a.chatId);
    if (c == null || backend == null) {
      reply(p, notFound("Chat"));
      return;
    }
    if (hasVideoMessage(java.util.Arrays.asList(a.inputMessageContents))) {
      log("send refused: a video message in an album");
      reply(p, new TdApi.Error(400, VIDEO_MESSAGES_REFUSED));
      return;
    }
    List<TdApi.Message> sent = new ArrayList<>();
    List<Runnable> afterReply = new ArrayList<>();
    replyForNextSend = a.replyTo; // the first message carries the reply
    try {
      startAttachments(c, java.util.Arrays.asList(a.inputMessageContents), sent, afterReply);
    } finally {
      replyForNextSend = null;
    }
    if (sent.isEmpty()) {
      reply(p, new TdApi.Error(400, "This kind of message cannot be sent"));
    } else {
      reply(p, new TdApi.Messages(sent.size(), sent.toArray(new TdApi.Message[0])));
    }
    for (Runnable r : afterReply) r.run();
  }

  /** Why a round video message (TdApi.InputMessageVideoNote) never goes: the composer records voice only. */
  static final String VIDEO_MESSAGES_REFUSED = "Video messages are not sent in Suslik: record a voice message";

  private static boolean hasVideoMessage (List<TdApi.InputMessageContent> contents) {
    for (TdApi.InputMessageContent content : contents) {
      if (content instanceof TdApi.InputMessageVideoNote) return true;
    }
    return false;
  }

  private void sendMedia (Pending p, ChatState c, TdApi.InputMessageContent content) {
    if (hasVideoMessage(java.util.Collections.singletonList(content))) {
      log("send refused: a video message");
      reply(p, new TdApi.Error(400, VIDEO_MESSAGES_REFUSED));
      return;
    }
    List<TdApi.Message> sent = new ArrayList<>();
    List<Runnable> afterReply = new ArrayList<>();
    startAttachments(c, java.util.Collections.singletonList(content), sent, afterReply);
    reply(p, sent.isEmpty() ? new TdApi.Error(400, "This kind of message cannot be sent") : sent.get(0));
    for (Runnable r : afterReply) r.run();
  }

  /** One file of a send being started. */
  private static final class Prepared {
    final Outbox.Part part = new Outbox.Part();
    String caption = "";
    /** Telegram X makes the file first. */
    TdApi.InputFileGenerated generate;
    /** Why this file cannot go: it gets its own failed bubble with this error, the others still go together. */
    String problem;
    int problemCode;
  }

  /**
   * Shows the bubbles of one message at once (one per file) and, after the answer to Telegram X (which adds the sending
   * bubbles from it), starts making and uploading its files. Files that cannot go are kept apart as failed bubbles, and so
   * are those past the gateway's limit per message: the bot still gets one turn, and Resend sends them as the next one.
   */
  private void startAttachments (ChatState c, List<TdApi.InputMessageContent> contents, List<TdApi.Message> sent, List<Runnable> afterReply) {
    List<Prepared> good = new ArrayList<>();
    List<Prepared> bad = new ArrayList<>();
    for (TdApi.InputMessageContent content : contents) {
      Prepared prepared = prepare(content);
      if (prepared == null) continue;
      (prepared.problem != null ? bad : good).add(prepared);
    }
    List<Prepared> extra = new ArrayList<>();
    if (good.size() > AlbumPlan.MAX_FILES) {
      List<Prepared> past = good.subList(AlbumPlan.MAX_FILES, good.size());
      extra.addAll(past);
      // Telegram X puts the caption on the last file; it belongs to the message that goes.
      for (Prepared prepared : extra) {
        Prepared first = good.get(0);
        if (!prepared.caption.isEmpty()) first.caption = first.caption.isEmpty() ? prepared.caption : first.caption + "\n" + prepared.caption;
        prepared.caption = "";
      }
      past.clear();
    }
    // One message is one bubble with the pictures on top: they go first, so the bubble never reorders once it is sent.
    List<Prepared> ordered = TdFactory.mediaFirst(good, prepared -> prepared.part.file.mimeType);
    good.clear();
    good.addAll(ordered);
    if (!good.isEmpty()) {
      StringBuilder caption = new StringBuilder();
      List<Outbox.Part> parts = new ArrayList<>();
      for (Prepared prepared : good) {
        parts.add(prepared.part);
        if (!prepared.caption.isEmpty()) caption.append(caption.length() > 0 ? "\n" : "").append(prepared.caption);
      }
      // A caption is a message to the bot like a text send: the chat's pending comments go with it.
      TextComments.Outgoing withComments = caption.toString().trim().isEmpty() ? null : comments.take(c.info.id, caption.toString(), java.util.TimeZone.getDefault());
      Outbox.Item item = newOutboxItem(c, withComments != null ? withComments.text : caption.toString(), parts);
      if (withComments != null) {
        item.prompt = withComments.prompt;
        log("send comments with a caption (%d chars for the bot)", item.prompt.length());
        emit(new TdApi.UpdateChatDraftMessage(c.info.id, drafts.get(c.info.id), positions(c)));
        draftChanged(c.info.id);
      }
      saveOutbox();
      List<TdApi.Message> pending = outboxMessages(item);
      for (TdApi.Message m : pending) emit(new TdApi.UpdateNewMessage(m));
      emit(new TdApi.UpdateChatLastMessage(c.info.id, pending.get(pending.size() - 1), positions(c)));
      sent.addAll(pending);
      // Marked now: the live connection coming back must not start this before the files exist.
      item.inFlight = false;
      for (Prepared prepared : good) {
        if (prepared.generate != null) {
          prepared.part.generating = true;
          item.inFlight = true;
        }
      }
      afterReply.add(() -> {
        for (Prepared prepared : good) {
          if (prepared.generate != null) startGeneration(item, prepared);
        }
        if (!item.anyGenerating()) attempt(item);
      });
    }
    for (int from = 0; from < extra.size(); from += AlbumPlan.MAX_FILES) {
      List<Prepared> batch = new ArrayList<>(extra.subList(from, Math.min(extra.size(), from + AlbumPlan.MAX_FILES)));
      List<Outbox.Part> parts = new ArrayList<>();
      for (Prepared prepared : batch) parts.add(prepared.part);
      Outbox.Item item = newOutboxItem(c, "", parts);
      item.failed = true;
      item.errorCode = 400;
      item.errorMessage = tooMany(extra.size());
      saveOutbox();
      log("media send: %d file(s) past the limit of a message", parts.size());
      List<TdApi.Message> failed = outboxMessages(item);
      sent.addAll(failed);
      emit(new TdApi.UpdateChatLastMessage(c.info.id, failed.get(failed.size() - 1), positions(c)));
      // Their files are made anyway: a content:// pick can only be read while the permission lasts, and Resend needs them.
      for (Prepared prepared : batch) {
        if (prepared.generate != null) {
          prepared.part.generating = true;
          item.inFlight = true;
        }
      }
      afterReply.add(() -> {
        for (TdApi.Message m : failed) emit(new TdApi.UpdateMessageSendFailed(m, m.id, outboxError(item)));
        for (Prepared prepared : batch) {
          if (prepared.generate != null) startGeneration(item, prepared);
        }
      });
    }
    for (Prepared prepared : bad) {
      Outbox.Item item = newOutboxItem(c, prepared.caption, java.util.Collections.singletonList(prepared.part));
      item.failed = true;
      item.errorCode = prepared.problemCode;
      item.errorMessage = prepared.problem;
      saveOutbox();
      log("media send: file refused: code=%d", prepared.problemCode);
      List<TdApi.Message> failed = outboxMessages(item);
      sent.addAll(failed);
      emit(new TdApi.UpdateChatLastMessage(c.info.id, failed.get(0), positions(c)));
      afterReply.add(() -> emit(new TdApi.UpdateMessageSendFailed(failed.get(0), failed.get(0).id, outboxError(item))));
    }
  }

  /** What is to be sent for one Telegram X content: null when it has no file at all. */
  private Prepared prepare (TdApi.InputMessageContent content) {
    String path = null;
    String mime = "application/octet-stream";
    String caption = "";
    SusModel.AttachmentInfo meta = new SusModel.AttachmentInfo();
    if (content instanceof TdApi.InputMessagePhoto) {
      TdApi.InputMessagePhoto ph = (TdApi.InputMessagePhoto) content;
      path = localPath(ph.photo.photo);
      mime = "image/jpeg";
      meta.width = ph.photo.width;
      meta.height = ph.photo.height;
      caption = ph.caption != null ? ph.caption.text : "";
    } else if (content instanceof TdApi.InputMessageVideo) {
      TdApi.InputMessageVideo v = (TdApi.InputMessageVideo) content;
      path = localPath(v.video.video);
      mime = "video/mp4";
      meta.width = v.video.width;
      meta.height = v.video.height;
      meta.duration = v.video.duration;
      caption = v.caption != null ? v.caption.text : "";
    } else if (content instanceof TdApi.InputMessageAnimation) {
      // A short video without sound, or a GIF: to the gateway a file like any other.
      TdApi.InputMessageAnimation an = (TdApi.InputMessageAnimation) content;
      path = localPath(an.animation.animation);
      mime = "video/mp4";
      meta.width = an.animation.width;
      meta.height = an.animation.height;
      meta.duration = an.animation.duration;
      caption = an.caption != null ? an.caption.text : "";
    } else if (content instanceof TdApi.InputMessageSticker) {
      // A sticker from the keyboard or a picked .webp: a picture.
      TdApi.InputMessageSticker st = (TdApi.InputMessageSticker) content;
      path = localPath(st.sticker.sticker);
      mime = "image/webp";
      meta.width = st.sticker.width;
      meta.height = st.sticker.height;
    } else if (content instanceof TdApi.InputMessageVoiceNote) {
      TdApi.InputMessageVoiceNote vn = (TdApi.InputMessageVoiceNote) content;
      path = localPath(vn.voiceNote.voiceNote);
      mime = "audio/ogg";
      meta.duration = vn.voiceNote.duration;
      caption = vn.caption != null ? vn.caption.text : "";
    } else if (content instanceof TdApi.InputMessageAudio) {
      TdApi.InputMessageAudio au = (TdApi.InputMessageAudio) content;
      path = localPath(au.audio.audio);
      mime = "audio/mpeg";
      meta.duration = au.audio.duration;
      caption = au.caption != null ? au.caption.text : "";
    } else if (content instanceof TdApi.InputMessageDocument) {
      TdApi.InputMessageDocument doc = (TdApi.InputMessageDocument) content;
      path = localPath(doc.document.document);
      caption = doc.caption != null ? doc.caption.text : "";
    }
    TdApi.InputFile input = inputFileOf(content);
    if (input == null) {
      FileStats.mediaSendNoFile.incrementAndGet();
      FileStats.note("send without a file");
      log("media send: no file in %s", content.getClass().getSimpleName());
      return null;
    }
    FileStats.mediaSends.incrementAndGet();
    FileStats.sendPath(path);
    Prepared out = new Prepared();
    out.caption = caption;
    Outbox.Part part = out.part;
    part.file = meta;
    boolean readable = path != null && new File(path).isFile();
    if (input instanceof TdApi.InputFileGenerated && (!readable || isEditedPhoto(((TdApi.InputFileGenerated) input).conversion))) {
      // A content:// pick (system picker, paste, a gallery or screenshot share without storage permission): the path
      // is not a file this process can open. As TDLib does, Telegram X makes the file (its generator reads the URI, or
      // compresses a photo and applies the owner's crop and paint into our destination); the upload starts when it finishes.
      TdApi.InputFileGenerated g = (TdApi.InputFileGenerated) input;
      boolean sticker = content instanceof TdApi.InputMessageSticker;
      boolean photo = content instanceof TdApi.InputMessagePhoto;
      String name = displayName(g.originalPath);
      if (photo) {
        // Telegram X's photo generator always writes a JPEG.
        name = (name.isEmpty() ? "photo" : name.replaceAll("\\.[\\p{L}\\p{N}]{1,5}$", "")) + ".jpg";
      } else if (sticker) {
        name = (name.isEmpty() ? "sticker" : name.replaceAll("\\.[\\p{L}\\p{N}]{1,5}$", "")) + ".webp";
      } else if (name.isEmpty() || !name.contains(".")) {
        name = (name.isEmpty() ? "file" : name) + (content instanceof TdApi.InputMessageVoiceNote ? ".ogg" : content instanceof TdApi.InputMessageVideo || content instanceof TdApi.InputMessageAnimation ? ".mp4" : "");
      }
      meta.name = name;
      meta.mimeType = content instanceof TdApi.InputMessageVoiceNote ? "audio/ogg" : photo ? "image/jpeg" : sticker ? "image/webp" : mimeFor(name, mime);
      if (g.expectedSize > SusFiles.maxUploadBytes) {
        // Not worth copying it first. (The size is what the provider says; a file that turns out larger fails after the copy.)
        out.problem = tooLarge(name);
        out.problemCode = 413;
        meta.size = g.expectedSize;
        part.entry = files.forUnsendable(name, meta.mimeType, g.expectedSize);
        return out;
      }
      SusFiles.Entry entry = files.forGeneration(name);
      entry.mimeType = meta.mimeType;
      entry.width = meta.width;
      entry.height = meta.height;
      entry.duration = meta.duration;
      meta.localPath = entry.localPath;
      part.entry = entry;
      out.generate = g;
      return out;
    }
    if (!readable) {
      FileStats.mediaSendNoFile.incrementAndGet();
      FileStats.note("send without a readable file");
      log("media send: no readable file for %s", content.getClass().getSimpleName());
      String name = displayName(path);
      meta.name = name.isEmpty() ? "file" : name;
      meta.mimeType = mimeFor(meta.name, mime);
      out.problem = meta.name + ": the file can't be read";
      out.problemCode = 400;
      part.entry = files.forUnsendable(meta.name, meta.mimeType, 0);
      return out;
    }
    File file = new File(path);
    meta.name = file.getName();
    // Voice notes are recorded as Opus/OGG whatever the file is called; photos keep their real type.
    meta.mimeType = content instanceof TdApi.InputMessageVoiceNote ? "audio/ogg" : mimeFor(meta.name, mime);
    if (content instanceof TdApi.InputMessageVoiceNote && !meta.name.contains(".")) meta.name += ".ogg";
    meta.size = file.length();
    meta.localPath = file.getAbsolutePath();
    // A readable original goes as it is, so its own size is the one to tell: Telegram X's width and height describe the
    // compressed copy it would have made (a 1440x3120 screenshot came as 591x1280 to the gateway and the Mac).
    if ("photo".equals(SusFiles.kind(meta.mimeType))) fillImageSize(meta, file);
    if (meta.size > SusFiles.maxUploadBytes) {
      out.problem = tooLarge(meta.name);
      out.problemCode = 413;
    }
    SusFiles.Entry entry = files.forLocal(file, meta.name, meta.mimeType);
    entry.width = meta.width;
    entry.height = meta.height;
    entry.duration = meta.duration;
    entry.uploading = out.problem == null;
    part.entry = entry;
    return out;
  }

  private static void fillImageSize (SusModel.AttachmentInfo meta, File file) {
    int[] size = ImageSize.read(file);
    if (size != null) {
      meta.width = size[0];
      meta.height = size[1];
    }
  }

  /**
   * Whether a photo conversion (PhotoGenerationInfo: "#photo#rotation,filters,crop,modified,options") carries the
   * owner's edits, which only the generator applies; otherwise a readable original goes as it is.
   */
  static boolean isEditedPhoto (String conversion) {
    if (conversion == null || !conversion.startsWith("#photo#")) return false;
    String[] args = conversion.substring("#photo#".length()).split(",", -1);
    if (args.length > 1 && !args[1].isEmpty()) return true;
    if (args.length > 2 && !args[2].isEmpty()) return true;
    for (int i = 4; i < args.length; i++) {
      if (!args[i].isEmpty() && !args[i].equals("t") && !args[i].startsWith("l:") && !args[i].equals("null")) return true;
    }
    return false;
  }

  /** The file's name from what Telegram X gave: a name, a path or a content:// URI. Keeps any script (owner's files are often Russian). */
  static String displayName (String original) {
    String name = original == null ? "" : original;
    if (name.startsWith("content://")) {
      try {
        name = java.net.URLDecoder.decode(name.replace("+", "%2B"), "UTF-8");
      } catch (Exception ignored) { }
    }
    name = name.replaceAll(".*[/:]", "");
    return name.replaceAll("[\\x00-\\x1f<>\"\\\\|?*]", "_").trim();
  }

  private static TdApi.InputFile inputFileOf (TdApi.InputMessageContent content) {
    if (content instanceof TdApi.InputMessagePhoto) return ((TdApi.InputMessagePhoto) content).photo.photo;
    if (content instanceof TdApi.InputMessageVideo) return ((TdApi.InputMessageVideo) content).video.video;
    if (content instanceof TdApi.InputMessageAnimation) return ((TdApi.InputMessageAnimation) content).animation.animation;
    if (content instanceof TdApi.InputMessageSticker) return ((TdApi.InputMessageSticker) content).sticker.sticker;
    if (content instanceof TdApi.InputMessageVoiceNote) return ((TdApi.InputMessageVoiceNote) content).voiceNote.voiceNote;
    if (content instanceof TdApi.InputMessageAudio) return ((TdApi.InputMessageAudio) content).audio.audio;
    if (content instanceof TdApi.InputMessageDocument) return ((TdApi.InputMessageDocument) content).document.document;
    return null;
  }

  /** A file Telegram X is making for a send, by generation id. */
  private static final class GeneratedPart {
    final Outbox.Item item;
    final Outbox.Part part;

    GeneratedPart (Outbox.Item item, Outbox.Part part) {
      this.item = item;
      this.part = part;
    }
  }

  private final Map<Long, GeneratedPart> generatedSends = new HashMap<>();

  private void startGeneration (Outbox.Item item, Prepared prepared) {
    long generationId = nextGenerationId++;
    generations.put(generationId, prepared.part.entry);
    generatedSends.put(generationId, new GeneratedPart(item, prepared.part));
    FileStats.generatedSends.incrementAndGet();
    log("media send: file %d generated by the app first (not a readable path)", prepared.part.entry.id);
    emit(new TdApi.UpdateFileGenerationStart(generationId, prepared.generate.originalPath == null ? "" : prepared.generate.originalPath, prepared.part.entry.localPath, prepared.generate.conversion));
  }

  /** Telegram X finished (or failed) making a file of a send: once all exist the message uploads, or it shows as failed. */
  private void generatedSendFinished (long generationId, SusFiles.Entry e, TdApi.Error error) {
    GeneratedPart generated = generatedSends.remove(generationId);
    if (generated == null) return;
    Outbox.Item item = generated.item;
    Outbox.Part part = generated.part;
    part.generating = false;
    if (outbox.get(item.clientId) != item) {
      item.inFlight = item.anyGenerating();
      return;
    }
    File file = new File(e.localPath);
    if (error != null || !file.isFile()) {
      FileStats.note("generated file failed");
      if (item.failed) {
        item.inFlight = item.anyGenerating();
        return;
      }
      item.inFlight = item.anyGenerating();
      markFailed(item, 400, named(item, part, error != null && error.message != null && !error.message.isEmpty() ? error.message : "The file could not be read"));
      return;
    }
    log("media send: file %d generated, %d bytes", e.id, file.length());
    part.file.size = file.length();
    if ("photo".equals(SusFiles.kind(part.file.mimeType)) && part.file.width == 0) {
      fillImageSize(part.file, file);
      if (part.file.width != 0) {
        // Its real shape, now that the file exists.
        e.width = part.file.width;
        e.height = part.file.height;
        part.content = null;
        emit(new TdApi.UpdateMessageContent(item.chatId, part.id, outboxMessage(item, part).content));
      }
    }
    if (item.failed) {
      // Waiting for Resend (past the limit of a message, or another of its files failed).
      item.inFlight = item.anyGenerating();
      saveOutbox();
      emitFile(e);
      return;
    }
    e.uploading = true;
    saveOutbox();
    emitFile(e);
    if (!item.anyGenerating()) {
      item.inFlight = false;
      attempt(item);
    }
  }

  private interface Found {
    void onFound (TdApi.Message[] messages);
  }

  /** Full-text search on the gateway (all chats, or one), as TdApi messages. */
  private void searchMessages (String query, long chatId, int limit, Found found, Pending p) {
    if (backend == null || query == null || query.trim().isEmpty()) {
      found.onFound(new TdApi.Message[0]);
      return;
    }
    String path;
    try {
      path = "/api/v1/search?q=" + java.net.URLEncoder.encode(query.trim(), "UTF-8") + "&limit=" + Math.max(1, Math.min(limit, 100))
        + (chatId != 0 ? "&chatId=" + chatId : "");
    } catch (java.io.UnsupportedEncodingException e) {
      found.onFound(new TdApi.Message[0]);
      return;
    }
    backend.request("GET", path, null, onThread((json, error) -> {
      if (error != null) {
        reply(p, toError(error));
        return;
      }
      List<TdApi.Message> out = new ArrayList<>();
      try {
        org.json.JSONArray arr = new org.json.JSONObject(json).getJSONArray("messages");
        for (int i = 0; i < arr.length(); i++) {
          SusModel.MessageInfo m = GatewayBackend.parseMessage(arr.getJSONObject(i));
          if (chats.containsKey(m.chatId)) addNewestFirst(out, m);
        }
      } catch (org.json.JSONException e) {
        log("bad search result: %s", e.getMessage());
      }
      found.onFound(out.toArray(new TdApi.Message[0]));
    }));
  }

  static String tablesJson (String markdown) {
    org.json.JSONArray out = new org.json.JSONArray();
    for (Markdown.Table t : Markdown.tables(markdown)) {
      org.json.JSONObject o = new org.json.JSONObject();
      try {
        o.put("header", new org.json.JSONArray(t.header));
        org.json.JSONArray rows = new org.json.JSONArray();
        for (List<String> r : t.rows) rows.put(new org.json.JSONArray(r));
        o.put("rows", rows);
        o.put("alignments", new org.json.JSONArray(t.alignments));
      } catch (org.json.JSONException ignored) { }
      out.put(o);
    }
    return "{\"tables\":" + out + "}";
  }

  private static long dirSize (File dir) {
    long total = 0;
    File[] list = dir != null ? dir.listFiles() : null;
    if (list != null) for (File f : list) total += f.isDirectory() ? dirSize(f) : f.length();
    return total;
  }

  private static void clearDir (File dir) {
    File[] list = dir != null ? dir.listFiles() : null;
    if (list != null) for (File f : list) {
      if (f.isDirectory()) clearDir(f);
      f.delete();
    }
  }

  private TdApi.Message tdMessage (SusModel.MessageInfo m) {
    TdApi.Message out = TdFactory.message(m, files);
    fillReply(out);
    prefetchPhotos();
    return out;
  }

  /** All parts of a message (one per file when it has several; see TdFactory.MAX_PARTS). */
  private List<TdApi.Message> tdMessages (SusModel.MessageInfo m) {
    List<TdApi.Message> out = TdFactory.messages(m, files);
    for (TdApi.Message part : out) fillReply(part);
    prefetchPhotos();
    return out;
  }

  /**
   * A reply quoting a part: who wrote the replied message (Telegram X titles a quote header from the reply's origin,
   * and TDLib leaves that empty in the same chat) and where the quote is in its text. Left as it is when the replied
   * message is not held: the header then loads it (GetRepliedMessage).
   */
  private void fillReply (TdApi.Message m) {
    if (!(m.replyTo instanceof TdApi.MessageReplyToMessage)) return;
    TdApi.MessageReplyToMessage r = (TdApi.MessageReplyToMessage) m.replyTo;
    if (r.quote == null || r.origin != null) return;
    ChatState c = chats.get(r.chatId);
    SusModel.MessageInfo target = c != null ? c.messages.get(TdFactory.toGatewayMessageId(r.messageId)) : null;
    if (target == null) return;
    r.origin = new TdApi.MessageOriginUser(target.fromBot ? target.chatId : TdFactory.MY_USER_ID);
    r.originSendDate = (int) target.date;
    int at = target.text != null ? Markdown.parse(target.text).text.indexOf(r.quote.text.text) : -1;
    if (at >= 0) r.quote.position = at;
  }

  /**
   * Whether the chat row [chat] already accounts for [m]: at or before its read position (read), or at or before its
   * last message (the row's unreadCount, from the gateway, counts it). Only a message after both is a new one to count.
   */
  static boolean alreadyCounted (SusModel.MessageInfo m, SusModel.ChatInfo chat) {
    return m.id <= chat.lastReadId || (chat.lastMessage != null && m.id <= chat.lastMessage.id);
  }

  /** New or updated message from the gateway (send confirmation, bot reply, stream delta). */
  private void applyMessage (SusModel.MessageInfo m) {
    ChatState c = chats.get(m.chatId);
    if (c == null) {
      return;
    }
    Outbox.Item mine = m.clientId != null ? outbox.get(m.clientId) : null;
    long[] localIds = null;
    if (mine != null && mine.chatId == c.info.id) {
      outbox.remove(mine.clientId);
      mine.retryToken++;
      mine.retryScheduled = false;
      saveOutbox();
      localIds = mine.ids();
    }
    SusModel.MessageInfo existing = c.messages.get(m.id);
    if (localIds != null && existing != null) {
      // The server's copy is already shown (history loaded meanwhile): drop the local bubbles.
      emit(new TdApi.UpdateDeleteMessages(c.info.id, localIds, true, false));
    }
    // A message the chat row already has (read, or counted in its unread) is not news when it is not held here: the
    // gateway's edit of it, e.g. a combine's digest replacing the new chat's read first message.
    boolean counted = alreadyCounted(m, c.info);
    c.messages.put(m.id, m);
    if (m.date > c.info.updatedAt) {
      c.info.updatedAt = m.date;
    }
    c.info.lastMessage = c.messages.lastEntry().getValue();
    List<TdApi.Message> parts = tdMessages(m);
    if (localIds != null) noteRelinks(parts);
    if (localIds != null && existing == null) {
      // Each file's bubble becomes its part of the server's message.
      for (int i = 0; i < parts.size(); i++) {
        if (i < localIds.length) emit(new TdApi.UpdateMessageSendSucceeded(parts.get(i), localIds[i]));
        else emit(new TdApi.UpdateNewMessage(parts.get(i)));
      }
      if (localIds.length > parts.size()) {
        emit(new TdApi.UpdateDeleteMessages(c.info.id, java.util.Arrays.copyOfRange(localIds, parts.size(), localIds.length), true, false));
      }
    } else if (existing == null) {
      for (TdApi.Message part : parts) emit(new TdApi.UpdateNewMessage(part));
      if (m.fromBot && !c.opened && !applyingCatchUp && !counted) {
        c.info.unreadCount++;
        emit(new TdApi.UpdateChatReadInbox(c.info.id, TdFactory.readUpToTdId(c.info.lastReadId), c.info.unreadCount));
        emitUnreadCounts();
      }
    } else if (!sameContent(existing, m)) {
      int before = tdMessages(existing).size();
      int now = (int) (System.currentTimeMillis() / 1000L);
      // Only the delivery state changed: the bubble's mark, not an edit.
      for (int i = 0; i < parts.size() && !CatchUp.sameBody(existing, m); i++) {
        TdApi.Message part = parts.get(i);
        if (i < before) {
          emit(new TdApi.UpdateMessageContent(c.info.id, part.id, part.content));
          emit(new TdApi.UpdateMessageEdited(c.info.id, part.id, now, part.replyMarkup));
        } else {
          emit(new TdApi.UpdateNewMessage(part));
        }
      }
      if (before > parts.size()) {
        long[] gone = new long[before - parts.size()];
        for (int i = 0; i < gone.length; i++) gone[i] = TdFactory.toTdMessageId(m.id) + parts.size() + i;
        emit(new TdApi.UpdateDeleteMessages(c.info.id, gone, true, false));
      }
      if (Delivery.changed(existing, m)) emitDelivery(parts.get(0), existing, m);
    }
    if (m.fromBot) {
      setTyping(c.info.id, m.streaming);
      maybeNotify(c, m);
    }
    emitLastMessage(c);
    emitPositions(c);
  }

  /**
   * Diagnostics: whether each file of a send this phone just saw confirmed is handed out as on the phone (the bubble
   * keeps drawing it) or not (it has to come from the server, which the engine then fetches).
   */
  private static void noteRelinks (List<TdApi.Message> parts) {
    for (TdApi.Message part : parts) {
      TdApi.File f = TdFactory.fileOf(part.content);
      if (f == null) continue;
      if (f.local.isDownloadingCompleted && !f.local.path.isEmpty() && new File(f.local.path).isFile()) {
        FileStats.sentRelinked.incrementAndGet();
      } else {
        FileStats.sentRelinkMissing.incrementAndGet();
        FileStats.note("sent file not on the phone at confirmation");
      }
    }
  }

  // Notifications

  /** Tells the notifier about a finished bot reply, once per message. */
  private void maybeNotify (ChatState c, SusModel.MessageInfo m) {
    if (!m.fromBot || m.streaming || m.id <= c.notifiedUpTo) {
      return;
    }
    c.notifiedUpTo = m.id;
    Notifier n = notifier;
    if (n == null || (c.opened && !appInBackground)) {
      return; // the user is looking at this chat
    }
    if (c.info.muted || m.id <= c.info.lastReadId) {
      return; // muted, or already read (here, also offline: withPendingChat, or on another device)
    }
    String preview = notificationPreview(m);
    if (preview.isEmpty()) {
      return;
    }
    if (postReply(n, c, m, preview)) c.notifiedShown = Math.max(c.notifiedShown, m.id);
  }

  private void notifyChatRead (long chatId) {
    Notifier n = notifier;
    if (n == null) return;
    try {
      n.onChatRead(chatId);
    } catch (Throwable t) {
      log("notifier failed: %s", t);
    }
  }

  /**
   * Plain-text preview of a message: markdown rendered to text, whitespace collapsed,
   * at most {@link #PREVIEW_MAX} chars; a message with only files shows "📎 name".
   */
  public static String notificationPreview (SusModel.MessageInfo m) {
    String text = m.text == null ? "" : m.text;
    String plain;
    try {
      plain = Markdown.parse(text).text;
    } catch (Throwable t) {
      plain = text.replaceAll("[*_`#>~|]+", "");
    }
    plain = plain.replaceAll("\\s+", " ").trim();
    if (plain.isEmpty() && m.attachments.isEmpty() && !text.trim().isEmpty()) plain = "Drawing"; // one without a title: still a reply to hear of
    if (plain.isEmpty() && !m.attachments.isEmpty()) {
      StringBuilder names = new StringBuilder("\uD83D\uDCCE ");
      for (int i = 0; i < m.attachments.size(); i++) {
        if (i > 0) names.append(", ");
        String name = m.attachments.get(i).name;
        names.append(name == null || name.isEmpty() ? "file" : name);
      }
      plain = names.toString();
    }
    if (plain.length() > PREVIEW_MAX) {
      int end = PREVIEW_MAX - 1;
      if (Character.isHighSurrogate(plain.charAt(end - 1))) end--;
      plain = plain.substring(0, end).trim() + "\u2026";
    }
    return plain;
  }

  private static boolean sameContent (SusModel.MessageInfo a, SusModel.MessageInfo b) {
    return CatchUp.sameContent(a, b);
  }
}
