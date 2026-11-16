/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.files.SusFilesController
import me.jagajaga.suslik.meetings.MeetingData
import me.jagajaga.suslik.settings.tr
import me.vkryl.android.widget.FrameLayoutFix
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.ui.ListItem

/**
 * The chat's info page (the Mac's inspector column), from a tap on the chat's header: the person the chat is about,
 * the meetings it discusses, the chats it was made from (a merged chat), and the chat's files on their own tab. A tap
 * opens the person, the recording or the chat. The profile-style page of Suslik (ui/SusProfilePager), as the person
 * and recording pages.
 */
// feature: chat.inspector
class SusChatInfoController(context: Context, tdlib: Tdlib) : SusProfilePager(context, tdlib) {
  companion object {
    const val ABOUT = 0
    const val FILES = 1

    @JvmStatic
    fun create(context: Context, tdlib: Tdlib, chatId: Long) = SusChatInfoController(context, tdlib).also { it.chatId = chatId }

    /** The person page this chat was opened from (SusPersonController keeps "chat:<person>" → chat id), or null. */
    fun personOf(context: Context, chatId: Long): String? {
      val prefs = context.getSharedPreferences("suslik_people", Context.MODE_PRIVATE)
      for ((k, v) in prefs.all) if (k.startsWith("chat:") && (v as? Long) == chatId) return k.removePrefix("chat:")
      return null
    }
  }

  private var chatId: Long = 0L
  private var meetingTitles: Map<String, String> = emptyMap()
  private var files: SusFilesController? = null
  private var filesView: FrameLayoutFix? = null

  override fun getId(): Int = R.id.controller_suslikChatInfo
  override fun getChatId(): Long = chatId
  override fun getName(): CharSequence = tdlib.chatTitle(chatId)

  override fun tabTitles(): List<String> = listOf(tr("About", "О чате"), tr("Files", "Файлы"))
  override fun filledHeader(view: android.widget.TextView) = me.jagajaga.suslik.people.PeopleText.filledHeader(view, this)

  override fun screenTab(tab: Int): Pair<View, ViewController<*>>? {
    if (tab != FILES) return null
    val f = files ?: SusFilesController(context(), tdlib, chatId, tdlib.chatTitle(chatId)).also { files = it }
    val wrap = filesView ?: FrameLayoutFix(context()).also { filesView = it }
    wrap.removeAllViews()
    val v = f.getValue()
    (v.parent as? ViewGroup)?.removeView(v)
    wrap.addView(v, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    return wrap to f
  }

  override fun onViewReady(content: FrameLayoutFix) {
    val chat = tdlib.chat(chatId)
    setHeader(tdlib.chatTitle(chatId), subtitle())
    setCover(tdlib.chatAccentColor(chat), tdlib.chatLetters(chatId))
    setRows(ABOUT, rows())
    refreshTab(FILES)
    val ids = SusEngine.chatMeetings(chatId)
    if (ids.isNotEmpty()) {
      MeetingData.get("/v1/recordings?limit=500") { o, _ ->
        if (isDestroyed || o == null) return@get
        meetingTitles = MeetingData.parseList(o).associate { it.id to (it.title ?: it.filename) }
        setRows(ABOUT, rows())
      }
    }
  }

  private fun subtitle(): String {
    val parts = ArrayList<String>()
    if ("telegram" == SusEngine.chatOrigin(chatId)) parts += tr("From Telegram, read-only", "Из Telegram, только чтение")
    val meetings = SusEngine.chatMeetings(chatId).size
    if (meetings == 1) parts += tr("About a meeting", "О встрече") else if (meetings > 1) parts += tr("About %d meetings", "О встречах: %d").format(meetings)
    val sources = SusEngine.chatSources(chatId).size
    if (sources > 0) parts += SusMeetingBar.sourcesTitle(sources)
    return parts.joinToString(" · ").ifEmpty { tr("Chat with Suslik", "Чат с Сусликом") }
  }

  // A section's title stands above its card (as the person page's dossier): inside it, the title's own band covered
  // the card's rounded top.
  private fun rows(): List<ListItem> = buildList {
    val person = personOf(context(), chatId)
    val meetings = SusEngine.chatMeetings(chatId)
    val sources = SusEngine.chatSources(chatId)
    if (person != null) {
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, tr("Person", "Человек"), false).setTextColorId(ColorId.textNeutral))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikChatInfoPerson, R.drawable.baseline_person_24, tdlib.chatTitle(chatId), false)
        .setStringValue(tr("Open the person's page", "Открыть страницу человека")).setData(person))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    if (meetings.isNotEmpty()) {
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, if (meetings.size == 1) tr("Meeting", "Встреча") else tr("Meetings", "Встречи"), false).setTextColorId(ColorId.textNeutral))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      meetings.forEachIndexed { i, id ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikChatInfoMeeting, R.drawable.baseline_graphic_eq_24, meetingTitles[id] ?: tr("Recording", "Запись"), false)
          .setStringValue(tr("Recording, transcript and notes", "Запись, расшифровка и заметки")).setData(id))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    if (sources.isNotEmpty()) {
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, tr("Made from these chats", "Собран из чатов"), false).setTextColorId(ColorId.textNeutral))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      sources.forEachIndexed { i, id ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikChatInfoSource, R.drawable.baseline_forum_24, tdlib.chatTitle(id), false)
          .setStringValue(tr("Open the chat", "Открыть чат")).setData(id))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikChatInfoFolders, R.drawable.baseline_folder_24, tr("Folders", "Папки"), false)
      .setStringValue(tr("Which folders the chat is in", "В каких папках чат")))
    if ("telegram" != SusEngine.chatOrigin(chatId)) {
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikChatInfoRename, R.drawable.baseline_edit_24, tr("Rename", "Переименовать"), false)
        .setStringValue(tdlib.chatTitle(chatId)))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    if (person == null && meetings.isEmpty() && sources.isEmpty()) {
      add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, tr("Not about a person or a meeting: an ordinary chat with Suslik.", "Не о человеке и не о встрече: обычный чат с Сусликом."), false))
    }
  }

  override fun onMoreItemPressed(id: Int) {}

  override fun bindSetting(item: ListItem, view: SettingView) {
    view.setData(item.stringValue)
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem ?: return
    val activity = context() as? MainActivity
    when (v.id) {
      R.id.btn_suslikChatInfoPerson -> (item.data as? String)?.let { id -> activity?.let { SusLinks.route(it, SusLink.person(id)) } }
      R.id.btn_suslikChatInfoMeeting -> (item.data as? String)?.let { id -> activity?.let { SusLinks.route(it, SusLink.meeting(id)) } }
      R.id.btn_suslikChatInfoSource -> (item.data as? Long)?.let { id -> tdlib.ui().openChat(this, id, null) }
      R.id.btn_suslikChatInfoFolders -> SusChatFolders.show(this, chatId)
      R.id.btn_suslikChatInfoRename -> SusActions.rename(this, chatId)
    }
  }

  override fun onFocus() {
    super.onFocus()
    // A rename or a folder change made from here shows on return.
    setHeader(tdlib.chatTitle(chatId), subtitle())
    setRows(ABOUT, rows())
  }
}
