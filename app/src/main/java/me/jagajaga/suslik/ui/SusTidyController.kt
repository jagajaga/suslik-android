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
 *
 * With two or more groups to combine, "Combine all · 3 groups, 8 chats" comes first (feature combine_all). Combining
 * runs in the background (feature background): the group's card becomes its job, "Combining…" / "Summarising 3
 * chats…" with Telegram X's progress circle, then "Combined into “…”" with Open and Undo; a failed one is the normal
 * card again with the job's words and Retry. The screen stays usable and can be left meanwhile.
 */
// feature: chats.folders.tidy
// feature: chats.folders.tidy.combine_all
// feature: chats.folders.tidy.background
class SusTidyController(context: Context, tdlib: Tdlib, private val folderId: Int) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikTidy
  override fun getName(): CharSequence = "Tidy up"

  /** A chat row: its group and the server's row. */
  private class ChatRow(val group: Tidy.Group, val row: Tidy.Row)

  /** A group's job row (under way or done): the new chat's name and the job's words. */
  private class JobRow(val group: Tidy.Group, val job: Tidy.Job)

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
        if (v.computing) "Looking for similar chats…" else "Nothing to tidy up in this folder", false))
    }
    if (Tidy.offersCombineAll(groups)) {
      // feature: chats.folders.tidy.combine_all
      addCard(listOf(combineAllRow(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikTidyCombineAll, R.drawable.baseline_done_all_24, "", false), groups)))
    }
    for (g in groups) {
      add(ListItem(ListItem.TYPE_HEADER_MULTILINE, R.id.btn_suslikTidyHeadline, 0, g.headline, false).setTextColorId(ColorId.textNeutral))
      if (g.reason.isNotEmpty()) add(ListItem(ListItem.TYPE_HEADER_MULTILINE, R.id.btn_suslikTidyReason, 0, g.reason, false).setTextColorId(ColorId.textLight))
      val job = g.job
      if (job != null && !job.failed()) {
        // feature: chats.folders.tidy.background
        val rows = arrayListOf(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikTidyJob).setData(JobRow(g, job)))
        if (job.done() && job.chatId > 0) rows.add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikTidyOpen, R.drawable.baseline_forum_24, "Open", false).setData(job))
        if (job.done() && job.combine != null) rows.add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikTidyJobUndo, R.drawable.baseline_undo_24, "Undo", false).setData(job))
        addCard(rows)
        continue
      }
      // A failed job: why, as the server says (nothing was lost), over the group as it is now, with Retry.
      if (job != null) add(ListItem(ListItem.TYPE_HEADER_MULTILINE, R.id.btn_suslikTidyJobError, 0, job.text, false).setTextColorId(ColorId.textNegative))
      val rows = ArrayList<ListItem>()
      for (r in g.chats) rows.add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikTidyRow).setData(ChatRow(g, r)))
      if (job != null) {
        rows.add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikTidyRetry, R.drawable.baseline_refresh_24, job.retryLabel.ifEmpty { "Retry" }, false)
          .setTextColorId(ColorId.textNeutral).setData(g))
        rows.add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikTidyJobDismiss, R.drawable.baseline_eye_off_24, "Hide the error", false).setData(g))
      } else {
        rows.add(combineRow(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikTidyCombine, R.drawable.baseline_forum_24, "", false).setData(g), g))
      }
      rows.add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikTidyDismiss, R.drawable.baseline_close_24, "Not these", false).setData(g))
      addCard(rows)
    }
    // "Recently combined" only with rows under it (a header over nothing looked broken).
    val recent = v.recent.map { ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikTidyRecent).setData(it) }
    if (recent.isNotEmpty()) {
      addHeader("Recently combined")
      addCard(recent)
      add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, "Tap one to undo it: the chats come back from the archive.", false))
    }
  }


  /** "Combine 3 chats", in the accent while two or more are checked (else grey: a tap says why). */
  private fun combineRow(item: ListItem, g: Tidy.Group): ListItem {
    val n = Tidy.chosen(g, checkedOf(g)).size
    item.setString(if (n == 1) "Combine 1 chat" else "Combine $n chats")
    item.setTextColorId(if (n >= 2) ColorId.textNeutral else ColorId.textLight)
    return item
  }

  /** "Combine all · 3 groups, 8 chats" from the ticks as they are, in the accent while something can be combined. */
  private fun combineAllRow(item: ListItem, groups: List<Tidy.Group>): ListItem {
    val picks = Tidy.picks(groups, checkedMap(groups))
    item.setString(Tidy.combineAllLabel(picks.size, Tidy.chatCount(picks)))
    item.setTextColorId(if (picks.isNotEmpty()) ColorId.textNeutral else ColorId.textLight)
    item.setData(groups)
    return item
  }

  private fun checkedMap(groups: List<Tidy.Group>): Map<Long, Set<Long>> = groups.filter { it.open() }.associate { it.id to checkedOf(it) }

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
      is JobRow -> bindJob(row, d)
    }
    if (item.data !is JobRow) row.setSuslikProgress(false)
  }

  /** A job under way (Telegram X's progress circle before its words) or done (a check mark): the new chat's name over it. */
  private fun bindJob(row: BetterChatView, d: JobRow) {
    val j = d.job
    val chatId = if (j.chatId > 0) j.chatId else d.group.chats.firstOrNull()?.id ?: 0L
    avatar(row, chatId)
    // Done: the server's words whole on two lines, as the recent rows (one line cut "Combined 3 chats into “Berg…" at 360 dp).
    val h = Screen.dp(if (j.done()) 80f else 72f)
    if (row.layoutParams.height != h) row.layoutParams = row.layoutParams.apply { height = h }
    row.setTitleColorSet(TextColorSets.Regular.NORMAL)
    row.setTitle(j.title.ifEmpty { d.group.title })
    row.setTime("")
    row.setSideText(null)
    row.setSubtitleLines(if (j.done()) 2 else 1)
    row.setSuslikProgress(j.active())
    if (j.done()) row.setSubtitleIcon(R.drawable.baseline_check_18, ColorId.iconActive) else row.setSubtitleIcon(0, ColorId.NONE)
    // Done: the combine's own words ("Combined 3 chats into “…”") say more under the new chat's name than the job's.
    row.setSubtitle(if (j.done()) j.combine?.text?.ifEmpty { null } ?: j.text else j.text)
    row.setIsChecked(false, false)
    row.contentDescription = listOf(j.title, j.text).filter { it.isNotEmpty() }.joinToString(", ")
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
    row.setSideText("Undo")
    row.setIsChecked(false, false)
    row.contentDescription = c.text
  }

  override fun onReady() {
    SusTidy.install(context())
    SusTidy.host(this)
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
          is JobRow -> "job|${d.group.id}|${d.job.state}|${d.job.text}"
          is Tidy.Job -> if (item.id == R.id.btn_suslikTidyOpen) "open|${d.groupId}" else "undo|${d.groupId}"
          is List<*> -> "combineall|${item.string}"
          is Tidy.Group -> when (item.id) {
            R.id.btn_suslikTidyCombine -> "combine|${d.id}"
            R.id.btn_suslikTidyRetry -> "retry|${d.id}"
            R.id.btn_suslikTidyJobDismiss -> "hide|${d.id}"
            else -> "dismiss|${d.id}"
          }
          else -> continue
        }
        android.util.Log.i("Suslik", "tidy row|$what|${at[0] + v.width / 2}|${at[1] + v.height / 2}")
      }
    }, 900)
  }

  /** Combine all, as a tap ([confirmed]: without the confirmation; demo captures of the cards and the indicator). */
  fun demoCombineAll(confirmed: Boolean) {
    val groups = SusTidy.view().forFolder(folderId)
    SusTidy.combineAll(this, folderId, groups, checkedMap(groups), confirmed) { checked.remove(it.group.id) }
  }

  /** The first group's Combine, as a tap (demo captures of the confirmation). */
  fun demoCombineFirst() {
    val g = SusTidy.view().forFolder(folderId).firstOrNull() ?: return
    SusTidy.combine(this, folderId, g, checkedOf(g)) { checked.remove(g.id) }
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem ?: return
    when (val d = item.data) {
      is ChatRow -> {
        val set = checkedOf(d.group)
        if (d.row.blocked()) {
          UI.showToast(d.row.note.ifEmpty { "This chat can't be combined now" }, Toast.LENGTH_SHORT)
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
          val all = items.indexOfFirst { it.id == R.id.btn_suslikTidyCombineAll }
          if (all >= 0) {
            combineAllRow(items[all], SusTidy.view().forFolder(folderId))
            adapter.notifyItemChanged(all)
          }
          logRows()
        }
      }
      is Tidy.Group -> when (item.id) {
        R.id.btn_suslikTidyCombine -> SusTidy.combine(this, folderId, d, checkedOf(d)) { checked.remove(d.id) }
        R.id.btn_suslikTidyRetry -> SusTidy.retry(this, folderId, d) { checked.remove(d.id) }
        R.id.btn_suslikTidyJobDismiss -> SusTidy.dismissJob(this, d)
        R.id.btn_suslikTidyDismiss -> {
          checked.remove(d.id)
          SusTidy.dismiss(this, d)
        }
      }
      is List<*> -> if (item.id == R.id.btn_suslikTidyCombineAll) {
        val groups = SusTidy.view().forFolder(folderId)
        SusTidy.combineAll(this, folderId, groups, checkedMap(groups)) { checked.remove(it.group.id) }
      }
      is JobRow -> if (d.job.done()) SusTidy.openCombined(this, d.job)
      is Tidy.Job -> when (item.id) {
        R.id.btn_suslikTidyOpen -> SusTidy.openCombined(this, d)
        R.id.btn_suslikTidyJobUndo -> d.combine?.let { SusTidy.askUndo(this, it) { } }
      }
      is Tidy.Combine -> SusTidy.askUndo(this, d) { }
    }
  }
}
