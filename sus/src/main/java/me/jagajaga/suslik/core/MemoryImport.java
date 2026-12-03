/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The memory import (GET /api/v1/memory-import on the user's server): the server feeds the user's whole history
 * (Telegram, WhatsApp, mail…) into the memory graph with their AI provider, which costs money (an API key) or a share
 * of a subscription's weekly limit, never more than the cap the user chose at setup. An older server answers 404: the
 * apps then show nothing. An "episode" is one conversation-day (or one mail thread); users never see the word.
 */
// feature: settings
public final class MemoryImport {
  public static final String PATH = "/api/v1/memory-import";

  public enum State {
    /** The memory graph is off: nothing is imported. */
    OFF,
    /** Sources are connected, the first count is not in yet. */
    WAITING,
    IMPORTING,
    PAUSED,
    /** Work is left, nothing pauses it, and nothing went in for a day ({@link #stalledSince}): never a time left. */
    STALLED,
    DONE;

    static State of (String s) {
      if (s == null) {
        return WAITING;
      }
      switch (s) {
        case "off": return OFF;
        case "importing": return IMPORTING;
        case "paused": return PAUSED;
        case "stalled": return STALLED;
        case "done": return DONE;
        default: return WAITING;
      }
    }
  }

  public enum Ai { API_KEY, SUBSCRIPTION }

  public enum PauseReason { CAP, MONTHLY_LIMIT, SUBSCRIPTION }

  /** A money amount per day or month ({@code usd} ≥ 0), or a share of the subscription's week ({@code share}, 0..1). */
  public static final class Budget {
    /** null: a share. */
    public final Double usd;
    /** "day" or "month" with {@code usd}. */
    public final String period;
    /** null: money. */
    public final Double share;

    Budget (Double usd, String period, Double share) {
      this.usd = usd;
      this.period = period;
      this.share = share;
    }

    public boolean isMonthly () {
      return "month".equals(period);
    }

    static Budget parse (JSONObject o) {
      if (o == null) {
        return null;
      }
      if (o.has("usd") && !o.isNull("usd")) {
        double usd = o.optDouble("usd", Double.NaN);
        if (Double.isNaN(usd) || usd < 0) {
          return null;
        }
        return new Budget(usd, "month".equals(o.optString("period")) ? "month" : "day", null);
      }
      if (o.has("share") && !o.isNull("share")) {
        double share = o.optDouble("share", Double.NaN);
        if (Double.isNaN(share) || share < 0) {
          return null;
        }
        return new Budget(null, null, Math.min(share, 1));
      }
      return null;
    }
  }

  public static final class Source {
    /** telegram, whatsapp, gmail, maps, meetings, a connector's cx-<id> (or a newer one: shown by its label, else its id). */
    public final String id;
    /** The server's name for it ("Oura"), "" when it sends none (the built-in sources are named by the app). */
    public final String label;
    public final long total, done;

    Source (String id, long total, long done) {
      this(id, "", total, done);
    }

    Source (String id, String label, long total, long done) {
      this.id = id;
      this.label = label == null ? "" : label;
      this.total = total;
      this.done = done;
    }
  }

  /** One source a feeder is sending right now: its passes, the episodes this pass started, the day it is on. */
  public static final class Sending {
    public final String source;
    public final long passes, episodes;
    /** "2026-11-26"; null: not known. */
    public final String day;

    Sending (String source, long passes, long episodes, String day) {
      this.source = source;
      this.passes = passes;
      this.episodes = episodes;
      this.day = day;
    }
  }

  /** What the feeders send right now (the server rewrites it every minute); null on a server that does not say. */
  public static final class Live {
    public final List<Sending> sending = new ArrayList<>();
    /** Unix seconds; 0: none. */
    public long lastEpisodeAt;
    /** Episodes in the last hour, and per hour averaged over the last day. */
    public long lastHour;
    public double lastDay;
    public long updated;

    static Live parse (JSONObject o) {
      if (o == null) {
        return null;
      }
      Live l = new Live();
      JSONArray a = o.optJSONArray("sending");
      if (a != null) {
        for (int i = 0; i < a.length(); i++) {
          JSONObject e = a.optJSONObject(i);
          String src = e == null ? "" : e.optString("source", "");
          if (!src.matches("[a-z][a-z0-9-]{0,40}")) {
            continue;
          }
          String day = e.isNull("day") ? null : e.optString("day", null);
          l.sending.add(new Sending(src, Math.max(0, e.optLong("passes")), Math.max(0, e.optLong("episodes")),
            day != null && day.matches("\\d{4}-\\d{2}-\\d{2}") ? day : null));
        }
      }
      l.lastEpisodeAt = unix(o, "last_episode_at");
      JSONObject ph = o.optJSONObject("per_hour");
      if (ph != null) {
        l.lastHour = Math.max(0, ph.optLong("last_hour"));
        double d = ph.optDouble("last_day", 0);
        l.lastDay = Double.isNaN(d) || d < 0 ? 0 : d;
      }
      l.updated = unix(o, "updated");
      return l;
    }
  }

  /** A unix time field; 0 when missing, null or not a positive number. */
  static long unix (JSONObject o, String key) {
    return o.isNull(key) ? 0 : Math.max(0, o.optLong(key));
  }

  /** "Moving": something went in within this long, or a feeder is sending now. */
  public static final long MOVING_S = 3600;

  public State state = State.WAITING;
  /** null: not known (yet). */
  public Ai ai;
  public Budget cap, spent;
  public final List<Source> sources = new ArrayList<>();
  public long total, done, left;
  /** Time left at the chosen cap; null: not known (a subscription before it has measured its rate). Then none is shown. */
  public Long estimateSeconds;
  /** What the rest costs (API keys only); null on a subscription or not known yet. */
  public Double estimateUsd;
  /** Unix seconds; 0: none. */
  public long pausedUntil;
  public PauseReason pausedReason;
  /** STALLED: the last episode before it stopped (unix seconds); 0 otherwise. */
  public long stalledSince;
  /** The last episode any source sent, and the next scheduled import run (unix seconds); 0: not known. */
  public long lastEpisodeAt, nextRun;
  /** A feeder goes on round after round while it has history left: there is no next run to wait for. */
  public boolean continuous;
  /** null: the server does not say (older, or its live job is not running). */
  public Live live;
  public long updated;

  /** When the last episode went in, from the live view or the ledger; 0: not known. */
  public long lastAddedAt () {
    return Math.max(lastEpisodeAt, live != null ? live.lastEpisodeAt : 0);
  }

  /** Whether the server says anything about what is going in now (a server before jagajaga/suslik #11 does not). */
  public boolean knowsLive () {
    return live != null || lastEpisodeAt > 0;
  }

  /**
   * Whether the import is actually going: importing and a feeder sending now, or something went in within the hour.
   * A server that does not say counts as going (as it always did), never a stalled one.
   */
  public boolean isMoving (long nowSeconds) {
    if (state != State.IMPORTING) {
      return false;
    }
    if (!knowsLive()) {
      return true;
    }
    if (live != null && !live.sending.isEmpty()) {
      return true;
    }
    long last = lastAddedAt();
    return last > 0 && nowSeconds - last <= MOVING_S;
  }

  /** Whether the apps show it at all: never when off, and not while waiting with no source connected. */
  public boolean isShown () {
    return state != State.OFF && (state != State.WAITING || !sources.isEmpty());
  }

  /** done / total in 0..1; -1 when there is nothing to count yet. */
  public float fraction () {
    if (total <= 0) {
      return -1f;
    }
    return (float) Math.max(0, Math.min(1, (double) done / total));
  }

  /** Whether every source is mail (episodes are then threads: "conversations", not "conversation-days"). */
  public boolean isMailOnly () {
    if (sources.isEmpty()) {
      return false;
    }
    for (Source s : sources) {
      if (!"gmail".equals(s.id)) {
        return false;
      }
    }
    return true;
  }

  public static MemoryImport parse (String json) throws JSONException {
    JSONObject o = new JSONObject(json);
    MemoryImport m = new MemoryImport();
    m.state = State.of(o.optString("state", null));
    String ai = o.optString("ai", "");
    m.ai = "api-key".equals(ai) ? Ai.API_KEY : "subscription".equals(ai) ? Ai.SUBSCRIPTION : null;
    m.cap = Budget.parse(o.optJSONObject("cap"));
    m.spent = Budget.parse(o.optJSONObject("spent"));
    JSONArray src = o.optJSONArray("sources");
    if (src != null) {
      for (int i = 0; i < src.length(); i++) {
        JSONObject s = src.optJSONObject(i);
        if (s == null || s.optString("id").isEmpty()) {
          continue;
        }
        long total = Math.max(0, s.optLong("total"));
        m.sources.add(new Source(s.optString("id"), s.isNull("label") ? "" : s.optString("label", ""), total, Math.max(0, Math.min(total, s.optLong("done")))));
      }
    }
    JSONObject ep = o.optJSONObject("episodes");
    if (ep != null) {
      m.total = Math.max(0, ep.optLong("total"));
      m.done = Math.max(0, Math.min(m.total, ep.optLong("done")));
      m.left = ep.has("left") ? Math.max(0, ep.optLong("left")) : m.total - m.done;
    } else {
      for (Source s : m.sources) {
        m.total += s.total;
        m.done += s.done;
      }
      m.left = m.total - m.done;
    }
    JSONObject est = o.optJSONObject("estimate");
    if (est != null) {
      if (est.has("seconds") && !est.isNull("seconds")) {
        m.estimateSeconds = Math.max(0, est.optLong("seconds"));
      }
      if (est.has("usd") && !est.isNull("usd")) {
        double usd = est.optDouble("usd", Double.NaN);
        if (!Double.isNaN(usd) && usd >= 0) {
          m.estimateUsd = usd;
        }
      }
    }
    m.pausedUntil = o.isNull("paused_until") ? 0 : Math.max(0, o.optLong("paused_until"));
    String why = o.optString("paused_reason", "");
    m.pausedReason = "cap".equals(why) ? PauseReason.CAP : "monthly-limit".equals(why) ? PauseReason.MONTHLY_LIMIT
      : "subscription".equals(why) ? PauseReason.SUBSCRIPTION : null;
    m.stalledSince = m.state == State.STALLED ? unix(o, "stalled_since") : 0;
    m.lastEpisodeAt = unix(o, "last_episode_at");
    m.nextRun = unix(o, "next_run");
    m.continuous = o.optBoolean("continuous", false) && m.state != State.DONE && m.state != State.OFF;
    m.live = Live.parse(o.optJSONObject("live"));
    if (m.state == State.STALLED) {
      m.estimateSeconds = null; // nothing moves: no time left, whatever an older file said
    }
    m.updated = o.optLong("updated");
    return m;
  }
}
