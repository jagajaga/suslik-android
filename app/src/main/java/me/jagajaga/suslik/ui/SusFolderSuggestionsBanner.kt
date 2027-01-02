/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.view.View
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.ui.glass.Expressive
import me.jagajaga.suslik.ui.glass.ExpressiveStrip
import me.jagajaga.suslik.ui.glass.Symbols
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.ViewController

/**
 * The way to the AI's folder suggestions from the chat list (owner: they were only in a folder tab's
 * long-press menu): a strip over the chats, under "2 things need you" and the same component
 * ([ExpressiveStrip]), "3 folder suggestions · Review" and ✕; it never covers a chat. A tap opens them
 * ([SusFolderSuggestions]); ✕ hides the strip until the set of suggestions changes. Shown only when some wait.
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
  private var live: java.lang.ref.WeakReference<ExpressiveStrip>? = null

  /** Looks again at what the pill on screen offers (after a demo link changed it). */
  @JvmStatic
  fun refreshLive() {
    live?.get()?.let { refresh(it) }
  }
  private var loading = false

  /** The chat list's folder tab on screen (0: All chats), for Tidy up's entry. */
  private var folderOf: (() -> Int)? = null

  @JvmStatic
  fun create(owner: ViewController<*>): ExpressiveStrip {
    val ctx = owner.context()
    SusTidy.install(ctx)
    SusTidy.host(owner)
    SusChatOrganiser.install()
    folderOf = (owner as? org.thunderdog.challegram.ui.MainController)?.let { main -> { main.suslikCurrentFolderId() } }
    lateinit var pill: ExpressiveStrip
    pill = ExpressiveStrip(ctx) {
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
    pill.id = R.id.btn_suslikFolderSuggestionsBanner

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
    live = java.lang.ref.WeakReference(pill)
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
  private const val MODE_ACTIVITY = "tidy-activity"
  private const val KEY_TIDY_DISMISSED = "tidy_dismissed_"
  private const val KEY_ACTIVITY_DISMISSED = "tidy_activity_dismissed"

  /**
   * Folder suggestions with the current count while they wait and the owner has not hidden this set of them; else the
   * import offer while it applies; else nothing.
   */
  @JvmStatic
  fun refresh(pill: ExpressiveStrip) {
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
    val running = (mode == MODE_ACTIVITY && activity!!.active > 0) || (mode == MODE_ARCHIVING && !archiving!!.failed)
    val failed = (mode == MODE_ACTIVITY && !running && activity!!.failed > 0) || (mode == MODE_ARCHIVING && !running)
    // What a tap does, on the button; the words' own " · Undo" would say it twice.
    val action = when (mode) {
      MODE_UNDO, MODE_NOTE -> "Undo"
      MODE_ARCHIVING -> if (running) null else "Try again"
      MODE_ACTIVITY, MODE_IMPORT -> "Open"
      else -> "Review"
    }
    val symbol = when (mode) {
      MODE_IMPORT -> Symbols.HISTORY
      MODE_ARCHIVING -> Symbols.ERROR
      MODE_NOTE, MODE_UNDO -> Symbols.ARCHIVE
      MODE_ORGANISER -> if (preview!!.items.isEmpty()) Symbols.FOLDER else Symbols.ARCHIVE
      MODE_ACTIVITY -> if (failed) Symbols.ERROR else Symbols.CHECK_CIRCLE
      else -> Symbols.AUTO_AWESOME
    }
    val wasLabel = pill.contentDescription?.toString()
    val wasMode = pill.tag
    pill.tag = mode
    val was = pill.visibility == View.VISIBLE
    val show = mode != null
    pill.set(if (mode == null) null else ExpressiveStrip.Content((labels ?: listOf(label)).map { it.removeSuffix(" · $action") }, label, symbol,
      if (failed) Expressive.Tone.ROSE else Expressive.Tone.SKY, action, running))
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
  private fun offersImport(pill: ExpressiveStrip): Boolean {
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
