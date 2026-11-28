package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** "Continue in new chat" (feature chats.new_thread): core/NewThread, and the engine's call against the demo server. */
public class NewThreadTest {
  private static final String ANSWER = "{\"chat\":{\"id\":321,\"title\":\"Varmond: before Tuesday\",\"sourceChatIds\":[103]},"
    + "\"sourceChatId\":103,\"continueId\":7,\"automations\":["
    + "{\"id\":\"j1\",\"name\":\"Flight check-in reminder\",\"movable\":true},"
    + "{\"id\":\"j2\",\"name\":\"Varmond flight prices\",\"movable\":false},"
    + "{\"id\":\"j3\",\"name\":\"Hotel deals\",\"movable\":false},"
    + "{\"id\":\"j4\",\"name\":\"Packing list\",\"movable\":true}]}";

  @Test
  public void offeredOnOneSentMessageOfAServerChat () {
    assertTrue(NewThread.offered(true, false, true));
    assertFalse("not sent yet: the server has no such message", NewThread.offered(false, false, true));
    assertFalse("a transcript on this phone only", NewThread.offered(true, true, true));
    assertFalse("several messages", NewThread.offered(true, false, false));
  }

  @Test
  public void requests () throws Exception {
    assertEquals("/api/v1/chats/12/continue", NewThread.path(12));
    assertEquals("/api/v1/chats/12/continue/automations", NewThread.automationsPath(12));
    JSONObject b = new JSONObject(NewThread.body(15, true, "k-1"));
    assertEquals(15, b.getLong("fromMessageId"));
    assertEquals("ru", b.getString("lang"));
    assertEquals("k-1", b.getString("clientKey"));
    assertEquals("en", new JSONObject(NewThread.body(15, false, null)).getString("lang"));
    JSONObject m = new JSONObject(NewThread.moveBody(321, Arrays.asList("j1", "j4")));
    assertEquals(321, m.getLong("chatId"));
    assertEquals("[\"j1\",\"j4\"]", m.getJSONArray("jobIds").toString());
  }

  @Test
  public void readsTheAnswer () {
    NewThread.Result r = NewThread.parse(ANSWER);
    assertNotNull(r);
    assertEquals(321, r.chatId);
    assertEquals(103, r.sourceChatId);
    assertEquals(7, r.continueId);
    assertFalse(r.reused);
    assertEquals(4, r.automations.size());
    assertTrue(r.automations.get(0).movable);
    assertFalse(r.automations.get(1).movable);
    assertEquals("Varmond flight prices", r.automations.get(1).name);
    assertTrue(NewThread.parse("{\"chat\":{\"id\":5},\"reused\":true}").reused);
    assertTrue("no automations: none", NewThread.parse("{\"chat\":{\"id\":5}}").automations.isEmpty());
    assertNull("no chat", NewThread.parse("{\"sourceChatId\":3}"));
    assertNull(NewThread.parse("not json"));
    assertNull(NewThread.parse(null));
    assertEquals(Collections.singletonList("Flight check-in reminder"), NewThread.moved("{\"moved\":[{\"id\":\"j1\",\"name\":\"Flight check-in reminder\"}]}"));
  }

  @Test
  public void asksOnlyAboutMovableOnesAndNotesTheRestOnce () {
    NewThread.Plan p = NewThread.plan(NewThread.parse(ANSWER).automations, false);
    assertEquals(2, p.ask.size());
    assertEquals("j1", p.ask.get(0).id);
    assertEquals("j4", p.ask.get(1).id);
    assertEquals("Automations “Varmond flight prices” and “Hotel deals” stay with the old chat.", p.note);
    assertEquals("Automation “Flight check-in reminder” reports to the old chat. Move it to the new chat?", NewThread.question(p.ask.get(0), false));
    // The note goes with the first question only.
    assertTrue(NewThread.dialogText(p, 0, false).endsWith("\n\n" + p.note));
    assertEquals(NewThread.question(p.ask.get(1), false), NewThread.dialogText(p, 1, false));

    NewThread.Plan ru = NewThread.plan(NewThread.parse(ANSWER).automations, true);
    assertEquals("Автоматизация «Flight check-in reminder» присылает отчёты в старый чат. Перенести её в новый чат?", NewThread.question(ru.ask.get(0), true));
    assertEquals("Автоматизации «Varmond flight prices» и «Hotel deals» остаются в старом чате.", ru.note);

    NewThread.Plan onlyStay = NewThread.plan(Collections.singletonList(new NewThread.Automation("j2", "Varmond flight prices", false)), false);
    assertTrue("nothing to ask", onlyStay.ask.isEmpty());
    assertEquals("Automation “Varmond flight prices” stays with the old chat.", onlyStay.note);

    NewThread.Plan onlyMove = NewThread.plan(Collections.singletonList(new NewThread.Automation("j1", "Check-in", true)), false);
    assertEquals("", onlyMove.note);
    assertEquals(NewThread.question(onlyMove.ask.get(0), false), NewThread.dialogText(onlyMove, 0, false));
    assertTrue(NewThread.plan(Collections.emptyList(), false).isEmpty());
  }

  @Test
  public void offlineSaysItNeedsTheServerElseTheServersWords () {
    String off = NewThread.offline(false);
    assertEquals("Continuing in a new chat needs a connection to the server.", off);
    assertEquals("Для продолжения в новом чате нужна связь с сервером.", NewThread.offline(true));
    assertEquals("never reached the server", off, NewThread.failure(0, "Network error: Unable to resolve host", true, off));
    assertEquals("the phone is offline", off, NewThread.failure(503, "{\"error\":\"x\"}", false, off));
    assertEquals("There is nothing in this chat to continue yet.", NewThread.failure(409, "{\"error\":\"There is nothing in this chat to continue yet.\"}", true, off));
    assertEquals("The bot is not reachable right now", NewThread.failure(503, "The bot is not reachable right now", true, off));
    assertEquals("Error 500", NewThread.failure(500, "{}", true, off));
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
    File dir = Files.createTempDirectory("sus-newthread").toFile();
    Client client = Client.create(updates::offer, Throwable::printStackTrace, Throwable::printStackTrace);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    call(client, p);
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 100));
    return client;
  }

  private static long chatByTitle (Client client, String title) throws InterruptedException {
    for (long id : ((TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 100))).chatIds) {
      if (title.equals(((TdApi.Chat) call(client, new TdApi.GetChat(id))).title)) return id;
    }
    return 0;
  }

  @Test
  public void continuesInANewChatAndMovesOnlyWhatHeSaidYesTo () throws Exception {
    Client client = signIn();
    long varmond = chatByTitle(client, "Trip to Varmond");
    assertTrue(varmond > 0);
    String key = "nt-" + System.nanoTime();
    TdApi.Object r = call(client, new SusFunctions.ContinueChat(varmond, TdFactory.toTdMessageId(13), false, key));
    assertTrue(r.toString(), r instanceof TdApi.Text);
    NewThread.Result res = NewThread.parse(((TdApi.Text) r).text);
    assertNotNull(res);
    assertEquals(varmond, res.sourceChatId);

    // In the chat list at once, with the digest as its first message, linked back.
    TdApi.Object chat = call(client, new TdApi.GetChat(res.chatId));
    assertTrue("the engine has the new chat", chat instanceof TdApi.Chat);
    assertEquals("Varmond: before Tuesday", ((TdApi.Chat) chat).title);
    SusModel.ChatInfo made = FakeBackend.serverChat(res.chatId);
    assertTrue(made.lastMessage.text, made.lastMessage.text.startsWith("Continued from **[Trip to Varmond](suslik://chat/" + varmond + ")**"));
    assertEquals(Collections.singletonList(varmond), made.sourceChatIds);
    // The source chat's pointer.
    assertEquals("→ Continued in [Varmond: before Tuesday](suslik://chat/" + res.chatId + ")", FakeBackend.serverChat(varmond).lastMessage.text);

    // Automations: one to ask about, one that stays.
    NewThread.Plan plan = NewThread.plan(res.automations, false);
    assertEquals(1, plan.ask.size());
    assertEquals("demo-job-checkin", plan.ask.get(0).id);
    assertEquals("Automation “Varmond flight prices” stays with the old chat.", plan.note);

    // The same key again: the same chat, nothing new.
    NewThread.Result again = NewThread.parse(((TdApi.Text) call(client, new SusFunctions.ContinueChat(varmond, TdFactory.toTdMessageId(13), false, key))).text);
    assertEquals(res.chatId, again.chatId);

    // The one that cannot move is refused with the server's words.
    TdApi.Object no = call(client, new SusFunctions.Api("POST", NewThread.automationsPath(varmond), NewThread.moveBody(res.chatId, Collections.singletonList("demo-job-prices")), true));
    assertTrue(no instanceof TdApi.Error);
    assertEquals(409, ((TdApi.Error) no).code);
    assertEquals("Automation “Varmond flight prices” reports to this chat in a way that can’t be moved.",
      NewThread.failure(((TdApi.Error) no).code, ((TdApi.Error) no).message, true, NewThread.offlineMove(false)));

    // Yes to the movable one: moved, and no longer listed.
    TdApi.Object yes = call(client, new SusFunctions.Api("POST", NewThread.automationsPath(varmond), NewThread.moveBody(res.chatId, Collections.singletonList("demo-job-checkin")), true));
    assertTrue(yes.toString(), yes instanceof TdApi.Text);
    List<String> moved = NewThread.moved(((TdApi.Text) yes).text);
    assertEquals(Collections.singletonList("Flight check-in reminder"), moved);
    TdApi.Object twice = call(client, new SusFunctions.Api("POST", NewThread.automationsPath(varmond), NewThread.moveBody(res.chatId, Collections.singletonList("demo-job-checkin")), true));
    assertEquals("moved: no longer the old chat's", "That automation is not bound to this chat (any more).",
      NewThread.failure(((TdApi.Error) twice).code, ((TdApi.Error) twice).message, true, NewThread.offlineMove(false)));

    // An unknown message: the server's 404.
    TdApi.Object gone = call(client, new SusFunctions.ContinueChat(varmond, TdFactory.toTdMessageId(9999), false, "nt-gone-" + System.nanoTime()));
    assertTrue(gone instanceof TdApi.Error);
    assertEquals(404, ((TdApi.Error) gone).code);
    assertEquals("Message not found", NewThread.failure(404, ((TdApi.Error) gone).message, true, NewThread.offline(false)));
  }

  @Test
  public void offlineItIsRefusedAndNothingIsQueued () throws Exception {
    Client client = signIn();
    long week = chatByTitle(client, "Week plan");
    assertTrue(week > 0);
    int before = ((TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 200))).chatIds.length;
    FakeBackend.setNetwork("offline");
    TdApi.Object r = call(client, new SusFunctions.ContinueChat(week, TdFactory.toTdMessageId(1), false, "nt-off-" + System.nanoTime()));
    assertTrue(r instanceof TdApi.Error);
    assertEquals(NewThread.offline(false), NewThread.failure(((TdApi.Error) r).code, ((TdApi.Error) r).message, true, NewThread.offline(false)));
    FakeBackend.setNetwork("normal");
    Thread.sleep(1500); // a queued change would go out on reconnect
    assertEquals("no chat made later", before, ((TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 200))).chatIds.length);
    assertFalse(FakeBackend.serverChat(week).lastMessage.text.startsWith("→"));
  }
}
