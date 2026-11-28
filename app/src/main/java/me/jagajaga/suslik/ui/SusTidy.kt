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
 *
 * Combine and Combine all run in the background (owner: "when i click combine it should do that in background so i can
 * continue"): the server answers at once with a job per group, the group's card shows the job's words as they change
 * (the live "tidy" event; asked every few seconds while the live connection is down) and the screen can be left; the
 * chat list's entry shows view.activity meanwhile. An older server ignores `background` and answers when it is done:
 * shown the same way, as done. Without Combine all on the server (404) the groups go one after another.
 */
// feature: chats.folders.tidy
// feature: chats.folders.tidy.background
object SusTidy {
  private var view: Tidy.View? = null
  private var installed = false
  private var refreshedAt = 0L
  private val listeners = LinkedHashSet<() -> Unit>()

  /**
   * What the phone knows sooner than the server's view (groupId → the group with the job it shows): a tap the server
   * has not answered yet ("Combining…"), or an older server's finished combine (kept in place for [DONE_KEPT_MS]).
   */
  private val mine = LinkedHashMap<Long, Tidy.Group>()
  private val mineAt = HashMap<Long, Long>()
  private const val DONE_KEPT_MS = 10 * 60_000L


  /** Once, from the chat list: the live event and the chats' hints reach the app from here on. */
  @JvmStatic
  fun install(context: Context) {
    SusCache.init(context)
    if (installed) return
    installed = true
    SusEngine.addTidyListener { json -> UI.post { accept(json, true) } }
    SusEngine.addHintListener { chatId -> UI.post { hintChanged(chatId) } }
  }

  /** The server's view as last known: this run's, else what the phone saved, else nothing. */
  private fun serverView(): Tidy.View {
    view?.let { return it }
    val saved = SusCache.read(Tidy.PATH)?.text?.let { Tidy.parse(it) }
    if (saved != null) view = saved
    return saved ?: Tidy.EMPTY
  }

  /** The view as the screen shows it: the server's, with what the phone knows sooner ([mine]). */
  fun view(): Tidy.View {
    val now = System.currentTimeMillis()
    mineAt.entries.removeAll { (id, at) -> (now - at > DONE_KEPT_MS).also { if (it) mine.remove(id) } }
    return Tidy.overlay(serverView(), mine)
  }

  /** The groups the folder shows (those whose folderIds hold it); none for "All chats". */
  @JvmStatic
  fun groupsFor(folderId: Int): List<Tidy.Group> = view().forFolder(folderId)

  /** The groups the folder's entry offers: those without a job under way or done. */
  @JvmStatic
  fun openGroupsFor(folderId: Int): List<Tidy.Group> = groupsFor(folderId).filter { it.open() }

  fun addListener(l: () -> Unit) { listeners.add(l) }

  fun removeListener(l: () -> Unit) { listeners.remove(l) }

  private fun changed() {
    noteActivity()
    listeners.toList().forEach { it() }
    SusFolderSuggestionsBanner.refreshLive()
    schedulePoll()
  }

  private fun accept(json: String, save: Boolean) {
    val v = Tidy.parse(json) ?: return
    view = v
    if (save) SusCache.write(Tidy.PATH, json)
    // A job of the server's own replaces the phone's stand-in for that group.
    for (g in v.groups) if (g.job != null && !g.job.failed()) { mine.remove(g.id); mineAt.remove(g.id) }
    android.util.Log.i("Suslik", "tidy: ${v.groups.size} groups, ${v.recent.size} recent, ${v.jobs.size} jobs" +
      (v.activity?.let { ", activity \"${it.text}\"" } ?: ""))
    changed()
  }

  /** An answer's "view" (combine, combine all, retry), saved as the phone's copy. */
  private fun acceptViewOf(answer: String) {
    val v = runCatching { org.json.JSONObject(answer).optJSONObject("view") }.getOrNull() ?: return
    accept(v.toString(), true)
  }

  /** What the screen shows at once after a tap (the server's view follows as its event). */
  private fun local(v: Tidy.View) {
    view = v
    changed()
  }

  private fun showMine(g: Tidy.Group, job: Tidy.Job) {
    mine[g.id] = g.withJob(job)
    if (job.done()) mineAt[g.id] = System.currentTimeMillis() else mineAt.remove(g.id)
  }

  private fun forget(groupId: Long) {
    mine.remove(groupId)
    mineAt.remove(groupId)
  }

  /** The server's view in the background (If-None-Match; at most every 30 s unless [force]). */
  @JvmStatic
  fun refresh(owner: ViewController<*>, sync: SusSync?, force: Boolean) {
    host(owner)
    val now = System.currentTimeMillis()
    if (!force && now - refreshedAt < 30_000) return
    refreshedAt = now
    SusGet.get(owner, sync, Tidy.PATH, { text, _ -> accept(text, false) }) { p ->
      android.util.Log.i("Suslik", "tidy: not loaded (${p.failure} ${p.code} ${p.serverMessage})")
    }
  }

  // ------------------------------------------------------------------ following the jobs

  /** A screen to ask the server from (the Tidy screen, else the chat list that hosts the entry). */
  private var host: java.lang.ref.WeakReference<ViewController<*>>? = null

  @JvmStatic
  fun host(owner: ViewController<*>) {
    val was = host?.get()
    if (was == null || was.isDestroyed || owner is SusTidyController || was !is SusTidyController) host = java.lang.ref.WeakReference(owner)
  }

  private fun liveHost(): ViewController<*>? = host?.get()?.takeIf { !it.isDestroyed }

  private val pollTick = Runnable { poll() }
  private var pollAt = 0L

  /** While a job is queued or running: ask again in 3 s with the live connection down, 15 s while it is up. */
  private fun schedulePoll() {
    val delay = Tidy.pollDelayMs(view(), SusEngine.liveConnected())
    UI.removePendingRunnable(pollTick)
    if (delay <= 0) {
      pollAt = 0
      return
    }
    pollAt = System.currentTimeMillis() + delay
    UI.post(pollTick, delay)
  }

  private fun poll() {
    val h = liveHost() ?: return
    android.util.Log.i("Suslik", "tidy: asking for the jobs (live ${if (SusEngine.liveConnected()) "up" else "down"})")
    SusGet.get(h, null, Tidy.PATH, false, { text, _ -> accept(text, false) }) { }
    schedulePoll()
  }

  // ------------------------------------------------------------------ the indicator while the screen is closed

  private var activityKey: String? = null
  private var activitySince = 0L
  private val activityEnd = Runnable { SusFolderSuggestionsBanner.refreshLive() }

  private fun noteActivity() {
    val a = view().activity
    val key = a?.let { "${it.active}|${it.failed}|${it.done}|${it.text}" }
    if (key == activityKey) return
    activityKey = key
    activitySince = System.currentTimeMillis()
    UI.removePendingRunnable(activityEnd)
    if (a != null && a.doneOnly()) UI.post(activityEnd, Tidy.DONE_SHOWN_MS + 200)
  }

  /** view.activity while the indicator shows it (only finished ones: for a few seconds), else null. */
  @JvmStatic
  fun activity(): Tidy.Activity? {
    val a = view().activity ?: return null
    return if (Tidy.activityShows(a, activitySince, System.currentTimeMillis())) a else null
  }

  /** The folder the indicator opens: the tab on screen when one of its groups has a job, else the first job's folder. */
  @JvmStatic
  fun activityFolder(current: Int): Int {
    val v = view()
    if (current > 0 && v.forFolder(current).any { it.job != null }) return current
    val g = v.groups.firstOrNull { it.job != null } ?: v.jobs.firstOrNull()?.let { v.group(it.groupId) }
    return g?.folderIds?.firstOrNull() ?: current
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
    return if (e.code == 0 || !SusNet.online()) Tidy.offline(action) else r.error.ifEmpty { e.message }
  }

  private fun post(c: ViewController<*>, path: String, body: String, key: String?, done: (TdApi.Object) -> Unit) {
    val f = SusFunctions.Api("POST", path, body, true)
    f.idempotencyKey = key
    c.tdlib().client().send(f) { r -> UI.post { done(r) } }
  }

  /**
   * Combine: the checked chats, after "Before combining" when some ask first; a 409 that asks for more is asked the
   * same way, then sent again. Answers at once: the group's card follows the job; nothing opens by itself.
   */
  fun combine(c: ViewController<*>, folderId: Int, g: Tidy.Group, checked: Set<Long>, sent: () -> Unit) {
    val chosen = Tidy.chosen(g, checked)
    if (chosen.size < 2) {
      UI.showToast("Check two or more chats to combine", Toast.LENGTH_SHORT)
      return
    }
    if (!SusNet.online()) {
      UI.showToast(Tidy.offline(Tidy.Action.COMBINE), Toast.LENGTH_LONG)
      return
    }
    val asks = Tidy.toConfirm(g, checked)
    if (asks.isEmpty()) start(c, folderId, g, chosen, emptyList(), sent)
    else confirm(c, null, asks.map { "${it.title}: ${it.note}" }, "Combine") { start(c, folderId, g, chosen, Tidy.tokens(asks), sent) }
  }

  /** "Before combining": what will happen to the chats that ask first ([text] over the list); [button] or Cancel. */
  fun confirm(c: ViewController<*>, text: String?, lines: List<String>, button: String, then: () -> Unit) {
    val info = listOfNotNull("Before combining", text?.takeIf { it.isNotEmpty() }, lines.joinToString("\n") { "• $it" })
      .joinToString("\n\n")
    c.showOptions(info, intArrayOf(R.id.btn_suslikTidyConfirm, R.id.btn_cancel), arrayOf(button, Lang.getString(R.string.Cancel)),
      intArrayOf(ViewController.OptionColor.BLUE, ViewController.OptionColor.NORMAL), intArrayOf(R.drawable.baseline_forum_24, R.drawable.baseline_cancel_24)) { _, id ->
      if (id == R.id.btn_suslikTidyConfirm) then()
      true
    }
    android.util.Log.i("Suslik", "tidy: before combining, ${lines.size} to confirm")
  }

  /**
   * One group in the background: "Combining…" at once, then the server's job ({job, view}). An older server answers
   * {combine, chat} when it is done: shown in place as done. [after] gets whether it started (Combine all's fallback).
   */
  private fun start(c: ViewController<*>, folderId: Int, g: Tidy.Group, chosen: List<Long>, confirm: List<String>, sent: () -> Unit, after: ((Boolean) -> Unit)? = null) {
    val key = java.util.UUID.randomUUID().toString()
    android.util.Log.i("Suslik", "tidy: combine group ${g.id} (${chosen.size} chats, ${confirm.size} confirmed)")
    showMine(g, Tidy.localJob(g, chosen))
    changed()
    sent()
    post(c, Tidy.combinePath(g.id), Tidy.combineBody(chosen, folderId, confirm, key, true), key) { r ->
      if (r is TdApi.Error) {
        forget(g.id)
        changed()
        val refusal = Tidy.refusal(r.code, r.message)
        android.util.Log.i("Suslik", "tidy: combine refused ${r.code} ${refusal.error}")
        if (refusal.asksToConfirm() && r.code != 0 && after == null) {
          val on = screen(c)
          if (on != null) confirm(on, null, refusal.confirm.map { it.text }, "Combine") { start(on, folderId, g, chosen, (confirm + Tidy.askTokens(refusal.confirm)).distinct(), sent) }
          else UI.showToast(refusal.error, Toast.LENGTH_LONG)
        } else {
          UI.showToast(failure(r, Tidy.Action.COMBINE), Toast.LENGTH_LONG)
        }
        after?.invoke(false)
        return@post
      }
      val text = (r as? TdApi.Text)?.text ?: return@post
      val started = Tidy.started(text)
      if (started != null) {
        android.util.Log.i("Suslik", "tidy: job ${started.job.id} for group ${g.id}: ${started.job.state}")
        forget(g.id)
        if (started.view != null) acceptViewOf(text) else changed()
        after?.invoke(true)
        return@post
      }
      val done = Tidy.combined(text)
      if (done != null) {
        // An older server: it waited and it is done.
        android.util.Log.i("Suslik", "tidy: combined into ${done.chatId} (an older server's answer)")
        showMine(g, Tidy.doneJob(g, done))
        changed()
      } else {
        forget(g.id)
        changed()
      }
      after?.invoke(done != null)
    }
  }

  /** The screen to ask on: [c] while it is shown, else whatever is on top now. */
  private fun screen(c: ViewController<*>): ViewController<*>? {
    if (!c.isDestroyed) return c
    return (UI.getContext() as? org.thunderdog.challegram.BaseActivity)?.navigation()?.currentStackItem?.takeIf { !it.isDestroyed }
  }

  /**
   * Combine all (owner: "should be apply all"): every group listed without a job and two or more checked, each with its
   * ticks; one "Before combining" for every checked chat that asks, across the groups ([confirmed]: the demo's
   * captures have agreed already). A 409 asking for more is asked once more the same way.
   */
  // feature: chats.folders.tidy.combine_all
  fun combineAll(c: ViewController<*>, folderId: Int, groups: List<Tidy.Group>, checked: Map<Long, Set<Long>>, confirmed: Boolean = false, sent: (Tidy.Pick) -> Unit) {
    val picks = Tidy.picks(groups, checked)
    if (picks.isEmpty()) {
      UI.showToast("Check two or more chats in a group to combine it", Toast.LENGTH_SHORT)
      return
    }
    if (!SusNet.online()) {
      UI.showToast(Tidy.offline(Tidy.Action.COMBINE_ALL), Toast.LENGTH_LONG)
      return
    }
    val asks = Tidy.asksOf(picks)
    val tokens = Tidy.tokens(asks)
    if (asks.isEmpty() || confirmed) sendAll(c, folderId, picks, tokens, sent)
    else confirm(c, Tidy.confirmAllText(asks.map { it.id }.distinct().size, picks.size), asks.map { "${it.title}: ${it.note}" }, "Combine all") {
      sendAll(c, folderId, picks, tokens, sent)
    }
  }

  private fun sendAll(c: ViewController<*>, folderId: Int, picks: List<Tidy.Pick>, confirm: List<String>, sent: (Tidy.Pick) -> Unit, askedAgain: Boolean = false) {
    val key = java.util.UUID.randomUUID().toString()
    android.util.Log.i("Suslik", "tidy: combine all, ${picks.size} groups, ${Tidy.chatCount(picks)} chats, ${confirm.size} confirmed")
    for (p in picks) {
      showMine(p.group, Tidy.localJob(p.group, p.chatIds))
      sent(p)
    }
    changed()
    post(c, Tidy.COMBINE_ALL_PATH, Tidy.combineAllBody(picks, folderId, confirm, key), key) { r ->
      if (r is TdApi.Error) {
        if (Tidy.noCombineAll(r.code)) {
          // A server without Combine all: the groups one after another, each as its own Combine.
          android.util.Log.i("Suslik", "tidy: no combine-all on the server (${r.code}): one group after another")
          oneByOne(c, folderId, picks, confirm, 0)
          return@post
        }
        for (p in picks) forget(p.group.id)
        changed()
        val refusal = Tidy.refusal(r.code, r.message)
        android.util.Log.i("Suslik", "tidy: combine all refused ${r.code} ${refusal.error}")
        val on = screen(c)
        if (refusal.asksToConfirm() && r.code != 0 && !askedAgain && on != null) {
          val chats = refusal.confirm.map { it.chatId }.distinct().size
          confirm(on, Tidy.confirmAllText(chats, picks.size), refusal.confirm.map { it.text }, "Combine all") {
            sendAll(on, folderId, picks, (confirm + Tidy.askTokens(refusal.confirm)).distinct(), sent, true)
          }
        } else {
          UI.showToast(failure(r, Tidy.Action.COMBINE_ALL), Toast.LENGTH_LONG)
        }
        return@post
      }
      val text = (r as? TdApi.Text)?.text ?: return@post
      val all = Tidy.allStarted(text)
      for (p in picks) forget(p.group.id)
      if (all == null) {
        changed()
        return@post
      }
      android.util.Log.i("Suslik", "tidy: combine all started ${all.jobs.size} jobs, ${all.skipped.size} skipped")
      if (all.view != null) acceptViewOf(text) else changed()
      if (all.skipped.isNotEmpty() && all.skippedError.isNotEmpty()) UI.showToast(all.skippedError, Toast.LENGTH_LONG)
    }
  }

  /** Combine all on a server without it: each group's Combine in turn (the next once the last one is answered). */
  private fun oneByOne(c: ViewController<*>, folderId: Int, picks: List<Tidy.Pick>, confirm: List<String>, i: Int) {
    if (i >= picks.size) return
    val p = picks[i]
    start(c, folderId, p.group, p.chatIds, confirm, {}) { oneByOne(c, folderId, picks, confirm, i + 1) }
  }

  /** Retry a failed job: the same chats from the start; something new to confirm is asked, then combined afresh. */
  fun retry(c: ViewController<*>, folderId: Int, g: Tidy.Group, sent: () -> Unit) {
    val job = g.job ?: return
    if (!SusNet.online()) {
      UI.showToast(Tidy.offline(Tidy.Action.RETRY), Toast.LENGTH_LONG)
      return
    }
    android.util.Log.i("Suslik", "tidy: retry job ${job.id} (group ${g.id})")
    showMine(g, Tidy.localJob(g, job.chatIds))
    changed()
    sent()
    post(c, Tidy.retryPath(job.id), "{}", java.util.UUID.randomUUID().toString()) { r ->
      forget(g.id)
      if (r is TdApi.Error) {
        changed()
        val refusal = Tidy.refusal(r.code, r.message)
        val on = screen(c)
        if (refusal.asksToConfirm() && r.code != 0 && on != null) {
          // Retry sends no tokens: once agreed, a fresh Combine of the same chats (it replaces the failed job).
          confirm(on, null, refusal.confirm.map { it.text }, "Combine") {
            start(on, folderId, g, job.chatIds.ifEmpty { Tidy.chosen(g, Tidy.initiallyChecked(g)) }, Tidy.askTokens(refusal.confirm), sent)
          }
        } else UI.showToast(failure(r, Tidy.Action.RETRY), Toast.LENGTH_LONG)
        return@post
      }
      val text = (r as? TdApi.Text)?.text ?: return@post
      if (Tidy.started(text)?.view != null) acceptViewOf(text) else changed()
    }
  }

  /** A failed job's words leave the card (the group shows as before); the server forgets the job. */
  fun dismissJob(c: ViewController<*>, g: Tidy.Group) {
    val job = g.job ?: return
    if (job.local()) {
      forget(g.id)
      changed()
      return
    }
    if (!SusNet.online()) {
      UI.showToast(Tidy.offline(Tidy.Action.DISMISS), Toast.LENGTH_LONG)
      return
    }
    val before = serverView()
    local(before.withJob(g.id, null))
    post(c, Tidy.dismissJobPath(job.id), "{}", null) { r ->
      when (r) {
        is TdApi.Text -> accept(r.text, true)
        is TdApi.Error -> {
          local(before)
          UI.showToast(failure(r, Tidy.Action.DISMISS), Toast.LENGTH_LONG)
        }
        else -> Unit
      }
    }
  }

  /** A done card's Open: the new chat, with its notice and Undo in the bar. */
  fun openCombined(c: ViewController<*>, job: Tidy.Job) {
    if (job.chatId <= 0) return
    job.combine?.let { notices[job.chatId] = it }
    android.util.Log.i("Suslik", "tidy: open combined chat ${job.chatId}")
    awaitChat(c, job.chatId, 0) { if (!c.isDestroyed) c.tdlib().ui().openChat(c, job.chatId, null) }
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
      UI.showToast(Tidy.offline(Tidy.Action.DISMISS), Toast.LENGTH_LONG)
      return
    }
    val before = serverView()
    forget(g.id)
    local(before.without(g.id))
    android.util.Log.i("Suslik", "tidy: not these ${g.id}")
    post(c, Tidy.dismissPath(g.id), "{}", null) { r ->
      when (r) {
        is TdApi.Text -> accept(r.text, true)
        is TdApi.Error -> {
          if (serverView().group(g.id) == null) local(before) // still gone here: it comes back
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
      arrayOf(u.removeLabel.ifEmpty { "Remove the new chat" }, u.keepLabel.ifEmpty { "Keep it too" }, Lang.getString(R.string.Cancel)),
      intArrayOf(ViewController.OptionColor.RED, ViewController.OptionColor.NORMAL, ViewController.OptionColor.NORMAL),
      intArrayOf(R.drawable.baseline_delete_24, R.drawable.baseline_undo_24, R.drawable.baseline_cancel_24)) { _, id ->
      if (id == R.id.btn_suslikTidyUndoRemove || id == R.id.btn_suslikTidyUndoKeep) undo(c, combine, id == R.id.btn_suslikTidyUndoKeep, after)
      true
    }
  }

  private fun undo(c: ViewController<*>, combine: Tidy.Combine, keepNew: Boolean, after: () -> Unit) {
    if (!SusNet.online()) {
      UI.showToast(Tidy.offline(Tidy.Action.UNDO), Toast.LENGTH_LONG)
      return
    }
    android.util.Log.i("Suslik", "tidy: undo ${combine.id} keepNew=$keepNew")
    post(c, Tidy.undoPath(combine.id), Tidy.undoBody(keepNew), java.util.UUID.randomUUID().toString()) { r ->
      when (r) {
        is TdApi.Text -> {
          notices.remove(combine.chatId)
          mine.entries.filter { it.value.job?.combineId == combine.id }.map { it.key }.forEach { forget(it) }
          accept(r.text, true)
          UI.showToast("Undone: the chats are back", Toast.LENGTH_SHORT)
          after()
        }
        is TdApi.Error -> UI.showToast(failure(r, Tidy.Action.UNDO), Toast.LENGTH_LONG)
        else -> Unit
      }
    }
  }

  /** Demo only (the captures start each page from the demo's start): what the phone knew sooner goes too. */
  fun demoForget() {
    mine.clear()
    mineAt.clear()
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
          TopBarView.Item(R.id.btn_suslikTidyUndo, "Undo") { askUndo(c, notice) { if (!c.isDestroyed) c.navigateBack() } }.setNoDismiss(),
          TopBarView.Item(R.id.btn_suslikTidyNoticeOk, "OK") { notices.remove(chatId); show(c, chatId) }.setNoDismiss())
        c.suslikShowReviewBar(true)
        android.util.Log.i("Suslik", "tidy bar: notice ${notice.id} in chat $chatId")
      }
      hint != null -> {
        shown[c] = chatId
        // feature: chats.tidy.hint
        SusFolderReview.fillBar(c, hint.text, 2,
          TopBarView.Item(R.id.btn_suslikTidyContinue, hint.continueLabel.ifEmpty { "Continue there" }) { answerHint(c, chatId, true) }.setNoDismiss(),
          TopBarView.Item(R.id.btn_suslikTidyNotNow, hint.dismissLabel.ifEmpty { "Not now" }) { answerHint(c, chatId, false) }.setNoDismiss())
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
      UI.showToast(Tidy.offline(Tidy.Action.CONTINUE), Toast.LENGTH_LONG)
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
