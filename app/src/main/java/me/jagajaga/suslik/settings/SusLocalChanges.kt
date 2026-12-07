/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.settings

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.LocalChanges
import me.jagajaga.suslik.core.Updates
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.util.text.TextColorSets
import org.thunderdog.challegram.util.text.TextWrapper

/**
 * A multi-line row (ListItem.TYPE_INFO_MULTILINE): the title over its lines, on its icon tile (Data health's rows);
 * the Updates page's local changes and devices.
 */
internal fun multiline(view: SettingView, tile: Int, title: String, lines: String, described: String) {
  view.setSuslikIconTile(tile)
  view.setSuslikProgress(-1f)
  view.setText(TextWrapper(title, Paints.robotoStyleProvider(16f), TextColorSets.Regular.NORMAL))
  view.setAllowMultiLineName(true)
  view.setName(lines)
  // drawn on a canvas: the words for TalkBack and the emulator checks' UI dump
  view.contentDescription = described
  view.requestLayout()
}

/** The tiles of the local changes' rows: the Updates page's colours. */
internal object LocalChangeTiles {
  val GREY = 0xFF8E99A4.toInt()
  val GREEN = 0xFF4CAF50.toInt()
  val BLUE = 0xFF3390EC.toInt()
  val RED = 0xFFE5484D.toInt()
  val WAITING = 0xFFF5A33A.toInt()
}

/**
 * Settings ▸ Updates ▸ Local changes: the code changes this server keeps on top of each release (GET /api/v1/updates,
 * server.local), in patch order, each with its state and why it was made. An update held back by one of them says so
 * at the top, and that change offers to be left out at the next update (after a confirmation) or reworked by Suslik.
 * Rows are the app's multi-line info rows with their square icon tile (as Data health's), on cards like Updates'.
 */
// feature: updates
class SusLocalChangesController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikLocalChanges
  override fun getName(): CharSequence = LocalChanges.TITLE

  private var local: LocalChanges? = null
  private var error: String? = null
  private var loaded = false
  /** An action sent, waiting for the server: its buttons do nothing meanwhile. */
  private var busy = false

  companion object {
    /** Something was acted on: the Updates page reloads when it is back on screen. */
    @JvmStatic var acted = false
  }

  private fun load() {
    me.jagajaga.suslik.ui.SusApi.callCoded("GET", Updates.PATH, null) { text, err ->
      UI.post {
        if (isDestroyed) return@post
        loaded = true
        if (text != null) {
          runCatching { Updates.parse(text).local }
            .onSuccess { local = it; error = null }
            .onFailure { error = "Couldn't read the server's answer" }
        } else {
          error = LocalChanges.refused(err?.status ?: 0, err?.message)
        }
        rebuild()
      }
    }
  }

  override fun onReady() = load()

  private fun row(id: Int, icon: Int, data: Any) = ListItem(ListItem.TYPE_INFO_MULTILINE, id, icon, "", false).setData(data)

  private class WaitingRow(val title: String, val lines: String, val described: String)

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val l = local
    when {
      !loaded -> { addNote("Loading…"); return@buildList }
      l == null -> { addNote(error ?: "This server doesn't keep a list of local changes", if (error != null) ColorId.textNegative else 0); return@buildList }
    }
    l!!
    l.waitingLine()?.let { line ->
      val w = l.waiting!!
      // once its blocker is reworked the update can go ahead: the conflict's detail is no longer the news
      val why = l.waitingWhy()!!.replaceFirstChar { it.uppercase() }
      val lines = listOfNotNull(why, w.detail.takeIf { it.isNotBlank() && l.blocking() }).joinToString("\n")
      addCard(listOf(row(R.id.btn_suslikLocalWaiting, R.drawable.baseline_update_24, WaitingRow(l.waitingTitle()!!, lines, line))))
    }
    if (l.drift) addNote(LocalChanges.DRIFT, ColorId.textNegative)
    if (l.changes.isEmpty()) {
      addNote("No local changes: this server runs the release as it is")
      return@buildList
    }
    addHeader(l.countLine())
    addCard(buildList {
      // one row per change: a rework asked or ready reads in its own row's state
      for (r in l.rows()) {
        val c = r.change
        add(row(R.id.btn_suslikLocalChange, if (r.reworking) R.drawable.baseline_edit_24 else stateIcon(c.state), r))
        // the change that holds the update back offers the two ways out, right under it, until a rework is asked
        if (l.offersActions(c)) {
          // a plain action: its confirmation carries the warning
          add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikLocalDrop, R.drawable.baseline_fast_forward_24, LocalChanges.UPDATE_WITHOUT, false).setData(c))
          add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikLocalRework, R.drawable.baseline_edit_24, LocalChanges.REWORK_IT, false).setData(c))
        }
      }
    })
    addNote(LocalChanges.HINT)
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
  }

  private fun stateIcon(s: LocalChanges.State) = when (s) {
    LocalChanges.State.APPLIED -> R.drawable.baseline_check_circle_24
    LocalChanges.State.RETIRED -> R.drawable.templarian_baseline_source_merge_24 // merged into the release
    LocalChanges.State.BLOCKED -> R.drawable.baseline_block_24
    LocalChanges.State.REWORKED -> R.drawable.baseline_check_circle_24
    LocalChanges.State.DROPPED -> R.drawable.baseline_remove_circle_24
    LocalChanges.State.UNKNOWN -> R.drawable.baseline_code_24
  }

  private fun stateTile(s: LocalChanges.State) = when (s) {
    LocalChanges.State.APPLIED, LocalChanges.State.REWORKED -> LocalChangeTiles.GREEN
    LocalChanges.State.BLOCKED -> LocalChangeTiles.RED
    else -> LocalChangeTiles.GREY
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    if (item.viewType == ListItem.TYPE_SETTING) view.setAllowMultiLineName(true) // wrap, never cut short
    when (item.id) {
      R.id.btn_suslikLocalChange -> {
        val r = item.data as? LocalChanges.Row ?: return
        val c = r.change
        // being reworked: blue, as the rework's button was
        val tile = if (r.reworking) LocalChangeTiles.BLUE else stateTile(c.state)
        multiline(view, tile, c.title, r.lines.joinToString("\n"), (listOf(c.title) + r.lines).joinToString(", "))
      }
      R.id.btn_suslikLocalWaiting -> {
        val w = item.data as? WaitingRow ?: return
        multiline(view, if (local?.blocking() == false) LocalChangeTiles.GREEN else LocalChangeTiles.WAITING, w.title, w.lines, w.described)
      }
      R.id.btn_suslikLocalDrop -> view.setSuslikIconTile(LocalChangeTiles.GREY)
      R.id.btn_suslikLocalRework -> view.setSuslikIconTile(LocalChangeTiles.BLUE)
    }
  }

  private fun send(c: LocalChanges.Change, action: String) {
    if (busy) return
    busy = true
    me.jagajaga.suslik.ui.SusApi.callCoded("POST", LocalChanges.ACTION_PATH + c.id, LocalChanges.actionBody(action)) { text, err ->
      UI.post {
        busy = false
        if (isDestroyed) return@post
        if (text != null) {
          acted = true
          UI.showToast(LocalChanges.done(action), Toast.LENGTH_LONG)
        } else {
          UI.showToast(LocalChanges.refused(err?.status ?: 0, err?.message), Toast.LENGTH_LONG)
        }
        load()
      }
    }
  }

  override fun onClick(v: View) {
    val data = (v.tag as? ListItem)?.data
    val c = data as? LocalChanges.Change ?: (data as? LocalChanges.Row)?.change
    when (v.id) {
      R.id.btn_suslikLocalDrop -> if (c != null) {
        confirm(LocalChanges.dropQuestion(c, local?.waiting), LocalChanges.UPDATE_WITHOUT, R.drawable.baseline_fast_forward_24) { send(c, LocalChanges.DROP) }
      }
      R.id.btn_suslikLocalRework -> if (c != null) send(c, LocalChanges.REWORK)
      R.id.btn_suslikLocalChange -> c?.detail?.let { UI.showToast(it, Toast.LENGTH_LONG) }
    }
  }
}
