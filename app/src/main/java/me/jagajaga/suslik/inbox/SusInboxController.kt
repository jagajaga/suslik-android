/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.inbox

import android.content.Context
import android.graphics.Canvas
import android.view.View
import android.widget.LinearLayout
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import me.jagajaga.suslik.core.InboxSelection
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.tr
import me.jagajaga.suslik.settings.rowTime
import me.jagajaga.suslik.ui.SusStrings
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.navigation.MoreDelegate
import org.thunderdog.challegram.navigation.SelectDelegate
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Drawables
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.util.text.Letters
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.BetterChatView

/**
 * Inbox (design 12): the bot's own notifications in chat-list rows, newest first, with an unread dot.
 * Swipe left dismisses, swipe right marks read, tap opens; search and ⋮ (Mark all as read) in the header.
 * feature: inbox.multiselect
 * long press selects (as the chat list): taps add or remove, the header marks the
 * selection read, dismisses it or selects all.
 */
// feature: inbox
class SusInboxController(context: Context, tdlib: Tdlib) : SusList(context, tdlib), Menu, MoreDelegate, SelectDelegate, View.OnLongClickListener {
  override fun getId(): Int = R.id.controller_suslikInbox
  override fun getName(): CharSequence = SusStrings.get(SusStrings.INBOX)
  override fun getMenuId(): Int = R.id.menu_suslikInbox
  override fun getSelectMenuId(): Int = R.id.menu_suslikInboxSelect
  override fun getSearchHint(): Int = R.string.Search

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var all: List<InboxItem>? = null
  private var query = ""
  private val selection = InboxSelection()

  private fun visible(): List<InboxItem> = all.orEmpty().filter {
    query.isEmpty() || it.title.contains(query, true) || it.body.contains(query, true)
  }

  override fun items(): List<ListItem> = buildList {
    val rows = visible()
    if (all != null && rows.isEmpty()) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, SusStrings.get(if (query.isEmpty()) SusStrings.INBOX_EMPTY else SusStrings.NOTHING_FOUND), false))
    }
    rows.forEachIndexed { i, item ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikInboxRow).setData(item))
    }
  }

  override fun createRow(): View = BetterChatView(context(), tdlib).apply {
    id = R.id.btn_suslikInboxRow
    layoutParams = RecyclerView.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(80f))
    Views.setClickable(this)
    RippleSupport.setSimpleWhiteBackground(this, this@SusInboxController)
    setOnClickListener(this@SusInboxController)
    setOnLongClickListener(this@SusInboxController)
    setSubtitleLines(2)
    attach()
  }

  /** The bot says what kind a notification is; each kind has its picture. */
  private fun kindLook(kind: String): Pair<String, Int> = when (kind) {
    "meeting" -> "🎙" to 2
    "reminder" -> "⏰" to 1
    "email" -> "✉️" to 4
    "security" -> "🔒" to 5
    "backup" -> "💾" to 3
    "birthday" -> "🎂" to 6
    "brief" -> "☀️" to 1
    "money" -> "💰" to 1
    else -> "🔔" to 5
  }

  override fun bindRow(item: ListItem, view: View) {
    val row = view as BetterChatView
    val entry = item.data as InboxItem
    val (emoji, accent) = kindLook(entry.kind)
    view.tag = item
    row.setAvatar(null, AvatarPlaceholder.Metadata(tdlib.accentColor(accent), Letters(emoji)))
    row.setTitle(entry.title)
    row.setSubtitle(SusInbox.plain(entry.body))
    row.setTime(rowTime(context(), entry.createdAt * 1000))
    row.setHasDot(!entry.read)
    row.setIsChecked(selection.contains(entry.id), false)
  }

  override fun onCreateView(context: Context, recyclerView: CustomRecyclerView) {
    super.onCreateView(context, recyclerView)
    attachSwipes(recyclerView)
    load()
    scope.launch { SusInbox.changed.drop(1).collect { load() } }
  }

  private var focusedOnce = false

  override fun onFocus() {
    super.onFocus()
    if (focusedOnce) load()
    focusedOnce = true
  }

  override fun destroy() {
    super.destroy()
    scope.cancel()
  }

  /** The list is the page: with nothing saved, a failed load says so instead of a spinner. */
  override val pageLoads: Boolean get() = true

  private fun load() = api("GET", "/api/v1/inbox") { j ->
    val arr = j.getJSONArray("items")
    // What was read or dismissed here and waits for the server stays so (feature cache.offline).
    val waiting = me.jagajaga.suslik.core.SusEngine.waitingRequests().toHashSet()
    all = (0 until arr.length()).map { InboxItem.parse(arr.getJSONObject(it) as JSONObject) }
      .filter { "inbox:${it.id}:dismiss" !in waiting }
      .map { if ("inbox:${it.id}:read" in waiting && !it.read) it.copy(read = true) else it }
    if (selection.retain(all.orEmpty().map { it.id })) closeSelectMode()
    else if (selection.isActive) setSelectedCount(selection.count())
    rebuild()
  }

  private fun change(id: String, f: (List<InboxItem>) -> List<InboxItem>) {
    all = all?.let(f)
    SusInbox.cancel(context(), id)
    rebuild()
  }

  private fun markRead(entry: InboxItem) = markRead(listOf(entry.id))

  private fun dismiss(entry: InboxItem) = dismiss(listOf(entry.id))

  /** Telegram X's remove swipe to the left; a slide to the right with a read mark. */
  private fun attachSwipes(list: RecyclerView) {
    ItemTouchHelper(object : ItemTouchHelper.Callback() {
      private fun entry(h: RecyclerView.ViewHolder) = (h.itemView.tag as? ListItem)?.data as? InboxItem

      override fun getMovementFlags(rv: RecyclerView, h: RecyclerView.ViewHolder): Int {
        val e = entry(h) ?: return 0
        return makeMovementFlags(0, ItemTouchHelper.LEFT or (if (e.read) 0 else ItemTouchHelper.RIGHT))
      }

      override fun onMove(rv: RecyclerView, a: RecyclerView.ViewHolder, b: RecyclerView.ViewHolder) = false

      override fun getSwipeThreshold(h: RecyclerView.ViewHolder) = Screen.dp(68f).toFloat() / h.itemView.measuredWidth

      override fun onChildDraw(c: Canvas, rv: RecyclerView, h: RecyclerView.ViewHolder, dX: Float, dY: Float, state: Int, active: Boolean) {
        val row = h.itemView as BetterChatView
        if (dX <= 0f) {
          row.translationX = 0f
          row.setRemoveDx(dX)
          return
        }
        row.setRemoveDx(0f)
        row.translationX = dX
        c.drawRect(row.left.toFloat(), row.top.toFloat(), row.left + dX, row.bottom.toFloat(), Paints.fillingPaint(Theme.getColor(ColorId.fillingPositive)))
        val icon = Drawables.get(row.resources, R.drawable.baseline_done_all_24)
        Drawables.draw(c, icon, row.left + Screen.dp(18f).toFloat(), row.top + (row.height - icon.minimumHeight) / 2f, Paints.getPorterDuffPaint(Theme.getColor(ColorId.fillingPositiveContent)))
      }

      override fun clearView(rv: RecyclerView, h: RecyclerView.ViewHolder) {
        super.clearView(rv, h)
        h.itemView.translationX = 0f
      }

      override fun onSwiped(h: RecyclerView.ViewHolder, direction: Int) {
        val e = entry(h) ?: return
        val row = h.itemView as BetterChatView
        row.translationX = 0f
        if (direction == ItemTouchHelper.LEFT) {
          row.onRemoveSwipe()
          dismiss(e)
        } else {
          markRead(e)
        }
      }
    }).attachToRecyclerView(list)
  }

  override fun onClick(v: View) {
    val e = (v.tag as? ListItem)?.data as? InboxItem ?: return
    if (selection.isActive) {
      toggle(e)
      return
    }
    change(e.id) { l -> l.map { if (it.id == e.id) it.copy(read = true) else it } }
    SusInbox.open(context(), e.id)
  }

  override fun onLongClick(v: View): Boolean {
    val e = (v.tag as? ListItem)?.data as? InboxItem ?: return false
    if (inSearchMode()) return false // Telegram X's header cannot count a selection over its search field
    toggle(e)
    return true
  }

  private fun toggle(e: InboxItem) {
    val was = selection.isActive
    selection.toggle(e.id)
    when {
      !was && selection.isActive -> openSelectMode(selection.count())
      was && !selection.isActive -> closeSelectMode()
      else -> setSelectedCount(selection.count())
    }
    updateChecks()
  }

  /** Check marks on the rows on screen follow the selection (animated, as in the chat list). */
  private fun updateChecks() {
    val list = recyclerView ?: return
    for (i in 0 until list.childCount) {
      val row = list.getChildAt(i) as? BetterChatView ?: continue
      val e = (row.tag as? ListItem)?.data as? InboxItem ?: continue
      row.setIsChecked(selection.contains(e.id), true)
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

  private fun leaveSelection() {
    if (inSelectMode()) {
      selection.clear()
      closeSelectMode()
      updateChecks()
    }
  }

  /** Marks [ids] read at once (rows, phone notifications), then tells the gateway; a failure reloads the true state. */
  private fun markRead(ids: List<String>) {
    val list = all.orEmpty()
    val send = InboxSelection.unread(list.map { it.id }, list.map { it.read }, ids)
    val set = ids.toHashSet()
    all = all?.map { if (it.id in set) it.copy(read = true) else it }
    ids.forEach { SusInbox.cancel(context(), it) }
    rebuild()
    post(send, "/read")
  }

  /** Removes [ids] at once, then tells the gateway; a failure reloads the true state. */
  private fun dismiss(ids: List<String>) {
    val set = ids.toHashSet()
    all = all?.filter { it.id !in set }
    ids.forEach { SusInbox.cancel(context(), it) }
    rebuild()
    post(ids, "/dismiss")
  }

  /**
   * Tells the gateway, also offline (feature cache.offline): each item's read or dismiss waits in the engine's queue
   * (kept across restarts, sent with its Idempotency-Key when the server can be reached); a refusal comes back as a
   * message and the list as the server holds it (SusNet.refused).
   */
  private fun post(ids: List<String>, action: String) {
    if (ids.isEmpty()) return
    var left = ids.size
    ids.forEach { id ->
      val path = "/api/v1/inbox/${android.net.Uri.encode(id)}$action"
      tdlib.client().send(me.jagajaga.suslik.core.SusFunctions.QueueRequest("inbox:$id${action.replace('/', ':')}", "POST", path, "{}")) {
        UI.post { if (--left == 0) android.util.Log.i("Suslik", "inbox: $action queued for ${ids.size} item(s)") }
      }
    }
  }

  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {
    when (id) {
      R.id.menu_suslikInbox -> {
        header.addSearchButton(menu, this)
        header.addMoreButton(menu, this)
      }
      R.id.menu_suslikInboxSelect -> {
        val c = getSelectHeaderIconColorId()
        val w = Screen.dp(52f)
        header.addButton(menu, R.id.menu_btn_suslikInboxAll, R.drawable.baseline_playlist_add_check_24, c, this, w).contentDescription = tr("Select all", "Выбрать все")
        header.addButton(menu, R.id.menu_btn_suslikInboxRead, R.drawable.baseline_done_all_24, c, this, w).contentDescription = tr("Mark as read", "Прочитано")
        header.addButton(menu, R.id.menu_btn_suslikInboxDismiss, R.drawable.baseline_delete_24, c, this, w).contentDescription = tr("Dismiss", "Убрать")
      }
    }
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    when (id) {
      R.id.menu_btn_search -> openSearchMode()
      R.id.menu_btn_more -> showMore(intArrayOf(R.id.btn_suslikInboxMarkAllRead), arrayOf(tr("Mark all as read", "Прочитать все")), intArrayOf(R.drawable.baseline_done_all_24))
      R.id.menu_btn_suslikInboxAll -> if (selection.selectAll(visible().map { it.id })) {
        setSelectedCount(selection.count())
        updateChecks()
      }
      R.id.menu_btn_suslikInboxRead -> {
        markRead(selection.ids(all.orEmpty().map { it.id }))
        leaveSelection()
      }
      R.id.menu_btn_suslikInboxDismiss -> {
        dismiss(selection.ids(all.orEmpty().map { it.id }))
        leaveSelection()
      }
    }
  }

  override fun onMoreItemPressed(id: Int) {
    if (id == R.id.btn_suslikInboxMarkAllRead) markRead(all.orEmpty().map { it.id })
  }

  override fun onSearchInputChanged(query: String) {
    super.onSearchInputChanged(query)
    this.query = query.trim()
    rebuild()
  }

  override fun onLeaveSearchMode() {
    super.onLeaveSearchMode()
    if (query.isNotEmpty()) {
      query = ""
      rebuild()
    }
  }
}
