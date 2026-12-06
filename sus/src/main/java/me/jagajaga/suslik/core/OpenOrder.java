/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * Which chat a link, a notification or an Inbox answer may open (feature deeplinks): each opens once, in the sign-in it
 * came from, and a late one never moves him. An answer is late when it comes more than {@link #LATE_AFTER_MS} after his
 * tap, or after any touch or typing of his in the app since. A late answer offers "Open" instead (a notice); a newer
 * request replaces an older one without a notice; another sign-in drops it.
 *
 * <p>Links that arrive while the app can't show them yet (starting, a screen still moving, the recorder open) wait here,
 * one at a time, the newest kept ({@link #hold}, {@link #release}).
 */
public final class OpenOrder {
  // The owner's open questions, each switchable here.
  /** Q2: how long after his tap an answer may still move him. */
  public static final long LATE_AFTER_MS = 1_500;
  /**
   * Q1: true, an answer later than {@link #LATE_AFTER_MS} offers "Open" even if he only waited; false, it moves him
   * whenever he hasn't touched or typed anything since, however late.
   */
  public static final boolean LATE_BY_TIME = true;
  /** Q2: how long the "Open" notice stays, and how long a waiting link or answer is kept before it is dropped. */
  public static final long KEEP_MS = 30_000;

  /** What to do with an answer. */
  public enum Decision {
    /** In time and still his newest request: open it. */
    MOVE,
    /** Late: offer "Open" and leave him where he is. */
    NOTICE,
    /** A newer request came, or the sign-in changed: nothing. */
    DROP
  }

  /** What to do with the waiting link now. */
  public enum Release {
    /** Not yet: the app is still starting or busy, or the sign-in isn't known yet. */
    WAIT,
    /** Open it. */
    ROUTE,
    /** It waited past its time: offer "Open" (a tap of ours that carries its sign-in). */
    NOTICE,
    /** A tap from another sign-in: the chat list, nothing of the old one. */
    CHATS,
    /** Too old, or replaced, or late from outside: nothing. */
    DROP
  }

  public interface Clock {
    long now ();
  }

  /** One request: its number (newest wins), when he made it, how much he had touched by then, and its sign-in. */
  public static final class Ticket {
    public final long number;
    public final long at;
    final long touches;
    /** The sign-in it was made in ({@link SignIn#id}); null: a link from outside, which names none. */
    public final String signIn;
    /** Judged by his touches only, not by the time (a tap on the app's own Inbox list, whose answer may take a while). */
    final boolean byInputOnly;

    Ticket (long number, long at, long touches, String signIn, boolean byInputOnly) {
      this.number = number;
      this.at = at;
      this.touches = touches;
      this.signIn = signIn;
      this.byInputOnly = byInputOnly;
    }
  }

  /** A link waiting until the app can show it. */
  public static final class Held {
    public final String link;
    /** Our own tap (a notification's), which carries the sign-in it was shown for; false: from outside, unchecked. */
    public final boolean checked;
    public final String signIn;
    /** The app was already showing something when it came: waiting on a busy screen makes it late. */
    public final boolean judged;
    public final Ticket ticket;

    Held (String link, boolean checked, String signIn, boolean judged, Ticket ticket) {
      this.link = link;
      this.checked = checked;
      this.signIn = signIn;
      this.judged = judged;
      this.ticket = ticket;
    }
  }

  private static final OpenOrder SHARED = new OpenOrder(() -> System.nanoTime() / 1_000_000L);

  /** The app's one order. */
  public static OpenOrder shared () {
    return SHARED;
  }

  /** He touched or typed something in the app: every answer asked for before is late now. */
  public static void touch () {
    SHARED.touched();
  }

  private final Clock clock;
  private long number;
  private long touches;
  private Held held;

  public OpenOrder (Clock clock) {
    this.clock = clock;
  }

  /** A new request (a tap, a link) in [signIn] (null: from outside): it replaces every earlier one. */
  public synchronized Ticket ticket (String signIn) {
    return new Ticket(++number, clock.now(), touches, signIn, false);
  }

  /** As {@link #ticket}, for a tap in the app's own Inbox list: late only once he touches something else. */
  public synchronized Ticket tapInList (String signIn) {
    return new Ticket(++number, clock.now(), touches, signIn, true);
  }

  public synchronized void touched () {
    touches++;
  }

  /** The number of the newest request. */
  public synchronized long newest () {
    return number;
  }

  /** Whether [t] is no longer in time: he touched something since, or (by time) it is older than LATE_AFTER_MS. */
  synchronized boolean late (Ticket t) {
    if (touches > t.touches) return true;
    return LATE_BY_TIME && !t.byInputOnly && clock.now() - t.at > LATE_AFTER_MS;
  }

  /** An answer to [t], with [signInNow] the current sign-in's id (null: signed out). */
  public synchronized Decision decide (Ticket t, String signInNow) {
    if (t.signIn != null && !t.signIn.equals(signInNow)) return Decision.DROP;
    if (t.number < number) return Decision.DROP;
    return late(t) ? Decision.NOTICE : Decision.MOVE;
  }

  /** Whether a notice for [t] is past its time. */
  public synchronized boolean expired (Ticket t) {
    return clock.now() - t.at > KEEP_MS;
  }

  /**
   * Keeps [link] until the app can show it, in place of any link already waiting. [checked]: our own tap, carrying
   * [signIn] (null or "": a notification from before sign-ins were remembered). [judged]: the app was already showing
   * something.
   */
  public synchronized Held hold (String link, boolean checked, String signIn, boolean judged) {
    held = new Held(link, checked, signIn, judged, ticket(checked ? signIn : null));
    return held;
  }

  /** The link waiting, or null. */
  public synchronized Held held () {
    return held;
  }

  /**
   * What to do with the waiting link, given the current sign-in ([server], [token]; null: not known yet or signed
   * out) and whether the app can show it now ([free]: started, nothing moving, no recorder). Anything but WAIT takes
   * it out.
   */
  public synchronized Release release (String server, String token, boolean free) {
    Held h = held;
    if (h == null) return Release.WAIT;
    if (clock.now() - h.ticket.at > KEEP_MS) return out(Release.DROP);
    if (h.checked) {
      // Before the engine publishes the sign-in (a cold start) it is unknown, not another one: wait for it.
      if (SignIn.id(server, token) == null) return Release.WAIT;
      if (NotifyReply.decide(h.signIn, server, token) != NotifyReply.Decision.SEND) return out(Release.CHATS);
    }
    if (!free) return Release.WAIT;
    if (h.judged) {
      if (h.ticket.number < number) return out(Release.DROP);
      if (late(h.ticket)) return out(h.checked ? Release.NOTICE : Release.DROP);
    }
    return out(Release.ROUTE);
  }

  private Release out (Release r) {
    held = null;
    return r;
  }

  /** Forgets the waiting link (tests; signing out). */
  public synchronized void clear () {
    held = null;
  }
}
