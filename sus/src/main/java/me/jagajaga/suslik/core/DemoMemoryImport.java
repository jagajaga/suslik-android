/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

/**
 * The demo's GET /api/v1/memory-import (FakeBackend), one answer per state the captures show (suslik://settings/
 * demo-memory-import-<state>): an API key importing, paused by its cap, a subscription before its first hour (time left
 * not known yet), done; also a monthly limit and a server still counting. Invented numbers, the same sources as the
 * demo's data.
 */
// feature: settings
public final class DemoMemoryImport {
  private DemoMemoryImport () { }

  public static final String[] STATES = {"importing", "paused", "subscription", "done", "monthly", "waiting", "off"};

  private static volatile String state = "importing";

  public static String state () {
    return state;
  }

  /** Picks the answer the demo gives; false for a state it does not have. */
  public static boolean setState (String s) {
    for (String known : STATES) {
      if (known.equals(s)) {
        state = s;
        return true;
      }
    }
    return false;
  }

  public static String json () {
    return json(state, System.currentTimeMillis() / 1000, ZoneId.systemDefault());
  }

  /** The answer for [s] at [nowSeconds]; a pause ends on the hour, two to three hours later in [zone]. */
  public static String json (String s, long nowSeconds, ZoneId zone) {
    long until = ZonedDateTime.ofInstant(Instant.ofEpochSecond(nowSeconds), zone).truncatedTo(ChronoUnit.HOURS).plusHours(3).toEpochSecond();
    String sources = "[{\"id\":\"telegram\",\"total\":8000,\"done\":2100},{\"id\":\"whatsapp\",\"total\":3000,\"done\":900},{\"id\":\"gmail\",\"total\":1000,\"done\":400}]";
    String episodes = "{\"total\":12000,\"done\":3400,\"left\":8600}";
    String apiKey = "\"ai\":\"api-key\",\"cap\":{\"usd\":5,\"period\":\"day\"},";
    switch (s) {
      case "paused":
        return "{\"state\":\"paused\"," + apiKey + "\"sources\":" + sources + ",\"episodes\":" + episodes
          + ",\"estimate\":{\"seconds\":5184000,\"usd\":172.4},\"spent\":{\"usd\":5,\"period\":\"day\"}"
          + ",\"paused_until\":" + until + ",\"paused_reason\":\"cap\",\"updated\":" + nowSeconds + "}";
      case "monthly": {
        // the 1st of next month, 00:00 in the zone
        long first = ZonedDateTime.ofInstant(Instant.ofEpochSecond(nowSeconds), zone).toLocalDate().withDayOfMonth(1).plusMonths(1)
          .atStartOfDay(zone).toEpochSecond();
        return "{\"state\":\"paused\",\"ai\":\"api-key\",\"cap\":{\"usd\":40,\"period\":\"month\"},\"sources\":" + sources
          + ",\"episodes\":" + episodes + ",\"estimate\":{\"seconds\":13996800,\"usd\":172.4},\"spent\":{\"usd\":40,\"period\":\"month\"}"
          + ",\"paused_until\":" + first + ",\"paused_reason\":\"monthly-limit\",\"updated\":" + nowSeconds + "}";
      }
      case "subscription":
        return "{\"state\":\"importing\",\"ai\":\"subscription\",\"cap\":{\"share\":0.2},"
          + "\"sources\":[{\"id\":\"telegram\",\"total\":8000,\"done\":96},{\"id\":\"whatsapp\",\"total\":3000,\"done\":0},{\"id\":\"gmail\",\"total\":1000,\"done\":24}]"
          + ",\"episodes\":{\"total\":12000,\"done\":120,\"left\":11880},\"estimate\":{\"seconds\":null,\"usd\":null}"
          + ",\"spent\":{\"share\":0.01},\"paused_until\":null,\"paused_reason\":null,\"updated\":" + nowSeconds + "}";
      case "done":
        return "{\"state\":\"done\"," + apiKey
          + "\"sources\":[{\"id\":\"telegram\",\"total\":8000,\"done\":8000},{\"id\":\"whatsapp\",\"total\":3000,\"done\":3000},{\"id\":\"gmail\",\"total\":1000,\"done\":1000}]"
          + ",\"episodes\":{\"total\":12000,\"done\":12000,\"left\":0},\"estimate\":{\"seconds\":0,\"usd\":0}"
          + ",\"spent\":{\"usd\":0.42,\"period\":\"day\"},\"paused_until\":null,\"paused_reason\":null,\"updated\":" + nowSeconds + "}";
      case "waiting":
        return "{\"state\":\"waiting\"," + apiKey
          + "\"sources\":[{\"id\":\"telegram\",\"total\":0,\"done\":0},{\"id\":\"whatsapp\",\"total\":0,\"done\":0},{\"id\":\"gmail\",\"total\":0,\"done\":0}]"
          + ",\"episodes\":{\"total\":0,\"done\":0,\"left\":0},\"estimate\":{\"seconds\":null,\"usd\":null}"
          + ",\"spent\":{\"usd\":0,\"period\":\"day\"},\"paused_until\":null,\"paused_reason\":null,\"updated\":null}";
      case "off":
        return "{\"state\":\"off\",\"ai\":null,\"cap\":null,\"sources\":[],\"episodes\":{\"total\":0,\"done\":0,\"left\":0}"
          + ",\"estimate\":{\"seconds\":null,\"usd\":null},\"spent\":null,\"paused_until\":null,\"paused_reason\":null,\"updated\":null}";
      case "importing":
      default:
        return String.format(Locale.ROOT, "{\"state\":\"importing\",%s\"sources\":%s,\"episodes\":%s"
          + ",\"estimate\":{\"seconds\":5184000,\"usd\":172.4},\"spent\":{\"usd\":1.24,\"period\":\"day\"}"
          + ",\"paused_until\":null,\"paused_reason\":null,\"updated\":%d}", apiKey, sources, episodes, nowSeconds);
    }
  }
}
