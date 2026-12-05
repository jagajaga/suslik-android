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
import me.jagajaga.suslik.ui.SusApi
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
 *
 * A document in the assistant's workspace is the same page with "Assistant workspace" in the folder's place and none
 * of the vault's parts (Linked from, the person and meeting chips); a file to download ([Note.isFile]) is its name, size
 * and an Open chip; one the workspace no longer has, the "File not found" page ([Note.gone]).
 */
class SusNoteController(context: Context, tdlib: Tdlib, private val note: Note) : InstantViewController(context, tdlib), MoreDelegate {
  private var meetings: List<RemoteRecording>? = null
  private var backlinkBlocks: Set<TdApi.PageBlock> = emptySet()
  private var headerCell: DoubleHeaderView? = null

  init {
    if (note.personId != null && SusDemo.isActive) meetings = NotesDemo.personMeetings(note.personId)
    val url = note.link.toUri()
    val preview = TdApi.LinkPreview(url, url, note.title, note.title, TdApi.FormattedText("", arrayOf()), "",
      TdApi.LinkPreviewTypeArticle(null), false, false, false, true, false, 2)
    setArguments(Args(preview, page(), null))
    if (note.personId != null && !SusDemo.isActive) loadMeetings(note.personId)
  }

  private fun meta(): String = if (note.isWorkspace) NotePage.workspaceMeta(note, NotesList.day(note.mtime)) else listOfNotNull(
    if (note.mtime > 0) "Updated " + NotesList.day(note.mtime) else null,
    meetings?.size?.takeIf { it > 0 }?.let { n -> if (n == 1) "1 meeting" else "$n meetings" },
  ).joinToString(" · ")

  private fun page(): TdApi.WebPageInstantView {
    val iv = NotePage.build(note, meta())
    if (note.backlinks.isEmpty() || note.isWorkspace) return iv
    val back = NotePage.backlinks(note.backlinks)
    backlinkBlocks = back.toSet()
    return TdApi.WebPageInstantView(iv.blocks + back, 0, iv.version, false, true, null)
  }

  private fun chips(): List<Pair<SusChipsView.Chip, () -> Unit>> = buildList {
    if (note.isWorkspace) {
      if (note.isFile) add(SusChipsView.Chip(R.drawable.baseline_file_download_24, "Open") to ::openFile)
      return@buildList
    }
    fun go(link: SusLink): () -> Unit = { (context() as? MainActivity)?.let { SusLinks.route(it, link) } }
    note.personId?.let { add(SusChipsView.Chip(R.drawable.baseline_person_24, "Person page") to go(SusLink.person(it))) }
    meetings?.maxByOrNull { it.meetingStart ?: "" }?.let { add(SusChipsView.Chip(R.drawable.baseline_graphic_eq_24, "Last meeting") to go(SusLink.meeting(it.id))) }
    if (note.personId == null) note.meetingId?.let { add(SusChipsView.Chip(R.drawable.baseline_graphic_eq_24, "Meeting") to go(SusLink.meeting(it))) }
  }

  private var fetching = false

  /** A workspace file: downloaded from the gateway, then "Open with…" as a chat's file opens. */
  // feature: notes
  private fun openFile() {
    if (fetching) return
    fetching = true
    val dest = java.io.File(context().cacheDir, "workspace/" + note.name.replace('/', '_'))
    SusApi.fetch("/api/v1/notes/workspace/file?path=" + SusApi.q(note.path), dest) { file, err ->
      UI.post {
        fetching = false
        if (isDestroyed) return@post
        if (file == null) {
          val text = when (val f = err?.let { NoteFailure.of(note.path, true, it) }) {
            is NoteFailure.Gone -> Note.goneText(f.path)
            is NoteFailure.Message -> f.text
            null -> "?"
          }
          UI.showToast(text, android.widget.Toast.LENGTH_LONG)
          return@post
        }
        android.util.Log.i("Suslik", "workspace file opened: ${file.length()} bytes")
        me.jagajaga.suslik.ui.SusShare.openWith(this, file, note.name, note.contentType.substringBefore(';').trim())
      }
    }
  }

  /** A markdown note or workspace document (not a file to download, nor a page that is gone) can go to another app. */
  private fun canOpenIn(): Boolean = !note.isFile && !note.isGone && note.markdown.isNotEmpty()

  /**
   * "Open in…": the note as a read-only .md copy (only read permission is granted) through the app's FileProvider, to
   * an app that opens markdown (Obsidian, an editor), or any text viewer when none does. Edits there stay in that app.
   */
  // feature: notes
  private fun openIn() {
    val dir = java.io.File(context().cacheDir, "notes-open").apply { mkdirs() }
    val file = java.io.File(dir, Note.openInName(note))
    runCatching { file.writeText(note.markdown) }.onFailure {
      UI.showToast(me.jagajaga.suslik.core.PlainReason.of(it), android.widget.Toast.LENGTH_LONG)
      return
    }
    me.jagajaga.suslik.ui.SusShare.openWith(this, file, file.name, "text/markdown", "text/plain")
  }

  /** The person's meetings (Meeting Sync, through the gateway): the count and the "Last meeting" chip. */
  private fun loadMeetings(personId: String) {
    if (SusDemo.isActive) {
      meetings = NotesDemo.personMeetings(personId)
      return
    }
    val app = context.applicationContext
    thread(name = "suslik-note-meetings", isDaemon = true) {
      val list = runCatching { Prefs(app).let { ServerApi(it.server, it.token, ServerApi.screenReads) }.recent(limit = 500, person = personId).filter { it.done } }.getOrNull()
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

  private fun subtitle(): String = if (note.isWorkspace) "Assistant workspace" else note.folder.ifEmpty { "Notes" }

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
      R.id.menu_btn_more -> if (canOpenIn()) {
        showMore(intArrayOf(R.id.btn_suslikNoteOpenIn, R.id.btn_suslikNoteShare, R.id.btn_suslikNoteCopyLink),
          arrayOf("Open in…", "Share", "Copy link"), 0)
      } else {
        showMore(intArrayOf(R.id.btn_suslikNoteShare, R.id.btn_suslikNoteCopyLink), arrayOf("Share", "Copy link"), 0)
      }
      else -> super.onMenuItemPressed(id, view)
    }
  }

  override fun onMoreItemPressed(id: Int) {
    val link = note.link.toUri()
    when (id) {
      R.id.btn_suslikNoteCopyLink -> UI.copyText(link, R.string.CopiedLink)
      R.id.btn_suslikNoteOpenIn -> openIn()
      R.id.btn_suslikNoteShare -> runCatching {
        context().startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
          .putExtra(Intent.EXTRA_SUBJECT, note.title).putExtra(Intent.EXTRA_TEXT, note.title + "\n" + link), note.title))
      }
    }
  }

  /** Links inside the note: other notes open over this one, other suslik:// links go where they point, the rest as usual. */
  override fun onUrlClick(view: View, url: String, promptUser: Boolean, openParameters: TdlibUi.UrlOpenParameters): Boolean {
    val link = SusLink.parse(url) ?: return super.onUrlClick(view, url, promptUser, openParameters)
    if ((link.kind == SusLink.Kind.NOTE || link.kind == SusLink.Kind.WORKSPACE) && link.id != null) {
      SusNotes.openFrom(this, link)
    } else {
      (context() as? MainActivity)?.let { SusLinks.route(it, link) }
    }
    return true
  }

  override fun onCreateAdapter(): SettingsAdapter = object : SettingsAdapter(this) {
    override fun initCustom(parent: ViewGroup): SettingHolder = SettingHolder(SusChipsView(parent.context))
    override fun setCustom(item: ListItem, holder: SettingHolder, position: Int) {
      @Suppress("UNCHECKED_CAST") val list = item.data as List<Pair<SusChipsView.Chip, () -> Unit>>
      val view = holder.itemView as SusChipsView
      view.chips = list.map { it.first }
      view.onChip = { i -> list[i].second() }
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
      items.add(firstBack, ListItem(ListItem.TYPE_HEADER, 0, 0, "Linked from", false).setTextColorId(ColorId.textNeutral))
    }
  }
}
