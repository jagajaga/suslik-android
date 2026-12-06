/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Notify after a cold start: a reply that arrived while the app was dead (killed, phone off) is notified as soon as
 * anything of ours runs again (a boot, a restart, a push, the background fetch), once, never if read, never on an app
 * open, never as a flood. Invented chats "Plans" and "Groceries" on an invented server; times in UTC seconds.
 */
public class NotifyColdStartTest {
  private static final long PLANS = 11, GROCERIES = 12, TRIP = 13, NOTES = 14;
  /** A fixed recent time, so that dates order the chats; UTC seconds. */
  private static final long T = System.currentTimeMillis() / 1000 - 3600;

  /** The server: each chat's newest message and read position as it stands now; failures on demand. */
  private static final class Server implements SusBackend {
    final FakeBackend demo = new FakeBackend(10);
    final Map<Long, SusModel.ChatInfo> chats = Collections.synchronizedMap(new LinkedHashMap<>());
    volatile int listFailures;
    volatile boolean meFails;
    volatile String userId = "1";
    volatile EventListener listener;

    void chat (long id, String title) {
      chats.put(id, new SusModel.ChatInfo(id, title, T));
    }

    /** A finished bot reply [id] at [dateS], unread unless read() says so. */
    void reply (long chatId, long id, long dateS) {
      SusModel.ChatInfo c = chats.get(chatId);
      c.lastMessage = new SusModel.MessageInfo(id, chatId, true, c.title + " reply " + id, dateS);
      c.unreadCount = 1;
      c.updatedAt = dateS;
    }

    void read (long chatId, long upTo) {
      chats.get(chatId).lastReadId = upTo;
      chats.get(chatId).unreadCount = 0;
    }

    @Override
    public void listChats (Callback<List<SusModel.ChatInfo>> cb) {
      if (listFailures > 0) {
        listFailures--;
        SusException offline = new SusException(0, "offline");
        offline.network = true;
        cb.onResult(null, offline);
        return;
      }
      List<SusModel.ChatInfo> out = new ArrayList<>();
      synchronized (chats) {
        for (SusModel.ChatInfo c : chats.values()) {
          SusModel.ChatInfo copy = c.copy();
          if (c.lastMessage != null) {
            SusModel.MessageInfo m = new SusModel.MessageInfo(c.lastMessage.id, c.id, c.lastMessage.fromBot, c.lastMessage.text, c.lastMessage.date);
            m.streaming = c.lastMessage.streaming;
            copy.lastMessage = m;
          }
          out.add(copy);
        }
      }
      cb.onResult(out, null);
    }

    @Override
    public void request (String method, String path, String json, Callback<String> cb) {
      if ("/api/v1/me".equals(path)) {
        if (meFails) cb.onResult(null, new SusException(503, "unavailable"));
        else cb.onResult("{\"account\":\"tester\",\"server\":{\"id\":\"srv-test\"},\"user\":{\"id\":" + userId + "}}", null);
        return;
      }
      if (path != null && path.endsWith("/read")) { // a read made offline stays waiting here
        SusException offline = new SusException(0, "offline");
        offline.network = true;
        cb.onResult(null, offline);
        return;
      }
      demo.request(method, path, json, cb);
    }

    @Override
    public void login (String u, String p, String t, String d, Callback<SusModel.Session> cb) {
      cb.onResult(new SusModel.Session(FakeBackend.DEMO_URL, "token-" + userId, "Tester", "Assistant"), null);
    }

    @Override public void postJson (String path, String json, Callback<String> cb) { demo.postJson(path, json, cb); }
    @Override public void passkeyLogin (String r, String j, String d, Callback<SusModel.Session> cb) { demo.passkeyLogin(r, j, d, cb); }
    @Override public void history (long chatId, long beforeId, int limit, Callback<SusModel.HistoryPage> cb) { demo.history(chatId, beforeId, limit, cb); }
    @Override public void sendText (long chatId, String clientId, String text, List<String> fileIds, Callback<SusModel.MessageInfo> cb) { demo.sendText(chatId, clientId, text, fileIds, cb); }
    @Override public void upload (File file, SusModel.AttachmentInfo meta, Progress progress, Callback<SusModel.AttachmentInfo> cb) { demo.upload(file, meta, progress, cb); }
    @Override public void download (String fileId, File dest, Progress progress, Callback<File> cb) { demo.download(fileId, dest, progress, cb); }
    @Override public void createChat (String title, Callback<SusModel.ChatInfo> cb) { demo.createChat(title, cb); }
    @Override public void updateChat (long chatId, String title, Boolean archived, Boolean pinned, Callback<SusModel.ChatInfo> cb) { demo.updateChat(chatId, title, archived, pinned, cb); }
    @Override public void deleteChat (long chatId, Callback<Void> cb) { demo.deleteChat(chatId, cb); }
    @Override public void markRead (long chatId, long messageId) { }
    @Override public void startEvents (EventListener l) { listener = l; /* the live stream stays down unless a test says otherwise */ }
    @Override public void logout () { }
    @Override public void close () { /* the server outlives every process */ }
  }

  /** The phone's notifier: NotifyOnce over prefs that outlive the process, as SusNotifier keeps them. */
  private static final class Phone implements SusEngine.Notifier {
    final NotifyOnceTest.Prefs prefs = new NotifyOnceTest.Prefs();
    /** "Plans 4" for a post with sound, "Plans 4 silent" without. */
    final BlockingQueue<String> posts = new LinkedBlockingQueue<>();
    volatile boolean enabled = true;
    volatile int failPosts;

    @Override
    public synchronized boolean onBotMessage (long chatId, String chatTitle, String botName, String preview, long messageId, boolean silent) {
      return NotifyOnce.notify(prefs, chatId, messageId, enabled, () -> {
        if (failPosts > 0) {
          failPosts--;
          return false;
        }
        posts.add(chatTitle + " " + TdFactory.toGatewayMessageId(messageId) + (silent ? " silent" : ""));
        return true;
      });
    }

    @Override public synchronized boolean marksFor (String owner) { return NotifyOnce.marksFor(prefs, owner); }

    @Override
    public synchronized void markKnown (Map<Long, Long> tdMessageIds, String owner) {
      if (owner != null) NotifyOnce.seed(prefs, owner, tdMessageIds);
      else NotifyOnce.markKnown(prefs, tdMessageIds);
    }

    @Override public synchronized void onSignedOut () { prefs.clear(); }

    long mark (long chatId) {
      return TdFactory.toGatewayMessageId(prefs.marked(chatId));
    }

    List<String> drain () {
      List<String> out = new ArrayList<>();
      posts.drainTo(out);
      return out;
    }
  }

  private final BlockingQueue<TdApi.Object> updates = new LinkedBlockingQueue<>();
  private Server server;
  private Phone phone;
  private File dir;
  private TdApi.SetTdlibParameters params;
  private final long ownerRecheckMs = SusEngine.ownerRecheckMs;

  @Before
  public void setUp () throws Exception {
    SusEngine.closeAllForTest(); // earlier tests' engines would act on this notifier too
    server = new Server();
    phone = new Phone();
    SusEngine.setBackendFactory((url, token) -> server);
    SusEngine.setNotifier(phone);
    dir = Files.createTempDirectory("sus").toFile();
    params = new TdApi.SetTdlibParameters();
    params.databaseDirectory = dir.getAbsolutePath();
    params.filesDirectory = dir.getAbsolutePath();
    server.chat(PLANS, "Plans");
    server.chat(GROCERIES, "Groceries");
    server.reply(PLANS, 3, T);
    server.read(PLANS, 3);
    server.reply(GROCERIES, 2, T - 60);
    server.read(GROCERIES, 2);
  }

  @After
  public void tearDown () throws Exception {
    SusEngine.closeAllForTest();
    SusEngine.ownerRecheckMs = ownerRecheckMs;
    SusEngine.setNotifier(null);
    SusEngine.setAppInBackground(false);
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

  /** Signs in with the app in front and waits for the first chat list; the process stays alive. */
  private Client signIn () throws InterruptedException {
    SusEngine.setAppInBackground(false);
    Client client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    call(client, params);
    TdApi.Object in = call(client, new SusFunctions.Login("demo", "demo", "123456", "test"));
    assertTrue(String.valueOf(in), in instanceof TdApi.Ok);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    return client;
  }

  /** The process dies (its copy of the chats is saved, as when Android stops it after the app went to the back). */
  private static void kill (Client client) throws InterruptedException {
    call(client, new TdApi.Close());
  }

  /** A fresh process woken by [kind] (boot, restart, push, fetch) in the background; returns once it has answered. */
  private Client wake (String kind, long chatId, long messageId) throws InterruptedException {
    SusEngine.setAppInBackground(true);
    Client cold = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    BlockingQueue<TdApi.Object> woke = new ArrayBlockingQueue<>(1);
    cold.send(new SusFunctions.PushWake(kind, chatId, messageId), woke::add); // before the session is even restored
    call(cold, params);
    assertTrue(woke.poll(10, TimeUnit.SECONDS) instanceof TdApi.Ok);
    return cold;
  }

  /** Another wake of a running process. */
  private static void wakeAgain (Client client, String kind) throws InterruptedException {
    assertTrue(call(client, new SusFunctions.PushWake(kind, 0, 0)) instanceof TdApi.Ok);
  }

  /** Edits the saved session (as a new sign-in token, or a session saved before accounts were kept, would). */
  private void editSession (java.util.function.Consumer<Properties> edit) throws Exception {
    File f = new File(dir, "suslik-session.properties");
    Properties p = new Properties();
    try (FileInputStream in = new FileInputStream(f)) {
      p.load(in);
    }
    edit.accept(p);
    try (FileOutputStream out = new FileOutputStream(f)) {
      p.store(out, null);
    }
  }

  private static Set<String> set (String... posts) {
    return new HashSet<>(Arrays.asList(posts));
  }

  @Test
  public void aReplyThatArrivedWhileKilledIsPostedOnceWhenSomethingOfOursRunsAgain () throws Exception {
    kill(signIn());
    assertEquals("signing in announces nothing", List.of(), phone.drain());
    server.reply(PLANS, 4, T + 60); // the bot answered while the phone was off

    Client started = wake("start", 0, 0);
    assertEquals(List.of("Plans 4"), phone.drain());
    wakeAgain(started, "start");
    wakeAgain(started, "fetch");
    assertEquals("once", List.of(), phone.drain());
    // the fetch keeps catching up in a running process: a reply its live stream missed
    server.reply(GROCERIES, 5, T + 120);
    wakeAgain(started, "fetch");
    assertEquals(List.of("Groceries 5"), phone.drain());
    kill(started);

    kill(wake("fetch", 0, 0));
    kill(wake("start", 0, 0));
    assertEquals("the marks outlive the process", List.of(), phone.drain());
  }

  @Test
  public void aColdPushForOneChatAlsoAnnouncesTheOthersWithOneSound () throws Exception {
    kill(signIn());
    server.reply(PLANS, 4, T + 60);
    server.reply(GROCERIES, 6, T + 120);

    kill(wake("message", PLANS, 4));
    assertEquals(List.of("Groceries 6", "Plans 4 silent"), phone.drain());
  }

  @Test
  public void readMutedStreamingOrOwnMessagesPostNothing () throws Exception {
    server.chat(TRIP, "Trip");
    server.chat(NOTES, "Notes");
    kill(signIn());
    server.reply(PLANS, 4, T + 60);
    server.read(PLANS, 4); // read on another device before the phone came back
    server.reply(GROCERIES, 6, T + 120);
    server.chats.get(GROCERIES).muted = true;
    server.reply(TRIP, 3, T + 180);
    server.chats.get(TRIP).lastMessage.streaming = true;
    server.reply(NOTES, 2, T + 240);
    server.chats.get(NOTES).lastMessage.fromBot = false; // the owner wrote last

    Client started = wake("start", 0, 0);
    wakeAgain(started, "message"); // no chat named
    assertTrue(call(started, new SusFunctions.PushWake("message", GROCERIES, 6)) instanceof TdApi.Ok);
    assertEquals("muted, even when a push names it", List.of(), phone.drain());
    kill(started);
  }

  @Test
  public void aReadMadeOfflineHereCountsAsRead () throws Exception {
    kill(signIn());
    server.reply(PLANS, 4, T + 60);
    // read on this phone with no connection, before it was killed: the server doesn't know yet
    PendingChanges waiting = new PendingChanges(dir);
    waiting.put(PendingChanges.Change.read(PLANS, 4, System.currentTimeMillis()));

    Client started = wake("start", 0, 0);
    assertEquals(List.of(), phone.drain());
    wakeAgain(started, "fetch");
    assertEquals(List.of(), phone.drain());
    kill(started);
  }

  @Test
  public void anAppOpenAnnouncesNothing () throws Exception {
    kill(signIn());
    server.reply(PLANS, 4, T + 60);

    // opened by hand: no wake, in front
    SusEngine.setAppInBackground(false);
    Client opened = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    call(opened, params);
    call(opened, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    assertEquals(List.of(), phone.drain());
    kill(opened);

    // a process started with no wake while nothing is on screen yet (the background connection or an upload starting
    // it before the activity does): no catch-up either
    SusEngine.setAppInBackground(true);
    Client quiet = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    call(quiet, params);
    call(quiet, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    assertEquals(List.of(), phone.drain());
    kill(quiet);

    // a start wake that is handled while a screen is in front (the app was opened meanwhile)
    SusEngine.setAppInBackground(false);
    Client front = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    BlockingQueue<TdApi.Object> woke = new ArrayBlockingQueue<>(1);
    front.send(new SusFunctions.PushWake("start", 0, 0), woke::add);
    call(front, params);
    assertTrue(woke.poll(10, TimeUnit.SECONDS) instanceof TdApi.Ok);
    assertEquals(List.of(), phone.drain());
    kill(front);
  }

  @Test
  public void theFirstListOfAnAccountWithoutMarksIsSilentAndSeedsThem () throws Exception {
    server.reply(PLANS, 4, T + 60); // unread when he signs in: not news
    Client in = signIn();
    assertEquals(4, phone.mark(PLANS));
    assertEquals(2, phone.mark(GROCERIES));
    kill(in);
    kill(wake("start", 0, 0));
    assertEquals("no flood after a sign-in", List.of(), phone.drain());

    // an upgrade from a version without marks: the phone's copy of the chats is older than the server's list
    phone.prefs.clear();
    server.reply(GROCERIES, 7, T + 120);
    kill(wake("start", 0, 0));
    assertEquals("seeded from the server's list, before any catch-up", List.of(), phone.drain());
    assertEquals(7, phone.mark(GROCERIES));

    server.reply(PLANS, 5, T + 180);
    kill(wake("fetch", 0, 0));
    assertEquals("a later reply is posted", List.of("Plans 5"), phone.drain());
  }

  @Test
  public void aFailedListNeitherAnnouncesNorUsesUpTheCatchUp () throws Exception {
    server.reply(PLANS, 4, T + 60);
    kill(signIn()); // the phone's copy has Plans 4 unread
    phone.prefs.marks.remove(PLANS); // its mark never landed
    server.read(PLANS, 4); // read on another device meanwhile
    server.reply(GROCERIES, 7, T + 120);
    server.listFailures = 1; // the first list after the boot fails (no network yet)

    kill(wake("start", 0, 0));
    assertEquals("only after a good list, and nothing read elsewhere", List.of("Groceries 7"), phone.drain());
  }

  @Test
  public void eightChatsWithNewsPostTheFiveNewestByDateAndMarkTheRest () throws Exception {
    String[] names = {"Plans", "Groceries", "Trip", "Notes", "Garden", "Books", "Recipes", "Budget"};
    server.chats.clear();
    for (int i = 0; i < 8; i++) {
      server.chat(i + 1, names[i]);
      server.reply(i + 1, 2, T);
      server.read(i + 1, 2);
    }
    kill(signIn());
    // message ids order messages within a chat only: here they run against the dates
    for (int i = 0; i < 8; i++) server.reply(i + 1, 20 - i, T + 60L * (i + 1));

    Client started = wake("start", 0, 0);
    assertEquals(List.of("Budget 13", "Recipes 14 silent", "Books 15 silent", "Garden 16 silent", "Notes 17 silent"), phone.drain());
    for (int i = 0; i < 3; i++) assertEquals("capped, marked", 20 - i, phone.mark(i + 1));
    wakeAgain(started, "fetch");
    assertEquals("no later burst", List.of(), phone.drain());
    kill(started);
  }

  @Test
  public void notificationsOffMarkSoTurningThemOnBringsNoFlood () throws Exception {
    kill(signIn());
    server.reply(PLANS, 4, T + 60);
    phone.enabled = false;
    Client started = wake("start", 0, 0);
    assertEquals(List.of(), phone.drain());
    phone.enabled = true;
    wakeAgain(started, "fetch");
    assertEquals(List.of(), phone.drain());
    server.reply(PLANS, 5, T + 120);
    wakeAgain(started, "fetch");
    assertEquals(List.of("Plans 5"), phone.drain());
    kill(started);
  }

  @Test
  public void aPostThatFailsIsNotMarkedAndTheNextFetchPostsIt () throws Exception {
    kill(signIn());
    server.reply(PLANS, 4, T + 60);
    phone.failPosts = 1;
    Client started = wake("start", 0, 0);
    assertEquals(List.of(), phone.drain());
    assertEquals(3, phone.mark(PLANS));
    wakeAgain(started, "fetch");
    assertEquals(List.of("Plans 4"), phone.drain());
    kill(started);
  }

  @Test
  public void aNewTokenForTheSameAccountKeepsItsMarks () throws Exception {
    kill(signIn());
    editSession(p -> p.setProperty("token", "token-renewed"));
    server.reply(PLANS, 4, T + 60);
    kill(wake("start", 0, 0));
    assertEquals("not re-seeded over the waiting reply", List.of("Plans 4"), phone.drain());
  }

  @Test
  public void anUnknownOwnerHoldsTheCatchUpUntilItIsKnown () throws Exception {
    kill(signIn());
    editSession(p -> { p.remove("owner"); p.remove("account"); }); // saved before accounts were kept
    server.meFails = true;
    server.reply(PLANS, 4, T + 60);
    Client started = wake("start", 0, 0);
    assertNull("whose marks these are isn't known yet", phone.posts.poll(500, TimeUnit.MILLISECONDS));

    server.meFails = false;
    SusEngine.ownerRecheckMs = 0;
    SusEngine.recheckOwner();
    assertEquals("Plans 4", phone.posts.poll(5, TimeUnit.SECONDS));
    SusEngine.recheckOwner();
    assertNull("one catch-up", phone.posts.poll(500, TimeUnit.MILLISECONDS));
    kill(started);
  }

  @Test
  public void signingOutForgetsTheMarksSoTheNextAccountIsSeededNotSilenced () throws Exception {
    server.reply(PLANS, 9, T + 60);
    Client first = signIn();
    assertEquals(9, phone.mark(PLANS));
    call(first, new TdApi.LogOut());
    assertEquals(0, phone.mark(PLANS));

    // another account on the same server; its chat has the same id and fewer messages
    server.userId = "2";
    server.chats.clear();
    server.chat(PLANS, "Plans");
    server.reply(PLANS, 3, T);
    kill(signIn());
    assertEquals("not flooded", List.of(), phone.drain());
    server.reply(PLANS, 4, T + 60);
    kill(wake("start", 0, 0));
    assertEquals("not silenced by the other account's mark", List.of("Plans 4"), phone.drain());
  }

  @Test
  public void oneListPassMakesOneSoundAcrossChats () throws Exception {
    Client client = signIn();
    SusEngine.setAppInBackground(true);
    // the live stream was down (a long Doze): two replies show up only in the list once it reconnects
    server.reply(PLANS, 4, T + 60);
    server.reply(GROCERIES, 6, T + 120);
    server.listener.onConnectionState(true);
    String first = phone.posts.poll(5, TimeUnit.SECONDS), second = phone.posts.poll(5, TimeUnit.SECONDS);
    assertNotNull(first);
    assertNotNull(second);
    assertEquals(set("Plans 4", "Groceries 6"), set(first.replace(" silent", ""), second.replace(" silent", "")));
    assertEquals("one of them sounds", 1, (first.endsWith("silent") ? 0 : 1) + (second.endsWith("silent") ? 0 : 1));

    // a live reply on its own sounds
    server.listener.onMessage(new SusModel.MessageInfo(5, PLANS, true, "Plans reply 5", T + 180));
    assertEquals("Plans 5", phone.posts.poll(5, TimeUnit.SECONDS));
    kill(client);
  }

  @Test
  public void aLiveReplyAlreadyReadIsNotPosted () throws Exception {
    Client client = signIn();
    SusEngine.setAppInBackground(true);
    // the reply was still streaming when it was read on another device; then it finishes
    server.reply(PLANS, 4, T + 60);
    server.chats.get(PLANS).lastMessage.streaming = true;
    server.read(PLANS, 4);
    server.listener.onConnectionState(true);
    Thread.sleep(500);
    server.listener.onMessage(new SusModel.MessageInfo(4, PLANS, true, "Plans reply 4", T + 60));
    assertNull(phone.posts.poll(1, TimeUnit.SECONDS));
    kill(client);
  }

  @Test
  public void theAgeLimitIsOffUnlessSet () {
    assertFalse(SusEngine.tooOld(T - 30 * 86400, T, 0));
    assertTrue(SusEngine.tooOld(T - 86401, T, 86400));
    assertFalse(SusEngine.tooOld(T - 3600, T, 86400));
    assertEquals("the owner's default: any age, within the cap", 0, SusEngine.CATCH_UP_MAX_AGE_S);
    assertEquals(5, SusEngine.CATCH_UP_CHATS);
    assertFalse("an app open stays quiet", SusEngine.CATCH_UP_ON_OPEN);
  }
}
