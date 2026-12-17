/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What he typed as his own answer and has not sent yet (docs/CIRCLES.md §8.3): kept for each ask and each kind, so a page
 * left, a card drafted again or a refusal never costs him his words. It goes 8 days after his last edit (an ask lives 7),
 * or once his answer is sent or the ask denied.
 */
// feature: asks.decide
public final class OwnTexts {
  public static final long KEPT_MS = 8L * 24 * 3600_000;

  /** His whole answer, or the sentence he adds to the draft. */
  public enum Kind { WHOLE, SENTENCE }

  private static final class Text {
    final String text;
    final long editedAt;

    Text (String text, long editedAt) {
      this.text = text;
      this.editedAt = editedAt;
    }
  }

  private final Map<String, Text> texts = new LinkedHashMap<>();

  /** What {@link #json} kept; a broken copy holds what could be read. */
  public static OwnTexts read (String json) {
    OwnTexts out = new OwnTexts();
    if (json == null || json.isEmpty()) return out;
    try {
      JSONObject o = new JSONObject(json);
      for (java.util.Iterator<String> i = o.keys(); i.hasNext(); ) {
        String k = i.next();
        JSONObject t = o.optJSONObject(k);
        if (t != null && !t.optString("text").isEmpty()) out.texts.put(k, new Text(t.optString("text"), t.optLong("edited_at")));
      }
    } catch (JSONException e) {
      // none of it reads
    }
    return out;
  }

  public String json () {
    try {
      JSONObject o = new JSONObject();
      for (Map.Entry<String, Text> e : texts.entrySet()) o.put(e.getKey(), new JSONObject().put("text", e.getValue().text).put("edited_at", e.getValue().editedAt));
      return o.toString();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String key (String ask, Kind kind) {
    return kind.name() + " " + ask;
  }

  /** His text as he last left it, or null. */
  public String get (String ask, Kind kind, long nowMs) {
    prune(nowMs);
    Text t = texts.get(key(ask, kind));
    return t == null ? null : t.text;
  }

  public boolean has (String ask, long nowMs) {
    return get(ask, Kind.WHOLE, nowMs) != null || get(ask, Kind.SENTENCE, nowMs) != null;
  }

  /** He typed [text]; nothing but spaces is nothing to keep. */
  public void put (String ask, Kind kind, String text, long nowMs) {
    prune(nowMs);
    if (text == null || text.trim().isEmpty()) texts.remove(key(ask, kind));
    else texts.put(key(ask, kind), new Text(text, nowMs));
  }

  /** The draft his sentence was for is gone: it is his whole answer now, unless he has written one. */
  public void sentenceToWhole (String ask, long nowMs) {
    Text s = texts.remove(key(ask, Kind.SENTENCE));
    if (s != null && get(ask, Kind.WHOLE, nowMs) == null) texts.put(key(ask, Kind.WHOLE), s);
  }

  /** His answer is sent, or he denied the ask. True when there was something. */
  public boolean drop (String ask) {
    boolean whole = texts.remove(key(ask, Kind.WHOLE)) != null;
    return texts.remove(key(ask, Kind.SENTENCE)) != null || whole;
  }

  private void prune (long nowMs) {
    List<String> old = new ArrayList<>();
    for (Map.Entry<String, Text> e : texts.entrySet()) if (nowMs - e.getValue().editedAt > KEPT_MS) old.add(e.getKey());
    texts.keySet().removeAll(old);
  }
}
