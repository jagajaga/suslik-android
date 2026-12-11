package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;

/** Settings ▸ Updates: GET /api/v1/updates read as the contract has it, and what the page says for each state. */
public class UpdatesTest {
  private static final long NOW = 1_795_000_000_000L; // 18 Nov 2026, 11:06 UTC
  /** The page's lines in UTC with the 24-hour clock, so the clock times below do not hang on the machine's zone. */
  private static final When.Style UTC = new When.Style(java.time.ZoneId.of("UTC"), java.util.Locale.ENGLISH, true, "d MMM", "d MMM y");

  private static String body (String server) {
    return "{\"server\":" + server + ",\"apps\":{\"android\":{\"version\":\"2.2.0\",\"publishedAt\":1794900000},\"mac\":null}}";
  }

  private static final String BEHIND = "{\"running\":\"v1.2.0\",\"commit\":\"6e67cf4\",\"latest\":\"v1.3.0\",\"newer\":true,"
    + "\"checkedAt\":" + (NOW / 1000 - 3 * 3600) + ",\"problem\":null,"
    + "\"changes\":[{\"version\":\"v1.3.0\",\"date\":\"2026-11-28\",\"new\":[\"Search in PDFs\",\" \"],\"fixed\":[\"Voice notes\"],\"security\":[]},"
    + "{\"version\":\"v1.2.5\",\"date\":null,\"new\":[],\"fixed\":[],\"security\":[\"Shorter sign-in links\"]}],"
    + "\"current\":{\"version\":\"v1.2.0\",\"date\":\"2026-11-10\",\"new\":[\"Tidy up\"],\"fixed\":[],\"security\":[]},"
    + "\"updateNow\":{\"available\":false,\"detail\":\"Update the server where it is installed\"}}";

  @Test public void updateAvailable () throws Exception {
    Updates u = Updates.parse(body(BEHIND));
    assertEquals(Updates.State.UPDATE_AVAILABLE, u.state());
    assertEquals("Running v1.2.0", u.runningLine());
    assertEquals("Latest v1.3.0 · checked daily, last 8:06", u.latestLine(NOW, UTC));
    assertEquals("Update available", u.statusTitle());
    assertEquals(2, u.shownReleases().size());
    Updates.Release first = u.shownReleases().get(0);
    assertEquals(Arrays.asList("Search in PDFs"), first.added); // blank lines dropped
    // the day as every other day in the app (When: the phone's locale, the year only when it is not this one)
    assertEquals("What's new in v1.3.0 · " + When.day("2026-11-28"), u.releaseHeader(first));
    assertEquals("What's new in v1.2.5", u.releaseHeader(u.shownReleases().get(1)));
    assertFalse(u.updateNowAvailable);
    assertEquals("Update the server where it is installed", u.updateNowDetail);
    assertEquals("Update the server where it is installed", u.updateNowNote());
  }

  @Test public void upToDateShowsWhatTheRunningReleaseBrought () throws Exception {
    String server = BEHIND.replace("\"running\":\"v1.2.0\"", "\"running\":\"v1.3.0\"").replace("\"newer\":true", "\"newer\":false")
      .replaceFirst("\"changes\":\\[.*?\\]\\}\\],", "\"changes\":[],");
    Updates u = Updates.parse(body(server));
    assertEquals(Updates.State.UP_TO_DATE, u.state());
    assertEquals("Suslik is up to date", u.statusTitle());
    assertEquals(1, u.shownReleases().size());
    assertEquals("In v1.2.0 · " + When.day("2026-11-10"), u.releaseHeader(u.shownReleases().get(0)));
  }

  @Test public void neverChecked () throws Exception {
    Updates u = Updates.parse(body("{\"running\":\"v1.2.0\",\"commit\":\"6e67cf4\",\"latest\":null,\"newer\":false,"
      + "\"checkedAt\":null,\"problem\":\"never_checked\",\"changes\":[],\"current\":null}"));
    assertEquals(Updates.State.NEVER_CHECKED, u.state());
    assertEquals("Server update check: daily, not run yet", u.latestLine(NOW, UTC));
    assertTrue(u.shownReleases().isEmpty());
    assertEquals("", u.updateNowDetail);
    assertNull(u.updateNowNote()); // no updateNow: no line
  }

  @Test public void checkFailed () throws Exception {
    Updates u = Updates.parse(body("{\"running\":\"untagged\",\"commit\":\"6e67cf4\",\"latest\":null,\"newer\":false,"
      + "\"checkedAt\":" + (NOW / 1000 - 3 * 86400) + ",\"problem\":\"check_failed\",\"changes\":[],\"current\":null}"));
    assertEquals(Updates.State.CHECK_FAILED, u.state());
    assertEquals("Couldn't check for updates", u.statusTitle());
    assertEquals("Running a development build (6e67cf4)", u.runningLine());
    assertEquals("Server update check: daily, last 15 Nov, 11:06", u.latestLine(NOW, UTC));
  }

  @Test public void lastCheckSaysTheDay () {
    long now = NOW / 1000;
    assertEquals("11:06", Updates.lastCheck(now, now, UTC));
    assertEquals("yesterday 5:06", Updates.lastCheck(now - 30 * 3600, now, UTC));
    assertEquals("15 Nov, 11:06", Updates.lastCheck(now - 3 * 86400, now, UTC));
    assertEquals("18 Nov 2025", Updates.lastCheck(now - 365L * 86400, now, UTC));
    assertEquals("11:06", Updates.lastCheck(now + 120, now, UTC)); // a server clock a little ahead: not "in the future"
  }

  @Test public void olderServerAndServerNull () throws Exception {
    assertEquals(Updates.State.UNSUPPORTED, Updates.unsupported().state());
    assertEquals("This server doesn't report updates yet", Updates.unsupported().statusTitle());
    Updates u = Updates.parse(body("null"));
    assertEquals(Updates.State.UNSUPPORTED, u.state());
    assertTrue(u.shownReleases().isEmpty());
    assertEquals("2.2.0", u.androidVersion); // the app card still learns of a newer build
  }

  @Test public void updateNowAtTopLevelIsStillRead () throws Exception {
    String server = BEHIND.replace(",\"updateNow\":{\"available\":false,\"detail\":\"Update the server where it is installed\"}", "");
    Updates u = Updates.parse("{\"server\":" + server + ",\"apps\":null,\"updateNow\":{\"available\":false,\"detail\":\"Later\"}}");
    assertEquals("Later", u.updateNowDetail);
    assertNull(u.androidVersion);
  }

  @Test public void appUpdateOnlyWhenNewer () throws Exception {
    Updates u = Updates.parse(body(BEHIND));
    assertTrue(u.appUpdate("2.1.4"));
    assertTrue(u.appUpdate("2.1.4-debug"));
    assertFalse(u.appUpdate("2.2.0"));
    assertFalse(u.appUpdate("2.10.0"));
    assertFalse(Updates.unsupported().appUpdate("1.0.0"));
    assertEquals("Version 2.2.0 is available", Updates.appUpdateLine("2.2.0"));
    assertEquals("Version 2.1.4", Updates.appVersionLine("2.1.4-debug"));
  }

  @Test public void words () {
    assertEquals("just now", Updates.ago(30_000));
    assertEquals("12 min ago", Updates.ago(12 * 60_000));
    assertEquals("23 h ago", Updates.ago(23 * 3_600_000L));
    // one wording for "ago" in the whole app (When): days in full
    assertEquals("1 day ago", Updates.ago(47 * 3_600_000L));
    assertEquals("2 days ago", Updates.ago(48 * 3_600_000L));
    assertNull(Updates.date("2026-13-01"));
    assertNull(Updates.date(null));
    assertEquals(1, Updates.compareVersions("v2.10.0", "2.9.9"));
    assertEquals(0, Updates.compareVersions("2.1", "2.1.0"));
  }

  @Test public void demoMatchesTheContract () throws Exception {
    Updates behind = Updates.parse(DemoUpdates.json(DemoUpdates.Variant.BEHIND, "2.1.4", NOW).toString());
    assertEquals(Updates.State.UPDATE_AVAILABLE, behind.state());
    assertEquals("Running v1.2.0", behind.runningLine());
    assertEquals(2, behind.changes.size());
    assertTrue(behind.appUpdate("2.1.4"));
    assertNull(behind.updateNowNote()); // the demo sends no detail: no line
    Updates current = Updates.parse(DemoUpdates.json(DemoUpdates.Variant.CURRENT, "2.1.4-debug", NOW).toString());
    assertEquals(Updates.State.UP_TO_DATE, current.state());
    assertEquals("In v1.3.0 · " + When.day("2026-11-28"), current.releaseHeader(current.shownReleases().get(0)));
    assertFalse(current.appUpdate("2.1.4-debug"));
    assertTrue(new JSONObject(DemoUpdates.answer(NOW)).has("server"));
  }

  // ------------------------------------------------------------------ whatsNew and app releases (optional fields)

  private static final String DEV = "{\"running\":\"untagged\",\"commit\":\"fc726d72\",\"latest\":null,\"newer\":false,"
    + "\"checkedAt\":" + (NOW / 1000 - 9 * 3600) + ",\"problem\":null,\"changes\":[],\"current\":null,"
    + "\"whatsNew\":{\"since\":\"v1.2.0\",\"days\":["
    + "{\"date\":\"2026-12-02\",\"items\":[\"Ответы приходят быстрее — «тест»\",\" \",\"Search finds links\"]},"
    + "{\"date\":\"2026-12-01\",\"items\":[]},"
    + "{\"date\":null,\"items\":[\"no date\"]},"
    + "{\"date\":\"2026-11-30\",\"items\":[\"Backups are faster\"]}]}}";

  private static final String APPS = "{\"android\":{\"version\":\"2.1.90\",\"publishedAt\":1794900000,\"releases\":["
    + "{\"version\":\"2.1.90\",\"build\":89870000,\"date\":\"2026-12-02\",\"notes\":[\"Drafts follow you\",\"Голосовые не обрываются\"]},"
    + "{\"version\":\"2.1.89\",\"build\":null,\"date\":null,\"notes\":[]},"
    + "{\"version\":\"2.1.88\",\"date\":\"2026-11-30\",\"notes\":[\"Chats open faster\"]},"
    + "{\"build\":5,\"notes\":[\"no version\"]}]},\"mac\":{\"version\":\"1.0.3\",\"build\":7,\"publishedAt\":1,\"releases\":[]}}";

  @Test public void developmentBuildShowsItsChangesByDay () throws Exception {
    Updates u = Updates.parse("{\"server\":" + DEV + ",\"apps\":" + APPS + "}");
    assertEquals(Updates.State.UP_TO_DATE, u.state());
    assertFalse(u.showsStatus()); // no release to compare with: no "up to date" guess, no "Couldn't check"
    assertEquals("Running a development build (fc726d72)", u.runningLine());
    // the server's own daily check, said as such: never a bare "Checked 9 h ago" over the app's every-few-minutes
    assertEquals("Server update check: daily, last 2:06", u.latestLine(NOW, UTC));
    assertEquals("v1.2.0", u.whatsNewSince);
    assertEquals(2, u.shownDays().size()); // the empty day and the one with no date are left out
    assertEquals("2026-12-02", u.shownDays().get(0).date);
    assertEquals(Arrays.asList("Ответы приходят быстрее — «тест»", "Search finds links"), u.shownDays().get(0).items);
    assertEquals("2026-11-30", u.shownDays().get(1).date);
    assertTrue(u.shownReleases().isEmpty());
  }

  @Test public void appNotesForTheInstalledAndTheOfferedVersion () throws Exception {
    Updates u = Updates.parse("{\"server\":" + DEV + ",\"apps\":" + APPS + "}");
    assertEquals(3, u.androidReleases.size()); // the one with no version is left out
    Updates.AppRelease installed = u.appNotes("2.1.88-debug");
    assertEquals(Arrays.asList("Chats open faster"), installed.notes);
    assertEquals(0, installed.build);
    assertEquals("2026-11-30", installed.date);
    assertNull(u.appNotes("2.1.89")); // no notes: no section
    assertNull(u.appNotes("2.1.70")); // not in the history
    Updates.AppRelease offered = u.offeredAppNotes("2.1.88");
    assertEquals(89870000L, offered.build);
    assertEquals(Arrays.asList("Drafts follow you", "Голосовые не обрываются"), offered.notes);
    assertNull(u.offeredAppNotes("2.1.90")); // already on it
    assertEquals("What's new in 2.1.90", Updates.whatsNewInApp("v2.1.90"));
  }

  @Test public void olderServerWithoutTheNewFields () throws Exception {
    Updates u = Updates.parse(body(BEHIND));
    assertTrue(u.whatsNew.isEmpty());
    assertTrue(u.shownDays().isEmpty());
    assertNull(u.whatsNewSince);
    assertTrue(u.androidReleases.isEmpty());
    assertNull(u.appNotes("2.2.0"));
    assertNull(u.offeredAppNotes("2.1.0"));
    assertTrue(u.showsStatus());
    // apps.android with releases but server: null still gives the app its notes
    Updates n = Updates.parse("{\"server\":null,\"apps\":" + APPS + "}");
    assertEquals(Updates.State.UNSUPPORTED, n.state());
    assertTrue(n.shownDays().isEmpty());
    assertEquals(Arrays.asList("Chats open faster"), n.appNotes("2.1.88").notes);
  }

  @Test public void aTaggedReleaseShowsItsNotesUnlessTheBuildHasItsOwnChanges () throws Exception {
    String up = BEHIND.replace("\"running\":\"v1.2.0\"", "\"running\":\"v1.3.0\"").replace("\"newer\":true", "\"newer\":false")
      .replaceFirst("\"changes\":\\[.*?\\]\\}\\],", "\"changes\":[],");
    Updates tagged = Updates.parse(body(up.replace("\"problem\":null", "\"problem\":null,\"whatsNew\":{\"since\":null,\"days\":[]}")));
    assertEquals(1, tagged.shownReleases().size());
    Updates ahead = Updates.parse(body(up.replace("\"problem\":null",
      "\"problem\":null,\"whatsNew\":{\"since\":\"v1.3.0\",\"days\":[{\"date\":\"2026-12-02\",\"items\":[\"x\"]}]}")));
    assertTrue(ahead.shownReleases().isEmpty());
    assertEquals(1, ahead.shownDays().size());
    // an empty release says nothing: no placeholder section
    Updates empty = Updates.parse(body(up.replace("\"new\":[\"Tidy up\"]", "\"new\":[]")));
    assertTrue(empty.shownReleases().isEmpty());
  }

  @Test public void demoDevelopmentBuild () throws Exception {
    Updates dev = Updates.parse(DemoUpdates.json(DemoUpdates.Variant.DEV, "2.1.88", NOW).toString());
    assertEquals("Running a development build (fc726d72)", dev.runningLine());
    assertFalse(dev.showsStatus());
    assertEquals(3, dev.shownDays().size());
    assertFalse(dev.appUpdate("2.1.88"));
    assertEquals(2, dev.appNotes("2.1.88").notes.size());
    Updates behind = Updates.parse(DemoUpdates.json(DemoUpdates.Variant.BEHIND, "2.1.88", NOW).toString());
    assertEquals(3, behind.offeredAppNotes("2.1.88").notes.size());
    assertTrue(behind.shownDays().isEmpty());
  }

  @Test public void emptyOrBlankDetailShowsNoLine () throws Exception {
    for (String detail : new String[] {"", "   "}) {
      Updates u = Updates.parse(body(BEHIND.replace("Update the server where it is installed", detail)));
      assertNull(detail, u.updateNowNote());
    }
    Updates possible = Updates.parse(body(BEHIND.replace("\"available\":false", "\"available\":true")));
    assertNull(possible.updateNowNote());
  }
  // ------------------------------------------------------------------ the release channel

  @Test public void channelIsReadFromTheTopLevel () throws Exception {
    assertEquals(Updates.STABLE, Updates.parse("{\"channel\":\"stable\"," + body(BEHIND).substring(1)).channel);
    assertEquals(Updates.UPSTREAM, Updates.parse("{\"channel\":\"upstream\"," + body(BEHIND).substring(1)).channel);
    // an older server: missing or null; a value this app does not know: no row either
    assertNull(Updates.parse(body(BEHIND)).channel);
    assertNull(Updates.parse("{\"channel\":null," + body(BEHIND).substring(1)).channel);
    assertNull(Updates.parse("{\"channel\":\"nightly\"," + body(BEHIND).substring(1)).channel);
    // a server: null (connector without updates) still has its channel
    Updates noServer = Updates.parse("{\"channel\":\"upstream\",\"server\":null,\"apps\":null}");
    assertEquals(Updates.State.UNSUPPORTED, noServer.state());
    assertEquals(Updates.UPSTREAM, noServer.channel);
    assertNull(Updates.unsupported().channel);
  }

  @Test public void channelPutBodyAndAnswer () throws Exception {
    assertEquals("/api/v1/updates/channel", Updates.CHANNEL_PATH);
    assertEquals("{\"channel\":\"upstream\"}", Updates.channelBody(Updates.UPSTREAM));
    assertEquals("{\"channel\":\"stable\"}", Updates.channelBody(Updates.STABLE));
    assertEquals(Updates.STABLE, Updates.parseChannel("{\"channel\":\"stable\"}"));
    for (String bad : new String[] {"{}", "{\"channel\":null}", "{\"channel\":\"beta\"}"}) {
      try {
        Updates.parseChannel(bad);
        throw new AssertionError("accepted " + bad);
      } catch (org.json.JSONException expected) { }
    }
    assertEquals(Arrays.asList("Stable", "Upstream"), Arrays.asList(Updates.channelName(Updates.CHANNELS[0]), Updates.channelName(Updates.CHANNELS[1])));
  }

  @Test public void channelRefusalsInWords () {
    assertEquals("Only the server's owner can change the update channel", Updates.channelRefused(403, "owner_only", ""));
    assertEquals("The server doesn't know this channel. Update the server and try again.", Updates.channelRefused(400, "bad_channel", ""));
    assertEquals("Couldn't reach your server's updater. Try again in a minute.", Updates.channelRefused(503, "connector_unreachable", ""));
    assertEquals("Your server can't change channels yet. Update the server first.", Updates.channelRefused(404, "", ""));
    // the bare code as the error text (no "code" field) reads the same
    assertEquals(Updates.channelRefused(403, "owner_only", ""), Updates.channelRefused(403, "", "owner_only"));
    // any other failure: the page's usual reason, never the raw code
    String other = Updates.channelRefused(500, "", "HTTP 500");
    assertTrue(other, other.startsWith("Couldn't change the update channel. "));
    assertFalse(other, other.contains("500"));
  }

  @Test public void demoChannelChangesWithThePut () throws Exception {
    try {
      DemoUpdates.reset();
      assertEquals(Updates.STABLE, Updates.parse(DemoUpdates.answer(NOW)).channel);
      Object ok = DemoUpdates.setChannel(Updates.channelBody(Updates.UPSTREAM));
      assertEquals(Updates.UPSTREAM, Updates.parseChannel((String) ok));
      assertEquals(Updates.UPSTREAM, Updates.parse(DemoUpdates.answer(NOW)).channel);
      Object refused = DemoUpdates.setChannel("{\"channel\":\"nightly\"}");
      assertTrue(refused instanceof SusException);
      GatewayError e = GatewayError.of(400, GatewayError.wire((SusException) refused));
      assertEquals("bad_channel", e.code);
      assertEquals(Updates.UPSTREAM, DemoUpdates.channel);
    } finally {
      DemoUpdates.reset();
    }
  }
}
