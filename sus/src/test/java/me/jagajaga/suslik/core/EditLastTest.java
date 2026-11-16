package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/** "Edit last" (the Mac's ↑): an unsent message comes back into the field, else the last sent one is copied. */
public class EditLastTest {
  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(10_000);

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), r);
    return r;
  }

  @Test
  public void takesBackOnlyWhatIsNotOnTheWire () {
    Outbox.Item item = new Outbox.Item();
    assertTrue("queued, not sent yet", SusEngine.canTakeBack(item));
    item.inFlight = true;
    assertFalse("on the wire: the server may have it", SusEngine.canTakeBack(item));
    item.failed = true;
    assertTrue("failed", SusEngine.canTakeBack(item));
    item.parts.add(new Outbox.Part());
    assertFalse("files stay queued", SusEngine.canTakeBack(item));
  }

  @Test
  public void copiesTheLastSentMessage () throws Exception {
    SusEngine.closeAllForTest();
    File dir = Files.createTempDirectory("sus-editlast").toFile();
    Client client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    assertTrue(call(client, p) instanceof TdApi.Ok);
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    TdApi.Chat chat = (TdApi.Chat) call(client, new SusFunctions.CreateChat("Edit last"));
    assertTrue("a new chat has nothing to edit", call(client, new SusFunctions.EditLast(chat.id)) instanceof TdApi.Error);
    call(client, new TdApi.SendMessage(chat.id, null, null, null, null, new TdApi.InputMessageText(new TdApi.FormattedText("fix the typo", new TdApi.TextEntity[0]), null, false)));
    long deadline = System.currentTimeMillis() + 10_000;
    boolean sent = false;
    while (!sent && System.currentTimeMillis() < deadline) {
      TdApi.Object o = updates.poll(100, TimeUnit.MILLISECONDS);
      sent = o instanceof TdApi.UpdateMessageSendSucceeded && ((TdApi.UpdateMessageSendSucceeded) o).message.chatId == chat.id;
    }
    if (!sent) fail("the message was never sent");
    TdApi.Object r = call(client, new SusFunctions.EditLast(chat.id));
    assertTrue("got " + r, r instanceof TdApi.Text);
    assertEquals("copy\nfix the typo", ((TdApi.Text) r).text);
  }
}
