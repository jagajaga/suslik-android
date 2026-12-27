/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package me.jagajaga.suslik.connect

import android.content.Context
import android.net.Uri
import android.text.InputType
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.ActionStatus
import me.jagajaga.suslik.core.BackupCopies
import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.ui.SusFollow
import me.jagajaga.suslik.core.CopyCatch
import me.jagajaga.suslik.core.ExtensionSheet
import me.jagajaga.suslik.core.Extensions
import me.jagajaga.suslik.core.SecretsClient
import me.jagajaga.suslik.secure.SusSecretKeyController
import me.jagajaga.suslik.secure.SusSecrets
import me.jagajaga.suslik.secure.action
import me.jagajaga.suslik.secure.bindCheckRow
import me.jagajaga.suslik.secure.checkRow
import me.jagajaga.suslik.secure.header
import me.jagajaga.suslik.secure.moment
import me.jagajaga.suslik.secure.multi
import me.jagajaga.suslik.secure.note
import me.jagajaga.suslik.secure.plain
import me.jagajaga.suslik.secure.valued
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addCard
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.widget.MaterialEditTextGroup

// ---------------------------------------------------------------- icons and tiles, from the model

/**
 * An extension's icon: its Material icon's name (Extension.iconMaterial, from its description) as the drawable the app
 * ships under that name; the generic extension icon for a name it does not ship. Keyed by icon names, never by service.
 */
internal fun materialIcon(name: String?): Int = when (name) {
  "tag" -> R.drawable.baseline_tag_24
  "monitor_heart" -> R.drawable.baseline_monitor_heart_24
  "graphic_eq" -> R.drawable.baseline_graphic_eq_24
  "flight" -> R.drawable.baseline_flight_24
  "bedtime" -> R.drawable.baseline_bedtime_24
  "send" -> R.drawable.baseline_send_24
  "chat_bubble" -> R.drawable.baseline_chat_bubble_24
  "email" -> R.drawable.baseline_email_24
  "forum" -> R.drawable.baseline_forum_24
  "mic" -> R.drawable.baseline_mic_24
  "favorite" -> R.drawable.baseline_favorite_24
  "router" -> R.drawable.baseline_router_24
  "android" -> R.drawable.baseline_android_24
  "psychology" -> R.drawable.baseline_psychology_24
  "storage" -> R.drawable.baseline_storage_24
  "code" -> R.drawable.baseline_code_24
  "link" -> R.drawable.baseline_link_24
  "public" -> R.drawable.baseline_public_24
  else -> R.drawable.baseline_extension_24
}

/** A row's coloured tile by its state's tone: green working, blue moving, red when it failed, orange when it waits on him, grey off. */
internal fun toneTile(t: Connect.Tone): Int = when (t) {
  Connect.Tone.CONNECTED -> 0xFF2E9E6B.toInt()
  Connect.Tone.MOVING -> 0xFF3390EC.toInt()
  Connect.Tone.FAILED -> 0xFFE5484D.toInt()
  Connect.Tone.NEEDS_KEYS -> 0xFFE0703D.toInt()
  Connect.Tone.ON -> 0xFF5B6CD8.toInt()
  Connect.Tone.OFF -> 0xFF7A8699.toInt()
}

/** A connector's (an extension's) icon by its id, from its description's icon (the server's, else the bundled catalogue's). */
internal fun extensionIcon(id: String): Int = materialIcon(SusConnect.extension(id)?.iconMaterial)

/** [id]'s icon when it is an extension's (a Memory source named as its extension), else null: decided by its description. */
internal fun describedIcon(id: String): Int? = SusConnect.extension(id)?.let { materialIcon(it.iconMaterial) }

/** A run's icon by how it ended: done, partly done (a warning, not the failure's), skipped, failed; none yet: done's. */
internal fun runIcon(end: me.jagajaga.suslik.core.RunEnd?): Int = when (end?.state) {
  me.jagajaga.suslik.core.RunEnd.State.PARTIAL -> R.drawable.baseline_warning_24
  me.jagajaga.suslik.core.RunEnd.State.SKIPPED -> R.drawable.baseline_fast_forward_24
  me.jagajaga.suslik.core.RunEnd.State.FAILED -> R.drawable.baseline_error_24
  else -> R.drawable.baseline_history_24
}

/** A connector's tile: his own ones' tile, else its own state's tone (on every server: the connector's state, old or new). */
internal fun connectorTile(c: Connect.Connector): Int = if (c.isCustom()) OWN_TILE else toneTile(if (c.isKnown()) Connect.tone(c) else Connect.Tone.OFF)

/**
 * A connector's tile by its id only, where no connector is at hand (a Memory source's row): its connector in the last
 * answer, else its extension; grey until the server said where it stands, and for a read-only row (its state is shown
 * only on a visit that confirms it).
 */
internal fun extensionTile(id: String): Int {
  SusConnect.overview?.more?.get(id)?.let { return connectorTile(it) }
  val e = SusConnect.extension(id) ?: return if (ExtensionSheet.isOwnId(id)) OWN_TILE else toneTile(Connect.Tone.OFF)
  if (e.isCustom()) return OWN_TILE
  return toneTile(if (SusConnect.overview?.extension(id) != null && !ExtensionSheet.readOnly(e)) ExtensionSheet.tone(e) else Connect.Tone.OFF)
}

/** Out of reach, on a page about one thing (true connected or not), of a read-only row and of a tap: nothing about connecting. */
internal const val ROW_OFFLINE = "You're offline or your server is out of reach."

/** Under a service's missing keys: which of them it needs, if any, is not known. Coming back asks the server again. */
internal const val KEYS_NOTE = "Keys live in Settings ▸ Secrets. After you set one, come back here to check the status."

// ---------------------------------------------------------------- ExtensionRow

/**
 * A list row's data: the extension, and whether its state is the server's (the bundled catalogue's is not); [unconfirmed]
 * is what a read-only row says instead of a state this visit has not confirmed.
 */
internal class ExtensionItem(val e: Extensions.Extension, val known: Boolean, val withMemory: Boolean = false, val unconfirmed: String = "")

/**
 * ExtensionRow (spec section 7): one row for every extension, from the model alone: its icon (iconMaterial), its title,
 * what it adds and its state in one line (ExtensionSheet.line), the state's mark at the end, the tile by its tone.
 * Drawn by bindTitledRow, the connectors' tiled row.
 */
// feature: connect.extensions
internal object ExtensionRow {
  /** [withMemory]: Your connectors' row, which also says whether it feeds memory. */
  fun item(e: Extensions.Extension, known: Boolean, withMemory: Boolean = false, unconfirmed: String = ""): ListItem =
    ListItem(ListItem.TYPE_INFO_MULTILINE, R.id.btn_suslikExtension, materialIcon(e.iconMaterial), "", false).setData(ExtensionItem(e, known, withMemory, unconfirmed))

  /** The server's [list] as a page's rows: a read-only one only as [visit] has it (its state when confirmed, none once it is gone). */
  fun items(list: List<Extensions.Extension>, visit: ExtensionSheet.RowVisit, withMemory: Boolean = false): List<ListItem> =
    list.filterNot { ExtensionSheet.readOnly(it) && visit.gone(it) }.map {
      if (!ExtensionSheet.readOnly(it) || visit.confirms(it)) item(it, known = true, withMemory = withMemory)
      else item(it, known = false, withMemory = withMemory, unconfirmed = visit.text())
    }

  /** What [visit] says of the read-only rows in [list], to redraw when it changes; "" when it has none. */
  fun visited(list: List<Extensions.Extension>?, visit: ExtensionSheet.RowVisit): String =
    list.orEmpty().joinToString("") { visit.signature(it) }

  fun bind(view: SettingView, d: ExtensionItem) {
    val e = d.e
    val st = e.memory?.let { m -> me.jagajaga.suslik.memory.SusSourcesStore.stateOf(m.source) { me.jagajaga.suslik.core.MemorySources.stateOf(m) } }
    val line = ExtensionSheet.line(e, d.known, d.withMemory, st).ifEmpty { d.unconfirmed }
    val tone = if (d.known) ExtensionSheet.tone(e) else null
    val lines = listOf(e.blurb, line).filter { it.isNotEmpty() }.joinToString("\n")
    // a read-only row is spoken as it is drawn: its whole description, its state's word and the server's whole text
    bindTitledRow(view, e.title, lines,
      if (e.isCustom()) OWN_TILE else toneTile(tone ?: Connect.Tone.OFF), tone,
      if (ExtensionSheet.readOnly(e)) e.title + ", " + lines else e.title + ", " + line.ifEmpty { e.blurb })
  }

  /** What the rows show, to redraw only when it changes. */
  fun signature(list: List<Extensions.Extension>?): String =
    list?.joinToString { it.id + it.state + it.detail + it.on + it.login?.state + it.needs.size + it.accounts.size + it.iconMaterial + it.memory?.let { me.jagajaga.suslik.core.MemorySources.stateOf(it).on } + readOnlyText(it) } ?: "-"

  /** A read-only row's own words (its title and description), "" for any other: they are redrawn when they change too. */
  fun readOnlyText(e: Extensions.Extension): String = if (ExtensionSheet.readOnly(e)) "readonly" + e.title + e.blurb + e.reads else ""
}

// ---------------------------------------------------------------- SusExtensionRouter

/**
 * The one way to an extension's screens (spec section 7, D20): its sheet, and its sign-in blocks, one per sign-in kind
 * (Extensions.AuthKind, the schema's enum), never one per service.
 */
// feature: connect.extensions
object SusExtensionRouter {
  /**
   * [id]'s sheet is SusExtensionSheetController: the server lists it as an extension and it is not his own, or neither
   * of its lists has it (ExtensionSheet.opensSheet); else the old connector sheet.
   */
  fun has(id: String): Boolean = SusConnect.overview?.let { ExtensionSheet.opensSheet(it, id) } ?: false

  fun sheet(context: Context, tdlib: Tdlib, id: String): ViewController<*> =
    if (id == me.jagajaga.suslik.core.AiAccount.ID) SusAiAccountController(context, tdlib)
    else SusExtensionSheetController(context, tdlib, id)

  internal fun circle(context: Context, tdlib: Tdlib, session: AiSession, state: me.jagajaga.suslik.core.AiAccount) =
    SusCircleController(context, tdlib, session, state)

  fun open(host: ViewController<*>, id: String) = host.navigateTo(sheet(host.context(), host.tdlib(), id))

  /** One of the owner's add-ons (a custom connector with an `addon` block): its own screen, SusAddonController. */
  fun addon(context: Context, tdlib: Tdlib, id: String): SusAddonController = SusAddonController(context, tdlib, id)

  /** The block that draws a way, by its kind. */
  internal fun block(w: Extensions.Way): SignInBlock = when (w.kind) {
    Extensions.AuthKind.OAUTH2 -> if (w.ownerClient) GuidedBlock else BrowserBlock
    Extensions.AuthKind.DEVICE_LINK -> DeviceLinkBlock
    Extensions.AuthKind.EMBEDDED_WEB -> WebBlock
    Extensions.AuthKind.TOKEN, Extensions.AuthKind.FORM -> FieldsBlock
    Extensions.AuthKind.KEYS -> KeysBlock
    Extensions.AuthKind.NONE, Extensions.AuthKind.UNKNOWN -> UnknownBlock
  }
}

/** One sign-in kind's block on the sheet: its rows for a way in the READY or WAITING state. */
internal interface SignInBlock {
  fun draw(s: SusExtensionSheetController, rows: MutableList<ListItem>, e: Extensions.Extension, b: ExtensionSheet.Block, title: String)
}

/** oauth2: "Sign in" opens the server's sign-in page in the browser (a Custom Tab); the page follows it until it is done. */
internal object BrowserBlock : SignInBlock {
  override fun draw(s: SusExtensionSheetController, rows: MutableList<ListItem>, e: Extensions.Extension, b: ExtensionSheet.Block, title: String) {
    rows.add(header(title))
    if (b.state == ExtensionSheet.BlockState.WAITING) {
      rows.addCard(listOfNotNull(multi(0, R.drawable.baseline_sync_24, "Waiting for you", e.login?.detail?.ifEmpty { null } ?: "Sign in on the page that opened, then come back here."),
        e.login?.url?.takeIf { it.isNotEmpty() }?.let { action(R.id.btn_suslikExtReopen, R.drawable.baseline_open_in_browser_24, "Open the page again") },
        s.cancelRow()))
      return
    }
    rows.addCard(listOf(action(R.id.btn_suslikConnectorOauth, R.drawable.baseline_open_in_browser_24, b.way.label.ifEmpty { "Sign in" }).setData(b.way)))
    if (b.way.steps.isNotEmpty()) rows.add(note(numbered(b.way.steps)))
  }
}

/**
 * oauth2 with the owner's own client: the guided block. Its steps (the way's steps, drawn as the Google setup draws its
 * steps), then its setup checks in order (POST …/signin/setup/:check), then the sign-in, whose answer comes back to the
 * phone itself (SusLoopback).
 */
internal object GuidedBlock : SignInBlock {
  override fun draw(s: SusExtensionSheetController, rows: MutableList<ListItem>, e: Extensions.Extension, b: ExtensionSheet.Block, title: String) {
    rows.add(header(title))
    if (b.state == ExtensionSheet.BlockState.WAITING) {
      rows.addCard(listOfNotNull(multi(0, R.drawable.baseline_sync_24, "Waiting for you", e.login?.detail?.ifEmpty { null } ?: "Sign in and allow access on the page that opened, then come back here."),
        e.login?.url?.takeIf { it.isNotEmpty() }?.let { action(R.id.btn_suslikExtReopen, R.drawable.baseline_open_in_browser_24, "Open the page again") },
        s.cancelRow()))
      return
    }
    val steps = b.way.steps
    steps.forEachIndexed { i, step -> rows.addCard(listOf(setupStep(R.id.btn_suslikExtStep, R.drawable.baseline_playlist_add_check_24, i, steps.size, step))) }
    if (b.way.checks.isNotEmpty()) {
      rows.add(header("Checks"))
      rows.addCard(b.way.checks.map { c -> s.checkRow(c) })
    }
    // the block's title and steps say what this way is; its button only signs in (the way's label is too long for a button)
    rows.addCard(listOf(action(R.id.btn_suslikExtGuidedSignIn, R.drawable.baseline_open_in_browser_24, "Sign in").setData(b.way)))
  }
}

/**
 * device-link: "Link" starts it; then the QR code (and its link as text, to read on the device the service runs on: this
 * page opens no link itself), then what the service asks (a two-step password), sent once.
 */
internal object DeviceLinkBlock : SignInBlock {
  override fun draw(s: SusExtensionSheetController, rows: MutableList<ListItem>, e: Extensions.Extension, b: ExtensionSheet.Block, title: String) {
    rows.add(header(title))
    val l = e.login
    if (b.state != ExtensionSheet.BlockState.WAITING || l == null) {
      rows.addCard(listOf(action(R.id.btn_suslikExtStart, R.drawable.xt3000_baseline_qrcode_scan_24, b.way.label.ifEmpty { "Link" }).setData(b.way)))
      if (b.way.steps.isNotEmpty()) rows.add(note(numbered(b.way.steps)))
      return
    }
    when (l.state) {
      Extensions.LoginState.QR -> {
        val code = l.qr
        if (code != null) rows.addCard(listOf(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikExtQr).setData(code)))
        rows.add(note(l.detail.ifEmpty { "Scan the code with the app on the device where the service runs." }))
        // plain text, not a code entity: Telegram X's code entity copies itself on a tap, and this link is a secret
        if (l.link.isNotEmpty()) rows.addCard(listOf(multi(R.id.btn_suslikExtLinkText, R.drawable.baseline_link_24, "Or open this link there", l.link)))
        rows.addCard(listOf(s.cancelRow()))
      }
      Extensions.LoginState.INPUT -> {
        rows.add(note(l.detail.ifEmpty { "One more thing to finish linking." }))
        s.inputRow()?.let { row ->
          rows.addCard(listOf(row))
          if (l.input?.secret == true) rows.add(note(SusExtensionSheetController.SECRET_NOTE))
          rows.addCard(listOf(action(R.id.btn_suslikExtInputSend, R.drawable.baseline_check_24, "Send")))
        }
        rows.addCard(listOf(s.cancelRow()))
      }
      else -> rows.addCard(listOf(multi(0, R.drawable.baseline_sync_24, "Linking", l.detail.ifEmpty { "Signing in…" }), s.cancelRow()))
    }
  }
}

/**
 * embedded-web: the service's own sign-in page in the in-app, non-persistent web view (SusGoogleWebSignIn, given the
 * page and the cookie the sign-in waits for); the cookie goes to the server once.
 */
internal object WebBlock : SignInBlock {
  override fun draw(s: SusExtensionSheetController, rows: MutableList<ListItem>, e: Extensions.Extension, b: ExtensionSheet.Block, title: String) {
    rows.add(header(title))
    if (b.state == ExtensionSheet.BlockState.WAITING) {
      rows.addCard(listOfNotNull(multi(0, R.drawable.baseline_sync_24, "Waiting for you", e.login?.detail?.ifEmpty { null } ?: "Sign in on the service's page."),
        s.webPage(b.way, e.login)?.let { action(R.id.btn_suslikExtWeb, R.drawable.baseline_open_in_browser_24, "Open the page again") },
        s.cancelRow()))
      return
    }
    rows.addCard(listOf(action(R.id.btn_suslikExtStart, R.drawable.baseline_open_in_browser_24, b.way.label.ifEmpty { "Sign in" }).setData(b.way)))
    rows.add(note(numbered(b.way.steps).ifEmpty { "The page opens inside Suslik and forgets everything when it closes." }))
  }
}

/**
 * token and form: their field rows (secret ones as on the Secrets pages: never kept, blanked once sent), each checked as
 * he types, and Connect; when the service then asks for more (an emailed code: login input with fields), those fields.
 */
internal object FieldsBlock : SignInBlock {
  override fun draw(s: SusExtensionSheetController, rows: MutableList<ListItem>, e: Extensions.Extension, b: ExtensionSheet.Block, title: String) {
    rows.add(header(title))
    if (b.state == ExtensionSheet.BlockState.WAITING) {
      val l = e.login
      val form = s.formRows(SusExtensionSheetController.LOGIN)
      rows.add(note(l?.detail?.ifEmpty { null } ?: "One more thing to finish signing in."))
      if (form.isNotEmpty()) {
        form.forEach { (f, row) -> rows.addCard(listOfNotNull(row, s.checkOf(f))) }
        if (form.any { it.first.secret }) rows.add(note(SusExtensionSheetController.SECRET_NOTE))
        rows.addCard(listOf(action(R.id.btn_suslikExtLoginSend, R.drawable.baseline_check_24, "Send")))
      }
      rows.addCard(listOf(s.cancelRow()))
      return
    }
    if (b.way.steps.isNotEmpty()) rows.add(note(numbered(b.way.steps)))
    val form = s.formRows(b.key)
    form.forEach { (f, row) -> rows.addCard(listOfNotNull(row, s.checkOf(f))) }
    if (form.any { it.first.secret }) rows.add(note(SusExtensionSheetController.SECRET_NOTE))
    val id = if (b.way.kind == Extensions.AuthKind.TOKEN) R.id.btn_suslikConnectorToken else R.id.btn_suslikConnectorConnect
    rows.addCard(listOf(action(id, R.drawable.baseline_check_24, if (b.way.kind == Extensions.AuthKind.TOKEN) "Connect" else b.way.label.ifEmpty { "Connect" }).setData(b.way)))
  }
}

/** keys: a row for each missing key, by its label, opening its page in Settings ▸ Secrets; which are needed is not known. */
internal object KeysBlock : SignInBlock {
  override fun draw(s: SusExtensionSheetController, rows: MutableList<ListItem>, e: Extensions.Extension, b: ExtensionSheet.Block, title: String) {
    rows.add(header(title))
    if (b.way.steps.isNotEmpty()) rows.add(note(numbered(b.way.steps)))
    rows.addCard(e.needs.map { n ->
      valued(R.id.btn_suslikConnectorKey, R.drawable.baseline_vpn_key_24, "Set the ${n.label.ifEmpty { "key" }}…",
        if (s.known()) "Not set yet" else "Not confirmed yet").setData(n.key)
        .apply { if (s.known()) setTextColorId(ColorId.textNegative) }
    })
    rows.add(note(KEYS_NOTE))
  }
}

/** A kind this app does not draw (a newer server's): says so, nothing to tap. */
internal object UnknownBlock : SignInBlock {
  override fun draw(s: SusExtensionSheetController, rows: MutableList<ListItem>, e: Extensions.Extension, b: ExtensionSheet.Block, title: String) {
    rows.add(header(title))
    rows.addCard(listOf(multi(0, R.drawable.baseline_info_24, b.way.label.ifEmpty { "Sign in" }, "This way of signing in needs a newer version of Suslik.")))
  }
}

/** Its steps numbered; a single step is not numbered ("1." alone reads as a list cut short). */
private fun numbered(steps: List<String>): String =
  if (steps.size == 1) steps[0] else steps.mapIndexed { i, x -> "${i + 1}. $x" }.joinToString("\n")

// ---------------------------------------------------------------- SusExtensionSheetController

/**
 * One extension's sheet (spec section 7; suslik docs/API.md "Extensions"): the sections ExtensionSheet.sections gives,
 * in that order, each only when the model has it: the header (what it adds, its state); the sign-in, one block per way
 * by its kind (SusExtensionRouter.block), a 501 not_enabled from the server shown as that block's "not available yet"
 * while the page stays; its accounts; "What Suslik keeps"; its runs (last, next, "Copy now"); memory (on, what is in
 * it); backup (read-only in step 1); its settings; Turn on / Turn off / Disconnect / Delete. Drawn at once from the
 * phone's copy (the bundled catalogue only before any answer), refreshed behind it, polled while something moves.
 * Values he types are sent once and never kept; nothing here logs one.
 */
// feature: connect.extensions
class SusExtensionSheetController(context: Context, tdlib: Tdlib, private val eid: String) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikExtension
  override fun getName(): CharSequence = ext?.title ?: SusConnect.extension(eid)?.title ?: eid
  override fun screenName(): String = "ext-$eid"

  companion object {
    /** The form of a running sign-in's own fields (an emailed code), beside the ways' forms. */
    const val LOGIN = "login"
    const val SECRET_NOTE = "Sent to your server once; never kept on this phone or shown again."
    /** "Add to memory"'s tile: the Memory page's. */
    private val MEMORY_TILE = 0xFFFF8A3D.toInt()
  }

  private var ext: Extensions.Extension? = ExtensionSheet.shown(SusConnect.known(context), SusConnect.extension(eid), eid)
  /** The server answered on this visit or a moment ago; a copy from disk or the bundled catalogue is not confirmed. */
  private var answered = SusConnect.known(context)?.let { !it.isCached() && it.extension(eid) != null } ?: false
  /** The server answered without extensions (an older one): the old connector sheet is the way. */
  private var older = false
  /** What the server confirmed of this row, when it is read-only, on this visit. */
  private val rowVisit = ExtensionSheet.RowVisit()
  /** This page's read-only row was left out by a reply, until one lists it again. */
  private var rowLeft = false
  /** The way key being sent (a sign-in, a code), and what went wrong last (the server's sentence). */
  private var sending: String? = null
  private var failure: String? = null
  /** Ways whose sign-in the server answered 501 not_enabled for: "not available yet", that block only. */
  private val notBuilt = linkedSetOf<String>()
  /** The browser sign-in is out: until when the page follows it fast (ms; 0 none). */
  private var browserUntil = 0L
  private var memoryGoing: Boolean? = null
  /** The owner client's setup checks: passed (true), failed (false, with its sentence), being checked. */
  private val checked = mutableMapOf<String, Boolean>()
  private val checkWhy = mutableMapOf<String, String>()
  private var checking: String? = null
  private var loopback: SusLoopback? = null
  /** The phone's hold on the copying tool's port, from before the browser opens until its answer (Dropbox). */
  private var catcher: CopyCatch? = null

  // The field rows, by form (a way's key, or LOGIN): kept while the fields stay the same (what he types survives a poll).
  private var forms: Map<String, List<Pair<Connect.Field, ListItem>>> = emptyMap()
  private val checks = mutableMapOf<String, ListItem>()
  private var formKey = ""
  private var input: Pair<Extensions.Input, ListItem>? = null
  private var settingRows: List<Pair<Extensions.Setting, ListItem>> = emptyList()

  private val secretIds = intArrayOf(R.id.edit_suslikConnectorSecret0, R.id.edit_suslikConnectorSecret1, R.id.edit_suslikConnectorSecret2, R.id.edit_suslikConnectorSecret3)
  private val textIds = intArrayOf(R.id.edit_suslikConnectorText0, R.id.edit_suslikConnectorText1, R.id.edit_suslikConnectorText2, R.id.edit_suslikConnectorText3)
  private val checkIds = intArrayOf(R.id.btn_suslikConnectorCheck0, R.id.btn_suslikConnectorCheck1, R.id.btn_suslikConnectorCheck2, R.id.btn_suslikConnectorCheck3)
  private val settingIds = intArrayOf(R.id.edit_suslikExtSetting0, R.id.edit_suslikExtSetting1, R.id.edit_suslikExtSetting2, R.id.edit_suslikExtSetting3)

  init {
    syncRows(ext)
  }

  // ---------------------------------------------------------------- loading

  /** [visit]: the row's visit as the request starts. */
  private fun reload(visit: Int): Unit = SusConnect.load(context()) { o, p ->
    if (isDestroyed) return@load
    rowVisit.answered(visit, o, p)
    if (o != null) {
      older = o.extensions == null
      // This page's read-only row is not there any more: nothing of its old state stays, also when the old sheet cannot open.
      if (o.extension(eid) != null) rowLeft = false
      else if (rowLeft || ext?.let { ExtensionSheet.readOnly(it) } == true) {
        rowLeft = true
        ext = null
        if (o.more?.get(eid) == null) {
          answered = true
          noteReach(null)
          return@load show()
        }
        show(poll = false)
      }
      // An older server, or one of his own: the old connector sheet takes this page's place.
      if (!ExtensionSheet.usesSheet(o, eid) && (older || o.extension(eid) != null || o.more?.get(eid) != null)) return@load toOldSheet()
      // While a sign-in is being sent, its answer decides what comes next (a poll would show the page from before it).
      if (sending == null) ext = o.extension(eid)
      answered = true
    }
    noteReach(if (o == null) p else null)
    show()
  }

  override fun reload() = reload(rowVisit.visit())

  override fun onFocus() {
    rowVisit.back() // before the base asks again
    super.onFocus()
  }

  override fun onActivityPause() {
    super.onActivityPause()
    leaveRow()
  }

  override fun onActivityResume() {
    if (isFocused) rowVisit.back() // before the base asks again
    super.onActivityResume()
  }

  private fun leaveRow() {
    rowVisit.leave()
    if (rowLeft || ext?.let { ExtensionSheet.readOnly(it) } == true) show(poll = false)
  }

  /** A read-only row whose state this visit has not confirmed: nothing of the old state is shown. */
  private fun unconfirmed(e: Extensions.Extension): Boolean = ExtensionSheet.readOnly(e) && !rowVisit.confirms(e)

  /** What the visit says of this page's read-only row, to redraw when it changes; "" for any other. */
  private fun rowSignature(e: Extensions.Extension?): String =
    if (rowLeft) "left" + rowVisit.replied() + rowVisit.text() else e?.let { rowVisit.signature(it) }.orEmpty()

  /** [poll] false: drawn only, the next poll stays as it is. */
  private fun show(poll: Boolean = true) {
    val e = ext
    if (e != null && ExtensionSheet.endsBrowser(e)) browserUntil = 0L
    if (memoryGoing != null && e?.memory?.let { memoryState(it).on } == memoryGoing) memoryGoing = null
    if (e?.login == null && (loopback != null || catcher != null) && sending == null) closeLoopback()
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect connector $eid: state=${e?.state?.wire} fields=${forms.values.flatten().joinToString(",") { it.first.name }} " +
      "ways=${e?.ways?.joinToString(",") { it.wire }} memory=${e?.memory?.let { me.jagajaga.suslik.core.MemorySources.stateOf(it).on }} on=${e?.on} accounts=${e?.accounts?.size ?: 0} " +
      "sending=${sending != null} browser=${browsing()} failed=${failure != null} offline=${unreachable != null} notbuilt=${notBuilt.joinToString(",")}")
    syncRows(e)
    // the page can open before anything names the id (a demo or a link): its title once the server's answer has it
    if (e != null) headerView?.updateTextTitle(id, getName())
    val run = e?.let { lastRun(it) }
    render(listOf(answered, older, unreachable, sending, failure, browsing(), memoryGoing, checking, checked, notBuilt, formKey, e?.state, e?.detail, e?.on,
      e?.login?.state, e?.login?.detail, e?.login?.qr?.size, e?.memory?.let { me.jagajaga.suslik.core.MemorySources.stateOf(it).on }, e?.memory?.let { me.jagajaga.suslik.core.MemorySources.stateOf(it).count }, e?.accounts?.joinToString { it.label + it.name },
      e?.needs?.joinToString { it.key }, e?.runs?.joinToString { it.id + it.last?.at + it.next }, e?.actions, e?.settings?.joinToString { it.key + it.value },
      e?.backup?.on, rowSignature(e), run?.at, run?.ok, run?.message, e?.let { ExtensionRow.readOnlyText(it) }).joinToString("|"))
    if (poll && unreachable == null) schedule(sending != null || browsing() || e?.login != null || e?.state == Extensions.State.CONNECTING || memoryGoing != null)
  }

  private fun lastRun(e: Extensions.Extension): Connect.Run? = if (unconfirmed(e)) null else ExtensionSheet.lastRun(SusConnect.known(context()), e)

  /** Its state is the server's (this run's, or the phone's copy of it), not the bundled catalogue's. */
  internal fun known(): Boolean = answered || SusConnect.known(context())?.extension(eid) != null

  private fun browsing(): Boolean = browserUntil > System.currentTimeMillis()

  // ---------------------------------------------------------------- the rows that keep what he types

  /** New fields (another form, as an emailed code after the password; other settings): new rows, nothing typed carries over. */
  private fun syncRows(e: Extensions.Extension?) {
    val blocks = e?.let { ExtensionSheet.blocks(it, notBuilt) }.orEmpty()
    val wanted = mutableListOf<Pair<String, List<Connect.Field>>>()
    for (b in blocks) {
      val k = b.way.kind
      if (k != Extensions.AuthKind.TOKEN && k != Extensions.AuthKind.FORM) continue
      if (b.state == ExtensionSheet.BlockState.WAITING) wanted += LOGIN to e?.login?.fields.orEmpty()
      else if (b.state == ExtensionSheet.BlockState.READY) wanted += b.key to b.way.fields
    }
    val asked = e?.login?.takeIf { it.state == Extensions.LoginState.INPUT && it.kind == Extensions.AuthKind.DEVICE_LINK }?.input
    val settings = e?.settings.orEmpty()
    val key = wanted.joinToString(";") { (w, fs) -> w + ":" + fs.joinToString(",") { it.name + it.secret } } + "|" + (asked?.let { it.name + it.secret } ?: "") +
      "|" + settings.joinToString(",") { it.key + it.type }
    if (key == formKey) return
    forgetTyped()
    formKey = key
    checks.clear()
    var secret = 0
    var text = 0
    forms = wanted.associate { (w, fs) ->
      w to fs.mapNotNull { f ->
        val row = when {
          f.secret && secret < secretIds.size -> secretRow(secretIds[secret++], f.label, 512)
          !f.secret && text < textIds.size -> ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, textIds[text++], 0, f.label).setStringValue("")
            .setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(512)))
          else -> null
        } ?: return@mapNotNull null
        if ((f.pattern.isNotEmpty() || f.hint.isNotEmpty() || f.placeholder.isNotEmpty()) && checks.size < checkIds.size && !checks.containsKey(f.name)) {
          checks[f.name] = checkRow(checkIds[checks.size], checkText(f, "")).setData(f)
        }
        f to row
      }
    }
    input = asked?.let { a ->
      a to (if (a.secret) secretRow(R.id.edit_suslikExtInput, a.label, 512)
        else ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikExtInput, 0, a.label).setStringValue("")
          .setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(512))))
    }
    var n = 0
    settingRows = settings.mapNotNull { st ->
      when (st.type) {
        "switch" -> st to ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER, R.id.btn_suslikExtSettingSwitch, R.drawable.baseline_settings_24, st.label, false).setData(st)
        "choice", "accounts" -> st to valued(0, R.drawable.baseline_settings_24, st.label, st.value)
        else -> if (n < settingIds.size) st to ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, settingIds[n++], 0, st.label).setStringValue(st.value)
          .setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(500))) else null
      }
    }
  }

  internal fun formRows(key: String): List<Pair<Connect.Field, ListItem>> = forms[key].orEmpty()

  internal fun checkOf(f: Connect.Field): ListItem? = checks[f.name]

  internal fun inputRow(): ListItem? = input?.second

  internal fun cancelRow(): ListItem = action(R.id.btn_suslikExtCancel, R.drawable.baseline_cancel_24, "Cancel the sign-in", red = true)

  /** A setup check's row: drawn by its label (never its name), posted by its name. */
  internal fun checkRow(c: Extensions.Check): ListItem = when {
    checking == c.name -> multi(0, R.drawable.baseline_sync_24, c.label, "Checking…")
    checked[c.name] == true -> valued(R.id.btn_suslikExtSetupCheck, R.drawable.baseline_check_circle_24, c.label, "Passed · check again").setData(c.name)
    checked[c.name] == false -> multi(R.id.btn_suslikExtSetupCheck, R.drawable.baseline_error_24, c.label, checkWhy[c.name].orEmpty().ifEmpty { "Not yet · tap to check again" }, red = true, payload = c.name)
    else -> valued(R.id.btn_suslikExtSetupCheck, R.drawable.baseline_refresh_24, c.label, "Check").setData(c.name)
  }

  /** What he typed in [f]'s field (a secret one from the draft, never from the row). */
  private fun typed(f: Connect.Field, row: ListItem): String = if (f.secret) draft.peek(fieldName(row)) else row.stringValue.orEmpty()

  private fun checkText(f: Connect.Field, typed: String): String = when {
    typed.isEmpty() -> f.hint.ifEmpty { "for example " + f.placeholder }
    f.accepts(typed) -> "Looks right"
    else -> "Not yet: " + f.hint.ifEmpty { "for example " + f.placeholder }
  }

  // ---------------------------------------------------------------- the sections

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val e = ext
    if (e == null) {
      // its read-only row was left out: said again only once a reply on this visit says so
      val left = rowLeft && rowVisit.replied()
      if (rowLeft && !left) add(note(rowVisit.text()))
      if (!rowLeft || left || unreachable != null) add(note(if (left) notHereLine() else if (unreachable != null) reachLine() else if (older) olderLine()
        else if (answered) notHereLine() else "Loading…"))
      if (unreachable != null) addCard(listOf(action(R.id.btn_suslikConnectRetry, R.drawable.baseline_refresh_24, "Try again")))
      return@buildList
    }
    val known = known()
    if (unconfirmed(e)) {
      addHeaderSection(e, known = false)
      return@buildList
    }
    for (section in ExtensionSheet.sections(e, notBuilt, known)) when (section) {
      ExtensionSheet.Section.HEADER -> addHeaderSection(e, known)
      ExtensionSheet.Section.SIGNIN -> addSignIn(e)
      ExtensionSheet.Section.ACCOUNTS -> addAccounts(e)
      ExtensionSheet.Section.STORES -> addStores(e)
      ExtensionSheet.Section.RUNS -> addRuns(e)
      ExtensionSheet.Section.MEMORY -> addMemory(e)
      ExtensionSheet.Section.BACKUP -> addBackup(e)
      ExtensionSheet.Section.SETTINGS -> addSettings()
      ExtensionSheet.Section.END -> addEnd(e)
    }
  }

  /** The page went to the old connector sheet: it leaves the stack once that one is on screen. */
  private var replaced = false

  private fun toOldSheet() {
    if (replaced) return
    replaced = true
    navigateTo(SusConnectorController(context(), tdlib, eid))
  }

  override fun onBlur() {
    super.onBlur()
    leaveRow()
    if (replaced) UI.post { if (!isDestroyed) context().navigation().stack.destroy(this) }
  }

  private fun olderLine() = "Your server is an older version: open this from Settings ▸ Connections ▸ Add a service."

  private fun notHereLine() = "${getName()} isn't available as a separate service on this server. Check Settings ▸ Connections."

  /** Out of reach: the same words whatever its state, connected or not. */
  private fun reachLine(): String = ROW_OFFLINE

  /** What it adds; its state (the last sign-in's problem first, red); its last run when it lists none; reach. */
  private fun MutableList<ListItem>.addHeaderSection(e: Extensions.Extension, known: Boolean) {
    if (e.blurb.isNotEmpty()) add(note(e.blurb))
    if (e.reads.isNotEmpty()) add(note(e.reads))
    val tone = when {
      unconfirmed(e) -> null
      sending != null -> Connect.Tone.MOVING
      failure != null -> Connect.Tone.FAILED
      browsing() -> Connect.Tone.MOVING
      known -> ExtensionSheet.tone(e)
      else -> null
    }
    val line = when {
      unconfirmed(e) -> rowVisit.text()
      sending == "" -> "Waiting for your server to confirm the change…"
      sending != null -> "Connecting… Your server checks with ${e.title}; this can take up to two minutes."
      failure != null -> failure!!
      browsing() -> "Waiting for you to sign in to ${e.title} in the browser…"
      // the sign-in block below says what it waits for: the status does not repeat the sentence
      e.login != null -> "Signing in…"
      else -> ExtensionSheet.line(e, known).ifEmpty { "Not confirmed yet" }
    }
    val rows = mutableListOf<ListItem>(multi(R.id.btn_suslikConnectorStatus, when (tone) {
      Connect.Tone.CONNECTED -> R.drawable.baseline_check_circle_24
      Connect.Tone.FAILED -> R.drawable.baseline_error_24
      Connect.Tone.MOVING -> R.drawable.baseline_sync_24
      else -> materialIcon(e.iconMaterial)
    }, "Status", line, red = tone == Connect.Tone.FAILED))
    lastRun(e)?.let { r ->
      rows += multi(R.id.btn_suslikConnectorRun, runIcon(r.end), "Last run", r.line(moment(context(), r.at)), red = r.end.failed())
    }
    addCard(rows)
    // a page that helps set it up (https only: the model keeps no other), opened as every page here is
    e.link?.let { l -> addCard(listOf(action(R.id.btn_suslikConnectorLink, R.drawable.baseline_open_in_browser_24, l.title.ifEmpty { "Open the page" }))) }
    if (unreachable != null) add(note(reachLine()))
    else if (older) add(note(olderLine()))
    else if (!answered) add(note("Checking with your server…"))
  }

  /** One block per way, by its kind; a 501 from the server is that block's "not available yet". */
  private fun MutableList<ListItem>.addSignIn(e: Extensions.Extension) {
    ExtensionSheet.blocks(e, notBuilt).forEachIndexed { i, b ->
      val title = ExtensionSheet.blockTitle(b.way, i == 0, ExtensionSheet.addsAccount(e))
      when (b.state) {
        ExtensionSheet.BlockState.NOT_BUILT -> {
          add(header(title))
          addCard(listOf(multi(R.id.btn_suslikExtNotBuilt, R.drawable.baseline_info_24, b.way.label.ifEmpty { "Sign in" },
            "Not available on your server yet: it comes with a newer version of it.")))
        }
        ExtensionSheet.BlockState.UNKNOWN_KIND -> UnknownBlock.draw(this@SusExtensionSheetController, this, e, b, title)
        else -> SusExtensionRouter.block(b.way).draw(this@SusExtensionSheetController, this, e, b, title)
      }
    }
  }

  private fun MutableList<ListItem>.addAccounts(e: Extensions.Extension) {
    add(header("Signed in as"))
    addCard(e.accounts.map { a ->
      val nick = if (a.name.isNotEmpty() && a.label.isNotEmpty() && a.label != e.id) "nickname " + a.label else ""
      // one line without a nickname: a two-line row with an empty second line sat above its icon's centre
      if (nick.isEmpty()) plain(0, R.drawable.baseline_account_circle_24, a.name.ifEmpty { a.label })
      else valued(0, R.drawable.baseline_account_circle_24, a.name.ifEmpty { a.label }, nick)
    })
  }

  /** "What Suslik keeps": what, never where; whether it is encrypted. */
  private fun MutableList<ListItem>.addStores(e: Extensions.Extension) {
    add(header("What Suslik keeps"))
    addCard(e.stores.map { st ->
      multi(0, if (st.sealed) R.drawable.baseline_lock_24 else R.drawable.baseline_storage_24, if (st.sealed) "Encrypted" else "Not encrypted", st.what)
    })
  }

  /** Its runs: the last (red when it failed) and the next; "Copy now" for each one the server offers now. */
  private fun MutableList<ListItem>.addRuns(e: Extensions.Extension) {
    add(header("Runs"))
    val rows = mutableListOf<ListItem>()
    for (r in ExtensionSheet.runs(e)) {
      val last = r.last
      // how it ended (done with what it did, partly done or skipped with why, failed with why), then the next start;
      // the line wraps in full, never cut short
      val ended = if (last == null) (if (r.next > 0) "Not run yet" else "Not run yet; no run scheduled") else last.end.line(moment(context(), last.at))
      // after the server's sentence ("…resume it first."), the next start is a sentence of its own
      val next = r.next.takeIf { it > 0 }?.let { moment(context(), it) }
      val line = when {
        next == null -> ended
        ended.endsWith(".") -> "$ended Next run $next."
        else -> "$ended · next $next"
      }
      rows += multi(R.id.btn_suslikConnectorRun, runIcon(last?.end), line, ExtensionSheet.runTitle(r))
      // a run he started here: where it stands, until its outcome (and a while after)
      SusFollow.status(followKey(r))?.let { s ->
        rows += multi(0, when {
          s.isFailure() -> R.drawable.baseline_error_24
          s.phase == ActionStatus.Phase.PARTIAL -> R.drawable.baseline_warning_24
          s.phase == ActionStatus.Phase.SKIPPED -> R.drawable.baseline_fast_forward_24
          s.isOver() -> R.drawable.baseline_check_circle_24
          else -> R.drawable.baseline_sync_24
        },
          ExtensionSheet.nowLabel(r), SusFollow.line(context(), s), red = s.isFailure())
      }
    }
    for (r in e.runsNow()) rows += action(R.id.btn_suslikExtRunNow, R.drawable.baseline_sync_24, ExtensionSheet.nowLabel(r)).setData(r)
    addCard(rows)
  }

  /** Its memory state: the sources list's (memory.source), else the module's copy in the same shape. */
  private fun memoryState(m: Extensions.Memory) =
    me.jagajaga.suslik.memory.SusSourcesStore.stateOf(context(), m.source) { me.jagajaga.suslik.core.MemorySources.stateOf(m) }

  private fun MutableList<ListItem>.addMemory(e: Extensions.Extension) {
    val m = e.memory ?: return
    val on = memoryGoing ?: memoryState(m).on == true
    add(header("Memory"))
    addCard(listOf(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER, R.id.btn_suslikConnectorMemory, R.drawable.baseline_psychology_24,
      "Add to memory", false).setData(m)))
    add(note(if (on) "New items go into Suslik's memory and count toward your cap. Turn it off to stop; what is in memory stays."
      else "Off: nothing goes into memory. Fetching costs nothing; adding counts toward your cap once you turn it on."))
  }

  /** Read-only in step 1: on or not, its schedule, the last backup, and the places only when one is set up. */
  private fun MutableList<ListItem>.addBackup(e: Extensions.Extension) {
    val b = e.backup ?: return
    val o = SusConnect.known(context())
    val v = ExtensionSheet.backup(b, o?.backup, o?.destinations)
    add(header("Backup"))
    val rows = mutableListOf<ListItem>(plain(R.id.btn_suslikExtBackup, if (b.on) R.drawable.baseline_cloud_done_24 else R.drawable.baseline_cloud_upload_24, v.state))
    v.schedule?.let { rows += valued(0, R.drawable.baseline_schedule_24, "Schedule", it) }
    v.last?.let { l -> rows += valued(0, if (l.ok) R.drawable.baseline_history_24 else R.drawable.baseline_error_24, "Last backup", moment(context(), l.at) + if (l.ok) "" else ", failed") }
    if (v.places.isNotEmpty()) rows += valued(0, R.drawable.baseline_storage_24, "Goes to", v.places.joinToString(", "))
    addCard(rows)
  }

  private fun MutableList<ListItem>.addSettings() {
    if (settingRows.isEmpty()) return
    add(header("Settings"))
    addCard(settingRows.map { it.second })
    if (settingRows.any { it.second.viewType == ListItem.TYPE_EDITTEXT_NO_PADDING }) {
      addCard(listOf(action(R.id.btn_suslikExtSettingsSave, R.drawable.baseline_check_24, "Save")))
    }
  }

  /** Turn on (what the server offers), Turn off, Disconnect each account, Delete his own. */
  private fun MutableList<ListItem>.addEnd(e: Extensions.Extension) {
    val rows = mutableListOf<ListItem>()
    if (e.offers(Extensions.ON)) rows += action(R.id.btn_suslikConnectorTurnOn, R.drawable.baseline_check_24, "Turn on")
    if (e.offers(Extensions.OFF)) rows += action(R.id.btn_suslikConnectorTurnOff, R.drawable.baseline_cancel_24, "Turn off")
    e.accounts.forEach { a -> rows += action(R.id.btn_suslikConnectorDisconnect, R.drawable.baseline_link_off_24,
      if (e.accounts.size > 1) "Disconnect " + a.name.ifEmpty { a.label } else "Disconnect", red = true).setData(a) }
    if (e.isCustom()) rows += action(R.id.btn_suslikConnectorDelete, R.drawable.baseline_delete_24, "Delete", red = true)
    addCard(rows)
  }

  // ---------------------------------------------------------------- rows' binding

  override fun createRow(): View = qrRowView(context(), "QR code to link it as a device")

  override fun bindRow(item: ListItem, view: View) {
    val m = item.data as? Array<*> ?: return
    @Suppress("UNCHECKED_CAST") bindQrRow(view, m as Array<BooleanArray>, getRecyclerView().measuredWidth)
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setDrawModifier(null)
    view.setSuslikIconTile(when (item.id) {
      R.id.btn_suslikConnectorStatus -> ext?.let { if (it.isCustom()) OWN_TILE else toneTile(if (unconfirmed(it)) Connect.Tone.OFF else ExtensionSheet.tone(it)) } ?: 0
      R.id.btn_suslikConnectorMemory -> MEMORY_TILE
      else -> 0
    })
    val m = item.data as? Extensions.Memory
    if (m != null && item.id == R.id.btn_suslikConnectorMemory) {
      // its source's state (memory.source), as every other screen shows it
      val st = memoryState(m)
      val on = memoryGoing ?: (st.on == true)
      view.setData(if (memoryGoing != null) (if (on) "Turning on…" else "Turning off…") else me.jagajaga.suslik.core.MemoryPage.connectorValue(st, null))
      view.setDataColorId(if (memoryGoing != null) ColorId.textNeutral else 0)
      view.toggler.setRadioEnabled(on, isUpdate)
      return
    }
    val st = item.data as? Extensions.Setting
    if (st != null && item.id == R.id.btn_suslikExtSettingSwitch) {
      view.setData("")
      view.setDataColorId(0)
      view.toggler.setRadioEnabled(st.value == "true", isUpdate)
      return
    }
    val f = item.data as? Connect.Field
    if (f != null) {
      val row = forms.values.flatten().firstOrNull { it.first.name == f.name }?.second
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
    val f = forms.values.flatten().firstOrNull { it.second.id == id }?.first ?: return
    val check = checks[f.name] ?: return
    // Called also while the list binds the field: the row is refreshed after that layout, not inside it.
    getRecyclerView().post { if (ready) refresh(check.id) }
  }

  override fun editRow(item: ListItem, edit: MaterialEditTextGroup) {
    super.editRow(item, edit)
    // Plain fields: no suggestions or capitals (nicknames, emails, codes), in the page's own font.
    if (item.id in textIds || item.id in settingIds) edit.editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    if (item.id == R.id.edit_suslikExtInput && input?.first?.secret == false) edit.editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
  }

  // ---------------------------------------------------------------- taps

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    val way = item?.data as? Extensions.Way
    when (v.id) {
      R.id.btn_suslikConnectRetry -> reload()
      R.id.btn_suslikConnectorKey -> (item?.data as? String)?.let { navigateTo(SusSecretKeyController(context(), tdlib, it)) }
      R.id.btn_suslikConnectorOauth -> way?.let { if (it.catches) catchSignIn(it) else signInInBrowser(it) }
      R.id.btn_suslikConnectorToken, R.id.btn_suslikConnectorConnect -> way?.let { sendFields(it) }
      R.id.btn_suslikExtLoginSend -> sendLoginFields()
      R.id.btn_suslikExtStart -> way?.let { start(it) }
      R.id.btn_suslikExtGuidedSignIn -> way?.let { guidedSignIn(it) }
      R.id.btn_suslikExtSetupCheck -> ((item?.data as? String) ?: ((item?.data as? me.jagajaga.suslik.secure.Multi)?.payload as? String))?.let { setupCheck(it) }
      R.id.btn_suslikExtReopen -> ext?.login?.url?.takeIf { it.isNotEmpty() }?.let { if (!SusDemo.isActive) openBrowser(it) }
      R.id.btn_suslikExtWeb -> openWeb(runningWay(), ext?.login)
      R.id.btn_suslikConnectorLink -> ext?.link?.let { openBrowser(it.url) }
      R.id.btn_suslikExtInputSend -> sendInput()
      R.id.btn_suslikExtCancel -> cancel()
      R.id.btn_suslikConnectorMemory -> setMemory()
      R.id.btn_suslikExtRunNow -> (item?.data as? Extensions.Run)?.let { runNow(it) }
      R.id.btn_suslikExtSettingSwitch -> (item?.data as? Extensions.Setting)?.let { saveSettings(JSONObject().put(it.key, if (it.value == "true") "false" else "true")) }
      R.id.btn_suslikExtSettingsSave -> saveTextSettings()
      R.id.btn_suslikConnectorTurnOn -> setOn(true)
      R.id.btn_suslikConnectorTurnOff -> ext?.let { e ->
        confirm("Turn ${e.title} off? It stops; what is in memory stays.", "Turn off", R.drawable.baseline_cancel_24) { setOn(false) }
      }
      R.id.btn_suslikConnectorDisconnect -> (item?.data as? Extensions.Signed)?.let { disconnect(it) }
      R.id.btn_suslikConnectorDelete -> delete()
    }
  }

  private fun path(rest: String = ""): String = "${Connect.BASE}/ext/" + Uri.encode(eid) + rest

  /** A tap that needs the server: not before it answered, not while another sign-in is being sent. */
  private fun canSend(): Boolean {
    if (sending != null) return false
    if (unreachable != null) { explainOffline(); return false }
    if (!answered || older) { notYet(); return false }
    return true
  }

  /**
   * A call that answers the extension (a sign-in, a code, a switch): the answer is drawn; a 501 not_enabled is the
   * [way]'s block saying "not available yet" (the page stays); another refusal is the server's sentence. A change that
   * fails (no [way]) keeps the state shown, says why, and checks again at once.
   */
  private fun call(method: String, rest: String, body: JSONObject?, way: Extensions.Way?, seconds: Int = 0, then: (Extensions.Extension) -> Unit = {}) {
    sending = way?.let { ExtensionSheet.key(it) } ?: rest
    failure = null
    show()
    SusConnect.call(method, path(rest), body, seconds) { r ->
      sending = null
      if (isDestroyed) return@call
      answer(r, way, then)
    }
  }

  private fun answer(r: SecretsClient.Result, way: Extensions.Way?, then: (Extensions.Extension) -> Unit) {
    val next = if (r.ok()) Extensions.extension(r.json()) else null
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect connector answer $eid " +
      (next?.let { if (it.login?.state == Extensions.LoginState.INPUT) "waiting" else it.state.wire } ?: r.problem?.code ?: ""))
    if (next == null) {
      if (r.problem?.status == 501 && r.problem?.code == "not_enabled" && way != null) {
        // this sign-in kind is not built on this server: that block says so; nothing else changes
        notBuilt += ExtensionSheet.key(way)
        if (SusDemo.isActive) android.util.Log.i("Suslik", "connect ext block $eid ${ExtensionSheet.key(way)} not_built")
      } else if (way == null) {
        failed(r); reload()
      } else {
        failure = r.problem?.message?.ifEmpty { null } ?: "Something went wrong."
      }
      closeLoopback()
      return show()
    }
    ext = next
    failure = if (way != null && ExtensionSheet.signInFailed(next)) next.detail.ifEmpty { "It did not connect." } else null
    if (next.state == Extensions.State.CONNECTED && next.login == null && way != null) UI.showToast(next.detail.ifEmpty { "Connected." }, Toast.LENGTH_SHORT)
    then(next)
    show()
  }

  /** oauth2: the server makes the page (its state bound to this phone), the browser opens it, the page follows. */
  private fun signInInBrowser(w: Extensions.Way) {
    if (!canSend()) return
    call("POST", "/signin", JSONObject().put("way", w.wire), w) { next ->
      val url = next.login?.url.orEmpty()
      val given = url.isNotEmpty()
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect connector oauth $eid ok=$given")
      if (!given) return@call
      // Ten minutes, as long as the server keeps the sign-in's state; back from the browser the page reloads at once.
      browserUntil = System.currentTimeMillis() + 10 * 60_000L
      // The demo has no network: its server finishes the sign-in by itself a moment later.
      if (!SusDemo.isActive) openBrowser(url)
    }
  }

  /**
   * oauth2 with the copying tool's own client (Dropbox): the phone holds the address the browser is sent back to before
   * anything opens, and hands what came to the server once, which connects it. Nothing opens while another app holds it.
   */
  private fun catchSignIn(w: Extensions.Way) {
    if (SusDemo.isActive) return signInInBrowser(w)
    if (!canSend()) return
    closeLoopback()
    val held = try { CopyCatch.open() } catch (e: java.io.IOException) {
      return UI.showToast(BackupCopies.PORT_TAKEN, Toast.LENGTH_LONG)
    }
    catcher = held
    call("POST", "/signin", JSONObject().put("way", w.wire), w) { next ->
      val url = next.login?.url.orEmpty()
      val state = Connect.query(url, "state")
      if (url.isEmpty() || state.isEmpty()) return@call closeLoopback()
      held.expect(state) { redirect ->
        UI.post {
          if (isDestroyed || catcher !== held) return@post
          catcher = null
          call("POST", "/signin/input", JSONObject().put("values", JSONObject().put("redirect", redirect)), w, SusConnect.SLOW_SECONDS)
        }
      }
      browserUntil = System.currentTimeMillis() + 10 * 60_000L
      openBrowser(url)
    }
  }

  /** token and form: every field checked first; then the values, taken (and blanked) at once, sent once. */
  private fun sendFields(w: Extensions.Way) {
    if (!canSend()) return
    val form = formRows(ExtensionSheet.key(w))
    val values = values(form) ?: return
    call("POST", "/signin", ExtensionSheet.signinBody(w, values), w, SusConnect.SLOW_SECONDS)
  }

  /** What a running sign-in asks for next (an emailed code): checked, taken, sent once. */
  private fun sendLoginFields() {
    if (!canSend()) return
    val values = values(formRows(LOGIN)) ?: return
    call("POST", "/signin/input", JSONObject().put("values", values), runningWay(), SusConnect.SLOW_SECONDS)
  }

  private fun runningWay(): Extensions.Way? = ext?.let { ExtensionSheet.runningWay(it) }

  /** The form's values, every field checked first; secret ones taken (and blanked) from the draft; null when one does not pass. */
  private fun values(form: List<Pair<Connect.Field, ListItem>>): JSONObject? {
    val bad = form.firstOrNull { (f, row) -> !f.accepts(typed(f, row)) }
    if (bad != null) {
      UI.showToast(bad.first.label + ": " + checkText(bad.first, typed(bad.first, bad.second)), Toast.LENGTH_LONG)
      return null
    }
    val secrets = takeTyped(*form.filter { it.first.secret }.map { it.second }.toTypedArray())
    val values = JSONObject()
    form.forEach { (f, row) -> values.put(f.name, (if (f.secret) secrets[row] else row.stringValue).orEmpty().trim()) }
    form.filter { !it.first.secret }.forEach { setField(it.second, "") }
    return values
  }

  /** device-link and embedded-web: the server starts the sign-in; device-link's code (or the web page) follows. */
  private fun start(w: Extensions.Way) {
    if (!canSend()) return
    call("POST", "/signin", JSONObject().put("way", w.wire), w) { next ->
      if (w.kind == Extensions.AuthKind.EMBEDDED_WEB) openWeb(w, next.login)
    }
  }

  /**
   * The embedded-web page and the cookie it waits for: the way's (url, cookie), else what its running sign-in says
   * (login.url, login.input's name); null when either is missing.
   */
  internal fun webPage(w: Extensions.Way?, l: Extensions.Login?): Pair<String, String>? {
    val url = w?.url.orEmpty().ifEmpty { l?.url.orEmpty() }
    val cookie = w?.cookie.orEmpty().ifEmpty { l?.input?.name.orEmpty() }
    return if (url.isEmpty() || cookie.isEmpty()) null else url to cookie
  }

  /**
   * The embedded-web page in the in-app view, waiting for its cookie; the cookie goes to POST …/signin/input once. The
   * demo has no network: it sends a demo value instead.
   */
  private fun openWeb(w: Extensions.Way?, l: Extensions.Login?) {
    val (url, cookie) = webPage(w, l) ?: return UI.showToast("Your server gave no page to sign in on.", Toast.LENGTH_LONG)
    if (SusDemo.isActive) {
      android.util.Log.i("Suslik", "connect web sign-in $eid ${Uri.parse(url).host}")
      return sendCookie(cookie, "demo-" + "session-cookie")
    }
    navigateTo(SusGoogleWebSignIn(context(), tdlib).apply {
      setArguments(SusGoogleWebSignIn.Args.extension(url, ext?.title ?: "Sign in", cookie) { found -> sendCookie(cookie, found) })
    })
  }

  private fun sendCookie(name: String, found: String) {
    if (isDestroyed) return
    call("POST", "/signin/input", JSONObject().put("values", JSONObject().put(name, found)), runningWay())
  }

  /** device-link's one input (a two-step password): taken (and blanked) at once, sent once. */
  private fun sendInput() {
    if (!canSend()) return
    val (asked, row) = input ?: return
    val value = if (asked.secret) {
      if (draft.peek(fieldName(row)).isEmpty()) return UI.showToast("Enter it first.", Toast.LENGTH_SHORT)
      takeTyped(row)[row].orEmpty()
    } else row.stringValue.orEmpty().trim().also { setField(row, "") }
    if (value.isEmpty()) return UI.showToast("Enter it first.", Toast.LENGTH_SHORT)
    call("POST", "/signin/input", JSONObject().put("values", JSONObject().put(asked.name, value)), runningWay())
  }

  /**
   * The owner client's sign-in: a one-off listener on the phone (SusLoopback) takes the answer; the server gets its
   * address with the sign-in, then the code with the state it was issued for.
   */
  private fun guidedSignIn(w: Extensions.Way) {
    if (!canSend()) return
    closeLoopback()
    val lb = runCatching { SusLoopback { r -> onRedirect(r, w) } }.getOrElse {
      return UI.showToast("The phone did not let Suslik listen for the sign-in's answer.", Toast.LENGTH_LONG)
    }
    loopback = lb
    call("POST", "/signin", JSONObject().put("way", w.wire).put("values", JSONObject().put("redirect_uri", lb.redirectUri)), w) { next ->
      val url = next.login?.url.orEmpty()
      if (url.isEmpty()) return@call closeLoopback()
      lb.expect(Connect.query(url, "state"))
      browserUntil = System.currentTimeMillis() + 10 * 60_000L
      if (!SusDemo.isActive) openBrowser(url)
    }
  }

  private fun onRedirect(r: Connect.Redirect, w: Extensions.Way) {
    loopback = null
    if (isDestroyed) return
    if (r.kind == Connect.Redirect.Kind.CODE) {
      call("POST", "/signin/input", JSONObject().put("values", JSONObject().put("state", r.state).put("code", r.value)), w)
    } else {
      UI.showToast("The sign-in did not give access" + if (r.value.isNotEmpty()) " (${r.value})" else "", Toast.LENGTH_LONG)
      cancel()
    }
  }

  private fun closeLoopback() {
    catcher?.close()
    catcher = null
    loopback?.close()
    loopback = null
  }

  /** One of the owner client's setup checks; a 501 is the guided block's "not available yet". */
  private fun setupCheck(check: String) {
    if (!canSend() || checking != null) return
    val w = ext?.ways?.firstOrNull { it.ownerClient } ?: return
    checking = check
    show()
    SusConnect.call("POST", path("/signin/setup/" + Uri.encode(check)), JSONObject()) { r ->
      checking = null
      if (isDestroyed) return@call
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect ext check $eid $check ok=${r.ok()} ${r.problem?.code ?: ""}")
      when {
        r.ok() -> {
          checked[check] = true
          checkWhy.remove(check)
          Extensions.extension(r.json())?.let { ext = it }
        }
        r.problem?.status == 501 && r.problem?.code == "not_enabled" -> { notBuilt += ExtensionSheet.key(w) }
        else -> {
          checked[check] = false
          checkWhy[check] = r.problem?.message.orEmpty()
        }
      }
      show()
    }
  }

  private fun cancel() {
    closeLoopback()
    browserUntil = 0L
    SusConnect.call("DELETE", path("/signin"), null) { r ->
      if (isDestroyed) return@call
      if (!r.ok()) failed(r)
      reload()
    }
  }

  /** "Add to memory": PUT …/ext/:id {memory: {on}}, drawn at once. */
  private fun setMemory() {
    val m = ext?.memory ?: return
    if (unreachable != null) return explainOffline()
    if (memoryGoing != null || !answered) return notYet()
    val to = memoryState(m).on != true
    memoryGoing = to
    show()
    SusConnect.call("PUT", path(), JSONObject().put("memory", JSONObject().put("on", to))) { r ->
      if (isDestroyed) return@call
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect connector memory $eid on=$to ok=${r.ok()} ${r.problem?.code ?: ""}")
      val next = if (r.ok()) Extensions.extension(r.json()) else null
      if (next == null) {
        memoryGoing = null
        failed(r); reload()
      } else ext = next
      show()
    }
  }

  private fun followKey(run: Extensions.Run) = "ext-run:$eid:${run.id}"

  /**
   * Run now: asked, then running since it was asked (the server starts it at once), followed until its last run is a
   * newer one than before: "Done 18:26" or "Failed 18:26: why" (the server says only {at, ok}, and lastRun.reason once
   * it has one). The follow goes on when this page closes ([SusFollow]); the page shows it when it is open.
   */
  private fun runNow(run: Extensions.Run) {
    if (!canSend()) return
    val key = followKey(run)
    if (SusFollow.status(key)?.isOver() == false) return
    val asked = System.currentTimeMillis() / 1000
    val before = run.last?.at ?: 0L
    val ctx = context().applicationContext
    val id = eid
    SusFollow.set(key, ActionStatus.asking(asked))
    SusConnect.call("POST", path("/run/" + Uri.encode(run.id)), JSONObject()) { r ->
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect ext run $id ${run.id} ok=${r.ok()} ${r.problem?.code ?: ""}")
      if (r.ok()) {
        SusFollow.follow(key, ActionStatus.running(asked), 5_000L, 30 * 60_000L) { done ->
          SusConnect.load(ctx) { o, _ ->
            val last = o?.extension(id)?.runs?.firstOrNull { it.id == run.id }?.last
            done(if (last != null && last.at > before) ActionStatus.of(last.end, last.at) else null)
          }
        }
      } else {
        SusFollow.set(key, ActionStatus.failed(asked, r.problem?.message))
        if (!isDestroyed) failed(r)
      }
      if (!isDestroyed) reload()
    }
  }

  private fun saveTextSettings() {
    val values = JSONObject()
    settingRows.filter { it.second.viewType == ListItem.TYPE_EDITTEXT_NO_PADDING }.forEach { (st, row) ->
      val v = row.stringValue.orEmpty().trim()
      if (v != st.value) values.put(st.key, v)
    }
    if (values.length() == 0) return UI.showToast("Nothing changed.", Toast.LENGTH_SHORT)
    saveSettings(values)
  }

  private fun saveSettings(values: JSONObject) {
    if (!canSend()) return
    call("PUT", "", JSONObject().put("settings", values), null) { UI.showToast("Saved.", Toast.LENGTH_SHORT) }
  }

  private fun setOn(on: Boolean) {
    if (!canSend()) return
    call("PUT", "", JSONObject().put("on", on), null)
  }

  private fun disconnect(a: Extensions.Signed) {
    if (!canSend()) return
    confirm("Disconnect ${a.name.ifEmpty { a.label }}? The assistant stops reading it.", "Disconnect", R.drawable.baseline_link_off_24) {
      SusConnect.call("DELETE", path("/accounts/" + Uri.encode(a.label)), null) { r ->
        if (isDestroyed) return@call
        val next = if (r.ok()) Extensions.extension(r.json()) else null
        if (next == null) failed(r) else ext = next
        if (SusDemo.isActive) android.util.Log.i("Suslik", "connect connector disconnect $eid ok=${next != null}")
        show()
      }
    }
  }

  /** His own one: the signed connector.delete {id, data}; he chooses whether what it put into memory stays or goes. */
  private fun delete() {
    val e = ext ?: return
    showOptions("Delete ${e.title}? It stops for good and its sign-in is forgotten. What it put into memory:",
      intArrayOf(R.id.btn_suslikConnectorKeep, R.id.btn_suslikConnectorForget, R.id.btn_cancel),
      arrayOf("Delete, keep it in memory", "Delete and remove it from memory", context().getString(R.string.Cancel)),
      intArrayOf(ViewController.OptionColor.RED, ViewController.OptionColor.RED, ViewController.OptionColor.NORMAL),
      intArrayOf(R.drawable.baseline_delete_24, R.drawable.baseline_delete_forever_24, R.drawable.baseline_cancel_24)) { _, id ->
      val data = when (id) { R.id.btn_suslikConnectorKeep -> "keep"; R.id.btn_suslikConnectorForget -> "forget"; else -> null }
      if (data != null) SusSecrets.send(this, "connector.delete", JSONObject().put("id", e.id).put("data", data), "Delete ${e.title}") { change ->
        if (change?.ok() == true && !isDestroyed) navigateBack() else reload()
      }
      true
    }
  }

  /** suslik://settings/demo-connector-fill: test values in the open forms (adb typing drops characters). */
  fun fillDemo(): Boolean {
    val all = forms.values.flatten()
    if (all.isEmpty() && input == null) return false
    all.forEach { (f, row) ->
      val v = when (f.name) {
        "label" -> "lakeside"
        "token" -> if (f.accepts("xoxp-" + "1234567890-0987654321-DemoToken")) "xoxp-" + "1234567890-0987654321-DemoToken" else "DEMO" + "personal-token-0123456789"
        "email" -> "adrian@example.com"
        "password" -> "demo-password"
        "code" -> "123456"
        else -> f.placeholder.ifEmpty { "demo" }
      }
      if (f.secret) fillTyped(row, v) else setField(row, v)
    }
    input?.let { (a, row) -> if (a.secret) fillTyped(row, "demo-password") else setField(row, "demo") }
    getRecyclerView().post { if (ready) checks.values.forEach { refresh(it.id) } }
    return true
  }

  /** A run followed from here moved on: its line changes (also when it was started from this page before). */
  private val followed: () -> Unit = { if (!isDestroyed) show() }

  init {
    SusFollow.listen(followed)
  }

  override fun destroy() {
    SusFollow.unlisten(followed)
    closeLoopback()
    super.destroy()
  }
}
