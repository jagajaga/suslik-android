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
import me.jagajaga.suslik.settings.tr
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
 * [MemoryImportText] (English and Russian). An older server answers 404 and a non-owner 403: the apps then show nothing.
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

  fun ru(): Boolean = java.util.Locale.getDefault().language == "ru"

  /** Fetches the import; [done] runs on the UI thread. Failures are quiet: the callers show them in place. */
  fun load(tdlib: Tdlib, done: (Answer) -> Unit) {
    tdlib.client().send(SusFunctions.Api("GET", MemoryImport.PATH, null)) { r -> UI.post { done(answer(r)) } }
  }

  /** The same for a page: the phone's copy at once, then the server's ([me.jagajaga.suslik.cache.SusGet]). */
  // feature: cache.offline
  fun load(owner: org.thunderdog.challegram.navigation.ViewController<*>, sync: me.jagajaga.suslik.cache.SusSync?, done: (Answer) -> Unit) =
    me.jagajaga.suslik.cache.SusGet.send(owner, sync, MemoryImport.PATH) { r -> done(answer(r)) }

  private fun answer(r: TdApi.Object): Answer = when (r) {
    is TdApi.Text -> runCatching { Answer.Loaded(MemoryImport.parse(r.text)) }.getOrElse { Answer.Failed(it.message ?: it.toString()) }
    is TdApi.Error -> when (r.code) {
      404 -> Answer.Missing
      403 -> Answer.Forbidden
      else -> Answer.Failed(r.message)
    }
    else -> Answer.Failed(r.toString())
  }

  fun icon(m: MemoryImport): Int = when (m.state) {
    MemoryImport.State.PAUSED -> R.drawable.baseline_cloud_pause_24
    MemoryImport.State.DONE -> R.drawable.baseline_cloud_done_24
    else -> R.drawable.baseline_cloud_download_24
  }

  /** The status row for [m] (bound by [bindStatus]). */
  fun statusRow(m: MemoryImport): ListItem =
    ListItem(ListItem.TYPE_INFO_MULTILINE, R.id.btn_suslikMemoryImportStatus, icon(m), "", false).setData(m)

  private fun zone(): ZoneId = ZoneId.systemDefault()

  private fun h24(context: Context): Boolean = android.text.format.DateFormat.is24HourFormat(context)

  /** The status row's text, bar and line under it. */
  fun bindStatus(view: SettingView, m: MemoryImport) {
    val ru = ru()
    val now = System.currentTimeMillis() / 1000
    val headline = MemoryImportText.headline(m, now, zone(), h24(view.context), ru)
    val detail = MemoryImportText.detail(m, ru)
    view.setText(TextWrapper(headline, Paints.robotoStyleProvider(16f), TextColorSets.Regular.NORMAL))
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
    else -> me.jagajaga.suslik.core.MemoryPage.connectorOf(id)?.let { me.jagajaga.suslik.connect.connectorIcon(it) } ?: R.drawable.baseline_forum_24
  }

  /** A value shown at the row's end, and the row's icon tile (the liquid look's coloured square). */
  class Valued(val value: String, val tile: Int)

  /** The AI use rows' tile. */
  private val SPENDING_TILE = 0xFFD6589F.toInt()

  private fun valued(id: Int, icon: Int, title: String, value: String, tile: Int = SPENDING_TILE) =
    ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, id, icon, title, false).setData(Valued(value, tile))

  /** A source's coloured tile, as its connection has on Connections (Gmail is Google's). */
  fun sourceTile(id: String): Int = me.jagajaga.suslik.core.MemoryPage.connectorOf(id)?.let { me.jagajaga.suslik.connect.connectorTile(it) }
    ?: me.jagajaga.suslik.connect.connectTile(if (id == "gmail") "google" else id).takeIf { it != 0 } ?: 0xFF8E99A4.toInt()

  /** A source the import counts without an opt-in row (Gmail, Maps, Meetings): its count. */
  fun progressRow(s: MemoryImport.Source, ru: Boolean): ListItem =
    valued(R.id.btn_suslikMemoryImportSource, sourceIcon(s.id), MemoryImportText.sourceLabel(s, ru), MemoryImportText.sourceValue(s, ru), sourceTile(s.id))

  /** A connector's row among the sources: the history opt-ins' kind of row, its switch pausing or resuming the import. */
  fun connectorRow(c: Connect.Connector): ListItem =
    ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER, R.id.btn_suslikMemoryConnector, me.jagajaga.suslik.connect.connectorIcon(c.id), c.title, false).setData(c)

  /** Binds [connectorRow]: its tile, the count (blue while it runs, green once done) and the switch ([going]: where a tap sent it). */
  fun bindConnector(view: SettingView, c: Connect.Connector, progress: MemoryImport.Source?, going: Boolean?, isUpdate: Boolean) {
    val m = c.memory ?: return
    val on = going ?: m.on
    view.setSuslikIconTile(if (c.isCustom()) me.jagajaga.suslik.connect.OWN_TILE else me.jagajaga.suslik.connect.connectorTile(c.id))
    val line = if (going != null && going != m.on) (if (going) tr("Turning on…", "Включается…") else tr("Pausing…", "Ставится на паузу…"))
      else MemoryPage.connectorValue(c, progress, ru())
    view.setData(line)
    view.contentDescription = c.title + ", " + line + ", " + if (on) tr("on", "включено") else tr("off", "выключено")
    view.setDataColorId(if (going != null && going != m.on) ColorId.textNeutral else when {
      !on -> 0
      progress != null && progress.total > 0 && progress.done >= progress.total -> ColorId.textSecure
      else -> ColorId.textNeutral
    })
    view.toggler.setRadioEnabled(on, isUpdate)
  }

  /** What pays for the import, the cap, what is spent and, with an API key, what is left to pay. */
  fun spendingRows(m: MemoryImport, ru: Boolean): List<ListItem> = buildList {
    m.ai?.let { add(valued(R.id.btn_suslikMemoryImportAi, if (it == MemoryImport.Ai.SUBSCRIPTION) R.drawable.baseline_credit_card_24 else R.drawable.baseline_vpn_key_24,
      MemoryImportText.paidWithTitle(ru), MemoryImportText.paidWith(it, ru))) }
    // Your cap: he changes it here when the server lets him (memory/SusMemoryCap)
    m.cap?.let { add(valued(R.id.btn_suslikMemoryCap, R.drawable.baseline_data_usage_24, MemoryImportText.capTitle(ru), MemoryImportText.cap(it, ru))) }
    m.spent?.let { add(valued(R.id.btn_suslikMemoryImportAi, R.drawable.baseline_history_24, MemoryImportText.spentTitle(it, ru), MemoryImportText.spent(it, m.cap, ru))) }
    if (m.ai == MemoryImport.Ai.API_KEY && m.left > 0 && m.estimateUsd != null) {
      add(valued(R.id.btn_suslikMemoryImportAi, R.drawable.baseline_schedule_24, MemoryImportText.costTitle(ru), MemoryImportText.cost(m.estimateUsd!!, ru)))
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
      else -> return false
    }
    return true
  }
}
