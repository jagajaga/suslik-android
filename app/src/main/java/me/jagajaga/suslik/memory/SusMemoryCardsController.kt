/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.memory

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import me.jagajaga.suslik.core.MemoryCards
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.graphs.openSusLink
import me.jagajaga.suslik.notes.SusNotes
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.settings.addNote
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.ui.ListItem

/**
 * Memory ▸ What Suslik knows, three screens over one answer (GET /api/v1/graphs/cards, core [MemoryCards]): the subjects,
 * a subject's cards, a card. Each opens with the cards the screen before it had, draws the phone's copy first and asks
 * the server again.
 */
// feature: memory.cards
abstract class SusMemoryCardsPage(context: Context, tdlib: Tdlib, protected var all: MemoryCards.All?) : SusList(context, tdlib) {
  private var failure: String? = null

  /** The page's rows once there are cards. */
  protected abstract fun MutableList<ListItem>.rows(all: MemoryCards.All)

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val cards = all
    if (cards != null) rows(cards)
    else addNote(failure ?: "Loading…", if (failure != null) ColorId.textNegative else 0)
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    SusMemoryRows.bind(item, view)
  }

  override fun onReady() {
    getRecyclerView().itemAnimator = null
    cachedGet(MemoryCards.PATH) { text, problem ->
      val answer = text?.let { runCatching { MemoryCards.parse(it) }.getOrNull() }
      if (answer != null) all = answer else failure = problem ?: "Could not read the cards."
      rebuild()
    }
  }

  /** A card of rows that are all words, without icons. */
  protected fun MutableList<ListItem>.addWords(rows: List<ListItem>) = addCard(rows, ListItem.TYPE_SEPARATOR_FULL)

  protected fun payload(v: View): Any? = ((v.tag as? ListItem)?.data as? SusMemoryRows.Info)?.payload

  protected fun subjectIcon(id: String): Int = when (id) {
    "vehicles", "cars" -> R.drawable.baseline_directions_car_24
    "home", "homes" -> R.drawable.baseline_home_24
    "work", "jobs" -> R.drawable.baseline_work_24
    "health" -> R.drawable.baseline_monitor_heart_24
    "travel", "trips" -> R.drawable.baseline_flight_24
    "people", "family" -> R.drawable.baseline_group_24
    "friends" -> R.drawable.baseline_person_24
    "plans" -> R.drawable.deproko_baseline_flag_filled_24
    "money" -> R.drawable.baseline_credit_card_24
    "education" -> R.drawable.baseline_school_24
    else -> R.drawable.baseline_label_24
  }
}

/** The subjects, each with how many cards hold now and how many ended (the link memory/cards opens it). */
// feature: memory.cards
class SusMemoryCardsController(context: Context, tdlib: Tdlib, all: MemoryCards.All? = null) : SusMemoryCardsPage(context, tdlib, all) {
  override fun getId(): Int = R.id.controller_suslikMemoryCards
  override fun getName(): CharSequence = MemoryCards.title()

  override fun MutableList<ListItem>.rows(all: MemoryCards.All) {
    if (all.subjects.isEmpty()) addNote(MemoryCards.none())
    addCard(all.subjects.map { s ->
      SusMemoryRows.row(R.id.btn_suslikMemoryCardSubject, subjectIcon(s.id), SusMemoryRows.Info(s.title, s.counts(), SusMemoryRows.PURPLE, payload = s))
    })
  }

  override fun onClick(v: View) {
    (payload(v) as? MemoryCards.Subject)?.let { navigateTo(SusMemorySubjectController(context(), tdlib, all, it)) }
  }
}

/** A subject's cards: what holds now, what ended, what is not his; searchable. */
// feature: memory.cards
class SusMemorySubjectController(context: Context, tdlib: Tdlib, all: MemoryCards.All?, private val opened: MemoryCards.Subject) :
  SusMemoryCardsPage(context, tdlib, all), Menu {
  override fun getId(): Int = R.id.controller_suslikMemorySubject
  override fun getName(): CharSequence = opened.title
  override fun getMenuId(): Int = R.id.menu_search
  override fun getSearchHint(): Int = R.string.Search

  private var query = ""

  override fun MutableList<ListItem>.rows(all: MemoryCards.All) {
    val subject = all.subject(opened.id) ?: opened
    var found = false
    for (status in MemoryCards.Status.values()) {
      val cards = subject.find(status, query)
      if (cards.isEmpty()) continue
      found = true
      addHeader(status.title)
      addWords(cards.map { c ->
        SusMemoryRows.row(R.id.btn_suslikMemoryCard, 0, SusMemoryRows.Info(c.name, c.summary(), 0, payload = c, end = c.doubt(), cut = 2))
      })
    }
    if (!found) addNote(if (query.isEmpty()) MemoryCards.none() else MemoryCards.notFound())
  }

  override fun onClick(v: View) {
    (payload(v) as? MemoryCards.Card)?.let { navigateTo(SusMemoryCardController(context(), tdlib, all, opened.id, it)) }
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

/** One card: its text in full, since, until, how sure, why, and the messages that show it, each opening its note. */
// feature: memory.cards
class SusMemoryCardController(context: Context, tdlib: Tdlib, all: MemoryCards.All?, private val subjectId: String, private val opened: MemoryCards.Card) :
  SusMemoryCardsPage(context, tdlib, all) {
  override fun getId(): Int = R.id.controller_suslikMemoryCard
  override fun getName(): CharSequence = opened.name

  override fun MutableList<ListItem>.rows(all: MemoryCards.All) {
    val c = all.subject(subjectId)?.card(opened.id) ?: opened
    // the header is one line and cuts a long name: the card says the whole of it first
    val top = ArrayList<ListItem>()
    if (c.name.length > HEADER_FITS || c.text.isEmpty()) top += SusMemoryRows.row(R.id.btn_suslikMemoryCardFact, 0, SusMemoryRows.Info(c.name, c.alsoCalled(), 0))
    if (c.text.isNotEmpty()) top += SusMemoryRows.row(R.id.btn_suslikMemoryCardFact, 0, SusMemoryRows.Info(c.text, if (top.isEmpty()) c.alsoCalled() else null, 0))
    addWords(top)
    val facts = listOf("Since" to c.since, "Until" to c.until, "How sure" to c.howSure().orEmpty(), "Why" to c.why).filter { it.second.isNotEmpty() }
    if (facts.isNotEmpty()) add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addWords(facts.map { SusMemoryRows.row(R.id.btn_suslikMemoryCardFact, 0, SusMemoryRows.Info(it.first, it.second, 0)) })
    if (c.quotes.isEmpty()) return
    addHeader(MemoryCards.messagesHeader())
    addWords(c.quotes.map { SusMemoryRows.row(R.id.btn_suslikMemoryCardQuote, 0, SusMemoryRows.Info(it.text, it.source(), 0, payload = it)) })
  }

  override fun onClick(v: View) {
    val link = (payload(v) as? MemoryCards.Quote)?.link ?: return
    val to = SusLink.parse(link) ?: return
    // over this card, so Back comes back to it
    if (to.kind == SusLink.Kind.NOTE) to.id?.let { SusNotes.openFrom(this, it) } else openSusLink(link)
  }

  companion object {
    /** The longest name the header shows whole on a narrow phone. */
    private const val HEADER_FITS = 24
  }
}
