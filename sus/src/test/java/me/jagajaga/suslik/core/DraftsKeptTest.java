package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.UnaryOperator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * A chat the server does not list, or says is deleted, keeps what was typed in it and not sent (draft, comments, what
 * waits to sync): only deleting the chat here removes that. Through the real engine and the demo server, whose chat
 * list a test can change. Invented chats and texts only.
 */
public class DraftsKeptTest {
  /** What the server's list becomes before the phone gets it. */
  private volatile UnaryOperator<List<SusModel.ChatInfo>> list;
  private volatile SusBackend.EventListener events;
  /** The code a delete is refused with, 0 for none. */
  private volatile int deleteRefused;
  private final AtomicInteger lists = new AtomicInteger();
  private Client client;
  private File dir;

  @Before
  public void setUp () throws Exception {
    list = l -> l;
    FakeBackend.setSendFailure("off");
    FakeBackend.setNetwork("normal");
    SusEngine.setBackendFactory((url, token) -> watched(token != null ? FakeBackend.resumed() : new FakeBackend()));
    dir = Files.createTempDirectory("sus-drafts-kept").toFile();
  }

  @After
  public void tearDown () throws Exception {
    FakeBackend.draftsUnreachable = false;
    FakeBackend.setSendFailure("off");
    if (client != null) call(new TdApi.Close());
    SusEngine.setBackendFactory((url, token) -> FakeBackend.DEMO_URL.equalsIgnoreCase(url.trim())
      ? (token != null ? FakeBackend.resumed() : new FakeBackend()) : new GatewayBackend(url, token));
  }

  @SuppressWarnings("unchecked")
  private SusBackend watched (SusBackend target) {
    return (SusBackend) Proxy.newProxyInstance(SusBackend.class.getClassLoader(), new Class<?>[] {SusBackend.class}, (proxy, method, args) -> {
      if (method.getName().equals("startEvents")) events = (SusBackend.EventListener) args[0];
      if (method.getName().equals("listChats")) {
        SusBackend.Callback<List<SusModel.ChatInfo>> cb = (SusBackend.Callback<List<SusModel.ChatInfo>>) args[0];
        target.listChats((l, error) -> {
          cb.onResult(l != null ? list.apply(new ArrayList<>(l)) : null, error);
          lists.incrementAndGet();
        });
        return null;
      }
      if (method.getName().equals("deleteChat") && deleteRefused != 0) {
        SusBackend.Callback<Void> cb = (SusBackend.Callback<Void>) args[1];
        cb.onResult(null, new SusException(deleteRefused, "Refused"));
        return null;
      }
      try {
        return method.invoke(target, args);
      } catch (InvocationTargetException e) {
        throw e.getCause();
      }
    });
  }

  // Engine plumbing

  private void start () throws Exception {
    BlockingQueue<Integer> waiting = new ArrayBlockingQueue<>(100);
    client = Client.create(u -> {
      if (u instanceof TdApi.UpdateAuthorizationState) waiting.offer(((TdApi.UpdateAuthorizationState) u).authorizationState.getConstructor());
    }, Throwable::printStackTrace, Throwable::printStackTrace);
    assertEquals(Integer.valueOf(TdApi.AuthorizationStateWaitTdlibParameters.CONSTRUCTOR), waiting.poll(10, TimeUnit.SECONDS));
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    assertTrue(call(p) instanceof TdApi.Ok);
  }

  /** Signs in to the demo; the id of its "Code review" chat. */
  private long signIn () throws Exception {
    start();
    assertTrue(call(new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    listed(1);
    for (SusModel.ChatInfo c : demoChats()) if (c.title.equals("Code review")) return c.id;
    throw new AssertionError("no demo chat");
  }

  private List<SusModel.ChatInfo> demoChats () throws Exception {
    BlockingQueue<List<SusModel.ChatInfo>> got = new ArrayBlockingQueue<>(1);
    FakeBackend.live().listChats((l, e) -> got.add(l));
    List<SusModel.ChatInfo> l = got.poll(10, TimeUnit.SECONDS);
    assertNotNull(l);
    return l;
  }

  private void restart () throws Exception {
    call(new TdApi.Close());
    startAgain();
  }

  private void startAgain () throws Exception {
    int before = lists.get();
    start();
    listed(before + 1);
  }

  /** The server has answered [n] lists and the engine has taken them in. */
  private void listed (int n) throws Exception {
    until(() -> lists.get() >= n);
    assertTrue("the chat list was answered", lists.get() >= n);
    call(new TdApi.GetOption("version"));
  }

  /** The connection comes back: the chats are listed again, as [l] makes them. */
  private void refresh (UnaryOperator<List<SusModel.ChatInfo>> l) throws Exception {
    Thread.sleep(200); // one still on its way is answered first
    list = l;
    int before = lists.get();
    int snapshots = FakeBackend.live().draftSnapshots.get();
    events.onConnectionState(true);
    FakeBackend.live().draftSnapshotNow(); // as the gateway does on every connection
    listed(before + 1);
    until(() -> FakeBackend.live().draftSnapshots.get() > snapshots);
    call(new TdApi.GetOption("version"));
  }

  private static UnaryOperator<List<SusModel.ChatInfo>> without (long chat) {
    return l -> {
      l.removeIf(c -> c.id == chat);
      return l;
    };
  }

  private TdApi.Object call (TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), r);
    return r;
  }

  private static void until (BooleanSupplier ok) throws InterruptedException {
    for (int i = 0; i < 1000 && !ok.getAsBoolean(); i++) Thread.sleep(10);
  }

  private void type (long chat, String text) throws Exception {
    TdApi.FormattedText t = new TdApi.FormattedText(text, new TdApi.TextEntity[0]);
    assertTrue(call(new TdApi.SetChatDraftMessage(chat, null, text.isEmpty() ? null
      : new TdApi.DraftMessage(null, (int) (System.currentTimeMillis() / 1000), new TdApi.DraftMessageContentText(t, null), 0, null))) instanceof TdApi.Ok);
  }

  private void comment (long chat, String text) throws Exception {
    TextComments.current().add(chat, TdFactory.toTdMessageId(2), 0, 4, "Sure", text, 1_700_000_000, true);
    call(new SusFunctions.CommentsChanged(chat));
  }

  /** The draft the chat shows ("" without one), or null when there is no such chat to open. */
  private String shown (long chat) throws Exception {
    TdApi.Object c = call(new TdApi.GetChat(chat));
    return c instanceof TdApi.Chat ? Drafts.text(((TdApi.Chat) c).draftMessage) : null;
  }

  private String draftOnDisk (long chat) {
    Drafts d = new Drafts(dir);
    d.load();
    return Drafts.text(d.get(chat));
  }

  private int commentsOnDisk (long chat) {
    TextComments c = new TextComments(dir);
    c.load();
    return c.count(chat);
  }

  private boolean waitingOnDisk (long chat) {
    DraftSync s = new DraftSync(dir);
    s.load(new Drafts(dir), new TextComments(dir));
    return s.dirty(chat);
  }

  private static String onServer (long chat) {
    org.json.JSONObject d = FakeBackend.live().serverDraft(chat);
    return d == null ? null : d.optString("text");
  }

  private void assertKept (String when, long chat, String text) throws Exception {
    assertEquals(when + ": on the phone", text, draftOnDisk(chat));
    assertEquals(when + ": its comment", 1, commentsOnDisk(chat));
    assertEquals(when + ": the comment shown", 1, TextComments.current().count(chat));
    assertTrue(when + ": still waiting to sync", waitingOnDisk(chat));
    assertEquals(when + ": in its own chat", text, shown(chat));
  }

  /** A chat with a draft and a comment the server has not got. */
  private long unsent (String text) throws Exception {
    long chat = signIn();
    FakeBackend.draftsUnreachable = true;
    type(chat, text);
    comment(chat, "why?");
    return chat;
  }

  // Chat lists

  @Test
  public void aListWithoutTheChatKeepsItsUnsentWork () throws Exception {
    long chat = unsent("invented draft");
    refresh(without(chat));
    assertKept("a partial list", chat, "invented draft");
    refresh(without(chat));
    assertKept("the same list again", chat, "invented draft");
    refresh(l -> Collections.emptyList());
    assertKept("an empty list", chat, "invented draft");
  }

  @Test
  public void aDraftThatHadSyncedIsKeptToo () throws Exception {
    long chat = signIn();
    type(chat, "synced, not sent");
    until(() -> "synced, not sent".equals(onServer(chat)));
    refresh(l -> Collections.emptyList());
    assertEquals("synced, not sent", draftOnDisk(chat));
    assertEquals("synced, not sent", shown(chat));
  }

  @Test
  public void commentsAloneAreKept () throws Exception {
    long chat = signIn();
    FakeBackend.draftsUnreachable = true;
    comment(chat, "only a comment");
    refresh(without(chat));
    assertEquals(1, commentsOnDisk(chat));
    assertTrue(waitingOnDisk(chat));
    assertEquals("the chat is still there", "", shown(chat));
  }

  @Test
  public void aKeptChatIsThereAfterARestart () throws Exception {
    long chat = unsent("over a restart");
    refresh(without(chat));
    restart();
    assertKept("after a restart", chat, "over a restart");
    refresh(l -> Collections.emptyList());
    assertKept("and the next list", chat, "over a restart");
  }

  @Test
  public void aNewEmptyChatKeepsItsDraftOverARestart () throws Exception {
    signIn();
    TdApi.Chat made = (TdApi.Chat) call(new SusFunctions.CreateChat("Invented new chat"));
    // The gateway lists a chat from its first message on.
    list = without(made.id);
    FakeBackend.draftsUnreachable = true;
    type(made.id, "first words");
    restart();
    assertEquals("first words", draftOnDisk(made.id));
    assertTrue(waitingOnDisk(made.id));
    assertEquals("first words", shown(made.id));
    FakeBackend.draftsUnreachable = false;
    refresh(without(made.id));
    until(() -> "first words".equals(onServer(made.id)));
    assertEquals("and it still syncs", "first words", onServer(made.id));
  }

  @Test
  public void savedChatsThatCannotBeReadLoseNoDraft () throws Exception {
    long chat = unsent("the list file broke");
    call(new TdApi.Close());
    Files.write(new File(dir, ChatStore.FILE_NAME).toPath(), "{\"version\":".getBytes(StandardCharsets.UTF_8));
    list = l -> Collections.emptyList();
    startAgain();
    assertEquals("the list file broke", draftOnDisk(chat));
    assertEquals(1, commentsOnDisk(chat));
    assertTrue(waitingOnDisk(chat));
    events.onChatDeleted(chat); // for a chat the phone has no row for now
    call(new TdApi.GetOption("version"));
    assertEquals("the event deletes nothing", "the list file broke", draftOnDisk(chat));
    assertEquals(1, commentsOnDisk(chat));
    assertTrue(waitingOnDisk(chat));
    FakeBackend.draftsUnreachable = false;
    refresh(l -> l);
    assertEquals("shown once the chat is listed", "the list file broke", shown(chat));
    until(() -> "the list file broke".equals(onServer(chat)));
    assertEquals("and synced as before", "the list file broke", onServer(chat));
  }

  @Test
  public void aMissingChatsDraftWaitsUntilTheChatIsBack () throws Exception {
    long chat = unsent("waits for its chat");
    refresh(without(chat));
    FakeBackend.draftsUnreachable = false;
    refresh(without(chat));
    Thread.sleep(300);
    assertNull("nothing goes out for a chat the server does not list", onServer(chat));
    assertKept("meanwhile", chat, "waits for its chat");
    refresh(l -> l);
    until(() -> "waits for its chat".equals(onServer(chat)));
    assertEquals("waits for its chat", onServer(chat));
    assertEquals("waits for its chat", shown(chat));
  }

  // The chat comes back (an event) on a new connection whose `drafts` snapshot is not in yet: its draft waits for that
  // snapshot, since another device may have changed it meanwhile (std drafts2 design, PR 1).
  @Test
  public void aChatBackBeforeTheSnapshotWaitsForItBeforeItsDraftGoes () throws Exception {
    long chat = unsent("waits for the snapshot");
    refresh(without(chat));
    SusModel.ChatInfo info = null;
    for (SusModel.ChatInfo c : demoChats()) if (c.id == chat) info = c;
    assertNotNull(info);
    FakeBackend.draftsUnreachable = false;
    list = l -> l;
    events.onConnectionState(false);
    events.onConnectionState(true); // a new connection; its snapshot has not come
    events.onChatUpdated(info);
    call(new TdApi.GetOption("version"));
    Thread.sleep(400);
    assertNull("nothing goes before the snapshot", onServer(chat));
    assertEquals("waits for the snapshot", shown(chat));
    FakeBackend.live().reconnect();
    until(() -> "waits for the snapshot".equals(onServer(chat)));
    assertEquals("then it goes", "waits for the snapshot", onServer(chat));
  }

  @Test
  public void textTypedInAKeptChatIsKeptAsWell () throws Exception {
    long chat = unsent("before");
    refresh(without(chat));
    type(chat, "changed while missing");
    refresh(l -> Collections.emptyList());
    assertKept("the newer text", chat, "changed while missing");
  }

  @Test
  public void aMessageThatCouldNotBeSentKeepsItsChat () throws Exception {
    long chat = signIn();
    FakeBackend.setSendFailure("net");
    TdApi.FormattedText t = new TdApi.FormattedText("waiting message", new TdApi.TextEntity[0]);
    assertTrue(call(new TdApi.SendMessage(chat, null, null, null, null, new TdApi.InputMessageText(t, null, true))) instanceof TdApi.Message);
    refresh(without(chat));
    assertNotNull("its chat can still be opened", shown(chat));
    assertEquals(1, new Outbox(dir).load().size());
  }

  // The deleted event, refusals, failed saves

  @Test
  public void aDeletedChatEventKeepsItsUnsentWork () throws Exception {
    long chat = unsent("deleted elsewhere");
    events.onChatDeleted(chat);
    call(new TdApi.GetOption("version"));
    assertKept("after the event", chat, "deleted elsewhere");
    events.onChatDeleted(chat);
    refresh(l -> l); // an older list, asked for before the chat was deleted
    assertKept("an older list after it", chat, "deleted elsewhere");
    refresh(without(chat));
    assertKept("the list without it", chat, "deleted elsewhere");
    restart();
    assertKept("after a restart", chat, "deleted elsewhere");
  }

  @Test
  public void aDeletedEmptyChatKeepsItsDraft () throws Exception {
    signIn();
    TdApi.Chat made = (TdApi.Chat) call(new SusFunctions.CreateChat("Invented empty chat"));
    list = without(made.id);
    FakeBackend.draftsUnreachable = true;
    type(made.id, "never sent");
    events.onChatDeleted(made.id);
    call(new TdApi.GetOption("version"));
    assertEquals("never sent", draftOnDisk(made.id));
    assertEquals("never sent", shown(made.id));
    type(made.id, "");
    refresh(without(made.id));
    assertNull("gone once nothing is unsent", shown(made.id));
  }

  @Test
  public void aChatTheServerNoLongerHasLeavesTheDraftWaiting () throws Exception {
    long chat = signIn();
    FakeBackend.live().deleteChatOnServer(chat);
    type(chat, "the server says 404");
    Thread.sleep(500);
    assertEquals("the server says 404", draftOnDisk(chat));
    assertTrue("not taken for synced", waitingOnDisk(chat));
  }

  @Test
  public void aListAfterAFailedSaveKeepsTheLastSavedDraft () throws Exception {
    long chat = signIn();
    FakeBackend.draftsUnreachable = true;
    type(chat, "saved");
    assertTrue("the next save cannot be written", new File(dir, Drafts.FILE_NAME + ".tmp").mkdir());
    type(chat, "not saved");
    refresh(without(chat));
    assertEquals("the file as it was", "saved", draftOnDisk(chat));
    assertEquals("the newer text on screen", "not saved", shown(chat));
  }

  // What goes as before

  @Test
  public void aMissingChatWithNothingUnsentGoes () throws Exception {
    long chat = signIn();
    refresh(without(chat));
    assertNull(shown(chat));
  }

  @Test
  public void aDeletedChatWithNothingUnsentGoes () throws Exception {
    long chat = signIn();
    events.onChatDeleted(chat);
    call(new TdApi.GetOption("version"));
    assertNull(shown(chat));
  }

  @Test
  public void aKeptChatGoesOnceItsUnsentWorkIsCleared () throws Exception {
    long chat = unsent("cleared later");
    refresh(without(chat));
    type(chat, "");
    TextComments.current().removeChat(chat);
    call(new SusFunctions.CommentsChanged(chat));
    refresh(without(chat));
    assertNull(shown(chat));
    assertEquals("", draftOnDisk(chat));
  }

  @Test
  public void deletingTheChatHereDeletesItsUnsentWork () throws Exception {
    long chat = unsent("deleted on purpose");
    assertTrue(call(new TdApi.DeleteChatHistory(chat, true, false)) instanceof TdApi.Ok);
    assertNull(shown(chat));
    assertEquals("", draftOnDisk(chat));
    assertEquals(0, commentsOnDisk(chat));
    assertFalse(waitingOnDisk(chat));
  }

  /** A chat's draft as another device's event words it, [ms] after now. */
  private static org.json.JSONObject draftEvent (long chat, String text, long later) throws Exception {
    return new org.json.JSONObject().put("chatId", chat).put("text", text).put("updatedAt", System.currentTimeMillis() + later);
  }

  @Test
  public void aLateDraftDoesNotBringBackAChatDeletedHere () throws Exception {
    long chat = unsent("deleted, then echoed");
    deleteRefused = 404; // gone there already, the demo keeps it: so it can come back below
    assertTrue(call(new TdApi.DeleteChatHistory(chat, true, false)) instanceof TdApi.Ok);
    events.onDraft(draftEvent(chat, "deleted, then echoed", 1000)); // the echo of an upload still on its way
    events.onDrafts(new org.json.JSONArray().put(draftEvent(chat, "deleted, then echoed", 2000)));
    call(new TdApi.GetOption("version"));
    refresh(without(chat));
    restart();
    assertNull(shown(chat));
    assertEquals("", draftOnDisk(chat));
    assertEquals(0, commentsOnDisk(chat));
    assertFalse(waitingOnDisk(chat));
    refresh(l -> l); // it really comes back
    events.onDraft(draftEvent(chat, "typed elsewhere later", 3000));
    call(new TdApi.GetOption("version"));
    assertEquals("a chat that is back takes drafts again", "typed elsewhere later", shown(chat));
  }

  @Test
  public void aKeptChatCanStillBeDeletedHere () throws Exception {
    long chat = unsent("kept, then deleted");
    refresh(without(chat));
    deleteRefused = 500;
    assertTrue("any other refusal deletes nothing", call(new TdApi.DeleteChatHistory(chat, true, false)) instanceof TdApi.Error);
    assertKept("after it", chat, "kept, then deleted");
    deleteRefused = 404; // the server has no such chat any more
    assertTrue(call(new TdApi.DeleteChatHistory(chat, true, false)) instanceof TdApi.Ok);
    assertNull(shown(chat));
    assertEquals("", draftOnDisk(chat));
    assertEquals(0, commentsOnDisk(chat));
    assertFalse(waitingOnDisk(chat));
  }

  // An open chat

  @Test
  public void textStillInTheComposerOfAnOpenChatIsKept () throws Exception {
    long chat = signIn();
    call(new TdApi.OpenChat(chat));
    FakeBackend.draftsUnreachable = true;
    events.onChatDeleted(chat);
    refresh(without(chat));
    type(chat, "saved on leaving"); // as the composer does when the chat is left
    call(new TdApi.CloseChat(chat));
    refresh(without(chat));
    assertEquals("saved on leaving", draftOnDisk(chat));
    assertEquals("saved on leaving", shown(chat));
  }

  @Test
  public void anOpenChatWithNothingUnsentGoesOnceItIsLeft () throws Exception {
    long chat = signIn();
    call(new TdApi.OpenChat(chat));
    events.onChatDeleted(chat);
    call(new TdApi.GetOption("version"));
    assertEquals("", shown(chat));
    call(new TdApi.CloseChat(chat));
    refresh(without(chat));
    assertNull(shown(chat));
  }
}
