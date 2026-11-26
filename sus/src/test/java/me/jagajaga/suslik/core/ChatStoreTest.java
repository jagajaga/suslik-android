package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The chat list and recent history kept on the phone ({@link ChatStore}): a cold start shows them at once, also with
 * the network down, and the server's answer then replaces them (owner, 2026-11-26: "all apps must be fast and work
 * offline with cache").
 */
public class ChatStoreTest {
  private File dir;
  private BlockingQueue<TdApi.Object> updates;

  @Before
  public void setUp () throws Exception {
    dir = Files.createTempDirectory("chatstore").toFile();
    FakeBackend.setNetwork("normal");
    FakeBackend.setSendFailure("off");
    FakeBackend.demoPauseAfterMs = -1;
    // The demo as the app has it (another test in the same JVM may have left its own backend factory).
    SusEngine.setBackendFactory((serverUrl, token) -> {
      if (FakeBackend.DEMO_URL.equalsIgnoreCase(serverUrl.trim())) return token != null ? FakeBackend.resumed() : new FakeBackend();
      return new GatewayBackend(serverUrl, token);
    });
    SusEngine.setAppInBackground(false);
  }

  @After
  public void tearDown () {
    FakeBackend.setNetwork("normal");
    FakeBackend.hangMs = 15_000;
  }

  // ---------------------------------------------------------------- the file

  private static SusModel.MessageInfo message (long chatId, long id, boolean bot, String text) {
    SusModel.MessageInfo m = new SusModel.MessageInfo(id, chatId, bot, text, 1_790_000_000L + id);
    return m;
  }

  @Test
  public void everythingTheGatewaySaysComesBack () throws Exception {
    SusModel.ChatInfo c = new SusModel.ChatInfo(7, "Ремонт кухни", 1_790_000_123L);
    c.sessionKey = "agent:main:7";
    c.pinned = true;
    c.pinOrder = 2;
    c.muted = true;
    c.markedUnread = true;
    c.archived = false;
    c.lastReadId = 40;
    c.unreadCount = 3;
    c.backgroundRunning = 1;
    c.origin = "telegram";
    c.meetingIds.add("m-1");
    c.sourceChatIds.add(5L);
    c.avatarEmoji = "🔧";
    c.avatarCategory = "home";
    c.avatarVersion = 4;
    SusModel.MessageInfo last = message(7, 43, true, "Готово: **три** варианта");
    last.streaming = true;
    last.card = Card.parse("{\"id\":\"c1\",\"kind\":\"choice\",\"title\":\"Which one?\",\"options\":[{\"id\":\"a\",\"label\":\"A\"}]}");
    last.favourite = true;
    last.replyTo = 41;
    last.replyQuote = "три";
    last.clientId = "cid-1";
    last.delivery = "failed";
    last.deliveryStatus = 503;
    last.deliveryError = "bot away";
    last.mentions = Mentions.parse(new org.json.JSONArray("[{\"ref\":\"person:p_1\",\"label\":\"Owen\",\"offset\":0,\"length\":4}]"));
    SusModel.AttachmentInfo a = new SusModel.AttachmentInfo();
    a.fileId = "f-1";
    a.name = "plan.pdf";
    a.mimeType = "application/pdf";
    a.size = 1234;
    a.width = 10;
    a.height = 20;
    a.duration = 3;
    last.attachments.add(a);
    c.lastMessage = last;
    TreeMap<Long, SusModel.MessageInfo> held = new TreeMap<>();
    held.put(41L, message(7, 41, false, "Сделай три варианта"));
    held.put(43L, last);
    Map<Long, Collection<SusModel.MessageInfo>> windows = new HashMap<>();
    windows.put(7L, held.values());

    String json = ChatStore.encode("srv#1", List.of(c), List.of(7L), windows, "{\"folders\":[]}", 1234L);
    ChatStore.Snapshot s = ChatStore.parse(json, "srv#1");
    assertNotNull(s);
    assertEquals(1234L, s.freshAt);
    assertEquals("{\"folders\":[]}", s.folders);
    SusModel.ChatInfo back = s.chats.get(0);
    assertEquals(ChatStore.chatJson(c).toString(), ChatStore.chatJson(back).toString());
    assertEquals("Ремонт кухни", back.title);
    assertTrue(back.pinned && back.muted && back.markedUnread);
    assertEquals(2, back.pinOrder);
    assertEquals(3, back.unreadCount);
    assertEquals("🔧", back.avatarEmoji);
    SusModel.MessageInfo m = back.lastMessage;
    assertEquals(7, m.chatId);
    assertTrue(m.streaming && m.favourite && m.fromBot);
    assertEquals("c1", m.card.id);
    assertEquals(41, m.replyTo);
    assertEquals("три", m.replyQuote);
    assertEquals(503, m.deliveryStatus);
    assertEquals("person:p_1", m.mentions.get(0).ref);
    assertEquals("plan.pdf", m.attachments.get(0).name);
    assertEquals(3, m.attachments.get(0).duration);
    List<SusModel.MessageInfo> w = s.windows.get(7L);
    assertEquals(2, w.size());
    assertEquals(41, w.get(0).id); // oldest first, as the engine holds them
    assertEquals(43, w.get(1).id);
    assertEquals(ChatStore.messageJson(last).toString(), ChatStore.messageJson(w.get(1)).toString());
  }

  @Test
  public void anotherAccountReadsNothing () throws Exception {
    SusModel.ChatInfo c = new SusModel.ChatInfo(1, "x", 1);
    String json = ChatStore.encode(ChatStore.account("https://a.example", "tok-1"), List.of(c), List.of(1L), new HashMap<>(), null, 0);
    assertNotNull(ChatStore.parse(json, ChatStore.account("https://a.example", "tok-1")));
    assertNull(ChatStore.parse(json, ChatStore.account("https://a.example", "tok-2")));
    assertNull(ChatStore.parse(json, ChatStore.account("https://b.example", "tok-1")));
    assertFalse("the token itself is never written", json.contains("tok-1"));
  }

  @Test
  public void windowsKeepTheNewestOfTheMostRecentChatsWithinTheBudget () throws Exception {
    List<SusModel.ChatInfo> chats = new ArrayList<>();
    List<Long> order = new ArrayList<>();
    Map<Long, Collection<SusModel.MessageInfo>> held = new HashMap<>();
    for (long id = 1; id <= ChatStore.MAX_WINDOWS + 10; id++) {
      chats.add(new SusModel.ChatInfo(id, "chat " + id, id));
      order.add(id);
      TreeMap<Long, SusModel.MessageInfo> ms = new TreeMap<>();
      for (long k = 1; k <= ChatStore.WINDOW + 25; k++) ms.put(k, message(id, k, k % 2 == 0, "m" + k));
      held.put(id, ms.values());
    }
    ChatStore.Snapshot s = ChatStore.parse(ChatStore.encode("a", chats, order, held, null, 0), "a");
    assertEquals("every chat is listed", ChatStore.MAX_WINDOWS + 10, s.chats.size());
    assertEquals(ChatStore.MAX_WINDOWS, s.windows.size());
    assertTrue("the most recent chats keep theirs", s.windows.containsKey(1L));
    assertFalse(s.windows.containsKey((long) ChatStore.MAX_WINDOWS + 1));
    List<SusModel.MessageInfo> w = s.windows.get(1L);
    assertEquals(ChatStore.WINDOW, w.size());
    assertEquals(ChatStore.WINDOW + 25, w.get(w.size() - 1).id); // the head stays
    assertEquals(26, w.get(0).id);

    // Long replies: windows stop at the character budget, each cut window keeping its newest messages.
    String big = new String(new char[ChatStore.MAX_CHARS / 10]).replace('\0', 'x');
    Map<Long, Collection<SusModel.MessageInfo>> heavy = new HashMap<>();
    for (long id = 1; id <= 5; id++) {
      TreeMap<Long, SusModel.MessageInfo> ms = new TreeMap<>();
      for (long k = 1; k <= 8; k++) ms.put(k, message(id, k, true, big));
      heavy.put(id, ms.values());
    }
    String json = ChatStore.encode("a", chats.subList(0, 5), order.subList(0, 5), heavy, null, 0);
    assertTrue("within the budget (plus one message)", json.length() < ChatStore.MAX_CHARS + big.length() + 100_000);
    ChatStore.Snapshot h = ChatStore.parse(json, "a");
    assertEquals(8, h.windows.get(1L).size());
    assertEquals(2, h.windows.get(2L).size());
    assertEquals(8, h.windows.get(2L).get(1).id);
    assertFalse(h.windows.containsKey(3L));
  }

  @Test
  public void aBrokenFileIsNoFile () throws Exception {
    Files.write(new File(dir, ChatStore.FILE_NAME).toPath(), "{\"version\":1,\"account\":\"a\",\"chats\":[{\"title\":".getBytes());
    assertNull(new ChatStore(dir).load("a"));
  }

  // ---------------------------------------------------------------- the engine, restarted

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

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    return call(client, f, 10_000);
  }

  private static TdApi.Object call (Client client, TdApi.Function<?> f, long ms) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(ms, TimeUnit.MILLISECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName() + " in " + ms + " ms", r);
    return r;
  }

  private static long[] ids (TdApi.Message[] ms) {
    long[] out = new long[ms.length];
    for (int i = 0; i < ms.length; i++) out[i] = ms[i].id;
    return out;
  }

  private static String text (TdApi.Message m) {
    return m.content instanceof TdApi.MessageText ? ((TdApi.MessageText) m.content).text.text : "";
  }

  /** Signs in to the demo, lists the chats and reads the first chat's history; returns {chatIds, the history}. */
  private Object[] signInAndRead (Client client) throws InterruptedException {
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    assertTrue(call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 50)) instanceof TdApi.Ok);
    TdApi.Chats chats = (TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 50));
    assertTrue(chats.chatIds.length > 1);
    TdApi.Messages h = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chats.chatIds[0], 0, 0, 30, false));
    assertTrue(h.messages.length > 0);
    return new Object[] {chats.chatIds, h};
  }

  @Test
  public void coldStartWithTheNetworkDownShowsTheSavedChatsAndHistory () throws Exception {
    Client client = start();
    Object[] before = signInAndRead(client);
    long[] chatIds = (long[]) before[0];
    TdApi.Messages history = (TdApi.Messages) before[1];
    call(client, new TdApi.Close());
    assertTrue("closing writes the file", new File(dir, ChatStore.FILE_NAME).isFile());

    FakeBackend.setNetwork("offline");
    Client again = start();
    long t0 = System.currentTimeMillis();
    assertTrue(call(again, new TdApi.LoadChats(new TdApi.ChatListMain(), 50), 2000) instanceof TdApi.Ok);
    TdApi.Chats chats = (TdApi.Chats) call(again, new TdApi.GetChats(new TdApi.ChatListMain(), 50), 2000);
    assertArrayEquals("the same chats, in the same order", chatIds, chats.chatIds);
    TdApi.Messages h = (TdApi.Messages) call(again, new TdApi.GetChatHistory(chatIds[0], 0, 0, 30, false), 2000);
    assertArrayEquals("the same messages", ids(history.messages), ids(h.messages));
    assertEquals(text(history.messages[0]), text(h.messages[0]));
    assertTrue("at once, not after the network", System.currentTimeMillis() - t0 < 1500);
    assertTrue(SusEngine.chatsFromStore());
    call(again, new TdApi.Close());
  }

  @Test
  public void aHangingServerDoesNotHoldTheSavedChatsBack () throws Exception {
    Client client = start();
    long[] chatIds = (long[]) signInAndRead(client)[0];
    call(client, new TdApi.Close());

    FakeBackend.hangMs = 4000;
    FakeBackend.setNetwork("hang");
    Client again = start();
    assertTrue(call(again, new TdApi.LoadChats(new TdApi.ChatListMain(), 50), 1500) instanceof TdApi.Ok);
    TdApi.Chats chats = (TdApi.Chats) call(again, new TdApi.GetChats(new TdApi.ChatListMain(), 50), 1500);
    assertArrayEquals(chatIds, chats.chatIds);
    // Older history than the saved window: the request hangs, then the held messages answer instead of an error.
    TdApi.Object older = call(again, new TdApi.GetChatHistory(chatIds[0], 0, 0, 100, false), 8000);
    assertTrue("held messages after the timeout, not an error: " + older, older instanceof TdApi.Messages && ((TdApi.Messages) older).messages.length > 0);
    call(again, new TdApi.Close());
  }

  @Test
  public void theServersListReplacesTheSavedOneWhenItAnswers () throws Exception {
    Client client = start();
    long[] chatIds = (long[]) signInAndRead(client)[0];
    call(client, new TdApi.Close());
    // A chat renamed on the server while this phone is off.
    BlockingQueue<Object> done = new ArrayBlockingQueue<>(1);
    FakeBackend.resumed().updateChat(chatIds[0], "Renamed elsewhere", null, null, (c, e) -> done.add(e == null ? "ok" : e));
    assertEquals("ok", done.poll(5, TimeUnit.SECONDS));

    FakeBackend.setNetwork("offline");
    Client again = start();
    call(again, new TdApi.LoadChats(new TdApi.ChatListMain(), 50), 2000);
    assertTrue(SusEngine.chatsFromStore());
    long fresh = SusEngine.chatsFreshAt();
    assertTrue("the saved list says when it was fresh", fresh > 0);
    // The network back: the server's list comes in.
    FakeBackend.setNetwork("normal");
    long deadline = System.currentTimeMillis() + 15_000;
    String title = null;
    while (!"Renamed elsewhere".equals(title) && System.currentTimeMillis() < deadline) {
      Thread.sleep(100);
      TdApi.Object o = call(again, new TdApi.GetChat(chatIds[0]));
      if (o instanceof TdApi.Chat) title = ((TdApi.Chat) o).title;
    }
    assertEquals("the server's list came in over the saved one", "Renamed elsewhere", title);
    assertFalse(SusEngine.chatsFromStore());
    assertTrue(SusEngine.chatsFreshAt() > fresh);
    call(again, new TdApi.Close());
  }

  @Test
  public void signingOutDeletesTheFile () throws Exception {
    Client client = start();
    signInAndRead(client);
    call(client, new TdApi.Close());
    assertTrue(new File(dir, ChatStore.FILE_NAME).isFile());
    Client again = start();
    call(again, new TdApi.LoadChats(new TdApi.ChatListMain(), 50));
    call(again, new TdApi.LogOut());
    assertFalse(new File(dir, ChatStore.FILE_NAME).exists());
    assertTrue(Arrays.asList(dir.list()).toString(), !Arrays.asList(dir.list()).contains(ChatStore.FILE_NAME));
  }
}
