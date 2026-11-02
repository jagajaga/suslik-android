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
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The gateway's delivery state of owner messages (sent / waiting / failed) as Telegram X's send states. */
public class DeliveryTest {
  private static SusModel.MessageInfo mine (String delivery) {
    SusModel.MessageInfo m = new SusModel.MessageInfo(4, 7, false, "hello", 100);
    m.clientId = "cid-4";
    m.delivery = delivery;
    return m;
  }

  @Test
  public void mapsDeliveryToTheSendState () {
    assertNull("sent: normal ticks", Delivery.sendingState(mine("sent")));
    assertNull("not reported (older gateway): sent", Delivery.sendingState(mine(null)));
    assertTrue("waiting: the clock", Delivery.sendingState(mine("waiting")) instanceof TdApi.MessageSendingStatePending);
    SusModel.MessageInfo failed = mine("failed");
    failed.deliveryStatus = 502;
    failed.deliveryError = "OpenClaw refused it";
    TdApi.MessageSendingState s = Delivery.sendingState(failed);
    assertTrue("failed: red mark", s instanceof TdApi.MessageSendingStateFailed);
    assertTrue("with Resend", ((TdApi.MessageSendingStateFailed) s).canRetry);
    assertEquals(502, ((TdApi.MessageSendingStateFailed) s).error.code);
    assertEquals("OpenClaw refused it", ((TdApi.MessageSendingStateFailed) s).error.message);
    assertEquals("no status: unreachable", 503, Delivery.error(mine("failed")).code);
    SusModel.MessageInfo bot = mine("failed");
    bot.fromBot = true;
    assertNull("bot messages have no delivery", Delivery.sendingState(bot));
  }

  @Test
  public void tdMessageCarriesTheState () {
    assertTrue(TdFactory.messages(mine("waiting"), null).get(0).sendingState instanceof TdApi.MessageSendingStatePending);
    assertTrue("the menu tells it from the phone's own sending", TdFactory.isWaitingForBot(TdFactory.messages(mine("waiting"), null).get(0)));
    assertFalse(TdFactory.isWaitingForBot(TdFactory.pendingMessage(7, 1, "x", 3)));
    assertNull(TdFactory.messages(mine("sent"), null).get(0).sendingState);
  }

  @Test
  public void resendNeedsAFailedMessageWithItsClientId () {
    assertTrue(Delivery.canResend(mine("failed")));
    assertFalse(Delivery.canResend(mine("waiting")));
    assertFalse(Delivery.canResend(mine("sent")));
    SusModel.MessageInfo noKey = mine("failed");
    noKey.clientId = null;
    assertFalse("no client id: nothing to resend under", Delivery.canResend(noKey));
    SusModel.MessageInfo again = Delivery.resent(mine("failed"));
    assertEquals("waiting", again.delivery);
    assertEquals("cid-4", again.clientId);
  }

  @Test
  public void deliveryChangeIsAChangeButNotAnEdit () {
    assertFalse(CatchUp.sameContent(mine("waiting"), mine("sent")));
    assertTrue(CatchUp.sameBody(mine("waiting"), mine("sent")));
    assertTrue(Delivery.changed(mine("waiting"), mine("failed")));
    assertFalse(Delivery.changed(mine("sent"), mine("sent")));
  }

  @Test
  public void parsesTheGatewayFields () throws Exception {
    SusModel.MessageInfo m = GatewayBackend.parseMessage(new JSONObject("{\"id\":4,\"role\":\"user\",\"text\":\"x\",\"date\":1,\"clientId\":\"c\","
      + "\"delivery\":\"failed\",\"deliveryError\":{\"status\":503,\"error\":\"The bot is not reachable right now\"},\"attachments\":[]}"));
    assertEquals("failed", m.delivery);
    assertEquals(503, m.deliveryStatus);
    assertEquals("The bot is not reachable right now", m.deliveryError);
    SusModel.MessageInfo old = GatewayBackend.parseMessage(new JSONObject("{\"id\":4,\"role\":\"user\",\"text\":\"x\",\"date\":1,\"attachments\":[]}"));
    assertNull(old.delivery);
  }

  // The engine: a message the gateway holds goes waiting → failed → Resend (same client id) → sent.

  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(20_000);
  private final List<TdApi.Object> seen = new ArrayList<>();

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

  @Test
  public void waitingThenFailedThenResentWithTheSameClientId () throws Exception {
    CatchUpFlowTest.Cuttable backend = new CatchUpFlowTest.Cuttable();
    List<String> posted = new ArrayList<>();
    SusModel.MessageInfo[] answer = new SusModel.MessageInfo[1];
    SusEngine.setBackendFactory((url, token) -> new DelegatingBackend(backend) {
      @Override
      public void sendText (long chatId, String clientId, String text, List<String> fileIds, Callback<SusModel.MessageInfo> cb) {
        posted.add(clientId);
        SusModel.MessageInfo m = answer[0];
        cb.onResult(m, null);
      }
    });
    File dir = Files.createTempDirectory("sus").toFile();
    Client client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    call(client, p);
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    long chatId = ((TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 10))).chatIds[0];
    call(client, new TdApi.OpenChat(chatId));
    TdApi.Messages history = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, 0, 0, 50, false));
    long nextId = (history.messages[0].id >> 20) + 1;
    drain(500);

    SusModel.MessageInfo waiting = new SusModel.MessageInfo(nextId, chatId, false, "while the bot restarts", 100);
    waiting.clientId = "cid-w";
    waiting.delivery = "waiting";
    backend.engine.onMessage(waiting);
    drain(400);
    TdApi.UpdateNewMessage added = null;
    for (TdApi.Object o : seen) if (o instanceof TdApi.UpdateNewMessage && ((TdApi.UpdateNewMessage) o).message.id == nextId << 20) added = (TdApi.UpdateNewMessage) o;
    assertNotNull(added);
    assertTrue("clock while waiting", added.message.sendingState instanceof TdApi.MessageSendingStatePending);

    SusModel.MessageInfo failed = new SusModel.MessageInfo(nextId, chatId, false, "while the bot restarts", 100);
    failed.clientId = "cid-w";
    failed.delivery = "failed";
    failed.deliveryStatus = 503;
    failed.deliveryError = "The bot is not reachable right now";
    int mark = seen.size();
    backend.engine.onMessage(failed);
    drain(400);
    TdApi.UpdateMessageSendFailed sendFailed = null;
    for (TdApi.Object o : seen.subList(mark, seen.size())) {
      if (o instanceof TdApi.UpdateMessageSendFailed) sendFailed = (TdApi.UpdateMessageSendFailed) o;
      assertFalse("a delivery change is not an edit", o instanceof TdApi.UpdateMessageEdited);
    }
    assertNotNull("red mark", sendFailed);
    assertEquals(503, sendFailed.error.code);
    assertTrue(sendFailed.message.sendingState instanceof TdApi.MessageSendingStateFailed);

    SusModel.MessageInfo sent = new SusModel.MessageInfo(nextId, chatId, false, "while the bot restarts", 100);
    sent.clientId = "cid-w";
    sent.delivery = "sent";
    answer[0] = sent;
    mark = seen.size();
    TdApi.Object resent = call(client, new TdApi.ResendMessages(chatId, new long[] {nextId << 20}, null, 0));
    assertTrue(resent instanceof TdApi.Messages);
    drain(400);
    assertEquals("the same client id goes to the gateway", java.util.Collections.singletonList("cid-w"), posted);
    boolean succeeded = false;
    for (TdApi.Object o : seen.subList(mark, seen.size())) {
      if (o instanceof TdApi.UpdateMessageSendSucceeded && ((TdApi.UpdateMessageSendSucceeded) o).message.id == nextId << 20) {
        succeeded = true;
        assertNull("normal ticks", ((TdApi.UpdateMessageSendSucceeded) o).message.sendingState);
      }
    }
    assertTrue(succeeded);
    TdApi.Messages after = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, 0, 0, 50, false));
    assertEquals(nextId << 20, after.messages[0].id);
    assertNull(after.messages[0].sendingState);
  }

  /** Forwards everything to another backend; tests override what they script. */
  static class DelegatingBackend implements SusBackend {
    final SusBackend d;
    DelegatingBackend (SusBackend d) { this.d = d; }
    @Override public void login (String u, String p, String t, String n, Callback<SusModel.Session> cb) { d.login(u, p, t, n, cb); }
    @Override public void request (String m, String path, String json, Callback<String> cb) { d.request(m, path, json, cb); }
    @Override public void postJson (String path, String json, Callback<String> cb) { d.postJson(path, json, cb); }
    @Override public void passkeyLogin (String r, String j, String n, Callback<SusModel.Session> cb) { d.passkeyLogin(r, j, n, cb); }
    @Override public void listChats (Callback<List<SusModel.ChatInfo>> cb) { d.listChats(cb); }
    @Override public void history (long c, long b, int l, Callback<SusModel.HistoryPage> cb) { d.history(c, b, l, cb); }
    @Override public void historyAfter (long c, long a, int l, Callback<SusModel.HistoryPage> cb) { d.historyAfter(c, a, l, cb); }
    @Override public void sendText (long c, String id, String t, List<String> f, Callback<SusModel.MessageInfo> cb) { d.sendText(c, id, t, f, cb); }
    @Override public void upload (File f, SusModel.AttachmentInfo m, Progress p, Callback<SusModel.AttachmentInfo> cb) { d.upload(f, m, p, cb); }
    @Override public void download (String id, File dest, Progress p, Callback<File> cb) { d.download(id, dest, p, cb); }
    @Override public void createChat (String t, Callback<SusModel.ChatInfo> cb) { d.createChat(t, cb); }
    @Override public void updateChat (long c, String t, Boolean a, Boolean p, Callback<SusModel.ChatInfo> cb) { d.updateChat(c, t, a, p, cb); }
    @Override public void deleteChat (long c, Callback<Void> cb) { d.deleteChat(c, cb); }
    @Override public void markRead (long c, long m) { d.markRead(c, m); }
    @Override public void startEvents (EventListener l) { d.startEvents(l); }
    @Override public void logout () { d.logout(); }
    @Override public void close () { d.close(); }
  }
}
