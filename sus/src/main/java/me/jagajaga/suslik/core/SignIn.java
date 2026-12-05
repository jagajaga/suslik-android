/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * One sign-in, read as a whole ({@link SusEngine#signIn}) and never changed: its server and login, the sign-in's id, and
 * whose account it is. Where a request needs the server and the login, read this once and use both from that copy:
 * two separate reads can be of two sign-ins.
 */
public final class SignIn {
  public final String server;
  public final String token;
  /** This sign-in: {@link #id} of server and login. Same after a restart, new at every sign-in. */
  public final String id;
  /** Whose account ({@link #owner}); null until the server's {@code /me} has answered for this sign-in. */
  public final String owner;
  /** The account in words for the screen (server host and owner name); "" when not known. */
  public final String ownerLabel;

  SignIn (String server, String token, String owner, String ownerLabel) {
    this.server = server;
    this.token = token;
    this.id = id(server, token);
    this.owner = owner == null || owner.isEmpty() ? null : owner;
    this.ownerLabel = ownerLabel == null ? "" : ownerLabel;
  }

  /**
   * A sign-in's id: the server mints a new login at every sign-in (password, pairing, passkey) and never changes it,
   * and the login is kept in the session file, so this needs no saving of its own. One-way: it never carries the login.
   * Null when signed out.
   */
  public static String id (String server, String token) {
    if (server == null || server.isEmpty() || token == null || token.isEmpty()) return null;
    return hash(server + "\n" + token);
  }

  /**
   * Whose account: the server's own id with its user id ({@code /me}'s {@code server.id} and {@code user.id}). A server
   * too old to name itself is named by its address. Not the sign-in's account name: that differs by how you signed in.
   * Null when the user id isn't known.
   */
  public static String owner (String serverId, String serverUrl, String userId) {
    if (userId == null || userId.isEmpty()) return null;
    if (serverId != null && !serverId.isEmpty()) return hash("server:" + serverId + "\n" + userId);
    if (serverUrl == null || serverUrl.isEmpty()) return null;
    return hash("url:" + serverUrl + "\n" + userId);
  }

  /** The account in words: "owner on host" (or the host alone). */
  public static String ownerLabel (String serverUrl, String ownerName) {
    String host = serverUrl == null ? "" : serverUrl.replaceFirst("^[a-z]+://", "").replaceFirst("/.*$", "");
    if (ownerName == null || ownerName.trim().isEmpty()) return host;
    return ownerName.trim() + " on " + host;
  }

  private static String hash (String text) {
    try {
      byte[] d = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
      StringBuilder s = new StringBuilder();
      for (int i = 0; i < 16; i++) s.append(String.format("%02x", d[i] & 0xff));
      return s.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
