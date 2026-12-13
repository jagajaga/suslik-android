/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.settings

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.connect.SusConnect
import me.jagajaga.suslik.connect.SusConnectorApprovalController
import me.jagajaga.suslik.connect.SusExtensionRouter
import me.jagajaga.suslik.core.BackupCopies
import me.jagajaga.suslik.core.BackupPage
import me.jagajaga.suslik.core.Extensions
import me.jagajaga.suslik.core.When
import me.jagajaga.suslik.secure.SusKeySheet
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.util.text.TextColorSets
import org.thunderdog.challegram.util.text.TextWrapper

/**
 * Settings ▸ Backups (core BackupPage: the same page and words on Mac and iPhone): what the server's backup did, where
 * it goes (Change where backups go opens [SusBackupDestinationController]), Back up now, and the backup key, which
 * opens [SusKeySheet]. Everything comes from GET /api/v1/connect's
 * backup summary; the page holds nothing secret (the key lives only in the sheet).
 */
// feature: settings.backups, settings.backups.destination
class SusBackupsController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikBackups
  override fun getName(): CharSequence = TITLE

  companion object {
    const val TITLE = "Backups"

    /** The Settings row's few words; "" when the server sends no backup summary (the row is then not shown). */
    fun summary(b: Extensions.BackupSummary?): String = if (b == null) "" else BackupPage.banner(b).shortText

    fun tileOf(tone: BackupPage.Tone): Int = when (tone) {
      BackupPage.Tone.GOOD -> ColorId.textSecure
      BackupPage.Tone.WARN, BackupPage.Tone.BAD -> ColorId.textNegative
      BackupPage.Tone.NEUTRAL -> 0
    }
  }

  private var summary: Extensions.BackupSummary? = SusConnect.overview?.backup
  private var loaded = summary != null
  private var problem: String? = null
  /** Back up now's last answer, shown under the button until the page reloads twice. */
  private var said: String? = null
  private var starting = false
  private val poll = Runnable { if (!isDestroyed) reload() }

  override fun onReady() {
    getRecyclerView().itemAnimator = null
    reload()
  }

  private var focusedOnce = false

  override fun onFocus() {
    super.onFocus()
    if (focusedOnce) reload() // back from the key sheet or another page
    focusedOnce = true
  }

  override fun destroy() {
    UI.removePendingRunnable(poll)
    super.destroy()
  }

  fun reload() {
    SusConnect.load(context()) { o, p ->
      if (isDestroyed) return@load
      loaded = true
      if (o != null) {
        summary = o.backup
        problem = null
      } else problem = p?.message
      if (SusDemo.isActive) android.util.Log.i("Suslik", "backups shown banner=${BackupPage.banner(summary).shortText} running=${summary?.runningSince}" +
        " destination=${summary?.let { BackupPage.of(it, 0, style()).destination?.label }}")
      rebuild()
      // while a backup runs, the page follows it
      UI.removePendingRunnable(poll)
      if ((summary?.runningSince ?: -1) >= 0) UI.post(poll, if (SusDemo.isActive) 5_000 else 30_000)
    }
  }

  private fun style() = When.local()

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val b = summary
    if (b == null) {
      addNote(if (!loaded) "Loading…" else problem ?: "This server doesn't say how its backups are doing. Update the server to see them here.")
      return@buildList
    }
    val now = System.currentTimeMillis() / 1000
    val page = BackupPage.of(b, now, style())
    // one row, the sentence on as many lines as it takes, centred on its icon
    addCard(listOf(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikBackupsBanner, icon(page.banner.tone), page.banner.text, false)
      .setIntValue(page.banner.tone.ordinal)))

    addHeader("Status")
    addCard(page.status.map { r -> info(R.id.btn_suslikBackupsRow, rowIcon(r.label), r.label, r.value, r.tone) })
    if (page.proven.isNotEmpty()) addNote(page.proven)

    addHeader("Where backups go")
    // where they go (a newer server), the two copies, and the one way to change it (SusBackupDestinationController)
    val places = mutableListOf<ListItem>()
    // a bucket or host name is never cut at its dashes (non-breaking hyphens, which the text engine keeps whole); with
    // no second line, one row centred on its icon as the banner is, so no empty line is left under it
    page.destination?.let { d ->
      val label = d.label.replace('-', '\u2011')
      places += if (d.value.isEmpty()) ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikBackupsDestination, R.drawable.baseline_storage_24, label, false)
      else info(R.id.btn_suslikBackupsDestination, R.drawable.baseline_storage_24, label, d.value.replace('-', '\u2011'), d.tone)
    }
    places += page.places.map { r -> info(R.id.btn_suslikBackupsRow, rowIcon(r.label), r.label, r.value, r.tone) }
    if (page.destinationButton.isNotEmpty()) {
      places += ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikBackupsChangeDestination,
        if (b.destinationSaid && b.destination == null) R.drawable.baseline_add_24 else R.drawable.baseline_edit_24, page.destinationButton, false)
        .setTextColorId(ColorId.textNeutral)
    }
    addCard(places)

    // The copies (his own add-ons): each row opens its add-on sheet.
    if (page.copies.isNotEmpty() || page.addCopy) {
      addHeader("Copies")
      val rows = page.copies.map { r -> info(R.id.btn_suslikBackupsCopy, R.drawable.baseline_folder_copy_24, r.label, r.value, r.tone).setData(r.id) }.toMutableList()
      if (page.addCopy) rows += ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikBackupsAddCopy, R.drawable.baseline_add_24, "Add a copy", false)
        .setTextColorId(ColorId.textNeutral)
      addCard(rows)
      addNote("Each copy is one of your add-ons: after every nightly backup it sends the encrypted backup to another place of yours.")
    }

    if (page.backUpNowShown) {
      addCard(listOf(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikBackupsNow, R.drawable.baseline_cloud_upload_24,
        if (starting) "Starting…" else "Back up now", false)
        .setTextColorId(if (page.backUpNowEnabled && !starting) ColorId.textNeutral else ColorId.textLight)))
      said?.let { addNote(it) }
      addNote(page.backUpNowNote)
    }

    addHeader(BackupPage.BACKUP_KEY.title)
    val key = mutableListOf(info(R.id.btn_suslikBackupsKeyState, R.drawable.baseline_vpn_key_24, "Backup key", page.keyLine, page.keyTone))
    if (page.keyButton.isNotEmpty()) {
      key += ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikBackupsKey, R.drawable.baseline_visibility_24, page.keyButton, false).setTextColorId(ColorId.textNeutral)
    }
    addCard(key)
    addNote("The key unlocks your backups. Keep it off this server, in a password manager or on paper: without it, nobody can restore them, you included.")
  }

  /** A row with [title] and [line] under it, wrapping in full; [tone] colours the line. */
  private fun info(id: Int, icon: Int, title: String, line: String, tone: BackupPage.Tone): ListItem =
    ListItem(ListItem.TYPE_INFO_MULTILINE, id, icon, title, false).setStringValue(line).setIntValue(tone.ordinal)


  private fun icon(t: BackupPage.Tone) = when (t) {
    BackupPage.Tone.GOOD -> R.drawable.baseline_check_circle_24
    BackupPage.Tone.BAD -> R.drawable.baseline_error_24
    else -> R.drawable.baseline_warning_24
  }

  private fun rowIcon(label: String) = when (label) {
    "Last backup" -> R.drawable.baseline_history_24
    "Running" -> R.drawable.baseline_sync_24
    "Restore test" -> R.drawable.baseline_done_all_24
    "Main copy" -> R.drawable.baseline_cloud_done_24
    "Second copy" -> R.drawable.baseline_folder_copy_24
    else -> R.drawable.baseline_folder_copy_24
  }

  /** As Connections colours its rows: green when it works, red when it needs him, the regular grey otherwise. */
  private fun colorOf(t: BackupPage.Tone): Int = tileOf(t)

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setSuslikIconTile(0)
    if (item.id == R.id.btn_suslikBackupsBanner) {
      view.setAllowMultiLineName(true)
      view.setIconColorId(colorOf(BackupPage.Tone.values()[item.intValue]).let { if (it == 0) ColorId.icon else it })
      view.requestLayout()
      return
    }
    view.setIconColorId(ColorId.icon) // a reused row is not left in the banner's colour
    if (item.viewType == ListItem.TYPE_SETTING && item.id == R.id.btn_suslikBackupsDestination) {
      view.setAllowMultiLineName(true)
      view.requestLayout()
      return
    }
    if (item.viewType != ListItem.TYPE_INFO_MULTILINE) return
    val tone = BackupPage.Tone.values()[item.intValue]
    val line = item.stringValue
    view.setText(TextWrapper(item.string.toString(), Paints.robotoStyleProvider(16f),
      TextColorSets.Regular.NORMAL))
    view.setAllowMultiLineName(true)
    view.setDataColorId(colorOf(tone))
    view.setName(null) // laid out again for its new words
    view.setName(line.ifEmpty { null })
    view.contentDescription = if (line.isEmpty()) item.string else "${item.string}, $line"
    view.requestLayout()
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikBackupsNow -> backUpNow()
      R.id.btn_suslikBackupsKey -> SusKeySheet.open(this, BackupPage.BACKUP_KEY) { reload() }
      R.id.btn_suslikBackupsChangeDestination -> SusBackupDestinationController.open(this, summary)
      R.id.btn_suslikBackupsCopy -> ((v.tag as? ListItem)?.data as? String)?.let { navigateTo(SusExtensionRouter.addon(context(), tdlib, it)) }
      R.id.btn_suslikBackupsAddCopy -> addCopy()
    }
  }

  /**
   * Add a copy: where to (the server's copyKinds), then the backup-copy recipe's proposal (POST /api/v1/connect/proposals),
   * approved on the add-on approval sheet as any add-on is; its sign-in comes after, on its own sheet.
   */
  private fun addCopy() {
    val b = summary ?: return
    val kinds = b.copyKinds
    if (!b.canAddCopy || kinds.isEmpty()) return
    choose(kinds.map { it.title }) { i ->
      val k = kinds[i]
      val taken = b.copies.map { it.id } + (SusConnect.overview?.more?.connectors?.map { it.id } ?: emptyList())
      val id = BackupCopies.newId(k.kind, taken) ?: return@choose UI.showToast("You have four copies in ${k.title} already.", Toast.LENGTH_LONG)
      SusConnect.call("POST", BackupCopies.PROPOSALS, BackupCopies.proposal(id, k)) { r ->
        if (isDestroyed) return@call
        val pid = r.json()?.optString("id").orEmpty()
        if (SusDemo.isActive) android.util.Log.i("Suslik", "backups add copy ${k.kind} ok=${r.ok()} ${r.problem?.code ?: ""}")
        if (r.ok() && pid.isNotEmpty()) navigateTo(SusConnectorApprovalController(context(), tdlib, pid))
        else UI.showToast(r.problem?.message ?: "The copy couldn't be added.", Toast.LENGTH_LONG)
      }
    }
  }

  private fun backUpNow() {
    val b = summary ?: return
    val now = System.currentTimeMillis() / 1000
    if (starting || !BackupPage.of(b, now, style()).backUpNowEnabled) return
    starting = true
    rebuild()
    SusConnect.call("POST", BackupPage.BACK_UP_NOW_PATH, org.json.JSONObject()) { r ->
      if (isDestroyed) return@call
      starting = false
      val p = r.problem
      said = BackupPage.afterBackUpNow(r.reply?.status ?: 0, p?.code, p?.message, (p?.retryAfterSec ?: 0).toLong(),
        System.currentTimeMillis() / 1000, style())
      if (SusDemo.isActive) android.util.Log.i("Suslik", "backups back up now status=${r.reply?.status} code=${p?.code}")
      if (p != null && p.status == 0) UI.showToast(said, Toast.LENGTH_LONG)
      reload()
    }
  }
}
