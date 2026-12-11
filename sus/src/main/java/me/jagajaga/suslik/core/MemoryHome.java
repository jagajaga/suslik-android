/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The Memory page in plain words (owner: "this page is so overloaded and impossible to understand"): what its top says,
 * what needs him, the Details screen's numbers and the review screens' words. Three questions first: is memory
 * working ({@link #status}), what does it know ({@link #knows}), does anything need me ({@link #needs}); then one list of
 * sources and one Details row. The individual data problems are never listed on the page: only their count, which opens
 * a review screen of that one kind ({@link #REVIEW_KINDS}).
 *
 * The same words as Mac and iPhone (SuslikKit MemoryHome). No Android here: the app draws, this decides.
 */
// feature: memory.page
public final class MemoryHome {
  private MemoryHome () { }

  /** The kinds of data problem that get a review screen: each needs his answer and the apps can carry it out. */
  public static final List<String> REVIEW_KINDS = Collections.unmodifiableList(Arrays.asList("duplicate", "junk_person", "bad_date"));

  // ---------------------------------------------------------------- is memory working?

  /** The status row's colour: what the tile says at a glance. */
  public enum Tone { OK, WORKING, PAUSED, PROBLEM, OFF }

  /** What a tap on the status row opens: how memory is filled (Details), or the AI limit when that is what pauses it. */
  public enum Opens { DETAILS, CAP }

  public static final class Status {
    public final Tone tone;
    public final String title, detail;
    /** 0..1 while it reads history in; -1 for none. */
    public final float bar;
    public final Opens opens;

    Status (Tone tone, String title, String detail, float bar, Opens opens) {
      this.tone = tone;
      this.title = title;
      this.detail = detail;
      this.bar = bar;
      this.opens = opens;
    }
  }

  /**
   * One line that is true now, from the import's state and the sources' states: reading in (how far, how long), paused
   * until when and why, not reading anything new since a day, up to date (or up to date except a source that is behind).
   */
  public static Status status (MemoryImport m, MemorySources.All sources, long now, When.Style style) {
    List<String> behind = new ArrayList<>();
    if (sources != null) for (MemorySources.Source s : sources.sources) if (!s.isOther() && s.state.needsAttention()) behind.add(MemorySources.title(s));
    if (m == null) {
      if (!behind.isEmpty()) return new Status(Tone.PAUSED, "Up to date, except " + names(behind), "See what needs you below", -1, Opens.DETAILS);
      return new Status(Tone.OFF, "Checking memory…", null, -1, Opens.DETAILS);
    }
    String waiting = m.left > 0 ? GraphText.num(m.left) + " more to read in; nothing is lost." : null;
    switch (m.state) {
      case OFF:
        return new Status(Tone.OFF, "Nothing goes into memory yet", "Turn on a source below", -1, Opens.DETAILS);
      case PAUSED: {
        String until = m.pausedUntil > now ? " until " + moment(m.pausedUntil, now, style) : "";
        String why;
        Opens opens = Opens.DETAILS;
        if (m.pausedReason == MemoryImport.PauseReason.CAP) {
          why = "The AI limit you set is reached.";
          opens = Opens.CAP;
        } else if (m.pausedReason == MemoryImport.PauseReason.MONTHLY_LIMIT) {
          why = "Your monthly AI limit is reached.";
        } else if (m.pausedReason == MemoryImport.PauseReason.SUBSCRIPTION) {
          why = "Your AI plan's weekly limit is used up.";
        } else {
          why = null;
        }
        return new Status(Tone.PAUSED, "Paused" + until, join(why, waiting), -1, opens);
      }
      case STALLED: {
        String since = m.stalledSince > 0 ? " since " + When.day(m.stalledSince, now, style) : " for over a day";
        String next = m.nextRun > now ? "Next try " + atMoment(m.nextRun, now, style) : "Suslik keeps trying";
        return new Status(Tone.PROBLEM, "Not reading anything new" + since, join(next, waiting), -1, Opens.DETAILS);
      }
      case IMPORTING:
        if (m.total > 0 && m.left > 0) {
          if (m.isMoving(now) || m.continuous) {
            String left = m.estimateSeconds != null && m.estimateSeconds > 0 ? capital(MemoryImportText.duration(m.estimateSeconds)) + " left" : null;
            return new Status(Tone.WORKING, "Reading in your history · " + MemoryImportText.percent(m), left == null ? GraphText.num(m.left) + " more to read in" : left + " · " + GraphText.num(m.left) + " more to read in",
              m.fraction(), Opens.DETAILS);
          }
          String next = m.nextRun > now ? "Next run " + atMoment(m.nextRun, now, style) : "Waiting for the next run";
          return new Status(Tone.WORKING, next, GraphText.num(m.left) + " more to read in", -1, Opens.DETAILS);
        }
        if (m.total == 0) return new Status(Tone.WORKING, "Counting what to read in…", null, -1, Opens.DETAILS);
        // fall through: everything counted is in
      case DONE:
      default:
        if (m.state == MemoryImport.State.WAITING) return new Status(Tone.WORKING, "Counting what to read in…", null, -1, Opens.DETAILS);
        String last = m.lastAddedAt() > 0 ? "Last added " + When.ago(m.lastAddedAt(), now) : null;
        if (!behind.isEmpty()) return new Status(Tone.PAUSED, "Up to date, except " + names(behind), "See what needs you below", -1, Opens.DETAILS);
        return new Status(Tone.OK, "Up to date", last, -1, Opens.DETAILS);
    }
  }

  /** "19:00" today, "Wed 9 Dec, 19:00" within the week, "9 Dec, 19:00" later: a pause's end. */
  static String moment (long at, long now, When.Style s) {
    return When.moment(at, now, s);
  }

  /** The same after a verb: "at 19:00" today, "Wed 9 Dec, 19:00" another day (a next run, a next try). */
  static String atMoment (long at, long now, When.Style s) {
    String m = When.moment(at, now, s);
    return m.indexOf(',') < 0 ? "at " + m : m;
  }

  // ---------------------------------------------------------------- what does it know?

  /** Two numbers and where they come from: "2,423 people · 350,218 facts" / "From Telegram, WhatsApp, Gmail and Garmin". */
  public static final class Knows {
    public final String title, from;

    Knows (String title, String from) {
      this.title = title;
      this.from = from;
    }
  }

  /** Null when the server says neither number (an older server, another account). */
  public static Knows knows (Graphs.Health h, MemorySources.All sources, MemoryImport m) {
    List<String> parts = new ArrayList<>();
    Long people = h == null || h.registry == null ? null : h.registry.get("active");
    Long facts = h == null ? null : h.totals.get("facts");
    if (people != null) parts.add(GraphText.count(people, "person", "people"));
    if (facts != null) parts.add(GraphText.count(facts, "fact", "facts"));
    if (parts.isEmpty()) return null;
    List<String> from = new ArrayList<>();
    if (sources != null) {
      for (MemorySources.Source s : sources.sources) if (!s.isOther() && s.state.count > 0) from.add(MemorySources.title(s));
    } else if (m != null) {
      for (MemoryImport.Source s : m.sources) if (s.done > 0) from.add(MemoryImportText.sourceLabel(s));
    }
    return new Knows(String.join(" · ", parts), from.isEmpty() ? null : "From " + names(from));
  }

  /** "Telegram", "Telegram and Gmail", "Telegram, WhatsApp and Gmail", "Telegram, WhatsApp, Gmail and 2 more". */
  static String names (List<String> list) {
    if (list.size() == 1) return list.get(0);
    if (list.size() <= 4) return String.join(", ", list.subList(0, list.size() - 1)) + " and " + list.get(list.size() - 1);
    return String.join(", ", list.subList(0, 3)) + " and " + (list.size() - 3) + " more";
  }

  // ---------------------------------------------------------------- ask memory

  public static String askTitle () {
    return "Ask what Suslik knows…";
  }

  public static String askHint () {
    return "About a person, a place or anything else";
  }

  /** The question the new chat starts with (he reads it and sends it himself). */
  public static String askPrompt (String about) {
    return "What do you know about " + about.trim() + "? Say where each thing comes from.";
  }

  // ---------------------------------------------------------------- does anything need me?

  public static final class Need {
    /** "source" (a source he must fix: [sourceId]) or a review kind ({@link #REVIEW_KINDS}). */
    public final String kind, sourceId, title, detail;
    public final long count;

    Need (String kind, String sourceId, long count, String title, String detail) {
      this.kind = kind;
      this.sourceId = sourceId;
      this.count = count;
      this.title = title;
      this.detail = detail;
    }

    public boolean isReview () {
      return REVIEW_KINDS.contains(kind);
    }
  }

  /**
   * Only what he can act on, broken things first: the sources' rows ({@link #sourceNeeds}), then each review kind with
   * open problems the apps can fix. Empty: nothing needs him.
   */
  public static List<Need> needs (MemoryImport m, Connect.Overview o, Graphs.Health h, MemorySources.All sources, Graphs.Issues issues, Set<String> acted) {
    List<Need> out = sourceNeeds(m, o, h, sources);
    if (issues != null) {
      List<Graphs.IssueGroup> groups = Graphs.group(issues, acted);
      for (String kind : REVIEW_KINDS) for (Graphs.IssueGroup g : groups) {
        if (!g.kind.equals(kind) || g.count <= 0) continue;
        boolean doable = false;
        for (Graphs.Issue i : g.items) if (!primary(i).isEmpty()) { doable = true; break; }
        if (!doable) continue;
        out.add(new Need(g.kind, null, g.count, needTitle(g.kind, g.count), needDetail(g.kind)));
      }
    }
    return out;
  }

  /**
   * The page's red "Needs you" rows: a source that misses a key, failed, or is behind for a reason of its own. The
   * side menu's badge is on exactly when this is not empty ({@link #badge}): one rule, so the badge never points at a
   * page that shows nothing. Not his to act on, so neither a row nor a badge: the import paused (the week's share used
   * up, the cap) or stalled, and the sources behind only because of it (the status line at the top says both); a
   * backup that did part of its work (a phone's backup still uploading) unless its source is itself failed or behind.
   */
  public static List<Need> sourceNeeds (MemoryImport m, Connect.Overview o, Graphs.Health h, MemorySources.All sources) {
    List<Need> out = new ArrayList<>();
    boolean waits = m != null && (m.state == MemoryImport.State.PAUSED || m.state == MemoryImport.State.STALLED);
    for (MemoryPage.Attention a : MemoryPage.attention(m, o, h, sources)) {
      switch (a.reason) {
        case MISSING_KEY:
          out.add(new Need("source", a.id, 1, a.label + " needs a key", "Tap to add it"));
          break;
        case FAILED_SOURCE:
          out.add(new Need("source", a.id, 1, a.label + " couldn't be read last time", "Tap to see why and try again"));
          break;
        case STALE_SOURCE:
          // behind because the import waits (paused, stalled): the status line says it, nothing for him to do here;
          // a backup that is itself old is his to look at all the same
          if (!a.backup && waits) break;
          out.add(new Need("source", a.id, 1, a.label + (a.backup ? "'s backup is " : " is ")
            + (a.days > 0 ? GraphText.count(a.days, "day", "days") + " behind" : "behind"),
            a.backup ? "Its backup is old, so new messages can't come in" : "Its newest messages aren't in memory yet"));
          break;
        default:
          // PAUSED, STALLED: the status line's, never a row
          break;
      }
    }
    return out;
  }

  /** The side menu's badge on Memory: on exactly when the page shows a source row under "Needs you". */
  public static boolean badge (MemoryImport m, Connect.Overview o, Graphs.Health h, MemorySources.All sources) {
    return !sourceNeeds(m, o, h, sources).isEmpty();
  }

  /** The badge read aloud: "Needs you: WhatsApp couldn't be read last time · Gmail needs a key" (the rows' own words). */
  public static String badgeText (List<Need> needs) {
    List<String> parts = new ArrayList<>();
    for (Need n : needs) parts.add(n.title);
    return "Needs you: " + String.join(" · ", parts);
  }

  public static String needsHeader () {
    return "Needs you";
  }

  public static String nothingNeedsYou () {
    return "Nothing needs you";
  }

  static String needTitle (String kind, long n) {
    switch (kind) {
      case "duplicate": return GraphText.num(n) + (n == 1 ? " “same person?” question" : " “same person?” questions");
      case "junk_person": return GraphText.count(n, "contact", "contacts") + " that may not be people";
      case "bad_date": return GraphText.count(n, "fact", "facts") + " with dates that look wrong";
      default: return GraphText.num(n) + " to check";
    }
  }

  static String needDetail (String kind) {
    switch (kind) {
      case "duplicate": return "Suslik isn't sure whether two contacts are one person";
      case "junk_person": return "Bots, channels or services listed as people";
      case "bad_date": return "Fix, remove or keep each one";
      default: return null;
    }
  }

  // ---------------------------------------------------------------- the sources and Details rows

  public static String sourcesHeader () {
    return "Sources";
  }

  public static String detailsTitle () {
    return "Details";
  }

  public static String detailsHint () {
    return "Numbers, AI limit and how memory is filled";
  }

  /** The sources the page lists: every source the server has, once, in its order (housekeeping ones are not sources). */
  public static List<MemorySources.Source> sourceRows (MemorySources.All sources) {
    List<MemorySources.Source> out = new ArrayList<>();
    if (sources == null) return out;
    for (MemorySources.Source s : sources.sources) if (!s.isOther()) out.add(s);
    return out;
  }

  /** A source's line: its one state, with the import's "840 of 937 days" while its history is still read in. */
  public static String sourceLine (MemorySources.Source s, MemoryImport m) {
    MemoryImport.Source progress = null;
    if (m != null && m.isShown()) for (MemoryImport.Source p : m.sources) if (p.id.equals(s.id)) progress = p;
    return MemoryPage.connectorValue(s.state, progress);
  }

  // ---------------------------------------------------------------- Details

  /** One number on Details, said as a phrase ("350,218 facts"), and what it means in one line. */
  public static final class Count {
    public final String key, title, about;

    Count (String key, String title, String about) {
      this.key = key;
      this.title = title;
      this.about = about;
    }
  }

  public static final class Group {
    public final String title;
    public final List<Count> counts;

    Group (String title, List<Count> counts) {
      this.title = title;
      this.counts = counts;
    }
  }

  public static String howTitle () {
    return "How memory is filled";
  }

  public static String aiTitle () {
    return "AI limit";
  }

  /**
   * The numbers worth knowing, each explained in one line; those nobody can act on (groups, links, names without facts,
   * ties, the date counters) are not shown anywhere.
   */
  public static List<Group> details (Graphs.Health h) {
    List<Group> out = new ArrayList<>();
    if (h == null) return out;
    add(out, "What's in memory",
      count(h.totals, "episodes", "conversation, mail or note read", "conversations, mails and notes read", "Each chat day, mail thread or note counts once"),
      count(h.totals, "entities", "name it knows", "names it knows", "People, places, companies and things it has seen named"),
      count(h.totals, "facts", "fact", "facts", "Single things it learned, like where someone works"));
    add(out, "People",
      count(h.registry, "active", "person", "people", "One entry per real person, across all your apps"),
      count(h.registry, "merged", "duplicate joined", "duplicates joined", "Contacts found to be the same person and made one"));
    add(out, "History",
      count(h.history, "ended", "fact that has ended", "facts that have ended",
        "No longer true, like an old address or a cancelled plan. Kept as history, never treated as current"),
      count(h.history, "pastPlans", "plan whose day has passed", "plans whose day has passed",
        "Meetings, trips and deadlines that are over. Suslik will file them as history; nothing for you to do"));
    add(out, "Who knows whom",
      count(h.network, "people", "person in your circles", "people in your circles", "People who show up with you in chats and meetings"),
      count(h.network, "circles", "circle", "circles", "Groups of people who know each other, like family or a team"));
    return out;
  }

  private static Count count (Map<String, Long> values, String key, String one, String other, String about) {
    Long v = values == null ? null : values.get(key);
    return v == null ? null : new Count(key, GraphText.count(v, one, other), about);
  }

  private static void add (List<Group> out, String title, Count... counts) {
    List<Count> list = new ArrayList<>();
    for (Count c : counts) if (c != null) list.add(c);
    if (!list.isEmpty()) out.add(new Group(title, list));
  }

  // ---------------------------------------------------------------- review screens

  public static String reviewTitle (String kind) {
    switch (kind) {
      case "duplicate": return "Same person?";
      case "junk_person": return "Not people?";
      case "bad_date": return "Dates that look wrong";
      default: return "Check";
    }
  }

  public static String reviewIntro (String kind) {
    switch (kind) {
      case "duplicate": return "Suslik isn't sure whether these are one person. Tell it, and it stops asking.";
      case "junk_person": return "These look like bots, channels or services, not people. Mark them, and they leave your people.";
      case "bad_date": return "These facts have dates that can't be right. Fix the date, remove the fact, or keep it as it is.";
      default: return null;
    }
  }

  public static String reviewDone (String kind) {
    return "Nothing left to check here";
  }

  /** The actions shown as buttons on a review card, in order; the rest (open, ask) are behind a tap on the card. */
  public static List<Graphs.Action> primary (Graphs.Issue i) {
    List<String> kinds;
    switch (i.kind) {
      case "bad_date": kinds = Arrays.asList("fix_date", "remove", "fine"); break;
      case "duplicate": kinds = Arrays.asList("merge", "different"); break;
      case "junk_person": kinds = Arrays.asList("not_person", "rename"); break;
      default: kinds = Collections.emptyList();
    }
    List<Graphs.Action> out = new ArrayList<>();
    for (String k : kinds) for (Graphs.Action a : i.actions) if (a.kind.equals(k) && a.runnable()) { out.add(a); break; }
    return out;
  }

  /** The actions behind a tap on the card: what the buttons do not show (open, ask). */
  public static List<Graphs.Action> more (Graphs.Issue i) {
    List<Graphs.Action> shown = primary(i), out = new ArrayList<>();
    for (Graphs.Action a : GraphText.offered(i)) if (!shown.contains(a)) out.add(a);
    return out;
  }

  /** The card's title: the fact as stored, in quotes; the server's title for the others. */
  public static String cardTitle (Graphs.Issue i) {
    if ("bad_date".equals(i.kind)) {
      String fact = i.subject("fact");
      return "«" + (fact != null ? fact : i.title) + "»";
    }
    return i.title;
  }

  /**
   * The card's lines: why, in plain words, and where it comes from. A date: "This date looks wrong: it ends (1 Mar)
   * before it starts (1 Dec)." / "This date looks wrong: it is dated 15 Mar 2029, more than a year from now."
   */
  public static String cardDetail (Graphs.Issue i, String today, When.Style s) {
    if (!"bad_date".equals(i.kind)) return i.detail;
    String valid = i.subject("validAt"), invalid = i.subject("invalidAt");
    String problem = i.subject("problem");
    if (problem == null) problem = invalid != null && valid != null && invalid.compareTo(valid) < 0 ? "ends_before_start" : "far_future";
    String why = "ends_before_start".equals(problem) && valid != null && invalid != null
      ? "This date looks wrong: it ends (" + When.day(invalid, today, s) + ") before it starts (" + When.day(valid, today, s) + ")."
      : valid != null ? "This date looks wrong: it is dated " + When.day(valid, today, s) + ", more than a year from now."
      : "This date looks wrong.";
    String where = i.detail != null && i.detail.contains("; in ") ? i.detail.substring(i.detail.indexOf("; in ") + 5) : null;
    return where == null || where.isEmpty() ? why : why + "\nFrom " + where;
  }

  /** The date picker's title and the line under it: what Fix date changes. */
  public static String fixDateTitle () {
    return "When did this happen?";
  }

  public static String fixDateHint (Graphs.Issue i) {
    return i.subject("invalidAt") != null ? "This sets the day it happened; the end date before it is cleared." : "This sets the day it happened.";
  }

  public static String removeConfirm () {
    return "Remove this fact from memory? Suslik will stop using it.";
  }

  private static String capital (String s) {
    return s == null || s.isEmpty() ? s : s.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + s.substring(1);
  }

  private static String join (String a, String b) {
    if (a == null || a.isEmpty()) return b;
    if (b == null || b.isEmpty()) return a;
    return a + " " + b;
  }
}
