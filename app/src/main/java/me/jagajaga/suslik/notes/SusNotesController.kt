/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notes

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.tr
import me.jagajaga.suslik.ui.SusApi
import me.jagajaga.suslik.ui.SusSection
import me.jagajaga.suslik.ui.SusStrings
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.navigation.BackHeaderButton
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.v.CustomRecyclerView
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** A vault folder with its size. */
data class NoteFolder(val name: String, val path: String, val count: Int)

/** Shared by the Notes page and folders: Telegram X's list rows and header search (gateway full-text search). */
abstract class NotesList(context: Context, tdlib: Tdlib) : SusList(context, tdlib), Menu {
  override fun getMenuId(): Int = R.id.menu_search
  override fun getSearchHint(): Int = R.string.Search

  protected var query = ""
  private var results: List<NoteRow>? = null
  private var searchSeq = 0

  /** The page's own rows (no search). */
  protected abstract fun pageItems(): List<ListItem>

  final override fun items(): List<ListItem> {
    if (query.isEmpty()) return pageItems()
    val found = results ?: return emptyList()
    return buildList {
      if (found.isEmpty()) {
        add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
        add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, SusStrings.get(SusStrings.NOTHING_FOUND), false))
        return@buildList
      }
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      found.forEachIndexed { i, r ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        add(noteItem(r, listOfNotNull(r.dir.ifEmpty { null }, r.snippet?.replace(Regex("[«»]"), "")?.replace(Regex("\\s+"), " ")?.trim()).joinToString(" · ")))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
  }

  protected fun noteItem(r: NoteRow, subtitle: String) =
    ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikNoteRow, R.drawable.baseline_description_24, r.title, false)
      .setStringValue(subtitle).setData(r)

  protected fun folderItem(f: NoteFolder) =
    ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikNoteFolder, R.drawable.baseline_folder_24, f.name, false)
      .setStringValue(countLabel(f.count)).setData(f)

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setData(item.stringValue)
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem ?: return
    when (val d = item.data) {
      is NoteRow -> SusNotes.openFrom(this, d.path, d.mtime)
      is NoteFolder -> navigateTo(SusNoteFolderController(context(), tdlib, d))
    }
  }

  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {
    if (id == R.id.menu_search) header.addSearchButton(menu, this)
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    if (id == R.id.menu_btn_search) openSearchMode()
  }

  override fun onSearchInputChanged(query: String) {
    super.onSearchInputChanged(query)
    val q = query.trim()
    if (q == this.query) return
    this.query = q
    results = null
    val seq = ++searchSeq
    if (q.isEmpty()) {
      rebuild()
      return
    }
    UI.post({
      if (seq != searchSeq || isDestroyed) return@post
      SusApi.call("GET", "/api/v1/notes/search?q=" + SusApi.q(q), null) { json, err ->
        UI.post {
          if (seq != searchSeq || isDestroyed) return@post
          results = json?.let { runCatching { NoteRow.list(JSONObject(it).optJSONArray("notes")) }.getOrNull() } ?: emptyList()
          if (json == null) UI.showToast(err ?: "?", android.widget.Toast.LENGTH_SHORT)
          rebuild()
        }
      }
    }, 250)
  }

  override fun onLeaveSearchMode() {
    super.onLeaveSearchMode()
    if (query.isNotEmpty()) {
      query = ""
      results = null
      searchSeq++
      rebuild()
    }
  }

  companion object {
    fun countLabel(n: Int): String {
      val num = NumberFormat.getIntegerInstance().format(n)
      return if (Locale.getDefault().language == "ru") {
        val m10 = n % 10
        val m100 = n % 100
        "$num " + when {
          m10 == 1 && m100 != 11 -> "заметка"
          m10 in 2..4 && m100 !in 12..14 -> "заметки"
          else -> "заметок"
        }
      } else "$num " + if (n == 1) "note" else "notes"
    }

    /** "Oct 29", with the year when it is not this year's. */
    fun day(unixSeconds: Long): String {
      if (unixSeconds <= 0) return ""
      val then = Calendar.getInstance().apply { timeInMillis = unixSeconds * 1000 }
      val sameYear = then.get(Calendar.YEAR) == Calendar.getInstance().get(Calendar.YEAR)
      return SimpleDateFormat(if (sameYear) "MMM d" else "MMM d, yyyy", Locale.getDefault()).format(Date(unixSeconds * 1000))
    }
  }
}

/** Notes (design 10): Today's daily note, the vault's folders with their sizes, the notes opened lately; search. */
class SusNotesController(context: Context, tdlib: Tdlib) : NotesList(context, tdlib), SusSection {
  override val sectionId: Int get() = R.id.btn_suslikNotes
  override fun getId(): Int = R.id.controller_suslikNotes
  override fun getName(): CharSequence = SusStrings.get(SusStrings.NOTES)
  override fun getBackButton(): Int = BackHeaderButton.TYPE_MENU

  private var folders: List<NoteFolder>? = null
  private var today: NoteRow? = null
  private var todayEntries = -1
  private var error: String? = null

  override fun pageItems(): List<ListItem> = buildList {
    val now = Date()
    add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikNoteToday, R.drawable.baseline_today_24, tr("Today", "Сегодня"), false)
      .setStringValue(listOfNotNull(SimpleDateFormat("MMM d", Locale.getDefault()).format(now),
        when {
          today == null -> null
          todayEntries == 1 -> tr("1 entry", "1 запись")
          todayEntries >= 0 -> tr("$todayEntries entries", "записей: $todayEntries")
          else -> null
        }).joinToString(" · ")))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    val list = folders
    if (error != null && list == null) {
      add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, error!!, false))
    }
    if (!list.isNullOrEmpty()) {
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, tr("Folders", "Папки"), false).setTextColorId(ColorId.textNeutral))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      list.forEachIndexed { i, f ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        add(folderItem(f))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    val recent = SusNotes.recent()
    if (recent.isNotEmpty() && list != null) {
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, tr("Recent", "Недавние"), false).setTextColorId(ColorId.textNeutral))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      recent.forEachIndexed { i, r ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        add(noteItem(r, listOf(r.dir, day(r.mtime)).filter { it.isNotEmpty() }.joinToString(" · ")))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
  }

  override fun onCreateView(context: Context, recyclerView: CustomRecyclerView) {
    super.onCreateView(context, recyclerView)
    load()
  }

  /** Opens header search (from a note's search button). */
  fun startSearch() = openSearchMode()

  private var focusedOnce = false

  override fun onFocus() {
    super.onFocus()
    if (focusedOnce && query.isEmpty()) rebuild() // Recent changed
    focusedOnce = true
  }

  private fun load() {
    SusApi.call("GET", "/api/v1/notes", null) { json, err ->
      UI.post {
        if (isDestroyed) return@post
        val o = json?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (o == null) {
          error = err
        } else {
          val a = o.optJSONArray("folders")
          folders = (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it).let { f -> NoteFolder(f.getString("name"), f.getString("path"), f.optInt("count")) } }
        }
        rebuild()
      }
    }
    val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    SusApi.call("GET", "/api/v1/notes/daily?date=$date", null) { json, _ ->
      val row = json?.let { runCatching { JSONObject(it).optJSONObject("note")?.let(NoteRow::parse) }.getOrNull() } ?: return@call
      UI.post {
        if (isDestroyed) return@post
        today = row
        rebuild()
        // "3 entries": the daily note's top-level items.
        SusApi.call("GET", "/api/v1/notes/note?path=" + SusApi.q(row.path), null) { j, _ ->
          val note = j?.let { runCatching { Note.parse(JSONObject(it)) }.getOrNull() } ?: return@call
          UI.post {
            if (isDestroyed) return@post
            todayEntries = note.blocks.count { (it is NoteMarkdown.Block.Bullet && it.depth == 0) || it is NoteMarkdown.Block.Paragraph }
            rebuild()
          }
        }
      }
    }
  }

  override fun onClick(v: View) {
    if (v.id == R.id.btn_suslikNoteToday) {
      today?.let { SusNotes.openFrom(this, it.path, it.mtime) } ?: UI.showToast(tr("No daily note for today", "Сегодняшней заметки нет"), android.widget.Toast.LENGTH_SHORT)
      return
    }
    super.onClick(v)
  }
}

/** A vault folder: its subfolders, then its notes, newest first. */
class SusNoteFolderController(context: Context, tdlib: Tdlib, private val folder: NoteFolder) : NotesList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikNoteFolder
  override fun getName(): CharSequence = folder.name

  private var folders: List<NoteFolder> = emptyList()
  private var notes: List<NoteRow>? = null
  private var error: String? = null

  override fun pageItems(): List<ListItem> = buildList {
    val list = notes
    if (list == null) {
      error?.let { add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, it, false)) }
      return@buildList
    }
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    if (folders.isEmpty() && list.isEmpty()) {
      add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, SusStrings.get(SusStrings.NOTES_EMPTY), false))
      return@buildList
    }
    if (folders.isNotEmpty()) {
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      folders.forEachIndexed { i, f ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        add(folderItem(f))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    if (list.isNotEmpty()) {
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      list.forEachIndexed { i, r ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        add(noteItem(r, day(r.mtime)))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
  }

  override fun onCreateView(context: Context, recyclerView: CustomRecyclerView) {
    super.onCreateView(context, recyclerView)
    SusApi.call("GET", "/api/v1/notes?dir=" + SusApi.q(folder.path), null) { json, err ->
      UI.post {
        if (isDestroyed) return@post
        val o = json?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (o == null) {
          error = err
        } else {
          val a = o.optJSONArray("folders")
          folders = (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it).let { f -> NoteFolder(f.getString("name"), f.getString("path"), f.optInt("count")) } }
          notes = NoteRow.list(o.optJSONArray("notes"))
        }
        rebuild()
      }
    }
  }
}
