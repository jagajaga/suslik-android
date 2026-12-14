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
import me.jagajaga.suslik.cache.SusNet
import me.jagajaga.suslik.core.AddonChat
import me.jagajaga.suslik.core.Addons
import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.core.ExtensionSheet
import me.jagajaga.suslik.core.Extensions
import me.jagajaga.suslik.core.GoogleSetup
import me.jagajaga.suslik.core.SecretsClient
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.graphs.askInNewChat
import me.jagajaga.suslik.secure.SusSecretKeyController
import me.jagajaga.suslik.secure.SusSecretsPage
import me.jagajaga.suslik.secure.action
import me.jagajaga.suslik.secure.bindCheckRow
import me.jagajaga.suslik.secure.checkRow
import me.jagajaga.suslik.secure.header
import me.jagajaga.suslik.secure.keyName
import me.jagajaga.suslik.secure.moment
import me.jagajaga.suslik.secure.multi
import me.jagajaga.suslik.secure.note
import me.jagajaga.suslik.secure.valued
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addCard
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.core.Lang
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.telegram.TdlibUi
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
    "connecting" -> "Connecting"
    "importing" -> "Importing"
    // the history import is a backup of the chats; what is in memory is the Memory page's (a source's state)
    "done" -> "Backed up; new messages are added as they come"
    "failed" -> "Backup stopped; it tries again tomorrow"
    "off" -> "Not backed up: its history import is off"
    else -> "Not backed up yet"
  }
}

/** "Set the WhatsApp backup key…": a missing key's button, by its label (Connect.needLabel), never its variable name. */
internal fun keySetText(c: Connect.Connection, key: String): String {
  val label = Connect.needLabel(c, key, me.jagajaga.suslik.secure.SusSecrets.overview)
  return "Set the $label…"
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
  "qr" -> "Waiting for you to confirm in Telegram"
  "password" -> "Waiting for the cloud password"
  "open_url" -> "Waiting for the sign-in"
  "waiting" -> if (cid == "bot" && l.url.isNotEmpty()) "Waiting for your first message to the bot"
    else if (short) "Signing in…" else l.message.ifEmpty { "Signing in…" }
  else -> if (short) "Signing in…" else l.message.ifEmpty { "Signing in…" }
}

/** The row's line: the server's sentence, or what a running sign-in is doing. */
private fun rowLine(c: Connect.Connection): String {
  val l = c.runningLogin()
  if (l != null) return loginLine(c.id, l, short = false)
  c.history?.takeIf { it.state == "importing" }?.let { return historyLine(it) }
  return c.detail.ifEmpty {
    when (c.state) {
      "connected" -> "Connected"
      "needs_keys" -> "Needs keys"
      "switching" -> "Switching…"
      "ready" -> "Not signed in yet"
      "failed" -> "Failed"
      else -> "Off"
    }
  }
}

/** The QR code's row (a TYPE_CUSTOM_SINGLE row): the code centred in the card, drawn by [bindQrRow]. */
internal fun qrRowView(context: Context, described: String): View = FrameLayout(context).apply {
  layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
  setPadding(0, Screen.dp(20f), 0, Screen.dp(20f))
  addView(ImageView(context).apply {
    scaleType = ImageView.ScaleType.CENTER // the bitmap is drawn at its own pixels: whole modules, no smoothing
    contentDescription = described
  }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
}

/** Draws [modules] into a [qrRowView]: most of the card's width ([listWidth]), at most 300 dp, whole pixels per module. */
internal fun bindQrRow(view: View, modules: Array<BooleanArray>, listWidth: Int) {
  val image = (view as ViewGroup).getChildAt(0) as ImageView
  val width = listWidth.takeIf { it > 0 } ?: Screen.currentWidth()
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
    UI.showToast(r.problem?.message ?: "Something went wrong.", Toast.LENGTH_LONG)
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
      switching != null && c.state != "switching" -> if (switching) "Switching on…" else "Switching off…"
      // The server's sentence names the key and where to set it, more than a row's one line holds: the row opens it.
      c.needs.isNotEmpty() && c.runningLogin() == null -> if (c.needs.size == 1) "Needs a key · tap to set it"
        else "Needs ${c.needs.size} keys · tap to set them"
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
    if (o != null && o.isBusy() && o.busyId != c.id) return UI.showToast(o.busyMessage ?: "Another switch is running.", Toast.LENGTH_SHORT)
    val to = !c.moduleOn
    if (to) switch(c, true)
    else confirm(if (c.id == "tailnet") "Switch Tailscale off? Devices that reach this server through your tailnet lose it."
      else "Switch meeting notes off? New recordings are no longer transcribed.",
      "Switch off", R.drawable.baseline_cancel_24) { switch(c, false) }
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

  /** What a page that lists services says when the server is out of reach ([reachRows]); a page about one says ROW_OFFLINE. */
  protected fun offlineLine(): String = "You're offline or your server is out of reach. You can connect these later in Settings ▸ Connections."

  /** "As of 14:02": when the copy on screen came from the server. */
  protected fun asOf(at: Long): String = "As of " + moment(context(), at / 1000)

  /**
   * Under the page's first line while what is drawn is not confirmed by the server: "Checking with your server…" (the
   * phone's copy, from when), or, out of reach, the offline line and Try again.
   */
  protected fun MutableList<ListItem>.reachRows(o: Connect.Overview?, answered: Boolean) {
    when {
      unreachable != null -> {
        add(note(offlineLine() + (o?.takeIf { it.isCached() }?.let { " " + asOf(it.cachedAt) + "." } ?: "")).setTextColorId(ColorId.textNegative))
        addCard(listOf(action(R.id.btn_suslikConnectRetry, R.drawable.baseline_refresh_24, "Try again")))
      }
      !answered -> add(note("Checking with your server…" + (o?.takeIf { it.isCached() }?.let { " " + asOf(it.cachedAt) + "." } ?: "")))
    }
  }

  /** A tap on something that needs the server before it answered: out of reach (say so), or still checking. */
  protected fun notYet() = if (unreachable != null) explainOffline()
    else UI.showToast("One moment: checking with your server.", Toast.LENGTH_SHORT)

  // ---------------------------------------------------------------- your connectors' rows (SusConnectors.kt draws them)

  /** Binds a Your connectors or catalog row (a connector, a proposal, his own server, "Your own MCP server", "Ask Suslik"); false for others. */
  protected fun bindMore(item: ListItem, view: SettingView): Boolean = bindMoreRow(item, view)

  /**
   * A tap on a Your connectors or catalog row: the connector's sheet, a proposal's approval sheet, his own server's
   * sheet, the custom form, a new chat asking for another service; false for others.
   */
  protected fun openMore(item: ListItem): Boolean {
    when (val d = item.data) {
      is Connect.Connector -> openConnector(d.id)
      is InUse -> openConnector(d.c.id)
      is AddonRow -> navigateTo(SusExtensionRouter.addon(context(), tdlib, d.c.id))
      is ExtensionItem -> SusExtensionRouter.open(this, d.e.id)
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

  /** A connector's sheet: the extension's (SusExtensionSheetController) when the server has it, else the old one. */
  // feature: connect.extensions
  protected fun openConnector(id: String) {
    if (SusExtensionRouter.has(id)) SusExtensionRouter.open(this, id) else navigateTo(SusConnectorController(context(), tdlib, id))
  }

  /** His own server: what it is, and Remove (the sheet is the confirmation). */
  private fun customSheet(c: Connect.Custom) {
    val info = listOf(c.name, c.url.ifEmpty { c.host }, listOfNotNull(c.header.takeIf { it.isNotEmpty() }?.let { "Header: " + it }, toolsText(c.tools)).joinToString(" · "),
      c.detail).filter { it.isNotEmpty() }.joinToString("\n")
    confirm(info + "\n\nRemove it? The assistant can no longer use its tools.",
      "Remove", R.drawable.baseline_delete_24) {
      SusConnect.call("DELETE", "${Connect.BASE}/custom/${android.net.Uri.encode(c.id)}", null) { r ->
        if (isDestroyed) return@call
        if (SusDemo.isActive) android.util.Log.i("Suslik", "connect custom remove ok=${r.ok()}")
        if (r.ok()) UI.showToast("Removed ${c.name}.", Toast.LENGTH_SHORT) else failed(r)
        reload()
      }
    }
  }

  /** A tap that needs the server while it is out of reach: say so, nothing else. */
  protected fun explainOffline() = UI.showToast(ROW_OFFLINE, Toast.LENGTH_LONG)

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
    fun title() = "Connections"
  }

  private var overview: Connect.Overview? = SusConnect.known(context)
  private var problem: String? = null

  override fun onSwitching() = render(signature())

  /** What the server confirmed of the read-only rows on this visit. */
  private val rowVisit = ExtensionSheet.RowVisit()

  override fun reload() = reload(rowVisit.visit())

  /** [visit]: the rows' visit as the request starts. A failure redraws them; an answer is drawn with [overview], below. */
  private fun reload(visit: Int): Unit = SusConnect.load(context(), sync, reply = { o, p ->
    if (!isDestroyed) {
      rowVisit.answered(visit, o, p)
      if (o == null && ExtensionRow.visited(overview?.extensions, rowVisit).isNotEmpty()) render(signature())
    }
  }) { o, p ->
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

  override fun onFocus() {
    rowVisit.back() // before the base asks again
    super.onFocus()
  }

  override fun onBlur() {
    super.onBlur()
    leaveRows()
  }

  override fun onActivityPause() {
    super.onActivityPause()
    leaveRows()
  }

  override fun onActivityResume() {
    if (isFocused) rowVisit.back() // before the base asks again
    super.onActivityResume()
  }

  private fun leaveRows() {
    rowVisit.leave()
    if (ExtensionRow.visited(overview?.extensions, rowVisit).isNotEmpty()) render(signature())
  }

  private fun signature(): String = (problem ?: "") + "|" + going + "|" + (overview?.let { o ->
    o.busyId + o.cachedAt + o.connections.joinToString { c -> c.id + c.state + c.detail + c.moduleOn + c.needs + (c.runningLogin()?.state ?: "") + c.accounts.size } +
      moreSignature(o.more) + ExtensionRow.signature(o.extensions) + ExtensionRow.visited(o.extensions, rowVisit)
  } ?: "-")

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val o = overview
    if (o == null) {
      add(note(problem ?: "Loading…"))
      return@buildList
    }
    add(note("Sign in to the services your assistant works with, and switch extras on. Their keys are in Settings ▸ Secrets."))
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
        add(valued(R.id.btn_suslikConnectTailnetSignIn, R.drawable.baseline_open_in_browser_24, "Sign in to Tailscale",
          c.runningLogin()?.let { rowLine(c) } ?: "Adds this server to your tailnet"))
      }
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(if (o.isBusy()) "One switch at a time: the others wait until this one is done."
      else "A row in red needs you: tap it to see what is missing."))
    // feature: connect.list
    // Your connectors: the catalog's and his own in use (state, memory), the ones waiting for his approval, his own MCP
    // servers; the last row adds a service from the catalog. An older server (no `more`): no section.
    // feature: connect.extensions
    // One row per service: while the server sends extensions, the catalogue's are ExtensionRow, as Add a service draws
    // them; his own connectors (and every one on an older server) keep the old row and sheet.
    if (o.more != null || o.extensions != null) {
      val m = o.more
      val catalogue = o.extensions?.let { x -> ExtensionRow.items(ExtensionSheet.inUse(x, o.connections.map { it.id }.toSet()), rowVisit, withMemory = true) }
      // every other one in use keeps its old row (his own, one the server does not list): none is ever dropped
      val old = ExtensionSheet.oldInUse(o).map { inUseRow(it) }
      // Your add-ons: the programs the assistant wrote for him in chat, above his connectors, with the add-ons waiting
      // for his approval once he has one (until then an add-on's proposal waits under Your connectors); the last row
      // starts a new one in a new chat.
      val addons = Addons.of(m)
      val proposals = m?.proposals.orEmpty().filter { addons.isEmpty() || Addons.section(it) == Addons.Section.CONNECTORS }
      if (m != null) {
        add(header("Your add-ons"))
        // feature: addons.create_chat
        addCard(addons.map { addonRow(it) } + (if (addons.isNotEmpty()) Addons.proposals(m).map { proposalRow(it) } else emptyList()) +
          addAddonRow())
        add(note("Small programs the assistant writes for you in chat. Each runs sealed off, on its own schedule."))
      }
      add(header("Your connectors"))
      addCard(catalogue.orEmpty() + old + proposals.map { proposalRow(it) } + m?.custom.orEmpty().map { customRow(it) } + addServiceRow())
      add(note("Services you connected and connectors you added yourself. Tap one to see it, approve it or disconnect it."))
    }
  }

  /** "Add your add-on" is on its way: a second tap waits for it. */
  private var creatingAddon = false

  /**
   * "Add your add-on" (core/AddonChat): the server makes a new chat and greets him in it; it opens as any chat does,
   * over this page (Back returns here). A refusal is the server's words; offline nothing is sent.
   */
  // feature: addons.create_chat
  private fun createAddonChat() {
    if (creatingAddon) return
    if (!SusNet.online() || unreachable != null) {
      UI.showToast(AddonChat.offline(), Toast.LENGTH_LONG)
      return
    }
    creatingAddon = true
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect addon chat")
    tdlib.client().send(SusFunctions.CreateAddonChat(java.util.UUID.randomUUID().toString())) { r ->
      UI.post {
        creatingAddon = false
        if (r !is TdApi.Text) {
          val e = r as? TdApi.Error
          android.util.Log.i("Suslik", "addon chat: refused ${e?.code}")
          UI.showToast(AddonChat.failure(e?.code ?: 0, e?.message, SusNet.online()), Toast.LENGTH_LONG)
          return@post
        }
        val id = AddonChat.chatId(r.text)
        if (id == 0L || isDestroyed) return@post
        tdlib.ui().openChat(this, id, TdlibUi.ChatOpenParameters().keepStack())
      }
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
    if (v.id == R.id.btn_suslikAddonCreate) { createAddonChat(); return }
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
class SusConnectionController(context: Context, tdlib: Tdlib, private val cid: String, private val start: Boolean = false,
                              phone: String? = null) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikConnection
  override fun getName(): CharSequence = part?.title() ?: SusConnect.title(cid, cid)
  override fun screenName(): String = if (part != null) "whatsapp-phone" else "connection-$cid"

  /** WhatsApp: one phone's page (by its number or last four digits) instead of the connection's (SusWhatsappPhone.kt). */
  // feature: connect.whatsapp
  private val part: WhatsappPhonePart? = phone?.takeIf { cid == "whatsapp" }?.let { WhatsappPhonePart(this, it) }
  internal fun partRender(signature: String) = render(signature)
  internal fun partSchedule(fast: Boolean) = schedule(fast)
  internal fun partFailed(r: SecretsClient.Result) = failed(r)
  internal fun partRefresh(id: Int) = refresh(id)
  internal fun partSetField(item: ListItem, value: String) = setField(item, value)
  /** The phone's page loads as this page does: its answer goes to [part]. */
  internal fun partLoad() = loadAll()

  private var conn: Connect.Connection? = SusConnect.overview?.get(cid)
  private var login: Connect.Login? = conn?.login
  private var problem: String? = null
  private var loopback: SusLoopback? = null
  /** The sign-in link opened by itself already (Tailscale's: opened once when it comes). */
  private var opened: String? = null
  private var started = false

  private val label = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikConnectLabel, 0, "Nickname: personal, work")
    .setStringValue("").setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(16)))
  private val email = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikConnectEmail, 0, "Google account of the backup")
    .setStringValue("").setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(120)))
  private val numbers = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikConnectNumbers, 0, "Your WhatsApp number")
    .setStringValue("").setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(200)))
  private val token = secretRow(R.id.edit_suslikConnectToken, "Token from @BotFather", 200)
  private val tokenCheck = checkRow(R.id.btn_suslikConnectCheck)
  private val password = secretRow(R.id.edit_suslikConnectPassword, "Cloud password", 256)
  /** Telegram: open the login link in Telegram as soon as it comes (he tapped Open in Telegram, or Import). */
  private var openWhenLink = false
  /** Telegram: the QR code for another device instead of the link (he asked for it, or Telegram is not on this phone). */
  private var showQr = false
  /** WhatsApp: the email filled in from a linked Google account once (he may change it). */
  private var prefilled = false
  /** WhatsApp connected: the sign-in form only once he asks to change the main phone's Google account. */
  private var changeAccount = false
  /** WhatsApp: the key was sent; followed quickly until the server has it (the form comes then). */
  private var keySaving = false
  /** Google: each linked account's accesses (the guided setup's answer; its last one at once). */
  private var setup: GoogleSetup.State? = if (cid == "google") GoogleSetup.state(SusGoogleSetup.cached(context)) else null
  /** Google: its accounts' accesses were asked for once (the page waits for them: rows added later would scroll it). */
  private var setupAsked = cid != "google" || setup != null
  /** Google: an access being added or removed ("label/key"), until the server answers. */
  private var changing: String? = null

  // ---------------------------------------------------------------- loading and following

  override fun reload() {
    part?.let { return it.reload() }
    val l = login
    if (conn != null && l != null && l.isRunning) followLogin() else loadAll()
  }

  private fun loadAll() = SusConnect.load(context(), sync) { o, p ->
    if (isDestroyed) return@load
    part?.let { return@load it.loaded(o) }
    if (cid == "google") loadSetup()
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

  // feature: connect.google_setup
  private fun loadSetup() = SusConnect.call("GET", GoogleSetup.PATH, null) { r ->
    if (isDestroyed) return@call
    r.json()?.takeIf { r.ok() }?.let { j ->
      SusGoogleSetup.remember(context(), j)
      setup = GoogleSetup.state(j)
    }
    setupAsked = true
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
      if (was != l.state && l.state == "done") UI.showToast(l.message.ifEmpty { "Connected." }, Toast.LENGTH_SHORT)
      if (l.state == "done") changeAccount = false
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
    if (!setupAsked) return
    val c = conn
    val l = login
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect $cid: state=${c?.state} login=${l?.state ?: "none"} accounts=${c?.accounts?.size ?: 0}" +
      (l?.qr?.let { " qr=${it.size}" } ?: ""))
    if (SusDemo.isActive && c?.history != null) android.util.Log.i("Suslik", "connect $cid history: ${c.history.state}")
    render(listOf(problem, showQr, keySaving, changeAccount, c?.history?.state, c?.history?.message, c?.state, c?.detail, c?.needs, c?.moduleOn, c?.accounts?.joinToString { it.label + it.email }, c?.phones?.joinToString { phoneLine(it) },
      setup?.accounts?.joinToString { it.label + it.parts + it.actions + it.drive }, changing, l?.state, l?.message, l?.url, l?.hint,
      l?.qr?.joinToString("") { r -> r.joinToString("") { if (it) "1" else "0" } }.hashCode()).joinToString("|"))
    if (c != null && c.needs.isEmpty()) keySaving = false
    schedule(l?.isRunning == true || c?.state == "switching" || keySaving || c?.history?.state.let { it == "connecting" || it == "importing" })
  }

  // ---------------------------------------------------------------- rows

  override fun items(): List<ListItem> = part?.items() ?: buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val c = conn
    if (c == null) {
      add(note(problem ?: "Loading…"))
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
    }, "Status", l?.let { loginLine(cid, it, short = true) } ?: rowLine(c), red = tone == Connect.Tone.NEEDS_KEYS || tone == Connect.Tone.FAILED))
    // Google: each account under its own header with its accesses (below), not here
    val accesses = cid == "google" && !setup?.accounts.isNullOrEmpty()
    if (!accesses) c.accounts.forEach { a ->
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(valued(0, R.drawable.baseline_account_circle_24, a.email.ifEmpty { a.label }, when (cid) {
        "google" -> "nickname " + a.label
        "whatsapp" -> "the backup's Google account"
        "telegram" -> "signed in"
        "bot" -> "your bot"
        else -> a.label
      }))
    }
    // Telegram, WhatsApp: the history import (off until he connects it; then importing, then done).
    c.history?.let { h ->
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(valued(R.id.btn_suslikConnectHistory, R.drawable.baseline_history_24, "History", historyLine(h)))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    if (accesses && l == null) addAccesses(setup!!)
    // feature: connect.whatsapp
    if (cid == "whatsapp" && c.needs.isEmpty()) addPhones(c)
    // A sign-in that failed: the reason as the server (Telegram) gives it, first and in red, with Start again.
    if (c.needs.isEmpty()) Connect.failure(login)?.let { why ->
      add(header("The sign-in did not work"))
      card(multi(R.id.btn_suslikConnectFailure, R.drawable.baseline_error_24, "Last sign-in",
        why.ifEmpty { "Something went wrong. Start again." }, red = true),
        action(R.id.btn_suslikConnectRetry, R.drawable.baseline_refresh_24, "Start again"))
    }

    // feature: connect.whatsapp
    if (cid == "whatsapp" && c.needs == listOf(WHATSAPP_KEY)) {
      addWhatsappKey(c)
      return@buildList
    }
    if (c.needs.isNotEmpty()) {
      // It offers no sign-in until every one is set.
      add(header(if (c.needs.size == 1) "Set this key first" else "Set these keys first"))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      c.needs.forEachIndexed { i, k ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        // The key's name in words ("Set the WhatsApp backup key…"); the variable name is only the link to its page.
        add(valued(R.id.btn_suslikConnectKey, R.drawable.baseline_vpn_key_24, keySetText(c, k), "Not set yet").setData(k)
          .setTextColorId(ColorId.textNegative))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      add(note("Keys live in Settings ▸ Secrets. Once ${if (c.needs.size == 1) "it is" else "they are"} set, come back here to connect."))
      return@buildList
    }
    if (l != null) addLogin(c, l) else addForm(c)
  }

  /**
   * WhatsApp's phones, one row each by its last four digits: the account it backs up to and whether that is signed
   * in. A row opens the phone's page (SusWhatsappPhoneController). None from an older server (no `phones`).
   */
  // feature: connect.whatsapp
  private fun MutableList<ListItem>.addPhones(c: Connect.Connection) {
    val phones = c.phones?.takeIf { it.isNotEmpty() } ?: return
    add(header("Phones"))
    card(*phones.map { p ->
      valued(R.id.btn_suslikWaPhone, R.drawable.baseline_phone_24, p.title(), phoneLine(p)).setData(p)
    }.toTypedArray())
    if (phones.size > 1) add(note("Each phone backs up to Google Drive on its own. Tap one to choose its Google account, sign in to it, and set its key."))
  }

  private fun blurb(c: Connect.Connection): String = when (cid) {
    "google" -> "The assistant reads and writes your mail and calendar, in each Google account you link."
    // The two history sources: the server's opt-in sentence, as is.
    "whatsapp" -> c.blurb.ifEmpty { "Import your WhatsApp chats from your Google Drive backup into Suslik's memory." }
    "telegram" -> c.blurb.ifEmpty { "Import your Telegram chats into Suslik's memory." }
    "bot" -> "Write to the assistant from Telegram: your own bot, made with @BotFather in a minute."
    "tailnet" -> "Reach your server from your own devices through Tailscale, without opening it to the internet."
    "meetings" -> "Transcribes the recordings the app uploads and writes meeting notes."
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

  // ---------------------------------------------------------------- Google: each account's accesses

  /** One access row's tap: which account, which access, and what it is now. */
  private class AccessTap(val account: GoogleSetup.Account, val access: GoogleSetup.Access)

  private fun accessIcon(key: String) = when (key) {
    GoogleSetup.CALENDAR -> R.drawable.baseline_today_24
    GoogleSetup.CONTACTS -> R.drawable.baseline_perm_contact_calendar_24
    GoogleSetup.GMAIL -> R.drawable.baseline_email_24
    GoogleSetup.ACTIONS -> R.drawable.baseline_edit_24
    GoogleSetup.DRIVE -> R.drawable.baseline_insert_drive_file_24
    else -> R.drawable.baseline_link_24
  }

  private fun accessLine(x: GoogleSetup.Access): String = when {
    changing != null -> "A moment…"
    x.on == null -> "Not known · link again to see"
    x.readOnly -> "Read only · tap for full access"
    x.on == true && x.key == GoogleSetup.DRIVE -> "Full access · tap to remove"
    x.on == true && x.keep != null -> "On · the only one of Gmail, Calendar and Contacts"
    x.on == true -> "On · tap to remove"
    else -> "Off · tap to add"
  }

  // feature: connect.google_setup
  private fun MutableList<ListItem>.addAccesses(s: GoogleSetup.State) {
    s.accounts.forEach { a ->
      add(header(a.name()))
      card(*GoogleSetup.accesses(a).map { x ->
        val tap = AccessTap(a, x)
        if (x.on == null) valued(R.id.btn_suslikConnectAccess, accessIcon(x.key), GoogleSetup.accessName(x.key), accessLine(x)).setData(tap)
        else ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER, R.id.btn_suslikConnectAccess, accessIcon(x.key),
          GoogleSetup.accessName(x.key), false).setStringValue(accessLine(x)).setData(tap)
      }.toTypedArray())
      if (a.unknown()) {
        card(action(R.id.btn_suslikConnectAccessAgain, R.drawable.baseline_link_24, "Link again to see").setData(a))
        add(note("Linked before Suslik kept what Google allowed. Linking again shows it here."))
      } else add(note("Changing Gmail, Calendar, Contacts or drafts opens Google's page to link this account again."))
    }
  }

  private fun tapAccess(t: AccessTap) {
    if (changing != null || login?.isRunning == true) return
    val x = t.access
    val name = GoogleSetup.accessName(x.key)
    when {
      x.on == null -> relink(t.account, "again", true)
      x.readOnly -> showOptions(name, intArrayOf(R.id.btn_done, R.id.btn_delete, R.id.btn_cancel),
        arrayOf("Allow full access", "Remove", Lang.getString(R.string.Cancel)),
        intArrayOf(OptionColor.NORMAL, OptionColor.RED, OptionColor.NORMAL),
        intArrayOf(R.drawable.baseline_check_24, R.drawable.baseline_delete_24, R.drawable.baseline_cancel_24)) { _, id ->
        when (id) {
          R.id.btn_done -> addDrive()
          R.id.btn_delete -> removeDrive(t.account)
        }
        true
      }
      x.on == false -> if (x.key == GoogleSetup.DRIVE) addDrive() else relink(t.account, x.key, true)
      x.keep != null -> UI.showToast(x.keep, Toast.LENGTH_LONG)
      x.key == GoogleSetup.DRIVE -> confirm("Remove Google Drive from ${t.account.name()}? The assistant stops reading and editing your Docs, Sheets and Slides.",
        "Remove", R.drawable.baseline_delete_24) { removeDrive(t.account) }
      else -> confirm("Remove $name from ${t.account.name()}? Google's page opens to link the account again without it.",
        "Remove", R.drawable.baseline_delete_24) { relink(t.account, x.key, false) }
    }
  }

  /** Links [a] again with [key] added or removed: Google is asked for exactly the new set. */
  private fun relink(a: GoogleSetup.Account, key: String, add: Boolean) {
    val s = setup ?: return
    val lb = if (s.via == "server") null else runCatching { SusLoopback { r -> onRedirect(r) } }.getOrElse {
      return UI.showToast("The phone did not let Suslik listen for Google's answer.", Toast.LENGTH_LONG)
    }
    val body = GoogleSetup.relinkBody(a, key, add, s.via, lb?.redirectUri.orEmpty()) ?: run { lb?.close(); return }
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect google access ${a.label} $key ${if (add) "add" else "remove"}")
    loopback?.close()
    loopback = lb
    post(GoogleSetup.LOGIN, body) { l ->
      if (l.state != "open_url" || l.url.isEmpty()) return@post
      lb?.expect(Connect.query(l.url, "state"))
      opened = l.url
      openLink(l.url)
    }
  }

  /** Google Drive's own sign-in, in the browser as the extension's sheet opens it. */
  private fun addDrive() {
    changing = GoogleSetup.DRIVE
    show()
    SusConnect.call("POST", GoogleSetup.DRIVE_SIGNIN, JSONObject().put("way", "oauth2")) { r ->
      changing = null
      if (isDestroyed) return@call
      val url = if (r.ok()) Extensions.extension(r.json())?.login?.url.orEmpty() else ""
      if (SusDemo.isActive) android.util.Log.i("Suslik", if (url.isEmpty()) "connect google access drive add failed" else "connect google access drive add ok")
      if (url.isEmpty()) failed(r)
      // The demo has no network: its server gave Drive at once.
      else if (!SusDemo.isActive) openBrowser(url)
      loadSetup()
    }
  }

  private fun removeDrive(a: GoogleSetup.Account) {
    changing = GoogleSetup.DRIVE
    show()
    SusConnect.call("DELETE", GoogleSetup.driveAccount(a.label), null) { r ->
      changing = null
      if (isDestroyed) return@call
      if (SusDemo.isActive) android.util.Log.i("Suslik", if (r.ok()) "connect google access drive remove ok" else "connect google access drive remove failed")
      if (!r.ok()) failed(r)
      loadSetup()
    }
  }

  private fun cancelRow() = action(R.id.btn_suslikConnectCancel, R.drawable.baseline_cancel_24, "Cancel the sign-in", red = true)

  /** A sign-in running: what it waits for, and Cancel. */
  private fun MutableList<ListItem>.addLogin(c: Connect.Connection, l: Connect.Login) {
    when (l.state) {
      // feature: connect.telegram
      // The login link opened in Telegram on this phone (Telegram asks "Log in to a new device?"); the QR code only
      // for another device.
      "qr" -> if (showQr || l.link.isEmpty()) {
        add(header("Scan on another device"))
        card(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikConnectQr).setData(l.qr))
        add(note("In Telegram on your other phone or computer: Settings ▸ Devices ▸ Link Desktop Device, then point the camera at this code. A new code comes by itself every 30 seconds."))
        if (l.link.isNotEmpty()) card(action(R.id.btn_suslikConnectOpen, R.drawable.baseline_send_24, "Open in Telegram on this phone"), cancelRow())
        else card(cancelRow())
      } else {
        card(multi(0, R.drawable.baseline_sync_24, "Waiting for Telegram",
          "In Telegram, tap Yes on “Log in to a new device?”. Suslik finishes by itself."),
          action(R.id.btn_suslikConnectOpen, R.drawable.baseline_send_24, "Open in Telegram"), cancelRow())
        card(action(R.id.btn_suslikConnectQrInstead, R.drawable.xt3000_baseline_qrcode_scan_24, "Show QR code for another device"))
      }
      // The one thing the app asks: the account's cloud password, once, here.
      "password" -> {
        add(header("Cloud password"))
        card(password)
        add(note(l.message.ifEmpty { "Your Telegram account has a cloud password. Enter it here to finish signing in." } +
          (l.hint.takeIf { it.isNotEmpty() }?.let { " Hint: " + it } ?: "")))
        card(action(R.id.btn_suslikConnectSend, R.drawable.baseline_check_24, "Send the password"), cancelRow())
      }
      "open_url" -> {
        val again = when (cid) {
          "whatsapp" -> "Open Google's sign-in again"
          "tailnet" -> "Open Tailscale's page again"
          else -> "Open Google's page again"
        }
        card(multi(0, R.drawable.baseline_schedule_24, "Waiting for you", l.message.ifEmpty { "Finish the sign-in on the page that opened." }),
          action(R.id.btn_suslikConnectOpen, R.drawable.baseline_open_in_browser_24, again), cancelRow())
      }
      else -> { // starting, waiting
        val rows = mutableListOf(multi(0, R.drawable.baseline_sync_24, if (l.state == "starting") "Starting" else "Waiting",
          l.message.ifEmpty { "A moment…" }))
        // feature: connect.bot
        if (cid == "bot" && l.url.isNotEmpty()) rows.add(valued(R.id.btn_suslikConnectOpen, R.drawable.baseline_send_24,
          l.url.removePrefix("https://"), "Open your bot in Telegram"))
        rows.add(cancelRow())
        card(*rows.toTypedArray())
        if (cid == "bot" && l.url.isNotEmpty()) add(note("Send your bot any message from your own Telegram account: the first one tells it you are its owner."))
      }
    }
  }

  /** Nothing running: what starts the sign-in. */
  private fun MutableList<ListItem>.addForm(c: Connect.Connection) {
    when (cid) {
      "google" -> {
        add(header(if (c.accounts.isEmpty()) "Connect a Google account" else "Another account"))
        card(label)
        add(note("A short nickname for the account (a–z, 0–9, _), not the email: you choose the account on Google's page."))
        card(action(R.id.btn_suslikConnectStart, R.drawable.baseline_open_in_browser_24, "Continue with Google"))
        add(note("Google's page opens in your browser. Once you allow access, Suslik finishes by itself."))
        // feature: connect.google_setup
        card(action(R.id.btn_suslikConnectGuide, R.drawable.baseline_playlist_add_check_24, "Guided setup and check"))
        add(note("Step by step: your Google app, what Suslik may read, more accounts, and a check that Gmail, Calendar and Contacts answer."))
      }
      // Connected: no first-time form (it read as setting up again); one row brings it back to change the account.
      "whatsapp" -> if (c.state == "connected" && !changeAccount) {
        card(action(R.id.btn_suslikConnectChangeAccount, R.drawable.baseline_account_circle_24, "Change the main Google account…"))
      } else {
        if (!prefilled && email.stringValue.isEmpty()) {
          prefilled = true
          knownGoogleEmail()?.let { email.setStringValue(it) }
        }
        add(header("Your WhatsApp backup"))
        card(email, numbers)
        add(note("The Google account WhatsApp backs up to (WhatsApp ▸ Settings ▸ Chats ▸ Chat backup), and your WhatsApp number with the country code."))
        card(action(R.id.btn_suslikConnectStart, R.drawable.baseline_lock_24, "Continue to Google's sign-in"))
        add(note("Google's sign-in opens here in the app, in a window that keeps nothing: what it gives goes to your server once and is wiped."))
      }
      // feature: connect.telegram
      "telegram" -> {
        card(action(R.id.btn_suslikConnectStart, R.drawable.baseline_send_24,
          if (c.state == "connected") "Sign in again in Telegram" else "Open in Telegram"))
        add(note("Telegram asks “Log in to a new device?”: tap Yes. Your history starts importing right after. Nothing is sent from your account."))
        card(action(R.id.btn_suslikConnectQrInstead, R.drawable.xt3000_baseline_qrcode_scan_24, "Show QR code for another device"))
      }
      "bot" -> {
        add(header("Token from @BotFather"))
        tokenCheck.setStringValue(tokenText())
        card(token, tokenCheck)
        add(note("In Telegram, open @BotFather, send /newbot, choose a name, and copy the token it gives you."))
        card(action(R.id.btn_suslikConnectBotFather, R.drawable.baseline_send_24, "Open @BotFather"),
          action(R.id.btn_suslikConnectStart, R.drawable.baseline_check_24, if (c.state == "connected") "Use this token instead" else "Connect the bot"))
      }
      "tailnet" -> if (c.moduleOn) {
        card(action(R.id.btn_suslikConnectStart, R.drawable.baseline_open_in_browser_24,
          if (c.state == "connected") "Sign in again" else "Sign in to Tailscale"))
        add(note("Tailscale's page opens in your browser: sign in with the account of your tailnet."))
      } else add(note("Switch Tailscale on in Connections first."))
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
    add(header("Your backup's 64-character key"))
    // The phone-side steps, numbered (the setup step's Connect lands here too).
    add(note("1. In WhatsApp: Settings ▸ Chats ▸ Chat backup ▸ End-to-end encrypted backup ▸ Turn on ▸ “Use 64-digit encryption key instead”.\n" +
        "2. Copy the key, keep a copy somewhere safe, and tap Back up.\n" +
        "3. Come back here and paste the key.\n" +
        "4. Sign in to the Google account the backup goes to."))
    if (keySaving) card(multi(0, R.drawable.baseline_sync_24, "Saving", "Saving the key on your server…"))
    else card(action(R.id.btn_suslikConnectPasteKey, R.drawable.baseline_content_paste_24, "Paste the key"))
    add(note("Its 64 characters (0-9, a-f) are kept: spaces, dashes and line breaks are fine. The key goes to your server and is not shown again."))
  }

  private fun pasteKey() {
    val clip = context().getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    val text = clip.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context())?.toString().orEmpty()
    val key = Connect.whatsappKey(text)
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect whatsapp paste: chars=${Connect.keyCharCount(text)} ok=${key.isNotEmpty()}")
    if (key.isEmpty()) return UI.showToast(if (Connect.keyCharCount(text) == 0) "Copy the key in WhatsApp first, then paste it here."
      else "The clipboard has no 64-character key. Copy it again in WhatsApp.", Toast.LENGTH_LONG)
    // It stays on the clipboard: that may be his only copy, and the server has not confirmed it yet.
    val name = keyName(WHATSAPP_KEY)
    me.jagajaga.suslik.secure.SusSecrets.send(this, "secret.set", JSONObject().put("key", WHATSAPP_KEY).put("value", key),
      "Save the $name") { change ->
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
      UI.showToast("Telegram is not on this phone: scan the QR code with Telegram on another device.", Toast.LENGTH_LONG)
      showQr = true
      show()
    }
  }

  private fun tokenText(): String {
    val typed = Connect.botToken(draft.peek(fieldName(token)))
    return when {
      typed.isEmpty() -> "digits, a colon, then 30 or more letters"
      Connect.botTokenOk(typed) -> "Looks right"
      else -> "Not a token from @BotFather yet: digits, a colon, then 30 or more letters"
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
    part?.let { return it.editRow(item, edit) }
    when (item.id) {
      // No suggestions or capitals, in the page's own font (a visible-password field would be monospace).
      R.id.edit_suslikConnectLabel -> edit.editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
      R.id.edit_suslikConnectEmail -> edit.editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
      R.id.edit_suslikConnectNumbers -> edit.editText.inputType = InputType.TYPE_CLASS_PHONE
    }
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    part?.let { p ->
      view.setSuslikIconTile(0)
      super.bind(item, view, isUpdate)
      return p.bind(item, view, isUpdate)
    }
    view.setSuslikIconTile(if (item.id == R.id.btn_suslikConnectStatus) conn?.let { c -> toneTile(if (login?.isRunning == true) Connect.Tone.MOVING else Connect.tone(c)) } ?: 0 else 0)
    if (item.id == tokenCheck.id) {
      bindCheckRow(view, item.stringValue.orEmpty(), if (item.getTextColorId(ColorId.NONE) == ColorId.textNegative) ColorId.textNegative else 0)
      return
    }
    super.bind(item, view, isUpdate)
    (item.data as? AccessTap)?.let { t ->
      if (item.viewType == ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER) view.toggler.setRadioEnabled(t.access.on == true, isUpdate)
    }
  }

  // ---------------------------------------------------------------- the QR code

  // feature: connect.telegram
  override fun createRow(): View = qrRowView(context(), "QR code to link your Telegram account")

  override fun bindRow(item: ListItem, view: View) {
    val m = item.data as? Array<*> ?: return
    @Suppress("UNCHECKED_CAST") bindQrRow(view, m as Array<BooleanArray>, getRecyclerView().measuredWidth)
  }

  // ---------------------------------------------------------------- actions

  override fun onClick(v: View) {
    part?.let { return it.onClick(v) }
    when (v.id) {
      R.id.btn_suslikConnectKey -> ((v.tag as? ListItem)?.data as? String)?.let { navigateTo(SusSecretKeyController(context(), tdlib, it)) }
      R.id.btn_suslikWaPhone -> ((v.tag as? ListItem)?.data as? Connect.Phone)?.let { navigateTo(SusConnectionController(context(), tdlib, "whatsapp", phone = it.number)) }
      R.id.btn_suslikConnectStart -> begin()
      R.id.btn_suslikConnectChangeAccount -> { changeAccount = true; show() }
      R.id.btn_suslikConnectCancel -> cancel()
      R.id.btn_suslikConnectSend -> sendPassword()
      R.id.btn_suslikConnectOpen -> if (cid == "telegram") login?.link?.takeIf { it.isNotEmpty() }?.let { showQr = false; show(); openLoginLink(it) }
        else login?.url?.takeIf { it.isNotEmpty() }?.let { if (cid == "bot") openTelegram(it) else openLink(it) }
      R.id.btn_suslikConnectQrInstead -> { showQr = true; if (login?.state == "qr") show() else telegram(open = false) }
      R.id.btn_suslikConnectRetry -> begin()
      R.id.btn_suslikConnectPasteKey -> pasteKey()
      R.id.btn_suslikConnectBotFather -> openTelegram("https://t.me/BotFather")
      R.id.btn_suslikConnectGuide -> SusGoogleSetup.open(this) { loadAll() }
      R.id.btn_suslikConnectAccess -> ((v.tag as? ListItem)?.data as? AccessTap)?.let { tapAccess(it) }
      R.id.btn_suslikConnectAccessAgain -> ((v.tag as? ListItem)?.data as? GoogleSetup.Account)?.let { if (login?.isRunning != true) relink(it, "again", true) }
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
    if (!Connect.labelOk(nick)) return UI.showToast("A nickname is a–z, 0–9 and _, up to 16, starting with a letter: personal, work.", Toast.LENGTH_LONG)
    loopback?.close()
    val lb = runCatching { SusLoopback { r -> onRedirect(r) } }.getOrElse {
      return UI.showToast("The phone did not let Suslik listen for Google's answer.", Toast.LENGTH_LONG)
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
      UI.showToast("Google did not give access" + if (r.value.isNotEmpty()) " (${r.value})" else "", Toast.LENGTH_LONG)
      cancel()
    }
  }

  // feature: connect.whatsapp
  private fun whatsapp() {
    val mail = email.stringValue.trim()
    val nums = Connect.numbers(numbers.stringValue)
    if (!Connect.emailOk(mail)) return UI.showToast("Enter the Google account's email address.", Toast.LENGTH_LONG)
    if (!Connect.numbersOk(nums)) return UI.showToast("Enter your WhatsApp number with the country code, e.g. +44 7700 900123.", Toast.LENGTH_LONG)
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
    if (draft.peek(fieldName(password)).isEmpty()) return UI.showToast("Enter the password first.", Toast.LENGTH_SHORT)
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
    if (cid == "whatsapp") { navigateTo(SusGoogleWebSignIn(context(), tdlib).apply { setArguments(SusGoogleWebSignIn.Args.google(url) { t -> sendToken(t) }) }); return }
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
    part?.let { return it.fillDemo() }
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
