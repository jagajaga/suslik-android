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
import me.jagajaga.meetingsync.FileUpload
import me.jagajaga.meetingsync.Prefs
import me.jagajaga.meetingsync.UploadBook
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.UploadRowView
import me.jagajaga.suslik.settings.rowTime
import me.jagajaga.suslik.settings.tr
import org.thunderdog.challegram.R
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.navigation.BackHeaderButton
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.telegram.TdlibAccentColor
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.util.text.Letters
import org.thunderdog.challegram.v.CustomRecyclerView

/**
 * Meetings (design 03): recordings in chat-list rows, newest recording first, with their picture, title, summary,
 * date and length; this phone's upload in progress on top with its ring; map and search in the header.
 */
class SusMeetingsController(context: Context, tdlib: Tdlib) : SusList(context, tdlib), Menu {
  override fun getId(): Int = R.id.controller_suslikMeetings
  override fun getName(): CharSequence = tr("Meetings", "Встречи")
  override fun getBackButton(): Int = BackHeaderButton.TYPE_MENU
  override fun getMenuId(): Int = R.id.menu_suslikMeetings
  override fun getSearchHint(): Int = R.string.Search

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var all: List<MeetingData.Recording>? = null
  private var error: String? = null
  private var query = ""

  private fun uploading(): FileUpload? = Prefs(context()).uploads().values
    .filter { it.state == FileUpload.State.Uploading || it.state == FileUpload.State.Retrying || it.state == FileUpload.State.WaitingNetwork }
    .maxByOrNull { it.updated }

  private fun visible(): List<MeetingData.Recording> = all.orEmpty().filter {
    query.isEmpty() || (it.title ?: it.filename).contains(query, true) || it.summary?.contains(query, true) == true ||
      it.place?.contains(query, true) == true || it.event?.contains(query, true) == true
  }.sortedByDescending { it.start ?: 0L }

  override fun items(): List<ListItem> = buildList {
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
    attach()
  }

  override fun bindRow(item: ListItem, view: View) {
    val row = view as UploadRowView
    view.tag = item
    when (val d = item.data) {
      is FileUpload -> {
        row.layoutParams.height = Screen.dp(72f)
        row.setSubtitleLines(1)
        row.setTitle(d.name.substringBeforeLast('.'))
        val size = d.uploadSize ?: d.size
        row.setSubtitle(buildList {
          add(tr("%s of %s MB", "%s из %s МБ").format(UploadBook.mb(d.sent), UploadBook.mb(size)))
          d.speed?.takeIf { it > 0 && d.state == FileUpload.State.Uploading }?.let { add(UploadBook.speed(it)) }
        }.joinToString(" · "))
        row.setTime(when (d.state) {
          FileUpload.State.WaitingNetwork -> tr("Waiting for network", "Ждёт сеть")
          FileUpload.State.Retrying -> tr("Retrying", "Повтор")
          else -> tr("Uploading", "Загрузка")
        })
        row.setSideText(null)
        row.setAvatar(null, AvatarPlaceholder.Metadata(TdlibAccentColor(TdlibAccentColor.InternalId.PLACEHOLDER), R.drawable.baseline_file_upload_24))
        row.progress = if (size > 0) (d.sent.toFloat() / size).coerceIn(0f, 1f) else 0f
        row.id = R.id.btn_suslikMeetingUpload
      }
      is MeetingData.Recording -> {
        row.layoutParams.height = Screen.dp(80f)
        row.setSubtitleLines(2)
        val (emoji, accent) = MeetingLook.of(d)
        row.setAvatar(null, AvatarPlaceholder.Metadata(tdlib.accentColor(accent), Letters(emoji)))
        row.setTitle(d.title ?: d.filename.substringBeforeLast('.'))
        row.setSubtitle(d.summary ?: MeetingLook.status(d))
        row.setTime(d.start?.let { rowTime(context(), it) } ?: "")
        row.setSideText(d.duration?.let { MeetingData.length(it) })
        row.progress = null
        row.id = R.id.btn_suslikMeetingRow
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
  }

  private fun load() = MeetingData.get("/v1/recordings?limit=500") { o, err ->
    if (isDestroyed) return@get
    if (o != null) {
      all = MeetingData.parseList(o)
      error = null
    } else if (all == null) {
      all = emptyList()
      error = err
    }
    rebuild()
  }

  override fun onClick(v: View) {
    when (val d = (v.tag as? ListItem)?.data) {
      is MeetingData.Recording -> navigateTo(SusRecordingController.create(context(), tdlib, d.id, d))
      is FileUpload -> SusMeetings.openUploads(context())
    }
  }

  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {
    if (id == R.id.menu_suslikMeetings) {
      header.addButton(menu, R.id.menu_btn_suslikMap, R.drawable.baseline_map_24, getHeaderIconColorId(), this, Screen.dp(49f))
      header.addSearchButton(menu, this)
    }
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    when (id) {
      R.id.menu_btn_search -> openSearchMode()
      R.id.menu_btn_suslikMap -> SusMeetings.openMap(context(), null)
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
