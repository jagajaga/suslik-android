/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui;

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;
import android.widget.Toast;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.U;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.tool.UI;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

import me.jagajaga.suslik.core.SusFunctions;

/**
 * Messages to other apps: share text (the original Markdown) or the real files with their types
 * (one or many: a whole album), open a file with another app, save files to Downloads / Gallery,
 * export a chat. Files not on the device yet are downloaded first.
 */
// feature: chat.files
public final class SusShare {
  private SusShare () { }

  /** A file of a message, as the user knows it. */
  static final class Item {
    final TdApi.File file;
    final String mime;
    final String name;

    Item (TdApi.File file, String mime, String name) {
      this.file = file;
      this.mime = mime == null || mime.isEmpty() ? "application/octet-stream" : mime;
      this.name = name;
    }
  }

  static Item itemOf (TdApi.MessageContent c) {
    if (c instanceof TdApi.MessageDocument) {
      TdApi.Document d = ((TdApi.MessageDocument) c).document;
      return new Item(d.document, d.mimeType, d.fileName);
    }
    if (c instanceof TdApi.MessagePhoto) {
      TdApi.PhotoSize[] sizes = ((TdApi.MessagePhoto) c).photo.sizes;
      return sizes.length > 0 ? new Item(sizes[sizes.length - 1].photo, "image/jpeg", null) : null;
    }
    if (c instanceof TdApi.MessageVideo) {
      TdApi.Video v = ((TdApi.MessageVideo) c).video;
      return new Item(v.video, v.mimeType, v.fileName);
    }
    if (c instanceof TdApi.MessageVoiceNote) {
      TdApi.VoiceNote v = ((TdApi.MessageVoiceNote) c).voiceNote;
      return new Item(v.voice, v.mimeType, null);
    }
    if (c instanceof TdApi.MessageAudio) {
      TdApi.Audio a = ((TdApi.MessageAudio) c).audio;
      return new Item(a.audio, a.mimeType, a.fileName);
    }
    return null;
  }

  /** The visible text or caption of a message (no Markdown markers). */
  public static TdApi.FormattedText formattedOf (TdApi.MessageContent c) {
    if (c instanceof TdApi.MessageText) return ((TdApi.MessageText) c).text;
    if (c instanceof TdApi.MessageDocument) return ((TdApi.MessageDocument) c).caption;
    if (c instanceof TdApi.MessagePhoto) return ((TdApi.MessagePhoto) c).caption;
    if (c instanceof TdApi.MessageVideo) return ((TdApi.MessageVideo) c).caption;
    if (c instanceof TdApi.MessageVoiceNote) return ((TdApi.MessageVoiceNote) c).caption;
    if (c instanceof TdApi.MessageAudio) return ((TdApi.MessageAudio) c).caption;
    return null;
  }

  public static boolean hasText (TdApi.Message[] messages) {
    for (TdApi.Message m : messages) {
      TdApi.FormattedText t = formattedOf(m.content);
      if (t != null && t.text != null && !t.text.trim().isEmpty()) return true;
    }
    return false;
  }

  public static boolean hasFiles (TdApi.Message[] messages) {
    for (TdApi.Message m : messages) if (itemOf(m.content) != null) return true;
    return false;
  }

  private interface Ready {
    void onReady (List<File> files, List<Item> items);
  }

  /** Downloads whatever is missing (in order), then hands over the local files. Main thread. */
  private static void ensureDownloaded (ViewController<?> c, List<Item> items, Ready ready) {
    List<File> files = new ArrayList<>();
    downloadNext(c, items, 0, files, ready, false);
  }

  private static void downloadNext (ViewController<?> c, List<Item> items, int i, List<File> out, Ready ready, boolean toasted) {
    if (c.isDestroyed()) return;
    if (i >= items.size()) {
      ready.onReady(out, items);
      return;
    }
    TdApi.File f = items.get(i).file;
    if (f.local != null && f.local.isDownloadingCompleted && new File(f.local.path).isFile()) {
      out.add(new File(f.local.path));
      downloadNext(c, items, i + 1, out, ready, toasted);
      return;
    }
    if (!toasted) UI.showToast(SusStrings.get(SusStrings.DOWNLOADING), Toast.LENGTH_SHORT);
    c.tdlib().client().send(new TdApi.DownloadFile(f.id, 1, 0, 0, true), r -> UI.post(() -> {
      if (r instanceof TdApi.File && ((TdApi.File) r).local.isDownloadingCompleted) {
        out.add(new File(((TdApi.File) r).local.path));
        downloadNext(c, items, i + 1, out, ready, true);
      } else if (r instanceof TdApi.Error) {
        UI.showToast(me.jagajaga.suslik.core.PlainReason.of(r, null), Toast.LENGTH_LONG);
      }
    }));
  }

  private static List<Item> itemsOf (TdApi.Message[] messages) {
    List<Item> items = new ArrayList<>();
    for (TdApi.Message m : messages) {
      Item it = itemOf(m.content);
      if (it != null) items.add(it);
    }
    return items;
  }

  private static long[] idsOf (TdApi.Message[] messages) {
    long[] ids = new long[messages.length];
    for (int i = 0; i < messages.length; i++) ids[i] = messages[i].id;
    return ids;
  }

  /** The messages' original Markdown (as plain text), or their visible text if unavailable. */
  static void markdownOf (ViewController<?> c, TdApi.Message[] messages, java.util.function.Consumer<String> result) {
    if (messages.length == 0) {
      result.accept("");
      return;
    }
    c.tdlib().client().send(new SusFunctions.GetMessageMarkdown(messages[0].chatId, idsOf(messages)), r -> UI.post(() -> {
      String text = r instanceof TdApi.Text ? ((TdApi.Text) r).text : "";
      if (text.isEmpty()) {
        StringBuilder b = new StringBuilder();
        for (TdApi.Message m : messages) {
          TdApi.FormattedText t = formattedOf(m.content);
          if (t == null || t.text == null || t.text.trim().isEmpty()) continue;
          if (b.length() > 0) b.append("\n\n");
          b.append(t.text.trim());
        }
        text = b.toString();
      }
      result.accept(text);
    }));
  }

  /** Share one or many messages: their files (all of an album) with the text, or just the text. */
  public static void share (ViewController<?> c, TdApi.Message[] messages) {
    if (messages == null || messages.length == 0) return;
    List<Item> items = itemsOf(messages);
    markdownOf(c, messages, markdown -> {
      String text = me.jagajaga.suslik.core.Markdown.withoutDrawings(markdown); // another app shows no drawing: its title
      if (items.isEmpty()) {
        if (text.isEmpty()) return;
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TEXT, text);
        startChooser(c, intent);
        return;
      }
      ensureDownloaded(c, items, (files, its) -> shareFiles(c, files, its, text));
    });
  }

  private static void startChooser (ViewController<?> c, Intent intent) {
    try {
      c.context().startActivity(Intent.createChooser(intent, SusStrings.get(SusStrings.SHARE)));
    } catch (ActivityNotFoundException e) {
      UI.showToast(me.jagajaga.suslik.core.PlainReason.of(e), Toast.LENGTH_LONG);
    }
  }

  /** Copies under files/media/share (exposed by the FileProvider), named as the user knows them. */
  private static List<Uri> shareableCopies (ViewController<?> c, List<File> files, List<Item> items) {
    File dir = new File(c.context().getFilesDir(), "media/share");
    dir.mkdirs();
    File[] old = dir.listFiles();
    if (old != null) for (File f : old) f.delete();
    List<Uri> uris = new ArrayList<>();
    for (int i = 0; i < files.size(); i++) {
      File file = files.get(i);
      String name = displayName(file, items.get(i));
      File copy = new File(dir, uniqueName(dir, name));
      try {
        java.nio.file.Files.copy(file.toPath(), copy.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
      } catch (Exception e) {
        UI.showToast(me.jagajaga.suslik.core.PlainReason.of(e), Toast.LENGTH_LONG);
        return null;
      }
      Uri uri = U.contentUriFromFile(copy);
      if (uri == null) return null;
      uris.add(uri);
    }
    return uris;
  }

  private static String displayName (File file, Item item) {
    String name = item.name != null && !item.name.trim().isEmpty() ? item.name.trim() : file.getName();
    name = name.replace('/', '_');
    if (!name.contains(".")) {
      String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(item.mime);
      if (ext != null) name += "." + ext;
    }
    return name;
  }

  private static String uniqueName (File dir, String name) {
    if (!new File(dir, name).exists()) return name;
    int dot = name.lastIndexOf('.');
    String base = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
    for (int i = 2; ; i++) {
      String n = base + " (" + i + ")" + ext;
      if (!new File(dir, n).exists()) return n;
    }
  }

  private static String commonMime (List<Item> items) {
    String first = items.get(0).mime;
    boolean same = true, sameTop = true;
    String top = first.contains("/") ? first.substring(0, first.indexOf('/')) : first;
    for (Item it : items) {
      same &= it.mime.equals(first);
      sameTop &= it.mime.startsWith(top + "/");
    }
    return same ? first : sameTop ? top + "/*" : "*/*";
  }

  private static void shareFiles (ViewController<?> c, List<File> files, List<Item> items, String caption) {
    List<Uri> uris = shareableCopies(c, files, items);
    if (uris == null || uris.isEmpty()) return;
    Intent intent;
    if (uris.size() == 1) {
      intent = new Intent(Intent.ACTION_SEND);
      intent.putExtra(Intent.EXTRA_STREAM, uris.get(0));
    } else {
      intent = new Intent(Intent.ACTION_SEND_MULTIPLE);
      intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, new ArrayList<>(uris));
    }
    intent.setType(commonMime(items));
    if (caption != null && !caption.trim().isEmpty()) intent.putExtra(Intent.EXTRA_TEXT, caption);
    ClipData clip = ClipData.newRawUri(null, uris.get(0));
    for (int i = 1; i < uris.size(); i++) clip.addItem(new ClipData.Item(uris.get(i)));
    intent.setClipData(clip);
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    startChooser(c, intent);
  }

  /** The files of these messages (one per message: the Files screen's selection), without their text, in one share. */
  public static void shareFilesOf (ViewController<?> c, TdApi.Message[] messages, List<File> extra, List<String> extraNames) {
    List<Item> items = itemsOf(messages);
    if (items.isEmpty() && extra.isEmpty()) return;
    ensureDownloaded(c, items, (files, its) -> {
      addExtra(files, its, extra, extraNames);
      android.util.Log.i("Suslik", "files share " + files.size());
      shareFiles(c, files, its, null);
    });
  }

  /**
   * One .zip of these messages' files (Files screen, owner: "select multiple and share or zip"): downloads
   * what is missing, zips off the main thread (names never collide: FileList.zipNames), then offers Share or Save.
   */
  public static void zipFilesOf (ViewController<?> c, TdApi.Message[] messages, List<File> extra, List<String> extraNames) {
    List<Item> items = itemsOf(messages);
    if (items.isEmpty() && extra.isEmpty()) return;
    ensureDownloaded(c, items, (files, its) -> {
      addExtra(files, its, extra, extraNames);
      List<String> names = new ArrayList<>();
      for (int i = 0; i < files.size(); i++) names.add(displayName(files.get(i), its.get(i)));
      List<String> entries = me.jagajaga.suslik.core.FileList.zipNames(names);
      File dir = new File(c.context().getFilesDir(), "media/share");
      dir.mkdirs();
      File[] old = dir.listFiles();
      if (old != null) for (File f : old) f.delete();
      String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd HH.mm", java.util.Locale.ROOT).format(new java.util.Date());
      File zip = new File(dir, "Suslik files " + stamp + ".zip");
      if (files.size() > 3) UI.showToast(SusStrings.get(SusStrings.DOWNLOADING), Toast.LENGTH_SHORT);
      new Thread(() -> {
        String error = null;
        byte[] buf = new byte[64 * 1024];
        try (java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(new java.io.BufferedOutputStream(new java.io.FileOutputStream(zip)))) {
          for (int i = 0; i < files.size(); i++) {
            out.putNextEntry(new java.util.zip.ZipEntry(entries.get(i)));
            try (java.io.InputStream in = new java.io.FileInputStream(files.get(i))) {
              int n;
              while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            out.closeEntry();
          }
        } catch (Exception e) {
          error = e.getMessage();
        }
        final String failed = error;
        UI.post(() -> {
          if (c.isDestroyed()) return;
          if (failed != null) {
            UI.showToast(failed, Toast.LENGTH_LONG);
            return;
          }
          android.util.Log.i("Suslik", "files zip " + entries.size() + " entries, " + zip.length() + " bytes");
          offerZip(c, zip);
        });
      }, "suslik-zip").start();
    });
  }

  /** Files made on the device (a meeting's transcript as .txt), after the messages' files. */
  private static void addExtra (List<File> files, List<Item> items, List<File> extra, List<String> names) {
    for (int i = 0; i < extra.size(); i++) {
      files.add(extra.get(i));
      items.add(new Item(null, "text/plain", names.get(i)));
    }
  }

  private static void offerZip (ViewController<?> c, File zip) {
    c.showOptions(zip.getName(), new int[] {org.thunderdog.challegram.R.id.btn_suslikZipShare, org.thunderdog.challegram.R.id.btn_suslikZipSave},
      new String[] {SusStrings.get(SusStrings.SHARE), "Save to Downloads"}, null,
      new int[] {org.thunderdog.challegram.R.drawable.baseline_share_24, org.thunderdog.challegram.R.drawable.baseline_file_download_24}, (v, id) -> {
        if (id == org.thunderdog.challegram.R.id.btn_suslikZipShare) {
          Uri uri = U.contentUriFromFile(zip);
          if (uri == null) return true;
          Intent intent = new Intent(Intent.ACTION_SEND);
          intent.setType("application/zip");
          intent.putExtra(Intent.EXTRA_STREAM, uri);
          intent.setClipData(ClipData.newRawUri(null, uri));
          intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
          startChooser(c, intent);
        } else if (id == org.thunderdog.challegram.R.id.btn_suslikZipSave) {
          try {
            save(c.context(), zip, zip.getName(), "application/zip");
            UI.showToast(SusStrings.get(SusStrings.SAVED_ONE).replace("%d", "1"), Toast.LENGTH_SHORT);
          } catch (Exception e) {
            UI.showToast(me.jagajaga.suslik.core.PlainReason.of(e), Toast.LENGTH_LONG);
          }
        }
        return true;
      });
  }

  /** "Open with…": the file in another app chosen by the user. */
  public static void openWith (ViewController<?> c, TdApi.Message message) {
    Item item = itemOf(message.content);
    if (item == null) return;
    List<Item> one = new ArrayList<>();
    one.add(item);
    ensureDownloaded(c, one, (files, items) -> openWith(c, files, items));
  }

  /** "Open with…" for a file already on the phone (a workspace document fetched from the gateway), named [name]. */
  // feature: notes
  public static void openWith (ViewController<?> c, File file, String name, String mime) {
    List<File> files = new ArrayList<>();
    files.add(file);
    List<Item> items = new ArrayList<>();
    items.add(new Item(null, mime, name));
    openWith(c, files, items);
  }

  /**
   * "Open with…" offering the apps that open [mime] and those that open [fallbackMime] (a note: markdown editors such as
   * Obsidian, and any text viewer), read-only. The system chooser merges the two lists (EXTRA_ALTERNATE_INTENTS, Android
   * 10+), so the app needs no package visibility; before Android 10 only [fallbackMime].
   */
  // feature: notes
  public static void openWith (ViewController<?> c, File file, String name, String mime, String fallbackMime) {
    List<File> files = new ArrayList<>();
    files.add(file);
    List<Item> items = new ArrayList<>();
    items.add(new Item(null, mime, name));
    List<Uri> uris = shareableCopies(c, files, items);
    if (uris == null || uris.isEmpty()) return;
    boolean both = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
    Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(uris.get(0), both ? mime : fallbackMime)
      .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
    Intent chooser = Intent.createChooser(view, SusStrings.get(SusStrings.OPEN_WITH));
    if (both) {
      Intent plain = new Intent(Intent.ACTION_VIEW).setDataAndType(uris.get(0), fallbackMime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
      chooser.putExtra(Intent.EXTRA_ALTERNATE_INTENTS, new Intent[] {plain});
    }
    try {
      c.context().startActivity(chooser);
    } catch (ActivityNotFoundException e) {
      UI.showToast(me.jagajaga.suslik.core.PlainReason.of(e), Toast.LENGTH_LONG);
    }
  }

  private static void openWith (ViewController<?> c, List<File> files, List<Item> items) {
    List<Uri> uris = shareableCopies(c, files, items);
    if (uris == null || uris.isEmpty()) return;
    Intent view = new Intent(Intent.ACTION_VIEW);
    view.setDataAndType(uris.get(0), items.get(0).mime);
    view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
    try {
      c.context().startActivity(Intent.createChooser(view, SusStrings.get(SusStrings.OPEN_WITH)));
    } catch (ActivityNotFoundException e) {
      UI.showToast(me.jagajaga.suslik.core.PlainReason.of(e), Toast.LENGTH_LONG);
    }
  }

  /** A picture this app made (a drawing of an answer) into the Gallery. */
  // feature: chat.markdown
  static void savePicture (ViewController<?> c, File picture) {
    try {
      save(c.context(), picture, picture.getName(), "image/png");
      UI.showToast(SusStrings.get(SusStrings.SAVED_ONE), Toast.LENGTH_SHORT);
    } catch (Exception e) {
      UI.showToast(me.jagajaga.suslik.core.PlainReason.of(e), Toast.LENGTH_LONG);
    }
  }

  /** The same to the clipboard: a copy of its own, which the next share leaves alone. */
  static void copyPicture (ViewController<?> c, File picture) {
    try {
      File dir = new File(c.context().getFilesDir(), "media/copied");
      dir.mkdirs();
      File[] old = dir.listFiles();
      if (old != null) for (File f : old) f.delete();
      File copy = new File(dir, picture.getName());
      java.nio.file.Files.copy(picture.toPath(), copy.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
      android.content.ClipboardManager clipboard = (android.content.ClipboardManager) c.context().getSystemService(Context.CLIPBOARD_SERVICE);
      clipboard.setPrimaryClip(ClipData.newUri(c.context().getContentResolver(), "Picture", U.contentUriFromFile(copy)));
      if (Build.VERSION.SDK_INT < 33) UI.showToast("Picture copied", Toast.LENGTH_SHORT); // Android 13 says so itself
    } catch (Exception e) {
      UI.showToast(me.jagajaga.suslik.core.PlainReason.of(e), Toast.LENGTH_LONG);
    }
  }

  /** Saves the files of messages: photos and videos to the Gallery, everything else to Downloads. */
  public static void saveToDownloads (ViewController<?> c, TdApi.Message[] messages) {
    List<Item> items = itemsOf(messages);
    if (items.isEmpty()) return;
    ensureDownloaded(c, items, (files, its) -> {
      int saved = 0;
      String error = null;
      for (int i = 0; i < files.size(); i++) {
        try {
          save(c.context(), files.get(i), displayName(files.get(i), its.get(i)), its.get(i).mime);
          saved++;
        } catch (Exception e) {
          error = e.getMessage();
        }
      }
      if (saved > 0) {
        UI.showToast(SusStrings.get(saved == 1 ? SusStrings.SAVED_ONE : SusStrings.SAVED_MANY).replace("%d", Integer.toString(saved)), Toast.LENGTH_SHORT);
      } else if (error != null) {
        UI.showToast(error, Toast.LENGTH_LONG);
      }
    });
  }

  private static void save (Context context, File file, String name, String mime) throws Exception {
    boolean image = mime.startsWith("image/"), video = mime.startsWith("video/");
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      ContentResolver resolver = context.getContentResolver();
      Uri collection = image ? MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        : video ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        : MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
      String dir = (image ? Environment.DIRECTORY_PICTURES : video ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_DOWNLOADS) + "/Suslik";
      ContentValues values = new ContentValues();
      values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
      values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
      values.put(MediaStore.MediaColumns.RELATIVE_PATH, dir);
      values.put(MediaStore.MediaColumns.IS_PENDING, 1);
      Uri uri = resolver.insert(collection, values);
      if (uri == null) throw new IllegalStateException("cannot save " + name);
      try (InputStream in = new FileInputStream(file); OutputStream out = resolver.openOutputStream(uri)) {
        if (out == null) throw new IllegalStateException("cannot save " + name);
        byte[] buf = new byte[64 * 1024];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
      } catch (Exception e) {
        resolver.delete(uri, null, null);
        throw e;
      }
      values.clear();
      values.put(MediaStore.MediaColumns.IS_PENDING, 0);
      resolver.update(uri, values, null, null);
    } else {
      @SuppressWarnings("deprecation")
      File dir = new File(Environment.getExternalStoragePublicDirectory(
        image ? Environment.DIRECTORY_PICTURES : video ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_DOWNLOADS), "Suslik");
      if (!dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("cannot create " + dir);
      File out = new File(dir, uniqueName(dir, name));
      java.nio.file.Files.copy(file.toPath(), out.toPath());
      android.media.MediaScannerConnection.scanFile(context, new String[] {out.getPath()}, new String[] {mime}, null);
    }
  }

  /** Longest picture of a message: a very long bubble is cut here rather than run out of memory. */
  private static final int EXPORT_MAX_HEIGHT = 12000;

  /**
   * One message exported (its menu's Export): as Markdown (its original text, a .md file) or as a picture of the
   * bubble as it is on screen (a .png), through the share sheet.
   */
  // feature: chat.export
  public static void exportMessage (org.thunderdog.challegram.ui.MessagesController c, TdApi.Message[] messages) {
    c.showOptions(SusStrings.get(SusStrings.EXPORT_MESSAGE), new int[] {org.thunderdog.challegram.R.id.btn_suslikExportText, org.thunderdog.challegram.R.id.btn_suslikExportPicture},
      new String[] {SusStrings.get(SusStrings.EXPORT_AS_TEXT), SusStrings.get(SusStrings.EXPORT_AS_PICTURE)}, null,
      new int[] {org.thunderdog.challegram.R.drawable.baseline_format_text_24, org.thunderdog.challegram.R.drawable.baseline_image_24}, (v, id) -> {
        if (id == org.thunderdog.challegram.R.id.btn_suslikExportText) exportText(c, messages);
        else exportPicture(c, messages);
        return true;
      });
  }

  private static File exportFile (ViewController<?> c, String name) {
    File dir = new File(c.context().getCacheDir(), "export");
    dir.mkdirs();
    return new File(dir, name);
  }

  private static void exportText (ViewController<?> c, TdApi.Message[] messages) {
    markdownOf(c, messages, md -> {
      if (md == null || md.trim().isEmpty() || c.isDestroyed()) {
        UI.showToast(SusStrings.get(SusStrings.EXPORT_NOTHING), Toast.LENGTH_SHORT);
        return;
      }
      try {
        File out = exportFile(c, me.jagajaga.suslik.core.ExportName.of(c.tdlib().chatTitle(messages[0].chatId), messages[0].date, "md"));
        java.nio.file.Files.write(out.toPath(), md.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        shareOne(c, out, "text/markdown");
      } catch (Exception e) {
        UI.showToast(me.jagajaga.suslik.core.PlainReason.of(e), Toast.LENGTH_LONG);
      }
    });
  }

  private static void exportPicture (org.thunderdog.challegram.ui.MessagesController c, TdApi.Message[] messages) {
    android.view.View v = null;
    for (TdApi.Message m : messages) {
      v = c.getManager().findMessageView(m.chatId, m.id);
      if (v != null) break;
    }
    if (v == null || v.getWidth() == 0 || v.getHeight() == 0) {
      UI.showToast(SusStrings.get(SusStrings.EXPORT_SCROLL), Toast.LENGTH_SHORT);
      return;
    }
    int w = v.getWidth(), h = Math.min(v.getHeight(), EXPORT_MAX_HEIGHT);
    try {
      android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
      android.graphics.Canvas canvas = new android.graphics.Canvas(bmp);
      canvas.drawColor(org.thunderdog.challegram.theme.Theme.getColor(org.thunderdog.challegram.theme.ColorId.chatBackground));
      SusAnswerRow.exporting = true; // the answer's copy / reply / read / share buttons are not part of what was said
      try {
        v.draw(canvas);
      } finally {
        SusAnswerRow.exporting = false;
      }
      File out = exportFile(c, me.jagajaga.suslik.core.ExportName.of(c.tdlib().chatTitle(messages[0].chatId), messages[0].date, "png"));
      try (java.io.FileOutputStream os = new java.io.FileOutputStream(out)) {
        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, os);
      }
      bmp.recycle();
      android.util.Log.i("Suslik", "export: message picture " + w + "x" + h);
      shareOne(c, out, "image/png");
    } catch (Throwable t) {
      UI.showToast(me.jagajaga.suslik.core.PlainReason.of(t), Toast.LENGTH_LONG);
    }
  }

  private static void shareOne (ViewController<?> c, File out, String mime) {
    List<File> fs = new ArrayList<>();
    fs.add(out);
    List<Item> its = new ArrayList<>();
    its.add(new Item(null, mime, out.getName()));
    shareFiles(c, fs, its, null);
    out.delete(); // a shareable copy was made
  }

  /**
   * Files this app wrote (meetings as Markdown, feature: meetings.export) to Android's share sheet in one go: copies
   * under the FileProvider's media/share, ACTION_SEND for one, ACTION_SEND_MULTIPLE for several, with [mime].
   */
  public static void shareWritten (ViewController<?> c, List<File> files, String mime) {
    List<Item> its = new ArrayList<>();
    for (File f : files) its.add(new Item(null, mime, f.getName()));
    shareFiles(c, files, its, null);
  }

  // feature: chat.export
  public static void exportChat (ViewController<?> c, long chatId) {
    UI.showToast(SusStrings.get(SusStrings.DOWNLOADING), Toast.LENGTH_SHORT);
    c.tdlib().client().send(new me.jagajaga.suslik.core.SusFunctions.Api("GET", "/api/v1/chats/" + chatId + "/export", null), r -> UI.post(() -> {
      if (r instanceof TdApi.Error) {
        UI.showToast(me.jagajaga.suslik.core.PlainReason.of(r, null), Toast.LENGTH_LONG);
        return;
      }
      if (!(r instanceof TdApi.Text) || c.isDestroyed()) return;
      try {
        org.json.JSONObject json = new org.json.JSONObject(((TdApi.Text) r).text);
        String name = json.optString("filename", "chat.md").replace('/', ' ');
        File dir = new File(c.context().getCacheDir(), "export");
        dir.mkdirs();
        File out = new File(dir, name.isEmpty() ? "chat.md" : name);
        java.nio.file.Files.write(out.toPath(), json.optString("markdown").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        List<File> fs = new ArrayList<>();
        fs.add(out);
        List<Item> its = new ArrayList<>();
        its.add(new Item(null, "text/markdown", out.getName()));
        shareFiles(c, fs, its, null);
        out.delete(); // a shareable copy was made
      } catch (Exception e) {
        UI.showToast(me.jagajaga.suslik.core.PlainReason.of(e), Toast.LENGTH_LONG);
      }
    }));
  }
}
