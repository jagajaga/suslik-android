/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.connect

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.core.SecretsClient
import me.jagajaga.suslik.graphs.askInNewChat
import me.jagajaga.suslik.secure.SusSecretKeyController
import me.jagajaga.suslik.secure.SusSecretsPage
import me.jagajaga.suslik.secure.action
import me.jagajaga.suslik.secure.header
import me.jagajaga.suslik.secure.keyName
import me.jagajaga.suslik.secure.moment
import me.jagajaga.suslik.secure.multi
import me.jagajaga.suslik.secure.note
import me.jagajaga.suslik.secure.valued
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.tr
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.widget.MaterialEditTextGroup

/** Coloured icon tiles of the connections, as on the Settings page. */
internal fun connectTile(id: String): Int = when (id) {
  "google" -> 0xFFE5484D.toInt()
  "whatsapp" -> 0xFF4CAF50.toInt()
  "telegram" -> 0xFF3390EC.toInt()
  "bot" -> 0xFF22B3A0.toInt()
  "meetings" -> 0xFF8B6CE0.toInt()
  "tailnet" -> 0xFF5B6CD8.toInt()
  else -> 0
}

/** The tile of "Import my history" (Connections, the chat list's pill). */
internal val IMPORT_TILE: Int = 0xFFFF8A3D.toInt()

internal fun connectIcon(id: String): Int = when (id) {
  "google" -> R.drawable.baseline_email_24
  "whatsapp" -> R.drawable.baseline_chat_bubble_24
  "telegram" -> R.drawable.baseline_send_24
  "bot" -> R.drawable.baseline_android_24
  "meetings" -> R.drawable.baseline_graphic_eq_24
  "tailnet" -> R.drawable.baseline_router_24
  else -> R.drawable.baseline_link_24
}

private fun rowId(id: String): Int = when (id) {
  "google" -> R.id.btn_suslikConnectGoogle
  "whatsapp" -> R.id.btn_suslikConnectWhatsapp
  "telegram" -> R.id.btn_suslikConnectTelegram
  "bot" -> R.id.btn_suslikConnectBot
  "meetings" -> R.id.btn_suslikConnectMeetings
  "tailnet" -> R.id.btn_suslikConnectTailnet
  else -> 0
}

/** A source's history import in a line: the server's sentence, or the state in words when it has none. */
internal fun historyLine(h: Connect.History): String = h.message.ifEmpty {
  when (h.state) {
    "connecting" -> tr("Connecting", "Подключается")
    "importing" -> tr("Importing", "Импорт")
    "done" -> tr("Imported; new messages daily", "Импортировано; новое — ежедневно")
    "failed" -> tr("Stopped; tries again daily", "Остановлен; повтор ежедневно")
    else -> tr("Not imported", "Не импортировано")
  }
}

/** "Set the WhatsApp backup key…": a missing key's button, by its label (Connect.needLabel), never its variable name. */
internal fun keySetText(c: Connect.Connection, key: String): String {
  val label = Connect.needLabel(c, key, me.jagajaga.suslik.secure.SusSecrets.overview)
  return tr("Set the $label…", "Задать: $label…")
}

/** The colour of a row's line for its tone: green working, accent moving, red when he is needed. */
private fun toneColor(t: Connect.Tone): Int = when (t) {
  Connect.Tone.CONNECTED -> ColorId.textSecure
  Connect.Tone.MOVING -> ColorId.textNeutral
  Connect.Tone.NEEDS_KEYS, Connect.Tone.FAILED -> ColorId.textNegative
  Connect.Tone.ON, Connect.Tone.OFF -> 0
}

/**
 * What a running sign-in waits for, in a few words. [short]: the connection's own page, where the sign-in's card below
 * already says the server's sentence (it is not said twice).
 */
internal fun loginLine(cid: String, l: Connect.Login, short: Boolean): String = when (l.state) {
  "qr" -> tr("Waiting for you to confirm in Telegram", "Ждёт подтверждения в Telegram")
  "password" -> tr("Waiting for the cloud password", "Ждёт облачный пароль")
  "open_url" -> tr("Waiting for the sign-in", "Ждёт входа")
  "waiting" -> if (cid == "bot" && l.url.isNotEmpty()) tr("Waiting for your first message to the bot", "Ждёт вашего первого сообщения боту")
    else if (short) tr("Signing in…", "Вход…") else l.message.ifEmpty { tr("Signing in…", "Вход…") }
  else -> if (short) tr("Signing in…", "Вход…") else l.message.ifEmpty { tr("Signing in…", "Вход…") }
}

/** The row's line: the server's sentence, or what a running sign-in is doing. */
private fun rowLine(c: Connect.Connection): String {
  val l = c.runningLogin()
  if (l != null) return loginLine(c.id, l, short = false)
  c.history?.takeIf { it.state == "importing" }?.let { return historyLine(it) }
  return c.detail.ifEmpty {
    when (c.state) {
      "connected" -> tr("Connected", "Подключено")
      "needs_keys" -> tr("Needs keys", "Нужны ключи")
      "switching" -> tr("Switching…", "Переключается…")
      "ready" -> tr("Not signed in yet", "Вход ещё не выполнен")
      "failed" -> tr("Failed", "Не удалось")
      else -> tr("Off", "Выключено")
    }
  }
}

/**
 * The polling every Connections page does while it is in view: every 1.5 s while something moves (a switch, a
 * sign-in), every 10 s otherwise; nothing while it is covered or gone. Reloads when it comes back (a page over it, the
 * browser after Google's or Tailscale's sign-in) come from SusSecretsPage, which also keeps it off screenshots and
 * forgets a typed token or password when the app goes to the background.
 */
abstract class SusConnectPage(context: Context, tdlib: Tdlib) : SusSecretsPage(context, tdlib) {
  private val main = Handler(Looper.getMainLooper())
  private val poll = Runnable { if (!isDestroyed && isFocused) reload() }
  /** What is on screen now: a rebuild only when it changes (a field being typed in is not redrawn every poll). */
  private var shown: String? = null

  protected fun schedule(fast: Boolean) {
    main.removeCallbacks(poll)
    if (!isDestroyed) main.postDelayed(poll, if (fast) 1500L else 10_000L)
  }

  /** Rebuilds when [signature] differs from what is shown. */
  protected fun render(signature: String) {
    if (signature == shown) return
    shown = signature
    rebuild()
  }

  override fun onBlur() {
    super.onBlur()
    main.removeCallbacks(poll)
  }

  /** The demo's log of each screen shown (the import's step counts in .github/scripts/smoke.sh read it). */
  protected open fun screenName(): String = javaClass.simpleName

  override fun onFocus() {
    super.onFocus()
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect screen: " + screenName())
  }

  override fun destroy() {
    main.removeCallbacks(poll)
    super.destroy()
  }

  protected fun failed(r: SecretsClient.Result) {
    UI.showToast(r.problem?.message ?: tr("Something went wrong.", "Что-то пошло не так."), Toast.LENGTH_LONG)
  }

  // ---------------------------------------------------------------- a built-in connection's row and its way in (shared)

  /** Switches he just flipped: where they go, until the server says it got there (the switch shows it at once). */
  protected val going = mutableMapOf<String, Boolean>()

  /** Forgets the flips the server has caught up with. */
  protected fun settleGoing(o: Connect.Overview) {
    o.connections.forEach { c -> if (c.state != "switching" && going[c.id] == c.moduleOn) going.remove(c.id) }
  }

  /** Where the switch is drawn: where it is going while it switches (a switch flips at once), else where it is. */
  protected fun on(c: Connect.Connection): Boolean = going[c.id] ?: if (c.state == "switching") !c.moduleOn else c.moduleOn

  /** A built-in connection's row, as Settings ▸ Connections draws it (also the catalog's). */
  protected fun connectionRow(c: Connect.Connection): ListItem {
    val type = if (c.isToggle()) ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER else ListItem.TYPE_VALUED_SETTING_COMPACT
    return ListItem(type, rowId(c.id), connectIcon(c.id), SusConnect.title(c.id, c.title), false).setData(c)
  }

  /** Binds [connectionRow]: its tile, its line coloured by its state, its switch. */
  protected fun bindConnection(item: ListItem, view: SettingView, c: Connect.Connection, isUpdate: Boolean) {
    view.setSuslikIconTile(connectTile(c.id))
    val switching = going[c.id]
    view.setData(when {
      switching != null && c.state != "switching" -> if (switching) tr("Switching on…", "Включается…") else tr("Switching off…", "Выключается…")
      // The server's sentence names the key and where to set it, more than a row's one line holds: the row opens it.
      c.needs.isNotEmpty() && c.runningLogin() == null -> if (c.needs.size == 1) tr("Needs a key · tap to set it", "Нужен ключ · нажмите, чтобы задать")
        else tr("Needs ${c.needs.size} keys · tap to set them", "Нужны ключи (${c.needs.size}) · нажмите, чтобы задать")
      else -> rowLine(c)
    })
    view.setDataColorId(toneColor(if (switching != null) Connect.Tone.MOVING else Connect.tone(c)))
    if (item.viewType == ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER) view.toggler.setRadioEnabled(on(c), isUpdate)
  }

  /**
   * The one way into a built-in connection, whatever row was tapped (Settings ▸ Connections, the setup step's Connect,
   * the catalog): its missing keys in Settings ▸ Secrets (WhatsApp asks for its one key on its own page), its page, or
   * its switch.
   */
  protected fun openConnection(c: Connect.Connection) {
    if (c.id == "google") return openGoogleConnect(c)
    openConnectionFlow(c)
  }

  /**
   * Google's Connect, from every place that offers it: while Google is not connected (no client, no account, a failed
   * link) the guided Google setup (SusGoogleSetup), step by step; once connected, its page (accounts, another account).
   */
  // feature: connect.google
  // feature: connect.google_setup
  protected fun openGoogleConnect(c: Connect.Connection) {
    if (c.state != "connected" && c.runningLogin() == null) { SusGoogleSetup.open(this) { reload() }; return }
    openConnectionFlow(c)
  }

  private fun openConnectionFlow(c: Connect.Connection) {
    // WhatsApp asks for its one key on its own page (where WhatsApp shows it, and Paste); other keys open in Secrets.
    if (c.needs.isNotEmpty() && !(c.id == "whatsapp" && c.needs == listOf(SusConnectionController.WHATSAPP_KEY))) return openKeys(c)
    if (!c.isToggle()) { navigateTo(SusConnectionController(context(), tdlib, c.id)); return }
    // feature: connect.modules
    val o = SusConnect.overview
    if (c.state == "switching" || going[c.id] != null) return UI.showToast(rowLine(c), Toast.LENGTH_SHORT)
    if (o != null && o.isBusy() && o.busyId != c.id) return UI.showToast(o.busyMessage ?: tr("Another switch is running.", "Идёт другое переключение."), Toast.LENGTH_SHORT)
    val to = !c.moduleOn
    if (to) switch(c, true)
    else confirm(if (c.id == "tailnet") tr("Switch Tailscale off? Devices that reach this server through your tailnet lose it.",
        "Выключить Tailscale? Устройства, которые заходят на сервер через вашу сеть Tailscale, потеряют к нему доступ.")
      else tr("Switch meeting notes off? New recordings are no longer transcribed.", "Выключить заметки встреч? Новые записи больше не будут расшифровываться."),
      tr("Switch off", "Выключить"), R.drawable.baseline_cancel_24) { switch(c, false) }
  }

  /** Called when a switch changed (to draw it at once); the page reloads after the server's answer. */
  protected open fun onSwitching() {}

  private fun switch(c: Connect.Connection, on: Boolean) {
    going[c.id] = on
    onSwitching()
    SusConnect.call("PUT", "${Connect.BASE}/${c.id}/module", JSONObject().put("on", on)) { r ->
      if (isDestroyed) return@call
      if (!r.ok()) {
        going.remove(c.id)
        failed(r)
      }
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect switch ${c.id} on=$on ok=${r.ok()} ${r.problem?.code ?: ""}")
      reload()
    }
  }

  /** The keys a connection still needs: one opens its page, several are offered in a sheet (by their labels). */
  private fun openKeys(c: Connect.Connection) {
    if (c.needs.size == 1) { navigateTo(SusSecretKeyController(context(), tdlib, c.needs[0])); return }
    val keys = c.needs.take(6)
    choose(keys.map { keySetText(c, it) }) { i -> navigateTo(SusSecretKeyController(context(), tdlib, keys[i])) }
  }

  // ---------------------------------------------------------------- the server out of reach (fast, and offline)

  /** The last load failed for want of the server (no network, out of reach, too slow): what to say, else null. */
  protected var unreachable: String? = null

  /** A load's outcome for [unreachable]: a refusal of the network kind (or a timeout) is "out of reach". */
  protected fun noteReach(p: me.jagajaga.suslik.core.Secrets.Problem?) {
    unreachable = if (p != null && p.action == me.jagajaga.suslik.core.Secrets.Action.LATER) p.message else null
  }

  /** The one line a page says when the server is out of reach: what happened, and that nothing waits for it. */
  protected fun offlineLine(): String = tr("You're offline or your server is out of reach. You can connect these later in Settings ▸ Connections.",
    "Нет связи с сервером. Подключить всё это можно позже в Настройках ▸ Подключения.")

  /** "As of 14:02": when the copy on screen came from the server. */
  protected fun asOf(at: Long): String = tr("As of ", "По состоянию на ") + moment(context(), at / 1000)

  /**
   * Under the page's first line while what is drawn is not confirmed by the server: "Checking with your server…" (the
   * phone's copy, from when), or, out of reach, the offline line and Try again.
   */
  protected fun MutableList<ListItem>.reachRows(o: Connect.Overview?, answered: Boolean) {
    when {
      unreachable != null -> {
        add(note(offlineLine() + (o?.takeIf { it.isCached() }?.let { " " + asOf(it.cachedAt) + "." } ?: "")).setTextColorId(ColorId.textNegative))
        addCard(listOf(action(R.id.btn_suslikConnectRetry, R.drawable.baseline_refresh_24, tr("Try again", "Попробовать снова"))))
      }
      !answered -> add(note(tr("Checking with your server…", "Сверяемся с сервером…") + (o?.takeIf { it.isCached() }?.let { " " + asOf(it.cachedAt) + "." } ?: "")))
    }
  }

  /** A tap on something that needs the server before it answered: out of reach (say so), or still checking. */
  protected fun notYet() = if (unreachable != null) explainOffline()
    else UI.showToast(tr("One moment: checking with your server.", "Минуту: сверяемся с сервером."), Toast.LENGTH_SHORT)

  // ---------------------------------------------------------------- your connectors' rows (SusConnectors.kt draws them)

  /** Binds a Your connectors or catalog row (a connector, a proposal, his own server, "Your own MCP server", "Ask Suslik"); false for others. */
  protected fun bindMore(item: ListItem, view: SettingView): Boolean = bindMoreRow(item, view)

  /**
   * A tap on a Your connectors or catalog row: the connector's sheet, a proposal's approval sheet, his own server's
   * sheet, the custom form, a new chat asking for another service; false for others.
   */
  protected fun openMore(item: ListItem): Boolean {
    when (val d = item.data) {
      is Connect.Connector -> navigateTo(SusConnectorController(context(), tdlib, d.id))
      is InUse -> navigateTo(SusConnectorController(context(), tdlib, d.c.id))
      is Connect.Proposal -> navigateTo(SusConnectorApprovalController(context(), tdlib, d.id))
      is Connect.Custom -> customSheet(d)
      is OwnServer -> navigateTo(SusCustomMcpController(context(), tdlib))
      is AskSuslik -> {
        if (SusDemo.isActive) android.util.Log.i("Suslik", "connect ask suslik")
        askInNewChat(askStarter())
      }
      else -> return false
    }
    return true
  }

  /** His own server: what it is, and Remove (the sheet is the confirmation). */
  private fun customSheet(c: Connect.Custom) {
    val info = listOf(c.name, c.url, listOfNotNull(c.header.takeIf { it.isNotEmpty() }?.let { tr("Header: ", "Заголовок: ") + it }, toolsText(c.tools)).joinToString(" · "),
      c.detail).filter { it.isNotEmpty() }.joinToString("\n")
    confirm(info + "\n\n" + tr("Remove it? The assistant can no longer use its tools.", "Удалить его? Ассистент больше не сможет пользоваться его инструментами."),
      tr("Remove", "Удалить"), R.drawable.baseline_delete_24) {
      SusConnect.call("DELETE", "${Connect.BASE}/custom/${android.net.Uri.encode(c.id)}", null) { r ->
        if (isDestroyed) return@call
        if (SusDemo.isActive) android.util.Log.i("Suslik", "connect custom remove ok=${r.ok()}")
        if (r.ok()) UI.showToast(tr("Removed ${c.name}.", "${c.name} удалён."), Toast.LENGTH_SHORT) else failed(r)
        reload()
      }
    }
  }

  /** A tap on Connect while the server is out of reach: say so, nothing else. */
  protected fun explainOffline() = UI.showToast(tr("You're offline: connect this once your server is back.", "Нет связи с сервером: подключите это, когда он снова будет доступен."), Toast.LENGTH_LONG)

  /** A t.me link: the Telegram app takes it when it is there (https only, as everything this page opens). */
  protected fun openTelegram(url: String) {
    if (!Connect.openable(url)) return
    if (SusDemo.isActive) {
      android.util.Log.i("Suslik", "connect open ${Uri.parse(url).host}${Uri.parse(url).path}")
      return
    }
    openSystem(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
  }
}

/**
 * Settings ▸ Connections (docs/API.md "Connections"): what a server set up from the setup page signs in to or switches
 * on after the fact, without a terminal. Six rows in the contract's order, each with the server's sentence and its
 * state; the sign-ins open their own page, meeting notes and Tailscale are switches (Tailscale then signs in in the
 * browser). A missing key opens its page in Settings ▸ Secrets.
 */
// feature: connect.list
class SusConnectionsController(context: Context, tdlib: Tdlib) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikConnections
  override fun getName(): CharSequence = title()

  companion object {
    fun title() = tr("Connections", "Подключения")
  }

  private var overview: Connect.Overview? = SusConnect.known(context)
  private var problem: String? = null

  override fun onSwitching() = render(signature())

  override fun reload() = SusConnect.load(context(), sync) { o, p ->
    if (isDestroyed) return@load
    if (o != null) {
      overview = o
      problem = null
      settleGoing(o)
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect root: " + o.connections.joinToString(" ") { it.id + "=" + it.state } +
        (o.busyId?.let { " busy=$it" } ?: ""))
    } else {
      problem = p?.message
    }
    render(signature())
    schedule(o?.isMoving() == true || going.isNotEmpty())
  }

  private fun signature(): String = (problem ?: "") + "|" + going + "|" + (overview?.let { o ->
    o.busyId + o.cachedAt + o.connections.joinToString { c -> c.id + c.state + c.detail + c.moduleOn + c.needs + (c.runningLogin()?.state ?: "") + c.accounts.size } +
      moreSignature(o.more)
  } ?: "-")

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val o = overview
    if (o == null) {
      add(note(problem ?: tr("Loading…", "Загрузка…")))
      return@buildList
    }
    add(note(tr("Sign in to the services your assistant works with, and switch extras on. Their keys are in Settings ▸ Secrets.",
      "Войдите в сервисы, с которыми работает ассистент, и включите дополнительные модули. Их ключи — в Настройках ▸ Секреты.")))
    // Telegram and WhatsApp as one choice: what goes into the memory (off until he turns it on).
    if (o.get("telegram")?.history != null || o.get("whatsapp")?.history != null) {
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(valued(R.id.btn_suslikImportHistory, R.drawable.baseline_history_24, SusImportController.title(), SusImportController.summary(o)))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    o.connections.forEachIndexed { i, c ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      add(connectionRow(c))
      if (Connect.offersTailnetSignIn(c) && going[c.id] == null) {
        add(ListItem(ListItem.TYPE_SEPARATOR))
        add(valued(R.id.btn_suslikConnectTailnetSignIn, R.drawable.baseline_open_in_browser_24, tr("Sign in to Tailscale", "Войти в Tailscale"),
          c.runningLogin()?.let { rowLine(c) } ?: tr("Adds this server to your tailnet", "Добавит этот сервер в вашу сеть Tailscale")))
      }
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(if (o.isBusy()) tr("One switch at a time: the others wait until this one is done.", "Переключается по одному: остальные ждут, пока закончится этот.")
      else tr("A row in red needs you: tap it to see what is missing.", "Красная строка ждёт вас: нажмите, чтобы увидеть, чего не хватает.")))
    // feature: connect.list
    // Your connectors: the catalog's and his own in use (state, memory), the ones waiting for his approval, his own MCP
    // servers; the last row adds a service from the catalog. An older server (no `more`): no section.
    o.more?.let { m ->
      add(header(tr("Your connectors", "Ваши подключения")))
      addCard(m.connectors.filter { it.isInUse() }.map { inUseRow(it) } + m.proposals.map { proposalRow(it) } + m.custom.map { customRow(it) } + addServiceRow())
      add(note(tr("Services you connected, your own connectors and MCP servers. Tap one to see it, approve it or disconnect it.",
        "Подключённые сервисы, ваши подключения и MCP-серверы. Нажмите, чтобы открыть, одобрить или отключить.")))
    }
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    if (bindMore(item, view)) return
    val c = item.data as? Connect.Connection
    if (c == null) {
      view.setSuslikIconTile(when (item.id) {
        R.id.btn_suslikConnectTailnetSignIn -> connectTile("tailnet")
        R.id.btn_suslikImportHistory -> IMPORT_TILE
        else -> 0
      })
      view.setDataColorId(0)
      super.bind(item, view, isUpdate)
      return
    }
    bindConnection(item, view, c, isUpdate)
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem ?: return
    if (v.id == R.id.btn_suslikImportHistory) { navigateTo(SusImportController(context(), tdlib)); return }
    if (v.id == R.id.btn_suslikConnectTailnetSignIn) { navigateTo(SusConnectionController(context(), tdlib, "tailnet", start = true)); return }
    if (v.id == R.id.btn_suslikMoreAdd) { navigateTo(SusConnectorsController(context(), tdlib)); return }
    if (openMore(item)) return
    val c = item.data as? Connect.Connection ?: return
    openConnection(c)
  }
}

/**
 * One connection's page: its state, the accounts linked, the keys it still needs, and its sign-in. Gmail and Calendar:
 * a nickname, Google's consent in the browser, the redirect caught on the phone's loopback address. WhatsApp: the
 * backup's Google account and the numbers, then Google's sign-in in the in-app view. Telegram account: the QR code (and
 * the two-step password when asked). Telegram bot: the BotFather token, then a first message to the bot. Tailscale:
 * its sign-in page in the browser. Follows the sign-in every 1.5 s until it is done or failed.
 */
// feature: connect.google
// feature: connect.telegram
// feature: connect.bot
class SusConnectionController(context: Context, tdlib: Tdlib, private val cid: String, private val start: Boolean = false) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikConnection
  override fun getName(): CharSequence = SusConnect.title(cid, cid)
  override fun screenName(): String = "connection-$cid"

  private var conn: Connect.Connection? = SusConnect.overview?.get(cid)
  private var login: Connect.Login? = conn?.login
  private var problem: String? = null
  private var loopback: SusLoopback? = null
  /** The sign-in link opened by itself already (Tailscale's: opened once when it comes). */
  private var opened: String? = null
  private var started = false

  private val label = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikConnectLabel, 0, tr("Nickname: personal, work", "Имя: personal, work"))
    .setStringValue("").setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(16)))
  private val email = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikConnectEmail, 0, tr("Google account of the backup", "Аккаунт Google с резервной копией"))
    .setStringValue("").setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(120)))
  private val numbers = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikConnectNumbers, 0, tr("Your WhatsApp number", "Ваш номер WhatsApp"))
    .setStringValue("").setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(200)))
  private val token = secretRow(R.id.edit_suslikConnectToken, tr("Token from @BotFather", "Токен от @BotFather"), 200)
  private val tokenCheck = valued(R.id.btn_suslikConnectCheck, R.drawable.baseline_info_24, tr("Format", "Формат"))
  private val password = secretRow(R.id.edit_suslikConnectPassword, tr("Cloud password", "Облачный пароль"), 256)
  /** Telegram: open the login link in Telegram as soon as it comes (he tapped Open in Telegram, or Import). */
  private var openWhenLink = false
  /** Telegram: the QR code for another device instead of the link (he asked for it, or Telegram is not on this phone). */
  private var showQr = false
  /** WhatsApp: the email filled in from a linked Google account once (he may change it). */
  private var prefilled = false
  /** WhatsApp: the key was sent; followed quickly until the server has it (the form comes then). */
  private var keySaving = false

  // ---------------------------------------------------------------- loading and following

  override fun reload() {
    val l = login
    if (conn != null && l != null && l.isRunning) followLogin() else loadAll()
  }

  private fun loadAll() = SusConnect.load(context(), sync) { o, p ->
    if (isDestroyed) return@load
    val c = o?.get(cid)
    if (c != null) {
      conn = c
      problem = null
      c.login?.let { login = it }
      if (start && !started && c.runningLogin() == null && c.needs.isEmpty()) {
        started = true
        return@load begin()
      }
    } else if (o == null) {
      problem = p?.message
    }
    show()
  }

  private fun followLogin() = SusConnect.call("GET", "${Connect.BASE}/$cid/login", null) { r ->
    if (isDestroyed) return@call
    val l = if (r.ok()) Connect.login(r.json()) else null
    if (l != null) setLogin(l) else if (r.problem?.code == "no_login") { login = null; loadAll() } else show()
  }

  private fun setLogin(l: Connect.Login) {
    val was = login?.state
    login = l
    if (l.isFinal) {
      loopback?.close()
      loopback = null
      // Done: a toast. A failure stays on the page instead, in red with Start again.
      if (was != l.state && l.state == "done") UI.showToast(l.message.ifEmpty { tr("Connected.", "Подключено.") }, Toast.LENGTH_SHORT)
      loadAll() // the connection's state and accounts after it
      return
    }
    // feature: connect.telegram
    if (cid == "telegram" && l.state == "qr" && l.link.isNotEmpty() && openWhenLink) {
      openWhenLink = false
      openLoginLink(l.link)
    }
    if (cid == "tailnet" && l.state == "open_url" && l.url.isNotEmpty() && opened != l.url) {
      opened = l.url
      openLink(l.url)
    }
    show()
  }

  private fun show() {
    val c = conn
    val l = login
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect $cid: state=${c?.state} login=${l?.state ?: "none"} accounts=${c?.accounts?.size ?: 0}" +
      (l?.qr?.let { " qr=${it.size}" } ?: ""))
    if (SusDemo.isActive && c?.history != null) android.util.Log.i("Suslik", "connect $cid history: ${c.history.state}")
    render(listOf(problem, showQr, keySaving, c?.history?.state, c?.history?.message, c?.state, c?.detail, c?.needs, c?.moduleOn, c?.accounts?.joinToString { it.label + it.email }, l?.state, l?.message, l?.url, l?.hint,
      l?.qr?.joinToString("") { r -> r.joinToString("") { if (it) "1" else "0" } }.hashCode()).joinToString("|"))
    if (c != null && c.needs.isEmpty()) keySaving = false
    schedule(l?.isRunning == true || c?.state == "switching" || keySaving || c?.history?.state.let { it == "connecting" || it == "importing" })
  }

  // ---------------------------------------------------------------- rows

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val c = conn
    if (c == null) {
      add(note(problem ?: tr("Loading…", "Загрузка…")))
      return@buildList
    }
    add(note(blurb(c)))
    val l = login?.takeIf { it.isRunning }
    // A sign-in running: the card says what it waits for (the server's detail is from before it, "Paste the token…").
    val tone = if (l != null) Connect.Tone.MOVING else Connect.tone(c)
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(multi(R.id.btn_suslikConnectStatus, when (tone) {
      Connect.Tone.CONNECTED -> R.drawable.baseline_check_circle_24
      Connect.Tone.NEEDS_KEYS, Connect.Tone.FAILED -> R.drawable.baseline_error_24
      Connect.Tone.MOVING -> R.drawable.baseline_sync_24
      else -> connectIcon(cid)
    }, tr("Status", "Состояние"), l?.let { loginLine(cid, it, short = true) } ?: rowLine(c), red = tone == Connect.Tone.NEEDS_KEYS || tone == Connect.Tone.FAILED))
    c.accounts.forEach { a ->
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(valued(0, R.drawable.baseline_account_circle_24, a.email.ifEmpty { a.label }, when (cid) {
        "google" -> tr("nickname ", "имя ") + a.label
        "whatsapp" -> tr("the backup's Google account", "аккаунт Google с резервной копией")
        "telegram" -> tr("signed in", "вход выполнен")
        "bot" -> tr("your bot", "ваш бот")
        else -> a.label
      }))
    }
    // Telegram, WhatsApp: the history import (off until he connects it; then importing, then done).
    c.history?.let { h ->
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(valued(R.id.btn_suslikConnectHistory, R.drawable.baseline_history_24, tr("History", "История"), historyLine(h)))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    // A sign-in that failed: the reason as the server (Telegram) gives it, first and in red, with Start again.
    if (c.needs.isEmpty()) Connect.failure(login)?.let { why ->
      add(header(tr("The sign-in did not work", "Вход не удался")))
      card(multi(R.id.btn_suslikConnectFailure, R.drawable.baseline_error_24, tr("Last sign-in", "Последний вход"),
        why.ifEmpty { tr("Something went wrong. Start again.", "Что-то пошло не так. Начните заново.") }, red = true),
        action(R.id.btn_suslikConnectRetry, R.drawable.baseline_refresh_24, tr("Start again", "Начать заново")))
    }

    // feature: connect.whatsapp
    if (cid == "whatsapp" && c.needs == listOf(WHATSAPP_KEY)) {
      addWhatsappKey(c)
      return@buildList
    }
    if (c.needs.isNotEmpty()) {
      add(header(tr("Set these keys first", "Сначала задайте эти ключи")))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      c.needs.forEachIndexed { i, k ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        // The key's name in words ("Set the WhatsApp backup key…"); the variable name is only the link to its page.
        add(valued(R.id.btn_suslikConnectKey, R.drawable.baseline_vpn_key_24, keySetText(c, k), tr("Not set yet", "Ещё не задан")).setData(k)
          .setTextColorId(ColorId.textNegative))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      add(note(tr("Keys live in Settings ▸ Secrets. Once they are set, come back here to connect.",
        "Ключи хранятся в Настройках ▸ Секреты. Когда они заданы, вернитесь сюда, чтобы подключить.")))
      return@buildList
    }
    if (l != null) addLogin(c, l) else addForm(c)
  }

  private fun blurb(c: Connect.Connection): String = when (cid) {
    "google" -> tr("The assistant reads and writes your mail and calendar, in each Google account you link.",
      "Ассистент читает и пишет вашу почту и календарь — в каждом привязанном аккаунте Google.")
    // The two history sources: the server's opt-in sentence, as is.
    "whatsapp" -> c.blurb.ifEmpty { tr("Import your WhatsApp chats from your Google Drive backup into Suslik's memory.",
      "Импорт чатов WhatsApp из резервной копии на Google Диске в память Суслика.") }
    "telegram" -> c.blurb.ifEmpty { tr("Import your Telegram chats into Suslik's memory.", "Импорт чатов Telegram в память Суслика.") }
    "bot" -> tr("Write to the assistant from Telegram: your own bot, made with @BotFather in a minute.",
      "Пишите ассистенту из Telegram: ваш собственный бот, создаётся через @BotFather за минуту.")
    "tailnet" -> tr("Reach your server from your own devices through Tailscale, without opening it to the internet.",
      "Заходите на сервер со своих устройств через Tailscale, не открывая его в интернет.")
    "meetings" -> tr("Transcribes the recordings the app uploads and writes meeting notes.",
      "Расшифровывает записи, которые загружает приложение, и пишет заметки встреч.")
    else -> c.blurb
  }

  private fun MutableList<ListItem>.card(vararg rows: ListItem) {
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    rows.forEachIndexed { i, r ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      add(r)
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }

  private fun cancelRow() = action(R.id.btn_suslikConnectCancel, R.drawable.baseline_cancel_24, tr("Cancel the sign-in", "Отменить вход"), red = true)

  /** A sign-in running: what it waits for, and Cancel. */
  private fun MutableList<ListItem>.addLogin(c: Connect.Connection, l: Connect.Login) {
    when (l.state) {
      // feature: connect.telegram
      // The login link opened in Telegram on this phone (Telegram asks "Log in to a new device?"); the QR code only
      // for another device.
      "qr" -> if (showQr || l.link.isEmpty()) {
        add(header(tr("Scan on another device", "Отсканируйте на другом устройстве")))
        card(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikConnectQr).setData(l.qr))
        add(note(tr("In Telegram on your other phone or computer: Settings ▸ Devices ▸ Link Desktop Device, then point the camera at this code. A new code comes by itself every 30 seconds.",
          "В Telegram на другом телефоне или компьютере: Настройки ▸ Устройства ▸ Подключить устройство, затем наведите камеру на этот код. Новый код появляется сам каждые 30 секунд.")))
        if (l.link.isNotEmpty()) card(action(R.id.btn_suslikConnectOpen, R.drawable.baseline_send_24, tr("Open in Telegram on this phone", "Открыть в Telegram на этом телефоне")), cancelRow())
        else card(cancelRow())
      } else {
        card(multi(0, R.drawable.baseline_sync_24, tr("Waiting for Telegram", "Ждём Telegram"),
          tr("In Telegram, tap Yes on “Log in to a new device?”. Suslik finishes by itself.", "В Telegram нажмите «Да» в окне «Войти на новом устройстве?». Суслик закончит сам.")),
          action(R.id.btn_suslikConnectOpen, R.drawable.baseline_send_24, tr("Open in Telegram", "Открыть в Telegram")), cancelRow())
        card(action(R.id.btn_suslikConnectQrInstead, R.drawable.xt3000_baseline_qrcode_scan_24, tr("Show QR code for another device", "QR-код для другого устройства")))
      }
      // The one thing the app asks: the account's cloud password, once, here.
      "password" -> {
        add(header(tr("Cloud password", "Облачный пароль")))
        card(password)
        add(note(l.message.ifEmpty { tr("Your Telegram account has a cloud password. Enter it here to finish signing in.",
          "У вашего аккаунта Telegram есть облачный пароль. Введите его здесь, чтобы завершить вход.") } +
          (l.hint.takeIf { it.isNotEmpty() }?.let { tr(" Hint: ", " Подсказка: ") + it } ?: "")))
        card(action(R.id.btn_suslikConnectSend, R.drawable.baseline_check_24, tr("Send the password", "Отправить пароль")), cancelRow())
      }
      "open_url" -> {
        val again = when (cid) {
          "whatsapp" -> tr("Open Google's sign-in again", "Снова открыть вход в Google")
          "tailnet" -> tr("Open Tailscale's page again", "Снова открыть страницу Tailscale")
          else -> tr("Open Google's page again", "Снова открыть страницу Google")
        }
        card(multi(0, R.drawable.baseline_schedule_24, tr("Waiting for you", "Ждёт вас"), l.message.ifEmpty { tr("Finish the sign-in on the page that opened.", "Завершите вход на открывшейся странице.") }),
          action(R.id.btn_suslikConnectOpen, R.drawable.baseline_open_in_browser_24, again), cancelRow())
      }
      else -> { // starting, waiting
        val rows = mutableListOf(multi(0, R.drawable.baseline_sync_24, if (l.state == "starting") tr("Starting", "Запуск") else tr("Waiting", "Ожидание"),
          l.message.ifEmpty { tr("A moment…", "Минуту…") }))
        // feature: connect.bot
        if (cid == "bot" && l.url.isNotEmpty()) rows.add(valued(R.id.btn_suslikConnectOpen, R.drawable.baseline_send_24,
          l.url.removePrefix("https://"), tr("Open your bot in Telegram", "Открыть бота в Telegram")))
        rows.add(cancelRow())
        card(*rows.toTypedArray())
        if (cid == "bot" && l.url.isNotEmpty()) add(note(tr("Send your bot any message from your own Telegram account: the first one tells it you are its owner.",
          "Отправьте боту любое сообщение со своего аккаунта Telegram: первое сообщение скажет ему, что вы владелец.")))
      }
    }
  }

  /** Nothing running: what starts the sign-in. */
  private fun MutableList<ListItem>.addForm(c: Connect.Connection) {
    when (cid) {
      "google" -> {
        add(header(if (c.accounts.isEmpty()) tr("Connect a Google account", "Привязать аккаунт Google") else tr("Another account", "Ещё один аккаунт")))
        card(label)
        add(note(tr("A short nickname for the account (a–z, 0–9, _), not the email: you choose the account on Google's page.",
          "Короткое имя для аккаунта (a–z, 0–9, _), не почта: аккаунт вы выберете на странице Google.")))
        card(action(R.id.btn_suslikConnectStart, R.drawable.baseline_open_in_browser_24, tr("Continue with Google", "Продолжить с Google")))
        add(note(tr("Google's page opens in your browser. Once you allow access, Suslik finishes by itself.",
          "Страница Google откроется в браузере. Когда вы разрешите доступ, Суслик закончит сам.")))
        // feature: connect.google_setup
        card(action(R.id.btn_suslikConnectGuide, R.drawable.baseline_playlist_add_check_24, tr("Guided setup and check", "Пошаговая настройка и проверка")))
        add(note(tr("Step by step: your Google app, what Suslik may read, more accounts, and a check that Gmail, Calendar and Contacts answer.",
          "По шагам: ваше приложение Google, что Суслику можно читать, ещё аккаунты и проверка, что Gmail, Календарь и Контакты отвечают.")))
      }
      "whatsapp" -> {
        if (!prefilled && email.stringValue.isEmpty()) {
          prefilled = true
          knownGoogleEmail()?.let { email.setStringValue(it) }
        }
        add(header(tr("Your WhatsApp backup", "Резервная копия WhatsApp")))
        card(email, numbers)
        add(note(tr("The Google account WhatsApp backs up to (WhatsApp ▸ Settings ▸ Chats ▸ Chat backup), and your WhatsApp number with the country code.",
          "Аккаунт Google, в который WhatsApp сохраняет копию (WhatsApp ▸ Настройки ▸ Чаты ▸ Резервная копия), и ваш номер WhatsApp с кодом страны.")))
        card(action(R.id.btn_suslikConnectStart, R.drawable.baseline_lock_24, tr("Continue to Google's sign-in", "Перейти ко входу в Google")))
        add(note(tr("Google's sign-in opens here in the app, in a window that keeps nothing: what it gives goes to your server once and is wiped.",
          "Вход в Google откроется здесь, в окне, которое ничего не хранит: полученное уходит на ваш сервер один раз и стирается.")))
      }
      // feature: connect.telegram
      "telegram" -> {
        card(action(R.id.btn_suslikConnectStart, R.drawable.baseline_send_24,
          if (c.state == "connected") tr("Sign in again in Telegram", "Войти заново через Telegram") else tr("Open in Telegram", "Открыть в Telegram")))
        add(note(tr("Telegram asks “Log in to a new device?”: tap Yes. Your history starts importing right after. Nothing is sent from your account.",
          "Telegram спросит «Войти на новом устройстве?»: нажмите «Да». Импорт истории начнётся сразу. От вашего имени ничего не отправляется.")))
        card(action(R.id.btn_suslikConnectQrInstead, R.drawable.xt3000_baseline_qrcode_scan_24, tr("Show QR code for another device", "QR-код для другого устройства")))
      }
      "bot" -> {
        add(header(tr("Token from @BotFather", "Токен от @BotFather")))
        tokenCheck.setStringValue(tokenText())
        card(token, tokenCheck)
        add(note(tr("In Telegram, open @BotFather, send /newbot, choose a name, and copy the token it gives you.",
          "В Telegram откройте @BotFather, отправьте /newbot, выберите имя и скопируйте токен, который он пришлёт.")))
        card(action(R.id.btn_suslikConnectBotFather, R.drawable.baseline_send_24, tr("Open @BotFather", "Открыть @BotFather")),
          action(R.id.btn_suslikConnectStart, R.drawable.baseline_check_24, if (c.state == "connected") tr("Use this token instead", "Заменить токен") else tr("Connect the bot", "Подключить бота")))
      }
      "tailnet" -> if (c.moduleOn) {
        card(action(R.id.btn_suslikConnectStart, R.drawable.baseline_open_in_browser_24,
          if (c.state == "connected") tr("Sign in again", "Войти заново") else tr("Sign in to Tailscale", "Войти в Tailscale")))
        add(note(tr("Tailscale's page opens in your browser: sign in with the account of your tailnet.",
          "Страница Tailscale откроется в браузере: войдите аккаунтом вашей сети.")))
      } else add(note(tr("Switch Tailscale on in Connections first.", "Сначала включите Tailscale в Подключениях.")))
      else -> {}
    }
  }

  /**
   * WhatsApp's backup key, the one key this page asks for itself: where WhatsApp shows it, and Paste (the digits of
   * whatever was copied: spaces, dashes and line breaks are fine). Saved as the WhatsApp backup key with the phone's
   * confirmation, as on its Secrets page; then the form comes.
   */
  // feature: connect.whatsapp
  private fun MutableList<ListItem>.addWhatsappKey(c: Connect.Connection) {
    add(header(tr("Your backup's 64-digit key", "64-значный ключ резервной копии")))
    // The phone-side steps, numbered (the setup step's Connect lands here too).
    add(note(tr("1. In WhatsApp: Settings ▸ Chats ▸ Chat backup ▸ End-to-end encrypted backup ▸ Turn on ▸ “Use 64-digit encryption key instead”.\n" +
        "2. Copy the key, keep a copy somewhere safe, and tap Back up.\n" +
        "3. Come back here and paste the key.\n" +
        "4. Sign in to the Google account the backup goes to.",
      "1. В WhatsApp: Настройки ▸ Чаты ▸ Резервная копия ▸ Сквозное шифрование ▸ Включить ▸ «Использовать 64-значный ключ».\n" +
        "2. Скопируйте ключ, сохраните его копию в надёжном месте и нажмите «Создать копию».\n" +
        "3. Вернитесь сюда и вставьте ключ.\n" +
        "4. Войдите в аккаунт Google, куда сохраняется копия.")))
    if (keySaving) card(multi(0, R.drawable.baseline_sync_24, tr("Saving", "Сохранение"), tr("Saving the key on your server…", "Ключ сохраняется на сервере…")))
    else card(action(R.id.btn_suslikConnectPasteKey, R.drawable.baseline_content_paste_24, tr("Paste the key", "Вставить ключ")))
    add(note(tr("Only the digits are kept: spaces, dashes and line breaks are fine. The key goes to your server and is not shown again.",
      "Сохраняются только цифры: пробелы, дефисы и переносы не мешают. Ключ уходит на ваш сервер и больше не показывается.")))
  }

  private fun pasteKey() {
    val clip = context().getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    val text = clip.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context())?.toString().orEmpty()
    val digits = Connect.whatsappKey(text)
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect whatsapp paste: digits=${Connect.digitCount(text)} ok=${digits.isNotEmpty()}")
    if (digits.isEmpty()) return UI.showToast(if (Connect.digitCount(text) == 0) tr("Copy the key in WhatsApp first, then paste it here.", "Сначала скопируйте ключ в WhatsApp, потом вставьте сюда.")
      else tr("The clipboard has ${Connect.digitCount(text)} digits; the key has 64. Copy it again in WhatsApp.", "В буфере ${Connect.digitCount(text)} цифр, а в ключе 64. Скопируйте его в WhatsApp ещё раз."), Toast.LENGTH_LONG)
    // Off the clipboard once taken (Android 9+): the key is not left for other apps.
    if (android.os.Build.VERSION.SDK_INT >= 28) runCatching { clip.clearPrimaryClip() }
    val name = keyName(WHATSAPP_KEY)
    me.jagajaga.suslik.secure.SusSecrets.send(this, "secret.set", JSONObject().put("key", WHATSAPP_KEY).put("value", digits),
      tr("Save the $name", "Сохранить «$name»")) { change ->
      if (isDestroyed) return@send
      keySaving = change != null && change.ok()
      loadAll()
    }
  }

  /** A Google account's email he linked already (Gmail and Calendar, or the backup's), to fill in for the backup. */
  private fun knownGoogleEmail(): String? {
    val o = SusConnect.overview ?: return null
    return (o.get("whatsapp")?.accounts.orEmpty() + o.get("google")?.accounts.orEmpty()).map { it.email }.firstOrNull { Connect.emailOk(it) }
  }

  /**
   * Telegram's login link (tg://login?token=…) in Telegram on this phone: it asks "Log in to a new device?". Without
   * Telegram here, the QR code for another device instead. The link is a secret: never logged.
   */
  // feature: connect.telegram
  private fun openLoginLink(link: String) {
    if (!Connect.telegramLoginLink(link)) return
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link))
    val resolves = intent.resolveActivity(context().packageManager) != null
    if (SusDemo.isActive) {
      android.util.Log.i("Suslik", "connect telegram opens: tg://login intent=VIEW resolves=$resolves")
      return
    }
    try {
      context().startActivity(intent)
    } catch (e: android.content.ActivityNotFoundException) {
      UI.showToast(tr("Telegram is not on this phone: scan the QR code with Telegram on another device.", "Telegram нет на этом телефоне: отсканируйте QR-код в Telegram на другом устройстве."), Toast.LENGTH_LONG)
      showQr = true
      show()
    }
  }

  private fun tokenText(): String {
    val typed = Connect.botToken(draft.peek(fieldName(token)))
    return when {
      typed.isEmpty() -> tr("digits, a colon, then 30 or more letters", "цифры, двоеточие, затем 30 и больше символов")
      Connect.botTokenOk(typed) -> tr("Looks right", "Похоже на правильный")
      else -> tr("Not a token from @BotFather yet: digits, a colon, then 30 or more letters", "Пока не похоже на токен @BotFather: цифры, двоеточие, затем 30 и больше символов")
    }
  }

  override fun onText(id: Int, item: ListItem, text: String) {
    super.onText(id, item, text)
    if (id == token.id) checkToken()
  }

  /** The line under the token field, as he types (the check's verdict, never the token). */
  private fun checkToken() {
    val typed = Connect.botToken(draft.peek(fieldName(token)))
    tokenCheck.setStringValue(tokenText())
    tokenCheck.setTextColorId(if (typed.isNotEmpty() && !Connect.botTokenOk(typed)) ColorId.textNegative else ColorId.NONE)
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect token check: " + when {
      typed.isEmpty() -> "empty"
      Connect.botTokenOk(typed) -> "ok"
      else -> "bad"
    })
    // Called also while the list binds the field: the row is refreshed after that layout, not inside it.
    getRecyclerView().post { if (ready) refresh(tokenCheck.id) }
  }

  override fun editRow(item: ListItem, edit: MaterialEditTextGroup) {
    super.editRow(item, edit)
    when (item.id) {
      // No suggestions or capitals, in the page's own font (a visible-password field would be monospace).
      R.id.edit_suslikConnectLabel -> edit.editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
      R.id.edit_suslikConnectEmail -> edit.editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
      R.id.edit_suslikConnectNumbers -> edit.editText.inputType = InputType.TYPE_CLASS_PHONE
    }
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setSuslikIconTile(if (item.id == R.id.btn_suslikConnectStatus) connectTile(cid) else 0)
    if (item.id == tokenCheck.id) {
      view.setData(item.stringValue)
      return
    }
    super.bind(item, view, isUpdate)
  }

  // ---------------------------------------------------------------- the QR code

  // feature: connect.telegram
  override fun createRow(): View = FrameLayout(context()).apply {
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    setPadding(0, Screen.dp(20f), 0, Screen.dp(20f))
    addView(ImageView(context).apply {
      scaleType = ImageView.ScaleType.CENTER // the bitmap is drawn at its own pixels: whole modules, no smoothing
      contentDescription = tr("QR code to link your Telegram account", "QR-код для подключения аккаунта Telegram")
    }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
  }

  override fun bindRow(item: ListItem, view: View) {
    val m = item.data as? Array<*> ?: return
    @Suppress("UNCHECKED_CAST") val modules = m as Array<BooleanArray>
    val image = (view as ViewGroup).getChildAt(0) as ImageView
    val width = getRecyclerView().measuredWidth.takeIf { it > 0 } ?: Screen.currentWidth()
    // Most of the card's width, at most 300 dp: whole pixels per module.
    val room = minOf(width - Screen.dp(96f), Screen.dp(300f))
    val scale = Connect.qrScale(modules.size, room)
    val side = Connect.qrSide(modules.size, scale)
    val bitmap = Bitmap.createBitmap(Connect.qrPixels(modules, scale), side, side, Bitmap.Config.ARGB_8888)
    bitmap.density = view.resources.displayMetrics.densityDpi // drawn 1:1, never rescaled for the density
    image.setImageBitmap(bitmap)
    if (SusDemo.isActive) image.post {
      android.util.Log.i("Suslik", "connect qr: modules=${modules.size} scale=$scale side=$side view=${image.width}x${image.height} " +
        if (image.width == side && image.height == side) "exact" else "scaled")
    }
  }

  // ---------------------------------------------------------------- actions

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikConnectKey -> ((v.tag as? ListItem)?.data as? String)?.let { navigateTo(SusSecretKeyController(context(), tdlib, it)) }
      R.id.btn_suslikConnectStart -> begin()
      R.id.btn_suslikConnectCancel -> cancel()
      R.id.btn_suslikConnectSend -> sendPassword()
      R.id.btn_suslikConnectOpen -> if (cid == "telegram") login?.link?.takeIf { it.isNotEmpty() }?.let { showQr = false; show(); openLoginLink(it) }
        else login?.url?.takeIf { it.isNotEmpty() }?.let { if (cid == "bot") openTelegram(it) else openLink(it) }
      R.id.btn_suslikConnectQrInstead -> { showQr = true; if (login?.state == "qr") show() else telegram(open = false) }
      R.id.btn_suslikConnectRetry -> begin()
      R.id.btn_suslikConnectPasteKey -> pasteKey()
      R.id.btn_suslikConnectBotFather -> openTelegram("https://t.me/BotFather")
      R.id.btn_suslikConnectGuide -> SusGoogleSetup.open(this) { loadAll() }
    }
  }

  private fun post(path: String, body: JSONObject, then: (Connect.Login) -> Unit = {}) = SusConnect.call("POST", path, body) { r ->
    if (isDestroyed) return@call
    val l = if (r.ok()) Connect.login(r.json()) else null
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect answer ${path.removePrefix(Connect.BASE + "/")} ${l?.state ?: r.problem?.code}")
    if (l == null) {
      failed(r)
      loopback?.close()
      loopback = null
      if (r.problem?.code == "needs_keys" || r.problem?.code == "wrong_state") loadAll()
      return@call
    }
    then(l)
    setLogin(l)
  }

  /** Starts this connection's sign-in. */
  private fun begin() {
    when (cid) {
      "google" -> google()
      "whatsapp" -> whatsapp()
      "bot" -> bot()
      "telegram" -> telegram(open = !showQr)
      "tailnet" -> post("${Connect.BASE}/$cid/login", JSONObject())
    }
  }

  // feature: connect.google
  private fun google() {
    val nick = Connect.label(label.stringValue)
    if (!Connect.labelOk(nick)) return UI.showToast(tr("A nickname is a–z, 0–9 and _, up to 16, starting with a letter: personal, work.",
      "Имя — это a–z, 0–9 и _, до 16 символов, с буквы: personal, work."), Toast.LENGTH_LONG)
    loopback?.close()
    val lb = runCatching { SusLoopback { r -> onRedirect(r) } }.getOrElse {
      return UI.showToast(tr("The phone did not let Suslik listen for Google's answer.", "Телефон не дал Суслику дождаться ответа Google."), Toast.LENGTH_LONG)
    }
    loopback = lb
    post("${Connect.BASE}/google/login", JSONObject().put("label", nick).put("redirectUri", lb.redirectUri)) { l ->
      if (l.state != "open_url" || l.url.isEmpty()) return@post
      lb.expect(Connect.query(l.url, "state"))
      opened = l.url
      openLink(l.url)
    }
  }

  /** Google's answer on the loopback address: the code goes to the server with its state; an error ends the sign-in. */
  private fun onRedirect(r: Connect.Redirect) {
    loopback = null
    if (isDestroyed) return
    if (r.kind == Connect.Redirect.Kind.CODE) {
      post("${Connect.BASE}/google/code", JSONObject().put("state", r.state).put("code", r.value))
    } else {
      UI.showToast(tr("Google did not give access", "Google не дал доступ") + if (r.value.isNotEmpty()) " (${r.value})" else "", Toast.LENGTH_LONG)
      cancel()
    }
  }

  // feature: connect.whatsapp
  private fun whatsapp() {
    val mail = email.stringValue.trim()
    val nums = Connect.numbers(numbers.stringValue)
    if (!Connect.emailOk(mail)) return UI.showToast(tr("Enter the Google account's email address.", "Введите адрес аккаунта Google."), Toast.LENGTH_LONG)
    if (!Connect.numbersOk(nums)) return UI.showToast(tr("Enter your WhatsApp number with the country code, e.g. +44 7700 900123.",
      "Введите номер WhatsApp с кодом страны, например +7 912 000-00-00."), Toast.LENGTH_LONG)
    post("${Connect.BASE}/whatsapp/login", JSONObject().put("email", mail).put("numbers", nums)) { l ->
      if (l.state == "open_url" && l.url.isNotEmpty()) openLink(l.url)
    }
  }

  /** The Google cookie the in-app sign-in found: to the server, once. */
  private fun sendToken(value: String) {
    if (isDestroyed) return
    post("${Connect.BASE}/whatsapp/token", JSONObject().put("token", value))
  }

  // feature: connect.bot
  private fun bot() {
    if (!Connect.botTokenOk(Connect.botToken(draft.peek(fieldName(token))))) return UI.showToast(tokenText(), Toast.LENGTH_LONG)
    // Taken and blanked now: the token lives only in the request from here on.
    val typed = Connect.botToken(takeTyped(token)[token].orEmpty())
    checkToken()
    post("${Connect.BASE}/bot/login", JSONObject().put("token", typed))
  }

  // feature: connect.telegram
  /** Telegram's sign-in: its login link comes with the QR code; [open]: straight into Telegram with it. */
  private fun telegram(open: Boolean) {
    openWhenLink = open
    post("${Connect.BASE}/telegram/login", JSONObject())
  }

  private fun sendPassword() {
    if (draft.peek(fieldName(password)).isEmpty()) return UI.showToast(tr("Enter the password first.", "Сначала введите пароль."), Toast.LENGTH_SHORT)
    val typed = takeTyped(password)[password].orEmpty()
    post("${Connect.BASE}/telegram/password", JSONObject().put("password", typed))
  }

  private fun cancel() {
    loopback?.close()
    loopback = null
    SusConnect.call("DELETE", "${Connect.BASE}/$cid/login", null) { r ->
      if (isDestroyed) return@call
      Connect.login(r.json())?.let { setLogin(it) } ?: loadAll()
    }
  }

  /** A sign-in page: WhatsApp's in the in-app view, the others in the browser. The demo has no network: it plays the page. */
  private fun openLink(url: String) {
    if (!Connect.openable(url)) return
    val u = Uri.parse(url)
    if (SusDemo.isActive) {
      android.util.Log.i("Suslik", "connect browser ${u.host}${u.path}")
      when (cid) {
        "google" -> loopback?.let { lb -> demoBrowser(lb.redirectUri + "?state=" + Uri.encode(Connect.query(url, "state")) + "&code=4%2Fdemo-code&scope=email") }
        "whatsapp" -> sendToken("demo-oauth-token")
      }
      return
    }
    if (cid == "whatsapp") { navigateTo(SusGoogleWebSignIn(context(), tdlib).apply { setArguments(SusGoogleWebSignIn.Args(url) { t -> sendToken(t) }) }); return }
    openBrowser(url)
  }

  /** The demo's browser after Google's consent: a real request to the loopback listener, as Chrome would make. */
  private fun demoBrowser(redirect: String) = Thread({
    runCatching {
      Thread.sleep(800)
      // A plain socket, as the browser's request is plain HTTP to the phone itself (the app's own HTTP stack refuses cleartext).
      val u = Uri.parse(redirect)
      val status = java.net.Socket("127.0.0.1", u.port).use { sock ->
        sock.soTimeout = 3000
        sock.getOutputStream().write("GET /?${u.encodedQuery} HTTP/1.1\r\nHost: 127.0.0.1:${u.port}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
        sock.getInputStream().bufferedReader(Charsets.ISO_8859_1).readLine().orEmpty().split(' ').getOrNull(1).orEmpty()
      }
      UI.post { android.util.Log.i("Suslik", "connect loopback answered $status") }
    }
  }, "sus-demo-browser").start()

  /** suslik://settings/demo-connect-fill: test values in the open form (adb typing drops characters). */
  fun fillDemo(): Boolean {
    when (cid) {
      "google" -> setField(label, "work")
      "whatsapp" -> { if (email.stringValue.isEmpty()) setField(email, "adrian.backup@example.com"); setField(numbers, "+44 7700 900123") }
      "bot" -> fillTyped(token, "123456789:AAHEXAMPLE0123456789abcdefEXAMPLE") // a fake token of the right shape
      "telegram" -> fillTyped(password, "demo-password")
      else -> return false
    }
    if (cid == "bot") checkToken()
    return true
  }

  companion object {
    const val WHATSAPP_KEY = "WHATSAPP_DECRYPTION_KEY"
  }

  override fun destroy() {
    loopback?.close()
    loopback = null
    super.destroy()
  }
}
