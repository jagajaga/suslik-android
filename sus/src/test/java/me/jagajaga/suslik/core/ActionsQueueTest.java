package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * Changes made offline (the offline-first contract): a chat renamed, archived, muted, marked unread or read, and the
 * app's own requests, are shown at once, kept across a restart, sent once the server can be reached with their
 * Idempotency-Key (a retry is not done twice), and taken back with a message only when the server refuses them.
 */
public class ActionsQueueTest {
  private File dir;
  private BlockingQueue<TdApi.Object> updates;
  private final List<String> refused = new CopyOnWriteArrayList<>();

  @Before
  public void setUp () throws Exception {
    dir = Files.createTempDirectory("actions").toFile();
    SusEngine.closeAllForTest(); // an earlier test's engine would flush the shared queue and read the shared network
    FakeBackend.setNetwork("normal");
    FakeBackend.setSendFailure("off");
    SusEngine.setBackendFactory((serverUrl, token) -> {
      if (FakeBackend.DEMO_URL.equalsIgnoreCase(serverUrl.trim())) return token != null ? FakeBackend.resumed() : new FakeBackend();
      return new GatewayBackend(serverUrl, token);
    });
    SusEngine.setAppInBackground(false);
    SusEngine.setNotifier(new SusEngine.Notifier() {
      @Override public boolean onBotMessage (long chatId, String chatTitle, String botName, String preview, long messageId, boolean silent) { return true; }
      @Override public void onChangeRefused (String what, String message) { refused.add(what + ": " + message); }
    });
  }

  @After
  public void tearDown () {
    FakeBackend.setNetwork("normal");
    FakeBackend.hangMs = 15_000;
    SusEngine.setNotifier(null);
  }

  private Client start () throws InterruptedException {
    updates = new ArrayBlockingQueue<>(20_000);
    BlockingQueue<TdApi.Object> q = updates;
    Client client = Client.create(q::add, Throwable::printStackTrace, Throwable::printStackTrace);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    assertTrue(call(client, p) instanceof TdApi.Ok);
    return client;
  }

  /**
   * How long a wait may take before the test calls it hung. Every wait here ends on its own signal (the engine's
   * answer, the condition becoming true): this bound only stops a hang, it is no budget for a slow machine.
   */
  private static final int HUNG_S = 60;

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(HUNG_S, TimeUnit.SECONDS);
    assertNotNull("hung: the engine never answered " + f.getClass().getSimpleName() + " (" + HUNG_S + " s)", r);
    return r;
  }

  private static TdApi.Chat chat (Client c, long id) throws InterruptedException {
    return (TdApi.Chat) call(c, new TdApi.GetChat(id));
  }

  private long signIn (Client client) throws InterruptedException {
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 50));
    TdApi.Chats chats = (TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 50));
    // A chat of the demo server's with an unread reply (not the bot's own first chat, not a new empty one).
    for (int i = 1; i < chats.chatIds.length; i++) {
      TdApi.Chat c = chat(client, chats.chatIds[i]);
      if (c.unreadCount > 0 && onServer(c.id) != null) return c.id;
    }
    throw new AssertionError("the demo has no chat with an unread reply");
  }

  private static SusModel.ChatInfo onServer (long chatId) {
    return FakeBackend.serverChat(chatId);
  }

  private static void waitFor (String what, java.util.concurrent.Callable<Boolean> ok) throws Exception {
    long deadline = System.currentTimeMillis() + HUNG_S * 1000L;
    while (System.currentTimeMillis() < deadline) {
      if (ok.call()) return;
      Thread.sleep(100);
    }
    throw new AssertionError("hung: never " + what + " (" + HUNG_S + " s)");
  }

  @Test public void changesMadeOfflineShowAtOnceSurviveARestartAndReachTheServerOnce () throws Exception {
    Client client = start();
    long id = signIn(client);
    String was = onServer(id).title;
    // A gateway that never answers (within the hang guard): a change that waited on the server would hang here, so
    // the three answers show it is answered at once, from the phone, whatever the machine's speed.
    FakeBackend.hangMs = (HUNG_S + 60) * 1000L;
    FakeBackend.setNetwork("hang");
    assertTrue(call(client, new TdApi.SetChatTitle(id, "Renamed offline")) instanceof TdApi.Ok);
    assertTrue(call(client, new TdApi.SetChatNotificationSettings(id, TdFactory.notificationSettings(true))) instanceof TdApi.Ok);
    assertTrue(call(client, new TdApi.ToggleChatIsMarkedAsUnread(id, true)) instanceof TdApi.Ok);
    FakeBackend.setNetwork("offline");
    TdApi.Chat shown = chat(client, id);
    assertEquals("Renamed offline", shown.title);
    assertTrue(TdFactory.isMuted(shown.notificationSettings));
    assertTrue(shown.isMarkedAsUnread);
    assertEquals("the server has none of it yet", was, onServer(id).title);
    assertTrue(SusEngine.chatChangeWaits(id));
    call(client, new TdApi.Close());

    // A new process, still offline: the changes are still shown (the list from the phone, the queue from its file).
    Client again = start();
    call(again, new TdApi.LoadChats(new TdApi.ChatListMain(), 50));
    TdApi.Chat after = chat(again, id);
    assertEquals("Renamed offline", after.title);
    assertTrue(TdFactory.isMuted(after.notificationSettings));
    assertEquals(3, SusEngine.pendingChangeCount());

    // The network back: everything reaches the server, once each, and the queue empties.
    FakeBackend.setNetwork("normal");
    waitFor("the queue empties", () -> SusEngine.pendingChangeCount() == 0);
    SusModel.ChatInfo server = onServer(id);
    assertEquals("Renamed offline", server.title);
    assertTrue(server.muted && server.markedUnread);
    for (int n : FakeBackend.appliedByKey.values()) assertEquals("no change applied twice", 1, n);
    assertEquals("Renamed offline", chat(again, id).title);
    assertTrue(refused.isEmpty());
    call(again, new TdApi.Close());
  }

  @Test public void aListFromTheServerDoesNotUndoAWaitingChange () throws Exception {
    Client client = start();
    long id = signIn(client);
    FakeBackend.syncUnreachable = true; // the server answers, but the change cannot get through yet
    try {
      assertTrue(call(client, new TdApi.SetChatTitle(id, "Waiting rename")) instanceof TdApi.Ok);
      assertTrue(call(client, new TdApi.SetChatNotificationSettings(id, TdFactory.notificationSettings(true))) instanceof TdApi.Ok);
      TdApi.Messages h = (TdApi.Messages) call(client, new TdApi.GetChatHistory(id, 0, 0, 20, false));
      call(client, new TdApi.ViewMessages(id, new long[] {h.messages[0].id}, null, true));
      SusEngine.setAppInBackground(false); // back in front: the chat list again from the server
      Thread.sleep(1500);
      TdApi.Chat shown = chat(client, id);
      assertEquals("Waiting rename", shown.title);
      assertTrue(TdFactory.isMuted(shown.notificationSettings));
      assertEquals(0, shown.unreadCount);
      assertTrue(SusEngine.chatChangeWaits(id));
    } finally {
      FakeBackend.syncUnreachable = false;
    }
    call(client, new TdApi.Close());
  }

  @Test public void aRetryAfterALostAnswerIsNotAppliedTwice () throws Exception {
    Client client = start();
    long id = signIn(client);
    String req = "PATCH /api/v1/chats/" + id;
    FakeBackend.appliedByRequest.remove(req);
    FakeBackend.loseNextChangeAnswer = true; // applied on the server, the answer lost on the way
    assertTrue(call(client, new TdApi.SetChatTitle(id, "Said once")) instanceof TdApi.Ok);
    Thread.sleep(500);
    assertTrue("kept: no answer is not a refusal", SusEngine.chatChangeWaits(id));
    FakeBackend.setNetwork("offline"); // the connection drops and comes back: the queue goes again
    FakeBackend.setNetwork("normal");
    waitFor("sent again", () -> !SusEngine.chatChangeWaits(id));
    assertEquals("the retry carried the same key: done once", Integer.valueOf(1), FakeBackend.appliedByRequest.get(req));
    assertEquals("Said once", onServer(id).title);
    assertTrue(refused.isEmpty());
    call(client, new TdApi.Close());
  }

  @Test public void aRetryWhileTheFirstTryRunsWaitsInsteadOfFailing () throws Exception {
    Client client = start();
    long id = signIn(client);
    FakeBackend.slowChangesMs = 1500;
    try {
      assertTrue(call(client, new TdApi.SetChatTitle(id, "Slow rename")) instanceof TdApi.Ok);
      Thread.sleep(200);
      FakeBackend.setNetwork("hang"); // a reconnect while the first try still runs: the queue goes again (409)
      FakeBackend.setNetwork("normal");
      waitFor("done", () -> !SusEngine.chatChangeWaits(id));
    } finally {
      FakeBackend.slowChangesMs = 0;
    }
    Thread.sleep(500);
    assertTrue("a try still running is not a refusal: " + refused, refused.isEmpty());
    assertEquals("Slow rename", chat(client, id).title);
    call(client, new TdApi.Close());
  }

  @Test public void aRefusedChangeIsTakenBackWithAMessage () throws Exception {
    Client client = start();
    long id = signIn(client);
    FakeBackend.setNetwork("offline");
    assertTrue(call(client, new TdApi.SetChatTitle(id, "Renamed offline")) instanceof TdApi.Ok);
    assertEquals("Renamed offline", chat(client, id).title);
    // Meanwhile the chat was deleted on another device: the server refuses the rename (404).
    FakeBackend.resumed().deleteChatOnServer(id);
    FakeBackend.setNetwork("normal");
    waitFor("the refusal is told", () -> !refused.isEmpty());
    assertTrue(refused.toString(), refused.get(0).startsWith("title: Chat not found"));
    waitFor("the chat goes, as the server has it", () -> {
      TdApi.Chats left = (TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 100));
      for (long c : left.chatIds) if (c == id) return false;
      return true;
    });
    assertFalse(SusEngine.chatChangeWaits(id));
    call(client, new TdApi.Close());
  }

  @Test public void aReadMadeOfflineStaysReadAndIsSent () throws Exception {
    Client client = start();
    long id = signIn(client);
    TdApi.Messages h = (TdApi.Messages) call(client, new TdApi.GetChatHistory(id, 0, 0, 20, false));
    FakeBackend.setNetwork("offline");
    call(client, new TdApi.ViewMessages(id, new long[] {h.messages[0].id}, null, true));
    assertEquals(0, chat(client, id).unreadCount);
    assertTrue(SusEngine.chatChangeWaits(id));
    FakeBackend.setNetwork("normal");
    waitFor("the read is sent", () -> !SusEngine.chatChangeWaits(id));
    // (the demo server forgets reads by design: its sample replies stay unread for the other captures)
    call(client, new TdApi.Close());
  }

  @Test public void theAppsOwnRequestsWaitAndGoOutWithTheirKey () throws Exception {
    Client client = start();
    signIn(client);
    FakeBackend.setNetwork("offline");
    assertTrue(call(client, new SusFunctions.QueueRequest("inbox:i1:read", "POST", "/api/v1/inbox/i1/read", "{}")) instanceof TdApi.Ok);
    assertTrue("waiting: " + SusEngine.waitingRequests() + " count " + SusEngine.pendingChangeCount(), SusEngine.waitingRequests().contains("inbox:i1:read"));
    FakeBackend.setNetwork("normal");
    waitFor("sent", () -> SusEngine.waitingRequests().isEmpty());
    call(client, new TdApi.Close());
  }

  @Test public void aRetryWithTheSameKeyIsNotDoneTwice () throws Exception {
    FakeBackend server = new FakeBackend();
    long id = 101;
    BlockingQueue<Object> got = new ArrayBlockingQueue<>(4);
    server.request("PATCH", "/api/v1/chats/" + id, "{\"title\":\"Once\"}", "key-1", (a, e) -> got.add(e == null ? a : e));
    Object first = got.poll(HUNG_S, TimeUnit.SECONDS);
    server.request("PATCH", "/api/v1/chats/" + id, "{\"title\":\"Once\"}", "key-1", (a, e) -> got.add(e == null ? a : e));
    Object again = got.poll(HUNG_S, TimeUnit.SECONDS);
    assertEquals("the stored answer", first, again);
    assertEquals(Integer.valueOf(1), FakeBackend.appliedByKey.get("key-1"));
    server.request("POST", "/api/v1/chats/" + id + "/read", "{\"messageId\":1}", "key-1", (a, e) -> got.add(e == null ? "ok" : e));
    Object reused = got.poll(HUNG_S, TimeUnit.SECONDS);
    assertTrue("another request with the same key: " + reused, reused instanceof SusException && ((SusException) reused).code == 422);
  }

  @Test public void theQueueFileKeepsEachChangesKey () throws Exception {
    PendingChanges store = new PendingChanges(dir);
    PendingChanges.Change c = PendingChanges.Change.chat(5, "title", "\"Новое\"", 10);
    store.put(c);
    PendingChanges back = new PendingChanges(dir);
    back.load();
    PendingChanges.Change r = back.chat(5, "title");
    assertEquals(c.idem, r.idem);
    assertEquals("PATCH", r.method());
    assertEquals("/api/v1/chats/5", r.path());
    assertEquals("{\"title\":\"Новое\"}", r.body());
    PendingChanges.Change q = PendingChanges.Change.request("inbox:x:dismiss", "POST", "/api/v1/inbox/x/dismiss", "{}", 11);
    back.put(q);
    PendingChanges third = new PendingChanges(dir);
    third.load();
    assertEquals(List.of("inbox:x:dismiss"), third.requestKeys());
    assertEquals("POST", third.all().get(1).method());
    assertEquals("/api/v1/inbox/x/dismiss", third.all().get(1).path());
  }
}
