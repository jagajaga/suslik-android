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

  public enum Reason { PAUSED, MISSING_KEY, STALE_SOURCE }

  /** One thing that needs him: why, and which source (null for the import itself). */
  public static final class Attention {
    public final Reason reason;
    public final String id, label;
    /** STALE_SOURCE: how many days its backup is behind; -1 when not known. */
    public final long days;

    Attention (Reason reason, String id, String label) {
      this(reason, id, label, -1);
    }

    Attention (Reason reason, String id, String label, long days) {
      this.reason = reason;
      this.id = id;
      this.label = label;
      this.days = days;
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

  /** What needs him, in the page's order: the import, then keys, then stale sources. Empty: no badge. */
  public static List<Attention> attention (MemoryImport m, Connect.Overview o, Graphs.Health h, boolean ru) {
    List<Attention> out = new ArrayList<>();
    if (m != null && m.state == MemoryImport.State.PAUSED) out.add(new Attention(Reason.PAUSED, null, null));
    if (o != null) {
      for (Connect.Connection c : o.connections) {
        if (isOn(c) && !c.needs.isEmpty()) out.add(new Attention(Reason.MISSING_KEY, c.id, MemoryImportText.sourceLabel(c.id, ru)));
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
        out.add(new Attention(Reason.STALE_SOURCE, c.id, GraphText.catalogLabel(c, ru), days));
      }
      for (Graphs.Source s : h.sources) {
        if ("stale".equals(s.status) && !covered.contains(s.id) && isTurnedOn(s.id, o)) {
          out.add(new Attention(Reason.STALE_SOURCE, s.id, GraphText.sourceLabel(s, ru), Math.round(s.dataAgeDays)));
        }
      }
    }
    return out;
  }

  /** The drawer's badge. */
  public static boolean needsAttention (MemoryImport m, Connect.Overview o, Graphs.Health h) {
    return !attention(m, o, h, false).isEmpty();
  }

  /**
   * "Needs your attention: the import is paused · WhatsApp needs a key · Telegram backup is 8 days behind". A stale
   * source is its backup (the chat mirror's freshness), never the import into memory: two things, two names.
   */
  public static String attentionText (List<Attention> list, boolean ru) {
    StringBuilder b = new StringBuilder(ru ? "Требует внимания: " : "Needs your attention: ");
    for (int i = 0; i < list.size(); i++) {
      Attention a = list.get(i);
      if (i > 0) b.append(" · ");
      switch (a.reason) {
        case PAUSED: b.append(ru ? "импорт на паузе" : "the import is paused"); break;
        case MISSING_KEY: b.append(ru ? a.label + ": нужен ключ" : a.label + " needs a key"); break;
        case STALE_SOURCE:
          if (ru) b.append("резервная копия ").append(a.label).append(a.days > 0 ? " отстаёт на " + GraphText.count(a.days, "", "", "день", "дня", "дней", true) : " отстаёт");
          else b.append(a.label).append(" backup is ").append(a.days > 0 ? GraphText.count(a.days, "day", "days", "", "", "", false) + " behind" : "behind");
          break;
      }
    }
    return b.toString();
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
    if (m == null || !m.isShown() || c.memory == null || !c.memory.on) return null;
    for (MemoryImport.Source s : m.sources) if (s.id.equals("cx-" + c.id)) return s;
    return null;
  }

  /**
   * What a connector's row says at its end. On: "412 of 1,240 days imported" (the import's count, else what is in
   * memory of what was fetched), "All 1,240 days imported". Off: "1,240 days ready" before the first import,
   * "Paused · 412 days in memory" after it; "Memory off" when there is nothing yet. The switch is the action: on
   * pauses it, off imports (or resumes).
   */
  public static String connectorValue (Connect.Connector c, MemoryImport.Source progress, boolean ru) {
    Connect.MemoryState m = c.memory;
    if (m == null) return "";
    long done = Math.max(0, m.episodes), total = Math.max(m.ready, done);
    if (progress != null) {
      done = progress.done;
      total = progress.total;
    }
    if (m.on) {
      if (total <= 0) return ru ? "Включено: новые дни идут в память" : "On: new days go into memory";
      if (done >= total) return ru ? "Импортированы все дни: " + GraphText.num(total, true) : "All " + GraphText.num(total, false) + " days imported";
      return ru ? "Дней импортировано: " + GraphText.num(done, true) + " из " + GraphText.num(total, true)
        : GraphText.num(done, false) + " of " + GraphText.num(total, false) + " days imported";
    }
    if (m.episodes > 0) return ru ? "Пауза · в памяти дней: " + GraphText.num(m.episodes, true) : "Paused · " + GraphText.num(m.episodes, false) + " days in memory";
    if (m.ready > 0) return ru ? "Готово к импорту дней: " + GraphText.num(m.ready, true) : GraphText.num(m.ready, false) + " days ready";
    return ru ? "Память выключена" : "Memory off";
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
    if (!attention(m, o, h, false).isEmpty()) out.add(Section.ATTENTION);
    if (m != null && m.isShown()) out.add(Section.IMPORT);
    if (!historyRows(o).isEmpty() || !connectorRows(o).isEmpty() || !progressRows(m, o).isEmpty()) out.add(Section.SOURCES);
    if (connections || o != null) out.add(Section.CONNECTIONS);
    if (hasSpending(m)) out.add(Section.SPENDING);
    if (h != null) out.add(Section.HEALTH);
    return out;
  }

  public static String title (boolean ru) {
    return ru ? "Память" : "Memory";
  }

  /** The import waits for its first source (none on yet). */
  public static String waiting (boolean ru) {
    return ru ? "Пока нечего импортировать: включите источник ниже." : "Nothing to import yet: turn on a source below.";
  }

  /** Under the sources: what an opt-in means, and where the sign-ins are. */
  public static String sourcesNote (boolean optIns, boolean ru) {
    String where = connectionsNote(ru);
    if (!optIns) return where;
    return (ru ? "Из источника ничего не попадает в память, пока вы его не включите; лимит учитывает источник, только когда он включён. "
      : "Nothing from a source goes into your memory until you turn it on, and your cap counts a source only once it is on. ") + where;
  }

  public static String healthHeader (boolean ru) {
    return ru ? "Состояние данных" : "Data health";
  }

  public static String connectionsNote (boolean ru) {
    return ru ? "Входы в аккаунты и ключи источников — в Настройках ▸ Подключения."
      : "Sign-ins and the sources' keys are in Settings ▸ Connections.";
  }
}
