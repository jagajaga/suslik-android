/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.List;
import java.util.Locale;

/** What pasting a clip into the message field does (ui/SusPaste reads the clip and acts on this). */
public final class PasteContent {
  public enum Kind {
    /** Telegram X's text paste, unchanged. */
    TEXT,
    /** Pictures: copied, then the composer's rows with their thumbnails (one message with the text on Send). */
    IMAGES,
    /** Files: the composer's rows (one message with the text on Send). */
    FILES
  }

  public static final class Item {
    final String scheme, mimeType;
    final boolean hasText;

    public Item (String scheme, String mimeType, boolean hasText) {
      this.scheme = scheme;
      this.mimeType = mimeType == null ? "" : mimeType.toLowerCase(Locale.ROOT);
      this.hasText = hasText;
    }

    boolean isContent () {
      return "content".equals(scheme);
    }

    boolean isImage () {
      return mimeType.startsWith("image/");
    }
  }

  private PasteContent () { }

  /**
   * Only content:// items attach. A picture attaches even when the item also has text (Samsung and browsers add a
   * label to a copied image); anything else that has text, or is text, stays a text paste.
   */
  public static Kind classify (List<Item> items) {
    boolean images = false, files = false;
    for (Item item : items) {
      if (!item.isContent() || item.mimeType.startsWith("text/")) return Kind.TEXT;
      if (item.isImage()) images = true;
      else if (item.hasText) return Kind.TEXT;
      else files = true;
    }
    return files ? Kind.FILES : images ? Kind.IMAGES : Kind.TEXT;
  }

  /** The name of a pasted picture: its own when the source has one with an extension, else one by its type. */
  public static String fileName (String displayName, String mimeType, long time) {
    String name = SusEngine.displayName(displayName);
    if (!name.isEmpty() && name.contains(".") && !name.startsWith(".")) return name;
    String extension = extension(mimeType);
    return (name.isEmpty() ? "image-" + time : name) + "." + extension;
  }

  private static String extension (String mimeType) {
    switch (mimeType == null ? "" : mimeType.toLowerCase(Locale.ROOT)) {
      case "image/png": return "png";
      case "image/gif": return "gif";
      case "image/webp": return "webp";
      case "image/heic": return "heic";
      case "image/heif": return "heif";
      case "image/bmp": return "bmp";
      default: return "jpg";
    }
  }
}
