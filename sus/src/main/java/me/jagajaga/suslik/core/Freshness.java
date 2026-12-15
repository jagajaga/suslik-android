/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONObject;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The words of the one freshness indicator (app cache/SusSync) and of a page that has nothing saved yet (the
 * offline-first contract shared with the Mac app): "Updating…", "Offline · updated 5 min ago", "Couldn't
 * update · Retry"; with nothing saved, "You're offline. This page hasn't been saved on this device yet." or "The server
 * didn't answer in 15 s." + "Try Again".
 */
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

  // ------------------------------------------------------------------------------------------ the words

  /**
   * The component's words in [lang] (a language tag, "ru-RU" → "ru"), from the resource freshness/words.json; English
   * when it has no pack for the language. Nothing here words anything itself (FreshnessWordsTest).
   */
  public static final class Words {
    private final JSONObject w;
    public final String lang;

    private Words (String lang, JSONObject w) {
      this.lang = lang;
      this.w = w;
    }

    /** [key]'s word with each {name} of [kv] (name, value, …) filled. */
    public String get (String key, Object... kv) {
      String s = w.optString(key, null);
      if (s == null) throw new IllegalStateException("freshness words have no " + key + " in " + lang);
      for (int i = 0; i + 1 < kv.length; i += 2) s = s.replace("{" + kv[i] + "}", String.valueOf(kv[i + 1]));
      return s;
    }

    /** [key]'s counted word for [n] ("<key>#<form>", circles Plural), {n} filled. */
    public String count (String key, long n) {
      String s = me.jagajaga.suslik.core.circles.Plural.word(k -> w.optString(k, null), key, n);
      if (s == null) throw new IllegalStateException("freshness words have no " + key + " for " + n + " in " + lang);
      return s;
    }
  }

  private static volatile JSONObject all;

  private static JSONObject all () {
    JSONObject a = all;
    if (a != null) return a;
    try (java.io.InputStream in = Freshness.class.getClassLoader().getResourceAsStream("freshness/words.json")) {
      if (in == null) throw new IllegalStateException("the freshness words are not in the build");
      java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      int n;
      while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
      a = new JSONObject(new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8)).getJSONObject("langs");
    } catch (Exception e) { // Android's JSONException is checked
      throw new IllegalStateException(e);
    }
    all = a;
    return a;
  }

  public static Words words (String lang) {
    String l = lang == null ? "en" : lang.toLowerCase(Locale.ROOT);
    int dash = l.indexOf('-');
    if (dash > 0) l = l.substring(0, dash);
    JSONObject langs = all();
    if (!langs.has(l)) l = "en";
    return new Words(l, langs.optJSONObject(l));
  }

  /** The words in the phone's language. */
  public static Words words () {
    return words(Locale.getDefault().getLanguage());
  }

  public static String updating () {
    return words().get("updating");
  }

  public static String couldNotUpdate () {
    return words().get("couldNotUpdate");
  }

  public static String retry () {
    return words().get("retry");
  }

  public static String tryAgain () {
    return words().get("tryAgain");
  }

  /** "Offline · updated 5 min ago"; [savedAt] 0 (unknown): "Offline". */
  public static String offline (long savedAt, long now) {
    Words w = words();
    return savedAt <= 0 ? w.get("offline") : w.get("offlineUpdated", "age", age(w, savedAt, now));
  }

  /** "just now", "5 min ago", "3 h ago", "1 day ago", "12 days ago"; [then], [now] in milliseconds. */
  public static String age (long then, long now) {
    return age(words(), then, now);
  }

  static String age (Words w, long then, long now) {
    long s = Math.max(0, now / 1000L - then / 1000L);
    if (s < 60) return w.get("age.now");
    long m = s / 60;
    if (m < 60) return w.get("age.min", "n", m);
    long h = m / 60;
    if (h < 24) return w.get("age.h", "n", h);
    return w.count("age.day", h / 24);
  }

  /** "Not signed in": a page asked before there is an account to ask with. */
  public static String notSignedIn () {
    return words().get("notSignedIn");
  }


  /** A page with nothing saved whose load failed: what it says instead of a spinner. */
  public static String nothingSaved (Failure f, String serverMessage) {
    Words w = words();
    switch (f) {
      case OFFLINE:
        return w.get("nothingSaved.offline");
      case TIMEOUT:
        return w.get("nothingSaved.timeout", "s", READ_TIMEOUT_S);
      case UNREACHABLE:
        return w.get("nothingSaved.unreachable");
      default:
        return serverMessage != null && !serverMessage.isEmpty() ? serverMessage : w.get("nothingSaved.server");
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
    String w = what == null ? "" : what;
    if (w.equals(SusEngine.ORGANISER_REFUSED) && serverMessage != null && !serverMessage.isEmpty()) return serverMessage; // a whole sentence
    String key;
    if (w.equals("title") || w.equals("archived") || w.equals("muted") || w.equals("markedUnread")) key = w;
    else if (w.startsWith("inbox:")) key = "inbox";
    else key = "other";
    Words words = words();
    String thing = words.get("refused." + key);
    return serverMessage != null && !serverMessage.isEmpty() ? words.get("refused.because", "thing", thing, "reason", serverMessage) : words.get("refused.alone", "thing", thing);
  }
}
