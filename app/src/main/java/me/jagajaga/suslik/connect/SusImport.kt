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
import me.jagajaga.suslik.settings.addCard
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
 * backup's key, then Google's sign-in). Reached from Settings ▸ Connections and the chat list's first-run pill. Its
 * rows ([sourceRow], [bindSource], [openSource]) are also the Memory page's opt-ins (memory/SusMemoryController).
 */
// feature: connect.list
class SusImportController(context: Context, tdlib: Tdlib) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikImport
  override fun getName(): CharSequence = title()
  override fun screenName(): String = "import"

  companion object {
    val SOURCES: List<String> = me.jagajaga.suslik.core.MemoryPage.HISTORY
    fun title() = "Import my history"

    /** "Telegram: importing · WhatsApp: off": the line under the way here (Connections). */
    fun summary(o: Connect.Overview?): String {
      val parts = SOURCES.mapNotNull { id -> o?.get(id)?.history?.let { h -> sourceName(id) to h } }
      if (parts.isEmpty()) return "Telegram and WhatsApp, when you turn them on"
      return parts.joinToString(" · ") { (name, h) -> name + ": " + stateWord(h) }
    }

    fun sourceName(id: String) = if (id == "telegram") "Telegram" else "WhatsApp"

    /** A history source's opt-in row: its switch shows whether it is on, a tap turns it on or opens it. */
    fun sourceRow(c: Connect.Connection): ListItem =
      ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER, if (c.id == "telegram") R.id.btn_suslikImportTelegram else R.id.btn_suslikImportWhatsapp,
        connectIcon(c.id), sourceName(c.id), false).setData(c)

    /**
     * Binds [sourceRow]: its tile, the history's state in a line coloured by state, and the switch. With [progress]
     * (the Memory page: the memory import's count for a source that is on) the line is that count instead, blue while
     * it runs and green once done.
     */
    fun bindSource(view: SettingView, c: Connect.Connection, isUpdate: Boolean, progress: me.jagajaga.suslik.core.MemoryImport.Source? = null,
                   state: me.jagajaga.suslik.core.MemorySources.State? = null) {
      view.setSuslikIconTile(connectTile(c.id))
      // the Memory page: its source's state, the one its own page and Data health show (on, what is in memory)
      if (state != null && state.on != null) {
        val line = me.jagajaga.suslik.core.MemoryPage.connectorValue(state, progress)
        view.setData(line)
        view.setDataColorId(when {
          state.needsAttention() -> ColorId.textNegative
          state.feed == "current" -> ColorId.textSecure
          state.on == true -> ColorId.textNeutral
          else -> 0
        })
        view.toggler.setRadioEnabled(state.on == true, isUpdate)
        return
      }
      val h = c.history
      view.setData(when {
        h == null -> "Not available on this server"
        !h.isOn() && c.needs.isNotEmpty() -> "Off · needs your backup's key first"
        progress != null -> me.jagajaga.suslik.core.MemoryPage.progressValue(progress, null)
        else -> historyLine(h)
      })
      view.setDataColorId(when {
        progress != null -> if (progress.total > 0 && progress.done >= progress.total) ColorId.textSecure else ColorId.textNeutral
        h?.state == "done" -> ColorId.textSecure
        h?.state == "connecting" || h?.state == "importing" -> ColorId.textNeutral
        h?.state == "failed" -> ColorId.textNegative
        else -> 0
      })
      view.toggler.setRadioEnabled(h?.isOn() == true, isUpdate)
    }

    /** A tap on [sourceRow]. Off: turning it on is connecting it (Telegram goes straight into Telegram; WhatsApp to its
     *  key and sign-in). On: its page. */
    fun openSource(host: org.thunderdog.challegram.navigation.ViewController<*>, c: Connect.Connection) {
      val h = c.history
      val turnOn = h == null || !h.isOn() || h.state == "failed"
      host.navigateTo(SusConnectionController(host.context(), host.tdlib(), c.id, start = turnOn && c.id == "telegram"))
    }

    fun stateWord(h: Connect.History): String = when (h.state) {
      "connecting" -> "connecting"
      "importing" -> "importing"
      "done" -> "imported"
      "failed" -> "failed"
      else -> "off"
    }
  }

  private var overview: Connect.Overview? = SusConnect.overview
  private var problem: String? = null

  override fun reload() = SusConnect.load(context(), sync) { o, p ->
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
      add(note(problem ?: "Loading…"))
      return@buildList
    }
    add(note("Choose what goes into Suslik's memory. Nothing is imported until you turn it on; then the first import starts right away and you get a notice when it is done."))
    addCard(SOURCES.mapNotNull { id -> o.get(id)?.let { sourceRow(it) } })
    add(note("Telegram: Telegram opens and asks to log in a new device, tap Yes. WhatsApp: your backup's 64-character key, then your Google account. Each source counts toward your memory import cap only once it is on."))
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    val c = item.data as? Connect.Connection ?: return super.bind(item, view, isUpdate)
    bindSource(view, c, isUpdate)
  }

  override fun onClick(v: View) {
    val c = (v.tag as? ListItem)?.data as? Connect.Connection ?: return
    openSource(this, c)
  }
}
