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
 * The unsent state of a chat (draft text with its @-mentions, the reply, pending comments) is the gateway's, the same
 * on every device at once, also after changes made offline (owner, 2026-11-18: "make unsent message also shared
 * between devices"). Through the real engine and the demo server's gateway-like drafts.
 */
public class DraftsSyncTest {
  private BlockingQueue<TdApi.Object> updates;
  private List<TdApi.Object> seen;
  private Client client;
  private File dir;

  @Before
  public void setUp () throws Exception {
    FakeBackend.setSendFailure("off");
    // As the app's own factory: a restarted engine with a session finds the demo server as it was left (other test
    // classes leave one that starts a fresh server every time).
    SusEngine.setBackendFactory((serverUrl, token) -> FakeBackend.DEMO_URL.equalsIgnoreCase(serverUrl.trim())
      ? (token != null ? FakeBackend.resumed() : new FakeBackend()) : new GatewayBackend(serverUrl, token));
    dir = Files.createTempDirectory("sus-drafts-sync").toFile();
  }

  @After
  public void tearDown () {
    FakeBackend.draftsUnreachable = false;
    FakeBackend.dropDraftEvents = false;
    FakeBackend.loseDraftAnswers = false;
    FakeBackend.draftClockBehindMs = 0;
    FakeBackend.holdDraftEvents = false;
    FakeBackend.holdDraftSnapshot = false;
    if (client != null) client.send(new TdApi.Close(), r -> { });
  }

  // Engine plumbing (as DraftsTest / PinsSyncTest)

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

  private long signIn (String title) throws Exception {
    client = start();
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateReady);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 50));
    long id = await(TdApi.UpdateNewChat.class, u -> u.chat.title.equals(title)).chat.id;
    untilConnected(null);
    return id;
  }

  /**
   * Until the demo server (a new one, not [before]) has handed this phone its connect snapshot of drafts and the
   * engine has taken it in: a snapshot still on its way would otherwise carry a test's later "other device" change
   * past FakeBackend.dropDraftEvents (seen on CI as "not heard yet ... but was null").
   */
  private void untilConnected (FakeBackend before) throws InterruptedException {
    until(() -> FakeBackend.live() != null && FakeBackend.live() != before && FakeBackend.live().draftSnapshots.get() > 0);
    assertTrue("connected", FakeBackend.live() != before && FakeBackend.live().draftSnapshots.get() > 0);
    call(client, new TdApi.GetOption("version")); // the engine has run what the snapshot posted before this
  }

  private long chatNamed (String title) throws Exception {
    return await(TdApi.UpdateNewChat.class, u -> u.chat.title.equals(title)).chat.id;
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

  private void forgetSeen () throws InterruptedException {
    poll(TdApi.Ok.class, u -> false, 50);
    seen.clear();
  }

  private static void until (BooleanSupplier ok) throws InterruptedException {
    for (int i = 0; i < 1000 && !ok.getAsBoolean(); i++) Thread.sleep(10); // up to 10 s: the whole suite runs slower
  }

  private static String text (TdApi.DraftMessage d) {
    return Drafts.text(d);
  }

  private String draftHere (long chatId) throws InterruptedException {
    TdApi.Chat c = (TdApi.Chat) call(client, new TdApi.GetChat(chatId));
    return c.draftMessage != null ? text(c.draftMessage) : null;
  }

  private static String serverText (long chatId) {
    JSONObject d = FakeBackend.live().serverDraft(chatId);
    return d == null ? null : d.optBoolean("empty") ? "" : d.optString("text");
  }

  /** "ask @Owen about it" with a composer mention token over "@Owen", replying to [replyTd]. */
  private static TdApi.DraftMessage composed (String text, long replyTd) {
    List<TdApi.TextEntity> es = new ArrayList<>();
    int at = text.indexOf("@Owen");
    if (at >= 0) es.add(new TdApi.TextEntity(at, 5, new TdApi.TextEntityTypeTextUrl(Mentions.composerUrl("person:p_1", -1))));
    TdApi.FormattedText ft = new TdApi.FormattedText(text, es.toArray(new TdApi.TextEntity[0]));
    return new TdApi.DraftMessage(replyTd != 0 ? new TdApi.InputMessageReplyToMessage(replyTd, new TdApi.InputTextQuote(new TdApi.FormattedText("Sure", new TdApi.TextEntity[0]), 0), 0, null) : null,
      (int) (System.currentTimeMillis() / 1000), new TdApi.DraftMessageContentText(ft, null), 0, null);
  }

  private static JSONObject macDraft (String text) throws Exception {
    return new JSONObject().put("text", text);
  }

  // Pure shape

  @Test
  public void theGatewaysDraftEventsAreParsed () throws Exception {
    List<String> heard = new ArrayList<>();
    SusBackend.EventListener l = new SusBackend.EventListener() {
      @Override public void onChatUpdated (SusModel.ChatInfo chat) { }
      @Override public void onChatDeleted (long chatId) { }
      @Override public void onMessage (SusModel.MessageInfo message) { }
      @Override public void onTyping (long chatId, boolean active) { }
      @Override public void onConnectionState (boolean connected) { }
      @Override public void onLoggedOut () { }
      @Override public void onDraft (JSONObject draft) { heard.add("draft " + draft.optLong("chatId") + " " + draft.optString("text")); }
      @Override public void onDrafts (JSONArray drafts) { heard.add("drafts " + drafts.length()); }
    };
    GatewayBackend.dispatch(new JSONObject("{\"type\":\"draft\",\"draft\":{\"chatId\":7,\"text\":\"hi\",\"updatedAt\":5}}"), l);
    GatewayBackend.dispatch(new JSONObject("{\"type\":\"drafts\",\"drafts\":[{\"chatId\":7},{\"chatId\":8}]}"), l);
    GatewayBackend.dispatch(new JSONObject("{\"type\":\"draft\",\"draft\":{}}"), l);
    assertEquals(List.of("draft 7 hi", "drafts 2"), heard);
  }

  @Test
  public void aDraftGoesToTheGatewayAndComesBackWithItsMentionReplyAndComments () throws Exception {
    long reply = TdFactory.toTdMessageId(2);
    TextComments.Comment comment = new TextComments.Comment("k1", 9, TdFactory.toTdMessageId(2), 0, 4, "Sure", "why?", 1_700_000_000, true, 1234);
    JSONObject body = DraftSync.body(composed("ask @Owen about it", reply), List.of(comment), 42);
    assertEquals("ask @Owen about it", body.getString("text"));
    JSONObject m = body.getJSONArray("mentions").getJSONObject(0);
    assertEquals("person:p_1 Owen 4 5", m.getString("ref") + " " + m.getString("label") + " " + m.getInt("offset") + " " + m.getInt("length"));
    assertEquals(2, body.getJSONObject("replyTo").getLong("messageId"));
    assertEquals("Sure", body.getJSONObject("replyTo").getString("quote"));
    JSONObject c = body.getJSONArray("comments").getJSONObject(0);
    assertEquals("gateway message id", 2, c.getLong("messageId"));
    assertEquals("k1 Sure why? 0 4", c.getString("id") + " " + c.getString("quote") + " " + c.getString("text") + " " + c.getInt("start") + " " + c.getInt("end"));
    assertEquals(42, body.getLong("at"));
    assertNull("nothing left: the caller deletes", DraftSync.body(null, List.of(), 1));
    // The gateway's answer back to Telegram X's shapes.
    DraftSync.Remote r = DraftSync.parse(body.put("chatId", 9).put("updatedAt", 5000).put("empty", false));
    assertEquals("ask @Owen about it", text(r.draft));
    TdApi.TextEntity e = ((TdApi.DraftMessageContentText) r.draft.content).text.entities[0];
    assertEquals(4, e.offset);
    assertEquals(Mentions.composerUrl("person:p_1", -1), ((TdApi.TextEntityTypeTextUrl) e.type).url);
    assertEquals(reply, Drafts.replyToMessageId(r.draft));
    assertEquals("Sure", ((TdApi.InputMessageReplyToMessage) r.draft.replyTo).quote.text.text);
    assertEquals(TdFactory.toTdMessageId(2), r.comments.get(0).messageId);
    assertEquals("why?", r.comments.get(0).text);
    // A comment from the Mac (no range) is placed by its fragment.
    DraftSync.Remote mac = DraftSync.parse(new JSONObject("{\"chatId\":9,\"updatedAt\":1,\"text\":\"\",\"comments\":[{\"id\":\"m\",\"messageId\":2,\"quote\":\"the\",\"text\":\"ok\"}]}"));
    assertNull(mac.draft);
    assertEquals(-1, mac.comments.get(0).start);
    assertEquals(5, TextComments.locate(mac.comments.get(0), "Sure the PATCH")[0]);
  }

  // Through the engine

  @Test
  public void anotherDevicesDraftShowsHereAtOnceWithMentionReplyAndComments () throws Exception {
    long chat = signIn("Code review");
    forgetSeen();
    long before = System.currentTimeMillis();
    FakeBackend.live().otherDeviceDraft(chat, new JSONObject()
      .put("text", "ask @Owen about it")
      .put("mentions", new JSONArray().put(new JSONObject().put("ref", "person:p_1").put("label", "Owen").put("offset", 4).put("length", 5)))
      .put("replyTo", new JSONObject().put("messageId", 2).put("quote", "Sure"))
      .put("comments", new JSONArray().put(new JSONObject().put("id", "c1").put("messageId", 2).put("quote", "PATCH").put("text", "which one?"))), 0);
    TdApi.UpdateChatDraftMessage u = await(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chat && x.draftMessage != null && text(x.draftMessage).startsWith("ask"));
    assertTrue("within a second: " + (System.currentTimeMillis() - before), System.currentTimeMillis() - before < 1000);
    assertEquals("the chat list's Draft: line", "ask @Owen about it", text(u.draftMessage));
    assertTrue(Mentions.isComposerUrl(((TdApi.TextEntityTypeTextUrl) ((TdApi.DraftMessageContentText) u.draftMessage.content).text.entities[0].type).url));
    assertEquals(TdFactory.toTdMessageId(2), Drafts.replyToMessageId(u.draftMessage));
    List<TextComments.Comment> cs = TextComments.current().list(chat);
    assertEquals(1, cs.size());
    assertEquals("which one?", cs.get(0).text);
    assertEquals(TdFactory.toTdMessageId(2), cs.get(0).messageId);
    assertEquals("ask @Owen about it", draftHere(chat));
    int writes = FakeBackend.draftWrites.get();
    Thread.sleep(400);
    assertEquals("taking another device's draft sends nothing back", writes, FakeBackend.draftWrites.get());
    // Cleared there (sent or emptied): gone here too.
    FakeBackend.live().otherDeviceClearsDraft(chat, 0);
    await(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chat && x.draftMessage == null);
    until(() -> TextComments.current().count(chat) == 0);
    assertEquals(0, TextComments.current().count(chat));
    assertNull(draftHere(chat));
  }

  @Test
  public void aDraftTypedHereReachesTheServerWithItsMentionReplyAndComments () throws Exception {
    long chat = signIn("Code review");
    call(client, new TdApi.GetChatHistory(chat, 0, 0, 50, false));
    assertTrue(call(client, new TdApi.SetChatDraftMessage(chat, null, composed("ask @Owen about it", TdFactory.toTdMessageId(2)))) instanceof TdApi.Ok);
    until(() -> "ask @Owen about it".equals(serverText(chat)));
    JSONObject d = FakeBackend.live().serverDraft(chat);
    assertEquals("ask @Owen about it", d.getString("text"));
    assertEquals("person:p_1", d.getJSONArray("mentions").getJSONObject(0).getString("ref"));
    assertEquals(2, d.getJSONObject("replyTo").getLong("messageId"));
    // A comment on selected text (the UI adds it, then tells the engine).
    TextComments.current().add(chat, TdFactory.toTdMessageId(2), 0, 4, "Sure", "really?", 1_700_000_000, true);
    call(client, new SusFunctions.CommentsChanged(chat));
    until(() -> FakeBackend.live().serverDraft(chat).optJSONArray("comments").length() == 1);
    JSONObject c = FakeBackend.live().serverDraft(chat).getJSONArray("comments").getJSONObject(0);
    assertEquals("really? 2", c.getString("text") + " " + c.getLong("messageId"));
    // Emptying the field clears it on the server, comments aside; then those go too.
    TextComments.current().removeChat(chat);
    call(client, new SusFunctions.CommentsChanged(chat));
    call(client, new TdApi.SetChatDraftMessage(chat, null, null));
    until(() -> "".equals(serverText(chat)));
    assertEquals("", serverText(chat));
  }

  @Test
  public void newestWinsBothWays () throws Exception {
    long chat = signIn("Code review");
    call(client, new TdApi.SetChatDraftMessage(chat, null, composed("typed on the phone", 0)));
    until(() -> "typed on the phone".equals(serverText(chat)));
    long phoneAt = FakeBackend.live().serverDraft(chat).getLong("updatedAt");
    forgetSeen();
    // An older draft (the Mac was offline) loses on the server and never reaches the composer here.
    FakeBackend.live().otherDeviceDraft(chat, macDraft("older, from the Mac"), phoneAt - 5000);
    assertNull(poll(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chat && x.draftMessage != null && text(x.draftMessage).startsWith("older"), 500));
    assertEquals("typed on the phone", serverText(chat));
    assertEquals("typed on the phone", draftHere(chat));
    // A newer one wins here.
    FakeBackend.live().otherDeviceDraft(chat, macDraft("newer, from the Mac"), 0);
    await(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chat && x.draftMessage != null && text(x.draftMessage).startsWith("newer"));
    assertEquals("newer, from the Mac", draftHere(chat));
    // And the next edit here wins again.
    call(client, new TdApi.SetChatDraftMessage(chat, null, composed("phone again", 0)));
    until(() -> "phone again".equals(serverText(chat)));
    assertEquals("phone again", serverText(chat));
  }

  @Test
  public void offlineDraftsWaitOnDiskAcrossARestartAndGoOutOnReconnect () throws Exception {
    long chat = signIn("Code review");
    FakeBackend.draftsUnreachable = true;
    assertTrue("no error while it only waits", call(client, new TdApi.SetChatDraftMessage(chat, null, composed("written on the plane", 0))) instanceof TdApi.Ok);
    TextComments.current().add(chat, TdFactory.toTdMessageId(2), 0, 4, "Sure", "on the plane too", 1_700_000_000, true);
    call(client, new SusFunctions.CommentsChanged(chat));
    Thread.sleep(300);
    assertNull("not on the server yet", FakeBackend.live().serverDraft(chat));
    DraftSync onDisk = new DraftSync(dir);
    Drafts d = new Drafts(dir);
    d.load();
    TextComments tc = new TextComments(dir);
    onDisk.load(d, tc);
    assertTrue("waiting on disk", onDisk.dirty(chat));
    restart();
    Thread.sleep(300);
    assertNull("still offline after the restart", FakeBackend.live().serverDraft(chat));
    FakeBackend.draftsUnreachable = false;
    FakeBackend.live().reconnect();
    until(() -> "written on the plane".equals(serverText(chat)));
    assertEquals("written on the plane", serverText(chat));
    until(() -> FakeBackend.live().serverDraft(chat).optJSONArray("comments").length() == 1);
    assertEquals("on the plane too", FakeBackend.live().serverDraft(chat).getJSONArray("comments").getJSONObject(0).getString("text"));
  }

  @Test
  public void anOfflineDraftAndANewerOneFromAnotherDeviceAreBothKept () throws Exception {
    long chat = signIn("Code review");
    FakeBackend.draftsUnreachable = true;
    FakeBackend.dropDraftEvents = true;
    call(client, new TdApi.SetChatDraftMessage(chat, null, composed("old idea, offline", 0)));
    Thread.sleep(50);
    FakeBackend.live().otherDeviceDraft(chat, macDraft("newer idea on the Mac"), 0);
    FakeBackend.draftsUnreachable = false;
    FakeBackend.dropDraftEvents = false;
    FakeBackend.live().reconnect();
    // Both changed since the last sync: neither undoes the other (it used to be the newer one that won here).
    until(() -> DraftConflicts.current().has(chat));
    Thread.sleep(300);
    assertEquals("newer idea on the Mac", serverText(chat));
    assertEquals("old idea, offline", draftHere(chat));
    assertEquals("newer idea on the Mac", DraftConflicts.current().get(chat).draft().optString("text"));
  }

  @Test
  public void aClearOnAnotherDeviceWhileOfflineClearsHereOnReconnect () throws Exception {
    long chat = signIn("Code review");
    call(client, new TdApi.SetChatDraftMessage(chat, null, composed("will be sent from the Mac", 0)));
    until(() -> "will be sent from the Mac".equals(serverText(chat)));
    FakeBackend.dropDraftEvents = true;
    FakeBackend.live().otherDeviceClearsDraft(chat, 0);
    Thread.sleep(200);
    assertEquals("not heard yet", "will be sent from the Mac", draftHere(chat));
    FakeBackend.dropDraftEvents = false;
    forgetSeen();
    FakeBackend.live().reconnect();
    await(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chat && x.draftMessage == null);
    assertNull(draftHere(chat));
    assertEquals("", serverText(chat));
  }

  /** Until the server has acknowledged the chat's draft from here (nothing waiting on disk). */
  private void untilAcknowledged (long chat) throws InterruptedException {
    until(() -> {
      DraftSync onDisk = new DraftSync(dir);
      onDisk.load(new Drafts(dir), new TextComments(dir));
      return onDisk.get(chat) != null && !onDisk.dirty(chat);
    });
  }

  // Another device's change stamped in the very millisecond of the last change here: the server takes the later
  // write on a tie, so this phone must take it too (it used to keep its own, for good: the cause of CI's flaky
  // aClearOnAnotherDeviceWhileOfflineClearsHereOnReconnect, whose clear often landed in the same millisecond).
  @Test
  public void anotherDevicesChangeInTheSameMillisecondStillShowsHere () throws Exception {
    long chat = signIn("Code review");
    call(client, new TdApi.SetChatDraftMessage(chat, null, composed("typed on the phone", 0)));
    until(() -> "typed on the phone".equals(serverText(chat)));
    untilAcknowledged(chat);
    long phoneAt = FakeBackend.live().serverDraft(chat).getLong("updatedAt");
    forgetSeen();
    // As a live event.
    FakeBackend.live().otherDeviceDraft(chat, macDraft("typed on the Mac in the same millisecond"), phoneAt);
    assertEquals("typed on the Mac in the same millisecond", serverText(chat));
    await(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chat && x.draftMessage != null && text(x.draftMessage).startsWith("typed on the Mac"));
    assertEquals("typed on the Mac in the same millisecond", draftHere(chat));
    // As the snapshot on reconnect (the event lost).
    FakeBackend.dropDraftEvents = true;
    FakeBackend.live().otherDeviceClearsDraft(chat, phoneAt);
    assertEquals("", serverText(chat));
    FakeBackend.dropDraftEvents = false;
    forgetSeen();
    FakeBackend.live().reconnect();
    await(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chat && x.draftMessage == null);
    assertNull(draftHere(chat));
    int writes = FakeBackend.draftWrites.get();
    Thread.sleep(300);
    assertEquals("taking the server's sends nothing back", writes, FakeBackend.draftWrites.get());
  }

  @Test
  public void ourOwnDraftComingBackInItsMillisecondLeavesTheOneHereAlone () throws Exception {
    long chat = signIn("Code review");
    // Bold is the composer's own: the gateway keeps no formatting, so taking its copy back would lose it.
    TdApi.FormattedText ft = new TdApi.FormattedText("bold idea", new TdApi.TextEntity[] {new TdApi.TextEntity(0, 4, new TdApi.TextEntityTypeBold())});
    call(client, new TdApi.SetChatDraftMessage(chat, null, new TdApi.DraftMessage(null, (int) (System.currentTimeMillis() / 1000), new TdApi.DraftMessageContentText(ft, null), 0, null)));
    until(() -> "bold idea".equals(serverText(chat)));
    untilAcknowledged(chat);
    forgetSeen();
    FakeBackend.live().reconnect();
    assertNull("nothing changed here", poll(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chat, 500));
    TdApi.Chat c = (TdApi.Chat) call(client, new TdApi.GetChat(chat));
    TdApi.TextEntity[] es = ((TdApi.DraftMessageContentText) c.draftMessage.content).text.entities;
    assertEquals(1, es.length);
    assertTrue(es[0].type instanceof TdApi.TextEntityTypeBold);
  }

  @Test
  public void aDraftsSignatureIsItsContentOnly () throws Exception {
    JSONObject a = new JSONObject("{\"chatId\":1,\"text\":\"hi\",\"replyTo\":{\"messageId\":2,\"quote\":\"q\"},\"comments\":[],\"updatedAt\":5,\"device\":\"Mac\"}");
    JSONObject b = new JSONObject("{\"device\":\"Pixel\",\"updatedAt\":9,\"comments\":[],\"replyTo\":{\"quote\":\"q\",\"messageId\":2},\"text\":\"hi\",\"chatId\":1}");
    assertEquals(DraftSync.signature(a), DraftSync.signature(b));
    assertFalse(DraftSync.signature(a).equals(DraftSync.signature(new JSONObject(b.toString()).put("text", "hi!"))));
    assertEquals("", DraftSync.signature(new JSONObject("{\"chatId\":1,\"text\":\"\",\"empty\":true}")));
    assertNull(DraftSync.signature(null));
  }

  @Test
  public void sendingClearsTheDraftHereAndOnTheServer () throws Exception {
    long chat = signIn("Code review");
    call(client, new TdApi.GetChatHistory(chat, 0, 0, 50, false));
    call(client, new TdApi.SetChatDraftMessage(chat, null, composed("about to send", 0)));
    until(() -> "about to send".equals(serverText(chat)));
    TdApi.InputMessageText content = new TdApi.InputMessageText(new TdApi.FormattedText("about to send", new TdApi.TextEntity[0]), null, true);
    assertTrue(call(client, new TdApi.SendMessage(chat, null, null, null, null, content)) instanceof TdApi.Message);
    until(() -> "".equals(serverText(chat)));
    assertEquals("", serverText(chat));
    assertNull(draftHere(chat));
  }

  @Test
  public void aSendQueuedOfflineLeavesADraftTypedLaterOnAnotherDevice () throws Exception {
    long chat = signIn("Code review");
    call(client, new TdApi.GetChatHistory(chat, 0, 0, 50, false));
    call(client, new TdApi.SetChatDraftMessage(chat, null, composed("sent on the plane", 0)));
    until(() -> "sent on the plane".equals(serverText(chat)));
    // Offline: the message waits in the outbox, the draft's clear waits too.
    FakeBackend.setSendFailure("net");
    FakeBackend.draftsUnreachable = true;
    FakeBackend.dropDraftEvents = true;
    TdApi.InputMessageText content = new TdApi.InputMessageText(new TdApi.FormattedText("sent on the plane", new TdApi.TextEntity[0]), null, true);
    assertTrue(call(client, new TdApi.SendMessage(chat, null, null, null, null, content)) instanceof TdApi.Message);
    Thread.sleep(1100); // the outbox keeps when it was sent in seconds
    FakeBackend.live().otherDeviceDraft(chat, macDraft("next question, typed on the Mac after it"), 0);
    forgetSeen();
    FakeBackend.setSendFailure("off");
    FakeBackend.draftsUnreachable = false;
    FakeBackend.dropDraftEvents = false;
    FakeBackend.live().reconnect();
    await(TdApi.UpdateMessageSendSucceeded.class, x -> x.message.chatId == chat);
    await(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chat && x.draftMessage != null && text(x.draftMessage).startsWith("next question"));
    Thread.sleep(300);
    assertEquals("the send cleared only the draft as of when it was sent", "next question, typed on the Mac after it", serverText(chat));
    assertEquals("next question, typed on the Mac after it", draftHere(chat));
  }

  @Test
  public void draftsFromBeforeSyncAreUploadedUnlessTheServerHasANewerOne () throws Exception {
    long chat = signIn("Code review");
    long other = chatNamed("Week plan");
    // An app from before sync: drafts and comments only in its files.
    FakeBackend.draftsUnreachable = true;
    FakeBackend.dropDraftEvents = true;
    call(client, new TdApi.SetChatDraftMessage(chat, null, composed("kept on this phone only", 0)));
    TextComments.current().add(chat, TdFactory.toTdMessageId(2), 0, 4, "Sure", "local comment", 1_700_000_000, true);
    call(client, new TdApi.SetChatDraftMessage(other, null, composed("old local text", 0)));
    Thread.sleep(1100); // drafts keep their date in seconds
    FakeBackend.live().otherDeviceDraft(other, macDraft("the Mac's newer text"), 0);
    call(client, new TdApi.Close());
    client = null;
    assertTrue(new File(dir, DraftSync.FILE_NAME).delete());
    FakeBackend.draftsUnreachable = false;
    FakeBackend.dropDraftEvents = false;
    client = start();
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateReady);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 50));
    until(() -> "kept on this phone only".equals(serverText(chat)));
    assertEquals("uploaded on the first run", "kept on this phone only", serverText(chat));
    until(() -> FakeBackend.live().serverDraft(chat).optJSONArray("comments").length() == 1);
    assertEquals("local comment", FakeBackend.live().serverDraft(chat).getJSONArray("comments").getJSONObject(0).getString("text"));
    until(() -> {
      try { return "the Mac's newer text".equals(draftHere(other)); } catch (InterruptedException e) { return false; }
    });
    assertEquals("the server's newer one wins over the old local one", "the Mac's newer text", draftHere(other));
    assertEquals("the Mac's newer text", serverText(other));
  }

  // Groundwork for keeping both copies (std drafts2 design, PR 1): what the server stores is the gateway's shape, the
  // phone knows its own changes by the server's device id, and nothing goes up before the connection's snapshot.

  /** A bold draft with a mention, replying with a quote the gateway trims: none of it is in the gateway's copy as sent. */
  private static TdApi.DraftMessage boldWithMention (String text) {
    List<TdApi.TextEntity> es = new ArrayList<>();
    es.add(new TdApi.TextEntity(0, 3, new TdApi.TextEntityTypeBold()));
    int at = text.indexOf("@Owen");
    if (at >= 0) es.add(new TdApi.TextEntity(at, 5, new TdApi.TextEntityTypeTextUrl(Mentions.composerUrl("person:p_1", -1))));
    return new TdApi.DraftMessage(new TdApi.InputMessageReplyToMessage(TdFactory.toTdMessageId(2), new TdApi.InputTextQuote(new TdApi.FormattedText("  Sure ", new TdApi.TextEntity[0]), 0), 0, null),
      (int) (System.currentTimeMillis() / 1000), new TdApi.DraftMessageContentText(new TdApi.FormattedText(text, es.toArray(new TdApi.TextEntity[0])), null), 0, null);
  }

  private DraftSync syncOnDisk () {
    DraftSync onDisk = new DraftSync(dir);
    onDisk.load(new Drafts(dir), new TextComments(dir));
    return onDisk;
  }

  @Test
  public void theServerStoresTheGatewaysShapeAndThePhoneLearnsItsDeviceId () throws Exception {
    long chat = signIn("Code review");
    call(client, new TdApi.SetChatDraftMessage(chat, null, boldWithMention("ask @Owen about it")));
    untilAcknowledged(chat);
    JSONObject d = FakeBackend.live().serverDraft(chat);
    assertEquals("person", d.getJSONArray("mentions").getJSONObject(0).getString("type"));
    assertTrue(d.getJSONArray("mentions").getJSONObject(0).has("deepLink"));
    assertEquals("trimmed", "Sure", d.getJSONObject("replyTo").getString("quote"));
    assertEquals(FakeBackend.PHONE_DEVICE_ID, d.getLong("deviceId"));
    assertEquals("the same meaning", DraftSync.localKey(boldWithMention("ask @Owen about it"), List.of()), DraftSync.serverKey(d));
    assertFalse("other words", DraftSync.localKey(boldWithMention("ask @Owen about it!"), List.of()).equals(DraftSync.serverKey(d)));
    until(() -> syncOnDisk().deviceId() != 0); // the answer may come after the draft's own event
    assertEquals("learned from the answer, kept on disk", FakeBackend.PHONE_DEVICE_ID, syncOnDisk().deviceId());
    restart();
    assertEquals("and after a restart", FakeBackend.PHONE_DEVICE_ID, syncOnDisk().deviceId());
  }

  // The app is killed after the server stored a change but before its answer came: the next snapshot holds our own
  // text in the gateway's shape, stamped by the server's clock (behind the phone's here). It is synced as it is, with
  // nothing taken over the bold text here and nothing sent again.
  @Test
  public void ourOwnChangeAfterAKillIsSyncedNotTakenNorSentAgain () throws Exception {
    FakeBackend.draftClockBehindMs = 5000;
    long chat = signIn("Code review");
    call(client, new TdApi.SetChatDraftMessage(chat, null, boldWithMention("ask @Owen about it")));
    untilAcknowledged(chat);
    FakeBackend.loseDraftAnswers = true;
    FakeBackend.dropDraftEvents = true; // killed: its own event never came either
    call(client, new TdApi.SetChatDraftMessage(chat, null, boldWithMention("ask @Owen about it today")));
    until(() -> "ask @Owen about it today".equals(serverText(chat)));
    Thread.sleep(200);
    assertTrue("its answer lost: still waiting here", syncOnDisk().dirty(chat));
    FakeBackend.loseDraftAnswers = false;
    FakeBackend.dropDraftEvents = false;
    int writes = FakeBackend.draftWrites.get();
    restart();
    forgetSeen();
    FakeBackend.live().reconnect();
    Thread.sleep(500);
    assertEquals("nothing sent again", writes, FakeBackend.draftWrites.get());
    assertFalse("synced", syncOnDisk().dirty(chat));
    assertNull("nothing replaced here", poll(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chat, 100));
    TdApi.Chat c = (TdApi.Chat) call(client, new TdApi.GetChat(chat));
    assertTrue("still bold", ((TdApi.DraftMessageContentText) c.draftMessage.content).text.entities[0].type instanceof TdApi.TextEntityTypeBold);
  }

  // Saves made in a row: their own `draft` events come in late, behind the newest save the server already answered.
  // They are this phone's own changes (its device id): none is shown, none makes the phone send its draft again.
  @Test
  public void ourOwnLateEventsChangeNothingAndSendNothing () throws Exception {
    long chat = signIn("Code review");
    call(client, new TdApi.SetChatDraftMessage(chat, null, composed("first words", 0)));
    untilAcknowledged(chat);
    FakeBackend.holdDraftEvents = true;
    call(client, new TdApi.SetChatDraftMessage(chat, null, composed("first words and more", 0)));
    until(() -> "first words and more".equals(serverText(chat)));
    untilAcknowledged(chat);
    call(client, new TdApi.SetChatDraftMessage(chat, null, composed("first words and more again", 0)));
    until(() -> "first words and more again".equals(serverText(chat)));
    untilAcknowledged(chat);
    forgetSeen();
    int writes = FakeBackend.draftWrites.get();
    FakeBackend.live().releaseDraftEvents();
    Thread.sleep(500);
    assertEquals("nothing sent back", writes, FakeBackend.draftWrites.get());
    assertNull("nothing shown", poll(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chat, 100));
    assertEquals("first words and more again", draftHere(chat));
  }

  // A reconnect: the chat list comes back before the socket's `drafts` snapshot. Nothing typed offline, or typed
  // meanwhile, goes up until the snapshot says what the other devices did.
  @Test
  public void nothingGoesUpBeforeTheConnectionsSnapshot () throws Exception {
    long chat = signIn("Code review");
    FakeBackend.draftsUnreachable = true;
    call(client, new TdApi.SetChatDraftMessage(chat, null, composed("written on the plane", 0)));
    Thread.sleep(200);
    FakeBackend.draftsUnreachable = false;
    FakeBackend.holdDraftSnapshot = true;
    int snapshots = FakeBackend.live().draftSnapshots.get();
    FakeBackend.live().reconnect();
    Thread.sleep(400); // the list is refreshed meanwhile (refreshChats)
    call(client, new TdApi.SetChatDraftMessage(chat, null, composed("written on the plane, landed", 0)));
    Thread.sleep(400);
    assertNull("nothing sent before the snapshot", serverText(chat));
    assertEquals(snapshots, FakeBackend.live().draftSnapshots.get());
    FakeBackend.live().releaseDraftSnapshot();
    until(() -> "written on the plane, landed".equals(serverText(chat)));
    assertEquals("then it goes", "written on the plane, landed", serverText(chat));
  }
}
