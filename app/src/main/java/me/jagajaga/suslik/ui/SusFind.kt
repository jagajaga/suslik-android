/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import me.jagajaga.suslik.core.FileList
import me.jagajaga.suslik.core.Find
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.core.TdFactory
import me.jagajaga.suslik.settings.rowTime
import me.jagajaga.suslik.settings.tr
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.mediaview.MediaViewController
import org.thunderdog.challegram.mediaview.data.MediaItem
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.telegram.TdlibUi
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.ui.SettingHolder
import org.thunderdog.challegram.ui.SettingsAdapter
import org.thunderdog.challegram.util.text.Highlight
import org.thunderdog.challegram.util.text.Letters
import org.thunderdog.challegram.widget.BetterChatView
import tgx.td.MessageId
import java.util.Locale

/**
 * Universal search in the chat list's header (Telegram X's search field and result list, Suslik's rows): as you type,
 * a top hit and grouped sections (people, folders, chats, meetings with their moments, files, notes, inbox, messages,
 * actions) from GET /api/v1/find, matches highlighted, a small hint when the match was a typo, the other keyboard
 * layout or the other script, the server's filters as removable chips, "Show all" paging a group in place; recent
 * searches while the field is empty. Opening a result follows its deep link and tells the server (POST /find/opened).
 * Requests, parsing, paging and routing are core/Find (JVM-tested); this draws them with Telegram X's rows.
 * Hosted by TelegramViewController (MainController turns it on); when the server can't answer, Telegram X's own chat
 * and message results show instead.
 */
// feature: search.universal
class SusFind(private val owner: ViewController<*>, private val host: Host) {
  interface Host {
    /** Puts [text] in the search field (the field's change comes back as [onQuery]). */
    fun setQuery(text: String)
    /** Telegram X's chat and message results instead of these (the server can't be reached), or back. */
    fun showTelegramResults(show: Boolean)
    /** The spinner on the field's clear button. */
    fun inProgress(inProgress: Boolean)
    /** A result is opening: the search stays for Back, the keyboard goes. */
    fun beforeOpen()
    fun scrollToTop()
  }

  private val tdlib = owner.tdlib()
  private val ru: Boolean get() = Locale.getDefault().language == "ru"
  private val requests = Find.Requests()
  private var query = ""
  private var result: Find.Result? = null
  /** Groups opened with "Show all" (all their rows, then pages). */
  private val expanded = HashSet<String>()
  /** Groups whose next page is on its way. */
  private val paging = HashSet<String>()
  private val prefs = owner.context().getSharedPreferences("suslik_find", Context.MODE_PRIVATE)
  private val recents = Find.Recents.parse(prefs.getString("recents", null))

  val adapter: SettingsAdapter = object : SettingsAdapter(owner, View.OnClickListener { onClick(it) }, owner) {
    override fun setChatData(item: ListItem, position: Int, chatView: BetterChatView) = bindRow(item, chatView)

    override fun initCustom(parent: ViewGroup): SettingHolder = SettingHolder(SusChipsView(parent.context).apply {
      onChip = { i -> removeChip(i) }
    })

    override fun setCustom(item: ListItem, holder: SettingHolder, position: Int) {
      val chips = result?.chips.orEmpty()
      (holder.itemView as SusChipsView).chips = chips.map { SusChipsView.Chip(R.drawable.baseline_close_18, Find.chipLabel(it, ru)) }
    }

    override fun setValuedSetting(item: ListItem, view: SettingView, isUpdate: Boolean) {
      val it = item.data as? Find.Item ?: return
      val m = it.moment ?: return
      view.setData(m.snippet.ifEmpty { tr("Open the transcript here", "Открыть расшифровку здесь") })
    }
  }

  init {
    adapter.setOnLongClickListener { onLongClick(it) }
  }

  // ------------------------------------------------------------------ query

  fun onOpen() {
    query = ""
    result = null
    expanded.clear()
    rebuild()
  }

  fun onClose() {
    requests.cancel()
    host.inProgress(false)
    query = ""
    result = null
    expanded.clear()
    paging.clear()
  }

  fun onQuery(input: String) {
    val q = input.trim()
    if (q == query && (result != null || q.isEmpty())) return
    query = q
    val seq = requests.begin(q)
    if (q.isEmpty()) {
      result = null
      expanded.clear()
      host.inProgress(false)
      host.showTelegramResults(false)
      rebuild()
      return
    }
    host.inProgress(true)
    UI.post({
      if (!requests.isCurrent(seq)) return@post
      SusApi.call("GET", Find.path(q), null) { json, err ->
        UI.post {
          if (!requests.isCurrent(seq) || owner.isDestroyed) return@post // a newer query is on its way: this answer is stale
          host.inProgress(false)
          val parsed = json?.let { runCatching { Find.parse(it) }.getOrNull() }
          if (parsed == null) {
            android.util.Log.w("Suslik", "find: no answer (" + (err ?: "unreadable") + "), Telegram X's results")
            host.showTelegramResults(true)
            return@post
          }
          android.util.Log.i("Suslik", "find: " + parsed.groups.joinToString(" ") { it.type + "=" + it.items.size } + " in " + parsed.tookMs + " ms")
          val fresh = result?.text != parsed.text
          result = parsed
          expanded.clear()
          paging.clear()
          host.showTelegramResults(false)
          rebuild()
          if (fresh) host.scrollToTop()
        }
      }
    }, Find.DEBOUNCE_MS)
  }

  /** "Show all": the group's own page (its type, more rows), then "Show more" while the server has more. */
  private fun loadMore(type: String) {
    val r = result ?: return
    val g = r.group(type) ?: return
    expanded.add(type)
    if (!g.more || g.cursor.isEmpty() || !paging.add(type)) {
      rebuild()
      return
    }
    rebuild()
    val q = query
    SusApi.call("GET", Find.pagePath(q, type, g.cursor), null) { json, err ->
      UI.post {
        paging.remove(type)
        val base = result
        if (owner.isDestroyed || q != query || base == null) return@post
        if (json == null) {
          UI.showToast(err ?: "?", Toast.LENGTH_SHORT)
          rebuild()
          return@post
        }
        result = runCatching { Find.appendPage(base, type, json) }.getOrDefault(base)
        rebuild()
      }
    }
  }

  private fun removeChip(index: Int) {
    val chip = result?.chips?.getOrNull(index) ?: return
    host.setQuery(Find.removeChip(owner.lastSearchInput, chip))
  }

  // ------------------------------------------------------------------ rows

  private fun rebuild() {
    adapter.setItems(rows(), false)
  }

  private fun rows(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val r = result
    if (query.isEmpty()) {
      val list = recents.list()
      if (list.isEmpty()) {
        add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0,
          tr("Search people, meetings, files, notes, chats and messages", "Ищите людей, встречи, файлы, заметки, чаты и сообщения"), false))
        return@buildList
      }
      add(ListItem(ListItem.TYPE_HEADER_WITH_ACTION, R.id.btn_suslikFindRecentsHeader, R.drawable.baseline_clear_all_24, tr("Recent searches", "Недавние запросы"), false))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      list.forEachIndexed { i, q ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR_FULL))
        add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikFindRecent, R.drawable.baseline_history_24, q, false).setData(q))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      return@buildList
    }
    if (r == null) return@buildList // the first answer is on its way (the clear button spins)
    if (r.chips.isNotEmpty()) add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikFindChips))
    if (r.isEmpty) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, SusStrings.get(SusStrings.NOTHING_FOUND), false))
      return@buildList
    }
    r.topHit?.let { top ->
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, tr("Top hit", "Лучшее совпадение"), false))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      addItem(top)
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    for (g in r.groups) {
      val shown = r.shown(g)
      if (shown.isEmpty() && !g.more) continue
      val open = g.type in expanded
      val rows = if (open) shown else shown.take(Find.LIMIT)
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, Find.groupTitle(g.type, ru, g.title), false))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      rows.forEachIndexed { i, item ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        addItem(item)
      }
      when {
        g.type in paging -> {
          if (rows.isNotEmpty()) add(ListItem(ListItem.TYPE_SEPARATOR_FULL))
          add(ListItem(ListItem.TYPE_PROGRESS))
        }
        !open && g.more -> {
          if (rows.isNotEmpty()) add(ListItem(ListItem.TYPE_SEPARATOR_FULL))
          val label = if (g.total > rows.size) tr("Show all", "Показать все") + " (" + g.total + ")" else tr("Show all", "Показать все")
          add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikFindMore, R.drawable.baseline_keyboard_arrow_down_24, label, false).setData(g.type).setTextColorId(ColorId.textNeutral))
        }
        open && g.more -> {
          if (rows.isNotEmpty()) add(ListItem(ListItem.TYPE_SEPARATOR_FULL))
          add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikFindMore, R.drawable.baseline_keyboard_arrow_down_24, tr("Show more", "Показать ещё"), false).setData(g.type).setTextColorId(ColorId.textNeutral))
        }
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
  }

  /** A result's row, and under a meeting its best moment in the transcript ("at 12:34 · …"), which opens there. */
  private fun MutableList<ListItem>.addItem(item: Find.Item) {
    add(ListItem(ListItem.TYPE_CHAT_BETTER, R.id.btn_suslikFindItem).setData(item).setStringValue(item.ref))
    val m = item.moment ?: return
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikFindMoment, R.drawable.baseline_mic_24,
      (if (ru) "На " else "At ") + Find.clock(m.t), false).setData(item))
  }

  /** The picture, accent and letters each kind of result has (as their own pages show them). */
  private fun look(item: Find.Item): AvatarPlaceholder.Metadata {
    fun meta(accent: Int, emoji: String) = AvatarPlaceholder.Metadata(tdlib.accentColor(accent), Letters(emoji))
    return when (item.type) {
      Find.PERSON -> AvatarPlaceholder.Metadata(me.jagajaga.suslik.people.PeopleText.accent(tdlib, item.personId.ifEmpty { item.ref }, null),
        Letters(me.jagajaga.suslik.people.People.initials(item.title)))
      Find.MEETING -> me.jagajaga.suslik.meetings.MeetingLook.of(item.emoji, item.meetingId.ifEmpty { item.ref }).let { (e, a) -> meta(a, e) }
      Find.FOLDER -> meta(3, item.emoji.ifEmpty { "📁" })
      Find.FILE -> AvatarPlaceholder.Metadata(tdlib.accentColor(4), if (item.mime.startsWith("image/")) R.drawable.baseline_image_24 else R.drawable.baseline_insert_drive_file_24)
      Find.NOTE -> meta(1, "📝")
      Find.INBOX -> meta(5, "🔔")
      Find.ACTION -> AvatarPlaceholder.Metadata(tdlib.accentColor(6), actionIcon(item))
      else -> meta(2, item.emoji.ifEmpty { "💬" })
    }
  }

  private fun actionIcon(item: Find.Item): Int = when (SusLink.parse(item.deepLink)?.kind) {
    SusLink.Kind.NEW_CHAT, SusLink.Kind.NEW_FOLDER -> R.drawable.baseline_add_24
    SusLink.Kind.SETTINGS -> R.drawable.baseline_settings_24
    SusLink.Kind.INBOX -> R.drawable.baseline_notifications_24
    SusLink.Kind.MEETING -> R.drawable.baseline_mic_24
    SusLink.Kind.PEOPLE -> R.drawable.baseline_person_24
    SusLink.Kind.NOTE, SusLink.Kind.WORKSPACE -> R.drawable.baseline_description_24
    SusLink.Kind.FILES -> R.drawable.baseline_folder_24
    SusLink.Kind.GRAPHS -> R.drawable.baseline_bubble_chart_24
    SusLink.Kind.MEMORY -> R.drawable.baseline_psychology_24
    else -> R.drawable.baseline_search_24
  }

  private fun bindRow(listItem: ListItem, view: BetterChatView) {
    val item = listItem.data as? Find.Item ?: return
    view.tag = listItem
    val chat = if (item.chatId != 0L && (item.type == Find.CHAT || item.type == Find.MESSAGE)) tdlib.chat(item.chatId) else null
    if (chat != null) view.setAvatar(tdlib.chatAvatar(item.chatId), tdlib.chatPlaceholderMetadata(chat, false))
    else view.setAvatar(null, look(item))
    val title = Find.title(item, ru)
    view.setTitle(title, if (title == item.title) Highlight.ofRanges(item.titleHighlights, 0) else null)
    val line = Find.subtitleLine(item, ru)
    view.setNoSubtitle(line.text.isEmpty())
    view.setSubtitle(line.text, Highlight.ofRanges(line.ranges, 0))
    // Why a match was not literal, once: on the top hit, and on another row only when its reason differs. On every row
    // ("layout" ×12) it cut each snippet short for a word that said the same thing (visual QA 2026-11-16, qa-search-08/09).
    val why = Find.whyHint(item, ru)
    val top = result?.topHit
    view.setSideText(if (why != null && (top == null || item === top || why != Find.whyHint(top, ru))) why else null)
    view.setTime(if (item.at > 0 && item.type != Find.PERSON && item.type != Find.FOLDER && item.type != Find.ACTION) rowTime(owner.context(), item.at * 1000) else "")
    view.setHasDot(false)
  }

  // ------------------------------------------------------------------ taps

  private fun onClick(v: View) {
    val item = v.tag as? ListItem ?: return
    when (item.id) {
      R.id.btn_suslikFindItem -> (item.data as? Find.Item)?.let { open(it, Find.link(it)) }
      R.id.btn_suslikFindMoment -> (item.data as? Find.Item)?.let { open(it, Find.momentLink(it)) }
      R.id.btn_suslikFindMore -> (item.data as? String)?.let { loadMore(it) }
      R.id.btn_suslikFindRecent -> (item.data as? String)?.let { host.setQuery(it) }
      R.id.btn_suslikFindRecentsHeader -> owner.showOptions(tr("Clear recent searches?", "Очистить недавние запросы?"),
        intArrayOf(R.id.btn_delete, R.id.btn_cancel), arrayOf(tr("Clear", "Очистить"), tr("Cancel", "Отмена")),
        intArrayOf(ViewController.OptionColor.RED, ViewController.OptionColor.NORMAL), intArrayOf(R.drawable.baseline_delete_24, R.drawable.baseline_cancel_24)) { _, id ->
        if (id == R.id.btn_delete) {
          recents.clear()
          saveRecents()
          rebuild()
        }
        true
      }
    }
  }

  private fun onLongClick(v: View): Boolean {
    val item = v.tag as? ListItem ?: return false
    if (item.id != R.id.btn_suslikFindRecent) return false
    val q = item.data as? String ?: return false
    owner.showOptions(q, intArrayOf(R.id.btn_delete, R.id.btn_cancel), arrayOf(tr("Remove from recents", "Убрать из недавних"), tr("Cancel", "Отмена")),
      intArrayOf(ViewController.OptionColor.RED, ViewController.OptionColor.NORMAL), intArrayOf(R.drawable.baseline_delete_24, R.drawable.baseline_cancel_24)) { _, id ->
      if (id == R.id.btn_delete) {
        recents.remove(q)
        saveRecents()
        rebuild()
      }
      true
    }
    return true
  }

  private fun saveRecents() {
    prefs.edit().putString("recents", recents.toJson()).apply()
  }

  /** Follows the result's link; the server learns it was opened (frecency), the query joins the recent searches. */
  private fun open(item: Find.Item, link: SusLink?) {
    recents.add(query)
    saveRecents()
    SusApi.call("POST", Find.OPENED_PATH, Find.openedBody(item.ref)) { _, err -> if (err != null) android.util.Log.w("Suslik", "find opened: $err") }
    android.util.Log.i("Suslik", "find open " + item.ref + " -> " + (link?.toUri() ?: "nothing"))
    if (link == null) {
      UI.showToast(tr("Can't open this result", "Не удалось открыть результат"), Toast.LENGTH_SHORT)
      return
    }
    val activity = owner.context() as? MainActivity ?: return
    host.beforeOpen()
    when (link.kind) {
      // As a chat opens from the chat list: unread stays unread past what comes on screen; a message is scrolled to
      // and highlighted.
      SusLink.Kind.CHAT -> {
        val params = TdlibUi.ChatOpenParameters().keepStack()
        if (link.messageId > 0) params.highlightMessage(MessageId(link.chatId, TdFactory.toTdMessageId(link.messageId)))
        tdlib.ui().openChat(owner, link.chatId, params)
      }
      SusLink.Kind.NEW_CHAT -> SusActions.newChat(owner)
      SusLink.Kind.FILE -> openFile(item, link.id)
      else -> SusLinks.route(activity, link)
    }
  }

  /** A file as its bubble opens it (photos and videos in the media viewer, others with their app); the Files page when
   *  the server names no chat for it. */
  private fun openFile(item: Find.Item, fileId: String?) {
    val activity = owner.context() as? MainActivity ?: return
    if (item.chatId == 0L || fileId.isNullOrEmpty()) {
      SusLinks.route(activity, SusLink.files())
      return
    }
    SusApi.call("GET", FileList.path(item.chatId, null, item.title), null) { json, err ->
      val entry = json?.let { runCatching { FileList.parse(JSONObject(it).toString()) }.getOrNull() }?.firstOrNull { it.fileId == fileId }
      if (entry == null) {
        UI.post { if (!owner.isDestroyed) SusLinks.route(activity, SusLink.files()) }
        if (err != null) android.util.Log.w("Suslik", "find file: $err")
        return@call
      }
      tdlib.client().send(TdApi.GetMessage(entry.chatId, entry.tdMessageId())) { r ->
        UI.post {
          if (owner.isDestroyed) return@post
          if (r !is TdApi.Message) {
            UI.showToast((r as? TdApi.Error)?.message ?: tr("The file is not available", "Файл недоступен"), Toast.LENGTH_SHORT)
            return@post
          }
          if (r.content is TdApi.MessagePhoto || r.content is TdApi.MessageVideo) {
            MediaItem.valueOf(owner.context(), tdlib, r)?.let { MediaViewController.openFromMedia(owner, it, null, false) }
          } else {
            SusShare.openWith(owner, r)
          }
        }
      }
    }
  }
}
