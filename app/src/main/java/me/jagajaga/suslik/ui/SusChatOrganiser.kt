/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.widget.Toast
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.core.SusOrganiser
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI

/**
 * The chat organiser in the app (core/SusOrganiser, the server's view in SusEngine): the chat list's pill offers the
 * preview ([SusOrganiserController] reviews it) and, after a run, says what it archived with Undo; the chat's ⋮ menu
 * turns Keep visible on and off; the Archive's rows show why a chat is there (TGChat). Every call answers with the
 * whole view, which replaces the engine's at once (the live event follows).
 */
// feature: chats.organiser
object SusChatOrganiser {
  private var installed = false
  private val listeners = LinkedHashSet<() -> Unit>()

  /** Once, from the chat list: the pill looks again whenever the view changes. */
  @JvmStatic
  fun install() {
    if (installed) return
    installed = true
    SusEngine.addOrganiserListener { UI.post { changed() } }
  }

  fun addListener(l: () -> Unit) { listeners.add(l) }

  fun removeListener(l: () -> Unit) { listeners.remove(l) }

  private fun changed() {
    listeners.toList().forEach { it() }
    SusFolderSuggestionsBanner.refreshLive()
  }

  fun view(): SusOrganiser.View = SusEngine.organiser()

  /** A call whose answer is the view: applied, then [then] with it (null and a toast when it failed), on the UI thread. */
  fun call(c: ViewController<*>, method: String, path: String, body: String?, then: (SusOrganiser.View?) -> Unit) {
    c.tdlib().client().send(SusFunctions.Api(method, path, body)) { r ->
      val json = (r as? TdApi.Text)?.text
      if (json != null) SusEngine.applyOrganiser(json)
      UI.post {
        if (r is TdApi.Error) UI.showToast(me.jagajaga.suslik.core.PlainReason.of(r, null), Toast.LENGTH_SHORT)
        then(json?.let { SusOrganiser.parse(it) })
      }
    }
  }

  @JvmStatic
  fun openReview(c: ViewController<*>) {
    if (view().offer() == null) {
      UI.showToast("Nothing to archive right now", Toast.LENGTH_SHORT)
      return
    }
    c.navigateTo(SusOrganiserController(c.context(), c.tdlib()))
  }

  /** The note's Undo: the whole run comes back from the archive. */
  @JvmStatic
  fun undoRun(c: ViewController<*>, note: SusOrganiser.Note) {
    android.util.Log.i("Suslik", "organiser: undo run ${note.run}")
    call(c, "POST", SusOrganiser.UNDO, SusOrganiser.undoRunBody(note.run)) { v ->
      if (v != null) UI.showToast(if (note.count == 1) "1 chat is back" else "${note.count} chats are back", Toast.LENGTH_SHORT)
    }
  }

  /** The chat menu's item: "Keep visible" while off, "Stop keeping visible" while on; null when the server has no organiser. */
  @JvmStatic
  fun keepLabel(chatId: Long): String? {
    val v = view()
    if (!v.enabled) return null
    return if (v.keeps(chatId)) "Stop keeping visible" else "Keep visible"
  }

  @JvmStatic
  fun toggleKeep(c: ViewController<*>, chatId: Long) {
    val on = !view().keeps(chatId)
    android.util.Log.i("Suslik", "organiser: keep visible $chatId $on")
    call(c, if (on) "PUT" else "DELETE", SusOrganiser.keepPath(chatId), null) { v ->
      if (v != null) UI.showToast(if (on) "Suslik won't archive this chat" else "Suslik may archive this chat when you stop needing it", Toast.LENGTH_SHORT)
    }
  }
}
