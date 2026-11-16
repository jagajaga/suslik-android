/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.files

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import me.jagajaga.suslik.core.FileList
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.rowTime
import me.jagajaga.suslik.settings.tr
import me.jagajaga.suslik.ui.SusChipsView
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.loader.ImageFile
import org.thunderdog.challegram.mediaview.MediaViewController
import org.thunderdog.challegram.mediaview.data.MediaItem
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.navigation.SelectDelegate
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.telegram.TdlibUi
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Strings
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.BetterChatView
import tgx.td.MessageId
import java.util.TimeZone

/**
 * Files (owner, 2026-11-11: "all files on left menu — see all files from all chats; in each chat press on the header
 * and there see files from that chat"): every file of the owner's chats both ways (gateway GET /api/v1/files), newest
 * first, by day, with filter chips (All, Photos, Documents, Audio) and search. A row is the file (a photo's own
 * thumbnail, else its kind's icon), its size and chat, and when it was sent; a tap opens it as its bubble would (photos
 * and videos in the media viewer, everything else with the app chosen for it). A long press selects (owner, 2026-11-11:
 * "select multiple and share or zip"): taps toggle, the header shares the files, zips them, selects all, or shows the
 * one selected in its chat. A thumbnail that arrives redraws its own row only, and a reload with the same files redraws
 * nothing (owner: "each loading of the preview is refreshing the screen": every thumbnail rebuilt the whole list).
 * [chatId] 0 is every chat (side menu); else one chat's files (its header).
 */
// feature: files
class SusFilesController(context: Context, tdlib: Tdlib, private val chatId: Long = 0L, private val chatTitle: String = "") :
  SusList(context, tdlib), Menu, SelectDelegate, View.OnLongClickListener {
  override fun getId(): Int = R.id.controller_suslikFiles
  override fun getName(): CharSequence = if (chatId == 0L) tr("Files", "Файлы") else chatTitle.ifEmpty { tr("Files", "Файлы") }
  override fun getMenuId(): Int = R.id.menu_search
  override fun getSearchHint(): Int = R.string.Search

  private var entries: List<FileList.Entry>? = null
  /** The gateway's files for the current filter (null until loaded). */
  private var files: List<FileList.Entry>? = null
  /** Finished meetings as transcript rows (side menu Files only; null until loaded), with each one's length in seconds. */
  private var transcripts: List<FileList.Entry>? = null
  private val lengths = HashMap<String, Double>()
  private var chip = 0
  private var query = ""
  /** Photo bubbles fetched for thumbnails, by file id (null while asked). */
  private val thumbs = HashMap<String, TdApi.Message?>()
  private val selection = FileList.Selection()
  private var inChatButton: View? = null
  /** Demo/CI: whole-list rebuilds since the screen opened (thumbnails must not add to it). */
  private var rebuilds = 0

  private val chips = listOf(
    SusChipsView.Chip(0, tr("All", "Все")),
    SusChipsView.Chip(0, tr("Photos", "Фото")),
    SusChipsView.Chip(0, tr("Docs", "Документы")),
    SusChipsView.Chip(0, tr("Audio", "Аудио")),
  ) + if (chatId == 0L) listOf(SusChipsView.Chip(0, tr("Transcripts", "Расшифровки"))) else emptyList()

  override fun items(): List<ListItem> = buildList {
    if (chatId != 0L) add(ListItem(ListItem.TYPE_HEADER, 0, 0, tr("Files in this chat", "Файлы этого чата"), false).setTextColorId(ColorId.textNeutral))
    add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikFilesChips))
    val list = entries ?: return@buildList
    if (list.isEmpty()) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, if (query.isNotEmpty() || chip != 0) tr("Nothing found", "Ничего не найдено")
        else tr("No files yet. Photos, documents and voice notes from your chats show up here.", "Файлов пока нет. Здесь появятся фото, документы и голосовые из чатов."), false))
      return@buildList
    }
    for ((day, files) in FileList.byDay(list, TimeZone.getDefault())) {
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, dayTitle(day), false).setTextColorId(ColorId.textNeutral))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      files.forEachIndexed { i, f ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        add(ListItem(ListItem.TYPE_CHAT_BETTER, R.id.btn_suslikFileRow).setData(f))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
  }

  private fun dayTitle(day: String): String {
    val f = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT)
    val millis = runCatching { f.parse(day)!!.time }.getOrDefault(0L)
    return when {
      android.text.format.DateUtils.isToday(millis) -> tr("Today", "Сегодня")
      android.text.format.DateUtils.isToday(millis + 86_400_000L) -> tr("Yesterday", "Вчера")
      else -> android.text.format.DateFormat.format("EEEE, d MMMM", millis).toString().replaceFirstChar { it.uppercase() }
    }
  }

  override fun createRow(): View = SusChipsView(context()).apply {
    id = R.id.btn_suslikFilesChips
    chips = this@SusFilesController.chips
  }

  override fun bindRow(item: ListItem, view: View) {
    val v = view as SusChipsView
    v.chips = chips
    v.selected = chip
    v.onChip = { i ->
      if (i != chip) {
        chip = i
        load()
      }
    }
  }

  private fun icon(f: FileList.Entry) = when (f.kind) {
    FileList.TRANSCRIPT -> R.drawable.baseline_description_24
    "photo" -> R.drawable.baseline_image_24
    "video" -> R.drawable.baseline_videocam_24
    "voice" -> R.drawable.baseline_mic_24
    "audio" -> R.drawable.baseline_music_note_24
    else -> R.drawable.baseline_insert_drive_file_24
  }

  private fun accent(f: FileList.Entry) = when (f.kind) {
    FileList.TRANSCRIPT -> 3
    "photo", "video" -> 2
    "voice", "audio" -> 5
    else -> if (f.name.endsWith(".pdf", true)) 0 else 4
  }

  override fun bindChat(item: ListItem, view: BetterChatView) {
    val f = item.data as FileList.Entry
    view.tag = item
    val thumb = (thumbs[f.fileId]?.content as? TdApi.MessagePhoto)?.photo?.sizes?.minByOrNull { it.width }?.photo
    view.setAvatar(if (thumb != null) ImageFile(tdlib, thumb) else null, AvatarPlaceholder.Metadata(tdlib.accentColor(accent(f)), icon(f)))
    view.setTitle(f.name)
    val by = if (f.fromBot) tr("from the bot", "от бота") else tr("sent by you", "от вас")
    if (f.isTranscript()) {
      val len = lengths[f.meetingId()]?.let { duration(it) } ?: ""
      view.setSubtitle(listOf(tr("Meeting transcript", "Расшифровка встречи"), len).filter { it.isNotEmpty() }.joinToString(" · "))
    } else {
      view.setSubtitle(listOf(Strings.buildSize(f.size), if (chatId == 0L) f.chatTitle else by).filter { it.isNotEmpty() }.joinToString(" · "))
    }
    view.setTime(rowTime(context(), f.date * 1000))
    view.setHasDot(false)
    view.setIsChecked(selection.contains(f), false)
    if (f.isPhoto && !thumbs.containsKey(f.fileId)) fetchThumb(f)
  }

  /** A photo row's own picture: its bubble's photo (the engine knows the file once it has the message). */
  private fun fetchThumb(f: FileList.Entry) {
    thumbs[f.fileId] = null
    tdlib.client().send(TdApi.GetMessage(f.chatId, f.tdMessageId())) { r ->
      if (r is TdApi.Message) UI.post {
        if (isDestroyed) return@post
        thumbs[f.fileId] = r
        redrawRowsOf(f.fileId)
      }
    }
  }

  /** Only the rows on screen that show this file get its picture: no list rebuild, no change animation, no flash. */
  private fun redrawRowsOf(fileId: String) {
    if (!ready) return
    val list = recyclerView ?: return
    var n = 0
    for (i in 0 until list.childCount) {
      val row = list.getChildAt(i) as? BetterChatView ?: continue
      val item = row.tag as? ListItem ?: continue
      if ((item.data as? FileList.Entry)?.fileId == fileId) {
        bindChat(item, row)
        n++
      }
    }
    if (me.jagajaga.suslik.settings.SusDemo.isActive) android.util.Log.i("Suslik", "files thumb $fileId rows=$n rebuilds=$rebuilds")
  }

  /** The whole list again (new files, a filter): counted for the CI check that thumbnails do not do this. */
  private fun redraw() {
    rebuilds++
    if (me.jagajaga.suslik.settings.SusDemo.isActive) android.util.Log.i("Suslik", "files rebuild $rebuilds")
    rebuild()
  }

  override fun onCreateView(context: Context, recyclerView: CustomRecyclerView) {
    super.onCreateView(context, recyclerView)
    // A changed row (a thumbnail, a check) is redrawn in place, never cross-faded.
    recyclerView.itemAnimator = null
    load()
  }

  private var focusedOnce = false

  override fun onFocus() {
    super.onFocus()
    if (focusedOnce) load() // files sent meanwhile
    focusedOnce = true
  }

  private fun duration(s: Double): String {
    val m = Math.round(s / 60.0)
    return if (m >= 60) "${m / 60} h ${m % 60} min" else "${m.coerceAtLeast(1)} min"
  }

  private fun load() {
    val kind = FileList.filterKind(chip)
    val q = query
    if (chatId == 0L && (kind == null || kind == FileList.TRANSCRIPT)) loadTranscripts()
    if (kind == FileList.TRANSCRIPT) {
      files = emptyList()
      show(kind, q)
      return
    }
    api("GET", FileList.path(chatId, kind, q)) { j ->
      if (kind != FileList.filterKind(chip) || q != query) return@api // a newer filter is on its way
      files = FileList.parse(j.toString())
      show(kind, q)
    }
  }

  /** The finished meetings (Meeting Sync through the gateway): each one's transcript is a row. */
  private fun loadTranscripts() {
    me.jagajaga.suslik.meetings.MeetingData.get("/v1/recordings?limit=500") { o, _ ->
      if (isDestroyed) return@get
      // Meetings unreachable: the files alone (never a list waiting for them).
      val done = if (o == null) emptyList() else me.jagajaga.suslik.meetings.MeetingData.parseList(o).filter { it.done }
      for (r in done) r.duration?.let { lengths[r.id] = it }
      transcripts = done.map { r -> FileList.transcript(r.id, r.title ?: r.filename, (r.start ?: 0L) / 1000) }
      val kind = FileList.filterKind(chip)
      if (kind == null || kind == FileList.TRANSCRIPT) show(kind, query)
    }
  }

  /** The rows for the filter: files and transcripts merged, redrawn only when they changed. */
  private fun show(kind: String?, q: String) {
    val f = files ?: return
    if (chatId == 0L && (kind == null || kind == FileList.TRANSCRIPT) && transcripts == null) return // both, or the list jumps
    val fresh = FileList.merge(f, transcripts, kind, q)
    android.util.Log.i("Suslik", "files " + (kind ?: "all") + (if (chatId != 0L) " chat=$chatId" else "") + ": " + fresh.joinToString(" | ") { it.name + " @" + (if (it.isTranscript()) "transcript" else it.chatTitle) })
    run {
      if (FileList.sameRows(entries, fresh)) return@run // back from a file or a chat with nothing new: the screen stays still
      entries = fresh // the selection stays: files picked under another filter go out with the rest
      redraw()
    }
  }

  override fun onClick(v: View) {
    val f = (v.tag as? ListItem)?.data as? FileList.Entry ?: return
    if (selection.isActive) toggle(f) else open(f)
  }

  /** As its bubble: photos and videos in the media viewer, other files with the app chosen for them. */
  private fun open(f: FileList.Entry) {
    if (f.isTranscript()) {
      openTranscript(f)
      return
    }
    tdlib.client().send(TdApi.GetMessage(f.chatId, f.tdMessageId())) { r ->
      UI.post {
        if (isDestroyed) return@post
        if (r !is TdApi.Message) {
          UI.showToast((r as? TdApi.Error)?.message ?: tr("The file is not available", "Файл недоступен"), android.widget.Toast.LENGTH_SHORT)
          return@post
        }
        val media = r.content is TdApi.MessagePhoto || r.content is TdApi.MessageVideo
        android.util.Log.i("Suslik", "files open " + f.name + " as " + (if (media) "media" else "document"))
        if (media) {
          val item = MediaItem.valueOf(context(), tdlib, r) ?: return@post
          MediaViewController.openFromMedia(this, item, null, false)
        } else {
          me.jagajaga.suslik.ui.SusShare.openWith(this, r)
        }
      }
    }
  }

  override fun onLongClick(v: View): Boolean {
    val f = (v.tag as? ListItem)?.data as? FileList.Entry ?: return false
    if (!inSearchMode()) { // Telegram X's header cannot count a selection over its search field
      toggle(f)
      return true
    }
    showOptions(f.name, intArrayOf(R.id.btn_suslikFileShowInChat, R.id.btn_suslikFileOpen),
      arrayOf(tr("Show in chat", "Показать в чате"), tr("Open", "Открыть")), null,
      intArrayOf(R.drawable.baseline_chat_bubble_24, R.drawable.baseline_launch_24)) { _, id ->
      when (id) {
        R.id.btn_suslikFileShowInChat -> showInChat(f)
        R.id.btn_suslikFileOpen -> open(f)
      }
      true
    }
    return true
  }

  private fun toggle(f: FileList.Entry) {
    val was = selection.isActive
    selection.toggle(f)
    android.util.Log.i("Suslik", "files selected " + selection.count())
    when {
      !was && selection.isActive -> openSelectMode(selection.count())
      was && !selection.isActive -> closeSelectMode()
      else -> setSelectedCount(selection.count())
    }
    updateChecks()
  }

  /** Check marks on the rows on screen follow the selection (animated, as in the chat list). */
  private fun updateChecks() {
    if (!ready) return
    val list = recyclerView ?: return
    for (i in 0 until list.childCount) {
      val row = list.getChildAt(i) as? BetterChatView ?: continue
      val f = (row.tag as? ListItem)?.data as? FileList.Entry ?: continue
      row.setIsChecked(selection.contains(f), true)
    }
    inChatButton?.alpha = if (selection.count() == 1) 1f else 0.4f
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

  override fun getSelectMenuId(): Int = R.id.menu_suslikFilesSelect

  /** A meeting's transcript: the meeting's own screen at its Transcript tab (Back comes here). */
  private fun openTranscript(f: FileList.Entry) {
    android.util.Log.i("Suslik", "files open " + f.name + " as transcript")
    val activity = context() as? org.thunderdog.challegram.MainActivity ?: return
    me.jagajaga.suslik.meetings.SusMeetings.openLink(activity, f.meetingId(), "transcript")
  }

  /**
   * What the header's Share and Zip export: the selected files' bubbles, and each selected transcript written as a
   * .txt (title, date and length, "[mm:ss] Speaker: text" as the Transcript tab), then [then] on the main thread.
   */
  private fun selectedExport(then: (Array<TdApi.Message>, List<java.io.File>, List<String>) -> Unit) {
    val picked = selection.of(entries)
    if (picked.isEmpty()) return
    val meetings = picked.filter { it.isTranscript() }
    val texts = arrayOfNulls<java.io.File>(meetings.size)
    val names = FileList.zipNames(meetings.map { FileList.transcriptFileName(it.name) })
    var waiting = 1 + meetings.size
    var messages: Array<TdApi.Message> = emptyArray()
    val dir = java.io.File(context().cacheDir, "transcripts").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
    fun done() {
      if (--waiting > 0 || isDestroyed) return
      val got = texts.indices.filter { texts[it] != null }
      if (got.size < meetings.size) UI.showToast(tr("Some transcripts are not available", "Часть расшифровок недоступна"), android.widget.Toast.LENGTH_SHORT)
      if (messages.isNotEmpty() || got.isNotEmpty()) then(messages, got.map { texts[it]!! }, got.map { names[it] })
    }
    meetings.forEachIndexed { i, m ->
      me.jagajaga.suslik.meetings.MeetingData.get("/v1/recordings/${m.meetingId()}/detail") { o, _ ->
        val d = o?.let { runCatching { me.jagajaga.suslik.meetings.MeetingData.parseDetail(it) }.getOrNull() }
        if (d != null) {
          val who = d.speakers.associate { it.speaker to it.label }
          val start = d.start?.let { android.text.format.DateFormat.format("d MMM yyyy, HH:mm", it).toString() }
          val sub = listOfNotNull(start, if (d.length > 0) duration(d.length) else null).joinToString(" · ")
          val text = FileList.transcriptText(d.title.ifBlank { m.name }, sub, d.turns.map { FileList.Line(it.start, who[it.speaker], it.text) })
          texts[i] = java.io.File(dir, names[i]).apply { writeText(text) }
        }
        done()
      }
    }
    selectedMessages(picked.filter { !it.isTranscript() }) { messages = it; done() }
  }

  /** These files' bubbles (one per file), then [then] on the main thread (empty when there are none). */
  private fun selectedMessages(picked: List<FileList.Entry>, then: (Array<TdApi.Message>) -> Unit) {
    if (picked.isEmpty()) {
      then(emptyArray())
      return
    }
    val out = arrayOfNulls<TdApi.Message>(picked.size)
    var left = picked.size
    picked.forEachIndexed { i, f ->
      tdlib.client().send(TdApi.GetMessage(f.chatId, f.tdMessageId())) { r ->
        UI.post {
          if (r is TdApi.Message) out[i] = r
          if (--left == 0 && !isDestroyed) {
            val got = out.filterNotNull().toTypedArray()
            if (got.size < picked.size) UI.showToast(tr("Some files are not available", "Часть файлов недоступна"), android.widget.Toast.LENGTH_SHORT)
            then(got)
          }
        }
      }
    }
  }

  private fun leaveSelection() {
    if (inSelectMode()) {
      selection.clear()
      closeSelectMode()
      updateChecks()
    }
  }

  /** The chat at the file's message, highlighted, over this list (Back comes here). */
  private fun showInChat(f: FileList.Entry) {
    if (f.isTranscript()) {
      openTranscript(f)
      return
    }
    android.util.Log.i("Suslik", "files show in chat " + f.chatId + " message " + f.messageId)
    tdlib.ui().openChat(this, f.chatId, TdlibUi.ChatOpenParameters().keepStack().highlightMessage(MessageId(f.chatId, f.tdMessageId())))
  }

  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {
    if (id == R.id.menu_suslikFilesSelect) {
      val c = getSelectHeaderIconColorId()
      val w = org.thunderdog.challegram.tool.Screen.dp(52f)
      inChatButton = header.addButton(menu, R.id.menu_btn_suslikFilesInChat, R.drawable.baseline_chat_bubble_24, c, this, w)
        .also { it.contentDescription = tr("Show in chat", "Показать в чате") }
      header.addButton(menu, R.id.menu_btn_suslikFilesAll, R.drawable.baseline_done_all_24, c, this, w).contentDescription = tr("Select all", "Выбрать все")
      header.addButton(menu, R.id.menu_btn_suslikFilesZip, R.drawable.baseline_archive_24, c, this, w).contentDescription = tr("Zip", "В архив")
      header.addButton(menu, R.id.menu_btn_suslikFilesShare, R.drawable.baseline_share_24, c, this, w).contentDescription = tr("Share", "Поделиться")
      updateChecks()
      return
    }
    if (id == R.id.menu_search) header.addSearchButton(menu, this)
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    when (id) {
      R.id.menu_btn_search -> openSearchMode()
      R.id.menu_btn_suslikFilesShare -> selectedExport { m, t, n -> me.jagajaga.suslik.ui.SusShare.shareFilesOf(this, m, t, n); leaveSelection() }
      R.id.menu_btn_suslikFilesZip -> selectedExport { m, t, n -> me.jagajaga.suslik.ui.SusShare.zipFilesOf(this, m, t, n); leaveSelection() }
      R.id.menu_btn_suslikFilesAll -> {
        if (selection.selectAll(entries.orEmpty())) {
          setSelectedCount(selection.count())
          updateChecks()
        }
      }
      R.id.menu_btn_suslikFilesInChat -> {
        val one = selection.of(entries)
        if (one.size != 1) {
          UI.showToast(tr("Select one file to show it in its chat", "Выберите один файл, чтобы показать его в чате"), android.widget.Toast.LENGTH_SHORT)
        } else {
          leaveSelection()
          showInChat(one[0])
        }
      }
    }
  }

  override fun onSearchInputChanged(query: String) {
    super.onSearchInputChanged(query)
    this.query = query.trim()
    load()
  }

  override fun onLeaveSearchMode() {
    super.onLeaveSearchMode()
    if (query.isNotEmpty()) {
      query = ""
      load()
    }
  }
}
