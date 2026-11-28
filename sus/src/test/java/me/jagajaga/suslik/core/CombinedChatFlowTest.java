package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The owner's report (Android 2.1.64, demo): a chat made by Tidy up's Combine showed an unread "1". The gateway makes
 * it with its first (bot) message already read (lastReadId = that message, unreadCount 0) and later REPLACES that
 * message's text with the digests (a `message` event for the same id). The engine did not hold the message (the chat
 * was never opened) and counted the edit as a new reply. An edit of a message the chat row already has must never
 * make the chat unread; a genuinely new reply still does.
 *
 * And the originals it archived stayed in the folder tab (the gateway's folders still list archived chats): an
 * archived chat is in no folder tab, as on the Mac, and comes back to it when unarchived.
 */
public class CombinedChatFlowTest {
  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(20_000);
  private final List<TdApi.Object> seen = new ArrayList<>();
  private CatchUpFlowTest.Cuttable backend;
  private Client client;

  @After
  public void reset () {
    SusEngine.setBackendFactory((serverUrl, token) -> {
      if (FakeBackend.DEMO_URL.equalsIgnoreCase(serverUrl.trim())) return new FakeBackend();
      return new GatewayBackend(serverUrl, token);
    });
  }

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), r);
    return r;
  }

  private void drain (long ms) throws InterruptedException {
    long deadline = System.currentTimeMillis() + ms;
    while (System.currentTimeMillis() < deadline) {
      TdApi.Object o = updates.poll(50, TimeUnit.MILLISECONDS);
      if (o != null) seen.add(o);
    }
  }

  private void signIn () throws Exception {
    backend = new CatchUpFlowTest.Cuttable();
    SusEngine.setBackendFactory((url, token) -> backend);
    File dir = Files.createTempDirectory("sus").toFile();
    client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    call(client, p);
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 50));
    drain(300);
  }

  private int unreadOf (long chatId) throws InterruptedException {
    TdApi.Object o = call(client, new TdApi.GetChat(chatId));
    assertTrue(String.valueOf(o), o instanceof TdApi.Chat);
    return ((TdApi.Chat) o).unreadCount;
  }

  /** The highest unread count the list was ever told for [chatId] (what the badge showed at any moment). */
  private int mostUnreadShown (long chatId) {
    int most = 0;
    for (TdApi.Object o : seen) {
      if (o instanceof TdApi.UpdateChatReadInbox && ((TdApi.UpdateChatReadInbox) o).chatId == chatId) most = Math.max(most, ((TdApi.UpdateChatReadInbox) o).unreadCount);
      if (o instanceof TdApi.UpdateNewChat && ((TdApi.UpdateNewChat) o).chat.id == chatId) most = Math.max(most, ((TdApi.UpdateNewChat) o).chat.unreadCount);
    }
    return most;
  }

  /** The chats Telegram X lists in folder [folderId] (its chat list asks GetChats). */
  private List<Long> folderChats (int folderId) throws InterruptedException {
    TdApi.Object o = call(client, new TdApi.GetChats(new TdApi.ChatListFolder(folderId), 100));
    assertTrue(String.valueOf(o), o instanceof TdApi.Chats);
    List<Long> out = new ArrayList<>();
    for (long id : ((TdApi.Chats) o).chatIds) out.add(id);
    return out;
  }

  private int trips () throws InterruptedException {
    return folderNamed("Trips");
  }

  /** The demo's folder called [name], as the engine announced it. */
  private int folderNamed (String name) throws InterruptedException {
    for (int i = 0; i < 50; i++) {
      for (int k = seen.size() - 1; k >= 0; k--) {
        if (!(seen.get(k) instanceof TdApi.UpdateChatFolders)) continue;
        for (TdApi.ChatFolderInfo f : ((TdApi.UpdateChatFolders) seen.get(k)).chatFolders) if (f.name.text.text.contains(name)) return f.id;
        break;
      }
      drain(100);
    }
    return 0;
  }

  /** The last folder position the list was told for [chatId] in [folderId]: 0 = not in its tab. */
  private long folderOrder (long chatId, int folderId) {
    long order = -1;
    for (TdApi.Object o : seen) {
      if (!(o instanceof TdApi.UpdateChatPosition)) continue;
      TdApi.UpdateChatPosition u = (TdApi.UpdateChatPosition) o;
      if (u.chatId == chatId && u.position.list instanceof TdApi.ChatListFolder && ((TdApi.ChatListFolder) u.position.list).chatFolderId == folderId) order = u.position.order;
    }
    return order;
  }

  /** The folder's chat count as last told to the list (UpdateUnreadChatCount.totalCount), -1 before any. */
  private int folderTotal (int folderId) {
    int total = -1;
    for (TdApi.Object o : seen) {
      if (o instanceof TdApi.UpdateUnreadChatCount && ((TdApi.UpdateUnreadChatCount) o).chatList instanceof TdApi.ChatListFolder
        && ((TdApi.ChatListFolder) ((TdApi.UpdateUnreadChatCount) o).chatList).chatFolderId == folderId) total = ((TdApi.UpdateUnreadChatCount) o).totalCount;
    }
    return total;
  }

  @Test
  public void anArchivedChatLeavesItsFolderTabAndComesBack () throws Exception {
    signIn();
    int trips = trips();
    assertTrue(trips != 0);
    long cabin = backend.demo.chatIdByTitle("Packing list for the cabin");
    assertTrue(folderChats(trips).contains(cabin));
    int total = folderTotal(trips);
    assertTrue(total > 0);
    backend.demo.setArchived(cabin, true);
    drain(500);
    assertFalse("archived, still in the folder tab", folderChats(trips).contains(cabin));
    assertEquals("the tab was told", 0, folderOrder(cabin, trips));
    assertEquals("the tab's count", total - 1, folderTotal(trips));
    // Filed into another folder while archived: not in that tab either.
    int finance = folderNamed("Finance");
    assertTrue(finance != 0);
    backend.demo.folders().addChat(finance, cabin, false);
    backend.demo.folders().emitNow();
    drain(500);
    assertFalse(folderChats(finance).contains(cabin));
    assertTrue("told it is in the tab", folderOrder(cabin, finance) <= 0);
    backend.demo.setArchived(cabin, false);
    drain(500);
    assertTrue(folderChats(trips).contains(cabin));
    assertTrue("back in the tab", folderOrder(cabin, trips) > 0);
  }

  private static SusModel.MessageInfo bot (long id, long chatId, String text) {
    return new SusModel.MessageInfo(id, chatId, true, text, System.currentTimeMillis() / 1000L);
  }

  /** A chat event as the gateway's GET /api/v1/chats words it (GatewayBackend.parseChat's fields). */
  private static SusModel.ChatInfo chat (long id, String title, SusModel.MessageInfo last, long lastReadId, int unread) {
    SusModel.ChatInfo c = new SusModel.ChatInfo(id, title, last.date);
    c.sessionKey = "draft:test-" + id;
    c.lastMessage = last;
    c.lastReadId = lastReadId;
    c.unreadCount = unread;
    return c;
  }

  @Test
  public void theDigestReplacingTheReadFirstMessageLeavesTheNewChatRead () throws Exception {
    signIn();
    long id = 7001;
    // As the gateway's makeChat: one `chat` event, its first message read; no `message` event yet.
    SusModel.MessageInfo seed = bot(41, id, "Combining 2 chats into this one; their summaries follow in a moment.");
    SusModel.ChatInfo made = chat(id, "Garden shed plans", seed, 41, 0);
    made.combining = new Tidy.Combining(3, "summarising", "summarising…");
    backend.engine.onChatUpdated(made);
    drain(300);
    assertEquals(0, unreadOf(id));
    // The digests are in: the same message, new text (`message` event), then the chat without "summarising…".
    backend.engine.onMessage(bot(41, id, "I combined 2 chats into this one. The originals are archived and linked below."));
    SusModel.ChatInfo done = chat(id, "Garden shed plans", bot(41, id, "I combined 2 chats into this one."), 41, 0);
    backend.engine.onChatUpdated(done);
    drain(500);
    assertEquals("the edit made the new chat unread", 0, unreadOf(id));
    assertEquals("the badge never showed", 0, mostUnreadShown(id));
  }

  @Test
  public void anEditedUnreadReplyIsCountedOnceAndANewReplyStillCounts () throws Exception {
    signIn();
    long id = 7002;
    // A reply that came while the app was away: the row counts it (read up to 5, last message 6, unread 1).
    backend.engine.onChatUpdated(chat(id, "Bike service", bot(6, id, "The shop opens at 9."), 5, 1));
    drain(300);
    assertEquals(1, unreadOf(id));
    backend.engine.onMessage(bot(6, id, "The shop opens at 9:30 on Saturdays."));
    drain(300);
    assertEquals("an edit of a counted reply counted again", 1, unreadOf(id));
    // A new reply in a chat that is not open: unread, as before.
    backend.engine.onMessage(bot(7, id, "They also have the chain you asked about."));
    drain(300);
    assertEquals(2, unreadOf(id));
    // Its edit (held now) does not count again either.
    backend.engine.onMessage(bot(7, id, "They also have the chain and the brake pads."));
    drain(300);
    assertEquals(2, unreadOf(id));
  }

  @Test
  public void thePillsShorterWordsKeepWhatFailed () {
    // The gateway's activity texts (src/tidy.js activity()).
    assertEquals(Collections.singletonList("Combining 2 groups…"), new Tidy.Activity(2, 0, 0, "Combining 2 groups…").labels());
    assertEquals(java.util.Arrays.asList("Combining 2 groups… · 1 done", "Combining 2 groups…"),
      new Tidy.Activity(2, 0, 1, "Combining 2 groups… · 1 done").labels());
    assertEquals(java.util.Arrays.asList("Combined 1 group · 1 group couldn’t be combined", "1 group couldn’t be combined"),
      new Tidy.Activity(0, 1, 1, "Combined 1 group · 1 group couldn’t be combined").labels());
    assertEquals(java.util.Arrays.asList("Combining 1 group… · 1 done · 1 group couldn’t be combined",
        "Combining 1 group… · 1 group couldn’t be combined", "1 group couldn’t be combined"),
      new Tidy.Activity(1, 1, 1, "Combining 1 group… · 1 done · 1 group couldn’t be combined").labels());
    assertEquals(java.util.Arrays.asList("Combining 1 group… · 1 done · 2 done", "Combining 1 group…"),
      new Tidy.Activity(1, 0, 3, "Combining 1 group… · 1 done · 2 done").labels());
    assertTrue(new Tidy.Activity(0, 0, 0, "").labels().size() <= 1);
  }

  @Test
  public void alreadyCountedIsTheReadPositionOrTheRowsLastMessage () {
    SusModel.ChatInfo c = chat(1, "t", bot(6, 1, "x"), 4, 2);
    assertTrue(SusEngine.alreadyCounted(bot(3, 1, "x"), c));
    assertTrue(SusEngine.alreadyCounted(bot(4, 1, "x"), c));
    assertTrue(SusEngine.alreadyCounted(bot(6, 1, "x"), c));
    assertFalse(SusEngine.alreadyCounted(bot(7, 1, "x"), c));
    c.lastMessage = null;
    assertTrue("read", SusEngine.alreadyCounted(bot(4, 1, "x"), c));
    assertFalse(SusEngine.alreadyCounted(bot(5, 1, "x"), c));
  }

  private String request (String method, String path, String body, String key) throws InterruptedException {
    BlockingQueue<Object[]> q = new ArrayBlockingQueue<>(1);
    backend.demo.request(method, path, body, key, (r, e) -> q.add(new Object[] {r, e}));
    Object[] got = q.poll(5, TimeUnit.SECONDS);
    assertNotNull("answered", got);
    if (got[1] != null) {
      SusException e = (SusException) got[1];
      return "ERR " + e.code + " " + (e.body != null ? e.body : e.getMessage());
    }
    return (String) got[0];
  }

  @Test
  public void aDemoCombineInTheBackgroundArrivesRead () throws Exception {
    long q = DemoTidy.queuedMs, s = DemoTidy.summarisingMs, f = DemoTidy.finishingMs;
    DemoTidy.queuedMs = 20;
    DemoTidy.summarisingMs = 200;
    DemoTidy.finishingMs = 20;
    try {
      signIn();
      Tidy.Group group = null;
      for (Tidy.Group g : Tidy.parse(request("GET", Tidy.PATH, null, null)).groups) if (g.id != DemoTidy.CABIN && g.open()) { group = g; break; }
      assertNotNull("a demo group to combine", group);
      List<Long> ids = Tidy.chosen(group, Tidy.initiallyChecked(group));
      // Keys of their own: the demo keeps idempotency keys for the whole JVM (TidyTest uses k1…k4).
      String asks = request("POST", Tidy.combinePath(group.id), Tidy.combineBody(ids, trips(), Collections.emptyList(), "unread-1", true), "unread-1");
      List<String> tokens = asks.startsWith("ERR 409 ") ? Tidy.askTokens(Tidy.refusal(409, asks.substring(8)).confirm) : Collections.emptyList();
      Tidy.Started st = Tidy.started(request("POST", Tidy.combinePath(group.id), Tidy.combineBody(ids, trips(), tokens, "unread-2", true), "unread-2"));
      assertNotNull(st);
      long made = st.job.chatId;
      assertTrue(made > 0);
      for (int i = 0; i < 100; i++) {
        Tidy.View v = Tidy.parse(request("GET", Tidy.PATH, null, null));
        if (v.group(group.id) != null && v.group(group.id).job != null && v.group(group.id).job.done()) break;
        drain(50);
      }
      drain(500);
      assertTrue(backend.demo.serverMessagesOf(made).get(0).text.startsWith("I combined"));
      assertEquals("the new chat is unread", 0, unreadOf(made));
      assertEquals("the badge never showed", 0, mostUnreadShown(made));
      // The folder tab: the new chat in, the originals (archived) out.
      int trips = trips();
      List<Long> tab = folderChats(trips);
      assertTrue(tab.contains(made));
      for (long id : ids) assertFalse("an archived original still in the tab: " + id, tab.contains(id));
    } finally {
      DemoTidy.queuedMs = q;
      DemoTidy.summarisingMs = s;
      DemoTidy.finishingMs = f;
    }
  }
}
