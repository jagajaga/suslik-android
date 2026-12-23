/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A person's past asks and answers (GET /api/v1/circles/people/&lt;id&gt;/asks): desk-core's audit rows, each sealed to the
 * audit key under the purpose `audit` as dCBOR of that row's texts (frontdesk/core_db.py). What was asked is
 * {question}, an answer he wrote {do, body}, an automatic one {auto} (none is sent any more, but the rows of those sent
 * before stay in his history); the other rows (a card's hash, a deny) hold no text
 * to read and are left out, as is one this device's key does not open.
 */
public final class AskHistory {
  private AskHistory () { }

  public static final class Item {
    public final long atMs;
    /** Someone else's words (the question), or what went to them. */
    public final boolean question;
    public final String text;

    Item (long atMs, boolean question, String text) {
      this.atMs = atMs;
      this.question = question;
      this.text = text;
    }
  }

  public static List<Item> open (List<byte[]> auditSeeds, JSONArray items) {
    List<Item> out = new ArrayList<>();
    if (items == null) return out;
    for (int i = 0; i < items.length(); i++) {
      JSONObject o = items.optJSONObject(i);
      if (o == null) continue;
      Map<String, Object> texts;
      try {
        texts = Dcbor.map(Dcbor.decode(Seal.openAny(auditSeeds, "audit", o.optString("sealed"))), "an audit row");
      } catch (RuntimeException e) {
        continue;
      }
      String q = AskCard.str(texts, "question"), a = AskCard.str(texts, "body");
      if (a.isEmpty()) a = AskCard.str(texts, "auto");
      if (!q.isEmpty() || !a.isEmpty()) out.add(new Item(o.optLong("at"), !q.isEmpty(), q.isEmpty() ? a : q));
    }
    return out;
  }
}
