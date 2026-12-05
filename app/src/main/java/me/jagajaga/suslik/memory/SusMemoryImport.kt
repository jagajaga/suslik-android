/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.memory

import android.content.Context
import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.core.MemoryImport
import me.jagajaga.suslik.core.MemoryImportText
import me.jagajaga.suslik.core.MemoryPage
import me.jagajaga.suslik.core.SusFunctions
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.util.text.TextColorSets
import org.thunderdog.challegram.util.text.TextWrapper
import java.time.ZoneId

/**
 * The memory import (GET /api/v1/memory-import, core [MemoryImport]): the server reads the owner's whole history into
 * the memory graph under the cap chosen at setup. Its rows on the Memory page ([SusMemoryController]): the status row
 * (Telegram X's multi-line info row: what is happening, a determinate bar, "3,400 of 12,000 conversation-days · about 2
 * months left · about $172 more"), each source's count and the AI use against the cap; the words are core
 * [MemoryImportText]. An older server answers 404 and a non-owner 403: the apps then show nothing.
 */
// feature: memory.page
object SusMemoryImport {
  /** What the server said: the import, or why there is none to show. */
  sealed class Answer {
    class Loaded(val m: MemoryImport) : Answer()
    /** 404: a server from before the memory import. */
    object Missing : Answer()
    /** 403: not the owner's account. */
    object Forbidden : Answer()
    class Failed(val message: String) : Answer()
  }

  const val REFRESH_MS = 60_000L
  /** The import alone while the page is open (the server rewrites its live part every minute, its feeders' counts sooner). */
  const val LIVE_MS = 5_000L

  /** Fetches the import; [done] runs on the UI thread. Failures are quiet: the callers show them in place. */
  fun load(tdlib: Tdlib, done: (Answer) -> Unit) {
    tdlib.client().send(SusFunctions.Api("GET", MemoryImport.PATH, null)) { r -> UI.post { done(answer(r)) } }
  }

  /** The same for a page: the phone's copy at once, then the server's ([me.jagajaga.suslik.cache.SusGet]). */
  // feature: cache.offline
  fun load(owner: org.thunderdog.challegram.navigation.ViewController<*>, sync: me.jagajaga.suslik.cache.SusSync?, done: (Answer) -> Unit) =
    me.jagajaga.suslik.cache.SusGet.send(owner, sync, MemoryImport.PATH) { r -> done(answer(r)) }

  private fun answer(r: TdApi.Object): Answer = when (r) {
    is TdApi.Text -> runCatching { Answer.Loaded(MemoryImport.parse(r.text)) }.getOrElse { Answer.Failed(me.jagajaga.suslik.core.PlainReason.UNREADABLE) }
    is TdApi.Error -> when (r.code) {
      404 -> Answer.Missing
      403 -> Answer.Forbidden
      else -> Answer.Failed(r.message)
    }
    else -> Answer.Failed(r.toString())
  }

  fun icon(m: MemoryImport): Int = when (m.state) {
    MemoryImport.State.PAUSED -> R.drawable.baseline_cloud_pause_24
    MemoryImport.State.STALLED -> R.drawable.baseline_sync_problem_24
    MemoryImport.State.DONE -> R.drawable.baseline_cloud_done_24
    else -> R.drawable.baseline_cloud_download_24
  }

  /** The status row for [m] (bound by [bindStatus]). */
  fun statusRow(m: MemoryImport): ListItem =
    ListItem(ListItem.TYPE_INFO_MULTILINE, R.id.btn_suslikMemoryImportStatus, icon(m), "", false).setData(m)

  private fun zone(): ZoneId = ZoneId.systemDefault()

  private fun h24(context: Context): Boolean = me.jagajaga.suslik.core.When.local().h24

  /** The status row's text, bar and line under it. */
  fun bindStatus(view: SettingView, m: MemoryImport) {
    val now = System.currentTimeMillis() / 1000
    val headline = MemoryImportText.headline(m, now, zone(), h24(view.context))
    val detail = MemoryImportText.detail(m, now, zone(), h24(view.context))
    // stalled: in red, nothing moves (never a time left)
    view.setText(TextWrapper(headline, Paints.robotoStyleProvider(16f), TextColorSets.Regular.NORMAL))
    // the row draws its text in its own colour (SettingView is the text's colour set): red there
    view.setTextColorId(if (m.state == MemoryImport.State.STALLED) ColorId.textNegative else ColorId.text)
    view.setAllowMultiLineName(true)
    view.setName(detail ?: "")
    view.setSuslikProgress(if (MemoryImportText.hasBar(m)) m.fraction().coerceAtLeast(0f) else -1f)
    view.contentDescription = listOfNotNull(headline, if (MemoryImportText.hasBar(m)) MemoryImportText.percent(m) else null, detail).joinToString(". ")
    view.requestLayout()
  }

  fun sourceIcon(id: String): Int = when (id) {
    "telegram" -> R.drawable.baseline_telegram_24
    "whatsapp" -> R.drawable.baseline_chat_bubble_24
    "gmail" -> R.drawable.baseline_email_24
    "maps" -> R.drawable.baseline_map_24
    "meetings" -> R.drawable.baseline_graphic_eq_24
    // a connector's source (cx-oura): its connector's icon, as Connections draws it
    else -> me.jagajaga.suslik.core.MemoryPage.connectorOf(id)?.let { me.jagajaga.suslik.connect.extensionIcon(it) } ?: R.drawable.baseline_forum_24
  }

  /** A live row (what goes in now, when the last went in, the speed, the next run), its value worked out when bound. */
  class LiveRow(val m: MemoryImport, val kind: Int)

  /** The live rows' ids, in order: the page re-binds them in place as the answer (every few seconds) and time move. */
  val LIVE_IDS = intArrayOf(R.id.btn_suslikMemoryLiveNow, R.id.btn_suslikMemoryLiveLast, R.id.btn_suslikMemoryLiveRate, R.id.btn_suslikMemoryLiveNext)

  /** Under the status row, always the same four (values change in place, no row comes or goes while he watches). */
  fun liveRows(m: MemoryImport): List<ListItem> {
    val icons = intArrayOf(R.drawable.baseline_cloud_download_24, R.drawable.baseline_history_24, R.drawable.baseline_data_usage_24, R.drawable.baseline_schedule_24)
    val titles = listOf(MemoryImportText.nowTitle(), MemoryImportText.lastAddedTitle(), MemoryImportText.rateTitle(), MemoryImportText.nextRunTitle())
    return LIVE_IDS.indices.map { i ->
      ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, LIVE_IDS[i], icons[i], titles[i], false).setData(LiveRow(m, i))
    }
  }

  fun liveValue(r: LiveRow, context: Context): String {
    val now = System.currentTimeMillis() / 1000
    return when (r.kind) {
      0 -> MemoryImportText.now(r.m, now)
      1 -> MemoryImportText.lastAdded(r.m, now)
      2 -> MemoryImportText.rate(r.m)
      else -> MemoryImportText.nextRun(r.m, now, zone(), h24(context))
    }
  }

  /** A value shown at the row's end, and the row's icon tile (the liquid look's coloured square). */
  class Valued(val value: String, val tile: Int)

  /** The AI use rows' tile. */
  private val SPENDING_TILE = 0xFFD6589F.toInt()

  private fun valued(id: Int, icon: Int, title: String, value: String, tile: Int = SPENDING_TILE) =
    ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, id, icon, title, false).setData(Valued(value, tile))

  /** A source's coloured tile, as its connection has on Connections (Gmail is Google's). */
  fun sourceTile(id: String): Int = me.jagajaga.suslik.core.MemoryPage.connectorOf(id)?.let { me.jagajaga.suslik.connect.extensionTile(it) }
    ?: me.jagajaga.suslik.connect.connectTile(if (id == "gmail") "google" else id).takeIf { it != 0 } ?: 0xFF8E99A4.toInt()

  /**
   * A source the import counts without an opt-in row (Gmail, Maps, Meetings), led by its state like every other row;
   * with its memory switch when it has one ([bindProgress]); without one its state's word says why (read directly,
   * imported once, added as you chat).
   */
  fun progressRow(s: MemoryImport.Source, state: me.jagajaga.suslik.core.MemorySources.State?): ListItem =
    if (state?.on != null) ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER, R.id.btn_suslikMemoryImportSource, sourceIcon(s.id), MemoryImportText.sourceLabel(s), false).setData(s)
    else valued(R.id.btn_suslikMemoryImportSource, sourceIcon(s.id), MemoryImportText.sourceLabel(s), MemoryPage.progressValue(s, state), sourceTile(s.id))

  /** Binds a switchable [progressRow]: its state's line and its switch ([going]: where a tap sent it). */
  fun bindProgress(view: SettingView, s: MemoryImport.Source, state: me.jagajaga.suslik.core.MemorySources.State, going: Boolean?, isUpdate: Boolean) {
    val current = state.on == true
    val on = going ?: current
    view.setSuslikIconTile(sourceTile(s.id))
    val line = if (going != null && going != current) (if (going) "Turning on…" else "Pausing…") else MemoryPage.progressValue(s, state)
    view.setData(line)
    view.contentDescription = MemoryImportText.sourceLabel(s) + ", " + line + ", " + if (on) "on" else "off"
    view.setDataColorId(if (!on) 0 else if (state.needsAttention()) ColorId.textNegative else ColorId.textNeutral)
    view.toggler.setRadioEnabled(on, isUpdate)
  }

  /** A connector's row among the sources: the history opt-ins' kind of row, its switch pausing or resuming the import. */
  fun connectorRow(c: Connect.Connector): ListItem =
    ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER, R.id.btn_suslikMemoryConnector, me.jagajaga.suslik.connect.extensionIcon(c.id), c.title, false).setData(c)

  /** Binds [connectorRow]: its tile, the count (blue while it runs, green once done) and the switch ([going]: where a tap sent it). */
  fun bindConnector(view: SettingView, c: Connect.Connector, progress: MemoryImport.Source?, going: Boolean?, isUpdate: Boolean,
                    state: me.jagajaga.suslik.core.MemorySources.State? = null) {
    val m = c.memory ?: return
    // its source's state when the server sends the list (the one every screen reads); the connector's own fields else
    val st = state ?: me.jagajaga.suslik.core.MemorySources.stateOf(m)
    val current = st.on == true
    val on = going ?: current
    view.setSuslikIconTile(me.jagajaga.suslik.connect.connectorTile(c))
    val line = if (going != null && going != current) (if (going) "Turning on…" else "Pausing…")
      else MemoryPage.connectorValue(st, progress)
    view.setData(line)
    view.contentDescription = c.title + ", " + line + ", " + if (on) "on" else "off"
    view.setDataColorId(if (going != null && going != current) ColorId.textNeutral else when {
      !on -> 0
      progress != null && progress.total > 0 && progress.done >= progress.total -> ColorId.textSecure
      else -> ColorId.textNeutral
    })
    view.toggler.setRadioEnabled(on, isUpdate)
  }

  /** What pays for the import, the cap, what is spent and, with an API key, what is left to pay. */
  fun spendingRows(m: MemoryImport): List<ListItem> = buildList {
    m.ai?.let { add(valued(R.id.btn_suslikMemoryImportAi, if (it == MemoryImport.Ai.SUBSCRIPTION) R.drawable.baseline_credit_card_24 else R.drawable.baseline_vpn_key_24,
      MemoryImportText.paidWithTitle(), MemoryImportText.paidWith(it))) }
    // Your cap: he changes it here when the server lets him (memory/SusMemoryCap)
    m.cap?.let { add(valued(R.id.btn_suslikMemoryCap, R.drawable.baseline_data_usage_24, MemoryImportText.capTitle(), MemoryImportText.cap(it))) }
    m.spent?.let { add(valued(R.id.btn_suslikMemoryImportAi, R.drawable.baseline_history_24, MemoryImportText.spentTitle(it), MemoryImportText.spent(it, m.cap))) }
    if (m.ai == MemoryImport.Ai.API_KEY && m.left > 0 && m.estimateUsd != null) {
      add(valued(R.id.btn_suslikMemoryImportAi, R.drawable.baseline_schedule_24, MemoryImportText.costTitle(), MemoryImportText.cost(m.estimateUsd!!)))
    }
  }

  /** Binds a row made here; false for someone else's. */
  fun bind(item: ListItem, view: SettingView): Boolean {
    when (val d = item.data) {
      is MemoryImport -> {
        // its tile like every row on the page (the AI use's colour: the import's own)
        view.setSuslikIconTile(SPENDING_TILE)
        bindStatus(view, d)
      }
      is Valued -> {
        view.setSuslikIconTile(d.tile)
        view.setData(d.value)
      }
      is LiveRow -> {
        view.setSuslikIconTile(SPENDING_TILE)
        view.setData(liveValue(d, view.context))
        view.setDataColorId(if (d.kind == 0 && d.m.live?.sending?.isNotEmpty() == true) ColorId.textNeutral else 0)
      }
      else -> return false
    }
    return true
  }
}
