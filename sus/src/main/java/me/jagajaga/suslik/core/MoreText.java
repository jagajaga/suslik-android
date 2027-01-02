package me.jagajaga.suslik.core;

/** What the More page says: its greeting and the short lines on its tiles and rows. */
public final class MoreText {
  private MoreText () { }

  /** By the hour of the day, 0 to 23. */
  public static String greeting (int hour) {
    return hour >= 5 && hour < 12 ? "Good morning" : hour >= 12 && hour < 18 ? "Good afternoon" : hour >= 18 && hour < 23 ? "Good evening" : "Good night";
  }

  /** "14 people", "1 person"; null for none or not known yet. */
  public static String count (Integer n, String one, String many) {
    return n == null || n <= 0 ? null : n + " " + (n == 1 ? one : many);
  }

  /** A meeting's length in seconds: "45 min", "1 h", "1 h 20 min"; null when unknown or under half a minute. */
  public static String length (Double seconds) {
    long min = seconds == null ? 0 : Math.round(seconds / 60);
    if (min <= 0) return null;
    if (min < 60) return min + " min";
    return min / 60 + " h" + (min % 60 == 0 ? "" : " " + min % 60 + " min");
  }

  /** {@code day} as When.day gives it. */
  public static String met (String day) {
    if (day == null || day.isEmpty()) return "";
    return "Met " + ("Today".equals(day) || "Yesterday".equals(day) ? day.toLowerCase(java.util.Locale.ENGLISH) : day);
  }
}
