/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.settings

import me.jagajaga.suslik.ui.glass.Expressive
import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.text.format.DateFormat
import android.view.View
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.jagajaga.meetingsync.FileEntry
import me.jagajaga.meetingsync.FileUpload
import me.jagajaga.meetingsync.Folder
import me.jagajaga.meetingsync.Monitor
import me.jagajaga.meetingsync.Wake
import me.jagajaga.meetingsync.WatchLog
import me.jagajaga.suslik.core.ActionStatus
import me.jagajaga.suslik.core.MeetingScan
import me.jagajaga.suslik.core.PlainReason
import me.jagajaga.suslik.ui.SusFollow
import me.jagajaga.meetingsync.NetworkMode
import me.jagajaga.meetingsync.Prefs
import me.jagajaga.meetingsync.RemoteRecording
import me.jagajaga.meetingsync.Selection
import me.jagajaga.meetingsync.ServerApi
import me.jagajaga.meetingsync.UploadBook
import me.jagajaga.meetingsync.UploadRow
import me.jagajaga.meetingsync.UploadOwner
import me.jagajaga.suslik.meetings.SusMeetings
import me.jagajaga.suslik.meetings.SusUploads
import me.jagajaga.suslik.core.UploadPower
import me.jagajaga.suslik.ui.SusStrings
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.telegram.TdlibAccentColor
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.widget.BetterChatView
import java.util.Locale

/** The folder check's follow ([SusFollow]): its line on the "Check the folder now" row. */
private const val SCAN_KEY = "meetings:check-folder"

/** Settings → Meetings (design 15): this phone's recordings, through meetingsync-core's watcher and uploader. */
// feature: meetings.upload.settings, meetings.speedtest
class SusMeetingSettingsController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikMeetingSettings
  override fun getName(): CharSequence = str(SusStrings.MEETINGS)

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var pickFolder: ActivityResultLauncher<Uri?>? = null
  private var askAudio: ActivityResultLauncher<Array<String>>? = null

  private fun prefs() = Prefs(context())

  override fun items(): List<ListItem> = buildList {
    val ctx = context()
    val p = prefs()
    val network = p.network
    add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER, R.id.btn_suslikMeetUpload, 0, str(SusStrings.MEET_UPLOAD), false))
    if (SusUploads.isEnabled(ctx)) {
      // How soon a new recording goes out: Android's battery state for the app, and the explicit "instantly" option.
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikMeetBattery, R.drawable.baseline_schedule_24, "Background activity", false))
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER, R.id.btn_suslikMeetInstant, 0, "Upload instantly", false))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      if (SusUploads.isSamsung || SusDemo.isActive) {
        add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, "Samsung: also add Suslik to Settings → Battery → Background usage limits → Never sleeping apps.", false))
      }
    } else {
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    if (SusUploads.otherAppInstalled(ctx)) add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, str(SusStrings.MEET_OTHER_APP), false))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    if (p.treeUri == null && !Folder.canReadMedia(ctx) && !SusDemo.isActive) {
      add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikMeetAllowAudio, R.drawable.baseline_error_24, str(SusStrings.MEET_ALLOW_AUDIO), false).setTextColorId(ColorId.textNegative))
      add(ListItem(ListItem.TYPE_SEPARATOR))
    }
    add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikMeetFolder, R.drawable.baseline_folder_24, str(SusStrings.MEET_FOLDER), false))
    if (p.treeUri != null) {
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikMeetFolderDefault, R.drawable.baseline_mic_24, str(SusStrings.MEET_USE_DEFAULT), false))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(ListItem(ListItem.TYPE_HEADER, 0, 0, str(SusStrings.MEET_NETWORK), false).setTextColorId(ColorId.textNeutral))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(ListItem(ListItem.TYPE_RADIO_OPTION, R.id.btn_suslikOption0, 0, str(SusStrings.NET_WIFI), R.id.btn_suslikMeetNetwork, network == NetworkMode.WIFI))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(ListItem(ListItem.TYPE_RADIO_OPTION, R.id.btn_suslikOption1, 0, str(SusStrings.NET_MOBILE), R.id.btn_suslikMeetNetwork, network == NetworkMode.MOBILE))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(ListItem(ListItem.TYPE_RADIO_OPTION, R.id.btn_suslikOption2, 0, str(SusStrings.NET_ROAMING), R.id.btn_suslikMeetNetwork, network == NetworkMode.ROAMING))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER, R.id.btn_suslikMeetShrink, 0, str(SusStrings.MEET_SHRINK), false))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikMeetSent, R.drawable.baseline_file_upload_24, str(SusStrings.MEET_SENT), false))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikMeetSpeed, R.drawable.baseline_graphic_eq_24, str(SusStrings.MEET_SPEED_TEST), false))
    if (SusUploads.isEnabled(ctx)) {
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikMeetScan, R.drawable.baseline_autorenew_24, str(SusStrings.MEET_CHECK_NOW), false))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    val ctx = context()
    val p = prefs()
    when (item.id) {
      // where the last check stands: running, what it found, or why it could not look
      R.id.btn_suslikMeetScan -> view.setData(SusFollow.line(ctx, SCAN_KEY) ?: "Looks for new recordings at once")
      R.id.btn_suslikMeetUpload -> {
        view.setData(str(SusStrings.MEET_UPLOAD_SUB))
        view.toggler.setRadioEnabled(SusUploads.isEnabled(ctx), isUpdate)
      }
      R.id.btn_suslikMeetBattery -> {
        val state = if (SusDemo.isActive) SusDemo.battery(ctx) else SusUploads.battery(ctx)
        view.setData(when (state) {
          UploadPower.Battery.UNRESTRICTED -> "Allowed · uploads start within a minute"
          UploadPower.Battery.OPTIMIZED -> "Battery optimised · uploads can wait hours"
          UploadPower.Battery.RESTRICTED -> "Restricted · uploads may not run"
        })
        view.setDataColorId(if (state == UploadPower.Battery.UNRESTRICTED) 0 else ColorId.textNegative)
      }
      R.id.btn_suslikMeetInstant -> {
        view.setData("Keeps a small notification")
        view.toggler.setRadioEnabled(SusUploads.isInstant(ctx), isUpdate)
      }
      R.id.btn_suslikMeetShrink -> {
        view.setData(str(if (p.shrink) SusStrings.MEET_SHRINK_SUB else SusStrings.MEET_SHRINK_OFF))
        view.toggler.setRadioEnabled(p.shrink, isUpdate)
      }
      R.id.btn_suslikMeetFolder -> view.setData(if (p.treeUri == null) str(SusStrings.MEET_DEFAULT_FOLDER) else p.folderLabel)
      R.id.btn_suslikMeetSent -> {
        val week = System.currentTimeMillis() - 7 * 86_400_000L
        val all = p.uploads().values
        view.setData(String.format(Locale.ROOT, str(SusStrings.MEET_SENT_COUNT), all.count { it.finished && it.updated >= week },
          all.count { it.state == FileUpload.State.Uploading || it.state == FileUpload.State.Shrinking }))
      }
    }
  }

  override fun onReady() {
    val registry = context().activityResultRegistry
    pickFolder = registry.register("suslik-meetings-folder", ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) onFolderChosen(uri) }
    askAudio = registry.register("suslik-meetings-audio", ActivityResultContracts.RequestMultiplePermissions()) {
      rebuild()
      if (SusUploads.isEnabled(context())) offerExisting()
    }
  }

  override fun onFocus() {
    super.onFocus()
    if (SusUploads.isEnabled(context())) offerSwitched(scope) { refresh(R.id.btn_suslikMeetSent) }
    refresh(R.id.btn_suslikMeetSent)
    refresh(R.id.btn_suslikMeetBattery) // back from the system's battery screen
  }

  override fun destroy() {
    super.destroy()
    scope.cancel()
    pickFolder?.unregister()
    askAudio?.unregister()
  }

  private fun grantAudio() {
    askAudio?.launch(if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
      else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE))
  }

  private fun onFolderChosen(uri: Uri) {
    val ctx = context()
    runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    val p = prefs()
    p.treeUri = uri.toString()
    p.folderLabel = Folder.label(uri)
    rebuild()
    if (SusUploads.isEnabled(ctx)) offerExisting()
  }

  /** Once per watched folder: upload what is already there too, or only new recordings from now on? */
  private fun offerExisting() {
    val ctx = context()
    val p = prefs()
    if (p.existingAsked) {
      startWatching()
      return
    }
    scope.launch {
      val existing = withContext(Dispatchers.IO) { runCatching { Folder.listWatched(ctx, p) }.getOrNull() } ?: return@launch // no access yet
      val seen = p.seen()
      val unsent: List<FileEntry> = existing.filter { Selection.isAudio(it) && it.size >= Selection.MIN_BYTES && Selection.key(it) !in seen }
      if (isDestroyed) return@launch
      if (unsent.isEmpty()) {
        p.existingAsked = true
        startWatching()
        return@launch
      }
      showOptions(String.format(Locale.ROOT, str(SusStrings.MEET_EXISTING_TITLE), unsent.size) + "\n\n" + str(SusStrings.MEET_EXISTING_TEXT),
        intArrayOf(R.id.btn_done, R.id.btn_cancel), arrayOf(str(SusStrings.MEET_EXISTING_ALL), str(SusStrings.MEET_EXISTING_NEW)),
        intArrayOf(ViewController.OptionColor.BLUE, ViewController.OptionColor.NORMAL),
        intArrayOf(R.drawable.baseline_file_upload_24, R.drawable.baseline_mic_24)) { _, id ->
        if (id == R.id.btn_cancel) p.markSeen(unsent.map { Selection.key(it) })
        if (id == R.id.btn_done || id == R.id.btn_cancel) {
          p.existingAsked = true
          startWatching()
        }
        true
      }
    }
  }

  /** Set when uploads are turned on: once watching starts, ask to be let off battery optimisation. */
  private var askBattery = false

  /**
   * Check the folder now: the scan itself, here and at once (not a wake-up queued for later), then what it found
   * ("3 new recordings to send", "nothing new") or why it could not look, on the row.
   */
  private fun checkFolder() {
    val ctx = context().applicationContext
    if (SusFollow.status(SCAN_KEY)?.isOver() == false) return
    val asked = System.currentTimeMillis() / 1000
    SusFollow.set(SCAN_KEY, ActionStatus.running(asked))
    refresh(R.id.btn_suslikMeetScan)
    scope.launch {
      val outcome = withContext(Dispatchers.IO) {
        runCatching {
          val looked = Monitor.scan(ctx, Wake.MANUAL) != null
          MeetingScan.outcome(looked, WatchLog.read(ctx).toString(), System.currentTimeMillis() / 1000)
        }.getOrElse { ActionStatus.failed(System.currentTimeMillis() / 1000, PlainReason.of(it)) }
      }
      SusFollow.set(SCAN_KEY, outcome)
      requeue()
      if (!isDestroyed) refresh(R.id.btn_suslikMeetScan)
    }
  }

  private fun startWatching() {
    val ctx = context()
    Monitor.start(ctx)
    Monitor.scanNow(ctx)
    if (askBattery) {
      askBattery = false
      if (!SusDemo.isActive && SusUploads.battery(ctx) == UploadPower.Battery.OPTIMIZED) askExemption()
    }
  }

  /** One line why, then Android's own "let the app run in the background" dialog. */
  private fun askExemption() {
    showOptions("To send a recording as soon as it is saved, Suslik needs to run in the background.",
      intArrayOf(R.id.btn_done, R.id.btn_cancel), arrayOf("Allow", "Not now"),
      intArrayOf(ViewController.OptionColor.BLUE, ViewController.OptionColor.NORMAL),
      intArrayOf(R.drawable.baseline_schedule_24, R.drawable.baseline_close_24)) { _, id ->
      if (id == R.id.btn_done) openBatteryScreen(UploadPower.Battery.OPTIMIZED)
      true
    }
  }

  /** The right system screen: the exemption request while optimised, else the app's page (Battery → Unrestricted). */
  private fun openBatteryScreen(state: UploadPower.Battery) {
    val ctx = context()
    val intent = if (UploadPower.askExemption(state)) SusUploads.exemptionRequest(ctx) else SusUploads.appSettings(ctx)
    runCatching { ctx.startActivity(intent) }
      .recoverCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
      .onFailure { UI.showToast(me.jagajaga.suslik.core.PlainReason.of(it), Toast.LENGTH_LONG) }
  }

  private fun requeue() {
    val app = context().applicationContext
    scope.launch(Dispatchers.IO) { runCatching { Monitor.requeueWaiting(app) } }
  }

  override fun onClick(v: View) {
    val ctx = context()
    val p = prefs()
    when (v.id) {
      R.id.btn_suslikMeetUpload -> {
        val on = adapter.toggleView(v)
        if (!SusDemo.isActive) SusUploads.setEnabled(ctx, on) else SusDemo.setUploading(ctx, on)
        rebuild()
        if (on) {
          askBattery = true
          if (p.treeUri == null && !Folder.canReadMedia(ctx)) grantAudio() else offerExisting()
        }
      }
      R.id.btn_suslikMeetAllowAudio -> grantAudio()
      R.id.btn_suslikMeetBattery -> if (!SusDemo.isActive) openBatteryScreen(SusUploads.battery(ctx))
      R.id.btn_suslikMeetInstant -> {
        val on = adapter.toggleView(v)
        if (!SusDemo.isActive) SusUploads.setInstant(ctx, on) else SusDemo.setInstant(ctx, on)
      }
      R.id.btn_suslikMeetFolder -> runCatching {
        pickFolder?.launch(DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Recordings/Voice Recorder"))
      }.onFailure { UI.showToast(me.jagajaga.suslik.core.PlainReason.of(it), Toast.LENGTH_LONG) }
      R.id.btn_suslikMeetFolderDefault -> {
        p.treeUri = null
        rebuild()
        if (SusUploads.isEnabled(ctx)) offerExisting()
      }
      R.id.btn_suslikOption0, R.id.btn_suslikOption1, R.id.btn_suslikOption2 -> {
        adapter.processToggle(v)
        p.network = when (v.id) {
          R.id.btn_suslikOption0 -> NetworkMode.WIFI
          R.id.btn_suslikOption1 -> NetworkMode.MOBILE
          else -> NetworkMode.ROAMING
        }
        if (SusUploads.isEnabled(ctx)) requeue()
      }
      R.id.btn_suslikMeetShrink -> {
        p.shrink = adapter.toggleView(v)
        refresh(R.id.btn_suslikMeetShrink)
      }
      R.id.btn_suslikMeetSent -> navigateTo(SusUploadsController(ctx, tdlib))
      R.id.btn_suslikMeetSpeed -> scope.launch {
        UI.showToast(str(SusStrings.MEET_SPEED_OPENING), Toast.LENGTH_SHORT)
        val link = withContext(Dispatchers.IO) { runCatching { p.api(ServerApi.screenReads).speedTestLink() } }
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link.getOrThrow()))) }
          .onFailure { UI.showToast(String.format(str(SusStrings.MEET_SPEED_FAILED), me.jagajaga.suslik.core.PlainReason.of(it)), Toast.LENGTH_LONG) }
      }
      R.id.btn_suslikMeetScan -> checkFolder()
    }
  }
}

/**
 * After another account signed in (meetingsync-core `UploadOwner`): recordings that were already in the folder are not
 * uploaded until the user chooses, here, whether they go to this account too or only new ones do. Asked when Sent
 * from this phone or the Meetings settings open, and from the notification that a scan kept some back.
 */
internal fun ViewController<*>.offerSwitched(scope: CoroutineScope, done: () -> Unit = {}) {
  val ctx = context()
  val p = Prefs(ctx)
  val at = p.switchedAt
  if (at <= 0L) return
  scope.launch {
    val listed = withContext(Dispatchers.IO) { runCatching { Folder.listWatched(ctx, p) }.getOrNull() } ?: return@launch // no access
    val seen = p.seen()
    val pending = p.pending().keys
    val kept = listed.filter {
      Selection.isAudio(it) && it.size >= Selection.MIN_BYTES && Selection.key(it) !in seen &&
        "upload:${Selection.key(it)}" !in pending && UploadOwner.keptBack(it.lastModified, at)
    }
    if (isDestroyed) return@launch
    if (kept.isEmpty()) {
      p.switchedAt = 0
      return@launch
    }
    askSwitched(kept.size) { upload ->
      if (!upload) p.markSeen(kept.map { Selection.key(it) })
      p.switchedAt = 0
      SusUploads.cancelSwitched(ctx)
      if (upload) Monitor.onForeground(ctx.applicationContext, Wake.MANUAL) // queued now, under this account
      done()
    }
  }
}

/** The switch question itself ([offerSwitched]; the demo shows the same one): [answer] gets true for "Upload them too". */
internal fun ViewController<*>.askSwitched(count: Int, answer: (Boolean) -> Unit) {
  showOptions(String.format(Locale.ROOT, SusStrings.get(SusStrings.MEET_SWITCHED_TITLE), count) + "\n\n" + SusStrings.get(SusStrings.MEET_SWITCHED_TEXT),
    intArrayOf(R.id.btn_done, R.id.btn_cancel), arrayOf(SusStrings.get(SusStrings.MEET_EXISTING_ALL), SusStrings.get(SusStrings.MEET_EXISTING_NEW)),
    intArrayOf(ViewController.OptionColor.BLUE, ViewController.OptionColor.NORMAL),
    intArrayOf(R.drawable.baseline_file_upload_24, R.drawable.baseline_mic_24)) { _, id ->
    if (id == R.id.btn_done || id == R.id.btn_cancel) answer(id == R.id.btn_done)
    true
  }
}

/** A chat-list row whose avatar carries the upload's progress ring (design 16). */
internal class UploadRowView(context: Context, tdlib: Tdlib) : BetterChatView(context, tdlib) {
  var progress: Float? = null
    set(value) {
      if (field != value) {
        field = value
        invalidate()
      }
    }
  private val oval = RectF()

  override fun onDraw(c: Canvas) {
    super.onDraw(c)
    val p = progress ?: return
    val radius = Screen.dp(21f).toFloat()
    val cx = Screen.dp(Expressive.ROW_PAD + Expressive.ICON / 2f).toFloat() // round BetterChatView's picture
    val cy = Screen.dp(Expressive.ROW_HEIGHT / 2f).toFloat()
    oval.set(cx - radius, cy - radius, cx + radius, cy + radius)
    c.drawArc(oval, -90f, 360f * p, false, Paints.getProgressPaint(Theme.getColor(ColorId.progress), Screen.dp(2f).toFloat()))
  }
}

/** Sent from this phone (design 16): each recording's state, in Telegram X's chat rows. */
class SusUploadsController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikUploads
  override fun getName(): CharSequence = str(SusStrings.MEET_SENT)

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var server: List<RemoteRecording>? = null

  private data class Row(val row: UploadRow, val file: FileUpload?)

  private fun rows(): List<Row> {
    val book = Prefs(context()).uploads()
    return UploadBook.rows(book, server, System.currentTimeMillis()).map { Row(it, book[it.key]) }
  }

  override fun items(): List<ListItem> = buildList {
    val all = rows()
    if (all.isEmpty()) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, str(SusStrings.MEET_NOTHING_SENT), false))
    }
    addCard(all.map { ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikUploadRow).setData(it) })
  }

  private fun mb(bytes: Long) = UploadBook.mb(bytes)

  private fun left(seconds: Long) = if (seconds < 60) String.format(str(SusStrings.UP_LEFT_S), seconds)
    else String.format(str(SusStrings.UP_LEFT_MIN), (seconds + 30) / 60)

  override fun createRow(): View = UploadRowView(context(), tdlib).apply {
    id = R.id.btn_suslikUploadRow
    layoutParams = androidx.recyclerview.widget.RecyclerView.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(me.jagajaga.suslik.ui.glass.Expressive.ROW_HEIGHT))
    Views.setClickable(this)
    RippleSupport.setSimpleWhiteBackground(this, this@SusUploadsController)
    setOnClickListener(this@SusUploadsController)
    attach()
  }

  override fun bindRow(item: ListItem, view: View) = fill(view as UploadRowView, item.data as Row)

  private fun fill(view: UploadRowView, r: Row) {
    val f = r.file
    val row = r.row
    val size = f?.uploadSize ?: f?.size ?: 0L
    val processedTitle = row.text.takeIf { it.startsWith("Processed · ") }?.removePrefix("Processed · ")
    view.setTitle(processedTitle ?: row.name.substringBeforeLast('.'))
    view.setTime(rowTime(context(), row.time))
    view.setSubtitle(when {
      row.tone == UploadRow.Tone.Done -> String.format(str(SusStrings.UP_PROCESSED), mb(size))
      row.text.startsWith("Processing · ") -> String.format(str(SusStrings.UP_PROCESSING), row.text.removePrefix("Processing · "))
      row.text.startsWith("Failed on the server · ") -> String.format(str(SusStrings.UP_FAILED), row.text.removePrefix("Failed on the server · "))
      f?.state == FileUpload.State.Uploading -> buildList {
        add(String.format(str(SusStrings.UP_UPLOADING), mb(f.sent), mb(size)))
        f.speed?.takeIf { it > 0 }?.let { add(UploadBook.speed(it)); add(left((size - f.sent) / it)) }
      }.joinToString(" · ")
      f?.state == FileUpload.State.Shrinking -> String.format(str(SusStrings.UP_SHRINKING), mb(size))
      f?.state == FileUpload.State.Queued -> String.format(str(SusStrings.UP_WAITING), mb(size))
      f?.state == FileUpload.State.WaitingNetwork -> String.format(str(SusStrings.UP_NETWORK), mb(size))
      f?.state == FileUpload.State.Retrying -> String.format(str(SusStrings.UP_RETRY), mb(size))
      f?.state == FileUpload.State.AlreadyThere -> str(SusStrings.UP_THERE)
      f?.state == FileUpload.State.Uploaded -> String.format(str(SusStrings.UP_DONE), mb(size))
      else -> row.text
    })
    val (accent, icon) = when (row.tone) {
      UploadRow.Tone.Done -> tdlib.accentColor(5) to R.drawable.baseline_check_24
      UploadRow.Tone.Problem -> tdlib.accentColor(0) to R.drawable.baseline_error_24
      UploadRow.Tone.Neutral -> TdlibAccentColor(TdlibAccentColor.InternalId.PLACEHOLDER) to R.drawable.baseline_check_24
      // Kept for its own account (or after the server refused it): nothing sent, tap for Don't send.
      UploadRow.Tone.Held -> TdlibAccentColor(TdlibAccentColor.InternalId.PLACEHOLDER) to R.drawable.baseline_person_24
      UploadRow.Tone.Working ->
        (if (f?.state == FileUpload.State.Uploading) TdlibAccentColor(TdlibAccentColor.InternalId.PLACEHOLDER) to R.drawable.baseline_file_upload_24
        else TdlibAccentColor(TdlibAccentColor.InternalId.PLACEHOLDER) to R.drawable.baseline_mic_24)
    }
    view.setAvatar(null, AvatarPlaceholder.Metadata(accent, icon))
    view.progress = if (f?.state == FileUpload.State.Uploading) row.progress else null
    // A held row's reason is a sentence: it wraps when it must (never cut) and the row grows only then, like a
    // folder suggestion's reason (BetterChatView.setSubtitleGrows).
    val held = row.tone == UploadRow.Tone.Held
    view.setSubtitleLines(if (held) 3 else 1)
    view.setSubtitleGrows(held)
  }

  override fun onCreateView(context: Context, recyclerView: org.thunderdog.challegram.v.CustomRecyclerView) {
    super.onCreateView(context, recyclerView)
    scope.launch { Prefs.changes.collect { if (ready) rebuild() } }
    offerSwitched(scope)
    scope.launch {
      val p = Prefs(context)
      server = withContext(Dispatchers.IO) {
        if (SusDemo.isActive) SusDemo.recordings() else runCatching { p.api(ServerApi.screenReads).recent(limit = 300) }.getOrNull()
      }
      rebuild()
    }
  }

  override fun destroy() {
    super.destroy()
    scope.cancel()
  }

  /** The demo (captures): the switch question as it is asked, with [count] invented recordings; nothing is changed. */
  fun demoSwitched(count: Int) = askSwitched(count) { }

  /** The demo (captures): the first held row's Don't send sheet. */
  fun demoHeldSheet(): Boolean {
    val r = rows().firstOrNull { it.row.tone == UploadRow.Tone.Held } ?: return false
    heldSheet(r)
    return true
  }

  private fun heldSheet(r: Row) {
    showOptions(r.row.text + "\n\n" + str(SusStrings.UP_DONT_SEND_TEXT), intArrayOf(R.id.btn_delete), arrayOf(str(SusStrings.UP_DONT_SEND)),
      intArrayOf(ViewController.OptionColor.RED), intArrayOf(R.drawable.baseline_delete_24)) { _, id ->
      if (id == R.id.btn_delete) {
        val ctx = context().applicationContext
        scope.launch(Dispatchers.IO) { Prefs(ctx).dontSend(r.row.key) }
      }
      true
    }
  }

  override fun onClick(v: View) {
    val r = (v.tag as? ListItem)?.data as? Row ?: return
    if (r.row.tone == UploadRow.Tone.Held) {
      heldSheet(r)
      return
    }
    r.row.recordingId?.let { SusMeetings.open(context(), SusMeetings.SECTION_MEETINGS, "recording/$it") }
  }

}
