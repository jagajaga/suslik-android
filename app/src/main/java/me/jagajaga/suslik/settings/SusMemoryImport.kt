/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.settings

import android.content.Context
import android.view.View
import me.jagajaga.suslik.core.MemoryImport
import me.jagajaga.suslik.core.MemoryImportText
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
 * the memory graph under the cap chosen at setup. The one status row (Telegram X's multi-line info row: what is
 * happening, a determinate bar, "3,400 of 12,000 conversation-days · about 2 months left · about $172 more") is shared by
 * Settings → Memory import and Graphs → Data health; the words are core [MemoryImportText] (English and Russian).
 * An older server answers 404 and a non-owner 403: the apps then show nothing.
 */
// feature: settings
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
  /** The row's icon tile in Settings (liquid look). */
  const val TILE = 0xFFD6589F.toInt()

  fun ru(): Boolean = java.util.Locale.getDefault().language == "ru"

  /** Fetches the import; [done] runs on the UI thread. Failures are quiet: the callers show them in place. */
  fun load(tdlib: Tdlib, done: (Answer) -> Unit) {
    tdlib.client().send(SusFunctions.Api("GET", MemoryImport.PATH, null)) { r ->
      val answer = when (r) {
        is TdApi.Text -> runCatching { Answer.Loaded(MemoryImport.parse(r.text)) }.getOrElse { Answer.Failed(it.message ?: it.toString()) }
        is TdApi.Error -> when (r.code) {
          404 -> Answer.Missing
          403 -> Answer.Forbidden
          else -> Answer.Failed(r.message)
        }
        else -> Answer.Failed(r.toString())
      }
      UI.post { done(answer) }
    }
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

  /** Settings' row value: "28% · about 2 months left", "Paused until 19:00", "Done". */
  fun summary(context: Context, m: MemoryImport): String =
    MemoryImportText.summary(m, System.currentTimeMillis() / 1000, zone(), h24(context), ru())

  fun sourceIcon(id: String): Int = when (id) {
    "telegram" -> R.drawable.baseline_telegram_24
    "whatsapp" -> R.drawable.baseline_chat_bubble_24
    "gmail" -> R.drawable.baseline_email_24
    "maps" -> R.drawable.baseline_map_24
    "meetings" -> R.drawable.baseline_graphic_eq_24
    else -> R.drawable.baseline_forum_24
  }
}

/**
 * Settings → Memory import (owner): the status row, what the import is and what it costs, each source's progress, and
 * the AI use against the cap. Refreshes every minute while on screen and when the app comes back.
 */
// feature: settings
class SusMemoryImportController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikMemoryImport
  override fun getName(): CharSequence = MemoryImportText.title(SusMemoryImport.ru())

  private var answer: SusMemoryImport.Answer? = null
  private var loading = false
  private val tick = Runnable { reload(); schedule() }

  private class Valued(val value: String)

  private fun valued(id: Int, icon: Int, title: String, value: String) =
    ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, id, icon, title, false).setData(Valued(value))

  private fun card(list: MutableList<ListItem>, rows: List<ListItem>) {
    if (rows.isEmpty()) return
    list.add(ListItem(ListItem.TYPE_SHADOW_TOP))
    rows.forEachIndexed { i, r ->
      if (i > 0) list.add(ListItem(ListItem.TYPE_SEPARATOR))
      list.add(r)
    }
    list.add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }

  private fun header(list: MutableList<ListItem>, text: String) =
    list.add(ListItem(ListItem.TYPE_HEADER, 0, 0, text, false).setTextColorId(ColorId.textNeutral))

  private fun note(list: MutableList<ListItem>, text: String) = list.add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, text, false))

  override fun items(): List<ListItem> = buildList {
    val ru = SusMemoryImport.ru()
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    when (val a = answer) {
      null -> add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, MemoryImportText.loading(ru), false))
      SusMemoryImport.Answer.Missing, SusMemoryImport.Answer.Forbidden -> add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, MemoryImportText.missing(ru), false))
      is SusMemoryImport.Answer.Failed -> {
        add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, a.message, false).setTextColorId(ColorId.textNegative))
        add(ListItem(ListItem.TYPE_SHADOW_TOP))
        add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikMemoryImportRetry, R.drawable.baseline_refresh_24, tr("Try again", "Попробовать снова"), false))
        add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      }
      is SusMemoryImport.Answer.Loaded -> {
        val m = a.m
        if (m.state == MemoryImport.State.OFF) {
          add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, MemoryImportText.off(ru), false))
          return@buildList
        }
        card(this, listOf(SusMemoryImport.statusRow(m)))
        note(this, MemoryImportText.explain(m, ru))
        // A source he has not turned on is an opt-in row below, never a progress row (Connections has the last word).
        val offIds = me.jagajaga.suslik.connect.SusImportController.SOURCES.filter { id ->
          me.jagajaga.suslik.connect.SusConnect.overview?.get(id)?.history?.isOn() == false
        }
        val onSources = m.sources.filter { it.id !in offIds }
        if (onSources.isNotEmpty()) {
          header(this, MemoryImportText.sourcesHeader(ru))
          card(this, onSources.map { s ->
            valued(R.id.btn_suslikMemoryImportSource, SusMemoryImport.sourceIcon(s.id), MemoryImportText.sourceLabel(s.id, ru), MemoryImportText.sourceValue(s, ru))
          })
        }
        // feature: connect.list
        // Each history source is opt-in: Telegram and WhatsApp import nothing until he turns them on (Import my history),
        // and the cap counts a source only once it is on (the server's rule).
        val off = offIds
        if (off.isNotEmpty()) {
          header(this, tr("Not imported", "Не импортируется"))
          card(this, off.map { id ->
            valued(R.id.btn_suslikMemoryImportOptIn, SusMemoryImport.sourceIcon(id), MemoryImportText.sourceLabel(id, ru), tr("Off · tap to turn it on", "Выключено · нажмите, чтобы включить"))
          })
          note(this, tr("Nothing from a source goes into your memory until you turn it on. Your cap applies to a source only once it is on.",
            "Из источника ничего не попадает в память, пока вы его не включите. Лимит учитывает источник, только когда он включён."))
        }
        val ai = buildList<ListItem> {
          m.ai?.let { add(valued(R.id.btn_suslikMemoryImportAi, if (it == MemoryImport.Ai.SUBSCRIPTION) R.drawable.baseline_credit_card_24 else R.drawable.baseline_vpn_key_24,
            MemoryImportText.paidWithTitle(ru), MemoryImportText.paidWith(it, ru))) }
          m.cap?.let { add(valued(R.id.btn_suslikMemoryImportAi, R.drawable.baseline_data_usage_24, MemoryImportText.capTitle(ru), MemoryImportText.cap(it, ru))) }
          m.spent?.let { add(valued(R.id.btn_suslikMemoryImportAi, R.drawable.baseline_history_24, MemoryImportText.spentTitle(it, ru), MemoryImportText.spent(it, m.cap, ru))) }
          if (m.ai == MemoryImport.Ai.API_KEY && m.left > 0 && m.estimateUsd != null) {
            add(valued(R.id.btn_suslikMemoryImportAi, R.drawable.baseline_schedule_24, MemoryImportText.costTitle(ru), MemoryImportText.cost(m.estimateUsd!!, ru)))
          }
        }
        if (ai.isNotEmpty()) {
          header(this, MemoryImportText.spendingHeader(ru))
          card(this, ai)
        }
      }
    }
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    when (val d = item.data) {
      is MemoryImport -> SusMemoryImport.bindStatus(view, d)
      is Valued -> view.setData(d.value)
    }
  }

  override fun onReady() {
    reload()
  }

  private fun reload() {
    if (loading || isDestroyed) return
    loading = true
    // Which history sources are on (Connections): the opt-in rows; nothing on a server without Connections.
    if (me.jagajaga.suslik.connect.SusConnect.isAvailable(context())) me.jagajaga.suslik.connect.SusConnect.load(context()) { _, _ -> if (!isDestroyed && !loading) rebuild() }
    SusMemoryImport.load(tdlib) { a ->
      loading = false
      if (isDestroyed) return@load
      // a failed refresh keeps what is on screen; only the first load shows the failure
      if (a is SusMemoryImport.Answer.Failed && answer is SusMemoryImport.Answer.Loaded) return@load
      answer = a
      rebuild()
    }
  }

  private fun schedule() {
    UI.removePendingRunnable(tick)
    if (!isDestroyed && isFocused) UI.post(tick, SusMemoryImport.REFRESH_MS)
  }

  private var focusedOnce = false

  override fun onFocus() {
    super.onFocus()
    if (focusedOnce) reload()
    focusedOnce = true
    schedule()
  }

  override fun onBlur() {
    super.onBlur()
    UI.removePendingRunnable(tick)
  }

  override fun onActivityResume() {
    super.onActivityResume()
    if (isFocused) { reload(); schedule() }
  }

  override fun onActivityPause() {
    super.onActivityPause()
    UI.removePendingRunnable(tick)
  }

  override fun destroy() {
    super.destroy()
    UI.removePendingRunnable(tick)
  }

  override fun onClick(v: View) {
    if (v.id == R.id.btn_suslikMemoryImportOptIn) {
      navigateTo(me.jagajaga.suslik.connect.SusImportController(context(), tdlib))
      return
    }
    if (v.id == R.id.btn_suslikMemoryImportRetry) {
      answer = null
      rebuild()
      reload()
    }
  }
}
