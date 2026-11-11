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
 * and videos in the media viewer, everything else with the app chosen for it), a long press shows it in its chat.
 * [chatId] 0 is every chat (side menu); else one chat's files (its header).
 */
class SusFilesController(context: Context, tdlib: Tdlib, private val chatId: Long = 0L, private val chatTitle: String = "") :
  SusList(context, tdlib), Menu, View.OnLongClickListener {
  override fun getId(): Int = R.id.controller_suslikFiles
  override fun getName(): CharSequence = if (chatId == 0L) tr("Files", "Файлы") else chatTitle.ifEmpty { tr("Files", "Файлы") }
  override fun getMenuId(): Int = R.id.menu_search
  override fun getSearchHint(): Int = R.string.Search

  private var entries: List<FileList.Entry>? = null
  private var chip = 0
  private var query = ""
  /** Photo bubbles fetched for thumbnails, by file id (null while asked). */
  private val thumbs = HashMap<String, TdApi.Message?>()

  private val chips = listOf(
    SusChipsView.Chip(0, tr("All", "Все")),
    SusChipsView.Chip(0, tr("Photos", "Фото")),
    SusChipsView.Chip(0, tr("Documents", "Документы")),
    SusChipsView.Chip(0, tr("Audio", "Аудио")),
  )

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
    "photo" -> R.drawable.baseline_image_24
    "video" -> R.drawable.baseline_videocam_24
    "voice" -> R.drawable.baseline_mic_24
    "audio" -> R.drawable.baseline_music_note_24
    else -> R.drawable.baseline_insert_drive_file_24
  }

  private fun accent(f: FileList.Entry) = when (f.kind) {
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
    view.setSubtitle(listOf(Strings.buildSize(f.size), if (chatId == 0L) f.chatTitle else by).filter { it.isNotEmpty() }.joinToString(" · "))
    view.setTime(rowTime(context(), f.date * 1000))
    view.setHasDot(false)
    if (f.isPhoto && !thumbs.containsKey(f.fileId)) fetchThumb(f)
  }

  /** A photo row's own picture: its bubble's photo (the engine knows the file once it has the message). */
  private fun fetchThumb(f: FileList.Entry) {
    thumbs[f.fileId] = null
    tdlib.client().send(TdApi.GetMessage(f.chatId, f.tdMessageId())) { r ->
      if (r is TdApi.Message) UI.post {
        if (isDestroyed) return@post
        thumbs[f.fileId] = r
        rebuild()
      }
    }
  }

  override fun onCreateView(context: Context, recyclerView: CustomRecyclerView) {
    super.onCreateView(context, recyclerView)
    load()
  }

  private var focusedOnce = false

  override fun onFocus() {
    super.onFocus()
    if (focusedOnce) load() // files sent meanwhile
    focusedOnce = true
  }

  private fun load() {
    val kind = FileList.filterKind(chip)
    val q = query
    api("GET", FileList.path(chatId, kind, q)) { j ->
      if (kind != FileList.filterKind(chip) || q != query) return@api // a newer filter is on its way
      entries = FileList.parse(j.toString())
      android.util.Log.i("Suslik", "files " + (kind ?: "all") + (if (chatId != 0L) " chat=$chatId" else "") + ": " + entries.orEmpty().joinToString(" | ") { it.name + " @" + it.chatTitle })
      rebuild()
    }
  }

  override fun onClick(v: View) {
    val f = (v.tag as? ListItem)?.data as? FileList.Entry ?: return
    open(f)
  }

  /** As its bubble: photos and videos in the media viewer, other files with the app chosen for them. */
  private fun open(f: FileList.Entry) {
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

  /** The chat at the file's message, highlighted, over this list (Back comes here). */
  private fun showInChat(f: FileList.Entry) {
    android.util.Log.i("Suslik", "files show in chat " + f.chatId + " message " + f.messageId)
    tdlib.ui().openChat(this, f.chatId, TdlibUi.ChatOpenParameters().keepStack().highlightMessage(MessageId(f.chatId, f.tdMessageId())))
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
