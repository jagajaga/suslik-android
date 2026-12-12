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
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Files sent together: the bot must get them in one turn, so one gateway POST naming all of them, whatever Telegram X
 * hands the engine. The engine is driven through the TdApi as Telegram X does; the backend is the demo server with a
 * recorder in front of it (what reached the gateway, in what order).
 */
public class AttachFlowTest {
  private static final class Send {
    final String clientId, text;
    final List<String> fileIds;

    Send (String clientId, String text, List<String> fileIds) {
      this.clientId = clientId;
      this.text = text;
      this.fileIds = fileIds == null ? new ArrayList<>() : new ArrayList<>(fileIds);
    }
  }

  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(50_000);
  private final List<TdApi.Object> seen = new ArrayList<>();
  private final List<Send> sends = Collections.synchronizedList(new ArrayList<>());
  private final List<String> uploads = Collections.synchronizedList(new ArrayList<>());
  private volatile int failUploads, failUploadCode;
  private volatile String refuseName;
  private File dir, picks;
  private TdApi.SetTdlibParameters params;
  private Client client;
  private long chatId;

  private SusBackend recorded (SusBackend target) {
    return (SusBackend) Proxy.newProxyInstance(SusBackend.class.getClassLoader(), new Class<?>[] {SusBackend.class}, (proxy, method, args) -> {
      if (method.getName().equals("upload")) {
        SusModel.AttachmentInfo meta = (SusModel.AttachmentInfo) args[1];
        uploads.add(meta.name);
        @SuppressWarnings("unchecked") SusBackend.Callback<SusModel.AttachmentInfo> callback = (SusBackend.Callback<SusModel.AttachmentInfo>) args[3];
        if (meta.name.equals(refuseName)) {
          new Thread(() -> callback.onResult(null, new SusException(413, "File is larger than 2 MB"))).start();
          return null;
        }
        if (failUploads > 0) {
          failUploads--;
          int code = failUploadCode;
          new Thread(() -> callback.onResult(null, new SusException(code, "Network error"))).start();
          return null;
        }
      }
      if (method.getName().equals("sendText") && args.length == 10) { // the engine sends through the overload with mentions and draftAt
        @SuppressWarnings("unchecked") List<String> ids = (List<String>) args[3];
        sends.add(new Send((String) args[1], (String) args[2], ids));
      }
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
    SendRetry.testSpeedUp = 200;
    dir = Files.createTempDirectory("sus").toFile();
    picks = Files.createTempDirectory("picks").toFile();
    params = new TdApi.SetTdlibParameters();
    params.databaseDirectory = dir.getAbsolutePath();
    params.filesDirectory = dir.getAbsolutePath();
    client = start();
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    TdApi.Chats chats = (TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 10));
    chatId = chats.chatIds[0];
    openChat();
    Thread.sleep(100);
  }

  @After
  public void reset () {
    SendRetry.testSpeedUp = 1;
    SusEngine.setBackendFactory((serverUrl, token) -> {
      if (FakeBackend.DEMO_URL.equalsIgnoreCase(serverUrl.trim())) return new FakeBackend();
      return new GatewayBackend(serverUrl, token);
    });
  }

  private Client start () throws InterruptedException {
    Client c = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    call(c, params);
    return c;
  }

  private void openChat () throws InterruptedException {
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    call(client, new TdApi.OpenChat(chatId));
    call(client, new TdApi.GetChatHistory(chatId, 0, 0, 50, false));
  }

  private void restart () throws InterruptedException {
    call(client, new TdApi.Close());
    updates.clear();
    seen.clear();
    client = start();
    openChat();
  }

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), r);
    return r;
  }

  @SuppressWarnings("unchecked")
  private <T extends TdApi.Object> T await (Class<T> type, Predicate<T> match, long ms) throws InterruptedException {
    for (TdApi.Object o : seen) {
      if (type.isInstance(o) && match.test((T) o)) return (T) o;
    }
    long deadline = System.currentTimeMillis() + ms;
    while (System.currentTimeMillis() < deadline) {
      TdApi.Object o = updates.poll(20, TimeUnit.MILLISECONDS);
      if (o == null) continue;
      seen.add(o);
      if (type.isInstance(o) && match.test((T) o)) return (T) o;
    }
    return null;
  }

  private File pick (String name, int size) throws Exception {
    File f = new File(picks, name);
    byte[] bytes = new byte[size];
    for (int i = 0; i < size; i++) bytes[i] = (byte) (i * 31 + 7);
    Files.write(f.toPath(), bytes);
    return f;
  }

  private static TdApi.InputMessageContent photo (File f) {
    return new TdApi.InputMessagePhoto(new TdApi.InputPhoto(new TdApi.InputFileGenerated(f.getPath(), "#photo#0,,,1", 0), null, null, null, 960, 1280), null, false, null, false);
  }

  private static TdApi.InputMessageContent document (File f, String caption) {
    return new TdApi.InputMessageDocument(new TdApi.InputDocument(new TdApi.InputFileLocal(f.getPath()), null, false), caption == null ? null : new TdApi.FormattedText(caption, new TdApi.TextEntity[0]));
  }

  private TdApi.Object album (TdApi.InputMessageContent... content) throws InterruptedException {
    return call(client, new TdApi.SendMessageAlbum(chatId, null, null, null, content));
  }

  /** Every bubble of the send is confirmed as a part of one gateway message. */
  private List<TdApi.Message> confirmed (TdApi.Messages pending) throws InterruptedException {
    List<TdApi.Message> out = new ArrayList<>();
    for (TdApi.Message m : pending.messages) {
      TdApi.UpdateMessageSendSucceeded ok = await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == m.id, 8000);
      assertNotNull("bubble never confirmed", ok);
      out.add(ok.message);
    }
    return out;
  }

  private static String fileName (TdApi.MessageContent c) {
    if (c instanceof TdApi.MessageDocument) return ((TdApi.MessageDocument) c).document.fileName;
    return c.getClass().getSimpleName();
  }

  // --- What Telegram X hands over when several files are picked ---

  @Test
  public void albumOfFourFilesIsOneMessageToTheBot () throws Exception {
    TdApi.Messages pending = (TdApi.Messages) album(
      photo(pick("a.jpg", 900)), photo(pick("b.jpg", 800)), photo(pick("c.jpg", 700)), document(pick("report.pdf", 600), null));
    assertEquals("a bubble per file at once", 4, pending.messages.length);
    List<TdApi.Message> parts = confirmed(pending);
    assertEquals("one turn for the bot, not one per file", 1, sends.size());
    assertEquals("all four files in that one message", 4, sends.get(0).fileIds.size());
    assertEquals(4, parts.size());
    long gateway = TdFactory.toGatewayMessageId(parts.get(0).id);
    for (TdApi.Message p : parts) assertEquals("parts of one server message", gateway, TdFactory.toGatewayMessageId(p.id));
  }

  @Test
  public void filesKeepThePickedOrderAndCaptionsBecomeTheOneText () throws Exception {
    TdApi.Messages pending = (TdApi.Messages) album(
      document(pick("first.txt", 10), null), document(pick("second-the-big-one.txt", 5000), "look at these"), document(pick("third.txt", 100), null));
    List<TdApi.Message> parts = confirmed(pending);
    assertEquals(1, sends.size());
    assertEquals("look at these", sends.get(0).text);
    assertEquals("largest first: a refusal comes before the others were uploaded", "second-the-big-one.txt", uploads.get(0));
    assertEquals("first.txt", fileName(parts.get(0).content));
    assertEquals("second-the-big-one.txt", fileName(parts.get(1).content));
    assertEquals("third.txt", fileName(parts.get(2).content));
    assertEquals("the text goes with the last part", "look at these", ((TdApi.MessageDocument) parts.get(2).content).caption.text);
  }

  @Test
  public void oneSendIsOneBubbleWhileSendingAndAfter () throws Exception {
    TdApi.Messages pending = (TdApi.Messages) album(photo(pick("a.jpg", 90)), photo(pick("b.jpg", 80)), document(pick("r.pdf", 60), null), document(pick("s.pdf", 60), null));
    assertTrue(pending.messages[0].mediaAlbumId != 0);
    for (int i = 1; i < 4; i++) {
      assertEquals("photos and files in one bubble while sending", pending.messages[0].mediaAlbumId, pending.messages[i].mediaAlbumId);
      assertTrue("ids in order", pending.messages[i].id > pending.messages[i - 1].id);
    }
    List<TdApi.Message> parts = confirmed(pending);
    assertTrue(parts.get(0).mediaAlbumId != 0);
    for (TdApi.Message p : parts) assertEquals("and once sent", parts.get(0).mediaAlbumId, p.mediaAlbumId);
  }

  /**
   * Files added before a picture: the picture still goes first, so the one bubble has it on top, the file rows under it
   * and the text last, while sending and after (TGMessageMedia draws a bubble that starts with a picture).
   */
  @Test
  public void aPictureAddedAfterAFileStillGoesOnTopOfTheOneBubble () throws Exception {
    TdApi.Messages pending = (TdApi.Messages) composerSend("these two", pick("report.pdf", 200), pick("pasted.png", 300));
    assertTrue("the picture first while sending", pending.messages[0].content instanceof TdApi.MessagePhoto);
    assertTrue(pending.messages[1].content instanceof TdApi.MessageDocument);
    assertEquals(pending.messages[0].mediaAlbumId, pending.messages[1].mediaAlbumId);
    assertTrue(pending.messages[0].mediaAlbumId != 0);
    List<TdApi.Message> parts = confirmed(pending);
    assertEquals(1, sends.size());
    assertEquals("these two", sends.get(0).text);
    assertEquals(2, sends.get(0).fileIds.size());
    assertTrue("the picture first once sent", parts.get(0).content instanceof TdApi.MessagePhoto);
    assertEquals("report.pdf", fileName(parts.get(1).content));
    assertEquals("one bubble", parts.get(0).mediaAlbumId, parts.get(1).mediaAlbumId);
    assertEquals("the text under the rows", "these two", ((TdApi.MessageDocument) parts.get(1).content).caption.text);
  }

  @Test
  public void aCaptionTakesThePendingCommentsAlong () throws Exception {
    TextComments store = TextComments.current();
    assertNotNull(store.add(chatId, 1L << 20, 0, 4, "Take", "really?", 1000, true));
    FakeBackend.lastPrompt = null;
    TdApi.Message plain = (TdApi.Message) call(client, new TdApi.SendMessage(chatId, null, null, null, null, document(pick("plain.pdf", 60), null)));
    assertNotNull(await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == plain.id, 8000));
    assertEquals("no caption: they stay pending", 1, store.count(chatId));

    seen.clear();
    TdApi.Message pending = (TdApi.Message) call(client, new TdApi.SendMessage(chatId, null, null, null, null, document(pick("r.pdf", 60), "see this")));
    assertEquals("the send took them", 0, store.count(chatId));
    assertNotNull("the chat on screen hears of it", await(TdApi.UpdateChatDraftMessage.class, u -> u.chatId == chatId, 8000));
    assertNotNull(await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == pending.id, 8000));
    assertEquals(2, sends.size());
    assertEquals(1, sends.get(1).fileIds.size());
    assertTrue(sends.get(1).text, sends.get(1).text.contains("see this") && sends.get(1).text.contains("really?"));
    assertTrue(FakeBackend.lastPrompt, FakeBackend.lastPrompt.contains("see this") && FakeBackend.lastPrompt.contains("really?"));
  }

  @Test
  public void aSingleFileStaysASingleMessage () throws Exception {
    TdApi.Message pending = (TdApi.Message) call(client, new TdApi.SendMessage(chatId, null, null, null, null, document(pick("r.pdf", 60), "here")));
    assertEquals(0, pending.mediaAlbumId);
    assertNotNull(await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == pending.id, 8000));
    assertEquals(1, sends.size());
    assertEquals(1, sends.get(0).fileIds.size());
  }

  @Test
  public void gifsStickersAndSilentVideosAreNotRefused () throws Exception {
    TdApi.InputMessageContent gif = new TdApi.InputMessageAnimation(new TdApi.InputAnimation(new TdApi.InputFileLocal(pick("funny.gif", 70).getPath()), null, null, 0, 200, 100), null, false, false);
    TdApi.InputMessageContent silent = new TdApi.InputMessageAnimation(new TdApi.InputAnimation(new TdApi.InputFileLocal(pick("clip.mp4", 70).getPath()), null, null, 3, 200, 100), null, false, false);
    TdApi.InputMessageContent sticker = new TdApi.InputMessageSticker(new TdApi.InputSticker(new TdApi.InputFileLocal(pick("s.webp", 70).getPath()), null, 512, 512), null);
    for (TdApi.InputMessageContent c : new TdApi.InputMessageContent[] {gif, silent, sticker}) {
      TdApi.Object r = call(client, new TdApi.SendMessage(chatId, null, null, null, null, c));
      assertTrue(c.getClass().getSimpleName() + " refused: " + r, r instanceof TdApi.Message);
      TdApi.Message pending = (TdApi.Message) r;
      assertNotNull(await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == pending.id, 8000));
    }
    assertEquals(3, sends.size());
  }

  @Test
  public void aFileOfAnyTypeGoes () throws Exception {
    TdApi.Messages pending = (TdApi.Messages) album(document(pick("archive.zip", 50), null), document(pick("data.csv", 50), null), document(pick("no-extension", 50), null),
      document(pick("Отчёт за май.docx", 50), null), document(pick("track.flac", 50), null));
    assertEquals(5, pending.messages.length);
    confirmed(pending);
    assertEquals(1, sends.size());
    assertEquals(5, sends.get(0).fileIds.size());
    assertEquals("Отчёт за май.docx", uploads.stream().filter(n -> n.startsWith("Отчёт")).findFirst().orElse(null));
  }

  // --- The composer: pasted, picked, dropped and shared-in rows, sent with the text in the field ---

  /**
   * What the composer's Send hands over (MessagesController.send with rows above the field): every row as a file of
   * the album, pictures too (copied into the app by ui/SusPaste), the field's text as the last file's caption, grouped by
   * TD.toFunctions, which is AlbumPlan.functions with grouping on.
   */
  private TdApi.Object composerSend (String text, File... rows) throws InterruptedException {
    TdApi.InputMessageContent[] content = new TdApi.InputMessageContent[rows.length];
    for (int i = 0; i < rows.length; i++) content[i] = document(rows[i], i == rows.length - 1 && !text.isEmpty() ? text : null);
    List<TdApi.Function<?>> functions = AlbumPlan.functions(chatId, null, null, null, content, true);
    assertEquals("the composer's rows and text are one send", 1, functions.size());
    return call(client, functions.get(0));
  }

  @Test
  public void theComposersTextAndEveryRowAreOneMessageWithTheTextUnderThem () throws Exception {
    TdApi.Messages pending = (TdApi.Messages) composerSend("what do you see here?",
      pick("Screenshot 1.png", 300), pick("photo.jpg", 400), pick("report.pdf", 200));
    assertEquals("a bubble per file at once", 3, pending.messages.length);
    List<TdApi.Message> parts = confirmed(pending);
    assertEquals("one turn for the bot, not the text and the files apart", 1, sends.size());
    assertEquals("the text with the files", "what do you see here?", sends.get(0).text);
    assertEquals("every file in that one message", 3, sends.get(0).fileIds.size());
    assertEquals(3, uploads.size());
    long gateway = TdFactory.toGatewayMessageId(parts.get(0).id);
    for (TdApi.Message p : parts) assertEquals("parts of one server message", gateway, TdFactory.toGatewayMessageId(p.id));
    assertTrue("a pasted picture is drawn as a picture", parts.get(0).content instanceof TdApi.MessagePhoto);
    assertTrue(parts.get(1).content instanceof TdApi.MessagePhoto);
    assertEquals("the two pictures are one album", parts.get(0).mediaAlbumId, parts.get(1).mediaAlbumId);
    assertEquals("and the file is in the same bubble", parts.get(0).mediaAlbumId, parts.get(2).mediaAlbumId);
    assertTrue(parts.get(0).mediaAlbumId != 0);
    assertEquals("the text under the last file", "what do you see here?", ((TdApi.MessageDocument) parts.get(2).content).caption.text);
    assertEquals("", ((TdApi.MessagePhoto) parts.get(0).content).caption.text);
  }

  @Test
  public void picturesWithoutTextAreOneMessage () throws Exception {
    TdApi.Messages pending = (TdApi.Messages) composerSend("", pick("a.png", 120), pick("b.png", 130), pick("c.webp", 140), pick("d.jpg", 150));
    confirmed(pending);
    assertEquals(1, sends.size());
    assertEquals("", sends.get(0).text);
    assertEquals(4, sends.get(0).fileIds.size());
  }

  @Test
  public void onePictureAndTextAreOneMessage () throws Exception {
    TdApi.Message pending = (TdApi.Message) composerSend("this one", pick("pasted.png", 90));
    assertNotNull(await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == pending.id, 8000));
    assertEquals(1, sends.size());
    assertEquals("this one", sends.get(0).text);
    assertEquals(1, sends.get(0).fileIds.size());
  }

  // --- content:// picks and pastes: Telegram X makes the file first ---

  /** What TD.createInputFile hands over for a content:// pick: the display name, and the URI in the conversion. */
  private static TdApi.InputFile contentUri (String name, String uri) {
    return new TdApi.InputFileGenerated(name, uri + ",0_1", 0);
  }

  private void generate (TdApi.UpdateFileGenerationStart g, int size) throws Exception {
    Files.write(new File(g.destinationPath).toPath(), new byte[size]);
    call(client, new TdApi.FinishFileGeneration(g.generationId, null));
  }

  @Test
  public void anAlbumOfContentPicksWaitsForAllItsFilesThenIsOneMessage () throws Exception {
    TdApi.InputMessageContent[] picked = {
      new TdApi.InputMessageDocument(new TdApi.InputDocument(contentUri("Скриншот 1.jpg", "content://media/1"), null, false), null),
      new TdApi.InputMessageDocument(new TdApi.InputDocument(contentUri("Отчёт.pdf", "content://docs/2"), null, false), null),
    };
    TdApi.Messages pending = (TdApi.Messages) album(picked);
    assertEquals(2, pending.messages.length);
    TdApi.UpdateFileGenerationStart first = await(TdApi.UpdateFileGenerationStart.class, u -> u.conversion.startsWith("content://media/1"), 3000);
    TdApi.UpdateFileGenerationStart second = await(TdApi.UpdateFileGenerationStart.class, u -> u.conversion.startsWith("content://docs/2"), 3000);
    assertNotNull(first);
    assertNotNull(second);
    generate(first, 40);
    Thread.sleep(150);
    assertTrue("nothing goes until every file exists", uploads.isEmpty());
    generate(second, 30);
    List<TdApi.Message> parts = confirmed(pending);
    assertEquals(1, sends.size());
    assertEquals(2, sends.get(0).fileIds.size());
    assertEquals("the Russian name survives", "Отчёт.pdf", fileName(parts.get(1).content));
  }

  @Test
  public void aPastedImageGoesThroughTheContentPathWithItsCaption () throws Exception {
    // A keyboard's picture or a pasted screenshot sent without a copy on disk: Telegram X's photo generator reads the URI.
    TdApi.InputFileGenerated input = new TdApi.InputFileGenerated("content://com.samsung.provider/Screenshot_1.png", "#photo#0,,,1", 0);
    TdApi.InputMessagePhoto content = new TdApi.InputMessagePhoto(new TdApi.InputPhoto(input, null, null, null, 1080, 2400), new TdApi.FormattedText("what is this?", new TdApi.TextEntity[0]), false, null, false);
    TdApi.Message pending = (TdApi.Message) call(client, new TdApi.SendMessage(chatId, null, null, null, null, content));
    assertTrue(pending.content instanceof TdApi.MessagePhoto);
    assertEquals(1080, ((TdApi.MessagePhoto) pending.content).photo.sizes[0].width);
    assertEquals("what is this?", ((TdApi.MessagePhoto) pending.content).caption.text);
    TdApi.UpdateFileGenerationStart g = await(TdApi.UpdateFileGenerationStart.class, u -> u.originalPath.contains("Screenshot_1"), 3000);
    assertNotNull("the generator is asked", g);
    generate(g, 50);
    assertNotNull(await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == pending.id, 8000));
    assertEquals(1, sends.size());
    assertEquals("what is this?", sends.get(0).text);
    assertEquals(1, sends.get(0).fileIds.size());
    assertEquals("Screenshot_1.jpg", uploads.get(0));
  }

  @Test
  public void aFailedGenerationIsAnErrorNotAVanishedFile () throws Exception {
    TdApi.InputFile input = contentUri("gone.pdf", "content://docs/9");
    TdApi.Messages pending = (TdApi.Messages) album(
      document(pick("ok.pdf", 50), null),
      new TdApi.InputMessageDocument(new TdApi.InputDocument(input, null, false), null));
    TdApi.UpdateFileGenerationStart g = await(TdApi.UpdateFileGenerationStart.class, u -> u.conversion.startsWith("content://docs/9"), 3000);
    assertNotNull(g);
    call(client, new TdApi.FinishFileGeneration(g.generationId, new TdApi.Error(-1, "Unable to copy file contents")));
    for (TdApi.Message m : pending.messages) {
      TdApi.UpdateMessageSendFailed failed = await(TdApi.UpdateMessageSendFailed.class, u -> u.oldMessageId == m.id, 3000);
      assertNotNull("every bubble of the message says so", failed);
      assertTrue(failed.error.message, failed.error.message.contains("gone.pdf"));
    }
    assertEquals(0, sends.size());
  }

  // --- The gateway's limits and failures ---

  @Test
  public void filesPastTheLimitAreAClearErrorAndTheBotStillGetsOneTurn () throws Exception {
    TdApi.InputMessageContent[] many = new TdApi.InputMessageContent[23];
    for (int i = 0; i < many.length; i++) many[i] = document(pick("f" + i + ".txt", 20), i == 22 ? "the caption" : null);
    TdApi.Messages pending = (TdApi.Messages) album(many);
    assertEquals("none vanishes", 23, pending.messages.length);
    List<TdApi.Message> first = new ArrayList<>();
    for (int i = 0; i < 20; i++) first.add(pending.messages[i]);
    confirmed(new TdApi.Messages(20, first.toArray(new TdApi.Message[0])));
    assertEquals("one turn", 1, sends.size());
    assertEquals(20, sends.get(0).fileIds.size());
    assertEquals("the caption stays with what goes", "the caption", sends.get(0).text);
    long[] extra = new long[3];
    for (int i = 0; i < 3; i++) {
      TdApi.Message m = pending.messages[20 + i];
      assertTrue(m.sendingState instanceof TdApi.MessageSendingStateFailed);
      extra[i] = m.id;
      TdApi.UpdateMessageSendFailed failed = await(TdApi.UpdateMessageSendFailed.class, u -> u.oldMessageId == m.id, 3000);
      assertNotNull("the error is shown", failed);
      assertTrue(failed.error.message, failed.error.message.contains("3 files") && failed.error.message.contains("20"));
    }
    assertEquals("not sent behind the owner's back", 1, sends.size());
    TdApi.Messages resent = (TdApi.Messages) call(client, new TdApi.ResendMessages(chatId, extra, null, 0));
    confirmed(resent);
    assertEquals(2, sends.size());
    assertEquals(3, sends.get(1).fileIds.size());
  }

  @Test
  public void aContentPickPastTheLimitIsReadNowSoResendCanSendIt () throws Exception {
    TdApi.InputMessageContent[] many = new TdApi.InputMessageContent[21];
    for (int i = 0; i < 20; i++) many[i] = document(pick("h" + i + ".txt", 10), null);
    many[20] = new TdApi.InputMessageDocument(new TdApi.InputDocument(contentUri("Лишний.pdf", "content://docs/21"), null, false), null);
    TdApi.Messages pending = (TdApi.Messages) album(many);
    long extra = pending.messages[20].id;
    TdApi.UpdateFileGenerationStart g = await(TdApi.UpdateFileGenerationStart.class, u -> u.conversion.startsWith("content://docs/21"), 3000);
    assertNotNull("read while the permission lasts", g);
    assertNotNull(await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == pending.messages[19].id, 8000));
    // Resend pressed while it is still being made: it goes when it exists, not as "no longer on this phone".
    TdApi.Messages resent = (TdApi.Messages) call(client, new TdApi.ResendMessages(chatId, new long[] {extra}, null, 0));
    Thread.sleep(150);
    assertEquals(1, sends.size());
    generate(g, 40);
    confirmed(resent);
    assertEquals(2, sends.size());
    assertEquals(1, sends.get(1).fileIds.size());
  }

  @Test
  public void morePastTheLimitThanAMessageHoldsAreResentInTwenties () throws Exception {
    TdApi.InputMessageContent[] many = new TdApi.InputMessageContent[45];
    for (int i = 0; i < many.length; i++) many[i] = document(pick("g" + i + ".txt", 10), null);
    TdApi.Messages pending = (TdApi.Messages) album(many);
    assertEquals(45, pending.messages.length);
    int failed = 0;
    for (TdApi.Message m : pending.messages) if (m.sendingState instanceof TdApi.MessageSendingStateFailed) failed++;
    assertEquals(25, failed);
    assertNotNull(await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == pending.messages[19].id, 8000));
    TdApi.Messages resent = (TdApi.Messages) call(client, new TdApi.ResendMessages(chatId, new long[] {pending.messages[20].id}, null, 0));
    assertEquals("the failed message's own files", 20, resent.messages.length);
  }

  @Test
  public void aFileTheServerRefusesForItsSizeFailsWithItsNameBeforeTheOthersUpload () throws Exception {
    refuseName = "huge.mov";
    TdApi.Messages pending = (TdApi.Messages) album(document(pick("small.txt", 50), null), document(pick("huge.mov", 5000), null));
    for (TdApi.Message m : pending.messages) {
      TdApi.UpdateMessageSendFailed failed = await(TdApi.UpdateMessageSendFailed.class, u -> u.oldMessageId == m.id, 3000);
      assertNotNull("failed bubble", failed);
      assertEquals(413, failed.error.code);
      assertTrue(failed.error.message, failed.error.message.contains("huge.mov") && failed.error.message.contains("larger"));
    }
    assertEquals("the small one was not uploaded for nothing", Collections.singletonList("huge.mov"), uploads);
    assertEquals(0, sends.size());
  }

  @Test
  public void aRetryAfterACutSkipsWhatIsUploadedAndIsStillOneMessage () throws Exception {
    TdApi.Messages pending = (TdApi.Messages) album(document(pick("a.txt", 500), null), document(pick("b.txt", 400), null));
    // Let a.txt through, cut b.txt once: Offline after the first upload.
    failUploadCode = 503;
    failUploads = 0;
    List<TdApi.Message> parts = confirmed(pending);
    assertEquals(1, sends.size());
    assertEquals(2, parts.size());
    uploads.clear();
    sends.clear();
    failUploads = 1; // the first file's upload fails once, then all goes
    TdApi.Messages again = (TdApi.Messages) album(document(pick("c.txt", 500), null), document(pick("d.txt", 400), null));
    confirmed(again);
    assertEquals(1, sends.size());
    assertEquals("c.txt twice (first try cut), d.txt once", 3, uploads.size());
  }

  @Test
  public void aFailedAlbumIsResentAsOneMessageWithTheSameClientId () throws Exception {
    FakeBackend.setSendFailure("400");
    TdApi.Messages pending;
    try {
      pending = (TdApi.Messages) album(document(pick("a.txt", 50), null), document(pick("b.txt", 40), "both"));
      for (TdApi.Message m : pending.messages) assertNotNull(await(TdApi.UpdateMessageSendFailed.class, u -> u.oldMessageId == m.id, 3000));
    } finally {
      FakeBackend.setSendFailure("off");
    }
    int uploaded = uploads.size();
    String clientId = sends.get(0).clientId;
    TdApi.Messages resent = (TdApi.Messages) call(client, new TdApi.ResendMessages(chatId, new long[] {pending.messages[0].id, pending.messages[1].id}, null, 0));
    assertEquals("both bubbles, once", 2, resent.messages.length);
    assertEquals(2, resent.messages[0].mediaAlbumId == 0 ? 0 : 2);
    confirmed(resent);
    assertEquals("no upload again", uploaded, uploads.size());
    Send last = sends.get(sends.size() - 1);
    assertEquals(clientId, last.clientId);
    assertEquals(2, last.fileIds.size());
    assertEquals("both", last.text);
  }

  @Test
  public void anUnsentAlbumSurvivesARestartAsOneMessage () throws Exception {
    FakeBackend.setSendFailure("400");
    TdApi.Messages pending;
    try {
      pending = (TdApi.Messages) album(document(pick("a.txt", 50), null), document(pick("b.txt", 40), null), document(pick("c.txt", 30), "all"));
      for (TdApi.Message m : pending.messages) assertNotNull(await(TdApi.UpdateMessageSendFailed.class, u -> u.oldMessageId == m.id, 3000));
    } finally {
      FakeBackend.setSendFailure("off");
    }
    restart();
    TdApi.Messages history = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, 0, 0, 50, false));
    int bubbles = 0;
    for (TdApi.Message m : history.messages) {
      for (TdApi.Message p : pending.messages) if (m.id == p.id) {
        bubbles++;
        assertTrue("still failed after the restart", m.sendingState instanceof TdApi.MessageSendingStateFailed);
        assertTrue("still an album", m.mediaAlbumId != 0);
      }
    }
    assertEquals(3, bubbles);
    sends.clear();
    TdApi.Messages resent = (TdApi.Messages) call(client, new TdApi.ResendMessages(chatId, new long[] {pending.messages[0].id, pending.messages[1].id, pending.messages[2].id}, null, 0));
    assertEquals(3, resent.messages.length);
    confirmed(resent);
    assertEquals(1, sends.size());
    assertEquals(3, sends.get(0).fileIds.size());
  }

  @Test
  public void aSentAlbumRendersAfterARestart () throws Exception {
    TdApi.Messages pending = (TdApi.Messages) album(document(pick("a.pdf", 50), null), document(pick("b.pdf", 40), "two"));
    List<TdApi.Message> parts = confirmed(pending);
    restart();
    TdApi.Messages history = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, 0, 0, 50, false));
    int found = 0;
    for (TdApi.Message m : history.messages) {
      if (m.id == parts.get(0).id || m.id == parts.get(1).id) {
        found++;
        assertEquals(parts.get(0).mediaAlbumId, m.mediaAlbumId);
      }
    }
    assertEquals("both files from the server's message", 2, found);
  }

  @Test
  public void deletingAFileOfAFailedAlbumKeepsTheOthersAndTheText () throws Exception {
    FakeBackend.setSendFailure("400");
    TdApi.Messages pending;
    try {
      pending = (TdApi.Messages) album(document(pick("a.txt", 50), null), document(pick("b.txt", 40), "caption"));
      for (TdApi.Message m : pending.messages) assertNotNull(await(TdApi.UpdateMessageSendFailed.class, u -> u.oldMessageId == m.id, 3000));
    } finally {
      FakeBackend.setSendFailure("off");
    }
    long lastId = pending.messages[1].id, firstId = pending.messages[0].id;
    call(client, new TdApi.DeleteMessages(chatId, new long[] {lastId}, true));
    TdApi.UpdateMessageContent moved = await(TdApi.UpdateMessageContent.class, u -> u.messageId == firstId, 2000);
    assertNotNull("the text moves to the remaining file", moved);
    assertEquals("caption", ((TdApi.MessageDocument) moved.newContent).caption.text);
    sends.clear();
    TdApi.Messages resent = (TdApi.Messages) call(client, new TdApi.ResendMessages(chatId, new long[] {firstId}, null, 0));
    assertEquals(1, resent.messages.length);
    confirmed(resent);
    assertEquals(1, sends.get(0).fileIds.size());
    call(client, new TdApi.DeleteMessages(chatId, new long[] {resent.messages[0].id}, true));
  }
}
