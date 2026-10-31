/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui;

import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.U;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.tool.UI;

import java.io.File;
import java.util.ArrayList;

/** "Share" on a message: hands its text, or its file with the right type, to Android's share sheet. */
public final class SusShare {
  private SusShare () { }

  private static TdApi.File fileOf (TdApi.MessageContent c) {
    if (c instanceof TdApi.MessageDocument) return ((TdApi.MessageDocument) c).document.document;
    if (c instanceof TdApi.MessagePhoto) {
      TdApi.PhotoSize[] sizes = ((TdApi.MessagePhoto) c).photo.sizes;
      return sizes.length > 0 ? sizes[sizes.length - 1].photo : null;
    }
    if (c instanceof TdApi.MessageVideo) return ((TdApi.MessageVideo) c).video.video;
    if (c instanceof TdApi.MessageVoiceNote) return ((TdApi.MessageVoiceNote) c).voiceNote.voice;
    if (c instanceof TdApi.MessageAudio) return ((TdApi.MessageAudio) c).audio.audio;
    return null;
  }

  private static String mimeOf (TdApi.MessageContent c) {
    if (c instanceof TdApi.MessageDocument) return ((TdApi.MessageDocument) c).document.mimeType;
    if (c instanceof TdApi.MessagePhoto) return "image/jpeg";
    if (c instanceof TdApi.MessageVideo) return ((TdApi.MessageVideo) c).video.mimeType;
    if (c instanceof TdApi.MessageVoiceNote) return ((TdApi.MessageVoiceNote) c).voiceNote.mimeType;
    if (c instanceof TdApi.MessageAudio) return ((TdApi.MessageAudio) c).audio.mimeType;
    return "application/octet-stream";
  }

  private static String textOf (TdApi.MessageContent c) {
    if (c instanceof TdApi.MessageText) return ((TdApi.MessageText) c).text.text;
    if (c instanceof TdApi.MessageDocument) return ((TdApi.MessageDocument) c).caption.text;
    if (c instanceof TdApi.MessagePhoto) return ((TdApi.MessagePhoto) c).caption.text;
    if (c instanceof TdApi.MessageVideo) return ((TdApi.MessageVideo) c).caption.text;
    if (c instanceof TdApi.MessageVoiceNote) return ((TdApi.MessageVoiceNote) c).caption.text;
    if (c instanceof TdApi.MessageAudio) return ((TdApi.MessageAudio) c).caption.text;
    return "";
  }

  public static void share (ViewController<?> c, TdApi.Message[] messages) {
    if (messages == null || messages.length == 0) return;
    TdApi.File file = messages.length == 1 ? fileOf(messages[0].content) : null;
    if (file != null) {
      String mime = mimeOf(messages[0].content);
      String caption = textOf(messages[0].content);
      if (file.local != null && file.local.isDownloadingCompleted && new File(file.local.path).isFile()) {
        shareFile(c, new File(file.local.path), mime, caption);
      } else {
        UI.showToast(SusStrings.get(SusStrings.DOWNLOADING), Toast.LENGTH_SHORT);
        c.tdlib().client().send(new TdApi.DownloadFile(file.id, 1, 0, 0, true), r -> UI.post(() -> {
          if (r instanceof TdApi.File && ((TdApi.File) r).local.isDownloadingCompleted) {
            shareFile(c, new File(((TdApi.File) r).local.path), mime, caption);
          } else if (r instanceof TdApi.Error) {
            UI.showToast(((TdApi.Error) r).message, Toast.LENGTH_LONG);
          }
        }));
      }
      return;
    }
    StringBuilder text = new StringBuilder();
    for (TdApi.Message m : messages) {
      String t = textOf(m.content);
      if (t == null || t.trim().isEmpty()) continue;
      if (text.length() > 0) text.append("\n\n");
      text.append(t);
    }
    if (text.length() == 0) return;
    Intent intent = new Intent(Intent.ACTION_SEND);
    intent.setType("text/plain");
    intent.putExtra(Intent.EXTRA_TEXT, text.toString());
    c.context().startActivity(Intent.createChooser(intent, SusStrings.get(SusStrings.SHARE)));
  }

  /** Exports the whole chat as Markdown (built by the gateway) and shares it as a .md file. */
  public static void exportChat (ViewController<?> c, long chatId) {
    UI.showToast(SusStrings.get(SusStrings.DOWNLOADING), Toast.LENGTH_SHORT);
    c.tdlib().client().send(new me.jagajaga.suslik.core.SusFunctions.Api("GET", "/api/v1/chats/" + chatId + "/export", null), r -> UI.post(() -> {
      if (r instanceof TdApi.Error) {
        UI.showToast(((TdApi.Error) r).message, Toast.LENGTH_LONG);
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
        shareFile(c, out, "text/markdown", null);
        out.delete(); // shareFile shares its own copy
      } catch (Exception e) {
        UI.showToast(e.getMessage(), Toast.LENGTH_LONG);
      }
    }));
  }

  private static void shareFile (ViewController<?> c, File file, String mime, String caption) {
    // Shareable copy under files/media (exposed by the FileProvider), named as the user knows it.
    File dir = new File(c.context().getFilesDir(), "media/share");
    dir.mkdirs();
    File[] old = dir.listFiles();
    if (old != null) for (File f : old) f.delete();
    File copy = new File(dir, file.getName());
    try {
      java.nio.file.Files.copy(file.toPath(), copy.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    } catch (Exception e) {
      UI.showToast(e.getMessage(), Toast.LENGTH_LONG);
      return;
    }
    Uri uri = U.contentUriFromFile(copy);
    if (uri == null) return;
    Intent intent = new Intent(Intent.ACTION_SEND);
    intent.setType(mime == null || mime.isEmpty() ? "application/octet-stream" : mime);
    intent.putExtra(Intent.EXTRA_STREAM, uri);
    if (caption != null && !caption.trim().isEmpty()) intent.putExtra(Intent.EXTRA_TEXT, caption);
    intent.setClipData(ClipData.newRawUri(file.getName(), uri));
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    c.context().startActivity(Intent.createChooser(intent, SusStrings.get(SusStrings.SHARE)));
  }
}
