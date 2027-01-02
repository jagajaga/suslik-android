/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import me.jagajaga.suslik.core.FolderReview
import me.jagajaga.suslik.core.SuggestionSelection
import me.jagajaga.suslik.core.SusFolders
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.SusList
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.loader.ImageFile
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.navigation.SelectDelegate
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.widget.BetterChatView

/**
 * The AI's folder suggestions as a list (core/FolderReview: one row per chat, Find Similar's first): a tap opens the
 * chat to decide it (ui/SusFolderReview), and the next one opens after.
 */
// feature: chats.folders.suggestions.review
//
// Several at once (owner: "I want to be able to multi select suggestions and do batch actions"): a long
// press selects, as in the chat list and the Inbox; taps add or remove; the header counts them and offers Select all,
// Accept (each to its suggested folder), Move to folder…, New folder… and Dismiss. The rows go at once, the gateway
// gets the calls the one-by-one review sends (core/SuggestionSelection) all together, and only the rows it refused
// come back, named in a toast. Suggestions about folders themselves (a merge) are accepted and dismissed with the
// rest; the two folder-moving actions leave them in the list and say so.
// feature: chats.folders.suggestions.multiselect
class SusFolderSuggestionsController(context: Context, tdlib: Tdlib, first: SusFolders.View) :
  SusList(context, tdlib), Menu, SelectDelegate, View.OnLongClickListener {
  override fun getId(): Int = R.id.controller_suslikFolderSuggestions
  override fun getName(): CharSequence = "Folder suggestions"
  override fun getSelectMenuId(): Int = R.id.menu_suslikFolderSuggestionsSelect

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val selection = SuggestionSelection()

  /** The folders and the suggestions as the gateway last answered. */
  private var view: SusFolders.View = first
  private var base: List<FolderReview.Item> = FolderReview.items(first.suggestions)

  /** Sent and not answered yet: their rows are gone already. */
  private val pending = ArrayList<FolderReview.Item>()

  private fun shown(): List<FolderReview.Item> = SuggestionSelection.without(base, pending)

  override fun items(): List<ListItem> = buildList {
    val rows = shown()
    if (rows.isEmpty()) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, "No folder suggestions right now", false))
    }
    rows.forEachIndexed { i, item ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikFolderSuggestionRow).setData(item))
    }
  }

  override fun createRow(): View = BetterChatView(context(), tdlib).apply {
    id = R.id.btn_suslikFolderSuggestionRow
    layoutParams = RecyclerView.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(me.jagajaga.suslik.ui.glass.Expressive.ROW_HEIGHT))
    Views.setClickable(this)
    RippleSupport.setSimpleWhiteBackground(this, this@SusFolderSuggestionsController)
    setOnClickListener(this@SusFolderSuggestionsController)
    setOnLongClickListener(this@SusFolderSuggestionsController)
    attach()
  }

  private fun title(item: FolderReview.Item): String = when {
    item.chatId != 0L -> item.chatTitle.ifEmpty { tdlib.chatTitle(item.chatId) }
    item.kind() == "merge" -> "Merge folders"
    else -> "Folder suggestion"
  }

  /** "→ 💻 Work", "→ new ✈️ Trips, with 2 more chats", or the server's text for a merge. */
  private fun subtitle(item: FolderReview.Item): String {
    if (item.chatId == 0L) return item.suggestion.text
    val folder = FolderReview.folderName(view, item)
    if (!item.isCreate()) return "→ $folder"
    val more = item.suggestion.chatIds.size - 1
    val what = "→ new %s".format(folder)
    return if (more > 0) what + ", with %d more".format(more) else what
  }

  override fun bindRow(item: ListItem, view: View) {
    val row = view as BetterChatView
    val entry = item.data as FolderReview.Item
    view.tag = item
    if (entry.chatId != 0L) {
      val photo = tdlib.chat(entry.chatId)?.photo?.small
      row.setAvatar(if (photo != null) ImageFile(tdlib, photo) else null, tdlib.chatPlaceholderMetadata(entry.chatId, false))
    } else {
      row.setAvatar(null, AvatarPlaceholder.Metadata(tdlib.accentColor(5), R.drawable.baseline_folder_24))
    }
    row.setTitle(title(entry))
    // The server's reason under where the chat goes, so he can judge it at a glance. It wraps (up to
    // FolderReview.REASON_LINES lines) and the row grows to fit it: never cut.
    val why = FolderReview.reason(entry)
    val h = if (why.isNotEmpty()) ViewGroup.LayoutParams.WRAP_CONTENT else Screen.dp(me.jagajaga.suslik.ui.glass.Expressive.ROW_HEIGHT)
    if (row.layoutParams.height != h) row.layoutParams = row.layoutParams.apply { height = h }
    row.setSubtitleGrows(why.isNotEmpty())
    row.setSubtitleLines(FolderReview.rowLines(why))
    row.setSubtitleKeepsNewLines(why.isNotEmpty())
    row.setSubtitle(if (why.isNotEmpty()) subtitle(entry) + "\n" + why else subtitle(entry))
    row.setIsChecked(selection.contains(entry), false)
    row.contentDescription = listOf(title(entry), subtitle(entry), why).filter { it.isNotEmpty() }.joinToString(", ")
  }

  override fun onReady() {
    android.util.Log.i("Suslik", "folder suggestions shown: ${base.size}")
    logRows()
  }

  private var focusedOnce = false

  /** Back from a chat's review: what was decided there is gone from the list. */
  override fun onFocus() {
    super.onFocus()
    if (focusedOnce) load()
    focusedOnce = true
  }

  override fun destroy() {
    super.destroy()
    scope.cancel()
  }

  private fun load() = api("GET", "/api/v1/folders") { j ->
    val now = SusFolders.parse(j.toString()) ?: return@api
    view = now
    base = FolderReview.items(now.suggestions)
    // What was decided elsewhere leaves the selection; nothing left of it ends it.
    if (selection.retain(shown())) leaveHeader() else if (selection.isActive) setSelectedCount(selection.count())
    rebuild()
    logRows()
  }

  /** Demo checks (smoke page folders): where each row is on screen, once the list has settled. */
  private fun logRows() {
    if (!SusDemo.isActive) return
    UI.post({
      val list = recyclerView ?: return@post
      if (isDestroyed) return@post
      val at = IntArray(2)
      for (i in 0 until list.childCount) {
        val row = list.getChildAt(i) as? BetterChatView ?: continue
        val e = (row.tag as? ListItem)?.data as? FolderReview.Item ?: continue
        row.getLocationOnScreen(at)
        // Also how many lines its text took and whether any of it was cut (it never may be: smoke.sh checks).
        android.util.Log.i("Suslik", "folder suggestions row|${title(e)}|${at[0] + row.width / 2}|${at[1] + row.height / 2}" +
          "|lines=${row.subtitleLineCount()}|cut=${if (row.isSubtitleCut) "yes" else "no"}|${if (selection.contains(e)) "on" else "off"}")
      }
      android.util.Log.i("Suslik", "folder suggestions rows end: ${shown().size} selected=${selection.count()}")
    }, 900)
  }

  // ------------------------------------------------------------------ taps

  override fun onClick(v: View) {
    val e = (v.tag as? ListItem)?.data as? FolderReview.Item ?: return
    if (selection.isActive) {
      toggle(e)
      return
    }
    if (e.chatId != 0L) {
      SusFolderReview.start(this, shown(), view, e)
      return
    }
    // About folders (a merge): no chat to open.
    showOptions(e.suggestion.text, intArrayOf(R.id.btn_suslikFolderAccept, R.id.btn_suslikFolderDismiss),
      arrayOf("Accept", "Dismiss"), null,
      intArrayOf(R.drawable.baseline_check_24, R.drawable.baseline_close_24)) { _, id ->
      val accept = id == R.id.btn_suslikFolderAccept
      batch(listOf(e), if (accept) "Done" else null) { send(SuggestionSelection.decide(listOf(e), accept)) }
      true
    }
  }

  override fun onLongClick(v: View): Boolean {
    val e = (v.tag as? ListItem)?.data as? FolderReview.Item ?: return false
    toggle(e)
    return true
  }

  private fun toggle(e: FolderReview.Item) {
    val was = selection.isActive
    selection.toggle(e)
    when {
      !was && selection.isActive -> {
        openSelectMode(selection.count())
        // The header was still closing the last selection: this press starts nothing.
        if (!inSelectMode()) selection.clear()
      }
      was && !selection.isActive -> closeSelectMode()
      else -> setSelectedCount(selection.count())
    }
    updateChecks()
    logRows()
  }

  /** Check marks on the rows on screen follow the selection (animated, as in the chat list). */
  private fun updateChecks() {
    val list = recyclerView ?: return
    for (i in 0 until list.childCount) {
      val row = list.getChildAt(i) as? BetterChatView ?: continue
      val e = (row.tag as? ListItem)?.data as? FolderReview.Item ?: continue
      row.setIsChecked(selection.contains(e), true)
    }
  }

  /** Back, the header's close button: Telegram X calls this before the header leaves selection. */
  override fun finishSelectMode(position: Int) {
    selection.clear()
    updateChecks()
  }

  override fun onLeaveSelectMode() {
    super.onLeaveSelectMode()
    if (selection.isActive) finishSelectMode(-1)
  }

  private fun leaveHeader() {
    if (!inSelectMode()) return
    closeSelectMode()
    // Telegram X's header ignores this while it animates: once more when it has settled, if it is still open.
    UI.post({ if (!isDestroyed && !selection.isActive && inSelectMode()) closeSelectMode() }, 400)
  }

  /** An action was taken (or its rows are gone): the selection is over. */
  private fun leaveSelection() {
    selection.clear()
    leaveHeader()
    updateChecks()
  }

  // ------------------------------------------------------------------ the header

  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {
    if (id != R.id.menu_suslikFolderSuggestionsSelect) return
    val c = getSelectHeaderIconColorId()
    // Five buttons and the count: 48dp each (Telegram X's 52 leaves the count two digits on a 360dp phone).
    val w = Screen.dp(48f)
    header.addButton(menu, R.id.menu_btn_suslikSuggestionsAll, R.drawable.baseline_playlist_add_check_24, c, this, w).contentDescription = "Select all"
    header.addButton(menu, R.id.menu_btn_suslikSuggestionsAccept, R.drawable.baseline_check_24, c, this, w).contentDescription = "Accept"
    header.addButton(menu, R.id.menu_btn_suslikSuggestionsMove, R.drawable.baseline_folder_24, c, this, w).contentDescription = "Move to folder…"
    header.addButton(menu, R.id.menu_btn_suslikSuggestionsNew, R.drawable.baseline_create_new_folder_24, c, this, w).contentDescription = "New folder…"
    header.addButton(menu, R.id.menu_btn_suslikSuggestionsDismiss, R.drawable.baseline_delete_24, c, this, w).contentDescription = "Dismiss"
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    if (id == R.id.menu_btn_suslikSuggestionsAll) {
      if (selection.selectAll(shown())) {
        setSelectedCount(selection.count())
        updateChecks()
        logRows()
      }
      return
    }
    val picked = selection.items(shown())
    if (picked.isEmpty()) {
      leaveSelection()
      return
    }
    when (id) {
      R.id.menu_btn_suslikSuggestionsAccept -> accept(picked)
      R.id.menu_btn_suslikSuggestionsMove -> move(picked)
      R.id.menu_btn_suslikSuggestionsNew -> newFolder(picked)
      R.id.menu_btn_suslikSuggestionsDismiss -> dismiss(picked)
    }
  }

  // ------------------------------------------------------------------ the actions

  private fun accept(picked: List<FolderReview.Item>) {
    val shares = SuggestionSelection.byFolder(view, picked)
    val done = if (shares.isEmpty()) "Done"
      else "Added: %s".format(shares.joinToString(", ") { "${it.folder} (${it.chats})" })
    batch(picked, done) { send(SuggestionSelection.decide(picked, true)) }
  }

  /** Only several ask first: one row dismissed is one tap, as in the review. */
  private fun dismiss(picked: List<FolderReview.Item>) {
    if (picked.size < 2) {
      batch(picked, null) { send(SuggestionSelection.decide(picked, false)) }
      return
    }
    confirm("Dismiss %d suggestions?".format(picked.size), "Dismiss", R.drawable.baseline_delete_24) {
      // What is still listed and selected now: the list may have changed under the question.
      val now = selection.items(shown())
      if (now.isEmpty()) leaveSelection() else batch(now, null) { send(SuggestionSelection.decide(now, false)) }
    }
  }

  private fun chatsOnly(): String = "Only chat suggestions can go to a folder"

  /** "1 suggestion about folders stays in the list": the folder-moving actions do not touch a merge. */
  private fun staying(n: Int): String =
    if (n == 1) "1 suggestion about folders stays in the list"
    else "%d suggestions about folders stay in the list".format(n)

  /** One folder for every selected chat: added by hand (the AI never undoes that), the suggestions answered. */
  private fun move(picked: List<FolderReview.Item>) {
    val movable = SuggestionSelection.chatItems(picked)
    if (movable.isEmpty()) {
      UI.showToast(chatsOnly(), Toast.LENGTH_SHORT)
      return
    }
    val folders = view.folders
    val skipped = SuggestionSelection.skipped(picked)
    val n = SuggestionSelection.chats(movable).size
    var info = if (n == 1) "Move 1 chat to a folder" else "Move %d chats to a folder".format(n)
    if (skipped > 0) info += "\n" + staying(skipped)
    val ids = IntArray(folders.size + 1) { it + 1 }
    val names = Array(folders.size + 1) { i -> if (i < folders.size) SusFolders.tabName(folders[i]) else "New folder…" }
    val icons = IntArray(folders.size + 1) { i -> if (i < folders.size) R.drawable.baseline_folder_24 else R.drawable.baseline_create_new_folder_24 }
    showOptions(info, ids, names, null, icons) { _, id ->
      val f = folders.getOrNull(id - 1)
      val now = SuggestionSelection.chatItems(selection.items(shown()))
      when {
        now.isEmpty() -> leaveSelection()
        f == null -> newFolder(selection.items(shown()))
        else -> {
          val v = view
          android.util.Log.i("Suslik", "folder suggestions: ${now.size} to folder ${f.id}")
          batch(now, null) { send(SuggestionSelection.move(v, f.id, now)) }
        }
      }
      true
    }
  }

  /** A new folder with every selected chat, the suggestions answered; then Find Similar for it, as New… in the review. */
  private fun newFolder(picked: List<FolderReview.Item>) {
    val movable = SuggestionSelection.chatItems(picked)
    if (movable.isEmpty()) {
      UI.showToast(chatsOnly(), Toast.LENGTH_SHORT)
      return
    }
    val skipped = SuggestionSelection.skipped(picked)
    if (skipped > 0) UI.showToast(staying(skipped), Toast.LENGTH_SHORT)
    // A single new-folder suggestion among them offers its name.
    val suggested = movable.singleOrNull { it.isCreate() }?.let { FolderReview.folderName(view, it) } ?: ""
    openInputAlert("New folder", "For example: 🧮 Taxes",
      R.string.Save, R.string.Cancel, suggested, { _, result ->
        val (emoji, title) = SusFolders.split(result).let { it[0] to it[1] }
        if (title.isEmpty()) return@openInputAlert false
        val now = SuggestionSelection.chatItems(selection.items(shown()))
        if (now.isEmpty()) {
          leaveSelection()
          return@openInputAlert true
        }
        var folderId = 0
        batch(now, null, after = { if (folderId != 0) SusFolderReview.similar(this, folderId) }) {
          val made = request(SuggestionSelection.newFolder(title, emoji, now))
          if (made is TdApi.Error) return@batch Refusal(now.map { it.key() }.toSet(), made.message)
          folderId = runCatching { JSONObject((made as TdApi.Text).text).optInt("id") }.getOrDefault(0)
          android.util.Log.i("Suslik", "folder suggestions: ${now.size} to new folder $folderId")
          send(SuggestionSelection.afterNewFolder(now))
        }
        true
      }, true)
  }

  // ------------------------------------------------------------------ sending

  /** The items the gateway refused, and why (the first reason). */
  private class Refusal(val keys: Set<String>, val reason: String?)

  private suspend fun request(call: SuggestionSelection.Call): TdApi.Object = suspendCancellableCoroutine { cont ->
    tdlib.client().send(SusFunctions.Api(call.method, call.path, call.body)) { r -> UI.post { if (cont.isActive) cont.resumeWith(Result.success(r)) } }
  }

  /** Every item's calls, the items together; an item is refused when one of its calls is. */
  private suspend fun send(steps: List<SuggestionSelection.Step>): Refusal = coroutineScope {
    var reason: String? = null
    val refused = steps.map { step ->
      async {
        for (call in step.calls) {
          val r = request(call)
          if (r is TdApi.Error) {
            if (reason == null) reason = r.message
            android.util.Log.i("Suslik", "folder suggestions: refused ${step.item.key()}: $call: ${r.message}")
            return@async step.item.key()
          }
        }
        null
      }
    }.awaitAll().filterNotNull().toSet()
    Refusal(refused, reason)
  }

  /**
   * One action over [sent]: their rows go and the selection closes at once, [work] tells the gateway, the refused rows
   * come back where they were, [after] runs (Find Similar for a new folder), a toast names the refused ones ([done]
   * when all went through), and the gateway's own list replaces this one.
   */
  private fun batch(sent: List<FolderReview.Item>, done: String?, after: (suspend () -> Unit)? = null, work: suspend () -> Refusal) {
    pending.addAll(sent)
    leaveSelection()
    rebuild()
    scope.launch {
      val refusal = work()
      base = SuggestionSelection.rollback(base, sent, refusal.keys)
      pending.removeAll(sent.toSet())
      rebuild()
      val failed = SuggestionSelection.refused(sent, refusal.keys)
      android.util.Log.i("Suslik", "folder suggestions: batch of ${sent.size}, refused ${failed.size}")
      after?.invoke()
      // Last, so nothing said meanwhile (Find Similar's count) covers what failed.
      val said = if (failed.isEmpty()) done else couldNot(failed, sent.size, refusal.reason)
      if (said != null && !isDestroyed) UI.showToast(said, if (failed.isEmpty()) Toast.LENGTH_SHORT else Toast.LENGTH_LONG)
      if (!isDestroyed) load()
    }
  }

  /** "Could not change 1 of 3: Trip to Varmond (Suggestion not found)". */
  private fun couldNot(failed: List<FolderReview.Item>, of: Int, reason: String?): String {
    val names = failed.take(3).joinToString(", ") { title(it) } + if (failed.size > 3) "…" else ""
    val why = if (reason.isNullOrEmpty()) "" else " ($reason)"
    return "Could not change %1\$d of %2\$d: %3\$s".format(failed.size, of, names) + why
  }
}
