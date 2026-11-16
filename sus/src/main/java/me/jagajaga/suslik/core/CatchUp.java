/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * Catching up on a chat after the live stream was down (app in the background with push on, screen
 * off, network change, a dead socket). The chat list says which chats moved; for each chat whose
 * messages this phone holds, the messages after a cursor are fetched and applied as ordinary updates.
 * Pure rules, JVM-tested (CatchUpTest); the engine does the fetching.
 */
// feature: chat.stream
final class CatchUp {
  private CatchUp () { }

  /** Pages of {@link #PAGE} after one cursor before the chat is reloaded from its head instead. */
  static final int MAX_PAGES = 10;
  static final int PAGE = 100;

  /**
   * Where to fetch from: the newest message held, or just before the oldest held message that is
   * still streaming (its final text may have arrived while the stream was down).
   */
  static long cursor (NavigableMap<Long, SusModel.MessageInfo> held) {
    if (held.isEmpty()) return 0;
    long cursor = held.lastKey();
    for (SusModel.MessageInfo m : held.values()) {
      if (m.streaming) {
        cursor = Math.min(cursor, m.id - 1);
        break; // values are in id order: the first streaming one is the oldest
      }
    }
    return cursor;
  }

  /** How many of the newest held messages a recheck fetches again. */
  static final int RECHECK = 20;

  /**
   * Where a recheck fetches from: before the newest {@link #RECHECK} held messages (or the normal cursor, if that is
   * earlier). A message can change after a newer one exists — the gateway adds a reply's files once its transcript
   * row is read, which can be after the bot's next message (owner, 2026-11-15: seven photos on an earlier reply never
   * showed) — and the chat row's last message then says nothing changed.
   */
  static long recheckCursor (NavigableMap<Long, SusModel.MessageInfo> held) {
    long cursor = cursor(held);
    if (held.isEmpty()) return cursor;
    int n = 0;
    long from = held.lastKey();
    for (Long id : held.descendingKeySet()) {
      from = id;
      if (++n >= RECHECK) break;
    }
    return Math.min(cursor, from - 1);
  }

  /**
   * Whether a chat whose messages this phone holds is behind the server's chat row. Chats with
   * nothing held need nothing: their history is fetched fresh when opened.
   */
  static boolean needed (NavigableMap<Long, SusModel.MessageInfo> held, SusModel.MessageInfo serverLast) {
    if (held.isEmpty()) return false;
    for (SusModel.MessageInfo m : held.values()) {
      if (m.streaming) return true;
    }
    if (serverLast == null) return false;
    if (serverLast.id > held.lastKey()) return true;
    SusModel.MessageInfo mine = held.get(serverLast.id);
    return mine != null && !sameContent(mine, serverLast);
  }

  /**
   * What to apply from a fetched page, in id order: one copy per id (the most finished one), none
   * that the phone already holds as is, none that would take a reply back to an earlier state.
   */
  static List<SusModel.MessageInfo> toApply (NavigableMap<Long, SusModel.MessageInfo> held, List<SusModel.MessageInfo> fetched) {
    TreeMap<Long, SusModel.MessageInfo> byId = new TreeMap<>();
    for (SusModel.MessageInfo m : fetched) {
      SusModel.MessageInfo other = byId.get(m.id);
      if (other == null || !behind(m, other)) byId.put(m.id, m); // on a tie the later copy wins
    }
    List<SusModel.MessageInfo> out = new ArrayList<>();
    for (SusModel.MessageInfo m : byId.values()) {
      SusModel.MessageInfo mine = held.get(m.id);
      if (mine != null && (sameContent(mine, m) || stale(mine, m))) continue;
      out.add(m);
    }
    return out;
  }

  /**
   * A copy of a reply that is behind the one held: still streaming and a strict prefix of what is
   * shown (a late streaming event, or the gateway's paced reveal, arriving after the final text); or
   * finished with the same text but fewer files. The gateway only ever adds a bot's files to its
   * message (the transcript row lands after the streamed text), so a fetch read just before that and
   * answered after the live update carries no news (owner, 2026-11-07: the PDF never showed).
   */
  static boolean stale (SusModel.MessageInfo held, SusModel.MessageInfo incoming) {
    if (held == null) return false;
    if (!incoming.streaming) {
      return !held.streaming && incoming.attachments.size() < held.attachments.size()
        && (held.text == null ? incoming.text == null : held.text.equals(incoming.text));
    }
    String shown = held.text == null ? "" : held.text;
    String next = incoming.text == null ? "" : incoming.text;
    if (!held.streaming) return shown.startsWith(next);
    return shown.length() > next.length() && shown.startsWith(next);
  }

  /** [a] is less finished than [b]: streaming while [b] is not, or streaming with shorter text. */
  private static boolean behind (SusModel.MessageInfo a, SusModel.MessageInfo b) {
    if (a.streaming != b.streaming) return a.streaming;
    return a.streaming && length(a) < length(b);
  }

  private static int length (SusModel.MessageInfo m) {
    return m.text == null ? 0 : m.text.length();
  }

  /**
   * A history request anchored at [from] (gateway id) with [offset] &lt; 0 wants newer messages than the window
   * holds, and the window does not reach the chat's newest message: they must be fetched (Telegram X opens a chat
   * with unread messages at the read position, so this is how an unread reply gets on screen).
   */
  static boolean needsNewer (NavigableMap<Long, SusModel.MessageInfo> held, long from, int offset, SusModel.MessageInfo serverLast) {
    if (offset >= 0 || from == Long.MAX_VALUE || serverLast == null || serverLast.id <= from) return false;
    if (!held.isEmpty() && held.lastKey() >= serverLast.id) return false;
    return held.tailMap(from, false).size() < -offset;
  }

  /** Same text, streaming state and files (what the bubble shows). */
  static boolean sameBody (SusModel.MessageInfo a, SusModel.MessageInfo b) {
    return a.streaming == b.streaming && (a.text == null ? b.text == null : a.text.equals(b.text)) && a.attachments.size() == b.attachments.size()
      && sameCard(a.card, b.card) && Widget.same(a.widget, b.widget);
  }

  /** A card that came, went, or changed (answered on another device or in Telegram) is a change of the message. */
  static boolean sameCard (Card a, Card b) {
    return a == null ? b == null : b != null && a.json.equals(b.json);
  }

  /** Same body and the same delivery state. */
  static boolean sameContent (SusModel.MessageInfo a, SusModel.MessageInfo b) {
    return sameBody(a, b) && !Delivery.changed(a, b);
  }
}
