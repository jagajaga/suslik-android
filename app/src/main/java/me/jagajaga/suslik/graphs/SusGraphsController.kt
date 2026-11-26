/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.graphs

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.suslik.core.GraphText
import me.jagajaga.suslik.core.Graphs
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.people.People
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.settings.addNote
import me.jagajaga.suslik.ui.SusChipsView
import me.jagajaga.suslik.ui.SusSection
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.navigation.MoreDelegate
import org.thunderdog.challegram.navigation.NavigationController
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.util.text.Letters
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.BetterChatView
import java.lang.ref.WeakReference
import kotlin.math.max
import kotlin.math.min

/**
 * Graphs (owner, 2026-11-19: "a new tab on the left with graphs … by knowing me and what i need and want … that would
 * also help me to debug the db"; spec the design notes): a side-menu section with five views as chips on top,
 * most useful first — Circles (his worlds and who bridges them), Person (one person's ties), Intro (who can introduce
 * him to someone: shared places, mutual contacts ranked, else the chain), Pulse (who is new, who is fading, who lately)
 * and Meetings (recent meetings with the people and topics named in two or more). Data health (each source's
 * freshness, the data problems and their fixes) was its sixth view; it is on the Memory page now ([SusDataHealth]).
 *
 * A Telegram X list (SusList) like every section: chip rows (SusChipsView), chat rows (BetterChatView) for people,
 * meetings, sources and problems, Telegram X's option sheets for details, its input alert for a new name, the person
 * picker for "whose network". The graphs are one native view ([SusGraphView]). A tap on a dot opens its sheet: Open
 * (suslik://person|meeting, as everywhere), their network, how you know them.
 */
// feature: graphs
// feature: graphs.debug
class SusGraphsController(context: Context, tdlib: Tdlib) : SusList(context, tdlib), SusSection, Menu, MoreDelegate, SusGraphView.Listener {
  override val sectionId: Int get() = R.id.btn_suslikGraphs
  override fun getId(): Int = R.id.controller_suslikGraphs
  override fun getName(): CharSequence = GraphText.section(ru)
  override fun getMenuId(): Int = R.id.menu_suslikGraphs

  private val ru: Boolean get() = java.util.Locale.getDefault().language == "ru"
  private val prefs = context.getSharedPreferences("suslik_graphs", Context.MODE_PRIVATE)

  private var current = Graphs.View.of(prefs.getString("view", null)) ?: Graphs.View.CIRCLES
  private var personId: String? = prefs.getString("person", null)
  private var introId: String? = prefs.getString("intro", null)
  private var days = prefs.getInt("days", 60).takeIf { it in Graphs.MEETING_DAYS } ?: 60
  private var pulseList = Graphs.PulseList.RISING
  private var showIntroGraph = true
  private var legend = Int.MIN_VALUE

  /** Answers by request path; failures as (HTTP status, message). */
  private val answers = HashMap<String, Any>()
  private val failures = HashMap<String, Pair<Int, String>>()
  private val loading = HashSet<String>()
  /** The whole section is off (another account, not set up): why, or null. */
  private var off: String? = null
  private var graphView: WeakReference<SusGraphView>? = null

  /** Opens on [v] (null: as it was) with its subject. */
  fun show(v: Graphs.View?, subject: String?) {
    if (SusDemo.isActive) android.util.Log.i("Suslik", "graphs show ${v?.key} ${subject ?: ""}")
    if (v != null) current = v
    when (current) {
      Graphs.View.PERSON -> if (!subject.isNullOrEmpty()) personId = subject
      Graphs.View.INTRO -> if (!subject.isNullOrEmpty()) introId = subject
      Graphs.View.MEETINGS -> subject?.toIntOrNull()?.let { d -> days = Graphs.MEETING_DAYS.minByOrNull { kotlin.math.abs(it - d) } ?: 60 }
      else -> {}
    }
    remember()
    if (ready) {
      loadView()
      rebuild()
    }
  }

  private fun remember() {
    prefs.edit().putString("view", current.key).putString("person", personId).putString("intro", introId).putInt("days", days).apply()
  }

  // ---------------------------------------------------------------- loading

  private fun pathOf(v: Graphs.View): String? = when (v) {
    Graphs.View.PERSON -> personId?.let { Graphs.path(v, it, null, days) }
    Graphs.View.INTRO -> introId?.let { Graphs.path(v, it, null, days) }
    else -> Graphs.path(v, null, null, days)
  }

  private fun loadView(force: Boolean = false) {
    pathOf(current)?.let { load(it, force) }
  }

  private fun load(path: String, force: Boolean = false) {
    if (loading.contains(path) || (!force && (answers.containsKey(path) || failures.containsKey(path)))) return
    loading.add(path)
    failures.remove(path)
    // feature: cache.offline
    me.jagajaga.suslik.cache.SusGet.send(this, sync, path) { r ->
      val parsed: Any? = (r as? TdApi.Text)?.let { t -> runCatching { parse(path, t.text) }.getOrNull() }
      UI.post {
        loading.remove(path)
        if (isDestroyed) return@post
        when {
          parsed != null -> {
            answers[path] = parsed
            if (stale(parsed)) UI.post({ if (!isDestroyed) load(path, true) }, 8000)
          }
          r is TdApi.Error -> failures[path] = r.code to r.message
          else -> failures[path] = 0 to GraphText.error(0, null, ru)
        }
        if (r is TdApi.Error && (r.code == 403 || r.code == 501)) off = GraphText.error(r.code, r.message, ru)
        rebuild()
      }
    }
  }

  private fun parse(path: String, json: String): Any = when {
    path.startsWith(Graphs.BASE + "/pulse") -> Graphs.parsePulse(json)
    else -> Graphs.parseGraph(json)
  }

  private fun stale(o: Any): Boolean = when (o) {
    is Graphs.Graph -> o.stale
    is Graphs.Pulse -> o.stale
    else -> false
  }

  private val today: String get() = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())

  // ---------------------------------------------------------------- rows

  override fun items(): List<ListItem> = buildList {
    off?.let {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, it, false))
      return@buildList
    }
    add(ListItem(ROW_CHIPS, R.id.btn_suslikGraphsTabs))
    when (current) {
      Graphs.View.CIRCLES -> circles(this)
      Graphs.View.PERSON -> person(this)
      Graphs.View.INTRO -> intro(this)
      Graphs.View.PULSE -> pulse(this)
      Graphs.View.MEETINGS -> meetings(this)
    }
  }

  private fun row(data: Any) = ListItem(ListItem.TYPE_CHAT_BETTER, R.id.btn_suslikGraphsRow).setData(data)

  /** Loading, a failure with Try again, or null when the answer is here. */
  private inline fun <reified T> answerOr(list: MutableList<ListItem>, path: String?): T? {
    if (path == null) return null
    (answers[path] as? T)?.let { return it }
    val failed = failures[path]
    if (failed != null) {
      add(list, GraphText.error(failed.first, failed.second, ru))
      list.add(ListItem(ListItem.TYPE_SHADOW_TOP))
      list.add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikGraphsRetry, R.drawable.baseline_refresh_24, if (ru) "Попробовать снова" else "Try again", false))
      list.add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    } else {
      list.add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      list.add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, if (ru) "Загрузка…" else "Loading…", false))
    }
    return null
  }

  private fun add(list: MutableList<ListItem>, text: String) {
    list.add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    list.add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, text, false))
  }

  private fun graphCard(list: MutableList<ListItem>, g: Graphs.Graph) {
    if (g.isEmpty()) {
      add(list, GraphText.nothingToDraw(current, days, ru))
      return
    }
    list.add(ListItem(ListItem.TYPE_SHADOW_TOP))
    list.add(ListItem(ROW_GRAPH, R.id.btn_suslikGraphsGraph).setData(g))
    list.add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }

  private fun updating(g: Any): String = if (stale(g)) (if (ru) " · обновляется…" else " · updating…") else ""

  private fun circles(list: MutableList<ListItem>) {
    val g = answerOr<Graphs.Graph>(list, pathOf(current)) ?: return
    list.addNote(GraphText.networkLine(g, ru) + updating(g))
    graphCard(list, g)
    if (g.isEmpty()) return
    list.addNote(if (g.ranked()) (if (ru) "Приближайте — появятся остальные люди; нажмите на точку, линию или круг"
      else "Zoom in to see more people; tap a dot, a line or a circle")
      else if (ru) "Сведите пальцы, чтобы приблизить; нажмите на точку — подробности" else "Pinch to zoom; tap a dot for details")
    if (g.groups.isNotEmpty()) {
      list.addHeader(if (ru) "Круги" else "Circles")
      list.add(ListItem(ROW_CHIPS, R.id.btn_suslikGraphsLegend))
    }
    g.group(legend)?.let { circleRows(list, g, it) }
    val bridges = g.bridges.mapNotNull { id -> g.indexOf(id).takeIf { it >= 0 } }.take(6)
    if (bridges.isNotEmpty()) {
      list.addHeader(if (ru) "Мосты между кругами" else "Bridges between circles")
      list.addCard(bridges.map { row(NodeRow(g, it)) })
    }
  }

  /** The focused circle: its name, what it is, Rename, and its people (most important first). */
  private fun circleRows(list: MutableList<ListItem>, g: Graphs.Graph, gr: Graphs.Group) {
    list.addHeader(gr.label)
    GraphText.circleAbout(gr, today, ru).takeIf { it.isNotEmpty() }?.let { list.addNote(it) }
    val rows = ArrayList<ListItem>()
    if (gr.renamable()) rows += ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikGraphsRename, R.drawable.baseline_edit_24, if (ru) "Переименовать круг" else "Rename circle", false)
    rows += ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikGraphsCircleInfo, R.drawable.baseline_info_24, if (ru) "Из чего состоит круг" else "What this circle is made of", false)
    val members = g.membersOf(gr.id)
    members.take(CIRCLE_ROWS).forEach { rows += row(NodeRow(g, it, circleOf = gr.id)) }
    list.addCard(rows)
    val more = max(gr.size, members.size) - min(members.size, CIRCLE_ROWS)
    if (more > 0) list.addNote(if (ru) "и ещё " + GraphText.count(more.toLong(), "person", "people", "человек", "человека", "человек", true)
      + " — приблизьте круг на графе" else "and " + GraphText.count(more.toLong(), "more person", "more people", "", "", "", false) + " — zoom into the circle on the graph")
  }

  private fun person(list: MutableList<ListItem>) {
    if (personId == null) {
      add(list, if (ru) "Выберите человека — здесь будут его связи" else "Pick someone to see their ties")
      list.addCard(listOf(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikGraphsPick, R.drawable.baseline_person_24, if (ru) "Выбрать человека" else "Choose a person", false)))
      return
    }
    val g = answerOr<Graphs.Graph>(list, pathOf(current)) ?: return
    val subject = g.subjectId?.let { g.indexOf(it) }?.takeIf { it >= 0 } ?: g.nodes.indexOfFirst { it.focus }
    if (g.view == "path") {
      // Tied only to him: the server answers how he knows them instead.
      g.note?.let { list.addNote(it) }
      introRows(list, g)
      return
    }
    list.addCard(listOfNotNull(
      if (subject >= 0) row(NodeRow(g, subject, header = true)) else null,
      ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikGraphsIntroOf, R.drawable.baseline_swap_horiz_24, if (ru) "Как я с ним знаком" else "How I know them", false),
      ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikGraphsPick, R.drawable.baseline_person_24, if (ru) "Другой человек…" else "Another person…", false),
    ))
    graphCard(list, g)
    if (subject >= 0) {
      val near = g.neighbours(subject)
      val ties = near.filter { g.edge(it, subject)?.weak != true }.take(15)
      val weak = near.filter { g.edge(it, subject)?.weak == true }.take(10)
      if (ties.isNotEmpty()) {
        list.addHeader(if (ru) "Самые сильные связи" else "Strongest ties")
        list.addCard(ties.map { row(NodeRow(g, it, tieTo = subject)) })
      }
      if (weak.isNotEmpty()) {
        list.addHeader(if (ru) "Только упоминались вместе · слабые связи" else "Only named together · weak ties")
        list.addCard(weak.map { row(NodeRow(g, it, tieTo = subject)) })
      }
    }
  }

  private fun intro(list: MutableList<ListItem>) {
    if (introId == null) {
      add(list, if (ru) "С кем вы хотите познакомиться? Покажу общих знакомых и общие чаты" else "Who do you want to reach? You'll see mutual contacts and shared chats")
      list.addCard(listOf(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikGraphsPick, R.drawable.baseline_person_24, if (ru) "Выбрать человека" else "Choose a person", false)))
      return
    }
    val g = answerOr<Graphs.Graph>(list, pathOf(current)) ?: return
    introRows(list, g)
  }

  /** How you know them: the summary and the list first, the graph above it (it can be hidden). */
  private fun introRows(list: MutableList<ListItem>, g: Graphs.Graph) {
    val them = g.subjectId?.let { g.indexOf(it) }?.takeIf { it >= 0 }
    list.addCard(listOfNotNull(
      them?.let { row(NodeRow(g, it, header = true, title = GraphText.introTitle(g, ru))) },
      ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikGraphsPick, R.drawable.baseline_person_24, if (ru) "Другой человек…" else "Another person…", false),
      ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikGraphsToggle, R.drawable.baseline_bubble_chart_24,
        if (showIntroGraph) (if (ru) "Скрыть граф" else "Hide the graph") else (if (ru) "Показать граф" else "Show the graph"), false),
    ))
    list.addNote(GraphText.introSummary(g, ru) + updating(g))
    if (showIntroGraph) graphCard(list, g)
    if (g.directEvidence.isNotEmpty()) {
      // What ties you directly, strongest first (a direct chat, shared small groups, meetings attended together).
      list.addHeader(if (ru) "Как вы связаны" else "How you're connected")
      list.addCard(g.directEvidence.map { row(EvidenceRow(it)) })
    } else if (g.places.isNotEmpty()) {
      list.addHeader(if (ru) "Где вы пересекаетесь" else "Where you both are")
      list.addCard(g.places.map { row(it) })
    }
    // Mutual contacts the server marks weak (only named together somewhere) are listed apart, under their own title.
    val all = g.mutual.mapNotNull { id -> g.indexOf(id).takeIf { it >= 0 } }
    val mutual = all.filter { !isWeak(g, it) }
    val weak = all.filter { isWeak(g, it) }
    if (mutual.isNotEmpty()) {
      list.addHeader((if (ru) "Попросить познакомить · " else "Ask for an intro · ") + GraphText.num(maxOf(g.mutualTotal - weak.size, mutual.size).toLong(), ru))
      list.addCard(mutual.map { row(NodeRow(g, it, rank = mutual.indexOf(it) + 1)) })
    }
    if (weak.isNotEmpty()) {
      list.addHeader(if (ru) "Только упоминались вместе · слабые связи" else "Only named together · weak ties")
      list.addCard(weak.map { row(NodeRow(g, it)) })
    }
    if (g.alsoMentioned.isNotEmpty()) {
      // Named together somewhere, nothing more: never offered as an introducer, never drawn.
      list.addHeader((if (ru) "Только упоминались вместе · " else "Only named together · ") + GraphText.num(g.alsoMentionedTotal.toLong(), ru))
      list.addCard(g.alsoMentioned.map { row(it) })
    }
    val chain = g.chain?.mapNotNull { id -> g.indexOf(id).takeIf { it >= 0 } }.orEmpty()
    if (chain.size > 2) {
      list.addHeader(if (ru) "Цепочка" else "The chain")
      list.addCard(chain.map { row(NodeRow(g, it)) })
    }
  }

  private fun pulse(list: MutableList<ListItem>) {
    val p = answerOr<Graphs.Pulse>(list, pathOf(current)) ?: return
    p.laggingTelegram()?.let { list.addNote(GraphText.telegramBanner(it, p.today ?: today, ru), ColorId.textNegative) }
    list.add(ListItem(ROW_CHIPS, R.id.btn_suslikGraphsPulseLists))
    val items = p.list(pulseList)
    if (items.isEmpty()) add(list, if (ru) "Здесь сейчас никого" else "Nobody here right now")
    else list.addCard(items.map { row(PulseRow(p, it, pulseList)) })
    GraphText.asOf(p, ru)?.let { list.addNote(it + updating(p)) }
  }

  private fun meetings(list: MutableList<ListItem>) {
    list.add(ListItem(ROW_CHIPS, R.id.btn_suslikGraphsDays))
    val g = answerOr<Graphs.Graph>(list, pathOf(current)) ?: return
    list.addNote(GraphText.meetingsLine(g, days, ru) + updating(g))
    graphCard(list, g)
    if (g.threads.isNotEmpty()) {
      // Storylines: meetings that share people and topics, most recently active first.
      list.addHeader(if (ru) "Сюжеты" else "Storylines")
      list.addCard(g.threads.map { row(ThreadRow(it)) })
    }
    val ms = g.nodes.indices.filter { g.nodes[it].kind == "meeting" }.sortedByDescending { g.nodes[it].date ?: "" }
    if (ms.isNotEmpty()) {
      list.addHeader(if (ru) "Встречи" else "Meetings")
      list.addCard(ms.map { row(NodeRow(g, it)) })
    }
  }

  // ---------------------------------------------------------------- row data

  private class NodeRow(val g: Graphs.Graph, val index: Int, val header: Boolean = false, val tieTo: Int = -1, val rank: Int = 0, val title: String? = null,
                        val circleOf: Int = Int.MIN_VALUE)
  private class EvidenceRow(val e: Graphs.Evidence)
  private class ThreadRow(val t: Graphs.Thread)
  private class PulseRow(val p: Graphs.Pulse, val item: Graphs.PulseItem, val list: Graphs.PulseList)

  private fun personAvatar(id: String, name: String) = AvatarPlaceholder.Metadata(tdlib.accentColorForString(id), Letters(People.initials(name)))

  override fun bindChat(item: ListItem, view: BetterChatView) {
    bindRowContent(item, view)
    // Rows are drawn on a canvas: their words for TalkBack (and the emulator checks' UI dump).
    view.contentDescription = rowWords(item.data)
  }

  private fun rowWords(d: Any?): String = when (d) {
    is NodeRow -> d.title ?: d.g.nodes[d.index].name
    is Graphs.Place -> GraphText.place(d, ru)
    is PulseRow -> d.item.name
    is EvidenceRow -> d.e.title ?: d.e.kind
    is Graphs.Mention -> d.name
    is ThreadRow -> d.t.title
    else -> ""
  }

  private fun bindRowContent(item: ListItem, view: BetterChatView) {
    view.tag = item
    view.setTime(null)
    view.setSideText(null)
    view.setSuslikBars(null)
    view.setHasDot(false)
    view.setSubtitleLines(1)
    view.setNoSubtitle(false)
    when (val d = item.data) {
      is NodeRow -> {
        val n = d.g.nodes[d.index]
        view.setTitle(d.title ?: n.name)
        val sub = when {
          d.header && d.g.view == "person" -> listOfNotNull(GraphText.subtitle(d.g, n, today, ru),
            d.g.metrics["ties"]?.let { GraphText.count(it.toLong(), "tie", "ties", "связь", "связи", "связей", ru) }).joinToString(" · ")
          d.header -> (GraphText.subtitle(d.g, n, today, ru)?.takeIf { d.g.view != "path" } ?: if (ru) "Открыть страницу" else "Open their page")
          d.tieTo >= 0 -> d.g.edge(d.index, d.tieTo)?.let { GraphText.tie(it, ru) } ?: ""
          d.circleOf != Int.MIN_VALUE -> GraphText.memberLine(d.g, n, d.circleOf, today, ru)
          n.kind == "meeting" -> listOfNotNull(GraphText.date(n.date ?: n.subtitle, today, ru),
            d.g.neighbours(d.index).take(4).joinToString(", ") { d.g.nodes[it].label }.takeIf { it.isNotEmpty() }).joinToString(" · ")
          d.rank > 0 -> listOfNotNull(d.g.edge(d.index, 0)?.let { GraphText.tie(it, ru) }, GraphText.subtitle(d.g, n, today, ru)).firstOrNull { it.isNotEmpty() } ?: ""
          else -> GraphText.nodeInfo(d.g, n, today, ru).replace('\n', ' ')
        }
        view.setSubtitle(sub)
        view.setSubtitleLines(if (d.tieTo >= 0 || d.header) 2 else 1)
        if (n.kind == "meeting") {
          view.setAvatar(null, AvatarPlaceholder.Metadata(tdlib.accentColor(5), R.drawable.baseline_mic_24))
          view.setTime(if (n.link == null) (if (ru) "без записи" else "no recording") else null)
        } else {
          view.setAvatar(null, personAvatar(n.personId() ?: n.id, n.name))
          if (d.rank > 0) view.setTime("#" + d.rank)
        }
      }
      is Graphs.Place -> {
        view.setTitle(GraphText.place(d, ru))
        view.setNoSubtitle(true)
        val icon = when (d.kind) { "chat" -> R.drawable.baseline_chat_bubble_24; "email" -> R.drawable.baseline_email_24; "group" -> R.drawable.baseline_group_24; "meetings" -> R.drawable.baseline_mic_24; else -> R.drawable.baseline_link_24 }
        // The colour of its square in the graph (the same slot), so the row and the picture match.
        val slot = (answers[pathOf(current)] as? Graphs.Graph)?.node("ns:" + d.ns)?.group ?: 2
        view.setAvatar(null, AvatarPlaceholder.Metadata(tdlib.accentColor(SLOT_ACCENTS.getOrElse(slot) { 3 }), icon))
      }
      is EvidenceRow -> {
        val e = d.e
        view.setTitle(e.title ?: e.place?.let { GraphText.place(it, ru) } ?: e.kind)
        view.setSubtitle(GraphText.tie(e, ru))
        view.setSubtitleLines(2)
        view.setTime(if (e.weak) (if (ru) "слабая" else "weak") else null)
        val icon = when (e.kind) { "dm" -> R.drawable.baseline_chat_bubble_24; "email" -> R.drawable.baseline_email_24; "group" -> R.drawable.baseline_group_24
          "attended", "meeting" -> R.drawable.baseline_mic_24; else -> R.drawable.baseline_link_24 }
        view.setAvatar(null, AvatarPlaceholder.Metadata(tdlib.accentColor(if (e.weak) 4 else 3), icon))
      }
      is Graphs.Mention -> {
        view.setTitle(d.name)
        view.setSubtitle(GraphText.tieLines(d.evidence, ru).replace('\n', ' '))
        view.setSubtitleLines(2)
        view.setAvatar(null, personAvatar(d.id, d.name))
      }
      is PulseRow -> {
        view.setTitle(d.item.name)
        view.setSubtitle(GraphText.pulseWhy(d.item, d.list, d.p.today ?: today, ru))
        view.setSubtitleLines(2)
        view.setTime(GraphText.date(d.item.last, d.p.today ?: today, ru))
        view.setSuslikBars(d.item.months)
        view.setAvatar(null, personAvatar(d.item.id, d.item.name))
      }
      is ThreadRow -> {
        val t = d.t
        view.setTitle(t.title)
        val last = t.meetings.lastOrNull()?.date
        view.setSubtitle(listOfNotNull(GraphText.count(t.meetings.size.toLong(), "meeting", "meetings", "встреча", "встречи", "встреч", ru),
          t.topics.take(3).joinToString(", ").takeIf { it.isNotEmpty() }, t.people.take(3).joinToString(", ") { it[1] }.takeIf { it.isNotEmpty() }).joinToString(" · "))
        view.setSubtitleLines(2)
        view.setTime(GraphText.date(last, today, ru))
        view.setAvatar(null, AvatarPlaceholder.Metadata(tdlib.accentColor(2), R.drawable.baseline_forum_24))
      }
    }
  }

  // ---------------------------------------------------------------- custom rows: chips, the graph

  override fun createRow(type: Int): View = when (type) {
    TYPE_GRAPH -> SusGraphView(context()).apply {
      layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
      listener = this@SusGraphsController
    }
    else -> SusChipsView(context())
  }

  override fun bindRow(item: ListItem, view: View) {
    when (view) {
      is SusGraphView -> {
        val before = graphView?.get()
        graphView = WeakReference(view)
        view.ru = ru
        view.today = today
        val g = item.data as Graphs.Graph
        view.setGraph(g, when (current) {
          Graphs.View.PERSON -> if (g.view == "path") SusGraphView.Shape.INTRO else SusGraphView.Shape.PERSON
          Graphs.View.INTRO -> SusGraphView.Shape.INTRO
          Graphs.View.MEETINGS -> SusGraphView.Shape.MEETINGS
          else -> SusGraphView.Shape.CIRCLES
        })
        if (before != null && before !== view) view.adoptFrom(before)
        view.highlightGroup = legend
      }
      is SusChipsView -> bindChips(item.id, view)
    }
  }

  private fun bindChips(id: Int, v: SusChipsView) {
    when (id) {
      R.id.btn_suslikGraphsTabs -> {
        val tabs = Graphs.View.values()
        v.chips = tabs.map { t ->
          SusChipsView.Chip(TAB_ICONS[t.ordinal], GraphText.tab(t, ru))
        }
        v.selected = tabs.indexOf(current)
        v.onChip = { i -> switchTo(tabs[i]) }
      }
      R.id.btn_suslikGraphsLegend -> {
        val g = answers[pathOf(current)] as? Graphs.Graph ?: return
        v.chips = g.groups.map { gr -> SusChipsView.Chip(0, gr.label + if (gr.size > 0) " · " + GraphText.num(gr.size.toLong(), ru) else "", SusGraphView.colorOf(gr.color)) }
        v.selected = g.groups.indexOfFirst { it.id == legend }
        v.onChip = { i -> focusCircle(g, if (legend == g.groups[i].id) Int.MIN_VALUE else g.groups[i].id) }
      }
      R.id.btn_suslikGraphsDays -> {
        v.chips = Graphs.MEETING_DAYS.map { d -> SusChipsView.Chip(0, GraphText.count(d.toLong(), "day", "days", "день", "дня", "дней", ru)) }
        v.selected = Graphs.MEETING_DAYS.indexOf(days)
        v.onChip = { i ->
          days = Graphs.MEETING_DAYS[i]
          remember()
          loadView()
          rebuild()
        }
      }
      R.id.btn_suslikGraphsPulseLists -> {
        val p = answers[pathOf(Graphs.View.PULSE)] as? Graphs.Pulse ?: return
        val lists = Graphs.PulseList.values()
        v.chips = lists.map { l -> SusChipsView.Chip(0, GraphText.pulseList(l, ru) + " · " + p.count(l)) }
        v.selected = lists.indexOf(pulseList)
        v.onChip = { i ->
          pulseList = lists[i]
          rebuild()
        }
      }
    }
  }

  /** A circle picked by its chip or a tap on its region: the graph zooms to it, its people are listed under it. */
  private fun focusCircle(g: Graphs.Graph, groupId: Int, animate: Boolean = true) {
    if (SusDemo.isActive) android.util.Log.i("Suslik", "graphs circle ${if (groupId == Int.MIN_VALUE) "none" else g.group(groupId)?.label}")
    legend = groupId
    graphView?.get()?.focusCircle(groupId, animate)
    rebuild()
    // The rebuilt list may bind the graph to another view (the circle's rows come in under it): zoom that one too.
    UI.post { if (!isDestroyed && legend == groupId) graphView?.get()?.let { v -> if (!v.isFocusedOn(groupId)) v.focusCircle(groupId, false) } }
  }

  override fun onCircle(graph: Graphs.Graph, groupId: Int) = focusCircle(graph, groupId)

  override fun onClear(graph: Graphs.Graph) {
    if (legend != Int.MIN_VALUE) focusCircle(graph, Int.MIN_VALUE)
  }

  // feature: graphs.circles.names
  /** His own name for a circle (empty: the generated one again); the gateway keeps it. */
  private fun renameCircle(g: Graphs.Graph, gr: Graphs.Group) {
    val key = gr.key ?: return
    openInputAlert(if (ru) "Название круга" else "Circle name", if (ru) "Название" else "Name", R.string.Save, R.string.Cancel, gr.label, { _, result ->
      val name = result.replace(Regex("\\s+"), " ").trim()
      if (name.length > 40) {
        UI.showToast(if (ru) "Не длиннее 40 знаков" else "At most 40 characters", android.widget.Toast.LENGTH_SHORT)
        return@openInputAlert false
      }
      if (SusDemo.isActive) android.util.Log.i("Suslik", "graphs rename $key '$name'")
      tdlib.client().send(SusFunctions.Api("PUT", Graphs.renameCirclePath(key), Graphs.renameCircleBody(name))) { r ->
        UI.post {
          if (isDestroyed) return@post
          if (r is TdApi.Error) {
            UI.showToast(r.message, android.widget.Toast.LENGTH_LONG)
            return@post
          }
          val label = (r as? TdApi.Text)?.text?.let { runCatching { org.json.JSONObject(it).optString("label", "") }.getOrNull() }.orEmpty()
          gr.label = label.ifEmpty { name.ifEmpty { gr.generatedName ?: gr.label } }
          gr.nameSource = if (name.isEmpty()) "generated" else "owner"
          rebuild()
          pathOf(Graphs.View.CIRCLES)?.let { load(it, true) }
        }
      }
      true
    }, true)
  }

  /** What a circle is: its place, what was folded into it and why, its people's meetings (each opens). */
  private fun circleSheet(g: Graphs.Graph, gr: Graphs.Group) {
    val info = GraphText.circleSheet(gr, today, ru)
    if (SusDemo.isActive) android.util.Log.i("Suslik", "graphs circle sheet ${gr.key}: " + info.replace('\n', ' '))
    val ids = ArrayList<Int>()
    val titles = ArrayList<String>()
    val icons = ArrayList<Int>()
    val actions = ArrayList<() -> Unit>()
    if (gr.renamable()) {
      ids += OPTION_IDS[0]; titles += if (ru) "Переименовать" else "Rename"; icons += R.drawable.baseline_edit_24
      actions += { renameCircle(g, gr) }
    }
    for (m in gr.meetings) {
      val link = m.link?.takeIf { SusLink.parse(it) != null } ?: continue
      if (ids.size >= OPTION_IDS.size) break
      ids += OPTION_IDS[ids.size]; titles += m.title + (GraphText.date(m.date, today, ru)?.let { " · $it" } ?: ""); icons += R.drawable.baseline_mic_24
      actions += { openLink(link) }
    }
    gr.link?.takeIf { SusLink.parse(it) != null && ids.size < OPTION_IDS.size }?.let { l ->
      ids += OPTION_IDS[ids.size]; titles += if (ru) "Открыть чат" else "Open the chat"; icons += R.drawable.baseline_forum_24
      actions += { openLink(l) }
    }
    options(info, ids, titles, icons, actions)
  }

  /** CI (suslik://settings/demo-graph-*): zoom the circles, focus a circle, tap a person, as a finger would. */
  fun demoGraph(what: String) {
    val v = graphView?.get() ?: return
    val g = answers[pathOf(Graphs.View.CIRCLES)] as? Graphs.Graph ?: return
    when {
      // The focused circle stays focused (its rows stay under the graph); demo-graph-clear drops it.
      what.startsWith("zoom-") -> v.zoomForCapture(what.removePrefix("zoom-").toFloatOrNull() ?: 1f)
      what.startsWith("focus-") -> what.removePrefix("focus-").toIntOrNull()?.let { focusCircle(g, it, false) }
      what.startsWith("select-") -> g.indexOf(what.removePrefix("select-")).takeIf { it >= 0 }?.let { v.selected = it }
      what == "clear" -> { v.selected = -1; focusCircle(g, Int.MIN_VALUE, false) }
    }
  }

  private fun switchTo(v: Graphs.View) {
    if (v == current && v != Graphs.View.PERSON && v != Graphs.View.INTRO) return
    if (SusDemo.isActive) android.util.Log.i("Suslik", "graphs view ${v.key}")
    current = v
    legend = Int.MIN_VALUE
    remember()
    loadView()
    rebuild()
    if ((v == Graphs.View.PERSON && personId == null) || (v == Graphs.View.INTRO && introId == null)) pickPerson()
  }

  // ---------------------------------------------------------------- taps

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikGraphsRetry -> { failures.clear(); off = null; loadView(true); rebuild() }
      R.id.btn_suslikGraphsRename -> (answers[pathOf(Graphs.View.CIRCLES)] as? Graphs.Graph)?.let { g -> g.group(legend)?.let { renameCircle(g, it) } }
      R.id.btn_suslikGraphsCircleInfo -> (answers[pathOf(Graphs.View.CIRCLES)] as? Graphs.Graph)?.let { g -> g.group(legend)?.let { circleSheet(g, it) } }
      R.id.btn_suslikGraphsPick -> pickPerson()
      R.id.btn_suslikGraphsToggle -> { showIntroGraph = !showIntroGraph; rebuild() }
      R.id.btn_suslikGraphsIntroOf -> personId?.let { show(Graphs.View.INTRO, it) }
      R.id.btn_suslikGraphsRow -> when (val d = (v.tag as? ListItem)?.data) {
        is NodeRow -> if (d.header) d.g.nodes[d.index].link?.let { openLink(it) } else onNode(d.g, d.index)
        is PulseRow -> pulseSheet(d)
        is Graphs.Place -> d.person?.let { openLink(SusLink.person(it).toUri()) }
        is EvidenceRow -> evidenceSheet(null, listOf(d.e), null)
        is Graphs.Mention -> evidenceSheet(d.name, d.evidence, d.link ?: SusLink.person(d.id).toUri())
        is ThreadRow -> threadSheet(d.t)
      }
    }
  }

  /** Weak only when the server says so: the node, or every tie it has here. */
  private fun isWeak(g: Graphs.Graph, i: Int): Boolean {
    if (g.nodes[i].weak) return true
    val es = g.edgesOf(i)
    return es.isNotEmpty() && es.all { g.edges[it].weak }
  }

  private fun pickPerson() {
    val a = context() as? MainActivity ?: return
    val question = if (current == Graphs.View.INTRO) (if (ru) "С кем познакомиться?" else "Who do you want to reach?") else (if (ru) "Чьи связи показать?" else "Whose network?")
    a.navigation().navigateTo(me.jagajaga.suslik.people.SusPersonPicker(a, tdlib).setup(question, emptyList(), false, { name, id ->
      show(if (current == Graphs.View.INTRO) Graphs.View.INTRO else Graphs.View.PERSON, id ?: name)
    }, allowNew = false))
  }

  private fun openLink(link: String) = openSusLink(link)

  override fun onNode(graph: Graphs.Graph, index: Int) {
    val n = graph.nodes[index]
    val why = if (n.evidence.isNotEmpty()) GraphText.tieLines(n.evidence, ru) else ""
    val info = listOf(n.name, GraphText.nodeInfo(graph, n, today, ru), why).filter { it.isNotEmpty() }.joinToString("\n")
    val ids = ArrayList<Int>()
    val titles = ArrayList<String>()
    val icons = ArrayList<Int>()
    fun option(id: Int, title: String, icon: Int) { ids += id; titles += title; icons += icon }
    val person = n.personId()
    when {
      n.kind == "meeting" && n.link != null -> option(R.id.btn_suslikGraphsOpen, if (ru) "Открыть встречу" else "Open the meeting", R.drawable.baseline_mic_24)
      person != null && n.kind != "you" -> option(R.id.btn_suslikGraphsOpen, if (n.kind == "place") (if (ru) "Открыть человека" else "Open the person") else (if (ru) "Открыть" else "Open"), R.drawable.baseline_person_24)
    }
    if (person != null && n.kind != "you" && !(graph.view == "person" && n.focus)) option(R.id.btn_suslikGraphsNetwork, if (ru) "Его связи" else "Their network", R.drawable.baseline_bubble_chart_24)
    if (person != null && n.kind != "you" && !(graph.view == "path" && person == graph.subjectId)) option(R.id.btn_suslikGraphsIntro, if (ru) "Как я с ним знаком" else "How I know them", R.drawable.baseline_swap_horiz_24)
    // What its evidence links to (a meeting attended, a shared group), as on a tie's sheet.
    val links = evidenceLinks(n.evidence, 3)
    links.forEachIndexed { i, (title, _) -> option(OPTION_IDS[i], title, R.drawable.baseline_link_24) }
    if (ids.isEmpty()) option(R.id.btn_cancel, if (ru) "Закрыть" else "Close", R.drawable.baseline_cancel_24)
    val popup = showOptions(info, ids.toIntArray(), titles.toTypedArray(), null, icons.toIntArray()) { _, id ->
      OPTION_IDS.indexOf(id).takeIf { it in links.indices }?.let { openLink(links[it].second) }
      when (id) {
        R.id.btn_suslikGraphsOpen -> (if (n.kind == "meeting") n.link else person?.let { SusLink.person(it).toUri() })?.let { openLink(it) }
        R.id.btn_suslikGraphsNetwork -> person?.let { show(Graphs.View.PERSON, it) }
        R.id.btn_suslikGraphsIntro -> person?.let { show(Graphs.View.INTRO, it) }
      }
      true
    }
    popup?.setDismissListener { graphView?.get()?.selected = -1 }
  }

  /** The links a tie's evidence opens: each piece's own, then its instances (meetings attended together, …). */
  private fun evidenceLinks(evidence: List<Graphs.Evidence>, max: Int): List<Pair<String, String>> {
    val out = ArrayList<Pair<String, String>>()
    for (v in evidence) {
      v.openable()?.let { if (out.none { o -> o.second == it }) out += GraphText.openEvidence(v, ru) to it }
      for (it in v.items) it.openable()?.let { l -> if (out.none { o -> o.second == l }) out += GraphText.openItem(it, ru) to l }
    }
    return out.take(max)
  }

  /** A tie: who, and its evidence one per line (weak last, said so); evidence with a link opens it; each person's network. */
  override fun onEdge(graph: Graphs.Graph, index: Int) {
    val e = graph.edges[index]
    val a = graph.nodes[e.a]
    val b = graph.nodes[e.b]
    val info = a.name + " — " + b.name + "\n" + GraphText.tieLines(e, ru)
    val ids = ArrayList<Int>()
    val titles = ArrayList<String>()
    val icons = ArrayList<Int>()
    val actions = ArrayList<() -> Unit>()
    for ((title, link) in evidenceLinks(e.evidence, 4)) {
      ids += OPTION_IDS[ids.size]; titles += title; icons += R.drawable.baseline_link_24
      actions += { openLink(link) }
    }
    for (p in listOf(a, b)) {
      val id = p.personId() ?: continue
      if (p.kind == "you" || ids.size >= OPTION_IDS.size) continue
      ids += OPTION_IDS[ids.size]; titles += (if (ru) "Связи: " else "Network of ") + p.name; icons += R.drawable.baseline_bubble_chart_24
      actions += { show(Graphs.View.PERSON, id) }
    }
    if (SusDemo.isActive) android.util.Log.i("Suslik", "graphs edge sheet ${e.source} ${e.target}: " + titles.joinToString(","))
    options(info, ids, titles, icons, actions)
  }

  /** Evidence on its own (a direct tie, someone only named together): its lines and what it opens. */
  private fun evidenceSheet(who: String?, evidence: List<Graphs.Evidence>, personLink: String?) {
    val info = listOfNotNull(who, GraphText.tieLines(evidence, ru)).joinToString("\n")
    if (SusDemo.isActive) android.util.Log.i("Suslik", "graphs evidence sheet ${who ?: "-"}: " + info.replace('\n', ' '))
    val ids = ArrayList<Int>()
    val titles = ArrayList<String>()
    val icons = ArrayList<Int>()
    val actions = ArrayList<() -> Unit>()
    if (personLink != null) {
      ids += OPTION_IDS[0]; titles += if (ru) "Открыть" else "Open"; icons += R.drawable.baseline_person_24
      actions += { openLink(personLink) }
    }
    for ((title, link) in evidenceLinks(evidence, OPTION_IDS.size - ids.size)) {
      ids += OPTION_IDS[ids.size]; titles += title; icons += R.drawable.baseline_link_24
      actions += { openLink(link) }
    }
    options(info, ids, titles, icons, actions)
  }

  /** A storyline's meetings, newest first, each opening its recording. */
  private fun threadSheet(t: Graphs.Thread) {
    val info = listOfNotNull(t.title, t.topics.joinToString(", ").takeIf { it.isNotEmpty() }).joinToString("\n")
    val ids = ArrayList<Int>()
    val titles = ArrayList<String>()
    val icons = ArrayList<Int>()
    val actions = ArrayList<() -> Unit>()
    for (m in t.meetings.reversed()) {
      val link = m.link?.takeIf { SusLink.parse(it) != null } ?: continue
      if (ids.size >= OPTION_IDS.size) break
      ids += OPTION_IDS[ids.size]; titles += m.title + (GraphText.date(m.date, today, ru)?.let { " · $it" } ?: ""); icons += R.drawable.baseline_mic_24
      actions += { openLink(link) }
    }
    options(info, ids, titles, icons, actions)
  }

  private fun options(info: String, ids: List<Int>, titles: List<String>, icons: List<Int>, actions: List<() -> Unit>) =
    optionsSheet(info, ids, titles, icons, actions, ru)

  private fun pulseSheet(d: PulseRow) {
    val info = listOf(d.item.name, GraphText.pulseWhy(d.item, d.list, d.p.today ?: today, ru), GraphText.pulseSources(d.item, ru)).filter { it.isNotEmpty() }.joinToString("\n")
    showOptions(info, intArrayOf(R.id.btn_suslikGraphsOpen, R.id.btn_suslikGraphsNetwork, R.id.btn_suslikGraphsIntro),
      arrayOf(if (ru) "Открыть" else "Open", if (ru) "Его связи" else "Their network", if (ru) "Как я с ним знаком" else "How I know them"), null,
      intArrayOf(R.drawable.baseline_person_24, R.drawable.baseline_bubble_chart_24, R.drawable.baseline_swap_horiz_24)) { _, id ->
      when (id) {
        R.id.btn_suslikGraphsOpen -> openLink(d.item.link ?: SusLink.person(d.item.id).toUri())
        R.id.btn_suslikGraphsNetwork -> show(Graphs.View.PERSON, d.item.id)
        R.id.btn_suslikGraphsIntro -> show(Graphs.View.INTRO, d.item.id)
      }
      true
    }
  }

  // ---------------------------------------------------------------- header, lifecycle

  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {
    if (id == R.id.menu_suslikGraphs) {
      header.addButton(menu, R.id.menu_btn_suslikGraphsPick, R.drawable.baseline_person_24, getHeaderIconColorId(), this, Screen.dp(49f))
        .contentDescription = if (ru) "Выбрать человека" else "Choose a person"
      header.addMoreButton(menu, this)
    }
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    when (id) {
      R.id.menu_btn_suslikGraphsPick -> {
        if (current != Graphs.View.INTRO) current = Graphs.View.PERSON
        pickPerson()
      }
      R.id.menu_btn_more -> showMore(intArrayOf(R.id.btn_suslikGraphsRefresh), arrayOf(if (ru) "Обновить" else "Refresh"), intArrayOf(R.drawable.baseline_refresh_24))
    }
  }

  override fun onMoreItemPressed(id: Int) {
    if (id == R.id.btn_suslikGraphsRefresh) {
      failures.clear()
      off = null
      loadView(true)
      rebuild()
    }
  }

  override fun onCreateView(context: Context, recyclerView: CustomRecyclerView) {
    super.onCreateView(context, recyclerView)
    // A row that changes (chips, a count) is redrawn in place; the graph keeps its zoom.
    recyclerView.itemAnimator = null
    load(Graphs.BASE)
    loadView()
  }

  /** The side menu / back swipe never starts inside the graph (it is the graph's pan); the left edge still works. */
  override fun canSlideBackFrom(navigationController: NavigationController, x: Float, y: Float): Boolean {
    val g = graphView?.get() ?: return true
    if (x < Screen.dp(16f)) return true
    val at = IntArray(2)
    navigationController.getValue().getLocationOnScreen(at)
    return !g.contains(at[0] + x, at[1] + y)
  }

  /** Demo / CI (suslik://settings/demo-graph-where): where the graph's dots are. */
  fun logWhere() {
    val g = graphView?.get()
    if (g == null || !g.isAttachedToWindow) android.util.Log.i("Suslik", "graph where: none") else g.logWhere()
  }

  override fun destroy() {
    super.destroy()
    graphView = null
  }

  companion object {
    private const val TYPE_CHIPS = 1
    private const val TYPE_GRAPH = 2
    private const val ROW_CHIPS = ListItem.TYPE_CUSTOM - TYPE_CHIPS
    private const val ROW_GRAPH = ListItem.TYPE_CUSTOM - TYPE_GRAPH

    private val TAB_ICONS = intArrayOf(R.drawable.baseline_bubble_chart_24, R.drawable.baseline_person_24, R.drawable.baseline_swap_horiz_24,
      R.drawable.baseline_favorite_24, R.drawable.baseline_graphic_eq_24)
    /** Telegram X's accent colours nearest to SusGraphView's slots (blue, orange, green, pink, violet, cyan, yellow→orange, red). */
    private val SLOT_ACCENTS = intArrayOf(5, 1, 3, 6, 2, 4, 1, 0)
    /** People listed under a focused circle (the rest are on the graph). */
    private const val CIRCLE_ROWS = 30

    /** suslik://graphs[/view[/person]]: the section from the side menu, on that view. */
    @JvmStatic
    fun open(activity: MainActivity, link: SusLink?) {
      val c = (activity.navigation().currentStackItem as? SusGraphsController)
      val v = Graphs.View.of(link?.id)
      if (c != null) {
        c.show(v, link?.tab)
        return
      }
      val fresh = SusGraphsController(activity, activity.currentTdlib())
      fresh.show(v, link?.tab)
      me.jagajaga.suslik.ui.SusDrawer.openSection(activity, fresh)
    }
  }
}
