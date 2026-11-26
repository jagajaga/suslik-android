package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** The one freshness indicator's words (the offline-first contract with the Mac app), in English and Russian. */
public class FreshnessTest {
  private static final long NOW = 1_795_000_000_000L;

  private static String off (long secondsAgo, boolean ru) {
    return Freshness.offline(NOW - secondsAgo * 1000, NOW, ru);
  }

  @Test public void offlineSaysHowOldTheShownDataIs () {
    assertEquals("Offline · updated just now", off(20, false));
    assertEquals("under a minute is just now", "Offline · updated just now", off(59, false));
    assertEquals("Offline · updated 1 min ago", off(60, false));
    assertEquals("Offline · updated 5 min ago", off(5 * 60 + 59, false));
    assertEquals("Offline · updated 3 h ago", off(3 * 3600 + 10, false));
    assertEquals("Offline · updated 1 day ago", off(26 * 3600, false));
    assertEquals("Offline · updated 12 days ago", off(12 * 86400, false));
    assertEquals("Offline", Freshness.offline(0, NOW, false));
    assertEquals("Нет сети · обновлено только что", off(5, true));
    assertEquals("Нет сети · обновлено 5 мин назад", off(5 * 60, true));
    assertEquals("Нет сети · обновлено 3 ч назад", off(3 * 3600, true));
    assertEquals("Нет сети", Freshness.offline(-1, NOW, true));
  }

  @Test public void russianDaysCountInRussian () {
    String[][] cases = {{"1", "1 день назад"}, {"2", "2 дня назад"}, {"4", "4 дня назад"}, {"5", "5 дней назад"}, {"11", "11 дней назад"},
      {"12", "12 дней назад"}, {"14", "14 дней назад"}, {"21", "21 день назад"}, {"22", "22 дня назад"}, {"25", "25 дней назад"},
      {"101", "101 день назад"}, {"111", "111 дней назад"}};
    for (String[] c : cases) assertEquals(c[1], Freshness.age(NOW - Long.parseLong(c[0]) * 86_400_000L, NOW, true));
    assertEquals("a clock that went back is not the future", "just now", Freshness.age(NOW + 60_000, NOW, false));
  }

  @Test public void theStatesWords () {
    assertEquals("Updating…", Freshness.updating(false));
    assertEquals("Обновление…", Freshness.updating(true));
    assertEquals("Couldn't update", Freshness.couldNotUpdate(false));
    assertEquals("Не удалось обновить", Freshness.couldNotUpdate(true));
    assertEquals("Retry", Freshness.retry(false));
    assertEquals("Повторить", Freshness.retry(true));
    assertEquals("Try Again", Freshness.tryAgain(false));
  }

  @Test public void aPageWithNothingSaved () {
    assertEquals("You're offline. This page hasn't been saved on this device yet.", Freshness.nothingSaved(Freshness.Failure.OFFLINE, "x", false));
    assertEquals("Нет сети. Эта страница ещё не сохранена на этом устройстве.", Freshness.nothingSaved(Freshness.Failure.OFFLINE, "x", true));
    assertEquals("The server didn't answer in 15 s.", Freshness.nothingSaved(Freshness.Failure.TIMEOUT, "x", false));
    assertEquals("Сервер не ответил за 15 с.", Freshness.nothingSaved(Freshness.Failure.TIMEOUT, "x", true));
    assertEquals("Couldn't reach the server.", Freshness.nothingSaved(Freshness.Failure.UNREACHABLE, "x", false));
    assertEquals("the server's own words for its refusals", "Not the owner", Freshness.nothingSaved(Freshness.Failure.SERVER, "Not the owner", false));
  }

  @Test public void secretsAreNeverKept () {
    assertEquals(true, Freshness.keepable("/api/v1/inbox"));
    assertEquals(true, Freshness.keepable("/api/v1/notes/note?path=People%2FA.md"));
    assertEquals(true, Freshness.keepable("/api/v1/connect"));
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
}
