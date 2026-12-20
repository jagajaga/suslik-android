/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;
import okhttp3.HttpUrl;
import java.util.ArrayList;
import java.util.List;

/** A public image or video, in display order. Never a path on the phone or gateway. */
public final class CardMedia {
  public final String url, preview, caption;
  public final boolean video;

  private CardMedia (String url, String preview, String caption, boolean video) {
    this.url = url;
    this.preview = preview;
    this.caption = caption;
    this.video = video;
  }

  private static String https (String value) {
    if (value.length() > 2000 || !value.startsWith("https://") || value.matches("(?s).*[\\\\\\s].*")) return "";
    HttpUrl parsed = HttpUrl.parse(value);
    if (parsed == null || parsed.port() != 443) return "";
    String host = parsed.host().replaceFirst("\\.$", "");
    if (!host.contains(".") || host.contains(":") || host.matches("[0-9.]+") ||
        host.matches(".*\\.(localhost|local|internal|home\\.arpa)")) return "";
    return parsed.isHttps() && parsed.username().isEmpty() && parsed.password().isEmpty()
      ? parsed.toString() : "";
  }

  public static List<CardMedia> parse (JSONArray entries, boolean imageUrls) {
    List<CardMedia> media = new ArrayList<>();
    if (entries == null) return media;
    for (int i = 0; i < Math.min(20, entries.length()); i++) {
      JSONObject obj = entries.optJSONObject(i);
      if (!imageUrls && obj == null) continue;
      String type = imageUrls ? "image" : obj.optString("type");
      if (!"image".equals(type) && !"video".equals(type)) continue;
      if (!imageUrls && obj.optString("caption").length() > 300) continue;
      String url = https(imageUrls ? entries.optString(i) : obj.optString("url"));
      if (!url.isEmpty()) media.add(new CardMedia(url, imageUrls ? "" : https(obj.optString("preview")),
        imageUrls ? "" : obj.optString("caption"), "video".equals(type)));
    }
    return media;
  }
}
