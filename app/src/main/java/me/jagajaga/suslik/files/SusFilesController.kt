/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.files

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import me.jagajaga.suslik.core.FileList
import me.jagajaga.suslik.core.FileQuery
import me.jagajaga.suslik.core.Find
import me.jagajaga.suslik.core.SusFunctions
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
import org.thunderdog.challegram.navigation.MoreDelegate
import org.thunderdog.challegram.navigation.SettingsWrapBuilder
import org.thunderdog.challegram.navigation.SelectDelegate
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.telegram.TdlibUi
import org.thunderdog.challegram.support.ViewSupport
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Strings
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.util.text.Highlight
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.BetterChatView
import tgx.td.MessageId
import java.util.TimeZone

/**
 * Files (owner, 2026-11-11: "all files on left menu — see all files from all chats; in each chat press on the header
 * and there see files from that chat"): every file of the owner's chats both ways (gateway GET /api/v1/files, every
 * page) and the meetings' transcripts. A row is the file (a photo's own thumbnail, else its kind's icon), its size and
 * chat, and when it was sent; a tap opens it as its bubble would (photos and videos in the media viewer, everything
 * else with the app chosen for it). A long press selects (owner, 2026-11-11: "select multiple and share or zip"): taps
 * toggle, the header shares the files, zips them, selects all, or shows the one selected in its chat. A thumbnail that
 * arrives redraws its own row only, and a reload with the same files redraws nothing (owner: "each loading of the
 * preview is refreshing the screen": every thumbnail rebuilt the whole list).
 *
 * Finding a file (owner, 2026-11-18: "in files make sort, search etc"; core/FileQuery): the header's ⋮ → Sort by
 * (Telegram X's radio sheet: date added newest/oldest, name, size, kind, chat; kept on this phone); chips over the
 * list for kind, chat, date (today, this week, this month, a custom range) and who sent it, each showing its value
 * with × once set (a tap takes it off); search as you type matches names and chat titles at once and adds what the
 * gateway's find answers (typos, the other layout or script, the text inside files) with the matching text under the
 * row; matches highlighted. Sorted by date the list has Today, Yesterday, This week and month headers.
 * [chatId] 0 is every chat (side menu); else one chat's files (its info page's Files tab: there the sort is a chip,
 * the page's header is not this list's).
 */
// feature: files
// feature: files.sort_search
class SusFilesController(context: Context, tdlib: Tdlib, private val chatId: Long = 0L, private val chatTitle: String = "") :
  SusList(context, tdlib), Menu, MoreDelegate, SelectDelegate, View.OnLongClickListener {
  override fun getId(): Int = R.id.controller_suslikFiles
  override fun getName(): CharSequence = if (chatId == 0L) tr("Files", "Файлы") else chatTitle.ifEmpty { tr("Files", "Файлы") }
  override fun getMenuId(): Int = R.id.menu_suslikFiles
  override fun getSearchHint(): Int = R.string.Search

  /** What the list shows (null until loaded): rows in order, under their group headers. */
  private var rows: List<FileQuery.Row>? = null
  /** The files on screen in order, for selection (select all, list order). */
  private val entries: List<FileList.Entry>? get() = rows?.map { it.entry }
  /** Every file of the gateway (all pages; null until loaded). */
  private val SAVED = "files-saved"
  private var files: List<FileList.Entry>? = null
  /** Finished meetings as transcript rows (side menu Files only; null until loaded), with each one's length in seconds. */
  private var transcripts: List<FileList.Entry>? = null
  private val lengths = HashMap<String, Double>()
  private val prefs = context.getSharedPreferences("suslik_files", Context.MODE_PRIVATE)
  private var sort = FileQuery.Sort.parse(prefs.getString("sort", null))
  private val filters = FileQuery.Filters()
  private var query = ""
  /** The gateway's find answer for [query] by file id (null while it has not answered). */
  private var hits: Map<String, FileQuery.Hit>? = null
  private val requests = Find.Requests()
  private var loading = 0
  /** Photo bubbles fetched for thumbnails, by file id (null while asked). */
  private val thumbs = HashMap<String, TdApi.Message?>()
  private val selection = FileList.Selection()
  private var inChatButton: View? = null
  /** Demo/CI: whole-list rebuilds since the screen opened (thumbnails must not add to it). */
  private var rebuilds = 0
  private val ru: Boolean get() = java.util.Locale.getDefault().language == "ru"
  private var chips: List<FileQuery.Chip> = emptyList()

  override fun items(): List<ListItem> = buildList {
    if (chatId != 0L) add(ListItem(ListItem.TYPE_HEADER, 0, 0, tr("Files in this chat", "Файлы этого чата"), false).setTextColorId(ColorId.textNeutral))
    add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikFilesChips))
    val list = rows ?: return@buildList
    if (list.isEmpty()) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, if (query.isNotEmpty() || !filters.isEmpty) tr("Nothing found", "Ничего не найдено")
        else tr("No files yet. Photos, documents and voice notes from your chats show up here.", "Файлов пока нет. Здесь появятся фото, документы и голосовые из чатов."), false))
      return@buildList
    }
    val groups = FileQuery.groups(list, sort, System.currentTimeMillis(), TimeZone.getDefault(), ru)
    for (g in groups) {
      if (g.title != null) add(ListItem(ListItem.TYPE_HEADER, 0, 0, g.title, false).setTextColorId(ColorId.textNeutral))
      else add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      g.rows.forEachIndexed { i, r ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        add(ListItem(ListItem.TYPE_CHAT_BETTER, R.id.btn_suslikFileRow).setData(r))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
  }

  override fun createRow(): View = SusChipsView(context()).apply {
    id = R.id.btn_suslikFilesChips
  }

  override fun bindRow(item: ListItem, view: View) {
    val v = view as SusChipsView
    chips = FileQuery.chips(filters, sort, chatId != 0L, ru, TimeZone.getDefault())
    v.chips = chips.map { c -> SusChipsView.Chip(if (c.set) R.drawable.baseline_close_18 else R.drawable.baseline_keyboard_arrow_down_20, c.label) }
    v.marked = chips.indices.filter { chips[it].set }.toSet()
    v.onChip = { i -> chips.getOrNull(i)?.let { onChip(it) } }
  }

  /** A set chip comes off; an unset one opens its choices (Telegram X's radio sheet). */
  private fun onChip(c: FileQuery.Chip) {
    android.util.Log.i("Suslik", "files chip " + c.kind + (if (c.set) " off" else " pick"))
    if (c.set) {
      when (c.kind) {
        FileQuery.CHIP_TYPE -> filters.type = null
        FileQuery.CHIP_CHAT -> { filters.chatId = 0; filters.chatTitle = "" }
        FileQuery.CHIP_DATE -> filters.range = FileQuery.Range.ANY
        FileQuery.CHIP_FROM -> filters.sender = null
      }
      show()
      return
    }
    when (c.kind) {
      FileQuery.CHIP_SORT -> pickSort()
      FileQuery.CHIP_TYPE -> pickType()
      FileQuery.CHIP_CHAT -> pickChat()
      FileQuery.CHIP_DATE -> pickDate()
      FileQuery.CHIP_FROM -> pickSender()
    }
  }

  /** Telegram X's radio sheet (as its own settings: pick, then OK); [picked] gets the chosen index. */
  private fun radio(title: String, options: List<String>, current: Int, picked: (Int) -> Unit) {
    val group = R.id.btn_suslikFilesPick
    val items = options.mapIndexed { i, label -> ListItem(ListItem.TYPE_RADIO_OPTION, i + 1, 0, label, group, i == current) }
    showSettings(SettingsWrapBuilder(group).addHeaderItem(title).setRawItems(items).setAllowResize(items.size > 8).setIntDelegate { _, result ->
      val id = result.get(group)
      if (id > 0) picked(id - 1)
    })
  }

  private fun pickSort() {
    val all = FileQuery.Sort.values()
    radio(tr("Sort by", "Сортировка"), all.map { it.option(ru) }, all.indexOf(sort)) { i ->
      sort = all[i]
      prefs.edit().putString("sort", sort.key).apply()
      android.util.Log.i("Suslik", "files sort " + sort.key)
      show()
    }
  }

  private fun pickType() {
    val types = listOf<String?>(null) + FileQuery.TYPES.toList() + if (chatId == 0L) listOf(FileList.TRANSCRIPT) else emptyList()
    radio(tr("Kind", "Тип"), types.map { FileQuery.typeLabel(it, ru) }, types.indexOf(filters.type)) { i ->
      filters.type = types[i]
      show()
    }
  }

  private fun pickChat() {
    val chats = FileQuery.chats(files.orEmpty())
    val labels = listOf(tr("Any chat", "Любой чат")) + chats.map { "${it[1]} · ${it[2]}" }
    radio(tr("Chat", "Чат"), labels, chats.indexOfFirst { it[0] as Long == filters.chatId } + 1) { i ->
      if (i == 0) {
        filters.chatId = 0
        filters.chatTitle = ""
      } else {
        filters.chatId = chats[i - 1][0] as Long
        filters.chatTitle = chats[i - 1][1] as String
      }
      show()
    }
  }

  private fun pickSender() {
    val senders = listOf(null, FileQuery.FROM_ME, FileQuery.FROM_BOT)
    radio(tr("From", "От кого"), senders.map { FileQuery.senderLabel(it, ru) }, senders.indexOf(filters.sender)) { i ->
      filters.sender = senders[i]
      show()
    }
  }

  private fun pickDate() {
    val ranges = FileQuery.Range.values().toList()
    val labels = ranges.map { r ->
      if (r == FileQuery.Range.CUSTOM) tr("Custom range…", "Выбрать даты…") else FileQuery.rangeLabel(FileQuery.Filters().also { it.range = r }, ru, TimeZone.getDefault())
    }
    radio(tr("Date added", "Дата добавления"), labels, ranges.indexOf(filters.range)) { i ->
      if (ranges[i] == FileQuery.Range.CUSTOM) {
        pickDays()
      } else {
        filters.range = ranges[i]
        show()
      }
    }
  }

  /** A custom range: the first day, then the last (the system's date pickers in the app's theme, as cards' dates). */
  private fun pickDays() {
    fun ask(title: String, startSec: Long, then: (Long) -> Unit) {
      val c = java.util.Calendar.getInstance().apply { timeInMillis = startSec * 1000 }
      val dialog = android.app.DatePickerDialog(context(), Theme.dialogTheme(), { _, y, m, d ->
        then(java.util.Calendar.getInstance().apply { set(y, m, d, 12, 0, 0) }.timeInMillis / 1000)
      }, c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH), c.get(java.util.Calendar.DAY_OF_MONTH))
      dialog.setTitle(title)
      ViewSupport.showDatePicker(dialog)
    }
    val now = System.currentTimeMillis() / 1000
    ask(tr("From", "С"), if (filters.range == FileQuery.Range.CUSTOM) filters.fromDay else now - 7 * 86400) { from ->
      ask(tr("To", "По"), maxOf(from, if (filters.range == FileQuery.Range.CUSTOM) filters.toDay else now)) { to ->
        filters.range = FileQuery.Range.CUSTOM
        filters.fromDay = from
        filters.toDay = to
        show()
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
    val r = item.data as FileQuery.Row
    val f = r.entry
    view.tag = item
    val thumb = (thumbs[f.fileId]?.content as? TdApi.MessagePhoto)?.photo?.sizes?.minByOrNull { it.width }?.photo
    view.setAvatar(if (thumb != null) ImageFile(tdlib, thumb) else null, AvatarPlaceholder.Metadata(tdlib.accentColor(accent(f)), icon(f)))
    view.setTitle(f.name, Highlight.ofRanges(r.nameRanges, 0))
    val by = if (f.fromBot) tr("from the bot", "от бота") else tr("sent by you", "от вас")
    when {
      // Found by what is inside it: the matching text, cut to show the match.
      r.snippet != null -> view.setSubtitle(r.snippet, Highlight.ofRanges(r.snippetRanges, 0))
      f.isTranscript() -> {
        val len = lengths[f.meetingId()]?.let { duration(it) } ?: ""
        view.setSubtitle(listOf(tr("Meeting transcript", "Расшифровка встречи"), len).filter { it.isNotEmpty() }.joinToString(" · "))
      }
      else -> {
        val size = Strings.buildSize(f.size)
        val second = if (chatId == 0L) f.chatTitle else by
        val text = listOf(size, second).filter { it.isNotEmpty() }.joinToString(" · ")
        // The chat's title matched: highlighted where it stands in the line.
        val shift = text.length - second.length
        val chatHits = if (chatId == 0L && second.isNotEmpty()) r.chatRanges.map { intArrayOf(it[0] + shift, it[1] + shift) }.toTypedArray() else emptyArray()
        view.setSubtitle(text, Highlight.ofRanges(chatHits, 0))
      }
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
      if ((item.data as? FileQuery.Row)?.entry?.fileId == fileId) {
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

  /** Every page of the gateway's files (and, in the side menu, the transcripts); then the list for the current view. */
  private fun load() {
    if (chatId == 0L) loadTranscripts()
    val run = ++loading
    if (files == null) showSaved()
    val acc = ArrayList<FileList.Entry>()
    fun page(cursor: String?) {
      api("GET", FileList.pagePath(chatId, cursor), cache = false) { j ->
        if (run != loading) return@api // a newer load is on its way
        val text = j.toString()
        acc.addAll(FileList.parse(text))
        val next = FileList.next(text)
        if (next != null && acc.size < 20000) {
          page(next)
        } else {
          files = acc
          sync.done(SAVED)
          show()
        }
      }
    }
    page(null)
  }

  /** With nothing on screen yet, a failed load says so in the middle; over the phone's copy, the capsule says it. */
  override val pageLoads: Boolean get() = files == null

  /**
   * The phone's copy at once (feature: cache.offline): every page the last load saved, chained by their cursors, when
   * the chain is whole (a list cut short would look like files gone).
   */
  private fun showSaved() {
    me.jagajaga.suslik.cache.SusCache.init(context())
    val saved = ArrayList<FileList.Entry>()
    var cursor: String? = null
    var oldest = Long.MAX_VALUE
    var stale = false
    while (true) {
      val e = me.jagajaga.suslik.cache.SusCache.read(FileList.pagePath(chatId, cursor)) ?: return
      saved.addAll(FileList.parse(e.text))
      oldest = minOf(oldest, e.savedAt)
      stale = stale || e.stale
      cursor = FileList.next(e.text) ?: break
      if (saved.size >= 20000) break
    }
    files = saved
    sync.shown(true)
    sync.begin(SAVED, oldest, stale)
    show()
  }

  /** The finished meetings (Meeting Sync through the gateway): each one's transcript is a row. */
  private fun loadTranscripts() {
    me.jagajaga.suslik.meetings.MeetingData.get("/v1/recordings?limit=500") { o, _ ->
      if (isDestroyed) return@get
      // Meetings unreachable: the phone's copy of them, else the files alone (never a list waiting for them).
      val list = o ?: me.jagajaga.suslik.meetings.MeetingData.cached("/v1/recordings?limit=500")?.first
      val done = if (list == null) emptyList() else me.jagajaga.suslik.meetings.MeetingData.parseList(list).filter { it.done }
      for (r in done) r.duration?.let { lengths[r.id] = it }
      transcripts = done.map { r -> FileList.transcript(r.id, r.title ?: r.filename, r.sortKey / 1000) }
      show()
    }
  }

  /** The rows for the current sort, filters and search: redrawn only when they changed. */
  private fun show() {
    val f = files ?: return
    if (chatId == 0L && transcripts == null) return // both, or the list jumps
    val all = FileList.merge(f, transcripts, null, "")
    val fresh = FileQuery.rows(all, filters, sort, query, hits, System.currentTimeMillis(), TimeZone.getDefault())
    android.util.Log.i("Suslik", "files " + (filters.type ?: "all") + (if (chatId != 0L) " chat=$chatId" else "") + ": " +
      fresh.joinToString(" | ") { it.entry.name + " @" + (if (it.entry.isTranscript()) "transcript" else it.entry.chatTitle) + (if (it.snippet != null) " «" + it.snippet + "»" else "") } +
      " || sort=" + sort.key + (if (filters.sender != null) " from=" + filters.sender else "") + (if (filters.range != FileQuery.Range.ANY) " date=" + filters.range.name.lowercase() else "") +
      (if (query.isNotEmpty()) " q=" + query + (if (hits == null) " here" else " server=" + hits!!.size) else ""))
    val oldChips = chips
    val newChips = FileQuery.chips(filters, sort, chatId != 0L, ru, TimeZone.getDefault())
    val chipsSame = oldChips.size == newChips.size && oldChips.indices.all { oldChips[it].label == newChips[it].label && oldChips[it].set == newChips[it].set }
    if (FileQuery.sameRows(rows, fresh) && chipsSame) return // back from a file or a chat with nothing new: the screen stays still
    rows = fresh // the selection stays: files picked under another filter go out with the rest
    redraw()
  }

  /** Search as you type: names and chat titles at once, the gateway's find (content, typos) after a pause. */
  private fun search(q: String) {
    if (q == query) return
    query = q
    hits = null
    val seq = requests.begin(q)
    show()
    if (q.isEmpty()) return
    UI.post({
      if (!requests.isCurrent(seq) || isDestroyed) return@post
      tdlib.client().send(SusFunctions.Api("GET", FileQuery.findPath(q), null)) { r ->
        UI.post {
          if (!requests.isCurrent(seq) || isDestroyed) return@post // a newer query is on its way: this answer is stale
          val found = (r as? TdApi.Text)?.text?.let { runCatching { FileQuery.hits(Find.parse(it)) }.getOrNull() }
          if (found == null) {
            android.util.Log.w("Suslik", "files find: no answer, names and chats only")
            return@post
          }
          hits = found
          show()
        }
      }
    }, 250L)
  }

  override fun onClick(v: View) {
    val f = ((v.tag as? ListItem)?.data as? FileQuery.Row)?.entry ?: return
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
    val f = ((v.tag as? ListItem)?.data as? FileQuery.Row)?.entry ?: return false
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
      val f = ((row.tag as? ListItem)?.data as? FileQuery.Row)?.entry ?: continue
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
    if (id == R.id.menu_suslikFiles) {
      header.addSearchButton(menu, this)
      header.addMoreButton(menu, this)
    }
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    when (id) {
      R.id.menu_btn_search -> openSearchMode()
      R.id.menu_btn_more -> {
        val clear = !filters.isEmpty
        showMore(if (clear) intArrayOf(R.id.btn_suslikFilesSort, R.id.btn_suslikFilesClear) else intArrayOf(R.id.btn_suslikFilesSort),
          if (clear) arrayOf(tr("Sort by…", "Сортировка…"), tr("Clear filters", "Сбросить фильтры")) else arrayOf(tr("Sort by…", "Сортировка…")),
          if (clear) intArrayOf(R.drawable.baseline_import_export_24, R.drawable.baseline_filter_variant_remove_24) else intArrayOf(R.drawable.baseline_import_export_24))
      }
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

  override fun onMoreItemPressed(id: Int) {
    when (id) {
      R.id.btn_suslikFilesSort -> pickSort()
      R.id.btn_suslikFilesClear -> {
        filters.type = null
        filters.chatId = 0
        filters.chatTitle = ""
        filters.range = FileQuery.Range.ANY
        filters.sender = null
        show()
      }
    }
  }

  override fun onSearchInputChanged(query: String) {
    super.onSearchInputChanged(query)
    search(query.trim())
  }

  override fun onLeaveSearchMode() {
    super.onLeaveSearchMode()
    requests.cancel()
    search("")
  }

  /** Demo/CI (smoke page "files"): a sort, a filter or the search set as a tap would. */
  fun demoSet(what: String) {
    val v = what.substringAfter('=')
    when (what.substringBefore('=')) {
      "sort" -> { sort = FileQuery.Sort.parse(v); prefs.edit().putString("sort", sort.key).apply() }
      "type" -> filters.type = v.ifEmpty { null }
      "from" -> filters.sender = v.ifEmpty { null }
      "date" -> filters.range = runCatching { FileQuery.Range.valueOf(v.uppercase()) }.getOrDefault(FileQuery.Range.ANY)
      "chat" -> FileQuery.chats(files.orEmpty()).firstOrNull { it[1] == v }.let { c -> filters.chatId = (c?.get(0) as? Long) ?: 0L; filters.chatTitle = (c?.get(1) as? String) ?: "" }
      "q" -> { suslikDemoSearch(v); return }
      "sheet" -> {
        when (v) { "sort" -> pickSort(); "type" -> pickType(); "chat" -> pickChat(); "date" -> pickDate(); "from" -> pickSender() }
        return
      }
      "clear" -> { filters.type = null; filters.chatId = 0; filters.chatTitle = ""; filters.range = FileQuery.Range.ANY; filters.sender = null }
    }
    show()
  }
}
