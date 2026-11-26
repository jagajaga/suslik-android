/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.connect

import android.content.Context
import android.view.View
import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.secure.note
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.tr
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.ui.ListItem

/**
 * Import my history (docs/API.md "Connections": `history`): Telegram and WhatsApp as one choice, each with its import's
 * state (off, connecting, importing, done). Nothing is imported until he turns a source on; turning it on is connecting
 * it, and the server starts the first import at once (one inbox notice when it is done). A source already on shows its
 * switch on. Telegram goes straight into Telegram ("Log in to a new device?": Yes); WhatsApp opens its page (the
 * backup's key, then Google's sign-in). Reached from Settings ▸ Connections, the chat list's first-run pill, and
 * Settings ▸ Memory import.
 */
// feature: connect.list
class SusImportController(context: Context, tdlib: Tdlib) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikImport
  override fun getName(): CharSequence = title()
  override fun screenName(): String = "import"

  companion object {
    val SOURCES = listOf("telegram", "whatsapp")
    fun title() = tr("Import my history", "Импорт истории")

    /** "Telegram: importing · WhatsApp: off": the line under the way here (Connections, Memory import). */
    fun summary(o: Connect.Overview?): String {
      val parts = SOURCES.mapNotNull { id -> o?.get(id)?.history?.let { h -> sourceName(id) to h } }
      if (parts.isEmpty()) return tr("Telegram and WhatsApp, when you turn them on", "Telegram и WhatsApp — когда вы их включите")
      return parts.joinToString(" · ") { (name, h) -> name + ": " + stateWord(h) }
    }

    fun sourceName(id: String) = if (id == "telegram") "Telegram" else "WhatsApp"

    fun stateWord(h: Connect.History): String = when (h.state) {
      "connecting" -> tr("connecting", "подключается")
      "importing" -> tr("importing", "импорт")
      "done" -> tr("imported", "импортировано")
      "failed" -> tr("failed", "не удалось")
      else -> tr("off", "выключено")
    }
  }

  private var overview: Connect.Overview? = SusConnect.overview
  private var problem: String? = null

  override fun reload() = SusConnect.load(context()) { o, p ->
    if (isDestroyed) return@load
    if (o != null) {
      overview = o
      problem = null
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect import: " + SOURCES.joinToString(" ") { it + "=" + (o.get(it)?.history?.state ?: "none") })
    } else problem = p?.message
    render((problem ?: "") + "|" + SOURCES.joinToString { id -> o?.get(id)?.let { it.history?.state + it.history?.message + it.state + it.needs } ?: "-" })
    schedule(SOURCES.any { o?.get(it)?.history?.state.let { s -> s == "connecting" || s == "importing" } })
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val o = overview
    if (o == null) {
      add(note(problem ?: tr("Loading…", "Загрузка…")))
      return@buildList
    }
    add(note(tr("Choose what goes into Suslik's memory. Nothing is imported until you turn it on; then the first import starts right away and you get a notice when it is done.",
      "Выберите, что попадёт в память Суслика. Ничего не импортируется, пока вы это не включите; затем первый импорт начинается сразу, а когда он закончится, придёт уведомление.")))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    SOURCES.forEachIndexed { i, id ->
      val c = o.get(id) ?: return@forEachIndexed
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER, if (id == "telegram") R.id.btn_suslikImportTelegram else R.id.btn_suslikImportWhatsapp,
        connectIcon(id), sourceName(id), false).setData(c))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(tr("Telegram: Telegram opens and asks to log in a new device, tap Yes. WhatsApp: your backup's 64-digit key, then your Google account. Each source counts toward your memory import cap only once it is on.",
      "Telegram: откроется Telegram и спросит про вход на новом устройстве, нажмите «Да». WhatsApp: 64-значный ключ резервной копии, затем аккаунт Google. Источник учитывается в лимите импорта памяти, только когда он включён.")))
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    val c = item.data as? Connect.Connection ?: return super.bind(item, view, isUpdate)
    view.setSuslikIconTile(connectTile(c.id))
    val h = c.history
    view.setData(when {
      h == null -> tr("Not available on this server", "Недоступно на этом сервере")
      !h.isOn() && c.needs.isNotEmpty() -> tr("Off · needs your backup's key first", "Выключено · сначала нужен ключ резервной копии")
      else -> historyLine(h)
    })
    view.setDataColorId(when (h?.state) {
      "done" -> ColorId.textSecure
      "connecting", "importing" -> ColorId.textNeutral
      "failed" -> ColorId.textNegative
      else -> 0
    })
    view.toggler.setRadioEnabled(h?.isOn() == true, isUpdate)
  }

  override fun onClick(v: View) {
    val c = (v.tag as? ListItem)?.data as? Connect.Connection ?: return
    val h = c.history
    // Off: turning it on is connecting it. Telegram goes straight into Telegram; WhatsApp to its key and sign-in.
    val turnOn = h == null || !h.isOn() || h.state == "failed"
    navigateTo(SusConnectionController(context(), tdlib, c.id, start = turnOn && c.id == "telegram"))
  }
}
