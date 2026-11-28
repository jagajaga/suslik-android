/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.view.View
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.suslik.core.Tidy
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.settings.tr
import org.thunderdog.challegram.R
import org.thunderdog.challegram.data.TD
import org.thunderdog.challegram.loader.ImageFile
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.util.text.TextColorSets
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.widget.BetterChatView

/**
 * Tidy up for one folder (core/Tidy, [SusTidy]): a section per group of similar chats, its headline and reason as the
 * server words them, then the chats as the folder suggestions' rows (Telegram X's chat row, a check mark on the
 * picture while checked; a blocked chat says why and cannot be checked; one that asks first says what will happen),
 * then Combine and Not these. Recently combined chats follow, each with Undo. Drawn from the phone's copy at once.
 */
// feature: chats.folders.tidy
class SusTidyController(context: Context, tdlib: Tdlib, private val folderId: Int) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikTidy
  override fun getName(): CharSequence = tr("Tidy up", "Навести порядок")

  /** A chat row: its group and the server's row. */
  private class ChatRow(val group: Tidy.Group, val row: Tidy.Row)

  /** What is checked, per group (the server's choice until he taps). */
  private val checked = HashMap<Long, MutableSet<Long>>()

  private fun checkedOf(g: Tidy.Group): MutableSet<Long> = checked.getOrPut(g.id) { Tidy.initiallyChecked(g) }

  private val onChange: () -> Unit = {
    if (!isDestroyed) {
      rebuild()
      logRows()
    }
  }

  override fun items(): List<ListItem> = buildList {
    val v = SusTidy.view()
    val groups = v.forFolder(folderId)
    if (groups.isEmpty()) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0,
        if (v.computing) tr("Looking for similar chats…", "Ищу похожие чаты…") else tr("Nothing to tidy up in this folder", "В этой папке нечего объединять"), false))
    }
    for (g in groups) {
      add(ListItem(ListItem.TYPE_HEADER_MULTILINE, R.id.btn_suslikTidyHeadline, 0, g.headline, false).setTextColorId(ColorId.textNeutral))
      if (g.reason.isNotEmpty()) add(ListItem(ListItem.TYPE_HEADER_MULTILINE, R.id.btn_suslikTidyReason, 0, g.reason, false).setTextColorId(ColorId.textLight))
      val rows = ArrayList<ListItem>()
      for (r in g.chats) rows.add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikTidyRow).setData(ChatRow(g, r)))
      rows.add(combineRow(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikTidyCombine, R.drawable.baseline_forum_24, "", false).setData(g), g))
      rows.add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikTidyDismiss, R.drawable.baseline_close_24, tr("Not these", "Не объединять"), false).setData(g))
      addCard(rows)
    }
    if (v.recent.isNotEmpty()) {
      addHeader(tr("Recently combined", "Недавно объединённые"))
      addCard(v.recent.map { ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikTidyRecent).setData(it) })
      add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, tr("Tap one to undo it: the chats come back from the archive.", "Нажмите, чтобы отменить: чаты вернутся из архива."), false))
    }
  }

  private fun ru() = java.util.Locale.getDefault().language == "ru"

  /** "Combine 3 chats", in the accent while two or more are checked (else grey: a tap says why). */
  private fun combineRow(item: ListItem, g: Tidy.Group): ListItem {
    val n = Tidy.chosen(g, checkedOf(g)).size
    item.setString(if (ru()) "Объединить: $n" else if (n == 1) "Combine 1 chat" else "Combine $n chats")
    item.setTextColorId(if (n >= 2) ColorId.textNeutral else ColorId.textLight)
    return item
  }

  override fun createRow(): View = BetterChatView(context(), tdlib).apply {
    id = R.id.btn_suslikTidyRow
    layoutParams = RecyclerView.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(72f))
    Views.setClickable(this)
    RippleSupport.setSimpleWhiteBackground(this, this@SusTidyController)
    setOnClickListener(this@SusTidyController)
    attach()
  }

  override fun bindRow(item: ListItem, view: View) {
    val row = view as BetterChatView
    view.tag = item
    when (val d = item.data) {
      is ChatRow -> bindChat(row, d)
      is Tidy.Combine -> bindRecent(row, d)
    }
  }

  private fun avatar(row: BetterChatView, chatId: Long) {
    val photo = tdlib.chat(chatId)?.photo?.small
    row.setAvatar(if (photo != null) ImageFile(tdlib, photo) else null, tdlib.chatPlaceholderMetadata(chatId, false))
  }

  private fun bindChat(row: BetterChatView, d: ChatRow) {
    val r = d.row
    avatar(row, r.id)
    row.setTitle(r.title.ifEmpty { tdlib.chatTitle(r.id) })
    row.setTime(r.`when`)
    row.setSideText(null)
    // A note takes two lines: the row grows as Favourites' two-line rows do (72 dp left the lines touching its edges).
    val h = Screen.dp(if (r.note.isNotEmpty()) 80f else 72f)
    if (row.layoutParams.height != h) row.layoutParams = row.layoutParams.apply { height = h }
    if (r.note.isNotEmpty()) {
      // What the server says of this chat: blocked (why) or what will happen to it.
      row.setSubtitleIcon(if (r.blocked()) R.drawable.baseline_block_18 else R.drawable.baseline_info_18, if (r.blocked()) ColorId.iconNegative else ColorId.iconActive)
      row.setSubtitleLines(2)
      row.setSubtitle(r.note)
    } else {
      row.setSubtitleIcon(0, ColorId.NONE)
      row.setSubtitleLines(1)
      row.setSubtitle(tdlib.chat(r.id)?.lastMessage?.let { TD.getTextFromMessage(it) } ?: "")
    }
    row.setIsChecked(!r.blocked() && checkedOf(d.group).contains(r.id), false)
    // Blocked: the title in the light grey of a row that cannot be picked.
    row.setTitleColorSet(if (r.blocked()) TextColorSets.Regular.LIGHT else TextColorSets.Regular.NORMAL)
    row.contentDescription = listOf(r.title, r.`when`, r.note).filter { it.isNotEmpty() }.joinToString(", ")
  }

  private fun bindRecent(row: BetterChatView, c: Tidy.Combine) {
    avatar(row, c.chatId)
    // The server's words whole on two lines (one line cut them after "into “Car …" at 360 dp).
    if (row.layoutParams.height != Screen.dp(80f)) row.layoutParams = row.layoutParams.apply { height = Screen.dp(80f) }
    row.setTitleColorSet(TextColorSets.Regular.NORMAL)
    row.setTitle(c.title)
    row.setTime("")
    row.setSubtitleIcon(0, ColorId.NONE)
    row.setSubtitleLines(2)
    row.setSubtitle(c.text)
    row.setSideText(tr("Undo", "Отменить"))
    row.setIsChecked(false, false)
    row.contentDescription = c.text
  }

  override fun onReady() {
    SusTidy.install(context())
    SusTidy.addListener(onChange)
    SusTidy.refresh(this, sync, true)
    android.util.Log.i("Suslik", "tidy shown: folder $folderId, ${SusTidy.view().forFolder(folderId).size} groups")
    logRows()
    if (SusDemo.isActive) TidyDemo.afterOpen(this)
  }

  override fun destroy() {
    super.destroy()
    SusTidy.removeListener(onChange)
  }

  /** Demo checks: each row's place and check (the captures tap by it). */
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
        val what = when (val d = item.data) {
          is ChatRow -> "chat|${d.row.title}|${if (checkedOf(d.group).contains(d.row.id)) "on" else "off"}"
          is Tidy.Combine -> "recent|${d.title}"
          is Tidy.Group -> if (item.id == R.id.btn_suslikTidyCombine) "combine|${d.id}" else "dismiss|${d.id}"
          else -> continue
        }
        android.util.Log.i("Suslik", "tidy row|$what|${at[0] + v.width / 2}|${at[1] + v.height / 2}")
      }
    }, 900)
  }

  /** The first group's Combine, as a tap (demo captures of the confirmation). */
  fun demoCombineFirst() {
    val g = SusTidy.view().forFolder(folderId).firstOrNull() ?: return
    SusTidy.combine(this, folderId, g, checkedOf(g)) { checked.remove(g.id) }
  }

  /** A group's Combine with nothing to confirm (demo captures of the new chat and its Undo). */
  fun demoCombineQuiet() {
    val g = SusTidy.view().forFolder(folderId).firstOrNull { Tidy.toConfirm(it, checkedOf(it)).isEmpty() && Tidy.canCombine(it, checkedOf(it)) } ?: return
    SusTidy.combine(this, folderId, g, checkedOf(g)) { checked.remove(g.id) }
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem ?: return
    when (val d = item.data) {
      is ChatRow -> {
        val set = checkedOf(d.group)
        if (d.row.blocked()) {
          UI.showToast(d.row.note.ifEmpty { tr("This chat can't be combined now", "Этот чат сейчас нельзя объединить") }, Toast.LENGTH_SHORT)
          return
        }
        if (Tidy.toggle(d.group, set, d.row.id)) {
          (v as? BetterChatView)?.setIsChecked(set.contains(d.row.id), true)
          // The Combine row's count follows (only that row: the check mark keeps its animation).
          val items = adapter.items
          val at = items.indexOfFirst { it.id == R.id.btn_suslikTidyCombine && it.data === d.group }
          if (at >= 0) {
            combineRow(items[at], d.group)
            adapter.notifyItemChanged(at)
          }
          logRows()
        }
      }
      is Tidy.Group -> when (item.id) {
        R.id.btn_suslikTidyCombine -> SusTidy.combine(this, folderId, d, checkedOf(d)) { checked.remove(d.id) }
        R.id.btn_suslikTidyDismiss -> {
          checked.remove(d.id)
          SusTidy.dismiss(this, d)
        }
      }
      is Tidy.Combine -> SusTidy.askUndo(this, d) { }
    }
  }
}
