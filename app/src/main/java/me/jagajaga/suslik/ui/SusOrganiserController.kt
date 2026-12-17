/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.suslik.core.SusOrganiser
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.settings.addNote
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.component.base.TogglerView
import org.thunderdog.challegram.loader.ImageFile
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.widget.BetterChatView

/**
 * The organiser's preview to approve, titled as the server words it ("Archive 6 chats?"): the daily one from the chat
 * list's pill and "Tidy chats now" from its ⋮ (feature chats.tidy_now). The server's words on top, then one row per chat,
 * riskiest first as the server sends them (its avatar, its title, why with when he last opened it, "Reference" on a
 * chat he keeps to look things up) with a Keep switch, all off. "Archive 5" counts the chats not kept, live; it sends
 * the kept ones as exclude (they become Keep visible), closes at once (the chat list's pill follows the archiving) and
 * the chat list says "Archived 5 chats · Undo" for 10 s. "Not now" hides the chat list's pill until the preview changes.
 * When the preview would change his folders too, they come first: a "Tidy folders" switch, on, with what it does, and
 * each folder as it would be; the button then says both, and one Undo takes both back.
 */
// feature: chats.organiser
class SusOrganiserController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikOrganiser
  override fun getName(): CharSequence = preview().let { p -> SusOrganiser.reviewTitle(p, keeps.archiving(p), tidies(p)) }

  /** The Keep switches (all off at first: every chat is archived unless he keeps it). */
  private val keeps = SusOrganiser.Keeps()
  private var sending = false
  /** The folder part's switch. */
  private var foldersOn = true

  /** Whether the button tidies his folders: the preview has that part and it is on. */
  private fun tidies(p: SusOrganiser.Preview?): Boolean = p?.folders != null && foldersOn

  private fun preview(): SusOrganiser.Preview? = SusChatOrganiser.view().offer()

  private val onChange: () -> Unit = {
    if (!isDestroyed && !sending) {
      rebuild()
      retitle()
      logRows()
    }
  }

  override fun items(): List<ListItem> = buildList {
    val p = preview()
    if (p == null) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, "Nothing to tidy right now", false))
      return@buildList
    }
    keeps.retain(p)
    p.folders?.let { f ->
      addHeader("Folders")
      val folders = ArrayList<ListItem>()
      folders.add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER, R.id.btn_suslikOrganiserFolders, 0, "Tidy folders", false).setData(f))
      if (foldersOn) for (r in f.rows) folders.add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikOrganiserFolder, 0, r.name(), false).setData(r))
      addCard(folders)
      if (f.detail.isNotEmpty()) addNote(f.detail)
    }
    if (p.items.isEmpty()) {
      addCard(buttons())
      addNote("Undo on the chat list puts your folders back as they were.")
      return@buildList
    }
    val head = if (p.manual) "Riskiest first. Switch on Keep for a chat you still need." else p.text.ifEmpty { "Suslik can archive these chats" }
    add(ListItem(ListItem.TYPE_HEADER_MULTILINE, 0, 0, head, false).setTextColorId(ColorId.textNeutral))
    val rows = ArrayList<ListItem>()
    for (it in p.items) rows.add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikOrganiserRow).setData(it))
    rows.addAll(buttons())
    addCard(rows)
    add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0,
      "Archived chats stay in the Archive with the reason, and come back when something new arrives for you. Chats you keep stay where they are.", false))
  }

  /** The review's actions, under what they are about. */
  private fun buttons(): List<ListItem> = listOf(
    archiveRow(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikOrganiserArchive,
      if (preview()?.items?.isEmpty() == true) R.drawable.baseline_folder_24 else R.drawable.baseline_archive_24, "", false)),
    ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikOrganiserNotNow, R.drawable.baseline_close_24, "Not now", false))

  /** The folder part's rows: the switch with "19 folders become 8", then each folder with what goes in it. */
  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    when (val d = item.data) {
      is SusOrganiser.Folders -> {
        view.setName(item.string)
        view.setData(d.text.replaceFirstChar { c -> c.uppercaseChar() })
        view.toggler?.setRadioEnabled(foldersOn, isUpdate)
      }
      is SusOrganiser.Folder -> {
        view.setName(d.name())
        view.setData(d.line())
      }
    }
  }

  /** "Archive 5", in the accent while a chat is not kept (else grey: a tap says why). */
  private fun archiveRow(item: ListItem): ListItem {
    val p = preview()
    val n = keeps.archiving(p)
    item.setString(SusOrganiser.archiveButton(n, tidies(p)))
    item.setTextColorId(if (n > 0 || tidies(p)) ColorId.textNeutral else ColorId.textLight)
    return item
  }

  /**
   * A chat's row: Telegram X's chat row, its reason on as many lines as it needs (the row grows: nothing is cut), and
   * at its end the Keep switch with its word above it (the whole row flips it).
   */
  override fun createRow(): View {
    val ctx = context()
    val frame = FrameLayout(ctx)
    frame.id = R.id.btn_suslikOrganiserRow
    frame.layoutParams = RecyclerView.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
    frame.minimumHeight = Screen.dp(80f)
    Views.setClickable(frame)
    RippleSupport.setSimpleWhiteBackground(frame, this)
    frame.setOnClickListener(this)
    val chat = BetterChatView(ctx, tdlib)
    chat.attach()
    chat.setSubtitleGrows(true)
    frame.addView(chat, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
      Gravity.CENTER_VERTICAL).apply { marginEnd = Screen.dp(KEEP_WIDTH_DP) })
    // TogglerView draws its track 12..46 dp into its 66 dp, 20..34 dp from its top: the switch sits a little below the
    // row's middle and the word is centred over the track just above it.
    val toggler = TogglerView(ctx)
    toggler.id = R.id.btn_suslikOrganiserKeep
    toggler.init(false)
    addThemeInvalidateListener(toggler)
    frame.addView(toggler, FrameLayout.LayoutParams(Screen.dp(66f), Screen.dp(48f), Gravity.END or Gravity.CENTER_VERTICAL).apply {
      marginEnd = Screen.dp(4f)
      topMargin = Screen.dp(4f) // a centred child moves by its whole margin: the track's middle 7 dp below the row's
    })
    val word = TextView(ctx)
    word.text = "Keep"
    word.typeface = Fonts.getRobotoRegular()
    word.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
    word.gravity = Gravity.CENTER
    word.includeFontPadding = false
    word.setTextColor(Theme.getColor(ColorId.textLight))
    addThemeTextColorListener(word, ColorId.textLight)
    word.isSingleLine = true
    word.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    frame.addView(word, FrameLayout.LayoutParams(Screen.dp(50f), FrameLayout.LayoutParams.WRAP_CONTENT,
      Gravity.END or Gravity.CENTER_VERTICAL).apply {
      // The track's middle is 4 + (66 - 29) = 41 dp from the row's end; the 50 dp word centred on it ends 16 dp from it.
      marginEnd = Screen.dp(41f - 25f)
      bottomMargin = Screen.dp(14f) // the word's middle 14 dp above the row's, just over the knob
    })
    return frame
  }

  private fun chatOf(row: View): BetterChatView? = (row as? FrameLayout)?.getChildAt(0) as? BetterChatView

  override fun bindRow(item: ListItem, view: View) {
    val row = chatOf(view) ?: return
    val it = item.data as? SusOrganiser.Item ?: return
    view.tag = item
    val photo = tdlib.chat(it.chatId)?.photo?.small
    row.setAvatar(if (photo != null) ImageFile(tdlib, photo) else null, tdlib.chatPlaceholderMetadata(it.chatId, false))
    val title = it.title.ifEmpty { tdlib.chatTitle(it.chatId) }
    row.setTitle(title)
    row.setTime("")
    row.setSideText(null)
    // Why, then when he last opened it: two lines, as the folder suggestions' reason rows. A reference chat says so
    // first, with the bookmark.
    val why = SusOrganiser.rowLine(it, me.jagajaga.suslik.core.When.nowSeconds(), me.jagajaga.suslik.core.When.local())
    val line = if (it.reference) listOf(REFERENCE, why).filter { s -> s.isNotEmpty() }.joinToString(" · ") else why
    if (it.reference) row.setSubtitleIcon(R.drawable.baseline_bookmark_16, ColorId.iconActive) else row.setSubtitleIcon(0, ColorId.NONE)
    row.setSubtitleLines(4)
    row.setSubtitleKeepsNewLines(true)
    row.setSubtitle(line)
    val kept = keeps.keeps(it.chatId)
    view.findViewById<TogglerView>(R.id.btn_suslikOrganiserKeep)?.setRadioEnabled(kept, false)
    view.contentDescription = listOf(title, line, if (kept) "Keep, on" else "Keep, off").filter { s -> s.isNotEmpty() }.joinToString(", ")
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
    if (item.id == R.id.btn_suslikOrganiserFolders) {
      foldersOn = adapter.toggleView(v)
      rebuild() // its folders come and go with it, and the button says whether it tidies them
      retitle()
      logRows()
      return
    }
    when (item.id) {
      R.id.btn_suslikOrganiserRow -> {
        val it = item.data as? SusOrganiser.Item ?: return
        val kept = keeps.toggle(it.chatId)
        v.findViewById<TogglerView>(R.id.btn_suslikOrganiserKeep)?.setRadioEnabled(kept, true)
        bindRow(item, v)
        val items = adapter.items
        val at = items.indexOfFirst { i -> i.id == R.id.btn_suslikOrganiserArchive }
        if (at >= 0) {
          archiveRow(items[at])
          adapter.notifyItemChanged(at)
        }
        retitle() // the title counts with the button: "Archive 5 chats?"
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
   * Archive: the screen closes at once and the chat list says "Archived 5 chats · Undo" for 10 s, then "Archiving 5
   * chats…" while the server archives them in the background (its events take the chats away, then the note);
   * nothing waits for the network here.
   */
  private fun archive() {
    val p = preview() ?: return
    val n = keeps.archiving(p)
    val folders = tidies(p)
    if (n == 0 && !folders) {
      UI.showToast(if (p.items.isEmpty()) "Switch on Tidy folders, or press Not now" else "Every chat is kept: switch Keep off for one to archive it", Toast.LENGTH_SHORT)
      return
    }
    if (sending) return
    sending = true
    val exclude = keeps.exclude(p)
    android.util.Log.i("Suslik", "organiser review: archive $n, exclude ${exclude.size}, folders $folders")
    SusChatOrganiser.approve(this, exclude, n, folders = if (p.folders != null) folders else null)
    SusChatOrganiser.showUndo(n, folders)
    navigateBack()
  }

  /** The header's title again (the header shows getName() only when it is built). */
  private fun retitle() {
    headerView?.updateTextTitle(id, getName())
  }

  /** Demo captures (OrganiserDemo): Keep switched on for the first chat, as a tap does. */
  fun demoKeepFirst() {
    if (!SusDemo.isActive) return
    val first = preview()?.items?.firstOrNull() ?: return
    if (!keeps.keeps(first.chatId)) keeps.toggle(first.chatId)
    rebuild()
    retitle()
    logRows()
  }

  /** Demo captures: Archive pressed. */
  fun demoArchive() {
    if (SusDemo.isActive) archive()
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
          R.id.btn_suslikOrganiserRow -> (item.data as? SusOrganiser.Item)?.let { "chat|${it.title}|${if (keeps.keeps(it.chatId)) "keep" else "archive"}" }
          R.id.btn_suslikOrganiserFolders -> "folders|${if (foldersOn) "on" else "off"}"
          R.id.btn_suslikOrganiserArchive -> "archive|${item.string}"
          R.id.btn_suslikOrganiserNotNow -> "notnow"
          else -> null
        } ?: continue
        android.util.Log.i("Suslik", "organiser row|$what|${at[0] + v.width / 2}|${at[1] + v.height / 2}")
      }
    }, 900)
  }

  private companion object {
    /** The Keep word and switch at the row's end: the chat row stops before them. */
    const val KEEP_WIDTH_DP = 4f + 66f
    const val REFERENCE = "Reference"
  }
}
