/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.meetings

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import me.jagajaga.suslik.cache.SusSync
import me.jagajaga.meetingsync.FileUpload
import me.jagajaga.meetingsync.Prefs
import me.jagajaga.meetingsync.UploadBook
import me.jagajaga.suslik.core.MeetingSelection
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.UploadRowView
import me.jagajaga.suslik.settings.rowTime
import me.jagajaga.suslik.settings.tr
import org.thunderdog.challegram.R
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.navigation.SelectDelegate
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.telegram.TdlibAccentColor
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.util.text.Letters
import org.thunderdog.challegram.v.CustomRecyclerView

/**
 * Meetings (design 03): recordings in chat-list rows, newest recording first, with their picture, title, summary,
 * date and length; this phone's upload in progress on top with its ring; map and search in the header.
 *
 * Long-pressing a meeting selects it as Telegram X selects chats: the header becomes a counter with a close button,
 * rows get check marks, taps add or remove rows, and "Ask Суслик" in the selection header starts one chat whose context
 * is the selected meetings (gateway POST /api/v1/discussions); Share beside it sends them as Markdown files. The chat opens over this list, so Back returns here.
 * No floating button: Telegram X's selection modes act from the header only, and its header-edge button would cover
 * that action.
 */
// feature: meetings
class SusMeetingsController(context: Context, tdlib: Tdlib) : SusList(context, tdlib), Menu, SelectDelegate, View.OnLongClickListener {
  override fun getId(): Int = R.id.controller_suslikMeetings
  override fun getName(): CharSequence = tr("Meetings", "Встречи")
  override fun getMenuId(): Int = R.id.menu_suslikMeetings
  override fun getSearchHint(): Int = R.string.Search

  private companion object { const val LIST = "/v1/recordings?limit=500" }

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var all: List<MeetingData.Recording>? = null
  private var error: String? = null
  private var query = ""
  private val selection = MeetingSelection()

  private fun uploading(): FileUpload? = Prefs(context()).uploads().values
    .filter { it.state == FileUpload.State.Uploading || it.state == FileUpload.State.Retrying || it.state == FileUpload.State.WaitingNetwork }
    .maxByOrNull { it.updated }

  private fun visible(): List<MeetingData.Recording> = all.orEmpty().filter {
    query.isEmpty() || (it.title ?: it.filename).contains(query, true) || it.summary?.contains(query, true) == true ||
      it.place?.contains(query, true) == true || it.event?.contains(query, true) == true
  }.sortedByDescending { it.sortKey }

  /** The top row while a live meeting runs here or on his Mac (opens the live screen). */
  private object LiveRow

  private val liveNow: Boolean get() = me.jagajaga.suslik.live.SusLive.listening || me.jagajaga.suslik.live.SusLive.saving || me.jagajaga.suslik.live.SusLive.macLive

  override fun items(): List<ListItem> = buildList {
    // feature: live.session
    if (query.isEmpty() && liveNow) {
      add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikMeetingLive).setData(LiveRow))
      add(ListItem(ListItem.TYPE_SEPARATOR))
    }
    val up = if (query.isEmpty()) uploading() else null
    if (up != null) add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikMeetingUpload).setData(up))
    val rows = visible()
    if (all != null && rows.isEmpty() && up == null) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, when {
        error != null -> error!!
        query.isNotEmpty() -> tr("Nothing found", "Ничего не найдено")
        else -> tr("No recordings yet", "Записей пока нет")
      }, false))
    }
    rows.forEachIndexed { i, r ->
      if (i > 0 || up != null) add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikMeetingRow).setData(r))
    }
  }

  override fun createRow(): View = UploadRowView(context(), tdlib).apply {
    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(80f))
    Views.setClickable(this)
    RippleSupport.setSimpleWhiteBackground(this, this@SusMeetingsController)
    setOnClickListener(this@SusMeetingsController)
    setOnLongClickListener(this@SusMeetingsController)
    attach()
  }

  override fun bindRow(item: ListItem, view: View) {
    val row = view as UploadRowView
    view.tag = item
    when (val d = item.data) {
      is LiveRow -> {
        val live = me.jagajaga.suslik.live.SusLive
        row.layoutParams.height = Screen.dp(72f)
        row.setSubtitleLines(1)
        val mac = !live.listening && !live.saving
        row.setTitle(if (mac) tr("Your Mac is listening to a call", "Ваш Mac слушает звонок") else tr("Live meeting", "Встреча вживую"))
        row.setSubtitle(when {
          live.saving -> tr("Saving the meeting…", "Сохраняю встречу…")
          mac -> tr("Follow it and ask from this phone", "Следите и спрашивайте с телефона")
          else -> tr("Listening · %s", "Слушаю · %s").format(me.jagajaga.suslik.core.LiveText.clock(live.elapsed()))
        })
        row.setTime(tr("Live", "Вживую"))
        row.setSideText(null)
        row.setAvatar(null, AvatarPlaceholder.Metadata(TdlibAccentColor(TdlibAccentColor.InternalId.PLACEHOLDER), R.drawable.baseline_mic_24))
        row.progress = null
        row.setIsChecked(false, false)
        row.contentDescription = tr("Live meeting", "Встреча вживую")
        row.id = R.id.btn_suslikMeetingLive
      }
      is FileUpload -> {
        row.layoutParams.height = Screen.dp(72f)
        row.setSubtitleLines(1)
        row.setTitle(d.name.substringBeforeLast('.'))
        val size = d.uploadSize ?: d.size
        row.setSubtitle(buildList {
          add(tr("%s of %s MB", "%s из %s МБ").format(uploadMb(d.sent), uploadMb(size)))
          d.speed?.takeIf { it > 0 && d.state == FileUpload.State.Uploading }?.let { add(uploadSpeed(it)) }
        }.joinToString(" · "))
        row.setTime(when (d.state) {
          FileUpload.State.WaitingNetwork -> tr("Waiting for network", "Ждёт сеть")
          FileUpload.State.Retrying -> tr("Retrying", "Повтор")
          else -> tr("Uploading", "Загрузка")
        })
        row.setSideText(null)
        row.setAvatar(null, AvatarPlaceholder.Metadata(TdlibAccentColor(TdlibAccentColor.InternalId.PLACEHOLDER), R.drawable.baseline_file_upload_24))
        row.progress = if (size > 0) (d.sent.toFloat() / size).coerceIn(0f, 1f) else 0f
        row.setIsChecked(false, false)
        row.contentDescription = d.name
        row.id = R.id.btn_suslikMeetingUpload
      }
      is MeetingData.Recording -> {
        row.layoutParams.height = Screen.dp(80f)
        row.setSubtitleLines(2)
        val (emoji, accent) = MeetingLook.of(d)
        row.setAvatar(null, AvatarPlaceholder.Metadata(tdlib.accentColor(accent), Letters(emoji)))
        row.setTitle(d.title ?: d.filename.substringBeforeLast('.'))
        row.contentDescription = d.title ?: d.filename // drawn text: for TalkBack and the CI capture's taps
        row.setSubtitle(d.summary ?: MeetingLook.status(d))
        row.setTime(MeetingTime.meetingKind(System.currentTimeMillis(), d.start, d.received, android.text.format.DateUtils::isToday)
          ?.let { (kind, at) -> rowTime(context(), at, kind) } ?: "")
        row.setSideText(d.duration?.let { MeetingData.length(it) })
        row.progress = null
        row.id = R.id.btn_suslikMeetingRow
        row.setIsChecked(selection.contains(d.id), false)
        if (d.summary == null) Previews.fetch(d) { rebuild() }
      }
    }
  }

  override fun onCreateView(context: Context, recyclerView: CustomRecyclerView) {
    super.onCreateView(context, recyclerView)
    Previews.init(context)
    if (SusDemo.isActive) SusDemo.seedUploads(context)
    scope.launch { Prefs.changes.collect { if (ready) rebuild() } }
    load()
    // A live meeting (here, or a call on his Mac) shows on top while it lasts.
    me.jagajaga.suslik.live.SusLive.addListener(onLive)
    me.jagajaga.suslik.live.SusLive.follow()
  }

  private var wasLive = false
  private val onLive: () -> Unit = {
    if (ready && (liveNow || wasLive)) {
      if (liveNow != wasLive) rebuild() else updateLiveRow()
      wasLive = liveNow
    }
  }

  private fun updateLiveRow() {
    val list = recyclerView ?: return
    for (i in 0 until list.childCount) {
      val row = list.getChildAt(i) as? UploadRowView ?: continue
      val item = row.tag as? ListItem ?: continue
      if (item.data === LiveRow) bindRow(item, row)
    }
  }

  private var focusedOnce = false

  override fun onFocus() {
    super.onFocus()
    if (focusedOnce) load()
    focusedOnce = true
  }

  override fun destroy() {
    super.destroy()
    scope.cancel()
    me.jagajaga.suslik.live.SusLive.removeListener(onLive)
    me.jagajaga.suslik.live.SusLive.unfollow()
  }

  /** "Updating…" / "Couldn't update" over the saved list. */
  private val sync by lazy { SusSync(this, "meetings") } // made before the first load, which runs before the frame exists

  override fun onRoot(root: android.widget.FrameLayout) {
    sync.attach(root)
  }

  /** What the phone saved at once (no spinner over it), then the server's list in place. */
  private fun load() {
    var stale = false
    if (all == null) MeetingData.cached(LIST)?.let { (o, old) ->
      runCatching { MeetingData.parseList(o) }.getOrNull()?.let { saved ->
        all = saved
        stale = old
        android.util.Log.i("Suslik", "meetings: from cache, ${saved.size} recordings" + if (old) " (stale)" else "")
        rebuild()
      }
    }
    val saved = all != null && error == null
    if (saved) sync.begin(stale)
    MeetingData.get(LIST) { o, err ->
      if (isDestroyed) return@get
      val fresh = o?.let { runCatching { MeetingData.parseList(it) }.getOrNull() }
      if (fresh != null) {
        error = null
        if (fresh != all) {
          all = fresh
          onSelectionChanged(selection.retain(fresh.filter { it.done }.map { it.id }))
          rebuild()
        }
        sync.done()
      } else if (saved) {
        sync.failed(err) { load() }
      } else {
        all = emptyList()
        error = err
        rebuild()
      }
    }
  }

  override fun onClick(v: View) {
    val tapped = (v.tag as? ListItem)?.data
    if (selection.isActive) {
      if (tapped is MeetingData.Recording) select(tapped, longPress = false)
      return
    }
    when (val d = tapped) {
      is LiveRow -> (context() as? org.thunderdog.challegram.MainActivity)?.let { me.jagajaga.suslik.live.SusLiveController.open(it) }
      is MeetingData.Recording -> navigateTo(SusRecordingController.create(context(), tdlib, d.id, d))
      is FileUpload -> SusMeetings.openUploads(context())
    }
  }

  override fun onLongClick(v: View): Boolean {
    val d = (v.tag as? ListItem)?.data as? MeetingData.Recording ?: return false
    if (inSearchMode()) return false // Telegram X's header cannot count a selection over its search field
    select(d, longPress = true)
    return true
  }

  private fun select(r: MeetingData.Recording, longPress: Boolean) {
    if (!r.done) {
      UI.showToast(tr("This recording is still being processed", "Эта запись ещё обрабатывается"), android.widget.Toast.LENGTH_SHORT)
      return
    }
    onSelectionChanged(if (longPress) selection.longPress(r.id) else selection.tap(r.id))
  }

  private fun onSelectionChanged(change: MeetingSelection.Change) {
    when (change) {
      MeetingSelection.Change.OPENED -> {
        openSelectMode(selection.count())
      }
      MeetingSelection.Change.COUNT -> setSelectedCount(selection.count())
      MeetingSelection.Change.CLOSED -> {
        closeSelectMode()
      }
      MeetingSelection.Change.FULL -> UI.showToast(tr("Up to %d meetings in one chat", "Не больше %d встреч в одном чате").format(MeetingSelection.MAX), android.widget.Toast.LENGTH_SHORT)
      MeetingSelection.Change.NONE -> return
    }
    updateChecks()
  }

  /** Check marks on the rows on screen follow the selection (animated, as in Telegram X's chat list). */
  private fun updateChecks() {
    if (!ready) return
    val list = recyclerView ?: return
    for (i in 0 until list.childCount) {
      val row = list.getChildAt(i) as? UploadRowView ?: continue
      val r = (row.tag as? ListItem)?.data as? MeetingData.Recording ?: continue
      row.setIsChecked(selection.contains(r.id), true)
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

  override fun getSelectMenuId(): Int = R.id.menu_suslikMeetingsSelect

  /** One chat whose context is the selected meetings; the selection ends once it opens. */
  private fun askSuslik(button: View?) {
    val ids = selection.ids()
    if (ids.isEmpty() || SusMeetings.isDiscussing) return
    // One chat per tap: the button stays off until the gateway answered (it takes a few seconds).
    button?.isEnabled = false
    button?.alpha = 0.4f
    SusMeetings.discuss(context(), ids, finished = {
      button?.isEnabled = true
      button?.alpha = 1f
    }, open = { chatId ->
      // After the header has left selection (its animation would swallow the push).
      UI.post({ if (!isDestroyed) tdlib.ui().openChat(this, chatId, org.thunderdog.challegram.telegram.TdlibUi.ChatOpenParameters().keepStack()) }, 350)
    }) {
      if (!isDestroyed && inSelectMode()) {
        selection.clear()
        closeSelectMode()
        updateChecks()
      }
    }
  }

  /**
   * The selected meetings as Markdown files to Android's share sheet (SusMeetingShare asks what goes in first). The
   * selection stays, to share again another way or ask Суслик about the same meetings.
   */
  private fun shareSelected() {
    val ids = selection.ids()
    val titles = all.orEmpty().associate { it.id to (it.title ?: it.filename.substringBeforeLast('.')) }
    SusMeetingShare.ask(this, ids) { titles[it] }
  }

  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {
    if (id == R.id.menu_suslikMeetingsSelect) {
      // feature: meetings.export
      header.addButton(menu, R.id.menu_btn_suslikShareMeetings, R.drawable.baseline_share_24, getSelectHeaderIconColorId(), this, Screen.dp(52f))
        .contentDescription = tr("Share the selected meetings as files", "Поделиться выбранными встречами в файлах")
      header.addButton(menu, R.id.menu_btn_suslikAskMeetings, R.drawable.baseline_chat_bubble_24, getSelectHeaderIconColorId(), this, Screen.dp(52f))
        .contentDescription = tr("Ask Суслик about the selected meetings", "Спросить Суслика о выбранных встречах")
      return
    }
    if (id == R.id.menu_suslikMeetings) {
      header.addButton(menu, R.id.menu_btn_suslikLive, R.drawable.baseline_mic_24, getHeaderIconColorId(), this, Screen.dp(49f))
        .contentDescription = tr("Live meeting", "Встреча вживую")
      header.addButton(menu, R.id.menu_btn_suslikMap, R.drawable.baseline_map_24, getHeaderIconColorId(), this, Screen.dp(49f))
      header.addSearchButton(menu, this)
    }
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    when (id) {
      R.id.menu_btn_search -> openSearchMode()
      R.id.menu_btn_suslikMap -> SusMeetings.openMap(context(), null)
      R.id.menu_btn_suslikLive -> (context() as? org.thunderdog.challegram.MainActivity)?.let { me.jagajaga.suslik.live.SusLiveController.open(it) }
      R.id.menu_btn_suslikAskMeetings -> askSuslik(view)
      R.id.menu_btn_suslikShareMeetings -> shareSelected()
    }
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

/** meeting-sync's [UploadBook.mb] in the phone's language: "4,2" in Russian, as "из … МБ" around it. */
internal fun uploadMb(bytes: Long): String = UploadBook.mb(bytes).let { if (isRu()) it.replace('.', ',') else it }

/** meeting-sync's [UploadBook.speed] in the phone's language ("5,1 МБ/с" next to "24 из 38 МБ", not "5.1 MB/s"). */
internal fun uploadSpeed(bytesPerSec: Long): String = UploadBook.speed(bytesPerSec).let {
  if (!isRu()) it else it.replace('.', ',').replace(" MB/s", " МБ/с").replace(" KB/s", " КБ/с")
}

private fun isRu() = java.util.Locale.getDefault().language == "ru"
