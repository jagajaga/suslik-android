/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notes

import android.content.Context
import android.widget.Toast
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.ui.SusApi
import me.jagajaga.suslik.ui.SusLinks
import org.json.JSONArray
import org.json.JSONObject
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI

/**
 * Notes: the owner's Obsidian vault, read-only, through the gateway (/api/v1/notes). Telegram X screens:
 * [SusNotesController] (Today, folders, recent, search), [SusNoteFolderController], and [SusNoteController]
 * (a note as an Instant View page).
 */
object SusNotes {
  /** Opens Notes, or a note over the Notes page (suslik://note/<path>). From any activity. */
  @JvmStatic
  fun open(context: Context, path: String? = null) {
    val activity = context as? MainActivity
    if (activity == null) {
      context.startActivity(SusLinks.intent(context, if (path.isNullOrEmpty()) SusLink.notes() else SusLink.note(path)))
      return
    }
    val tdlib = activity.currentTdlib()
    val nav = activity.navigation()
    if (path.isNullOrEmpty()) {
      me.jagajaga.suslik.ui.SusDrawer.openSection(activity, SusNotesController(activity, tdlib))
      return
    }
    load(path) { note ->
      val c = SusNoteController(activity, tdlib, note)
      // Back from a linked note goes to Notes, not to whatever was open.
      val current = nav.currentStackItem
      if (current is SusNotesController || current is SusNoteFolderController || current is SusNoteController) {
        nav.navigateTo(c)
      } else {
        me.jagajaga.suslik.ui.SusDrawer.openSection(activity, c, under = SusNotesController(activity, tdlib))
      }
    }
  }

  /** Opens a note from a Notes screen (the note goes over it). */
  fun openFrom(parent: ViewController<*>, path: String, mtime: Long = 0) {
    load(path, mtime) { note ->
      if (!parent.isDestroyed) parent.navigateTo(SusNoteController(parent.context(), parent.tdlib(), note))
    }
  }

  /** Fetches a note; shows the server's message instead when it can't. */
  fun load(path: String, mtime: Long = 0, then: (Note) -> Unit) {
    SusApi.call("GET", "/api/v1/notes/note?path=" + SusApi.q(path), null) { json, err ->
      UI.post {
        val note = json?.let { runCatching { Note.parse(JSONObject(it)) }.getOrNull() }
        if (note == null) {
          UI.showToast(err ?: "?", Toast.LENGTH_LONG)
          return@post
        }
        val n = if (note.mtime == 0L && mtime > 0) note.copy(mtime = mtime) else note
        remember(n)
        then(n)
      }
    }
  }

  // Recent: the notes opened lately on this phone, newest first.

  private const val PREFS = "suslik_notes"
  private const val RECENT = "recent"
  private const val RECENT_MAX = 12

  private fun prefs() = UI.getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  fun recent(): List<NoteRow> {
    if (SusDemo.isActive) return NotesDemo.recent
    return runCatching { NoteRow.list(JSONArray(prefs().getString(RECENT, "[]"))) }.getOrDefault(emptyList())
  }

  private fun remember(n: Note) {
    if (SusDemo.isActive) return
    val row = NoteRow(n.path, n.title, n.mtime, null)
    val list = listOf(row) + recent().filter { it.path != n.path }
    prefs().edit().putString(RECENT, JSONArray().apply { list.take(RECENT_MAX).forEach { put(it.toJson()) } }.toString()).apply()
  }

  /** Signed out: forget what was opened. */
  @JvmStatic
  fun clear() = prefs().edit().clear().apply()
}
