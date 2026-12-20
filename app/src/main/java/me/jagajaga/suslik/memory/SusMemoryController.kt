/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.memory

import android.content.Context
import android.view.View
import me.jagajaga.suslik.connect.SusConnect
import me.jagajaga.suslik.connect.SusConnectionsController
import me.jagajaga.suslik.connect.SusImportController
import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.core.MemoryImport
import me.jagajaga.suslik.core.MemoryImportText
import me.jagajaga.suslik.core.MemoryHome
import me.jagajaga.suslik.core.MemoryPage
import me.jagajaga.suslik.graphs.askInNewChat
import me.jagajaga.suslik.core.MemorySources
import me.jagajaga.suslik.graphs.SusDataHealth
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.settings.addNote
import me.jagajaga.suslik.ui.SusSection
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * Memory, its own item in the side menu (owner: "Memory etc must be a separate point on the left"), made simple (owner:
 * "this page is so overloaded and impossible to understand"). Three questions first, in one card: is memory working
 * (one status line, core [MemoryHome.status]), what does it know (two numbers and where from) and Ask what Suslik
 * knows; then "Needs you" (only what he can act on, each a count that opens a focused screen: a source's page or
 * [SusMemoryReviewController]; none: "Nothing needs you"); then each source once, in its one state (the same words as
 * its own page and Connections); then one Details row ([SusMemoryDetailsController]) for the numbers, the AI limit and
 * how memory is filled. The data problems themselves are never listed here.
 *
 * Every part comes from its own answer and shows what it has: an older server leaves its part out. The import refreshes
 * every minute on screen and everything again when he comes back (from Connections, say).
 * suslik://memory, suslik://graphs/health and suslik://settings/memory-import open it.
 */
// feature: memory.page
class SusMemoryController(context: Context, tdlib: Tdlib, private var openPart: String? = null) : SusList(context, tdlib), SusSection {
  override val sectionId: Int get() = R.id.btn_suslikMemory
  override fun getId(): Int = R.id.controller_suslikMemory
  override fun getName(): CharSequence = MemoryPage.title()

  private var importAnswer: SusMemoryImport.Answer? = null
  private var importLoading = false
  private var overview: Connect.Overview? = SusConnect.overview
  private val health: SusDataHealth by lazy { SusDataHealth(this, ::onHealth, sync) }
  /** Your cap, changed here ([SusMemoryCap]); saving reloads the import, whose estimate follows the cap. */
  private val capEditor by lazy { SusMemoryCap(this, { loadImport() }, sync) }
  private val tick = Runnable { reload(); schedule() }
  /** While the page is on screen: the import asked again every few seconds (the live rows), the "ago" every second. */
  private val livePoll = Runnable { pollImport(); scheduleLive() }
  private val liveClock = Runnable { refresh(R.id.btn_suslikMemoryLiveLast); scheduleClock() }

  private val memoryImport: MemoryImport? get() = (importAnswer as? SusMemoryImport.Answer.Loaded)?.m

  // ---------------------------------------------------------------- rows

  override fun items(): List<ListItem> = buildList {
    val m = memoryImport
    val o = overview
    val h = health.health
    if (SusDemo.isActive) android.util.Log.i("Suslik", "memory page: import=" + (m?.state ?: importAnswer?.javaClass?.simpleName ?: "loading") + " needs=" + needs().joinToString(",") { it.kind })
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    // 1. is memory working · what does it know · ask
    val top = ArrayList<ListItem>()
    statusRow()?.let { top += it }
    MemoryHome.knows(h, health.sources, m)?.let { k ->
      top += SusMemoryRows.row(R.id.btn_suslikMemoryKnows, R.drawable.baseline_psychology_24, SusMemoryRows.Info(k.title, k.from, SusMemoryRows.PURPLE))
    }
    top += SusMemoryRows.row(R.id.btn_suslikMemoryAsk, R.drawable.baseline_search_24, SusMemoryRows.Info(MemoryHome.askTitle(), MemoryHome.askHint(), SusMemoryRows.BLUE))
    addCard(top)
    // 2. does anything need me
    addHeader(MemoryHome.needsHeader())
    val needs = needs()
    if (needs.isEmpty()) {
      addCard(listOf(SusMemoryRows.row(R.id.btn_suslikMemoryNothing, R.drawable.baseline_check_circle_24,
        SusMemoryRows.Info(MemoryHome.nothingNeedsYou(), null, SusMemoryRows.GREEN))))
    } else {
      addCard(needs.map { n ->
        SusMemoryRows.row(R.id.btn_suslikMemoryNeed, if (n.isReview) SusMemoryRows.needIcon(n.kind) else R.drawable.baseline_warning_24,
          SusMemoryRows.Info(n.title, n.detail, if (n.isReview) SusMemoryRows.AMBER else SusMemoryRows.RED, payload = n))
      })
    }
    // 3. the sources, once each, in their one state
    val rows = ArrayList<ListItem>()
    val list = MemoryHome.sourceRows(health.sources)
    if (list.isNotEmpty()) {
      for (s in list) rows += SusMemoryRows.row(R.id.btn_suslikMemorySource, health.sourceIcon(s.id),
        SusMemoryRows.Info(MemorySources.title(s), MemoryHome.sourceLine(s, m), SusSourceController.statusTile(s.state.feed), payload = s))
      // a history source the list does not have yet (its opt-in): the way to turn it on
      MemoryPage.historyRows(o).filter { id -> list.none { it.id == id } }.forEach { id -> o?.get(id)?.let { rows += SusImportController.sourceRow(it) } }
    } else {
      // a server without the sources list: the import's rows as before
      MemoryPage.historyRows(o).forEach { id -> o?.get(id)?.let { rows += SusImportController.sourceRow(it) } }
      MemoryPage.connectorRows(o).forEach { rows += SusMemoryImport.connectorRow(it) }
      MemoryPage.progressRows(m, o).forEach { rows += SusMemoryImport.progressRow(it, null) }
    }
    if (SusConnect.isAvailable(context()) || o != null) {
      rows += ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikMemoryConnections, R.drawable.baseline_link_24, SusConnectionsController.title(), false)
    }
    if (rows.isNotEmpty()) {
      addHeader(MemoryHome.sourcesHeader())
      addCard(rows)
    }
    // feature: contours.review
    // his contours (circles phase 1), only when the server has them (a server without circles answers 404)
    contours?.let { c ->
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOf(SusMemoryRows.row(R.id.btn_suslikMemoryContours, R.drawable.baseline_label_24,
        SusMemoryRows.Info(c.title, contoursLine(c), SusMemoryRows.PURPLE))))
    }
    // Travel: the trips Suslik found and the ones he added (trips moved here from circle settings), once circles is set up here
    if (me.jagajaga.suslik.circles.SusTravelController.shown(context())) me.jagajaga.suslik.circles.SusTravelController.title()?.let { t ->
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOf(SusMemoryRows.row(R.id.btn_suslikMemoryTravel, R.drawable.baseline_flight_24,
        SusMemoryRows.Info(t, me.jagajaga.suslik.circles.SusTravelController.rowLine(), SusMemoryRows.BLUE))))
    }
    // 4. everything else, behind one row
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOf(SusMemoryRows.row(R.id.btn_suslikMemoryDetails, R.drawable.baseline_bar_chart_24,
      SusMemoryRows.Info(MemoryHome.detailsTitle(), MemoryHome.detailsHint(), SusMemoryRows.GREY))))
    health.waitingNote(this)
  }

  /** The Contours row's line: the page's banner, its sorting progress while it sorts, else what the page is. */
  private fun contoursLine(c: me.jagajaga.suslik.core.Contours.Page): String? =
    c.banner?.text ?: c.progress?.takeIf { c.state == me.jagajaga.suslik.core.Contours.State.LABELLING }?.text ?: c.text.ifEmpty { null }

  /** The kept Contours page (its row shows at once), or null: no row. */
  private var contours: me.jagajaga.suslik.core.Contours.Page? = null

  /**
   * Whether the server has contours: GET /api/v1/contours, its copy first; a 404 (a server without circles) or 403
   * (another account) forgets the copy and takes the row away.
   */
  private fun loadContours() {
    if (contours == null) contours = SusContoursStore.keptPage(context())
    me.jagajaga.suslik.cache.SusGet.get(this, null, me.jagajaga.suslik.core.Contours.PATH, false, { text, _ ->
      contours = runCatching { me.jagajaga.suslik.core.Contours.parsePage(text) }.getOrNull()
      rebuild()
    }) { problem ->
      if (problem.code == 404 || problem.code == 403) {
        SusContoursStore.forget()
        contours = null
        rebuild()
      }
    }
  }

  /** What needs him: the sources' problems and the review kinds with something to answer (core [MemoryHome.needs]). */
  private fun needs(): List<MemoryHome.Need> =
    MemoryHome.needs(memoryImport, overview, health.health, health.sources, health.issues, health.acted())

  /** Is memory working: the import's answer in one row, or why there is none. */
  private fun statusRow(): ListItem? {
    val a = importAnswer
    if (a is SusMemoryImport.Answer.Failed) {
      return SusMemoryRows.row(R.id.btn_suslikMemoryImportRetry, R.drawable.baseline_sync_problem_24,
        SusMemoryRows.Info(a.message, "Tap to try again", SusMemoryRows.RED))
    }
    // an older server or another account: what the sources say, or nothing at all
    if ((a == SusMemoryImport.Answer.Missing || a == SusMemoryImport.Answer.Forbidden) && health.sources == null) return null
    val st = MemoryHome.status(memoryImport, health.sources, System.currentTimeMillis() / 1000, me.jagajaga.suslik.core.When.local())
    return SusMemoryRows.row(R.id.btn_suslikMemoryStatus, SusMemoryRows.toneIcon(st.tone),
      SusMemoryRows.Info(st.title, st.detail, SusMemoryRows.toneTile(st.tone), st.bar, st.tone == MemoryHome.Tone.PROBLEM, st))
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setSuslikIconTile(0)
    if (SusMemoryRows.bind(item, view)) return
    if (SusMemoryImport.bind(item, view)) return
    val c = item.data as? Connect.Connection
    val cx = item.data as? Connect.Connector
    val src = item.data as? MemoryImport.Source
    when {
      src != null -> view.setData(MemoryPage.progressValue(src, null))
      cx != null -> SusMemoryImport.bindConnector(view, cx, MemoryPage.progressOf(memoryImport, cx), memoryGoing[cx.id], isUpdate, null)
      c != null -> SusImportController.bindSource(view, c, isUpdate, MemoryPage.progressOf(memoryImport, c), health.sources?.get(c.id)?.state)
      item.id == R.id.btn_suslikMemoryConnections -> {
        view.setSuslikIconTile(CONNECTIONS_TILE)
        view.setData(SusConnect.summary(overview))
      }
      else -> health.bind(item, view)
    }
  }

  override fun onClick(v: View) {
    if (health.onClick(v)) return
    val data = (v.tag as? ListItem)?.data
    when (v.id) {
      R.id.btn_suslikMemoryStatus -> {
        val st = (data as? SusMemoryRows.Info)?.payload as? MemoryHome.Status
        if (st?.opens == MemoryHome.Opens.CAP && memoryImport?.cap != null) capEditor.edit() else openDetails()
      }
      R.id.btn_suslikMemoryKnows, R.id.btn_suslikMemoryDetails -> openDetails()
      R.id.btn_suslikMemoryAsk -> ask()
      R.id.btn_suslikMemoryNeed -> ((data as? SusMemoryRows.Info)?.payload as? MemoryHome.Need)?.let { n ->
        if (n.isReview) navigateTo(SusMemoryReviewController(context(), tdlib, n.kind))
        else if (n.sourceId == null || !health.openSource(n.sourceId)) navigateTo(SusConnectionsController(context(), tdlib))
      }
      R.id.btn_suslikMemorySource -> ((data as? SusMemoryRows.Info)?.payload as? MemorySources.Source)?.let { s ->
        // a history source he has not turned on: the way to turn it on; every other: its own page
        val c = overview?.get(s.id)
        if (c?.history != null && s.state.on != true) SusImportController.openSource(this, c) else health.openSource(s.id)
      }
      // on (its state says so): its page; off: turning it on, the connection's flow
      R.id.btn_suslikImportTelegram, R.id.btn_suslikImportWhatsapp ->
        (data as? Connect.Connection)?.let { c ->
          if (health.sources?.get(c.id)?.state?.on != true || !health.openSource(c.id)) SusImportController.openSource(this, c)
        }
      R.id.btn_suslikMemoryConnector -> (data as? Connect.Connector)?.let { setConnectorMemory(it) }
      R.id.btn_suslikMemoryConnections -> navigateTo(SusConnectionsController(context(), tdlib))
      R.id.btn_suslikMemoryContours -> navigateTo(SusContoursController(context(), tdlib))
      R.id.btn_suslikMemoryTravel -> navigateTo(me.jagajaga.suslik.circles.SusTravelController(context(), tdlib))
      R.id.btn_suslikMemoryImportRetry -> {
        importAnswer = null
        rebuild()
        loadImport()
      }
    }
  }

  /** Details: the numbers, the AI limit and how memory is filled, with what this page already has. */
  fun openDetails() {
    navigateTo(SusMemoryDetailsController(context(), tdlib, memoryImport, health.health))
  }

  /** Ask what Suslik knows: a name or a topic, then a new chat with the question as a draft he sends himself. */
  private fun ask() {
    openInputAlert(MemoryHome.askTitle().removeSuffix("…"), MemoryHome.askHint(), R.string.OK, R.string.Cancel, "", { _, result ->
      val about = result.trim()
      if (about.isEmpty()) return@openInputAlert false
      if (SusDemo.isActive) android.util.Log.i("Suslik", "memory ask: " + MemoryHome.askPrompt(about))
      askInNewChat(MemoryHome.askPrompt(about))
      true
    }, true)
  }

  /** A connector's switch, flipped here: where it goes until the server says it got there (connector id → on). */
  private val memoryGoing = HashMap<String, Boolean>()

  /** The connector's memory, paused or resumed: the source's own switch (PUT /api/v1/memory/sources/cx-<id>), drawn at once. */
  private fun setConnectorMemory(c: Connect.Connector) {
    val m = c.memory ?: return
    if (memoryGoing.containsKey(c.id)) return
    // flips what the row shows: its source's state when known
    val to = (health.sources?.get("cx-" + c.id)?.state ?: me.jagajaga.suslik.core.MemorySources.stateOf(m)).on != true
    memoryGoing[c.id] = to
    rebuild()
    val req = MemorySources.setMemory("cx-" + c.id, to)
    SusConnect.call(req.method, req.path, org.json.JSONObject(req.body)) { r ->
      if (isDestroyed) return@call
      if (SusDemo.isActive) android.util.Log.i("Suslik", "memory connector ${c.id} on=$to ok=${r.ok()}")
      if (!r.ok()) {
        memoryGoing.remove(c.id)
        UI.showToast(r.problem?.message?.ifEmpty { null } ?: "Could not change it.", android.widget.Toast.LENGTH_LONG)
      }
      // the sources' states too: the row and its switch read them
      reload(healthToo = true)
    }
  }

  // ---------------------------------------------------------------- loading

  override fun onReady() {
    getRecyclerView().itemAnimator = null // rows refresh in place; nothing drawn twice while one animates
    reload()
  }

  /** Everything asked again now (the demo's states). */
  fun refreshNow() = reload(healthToo = true)

  private fun reload(healthToo: Boolean = false) {
    if (isDestroyed) return
    loadImport()
    SusConnect.load(context(), sync) { o, _ ->
      if (isDestroyed) return@load
      if (o != null) {
        overview = o
        SusMemoryBadge.update(o = o)
        // what he flipped has arrived (or the server says otherwise): the switch follows the answer
        memoryGoing.keys.removeAll { id -> (health.sources?.get("cx-$id")?.state ?: o.more?.get(id)?.memory?.let { me.jagajaga.suslik.core.MemorySources.stateOf(it) })?.on == memoryGoing[id] }
      }
      rebuild()
    }
    health.load(force = healthToo)
    loadContours()
  }

  /** Data health answered (or failed): the badge learns it, the page shows it. */
  private fun onHealth() {
    health.health?.let { SusMemoryBadge.update(h = it, s = health.sources) }
    rebuild()
  }

  private fun loadImport() {
    if (importLoading || isDestroyed) return
    importLoading = true
    SusMemoryImport.load(this, sync) { a ->
      importLoading = false
      if (isDestroyed) return@load
      // a failed refresh keeps what is on screen; only the first load shows the failure
      if (a is SusMemoryImport.Answer.Failed && importAnswer is SusMemoryImport.Answer.Loaded) return@load
      importAnswer = a
      (a as? SusMemoryImport.Answer.Loaded)?.let {
        SusMemoryBadge.update(m = it.m)
        if (it.m.ai != null) capEditor.load() // the mode follows the import (a subscription or an API key)
      }
      rebuild()
    }
  }

  private fun schedule() {
    UI.removePendingRunnable(tick)
    if (!isDestroyed && isFocused) UI.post(tick, SusMemoryImport.REFRESH_MS)
    scheduleLive()
    scheduleClock()
  }

  private fun scheduleLive() {
    UI.removePendingRunnable(livePoll)
    if (!isDestroyed && isFocused) UI.post(livePoll, SusMemoryImport.LIVE_MS)
  }

  private fun scheduleClock() {
    UI.removePendingRunnable(liveClock)
    if (!isDestroyed && isFocused) UI.post(liveClock, 1000L)
  }

  private fun stopTimers() {
    UI.removePendingRunnable(tick)
    UI.removePendingRunnable(livePoll)
    UI.removePendingRunnable(liveClock)
  }

  /**
   * The import alone, from the server (not the phone's copy, which would draw the older answer first). A failure keeps
   * what is on screen; the minute's reload shows it.
   */
  private fun pollImport() {
    if (importLoading || isDestroyed) return
    importLoading = true
    SusMemoryImport.load(tdlib) { a ->
      importLoading = false
      if (isDestroyed || a !is SusMemoryImport.Answer.Loaded) return@load
      importAnswer = a
      SusMemoryBadge.update(m = a.m)
      // the same rows re-bound where they are (no item animator, the first row on screen kept): values move in place
      rebuild()
    }
  }

  private var focusedOnce = false

  /** Details or a review screen over the page (a link that names one). */
  fun openPartNow(part: String) {
    when {
      part == "details" -> openDetails()
      part.startsWith("review/") -> navigateTo(SusMemoryReviewController(context(), tdlib, part.substring(7)))
      part == "contours" || part.startsWith("contours/") -> openContours(part.removePrefix("contours").removePrefix("/"))
    }
  }

  /**
   * suslik://memory/contours[/proposal|floors|statements|unsorted/review|<id>[/review|quote]]: the Contours page,
   * and the screen named over it.
   */
  // feature: contours.review, contours.edit, contours.floors, contours.quote, statements.edit
  private fun openContours(rest: String) {
    navigateTo(SusContoursController(context(), tdlib, rest.ifEmpty { null }))
  }

  override fun onFocus() {
    super.onFocus()
    openPart?.let { p -> openPart = null; UI.post { if (!isDestroyed) openPartNow(p) } }
    if (focusedOnce) reload(healthToo = true)
    focusedOnce = true
    schedule()
  }

  override fun onBlur() {
    super.onBlur()
    stopTimers()
  }

  override fun onActivityResume() {
    super.onActivityResume()
    if (isFocused) { reload(); schedule() }
  }

  override fun onActivityPause() {
    super.onActivityPause()
    stopTimers()
  }

  override fun destroy() {
    super.destroy()
    stopTimers()
  }

  companion object {
    /** Connections' tile, as on Settings. */
    private val CONNECTIONS_TILE = 0xFF22B3A0.toInt()

    /** suslik://memory (also graphs/health and settings/memory-import): the section, over the chat list. */
    @JvmStatic
    fun open(activity: MainActivity) = open(activity, null)

    /** [part]: "details" or "review/<kind>" (suslik://memory/…): that screen over the page, once the page is shown. */
    @JvmStatic
    fun open(activity: MainActivity, part: String?) {
      val page = activity.navigation().currentStackItem as? SusMemoryController
      if (page != null) {
        part?.let { page.openPartNow(it) }
        return
      }
      me.jagajaga.suslik.ui.SusDrawer.openSection(activity, SusMemoryController(activity, activity.currentTdlib(), part))
    }
  }
}
