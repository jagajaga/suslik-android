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

/**
 * Settings ▸ Updates: the gateway's GET /api/v1/updates (owner only) — which release the server runs, the newest one,
 * what changed between them for the user, and the newest app builds the server offers. The screen's words live here.
 * An older server answers 404, a server whose connector does not report updates sends server: null: both are
 * [State#UNSUPPORTED], and the page still shows the app's own version. The server's release channel (channel:
 * "stable" or "upstream"; null from an older server) is changed with PUT /api/v1/updates/channel ([CHANNEL_PATH]).
 */
// feature: updates
public final class Updates {
  public static final String PATH = "/api/v1/updates";
  /** PUT {"channel": "stable"|"upstream"}: 200 {"channel": ...}; 400 bad_channel, 403 owner_only, 503 connector_unreachable. */
  public static final String CHANNEL_PATH = "/api/v1/updates/channel";
  /** Tested releases only (GitHub's full releases). */
  public static final String STABLE = "stable";
  /** Every new build as soon as it is out (GitHub's prereleases too). */
  public static final String UPSTREAM = "upstream";
  /** The choices, in the order the page offers them. */
  public static final String[] CHANNELS = {STABLE, UPSTREAM};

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

  /** One day of a development build's changes (server.whatsNew.days): the Changelog lines merged that day. */
  public static final class Day {
    /** "YYYY-MM-DD". */
    public final String date;
    public final List<String> items;

    public Day (String date, List<String> items) {
      this.date = date;
      this.items = items;
    }
  }

  /** A published app build and its notes (apps.android.releases). */
  public static final class AppRelease {
    public final String version;
    /** The build number; 0 when not given. */
    public final long build;
    /** "YYYY-MM-DD" or null. */
    public final String date;
    public final List<String> notes;

    public AppRelease (String version, long build, String date, List<String> notes) {
      this.version = version;
      this.build = build;
      this.date = date;
      this.notes = notes;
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
  /** Published Android builds with their notes, newest first; empty from an older server. */
  public final List<AppRelease> androidReleases;
  /** What changed in the running build since [whatsNewSince] (a development build), newest day first; empty: none. */
  public final List<Day> whatsNew;
  /** The release tag the changes count from ("v1.2.0"), or null. */
  public final String whatsNewSince;
  public final boolean updateNowAvailable;
  public final String updateNowDetail;
  /** The install's local changes (server.local); null from an older server. */
  public final LocalChanges local;
  /** The paired devices and how up to date each is (devices); empty from an older server. */
  public final List<DeviceUpdates.Device> devices;
  /** [STABLE] or [UPSTREAM]; null from an older server (no channel row). */
  public final String channel;
  private final boolean unsupported;

  private Updates (String running, String commit, String latest, boolean newer, long checkedAt, String problem,
                   List<Release> changes, Release current, String androidVersion, List<AppRelease> androidReleases,
                   List<Day> whatsNew, String whatsNewSince, boolean updateNowAvailable, String updateNowDetail,
                   LocalChanges local, List<DeviceUpdates.Device> devices, String channel, boolean unsupported) {
    this.running = running;
    this.commit = commit;
    this.latest = latest;
    this.newer = newer;
    this.checkedAt = checkedAt;
    this.problem = problem;
    this.changes = changes;
    this.current = current;
    this.androidVersion = androidVersion;
    this.androidReleases = androidReleases;
    this.whatsNew = whatsNew;
    this.whatsNewSince = whatsNewSince;
    this.updateNowAvailable = updateNowAvailable;
    this.updateNowDetail = updateNowDetail;
    this.local = local;
    this.devices = devices;
    this.channel = channel;
    this.unsupported = unsupported;
  }

  /** An older server (404): nothing to say about it. */
  public static Updates unsupported () {
    return unsupported(null, Collections.emptyList(), Collections.emptyList(), null);
  }

  private static Updates unsupported (String androidVersion, List<AppRelease> androidReleases, List<DeviceUpdates.Device> devices,
                                      String channel) {
    return new Updates("", "", null, false, 0, null, Collections.emptyList(), null, androidVersion, androidReleases,
      Collections.emptyList(), null, false, "", null, devices, channel, true);
  }

  /** The gateway's answer. Throws on a body that is not the contract's JSON object. */
  public static Updates parse (String text) throws JSONException {
    JSONObject o = new JSONObject(text);
    JSONObject s = o.optJSONObject("server");
    JSONObject apps = o.optJSONObject("apps");
    JSONObject android = apps == null ? null : apps.optJSONObject("android");
    String androidVersion = android == null ? null : nullIfEmpty(str(android, "version"));
    List<AppRelease> androidReleases = appReleases(android);
    // the devices are the gateway's own: they come with or without the server's release
    List<DeviceUpdates.Device> devices = DeviceUpdates.parse(o);
    // the channel is the gateway's own setting too
    String channel = channel(o);
    // a gateway whose connector does not report updates (or has none) sends server: null, like an older one's 404
    if (s == null) return unsupported(androidVersion, androidReleases, devices, channel);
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
    JSONObject wn = s.optJSONObject("whatsNew");
    return new Updates(
      str(s, "running"), str(s, "commit"), nullIfEmpty(str(s, "latest")), s.optBoolean("newer", false),
      s.isNull("checkedAt") ? 0 : s.optLong("checkedAt", 0), problem.isEmpty() ? null : problem,
      changes, cur == null || str(cur, "version").isEmpty() ? null : release(cur),
      androidVersion, androidReleases, days(wn), wn == null ? null : nullIfEmpty(str(wn, "since")),
      now != null && now.optBoolean("available", false), now == null ? "" : str(now, "detail"), LocalChanges.from(s), devices, channel, false);
  }

  /** The top-level "channel": [STABLE] or [UPSTREAM]; null when missing, null or a value this app does not know. */
  static String channel (JSONObject o) {
    String c = str(o, "channel");
    return STABLE.equals(c) || UPSTREAM.equals(c) ? c : null;
  }

  /** The PUT's body for [channel]. */
  public static String channelBody (String channel) {
    try {
      return new JSONObject().put("channel", channel).toString();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The PUT's 200 answer: the channel the server now uses. Throws on a body without a known one. */
  public static String parseChannel (String text) throws JSONException {
    String c = channel(new JSONObject(text));
    if (c == null) throw new JSONException("no channel in the answer");
    return c;
  }

  private static Release release (JSONObject r) {
    String date = str(r, "date");
    return new Release(str(r, "version"), date.isEmpty() ? null : date, lines(r, "new"), lines(r, "fixed"), lines(r, "security"));
  }

  /** server.whatsNew.days: days with no items or no date are left out. */
  private static List<Day> days (JSONObject wn) {
    JSONArray a = wn == null ? null : wn.optJSONArray("days");
    if (a == null) return Collections.emptyList();
    List<Day> out = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) {
      JSONObject d = a.optJSONObject(i);
      if (d == null) continue;
      List<String> items = lines(d, "items");
      String date = str(d, "date");
      if (!items.isEmpty() && !date.isEmpty()) out.add(new Day(date, items));
    }
    return out;
  }

  /** apps.android.releases (or apps.mac.releases): entries with no version are left out. */
  private static List<AppRelease> appReleases (JSONObject app) {
    JSONArray a = app == null ? null : app.optJSONArray("releases");
    if (a == null) return Collections.emptyList();
    List<AppRelease> out = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) {
      JSONObject r = a.optJSONObject(i);
      if (r == null || str(r, "version").isEmpty()) continue;
      out.add(new AppRelease(str(r, "version"), r.isNull("build") ? 0 : Math.max(0, r.optLong("build", 0)),
        nullIfEmpty(str(r, "date")), lines(r, "notes")));
    }
    return out;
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

  /**
   * The releases whose notes the page shows: the ones still to come, or what the running one brought. A development
   * build's own changes ([whatsNew]) take the running release's place.
   */
  public List<Release> shownReleases () {
    State st = state();
    if (st == State.UPDATE_AVAILABLE) return changes;
    if (st == State.UNSUPPORTED || current == null || current.isEmpty() || !whatsNew.isEmpty()) return Collections.emptyList();
    return Collections.singletonList(current);
  }

  /** The days of the running build's changes the page shows; empty for an older server or none. */
  public List<Day> shownDays () {
    return state() == State.UNSUPPORTED ? Collections.<Day>emptyList() : whatsNew;
  }

  /**
   * Whether the status row ("Suslik is up to date") says anything: not when the server knows of no release to compare
   * with (a private or unpublished repository, a development build), where "up to date" would be a guess.
   */
  public boolean showsStatus () {
    return !(state() == State.UP_TO_DATE && latest == null);
  }

  /** The notes of the published Android build [version] (this app's versionName); null when there are none. */
  public AppRelease appNotes (String version) {
    if (version == null || plain(version).isEmpty()) return null;
    for (AppRelease r : androidReleases) {
      if (plain(r.version).equals(plain(version))) return r.notes.isEmpty() ? null : r;
    }
    return null;
  }

  /** The notes of the newer Android build the server offers over [appVersion]; null when none or no notes. */
  public AppRelease offeredAppNotes (String appVersion) {
    return appUpdate(appVersion) ? appNotes(androidVersion) : null;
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

  /**
   * The server's check for releases of itself, said as what it is: "Server update check: daily, last 08:44", "Latest
   * v1.3.0 · checked daily, last yesterday 08:44". Never a bare "Checked 9 h ago": on the same page the app's own
   * versions are looked for every few minutes, and the two read as a contradiction. [nowMillis] the phone's clock.
   */
  public String latestLine (long nowMillis) {
    return latestLine(nowMillis, When.local());
  }

  public String latestLine (long nowMillis, When.Style style) {
    String check = checkedAt == 0 ? "daily, not run yet" : "daily, last " + lastCheck(checkedAt, nowMillis / 1000L, style);
    if (latest != null) return "Latest " + latest + " · checked " + check;
    return "Server update check: " + check;
  }

  /** "08:44" today, "yesterday 08:44", "3 Dec, 08:44" this year, "3 Jan 2025" before (as [When#when]). */
  static String lastCheck (long atSeconds, long nowSeconds, When.Style style) {
    java.time.LocalDate day = java.time.Instant.ofEpochSecond(atSeconds).atZone(style.zone).toLocalDate();
    java.time.LocalDate today = java.time.Instant.ofEpochSecond(nowSeconds).atZone(style.zone).toLocalDate();
    if (day.equals(today.minusDays(1))) return "yesterday " + When.time(atSeconds, style);
    return When.when(Math.min(atSeconds, nowSeconds), nowSeconds, style);
  }

  /** An update is out but a local change conflicts with it: it waits ([LocalChanges#waiting]). */
  public boolean updateBlocked () {
    return state() == State.UPDATE_AVAILABLE && local != null && local.blocking();
  }

  public String statusTitle () {
    switch (state()) {
      case UPDATE_AVAILABLE:
        return updateBlocked() ? local.waiting.release + " waiting: a local change conflicts" : "Update available";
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

  /** The line under the server card about updating from the app; null (no line at all) when it is empty or possible. */
  public String updateNowNote () {
    return updateNowAvailable || updateNowDetail.trim().isEmpty() ? null : updateNowDetail.trim();
  }

  public static final String CHANNEL_TITLE = "Update channel";
  public static final String CHANNEL_HINT =
    "Stable gets tested releases. Upstream gets every new build as soon as it is out. Apps follow their server.";

  /** "Stable", "Upstream". */
  public static String channelName (String channel) {
    return UPSTREAM.equals(channel) ? "Upstream" : "Stable";
  }

  /** The server's refusal of a new channel in the page's words. [code] the gateway's error code ("owner_only"). */
  public static String channelRefused (int status, String code, String message) {
    // the gateway's code, or the bare word as the error text from a gateway that sends only {"error": "owner_only"}
    if (code == null || code.isEmpty()) code = message == null ? "" : message.trim();
    if ("owner_only".equals(code) || status == 403) return "Only the server's owner can change the update channel";
    if ("bad_channel".equals(code) || status == 400) return "The server doesn't know this channel. Update the server and try again.";
    if ("connector_unreachable".equals(code) || status == 503) return "Couldn't reach your server's updater. Try again in a minute.";
    if (status == 404) return "Your server can't change channels yet. Update the server first.";
    return "Couldn't change the update channel. " + PlainReason.of(status, message);
  }

  public static final String WHATS_NEW_IN_BUILD = "What's new in this build";
  public static final String IN_THIS_VERSION = "In this version";

  public static String whatsNewInApp (String version) {
    return "What's new in " + plain(version);
  }

  public static String appUpdateLine (String version) {
    return "Version " + version + " is available";
  }

  public static String appVersionLine (String appVersion) {
    return "Version " + plain(appVersion);
  }

  /** How long ago, [millis] back: "just now", "12 min ago", "3 h ago", "2 days ago" ([When#ago]). */
  public static String ago (long millis) {
    return When.ago(0, Math.max(0, millis) / 1000L);
  }

  /** "2026-11-28" → "28 Nov" (this year) / "28 Nov 2025", as every other day in the app ([When]); null for none. */
  public static String date (String ymd) {
    if (ymd == null || !ymd.matches("\\d{4}-\\d{2}-\\d{2}")) return null;
    return When.day(ymd);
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
