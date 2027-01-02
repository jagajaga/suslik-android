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
import me.jagajaga.suslik.core.InboxGroups
import me.jagajaga.suslik.core.InboxNeeds
import me.jagajaga.suslik.core.InboxSelection
import me.jagajaga.suslik.core.When
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.rowTime
import me.jagajaga.suslik.ui.SusDrawer
import me.jagajaga.suslik.ui.SusStrings
import me.jagajaga.suslik.ui.glass.Expressive
import me.jagajaga.suslik.ui.glass.ExpressiveApproval
import me.jagajaga.suslik.ui.glass.ExpressiveEmpty
import me.jagajaga.suslik.ui.glass.ExpressiveWorkRow
import me.jagajaga.suslik.ui.glass.ExpressiveText
import me.jagajaga.suslik.ui.glass.ExpressiveTitle
import me.jagajaga.suslik.ui.glass.Glass
import me.jagajaga.suslik.ui.glass.Symbols
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.BackHeaderButton
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.navigation.MoreDelegate
import org.thunderdog.challegram.navigation.SelectDelegate
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.v.CustomRecyclerView

/**
 * Inbox: what waits for him first (an approval as a card with its answers in it, the rest as rows), then what is done by
 * day. The page draws its own title with the count. Swipe left dismisses, swipe right marks read, tap opens; search and ⋮ (Mark all as read) in the header.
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

  private companion object { const val ROW = 1; const val CARD = 2; const val EMPTY = 3 }

  private fun visible(): List<InboxItem> = all.orEmpty().filter {
    query.isEmpty() || it.title.contains(query, true) || it.body.contains(query, true)
  }

  /** A row's place in its group. */
  private class Row(val entry: InboxItem, val first: Boolean, val last: Boolean)

  /** Whether an unread item needs an answer: the one rule of the badge, the strip over the chats and More. */
  private fun waits(e: InboxItem) = InboxNeeds.asks(e.kind, e.high, e.asks)

  private fun part(e: InboxItem, now: Long) = InboxGroups.of(e.read, waits(e), e.createdAt, now, When.local().zone)

  /** Shows an approval's buttons in its card; the rest (to open and read, or with a card in its chat) is a row. */
  private fun inCard(e: InboxItem) = !e.read && e.actions.isNotEmpty()

  override fun items(): List<ListItem> = buildList {
    val rows = visible()
    if (all != null && rows.isEmpty()) add(ListItem(ListItem.TYPE_CUSTOM - EMPTY))
    val now = When.nowSeconds()
    val parts = rows.sortedByDescending { it.createdAt }.groupBy { part(it, now) }
    for (part in InboxGroups.Part.values()) {
      val list = parts[part] ?: continue
      if (part != InboxGroups.Part.WAITING) add(ListItem(ListItem.TYPE_HEADER, 0, 0, InboxGroups.header(part), false))
      val (cards, plain) = list.partition { inCard(it) }
      cards.forEach { add(ListItem(ListItem.TYPE_CUSTOM - CARD, R.id.btn_suslikInboxRow).setData(Row(it, true, true))) }
      plain.forEachIndexed { i, e -> add(ListItem(ListItem.TYPE_CUSTOM - ROW, R.id.btn_suslikInboxRow).setData(Row(e, i == 0, i == plain.lastIndex))) }
    }
  }

  override fun bindHeader(item: ListItem, view: android.widget.TextView) = ExpressiveText.header(view)

  override fun createRow(type: Int): View = when (type) {
    EMPTY -> ExpressiveEmpty(context())
    CARD -> ExpressiveApproval(context())
    else -> ExpressiveWorkRow(context())
  }.apply {
    layoutParams = RecyclerView.LayoutParams(-1, -2).apply { if (type == CARD) bottomMargin = Screen.dp(6f) }
    if (type == EMPTY) return@apply
    id = R.id.btn_suslikInboxRow
    setOnClickListener(this@SusInboxController)
    setOnLongClickListener(this@SusInboxController)
  }

  /** The bot says what kind a notification is; each kind has its picture. */
  private fun kindLook(kind: String): Pair<String, Expressive.Tone> = when (kind) {
    "meeting" -> "🎙" to Expressive.Tone.SKY
    "reminder" -> "⏰" to Expressive.Tone.AMBER
    "email" -> "✉️" to Expressive.Tone.LEAF
    "security" -> "🔒" to Expressive.Tone.ROSE
    "backup" -> "💾" to Expressive.Tone.TEAL
    "birthday" -> "🎂" to Expressive.Tone.VIOLET
    "brief" -> "☀️" to Expressive.Tone.CLAY
    "money" -> "💰" to Expressive.Tone.AMBER
    else -> "🔔" to Expressive.Tone.SKY
  }

  override fun bindRow(item: ListItem, view: View) {
    view.tag = item
    if (view is ExpressiveEmpty) {
      if (query.isEmpty()) view.bind("📥", Expressive.Tone.LEAF, "All clear", "What Suslik needs from you, and what it has done, shows up here.")
      else view.bind("🔍", Expressive.Tone.SKY, SusStrings.get(SusStrings.NOTHING_FOUND), "")
      return
    }
    val row = item.data as Row
    val e = row.entry
    val (emoji, tone) = kindLook(e.kind)
    val body = SusInbox.plain(e.body)
    val time = rowTime(context(), e.createdAt * 1000)
    if (view is ExpressiveApproval) {
      view.bind(emoji, tone, e.title, time, body, answers(e), if (e.id in sending) "Sending your answer…" else "", selection.contains(e.id))
      return
    }
    val done = e.read && InboxGroups.settled(e.asks, e.id in answered)
    (view as ExpressiveWorkRow).bind(ExpressiveWorkRow.Model(emoji, tone, ExpressiveText.shapeOf(e.kind), e.title, body.replace('\n', ' '),
      lines = if (e.read) 1 else 2,
      time = if (done) "" else time,
      symbol = if (done) Symbols.CHECK_CIRCLE else 0, spoken = if (done) "done" else "",
      button = if (!e.read && e.hasCard) "Review" else ""), row.first, row.last)
    view.setChecked(selection.contains(e.id), false)
  }

  // ---------------------------------------------------------------- answers in the card

  private val sending = HashSet<String>()
  private val answered by lazy { SusInbox.answered(context()).toMutableSet() }

  /** The bot's own buttons; with only one, Edit opens its conversation, where he writes what to change. */
  private fun answers(e: InboxItem): List<Pair<String, () -> Unit>> = buildList {
    e.actions.forEach { (id, label) -> add(label to { answer(e, id) }) }
    if (e.actions.size == 1) add("Edit" to { open(e) })
  }

  private fun answer(e: InboxItem, action: String) {
    if (selection.isActive) { toggle(e); return }
    if (!sending.add(e.id)) return // one tap, one answer
    rebuild()
    SusInbox.act(context().applicationContext, e.id, action) { problem ->
      sending.remove(e.id)
      if (isDestroyed) return@act
      if (problem != null) {
        UI.showToast(problem, android.widget.Toast.LENGTH_LONG)
        rebuild()
        return@act
      }
      answered.add(e.id)
      if (action == InboxGroups.EDIT && isFocused) open(e) else change(e.id) { l -> l.map { if (it.id == e.id) it.copy(read = true) else it } }
      SusInbox.bump()
    }
  }

  // ---------------------------------------------------------------- the title

  private val title by lazy {
    ExpressiveTitle(context(), name.toString()) { if (!isSuslikTopLevel && backButton != BackHeaderButton.TYPE_NONE) Expressive.TITLE_START else 16f }.apply {
      end = 2 * 48f
      layoutParams = android.widget.FrameLayout.LayoutParams(-1, HeaderView.getSize(false))
      addThemeInvalidateListener(this)
    }
  }

  /** The page draws its own title; a selection or a search has Telegram X's header over it. */
  override fun getCustomHeaderCell(): View = title

  override fun onCreateView(context: Context, recyclerView: CustomRecyclerView) {
    super.onCreateView(context, recyclerView)
    attachSwipes(recyclerView)
    SusDrawer.listen(retitle)
    load()
    scope.launch { SusInbox.changed.drop(1).collect { load() } }
  }

  private var focusedOnce = false

  override fun onFocus() {
    super.onFocus()
    if (focusedOnce) load()
    focusedOnce = true
  }

  /** Another theme may be another look: the rows hold its colours and sizes. */
  override fun onThemeChanged(fromTheme: org.thunderdog.challegram.theme.ThemeDelegate, toTheme: org.thunderdog.challegram.theme.ThemeDelegate) {
    super.onThemeChanged(fromTheme, toTheme)
    if (ready) rebuild()
  }

  override fun destroy() {
    super.destroy()
    SusDrawer.unlisten(retitle)
    scope.cancel()
  }

  /** The list is the page: with nothing saved, a failed load says so instead of a spinner. */
  override val pageLoads: Boolean get() = true

  /** Beside the title: how many wait, the bar's own number, so the two always agree. */
  private val retitle: () -> Unit = {
    title.note = if (all == null && SusDrawer.inbox == InboxNeeds.NONE) "" else InboxGroups.note(SusDrawer.inbox.needs)
  }

  /** What was read, answered or dismissed here counts at once, before the server says so. */
  override fun rebuild() {
    super.rebuild()
    all?.let { l ->
      val left = l.filter { !it.read }
      SusDrawer.setInbox(InboxNeeds.Counts(left.size, left.count(::waits)))
    }
    retitle()
  }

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
      private fun entry(h: RecyclerView.ViewHolder) = (h.itemView.tag as? ListItem)?.data.let { (it as? Row)?.entry }

      override fun getMovementFlags(rv: RecyclerView, h: RecyclerView.ViewHolder): Int {
        val e = entry(h) ?: return 0
        if (selection.isActive || e.id in sending) return 0
        return makeMovementFlags(0, ItemTouchHelper.LEFT or (if (e.read) 0 else ItemTouchHelper.RIGHT))
      }

      override fun onMove(rv: RecyclerView, a: RecyclerView.ViewHolder, b: RecyclerView.ViewHolder) = false

      override fun getSwipeThreshold(h: RecyclerView.ViewHolder) = Screen.dp(68f).toFloat() / h.itemView.measuredWidth

      override fun onChildDraw(c: Canvas, rv: RecyclerView, h: RecyclerView.ViewHolder, dX: Float, dY: Float, state: Int, active: Boolean) {
        val row = h.itemView
        row.translationX = dX
        if (dX == 0f) return
        // The row slides off whole; what the swipe does shows in the room it leaves.
        val gap = Expressive.dp(2f)
        val inset = if (Glass.on()) 0f else Expressive.dp(Expressive.MARGIN)
        val l = if (dX > 0) row.left + inset else row.right - inset + dX + gap
        val r = if (dX > 0) row.left + inset + dX - gap else row.right - inset
        val tone = if (dX > 0) Expressive.Tone.LEAF else Expressive.Tone.ROSE
        val cut = (h.itemView.tag as? ListItem)?.data.let { (it as? Row)?.last } == false
        val bottom = row.bottom - if (cut) Expressive.dp(Expressive.ROW_GAP) else 0f
        Expressive.drawGroupRow(c, l, row.top.toFloat(), r, bottom, true, true, tone.deep())
        if (r - l > Expressive.dp(40f)) Expressive.drawSymbol(c, if (dX > 0) Symbols.DONE_ALL else Symbols.DELETE,
          if (dX > 0) l + Expressive.dp(28f) else r - Expressive.dp(28f), (row.top + bottom) / 2f, Expressive.dp(22f), tone.on())
      }

      override fun clearView(rv: RecyclerView, h: RecyclerView.ViewHolder) {
        super.clearView(rv, h)
        h.itemView.translationX = 0f
      }

      override fun onSwiped(h: RecyclerView.ViewHolder, direction: Int) {
        val e = entry(h) ?: return
        h.itemView.translationX = 0f
        if (direction == ItemTouchHelper.LEFT) dismiss(e) else markRead(e)
      }
    }).attachToRecyclerView(list)
  }

  override fun onClick(v: View) {
    val e = (v.tag as? ListItem)?.data.let { (it as? Row)?.entry } ?: return
    if (selection.isActive) {
      toggle(e)
      return
    }
    open(e)
  }

  private fun open(e: InboxItem) {
    change(e.id) { l -> l.map { if (it.id == e.id) it.copy(read = true) else it } }
    SusInbox.open(context(), e.id, inList = true)
  }

  override fun onLongClick(v: View): Boolean {
    val e = (v.tag as? ListItem)?.data.let { (it as? Row)?.entry } ?: return false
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
      val row = list.getChildAt(i)
      val item = row.tag as? ListItem ?: continue
      val e = (item.data as? Row)?.entry ?: continue
      if (row is ExpressiveWorkRow) row.setChecked(selection.contains(e.id), true) else if (row is ExpressiveApproval) bindRow(item, row)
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
        header.addButton(menu, R.id.menu_btn_suslikInboxAll, R.drawable.baseline_playlist_add_check_24, c, this, w).contentDescription = "Select all"
        header.addButton(menu, R.id.menu_btn_suslikInboxRead, R.drawable.baseline_done_all_24, c, this, w).contentDescription = "Mark as read"
        header.addButton(menu, R.id.menu_btn_suslikInboxDismiss, R.drawable.baseline_delete_24, c, this, w).contentDescription = "Dismiss"
      }
    }
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    when (id) {
      R.id.menu_btn_search -> openSearchMode()
      R.id.menu_btn_more -> showMore(intArrayOf(R.id.btn_suslikInboxMarkAllRead), arrayOf("Mark all as read"), intArrayOf(R.drawable.baseline_done_all_24))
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
