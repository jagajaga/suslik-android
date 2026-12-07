/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Settings ▸ Updates ▸ Your devices: GET /api/v1/updates' {@code devices}, one per paired device, with the version it
 * last reported and how far behind the newest release of its app it is. A device that quietly stopped updating is
 * shown as how many versions behind it is and for how long newer ones have been out; this device's own entry, when
 * it is that far behind, is said at the top of the page with a way to install the update. The words never say the
 * server's state name ("stuck"): they say what it means. An older server sends no {@code devices}: no section.
 */
// feature: updates
public final class DeviceUpdates {
  private DeviceUpdates () { }

  /** The server's judgement; anything it may add later reads as [UNKNOWN]. */
  public enum State { CURRENT, BEHIND, STUCK, UNKNOWN }

  /** What the device's app said about its own update check (the server keeps it from the device's diagnostics). */
  public static final class Check {
    /** Epoch seconds; 0: not said. */
    public final long checkedAt;
    /** Null: none said. */
    public final String problem;
    public final boolean pending;

    public Check (long checkedAt, String problem, boolean pending) {
      this.checkedAt = checkedAt;
      this.problem = problem;
      this.pending = pending;
    }
  }

  public static final class Device {
    public final long id;
    /** Null when the server has none. */
    public final String name;
    /** "mac", "android", "ios" or null. */
    public final String platform;
    /** The device asking: this phone. */
    public final boolean self;
    /** The version it last reported; null: none. */
    public final String version;
    /** The newest published release of its app; null when not tracked. */
    public final String latest;
    /** Published releases newer than its version (0 when current). */
    public final int behind;
    /** Epoch seconds the oldest newer release came out; 0: not known. */
    public final long behindSince;
    public final State state;
    /** Null: the app said nothing about its update check. */
    public final Check update;

    public Device (long id, String name, String platform, boolean self, String version, String latest, int behind,
                   long behindSince, State state, Check update) {
      this.id = id;
      this.name = name;
      this.platform = platform;
      this.self = self;
      this.version = version;
      this.latest = latest;
      this.behind = behind;
      this.behindSince = behindSince;
      this.state = state;
      this.update = update;
    }
  }

  // ------------------------------------------------------------------ reading

  /** The answer's {@code devices}, this device first; empty when there are none (an older server). Never throws. */
  public static List<Device> parse (JSONObject answer) {
    JSONArray a = answer == null ? null : answer.optJSONArray("devices");
    if (a == null) return Collections.emptyList();
    List<Device> out = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) {
      JSONObject d = a.optJSONObject(i);
      if (d == null) continue;
      JSONObject u = d.optJSONObject("update");
      Check check = u == null ? null : new Check(num(u, "checkedAt"), nullIfEmpty(str(u, "problem")), u.optBoolean("pending", false));
      Device device = new Device(num(d, "id"), nullIfEmpty(str(d, "name")), nullIfEmpty(str(d, "platform")),
        d.optBoolean("self", false), nullIfEmpty(str(d, "version")), nullIfEmpty(str(d, "latest")),
        (int) Math.max(0, Math.min(Integer.MAX_VALUE, num(d, "behind"))), num(d, "behindSince"), state(str(d, "state")), check);
      if (device.self) out.add(0, device); else out.add(device);
    }
    return out;
  }

  /** The server's state name; an unknown or missing one is [State#UNKNOWN]. */
  public static State state (String s) {
    switch (s == null ? "" : s.trim().toLowerCase(Locale.ROOT)) {
      case "current": return State.CURRENT;
      case "behind": return State.BEHIND;
      case "stuck": return State.STUCK;
      default: return State.UNKNOWN;
    }
  }

  /** This device's entry when it is far behind (the page's own warning); null otherwise. */
  public static Device selfWarning (List<Device> devices) {
    if (devices == null) return null;
    for (Device d : devices) if (d.self && d.state == State.STUCK) return d;
    return null;
  }

  /** Whether [d]'s row is a warning (its tile and words): far behind, not merely one release short. */
  public static boolean warns (Device d) {
    return d.state == State.STUCK;
  }

  // ------------------------------------------------------------------ the screen's words

  public static final String HEADER = "Your devices";
  public static final String INSTALL = "Install the update";
  public static final String UP_TO_DATE = "Up to date";
  public static final String NOT_REPORTED = "Version not reported";

  /** The row's title: its name, else what it is; this phone's says so. */
  public static String title (Device d) {
    String name = d.name != null ? d.name : kind(d.platform);
    return d.self ? name + " (this phone)" : name;
  }

  private static String kind (String platform) {
    if ("mac".equals(platform)) return "Mac";
    if ("android".equals(platform)) return "Android phone";
    if ("ios".equals(platform)) return "iPhone";
    return "Device";
  }

  /** "Version 2.1.135", or "Version not reported". */
  public static String versionLine (Device d) {
    String v = Updates.plain(d.version);
    return v.isEmpty() ? NOT_REPORTED : "Version " + v;
  }

  /** "Up to date", "Update available (2.1.172)", "34 versions behind"; null when the state says nothing (unknown). */
  public static String stateLine (Device d) {
    switch (d.state) {
      case CURRENT: return UP_TO_DATE;
      case BEHIND: return d.latest == null ? "Update available" : "Update available (" + Updates.plain(d.latest) + ")";
      case STUCK: return behind(d.behind);
      default: return null;
    }
  }

  /** "1 version behind", "34 versions behind"; a count the server did not give: "Not on the newest version". */
  static String behind (int n) {
    if (n <= 0) return "Not on the newest version";
    return n + (n == 1 ? " version behind" : " versions behind");
  }

  /** "Newer versions have been out for 3 days"; null when the server did not say since when. */
  public static String outFor (Device d, long nowSeconds) {
    if (d.behindSince <= 0) return null;
    long s = Math.max(0, nowSeconds - d.behindSince);
    return (d.behind == 1 ? "A newer version has been out for " : "Newer versions have been out for ") + duration(s);
  }

  /** "less than an hour", "1 hour", "5 hours", "1 day", "3 days": a span, never a server date. */
  public static String duration (long seconds) {
    long h = Math.max(0, seconds) / 3600;
    if (h < 1) return "less than an hour";
    if (h < 24) return h + (h == 1 ? " hour" : " hours");
    long d = h / 24;
    return d + (d == 1 ? " day" : " days");
  }

  /** The row's lines under its title: version and state, then (far behind) for how long newer ones have been out. */
  public static String lines (Device d, long nowSeconds) {
    String state = stateLine(d);
    boolean known = !Updates.plain(d.version).isEmpty(); // "-dev" says no version either
    String first = !known ? (state == null ? NOT_REPORTED : state) : state == null ? versionLine(d) : versionLine(d) + " · " + state;
    String out = warns(d) ? outFor(d, nowSeconds) : null;
    return out == null ? first : first + "\n" + out;
  }

  /** The own warning's line: "This phone is 34 versions behind." */
  public static String selfLine (Device d) {
    return "This phone is " + (d.behind > 0 ? behind(d.behind) : "not on the newest version") + ".";
  }

  /** The own warning's lines under it: for how long, and what this phone's own check said went wrong (if anything). */
  public static String selfDetail (Device d, long nowSeconds) {
    List<String> out = new ArrayList<>();
    String since = outFor(d, nowSeconds);
    if (since != null) out.add(since);
    String problem = problem(d);
    if (problem != null) out.add(problem);
    return String.join("\n", out);
  }

  /** What the device's check said went wrong, in plain words; null for nothing. A bare code reads as a sentence. */
  public static String problem (Device d) {
    String p = d.update == null ? null : d.update.problem;
    if (p == null || p.trim().isEmpty()) return null;
    p = p.trim();
    if (p.matches("[a-z_]+")) {
      switch (p) {
        case "check_failed": return "The last update check failed";
        case "never_checked": return "It hasn't checked for updates yet";
        case "checks_off": case "off": case "disabled": return UpdateCheckReport.CHECKS_OFF;
        default: return "Its last update check reported a problem";
      }
    }
    return Character.toUpperCase(p.charAt(0)) + p.substring(1);
  }

  private static long num (JSONObject o, String key) {
    return o.isNull(key) ? 0 : o.optLong(key, 0);
  }

  private static String str (JSONObject o, String key) {
    return o.isNull(key) ? "" : o.optString(key, "").trim();
  }

  private static String nullIfEmpty (String s) {
    return s.isEmpty() ? null : s;
  }
}
