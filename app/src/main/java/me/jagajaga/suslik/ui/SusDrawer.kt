/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import me.jagajaga.suslik.settings.SusDemo
import org.json.JSONObject
import org.thunderdog.challegram.BaseActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.NavigationController
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.ui.MainController
import org.thunderdog.challegram.ui.SettingsAdapter

/** A top-level screen opened from the side menu; the menu highlights the section on screen. */
interface SusSection {
  /** R.id.btn_suslik… of its side menu row. */
  val sectionId: Int
}

/**
 * The side menu (design 01), Telegram X's drawer: Chats, Meetings, People, Graphs, Memory (a badge when something there
 * needs him), Notes, Inbox (unread count), Circles (the questions waiting for him), Favourites, Files, then Settings and Night Mode. The section on screen is highlighted. Sections sit right over the chat list as
 * top-level screens (menu button, Back opens this menu; see [SusNavigation]); Chats is the item that returns there.
 */
object SusDrawer {
  @JvmStatic
  fun items(): List<ListItem> = listOfNotNull(
    item(R.id.btn_suslikChats, R.drawable.baseline_chat_bubble_24, "Chats"),
    item(R.id.btn_suslikMeetings, R.drawable.baseline_graphic_eq_24, SusStrings.get(SusStrings.MEETINGS)),
    item(R.id.btn_suslikPeople, R.drawable.baseline_group_24, SusStrings.get(SusStrings.PEOPLE)),
    // feature: graphs
    item(R.id.btn_suslikGraphs, R.drawable.baseline_bubble_chart_24, "Graphs"),
    // feature: memory.page
    item(R.id.btn_suslikMemory, R.drawable.baseline_psychology_24, me.jagajaga.suslik.core.MemoryPage.title()),
    item(R.id.btn_suslikNotes, R.drawable.baseline_description_24, SusStrings.get(SusStrings.NOTES)),
    item(R.id.btn_suslikInbox, R.drawable.baseline_inbox_24, SusStrings.get(SusStrings.INBOX)),
    // feature: asks.list
    // Circles, next to Inbox, on every server with circles, before it is set up too; its title is the app's own
    circlesItem(),
    item(R.id.btn_suslikFavourites, R.drawable.baseline_star_border_24, SusStrings.get(SusStrings.FAVOURITES)),
    item(R.id.btn_suslikFiles, R.drawable.baseline_folder_24, "Files"),
  )

  private fun circlesItem(): ListItem? {
    val c = org.thunderdog.challegram.tool.UI.getContext() ?: return null
    if (!me.jagajaga.suslik.circles.SusCirclesStore.present(c)) return null
    val title = me.jagajaga.suslik.circles.SusCirclesHubController.title() ?: return null
    return item(R.id.btn_suslikCircles, R.drawable.baseline_forum_24, title)
  }

  private fun item(id: Int, icon: Int, title: String) = ListItem(ListItem.TYPE_DRAWER_ITEM, id, icon, title, false)

  /** Handles a click on one of our rows; false for Telegram X's own. */
  @JvmStatic
  fun onClick(context: BaseActivity, id: Int): Boolean {
    when (id) {
      R.id.btn_suslikChats -> openChats(context)
      R.id.btn_suslikMeetings -> openSection(context, me.jagajaga.suslik.meetings.SusMeetingsController(context, context.currentTdlib()))
      R.id.btn_suslikPeople -> openSection(context, me.jagajaga.suslik.people.SusPeopleController(context, context.currentTdlib()))
      R.id.btn_suslikGraphs -> openSection(context, me.jagajaga.suslik.graphs.SusGraphsController(context, context.currentTdlib()).also { it.show(null, null) })
      R.id.btn_suslikMemory -> openSection(context, me.jagajaga.suslik.memory.SusMemoryController(context, context.currentTdlib()))
      R.id.btn_suslikNotes -> me.jagajaga.suslik.notes.SusNotes.open(context, null)
      R.id.btn_suslikInbox -> openSection(context, me.jagajaga.suslik.inbox.SusInboxController(context, context.currentTdlib()))
      R.id.btn_suslikCircles -> me.jagajaga.suslik.circles.SusCirclesHubController.open(context)
      R.id.btn_suslikFavourites -> openSection(context, me.jagajaga.suslik.favourites.SusFavouritesController(context, context.currentTdlib()))
      R.id.btn_suslikFiles -> openSection(context, me.jagajaga.suslik.files.SusFilesController(context, context.currentTdlib()))
      else -> return false
    }
    return true
  }

  /** Back to the chat list. */
  @JvmStatic
  fun openChats(context: BaseActivity) {
    val nav = context.navigation()
    val stack = nav.stack
    if (stack.size() <= 1) return
    while (stack.size() > 2) stack.destroy(1)
    nav.navigateBack()
  }

  /**
   * Opens a section right over the chat list (whatever else was open goes), optionally with [under] between them:
   * a note from a link sits over Notes, so Back goes there. The section ([under] when given) is top-level: it has the
   * menu button and the side menu instead of going back.
   */
  @JvmStatic
  @JvmOverloads
  fun openSection(context: BaseActivity, c: ViewController<*>, under: ViewController<*>? = null) {
    val nav: NavigationController = context.navigation()
    (under ?: c).setSuslikTopLevel(true)
    if (nav.isEmpty || nav.stack.size() <= 1) {
      nav.navigateTo(c)
    } else {
      nav.setControllerAnimated(c, true, true)
    }
    if (under != null) c.postOnAnimationExecute { if (!c.isDestroyed && nav.stack.indexOf(c) > 0) nav.stack.insertBack(under) }
  }

  /** The row of the section on screen: the screen itself, or the section it was opened from. */
  @JvmStatic
  fun activeId(context: BaseActivity): Int {
    val stack = context.navigation().stack
    for (i in stack.size() - 1 downTo 0) {
      when (val c = stack.get(i)) {
        is SusSection -> return c.sectionId
        is MainController -> return R.id.btn_suslikChats
        null -> {}
        else -> sectionOf(c)?.let { return it }
      }
    }
    return R.id.btn_suslikChats
  }

  /** Screens that are not ours to mark: Inbox and Settings by id, Meetings / People by their package, Memory's and Circles' pages. */
  private fun sectionOf(c: ViewController<*>): Int? = when {
    c.id == R.id.controller_suslikInbox -> R.id.btn_suslikInbox
    c.id == R.id.controller_suslikFavourites -> R.id.btn_suslikFavourites
    c.id == R.id.controller_suslikFiles -> R.id.btn_suslikFiles
    c.javaClass.name.startsWith("me.jagajaga.suslik.settings.") -> R.id.btn_settings
    c.javaClass.name.startsWith("me.jagajaga.suslik.meetings.") ->
      if (Regex("People|Person|Voice", RegexOption.IGNORE_CASE).containsMatchIn(c.javaClass.simpleName)) R.id.btn_suslikPeople else R.id.btn_suslikMeetings
    c.javaClass.name.startsWith("me.jagajaga.suslik.people.") -> R.id.btn_suslikPeople
    c.javaClass.name.startsWith("me.jagajaga.suslik.notes.") -> R.id.btn_suslikNotes
    c.javaClass.name.startsWith("me.jagajaga.suslik.memory.") -> R.id.btn_suslikMemory
    c.javaClass.name.startsWith("me.jagajaga.suslik.circles.") -> R.id.btn_suslikCircles
    else -> null
  }

  private var inboxUnread = 0

  /** Our rows' counters: Inbox's unread count, the asks waiting; Memory's "!" (Telegram X's failed-message mark) when it needs him. */
  @JvmStatic
  fun unreadCount(id: Int): Int = when (id) {
    R.id.btn_suslikInbox -> inboxUnread
    // the asks waiting for him, counted as the Questions tab's line counts them (AsksCount)
    R.id.btn_suslikCircles -> UI.getContext()?.let { me.jagajaga.suslik.circles.SusCirclesStore.asksWaiting(it) } ?: 0
    R.id.btn_suslikMemory -> if (me.jagajaga.suslik.memory.SusMemoryBadge.isOn) org.thunderdog.challegram.telegram.Tdlib.CHAT_FAILED else 0
    else -> 0
  }

  /** What a row says to TalkBack (and the emulator checks' UI dump): Memory says why it has its badge. */
  @JvmStatic
  fun describe(id: Int, title: CharSequence?): CharSequence? {
    if (id != R.id.btn_suslikMemory || !me.jagajaga.suslik.memory.SusMemoryBadge.isOn) return title
    return title.toString() + ". " + me.jagajaga.suslik.core.MemoryHome.badgeText(me.jagajaga.suslik.memory.SusMemoryBadge.needs())
  }

  private var shown: java.lang.ref.WeakReference<SettingsAdapter>? = null

  init {
    // The badge came or went (the Memory page loaded, the side menu asked): its row redraws.
    me.jagajaga.suslik.memory.SusMemoryBadge.listen {
      shown?.get()?.let { a -> a.indexOfViewById(R.id.btn_suslikMemory).takeIf { it >= 0 }?.let { a.notifyItemChanged(it) } }
    }
    me.jagajaga.suslik.circles.SusCirclesStore.asksWaitingListeners += {
      shown?.get()?.let { a -> a.indexOfViewById(R.id.btn_suslikCircles).takeIf { it >= 0 }?.let { a.notifyItemChanged(it) } }
    }
  }

  /** The menu is about to show: highlight the current section, refresh the inbox count and Memory's badge. */
  @JvmStatic
  fun onShow(context: BaseActivity, adapter: SettingsAdapter?) {
    adapter ?: return
    shown = java.lang.ref.WeakReference(adapter)
    syncCirclesRow(adapter)
    refreshRows(adapter)
    me.jagajaga.suslik.memory.SusMemoryBadge.refresh(context, context.currentTdlib())
    // feature: asks.list
    me.jagajaga.suslik.circles.SusCirclesStore.probe(context) {}
    SusApi.call("GET", "/api/v1/inbox", null) { json, _ ->
      val n = json?.let { runCatching { JSONObject(it).getJSONArray("items") }.getOrNull() }?.let { a ->
        (0 until a.length()).count { !a.getJSONObject(it).optBoolean("read") }
      } ?: return@call
      UI.post {
        if (n != inboxUnread) {
          inboxUnread = n
          adapter.indexOfViewById(R.id.btn_suslikInbox).takeIf { it >= 0 }?.let { adapter.notifyItemChanged(it) }
        }
      }
    }
  }

  /**
   * The menu's rows are made once, when it is first built: Circles comes (or goes) here once this server is known to
   * have circles, right after Inbox.
   */
  // feature: asks.list
  private fun syncCirclesRow(adapter: SettingsAdapter) {
    val want = circlesItem()
    val at = adapter.indexOfViewById(R.id.btn_suslikCircles)
    if (want != null && at < 0) adapter.indexOfViewById(R.id.btn_suslikInbox).takeIf { it >= 0 }?.let { adapter.addItem(it + 1, want) }
    else if (want == null && at >= 0) adapter.removeItem(at)
  }

  private fun refreshRows(adapter: SettingsAdapter) {
    for (id in intArrayOf(R.id.btn_suslikChats, R.id.btn_suslikMeetings, R.id.btn_suslikPeople, R.id.btn_suslikGraphs, R.id.btn_suslikMemory, R.id.btn_suslikNotes, R.id.btn_suslikInbox, R.id.btn_suslikCircles, R.id.btn_settings)) {
      adapter.indexOfViewById(id).takeIf { it >= 0 }?.let { adapter.notifyItemChanged(it) }
    }
  }

  /** The account line under the name: the server username (fetched once, then remembered). */
  @JvmStatic
  fun accountName(context: Context): String {
    if (SusDemo.isActive) return "adrian"
    val prefs = context.getSharedPreferences("suslik_drawer", Context.MODE_PRIVATE)
    val known = prefs.getString("account", null)
    if (known == null && !fetching) {
      fetching = true
      SusApi.call("GET", "/api/v1/me", null) { json, _ ->
        fetching = false
        val account = json?.let { runCatching { JSONObject(it).optString("account") }.getOrNull() }?.takeIf { it.isNotEmpty() } ?: return@call
        prefs.edit().putString("account", account).apply()
        UI.post { accountListeners.forEach { it() } }
      }
    }
    return known.orEmpty()
  }

  private var fetching = false
  private val accountListeners = ArrayList<() -> Unit>()

  @JvmStatic
  fun onAccountName(listener: Runnable) {
    accountListeners.add { listener.run() }
  }

  /** Signed out: forget the account line. */
  @JvmStatic
  fun clear(context: Context) = context.getSharedPreferences("suslik_drawer", Context.MODE_PRIVATE).edit().clear().apply()
}
