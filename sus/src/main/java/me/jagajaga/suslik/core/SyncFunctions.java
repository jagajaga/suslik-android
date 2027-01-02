/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** TDLib functions that are "synchronous" (Client.execute), implemented in plain Java. */
public final class SyncFunctions {
  private SyncFunctions () { }

  public static TdApi.Object execute (TdApi.Function<?> f) {
    switch (f.getConstructor()) {
      case TdApi.AddLogMessage.CONSTRUCTOR:
      case TdApi.SetLogVerbosityLevel.CONSTRUCTOR:
      case TdApi.SetLogStream.CONSTRUCTOR:
      case TdApi.SetLogTagVerbosityLevel.CONSTRUCTOR:
        return new TdApi.Ok();
      case TdApi.GetLogTags.CONSTRUCTOR:
        return new TdApi.LogTags(new String[0]);
      case TdApi.GetLogVerbosityLevel.CONSTRUCTOR:
        return new TdApi.LogVerbosityLevel(0);
      case TdApi.GetLogTagVerbosityLevel.CONSTRUCTOR:
        return new TdApi.LogVerbosityLevel(0);
      case TdApi.GetTextEntities.CONSTRUCTOR:
        return new TdApi.TextEntities(findEntities(((TdApi.GetTextEntities) f).text));
      case TdApi.ParseTextEntities.CONSTRUCTOR: {
        TdApi.ParseTextEntities p = (TdApi.ParseTextEntities) f;
        if (p.parseMode instanceof TdApi.TextParseModeMarkdown) {
          return Markdown.parse(p.text);
        }
        return new TdApi.FormattedText(p.text, findEntities(p.text));
      }
      case TdApi.ParseMarkdown.CONSTRUCTOR: {
        TdApi.FormattedText text = ((TdApi.ParseMarkdown) f).text;
        // The composer's @-mention tokens (link entities) stay: they go in as markdown links (sus Mentions).
        TdApi.FormattedText parsed = Markdown.parse(text != null ? Mentions.composerMarkdown(text) : "");
        // Only the characters are sent. Those of a table, code or details no longer say what they were: such a text goes as
        // written, for the bot to read and for the bubble to draw.
        for (RichText.Mark m : RichText.marksOf(parsed)) {
          if (m.kind == RichText.Kind.TABLE || m.kind == RichText.Kind.CODE || m.kind == RichText.Kind.DETAILS) return text;
        }
        return parsed;
      }
      case TdApi.GetMarkdownText.CONSTRUCTOR: {
        TdApi.FormattedText text = ((TdApi.GetMarkdownText) f).text;
        return text != null ? text : new TdApi.FormattedText("", new TdApi.TextEntity[0]);
      }
      case TdApi.GetFileMimeType.CONSTRUCTOR: {
        String name = ((TdApi.GetFileMimeType) f).fileName;
        return new TdApi.Text(mimeTypeForName(name));
      }
      case TdApi.GetFileExtension.CONSTRUCTOR: {
        String mime = ((TdApi.GetFileExtension) f).mimeType;
        String ext = extensionForMime(mime);
        return ext != null ? new TdApi.Text(ext) : new TdApi.Error(400, "Unknown MIME type");
      }
      case TdApi.GetCountryFlagEmoji.CONSTRUCTOR: {
        String code = ((TdApi.GetCountryFlagEmoji) f).countryCode;
        return new TdApi.Text(flag(code));
      }
      case TdApi.CleanFileName.CONSTRUCTOR: {
        String name = ((TdApi.CleanFileName) f).fileName;
        return new TdApi.Text(name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim());
      }
      case TdApi.GetLanguagePackString.CONSTRUCTOR:
        // No language packs: Telegram X then uses its built-in strings.
        return new TdApi.Error(404, "Not found");
      default:
        return new TdApi.Error(SusFunctions.ERROR_UNSUPPORTED, SusFunctions.UNSUPPORTED_PREFIX + ": " + f.getClass().getSimpleName());
    }
  }

  public static boolean isSync (TdApi.Function<?> f) {
    switch (f.getConstructor()) {
      case TdApi.AddLogMessage.CONSTRUCTOR:
      case TdApi.SetLogVerbosityLevel.CONSTRUCTOR:
      case TdApi.SetLogStream.CONSTRUCTOR:
      case TdApi.SetLogTagVerbosityLevel.CONSTRUCTOR:
      case TdApi.GetLogTags.CONSTRUCTOR:
      case TdApi.GetLogVerbosityLevel.CONSTRUCTOR:
      case TdApi.GetLogTagVerbosityLevel.CONSTRUCTOR:
      case TdApi.GetTextEntities.CONSTRUCTOR:
      case TdApi.ParseTextEntities.CONSTRUCTOR:
      case TdApi.ParseMarkdown.CONSTRUCTOR:
      case TdApi.GetMarkdownText.CONSTRUCTOR:
      case TdApi.GetFileMimeType.CONSTRUCTOR:
      case TdApi.GetFileExtension.CONSTRUCTOR:
      case TdApi.GetCountryFlagEmoji.CONSTRUCTOR:
      case TdApi.CleanFileName.CONSTRUCTOR:
      case TdApi.GetLanguagePackString.CONSTRUCTOR:
        return true;
      default:
        return false;
    }
  }

  private static final Pattern URL = Pattern.compile(
    "\\b((?:https?://|www\\.)[^\\s<>\"']+[^\\s<>\"'.,;:!?)\\]}])", Pattern.CASE_INSENSITIVE);
  private static final Pattern EMAIL = Pattern.compile(
    "\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b", Pattern.CASE_INSENSITIVE);

  /** Links and e-mail addresses, like TDLib's getTextEntities (without mentions/hashtags). */
  public static TdApi.TextEntity[] findEntities (String text) {
    if (text == null || text.isEmpty()) {
      return new TdApi.TextEntity[0];
    }
    List<TdApi.TextEntity> out = new ArrayList<>();
    Matcher m = URL.matcher(text);
    while (m.find()) {
      out.add(new TdApi.TextEntity(m.start(1), m.end(1) - m.start(1), new TdApi.TextEntityTypeUrl()));
    }
    // No '@', no address: skips the e-mail pattern, which backtracks quadratically on long words.
    m = EMAIL.matcher(text.indexOf('@') >= 0 ? text : "");
    while (m.find()) {
      boolean overlaps = false;
      for (TdApi.TextEntity e : out) {
        if (m.start() < e.offset + e.length && e.offset < m.end()) {
          overlaps = true;
          break;
        }
      }
      if (!overlaps) {
        out.add(new TdApi.TextEntity(m.start(), m.end() - m.start(), new TdApi.TextEntityTypeEmailAddress()));
      }
    }
    out.sort((a, b) -> Integer.compare(a.offset, b.offset));
    return out.toArray(new TdApi.TextEntity[0]);
  }

  private static final Map<String, String> MIME_BY_EXT = new HashMap<>();
  private static final Map<String, String> EXT_BY_MIME = new HashMap<>();

  private static void mime (String mime, String... extensions) {
    for (String ext : extensions) {
      MIME_BY_EXT.put(ext, mime);
    }
    EXT_BY_MIME.put(mime, extensions[0]);
  }

  static {
    mime("image/jpeg", "jpg", "jpeg");
    mime("image/png", "png");
    mime("image/gif", "gif");
    mime("image/webp", "webp");
    mime("image/heic", "heic");
    mime("image/svg+xml", "svg");
    mime("video/mp4", "mp4", "m4v");
    mime("video/quicktime", "mov");
    mime("video/webm", "webm");
    mime("video/x-matroska", "mkv");
    mime("audio/ogg", "ogg", "oga", "opus");
    mime("audio/mpeg", "mp3");
    mime("audio/mp4", "m4a");
    mime("audio/wav", "wav");
    mime("audio/flac", "flac");
    mime("application/pdf", "pdf");
    mime("application/zip", "zip");
    mime("application/json", "json");
    mime("application/vnd.android.package-archive", "apk");
    mime("text/plain", "txt", "log", "md");
    mime("text/markdown", "md");
    mime("text/html", "html", "htm");
    mime("text/csv", "csv");
    mime("application/msword", "doc");
    mime("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "docx");
    mime("application/vnd.ms-excel", "xls");
    mime("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "xlsx");
    mime("application/vnd.openxmlformats-officedocument.presentationml.presentation", "pptx");
    MIME_BY_EXT.put("md", "text/markdown");
  }

  public static String mimeTypeForName (String fileName) {
    if (fileName == null) {
      return "";
    }
    int dot = fileName.lastIndexOf('.');
    String ext = dot >= 0 ? fileName.substring(dot + 1).toLowerCase(Locale.ROOT) : fileName.toLowerCase(Locale.ROOT);
    String mime = MIME_BY_EXT.get(ext);
    return mime != null ? mime : "";
  }

  public static String extensionForMime (String mimeType) {
    return mimeType == null ? null : EXT_BY_MIME.get(mimeType.toLowerCase(Locale.ROOT));
  }

  static String flag (String countryCode) {
    if (countryCode == null || countryCode.length() != 2) {
      return "";
    }
    String code = countryCode.toUpperCase(Locale.ROOT);
    StringBuilder b = new StringBuilder();
    for (int i = 0; i < 2; i++) {
      char c = code.charAt(i);
      if (c < 'A' || c > 'Z') {
        return "";
      }
      b.appendCodePoint(0x1F1E6 + (c - 'A'));
    }
    return b.toString();
  }
}
