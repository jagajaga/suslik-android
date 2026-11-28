package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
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
 * No video messages (owner, 2026-11-28: the record button records voice only). Whatever reaches the engine, a round
 * video (TdApi.InputMessageVideoNote) never goes to the gateway: chats say they take none, and a send of one, alone or
 * in an album, is refused with its own reason and uploads nothing. Voice messages still go.
 */
public class NoVideoMessagesTest {
  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(50_000);
  private final List<String> calls = Collections.synchronizedList(new ArrayList<>());
  private File dir, picks;
  private Client client;
  private long chatId;

  private SusBackend recorded (SusBackend target) {
    return (SusBackend) Proxy.newProxyInstance(SusBackend.class.getClassLoader(), new Class<?>[] {SusBackend.class}, (proxy, method, args) -> {
      if (method.getName().equals("upload") || method.getName().equals("sendText")) calls.add(method.getName());
      try {
        return method.invoke(target, args);
      } catch (InvocationTargetException e) {
        throw e.getCause();
      }
    });
  }

  @Before
  public void setUp () throws Exception {
    SusEngine.setBackendFactory((url, token) -> recorded(token != null ? FakeBackend.resumed() : new FakeBackend(10)));
    dir = Files.createTempDirectory("sus").toFile();
    picks = Files.createTempDirectory("picks").toFile();
    TdApi.SetTdlibParameters params = new TdApi.SetTdlibParameters();
    params.databaseDirectory = dir.getAbsolutePath();
    params.filesDirectory = dir.getAbsolutePath();
    client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    call(params);
    assertTrue(call(new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    chatId = ((TdApi.Chats) call(new TdApi.GetChats(new TdApi.ChatListMain(), 10))).chatIds[0];
    call(new TdApi.OpenChat(chatId));
    call(new TdApi.GetChatHistory(chatId, 0, 0, 50, false));
  }

  @After
  public void reset () {
    SusEngine.setBackendFactory((serverUrl, token) -> {
      if (FakeBackend.DEMO_URL.equalsIgnoreCase(serverUrl.trim())) return new FakeBackend();
      return new GatewayBackend(serverUrl, token);
    });
  }

  private TdApi.Object call (TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), r);
    return r;
  }

  private File pick (String name, int size) throws Exception {
    File f = new File(picks, name);
    Files.write(f.toPath(), new byte[size]);
    return f;
  }

  private TdApi.InputMessageVideoNote videoNote () throws Exception {
    return new TdApi.InputMessageVideoNote(new TdApi.InputVideoNote(new TdApi.InputFileLocal(pick("round.mp4", 4000).getAbsolutePath()), null, 5, 384), null);
  }

  @Test
  public void chatsTakeNoVideoMessagesButVoice () throws Exception {
    TdApi.Chat chat = (TdApi.Chat) call(new TdApi.GetChat(chatId));
    assertFalse("Telegram X asks this before it records a round video", chat.permissions.canSendVideoNotes);
    assertTrue(chat.permissions.canSendVoiceNotes);
    assertFalse(TdFactory.permissions().canSendVideoNotes);
  }

  @Test
  public void aVideoMessageIsRefusedAndNothingGoesOut () throws Exception {
    TdApi.Object r = call(new TdApi.SendMessage(chatId, null, null, null, null, videoNote()));
    assertTrue("refused: " + r, r instanceof TdApi.Error);
    assertEquals("Video messages are not sent in Suslik: record a voice message", ((TdApi.Error) r).message);
    Thread.sleep(500);
    assertTrue("nothing reached the gateway: " + calls, calls.isEmpty());
  }

  @Test
  public void aVideoMessageInAnAlbumIsRefusedWithIt () throws Exception {
    TdApi.InputMessageContent photo = new TdApi.InputMessagePhoto(new TdApi.InputPhoto(new TdApi.InputFileLocal(pick("a.jpg", 900).getAbsolutePath()), null, null, new int[0], 0, 0), null, false, null, false);
    TdApi.Object r = call(new TdApi.SendMessageAlbum(chatId, null, null, null, new TdApi.InputMessageContent[] {photo, videoNote()}));
    assertTrue("refused as a whole, not sent without it: " + r, r instanceof TdApi.Error);
    assertEquals("Video messages are not sent in Suslik: record a voice message", ((TdApi.Error) r).message);
    Thread.sleep(500);
    assertTrue("nothing reached the gateway: " + calls, calls.isEmpty());
  }

  @Test
  public void aVoiceMessageStillGoes () throws Exception {
    TdApi.InputMessageVoiceNote voice = new TdApi.InputMessageVoiceNote(new TdApi.InputVoiceNote(new TdApi.InputFileLocal(pick("voice.ogg", 3000).getAbsolutePath()), 3, null), null, null);
    TdApi.Object r = call(new TdApi.SendMessage(chatId, null, null, null, null, voice));
    assertTrue("sent: " + r, r instanceof TdApi.Message);
  }
}
