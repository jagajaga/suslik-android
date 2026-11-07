package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Favourites (owner, 2026-11-07): a star on any message, the same on every device, and the list of them. */
public class FavouritesTest {
  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(10_000);
  private final List<TdApi.Object> seen = new ArrayList<>();

  @Test
  public void theGatewaysStarIsParsed () throws Exception {
    assertTrue(GatewayBackend.parseMessage(new JSONObject("{\"id\":3,\"role\":\"assistant\",\"text\":\"x\",\"favourite\":true}")).favourite);
    assertFalse(GatewayBackend.parseMessage(new JSONObject("{\"id\":3,\"role\":\"assistant\",\"text\":\"x\"}")).favourite);
    SusModel.MessageInfo m = new SusModel.MessageInfo(1, 2, true, "x", 3);
    m.favourite = true;
    assertTrue("a copy keeps the star", m.copy().favourite);
  }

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

  private static List<String> listed (Client client) throws Exception {
    TdApi.Object r = call(client, new SusFunctions.Api("GET", "/api/v1/favourites", null));
    assertTrue(String.valueOf(r), r instanceof TdApi.Text);
    JSONArray arr = new JSONObject(((TdApi.Text) r).text).getJSONArray("favourites");
    List<String> out = new ArrayList<>();
    for (int i = 0; i < arr.length(); i++) {
      JSONObject f = arr.getJSONObject(i);
      out.add(f.getString("chatTitle") + ": " + f.getJSONObject("message").getString("text").split("\n")[0]);
    }
    return out;
  }

  @Test
  public void starListAndUnstarThroughTheEngine () throws Exception {
    File dir = Files.createTempDirectory("sus").toFile();
    Client client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateWaitTdlibParameters);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    call(client, p);
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateReady);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 50));
    long varmond = await(TdApi.UpdateNewChat.class, u -> u.chat.title.equals("Trip to Varmond")).chat.id;
    long code = await(TdApi.UpdateNewChat.class, u -> u.chat.title.equals("Code review")).chat.id;

    // The demo's two stars, newest first; the history carries them to the menu.
    assertEquals(List.of("Trip to Varmond: Booked Casa Exemplo, Tue to Sat, €568 in total. Breakfast is included.",
      "Trip to Varmond: Done: Puffair XX 4417, Tue 07:05 → 09:40. The confirmation is in your mailbox."), listed(client));
    call(client, new TdApi.GetChatHistory(varmond, 0, 0, 50, false));
    assertTrue(SusEngine.isFavourite(varmond, TdFactory.toTdMessageId(8)));
    assertFalse(SusEngine.isFavourite(varmond, TdFactory.toTdMessageId(7)));

    // Star the bot's reply in Code review: listed first, and the menu says so.
    call(client, new TdApi.GetChatHistory(code, 0, 0, 50, false));
    long reply = TdFactory.toTdMessageId(2);
    assertFalse(SusEngine.isFavourite(code, reply));
    assertTrue(call(client, new SusFunctions.SetFavourite(code, reply, true)) instanceof TdApi.Ok);
    assertTrue(SusEngine.isFavourite(code, reply));
    assertEquals("Code review: Sure — the `PATCH` handler should check `Upload-Offset` first.", listed(client).get(0));
    assertEquals(3, listed(client).size());

    // Off again: gone from the list and the menu.
    assertTrue(call(client, new SusFunctions.SetFavourite(code, reply, false)) instanceof TdApi.Ok);
    assertFalse(SusEngine.isFavourite(code, reply));
    assertEquals(2, listed(client).size());

    TdApi.Object missing = call(client, new SusFunctions.SetFavourite(code, TdFactory.toTdMessageId(99), true));
    assertTrue(missing instanceof TdApi.Error);
    assertEquals(404, ((TdApi.Error) missing).code);
  }
}
