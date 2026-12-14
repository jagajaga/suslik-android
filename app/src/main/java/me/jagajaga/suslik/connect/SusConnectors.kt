/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.connect

import android.content.Context
import android.text.InputType
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.ActionStatus
import me.jagajaga.suslik.core.AddonChat
import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.ui.SusFollow
import me.jagajaga.suslik.core.MemorySources
import me.jagajaga.suslik.core.Updates
import me.jagajaga.suslik.core.SecretsClient
import me.jagajaga.suslik.secure.SusRequestController
import me.jagajaga.suslik.secure.SusSecretKeyController
import me.jagajaga.suslik.secure.SusSecrets
import me.jagajaga.suslik.secure.SusSelfAdminController
import me.jagajaga.suslik.secure.objects
import me.jagajaga.suslik.secure.payload
import me.jagajaga.suslik.secure.requestRow
import me.jagajaga.suslik.secure.action
import me.jagajaga.suslik.secure.bindCheckRow
import me.jagajaga.suslik.secure.checkRow
import me.jagajaga.suslik.secure.header
import me.jagajaga.suslik.secure.moment
import me.jagajaga.suslik.secure.multi
import me.jagajaga.suslik.secure.note
import me.jagajaga.suslik.secure.valued
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addCard
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.util.EndIconModifier
import org.thunderdog.challegram.util.text.TextColorSets
import org.thunderdog.challegram.util.text.TextWrapper
import org.thunderdog.challegram.widget.MaterialEditTextGroup

// ---------------------------------------------------------------- the rows (catalog, Connections, setup)

// A connector's icon and tile come from its extension (SusExtensions.kt: extensionIcon, the description's icon;
// extensionTile and toneTile, its state's tone), never from a table of ids.

/** The tile of his own MCP servers, his own connectors' proposals and Ask Suslik. */
internal val OWN_TILE: Int = 0xFF5B6B82.toInt()

/** The catalog's "Your own MCP server" row (its data). */
internal object OwnServer

/** The catalog's "Ask Suslik to connect another service" row (its data). */
internal object AskSuslik

/** A connector's state in a few words: sign in again, turned off, the server's sentence as is, else the state; "" while it is not known yet. */
internal fun connectorState(c: Connect.Connector): String {
  if (!c.isKnown()) return ""
  if (c.needsSignin) return "Sign in again"
  // off: "Off", or the server's own sentence for a catalogue row that sends one (a module he installed on the server
  // himself: "Off · installed by you"), so it never reads as one of Suslik's services
  if (!c.on) return if (!c.isCustom() && c.detail.isNotEmpty()) c.detail else "Off"
  return c.detail.ifEmpty {
    when (c.state) {
      "connected" -> "Connected"
      "waiting" -> "Waiting for you"
      "failed" -> "Failed"
      "unavailable" -> "Not available on this server"
      else -> if (c.isKeys() && c.needsKeys.isNotEmpty()) "Needs a key" else "Not connected"
    }
  }
}

/** A connector's state on its row: its state, and whether it feeds memory (Your connectors only: [withMemory]). */
private fun connectorLine(c: Connect.Connector, withMemory: Boolean): String {
  val state = connectorState(c)
  val m = c.memory
  if (!withMemory || m == null || !c.isKnown() || state.isEmpty()) return state
  val on = me.jagajaga.suslik.memory.SusSourcesStore.stateOf("cx-" + c.id) { me.jagajaga.suslik.core.MemorySources.stateOf(m) }.on == true
  return state + " · " + if (on) "in memory" else "memory off"
}

internal fun toolsText(n: Int): String = if (n == 1) "1 tool" else "$n tools"

/** A count as he reads it: 1,240 / 1 240. */
internal fun countText(n: Long): String = java.text.NumberFormat.getIntegerInstance().format(n)

internal fun connectorRow(c: Connect.Connector): ListItem =
  ListItem(ListItem.TYPE_INFO_MULTILINE, R.id.btn_suslikMoreConnector, extensionIcon(c.id), "", false).setData(c)

/** Your connectors' row of a connector in use: what it adds, its state and whether it feeds memory. */
internal class InUse(val c: Connect.Connector)

internal fun inUseRow(c: Connect.Connector): ListItem =
  ListItem(ListItem.TYPE_INFO_MULTILINE, R.id.btn_suslikMoreConnector, extensionIcon(c.id), "", false).setData(InUse(c))

internal fun customRow(c: Connect.Custom): ListItem =
  ListItem(ListItem.TYPE_INFO_MULTILINE, R.id.btn_suslikMoreCustom, R.drawable.baseline_code_24, "", false).setData(c)

internal fun ownServerRow(): ListItem =
  ListItem(ListItem.TYPE_INFO_MULTILINE, R.id.btn_suslikMoreOwn, R.drawable.baseline_code_24, "", false).setData(OwnServer)

internal fun proposalRow(p: Connect.Proposal): ListItem =
  ListItem(ListItem.TYPE_INFO_MULTILINE, R.id.btn_suslikMoreProposal, R.drawable.baseline_extension_24, "", false).setData(p)

internal fun askRow(): ListItem =
  ListItem(ListItem.TYPE_INFO_MULTILINE, R.id.btn_suslikMoreAsk, R.drawable.baseline_chat_bubble_24, "", false).setData(AskSuslik)

/** "+ Add a service": the last row of Your connectors, opening the catalog. */
internal fun addServiceRow(): ListItem = action(R.id.btn_suslikMoreAdd, R.drawable.baseline_add_24, "Add a service")

/** Your add-ons' last row: a new chat in which the assistant makes one (feature addons.create_chat). */
internal fun addAddonRow(): ListItem = action(R.id.btn_suslikAddonCreate, R.drawable.baseline_add_24, AddonChat.label())

/** What the Your connectors and catalog rows show, to redraw only when it changes. */
internal fun moreSignature(m: Connect.More?): String = m?.let {
  it.connectors.joinToString { c -> c.id + c.state + c.detail + c.accounts.size + c.fields.joinToString("") { f -> f.name } + c.needsKeys.keys +
    c.on + c.needsSignin + c.memory?.let { me.jagajaga.suslik.core.MemorySources.stateOf(it).on } + c.memory?.let { me.jagajaga.suslik.core.MemorySources.stateOf(it).count } + c.lastRun?.at + c.auth.joinToString("") { a -> a.kind } +
    c.addon?.let { a -> "" + a.lastRun?.at + a.nextRun + a.previous } } +
    "|" + it.custom.joinToString { c -> c.id + c.state + c.tools + c.detail } + it.customAvailable + it.customWhy +
    "|" + it.proposals.joinToString { p -> p.id + p.state + p.title + p.kind }
} ?: "-"

/** The state's mark at the row's end: a green check, a red error, a clock while it waits for him. */
private val badges = HashMap<Int, EndIconModifier>()

private fun badge(tone: Connect.Tone): EndIconModifier? = when (tone) {
  Connect.Tone.CONNECTED -> badges.getOrPut(0) { EndIconModifier(R.drawable.baseline_check_circle_24, ColorId.iconPositive) }
  Connect.Tone.FAILED -> badges.getOrPut(1) { EndIconModifier(R.drawable.baseline_error_24, ColorId.iconNegative) }
  Connect.Tone.MOVING -> badges.getOrPut(2) { EndIconModifier(R.drawable.baseline_schedule_24, ColorId.iconActive) }
  else -> null
}

/**
 * A connector's row: Telegram X's multi-line info row with its square icon tile (the Memory page's look): the title,
 * under it what it adds and its state, the state's mark at the end.
 */
internal fun bindTitledRow(view: SettingView, title: String, lines: String, tile: Int, tone: Connect.Tone?, described: String) {
  view.setSuslikIconTile(tile)
  view.setSuslikProgress(-1f)
  view.setDrawModifier(tone?.let { badge(it) })
  view.setDataColorId(0)
  view.setText(TextWrapper(title, Paints.robotoStyleProvider(16f), TextColorSets.Regular.NORMAL))
  view.setAllowMultiLineName(true)
  view.setName(null) // laid out again: the end mark takes room from the lines
  view.setName(lines)
  // Rows are drawn on a canvas: their words for TalkBack (and the emulator checks' UI dump).
  view.contentDescription = described
  view.requestLayout()
}

private fun bindConnector(view: SettingView, c: Connect.Connector, withMemory: Boolean) {
  val state = connectorLine(c, withMemory)
  bindTitledRow(view, c.title, listOf(c.blurb, state).filter { it.isNotEmpty() }.joinToString("\n"),
    connectorTile(c),
    if (c.isKnown()) Connect.tone(c) else null, c.title + ", " + state.ifEmpty { c.blurb })
}

/** Binds a connector, own server, proposal, "Your own MCP server" or "Ask Suslik" row; false for any other row. */
internal fun bindMoreRow(item: ListItem, view: SettingView): Boolean {
  when (val d = item.data) {
    is ExtensionItem -> ExtensionRow.bind(view, d)
    is Connect.Connector -> bindConnector(view, d, withMemory = false)
    is InUse -> bindConnector(view, d.c, withMemory = true)
    is AddonRow -> bindAddonRow(view, d.c)
    is Connect.Custom -> {
      val state = if (d.isConnected()) "Connected" else d.detail.ifEmpty { "Failed" }
      bindTitledRow(view, d.name, d.host + " · " + toolsText(d.tools) + "\n" + state, OWN_TILE,
        if (d.isConnected()) Connect.Tone.CONNECTED else Connect.Tone.FAILED, d.name + ", " + state)
    }
    is Connect.Proposal -> {
      val state = "Waiting for your approval"
      val what = when {
        d.isAddon() && d.isUpdate() -> "A change to your add-on, written in chat"
        d.isAddon() -> "An add-on the assistant wrote in chat"
        d.isUpdate() -> "An update the assistant proposed"
        else -> "A connector the assistant proposed"
      }
      bindTitledRow(view, d.title, what + "\n" + state, OWN_TILE, Connect.Tone.MOVING, d.title + ", " + state)
    }
    is OwnServer -> bindTitledRow(view, "Your own MCP server",
      "Any MCP server on the internet: a URL and, if it needs one, a key.",
      OWN_TILE, null, "Your own MCP server")
    is AskSuslik -> bindTitledRow(view, "Ask Suslik to connect another service",
      "Say which service in a new chat: the assistant drafts a connector, and you approve it here.",
      OWN_TILE, null, "Ask Suslik to connect another service")
    else -> return false
  }
  return true
}

/** The first words of the chat "Ask Suslik to connect another service" opens: he finishes the sentence. */
internal fun askStarter(): String = "Connect another service for me as my own connector: "

// ---------------------------------------------------------------- the catalog

/**
 * Add a service (docs/API.md "More connectors", "Connector framework"): Built in, the built-in connections the setup
 * step does not offer (Telegram bot, meeting notes, Tailscale) with their own rows and ways in; Services, every catalog
 * connector the server has (what it adds, its state); Your own, his own connectors, his own MCP server and "Ask Suslik
 * to connect another service" (a new chat with a starter). Reached from the setup step and Settings ▸ Connections ▸
 * Your connectors. Drawn at once from the phone's copy (or the catalog the app ships), refreshed behind it; out of
 * reach, it says so in a line.
 */
// feature: connect.list
class SusConnectorsController(context: Context, tdlib: Tdlib) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikConnectors
  override fun getName(): CharSequence = title()
  override fun screenName(): String = "connectors"

  companion object {
    fun title() = "Add a service"
  }

  private var overview: Connect.Overview? = SusConnect.known(context)
  /** The server answered on this visit or a moment ago (this run's answer); a copy from disk or the bundled catalog is not confirmed. */
  private var answered = overview?.isCached() == false

  override fun onSwitching() = render(signature())

  /** What the server confirmed of the read-only rows on this visit. */
  private val rowVisit = me.jagajaga.suslik.core.ExtensionSheet.RowVisit()

  override fun reload() = reload(rowVisit.visit())

  /** [visit]: the rows' visit as the request starts. */
  private fun reload(visit: Int): Unit = SusConnect.load(context()) { o, p ->
    if (isDestroyed) return@load
    rowVisit.answered(visit, o, p)
    if (o != null) {
      overview = o
      settleGoing(o)
      answered = true
    }
    noteReach(if (o == null) p else null)
    if (o == null && unreachable == null) answered = true // refused (not the owner, no connector): nothing better to wait for
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect catalog: " + (services(overview)?.joinToString(" ") { it.id + "=" + it.state.wire }
      ?: SusConnect.catalog(overview)?.connectors?.joinToString(" ") { it.id + "=" + it.state } ?: "none") +
      " own=" + (overview?.more?.customAvailable ?: false) + " cached=" + (overview?.isCached() ?: true) + " offline=" + (unreachable != null))
    render(signature())
    // Out of reach: no polling, the line says so (Try again, or coming back to the page, asks again).
    if (unreachable == null) schedule(o?.isMoving() == true || going.isNotEmpty())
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

  private fun signature(): String = listOf(answered, unreachable, going, overview?.cachedAt,
    Connect.catalogBuiltIns(overview).joinToString { it.id + it.state + it.detail + it.moduleOn + it.needs },
    moreSignature(SusConnect.catalog(overview)), ExtensionRow.signature(overview?.extensions)).joinToString("|") + ExtensionRow.visited(overview?.extensions, rowVisit)

  /**
   * The catalogue's services as extensions (ExtensionRow), when the server sends extensions[]: the catalog's own ones,
   * in the server's order; his own stay under Your own, and a built-in connection keeps its own row above (until its
   * migration makes it an extension too). null from an older server: the old rows.
   */
  // feature: connect.extensions
  private fun services(o: Connect.Overview?): List<me.jagajaga.suslik.core.Extensions.Extension>? =
    o?.extensions?.filter { !it.isCustom() && o.get(it.id) == null }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val o = overview
    val more = SusConnect.catalog(o)
    add(note("Each one says what it adds. Connected ones are listed in Settings ▸ Connections, where you can disconnect them."))
    reachRows(o, answered)
    val builtIns = Connect.catalogBuiltIns(o)
    if (builtIns.isNotEmpty()) {
      add(header("Built in"))
      addCard(builtIns.map { connectionRow(it) })
    }
    val extensions = services(o)
    val services = more?.catalog().orEmpty()
    if (extensions != null) {
      // and every catalogue connector the server lists only the old way: none is dropped
      val rows = ExtensionRow.items(extensions, rowVisit) + me.jagajaga.suslik.core.ExtensionSheet.oldOnly(o, services).map { connectorRow(it) }
      if (rows.isNotEmpty()) {
        add(header("Services"))
        addCard(rows)
      }
    } else if (services.isNotEmpty()) {
      add(header("Services"))
      addCard(services.map { connectorRow(it) })
    }
    if (o != null && o.more == null && answered && unreachable == null) {
      add(note("Your server offers no other services yet. Updating Suslik on your server adds them."))
      return@buildList
    }
    add(header("Your own"))
    // His own connectors (approved), then his own MCP server, then asking the assistant for another service.
    val own = more?.own().orEmpty().map { connectorRow(it) }
    when {
      more?.customAvailable == true -> addCard(own + ownServerRow() + askRow())
      more != null && more.customWhy.isNotEmpty() -> {
        addCard(own + askRow())
        add(note(more.customWhy))
      }
      else -> addCard(own + ownServerRow() + askRow()) // not known yet (the bundled catalog): a tap says why it waits
    }
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    if (bindMoreRow(item, view)) return
    val c = item.data as? Connect.Connection
    if (c != null) return bindConnection(item, view, c, isUpdate)
    view.setSuslikIconTile(0)
    view.setDataColorId(0)
    super.bind(item, view, isUpdate)
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem ?: return
    if (v.id == R.id.btn_suslikConnectRetry) { reload(); return }
    val confirmed = answered && unreachable == null
    when (val d = item.data) {
      is Connect.Connection -> if (confirmed) openConnection(d) else notYet()
      is OwnServer -> if (!confirmed || overview?.more?.customAvailable != true) notYet() else openMore(item)
      is AskSuslik -> openMore(item) // a chat: works offline too (it waits to be sent like any message)
      // a read-only row has nothing to connect once the server is back
      is ExtensionItem -> if (confirmed) openMore(item)
        else if (unreachable != null && me.jagajaga.suslik.core.ExtensionSheet.readOnly(d.e)) UI.showToast(ROW_OFFLINE, Toast.LENGTH_LONG)
        else notYet()
      else -> if (d is Connect.Connector && !confirmed) notYet() else openMore(item)
    }
  }
}

// ---------------------------------------------------------------- one connector

/**
 * One connector (docs/API.md "More connectors", "Connector framework"): what it adds and reads; its state, last run and
 * accounts, each with Disconnect; then one block per way to sign in, in the server's order: `oauth2`, a button that
 * opens the sign-in page in the browser (a Custom Tab), after which the page follows it every 1.5 s until the server's
 * callback finished it; `token`, a secure field checked as he types and Connect; `form`, its numbered steps, the link
 * where its values come from, one field per `fields[]` (secret ones as on the Secrets pages: never kept, blanked once
 * sent), Connect, the answer's `detail` when it failed, the new fields when it waits (Garmin's emailed code). An older
 * server sends no ways: its fields are the form. Kind `keys`: "Set the <label>…" into Settings ▸ Secrets. Then "Add to
 * memory" (off by default: nothing is imported until he turns it on) and, for his own connectors, Turn off / Turn on
 * (signed) and Delete (signed).
 */
// feature: connect.list
class SusConnectorController(context: Context, tdlib: Tdlib, private val cid: String) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikConnector
  override fun getName(): CharSequence = connector?.title ?: cid
  override fun screenName(): String = "connector-$cid"

  private var connector: Connect.Connector? = SusConnect.catalog(SusConnect.known(context))?.get(cid)
  private var answered = SusConnect.known(context)?.isCached() == false
  /** The last Connect: sending (with how long it may take), or what went wrong (the server's sentence). */
  private var sending = false
  private var failure: String? = null
  /** The browser sign-in is out: until when the page follows it fast (ms; 0 none). */
  private var browserUntil = 0L
  /** "Add to memory" flipped: where it goes, until the server says it got there. */
  private var memoryGoing: Boolean? = null
  /** Restart (one of his own modules): the request is out. */
  private var restarting = false
  /** Restarted: until when the page waits for it to answer again (ms; 0 none). */
  private var restartedUntil = 0L
  /** The status row's tone as drawn: its tile follows it (blue while something is under way, not the old red). */
  private var statusTone: Connect.Tone? = null

  /** The form's rows, by field name: kept while the fields stay the same (what he types survives a poll). */
  private var form: List<Pair<Connect.Field, ListItem>> = emptyList()
  private var formKey = ""
  private val checks = mutableMapOf<String, ListItem>()
  /** The `token` way's field, its row and its check (null without one). */
  private var token: Pair<Connect.Field, ListItem>? = null
  private var tokenCheck: ListItem? = null

  private val secretIds = intArrayOf(R.id.edit_suslikConnectorSecret0, R.id.edit_suslikConnectorSecret1, R.id.edit_suslikConnectorSecret2, R.id.edit_suslikConnectorSecret3)
  private val textIds = intArrayOf(R.id.edit_suslikConnectorText0, R.id.edit_suslikConnectorText1, R.id.edit_suslikConnectorText2, R.id.edit_suslikConnectorText3)
  private val checkIds = intArrayOf(R.id.btn_suslikConnectorCheck0, R.id.btn_suslikConnectorCheck1, R.id.btn_suslikConnectorCheck2, R.id.btn_suslikConnectorCheck3)

  init {
    syncForm(connector) // drawn at once from the phone's copy (or the bundled catalog), refreshed behind it
  }

  override fun reload() = SusConnect.load(context()) { o, p ->
    if (isDestroyed) return@load
    if (o != null) {
      // While Connect is out, its answer decides what comes next (a poll would show the form from before it).
      if (!sending) SusConnect.catalog(o)?.get(cid)?.let { connector = it }
      answered = true
    }
    noteReach(if (o == null) p else null)
    show()
    // A module with fixes waiting: self-admin's own requests, so each opens its signed card (no other way to approve).
    if (connector?.care?.pending?.isNotEmpty() == true && !SusSecrets.hidden) SusSecrets.loadSelfadmin(null) { if (!isDestroyed) show() }
  }

  private fun show() {
    val c = connector
    if (c != null && (c.isConnected() || c.state == "failed")) browserUntil = 0L
    if (memoryGoing != null && c?.memory?.let { memoryState(it).on } == memoryGoing) memoryGoing = null
    if (c != null && c.isConnected()) restartedUntil = 0L
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect connector $cid: state=${c?.state} fields=${c?.fields?.joinToString(",") { it.name }} " +
      "ways=${c?.ways()?.joinToString(",") { it.kind }} memory=${c?.memory?.let { me.jagajaga.suslik.core.MemorySources.stateOf(it).on }} on=${c?.on} " +
      "accounts=${c?.accounts?.size ?: 0} sending=$sending browser=${browsing()} failed=${failure != null} offline=${unreachable != null}")
    syncForm(c)
    render(listOf(answered, unreachable, sending, failure, browsing(), memoryGoing, restarting, waitingRestart(), SusFollow.status(restartKey())?.phase, c?.state, c?.detail, c?.on, c?.needsSignin, c?.memory?.let { me.jagajaga.suslik.core.MemorySources.stateOf(it).on }, c?.memory?.let { me.jagajaga.suslik.core.MemorySources.stateOf(it).count },
      c?.lastRun?.at, c?.accounts?.joinToString { it.label + it.name }, formKey, c?.needsKeys?.keys, careKey(c)).joinToString("|"))
    if (unreachable == null) schedule(sending || browsing() || c?.state == "waiting" || memoryGoing != null || restarting || waitingRestart())
  }

  private fun browsing(): Boolean = browserUntil > System.currentTimeMillis()

  private fun waitingRestart(): Boolean = restartedUntil > System.currentTimeMillis()

  private fun restartKey() = "restart:$cid"

  /**
   * A restart followed from here moved on (also after this page was closed and opened again); with its outcome the page
   * asks again, so its state, resources and history say the same as the line.
   */
  private val followed: () -> Unit = { if (!isDestroyed) { if (SusFollow.status(restartKey())?.isOver() == true) reload() else show() } }

  init {
    SusFollow.listen(followed)
  }

  override fun destroy() {
    SusFollow.unlisten(followed)
    super.destroy()
  }

  /** New fields (another form, as Garmin's code after the password): new rows, and nothing typed carries over. */
  private fun syncForm(c: Connect.Connector?) {
    val ways = c?.ways().orEmpty()
    val formShown = c != null && c.offersForm() && (ways.isEmpty() || ways.any { it.kind == Connect.Auth.FORM })
    val fields = if (formShown) c!!.fields.take(4) else emptyList()
    val tokenField = if (c != null && c.offersSignIn()) ways.firstOrNull { it.kind == Connect.Auth.TOKEN }?.field else null
    val key = fields.joinToString(",") { it.name + it.secret } + "|" + (tokenField?.name ?: "")
    if (key == formKey) return
    forgetTyped()
    formKey = key
    checks.clear()
    var s = 0
    var t = 0
    form = fields.map { f ->
      val row = if (f.secret) secretRow(secretIds[s++], f.label, 512)
        else ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, textIds[t++], 0, f.label).setStringValue("")
          .setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(512)))
      if (f.pattern.isNotEmpty() || f.hint.isNotEmpty() || f.placeholder.isNotEmpty()) {
        checks[f.name] = checkRow(checkIds[checks.size], checkText(f, "")).setData(f)
      }
      f to row
    }
    token = tokenField?.let { it to secretRow(R.id.edit_suslikConnectorToken, it.label, 512) }
    tokenCheck = tokenField?.takeIf { it.pattern.isNotEmpty() || it.hint.isNotEmpty() }?.let {
      checkRow(R.id.btn_suslikConnectorTokenCheck, checkText(it, "")).setData(it)
    }
  }

  /** What he typed in [f]'s field (a secret one from the draft, never from the row). */
  private fun typed(f: Connect.Field, row: ListItem): String = if (f.secret) draft.peek(fieldName(row)) else row.stringValue.orEmpty()

  private fun checkText(f: Connect.Field, typed: String): String = when {
    typed.isEmpty() -> f.hint.ifEmpty { "for example " + f.placeholder }
    f.accepts(typed) -> "Looks right"
    else -> "Not yet: " + f.hint.ifEmpty { "for example " + f.placeholder }
  }

  /** The header over a way to sign in, by its kind; "Or …" after the first. */
  private fun wayHeader(a: Connect.Auth, first: Boolean): String = when (a.kind) {
    Connect.Auth.OAUTH -> if (first) "Sign in in the browser" else "Or sign in in the browser"
    Connect.Auth.TOKEN -> if (first) "Paste a token" else "Or paste a token"
    Connect.Auth.FORM -> if (first) "Your details" else "Or with your details"
    else -> "No sign-in needed"
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val c = connector
    if (c == null) {
      add(note(if (unreachable != null) ROW_OFFLINE else "Loading…"))
      if (unreachable != null) addCard(listOf(action(R.id.btn_suslikConnectRetry, R.drawable.baseline_refresh_24, "Try again")))
      return@buildList
    }
    add(note(c.blurb))
    // Its state and accounts: the server's sentence, red when it failed; the last Connect's problem first.
    val rows = mutableListOf<ListItem>()
    val state = when {
      sending -> "Connecting… The server checks with ${c.title}; this can take up to two minutes."
      restarting -> "Restarting ${c.title}…"
      failure != null -> failure!!
      // a restart is over when it answers again: its line until then, and its outcome after
      // its outcome for two minutes, unless it has failed again since (then its own state)
      SusFollow.status(restartKey())?.let { !it.isOver() || System.currentTimeMillis() / 1000 - it.at < 120 && Connect.tone(c) != Connect.Tone.FAILED } == true ->
        SusFollow.status(restartKey())!!.let { st ->
          // under way: what it is doing, since when; then its outcome
          if (st.phase == ActionStatus.Phase.RUNNING && st.at > 0) "Restarting since " + me.jagajaga.suslik.core.When.time(st.at) else SusFollow.line(context(), st)
        }
      browsing() && !c.isConnected() -> "Waiting for you to sign in to ${c.title} in the browser…"
      else -> connectorState(c).ifEmpty { "Not confirmed yet" }
    }
    val tone = if (sending || restarting || ((browsing() || waitingRestart()) && !c.isConnected())) Connect.Tone.MOVING else if (failure != null) Connect.Tone.FAILED else Connect.tone(c)
    statusTone = tone
    rows += multi(R.id.btn_suslikConnectorStatus, when (tone) {
      Connect.Tone.CONNECTED -> R.drawable.baseline_check_circle_24
      Connect.Tone.FAILED -> R.drawable.baseline_error_24
      Connect.Tone.MOVING -> R.drawable.baseline_sync_24
      else -> extensionIcon(c.id)
    }, "Status", state, red = tone == Connect.Tone.FAILED)
    // One of his own modules that is on: Restart, right under the state that may ask for it ("… Tap Restart").
    if (c.restartable) rows += action(R.id.btn_suslikConnectorRestart, R.drawable.baseline_refresh_24,
      if (restarting) "Restarting…" else "Restart", red = tone == Connect.Tone.FAILED && !restarting)
    c.lastRun?.let { r ->
      rows += multi(R.id.btn_suslikConnectorRun, runIcon(r.end), "Last run", r.line(moment(context(), r.at)), red = r.end.failed())
    }
    c.accounts.forEach { a ->
      rows += valued(0, R.drawable.baseline_account_circle_24, a.name.ifEmpty { a.label }, if (a.name.isNotEmpty() && a.label.isNotEmpty() && a.label != c.id) "nickname " + a.label else "")
      rows += action(R.id.btn_suslikConnectorDisconnect, R.drawable.baseline_link_off_24, "Disconnect", red = true).setData(a)
    }
    addCard(rows)
    if (unreachable != null) add(note(ROW_OFFLINE))
    if (c.reads.isNotEmpty()) add(note(c.reads))
    c.care?.let { addCare(c, it) }
    // Kind keys: what is missing, set in Settings ▸ Secrets (the Connections rows' own way).
    if (c.isKeys()) {
      if (c.needsKeys.isNotEmpty()) {
        add(header("Set a key"))
        addCard(c.needsKeys.map { (key, label) ->
          valued(R.id.btn_suslikConnectorKey, R.drawable.baseline_vpn_key_24, "Set the ${label.ifEmpty { "key" }}…",
            "Not set yet").setData(key).setTextColorId(ColorId.textNegative)
        })
        add(note(KEYS_NOTE))
      }
      addSteps(c)
      addMemory(c)
      return@buildList
    }
    if (!sending) {
      val ways = c.ways()
      if (ways.isEmpty()) addForm(c, if (c.isConnected()) "Add another" else "How to connect", legacy = true)
      else if (c.offersSignIn() || form.isNotEmpty()) ways.forEachIndexed { i, a -> addWay(c, a, wayHeader(a, i == 0)) }
    }
    addMemory(c)
    addOwn(c)
  }

  /** What the module-care sections show: a rebuild when any of it changes. */
  private fun careKey(c: Connect.Connector?): String {
    val care = c?.care ?: return ""
    return care.usage.joinToString { "${it.container}:${it.pids}:${it.memMb}:${it.cpuPct}" } + "/" + care.history.firstOrNull()?.at + "/" +
      fixes(c).joinToString { it.optString("id") + it.optLong("expires") }
  }

  /**
   * The fixes waiting for him on this module: each of care.pending as self-admin lists it (so it opens the signed card),
   * then self-admin's other requests that name this module; one the secure view does not have yet is drawn from care.
   */
  private fun fixes(c: Connect.Connector): List<JSONObject> {
    val waiting = SusSecrets.selfadmin?.optJSONArray("pending").objects()
    val out = mutableListOf<JSONObject>()
    c.care?.pending.orEmpty().forEach { f ->
      out += waiting.firstOrNull { it.optString("id") == f.id }
        ?: JSONObject().put("id", f.id).put("sentence", f.sentence).put("tier", f.tier).put("expires", f.expires)
    }
    waiting.filter { it.optString("module") == c.id && out.none { o -> o.optString("id") == it.optString("id") } }.forEach { out += it }
    return out
  }

  /**
   * One of his own modules (the gateway's care object): Resources (per container, now vs at start vs the limit, in the
   * warning colour when it nears the limit or keeps growing), History (newest first), and Waiting for you: the
   * assistant's fixes, each the self-admin request it is, approved on its signed card as anywhere else.
   */
  private fun MutableList<ListItem>.addCare(c: Connect.Connector, care: Connect.Care) {
    if (care.usage.isNotEmpty()) {
      add(header("Resources"))
      val named = care.usage.size > 1
      care.usage.forEach { u ->
        val of = if (named && u.container.isNotEmpty()) " · " + Connect.partName(u.container, c.id) else ""
        val rows = mutableListOf<ListItem>()
        Connect.pidsLine(u).takeIf { it.isNotEmpty() }?.let {
          rows += multi(0, if (u.pidsHigh()) R.drawable.baseline_warning_24 else R.drawable.baseline_layers_24, "Processes$of", it, red = u.pidsHigh())
        }
        Connect.memLine(u).takeIf { it.isNotEmpty() }?.let {
          rows += multi(0, if (u.memHigh()) R.drawable.baseline_warning_24 else R.drawable.baseline_storage_24, "Memory$of", it, red = u.memHigh())
        }
        Connect.cpuLine(u).takeIf { it.isNotEmpty() }?.let { rows += multi(0, R.drawable.baseline_data_usage_24, "CPU$of", it) }
        addCard(rows)
      }
      val hot = care.usage.any { it.pidsHigh() || it.memHigh() }
      val at = care.usage.maxOf { it.at }
      add(note(listOfNotNull(
        if (hot) "Red: near its limit, or far more processes than it started with. It may be leaking; ask the assistant to look at it." else null,
        if (at > 0) "Measured " + Updates.ago(System.currentTimeMillis() - at * 1000L) + "." else null).joinToString(" ").ifEmpty { "Now, at start and its limit." }))
    }
    if (care.history.isNotEmpty()) {
      add(header("History"))
      val now = System.currentTimeMillis()
      // The container only when the module has several: one name on every line says nothing.
      val several = (care.usage.map { it.container } + care.history.map { it.container }).filter { it.isNotEmpty() }.toSet().size > 1
      addCard(care.history.map { e ->
        multi(0, R.drawable.baseline_history_24, listOf(if (e.at > 0) Updates.ago(now - e.at * 1000L) else "", if (e.by.isNotEmpty()) "by " + e.by else "",
          if (several) Connect.partName(e.container, c.id) else "").filter { it.isNotEmpty() }.joinToString(" · "), Connect.eventLine(e))
      })
    }
    val fixes = fixes(c)
    if (fixes.isNotEmpty()) {
      add(header("Waiting for you (${fixes.size})"))
      addCard(fixes.map { requestRow(R.id.btn_suslikConnectorFix, it) })
      add(note("Tap one to read it, then approve or deny it. Approving asks for your fingerprint, face or passcode, and the server checks it."))
    }
  }

  /** A waiting fix: its signed card when self-admin lists it, else the list of everything waiting for him. */
  private fun openFix(p: JSONObject) {
    val id = p.optString("id")
    val listed = SusSecrets.selfadmin?.optJSONArray("pending").objects().any { it.optString("id") == id }
    navigateTo(if (listed) SusRequestController(context(), tdlib, id) else SusSelfAdminController(context(), tdlib))
  }

  /**
   * A connector's form (Garmin's email and password): its steps, link, fields, Connect. An older server's only way
   * ([legacy]): under "How to connect" (or "Add another"), the fields under their own "Your details".
   */
  private fun MutableList<ListItem>.addForm(c: Connect.Connector, title: String, legacy: Boolean) {
    if (form.isEmpty()) return
    add(header(title))
    addSteps(c)
    if (legacy) add(header("Your details"))
    form.forEach { (f, row) -> addCard(listOfNotNull(row, checks[f.name])) }
    if (form.any { it.first.secret }) add(note(secretNote()))
    addCard(listOf(action(R.id.btn_suslikConnectorConnect, R.drawable.baseline_check_24, "Connect")))
  }

  private fun secretNote() = "Sent to your server once; never kept on this phone or shown again."

  /** One way to sign in, by the kind the server sent. */
  private fun MutableList<ListItem>.addWay(c: Connect.Connector, a: Connect.Auth, title: String) {
    when (a.kind) {
      Connect.Auth.OAUTH -> {
        add(header(title))
        addCard(listOf(action(R.id.btn_suslikConnectorOauth, R.drawable.baseline_open_in_browser_24, a.label.ifEmpty { "Sign in" })))
        if (a.steps.isNotEmpty()) add(note(numbered(a.steps)))
      }
      Connect.Auth.TOKEN -> {
        val (_, row) = token ?: return
        add(header(title))
        if (a.steps.isNotEmpty()) add(note(numbered(a.steps)))
        addCard(listOfNotNull(row, tokenCheck))
        add(note(secretNote()))
        addCard(listOf(action(R.id.btn_suslikConnectorToken, R.drawable.baseline_check_24, a.label.ifEmpty { "Connect" })))
      }
      Connect.Auth.FORM -> addForm(c, title, legacy = false)
      Connect.Auth.NONE -> {
        add(header(title))
        add(note(a.label.ifEmpty { "It needs no account or key." }))
      }
    }
  }

  private fun numbered(steps: List<String>): String = steps.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n")

  private fun MutableList<ListItem>.addSteps(c: Connect.Connector) {
    if (c.steps.isNotEmpty()) add(note(numbered(c.steps)))
    c.link?.let { l -> addCard(listOf(action(R.id.btn_suslikConnectorLink, R.drawable.baseline_open_in_browser_24, l.title.ifEmpty { "Open the page" }))) }
  }

  /** "Add to memory" (off by default): what is in memory, or what is fetched and ready; the cap counts it once on. */
  private fun MutableList<ListItem>.addMemory(c: Connect.Connector) {
    val m = c.memory ?: return
    if (!c.isKnown()) return
    val on = memoryGoing ?: memoryState(m).on == true
    add(header("Memory"))
    addCard(listOf(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER, R.id.btn_suslikConnectorMemory, R.drawable.baseline_psychology_24,
      "Add to memory", false).setData(m)))
    add(note(if (on) "Each new day goes into Suslik's memory and counts toward your cap. Turn it off to stop; what is in memory stays."
      else "Off: nothing goes into memory. Fetching costs nothing; importing counts toward your cap once you turn it on."))
  }

  /** Its memory state: the sources list's (cx-<id>), else Connections' copy in the same shape. */
  private fun memoryState(m: Connect.MemoryState) =
    me.jagajaga.suslik.memory.SusSourcesStore.stateOf(context(), "cx-$cid") { me.jagajaga.suslik.core.MemorySources.stateOf(m) }

  /** His own connector: Turn off (unsigned) or Turn on (signed), and Delete (signed). */
  private fun MutableList<ListItem>.addOwn(c: Connect.Connector) {
    if (!c.isCustom() || !c.isKnown()) return
    add(header("Your connector"))
    addCard(listOf(
      if (c.on) action(R.id.btn_suslikConnectorTurnOff, R.drawable.baseline_cancel_24, "Turn off")
      else action(R.id.btn_suslikConnectorTurnOn, R.drawable.baseline_check_24, "Turn on"),
      action(R.id.btn_suslikConnectorDelete, R.drawable.baseline_delete_24, "Delete", red = true)))
    add(note("Turning it on and deleting it are signed changes, confirmed on this phone as for Secrets."))
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setDrawModifier(null)
    view.setSuslikIconTile(when (item.id) {
      R.id.btn_suslikConnectorStatus -> connector?.let { if (statusTone == Connect.Tone.MOVING && !it.isCustom()) toneTile(Connect.Tone.MOVING) else connectorTile(it) } ?: 0
      R.id.btn_suslikConnectorMemory -> MEMORY_TILE
      else -> 0
    })
    val m = item.data as? Connect.MemoryState
    if (m != null && item.id == R.id.btn_suslikConnectorMemory) {
      // its source's state, as the Memory page and the source's own page show it
      val st = memoryState(m)
      val on = memoryGoing ?: (st.on == true)
      view.setData(if (memoryGoing != null) (if (on) "Turning on…" else "Turning off…") else me.jagajaga.suslik.core.MemoryPage.connectorValue(st, null))
      view.setDataColorId(if (memoryGoing != null) ColorId.textNeutral else 0)
      view.toggler.setRadioEnabled(on, isUpdate)
      return
    }
    val f = item.data as? Connect.Field
    if (f != null) {
      val row = if (item.id == R.id.btn_suslikConnectorTokenCheck) token?.second else form.firstOrNull { it.first.name == f.name }?.second
      val typed = row?.let { typed(f, it) }.orEmpty()
      bindCheckRow(view, checkText(f, typed), when {
        typed.isEmpty() -> 0
        f.accepts(typed) -> ColorId.textSecure
        else -> ColorId.textNegative
      })
      return
    }
    view.setDataColorId(0)
    super.bind(item, view, isUpdate)
  }

  override fun onText(id: Int, item: ListItem, text: String) {
    super.onText(id, item, text)
    if (id == R.id.edit_suslikConnectorToken) {
      tokenCheck?.let { check -> getRecyclerView().post { if (ready) refresh(check.id) } }
      return
    }
    val f = form.firstOrNull { it.second.id == id }?.first ?: return
    val check = checks[f.name] ?: return
    // Called also while the list binds the field: the row is refreshed after that layout, not inside it.
    getRecyclerView().post { if (ready) refresh(check.id) }
  }

  override fun editRow(item: ListItem, edit: MaterialEditTextGroup) {
    super.editRow(item, edit)
    // Plain fields: no suggestions or capitals (nicknames, emails, codes), in the page's own font.
    if (item.id in textIds) edit.editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikConnectRetry -> reload()
      R.id.btn_suslikConnectorLink -> connector?.link?.let { openBrowser(it.url) }
      R.id.btn_suslikConnectorKey -> ((v.tag as? ListItem)?.data as? String)?.let { navigateTo(SusSecretKeyController(context(), tdlib, it)) }
      R.id.btn_suslikConnectorConnect -> connect()
      R.id.btn_suslikConnectorOauth -> signInInBrowser()
      R.id.btn_suslikConnectorToken -> sendToken()
      R.id.btn_suslikConnectorMemory -> setMemory()
      R.id.btn_suslikConnectorRestart -> restart()
      R.id.btn_suslikConnectorFix -> ((v.tag as? ListItem)?.payload as? JSONObject)?.let { openFix(it) }
      R.id.btn_suslikConnectorTurnOff -> turnOff()
      R.id.btn_suslikConnectorTurnOn -> turnOn()
      R.id.btn_suslikConnectorDelete -> delete()
      R.id.btn_suslikConnectorDisconnect -> ((v.tag as? ListItem)?.data as? Connect.MoreAccount)?.let { disconnect(it) }
    }
  }

  /** Connect: every field checked first; then the values, taken (and blanked) at once, sent once. */
  private fun connect() {
    val c = connector ?: return
    if (sending) return
    if (unreachable != null) return explainOffline()
    val bad = form.firstOrNull { (f, row) -> !f.accepts(typed(f, row)) }
    if (bad != null) return UI.showToast(bad.first.label + ": " + checkText(bad.first, typed(bad.first, bad.second)), Toast.LENGTH_LONG)
    val secrets = takeTyped(*form.filter { it.first.secret }.map { it.second }.toTypedArray())
    val values = JSONObject()
    form.forEach { (f, row) -> values.put(f.name, (if (f.secret) secrets[row] else row.stringValue).orEmpty().trim()) }
    form.filter { !it.first.secret }.forEach { setField(it.second, "") }
    sending = true
    failure = null
    show()
    SusConnect.call("POST", "${Connect.BASE}/more/${c.id}", JSONObject().put("values", values), SusConnect.SLOW_SECONDS) { r -> answer(r) }
  }

  /** The `token` way: checked first, then taken (and blanked) and sent once, as POST …/more/:id/token {token}. */
  private fun sendToken() {
    val c = connector ?: return
    val (f, row) = token ?: return
    if (sending) return
    if (unreachable != null) return explainOffline()
    val typedNow = draft.peek(fieldName(row))
    if (!f.accepts(typedNow)) return UI.showToast(f.label + ": " + checkText(f, typedNow), Toast.LENGTH_LONG)
    val value = takeTyped(row)[row].orEmpty().trim()
    sending = true
    failure = null
    show()
    SusConnect.call("POST", Connect.tokenPath(c.id), JSONObject().put("token", value), SusConnect.SLOW_SECONDS) { r -> answer(r) }
  }

  /** The `oauth2` way: the server makes the page (its state and PKCE bound to this phone), the browser opens it, the page follows. */
  private fun signInInBrowser() {
    val c = connector ?: return
    if (sending) return
    if (unreachable != null) return explainOffline()
    sending = true
    failure = null
    show()
    SusConnect.call("POST", Connect.oauthPath(c.id), JSONObject()) { r ->
      sending = false
      if (isDestroyed) return@call
      val url = if (r.ok()) r.json()?.optString("url").orEmpty() else ""
      val given = url.isNotEmpty()
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect connector oauth $cid ok=$given ${r.problem?.code ?: ""}")
      if (url.isEmpty()) {
        failure = r.problem?.message?.ifEmpty { null } ?: "Your server gave no sign-in page."
        return@call show()
      }
      // Ten minutes, as long as the server keeps the sign-in's state; back from the browser the page reloads at once.
      browserUntil = System.currentTimeMillis() + 10 * 60_000L
      show()
      // The demo has no network: its server finishes the sign-in by itself a moment later.
      if (!SusDemo.isActive) openBrowser(url)
    }
  }

  private fun answer(r: SecretsClient.Result) {
    sending = false
    if (isDestroyed) return
    val next = if (r.ok()) Connect.connector(r.json()) else null
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect connector answer $cid ${next?.state ?: r.problem?.code}")
    if (next == null) {
      failure = r.problem?.message?.ifEmpty { null } ?: "Something went wrong."
      return show()
    }
    connector = next
    failure = if (next.state == "failed") next.detail.ifEmpty { "It did not connect." } else null
    if (next.isConnected() && next.memory == null) {
      UI.showToast(next.detail.ifEmpty { "Connected." }, Toast.LENGTH_SHORT)
      navigateBack()
      return
    }
    // A connector with memory stays: "Add to memory" is the next thing he decides.
    if (next.isConnected()) UI.showToast(next.detail.ifEmpty { "Connected." }, Toast.LENGTH_SHORT)
    show()
  }

  /** "Add to memory": the source's own switch (PUT /api/v1/memory/sources/cx-<id>, as on the Memory page), drawn at once. */
  private fun setMemory() {
    val c = connector ?: return
    val m = c.memory ?: return
    if (unreachable != null) return explainOffline()
    if (memoryGoing != null) return
    val to = memoryState(m).on != true
    memoryGoing = to
    show()
    val req = MemorySources.setMemory("cx-" + c.id, to)
    SusConnect.call(req.method, req.path, JSONObject(req.body)) { r ->
      if (isDestroyed) return@call
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect connector memory $cid on=$to ok=${r.ok()} ${r.problem?.code ?: ""}")
      if (!r.ok()) {
        memoryGoing = null
        failed(r)
      }
      reload()
    }
  }

  /**
   * Restart: one of his own modules that stopped answering (POST /api/v1/connect/:id/restart), behind a question; the
   * page then follows it fast until it answers again (up to 90 s), or shows why it was not restarted.
   */
  private fun restart() {
    val c = connector ?: return
    if (restarting) return
    if (unreachable != null) return explainOffline()
    confirm("Restart ${c.title}? It stops for a moment and starts again; this page shows when it answers.",
      "Restart", R.drawable.baseline_refresh_24) {
      restarting = true
      failure = null
      show()
      SusConnect.call("POST", Connect.restartPath(c.id), JSONObject(), SusConnect.SLOW_SECONDS) { r ->
        restarting = false
        if (isDestroyed) return@call
        if (SusDemo.isActive) android.util.Log.i("Suslik", "connect connector restart $cid ok=${r.ok()} ${r.problem?.code ?: ""}")
        if (r.ok()) {
          // asked, not done: running until it answers again (followed even when this page closes), else no outcome
          val asked = System.currentTimeMillis() / 1000
          val ctx = context().applicationContext
          val id = cid
          restartedUntil = System.currentTimeMillis() + 5 * 60_000L
          SusFollow.follow(restartKey(), ActionStatus.running(asked), 3_000L, 5 * 60_000L) { done ->
            SusConnect.load(ctx) { o, _ ->
              val now = SusConnect.catalog(o)?.get(id)
              // back when the server says it answers again (connected and fine, not only "up")
              done(if (now != null && now.isConnected() && Connect.tone(now) == Connect.Tone.CONNECTED) ActionStatus.done(System.currentTimeMillis() / 1000, "it answers again") else null)
            }
          }
          reload()
        } else {
          failure = r.problem?.message?.ifEmpty { null } ?: "${c.title} was not restarted."
          show()
        }
      }
    }
  }

  /** Turn off: unsigned (it only takes power away), behind a question. */
  private fun turnOff() {
    val c = connector ?: return
    confirm("Turn ${c.title} off? It stops fetching; its sign-in and what is in memory stay. Turning it on again is a signed change.",
      "Turn off", R.drawable.baseline_cancel_24) {
      SusConnect.call("PUT", "${Connect.BASE}/more/${c.id}", JSONObject().put("on", false)) { r ->
        if (isDestroyed) return@call
        Connect.connector(r.json())?.takeIf { r.ok() }?.let { connector = it } ?: failed(r)
        show()
      }
    }
  }

  /** Turn on: the signed connector.on {id, digest} (the digest of what is installed, as the server sent it). */
  private fun turnOn() {
    val c = connector ?: return
    SusSecrets.send(this, "connector.on", JSONObject().put("id", c.id).put("digest", c.digest), "Turn on ${c.title}") { reload() }
  }

  /** Delete: signed connector.delete {id, data}; he chooses whether what it put into memory stays or goes. */
  private fun delete() {
    val c = connector ?: return
    showOptions("Delete ${c.title}? It stops for good and its sign-in is forgotten. What it put into memory:",
      intArrayOf(R.id.btn_suslikConnectorKeep, R.id.btn_suslikConnectorForget, R.id.btn_cancel),
      arrayOf("Delete, keep it in memory", "Delete and remove it from memory",
        context().getString(R.string.Cancel)),
      intArrayOf(org.thunderdog.challegram.navigation.ViewController.OptionColor.RED, org.thunderdog.challegram.navigation.ViewController.OptionColor.RED,
        org.thunderdog.challegram.navigation.ViewController.OptionColor.NORMAL),
      intArrayOf(R.drawable.baseline_delete_24, R.drawable.baseline_delete_forever_24, R.drawable.baseline_cancel_24)) { _, id ->
      val data = when (id) { R.id.btn_suslikConnectorKeep -> "keep"; R.id.btn_suslikConnectorForget -> "forget"; else -> null }
      if (data != null) SusSecrets.send(this, "connector.delete", JSONObject().put("id", c.id).put("data", data), "Delete ${c.title}") { change ->
        if (change?.ok() == true && !isDestroyed) navigateBack() else reload()
      }
      true
    }
  }

  private fun disconnect(a: Connect.MoreAccount) {
    val c = connector ?: return
    confirm("Disconnect ${a.name.ifEmpty { a.label }}? The assistant stops reading it.",
      "Disconnect", R.drawable.baseline_link_off_24) {
      SusConnect.call("DELETE", "${Connect.BASE}/more/${c.id}?account=" + android.net.Uri.encode(a.label), null) { r ->
        if (isDestroyed) return@call
        val next = if (r.ok()) Connect.connector(r.json()) else null
        if (next == null) failed(r) else connector = next
        if (SusDemo.isActive) android.util.Log.i("Suslik", "connect connector disconnect $cid ok=${next != null}")
        show()
      }
    }
  }

  /** suslik://settings/demo-connector-fill: test values in the open form (adb typing drops characters). */
  fun fillDemo(): Boolean {
    if (form.isEmpty() && token == null) return false
    form.forEach { (f, row) ->
      val v = when (f.name) {
        "label" -> "lakeside"
        "token" -> "xoxp-" + "1234567890-0987654321-DemoToken"
        "email" -> "adrian@example.com"
        "password" -> "demo-password"
        "code" -> "123456"
        else -> f.placeholder.ifEmpty { "demo" }
      }
      if (f.secret) fillTyped(row, v) else setField(row, v)
    }
    token?.let { (_, row) -> fillTyped(row, "DEMO" + "personal-token-0123456789") }
    getRecyclerView().post { if (ready) { checks.values.forEach { refresh(it.id) }; tokenCheck?.let { refresh(it.id) } } }
    return true
  }

  private companion object {
    /** "Add to memory"'s tile: the Memory page's. */
    val MEMORY_TILE = 0xFFFF8A3D.toInt()
  }
}

// ---------------------------------------------------------------- his own MCP server

/**
 * Your own MCP server (docs/API.md "More connectors", custom): a name, the server's URL, the header and its value
 * (secret, optional), the trust warning, Add. The server connects to it and lists its tools before it adds it (up to
 * ~45 s, bounded here): "Checking the server…", then its sentence when it did not work. The value is sent once and
 * never kept or shown.
 */
// feature: connect.custom_mcp
class SusCustomMcpController(context: Context, tdlib: Tdlib) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikCustomMcp
  override fun getName(): CharSequence = "Your own MCP server"
  override fun screenName(): String = "custom-mcp"

  private val name = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikCustomName, 0, "Name, e.g. Linear")
    .setStringValue("").setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(40)))
  private val url = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikCustomUrl, 0, "Server URL: https://…/mcp")
    .setStringValue("").setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(500)))
  private val urlCheck = checkRow(R.id.btn_suslikCustomUrlCheck)
  private val headerName = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikCustomHeader, 0, "Header")
    .setStringValue("Authorization").setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(64)))
  private val value = secretRow(R.id.edit_suslikCustomValue, "Value: Bearer … (optional)", 4096)

  private var checking = false
  private var failure: String? = null

  override fun reload() {
    // Nothing to load: the page is a form. Whether the server is in reach (Add says so when it is not).
    SusConnect.load(context()) { o, p ->
      if (isDestroyed) return@load
      val was = unreachable
      noteReach(if (o == null) p else null)
      if (was != unreachable) rebuild()
    }
  }

  private fun urlText(): String {
    val t = url.stringValue.orEmpty().trim()
    return when {
      t.isEmpty() -> "https:// and the server's MCP address"
      Connect.mcpUrlOk(t) -> Connect.hostOf(t)
      else -> "Not yet: an https:// address"
    }
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    add(note("Any MCP server on the internet: a URL and, if it needs one, a key."))
    if (checking || failure != null) {
      addCard(listOf(if (checking) multi(R.id.btn_suslikCustomStatus, R.drawable.baseline_sync_24, "Checking",
        "Checking the server… Your server connects to it and lists its tools; this can take up to two minutes.")
        else multi(R.id.btn_suslikCustomStatus, R.drawable.baseline_error_24, "It was not added", failure!!, red = true)))
    }
    if (unreachable != null) add(note(ROW_OFFLINE))
    add(header("Server"))
    urlCheck.setStringValue(urlText())
    addCard(listOf(name, url, urlCheck))
    add(header("Key, if it needs one"))
    addCard(listOf(headerName, value))
    add(note("Kept on your server; never shown again and never given to the assistant."))
    add(note("The assistant can read everything this server returns, and the server sees what the assistant sends it. Add only servers you trust."))
    if (!checking) addCard(listOf(action(R.id.btn_suslikCustomAdd, R.drawable.baseline_add_24, "Add")))
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setDrawModifier(null)
    view.setSuslikIconTile(0)
    if (item.id == urlCheck.id) {
      val t = url.stringValue.orEmpty().trim()
      bindCheckRow(view, urlText(), if (t.isNotEmpty() && !Connect.mcpUrlOk(t)) ColorId.textNegative else 0)
      return
    }
    view.setDataColorId(0)
    super.bind(item, view, isUpdate)
  }

  override fun onText(id: Int, item: ListItem, text: String) {
    super.onText(id, item, text)
    if (id == url.id) getRecyclerView().post { if (ready) refresh(urlCheck.id) }
  }

  override fun editRow(item: ListItem, edit: MaterialEditTextGroup) {
    super.editRow(item, edit)
    when (item.id) {
      R.id.edit_suslikCustomUrl -> edit.editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
      R.id.edit_suslikCustomHeader -> edit.editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikCustomAdd -> add()
    }
  }

  private fun add() {
    if (checking) return
    if (unreachable != null) return explainOffline()
    val n = name.stringValue.orEmpty().trim()
    val u = url.stringValue.orEmpty().trim()
    val h = headerName.stringValue.orEmpty().trim()
    if (!Connect.customNameOk(n)) return UI.showToast("Give it a name, up to 40 characters.", Toast.LENGTH_LONG)
    if (!Connect.mcpUrlOk(u)) return UI.showToast("The server URL is an https:// address.", Toast.LENGTH_LONG)
    if (!Connect.headerNameOk(h)) return UI.showToast("A header's name is letters, digits and dashes, e.g. Authorization.", Toast.LENGTH_LONG)
    if (h.isEmpty() && draft.peek(fieldName(value)).isNotEmpty()) return UI.showToast("Name the header the value goes in, e.g. Authorization.", Toast.LENGTH_LONG)
    // Taken and blanked now: the value lives only in the request from here on.
    val secret = takeTyped(value)[value].orEmpty().trim()
    checking = true
    failure = null
    rebuild()
    SusConnect.call("POST", "${Connect.BASE}/custom", JSONObject().put("name", n).put("url", u).put("header", h).put("value", secret), SusConnect.SLOW_SECONDS) { r ->
      checking = false
      if (isDestroyed) return@call
      val added = if (r.ok()) Connect.custom(r.json()) else null
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect custom answer ${added?.state ?: r.problem?.code}")
      if (added == null) {
        failure = r.problem?.message?.ifEmpty { null } ?: "Something went wrong."
        rebuild()
        return@call
      }
      UI.showToast("Added ${added.name}: " + toolsText(added.tools), Toast.LENGTH_SHORT)
      navigateBack()
    }
  }

  /** suslik://settings/demo-connector-fill: test values (adb typing drops characters); [down] a server that does not answer. */
  fun fillDemo(down: Boolean): Boolean {
    setField(name, if (down) "Notes" else "Notion")
    setField(url, if (down) "https://mcp.notes.example.invalid/mcp" else "https://mcp.notion.example/mcp")
    fillTyped(value, "Bearer demo-" + "value-1234")
    getRecyclerView().post { if (ready) refresh(urlCheck.id) }
    return true
  }
}
