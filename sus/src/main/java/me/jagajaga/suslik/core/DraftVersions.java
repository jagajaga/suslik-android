/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * A chat's draft changed here and on another device ({@link DraftConflicts}): what the screens say about it and what
 * each choice makes. The bar above the composer ("Also changed on Laptop at 12:10", in the comments tray's row), the
 * chat list's "Draft (2 versions)", and the Compare sheet with both copies whole and the three choices. Plain words,
 * the phone's own times ({@link When}); neither copy is ever called newer (each time is its own device's clock).
 */
// feature: chats.sync.drafts
public final class DraftVersions {
  private DraftVersions () { }

  // The owner's open questions (std drafts2 design, revision 2), each answered by its proposed default here.

  /** Q1: the bar with a Compare sheet (false), or the sheet opening by itself when the chat opens (true). */
  public static final boolean OPEN_COMPARE_ON_CHAT_OPEN = false;
  /** Q2: offer "Put both in the message field". */
  public static final boolean OFFER_PUT_BOTH = true;
  /** Q2: "Put both" puts this phone's text first, then a blank line, then the other's (false: the other's first). */
  public static final boolean PUT_BOTH_PHONE_FIRST = true;
  /** Q3: a draft cleared or sent elsewhere while this phone has unsent text: the phone's copy comes back (false), or he is asked (true). */
  public static final boolean ASK_WHEN_CLEARED_ELSEWHERE = false;
  /** Q4: after a send here, the other copy stays behind the bar (false), or fills the message field (true). */
  public static final boolean FILL_COMPOSER_AFTER_SEND = false;

  /** What he picks on the Compare sheet. */
  public static final int USE_PHONE = 1, USE_OTHER = 2, USE_BOTH = 3;

  /** The other device's name as the screens say it ("another device" when the server did not say). */
  public static String device (DraftConflicts.Other o) {
    return o == null || o.device.isEmpty() ? "another device" : o.device;
  }

  /** "Laptop's" (an "s" alone after a name ending in s: "James' MacBook" stays "James' MacBook's"). */
  static String possessive (String name) {
    return name + "'s";
  }

  /** A draft's text ("" for none), for the screens. */
  public static String text (TdApi.DraftMessage d) {
    return Drafts.text(d);
  }

  /** [s] on one line, its runs of white space one space each: a preview. */
  public static String oneLine (String s) {
    return s == null ? "" : s.replaceAll("\\s+", " ").trim();
  }

  /** The bar's line: "Also changed on Laptop at 12:10" ("on 28 Nov, 18:26" another day); after a send here, "Laptop's draft is still there". */
  public static String barLine (DraftConflicts.Other o, boolean phoneEmpty, long nowSeconds, When.Style s) {
    String device = device(o);
    if (phoneEmpty) return capitalized(possessive(device)) + " draft is still there";
    String when = otherTime(o, nowSeconds, s);
    boolean today = When.time(o.updatedAt / 1000L, s).equals(when);
    return "Also changed on " + device + (today ? " at " : ", ") + when;
  }

  /**
   * The other copy's time as every screen says it: the bar and the Compare sheet both take it from here, so he never
   * sees two times for one copy. "12:10" today, "28 Nov, 18:26" this year (that device's clock, {@link When#when}).
   */
  public static String otherTime (DraftConflicts.Other o, long nowSeconds, When.Style s) {
    return When.when(o.updatedAt / 1000L, nowSeconds, s);
  }

  public static String barLine (DraftConflicts.Other o, boolean phoneEmpty) {
    return barLine(o, phoneEmpty, When.nowSeconds(), When.local());
  }

  /** The chip in the comments tray's row, and the bar's title when there are no comments. */
  public static final String CHIP = "2 versions";
  /** The chat list's draft prefix while a chat has two. */
  public static final String LIST_PREFIX = "Draft (2 versions)";
  public static final String COMPARE = "Compare";
  public static final String COPY = "Copy";
  public static final String SHEET_TITLE = "Two versions of this draft";

  private static String capitalized (String s) {
    return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
  }

  /**
   * A copy's label on the sheet, in the app's short form ({@link When#when}): "This phone · 12:05" today, "Laptop ·
   * 28 Nov, 18:26" this year (0: no time). The same time the bar says for the other copy.
   */
  public static String label (String who, long ms, long nowSeconds, When.Style s) {
    return ms > 0 ? who + " · " + When.when(ms / 1000L, nowSeconds, s) : who;
  }

  public static String phoneLabel (long ms) {
    return label("This phone", ms, When.nowSeconds(), When.local());
  }

  /** The other copy's label on the sheet: its device and {@link #otherTime}. */
  public static String otherLabel (DraftConflicts.Other o, long nowSeconds, When.Style s) {
    return o.updatedAt > 0 ? capitalized(device(o)) + " · " + otherTime(o, nowSeconds, s) : capitalized(device(o));
  }

  public static String otherLabel (DraftConflicts.Other o) {
    return otherLabel(o, When.nowSeconds(), When.local());
  }

  /** The sheet's buttons, in order: [choice, words]. With nothing here (sent meanwhile) the two that make sense. */
  public static List<Object[]> choices (DraftConflicts.Other o, boolean phoneEmpty) {
    String device = possessive(device(o));
    List<Object[]> out = new ArrayList<>();
    if (phoneEmpty) {
      out.add(new Object[] {USE_OTHER, "Put " + device + " in the message field"});
      out.add(new Object[] {USE_PHONE, "Discard " + device});
      return out;
    }
    out.add(new Object[] {USE_PHONE, "Use this phone's"});
    out.add(new Object[] {USE_OTHER, "Use " + device});
    if (OFFER_PUT_BOTH) out.add(new Object[] {USE_BOTH, "Put both in the message field"});
    return out;
  }

  /** One copy as the sheet shows it. */
  public static final class Copy {
    public final String text, reply;
    public final int comments, files;

    Copy (String text, String reply, int comments, int files) {
      this.text = text;
      this.reply = reply;
      this.comments = comments;
      this.files = files;
    }

    /** The lines under the text: "Replies to “Sure”", "2 comments", "2 files on Laptop" (empty when none). */
    public List<String> details (String device) {
      List<String> out = new ArrayList<>();
      if (reply != null) out.add(reply.isEmpty() ? "Replies to a message" : "Replies to “" + reply + "”");
      if (comments > 0) out.add(TextComments.countText(comments));
      if (files > 0) out.add((files == 1 ? "1 file" : files + " files") + " on " + device);
      return out;
    }
  }

  public static Copy phoneCopy (TdApi.DraftMessage draft, List<TextComments.Comment> comments) {
    return new Copy(Drafts.text(draft), replyQuote(draft), comments != null ? comments.size() : 0, 0);
  }

  public static Copy otherCopy (DraftConflicts.Other o) {
    JSONObject d = o.draft();
    DraftSync.Remote r = DraftSync.parse(d);
    JSONArray files = d.optJSONArray("attachments");
    return new Copy(Drafts.text(r.draft), replyQuote(r.draft), r.comments.size(), files != null ? files.length() : 0);
  }

  /** The reply's quoted part ("" for a reply with no quote), null for no reply. */
  private static String replyQuote (TdApi.DraftMessage d) {
    if (d == null || Drafts.replyToMessageId(d) == 0) return null;
    TdApi.InputTextQuote q = ((TdApi.InputMessageReplyToMessage) d.replyTo).quote;
    return q != null && q.text != null && q.text.text != null ? q.text.text.trim() : "";
  }

  // "Put both in the message field"

  /** The two texts joined: his first (or the other's, {@link #PUT_BOTH_PHONE_FIRST}), a blank line between. */
  static TdApi.FormattedText bothTexts (TdApi.FormattedText mine, TdApi.FormattedText theirs) {
    TdApi.FormattedText first = PUT_BOTH_PHONE_FIRST ? mine : theirs, second = PUT_BOTH_PHONE_FIRST ? theirs : mine;
    String a = first != null && first.text != null ? first.text : "", b = second != null && second.text != null ? second.text : "";
    if (a.trim().isEmpty()) return second != null ? second : new TdApi.FormattedText("", new TdApi.TextEntity[0]);
    if (b.trim().isEmpty()) return first;
    String sep = "\n\n";
    List<TdApi.TextEntity> es = new ArrayList<>();
    if (first.entities != null) for (TdApi.TextEntity e : first.entities) es.add(e);
    int shift = a.length() + sep.length();
    if (second.entities != null) for (TdApi.TextEntity e : second.entities) es.add(new TdApi.TextEntity(e.offset + shift, e.length, e.type));
    return new TdApi.FormattedText(a + sep + b, es.toArray(new TdApi.TextEntity[0]));
  }

  /** Both drafts in one: the texts joined, this phone's reply (the other's when he has none). */
  static TdApi.DraftMessage bothDrafts (TdApi.DraftMessage mine, TdApi.DraftMessage theirs, int date) {
    TdApi.FormattedText text = bothTexts(formatted(mine), formatted(theirs));
    TdApi.InputMessageReplyTo reply = mine != null && mine.replyTo != null ? mine.replyTo : theirs != null ? theirs.replyTo : null;
    TdApi.DraftMessage d = new TdApi.DraftMessage(reply, date, new TdApi.DraftMessageContentText(text, null), 0, null);
    return Drafts.isEmpty(d) ? null : d;
  }

  /**
   * Both comment lists: his, then the other's. The same comment on both (same id, same words) once; the same id with
   * other words keeps both, the other's under a new id.
   */
  static List<TextComments.Comment> bothComments (List<TextComments.Comment> mine, List<TextComments.Comment> theirs) {
    List<TextComments.Comment> out = new ArrayList<>(mine);
    for (TextComments.Comment t : theirs) {
      TextComments.Comment same = null;
      for (TextComments.Comment m : mine) if (m.id.equals(t.id)) same = m;
      if (same == null) {
        out.add(t);
      } else if (!(same.text.equals(t.text) && same.quote.equals(t.quote) && same.messageId == t.messageId)) {
        out.add(new TextComments.Comment(java.util.UUID.randomUUID().toString(), t.chatId, t.messageId, t.start, t.end, t.quote, t.text, t.messageDate, t.fromBot, t.savedAt));
      }
    }
    return out;
  }

  private static TdApi.FormattedText formatted (TdApi.DraftMessage d) {
    return d != null && d.content instanceof TdApi.DraftMessageContentText ? ((TdApi.DraftMessageContentText) d.content).text : null;
  }
}
