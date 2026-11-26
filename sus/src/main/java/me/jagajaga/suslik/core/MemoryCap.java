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
import java.util.Locale;

/**
 * The memory import's cap, which he sets from the Memory page (owner, 2026-11-26: "in memory let me control cap in
 * apps"; suslik docs/API.md "The cap"): GET / PUT /api/v1/memory-import/cap. A subscription counts a share of its week
 * (the setup's 10/20/35/50 %, or any whole percent from 1 to 99); an API key counts whole dollars a day or a month. The
 * time left scales with the cap: at a new cap it is {@code seconds × old rate / new rate}, a rate being the share or the
 * dollars a day (a month's / 30), shown as he picks and applied as soon as he saves. A 501 (a server that cannot write
 * it) keeps the cap read-only.
 */
// feature: memory.page
public final class MemoryCap {
  public static final String PATH = MemoryImport.PATH + "/cap";
  /** The setup's shares, when the server does not name them. */
  public static final double[] SHARES = {0.1, 0.2, 0.35, 0.5};

  public boolean subscription;
  /** The cap now. */
  public MemoryImport.Budget cap;
  /** "owner", "setup" or "default". */
  public String source;
  public final List<Double> shares = new ArrayList<>();
  /** Whole percent (a subscription) or whole dollars (an API key). */
  public long min, max;
  /** Seconds left at {@link #estimateCap}; null when not known yet. */
  public Long estimateSeconds;
  public Double estimateUsd;
  /** The cap the estimate was counted at (null: the cap now). */
  public MemoryImport.Budget estimateCap;
  public long episodesLeft;

  public static MemoryCap parse (String json) throws JSONException {
    JSONObject o = new JSONObject(json);
    MemoryCap c = new MemoryCap();
    c.subscription = "subscription".equals(o.optString("mode"));
    c.cap = MemoryImport.Budget.parse(o.optJSONObject("cap"));
    c.source = o.optString("source", "default");
    JSONObject ch = o.optJSONObject("choices");
    JSONArray sh = ch == null ? null : ch.optJSONArray("shares");
    if (sh != null) {
      for (int i = 0; i < sh.length(); i++) {
        double v = sh.optDouble(i, Double.NaN);
        if (!Double.isNaN(v) && v > 0 && v < 1) c.shares.add(v);
      }
    }
    if (c.subscription && c.shares.isEmpty()) for (double v : SHARES) c.shares.add(v);
    if (c.subscription) {
      c.min = Math.max(1, Math.round((ch == null ? 0.01 : ch.optDouble("min", 0.01)) * 100));
      c.max = Math.min(99, Math.round((ch == null ? 0.99 : ch.optDouble("max", 0.99)) * 100));
    } else {
      c.min = Math.max(1, ch == null ? 1 : ch.optLong("min", 1));
      c.max = Math.min(999_999, ch == null ? 999_999 : ch.optLong("max", 999_999));
    }
    JSONObject est = o.optJSONObject("estimate");
    if (est != null) {
      if (!est.isNull("seconds") && est.has("seconds")) c.estimateSeconds = Math.max(0, est.optLong("seconds"));
      if (!est.isNull("usd") && est.has("usd")) c.estimateUsd = est.optDouble("usd");
      c.estimateCap = MemoryImport.Budget.parse(est.optJSONObject("cap"));
    }
    c.episodesLeft = Math.max(0, o.optLong("episodesLeft"));
    return c;
  }

  /** How fast a cap spends: the share, or the dollars a day (a month's / 30); 0 for none. */
  public static double rate (MemoryImport.Budget b) {
    if (b == null) return 0;
    if (b.share != null) return b.share;
    if (b.usd != null) return b.isMonthly() ? b.usd / 30.0 : b.usd;
    return 0;
  }

  /** Seconds left at [next]: the estimate scaled by old rate / new rate; null when not known. */
  public Long secondsAt (MemoryImport.Budget next) {
    if (estimateSeconds == null) return null;
    double old = rate(estimateCap != null ? estimateCap : cap), now = rate(next);
    if (old <= 0 || now <= 0) return null;
    return Math.round(estimateSeconds * old / now);
  }

  public static MemoryImport.Budget share (double share) {
    return new MemoryImport.Budget(null, null, share);
  }

  public static MemoryImport.Budget usd (long usd, String period) {
    return new MemoryImport.Budget((double) usd, "month".equals(period) ? "month" : "day", null);
  }

  /** A whole percent he typed ("35", "35 %"), within [min, max]; null otherwise. */
  public Long percent (String typed) {
    return whole(typed, "%", min, max);
  }

  /** Whole dollars he typed ("40", "$40"), within [min, max]; null otherwise. */
  public Long dollars (String typed) {
    return whole(typed, "$", min, max);
  }

  private static Long whole (String typed, String sign, long min, long max) {
    if (typed == null) return null;
    String t = typed.replace(sign, "").replace(" ", "").replace(" ", "").trim();
    if (!t.matches("\\d{1,7}")) return null;
    long v = Long.parseLong(t);
    return v >= min && v <= max ? v : null;
  }

  /** PUT's body for [b]. */
  public static String body (MemoryImport.Budget b) {
    try {
      JSONObject o = new JSONObject();
      if (b.share != null) o.put("share", Math.round(b.share * 100) / 100.0);
      else o.put("usd", Math.round(b.usd)).put("period", b.isMonthly() ? "month" : "day");
      return o.toString();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  // ---------------------------------------------------------------- words

  /** "35% · about 3 weeks left", "$40 a month · about 2 months left": a choice with its effect. */
  public String choice (MemoryImport.Budget b, boolean ru) {
    String value = b.share != null ? MemoryImportText.share(b.share, ru) : MemoryImportText.cap(b, ru);
    String left = left(b, ru);
    return left == null ? value : value + " · " + left;
  }

  /** "about 3 weeks left" at [b]; null when not known. */
  public String left (MemoryImport.Budget b, boolean ru) {
    Long s = secondsAt(b);
    if (s == null) return null;
    if (s <= 0) return ru ? "почти готово" : "almost done";
    return ru ? "осталось " + MemoryImportText.duration(s, true) : MemoryImportText.duration(s, false) + " left";
  }

  public static String title (boolean ru) {
    return MemoryImportText.capTitle(ru);
  }

  public static String other (boolean ru) {
    return ru ? "Другой…" : "Other…";
  }

  public static String perDay (boolean ru) {
    return ru ? "В день" : "Per day";
  }

  public static String perMonth (boolean ru) {
    return ru ? "В месяц" : "Per month";
  }

  /** The sheet's question, the value now on a line of its own (Telegram X's text breaks even at a no-break space). */
  public String question (boolean ru) {
    return questionText(ru).replace(" Now: ", "\nNow: ").replace(" Сейчас: ", "\nСейчас: ");
  }

  private String questionText (boolean ru) {
    if (subscription) {
      return ru ? "Какую долю недельного лимита подписки может тратить импорт? Сейчас: " + MemoryImportText.share(cap != null && cap.share != null ? cap.share : 0, true)
        : "How much of your subscription's week may the import use? Now: " + MemoryImportText.share(cap != null && cap.share != null ? cap.share : 0, false);
    }
    return ru ? "Сколько может тратить импорт? Сейчас: " + (cap != null ? MemoryImportText.cap(cap, true) : "—")
      : "How much may the import spend? Now: " + (cap != null ? MemoryImportText.cap(cap, false) : "—");
  }

  /** The field's hint: the range and, once the value is valid, its effect. */
  public String fieldHint (String typed, String period, boolean ru) {
    Long v = subscription ? percent(typed) : dollars(typed);
    String range = subscription ? String.format(Locale.ROOT, "%d–%d %%", min, max) : (ru ? "долларов, " : "dollars, ") + min + "–" + max;
    if (v == null) return range;
    String left = left(subscription ? share(v / 100.0) : usd(v, period), ru);
    return left == null ? range : left;
  }
}
