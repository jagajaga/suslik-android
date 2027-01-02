/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import me.jagajaga.suslik.core.InboxNeeds
import me.jagajaga.suslik.core.MoreText
import me.jagajaga.suslik.core.TdFactory
import me.jagajaga.suslik.core.When
import me.jagajaga.suslik.favourites.Favourite
import me.jagajaga.suslik.graphs.askInNewChat
import me.jagajaga.suslik.graphs.openSusLink
import me.jagajaga.suslik.meetings.MeetingData
import me.jagajaga.suslik.memory.SusMemoryBadge
import me.jagajaga.suslik.people.PeopleData
import me.jagajaga.suslik.people.PeopleList
import me.jagajaga.suslik.people.PersonEntry
import me.jagajaga.suslik.people.SusPeople
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.ui.glass.Expressive
import me.jagajaga.suslik.ui.glass.ExpressiveHeading
import me.jagajaga.suslik.ui.glass.ExpressiveOwner
import me.jagajaga.suslik.ui.glass.ExpressiveRoundButton
import me.jagajaga.suslik.ui.glass.ExpressiveRow
import me.jagajaga.suslik.ui.glass.ExpressiveShell
import me.jagajaga.suslik.ui.glass.ExpressiveTile
import me.jagajaga.suslik.ui.glass.LookRow
import me.jagajaga.suslik.ui.glass.Symbols
import org.thunderdog.challegram.BaseActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.BackHeaderButton
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.telegram.TdlibUi
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.theme.ThemeManager
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.unsorted.Passcode
import org.thunderdog.challegram.v.CustomRecyclerView
import tgx.td.MessageId

/**
 * More, the fourth tab: everything that is not Chats, Inbox or Agents. A greeting with what waits, six tiles (Memory with
 * its "needs you" mark, Meetings, People, Notes, Graphs, Files), the newest favourites, meetings and people, and at the
 * end the account, night mode and the lock. What it shows of a section is the phone's own copy first, then the server's.
 */
class SusMoreController(context: Context, tdlib: Tdlib) : SusList(context, tdlib), SusSection {
  override val sectionId get() = R.id.btn_suslikMore
  override fun getId(): Int = R.id.controller_suslikMore
  override fun getName(): CharSequence = "More"
  override fun getBackButton(): Int = BackHeaderButton.TYPE_NONE

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
  private var favourites: List<Favourite>? = null
  private var meetings: List<MeetingData.Recording>? = null
  private var people: PeopleList? = null
  private var header: Header? = null
  private val onCounts: () -> Unit = { header?.update(); rebuild() }

  // ---------------------------------------------------------------- header

  @SuppressLint("ViewConstructor")
  private inner class Header : FrameLayout(context()) {
    private val picture = ExpressiveOwner(context, { 42f }, "Your account")
    private val settings = ExpressiveRoundButton(context, Symbols.SETTINGS, "Settings")
    private var title = ""
    private var line = ""

    init {
      setWillNotDraw(false)
      layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Expressive.dp(56f).toInt(), Gravity.TOP)
      addView(picture, LayoutParams(Expressive.dp(48f).toInt(), Expressive.dp(48f).toInt(), Gravity.CENTER_VERTICAL or Gravity.START).also { it.marginStart = Expressive.dp(9f).toInt() })
      addView(settings, LayoutParams(Expressive.dp(48f).toInt(), Expressive.dp(48f).toInt(), Gravity.CENTER_VERTICAL or Gravity.END).also { it.marginEnd = Expressive.dp(7f).toInt() })
      picture.id = R.id.btn_suslikAccount
      settings.id = R.id.btn_settings
      for (v in listOf(picture, settings)) v.setOnClickListener { section(R.id.btn_settings) }
      update()
    }

    fun update() {
      picture.update()
      title = MoreText.greeting(java.time.LocalTime.now().hour)
      line = InboxNeeds.text(SusDrawer.inbox.needs) ?: "Nothing needs you now"
      contentDescription = "$title. $line"
      invalidate()
    }

    override fun onDraw(c: android.graphics.Canvas) {
      val r = Expressive.roles()
      val a = Expressive.dp(12f + 42f + 10f); val b = Expressive.dp(10f + 38f + 8f)
      val rtl = org.thunderdog.challegram.core.Lang.rtl()
      val left = if (rtl) b else a; val right = width - if (rtl) a else b
      ExpressiveShell.line(c, title, left, right, Expressive.dp(26f), 18f, ExpressiveShell.Weight.MEDIUM, r.onSurface)
      ExpressiveShell.line(c, line, left, right, Expressive.dp(44f), 13f, ExpressiveShell.Weight.REGULAR, r.onSurfaceVariant)
    }
  }

  override fun getCustomHeaderCell(): View = header ?: Header().also { h ->
    header = h
    addThemeInvalidateListener(h)
    for (i in 0 until h.childCount) addThemeInvalidateListener(h.getChildAt(i))
  }

  // ---------------------------------------------------------------- rows

  private class Tile(val id: Int, val tone: Expressive.Tone, val shape: Expressive.Shape, val symbol: Int, val title: String)

  private val tiles = listOf(
    // feature: memory.page
    Tile(R.id.btn_suslikMemory, Expressive.Tone.VIOLET, Expressive.Shape.FLOWER, Symbols.PSYCHOLOGY, me.jagajaga.suslik.core.MemoryPage.title()),
    Tile(R.id.btn_suslikMeetings, Expressive.Tone.SKY, Expressive.Shape.COOKIE, Symbols.GRAPHIC_EQ, SusStrings.get(SusStrings.MEETINGS)),
    Tile(R.id.btn_suslikPeople, Expressive.Tone.ROSE, Expressive.Shape.CLOVER, Symbols.GROUP, SusStrings.get(SusStrings.PEOPLE)),
    Tile(R.id.btn_suslikNotes, Expressive.Tone.AMBER, Expressive.Shape.SIX, Symbols.DESCRIPTION, SusStrings.get(SusStrings.NOTES)),
    // feature: graphs
    Tile(R.id.btn_suslikGraphs, Expressive.Tone.TEAL, Expressive.Shape.SUN, Symbols.BUBBLE_CHART, "Graphs"),
    Tile(R.id.btn_suslikFiles, Expressive.Tone.LEAF, Expressive.Shape.SOFT, Symbols.FOLDER, "Files"),
  )

  private fun lineOf(id: Int): String = when (id) {
    R.id.btn_suslikMemory -> if (SusMemoryBadge.isOn) "Needs you" else "What I know"
    R.id.btn_suslikMeetings -> MoreText.count(meetings?.size, "recorded", "recorded") ?: "Recordings"
    R.id.btn_suslikPeople -> MoreText.count(people?.people?.size, "person", "people") ?: "Who you meet"
    R.id.btn_suslikNotes -> "Your notes"
    R.id.btn_suslikGraphs -> "Your circles"
    else -> "From every chat"
  }

  private class Heading(val title: String, val action: String?)
  /** [icon] null: [chatId]'s own picture. */
  private class Row(val title: String, val line: String, val end: ExpressiveRow.End?, val icon: Triple<Int, Expressive.Tone, Expressive.Shape>?, val chatId: Long,
                    val first: Boolean, val last: Boolean, val onEnd: (() -> Unit)?, val open: () -> Unit)

  private class Draft(val title: String, val line: String, val end: ExpressiveRow.End?, val icon: Triple<Int, Expressive.Tone, Expressive.Shape>?, val chatId: Long = 0L,
                      val onEnd: (() -> Unit)? = null, val open: () -> Unit)

  private fun MutableList<ListItem>.group(title: String, rows: List<Draft>, action: Int = 0, look: Boolean = false) {
    if (rows.isEmpty()) return
    add(ListItem(ListItem.TYPE_CUSTOM - HEADING, if (action != 0) action else R.id.btn_suslikMoreHeading).setData(Heading(title, if (action != 0) "All" else null)))
    if (look) add(ListItem(ListItem.TYPE_CUSTOM - LOOK, R.id.btn_suslikMoreLook))
    rows.forEachIndexed { i, r ->
      add(ListItem(ListItem.TYPE_CUSTOM - ROW, R.id.btn_suslikMoreRow).setData(Row(r.title, r.line, r.end, r.icon, r.chatId, i == 0 && !look, i == rows.size - 1, r.onEnd, r.open)))
    }
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_CUSTOM - TILES, R.id.btn_suslikMoreTiles))
    val stars = favourites
    if (stars != null) group(SusStrings.get(SusStrings.FAVOURITES), if (stars.isEmpty()) listOf(
      Draft("No favourites yet", "Star a message to keep it here", null, Triple(Symbols.STAR, Expressive.Tone.AMBER, Expressive.Shape.SUN)) { section(R.id.btn_suslikFavourites) }
    ) else stars.take(SHOWN).map { f ->
      Draft(f.preview.ifEmpty { f.chatTitle }, f.chatTitle, ExpressiveRow.End.Mark(Symbols.STAR), null, f.chatId) { openFavourite(f) }
    }, if (stars.isEmpty()) 0 else R.id.btn_suslikFavourites)
    else group(SusStrings.get(SusStrings.FAVOURITES), listOf(
      Draft(SusStrings.get(SusStrings.FAVOURITES), "The messages you starred", null, Triple(Symbols.STAR, Expressive.Tone.AMBER, Expressive.Shape.SUN)) { section(R.id.btn_suslikFavourites) }))
    group("Recent meetings", meetings.orEmpty().filter { it.done }.sortedByDescending { it.sortKey }.take(SHOWN).map { m ->
      val at = m.start ?: m.received
      Draft(m.title ?: m.filename.substringBeforeLast('.'), at?.let { When.`when`(it / 1000L) }.orEmpty(),
        MoreText.length(m.duration)?.let { ExpressiveRow.End.Note(it) },
        Triple(Symbols.EVENT, TONES[Math.floorMod(m.id.hashCode(), TONES.size)], Expressive.shapeOf(m.id.hashCode().toLong()))) {
        openSusLink("suslik://meeting/" + SusApi.q(m.id))
      }
    })
    group("People you met", people?.people.orEmpty().filter { it.lastSeen != null }.sortedByDescending { it.lastSeen }.take(SHOWN).map { p -> person(p) })
    group("This app", buildList {
      val name = SusDrawer.accountName(context())
      add(Draft("Account", if (name.isEmpty()) "Settings and sign-in" else "Signed in as $name", null, Triple(Symbols.PERSON, Expressive.Tone.LEAF, Expressive.Shape.COOKIE)) { section(R.id.btn_settings) })
      val dark = Theme.isDark()
      add(Draft("Night mode", if (dark) "On" else "Off", ExpressiveRow.End.Mark(if (dark) Symbols.DARK_MODE else Symbols.LIGHT_MODE),
        Triple(Symbols.BEDTIME, Expressive.Tone.VIOLET, Expressive.Shape.SIX)) { ThemeManager.instance().toggleNightMode() })
      // feature: chats.tidy_now
      if (SusChatOrganiser.view().canTidy()) add(Draft("Tidy chats now", "Finds chats to archive", null, Triple(Symbols.ARCHIVE, Expressive.Tone.TEAL, Expressive.Shape.CLOVER)) { SusChatOrganiser.tidyNow(this@SusMoreController) })
      if (Passcode.instance().isEnabled) add(Draft("Lock the app", "Asks for your passcode", null, Triple(Symbols.LOCK, Expressive.Tone.ROSE, Expressive.Shape.SOFT)) { lock() })
    }, look = true)
  }

  private fun person(p: PersonEntry) = Draft(p.name, MoreText.met(When.day(p.lastSeen)), ExpressiveRow.End.Action("Write"),
    Triple(Symbols.PERSON, TONES[Math.floorMod(p.id.hashCode(), TONES.size)], Expressive.shapeOf(p.id.hashCode().toLong())),
    onEnd = { askInNewChat("Write to ${p.name}: ") }) { SusPeople.openPerson(context(), p.id) }

  private fun openFavourite(f: Favourite) =
    tdlib.ui().openChat(this, f.chatId, TdlibUi.ChatOpenParameters().keepStack().highlightMessage(MessageId(f.chatId, TdFactory.toTdMessageId(f.messageId))))

  /** As Telegram X's lock button in a header: now, unless the app locks by itself each time it is left. */
  private fun lock() {
    if (Passcode.instance().autolockMode == Passcode.AUTOLOCK_MODE_INSTANT) {
      UI.showToast(R.string.AutoLockInstantWarn, android.widget.Toast.LENGTH_SHORT)
      return
    }
    if (!Passcode.instance().isLocked) Passcode.instance().toggleLock()
    (context() as? BaseActivity)?.checkPasscode(true)
  }

  private fun section(id: Int) {
    val activity = context() as? BaseActivity ?: return
    if (!activity.navigation().isAnimating) SusDrawer.onClick(activity, id)
  }

  /** Two tiles in a row, 6 dp between them; the list keeps them from the sides. */
  @SuppressLint("ViewConstructor")
  private inner class Tiles : ViewGroup(context()) {
    private val buttons = tiles.map { t -> ExpressiveTile(context, t.tone, t.shape, t.symbol, t.title).also { v ->
      v.id = t.id
      v.setOnClickListener { section(t.id) }
      addView(v)
      addThemeInvalidateListener(v)
    } }

    fun update() = tiles.forEachIndexed { i, t ->
      val line = lineOf(t.id)
      val needs = t.id == R.id.btn_suslikMemory && SusMemoryBadge.isOn
      buttons[i].set(line, needs, if (needs) SusDrawer.describe(t.id, t.title) else null)
    }

    private val gap = Expressive.dp(6f).toInt()
    private val side = 0 // the list's own margin
    private val high = Expressive.dp(ExpressiveTile.HEIGHT).toInt()

    override fun onMeasure(w: Int, h: Int) {
      val width = MeasureSpec.getSize(w)
      val one = MeasureSpec.makeMeasureSpec((width - side * 2 - gap) / 2, MeasureSpec.EXACTLY)
      buttons.forEach { it.measure(one, MeasureSpec.makeMeasureSpec(high, MeasureSpec.EXACTLY)) }
      val rows = (buttons.size + 1) / 2
      setMeasuredDimension(width, rows * high + (rows - 1) * gap + Expressive.dp(6f).toInt())
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = buttons.forEachIndexed { i, v ->
      val right = (i % 2 == 1) != org.thunderdog.challegram.core.Lang.rtl()
      val x = if (right) width - side - v.measuredWidth else side
      val y = Expressive.dp(6f).toInt() + i / 2 * (high + gap)
      v.layout(x, y, x + v.measuredWidth, y + high)
    }
  }

  override fun createRow(type: Int): View = when (type) {
    TILES -> Tiles()
    LOOK -> LookRow(context()).also { it.background = ExpressiveShell.rowBackground(true, false); addThemeInvalidateListener(it) }
    HEADING -> ExpressiveHeading(context()).also { addThemeInvalidateListener(it) }
    else -> ExpressiveRow(context()).also { addThemeInvalidateListener(it) }
  }.also { it.layoutParams = androidx.recyclerview.widget.RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (type == LOOK) Expressive.dp(Expressive.ROW_HEIGHT).toInt() else ViewGroup.LayoutParams.WRAP_CONTENT) }

  override fun bindRow(item: ListItem, view: View) {
    when (view) {
      is Tiles -> view.update()
      is ExpressiveHeading -> {
        val h = item.data as Heading
        view.set(h.title, h.action)
        view.setOnClickListener(if (h.action != null) View.OnClickListener { section(item.id) } else null)
        view.isClickable = h.action != null
      }
      is ExpressiveRow -> {
        val r = item.data as Row
        view.id = item.id
        view.set(r.title, r.line, r.end, r.first, r.last)
        if (r.icon != null) view.symbol(r.icon.first, r.icon.second, r.icon.third) else view.chat(tdlib, r.chatId)
        view.onEnd = r.onEnd
        view.setOnClickListener { r.open() }
      }
    }
  }

  override fun onClick(v: View) {}

  // ---------------------------------------------------------------- what it knows

  override fun onCreateView(context: Context, recyclerView: CustomRecyclerView) {
    MeetingData.cached(MEETINGS)?.let { meetings = MeetingData.parseList(it.first) }
    people = PeopleData.cachedList(context)?.first
    super.onCreateView(context, recyclerView)
    SusDrawer.listen(onCounts)
    SusChatOrganiser.install()
    SusChatOrganiser.addListener(onCounts)
    load()
  }

  private var focusedOnce = false

  override fun onFocus() {
    super.onFocus()
    header?.update()
    if (focusedOnce) load()
    focusedOnce = true
  }

  override fun onThemeChanged(oldTheme: org.thunderdog.challegram.theme.ThemeDelegate, newTheme: org.thunderdog.challegram.theme.ThemeDelegate) {
    super.onThemeChanged(oldTheme, newTheme)
    rebuild() // night mode's row
  }

  /** Each part comes by itself; one that fails stays as the phone last knew it. */
  private fun load() {
    api("GET", "/api/v1/favourites") { j ->
      val a = j.getJSONArray("favourites")
      favourites = (0 until a.length()).map { Favourite.parse(a.getJSONObject(it)) }
      rebuild()
    }
    MeetingData.get(MEETINGS) { json, _ ->
      if (json != null && !isDestroyed) {
        meetings = MeetingData.parseList(json)
        rebuild()
      }
    }
    scope.launch {
      runCatching { PeopleData.list(context()) }.getOrNull()?.let {
        people = it
        rebuild()
      }
    }
  }

  override fun destroy() {
    SusDrawer.unlisten(onCounts)
    SusChatOrganiser.removeListener(onCounts)
    scope.cancel()
    super.destroy()
  }

  private companion object {
    const val TILES = 0
    const val HEADING = 1
    const val ROW = 2
    const val LOOK = 3
    const val SHOWN = 3
    /** The Meetings page's own request, so that both share the phone's copy. */
    const val MEETINGS = "/v1/recordings?limit=500"
    val TONES = Expressive.Tone.entries
  }
}
