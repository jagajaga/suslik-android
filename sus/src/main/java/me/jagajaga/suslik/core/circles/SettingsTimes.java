/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

import me.jagajaga.suslik.core.When;

/**
 * Circles settings' two times (suslik/docs/API.md "Settings"): the daily summary's times (`digest.times`) and the quiet
 * hours (`quiet.from`, `quiet.to`), each "HH:MM" on a 24-hour clock in his home time zone, as desk-core keeps them and
 * the time pickers set them. Shown through {@link When#clock}, so the phone's 12/24-hour setting holds; never typed.
 */
public final class SettingsTimes {
  private SettingsTimes () {}

  /** A time as desk-core keeps it ("09:00"): [hour, minute], or null for anything else. */
  public static int[] parse (String hhmm) {
    if (hhmm == null || !hhmm.matches("\\d{2}:\\d{2}")) return null;
    int h = Integer.parseInt(hhmm.substring(0, 2)), m = Integer.parseInt(hhmm.substring(3));
    return h < 24 && m < 60 ? new int[] {h, m} : null;
  }

  /** What a time picker set, as desk-core keeps it. */
  public static String wire (int hour, int minute) {
    if (hour < 0 || hour > 23 || minute < 0 || minute > 59) throw new IllegalArgumentException("no such time");
    return String.format(Locale.ROOT, "%02d:%02d", hour, minute);
  }

  /** The daily summary's times in the settings answer's `digest`: the readable ones, earliest first, once each. */
  public static List<String> summary (JSONObject digest) {
    JSONArray a = digest == null ? null : digest.optJSONArray("times");
    TreeSet<String> out = new TreeSet<>();
    for (int i = 0; a != null && i < a.length(); i++) if (parse(a.optString(i)) != null) out.add(a.optString(i));
    return new ArrayList<>(out);
  }

  /** [times] with [old] (null: none) changed to [now]: earliest first, once each. */
  public static List<String> with (List<String> times, String old, String now) {
    if (parse(now) == null) throw new IllegalArgumentException("no such time");
    TreeSet<String> out = new TreeSet<>(times);
    if (old != null) out.remove(old);
    out.add(now);
    return new ArrayList<>(out);
  }

  /** [times] without [gone]; null when that would leave none (the summary always has a time: desk-core's default is two). */
  public static List<String> without (List<String> times, String gone) {
    List<String> out = new ArrayList<>(times);
    out.remove(gone);
    return out.isEmpty() || out.size() == times.size() ? null : out;
  }

  /** One kept time as the phone shows times ("9:00", "9:00 AM"). */
  public static String shown (String hhmm, When.Style s) {
    int[] t = parse(hhmm);
    if (t == null) throw new IllegalArgumentException("no such time");
    return When.clock(t[0], t[1], s);
  }

  /** The times as one line: "9:00", "9:00 and 19:00", "9:00, 13:00 and 19:00"; [and] is "{a} and {b}" in his language. */
  public static String line (List<String> times, When.Style s, String and) {
    List<String> shown = new ArrayList<>();
    for (String t : times) shown.add(shown(t, s));
    if (shown.isEmpty()) return null;
    if (shown.size() == 1) return shown.get(0);
    String head = String.join(", ", shown.subList(0, shown.size() - 1));
    return and.replace("{a}", head).replace("{b}", shown.get(shown.size() - 1));
  }

  /** The quiet hours in the settings answer: [from, to], or null when there are none (unset, turned off, or unreadable). */
  public static String[] quiet (JSONObject q) {
    if (q == null) return null;
    String from = q.optString("from"), to = q.optString("to");
    // equal ends are never quiet to desk-core (after_quiet): nothing to show as quiet hours
    return parse(from) != null && parse(to) != null && !from.equals(to) ? new String[] {from, to} : null;
  }
}
