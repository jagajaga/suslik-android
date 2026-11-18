/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.Calendar;
import java.util.HashSet;
import java.util.Set;
import java.util.TimeZone;

/**
 * How much of a card the chat shows (owner, 2026-11-18: "this must be extended in the chat, not a popup"). A card is
 * a message in the list at full height: no inner scroll, no faded last row, no bottom sheet. A long checklist shows
 * its first {@link #SHOWN} rows and "Show all 24", which unfolds the rest in place; a list only a little longer
 * than that shows whole. An answered card is compact: its title and "✓ answer · date" (as the Mac shows it), and a
 * checklist keeps "Show the list" to see what was ticked, read-only, in place too.
 *
 * Unfolded cards are remembered per card for the process, as {@link CardDraft} keeps the ticks, so a card scrolled
 * away and back (or rebuilt when the chat's width changes) stays as the owner left it.
 */
// feature: chat.cards
public final class CardFold {
  private CardFold () { }

  /** Rows of a long open list shown before "Show all N". */
  public static final int SHOWN = 8;
  /** A list of up to SHOWN + SLACK rows shows whole: "Show all 9" to reveal one more row is worse than the row. */
  public static final int SLACK = 2;

  private static final Set<String> unfolded = new HashSet<>();

  /** Whether [card] has a fold at all: an open checklist longer than SHOWN + SLACK, or any answered checklist. */
  public static boolean folds (Card card) {
    if (!Card.CHECKLIST.equals(card.kind) || card.items.isEmpty()) return false;
    return card.answered() || card.items.size() > SHOWN + SLACK;
  }

  public static synchronized boolean unfolded (Card card) {
    return folds(card) && unfolded.contains(key(card));
  }

  /** Unfolds or folds [card]; the new state (false, and nothing kept, for a card without a fold). */
  public static synchronized boolean toggle (Card card) {
    if (!folds(card)) return false;
    String k = key(card);
    if (unfolded.remove(k)) return false;
    unfolded.add(k);
    return true;
  }

  public static synchronized void forgetAll () {
    unfolded.clear();
  }

  /** Open and answered are two views of a card: answering folds the list back to the result. */
  private static String key (Card card) {
    return card.id + (card.answered() ? "#answered" : "#open");
  }

  /** How many item rows the card draws now (0 for kinds without items). */
  public static int shownItems (Card card) {
    if (!Card.CHECKLIST.equals(card.kind)) return 0;
    int n = card.items.size();
    if (!folds(card) || unfolded(card)) return n;
    return card.answered() ? 0 : SHOWN;
  }

  /** The fold row's words: "Show all 24" / "Show the list (24)" while folded, "Show less" when unfolded. */
  public static String toggleText (Card card, boolean ru) {
    int n = card.items.size();
    if (unfolded(card)) return ru ? "Свернуть" : "Show less";
    if (card.answered()) return ru ? "Показать список (" + n + ")" : "Show the list (" + n + ")";
    return ru ? "Показать все " + n : "Show all " + n;
  }

  /**
   * Where the card's row must stand after a fold or unfold, as its top on screen. Unfolding keeps the card where it
   * was, so the new rows come in under the last one seen (the list would otherwise grow upwards, away from the
   * finger); folding keeps the fold row under the finger, which may sit far below the card's top.
   */
  public static int anchoredTop (boolean unfolding, int oldTop, int toggleYBefore, int toggleYAfter) {
    return unfolding ? oldTop : oldTop + toggleYBefore - toggleYAfter;
  }

  // ------------------------------------------------------------------ answered

  /** True when the answer was a cancel (✕ instead of ✓). */
  public static boolean cancelled (Card card) {
    return card.answer != null && Card.ACTION_CANCEL.equals(card.answer.action);
  }

  /** The answer without the gateway's leading mark: "Набросать 4 of 24", "Option 1", "Cancel". */
  public static String answerText (Card card) {
    if (card.answer == null) return "";
    String s = card.answer.summary.trim();
    for (String mark : new String[] {"✓", "✕", "✔", "✗"}) {
      if (s.startsWith(mark)) { s = s.substring(mark.length()).trim(); break; }
    }
    return s;
  }

  /** What follows the answer, lighter: " · 11:52", " · 18 Nov, 11:52", " · in Telegram · 3 Jan 2025". */
  public static String answerTail (Card card, boolean ru, long nowSeconds, TimeZone tz) {
    return answerTail(card, ru, nowSeconds, tz, null);
  }

  /** The clock time as the app shows it elsewhere (12 or 24 hours); null for "HH:mm". */
  public interface Clock {
    String time (long atSeconds);
  }

  public static String answerTail (Card card, boolean ru, long nowSeconds, TimeZone tz, Clock clock) {
    if (card.answer == null) return "";
    StringBuilder b = new StringBuilder();
    if ("telegram".equals(card.answer.via)) b.append(" · ").append(ru ? "в Telegram" : "in Telegram");
    if (card.answer.at > 0) b.append(" · ").append(when(card.answer.at, nowSeconds, ru, tz, clock));
    return b.toString();
  }

  private static final String[] MONTHS_EN = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
  private static final String[] MONTHS_RU = {"янв", "фев", "мар", "апр", "мая", "июн", "июл", "авг", "сен", "окт", "ноя", "дек"};

  /** "11:52" today, "18 Nov, 11:52" this year, "3 Jan 2025" before. */
  public static String when (long atSeconds, long nowSeconds, boolean ru, TimeZone tz) {
    return when(atSeconds, nowSeconds, ru, tz, null);
  }

  public static String when (long atSeconds, long nowSeconds, boolean ru, TimeZone tz, Clock clock) {
    Calendar at = Calendar.getInstance(tz);
    at.setTimeInMillis(atSeconds * 1000L);
    Calendar now = Calendar.getInstance(tz);
    now.setTimeInMillis(nowSeconds * 1000L);
    String time = clock != null ? clock.time(atSeconds) : String.format(java.util.Locale.ROOT, "%02d:%02d", at.get(Calendar.HOUR_OF_DAY), at.get(Calendar.MINUTE));
    if (at.get(Calendar.YEAR) == now.get(Calendar.YEAR) && at.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)) return time;
    String day = at.get(Calendar.DAY_OF_MONTH) + " " + (ru ? MONTHS_RU : MONTHS_EN)[at.get(Calendar.MONTH)];
    if (at.get(Calendar.YEAR) == now.get(Calendar.YEAR)) return day + ", " + time;
    return day + " " + at.get(Calendar.YEAR);
  }
}
