/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.connect

import android.content.Context
import android.view.View
import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.secure.action
import me.jagajaga.suslik.secure.note
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.tr
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.ui.ListItem

/**
 * The optional "Connect your sources" step of the first run: right after this phone signs in to a server (a setup
 * link, the password or a passkey), over the chat list, once per server per device, and only when the server answers
 * GET /api/v1/connect (the owner, with the connector); a refusal, an older server or no network skip it silently.
 * Nothing waits for it: the sign-in is done, Continue is always there.
 */
// feature: connect.list
object SusSetup {
  private const val PREFS = "suslik_connect"
  private const val PENDING = "setup_pending"
  /** The demo's sign-ins by link (CI's captures and launch gate) come to the chat list as before: no step over it. */
  @JvmStatic var quietSignIn = false

  /** A sign-in just finished on the sign-in screen: the next chat list offers the step (once per server). */
  @JvmStatic
  fun signedIn(c: Context) {
    if (quietSignIn) { quietSignIn = false; return }
    c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(PENDING, true).apply()
  }

  /** The chat list is on screen: offers the step when a sign-in left it pending and this server has not had it. */
  @JvmStatic
  fun offer(host: ViewController<*>) {
    val c = host.context()
    val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    if (!p.getBoolean(PENDING, false)) return
    val server = SusEngine.sessionServer() ?: return
    p.edit().putBoolean(PENDING, false).apply()
    if (p.getBoolean("setup_offered:$server", false)) return
    SusConnect.load(c) { o, problem ->
      if (SusDemo.isActive) android.util.Log.i("Suslik", "setup step: " + if (o != null) "offered" else "skipped (${problem?.code ?: problem?.status})")
      if (o == null || host.isDestroyed) return@load
      p.edit().putBoolean("setup_offered:$server", true).apply()
      host.navigateTo(SusSetupController(c, host.tdlib()))
    }
  }
}

/**
 * "Connect your sources": Google, Telegram and WhatsApp, each with what it gives Suslik, its state (connected and the
 * account, skipped, a sign-in running, not connected) and Connect (the very flow its Settings ▸ Connections row opens)
 * and Skip; then "Add a connector…" (the catalog) and Continue, which is always there. Drawn at once from the phone's
 * copy, refreshed behind it while in view; out of reach, one line says so and Skip and Continue keep working.
 */
// feature: connect.list
class SusSetupController(context: Context, tdlib: Tdlib) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSetup
  override fun getName(): CharSequence = tr("Connect your sources", "Подключите источники")
  override fun screenName(): String = "setup"

  private var overview: Connect.Overview? = SusConnect.known(context)
  /** The server answered on this visit or a moment ago (this run's answer); a copy from disk is not confirmed yet. */
  private var answered = overview?.isCached() == false

  /** The blurb of each source the step offers: what it gives Suslik. */
  private fun blurb(id: String): String = when (id) {
    "google" -> tr("Gmail, Calendar and Contacts: Suslik remembers your mail and knows your calendar.",
      "Gmail, Календарь и Контакты: Суслик помнит вашу почту и знает ваш календарь.")
    "telegram" -> tr("Suslik remembers your Telegram chats.", "Суслик помнит ваши чаты в Telegram.")
    else -> tr("Suslik remembers your WhatsApp chats, from your phone's backup.", "Суслик помнит ваши чаты в WhatsApp — из резервной копии телефона.")
  }

  private fun title(id: String): String = when (id) {
    "google" -> "Google"
    "telegram" -> "Telegram"
    else -> "WhatsApp"
  }

  private fun connectId(id: String): Int = when (id) {
    "google" -> R.id.btn_suslikSetupConnectGoogle
    "telegram" -> R.id.btn_suslikSetupConnectTelegram
    else -> R.id.btn_suslikSetupConnectWhatsapp
  }

  private fun skipId(id: String): Int = when (id) {
    "google" -> R.id.btn_suslikSetupSkipGoogle
    "telegram" -> R.id.btn_suslikSetupSkipTelegram
    else -> R.id.btn_suslikSetupSkipWhatsapp
  }

  override fun reload() = SusConnect.load(context()) { o, p ->
    if (isDestroyed) return@load
    if (o != null) {
      overview = o
      answered = true
    }
    noteReach(if (o == null) p else null)
    if (SusDemo.isActive) android.util.Log.i("Suslik", "setup: " + Connect.SETUP_IDS.joinToString(" ") { id -> id + "=" + stateKey(id) } +
      " cached=" + (overview?.isCached() ?: true) + " offline=" + (unreachable != null))
    render(signature())
    // Followed while a sign-in runs, as Connections does; out of reach: no polling, the line says so.
    if (unreachable == null) schedule(Connect.SETUP_IDS.any { overview?.get(it)?.let { c -> Connect.tone(c) == Connect.Tone.MOVING } == true })
  }

  /** A source's state for the row: connected, moving, needs (keys or failed), skipped, off. */
  private fun stateKey(id: String): String {
    val c = overview?.get(id) ?: return "none"
    return when (Connect.tone(c)) {
      Connect.Tone.CONNECTED -> "connected"
      Connect.Tone.MOVING -> "moving"
      Connect.Tone.NEEDS_KEYS, Connect.Tone.FAILED -> if (SusConnect.skipped(context(), id)) "skipped" else "needs"
      else -> if (SusConnect.skipped(context(), id)) "skipped" else "off"
    }
  }

  private fun signature(): String = listOf(answered, unreachable, overview?.cachedAt, overview?.more != null,
    Connect.SETUP_IDS.joinToString { id -> stateKey(id) + (overview?.get(id)?.let { it.detail + it.accounts.size + it.needs + (it.runningLogin()?.state ?: "") } ?: "") })
    .joinToString("|")

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val o = overview
    add(note(tr("Optional. You can connect any of these later in Settings ▸ Connections.",
      "Необязательно. Подключить любой из них можно позже в Настройках ▸ Подключения.")))
    reachRows(o, answered)
    for (id in Connect.SETUP_IDS) {
      val c = o?.get(id) ?: continue
      val rows = mutableListOf(ListItem(ListItem.TYPE_INFO_MULTILINE, R.id.btn_suslikSetupSource, connectIcon(id), "", false).setData(c))
      val state = stateKey(id)
      rows += when (state) {
        "connected" -> ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, connectId(id), R.drawable.baseline_check_circle_24, tr("Connected", "Подключено"), false)
          .setData(c).setTextColorId(ColorId.textSecure)
        "moving" -> ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, connectId(id), R.drawable.baseline_sync_24, tr("Signing in…", "Вход…"), false)
          .setData(c).setTextColorId(ColorId.textNeutral)
        else -> ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, connectId(id), R.drawable.baseline_link_24, tr("Connect", "Подключить"), false)
          .setData(c).setTextColorId(ColorId.textNeutral)
      }
      if (state == "off" || state == "needs") rows += action(skipId(id), R.drawable.baseline_close_24, tr("Skip", "Пропустить")).setData(c).setTextColorId(ColorId.NONE)
      addCard(rows)
    }
    // Quieter: the catalog (the built-ins the step does not offer, Slack, Garmin, his own MCP server…).
    addCard(listOf(ListItem(ListItem.TYPE_INFO_MULTILINE, R.id.btn_suslikSetupAdd, R.drawable.baseline_add_24, "", false)))
    addCard(listOf(action(R.id.btn_suslikSetupContinue, R.drawable.baseline_arrow_forward_24, tr("Continue", "Продолжить"))))
    if (Connect.SETUP_IDS.any { stateKey(it) == "moving" }) add(note(tr("A sign-in still running finishes by itself after you continue.",
      "Начатый вход завершится сам и после того, как вы продолжите.")))
  }

  /** The line under a source's Connect: the account, the sign-in's step, what it needs, skipped, not connected. */
  private fun line(c: Connect.Connection): String = when (stateKey(c.id)) {
    "connected" -> c.accounts.map { it.email.ifEmpty { it.label } }.filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { c.detail }
    // What it waits for, in a few words (the server's own sentence is longer than the row).
    "moving" -> c.runningLogin()?.let { loginLine(c.id, it, short = true) } ?: c.detail
    "needs" -> if (c.needs.isNotEmpty()) (if (c.id == "whatsapp") tr("Needs your backup's 64-digit key", "Нужен ключ резервной копии")
        else tr("Needs a key first · Connect sets it", "Сначала нужен ключ · «Подключить» задаст его")) else c.detail.ifEmpty { tr("Failed", "Не удалось") }
    "skipped" -> tr("Skipped", "Пропущено")
    else -> tr("Not connected", "Не подключено")
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    val c = item.data as? Connect.Connection
    when {
      item.id == R.id.btn_suslikSetupSource && c != null ->
        bindTitledRow(view, title(c.id), blurb(c.id), connectTile(c.id), null, title(c.id) + ", " + blurb(c.id))
      item.id == R.id.btn_suslikSetupAdd -> {
        val more = overview?.more
        bindTitledRow(view, tr("Add a connector…", "Добавить подключение…"),
          if (more != null) tr("Slack, Garmin, your own MCP server and more.", "Slack, Garmin, свой MCP-сервер и другое.")
          else tr("Telegram bot, meeting notes and Tailscale.", "Бот в Telegram, заметки встреч и Tailscale."), 0, null, tr("Add a connector", "Добавить подключение"))
      }
      c != null && item.viewType == ListItem.TYPE_VALUED_SETTING_COMPACT -> {
        view.setSuslikIconTile(0)
        view.setData(line(c))
        view.setDataColorId(when (stateKey(c.id)) {
          "connected" -> ColorId.textSecure
          "needs" -> ColorId.textNegative
          else -> 0
        })
      }
      else -> {
        view.setSuslikIconTile(0)
        view.setDataColorId(0)
        super.bind(item, view, isUpdate)
      }
    }
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem ?: return
    val c = item.data as? Connect.Connection
    when (v.id) {
      R.id.btn_suslikSetupContinue -> { if (SusDemo.isActive) android.util.Log.i("Suslik", "setup: continue"); navigateBack() }
      R.id.btn_suslikSetupAdd -> navigateTo(SusConnectorsController(context(), tdlib))
      R.id.btn_suslikSetupSkipGoogle, R.id.btn_suslikSetupSkipTelegram, R.id.btn_suslikSetupSkipWhatsapp -> c?.let {
        SusConnect.setSkipped(context(), it.id, true)
        if (SusDemo.isActive) android.util.Log.i("Suslik", "setup: skipped ${it.id}")
        render(signature())
      }
      // Connect, and the source's own row: exactly what its Settings ▸ Connections row opens (Google through the one
      // entry point its setup wizard plugs into). Out of reach, it says so instead.
      else -> c?.let {
        if (!answered || unreachable != null) return notYet()
        SusConnect.setSkipped(context(), it.id, false)
        openConnection(it)
      }
    }
  }
}
