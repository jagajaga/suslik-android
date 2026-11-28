/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import me.jagajaga.suslik.core.FolderReview
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.core.SusFolders
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.settings.tr
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.chat.TopBarView
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.support.ViewSupport
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MessagesController

/**
 * Reviewing the AI's folder suggestions chat by chat, as the Mac's Suggestions page (core/FolderReview): a tap on a
 * suggestion opens its chat with a bar under the header, "Suggested: 💻 Work · 2 of 7" over Telegram X's action-bar
 * buttons ADD · FOLDER ▾ · DISMISS · NEW…; once decided, the next one opens in its place. A chat with several
 * suggested chats is one review per chat (the gateway decides one chat with {chatId}). The chat is opened to look at,
 * never read (SusEngine.setPeeking; owner: never mark read what he has not read). A merge has no chat: Accept /
 * Dismiss in an option sheet.
 */
// feature: chats.folders.suggestions.review
object SusFolderReview {
  private const val LABEL_DP = 32f
  private const val ACTIONS_DP = 36f

  private val scope = MainScope()

  /** The list being reviewed, as the gateway last answered. */
  private var items: List<FolderReview.Item> = emptyList()
  private var view: SusFolders.View? = null

  /** Live review screens per chat: the chat is read again once the last one is gone. */
  private val peeks = HashMap<Long, Int>()

  private class Token(val item: FolderReview.Item)

  @JvmStatic
  fun barHeight(): Int = Screen.dp(LABEL_DP) + Screen.dp(ACTIONS_DP)

  /**
   * The bar's height for what its label says now: one line for a review, as many as Tidy up's words need (a new chat's
   * "Continue there?", a combine's notice). Measured at the bar's width (the screen's before it is laid out).
   */
  @JvmStatic
  fun barHeight(bar: View?): Int {
    val label = bar?.findViewById<TextView>(R.id.btn_suslikFolderReviewLabel) ?: return barHeight()
    val w = (bar.parent as? View)?.width?.takeIf { it > 0 } ?: bar.width.takeIf { it > 0 } ?: Screen.currentWidth()
    label.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
    return maxOf(Screen.dp(LABEL_DP), label.measuredHeight) + Screen.dp(ACTIONS_DP)
  }

  /** The bar's views, made once per chat screen and hidden until a review (or Tidy up, [SusTidy]) fills it. */
  @JvmStatic
  fun createBar(c: MessagesController): View {
    val ctx = c.context()
    val bar = LinearLayout(ctx)
    bar.orientation = LinearLayout.VERTICAL
    val label = TextView(ctx)
    label.id = R.id.btn_suslikFolderReviewLabel
    label.typeface = Fonts.getRobotoRegular()
    label.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
    label.setTextColor(Theme.getColor(ColorId.textLight))
    c.addThemeTextColorListener(label, ColorId.textLight)
    label.isSingleLine = true
    label.ellipsize = TextUtils.TruncateAt.END
    label.gravity = Gravity.CENTER_VERTICAL or Gravity.START
    // 6 dp above and below: one line still fills the 32 dp band, two lines (Tidy up's words) are not cramped.
    label.setPadding(Screen.dp(16f), Screen.dp(6f), Screen.dp(16f), Screen.dp(6f))
    label.minHeight = Screen.dp(LABEL_DP)
    ViewSupport.setThemedBackground(label, ColorId.filling, c)
    bar.addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    val actions = TopBarView(ctx)
    actions.id = R.id.btn_suslikFolderReviewActions
    actions.addThemeListeners(c)
    bar.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(ACTIONS_DP)))
    bar.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, barHeight())
    return bar
  }

  /** From the suggestions list: review [first], then the rest of [list] in order. */
  @JvmStatic
  fun start(from: ViewController<*>, list: List<FolderReview.Item>, folders: SusFolders.View, first: FolderReview.Item) {
    items = list
    view = folders
    open(from, first, null)
  }

  private fun open(from: ViewController<*>, item: FolderReview.Item, replacing: MessagesController?) {
    if (item.chatId == 0L) {
      decideWhole(from, item, replacing)
      return
    }
    val tdlib = from.tdlib()
    val chat = tdlib.chat(item.chatId)
    if (chat == null) {
      tdlib.client().send(TdApi.GetChat(item.chatId)) { r ->
        UI.post {
          if (from.isDestroyed) return@post
          if (r is TdApi.Chat) open(from, item, replacing) else UI.showToast(tr("That chat is gone", "Этого чата больше нет"), Toast.LENGTH_SHORT)
        }
      }
      return
    }
    peek(item.chatId, true)
    val c = MessagesController(from.context(), tdlib)
    c.setShareItem(Token(item))
    c.setArguments(MessagesController.Arguments(tdlib, null, chat, null, null, null))
    if (replacing != null) {
      // In the decided one's place: Back goes where the review started.
      c.addOneShotFocusListener { replacing.context().navigation().stack.destroy(replacing) }
    }
    from.navigateTo(c)
    android.util.Log.i("Suslik", "folder review: open ${item.key()} (${item.kind()})")
  }

  private fun peek(chatId: Long, on: Boolean) {
    val n = (peeks[chatId] ?: 0) + if (on) 1 else -1
    if (n > 0) peeks[chatId] = n else peeks.remove(chatId)
    SusEngine.setPeeking(chatId, n > 0)
  }

  /** MessagesController.shareItem: true when [item] is a review, now shown on [c]'s bar. */
  @JvmStatic
  fun attach(c: MessagesController, item: Any?): Boolean {
    if (item !is Token) return false
    c.suslikReview = item.item
    fill(c)
    c.suslikShowReviewBar(true)
    // The chat's opening may reset its top bars after this: show it again once the chat is on screen.
    c.addOneShotFocusListener {
      UI.post({ if (!c.isDestroyed && c.suslikReview === item.item) c.suslikShowReviewBar(true) }, 150)
    }
    return true
  }

  @JvmStatic
  fun onDestroy(c: MessagesController) {
    val item = c.suslikReview as? FolderReview.Item ?: return
    c.suslikReview = null
    peek(item.chatId, false)
  }

  private fun fill(c: MessagesController) {
    val item = c.suslikReview as? FolderReview.Item ?: return
    val folder = FolderReview.folderName(view, item)
    val at = items.indexOfFirst { it.key() == item.key() }
    val place = if (at >= 0 && items.size > 1) " · ${at + 1}/${items.size}" else ""
    val what = if (item.isCreate()) tr("new folder %s", "новая папка %s").format(folder) else folder
    fillBar(c, tr("Suggested: %s", "Предложено: %s").format(what) + place, 1,
      TopBarView.Item(R.id.btn_suslikFolderAccept, tr("Add", "Добавить")) { decide(c, item, true) }.setNoDismiss(),
      TopBarView.Item(R.id.btn_suslikFolderReviewOther, tr("Folder ▾", "Папка ▾")) { chooseFolder(c, item) }.setNoDismiss(),
      TopBarView.Item(R.id.btn_suslikFolderDismiss, tr("Dismiss", "Нет")) { decide(c, item, false) }.setNoDismiss().setIsNegative(),
      TopBarView.Item(R.id.btn_suslikFolderReviewNew, tr("Create", "Создать")) { newFolder(c, item) }.setNoDismiss()
    )
  }

  /**
   * The bar's words ([lines] at most, ellipsized after) and buttons: a review's, or Tidy up's ([SusTidy]: a new chat's
   * "Continue there?", a combine's "Undo"). One bar, one look, for every suggestion about the chat on screen.
   */
  @JvmStatic
  fun fillBar(c: MessagesController, text: String, lines: Int, vararg buttons: TopBarView.Item) {
    val bar = c.suslikReviewBar() ?: return
    bar.findViewById<TextView>(R.id.btn_suslikFolderReviewLabel)?.let { label ->
      label.isSingleLine = lines <= 1
      label.maxLines = maxOf(1, lines)
      label.text = text
    }
    bar.findViewById<TopBarView>(R.id.btn_suslikFolderReviewActions)?.setItems(*buttons)
    // Four buttons at 360 dp with Telegram X's 16 dp each side cut every Russian label ("ДОБАВИ…", "Н…"; visual QA
    // 2026-11-17, qa-review-03 at 720 px): 8 dp a side leaves them whole, and they still read as four buttons.
    bar.findViewById<TopBarView>(R.id.btn_suslikFolderReviewActions)?.let { actions ->
      fun pad(v: View) {
        if (v is TextView) v.setPadding(Screen.dp(8f), 0, Screen.dp(8f), 0) else if (v is ViewGroup) for (i in 0 until v.childCount) pad(v.getChildAt(i))
      }
      pad(actions)
    }
    bar.layoutParams?.let { it.height = barHeight(bar); bar.layoutParams = it }
  }

  private suspend fun call(c: ViewController<*>, f: TdApi.Function<*>): TdApi.Object = suspendCancellableCoroutine { cont ->
    c.tdlib().client().send(f) { r -> UI.post { if (cont.isActive) cont.resumeWith(Result.success(r)) } }
  }

  private suspend fun api(c: ViewController<*>, method: String, path: String, body: String?): String? {
    val r = call(c, SusFunctions.Api(method, path, body))
    if (r is TdApi.Error) {
      UI.showToast(r.message, Toast.LENGTH_SHORT)
      return null
    }
    return (r as? TdApi.Text)?.text ?: ""
  }

  private suspend fun decideOnServer(c: ViewController<*>, item: FolderReview.Item, accept: Boolean): SusFolders.View? {
    val json = api(c, "POST", "/api/v1/folders/suggestions/${item.suggestion.id}/${if (accept) "accept" else "dismiss"}", FolderReview.decideBody(item)) ?: return null
    return SusFolders.parse(json) ?: refreshed(c)
  }

  private suspend fun refreshed(c: ViewController<*>): SusFolders.View? =
    api(c, "GET", "/api/v1/folders", null)?.let { SusFolders.parse(it) }

  private fun decide(c: MessagesController, item: FolderReview.Item, accept: Boolean) {
    scope.launch {
      val now = decideOnServer(c, item, accept) ?: return@launch
      android.util.Log.i("Suslik", "folder review: ${if (accept) "added" else "dismissed"} ${item.key()}")
      moveOn(c, item, now, null)
    }
  }

  /** Another folder: the chat (a new-folder suggestion's chats) goes there instead; the suggestion is dismissed. */
  private fun chooseFolder(c: MessagesController, item: FolderReview.Item) {
    val folders = view?.folders.orEmpty().filter { !(item.isAdd() && it.id == item.suggestion.folderId) }
    val ids = IntArray(folders.size + 1) { it + 1 }
    val names = Array(folders.size + 1) { i -> if (i < folders.size) SusFolders.tabName(folders[i]) else tr("New folder…", "Новая папка…") }
    // A folder's own emoji is its icon (as in the folders dropdown): no generic folder icon before it, an empty slot
    // keeps the names in one column with "New folder…".
    val icons = IntArray(folders.size + 1) { i -> if (i < folders.size) R.drawable.suslik_blank_24 else R.drawable.baseline_create_new_folder_24 }
    c.showOptions(tr("Put it in another folder", "В другую папку"), ids, names, null, icons) { _, id ->
      val f = folders.getOrNull(id - 1)
      if (f == null) newFolder(c, item) else scope.launch {
        for (chat in item.chats()) {
          if (f.chatIds.contains(chat)) continue
          api(c, "PUT", "/api/v1/folders/${f.id}/chats/$chat", null) ?: return@launch
        }
        val now = decideOnServer(c, item, false) ?: return@launch
        android.util.Log.i("Suslik", "folder review: ${item.key()} to folder ${f.id}")
        moveOn(c, item, now, null)
      }
      true
    }
  }

  /** New folder…: a folder with this chat (a new-folder suggestion's chats); the suggestion is answered. */
  private fun newFolder(c: MessagesController, item: FolderReview.Item) {
    val suggested = if (item.isCreate()) FolderReview.folderName(view, item) else ""
    c.openInputAlert(tr("New folder", "Новая папка"), tr("For example: 🧮 Taxes", "Например: 🧮 Налоги"),
      R.string.Save, R.string.Cancel, suggested, { _, result ->
        val (emoji, title) = SusFolders.split(result).let { it[0] to it[1] }
        if (title.isEmpty()) return@openInputAlert false
        scope.launch {
          val made = api(c, "POST", "/api/v1/folders", FolderReview.newFolderBody(title, emoji, item.chats())) ?: return@launch
          val folderId = runCatching { JSONObject(made).optInt("id") }.getOrDefault(0)
          val now = decideOnServer(c, item, false) ?: return@launch
          android.util.Log.i("Suslik", "folder review: ${item.key()} to new folder $folderId")
          moveOn(c, item, afterNewFolder(c, folderId, now), folderId)
        }
        true
      }, true)
  }

  /** Once a folder is made from a review: Find Similar for it; its picks lead the list and the first opens next. */
  private suspend fun afterNewFolder(c: ViewController<*>, folderId: Int, now: SusFolders.View): SusFolders.View {
    if (folderId == 0) return now
    val found = similar(c, folderId) ?: return now
    if (found.isEmpty()) return now
    return refreshed(c) ?: now
  }

  /** POST /api/v1/folders/:id/similar: the server's picks become one-chat 'add' suggestions; null when it failed. */
  // feature: chats.folders.similar
  internal suspend fun similar(c: ViewController<*>, folderId: Int): List<SusFolders.Suggestion>? {
    UI.showToast(tr("Looking for similar chats…", "Ищу похожие чаты…"), Toast.LENGTH_SHORT)
    val json = api(c, "POST", "/api/v1/folders/$folderId/similar", "{}") ?: return null
    val found = FolderReview.parseSimilar(json)
    val n = FolderReview.chatCount(found)
    android.util.Log.i("Suslik", "folder review: similar to $folderId: $n")
    UI.showToast(if (n == 0) tr("No similar chats found", "Похожих чатов не нашлось")
      else tr("Similar chats: %d", "Похожих чатов: %d").format(n), Toast.LENGTH_SHORT)
    return found
  }

  /** Find similar chats (a folder tab's long-press menu): the picks open for review, the first one at once. */
  @JvmStatic
  fun findSimilar(from: ViewController<*>, folderId: Int) {
    scope.launch {
      val found = similar(from, folderId) ?: return@launch
      if (found.isEmpty() || from.isDestroyed) return@launch
      val now = refreshed(from) ?: return@launch
      val list = FolderReview.items(now.suggestions)
      val first = list.firstOrNull { FolderReview.isSimilar(it.suggestion) && it.suggestion.folderId == folderId } ?: return@launch
      start(from, list, now, first)
    }
  }

  /** The next review in [c]'s place, or back to where it started when none is left. */
  private fun moveOn(c: MessagesController, decided: FolderReview.Item, now: SusFolders.View, newFolderId: Int?) {
    val before = items
    val after = FolderReview.items(now.suggestions)
    items = after
    view = now
    if (c.isDestroyed) return
    val firstFound = if (newFolderId != null) after.firstOrNull { FolderReview.isSimilar(it.suggestion) && it.suggestion.folderId == newFolderId } else null
    val next = firstFound ?: FolderReview.next(before, decided, after)
    if (next == null) {
      UI.showToast(tr("All folder suggestions reviewed", "Все предложения по папкам разобраны"), Toast.LENGTH_SHORT)
      c.navigateBack()
      return
    }
    open(c, next, c)
  }

  /** A merge (no chat to open): Accept / Dismiss in an option sheet, then the next one. */
  private fun decideWhole(from: ViewController<*>, item: FolderReview.Item, replacing: MessagesController?) {
    from.showOptions(item.suggestion.text, intArrayOf(R.id.btn_suslikFolderAccept, R.id.btn_suslikFolderDismiss),
      arrayOf(tr("Accept", "Принять"), tr("Dismiss", "Отклонить")), null,
      intArrayOf(R.drawable.baseline_check_24, R.drawable.baseline_close_24)) { _, id ->
      val accept = id == R.id.btn_suslikFolderAccept
      scope.launch {
        val now = decideOnServer(from, item, accept) ?: return@launch
        android.util.Log.i("Suslik", "folder review: ${if (accept) "accepted" else "dismissed"} ${item.key()}")
        val before = items
        val after = FolderReview.items(now.suggestions)
        items = after
        view = now
        if (replacing != null) {
          val next = FolderReview.next(before, item, after)
          if (next == null) replacing.navigateBack() else open(replacing, next, replacing)
        } else {
          UI.showToast(if (accept) tr("Done", "Готово") else tr("Dismissed", "Отклонено"), Toast.LENGTH_SHORT)
        }
      }
      true
    }
  }
}
