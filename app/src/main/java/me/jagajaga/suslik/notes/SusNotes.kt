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
  fun open(context: Context, path: String? = null) = openLink(context, if (path.isNullOrEmpty()) null else SusLink.note(path))

  /** Opens a document in the assistant's workspace (suslik://workspace/<path>) over the Notes page. From any activity. */
  // feature: notes
  @JvmStatic
  fun openWorkspace(context: Context, path: String) = openLink(context, SusLink.workspace(path))

  /** [link]: a note or workspace document, null for the Notes page. */
  private fun openLink(context: Context, link: SusLink?) {
    val activity = context as? MainActivity
    if (activity == null) {
      context.startActivity(SusLinks.intent(context, link ?: SusLink.notes()))
      return
    }
    val tdlib = activity.currentTdlib()
    val nav = activity.navigation()
    if (link == null) {
      me.jagajaga.suslik.ui.SusDrawer.openSection(activity, SusNotesController(activity, tdlib))
      return
    }
    load(link) { note ->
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
  fun openFrom(parent: ViewController<*>, path: String, mtime: Long = 0) = openFrom(parent, SusLink.note(path), mtime)

  /** Opens a note or workspace document ([link]'s kind NOTE or WORKSPACE) from a Notes screen. */
  fun openFrom(parent: ViewController<*>, link: SusLink, mtime: Long = 0) {
    load(link, mtime) { note ->
      if (!parent.isDestroyed) parent.navigateTo(SusNoteController(parent.context(), parent.tdlib(), note))
    }
  }

  /**
   * Fetches a note (any path the link has: the gateway maps the bot's workspace paths to workspace documents) or a
   * workspace document; a file the workspace no longer has is the "File not found" page, other failures a toast.
   */
  private fun load(link: SusLink, mtime: Long = 0, then: (Note) -> Unit) {
    val path = link.id ?: return
    val workspace = link.kind == SusLink.Kind.WORKSPACE
    val route = if (workspace) "/api/v1/notes/workspace?path=" else "/api/v1/notes/note?path="
    val key = route + SusApi.q(path)
    // feature: cache.offline
    // The copy this phone saved opens at once (also offline); the server's goes in its place
    // for the next time.
    me.jagajaga.suslik.cache.SusCache.init(UI.getContext())
    val saved = me.jagajaga.suslik.cache.SusCache.read(key)?.let { e ->
      runCatching { Note.parse(JSONObject(e.text)) }.getOrNull()
    }
    if (saved != null) {
      val n = if (saved.mtime == 0L && mtime > 0) saved.copy(mtime = mtime) else saved
      remember(n)
      me.jagajaga.suslik.cache.SusSync.content("note", true)
      show(n, then)
    }
    SusApi.callCoded("GET", key, null) { json, err ->
      UI.post {
        val note = json?.let { runCatching { Note.parse(JSONObject(it)) }.getOrNull() }
        if (note != null && json != null) me.jagajaga.suslik.cache.SusCache.write(key, json)
        if (saved != null) return@post // on screen from the copy
        if (note == null) {
          if (err != null && err.status == 0) { // never reached the server
            val f = me.jagajaga.suslik.cache.SusNet.failure(0, err.message.ifEmpty { "network error" })
            UI.showToast(me.jagajaga.suslik.cache.SusGet.Problem(f, 0, "").text, Toast.LENGTH_LONG)
            return@post
          }
          when (val f = err?.let { NoteFailure.of(path, workspace, it) }) {
            is NoteFailure.Gone -> show(Note.gone(f.path), then)
            is NoteFailure.Message -> UI.showToast(f.text, Toast.LENGTH_LONG)
            null -> UI.showToast(me.jagajaga.suslik.core.PlainReason.FAILED, Toast.LENGTH_LONG)
          }
          return@post
        }
        val n = if (note.mtime == 0L && mtime > 0) note.copy(mtime = mtime) else note
        remember(n)
        me.jagajaga.suslik.cache.SusSync.content("note", false)
        show(n, then)
      }
    }
  }

  private fun show(note: Note, then: (Note) -> Unit) {
    android.util.Log.i("Suslik", "note page: ${note.source} ${note.kind} ${note.path}")
    then(note)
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
    // Recent reopens vault notes by path; a workspace document's path is not one.
    if (SusDemo.isActive || n.isWorkspace) return
    val row = NoteRow(n.path, n.title, n.mtime, null)
    val list = listOf(row) + recent().filter { it.path != n.path }
    prefs().edit().putString(RECENT, JSONArray().apply { list.take(RECENT_MAX).forEach { put(it.toJson()) } }.toString()).apply()
  }

  /** Signed out: forget what was opened. */
  @JvmStatic
  fun clear() = prefs().edit().clear().apply()
}
