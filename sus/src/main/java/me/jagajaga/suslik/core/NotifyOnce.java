/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.HashMap;
import java.util.Map;

/**
 * One notification per reply, also when the process dies half-way: a reply is posted first and marked afterwards, on
 * disk, so a death in between can only bring the same reply here again, never lose it. A post that fails leaves no
 * mark, so the next catch-up tries it again. With notifications off a reply is only marked: turning them back on
 * brings no flood of old replies.
 *
 * The marks are each chat's newest notified reply (TDLib message ids), and whose account they are ({@link
 * Store#marksFor}, the session's owner: the same account keeps its marks over a new sign-in token). Pure (JVM-tested);
 * app notify/SusNotifier keeps them in its preferences and posts.
 */
// feature: notify.push
public final class NotifyOnce {
  private NotifyOnce () { }

  /** The marks, kept on disk. */
  public interface Store {
    /** The newest reply of [chatId] marked as notified (or known), 0 if none. */
    long marked (long chatId);

    /** Whose account the marks are ({@link SignIn#owner}), "" if not known. */
    String marksFor ();

    /**
     * Writes [marks] (chat id to message id) and, unless null, [marksFor], in one write that is on disk when this
     * returns; [fresh]: every other mark goes first.
     */
    void write (Map<Long, Long> marks, String marksFor, boolean fresh);

    /** Signed out: every mark and whose they are go. */
    void clear ();
  }

  /** Shows the notification; false when it could not be shown. */
  public interface Post {
    boolean post ();
  }

  /**
   * Notifies [messageId] of [chatId] unless it is marked; [enabled]: notifications can be shown at all (the app's
   * switch, Android's, the permission). Returns whether it was posted.
   */
  public static boolean notify (Store store, long chatId, long messageId, boolean enabled, Post post) {
    if (store.marked(chatId) >= messageId) return false;
    if (enabled && !post.post()) return false; // nothing shown, nothing marked: the next catch-up tries again
    Map<Long, Long> mark = new HashMap<>();
    mark.put(chatId, messageId);
    store.write(mark, null, false);
    return enabled;
  }

  /** Whether the marks are [owner]'s: false for the first sign-in, another account, or marks older than this. */
  public static boolean marksFor (Store store, String owner) {
    return owner != null && !owner.isEmpty() && owner.equals(store.marksFor());
  }

  /** Marks [newest] (chat id to message id) as known without posting; a mark only ever goes up. */
  public static void markKnown (Store store, Map<Long, Long> newest) {
    Map<Long, Long> higher = new HashMap<>();
    for (Map.Entry<Long, Long> e : newest.entrySet()) {
      if (store.marked(e.getKey()) < e.getValue()) higher.put(e.getKey(), e.getValue());
    }
    if (!higher.isEmpty()) store.write(higher, null, false);
  }

  /**
   * The first chat list of [owner]'s marks: what each chat holds now is known, silently, and the marks become his (any
   * other account's go).
   */
  public static void seed (Store store, String owner, Map<Long, Long> newest) {
    store.write(new HashMap<>(newest), owner, true);
  }
}
