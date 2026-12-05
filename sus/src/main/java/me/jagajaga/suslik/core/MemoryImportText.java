/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The memory import's words, with GraphText's plurals. Users read
 * "conversation-days" (or "conversations" when every source is mail), never "episodes". Times are in the phone's
 * time zone: "until 19:00" today, "until Mon 19:00" within the week, "until 1 Dec" further away.
 */
// feature: settings
public final class MemoryImportText {
  private MemoryImportText () { }


  public static String title () {
    return "Memory import";
  }

  public static String loading () {
    return "Loading…";
  }

  public static String off () {
    return "Memory is off on your server, so nothing is imported.";
  }

  public static String missing () {
    return "Your server doesn't report the memory import yet. Update it to see the progress here.";
  }

  // ---------------------------------------------------------------- numbers

  /** "$5", "$1.24", "$1,240" / "$1,24", "$1 240". */
  public static String usd (double value) {
    long cents = Math.round(value * 100);
    long whole = cents / 100, part = cents % 100;
    String s = "$" + GraphText.num(whole);
    if (part != 0) {
      s += "." + (part < 10 ? "0" : "") + part;
    }
    return s;
  }

  /** An estimate: whole dollars from $10, cents below, "under $1" under a dollar. */
  public static String aboutUsd (double value) {
    if (value < 1) {
      return "under $1";
    }
    return value < 10 ? usd(value) : usd(Math.round(value));
  }

  /** "20%", "2.5%" / "2,5%". */
  public static String share (double share) {
    return GraphText.dec(share * 100) + "%";
  }

  /** "28%"; never 0% once something is done, never 100% before the end. */
  public static String percent (MemoryImport m) {
    if (m.total <= 0) {
      return "0%";
    }
    long p = m.done * 100 / m.total;
    if (p == 0 && m.done > 0) {
      return "<1%";
    }
    if (p == 100 && m.done < m.total) {
      p = 99;
    }
    return p + "%";
  }


  /** "3,400 of 12,000 conversation-days" / "3 400 из 12 000 дней переписки". */
  public static String progress (long done, long total, boolean mail) {
    return GraphText.num(done) + " of " + GraphText.num(total) + " "
      + (mail ? GraphText.en(total, "conversation", "conversations") : GraphText.en(total, "conversation-day", "conversation-days"));
  }

  /** "12,000 conversation-days imported" / "Импортировано: 12 000 дней переписки". */
  public static String imported (long total, boolean mail) {
    return GraphText.count(total, mail ? "conversation" : "conversation-day", mail ? "conversations" : "conversation-days")
      + " imported";
  }

  /** "about 2 months" / "примерно 2 месяца"; "less than an hour" / "меньше часа". */
  public static String duration (long seconds) {
    if (seconds < 3600) {
      return "less than an hour";
    }
    String about = "about ";
    if (seconds < 36 * 3600L) {
      long h = Math.max(1, Math.round(seconds / 3600.0));
      return about + GraphText.count(h, "hour", "hours");
    }
    long days = Math.round(seconds / 86400.0);
    if (days < 14) {
      return about + GraphText.count(days, "day", "days");
    }
    if (days < 56) {
      long w = Math.round(days / 7.0);
      return about + GraphText.count(w, "week", "weeks");
    }
    long months = Math.round(days / 30.44);
    if (months < 24) {
      return about + GraphText.count(months, "month", "months");
    }
    long years = Math.round(days / 365.25);
    return about + GraphText.count(years, "year", "years");
  }

  // ---------------------------------------------------------------- lines

  /** "about 2 months left" / "осталось примерно 2 месяца". Null when nothing is left or the time is not known. */
  public static String timeLeft (MemoryImport m) {
    if (m.estimateSeconds != null) {
      if (m.estimateSeconds <= 0) {
        return null;
      }
      return duration(m.estimateSeconds) + " left";
    }
    return null; // no rate yet: no time left at all, never a sentence about not knowing it
  }

  /** "about $172 more" / "ещё примерно $172": API keys only. */
  public static String costLeft (MemoryImport m) {
    if (m.ai != MemoryImport.Ai.API_KEY || m.estimateUsd == null || m.left <= 0) {
      return null;
    }
    String amount = aboutUsd(m.estimateUsd);
    if (m.estimateUsd < 1) {
      return amount + "\u00a0more";
    }
    // "$172 more" stays together: never "more" alone on the next line
    return "about " + amount + "\u00a0more";
  }

  /**
   * When a pause ends, in the phone's zone: "19:00" today, "Mon 19:00" this week, "9 Dec, 19:00" later; a day's start
   * (a monthly limit's 1st, 00:00) as the date alone: "1 Dec".
   */
  public static String when (long unixSeconds, long nowSeconds, ZoneId zone, boolean h24) {
    return When.when(unixSeconds, nowSeconds, When.local().with(zone, h24));
  }

  /** "Paused by your cap until 19:00", and the other reasons; without a time when the server gives none. */
  public static String pause (MemoryImport m, long nowSeconds, ZoneId zone, boolean h24) {
    String until = m.pausedUntil > nowSeconds ? when(m.pausedUntil, nowSeconds, zone, h24) : null;
    String to = until == null ? "" : " until " + until;
    if (m.pausedReason == null) {
      return "Paused" + to;
    }
    switch (m.pausedReason) {
      case CAP:
        return "Paused by your cap" + to;
      case MONTHLY_LIMIT:
        return "Paused: your monthly AI limit is reached" + to;
      case SUBSCRIPTION:
      default:
        // owner, 2026-12-02: the plain reason, the time first
        return (until == null ? "Paused" : "Paused until " + until) + ": your Claude subscription's weekly limit is used up";
    }
  }

  private static String capitalize (String s) {
    return s == null || s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1);
  }

  private static String join (String... parts) {
    List<String> out = new ArrayList<>();
    for (String p : parts) {
      if (p != null && !p.isEmpty()) {
        out.add(p);
      }
    }
    return capitalize(String.join(" · ", out));
  }

  /** The status row's first line. */
  public static String headline (MemoryImport m, long nowSeconds, ZoneId zone, boolean h24) {
    switch (m.state) {
      case OFF:
        return off();
      case PAUSED:
        return pause(m, nowSeconds, zone, h24);
      case STALLED:
        return stalled(m, nowSeconds, zone);
      case DONE:
        return "Your history is in memory";
      case IMPORTING:
        if (m.total > 0) {
          if (!m.isMoving(nowSeconds) && !m.continuous) {
            // between runs: what comes next, never a time left while nothing goes in
            return m.nextRun > nowSeconds ? "Waiting for the next run at " + when(m.nextRun, nowSeconds, zone, h24) : "Waiting for the next run";
          }
          return m.estimateSeconds != null && m.estimateSeconds > 0 ? "Importing · " + duration(m.estimateSeconds) + " left" : "Importing your history";
        }
        // fall through: nothing counted yet
      case WAITING:
      default:
        return "Counting what to import…";
    }
  }

  /** "Stalled since 26 Nov" (the day the last episode went in); "Stalled" when the server gives no date. */
  public static String stalled (MemoryImport m, long nowSeconds, ZoneId zone) {
    return m.stalledSince > 0 ? "Stalled since " + date(m.stalledSince, nowSeconds, zone) : "Stalled";
  }

  /** Why it is stalled, in one line: nothing went in for days, and when the server tries again. */
  public static String stalledWhy (MemoryImport m, long nowSeconds, ZoneId zone, boolean h24) {
    long days = m.stalledSince > 0 ? Math.max(1, (nowSeconds - m.stalledSince) / 86400) : 0;
    String why = days > 0 ? "Nothing has gone into memory for " + GraphText.count(days, "day", "days") : "Nothing has gone into memory for over a day";
    return why + (m.nextRun > nowSeconds ? "; next try at " + when(m.nextRun, nowSeconds, zone, h24) : "");
  }

  /** "26 Nov", "26 Nov 2025" in another year. */
  static String date (long unixSeconds, long nowSeconds, ZoneId zone) {
    return When.day(unixSeconds, nowSeconds, When.local().with(zone));
  }


  /** Whether the status row shows a determinate bar: once something is counted, while importing, paused or stalled. */
  public static boolean hasBar (MemoryImport m) {
    return m.total > 0 && (m.state == MemoryImport.State.IMPORTING || m.state == MemoryImport.State.PAUSED
      || m.state == MemoryImport.State.STALLED);
  }

  /**
   * The status row's line under the bar: "3,400 of 12,000 conversation-days · about $172 more" (the time left is in
   * the headline while it moves); stalled, why on a line of its own; the sources while counting.
   */
  public static String detail (MemoryImport m, long nowSeconds, ZoneId zone, boolean h24) {
    switch (m.state) {
      case OFF:
        return null;
      case DONE:
        return imported(m.total, m.isMailOnly());
      case STALLED:
        return (m.total > 0 ? join(progress(m.done, m.total, m.isMailOnly()), costLeft(m)) + "\n" : "") + stalledWhy(m, nowSeconds, zone, h24);
      case IMPORTING:
        if (m.total > 0) {
          boolean known = m.isMoving(nowSeconds) && m.estimateSeconds != null; // a known time left is the headline's
          return join(progress(m.done, m.total, m.isMailOnly()), known ? null : m.isMoving(nowSeconds) ? timeLeft(m) : null, costLeft(m));
        }
        return sourcesLine(m);
      case PAUSED:
        if (m.total > 0) {
          return join(progress(m.done, m.total, m.isMailOnly()), timeLeft(m), costLeft(m));
        }
        // fall through: nothing counted yet
      case WAITING:
      default:
        return sourcesLine(m);
    }
  }

  /** "From Telegram, WhatsApp and Gmail". */
  private static String sourcesLine (MemoryImport m) {
    List<String> names = new ArrayList<>();
    for (MemoryImport.Source s : m.sources) {
      names.add(sourceLabel(s));
    }
    if (names.isEmpty()) {
      return null;
    }
    String list = names.size() == 1 ? names.get(0)
      : String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.get(names.size() - 1);
    return "From " + list;
  }

  /** The Settings row's value: "28% · about 2 months left", "Paused until 19:00", "Done". */
  public static String summary (MemoryImport m, long nowSeconds, ZoneId zone, boolean h24) {
    switch (m.state) {
      case OFF:
        return "Off";
      case DONE:
        return "Done";
      case PAUSED: {
        String until = m.pausedUntil > nowSeconds ? when(m.pausedUntil, nowSeconds, zone, h24) : null;
        return "Paused" + (until == null ? "" : " until " + until);
      }
      case STALLED:
        return stalled(m, nowSeconds, zone);
      case IMPORTING:
        if (m.total > 0) {
          return percent(m) + (m.isMoving(nowSeconds) && m.estimateSeconds != null && m.estimateSeconds > 0
            ? " · " + (duration(m.estimateSeconds) + " left") : "");
        }
        // fall through
      case WAITING:
      default:
        return "Counting…";
    }
  }

  /** Under the status: what the import is and what it costs. */
  public static String explain (MemoryImport m) {
    if (m.ai == MemoryImport.Ai.SUBSCRIPTION) {
      return "Your server reads your history into Suslik's memory with your AI subscription. It takes no more than the share of the weekly limit you chose, and waits when that is used up.";
    }
    if (m.ai == MemoryImport.Ai.API_KEY) {
      return "Your server reads your history into Suslik's memory with your AI provider, paid with your API key. It never spends more than the cap you chose, and waits when the cap is reached.";
    }
    // a server that does not say how it pays: nothing about keys or subscriptions it may not have
    return "Your server reads your history into Suslik's memory with your AI. It never spends more than the cap you chose, and waits when the cap is reached.";
  }

  // ---------------------------------------------------------------- live (the page polls every few seconds)

  /** Whether the page shows the live rows: the server says what goes in, and there is something left to go. */
  public static boolean hasLive (MemoryImport m) {
    return m.knowsLive() && m.total > 0 && (m.state == MemoryImport.State.IMPORTING || m.state == MemoryImport.State.PAUSED
      || m.state == MemoryImport.State.STALLED);
  }

  public static String nowTitle () {
    return "Going in now";
  }

  /** "Telegram · 26 Nov" (the day of history it is on), "Telegram, WhatsApp", "Nothing right now". */
  public static String now (MemoryImport m, long nowSeconds) {
    if (m.live == null || m.live.sending.isEmpty()) {
      // why nothing goes in, never a bare "nothing"
      if (m.state == MemoryImport.State.PAUSED) return "Nothing while it is paused";
      if (m.state == MemoryImport.State.STALLED) return "Nothing: it has stalled";
      if (m.state == MemoryImport.State.DONE) return "Nothing: your history is in";
      if (m.state == MemoryImport.State.OFF) return "Nothing: the import is off";
      // the next run's time is the row below
      return m.nextRun > nowSeconds ? "Nothing until the next run" : "Nothing right now: between runs";
    }
    List<String> names = new ArrayList<>();
    for (MemoryImport.Sending e : m.live.sending) {
      names.add(sourceLabel(e.source));
    }
    MemoryImport.Sending one = m.live.sending.get(0);
    if (names.size() == 1 && one.day != null) {
      long t = Graphs.epochDay(one.day) * 86400;
      return names.get(0) + " · " + date(t, nowSeconds, ZoneId.of("UTC"));
    }
    return String.join(", ", names);
  }

  public static String lastAddedTitle () {
    return "Last added";
  }

  /** "12 s ago", "4 min ago", "3 h ago", "6 days ago"; "Not known yet" when the server does not say. */
  public static String lastAdded (MemoryImport m, long nowSeconds) {
    long at = m.lastAddedAt();
    if (at <= 0) {
      return "Not known yet";
    }
    return When.agoTicking(at, nowSeconds);
  }

  public static String rateTitle () {
    return "Speed";
  }

  /**
   * "52 in the last hour · 13 an hour on average" (conversation-days: the last hour's, then the last day's hourly
   * average); "Not measured yet" before the server has measured it.
   */
  public static String rate (MemoryImport m) {
    if (m.live == null) {
      return "Not measured yet";
    }
    long day = Math.round(m.live.lastDay);
    return GraphText.num(m.live.lastHour) + " in the last hour · " + (day == 0 && m.live.lastDay > 0 ? "<1" : GraphText.num(day)) + " an hour on average";
  }

  public static String nextRunTitle () {
    return "Next run";
  }

  /** "continuous" while a feeder goes on round after round; "19:00", "Mon 19:00"; "—" when the server gives none. */
  public static String nextRun (MemoryImport m, long nowSeconds, ZoneId zone, boolean h24) {
    if (m.continuous) {
      return "continuous";
    }
    return m.nextRun > 0 ? when(m.nextRun, nowSeconds, zone, h24) : "Not scheduled";
  }

  // ---------------------------------------------------------------- sources and spending rows

  public static String sourcesHeader () {
    return "Sources";
  }

  public static String spendingHeader () {
    return "AI use";
  }

  /** A source of the import by name: the app's own for the built-in ones, else the server's label (a connector's "Oura"). */
  public static String sourceLabel (MemoryImport.Source s) {
    String own = builtInLabel(s.id);
    return own != null ? own : !s.label.isEmpty() ? s.label : sourceLabel(s.id);
  }

  public static String sourceLabel (String id) {
    String own = builtInLabel(id);
    if (own != null) return own;
    String cx = MemoryPage.connectorOf(id); // a connector's source (cx-withings) without a label: the connector's id
    return capitalize(cx != null ? cx : id);
  }

  /** The app's own name of a built-in source; null for any other. */
  /** A built-in source's one name (MemorySources.title); the import calls the Maps timeline "maps". */
  private static String builtInLabel (String id) {
    switch (id) {
      case "telegram": case "whatsapp": case "gmail": case "meetings": return MemorySources.title(id, null);
      case "maps": return MemorySources.title("location", null);
      default: return null;
    }
  }

  /**
   * "2,100 of 8,000 conversation-days", "Done · 1,000 mail threads", "No history found to import". The server lists a source only once it has counted it
   * (done = what is in the graph already, the whole history), so a total of 0 is a counted zero, never "Counting…".
   */
  public static String sourceValue (MemoryImport.Source s) {
    if (s.total <= 0) {
      return "No history found to import";
    }
    if (s.done >= s.total) {
      return "Done · " + GraphText.num(s.total) + " " + unit(s.id, s.total);
    }
    // a count always says what it counts ("400 of 1,000 mail threads")
    return GraphText.num(s.done) + " of " + GraphText.num(s.total) + " " + unit(s.id, s.total);
  }

  /** What the import counts for source [id]: a chat's day, a mail thread, a meeting, a day of a connector's data. */
  public static String unit (String id, long n) {
    boolean one = n == 1;
    String s = id == null ? "" : id;
    if (s.equals("gmail") || s.equals("email")) return one ? "mail thread" : "mail threads";
    if (s.equals("meetings")) return one ? "meeting" : "meetings";
    if (s.startsWith("cx-") || s.equals("maps") || s.equals("location") || s.equals("garmin")) return one ? "day" : "days";
    return one ? "conversation-day" : "conversation-days";
  }

  public static String paidWithTitle () {
    return "Paid with";
  }

  public static String paidWith (MemoryImport.Ai ai) {
    return ai == MemoryImport.Ai.SUBSCRIPTION ? "Subscription" : "API key";
  }

  public static String capTitle () {
    return "Your cap";
  }

  /** "$5 a day", "$40 a month", "20% of your weekly limit". */
  public static String cap (MemoryImport.Budget b) {
    if (b.usd != null) {
      return usd(b.usd) + (b.isMonthly() ? " a month" : " a day");
    }
    return share(b.share) + " of your weekly limit";
  }

  /** "Used today", "Used this month", "Used this week". */
  public static String spentTitle (MemoryImport.Budget spent) {
    if (spent.usd == null) {
      return "Used this week";
    }
    return spent.isMonthly() ? "Used this month" : "Used today";
  }

  /** "$1.24 of $5", "7% of 20%": out of the cap when the cap counts the same way. */
  public static String spent (MemoryImport.Budget spent, MemoryImport.Budget cap) {
    String of = " of ";
    if (spent.usd != null) {
      boolean same = cap != null && cap.usd != null && cap.isMonthly() == spent.isMonthly();
      return usd(spent.usd) + (same ? of + usd(cap.usd) : "");
    }
    return share(spent.share) + (cap != null && cap.share != null ? of + share(cap.share) : "");
  }

  public static String costTitle () {
    return "The rest will cost";
  }

  /** "about $172" / "примерно $172". */
  public static String cost (double usd) {
    String amount = aboutUsd(usd);
    return usd < 1 ? amount : "about " + amount;
  }
}
