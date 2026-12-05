/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Graphs section's words, composed from the structured fields (evidence, meta, places, months, counts) where the
 * server's `title`, `subtitle` and `detail` strings have none.
 */
// feature: graphs
public final class GraphText {
  private GraphText () { }

  // ---------------------------------------------------------------- numbers, plurals, dates

  public static String en (long n, String one, String other) {
    return n == 1 ? one : other;
  }

  /** "1,234". */
  public static String num (long n) {
    return String.format(Locale.US, "%,d", n);
  }

  /** "7", "0.2": at most one decimal, none when whole. */
  public static String dec (double v) {
    double r = Math.round(v * 10) / 10.0;
    return r == Math.rint(r) ? Long.toString((long) r) : String.format(Locale.US, "%.1f", r);
  }

  public static String count (long n, String one, String other) {
    return num(n) + " " + en(n, one, other);
  }

  private static final String[] EN_MONTHS = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
  private static final String[] EN_MONTHS_NOM = EN_MONTHS;

  /**
   * "11 Nov" from "2026-11-11", or the phone's day of an ISO time (never its UTC day); with the year when it is not
   * [today]'s ([When#day]). Null for nothing or a malformed one.
   */
  public static String date (String day, String today) {
    return When.day(day, today, When.local());
  }

  /** A month label under a sparkline: "Nov" / "ноя" from "2026-11". */
  public static String month (String yearMonth) {
    if (yearMonth == null || yearMonth.length() < 7) return "";
    try {
      int m = Integer.parseInt(yearMonth.substring(5, 7));
      return m >= 1 && m <= 12 ? EN_MONTHS_NOM[m - 1] : "";
    } catch (NumberFormatException e) {
      return "";
    }
  }

  // ---------------------------------------------------------------- the section

  public static String section () { return "Graphs"; }

  public static String tab (Graphs.View v) {
    switch (v) {
      case CIRCLES: return "Circles";
      case PERSON: return "Person";
      case INTRO: return "Intro";
      case PULSE: return "Pulse";
      case MEETINGS: return "Meetings";
      default: return v.key;
    }
  }

  /** What a failed answer means for him (the gateway's own sentence when it has nothing better). */
  public static String error (int status, String message) {
    switch (status) {
      case 501: return "Memory isn't set up on your server";
      case 403: return "Only the server's owner can see this";
      case 503: return "Memory is starting up. Try again in a few minutes.";
      case 404: return "Not in your people";
      case 409: return "Several people have this name. Pick one.";
      // the memory store's own error text is not his: what happened, in plain words
      case 502: return "Memory didn't answer. Try again in a minute.";
      default: return PlainReason.of(status, message);
    }
  }

  /** Under the circles: "12 circles · 400 people · 1,234 ties · 50 shown". */
  public static String networkLine (Graphs.Graph g) {
    List<String> parts = new ArrayList<>();
    Double circles = g.metrics.get("circles"), people = g.metrics.get("people"), ties = g.metrics.get("ties");
    if (circles != null) parts.add(count(circles.longValue(), "circle", "circles"));
    if (people != null) parts.add(count(people.longValue(), "person", "people"));
    if (ties != null) parts.add(count(ties.longValue(), "tie", "ties"));
    if (g.truncatedTotal > 0 && g.nodes.size() < g.truncatedTotal) parts.add(num(g.nodes.size()) + " shown");
    return join(parts);
  }

  /** Under a focused circle's name: where it comes from, how many people, when it was last alive. */
  public static String circleAbout (Graphs.Group gr, String today) {
    List<String> parts = new ArrayList<>();
    String kind = "org".equals(gr.kind) ? "workplace" : "meetings".equals(gr.kind) ? "meeting series"
      : "group chats";
    String from = gr.title != null && !gr.title.equals(gr.label) ? "«" + gr.title + "»" : null;
    parts.add(from != null ? kind + " " + from : kind);
    if (gr.size > 0) parts.add(count(gr.size, "person", "people"));
    String last = gr.last != null ? date(gr.last, today) : null;
    if (last != null) parts.add("active " + last);
    String s = join(parts);
    return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
  }

  /** A circle's member in its list: the other circles they are in, when he was last in touch, their ties here. */
  public static String memberLine (Graphs.Graph g, Graphs.Node n, int circle, String today) {
    List<String> parts = new ArrayList<>();
    List<String> other = new ArrayList<>();
    for (int c : n.circles) {
      Graphs.Group gr = g.group(c);
      if (c != circle && gr != null) other.add(gr.label);
    }
    if (!other.isEmpty()) parts.add("also in " + String.join(", ", other));
    String last = n.last != null ? date(n.last, today) : null;
    if (last != null) parts.add("in touch " + last);
    int ties = 0;
    int i = g.indexOf(n.id);
    if (i >= 0) ties = g.edgesOf(i).size();
    if (ties > 0) parts.add(count(ties, "tie here", "ties here"));
    return join(parts);
  }

  /** Why a place was folded into a circle, in a few words. */
  public static String mergedReason (String reason) {
    if (reason == null) return "";
    switch (reason) {
      case "event": return "one occasion";
      case "unnamed": return "a chat without a name";
      case "workplace": return "named after the workplace";
      case "same": return "the same chat";
      case "overlap": return "mostly the same people";
      case "series": return "the same occasion again";
      case "same people": return "the same people";
      default: return reason;
    }
  }

  /** A circle's sheet: its name and where the name comes from, its place, what was folded into it, its meetings. */
  public static String circleSheet (Graphs.Group gr, String today) {
    List<String> lines = new ArrayList<>();
    lines.add(gr.label);
    if ("owner".equals(gr.nameSource)) lines.add("Your name" + (gr.generatedName != null && !gr.generatedName.equals(gr.label)
      ? "; suggested: " + gr.generatedName : ""));
    else if ("generated".equals(gr.nameSource)) lines.add("Named from its chats and people");
    String about = circleAbout(gr, today);
    if (!about.isEmpty()) lines.add(about);
    if (!gr.merged.isEmpty()) {
      List<String> m = new ArrayList<>();
      for (int i = 0; i < Math.min(6, gr.merged.size()); i++) {
        Graphs.Merged x = gr.merged.get(i);
        m.add("«" + x.title + "» (" + mergedReason(x.reason) + ")");
      }
      lines.add("Also: " + String.join(", ", m) + (gr.merged.size() > 6 ? " and " + (gr.merged.size() - 6) + " more" : ""));
    }
    if (!gr.leads.isEmpty() || !gr.meetings.isEmpty()) {
      if (!gr.meetings.isEmpty()) lines.add("Meetings: " + count(gr.meetings.size(), "recent", "recent"));
    }
    return String.join("\n", lines);
  }

  public static String meetingsLine (Graphs.Graph g, int days) {
    List<String> parts = new ArrayList<>();
    Double meetings = g.metrics.get("meetings"), people = g.metrics.get("people"), topics = g.metrics.get("topics");
    if (meetings != null) parts.add(count(meetings.longValue(), "meeting", "meetings")
      + " in " + count(days, "day", "days"));
    if (people != null && people > 0) parts.add(count(people.longValue(), "person", "people"));
    if (topics != null) parts.add(count(topics.longValue(), "topic", "topics"));
    Double shown = g.metrics.get("shownMeetings");
    if (shown != null && meetings != null && shown < meetings) parts.add("latest " + num(shown.longValue()) + " shown");
    return join(parts);
  }

  public static String nothingToDraw (Graphs.View v, int days) {
    if (v == Graphs.View.MEETINGS) return "No meetings in the last " + days + " days";
    return "No ties yet";
  }

  // ---------------------------------------------------------------- places, ties, nodes

  /** "in group «X»", "in X's chat", "in email with X". */
  public static String where (Graphs.Place p) {
    if (p == null) return "";
    String name = p.name != null ? p.name : p.ns;
    switch (p.kind) {
      case "group": return "in group «" + name + "»";
      case "chat": return "in " + name + "'s chat";
      case "email": return "in email with " + name;
      case "meetings": return "in recorded meetings";
      case "assistant": return "in the assistant's chat";
      default: return "in «" + name + "»";
    }
  }

  /** A shared place as a row: "Your chat with X", "Group «Y»". */
  public static String place (Graphs.Place p) {
    String name = p.name != null ? p.name : p.ns;
    switch (p.kind) {
      case "group": return "Group «" + name + "»";
      case "chat": return "Chat with " + name;
      case "email": return "Email with " + name;
      case "meetings": return "Recorded meetings";
      case "assistant": return "The assistant's chat";
      default: return name;
    }
  }

  /** What ties two people, from the edge's evidence: "29 facts in group «А.Б.В.»; both in group «X.Y.Z.»". */
  public static String tie (Graphs.Edge e) {
    List<String> parts = new ArrayList<>();
    for (Graphs.Evidence v : e.evidence) {
      switch (v.kind) {
        case "fact":
          parts.add(count(v.count, "fact", "facts") + " " + where(v.place));
          break;
        case "mention":
          parts.add("mentioned " + where(v.place));
          break;
        case "group": {
          String name = v.title != null ? v.title : v.place != null && v.place.name != null ? v.place.name : v.place != null ? v.place.ns : "?";
          String size = v.members > 0 ? " (" + count(v.members, "member", "members") + ")" : "";
          parts.add(("both in group «" + name + "»") + size);
          break;
        }
        case "dm": {
          String who = v.title != null ? v.title : v.place != null && v.place.name != null ? v.place.name : "";
          parts.add(("a direct chat with " + who) + last(v.date));
          break;
        }
        case "email": {
          String who = v.title != null ? v.title : v.place != null && v.place.name != null ? v.place.name : "";
          parts.add(("email with " + who) + last(v.date));
          break;
        }
        case "attended":
          parts.add(("at " + count(v.count, "meeting", "meetings") + " together") + last(v.date));
          break;
        case "org":
          parts.add("both at " + (v.title != null ? v.title : v.source));
          break;
        case "meeting":
          parts.add("named together in " + count(v.count, "meeting", "meetings"));
          break;
        default: {
          // Richer evidence (a DM, a shared small chat, a meeting attended together): its own words.
          String what = v.title != null ? v.title : v.place != null ? place(v.place) : null;
          if (what != null) parts.add(what + (v.date != null ? " · " + date(v.date, null) : ""));
          break;
        }
      }
    }
    if (!parts.isEmpty()) return String.join("; ", parts);
    if (e.detail != null) return e.detail;
    List<String> kinds = new ArrayList<>();
    for (String k : e.kinds) kinds.add(kind(k));
    return join(kinds);
  }

  private static String last (String date) {
    String d = date(date, null);
    return d == null ? "" : ", last " + d;
  }

  /** The evidence of a tie one per line for its sheet, weak ones last and said so. */
  public static String tieLines (Graphs.Edge e) {
    List<String> strong = new ArrayList<>(), weak = new ArrayList<>();
    for (Graphs.Evidence v : e.evidence) {
      String line = tie(v);
      if (line.isEmpty()) continue;
      (v.weak ? weak : strong).add(line);
    }
    if (strong.isEmpty() && weak.isEmpty()) return tie(e);
    StringBuilder sb = new StringBuilder(String.join("\n", strong));
    if (!weak.isEmpty()) sb.append(sb.length() > 0 ? "\n" : "").append("Weak: ").append(String.join("; ", weak));
    else if (e.weak) sb.append("\n(a weak tie)");
    return sb.toString();
  }

  /** One piece of evidence as a line. */
  public static String tie (Graphs.Evidence v) {
    return tie(new Graphs.Edge("", "", 0, 1, 0, new ArrayList<String>(), null, java.util.Collections.singletonList(v)));
  }

  /** Lines of evidence (a mention's, the direct ones), weak marked. */
  public static String tieLines (List<Graphs.Evidence> evidence) {
    return tieLines(new Graphs.Edge("", "", 0, 1, 0, new ArrayList<String>(), null, evidence));
  }

  /** "Open «Meeting 1» · 29 Oct" for one instance of the evidence. */
  public static String openItem (Graphs.EvidenceItem it) {
    return "Open «" + (it.title != null ? it.title : it.id) + "»" + (it.date != null ? " · " + date(it.date, null) : "");
  }

  /** "Open «Meeting 2» · 17 Nov" for an evidence item that links somewhere. */
  public static String openEvidence (Graphs.Evidence v) {
    String what = v.title != null ? v.title : v.place != null ? place(v.place) : v.kind;
    return "Open «" + what + "»" + (v.date != null ? " · " + date(v.date, null) : "");
  }

  private static String kind (String k) {
    switch (k) {
      case "fact": return "facts";
      case "mention": return "mentions";
      case "group": return "a shared group";
      case "meeting": return "a shared meeting";
      case "chat": return "chat";
      case "email": return "email";
      case "meetings": return "meetings";
      default: return k;
    }
  }

  /** The details sheet's text for a dot: its subtitle, then what the server knows (composed here). */
  public static String nodeInfo (Graphs.Graph g, Graphs.Node n, String today) {
    List<String> lines = new ArrayList<>();
    String sub = subtitle(g, n, today);
    if (sub != null) lines.add(sub);
    if (n.detail != null) {
      lines.add(n.detail);
    } else {
      List<String> parts = new ArrayList<>();
      if (n.ties > 0) parts.add(count(n.ties, "tie", "ties"));
      if (n.has("bridge")) parts.add("links your circles");
      if ("person".equals(g.view) && !n.focus) {
        int c = -1;
        for (int i = 0; i < g.nodes.size(); i++) if (g.nodes.get(i).focus) c = i;
        Graphs.Edge e = c >= 0 ? g.edge(c, g.indexOf(n.id)) : null;
        if (e != null) parts.add(tie(e));
      }
      if (!parts.isEmpty()) lines.add(join(parts));
      else if (n.detail != null) lines.add(n.detail);
    }
    return String.join("\n", lines);
  }

  /** The dot's second line: its circle, "mutual contact", "in 3 meetings", a date. */
  public static String subtitle (Graphs.Graph g, Graphs.Node n, String today) {
    if ("meeting".equals(n.kind)) return date(n.date != null ? n.date : n.subtitle, today);
    if ("topic".equals(n.kind) || ("person".equals(n.kind) && "meetings".equals(g.view))) {
      if (n.meetings > 0) return "in " + count(n.meetings, "meeting", "meetings");
      return n.subtitle;
    }
    if ("place".equals(n.kind) && n.place != null) return place(n.place);
    if (n.has("mutual")) return "mutual contact";
    if (n.has("chain")) return "on the chain to them";
    if (n.circle != null && g.group(n.group) != null && !g.group(n.group).label.isEmpty()) return "circle «" + g.group(n.group).label + "»";
    if ("you".equals(n.kind)) return "you";
    return n.subtitle;
  }

  // ---------------------------------------------------------------- intro (path)

  public static String introTitle (Graphs.Graph g) {
    String name = g.subjectName != null ? g.subjectName : "?";
    if (g.sourceYou || g.sourceId == null) return "How you know " + name;
    return ("How " + g.sourceName + " knows ") + name;
  }

  /** One line under the title: direct, or ask a mutual contact, or the chain, or nothing found. */
  public static String introSummary (Graphs.Graph g) {
    String name = g.subjectName != null ? g.subjectName : "?";
    List<String> parts = new ArrayList<>();
    if (g.direct) {
      parts.add("You know " + name + " directly");
      if (!g.places.isEmpty()) parts.add(count(g.places.size(), "shared place", "shared places"));
    }
    if (g.mutualTotal > 0) {
      parts.add(count(g.mutualTotal, "mutual contact", "mutual contacts") + " — ask one of them for an intro");
    } else if (g.chain != null && g.chain.size() > 2) {
      int between = g.chain.size() - 2;
      parts.add("No mutual contacts; the shortest chain goes through " + count(between, "person", "people"));
    } else if (!g.direct) {
      parts.add("No way to them found yet");
    }
    return join(parts);
  }

  // ---------------------------------------------------------------- pulse

  public static String pulseList (Graphs.PulseList l) {
    switch (l) {
      case RISING: return "Rising";
      case FADING: return "Fading";
      default: return "Lately";
    }
  }

  /** "7 days" / "5,5 дня" / "1 день": a per-month count of active days, fractions in the genitive singular. */
  static String perMonthDays (double v) {
    String n = dec(v);
    return n + (n.equals("1") ? " day" : " days");
  }

  /** Why someone is on the list, short enough for a row at 720 px: "7 days a month before, now 1". */
  public static String pulseWhy (Graphs.PulseItem it, Graphs.PulseList l, String today) {
    switch (l) {
      case FADING:
        return perMonthDays(it.beforePerMonth) + " a month before, now " + dec(it.recentPerMonth);
      case RISING: {
        boolean newThisYear = it.first != null && today != null && Graphs.days(it.first, today) <= 366;
        String s = perMonthDays(it.recentPerMonth) + " a month";
        return s + (newThisYear ? ", new this year" : " now");
      }
      default:
        return count(it.lately, "active day", "active days") + " in 2 weeks";
    }
  }

  /** "Telegram 1,234 · email 3 · meetings 6": where the days were counted. */
  public static String pulseSources (Graphs.PulseItem it) {
    List<String> parts = new ArrayList<>();
    if (it.telegram > 0) parts.add("Telegram " + num(it.telegram));
    if (it.email > 0) parts.add("email " + num(it.email));
    if (it.meetings > 0) parts.add("meetings " + num(it.meetings));
    return join(parts);
  }

  /** The footer: newest data per source. */
  public static String asOf (Graphs.Pulse p) {
    List<String> parts = new ArrayList<>();
    if (p.asOfTelegram != null) parts.add("Telegram " + date(p.asOfTelegram, p.today));
    if (p.asOfEmail != null) parts.add("email " + date(p.asOfEmail, p.today));
    if (p.asOfMeetings != null) parts.add("meetings " + date(p.asOfMeetings, p.today));
    if (parts.isEmpty()) return null;
    return "Data up to: " + join(parts);
  }

  public static String telegramBanner (String date, String today) {
    return "Telegram data ends " + date(date, today);
  }

  // ---------------------------------------------------------------- health

  public static String sourceLabel (Graphs.Source s) {
    return sourceLabel(s.id, s.label);
  }

  public static String sourceLabel (String id, String label) {
    switch (id == null ? "" : id) {
      case "telegram": return "Telegram chats";
      case "groups": return "Telegram groups";
      case "whatsapp": return "WhatsApp chats";
      case "wagroups": return "WhatsApp groups";
      case "email": return "Email";
      case "assistant": return "The assistant's chat";
      // a memory source's own part of the graph: its one name (MemorySources.title)
      case "meetings": case "location": case "notes": return MemorySources.title(id, label);
      default: return label != null ? label : id;
    }
  }

  /**
   * A source's state in one word, the same on Data health and on the source's own page (Memory ▸ a source):
   * <ul>
   *   <li>ok "Up to date", stale "Behind";</li>
   *   <li>off "Off": its feeding is switched off; what is in memory stays, nothing is behind (jagajaga/suslik #29);</li>
   *   <li>waiting "Not in memory yet": feeding is on and nothing has gone in yet (the page says why);</li>
   *   <li>manual "Imported once · not updated automatically" (the Mac's words too): nothing imports it on a schedule, so it is never behind (notes, the assistant's chat,
   *   Timeline exports you send, memory from no source);</li>
   *   <li>outside "Read directly": not kept in memory, Suslik reads it when asked.</li>
   * </ul>
   */
  public static String status (String status) {
    switch (status == null ? "" : status) {
      case "ok": return "Up to date";
      case "stale": return "Behind";
      case "off": return "Off";
      case "waiting": return "Not in memory yet";
      case "manual": return "Imported once · not updated automatically";
      case "on_save": return "Added as you chat · always up to date";
      case "outside": return "Read directly";
      default: return status == null ? "" : status;
    }
  }

  /** A catalog source's name: the source's one name, as its own page and every other surface say it. */
  public static String catalogLabel (Graphs.CatalogEntry c) {
    return MemorySources.title(c.id, c.label);
  }

  /** A catalog card's line: in the graph (how much, how far back) or not, and when its backup last wrote. */
  public static String catalogLine (Graphs.CatalogEntry c, String today) {
    List<String> parts = new ArrayList<>();
    if (c.inGraph) {
      parts.add("in memory: " + count(c.episodes, "entry", "entries"));
      String from = date(c.oldest, today), to = date(c.newest, today);
      if (from != null && to != null) parts.add(from + " – " + to);
      else if (to != null) parts.add("newest " + to);
    } else if (c.graphSources.isEmpty()) {
      parts.add("not kept in memory: Suslik reads it directly");
    } else if (!"waiting".equals(c.status)) {
      parts.add("nothing in memory yet");      // "waiting" says it already
    }
    if (c.exportLastWrite != null) parts.add("backed up " + date(c.exportLastWrite, today));
    return join(parts);
  }

  /** "newest 11 Nov · imported 19 Nov · 18,680 episodes". */
  public static String sourceLine (Graphs.Source s, String today) {
    List<String> parts = new ArrayList<>();
    if (s.newest != null) parts.add("newest " + date(s.newest, today));
    if (s.lastWrite != null) parts.add("imported " + date(s.lastWrite, today));
    parts.add(count(s.episodes, "entry", "entries"));
    return join(parts);
  }

  public static String warning (Graphs.Warning w, Graphs.Health h, String today) {
    for (Graphs.Source s : h.sources) {
      if (s.id.equals(w.source) && "stale".equals(s.status) && s.newest != null) {
        long days = Math.round(s.dataAgeDays);
        // "Telegram chats: 8 days behind (newest 18 Nov, last import 26 Nov)", as the server words it (jagajaga/suslik #29)
        // the graph's freshness: new data not in memory yet ("memory is N days behind"), not the backup's
        return sourceLabel(s) + ": memory is " + count(days, "day", "days") + " behind (newest " + date(s.newest, today)
          + (s.lastWrite != null ? ", last import " + date(s.lastWrite, today) : "") + ")";
      }
    }
    return w.text;
  }

  /** Row titles of the counts (totals, dates, registry, network); null for keys not shown. */
  public static String countLabel (String group, String key) {
    switch (group + "." + key) {
      case "totals.episodes": return "Entries";
      case "totals.facts": return "Facts";
      case "totals.entities": return "People, places and things";
      case "totals.linkedEntities": return "Linked to a person";
      case "totals.entitiesWithoutFacts": return "Known by name only";
      case "totals.namespaces": return "Groups in memory";
      case "dates.future": return "Dated in the future";
      case "dates.before1990": return "Dated before 1990";
      case "dates.invalidBeforeValid": return "End before start";
      case "dates.undated": return "Undated";
      case "registry.active": return "People in the registry";
      case "registry.merged": return "Merged";
      case "registry.pendingQuestions": return "Open “same person?” questions";
      case "network.people": return "People in the network";
      case "network.ties": return "Ties";
      case "network.circles": return "Circles";
      default: return null;
    }
  }

  public static String countsHeader (String group) {
    switch (group) {
      case "totals": return "What's in memory";
      case "dates": return "Fact dates";
      case "registry": return "People";
      case "network": return "Who knows whom";
      default: return "Other";
    }
  }

  // ---------------------------------------------------------------- issues

  public static String issueKind (String kind) {
    switch (kind) {
      case "stale_source": return "Sources behind";
      case "junk_person": return "Junk “people”";
      case "duplicate": return "Likely duplicates";
      case "unnamed_group": return "Groups without a name";
      case "stray_namespace": return "Memory from no source";
      case "bad_date": return "Wrong dates";
      // a kind this app does not know yet: never its raw name
      default: return "Other problems";
    }
  }

  public static String severity (String severity) {
    switch (severity) {
      case "high": return "high";
      case "medium": return "medium";
      default: return "low";
    }
  }

  /** The issue's title, composed from its subject. */
  public static String issueTitle (Graphs.Issue i, String today) {
    if ("stale_source".equals(i.kind) && i.subject("newest") != null) {
      String label = sourceLabel(i.subject("id"), i.subject("label"));
      return label + ": nothing newer than " + date(i.subject("newest"), today);
    }
    return i.title;
  }

  /** The issue's second line: a stale source's dates composed (both languages); otherwise the server's (English) detail. */
  public static String issueDetail (Graphs.Issue i, String today) {
    if ("stale_source".equals(i.kind) && i.subject("lastWrite") != null && i.subject("newest") != null) {
      return "last import " + date(i.subject("lastWrite"), today) + ", newest data " + date(i.subject("newest"), today);
    }
    return i.detail;
  }

  /** An action's button; "Open «A»" when a pair has two opens. */
  public static String action (Graphs.Issue i, Graphs.Action a) {
    switch (a.kind) {
      case "open": {
        String who = null;
        if ("pair".equals(i.subjectType)) {
          if (a.link != null && a.link.equals(i.pair("a", "link"))) who = i.pair("a", "name");
          else if (a.link != null && a.link.equals(i.pair("b", "link"))) who = i.pair("b", "name");
        }
        return "Open" + (who != null ? " «" + who + "»" : "");
      }
      case "rename": return "Rename";
      case "merge": return "Same person";
      case "different": return "Different people";
      case "ask": return "Ask Suslik";
      case "not_person": case "hide": return "Not a person";
      case "name": return "Name it";
      default: return a.label;
    }
  }

  /** A fix taken but not confirmed by the server yet, in its problem's row ("Not a person · waiting to sync"). */
  public static String fixLabel (String kind) {
    switch (kind) {
      case "not_person": return "Not a person";
      case "rename": return "Renamed";
      case "merge": return "Same person";
      case "different": return "Different people";
      default: return "Fixed";
    }
  }

  /**
   * The fixes an issue's sheet offers: only those this app can carry out now. One the server marks unavailable is never
   * a button, greyed or not (the dead "Name it" beside "Naming a group is not in the apps yet", 5 Dec 2026): its reason
   * is a plain line instead ({@link #notOffered}).
   */
  public static java.util.List<Graphs.Action> offered (Graphs.Issue issue) {
    java.util.List<Graphs.Action> out = new java.util.ArrayList<>();
    for (Graphs.Action a : issue.actions) if (a.available && a.runnable()) out.add(a);
    return out;
  }

  /** The reasons of the fixes the server says cannot be done yet, each a sentence ("Only the web People page can …."). */
  public static java.util.List<String> notOffered (Graphs.Issue issue) {
    java.util.List<String> out = new java.util.ArrayList<>();
    for (Graphs.Action a : issue.actions) {
      if (a.available || a.why == null || a.why.trim().isEmpty()) continue;
      String w = a.why.trim();
      w = Character.toUpperCase(w.charAt(0)) + w.substring(1);
      char end = w.charAt(w.length() - 1);
      if (end != '.' && end != '!' && end != '?') w += ".";
      if (!out.contains(w)) out.add(w);
    }
    return out;
  }

  /** The confirmation before a merge / different. */
  public static String confirm (Graphs.Issue i, Graphs.Action a) {
    String x = i.pair("a", "name"), y = i.pair("b", "name");
    if (x == null) x = "?";
    if (y == null) y = "?";
    if ("merge".equals(a.kind)) return "Are «" + x + "» and «" + y + "» the same person?";
    return "Are «" + x + "» and «" + y + "» different people?";
  }

  static String join (List<String> parts) {
    List<String> keep = new ArrayList<>();
    for (String p : parts) if (p != null && !p.isEmpty()) keep.add(p);
    return String.join(" · ", keep);
  }
}
