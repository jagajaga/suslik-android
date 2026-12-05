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

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The demo's GET /api/v1/memory-import (FakeBackend), one answer per state the captures show (suslik://settings/
 * demo-memory-import-<state>): an API key importing (live: a feeder sending now), paused by its cap, a subscription
 * before its first hour (time left not known yet), a subscription's weekly limit used up, between runs, stalled, done;
 * also a monthly limit and a server still counting. Invented numbers, the same sources as the
 * demo's data.
 */
// feature: settings
public final class DemoMemoryImport {
  private DemoMemoryImport () { }

  public static final String[] STATES = {"importing", "paused", "subscription", "subscription-week", "subscription-paused", "between-runs", "stalled", "done", "monthly", "waiting", "off"};

  private static volatile String state = "importing";

  /** The history still to read in for [id] in the demo's import (its total), 0 when it has none or nothing is left. */
  public static long backlogTotal (String id) {
    String s = state;
    if (!"importing".equals(s) && !"paused".equals(s) && !"stalled".equals(s)) return 0;
    switch (id) {
      case "telegram": return 80000;
      case "whatsapp": return 5000;
      case "gmail": return 20000;
      case "cx-oura": return 1240;
      default: return 0;
    }
  }

  public static String state () {
    return state;
  }

  /** Picks the answer the demo gives (and forgets a cap he set); false for a state it does not have. */
  public static boolean setState (String s) {
    for (String known : STATES) {
      if (known.equals(s)) {
        state = s;
        ownerCap = null;
        return true;
      }
    }
    return false;
  }

  public static String json () {
    return withOwnerCap(json(state, System.currentTimeMillis() / 1000, ZoneId.systemDefault()));
  }

  // ---------------------------------------------------------------- the cap (Memory ▸ Your cap)

  /** The cap he set here ({"share": …} or {"usd": …, "period": …}), until the state changes; null: the setup's. */
  // feature: memory.page
  private static volatile JSONObject ownerCap;

  /** The import's answer with his cap in it and the time and money left scaled to it, as the server counts them. */
  static String withOwnerCap (String json) {
    JSONObject cap = ownerCap;
    if (cap == null) return json;
    try {
      JSONObject o = new JSONObject(json);
      double old = MemoryCap.rate(MemoryImport.Budget.parse(o.optJSONObject("cap"))), now = MemoryCap.rate(MemoryImport.Budget.parse(cap));
      o.put("cap", new JSONObject(cap.toString()));
      JSONObject est = o.optJSONObject("estimate");
      if (est != null && old > 0 && now > 0 && !est.isNull("seconds")) est.put("seconds", Math.round(est.optLong("seconds") * old / now));
      return o.toString();
    } catch (JSONException e) {
      return json;
    }
  }

  /** GET / PUT {@link MemoryCap#PATH} in the demo: a String answer, a {@link SusException} for a refusal, or null for another path. */
  public static Object capAnswer (String method, String path, String body) {
    if (!MemoryCap.PATH.equals(path)) return null;
    try {
      JSONObject im = new JSONObject(json());
      boolean sub = "subscription".equals(im.optString("ai"));
      if ("off".equals(state) || im.isNull("ai")) return new SusException(404, "The memory import is off");
      if ("PUT".equals(method)) {
        JSONObject b = new JSONObject(body == null ? "{}" : body);
        if (sub) {
          double share = b.optDouble("share", Double.NaN);
          long pct = Math.round(share * 100);
          if (Double.isNaN(share) || pct < 1 || pct > 99 || Math.abs(share * 100 - pct) > 1e-6) return new SusException(400, "share: a whole percent from 1 to 99");
          ownerCap = new JSONObject().put("share", pct / 100.0);
        } else {
          long usd = b.optLong("usd", -1);
          String period = b.optString("period", "");
          if (usd < 1 || usd > 999_999 || b.optDouble("usd") != usd || !("day".equals(period) || "month".equals(period))) {
            return new SusException(400, "usd: whole dollars from 1 to 999999; period: day or month");
          }
          ownerCap = new JSONObject().put("usd", usd).put("period", period);
        }
        im = new JSONObject(json());
      }
      JSONObject choices = sub ? new JSONObject().put("shares", new JSONArray().put(0.1).put(0.2).put(0.35).put(0.5)).put("min", 0.01).put("max", 0.99)
        : new JSONObject().put("periods", new JSONArray().put("day").put("month")).put("min", 1).put("max", 999_999);
      JSONObject est = im.optJSONObject("estimate");
      JSONObject answer = new JSONObject().put("mode", sub ? "subscription" : "api-key").put("cap", im.opt("cap"))
        .put("source", ownerCap != null ? "owner" : "setup").put("choices", choices)
        .put("estimate", new JSONObject().put("seconds", est == null ? JSONObject.NULL : est.opt("seconds")).put("usd", est == null ? JSONObject.NULL : est.opt("usd")).put("cap", im.opt("cap")))
        .put("episodesLeft", im.optJSONObject("episodes") == null ? 0 : im.optJSONObject("episodes").optLong("left"));
      return answer.toString();
    } catch (JSONException e) {
      return new SusException(400, "Not JSON");
    }
  }

  /**
   * The live part while a feeder sends (jagajaga/suslik #11): an episode every 17 s or so, so the page's "last added"
   * and counts move while he watches; [sending] false: between runs, the last one [lastAgo] seconds back.
   */
  static String live (long nowSeconds, boolean sending, long lastAgo) {
    long last = sending ? nowSeconds - nowSeconds % 17 : nowSeconds - lastAgo;
    String now = sending ? "[{\"source\":\"telegram\",\"passes\":3,\"episodes\":" + (20 + nowSeconds / 17 % 60) + ",\"day\":\"2024-03-14\"}]" : "[]";
    return ",\"last_episode_at\":" + last + ",\"live\":{\"sending\":" + now + ",\"last_episode_at\":" + last
      + ",\"per_hour\":{\"last_hour\":" + (sending ? 212 : 0) + ",\"last_day\":" + (sending ? "96.4" : "41.5") + "},\"updated\":" + nowSeconds + "}";
  }

  /** The answer for [s] at [nowSeconds]; a pause ends on the hour, two to three hours later in [zone]. */
  public static String json (String s, long nowSeconds, ZoneId zone) {
    long until = ZonedDateTime.ofInstant(Instant.ofEpochSecond(nowSeconds), zone).truncatedTo(ChronoUnit.HOURS).plusHours(3).toEpochSecond();
    // the feeders' next run: the next hour
    String next = ",\"next_run\":" + ZonedDateTime.ofInstant(Instant.ofEpochSecond(nowSeconds), zone).truncatedTo(ChronoUnit.HOURS).plusHours(1).toEpochSecond();
    // what is read in so far is what memory has (the sources list's counts, demo/memory-sources.json): one fact, one number
    String sources = "[{\"id\":\"telegram\",\"total\":80000,\"done\":24680},{\"id\":\"whatsapp\",\"total\":5000,\"done\":3456},{\"id\":\"gmail\",\"total\":20000,\"done\":13579},{\"id\":\"cx-oura\",\"label\":\"Oura\",\"total\":1240,\"done\":412}]";
    String episodes = "{\"total\":106240,\"done\":42127,\"left\":64113}";
    String apiKey = "\"ai\":\"api-key\",\"cap\":{\"usd\":5,\"period\":\"day\"},";
    switch (s) {
      case "paused":
        return "{\"state\":\"paused\"," + apiKey + "\"sources\":" + sources + ",\"episodes\":" + episodes
          + ",\"estimate\":{\"seconds\":5184000,\"usd\":172.4},\"spent\":{\"usd\":5,\"period\":\"day\"}"
          + ",\"paused_until\":" + until + ",\"paused_reason\":\"cap\"" + live(nowSeconds, false, 1500) + ",\"next_run\":" + until + ",\"updated\":" + nowSeconds + "}";
      case "subscription-paused": {
        // the subscription's weekly limit used up: until the run after its reset, days away
        long reset = ZonedDateTime.ofInstant(Instant.ofEpochSecond(nowSeconds), zone).truncatedTo(ChronoUnit.HOURS).plusDays(2).withHour(21).toEpochSecond();
        return "{\"state\":\"paused\",\"ai\":\"subscription\",\"cap\":{\"share\":0.2},\"sources\":" + sources
          + ",\"episodes\":" + episodes + ",\"estimate\":{\"seconds\":5184000,\"usd\":null},\"spent\":{\"share\":0.2}"
          + ",\"paused_until\":" + reset + ",\"paused_reason\":\"subscription\"" + live(nowSeconds, false, 7 * 3600) + ",\"next_run\":" + reset
          + ",\"updated\":" + nowSeconds + "}";
      }
      case "between-runs":
        // importing, but nothing went in for over an hour: the next run, never a time left
        return "{\"state\":\"importing\"," + apiKey + "\"sources\":" + sources + ",\"episodes\":" + episodes
          + ",\"estimate\":{\"seconds\":5184000,\"usd\":172.4},\"spent\":{\"usd\":1.24,\"period\":\"day\"}"
          + ",\"paused_until\":null,\"paused_reason\":null" + live(nowSeconds, false, 2 * 3600 + 600) + next + ",\"updated\":" + nowSeconds + "}";
      case "stalled": {
        // work left, no pause, nothing in for six days (the 26 Nov to 2 Dec stall)
        long since = ZonedDateTime.ofInstant(Instant.ofEpochSecond(nowSeconds), zone).minusDays(6).withHour(9).withMinute(14).toEpochSecond();
        return "{\"state\":\"stalled\"," + apiKey + "\"sources\":" + sources + ",\"episodes\":" + episodes
          + ",\"estimate\":{\"seconds\":null,\"usd\":172.4},\"spent\":{\"usd\":0,\"period\":\"day\"}"
          + ",\"paused_until\":null,\"paused_reason\":null,\"stalled_since\":" + since + ",\"last_episode_at\":" + since
          + ",\"live\":{\"sending\":[],\"last_episode_at\":" + since + ",\"per_hour\":{\"last_hour\":0,\"last_day\":0},\"updated\":" + nowSeconds + "}"
          + next + ",\"updated\":" + nowSeconds + "}";
      }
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
      case "subscription-week":
        // a subscription past its first hour: the time left is known (the cap's sheet shows it change)
        return "{\"state\":\"importing\",\"ai\":\"subscription\",\"cap\":{\"share\":0.2},\"sources\":" + sources
          + ",\"episodes\":" + episodes + ",\"estimate\":{\"seconds\":5184000,\"usd\":null}"
          + ",\"spent\":{\"share\":0.07},\"paused_until\":null,\"paused_reason\":null,\"updated\":" + nowSeconds + "}";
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
          + ",\"paused_until\":null,\"paused_reason\":null%s%s,\"updated\":%d}", apiKey, sources, episodes, live(nowSeconds, true, 0), next, nowSeconds);
    }
  }
}
