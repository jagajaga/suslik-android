/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.graphs

import android.view.View
import me.jagajaga.suslik.core.GraphText
import me.jagajaga.suslik.core.Graphs
import me.jagajaga.suslik.core.MemorySources
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.settings.addNote
import me.jagajaga.suslik.ui.SusLinks
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.util.text.TextColorSets
import org.thunderdog.challegram.util.text.TextWrapper

/** Telegram X's option ids for a sheet of up to six links or fixes (Graphs' sheets and Data health's). */
internal val OPTION_IDS = intArrayOf(R.id.btn_suslikOption0, R.id.btn_suslikOption1, R.id.btn_suslikOption2,
  R.id.btn_suslikOption3, R.id.btn_suslikOption4, R.id.btn_suslikOption5)

/** The Data health sources that come through Google (the server's catalog and graph source ids). */
private val GOOGLE_SOURCES = setOf("gmail", "email", "calendar", "contacts")

/** A sheet: [info] and its options, each running its action; with none, a Close. */
internal fun ViewController<*>.optionsSheet(info: String, ids: List<Int>, titles: List<String>, icons: List<Int>, actions: List<() -> Unit>, ru: Boolean) {
  if (ids.isEmpty()) {
    showOptions(info, intArrayOf(R.id.btn_cancel), arrayOf(if (ru) "Закрыть" else "Close"), null, intArrayOf(R.drawable.baseline_cancel_24))
    return
  }
  showOptions(info, ids.toIntArray(), titles.toTypedArray(), null, icons.toIntArray()) { _, id ->
    actions.getOrNull(ids.indexOf(id))?.invoke()
    true
  }
}

/**
 * A new chat with the assistant, [prompt] in its message field as a draft he reads, edits and sends himself (a data
 * problem's "Ask Suslik", Connections' "Ask Suslik to connect another service"): one way, from every page.
 */
internal fun ViewController<*>.askInNewChat(prompt: String) {
  val host = this
  val tdlib = tdlib()
  tdlib.client().send(SusFunctions.CreateChat("")) { r ->
    if (r !is TdApi.Chat) {
      UI.post { UI.showToast((r as? TdApi.Error)?.message ?: "?", android.widget.Toast.LENGTH_LONG) }
      return@send
    }
    val draft = TdApi.DraftMessage(null, (System.currentTimeMillis() / 1000).toInt(), TdApi.DraftMessageContentText(TdApi.FormattedText(prompt, arrayOf()), null), 0, null)
    tdlib.client().send(TdApi.SetChatDraftMessage(r.id, null, draft)) {
      UI.post { if (!host.isDestroyed) tdlib.ui().openChat(host, r.id, null) }
    }
  }
}

/** A suslik:// link from a sheet, as everywhere. */
internal fun ViewController<*>.openSusLink(link: String) {
  val a = context() as? MainActivity ?: return
  SusLink.parse(link)?.let { SusLinks.route(a, it) }
}

/**
 * Data health (GET /api/v1/graphs/health and /issues; spec the design notes §5 Health), on the Memory page since
 * it left Graphs (owner, 2026-11-26: "Memory etc must be a separate point on the left"): each source's freshness (the
 * catalog of every source the bot has, in the graph or not), the server's warnings, the graph's data problems with their
 * fixes (rename, same / different person, ask Suslik; what the apps cannot do yet says why) and its counts.
 *
 * Not a page: its host (memory/SusMemoryController) puts [rows] in its list and hands it its rows' binding and taps
 * ([bind], [onClick]); [changed] asks the host to rebuild. Its rows are the page's rows (SettingView with the square
 * icon tile, scripts/check-native.sh), not chat rows with round avatars.
 */
// feature: memory.page
// feature: graphs.debug
// feature: memory.sources
class SusDataHealth(private val host: ViewController<*>, private val changed: () -> Unit, private val sync: me.jagajaga.suslik.cache.SusSync? = null) {
  private val ru: Boolean get() = java.util.Locale.getDefault().language == "ru"
  private val today: String get() = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())

  /** Answers by path; failures as (HTTP status, message). */
  private val answers = HashMap<String, Any>()
  private val failures = HashMap<String, Pair<Int, String>>()
  private val loading = HashSet<String>()
  /** Paths the server answered since this page opened (a kept answer is drawn, and asked again all the same). */
  private val fetched = HashSet<String>()
  /** Problems fixed here in the last 5 minutes (the gateway caches issues that long): id → when. */
  private val acted = HashMap<String, Long>()
  /** Fixes taken here the server has not confirmed (offline, unreachable): kept on disk, sent again (IssueFixes). */
  private val fixes = me.jagajaga.suslik.core.IssueFixes(host.context().filesDir)
  private val sending = HashSet<String>()
  /** Fixes whose last attempt found no network or no server: "waiting to sync" on the page. */
  private val waiting = HashSet<String>()
  private var retryPosted = false

  /** The last health answer (null until it comes, or when the server has none). */
  val health: Graphs.Health? get() = answers[Graphs.HEALTH_PATH] as? Graphs.Health

  /** The server has no data health for this account (403: another account; 404 / 501: an older or unset server). */
  val isOff: Boolean get() = failures[Graphs.HEALTH_PATH]?.first.let { it == 403 || it == 404 || it == 501 }

  /**
   * Each source's setup (GET /api/v1/memory/sources): a row opens its page ([me.jagajaga.suslik.memory.SusSourceController])
   * and shows its status (a source whose feeding he paused says "off"). Null until it comes, and on a server without it
   * (501), where a row opens the read-only sheet as before.
   */
  // feature: memory.sources
  val sources: MemorySources.All? get() = answers[MemorySources.PATH] as? MemorySources.All
  /** When [sources] was answered (ms; a kept answer's own time), and whether the last ask could not reach the server. */
  private var sourcesSavedAt = 0L
  private var sourcesOffline = false

  init {
    // the kept answer at once: the rows' statuses and the pages open without waiting (offline too)
    me.jagajaga.suslik.memory.SusSourcesStore.kept(host.context())?.let {
      answers[MemorySources.PATH] = it.all
      sourcesSavedAt = it.savedAt
    }
  }

  /** A source as the page draws it: with the changes still waiting to be sent. */
  private fun sourceShown(id: String): MemorySources.Source? {
    val s = sources?.get(id) ?: return null
    return me.jagajaga.suslik.memory.SusSourcesStore.queue(host.context()).apply(MemorySources.parseSource(s.json))
  }

  fun load(force: Boolean = false) {
    load(Graphs.HEALTH_PATH, force)
    load(Graphs.ISSUES_PATH, force)
    load(MemorySources.PATH, force)
    flush()
  }

  private fun load(path: String, force: Boolean) {
    if (loading.contains(path) || (!force && (fetched.contains(path) || failures.containsKey(path)))) return
    loading.add(path)
    me.jagajaga.suslik.cache.SusGet.send(host, sync, path) { r -> // feature: cache.offline
      val parsed: Any? = (r as? TdApi.Text)?.let { t ->
        runCatching { when (path) { Graphs.ISSUES_PATH -> Graphs.parseIssues(t.text); MemorySources.PATH -> MemorySources.parseAll(t.text); else -> Graphs.parseHealth(t.text) } }.getOrNull()
      }
      UI.post {
        loading.remove(path)
        if (host.isDestroyed) return@post
        when {
          parsed != null -> {
            answers[path] = parsed
            fetched.add(path)
            if (path == MemorySources.PATH) {
              (r as? TdApi.Text)?.let { me.jagajaga.suslik.memory.SusSourcesStore.keepList(host.context(), it.text) }
              sourcesSavedAt = System.currentTimeMillis()
              sourcesOffline = false
              // the server is reachable: what waits from an offline change goes now, then the list is asked again
              if (!me.jagajaga.suslik.memory.SusSourcesStore.queue(host.context()).isEmpty) {
                me.jagajaga.suslik.memory.SusSourcesStore.flush(host.context(), host.tdlib(), {}, { msg -> UI.showToast(msg, android.widget.Toast.LENGTH_LONG) }) { reached ->
                  if (reached && !host.isDestroyed) load(MemorySources.PATH, true)
                }
              }
            }
            failures.remove(path)
            // The gateway answers from its cache and recomputes: ask again for the fresh one.
            if ((parsed as? Graphs.Health)?.stale == true || (parsed as? Graphs.Issues)?.stale == true) UI.post({ if (!host.isDestroyed) load(path, true) }, 8000)
          }
          // a refresh that failed keeps what is on screen
          answers.containsKey(path) -> if (path == MemorySources.PATH && r is TdApi.Error && me.jagajaga.suslik.core.MemorySourcesQueue.unreachable(r.code)) sourcesOffline = true
          r is TdApi.Error -> failures[path] = r.code to r.message
          else -> failures[path] = 0 to GraphText.error(0, null, ru)
        }
        changed()
      }
    }
  }

  /** Problems not to list: fixed here lately (a fix still waiting for the server stays listed, saying so). */
  private fun actedNow(): Set<String> {
    val now = System.currentTimeMillis()
    acted.entries.removeAll { now - it.value > 5 * 60_000 }
    return acted.keys
  }

  /** The fix of this problem not confirmed yet: its row says so instead of its detail (no spinner). */
  private fun pendingLine(issueId: String): String? {
    val f = fixes.all().firstOrNull { it.issueId == issueId } ?: return null
    val what = GraphText.fixLabel(f.kind, ru)
    return what + " · " + if (issueId in waiting) (if (ru) "ждёт отправки, отправится, когда будет связь" else "waiting to sync, sent when the server can be reached")
      else (if (ru) "отправляется" else "sending")
  }

  /**
   * A source, catalog entry or problem: the page's own row (Telegram X's multi-line info row with its square icon tile,
   * as the import's status row above; [bindRow]), the name over its lines, never a chat row's round avatar.
   */
  private fun row(data: Any) = ListItem(ListItem.TYPE_INFO_MULTILINE, R.id.btn_suslikDataHealthRow, rowIcon(data), "", false).setData(data)

  /** Its section: loading, a failure with Try again, or the answer. Nothing at all when the server has none. */
  fun rows(list: MutableList<ListItem>, header: String) {
    if (isOff) return
    list.addHeader(header)
    val h = health
    if (h == null) {
      val failed = failures[Graphs.HEALTH_PATH]
      if (failed != null) {
        list.addNote(GraphText.error(failed.first, failed.second, ru), ColorId.textNegative)
        list.addCard(listOf(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikDataHealthRetry, R.drawable.baseline_refresh_24, if (ru) "Попробовать снова" else "Try again", false)))
      } else {
        list.addNote(if (ru) "Загрузка…" else "Loading…")
      }
      return
    }
    // Every source the bot has, in the graph or not (a tap shows its graph sources and backup); the server's warnings
    // under them. With the catalog on screen its "Not in the graph: …" warning says the same thing twice: dropped
    // (spec §5 Health).
    list.addCard(if (h.catalog.isNotEmpty()) h.catalog.map { row(it) } else h.sources.map { row(it) })
    for (w in h.warnings) if (!(h.catalog.isNotEmpty() && w.source == "catalog")) list.addNote(GraphText.warning(w, h, today, ru), if (w.level == "warn") ColorId.textNegative else 0)
    if (h.catalog.isNotEmpty()) {
      val loose = h.sources.filter { s -> h.catalog.none { it.graphSources.contains(s.id) } }
      if (loose.isNotEmpty()) {
        list.addHeader(if (ru) "Прочее в графе" else "Also in the graph")
        list.addCard(loose.map { row(it) })
      }
    }
    val issues = answers[Graphs.ISSUES_PATH] as? Graphs.Issues
    val failed = failures[Graphs.ISSUES_PATH]
    when {
      issues != null -> {
        val groups = Graphs.group(issues, actedNow())
        val open = Graphs.openCount(issues, actedNow())
        list.addNote(if (open == 0) (if (ru) "Проблем в данных не найдено" else "No data problems found")
          else if (ru) "Проблем в данных: " + GraphText.num(open.toLong(), true) + ". Нажмите на проблему, чтобы исправить"
          else GraphText.count(open.toLong(), "data problem", "data problems", "", "", "", false) + ". Tap one to fix it")
        waitingNote(list)
        for (g in groups) {
          list.addHeader(GraphText.issueKind(g.kind, ru) + " · " + GraphText.num(g.count.toLong(), ru))
          list.addCard(g.items.map { row(it) })
        }
        if (issues.shown < issues.total) list.addNote((if (ru) "Показаны " else "Showing ") + issues.shown + (if (ru) " из " else " of ") + issues.total)
      }
      failed != null -> { list.addNote(GraphText.error(failed.first, failed.second, ru), ColorId.textNegative); waitingNote(list) }
      else -> list.addNote(if (ru) "Загрузка проблем…" else "Loading problems…")
    }
    for (group in listOf("totals", "registry", "network", "dates")) {
      val values = when (group) { "totals" -> h.totals; "registry" -> h.registry; "network" -> h.network; else -> h.dates }
      val rows = values.mapNotNull { (k, v) ->
        GraphText.countLabel(group, k, ru)?.let { ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikDataHealthCount, 0, it, false).setStringValue(GraphText.num(v, ru)) }
      }
      if (rows.isEmpty()) continue
      list.addHeader(GraphText.countsHeader(group, ru))
      list.addCard(rows)
    }
  }

  // ---------------------------------------------------------------- rows

  /** A status's tile: behind red, fine green, outside the graph violet, the rest (off, manual) grey. */
  private fun statusTile(status: String): Int = when (status) {
    "stale" -> 0xFFE5484D.toInt(); "ok" -> 0xFF4CAF50.toInt(); "outside" -> 0xFF8B6CE0.toInt(); else -> 0xFF8E99A4.toInt()
  }

  /** A problem's tile by severity: high red, medium amber, the rest blue. */
  private fun severityTile(severity: String?): Int = when (severity) { "high" -> 0xFFE5484D.toInt(); "medium" -> 0xFFF5A33A.toInt(); else -> 0xFF3390EC.toInt() }

  private fun sourceIcon(id: String) = when (id) {
    "telegram" -> R.drawable.baseline_chat_bubble_24
    "groups", "wagroups" -> R.drawable.baseline_group_24
    "whatsapp" -> R.drawable.baseline_phone_24
    "email", "gmail" -> R.drawable.baseline_email_24
    "meetings" -> R.drawable.baseline_mic_24
    "calendar" -> R.drawable.baseline_today_24
    "contacts" -> R.drawable.baseline_contact_phone_24
    "notes" -> R.drawable.baseline_description_24
    "location" -> R.drawable.baseline_location_on_24
    "garmin" -> R.drawable.baseline_favorite_24
    "slack", "assistant" -> R.drawable.baseline_forum_24
    // a connector's source (cx-oura, its namespace cx_oura): its connector's icon, as Connections draws it
    else -> me.jagajaga.suslik.core.MemoryPage.connectorOf(id)?.let { me.jagajaga.suslik.connect.connectorIcon(it) } ?: R.drawable.baseline_storage_24
  }

  private fun rowIcon(data: Any): Int = when (data) {
    is Graphs.Source -> sourceIcon(data.id)
    is Graphs.CatalogEntry -> sourceIcon(data.id)
    is Graphs.Issue -> when (data.kind) { "stale_source" -> R.drawable.baseline_warning_24; "junk_person" -> R.drawable.baseline_person_24; "duplicate" -> R.drawable.baseline_group_24
      "unnamed_group" -> R.drawable.baseline_label_24; "bad_date" -> R.drawable.baseline_schedule_24; else -> R.drawable.baseline_bug_report_24 }
    else -> R.drawable.baseline_storage_24
  }

  /**
   * The status and the line's parts on two lines of whole parts, so no date or count breaks across them: "OK · in the
   * graph: 12,345 episodes" / "1 Jan 2019 – 25 Nov · backed up 26 Nov". Outside the graph the line already says so:
   * no status before it.
   */
  private fun statusLines(status: String, line: String): String {
    val parts = line.split(" · ").filter { it.isNotEmpty() }.toMutableList()
    if (status != "outside") parts.add(0, GraphText.status(status, ru))
    if (parts.isEmpty()) return ""
    parts[0] = parts[0].replaceFirstChar { it.titlecase(java.util.Locale.getDefault()) }
    val first = parts.take(if (status != "outside" && parts.size > 1) 2 else 1)
    val rest = parts.drop(first.size)
    return first.joinToString(" · ") + if (rest.isEmpty()) "" else "\n" + rest.joinToString(" · ")
  }

  /** A source, catalog entry or problem row: its name, then its lines in full (wrapped, never cut). */
  private fun bindRow(item: ListItem, view: SettingView) {
    val title: String
    val lines: String
    val tile: Int
    val described: String
    when (val d = item.data) {
      is Graphs.Source -> {
        title = GraphText.sourceLabel(d, ru); lines = statusLines(d.status, GraphText.sourceLine(d, today, ru)); tile = statusTile(d.status)
        described = title + ", " + GraphText.status(d.status, ru)
      }
      is Graphs.CatalogEntry -> {
        // its setup's status when the server has it (feeding paused there: "off"), else the catalog's
        val status = sourceShown(d.id)?.status?.takeIf { it.isNotEmpty() } ?: d.status
        title = GraphText.catalogLabel(d, ru); lines = statusLines(status, GraphText.catalogLine(d, today, ru)); tile = statusTile(status)
        described = title + ", " + GraphText.status(status, ru)
      }
      is Graphs.Issue -> {
        val pending = pendingLine(d.id)
        title = GraphText.issueTitle(d, today, ru); lines = pending ?: GraphText.issueDetail(d, today, ru) ?: ""; tile = severityTile(d.severity)
        described = if (pending != null) "$title, $pending" else title
      }
      else -> return
    }
    view.setSuslikIconTile(tile)
    view.setSuslikProgress(-1f)
    view.setText(TextWrapper(title, Paints.robotoStyleProvider(16f), TextColorSets.Regular.NORMAL))
    view.setAllowMultiLineName(true)
    view.setName(lines)
    // Rows are drawn on a canvas: their words for TalkBack (and the emulator checks' UI dump).
    view.contentDescription = described
    view.requestLayout()
  }

  /** One of its rows: a source, catalog entry or problem, or a count. */
  fun bind(item: ListItem, view: SettingView) {
    when (item.id) {
      R.id.btn_suslikDataHealthRow -> bindRow(item, view)
      R.id.btn_suslikDataHealthCount -> view.setData(item.stringValue)
    }
  }

  /** A tap on one of its rows; false for the host's own. */
  fun onClick(v: View): Boolean {
    when (v.id) {
      R.id.btn_suslikDataHealthRetry -> { failures.clear(); load(true); changed() }
      R.id.btn_suslikDataHealthRow -> when (val d = (v.tag as? ListItem)?.data) {
        is Graphs.Issue -> if (fixes.ids().contains(d.id)) UI.showToast(pendingLine(d.id), android.widget.Toast.LENGTH_SHORT) else issueSheet(d)
        is Graphs.CatalogEntry -> if (!openSource(d.id)) catalogSheet(d)
        is Graphs.Source -> openSource(d.id)
        else -> {}
      }
      else -> return false
    }
    return true
  }

  // ---------------------------------------------------------------- sheets

  /** The source's setup page, when the server has it for [id]; false otherwise (the read-only sheet then). */
  // feature: memory.sources
  private fun openSource(id: String): Boolean {
    val all = sources ?: return false
    val s = all.get(id) ?: return false
    if (SusDemo.isActive) android.util.Log.i("Suslik", "memory source open $id")
    host.navigateTo(me.jagajaga.suslik.memory.SusSourceController(host.context(), host.tdlib(), s, all, sourcesSavedAt, sourcesOffline))
    return true
  }

  /** A source: what the server says about it, its parts in the graph, its backup. */
  private fun catalogSheet(c: Graphs.CatalogEntry) {
    val h = health
    val lines = ArrayList<String>()
    lines += GraphText.catalogLabel(c, ru) + " · " + GraphText.status(c.status, ru)
    lines += if (!ru && c.note != null) c.note!! else GraphText.catalogLine(c, today, ru)
    if (!ru && c.how != null && c.note?.contains(c.how!!) != true) lines += c.how!!
    for (id in c.graphSources) h?.sources?.firstOrNull { it.id == id }?.let { s -> lines += GraphText.sourceLabel(s, ru) + ": " + GraphText.sourceLine(s, today, ru) + " · " + GraphText.status(s.status, ru) }
    if (c.exportWhere != null) lines += (if (ru) "Бэкап: " else "Backup: ") + c.exportWhere + (c.exportLastWrite?.let { " · " + GraphText.date(it, today, ru) } ?: "")
    if (SusDemo.isActive) android.util.Log.i("Suslik", "graphs source sheet ${c.id}: " + lines.joinToString(" | "))
    // feature: connect.google_setup
    // Gmail, Calendar and Contacts come through Google: while it is not connected, the sheet opens the guided setup.
    if (needsGoogle(c)) {
      host.optionsSheet(lines.joinToString("\n"), listOf(OPTION_IDS[0]), listOf(if (ru) "Подключить Google…" else "Set up Google…"),
        listOf(R.drawable.baseline_link_24), listOf({ me.jagajaga.suslik.connect.SusGoogleSetup.open(host) { changed() } }), ru)
      return
    }
    host.optionsSheet(lines.joinToString("\n"), emptyList(), emptyList(), emptyList(), emptyList(), ru)
  }

  /** A Google source (Gmail, Calendar, Contacts) on a server with Connections where Google is not connected yet. */
  private fun needsGoogle(c: Graphs.CatalogEntry): Boolean {
    if (c.id !in GOOGLE_SOURCES && c.graphSources.none { it in GOOGLE_SOURCES }) return false
    if (!me.jagajaga.suslik.connect.SusConnect.isAvailable(host.context())) return false
    return me.jagajaga.suslik.connect.SusConnect.overview?.get("google")?.state != "connected"
  }

  private fun issueSheet(issue: Graphs.Issue) {
    val actions = issue.actions.filter { it.runnable() || !it.available }
    val unavailable = actions.filter { !it.available }
    val info = buildString {
      append(GraphText.issueTitle(issue, today, ru))
      GraphText.issueDetail(issue, today, ru).takeIf { it.isNotEmpty() }?.let { append("\n").append(it) }
      for (a in unavailable) append("\n").append(GraphText.action(issue, a, ru)).append(if (ru) " — пока нельзя: " else " — not possible yet: ").append(GraphText.why(a, ru))
    }
    if (actions.isEmpty()) {
      host.optionsSheet(info, emptyList(), emptyList(), emptyList(), emptyList(), ru)
      return
    }
    val ids = IntArray(actions.size) { OPTION_IDS[it.coerceAtMost(OPTION_IDS.size - 1)] }
    val colors = IntArray(actions.size) { if (actions[it].available) ViewController.OptionColor.NORMAL else ViewController.OptionColor.INACTIVE }
    val icons = IntArray(actions.size) {
      when (actions[it].kind) {
        "open" -> R.drawable.baseline_person_24; "rename" -> R.drawable.baseline_edit_24; "merge" -> R.drawable.baseline_group_24
        "different" -> R.drawable.baseline_swap_horiz_24; "not_person" -> R.drawable.baseline_block_24
        "ask" -> R.drawable.baseline_chat_bubble_24; else -> R.drawable.baseline_info_24
      }
    }
    if (SusDemo.isActive) android.util.Log.i("Suslik", "graphs issue sheet ${issue.id}: " + actions.joinToString(",") { it.kind + if (it.available) "" else "(off)" } + " | " + info.replace('\n', ' '))
    host.showOptions(info, ids, actions.map { GraphText.action(issue, it, ru) }.toTypedArray(), colors, icons) { _, id ->
      val a = actions.getOrNull(ids.indexOf(id)) ?: return@showOptions true
      if (!a.available) {
        UI.showToast(GraphText.why(a, ru), android.widget.Toast.LENGTH_LONG)
        return@showOptions true
      }
      run(issue, a)
      true
    }
  }

  private fun run(issue: Graphs.Issue, a: Graphs.Action) {
    when (a.kind) {
      "open" -> a.link?.let { host.openSusLink(it) }
      "ask" -> ask(a.prompt ?: return)
      "rename" -> host.openInputAlert(if (ru) "Новое имя" else "New name", if (ru) "Имя" else "Name", R.string.Save, R.string.Cancel, a.currentName(), { _, result ->
        val name = result.trim()
        if (name.isEmpty()) return@openInputAlert false
        post(issue, a, a.renameBody(name))
        true
      }, true)
      // A bot, a channel, a group or junk: one tap, as the server guessed what it is; reversible through Suslik.
      "not_person" -> post(issue, a, a.body ?: "{}")
      "merge", "different" -> host.showOptions(GraphText.confirm(issue, a, ru), intArrayOf(R.id.btn_done, R.id.btn_cancel),
        arrayOf(GraphText.action(issue, a, ru), if (ru) "Отмена" else "Cancel"), intArrayOf(ViewController.OptionColor.BLUE, ViewController.OptionColor.NORMAL),
        intArrayOf(if (a.kind == "merge") R.drawable.baseline_group_24 else R.drawable.baseline_swap_horiz_24, R.drawable.baseline_cancel_24)) { _, id ->
        if (id == R.id.btn_done) post(issue, a, a.body ?: "{}")
        true
      }
    }
  }

  /**
   * The fix itself: the people route the issue names. Taken at once: the problem leaves the list and the fix is queued
   * on disk (IssueFixes) before it is sent, so one made offline is sent when the server can be reached; a refused one
   * (4xx) brings its problem back with the server's reason.
   */
  private fun post(issue: Graphs.Issue, a: Graphs.Action, body: String) {
    val path = a.path ?: return
    if (SusDemo.isActive) android.util.Log.i("Suslik", "graphs fix ${a.kind} $path")
    fixes.add(me.jagajaga.suslik.core.IssueFixes.Fix(issue.id, a.kind, path, body, System.currentTimeMillis()))
    changed()
    flush()
  }

  /** Send every queued fix not on the wire yet; while some wait for the network, try again every 20 s. */
  private fun flush() {
    for (f in fixes.all()) {
      if (!sending.add(f.issueId)) continue
      host.tdlib().client().send(SusFunctions.Api("POST", f.path, f.body)) { r ->
        UI.post {
          sending.remove(f.issueId)
          val e = r as? TdApi.Error
          when {
            e == null -> {
              fixes.remove(f.issueId)
              waiting.remove(f.issueId)
              acted[f.issueId] = System.currentTimeMillis()
              if (SusDemo.isActive) android.util.Log.i("Suslik", "graphs fix synced ${f.kind} ${f.path}")
              if (!host.isDestroyed) load(Graphs.ISSUES_PATH, true)
            }
            me.jagajaga.suslik.core.IssueFixes.retryable(e.code) -> {
              waiting.add(f.issueId)
              if (SusDemo.isActive) android.util.Log.i("Suslik", "graphs fix waiting ${f.kind} ${f.path}")
              retryLater()
            }
            else -> {
              fixes.remove(f.issueId)
              waiting.remove(f.issueId)
              if (!host.isDestroyed) UI.showToast(e.message, android.widget.Toast.LENGTH_LONG)
            }
          }
          if (!host.isDestroyed) changed()
        }
      }
    }
  }

  private fun retryLater() {
    if (retryPosted) return
    retryPosted = true
    UI.post({
      retryPosted = false
      if (!host.isDestroyed && waiting.isNotEmpty()) flush()
    }, 20_000)
  }

  /** "2 fixes waiting to sync": what was fixed offline, sent once the server can be reached. A note, not a spinner. */
  private fun waitingNote(list: MutableList<ListItem>) {
    val n = waiting.count { it in fixes.ids() }
    if (n == 0) return
    list.addNote(if (ru) "Ждут отправки: " + GraphText.num(n.toLong(), true) + ". Отправятся, когда будет связь с сервером"
      else GraphText.count(n.toLong(), "fix", "fixes", "", "", "", false) + " waiting to sync. Sent when the server can be reached")
  }

  /** A new chat with the prompt as its draft: he reads it and sends it himself (nothing goes out on its own). */
  private fun ask(prompt: String) = host.askInNewChat(prompt)
}
