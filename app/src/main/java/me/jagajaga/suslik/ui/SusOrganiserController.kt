/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.view.View
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.suslik.core.SusOrganiser
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.addCard
import org.thunderdog.challegram.R
import org.thunderdog.challegram.loader.ImageFile
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.widget.BetterChatView

/**
 * The organiser's preview to approve, as Tidy up's screen: the server's words on top, then one row per chat (its
 * avatar, its title, and why with when he last opened it), all ticked; a tap unticks one. "Archive 3 chats" sends the
 * unticked ones as exclude (they become Keep visible) and closes at once (the chat list's pill follows the archiving);
 * "Not now" hides the chat list's pill until the preview changes.
 */
// feature: chats.organiser
class SusOrganiserController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikOrganiser
  override fun getName(): CharSequence = "Archive unused chats"

  /** The ticked chats (every one at first; the preview's new chats come ticked). */
  private val ticked = LinkedHashSet<Long>()
  private var seen = HashSet<Long>()
  private var sending = false

  private fun preview(): SusOrganiser.Preview? = SusChatOrganiser.view().offer()

  private val onChange: () -> Unit = {
    if (!isDestroyed && !sending) {
      rebuild()
      logRows()
    }
  }

  override fun items(): List<ListItem> = buildList {
    val p = preview()
    if (p == null) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, "Nothing to archive right now", false))
      return@buildList
    }
    for (it in p.items) if (seen.add(it.chatId)) ticked.add(it.chatId)
    ticked.retainAll(p.items.map { it.chatId }.toSet())
    add(ListItem(ListItem.TYPE_HEADER_MULTILINE, 0, 0, p.text.ifEmpty { "Suslik can archive these chats" }, false).setTextColorId(ColorId.textNeutral))
    val rows = ArrayList<ListItem>()
    for (it in p.items) rows.add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikOrganiserRow).setData(it))
    rows.add(archiveRow(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikOrganiserArchive, R.drawable.baseline_archive_24, "", false)))
    rows.add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikOrganiserNotNow, R.drawable.baseline_close_24, "Not now", false))
    addCard(rows)
    add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0,
      "Archived chats stay in the Archive with the reason. Unticked ones stay where they are, and Suslik keeps them visible.", false))
  }

  /** "Archive 3 chats", in the accent while one is ticked (else grey: a tap says why). */
  private fun archiveRow(item: ListItem): ListItem {
    item.setString(SusOrganiser.archiveLabel(ticked.size))
    item.setTextColorId(if (ticked.isNotEmpty()) ColorId.textNeutral else ColorId.textLight)
    return item
  }

  override fun createRow(): View = BetterChatView(context(), tdlib).apply {
    id = R.id.btn_suslikOrganiserRow
    layoutParams = RecyclerView.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(80f))
    Views.setClickable(this)
    RippleSupport.setSimpleWhiteBackground(this, this@SusOrganiserController)
    setOnClickListener(this@SusOrganiserController)
    attach()
  }

  override fun bindRow(item: ListItem, view: View) {
    val row = view as BetterChatView
    val it = item.data as? SusOrganiser.Item ?: return
    view.tag = item
    val photo = tdlib.chat(it.chatId)?.photo?.small
    row.setAvatar(if (photo != null) ImageFile(tdlib, photo) else null, tdlib.chatPlaceholderMetadata(it.chatId, false))
    val title = it.title.ifEmpty { tdlib.chatTitle(it.chatId) }
    row.setTitle(title)
    row.setTime("")
    row.setSideText(null)
    // Why, then when he last opened it: two lines, as the folder suggestions' reason rows.
    val line = SusOrganiser.rowLine(it, me.jagajaga.suslik.core.When.nowSeconds(), me.jagajaga.suslik.core.When.local())
    row.setSubtitleLines(2)
    row.setSubtitleKeepsNewLines(true)
    row.setSubtitle(line)
    row.setIsChecked(ticked.contains(it.chatId), false)
    row.contentDescription = listOf(title, line).filter { s -> s.isNotEmpty() }.joinToString(", ")
  }

  override fun onReady() {
    SusChatOrganiser.install()
    SusChatOrganiser.addListener(onChange)
    android.util.Log.i("Suslik", "organiser review shown: ${preview()?.items?.size ?: 0}")
    logRows()
  }

  override fun destroy() {
    super.destroy()
    SusChatOrganiser.removeListener(onChange)
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem ?: return
    when (item.id) {
      R.id.btn_suslikOrganiserRow -> {
        val it = item.data as? SusOrganiser.Item ?: return
        if (!ticked.remove(it.chatId)) ticked.add(it.chatId)
        (v as? BetterChatView)?.setIsChecked(ticked.contains(it.chatId), true)
        val items = adapter.items
        val at = items.indexOfFirst { i -> i.id == R.id.btn_suslikOrganiserArchive }
        if (at >= 0) {
          archiveRow(items[at])
          adapter.notifyItemChanged(at)
        }
        logRows()
      }
      R.id.btn_suslikOrganiserArchive -> archive()
      R.id.btn_suslikOrganiserNotNow -> {
        SusFolderSuggestionsBanner.dismissOrganiser(context(), SusOrganiser.previewKey(preview()))
        android.util.Log.i("Suslik", "organiser review: not now")
        navigateBack()
      }
    }
  }

  /**
   * Archive: the screen closes at once and the chat list says "Archiving 3 chats…" while the server archives them in
   * the background (its events take the chats away, then the note with Undo); nothing waits for the network here.
   */
  private fun archive() {
    val p = preview() ?: return
    if (ticked.isEmpty()) {
      UI.showToast("Tick the chats to archive", Toast.LENGTH_SHORT)
      return
    }
    if (sending) return
    sending = true
    val exclude = SusOrganiser.excluded(p, ticked)
    android.util.Log.i("Suslik", "organiser review: archive ${ticked.size}, exclude ${exclude.size}")
    SusChatOrganiser.approve(this, exclude, ticked.size)
    navigateBack()
  }

  /** Demo checks: each row's place and tick (the captures tap by it). */
  private fun logRows() {
    if (!SusDemo.isActive) return
    UI.post({
      val list = recyclerView ?: return@post
      if (isDestroyed) return@post
      val at = IntArray(2)
      for (i in 0 until list.childCount) {
        val v = list.getChildAt(i)
        val item = v.tag as? ListItem ?: continue
        v.getLocationOnScreen(at)
        val what = when (item.id) {
          R.id.btn_suslikOrganiserRow -> (item.data as? SusOrganiser.Item)?.let { "chat|${it.title}|${if (ticked.contains(it.chatId)) "on" else "off"}" }
          R.id.btn_suslikOrganiserArchive -> "archive|${item.string}"
          R.id.btn_suslikOrganiserNotNow -> "notnow"
          else -> null
        } ?: continue
        android.util.Log.i("Suslik", "organiser row|$what|${at[0] + v.width / 2}|${at[1] + v.height / 2}")
      }
    }, 900)
  }
}
