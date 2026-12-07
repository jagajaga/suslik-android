/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.connect

import android.content.Context
import android.view.View
import me.jagajaga.suslik.core.Addons
import me.jagajaga.suslik.core.Connect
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
 */
// feature: connect.list
class SusAddonController(context: Context, tdlib: Tdlib, private val cid: String) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikAddon
  override fun getName(): CharSequence = addon?.title ?: "Add-on"
  override fun screenName(): String = "addon-$cid"

  private var addon: Connect.Connector? = SusConnect.known(context)?.more?.get(cid)?.takeIf { it.addon != null }
  private var answered = false

  override fun reload() = SusConnect.load(context()) { o, p ->
    if (isDestroyed) return@load
    if (o != null) {
      addon = o.more?.get(cid)?.takeIf { it.addon != null }
      answered = true
    }
    noteReach(if (o == null) p else null)
    headerView?.updateTextTitle(id, getName())
    val c = addon
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect addon $cid: state=${c?.state} on=${c?.on} next=${c?.addon?.nextRun} " +
      "rollback=${Addons.canRollBack(c)} offline=${unreachable != null}")
    render(listOf(answered, unreachable, c?.state, c?.detail, c?.on, c?.digest, c?.addon?.lastRun?.at, c?.addon?.nextRun, c?.addon?.previous).joinToString("|"))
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
    val tone = Connect.tone(c)
    val failed = tone == Connect.Tone.FAILED
    val rows = mutableListOf<ListItem>()
    rows += multi(R.id.btn_suslikAddonStatus, when (tone) {
      Connect.Tone.CONNECTED -> R.drawable.baseline_check_circle_24
      Connect.Tone.FAILED -> R.drawable.baseline_error_24
      Connect.Tone.MOVING -> R.drawable.baseline_sync_24
      else -> R.drawable.baseline_pause_24
    }, "Status", Addons.status(c), red = failed)
    val last = Addons.lastRun(c, now)
    if (last.isNotEmpty()) rows += multi(R.id.btn_suslikAddonRun, R.drawable.baseline_history_24, "Last run", last, red = a.lastRun?.ok == false)
    val next = Addons.nextRun(c, now, When.local())
    if (next.isNotEmpty()) rows += multi(R.id.btn_suslikAddonNext, R.drawable.baseline_schedule_24, "Next run", next)
    addCard(rows)
    if (unreachable != null) add(note(ROW_OFFLINE))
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
    addCard(listOfNotNull(
      if (Addons.paused(c)) action(R.id.btn_suslikAddonResume, R.drawable.baseline_check_24, "Resume")
      else action(R.id.btn_suslikAddonPause, R.drawable.baseline_pause_24, "Pause"),
      action(R.id.btn_suslikAddonChange, R.drawable.baseline_chat_bubble_24, "Change in chat"),
      if (Addons.canRollBack(c)) action(R.id.btn_suslikAddonRollBack, R.drawable.baseline_undo_24, "Roll back") else null,
      action(R.id.btn_suslikAddonRemove, R.drawable.baseline_delete_24, "Remove", red = true)))
    add(note("Resuming, rolling back and removing are signed changes, confirmed on this phone as for Secrets."))
  }

  /** One part: its lines as the server wrote them (wrapped, never cut), its name small under them; null when it has none. */
  private fun part(icon: Int, name: String, lines: List<String>): ListItem? {
    val text = lines.filter { it.isNotEmpty() }
    return if (text.isEmpty()) null else multi(R.id.btn_suslikAddonPart, icon, name, text.joinToString("\n") { Connect.keepHosts(it) })
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setDrawModifier(null)
    view.setSuslikIconTile(if (item.id == R.id.btn_suslikAddonStatus) addon?.let { toneTile(Connect.tone(it)) } ?: 0 else 0)
    view.setDataColorId(0)
    super.bind(item, view, isUpdate)
  }

  override fun onClick(v: View) {
    val c = addon ?: return
    when (v.id) {
      R.id.btn_suslikConnectRetry -> reload()
      R.id.btn_suslikAddonPause -> pause(c)
      R.id.btn_suslikAddonResume -> resume(c)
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
    confirm(Addons.removeQuestion(c), "Remove", R.drawable.baseline_delete_24) {
      SusSecrets.send(this, "connector.delete", JSONObject().put("id", c.id).put("data", "keep"), "Remove ${c.title}") { change ->
        if (change?.ok() == true && !isDestroyed) navigateBack() else reload()
      }
    }
  }
}
