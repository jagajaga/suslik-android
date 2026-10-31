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
  private static final class Scripted implements SusBackend {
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

  private void install () {
    SusEngine.setNotifier(new SusEngine.Notifier() {
      @Override
      public void onBotMessage (long chatId, String chatTitle, String botName, String preview, long messageId) {
        // Engines of other tests may still be streaming demo replies; count only ours.
        if (preview.contains(MARK)) posted.add(new Posted(chatId, chatTitle, preview, messageId));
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
