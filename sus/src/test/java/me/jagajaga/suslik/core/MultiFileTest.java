package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** A reply with several files shows every file as a real attachment, not a list of names. */
public class MultiFileTest {
  private static SusModel.AttachmentInfo att (String id, String name, String mime) {
    SusModel.AttachmentInfo a = new SusModel.AttachmentInfo();
    a.fileId = id;
    a.name = name;
    a.mimeType = mime;
    a.size = 1234;
    return a;
  }

  private static SusModel.MessageInfo reply (SusModel.AttachmentInfo... atts) {
    SusModel.MessageInfo m = new SusModel.MessageInfo(7, 42, true, "Here are the **files**", 1000);
    for (SusModel.AttachmentInfo a : atts) m.attachments.add(a);
    return m;
  }

  private static String caption (TdApi.MessageContent c) {
    if (c instanceof TdApi.MessageDocument) return ((TdApi.MessageDocument) c).caption.text;
    if (c instanceof TdApi.MessagePhoto) return ((TdApi.MessagePhoto) c).caption.text;
    if (c instanceof TdApi.MessageVideo) return ((TdApi.MessageVideo) c).caption.text;
    if (c instanceof TdApi.MessageAudio) return ((TdApi.MessageAudio) c).caption.text;
    if (c instanceof TdApi.MessageVoiceNote) return ((TdApi.MessageVoiceNote) c).caption.text;
    throw new AssertionError("not a file message: " + c);
  }

  private static String fileName (TdApi.MessageContent c) {
    if (c instanceof TdApi.MessageDocument) return ((TdApi.MessageDocument) c).document.fileName;
    return "(media)";
  }

  @Test
  public void everyFileIsItsOwnPartWithTheTextOnTheLast () {
    SusFiles files = new SusFiles();
    List<TdApi.Message> parts = TdFactory.messages(reply(att("a", "report.pdf", "application/pdf"), att("b", "data.csv", "text/csv"), att("c", "notes.txt", "text/plain")), files);
    assertEquals(3, parts.size());
    long base = TdFactory.toTdMessageId(7);
    for (int i = 0; i < 3; i++) {
      TdApi.Message p = parts.get(i);
      assertEquals(base + i, p.id);
      assertEquals(base, p.mediaAlbumId);
      assertTrue(p.content instanceof TdApi.MessageDocument);
      assertEquals(TdFactory.toGatewayMessageId(p.id), 7);
    }
    assertEquals("report.pdf", fileName(parts.get(0).content));
    assertEquals("notes.txt", fileName(parts.get(2).content));
    assertEquals("", caption(parts.get(0).content));
    assertEquals("", caption(parts.get(1).content));
    assertEquals("Here are the files", caption(parts.get(2).content));
    for (TdApi.Message p : parts) assertTrue("no file-name lines", !caption(p.content).contains("📎"));
    assertEquals("the chat shows the part with the text", base + 2, TdFactory.message(reply(att("a", "report.pdf", "application/pdf"), att("b", "data.csv", "text/csv"), att("c", "notes.txt", "text/plain")), files).id);
  }

  @Test
  public void photosAndFilesOfOneMessageAreOneBubbleWithThePicturesOnTop () {
    SusFiles files = new SusFiles();
    List<TdApi.Message> parts = TdFactory.messages(reply(att("a", "p.jpg", "image/jpeg"), att("b", "q.png", "image/png")), files);
    assertEquals(TdFactory.toTdMessageId(7), parts.get(1).mediaAlbumId);
    parts = TdFactory.messages(reply(att("a", "r.pdf", "application/pdf"), att("b", "p.jpg", "image/jpeg"), att("c", "s.mp3", "audio/mpeg"), att("d", "v.mp4", "video/mp4"), att("e", "n.ogg", "audio/ogg")), files);
    assertEquals(5, parts.size());
    long album = parts.get(0).mediaAlbumId;
    assertTrue(album != 0);
    for (TdApi.Message p : parts) assertEquals("every part in the one bubble", album, p.mediaAlbumId);
    assertTrue("the picture on top", parts.get(0).content instanceof TdApi.MessagePhoto);
    assertTrue("then the video", parts.get(1).content instanceof TdApi.MessageVideo);
    assertEquals("then the files in their order", "r.pdf", fileName(parts.get(2).content));
    assertEquals("Here are the files", caption(parts.get(4).content));
    assertEquals("", caption(parts.get(0).content));
    for (int i = 0; i < 5; i++) assertEquals(TdFactory.toTdMessageId(7) + i, parts.get(i).id);
  }

  @Test
  public void oneFileOrNoneIsStillOneMessage () {
    SusFiles files = new SusFiles();
    assertEquals(1, TdFactory.messages(reply(att("a", "report.pdf", "application/pdf")), files).size());
    assertEquals(1, TdFactory.messages(reply(), files).size());
    assertEquals(TdFactory.toTdMessageId(7), TdFactory.messages(reply(), files).get(0).id);
  }

  @Test
  public void readMarkerCoversEveryPartAndPendingIdsNeverCollide () {
    long base = TdFactory.toTdMessageId(7);
    assertTrue(TdFactory.readUpToTdId(7) >= base + 100);
    assertTrue(TdFactory.readUpToTdId(7) < TdFactory.toTdMessageId(8));
    assertTrue(base + TdFactory.PENDING_ID_BASE + 1 > TdFactory.readUpToTdId(7));
    assertEquals(0, TdFactory.readUpToTdId(0));
  }
}
