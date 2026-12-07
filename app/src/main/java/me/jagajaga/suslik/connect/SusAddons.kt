/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.connect

import android.content.Context
import android.view.View
import me.jagajaga.suslik.core.Addons
import me.jagajaga.suslik.core.BackupCopies
import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.core.CopyCatch
import me.jagajaga.suslik.core.Secrets
import me.jagajaga.suslik.core.When
import me.jagajaga.suslik.graphs.askInNewChat
import me.jagajaga.suslik.secure.SusSecrets
import me.jagajaga.suslik.secure.action
import me.jagajaga.suslik.secure.header
import me.jagajaga.suslik.secure.multi
import me.jagajaga.suslik.secure.note
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addCard
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

// ---------------------------------------------------------------- the rows (Connections ▸ Your add-ons)

/** Your add-ons' row of one add-on (its data): the connector row's look, with what it did and when it runs next. */
internal class AddonRow(val c: Connect.Connector)

internal fun addonRow(c: Connect.Connector): ListItem =
  ListItem(ListItem.TYPE_INFO_MULTILINE, R.id.btn_suslikMoreAddon, R.drawable.baseline_extension_24, "", false).setData(AddonRow(c))

/** An add-on's row: its title, what it did (why it failed, Paused), and when it runs next; the connector row's state mark. */
internal fun bindAddonRow(view: SettingView, c: Connect.Connector) {
  val line = Addons.subtitle(c)
  val next = Addons.next(c, When.nowSeconds(), When.local())
  bindTitledRow(view, c.title, listOf(line, next).filter { it.isNotEmpty() }.joinToString("\n"), connectorTile(c),
    if (c.isKnown()) Connect.tone(c) else null, c.title + ", " + line + (if (next.isEmpty()) "" else ", $next"))
}

// ---------------------------------------------------------------- one add-on's sheet

/**
 * One of his add-ons (docs/API.md "Addon"): where it stands, its last and next run, what it reads and writes, when it
 * runs, what it may reach and which keys it gets, each in the server's own words; that it runs sealed off. Pause is
 * unsigned (it only takes power away); Resume (connector.on), Roll back (addon.rollback, offered only when there is a
 * version before its last change) and Remove (connector.delete, the notes it wrote always stay) are signed, confirmed
 * as Secrets' changes are. Change in chat opens a new chat that starts the sentence for him.
 *
 * A copy of the backup (the backup-copy recipe, BackupCopies) adds its setup block, driven by its Copy in the backup
 * summary: where it goes and the account, the sign-in (the port held on the phone's loopback addresses before the
 * browser opens, its answer caught there and sent on; the address pasted when it did not come back), Turn on (the
 * signed backup.copy.on), Copy now. Its Pause is the signed backup.copy.pause (pausing a copy lowers protection); its
 * Resume the copy's own unsigned PUT.
 */
// feature: connect.list
class SusAddonController(context: Context, tdlib: Tdlib, private val cid: String) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikAddon
  override fun getName(): CharSequence = addon?.title ?: "Add-on"
  override fun screenName(): String = "addon-$cid"

  private var addon: Connect.Connector? = SusConnect.known(context)?.more?.get(cid)?.takeIf { it.addon != null }
  private var answered = false
  /** The copy this add-on makes (backup-copy), from the backup summary or its own route's last answer; null for others. */
  private var copy: BackupCopies.Copy? = BackupCopies.of(SusConnect.known(context)?.backup, cid)

  override fun reload() = SusConnect.load(context()) { o, p ->
    if (isDestroyed) return@load
    if (o != null) {
      addon = o.more?.get(cid)?.takeIf { it.addon != null }
      copy = BackupCopies.of(o.backup, cid)
      answered = true
    }
    noteReach(if (o == null) p else null)
    headerView?.updateTextTitle(id, getName())
    val c = addon
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect addon $cid: state=${c?.state} on=${c?.on} next=${c?.addon?.nextRun} " +
      "rollback=${Addons.canRollBack(c)} offline=${unreachable != null} copy=${copy?.state}")
    // a load that crossed a sign-in just started (still the state before it) does not end it
    copy?.let { if (!openWhenReady || it.state == "signing_in") follow(it) }
    show()
  }

  private fun show() {
    val c = addon
    val k = copy
    render(listOf(answered, unreachable, c?.state, c?.detail, c?.on, c?.digest, c?.addon?.lastRun?.at, c?.addon?.nextRun, c?.addon?.previous,
      k?.state, k?.detail, k?.account, k?.lastRunAt, k?.runningSince, k?.copyNowAfter, k?.login?.url?.length, k?.head, portTaken, pasting, said).joinToString("|"))
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val c = addon
    val a = c?.addon
    if (c == null || a == null) {
      add(note(when {
        unreachable != null -> ROW_OFFLINE
        answered -> "This add-on is no longer on your server."
        else -> "Loading…"
      }))
      if (unreachable != null) addCard(listOf(action(R.id.btn_suslikConnectRetry, R.drawable.baseline_refresh_24, "Try again")))
      return@buildList
    }
    if (c.blurb.isNotEmpty()) add(note(c.blurb))
    val now = When.nowSeconds()
    val k = copy?.takeIf { BackupCopies.isCopy(c) }
    val tone = if (k != null) BackupCopies.tone(k) else Connect.tone(c)
    val failed = tone == Connect.Tone.FAILED
    val rows = mutableListOf<ListItem>()
    rows += multi(R.id.btn_suslikAddonStatus, if (k != null && BackupCopies.waitsForYou(k)) R.drawable.baseline_schedule_24 else when (tone) {
      Connect.Tone.CONNECTED -> R.drawable.baseline_check_circle_24
      Connect.Tone.FAILED -> R.drawable.baseline_error_24
      Connect.Tone.MOVING -> R.drawable.baseline_sync_24
      else -> R.drawable.baseline_pause_24
    }, "Status", if (k != null) BackupCopies.status(k) else Addons.status(c), red = failed)
    if (k == null) {
      val last = Addons.lastRun(c, now)
      if (last.isNotEmpty()) rows += multi(R.id.btn_suslikAddonRun, R.drawable.baseline_history_24, "Last run", last, red = a.lastRun?.ok == false)
      val next = Addons.nextRun(c, now, When.local())
      if (next.isNotEmpty()) rows += multi(R.id.btn_suslikAddonNext, R.drawable.baseline_schedule_24, "Next run", next)
    } else if (k.state == "on" || k.state == "failed") {
      rows += multi(R.id.btn_suslikAddonNext, R.drawable.baseline_schedule_24, "Next copy", Addons.schedule(a, When.local()))
    }
    addCard(rows)
    if (unreachable != null) add(note(ROW_OFFLINE))
    if (k != null) addCopyBlock(k, now)
    // What it does, in the server's words, one part per row (a part the server does not send is left out).
    add(header("What it does"))
    addCard(listOfNotNull(
      part(R.drawable.baseline_description_24, "Reads", a.reads),
      part(R.drawable.baseline_edit_24, "Writes", a.writes),
      part(R.drawable.baseline_schedule_24, "When", listOf(Addons.schedule(a, When.local()))),
      part(R.drawable.baseline_public_24, "Can reach", a.reach),
      part(R.drawable.baseline_vpn_key_24, "Keys", a.gets)))
    add(note(Addons.SEALED))
    add(header("Your add-on"))
    if (k != null) {
      // a copy: Pause (signed) and Resume only as its own actions say; Remove keeps what is already in the place
      addCard(listOfNotNull(
        if (k.can("resume")) action(R.id.btn_suslikAddonResume, R.drawable.baseline_check_24, "Resume") else null,
        if (k.can("pause")) action(R.id.btn_suslikAddonPause, R.drawable.baseline_pause_24, "Pause") else null,
        action(R.id.btn_suslikAddonChange, R.drawable.baseline_chat_bubble_24, "Change in chat"),
        action(R.id.btn_suslikAddonRemove, R.drawable.baseline_delete_24, "Remove", red = true)))
      add(note("Turning it on, pausing and removing are signed changes, confirmed on this phone as for Secrets. " + BackupCopies.removeNote(k.title)))
      return@buildList
    }
    addCard(listOfNotNull(
      if (Addons.paused(c)) action(R.id.btn_suslikAddonResume, R.drawable.baseline_check_24, "Resume")
      else action(R.id.btn_suslikAddonPause, R.drawable.baseline_pause_24, "Pause"),
      action(R.id.btn_suslikAddonChange, R.drawable.baseline_chat_bubble_24, "Change in chat"),
      if (Addons.canRollBack(c)) action(R.id.btn_suslikAddonRollBack, R.drawable.baseline_undo_24, "Roll back") else null,
      action(R.id.btn_suslikAddonRemove, R.drawable.baseline_delete_24, "Remove", red = true)))
    add(note("Resuming, rolling back and removing are signed changes, confirmed on this phone as for Secrets."))
  }

  // ---------------------------------------------------------------- a copy of the backup: its setup block

  /** The phone's hold on the sign-in's port (both loopback addresses), from before the browser opens until its answer. */
  private var catcher: CopyCatch? = null
  /** The port could not be held: the sign-in did not start. */
  private var portTaken = false
  /** A sign-in this sheet started: its page opens once the server hands out its address. */
  private var openWhenReady = false
  /** The paste fallback's field is shown. */
  private var pasting = false
  private var redirectRow: ListItem? = null
  /** What the sheet said after Copy now (or a refused step), until the next answer. */
  private var said: String? = null
  private var pollUntil = 0L
  private val copyPoll = Runnable { if (!isDestroyed) pollCopy() }

  /** Where it goes, the account, the last copy; the state's sentence; what the provider grants; the step's button. */
  private fun MutableList<ListItem>.addCopyBlock(k: BackupCopies.Copy, now: Long) {
    val b = BackupCopies.block(k, now, When.local())
    add(header(k.label))
    addCard(b.rows.map { r ->
      multi(R.id.btn_suslikCopyRow, when (r.name) {
        "Where" -> R.drawable.baseline_folder_24
        "Account" -> R.drawable.baseline_account_circle_24
        else -> R.drawable.baseline_history_24
      }, r.name, r.text, red = r.red)
    } + multi(R.id.btn_suslikCopyDetail, if (b.progress) R.drawable.baseline_sync_24 else if (b.detailRed) R.drawable.baseline_error_24
      else R.drawable.baseline_info_24, if (b.progress) "In progress" else "State", b.detail, red = b.detailRed))
    if (b.grant.isNotEmpty()) add(note(b.grant))
    val buttons = b.buttons.map { btn ->
      when (btn) {
        BackupCopies.Button.SIGN_IN -> action(R.id.btn_suslikCopySignIn, R.drawable.baseline_open_in_browser_24, BackupCopies.signInLabel(k))
        BackupCopies.Button.CANCEL_SIGN_IN -> action(R.id.btn_suslikCopyCancel, R.drawable.baseline_cancel_24, "Cancel the sign-in", red = true)
        BackupCopies.Button.TURN_ON -> action(R.id.btn_suslikCopyTurnOn, R.drawable.baseline_check_24, "Turn on")
        BackupCopies.Button.COPY_NOW -> action(R.id.btn_suslikCopyNow, R.drawable.baseline_cloud_upload_24, "Copy now")
          .setTextColorId(if (b.copyNowEnabled) ColorId.textNeutral else ColorId.textLight)
      }
    }.toMutableList()
    if (b.paste) {
      if (!pasting) buttons += action(R.id.btn_suslikCopyPaste, R.drawable.baseline_content_paste_24, BackupCopies.PASTE)
    }
    if (buttons.isNotEmpty()) addCard(buttons)
    if (b.paste && pasting) {
      val row = redirectRow ?: secretRow(R.id.edit_suslikCopyRedirect, k.login?.inputLabel?.ifEmpty { null } ?: "The address your browser shows", 4096)
        .also { redirectRow = it }
      addCard(listOf(row, action(R.id.btn_suslikCopyPasteSend, R.drawable.baseline_send_24, "Send")))
      add(note("Paste it here only from this sign-in: it lets the server finish it."))
    }
    if (portTaken) add(note(BackupCopies.PORT_TAKEN).setTextColorId(ColorId.textNegative))
    said?.let { add(note(it)) }
    if (b.copyNowNote.isNotEmpty()) add(note(b.copyNowNote))
    if (k.state == "ready") add(note("Turning it on is a signed change, confirmed on this phone. The first copy starts at once."))
  }

  /** A copy's state from its own route: shown at once; its page opened when this sheet started the sign-in; followed while it moves. */
  private fun follow(next: BackupCopies.Copy) {
    copy = next
    val l = next.login
    if (openWhenReady && next.state == "signing_in" && l != null) {
      openWhenReady = false
      openSignIn(l)
    }
    if (next.state != "signing_in") {
      // no sign-in waits (caught, cancelled, refused, or ended elsewhere): nothing listens any more
      openWhenReady = false
      closeCatch()
      pasting = false
    }
    if (next.moving() || openWhenReady) poll() else stopPolling()
  }

  private fun poll() {
    val now = System.currentTimeMillis()
    if (pollUntil == 0L) pollUntil = now + BackupCopies.POLL_FOR_MS
    UI.removePendingRunnable(copyPoll)
    if (now < pollUntil) UI.post(copyPoll, BackupCopies.POLL_MS) else stopPolling()
  }

  private fun stopPolling() {
    UI.removePendingRunnable(copyPoll)
    pollUntil = 0L
  }

  private fun pollCopy() {
    SusConnect.call("GET", BackupCopies.path(cid), null) { r ->
      if (isDestroyed) return@call
      val next = BackupCopies.copy(r.json())
      if (r.ok() && next != null) {
        val was = copy?.state
        follow(next)
        if (was != next.state) reload() else show()
      } else poll()
    }
  }

  /**
   * Sign in to the place: the port is held on both loopback addresses first (when it can't be, nothing starts), then the
   * server starts rclone's sign-in; its consent page opens in the browser once the server hands it out.
   */
  private fun signIn(k: BackupCopies.Copy) {
    if (unreachable != null) return explainOffline()
    closeCatch()
    said = null
    val held = try { CopyCatch.open() } catch (e: java.io.IOException) { null }
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect copy $cid signin port held=${held != null}")
    if (held == null) {
      portTaken = true
      return show()
    }
    portTaken = false
    catcher = held
    openWhenReady = true
    SusConnect.call("POST", BackupCopies.path(k.id) + "/signin", JSONObject()) { r ->
      if (isDestroyed) return@call
      val next = BackupCopies.copy(r.json())
      if (!r.ok() || next == null) {
        openWhenReady = false
        closeCatch()
        failed(r)
        return@call reload()
      }
      follow(next)
      show()
    }
  }

  /** The consent page, after the catch listens for this sign-in's own state; the demo plays the browser instead. */
  private fun openSignIn(l: BackupCopies.Login) {
    val held = catcher ?: return
    val state = l.state()
    if (state.isEmpty()) return closeCatch()
    held.expect(state) { redirect -> UI.post { if (!isDestroyed) sendRedirect(redirect) } }
    if (SusDemo.isActive) return demoBrowser(state)
    openBrowser(l.url)
  }

  /** The demo's browser after the consent: a real request to the phone's own catch, as the browser would make. */
  private fun demoBrowser(state: String) = Thread({
    runCatching {
      Thread.sleep(1200)
      java.net.Socket("127.0.0.1", BackupCopies.PORT).use { sock ->
        sock.soTimeout = 3000
        sock.getOutputStream().write(("GET /?state=" + android.net.Uri.encode(state) + "&code=demo-code HTTP/1.1\r\nHost: localhost:" +
          BackupCopies.PORT + "\r\nConnection: close\r\n\r\n").toByteArray(Charsets.ISO_8859_1))
        sock.getInputStream().readBytes()
      }
    }
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect copy $cid demo browser done")
  }, "sus-copy-demo-browser").apply { isDaemon = true }.start()

  /** The caught (or pasted) address to the server, once; the check follows. */
  private fun sendRedirect(redirect: String) {
    closeCatch()
    SusConnect.call("POST", BackupCopies.path(cid) + "/signin/input", BackupCopies.inputBody(redirect)) { r ->
      if (isDestroyed) return@call
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect copy $cid signin input ok=${r.ok()} ${r.problem?.code ?: ""}")
      val next = BackupCopies.copy(r.json())
      if (r.ok() && next != null) follow(next) else said = r.problem?.message ?: "That didn't work. Start the sign-in again."
      reload()
    }
  }

  /** The address he pasted: taken (and blanked) from its field, then sent as a caught one is. */
  private fun sendPasted() {
    val row = redirectRow ?: return
    val value = takeTyped(row)[row].orEmpty().trim()
    if (value.isEmpty()) return UI.showToast("Paste the address first.", android.widget.Toast.LENGTH_SHORT)
    pasting = false
    sendRedirect(value)
  }

  private fun cancelSignIn() {
    openWhenReady = false
    closeCatch()
    SusConnect.call("DELETE", BackupCopies.path(cid) + "/signin", null) { r ->
      if (isDestroyed) return@call
      BackupCopies.copy(r.json())?.takeIf { r.ok() }?.let { follow(it) } ?: failed(r)
      reload()
    }
  }

  private fun closeCatch() {
    catcher?.close()
    catcher = null
  }

  /** Turn on: the signed backup.copy.on {id, head}, the head of the check he sees. */
  private fun turnOn(k: BackupCopies.Copy) {
    if (unreachable != null) return explainOffline()
    val req = BackupCopies.turnOn(k) ?: return
    SusSecrets.send(this, req.op, req.body, "Turn on the copy in ${k.title}") { reload() }
  }

  /** Copy now: unsigned; 202 started, or why not (running, once an hour: when it may start again). */
  private fun copyNow(k: BackupCopies.Copy) {
    if (unreachable != null) return explainOffline()
    val b = BackupCopies.block(k, When.nowSeconds(), When.local())
    if (!b.copyNowEnabled) return
    SusConnect.call("POST", BackupCopies.path(k.id) + "/now", JSONObject()) { r ->
      if (isDestroyed) return@call
      val p = r.problem
      said = BackupCopies.afterCopyNow(r.reply?.status ?: 0, p?.code, p?.message, copy, (p?.retryAfterSec ?: 0).toLong(), When.nowSeconds(), When.local())
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect copy $cid now status=${r.reply?.status} code=${p?.code}")
      reload()
    }
  }

  override fun destroy() {
    stopPolling()
    closeCatch()
    super.destroy()
  }

  /** One part: its lines as the server wrote them (wrapped, never cut), its name small under them; null when it has none. */
  private fun part(icon: Int, name: String, lines: List<String>): ListItem? {
    val text = lines.filter { it.isNotEmpty() }
    return if (text.isEmpty()) null else multi(R.id.btn_suslikAddonPart, icon, name, text.joinToString("\n") { Connect.keepHosts(it) })
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setDrawModifier(null)
    val k = copy?.takeIf { BackupCopies.isCopy(addon) }
    view.setSuslikIconTile(if (item.id == R.id.btn_suslikAddonStatus) addon?.let { toneTile(if (k != null) BackupCopies.tone(k) else Connect.tone(it)) } ?: 0 else 0)
    view.setDataColorId(0)
    super.bind(item, view, isUpdate)
  }

  override fun onClick(v: View) {
    val c = addon ?: return
    val k = copy?.takeIf { BackupCopies.isCopy(c) }
    when (v.id) {
      R.id.btn_suslikConnectRetry -> reload()
      R.id.btn_suslikAddonPause -> if (k != null) pauseCopy(c) else pause(c)
      R.id.btn_suslikAddonResume -> if (k != null) resumeCopy() else resume(c)
      R.id.btn_suslikCopySignIn -> k?.let { signIn(it) }
      R.id.btn_suslikCopyCancel -> cancelSignIn()
      R.id.btn_suslikCopyTurnOn -> k?.let { turnOn(it) }
      R.id.btn_suslikCopyNow -> k?.let { copyNow(it) }
      R.id.btn_suslikCopyPaste -> { pasting = true; show() }
      R.id.btn_suslikCopyPasteSend -> sendPasted()
      R.id.btn_suslikAddonChange -> askInNewChat(Addons.changePrompt(c.title))
      R.id.btn_suslikAddonRollBack -> rollBack(c)
      R.id.btn_suslikAddonRemove -> remove(c)
    }
  }

  /** Pause: unsigned (it only takes power away), behind a question; the server's answer is drawn at once. */
  private fun pause(c: Connect.Connector) {
    if (unreachable != null) return explainOffline()
    confirm("Pause ${c.title}? It stops running until you resume it; what it wrote stays. Resuming is a signed change.",
      "Pause", R.drawable.baseline_pause_24) {
      SusConnect.call("PUT", "${Connect.BASE}/more/${c.id}", JSONObject().put("on", false)) { r ->
        if (isDestroyed) return@call
        if (SusDemo.isActive) android.util.Log.i("Suslik", "connect addon $cid pause ok=${r.ok()}")
        Connect.connector(r.json())?.takeIf { r.ok() && it.addon != null }?.let { addon = it } ?: failed(r)
        reload()
      }
    }
  }

  /**
   * Pause on a copy: the signed backup.copy.pause {id} (it lowers protection), never the add-on's unsigned off, which
   * the server refuses for a copy.
   */
  private fun pauseCopy(c: Connect.Connector) {
    if (unreachable != null) return explainOffline()
    val req = BackupCopies.pause(cid)
    confirm("Pause ${c.title}? No copy is made until you resume it; what is already there stays. Pausing is a signed change.",
      "Pause", R.drawable.baseline_pause_24) {
      SusSecrets.send(this, req.op, req.body, "Pause ${c.title}") { reload() }
    }
  }

  /** Resume a paused copy: its own unsigned PUT …/backup/copies/:id {on: true}. */
  private fun resumeCopy() {
    if (unreachable != null) return explainOffline()
    val req = BackupCopies.resume(cid)
    SusConnect.call(req.method, req.path, req.body) { r ->
      if (isDestroyed) return@call
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect copy $cid resume ok=${r.ok()}")
      BackupCopies.copy(r.json())?.takeIf { r.ok() }?.let { copy = it } ?: failed(r)
      reload()
    }
  }

  /** Resume: the signed connector.on {id, digest} (the digest of what is installed, as the server sent it). */
  private fun resume(c: Connect.Connector) {
    if (unreachable != null) return explainOffline()
    SusSecrets.send(this, "connector.on", JSONObject().put("id", c.id).put("digest", c.digest), "Resume ${c.title}") { reload() }
  }

  /** Roll back: the signed addon.rollback {id, digest of the version before its last change}, behind a question. */
  private fun rollBack(c: Connect.Connector) {
    val previous = c.addon?.previous.orEmpty()
    if (previous.isEmpty()) return
    if (unreachable != null) return explainOffline()
    confirm(Addons.ROLL_BACK_QUESTION, "Roll back", R.drawable.baseline_undo_24) {
      SusSecrets.send(this, "addon.rollback", Secrets.rollbackArgs(c.id, previous), "Roll back ${c.title}") { reload() }
    }
  }

  /** Remove: the signed connector.delete {id, data: keep}; the notes it wrote always stay in his vault. */
  private fun remove(c: Connect.Connector) {
    if (unreachable != null) return explainOffline()
    val question = if (BackupCopies.isCopy(c)) "Remove ${c.title}? " + BackupCopies.removeNote(copy?.title ?: c.title) else Addons.removeQuestion(c)
    confirm(question, "Remove", R.drawable.baseline_delete_24) {
      SusSecrets.send(this, "connector.delete", JSONObject().put("id", c.id).put("data", "keep"), "Remove ${c.title}") { change ->
        if (change?.ok() == true && !isDestroyed) navigateBack() else reload()
      }
    }
  }
}
