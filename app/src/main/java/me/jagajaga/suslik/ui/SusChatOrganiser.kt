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

  /** An approve call on its way (a second press, here or on the pill, starts nothing). */
  private var approving = false

  /**
   * A call that moves chats on screen at once (core/ArchiveHold): Archive's chats leave the list for the Archive, or
   * Undo's come back, before the server answers; they stay so until its job ends, and the chats it did not archive
   * come back with why (the engine's notifier). Answered like [call].
   */
  private fun move(c: ViewController<*>, f: SusFunctions.OrganiserArchive, then: (SusOrganiser.View?) -> Unit) {
    c.tdlib().client().send(f) { r ->
      val json = (r as? TdApi.Text)?.text
      UI.post {
        if (r is TdApi.Error) UI.showToast(me.jagajaga.suslik.core.PlainReason.of(r, null), Toast.LENGTH_SHORT)
        then(json?.let { SusOrganiser.parse(it) })
      }
    }
  }

  /**
   * He pressed Archive (the review) or Try again (the pill after a failure): the chats leave the chat list for the
   * Archive and the chat list shows "Archiving n chats…" at once, and the call goes in the background; the server
   * answers at once (202) and archives them one by one. When the call fails, the chats and the view from before are
   * put back (unless the server has said something newer) with a toast. [carryOn]: Try again. [folders]: the preview's
   * folder part, on or off (null: it had none); with no chat to archive, only that goes.
   */
  @JvmStatic
  @JvmOverloads
  fun approve(c: ViewController<*>, exclude: List<Long>, n: Int, carryOn: Boolean = false, folders: Boolean? = null) {
    if (approving) return
    approving = true
    val before = view()
    val ids = SusOrganiser.archivingIds(before.offer(), exclude)
    val shown = SusOrganiser.approving(before, n)
    SusEngine.setOrganiser(shown)
    android.util.Log.i("Suslik", "organiser: approve $n, exclude ${exclude.size}, folders $folders")
    val body = SusOrganiser.approveBody(exclude, folders)
    val done: (SusOrganiser.View?) -> Unit = { v ->
      approving = false
      if (v == null && view() === shown) SusEngine.setOrganiser(before)
    }
    if (n == 0) { // only the folders: no chat moves on screen
      call(c, "POST", SusOrganiser.APPROVE, body, done)
      return
    }
    move(c, SusFunctions.OrganiserArchive(ids.toLongArray(), false, carryOn, SusOrganiser.APPROVE, body), done)
  }

  /** The pill's Try again after the archiving stopped: the server carries on with the chats still to archive. */
  @JvmStatic
  fun retry(c: ViewController<*>) {
    val a = view().archiving ?: return
    android.util.Log.i("Suslik", "organiser: try again (${a.archived} of ${a.count})")
    approve(c, emptyList(), a.count, true)
  }

  @JvmStatic
  fun openReview(c: ViewController<*>) {
    if (view().offer() == null) {
      UI.showToast("Nothing to tidy right now", Toast.LENGTH_SHORT)
      return
    }
    c.navigateTo(SusOrganiserController(c.context(), c.tdlib()))
  }

  // ------------------------------------------------------------------ Tidy chats now (feature chats.tidy_now)

  /** A Tidy call on its way (a second tap on the menu starts nothing). */
  private var tidying = false

  /**
   * The chat list's ⋮ "Tidy chats now": the server previews at his level (Telegram X's progress popup while it looks;
   * back stops waiting), then the review titled "Archive N chats?", or "Nothing to tidy; your list is already lean".
   */
  // feature: chats.tidy_now
  @JvmStatic
  fun tidyNow(c: ViewController<*>) {
    if (tidying) return
    tidying = true
    var stopped = false
    val activity = c.context()
    activity.showProgress("Looking for chats to tidy…") { stopped = true }
    android.util.Log.i("Suslik", "organiser: tidy now")
    call(c, "POST", SusOrganiser.TIDY, "{}") { v ->
      tidying = false
      activity.hideProgress(false)
      if (stopped || c.isDestroyed || v == null) return@call
      val p = v.offer()
      android.util.Log.i("Suslik", "organiser: tidy found ${p?.items?.size ?: 0}")
      if (p == null) c.openOkAlert(null, SusOrganiser.NOTHING_TO_TIDY)
      else c.navigateTo(SusOrganiserController(c.context(), c.tdlib()))
    }
  }

  /** When he last pressed Archive (millis; 0: not since the app started) and how many chats it archives. */
  private var undoAt = 0L
  private var undoCount = 0
  /** Whether it tidied his folders too. */
  private var undoFolders = false

  /** The Undo line to show on the chat list now ("Archived 5 chats · Undo" for [SusOrganiser.UNDO_MS]), or null. */
  fun undoLabels(): List<String>? =
    if (SusOrganiser.undoShows(undoAt, System.currentTimeMillis())) SusOrganiser.undoLabels(undoCount, undoFolders) else null

  /** Archive pressed on the review: the chat list shows "Archived 5 chats · Undo" for 10 s (it hides by itself). */
  @JvmStatic
  @JvmOverloads
  fun showUndo(n: Int, folders: Boolean = false) {
    undoFolders = folders
    undoAt = System.currentTimeMillis()
    undoCount = n
    SusFolderSuggestionsBanner.refreshLive()
    UI.post({ SusFolderSuggestionsBanner.refreshLive() }, SusOrganiser.UNDO_MS + 50)
  }

  /** ✕ on the Undo line. */
  fun hideUndo() {
    undoAt = 0L
    SusFolderSuggestionsBanner.refreshLive()
  }

  /**
   * The Undo after Archive: the server puts back the run of his last approval (and stops it if it is still archiving);
   * the line goes and the chats are back in the list at once.
   */
  @JvmStatic
  fun undoJob(c: ViewController<*>) {
    val n = undoCount
    val folders = undoFolders
    hideUndo()
    android.util.Log.i("Suslik", "organiser: undo last approval ($n)")
    move(c, SusFunctions.OrganiserArchive(LongArray(0), true, false, SusOrganiser.UNDO, SusOrganiser.undoJobBody())) { v ->
      if (v != null) UI.showToast(SusOrganiser.backText(n, folders), Toast.LENGTH_SHORT)
    }
  }

  // ------------------------------------------------------------------ the level (feature chats.auto_archive_level)

  /** Settings ▸ Chats ▸ Auto-archive: PUT level; [then] gets the server's view (null when it failed: a toast said why). */
  // feature: chats.auto_archive_level
  fun setLevel(c: ViewController<*>, level: String, then: (SusOrganiser.View?) -> Unit) {
    android.util.Log.i("Suslik", "organiser: level $level")
    call(c, "PUT", SusOrganiser.LEVEL, SusOrganiser.levelBody(level), then)
  }

  /** The note's Undo: the whole run comes back from the archive. */
  @JvmStatic
  fun undoRun(c: ViewController<*>, note: SusOrganiser.Note) {
    android.util.Log.i("Suslik", "organiser: undo run ${note.run}")
    call(c, "POST", SusOrganiser.UNDO, SusOrganiser.undoRunBody(note.run)) { v ->
      if (v != null) UI.showToast(SusOrganiser.backText(note), Toast.LENGTH_SHORT)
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
