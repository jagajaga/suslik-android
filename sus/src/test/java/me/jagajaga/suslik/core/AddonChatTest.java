package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

// feature: addons.create_chat
/** "Add your add-on" (feature addons.create_chat): core/AddonChat, and the engine's call against the demo server. */
public class AddonChatTest {
  @Test
  public void readsTheChatTheServerMade () {
    assertEquals(321, AddonChat.chatId("{\"chatId\":\"321\"}"));
    assertEquals(321, AddonChat.chatId("{\"chatId\":321}"));
    assertEquals("no chat in the answer", 0, AddonChat.chatId("{}"));
    assertEquals("not a chat id", 0, AddonChat.chatId("{\"chatId\":\"abc\"}"));
    assertEquals(0, AddonChat.chatId(null));
    assertEquals(321, AddonChat.chatId(AddonChat.answer(321)));
  }

  @Test
  public void saysTheServersWordsOnARefusal () {
    assertEquals("Add-ons are turned off on this server.",
      AddonChat.failure(503, "{\"error\":\"Add-ons are turned off on this server.\"}", true));
    assertEquals("never reached the server", AddonChat.offline(), AddonChat.failure(0, null, true));
    assertEquals("offline", AddonChat.offline(), AddonChat.failure(503, "{\"error\":\"x\"}", false));
    String plain = AddonChat.failure(500, "{\"error\":\"\"}", true);
    assertTrue("a plain reason, not a status: " + plain, !plain.isEmpty() && !plain.contains("500") && !plain.contains("{"));
  }

  // ---- the engine against the demo server

  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(20_000);

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), r);
    return r;
  }

  @After
  public void networkBack () {
    FakeBackend.setNetwork("normal");
  }

  private Client signIn () throws Exception {
    SusEngine.closeAllForTest();
    FakeBackend.setNetwork("normal");
    File dir = Files.createTempDirectory("sus-addonchat").toFile();
    Client client = Client.create(updates::offer, Throwable::printStackTrace, Throwable::printStackTrace);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    call(client, p);
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 100));
    return client;
  }

  @Test
  public void opensTheServersNewChatGreeted () throws Exception {
    Client client = signIn();
    TdApi.Object r = call(client, new SusFunctions.CreateAddonChat("ac-" + System.nanoTime()));
    assertTrue(r.toString(), r instanceof TdApi.Text);
    long id = AddonChat.chatId(((TdApi.Text) r).text);
    assertTrue("the answer names the chat", id > 0);

    // The engine has the chat when the screen opens it, and its first message is the server's greeting.
    TdApi.Object chat = call(client, new TdApi.GetChat(id));
    assertTrue("the engine has the new chat: " + chat, chat instanceof TdApi.Chat);
    SusModel.ChatInfo made = FakeBackend.serverChat(id);
    assertEquals(FakeBackend.DEMO_ADDON_GREETING, made.lastMessage.text);
    assertTrue(made.lastMessage.fromBot);

    // Each tap is a new chat; the same tap sent twice is one.
    String key = "ac-again-" + System.nanoTime();
    long again = AddonChat.chatId(((TdApi.Text) call(client, new SusFunctions.CreateAddonChat(key))).text);
    assertTrue(again > 0 && again != id);
    assertEquals(again, AddonChat.chatId(((TdApi.Text) call(client, new SusFunctions.CreateAddonChat(key))).text));
  }

  @Test
  public void offlineSaysSoAndMakesNothing () throws Exception {
    Client client = signIn();
    FakeBackend.setNetwork("offline");
    TdApi.Object r = call(client, new SusFunctions.CreateAddonChat("ac-off-" + System.nanoTime()));
    assertTrue(r.toString(), r instanceof TdApi.Error);
    TdApi.Error e = (TdApi.Error) r;
    assertEquals(AddonChat.offline(), AddonChat.failure(e.code, e.message, true));
  }
}
