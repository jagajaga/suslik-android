/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The memory import's words in English and Russian, with Russian plurals (GraphText's helpers). Users read
 * "conversation-days" (or "conversations" when every source is mail), never "episodes". Times are in the phone's
 * time zone: "until 19:00" today, "until Mon 19:00" within the week, "until 1 Dec" further away.
 */
// feature: settings
public final class MemoryImportText {
  private MemoryImportText () { }

  private static final String[] EN_DAYS = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};
  private static final String[] RU_DAYS = {"пн", "вт", "ср", "чт", "пт", "сб", "вс"};
  private static final String[] EN_MONTHS = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
  private static final String[] RU_MONTHS = {"янв.", "февр.", "мар.", "апр.", "мая", "июн.", "июл.", "авг.", "сент.", "окт.", "нояб.", "дек."};

  public static String title (boolean ru) {
    return ru ? "Импорт в память" : "Memory import";
  }

  public static String loading (boolean ru) {
    return ru ? "Загрузка…" : "Loading…";
  }

  public static String off (boolean ru) {
    return ru ? "Память на сервере выключена, поэтому ничего не импортируется."
      : "Memory is off on your server, so nothing is imported.";
  }

  public static String missing (boolean ru) {
    return ru ? "Сервер пока не сообщает об импорте в память. Обновите его, чтобы видеть ход импорта здесь."
      : "Your server doesn't report the memory import yet. Update it to see the progress here.";
  }

  // ---------------------------------------------------------------- numbers

  /** "$5", "$1.24", "$1,240" / "$1,24", "$1 240". */
  public static String usd (double value, boolean ru) {
    long cents = Math.round(value * 100);
    long whole = cents / 100, part = cents % 100;
    String s = "$" + GraphText.num(whole, ru);
    if (part != 0) {
      s += (ru ? "," : ".") + (part < 10 ? "0" : "") + part;
    }
    return s;
  }

  /** An estimate: whole dollars from $10, cents below, "under $1" under a dollar. */
  public static String aboutUsd (double value, boolean ru) {
    if (value < 1) {
      return ru ? "меньше $1" : "under $1";
    }
    return value < 10 ? usd(value, ru) : usd(Math.round(value), ru);
  }

  /** "20%", "2.5%" / "2,5%". */
  public static String share (double share, boolean ru) {
    return GraphText.dec(share * 100, ru) + "%";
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

  /** Russian genitive after "из N": из 1 дня, из 21 дня, из 11 дней, из 12 000 дней. */
  private static String ruOf (long n, String one, String many) {
    long a = Math.abs(n) % 100, b = a % 10;
    return b == 1 && a != 11 ? one : many;
  }

  /** "3,400 of 12,000 conversation-days" / "3 400 из 12 000 дней переписки". */
  public static String progress (long done, long total, boolean mail, boolean ru) {
    if (ru) {
      return GraphText.num(done, true) + " из " + GraphText.num(total, true) + " "
        + (mail ? ruOf(total, "переписки", "переписок") : ruOf(total, "дня переписки", "дней переписки"));
    }
    return GraphText.num(done, false) + " of " + GraphText.num(total, false) + " "
      + (mail ? GraphText.en(total, "conversation", "conversations") : GraphText.en(total, "conversation-day", "conversation-days"));
  }

  /** "12,000 conversation-days imported" / "Импортировано: 12 000 дней переписки". */
  public static String imported (long total, boolean mail, boolean ru) {
    if (ru) {
      return "Импортировано: " + GraphText.count(total, "", "", mail ? "переписка" : "день переписки",
        mail ? "переписки" : "дня переписки", mail ? "переписок" : "дней переписки", true);
    }
    return GraphText.count(total, mail ? "conversation" : "conversation-day", mail ? "conversations" : "conversation-days", "", "", "", false)
      + " imported";
  }

  /** "about 2 months" / "примерно 2 месяца"; "less than an hour" / "меньше часа". */
  public static String duration (long seconds, boolean ru) {
    if (seconds < 3600) {
      return ru ? "меньше часа" : "less than an hour";
    }
    String about = ru ? "примерно " : "about ";
    if (seconds < 36 * 3600L) {
      long h = Math.max(1, Math.round(seconds / 3600.0));
      return about + GraphText.count(h, "hour", "hours", "час", "часа", "часов", ru);
    }
    long days = Math.round(seconds / 86400.0);
    if (days < 14) {
      return about + GraphText.count(days, "day", "days", "день", "дня", "дней", ru);
    }
    if (days < 56) {
      long w = Math.round(days / 7.0);
      return about + GraphText.count(w, "week", "weeks", "неделя", "недели", "недель", ru);
    }
    long months = Math.round(days / 30.44);
    if (months < 24) {
      return about + GraphText.count(months, "month", "months", "месяц", "месяца", "месяцев", ru);
    }
    long years = Math.round(days / 365.25);
    return about + GraphText.count(years, "year", "years", "год", "года", "лет", ru);
  }

  // ---------------------------------------------------------------- lines

  /** "about 2 months left" / "осталось примерно 2 месяца"; what a missing estimate means. Null when nothing is left. */
  public static String timeLeft (MemoryImport m, boolean ru) {
    if (m.estimateSeconds != null) {
      if (m.estimateSeconds <= 0) {
        return null;
      }
      return ru ? "осталось " + duration(m.estimateSeconds, true) : duration(m.estimateSeconds, false) + " left";
    }
    if (m.ai == MemoryImport.Ai.SUBSCRIPTION) {
      return ru ? "сколько осталось, будет ясно после первого часа импорта" : "time left is known after the first hour of importing";
    }
    return ru ? "сколько осталось, пока неизвестно" : "time left isn't known yet";
  }

  /** "about $172 more" / "ещё примерно $172": API keys only. */
  public static String costLeft (MemoryImport m, boolean ru) {
    if (m.ai != MemoryImport.Ai.API_KEY || m.estimateUsd == null || m.left <= 0) {
      return null;
    }
    String amount = aboutUsd(m.estimateUsd, ru);
    if (m.estimateUsd < 1) {
      return ru ? "ещё " + amount : amount + " more";
    }
    return ru ? "ещё примерно " + amount : "about " + amount + " more";
  }

  /**
   * When a pause ends, in the phone's zone: "19:00" today, "Mon 19:00" this week, "9 Dec, 19:00" later; a day's start
   * (a monthly limit's 1st, 00:00) as the date alone: "1 Dec".
   */
  public static String when (long unixSeconds, long nowSeconds, ZoneId zone, boolean h24, boolean ru) {
    ZonedDateTime t = ZonedDateTime.ofInstant(Instant.ofEpochSecond(unixSeconds), zone);
    LocalDate today = ZonedDateTime.ofInstant(Instant.ofEpochSecond(nowSeconds), zone).toLocalDate();
    String time;
    if (h24 || ru) {
      time = String.format(Locale.ROOT, "%d:%02d", t.getHour(), t.getMinute());
    } else {
      int h = t.getHour() % 12 == 0 ? 12 : t.getHour() % 12;
      time = String.format(Locale.ROOT, "%d:%02d %s", h, t.getMinute(), t.getHour() < 12 ? "AM" : "PM");
    }
    long days = ChronoUnit.DAYS.between(today, t.toLocalDate());
    if (days == 0) {
      return time;
    }
    boolean midnight = t.getHour() == 0 && t.getMinute() == 0;
    if (days > 0 && days < 7 && !midnight) {
      return (ru ? RU_DAYS : EN_DAYS)[t.getDayOfWeek().getValue() - 1] + " " + time;
    }
    String date = t.getDayOfMonth() + " " + (ru ? RU_MONTHS : EN_MONTHS)[t.getMonthValue() - 1];
    if (t.getYear() != today.getYear()) {
      date += " " + t.getYear();
    }
    return midnight ? date : date + ", " + time;
  }

  /** "Paused by your cap until 19:00", and the other reasons; without a time when the server gives none. */
  public static String pause (MemoryImport m, long nowSeconds, ZoneId zone, boolean h24, boolean ru) {
    String until = m.pausedUntil > nowSeconds ? when(m.pausedUntil, nowSeconds, zone, h24, ru) : null;
    String to = until == null ? "" : (ru ? " до " : " until ") + until;
    if (m.pausedReason == null) {
      return (ru ? "Пауза" : "Paused") + to;
    }
    switch (m.pausedReason) {
      case CAP:
        return (ru ? "Пауза по вашему лимиту" : "Paused by your cap") + to;
      case MONTHLY_LIMIT:
        return (ru ? "Пауза: месячный лимит на ИИ исчерпан" : "Paused: your monthly AI limit is reached") + to;
      case SUBSCRIPTION:
      default: {
        String part = m.cap != null && m.cap.share != null ? (ru ? "свои " : "its ") + share(m.cap.share, ru)
          : (ru ? "свою долю" : "its share");
        return ru ? "Пауза: импорт израсходовал " + part + " этой недели" + (until == null ? "" : ", до " + until)
          : "Paused: the import used " + part + " of this week" + to;
      }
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
  public static String headline (MemoryImport m, long nowSeconds, ZoneId zone, boolean h24, boolean ru) {
    switch (m.state) {
      case OFF:
        return off(ru);
      case PAUSED:
        return pause(m, nowSeconds, zone, h24, ru);
      case DONE:
        return ru ? "Вся история уже в памяти" : "Your history is in memory";
      case IMPORTING:
        if (m.total > 0) {
          return ru ? "Импортирую вашу историю" : "Importing your history";
        }
        // fall through: nothing counted yet
      case WAITING:
      default:
        return ru ? "Считаю, что импортировать…" : "Counting what to import…";
    }
  }

  /** Whether the status row shows a determinate bar: once something is counted, while importing or paused. */
  public static boolean hasBar (MemoryImport m) {
    return m.total > 0 && (m.state == MemoryImport.State.IMPORTING || m.state == MemoryImport.State.PAUSED);
  }

  /**
   * The status row's line under the bar: "3,400 of 12,000 conversation-days · about 2 months left · about $172 more";
   * the sources while counting.
   */
  public static String detail (MemoryImport m, boolean ru) {
    switch (m.state) {
      case OFF:
        return null;
      case DONE:
        return imported(m.total, m.isMailOnly(), ru);
      case PAUSED:
      case IMPORTING:
        if (m.total > 0) {
          return join(progress(m.done, m.total, m.isMailOnly(), ru), timeLeft(m, ru), costLeft(m, ru));
        }
        // fall through: nothing counted yet
      case WAITING:
      default:
        return sourcesLine(m, ru);
    }
  }

  /** "From Telegram, WhatsApp and Gmail". */
  private static String sourcesLine (MemoryImport m, boolean ru) {
    List<String> names = new ArrayList<>();
    for (MemoryImport.Source s : m.sources) {
      names.add(sourceLabel(s, ru));
    }
    if (names.isEmpty()) {
      return null;
    }
    String list = names.size() == 1 ? names.get(0)
      : String.join(", ", names.subList(0, names.size() - 1)) + (ru ? " и " : " and ") + names.get(names.size() - 1);
    return (ru ? "Из " : "From ") + list;
  }

  /** The Settings row's value: "28% · about 2 months left", "Paused until 19:00", "Done". */
  public static String summary (MemoryImport m, long nowSeconds, ZoneId zone, boolean h24, boolean ru) {
    switch (m.state) {
      case OFF:
        return ru ? "Выключен" : "Off";
      case DONE:
        return ru ? "Готово" : "Done";
      case PAUSED: {
        String until = m.pausedUntil > nowSeconds ? when(m.pausedUntil, nowSeconds, zone, h24, ru) : null;
        return (ru ? "Пауза" : "Paused") + (until == null ? "" : (ru ? " до " : " until ") + until);
      }
      case IMPORTING:
        if (m.total > 0) {
          return percent(m) + (m.estimateSeconds != null && m.estimateSeconds > 0
            ? " · " + (ru ? "осталось " + duration(m.estimateSeconds, true) : duration(m.estimateSeconds, false) + " left") : "");
        }
        // fall through
      case WAITING:
      default:
        return ru ? "Подсчёт…" : "Counting…";
    }
  }

  /** Under the status: what the import is and what it costs. */
  public static String explain (MemoryImport m, boolean ru) {
    if (m.ai == MemoryImport.Ai.SUBSCRIPTION) {
      return ru ? "Сервер переносит вашу историю в память Суслика через подписку на ИИ. Импорт берёт не больше выбранной вами доли недельного лимита и ждёт, когда она израсходована."
        : "Your server reads your history into Suslik's memory with your AI subscription. It takes no more than the share of the weekly limit you chose, and waits when that is used up.";
    }
    return ru ? "Сервер переносит вашу историю в память Суслика с помощью вашего ИИ-провайдера и платит вашим ключом API. Импорт не тратит больше выбранного вами лимита и ждёт, когда он исчерпан."
      : "Your server reads your history into Suslik's memory with your AI provider, paid with your API key. It never spends more than the cap you chose, and waits when the cap is reached.";
  }

  // ---------------------------------------------------------------- sources and spending rows

  public static String sourcesHeader (boolean ru) {
    return ru ? "Источники" : "Sources";
  }

  public static String spendingHeader (boolean ru) {
    return ru ? "Расход на ИИ" : "AI use";
  }

  /** A source of the import by name: the app's own for the built-in ones, else the server's label (a connector's "Oura"). */
  public static String sourceLabel (MemoryImport.Source s, boolean ru) {
    String own = builtInLabel(s.id, ru);
    return own != null ? own : !s.label.isEmpty() ? s.label : sourceLabel(s.id, ru);
  }

  public static String sourceLabel (String id, boolean ru) {
    String own = builtInLabel(id, ru);
    if (own != null) return own;
    String cx = MemoryPage.connectorOf(id); // a connector's source (cx-withings) without a label: the connector's id
    return capitalize(cx != null ? cx : id);
  }

  /** The app's own name of a built-in source; null for any other. */
  private static String builtInLabel (String id, boolean ru) {
    switch (id) {
      case "telegram": return "Telegram";
      case "whatsapp": return "WhatsApp";
      case "gmail": return "Gmail";
      case "maps": return ru ? "Google Карты" : "Google Maps";
      case "meetings": return ru ? "Встречи" : "Meetings";
      default: return null;
    }
  }

  /**
   * "2,100 of 8,000", "Done · 8,000", "Nothing to import". The server lists a source only once it has counted it
   * (done = what is in the graph already, the whole history), so a total of 0 is a counted zero, never "Counting…".
   */
  public static String sourceValue (MemoryImport.Source s, boolean ru) {
    if (s.total <= 0) {
      return ru ? "Нечего импортировать" : "Nothing to import";
    }
    if (s.done >= s.total) {
      return (ru ? "Готово · " : "Done · ") + GraphText.num(s.total, ru);
    }
    return GraphText.num(s.done, ru) + (ru ? " из " : " of ") + GraphText.num(s.total, ru);
  }

  public static String paidWithTitle (boolean ru) {
    return ru ? "Оплата" : "Paid with";
  }

  public static String paidWith (MemoryImport.Ai ai, boolean ru) {
    return ai == MemoryImport.Ai.SUBSCRIPTION ? (ru ? "Подписка" : "Subscription") : (ru ? "Ключ API" : "API key");
  }

  public static String capTitle (boolean ru) {
    return ru ? "Ваш лимит" : "Your cap";
  }

  /** "$5 a day", "$40 a month", "20% of your weekly limit". */
  public static String cap (MemoryImport.Budget b, boolean ru) {
    if (b.usd != null) {
      return usd(b.usd, ru) + (b.isMonthly() ? (ru ? " в месяц" : " a month") : (ru ? " в день" : " a day"));
    }
    return share(b.share, ru) + (ru ? " недельного лимита" : " of your weekly limit");
  }

  /** "Used today", "Used this month", "Used this week". */
  public static String spentTitle (MemoryImport.Budget spent, boolean ru) {
    if (spent.usd == null) {
      return ru ? "Израсходовано за неделю" : "Used this week";
    }
    return spent.isMonthly() ? (ru ? "Потрачено в этом месяце" : "Used this month") : (ru ? "Потрачено сегодня" : "Used today");
  }

  /** "$1.24 of $5", "7% of 20%": out of the cap when the cap counts the same way. */
  public static String spent (MemoryImport.Budget spent, MemoryImport.Budget cap, boolean ru) {
    String of = ru ? " из " : " of ";
    if (spent.usd != null) {
      boolean same = cap != null && cap.usd != null && cap.isMonthly() == spent.isMonthly();
      return usd(spent.usd, ru) + (same ? of + usd(cap.usd, ru) : "");
    }
    return share(spent.share, ru) + (cap != null && cap.share != null ? of + share(cap.share, ru) : "");
  }

  public static String costTitle (boolean ru) {
    return ru ? "Остаток обойдётся в" : "The rest will cost";
  }

  /** "about $172" / "примерно $172". */
  public static String cost (double usd, boolean ru) {
    String amount = aboutUsd(usd, ru);
    return usd < 1 ? amount : (ru ? "примерно " : "about ") + amount;
  }
}
