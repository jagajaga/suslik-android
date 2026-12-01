package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The one freshness indicator's words (the offline-first contract with the Mac app), in English and Russian. */
public class FreshnessTest {
  private static final long NOW = 1_795_000_000_000L;

  private static String off (long secondsAgo) {
    return Freshness.offline(NOW - secondsAgo * 1000, NOW);
  }

  @Test public void offlineSaysHowOldTheShownDataIs () {
    assertEquals("Offline · updated just now", off(20));
    assertEquals("under a minute is just now", "Offline · updated just now", off(59));
    assertEquals("Offline · updated 1 min ago", off(60));
    assertEquals("Offline · updated 5 min ago", off(5 * 60 + 59));
    assertEquals("Offline · updated 3 h ago", off(3 * 3600 + 10));
    assertEquals("Offline · updated 1 day ago", off(26 * 3600));
    assertEquals("Offline · updated 12 days ago", off(12 * 86400));
    assertEquals("Offline", Freshness.offline(0, NOW));
  }

  @Test public void theStatesWords () {
    assertEquals("Updating…", Freshness.updating());
    assertEquals("Couldn't update", Freshness.couldNotUpdate());
    assertEquals("Retry", Freshness.retry());
    assertEquals("Try Again", Freshness.tryAgain());
  }

  @Test public void aPageWithNothingSaved () {
    assertEquals("You're offline. This page hasn't been saved on this device yet.", Freshness.nothingSaved(Freshness.Failure.OFFLINE, "x"));
    assertEquals("The server didn't answer in 15 s.", Freshness.nothingSaved(Freshness.Failure.TIMEOUT, "x"));
    assertEquals("Couldn't reach the server.", Freshness.nothingSaved(Freshness.Failure.UNREACHABLE, "x"));
    assertEquals("the server's own words for its refusals", "Not the owner", Freshness.nothingSaved(Freshness.Failure.SERVER, "Not the owner"));
  }

  @Test public void secretsAreNeverKept () {
    assertEquals(true, Freshness.keepable("/api/v1/inbox"));
    assertEquals(true, Freshness.keepable("/api/v1/notes/note?path=People%2FA.md"));
    assertEquals("Connections carries sign-ins (and is no-store)", false, Freshness.keepable("/api/v1/connect"));
    for (String p : new String[] {"/api/v1/secrets", "/api/v1/secrets/keys", "/api/v1/secure/phone", "/api/v1/connect/google/login",
      "/api/v1/auth/passkeys", "/api/v1/pair", "/api/v1/devices/tokens", "local:cache-size", null}) {
      assertEquals(p, false, Freshness.keepable(p));
    }
  }

  @Test public void failuresAreToldApart () {
    assertEquals(Freshness.Failure.SERVER, Freshness.of(500, "timeout in upstream"));
    assertEquals(Freshness.Failure.SERVER, Freshness.of(403, "Network error"));
    assertEquals(Freshness.Failure.TIMEOUT, Freshness.of(0, "Network error: timeout"));
    assertEquals(Freshness.Failure.TIMEOUT, Freshness.of(0, "Network error: Read timed out"));
    assertEquals(Freshness.Failure.TIMEOUT, Freshness.of(0, "Network error: failed to connect to gw.example/1.2.3.4 (port 443) after 10000ms"));
    assertEquals(Freshness.Failure.OFFLINE, Freshness.of(0, "Network error: Unable to resolve host \"gw.example\""));
    assertEquals(Freshness.Failure.OFFLINE, Freshness.of(0, null));
  }

  /** feature offline.cache: the Memory page draws at once offline only if every answer it shows is kept. */
  @Test public void theMemoryPagesAnswersAreKept () {
    for (String path : new String[] {MemoryImport.PATH, MemoryCap.PATH, MemorySources.PATH}) {
      assertTrue(path + " must be kept on the phone", Freshness.keepable(path));
      assertTrue(path + " without no-store is kept", Freshness.keepable(path, "private, max-age=0"));
    }
  }
}
