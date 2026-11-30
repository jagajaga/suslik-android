/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * What a Reply typed on a notification may do (feature notify.actions). A notification remembers the sign-in it was
 * shown for; its reply is sent only while that same sign-in is the current one. Otherwise nothing is sent, and the
 * typed text is shown back to the user rather than lost.
 */
public final class NotifyReply {
  private NotifyReply () { }

  /** What to do with a typed reply. */
  public enum Decision {
    /** The notification's sign-in is the current one: send it. */
    SEND,
    /** Signed out, another sign-in, or a notification from before sign-ins were remembered: send nothing. */
    OTHER_SIGN_IN
  }

  /**
   * A short, one-way name of a sign-in (server and this device's token), for a notification's buttons. It names the
   * sign-in without carrying its token. Null when signed out.
   */
  public static String signIn (String server, String token) {
    if (server == null || server.isEmpty() || token == null || token.isEmpty()) return null;
    try {
      byte[] d = MessageDigest.getInstance("SHA-256").digest((server + "\n" + token).getBytes(StandardCharsets.UTF_8));
      StringBuilder s = new StringBuilder();
      for (int i = 0; i < 16; i++) s.append(String.format("%02x", d[i] & 0xff));
      return s.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** [shownFor] is the notification's {@link #signIn}; [server] and [token] are the current ones (null: signed out). */
  public static Decision decide (String shownFor, String server, String token) {
    String now = signIn(server, token);
    return shownFor != null && !shownFor.isEmpty() && shownFor.equals(now) ? Decision.SEND : Decision.OTHER_SIGN_IN;
  }

  /** The chat's draft with a reply that wasn't sent: the draft's own text is never replaced. */
  public static String draftWith (String draft, String reply) {
    if (draft == null || draft.trim().isEmpty()) return reply;
    if (draft.contains(reply)) return draft; // the same reply failed twice
    return draft + "\n\n" + reply;
  }
}
