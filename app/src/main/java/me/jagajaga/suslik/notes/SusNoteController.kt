/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notes

import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import me.jagajaga.meetingsync.Prefs
import me.jagajaga.meetingsync.RemoteRecording
import me.jagajaga.meetingsync.ServerApi
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.tr
import me.jagajaga.suslik.ui.SusChipsView
import me.jagajaga.suslik.ui.SusLinks
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.data.PageBlock
import org.thunderdog.challegram.navigation.DoubleHeaderView
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.MoreDelegate
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.telegram.TdlibUi
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.InstantViewController
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.ui.SettingHolder
import org.thunderdog.challegram.ui.SettingsAdapter
import kotlin.concurrent.thread

/**
 * One note (design 11), drawn by Telegram X's Instant View: title, "Updated … · N meetings", chips to the person and
 * their last meeting (or the note's meeting), the note itself with [[wiki-links]] that open notes in place, and
 * "Linked from". The header has the note's folder under its title.
 */
class SusNoteController(context: Context, tdlib: Tdlib, private val note: Note) : InstantViewController(context, tdlib), MoreDelegate {
  private var meetings: List<RemoteRecording>? = null
  private var backlinkBlocks: Set<TdApi.PageBlock> = emptySet()
  private var headerCell: DoubleHeaderView? = null

  init {
    if (note.personId != null && SusDemo.isActive) meetings = NotesDemo.personMeetings(note.personId)
    val url = NotePage.uri(note.path)
    val preview = TdApi.LinkPreview(url, url, note.title, note.title, TdApi.FormattedText("", arrayOf()), "",
      TdApi.LinkPreviewTypeArticle(null), false, false, false, true, false, 2)
    setArguments(Args(preview, page(), null))
    if (note.personId != null && !SusDemo.isActive) loadMeetings(note.personId)
  }

  private fun meta(): String = listOfNotNull(
    if (note.mtime > 0) tr("Updated ", "Изменено ") + NotesList.day(note.mtime) else null,
    meetings?.size?.takeIf { it > 0 }?.let { n -> if (n == 1) tr("1 meeting", "1 встреча") else tr("$n meetings", "встреч: $n") },
  ).joinToString(" · ")

  private fun page(): TdApi.WebPageInstantView {
    val iv = NotePage.build(note, meta())
    if (note.backlinks.isEmpty()) return iv
    val back = NotePage.backlinks(note.backlinks)
    backlinkBlocks = back.toSet()
    return TdApi.WebPageInstantView(iv.blocks + back, 0, iv.version, false, true, null)
  }

  private fun chips(): List<Pair<SusChipsView.Chip, SusLink>> = buildList {
    note.personId?.let { add(SusChipsView.Chip(R.drawable.baseline_person_24, tr("Person page", "Человек")) to SusLink.person(it)) }
    meetings?.maxByOrNull { it.meetingStart ?: "" }?.let { add(SusChipsView.Chip(R.drawable.baseline_graphic_eq_24, tr("Last meeting", "Последняя встреча")) to SusLink.meeting(it.id)) }
    if (note.personId == null) note.meetingId?.let { add(SusChipsView.Chip(R.drawable.baseline_graphic_eq_24, tr("Meeting", "Встреча")) to SusLink.meeting(it)) }
  }

  /** The person's meetings (Meeting Sync, through the gateway): the count and the "Last meeting" chip. */
  private fun loadMeetings(personId: String) {
    if (SusDemo.isActive) {
      meetings = NotesDemo.personMeetings(personId)
      return
    }
    val app = context.applicationContext
    thread(name = "suslik-note-meetings", isDaemon = true) {
      val list = runCatching { Prefs(app).let { ServerApi(it.server, it.token) }.recent(limit = 500, person = personId).filter { it.done } }.getOrNull()
        ?: return@thread
      UI.post {
        if (isDestroyed || list.isEmpty()) return@post
        meetings = list
        replacePage(page())
        headerCell?.setSubtitle(subtitle())
      }
    }
  }

  override fun getId(): Int = R.id.controller_suslikNote
  override fun getName(): CharSequence = note.title
  override fun isLocalPage(): Boolean = true

  // The page looks like every other screen: the theme's header, not Instant View's own.
  // With liquid glass: the frosted bar's colours (the page scrolls under it), as every list page.
  override fun getHeaderColorId(): Int = if (isSuslikGlassBar) ColorId.filling else ColorId.headerBackground
  override fun getHeaderIconColorId(): Int = if (isSuslikGlassBar) ColorId.icon else ColorId.headerIcon
  override fun getHeaderTextColorId(): Int = if (isSuslikGlassBar) ColorId.text else ColorId.headerText

  private fun subtitle(): String = note.folder.ifEmpty { tr("Notes", "Заметки") }

  override fun getCustomHeaderCell(): View = headerCell ?: DoubleHeaderView(context()).also {
    it.setThemedTextColor(this)
    it.initWithMargin(Screen.dp(49f) * 2, true)
    it.setTitle(note.title)
    it.setSubtitle(subtitle())
    headerCell = it
  }

  override fun getMenuId(): Int = R.id.menu_suslikNote

  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {
    if (id == R.id.menu_suslikNote) {
      header.addSearchButton(menu, this)
      header.addMoreButton(menu, this)
    } else {
      super.fillMenuItems(id, header, menu)
    }
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    when (id) {
      R.id.menu_btn_search -> {
        // Search the vault: the Notes page, searching.
        val c = SusNotesController(context(), tdlib)
        c.addOneShotFocusListener { c.startSearch() }
        navigateTo(c)
      }
      R.id.menu_btn_more -> showMore(intArrayOf(R.id.btn_suslikNoteShare, R.id.btn_suslikNoteCopyLink),
        arrayOf(tr("Share", "Поделиться"), tr("Copy link", "Копировать ссылку")), 0)
      else -> super.onMenuItemPressed(id, view)
    }
  }

  override fun onMoreItemPressed(id: Int) {
    val link = NotePage.uri(note.path)
    when (id) {
      R.id.btn_suslikNoteCopyLink -> UI.copyText(link, R.string.CopiedLink)
      R.id.btn_suslikNoteShare -> runCatching {
        context().startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
          .putExtra(Intent.EXTRA_SUBJECT, note.title).putExtra(Intent.EXTRA_TEXT, note.title + "\n" + link), note.title))
      }
    }
  }

  /** Links inside the note: other notes open over this one, other suslik:// links go where they point, the rest as usual. */
  override fun onUrlClick(view: View, url: String, promptUser: Boolean, openParameters: TdlibUi.UrlOpenParameters): Boolean {
    val link = SusLink.parse(url) ?: return super.onUrlClick(view, url, promptUser, openParameters)
    if (link.kind == SusLink.Kind.NOTE && link.id != null) {
      SusNotes.openFrom(this, link.id)
    } else {
      (context() as? MainActivity)?.let { SusLinks.route(it, link) }
    }
    return true
  }

  override fun onCreateAdapter(): SettingsAdapter = object : SettingsAdapter(this) {
    override fun initCustom(parent: ViewGroup): SettingHolder = SettingHolder(SusChipsView(parent.context))
    override fun setCustom(item: ListItem, holder: SettingHolder, position: Int) {
      @Suppress("UNCHECKED_CAST") val list = item.data as List<Pair<SusChipsView.Chip, SusLink>>
      val view = holder.itemView as SusChipsView
      view.chips = list.map { it.first }
      view.onChip = { i -> (context() as? MainActivity)?.let { SusLinks.route(it, list[i].second) } }
    }
  }

  override fun onBuildItems(items: MutableList<ListItem>) {
    fun original(item: ListItem) = (item.data as? PageBlock)?.originalBlock
    val chips = chips()
    if (chips.isNotEmpty()) {
      val after = items.indexOfFirst { original(it) is TdApi.PageBlockAuthorDate }.takeIf { it >= 0 }
        ?: items.indexOfFirst { original(it) is TdApi.PageBlockTitle }
      items.add(after + 1, ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikNoteChips).setData(chips))
    }
    val firstBack = items.indexOfFirst { original(it) in backlinkBlocks }
    if (firstBack >= 0) {
      items.add(firstBack, ListItem(ListItem.TYPE_HEADER, 0, 0, tr("Linked from", "Ссылаются"), false).setTextColorId(ColorId.textNeutral))
    }
  }
}
