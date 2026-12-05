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
import me.jagajaga.suslik.core.MemoryPage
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
 * Memory, its own item in the side menu (owner, 2026-11-26: "Memory etc must be a separate point on the left"): what
 * goes into Suslik's memory and how it is doing, on one page. From the top: what needs him (the side menu's badge, core
 * [MemoryPage.attention]); the memory import's status row (progress, backlog, pauses; [SusMemoryImport]); each source
 * on one card, the history sources as their opt-in rows (Import my history's, [SusImportController.sourceRow]) with
 * their count in the import once on, the others with their count, and the way to Settings ▸ Connections for the
 * sign-ins and keys; the AI use against the cap; data health, each source's freshness, the data problems and the
 * graph's counts ([SusDataHealth], formerly Graphs ▸ Data health).
 *
 * Every part comes from its own answer and shows what it has: an older server leaves its part out. The import refreshes
 * every minute on screen and everything again when he comes back (from Connections, say).
 * suslik://memory, suslik://graphs/health and suslik://settings/memory-import open it.
 */
// feature: memory.page
class SusMemoryController(context: Context, tdlib: Tdlib) : SusList(context, tdlib), SusSection {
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
    val sections = MemoryPage.sections(m, o, h, SusConnect.isAvailable(context()))
    if (SusDemo.isActive) android.util.Log.i("Suslik", "memory page: " + sections.joinToString(",") + " import=" + (m?.state ?: importAnswer?.javaClass?.simpleName ?: "loading"))
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    if (MemoryPage.Section.ATTENTION in sections) addNote(MemoryPage.attentionText(MemoryPage.attention(m, o, h, health.sources)), ColorId.textNegative)
    importRows(this)
    // One card for the sources: the opt-ins, the other sources' counts, then the way to their sign-ins and keys.
    val optIns = MemoryPage.historyRows(o)
    val rows = ArrayList<ListItem>()
    optIns.forEach { id -> o?.get(id)?.let { rows += SusImportController.sourceRow(it) } }
    MemoryPage.connectorRows(o).forEach { rows += SusMemoryImport.connectorRow(it) }
    MemoryPage.progressRows(m, o).forEach { rows += SusMemoryImport.progressRow(it, health.sources?.get(it.id)?.state) }
    if (MemoryPage.Section.CONNECTIONS in sections) {
      rows += ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikMemoryConnections, R.drawable.baseline_link_24, SusConnectionsController.title(), false)
    }
    if (rows.isNotEmpty()) {
      addHeader(MemoryImportText.sourcesHeader())
      addCard(rows)
      addNote(MemoryPage.sourcesNote(optIns.isNotEmpty()))
    }
    if (m != null && MemoryPage.hasSpending(m)) {
      addHeader(MemoryImportText.spendingHeader())
      addCard(SusMemoryImport.spendingRows(m))
    }
    health.rows(this, MemoryPage.healthHeader())
  }

  /** The import's part: its status row and what it is, or why there is none. */
  private fun importRows(list: MutableList<ListItem>) {
    val a = importAnswer
    // an older server, another account: no part at all
    if (a == SusMemoryImport.Answer.Missing || a == SusMemoryImport.Answer.Forbidden) return
    list.addHeader(MemoryImportText.title())
    when (a) {
      null -> list.addNote(MemoryImportText.loading())
      is SusMemoryImport.Answer.Failed -> {
        list.addNote(a.message, ColorId.textNegative)
        list.addCard(listOf(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikMemoryImportRetry, R.drawable.baseline_refresh_24, "Try again", false)))
      }
      is SusMemoryImport.Answer.Loaded -> when {
        a.m.state == MemoryImport.State.OFF -> list.addNote(MemoryImportText.off())
        !a.m.isShown -> list.addNote(MemoryPage.waiting())
        else -> {
          list.addCard(listOf(SusMemoryImport.statusRow(a.m)) + (if (MemoryImportText.hasLive(a.m)) SusMemoryImport.liveRows(a.m) else emptyList()))
          list.addNote(MemoryImportText.explain(a.m))
        }
      }
      else -> {}
    }
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setSuslikIconTile(0)
    if (SusMemoryImport.bind(item, view)) return
    val c = item.data as? Connect.Connection
    val cx = item.data as? Connect.Connector
    val src = item.data as? MemoryImport.Source
    when {
      src != null -> health.sources?.get(src.id)?.state?.let { SusMemoryImport.bindProgress(view, src, it, sourceGoing[src.id], isUpdate) }
      cx != null -> SusMemoryImport.bindConnector(view, cx, MemoryPage.progressOf(memoryImport, cx), memoryGoing[cx.id], isUpdate, health.sources?.get("cx-" + cx.id)?.state)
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
    when (v.id) {
      // on (its state says so): its page; off: turning it on, the connection's flow
      R.id.btn_suslikImportTelegram, R.id.btn_suslikImportWhatsapp ->
        ((v.tag as? ListItem)?.data as? Connect.Connection)?.let { c ->
          if (health.sources?.get(c.id)?.state?.on != true || !health.openSource(c.id)) SusImportController.openSource(this, c)
        }
      R.id.btn_suslikMemoryConnector -> ((v.tag as? ListItem)?.data as? Connect.Connector)?.let { setConnectorMemory(it) }
      R.id.btn_suslikMemoryImportSource -> ((v.tag as? ListItem)?.data as? MemoryImport.Source)?.let { setSourceMemory(it.id) }
      R.id.btn_suslikMemoryConnections -> navigateTo(SusConnectionsController(context(), tdlib))
      R.id.btn_suslikMemoryCap -> capEditor.edit()
      R.id.btn_suslikMemoryImportRetry -> {
        importAnswer = null
        rebuild()
        loadImport()
      }
    }
  }

  /** A source's switch flipped on its import row (Gmail): where it goes until its state says it got there (source id → on). */
  private val sourceGoing = HashMap<String, Boolean>()

  /** Its memory paused or resumed (PUT /api/v1/memory/sources/:id), drawn at once; the states asked again after. */
  private fun setSourceMemory(id: String) {
    val st = health.sources?.get(id)?.state ?: return
    if (st.on == null || sourceGoing.containsKey(id)) return
    val to = st.on != true
    sourceGoing[id] = to
    rebuild()
    val req = MemorySources.setMemory(id, to)
    SusConnect.call(req.method, req.path, org.json.JSONObject(req.body)) { r ->
      if (isDestroyed) return@call
      if (SusDemo.isActive) android.util.Log.i("Suslik", "memory source $id on=$to ok=${r.ok()}")
      if (!r.ok()) {
        sourceGoing.remove(id)
        UI.showToast(me.jagajaga.suslik.core.PlainReason.of(r.problem?.status ?: 0, r.problem?.message), android.widget.Toast.LENGTH_LONG)
      }
      reload(healthToo = true)
    }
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
  }

  /** Data health answered (or failed): the badge learns it, the page shows it. */
  private fun onHealth() {
    health.health?.let { SusMemoryBadge.update(h = it, s = health.sources) }
    // what he flipped has arrived (or the server says otherwise): the switch follows its state
    sourceGoing.keys.removeAll { id -> health.sources?.get(id)?.state?.on == sourceGoing[id] }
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

  override fun onFocus() {
    super.onFocus()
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
    fun open(activity: MainActivity) {
      if (activity.navigation().currentStackItem is SusMemoryController) return
      me.jagajaga.suslik.ui.SusDrawer.openSection(activity, SusMemoryController(activity, activity.currentTdlib()))
    }
  }
}
