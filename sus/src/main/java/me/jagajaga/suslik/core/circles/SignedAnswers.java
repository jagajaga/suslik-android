/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What he signed as the answer to each ask, kept on this phone: desk-core's list still holds the draft while an answer is
 * on its way, and that is not what goes out after a polite no, his own words or a part. An answer is known here only while
 * the very decision that holds it waits to be sent, or once the server took that decision and the card is still the one he
 * signed: desk-core draws no new card while an answer is on its way, and always a new one when the answer is taken back or
 * comes back. Anything else (signed on another device, the app's data cleared) is unknown, never guessed.
 */
public final class SignedAnswers {
  /** As his own texts: an ask lives 7 days. */
  public static final long KEPT_MS = OwnTexts.KEPT_MS;

  public static final class Answer {
    /** What the asker gets, and the same in his language, as {@link AskCard#texts} signed them. */
    public final String text, preview;
    /** It is the draft, whole or in part: the draft's days, risks and reasons are its own too. */
    public final boolean drafted;
    /** The card's parts ({@code n}) it leaves unanswered and says so. */
    public final Set<Long> leftOut;
    final String card;
    final long at;
    final boolean taken;

    private Answer (String text, String preview, boolean drafted, Set<Long> leftOut, String card, long at, boolean taken) {
      this.text = text;
      this.preview = preview;
      this.drafted = drafted;
      this.leftOut = leftOut;
      this.card = card;
      this.at = at;
      this.taken = taken;
    }

    /** Whether [leaf], a decision's sender leaf, signs this very text on this very card. */
    private boolean in (Map<String, Object> leaf) {
      return card.equals(leaf.get("card_sha256")) && AskCard.bodySha(text).equals(leaf.get("body_sha256"));
    }
  }

  private final Map<String, Answer> answers = new LinkedHashMap<>();

  /** What {@link #json} kept; a broken copy holds what could be read. */
  public static SignedAnswers read (String json) {
    SignedAnswers out = new SignedAnswers();
    if (json == null || json.isEmpty()) return out;
    try {
      JSONObject o = new JSONObject(json);
      for (java.util.Iterator<String> i = o.keys(); i.hasNext(); ) {
        String ask = i.next();
        JSONObject a = o.optJSONObject(ask);
        if (a == null || a.optString("text").isEmpty()) continue;
        Set<Long> left = new LinkedHashSet<>();
        JSONArray l = a.optJSONArray("left_out");
        for (int j = 0; l != null && j < l.length(); j++) left.add(l.optLong(j));
        out.answers.put(ask, new Answer(a.optString("text"), a.optString("preview"), a.optBoolean("drafted"), left, a.optString("card"), a.optLong("at"), a.optBoolean("taken")));
      }
    } catch (JSONException e) {
      // none of it reads
    }
    return out;
  }

  public String json () {
    try {
      JSONObject o = new JSONObject();
      for (Map.Entry<String, Answer> e : answers.entrySet()) {
        Answer a = e.getValue();
        o.put(e.getKey(), new JSONObject().put("text", a.text).put("preview", a.preview).put("drafted", a.drafted).put("left_out", new JSONArray(a.leftOut))
          .put("card", a.card).put("at", a.at).put("taken", a.taken));
      }
      return o.toString();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** He signed [s] on [c]. */
  public void put (AskCard c, AskCard.Send s, long nowMs) {
    prune(nowMs);
    String[] texts = c.texts(s);
    boolean drafted = "template".equals(s.kind);
    Set<Long> left = new LinkedHashSet<>();
    if (drafted) for (Map<String, Object> p : c.leftOut(s)) if (p.get("n") instanceof Long) left.add((Long) p.get("n"));
    answers.put(c.ask(), new Answer(texts[0], texts[1], drafted, left, c.cardSha, nowMs, false));
  }

  /** The server answered [w] with [json]: what it queued is on its way, and anything else it says of an ask leaves nothing to show. True when something changed. */
  public boolean answered (Circles.Write w, String json) {
    Map<String, String> not = Circles.unsent(json);
    boolean changed = false;
    for (Map.Entry<String, Map<String, Object>> e : decisions(w).entrySet()) {
      Answer a = answers.get(e.getKey());
      if (a == null) continue;
      if (a.in(e.getValue()) && !not.containsKey(e.getKey())) answers.put(e.getKey(), new Answer(a.text, a.preview, a.drafted, a.leftOut, a.card, a.at, true));
      else answers.remove(e.getKey());
      changed = true;
    }
    return changed;
  }

  /** What he signed for [c], whose decision is in [waiting] or went to the server; null when this phone does not know it. */
  public Answer of (AskCard c, List<Circles.Write> waiting, long nowMs) {
    prune(nowMs);
    Answer a = answers.get(c.ask());
    if (a == null) return null;
    Map<String, Object> leaf = decision(c, waiting);
    if (leaf != null) return a.in(leaf) ? a : null;
    return c.answered() && a.taken && a.card.equals(c.cardSha) ? a : null;
  }

  /** Whether a decision on [c]'s ask waits to be sent. */
  public static boolean deciding (AskCard c, List<Circles.Write> waiting) {
    return decision(c, waiting) != null;
  }

  private static Map<String, Object> decision (AskCard c, List<Circles.Write> waiting) {
    Map<String, Object> out = null;
    for (Circles.Write w : waiting) if (w.about != null && w.about.contains(c.ask())) {
      Map<String, Object> leaf = decisions(w).get(c.ask());
      if (leaf != null) out = leaf;
    }
    return out;
  }

  /** [w]'s sender leaves, by ask; none when it decides nothing. */
  private static Map<String, Map<String, Object>> decisions (Circles.Write w) {
    Map<String, Map<String, Object>> out = new LinkedHashMap<>();
    if (!Circles.DECISIONS.equals(w.path) || w.body == null) return out;
    try {
      for (Map<String, Object> l : Circles.leavesOf(w.body)) if ("decision.sender".equals(l.get("t"))) out.put(AskCard.str(l, "ask"), l);
    } catch (RuntimeException e) {
      // a body that does not read decides nothing this phone can show
    }
    return out;
  }

  private void prune (long nowMs) {
    List<String> old = new ArrayList<>();
    for (Map.Entry<String, Answer> e : answers.entrySet()) if (nowMs - e.getValue().at > KEPT_MS) old.add(e.getKey());
    answers.keySet().removeAll(old);
  }
}
