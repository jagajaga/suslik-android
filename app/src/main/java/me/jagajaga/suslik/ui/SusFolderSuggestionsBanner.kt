/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import me.jagajaga.suslik.core.SusEngine
import me.vkryl.android.widget.FrameLayoutFix
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen

/**
 * The way to the AI's folder suggestions from the chat list (owner: they were only in a folder tab's
 * long-press menu): a slim glass pill at the bottom, left of the compose button, "✦ 3 folder suggestions" and ✕. A tap
 * opens them ([SusFolderSuggestions]); ✕ hides the pill until the set of suggestions changes. Shown only when some
 * wait. The capsule glass of the chat's pinned bar (STYLE_DENSE, a soft shadow): the same pill, not a new one.
 */
// feature: chats.folders.suggestions
// feature: connect.list
/*
 * In a folder tab it is Tidy up's entry first (feature chats.folders.tidy, ui/SusTidy): "✦ Tidy up · 2 groups of similar
 * chats" while the folder holds groups of similar chats (the phone's copy of GET /api/v1/tidy: groups whose folderIds
 * hold this folder); a tap opens them, ✕ hides it until the folder's groups change. "All chats" never shows it.
 */
// feature: chats.folders.tidy
/*
 * While Tidy up combines in the background and its screen is closed, the pill is the small indicator first, in every
 * tab (feature chats.folders.tidy.background): the server's view.activity words ("Combining 2 groups… · 1 done",
 * "1 group couldn’t be combined") with Telegram X's progress circle while one runs; a tap opens Tidy up where the jobs
 * are, ✕ hides these words. Only finished ones: it goes by itself after a few seconds.
 */
// feature: chats.folders.tidy.background
/*
 * The same pill is the first-run offer to import history (Telegram, WhatsApp: nothing is imported until he turns a
 * source on): "Import my history" while Settings ▸ Connections is there, both sources are off and no folder
 * suggestions wait (on a new server none do: they come from the history). ✕ hides the offer for good; turning a
 * source on ends it by itself.
 */
/*
 * The chat organiser's two modes (feature chats.organiser, ui/SusChatOrganiser): after a daily run, what it archived
 * from the last day ("Archived Old trip, Tax 2024 + 6 · Undo"; a tap undoes the run, ✕ hides that note); before he
 * has approved, its preview ("Suslik can archive 54 chats you haven't needed"; a tap opens the review, ✕ or the
 * review's Not now hides it until the preview changes). Both have shorter words when the long ones are cut at 360 dp
 * (core/SusOrganiser.previewLabels, noteLabels). Order: Tidy up's jobs, Tidy up, the archiving, the note, the import
 * offer, the preview, the folder suggestions.
 *
 * Once he presses Archive the review closes at once and the pill says "Archiving 4 chats…" with the progress circle
 * while the server archives them in the background (the chats leave the list as it goes); then the note. When the
 * archiving stopped half way it says the server's "Archived 2 of 4 chats: <why> · Try again" (a tap carries on).
 *
 * Right after Archive, before everything else and for 10 s: "Archived 4 chats · Undo" (feature chats.tidy_now); a tap
 * puts back the run of that approval (stopping it if it still archives), ✕ hides it.
 */
// feature: chats.organiser
object SusFolderSuggestionsBanner {
  private const val PREFS = "suslik_folders"
  private const val KEY_DISMISSED = "suggestions_dismissed"
  private const val KEY_IMPORT_DISMISSED = "import_offer_dismissed"
  /** The demo's captures: the import offer over the demo's folder suggestions (suslik://settings/demo-import-offer). */
  @JvmStatic var demoPreferImport = false

  /** The pill on screen now (the chat list's), so a demo link can make it look again at once. */
  private var live: java.lang.ref.WeakReference<View>? = null

  /** Looks again at what the pill on screen offers (after a demo link changed it). */
  @JvmStatic
  fun refreshLive() {
    live?.get()?.let { refresh(it) }
  }
  private var loading = false
  const val HEIGHT_DP = me.jagajaga.suslik.ui.glass.GlassPill.HEIGHT_DP

  /** The chat list's folder tab on screen (0: All chats), for Tidy up's entry. */
  private var folderOf: (() -> Int)? = null

  @JvmStatic
  fun create(owner: ViewController<*>): View {
    val ctx = owner.context()
    SusTidy.install(ctx)
    SusTidy.host(owner)
    SusChatOrganiser.install()
    folderOf = (owner as? org.thunderdog.challegram.ui.MainController)?.let { main -> { main.suslikCurrentFolderId() } }
    val pill = LinearLayout(ctx)
    pill.orientation = LinearLayout.HORIZONTAL
    pill.gravity = Gravity.CENTER_VERTICAL
    pill.setPadding(Screen.dp(16f), 0, Screen.dp(6f), 0)
    pill.background = me.jagajaga.suslik.ui.glass.GlassPill.background() // the app's one pill (the "Open" notice too)
    owner.addThemeInvalidateListener(pill)

    val icon = ImageView(ctx)
    icon.id = R.id.btn_suslikImportBanner
    icon.setImageResource(R.drawable.baseline_star_24)
    icon.colorFilter = PorterDuffColorFilter(Theme.getColor(ColorId.iconActive), PorterDuff.Mode.SRC_IN)
    owner.addThemeFilterListener(icon, ColorId.iconActive)
    pill.addView(icon, LinearLayout.LayoutParams(Screen.dp(20f), Screen.dp(20f)))
    // Tidy up's jobs under way: Telegram X's progress circle in the icon's place.
    val progress = org.thunderdog.challegram.widget.ProgressComponentView(ctx)
    progress.id = R.id.btn_suslikTidyActivity
    progress.initBig(1f)
    // The whole view is redrawn each frame: the glass pill under it repaints with it (a partial redraw left the arc still).
    progress.setUseStupidInvalidate()
    progress.visibility = View.GONE
    pill.addView(progress, LinearLayout.LayoutParams(Screen.dp(20f), Screen.dp(20f)))

    val text = TextView(ctx)
    text.id = R.id.btn_suslikFolderSuggestionsBanner
    text.typeface = Fonts.getRobotoMedium()
    text.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
    text.setTextColor(Theme.getColor(ColorId.text))
    owner.addThemeTextColorListener(text, ColorId.text)
    text.isSingleLine = true
    text.ellipsize = TextUtils.TruncateAt.END
    // Tidy up's words cut off: the next shorter of them (Tidy.Activity.labels) instead, so what failed stays readable;
    // the shortest still cut (360 dp): on two smaller lines, which fit the pill's 44 dp.
    text.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
      val t = v as TextView
      @Suppress("UNCHECKED_CAST")
      val labels = t.getTag(R.id.btn_suslikTidyActivity) as? List<String> ?: return@addOnLayoutChangeListener
      val layout = t.layout ?: return@addOnLayoutChangeListener
      val cut = layout.getEllipsisCount(layout.lineCount - 1) > 0
      val at = labels.indexOf(t.text.toString())
      if (!cut || at < 0) return@addOnLayoutChangeListener
      if (at + 1 < labels.size) t.post { t.text = labels[at + 1] }
      else if (t.maxLines == 1) t.post { twoLines(t, true) }
    }
    // The label gives way (…) when the pill is as wide as it may be: the close button keeps its 36 dp (at 360 dp a
    // long label squeezed it to half and cut its cross off).
    pill.addView(text, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
      leftMargin = Screen.dp(10f)
      rightMargin = Screen.dp(4f)
    })

    val close = ImageView(ctx)
    close.setImageResource(R.drawable.baseline_close_24)
    close.scaleType = ImageView.ScaleType.CENTER
    close.colorFilter = PorterDuffColorFilter(Theme.getColor(ColorId.icon), PorterDuff.Mode.SRC_IN)
    owner.addThemeFilterListener(close, ColorId.icon)
    close.contentDescription = "Hide"
    close.setOnClickListener {
      if (pill.tag == MODE_UNDO) {
        SusChatOrganiser.hideUndo()
        android.util.Log.i("Suslik", "organiser undo: hidden")
      } else if (pill.tag == MODE_ARCHIVING) {
        prefs(ctx).edit().putString(KEY_ARCHIVING_DISMISSED, SusChatOrganiser.view().archiving?.key() ?: "").apply()
        android.util.Log.i("Suslik", "organiser archiving: hidden")
      } else if (pill.tag == MODE_NOTE) {
        prefs(ctx).edit().putLong(KEY_NOTE_DISMISSED, SusChatOrganiser.view().note?.run ?: 0L).apply()
        android.util.Log.i("Suslik", "organiser note: dismissed")
      } else if (pill.tag == MODE_ORGANISER) {
        dismissOrganiser(ctx, me.jagajaga.suslik.core.SusOrganiser.previewKey(SusChatOrganiser.view().offer()))
      } else if (pill.tag == MODE_ACTIVITY) {
        prefs(ctx).edit().putString(KEY_ACTIVITY_DISMISSED, SusTidy.activity()?.text ?: "").apply()
        android.util.Log.i("Suslik", "tidy activity: hidden")
      } else if (pill.tag == MODE_TIDY) {
        val folder = folderOf?.invoke() ?: 0
        prefs(ctx).edit().putString(KEY_TIDY_DISMISSED + folder, me.jagajaga.suslik.core.Tidy.key(SusTidy.openGroupsFor(folder))).apply()
        android.util.Log.i("Suslik", "tidy entry: dismissed in folder $folder")
      } else if (pill.tag == MODE_IMPORT) {
        prefs(ctx).edit().putBoolean(KEY_IMPORT_DISMISSED, true).apply()
        android.util.Log.i("Suslik", "import offer: dismissed")
      } else {
        prefs(ctx).edit().putString(KEY_DISMISSED, SusEngine.folderSuggestionKey()).apply()
        android.util.Log.i("Suslik", "folder suggestions banner: dismissed")
      }
      refresh(pill)
    }
    pill.addView(close, LinearLayout.LayoutParams(Screen.dp(36f), Screen.dp(36f)))

    pill.setOnClickListener {
      if (pill.tag == MODE_UNDO) {
        SusChatOrganiser.undoJob(owner)
      } else if (pill.tag == MODE_ARCHIVING) {
        // Only after a failure does a tap do something: Try again. While it runs there is nothing to do but wait.
        if (SusChatOrganiser.view().archiving?.failed == true) SusChatOrganiser.retry(owner)
      } else if (pill.tag == MODE_NOTE) {
        SusChatOrganiser.view().note?.let { SusChatOrganiser.undoRun(owner, it) }
      } else if (pill.tag == MODE_ORGANISER) {
        android.util.Log.i("Suslik", "organiser pill: opened")
        SusChatOrganiser.openReview(owner)
      } else if (pill.tag == MODE_ACTIVITY) {
        val folder = SusTidy.activityFolder(folderOf?.invoke() ?: 0)
        android.util.Log.i("Suslik", "tidy activity: opened in folder $folder")
        if (folder > 0) SusTidy.open(owner, folder)
      } else if (pill.tag == MODE_TIDY) {
        val folder = folderOf?.invoke() ?: 0
        android.util.Log.i("Suslik", "tidy entry: opened in folder $folder")
        SusTidy.open(owner, folder)
      } else if (pill.tag == MODE_IMPORT) {
        android.util.Log.i("Suslik", "import offer: opened")
        owner.navigateTo(me.jagajaga.suslik.connect.SusImportController(owner.context(), owner.tdlib()))
      } else SusFolderSuggestions.show(owner)
    }
    pill.contentDescription = ""
    pill.layoutParams = FrameLayoutFix.newParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, Screen.dp(HEIGHT_DP), Gravity.BOTTOM or Gravity.START)
    pill.visibility = View.GONE
    live = java.lang.ref.WeakReference(pill)
    refresh(pill)
    return pill
  }

  private const val MODE_FOLDERS = "folders"
  private const val MODE_NOTE = "organiser-note"
  private const val MODE_UNDO = "organiser-undo"
  private const val MODE_ARCHIVING = "organiser-archiving"
  private const val KEY_ARCHIVING_DISMISSED = "organiser_archiving_dismissed"
  private const val MODE_ORGANISER = "organiser"
  private const val KEY_NOTE_DISMISSED = "organiser_note_dismissed"
  private const val KEY_ORGANISER_DISMISSED = "organiser_dismissed"

  /** The demo's start (OrganiserDemo): the note and the preview shown again. */
  fun demoForgetOrganiser(ctx: Context) {
    prefs(ctx).edit().remove(KEY_NOTE_DISMISSED).remove(KEY_ORGANISER_DISMISSED).remove(KEY_ARCHIVING_DISMISSED).apply()
  }

  /** The organiser's preview hidden until it changes (✕ on the pill, Not now on the review). */
  @JvmStatic
  fun dismissOrganiser(ctx: Context, key: String) {
    prefs(ctx).edit().putString(KEY_ORGANISER_DISMISSED, key).apply()
    android.util.Log.i("Suslik", "organiser pill: dismissed")
    refreshLive()
  }
  private const val MODE_IMPORT = "import"
  private const val MODE_TIDY = "tidy"
  /** The pill's label on one 15 sp line (as every pill), or on two 13 sp lines (Tidy up's shortest words, still cut). */
  private fun twoLines(t: TextView, two: Boolean) {
    if ((t.maxLines == 2) == two) return
    t.isSingleLine = !two
    t.maxLines = if (two) 2 else 1
    t.setLineSpacing(0f, if (two) 0.95f else 1f)
    t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (two) 13f else 15f)
  }

  private const val MODE_ACTIVITY = "tidy-activity"
  private const val KEY_TIDY_DISMISSED = "tidy_dismissed_"
  private const val KEY_ACTIVITY_DISMISSED = "tidy_activity_dismissed"

  /**
   * Folder suggestions with the current count while they wait and the owner has not hidden this set of them; else the
   * import offer while it applies; else nothing.
   */
  @JvmStatic
  fun refresh(pill: View) {
    val ctx = pill.context
    val n = SusEngine.folderSuggestionCount()
    val key = SusEngine.folderSuggestionKey()
    val dismissed = prefs(ctx).getString(KEY_DISMISSED, null)
    val folders = n > 0 && key != dismissed
    val offer = offersImport(pill)
    // Tidy up first in a folder tab: it is about the chats on screen.
    val folder = folderOf?.invoke() ?: 0
    val tidyGroups = if (folder > 0) SusTidy.openGroupsFor(folder) else emptyList()
    val tidy = tidyGroups.isNotEmpty() && prefs(ctx).getString(KEY_TIDY_DISMISSED + folder, null) != me.jagajaga.suslik.core.Tidy.key(tidyGroups)
    // Tidy up's jobs while its screen is closed: before everything else, in any tab.
    val activity = SusTidy.activity()?.takeIf { it.text != prefs(ctx).getString(KEY_ACTIVITY_DISMISSED, null) }
    // The organiser: its note from the last day until hidden, its preview until hidden for this preview.
    val organiser = SusChatOrganiser.view()
    val undo = SusChatOrganiser.undoLabels()
    val archiving = organiser.archiving?.takeIf { it.key() != prefs(ctx).getString(KEY_ARCHIVING_DISMISSED, null) }
    val note = me.jagajaga.suslik.core.SusOrganiser.freshNote(organiser, System.currentTimeMillis() / 1000L)
      ?.takeIf { it.run != prefs(ctx).getLong(KEY_NOTE_DISMISSED, 0L) }
    val preview = organiser.offer()?.takeIf { me.jagajaga.suslik.core.SusOrganiser.previewKey(it) != prefs(ctx).getString(KEY_ORGANISER_DISMISSED, null) }
    val mode = when {
      undo != null -> MODE_UNDO
      activity != null -> MODE_ACTIVITY
      tidy -> MODE_TIDY
      archiving != null -> MODE_ARCHIVING
      note != null -> MODE_NOTE
      offer && (!folders || demoPreferImport) -> MODE_IMPORT
      preview != null -> MODE_ORGANISER
      folders -> MODE_FOLDERS
      else -> null
    }
    // Words that have shorter ones for a narrow screen, longest first.
    val labels: List<String>? = when (mode) {
      MODE_ACTIVITY -> activity!!.labels()
      MODE_UNDO -> undo
      MODE_ARCHIVING -> me.jagajaga.suslik.core.SusOrganiser.archivingLabels(archiving!!)
      MODE_NOTE -> me.jagajaga.suslik.core.SusOrganiser.noteLabels(note!!)
      MODE_ORGANISER -> me.jagajaga.suslik.core.SusOrganiser.previewLabels(preview!!)
      else -> null
    }
    val label = when (mode) {
      MODE_ACTIVITY -> activity!!.text
      MODE_TIDY -> me.jagajaga.suslik.core.Tidy.pillLabel(tidyGroups.size)
      MODE_IMPORT -> me.jagajaga.suslik.connect.SusImportController.title()
      MODE_UNDO, MODE_ARCHIVING, MODE_NOTE, MODE_ORGANISER -> labels!![0]
      else -> me.jagajaga.suslik.core.FolderReview.pillLabel(n)
    }
    (pill.findViewById<TextView>(R.id.btn_suslikFolderSuggestionsBanner))?.let {
      it.setTag(R.id.btn_suslikTidyActivity, labels)
      // The whole words again whenever they change (a shorter one may have been shown for the earlier words).
      if (it.text.toString() != label && (labels == null || labels.indexOf(it.text.toString()) < 0)) {
        twoLines(it, false)
        it.text = label
      }
    }
    val running = (mode == MODE_ACTIVITY && activity!!.active > 0) || (mode == MODE_ARCHIVING && !archiving!!.failed)
    (pill.findViewById<ImageView>(R.id.btn_suslikImportBanner))?.let {
      it.setImageResource(when {
        mode == MODE_IMPORT -> R.drawable.baseline_history_24
        mode == MODE_ARCHIVING -> R.drawable.baseline_error_24
        mode == MODE_NOTE || mode == MODE_UNDO -> R.drawable.baseline_undo_24
        mode == MODE_ORGANISER -> if (preview!!.items.isEmpty()) R.drawable.baseline_folder_24 else R.drawable.baseline_archive_24
        mode == MODE_ACTIVITY && activity!!.failed > 0 -> R.drawable.baseline_error_24
        mode == MODE_ACTIVITY -> R.drawable.baseline_check_circle_24
        else -> R.drawable.baseline_star_24
      })
      it.visibility = if (running) View.GONE else View.VISIBLE
    }
    pill.findViewById<View>(R.id.btn_suslikTidyActivity)?.visibility = if (running) View.VISIBLE else View.GONE
    val wasLabel = pill.contentDescription?.toString()
    pill.contentDescription = label
    val wasMode = pill.tag
    pill.tag = mode
    val was = pill.visibility == View.VISIBLE
    val show = mode != null
    pill.visibility = if (show) View.VISIBLE else View.GONE
    if (was != show || wasMode != mode || (labels != null && wasLabel != label)) android.util.Log.i("Suslik", when (mode) {
      MODE_ARCHIVING -> "organiser archiving: shown \"$label\""
      MODE_NOTE -> "organiser note: shown \"$label\""
      MODE_UNDO -> "organiser undo: shown \"$label\""
      MODE_ORGANISER -> "organiser pill: shown \"$label\""
      MODE_ACTIVITY -> "tidy activity: shown \"$label\""
      MODE_TIDY -> "tidy entry: shown in folder $folder (${tidyGroups.size})"
      MODE_IMPORT -> "import offer: shown"
      MODE_FOLDERS -> "folder suggestions banner: shown ($n)"
      else -> "folder suggestions banner: hidden"
    })
  }

  /**
   * The first-run import offer: the server has Connections (the owner), Telegram and WhatsApp are both off with no
   * sign-in running, and he has not hidden it. Asks the server once when it does not know yet, then looks again.
   */
  private fun offersImport(pill: View): Boolean {
    val ctx = pill.context
    if (prefs(ctx).getBoolean(KEY_IMPORT_DISMISSED, false) || !me.jagajaga.suslik.connect.SusConnect.isAvailable(ctx)) return false
    val o = me.jagajaga.suslik.connect.SusConnect.overview
    if (o == null) {
      if (!loading) {
        loading = true
        me.jagajaga.suslik.connect.SusConnect.load(ctx) { _, _ -> loading = false; if (me.jagajaga.suslik.connect.SusConnect.overview != null) refresh(pill) }
      }
      return false
    }
    val sources = listOf("telegram", "whatsapp").mapNotNull { o.get(it) }
    return sources.isNotEmpty() && sources.all { it.history?.isOn() == false && it.runningLogin() == null }
  }

  private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
