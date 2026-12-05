/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.favourites

import android.content.Context
import android.graphics.Canvas
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.core.TdFactory
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.rowTime
import me.jagajaga.suslik.ui.SusStrings
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.loader.ImageFile
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.support.RippleSupport
import tgx.td.MessageId
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.telegram.TdlibUi
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.BetterChatView

/** One starred message: its chat, when it was starred, and what it says (gateway GET /api/v1/favourites). */
data class Favourite(val chatId: Long, val chatTitle: String, val messageId: Long, val at: Long, val preview: String, val fromBot: Boolean,
  /** 0, or the subtitle icon for a message with a photo or a file (as the chat list shows it). */
  val icon: Int = 0) {
  companion object {
    fun parse(j: JSONObject): Favourite {
      val m = j.getJSONObject("message")
      val atts = m.optJSONArray("attachments")
      // As the message reads, without its Markdown (no backticks or asterisks in the row).
      val text = me.jagajaga.suslik.core.Markdown.parse(m.optString("text", "")).text.replace(Regex("\\s+"), " ").trim()
      val file = if (atts != null && atts.length() > 0) atts.getJSONObject(0) else null
      // The file's name with Telegram X's subtitle icon (an emoji there did not always draw: a blank gap at 1080 px).
      val icon = when {
        file == null -> 0
        file.optString("mimeType").startsWith("image/") -> R.drawable.baseline_camera_alt_16
        else -> R.drawable.baseline_insert_drive_file_16
      }
      val preview = listOf(file?.optString("name", "") ?: "", text).filter { it.isNotEmpty() }.joinToString(" · ")
      return Favourite(j.getLong("chatId"), j.optString("chatTitle", ""), m.getLong("id"), j.optLong("favouritedAt", m.optLong("date")),
        preview, m.optString("role") != "user", icon)
    }
  }
}

/**
 * Favourites (side menu): every starred message, newest star first, in chat-list rows (the chat's picture and title,
 * the message under it, when it was starred). Tap opens the chat at the message; swipe left takes the star off.
 */
// feature: chat.favourites
class SusFavouritesController(context: Context, tdlib: Tdlib) : SusList(context, tdlib), Menu {
  override fun getId(): Int = R.id.controller_suslikFavourites
  override fun getName(): CharSequence = SusStrings.get(SusStrings.FAVOURITES)
  override fun getMenuId(): Int = R.id.menu_search
  override fun getSearchHint(): Int = R.string.Search

  private var all: List<Favourite>? = null
  private var query = ""

  private fun visible(): List<Favourite> = all.orEmpty().filter {
    query.isEmpty() || it.chatTitle.contains(query, true) || it.preview.contains(query, true)
  }

  override fun items(): List<ListItem> = buildList {
    val rows = visible()
    if (all != null && rows.isEmpty()) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, SusStrings.get(if (query.isEmpty()) SusStrings.FAV_EMPTY else SusStrings.NOTHING_FOUND), false))
    }
    rows.forEachIndexed { i, f ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikFavouriteRow).setData(f))
    }
  }

  override fun createRow(): View = BetterChatView(context(), tdlib).apply {
    id = R.id.btn_suslikFavouriteRow
    layoutParams = RecyclerView.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(80f))
    Views.setClickable(this)
    RippleSupport.setSimpleWhiteBackground(this, this@SusFavouritesController)
    setOnClickListener(this@SusFavouritesController)
    setSubtitleLines(2)
    attach()
  }

  override fun bindRow(item: ListItem, view: View) {
    val row = view as BetterChatView
    val f = item.data as Favourite
    view.tag = item
    val chat = tdlib.chat(f.chatId)
    val photo = chat?.photo?.small
    row.setAvatar(if (photo != null) ImageFile(tdlib, photo) else null, tdlib.chatPlaceholderMetadata(f.chatId, false))
    row.setTitle(f.chatTitle.ifEmpty { chat?.title ?: "" })
    row.setSubtitleIcon(f.icon, ColorId.chatListIcon)
    row.setSubtitle(f.preview)
    row.setTime(rowTime(context(), f.at * 1000))
    row.setHasDot(false)
  }

  // feature: chats.sync.pins_favourites
  /** A star given or taken here or on another device: the list changes at once, without reloading. */
  private val starListener = SusEngine.FavouritesListener { chatId, messageId, on, entry ->
    UI.post { onStar(chatId, messageId, on, entry) }
  }

  override fun onCreateView(context: Context, recyclerView: CustomRecyclerView) {
    super.onCreateView(context, recyclerView)
    attachSwipe(recyclerView)
    SusEngine.addFavouritesListener(starListener)
    load()
  }

  override fun destroy() {
    SusEngine.removeFavouritesListener(starListener)
    super.destroy()
  }

  private fun onStar(chatId: Long, messageId: Long, on: Boolean, entry: String?) {
    val list = all ?: return
    var next = list.filterNot { it.chatId == chatId && it.messageId == messageId }
    if (on && entry != null) {
      val item = runCatching { Favourite.parse(JSONObject(entry)) }.getOrNull()
      if (item != null) next = (next + item).sortedByDescending { it.at }
    }
    if (next != list) {
      all = next
      rebuild()
    }
  }

  /** The server's list with the stars still waiting on this phone (made offline) put over it. */
  private fun withWaitingStars(list: List<Favourite>): List<Favourite> {
    val waiting = runCatching { org.json.JSONArray(SusEngine.pendingStarsJson()) }.getOrNull() ?: return list
    var out = list
    for (i in 0 until waiting.length()) {
      val w = waiting.getJSONObject(i)
      val chatId = w.getLong("chatId")
      val messageId = w.getLong("messageId")
      out = out.filterNot { it.chatId == chatId && it.messageId == messageId }
      val entry = w.optJSONObject("entry")
      if (w.optBoolean("on") && entry != null) runCatching { Favourite.parse(entry) }.getOrNull()?.let { out = out + it }
    }
    return out.sortedByDescending { it.at }
  }

  private var focusedOnce = false

  override fun onFocus() {
    super.onFocus()
    if (focusedOnce) load() // a star set or taken off in a chat meanwhile
    focusedOnce = true
  }

  /** The list is the page: with nothing saved, a failed load says so instead of a spinner. */
  override val pageLoads: Boolean get() = true

  private fun load() = api("GET", "/api/v1/favourites") { j ->
    val arr = j.getJSONArray("favourites")
    all = withWaitingStars((0 until arr.length()).map { Favourite.parse(arr.getJSONObject(it)) })
    android.util.Log.i("Suslik", "favourites: " + all.orEmpty().joinToString(" | ") { it.chatTitle + ": " + it.preview.take(40) })
    rebuild()
  }

  private fun unstar(f: Favourite) {
    all = all?.filter { it != f }
    rebuild()
    tdlib.client().send(SusFunctions.SetFavourite(f.chatId, TdFactory.toTdMessageId(f.messageId), false)) { r ->
      UI.post {
        if (r is TdApi.Error) {
          UI.showToast(me.jagajaga.suslik.core.PlainReason.of(r, null), Toast.LENGTH_SHORT)
          load()
        } else {
          UI.showToast(SusStrings.get(SusStrings.FAV_REMOVED), Toast.LENGTH_SHORT)
        }
      }
    }
  }

  /** Telegram X's remove swipe to the left takes the star off. */
  private fun attachSwipe(list: RecyclerView) {
    ItemTouchHelper(object : ItemTouchHelper.Callback() {
      private fun entry(h: RecyclerView.ViewHolder) = (h.itemView.tag as? ListItem)?.data as? Favourite

      override fun getMovementFlags(rv: RecyclerView, h: RecyclerView.ViewHolder): Int =
        if (entry(h) == null) 0 else makeMovementFlags(0, ItemTouchHelper.LEFT)

      override fun onMove(rv: RecyclerView, a: RecyclerView.ViewHolder, b: RecyclerView.ViewHolder) = false

      override fun getSwipeThreshold(h: RecyclerView.ViewHolder) = Screen.dp(68f).toFloat() / h.itemView.measuredWidth

      override fun onChildDraw(c: Canvas, rv: RecyclerView, h: RecyclerView.ViewHolder, dX: Float, dY: Float, state: Int, active: Boolean) {
        (h.itemView as BetterChatView).setRemoveDx(minOf(0f, dX))
      }

      override fun onSwiped(h: RecyclerView.ViewHolder, direction: Int) {
        val f = entry(h) ?: return
        (h.itemView as BetterChatView).onRemoveSwipe()
        unstar(f)
      }
    }).attachToRecyclerView(list)
  }

  override fun onClick(v: View) {
    val f = (v.tag as? ListItem)?.data as? Favourite ?: return
    // Over this list (Back comes here), scrolled to the message and highlighting it.
    tdlib.ui().openChat(this, f.chatId, TdlibUi.ChatOpenParameters().keepStack().highlightMessage(MessageId(f.chatId, TdFactory.toTdMessageId(f.messageId))))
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
