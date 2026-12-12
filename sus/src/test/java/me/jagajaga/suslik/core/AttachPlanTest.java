package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The pure rules around sending files together: grouping, albums in the list, paste decisions, names, image sizes, the limit. */
public class AttachPlanTest {
  private static TdApi.InputMessageContent photo () {
    return new TdApi.InputMessagePhoto(new TdApi.InputPhoto(new TdApi.InputFileLocal("/a.jpg"), null, null, null, 1, 1), null, false, null, false);
  }

  private static TdApi.InputMessageContent doc () {
    return new TdApi.InputMessageDocument(new TdApi.InputDocument(new TdApi.InputFileLocal("/a.pdf"), null, false), null);
  }

  private static TdApi.InputMessageContent audio () {
    return new TdApi.InputMessageAudio(new TdApi.InputAudio(new TdApi.InputFileLocal("/a.mp3"), null, 1, "t", "p"), null);
  }

  private static TdApi.InputMessageContent[] many (int n) {
    TdApi.InputMessageContent[] out = new TdApi.InputMessageContent[n];
    for (int i = 0; i < n; i++) out[i] = doc();
    return out;
  }

  @Test
  public void mixedKindsAreOneSend () {
    TdApi.InputMessageReplyTo reply = new TdApi.InputMessageReplyToMessage(5, null, 0, "");
    List<TdApi.Function<?>> f = AlbumPlan.functions(1, null, reply, null, new TdApi.InputMessageContent[] {photo(), photo(), photo(), doc(), audio()}, true);
    assertEquals("Telegram X would make three sends of this", 1, f.size());
    TdApi.SendMessageAlbum album = (TdApi.SendMessageAlbum) f.get(0);
    assertEquals(5, album.inputMessageContents.length);
    assertEquals(reply, album.replyTo);
  }

  @Test
  public void allOfAPickIsOneSendEvenPastTheLimit () {
    TdApi.InputMessageReplyTo reply = new TdApi.InputMessageReplyToMessage(5, null, 0, "");
    List<TdApi.Function<?>> f = AlbumPlan.functions(1, null, reply, null, many(21), true);
    assertEquals("the engine shows what is past the limit, it is not a second turn", 1, f.size());
    assertEquals(21, ((TdApi.SendMessageAlbum) f.get(0)).inputMessageContents.length);
    assertEquals(reply, ((TdApi.SendMessageAlbum) f.get(0)).replyTo);
    assertEquals(1, AlbumPlan.functions(1, null, null, null, many(1), true).size());
    assertTrue(AlbumPlan.functions(1, null, null, null, many(1), true).get(0) instanceof TdApi.SendMessage);
    assertEquals(0, AlbumPlan.functions(1, null, null, null, many(0), true).size());
  }

  @Test
  public void asSeparateMessagesIsOnePerFile () {
    assertEquals(3, AlbumPlan.functions(1, null, null, null, many(3), false).size());
  }

  @Test
  public void filesAndMusicPickedTogetherMerge () {
    List<TdApi.Function<?>> files = AlbumPlan.functions(1, null, null, null, many(3), true);
    List<TdApi.Function<?>> music = AlbumPlan.functions(1, null, null, null, new TdApi.InputMessageContent[] {audio()}, true);
    List<TdApi.Function<?>> both = new ArrayList<>(files);
    both.addAll(music);
    List<TdApi.Function<?>> merged = AlbumPlan.merge(both);
    assertEquals(1, merged.size());
    assertEquals(4, ((TdApi.SendMessageAlbum) merged.get(0)).inputMessageContents.length);
  }

  private static SusModel.AttachmentInfo att (String mime) {
    SusModel.AttachmentInfo a = new SusModel.AttachmentInfo();
    a.mimeType = mime;
    return a;
  }

  @Test
  public void everyKindOfOneMessageIsOneBubbleUpToTelegramsSizeLimit () {
    List<SusModel.AttachmentInfo> a = Arrays.asList(att("image/jpeg"), att("video/mp4"), att("application/pdf"), att("text/csv"), att("audio/mpeg"), att("audio/ogg"), att("image/png"));
    long[] ids = TdFactory.albumIds(a, a.size(), 100);
    for (long id : ids) assertEquals("photos, videos, files, music and voice: one bubble", 100, id);

    List<SusModel.AttachmentInfo> many = new ArrayList<>();
    for (int i = 0; i < 13; i++) many.add(att("image/jpeg"));
    ids = TdFactory.albumIds(many, 13, 100);
    assertEquals(ids[0], ids[9]);
    assertTrue("Telegram X draws ten at most in one album", ids[9] != ids[10]);
    assertEquals(ids[10], ids[12]);
    assertEquals("a part left alone is no album", 0, TdFactory.albumIds(many, 11, 100)[10]);
  }

  @Test
  public void picturesAndVideosGoFirstAndEachKindKeepsItsOrder () {
    List<String> mimes = Arrays.asList("application/pdf", "image/png", "text/csv", "video/mp4", "image/jpeg");
    assertEquals(Arrays.asList("image/png", "video/mp4", "image/jpeg", "application/pdf", "text/csv"), TdFactory.mediaFirst(mimes, m -> m));
  }

  // --- Pasting ---

  private static PasteContent.Item item (String scheme, String mime, boolean text) {
    return new PasteContent.Item(scheme, mime, text);
  }

  @Test
  public void aPastedImageAttachesAndTextStaysText () {
    assertEquals(PasteContent.Kind.IMAGES, PasteContent.classify(Arrays.asList(item("content", "image/png", false))));
    assertEquals("a screenshot with a label", PasteContent.Kind.IMAGES, PasteContent.classify(Arrays.asList(item("content", "image/jpeg", true))));
    assertEquals("a HEIC from a Samsung", PasteContent.Kind.IMAGES, PasteContent.classify(Arrays.asList(item("content", "image/heic", false))));
    assertEquals(PasteContent.Kind.IMAGES, PasteContent.classify(Arrays.asList(item("content", "image/png", false), item("content", "image/gif", false))));
    assertEquals(PasteContent.Kind.TEXT, PasteContent.classify(Arrays.asList(item(null, "", true))));
    assertEquals("a link", PasteContent.Kind.TEXT, PasteContent.classify(Arrays.asList(item("https", "image/png", true))));
    assertEquals("a note's text behind a provider", PasteContent.Kind.TEXT, PasteContent.classify(Arrays.asList(item("content", "text/plain", false))));
    assertEquals("a provider link with text", PasteContent.Kind.TEXT, PasteContent.classify(Arrays.asList(item("content", "application/x-foo", true))));
    assertEquals(PasteContent.Kind.TEXT, PasteContent.classify(new ArrayList<>()));
    assertEquals("a copied file", PasteContent.Kind.FILES, PasteContent.classify(Arrays.asList(item("content", "application/pdf", false))));
    assertEquals(PasteContent.Kind.FILES, PasteContent.classify(Arrays.asList(item("content", "image/png", false), item("content", "application/pdf", false))));
    assertEquals(PasteContent.Kind.TEXT, PasteContent.classify(Arrays.asList(item("content", "image/png", false), item(null, "", true))));
  }

  @Test
  public void pastedNames () {
    assertEquals("Снимок.png", PasteContent.fileName("Снимок.png", "image/png", 7));
    assertEquals("Снимок.png", PasteContent.fileName("Снимок", "image/png", 7));
    assertEquals("image-7.gif", PasteContent.fileName(null, "image/gif", 7));
    assertEquals("image-7.webp", PasteContent.fileName("", "image/webp", 7));
    assertEquals("a.jpg", PasteContent.fileName("../../a.jpg", "image/jpeg", 7));
  }

  @Test
  public void displayNames () {
    assertEquals("Отчёт.pdf", SusEngine.displayName("Отчёт.pdf"));
    assertEquals("a.jpg", SusEngine.displayName("/storage/emulated/0/DCIM/a.jpg"));
    assertEquals("a b.jpg", SusEngine.displayName("content://x/document/primary%3APictures%2Fa%20b.jpg"));
    assertEquals("", SusEngine.displayName(null));
  }

  @Test
  public void editedPhotosAreGenerated () {
    assertFalse(SusEngine.isEditedPhoto("#photo#0,,,1"));
    assertFalse(SusEngine.isEditedPhoto("#photo#90,,,1"));
    assertFalse(SusEngine.isEditedPhoto("#photo#0,,,1,t,l:512"));
    assertTrue(SusEngine.isEditedPhoto("#photo#0,,0.1:0.2:0.9:0.9:0:0,1"));
    assertTrue(SusEngine.isEditedPhoto("#photo#0,5:5,,1"));
    assertFalse(SusEngine.isEditedPhoto("content://x,0_1"));
  }

  // --- Image sizes from headers ---

  private File bytes (int... values) throws Exception {
    File f = File.createTempFile("img", ".bin");
    byte[] b = new byte[Math.max(values.length, 40)];
    for (int i = 0; i < values.length; i++) b[i] = (byte) values[i];
    Files.write(f.toPath(), b);
    return f;
  }

  @Test
  public void imageSizes () throws Exception {
    assertArrayEquals("PNG", new int[] {300, 200}, ImageSize.read(bytes(0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 13, 'I', 'H', 'D', 'R', 0, 0, 1, 44, 0, 0, 0, 200)));
    assertArrayEquals("GIF", new int[] {300, 200}, ImageSize.read(bytes('G', 'I', 'F', '8', '9', 'a', 44, 1, 200, 0, 0, 0)));
    int[] jpeg = {0xFF, 0xD8, 0xFF, 0xE0, 0, 4, 0, 0, 0xFF, 0xC0, 0, 17, 8, 0, 200, 1, 44, 3};
    assertArrayEquals("JPEG", new int[] {300, 200}, ImageSize.read(bytes(jpeg)));
    assertArrayEquals("WEBP lossy", new int[] {300, 200}, ImageSize.read(bytes('R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' ', 0, 0, 0, 0, 0, 0, 0, 0x9d, 1, 0x2a, 44, 1, 200, 0)));
    int[] rotated = {0xFF, 0xD8, 0xFF, 0xE1, 0, 34, 'E', 'x', 'i', 'f', 0, 0, 'I', 'I', 42, 0, 8, 0, 0, 0, 1, 0, 0x12, 0x01, 3, 0, 1, 0, 0, 0, 6, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xC0, 0, 17, 8, 0, 200, 1, 44, 3};
    assertArrayEquals("JPEG turned by EXIF", new int[] {200, 300}, ImageSize.read(bytes(rotated)));
    assertNull(ImageSize.read(bytes('%', 'P', 'D', 'F', '-', '1', '.', '7', 0, 0, 0, 0)));
    assertNull(ImageSize.read(File.createTempFile("empty", ".bin")));
  }

  // --- The upload limit: known before anything is copied or uploaded ---

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull(r);
    return r;
  }

  @After
  public void restoreLimit () {
    SusFiles.maxUploadBytes = 4096L << 20;
  }

  @Test
  public void aFileOverTheLimitIsAFailedBubbleAndTheOthersGoWithoutIt () throws Exception {
    SusEngine.setBackendFactory((url, token) -> token != null ? FakeBackend.resumed() : new FakeBackend(10));
    BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(20_000);
    File dir = Files.createTempDirectory("sus").toFile();
    File big = File.createTempFile("huge", ".mov"), small = File.createTempFile("small", ".txt");
    Files.write(big.toPath(), new byte[2000]);
    Files.write(small.toPath(), new byte[20]);
    TdApi.SetTdlibParameters params = new TdApi.SetTdlibParameters();
    params.databaseDirectory = dir.getAbsolutePath();
    params.filesDirectory = dir.getAbsolutePath();
    Client client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    call(client, params);
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    long chatId = ((TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 10))).chatIds[0];
    SusFiles.maxUploadBytes = 1000;
    TdApi.InputMessageContent small1 = new TdApi.InputMessageDocument(new TdApi.InputDocument(new TdApi.InputFileLocal(small.getPath()), null, false), null);
    TdApi.InputMessageContent big1 = new TdApi.InputMessageDocument(new TdApi.InputDocument(new TdApi.InputFileLocal(big.getPath()), null, false), null);
    TdApi.InputMessageContent bigContent = new TdApi.InputMessageDocument(new TdApi.InputDocument(new TdApi.InputFileGenerated("Большой.mkv", "content://x/1,5000_1", 5000), null, false), null);
    TdApi.Messages sent = (TdApi.Messages) call(client, new TdApi.SendMessageAlbum(chatId, null, null, null, new TdApi.InputMessageContent[] {small1, big1, bigContent}));
    assertEquals("no file vanished", 3, sent.messages.length);
    assertTrue(sent.messages[0].sendingState instanceof TdApi.MessageSendingStatePending);
    assertTrue("the failed bubble is in the answer", sent.messages[1].sendingState instanceof TdApi.MessageSendingStateFailed);
    assertTrue(sent.messages[2].sendingState instanceof TdApi.MessageSendingStateFailed);
    long deadline = System.currentTimeMillis() + 8000;
    List<String> errors = new ArrayList<>();
    boolean delivered = false;
    while (System.currentTimeMillis() < deadline && !(delivered && errors.size() >= 2)) {
      TdApi.Object o = updates.poll(20, TimeUnit.MILLISECONDS);
      if (o instanceof TdApi.UpdateMessageSendFailed) errors.add(((TdApi.UpdateMessageSendFailed) o).error.message);
      if (o instanceof TdApi.UpdateMessageSendSucceeded && ((TdApi.UpdateMessageSendSucceeded) o).oldMessageId == sent.messages[0].id) delivered = true;
      if (o instanceof TdApi.UpdateFileGenerationStart) assertFalse("not copied first", ((TdApi.UpdateFileGenerationStart) o).conversion.startsWith("content://x/1"));
    }
    assertTrue("the small file went", delivered);
    assertEquals(2, errors.size());
    assertTrue(errors.get(0), errors.get(0).contains(big.getName()));
    assertTrue(errors.get(1), errors.get(1).contains("Большой.mkv"));
    assertTrue(errors.get(0), errors.get(0).contains("1000 MB") || errors.get(0).contains("0 MB"));
    call(client, new TdApi.Close());
  }
}
