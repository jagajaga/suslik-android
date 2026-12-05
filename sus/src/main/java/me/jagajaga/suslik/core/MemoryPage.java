/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The side menu's Memory page and its badge, from three answers: the memory import (GET /api/v1/memory-import,
 * {@link MemoryImport}), the import sources' opt-ins (GET /api/v1/connect, {@link Connect.Overview}: each connection's
 * history and the keys it still needs) and data health (GET /api/v1/graphs/health, {@link Graphs.Health}). Any of them
 * may be missing (null: an older server, another account, not loaded yet); the page shows what it has.
 *
 * The badge and the page's first line come from {@link #attention}: a paused import, a source that is on but misses a
 * key, a source data health calls stale. No Android here: the app draws, this decides.
 */
// feature: memory.page
public final class MemoryPage {
  private MemoryPage () { }

  /** The history sources, opt-in one by one (Import my history): nothing is imported until he turns one on. */
  public static final List<String> HISTORY = Collections.unmodifiableList(Arrays.asList("telegram", "whatsapp"));

  /** The page's sections, in order. */
  public enum Section {
    /** What needs him now (the badge's reasons). */
    ATTENTION,
    /** The import's status row: progress, backlog, pauses. */
    IMPORT,
    /** Each source: the history opt-ins, then the other sources' progress. */
    SOURCES,
    /** The way to Settings ▸ Connections (the sign-ins and keys), at the end of the sources' card. */
    CONNECTIONS,
    /** What it is paid with, the cap, what is spent. */
    SPENDING,
    /** Freshness per source, the graph's data problems and counts. */
    HEALTH
  }

  public enum Reason { PAUSED, STALLED, MISSING_KEY, STALE_SOURCE, FAILED_SOURCE }

  /** One thing that needs him: why, and which source (null for the import itself). */
  public static final class Attention {
    public final Reason reason;
    public final String id, label;
    /** STALE_SOURCE: how many days behind; -1 when not known. */
    public final long days;
    /** STALE_SOURCE: the backup itself is old (else its new data is not in memory yet). */
    public final boolean backup;

    Attention (Reason reason, String id, String label) {
      this(reason, id, label, -1, false);
    }

    Attention (Reason reason, String id, String label, long days, boolean backup) {
      this.reason = reason;
      this.id = id;
      this.label = label;
      this.days = days;
      this.backup = backup;
    }

    @Override
    public String toString () {
      return reason.name().toLowerCase(java.util.Locale.ROOT) + (id != null ? ":" + id : "");
    }
  }

  /** A connection he turned on: its server module, or its history import. */
  public static boolean isOn (Connect.Connection c) {
    return c.moduleOn || (c.history != null && c.history.isOn());
  }

  /** The connection behind a data health source (its catalog id or graph source id); null when none is known. */
  static String connectionOf (String healthId) {
    switch (healthId == null ? "" : healthId) {
      case "telegram": case "groups": return "telegram";
      case "whatsapp": case "wagroups": return "whatsapp";
      case "gmail": case "email": case "calendar": case "contacts": return "google";
      case "meetings": return "meetings";
      default: return null;
    }
  }

  /**
   * The connector behind a data health or memory source: cx-oura (its catalog and memory source id) and cx_oura (its
   * graph namespace) are Oura's; null for any other source. Read from the id the server sends, never from a list.
   */
  public static String connectorOf (String sourceId) {
    if (sourceId == null || sourceId.length() <= 3 || !(sourceId.startsWith("cx-") || sourceId.startsWith("cx_"))) return null;
    // a graph namespace spells the connector's id with underscores (cx_my_weather): the connector is my-weather
    return sourceId.startsWith("cx_") ? sourceId.substring(3).replace('_', '-') : sourceId.substring(3);
  }

  /**
   * Whether he turned on what feeds a data health source: its history import (Telegram, WhatsApp), else its
   * connection. A source whose import is off is never behind for him: its backup is not his to keep fresh (the
   * server says "off" too, jagajaga/suslik #29). Unknown (no Connections, no such connection): the server's word.
   */
  public static boolean isTurnedOn (String healthId, Connect.Overview o) {
    // A connector's source (catalog id cx-<id>, graph source cx_<id>): its memory opt-in, as Connections says it.
    String cx = connectorOf(healthId);
    if (cx != null) {
      Connect.Connector c = o == null || o.more == null ? null : o.more.get(cx);
      return c == null || c.memory == null || c.memory.on;
    }
    String id = connectionOf(healthId);
    Connect.Connection c = o == null || id == null ? null : o.get(id);
    if (c == null) return true;
    return c.history != null ? c.history.isOn() : isOn(c);
  }

  /** A backup written longer ago than this is itself behind (the chat mirror runs daily; a day's slack). */
  static final long BACKUP_LATE_DAYS = 2;

  /**
   * What needs him, in the page's order: the import, then keys, then the sources whose state is behind or failed
   * ([MemorySources.State#needsAttention], the same state every screen shows). Empty: no badge.
   */
  public static List<Attention> attention (MemoryImport m, Connect.Overview o, Graphs.Health h, MemorySources.All sources) {
    if (sources == null) return attention(m, o, h);
    List<Attention> out = new ArrayList<>();
    if (m != null && m.state == MemoryImport.State.PAUSED) out.add(new Attention(Reason.PAUSED, null, null));
    if (m != null && m.state == MemoryImport.State.STALLED) out.add(new Attention(Reason.STALLED, null, null));
    if (o != null) {
      for (Connect.Connection c : o.connections) {
        if (isOn(c) && !c.needs.isEmpty()) out.add(new Attention(Reason.MISSING_KEY, c.id, MemoryImportText.sourceLabel(c.id)));
      }
    }
    for (MemorySources.Source s : sources.sources) {
      if (!s.state.needsAttention()) continue;
      out.add(new Attention("failed".equals(s.state.feed) ? Reason.FAILED_SOURCE : Reason.STALE_SOURCE, s.id, MemorySources.title(s)));
    }
    return out;
  }

  public static boolean needsAttention (MemoryImport m, Connect.Overview o, Graphs.Health h, MemorySources.All sources) {
    return !attention(m, o, h, sources).isEmpty();
  }

  /**
   * The same from Data health alone, for a server without the sources list (before `state`): its catalog's word and
   * the backup's age. The fallback only: with the list, [attention] above reads each source's state.
   */
  public static List<Attention> attention (MemoryImport m, Connect.Overview o, Graphs.Health h) {
    List<Attention> out = new ArrayList<>();
    if (m != null && m.state == MemoryImport.State.PAUSED) out.add(new Attention(Reason.PAUSED, null, null));
    if (m != null && m.state == MemoryImport.State.STALLED) out.add(new Attention(Reason.STALLED, null, null));
    if (o != null) {
      for (Connect.Connection c : o.connections) {
        if (isOn(c) && !c.needs.isEmpty()) out.add(new Attention(Reason.MISSING_KEY, c.id, MemoryImportText.sourceLabel(c.id)));
      }
    }
    if (h != null) {
      // The catalog names the sources as he knows them (Telegram); a graph source outside it counts on its own.
      Set<String> covered = new HashSet<>();
      for (Graphs.CatalogEntry c : h.catalog) {
        covered.addAll(c.graphSources);
        if (!"stale".equals(c.status) || !isTurnedOn(c.id, o)) continue;
        long days = -1;
        for (Graphs.Source s : h.sources) if (c.graphSources.contains(s.id) && "stale".equals(s.status)) days = Math.max(days, Math.round(s.dataAgeDays));
        // Stale in the graph is memory behind; the backup's own date says whether the backup is the one behind.
        long backupDays = c.exportLastWrite != null && h.generatedAt != null ? Graphs.days(c.exportLastWrite, h.generatedAt) : -1;
        boolean backupLate = backupDays > BACKUP_LATE_DAYS;
        out.add(new Attention(Reason.STALE_SOURCE, c.id, GraphText.catalogLabel(c), backupLate ? backupDays : days, backupLate));
      }
      for (Graphs.Source s : h.sources) {
        if ("stale".equals(s.status) && !covered.contains(s.id) && isTurnedOn(s.id, o)) {
          out.add(new Attention(Reason.STALE_SOURCE, s.id, GraphText.sourceLabel(s), Math.round(s.dataAgeDays), false));
        }
      }
    }
    return out;
  }

  /** The drawer's badge. */
  public static boolean needsAttention (MemoryImport m, Connect.Overview o, Graphs.Health h) {
    return !attention(m, o, h).isEmpty();
  }

  /**
   * "Needs your attention: the import is paused · 3 sources behind · WhatsApp needs a key": while the import is paused
   * or stalled it comes first and the sources it leaves behind are counted (one is named); otherwise up to two behind
   * are named ("Telegram memory is 8 days behind") and three or more counted; failed runs and missing keys are always
   * named (each needs him). A stale
   * source's new data is not in memory yet ("memory is N days behind"); only when its backup (the chat mirror) is old
   * itself is it "backup is N days behind": two things, two names.
   */
  public static String attentionText (List<Attention> list) {
    boolean paused = false, stalled = false;
    List<Attention> behind = new ArrayList<>(), named = new ArrayList<>();
    for (Attention a : list) {
      switch (a.reason) {
        case PAUSED: paused = true; break;
        case STALLED: stalled = true; break;
        case STALE_SOURCE: behind.add(a); break;
        // a failed run and a missing key each need his own action: always named
        default: named.add(a);
      }
    }
    List<String> parts = new ArrayList<>();
    if (paused || stalled) {
      // the import first; the sources it leaves behind counted, not listed (they are behind because of it)
      String head = paused ? "the import is paused" : "the import is stalled";
      parts.add(behind.isEmpty() ? head : behind.size() == 1 ? head + " · " + behindText(behind.get(0)) : head + " · " + behind.size() + "\u00a0sources behind");
    } else if (behind.size() >= 3) {
      parts.add(behind.size() + "\u00a0sources behind");
    } else {
      for (Attention a : behind) parts.add(behindText(a));
    }
    for (Attention a : named) parts.add(a.reason == Reason.MISSING_KEY ? a.label + " needs a key" : a.label + "'s last run failed");
    return "Needs your attention: " + String.join(" · ", parts);
  }

  /** "Telegram memory is 8 days behind", "Telegram backup is 5 days behind", "Gmail memory is behind". */
  private static String behindText (Attention a) {
    return a.label + (a.backup ? " backup is " : " memory is ") + (a.days > 0 ? GraphText.count(a.days, "day", "days") + " behind" : "behind");
  }


  /** The history sources the server offers (each an opt-in row), in order. */
  public static List<String> historyRows (Connect.Overview o) {
    List<String> out = new ArrayList<>();
    if (o == null) return out;
    for (String id : HISTORY) {
      Connect.Connection c = o.get(id);
      if (c != null && c.history != null) out.add(id);
    }
    return out;
  }

  /**
   * The connectors among the sources (catalog or his own), in the server's order: connected, turned on and with a
   * memory opt-in. One row each, with its switch (pause, resume, import), whatever else the import counts.
   */
  public static List<Connect.Connector> connectorRows (Connect.Overview o) {
    List<Connect.Connector> out = new ArrayList<>();
    if (o == null || o.more == null) return out;
    for (Connect.Connector c : o.more.connectors) if (c.memory != null && c.isConnected() && c.on) out.add(c);
    return out;
  }

  /** The import's other sources (Gmail, Maps, Meetings): progress rows. A history source and a connector have their rows instead. */
  public static List<MemoryImport.Source> progressRows (MemoryImport m, Connect.Overview o) {
    List<MemoryImport.Source> out = new ArrayList<>();
    if (m == null || !m.isShown()) return out;
    List<String> optIns = historyRows(o);
    List<Connect.Connector> cx = connectorRows(o);
    outer:
    for (MemoryImport.Source s : m.sources) {
      if (optIns.contains(s.id)) continue;
      for (Connect.Connector c : cx) if (s.id.equals("cx-" + c.id)) continue outer;
      out.add(s);
    }
    return out;
  }

  /** A connector's progress in the import, when it counts it (memory on); null when there is none. */
  public static MemoryImport.Source progressOf (MemoryImport m, Connect.Connector c) {
    if (m == null || !m.isShown() || c.memory == null || !Boolean.TRUE.equals(MemorySources.stateOf(c.memory).on)) return null;
    for (MemoryImport.Source s : m.sources) if (s.id.equals("cx-" + c.id)) return s;
    return null;
  }

  /**
   * What a source's row says (a connector's, a history source's): its state, the same words as its own page and Data
   * health ("Up to date · 412 days in memory", "Not in memory yet"), with the import's history read in so far while it
   * is not all read ("· 412 of 1,240 read in"); off: "Paused · 412 days in memory" or "Off: nothing goes into memory".
   */
  public static String connectorValue (MemorySources.State st, MemoryImport.Source progress) {
    if (Boolean.FALSE.equals(st.on) || "off".equals(st.feed)) {
      return st.count > 0 ? "Paused · " + MemorySources.units(st.count, st.unit) + " in memory" : "Off: nothing goes into memory";
    }
    // its state's word first, as on its own page and Data health; while its history is still being read in, what is in
    // memory out of all of it ("Up to date · 13,579 of 20,000 mail threads in memory"): the count is the state's
    if (progress != null && progress.total > 0 && progress.done < progress.total && st.count > 0 && !"direct".equals(st.feed)) {
      // never "Up to date" while history is left to read in: a server that says current with a backlog is wrong there,
      // and the row says what is true (it is importing)
      String word = "current".equals(st.feed) ? "Importing" : MemorySources.feedWord(st.feed);
      return word + " · " + GraphText.num(st.count) + " of " + MemorySources.units(Math.max(progress.total, st.count), st.unit) + " in memory";
    }
    return MemorySources.stateLine(st);
  }

  /**
   * The row of a source the import counts without an opt-in row (Gmail, Maps, Meetings), led by its state like every
   * other row: "Importing · 400 of 1,000 mail threads", "Up to date · 1,000 mail threads in memory"; a server without
   * the sources list: the import's own words, led by what they mean ("Importing ·", "Done ·").
   */
  public static String progressValue (MemoryImport.Source s, MemorySources.State st) {
    // its state's word first, the same as Data health's row; the import's total beside the state's count
    if (st != null) return connectorValue(st, s);
    String v = MemoryImportText.sourceValue(s);
    return s.total > 0 && s.done < s.total ? "Importing · " + v : v;
  }

  /** [connectorValue] for a server without the sources list: Connections' copy in the state's shape. */
  public static String connectorValue (Connect.Connector c, MemoryImport.Source progress) {
    return c.memory == null ? "" : connectorValue(MemorySources.stateOf(c.memory), progress);
  }

  /** A history source's progress in the import, shown on its opt-in row once it is on; null when there is none. */
  public static MemoryImport.Source progressOf (MemoryImport m, Connect.Connection c) {
    if (m == null || !m.isShown() || c.history == null || !c.history.isOn() || "failed".equals(c.history.state)) return null;
    for (MemoryImport.Source s : m.sources) if (s.id.equals(c.id)) return s;
    return null;
  }

  /** Whether the import has a spending card: what pays, the cap, what is spent. */
  public static boolean hasSpending (MemoryImport m) {
    return m != null && m.isShown() && (m.ai != null || m.cap != null || m.spent != null);
  }

  /** The page's sections for these answers; [connections]: the server has Settings ▸ Connections. */
  public static List<Section> sections (MemoryImport m, Connect.Overview o, Graphs.Health h, boolean connections) {
    List<Section> out = new ArrayList<>();
    if (!attention(m, o, h).isEmpty()) out.add(Section.ATTENTION);
    if (m != null && m.isShown()) out.add(Section.IMPORT);
    if (!historyRows(o).isEmpty() || !connectorRows(o).isEmpty() || !progressRows(m, o).isEmpty()) out.add(Section.SOURCES);
    if (connections || o != null) out.add(Section.CONNECTIONS);
    if (hasSpending(m)) out.add(Section.SPENDING);
    if (h != null) out.add(Section.HEALTH);
    return out;
  }

  public static String title () {
    return "Memory";
  }

  /** The import waits for its first source (none on yet). */
  public static String waiting () {
    return "Nothing to import yet: turn on a source below.";
  }

  /** Under the sources: what an opt-in means, and where the sign-ins are. */
  public static String sourcesNote (boolean optIns) {
    String where = connectionsNote();
    if (!optIns) return where;
    return "Nothing from a source goes into your memory until you turn it on, and your cap counts a source only once it is on. " + where;
  }

  public static String healthHeader () {
    return "Data health";
  }

  public static String connectionsNote () {
    return "Sign-ins and the sources' keys are in Settings ▸ Connections.";
  }
}
