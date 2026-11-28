package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Pins (in their order) and favourites are the gateway's, the same on every device at once, also after changes made
 * offline (owner, 2026-11-17: "pins and favourites must be synced between devices").
 */
public class PinsSyncTest {
  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(20_000);
  private final List<TdApi.Object> seen = new ArrayList<>();
  private Client client;
  private File dir;

  @org.junit.Before
  public void setUp () {
    FakeBackend.tidyPin = false; // the demo starts with nothing pinned here
  }

  @After
  public void tearDown () {
    FakeBackend.syncUnreachable = false;
    FakeBackend.dropPinEvents = false;
    FakeBackend.tidyPin = true;
    if (client != null) client.send(new TdApi.Close(), r -> { });
  }

  // Parsing and ordering

  @Test
  public void theGatewaysOrderAndEventsAreParsed () throws Exception {
    SusModel.ChatInfo c = GatewayBackend.parseChat(new JSONObject("{\"id\":5,\"pinned\":true,\"pinOrder\":2}"));
    assertEquals(2, c.pinOrder);
    assertEquals(0, GatewayBackend.parseChat(new JSONObject("{\"id\":5,\"pinned\":false,\"pinOrder\":2}")).pinOrder);
    assertEquals(0, GatewayBackend.parseChat(new JSONObject("{\"id\":5,\"pinned\":true}")).pinOrder);
    assertEquals("a copy keeps the place", 2, c.copy().pinOrder);
    List<String> heard = new ArrayList<>();
    SusBackend.EventListener l = new SusBackend.EventListener() {
      @Override public void onChatUpdated (SusModel.ChatInfo chat) { }
      @Override public void onChatDeleted (long chatId) { }
      @Override public void onMessage (SusModel.MessageInfo message) { }
      @Override public void onTyping (long chatId, boolean active) { }
      @Override public void onConnectionState (boolean connected) { }
      @Override public void onLoggedOut () { }
      @Override public void onPins (long[] chatIds) { heard.add("pins " + java.util.Arrays.toString(chatIds)); }
      @Override public void onFavourite (long chatId, long messageId, boolean on, String entry) {
        heard.add("fav " + chatId + ":" + messageId + " " + on + " " + (entry != null ? new JSONObject(entry).getString("chatTitle") : null));
      }
    };
    GatewayBackend.dispatch(new JSONObject("{\"type\":\"pins\",\"chatIds\":[7,3]}"), l);
    GatewayBackend.dispatch(new JSONObject("{\"type\":\"favourite\",\"chatId\":4,\"messageId\":9,\"favourite\":true,\"favouritedAt\":1,"
      + "\"entry\":{\"chatId\":4,\"chatTitle\":\"T\",\"favouritedAt\":1,\"message\":{\"id\":9}}}"), l);
    GatewayBackend.dispatch(new JSONObject("{\"type\":\"favourite\",\"chatId\":4,\"messageId\":9,\"favourite\":false,\"favouritedAt\":0}"), l);
    assertEquals(List.of("pins [7, 3]", "fav 4:9 true T", "fav 4:9 false null"), heard);
  }

  private static SusModel.ChatInfo chat (long id, long updatedAt, boolean pinned, int pinOrder) {
    SusModel.ChatInfo c = new SusModel.ChatInfo(id, "c" + id, updatedAt);
    c.lastMessage = new SusModel.MessageInfo(1, id, true, "x", updatedAt);
    c.pinned = pinned;
    c.pinOrder = pinOrder;
    return c;
  }

  @Test
  public void pinnedChatsFollowTheGatewaysOrderNotTheirActivity () {
    long old = TdFactory.order(chat(1, 1_000, true, 1));
    long recent = TdFactory.order(chat(2, 1_900_000_000L, true, 2));
    long noOrder = TdFactory.order(chat(3, 1_900_000_001L, true, 0));
    long waiting = TdFactory.order(chat(4, 10, true, -1));
    long unpinned = TdFactory.order(chat(5, 1_900_000_002L, false, 0));
    assertTrue("rank 1 above rank 2, though older", old > recent);
    assertTrue("a known place above a gateway without an order", recent > noOrder);
    assertTrue("a pin on its way on top", waiting > old);
    assertTrue("every pinned chat above the others", noOrder > unpinned);
    for (long o : new long[] {old, recent, noOrder, waiting}) assertTrue(o > 0 && o < (1L << 62));
    assertTrue("same rank: activity decides", TdFactory.order(chat(6, 2_000, true, 3)) > TdFactory.order(chat(7, 1_000, true, 3)));
  }

  @Test
  public void aWaitingChangeIsReplacedByANewerOneOnlyAndSurvivesARestart () throws Exception {
    File d = Files.createTempDirectory("pending").toFile();
    PendingChanges q = new PendingChanges(d);
    PendingChanges.Change first = PendingChanges.Change.pin(1, true, 10);
    PendingChanges.Change newer = PendingChanges.Change.pin(1, false, 20);
    q.put(first);
    q.put(newer);
    q.put(PendingChanges.Change.pin(1, true, 15));
    q.put(PendingChanges.Change.star(2, 3, true, 30, "{\"chatId\":2}"));
    q.put(PendingChanges.Change.order(new long[] {5, 1}, 40));
    PendingChanges again = new PendingChanges(d);
    again.load();
    assertEquals(3, again.all().size());
    assertFalse("the newest change of the chat", again.pin(1).on);
    assertEquals("{\"chatId\":2}", again.star(2, 3).entry);
    assertEquals(5, again.all().get(2).chatIds[0]);
    q.done(first);
    assertNotNull("the server taking the older change leaves the newer one waiting", q.pin(1));
    q.done(newer);
    assertNull(q.pin(1));
  }

  // Through the engine (the demo server stands for the gateway; its events for another device's changes)

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), r);
    return r;
  }

  @SuppressWarnings("unchecked")
  private <T extends TdApi.Object> T await (Class<T> type, Predicate<T> match) throws InterruptedException {
    for (TdApi.Object o : seen) if (type.isInstance(o) && match.test((T) o)) return (T) o;
    long deadline = System.currentTimeMillis() + 10_000;
    while (System.currentTimeMillis() < deadline) {
      TdApi.Object o = updates.poll(100, TimeUnit.MILLISECONDS);
      if (o == null) continue;
      seen.add(o);
      if (type.isInstance(o) && match.test((T) o)) return (T) o;
    }
    fail("timed out waiting for " + type.getSimpleName());
    return null;
  }

  private static void until (BooleanSupplier ok) throws InterruptedException {
    for (int i = 0; i < 200 && !ok.getAsBoolean(); i++) Thread.sleep(10);
  }

  private long[] ids = new long[0];

  /** Signs in to the demo; [titles] -> chat ids in that order. */
  private long[] start (String... titles) throws Exception {
    dir = Files.createTempDirectory("sus").toFile();
    client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateWaitTdlibParameters);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    call(client, p);
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateReady);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 50));
    long[] out = new long[titles.length];
    for (int i = 0; i < titles.length; i++) {
      String t = titles[i];
      out[i] = await(TdApi.UpdateNewChat.class, u -> u.chat.title.equals(t)).chat.id;
    }
    until(() -> FakeBackend.live() != null);
    return out;
  }

  /** The main list's pinned chats as Telegram X gets them, top first. */
  private List<Long> pinned () throws Exception {
    TdApi.Chats chats = (TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 100));
    List<Long> out = new ArrayList<>();
    for (long id : chats.chatIds) {
      TdApi.Chat c = (TdApi.Chat) call(client, new TdApi.GetChat(id));
      for (TdApi.ChatPosition pos : c.positions) if (pos.list instanceof TdApi.ChatListMain && pos.isPinned) out.add(id);
    }
    return out;
  }

  private List<Long> pinnedSoon (List<Long> want) throws Exception {
    List<Long> got = pinned();
    for (int i = 0; i < 200 && !got.equals(want); i++) {
      Thread.sleep(10);
      got = pinned();
    }
    return got;
  }

  @Test
  public void aPinOnAnotherDeviceReSortsThePhoneAtOnceAndADragReachesTheServer () throws Exception {
    long[] c = start("Trip to Varmond", "Code review", "Week plan");
    FakeBackend server = FakeBackend.live();
    long before = System.currentTimeMillis();
    server.otherDevicePins(c[2], true);
    server.otherDevicePins(c[0], true);
    assertEquals("a new pin on top", List.of(c[0], c[2]), pinnedSoon(List.of(c[0], c[2])));
    assertTrue("within a second", System.currentTimeMillis() - before < 1000);
    // Telegram X's drag of a pinned chat: the order goes to the server, which tells every device.
    assertTrue(call(client, new TdApi.SetPinnedChats(new TdApi.ChatListMain(), new long[] {c[2], c[0]})) instanceof TdApi.Ok);
    assertEquals(List.of(c[2], c[0]), pinned());
    until(() -> server.serverPins().equals(List.of(c[2], c[0])));
    assertEquals(List.of(c[2], c[0]), server.serverPins());
    // The menu's Pin: on top here and on the server; Unpin on the other device reaches the phone.
    assertTrue(call(client, new TdApi.ToggleChatIsPinned(new TdApi.ChatListMain(), c[1], true)) instanceof TdApi.Ok);
    assertEquals(List.of(c[1], c[2], c[0]), server.serverPins());
    server.otherDevicePins(c[2], false);
    assertEquals(List.of(c[1], c[0]), pinnedSoon(List.of(c[1], c[0])));
  }

  @Test
  public void aPinsAnswerAloneShowsTheServersOrder () throws Exception {
    long[] c = start("Trip to Varmond", "Code review");
    FakeBackend server = FakeBackend.live();
    FakeBackend.dropPinEvents = true;
    server.otherDevicePins(c[1], true);                     // the phone never hears of it
    assertEquals(List.of(), pinned());
    assertTrue(call(client, new TdApi.ToggleChatIsPinned(new TdApi.ChatListMain(), c[0], true)) instanceof TdApi.Ok);
    assertEquals("the answer's order, other device's pin included", List.of(c[0], c[1]), pinned());
  }

  @Test
  public void aStarOnAnotherDeviceReachesTheFavouritesScreenAtOnce () throws Exception {
    long[] c = start("Code review");
    call(client, new TdApi.GetChatHistory(c[0], 0, 0, 50, false));
    List<String> heard = new CopyOnWriteArrayList<>();
    SusEngine.FavouritesListener l = (chatId, id, on, entry) -> heard.add(chatId + ":" + id + " " + on + (entry != null ? " entry" : ""));
    SusEngine.addFavouritesListener(l);
    try {
      FakeBackend.live().otherDeviceStars(c[0], 2, true);
      until(() -> heard.size() >= 1);
      assertEquals(List.of(c[0] + ":2 true entry"), heard);
      assertTrue(SusEngine.isFavourite(c[0], TdFactory.toTdMessageId(2)));
      FakeBackend.live().otherDeviceStars(c[0], 2, false);
      until(() -> heard.size() >= 2);
      assertEquals(c[0] + ":2 false", heard.get(1));
      assertFalse(SusEngine.isFavourite(c[0], TdFactory.toTdMessageId(2)));
    } finally {
      SusEngine.removeFavouritesListener(l);
    }
  }

  @Test
  public void offlineChangesWaitOnDiskAndGoOutWhenTheServerIsBack () throws Exception {
    long[] c = start("Trip to Varmond", "Code review", "Week plan");
    call(client, new TdApi.GetChatHistory(c[1], 0, 0, 50, false));
    FakeBackend server = FakeBackend.live();
    assertTrue(call(client, new TdApi.ToggleChatIsPinned(new TdApi.ChatListMain(), c[0], true)) instanceof TdApi.Ok);
    FakeBackend.syncUnreachable = true;
    assertTrue("no error for a change that only waits", call(client, new TdApi.ToggleChatIsPinned(new TdApi.ChatListMain(), c[2], true)) instanceof TdApi.Ok);
    assertTrue(call(client, new SusFunctions.SetFavourite(c[1], TdFactory.toTdMessageId(2), true)) instanceof TdApi.Ok);
    assertEquals("shown at once, on top", List.of(c[2], c[0]), pinned());
    assertTrue(SusEngine.isFavourite(c[1], TdFactory.toTdMessageId(2)));
    assertTrue("the Favourites screen gets it while it waits", SusEngine.pendingStarsJson().contains("\"entry\""));
    PendingChanges onDisk = new PendingChanges(dir);
    onDisk.load();
    assertEquals("kept on disk across a restart", 2, onDisk.all().size());
    assertEquals(List.of(c[0]), server.serverPins());
    // Another device's pin meanwhile: the waiting one stays on top.
    server.otherDevicePins(c[1], true);
    assertEquals(List.of(c[2], c[1], c[0]), pinnedSoon(List.of(c[2], c[1], c[0])));
    FakeBackend.syncUnreachable = false;
    server.reconnect();
    until(() -> server.serverPins().size() == 3);
    assertEquals("sent on reconnect; the newer pin on top", List.of(c[2], c[1], c[0]), server.serverPins());
    until(() -> SusEngine.pendingStarsJson().equals("[]"));
    assertEquals("[]", SusEngine.pendingStarsJson());
    JSONObject favs = new JSONObject(((TdApi.Text) call(client, new SusFunctions.Api("GET", "/api/v1/favourites", null))).text);
    assertEquals(2, favs.getJSONArray("favourites").getJSONObject(0).getJSONObject("message").getLong("id"));
  }

  @Test
  public void aChangeQueuedOfflineNeverUndoesANewerOneFromAnotherDevice () throws Exception {
    long[] c = start("Trip to Varmond", "Code review");
    FakeBackend server = FakeBackend.live();
    server.otherDevicePins(c[0], true);
    assertEquals(List.of(c[0]), pinnedSoon(List.of(c[0])));
    FakeBackend.syncUnreachable = true;
    call(client, new TdApi.ToggleChatIsPinned(new TdApi.ChatListMain(), c[0], false));   // made first, waits
    assertEquals(List.of(), pinned());
    Thread.sleep(5);
    server.otherDevicePins(c[1], true);
    server.otherDevicePins(c[0], false);
    server.otherDevicePins(c[0], true);                                                  // newer than the phone's unpin
    until(() -> {
      try { return pinned().equals(List.of(c[1])); } catch (Exception e) { return false; }
    });
    assertEquals("its own unpin still shown while it waits", List.of(c[1]), pinned());
    FakeBackend.syncUnreachable = false;
    server.reconnect();
    assertEquals("the other device's newer pin holds", List.of(c[0], c[1]), pinnedSoon(List.of(c[0], c[1])));
    assertEquals(List.of(c[0], c[1]), server.serverPins());
  }

  @Test
  public void aStarTheServerRefusesIsPutBack () throws Exception {
    long[] c = start("Code review");
    TdApi.Object r = call(client, new SusFunctions.SetFavourite(c[0], TdFactory.toTdMessageId(99), true));
    assertTrue(r instanceof TdApi.Error);
    assertEquals(404, ((TdApi.Error) r).code);
    assertFalse(SusEngine.isFavourite(c[0], TdFactory.toTdMessageId(99)));
    assertEquals("a refusal does not wait for later", "[]", SusEngine.pendingStarsJson());
  }
}
