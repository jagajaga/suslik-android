/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/**
 * TDLib-style integer file ids for gateway files and local files, with their download /
 * upload state. Engine thread only.
 */
// feature: chat.files
final class SusFiles {
  static final class Entry {
    final int id;
    String gatewayId = "";
    String name = "file";
    String mimeType = "application/octet-stream";
    long size;
    String localPath = "";
    boolean downloading, downloaded;
    long downloadedSize;
    boolean uploading, uploaded;
    long uploadedSize;
    int width, height, duration;

    Entry (int id) {
      this.id = id;
    }
  }

  /** Photos handed out that are not on this phone yet; the engine fetches them (see SusEngine.prefetchPhotos). */
  final java.util.LinkedHashSet<Entry> unseenPhotos = new java.util.LinkedHashSet<>();

  static final String MISSING_NOTE = "file no longer available";
  /** The gateway's upload limit (SUSLIK_MAX_UPLOAD_MB, default 4096); it answers 413 above whatever it is set to. */
  static volatile long maxUploadBytes = 4096L << 20;
  private final Map<Integer, Entry> byId = new HashMap<>();
  private final Map<String, Entry> byGateway = new HashMap<>();
  /**
   * File ids are never reused in a process. Telegram X keeps per-id state for the whole process (ImageLoader
   * workers, TdlibFilesManager pending downloads and their last TdApi.File, cancelled files, listeners), as
   * TDLib's ids are stable; but Telegram X closes an unused client and starts a new one (Tdlib pause), and a
   * new engine counting from 1 again handed an old id to a different file, which then took the old file's state.
   */
  private static final java.util.concurrent.atomic.AtomicInteger NEXT_ID = new java.util.concurrent.atomic.AtomicInteger(1);
  private File cacheDir = new File(".");

  void setCacheDir (File dir) {
    cacheDir = dir;
  }

  Entry get (int id) {
    return byId.get(id);
  }

  /** The entry of a gateway attachment, creating it (and noticing a cached copy) on first sight. */
  Entry forAttachment (SusModel.AttachmentInfo a) {
    Entry e = a.fileId != null && !a.fileId.isEmpty() ? byGateway.get(a.fileId) : null;
    if (e == null) {
      e = new Entry(NEXT_ID.getAndIncrement());
      byId.put(e.id, e);
      e.gatewayId = a.fileId == null ? "" : a.fileId;
      if (!e.gatewayId.isEmpty()) byGateway.put(e.gatewayId, e);
      e.uploaded = true;
      e.uploadedSize = a.size;
    }
    e.name = a.name;
    e.mimeType = a.mimeType;
    if (a.size > 0) e.size = a.size;
    e.width = a.width;
    e.height = a.height;
    e.duration = a.duration;
    if (!hasLocal(e)) {
      String local = a.localPath;
      File cached = cachedFile(e);
      if (local != null && new File(local).isFile()) {
        markLocal(e, local);
      } else if (cached != null && cached.isFile() && (e.size == 0 || cached.length() == e.size)) {
        markLocal(e, cached.getPath());
      }
    }
    return e;
  }

  /** A local file this device is about to upload. */
  Entry forLocal (File file, String name, String mimeType) {
    Entry e = new Entry(NEXT_ID.getAndIncrement());
    byId.put(e.id, e);
    e.name = name;
    e.mimeType = mimeType;
    e.size = file.length();
    markLocal(e, file.getAbsolutePath());
    return e;
  }

  /** A file the app is about to write (TDLib "file generation", e.g. a voice recording). */
  Entry forGeneration (String name) {
    Entry e = new Entry(NEXT_ID.getAndIncrement());
    byId.put(e.id, e);
    e.name = name;
    e.localPath = new File(new File(cacheDir, "generated"), e.id + "-" + name).getPath();
    new File(cacheDir, "generated").mkdirs();
    return e;
  }

  /** The file of a send that cannot go (too large, unreadable): only its name and size, for the failed bubble. */
  Entry forUnsendable (String name, String mimeType, long size) {
    Entry e = new Entry(NEXT_ID.getAndIncrement());
    byId.put(e.id, e);
    e.name = name;
    e.mimeType = mimeType;
    e.size = Math.max(0, size);
    return e;
  }

  /** After the cache was cleared: downloaded gateway files must be fetched again. */
  void forgetDownloads () {
    for (Entry e : byId.values()) {
      if (e.downloaded && !e.gatewayId.isEmpty() && !new File(e.localPath).isFile()) {
        e.downloaded = false;
        e.downloadedSize = 0;
        e.localPath = "";
      }
    }
  }

  /**
   * "Delete from cache": the copy under this app's cache goes and the file is downloadable again. A file of a message
   * this phone sent can live elsewhere (the camera's own file): that one stays where it is, the entry only lets go.
   * False when nothing changed.
   */
  boolean deleteCachedCopy (Entry e) {
    if (!hasLocal(e) || e.gatewayId.isEmpty() || e.downloading) return false;
    File copy = new File(e.localPath);
    try {
      if (copy.getCanonicalPath().startsWith(cacheDir.getCanonicalPath() + File.separator)) copy.delete();
    } catch (java.io.IOException ignored) { }
    e.downloaded = false;
    e.downloadedSize = 0;
    e.localPath = "";
    return true;
  }

  /** Whether the entry's local copy is really there (a file this phone sent can be deleted under us). */
  static boolean hasLocal (Entry e) {
    return e.downloaded && !e.localPath.isEmpty() && new File(e.localPath).isFile();
  }

  /** A downloaded entry whose file is gone becomes remote again (downloadable when it has a gateway id). */
  static void dropMissing (Entry e) {
    if (e.downloaded && !hasLocal(e) && !e.downloading) {
      e.downloaded = false;
      e.downloadedSize = 0;
      e.localPath = "";
    }
  }

  File cacheDir () {
    return cacheDir;
  }

  void bindGatewayId (Entry e, String gatewayId) {
    e.gatewayId = gatewayId;
    byGateway.put(gatewayId, e);
  }

  void markLocal (Entry e, String path) {
    e.localPath = path;
    e.downloaded = true;
    e.downloading = false;
    e.size = new File(path).length();
    e.downloadedSize = e.size;
  }

  File cachedFile (Entry e) {
    if (e.gatewayId.isEmpty()) return null;
    String safe = e.name.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_");
    return new File(new File(cacheDir, e.gatewayId), safe.isEmpty() ? "file" : safe);
  }

  TdApi.File td (Entry e) {
    dropMissing(e);
    TdApi.LocalFile local = new TdApi.LocalFile(e.downloaded ? e.localPath : "", !e.gatewayId.isEmpty(), e.downloaded,
      e.downloading, e.downloaded, 0, e.downloaded ? e.size : e.downloadedSize, e.downloaded ? e.size : e.downloadedSize);
    TdApi.RemoteFile remote = new TdApi.RemoteFile(e.gatewayId, e.gatewayId.isEmpty() ? "local-" + e.id : e.gatewayId,
      e.uploading, e.uploaded || !e.gatewayId.isEmpty(), e.uploaded ? e.size : e.uploadedSize);
    return new TdApi.File(e.id, e.size, e.size, local, remote);
  }

  static String kind (String mimeType) {
    String m = mimeType == null ? "" : mimeType.toLowerCase(java.util.Locale.ROOT);
    if (m.equals("image/jpeg") || m.equals("image/png") || m.equals("image/webp") || m.equals("image/gif")) return "photo";
    if (m.startsWith("video/")) return "video";
    if (m.equals("audio/ogg") || m.equals("audio/opus")) return "voice";
    if (m.startsWith("audio/")) return "audio";
    return "document";
  }

  /** TdApi content for a message with an attachment; the text becomes the caption. */
  TdApi.MessageContent content (SusModel.AttachmentInfo a, TdApi.FormattedText caption) {
    return content(a, caption, null);
  }

  /** The same, showing [own] (a file this phone is sending) instead of the attachment's own entry. */
  TdApi.MessageContent content (SusModel.AttachmentInfo a, TdApi.FormattedText caption, Entry own) {
    if (a.missing && own == null) {
      // A small card instead of a broken file: not downloadable, says why.
      Entry gone = new Entry(NEXT_ID.getAndIncrement());
      byId.put(gone.id, gone);
      gone.name = a.name;
      TdApi.File f = new TdApi.File(gone.id, 0, 0, new TdApi.LocalFile("", false, false, false, false, 0, 0, 0), new TdApi.RemoteFile("", "gone-" + gone.id, false, false, 0));
      return new TdApi.MessageDocument(new TdApi.Document(a.name + " — " + MISSING_NOTE, "application/octet-stream", null, null, f), caption);
    }
    Entry e = own != null ? own : forAttachment(a);
    if (own == null && !hasLocal(e) && !e.gatewayId.isEmpty() && "photo".equals(kind(a.mimeType)) && unseenPhotos.add(e)) FileStats.photosRemote.incrementAndGet();
    TdApi.File f = td(e);
    switch (kind(a.mimeType)) {
      case "photo": {
        int w = a.width > 0 ? a.width : 1280, h = a.height > 0 ? a.height : 960;
        TdApi.Photo photo = new TdApi.Photo(false, null, new TdApi.PhotoSize[] {new TdApi.PhotoSize("x", f, w, h, new int[0])});
        return new TdApi.MessagePhoto(photo, null, caption, false, false, false);
      }
      case "video": {
        TdApi.Video video = new TdApi.Video(a.duration, a.width, a.height, a.name, a.mimeType, false, true, null, null, f);
        return new TdApi.MessageVideo(video, new TdApi.AlternativeVideo[0], new TdApi.VideoStoryboard[0], null, 0, caption, false, false, false);
      }
      case "voice":
        return new TdApi.MessageVoiceNote(new TdApi.VoiceNote(a.duration, new byte[0], a.mimeType, null, f), caption, true);
      case "audio":
        return new TdApi.MessageAudio(new TdApi.Audio(a.duration, a.name, "", a.name, a.mimeType, null, null, new TdApi.Thumbnail[0], f), caption);
      default:
        return new TdApi.MessageDocument(new TdApi.Document(a.name, a.mimeType, null, null, f), caption);
    }
  }
}
