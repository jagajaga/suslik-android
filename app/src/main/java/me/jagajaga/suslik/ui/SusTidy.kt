/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.widget.Toast
import me.jagajaga.suslik.cache.SusCache
import me.jagajaga.suslik.cache.SusGet
import me.jagajaga.suslik.cache.SusNet
import me.jagajaga.suslik.cache.SusSync
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.core.Tidy
import me.jagajaga.suslik.settings.tr
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.chat.TopBarView
import org.thunderdog.challegram.core.Lang
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MessagesController
import java.util.WeakHashMap

/**
 * Tidy up (core/Tidy; owner: "a button on chat view in folder … unite very similar chats"): the server's groups of
 * chats about one matter, per folder. Kept on the phone (SusCache, GET /api/v1/tidy) and refreshed in the background
 * and by the live "tidy" event, so the folder's entry ([SusFolderSuggestionsBanner]) and the Tidy screen
 * ([SusTidyController]) draw at once, also offline. Combine, "Not these" and Undo need the server: offline they say
 * so and nothing waits. The chat on screen shows Tidy up's words in the folder review's bar ([SusFolderReview.fillBar]):
 * a combine's notice with Undo, and a new chat's "Continue there?" (Chat.continueHint).
 */
// feature: chats.folders.tidy
object SusTidy {
  private var view: Tidy.View? = null
  private var installed = false
  private var refreshedAt = 0L
  private val listeners = LinkedHashSet<() -> Unit>()

  private fun ru() = java.util.Locale.getDefault().language == "ru"

  /** Once, from the chat list: the live event and the chats' hints reach the app from here on. */
  @JvmStatic
  fun install(context: Context) {
    SusCache.init(context)
    if (installed) return
    installed = true
    SusEngine.addTidyListener { json -> UI.post { accept(json, true) } }
    SusEngine.addHintListener { chatId -> UI.post { hintChanged(chatId) } }
  }

  /** The view as last known: this run's, else what the phone saved, else nothing. */
  fun view(): Tidy.View {
    view?.let { return it }
    val saved = SusCache.read(Tidy.PATH)?.text?.let { Tidy.parse(it) }
    if (saved != null) view = saved
    return saved ?: Tidy.EMPTY
  }

  /** The groups the folder shows (those whose folderIds hold it); none for "All chats". */
  @JvmStatic
  fun groupsFor(folderId: Int): List<Tidy.Group> = view().forFolder(folderId)

  fun addListener(l: () -> Unit) { listeners.add(l) }

  fun removeListener(l: () -> Unit) { listeners.remove(l) }

  private fun changed() {
    listeners.toList().forEach { it() }
    SusFolderSuggestionsBanner.refreshLive()
  }

  private fun accept(json: String, save: Boolean) {
    val v = Tidy.parse(json) ?: return
    view = v
    if (save) SusCache.write(Tidy.PATH, json)
    android.util.Log.i("Suslik", "tidy: ${v.groups.size} groups, ${v.recent.size} recent")
    changed()
  }

  /** What the screen shows at once after a tap (the server's view follows as its event). */
  private fun local(v: Tidy.View) {
    view = v
    changed()
  }

  /** The server's view in the background (If-None-Match; at most every 30 s unless [force]). */
  @JvmStatic
  fun refresh(owner: ViewController<*>, sync: SusSync?, force: Boolean) {
    val now = System.currentTimeMillis()
    if (!force && now - refreshedAt < 30_000) return
    refreshedAt = now
    SusGet.get(owner, sync, Tidy.PATH, { text, _ -> accept(text, false) }) { p ->
      android.util.Log.i("Suslik", "tidy: not loaded (${p.failure} ${p.code} ${p.serverMessage})")
    }
  }

  // ------------------------------------------------------------------ opening

  @JvmStatic
  fun open(from: ViewController<*>, folderId: Int) {
    from.navigateTo(SusTidyController(from.context(), from.tdlib(), folderId))
  }

  /** suslik://tidy/<folderId>: the Tidy screen over the chat list. */
  @JvmStatic
  fun openLink(activity: MainActivity, folderId: Int) {
    val top = activity.navigation()?.currentStackItem ?: return
    install(activity)
    open(top, folderId)
  }

  // ------------------------------------------------------------------ the server's calls

  /** A failure that never reached the server: the action's offline words; else the server's message, plainly. */
  private fun failure(e: TdApi.Error, action: Tidy.Action): String {
    val r = Tidy.refusal(e.code, e.message)
    return if (e.code == 0 || !SusNet.online()) Tidy.offline(action, ru()) else r.error.ifEmpty { e.message }
  }

  private fun post(c: ViewController<*>, path: String, body: String, key: String?, done: (TdApi.Object) -> Unit) {
    val f = SusFunctions.Api("POST", path, body, true)
    f.idempotencyKey = key
    c.tdlib().client().send(f) { r -> UI.post { done(r) } }
  }

  /**
   * Combine: the checked chats, after "Before combining" when some ask first; a 409 that asks for more is asked the
   * same way, then sent again. On success the group leaves the screen, the new chat opens with its notice and Undo.
   */
  fun combine(c: ViewController<*>, folderId: Int, g: Tidy.Group, checked: Set<Long>, sent: () -> Unit) {
    val chosen = Tidy.chosen(g, checked)
    if (chosen.size < 2) {
      UI.showToast(tr("Check two or more chats to combine", "Отметьте два чата или больше"), Toast.LENGTH_SHORT)
      return
    }
    if (!SusNet.online()) {
      UI.showToast(Tidy.offline(Tidy.Action.COMBINE, ru()), Toast.LENGTH_LONG)
      return
    }
    val asks = Tidy.toConfirm(g, checked)
    if (asks.isEmpty()) send(c, folderId, g, chosen, emptyList(), sent)
    else confirm(c, asks.map { "${it.title}: ${it.note}" }) { send(c, folderId, g, chosen, Tidy.tokens(asks), sent) }
  }

  /** "Before combining": what will happen to the chats that ask first; Combine or Cancel. */
  fun confirm(c: ViewController<*>, lines: List<String>, then: () -> Unit) {
    val info = tr("Before combining", "Перед объединением") + "\n\n" + lines.joinToString("\n") { "• $it" }
    c.showOptions(info, intArrayOf(R.id.btn_suslikTidyConfirm, R.id.btn_cancel), arrayOf(tr("Combine", "Объединить"), Lang.getString(R.string.Cancel)),
      intArrayOf(ViewController.OptionColor.BLUE, ViewController.OptionColor.NORMAL), intArrayOf(R.drawable.baseline_forum_24, R.drawable.baseline_cancel_24)) { _, id ->
      if (id == R.id.btn_suslikTidyConfirm) then()
      true
    }
  }

  private fun send(c: ViewController<*>, folderId: Int, g: Tidy.Group, chosen: List<Long>, confirm: List<String>, sent: () -> Unit) {
    val key = java.util.UUID.randomUUID().toString()
    android.util.Log.i("Suslik", "tidy: combine group ${g.id} (${chosen.size} chats, ${confirm.size} confirmed)")
    UI.showToast(tr("Combining…", "Объединяю…"), Toast.LENGTH_SHORT)
    post(c, Tidy.combinePath(g.id), Tidy.combineBody(chosen, folderId, confirm, ru(), key), key) { r ->
      if (r is TdApi.Error) {
        val refusal = Tidy.refusal(r.code, r.message)
        android.util.Log.i("Suslik", "tidy: combine refused ${r.code} ${refusal.error}")
        if (refusal.asksToConfirm() && r.code != 0) {
          if (!c.isDestroyed) confirm(c, refusal.confirm.map { it.text }) { send(c, folderId, g, chosen, (confirm + Tidy.askTokens(refusal.confirm)).distinct(), sent) }
        } else {
          UI.showToast(failure(r, Tidy.Action.COMBINE), Toast.LENGTH_LONG)
        }
        return@post
      }
      val done = (r as? TdApi.Text)?.let { Tidy.combined(it.text) } ?: return@post
      android.util.Log.i("Suslik", "tidy: combined into ${done.chatId}")
      val v = view()
      local(Tidy.View(v.groups.filter { it.id != g.id }, listOf(done.combine) + v.recent.filter { it.id != done.combine.id }, v.computedAt, v.computing))
      notices[done.chatId] = done.combine
      sent()
      awaitChat(c, done.chatId, 0) { if (!c.isDestroyed) c.tdlib().ui().openChat(c, done.chatId, null) }
    }
  }

  /** The new chat comes with the live stream: ask a few times rather than open a chat the engine lacks. */
  private fun awaitChat(c: ViewController<*>, chatId: Long, attempt: Int, then: () -> Unit) {
    c.tdlib().client().send(TdApi.GetChat(chatId)) { r ->
      if (r is TdApi.Chat || attempt >= 15) UI.post(then)
      else UI.post({ awaitChat(c, chatId, attempt + 1, then) }, 200)
    }
  }

  /** "Not these": the group leaves at once; remembered by the server (refused: it comes back, and says why). */
  fun dismiss(c: ViewController<*>, g: Tidy.Group) {
    if (!SusNet.online()) {
      UI.showToast(Tidy.offline(Tidy.Action.DISMISS, ru()), Toast.LENGTH_LONG)
      return
    }
    val before = view()
    local(before.without(g.id))
    android.util.Log.i("Suslik", "tidy: not these ${g.id}")
    post(c, Tidy.dismissPath(g.id), "{}", null) { r ->
      when (r) {
        is TdApi.Text -> accept(r.text, true)
        is TdApi.Error -> {
          if (view().group(g.id) == null) local(before) // still gone here: it comes back
          UI.showToast(failure(r, Tidy.Action.DISMISS), Toast.LENGTH_LONG)
        }
        else -> Unit
      }
    }
  }

  /** Undo, as the server words it: remove the new chat, keep it too, or Cancel. [after] once it is undone. */
  fun askUndo(c: ViewController<*>, combine: Tidy.Combine, after: () -> Unit) {
    val u = combine.undo
    val info = listOf(u.question, u.text).filter { it.isNotEmpty() }.joinToString("\n\n")
    c.showOptions(info, intArrayOf(R.id.btn_suslikTidyUndoRemove, R.id.btn_suslikTidyUndoKeep, R.id.btn_cancel),
      arrayOf(u.removeLabel.ifEmpty { tr("Remove the new chat", "Удалить новый чат") }, u.keepLabel.ifEmpty { tr("Keep it too", "Оставить и его") }, Lang.getString(R.string.Cancel)),
      intArrayOf(ViewController.OptionColor.RED, ViewController.OptionColor.NORMAL, ViewController.OptionColor.NORMAL),
      intArrayOf(R.drawable.baseline_delete_24, R.drawable.baseline_undo_24, R.drawable.baseline_cancel_24)) { _, id ->
      if (id == R.id.btn_suslikTidyUndoRemove || id == R.id.btn_suslikTidyUndoKeep) undo(c, combine, id == R.id.btn_suslikTidyUndoKeep, after)
      true
    }
  }

  private fun undo(c: ViewController<*>, combine: Tidy.Combine, keepNew: Boolean, after: () -> Unit) {
    if (!SusNet.online()) {
      UI.showToast(Tidy.offline(Tidy.Action.UNDO, ru()), Toast.LENGTH_LONG)
      return
    }
    android.util.Log.i("Suslik", "tidy: undo ${combine.id} keepNew=$keepNew")
    post(c, Tidy.undoPath(combine.id), Tidy.undoBody(keepNew), java.util.UUID.randomUUID().toString()) { r ->
      when (r) {
        is TdApi.Text -> {
          notices.remove(combine.chatId)
          accept(r.text, true)
          UI.showToast(tr("Undone: the chats are back", "Отменено: чаты вернулись"), Toast.LENGTH_SHORT)
          after()
        }
        is TdApi.Error -> UI.showToast(failure(r, Tidy.Action.UNDO), Toast.LENGTH_LONG)
        else -> Unit
      }
    }
  }

  // ------------------------------------------------------------------ the chat on screen

  /** A combine's notice, for the new chat it opened ("Combined 3 chats into …" with Undo), until undone or closed. */
  private val notices = HashMap<Long, Tidy.Combine>()

  /** The chat screens showing Tidy up's bar, and the chat each shows. */
  private val shown = WeakHashMap<MessagesController, Long>()

  /** The chat opened: its combine notice, else its "Continue there?", in the bar under the header (a review keeps it). */
  @JvmStatic
  fun attach(c: MessagesController, chatId: Long) {
    show(c, chatId)
    // The chat's opening may reset its top bars after this: once more when it is on screen.
    c.addOneShotFocusListener { UI.post({ if (!c.isDestroyed && c.chatId == chatId) show(c, chatId) }, 150) }
  }

  @JvmStatic
  fun detach(c: MessagesController) {
    shown.remove(c)
  }

  private fun hintChanged(chatId: Long) {
    for ((c, id) in shown.entries.toList()) if (id == chatId && !c.isDestroyed) show(c, chatId)
    // A chat on screen that had no bar yet.
    if (shown.values.none { it == chatId }) {
      val top = (UI.getContext() as? org.thunderdog.challegram.BaseActivity)?.navigation()?.currentStackItem as? MessagesController ?: return
      if (top.chatId == chatId) show(top, chatId)
    }
  }

  private fun show(c: MessagesController, chatId: Long) {
    if (c.suslikReview != null) return // a folder review owns the bar
    val notice = notices[chatId]
    val hint = if (chatId in answered) null else SusEngine.chatContinueHint(chatId)
    when {
      notice != null -> {
        shown[c] = chatId
        SusFolderReview.fillBar(c, notice.text, 2,
          TopBarView.Item(R.id.btn_suslikTidyUndo, tr("Undo", "Отменить")) { askUndo(c, notice) { if (!c.isDestroyed) c.navigateBack() } }.setNoDismiss(),
          TopBarView.Item(R.id.btn_suslikTidyNoticeOk, tr("OK", "ОК")) { notices.remove(chatId); show(c, chatId) }.setNoDismiss())
        c.suslikShowReviewBar(true)
        android.util.Log.i("Suslik", "tidy bar: notice ${notice.id} in chat $chatId")
      }
      hint != null -> {
        shown[c] = chatId
        // feature: chats.tidy.hint
        SusFolderReview.fillBar(c, hint.text, 2,
          TopBarView.Item(R.id.btn_suslikTidyContinue, hint.continueLabel.ifEmpty { tr("Continue there", "Продолжить там") }) { answerHint(c, chatId, true) }.setNoDismiss(),
          TopBarView.Item(R.id.btn_suslikTidyNotNow, hint.dismissLabel.ifEmpty { tr("Not now", "Не сейчас") }) { answerHint(c, chatId, false) }.setNoDismiss())
        c.suslikShowReviewBar(true)
        android.util.Log.i("Suslik", "tidy bar: hint in chat $chatId -> ${hint.chatId}")
      }
      shown.remove(c) != null -> c.suslikShowReviewBar(false)
    }
  }

  /** Hints answered here: the bar goes at once (the chat's update from the server follows). */
  private val answered = HashSet<Long>()

  /** "Continue there" sends what he wrote to the earlier chat (the server does) and opens it; "Not now" hides the bar. */
  // feature: chats.tidy.hint
  private fun answerHint(c: MessagesController, chatId: Long, cont: Boolean) {
    if (!SusNet.online()) {
      UI.showToast(Tidy.offline(Tidy.Action.CONTINUE, ru()), Toast.LENGTH_LONG)
      return
    }
    post(c, Tidy.hintPath(chatId, cont), "{}", null) { r ->
      when (r) {
        is TdApi.Text -> {
          android.util.Log.i("Suslik", "tidy: hint ${if (cont) "continued" else "dismissed"} in chat $chatId")
          answered.add(chatId)
          if (!c.isDestroyed && c.chatId == chatId) show(c, chatId)
          if (!cont) return@post
          val target = Tidy.continuedChat(r.text)
          if (target > 0 && !c.isDestroyed) awaitChat(c, target, 0) {
            if (c.isDestroyed) return@awaitChat
            c.tdlib().ui().openChat(c, target, null)
            // In the new chat's place: Back goes where it was started from.
            UI.post({ if (!c.isDestroyed) c.context().navigation().stack.destroy(c) }, 600)
          }
        }
        is TdApi.Error -> UI.showToast(failure(r, Tidy.Action.CONTINUE), Toast.LENGTH_LONG)
        else -> Unit
      }
    }
  }
}
