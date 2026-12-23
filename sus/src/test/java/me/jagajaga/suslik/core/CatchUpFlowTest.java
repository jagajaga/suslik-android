package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The owner's report: send in a chat, leave the app, the live stream is paused (push on, 30 s grace) or dies,
 * the reply lands meanwhile, come back. The open chat must get the reply as ordinary TDLib updates, without
 * being reopened, once, with its final text.
 */
public class CatchUpFlowTest {
  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(20_000);
  private final List<TdApi.Object> seen = new ArrayList<>();

  @After
  public void reset () {
    SusEngine.setAppInBackground(false);
    SusEngine.setBackendFactory((serverUrl, token) -> {
      if (FakeBackend.DEMO_URL.equalsIgnoreCase(serverUrl.trim())) return new FakeBackend();
      return new GatewayBackend(serverUrl, token);
    });
  }

  /** The demo with a switch on its live stream: while cut, events are lost (as on a closed socket). */
  static final class Cuttable implements SusBackend {
    final FakeBackend demo = new FakeBackend(10);
    volatile EventListener engine;
    volatile boolean cut;
    volatile int afterCalls;
    /** Sends fail as on a dead network: the message stays this phone's, unsent. */
    volatile boolean failSends;
    /** Runs once, after the next catch-up page is read on the server and before the phone gets it. */
    volatile Runnable beforeAfterAnswer;

    void cutStream () {
      cut = true;
      engine.onConnectionState(false);
    }

    void restoreStream () {
      cut = false;
      engine.onConnectionState(true);
    }

    @Override public void login (String u, String p, String t, String d, Callback<SusModel.Session> cb) { demo.login(u, p, t, d, cb); }
    @Override public void postJson (String path, String json, Callback<String> cb) { demo.postJson(path, json, cb); }
    @Override public void request (String method, String path, String json, Callback<String> cb) { demo.request(method, path, json, cb); }
    @Override public void passkeyLogin (String r, String j, String d, Callback<SusModel.Session> cb) { demo.passkeyLogin(r, j, d, cb); }
    @Override public void listChats (Callback<List<SusModel.ChatInfo>> cb) { demo.listChats(cb); }
    volatile boolean longChat;
    volatile int failuresLeft;
    final List<Long> beforeIds = new ArrayList<>();

    @Override public void history (long chatId, long beforeId, int limit, Callback<SusModel.HistoryPage> cb) {
      if (!longChat) {
        demo.history(chatId, beforeId, limit, cb);
        return;
      }
      beforeIds.add(beforeId);
      if (failuresLeft > 0) {
        failuresLeft--;
        cb.onResult(null, new SusException(503, "offline"));
        return;
      }
      SusModel.HistoryPage page = new SusModel.HistoryPage();
      long last = beforeId == 0 ? 106 : beforeId - 1;
      long first = Math.max(1, last - limit + 1);
      for (long id = first; id <= last; id++) page.messages.add(new SusModel.MessageInfo(id, chatId, true, "row " + id, id));
      page.hasMore = first > 1;
      cb.onResult(page, null);
    }
    @Override public void historyAfter (long chatId, long afterId, int limit, Callback<SusModel.HistoryPage> cb) {
      afterCalls++;
      if (longChat) {
        SusModel.HistoryPage page = new SusModel.HistoryPage();
        for (long id = afterId + 1; id <= 106 && page.messages.size() < limit; id++) {
          page.messages.add(new SusModel.MessageInfo(id, chatId, true, "row " + id, id));
        }
        page.hasMore = afterId + limit < 106;
        cb.onResult(page, null);
        return;
      }
      demo.historyAfter(chatId, afterId, limit, (page, error) -> {
        Runnable r = beforeAfterAnswer;
        beforeAfterAnswer = null;
        if (r != null) r.run();
        cb.onResult(page, error);
      });
    }
    @Override public void sendText (long chatId, String clientId, String text, List<String> fileIds, Callback<SusModel.MessageInfo> cb) {
      if (failSends) { cb.onResult(null, new SusException(503, "offline")); return; }
      demo.sendText(chatId, clientId, text, fileIds, cb);
    }
    @Override public void upload (File file, SusModel.AttachmentInfo meta, Progress progress, Callback<SusModel.AttachmentInfo> cb) { demo.upload(file, meta, progress, cb); }
    @Override public void download (String fileId, File dest, Progress progress, Callback<File> cb) { demo.download(fileId, dest, progress, cb); }
    @Override public void createChat (String title, Callback<SusModel.ChatInfo> cb) { demo.createChat(title, cb); }
    @Override public void updateChat (long chatId, String title, Boolean archived, Boolean pinned, Callback<SusModel.ChatInfo> cb) { demo.updateChat(chatId, title, archived, pinned, cb); }
    @Override public void deleteChat (long chatId, Callback<Void> cb) { demo.deleteChat(chatId, cb); }
    @Override public void markRead (long chatId, long messageId) { demo.markRead(chatId, messageId); }
    @Override public void logout () { demo.logout(); }
    @Override public void close () { demo.close(); }

    @Override
    public void startEvents (EventListener l) {
      engine = l;
      demo.startEvents(new EventListener() {
        @Override public void onChatUpdated (SusModel.ChatInfo chat) { if (!cut) l.onChatUpdated(chat); }
        @Override public void onChatDeleted (long chatId) { if (!cut) l.onChatDeleted(chatId); }
        @Override public void onMessage (SusModel.MessageInfo message) { if (!cut) l.onMessage(message); }
        @Override public void onTyping (long chatId, boolean active) { if (!cut) l.onTyping(chatId, active); }
        @Override public void onConnectionState (boolean connected) { if (!cut) l.onConnectionState(connected); }
        @Override public void onLoggedOut () { l.onLoggedOut(); }
        @Override public void onFolders (String json) { if (!cut) l.onFolders(json); }
        @Override public void onTidy (String json) { if (!cut) l.onTidy(json); }
      });
    }
  }

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), r);
    return r;
  }

  @SuppressWarnings("unchecked")
  private <T extends TdApi.Object> T await (Class<T> type, Predicate<T> match, long ms) throws InterruptedException {
    for (TdApi.Object o : seen) {
      if (type.isInstance(o) && match.test((T) o)) return (T) o;
    }
    long deadline = System.currentTimeMillis() + ms;
    while (System.currentTimeMillis() < deadline) {
      TdApi.Object o = updates.poll(50, TimeUnit.MILLISECONDS);
      if (o == null) continue;
      seen.add(o);
      if (type.isInstance(o) && match.test((T) o)) return (T) o;
    }
    return null;
  }

  private void drain (long ms) throws InterruptedException {
    long deadline = System.currentTimeMillis() + ms;
    while (System.currentTimeMillis() < deadline) {
      TdApi.Object o = updates.poll(50, TimeUnit.MILLISECONDS);
      if (o != null) seen.add(o);
    }
  }

  private Cuttable backend;
  private Client client;
  private long chatId;

  private void signInAndOpenChat () throws Exception {
    signInAndOpenChat(false);
  }

  private void signInAndOpenChat (boolean longChat) throws Exception {
    backend = new Cuttable();
    backend.longChat = longChat;
    SusEngine.setBackendFactory((url, token) -> backend);
    File dir = Files.createTempDirectory("sus").toFile();
    client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    call(client, p);
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    TdApi.Chats chats = (TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 10));
    chatId = chats.chatIds[0];
    // What MessagesController does when the chat is opened.
    call(client, new TdApi.OpenChat(chatId));
    call(client, new TdApi.GetChatHistory(chatId, 0, 0, longChat ? 41 : 50, false));
    assertNotNull(await(TdApi.UpdateConnectionState.class, u -> u.state instanceof TdApi.ConnectionStateReady, 5000));
  }

  private TdApi.Object older (long anchor) throws InterruptedException {
    return call(client, new TdApi.GetChatHistory(chatId, TdFactory.toTdMessageId(anchor), 0, 50, false));
  }

  @Test
  public void isolatedEditDoesNotSkipPagesBeforeMessage66 () throws Exception {
    signInAndOpenChat(true);
    backend.engine.onMessage(new SusModel.MessageInfo(1, chatId, true, "old edit", 1));
    TdApi.Messages local = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, 0, 0, 50, true));
    assertEquals("local history stops at the hole", 41, local.messages.length);
    TdApi.Messages page = (TdApi.Messages) older(66);
    assertEquals(Long.valueOf(66), backend.beforeIds.get(1));
    assertEquals(50, page.messages.length);
    for (int i = 0; i < 50; i++) assertEquals(TdFactory.toTdMessageId(66 - i), page.messages[i].id);
    TdApi.Messages first = (TdApi.Messages) older(17);
    assertEquals(17, first.messages.length);
    assertEquals(TdFactory.toTdMessageId(1), first.messages[16].id);
    assertEquals(1, ((TdApi.Messages) older(1)).messages.length);
    assertEquals("real end is remembered", 3, backend.beforeIds.size());
  }

  @Test
  public void retryOutsideSavedWindowFetchesTheMissingAnchor () throws Exception {
    signInAndOpenChat(true);
    backend.failuresLeft = 1;
    TdApi.Messages recovered = (TdApi.Messages) older(61);
    assertEquals(java.util.Arrays.asList(0L, 62L, 62L), backend.beforeIds);
    assertEquals(50, recovered.messages.length);
    assertEquals(TdFactory.toTdMessageId(61), recovered.messages[0].id);
    assertEquals(TdFactory.toTdMessageId(12), recovered.messages[49].id);
  }

  @Test
  public void transientPageFailureRetriesOnceAndDoesNotClaimEnd () throws Exception {
    signInAndOpenChat(true);
    backend.failuresLeft = 1;
    TdApi.Messages recovered = (TdApi.Messages) older(66);
    assertEquals(50, recovered.messages.length);
    assertEquals(java.util.Arrays.asList(0L, 66L, 66L), backend.beforeIds);
    backend.failuresLeft = 2;
    assertTrue("anchor alone would mark the end", older(16) instanceof TdApi.Error);
    assertEquals(5, backend.beforeIds.size());
    assertEquals("the next scroll can still fetch", 16, ((TdApi.Messages) older(16)).messages.length);
    assertEquals(6, backend.beforeIds.size());
  }

  private TdApi.Message send (String text) throws InterruptedException {
    TdApi.InputMessageText input = new TdApi.InputMessageText(new TdApi.FormattedText(text, new TdApi.TextEntity[0]), null, true);
    TdApi.Message pending = (TdApi.Message) call(client, new TdApi.SendMessage(chatId, null, null, null, null, input));
    assertNotNull(await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == pending.id, 5000));
    return pending;
  }

  private static String text (TdApi.MessageContent c) {
    return c instanceof TdApi.MessageText ? ((TdApi.MessageText) c).text.text : null;
  }

  /** The reply's text as the open chat shows it: its UpdateNewMessage, then every content update, in order. */
  private String shownReply (long messageId) {
    String shown = null;
    for (TdApi.Object o : seen) {
      if (o instanceof TdApi.UpdateNewMessage && ((TdApi.UpdateNewMessage) o).message.id == messageId) shown = text(((TdApi.UpdateNewMessage) o).message.content);
      if (o instanceof TdApi.UpdateMessageContent && ((TdApi.UpdateMessageContent) o).messageId == messageId) shown = text(((TdApi.UpdateMessageContent) o).newContent);
    }
    return shown;
  }

  private int newMessageCount (long messageId) {
    int n = 0;
    for (TdApi.Object o : seen) {
      if (o instanceof TdApi.UpdateNewMessage && ((TdApi.UpdateNewMessage) o).message.id == messageId) n++;
    }
    return n;
  }

  private static boolean isBotReply (TdApi.Message m, long chatId) {
    return m.chatId == chatId && !m.isOutgoing;
  }

  @Test
  public void replyThatLandedWhileAwayAppearsInTheOpenChat () throws Exception {
    signInAndOpenChat();
    send("away one");
    // Home pressed before the bot starts answering; the stream is gone until the app is back.
    SusEngine.setAppInBackground(true);
    backend.cutStream();
    drain(2500); // the demo reply (≈ 1 s) is stored on the "server" meanwhile
    SusEngine.setAppInBackground(false);
    backend.restoreStream();

    TdApi.UpdateNewMessage reply = await(TdApi.UpdateNewMessage.class, u -> isBotReply(u.message, chatId), 5000);
    assertNotNull("the reply never reached the open chat", reply);
    drain(500);
    assertEquals("Ты написал: away one", shownReply(reply.message.id));
    assertEquals(1, newMessageCount(reply.message.id));
  }

  @Test
  public void photosAddedToAnEarlierReplyWhileAwayShowInTheOpenChat () throws Exception {
    // Owner's report (chat 104): seven photos were attached to a reply after the bot's next message existed. The
    // chat's last message stayed the same, so the catch-up after coming back fetched nothing and the photos never
    // showed. Back in front, the open chat now fetches its newest messages again.
    signInAndOpenChat();
    send("pictures please");
    TdApi.UpdateNewMessage first = await(TdApi.UpdateNewMessage.class, u -> isBotReply(u.message, chatId), 5000);
    assertNotNull(first);
    send("and another");
    drain(2500); // the second reply is in: the earlier one is no longer the chat's last message
    SusEngine.setAppInBackground(true);
    backend.cutStream();
    long gatewayId = TdFactory.toGatewayMessageId(first.message.id);
    SusModel.MessageInfo withPhoto = backend.demo.serverMessage(chatId, gatewayId).copy();
    SusModel.AttachmentInfo a = new SusModel.AttachmentInfo();
    a.fileId = FakeBackend.DEMO_PHOTO_ID;
    a.name = "brooks.jpg";
    a.mimeType = "image/jpeg";
    a.size = 1000;
    withPhoto.attachments.add(a);
    backend.demo.replaceSilently(chatId, withPhoto); // as the gateway stored it: a new copy, no event (stream down)
    SusEngine.setAppInBackground(false);
    backend.restoreStream();
    TdApi.UpdateMessageContent photo = await(TdApi.UpdateMessageContent.class,
      u -> u.chatId == chatId && u.messageId == first.message.id && u.newContent instanceof TdApi.MessagePhoto, 5000);
    assertNotNull("the earlier reply never got its photo", photo);
  }

  @Test
  public void replyStreamingWhenTheAppWasLeftFinishes () throws Exception {
    signInAndOpenChat();
    send("one two three four five six seven eight nine ten eleven twelve");
    // The first delta arrives, then the stream is cut mid-reply.
    TdApi.UpdateNewMessage first = await(TdApi.UpdateNewMessage.class, u -> isBotReply(u.message, chatId), 5000);
    assertNotNull(first);
    SusEngine.setAppInBackground(true);
    backend.cutStream();
    String partial = shownReply(first.message.id);
    drain(3000);
    assertEquals("nothing arrives while the stream is cut", partial, shownReply(first.message.id));
    SusEngine.setAppInBackground(false);
    backend.restoreStream();
    drain(1500);

    assertEquals("Ты написал: one two three four five six seven eight nine ten eleven twelve", shownReply(first.message.id));
    assertEquals("no second bubble for the same reply", 1, newMessageCount(first.message.id));
    TdApi.Messages history = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, 0, 0, 50, false));
    assertEquals(first.message.id, history.messages[0].id);
    assertEquals("Ты написал: one two three four five six seven eight nine ten eleven twelve", text(history.messages[0].content));
    for (int i = 1; i < history.messages.length; i++) assertTrue("history in order, no duplicates", history.messages[i - 1].id > history.messages[i].id);
  }

  @Test
  public void severalMissedMessagesArriveInOrderAndChatListAgrees () throws Exception {
    signInAndOpenChat();
    SusEngine.setAppInBackground(true);
    TdApi.Message mine = send("first");
    backend.cutStream();
    drain(2000);
    // A second exchange from another device while this phone is away.
    backend.demo.sendText(chatId, "other-device", "second", null, (m, e) -> { });
    drain(2500);
    SusEngine.setAppInBackground(false);
    backend.restoreStream();
    drain(1500);

    List<Long> order = new ArrayList<>();
    for (TdApi.Object o : seen) {
      if (o instanceof TdApi.UpdateNewMessage && ((TdApi.UpdateNewMessage) o).message.chatId == chatId) {
        long id = ((TdApi.UpdateNewMessage) o).message.id;
        if (id == mine.id) continue; // the pending bubble of "first", confirmed by SendSucceeded
        assertFalse("each message once", order.contains(id));
        order.add(id);
      }
    }
    // the reply to "first", "second" from the other device, its reply
    assertEquals(3, order.size());
    for (int i = 1; i < order.size(); i++) assertTrue("in id order", order.get(i) > order.get(i - 1));
    assertEquals("Ты написал: second", shownReply(order.get(2)));

    TdApi.Chat chat = (TdApi.Chat) call(client, new TdApi.GetChat(chatId));
    assertEquals(order.get(2).longValue(), chat.lastMessage.id);
    assertEquals("Ты написал: second", text(chat.lastMessage.content));
    assertEquals(0, chat.unreadCount); // the demo server counts these as read; no extra local count on top
  }

  @Test
  public void heldClosedChatCatchesUpWithoutCountingTwice () throws Exception {
    signInAndOpenChat();
    send("before leaving");
    TdApi.UpdateNewMessage live = await(TdApi.UpdateNewMessage.class, u -> isBotReply(u.message, chatId), 5000);
    assertNotNull(live);
    drain(2500);
    call(client, new TdApi.CloseChat(chatId)); // back to the chat list; its messages stay held
    SusEngine.setAppInBackground(true);
    backend.cutStream();
    backend.demo.sendText(chatId, "other-device", "from the laptop", null, (m, e) -> { });
    drain(2500);
    int from = seen.size();
    SusEngine.setAppInBackground(false);
    backend.restoreStream();
    drain(1500);
    for (TdApi.Object o : seen.subList(from, seen.size())) {
      if (o instanceof TdApi.UpdateChatReadInbox && ((TdApi.UpdateChatReadInbox) o).chatId == chatId) {
        assertEquals("never shown as unread on top of the server's count", 0, ((TdApi.UpdateChatReadInbox) o).unreadCount);
      }
    }

    TdApi.Chat chat = (TdApi.Chat) call(client, new TdApi.GetChat(chatId));
    assertEquals("Ты написал: from the laptop", text(chat.lastMessage.content));
    assertEquals("the server's count, nothing added locally", 0, chat.unreadCount);
    // reopening shows it from the held window, in order, once
    TdApi.Messages history = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, 0, 0, 50, false));
    assertEquals("Ты написал: from the laptop", text(history.messages[0].content));
    assertEquals("from the laptop", text(history.messages[1].content));
    assertEquals(live.message.id, history.messages[2].id);
  }

  /**
   * Telegram X opens a chat with an unread reply at the read position: GetChatHistory from the last read message
   * with a negative offset. With nothing held yet (cold start, or a window dropped), the newer messages must be
   * fetched too, or the unread reply is missing from the open chat (an owner's report).
   */
  @Test
  public void openingAtTheReadPositionLoadsTheNewerMessages () throws Exception {
    backend = new Cuttable();
    SusEngine.setBackendFactory((url, token) -> backend);
    File dir = Files.createTempDirectory("sus").toFile();
    client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    call(client, p);
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    TdApi.Chats chats = (TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 10));
    chatId = chats.chatIds[0];
    TdApi.Chat chat = (TdApi.Chat) call(client, new TdApi.GetChat(chatId));
    long head = chat.lastMessage.id;
    long anchor = head - (2L << 20); // two messages before the newest: "read up to here"
    call(client, new TdApi.OpenChat(chatId));
    TdApi.Messages page = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, anchor, -10, 20, false));
    assertTrue("the newest message is in the first page", page.messages.length > 0);
    assertEquals(head, page.messages[0].id);
    for (int i = 1; i < page.messages.length; i++) assertTrue("newest first, once each", page.messages[i - 1].id > page.messages[i].id);
    // and the window reaches the head: a reply arriving now continues it
    TdApi.Messages again = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, 0, 0, 20, false));
    assertEquals(head, again.messages[0].id);
    assertEquals(page.messages.length, again.messages.length);
  }

  @Test
  public void nothingMissedOneRecheckAndNothingMoves () throws Exception {
    signInAndOpenChat();
    send("live");
    TdApi.UpdateNewMessage reply = await(TdApi.UpdateNewMessage.class, u -> isBotReply(u.message, chatId), 5000);
    assertNotNull(reply);
    drain(2500);
    int before = backend.afterCalls;
    int contentBefore = 0;
    for (TdApi.Object o : seen) if (o instanceof TdApi.UpdateMessageContent) contentBefore++;
    backend.cutStream();
    backend.restoreStream();
    drain(800);
    // The open chat's newest messages are fetched once again (an earlier one may have changed: see
    // photosAddedToAnEarlierReplyWhileAwayShowInTheOpenChat); with no news, nothing on screen changes.
    assertEquals("one recheck of the open chat", before + 1, backend.afterCalls);
    int contentAfter = 0;
    for (TdApi.Object o : seen) if (o instanceof TdApi.UpdateMessageContent) contentAfter++;
    assertEquals("no message redrawn", contentBefore, contentAfter);
    if (newMessageCount(reply.message.id) != 1) fail("duplicate bubble after a reconnect without news");
  }

  private boolean deleted (long messageId, int from) {
    for (TdApi.Object o : seen.subList(from, seen.size())) {
      if (o instanceof TdApi.UpdateDeleteMessages && ((TdApi.UpdateDeleteMessages) o).chatId == chatId) {
        for (long id : ((TdApi.UpdateDeleteMessages) o).messageIds) if (id == messageId) return true;
      }
    }
    return false;
  }

  private static boolean contains (TdApi.Messages history, long messageId) {
    for (TdApi.Message m : history.messages) if (m.id == messageId) return true;
    return false;
  }

  private TdApi.UpdateNewMessage exchange (String text) throws InterruptedException {
    int from = seen.size();
    send(text);
    TdApi.UpdateNewMessage reply = null;
    long deadline = System.currentTimeMillis() + 5000;
    while (reply == null && System.currentTimeMillis() < deadline) {
      drain(100);
      for (TdApi.Object o : seen.subList(from, seen.size())) {
        if (o instanceof TdApi.UpdateNewMessage && isBotReply(((TdApi.UpdateNewMessage) o).message, chatId)) reply = (TdApi.UpdateNewMessage) o;
      }
    }
    assertNotNull("no reply to " + text, reply);
    drain(2000); // the demo reply has finished streaming
    return reply;
  }

  /**
   * Owner: the gateway merged duplicate bot replies (#10) and removed the copies with messages.deleted; a
   * running phone that missed those events kept showing them until a restart. Back online, the open chat drops what the
   * server no longer returns: a copy in the middle and one on top.
   */
  @Test
  public void repliesHiddenOnTheServerWhileAwayLeaveTheOpenChat () throws Exception {
    signInAndOpenChat();
    TdApi.UpdateNewMessage first = exchange("first");
    TdApi.UpdateNewMessage second = exchange("second");
    TdApi.UpdateNewMessage third = exchange("third");
    SusEngine.setAppInBackground(true);
    backend.cutStream();
    backend.demo.hideSilently(chatId, TdFactory.toGatewayMessageId(second.message.id));
    backend.demo.hideSilently(chatId, TdFactory.toGatewayMessageId(third.message.id));
    int from = seen.size();
    SusEngine.setAppInBackground(false);
    backend.restoreStream();
    drain(1500);

    assertTrue("the hidden copy in the middle stayed", deleted(second.message.id, from));
    assertTrue("the hidden copy on top stayed", deleted(third.message.id, from));
    assertFalse("a reply the server still has went", deleted(first.message.id, from));
    TdApi.Messages history = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, 0, 0, 50, false));
    assertFalse(contains(history, second.message.id));
    assertFalse(contains(history, third.message.id));
    assertTrue(contains(history, first.message.id));
    TdApi.Chat chat = (TdApi.Chat) call(client, new TdApi.GetChat(chatId));
    assertEquals("the chat list shows the server's last message", "third", text(chat.lastMessage.content));
  }

  /**
   * New messages came too: the chat row's newer last message starts a plain catch-up first, and the open chat's recheck
   * asked for meanwhile still runs after it, so the hidden copy below the new messages goes.
   */
  @Test
  public void hiddenReplyGoesWhenNewMessagesCameToo () throws Exception {
    signInAndOpenChat();
    exchange("first");
    TdApi.UpdateNewMessage dup = exchange("second");
    exchange("third");
    // Only the reconnect asks for the chat list (no trip to the background, which asks once more).
    backend.cutStream();
    backend.demo.hideSilently(chatId, TdFactory.toGatewayMessageId(dup.message.id));
    backend.demo.sendText(chatId, "other-device", "from the laptop", null, (m, e) -> { });
    drain(2500);
    int from = seen.size();
    backend.restoreStream();
    drain(1500);

    assertTrue("the hidden copy stayed", deleted(dup.message.id, from));
    TdApi.Chat chat = (TdApi.Chat) call(client, new TdApi.GetChat(chatId));
    assertEquals("Ты написал: from the laptop", text(chat.lastMessage.content));
  }

  /** A message that arrives live while a catch-up page is on its way is newer than its range: it stays. */
  @Test
  public void liveMessageDuringTheCatchUpStays () throws Exception {
    signInAndOpenChat();
    exchange("first");
    TdApi.UpdateNewMessage dup = exchange("second");
    backend.cutStream();
    backend.demo.hideSilently(chatId, TdFactory.toGatewayMessageId(dup.message.id));
    long liveId = TdFactory.toGatewayMessageId(dup.message.id) + 1000;
    backend.beforeAfterAnswer = () -> {
      SusModel.MessageInfo live = new SusModel.MessageInfo(liveId, chatId, true, "came live meanwhile", System.currentTimeMillis() / 1000);
      backend.demo.addSilently(chatId, live);
      backend.engine.onMessage(live.copy());
    };
    int from = seen.size();
    backend.restoreStream();
    drain(1500);

    assertTrue("the hidden copy stayed", deleted(dup.message.id, from));
    assertFalse("the live message went", deleted(TdFactory.toTdMessageId(liveId), from));
  }

  /** A held chat not on screen: its newest reply hidden on the server leaves the chat list's last message too. */
  @Test
  public void newestReplyHiddenInAHeldClosedChatLeavesTheChatList () throws Exception {
    signInAndOpenChat();
    exchange("first");
    TdApi.UpdateNewMessage dup = exchange("second");
    call(client, new TdApi.CloseChat(chatId));
    backend.cutStream();
    backend.demo.hideSilently(chatId, TdFactory.toGatewayMessageId(dup.message.id));
    int from = seen.size();
    backend.restoreStream();
    drain(1500);

    assertTrue("the hidden reply stayed", deleted(dup.message.id, from));
    TdApi.Chat chat = (TdApi.Chat) call(client, new TdApi.GetChat(chatId));
    assertEquals("second", text(chat.lastMessage.content));
  }

  /** A message this phone could not send yet is not the server's to take away. */
  @Test
  public void unsentMessageStaysWhenTheServerDropsOthers () throws Exception {
    signInAndOpenChat();
    TdApi.UpdateNewMessage dup = exchange("first");
    backend.failSends = true;
    TdApi.InputMessageText input = new TdApi.InputMessageText(new TdApi.FormattedText("not yet", new TdApi.TextEntity[0]), null, true);
    TdApi.Message pending = (TdApi.Message) call(client, new TdApi.SendMessage(chatId, null, null, null, null, input));
    drain(500);
    backend.cutStream();
    backend.demo.hideSilently(chatId, TdFactory.toGatewayMessageId(dup.message.id));
    int from = seen.size();
    backend.restoreStream();
    drain(1500);

    assertTrue("the hidden reply stayed", deleted(dup.message.id, from));
    assertFalse("the unsent message went", deleted(pending.id, from));
    TdApi.Messages history = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, 0, 0, 50, false));
    assertTrue("the unsent message is still in the chat", contains(history, pending.id));
    assertEquals("not yet", text(history.messages[0].content));
  }
}
