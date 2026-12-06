/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;

import java.util.Arrays;

/**
 * The composer's side of the shared draft (owner, 2026-11-18: "make unsent message also shared between devices"):
 * when it saves while typing, and whether another device's draft may replace what it holds. Never overwrite text he
 * is typing right now: the composer counts as being edited while it has the keyboard focus and a key went in less
 * than {@link #IDLE_MS} ago, or a save is still waiting; then it keeps its own text and saves it with
 * the draft it started from ({@link SusFunctions.SaveDraft}), and the engine keeps both versions for him to pick.
 * Otherwise the newest draft (the server's) is shown.
 */
// feature: chats.sync.drafts
public final class ComposerSync {
  /** A save this long after the last key while typing (the other device then has it within about a second). */
  public static final long SAVE_DELAY_MS = 500;
  /** No key for this long: the composer is idle and another device's newer draft may replace its text. */
  public static final long IDLE_MS = 5_000;

  private ComposerSync () { }

  /** Whether another device's draft may replace the composer's text now (times from one monotonic clock, ms). */
  public static boolean mayReplace (boolean focused, long lastKeyAt, long now, boolean savePending) {
    if (!focused) return true;
    if (savePending) return false;
    return lastKeyAt <= 0 || now - lastKeyAt >= IDLE_MS;
  }

  /** {@link #sameDraft(TdApi.FormattedText, TdApi.InputMessageReplyTo, TdApi.FormattedText, TdApi.InputMessageReplyTo)} of two whole ones (null: none). */
  static boolean sameDraft (TdApi.DraftMessage a, TdApi.DraftMessage b) {
    return sameDraft(text(a), a != null ? a.replyTo : null, text(b), b != null ? b.replyTo : null);
  }

  private static TdApi.FormattedText text (TdApi.DraftMessage d) {
    return d != null && d.content instanceof TdApi.DraftMessageContentText ? ((TdApi.DraftMessageContentText) d.content).text : null;
  }

  /** Whether two drafts hold the same text (with its entities) and reply, so showing one over the other changes nothing. */
  public static boolean sameDraft (TdApi.FormattedText a, TdApi.InputMessageReplyTo replyA, TdApi.FormattedText b, TdApi.InputMessageReplyTo replyB) {
    String ta = a != null && a.text != null ? a.text : "", tb = b != null && b.text != null ? b.text : "";
    if (!ta.equals(tb)) return false;
    if (!sameEntities(a != null ? a.entities : null, b != null ? b.entities : null)) return false;
    return replyKey(replyA).equals(replyKey(replyB));
  }

  private static boolean sameEntities (TdApi.TextEntity[] a, TdApi.TextEntity[] b) {
    int na = a != null ? a.length : 0, nb = b != null ? b.length : 0;
    if (na != nb) return false;
    for (int i = 0; i < na; i++) {
      TdApi.TextEntity x = a[i], y = b[i];
      if (x.offset != y.offset || x.length != y.length || x.type.getConstructor() != y.type.getConstructor()) return false;
      if (x.type instanceof TdApi.TextEntityTypeTextUrl && !((TdApi.TextEntityTypeTextUrl) x.type).url.equals(((TdApi.TextEntityTypeTextUrl) y.type).url)) return false;
    }
    return true;
  }

  private static String replyKey (TdApi.InputMessageReplyTo r) {
    long id = 0;
    TdApi.InputTextQuote q = null;
    if (r instanceof TdApi.InputMessageReplyToMessage) {
      id = ((TdApi.InputMessageReplyToMessage) r).messageId;
      q = ((TdApi.InputMessageReplyToMessage) r).quote;
    } else if (r instanceof TdApi.InputMessageReplyToExternalMessage) {
      id = ((TdApi.InputMessageReplyToExternalMessage) r).messageId;
      q = ((TdApi.InputMessageReplyToExternalMessage) r).quote;
    }
    String quote = q != null && q.text != null && q.text.text != null ? q.text.text : "";
    return id + "|" + Arrays.asList(quote);
  }
}
