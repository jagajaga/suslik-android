/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Every time, day and "ago" Suslik shows, in one place: in the phone's time zone and the app's date locale, with the
 * phone's 12/24-hour setting. Nothing else in the app formats a time for display (the guard {@code
 * LocalTimeGuardTest} fails on a formatter anywhere else).
 *
 * <p>The server sends times as epoch seconds or as ISO strings with their offset; a time is never shown in the server's
 * zone, and a timestamp is never cut to its first ten characters (that is the day in UTC, not the user's day). A bare
 * calendar day ("2026-12-05") is a day, not a moment, and is shown as that day.
 */
public final class When {
  private When () { }

  /** How the phone shows times: its zone, the app's date locale, 12 or 24 hours, and the locale's day patterns. */
  public static final class Style {
    public final ZoneId zone;
    public final Locale locale;
    public final boolean h24;
    /** A day this year ("d MMM": "5 Dec") and in another year ("d MMM y": "5 Dec 2025"), the locale's own order. */
    public final String dayPattern, dayYearPattern;

    public Style (ZoneId zone, Locale locale, boolean h24, String dayPattern, String dayYearPattern) {
      this.zone = zone;
      this.locale = locale;
      this.h24 = h24;
      this.dayPattern = dayPattern;
      this.dayYearPattern = dayYearPattern;
    }

    /** The same style in another zone and hour setting (a caller that was handed both). */
    public Style with (ZoneId zone, boolean h24) {
      return new Style(zone, locale, h24, dayPattern, dayYearPattern);
    }

    public Style with (ZoneId zone) {
      return with(zone, h24);
    }
  }

  /** Off the phone (tests, the demo's first frame): this JVM's zone, English, 24 hours, "5 Dec". */
  public static final Style DEFAULT = new Style(ZoneId.systemDefault(), Locale.ENGLISH, true, "d MMM", "d MMM y");

  private static volatile Supplier<Style> local = () -> DEFAULT.with(ZoneId.systemDefault());

  /** The app hands over how the phone shows times (read again on every call, so a change of zone or setting shows). */
  public static void use (Supplier<Style> style) {
    local = style == null ? () -> DEFAULT.with(ZoneId.systemDefault()) : style;
  }

  /** How the phone shows times now. */
  public static Style local () {
    Style s = local.get();
    return s == null ? DEFAULT : s;
  }

  /** Now, in epoch seconds. */
  public static long nowSeconds () {
    return clock.getAsLong();
  }

  private static final LongSupplier REAL = () -> System.currentTimeMillis() / 1000L;
  private static volatile LongSupplier clock = REAL;

  /** Tests: the moment it is (null: the real one again). A text with "5 Dec" in it gains its year on 1 January. */
  static void setClock (LongSupplier seconds) {
    clock = seconds == null ? REAL : seconds;
  }

  /** Today on the phone, as "2026-12-05" (the form the server's days come in). */
  public static String today () {
    return Instant.ofEpochSecond(nowSeconds()).atZone(local().zone).toLocalDate().toString();
  }

  // ---- reading the server's times

  /**
   * Epoch seconds of an ISO time: with its offset or "Z" it is that moment; a bare wall-clock time (servers before
   * they sent offsets) is read in the phone's zone; a bare day is its local midnight. -1 for none or a malformed one.
   */
  public static long parse (String iso) {
    return parse(iso, local().zone);
  }

  public static long parse (String iso, ZoneId zone) {
    if (iso == null) return -1;
    String s = iso.trim().replace(' ', 'T');
    if (s.isEmpty()) return -1;
    try {
      return OffsetDateTime.parse(s).toEpochSecond();
    } catch (DateTimeParseException ignored) { }
    try {
      return Instant.parse(s).getEpochSecond();
    } catch (DateTimeParseException ignored) { }
    try {
      return LocalDateTime.parse(s).atZone(zone).toEpochSecond();
    } catch (DateTimeParseException ignored) { }
    try {
      return LocalDate.parse(s).atStartOfDay(zone).toEpochSecond();
    } catch (DateTimeParseException ignored) { }
    return -1;
  }

  /** Whether [iso] is a bare calendar day ("2026-12-05"), not a moment. */
  public static boolean isDay (String iso) {
    return iso != null && iso.trim().matches("\\d{4}-\\d{2}-\\d{2}");
  }

  /** The phone's day of an ISO time or a bare day; null for none or a malformed one. */
  public static LocalDate localDay (String iso, ZoneId zone) {
    if (iso == null) return null;
    try {
      if (isDay(iso)) return LocalDate.parse(iso.trim());
    } catch (DateTimeParseException e) {
      return null;
    }
    long at = parse(iso, zone);
    return at < 0 ? null : Instant.ofEpochSecond(at).atZone(zone).toLocalDate();
  }

  // ---- showing them

  /** The clock time: "18:26", or "6:26 PM" with the 12-hour setting, one unbreakable unit ([unbreakable]). */
  public static String time (long epochSeconds, Style s) {
    ZonedDateTime t = Instant.ofEpochSecond(epochSeconds).atZone(s.zone);
    return unbreakable(DateTimeFormatter.ofPattern(s.h24 ? "H:mm" : "h:mm a", s.locale).format(t));
  }

  /** A wall-clock time with no day (a card's "20:30" field): "20:30" or "8:30 PM", one unbreakable unit. */
  public static String clock (int hour, int minute, Style s) {
    return unbreakable(DateTimeFormatter.ofPattern(s.h24 ? "H:mm" : "h:mm a", s.locale).format(java.time.LocalTime.of(hour, minute)));
  }

  /** No-break space: "6:26 PM" never wraps between its number and its AM/PM. */
  public static final char NBSP = '\u00a0';

  /**
   * A time as one unit a line never breaks inside: every space in it (a plain one, or the narrow no-break space some
   * locales put before AM/PM) becomes a no-break space. Every time this class shows goes through it ("1:45 / PM" split
   * across two lines on a phone, Notes' schedule, 5 Dec 2026).
   */
  public static String unbreakable (String time) {
    return time.replace(' ', NBSP).replace('\u202f', NBSP);
  }

  /** From this many run times a day a schedule says how many and the next one, not all of them (a wall of times). */
  static final int LISTED_TIMES = 2;

  public static String time (long epochSeconds) {
    return time(epochSeconds, local());
  }

  /** A day: "5 Dec", with its year when that is not this year ("5 Dec 2025"). */
  public static String day (LocalDate d, LocalDate today, Style s) {
    String pattern = today != null && d.getYear() == today.getYear() ? s.dayPattern : s.dayYearPattern;
    try {
      return DateTimeFormatter.ofPattern(pattern, s.locale).format(d);
    } catch (IllegalArgumentException | DateTimeException e) {
      return DateTimeFormatter.ofPattern(today != null && d.getYear() == today.getYear() ? DEFAULT.dayPattern : DEFAULT.dayYearPattern, s.locale).format(d);
    }
  }

  /** The phone's day of a moment: "5 Dec" / "5 Dec 2025". */
  public static String day (long epochSeconds, long nowSeconds, Style s) {
    return day(Instant.ofEpochSecond(epochSeconds).atZone(s.zone).toLocalDate(), Instant.ofEpochSecond(nowSeconds).atZone(s.zone).toLocalDate(), s);
  }

  public static String day (long epochSeconds) {
    return day(epochSeconds, nowSeconds(), local());
  }

  /**
   * A day or a moment from the server as the phone's day: "5 Dec" / "5 Dec 2025"; [today] "2026-12-05" (null: the
   * phone's). Null for none or a malformed one.
   */
  public static String day (String iso, String today, Style s) {
    LocalDate d = localDay(iso, s.zone);
    if (d == null) return null;
    if (today == null) return day(d, LocalDate.now(s.zone), s);
    // a [today] that is no day ("0000": always with the year) gives the day with its year
    return day(d, localDay(today, s.zone), s);
  }

  public static String day (String iso) {
    return day(iso, null, local());
  }

  /** A long day for a title: "2 December" this year, "28 November 2025" before. */
  public static String longDay (String iso, Style s) {
    LocalDate d = localDay(iso, s.zone);
    if (d == null) return null;
    boolean sameYear = d.getYear() == LocalDate.now(s.zone).getYear();
    String pattern = s.dayPattern.replace("MMM", "MMMM");
    String yearPattern = s.dayYearPattern.replace("MMM", "MMMM");
    // a pattern with "MMMM" already would gain a fifth M; keep it as it is then
    if (s.dayPattern.contains("MMMM")) pattern = s.dayPattern;
    if (s.dayYearPattern.contains("MMMM")) yearPattern = s.dayYearPattern;
    return DateTimeFormatter.ofPattern(sameYear ? pattern : yearPattern, s.locale).format(d);
  }

  /** A moment in full, for a file or a title that is read later: "5 Dec 2026, 18:26". */
  public static String full (long epochSeconds, Style s) {
    return day(Instant.ofEpochSecond(epochSeconds).atZone(s.zone).toLocalDate(), null, s) + ", " + time(epochSeconds, s);
  }

  public static String full (long epochSeconds) {
    return full(epochSeconds, local());
  }

  /**
   * A moment, as short as it can be: "18:26" today, "Mon 19:00" within the coming week, "28 Nov, 18:26" this year,
   * "3 Jan 2025" in another; a day's start (00:00, a limit that resets on the 1st) as the day alone.
   */
  public static String when (long epochSeconds, long nowSeconds, Style s) {
    ZonedDateTime t = Instant.ofEpochSecond(epochSeconds).atZone(s.zone);
    LocalDate today = Instant.ofEpochSecond(nowSeconds).atZone(s.zone).toLocalDate();
    long days = ChronoUnit.DAYS.between(today, t.toLocalDate());
    String time = time(epochSeconds, s);
    if (days == 0) return time;
    boolean midnight = t.getHour() == 0 && t.getMinute() == 0;
    if (days > 0 && days < 7 && !midnight) return DateTimeFormatter.ofPattern("EEE", s.locale).format(t) + " " + time;
    String date = day(t.toLocalDate(), today, s);
    if (midnight || t.getYear() != today.getYear()) return date;
    return date + ", " + time;
  }

  /**
   * A moment to wait for, with its day always said: "19:00" today, "Wed 9 Dec, 19:00" within the week, "9 Dec, 19:00"
   * later ("9 Dec 2027, 19:00" in another year). A pause's end and a next run on the Memory page.
   */
  public static String moment (long epochSeconds, long nowSeconds, Style s) {
    ZonedDateTime t = Instant.ofEpochSecond(epochSeconds).atZone(s.zone);
    LocalDate today = Instant.ofEpochSecond(nowSeconds).atZone(s.zone).toLocalDate();
    long days = ChronoUnit.DAYS.between(today, t.toLocalDate());
    String time = time(epochSeconds, s);
    if (days == 0) return time;
    String date = day(t.toLocalDate(), today, s);
    if (days > 0 && days < 7) date = DateTimeFormatter.ofPattern("EEE", s.locale).format(t) + " " + date;
    return date + ", " + time;
  }

  public static String when (long epochSeconds) {
    return when(epochSeconds, nowSeconds(), local());
  }

  /** "just now", "5 min ago", "3 h ago", "1 day ago", "12 days ago"; [then] and [now] in epoch seconds. */
  public static String ago (long thenSeconds, long nowSeconds) {
    long s = Math.max(0, nowSeconds - thenSeconds);
    if (s < 60) return "just now";
    long m = s / 60;
    if (m < 60) return m + " min ago";
    long h = m / 60;
    if (h < 24) return h + " h ago";
    long d = h / 24;
    return d + (d == 1 ? " day ago" : " days ago");
  }

  /** As [ago], with the seconds under a minute ("12 s ago"), for a line that ticks every second while it is watched. */
  public static String agoTicking (long thenSeconds, long nowSeconds) {
    long s = Math.max(0, nowSeconds - thenSeconds);
    return s < 60 ? s + " s ago" : ago(thenSeconds, nowSeconds);
  }

  /**
   * A schedule from the server's own fields (epoch seconds, never its clock text): "every 30 minutes", "every hour",
   * "daily at 13:00 and 17:00" (its next runs over the coming day, as clock times here); more than [LISTED_TIMES] times
   * a day as how many and the next one: "7 times a day · next at 16:45". Null for none.
   */
  public static String schedule (long everySeconds, long[] dailyEpochs, Style s) {
    if (everySeconds > 0) {
      long min = everySeconds / 60;
      if (min < 1) return "every few seconds";
      if (min < 60) return min == 1 ? "every minute" : "every " + min + " minutes";
      long h = min / 60;
      if (min % 60 == 0 && h < 24) return h == 1 ? "every hour" : "every " + h + " hours";
      if (min % (24 * 60) == 0) {
        long d = min / (24 * 60);
        return d == 1 ? "daily" : "every " + d + " days";
      }
      return "every " + min + " minutes";
    }
    if (dailyEpochs == null || dailyEpochs.length == 0) return null;
    long[] at = dailyEpochs.clone();
    java.util.Arrays.sort(at);
    // in the order of the day (00:00 first), not of the next run
    java.util.List<String> times = new java.util.ArrayList<>();
    java.util.List<Integer> minutes = new java.util.ArrayList<>();
    for (long e : at) {
      ZonedDateTime t = Instant.ofEpochSecond(e).atZone(s.zone);
      int m = t.getHour() * 60 + t.getMinute();
      if (!minutes.contains(m)) minutes.add(m);
    }
    java.util.Collections.sort(minutes);
    // the next run is the earliest of the next runs the server sent
    if (minutes.size() > LISTED_TIMES) return minutes.size() + " times a day · next at " + time(at[0], s);
    for (int m : minutes) times.add(clock(m / 60, m % 60, s));
    if (times.size() == 1) return "daily at " + times.get(0);
    return "daily at " + String.join(", ", times.subList(0, times.size() - 1)) + " and " + times.get(times.size() - 1);
  }
}
