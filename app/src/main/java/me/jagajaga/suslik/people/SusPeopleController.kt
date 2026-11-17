/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.people

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.suslik.cache.SusSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.tr
import org.thunderdog.challegram.R
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.telegram.TdlibAccentColor
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.util.text.Highlight
import org.thunderdog.challegram.util.text.Letters
import org.thunderdog.challegram.util.text.TextColorSets
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.BetterChatView

/** Plurals and dates shared by the People screens. */
internal object PeopleText {
  fun meetings(n: Int) = tr(People.en(n, "meeting", "meetings"), People.ru(n, "встреча", "встречи", "встреч"))
  fun date(context: Context, iso: String): String {
    val ms = People.millis(iso) ?: return ""
    val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
    val sameYear = People.date(iso)?.first == year
    return android.text.format.DateFormat.format(android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(),
      if (sameYear) "MMMd" else "MMMdyyyy"), ms).toString()
  }
  fun personSubtitle(context: Context, p: PersonEntry) = People.subtitle(p, { date(context, it) }, ::meetings, tr("last", "последняя"))
  /** A section header on the list's filling, in the neutral accent. */
  fun filledHeader(view: android.widget.TextView, theme: org.thunderdog.challegram.navigation.ViewController<*>) {
    if (view.background == null) {
      org.thunderdog.challegram.support.ViewSupport.setThemedBackground(view, org.thunderdog.challegram.theme.ColorId.filling, theme)
    }
    // On a Deep glass card the title lies on the card like its rows (GlassPages.tagRow marks a row when it is laid out;
    // a title bound later kept its opaque filling: a pale square band over the card's rounded top, visual QA 2026-11-16).
    (view.background as? org.thunderdog.challegram.FillingDrawable)?.suslikClear = true
    // Telegram X registered the header for background_text: retarget that listener, or a theme change turns it grey.
    theme.addOrUpdateThemeTextColorListener(view, org.thunderdog.challegram.theme.ColorId.textNeutral)
    view.setTextColor(org.thunderdog.challegram.theme.Theme.getColor(org.thunderdog.challegram.theme.ColorId.textNeutral))
  }
  fun accent(tdlib: Tdlib, id: String, accent: Int?): TdlibAccentColor = if (accent != null) tdlib.accentColor(accent) else tdlib.accentColorForString(id)
}

/**
 * People (design 08): Telegram X's contact list look — "Voices to name" on top with its count, then everyone
 * named in a meeting under letter headers, rows with coloured initials, name and "N meetings · last <date>".
 * Search in the header looks through the list and the whole people registry (name, email, phone).
 */
// feature: people
class SusPeopleController(context: Context, tdlib: Tdlib) : SusList(context, tdlib), Menu {
  override fun getId(): Int = R.id.controller_suslikPeople
  override fun getName(): CharSequence = tr("People", "Люди")
  override fun getMenuId(): Int = R.id.menu_search
  override fun getSearchHint(): Int = R.string.Search

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var data: PeopleList? = null
  private var error: String? = null
  private var query = ""
  private var everyone: List<PersonEntry> = emptyList()
  private var searchJob: Job? = null

  private class Row(val person: PersonEntry)
  private class VoicesRow(val unknown: List<VoiceEntry>)

  override fun items(): List<ListItem> = buildList {
    val d = data
    if (d == null) {
      error?.let {
        add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
        add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, it, false))
      }
      return@buildList
    }
    if (query.isEmpty()) {
      if (d.unknown.isNotEmpty()) {
        add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikVoicesToName).setData(VoicesRow(d.unknown)))
        add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
        add(ListItem(ListItem.TYPE_SHADOW_TOP))
      }
      if (d.people.isEmpty()) {
        add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, tr("Nobody named yet. Name a voice in any recording and they appear here.",
          "Пока никого. Назовите голос в любой записи, и человек появится здесь."), false))
      }
      for ((letter, people) in People.sections(d.people)) {
        add(ListItem(ListItem.TYPE_HEADER, 0, 0, letter, false).setTextColorId(org.thunderdog.challegram.theme.ColorId.textNeutral))
        people.forEachIndexed { i, p ->
          if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
          add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikPeopleRow).setData(Row(p)))
        }
      }
      return@buildList
    }
    val local = d.people.filter { People.matches(it, query) }
    val more = everyone.filter { e -> local.none { it.name.equals(e.name, true) } }
    if (local.isEmpty() && more.isEmpty()) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, tr("Nobody found", "Никого не нашлось"), false))
    }
    fun rows(list: List<PersonEntry>) = list.forEachIndexed { i, p ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikPeopleRow).setData(Row(p)))
    }
    rows(local)
    if (more.isNotEmpty()) {
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, tr("Everyone", "Все"), false).setTextColorId(org.thunderdog.challegram.theme.ColorId.textNeutral))
      rows(more)
    }
  }

  override fun createRow(): View = BetterChatView(context(), tdlib).apply {
    layoutParams = RecyclerView.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(72f))
    Views.setClickable(this)
    RippleSupport.setSimpleWhiteBackground(this, this@SusPeopleController)
    setOnClickListener(this@SusPeopleController)
    attach()
  }

  override fun bindRow(item: ListItem, view: View) {
    val row = view as BetterChatView
    view.tag = item
    row.setTime(null)
    when (val d = item.data) {
      is VoicesRow -> {
        row.setTitleColorSet(TextColorSets.Regular.NEUTRAL)
        row.setAvatar(null, AvatarPlaceholder.Metadata(TdlibAccentColor(TdlibAccentColor.InternalId.PLACEHOLDER), null,
          R.drawable.baseline_graphic_eq_24, 0, org.thunderdog.challegram.theme.ColorId.textNeutral))
        row.setTitle(tr("Voices to name", "Голоса без имени"))
        // While voices are being named anywhere: that, instead of the count line.
        val naming = me.jagajaga.suslik.core.VoiceNaming.Words.peopleLine(SusNaming.store().running(), SusNaming.ru())
        row.setSubtitle(naming ?: People.voicesSummary(d.unknown,
          { tr(People.en(it, "unknown voice", "unknown voices"), People.ru(it, "неизвестный голос", "неизвестных голоса", "неизвестных голосов")) },
          { tr("$it suggested", "$it с подсказкой") }))
        row.setSuslikProgress(naming != null)
        row.setUnreadCount(d.unknown.size, false, false)
      }
      is Row -> {
        val p = d.person
        row.setTitleColorSet(TextColorSets.Regular.NORMAL)
        row.setSuslikProgress(false)
        row.setAvatar(null, AvatarPlaceholder.Metadata(PeopleText.accent(tdlib, p.id, p.accent), Letters(People.initials(p.name))))
        row.setTitle(p.name, if (query.isNotEmpty()) Highlight.valueOf(p.name, query) else null)
        row.setSubtitle(PeopleText.personSubtitle(context(), p))
        row.setUnreadCount(0, false, false)
        row.contentDescription = p.name + " · " + PeopleText.personSubtitle(context(), p) // the row is drawn: say what it is
      }
    }
  }

  override fun onCreateView(context: Context, recyclerView: CustomRecyclerView) {
    super.onCreateView(context, recyclerView)
    VoiceTaskEvents.add(voiceChanged)
    SusNaming.listen(namingChanged)
    SusNaming.adopt()
    load()
  }

  /** A naming moved a step: the "Voices to name" row says so. */
  private var namingRunning = false
  private val namingChanged: () -> Unit = {
    val now = SusNaming.store().anyRunning()
    if (!isDestroyed && (now || namingRunning)) rebuild()
    namingRunning = now
  }

  /** A voice was named or joined while this list is open (the naming sheet over it): refresh in place. */
  private val voiceChanged: () -> Unit = { if (!isDestroyed) load() }

  /** Letter headers sit on the list itself, like a contact list (design 08), not between shadows. */
  override fun bindHeader(item: ListItem, view: android.widget.TextView) = PeopleText.filledHeader(view, this)

  private var focusedOnce = false

  override fun onFocus() {
    super.onFocus()
    if (focusedOnce) load() // a voice named on its page moves from "to name" into the list
    focusedOnce = true
  }

  override fun destroy() {
    super.destroy()
    VoiceTaskEvents.remove(voiceChanged)
    SusNaming.unlisten(namingChanged)
    scope.cancel()
  }

  /** "Updating…" / "Couldn't update" over the saved list. */
  private val sync by lazy { SusSync(this, "people") } // made before the first load, which runs before the frame exists

  override fun onRoot(root: android.widget.FrameLayout) {
    sync.attach(root)
  }

  /** What the phone saved at once (no spinner over it), then the server's list in place. */
  private fun load() {
    var stale = false
    if (data == null) PeopleData.cachedList(context())?.let { (saved, old) ->
      data = saved
      stale = old
      android.util.Log.i("Suslik", "people: from cache, ${saved.people.size} people, ${saved.unknown.size} to name" + if (old) " (stale)" else "")
      rebuild()
    }
    if (data != null) sync.begin(stale)
    scope.launch {
      runCatching { PeopleData.list(context()) }
        .onSuccess { fresh ->
          error = null
          if (fresh != data) { data = fresh; rebuild() }
          sync.done()
        }
        .onFailure {
          if (it is kotlinx.coroutines.CancellationException) return@onFailure // the screen closed
          android.util.Log.w("Suslik", "people: list", it)
          val message = it.message ?: it.javaClass.simpleName
          if (data == null) { error = message; rebuild() } else sync.failed(message) { load() }
        }
    }
  }

  override fun onClick(v: View) {
    when (val d = (v.tag as? ListItem)?.data) {
      is VoicesRow -> navigateTo(SusVoicesController(context(), tdlib))
      is Row -> navigateTo(SusPersonController(context(), tdlib).setPerson(d.person.id))
    }
  }

  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {
    if (id == R.id.menu_search) header.addSearchButton(menu, this)
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    if (id == R.id.menu_btn_search) openSearchMode()
  }

  override fun onSearchInputChanged(query: String) {
    super.onSearchInputChanged(query)
    this.query = query.trim()
    everyone = emptyList()
    rebuild()
    searchJob?.cancel()
    val q = this.query
    if (q.length >= 2) searchJob = scope.launch {
      delay(300)
      everyone = runCatching { PeopleData.search(context(), q) }.getOrDefault(emptyList())
      if (q == this@SusPeopleController.query) rebuild()
    }
  }

  override fun onLeaveSearchMode() {
    super.onLeaveSearchMode()
    searchJob?.cancel()
    if (query.isNotEmpty()) {
      query = ""
      everyone = emptyList()
      rebuild()
    }
  }
}
