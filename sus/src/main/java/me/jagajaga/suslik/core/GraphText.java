/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Graphs section's words in English and Russian. The server's `title`, `subtitle` and `detail` strings are English
 * (the design notes §7), so Russian lines are composed here from the structured fields (evidence, meta, places,
 * months, counts) with Russian plurals; English uses the server's text where it has one.
 */
// feature: graphs
public final class GraphText {
  private GraphText () { }

  // ---------------------------------------------------------------- numbers, plurals, dates

  /** Russian plural: 1 факт, 2 факта, 5 фактов, 21 факт, 11 фактов. */
  public static String ru (long n, String one, String few, String many) {
    long a = Math.abs(n) % 100, b = a % 10;
    if (a >= 11 && a <= 14) return many;
    if (b == 1) return one;
    if (b >= 2 && b <= 4) return few;
    return many;
  }

  public static String en (long n, String one, String other) {
    return n == 1 ? one : other;
  }

  /** "1,234" / "1 234" (a no-break space between thousands in Russian). */
  public static String num (long n, boolean ru) {
    String s = String.format(Locale.US, "%,d", n);
    return ru ? s.replace(',', ' ') : s;
  }

  /** "7", "0.2" / "0,2": at most one decimal, none when whole. */
  public static String dec (double v, boolean ru) {
    double r = Math.round(v * 10) / 10.0;
    String s = r == Math.rint(r) ? Long.toString((long) r) : String.format(Locale.US, "%.1f", r);
    return ru ? s.replace('.', ',') : s;
  }

  public static String count (long n, String enOne, String enOther, String ruOne, String ruFew, String ruMany, boolean ru) {
    return num(n, ru) + " " + (ru ? ru(n, ruOne, ruFew, ruMany) : en(n, enOne, enOther));
  }

  private static final String[] EN_MONTHS = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
  private static final String[] RU_MONTHS = {"янв.", "февр.", "мар.", "апр.", "мая", "июн.", "июл.", "авг.", "сент.", "окт.", "нояб.", "дек."};
  private static final String[] EN_MONTHS_NOM = EN_MONTHS;
  private static final String[] RU_MONTHS_NOM = {"янв", "фев", "мар", "апр", "май", "июн", "июл", "авг", "сен", "окт", "ноя", "дек"};

  /** "11 Nov" / "11 нояб." from "2026-11-11" or an ISO time; with the year when it is not [today]'s. Null for nothing. */
  public static String date (String day, String today, boolean ru) {
    if (day == null || day.length() < 10) return null;
    int y, m, d;
    try {
      y = Integer.parseInt(day.substring(0, 4));
      m = Integer.parseInt(day.substring(5, 7));
      d = Integer.parseInt(day.substring(8, 10));
    } catch (NumberFormatException e) {
      return day;
    }
    if (m < 1 || m > 12) return day;
    String s = ru ? d + " " + RU_MONTHS[m - 1] : d + " " + EN_MONTHS[m - 1];
    // No [today]: this year by the clock.
    String year = today != null && today.length() >= 4 ? today.substring(0, 4) : Integer.toString(java.util.Calendar.getInstance().get(java.util.Calendar.YEAR));
    boolean sameYear = year.equals(day.substring(0, 4));
    return sameYear ? s : s + " " + y;
  }

  /** A month label under a sparkline: "Nov" / "ноя" from "2026-11". */
  public static String month (String yearMonth, boolean ru) {
    if (yearMonth == null || yearMonth.length() < 7) return "";
    try {
      int m = Integer.parseInt(yearMonth.substring(5, 7));
      return m >= 1 && m <= 12 ? (ru ? RU_MONTHS_NOM : EN_MONTHS_NOM)[m - 1] : "";
    } catch (NumberFormatException e) {
      return "";
    }
  }

  // ---------------------------------------------------------------- the section

  public static String section (boolean ru) { return ru ? "Графы" : "Graphs"; }

  public static String tab (Graphs.View v, boolean ru) {
    switch (v) {
      case CIRCLES: return ru ? "Круги" : "Circles";
      case PERSON: return ru ? "Человек" : "Person";
      case INTRO: return ru ? "Через кого" : "Intro";
      case PULSE: return ru ? "Пульс" : "Pulse";
      case MEETINGS: return ru ? "Встречи" : "Meetings";
      default: return v.key;
    }
  }

  /** What a failed answer means for him (the gateway's own sentence when it has nothing better). */
  public static String error (int status, String message, boolean ru) {
    switch (status) {
      case 501: return ru ? "Графы на этом сервере не настроены" : "Graphs are not set up on this server";
      case 403: return ru ? "Графы доступны только владельцу сервера" : "Graphs are only for the server's owner";
      case 503: return ru ? "Граф перезапускается — попробуйте через несколько минут" : "The graph is restarting — try again in a few minutes";
      case 404: return ru ? "Такого человека нет среди ваших людей" : "Not in your people";
      case 409: return ru ? "Это имя подходит нескольким людям — выберите одного" : "Several people have this name — pick one";
      case 502: return (ru ? "Запрос к графу не удался" : "The graph query failed") + (message != null && !message.isEmpty() ? ": " + message : "");
      default:
        if (message != null && !message.isEmpty()) return message;
        return ru ? "Не удалось загрузить" : "Could not load";
    }
  }

  /** Under the circles: "12 circles · 400 people · 1,234 ties · 50 shown". */
  public static String networkLine (Graphs.Graph g, boolean ru) {
    List<String> parts = new ArrayList<>();
    Double circles = g.metrics.get("circles"), people = g.metrics.get("people"), ties = g.metrics.get("ties");
    if (circles != null) parts.add(count(circles.longValue(), "circle", "circles", "круг", "круга", "кругов", ru));
    if (people != null) parts.add(count(people.longValue(), "person", "people", "человек", "человека", "человек", ru));
    if (ties != null) parts.add(count(ties.longValue(), "tie", "ties", "связь", "связи", "связей", ru));
    if (g.truncatedTotal > 0 && g.nodes.size() < g.truncatedTotal) parts.add(ru ? "на графе " + num(g.nodes.size(), true) : num(g.nodes.size(), false) + " shown");
    return join(parts);
  }

  /** Under a focused circle's name: where it comes from, how many people, when it was last alive. */
  public static String circleAbout (Graphs.Group gr, String today, boolean ru) {
    List<String> parts = new ArrayList<>();
    String kind = "org".equals(gr.kind) ? (ru ? "место работы" : "workplace") : "meetings".equals(gr.kind) ? (ru ? "серия встреч" : "meeting series")
      : (ru ? "чаты" : "group chats");
    String from = gr.title != null && !gr.title.equals(gr.label) ? "«" + gr.title + "»" : null;
    parts.add(from != null ? kind + " " + from : kind);
    if (gr.size > 0) parts.add(count(gr.size, "person", "people", "человек", "человека", "человек", ru));
    String last = gr.last != null ? date(gr.last, today, ru) : null;
    if (last != null) parts.add((ru ? "активен " : "active ") + last);
    String s = join(parts);
    return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
  }

  /** A circle's member in its list: the other circles they are in, when he was last in touch, their ties here. */
  public static String memberLine (Graphs.Graph g, Graphs.Node n, int circle, String today, boolean ru) {
    List<String> parts = new ArrayList<>();
    List<String> other = new ArrayList<>();
    for (int c : n.circles) {
      Graphs.Group gr = g.group(c);
      if (c != circle && gr != null) other.add(gr.label);
    }
    if (!other.isEmpty()) parts.add((ru ? "ещё в: " : "also in ") + String.join(", ", other));
    String last = n.last != null ? date(n.last, today, ru) : null;
    if (last != null) parts.add((ru ? "на связи " : "in touch ") + last);
    int ties = 0;
    int i = g.indexOf(n.id);
    if (i >= 0) ties = g.edgesOf(i).size();
    if (ties > 0) parts.add(count(ties, "tie here", "ties here", "связь здесь", "связи здесь", "связей здесь", ru));
    return join(parts);
  }

  /** Why a place was folded into a circle, in a few words. */
  public static String mergedReason (String reason, boolean ru) {
    if (reason == null) return "";
    switch (reason) {
      case "event": return ru ? "разовое событие" : "one occasion";
      case "unnamed": return ru ? "чат без названия" : "a chat without a name";
      case "workplace": return ru ? "назван по месту работы" : "named after the workplace";
      case "same": return ru ? "тот же чат" : "the same chat";
      case "overlap": return ru ? "почти те же люди" : "mostly the same people";
      case "series": return ru ? "та же встреча снова" : "the same occasion again";
      case "same people": return ru ? "те же люди" : "the same people";
      default: return reason;
    }
  }

  /** A circle's sheet: its name and where the name comes from, its place, what was folded into it, its meetings. */
  public static String circleSheet (Graphs.Group gr, String today, boolean ru) {
    List<String> lines = new ArrayList<>();
    lines.add(gr.label);
    if ("owner".equals(gr.nameSource)) lines.add((ru ? "Ваше название" : "Your name") + (gr.generatedName != null && !gr.generatedName.equals(gr.label)
      ? (ru ? "; предложено: " : "; suggested: ") + gr.generatedName : ""));
    else if ("generated".equals(gr.nameSource)) lines.add(ru ? "Название подобрано по его чатам и людям" : "Named from its chats and people");
    String about = circleAbout(gr, today, ru);
    if (!about.isEmpty()) lines.add(about);
    if (!gr.merged.isEmpty()) {
      List<String> m = new ArrayList<>();
      for (int i = 0; i < Math.min(6, gr.merged.size()); i++) {
        Graphs.Merged x = gr.merged.get(i);
        m.add("«" + x.title + "» (" + mergedReason(x.reason, ru) + ")");
      }
      lines.add((ru ? "Также: " : "Also: ") + String.join(", ", m) + (gr.merged.size() > 6 ? (ru ? " и ещё " : " and ") + (gr.merged.size() - 6) + (ru ? "" : " more") : ""));
    }
    if (!gr.leads.isEmpty() || !gr.meetings.isEmpty()) {
      if (!gr.meetings.isEmpty()) lines.add((ru ? "Встречи: " : "Meetings: ") + count(gr.meetings.size(), "recent", "recent", "недавняя", "недавние", "недавних", ru));
    }
    return String.join("\n", lines);
  }

  public static String meetingsLine (Graphs.Graph g, int days, boolean ru) {
    List<String> parts = new ArrayList<>();
    Double meetings = g.metrics.get("meetings"), people = g.metrics.get("people"), topics = g.metrics.get("topics");
    if (meetings != null) parts.add(count(meetings.longValue(), "meeting", "meetings", "встреча", "встречи", "встреч", ru)
      + (ru ? " за " : " in ") + count(days, "day", "days", "день", "дня", "дней", ru));
    if (people != null && people > 0) parts.add(count(people.longValue(), "person", "people", "человек", "человека", "человек", ru));
    if (topics != null) parts.add(count(topics.longValue(), "topic", "topics", "тема", "темы", "тем", ru));
    Double shown = g.metrics.get("shownMeetings");
    if (shown != null && meetings != null && shown < meetings) parts.add(ru ? "показаны " + num(shown.longValue(), true) + " последних" : "latest " + num(shown.longValue(), false) + " shown");
    return join(parts);
  }

  public static String nothingToDraw (Graphs.View v, int days, boolean ru) {
    if (v == Graphs.View.MEETINGS) return ru ? "Нет встреч за последние " + count(days, "", "", "день", "дня", "дней", true) : "No meetings in the last " + days + " days";
    return ru ? "Связей пока нет" : "No ties yet";
  }

  // ---------------------------------------------------------------- places, ties, nodes

  /** "in group «X»", "in X's chat", "in email with X" (Russian: «в группе «X»», «в чате с X», «в переписке с X»). */
  public static String where (Graphs.Place p, boolean ru) {
    if (p == null) return "";
    String name = p.name != null ? p.name : p.ns;
    switch (p.kind) {
      case "group": return ru ? "в группе «" + name + "»" : "in group «" + name + "»";
      case "chat": return ru ? "в чате с " + name : "in " + name + "'s chat";
      case "email": return ru ? "в переписке с " + name : "in email with " + name;
      case "meetings": return ru ? "во встречах" : "in recorded meetings";
      case "assistant": return ru ? "в чате с ассистентом" : "in the assistant's chat";
      default: return ru ? "в «" + name + "»" : "in «" + name + "»";
    }
  }

  /** A shared place as a row: "Your chat with X", "Group «Y»". */
  public static String place (Graphs.Place p, boolean ru) {
    String name = p.name != null ? p.name : p.ns;
    switch (p.kind) {
      case "group": return (ru ? "Группа «" : "Group «") + name + "»";
      case "chat": return (ru ? "Чат с " : "Chat with ") + name;
      case "email": return (ru ? "Переписка с " : "Email with ") + name;
      case "meetings": return ru ? "Записанные встречи" : "Recorded meetings";
      case "assistant": return ru ? "Чат с ассистентом" : "The assistant's chat";
      default: return name;
    }
  }

  /** What ties two people, from the edge's evidence: "29 facts in group «А.Б.В.»; both in group «X.Y.Z.»". */
  public static String tie (Graphs.Edge e, boolean ru) {
    List<String> parts = new ArrayList<>();
    for (Graphs.Evidence v : e.evidence) {
      switch (v.kind) {
        case "fact":
          parts.add(count(v.count, "fact", "facts", "факт", "факта", "фактов", ru) + " " + where(v.place, ru));
          break;
        case "mention":
          parts.add((ru ? "упоминается " : "mentioned ") + where(v.place, ru));
          break;
        case "group": {
          String name = v.title != null ? v.title : v.place != null && v.place.name != null ? v.place.name : v.place != null ? v.place.ns : "?";
          String size = v.members > 0 ? " (" + count(v.members, "member", "members", "участник", "участника", "участников", ru) + ")" : "";
          parts.add((ru ? "оба в группе «" + name + "»" : "both in group «" + name + "»") + size);
          break;
        }
        case "dm": {
          String who = v.title != null ? v.title : v.place != null && v.place.name != null ? v.place.name : "";
          parts.add((ru ? "личный чат с " + who : "a direct chat with " + who) + last(v.date, ru));
          break;
        }
        case "email": {
          String who = v.title != null ? v.title : v.place != null && v.place.name != null ? v.place.name : "";
          parts.add((ru ? "переписка с " + who : "email with " + who) + last(v.date, ru));
          break;
        }
        case "attended":
          parts.add((ru ? "вместе на " + count(v.count, "", "", "встрече", "встречах", "встречах", true)
            : "at " + count(v.count, "meeting", "meetings", "", "", "", false) + " together") + last(v.date, ru));
          break;
        case "org":
          parts.add((ru ? "оба в " : "both at ") + (v.title != null ? v.title : v.source));
          break;
        case "meeting":
          parts.add(ru ? "названы вместе в " + count(v.count, "", "", "встрече", "встречах", "встречах", true)
            : "named together in " + count(v.count, "meeting", "meetings", "", "", "", false));
          break;
        default: {
          // Richer evidence (a DM, a shared small chat, a meeting attended together): its own words.
          String what = v.title != null ? v.title : v.place != null ? place(v.place, ru) : null;
          if (what != null) parts.add(what + (v.date != null ? " · " + date(v.date, null, ru) : ""));
          break;
        }
      }
    }
    if (!parts.isEmpty()) return String.join("; ", parts);
    if (!ru && e.detail != null) return e.detail;
    List<String> kinds = new ArrayList<>();
    for (String k : e.kinds) kinds.add(kind(k, ru));
    return join(kinds);
  }

  private static String last (String date, boolean ru) {
    String d = date(date, null, ru);
    return d == null ? "" : (ru ? ", последнее " : ", last ") + d;
  }

  /** The evidence of a tie one per line for its sheet, weak ones last and said so. */
  public static String tieLines (Graphs.Edge e, boolean ru) {
    List<String> strong = new ArrayList<>(), weak = new ArrayList<>();
    for (Graphs.Evidence v : e.evidence) {
      String line = tie(v, ru);
      if (line.isEmpty()) continue;
      (v.weak ? weak : strong).add(line);
    }
    if (strong.isEmpty() && weak.isEmpty()) return tie(e, ru);
    StringBuilder sb = new StringBuilder(String.join("\n", strong));
    if (!weak.isEmpty()) sb.append(sb.length() > 0 ? "\n" : "").append(ru ? "Слабая связь: " : "Weak: ").append(String.join("; ", weak));
    else if (e.weak) sb.append(ru ? "\n(слабая связь)" : "\n(a weak tie)");
    return sb.toString();
  }

  /** One piece of evidence as a line. */
  public static String tie (Graphs.Evidence v, boolean ru) {
    return tie(new Graphs.Edge("", "", 0, 1, 0, new ArrayList<String>(), null, java.util.Collections.singletonList(v)), ru);
  }

  /** Lines of evidence (a mention's, the direct ones), weak marked. */
  public static String tieLines (List<Graphs.Evidence> evidence, boolean ru) {
    return tieLines(new Graphs.Edge("", "", 0, 1, 0, new ArrayList<String>(), null, evidence), ru);
  }

  /** "Open «Meeting 1» · 29 Oct" for one instance of the evidence. */
  public static String openItem (Graphs.EvidenceItem it, boolean ru) {
    return (ru ? "Открыть «" : "Open «") + (it.title != null ? it.title : it.id) + "»" + (it.date != null ? " · " + date(it.date, null, ru) : "");
  }

  /** "Open «Meeting 2» · 17 Nov" for an evidence item that links somewhere. */
  public static String openEvidence (Graphs.Evidence v, boolean ru) {
    String what = v.title != null ? v.title : v.place != null ? place(v.place, ru) : v.kind;
    return (ru ? "Открыть «" : "Open «") + what + "»" + (v.date != null ? " · " + date(v.date, null, ru) : "");
  }

  private static String kind (String k, boolean ru) {
    switch (k) {
      case "fact": return ru ? "факты" : "facts";
      case "mention": return ru ? "упоминания" : "mentions";
      case "group": return ru ? "общая группа" : "a shared group";
      case "meeting": return ru ? "общая встреча" : "a shared meeting";
      case "chat": return ru ? "чат" : "chat";
      case "email": return ru ? "почта" : "email";
      case "meetings": return ru ? "встречи" : "meetings";
      default: return k;
    }
  }

  /** The details sheet's text for a dot: its subtitle, then what the server knows (composed in Russian). */
  public static String nodeInfo (Graphs.Graph g, Graphs.Node n, String today, boolean ru) {
    List<String> lines = new ArrayList<>();
    String sub = subtitle(g, n, today, ru);
    if (sub != null) lines.add(sub);
    if (!ru && n.detail != null) {
      lines.add(n.detail);
    } else {
      List<String> parts = new ArrayList<>();
      if (n.ties > 0) parts.add(count(n.ties, "tie", "ties", "связь", "связи", "связей", ru));
      if (n.has("bridge")) parts.add(ru ? "связывает разные круги" : "links your circles");
      if ("person".equals(g.view) && !n.focus) {
        int c = -1;
        for (int i = 0; i < g.nodes.size(); i++) if (g.nodes.get(i).focus) c = i;
        Graphs.Edge e = c >= 0 ? g.edge(c, g.indexOf(n.id)) : null;
        if (e != null) parts.add(tie(e, ru));
      }
      if (!parts.isEmpty()) lines.add(join(parts));
      else if (n.detail != null && !ru) lines.add(n.detail);
    }
    return String.join("\n", lines);
  }

  /** The dot's second line: its circle, "mutual contact", "in 3 meetings", a date. */
  public static String subtitle (Graphs.Graph g, Graphs.Node n, String today, boolean ru) {
    if ("meeting".equals(n.kind)) return date(n.date != null ? n.date : n.subtitle, today, ru);
    if ("topic".equals(n.kind) || ("person".equals(n.kind) && "meetings".equals(g.view))) {
      if (n.meetings > 0) return ru ? "в " + count(n.meetings, "", "", "встрече", "встречах", "встречах", true) : "in " + count(n.meetings, "meeting", "meetings", "", "", "", false);
      return n.subtitle;
    }
    if ("place".equals(n.kind) && n.place != null) return place(n.place, ru);
    if (n.has("mutual")) return ru ? "общий знакомый" : "mutual contact";
    if (n.has("chain")) return ru ? "звено цепочки" : "on the chain to them";
    if (n.circle != null && g.group(n.group) != null && !g.group(n.group).label.isEmpty()) return (ru ? "круг «" : "circle «") + g.group(n.group).label + "»";
    if ("you".equals(n.kind)) return ru ? "вы" : "you";
    return ru ? null : n.subtitle;
  }

  // ---------------------------------------------------------------- intro (path)

  public static String introTitle (Graphs.Graph g, boolean ru) {
    String name = g.subjectName != null ? g.subjectName : "?";
    if (g.sourceYou || g.sourceId == null) return (ru ? "Как вы знакомы с " : "How you know ") + name;
    return (ru ? "Как " + g.sourceName + " знаком с " : "How " + g.sourceName + " knows ") + name;
  }

  /** One line under the title: direct, or ask a mutual contact, or the chain, or nothing found. */
  public static String introSummary (Graphs.Graph g, boolean ru) {
    String name = g.subjectName != null ? g.subjectName : "?";
    List<String> parts = new ArrayList<>();
    if (g.direct) {
      parts.add(ru ? "Вы знакомы напрямую" : "You know " + name + " directly");
      if (!g.places.isEmpty()) parts.add(count(g.places.size(), "shared place", "shared places", "общее место", "общих места", "общих мест", ru));
    }
    if (g.mutualTotal > 0) {
      parts.add(ru ? "общих знакомых: " + num(g.mutualTotal, true) + " — попросите кого-то из них познакомить"
        : count(g.mutualTotal, "mutual contact", "mutual contacts", "", "", "", false) + " — ask one of them for an intro");
    } else if (g.chain != null && g.chain.size() > 2) {
      int between = g.chain.size() - 2;
      parts.add(ru ? "Общих знакомых нет; кратчайшая цепочка — через " + count(between, "", "", "человека", "человек", "человек", true)
        : "No mutual contacts; the shortest chain goes through " + count(between, "person", "people", "", "", "", false));
    } else if (!g.direct) {
      parts.add(ru ? "Путь пока не найден" : "No way to them found yet");
    }
    return join(parts);
  }

  // ---------------------------------------------------------------- pulse

  public static String pulseList (Graphs.PulseList l, boolean ru) {
    switch (l) {
      case RISING: return ru ? "Новые" : "Rising";
      case FADING: return ru ? "Пропадают" : "Fading";
      default: return ru ? "Недавно" : "Lately";
    }
  }

  /** "7 days" / "5,5 дня" / "1 день": a per-month count of active days, fractions in the genitive singular. */
  static String perMonthDays (double v, boolean ru) {
    String n = dec(v, ru);
    if (!ru) return n + (n.equals("1") ? " day" : " days");
    boolean whole = Math.round(v * 10) % 10 == 0;
    return n + " " + (whole ? ru(Math.round(v), "день", "дня", "дней") : "дня");
  }

  /** Why someone is on the list, short enough for a row at 720 px: "7 days a month before, now 1". */
  public static String pulseWhy (Graphs.PulseItem it, Graphs.PulseList l, String today, boolean ru) {
    switch (l) {
      case FADING:
        return ru ? "было " + perMonthDays(it.beforePerMonth, true) + " в месяц, теперь " + dec(it.recentPerMonth, true)
          : perMonthDays(it.beforePerMonth, false) + " a month before, now " + dec(it.recentPerMonth, false);
      case RISING: {
        boolean newThisYear = it.first != null && today != null && Graphs.days(it.first, today) <= 366;
        String s = perMonthDays(it.recentPerMonth, ru) + (ru ? " в месяц" : " a month");
        return s + (newThisYear ? (ru ? ", новый в этом году" : ", new this year") : (ru ? " сейчас" : " now"));
      }
      default:
        return ru ? count(it.lately, "", "", "активный день", "активных дня", "активных дней", true) + " за 2 недели"
          : count(it.lately, "active day", "active days", "", "", "", false) + " in 2 weeks";
    }
  }

  /** "Telegram 1,234 · email 3 · meetings 6": where the days were counted. */
  public static String pulseSources (Graphs.PulseItem it, boolean ru) {
    List<String> parts = new ArrayList<>();
    if (it.telegram > 0) parts.add("Telegram " + num(it.telegram, ru));
    if (it.email > 0) parts.add((ru ? "почта " : "email ") + num(it.email, ru));
    if (it.meetings > 0) parts.add((ru ? "встречи " : "meetings ") + num(it.meetings, ru));
    return join(parts);
  }

  /** The footer: newest data per source. */
  public static String asOf (Graphs.Pulse p, boolean ru) {
    List<String> parts = new ArrayList<>();
    if (p.asOfTelegram != null) parts.add("Telegram " + date(p.asOfTelegram, p.today, ru));
    if (p.asOfEmail != null) parts.add((ru ? "почта " : "email ") + date(p.asOfEmail, p.today, ru));
    if (p.asOfMeetings != null) parts.add((ru ? "встречи " : "meetings ") + date(p.asOfMeetings, p.today, ru));
    if (parts.isEmpty()) return null;
    return (ru ? "Данные по: " : "Data up to: ") + join(parts);
  }

  public static String telegramBanner (String date, String today, boolean ru) {
    return ru ? "Данные Telegram заканчиваются " + date(date, today, true) : "Telegram data ends " + date(date, today, false);
  }

  // ---------------------------------------------------------------- health

  public static String sourceLabel (Graphs.Source s, boolean ru) {
    return sourceLabel(s.id, s.label, ru);
  }

  public static String sourceLabel (String id, String label, boolean ru) {
    switch (id == null ? "" : id) {
      case "telegram": return ru ? "Чаты Telegram" : "Telegram chats";
      case "groups": return ru ? "Группы Telegram" : "Telegram groups";
      case "whatsapp": return ru ? "Чаты WhatsApp" : "WhatsApp chats";
      case "wagroups": return ru ? "Группы WhatsApp" : "WhatsApp groups";
      case "email": return ru ? "Почта" : "Email";
      case "meetings": return ru ? "Встречи" : "Meetings";
      case "assistant": return ru ? "Чат с ассистентом" : "The assistant's chat";
      case "location": return ru ? "Места" : "Locations";
      case "notes": return ru ? "Заметки" : "Notes";
      default: return label != null ? label : id;
    }
  }

  public static String status (String status, boolean ru) {
    switch (status) {
      case "ok": return ru ? "в порядке" : "OK";
      case "stale": return ru ? "отстаёт" : "Behind";
      // its import is off (jagajaga/suslik #29): the data already in the graph stays, nothing is behind
      case "off": return ru ? "Импорт выкл." : "Import off";
      case "manual": return ru ? "вручную" : "Manual";
      case "outside": return ru ? "вне графа" : "Not in graph";
      default: return status;
    }
  }

  /** A catalog source's name: the known ones in the app's language, others as the server labels them. */
  public static String catalogLabel (Graphs.CatalogEntry c, boolean ru) {
    switch (c.id) {
      case "telegram": return "Telegram";
      case "whatsapp": return "WhatsApp";
      case "gmail": return "Gmail";
      case "meetings": return ru ? "Встречи" : "Meetings";
      case "calendar": return ru ? "Google Календарь" : "Google Calendar";
      case "contacts": return ru ? "Google Контакты" : "Google Contacts";
      case "location": return ru ? "Места" : "Locations";
      case "notes": return ru ? "Заметки" : "Notes";
      case "garmin": return "Garmin";
      case "slack": return "Slack";
      default: return c.label != null ? c.label : c.id;
    }
  }

  /** A catalog card's line: in the graph (how much, how far back) or not, and when its backup last wrote. */
  public static String catalogLine (Graphs.CatalogEntry c, String today, boolean ru) {
    List<String> parts = new ArrayList<>();
    if (c.inGraph) {
      parts.add((ru ? "в графе: " : "in the graph: ") + count(c.episodes, "episode", "episodes", "эпизод", "эпизода", "эпизодов", ru));
      String from = date(c.oldest, today, ru), to = date(c.newest, today, ru);
      if (from != null && to != null) parts.add(from + " – " + to);
      else if (to != null) parts.add((ru ? "новейшее " : "newest ") + to);
    } else if (c.graphSources.isEmpty()) {
      parts.add(ru ? "не в графе: Суслик читает напрямую" : "not in the graph: Suslik reads it directly");
    } else {
      parts.add(ru ? "ещё не в графе" : "not in the graph yet");
    }
    if (c.exportLastWrite != null) parts.add((ru ? "бэкап " : "backed up ") + date(c.exportLastWrite, today, ru));
    return join(parts);
  }

  /** "newest 11 Nov · imported 19 Nov · 18,680 episodes". */
  public static String sourceLine (Graphs.Source s, String today, boolean ru) {
    List<String> parts = new ArrayList<>();
    if (s.newest != null) parts.add((ru ? "новейшее " : "newest ") + date(s.newest, today, ru));
    if (s.lastWrite != null) parts.add((ru ? "импорт " : "imported ") + date(s.lastWrite, today, ru));
    parts.add(count(s.episodes, "episode", "episodes", "эпизод", "эпизода", "эпизодов", ru));
    return join(parts);
  }

  public static String warning (Graphs.Warning w, Graphs.Health h, String today, boolean ru) {
    for (Graphs.Source s : h.sources) {
      if (s.id.equals(w.source) && "stale".equals(s.status) && s.newest != null) {
        long days = Math.round(s.dataAgeDays);
        // "Telegram chats: 8 days behind (newest 18 Nov, last import 26 Nov)", as the server words it (jagajaga/suslik #29)
        return ru ? sourceLabel(s, true) + ": отставание " + count(days, "", "", "день", "дня", "дней", true) + " (новейшие данные " + date(s.newest, today, true)
          + (s.lastWrite != null ? ", последний импорт " + date(s.lastWrite, today, true) : "") + ")"
          : sourceLabel(s, false) + ": " + count(days, "day", "days", "", "", "", false) + " behind (newest " + date(s.newest, today, false)
          + (s.lastWrite != null ? ", last import " + date(s.lastWrite, today, false) : "") + ")";
      }
    }
    return w.text;
  }

  /** Row titles of the counts (totals, dates, registry, network); null for keys not shown. */
  public static String countLabel (String group, String key, boolean ru) {
    switch (group + "." + key) {
      case "totals.episodes": return ru ? "Эпизоды" : "Episodes";
      case "totals.facts": return ru ? "Факты" : "Facts";
      case "totals.entities": return ru ? "Сущности" : "Entities";
      case "totals.linkedEntities": return ru ? "Сущности, связанные с людьми" : "Entities linked to people";
      case "totals.entitiesWithoutFacts": return ru ? "Сущности без фактов" : "Entities without facts";
      case "totals.namespaces": return ru ? "Пространства" : "Namespaces";
      case "dates.future": return ru ? "Даты в будущем" : "Dated in the future";
      case "dates.before1990": return ru ? "Даты до 1990 года" : "Dated before 1990";
      case "dates.invalidBeforeValid": return ru ? "Конец раньше начала" : "End before start";
      case "dates.undated": return ru ? "Без даты" : "Undated";
      case "registry.active": return ru ? "Люди в реестре" : "People in the registry";
      case "registry.merged": return ru ? "Объединены" : "Merged";
      case "registry.pendingQuestions": return ru ? "Вопросы «тот же человек?»" : "Open “same person?” questions";
      case "network.people": return ru ? "Люди в сети связей" : "People in the network";
      case "network.ties": return ru ? "Связи" : "Ties";
      case "network.circles": return ru ? "Круги" : "Circles";
      default: return null;
    }
  }

  public static String countsHeader (String group, boolean ru) {
    switch (group) {
      case "totals": return ru ? "Граф" : "The graph";
      case "dates": return ru ? "Даты фактов" : "Fact dates";
      case "registry": return ru ? "Реестр людей" : "People registry";
      case "network": return ru ? "Сеть связей" : "Network";
      default: return group;
    }
  }

  // ---------------------------------------------------------------- issues

  public static String issueKind (String kind, boolean ru) {
    switch (kind) {
      case "stale_source": return ru ? "Источники отстают" : "Stale sources";
      case "junk_person": return ru ? "Не люди среди людей" : "Junk “people”";
      case "duplicate": return ru ? "Возможные дубли" : "Likely duplicates";
      case "unnamed_group": return ru ? "Группы без названия" : "Groups without a name";
      case "stray_namespace": return ru ? "Записи вне чатов" : "Stray namespaces";
      case "bad_date": return ru ? "Неверные даты" : "Wrong dates";
      default: return kind;
    }
  }

  public static String severity (String severity, boolean ru) {
    switch (severity) {
      case "high": return ru ? "важно" : "high";
      case "medium": return ru ? "средне" : "medium";
      default: return ru ? "мелочь" : "low";
    }
  }

  /** The issue's title, composed in Russian from its subject. */
  public static String issueTitle (Graphs.Issue i, String today, boolean ru) {
    if ("stale_source".equals(i.kind) && i.subject("newest") != null) {
      String label = sourceLabel(i.subject("id"), i.subject("label"), ru);
      return label + (ru ? ": ничего новее " : ": nothing newer than ") + date(i.subject("newest"), today, ru);
    }
    if (!ru) return i.title;
    switch (i.kind) {
      case "junk_person": {
        String n = i.subject("name");
        return n != null ? "«" + n + "» записан как человек" : i.title;
      }
      case "duplicate": {
        String a = i.pair("a", "name"), b = i.pair("b", "name");
        return a != null && b != null ? "«" + a + "» и «" + b + "» — возможно, один человек" : i.title;
      }
      case "unnamed_group": {
        String ns = i.subject("ns");
        String id = ns != null ? ns.replaceFirst("^tgchat_", "") : "?";
        return "Группа " + id + " без названия";
      }
      case "stray_namespace": {
        String ns = i.subject("ns");
        int n = i.subject.optInt("episodes");
        return ns != null && n > 0 ? count(n, "", "", "эпизод", "эпизода", "эпизодов", true) + " в пространстве «" + ns + "»" : i.title;
      }
      case "stale_source": {
        String label = sourceLabel(i.subject("id"), i.subject("label"), true), newest = i.subject("newest");
        return label != null && newest != null ? label + ": ничего новее " + date(newest, today, true) : i.title;
      }
      case "bad_date": {
        String f = i.subject("fact");
        return f != null ? f : i.title;
      }
      default:
        return i.title;
    }
  }

  /** The issue's second line: a stale source's dates composed (both languages); otherwise the server's (English) detail. */
  public static String issueDetail (Graphs.Issue i, String today, boolean ru) {
    if ("stale_source".equals(i.kind) && i.subject("lastWrite") != null && i.subject("newest") != null) {
      return ru ? "последний импорт " + date(i.subject("lastWrite"), today, true) + ", новейшие данные " + date(i.subject("newest"), today, true)
        : "last import " + date(i.subject("lastWrite"), today, false) + ", newest data " + date(i.subject("newest"), today, false);
    }
    return i.detail;
  }

  /** An action's button: in Russian by kind; "Open «A»" when a pair has two opens. */
  public static String action (Graphs.Issue i, Graphs.Action a, boolean ru) {
    switch (a.kind) {
      case "open": {
        String who = null;
        if ("pair".equals(i.subjectType)) {
          if (a.link != null && a.link.equals(i.pair("a", "link"))) who = i.pair("a", "name");
          else if (a.link != null && a.link.equals(i.pair("b", "link"))) who = i.pair("b", "name");
        }
        return (ru ? "Открыть" : "Open") + (who != null ? " «" + who + "»" : "");
      }
      case "rename": return ru ? "Переименовать" : "Rename";
      case "merge": return ru ? "Это один человек" : "Same person";
      case "different": return ru ? "Это разные люди" : "Different people";
      case "ask": return ru ? "Спросить Суслика" : "Ask Suslik";
      case "not_person": case "hide": return ru ? "Не человек" : "Not a person";
      case "name": return ru ? "Назвать" : "Name it";
      default: return a.label;
    }
  }

  /** A fix taken but not confirmed by the server yet, in its problem's row ("Not a person · waiting to sync"). */
  public static String fixLabel (String kind, boolean ru) {
    switch (kind) {
      case "not_person": return ru ? "Не человек" : "Not a person";
      case "rename": return ru ? "Переименование" : "Renamed";
      case "merge": return ru ? "Один человек" : "Same person";
      case "different": return ru ? "Разные люди" : "Different people";
      default: return ru ? "Исправление" : "Fixed";
    }
  }

  /** Why an action cannot run yet (the server's reason, in Russian for the known ones). */
  public static String why (Graphs.Action a, boolean ru) {
    if (!ru) return a.why != null ? a.why : "not possible yet";
    switch (a.kind) {
      case "hide": return "в реестре людей пока нет состояния «не человек»; переименуйте или спросите Суслика";
      case "name": return "назвать группу пока можно только в веб-панели People (graph-ui)";
      default: return a.why != null ? a.why : "пока недоступно";
    }
  }

  /** The confirmation before a merge / different. */
  public static String confirm (Graphs.Issue i, Graphs.Action a, boolean ru) {
    String x = i.pair("a", "name"), y = i.pair("b", "name");
    if (x == null) x = "?";
    if (y == null) y = "?";
    if ("merge".equals(a.kind)) return ru ? "«" + x + "» и «" + y + "» — один и тот же человек?" : "Are «" + x + "» and «" + y + "» the same person?";
    return ru ? "«" + x + "» и «" + y + "» — разные люди?" : "Are «" + x + "» and «" + y + "» different people?";
  }

  static String join (List<String> parts) {
    List<String> keep = new ArrayList<>();
    for (String p : parts) if (p != null && !p.isEmpty()) keep.add(p);
    return String.join(" · ", keep);
  }
}
