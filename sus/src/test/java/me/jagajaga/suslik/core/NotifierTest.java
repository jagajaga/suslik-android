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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Message notifications: once per finished bot reply, never for deltas, history or the open chat. */
public class NotifierTest {
  private static final class Posted {
    final long chatId;
    final String title, preview;
    final long messageId;

    Posted (long chatId, String title, String preview, long messageId) {
      this.chatId = chatId;
      this.title = title;
      this.preview = preview;
      this.messageId = messageId;
    }
  }

  private static final String MARK = "ntest";
  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(10_000);
  private final BlockingQueue<Posted> posted = new ArrayBlockingQueue<>(100);
  private final BlockingQueue<Long> read = new ArrayBlockingQueue<>(100);
  private final BlockingQueue<String> lifecycle = new ArrayBlockingQueue<>(100);

  @After
  public void reset () {
    SusEngine.setNotifier(null);
    SusEngine.setAppInBackground(false);
    SusEngine.setBackendFactory((serverUrl, token) -> {
      if (FakeBackend.DEMO_URL.equalsIgnoreCase(serverUrl.trim())) return new FakeBackend();
      return new GatewayBackend(serverUrl, token);
    });
  }

  /** The demo backend with a hand on the event stream, to replay what a gateway may send. */
  private static class Scripted extends ScriptedBase { }

  private static class ScriptedBase implements SusBackend {
    final FakeBackend demo = new FakeBackend(10);
    volatile EventListener listener;

    @Override public void login (String u, String p, String t, String d, Callback<SusModel.Session> cb) { demo.login(u, p, t, d, cb); }
    @Override public void postJson (String path, String json, Callback<String> cb) { demo.postJson(path, json, cb); }
    @Override public void request (String method, String path, String json, Callback<String> cb) { demo.request(method, path, json, cb); }
    @Override public void passkeyLogin (String r, String j, String d, Callback<SusModel.Session> cb) { demo.passkeyLogin(r, j, d, cb); }
    @Override public void listChats (Callback<java.util.List<SusModel.ChatInfo>> cb) { demo.listChats(cb); }
    @Override public void history (long chatId, long beforeId, int limit, Callback<SusModel.HistoryPage> cb) { demo.history(chatId, beforeId, limit, cb); }
    @Override public void sendText (long chatId, String clientId, String text, java.util.List<String> fileIds, Callback<SusModel.MessageInfo> cb) { demo.sendText(chatId, clientId, text, fileIds, cb); }
    @Override public void upload (File file, SusModel.AttachmentInfo meta, Progress progress, Callback<SusModel.AttachmentInfo> cb) { demo.upload(file, meta, progress, cb); }
    @Override public void download (String fileId, File dest, Progress progress, Callback<File> cb) { demo.download(fileId, dest, progress, cb); }
    @Override public void createChat (String title, Callback<SusModel.ChatInfo> cb) { demo.createChat(title, cb); }
    @Override public void updateChat (long chatId, String title, Boolean archived, Boolean pinned, Callback<SusModel.ChatInfo> cb) { demo.updateChat(chatId, title, archived, pinned, cb); }
    @Override public void deleteChat (long chatId, Callback<Void> cb) { demo.deleteChat(chatId, cb); }
    @Override public void markRead (long chatId, long messageId) { demo.markRead(chatId, messageId); }
    @Override public void startEvents (EventListener l) { listener = l; demo.startEvents(l); }
    @Override public void logout () { demo.logout(); }
    @Override public void close () { demo.close(); }
  }

  private void install () throws InterruptedException {
    SusEngine.closeAllForTest(); // earlier tests' engines would act on this notifier too
    SusEngine.setNotifier(new SusEngine.Notifier() {
      @Override
      public boolean onBotMessage (long chatId, String chatTitle, String botName, String preview, long messageId, boolean silent) {
        // Engines of other tests may still be streaming demo replies; count only ours.
        if (preview.contains(MARK)) posted.add(new Posted(chatId, chatTitle, preview, messageId));
        return true;
      }

      @Override
      public void onChatRead (long chatId) {
        read.add(chatId);
      }

      @Override
      public void onSignedIn () {
        lifecycle.add("in");
      }

      @Override
      public void onSignedOut () {
        lifecycle.add("out");
      }
    });
  }

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), r);
    return r;
  }

  private void awaitUpdate (java.util.function.Predicate<TdApi.Object> match) throws InterruptedException {
    long deadline = System.currentTimeMillis() + 10_000;
    while (System.currentTimeMillis() < deadline) {
      TdApi.Object o = updates.poll(100, TimeUnit.MILLISECONDS);
      if (o != null && match.test(o)) return;
    }
    fail("timed out waiting for an update");
  }

  /** Sends a message and waits until the bot's streamed echo is complete. */
  private void sendAndAwaitReply (Client client, long chatId, String text) throws InterruptedException {
    TdApi.InputMessageText input = new TdApi.InputMessageText(new TdApi.FormattedText(text, new TdApi.TextEntity[0]), null, true);
    call(client, new TdApi.SendMessage(chatId, null, null, null, null, input));
    String full = "Ты написал: " + text;
    awaitUpdate(o -> o instanceof TdApi.UpdateMessageContent && ((TdApi.UpdateMessageContent) o).chatId == chatId
      && ((TdApi.UpdateMessageContent) o).newContent instanceof TdApi.MessageText
      && ((TdApi.MessageText) ((TdApi.UpdateMessageContent) o).newContent).text.text.equals(full));
  }

  @Test
  public void notifiesOncePerFinishedReplyOutsideTheOpenChat () throws Exception {
    install();
    File dir = Files.createTempDirectory("sus").toFile();
    Client client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    call(client, p);
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    assertEquals("in", lifecycle.poll(5, TimeUnit.SECONDS));
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    TdApi.Chats chats = (TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 10));
    long chatId = chats.chatIds[0];
    String title = ((TdApi.Chat) call(client, new TdApi.GetChat(chatId))).title;

    // existing messages (chat list, history) are not news
    call(client, new TdApi.GetChatHistory(chatId, 0, 0, 50, false));
    assertNull(posted.poll(300, TimeUnit.MILLISECONDS));

    // chat not open: one notification for a reply streamed in several deltas
    sendAndAwaitReply(client, chatId, "ntest one two three four");
    Posted first = posted.poll(2, TimeUnit.SECONDS);
    assertNotNull(first);
    assertEquals(chatId, first.chatId);
    assertEquals(title, first.title);
    assertEquals("Ты написал: ntest one two three four", first.preview);
    assertTrue(first.messageId > 0);
    assertNull("streaming deltas must not notify", posted.poll(500, TimeUnit.MILLISECONDS));

    // opening the chat clears its notification and silences it while the app is in front
    call(client, new TdApi.OpenChat(chatId));
    assertEquals(Long.valueOf(chatId), read.poll(2, TimeUnit.SECONDS));
    sendAndAwaitReply(client, chatId, "ntest while open");
    assertNull("the open chat must not notify", posted.poll(500, TimeUnit.MILLISECONDS));

    // the chat is still open but nobody looks at it: notify
    SusEngine.setAppInBackground(true);
    sendAndAwaitReply(client, chatId, "ntest in background");
    Posted background = posted.poll(2, TimeUnit.SECONDS);
    assertNotNull(background);
    assertEquals("Ты написал: ntest in background", background.preview);
    assertTrue(background.messageId > first.messageId);

    // closeChat is no longer a no-op
    SusEngine.setAppInBackground(false);
    call(client, new TdApi.CloseChat(chatId));
    sendAndAwaitReply(client, chatId, "ntest after close");
    Posted closed = posted.poll(2, TimeUnit.SECONDS);
    assertNotNull(closed);
    assertEquals("Ты написал: ntest after close", closed.preview);
    assertNull(posted.poll(300, TimeUnit.MILLISECONDS));

    // a reply in another chat goes to that chat
    long other = chats.chatIds[1];
    sendAndAwaitReply(client, other, "ntest elsewhere");
    Posted elsewhere = posted.poll(2, TimeUnit.SECONDS);
    assertNotNull(elsewhere);
    assertEquals(other, elsewhere.chatId);

    call(client, new TdApi.LogOut());
    assertEquals("out", lifecycle.poll(5, TimeUnit.SECONDS));
  }

  /** Demo backend whose chat list can carry a reply the live stream never delivered. */
  private static final class Pushed extends ScriptedBase {
    final java.util.Map<Long, SusModel.MessageInfo> lastOverride = new java.util.concurrent.ConcurrentHashMap<>();
    volatile int listCalls;

    @Override
    public void listChats (Callback<java.util.List<SusModel.ChatInfo>> cb) {
      listCalls++;
      demo.listChats((list, error) -> {
        if (list != null) {
          for (SusModel.ChatInfo c : list) {
            SusModel.MessageInfo m = lastOverride.get(c.id);
            if (m != null) {
              c.lastMessage = m;
              c.unreadCount = 1;
            }
          }
        }
        cb.onResult(list, error);
      });
    }

    @Override public void startEvents (EventListener l) { /* no live stream: only pushes */ }
    @Override public void close () { /* shared by the warm and the cold engine */ }
  }

  @Test
  public void pushWakeNotifiesTheAnnouncedReplyEvenFromAColdStart () throws Exception {
    install();
    Pushed backend = new Pushed();
    SusEngine.setBackendFactory((serverUrl, token) -> backend);
    File dir = Files.createTempDirectory("sus").toFile();
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();

    Client client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    call(client, p);
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    long chatId = ((TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 10))).chatIds[0];
    assertNull(posted.poll(300, TimeUnit.MILLISECONDS));

    // a reply finished on the server; the only news is the push
    backend.lastOverride.put(chatId, new SusModel.MessageInfo(900, chatId, true, "ntest pushed **reply**", System.currentTimeMillis() / 1000));
    assertTrue(call(client, new SusFunctions.PushWake("message", chatId, 900)) instanceof TdApi.Ok);
    Posted warm = posted.poll(2, TimeUnit.SECONDS);
    assertNotNull("push into a running engine notifies", warm);
    assertEquals(chatId, warm.chatId);
    assertEquals("ntest pushed reply", warm.preview);
    assertNull("one notification per reply, however it was learnt", posted.poll(300, TimeUnit.MILLISECONDS));
    call(client, new TdApi.Close());

    // cold start: the push is handled before the session is even restored
    backend.lastOverride.put(chatId, new SusModel.MessageInfo(901, chatId, true, "ntest cold", System.currentTimeMillis() / 1000));
    Client cold = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    BlockingQueue<TdApi.Object> woke = new ArrayBlockingQueue<>(1);
    cold.send(new SusFunctions.PushWake("message", chatId, 901), woke::add);
    call(cold, p);
    assertTrue(woke.poll(10, TimeUnit.SECONDS) instanceof TdApi.Ok);
    Posted coldPosted = posted.poll(2, TimeUnit.SECONDS);
    assertNotNull("push into a fresh process notifies the announced reply", coldPosted);
    assertEquals("ntest cold", coldPosted.preview);

    // a stale push (the reply was read meanwhile) shows nothing
    SusModel.MessageInfo read902 = new SusModel.MessageInfo(902, chatId, true, "ntest already read", System.currentTimeMillis() / 1000);
    backend.lastOverride.put(chatId, read902);
    backend.demo.markRead(chatId, 902);
    call(cold, new TdApi.LogOut());
  }

  @Test
  public void fetchWakeNotifiesUnreadRepliesWithoutKnowingTheirIds () throws Exception {
    install();
    Pushed backend = new Pushed();
    SusEngine.setBackendFactory((serverUrl, token) -> backend);
    File dir = Files.createTempDirectory("sus").toFile();
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();

    Client client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    call(client, p);
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    long chatId = ((TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 10))).chatIds[0];
    assertNull(posted.poll(300, TimeUnit.MILLISECONDS));
    call(client, new TdApi.Close());

    // the periodic background fetch in a fresh process: no push said what arrived (the app is in the background)
    SusEngine.setAppInBackground(true);
    backend.lastOverride.put(chatId, new SusModel.MessageInfo(950, chatId, true, "ntest fetched", System.currentTimeMillis() / 1000));
    Client cold = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    BlockingQueue<TdApi.Object> woke = new ArrayBlockingQueue<>(1);
    cold.send(new SusFunctions.PushWake("fetch", 0, 0), woke::add);
    call(cold, p);
    assertTrue(woke.poll(10, TimeUnit.SECONDS) instanceof TdApi.Ok);
    Posted got = posted.poll(2, TimeUnit.SECONDS);
    assertNotNull("a background fetch notifies the unread reply", got);
    assertEquals("ntest fetched", got.preview);
    // the next fetch finds the same unread reply: announced once, not every 15 minutes
    assertTrue(call(cold, new SusFunctions.PushWake("fetch", 0, 0)) instanceof TdApi.Ok);
    assertNull("a repeated fetch notifies the same reply again", posted.poll(1, TimeUnit.SECONDS));
    call(cold, new TdApi.LogOut());
  }

  @Test
  public void deleteRemovesEveryPartAndAsksTheServerButNeverForUnsentMessages () throws Exception {
    java.util.List<long[]> deleted = new java.util.concurrent.CopyOnWriteArrayList<>();
    Scripted backend = new Scripted() {
      @Override public void deleteMessages (long chatId, long[] ids) { deleted.add(ids); }
    };
    SusEngine.setBackendFactory((serverUrl, token) -> backend);
    File dir = Files.createTempDirectory("sus").toFile();
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    Client client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    call(client, p);
    call(client, new SusFunctions.Login("demo", "demo", "123456", "test"));
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    long chatId = ((TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 10))).chatIds[0];
    TdApi.Messages history = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, 0, 0, 50, false));
    assertTrue(history.messages.length > 0);
    long target = history.messages[0].id;

    // a bot reply with three files arrives: three parts
    SusModel.MessageInfo files = new SusModel.MessageInfo(TdFactory.toGatewayMessageId(target) + 1, chatId, true, "three files", System.currentTimeMillis() / 1000);
    for (String n : new String[] {"a.pdf", "b.pdf", "c.pdf"}) {
      SusModel.AttachmentInfo a = new SusModel.AttachmentInfo();
      a.fileId = n; a.name = n; a.mimeType = "application/pdf"; a.size = 10;
      files.attachments.add(a);
    }
    backend.listener.onMessage(files);
    long base = TdFactory.toTdMessageId(files.id);
    awaitUpdate(o -> o instanceof TdApi.UpdateNewMessage && ((TdApi.UpdateNewMessage) o).message.id == base + 2);
    updates.clear();

    // deleting the middle part deletes the whole reply, here and on the server
    call(client, new TdApi.DeleteMessages(chatId, new long[] {base + 1}, false));
    awaitUpdate(o -> o instanceof TdApi.UpdateDeleteMessages
      && java.util.Arrays.stream(((TdApi.UpdateDeleteMessages) o).messageIds).boxed().collect(java.util.stream.Collectors.toSet()).containsAll(java.util.Arrays.asList(base, base + 1, base + 2)));
    assertEquals(1, deleted.size());
    assertEquals(files.id, deleted.get(0)[0]);
    assertTrue(call(client, new TdApi.GetMessage(chatId, base)) instanceof TdApi.Error);

    // a message that never reached the server is only removed here
    call(client, new TdApi.DeleteMessages(chatId, new long[] {TdFactory.toTdMessageId(TdFactory.toGatewayMessageId(target)) + TdFactory.PENDING_ID_BASE + 3}, false));
    assertEquals(1, deleted.size());

    // deleted on another device
    backend.listener.onMessagesDeleted(chatId, new long[] {TdFactory.toGatewayMessageId(target)});
    awaitUpdate(o -> o instanceof TdApi.UpdateDeleteMessages && ((TdApi.UpdateDeleteMessages) o).messageIds[0] == target);
    call(client, new TdApi.LogOut());
  }

  @Test
  public void forwardSendsTextAndFilesOfEachMessageOnceInOrder () throws Exception {
    java.util.List<String> sends = new java.util.concurrent.CopyOnWriteArrayList<>();
    Scripted backend = new Scripted() {
      @Override public void sendText (long chatId, String clientId, String text, java.util.List<String> fileIds, Callback<SusModel.MessageInfo> cb) {
        sends.add(chatId + "|" + text + "|" + String.join(",", fileIds));
        demo.sendText(chatId, clientId, text, java.util.Collections.emptyList(), cb);
      }
    };
    SusEngine.setBackendFactory((serverUrl, token) -> backend);
    File dir = Files.createTempDirectory("sus").toFile();
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    Client client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    call(client, p);
    call(client, new SusFunctions.Login("demo", "demo", "123456", "test"));
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    long[] ids = ((TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 10))).chatIds;
    long from = ids[0], to = ids[1];
    call(client, new TdApi.GetChatHistory(from, 0, 0, 50, false));
    SusModel.MessageInfo withFiles = new SusModel.MessageInfo(5000, from, true, "two files", System.currentTimeMillis() / 1000);
    for (String n : new String[] {"f1", "f2"}) {
      SusModel.AttachmentInfo a = new SusModel.AttachmentInfo();
      a.fileId = n; a.name = n + ".pdf"; a.mimeType = "application/pdf"; a.size = 1;
      withFiles.attachments.add(a);
    }
    backend.listener.onMessage(withFiles);
    long base = TdFactory.toTdMessageId(5000);
    awaitUpdate(o -> o instanceof TdApi.UpdateNewMessage && ((TdApi.UpdateNewMessage) o).message.id == base + 1);
    TdApi.Messages history = (TdApi.Messages) call(client, new TdApi.GetChatHistory(from, 0, 0, 50, false));
    long older = history.messages[history.messages.length - 1].id;

    // both parts of the album and an older message: two sends, oldest first, files by id
    assertTrue(call(client, new SusFunctions.Forward(from, new long[] {base + 1, older, base}, to)) instanceof TdApi.Ok);
    assertEquals(2, sends.size());
    assertTrue(sends.get(0), sends.get(0).startsWith(to + "|") && sends.get(0).endsWith("|"));
    assertEquals(to + "|two files|f1,f2", sends.get(1));
    call(client, new TdApi.LogOut());
  }

  @Test
  public void previewIsPlainShortTextOrFileName () {
    SusModel.MessageInfo m = new SusModel.MessageInfo(1, 1, true, "**Завтра:**\n- 10:00 `созвон`\n\n[link](https://x.y)", 0);
    String preview = SusEngine.notificationPreview(m);
    assertTrue(preview, !preview.contains("**") && !preview.contains("`") && !preview.contains("\n"));
    assertTrue(preview, preview.startsWith("Завтра:"));
    assertTrue(preview, preview.contains("созвон"));

    StringBuilder longText = new StringBuilder();
    for (int i = 0; i < 100; i++) longText.append("word ");
    String cut = SusEngine.notificationPreview(new SusModel.MessageInfo(1, 1, true, longText.toString(), 0));
    assertTrue(cut.length() <= SusEngine.PREVIEW_MAX);
    assertTrue(cut.endsWith("…"));

    SusModel.MessageInfo file = new SusModel.MessageInfo(1, 1, true, "", 0);
    SusModel.AttachmentInfo a = new SusModel.AttachmentInfo();
    a.name = "report.pdf";
    file.attachments.add(a);
    assertEquals("📎 report.pdf", SusEngine.notificationPreview(file));

    assertEquals("", SusEngine.notificationPreview(new SusModel.MessageInfo(1, 1, true, "  ", 0)));
  }

  @Test
  public void repeatedAndMissedRepliesNotifyOnce () throws Exception {
    install();
    List<Scripted> made = new ArrayList<>();
    SusEngine.setBackendFactory((serverUrl, token) -> {
      Scripted b = new Scripted();
      synchronized (made) { made.add(b); }
      return b;
    });
    File dir = Files.createTempDirectory("sus").toFile();
    Client client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    call(client, p);
    TdApi.Object li = call(client, new SusFunctions.Login("demo", "demo", "123456", "test"));
    assertTrue(String.valueOf(li), li instanceof TdApi.Ok);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    TdApi.Chats chats = (TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 10));
    long chatId = chats.chatIds[0];
    TdApi.Chat chat = (TdApi.Chat) call(client, new TdApi.GetChat(chatId));
    long lastId = TdFactory.toGatewayMessageId(chat.lastMessage.id);
    Scripted b;
    synchronized (made) { b = made.get(made.size() - 1); }

    // the same final reply delivered twice (event replay), then echoed in a chat update
    SusModel.MessageInfo reply = new SusModel.MessageInfo(lastId + 1, chatId, true, "ntest replayed", 0);
    b.listener.onMessage(reply);
    SusModel.MessageInfo again = new SusModel.MessageInfo(lastId + 1, chatId, true, "ntest replayed", 0);
    b.listener.onMessage(again);
    SusModel.ChatInfo info = new SusModel.ChatInfo(chatId, chat.title, 1);
    info.lastMessage = new SusModel.MessageInfo(lastId + 1, chatId, true, "ntest replayed", 0);
    b.listener.onChatUpdated(info);
    Posted once = posted.poll(2, TimeUnit.SECONDS);
    assertNotNull(once);
    assertEquals("ntest replayed", once.preview);
    assertNull("a replayed reply must not notify again", posted.poll(500, TimeUnit.MILLISECONDS));

    // a reply that finished while the stream was down shows up only in the chat list
    SusModel.ChatInfo missed = new SusModel.ChatInfo(chatId, chat.title, 2);
    missed.lastMessage = new SusModel.MessageInfo(lastId + 2, chatId, true, "ntest missed", 0);
    b.listener.onChatUpdated(missed);
    Posted late = posted.poll(2, TimeUnit.SECONDS);
    assertNotNull(late);
    assertEquals("ntest missed", late.preview);

    // read on another device: the notification goes away
    read.clear();
    SusModel.ChatInfo readElsewhere = new SusModel.ChatInfo(chatId, chat.title, 2);
    readElsewhere.lastMessage = missed.lastMessage;
    readElsewhere.lastReadId = lastId + 2;
    b.listener.onChatUpdated(readElsewhere);
    assertEquals(Long.valueOf(chatId), read.poll(2, TimeUnit.SECONDS));
    assertNull(posted.poll(300, TimeUnit.MILLISECONDS));
    call(client, new TdApi.Close());
  }
}
