package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The owner's report (0.29.1.46714, chat 101): a sent photo became an empty bubble, and the app never fetched it.
 * What Telegram X is told about a sent (and a received) file, from the send through confirmation, catch-up, the
 * source file going away, a new engine in the same process and a cleared cache. The demo server answers like the
 * gateway: attachments carry no path on the phone, files are served by id.
 */
public class SentFilesTest {
  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(20_000);
  private final List<TdApi.Object> seen = new ArrayList<>();
  private File dir, camera;
  private TdApi.SetTdlibParameters params;
  private Client client;
  private long chatId;

  @Before
  public void setUp () throws Exception {
    SusEngine.setBackendFactory((url, token) -> token != null ? FakeBackend.resumed() : new FakeBackend(10));
    dir = Files.createTempDirectory("sus").toFile();
    camera = Files.createTempDirectory("camera").toFile();
    params = new TdApi.SetTdlibParameters();
    params.databaseDirectory = dir.getAbsolutePath();
    params.filesDirectory = dir.getAbsolutePath();
    client = start();
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    TdApi.Chats chats = (TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 10));
    chatId = chats.chatIds[0];
    openChat(client);
  }

  @After
  public void reset () {
    FakeBackend.demoUploadStepMs = 0;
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

  private void openChat (Client c) throws InterruptedException {
    call(c, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    call(c, new TdApi.OpenChat(chatId));
    call(c, new TdApi.GetChatHistory(chatId, 0, 0, 50, false));
  }

  /** Telegram X's client pause: the engine is closed, a new one starts in the same process on the stored session. */
  private Client restart () throws InterruptedException {
    call(client, new TdApi.Close());
    updates.clear();
    seen.clear();
    client = start();
    openChat(client);
    return client;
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
      TdApi.Object o = updates.poll(50, TimeUnit.MILLISECONDS);
      if (o == null) continue;
      seen.add(o);
      if (type.isInstance(o) && match.test((T) o)) return (T) o;
    }
    return null;
  }

  private File cameraShot (String name, int size) throws Exception {
    File f = new File(camera, name);
    byte[] bytes = new byte[size];
    for (int i = 0; i < size; i++) bytes[i] = (byte) (i * 31 + 7);
    Files.write(f.toPath(), bytes);
    return f;
  }

  static TdApi.File fileOf (TdApi.MessageContent c) {
    if (c instanceof TdApi.MessagePhoto) return ((TdApi.MessagePhoto) c).photo.sizes[0].photo;
    if (c instanceof TdApi.MessageVideo) return ((TdApi.MessageVideo) c).video.video;
    if (c instanceof TdApi.MessageVoiceNote) return ((TdApi.MessageVoiceNote) c).voiceNote.voice;
    if (c instanceof TdApi.MessageAudio) return ((TdApi.MessageAudio) c).audio.audio;
    if (c instanceof TdApi.MessageDocument) return ((TdApi.MessageDocument) c).document.document;
    return null;
  }

  /** What Telegram X can draw at once: the file is complete on disk where the File says. */
  private static boolean shownFromDisk (TdApi.File f) {
    return f.local.isDownloadingCompleted && !f.local.path.isEmpty() && new File(f.local.path).isFile() && new File(f.local.path).length() == f.size;
  }

  private TdApi.Message newestWithFile (Client c) throws InterruptedException {
    TdApi.Messages h = (TdApi.Messages) call(c, new TdApi.GetChatHistory(chatId, 0, 0, 50, false));
    for (TdApi.Message m : h.messages) if (fileOf(m.content) != null) return m;
    return null;
  }

  /** Sends like Telegram X's camera / gallery: a generated photo whose original is the camera file. */
  private TdApi.Message sendPhoto (File shot) throws InterruptedException {
    TdApi.InputFile input = new TdApi.InputFileGenerated(shot.getPath(), "#photo#0,,,1", 0);
    TdApi.InputMessagePhoto photo = new TdApi.InputMessagePhoto(new TdApi.InputPhoto(input, null, null, null, 960, 1280), null, false, null, false);
    return (TdApi.Message) call(client, new TdApi.SendMessage(chatId, null, null, null, null, photo));
  }

  private TdApi.Message confirmed (TdApi.Message pending) throws InterruptedException {
    TdApi.UpdateMessageSendSucceeded ok = await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == pending.id, 8000);
    assertNotNull("the send was never confirmed", ok);
    return ok.message;
  }

  /** The sent copy settles in the engine's cache shortly after the upload (a background copy). */
  private void settle () throws InterruptedException {
    Thread.sleep(600);
  }

  private TdApi.File download (Client c, TdApi.File f) throws InterruptedException {
    TdApi.Object r = call(c, new TdApi.DownloadFile(f.id, 1, 0, 0, true));
    assertTrue("download failed: " + r, r instanceof TdApi.File);
    return (TdApi.File) r;
  }

  @Test
  public void sentPhotoShowsFromThePhoneWhileUploadingWithProgress () throws Exception {
    FakeBackend.demoUploadStepMs = 150;
    File shot = cameraShot("20260301_120000.jpg", 977);
    TdApi.Message pending = sendPhoto(shot);
    TdApi.File f = fileOf(pending.content);
    assertTrue(pending.content instanceof TdApi.MessagePhoto);
    assertTrue("drawn from the camera file at once", shownFromDisk(f));
    assertEquals(shot.getAbsolutePath(), f.local.path);
    assertTrue("uploading", f.remote.isUploadingActive);
    assertFalse("not uploaded yet", f.remote.isUploadingCompleted);
    TdApi.UpdateFile half = await(TdApi.UpdateFile.class, u -> u.file.id == f.id && u.file.remote.isUploadingActive && u.file.remote.uploadedSize > 0 && u.file.remote.uploadedSize < f.size, 5000);
    assertNotNull("upload progress for the bubble's own file", half);
    TdApi.Message sent = confirmed(pending);
    TdApi.File after = fileOf(sent.content);
    assertEquals("the confirmed message shows the same file", f.id, after.id);
    assertTrue(shownFromDisk(after));
    assertTrue(after.remote.isUploadingCompleted);
    assertFalse(after.remote.id.isEmpty());
  }

  @Test
  public void sentPhotoKeepsShowingAfterTheCameraFileIsGoneAndAfterARestart () throws Exception {
    File shot = cameraShot("20260301_120000.jpg", 4096);
    byte[] original = Files.readAllBytes(shot.toPath());
    TdApi.Message sent = confirmed(sendPhoto(shot));
    settle();
    // Telegram X drops its private camera shot (or the system cleans a temporary file) after the send.
    assertTrue(shot.delete());
    // Catch-up after coming back, then the chat's history as a reopened chat asks for it.
    SusEngine.setAppInBackground(true);
    SusEngine.setAppInBackground(false);
    TdApi.Message held = newestWithFile(client);
    assertEquals(sent.id, held.id);
    TdApi.File f = fileOf(held.content);
    assertTrue("still drawn from this phone: " + f.local.path, shownFromDisk(f));
    assertArrayEquals(original, Files.readAllBytes(new File(f.local.path).toPath()));

    int before = FakeBackend.demoDownloads.get();
    restart();
    TdApi.File again = fileOf(newestWithFile(client).content);
    assertTrue("after a restart, from the kept copy", shownFromDisk(again));
    assertArrayEquals(original, Files.readAllBytes(new File(again.local.path).toPath()));
    assertEquals("nothing downloaded for a file this phone sent", before, FakeBackend.demoDownloads.get());
  }

  @Test
  public void sentPhotoWithNoCopyLeftIsDownloadable () throws Exception {
    // A message sent before the fix, so no copy was kept; the camera file is gone.
    File shot = cameraShot("20260301_120000.jpg", 3000);
    byte[] original = Files.readAllBytes(shot.toPath());
    confirmed(sendPhoto(shot));
    settle();
    assertTrue(shot.delete());
    call(client, new SusFunctions.Api("POST", "local:clear-cache", null));
    TdApi.File f = fileOf(newestWithFile(client).content);
    assertFalse("not claimed as on the phone", f.local.isDownloadingCompleted);
    assertTrue("Telegram X may download it", f.local.canBeDownloaded);
    assertFalse(f.remote.id.isEmpty());
    TdApi.File got = download(client, f);
    assertTrue(shownFromDisk(got));
    assertArrayEquals(original, Files.readAllBytes(new File(got.local.path).toPath()));

    // After the update (a fresh process) with nothing on the phone: the engine fetches the photo by itself as soon as
    // the chat shows it, without waiting for Telegram X's auto-download, which may decline (data saver while roaming).
    call(client, new SusFunctions.Api("POST", "local:clear-cache", null));
    int before = FakeBackend.demoDownloads.get();
    restart();
    TdApi.File cold = fileOf(newestWithFile(client).content);
    TdApi.UpdateFile done = await(TdApi.UpdateFile.class, u -> u.file.id == cold.id && u.file.local.isDownloadingCompleted, 5000);
    assertNotNull("fetched without anyone asking", done);
    assertEquals(before + 1, FakeBackend.demoDownloads.get());
    assertArrayEquals(original, Files.readAllBytes(new File(done.file.local.path).toPath()));
    assertEquals("asked again: the same copy, no second download", done.file.local.path, download(client, cold).local.path);
    assertEquals(before + 1, FakeBackend.demoDownloads.get());
  }

  @Test
  public void sentPhotoWhoseOriginalVanishedBeforeItWasKeptComesFromTheServer () throws Exception {
    // Owner's report (roaming, Telegram X's auto-download off): a sent screenshot stayed a blank bubble. Its original
    // was a temporary file gone before the copy was kept, and no one fetched the photo: the engine's own fetch skipped
    // photos this phone sent. Now the bubble gets the server's copy by itself, without a restart or a tap.
    FakeBackend.demoUploadStepMs = 150;
    File shot = cameraShot("Screenshot_20260302_090000_Example.jpg", 5000);
    byte[] original = Files.readAllBytes(shot.toPath());
    int before = FakeBackend.demoDownloads.get();
    TdApi.Message pending = sendPhoto(shot);
    TdApi.File f = fileOf(pending.content);
    assertNotNull(await(TdApi.UpdateFile.class, u -> u.file.id == f.id && u.file.remote.uploadedSize > 0, 5000));
    assertTrue(shot.delete()); // the temporary original goes while the upload is still running
    confirmed(pending);
    TdApi.UpdateFile drawn = await(TdApi.UpdateFile.class, u -> u.file.id == f.id && u.file.local.isDownloadingCompleted
      && !u.file.local.path.equals(shot.getAbsolutePath()) && new File(u.file.local.path).isFile(), 5000);
    assertNotNull("the bubble got the photo back from the server", drawn);
    assertArrayEquals(original, Files.readAllBytes(new File(drawn.file.local.path).toPath()));
    assertEquals(before + 1, FakeBackend.demoDownloads.get());
    TdApi.File shown = fileOf(newestWithFile(client).content);
    assertTrue("the chat shows it from disk", shownFromDisk(shown));
  }

  @Test
  public void aPastedPictureSentWithACaptionStaysOnThePhoneThroughTheServersEcho () throws Exception {
    // Owner's report (0.29.2.66773, chat 102): a pasted screenshot sent with the caption "1234A" became a tall empty
    // bubble. ui/SusPaste copies the clip into the app's cache (cache/pasted/<uuid>/<name>), the preview sends it as
    // Telegram X does a gallery photo (generated, "#photo#<rotation>,,,<modified>", a generated thumbnail, the size
    // Telegram X scales it to), and the server's copy of the message replaces the sending one.
    File pastedDir = new File(new File(camera, "pasted"), "5d0c6f4e-2f0a-4f43-9a52-1b0c7d1e2a3b");
    assertTrue(pastedDir.mkdirs());
    File pasted = new File(pastedDir, "Screenshot_20260303_100000_Shop.jpg");
    byte[] bytes = new byte[50_865];
    for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) (i * 7 + 3);
    Files.write(pasted.toPath(), bytes);
    int relinked = FileStats.sentRelinked.get(), missing = FileStats.sentRelinkMissing.get(), remote = FileStats.photosRemote.get();
    int downloads = FakeBackend.demoDownloads.get();

    TdApi.InputFileGenerated input = new TdApi.InputFileGenerated(pasted.getPath(), "#photo#0,,," + pasted.lastModified(), 0);
    TdApi.InputThumbnail thumb = new TdApi.InputThumbnail(new TdApi.InputFileGenerated(pasted.getPath(), "#thumb#0,,," + pasted.lastModified() + ",l:90", 0), 44, 90);
    TdApi.InputMessagePhoto in = new TdApi.InputMessagePhoto(new TdApi.InputPhoto(input, thumb, null, null, 620, 1280),
      new TdApi.FormattedText("1234A", new TdApi.TextEntity[0]), false, null, false);
    TdApi.Message pending = (TdApi.Message) call(client, new TdApi.SendMessage(chatId, null, null, null, null, in));
    TdApi.File f = fileOf(pending.content);
    assertTrue("the sending bubble draws the pasted copy", shownFromDisk(f));
    TdApi.PhotoSize size = ((TdApi.MessagePhoto) pending.content).photo.sizes[0];
    assertEquals(620, size.width);
    assertEquals(1280, size.height);

    TdApi.Message sent = confirmed(pending);
    TdApi.File after = fileOf(sent.content);
    assertEquals("the server's message keeps the bubble's file", f.id, after.id);
    assertTrue("on the phone at confirmation: " + after.local.path, shownFromDisk(after));
    assertEquals("1234A", ((TdApi.MessagePhoto) sent.content).caption.text);
    assertEquals(relinked + 1, FileStats.sentRelinked.get());
    assertEquals(missing, FileStats.sentRelinkMissing.get());

    // The copy kept under the server's id takes over; every state the bubble is told stays on the phone.
    TdApi.UpdateFile kept = await(TdApi.UpdateFile.class, u -> u.file.id == f.id && !u.file.local.path.equals(pasted.getAbsolutePath()), 5000);
    assertNotNull("the kept copy reaches the bubble", kept);
    for (TdApi.Object o : seen) {
      if (o instanceof TdApi.UpdateFile && ((TdApi.UpdateFile) o).file.id == f.id) {
        TdApi.File u = ((TdApi.UpdateFile) o).file;
        assertTrue("an update of the sent picture is not on the phone: " + u.local.path, u.local.isDownloadingCompleted && new File(u.local.path).isFile());
      }
    }
    assertArrayEquals(bytes, Files.readAllBytes(new File(kept.file.local.path).toPath()));
    // The pasted copy goes (cache cleaned after a week); the chat reopened and after a restart: from the kept copy.
    assertTrue(pasted.delete());
    TdApi.File held = fileOf(newestWithFile(client).content);
    assertTrue(shownFromDisk(held));
    restart();
    TdApi.File again = fileOf(newestWithFile(client).content);
    assertTrue("after a restart, from the kept copy", shownFromDisk(again));
    assertArrayEquals(bytes, Files.readAllBytes(new File(again.local.path).toPath()));
    assertEquals("nothing fetched for a picture this phone sent", downloads, FakeBackend.demoDownloads.get());
    assertEquals(remote, FileStats.photosRemote.get());
    String json = FileStats.json();
    for (String key : new String[] {"sentRelinked", "sentRelinkMissing", "photoShown", "photoNotReady", "photoNotReadyWhy", "imgReadOk", "imgReadFailed", "imgFailWhy", "imgReadsPending", "imgReadOldestMs"}) {
      assertTrue(key + " in the report", json.contains("\"" + key + "\":"));
    }
  }

  /** The header of a JPEG of [w]x[h] pixels with EXIF [orientation] (what ImageSize reads), then filler. */
  static byte[] jpegHeader (int w, int h, int orientation, int size) {
    java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
    o.write(0xFF); o.write(0xD8);
    // APP1 Exif, big-endian TIFF, one IFD entry: Orientation (0x0112), SHORT, 1, value.
    byte[] exif = {'E', 'x', 'i', 'f', 0, 0, 'M', 'M', 0, 42, 0, 0, 0, 8, 0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) orientation, 0, 0, 0, 0, 0, 0};
    o.write(0xFF); o.write(0xE1); o.write((exif.length + 2) >> 8); o.write((exif.length + 2) & 0xFF); o.write(exif, 0, exif.length);
    // SOF0: precision, height, width, 3 components.
    byte[] sof = {8, (byte) (h >> 8), (byte) h, (byte) (w >> 8), (byte) w, 3, 1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1};
    o.write(0xFF); o.write(0xC0); o.write(0); o.write(sof.length + 2); o.write(sof, 0, sof.length);
    byte[] all = java.util.Arrays.copyOf(o.toByteArray(), Math.max(size, o.size()));
    for (int i = o.size(); i < all.length; i++) all[i] = (byte) (i * 13 + 5);
    return all;
  }

  @Test
  public void aSentOriginalTellsItsOwnSizeNotTelegramXsCompressedOne () throws Exception {
    // Owner's report (chat 103 msg 4): a phone screenshot, 1500x3000, went as it is, but the gateway (and so the
    // Mac and the bubble) were told 640x1280, the size of the copy Telegram X would have compressed it to.
    File pastedDir = new File(new File(camera, "pasted"), "a1b2c3d4");
    assertTrue(pastedDir.mkdirs());
    File shot = new File(pastedDir, "Screenshot_20260304_110000_Telegram Beta.jpg");
    Files.write(shot.toPath(), jpegHeader(1500, 3000, 0, 40_000));
    TdApi.InputFileGenerated input = new TdApi.InputFileGenerated(shot.getPath(), "#photo#0,,," + shot.lastModified(), 0);
    TdApi.InputMessagePhoto in = new TdApi.InputMessagePhoto(new TdApi.InputPhoto(input, null, null, null, 640, 1280), null, false, null, false);
    TdApi.Message pending = (TdApi.Message) call(client, new TdApi.SendMessage(chatId, null, null, null, null, in));
    TdApi.PhotoSize size = ((TdApi.MessagePhoto) pending.content).photo.sizes[0];
    assertEquals(1500, size.width);
    assertEquals(3000, size.height);
    TdApi.Message sent = confirmed(pending);
    TdApi.PhotoSize echoed = ((TdApi.MessagePhoto) sent.content).photo.sizes[0];
    assertEquals("the server keeps the file's own size", 1500, echoed.width);
    assertEquals(3000, echoed.height);

    // A camera photo stored sideways (EXIF 6) is told as it is shown.
    File cam = new File(camera, "20260305_120000.jpg");
    Files.write(cam.toPath(), jpegHeader(3056, 2296, 6, 30_000));
    TdApi.InputMessagePhoto in2 = new TdApi.InputMessagePhoto(new TdApi.InputPhoto(new TdApi.InputFileGenerated(cam.getPath(), "#photo#0,,,1", 0), null, null, null, 961, 1280), null, false, null, false);
    TdApi.Message pending2 = (TdApi.Message) call(client, new TdApi.SendMessage(chatId, null, null, null, null, in2));
    TdApi.PhotoSize size2 = ((TdApi.MessagePhoto) pending2.content).photo.sizes[0];
    assertEquals(2296, size2.width);
    assertEquals(3056, size2.height);
  }

  @Test
  public void theRenderersPictureReadsAreReported () {
    Object token = new Object();
    int failed = FileStats.imgReadFailed.get();
    FileStats.imageReadStarted(token);
    assertTrue(FileStats.json().contains("\"imgReadsPending\":1"));
    FileStats.imageReadEnded(token, false, "undecodable 1500x3000 image/jpeg 508650B");
    assertEquals(failed + 1, FileStats.imgReadFailed.get());
    assertTrue(FileStats.json().contains("\"imgReadsPending\":0"));
    assertTrue(FileStats.json().contains("\"imgFailWhy\":\"undecodable 1500x3000 image/jpeg 508650B\""));
    FileStats.photoRequest(false, "file not loaded, downloadable, uploaded, own");
    assertTrue(FileStats.json().contains("\"photoNotReadyWhy\":\"file not loaded, downloadable, uploaded, own\""));
  }

  @Test
  public void aNewEngineInTheSameProcessNeverReusesAFileId () throws Exception {
    Set<Integer> first = new HashSet<>();
    first.add(fileOf(confirmed(sendPhoto(cameraShot("a.jpg", 100))).content).id);
    first.add(fileOf(confirmed(sendPhoto(cameraShot("b.jpg", 100))).content).id);
    restart();
    TdApi.File old = fileOf(newestWithFile(client).content);
    assertFalse("an old id handed to a file again takes Telegram X's state of the other file", first.contains(old.id));
    TdApi.File fresh = fileOf(confirmed(sendPhoto(cameraShot("c.jpg", 100))).content);
    assertFalse(first.contains(fresh.id));
    // Unknown (old) ids are not some other file now.
    for (int id : first) assertTrue(call(client, new TdApi.GetFile(id)) instanceof TdApi.Error);
  }

  @Test
  public void receivedPhotoIsDownloadedAndDrawn () throws Exception {
    File bot = cameraShot("bot.jpg", 2500);
    byte[] original = Files.readAllBytes(bot.toPath());
    TdApi.Chat chat = (TdApi.Chat) call(client, new TdApi.GetChat(chatId));
    assertTrue(FakeBackend.demoBotPhoto(chat.title, bot, 1280, 960));
    TdApi.UpdateNewMessage got = await(TdApi.UpdateNewMessage.class, u -> u.message.chatId == chatId && !u.message.isOutgoing && u.message.content instanceof TdApi.MessagePhoto, 5000);
    assertNotNull(got);
    TdApi.File f = fileOf(got.message.content);
    assertFalse(f.local.isDownloadingCompleted);
    assertTrue(f.local.canBeDownloaded);
    TdApi.UpdateFile fetched = await(TdApi.UpdateFile.class, u -> u.file.id == f.id && u.file.local.isDownloadingCompleted, 5000);
    assertNotNull("a received photo is fetched without a DownloadFile", fetched);
    assertTrue(shownFromDisk(fetched.file));
    TdApi.Photo photo = ((TdApi.MessagePhoto) got.message.content).photo;
    assertEquals(1280, photo.sizes[0].width);
    assertEquals(960, photo.sizes[0].height);
    TdApi.File done = download(client, f);
    assertTrue(shownFromDisk(done));
    assertArrayEquals(original, Files.readAllBytes(new File(done.local.path).toPath()));
    assertNotNull("the bubble hears the download finish", await(TdApi.UpdateFile.class, u -> u.file.id == f.id && u.file.local.isDownloadingCompleted, 3000));
  }

  @Test
  public void videosVoiceNotesAndFilesAreKeptLikePhotos () throws Exception {
    TdApi.InputMessageContent[] inputs = {
      new TdApi.InputMessageVideo(new TdApi.InputVideo(new TdApi.InputFileLocal(cameraShot("VID_1.mp4", 5000).getPath()), null, null, 0, new int[0], 3, 640, 480, true), null, false, null, false),
      new TdApi.InputMessageVoiceNote(new TdApi.InputVoiceNote(new TdApi.InputFileGenerated(cameraShot("rec", 800).getPath(), "#voice#", 0), 2, new byte[0]), null, null),
      new TdApi.InputMessageDocument(new TdApi.InputDocument(new TdApi.InputFileLocal(cameraShot("report.pdf", 1200).getPath()), null, false), null),
    };
    List<Integer> sentIds = new ArrayList<>();
    for (TdApi.InputMessageContent input : inputs) {
      TdApi.Message pending = (TdApi.Message) call(client, new TdApi.SendMessage(chatId, null, null, null, null, input));
      assertTrue(shownFromDisk(fileOf(pending.content)));
      TdApi.Message sent = confirmed(pending);
      assertEquals(fileOf(pending.content).id, fileOf(sent.content).id);
      sentIds.add((int) (sent.id >> TdFactory.MESSAGE_ID_SHIFT));
      Thread.sleep(1200); // the demo bot's reply takes the next id; let it land first
    }
    settle();
    for (File f : camera.listFiles()) assertTrue(f.delete());
    restart();
    TdApi.Messages h = (TdApi.Messages) call(client, new TdApi.GetChatHistory(chatId, 0, 0, 50, false));
    int kinds = 0;
    for (TdApi.Message m : h.messages) {
      TdApi.File f = fileOf(m.content);
      if (f == null || !m.isOutgoing) continue;
      assertTrue(m.content.getClass().getSimpleName() + " kept on the phone", shownFromDisk(f));
      kinds++;
    }
    assertEquals(3, kinds);
  }

  @Test
  public void aContentUriPickIsMadeByTelegramXThenUploadedAndShown () throws Exception {
    // A gallery / screenshot share or the system photo picker without storage permission: Telegram X passes the
    // content:// URI, which this process cannot open as a file.
    String uri = "content://media/external/images/media/1000042";
    TdApi.InputMessagePhoto in = new TdApi.InputMessagePhoto(new TdApi.InputPhoto(new TdApi.InputFileGenerated(uri, "#photo#0,,,1", 0), null, null, null, 620, 1280), null, false, null, false);
    TdApi.Object answer = call(client, new TdApi.SendMessage(chatId, null, null, null, null, in));
    assertTrue("the bubble shows at once: " + answer, answer instanceof TdApi.Message);
    TdApi.Message pending = (TdApi.Message) answer;
    assertTrue(pending.content instanceof TdApi.MessagePhoto);
    assertEquals(620, ((TdApi.MessagePhoto) pending.content).photo.sizes[0].width);
    TdApi.UpdateFileGenerationStart gen = await(TdApi.UpdateFileGenerationStart.class, u -> uri.equals(u.originalPath), 3000);
    assertNotNull("Telegram X is asked to make the file", gen);
    assertEquals("#photo#0,,,1", gen.conversion);
    // Telegram X's generator writes the compressed photo where the engine said.
    byte[] jpeg = new byte[2048];
    for (int i = 0; i < jpeg.length; i++) jpeg[i] = (byte) (i * 13);
    new File(gen.destinationPath).getParentFile().mkdirs();
    Files.write(new File(gen.destinationPath).toPath(), jpeg);
    call(client, new TdApi.FinishFileGeneration(gen.generationId, null));
    TdApi.Message sent = confirmed(pending);
    TdApi.File f = fileOf(sent.content);
    assertEquals(fileOf(pending.content).id, f.id);
    assertTrue("drawn from the generated file", shownFromDisk(f));
    assertArrayEquals(jpeg, Files.readAllBytes(new File(f.local.path).toPath()));
    assertTrue(f.remote.isUploadingCompleted);
    settle();
    restart();
    assertTrue("kept after a restart", shownFromDisk(fileOf(newestWithFile(client).content)));
  }

  @Test
  public void aFailedContentUriPickShowsAsAFailedSend () throws Exception {
    String uri = "content://com.android.providers.media.documents/document/image%3A77";
    TdApi.InputMessagePhoto in = new TdApi.InputMessagePhoto(new TdApi.InputPhoto(new TdApi.InputFileGenerated(uri, "#photo#0", 0), null, null, null, 100, 100), null, false, null, false);
    TdApi.Message pending = (TdApi.Message) call(client, new TdApi.SendMessage(chatId, null, null, null, null, in));
    TdApi.UpdateFileGenerationStart gen = await(TdApi.UpdateFileGenerationStart.class, u -> uri.equals(u.originalPath), 3000);
    assertNotNull(gen);
    call(client, new TdApi.FinishFileGeneration(gen.generationId, new TdApi.Error(400, "Permission denied")));
    assertNotNull("failed, with Resend", await(TdApi.UpdateMessageSendFailed.class, u -> u.oldMessageId == pending.id, 3000));
  }

  @Test
  public void aFileWhoseCopyVanishedIsOfferedForDownloadNotAsOnThePhone () {
    SusFiles files = new SusFiles();
    SusModel.AttachmentInfo a = new SusModel.AttachmentInfo();
    a.fileId = "wJl";
    a.name = "p.jpg";
    a.mimeType = "image/jpeg";
    a.size = 3;
    SusFiles.Entry e = files.forAttachment(a);
    files.markLocal(e, "/nonexistent/p.jpg");
    TdApi.File f = files.td(e);
    assertFalse(f.local.isDownloadingCompleted);
    assertEquals("", f.local.path);
    assertTrue(f.local.canBeDownloaded);
    assertEquals("wJl", f.remote.id);
  }
}
