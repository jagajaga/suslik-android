/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Settings ▸ Updates: the gateway's GET /api/v1/updates (owner only) — which release the server runs, the newest one,
 * what changed between them for the user, and the newest app builds the server offers. The screen's words live here.
 * An older server answers 404, a server whose connector does not report updates sends server: null: both are
 * [State#UNSUPPORTED], and the page still shows the app's own version.
 */
// feature: updates
public final class Updates {
  public static final String PATH = "/api/v1/updates";

  public enum State { UPDATE_AVAILABLE, UP_TO_DATE, NEVER_CHECKED, CHECK_FAILED, UNSUPPORTED }

  /** One release's user-facing lines (the server's "What's new"). */
  public static final class Release {
    public final String version;
    /** "YYYY-MM-DD" or null. */
    public final String date;
    public final List<String> added, fixed, security;

    public Release (String version, String date, List<String> added, List<String> fixed, List<String> security) {
      this.version = version;
      this.date = date;
      this.added = added;
      this.fixed = fixed;
      this.security = security;
    }

    public boolean isEmpty () {
      return added.isEmpty() && fixed.isEmpty() && security.isEmpty();
    }
  }

  /** "v1.2.0" or "untagged". */
  public final String running;
  public final String commit;
  /** null: never learnt. */
  public final String latest;
  public final boolean newer;
  /** Epoch seconds; 0: never checked. */
  public final long checkedAt;
  /** null, "never_checked" or "check_failed". */
  public final String problem;
  /** After the running release up to the newest, newest first. */
  public final List<Release> changes;
  /** What the running release brought; null when unknown. */
  public final Release current;
  /** The newest Android build the server offers; null when none. */
  public final String androidVersion;
  public final boolean updateNowAvailable;
  public final String updateNowDetail;
  private final boolean unsupported;

  private Updates (String running, String commit, String latest, boolean newer, long checkedAt, String problem,
                   List<Release> changes, Release current, String androidVersion, boolean updateNowAvailable,
                   String updateNowDetail, boolean unsupported) {
    this.running = running;
    this.commit = commit;
    this.latest = latest;
    this.newer = newer;
    this.checkedAt = checkedAt;
    this.problem = problem;
    this.changes = changes;
    this.current = current;
    this.androidVersion = androidVersion;
    this.updateNowAvailable = updateNowAvailable;
    this.updateNowDetail = updateNowDetail;
    this.unsupported = unsupported;
  }

  /** An older server (404): nothing to say about it. */
  public static Updates unsupported () {
    return unsupported(null);
  }

  private static Updates unsupported (String androidVersion) {
    return new Updates("", "", null, false, 0, null, Collections.emptyList(), null, androidVersion, false, "", true);
  }

  /** The gateway's answer. Throws on a body that is not the contract's JSON object. */
  public static Updates parse (String text) throws JSONException {
    JSONObject o = new JSONObject(text);
    JSONObject s = o.optJSONObject("server");
    JSONObject apps = o.optJSONObject("apps");
    JSONObject android = apps == null ? null : apps.optJSONObject("android");
    String androidVersion = android == null ? null : nullIfEmpty(str(android, "version"));
    // a gateway whose connector does not report updates (or has none) sends server: null, like an older one's 404
    if (s == null) return unsupported(androidVersion);
    List<Release> changes = new ArrayList<>();
    JSONArray a = s.optJSONArray("changes");
    if (a != null) {
      for (int i = 0; i < a.length(); i++) {
        JSONObject r = a.optJSONObject(i);
        if (r != null && !str(r, "version").isEmpty()) changes.add(release(r));
      }
    }
    JSONObject cur = s.optJSONObject("current");
    JSONObject now = s.optJSONObject("updateNow");
    if (now == null) now = o.optJSONObject("updateNow");
    String problem = str(s, "problem");
    return new Updates(
      str(s, "running"), str(s, "commit"), nullIfEmpty(str(s, "latest")), s.optBoolean("newer", false),
      s.isNull("checkedAt") ? 0 : s.optLong("checkedAt", 0), problem.isEmpty() ? null : problem,
      changes, cur == null || str(cur, "version").isEmpty() ? null : release(cur),
      androidVersion,
      now != null && now.optBoolean("available", false), now == null ? "" : str(now, "detail"), false);
  }

  private static Release release (JSONObject r) {
    String date = str(r, "date");
    return new Release(str(r, "version"), date.isEmpty() ? null : date, lines(r, "new"), lines(r, "fixed"), lines(r, "security"));
  }

  private static List<String> lines (JSONObject r, String key) {
    JSONArray a = r.optJSONArray(key);
    if (a == null) return Collections.emptyList();
    List<String> out = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) {
      String t = a.optString(i, "").trim();
      if (!t.isEmpty()) out.add(t);
    }
    return out;
  }

  private static String str (JSONObject o, String key) {
    return o.isNull(key) ? "" : o.optString(key, "").trim();
  }

  private static String nullIfEmpty (String s) {
    return s.isEmpty() ? null : s;
  }

  // ------------------------------------------------------------------ derived state

  public State state () {
    if (unsupported) return State.UNSUPPORTED;
    if (newer && latest != null) return State.UPDATE_AVAILABLE;
    if ("check_failed".equals(problem)) return State.CHECK_FAILED;
    if ("never_checked".equals(problem) || checkedAt == 0 && latest == null) return State.NEVER_CHECKED;
    return State.UP_TO_DATE;
  }

  /** The release whose notes the page shows: the ones still to come, or (up to date) what the running one brought. */
  public List<Release> shownReleases () {
    State st = state();
    if (st == State.UPDATE_AVAILABLE) return changes;
    if (st == State.UNSUPPORTED || current == null) return Collections.emptyList();
    return Collections.singletonList(current);
  }

  /** Whether the server offers an Android build newer than [appVersion] (this app's versionName). */
  public boolean appUpdate (String appVersion) {
    return androidVersion != null && compareVersions(androidVersion, appVersion) > 0;
  }

  // ------------------------------------------------------------------ the screen's words

  public String runningLine () {
    if (running.isEmpty() || "untagged".equals(running)) {
      return commit.isEmpty() ? "Running a development build" : "Running a development build (" + commit + ")";
    }
    return "Running " + running;
  }

  /** "Latest v1.3.0 · checked 3 h ago"; [nowMillis] the phone's clock. */
  public String latestLine (long nowMillis) {
    String checked = checkedAt == 0 ? null : ago(nowMillis - checkedAt * 1000L);
    if (latest != null) return checked == null ? "Latest " + latest : "Latest " + latest + " · checked " + checked;
    return checked == null ? "Not checked yet" : "Checked " + checked;
  }

  public String statusTitle () {
    switch (state()) {
      case UPDATE_AVAILABLE: return "Update available";
      case UP_TO_DATE: return "Suslik is up to date";
      case NEVER_CHECKED: return "Not checked for updates yet";
      case CHECK_FAILED: return "Couldn't check for updates";
      default: return "This server doesn't report updates yet";
    }
  }

  /** The section header over [r]'s notes. */
  public String releaseHeader (Release r) {
    String head = (state() == State.UPDATE_AVAILABLE ? "What's new in " : "In ") + r.version;
    String date = date(r.date);
    return date == null ? head : head + " · " + date;
  }

  public static String appUpdateLine (String version) {
    return "Version " + version + " is available";
  }

  public static String appVersionLine (String appVersion) {
    return "Version " + plain(appVersion);
  }

  /** A section's lines as bullets, one per line. */
  public static String bullets (List<String> lines) {
    StringBuilder b = new StringBuilder();
    for (String l : lines) {
      if (b.length() > 0) b.append('\n');
      b.append("• ").append(l);
    }
    return b.toString();
  }

  /** "just now", "12 min ago", "3 h ago", "2 d ago". */
  public static String ago (long millis) {
    long min = Math.max(0, millis) / 60_000L;
    if (min < 1) return "just now";
    if (min < 60) return min + " min ago";
    if (min < 48 * 60) return (min / 60) + " h ago";
    return (min / (24 * 60)) + " d ago";
  }

  private static final String[] MONTHS = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};

  /** "2026-11-28" → "Nov 28, 2026" (the app's English, like its other rows); null for none or a malformed one. */
  public static String date (String ymd) {
    if (ymd == null || !ymd.matches("\\d{4}-\\d{2}-\\d{2}")) return null;
    int m = Integer.parseInt(ymd.substring(5, 7));
    int d = Integer.parseInt(ymd.substring(8, 10));
    if (m < 1 || m > 12 || d < 1 || d > 31) return null;
    return String.format(Locale.ROOT, "%s %d, %s", MONTHS[m - 1], d, ymd.substring(0, 4));
  }

  /** "v2.1.4-debug" → "2.1.4". */
  public static String plain (String version) {
    if (version == null) return "";
    String v = version.trim();
    if (v.startsWith("v") || v.startsWith("V")) v = v.substring(1);
    int cut = v.indexOf('-');
    if (cut < 0) cut = v.indexOf('+');
    return cut < 0 ? v : v.substring(0, cut);
  }

  /** Dotted numeric comparison of [plain] versions ("2.10.0" > "2.9.1"); a non-number part counts as 0. */
  public static int compareVersions (String a, String b) {
    String[] x = plain(a).split("\\."), y = plain(b).split("\\.");
    for (int i = 0; i < Math.max(x.length, y.length); i++) {
      int c = Long.compare(part(x, i), part(y, i));
      if (c != 0) return c;
    }
    return 0;
  }

  private static long part (String[] p, int i) {
    if (i >= p.length) return 0;
    try {
      return Long.parseLong(p[i]);
    } catch (NumberFormatException e) {
      return 0;
    }
  }
}
