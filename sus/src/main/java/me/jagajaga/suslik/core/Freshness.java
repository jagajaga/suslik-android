/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The words of the one freshness indicator (app cache/SusSync) and of a page that has nothing saved yet, in English and
 * Russian (the offline-first contract shared with the Mac app): "Updating…", "Offline · updated 5 min ago", "Couldn't
 * update · Retry"; with nothing saved, "You're offline. This page hasn't been saved on this device yet." or "The server
 * didn't answer in 15 s." + "Try Again". Ages count in each language's plurals (1 день, 2 дня, 5 дней).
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

  public static String updating (boolean ru) {
    return ru ? "Обновление…" : "Updating…";
  }

  public static String couldNotUpdate (boolean ru) {
    return ru ? "Не удалось обновить" : "Couldn't update";
  }

  public static String retry (boolean ru) {
    return ru ? "Повторить" : "Retry";
  }

  public static String tryAgain (boolean ru) {
    return ru ? "Повторить" : "Try Again";
  }

  /** "Offline · updated 5 min ago"; [savedAt] 0 (unknown): "Offline". */
  public static String offline (long savedAt, long now, boolean ru) {
    String head = ru ? "Нет сети" : "Offline";
    if (savedAt <= 0) return head;
    return head + " · " + (ru ? "обновлено " : "updated ") + age(savedAt, now, ru);
  }

  /** "just now", "5 min ago", "3 h ago", "1 day ago", "12 days ago" (Russian: "только что", "5 мин назад", "3 ч назад", "1 день назад", "2 дня назад", "5 дней назад"). */
  public static String age (long then, long now, boolean ru) {
    long s = Math.max(0, (now - then) / 1000);
    if (s < 60) return ru ? "только что" : "just now";
    long m = s / 60;
    if (m < 60) return m + (ru ? " мин назад" : " min ago");
    long h = m / 60;
    if (h < 24) return h + (ru ? " ч назад" : " h ago");
    long d = h / 24;
    if (ru) return d + " " + ruPlural(d, "день", "дня", "дней") + " назад";
    return d + (d == 1 ? " day ago" : " days ago");
  }

  /** The Russian form for [n]: 1, 21, 101 день; 2–4, 22 дня; 5–20, 11–14 дней. */
  static String ruPlural (long n, String one, String few, String many) {
    long n100 = Math.abs(n) % 100, n10 = n100 % 10;
    if (n100 >= 11 && n100 <= 14) return many;
    if (n10 == 1) return one;
    if (n10 >= 2 && n10 <= 4) return few;
    return many;
  }

  /** A page with nothing saved whose load failed: what it says instead of a spinner. */
  public static String nothingSaved (Failure f, String serverMessage, boolean ru) {
    switch (f) {
      case OFFLINE:
        return ru ? "Нет сети. Эта страница ещё не сохранена на этом устройстве." : "You're offline. This page hasn't been saved on this device yet.";
      case TIMEOUT:
        return ru ? "Сервер не ответил за " + READ_TIMEOUT_S + " с." : "The server didn't answer in " + READ_TIMEOUT_S + " s.";
      case UNREACHABLE:
        return ru ? "Не удалось связаться с сервером." : "Couldn't reach the server.";
      default:
        return serverMessage != null && !serverMessage.isEmpty() ? serverMessage : (ru ? "Не удалось загрузить." : "Couldn't load.");
    }
  }

  /**
   * Whether a GET's answer may be kept on the phone: the server's answers, except the contract's secret-bearing routes
   * (Secrets, Secure, sign-in, a connection's login, anything about tokens) and the engine's local answers.
   */
  public static boolean keepable (String path) {
    if (path == null || !path.startsWith("/api/")) return false;
    String p = path.toLowerCase(Locale.ROOT);
    for (String s : SECRET) if (p.startsWith(s)) return false;
    return !p.contains("/login") && !p.contains("token");
  }

  private static final String[] SECRET = {"/api/v1/secrets", "/api/v1/secure", "/api/v1/auth", "/api/v1/pair"};

  /**
   * A change made offline that the server refused once it could be sent (it was taken back on screen): [what] the
   * engine's name for it ("title", "archived", "muted", "markedUnread", "read", or the app's request key).
   */
  public static String refused (String what, String serverMessage, boolean ru) {
    String thing;
    String w = what == null ? "" : what;
    if (w.equals("title")) thing = ru ? "Название чата не изменено" : "The chat's name was not changed";
    else if (w.equals("archived")) thing = ru ? "Архив не изменён" : "The archive was not changed";
    else if (w.equals("muted")) thing = ru ? "Звук чата не изменён" : "The chat's sound was not changed";
    else if (w.equals("markedUnread")) thing = ru ? "Отметка «непрочитано» не изменена" : "The unread mark was not changed";
    else if (w.startsWith("inbox:")) thing = ru ? "Входящие не изменены" : "The Inbox was not changed";
    else thing = ru ? "Изменение не сохранено" : "The change was not saved";
    return serverMessage != null && !serverMessage.isEmpty() ? thing + ": " + serverMessage : thing + ".";
  }

  public static boolean ru () {
    return "ru".equals(Locale.getDefault().getLanguage());
  }
}
