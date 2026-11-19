/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What the owner typed into a Secrets page (a key's new value, a card) and nowhere else: the page's fields write here
 * as he types, and [take] hands the values to the one change that sends them while blanking every field on screen
 * first. After that the page holds nothing: not on a refusal, not on a cancelled prompt, not for a retry (he types it
 * again). [toString] names the fields, never a value, so a stray log line or crash report cannot carry one.
 */
// feature: settings.secrets
public final class SecretDraft {
  /** Blanks a field on screen (its text box and the row's copy of the text). */
  public interface Wiper {
    void wipe (String field);
  }

  private final Map<String, String> values = new LinkedHashMap<>();

  /** The field's text as he types it; empty forgets it. */
  public synchronized void put (String field, String text) {
    if (text == null || text.isEmpty()) values.remove(field);
    else values.put(field, text);
  }

  /** The field's text for the live format check, or "". */
  public synchronized String peek (String field) {
    String v = values.get(field);
    return v == null ? "" : v;
  }

  public synchronized boolean has (String field) {
    return values.containsKey(field);
  }

  public synchronized boolean isEmpty () {
    return values.isEmpty();
  }

  /**
   * The values of [fields] for the change being sent, removed from here, after [wiper] blanked each of them on
   * screen. A field he left empty comes back as "".
   */
  public Map<String, String> take (Wiper wiper, String... fields) {
    Map<String, String> out = new LinkedHashMap<>();
    synchronized (this) {
      for (String f : fields) {
        String v = values.remove(f);
        out.put(f, v == null ? "" : v);
      }
    }
    for (String f : fields) wiper.wipe(f);
    return out;
  }

  /** Forgets everything (the page closed, or went to the background). */
  public void clear (Wiper wiper) {
    String[] fields;
    synchronized (this) {
      fields = values.keySet().toArray(new String[0]);
      values.clear();
    }
    for (String f : fields) wiper.wipe(f);
  }

  @Override
  public synchronized String toString () {
    return "SecretDraft" + values.keySet();
  }
}
