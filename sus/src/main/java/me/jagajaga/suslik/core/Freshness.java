/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The words of the one freshness indicator (app cache/SusSync) and of a page that has nothing saved yet (the
 * offline-first contract shared with the Mac app): "Updating…", "Offline · updated 5 min ago", "Couldn't
 * update · Retry"; with nothing saved, "You're offline. This page hasn't been saved on this device yet." or "The server
 * didn't answer in 15 s." + "Try Again".
 */
// feature: cache.offline
public final class Freshness {
  private Freshness () { }

  /** Why a request failed, as the screen tells it. */
  public enum Failure {
    /** The phone has no network: "Offline". */
    OFFLINE,
    /** The phone is online but the server cannot be reached (unknown host, refused, reset). */
    UNREACHABLE,
    /** The server or the way to it did not answer in time. */
    TIMEOUT,
    /** The server answered with an error. */
    SERVER
  }

  /** The interactive read timeout the words name (seconds); GatewayBackend's total timeout for a screen's GET. */
  public static final int READ_TIMEOUT_S = 15;

  private static final Pattern TIMEOUT = Pattern.compile("(?i)time(d)?\\s?out|after \\d+ ?ms");

  /**
   * A failure as the engine reports it (TdApi.Error: code 0 is no answer at all; its message says if it timed out).
   * OFFLINE here means no answer; the app tells it from UNREACHABLE by whether the phone has a network (SusNet).
   */
  public static Failure of (int code, String message) {
    if (code != 0) return Failure.SERVER;
    if (message != null && TIMEOUT.matcher(message).find()) return Failure.TIMEOUT;
    return Failure.OFFLINE;
  }

  public static String updating () {
    return "Updating…";
  }

  public static String couldNotUpdate () {
    return "Couldn't update";
  }

  public static String retry () {
    return "Retry";
  }

  public static String tryAgain () {
    return "Try Again";
  }

  /** "Offline · updated 5 min ago"; [savedAt] 0 (unknown): "Offline". */
  public static String offline (long savedAt, long now) {
    String head = "Offline";
    if (savedAt <= 0) return head;
    return head + " · updated " + age(savedAt, now);
  }

  /** "just now", "5 min ago", "3 h ago", "1 day ago", "12 days ago". */
  public static String age (long then, long now) {
    long s = Math.max(0, (now - then) / 1000);
    if (s < 60) return "just now";
    long m = s / 60;
    if (m < 60) return m + " min ago";
    long h = m / 60;
    if (h < 24) return h + " h ago";
    long d = h / 24;
    return d + (d == 1 ? " day ago" : " days ago");
  }


  /** A page with nothing saved whose load failed: what it says instead of a spinner. */
  public static String nothingSaved (Failure f, String serverMessage) {
    switch (f) {
      case OFFLINE:
        return "You're offline. This page hasn't been saved on this device yet.";
      case TIMEOUT:
        return "The server didn't answer in " + READ_TIMEOUT_S + " s.";
      case UNREACHABLE:
        return "Couldn't reach the server.";
      default:
        return serverMessage != null && !serverMessage.isEmpty() ? serverMessage : "Couldn't load.";
    }
  }

  /**
   * Whether a GET's answer may be kept on the phone: the server's answers, except the contract's secret-bearing routes
   * (Secrets, Secure, sign-in, all of Connections: its answers carry login links, QR codes and OAuth state, and the
   * server sends them no-store; its pages keep their own scrubbed copy, Connect.cacheable), anything about tokens, and
   * the engine's local answers.
   */
  public static boolean keepable (String path) {
    if (path == null || !path.startsWith("/api/")) return false;
    String p = path.toLowerCase(Locale.ROOT);
    for (String s : SECRET) if (p.startsWith(s)) return false;
    return !p.contains("/login") && !p.contains("token");
  }

  /** [keepable], and the server did not forbid it: a Cache-Control with no-store ([cacheControl] null: none sent). */
  public static boolean keepable (String path, String cacheControl) {
    if (!keepable(path)) return false;
    if (cacheControl == null) return true;
    for (String d : cacheControl.split(",")) {
      if (d.trim().toLowerCase(Locale.ROOT).equals("no-store")) return false;
    }
    return true;
  }

  /** The file a cache entry [key] ("people", "meeting-<id>", a request path) is kept in: readable, and unique per key. */
  public static String cacheFileName (String key) {
    String readable = key.replaceAll("[^A-Za-z0-9._-]", "_");
    if (readable.length() > 60) readable = readable.substring(0, 60);
    try {
      byte[] d = java.security.MessageDigest.getInstance("SHA-256").digest(key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
      StringBuilder hex = new StringBuilder();
      for (int i = 0; i < 5; i++) hex.append(String.format(Locale.ROOT, "%02x", d[i] & 0xff));
      return readable + "-" + hex + ".json";
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * Deletes entry [key] (its file, ETag and an unfinished write) from every account's folder under [root]
   * (files/sus-cache); how many files went.
   */
  public static int forget (java.io.File root, String key) {
    java.io.File[] accounts = root == null ? null : root.listFiles(java.io.File::isDirectory);
    if (accounts == null) return 0;
    String name = cacheFileName(key);
    int gone = 0;
    for (java.io.File a : accounts) {
      for (String n : new String[] {name, name + ".etag", name + ".tmp"}) {
        java.io.File f = new java.io.File(a, n);
        if (f.isFile() && f.delete()) gone++;
      }
    }
    return gone;
  }

  private static final String[] SECRET = {"/api/v1/secrets", "/api/v1/secure", "/api/v1/auth", "/api/v1/pair", "/api/v1/connect"};

  /**
   * A change made offline that the server refused once it could be sent (it was taken back on screen): [what] the
   * engine's name for it ("title", "archived", "muted", "markedUnread", "read", or the app's request key).
   */
  public static String refused (String what, String serverMessage) {
    String thing;
    String w = what == null ? "" : what;
    if (w.equals("title")) thing = "The chat's name was not changed";
    else if (w.equals("archived")) thing = "The archive was not changed";
    else if (w.equals("muted")) thing = "The chat's sound was not changed";
    else if (w.equals("markedUnread")) thing = "The unread mark was not changed";
    else if (w.startsWith("inbox:")) thing = "The Inbox was not changed";
    else thing = "The change was not saved";
    return serverMessage != null && !serverMessage.isEmpty() ? thing + ": " + serverMessage : thing + ".";
  }
}
