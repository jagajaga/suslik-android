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
  private static final long NOW = 1_795_000_000_000L;

  private static String body (String server) {
    return "{\"server\":" + server + ",\"apps\":{\"android\":{\"version\":\"2.2.0\",\"publishedAt\":1794900000},\"mac\":null}}";
  }

  private static final String BEHIND = "{\"running\":\"v1.2.0\",\"commit\":\"6e67cf4\",\"latest\":\"v1.3.0\",\"newer\":true,"
    + "\"checkedAt\":" + (NOW / 1000 - 3 * 3600) + ",\"problem\":null,"
    + "\"changes\":[{\"version\":\"v1.3.0\",\"date\":\"2026-11-28\",\"new\":[\"Search in PDFs\",\" \"],\"fixed\":[\"Voice notes\"],\"security\":[]},"
    + "{\"version\":\"v1.2.5\",\"date\":null,\"new\":[],\"fixed\":[],\"security\":[\"Shorter sign-in links\"]}],"
    + "\"current\":{\"version\":\"v1.2.0\",\"date\":\"2026-11-10\",\"new\":[\"Tidy up\"],\"fixed\":[],\"security\":[]},"
    + "\"updateNow\":{\"available\":false,\"detail\":\"Coming soon\"}}";

  @Test public void updateAvailable () throws Exception {
    Updates u = Updates.parse(body(BEHIND));
    assertEquals(Updates.State.UPDATE_AVAILABLE, u.state());
    assertEquals("Running v1.2.0", u.runningLine());
    assertEquals("Latest v1.3.0 · checked 3 h ago", u.latestLine(NOW));
    assertEquals("Update available", u.statusTitle());
    assertEquals(2, u.shownReleases().size());
    Updates.Release first = u.shownReleases().get(0);
    assertEquals(Arrays.asList("Search in PDFs"), first.added); // blank lines dropped
    assertEquals("What's new in v1.3.0 · Nov 28, 2026", u.releaseHeader(first));
    assertEquals("What's new in v1.2.5", u.releaseHeader(u.shownReleases().get(1)));
    assertFalse(u.updateNowAvailable);
    assertEquals("Coming soon", u.updateNowDetail);
  }

  @Test public void upToDateShowsWhatTheRunningReleaseBrought () throws Exception {
    String server = BEHIND.replace("\"running\":\"v1.2.0\"", "\"running\":\"v1.3.0\"").replace("\"newer\":true", "\"newer\":false")
      .replaceFirst("\"changes\":\\[.*?\\]\\}\\],", "\"changes\":[],");
    Updates u = Updates.parse(body(server));
    assertEquals(Updates.State.UP_TO_DATE, u.state());
    assertEquals("Suslik is up to date", u.statusTitle());
    assertEquals(1, u.shownReleases().size());
    assertEquals("In v1.2.0 · Nov 10, 2026", u.releaseHeader(u.shownReleases().get(0)));
  }

  @Test public void neverChecked () throws Exception {
    Updates u = Updates.parse(body("{\"running\":\"v1.2.0\",\"commit\":\"6e67cf4\",\"latest\":null,\"newer\":false,"
      + "\"checkedAt\":null,\"problem\":\"never_checked\",\"changes\":[],\"current\":null}"));
    assertEquals(Updates.State.NEVER_CHECKED, u.state());
    assertEquals("Not checked yet", u.latestLine(NOW));
    assertTrue(u.shownReleases().isEmpty());
    assertEquals("", u.updateNowDetail);
  }

  @Test public void checkFailed () throws Exception {
    Updates u = Updates.parse(body("{\"running\":\"untagged\",\"commit\":\"6e67cf4\",\"latest\":null,\"newer\":false,"
      + "\"checkedAt\":" + (NOW / 1000 - 3 * 86400) + ",\"problem\":\"check_failed\",\"changes\":[],\"current\":null}"));
    assertEquals(Updates.State.CHECK_FAILED, u.state());
    assertEquals("Couldn't check for updates", u.statusTitle());
    assertEquals("Running a development build (6e67cf4)", u.runningLine());
    assertEquals("Checked 3 d ago", u.latestLine(NOW));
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
    String server = BEHIND.replace(",\"updateNow\":{\"available\":false,\"detail\":\"Coming soon\"}", "");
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
    assertEquals("47 h ago", Updates.ago(47 * 3_600_000L));
    assertEquals("2 d ago", Updates.ago(48 * 3_600_000L));
    assertEquals("• a\n• b", Updates.bullets(Arrays.asList("a", "b")));
    assertNull(Updates.date("2026-13-01"));
    assertNull(Updates.date(null));
    assertEquals(1, Updates.compareVersions("v2.10.0", "2.9.9"));
    assertEquals(0, Updates.compareVersions("2.1", "2.1.0"));
  }

  @Test public void demoMatchesTheContract () throws Exception {
    Updates behind = Updates.parse(DemoUpdates.json(false, "2.1.4", NOW).toString());
    assertEquals(Updates.State.UPDATE_AVAILABLE, behind.state());
    assertEquals("Running v1.2.0", behind.runningLine());
    assertEquals(2, behind.changes.size());
    assertTrue(behind.appUpdate("2.1.4"));
    assertFalse(behind.updateNowDetail.isEmpty());
    Updates current = Updates.parse(DemoUpdates.json(true, "2.1.4-debug", NOW).toString());
    assertEquals(Updates.State.UP_TO_DATE, current.state());
    assertEquals("In v1.3.0 · Nov 28, 2026", current.releaseHeader(current.shownReleases().get(0)));
    assertFalse(current.appUpdate("2.1.4-debug"));
    assertTrue(new JSONObject(DemoUpdates.answer(NOW)).has("server"));
  }
}
