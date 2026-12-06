package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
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
 * A chat's draft changed on this phone (not sent to the server yet) and on another device: both copies are kept until
 * he picks one (std drafts2 design, revision 2). Content decides, never clocks. Through the real engine and the demo
 * server's gateway-like drafts; every draft invented.
 */
public class DraftsConflictTest {
  private BlockingQueue<TdApi.Object> updates;
  private List<TdApi.Object> seen;
  private Client client;
  private File dir;

  @Before
  public void setUp () throws Exception {
    FakeBackend.setSendFailure("off");
    SusEngine.setBackendFactory((serverUrl, token) -> FakeBackend.DEMO_URL.equalsIgnoreCase(serverUrl.trim())
      ? (token != null ? FakeBackend.resumed() : new FakeBackend()) : new GatewayBackend(serverUrl, token));
    dir = Files.createTempDirectory("sus-drafts-conflict").toFile();
  }

  @After
  public void tearDown () {
    FakeBackend.draftsUnreachable = false;
    FakeBackend.dropDraftEvents = false;
    FakeBackend.loseDraftAnswers = false;
    FakeBackend.draftClockBehindMs = 0;
    FakeBackend.holdDraftEvents = false;
    FakeBackend.holdDraftSnapshot = false;
    FakeBackend.setSendFailure("off");
    if (client != null) client.send(new TdApi.Close(), r -> { });
  }

  // Engine plumbing (as DraftsSyncTest)

  private Client start () throws InterruptedException {
    updates = new ArrayBlockingQueue<>(20_000);
    seen = new ArrayList<>();
    BlockingQueue<TdApi.Object> q = updates;
    Client c = Client.create(q::add, Throwable::printStackTrace, Throwable::printStackTrace);
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateWaitTdlibParameters);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    assertTrue(call(c, p) instanceof TdApi.Ok);
    return c;
  }

  private long signIn () throws Exception {
    client = start();
    return signInAgain();
  }

  private long signInAgain () throws Exception {
    FakeBackend before = FakeBackend.live();
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateReady);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 50));
    long id = await(TdApi.UpdateNewChat.class, u -> u.chat.title.equals("Code review")).chat.id;
    untilConnected(before);
    return id;
  }

  private void untilConnected (FakeBackend before) throws InterruptedException {
    until(() -> FakeBackend.live() != null && FakeBackend.live() != before && FakeBackend.live().draftSnapshots.get() > 0);
    assertTrue("connected", FakeBackend.live() != before && FakeBackend.live().draftSnapshots.get() > 0);
    call(client, new TdApi.GetOption("version"));
  }

  private void restart () throws Exception {
    FakeBackend before = FakeBackend.live();
    call(client, new TdApi.Close());
    client = start();
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateReady);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 50));
    untilConnected(before);
  }

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), r);
    return r;
  }

  private TdApi.Object call (TdApi.Function<?> f) throws InterruptedException {
    return call(client, f);
  }

  @SuppressWarnings("unchecked")
  private <T extends TdApi.Object> T poll (Class<T> type, Predicate<T> match, long ms) throws InterruptedException {
    for (TdApi.Object o : seen) if (type.isInstance(o) && match.test((T) o)) return (T) o;
    long deadline = System.currentTimeMillis() + ms;
    while (System.currentTimeMillis() < deadline) {
      TdApi.Object o = updates.poll(20, TimeUnit.MILLISECONDS);
      if (o == null) continue;
      seen.add(o);
      if (type.isInstance(o) && match.test((T) o)) return (T) o;
    }
    return null;
  }

  private <T extends TdApi.Object> T await (Class<T> type, Predicate<T> match) throws InterruptedException {
    T found = poll(type, match, 10_000);
    if (found == null) fail("timed out waiting for " + type.getSimpleName());
    return found;
  }

  private static void until (BooleanSupplier ok) throws InterruptedException {
    for (int i = 0; i < 1000 && !ok.getAsBoolean(); i++) Thread.sleep(10);
  }

  private static TdApi.DraftMessage typed (String text) {
    return new TdApi.DraftMessage(null, (int) (System.currentTimeMillis() / 1000), new TdApi.DraftMessageContentText(new TdApi.FormattedText(text, new TdApi.TextEntity[0]), null), 0, null);
  }

  private void type (long chat, String text) throws InterruptedException {
    assertTrue(call(new TdApi.SetChatDraftMessage(chat, null, text.isEmpty() ? null : typed(text))) instanceof TdApi.Ok);
  }

  private void comment (long chat, String text) throws InterruptedException {
    TextComments.current().add(chat, TdFactory.toTdMessageId(2), 0, 4, "Sure", text, 1_700_000_000, true);
    call(new SusFunctions.CommentsChanged(chat));
  }

  private String here (long chat) throws InterruptedException {
    TdApi.Chat c = (TdApi.Chat) call(new TdApi.GetChat(chat));
    return c.draftMessage != null ? Drafts.text(c.draftMessage) : "";
  }

  private static String server (long chat) {
    JSONObject d = FakeBackend.live().serverDraft(chat);
    return d == null ? null : d.optBoolean("empty") ? "" : d.optString("text");
  }

  private static String other (long chat) {
    DraftConflicts.Other o = DraftConflicts.current().get(chat);
    return o == null ? null : o.draft().optString("text");
  }

  private static JSONObject mac (String text) throws Exception {
    return new JSONObject().put("text", text);
  }

  private void untilAcknowledged (long chat) throws InterruptedException {
    until(() -> {
      DraftSync s = new DraftSync(dir);
      s.load(new Drafts(dir), new TextComments(dir));
      return s.get(chat) != null && !s.dirty(chat);
    });
  }

  /** "Shopping" reads "milk" on both, acknowledged. */
  private long shared () throws Exception {
    long chat = signIn();
    type(chat, "milk");
    until(() -> "milk".equals(server(chat)));
    untilAcknowledged(chat);
    return chat;
  }

  /** The phone, offline, changes it to [phone]; the Mac to [macText]; the phone reconnects. */
  private long bothChanged (String phone, String macText, boolean phoneFirst) throws Exception {
    long chat = shared();
    FakeBackend.draftsUnreachable = true;
    FakeBackend.dropDraftEvents = true;
    if (phoneFirst) type(chat, phone);
    Thread.sleep(20);
    FakeBackend.live().otherDeviceDraft(chat, mac(macText), 0);
    Thread.sleep(20);
    if (!phoneFirst) type(chat, phone);
    Thread.sleep(100);
    FakeBackend.draftsUnreachable = false;
    FakeBackend.dropDraftEvents = false;
    FakeBackend.live().reconnect();
    until(() -> DraftConflicts.current().has(chat));
    return chat;
  }

  private void assertBothKept (long chat, String phone, String macText) throws Exception {
    assertTrue("two versions", DraftConflicts.current().has(chat));
    assertEquals("this phone's stays here", phone, here(chat));
    assertEquals("the other one is kept", macText, other(chat));
    assertEquals("MacBook", DraftConflicts.current().get(chat).device);
    int writes = FakeBackend.draftWrites.get();
    Thread.sleep(300);
    assertEquals("nothing goes up until he picks", writes, FakeBackend.draftWrites.get());
    assertEquals("the server keeps the other one", macText, server(chat));
  }

  private TdApi.Object pick (long chat, int choice) throws InterruptedException {
    return call(new SusFunctions.ResolveDraftConflict(chat, choice, DraftConflicts.current().get(chat).signature()));
  }

  // The scenario, both orders

  @Test
  public void phoneEarlierThanTheMacKeepsBoth () throws Exception {
    long chat = bothChanged("milk, eggs", "milk, bread", true);
    assertBothKept(chat, "milk, eggs", "milk, bread");
  }

  @Test
  public void phoneLaterThanTheMacKeepsBoth () throws Exception {
    long chat = bothChanged("milk, eggs", "milk, bread", false);
    assertBothKept(chat, "milk, eggs", "milk, bread");
  }

  @Test
  public void theChatListSaysTwoVersionsAndTheRecordSurvivesARestart () throws Exception {
    long chat = bothChanged("milk, eggs", "milk, bread", true);
    assertTrue(new File(dir, DraftConflicts.FILE_NAME).isFile());
    restart();
    assertBothKept(chat, "milk, eggs", "milk, bread");
  }

  // Not conflicts

  @Test
  public void theSameWordsOnBothAreOneDraft () throws Exception {
    long chat = shared();
    FakeBackend.draftsUnreachable = true;
    FakeBackend.dropDraftEvents = true;
    type(chat, "milk, eggs");
    FakeBackend.live().otherDeviceDraft(chat, mac("milk, eggs"), 0);
    FakeBackend.draftsUnreachable = false;
    FakeBackend.dropDraftEvents = false;
    FakeBackend.live().reconnect();
    Thread.sleep(500);
    assertFalse(DraftConflicts.current().has(chat));
    untilAcknowledged(chat);
  }

  @Test
  public void anUnchangedServerDraftTakesOursWhateverItsTime () throws Exception {
    long chat = shared();
    FakeBackend.draftsUnreachable = true;
    type(chat, "milk, eggs");
    Thread.sleep(100);
    FakeBackend.live().otherDeviceDraft(chat, mac("milk"), 0); // the same words saved again there, later than ours
    FakeBackend.draftsUnreachable = false;
    FakeBackend.live().reconnect();
    until(() -> "milk, eggs".equals(server(chat)));
    assertEquals("ours goes up", "milk, eggs", server(chat));
    assertFalse(DraftConflicts.current().has(chat));
  }

  @Test
  public void aClearElsewhereGivesWayToTheTextHere () throws Exception {
    long chat = shared();
    FakeBackend.draftsUnreachable = true;
    FakeBackend.dropDraftEvents = true;
    type(chat, "milk, eggs");
    FakeBackend.live().otherDeviceClearsDraft(chat, 0);
    FakeBackend.draftsUnreachable = false;
    FakeBackend.dropDraftEvents = false;
    FakeBackend.live().reconnect();
    until(() -> "milk, eggs".equals(server(chat)));
    assertEquals("milk, eggs", server(chat));
    assertFalse(DraftConflicts.current().has(chat));
  }

  @Test
  public void aClearHereGivesWayToTextElsewhere () throws Exception {
    long chat = shared();
    FakeBackend.draftsUnreachable = true;
    FakeBackend.dropDraftEvents = true;
    type(chat, "");
    FakeBackend.live().otherDeviceDraft(chat, mac("milk, bread"), 0);
    FakeBackend.draftsUnreachable = false;
    FakeBackend.dropDraftEvents = false;
    FakeBackend.live().reconnect();
    until(() -> {
      try { return "milk, bread".equals(here(chat)); } catch (InterruptedException e) { return false; }
    });
    assertEquals("theirs is taken", "milk, bread", here(chat));
    assertFalse(DraftConflicts.current().has(chat));
  }

  @Test
  public void withNoFingerprintTheNewerWinsOnceAsBefore () throws Exception {
    long chat = shared();
    FakeBackend.draftsUnreachable = true;
    FakeBackend.dropDraftEvents = true;
    type(chat, "milk, eggs");
    Thread.sleep(20);
    FakeBackend.live().otherDeviceDraft(chat, mac("milk, bread"), 0);
    // A sync file from before fingerprints: no `sig`, no `known`.
    call(new TdApi.Close());
    File f = new File(dir, DraftSync.FILE_NAME);
    JSONObject root = new JSONObject(new String(Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8));
    JSONArray cs = root.getJSONArray("chats");
    for (int i = 0; i < cs.length(); i++) cs.getJSONObject(i).remove("sig");
    root.remove("known");
    Files.write(f.toPath(), root.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    FakeBackend.draftsUnreachable = false;
    FakeBackend.dropDraftEvents = false;
    FakeBackend before = FakeBackend.live();
    client = start();
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateReady);
    call(new TdApi.LoadChats(new TdApi.ChatListMain(), 50));
    untilConnected(before);
    until(() -> {
      try { return "milk, bread".equals(here(chat)); } catch (InterruptedException e) { return false; }
    });
    assertEquals("the newer one, as before", "milk, bread", here(chat));
    assertFalse(DraftConflicts.current().has(chat));
  }

  // Typing while another device's draft arrives (the composer's start)

  @Test
  public void aComposerStillOnTheOldTextKeepsBothWithItsComments () throws Exception {
    long chat = shared();
    comment(chat, "which shop?");
    untilAcknowledged(chat);
    TdApi.DraftMessage start = ((TdApi.Chat) call(new TdApi.GetChat(chat))).draftMessage;
    FakeBackend.live().otherDeviceDraft(chat, mac("milk, bread"), 0);
    until(() -> {
      try { return "milk, bread".equals(here(chat)); } catch (InterruptedException e) { return false; }
    });
    assertEquals("the Mac's draft has no comment", 0, TextComments.current().count(chat));
    // The composer was being typed in: its save says what its text started from.
    call(new SusFunctions.SaveDraft(chat, null, typed("milk, eggs"), start));
    assertBothKept(chat, "milk, eggs", "milk, bread");
    assertEquals("the phone's copy has its comment back", 1, TextComments.current().count(chat));
    assertEquals("which shop?", TextComments.current().list(chat).get(0).text);
  }

  @Test
  public void aComposerThatHadTheNewDraftJustSaves () throws Exception {
    long chat = shared();
    FakeBackend.live().otherDeviceDraft(chat, mac("milk, bread"), 0);
    until(() -> {
      try { return "milk, bread".equals(here(chat)); } catch (InterruptedException e) { return false; }
    });
    TdApi.DraftMessage start = ((TdApi.Chat) call(new TdApi.GetChat(chat))).draftMessage;
    call(new SusFunctions.SaveDraft(chat, null, typed("milk, bread, tea"), start));
    until(() -> "milk, bread, tea".equals(server(chat)));
    assertFalse(DraftConflicts.current().has(chat));
    // Its start moves on with each save: the next one is no conflict either.
    call(new SusFunctions.SaveDraft(chat, null, typed("milk, bread, tea, rice"), typed("milk, bread, tea")));
    until(() -> "milk, bread, tea, rice".equals(server(chat)));
    assertFalse(DraftConflicts.current().has(chat));
  }

  // The picks

  @Test
  public void useThisPhonesSendsItOverTheOther () throws Exception {
    long chat = bothChanged("milk, eggs", "milk, bread", true);
    assertTrue(pick(chat, DraftVersions.USE_PHONE) instanceof TdApi.Ok);
    until(() -> "milk, eggs".equals(server(chat)));
    assertEquals("milk, eggs", server(chat));
    assertFalse(DraftConflicts.current().has(chat));
    DraftConflicts onDisk = new DraftConflicts(dir);
    onDisk.load();
    assertFalse("gone from the file too", onDisk.has(chat));
  }

  @Test
  public void useTheOthersPutsItHere () throws Exception {
    long chat = bothChanged("milk, eggs", "milk, bread", true);
    assertTrue(pick(chat, DraftVersions.USE_OTHER) instanceof TdApi.Ok);
    assertEquals("milk, bread", here(chat));
    untilAcknowledged(chat);
    assertEquals("milk, bread", server(chat));
    assertFalse(DraftConflicts.current().has(chat));
  }

  @Test
  public void putBothJoinsTextsAndKeepsBothComments () throws Exception {
    long chat = shared();
    FakeBackend.draftsUnreachable = true;
    FakeBackend.dropDraftEvents = true;
    type(chat, "milk, eggs");
    TextComments.current().add(chat, TdFactory.toTdMessageId(2), 0, 4, "Sure", "this one", 1_700_000_000, true);
    String id = TextComments.current().list(chat).get(0).id;
    call(new SusFunctions.CommentsChanged(chat));
    FakeBackend.live().otherDeviceDraft(chat, mac("milk, bread").put("comments", new JSONArray()
      .put(new JSONObject().put("id", id).put("messageId", 2).put("quote", "Sure").put("text", "that one"))), 0);
    FakeBackend.draftsUnreachable = false;
    FakeBackend.dropDraftEvents = false;
    FakeBackend.live().reconnect();
    until(() -> DraftConflicts.current().has(chat));
    assertTrue(pick(chat, DraftVersions.USE_BOTH) instanceof TdApi.Ok);
    assertEquals("his text, a blank line, the other's", "milk, eggs\n\nmilk, bread", here(chat));
    List<TextComments.Comment> cs = TextComments.current().list(chat);
    assertEquals("both comments, though they shared an id", 2, cs.size());
    assertFalse(cs.get(0).id.equals(cs.get(1).id));
    until(() -> "milk, eggs\n\nmilk, bread".equals(server(chat)));
    assertEquals(2, FakeBackend.live().serverDraft(chat).getJSONArray("comments").length());
  }

  @Test
  public void aPickOnACopyThatChangedMeanwhileKeepsTheNewerOne () throws Exception {
    long chat = bothChanged("milk, eggs", "milk, bread", true);
    String shown = DraftConflicts.current().get(chat).signature();
    FakeBackend.live().otherDeviceDraft(chat, mac("milk, bread, butter"), 0);
    until(() -> "milk, bread, butter".equals(other(chat)));
    TdApi.Object r = call(new SusFunctions.ResolveDraftConflict(chat, DraftVersions.USE_PHONE, shown));
    assertTrue("refused", r instanceof TdApi.Error);
    assertBothKept(chat, "milk, eggs", "milk, bread, butter");
  }

  @Test
  public void anOfflinePickWaitsAndIsWeighedOnTheNextSnapshot () throws Exception {
    long chat = bothChanged("milk, eggs", "milk, bread", true);
    FakeBackend.draftsUnreachable = true;
    assertTrue(pick(chat, DraftVersions.USE_PHONE) instanceof TdApi.Ok);
    Thread.sleep(300);
    assertEquals("not up yet", "milk, bread", server(chat));
    FakeBackend.draftsUnreachable = false;
    FakeBackend.live().reconnect();
    until(() -> "milk, eggs".equals(server(chat)));
    assertEquals("milk, eggs", server(chat));
    assertFalse("the server had not changed: no new conflict", DraftConflicts.current().has(chat));
  }

  // Sending while two versions are kept

  @Test
  public void sendingLeavesTheOtherCopyOnTheServerAndBehindTheBar () throws Exception {
    long chat = bothChanged("milk, eggs", "milk, bread", true);
    call(new TdApi.GetChatHistory(chat, 0, 0, 50, false));
    TdApi.InputMessageText content = new TdApi.InputMessageText(new TdApi.FormattedText("milk, eggs", new TdApi.TextEntity[0]), null, true);
    assertTrue(call(new TdApi.SendMessage(chat, null, null, null, null, content)) instanceof TdApi.Message);
    await(TdApi.UpdateMessageSendSucceeded.class, x -> x.message.chatId == chat);
    type(chat, ""); // the composer's save of its emptied field
    call(new SusFunctions.CommentsChanged(chat));
    FakeBackend.live().reconnect();
    Thread.sleep(500);
    assertEquals("the other copy is still on the server", "milk, bread", server(chat));
    assertEquals("the field stays empty", "", here(chat));
    assertTrue("behind the bar", DraftConflicts.current().has(chat));
    // Discarding it then clears the server's draft.
    assertTrue(pick(chat, DraftVersions.USE_PHONE) instanceof TdApi.Ok);
    until(() -> "".equals(server(chat)));
    assertEquals("", server(chat));
  }

  @Test
  public void aSendQueuedOfflineCarriesItsDraftTimeAcrossARestart () throws Exception {
    long chat = bothChanged("milk, eggs", "milk, bread", true);
    call(new TdApi.GetChatHistory(chat, 0, 0, 50, false));
    FakeBackend.setSendFailure("net");
    TdApi.InputMessageText content = new TdApi.InputMessageText(new TdApi.FormattedText("milk, eggs", new TdApi.TextEntity[0]), null, true);
    assertTrue(call(new TdApi.SendMessage(chat, null, null, null, null, content)) instanceof TdApi.Message);
    Thread.sleep(1100);
    restart();
    FakeBackend.setSendFailure("off");
    FakeBackend.live().reconnect();
    await(TdApi.UpdateMessageSendSucceeded.class, x -> x.message.chatId == chat);
    Thread.sleep(300);
    assertEquals("the retry clears only as of before the other copy", "milk, bread", server(chat));
  }

  @Test
  public void aResendOfAMessageTheServerHoldsAsFailedLeavesTheOtherCopy () throws Exception {
    long chat = bothChanged("milk, eggs", "milk, bread", true);
    call(new TdApi.GetChatHistory(chat, 0, 0, 50, false));
    Thread.sleep(1100); // the failed message is stamped after the other copy, in seconds
    assertTrue(FakeBackend.demoDelivery("Code review"));
    TdApi.UpdateNewMessage failed = await(TdApi.UpdateNewMessage.class, x -> x.message.chatId == chat
      && x.message.content instanceof TdApi.MessageText && ((TdApi.MessageText) x.message.content).text.text.startsWith("Can you rerun"));
    call(new TdApi.ResendMessages(chat, new long[] {failed.message.id}, null, 0));
    Thread.sleep(500);
    assertEquals("the resend clears only as of before the other copy", "milk, bread", server(chat));
  }

  // Third edits

  @Test
  public void typingMoreHereKeepsTheBarAndSendsNothing () throws Exception {
    long chat = bothChanged("milk, eggs", "milk, bread", true);
    type(chat, "milk, eggs, flour");
    assertBothKept(chat, "milk, eggs, flour", "milk, bread");
  }

  @Test
  public void aNewerChangeThereReplacesTheKeptCopy () throws Exception {
    long chat = bothChanged("milk, eggs", "milk, bread", true);
    FakeBackend.live().otherDeviceDraft(chat, mac("milk, bread, jam"), 0);
    until(() -> "milk, bread, jam".equals(other(chat)));
    assertBothKept(chat, "milk, eggs", "milk, bread, jam");
  }

  @Test
  public void aClearThereEndsItAndThePhonesCopyGoesUp () throws Exception {
    long chat = bothChanged("milk, eggs", "milk, bread", true);
    FakeBackend.live().otherDeviceClearsDraft(chat, 0);
    until(() -> !DraftConflicts.current().has(chat));
    until(() -> "milk, eggs".equals(server(chat)));
    assertEquals("milk, eggs", server(chat));
    assertEquals("milk, eggs", here(chat));
  }

  // The server refuses our save (another device's draft there is stamped later, its event lost): that draft is weighed
  // against ours before anything counts as synced.
  @Test
  public void aRefusedSaveOfOtherWordsKeepsBoth () throws Exception {
    long chat = shared();
    FakeBackend.dropDraftEvents = true;
    FakeBackend.live().otherDeviceDraft(chat, mac("milk, bread"), System.currentTimeMillis() + 2_000); // its clock ahead
    FakeBackend.dropDraftEvents = false;
    type(chat, "milk, eggs");
    until(() -> DraftConflicts.current().has(chat));
    assertBothKept(chat, "milk, eggs", "milk, bread");
  }

  // Our PUT went over another device's draft stored just before it: its event comes late.

  @Test
  public void aLateEventOfADraftOurSaveReplacedKeepsBoth () throws Exception {
    long chat = shared();
    FakeBackend.holdDraftEvents = true;
    FakeBackend.live().otherDeviceDraft(chat, mac("milk, bread"), 0);
    Thread.sleep(20);
    type(chat, "milk, eggs");
    until(() -> "milk, eggs".equals(server(chat)));
    untilAcknowledged(chat);
    FakeBackend.live().releaseDraftEvents();
    until(() -> DraftConflicts.current().has(chat));
    assertEquals("milk, eggs", here(chat));
    assertEquals("milk, bread", other(chat));
  }

  // Sign-out, 401, delete

  @Test
  public void signingOutDropsTheRecord () throws Exception {
    long chat = bothChanged("milk, eggs", "milk, bread", true);
    seen.clear();
    call(new TdApi.LogOut());
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateClosed);
    assertFalse(new File(dir, DraftConflicts.FILE_NAME).exists());
    assertFalse(DraftConflicts.current().has(chat));
  }

  @Test
  public void aServerEndedSignInHoldsTheRecordForTheSameAccount () throws Exception {
    long chat = bothChanged("milk, eggs", "milk, bread", true);
    seen.clear();
    FakeBackend.live().expireSignIn();
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateClosed);
    until(() -> !new File(dir, DraftConflicts.FILE_NAME).exists());
    assertFalse("not in the session folder meanwhile", new File(dir, DraftConflicts.FILE_NAME).exists());
    assertFalse(DraftConflicts.current().has(chat));
    client = start(); // the app's next sign-in screen
    signInAgain();
    until(() -> DraftConflicts.current().has(chat));
    // (The demo's sign-in starts a new demo server; what the real one holds is not this test's point.)
    assertEquals("the bar is back", "milk, bread", other(chat));
    assertEquals("milk, eggs", here(chat));
  }

  @Test
  public void anotherAccountNeverSeesIt () throws Exception {
    File held = new File(dir, HeldWork.DIR);
    long chat = bothChanged("milk, eggs", "milk, bread", true);
    seen.clear();
    FakeBackend.live().expireSignIn();
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateClosed);
    assertTrue("held aside", held.isDirectory());
    assertNull("not under another account", HeldWork.key("https://other.example", "someone-else") == null ? null : restoredFor("https://other.example", "someone-else"));
  }

  private String restoredFor (String server, String account) {
    return HeldWork.restore(dir, HeldWork.key(server, account)) > 0 ? "restored" : null;
  }

  @Test
  public void deletingTheChatHereDropsTheRecord () throws Exception {
    long chat = bothChanged("milk, eggs", "milk, bread", true);
    assertTrue(call(new TdApi.DeleteChatHistory(chat, true, false)) instanceof TdApi.Ok);
    assertFalse(DraftConflicts.current().has(chat));
  }

  // The words

  @Test
  public void theScreensSayItPlainly () throws Exception {
    When.Style s = new When.Style(java.time.ZoneOffset.UTC, java.util.Locale.ENGLISH, true, "d MMM", "d MMM y");
    long now = java.time.Instant.parse("2026-12-05T12:12:00Z").getEpochSecond();
    DraftConflicts.Other o = new DraftConflicts.Other(7, new JSONObject().put("text", "milk, bread").put("device", "Laptop")
      .put("updatedAt", java.time.Instant.parse("2026-12-05T12:10:00Z").toEpochMilli())
      .put("attachments", new JSONArray().put(new JSONObject().put("name", "list.png")).put(new JSONObject().put("name", "map.png"))));
    assertEquals("Also changed on Laptop at 12:10", DraftVersions.barLine(o, false, now, s));
    assertEquals("Laptop's draft is still there", DraftVersions.barLine(o, true, now, s));
    // One copy, one time: the bar and the sheet say the same, today and another day.
    for (DraftConflicts.Other x : new DraftConflicts.Other[] {o}) {
      String t = DraftVersions.otherTime(x, now, s);
      assertTrue(DraftVersions.barLine(x, false, now, s).endsWith(" " + t));
      assertTrue(DraftVersions.otherLabel(x, now, s).endsWith(" · " + t));
    }
    DraftConflicts.Other earlier = new DraftConflicts.Other(7, new JSONObject().put("text", "milk").put("device", "Laptop")
      .put("updatedAt", java.time.Instant.parse("2026-11-28T18:26:00Z").toEpochMilli()));
    assertEquals("Also changed on Laptop, 28 Nov, 18:26", DraftVersions.barLine(earlier, false, now, s));
    assertEquals("the sheet says the bar's time", "Laptop · 28 Nov, 18:26", DraftVersions.otherLabel(earlier, now, s));
    assertEquals("Laptop · 12:10", DraftVersions.otherLabel(o, now, s));
    assertEquals("today: the time, as the bar says it", "Laptop · 12:10", DraftVersions.label("Laptop", o.updatedAt, now, s));
    assertEquals("Laptop · 28 Nov, 18:26", DraftVersions.label("Laptop", earlier.updatedAt, now, s));
    assertEquals(List.of("2 files on Laptop"), DraftVersions.otherCopy(o).details("Laptop"));
    assertEquals("Use Laptop's", DraftVersions.choices(o, false).get(1)[1]);
    assertEquals("Put both in the message field", DraftVersions.choices(o, false).get(2)[1]);
    assertEquals("Put Laptop's in the message field", DraftVersions.choices(o, true).get(0)[1]);
    assertEquals("another device", DraftVersions.device(new DraftConflicts.Other(7, new JSONObject().put("text", "x"))));
  }
}
