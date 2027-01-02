/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import me.jagajaga.suslik.core.InboxNeeds
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.settings.SusDemo
import org.json.JSONObject
import org.thunderdog.challegram.BaseActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.NavigationController
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MainController

/** A screen that is a section of its own (a tab, or a page of More): which one it is. */
interface SusSection {
  /** R.id.btn_suslik… of the section. */
  val sectionId: Int
}

/**
 * Where the app's sections are and how they open. Four are tabs of the floating bottom bar ([SusTabBar]): Chats, Inbox,
 * Agents, More ([SusMoreController]). The others (Memory, Meetings, People, Notes, Graphs, Files, Favourites, Settings) are
 * pages with a back arrow, reached from More, from a link or from another page. Back on a tab returns to Chats.
 *
 * It also holds the numbers the bar and More show: the Inbox's unread and waiting items ([InboxNeeds]) and the account's name.
 */
object SusDrawer {
  /** The bottom bar's tabs, left to right. */
  @JvmField val TABS: IntArray = intArrayOf(R.id.btn_suslikChats, R.id.btn_suslikInbox, R.id.btn_suslikAgents, R.id.btn_suslikMore)

  @JvmStatic fun isTab(id: Int): Boolean = id in TABS

  /** Opens a section by its id; false when [id] is not one. */
  @JvmStatic
  fun onClick(context: BaseActivity, id: Int): Boolean {
    when (id) {
      R.id.btn_suslikMore -> openSection(context, SusMoreController(context, context.currentTdlib()))
      R.id.btn_settings -> openSection(context, me.jagajaga.suslik.settings.SusSettingsController(context, context.currentTdlib()))
      R.id.btn_suslikChats -> openChats(context)
      R.id.btn_suslikMeetings -> openSection(context, me.jagajaga.suslik.meetings.SusMeetingsController(context, context.currentTdlib()))
      R.id.btn_suslikPeople -> openSection(context, me.jagajaga.suslik.people.SusPeopleController(context, context.currentTdlib()))
      R.id.btn_suslikAgents -> openSection(context, SusAgentsController(context, context.currentTdlib()))
      R.id.btn_suslikGraphs -> openSection(context, me.jagajaga.suslik.graphs.SusGraphsController(context, context.currentTdlib()).also { it.show(null, null) })
      R.id.btn_suslikMemory -> openSection(context, me.jagajaga.suslik.memory.SusMemoryController(context, context.currentTdlib()))
      R.id.btn_suslikNotes -> me.jagajaga.suslik.notes.SusNotes.open(context, null)
      R.id.btn_suslikInbox -> openSection(context, me.jagajaga.suslik.inbox.SusInboxController(context, context.currentTdlib()))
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
    if (nav.isAnimating) { // a page that is still moving must not be destroyed under it
      UI.post({ if (!context.isFinishing) openChats(context) }, 50)
      return
    }
    while (stack.size() > 2) stack.destroy(1)
    nav.navigateBack()
  }

  /**
   * Opens a section, optionally with [under] between it and what is below: a note from a link sits over Notes, so Back goes
   * there. A tab sits right over the chat list (whatever else was open goes) and fades in; a page goes over the tab on
   * screen, or takes the place of the pages that were open over Chats.
   */
  @JvmStatic
  @JvmOverloads
  fun openSection(context: BaseActivity, c: ViewController<*>, under: ViewController<*>? = null) {
    val nav: NavigationController = context.navigation()
    val tab = isTabScreen(c)
    c.setSuslikTopLevel(tab)
    val top = nav.currentStackItem
    if (nav.isEmpty || nav.stack.size() <= 1 || (!tab && top != null && top.isSuslikTopLevel)) {
      nav.navigateTo(c)
    } else {
      nav.setControllerAnimated(c, true, true)
    }
    if (under != null) c.postOnAnimationExecute { if (!c.isDestroyed && nav.stack.indexOf(c) > 0) nav.stack.insertBack(under) }
  }

  /** Whether [c] is one of the tabs' own screens (an agent's page is the same class as the Agents tab, and is not). */
  private fun isTabScreen(c: ViewController<*>): Boolean = when (c) {
    is MainController, is SusMoreController -> true
    is SusAgentsController -> c.isTabPage
    else -> c.id == R.id.controller_suslikInbox
  }

  /** The tab that [screen] is. */
  @JvmStatic fun activeTab(screen: ViewController<*>): Int = when (screen) {
    is MainController -> R.id.btn_suslikChats
    is SusMoreController -> R.id.btn_suslikMore
    is SusAgentsController -> R.id.btn_suslikAgents
    else -> R.id.btn_suslikInbox
  }

  /** The section on screen: the screen itself, or the section it was opened from. */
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

  /** Screens that are not ours to mark: Inbox and Settings by id, Meetings / People by their package, Memory's pages. */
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
    else -> null
  }

  // ---------------------------------------------------------------- what the bar and More show

  /** The Inbox as last counted. */
  @JvmStatic
  var inbox: InboxNeeds.Counts = InboxNeeds.NONE
    private set

  /** A section's counter: how many Inbox items wait for the owner, Memory's "!" (Telegram X's failed-message mark) when it needs its owner. */
  @JvmStatic
  fun unreadCount(id: Int): Int = when (id) {
    R.id.btn_suslikInbox -> inbox.needs
    R.id.btn_suslikMemory -> if (me.jagajaga.suslik.memory.SusMemoryBadge.isOn) org.thunderdog.challegram.telegram.Tdlib.CHAT_FAILED else 0
    else -> 0
  }

  /** What a section says to TalkBack (and the emulator checks' UI dump): Memory says why it has its mark. */
  @JvmStatic
  fun describe(id: Int, title: CharSequence?): CharSequence? = when {
    id == R.id.btn_suslikInbox && inbox.needs > 0 -> title.toString() + ", " + inbox.needs + " waiting"
    id == R.id.btn_suslikMemory && me.jagajaga.suslik.memory.SusMemoryBadge.isOn ->
      title.toString() + ". " + me.jagajaga.suslik.core.MemoryHome.badgeText(me.jagajaga.suslik.memory.SusMemoryBadge.needs())
    else -> title
  }

  private val listeners = ArrayList<() -> Unit>()

  /** Runs on the main thread when a count, Memory's mark or the account's name changes. */
  @JvmStatic fun listen(l: () -> Unit) { listeners.add(l) }
  @JvmStatic fun unlisten(l: () -> Unit) { listeners.remove(l) }
  private fun changed() = listeners.toList().forEach { it() }

  init {
    me.jagajaga.suslik.memory.SusMemoryBadge.listen { changed() }
    // An item came or was read somewhere: the badge follows at once.
    MainScope().launch { me.jagajaga.suslik.inbox.SusInbox.changed.drop(1).collect { refreshInbox() } }
  }

  /** The app shows, or a tab does: counts the Inbox again and looks at Memory (at most once a minute). */
  @JvmStatic
  fun refresh(context: BaseActivity) = SusEngine.onSignInPublished {
    UI.post {
      refreshInbox()
      if (!context.isDestroyed) me.jagajaga.suslik.memory.SusMemoryBadge.refresh(context, context.currentTdlib())
    }
  }

  private fun refreshInbox() = SusApi.call("GET", "/api/v1/inbox", null) { json, _ ->
    val n = json?.let { InboxNeeds.count(it, SusEngine.waitingRequests()) } ?: return@call
    UI.post { setInbox(n) }
  }

  /** The Inbox page counts what it shows: the bar follows it at once. */
  fun setInbox(n: InboxNeeds.Counts) {
    if (n == inbox) return
    inbox = n
    changed()
  }

  /** The account line on More: the server username (fetched once, then remembered). */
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
        UI.post { changed() }
      }
    }
    return known.orEmpty()
  }

  private var fetching = false

  /** Signed out: forget the account line and the counts. */
  @JvmStatic
  fun clear(context: Context) {
    context.getSharedPreferences("suslik_drawer", Context.MODE_PRIVATE).edit().clear().apply()
    UI.post {
      inbox = InboxNeeds.NONE
      changed()
    }
  }
}
