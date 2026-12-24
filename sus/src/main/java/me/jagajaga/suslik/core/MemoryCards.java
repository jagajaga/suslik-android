/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * What Suslik knows, card by card (feature memory.cards: GET /api/v1/graphs/cards; the gateway's docs/API.md): how things stand in his life by
 * subject, each card with the messages that show it. The answer parsed, and the words of the Memory page's row, the
 * subjects, a subject's cards and one card. The server's order is kept; its dates are words, shown as they are.
 */
public final class MemoryCards {
  private MemoryCards () { }

  public static final String PATH = Graphs.BASE + "/cards";

  /** Where a card stands, in the order of the groups on a subject's screen. */
  public enum Status {
    NOW("Now"), ENDED("Ended"), NOT_HIS("Not yours");

    public final String title;

    Status (String title) { this.title = title; }

    /** A status a newer server may add is a thing that holds: it is shown under Now, never left out. */
    static Status of (String key) {
      return "ended".equals(key) ? ENDED : "not_his".equals(key) ? NOT_HIS : NOW;
    }
  }

  /** A message that shows what the card says. */
  public static final class Quote {
    public final String text, who, when, link;

    Quote (JSONObject o) {
      text = str(o, "text");
      who = str(o, "who");
      when = str(o, "when");
      link = str(o, "link");
    }

    /** "Blake Ito · 2024-02-02 09:00"; null when the server says neither. */
    public String source () {
      return who.isEmpty() || when.isEmpty() ? orNull(who + when) : who + " · " + when;
    }
  }

  public static final class Card {
    public final String id, name, text, since, until, sure, why;
    public final List<String> also;
    public final Status status;
    public final List<Quote> quotes;

    Card (JSONObject o) {
      id = str(o, "id");
      name = str(o, "name");
      text = str(o, "text");
      since = str(o, "since");
      until = str(o, "until");
      sure = str(o, "sure");
      why = str(o, "why");
      status = Status.of(str(o, "status"));
      List<String> names = new ArrayList<>();
      JSONArray a = o.optJSONArray("also");
      for (int i = 0; a != null && i < a.length(); i++) if (!a.isNull(i) && !a.optString(i).trim().isEmpty()) names.add(a.optString(i).trim());
      also = Collections.unmodifiableList(names);
      List<Quote> said = new ArrayList<>();
      for (JSONObject q : objects(o, "quotes")) if (!str(q, "text").isEmpty()) said.add(new Quote(q));
      quotes = Collections.unmodifiableList(said);
    }

    /** "Also called The van, Синий фургон"; null when it has no other name. */
    public String alsoCalled () {
      return also.isEmpty() ? null : "Also called " + String.join(", ", also);
    }

    /** How sure Suslik is, on the card; null when the server does not say. */
    public String howSure () {
      return "certain".equals(sure) ? "Certain" : doubt();
    }

    /** What a list row says at its end: nothing for a certain card. */
    public String doubt () {
      return "likely".equals(sure) ? "Likely" : "unsure".equals(sure) ? "Not sure" : null;
    }

    /** Its text for a row that shows the start of it: one paragraph. */
    public String summary () {
      return orNull(text.replaceAll("\\s+", " "));
    }

    private boolean has (String word) {
      if (contains(name, word) || contains(text, word)) return true;
      for (String n : also) if (contains(n, word)) return true;
      return false;
    }
  }

  public static final class Subject {
    public final String id, title;
    /** The server's own counts: a card this app cannot read still counts. */
    public final int now, ended, notHis;
    public final List<Card> cards;

    Subject (JSONObject o) {
      id = str(o, "id");
      title = str(o, "title").isEmpty() ? id : str(o, "title");
      now = o.optInt("now");
      ended = o.optInt("ended");
      notHis = o.optInt("not_his");
      List<Card> list = new ArrayList<>();
      for (JSONObject c : objects(o, "cards")) if (!str(c, "name").isEmpty()) list.add(new Card(c));
      cards = Collections.unmodifiableList(list);
    }

    /** "13 now · 8 ended"; only things that are not his: "3 not yours". */
    public String counts () {
      List<String> parts = new ArrayList<>();
      if (now > 0) parts.add(GraphText.num(now) + " now");
      if (ended > 0) parts.add(GraphText.num(ended) + " ended");
      if (parts.isEmpty() && notHis > 0) parts.add(GraphText.num(notHis) + " not yours");
      return orNull(String.join(" · ", parts));
    }

    /** The cards of one group that have every word of [query] in their name, another name or text; blank: all of them. */
    public List<Card> find (Status status, String query) {
      List<Card> out = new ArrayList<>();
      String[] words = query.trim().split("\\s+");
      for (Card c : cards) {
        boolean all = c.status == status;
        for (String w : words) all = all && c.has(w);
        if (all) out.add(c);
      }
      return out;
    }

    public Card card (String id) {
      for (Card c : cards) if (c.id.equals(id)) return c;
      return null;
    }
  }

  public static final class All {
    public final List<Subject> subjects;

    All (List<Subject> subjects) { this.subjects = Collections.unmodifiableList(subjects); }

    public Subject subject (String id) {
      for (Subject s : subjects) if (s.id.equals(id)) return s;
      return null;
    }

    /** His cards, now and ended, over all subjects. */
    public int count () {
      int n = 0;
      for (Subject s : subjects) n += s.now + s.ended;
      return n;
    }

    /** The Memory page's line: "42 cards: vehicles, home, work"; null when there is nothing of his to open. */
    public String line () {
      if (count() == 0) return null;
      List<String> names = new ArrayList<>();
      for (Subject s : subjects) names.add(s.title.toLowerCase(Locale.ROOT));
      return GraphText.count(count(), "card", "cards") + ": " + String.join(", ", names);
    }
  }

  public static All parse (String json) throws JSONException {
    List<Subject> out = new ArrayList<>();
    for (JSONObject s : objects(new JSONObject(json), "subjects")) out.add(new Subject(s));
    return new All(out);
  }

  // ---------------------------------------------------------------- the screens' words

  public static String title () {
    return "What Suslik knows";
  }

  public static String none () {
    return "No cards yet. Suslik writes them from your messages.";
  }

  public static String notFound () {
    return "No card has these words.";
  }

  public static String messagesHeader () {
    return "Messages";
  }

  // ----------------------------------------------------------------

  private static boolean contains (String text, String word) {
    return text.toLowerCase(Locale.ROOT).contains(word.toLowerCase(Locale.ROOT));
  }

  private static String orNull (String s) {
    return s.isEmpty() ? null : s;
  }

  private static String str (JSONObject o, String key) {
    return o.isNull(key) ? "" : o.optString(key, "").trim();
  }

  private static List<JSONObject> objects (JSONObject o, String key) {
    List<JSONObject> out = new ArrayList<>();
    JSONArray a = o.optJSONArray(key);
    for (int i = 0; a != null && i < a.length(); i++) if (a.optJSONObject(i) != null) out.add(a.optJSONObject(i));
    return out;
  }
}
